package com.example.overdex.battle.replay

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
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

class RecordedPlayerConcessionTest {
    @Test fun sneaselAttackSurvivesPlayerConcessionWithoutKoCredit() = runBlocking<Unit> {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.filesDir, "match_archives").listFiles()?.singleOrNull { "6c83b23e" in it.name }
        assumeTrue(file != null)
        val input = requireNotNull(file)
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val repo = PokemonRepository(PokedexDatabase.getDatabase(ctx).pokemonDao(), LocalSpriteProvider(ctx.assets), GameMasterLoader(ctx))
        val lookup = ReplayReferenceLookup.fromRepository(repo::getPokemonByName, repo::getAllSpeciesNames)
        val replay = requireNotNull(prepareReplay(ctx, archive, Uri.fromFile(input), lookup, {}, openSavedRevision = input::inputStream).replay)
        val model = replay.model
        val go = requireNotNull(model.matchStartNanos)
        val end = requireNotNull(model.matchEndNanos)
        fun seconds(at: Long) = (at - go) / 1e9
        val markers = model.eventMarkers
        assertEquals(27.968, seconds(end), .001)
        assertNull(model.sceneAt(end - 1L).outcome)
        assertEquals("LOSS", model.sceneAt(end).outcome)
        val exit = markers.single { it.kind == ReplayEventMarkerKind.CONCESSION }
        assertEquals("Loss by concession · Inferred", exit.label)
        assertEquals("PLAYER", exit.side)
        assertEquals(end, exit.atNanos)
        assertEquals(6, exit.sourceArticleIds.distinct().size)
        assertTrue(exit.sourceArticleIds.all { id -> archive.articles.any { it.articleId == id } })
        assertTrue(model.sceneAt(end).inferredPlayerConcession)
        assertFalse(model.sceneAt(end - 1).inferredPlayerConcession)
        assertTrue(model.finishingAttributions.isEmpty())
        assertTrue(markers.none { it.kind == ReplayEventMarkerKind.FAINT || it.finishingAttribution != null })
        val foulPlay = markers.single { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && it.side == "OPPONENT" && "Foul Play" in it.label }
        val strike = model.sceneAt(foulPlay.atNanos)
        assertEquals("Sneasel", strike.opponent?.speciesName)
        assertTrue(strike.chargedMoveActions.any { it.side == "OPPONENT" && it.moveName == "Foul Play" && it.finishingAssociation == null })
        val tick = archive.articles.single { it.articleId == "47918ce7-bd8c-4ab6-98ad-ec66d1dd6ac2" }
        val damage = tick.payload as ArchivedActiveHpBarDamageTickMeasured
        assertEquals("PLAYER", damage.damagedSide)
        assertEquals(.142857f, damage.afterFraction, .000001f)
        val lastAttack = markers.last { it.kind in setOf(ReplayEventMarkerKind.CHARGED_MOVE, ReplayEventMarkerKind.FAST_MOVE) }
        assertEquals(tick.monotonicTimeNanos, lastAttack.atNanos)
        assertEquals("OPPONENT", lastAttack.side)
        val landing = model.sceneAt(lastAttack.atNanos)
        val jab = landing.fastMoveActions.single { it.side == "OPPONENT" }
        assertEquals("Poison Jab", jab.moveName)
        assertEquals(1f, jab.progress, 0f)
        assertNull(jab.finishingAssociation)
        assertTrue(tick.articleId in jab.sourceArticleIds)
        model.sceneAt(end)
        assertEquals(strike, model.sceneAt(foulPlay.atNanos))
        assertEquals(landing, model.sceneAt(lastAttack.atNanos))
    }
}
