package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import javax.imageio.ImageIO

/** The copied video strips are controls, never additions to the original match. */
class RecordedGreninjaShieldPanelOnsetTest {
    @Test fun `retained panel reaches the defender at the sampled time independently of the count`() {
        val sample = System.getenv("OVERDEX_GRENINJA_PANEL_STRIPS")
        val match = System.getenv("OVERDEX_GRENINJA_PANEL_ARCHIVE")
        assumeTrue("Requires paired December 11 archive and video crop controls", sample != null && match != null)
        val file = File(requireNotNull(match))
        val originalSha = "8d9843ca4666a48e8a7fb4a840190f142e9d8551dcc1c74207f8552dee192f3b"
        assertEquals(originalSha, ReplayRetainedAudioRecovery.sha(file.readBytes()))
        val archive = ZipFile(file).use { zip ->
            val row = zip.getEntry("timeline.json")
            MatchArchiveSerializer.deserialize(zip.getInputStream(row).bufferedReader().use { it.readText() })
        }
        val named = archive.articles.filter { (it.payload as? ArchivedChargedMoveEnergySpent)?.let { move ->
            move.side == "OPPONENT" && move.speciesName == "Greninja" && move.moveName == "Night Slash"
        } == true }.sortedBy { it.monotonicTimeNanos }
        val release = named.first()
        val releaseAt = requireNotNull(release.monotonicTimeNanos)
        // Test time deliberately offset farther than the previous 2.5 s window.
        // Actual video PTS is not imported as an Overdex source clock.
        val at = releaseAt - 3_800_000_000L
        val template = archive.articles.single { it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" &&
            it.monotonicTimeNanos == releaseAt }
        fun crop(name: String): Pair<ArchivedRealityArticle, ReplayShieldPanelReading?> {
            val data = File(requireNotNull(sample), "$name.png").readBytes()
            val sha = ReplayRetainedAudioRecovery.sha(data)
            val pixels = ImageIO.read(data.inputStream())
            val row = template.copy(articleId = "test-control-$name", monotonicTimeNanos = at, predecessorIds = emptyList(),
                evidenceReferences = emptyList(), payload = (template.payload as ArchivedCropCaptured).copy(
                    artifactPath = "artifacts/crops/sha256/$sha.png", sha256 = sha, byteCount = data.size.toLong()))
            return row to ReplayShieldPanel.inspect(row, pixels::getRGB)
        }
        assertNull("Choice without panel", crop("67.5").second)
        assertNull("Unshielded control", crop("92").second)
        val (row, picked) = listOf("69", "70", "71").map(::crop).first { it.second != null }
        val reading = requireNotNull(picked)
        val before = MatchReplayModel(archive)
        val compact = MatchArchiveArticleSelector.select(archive.articles + row, MatchArchiveExportMode.COMPACT_CITED_EVIDENCE)
        assertTrue(row in compact)
        val test = archive.copy(articles = compact)
        val after = MatchReplayModel(test, shieldPanelReadings = listOf(reading))
        assertNull(before.sceneAt(at).protectShield)
        assertNull(after.sceneAt(at - 1).protectShield)
        assertEquals("Gourgeist", after.sceneAt(at).player?.speciesName)
        assertEquals("PLAYER", after.sceneAt(at).protectShield?.defendingSide)
        assertTrue("Shield remains in the exchange at impact", (0..30).any { step ->
            after.sceneAt(releaseAt + step * 100_000_000L).protectShield?.let {
                it.defendingSide == "PLAYER" && it.nanosSinceImpact in 0L..200_000_000L
            } == true
        })
        after.sceneAt(releaseAt + 5_000_000_000L)
        assertEquals("PLAYER", after.sceneAt(at).protectShield?.defendingSide)
        assertEquals(before.sceneAt(at).playerResources.shields, after.sceneAt(at).playerResources.shields)
        assertNull(MatchReplayModel(test, shieldPanelReadings = listOf(reading.copy(sha256 = "invalid")))
            .sceneAt(at).protectShield)
        val interrupted = release.copy(articleId = "test-control-stop", monotonicTimeNanos = at + 1,
            payload = ArchivedObservationSessionStoppedByUser)
        assertNull(MatchReplayModel(test.copy(articles = compact + interrupted), shieldPanelReadings = listOf(reading))
            .sceneAt(at).protectShield)
        assertEquals(originalSha, ReplayRetainedAudioRecovery.sha(file.readBytes()))
    }
}
