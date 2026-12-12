package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchiveSerializer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import javax.imageio.ImageIO

/** Reads the retained original ZIP only. The actual match archive is not distributed with the source. */
class RecordedMoonblastDepartureTest {
    private companion object {
        const val MATCH = "afb29d67-4a66-4871-b490-81164a741e81"
        const val MOVE = "0aa41f98-bea3-40d8-be5e-3935315815c7"
        const val BURST = "4df24f47-f644-4ea5-8ec0-f73cf94bb94a"
        const val ARCHIVE_SHA = "5f4251438f9edcb25a9e0be6444f196315e243fa57580f3fe923c74d4ba63e75"
        const val CROP_SHA = "5a5e7bfc03ca755c0900e52d9c24975ea50bbdb2b5d5cd12582ce7e645863413"
    }

    private fun original(): File {
        val path = System.getenv("OVERDEX_MOONBLAST_DEPARTURE_ARCHIVE")
        assumeTrue("Set OVERDEX_MOONBLAST_DEPARTURE_ARCHIVE to the original Moondrop ZIP.", !path.isNullOrBlank())
        val file = File(requireNotNull(path))
        assertEquals(ARCHIVE_SHA, ReplayRetainedAudioRecovery.sha(file.readBytes()))
        return file
    }

    private fun archive(): MatchArchive = ZipFile(original()).use { zip ->
        val timeline = zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use { it.readText() }
        val archive = MatchArchiveSerializer.deserialize(timeline)
        val burst = archive.articles.single { it.articleId == BURST }
        val crop = burst.payload as ArchivedCropCaptured
        val bytes = zip.getInputStream(zip.getEntry(crop.artifactPath)).use { it.readBytes() }
        assertEquals("PLAYER_TERMINAL_VISUAL_CAPTURE", burst.sourceId)
        assertEquals(CROP_SHA, crop.sha256)
        assertEquals(CROP_SHA, ReplayRetainedAudioRecovery.sha(bytes))
        archive
    }

    @Test fun `Moonblast banner and player departure are separate source observations`() {
        val archive = archive()
        assertEquals(MATCH, archive.matchId)
        val move = archive.articles.single { it.articleId == MOVE }
        val charged = move.payload as ArchivedChargedMoveEnergySpent
        assertEquals("Clefable", charged.speciesName)
        assertEquals("Moonblast", charged.moveName)
        assertEquals("OPPONENT", charged.side)
        val burst = archive.articles.single { it.articleId == BURST }
        val result = archive.articles.single { it.payload is ArchivedMatchEnded }
        assertEquals("LOSS", (result.payload as ArchivedMatchEnded).result)
        assertEquals(3_301_208_692L, burst.monotonicTimeNanos!! - move.monotonicTimeNanos!!)
        assertTrue(burst.monotonicTimeNanos!! < result.monotonicTimeNanos!!)
    }

    private fun reading(archive: MatchArchive): ReplayRetainedDepartureReading {
        val burst = archive.articles.single { it.articleId == BURST }
        val crop = burst.payload as ArchivedCropCaptured
        val bitmap = ZipFile(original()).use { zip ->
            zip.getInputStream(zip.getEntry(crop.artifactPath)).use { ImageIO.read(it) }
        }
        return requireNotNull(ReplayRetainedDeparture.inspect(burst) { x, y ->
            bitmap.getRGB(x - crop.cropLeft, y - crop.cropTop)
        }) { "The retained burst pixels must qualify as a visual cue." }
    }

