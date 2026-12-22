package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import org.junit.Assert.*
import org.junit.Test

class ReplayIncomingChargePanTest {
    private val before = 10_000_000_000L
    private val pan = before + 400_000_000L
    private val after = pan + 1_700_000_000L
    private fun row(id: String, at: Long, source: String, payload: ArchivedTestimonyPayload) =
        ArchivedRealityArticle(id, "match", 0, 0, source, payload, emptyList(), .99f, null, listOf("cue"), at)

    private fun pair(at: Long, hp: Float) = listOf(
        row("left$at", at, "PLAYER_ACTIVE_HP_BAR_WITNESS",
            ArchivedActiveHpBarMeasured("PLAYER", 52, 1100, 308, 1123, hp, 896, 1892)),
        row("right$at", at, "OPPONENT_ACTIVE_HP_BAR_WITNESS",
            ArchivedActiveHpBarMeasured("OPPONENT", 533, 670, 789, 693, .208f, 896, 1892)),
    )
    private val camera = row("camera", pan, "CHARGED_IMPACT_PLAYER_HP_BAR_FRAME_WITNESS",
        ArchivedActiveHpBarMeasured("PLAYER", 320, 1080, 576, 1103, .208f, 896, 1892, "YELLOW"))
    private val complete = ArchivedCompleteHpBarObserved("PLAYER", 320, 1080, 576, 1103,
        896, 1892, 250, 52, 0, "LIVE_COLOR", null, before, 215f, 80f)
    private val profile = row("profile", pan, "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS", complete)
    private val first = pair(before, .80f) + camera + profile
    private val rows = first + pair(after, .48f)
    private fun resolve(input: List<ArchivedRealityArticle>) = ReplayIncomingChargePan.resolve(input) { _, _ -> true }

    @Test fun opposingReadAndItsProfileAreExcludedTogetherWithoutEditingSourceOrDependingOnArrival() {
        val result = resolve(rows.reversed())
        assertEquals(setOf("camera", "profile"), result.disputedIds)
        assertEquals(result, resolve(rows))
        assertTrue(result.returns.isEmpty()) // No independent complete profile of the return.
        val evidence = ReplayHpEvidence(rows, unownedHpIds = result.disputedIds)
        assertFalse(evidence.hasCompleteProfile("PLAYER", pan))
        assertFalse(evidence.accepts(camera))
        assertTrue(evidence.accepts(rows.first()))
        assertEquals(.208f, (camera.payload as ArchivedActiveHpBarMeasured).filledFraction)
    }

    @Test fun noCorrectionFromSimilarityAloneOrAcrossAnotherExchange() {
        val tick = row("tick", pan, "tick", ArchivedActiveHpBarDamageTickMeasured("PLAYER", .8f, .208f, .592f))
        for (input in listOf(first, first + pair(after, .208f), rows + tick,
                rows.drop(1), rows.map { if (it == camera) it.copy(evidenceReferences = null) else it },
                rows.map { if (it == profile) it.copy(payload = complete.copy(damageColumns = 148)) else it },
                first + pair(after, .48f).map { it.copy(matchId = "elsewhere") })) {
            assertTrue(resolve(input).disputedIds.isEmpty())
        }
        assertTrue(ReplayIncomingChargePan.resolve(rows) { _, _ -> false }.disputedIds.isEmpty())
    }

    @Test fun aNewOrangeOutlineMustBelongToTheSamePhaseAndCannotEstablishZeroOrAFaint() {
        val orange = row("orange", pan + 800_000_000L, profile.sourceId, complete.copy(
            barTop = 1210, barBottom = 1233, liveColumns = 0, damageColumns = 200,
            status = "UNRESOLVED_COLOR", coherentDamageColor = true))
        val resolved = resolve(first + orange)
        assertEquals(setOf("camera", "profile"), resolved.disputedIds)
        assertTrue(resolved.pending.isEmpty())
        assertTrue(resolved.returns.isEmpty())
        assertTrue(resolve(first + orange.copy(evidenceReferences = listOf("other"))).disputedIds.isEmpty())
    }

    @Test fun profileOnlyPanNeedsBothAnOrdinaryBaselineAndSupportAfterThePendingHit() {
        val release = pan + 300_000_000L
        fun ordinary(at: Long, hp: Float) = pair(at, hp).take(1) +
            row("profile$at", at, profile.sourceId, complete.copy(barLeft = 52, barRight = 308,
                barTop = 1100, barBottom = 1123, liveColumns = (hp * 250).toInt()))
        val move = row("move", release, "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER",
            ArchivedChargedMoveEnergySpent("OPPONENT", "Attacker", "Charge", 45, "ANNOUNCED"))
        val hit = row("hit", release + 400_000_000L, profile.sourceId, complete.copy(
            barTop = 1200, barBottom = 1223, liveColumns = 120, damageColumns = 60))
        val window = pair(before, .8f) + profile + ordinary(release, .8f) + move + hit
        assertTrue(resolve(window).liveImpacts.isEmpty())
        assertTrue(resolve(window + ordinary(after, .8f)).liveImpacts.isEmpty())
        val supported = window + ordinary(after, .48f)
        val accepted = resolve(supported.reversed())
        assertEquals(setOf(profile.articleId), accepted.disputedIds)
        val impact = accepted.liveImpacts.single()
        assertEquals(.48f, impact.live, .001f)
        assertEquals(.72f, impact.orangeEnd, .001f)
        assertEquals(hit.monotonicTimeNanos!!, impact.at)
        assertTrue(ReplayIncomingChargePan.resolve(supported) { _, _ -> false }.liveImpacts.isEmpty())
        assertTrue(resolve(supported + row("tick", after - 10L, "tick",
            ArchivedActiveHpBarDamageTickMeasured("PLAYER", .8f, .48f, .32f))).liveImpacts.isEmpty())
    }
}
