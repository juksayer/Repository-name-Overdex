package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedAttackIncoming
import com.example.overdex.battle.archive.ArchivedAudioCaptured
import com.example.overdex.battle.archive.ArchivedBattleCryLocalized
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedFinishingHitCredited
import com.example.overdex.battle.archive.ArchivedPlayerActiveIdentityResolved
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import kotlin.math.abs
import kotlinx.serialization.Serializable

/** Source timing for a shielded charge and a separate finish during the same stalled scene. */
@Serializable
data class ReplayStalledReceivingChargeReview(
    val recordingSha256: String,
    val incomingArticleId: String,
    val first: Release,
    val second: Release,
    val shieldCropArticleIds: List<String>,
    val nearOutlineArticleId: String,
    val cryArticleId: String,
    val faintArticleId: String,
    val creditArticleId: String,
    val phases: NativePhases,
    val shieldChoiceCount: Int,
    val shieldRemainingAfterSpend: Int,
    val nearHp: List<ReplayFastMoveHpVisualReview.Sample>,
    val opponentBodyOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame,
    val playerHpOutOfFrame: ReplayReceivingChargeVisualReview.OutOfFrame? = null,
    val shieldArtwork: ReplayShieldedReceivingArtReview? = null,
    val playerBody: ReplayStalledPlayerBodyReview? = null,
) {
    @Serializable data class Release(val useArticleId: String, val announcementArticleId: String, val repeatBannerArticleId: String)

    @Serializable data class NativePhases(
        val incoming: Long,
        val choice: Long,
        val shield: Long,
        val choiceClear: Long,
        val firstRelease: Long,
        val firstSlash: Long,
        val firstSlashClear: Long,
        val farHpConcealed: Long,
        val firstCloseCamera: Long,
        val lastOneShield: Long,
        val firstSpend: Long,
        val firstBannerClear: Long,
        val waitStart: Long,
        val secondRelease: Long,
        val waitClear: Long,
        val lastLiving: Long,
        val secondImpact: Long,
        val playerHpClear: Long,
        val wideCamera: Long,
        val secondBannerClear: Long,
        val faintStart: Long,
        val faintClear: Long,
        val burstClear: Long,
        val visualEnd: Long,
    ) {
        internal fun orderedTimes() = listOf(incoming, choice, shield, choiceClear, firstRelease, firstSlash, firstCloseCamera,
            lastOneShield, firstSpend, firstBannerClear, waitStart, secondRelease, waitClear, lastLiving, secondImpact,
            playerHpClear, wideCamera, faintStart, faintClear, burstClear, visualEnd)
    }

    internal fun resolve(
        archive: MatchArchive,
        start: Long,
        end: Long,
        verifiedRecordingSha256: String?,
        visualTime: (Long) -> Long?,
    ): ReplayStalledReceivingChargeInterval? {
        if (!archive.mediaIncluded || !recordingSha256.matches(HASH) || recordingSha256 != verifiedRecordingSha256 ||
            shieldChoiceCount != 1 || shieldRemainingAfterSpend != 0) return null
        val visual = phases.orderedTimes().map { pts -> pts to (visualTime(pts)?.takeIf { it in start until end } ?: return null) }
        if (!visual.map { it.second }.strictlyIncreasing()) return null
        val mapped = visual.toMap()
        fun at(pts: Long) = mapped.getValue(pts)
        val p = phases
        val firstSlashClear = visualTime(p.firstSlashClear) ?: return null
        val farHpConcealed = visualTime(p.farHpConcealed) ?: return null
        val secondBannerClear = visualTime(p.secondBannerClear) ?: return null
        if (at(p.choice) - at(p.incoming) !in 1..5 * S || at(p.shield) - at(p.choice) !in 1..5 * S ||
            at(p.choiceClear) - at(p.shield) !in 1..500_000_000L || at(p.firstRelease) - at(p.shield) !in 1..9 * S ||
            at(p.firstSpend) - at(p.lastOneShield) !in 1..250_000_000L ||
            firstSlashClear !in (at(p.firstSlash) + 1)..at(p.firstCloseCamera) ||
            farHpConcealed !in (at(p.firstSlash) + 1)..at(p.firstCloseCamera) ||
            secondBannerClear !in at(p.secondImpact)..at(p.faintStart) ||
            at(p.firstSpend) - at(p.firstSlash) !in 1..S || at(p.waitStart) - at(p.firstBannerClear) !in 1..8 * S ||
            at(p.waitClear) - at(p.waitStart) !in S..12 * S || at(p.secondImpact) - at(p.secondRelease) !in 1..3 * S ||
            at(p.secondImpact) - at(p.lastLiving) !in 1..250_000_000L ||
            at(p.faintClear) - at(p.secondImpact) !in 1..4 * S || at(p.burstClear) - at(p.faintClear) !in 1..2 * S ||
            at(p.visualEnd) - at(p.burstClear) !in 1..S) return null

        val source = Source(archive, start, end)
        val incoming = source.incoming(incomingArticleId) ?: return null
        val firstRelease = source.release(first) ?: return null
        val secondRelease = source.release(second) ?: return null
        if (firstRelease.move != secondRelease.move || firstRelease.speciesId != secondRelease.speciesId ||
            !firstRelease.species.equals(secondRelease.species, ignoreCase = true) ||
            firstRelease.at - incoming.at !in S..12 * S || secondRelease.at - firstRelease.at !in 4 * S..20 * S ||
            firstRelease.startVideoLead(at(p.firstRelease)) !in 0..3 * S ||
            secondRelease.startVideoLead(at(p.secondRelease)) !in 0..3 * S ||
            incoming.at - at(p.incoming) !in 0..2 * S ||
            (incoming.crops + firstRelease.crops + secondRelease.crops).distinct().size != 5) return null

        val terminal = source.terminal(cryArticleId, faintArticleId, creditArticleId, secondRelease) ?: return null
        if (firstRelease.speciesId == terminal.speciesId || terminal.cryAt - at(p.secondImpact) !in 0..2 * S ||
            abs(terminal.faintAt - terminal.cryAt) > 150_000_000L || terminal.faintAt >= at(p.faintClear)) return null

        val shieldCrops = source.firstShieldCrops(shieldCropArticleIds,
            at(p.shield), at(p.firstSlash), at(p.firstSpend), at(p.waitStart)) ?: return null
        val near = source.nearOutline(nearOutlineArticleId, terminal) ?: return null
        if (near.at !in at(p.firstSlash)..(at(p.firstSpend) + S)) return null
        fun hidden(native: ReplayReceivingChargeVisualReview.OutOfFrame): LongRange? {
            val absent = visualTime(native.firstAbsentVideoNanos) ?: return null
            val visible = visualTime(native.firstVisibleVideoNanos) ?: return null
            return if (absent < visible) absent until visible else null
        }
        val hiddenOpp = hidden(opponentBodyOutOfFrame) ?: return null
        if (hiddenOpp.first !in at(p.firstSlash)..at(p.firstSpend) || hiddenOpp.last + 1 != at(p.wideCamera)) return null
        val hiddenNear = playerHpOutOfFrame?.let { native ->
            val gap = hidden(native) ?: return null
            if (gap.first <= at(p.secondImpact) || gap.last >= at(p.playerHpClear)) return null
            gap
        }
        val hp = resolveNearHp(visualTime, p, near, hiddenNear, at(p.playerHpClear)) ?: return null
        val art = shieldArtwork?.resolve(at(p.shield), at(p.visualEnd), visualTime)
        val refs = (incoming.references + firstRelease.references + secondRelease.references + terminal.references +
            shieldCrops + nearOutlineArticleId).distinct()
        return ReplayStalledReceivingChargeInterval(
            firstRelease.useArticleId, secondRelease.useArticleId, firstRelease.bannerArticleId, secondRelease.bannerArticleId,
            firstRelease.species, firstRelease.speciesId, terminal.defender, terminal.speciesId, firstRelease.move,
            at(p.incoming), at(p.choice) until at(p.choiceClear), at(p.shield), at(p.firstRelease), at(p.firstSlash),
            at(p.firstCloseCamera), at(p.firstSpend), (at(p.lastOneShield) + 1)..at(p.firstSpend), at(p.firstBannerClear),
            at(p.firstSlash) until firstSlashClear, secondBannerClear,
            at(p.waitStart) until at(p.waitClear), at(p.secondRelease), at(p.secondImpact), (at(p.lastLiving) + 1)..at(p.secondImpact),
            at(p.faintStart), at(p.faintClear), at(p.faintClear) until at(p.burstClear), terminal.cryAt, terminal.faintAt,
            faintArticleId, creditArticleId, hp.livingFraction, hp.orangeFraction, hp.lastVisibleAt, at(p.playerHpClear), hp.track, hp.paint,
            hiddenOpp, farHpConcealed, at(p.wideCamera), at(p.visualEnd), shieldChoiceCount, shieldRemainingAfterSpend, art, refs,
        )
    }

    private data class NearHp(val livingFraction: Float, val orangeFraction: Float, val lastVisibleAt: Long,
                              val track: ReplayReviewedHpTrack, val paint: List<Pair<Long, ReplayHpState>>)

    private fun resolveNearHp(visualTime: (Long) -> Long?, phases: NativePhases, near: LivingOutline,
                              hidden: LongRange?, clear: Long): NearHp? {
        val samples = nearHp
        if (samples.size !in 5..120 || !samples.map { it.videoNanos }.strictlyIncreasing() ||
            samples.first().videoNanos !in phases.firstCloseCamera..phases.lastOneShield ||
            samples.last().videoNanos !in phases.secondImpact..(phases.secondImpact + 250_000_000L)) return null
        val unspent = samples.singleOrNull { it.videoNanos == phases.lastOneShield } ?: return null
        val spent = samples.singleOrNull { it.videoNanos == phases.firstSpend } ?: return null
        val lastLive = samples.singleOrNull { it.videoNanos == phases.lastLiving } ?: return null
        val killed = samples.singleOrNull { it.videoNanos == phases.secondImpact } ?: return null
        if (abs(unspent.liveFraction - near.liveFloor) > .04f || abs(unspent.liveFraction - spent.liveFraction) > .01f ||
            abs(lastLive.liveFraction - unspent.liveFraction) > .02f || killed.liveColumns != 0 ||
            abs(lastLive.liveFraction * killed.interiorColumns - killed.orangeColumns) > 3f ||
            abs(lastLive.placement.centerX - killed.placement.centerX) > .02f ||
            abs(lastLive.placement.centerY - killed.placement.centerY) > .02f ||
            abs(lastLive.placement.width - killed.placement.width) > .02f) return null
        val before = samples.takeWhile { it.videoNanos < phases.secondImpact }
        if (before.none { it.videoNanos in phases.waitStart..phases.waitClear } ||
            before.any { it.liveColumns <= 0 || it.orangeColumns !in 0..2 || it.fillColor != "YELLOW" ||
                abs(it.liveFraction - unspent.liveFraction) > .02f } ||
            samples.drop(before.size).any { it.liveColumns != 0 || it.orangeColumns <= 0 || it.fillColor != "ORANGE" }) return null
        val placements = samples.map { sample ->
            val at = visualTime(sample.videoNanos) ?: return null
            if (hidden?.contains(at) == true || !sample.placement.isComplete() || sample.interiorColumns !in 40..1000 ||
                sample.liveColumns !in 0..sample.interiorColumns ||
                sample.orangeColumns !in 0..sample.interiorColumns - sample.liveColumns) return null
            ReplayReviewedHpTrack.Sample(at, sample.placement)
        }
        if (!placements.map { it.atNanos }.strictlyIncreasing() || clear - placements.last().atNanos !in 1..200_000_000L) return null
        val paint = samples.zip(placements).map { (sample, placement) ->
            val visual = sample.state()
            placement.atNanos to if (sample.liveColumns > 0) visual.copy(damageTrailFraction = null) else visual
        }
        return NearHp(lastLive.liveFraction, killed.orangeColumns.toFloat() / killed.interiorColumns, placements.last().atNanos,
            ReplayReviewedHpTrack(placements, listOfNotNull(hidden)), paint)
    }

    private data class Incoming(val at: Long, val crops: List<String>, val references: List<String>)

    private data class NamedRelease(
        val at: Long, val species: String, val speciesId: Int, val move: String,
        val useArticleId: String, val bannerArticleId: String, val crops: List<String>, val references: List<String>,
    ) {
        fun startVideoLead(visualAt: Long) = at - visualAt
    }

    private data class Terminal(
        val defender: String, val speciesId: Int, val appearanceAt: Long, val cryAt: Long, val faintAt: Long,
        val references: List<String>,
    )

    private data class LivingOutline(val at: Long, val liveFloor: Float)

    private class Source(archive: MatchArchive, private val start: Long, private val end: Long) {
        private val rows = archive.articles.filter { it.matchId == archive.matchId }.groupBy { it.articleId }

        private fun row(id: String) = rows[id]?.singleOrNull()?.takeIf { it.monotonicTimeNanos in start until end }
        private fun links(article: ArchivedRealityArticle) = ReplayUncataloguedChargeBanner.linked(article).mapNotNull(::row)

        private fun crop(article: ArchivedRealityArticle, sourceId: String, cropName: String) =
            (article.payload as? ArchivedCropCaptured)?.takeIf { article.sourceId == sourceId && it.cropName == cropName &&
                it.overlayBounds == null && ReplayUncataloguedChargeBanner.validNativeCrop(it) }

        private fun bannerCrop(banner: ArchivedRealityArticle, text: String): ArchivedRealityArticle? {
            if (banner.sourceId != "ANNOUNCEMENT_WITNESS" ||
                !(banner.payload as? ArchivedRawText)?.value?.trim().equals(text, true)) return null
            return links(banner).singleOrNull { it.monotonicTimeNanos == banner.monotonicTimeNanos &&
                it.sourceId in BANNER_SOURCES && crop(it, it.sourceId, "AnnouncementCrop") != null }
        }

        fun incoming(id: String): Incoming? {
            val typed = row(id)?.takeIf { it.sourceId == "ATTACK_INCOMING_WITNESS" && it.payload == ArchivedAttackIncoming }
                ?: return null
            val banner = links(typed).singleOrNull { it.monotonicTimeNanos == typed.monotonicTimeNanos &&
                it.sourceId == "ANNOUNCEMENT_WITNESS" } ?: return null
            val picture = bannerCrop(banner, "Attack incoming!") ?: return null
            return Incoming(requireNotNull(typed.monotonicTimeNanos), listOf(picture.articleId), listOf(id, banner.articleId, picture.articleId))
        }

        fun release(key: Release): NamedRelease? {
            val use = row(key.useArticleId)?.takeIf { it.sourceId == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" } ?: return null
            val spent = use.payload as? ArchivedChargedMoveEnergySpent ?: return null
            val typed = row(key.announcementArticleId)?.takeIf { it.sourceId == "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS" &&
                it.payload == ArchivedChargeMoveUsedAnnounced && it.monotonicTimeNanos == use.monotonicTimeNanos } ?: return null
            if (spent.side != "OPPONENT" || spent.speciesName.isBlank() || spent.moveName.isBlank() || spent.energyCost !in 1..100) return null
            val time = requireNotNull(use.monotonicTimeNanos)
            val banner = links(typed).singleOrNull { it.sourceId == "ANNOUNCEMENT_WITNESS" && it.monotonicTimeNanos == time } ?: return null
            val owner = links(use).singleOrNull { article ->
                val species = article.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@singleOrNull false
                species.side == "OPPONENT" && species.speciesName.equals(spent.speciesName, true) &&
                    (species.speciesId ?: 0) > 0 && requireNotNull(article.monotonicTimeNanos) <= time
            } ?: return null
            val ownerId = requireNotNull((owner.payload as ArchivedActivePokemonSpeciesWitnessed).speciesId)
            if (banner !in links(use)) return null
            val text = "${spent.speciesName} used ${spent.moveName}!"
            val picture = bannerCrop(banner, text) ?: return null
            val repeat = row(key.repeatBannerArticleId)?.takeIf { requireNotNull(it.monotonicTimeNanos) - time in 1..2 * S } ?: return null
            val repeatPicture = bannerCrop(repeat, text) ?: return null
            if ((picture.payload as ArchivedCropCaptured).sha256 == (repeatPicture.payload as ArchivedCropCaptured).sha256) return null
            return NamedRelease(time, spent.speciesName, ownerId, spent.moveName, use.articleId, banner.articleId,
                listOf(picture.articleId, repeatPicture.articleId), listOf(use, typed, owner, banner, picture, repeat, repeatPicture).map { it.articleId })
        }

        fun terminal(cryId: String, faintId: String, creditId: String, second: NamedRelease): Terminal? {
            val faint = row(faintId) ?: return null
            val p = faint.payload as? ArchivedActivePokemonFaintedWitnessed ?: return null
            val defender = p.speciesName?.takeIf { it.isNotBlank() } ?: return null
            val speciesId = p.speciesId?.takeIf { it > 0 } ?: return null
            if (p.side != "PLAYER") return null
            val cry = row(cryId)?.takeIf { it.sourceId == "LOCALIZED_BATTLE_CRY_WITNESS" } ?: return null
            val recognized = cry.payload as? ArchivedBattleCryLocalized ?: return null
            val audio = links(cry).singleOrNull { clip ->
                val capture = clip.payload as? ArchivedAudioCaptured ?: return@singleOrNull false
                clip.sourceId == "LOCALIZED_CRY_AUDIO_CAPTURE" && capture.captureSource == "PLAYBACK_POKEMON_GO" &&
                    capture.sha256.matches(HASH) && capture.artifactPath == "artifacts/audio/sha256/${capture.sha256}.wav" &&
                    capture.mediaType == "audio/wav" && capture.byteCount > 44 &&
                    requireNotNull(cry.monotonicTimeNanos) - requireNotNull(clip.monotonicTimeNanos) in 0..capture.durationNanos
            } ?: return null
            val cryAt = requireNotNull(cry.monotonicTimeNanos)
            val faintAt = requireNotNull(faint.monotonicTimeNanos)
            if (recognized.speciesId != speciesId || recognized.correlation !in .9f..1f ||
                recognized.durationNanos !in 100_000_000L..3 * S || cryAt <= second.at || faintAt < cryAt) return null
            val credit = row(creditId)?.takeIf { it.sourceId == "FINISHING_HIT_INTERPRETER" } ?: return null
            val c = credit.payload as? ArchivedFinishingHitCredited ?: return null
            if (!c.valid || c.faintArticleId != faintId || c.moveArticleId != second.useArticleId || c.moveSourceAtNanos != second.at ||
                c.attackingSide != "OPPONENT" || !c.attackerSpeciesName.equals(second.species, true) || !c.moveName.equals(second.move, true) ||
                c.damagedSide != "PLAYER" || !c.recipientSpeciesName.equals(defender, true) || c.moveKind != "CHARGED" ||
                c.landingAtNanos !in second.at..faintAt || credit.monotonicTimeNanos != faintAt || faint !in links(credit)) return null
            val identity = links(faint).singleOrNull { row ->
                val active = row.payload as? ArchivedPlayerActiveIdentityResolved ?: return@singleOrNull false
                active.speciesId == speciesId && active.speciesName.equals(defender, true) && active.appearanceStartedAtNanos < second.at
            } ?: return null
            if (second.useArticleId !in links(faint).map { it.articleId }) return null
            return Terminal(defender, speciesId, (identity.payload as ArchivedPlayerActiveIdentityResolved).appearanceStartedAtNanos,
                cryAt, faintAt, listOf(faintId, creditId, cryId, audio.articleId, identity.articleId))
        }

        fun firstShieldCrops(ids: List<String>, selected: Long, slash: Long, spent: Long, wait: Long): List<String>? {
            if (ids.size !in 3..6 || ids.distinct().size != ids.size) return null
            val witnesses = ids.map { id ->
                val frame = row(id) ?: return null
                val picture = crop(frame, "CHARGED_IMPACT_HP_CAPTURE", "ChargedImpactHpCrop") ?: return null
                Triple(requireNotNull(frame.monotonicTimeNanos), picture, id)
            }
            if (!witnesses.map { it.first }.strictlyIncreasing() || witnesses.map { it.second.sha256 }.distinct().size != ids.size ||
                witnesses.map { it.second.sourceWidth to it.second.sourceHeight }.distinct().size != 1 ||
                witnesses.count { it.first in selected until slash } != 1 || witnesses.count { it.first in spent until wait } < 2 ||
                witnesses.any { it.first !in selected until wait }) return null
            return ids
        }

        fun nearOutline(id: String, terminal: Terminal): LivingOutline? {
            val outline = row(id)?.takeIf { it.sourceId == "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS" &&
                it.confidence?.let { c -> c in .8f..1f } == true } ?: return null
            val p = outline.payload as? ArchivedCompleteHpBarObserved ?: return null
            if (!ReplaySliverExchange.whole(p, "PLAYER") || p.status != "LIVE_COLOR" || p.liveColumns <= 0 ||
                p.damageColumns !in 0..2 || p.appearanceStartedAtNanos != terminal.appearanceAt) return null
            // The retained row establishes a surviving same-appearance outline. Its uncertain tail does not set Replay HP.
            return LivingOutline(requireNotNull(outline.monotonicTimeNanos), p.liveColumns.toFloat() / p.interiorColumns)
        }
    }

    companion object {
        private const val S = 1_000_000_000L
        private val HASH = Regex("[a-f0-9]{64}")
        private val BANNER_SOURCES = setOf("ANNOUNCEMENT_CROP_CAPTURE", "CHARGED_IMPACT_ANNOUNCEMENT_CAPTURE")
        private fun List<Long>.strictlyIncreasing() = zipWithNext().all { (before, after) -> before < after }
    }
}

internal data class ReplayStalledReceivingChargeInterval(
    val firstUseArticleId: String, val secondUseArticleId: String, val firstBannerArticleId: String, val secondBannerArticleId: String,
    val attacker: String, val attackerSpeciesId: Int, val defender: String, val defenderSpeciesId: Int, val move: String,
    val incomingAtNanos: Long, val choiceFrames: LongRange, val shieldAtNanos: Long, val firstReleaseAtNanos: Long,
    val firstSlashAtNanos: Long, val firstCloseCameraAtNanos: Long, val firstSpendAtNanos: Long, val firstSpendRangeNanos: LongRange,
    val firstBannerClearAtNanos: Long, val firstEffectFrames: LongRange, val secondBannerClearAtNanos: Long,
    val waitFrames: LongRange, val secondReleaseAtNanos: Long, val secondImpactAtNanos: Long,
    val secondImpactRangeNanos: LongRange, val faintStartAtNanos: Long, val faintClearAtNanos: Long, val burstFrames: LongRange,
    val crySourceAtNanos: Long, val faintSourceAtNanos: Long, val faintArticleId: String, val creditArticleId: String,
    val livingHpFraction: Float, val terminalOrangeFraction: Float, val playerHpLastVisibleAtNanos: Long,
    val playerHpClearAtNanos: Long, val playerHpTrack: ReplayReviewedHpTrack, private val playerHpPaint: List<Pair<Long, ReplayHpState>>,
    val opponentBodyOutOfFrame: LongRange,
    val farHpConcealedFromNanos: Long, val wideCameraAtNanos: Long, val visualEndAtNanos: Long,
    val shieldChoiceCount: Int, val shieldRemainingAfterSpend: Int,
    val shieldArtwork: ReplayShieldedReceivingArt?, val sourceArticleIds: List<String>,
) {
    val activeFrames get() = incomingAtNanos until visualEndAtNanos
    val firstBannerFrames get() = firstReleaseAtNanos until firstBannerClearAtNanos
    val secondBannerFrames get() = secondReleaseAtNanos until secondBannerClearAtNanos

    fun playerHpPlacementAt(cursor: Long): ReplayReviewedHpPlacement? = if (cursor >= playerHpClearAtNanos) null
        else playerHpTrack.placementAt(cursor, bridgeStableGeometry = true, maxAdjacentGapNanos = 180_000_000L)

    fun playerHpAt(cursor: Long): ReplayHpState? {
        if (playerHpPlacementAt(cursor) == null) return null
        val index = playerHpPaint.binarySearchBy(cursor) { it.first }
        return playerHpPaint.getOrNull(if (index >= 0) index else -index - 2)?.second
    }
}
