package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedTerminalParticleObservations
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.custody.TerminalFlashFeature
import com.example.overdex.battle.custody.TerminalParticleSample
import com.example.overdex.battle.inference.TerminalCollapseSequences
import com.example.overdex.battle.inference.TerminalEffectFrame
import com.example.overdex.battle.inference.TerminalWhiteCoreSequences

/** Optional visual clocks for an already-resolved charged KO. Each has its own native evidence. */
data class ReplayArchivedChargeVisual(
    val recipientSide: String,
    val contactAtNanos: Long?,
    val firstDamageAtNanos: Long?,
    val departureVisual: ReplayFaintVisualInterval?,
    val contactArticleIds: List<String>,
    val firstDamageArticleId: String?,
    val departureArticleIds: List<String>,
    internal val orangeFraction: Float?,
    internal val orangeHasVerifiedEmptyRemainder: Boolean,
    internal val orangeDisplayUntilNanos: Long?,
    internal val emptyAtNanos: Long?,
)

internal object ReplayArchivedChargeVisuals {
    private data class Bar(val id: String, val at: Long, val reading: ArchivedCompleteHpBarObserved)
    private data class Sighting(val row: ArchivedRealityArticle, val sample: TerminalParticleSample)

    fun resolve(
        archive: MatchArchive,
        charge: ReplayFinishingChargeAssociation,
        phaseStart: Long,
        phaseEnd: Long,
        appearanceAt: (Long) -> Long = { it },
    ): ReplayArchivedChargeVisual? {
        if (charge.moveName.isNullOrBlank() || phaseStart >= phaseEnd ||
            charge.moveSourceAtNanos !in phaseStart until phaseEnd ||
            charge.faintSourceAtNanos !in phaseStart..phaseEnd) return null
        val side = charge.recipientSide
        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val barSources = rows.mapNotNull { row ->
            val reading = row.payload as? ArchivedCompleteHpBarObserved ?: return@mapNotNull null
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            val appearance = reading.appearanceStartedAtNanos ?: return@mapNotNull null
            if (row.sourceId != "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" || reading.side != side ||
                appearance > at || appearanceAt(appearance) != charge.recipientAppearanceAtNanos ||
                at !in maxOf(charge.recipientAppearanceAtNanos, phaseStart - PREPARATION_TAIL)..phaseEnd ||
                row.confidence?.let { it in .80f..1f } != true ||
                !reading.hasCompleteGeometry()) return@mapNotNull null
            Bar(row.articleId, at, reading)
        }.groupBy { it.at }
        val bars = barSources.values.mapNotNull { samples ->
            samples.minBy { it.id }.takeIf { samples.map { it.reading }.distinct().size == 1 }
        }.sortedBy { it.at }
        val damage = bars.firstNotNullOfOrNull { bar ->
            val hp = bar.reading
            val wholeOrange = hp.status == "DAMAGE_COLOR" && hp.candidateStartedAtNanos == bar.at &&
                hp.unmaskedUncertainColumns == 0
            val visibleOrange = hp.status == "UNRESOLVED_COLOR" && hp.coherentDamageColor == true
            if (bar.at !in phaseStart..charge.faintSourceAtNanos || !(wholeOrange || visibleOrange) ||
                hp.liveColumns != 0 || hp.damageColumns < 3 ||
                barSources.any { (at, samples) -> at >= bar.at && samples.any { it.reading.hasLiveColor() } })
                return@firstNotNullOfOrNull null
            bars.lastOrNull { before -> before.at < bar.at && before.reading.hasSettledLife() &&
                before.reading.sourceWidth == hp.sourceWidth &&
                before.reading.sourceHeight == hp.sourceHeight }?.let { bar to it }
        }
        val phases = rows.flatMap { row ->
            val batch = row.payload as? ArchivedTerminalParticleObservations ?: return@flatMap emptyList()
            if (row.sourceId != "TERMINAL_PARTICLE_WITNESS" || batch.requestedRecipient != side ||
                batch.phaseAtNanos !in maxOf(charge.recipientAppearanceAtNanos, phaseStart - PREPARATION_TAIL) until phaseEnd)
                return@flatMap emptyList()
            batch.samples.filter { it.sourceAtNanos in maxOf(phaseStart, batch.phaseAtNanos) until
                minOf(phaseEnd, batch.sourceDeadlineNanos) }.map { batch.phaseAtNanos to Sighting(row, it) }
        }.groupBy({ it.first }, { it.second }).values.mapNotNull { samples ->
            val byTime = samples.groupBy { it.sample.sourceAtNanos }.values
            if (byTime.any { at -> at.map { it.sample }.distinct().size != 1 }) return@mapNotNull null
            byTime.map { it.minBy { sighting -> sighting.row.articleId } }.sortedBy { it.sample.sourceAtNanos }
        }
        val relatedPhase = damage?.let { (hp, _) -> phases.singleOrNull {
            it.first().sample.sourceAtNanos <= hp.at && it.last().sample.sourceAtNanos >= hp.at
        } }
        val contact = damage?.let { (hp, prior) -> relatedPhase?.zipWithNext()?.firstOrNull { (previous, current) ->
            val at = current.sample.sourceAtNanos
            hp.at - at in 0..MAX_CONTACT_TO_DAMAGE && current.sample.isAdjacentTo(previous.sample) &&
                current.sample.flashes.any { it.isLocalContact(hp.reading, prior.reading, current.sample) } &&
                previous.sample.flashes.none { it.isLocalContact(hp.reading, prior.reading, previous.sample) }
        } }
        val departures = (relatedPhase?.let(::listOf) ?: phases).flatMap { sightings ->
            val frames = sightings.map { TerminalEffectFrame(it.row.articleId, it.sample) }
            TerminalCollapseSequences.find(frames) + if (side == "PLAYER")
                TerminalWhiteCoreSequences.find(frames) else emptyList()
        }.filter { burst ->
            burst.startedAt > (damage?.first?.at ?: charge.moveSourceAtNanos) && burst.clearedAt <= phaseEnd &&
                burst.startedAt >= charge.faintSourceAtNanos - MAX_DEPARTURE_BEFORE_FAINT &&
            barSources.none { (at, samples) -> at >= burst.startedAt && samples.any { it.reading.hasLiveColor() } }
        }
        val departure = departures.minByOrNull { it.startedAt }?.takeIf { first ->
            departures.all { it.startedAt < first.clearedAt }
        }
        if (damage == null && departure == null) return null
        val empty = damage?.let { (hp, _) -> bars.firstOrNull {
            it.at > hp.at && it.reading.status == "VISIBLE_EMPTY" && it.reading.liveColumns == 0 &&
                it.reading.damageColumns == 0 && it.reading.unmaskedUncertainColumns == 0
        } }
        val orangeUntil = damage?.let { (first, _) ->
            val last = bars.lastOrNull { bar ->
                bar.at >= first.at && bar.at < (empty?.at ?: phaseEnd) &&
                    bar.reading.candidateStartedAtNanos == first.at &&
                    bar.reading.status in setOf("DAMAGE_COLOR", "SUSTAINED_DAMAGE_COLOR")
            } ?: first
            minOf(empty?.at ?: (last.at + 120_000_000L), departure?.startedAt ?: phaseEnd)
        }
        return ReplayArchivedChargeVisual(
            recipientSide = side,
            contactAtNanos = contact?.second?.sample?.sourceAtNanos,
            firstDamageAtNanos = damage?.first?.at,
            departureVisual = departure?.let { ReplayFaintVisualInterval(it.startedAt, it.clearedAt, contraction = true) },
            contactArticleIds = contact?.let {
                listOf(it.first.row.articleId, it.second.row.articleId, requireNotNull(damage).second.id).distinct()
            }.orEmpty(),
            firstDamageArticleId = damage?.first?.id,
            departureArticleIds = departure?.evidenceReferences.orEmpty(),
            orangeFraction = damage?.first?.reading?.let { it.damageColumns.toFloat() / it.interiorColumns },
            orangeHasVerifiedEmptyRemainder = damage?.first?.reading?.unmaskedUncertainColumns == 0,
            orangeDisplayUntilNanos = orangeUntil,
            emptyAtNanos = empty?.at,
        )
    }

