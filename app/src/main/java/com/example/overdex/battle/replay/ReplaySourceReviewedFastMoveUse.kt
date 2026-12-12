package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedAttackIncoming
import com.example.overdex.battle.archive.ArchivedAudioCaptured
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedFastMoveIdentified
import com.example.overdex.battle.archive.ArchivedFastMoveSoundMeasured
import com.example.overdex.battle.archive.ArchivedPlayerTeamSlotConfigured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Local source review of an otherwise missing player Fast Move and a surviving recipient. */
@Serializable
data class ReplaySourceReviewedFastMoveUse(
    val attackerBadgeArticleId: String,
    val recipientEntryArticleId: String,
    val recipientBadgeArticleId: String,
    val identifiedMoveArticleId: String,
    val audioArticleId: String,
    val audioOriginVideoNanos: Long,
    val audioOriginCorrelation: Float,
    val audioFragments: List<AudioFragment>,
    val firstFireVideoNanos: Long,
    val fireContactVideoNanos: Long,
    val fireFadeVideoNanos: Long,
    val fireClearVideoNanos: Long,
    val impactProfileArticleId: String,
    val impactReadingArticleId: String? = null,
    val settledProfileArticleId: String,
    val settledReadingArticleId: String,
    val hpTrail: List<ReplayFastMoveHpVisualReview.Sample>,
    val videoOnlyOnset: VideoOnlyOnset? = null,
    val heldTrail: HeldTrail? = null,
) {
    @Serializable
    data class AudioFragment(
        val templateArticleId: String,
        val videoAtNanos: Long,
        val videoCorrelation: Float,
        val retainedOffsetNanos: Long? = null,
        val retainedCorrelation: Float? = null,
    )

    /** The nearby archived playback calibrates the source clock but does not contain this onset. */
    @Serializable data class VideoOnlyOnset(val recordingSha256: String)

    /** The follow-up profile still has orange. The source shows no dry rail before concealment. */
    @Serializable data class HeldTrail(
        val baselineProfileArticleId: String,
        val baselineReadingArticleId: String,
        val incomingArticleId: String,
        val incomingMatchedVideoNanos: Long,
        val incomingVideoNanos: Long,
        val releaseArticleId: String,
        val shieldChoiceVideoNanos: Long,
        val shieldChoiceCount: Int,
        val shieldSelectionVideoNanos: Long,
        val releaseVideoNanos: Long,
        val firstConcealedVideoNanos: Long,
    )

    internal fun resolve(archive: MatchArchive, start: Long, end: Long,
                         visualTime: (Long) -> Long?): ReplayQualifiedFastMoveUse? = resolve(archive, start, end, null, visualTime)

    internal fun resolve(
        archive: MatchArchive, start: Long, end: Long, verifiedRecordingSha256: String?,
        visualTime: (Long) -> Long?,
    ): ReplayQualifiedFastMoveUse? {
        // A recording-only claim requires the retained source media and the full recording independently checked by the caller.
        if ((videoOnlyOnset == null) != (heldTrail == null)) return null
        if (videoOnlyOnset != null && (!archive.mediaIncluded || !videoOnlyOnset.recordingSha256.matches(HASH) ||
                videoOnlyOnset.recordingSha256 != verifiedRecordingSha256)) return null
        val proof = Source(archive, start, end)
        val attacker = proof.nativeBadge(attackerBadgeArticleId, "PLAYER") ?: return null
        val recipient = proof.nativeBadge(recipientBadgeArticleId, "OPPONENT") ?: return null
        val entry = proof.row(recipientEntryArticleId) ?: return null
        val entryAt = entry.monotonicTimeNanos?.takeIf { it in start until end } ?: return null
        val entrySpecies = entry.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
        if (attacker.speciesId == recipient.speciesId || entry.sourceId != "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" ||
            entrySpecies.side != "OPPONENT" || entrySpecies.speciesId != recipient.speciesId ||
            speciesKey(entrySpecies.speciesName) != speciesKey(recipient.speciesName) ||
            entrySpecies.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") != true ||
            entry.confidence?.let { it in .8f..1f } != true) return null
        val entryBanner = proof.linked(entry).singleOrNull {
            val text = it.payload as? ArchivedRawText
            it.sourceId == "ANNOUNCEMENT_WITNESS" && it.monotonicTimeNanos == entryAt &&
                text?.value?.trim().equals("Go, ${recipient.speciesName}!", true)
        } ?: return null
        val entryCrop = proof.linked(entryBanner).singleOrNull {
            val crop = it.payload as? ArchivedCropCaptured ?: return@singleOrNull false
            it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" && it.monotonicTimeNanos == entryAt &&
                crop.cropName == "AnnouncementCrop" && crop.overlayBounds == null && ReplayUncataloguedChargeBanner.validNativeCrop(crop)
        } ?: return null
        val moveRow = proof.row(identifiedMoveArticleId) ?: return null
        val moveAt = moveRow.monotonicTimeNanos?.takeIf { it in start until end } ?: return null
        val move = moveRow.payload as? ArchivedFastMoveIdentified ?: return null
        if (moveRow.sourceId != "FAST_MOVE_CADENCE_INTERPRETER" || move.side != "PLAYER" || move.moveName.isBlank() ||
            speciesKey(move.speciesName) != speciesKey(attacker.speciesName) ||
            move.moveDurationNanos !in REPLAY_TURN_NANOS..6 * REPLAY_TURN_NANOS) return null
        val config = proof.linked(moveRow).singleOrNull { row ->
            val team = row.payload as? ArchivedPlayerTeamSlotConfigured ?: return@singleOrNull false
            row.sourceId == "CURRENT_TEAM_CONFIGURATION" && team.speciesId == attacker.speciesId &&
                row.monotonicTimeNanos?.let { it <= moveAt } == true &&
                speciesKey(team.speciesName) == speciesKey(attacker.speciesName) && team.fastMoveName.equals(move.moveName, true)
        } ?: return null
        val audio = resolveAudio(proof, move.moveName, visualTime) ?: return null
        val trail = resolveHp(proof, recipient.speciesName, visualTime) ?: return null
        val fire = visualTime(firstFireVideoNanos)?.takeIf { it in start until end } ?: return null
        val contact = visualTime(fireContactVideoNanos)?.takeIf { it in start until end } ?: return null
        val fade = visualTime(fireFadeVideoNanos)?.takeIf { it in start until end } ?: return null
        val clear = visualTime(fireClearVideoNanos)?.takeIf { it in start until end } ?: return null
        val begin = audio.onset.first
        val impact = trail.visual.firstDamageAtNanos
        if (fire >= contact || contact > impact || impact > fade || fade >= clear || clear - fire > 3_000_000_000L ||
            abs(begin - fire) > 300_000_000L || begin >= trail.visual.firstAtNanos ||
            impact - begin !in 1..move.moveDurationNanos ||
            minOf(fire, begin) - entryAt !in 0..3_000_000_000L || moveAt > begin ||
            minOf(fire, begin) - attacker.atNanos !in 0..12_000_000_000L) return null
        if (videoOnlyOnset == null) {
            if (recipient.atNanos - impact !in 0..4_000_000_000L) return null
        } else if (recipient.atNanos !in begin..impact || audio.archiveAt <= impact ||
            audio.archiveAt - begin > 3_000_000_000L) return null
        return ReplayQualifiedFastMoveUse(attacker.speciesName, attacker.speciesId, recipient.speciesName, recipient.speciesId,
            move.moveName, move.moveDurationNanos, audio.onset, fire, contact, fade, clear, trail.visual.firstAtNanos,
            impact, trail.visual.receiptAtNanos, trail.settledAt, trail.followUpAt, trail.heldCharge?.announcementId,
            trail.heldCharge?.incomingAt, trail.heldCharge?.releaseAt, trail.heldCharge?.shieldChoiceAt, trail.heldCharge?.shieldChoiceCount,
            trail.heldCharge?.shieldSelectionAt, trail.heldCharge?.let { trail.visual.lastAtNanos }, trail.heldCharge?.concealedAt,
            trail.before, trail.after, trail.orange, trail.followUp,
            trail.visual, (listOf(moveRow.articleId, config.articleId, entry.articleId, entryBanner.articleId, entryCrop.articleId) +
                attacker.references + recipient.references + audio.references + trail.references).distinct(),
            setOf(audio.archiveAt, trail.visual.receiptAtNanos, trail.followUpAt), impactProfileArticleId)
    }

    private data class AudioProof(val onset: LongRange, val archiveAt: Long, val references: List<String>)

    private fun resolveAudio(proof: Source, move: String, visualTime: (Long) -> Long?): AudioProof? {
        val recorded = proof.row(audioArticleId) ?: return null
        val local = proof.retainedAudio(recorded) ?: return null
        val origin = requireNotNull(recorded.monotonicTimeNanos)
        val mappedOrigin = visualTime(audioOriginVideoNanos) ?: return null
        val expectedFragments = if (videoOnlyOnset == null) 3..5 else 2..4
        if (audioOriginCorrelation !in .92f..1f || abs(mappedOrigin - origin) > 100_000_000L ||
            audioFragments.size !in expectedFragments ||
            audioFragments.map { it.templateArticleId }.distinct().size != audioFragments.size) return null
        data class Checked(val at: Long, val offset: Long, val duration: Long, val hash: String, val accepted: Boolean,
                           val retained: Boolean, val references: List<String>)
        val matches = audioFragments.map { fragment ->
            val source = proof.row(fragment.templateArticleId) ?: return null
            val sound = source.payload as? ArchivedFastMoveSoundMeasured ?: return null
            val candidate = sound.referenceCandidates.firstOrNull()?.takeIf { it.moveName.equals(move, true) } ?: return null
            val reference = proof.linked(source).singleOrNull { proof.retainedAudio(it) != null } ?: return null
            val clip = proof.retainedAudio(reference) ?: return null
            if (source.sourceId != "FAST_MOVE_SOUND_WITNESS" || !sound.audible ||
                candidate.referenceSha256.matches(HASH).not() || candidate.similarity !in .90f..1f ||
                candidate.changingSimilarity !in .85f..1f || candidate.matchedDurationNanos !in 100_000_000L..1_000_000_000L ||
                candidate.matchingOffsetNanos !in 0..clip.durationNanos - candidate.matchedDurationNanos ||
                candidate.referenceOffsetNanos !in 0..2_000_000_000L ||
                fragment.videoCorrelation !in .23f..1f ||
                requireNotNull(reference.monotonicTimeNanos) >= origin || clip.sha256 == local.sha256) return null
            if (videoOnlyOnset == null && fragment.videoAtNanos <= audioOriginVideoNanos) return null
            if (videoOnlyOnset != null && (fragment.videoAtNanos >= audioOriginVideoNanos ||
                    fragment.retainedOffsetNanos != null || fragment.retainedCorrelation != null)) return null
            val retained = fragment.retainedOffsetNanos?.let { offset ->
                if (offset !in 0..local.durationNanos - candidate.matchedDurationNanos ||
                    fragment.retainedCorrelation?.let { it in .23f..1f } != true ||
                    abs(audioOriginVideoNanos + offset - fragment.videoAtNanos) > 5_000_000L) return null
                true
            } ?: false
            if (!retained && fragment.retainedCorrelation != null) return null
            val at = visualTime(fragment.videoAtNanos - candidate.referenceOffsetNanos) ?: return null
            Checked(at, candidate.referenceOffsetNanos, candidate.matchedDurationNanos, candidate.referenceSha256,
                sound.referenceMatchAccepted, retained,
                listOf(source.articleId, reference.articleId))
        }.sortedBy { it.offset }
        val earliest = matches.minOf { it.at }
        val latest = matches.maxOf { it.at }
        if (earliest !in proof.start until proof.end || latest - earliest > 5_000_000L ||
            matches.map { it.hash }.distinct().size != 1 || matches.flatMap { it.references }.distinct().size != matches.size * 2 ||
            matches.zipWithNext().any { (before, after) -> after.offset - before.offset < 160_000_000L }) return null
        if (videoOnlyOnset == null) {
            if (matches.count { it.accepted && it.retained } < 2 || audioFragments.count { it.videoCorrelation >= .35f } < 2) return null
        } else if (recorded.sourceId != "FAST_MOVE_STREAM_AUDIO_CAPTURE" ||
            audioFragments.none { it.videoCorrelation >= .90f } || audioFragments.any { it.videoCorrelation < .30f } ||
            matches.any { !it.accepted } ||
            matches.zipWithNext().any { (a, b) -> b.offset - a.offset > a.duration + 100_000_000L }) return null
        return AudioProof(earliest..latest, origin, listOf(recorded.articleId) + matches.flatMap { it.references })
    }

    private data class TrailProof(
        val before: Float, val after: Float, val orange: Float, val followUp: Float,
        val settledAt: Long?, val followUpAt: Long, val heldCharge: ChargeProof?,
        val visual: ReplayFastMoveHpVisual, val references: List<String>,
    )

    private fun resolveHp(proof: Source, recipient: String, visualTime: (Long) -> Long?): TrailProof? {
        val hold = heldTrail
        if (hpTrail.size !in 3..(if (hold == null) 30 else 100)) return null
        if (impactReadingArticleId == null && hold == null) return null
        val impact = proof.opponentBar(impactProfileArticleId, impactReadingArticleId) ?: return null
        val followUp = proof.opponentBar(settledProfileArticleId, settledReadingArticleId) ?: return null
        val followUpFraction = followUp.numeric?.filledFraction ?: return null
        val before = hpTrail.first()
        val after = hpTrail[1]
        val frames = hpTrail.map { sample ->
            val at = visualTime(sample.videoNanos)?.takeIf { it in proof.start until proof.end } ?: return null
            if (sample.interiorColumns !in 40..1000 || sample.liveColumns !in 1..sample.interiorColumns ||
                sample.orangeColumns !in 0..sample.interiorColumns - sample.liveColumns || !sample.placement.isComplete() ||
                sample.fillColor !in setOf("GREEN", "YELLOW", "RED")) return null
            ReplayFastMoveHpVisual.Frame(at, sample.state(), sample.placement)
        }
        if (after.orangeColumns <= 0 || before.orangeColumns != 0 ||
            before.liveFraction <= after.liveFraction || frames[1].at - frames.first().at !in 1..250_000_000L ||
            frames.zipWithNext().any { (a, b) -> b.at - a.at !in 1..250_000_000L } ||
            hpTrail.drop(1).any { abs(it.liveFraction - after.liveFraction) * it.interiorColumns > 2f } ||
            abs(before.liveFraction - (after.liveColumns + after.orangeColumns).toFloat() / after.interiorColumns) > .02f ||
            impact.at - frames[1].at !in 0..400_000_000L || impact.profile.damageColumns <= 0 ||
            abs(after.liveFraction - impact.liveFraction) > .02f ||
            abs(after.orangeColumns.toFloat() / after.interiorColumns - impact.orangeFraction) > .02f ||
            !impact.matchesGeometry(after.placement)) return null
        val dry = hpTrail.last()
        val charge = if (hold == null) {
            if (dry.orangeColumns != 0 || frames.last().at - frames[1].at !in 1..1_500_000_000L ||
                hpTrail.drop(1).zipWithNext().any { (a, b) ->
                    b.orangeColumns.toFloat() / b.interiorColumns > a.orangeColumns.toFloat() / a.interiorColumns + 1f / b.interiorColumns
                } || hpTrail.subList(1, hpTrail.lastIndex).any { it.orangeColumns == 0 } ||
                followUp.at - frames.last().at !in 0..900_000_000L || followUp.profile.damageColumns != 0 ||
                abs(dry.liveFraction - followUp.liveFraction) > .02f || abs(dry.liveFraction - followUpFraction) > .025f ||
                !followUp.matchesGeometry(dry.placement)) return null
            null
        } else {
            val baseline = proof.opponentBar(hold.baselineProfileArticleId, hold.baselineReadingArticleId) ?: return null
            if (baseline.at >= frames.first().at || frames.first().at - baseline.at > 1_250_000_000L ||
                baseline.profile.damageColumns != 0 || abs(before.liveFraction - baseline.liveFraction) > .02f ||
                !baseline.matchesGeometry(before.placement) || followUp.at <= impact.at || followUp.profile.damageColumns <= 0 ||
                abs(followUp.liveFraction - after.liveFraction) > .02f || abs(followUpFraction - after.liveFraction) > .025f ||
                abs(followUp.orangeFraction - impact.orangeFraction) > .025f ||
                frames.last().at - frames[1].at !in 1_500_000_000L..10_000_000_000L) return null
            val orangeFraction = after.orangeColumns.toFloat() / after.interiorColumns
            if (hpTrail.drop(1).any { sample -> sample.orangeColumns <= 0 ||
                    abs(sample.orangeColumns - orangeFraction * sample.interiorColumns) > 3.2f } ||
                frames.none { frame -> abs(frame.at - followUp.at) <= 350_000_000L &&
                    frame.placement?.let(followUp::matchesGeometry) == true }) return null
            proof.heldCharge(hold, recipient, frames[1].at, frames.last().at, visualTime)?.let {
                if (followUp.at <= it.incomingAt) return null
                it.copy(references = it.references + baseline.references)
            } ?: return null
        }
        return TrailProof(before.liveFraction, after.liveFraction, after.orangeColumns.toFloat() / after.interiorColumns,
            followUpFraction, followUp.at.takeIf { charge == null }, followUp.at, charge,
            ReplayFastMoveHpVisual("OPPONENT", impact.at, frames),
            impact.references + followUp.references + charge?.references.orEmpty())
    }

    private data class ChargeProof(
        val announcementId: String, val incomingAt: Long, val releaseAt: Long, val shieldChoiceAt: Long,
        val shieldChoiceCount: Int, val shieldSelectionAt: Long, val concealedAt: Long,
        val references: List<String>,
    )

    private class Source(archive: MatchArchive, val start: Long, val end: Long) {
        private val rows = archive.articles.filter { it.matchId == archive.matchId }.groupBy { it.articleId }
        fun row(id: String): ArchivedRealityArticle? = rows[id]?.singleOrNull()
        fun linked(source: ArchivedRealityArticle) = ReplayUncataloguedChargeBanner.linked(source).mapNotNull(::row)

        fun retainedAudio(row: ArchivedRealityArticle): ArchivedAudioCaptured? {
            val clip = row.payload as? ArchivedAudioCaptured ?: return null
            return clip.takeIf { row.monotonicTimeNanos in start until end && it.captureSource == "PLAYBACK_POKEMON_GO" &&
                it.sha256.matches(HASH) && it.artifactPath == "artifacts/audio/sha256/${it.sha256}.wav" &&
                it.mediaType == "audio/wav" && it.byteCount in 44..1_600_044 && it.durationNanos in 600_000_000L..16_000_000_000L }
        }

        fun nativeBadge(id: String, side: String): Badge? {
            val row = row(id) ?: return null
            val species = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
            val at = row.monotonicTimeNanos?.takeIf { it in start until end } ?: return null
            val speciesId = species.speciesId?.takeIf { it > 0 } ?: return null
            if (row.sourceId != "${side}_SPECIES_OVERLAY_PIPELINE" || species.side != side ||
                species.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") != true || !species.ocrText?.trim().equals(species.speciesName, true) ||
                row.confidence?.let { it in .8f..1f } != true) return null
            val expectedCrop = if (side == "PLAYER") "PlayerActiveSpeciesTextCrop" else "OpponentActiveSpeciesTextCrop"
            val image = linked(row).singleOrNull {
                val crop = it.payload as? ArchivedCropCaptured ?: return@singleOrNull false
                it.sourceId == "${side}_ACTIVE_SPECIES_TEXT_CAPTURE" && it.monotonicTimeNanos == at &&
                    crop.cropName == expectedCrop && crop.nativeTeamBadgePresent == true && crop.overlayBounds == null &&
                    ReplayUncataloguedChargeBanner.validNativeCrop(crop)
            } ?: return null
            return Badge(species.speciesName, speciesId, at, listOf(id, image.articleId))
        }

        fun opponentBar(profileId: String, readingId: String?): Bar? {
            val profileRow = row(profileId) ?: return null
            val at = profileRow.monotonicTimeNanos?.takeIf { it in start until end } ?: return null
            val profile = profileRow.payload as? ArchivedCompleteHpBarObserved ?: return null
            if (profileRow.sourceId != "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS" || profile.side != "OPPONENT" ||
                profileRow.confidence?.let { it in .8f..1f } != true || profile.status != "LIVE_COLOR" || profile.liveColumns <= 0 ||
                !ReplaySliverExchange.whole(profile, "OPPONENT") || profile.backgroundMaskedColumns != 0 ||
                profile.unmaskedUncertainColumns?.let { it in 0..profile.interiorColumns / 10 } != true) return null
            val numeric = readingId?.let {
                val readingRow = row(it) ?: return null
                val bar = readingRow.payload as? ArchivedActiveHpBarMeasured ?: return null
                if (readingRow.sourceId != "OPPONENT_ACTIVE_HP_BAR_WITNESS" || bar.side != "OPPONENT" ||
                    readingRow.confidence?.let { it in .8f..1f } != true || at != readingRow.monotonicTimeNanos ||
                    bar.sourceWidth != profile.sourceWidth || bar.sourceHeight != profile.sourceHeight ||
                    bar.barLeft != profile.barLeft || bar.barRight != profile.barRight || bar.barTop != profile.barTop ||
                    bar.barBottom != profile.barBottom || bar.filledFraction !in .001f..1f ||
                    abs(bar.filledFraction * profile.interiorColumns - profile.liveColumns) > 4f) return null
                bar
            }
            return Bar(at, profile, numeric, listOfNotNull(profileId, readingId))
        }

        private fun nativeAnnouncement(row: ArchivedRealityArticle, sourceAt: Long): ArchivedRealityArticle? = linked(row).singleOrNull {
            val crop = it.payload as? ArchivedCropCaptured ?: return@singleOrNull false
            it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" && it.monotonicTimeNanos == sourceAt &&
                crop.cropName == "AnnouncementCrop" && crop.overlayBounds == null && ReplayUncataloguedChargeBanner.validNativeCrop(crop)
        }

        fun heldCharge(hold: HeldTrail, recipient: String, impact: Long, lastVisible: Long,
                       visualTime: (Long) -> Long?): ChargeProof? {
            val incoming = row(hold.incomingArticleId) ?: return null
            val incomingAt = incoming.monotonicTimeNanos ?: return null
            val anchor = visualTime(hold.incomingMatchedVideoNanos) ?: return null
            val visualIncoming = visualTime(hold.incomingVideoNanos) ?: return null
            val choice = visualTime(hold.shieldChoiceVideoNanos) ?: return null
            val selection = visualTime(hold.shieldSelectionVideoNanos) ?: return null
            val visualRelease = visualTime(hold.releaseVideoNanos) ?: return null
            val concealed = visualTime(hold.firstConcealedVideoNanos) ?: return null
            if (incoming.sourceId != "ATTACK_INCOMING_WITNESS" || incoming.payload != ArchivedAttackIncoming ||
                visualIncoming - impact !in 1..2_000_000_000L || lastVisible <= visualIncoming ||
                anchor - visualIncoming !in 0..900_000_000L || abs(anchor - incomingAt) > 300_000_000L ||
                choice - visualIncoming !in 1..5_000_000_000L || hold.shieldChoiceCount !in 1..2 ||
                selection - choice !in 1..5_000_000_000L || visualRelease <= selection || visualRelease >= lastVisible ||
                concealed - lastVisible !in 1..250_000_000L) return null
            val warning = linked(incoming).singleOrNull {
                it.sourceId == "ANNOUNCEMENT_WITNESS" && it.monotonicTimeNanos == incomingAt &&
                    (it.payload as? ArchivedRawText)?.value?.trim().equals("Attack incoming!", true)
            } ?: return null
            val warningCrop = nativeAnnouncement(warning, incomingAt) ?: return null
            val release = row(hold.releaseArticleId) ?: return null
            val releaseAt = release.monotonicTimeNanos?.takeIf { it in start until end } ?: return null
            if (release.sourceId != "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS" || release.payload != ArchivedChargeMoveUsedAnnounced ||
                releaseAt - incomingAt !in 1..12_000_000_000L || releaseAt - visualRelease !in 0..3_000_000_000L) return null
            val announcement = linked(release).singleOrNull {
                it.sourceId == "ANNOUNCEMENT_WITNESS" && it.monotonicTimeNanos == releaseAt && it.payload is ArchivedRawText
            } ?: return null
            val releaseCrop = nativeAnnouncement(announcement, releaseAt) ?: return null
            val energy = rows.values.mapNotNull { it.singleOrNull() }.singleOrNull { row ->
                val p = row.payload as? ArchivedChargedMoveEnergySpent ?: return@singleOrNull false
                row.sourceId == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" && row.monotonicTimeNanos == releaseAt &&
                    p.side == "OPPONENT" && speciesKey(p.speciesName) == speciesKey(recipient) && p.moveName.isNotBlank() &&
                    (announcement.payload as ArchivedRawText).value.trim().equals("${p.speciesName} used ${p.moveName}!", true) &&
                    announcement in linked(row)
            } ?: return null
            return ChargeProof(announcement.articleId, visualIncoming, visualRelease, choice, hold.shieldChoiceCount, selection,
                concealed, listOf(incoming.articleId, warning.articleId, warningCrop.articleId, release.articleId,
                    announcement.articleId, releaseCrop.articleId, energy.articleId))
        }
    }

    private data class Badge(val speciesName: String, val speciesId: Int, val atNanos: Long, val references: List<String>)

    private data class Bar(val at: Long, val profile: ArchivedCompleteHpBarObserved, val numeric: ArchivedActiveHpBarMeasured?,
                           val references: List<String>) {
        val liveFraction get() = profile.liveColumns.toFloat() / profile.interiorColumns
        val orangeFraction get() = profile.damageColumns.toFloat() / profile.interiorColumns
        fun matchesGeometry(placement: ReplayReviewedHpPlacement): Boolean {
            val width = (profile.barRight - profile.barLeft).toFloat() / profile.sourceWidth
            val x = (profile.barLeft + profile.barRight) / (2f * profile.sourceWidth)
            val y = (profile.barTop + profile.barBottom) / (2f * profile.sourceHeight)
            return abs(placement.centerX - x) <= .05f && abs(placement.centerY - y) <= .04f &&
                abs(placement.width - width) <= width * .12f
        }
    }

    companion object {
        private val HASH = Regex("[a-f0-9]{64}")
        private fun speciesKey(value: String) = TeamRosterSpeciesAttributor.speciesKey(value)
    }
}

