package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedGravelerDepartureTest {
    @Test fun repeatedAnnouncementAndLastOpponentCryIdentifyTheFinishingExchange() {
        val directory = File(System.getenv("OVERDEX_GRAVELER_ARCHIVE_DIR")
            ?: "/mnt/overdex-backup/archives/2026-11-23-1047")
        val file = directory.listFiles().orEmpty().singleOrNull { it.name.endsWith(".odxmatch.zip") }
        assumeTrue(file != null)
        val archive = file!!.inputStream().use(MatchArchivePackageReader::read)
        val go = archive.articles.first { it.payload is ArchivedMatchStarted }.monotonicTimeNanos!!
        val readings = archive.articles.filter { it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" &&
            it.monotonicTimeNanos!! - go in 159_000_000_000L..160_000_000_000L }
            .map { ReplayEndingAnnouncement(it.articleId, "Jumpluff used Energy Ball!") }
        assertEquals(2, readings.size)
        val loadouts = mapOf("Jumpluff" to listOf(com.example.overdex.model.Move("Energy Ball", com.example.overdex.model.PokemonType.GRASS, 90, 45, false)))
        val preparation = archive.articles.single { it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" &&
            it.monotonicTimeNanos!! - go in 151_800_000_000L..151_850_000_000L }
        val withPreparation = readings + ReplayEndingAnnouncement(preparation.articleId, "Get Ready!")
        val model = MatchReplayModel(archive, chargedMovesBySpeciesName = loadouts, recoveredEndingAnnouncements = withPreparation)
        val finish = model.finishingChargeAssociations.singleOrNull { it.recipientSpeciesName == "Graveler" }
        assertNotNull(model.eventMarkers.takeLast(12).map { it.label }.toString(), finish)
        assertEquals("Jumpluff", finish!!.attackerSpeciesName)
        assertEquals("Energy Ball", finish.moveName)
        assertTrue(finish.moveSourceAtNanos - go in 159_000_000_000L..160_000_000_000L)
        assertNull(finish.reception)
        assertTrue(model.sceneAt(go + 161_500_000_000L).opponent!!.isFainted)
        assertEquals(0f, model.sceneAt(go + 161_500_000_000L).opponentHp!!.filledFraction)
        assertFalse(model.sceneAt(go + 158_000_000_000L).opponent!!.isFainted)
        val late = finish.faintSourceAtNanos - 100_000_000L
        val hp = archive.articles.last { (it.payload as? ArchivedCompleteHpBarObserved)?.let { bar ->
            bar.side == "OPPONENT" && bar.status == "LIVE_COLOR" && bar.liveColumns > 0 } == true }
        val fast = archive.articles.last { (it.payload as? ArchivedFastMoveUseObserved)?.attackingSide == "PLAYER" }
        val badge = archive.articles.last { (it.payload as? ArchivedActivePokemonSpeciesWitnessed)?.side == "OPPONENT" }
        val switched = (badge.payload as ArchivedActivePokemonSpeciesWitnessed).copy(speciesId = 242, speciesName = "Blissey")
        val block = hp.copy(sourceId = "ANNOUNCEMENT_WITNESS", payload = ArchivedRawText("Blocked!"))
        for (contradiction in listOf(hp, fast, block, badge.copy(payload = switched, sourceId = "SPECIES_WITNESS"))) {
            val row = contradiction.copy(articleId = "control", monotonicTimeNanos = late)
            val replay = MatchReplayModel(archive.copy(articles = archive.articles + row),
                chargedMovesBySpeciesName = loadouts, recoveredEndingAnnouncements = withPreparation)
            assertFalse(contradiction.sourceId, replay.finishingChargeAssociations.any { it.recipientSpeciesName == "Graveler" })
        }
        for (control in listOf(readings.take(1), readings.take(1) + readings.first())) {
            assertFalse(MatchReplayModel(archive, chargedMovesBySpeciesName = loadouts, recoveredEndingAnnouncements = control)
                .finishingChargeAssociations.any { it.recipientSpeciesName == "Graveler" })
        }
    }
}
