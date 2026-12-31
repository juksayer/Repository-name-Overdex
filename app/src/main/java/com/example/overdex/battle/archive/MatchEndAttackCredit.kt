package com.example.overdex.battle.archive

import com.example.overdex.data.HistoricalCatalogue
import android.content.Context
import com.example.overdex.battle.audio.CryReferenceCatalog
import com.example.overdex.battle.audio.CryWaveformAcceptance
import com.example.overdex.battle.audio.CryWaveformMatcher
import com.example.overdex.battle.audio.CryWaveformReference
import com.example.overdex.battle.audio.SimultaneousMoveAudio
import com.example.overdex.battle.audio.StatChangeSoundMatcher
import com.example.overdex.battle.audio.WavPcm16
import com.example.overdex.battle.audio.statSoundSha256
import com.example.overdex.battle.inference.DepartureCryFaint
import com.example.overdex.battle.inference.FastMoveUseEvidence
import com.example.overdex.battle.inference.LiveFinishingHitResolver
import com.example.overdex.battle.inference.TerminalExchangeEvidence
import com.example.overdex.battle.inference.VerifiedHpFaintResolver
import com.example.overdex.battle.observation.ChargedImpactHpWatchPolicy
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import com.example.overdex.battle.replay.ReplayAudioFragment
import com.example.overdex.battle.replay.ReplayAudioReference
import com.example.overdex.battle.replay.ReplayCryMatch
import com.example.overdex.battle.replay.ReplayMissingTickFinish
import com.example.overdex.battle.replay.ReplayPartialCryCandidate
import com.example.overdex.battle.replay.ReplayPartialCryRecovery
import com.example.overdex.battle.replay.ReplayRecoveredCry
import java.io.File
import java.io.InputStream

/** Completed-match inference. Never use simulated swings as attack occurrences. */
internal object MatchEndAttackCredit {
    const val BASIS = "MATCH_END_LAST_PERFORMED_ATTACK"
    const val FOLLOWUP_BASIS = "MATCH_END_INFERRED_POST_CHARGE_FAST_MOVE"
    const val GATE_SOURCE = "MATCH_MOVE_PUBLICATION_GATE"
    // Gate revisions can share the result frame's capture clock. The newer
    // publication decides readiness even if an archive's rows are reordered.
    private fun gateState(rows: Sequence<ArchivedRealityArticle>): String? {
        val order = compareBy<ArchivedRealityArticle> { it.monotonicTimeNanos ?: Long.MIN_VALUE }
            .thenBy { it.recordedAt }.thenBy { it.sequenceNumber ?: Long.MIN_VALUE }
        val gates = rows.filter { it.sourceId == GATE_SOURCE }.toList()
        val latest = gates.maxWithOrNull(order) ?: return null
        val samePublication = gates.filter { order.compare(it, latest) == 0 }
        val states = samePublication.map { (it.payload as? ArchivedRawText)?.value ?: "UNRESOLVED" }.toSet()
        if (states.size == 1) return states.single()
        // A result and its completed drain can be published in one millisecond.
        // Advance the stage only for rows anchored to the same predecessor.
        if (samePublication.map { it.predecessorIds }.distinct().size != 1) return "UNRESOLVED"
        return when {
            states.any { it !in setOf("WAITING_FOR_RESULT", "PENDING", "DRAINED", "UNRESOLVED") } -> "UNRESOLVED"
            "UNRESOLVED" in states -> "UNRESOLVED"
            "DRAINED" in states -> "DRAINED"
            else -> "PENDING"
        }
    }

    internal fun ready(archive: MatchArchive, requireMarker: Boolean = false): Boolean {
        val rows = archive.articles.asSequence().filter { it.matchId == archive.matchId }
        if (rows.none { it.payload is ArchivedMatchEnded }) return false
        val gate = gateState(rows)
        return if (gate == null) !requireMarker else gate == "DRAINED"
    }

    private const val AUDIO_WINDOW = 15_000_000_000L
    private const val CRY_ENTRY_WINDOW = 3_000_000_000L

    fun review(context: Context, archive: MatchArchive, openArchive: (() -> InputStream?)? = null): MatchArchive {
        val catalogue = HistoricalCatalogue.resolve(context, archive) ?: return archive
        return reviewWith(context, archive, catalogue, openArchive)
    }

    fun reviewWith(context: Context, archive: MatchArchive, catalogue: HistoricalCatalogue,
                   openArchive: (() -> InputStream?)? = null): MatchArchive {
        require(catalogue.matches(archive))
        fun read(audio: ArchivedAudioCaptured): ByteArray? {
            if (!audio.sha256.matches(Regex("[0-9a-f]{64}"))) return null
            val file = File(context.filesDir, "artifacts/audio/sha256/${audio.sha256}.wav")
            if (!file.isFile || file.length() != audio.byteCount) return null
            return runCatching { file.readBytes() }.getOrNull()
        }
        val moves by lazy {
            context.assets.open("fast_move_sounds/manifest.json").bufferedReader().use {
                org.json.JSONObject(it.readText()).getJSONArray("references")
            }
        }
        fun loadMove(name: String, hash: String): ReplayAudioReference? {
            val ref = (0 until moves.length()).map(moves::getJSONObject).firstOrNull {
                it.getString("moveName").equals(name, true) && it.getString("sha256") == hash
            } ?: return null
            val bytes = context.assets.open("fast_move_sounds/${ref.getString("file")}").use { it.readBytes() }
            if (statSoundSha256(bytes) != hash) return null
            return WavPcm16.decodeBundledReference(bytes)?.let { ReplayAudioReference(name, false, null, hash, it) }
        }
        val catalog by lazy { CryReferenceCatalog.load(context) }
        val loaded = mutableMapOf<Int, ReplayAudioReference?>()
        fun references(participants: Set<Int>) = participants.mapNotNull { id ->
            loaded.getOrPut(id) {
                val ref = catalog.referencesFor(id).firstOrNull() ?: return@getOrPut null
                val bytes = catalog.openVerified(context, ref) ?: return@getOrPut null
                val pcm = WavPcm16.decodeBundledReference(bytes) ?: return@getOrPut null
                ReplayAudioReference("cry-$id", false, id, ref.sha256, pcm)
            }
        }
        fun moveClip(audio: ArchivedAudioCaptured) = read(audio) ?: if (archive.mediaIncluded && openArchive != null)
            retainedFastMoveClip(audio, openArchive) else null
        val resolved = resolve(archive, images = TerminalBarImages(context.filesDir, openArchive.takeIf { archive.mediaIncluded }),
            simultaneousSounds = { rows, player, opponent, from, until ->
            SimultaneousMoveAudio.measure(rows, player, opponent, from, until, ::loadMove,
                openArchive = openArchive.takeIf { archive.mediaIncluded }, read = ::read)
        }, laterSound = { rows, known, use, cry ->
            laterMatchEndSound(rows, known, use, cry, ::loadMove, ::moveClip)
        }, checkWholeCry = { clips, participants, victim, window ->
            val lineup = references(participants)
            if (lineup.size != participants.size) null else wholeCryFromClips(clips, lineup, victim, window, ::read)
        }) { clips, participants, victim ->
            if (clips.isEmpty()) null else cryFromClips(clips, references(participants), victim, ::read)
        }
        return MatchEndRepeatedFastName.reviewWith(resolved, catalogue, { path -> context.assets.open(path).use { it.readBytes() } }, ::moveClip)
    }

    internal fun cryFromClips(clips: List<ArchivedRealityArticle>, references: List<ReplayAudioReference>,
        victim: Int, read: (ArchivedAudioCaptured) -> ByteArray?): ReplayPartialCryCandidate? {
        var adjacent: ReplayPartialCryRecovery.Window? = null
        for (row in clips.asReversed()) {
            val audio = row.payload as ArchivedAudioCaptured
            if (audio.byteCount !in 44..2_880_044 || audio.mediaType != "audio/wav") continue
            val bytes = read(audio) ?: continue
            if (bytes.size.toLong() != audio.byteCount || statSoundSha256(bytes) != audio.sha256) continue
            val pcm = WavPcm16.decode(bytes) ?: continue
            val window = ReplayPartialCryRecovery.Window(StatChangeSoundMatcher.mono8k(pcm), row.articleId,
                row.monotonicTimeNanos!!, audio.sha256)
            val pair = listOfNotNull(window, adjacent?.takeIf { it.at - window.at in 0..4_000_000_000L })
            val matches = ReplayPartialCryRecovery.measureWindows(pair, references)
            adjacent = window
            matches.singleOrNull { it.speciesId == victim }?.let { return it }
        }
        return null
    }

