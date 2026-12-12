package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import org.junit.Assert.*
import org.junit.Test

class ReplayEndingAnnouncementsTest {
    @Test fun `saved phase strips restore two separate charges and a round trip switch without changing testimony`() {
        val archive = MatchArchive(matchId = "battle", articles = listOf(
            row("start", 0, ArchivedMatchStarted),
            row("configured-1", 0, ArchivedPlayerTeamSlotConfigured(1, "Jumpluff", 189, "Fairy Wind", listOf("Energy Ball"))),
            row("configured-2", 0, ArchivedPlayerTeamSlotConfigured(2, "Gallade", 475, "Confusion", listOf("Leaf Blade"))),
            row("configured-3", 0, ArchivedPlayerTeamSlotConfigured(3, "Golbat", 42, "Wing Attack", listOf("Poison Fang"))),
            row("player", 1, ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Jumpluff", 189), "PLAYER_SPECIES_OVERLAY_PIPELINE"),
            row("opponent", 1, ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Cradily", 346), "OPPONENT_SPECIES_OVERLAY_PIPELINE"),
            row("blind-charge", 14, ArchivedChargeMoveUsedAnnounced),
            strip(1, 8), strip(2, 14), strip(3, 22), strip(4, 28),
            strip(5, 30), strip(6, 31), strip(7, 38), strip(8, 40),
            row("result", 52, ArchivedMatchEnded("WIN")),
        ))
        val projected = listOf(
            reading(1, "Get Ready!"), reading(2, "Jumpluff used Energy Ball!"),
            reading(3, "Get Ready!"), reading(4, "Jumpluff used Energy Ball!"),
            reading(5, "Go, Gallade!"), reading(6, "Attack incoming!"),
            reading(7, "Cradily used Rock Tomb!"), reading(8, "Go, Jumpluff!"),
        )
        val original = MatchArchiveSerializer.serialize(archive)
        val model = MatchReplayModel(archive, mapOf("Jumpluff" to 189, "Gallade" to 475, "Cradily" to 346),
            chargedMovesBySpeciesName = mapOf(
                "Jumpluff" to listOf(Move("Energy Ball", PokemonType.GRASS, 90, 55, false)),
                "Cradily" to listOf(Move("Rock Tomb", PokemonType.ROCK, 70, 60, false)),
            ), recoveredEndingAnnouncements = projected.reversed())
        val charges = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE }
        assertEquals(listOf("Charged move · Energy Ball", "Charged move · Energy Ball", "Charged move · Rock Tomb"),
            charges.map { it.label })
        assertEquals(listOf("PLAYER", "PLAYER", "OPPONENT"), charges.map { it.side })
        assertEquals(listOf(14 * S, 28 * S, 38 * S), charges.map { it.sourceAtNanos })
        assertEquals("Gallade", model.sceneAt(38 * S).player?.speciesName)
        assertEquals("Jumpluff", model.sceneAt(41 * S).player?.speciesName)
        assertEquals("Gallade", model.sceneAt(38 * S).player?.speciesName)
        assertTrue(model.sceneAt(32 * S).chargedMoveActions.any { it.side == "OPPONENT" && it.phase == ReplayChargePhase.CHARGING })
        assertTrue(model.finishingAttributions.isEmpty())
        assertTrue(model.timedArticles.first { it.articleId == "strip-7" }.payload is ArchivedCropCaptured)
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
    }

    @Test fun `compact keeps a bounded tail review only for an ending with a long unsupported gap`() {
        val start = row("start", 0, ArchivedMatchStarted)
        val lastMove = row("move", 55, ArchivedChargeMoveUsedAnnounced)
        val result = row("result", 75, ArchivedMatchEnded("WIN"))
        val older = strip(0, 12)
        val late = strip(1, 76)
        val retained = (1..75).map { index -> strip(index + 3, 40, size = 120_000L) }
        val wrongSource = strip(78, 73).copy(sourceId = "MATCH_OUTCOME_CROP_CAPTURE")
        val rows = listOf(result, wrongSource, late, lastMove, older, start) + retained
        val selection = MatchArchiveArticleSelector.select(rows, MatchArchiveExportMode.COMPACT_CITED_EVIDENCE)
        val crops = ReplayEndingAnnouncementCrops.select(rows)
        assertEquals(20, crops.size)
        assertTrue(crops.all { it in retained })
        assertTrue(selection.containsAll(crops))
        assertTrue(selection.containsAll(listOf(start, lastMove, result)))
        val closer = row("late-move", 71, ArchivedChargeMoveUsedAnnounced)
        assertTrue(ReplayEndingAnnouncementCrops.select(rows + closer).isEmpty())
    }

    @Test fun `whole visible messages permit trailing HUD noise but lone move names do not become actions`() {
        assertEquals("Jumpluff used Energy Ball!", ReplayEndingAnnouncements.messageFromLine("Jumpluff used Energy Ball! i"))
        assertEquals("Cradily used Rock Tomb!", ReplayEndingAnnouncements.messageFromLine("Cradily used Rock Tomb!"))
        assertEquals("Attack incoming!", ReplayEndingAnnouncements.messageFromLine("Attack incoming!"))
        assertNull(ReplayEndingAnnouncements.messageFromLine("Rock Tomb!"))
        assertNull(ReplayEndingAnnouncements.messageFromLine("Attack incom"))
        assertNull(ReplayEndingAnnouncements.messageFromLine("Jumpluff used"))
        assertNull(ReplayEndingAnnouncements.messageFromLine("YOU WIN!"))
    }

    @Test fun `two retained dark strips hold decoration until the result unless battle resumes`() {
        val firstDark = strip(2, 32)
        // Consecutive captures can legitimately share the same PNG bytes.
        val secondDark = strip(3, 33).copy(payload = firstDark.payload)
        val rows = listOf(
            row("start", 0, ArchivedMatchStarted),
            row("last-charge", 15, ArchivedChargeMoveUsedAnnounced),
            firstDark, secondDark, strip(4, 34),
            row("result", 39, ArchivedMatchEnded("WIN")),
        )
        val dark = listOf("strip-2", "strip-3")
        assertEquals(32 * S..39 * S, ReplayEndingAnnouncements.terminalBlackout(rows, dark, 39 * S, 31 * S))
        assertNull(ReplayEndingAnnouncements.terminalBlackout(rows, dark.take(1), 39 * S, 31 * S))
        assertNull(ReplayEndingAnnouncements.terminalBlackout(rows, dark, 39 * S, 35 * S))
        assertNull(ReplayEndingAnnouncements.terminalBlackout(rows, listOf("strip-2", "strip-4"), 39 * S, 31 * S))
    }

    @Test fun `player concession needs the ordered exit sequence and cancellation invalidates it`() {
        val witness = "MATCH_OUTCOME_TEXT_WITNESS"
        val prompt = row("prompt", 21, ArchivedRawText("Surrender and exit?\nCancel   OK"), witness)
        val hp = row("hp", 21, ArchivedActiveHpBarMeasured("PLAYER", 30, 400, 222, 417, .14f,
            672, 1493, "RED")).copy(monotonicTimeNanos = 21 * S - 150_000_000L, confidence = .99f)
        val loss = row("result", 28, ArchivedMatchEnded("LOSS"))
        val label = row("label", 28, ArchivedRawText("GOOD\nEFFORT!"), "GOOD_EFFORT_WITNESS")
        val base = listOf(row("start", 0, ArchivedMatchStarted), hp, prompt,
            strip(2, 25), strip(3, 26), label, loss)
        val dark = listOf("strip-2", "strip-3")
        fun marker(rows: List<ArchivedRealityArticle>, crops: List<String> = dark): ReplayEventMarker? {
            val model = MatchReplayModel(MatchArchive(matchId = "battle", articles = rows), endingDarkCropIds = crops)
            return model.eventMarkers.singleOrNull { it.kind == ReplayEventMarkerKind.CONCESSION }
        }
        val expected = requireNotNull(marker(base.reversed()))
        assertEquals(loss.monotonicTimeNanos, expected.atNanos)
        assertEquals(setOf("hp", "prompt", "strip-2", "strip-3", "label", "result"), expected.sourceArticleIds.toSet())
        val player = row("active-player", 18, ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Golbat", 42),
            "PLAYER_SPECIES_WITNESS")
        val conceded = MatchReplayModel(MatchArchive(matchId = "battle", articles = base + player),
            endingDarkCropIds = dark)
        assertTrue(conceded.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT })
        ReplayKoScore.check("confirmed player concession", conceded, null, null, null, null)
        val named = requireNotNull(marker(base + player))
        assertEquals("Loss by concession · Golbat on field · Inferred", named.label)
        assertNull(named.finishingAttribution)
        assertNull(marker(base - prompt))
        assertNull(marker(base - hp))
        assertNull(marker(base - label))
        assertNull(marker(base - loss))
        assertNull(marker(base, dark.take(1)))
        assertNull(marker(base - loss + loss.copy(payload = ArchivedMatchEnded("WIN"))))
        assertNull(marker(base - prompt + prompt.copy(monotonicTimeNanos = 10 * S)))
        // Cancel returns to combat. Even a subsequent defeat and blackout cannot turn that exit dialog into a surrender.
        assertNull(marker(base + hp.copy(articleId = "back-on-field", monotonicTimeNanos = 22 * S)))
        assertNull(marker(base + row("later-hit", 24, ArchivedActiveHpBarDamageTickMeasured("PLAYER", .14f, 0f, .14f))))
        assertNull(marker(base + row("later-charge", 27, ArchivedChargeMoveUsedAnnounced)))
        assertNull(marker(base + row("connection", 24, ArchivedRawText("Connection lost"), witness)))
        assertNull(marker(base + row("replacement", 24, ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Gallade"))))
        assertNull(marker(base + row("cancel", 22, ArchivedRawText("Surrender canceled"), witness)))
        val earlier = prompt.copy(articleId = "earlier-prompt", monotonicTimeNanos = 19 * S)
        assertEquals(expected, marker(base + earlier + row("resumed", 20, ArchivedChargeMoveUsedAnnounced)))
    }

    private fun row(id: String, seconds: Long, payload: ArchivedTestimonyPayload, source: String = "TEST") =
        ArchivedRealityArticle(id, "battle", seconds * 1000, 80000, source, payload,
            emptyList(), null, null, emptyList(), seconds * S)

    private fun strip(id: Int, seconds: Long, size: Long = 600L): ArchivedRealityArticle {
        val sha = id.toString(16).padStart(64, '0')
        return row("strip-$id", seconds, ArchivedCropCaptured("artifacts/crops/sha256/$sha.png", sha, size,
            "image/png", "AnnouncementCrop", 672, 1493, 50, 326, 622, 375), "ANNOUNCEMENT_CROP_CAPTURE")
    }

    private fun reading(id: Int, text: String) = ReplayEndingAnnouncement("strip-$id", text)
    private val S = 1_000_000_000L
}