    @Test fun `Replay uses the saved Azumarill departure instead of backdating the faint to the banner`() {
        val archive = archive()
        val before = MatchArchiveSerializer.serialize(archive)
        val moveAt = archive.articles.single { it.articleId == MOVE }.monotonicTimeNanos!!
        val burstAt = archive.articles.single { it.articleId == BURST }.monotonicTimeNanos!!
        val reading = reading(archive)
        val model = MatchReplayModel(archive, retainedSliverEvidence = ReplayRetainedSliverEvidence(visualDepartures = listOf(reading)))
        val markers = model.eventMarkers.filter {
            it.kind == ReplayEventMarkerKind.FAINT && it.side == "PLAYER" && "Azumarill" in it.label
        }
        assertEquals("Expected one player Azumarill faint; got $markers", 1, markers.size)
        val faint = markers.single()
        assertTrue("Expected departure-backed timing, not the move banner. Banner=$moveAt, burst=$burstAt, Replay=$faint",
            faint.sourceAtNanos in (moveAt + 1)..burstAt && BURST in faint.sourceArticleIds)
        val link = requireNotNull(faint.finishingAttribution) { "Replay should link the separately witnessed Moonblast." }
        assertEquals("Clefable", link.attackerSpeciesName)
        assertEquals("Azumarill", link.recipientSpeciesName)
        assertEquals("Moonblast", link.moveName)
        assertEquals(moveAt, link.moveSourceAtNanos)
        assertTrue(link.landingAtNanos in (moveAt + 1)..burstAt)
        val window = faint.faintTiming as ReplayFaintTiming.Window
        assertEquals(BURST, window.by.articleId)
        assertEquals(burstAt, window.by.atNanos)
        assertFalse(model.sceneAt(moveAt).player!!.isFainted)
        assertTrue(model.sceneAt(burstAt).player!!.isFainted)
        assertTrue(MOVE in link.moveArticleIds)
        assertTrue(BURST in link.evidenceArticleIds)
        assertEquals(before, MatchArchiveSerializer.serialize(archive))
    }
    @Test fun `retained last-player burst survives missing cry and shield telemetry but a verified block vetoes the charge`() {
        val original = archive()
        val visual = reading(original)
        val rows = original.articles.filterNot { a ->
            when (val p = a.payload) {
                is com.example.overdex.battle.archive.ArchivedBattleCryLocalized,
                is com.example.overdex.battle.archive.ArchivedPlayerShieldCountMeasured,
                is com.example.overdex.battle.archive.ArchivedFinishingHitCredited -> true
                is com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured -> p.resource == "SHIELDS"
                else -> false
            }
        }
        val archive = original.copy(articles = rows)
        val move = rows.single { it.articleId == MOVE }
        val burst = rows.single { it.articleId == BURST }
        val absentShields = MatchReplayModel(archive, retainedSliverEvidence = ReplayRetainedSliverEvidence(visualDepartures = listOf(visual)))
        val faint = absentShields.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Azumarill" in it.label }
        assertEquals("Moonblast", faint.finishingAttribution?.moveName)
        // Exercise the same retained-pixel entry point with a proven block of this specific charge.
        val pos = absentShields.sceneAt(move.monotonicTimeNanos!!)
        val player = requireNotNull(pos.player)
        val opponent = requireNotNull(pos.opponent)
        val blocked = ReplayRetainedDeparture.resolve(rows, listOf(visual),
            { side, _ -> if (side == "PLAYER") player else opponent },
            { side, _ -> if (side == "PLAYER") faint.finishingAttribution!!.recipientAppearanceAtNanos
                else faint.finishingAttribution!!.attackerAppearanceAtNanos },
            { _, _ -> null }, { id -> id == MOVE })
        assertNotNull("A block should not erase the independently identified departure", blocked)
        assertEquals("Azumarill", blocked!!.faint.speciesName)
        assertEquals(burst.monotonicTimeNanos, blocked.faint.recordedAtNanos)
        assertNull(blocked.credit)
    }