    internal fun wholeCryFromClips(clips: List<ArchivedRealityArticle>, references: List<ReplayAudioReference>,
        victim: Int, window: LongRange, read: (ArchivedAudioCaptured) -> ByteArray?): ReplayRecoveredCry? {
        val lineup = references.mapNotNull { ref -> ref.speciesId?.let { CryWaveformReference(it, ref.sha256, ref.audio) } }
        if (window.isEmpty() || lineup.size != references.size || lineup.size !in 2..6 ||
            lineup.map { it.speciesId }.toSet().size != lineup.size || lineup.none { it.speciesId == victim }) return null
        val matcher = CryWaveformMatcher(lineup)
        val sampleNanos = 1_000_000_000L / CryWaveformMatcher.RATE
        val matches = clips.mapNotNull { row ->
            val audio = row.payload as? ArchivedAudioCaptured ?: return@mapNotNull null
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            if (audio.captureSource != "PLAYBACK_POKEMON_GO" || audio.mediaType != "audio/wav" ||
                audio.byteCount !in 44..2_880_044 || audio.durationNanos !in 1..4_000_000_000L ||
                at > window.last || at + audio.durationNanos <= window.first) return@mapNotNull null
            val bytes = read(audio) ?: return@mapNotNull null
            if (bytes.size.toLong() != audio.byteCount || statSoundSha256(bytes) != audio.sha256) return@mapNotNull null
            val pcm = WavPcm16.decode(bytes) ?: return@mapNotNull null
            if (pcm.channelCount != audio.channelCount || pcm.sampleRateHz != audio.sampleRateHz) return@mapNotNull null
            val mono = StatChangeSoundMatcher.mono8k(pcm)
            if (mono.size > CryWaveformMatcher.MAX_QUERY_SAMPLES ||
                kotlin.math.abs(mono.size * sampleNanos - audio.durationNanos) >= sampleNanos) return@mapNotNull null
            val first = ((maxOf(0L, window.first - at) + sampleNanos - 1) / sampleNanos).toInt()
            val until = minOf(mono.size.toLong(), (window.last - at) / sampleNanos).toInt()
            if (until <= first) return@mapNotNull null
            val fits = matcher.measureMono8k(mono.copyOfRange(first, until))
            if (fits.size != lineup.size) return@mapNotNull null
            val fit = CryWaveformAcceptance.select(fits).singleOrNull { it.speciesId == victim } ?: return@mapNotNull null
            val fragment = ReplayAudioFragment(row.articleId, at, audio.sha256, fit.referenceSha256,
                first * sampleNanos + fit.offsetNanos, 0, fit.durationNanos, fit.correlation)
            ReplayRecoveredCry(victim, fragment.estimatedOnsetNanos, fit.durationNanos, listOf(fragment))
        }
        val strongest = matches.maxByOrNull { it.fragments.single().correlation } ?: return null
        // Overlapping recordings of one occurrence share a source time. Two
        // separate qualified occurrences leave the terminal cry ambiguous.
        return strongest.takeIf { best -> matches.all { other ->
            other.estimatedOnsetNanos < best.estimatedOnsetNanos + best.referenceDurationNanos &&
                best.estimatedOnsetNanos < other.estimatedOnsetNanos + other.referenceDurationNanos
        } }
    }

    fun resolve(archive: MatchArchive,
        laterSound: (List<ArchivedRealityArticle>, ArchivedFastMoveIdentified, Long, Long) -> MatchEndFastSound? = { _, _, _, _ -> null },
        checkWholeCry: (List<ArchivedRealityArticle>, Set<Int>, Int, LongRange) -> ReplayRecoveredCry? = { _, _, _, _ -> null },
        simultaneousSounds: SimultaneousSoundLookup? = null,
        images: TerminalBarImages? = null,
        checkCry: (List<ArchivedRealityArticle>, Set<Int>, Int) -> ReplayPartialCryCandidate? = { _, _, _ -> null }
    ): MatchArchive {
        if (!ready(archive)) return archive
        val evidence = FinishingCreditContract.review(archive)
        val resolved = resolveTerminal(evidence, laterSound, checkWholeCry, simultaneousSounds, checkCry)
        val named = FinishingCreditContract.nameExistingUses(resolved, images)
        return ReplacementFastCredit.review(named, laterSound)
    }

    /** No media reads; shared evidence adjudication at completed Match publication. */
    internal fun afterDrain(archive: MatchArchive, images: TerminalBarImages? = null) = FinishingCreditContract.nameExistingUses(
        resolveTerminal(archive, { _, _, _, _ -> null }, { _, _, _, _ -> null }, null, { _, _, _ -> null }), images
    )

