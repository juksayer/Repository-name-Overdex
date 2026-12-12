package com.example.overdex.battle.replay

import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchEndAttackCredit
import com.example.overdex.battle.archive.MatchEndConcession
import com.example.overdex.battle.archive.MatchEndOpponentEntry
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedConcessionSendInDeviceTest {
    @Test fun savedCropsRecoverTheFinalSendInWithoutGivingItAFalseFaint() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "moondrop-0858-concession.zip")
        assumeTrue("Requires the original 8:58 Moondrop match archive", source.isFile)
        val originalSha = "13c3f988b6a06c383c0081b2bb0c42c90e778216e36d97bc1d1431336da79c43"
        assertEquals(originalSha, ReplayRetainedAudioRecovery.sha(source.readBytes()))
        val saved = source.inputStream().use {
            MatchArchivePackageReader.read(it, null, MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        assertTrue(saved.articles.none {
            (it.payload as? ArchivedActivePokemonSpeciesWitnessed)?.speciesName == "Mimikyu"
        })
        val reviewed = ZipFile(source).use { zip ->
            MatchEndOpponentEntry.review(context, saved) { crop ->
                zip.getEntry(crop.artifactPath)?.let { entry ->
                    zip.getInputStream(entry).use { it.readBytes() }
                }
            }
        }
        assertEquals(saved.articles, reviewed.articles.take(saved.articles.size))
        val entry = reviewed.articles.drop(saved.articles.size).single()
        val species = entry.payload as ArchivedActivePokemonSpeciesWitnessed
        assertEquals("OPPONENT", species.side)
        assertEquals("Mimikyu", species.speciesName)
        assertTrue(entry.evidenceReferences.orEmpty().any { it.startsWith("e75a05a5") })
        assertTrue(entry.evidenceReferences.orEmpty().any { it.startsWith("9f10ce79") })
        val result = saved.articles.single { it.payload is ArchivedMatchEnded }
        val withCredit = MatchEndAttackCredit.review(context, reviewed)
        val withEndReview = ZipFile(source).use { zip ->
            MatchEndConcession.review(withCredit) { crop ->
                zip.getEntry(crop.artifactPath)?.let { entry ->
                    zip.getInputStream(entry).use { it.readBytes() }
                }
            }
        }
        // The trainer confirmed the concession. This save has no fresh HP from
        // Mimikyu, so the automatic rule must leave the cause unresolved.
        assertNull(MatchEndConcession.saved(withEndReview))
        val playback = MatchReplayModel(withEndReview)
        val opponent = requireNotNull(playback.sceneAt(requireNotNull(result.monotonicTimeNanos)).opponent)
        assertEquals("Mimikyu", opponent.speciesName)
        assertFalse(opponent.isFainted)
        val middle = playback.finishingAttributions.single { it.recipientSpeciesName == "Dedenne" }
        assertEquals("Camerupt", middle.attackerSpeciesName)
        assertEquals("Incinerate", middle.moveName)
        assertTrue(playback.finishingAttributions.none { it.recipientSpeciesName == "Mimikyu" })
        assertEquals(originalSha, ReplayRetainedAudioRecovery.sha(source.readBytes()))
    }
}
