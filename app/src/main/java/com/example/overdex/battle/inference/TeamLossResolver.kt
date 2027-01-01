package com.example.overdex.battle.inference

import java.util.Locale

/** Independent, already side-attributed inputs. Derived faint events never enter this resolver. */
sealed interface TeamLossObservation {
    val articleId: String
    val atNanos: Long

    data class Identity(
        override val articleId: String,
        override val atNanos: Long,
        val speciesName: String,
        val speciesId: Int? = null,
        val exactNativeBadge: Boolean = false,
    ) : TeamLossObservation

    data class Count(
        override val articleId: String,
        override val atNanos: Long,
        val count: Int,
    ) : TeamLossObservation

    /** A valid independent positive-HP measurement, not an inferred attack or replay HP. */
    data class Alive(override val articleId: String, override val atNanos: Long,
        val ordinaryLiveBar: Boolean = false, val qualifiedNativeBar: Boolean = false,
        val qualifiedFraction: Float? = null, val chargedRedBar: Boolean = false, val liveProfile: Boolean = false) : TeamLossObservation

    /** A verified positive reading on a named player's inactive card. */
    data class BenchAlive(
        override val articleId: String,
        override val atNanos: Long,
        val speciesName: String,
        val speciesId: Int,
        val sourceArticleIds: List<String>,
    ) : TeamLossObservation

    data class LocalizedCry(override val articleId: String, override val atNanos: Long,
        val speciesId: Int) : TeamLossObservation

    data class CenteredDamage(override val articleId: String, override val atNanos: Long) : TeamLossObservation

    data class ChargedEmpty(override val articleId: String, override val atNanos: Long) : TeamLossObservation
}

/** A centered visible trail is impact corroboration, not measured depletion. */
internal fun qualifiedCenteredDamage(left: Int, top: Int, right: Int, bottom: Int,
    width: Int, height: Int, interior: Int, live: Int, damage: Int, status: String,
    confidence: Float?): Boolean =
    qualifiedHandoffBar(left, top, right, bottom, width, height, confidence) &&
        right - left >= 6 * (bottom - top) && interior in 1..(right - left) &&
        kotlin.math.abs(left + right - width) <= width / 12 && live == 0 &&
        damage in 3..interior && status in setOf("DAMAGE_COLOR", "SUSTAINED_DAMAGE_COLOR", "UNRESOLVED_COLOR")

/** Shared minimum geometry/provenance gate for the charged-zero/entrant-bar handoff. */
internal fun qualifiedHandoffBar(left: Int, top: Int, right: Int, bottom: Int, width: Int?, height: Int?,
    confidence: Float?): Boolean = width != null && height != null &&
    left >= 0 && top >= 0 && right <= width && bottom < height &&
    right - left >= 32 && bottom - top >= 6 &&
    confidence?.let { it in .80f..1f } == true

internal fun qualifiedHandoffCry(source: String, speciesId: Int, hash: String, duration: Long, correlation: Float) =
    source == "LOCALIZED_BATTLE_CRY_WITNESS" && speciesId > 0 && hash.isNotBlank() && duration > 0 &&
        correlation in com.example.overdex.battle.audio.CryWaveformAcceptance.MIN_CORRELATION..1f

data class TeamLossCandidate(
    val appearanceArticleId: String,
    val appearanceAtNanos: Long,
    val speciesName: String,
    val speciesId: Int? = null,
)

data class TeamLossResolution(
    val lossId: String,
    val sourceAtNanos: Long,
    val beforeCount: Int,
    val afterCount: Int,
    val candidates: List<TeamLossCandidate>,
    val resolved: TeamLossCandidate?,
    val evidenceReferences: List<String>,
    /** Certain owners of this one count interval; list order does not establish faint order. */
    val resolvedCandidates: List<TeamLossCandidate> = listOfNotNull(resolved),
    val replacementHpArticleIds: Set<String> = emptySet(),
)

/** Independent proof of who occupied the opening slot across the countdown-to-GO boundary. */
internal data class ConfirmedOpeningLead(
    val initialCountId: String,
    val firstBadgeId: String,
    val evidenceIds: List<String>,
)