    private fun resolveTerminal(archive: MatchArchive,
        laterSound: (List<ArchivedRealityArticle>, ArchivedFastMoveIdentified, Long, Long) -> MatchEndFastSound?,
        checkWholeCry: (List<ArchivedRealityArticle>, Set<Int>, Int, LongRange) -> ReplayRecoveredCry?,
        simultaneousSounds: SimultaneousSoundLookup?,
        checkCry: (List<ArchivedRealityArticle>, Set<Int>, Int) -> ReplayPartialCryCandidate?
    ): MatchArchive {
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
            .sortedWith(compareBy({ it.monotonicTimeNanos }, { it.sequenceNumber }, { it.articleId }))
        val result = rows.lastOrNull { it.payload is ArchivedMatchEnded } ?: return archive
        if (rows.any { it.sourceId == MatchEndConcession.SOURCE }) return archive
        // GOOD EFFORT is also displayed after a double knockout. Resolve the two
        // departures together before limiting either team to two losses.
        if ((result.payload as ArchivedMatchEnded).result == "LOSS") {
            MatchEndSimultaneousFaint.resolve(archive, rows, result, simultaneousSounds)?.let { return it }
        }
        val winning = when (result.payload.result) {
            "WIN" -> "PLAYER"
            "LOSS" -> "OPPONENT"
            else -> return archive
        }
        val losing = if (winning == "PLAYER") "OPPONENT" else "PLAYER"
        val end = result.monotonicTimeNanos!!
        val before = rows.takeWhile { it.monotonicTimeNanos!! <= end }
        // Review saved fallback credit without changing the witnessed rows.
        val byId = before.groupBy { it.articleId }.mapValues { (_, copies) -> copies.singleOrNull() }
        val withdrawals = archive.articles.filter {
            it.matchId == archive.matchId && it.payload is ArchivedFinishingHitCredited
        }.associateBy { (it.payload as ArchivedFinishingHitCredited).faintArticleId }.values.mapNotNull { saved ->
            val old = saved.payload as ArchivedFinishingHitCredited
            if (!old.valid || old.basis != BASIS || result.articleId !in saved.evidenceReferences.orEmpty())
                return@mapNotNull null
            val faint = byId[old.faintArticleId]
            val loss = faint?.payload as? ArchivedActivePokemonFaintedWitnessed
            val at = faint?.monotonicTimeNanos
            // A legacy charge timestamp is its release unless separate evidence
            // anchors the faint. A living bar during the windup isn't a veto.
            val survivalAfterCharge = if (old.moveKind == "CHARGED" && loss?.side == old.damagedSide) {
                survivedCharge(before, old.damagedSide, old.recipientSpeciesName, old.moveSourceAtNanos)
            } else null
            val survival = survivalAfterCharge ?: if (at != null && loss?.side == old.damagedSide &&
                (old.moveKind == "FAST" || loss.basis != BASIS || at > old.moveSourceAtNanos))
                survivingRecipient(before, old.damagedSide, old.recipientSpeciesName, maxOf(at, old.landingAtNanos))
            else null
            val departure = old.cryArticleId?.let(byId::get)?.takeIf { row ->
                val cry = row.payload as? ArchivedBattleCryLocalized
                cry != null && cry.speciesId == loss?.speciesId && row.monotonicTimeNanos == at
            } ?: faint?.takeIf(::hasTimedFaint)
            val tooEarly = old.moveKind == "FAST" && outsideFastFinishWindow(
                old.moveSourceAtNanos, departure?.monotonicTimeNanos,
                fastMoveIdentity(before, old.attackingSide, old.attackerSpeciesName, old.moveName))
            if (survival == null && !tooEarly && !hasLaterChargeCue(before, old.moveSourceAtNanos, end, old.moveKind))
                return@mapNotNull null
            val refs = listOfNotNull(survival?.articleId, departure?.articleId?.takeIf { tooEarly })
            saved.copy(articleId = "${saved.articleId}:withdrawn", recordedAt = rows.maxOf { it.recordedAt },
                predecessorIds = (saved.predecessorIds + refs).distinct(),
                evidenceReferences = (saved.evidenceReferences.orEmpty() + refs).distinct(),
                payload = old.copy(valid = false))
        }
        if (withdrawals.isNotEmpty()) return archive.copy(articles = archive.articles + withdrawals)
        val identities = before.mapNotNull { row -> activeIdentity(row.payload, losing)?.let { row to it } }
        val (identitySource, target) = identities.lastOrNull() ?: return archive
        val prior = identities.indexOfLast { !it.second.speciesName.equals(target.speciesName, true) }
        val entry = identities[prior + 1].first
        val exchange = before.dropWhile { it.monotonicTimeNanos!! < entry.monotonicTimeNanos!! }
        val faint = exchange.lastOrNull { (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.let { p ->
            p.side == losing && p.speciesName.equals(target.speciesName, true) } == true }
        // A real decrease leaves a teammate, and older 1 → 0 readings are sensor errors.
        // The ordinary exchange resolver already reviewed this loss. The later result cannot
        // turn a cited count transition into the terminal attack against that same appearance.
        if ((faint?.payload as? ArchivedActivePokemonFaintedWitnessed)?.basis == "${losing}_POKE_BALL_COUNT_DECREASE" &&
            (faint.predecessorIds + faint.evidenceReferences.orEmpty()).any { id ->
                byId[id]?.let { it.sourceId == "${losing}_POKE_BALLS_WITNESS" && nativeBallCount(it, losing) != null } == true
            }) return archive
        val priorDecision = faint?.let { loss -> archive.articles.lastOrNull {
            it.matchId == archive.matchId && (it.payload as? ArchivedFinishingHitCredited)?.faintArticleId == loss.articleId
        } }
        val previous = priorDecision?.payload as? ArchivedFinishingHitCredited
        if (previous != null && (!previous.valid || previous.moveKind != "UNKNOWN")) return archive
        // A saved terminal faint without credit is not a completed cause decision.
        // Reuse its original qualified cry and do not synthesize another loss.
        val savedEndingCry = faint?.takeIf {
            it.sourceId == "MATCH_END_INTERPRETER" &&
                (it.payload as ArchivedActivePokemonFaintedWitnessed).basis == BASIS &&
                result.articleId in it.evidenceReferences.orEmpty()
        }?.let { loss -> loss.evidenceReferences.orEmpty().mapNotNull(byId::get).singleOrNull {
            val cry = it.payload as? ArchivedBattleCryLocalized
            it.sourceId == "MATCH_END_AUDIO_REVIEW" && cry?.speciesId != null &&
                cry.speciesId == (loss.payload as ArchivedActivePokemonFaintedWitnessed).speciesId &&
                it.monotonicTimeNanos == loss.monotonicTimeNanos
        } }
        if (faint != null && (faint.payload as ArchivedActivePokemonFaintedWitnessed).basis == BASIS &&
            (savedEndingCry == null || previous != null)) return archive

        val lastAttack = exchange.lastOrNull { row ->
            (faint == null || row.monotonicTimeNanos!! <= faint.monotonicTimeNanos!!) && when (val p = row.payload) {
                is ArchivedFastMoveUseObserved -> p.attackingSide == winning && p.damagedSide == losing
                is ArchivedChargedMoveEnergySpent -> p.side == winning
                else -> false
            }
        }
        // A prior combatant's attack can precede an entire charge sequence. Start
        // the sound check from the independently credited appearance in that case.
        val upgrade = if (priorDecision != null && previous != null &&
            (previous.basis == LiveFinishingHitResolver.FINAL_CRY_OWNER || previous.basis == TerminalExchangeEvidence.FAST))
            ownerSound(before, faint, priorDecision, previous, winning, target, lastAttack, laterSound)
        else null
        val move = upgrade?.decision ?: lastAttack ?: return archive
        if (upgrade == null && !FinishingCreditContract.uncontested(exchange, move, winning, losing,
                faint?.monotonicTimeNanos ?: end)) return archive
        val use = move.payload as? ArchivedFastMoveUseObserved
        val charge = move.payload as? ArchivedChargedMoveEnergySpent
        if (upgrade == null && hasLaterChargeCue(exchange, move.monotonicTimeNanos!!, end, if (charge == null) "FAST" else "CHARGED"))
            return archive
        val owner = upgrade?.owner ?: charge?.speciesName ?: use?.attackerSpeciesName ?: before.asReversed().asSequence()
            .filter { it.monotonicTimeNanos!! <= move.monotonicTimeNanos!! }
            .mapNotNull { activeIdentity(it.payload, winning)?.speciesName }.firstOrNull() ?: return archive
        // A competing use cannot replace a final-cry owner when the use's own
        // appearance reference identifies a different attacker.
        if (previous?.basis == LiveFinishingHitResolver.FINAL_CRY_OWNER && use?.appearanceId != null) {
            val actor = byId[use.appearanceId]?.payload as? ArchivedPlayerActiveIdentityResolved
            if (actor != null && (winning != "PLAYER" || !actor.speciesName.equals(owner, true))) return archive
        }
        // The final ball remains lit. Keep unusable readings in the archive, outside the lookback decision.
        val count = exchange.lastOrNull { nativeBallCount(it, losing) != null }
        val lastBall = count?.let { nativeBallCount(it, losing) } == 1
        val useAt = upgrade?.sound?.measured?.excerptAtNanos ?: move.monotonicTimeNanos!!
        val targetId = identities.asSequence().drop(prior + 1).mapNotNull { it.second.speciesId }.lastOrNull()
        val participants = before.mapNotNull { (it.payload as? ArchivedActivePokemonSpeciesWitnessed)?.speciesId }.toSet()
        val recovered: ReplayCryMatch? = if (faint == null && targetId != null && lastBall && participants.size in 2..6) {
            val clips = exchange.filter { row ->
                val p = row.payload as? ArchivedAudioCaptured
                p != null && p.captureSource == "PLAYBACK_POKEMON_GO" && p.durationNanos in 1..4_000_000_000L &&
                    row.monotonicTimeNanos!! in (end - AUDIO_WINDOW)..end &&
                    row.monotonicTimeNanos + p.durationNanos >= useAt
            }.takeLast(12)
            val partial = checkCry(clips, participants, targetId)?.takeIf { it.estimatedOnsetNanos in useAt..end }
            if (partial != null || clips.isEmpty() || (use != null && !FastMoveUseEvidence.establishesUse(use.evidenceKinds))) partial
            else {
                wholeCryWindow(exchange, entry, result, useAt, losing, winning, target, targetId, charge != null)
                    ?.let { window ->
                        checkWholeCry(clips, participants, targetId, window)?.takeIf { cry ->
                            cry.speciesId == targetId && cry.estimatedOnsetNanos in window &&
                                wholeCryHasNoContradiction(exchange, losing, winning, target, targetId, cry.estimatedOnsetNanos)
                        }
                    }
            }
        } else null
        // Independently measured damage may settle the ending without a cry.
        // This route compares a charged collapse with survival, subsequent moves,
        // concession, interruption and timeout. A result by itself is never evidence
        // of a faint. The result clock is only an upper bound on inferred departure.
        val collapse = if (recovered == null && faint == null && lastBall && charge != null)
            terminalChargeCollapse(archive, before, result, move, winning, owner, losing, target, count!!)
        else null
        // A remaining-team count describes the team, not the time at which
        // the final species first became readable. Its last native reading
        // remains evidence across a late identity announcement.
        val lastNative = before.lastOrNull { it.sourceId == "${losing}_POKE_BALLS_WITNESS" &&
            nativeBallCount(it, losing) != null }
        val followup = if (recovered == null && faint == null && use != null &&
                lastNative?.let { nativeBallCount(it, losing) } == 1)
            terminalFollowup(archive, before, result, move, winning, owner, losing, target, lastNative!!)
        else null
        val at = recovered?.estimatedOnsetNanos ?: faint?.monotonicTimeNanos
            ?: end.takeIf { collapse != null || followup != null } ?: return archive
        if (survivingRecipient(before, losing, target.speciesName, at) != null) return archive
        val chargeSurvival = charge?.let {
            survivedCharge(exchange.takeWhile { it.monotonicTimeNanos!! <= at }, losing, target.speciesName, useAt)
        }
        val identity = when {
            upgrade != null -> upgrade.identity
            chargeSurvival != null -> fastIdentityAfterCharge(before, winning, owner, useAt)
            use != null -> fastMoveIdentity(before, winning, owner)
            else -> null
        }
        val known = identity?.payload as? ArchivedFastMoveIdentified
        val existingCry = upgrade?.cry ?: savedEndingCry ?: if (chargeSurvival != null && faint != null && hasTimedFaint(faint)) {
            faint.evidenceReferences.orEmpty().mapNotNull(byId::get).singleOrNull { row ->
                val cry = row.payload as? ArchivedBattleCryLocalized
                cry != null && cry.speciesId == targetId && row.monotonicTimeNanos == at
            }
        } else null
        val stableExchange = chargeSurvival == null ||
            (!changedAppearance(exchange, winning, owner, useAt, at) &&
                !changedAppearance(exchange, losing, target.speciesName, useAt, at))
        val later = upgrade?.sound ?: if ((recovered != null || existingCry != null) && known != null && stableExchange) {
            laterSound(exchange, known, useAt, at)?.takeIf { sound ->
                val onset = sound.measured.excerptAtNanos
                chargeSurvival == null || (sound.measured.moveName.equals(known.moveName, true) &&
                    onset > useAt && onset < at && !hasLaterChargeCue(exchange, onset, end, "FAST"))
            }
        } else null
        val fast = use != null || later != null
        val moveName = if (fast) known?.moveName?.takeUnless { known.basis.contains("HIGHER_ENERGY_TIE_BREAK_ASSUMPTION") }
            ?: "Unknown Fast Move" else charge?.moveName ?: return archive
        val attackAt = later?.measured?.excerptAtNanos ?: useAt
        val timedFaintAt = recovered?.estimatedOnsetNanos ?: savedEndingCry?.monotonicTimeNanos ?: faint?.takeIf(::hasTimedFaint)?.monotonicTimeNanos
        val newRows = mutableListOf<ArchivedRealityArticle>()
        val recordedThrough = rows.maxOf { it.recordedAt }
        fun derive(key: String, payload: ArchivedTestimonyPayload, refs: List<String>, source: String): ArchivedRealityArticle {
            val ids = refs.distinct()
            return result.copy(articleId = "${result.articleId}:$key", sourceId = source, payload = payload,
                predecessorIds = ids, evidenceReferences = ids, sequenceNumber = null, confidence = null, recordedAt = recordedThrough,
                perceivedAt = result.perceivedAt - (end - at) / 1_000_000, monotonicTimeNanos = at).also(newRows::add)
        }
        val cry = recovered?.let { c ->
            val fragment = c.fragments.first()
            derive("ending-cry", ArchivedBattleCryLocalized(c.speciesId, fragment.referenceSha256,
                c.fragments.minOf { it.correlation }, c.fragments.sumOf { it.durationNanos },
                if (c is ReplayRecoveredCry) "match-end-full-waveform-v1" else "partial-cry-fragments"),
                c.fragments.map { it.articleId }, "MATCH_END_AUDIO_REVIEW")
        } ?: existingCry
        val evidence = listOfNotNull(result.articleId, move.articleId, entry.articleId, identitySource.articleId, count?.articleId, cry?.articleId) +
            collapse.orEmpty().map { it.articleId } + followup?.sources.orEmpty().map { it.articleId }
        val loss = faint ?: derive("ending-faint", ArchivedActivePokemonFaintedWitnessed(losing, target.speciesName,
            targetId, BASIS), evidence, "MATCH_END_INTERPRETER")
        // The best-supported move identity need not identify the lethal attack
        // occurrence. A post-charge sliver followed by a supported Fast Move
        // and a win/loss can select the mechanism, not its exact hit clock.
        // UNKNOWN here intentionally preserves that distinction.
        if (followup != null) {
            derive("ending-credit", ArchivedFinishingHitCredited(loss.articleId, winning, owner, losing,
                target.speciesName, followup.name, "UNKNOWN", move.articleId, FOLLOWUP_BASIS, useAt, end),
                evidence + loss.articleId, "FINISHING_HIT_INTERPRETER")
            return archive.copy(articles = archive.articles + newRows)
        }
        // A recent nonlethal receipt can be too old to be the actual finishing
        // occurrence, yet the uninterrupted depleting exchange identifies its
        // mechanism. Preserve the cry clock, not an invented lethal use.
        if (use != null && later == null && cry != null && timedFaintAt == at &&
            outsideFastFinishWindow(attackAt, timedFaintAt, identity, strict = true) && lastNative != null) {
            val inferred = terminalFastDeparture(before, result, move, identity, owner, winning, target.copy(speciesId = targetId), losing,
                lastNative, at)
            if (inferred != null) {
                derive("ending-credit", ArchivedFinishingHitCredited(loss.articleId, winning, owner, losing,
                    target.speciesName, inferred.name, "UNKNOWN", move.articleId, TerminalExchangeEvidence.FAST,
                    useAt, at, cry.articleId), evidence + loss.articleId + inferred.sources.map { it.articleId },
                    "FINISHING_HIT_INTERPRETER")
                return archive.copy(articles = archive.articles + newRows)
            }
        }
        val graceContradicted = later == null && timedFaintAt != null && use != null &&
            // Losing the duration witness cannot turn an earlier nonlethal receipt into a KO.
            (outsideFastFinishWindow(attackAt, timedFaintAt, identity, strict = true) ||
                identity == null && previous?.basis == LiveFinishingHitResolver.FINAL_CRY_OWNER) &&
            before.any { row -> row.monotonicTimeNanos!! in attackAt until timedFaintAt && when (val p = row.payload) {
                is ArchivedCompleteHpBarObserved -> p.side == losing && p.status == "LIVE_COLOR" &&
                    p.liveColumns > 0 && (row.confidence ?: 0f) >= .9f
                is ArchivedActiveHpBarDamageTickMeasured -> p.damagedSide == losing && p.afterFraction > 0f
                is ArchivedActiveHpBarMeasured -> p.side == losing && p.filledFraction > 0f &&
                    (row.confidence ?: 0f) >= .8f && p.fillColor in setOf("GREEN", "YELLOW", "RED")
                else -> false
            } }
        if ((chargeSurvival != null && later == null) || graceContradicted ||
            (fast && outsideFastFinishWindow(attackAt, timedFaintAt, identity))) {
            // A qualified cry still establishes the faint when the surviving HP or timing rules out the earlier attack.
            return if (newRows.isEmpty()) archive else archive.copy(articles = archive.articles + newRows)
        }
        val measured = later?.let { derive("ending-move-audio", it.measured, it.sources + loss.articleId, "MATCH_END_AUDIO_REVIEW") }
        derive("ending-credit", ArchivedFinishingHitCredited(loss.articleId, winning, owner, losing, target.speciesName,
            moveName, if (fast) "FAST" else "CHARGED", measured?.articleId ?: move.articleId, BASIS, attackAt,
            // The release is an anchor, not an observed landing. Replay uses its
            // already-prepared charge impact estimate; the faint remains bounded by result.
            if (collapse != null) useAt else at, cry?.articleId),
            evidence + listOfNotNull(loss.articleId, measured?.articleId, chargeSurvival?.articleId, identity?.articleId.takeIf { fast }),
            "FINISHING_HIT_INTERPRETER")
        return archive.copy(articles = archive.articles + newRows)
    }

    /**
     * A species-independent route for an otherwise unresolved final charged
     * collapse. Orange is pending, not committed HP: require the same complete
     * rail before and after the named charge, repeated depleted live colour,
     * one remaining ball and a decisive result. Later real survival, another
     * attack, switch, shield, timeout or quit competes with this explanation.
     * Return only source articles; do not invent an empty rail or a cry.
     */
    private fun terminalChargeCollapse(
        archive: MatchArchive, rows: List<ArchivedRealityArticle>, result: ArchivedRealityArticle,
        move: ArchivedRealityArticle, winning: String, owner: String, losing: String,
        target: ArchivedActivePokemonSpeciesWitnessed, count: ArchivedRealityArticle
    ): List<ArchivedRealityArticle>? {
        val at = move.monotonicTimeNanos ?: return null
        val end = result.monotonicTimeNanos ?: return null
        if (end - at !in 1..AUDIO_WINDOW || count.sourceId != "${losing}_POKE_BALLS_WITNESS" ||
            count.monotonicTimeNanos!! > at || TerminalExchangeEvidence.timeout(archive) != null ||
            ReplayEndingAnnouncementCrops.recentPlayerSurrender(rows, result) != null ||
            changedAppearance(rows, winning, owner, at, end) ||
            changedAppearance(rows, losing, target.speciesName, at, end) ||
            !FinishingCreditContract.uncontested(rows, move, winning, losing, end)) return null
        val ownerAt = rows.lastOrNull { it.monotonicTimeNanos!! <= at && activeIdentity(it.payload, winning) != null }
            ?.let { activeIdentity(it.payload, winning) }
        if (!ownerAt?.speciesName.equals(owner, true)) return null
        val tail = rows.filter { it.monotonicTimeNanos!! > at }
        if (tail.any { row ->
                when (val p = row.payload) {
                    is ArchivedChargedMoveEnergySpent -> true
                    is ArchivedFastMoveUseObserved -> FastMoveUseEvidence.establishesUse(p.evidenceKinds)
                    is ArchivedActivePokemonFaintedWitnessed -> true
                    is ArchivedRawText -> row.sourceId in setOf("ANNOUNCEMENT_WITNESS", "MATCH_OUTCOME_TEXT_WITNESS") &&
                        p.value.trim().trimEnd('!', '.').lowercase() in setOf("opponent has quit the battle",
                            "opponent quit the battle", "opponent has quit", "opponent conceded", "surrender confirmed")
                    else -> false
                }
            }) return null
        fun bar(row: ArchivedRealityArticle): ArchivedCompleteHpBarObserved? {
            val p = row.payload as? ArchivedCompleteHpBarObserved ?: return null
            val w = p.barRight - p.barLeft
            val h = p.barBottom - p.barTop
            return p.takeIf { row.sourceId == "COMPLETE_${losing}_HP_BAR_FRAME_WITNESS" &&
                p.side == losing && (row.confidence ?: 0f) in .9f..1f &&
                p.barLeft >= 0 && p.barTop >= 0 && p.barRight <= p.sourceWidth && p.barBottom <= p.sourceHeight &&
                w >= 40 && h > 0 && w >= 6 * h && p.interiorColumns in 1..w &&
                p.liveColumns >= 0 && p.damageColumns >= 0 && p.liveColumns + p.damageColumns <= p.interiorColumns &&
                p.appearanceStartedAtNanos != null && p.appearanceStartedAtNanos <= row.monotonicTimeNanos!! }
        }
        val prior = rows.asReversed().firstOrNull {
            it.monotonicTimeNanos!! in (at - 3_000_000_000L)..at && bar(it)?.let { b ->
                b.status == "LIVE_COLOR" && b.liveColumns > 1
            } == true
        } ?: return null
        val before = bar(prior)!!
        val profiles = tail.mapNotNull { r -> bar(r)?.let { r to it } }
        if (profiles.any { (_, b) -> b.appearanceStartedAtNanos != before.appearanceStartedAtNanos }) return null
        val depleted = profiles.filter { (r, b) ->
            r.monotonicTimeNanos!! - at <= ChargedImpactHpWatchPolicy.IMPACT_WINDOW_NANOS &&
                b.liveColumns == 0 && b.damageColumns > 0 &&
                (b.status == "DAMAGE_COLOR" || b.coherentDamageColor == true) &&
                kotlin.math.abs(b.interiorColumns - before.interiorColumns) <= 4 &&
                kotlin.math.abs(b.damageColumns - before.liveColumns) <= maxOf(4, before.interiorColumns / 20)
        }
        if (depleted.map { it.first.monotonicTimeNanos }.distinct().size < 2) return null
        val first = depleted.first().first.monotonicTimeNanos!!
        val last = depleted.last().first.monotonicTimeNanos!!
        // A single uncertain column bracketed by consistent orange-only readings
        // is not proof of survival; a later positive reading still vetoes.
        if (profiles.any { (r, b) -> r.monotonicTimeNanos!! >= first && b.liveColumns > 0 &&
                (b.liveColumns > 1 || r.monotonicTimeNanos >= last || b.damageColumns == 0) }) return null
        if (tail.any { r -> r.monotonicTimeNanos!! >= last &&
                (r.payload as? ArchivedActiveHpBarMeasured)?.let { b ->
                    b.side == losing && b.filledFraction > 0f && b.fillColor in setOf("GREEN", "YELLOW", "RED")
                } == true }) return null
        return listOf(prior) + depleted.map { it.first }
    }

    /** Attribute the cause, not a particular lethal occurrence. Same-side native
     * damage receipts, identity, repeated shrinking live edge and a separate
     * final departure can outvote a missed terminal attack sample. */
    private fun terminalFastDeparture(rows: List<ArchivedRealityArticle>, result: ArchivedRealityArticle,
        lastUse: ArchivedRealityArticle, identity: ArchivedRealityArticle?, owner: String, winning: String,
        target: ArchivedActivePokemonSpeciesWitnessed, losing: String, count: ArchivedRealityArticle,
        departed: Long): Followup? {
        val known = identity?.payload as? ArchivedFastMoveIdentified ?: return null
        val at = lastUse.monotonicTimeNanos ?: return null
        val end = result.monotonicTimeNanos ?: return null
        val duration = known.moveDurationNanos
        if (duration !in 500_000_000L..2_500_000_000L || departed - at !in (2 * duration + 1)..minOf(3 * duration, 2_000_000_000L) ||
            end - departed !in 0..AUDIO_WINDOW || known.basis.contains("ASSUMPTION") ||
            nativeBallCount(count, losing) != 1 || count.monotonicTimeNanos!! > at ||
            count.sourceId != "${losing}_POKE_BALLS_WITNESS" ||
            !uniqueCrySide(rows, losing, winning, target, target.speciesId ?: return null, departed) ||
            !wholeCryHasNoContradiction(rows, losing, winning, target, target.speciesId, departed)) return null
        val from = maxOf(departed - 8 * duration, identity.monotonicTimeNanos!!)
        val actor = rows.lastOrNull { r -> r.monotonicTimeNanos!! <= from &&
            (r.payload as? ArchivedActivePokemonSpeciesWitnessed)?.let { it.side == winning && it.speciesName.equals(owner, true) } == true
        } ?: return null
        // Identity testimony, not an older inferred use, establishes an
        // appearance. A fresh same-name badge corroborates the entry; a real
        // new entry or different witnessed species invalidates it.
        if (rows.any { r -> r.monotonicTimeNanos!! in (identity.monotonicTimeNanos!! + 1)..departed &&
                when (val p = r.payload) {
                    is ArchivedActivePokemonSpeciesWitnessed -> p.side == winning &&
                        (r.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" || !p.speciesName.equals(owner, true))
                    is ArchivedActivePokemonFaintedWitnessed -> p.side == winning
                    is ArchivedPlayerActiveIdentityResolved -> winning == "PLAYER" && !p.speciesName.equals(owner, true)
                    else -> false
                } }) return null
        val team = ArchivedPlayerTeamConfiguration(rows)
        if (!team.acceptsConfiguredMove(identity)) return null
        val equipment = if (winning == "PLAYER") team.recordsAt().filter {
            (it.payload as ArchivedPlayerTeamSlotConfigured).speciesName.equals(owner, true)
        } else emptyList()
        if (equipment.any { !(it.payload as ArchivedPlayerTeamSlotConfigured).fastMoveName.equals(known.moveName, true) }) return null
        if (rows.any { r -> r.monotonicTimeNanos!! in from..end && when (val p = r.payload) {
                is ArchivedActivePokemonFaintedWitnessed -> p.side == winning || !p.speciesName.equals(target.speciesName, true)
                is ArchivedChargedMoveEnergySpent, ArchivedAttackIncoming, ArchivedGetReadyWitnessed, ArchivedChargeMoveUsedAnnounced,
                    ArchivedObservationRestartedByUser, ArchivedObservationSessionStoppedByUser, ArchivedScreenIgnoredByUser -> true
                is ArchivedFastMoveIdentified -> p.side == winning && (!p.moveName.equals(known.moveName, true) || !p.speciesName.equals(owner, true))
                is ArchivedRawText -> (r.sourceId in setOf("ANNOUNCEMENT_WITNESS","MATCH_OUTCOME_TEXT_WITNESS") &&
                    (p.value.trim().trimEnd('!', '.').lowercase() in setOf("opponent has quit the battle", "opponent quit the battle",
                        "opponent has quit", "opponent conceded", "surrender confirmed", "time's up", "time’s up") ||
                        p.value.contains("attack incoming", true) || p.value.contains(" used ", true) || p.value.contains("blocked", true)))
                else -> com.example.overdex.battle.replay.isReplayConnectionInterruption(r)
            } }) return null
        if (changedAppearance(rows, winning, owner, from, departed) ||
            changedAppearance(rows, losing, target.speciesName, from, end)) return null
        val range = rows.filter { it.monotonicTimeNanos!! in from..departed }
        val uses = range.filter { r -> (r.payload as? ArchivedFastMoveUseObserved)?.let {
            it.attackingSide == winning && it.damagedSide == losing && FastMoveUseEvidence.establishesUse(it.evidenceKinds)
        } == true }
        if (uses.lastOrNull()?.articleId != lastUse.articleId || uses.any {
                val name = (it.payload as ArchivedFastMoveUseObserved).attackerSpeciesName
                name != null && !name.equals(owner, true)
            }) return null
        val byId = rows.associateBy { it.articleId }
        val receipts = uses.flatMap { r -> (r.predecessorIds + r.evidenceReferences.orEmpty()).mapNotNull(byId::get).filter {
            val p = it.payload as? ArchivedActiveHpBarDamageTickMeasured
            p?.damagedSide == losing && it.monotonicTimeNanos == r.monotonicTimeNanos && p.afterFraction > 0f &&
                p.beforeFraction > p.afterFraction && it.sourceId == "${losing}_ACTIVE_HP_BAR_DAMAGE_TICK_WITNESS"
        } }.distinctBy { it.articleId }
        if (receipts.size < 2) return null
        // If the use didn't carry an actor name, demand a separate persisted
        // energy decision linking that exact occurrence to the same identity.
        val energy = uses.filter { (it.payload as ArchivedFastMoveUseObserved).attackerSpeciesName == null }.map { use ->
            range.singleOrNull { r ->
                val p = r.payload as? ArchivedFastMoveEnergyDerived
                p?.side == winning && p.moveName.equals(known.moveName, true) &&
                    r.monotonicTimeNanos == use.monotonicTimeNanos &&
                    use.articleId in r.predecessorIds && identity.articleId in r.predecessorIds
            } ?: return null
        }
        val bars = range.filter { r -> (r.payload as? ArchivedCompleteHpBarObserved)?.side == losing &&
            r.sourceId == "COMPLETE_${losing}_HP_BAR_FRAME_WITNESS" }
        if (bars.size < 3 || bars.map { it.monotonicTimeNanos }.distinct().size != bars.size) return null
        val first = bars.first().payload as ArchivedCompleteHpBarObserved
        val last = bars.last().payload as ArchivedCompleteHpBarObserved
        if (first.damageColumns != 0 || last.damageColumns <= 0 || last.liveColumns > last.interiorColumns / 10 ||
            first.liveColumns - last.liveColumns < last.liveColumns + last.damageColumns ||
            bars.last().monotonicTimeNanos != at || first.appearanceStartedAtNanos == null) return null
        if (bars.any { r ->
            val p = r.payload as ArchivedCompleteHpBarObserved
            (r.confidence ?: 0f) !in .9f..1f || p.status != "LIVE_COLOR" || p.liveColumns !in 1..p.interiorColumns ||
                p.damageColumns !in 0..(p.interiorColumns - p.liveColumns) || p.appearanceStartedAtNanos != first.appearanceStartedAtNanos ||
                !com.example.overdex.battle.replay.ReplaySliverExchange.whole(p, losing) ||
                !com.example.overdex.battle.replay.ReplaySliverExchange.inBattlePosition(p) ||
                p.sourceWidth != first.sourceWidth || p.sourceHeight != first.sourceHeight ||
                kotlin.math.abs(p.interiorColumns - first.interiorColumns) > 2 ||
                kotlin.math.abs(p.barLeft - first.barLeft) > 4 || kotlin.math.abs(p.barTop - first.barTop) > 24
        } || bars.zipWithNext().any { (a,b) ->
            (b.payload as ArchivedCompleteHpBarObserved).liveColumns > (a.payload as ArchivedCompleteHpBarObserved).liveColumns + 1
        }) return null
        if (rows.any { r -> r.monotonicTimeNanos!! > departed && when (val p = r.payload) {
                is ArchivedCompleteHpBarObserved -> p.side == losing && p.status == "LIVE_COLOR" && p.liveColumns > 0
                is ArchivedActiveHpBarMeasured -> p.side == losing && p.filledFraction > 0f && p.fillColor in setOf("GREEN","YELLOW","RED")
                else -> false
            } }) return null
        return Followup(known.moveName, (listOf(actor, identity, count) + equipment + uses + receipts + energy + bars).distinctBy { it.articleId })
    }

    private data class Followup(val name: String, val sources: List<ArchivedRealityArticle>)

    /** An inferred move, not a measured lethal use. Concession remains possible
     * if no departure was recorded; the visible low bar plus subsequent use
     * supports the attack explanation more than the result alone. */
    private fun terminalFollowup(archive: MatchArchive, rows: List<ArchivedRealityArticle>,
        result: ArchivedRealityArticle, move: ArchivedRealityArticle, winning: String, owner: String,
        losing: String, target: ArchivedActivePokemonSpeciesWitnessed, count: ArchivedRealityArticle): Followup? {
        val at = move.monotonicTimeNanos ?: return null
        val end = result.monotonicTimeNanos ?: return null
        if (end - at !in 1..AUDIO_WINDOW || count.sourceId != "${losing}_POKE_BALLS_WITNESS" ||
            count.monotonicTimeNanos!! > at || TerminalExchangeEvidence.timeout(archive) != null ||
            ReplayEndingAnnouncementCrops.recentPlayerSurrender(rows, result) != null ||
            !FinishingCreditContract.uncontested(rows, move, winning, losing, end)) return null
        val use = move.payload as? ArchivedFastMoveUseObserved ?: return null
        if (!FastMoveUseEvidence.establishesUse(use.evidenceKinds) || !use.attackerSpeciesName.equals(owner, true)) return null
        val charge = rows.lastOrNull { r -> r.monotonicTimeNanos!! < at && r.payload is ArchivedChargedMoveEnergySpent }
            ?: return null
        val prior = charge.payload as ArchivedChargedMoveEnergySpent
        val chargeAt = charge.monotonicTimeNanos!!
        if (prior.side != winning || !prior.speciesName.equals(owner, true) ||
            at - chargeAt !in 1..ChargedImpactHpWatchPolicy.IMPACT_WINDOW_NANOS ||
            changedAppearance(rows, winning, owner, chargeAt, end) ||
            changedAppearance(rows, losing, target.speciesName, chargeAt, end)) return null
        val identity = fastMoveIdentity(rows.filter { it.monotonicTimeNanos!! <= at }, winning, owner) ?: return null
        val known = identity.payload as ArchivedFastMoveIdentified
        if (known.basis.contains("ASSUMPTION") || FinishingCreditContract.known(known.moveName) == null) return null
        val actor = use.appearanceId?.let { id -> rows.singleOrNull { it.articleId == id } } ?: return null
        if (activeIdentity(actor.payload, winning)?.speciesName != owner ||
            actor.monotonicTimeNanos!! > chargeAt ||
            changedAppearance(rows, winning, owner, actor.monotonicTimeNanos, at)) return null
        val bars = rows.mapNotNull { r ->
            val b = r.payload as? ArchivedCompleteHpBarObserved ?: return@mapNotNull null
            val w = b.barRight - b.barLeft
            val h = b.barBottom - b.barTop
            (r to b).takeIf { r.sourceId == "COMPLETE_${losing}_HP_BAR_FRAME_WITNESS" && b.side == losing &&
                r.monotonicTimeNanos!! in chargeAt..end && (r.confidence ?: 0f) in .9f..1f &&
                b.appearanceStartedAtNanos != null && b.appearanceStartedAtNanos <= chargeAt &&
                b.barLeft >= 0 && b.barTop >= 0 && b.barRight <= b.sourceWidth && b.barBottom <= b.sourceHeight &&
                w >= 40 && h > 0 && w >= 6 * h && b.interiorColumns in 1..w }
        }
        val slivers = bars.filter { (r, b) -> r.monotonicTimeNanos!! <= at && b.status == "LIVE_COLOR" &&
            b.liveColumns in 2..(b.interiorColumns / 10) && b.damageColumns > 0 }
        if (slivers.map { it.first.monotonicTimeNanos }.distinct().size < 2 ||
            bars.map { it.second.appearanceStartedAtNanos }.distinct().size != 1 ||
            bars.any { (r, b) -> r.monotonicTimeNanos!! > at && b.liveColumns > 0 }) return null
        if (rows.any { r -> r.monotonicTimeNanos!! > at && when (val p = r.payload) {
                is ArchivedFastMoveUseObserved -> FastMoveUseEvidence.establishesUse(p.evidenceKinds)
                is ArchivedChargedMoveEnergySpent, is ArchivedActivePokemonFaintedWitnessed -> true
                is ArchivedActiveHpBarMeasured -> p.side == losing && p.filledFraction > 0f &&
                    p.fillColor in setOf("GREEN", "YELLOW", "RED")
                is ArchivedRawText -> r.sourceId in setOf("ANNOUNCEMENT_WITNESS", "MATCH_OUTCOME_TEXT_WITNESS") &&
                    p.value.trim().trimEnd('!', '.').lowercase() in setOf("opponent has quit the battle",
                        "opponent quit the battle", "opponent has quit", "opponent conceded", "surrender confirmed")
                else -> false
            } }) return null
        return Followup(known.moveName, listOf(charge, identity, count, actor) + slivers.map { it.first })
    }

    private data class OwnerSound(val decision: ArchivedRealityArticle, val owner: String,
        val identity: ArchivedRealityArticle, val cry: ArchivedRealityArticle, val sound: MatchEndFastSound)

    /** Upgrade a confirmed departure, never infer a departure from the winning attack. */
    private fun ownerSound(rows: List<ArchivedRealityArticle>, faint: ArchivedRealityArticle,
        decision: ArchivedRealityArticle, credit: ArchivedFinishingHitCredited, winning: String,
        target: ArchivedActivePokemonSpeciesWitnessed, priorAttack: ArchivedRealityArticle?,
        listen: (List<ArchivedRealityArticle>, ArchivedFastMoveIdentified, Long, Long) -> MatchEndFastSound?
    ): OwnerSound? {
        val at = faint.monotonicTimeNanos ?: return null
        val victim = faint.payload as ArchivedActivePokemonFaintedWitnessed
        val id = victim.speciesId ?: return null
        val owner = credit.attackerSpeciesName
        if (!credit.valid || credit.moveKind != "UNKNOWN" || decision.sourceId != "FINISHING_HIT_INTERPRETER" ||
            credit.attackingSide != winning || credit.damagedSide != victim.side ||
            credit.recipientSpeciesName != victim.speciesName || victim.basis != DepartureCryFaint.LAST ||
            !wholeCryHasNoContradiction(rows, victim.side, winning, target, id, at)) return null
        val cry = rows.singleOrNull { it.articleId == credit.cryArticleId && it.monotonicTimeNanos == at &&
            it.articleId in faint.evidenceReferences.orEmpty() && (it.payload as? ArchivedBattleCryLocalized)?.speciesId == id
        } ?: return null
        val identity = rows.lastOrNull { it.monotonicTimeNanos!! <= at &&
            (it.payload as? ArchivedFastMoveIdentified)?.side == winning } ?: return null
        val known = identity.payload as ArchivedFastMoveIdentified
        if (!known.speciesName.equals(owner, true) || known.moveDurationNanos !in 1..2_500_000_000L) return null
        val since = identity.monotonicTimeNanos!!
        if (changedAppearance(rows, winning, owner, since, at) ||
            changedAppearance(rows, victim.side, target.speciesName, at, rows.last().monotonicTimeNanos!!)) return null
        val priorAt = priorAttack?.monotonicTimeNanos ?: 0L
        // Do not compete with a plausible supported hit or a pending charge.
        if (priorAttack != null && priorAt >= since && (priorAttack.payload is ArchivedChargedMoveEnergySpent ||
                ReplayMissingTickFinish.eligible(priorAt, at, known.moveDurationNanos))) return null
        val sound = listen(rows, known, priorAt, at) ?: return null
        val onset = sound.measured.excerptAtNanos
        if (!sound.measured.moveName.equals(known.moveName, true) || onset < since || onset <= priorAt ||
            !ReplayMissingTickFinish.strictlyEligible(onset, at, known.moveDurationNanos) || onset >= at ||
            hasLaterChargeCue(rows, onset, rows.last().monotonicTimeNanos!!, "FAST") ||
            changedAppearance(rows, victim.side, target.speciesName, onset, at)) return null
        // A cue before the sound can still own the exchange if its release is missing.
        val lastRelease = rows.lastOrNull { it.monotonicTimeNanos!! <= onset &&
            it.payload == ArchivedChargeMoveUsedAnnounced }?.monotonicTimeNanos ?: Long.MIN_VALUE
        if (hasLaterChargeCue(rows, maxOf(lastRelease, onset - 12_000_000_000L), onset, "FAST")) return null
        for (side in listOf(winning, victim.side)) {
            val actor = rows.lastOrNull { it.monotonicTimeNanos!! <= onset && activeIdentity(it.payload, side) != null }
                ?.let { activeIdentity(it.payload, side) } ?: return null
            if (!actor.speciesName.equals(if (side == winning) owner else target.speciesName, true)) return null
        }
        if (survivingRecipient(rows, victim.side, target.speciesName, onset + known.moveDurationNanos) != null) return null
        return OwnerSound(decision, owner, identity, cry, sound)
    }

    private fun wholeCryWindow(rows: List<ArchivedRealityArticle>, entry: ArchivedRealityArticle,
        result: ArchivedRealityArticle, useAt: Long, losing: String, winning: String,
        target: ArchivedActivePokemonSpeciesWitnessed, targetId: Int, charged: Boolean): LongRange? {
        val end = result.monotonicTimeNanos!!
        if (changedAppearance(rows, losing, target.speciesName, useAt, end) ||
            !uniqueCrySide(rows, losing, winning, target, targetId, useAt)) return null
        val lastEntry = rows.lastOrNull { row -> row.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" &&
            activeIdentity(row.payload, losing)?.speciesName.equals(target.speciesName, true) } ?: entry
        val first = maxOf(useAt, lastEntry.monotonicTimeNanos!! + CRY_ENTRY_WINDOW)
        if (first >= end) return null
        if (losing == "PLAYER" && ReplayEndingAnnouncementCrops.recentPlayerSurrender(rows, result)
                ?.monotonicTimeNanos?.let { promptAt -> promptAt >= useAt && rows.none { row ->
                    row.monotonicTimeNanos!! > promptAt && row.sourceId == "MATCH_OUTCOME_TEXT_WITNESS" &&
                        (row.payload as? ArchivedRawText)?.value?.trim()?.lowercase() in setOf("surrender canceled", "surrender cancelled")
                } } == true) return null
        if (charged && rows.any { row -> row.monotonicTimeNanos!! in useAt..end &&
                row.sourceId == "ANNOUNCEMENT_WITNESS" && (row.payload as? ArchivedRawText)
                    ?.value?.trim()?.trimEnd('!', '.')?.equals("Blocked", true) == true }) return null
        return first..end
    }

    private fun wholeCryHasNoContradiction(rows: List<ArchivedRealityArticle>, losing: String, winning: String,
        target: ArchivedActivePokemonSpeciesWitnessed, targetId: Int, at: Long): Boolean =
        uniqueCrySide(rows, losing, winning, target, targetId, at) && rows.none { row ->
            row.monotonicTimeNanos!! > at && when (val p = row.payload) {
                is ArchivedFastMoveUseObserved -> p.attackingSide == losing && FastMoveUseEvidence.establishesUse(p.evidenceKinds)
                is ArchivedChargedMoveEnergySpent -> p.side == losing
                else -> false
            }
        }

    private fun uniqueCrySide(rows: List<ArchivedRealityArticle>, losing: String, winning: String,
        target: ArchivedActivePokemonSpeciesWitnessed, targetId: Int, at: Long): Boolean {
        fun active(side: String) = rows.asReversed().asSequence().filter { it.monotonicTimeNanos!! <= at }
            .mapNotNull { activeIdentity(it.payload, side) }.firstOrNull()
        val victim = active(losing) ?: return false
        val other = active(winning) ?: return false
        val name = TeamRosterSpeciesAttributor.speciesKey(target.speciesName)
        return TeamRosterSpeciesAttributor.speciesKey(victim.speciesName) == name &&
            (victim.speciesId == null || victim.speciesId == targetId) && other.speciesId != targetId &&
            TeamRosterSpeciesAttributor.speciesKey(other.speciesName) != name
    }

    internal fun nativeBallCount(row: ArchivedRealityArticle, side: String): Int? = when (val p = row.payload) {
        is ArchivedPlayerPokeBallCountMeasured ->
            p.visibleCount.takeIf { side == "PLAYER" && p.maximumCount == 3 && it in 1..3 }
        is ArchivedOpponentBattleResourceCountMeasured ->
            p.visibleCount.takeIf { side == "OPPONENT" && p.resource == "POKE_BALLS" && p.maximumCount == 3 && it in 1..3 }
        else -> null
    }

    private fun fastMoveIdentity(rows: List<ArchivedRealityArticle>, side: String, owner: String, name: String? = null) =
        rows.lastOrNull { row ->
            val move = row.payload as? ArchivedFastMoveIdentified
            move != null && move.side == side && move.speciesName.equals(owner, true) &&
                (name == null || move.moveName.equals(name, true))
        }

    private fun fastIdentityAfterCharge(rows: List<ArchivedRealityArticle>, side: String, owner: String, chargeAt: Long): ArchivedRealityArticle? {
        val species = TeamRosterSpeciesAttributor.speciesKey(owner)
        val candidates = rows.filter { row ->
            val move = row.payload as? ArchivedFastMoveIdentified
            move != null && row.monotonicTimeNanos!! <= chargeAt && move.side == side &&
                TeamRosterSpeciesAttributor.speciesKey(move.speciesName) == species
        }
        // Announcements omit size labels. A conflicting saved move for the same name leaves the search unresolved.
        return candidates.lastOrNull()?.takeIf {
            candidates.map { row -> (row.payload as ArchivedFastMoveIdentified).moveName }.distinct().size == 1
        }
    }

    private fun changedAppearance(rows: List<ArchivedRealityArticle>, side: String, species: String, after: Long, through: Long): Boolean {
        val speciesKey = TeamRosterSpeciesAttributor.speciesKey(species)
        return rows.any { row ->
            val identity = activeIdentity(row.payload, side)
            row.monotonicTimeNanos!! > after && row.monotonicTimeNanos <= through && identity != null &&
                (row.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" ||
                    TeamRosterSpeciesAttributor.speciesKey(identity.speciesName) != speciesKey)
        }
    }

    private fun survivedCharge(rows: List<ArchivedRealityArticle>, side: String, species: String, chargeAt: Long): ArchivedRealityArticle? {
        // A bar can still be live during the charge animation. Use settled HP after the impact window.
        val after = chargeAt + ChargedImpactHpWatchPolicy.IMPACT_WINDOW_NANOS
        return survivingRecipient(rows, side, species, after)?.takeUnless { survival ->
            changedAppearance(rows, side, species, chargeAt, survival.monotonicTimeNanos!!)
        }
    }

    private fun hasTimedFaint(row: ArchivedRealityArticle): Boolean {
        val faint = row.payload as? ArchivedActivePokemonFaintedWitnessed ?: return false
        // Count-based records bound the faint from above. Only an observed endpoint can expire a move here.
        return faint.basis == VerifiedHpFaintResolver.BASIS || DepartureCryFaint.isBasis(faint.basis)
    }

    private fun outsideFastFinishWindow(moveAt: Long, faintAt: Long?, identity: ArchivedRealityArticle?, strict: Boolean = false): Boolean {
        val duration = (identity?.payload as? ArchivedFastMoveIdentified)?.moveDurationNanos ?: return false
        return faintAt != null && !(if (strict) ReplayMissingTickFinish.strictlyEligible(moveAt, faintAt, duration)
            else ReplayMissingTickFinish.eligible(moveAt, faintAt, duration))
    }

    private fun survivingRecipient(rows: List<ArchivedRealityArticle>, side: String, species: String,
        after: Long): ArchivedRealityArticle? {
        val known = rows.lastOrNull {
            it.monotonicTimeNanos!! <= after && activeIdentity(it.payload, side) != null
        }?.let { activeIdentity(it.payload, side) }
        if (!known?.speciesName.equals(species, true)) return null

        fun complete(row: ArchivedRealityArticle): ArchivedCompleteHpBarObserved? {
            val hp = row.payload as? ArchivedCompleteHpBarObserved ?: return null
            val width = hp.barRight - hp.barLeft
            val height = hp.barBottom - hp.barTop
            return hp.takeIf {
                it.side == side && row.confidence?.let { c -> c in .80f..1f } == true &&
                    hp.barLeft >= 0 && hp.barTop >= 0 && hp.barRight <= hp.sourceWidth &&
                    hp.barBottom < hp.sourceHeight && width >= 40 && height > 0 && width >= 6 * height &&
                    hp.interiorColumns in 1..width
            }
        }

        val anchor = rows.asReversed().firstNotNullOfOrNull { row ->
            if (row.monotonicTimeNanos!! > after) null else complete(row)?.let { row to it }
        } ?: return null
        val appearance = anchor.second.appearanceStartedAtNanos ?: return null
        if (appearance > anchor.first.monotonicTimeNanos!!) return null
        // The physical bar must be stamped with the same appearance on both
        // sides of the proposed faint. Don't attribute a replacement's HP to it.
        val span = rows.asSequence().dropWhile { it.monotonicTimeNanos!! <= after }.takeWhile { row ->
            val identity = activeIdentity(row.payload, side)
            (identity == null || identity.speciesName.equals(species, true)) &&
                (complete(row)?.appearanceStartedAtNanos?.let { it == appearance } != false)
        }.toList()
        return span.groupBy { it.monotonicTimeNanos }.values.firstNotNullOfOrNull { frame ->
            val profiles = frame.mapNotNull { row ->
                val hp = row.payload as? ArchivedCompleteHpBarObserved
                if (hp?.side == side) row to hp else null
            }
            profiles.firstOrNull()?.first?.takeIf {
                profiles.all { (row, hp) ->
                    complete(row) != null && hp.appearanceStartedAtNanos == appearance &&
                        hp.status == "LIVE_COLOR" && hp.liveColumns in 1..hp.interiorColumns && hp.damageColumns == 0
                }
            }
        }
    }

    /** A review affordance, not a performed move or a inferred timestamp. */
    internal fun needsEndingMoveReview(archive: MatchArchive): Boolean {
        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val end = rows.lastOrNull { it.payload is ArchivedMatchEnded }?.monotonicTimeNanos ?: return false
        val gate = gateState(rows.asSequence())
        if (gate == "UNRESOLVED") return true
        if (gate == "PENDING") return false
        val last = rows.filter { row ->
            row.monotonicTimeNanos?.let { it <= end } == true &&
                (row.payload is ArchivedFastMoveUseObserved || row.payload is ArchivedChargedMoveEnergySpent)
        }.maxByOrNull { it.monotonicTimeNanos!! }
        val at = last?.monotonicTimeNanos ?: Long.MIN_VALUE
        return hasLaterChargeCue(rows, maxOf(at, end - 30_000_000_000L), end,
            if (last?.payload is ArchivedChargedMoveEnergySpent) "CHARGED" else "FAST")
    }

    internal fun hasLaterChargeCue(rows: List<ArchivedRealityArticle>, moveAt: Long, end: Long, kind: String) =
        rows.any { row ->
            val at = row.monotonicTimeNanos ?: return@any false
            at > moveAt && at <= end && when (val cue = row.payload) {
                ArchivedAttackIncoming, ArchivedGetReadyWitnessed -> true
                ArchivedChargeMoveUsedAnnounced -> kind == "FAST"
                is ArchivedRawText -> row.sourceId == "ANNOUNCEMENT_WITNESS" &&
                    cue.value.trim().trimEnd('!').equals("Attack incoming", ignoreCase = true)
                else -> false
            }
        }

    private fun activeIdentity(p: ArchivedTestimonyPayload, side: String): ArchivedActivePokemonSpeciesWitnessed? =
        when (p) {
            is ArchivedActivePokemonSpeciesWitnessed -> p.takeIf { it.side == side }
            is ArchivedPlayerActiveIdentityResolved -> if (side == "PLAYER")
                ArchivedActivePokemonSpeciesWitnessed(side, p.speciesName, p.speciesId) else null
            is ArchivedFastMoveUseObserved -> p.attackerSpeciesName?.takeIf { p.attackingSide == side }?.let {
                ArchivedActivePokemonSpeciesWitnessed(side, it)
            }
            is ArchivedChargedMoveEnergySpent -> if (p.side == side)
                ArchivedActivePokemonSpeciesWitnessed(side, p.speciesName) else null
            else -> null
        }
}
