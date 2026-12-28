package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import org.junit.Assert.*
import org.junit.Test

class ReplayRhythmHpTest {
    private fun ms(t: Long) = t * 1_000_000L
    private fun article(t: Long, payload: ArchivedTestimonyPayload, confidence: Float, source: String) =
        ArchivedRealityArticle("id-$t-$source", "match", 0, 0, source, payload, emptyList(),
            confidence, null, emptyList(), ms(t))
    private fun hp(t: Long, amount: Float, side: String = "OPPONENT", confidence: Float = .95f,
                   source: String = "normal", left: Int = 220, width: Int = 660) =
        article(t, ArchivedActiveHpBarMeasured(side, left, 300, left + 192, 317, amount,
            width, 1400, if (amount <= .2f) "RED" else "GREEN"), confidence, source)
    private val anchor = ReplayFastMoveCycle(
        ReplayFastMoveWitness("PLAYER", ms(2500), "Incinerate", null, ms(2500), 0, ms(10000),
            setOf("HP_DAMAGE_TICK"), setOf("tick"), setOf(ms(2500)),
            listOf(ReplayFastMoveDamage(ms(2500), .605f, .505f))), 0, ms(2500))
    private val evidenceOfLoss = listOf(hp(2350, .605f), hp(2500, .505f))
    private fun veto(samples: List<ArchivedRealityArticle>, cycle: ReplayFastMoveCycle = anchor,
                     start: Long = 0, end: Long = 10000, supported: List<ReplayFastMoveCycle> = emptyList()) =
        ReplayRhythmHp(samples, ReplayHpEvidence(samples), supported).contradicts(cycle, ms(5000), ms(start), ms(end))

    @Test fun nativeLiveEdgeSettledBeforeIncomingChargeVetoesOnlyAnExtraBeat() {
        // A real 40-column Low Kick is followed by a pause. The opponent's
        // warning hides the ordinary bar before the normal settle deadline.
        val side = "OPPONENT"
        fun read(t: Long, fill: Float, left: Int = 475) = article(t,
            ArchivedActiveHpBarMeasured(side, left, 770, left + 257, 792, fill,
                896, 1892, "YELLOW"), .92f, "${side}_ACTIVE_HP_BAR_WITNESS")
        fun profile(t: Long, live: Int, orange: Int, appearance: Long = ms(100),
                    left: Int = 475) = article(t, ArchivedCompleteHpBarObserved(
            side, left, 770, left + 257, 792, 896, 1892, 251, live, orange, "LIVE_COLOR",
            null, appearance, 230f, 100f, backgroundMaskedColumns = 0,
            unmaskedUncertainColumns = 251 - live - orange), .99f, "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS")
        val cycle = anchor.copy(witness = anchor.witness.copy(moveName = "Low Kick",
            durationNanos = ms(1000), observedAtNanos = ms(1000),
            damageTicks = listOf(ReplayFastMoveDamage(ms(1000), .524f, .364f))),
            startedAtNanos = ms(230), impactAtNanos = ms(1230))
        val bars = listOf(read(770, .524f), profile(770, 129, 0),
            read(1000, .366f), profile(1000, 89, 39),
            read(1250, .364f), read(1500, .366f), read(1760, .364f),
            read(2010, .366f), read(2260, .364f), read(2480, .366f),
            read(2700, .368f), profile(2700, 89, 0))
        val cue = article(3050, ArchivedAttackIncoming, 1f, "ATTACK_INCOMING_WITNESS")
        fun projected(data: List<ArchivedRealityArticle>) =
            ReplayRhythmHp(data, ReplayHpEvidence(data)).contradictsProjection(cycle, ms(2230), 0, ms(3050))
        assertTrue(projected(bars + cue))
        assertTrue(projected((bars + cue).reversed()))
        assertFalse(ReplayRhythmHp(bars + cue, ReplayHpEvidence(bars + cue))
            .contradicts(cycle, ms(2230), 0, ms(3050)))
        assertFalse(projected(bars)) // No phase boundary.
        assertFalse(projected(bars.filter { it.monotonicTimeNanos != ms(2700) } + cue))
        val prefix = bars.filter { it.monotonicTimeNanos != ms(2700) }
        assertFalse(projected(prefix + listOf(read(2700, .21f), profile(2700, 49, 40), cue)))
        assertFalse(projected(prefix + listOf(read(2700, .368f), profile(2700, 89, 0, ms(200)), cue)))
        assertFalse(projected(prefix + listOf(read(2700, .368f, 401), profile(2700, 89, 0, left = 401), cue)))
        assertFalse(projected(prefix.filter { it.monotonicTimeNanos !in ms(1500)..ms(2260) } +
            listOf(read(2700, .368f), profile(2700, 89, 0), cue)))
    }

