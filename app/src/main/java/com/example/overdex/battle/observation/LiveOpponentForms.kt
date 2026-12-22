package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed
import com.example.overdex.battle.custody.ActivePokemonSide.OPPONENT
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.ActivePokemonTypesWitnessed
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.data.OpponentIconSample
import com.example.overdex.data.PokemonFormCandidates
import com.example.overdex.data.PokemonFormKnowledge
import com.example.overdex.data.confirmedOpponentPair
import com.example.overdex.data.confirmedRegionalReference
import com.example.overdex.model.Move
import java.util.TreeMap

internal data class LiveOpponentFormUpdate(
    val speciesName: String,
    val speciesId: Int?,
    val observedAtNanos: Long,
    val provisional: Boolean,
    val references: PokemonFormCandidates,
    val resolvedFormName: String?,
    val evidence: List<ArticleId>,
) {
    fun publish(matchId: String) {
        DroidballOverlayPresentation.recordOpponentSpecies(
            speciesName = speciesName,
            speciesId = speciesId,
            possibleFastMoves = references.fastMoves.map { it.name to it.type },
            possibleChargedMoves = references.chargedMoves.map { it.name to it.type },
            moveEnergy = (references.fastMoves + references.chargedMoves).associate { it.name to it.energy },
            provisional = provisional,
            // Typing refines the reference. It isn't a new badge, switch or HP observation.
            observedAtNanos = observedAtNanos,
            matchId = matchId,
            resolvedFormName = resolvedFormName,
        )
    }
}

/**
 * The timeline owns published evidence. Verified icon receipts can refine the HUD while
 * awaiting publication, but never supply predecessors for a charge or change its energy.
 * Lookup and image work happen outside the short, ordered presentation handoff.
 */