    private fun ArchivedCompleteHpBarObserved.hasCompleteGeometry(): Boolean {
        val width = barRight - barLeft
        val height = barBottom - barTop
        return barLeft >= 0 && barRight in 1..sourceWidth && barTop >= 0 && barBottom in 1..sourceHeight &&
            height >= 3 && width / height >= 6 && interiorColumns in 32..width &&
            liveColumns in 0..interiorColumns && damageColumns in 0..(interiorColumns - liveColumns)
    }

    private fun ArchivedCompleteHpBarObserved.hasLiveColor() = status == "LIVE_COLOR" && liveColumns > 0

    private fun ArchivedCompleteHpBarObserved.hasSettledLife() = hasLiveColor() && damageColumns == 0

    private fun TerminalParticleSample.isAdjacentTo(previous: TerminalParticleSample) =
        status == "SAMPLED" && previous.status in setOf("SAMPLED", "BASELINE") &&
            previousSourceAtNanos == previous.sourceAtNanos && sourceAtNanos - previous.sourceAtNanos in 1..150_000_000L &&
            sourceWidth == previous.sourceWidth && sourceHeight == previous.sourceHeight && bounds == previous.bounds &&
            publicationStream != null && publicationStream == previous.publicationStream &&
            publicationSequence != null && previous.publicationSequence?.let { publicationSequence > it } == true

    private fun TerminalFlashFeature.isLocalContact(
        bar: ArchivedCompleteHpBarObserved, previousBar: ArchivedCompleteHpBarObserved, sample: TerminalParticleSample,
    ): Boolean {
        if (sample.sourceWidth != bar.sourceWidth || sample.sourceHeight != bar.sourceHeight) return false
        val bounds = sample.bounds ?: return false
        if (bounds.size != 4 || x !in bounds[0].toDouble()..bounds[2].toDouble() ||
            y !in bounds[1].toDouble()..bounds[3].toDouble()) return false
        val width = bar.barRight - bar.barLeft
        val frameArea = sample.sourceWidth.toDouble() * sample.sourceWidth
        return area in (.012 * frameArea).toInt()..(.030 * frameArea).toInt() && density in .4..1.0 &&
            x in (minOf(bar.barLeft, previousBar.barLeft) - width * .25)..
                (maxOf(bar.barRight, previousBar.barRight) + width * .25) &&
            y - bar.barBottom in width * .3..width * 1.8
    }

    private const val PREPARATION_TAIL = 4_000_000_000L
    private const val MAX_CONTACT_TO_DAMAGE = 700_000_000L
    private const val MAX_DEPARTURE_BEFORE_FAINT = 1_500_000_000L
}