/** Rebuildable source-time projection. A resource loss is certain before its combatant is known. */
object TeamLossResolver {
    fun speciesKey(name: String): String = name.replace(Regex("\\s*\\([^)]*\\)\\s*$"), "")
        .uppercase(Locale.ROOT).filter(Char::isLetterOrDigit)

    private data class Appearance(
        val at: Long,
        var until: Long = Long.MAX_VALUE,
        val key: String?,
        val identities: MutableList<TeamLossObservation.Identity>,
    ) {
        fun candidate(at: Long): TeamLossCandidate {
            val known = identities.filter { it.atNanos <= at }
            val first = known.first()
            // A later form refinement may describe the same actor, but not before it was read.
            val name = known.maxBy { it.speciesName.length }.speciesName
            return TeamLossCandidate(first.articleId, first.atNanos, name,
                known.lastOrNull { it.speciesId != null }?.speciesId)
        }
    }

    private data class AliveProof(val at: Long, val articleId: String, val identityIds: List<String>, val ordinaryLiveBar: Boolean, val qualifiedNativeBar: Boolean, val qualifiedFraction: Float?,
        val chargedRedBar: Boolean, val liveProfile: Boolean)
    private data class Loss(
        val before: TeamLossObservation.Count,
        val after: TeamLossObservation.Count,
        val candidates: List<TeamLossCandidate>,
        val incomplete: Boolean,
        val contradicted: Boolean,
        val evidence: MutableSet<String>,
        val replacementHpIds: Set<String>,
        var resolvedCandidates: List<TeamLossCandidate> = emptyList(),
    )

    /**
     * A higher count cannot resurrect a Pokémon. Revisit a transient lower count
     * only when two later count observations restore the previous number AND
     * independently named, positive HP demonstrates that the same appearance
     * continued. A lone rise, a new identity, a qualified departure cry or
     * an empty charged bar is insufficient to retract the earlier count.
     * The original count and all contradictory evidence remain in the ledger.
     */
    internal fun contradictedCountIds(observations: List<TeamLossObservation>): Set<String> {
        val clean = observations.groupBy { it.articleId }.values
            .mapNotNull { copies -> copies.distinct().singleOrNull()?.takeIf { it.articleId.isNotBlank() } }
        val counts = clean.filterIsInstance<TeamLossObservation.Count>()
            .filter { it.count in 1..3 }.groupBy { it.atNanos }.toSortedMap().values
            .mapNotNull { group -> group.takeIf { it.map { row -> row.count }.distinct().size == 1 }?.first() }
        if (counts.size < 4) return emptySet()
        val identities = clean.filterIsInstance<TeamLossObservation.Identity>().sortedBy { it.atNanos }
        val alive = clean.filterIsInstance<TeamLossObservation.Alive>().filter {
            it.qualifiedNativeBar || it.ordinaryLiveBar || it.liveProfile
        }
        val cries = clean.filterIsInstance<TeamLossObservation.LocalizedCry>()
        val empties = clean.filterIsInstance<TeamLossObservation.ChargedEmpty>()
        val contradicted = linkedSetOf<String>()
        var baseline = counts.first()
        for (i in 1 until counts.size) {
            val low = counts[i]
            if (low.articleId in contradicted) continue
            if (low.count == baseline.count) {
                baseline = low
                continue
            }
            if (low.count > baseline.count) continue
            val returnIndex = (i + 1 until counts.size).firstOrNull { counts[it].count >= baseline.count }
            val returned = returnIndex?.let(counts::get)
            val repeated = returnIndex?.let { counts.getOrNull(it + 1) }
            var refuted = false
            if (baseline.count - low.count == 1 && returned?.count == baseline.count &&
                repeated?.count == baseline.count &&
                counts.subList(i, requireNotNull(returnIndex)).all { it.count == low.count }) {
                val owner = identities.lastOrNull { it.atNanos <= baseline.atNanos && it.exactNativeBadge }
                val exactAfter = identities.firstOrNull { it.atNanos > low.atNanos && it.atNanos <= repeated.atNanos &&
                    it.exactNativeBadge && it.speciesId != null && owner != null && it.speciesId == owner.speciesId &&
                    speciesKey(it.speciesName) == speciesKey(owner.speciesName) }
                if (owner?.speciesId != null && exactAfter != null &&
                    identities.filter { it.atNanos in owner.atNanos..repeated.atNanos }.all {
                        speciesKey(it.speciesName) == speciesKey(owner.speciesName) &&
                            (it.speciesId == null || it.speciesId == owner.speciesId)
                    } && alive.any { it.atNanos in exactAfter.atNanos..repeated.atNanos } &&
                    cries.none { it.speciesId == owner.speciesId && it.atNanos in low.atNanos..repeated.atNanos } &&
                    empties.none { it.atNanos in low.atNanos..repeated.atNanos }) {
                    contradicted += counts.subList(i, requireNotNull(returnIndex)).map { it.articleId }
                    refuted = true
                }
            }
            if (!refuted) baseline = low
        }
        return contradicted
    }

