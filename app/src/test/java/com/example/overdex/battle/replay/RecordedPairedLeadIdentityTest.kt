package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedPlayerTeamConfiguration
import com.example.overdex.battle.archive.ArchivedPlayerTeamSlotConfigured
import com.example.overdex.battle.archive.ArchivedPlayerChargeMoveLabelRead
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedSpeciesCheckMeasured
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.summarize
import com.example.overdex.battle.history.BattleRecordProjector
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedPairedLeadIdentityTest {
    @Test fun cameruptSendInAndIncinerateFollowTheReviewedFramesWithoutRetimingTheHit() {
        val directory = File(System.getenv("OVERDEX_PAIRED_1426")
            ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426")
        fun file(prefix: String) = directory.listFiles().orEmpty().singleOrNull {
            prefix in it.name && it.name.endsWith(".odxmatch.zip")
        }
        val pixelFile = file("d2895133")
        val moonFile = file("dc17f020")
        assumeTrue("Both original paired archives are required", pixelFile != null && moonFile != null)
        val pixel = pixelFile!!.inputStream().use { MatchArchivePackageReader.read(it) }
        val moon = moonFile!!.inputStream().use { MatchArchivePackageReader.read(it) }
        val pairing = PairedReplayEvidenceBuilder.build(pixel, moon, PairedReplayEvidenceBuilder.proposedAnchors(pixel, moon))
        val review = Json.decodeFromString<ReplayVideoReview>(requireNotNull(
            javaClass.getResource("/replay/nov22-pixel-camerupt-send-in.json")).readText())
        val reviewed = MatchReplayModel(pixel, videoReview = review).pairedWith(pairing)
        val baseline = MatchReplayModel(pixel).pairedWith(pairing)
        val start = requireNotNull(reviewed.matchStartNanos)
        val sendIn = requireNotNull(review.sendInInterval(review.sendIns.single(), start))
        val fire = review.at(review.fastMoveMotion.single().effectVideoNanos, start)
        fun scene(at: Long) = reviewed.sceneAt(at)
        assertNull(scene(sendIn.departureAtNanos - 1).playerSendInPose)
        assertEquals(0f, scene(sendIn.departureAtNanos).playerSendInPose?.departureProgress)
        assertEquals(0f, scene(sendIn.clearAtNanos).playerSendInPose?.spriteOpacity)
        assertEquals(0f, scene(sendIn.ballAtNanos).playerSendInPose?.ballProgress)
        assertNull(scene(sendIn.ballClearAtNanos).playerSendInPose?.ballProgress)
        assertEquals(0f, scene(sendIn.spriteAtNanos - 1).playerSendInPose?.spriteOpacity)
        assertEquals("Camerupt", scene(sendIn.spriteAtNanos).player?.speciesName)
        assertTrue(requireNotNull(scene(sendIn.spriteAtNanos).playerSendInPose).spriteScale in 0f..0.5f)
        assertNull(scene(sendIn.settledAtNanos).playerSendInPose)
        assertTrue(scene(fire - 1).fastMoveArtworkActions.none { it.side == "PLAYER" })
        assertTrue(scene(fire).fastMoveActions.none { it.side == "PLAYER" })
        val early = scene(fire).fastMoveArtworkActions.single { it.side == "PLAYER" }
        assertEquals("Incinerate", early.moveName)
        assertEquals(0f, early.progress, 0f)
        assertEquals(43_837_549_149L, early.impactAtNanos - start)
        val atImpact = early.impactAtNanos
        assertEquals(1f, scene(atImpact).fastMoveArtworkActions.single { it.side == "PLAYER" }.progress, 0f)
        for (at in listOf(sendIn.ballAtNanos, sendIn.spriteAtNanos, fire, atImpact, sendIn.spriteAtNanos, fire)) {
            val expected = baseline.sceneAt(at)
            val current = scene(at)
            assertEquals(expected.player, current.player)
            assertEquals(expected.playerHp, current.playerHp)
            assertEquals(expected.opponentHp, current.opponentHp)
            assertEquals(expected.fastMoveActions, current.fastMoveActions)
            assertEquals(current, scene(at))
        }
        assertEquals(baseline.attackSoundEvents, reviewed.attackSoundEvents)
        assertEquals(baseline.eventMarkers, reviewed.eventMarkers)
        assertEquals(baseline.timedArticles, reviewed.timedArticles)
        val moveReference = mapOf("Camerupt" to listOf(Move("Incinerate", PokemonType.FIRE, 20, 20, true, 5)))
        val withReference = MatchReplayModel(pixel, fastMovesBySpeciesName = moveReference,
            videoReview = review).pairedWith(pairing)
        val referenceArtwork = withReference.sceneAt(fire).fastMoveArtworkActions.single { it.side == "PLAYER" }
        assertEquals(atImpact, referenceArtwork.impactAtNanos)
        assertEquals(0f, referenceArtwork.progress, 0f)
        val reviewedSendIn = review.sendIns.single()
        val halo = ReplaySendInMaterializationReview.Halo(55_241_044_444L, 55_427_788_889L)
        val bloom = ReplaySendInMaterializationReview.Bloom(halo.clearVideoNanos, 56_156_155_556L, 56_195_011_111L,
            peakVideoNanos = reviewedSendIn.settledVideoNanos)
        val withLight = MatchReplayModel(pixel, videoReview = review.copy(sendIns = listOf(
            reviewedSendIn.copy(materialization = ReplaySendInMaterializationReview(halo = halo, bloom = bloom)),
        ))).pairedWith(pairing)
        fun lightScene(pts: Long) = withLight.sceneAt(review.at(pts, start))
        assertNull(lightScene(halo.startVideoNanos - 1).playerSendInMaterialization)
        assertEquals(ReplaySendInMaterializationPhase.BODY_HALO,
            lightScene(halo.startVideoNanos).playerSendInMaterialization?.phase)
        assertEquals(ReplaySendInMaterializationPhase.FEET_BLOOM,
            lightScene(bloom.startVideoNanos).playerSendInMaterialization?.phase)
        assertEquals(ReplaySendInMaterializationPhase.FEET_BLOOM,
            lightScene(bloom.smallVideoNanos).playerSendInMaterialization?.phase)
        assertNull(lightScene(bloom.smallVideoNanos).playerSendInPose)
        assertNull(lightScene(bloom.clearVideoNanos).playerSendInMaterialization)
        assertNull(lightScene(bloom.startVideoNanos).opponentSendInMaterialization)
        assertEquals(reviewed.sceneAt(fire), withLight.sceneAt(fire))
        assertEquals(reviewed.eventMarkers, withLight.eventMarkers)
        assertEquals(reviewed.finishingAttributions, withLight.finishingAttributions)
        val wrongClip = review.copy(matchId = moon.matchId)
        val unmatched = MatchReplayModel(pixel, videoReview = wrongClip).pairedWith(pairing)
        assertNull(unmatched.sceneAt(sendIn.ballAtNanos).playerSendInPose)
        assertTrue(unmatched.sceneAt(fire).reviewedFastMoveArtwork.isEmpty())
    }

    @Test fun firstAerialAceUsesTheEarlierPairedBannerWithoutRetimingLocalEvidence() {
        val directory = File(System.getenv("OVERDEX_PAIRED_1426")
            ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426")
        fun archive(prefix: String) = directory.listFiles().orEmpty()
            .singleOrNull { prefix in it.name && it.name.endsWith(".odxmatch.zip") }
        val moonFile = archive("dc17f020")
        val pixelFile = archive("d2895133")
        assumeTrue("Both original paired archives are required", moonFile != null && pixelFile != null)
        val moon = moonFile!!.inputStream().use { MatchArchivePackageReader.read(it) }
        val pixel = pixelFile!!.inputStream().use { MatchArchivePackageReader.read(it) }
        fun pairing(primary: MatchArchive, peer: MatchArchive) =
            PairedReplayEvidenceBuilder.build(primary, peer, PairedReplayEvidenceBuilder.proposedAnchors(primary, peer))
        val evidence = pairing(moon, pixel)
        val firstBanner = evidence.peerChargeBanners.single { it.species == "Jumpluff" && it.move == "Aerial Ace" }
        assertEquals(1_042_274_986_118L, firstBanner.banner.monotonicTimeNanos)
        assertEquals(firstBanner.banner.monotonicTimeNanos, firstBanner.crop.monotonicTimeNanos)
        assertEquals(firstBanner.banner.monotonicTimeNanos, firstBanner.release.monotonicTimeNanos)
        assertEquals(106_332_146_208L, firstBanner.sourceOffsetNanos)
        assertEquals(106_284_086_443L, firstBanner.mappedOffsetNanos)
        assertEquals(525_910_782L, firstBanner.alignmentResidualNanos)
        val solo = MatchReplayModel(moon)
        val paired = solo.pairedWith(evidence)
        val start = requireNotNull(solo.matchStartNanos)
        val displayed = start + 106_809_997_225L
        fun action(model: MatchReplayModel, at: Long) = model.sceneAt(at).chargedMoveActions.single { it.moveName == "Aerial Ace" }
        fun marker(model: MatchReplayModel) = model.eventMarkers.first { it.label == "Charged move · Aerial Ace" }
        assertEquals(ReplayChargePhase.CHARGING, action(solo, displayed).phase)
        assertEquals(ReplayChargePhase.CHARGING, action(paired, displayed - 1).phase)
        val strike = action(paired, displayed)
        assertEquals(ReplayChargePhase.STRIKING, strike.phase)
        assertEquals(displayed, strike.announcementAtNanos)
        assertTrue("PAIRED_BANNER_TIMING_ESTIMATE" in strike.evidenceKinds)
        assertNull(paired.sceneAt(displayed).protectShield)
        val local = marker(solo)
        val retained = marker(paired)
        assertEquals(start + 107_665_077_545L, retained.sourceAtNanos)
        assertEquals(local.atNanos, retained.atNanos)
        assertEquals(local.sourceArticleIds, retained.sourceArticleIds)
        assertTrue(retained.inferenceExplanation.orEmpty().contains("estimated from the paired recording"))
        assertTrue(retained.inferenceExplanation.orEmpty().contains("106.332 s after GO"))
        val impact = start + 108_415_077_546L
        assertEquals(solo.sceneAt(impact).protectShield, paired.sceneAt(impact).protectShield)
        assertEquals(0L, paired.sceneAt(impact).protectShield?.nanosSinceImpact)
        assertEquals(1f, ReplayChargePose.at(action(paired, impact), player = true).projectileProgress, 0f)
        assertEquals(solo.sceneAt(impact).opponentHp, paired.sceneAt(impact).opponentHp)
        val inferredGreat = start + 107_150_000_000L
        val inferredExcellent = start + 107_550_000_000L
        assertEquals("GREAT", solo.sceneAt(inferredGreat).qteMilestone)
        assertEquals("EXCELLENT", solo.sceneAt(inferredExcellent).qteMilestone)
        assertEquals("NICE", paired.sceneAt(inferredGreat).qteMilestone)
        assertNull(paired.sceneAt(inferredExcellent).qteMilestone)
        assertEquals(solo.hapticEventsBetween(displayed, impact), paired.hapticEventsBetween(displayed, impact))
        assertEquals(solo.attackSoundEvents.first { it.moveName == "Aerial Ace" },
            paired.attackSoundEvents.first { it.moveName == "Aerial Ace" })
        val secondRelease = start + 132_400_000_000L
        assertEquals(ReplayChargePhase.STRIKING, action(solo, secondRelease).phase)
        assertEquals(action(solo, secondRelease), action(paired, secondRelease))
        assertEquals(strike, action(paired, displayed))

        val malformed = pixel.copy(articles = pixel.articles.map {
            if (it.articleId == firstBanner.banner.articleId) it.copy(payload = ArchivedRawText("Jumpluff used Aerial Ace! Energy Ball!")) else it
        })
        val oneClock = solo.pairedWith(pairing(moon, malformed))
        assertEquals(ReplayChargePhase.CHARGING, action(oneClock, displayed).phase)
        val reversed = pairing(pixel, moon)
        val laterPeer = reversed.peerChargeBanners.filter { it.species == "Jumpluff" && it.move == "Aerial Ace" }
            .minBy { it.mappedOffsetNanos }
        assertTrue(laterPeer.mappedOffsetNanos > 106_332_146_208L)
        val pixelStart = requireNotNull(MatchReplayModel(pixel).matchStartNanos)
        val prompt = ReplayShieldExchange.promptCrops(pixel.articles).single {
            it.monotonicTimeNanos!! - pixelStart in 99_700_000_000L..99_750_000_000L
        }
        val pixelSolo = MatchReplayModel(pixel, chargedMovesBySpeciesName = mapOf(
            "Jumpluff" to listOf(Move("Aerial Ace", PokemonType.FLYING, 0, 0, false))
        ), recoveredEndingAnnouncements = listOf(ReplayEndingAnnouncement(prompt.articleId, ReplayShieldExchange.PROMPT)))
        val reverseStrike = action(pixelSolo.pairedWith(reversed), pixelStart + 106_500_000_000L)
        assertFalse("PAIRED_BANNER_TIMING_ESTIMATE" in reverseStrike.evidenceKinds)
    }

    @Test fun statusTextCannotClaimAnAppearanceOrOwnTheOpeningHitFromEitherPerspective() {
        val directory = File(System.getenv("OVERDEX_PAIRED_1426")
            ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426")
        fun archive(prefix: String) = directory.listFiles().orEmpty()
            .singleOrNull { prefix in it.name && it.name.endsWith(".odxmatch.zip") }
        val moonFile = archive("dc17f020")
        val pixelFile = archive("d2895133")
        assumeTrue("Both original paired archives are required", moonFile != null && pixelFile != null)
        val moon = moonFile!!.inputStream().use { MatchArchivePackageReader.read(it) }
        val pixel = pixelFile!!.inputStream().use { MatchArchivePackageReader.read(it) }
        val originalIdentity = moon.articles.single {
            (it.payload as? ArchivedActivePokemonSpeciesWitnessed)?.speciesName == "Polteageist"
        }
        assertEquals("VoLTE 92)", (originalIdentity.payload as ArchivedActivePokemonSpeciesWitnessed).ocrText)
        val originalHit = moon.articles.single {
            (it.payload as? ArchivedFastMoveUseObserved)?.appearanceId == originalIdentity.articleId
        }
        assertEquals(setOf("HP_BORDER_PULSE", "HP_DAMAGE_TICK"),
            (originalHit.payload as ArchivedFastMoveUseObserved).evidenceKinds.toSet())
        val squad = setOf("Turtonator", "Camerupt", "Gourgeist")
        assertEquals(squad, moon.summarize().opponent.species.map { it.substringBefore(" (") }.toSet())

        for ((local, peer) in listOf(moon to pixel, pixel to moon)) {
            val record = BattleRecordProjector.project(local)
            assertFalse(record.events.any { it.speciesName == "Polteageist" || it.opponentSpecies == "Polteageist" })
            assertEquals(local.articles.size, record.articleCount)
            val replay = MatchReplayModel(local)
            val start = requireNotNull(replay.matchStartNanos)
            val anchors = PairedReplayEvidenceBuilder.proposedAnchors(local, peer)
            assertTrue(anchors.size >= 2)
            val evidence = PairedReplayEvidenceBuilder.build(local, peer, anchors)
            val pairedModel = replay.pairedWith(evidence)
            if (local === moon) {
                // The used-move announcement also confirms Jumpluff's name at release.
                // That later confirmation belongs to the appearance already in progress.
                for (model in listOf(replay, pairedModel)) {
                    for (seconds in listOf(100, 110, 100)) {
                        val view = model.sceneAt(start + seconds * 1_000_000_000L)
                        val preparations = view.chargedMoveActions.filter { it.phase == ReplayChargePhase.CHARGING }
                        if (seconds == 100) {
                            val charge = preparations.single()
                            assertEquals("Jumpluff charging…", view.announcement)
                            assertEquals("PLAYER", charge.side)
                            assertEquals("Aerial Ace", charge.moveName)
                            assertEquals("Jumpluff", view.player?.speciesName)
                        } else {
                            assertTrue(preparations.toString(), preparations.isEmpty())
                        }
                    }
                }
            }
            val peerCamerupt = evidence.alignedIdentities.filter { it.speciesName == "Camerupt" }
            if (local === pixel) {
                assertTrue(peerCamerupt.any { peer.matchId in it.evidenceArticleIds })
                assertNull("Pixel archive lacks the new player name", replay.sceneAt(start + 44_000_000_000L).player)
                for (ms in listOf(41_500L, 42_400L, 44_000L, 55_400L, 61_000L, 44_000L)) {
                    val scene = replay.sceneAt(start + ms * 1_000_000L)
                    val visible = scene.player ?: scene.heldPlayerSprite
                    val expected = when {
                        ms < 42_000 -> "Turtonator"
                        ms < 61_000 -> "Camerupt"
                        else -> "Gourgeist"
                    }
                    assertEquals(expected, visible?.speciesName?.substringBefore(" ("))
                    if (expected == "Camerupt") {
                        assertNull(scene.player)
                        assertNull(scene.playerHp)
                        assertNull(scene.playerEnergy)
                    }
                }
                val label = local.articles.single { it.articleId == "d65188b4-188f-41e0-9bd5-2f65c1816cd1" }
                val crops = local.articles.filter { it.articleId in label.evidenceReferences.orEmpty() }
                val team = ArchivedPlayerTeamConfiguration(local.articles).recordsAt().map { it.payload as ArchivedPlayerTeamSlotConfigured }
                val buttonCursor = start + 44_000_000_000L
                val gap = (start + 41_900_000_000L)..buttonCursor
                val delayedButton = label.copy(monotonicTimeNanos = buttonCursor + 1_000_000_000L)
                fun buttonSprite(rows: List<ArchivedRealityArticle>) =
                    ReplayPlayerButtonSprite(rows, team, start).at(buttonCursor, gap)?.speciesName
                assertEquals("Camerupt", buttonSprite(crops + delayedButton))
                assertNull(buttonSprite(listOf(label)))
                assertNull(buttonSprite(crops + label.copy(sourceId = "ANNOUNCEMENT_WITNESS")))
                assertNull(buttonSprite(crops + label.copy(payload = (label.payload as ArchivedPlayerChargeMoveLabelRead).copy(text = "ROCK TOM"))))
                val ambiguousTeam = team.map { if (it.speciesName == "Turtonator")
                    it.copy(chargedMoveNames = listOf("Rock Tomb", "Dragon Pulse")) else it }
                assertNull(ReplayPlayerButtonSprite(crops + label, ambiguousTeam, start).at(buttonCursor, gap))
                val switched = label.copy(articleId = "later-switch", monotonicTimeNanos = buttonCursor,
                    payload = ArchivedSpeciesCheckMeasured("PLAYER", 1L, "OPENED", "SWITCH", buttonCursor, 0, 0))
                assertNull(buttonSprite(crops + listOf(delayedButton, switched)))
                val unowned = replay.sceneAt(start + 90_000_000_000L)
                assertNull("Standalone Pixel cannot identify Jumpluff here", unowned.opponent)
                assertNull(unowned.opponentHp)

                val prompt = ReplayShieldExchange.promptCrops(local.articles).single {
                    it.monotonicTimeNanos!! - start in 99_700_000_000L..99_750_000_000L
                }
                val reading = ReplayEndingAnnouncement(prompt.articleId, ReplayShieldExchange.PROMPT)
                val reviewed = MatchReplayModel(local, recoveredEndingAnnouncements = listOf(reading))
                val defensive = reviewed.sceneAt(start + 100_000_000_000L)
                assertNull(defensive.opponent)
                assertTrue(defensive.chargedMoveActions.any { it.side == "OPPONENT" &&
                    it.phase == ReplayChargePhase.CHARGING })
                assertNull("A prompt alone does not spend a shield", defensive.protectShield)
                val outsideCrop = prompt.copy(sourceId = "UNRELATED_CAPTURE")
                assertEquals(listOf(outsideCrop), ReplayEndingAnnouncements.apply(listOf(outsideCrop), listOf(reading)))

                val named = MatchReplayModel(local, chargedMovesBySpeciesName = mapOf(
                    "Jumpluff" to listOf(Move("Aerial Ace", PokemonType.FLYING, 0, 0, false))
                ), recoveredEndingAnnouncements = listOf(reading))
                val namedPair = named.pairedWith(evidence)
                val projection = PairedReplayProjection(local.matchId, start, evidence, model = namedPair)
                fun aerialAt(offset: Long): List<ReplayChargedMoveAction> {
                    val time = start + offset
                    return projection.apply(namedPair.sceneAt(time), time).chargedMoveActions.filter { it.moveName == "Aerial Ace" }
                }
                val firstAce = aerialAt(106_500_000_000L).single()
                assertEquals("OPPONENT", firstAce.side)
                assertFalse("A paired release does not turn the block banner into shield testimony", firstAce.hitsProtectShield)
                assertTrue("The partner release cannot create another projectile after the block",
                    aerialAt(107_400_000_000L).isEmpty())
                assertFalse(aerialAt(133_100_000_000L).single().hitsProtectShield)
                assertEquals(firstAce, aerialAt(106_500_000_000L).single())

                val badge = local.articles.last {
                    val identity = it.payload as? ArchivedActivePokemonSpeciesWitnessed
                    it.sourceId == "OPPONENT_SPECIES_OVERLAY_PIPELINE" &&
                        identity?.speciesName == "Gallade" && it.monotonicTimeNanos!! < start + 80_000_000_000L &&
                        !it.evidenceReferences.isNullOrEmpty()
                }
                // Recognition completes after Jumpluff's arrival with the old image still attached.
                val late = badge.copy(articleId = "delayed-gallade-confirmation",
                    monotonicTimeNanos = start + 95_000_000_000L,
                    recordedAt = local.articles.maxOf { it.recordedAt } + 1)
                val delayed = MatchReplayModel(local.copy(articles = local.articles + late)).pairedWith(evidence)
                assertEquals("Jumpluff", delayed.sceneAt(start + 100_000_000_000L).opponent?.speciesName)
            }
            for (second in listOf(44, 83, 90, 100, 83, 44)) {
                val view = pairedModel.sceneAt(start + second * 1_000_000_000L)
                val expected = if (second == 44) "Camerupt" else "Jumpluff"
                val actor = if ((local === pixel) == (second == 44)) view.player else view.opponent
                assertEquals("Paired ${local.matchId} +$second", expected, actor?.speciesName)
                assertFalse("Incoming appearance cannot inherit departed faint", actor!!.isFainted)
                if (second != 44) {
                    val hp = if (local === pixel) view.opponentHp else view.playerHp
                    assertNotNull("Jumpluff has its own HP history at +$second", hp)
                    val range = if (second == 83) 0.97f..1f else 0.69f..0.74f
                    assertTrue("Jumpluff HP at +$second was ${hp?.filledFraction}", hp?.filledFraction?.let { it in range } == true)
                }
            }
            val wrongOwner = pairedModel.eventMarkers.filter {
                it.atNanos - start in 83_000_000_000L..105_999_999_999L &&
                    it.kind in setOf(ReplayEventMarkerKind.FAST_MOVE, ReplayEventMarkerKind.CHARGED_MOVE) &&
                    listOf(it.label, it.inferenceExplanation.orEmpty()).any { text -> text.contains("Gallade", true) }
            }
            assertTrue("Stale attack ownership: $wrongOwner", wrongOwner.isEmpty())
            val galladeFaints = pairedModel.eventMarkers.filter { it.label.contains("Gallade", true) &&
                it.kind.name.contains("FAINT", true) }
            assertTrue(galladeFaints.toString(), galladeFaints.size <= 1)
            val hit = evidence.events.flatMap { it.observations }.single { it.article.articleId == originalHit.articleId }
            assertEquals(PairedReplayObservation.Kind.FAST_MOVE, hit.kind)
            assertNull(hit.species)
            val paired = PairedReplayProjection(local.matchId, start, evidence)
            for (offset in listOf(0L, 2_455_802_462L, 4_500_000_000L, 10_000_000_000L, 0L)) {
                val cursor = start + offset
                val scene = replay.sceneAt(cursor)
                for (view in listOf(scene, paired.apply(scene, cursor))) {
                    val lead = if (local === moon) view.opponent else view.player
                    assertEquals("Lead at offset $offset in ${local.matchId}", "Turtonator", lead?.speciesName)
                }
            }
            assertFalse(replay.eventMarkers.any { it.label.contains("Polteageist", ignoreCase = true) })
            assertFalse(replay.finishingAttributions.any { it.attackerSpeciesName == "Polteageist" ||
                it.recipientSpeciesName == "Polteageist" })
        }
    }
}
