package com.example.overdex.battle.replay

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Optional real archives; fixtures stay out of the checkout. */
@RunWith(AndroidJUnit4::class)
class RecordedMoondropShieldImpactTest {
    @Test fun lateAndMissingCountsKeepTheShieldOnTheImpact() = runBlocking {
        verify("19-00-23", listOf(Charge(31, "Seed Bomb", null), Charge(46, "Seed Bomb", "OPPONENT"),
            Charge(130, "Dragon Pulse", null), Charge(190, "Overheat", "PLAYER")))
    }

    @Test fun disguiseDoesNotSpendAThirdShield() = runBlocking {
        verify("19-09-23", listOf(Charge(117, "Brutal Swing", null),
            Charge(159, "Brutal Swing", "OPPONENT"), Charge(173, "Brutal Swing", "OPPONENT")))
    }

    @Test fun allThreeWitnessedShieldsAnimateWithoutTreatingTheConcessionAsOne() = runBlocking {
        verify("19-13-15", listOf(Charge(26, "Brutal Swing", "OPPONENT"), Charge(40, "Foul Play", null),
            Charge(64, "Foul Play", "PLAYER"), Charge(80, "Rock Tomb", "OPPONENT"), Charge(94, "Rock Tomb", null)))
    }

    private data class Charge(val at: Long, val move: String, val shield: String?)

    private suspend fun verify(key: String, expected: List<Charge>) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "shield-impact-$key.zip")
        assumeTrue(file.isFile)
        val archive = file.inputStream().use(MatchArchivePackageReader::read)
        val review = ReplayEndingAnnouncements.read(archive, file::inputStream, onIncomplete = {}, onTextUnavailable = {})
        val model = MatchReplayModel(archive, recoveredEndingAnnouncements = review.announcements,
            shieldPanelReadings = review.shieldPanels, shieldImpactReadings = review.shieldImpacts)
        val go = requireNotNull(model.matchStartNanos)
        Log.i("SHIELD_FIXTURE", "$key readings=${review.shieldImpacts.map { it.cropId.take(8) to it.visiblePanel }}")
        for (charge in expected) {
            val scenes = (0..100).map { model.sceneAt(go + charge.at * 1_000_000_000L + it * 50_000_000L) }
            val relevant = scenes.filter { scene ->
                scene.chargedMoveActions.any { it.moveName == charge.move &&
                    it.startedAtNanos - go in charge.at * 1_000_000_000L..(charge.at + 1) * 1_000_000_000L }
            }
            assertTrue("$key ${charge.move} at ${charge.at}: charge not drawn", relevant.isNotEmpty())
            assertEquals("$key ${charge.move} at ${charge.at}", charge.shield != null, relevant.any { scene ->
                scene.chargedMoveActions.any { it.moveName == charge.move && it.hitsProtectShield }
            })
            if (charge.shield != null) assertTrue("$key ${charge.move}: no shield on ${charge.shield}",
                relevant.any { it.protectShield?.defendingSide == charge.shield })
        }
    }
}
