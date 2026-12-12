package com.example.overdex.battle.replay

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.BattleSpeciesDisplay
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

class RecordedAerialAcePairDeviceTest {
    @Test fun preparesBothAttacksFromTheOriginalPixelArchive() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = File(context.cacheDir, "nov22-pixel-1425.zip")
        assumeTrue(input.isFile)
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val repository = PokemonRepository(PokedexDatabase.getDatabase(context).pokemonDao(),
            LocalSpriteProvider(context.assets), GameMasterLoader(context))
        val lookup = ReplayReferenceLookup.fromRepository(repository::getPokemonByName, repository::getAllSpeciesNames)
        val review = requireNotNull(prepareReplay(context, archive, Uri.fromFile(input), lookup, {},
            openSavedRevision = input::inputStream).replay)
        val replay = review.model
        val go = requireNotNull(replay.matchStartNanos)
        fun at(millis: Long) = replay.sceneAt(go + millis * 1_000_000L)
        assertEquals("Jumpluff", at(83_000).opponent?.speciesName)
        val first = at(106_950)
        assertEquals("PLAYER", first.protectShield?.defendingSide)
        val blocked = first.chargedMoveActions.single { it.moveName == "Aerial Ace" }
        assertTrue(blocked.hitsProtectShield)
        assertNull(blocked.finishingAssociation)
        val later = at(121_000)
        assertEquals("Gourgeist", BattleSpeciesDisplay.name(requireNotNull(later.player).speciesName))
        assertEquals("Jumpluff", later.opponent?.speciesName)
        val shadowBall = later.chargedMoveActions.single()
        assertEquals("PLAYER", shadowBall.side)
        assertEquals("Shadow Ball", shadowBall.moveName)
        assertNull(shadowBall.finishingAssociation)
        val names = replay.eventMarkers.filter { it.side == "PLAYER" &&
            it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label }
        assertEquals(listOf(95_758L, 120_372L), names.map { (it.atNanos - go) / 1_000_000L })
        val credit = replay.finishingChargeAssociations.single { it.moveName == "Aerial Ace" }
        assertEquals("Jumpluff", credit.attackerSpeciesName)
        assertEquals("Gourgeist", BattleSpeciesDisplay.name(credit.recipientSpeciesName))
        assertTrue(credit.moveSourceAtNanos - go in 133_000_000_000L..133_010_000_000L)
        assertNull(credit.reception)
        val landed = replay.sceneAt(credit.landingAtNanos).chargedMoveActions.single { it.moveName == "Aerial Ace" }
        assertFalse(landed.hitsProtectShield)
        assertEquals(credit, landed.finishingAssociation)
        assertEquals(true, at(136_000).player?.isFainted)
        assertEquals(1, replay.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT && it.finishingAttribution == credit })
        assertEquals(first, at(106_950))
    }
}
