package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.ArchivedTestimonyPayload
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedOpponentSwitchReviewTest {
    private val review = requireNotNull(javaClass.getResourceAsStream("/replay/dec05-opponent-switch-review.json"))
        .bufferedReader().use { Json.decodeFromString<ReplayVideoReview>(it.readText()) }

    @Test fun reviewedOpponentAppearanceFollowsNativePhasesWithoutChangingCombatEvidence() {
        val archive = sourceArchive()
        val serialized = MatchArchiveSerializer.serialize(archive)
        val normal = MatchReplayModel(archive)
        val reviewed = MatchReplayModel(archive, videoReview = review)
        val start = requireNotNull(normal.matchStartNanos)
        val spriteAt = start + 8_084_110_555L
        val badgeAt = start + 16_744_717_231L
        fun scene(at: Long) = reviewed.sceneAt(at)
        assertEquals("Jumpluff", scene(start + 6_600_000_000L).opponentArtworkCombatant?.speciesName)
        assertNull(scene(start + 6_610_000_000L).opponentArtworkCombatant)
        assertNotNull(scene(start + 7_100_000_000L).opponentSwitchArtwork?.pose?.ballProgress)
        assertNull(scene(start + 7_600_000_000L).opponentSwitchArtwork?.pose?.ballProgress)
        assertNull(scene(spriteAt - 1).opponentArtworkCombatant)
        val arriving = scene(spriteAt)
        assertEquals("Cramorant", arriving.opponentArtworkCombatant?.speciesName)
        assertEquals(.12f, requireNotNull(arriving.opponentSwitchArtwork?.pose).spriteScale, 0f)
        assertEquals("Jumpluff", arriving.opponent?.speciesName)
        assertFalse(arriving.opponentArtworkMatchesState)
        assertNull(normal.sceneAt(spriteAt).opponentSwitchArtwork)
        assertEquals("Jumpluff", normal.sceneAt(spriteAt).opponentArtworkCombatant?.speciesName)
        assertEquals(arriving.opponentSwitchArtwork, scene(spriteAt).opponentSwitchArtwork)
        assertEquals("Cramorant", scene(badgeAt - 1).opponentArtworkCombatant?.speciesName)
        assertNull(scene(badgeAt).opponentSwitchArtwork)
        assertEquals("Cramorant", scene(badgeAt).opponent?.speciesName)
        assertTrue(scene(badgeAt).opponentArtworkMatchesState)
        assertTrue(reviewed.combatantAppearancesForSprites().second.any { it.speciesId == 845 })

        for (at in listOf(start + 7_100_000_000L, spriteAt, start + 8_731_576_000L,
                start + 9_452_941_000L, badgeAt)) {
            val baseline = normal.sceneAt(at)
            val rendered = scene(at)
            assertEquals(baseline, rendered.copy(opponentSwitchArtwork = null))
        }
        assertEquals(normal.eventMarkers, reviewed.eventMarkers)
        assertEquals(normal.finishingAttributions, reviewed.finishingAttributions)
        assertEquals(serialized, MatchArchiveSerializer.serialize(archive))
    }

    @Test fun reviewRejectsMismatchedArchivesAndContradictionsThroughoutTheBridge() {
        val archive = sourceArchive()
        val switch = review.opponentSwitches.single()
        val start = archive.articles.single { it.articleId == review.startArticleId }.monotonicTimeNanos!!
        val primary = archive.articles.single { it.articleId == switch.outgoingBadgeArticleId }
        fun rejects(candidate: ReplayVideoReview = review, evidence: MatchArchive = archive) {
            assertTrue(candidate.checked(evidence)?.opponentSwitches.orEmpty().isEmpty())
        }
        fun rejectsContradiction(payload: ArchivedTestimonyPayload) {
            rejects(evidence = archive.copy(articles = archive.articles + primary.copy(
                articleId = "synthetic-conflict", monotonicTimeNanos = start + 10_000_000_000L, payload = payload,
            )))
        }
        rejects(review.copy(matchId = "unrelated-match"))
        rejects(review.copy(startArticleId = "unknown-start"))
        rejects(review.copy(opponentSwitches = listOf(switch.copy(ballClearVideoNanos = switch.spriteVideoNanos + 1))))
        rejects(review.copy(opponentSwitches = listOf(switch, switch.copy(spriteVideoNanos = switch.spriteVideoNanos + 1))))
        rejects(evidence = archive.copy(articles = archive.articles.map { row ->
            if (row.articleId == switch.incomingBadgeCropArticleId) row.copy(
                payload = (row.payload as ArchivedCropCaptured).copy(nativeTeamBadgePresent = false),
            ) else row
        }))
        rejectsContradiction(ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Altaria", 334))
        rejectsContradiction(ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Jumpluff", 189))
        rejectsContradiction(ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Cramorant", 845))
        rejectsContradiction(ArchivedObservationRestartedByUser)
        rejectsContradiction(ArchivedActivePokemonFaintedWitnessed("OPPONENT", "Jumpluff", 189, "CONTROL"))
        rejectsContradiction(ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 2, 3))

        val withdrawal = switch.copy(withdrawalVideoNanos = switch.entryVideoNanos - 100_000_000L)
        val optionalAnimation = review.copy(opponentSwitches = listOf(withdrawal))
        val model = MatchReplayModel(archive, videoReview = optionalAnimation)
        val pose = requireNotNull(model.sceneAt(optionalAnimation.at(requireNotNull(withdrawal.withdrawalVideoNanos), start)).opponentSwitchArtwork)
        assertEquals("Jumpluff", pose.combatant?.speciesName)
        assertEquals(0f, requireNotNull(pose.pose?.departureProgress), 0f)
    }

    @Test fun materializationUsesTheIndependentRecordedClockThroughTheSettledSprite() {
        val archive = sourceArchive()
        val original = MatchArchiveSerializer.serialize(archive)
        val handoff = review.opponentSwitches.single()
        val cue = materialization(handoff)
        val checked = review.copy(opponentSwitches = listOf(handoff.copy(materialization = cue)))
        val replay = MatchReplayModel(archive, videoReview = checked)
        val originalPose = MatchReplayModel(archive, videoReview = review)
        val start = requireNotNull(replay.matchStartNanos)
        val orb = requireNotNull(cue.orb)
        val halo = requireNotNull(cue.halo)
        val bloom = requireNotNull(cue.bloom)
        fun scene(pts: Long) = replay.sceneAt(checked.at(pts, start))
        fun assertPhase(pts: Long, expected: ReplaySendInMaterializationPhase): ReplaySendInMaterializationFrame {
            val frame = requireNotNull(scene(pts).opponentSendInMaterialization)
            assertEquals(expected, frame.phase)
            assertTrue(frame.progress in 0f..1f)
            return frame
        }

        assertNull(scene(orb.startVideoNanos - 1).opponentSendInMaterialization)
        val early = assertPhase(orb.startVideoNanos, ReplaySendInMaterializationPhase.UPPER_ORB)
        val bright = assertPhase(orb.solidVideoNanos, ReplaySendInMaterializationPhase.UPPER_ORB)
        assertTrue(bright.progress > early.progress)
        assertNull(scene(orb.solidVideoNanos).opponentArtworkCombatant)
        assertPhase(halo.startVideoNanos, ReplaySendInMaterializationPhase.BODY_HALO)
        assertEquals("Cramorant", scene(halo.startVideoNanos).opponentArtworkCombatant?.speciesName)
        assertPhase(bloom.startVideoNanos, ReplaySendInMaterializationPhase.FEET_BLOOM)
        assertPhase(bloom.smallVideoNanos, ReplaySendInMaterializationPhase.FEET_BLOOM)
        assertNull(scene(bloom.smallVideoNanos).opponentSwitchArtwork?.pose)
        assertNull(scene(bloom.clearVideoNanos).opponentSendInMaterialization)
        assertEquals(early, assertPhase(orb.startVideoNanos, ReplaySendInMaterializationPhase.UPPER_ORB))
        assertNull(originalPose.sceneAt(checked.at(orb.solidVideoNanos, start)).opponentSendInMaterialization)
        assertNull(scene(halo.startVideoNanos).playerSendInMaterialization)
        assertEquals(originalPose.eventMarkers, replay.eventMarkers)
        assertEquals(originalPose.finishingAttributions, replay.finishingAttributions)
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
    }

    @Test fun invalidLightIntervalsOrHandoffCannotCreateMaterialization() {
        val archive = sourceArchive()
        val handoff = review.opponentSwitches.single()
        val cue = materialization(handoff)
        val originalPose = MatchReplayModel(archive, videoReview = review)
        val start = requireNotNull(originalPose.matchStartNanos)
        val orb = requireNotNull(cue.orb)
        val halo = requireNotNull(cue.halo)
        val bloom = requireNotNull(cue.bloom)
        val invalidCues = listOf(
            cue.copy(orb = orb.copy(startVideoNanos = handoff.ballClearVideoNanos - 1)) to orb.solidVideoNanos,
            cue.copy(halo = halo.copy(startVideoNanos = halo.clearVideoNanos + 1)) to halo.startVideoNanos,
            cue.copy(bloom = bloom.copy(clearVideoNanos = bloom.smallVideoNanos - 1)) to bloom.smallVideoNanos,
        )
        for ((invalid, pts) in invalidCues) {
            val reviewed = MatchReplayModel(archive, videoReview =
                review.copy(opponentSwitches = listOf(handoff.copy(materialization = invalid))))
            val at = review.at(pts, start)
            assertNull(reviewed.sceneAt(at).opponentSendInMaterialization)
            assertEquals(originalPose.sceneAt(at).opponentSwitchArtwork, reviewed.sceneAt(at).opponentSwitchArtwork)
        }

        val unverified = MatchReplayModel(archive, videoReview = review.copy(opponentSwitches = listOf(
            handoff.copy(incomingBadgeCropArticleId = "missing-crop", materialization = cue),
        )))
        val at = review.at(orb.solidVideoNanos, start)
        assertNull(unverified.sceneAt(at).opponentSwitchArtwork)
        assertNull(unverified.sceneAt(at).opponentSendInMaterialization)
    }

    @Test fun reviewedFireReachesCramorantDuringTheBloomAndClearsBeforeTheSavedDamageTick() {
        val archive = sourceArchive()
        val original = MatchArchiveSerializer.serialize(archive)
        val handoff = review.opponentSwitches.single()
        val baselineReview = review.copy(opponentSwitches = listOf(handoff.copy(materialization = materialization(handoff))))
        val baseline = MatchReplayModel(archive, videoReview = baselineReview)
        val recorded = baselineReview.copy(fastMoveEffects = listOf(openingFire))
        val model = MatchReplayModel(archive, videoReview = recorded)
        val start = requireNotNull(model.matchStartNanos)
        fun at(pts: Long) = recorded.at(pts, start)
        fun fire(time: Long) = model.sceneAt(time).fastMoveArtworkActions.singleOrNull { it.side == "PLAYER" }
        val launch = at(openingFire.firstFireVideoNanos)
        val arrival = at(openingFire.reachesRecipientVideoNanos)
        val bloomClears = at(63_860_655_556L)
        val fireClears = at(openingFire.firstClearVideoNanos)
        val receipt = start + 10_589_195_077L
        assertNull(fire(launch - 1))
        assertEquals(0f, requireNotNull(fire(launch)).progress, 0f)
        assertEquals(1f, requireNotNull(fire(arrival)).progress, 0f)
        assertEquals(0f, requireNotNull(fire(arrival)?.effectFade), 0f)
        assertNotNull(model.sceneAt(arrival).opponentSendInMaterialization)
        assertNull(model.sceneAt(bloomClears).opponentSendInMaterialization)
        val afterBloom = requireNotNull(fire(bloomClears))
        assertEquals(1f, afterBloom.progress, 0f)
        assertTrue(requireNotNull(afterBloom.effectFade) in 0f..1f)
        assertEquals("Cramorant", model.sceneAt(bloomClears).opponentArtworkCombatant?.speciesName)
        assertNull(fire(fireClears))
        assertNull(fire(receipt))
        assertEquals(receipt, model.sceneAt(receipt).fastMoveActions.single { it.side == "PLAYER" }.impactAtNanos)
        assertEquals(receipt, afterBloom.impactAtNanos)
        assertEquals(setOf(receipt), afterBloom.damageObservationTimesNanos)
        assertTrue(openingFire.useArticleId in afterBloom.sourceArticleIds)
        assertNull(afterBloom.finishingAssociation)
        val times = listOf(launch - 1, launch, arrival, bloomClears, fireClears, receipt)
        val forward = times.map(model::sceneAt)
        times.zip(forward).asReversed().forEach { (time, first) ->
            val source = baseline.sceneAt(time)
            assertEquals(first, model.sceneAt(time))
            assertEquals(source, first.copy(reviewedFastMoveArtwork = emptyList()))
        }
        assertEquals(baseline.eventMarkers, model.eventMarkers)
        assertEquals(baseline.attackSoundEvents, model.attackSoundEvents)
        assertEquals(baseline.finishingAttributions, model.finishingAttributions)
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
    }

    @Test fun fireReviewRequiresAValidUseAndTheReviewedRecipient() {
        val archive = sourceArchive()
        val start = archive.articles.single { it.articleId == review.startArticleId }.monotonicTimeNanos!!
        val at = review.at(openingFire.reachesRecipientVideoNanos, start)
        val handoff = review.opponentSwitches.single()
        val candidates = listOf(
            review.copy(fastMoveEffects = listOf(openingFire.copy(recipient = "Jumpluff"))),
            review.copy(fastMoveEffects = listOf(openingFire.copy(useArticleId = "ca5eed42-d318-4fa5-8628-942cb03d275b"))),
            review.copy(fastMoveEffects = listOf(openingFire.copy(firstFireVideoNanos = handoff.ballVideoNanos))),
            review.copy(fastMoveEffects = listOf(openingFire.copy(firstClearVideoNanos = openingFire.reachesRecipientVideoNanos))),
            review.copy(fastMoveEffects = listOf(openingFire), opponentSwitches = emptyList()),
        )
        for (candidate in candidates) {
            val scene = MatchReplayModel(archive, videoReview = candidate).sceneAt(at)
            assertTrue(scene.fastMoveArtworkActions.any { it.side == "PLAYER" })
            assertTrue(scene.fastMoveArtworkActions.none { it.effectFade != null })
        }
    }

    private val openingFire = ReplayFastMoveEffectReview("PLAYER", "Turtonator", "Cramorant",
        "afa4bf5c-d476-45ce-9714-1c3536998a81", 63_472_422_222L, 63_592_222_222L, 64_919_255_556L)

    private fun materialization(handoff: ReplayOpponentSwitchVideoReview) = ReplaySendInMaterializationReview(
        orb = ReplaySendInMaterializationReview.Orb(62_771_255_556L, 62_938_711_111L, handoff.spriteVideoNanos),
        halo = ReplaySendInMaterializationReview.Halo(handoff.spriteVideoNanos, handoff.settledVideoNanos),
        bloom = ReplaySendInMaterializationReview.Bloom(handoff.settledVideoNanos, 63_818_222_222L, 63_860_655_556L),
    )

    private fun sourceArchive(): MatchArchive {
        val directory = File(System.getenv("OVERDEX_DEC05_CONTROL")
            ?: "/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs/final-copy")
        val file = directory.listFiles().orEmpty().singleOrNull { review.matchId in it.name && it.name.endsWith(".odxmatch.zip") }
        assumeTrue("The original December 5 match archive is required", file != null)
        return requireNotNull(file).inputStream().buffered().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
    }
}
