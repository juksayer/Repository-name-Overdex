package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedAttackIncoming
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedTerminalParticleObservations
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedCramorantDiveArchiveTest {
    @Test fun `old Gourgeist profile cannot reopen Camerupt's independently witnessed appearance`() {
        val archive = recordedArchive()
        val original = archive.articles.toList()
        val trigger = archive.articles.single { it.articleId == STALE_PLAYER_HP }
        val due = requireNotNull(trigger.monotonicTimeNanos)
        val captureTimes = listOf(9460149109871L, due, 9471278306102L, 9472808898795L, 9473375972948L)
        val recording = project(archive)
        val forward = captureTimes.map(recording::sceneAt)
        assertTrue(forward.all { scene -> scene.player?.let { it.speciesName == "Camerupt" && !it.isFainted } == true })
        assertEquals(forward, captureTimes.asReversed().map(recording::sceneAt).asReversed())
        assertTrue(recording.timedArticles.any { it == trigger })
        assertEquals(original, archive.articles)

        val sameAppearance = archive.copy(articles = archive.articles.map {
            if (it != trigger) it else it.copy(payload = (it.payload as ArchivedCompleteHpBarObserved)
                .copy(appearanceStartedAtNanos = captureTimes.first()))
        })
        assertNull("A check with a current appearance stamp still opens a gap", project(sameAppearance).sceneAt(due).player)
    }

    @Test fun `two saved Dive crops restore a single sided release at the original cue`() {
        val archive = recordedArchive()
        val originalArticles = archive.articles.toList()
        val release = archive.articles.single { it.articleId == RELEASE_ID }.monotonicTimeNanos!!
        val recording = project(archive)
        val marker = dives(recording).single()
        assertEquals("OPPONENT", marker.side)
        assertEquals(release, marker.sourceAtNanos)
        assertEquals(release, marker.atNanos)
        assertTrue(marker.sourceArticleIds.containsAll(listOf(RELEASE_ID, FIRST_BANNER_ID, FIRST_OCR_ID, FIRST_CROP_ID,
            SECOND_BANNER_ID, SECOND_OCR_ID, SECOND_CROP_ID, BADGE_ID, BADGE_CROP_ID)))
        assertNull(marker.finishingAttribution)

        val scene = recording.sceneAt(release)
        val dive = scene.chargedMoveActions.single { it.moveName == "Dive" }
        assertEquals("Cramorant", scene.opponent?.speciesName)
        assertEquals("Turtonator", scene.player?.speciesName)
        assertEquals("OPPONENT", dive.side)
        assertEquals(ReplayChargePhase.STRIKING, dive.phase)
        assertEquals(release, dive.announcementAtNanos)
        assertNull(dive.type)
        assertFalse(dive.hitsProtectShield)
        assertNull(dive.finishingAssociation)
        assertTrue(ReplayUncataloguedChargeBanner.BASIS in dive.evidenceKinds)

        val noProof = project(archive.copy(articles = archive.articles.filterNot { it.articleId == SECOND_OCR_ID }))
        assertEquals(noProof.sceneAt(release).opponentSpentEnergy, scene.opponentSpentEnergy)
        assertEquals(noProof.sceneAt(release).playerSpentEnergy, scene.playerSpentEnergy)
        assertEquals(noProof.sceneAt(release).playerHp, scene.playerHp)
        assertEquals(noProof.sceneAt(release).playerResources, scene.playerResources)
        val forward = listOf(release - 50_000_000L, release, release + 150_000_000L)
        assertEquals(forward.map(recording::sceneAt), forward.asReversed().map(recording::sceneAt).asReversed())
        assertEquals(originalArticles, archive.articles)
    }

    @Test fun `a single crop duplicate pixels an intervening charge or a circular badge leave Dive unnamed`() {
        val archive = recordedArchive()
        val release = archive.articles.single { it.articleId == RELEASE_ID }
        val firstImage = archive.articles.single { it.articleId == FIRST_CROP_ID }.payload as ArchivedCropCaptured
        val duplicate = archive.articles.map {
            if (it.articleId == SECOND_CROP_ID) it.copy(payload = firstImage) else it
        }
        val unverifiedOcr = archive.articles.map {
            if (it.articleId == SECOND_OCR_ID) it.copy(payload = (it.payload as ArchivedRawText).copy(ocr = null)) else it
        }
        val gap = release.copy(articleId = "unknown-dive-intervening-charge",
            sourceId = "ATTACK_INCOMING_WITNESS", payload = ArchivedAttackIncoming,
            evidenceReferences = emptyList(), monotonicTimeNanos = release.monotonicTimeNanos!! + 200_000_000L)
        val controls = listOf(
            "only one banner" to archive.articles.filterNot { it.articleId == SECOND_BANNER_ID },
            "duplicate image" to duplicate,
            "only one verified OCR treatment" to unverifiedOcr,
            "missing release cue" to archive.articles.filterNot { it.articleId == RELEASE_ID },
            "fresh charge" to (archive.articles + gap),
            "announcement alone supplies identity" to archive.articles.filterNot { it.articleId == BADGE_CROP_ID },
        )
        for ((reason, rows) in controls) {
            assertTrue(reason, dives(project(archive.copy(articles = rows))).isEmpty())
        }
    }

    @Test fun `the exact legal reference keeps priority when present`() {
        val archive = recordedArchive()
        val release = archive.articles.single { it.articleId == RELEASE_ID }.monotonicTimeNanos!!
        val recording = project(archive, listOf(Move("Dive", PokemonType.WATER, 0, 0, false, null)))
        assertEquals(release, dives(recording).single { it.sourceAtNanos == release }.atNanos)
        val action = recording.sceneAt(release).chargedMoveActions.single { it.moveName == "Dive" }
        assertEquals(PokemonType.WATER, action.type)
        assertFalse(ReplayUncataloguedChargeBanner.BASIS in action.evidenceKinds)
    }

    @Test fun `third Dive seeks to the verified earlier shield with or without a legal reference`() {
        val archive = recordedArchive()
        val original = archive.articles.toList()
        val proof = ReplayEarlyShieldedCharge(THIRD_RELEASE_ID, THIRD_PANEL_ID)
        val verified = ReplayEarlyShieldedChargeReader.validate(archive, listOf(proof)).getValue(THIRD_RELEASE_ID)
        assertEquals(THIRD_RELEASE_NANOS, verified.release.monotonicTimeNanos)
        assertEquals(THIRD_PANEL_NANOS, verified.shieldCrop.monotonicTimeNanos)

        for (moves in listOf(emptyList(), listOf(DIVE_REFERENCE))) {
            val baseline = project(archive, moves)
            val recording = project(archive, moves, earlyShields = listOf(proof))
            val charge = dives(recording).single { it.sourceAtNanos == THIRD_RELEASE_NANOS }
            assertEquals(THIRD_PANEL_NANOS, charge.atNanos)
            assertTrue(charge.sourceArticleIds.containsAll(listOf(THIRD_RELEASE_ID, THIRD_PANEL_ID, verified.exact.articleId)))
            assertEquals("OPPONENT", charge.side)
            assertNull(charge.finishingAttribution)

            val panel = recording.sceneAt(charge.atNanos)
            val attack = panel.chargedMoveActions.single { it.moveName == "Dive" }
            assertEquals(THIRD_PANEL_NANOS, attack.announcementAtNanos)
            assertEquals(moves.singleOrNull()?.type, attack.type)
            assertEquals("Cramorant used Dive!", panel.announcement)
            assertEquals("PLAYER", panel.protectShield?.defendingSide)
            assertTrue(attack.hitsProtectShield)
            assertFalse(attack.projectileInFrame)
            assertNull(attack.finishingAssociation)
            assertNull(recording.sceneAt(THIRD_PANEL_NANOS - 1).protectShield)
            assertEquals(baseline.sceneAt(THIRD_RELEASE_NANOS).playerResources, recording.sceneAt(THIRD_RELEASE_NANOS).playerResources)
            assertEquals(baseline.sceneAt(THIRD_RELEASE_NANOS).opponentSpentEnergy, recording.sceneAt(THIRD_RELEASE_NANOS).opponentSpentEnergy)
            assertEquals(baseline.sceneAt(THIRD_RELEASE_NANOS).playerHp, recording.sceneAt(THIRD_RELEASE_NANOS).playerHp)
            assertEquals(panel, recording.sceneAt(THIRD_PANEL_NANOS))
        }
        assertEquals(original, archive.articles)
    }

    @Test fun `earlier shield requires its own pixels and one linked charge occurrence`() {
        val archive = recordedArchive()
        val release = archive.articles.single { it.articleId == THIRD_RELEASE_ID }
        val verified = ReplayEarlyShieldedChargeReader.validate(archive,
            listOf(ReplayEarlyShieldedCharge(THIRD_RELEASE_ID, THIRD_PANEL_ID))).getValue(THIRD_RELEASE_ID)
        val proof = ReplayEarlyShieldedCharge(THIRD_RELEASE_ID, THIRD_PANEL_ID)
        val spend = release.copy(articleId = "third-dive-cited-named-spend",
            sourceId = "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER",
            payload = ArchivedChargedMoveEnergySpent("OPPONENT", "Cramorant", "Dive", 45, "ARCHIVED_EXACT_ANNOUNCEMENT"),
            predecessorIds = listOf(verified.exact.articleId), evidenceReferences = null)
        val named = project(archive.copy(articles = archive.articles + spend), earlyShields = listOf(proof))
        assertEquals(THIRD_PANEL_NANOS, dives(named).single { it.sourceAtNanos == THIRD_RELEASE_NANOS }.atNanos)
        assertEquals("PLAYER", named.sceneAt(THIRD_PANEL_NANOS).protectShield?.defendingSide)
        assertEquals(45, named.sceneAt(THIRD_RELEASE_NANOS).opponentSpentEnergy)

        val interrupted = release.copy(articleId = "third-dive-competing-phase", sourceId = "ATTACK_INCOMING_WITNESS",
            monotonicTimeNanos = THIRD_PANEL_NANOS + 1, payload = ArchivedAttackIncoming, evidenceReferences = emptyList())
        val controls = listOf(
            project(archive, listOf(DIVE_REFERENCE)),
            project(archive, listOf(DIVE_REFERENCE), earlyShields = listOf(proof.copy(shieldCropArticleId = verified.exact.cropId))),
            project(archive.copy(articles = archive.articles.filterNot { it.articleId == THIRD_PANEL_ID }),
                listOf(DIVE_REFERENCE), earlyShields = listOf(proof)),
            project(archive.copy(articles = archive.articles + interrupted), listOf(DIVE_REFERENCE), earlyShields = listOf(proof)),
            project(archive.copy(articles = archive.articles + spend.copy(predecessorIds = emptyList())), earlyShields = listOf(proof)),
        )
        for (control in controls) {
            assertEquals(THIRD_RELEASE_NANOS, dives(control).single { it.sourceAtNanos == THIRD_RELEASE_NANOS }.atNanos)
            assertNull(control.sceneAt(THIRD_PANEL_NANOS).protectShield)
            assertNull(control.sceneAt(THIRD_RELEASE_NANOS).protectShield)
        }
    }

    @Test fun `second Dive credits the independent Turtonator faint only with the recaptured name and linked depletion`() {
        val archive = recordedArchive()
        val candidate = ReplayRecoveredChargeBannerReader.candidates(archive).single {
            it.release.articleId.startsWith("b66d745d")
        }
        val release = requireNotNull(candidate.release.monotonicTimeNanos)
        val reread = ReplayRecoveredChargeBanner(candidate.release.articleId, candidate.clipped.cropId,
            "Cramorant used Dive!", ReplayRecoveredChargeBannerMethod.GLYPH_AGREEMENT)
        val shield = ReplayShieldCountReview.candidates(archive).single {
            it.review.rejectedArticleId.startsWith("5bc58188")
        }.review
        val originalRead = archive.articles.single { it.articleId == candidate.clipped.articleId }
        val originalShield = archive.articles.single { it.articleId == shield.rejectedArticleId }
        fun finish(model: MatchReplayModel) = model.finishingChargeAssociations.filter {
            it.recipientSpeciesName == "Turtonator"
        }
        assertTrue(finish(project(archive)).isEmpty())
        assertTrue(finish(project(archive, rereads = listOf(reread))).isEmpty())
        assertTrue(finish(project(archive, shieldReviews = listOf(shield))).isEmpty())

        val model = project(archive, rereads = listOf(reread), shieldReviews = listOf(shield))
        val dive = dives(model).single { it.sourceAtNanos == release }
        assertEquals("OPPONENT", dive.side)
        val link = finish(model).single()
        assertEquals("Cramorant", link.attackerSpeciesName)
        assertEquals("Dive", link.moveName)
        assertEquals(release, link.moveSourceAtNanos)
        assertEquals(9_437_032_753_869L, link.faintSourceAtNanos)
        assertNull(link.reception)
        assertEquals(ReplayFinishingEvidence.PHASE_LINKED_DEPLETION, link.basis)
        assertEquals(1, model.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT && "Turtonator" in it.label })
        assertEquals(1, model.sceneAt(link.landingAtNanos).chargedMoveActions.count { it.finishingAssociation == link })
        assertTrue(originalRead in model.timedArticles)
        assertTrue(originalShield in model.timedArticles)
        assertEquals(2, model.sceneAt(release).playerResources.shields)
        assertNull(dives(model).first().finishingAttribution)
        assertTrue(model.finishingChargeAssociations.none { it.moveSourceAtNanos == 9_472_808_898_795L })

        val noPhase = archive.copy(articles = archive.articles.filterNot {
            it.payload is ArchivedTerminalParticleObservations && candidate.release.articleId in it.evidenceReferences.orEmpty()
        })
        assertTrue(finish(project(noPhase, rereads = listOf(reread), shieldReviews = listOf(shield))).isEmpty())
    }

    private fun dives(model: MatchReplayModel) = model.eventMarkers.filter {
        it.kind == ReplayEventMarkerKind.CHARGED_MOVE &&
            it.label in setOf("Charged move · Dive", "Charged move · Dive · KO")
    }

    private fun project(archive: MatchArchive, extra: List<Move> = emptyList(),
        rereads: List<ReplayRecoveredChargeBanner> = emptyList(),
        shieldReviews: List<ReplayShieldCountRejection> = emptyList(),
        earlyShields: List<ReplayEarlyShieldedCharge> = emptyList(),
    ): MatchReplayModel =
        MatchReplayModel(archive, chargedMovesBySpeciesName = mapOf("Cramorant" to extra + listOf(
            Move("Drill Peck", PokemonType.FLYING, 0, 0, false, null),
            Move("Fly", PokemonType.FLYING, 0, 0, false, null),
            Move("Hydro Pump", PokemonType.WATER, 0, 0, false, null),
        )), recoveredChargeBanners = rereads, shieldCountReviews = shieldReviews, earlyShieldedCharges = earlyShields)

    private fun recordedArchive(): MatchArchive {
        val file = File(System.getenv("OVERDEX_DEC05_TURTONATOR_ARCHIVE")
            ?: "/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs/final-copy/" +
                "2026-12-05_16-33-25_e38f4bb1-3f33-47f0-97c5-cff3820c06a4.odxmatch.zip")
        assumeTrue("The original December 5 archive is required", file.isFile)
        return file.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
    }

    private companion object {
        const val THIRD_RELEASE_ID = "d8811e73-c444-4a1c-aff7-5b5b2b9edadd"
        const val THIRD_PANEL_ID = "85fcca23-3539-427b-a097-22b74e740bb0"
        const val THIRD_RELEASE_NANOS = 9472808898795L
        const val THIRD_PANEL_NANOS = 9471278306102L
        val DIVE_REFERENCE = Move("Dive", PokemonType.WATER, 0, 0, false, null)
        const val STALE_PLAYER_HP = "a8ab39b8-4a15-4edf-975c-4b9eb42f6bf1"
        const val RELEASE_ID = "8ee27d3d-4abe-4626-98d4-5f6e42e63c42"
        const val FIRST_BANNER_ID = "a6f863a8-805b-4e5f-a80b-9deee92ea64b"
        const val FIRST_OCR_ID = "6ca83ac5-9858-372b-881f-3e7efc479270"
        const val FIRST_CROP_ID = "37713539-473b-39cf-b852-278b5d59b1e8"
        const val SECOND_BANNER_ID = "19d4cf98-11cd-4040-a0c7-1b3f8825223b"
        const val SECOND_OCR_ID = "a1df2c62-29c4-31c8-b8dc-8ad5f9fae2ad"
        const val SECOND_CROP_ID = "97db57d6-b0e5-3119-a3a9-92a5dcbee986"
        const val BADGE_ID = "47aed1ef-4f57-4c95-85fe-9ba9856db5ae"
        const val BADGE_CROP_ID = "514e757e-2c12-4c1e-a99b-a573c34a8c2b"
    }
}
