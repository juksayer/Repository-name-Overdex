package com.example.overdex.battle.replay

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.data.PokemonRepository
import com.example.overdex.data.local.PokedexDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordedGalladeShieldExchangeTest {
    @Test fun shieldClosesBeforeAcidAndConfusionFinishesCradily() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.filesDir, "match_archives/2026-11-21_09-47-01_208903de-c46e-4455-81d5-db879de553b1.odxmatch.zip")
        assumeTrue(source.isFile)
        val original = "ea2d0c9bf64e2de087a89481afbe2663a8399a06d75676fd4c5ef0b81944ee32"
        assertEquals(original, ReplayRetainedAudioRecovery.sha(source.readBytes()))
        val archive = source.inputStream().use(MatchArchivePackageReader::read)
        val repo = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(), LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repo::getPokemonByName, repo::getAllSpeciesNames)
        val prepared = requireNotNull(prepareReplay(context, archive, Uri.fromFile(source), lookup, {},
            openSavedRevision = { source.inputStream() }).replay)
        val model = prepared.model
        val go = model.matchStartNanos!!
        val evidence = prepared.reviewEvidence
        val events = model.eventMarkers.filter { it.atNanos-go in 24_000_000_000L..44_000_000_000L }
        android.util.Log.i("SHIELD_REVIEW", "banners=${evidence.endingReview.announcements} moves=${events.map { Triple(it.atNanos-go,it.side,it.label) }} sounds=${evidence.audio.mixedCandidates.map { it.moveName to (it.estimatedOnsetNanos-go) }}")
        val banner = evidence.endingReview.announcements.single { it.text == "Cradily used Grass Knot!" && it.blockedCropId != null }
        val block = archive.articles.single { it.articleId == banner.blockedCropId }.monotonicTimeNanos!!
        assertEquals(33.382,(block-go)/1e9,.002)
        val charge = events.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && it.label.contains("Grass Knot") }
        assertEquals("OPPONENT", charge.side)
        assertNull(model.sceneAt(block+1).chargeFocus)
        assertTrue(model.sceneAt(block+1).decisionTimer?.reason != "SHIELD?")
        assertTrue(model.sceneAt(block+1).chargedMoveActions.none { it.moveName == "Grass Knot" })
        val hits = events.filter { it.side == "OPPONENT" && it.kind == ReplayEventMarkerKind.FAST_MOVE &&
            it.atNanos-go in 34_000_000_000L..36_000_000_000L }
        assertEquals(2,hits.size)
        for ((marker, expected) in hits.zip(listOf(34.545,35.655))) {
            assertTrue(marker.label.contains("Acid"))
            val action = model.sceneAt(marker.atNanos).fastMoveActions.single { it.side == "OPPONENT" && it.impactAtNanos == marker.atNanos }
            assertTrue(action.damageObservationTimesNanos.any { kotlin.math.abs((it-go)/1e9-expected) < .002 })
            assertTrue(model.sceneAt(marker.atNanos).playerHp!!.filledFraction!! < model.sceneAt(marker.atNanos-1).playerHp!!.filledFraction!!)
        }
        val faint = events.single { it.kind == ReplayEventMarkerKind.FAINT && it.label.contains("Cradily") }
        val credit = faint.finishingAttribution as? ReplayFinishingFastAssociation
        assertNotNull(faint.label, credit)
        assertEquals(36.058,(faint.atNanos-go)/1e9,.002)
        assertTrue(faint.faintTiming is ReplayFaintTiming.Cry)
        assertEquals("Confusion",credit!!.moveName)
        assertEquals("Gallade",credit.attackerSpeciesName)
        assertEquals("Cradily",credit.recipientSpeciesName)
        val landing = model.sceneAt(credit.landingAtNanos)
        assertEquals(1f,landing.fastMoveActions.single { it.finishingAssociation == credit }.progress,.001f)
        assertTrue(model.sceneAt(faint.atNanos).opponent?.isFainted == true)
        model.sceneAt(go)
        assertEquals(landing,model.sceneAt(credit.landingAtNanos))
        assertEquals(original, ReplayRetainedAudioRecovery.sha(source.readBytes()))
    }
}