    @Test fun unchangedBarBeforeGetReadyCanVetoOnlyAPredictedBeat() {
        fun read(t: Long, fill: Float) = hp(t, fill, left = 380)
        fun profile(orange: Int) = article(5200, ArchivedCompleteHpBarObserved(
            "OPPONENT", 380, 300, 572, 317, 660, 1400, 188, 95, orange, "LIVE_COLOR",
            null, null, 229f, 88f, unmaskedUncertainColumns = 3), .99f, "complete")
        val bars = listOf(read(2350, .605f), read(2500, .505f), read(4480, .505f), read(5200, .505f))
        val cue = article(5630, ArchivedGetReadyWitnessed, 1f, "GET_READY_WITNESS")
        val later = read(5470, .505f)
        fun predicted(data: List<ArchivedRealityArticle>) =
            ReplayRhythmHp(data, ReplayHpEvidence(data)).contradictsProjection(anchor, ms(5000), 0, ms(5630))
        val clean = bars + profile(0) + cue
        assertTrue(predicted(clean + later))
        assertFalse(veto(clean + later, end = 5630))
        assertFalse(predicted(clean + read(5800, .505f))) // The next visible bar is outside this exchange.
        assertFalse(predicted(clean + read(5470, .455f)))
        assertFalse(predicted(bars + profile(2) + cue + later))
        assertFalse(predicted(bars + profile(0) + later))
        assertFalse(predicted(bars + cue + later))
    }

    @Test fun visibleSameExchangeDamageAndUnchangedWholeBarSuspendOnlyTheAttackingSide() {
        val samples = evidenceOfLoss + listOf(hp(4480, .505f), hp(5900, .505f))
        assertTrue(veto(samples))
        assertTrue(veto(samples.reversed()))
        assertFalse(veto(samples, anchor.copy(witness = anchor.witness.copy(side = "OPPONENT"))))
        assertFalse(veto(samples, start = 2700)) // Damage was before the new appearance or charge.
        assertFalse(veto(samples, end = 5600)) // Later HP belongs to another window.
    }

    @Test fun protectedLiveSliverCanContradictAResolvableHitWithoutBecomingDamageOrZero() {
        val tiny = 1f / 188
        val samples = evidenceOfLoss + listOf(hp(4450, tiny), hp(5850, tiny))
        assertTrue(veto(samples))
        val quietAnchor = anchor.copy(impactAtNanos = ms(3000), witness = anchor.witness.copy(damageTicks = emptyList()))
        assertFalse(veto(samples, quietAnchor))
        assertTrue(veto(samples, quietAnchor, supported = listOf(anchor)))
        val changed = article(4000, ArchivedStatChangeObserved("OPPONENT", "DEFENSE", 1, 1, null, "sound", "test"), .9f, "stat")
        assertFalse(veto(samples + changed))
        assertFalse(veto(samples, quietAnchor, supported = listOf(anchor.copy(witness = anchor.witness.copy(moveName = "Ember")))))
    }

