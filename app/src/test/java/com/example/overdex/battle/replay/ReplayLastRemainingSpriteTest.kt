package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReplayLastRemainingSpriteTest {
    @Test fun recordedBlancheHandoffKeepsVaporeonVisibleThroughHealthRecheck() {
        val path = System.getenv("OVERDEX_VAPOREON_HANDOFF_ARCHIVE") ?: ""
        val file = File(path)
        assumeTrue("November 23 Blanche archive required", file.isFile)
        val model = MatchReplayModel(file.inputStream().use(MatchArchivePackageReader::read))
        val go = requireNotNull(model.matchStartNanos)
        val handoffMoves = model.eventMarkers.filter { it.side == "PLAYER" &&
            it.atNanos - go in 89_000_000_000L..93_000_000_000L }
        assertFalse(handoffMoves.any { it.label.contains("Fairy Wind", true) })
        for (ms in listOf(89_000L, 90_600L, 91_700L, 92_100L, 91_000L)) {
            val scene = model.sceneAt(go + ms * 1_000_000L)
            assertEquals("Golbat at ${ms}ms", "Golbat", scene.player?.speciesName)
            assertEquals("Vaporeon at ${ms}ms", "Vaporeon", (scene.opponent ?: scene.heldOpponentSprite)?.speciesName)
            if (ms in 90_600L..91_700L) {
                assertNull(scene.opponent)
                assertNull(scene.opponentHp)
            }
        }
    }

    @Test fun nicknameRequiresIndependentPlayerEvidenceAndAUniqueConfiguredOwner() {
        val nickname = "X(° o )X"
        val go = 1_000_000_000L
        fun row(id: String, second: Int, source: String, payload: ArchivedTestimonyPayload, refs: List<String> = emptyList()) =
            ArchivedRealityArticle(id, "alias", second * 1000L, second * 1000L, source, payload,
                emptyList(), 1f, null, refs, second * go)
        val member = ArchivedPlayerTeamSlotConfigured(1, "Golbat", 42, "Wing Attack", listOf("Poison Fang", "Shadow Ball"))
        val team = listOf(member,
            member.copy(slot = 2, speciesName = "Gallade", speciesId = 475, chargedMoveNames = listOf("Leaf Blade", "Close Combat")),
            member.copy(slot = 3, speciesName = "Jumpluff", speciesId = 189, chargedMoveNames = listOf("Energy Ball", "Aerial Ace")))
        val crop = ArchivedCropCaptured("badge.png", "hash", 20, "image/png", "PlayerActiveSpeciesTextCrop",
            672, 1493, 22, 98, 178, 130, nativeTeamBadgePresent = true)
        val evidence = listOf(row("go", 1, "GO", ArchivedMatchStarted),
            row("grade", 3, "QTE_PROGRESS_TEXT_WITNESS", ArchivedRawText("NICE!")),
            row("banner", 5, "ANNOUNCEMENT_WITNESS", ArchivedRawText("$nickname used Poison Fang!")),
            row("native", 6, "CROP", crop),
            row("name", 6, "PLAYER_SPECIES_OVERLAY_PIPELINE_OCR_RAW", ArchivedRawText("X(°o )X"), listOf("native")))
        fun resolve(rows: List<ArchivedRealityArticle>, configured: List<ArchivedPlayerTeamSlotConfigured> = team) =
            ReplayPlayerIdentityRecovery.recover(rows.reversed(), configured)
        val resolved = resolve(evidence).single()
        assertEquals("Golbat", resolved.speciesName)
        assertEquals(6 * go, resolved.atNanos)
        assertEquals(setOf("native", "name", "banner", "grade"), resolved.evidenceArticleIds.toSet())
        for (missing in listOf("go", "grade", "banner", "native", "name")) {
            assertTrue(resolve(evidence.filterNot { it.articleId == missing }).isEmpty())
        }
        assertTrue(resolve(evidence, team.take(2)).isEmpty())
        assertTrue(resolve(evidence, team.map { if (it.slot == 2) it.copy(chargedMoveNames = member.chargedMoveNames) else it }).isEmpty())
        val wrongCrop = evidence.map { if (it.articleId == "native") it.copy(payload = crop.copy(cropName = "OpponentActiveSpeciesTextCrop")) else it }
        assertTrue(resolve(wrongCrop).isEmpty())
        val otherName = evidence.map { if (it.articleId == "name") it.copy(payload = ArchivedRawText("X[o]X")) else it }
        assertTrue(resolve(otherName).isEmpty())
        val incoming = row("incoming", 4, "ANNOUNCEMENT_WITNESS", ArchivedRawText("Attack incoming!"))
        assertTrue(resolve(evidence + incoming).isEmpty())
        val departure = row("lost", 4, "COUNT", ArchivedActivePokemonFaintedWitnessed("PLAYER", "Golbat", 42, "COUNT"))
        assertTrue(resolve(evidence + departure).isEmpty())
    }

    @Test fun healthCheckOnlyHoldsAnEstablishedSpriteWithUnchangedCount() {
        fun inspect(count: Int?, reason: String, after: String? = "Vaporeon"): ReplayScene {
            val side = "OPPONENT"
            fun row(id: String, seconds: Int, source: String, p: ArchivedTestimonyPayload, refs: List<String> = emptyList()) =
                ArchivedRealityArticle(id, "last-slot", seconds * 1000L, seconds * 1000L, source,
                    p, emptyList(), 1f, null, refs, seconds * 1_000_000_000L)
            fun badge(name: String, t: Int) = row("badge$t", t, "OPPONENT_SPECIES_OVERLAY_PIPELINE",
                ArchivedActivePokemonSpeciesWitnessed(side, name, if (name == "Vaporeon") 134 else 364,
                    name, "EXACT_CATALOGUE_TEXT_EXPECTED_CASE"), listOf("native-crop-$t"))
            val rows = listOfNotNull(row("go", 1, "GO", ArchivedMatchStarted), badge("Vaporeon", 2),
                count?.let { row("balls", 2, "BADGE", ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", it, 3)) },
                row("open", 3, "RECHECK", ArchivedSpeciesCheckMeasured(side, 1, "OPENED", reason, 3_000_000_000L, 0, 1_000_000_000L)),
                after?.let { badge(it, 5) })
            return MatchReplayModel(MatchArchive(matchId = "last-slot", articles = rows)).sceneAt(4_000_000_000L)
        }
        val held = inspect(1, "HP_CONTRADICTION")
        assertEquals("Vaporeon", held.heldOpponentSprite?.speciesName)
        assertNull(held.opponent)
        assertNull(held.opponentHp)
        assertNull(held.opponentEnergy)
        val multipleRemaining = inspect(2, "HP_CONTRADICTION")
        assertEquals("Vaporeon", multipleRemaining.heldOpponentSprite?.speciesName)
        assertNull(multipleRemaining.opponentHp)
        val unreadCount = inspect(null, "HP_CONTRADICTION")
        assertEquals("Vaporeon", unreadCount.heldOpponentSprite?.speciesName)
        assertEquals("INFERRED VISUAL CONTINUITY", unreadCount.heldOpponentSprite?.identityBasis)
        assertNull(unreadCount.opponent)
        assertNull(unreadCount.opponentResources.pokeBalls)
        for (other in listOf(inspect(0, "HP_CONTRADICTION"),
                inspect(1, "BALL_DECREASE"), inspect(1, "DEPARTURE"),
                inspect(1, "HP_CONTRADICTION", null), inspect(1, "HP_CONTRADICTION", "Sealeo"))) {
            assertNull(other.heldOpponentSprite)
        }
    }
}
