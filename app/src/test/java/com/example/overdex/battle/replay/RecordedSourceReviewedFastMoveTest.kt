package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.MatchArchivePackageReader
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedSourceReviewedFastMoveTest {
    @Test fun `the reviewed Incinerate keeps visual and raw clocks and cannot borrow the opposite side pulse`() {
        val source = File(System.getenv("OVERDEX_DEC05_TURTONATOR_ARCHIVE")
            ?: "/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs/final-copy/" +
                "2026-12-05_16-33-25_e38f4bb1-3f33-47f0-97c5-cff3820c06a4.odxmatch.zip")
        val review = File(System.getenv("OVERDEX_DEC05_FAST_USE_FRAGMENT")
            ?: "/mnt/overdex-backup/archives/replay-dec05-jumpluff-first-hit-20261211/source-reviewed-fast-move-fragment.json")
        assumeTrue("The original December 5 archive and independent first-hit review are required", source.isFile && review.isFile)
        val archive = source.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val fixture = Json.decodeFromString<ReplaySourceReviewedFastMoveUse>(review.readText())
        val start = 9_374_490_646_789L
        val end = 9_511_332_218_797L
        fun at(videoNanos: Long) = start + videoNanos - 55_131_745_000L
        val resolved = requireNotNull(fixture.resolve(archive, start, end, ::at))
        assertEquals("PLAYER", resolved.side)
        assertEquals("Camerupt", resolved.attacker)
        assertEquals("Incinerate", resolved.move)
        assertEquals("Jumpluff", resolved.recipient)
        assertEquals(at(161_176_000_000L)..at(161_178_500_000L), resolved.onsetRangeNanos)
        assertEquals(at(161_058_300_000L), resolved.firstFireAtNanos)
        assertEquals(at(161_239_600_000L), resolved.fireContactAtNanos)
        assertEquals((at(162_164_177_778L) + 1)..at(162_286_377_778L), resolved.impactRangeNanos)
        assertEquals(at(162_796_811_111L), resolved.fireClearAtNanos)
        assertEquals(9_481_864_709_795L, resolved.archiveHpAtNanos)
        assertEquals(9_482_844_191_718L, resolved.archiveSettledHpAtNanos)
        assertEquals(200f / 302f, resolved.afterFraction, .0001f)
        assertEquals(53f / 302f, resolved.orangeFraction, .0001f)
        assertEquals(9, resolved.hp.frames.size)
        assertNull(resolved.hp.frames.last().hp.damageTrailFraction)
        assertFalse("The stale incoming use and PLAYER pulse are independent", resolved.sourceArticleIds.any {
            it == OPPOSITE_USE || it == OPPOSITE_PULSE
        })

        val wrongSideArchive = archive.copy(articles = archive.articles.map {
            if (it.articleId != fixture.impactProfileArticleId) it
            else it.copy(payload = (it.payload as ArchivedCompleteHpBarObserved).copy(side = "PLAYER"))
        })
        assertNull(fixture.resolve(wrongSideArchive, start, end, ::at))
        val controls = listOf(
            fixture.copy(impactProfileArticleId = OPPOSITE_USE),
            fixture.copy(impactReadingArticleId = OPPOSITE_PULSE),
            fixture.copy(audioFragments = fixture.audioFragments.mapIndexed { index, fragment ->
                if (index != 2) fragment else fragment.copy(videoAtNanos = fragment.videoAtNanos + 350_000_000L)
            }),
            fixture.copy(hpTrail = fixture.hpTrail.mapIndexed { index, frame ->
                if (index != 6) frame else frame.copy(orangeColumns = 50)
            }),
        )
        for (changed in controls) assertNull(changed.resolve(archive, start, end, ::at))
    }

    @Test fun `the next Incinerate requires the original recording and holds confirmed orange through Aerial Ace`() {
        val trial = File("/mnt/overdex-backup/archives/moondrop-live-hp-trial-20261205.OvFvUs")
        val source = File(System.getenv("OVERDEX_DEC05_TURTONATOR_ARCHIVE")
            ?: File(trial, "final-copy/2026-12-05_16-33-25_e38f4bb1-3f33-47f0-97c5-cff3820c06a4.odxmatch.zip").path)
        val recording = File(System.getenv("OVERDEX_DEC05_TURTONATOR_RECORDING") ?: File(trial, "match-retry.mp4").path)
        val review = File(System.getenv("OVERDEX_DEC05_SECOND_FAST_USE_FRAGMENT")
            ?: "/mnt/overdex-backup/archives/replay-dec05-second-jumpluff-hit-20261211/source-reviewed-fast-move-fragment.json")
        assumeTrue("The December 5 original archive, recording and second-hit review are required",
            source.isFile && recording.isFile && review.isFile)
        val archive = source.inputStream().use {
            MatchArchivePackageReader.read(it, artifactPolicy = MatchArchivePackageReader.ArtifactPolicy.REFERENCES_ONLY)
        }
        val digest = MessageDigest.getInstance("SHA-256")
        recording.forEachBlock { bytes, size -> digest.update(bytes, 0, size) }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        val fixture = Json.decodeFromString<ReplaySourceReviewedFastMoveUse>(review.readText())
        val held = requireNotNull(fixture.heldTrail)
        assertEquals(sha, fixture.videoOnlyOnset?.recordingSha256)
        val start = 9_374_490_646_789L
        val end = 9_511_332_218_797L
        fun at(videoNanos: Long) = start + videoNanos - 55_131_745_000L
        val resolved = requireNotNull(fixture.resolve(archive, start, end, sha, ::at))
        assertEquals("Camerupt", resolved.attacker)
        assertEquals("Incinerate", resolved.move)
        assertEquals("Jumpluff", resolved.recipient)
        assertEquals(at(163_458_500_000L)..at(163_461_000_000L), resolved.onsetRangeNanos)
        assertEquals((at(164_470_022_222L) + 1)..at(164_516_266_667L), resolved.impactRangeNanos)
        assertEquals(setOf(9_484_149_087_411L, 9_484_714_737_872L, 9_485_750_231_103L), resolved.sourceTimesNanos)
        assertEquals("ccd56c7e-a06f-4ad6-9e0d-e394697bc137", resolved.heldChargeAnnouncementArticleId)
        assertEquals(at(165_294_355_556L), resolved.heldIncomingCueAtNanos)
        assertEquals(at(167_964_266_667L), resolved.heldShieldChoiceAtNanos)
        assertEquals(1, resolved.heldShieldChoiceCount)
        assertEquals(at(168_802_766_667L), resolved.heldShieldSelectionAtNanos)
        assertEquals(at(172_873_233_333L), resolved.heldChargeReleaseAtNanos)
        assertEquals(at(173_172_633_333L), resolved.heldOrangeThroughAtNanos)
        assertEquals(at(173_237_933_333L), resolved.heldFirstConcealedAtNanos)
        assertEquals(9_485_750_231_103L, resolved.archiveFollowUpHpAtNanos)
        assertEquals(.4920635f, resolved.followUpFraction, .0001f)
        assertEquals(144f / 301f, resolved.afterFraction, .0001f)
        assertEquals(55f / 301f, resolved.orangeFraction, .0001f)
        assertFalse(resolved.hp.frames.drop(1).any { (it.hp.damageTrailFraction ?: 0f) <= 0f })
        assertNull(resolved.archiveSettledHpAtNanos)
        assertNull(resolved.settledFraction)

        assertNull(fixture.resolve(archive, start, end, ::at))
        assertNull(fixture.resolve(archive, start, end, sha.reversed(), ::at))
        assertNull(fixture.resolve(archive.copy(mediaIncluded = false), start, end, sha, ::at))
        val controls = listOf(
            fixture.copy(audioFragments = fixture.audioFragments.take(1)),
            fixture.copy(audioFragments = fixture.audioFragments.map { it.copy(videoCorrelation = .35f) }),
            fixture.copy(audioFragments = fixture.audioFragments.mapIndexed { index, fragment ->
                if (index == 0) fragment else fragment.copy(videoAtNanos = fragment.videoAtNanos + 20_000_000L)
            }),
            fixture.copy(heldTrail = held.copy(baselineProfileArticleId = fixture.impactProfileArticleId)),
            fixture.copy(heldTrail = held.copy(incomingArticleId = held.releaseArticleId)),
            fixture.copy(heldTrail = held.copy(shieldSelectionVideoNanos = held.releaseVideoNanos)),
            fixture.copy(hpTrail = fixture.hpTrail.mapIndexed { index, frame ->
                if (index == 18) frame.copy(liveColumns = 1) else frame
            }),
            fixture.copy(hpTrail = fixture.hpTrail.mapIndexed { index, frame ->
                if (index == 18) frame.copy(orangeColumns = 0) else frame
            }),
        )
        for (changed in controls) assertNull(changed.resolve(archive, start, end, sha, ::at))
        val wrongSide = archive.copy(articles = archive.articles.map { row ->
            if (row.articleId != "3648d78a-3390-486c-909d-e84d38694704") row else
                row.copy(payload = (row.payload as ArchivedChargedMoveEnergySpent).copy(side = "PLAYER"))
        })
        assertNull(fixture.resolve(wrongSide, start, end, sha, ::at))
    }

    private companion object {
        const val OPPOSITE_USE = "5c67bef4-cb42-4dc9-9a3e-5b3069b3ed42"
        const val OPPOSITE_PULSE = "4a4e71fe-3d8c-430a-92a7-8e529c071c0a"
    }
}