    @Test fun uncertainTailCanCoexistWithASettledLiveEdgeButAnOrangeTrailCannot() {
        fun profile(t: Long, live: Int, damage: Int, top: Int = 300) = article(t, ArchivedCompleteHpBarObserved(
            "OPPONENT", 220, top, 412, 317, 660, 1400, 188, live, damage, "LIVE_COLOR",
            null, null, 229f, 88f, unmaskedUncertainColumns = 47), .99f, "complete")
        // The 12:12 Vaporeon exchange shows 24 live columns, then 11 live plus 13 orange;
        // later whole bars retain the same live sliver against a noisy arena background.
        val from = .13297872f
        val to = .06382979f
        val cycle = anchor.copy(witness = anchor.witness.copy(damageTicks =
            listOf(ReplayFastMoveDamage(ms(2500), from, to))))
        val samples = listOf(hp(2200, from), hp(2500, to), profile(2500, 11, 13),
            hp(3750, to), profile(3750, 11, 0), hp(5980, to), profile(5980, 11, 0, top = 301))
        assertTrue(veto(samples, cycle))
        assertFalse(veto(samples + profile(5600, 11, 8), cycle))
        assertFalse(veto(samples + profile(5980, 40, 0), cycle))
        assertFalse(veto(samples + profile(5980, 11, 0, top = 303), cycle))
    }

    @Test fun staleLowConfidenceObscuredAndRelocatedReadingsCannotEstablishAPause() {
        val pre = hp(4450, .505f)
        val post = hp(5880, .505f)
        val profile = ArchivedCompleteHpBarObserved("OPPONENT", 220, 300, 412, 317, 660, 1400,
            188, 0, 0, "UNRESOLVED_COLOR", null, null, .9f, null)
        assertFalse(veto(evidenceOfLoss + pre))
        assertFalse(veto(evidenceOfLoss + listOf(hp(3280, .505f), post)))
        assertFalse(veto(evidenceOfLoss + listOf(pre, hp(7400, .505f))))
        assertFalse(veto(evidenceOfLoss + listOf(hp(4450, .505f, confidence = .7f), post)))
        assertFalse(veto(evidenceOfLoss + listOf(pre, hp(5880, .505f, source = "CHARGED_IMPACT_OPPONENT_HP_BAR_FRAME_WITNESS"))))
        assertFalse(veto(evidenceOfLoss + listOf(pre, hp(5880, .505f, left = 330))))
        assertFalse(veto(evidenceOfLoss + listOf(pre, hp(5880, .505f, width = 400))))
        assertFalse(veto(evidenceOfLoss + listOf(pre, post, article(5000, profile, .95f, "complete"))))
    }

    @Test fun realOrUnresolvableLossCannotEstablishAPause() {
        val pre = hp(4450, .505f)
        assertFalse(veto(evidenceOfLoss + listOf(pre, hp(5850, .405f))))
        assertFalse(veto(evidenceOfLoss + listOf(pre, hp(5000, .46f), hp(5850, .505f))))
        val small = anchor.copy(witness = anchor.witness.copy(damageTicks =
            listOf(ReplayFastMoveDamage(ms(2500), .515f, .505f))))
        assertFalse(veto(listOf(hp(2350, .515f), hp(2500, .505f), pre, hp(5850, .505f)), small))
        assertFalse(veto(listOf(hp(2350, .95f), hp(2500, .505f), pre, hp(5850, .505f))))
    }