    fun resolve(observations: List<TeamLossObservation>): List<TeamLossResolution> =
        resolve(observations, null)

    internal fun resolve(observations: List<TeamLossObservation>, opening: ConfirmedOpeningLead?,
        contradictedCounts: Set<String> = contradictedCountIds(observations)): List<TeamLossResolution> {
        // Duplicate deliveries have one vote. An ID with contradictory contents has none.
        val sourceGroups = observations.groupBy { it.articleId }
        val invalidGroups = sourceGroups.filter { (id, copies) -> id.isBlank() || copies.distinct().size > 1 }
        val invalid = invalidGroups.values.flatten()
        val clean = sourceGroups.filterKeys { it !in invalidGroups }
            .values.map { it.first() }
            .sortedWith(compareBy<TeamLossObservation> { it.atNanos }.thenBy { it.articleId })
        // Discarding an unreadable identity must not silently extend the previous actor's HP ownership.
        val identityBarriers = invalid.filterIsInstance<TeamLossObservation.Identity>()
            .map { it.copy(speciesName = "", speciesId = null) }
        val identities = clean.filterIsInstance<TeamLossObservation.Identity>()
        val namedIds = identities.filter { it.speciesId != null && speciesKey(it.speciesName).isNotBlank() }
        val contradictoryNames = namedIds.groupBy { speciesKey(it.speciesName) }
            .filterValues { group -> group.map { it.speciesId }.distinct().size > 1 }.keys
        val contradictoryDex = namedIds.groupBy { it.speciesId }
            .filterValues { group -> group.map { speciesKey(it.speciesName) }.distinct().size > 1 }.keys
        val identityConflictEvidence = mutableMapOf<String, List<String>>()
        val consistentIdentities = identities.map { identity ->
            val key = speciesKey(identity.speciesName)
            if (key in contradictoryNames || identity.speciesId in contradictoryDex) {
                identityConflictEvidence[identity.articleId] = namedIds.filter {
                    (key in contradictoryNames && speciesKey(it.speciesName) == key) ||
                        (identity.speciesId in contradictoryDex && it.speciesId == identity.speciesId)
                }.map { it.articleId }
                identity.copy(speciesName = "", speciesId = null)
            } else identity
        }
        val appearances = appearances((consistentIdentities + identityBarriers)
            .sortedWith(compareBy<TeamLossObservation.Identity> { it.atNanos }.thenBy { it.articleId }))
        val alive = mutableMapOf<String, MutableList<AliveProof>>()
        var appearanceIndex = -1
        clean.filterIsInstance<TeamLossObservation.Alive>().forEach { proof ->
            while (appearanceIndex + 1 < appearances.size && appearances[appearanceIndex + 1].at <= proof.atNanos)
                appearanceIndex++
            val appearance = appearances.getOrNull(appearanceIndex) ?: return@forEach
            val key = appearance.key ?: return@forEach
            val identityIds = appearance.identities.filter { it.atNanos <= proof.atNanos }.map { it.articleId }
            alive.getOrPut(key) { mutableListOf() } += AliveProof(proof.atNanos, proof.articleId, identityIds, proof.ordinaryLiveBar, proof.qualifiedNativeBar, proof.qualifiedFraction, proof.chargedRedBar, proof.liveProfile)
        }

        val countGroups = clean.filterIsInstance<TeamLossObservation.Count>()
            .filter { it.count in 0..3 && it.articleId !in contradictedCounts }.groupBy { it.atNanos }
        val conflictingCountTimes = countGroups.filterValues { group -> group.map { it.count }.distinct().size > 1 }.keys +
            invalid.filterIsInstance<TeamLossObservation.Count>().map { it.atNanos }
        val counts = countGroups.filterKeys { it !in conflictingCountTimes }.values.map { it.first() }
        val benchAlive = clean.filterIsInstance<TeamLossObservation.BenchAlive>()
            .groupBy { speciesKey(it.speciesName) }
        val cries = clean.filterIsInstance<TeamLossObservation.LocalizedCry>()
        val damageTrails = clean.filterIsInstance<TeamLossObservation.CenteredDamage>()
        val chargeEmpties = clean.filterIsInstance<TeamLossObservation.ChargedEmpty>()
        val losses = mutableListOf<Loss>()
        var baseline: TeamLossObservation.Count? = null
        for (count in counts) {
            val before = baseline
            if (before == null || count.count == before.count) { baseline = count; continue }
            if (count.count > before.count) continue // A noisy increase cannot refill the team or create another loss.
            baseline = count
            val interval = appearances.filter { it.at <= count.atNanos && it.until > before.atNanos }
            val evidence = linkedSetOf(before.articleId, count.articleId)
            interval.forEach { appearance ->
                appearance.identities.filter { it.atNanos <= count.atNanos && it.articleId.isNotBlank() }
                    .forEach { identity ->
                        evidence += identity.articleId
                        evidence += identityConflictEvidence[identity.articleId].orEmpty()
                    }
            }
            // Once only one member remains, a new exact badge with positive HP
            // identifies the survivor. Side-only HP between the count and that
            // badge cannot prove the outgoing appearance survived the loss.
            val survivor = if (before.count == 2 && count.count == 1) appearances
                .firstOrNull { it.at > count.atNanos }?.takeIf { next ->
                    next.key != null && next.identities.any { it.atNanos == next.at && it.exactNativeBadge } &&
                        appearances.none { appearance -> appearance.at > next.at } &&
                        appearances.none { appearance -> appearance.identities.any { it.atNanos in count.atNanos until next.at } }
                } else null
            val survivorHp = survivor?.let { next ->
                alive[next.key].orEmpty().firstOrNull { it.ordinaryLiveBar && it.at in next.at until next.until }
            }
            val firstBadge = survivor?.identities?.first { it.atNanos == survivor.at && it.exactNativeBadge }
            val fastBadgeBoundary = survivor?.at?.takeIf { it - count.atNanos <= 3 * SECOND && survivorHp != null }
            var survivalBoundary = fastBadgeBoundary
            val entrantHpIds = mutableSetOf<String>()
            if (fastBadgeBoundary != null && firstBadge != null && survivorHp != null) {
                evidence += firstBadge.articleId
                evidence += survivorHp.articleId
            } else if (survivor != null && firstBadge?.speciesId != null) {
                // A charged zero and the outgoing cry bracket the loss. The
                // different cry, exact new badge and native living bar then
                // bound the stale-name interval. Never discard real positive
                // HP before that entrance or after a fresh outgoing badge.
                val outgoing = appearances.lastOrNull { it.at < count.atNanos && it.until > count.atNanos }
                val outgoingBadge = outgoing?.identities?.lastOrNull {
                    it.atNanos < count.atNanos && it.exactNativeBadge && it.speciesId != null
                }
                val empty = chargeEmpties.lastOrNull {
                    it.atNanos > before.atNanos && count.atNanos - it.atNanos in 0..3 * SECOND &&
                        outgoingBadge?.let { badge -> badge.atNanos < it.atNanos } == true
                }
                val outgoingCry = empty?.let { zero -> cries.lastOrNull {
                    it.speciesId == outgoingBadge?.speciesId &&
                        kotlin.math.abs(it.atNanos - zero.atNanos) <= SECOND && it.atNanos < count.atNanos
                } }
                val entrance = cries.filter {
                    it.atNanos - count.atNanos in 1..3 * SECOND && it.atNanos < survivor.at
                }.takeIf { rows -> rows.map { it.speciesId }.distinct() == listOf(firstBadge.speciesId) }
                    ?.firstOrNull()?.takeIf { survivor.at - it.atNanos <= 5 * SECOND }
                val living = alive[survivor.key].orEmpty().firstOrNull {
                    it.qualifiedNativeBar && it.at - survivor.at in 0..2 * SECOND
                }
                if (outgoingBadge != null && outgoingBadge.speciesId != firstBadge.speciesId &&
                    empty != null && outgoingCry != null && entrance != null && living != null) {
                    survivalBoundary = entrance.atNanos
                    evidence += listOf(outgoingBadge.articleId, empty.articleId, outgoingCry.articleId,
                        entrance.articleId, firstBadge.articleId, living.articleId)
                } else if (outgoingBadge != null && outgoingBadge.speciesId != firstBadge.speciesId &&
                    survivor.at - count.atNanos <= 3 * SECOND) {
                    // A large discontinuity cannot be attributed as healing. Only
                    // reassign specific HP readings when two independently named
                    // appearances bracket the count loss. No zero is required.
                    val departingBars = alive[outgoing?.key].orEmpty()
                    val low = departingBars.lastOrNull {
                        it.at < count.atNanos && it.qualifiedFraction != null &&
                            it.at > before.atNanos && it.at > outgoingBadge.atNanos
                    }?.takeIf {
                        count.atNanos - it.at <= 4 * SECOND && it.chargedRedBar &&
                            requireNotNull(it.qualifiedFraction) in 0f..0.20f
                    }
                    val departure = low?.let { bar -> cries.filter {
                        it.atNanos < count.atNanos && it.atNanos - bar.at in 1..2 * SECOND
                    }.takeIf { it.map { row -> row.speciesId }.distinct() == listOf(outgoingBadge.speciesId) }
                        ?.lastOrNull() }
                    val entry = cries.filter {
                        it.atNanos > count.atNanos && it.atNanos < survivor.at
                    }.takeIf { it.map { row -> row.speciesId }.distinct() == listOf(firstBadge.speciesId) }
                        ?.firstOrNull()
                    val fresh = alive[survivor.key].orEmpty().firstOrNull {
                        it.qualifiedNativeBar && it.qualifiedFraction != null && it.at - survivor.at in 0..2 * SECOND
                    }
                    if (low != null && departure != null && entry != null && fresh != null) {
                        val nextFraction = requireNotNull(fresh.qualifiedFraction)
                        val lowFraction = requireNotNull(low.qualifiedFraction)
                        val jumped = departingBars.filter {
                            val fraction = it.qualifiedFraction
                            it.qualifiedNativeBar && it.at > entry.atNanos && it.at < survivor.at &&
                                fraction != null && fraction - lowFraction >= 0.40f &&
                                kotlin.math.abs(fraction - nextFraction) <= 0.10f
                        }
                        if (jumped.isNotEmpty()) {
                            entrantHpIds += jumped.map { it.articleId }
                            evidence += listOf(outgoingBadge.articleId, low.articleId, departure.articleId,
                                entry.articleId, firstBadge.articleId, fresh.articleId)
                            evidence += entrantHpIds
                        }
                    }
                }
            }
            // A native badge can lag entry by several seconds. Bound ownership
            // by the entry cry and continuous ordinary HP, not by the OCR clock.
            // A weaker/absent zero is not itself grounds to discard survival.
            if (fastBadgeBoundary == null && survivalBoundary == null && entrantHpIds.isEmpty() &&
                before.count - count.count == 1 && count.count in 1..2) {
                val old = appearances.lastOrNull { it.at < count.atNanos && it.until > count.atNanos }
                val next = appearances.firstOrNull { it.at > count.atNanos }
                val oldBadge = old?.identities?.lastOrNull {
                    it.atNanos < count.atNanos && it.exactNativeBadge && it.speciesId != null
                }
                val nextBadge = next?.identities?.firstOrNull {
                    it.atNanos == next.at && it.exactNativeBadge && it.speciesId != null
                }
                if (oldBadge != null && nextBadge != null && oldBadge.speciesId != nextBadge.speciesId &&
                    nextBadge.atNanos - count.atNanos <= 7 * SECOND &&
                    old?.identities.orEmpty().none { it.atNanos in count.atNanos until nextBadge.atNanos }) {
                    val trail = damageTrails.lastOrNull {
                        it.atNanos > maxOf(before.atNanos, oldBadge.atNanos) &&
                            count.atNanos - it.atNanos in 1..4 * SECOND
                    }
                    val out = trail?.let { frame -> cries.filter {
                        it.atNanos in frame.atNanos until count.atNanos && it.atNanos - frame.atNanos <= SECOND
                    }.singleOrNull { it.speciesId == oldBadge.speciesId } }
                    val entry = cries.filter {
                        it.atNanos in (count.atNanos + 1) until nextBadge.atNanos
                    }.takeIf { it.map { cry -> cry.speciesId }.distinct() == listOf(nextBadge.speciesId) }
                        ?.firstOrNull()?.takeIf { it.atNanos - count.atNanos <= 3 * SECOND &&
                            nextBadge.atNanos - it.atNanos <= 4 * SECOND }
                    val oldBars = alive[old?.key].orEmpty()
                    val low = trail?.let { frame -> oldBars.lastOrNull {
                        it.at in (frame.atNanos - 2 * SECOND)..frame.atNanos &&
                            it.chargedRedBar && it.qualifiedFraction?.let { fill -> fill in 0f..0.20f } == true
                    } }
                    val fresh = alive[next?.key].orEmpty().firstOrNull {
                        it.qualifiedNativeBar && it.qualifiedFraction != null &&
                            it.at - nextBadge.atNanos in 0..SECOND
                    }
                    if (trail != null && out != null && entry != null && fresh != null && low != null &&
                        cries.none { it.atNanos in trail.atNanos until count.atNanos && it.speciesId != oldBadge.speciesId }) {
                        val bridge = oldBars.filter { it.at in (entry.atNanos + 1) until nextBadge.atNanos &&
                            it.qualifiedNativeBar && it.qualifiedFraction != null }
                        val first = bridge.firstOrNull()
                        val samples = bridge + fresh
                        if (first != null && first.at - entry.atNanos <= SECOND &&
                            requireNotNull(first.qualifiedFraction) - requireNotNull(low.qualifiedFraction) >= .40f &&
                            requireNotNull(fresh.qualifiedFraction) - requireNotNull(low.qualifiedFraction) >= .25f &&
                            samples.zipWithNext().all { (a, b) ->
                                b.at - a.at <= SECOND && requireNotNull(b.qualifiedFraction) <= requireNotNull(a.qualifiedFraction) + .04f
                            }) {
                            val times = bridge.mapTo(hashSetOf()) { it.at }
                            entrantHpIds += oldBars.filter { it.at in times &&
                                (it.qualifiedNativeBar || it.qualifiedFraction == null && it.liveProfile) }.map { it.articleId }
                            evidence += listOf(oldBadge.articleId, low.articleId, trail.articleId, out.articleId,
                                entry.articleId, nextBadge.articleId, fresh.articleId)
                            evidence += entrantHpIds
                        }
                    }
                }
            }
            val candidates = interval.filter { it.key != null }.groupBy { it.key!! }
                .mapNotNull { (key, visits) ->
                    // Identity alone may linger after a KO. Positive HP after the loss is independent survival proof.
                    val proof = alive[key]?.firstOrNull {
                        it.at > count.atNanos && it.articleId !in entrantHpIds && (survivalBoundary == null ||
                            (fastBadgeBoundary == null && it.at < survivalBoundary) || it.at >= survivor!!.at)
                    }
                    if (proof != null) {
                        evidence += proof.articleId
                        evidence += proof.identityIds
                        null
                    } else {
                        val candidate = visits.last().candidate(count.atNanos)
                        // A bench card can only exclude its owner from a count loss.
                        // A side with one ball remaining has no inactive combatant.
                        val benchProof = if (count.count == 2 && candidate.speciesId != null) {
                            benchAlive[key]?.firstOrNull { bench ->
                                bench.speciesId == candidate.speciesId && bench.atNanos > count.atNanos &&
                                    counts.none { later -> later.atNanos in count.atNanos..bench.atNanos && later.count < 2 }
                            }
                        } else null
                        if (benchProof == null) candidate else {
                            evidence += benchProof.articleId
                            evidence += benchProof.sourceArticleIds
                            null
                        }
                    }
                }.sortedWith(compareBy<TeamLossCandidate> { it.appearanceAtNanos }.thenBy { it.appearanceArticleId })
            val survivingAfterZero = if (count.count == 0) clean.filterIsInstance<TeamLossObservation.Alive>()
                .firstOrNull { it.atNanos > count.atNanos } else null
            // A side cannot have zero survivors and then show positive HP. Do not assign that contradiction
            // to an earlier departed actor just because the replacement is independently still alive.
            if (survivingAfterZero != null) {
                evidence += survivingAfterZero.articleId
                alive.values.flatten().firstOrNull { it.articleId == survivingAfterZero.articleId }
                    ?.let { evidence += it.identityIds }
            }
            // A first identity after the count leaves an earlier actor unknown. Seeing all three
            // distinct team members by this loss exhausts that uncertainty without backdating an identity.
            val first = appearances.firstOrNull()
            val openingCovered = opening != null && before.articleId == opening.initialCountId &&
                first?.key != null && first.identities.any { it.articleId == opening.firstBadgeId && it.atNanos <= count.atNanos }
            if (openingCovered) evidence += requireNotNull(opening).evidenceIds
            // The full opening badge and a near-immediate exact native name
            // can describe the same uninterrupted lead. A bare/fuzzy name,
            // a later handoff, or known survival cannot bridge this gap.
            val firstNativeBadge = first?.identities?.firstOrNull()?.takeIf { badge ->
                badge.exactNativeBadge && badge.speciesId != null &&
                    badge.atNanos - before.atNanos in 0..SECOND && badge.atNanos < count.atNanos &&
                    before.count == 3 && count.count == 2 && interval.size == 1 &&
                    candidates.singleOrNull()?.appearanceArticleId == badge.articleId
            }
            val initialGap = before.atNanos < (first?.at ?: Long.MAX_VALUE) &&
                !openingCovered && firstNativeBadge == null
            val knownTeamSize = appearances.filter { it.at <= count.atNanos }.mapNotNull { it.key }.distinct().size
            // The first species may have been read after the opening badge. Later proof of
            // both other members being alive accounts for all slots in a three-member team.
            val otherSurvivors = if (initialGap && knownTeamSize < 3 && before.count == 3 &&
                count.count == 2 && candidates.size == 1 && appearances.all { it.key != null } &&
                appearances.map { it.key }.distinct().size == 3) {
                val lostKey = speciesKey(candidates.single().speciesName)
                alive.filterKeys { it != lostKey }.values.mapNotNull { proofs ->
                    proofs.firstOrNull { it.at > count.atNanos }
                }
            } else emptyList()
            if (otherSurvivors.size == 2) otherSurvivors.forEach { proof ->
                evidence += proof.articleId
                evidence += proof.identityIds
            }
            losses += Loss(before, count, candidates,
                (initialGap && knownTeamSize != 3 && otherSurvivors.size != 2) || interval.any { it.key == null } ||
                    conflictingCountTimes.any { it > before.atNanos && it <= count.atNanos },
                survivingAfterZero != null,
                evidence, entrantHpIds)
        }
        resolveUniqueAssignments(losses)
        return losses.map { loss -> TeamLossResolution(
            loss.after.articleId, loss.after.atNanos, loss.before.count, loss.after.count,
            loss.candidates,
            loss.resolvedCandidates.singleOrNull().takeIf { loss.before.count - loss.after.count == 1 },
            loss.evidence.sorted(), loss.resolvedCandidates, loss.replacementHpIds,
        ) }
    }

