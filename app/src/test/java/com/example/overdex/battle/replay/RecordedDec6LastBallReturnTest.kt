package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class RecordedDec6LastBallReturnTest {
    private fun archive(): MatchArchive {
        val source = System.getenv("OVERDEX_DEC06_SHIELD_GAPS")?.let(::File)
        assumeTrue(source?.isFile == true)
        return source!!.inputStream().use { MatchArchivePackageReader.read(it) }
            .also { assertEquals("789220be-4058-42b5-85fa-f655127220c0", it.matchId) }
    }

    private fun MatchArchive.row(id: String) = articles.single { it.articleId.startsWith(id) }

    @Test fun restoresOneNamedLossAndReturningOpponent() {
        val a = archive()
        val projection = ReplayTeamLossProjection(a)
        val found = requireNotNull(projection.recoveredOpponentIdentity)
        assertEquals("Hakamo-o", found.speciesName)
        assertEquals(a.row("cebe9674").monotonicTimeNanos, found.atNanos)
        for (id in listOf("cebe9674", "1910030c", "0ff19d8c", "42c978eb")) {
            assertTrue(a.row(id).articleId in found.evidenceArticleIds)
        }
        val m = MatchReplayModel(a)
        val loss = m.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Mimikyu" in it.label }
        assertTrue(a.row("1910030c").articleId in loss.sourceArticleIds)
        val go = requireNotNull(m.matchStartNanos)
        fun scene(ms: Long) = m.sceneAt(go + ms * 1_000_000L)
        assertEquals("Hakamo-o", scene(157_000).opponent?.speciesName)
        assertEquals("Hakamo-o", scene(164_200).opponent?.speciesName)
        assertEquals(1, scene(157_000).opponentResources.pokeBalls)
        assertFalse(a.articles.any { it.sourceId == ReplayLastBallReturn.SOURCE })
    }

    @Test fun losingTheTypeChangeCountOrIndependentCryWithholdsThisReturn() {
        val a = archive()
        for (prefix in listOf("2d1981a3", "1910030c", "0ff19d8c", "42c978eb")) {
            val only = a.row(prefix)
            val projection = ReplayTeamLossProjection(a.copy(articles = a.articles.filterNot { it === only }))
            assertNull(prefix, projection.recoveredOpponentIdentity)
        }
    }

    @Test fun freshOutgoingBadgeWithLiveHpVetoesTheFallback() {
        val a = archive()
        val original = a.row("d8aa0ab3")
        val crop = a.row("832fbbac")
        val hp = a.row("34112241")
        val t = requireNotNull(a.row("1910030c").monotonicTimeNanos) + 300_000_000L
        val liveCrop = crop.copy(articleId = "test-fresh-mimikyu-crop", monotonicTimeNanos = t)
        val surviving = original.copy(articleId = "test-fresh-mimikyu-name", monotonicTimeNanos = t,
            evidenceReferences = listOf(liveCrop.articleId))
        val liveHp = hp.copy(articleId = "test-fresh-mimikyu-hp", monotonicTimeNanos = t,
            payload = (hp.payload as ArchivedActiveHpBarMeasured).copy(fillColor = "RED"))
        val copy = a.copy(articles = a.articles + listOf(liveCrop, surviving, liveHp))
        val projection = ReplayTeamLossProjection(copy)
        assertNull(projection.recoveredOpponentIdentity)
        assertTrue(projection.resolutionsByArticleId.values.none {
            it.lossId == a.row("1910030c").articleId && it.resolved?.speciesName == "Mimikyu"
        })
    }

    @Test fun finalCryAndSidedCollapseResolveASeparateFaintAndOneRockTomb() {
        val a = archive()
        val m = MatchReplayModel(a)
        val go = requireNotNull(m.matchStartNanos)
        val before = m.sceneAt(go + 147_000_000_000L)
        assertEquals("Mimikyu", before.opponent?.speciesName)
        assertFalse(requireNotNull(before.opponent).isFainted) // Earlier Disguise cry.
        assertEquals(1, m.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT && "Mimikyu" in it.label })
        val faint = m.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Hakamo-o" in it.label }
        val timing = faint.faintTiming as ReplayFaintTiming.Cry
        val cry = a.row("42c978eb")
        assertEquals(cry.articleId, timing.onset.articleId)
        assertEquals(cry.monotonicTimeNanos, timing.onset.atNanos)
        val credit = m.finishingAttributions.single { it.recipientSpeciesName == "Hakamo-o" }
        assertEquals("Camerupt", credit.attackerSpeciesName)
        assertEquals("Rock Tomb", credit.moveName)
        assertEquals(a.row("4655fad6").monotonicTimeNanos, credit.moveSourceAtNanos)
        assertEquals(credit, faint.finishingAttribution)
        assertNull(credit.reception) // Orange support and a cry are not a measured HP-to-zero instant.
        assertTrue(requireNotNull(credit.departedBy).atNanos > timing.onset.atNanos)
        assertTrue(listOf("aab453c0", "1f91f5b4", "fee3ec9d").all { a.row(it).articleId in credit.evidenceArticleIds })
        assertEquals(1, m.sceneAt(credit.landingAtNanos).chargedMoveActions.count {
            it.finishingAssociation == credit && !it.hitsProtectShield
        })
    }

    @Test fun faintDoesNotDependOnImpactCreditButDoesNeedTheSidedCollapse() {
        val a = archive()
        val withoutImpact = a.copy(articles = a.articles - a.row("1f91f5b4"))
        val faintOnly = MatchReplayModel(withoutImpact)
        assertEquals(1, faintOnly.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT && "Hakamo-o" in it.label })
        assertTrue(faintOnly.finishingAttributions.none { it.recipientSpeciesName == "Hakamo-o" })

        val withoutBurst = a.copy(articles = a.articles - a.row("aab453c0"))
        val unresolved = MatchReplayModel(withoutBurst)
        assertTrue(unresolved.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT && "Hakamo-o" in it.label })
        assertTrue(unresolved.finishingAttributions.none { it.recipientSpeciesName == "Hakamo-o" })
    }

    @Test fun aNativeBlockWithholdsRockTombCreditWithoutErasingDeparture() {
        val a = archive()
        val release = a.row("246abff8")
        val block = release.copy(articleId = "test-native-block", payload = ArchivedRawText("Blocked!", null),
            monotonicTimeNanos = requireNotNull(release.monotonicTimeNanos) + 1_200_000_000L)
        val m = MatchReplayModel(a.copy(articles = a.articles + block))
        assertEquals(1, m.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT && "Hakamo-o" in it.label })
        assertTrue(m.finishingAttributions.none { it.recipientSpeciesName == "Hakamo-o" })
    }

}