    @Test fun twoUnwitnessedBeatsCanResolveToOneMeasuredNonlethalEdge() {
        fun profile(t: Long, live: Int, damage: Int, columns: Int = 188) = article(t, ArchivedCompleteHpBarObserved(
            "OPPONENT", 220, 300, 412, 317, 660, 1400, columns, live, damage, "LIVE_COLOR",
            null, null, 100f, 25f), .98f, "complete")
        // A five-turn attack previously took 10 columns. Two more projected hits
        // cannot leave eight live. The first new edge includes all 10 lost columns.
        val frames = listOf(hp(2200, 30f / 188), hp(2500, 20f / 188),
            hp(4000, 20f / 188), profile(4000, 18, 7, columns = 189),
            hp(6700, 9f / 188), profile(6700, 8, 10),
            hp(6950, 11f / 188, confidence = .65f),
            hp(8500, 10f / 188), profile(8500, 8, 0))
        val hit = anchor.copy(witness = anchor.witness.copy(damageTicks =
            listOf(ReplayFastMoveDamage(ms(2500), 30f / 188, 20f / 188))))
        fun adapter(data: List<ArchivedRealityArticle>) = ReplayRhythmHp(data, ReplayHpEvidence(data), listOf(hit))
        fun check(data: List<ArchivedRealityArticle>, supported: ReplayFastMoveCycle = hit, from: Long = 0) =
            ReplayRhythmHp(data, ReplayHpEvidence(data), listOf(supported))
                .oneReception(supported, ms(5000), ms(7500), ms(from), ms(10000))?.atNanos
        assertEquals(ms(6700), check(frames))
        assertEquals(ms(6700), check(frames.reversed()))
        val reader = adapter(frames)
        val presented = ReplayFastMoveRhythm.present(listOf(hit), 0, ms(15000), emptyList(), emptyList(),
            { _, _, _ -> true }, reader::contradicts, oneReception = reader::oneReception)
        assertEquals(listOf(ms(2500), ms(6700)), presented.map { it.impactAtNanos })
        val decor = presented.last()
        assertTrue(ReplayFastMoveRhythm.HP_RECEPTION in decor.witness.evidenceKinds)
        assertFalse(ReplayFastMoveRhythm.INFERRED in decor.witness.evidenceKinds)
        assertEquals(ms(6700), decor.witness.observedAtNanos)
        assertEquals(setOf(ms(6700)), decor.witness.sourceTimesNanos)
        assertTrue(decor.witness.articleIds.containsAll(frames.filter {
            it.monotonicTimeNanos == ms(6700)
        }.map { it.articleId }))
        assertTrue(decor.witness.damageTicks.isEmpty())
        val marker = ReplayEventMarkers.fastMoves(listOf(decor)).single()
        assertEquals(ms(6700), marker.sourceAtNanos)
        assertTrue(marker.label.startsWith("Hit observed"))
        assertTrue(marker.label.endsWith("inferred"))
        assertEquals(ms(4200), decor.startedAtNanos)
        assertSame(hit, presented.first())

        assertNull(check(frames.filter { it.monotonicTimeNanos != ms(8500) }))
        assertNull(check(frames + profile(6700, 8, 0))) // Conflicting profiles at one time.
        assertNull(check(frames + hp(7250, 13f / 188))) // A trusted intermediate live edge disagrees.
        assertNull(check(frames + profile(4200, 0, 18))) // Complete-bar ambiguity or a possible faint.
        assertNull(check(frames, from = 2900)) // Switch/charge since measured loss.
        assertNull(check(frames + article(6000, ArchivedStatChangeObserved(
            "PLAYER", "ATTACK", 1, 1, null, "sound", "test"), .95f, "stat")))
        val noComparableHit = hit.copy(witness = hit.witness.copy(damageTicks = emptyList()))
        assertNull(check(frames, noComparableHit))
        val halfHit = hit.copy(witness = hit.witness.copy(damageTicks =
            listOf(ReplayFastMoveDamage(ms(2500), 25f / 188, 20f / 188))))
        assertNull(check(frames.map { if (it.monotonicTimeNanos == ms(2200)) hp(2200, 25f / 188) else it }, halfHit))
        assertNull(check(frames.map { if (it.monotonicTimeNanos == ms(8500) && it.payload is ArchivedCompleteHpBarObserved)
            profile(8500, 8, 1) else it })) // Orange has not yet settled.
    }
}