    private const val SECOND = 1_000_000_000L

    private fun appearances(identities: List<TeamLossObservation.Identity>): List<Appearance> {
        val result = mutableListOf<Appearance>()
        for ((at, group) in identities.groupBy { it.atNanos }) {
            val keys = group.map { speciesKey(it.speciesName) }.distinct()
            val dex = group.mapNotNull { it.speciesId }.distinct()
            val key = keys.singleOrNull()?.takeIf { it.isNotBlank() && dex.size <= 1 }
            val prior = result.lastOrNull()
            val previousDex = prior?.identities?.mapNotNull { it.speciesId }?.distinct().orEmpty()
            val compatible = key != null && key == prior?.key &&
                (previousDex + dex).distinct().size <= 1
            if (compatible) prior!!.identities += group else {
                prior?.until = at
                // Contradictory same-species IDs create an unknown interval, not a different actor by assumption.
                val conflictingId = key != null && key == prior?.key && (previousDex + dex).distinct().size > 1
                result += Appearance(at, key = key.takeUnless { conflictingId }, identities = group.toMutableList())
            }
        }
        return result
    }

    /**
     * A three-member team has at most three losses, even when intermediate counts were missed.
     * Assign unordered owner sets of the observed cardinality, then retain only owners present in
     * every consistent assignment. Never split a skipped count into invented events or an order.
     */
    private fun resolveUniqueAssignments(losses: List<Loss>) {
        // Impossible or contradicted losses must remain constraints. Dropping them could let a
        // connected loss claim an actor despite no joint explanation of the observed counts.
        val pending = losses.toMutableList()
        while (pending.isNotEmpty()) {
            val component = mutableListOf(pending.removeAt(0))
            val keys = component.first().candidates.mapTo(mutableSetOf()) { speciesKey(it.speciesName) }
            do {
                val connected = pending.filter { loss -> loss.candidates.any { speciesKey(it.speciesName) in keys } }
                pending.removeAll(connected.toSet())
                component += connected
                connected.flatMap { it.candidates }.forEach { keys += speciesKey(it.speciesName) }
            } while (connected.isNotEmpty())
            val guaranteed = component.map { mutableSetOf<String>() }
            val chosen = arrayOfNulls<Set<String>>(component.size)
            var completions = 0
            fun visit(index: Int, used: Set<String>) {
                if (index == component.size) {
                    chosen.forEachIndexed { i, keys ->
                        if (completions == 0) guaranteed[i] += requireNotNull(keys)
                        else guaranteed[i].retainAll(requireNotNull(keys))
                    }
                    completions++
                    return
                }
                val loss = component[index]
                if (loss.contradicted) return
                val delta = loss.before.count - loss.after.count
                val keys = loss.candidates.map { speciesKey(it.speciesName) }.filter { it !in used }
                // Each omitted owner occupies a distinct unknown slot in this interval. Unknown
                // slots may fill only an explicitly incomplete history; they never become names.
                val knownSizes = if (loss.incomplete) 0..minOf(delta, keys.size) else delta..delta
                for (size in knownSizes) for (owners in ownerSets(keys, size)) {
                    chosen[index] = owners
                    visit(index + 1, used + owners)
                }
            }
            visit(0, emptySet())
            if (completions == 0) continue // Conflicting losses cannot make one actor faint twice.
            val proof = component.flatMap { it.evidence }.toSet()
            component.forEachIndexed { index, loss ->
                loss.resolvedCandidates = loss.candidates.filter { speciesKey(it.speciesName) in guaranteed[index] }
                if (loss.resolvedCandidates.isNotEmpty()) loss.evidence += proof
            }
        }
    }

    private fun ownerSets(keys: List<String>, size: Int): List<Set<String>> {
        if (size > keys.size) return emptyList()
        val result = mutableListOf<Set<String>>()
        val chosen = linkedSetOf<String>()
        fun choose(start: Int) {
            if (chosen.size == size) {
                result += chosen.toSet()
                return
            }
            for (index in start..keys.size - (size - chosen.size)) {
                chosen += keys[index]
                choose(index + 1)
                chosen -= keys[index]
            }
        }
        choose(0)
        return result
    }
}