internal data class ReplayQualifiedFastMoveUse(
    val attacker: String, val attackerSpeciesId: Int, val recipient: String, val recipientSpeciesId: Int,
    val move: String, val durationNanos: Long, val onsetRangeNanos: LongRange,
    val firstFireAtNanos: Long, val fireContactAtNanos: Long, val fireFadeAtNanos: Long, val fireClearAtNanos: Long,
    val lastBeforeLossAtNanos: Long, val impactAtNanos: Long, val archiveHpAtNanos: Long, val archiveSettledHpAtNanos: Long?,
    val archiveFollowUpHpAtNanos: Long, val heldChargeAnnouncementArticleId: String?, val heldIncomingCueAtNanos: Long?,
    val heldChargeReleaseAtNanos: Long?,
    val heldShieldChoiceAtNanos: Long?, val heldShieldChoiceCount: Int?, val heldShieldSelectionAtNanos: Long?,
    val heldOrangeThroughAtNanos: Long?, val heldFirstConcealedAtNanos: Long?,
    val beforeFraction: Float, val afterFraction: Float, val orangeFraction: Float, val followUpFraction: Float,
    val hp: ReplayFastMoveHpVisual, val sourceArticleIds: List<String>, val sourceTimesNanos: Set<Long>,
    val impactProfileArticleId: String,
) {
    val side get() = "PLAYER"
    val onsetAtNanos get() = onsetRangeNanos.first
    val impactRangeNanos get() = (lastBeforeLossAtNanos + 1)..impactAtNanos
    val settledFraction get() = followUpFraction.takeIf { archiveSettledHpAtNanos != null }
}