internal class LiveOpponentForms(
    private val knowledge: PokemonFormKnowledge,
    private val attemptStart: Long = Long.MIN_VALUE,
    private val present: ((LiveOpponentFormUpdate) -> Unit)? = null,
) {
    private data class Badge(
        val name: String, val dex: Int?, val id: ArticleId, val source: String, val pool: PokemonFormCandidates,
    )
    private data class Reading(val sample: OpponentIconSample, val id: ArticleId)
    private val crops = mutableMapOf<String, Long>()
    private val readings = mutableMapOf<String, Reading>()
    private val pending = mutableMapOf<String, Reading>()
    private val badges = TreeMap<Long, Badge>()
    private val faints = TreeMap<Long, String?>()
    private var last: LiveOpponentFormUpdate? = null
    private var lastShown: LiveOpponentFormUpdate? = null

    private fun nativeCrop(row: RealityArticle): Boolean {
        val p = row.payload as? CropCaptured ?: return false
        return row.sourceId.id == BattleWitnessContracts.opponentActiveTypeIconsCapture.witnessId &&
            p.cropProvenance.cropName == BattleCropContracts.opponentActiveTypeIcons.cropName &&
            p.overlayBounds == null && p.cropProvenance.hudBounds == null
    }

    private fun verifiedReading(row: RealityArticle, cropTime: (String) -> Long?): Reading? {
        val at = row.monotonicTimeNanos ?: return null
        val p = row.payload as? ActivePokemonTypesWitnessed ?: return null
        if (p.side != OPPONENT || row.sourceId.id != BattleWitnessContracts.opponentActiveTypeIcons.witnessId ||
            p.basis != "POKEMON_GO_TYPE_ICON_REFERENCE_MATCH" || p.similarity !in .70f..1f) return null
        val crop = (row.predecessorIds.map { it.value } + row.evidenceReferences.orEmpty())
            .distinct().singleOrNull { cropTime(it) == at } ?: return null
        return Reading(OpponentIconSample(at, crop, p.types.map { it.name }.toSet()), row.id)
    }

    /** Both records are already in custody. Keep only the small sample until its article arrives. */
    @Synchronized fun preview(
        crop: RealityArticle, row: RealityArticle, canPublish: (LiveOpponentFormUpdate) -> Boolean,
    ) {
        if ((crop.monotonicTimeNanos ?: return) < attemptStart) return
        if (present == null || !nativeCrop(crop) || crop.id.value in readings || crop.id.value in pending) return
        val reading = verifiedReading(row) { if (crop.id.value == it) crop.monotonicTimeNanos else null } ?: return
        pending[crop.id.value] = reading
        val at = badges.lastEntry()?.key ?: return
        show(resolve(at, includePending = true), canPublish)
    }

    suspend fun accept(
        row: RealityArticle,
        canPublish: (LiveOpponentFormUpdate) -> Boolean = { true },
    ): LiveOpponentFormUpdate? {
        val at = row.monotonicTimeNanos ?: return null
        if (at < attemptStart) return null
        val p = row.payload
        // The serial publisher sees every article, including unrelated, high-rate HP readings.
        val pool = when (p) {
            is ActivePokemonSpeciesWitnessed -> if (p.side == OPPONENT)
                knowledge.forObservedName(p.speciesName, p.speciesId) else return null
            is CropCaptured -> {
                if (nativeCrop(row)) synchronized(this) { crops[row.id.value] = at }
                return null
            }
            is ActivePokemonFaintedWitnessed -> {
                if (p.side == OPPONENT) synchronized(this) { faints[at] = p.speciesName }
                return null
            }
            is ActivePokemonTypesWitnessed -> null
            else -> return null
        }
        synchronized(this) {
            if (p is ActivePokemonSpeciesWitnessed) {
                val existing = badges[at]
                // An announcement from the same frame cannot displace a native badge.
                if (existing != null && isSideLocatedSpeciesSource(existing.source) &&
                    !isSideLocatedSpeciesSource(row.sourceId.id)) return null
                badges[at] = Badge(p.speciesName, p.speciesId, row.id, row.sourceId.id, requireNotNull(pool))
            } else {
                val reading = verifiedReading(row, crops::get) ?: return null
                val crop = reading.sample.cropId
                if (crop in readings) return null
                readings[crop] = reading
                pending.remove(crop)
            }
            val latest = badges.lastEntry() ?: return null
            val current = resolve(latest.key) ?: return null
            // A late bare badge or publication of sample one must not undo sample two.
            if (present != null) show(if (pending.isEmpty()) current else resolve(latest.key, true), canPublish)
            if (current.sameAs(last) || !canPublish(current)) return null
            last = current
            return current
        }
    }

    private fun show(current: LiveOpponentFormUpdate?, canPublish: (LiveOpponentFormUpdate) -> Boolean) {
        if (current == null || current.sameAs(lastShown) || !canPublish(current)) return
        lastShown = current
        present?.invoke(current)
    }

    private fun LiveOpponentFormUpdate.sameAs(other: LiveOpponentFormUpdate?) =
        other != null && observedAtNanos == other.observedAtNanos &&
            speciesName == other.speciesName && speciesId == other.speciesId &&
            provisional == other.provisional && resolvedFormName == other.resolvedFormName

    /** Look up the performer at use, even when the current HUD already shows a replacement. */
    suspend fun chargedMovesAt(name: String, at: Long): Pair<List<Move>, List<ArticleId>>? {
        val current = synchronized(this) { resolve(at) } ?: return null
        if (!current.speciesName.equals(name, true)) return emptyList<Move>() to emptyList()
        if (current.resolvedFormName == null) return null
        return current.references.chargedMoves to current.evidence
    }

    private fun resolve(at: Long, includePending: Boolean = false): LiveOpponentFormUpdate? {
        val (seen, badge) = badges.floorEntry(at) ?: return null
        val pool = badge.pool
        val dex = badge.dex ?: pool.pokemon.filterNotNull().map { it.id }.distinct().singleOrNull()
        val ordinary = LiveOpponentFormUpdate(badge.name, dex, seen,
            badge.source == "DECISIVE_BATTLE_CRY_SPECIES_WITNESS", pool, null, emptyList())
        if (dex == null || '(' in badge.name || !pool.complete ||
            pool.names.none { it.endsWith(" (Alolan)") }) return ordinary

        // Repeated plain badges do not split the appearance. A switch away and back does.
        fun same(b: Badge) = b.name.equals(badge.name, true) && (b.dex == null || b.dex == dex)
        val start = badges.headMap(seen, true).descendingMap().entries.takeWhile { same(it.value) }.last().key
        val next = badges.tailMap(seen, false).entries.firstOrNull { !same(it.value) }?.key ?: Long.MAX_VALUE
        val end = faints.tailMap(start, true).entries.firstOrNull {
            it.value == null || it.value.equals(badge.name, true)
        }?.key?.coerceAtMost(next) ?: next
        if (at >= end) return null
        val native = badges.subMap(start, true, end, false).values.firstOrNull {
            it.source == "OPPONENT_SPECIES_OVERLAY_PIPELINE" || it.source == "SPECIES_WITNESS"
        } ?: return ordinary
        val scoped = readings.values.filter { it.sample.at in start until end }.toMutableList()
        if (includePending) pending.values.filterTo(scoped) { it.sample.at in start until end }
        val pair = confirmedOpponentPair(scoped.map { it.sample }) ?: return ordinary
        val variants = pool.pokemon.flatMap { it?.movePool?.forms.orEmpty() }
        if (variants.any { it.dex != dex }) return ordinary
        val name = confirmedRegionalReference(pair, variants) ?: return ordinary
        if (!name.substringBefore(" (").equals(badge.name, true)) return ordinary
        val variant = pool.pokemon.singleOrNull { it?.name == name && it.id == dex } ?: return ordinary
        val exact = PokemonFormCandidates(listOf(name), listOf(variant))
        val support = scoped.filter { it.sample.types == pair }.distinctBy { it.sample.at }.take(2)
        return ordinary.copy(references = exact, resolvedFormName = name,
            evidence = listOf(native.id) + support.flatMap { listOf(it.id, ArticleId(it.sample.cropId)) })
    }
}
