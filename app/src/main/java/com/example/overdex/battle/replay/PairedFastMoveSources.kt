package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.inference.fastMoveIdentitySupportsEnergy
import com.example.overdex.model.PokemonType
import kotlin.math.abs

/** Both appearance articles and the damage receipt remain on their original device clock. */
internal data class PairedFastMoveAppearance(
    val side: String,
    val speciesName: String,
    val speciesId: Int,
    val article: ArchivedRealityArticle,
)

internal data class PairedFastMoveSupport(
    val attacker: PairedFastMoveAppearance,
    val recipient: PairedFastMoveAppearance,
    val damageArticle: ArchivedRealityArticle,
    val moveName: String?,
    val durationNanos: Long?,
    val type: PokemonType?,
    val moveReferenceArticles: List<ArchivedRealityArticle>,
)

/** Enrich an already sided source use without creating another attack or adapting its clock. */
internal class PairedFastMoveSources(
    archive: MatchArchive,
    qualifiedRows: List<ArchivedRealityArticle>,
    private val start: Long,
    fastMoveTypesByName: Map<String, PokemonType>,
) {
    private data class MoveReference(
        val name: String,
        val durationNanos: Long?,
        val articles: List<ArchivedRealityArticle>,
    )

    private val originals = archive.articles.filter { it.matchId == archive.matchId }.groupBy { it.articleId }
    private val rows = qualifiedRows.mapNotNull { original(it.articleId) }
        .sortedBy { it.monotonicTimeNanos }
    private val team = ArchivedPlayerTeamConfiguration(rows)
    private val selectedSlots = team.recordsAt(start)
    private val hp by lazy { ReplayHpEvidence(rows) }
    private val observed = rows.mapNotNull(::observedAppearance)
    private val selected = rows.mapNotNull(::selectedAppearance)
    private val appearances = (observed + selected).groupBy { it.side }
    private val appearancesById = (observed + selected).associateBy { it.article.articleId }
    private val identified = rows.filter { it.sourceId == "FAST_MOVE_CADENCE_INTERPRETER" &&
        it.payload is ArchivedFastMoveIdentified && it.confidence?.let { score -> score in .8f..1f } == true }
    private val knownTypes = fastMoveTypesByName.entries.groupBy { key(it.key) }
        .mapNotNull { (name, entries) -> entries.map { it.value }.distinct().singleOrNull()?.let { name to it } }.toMap()

    fun support(
        article: ArchivedRealityArticle,
        other: PairedFastMoveSources,
        shift: Long,
        residual: Long,
    ): PairedFastMoveSupport? {
        val use = article.payload as? ArchivedFastMoveUseObserved ?: return null
        val at = article.monotonicTimeNanos?.takeIf { it >= start } ?: return null
        val appearanceId = use.appearanceId ?: return null
        if (original(article.articleId) != article || article.sourceId != "FAST_MOVE_USE_INTERPRETER" ||
            use.attackingSide !in SIDES || use.damagedSide !in SIDES || use.attackingSide == use.damagedSide ||
            "HP_DAMAGE_TICK" !in use.evidenceKinds || !article.acceptedHitConfidence()) return null
        val attacker = appearancesById[appearanceId]?.takeIf {
            it.side == use.attackingSide && use.attackerSpeciesName.equals(it.speciesName, true) && stable(it, at)
        } ?: return null
        val recipient = activeAt(use.damagedSide, at) ?: return null
        val damage = sources(article).singleOrNull {
            val tick = it.payload as? ArchivedActiveHpBarDamageTickMeasured ?: return@singleOrNull false
            it.sourceId == "${use.damagedSide}_ACTIVE_HP_BAR_DAMAGE_TICK_WITNESS" && it.monotonicTimeNanos == at &&
                it.acceptedHitConfidence() && tick.damagedSide == use.damagedSide &&
                tick.afterFraction in 0f..1f && tick.beforeFraction in 0f..1f && tick.afterFraction < tick.beforeFraction &&
                abs((tick.beforeFraction - tick.afterFraction) - tick.lostFraction) <= .001f && hp.acceptsSingleHit(it)
        } ?: return null
        // The opposite recording can name its own equipped move. A local bare species
        // must match the independently observed name carried by that selected-slot identity.
        val cross = if (attacker.side == "OPPONENT") {
            val mapped = other.start + (at - start) + shift
            other.selected.lastOrNull { it.at <= mapped - residual && it.speciesId == attacker.speciesId &&
                it.names().any { name -> name.equals(attacker.speciesName, true) } &&
                other.stable(it, mapped + residual) }?.let { other.moveReferences(it, mapped) }
        } else null
        val references = moveReferences(attacker, at) + cross.orEmpty()
        val name = references.map { it.name }.distinctBy(::key).singleOrNull()
        val duration = references.mapNotNull { it.durationNanos }.distinct().singleOrNull()
        return PairedFastMoveSupport(attacker, recipient, damage, name, duration.takeIf { name != null },
            name?.let { knownTypes[key(it)] }, references.flatMap { it.articles }.distinct())
    }

    private fun moveReferences(appearance: PairedFastMoveAppearance, at: Long): List<MoveReference> {
        val configured = selectedSlot(appearance.article)
        val name = (configured?.payload as? ArchivedPlayerTeamSlotConfigured)?.fastMoveName?.takeIf { it.isNotBlank() }
        val accepted = identified.filter { row ->
            val move = row.payload as ArchivedFastMoveIdentified
            row.monotonicTimeNanos in appearance.at..at && move.side == appearance.side &&
                move.speciesName.equals(appearance.speciesName, true) && move.moveName.isNotBlank() &&
                fastMoveIdentitySupportsEnergy(move.basis) &&
                (!move.basis.startsWith("CONFIGURED_PLAYER_TEAM") || configured != null &&
                    move.moveName.equals(name, true) &&
                    sources(row).map { it.articleId }.containsAll(listOf(appearance.article.articleId, configured.articleId)))
        }
        return buildList {
            if (name != null) add(MoveReference(name, null, listOf(appearance.article, requireNotNull(configured))))
            for (row in accepted) {
                val move = row.payload as ArchivedFastMoveIdentified
                val duration = move.moveDurationNanos.takeIf {
                    it in REPLAY_TURN_NANOS..(5 * REPLAY_TURN_NANOS) && it % REPLAY_TURN_NANOS == 0L
                }
                add(MoveReference(move.moveName, duration, listOf(appearance.article, row)))
            }
        }
    }

    private fun activeAt(side: String, at: Long): PairedFastMoveAppearance? =
        appearances[side].orEmpty().filter { it.at <= at }
            .maxWithOrNull(compareBy<PairedFastMoveAppearance> { it.at }
                .thenBy { it.article.payload is ArchivedPlayerActiveIdentityResolved })?.takeIf { stable(it, at) }

    private fun stable(appearance: PairedFastMoveAppearance, through: Long): Boolean {
        if (appearance.at !in start..through) return false
        return appearances[appearance.side].orEmpty().none {
            it.at in appearance.at..through && (it.speciesId != appearance.speciesId ||
                it.names().none { name -> appearance.names().any { other -> name.equals(other, true) } } ||
                it.at > appearance.at && it.article.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS")
        } && rows.none { row ->
            if (row.monotonicTimeNanos !in appearance.at..through) return@none false
            when (val payload = row.payload) {
                is ArchivedActivePokemonFaintedWitnessed -> payload.side == appearance.side &&
                    when (val id = payload.speciesId?.takeIf { it > 0 }) {
                        null -> payload.speciesName?.takeIf { it.isNotBlank() }?.let { name ->
                            appearance.names().any { it.equals(name, true) }
                        } ?: true
                        else -> id == appearance.speciesId
                    }
                is ArchivedMatchEnded, ArchivedObservationRestartedByUser, ArchivedScreenIgnoredByUser,
                ArchivedObservationSessionStoppedByUser -> true
                else -> isReplayConnectionInterruption(row)
            }
        }
    }

    private fun observedAppearance(article: ArchivedRealityArticle): PairedFastMoveAppearance? {
        val identity = article.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
        val at = article.monotonicTimeNanos?.takeIf { it >= start } ?: return null
        val id = identity.speciesId?.takeIf { it > 0 } ?: return null
        val side = identity.side
        if (side !in SIDES || identity.speciesName.isBlank() || article.confidence?.let { it in .8f..1f } != true ||
            identity.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") != true) return null
        val native = when (article.sourceId) {
            "${side}_SPECIES_OVERLAY_PIPELINE" -> {
                val cropName = if (side == "PLAYER") "PlayerActiveSpeciesTextCrop" else "OpponentActiveSpeciesTextCrop"
                identity.ocrText?.trim().equals(identity.speciesName, true) && sources(article).any { source ->
                    val crop = source.payload as? ArchivedCropCaptured
                    source.sourceId == "${side}_ACTIVE_SPECIES_TEXT_CAPTURE" && source.monotonicTimeNanos == at &&
                        crop?.cropName == cropName && crop.nativeTeamBadgePresent != false && crop.overlayBounds == null
                }
            }
            "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" -> sources(article).any { source ->
                source.sourceId == "ANNOUNCEMENT_WITNESS" && source.monotonicTimeNanos == at &&
                    (source.payload as? ArchivedRawText)?.value?.trim().equals("Go, ${identity.speciesName}!", true)
            } && archivedEntrySide(identity.speciesName, at, rows) == side
            else -> false
        }
        return PairedFastMoveAppearance(side, identity.speciesName, id, article).takeIf { native }
    }

    private fun selectedAppearance(article: ArchivedRealityArticle): PairedFastMoveAppearance? {
        val identity = article.payload as? ArchivedPlayerActiveIdentityResolved ?: return null
        val at = article.monotonicTimeNanos ?: return null
        val id = identity.speciesId?.takeIf { it > 0 } ?: return null
        if (article.sourceId != "PLAYER_ACTIVE_IDENTITY_INFERENCE" || identity.appearanceStartedAtNanos != at ||
            selectedSlot(article) == null) return null
        val originalIdentities = sources(article).mapTo(hashSetOf()) { it.articleId }
        if (observed.none { it.article.articleId in originalIdentities && it.side == "PLAYER" && it.at == at &&
                it.speciesId == id && it.speciesName.equals(identity.observedSpeciesName, true) }) return null
        return PairedFastMoveAppearance("PLAYER", identity.speciesName, id, article)
    }

    private fun selectedSlot(article: ArchivedRealityArticle): ArchivedRealityArticle? {
        val active = article.payload as? ArchivedPlayerActiveIdentityResolved ?: return null
        val references = sources(article).mapTo(hashSetOf()) { it.articleId }
        val row = selectedSlots.singleOrNull { (it.payload as ArchivedPlayerTeamSlotConfigured).speciesId == active.speciesId }
            ?: return null
        val slot = row.payload as ArchivedPlayerTeamSlotConfigured
        return row.takeIf { it.articleId in references && slot.slot == active.teamSlot && slot.speciesName.equals(active.speciesName, true) }
    }

    private fun original(id: String): ArchivedRealityArticle? = originals[id]?.singleOrNull()
    private fun sources(row: ArchivedRealityArticle): List<ArchivedRealityArticle> =
        (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct().mapNotNull(::original)

    private val PairedFastMoveAppearance.at get() = requireNotNull(article.monotonicTimeNanos)
    private fun PairedFastMoveAppearance.names() = listOfNotNull(speciesName,
        (article.payload as? ArchivedPlayerActiveIdentityResolved)?.observedSpeciesName)
    private fun ArchivedRealityArticle.acceptedHitConfidence() = confidence?.let { it in .70f..1f } == true
    private fun key(name: String) = name.uppercase().filter(Char::isLetterOrDigit)

    private companion object {
        val SIDES = setOf("PLAYER", "OPPONENT")
    }
}
