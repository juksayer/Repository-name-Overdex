package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedFinishingHitCredited
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.MatchArchivePackageReader
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedStalledReceivingChargeTest {
    @Test fun `the first Aerial Ace spends one shield and the second alone lands on Camerupt`() {
        val trial = File("/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs")
        val archiveFile = File(System.getenv("OVERDEX_DEC05_TURTONATOR_ARCHIVE")
            ?: File(trial, "final-copy/2026-12-05_16-33-25_e38f4bb1-3f33-47f0-97c5-cff3820c06a4.odxmatch.zip").path)
        val recording = File(System.getenv("OVERDEX_DEC05_TURTONATOR_RECORDING") ?: File(trial, "match-retry.mp4").path)
        val proofFile = File(System.getenv("OVERDEX_DEC05_STALLED_CHARGE_FRAGMENT")
            ?: "/mnt/overdex-backup/archives/replay-dec05-stalled-aerial-aces-20261211/camera-residual/restored-terminal-rail-fragment.json")
        assumeTrue("The original recording, archive and stalled charge review are required",
            archiveFile.isFile && recording.isFile && proofFile.isFile)
        val digest = MessageDigest.getInstance("SHA-256")
        recording.forEachBlock { bytes, size -> digest.update(bytes, 0, size) }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        val archive = archiveFile.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val review = Json.decodeFromString<ReplayStalledReceivingChargeReview>(proofFile.readText())
        val start = 9_374_490_646_789L
        val end = 9_511_332_218_797L
        fun at(pts: Long) = start + pts - 55_131_745_000L
        val result = requireNotNull(review.resolve(archive, start, end, sha, ::at))
        val art = requireNotNull(result.shieldArtwork)
        assertEquals("Jumpluff", result.attacker)
        assertEquals("Aerial Ace", result.move)
        assertEquals("Camerupt", result.defender)
        assertEquals(review.first.useArticleId, result.firstUseArticleId)
        assertEquals(review.second.useArticleId, result.secondUseArticleId)
        assertEquals("ccd56c7e-a06f-4ad6-9e0d-e394697bc137", result.firstBannerArticleId)
        assertEquals("7d544b9f-0b6c-453f-8bcf-fd63f83300b9", result.secondBannerArticleId)
        assertEquals(1, result.shieldChoiceCount)
        assertEquals(0, result.shieldRemainingAfterSpend)
        assertEquals((at(173_464_566_667L) + 1)..at(173_557_811_111L), result.firstSpendRangeNanos)
        assertEquals((at(184_775_166_667L) + 1)..at(184_835_155_556L), result.secondImpactRangeNanos)
        assertEquals(at(178_267_733_333L) until at(184_094_088_889L), result.waitFrames)
        assertEquals(at(172_998_477_778L) until at(173_237_933_333L), result.firstEffectFrames)
        assertEquals(at(173_237_933_333L), result.farHpConcealedFromNanos)
        assertEquals(at(185_210_222_222L), result.wideCameraAtNanos)
        assertEquals(at(172_998_477_778L) until result.wideCameraAtNanos, result.opponentBodyOutOfFrame)
        assertEquals(9_504_494_526_643L, result.crySourceAtNanos)
        assertEquals(9_504_508_794_950L, result.faintSourceAtNanos)
        assertEquals(at(186_038_444_444L), result.faintStartAtNanos)
        assertEquals(at(186_580_277_778L), result.faintClearAtNanos)
        assertEquals(review.creditArticleId, result.creditArticleId)
        assertTrue(result.sourceArticleIds.containsAll(review.shieldCropArticleIds + review.cryArticleId))

        val duringWait = requireNotNull(result.playerHpAt(at(179_760_588_889L)))
        assertTrue(duringWait.filledFraction!! > .40f)
        assertEquals("YELLOW", duringWait.reviewedFillColor)
        assertNull(duringWait.damageTrailFraction)
        val terminal = requireNotNull(result.playerHpAt(result.secondImpactAtNanos))
        assertEquals(0f, terminal.filledFraction!!, .0001f)
        assertEquals(130f / 298f, terminal.damageTrailFraction!!, .0001f)
        assertNotNull("The spent first shield's artwork is still in frame at the second impact", art.shieldAt(result.secondImpactAtNanos))
        val restoredRailFrames = setOf(184_979_933_333L, 185_013_200_000L)
        for (pts in restoredRailFrames) {
            val sample = review.nearHp.single { it.videoNanos == pts }
            assertEquals(sample.placement, result.playerHpPlacementAt(at(pts)))
            assertEquals(215f / 1072f, sample.placement.centerX, .0001f)
            assertEquals(310f / 1072f, sample.placement.width, .0001f)
            val rail = requireNotNull(result.playerHpAt(at(pts)))
            assertEquals(0f, rail.filledFraction!!, .0001f)
            assertEquals(114f / 304f, rail.damageTrailFraction!!, .0001f)
            assertEquals("ORANGE", rail.reviewedFillColor)
        }
        assertEquals(114f / 302f, result.playerHpAt(at(185_046_344_444L))?.damageTrailFraction ?: -1f, .0001f)
        assertEquals(113f / 304f, result.playerHpAt(at(185_083_555_556L))?.damageTrailFraction ?: -1f, .0001f)
        assertNull(result.playerHpAt(at(185_172_944_444L)))
        assertEquals(114f / 304f, result.playerHpAt(at(185_000_000_000L))?.damageTrailFraction ?: -1f, .0001f)

        val railGap = ReplayReceivingChargeVisualReview.OutOfFrame(184_979_933_333L, 185_046_344_444L)
        val unavailableRail = review.copy(playerHpOutOfFrame = railGap,
            nearHp = review.nearHp.filterNot { it.videoNanos in restoredRailFrames })
        val withGap = requireNotNull(unavailableRail.resolve(archive, start, end, sha, ::at))
        assertNull(withGap.playerHpAt(at(185_013_200_000L)))
        assertNotNull(withGap.playerHpAt(at(185_046_344_444L)))

        assertNull(review.resolve(archive, start, end, null, ::at))
        assertNull(review.resolve(archive, start, end, sha.reversed(), ::at))
        assertNull(review.resolve(archive.copy(mediaIncluded = false), start, end, sha, ::at))
        val controls = listOf(
            review.copy(second = review.first),
            review.copy(second = review.second.copy(repeatBannerArticleId = review.first.repeatBannerArticleId)),
            review.copy(creditArticleId = review.faintArticleId),
            review.copy(cryArticleId = review.faintArticleId),
            review.copy(shieldCropArticleIds = review.shieldCropArticleIds.take(2)),
            review.copy(shieldRemainingAfterSpend = 1),
            review.copy(playerHpOutOfFrame = railGap),
            review.copy(nearHp = review.nearHp.map {
                if (it.videoNanos in restoredRailFrames) it.copy(placement = it.placement.copy(centerX = 0f)) else it
            }),
            review.copy(nearHp = review.nearHp.map {
                if (it.videoNanos == review.phases.secondImpact) it.copy(liveColumns = 1) else it
            }),
        )
        controls.forEach { assertNull(it.resolve(archive, start, end, sha, ::at)) }
        assertNull(review.resolve(archive.copy(articles = archive.articles.filter { it.articleId != review.cryArticleId }),
            start, end, sha, ::at))
        val incorrectCredit = archive.copy(articles = archive.articles.map { row ->
            if (row.articleId != review.creditArticleId) row else
                row.copy(payload = (row.payload as ArchivedFinishingHitCredited).copy(moveArticleId = result.firstUseArticleId))
        })
        assertNull(review.resolve(incorrectCredit, start, end, sha, ::at))
        val incorrectSecondMove = archive.copy(articles = archive.articles.map { row ->
            if (row.articleId != result.secondBannerArticleId) row else
                row.copy(payload = (row.payload as ArchivedRawText).copy(value = "Jumpluff used Energy Ball!"))
        })
        assertNull(review.resolve(incorrectSecondMove, start, end, sha, ::at))
    }
}