    @Test fun `retained cue cannot qualify a living substitution or a surrender`() {
        val archive = archive()
        val burst = archive.articles.single { it.articleId == BURST }
        val reading = reading(archive)
        assertNull(ReplayRetainedDeparture.inspect(burst) { _, _ -> 0xffffffff.toInt() })
        val evidence = ReplayRetainedSliverEvidence(visualDepartures = listOf(reading))
        val controls = listOf(
            burst.copy(articleId = "control-living-replacement",
                sourceId = "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS",
                monotonicTimeNanos = burst.monotonicTimeNanos!! + 200_000_000L,
                payload = ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Quagsire", 195)),
            burst.copy(articleId = "control-surrender",
                sourceId = "ANNOUNCEMENT_WITNESS",
                monotonicTimeNanos = burst.monotonicTimeNanos!! + 200_000_000L,
                payload = ArchivedRawText("Surrender?")),
        )
        val check = listOf(archive to ReplayRetainedSliverEvidence(), archive to
            ReplayRetainedSliverEvidence(visualDepartures = listOf(reading.copy(sha256 = "wrong hash")))) +
            controls.map { archive.copy(articles = archive.articles + it) to evidence }
        for ((fixture, readings) in check) {
            val model = MatchReplayModel(fixture, retainedSliverEvidence = readings)
            assertTrue(model.finishingAttributions.none { it.basis == ReplayRetainedDeparture.BASIS })
            assertTrue(model.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT &&
                BURST in it.sourceArticleIds && it.side == "PLAYER" })
        }
    }
    @Test fun `Bulldoze and Mud Bomb each animate a player shield and leave none for Moonblast`() {
        val archive = archive()
        fun at(id: String) = archive.articles.single { it.articleId == id }.monotonicTimeNanos!!
        val bulldoze = at("16287f05-3f4c-4d3f-adcd-b26dded0fbb5")
        val mudBomb = at("7bc6de42-d7e4-4cfb-b4df-30972035375a")
        val moonblast = at(MOVE)
        val strips = ReplayShieldPanel.candidates(archive.articles)
        val firstPanel = strips.single { it.articleId == "16d8e120-cf5e-3f55-8525-c27f641a233a" }
        val panel = strips.single { it.articleId == "718a2deb-2bab-3bd5-afd5-77a41b773156" }
        fun verifyPanel(row: com.example.overdex.battle.archive.ArchivedRealityArticle): ReplayShieldPanelReading {
            val crop = row.payload as ArchivedCropCaptured
            val png = ZipFile(original()).use { zip ->
                val bytes = zip.getInputStream(zip.getEntry(crop.artifactPath)).use { it.readBytes() }
                assertEquals(crop.sha256, ReplayRetainedAudioRecovery.sha(bytes))
                ImageIO.read(bytes.inputStream())
            }
            return requireNotNull(ReplayShieldPanel.inspect(row, png::getRGB))
        }
        val firstPixels = verifyPanel(firstPanel)
        val pixels = verifyPanel(panel)
        assertNull(ReplayShieldPanel.inspect(panel) { _, _ -> 0xfff371f9.toInt() })
        val before = MatchArchiveSerializer.serialize(archive)
        val model = MatchReplayModel(archive, shieldPanelReadings = listOf(pixels, pixels))
        fun shieldAtSomePoint(from: Long) = (0..30).any {
            model.sceneAt(from + it * 100_000_000L).protectShield?.defendingSide == "PLAYER"
        }
        assertTrue("Bulldoze shield animation from the count drop", shieldAtSomePoint(bulldoze))
        val both = MatchReplayModel(
            archive,
            retainedSliverEvidence = ReplayRetainedSliverEvidence(visualDepartures = listOf(reading(archive))),
            shieldPanelReadings = listOf(firstPixels, pixels),
        )
        val countOnly = ReplayResourceTrack(archive.articles, "PLAYER")
        for (at in listOf(bulldoze, mudBomb, moonblast)) {
            assertEquals(countOnly.stateAt(at).shields, both.sceneAt(at).playerResources.shields)
        }
        assertFalse(both.sceneAt(moonblast).player!!.isFainted)
        val departure = at(BURST)
        assertTrue(both.sceneAt(departure).player!!.isFainted)
        val faint = both.eventMarkers.single {
            it.kind == ReplayEventMarkerKind.FAINT && it.side == "PLAYER" && "Azumarill" in it.label
        }
        assertTrue(faint.sourceAtNanos in (moonblast + 1)..departure)
        assertTrue(BURST in faint.sourceArticleIds)
        val credit = requireNotNull(faint.finishingAttribution)
        assertEquals("Clefable", credit.attackerSpeciesName)
        assertEquals("Azumarill", credit.recipientSpeciesName)
        assertEquals("Moonblast", credit.moveName)
        assertEquals(moonblast, credit.moveSourceAtNanos)
        assertEquals(ReplayEventMarkers.shields(archive.articles).filter { it.side == "PLAYER" },
            both.eventMarkers.filter { it.side == "PLAYER" && it.kind == ReplayEventMarkerKind.SHIELD })
        assertTrue("Mud Bomb shield animation", shieldAtSomePoint(mudBomb))
        assertEquals(1, model.sceneAt(panel.monotonicTimeNanos!! - 1).playerResources.shields)
        assertEquals(countOnly.stateAt(mudBomb).shields, model.sceneAt(mudBomb).playerResources.shields)
        assertEquals(countOnly.stateAt(moonblast).shields, model.sceneAt(moonblast).playerResources.shields)
        assertFalse("Moonblast should not animate a shield", shieldAtSomePoint(moonblast))
        assertEquals(ReplayEventMarkers.shields(archive.articles).filter { it.side == "PLAYER" },
            model.eventMarkers.filter { it.side == "PLAYER" && it.kind == ReplayEventMarkerKind.SHIELD })
        assertEquals(1, MatchReplayModel(archive, shieldPanelReadings = listOf(pixels.copy(sha256 = "wrong")))
            .sceneAt(moonblast).playerResources.shields)
        assertEquals(before, MatchArchiveSerializer.serialize(archive))
    }
}
