package com.example.overdex.battle.inference

import com.example.overdex.battle.custody.ActiveHpBarBorderCadenceMeasured
import com.example.overdex.battle.custody.ApertureStatus
import com.example.overdex.battle.custody.HpBarBorderPulse
import com.example.overdex.battle.custody.ActiveHpBarDamageTickMeasured
import com.example.overdex.battle.custody.ActiveHpBarMotionCadenceMeasured
import com.example.overdex.battle.custody.PlayerChargeMoveEnergyFillIncreased
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.AttackIncoming
import com.example.overdex.battle.custody.ChargeMoveUsedAnnounced
import com.example.overdex.battle.custody.FastMoveRecipientVisualArtifactMeasured
import com.example.overdex.battle.custody.FastMoveIdentified
import com.example.overdex.battle.custody.GetReadyWitnessed
import com.example.overdex.battle.custody.MatchEnded
import com.example.overdex.battle.custody.MatchStarted
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.model.BattleResult
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastMoveUseInferenceTest {
    @Test fun `three recorded Pixel Incinerate plateaus fuse despite two pixel end cap jitter without a known move`() {
        for (reverseDelivery in listOf(false, true)) for ((index, fixture) in pixelIncineratePlateaus().withIndex()) {
            val inference = startedInference()
            val samples = fixture.articles("recorded-$index")
            val outputs = (if (reverseDelivery) samples.reversed() else samples)
                .flatMap { inference.accept(it) } + inference.flush()
            val use = outputs.single()
            assertEquals(fixture.lossAt, use.observedArticle.monotonicTimeNanos)
            assertEquals("recorded-$index-loss", use.observedArticle.id.value)
            assertTrue(use.predecessorIds.contains(ArticleId("recorded-$index-pulse")))
            assertEquals(samples.map { it.id }.toSet(), use.predecessorIds.toSet())
            assertTrue("HP_PLATEAU_CONTINUITY" in use.payload.evidenceKinds)
            // The plateau and the changed percentage never create another use.
            assertTrue(inference.flush().isEmpty())
        }
    }

    @Test fun `a real later HP loss stays a separate hit even when the end caps also jitter`() {
        val fixture = pixelIncineratePlateaus().first()
        val inference = startedInference()
        val nextAt = 176_409_000_000L
        val samples = fixture.articles("actual-hit").map { a ->
            val hp = a.payload as? com.example.overdex.battle.custody.ActiveHpBarMeasured
            if (hp != null && a.monotonicTimeNanos!! >= nextAt) {
                val inner = hp.barRight - hp.barLeft - 4
                a.copy(payload = hp.copy(filledFraction = hp.filledFraction - 4f / inner))
            } else a
        } + article("next-real-loss", nextAt, ActiveHpBarDamageTickMeasured(
            ActivePokemonSide.PLAYER, fixture.after, fixture.after - 4f / 189f, 4f / 189f))
        val outputs = samples.sortedBy { it.monotonicTimeNanos }
            .flatMap { inference.accept(it) } + inference.flush()
        assertEquals(2, outputs.size)
        val earlier = outputs.first { ArticleId("actual-hit-loss") in it.predecessorIds }
        val later = outputs.first { ArticleId("next-real-loss") in it.predecessorIds }
        assertNotEquals(earlier.payload.useId, later.payload.useId)
        assertTrue(ArticleId("actual-hit-pulse") in later.predecessorIds)
        assertTrue(ArticleId("next-real-loss") !in earlier.predecessorIds)
    }

    @Test fun `end cap compensation does not join relocated healing mismatched or missing endpoint evidence`() {
        val fixture = pixelIncineratePlateaus().first()
        for (mode in listOf("relocated", "healing", "wrong initial endpoint", "missing final endpoint",
            "initial offset then drift")) {
            val inference = startedInference()
            val samples = fixture.articles("negative").mapNotNull { a ->
                val hp = a.payload as? com.example.overdex.battle.custody.ActiveHpBarMeasured
                    ?: return@mapNotNull a
                val at = a.monotonicTimeNanos!!
                if (mode == "missing final endpoint" && at > fixture.pulseAt - 200_000_000L)
                    return@mapNotNull null
                when {
                    mode == "initial offset then drift" -> {
                        // Both frames are within 1.5px of each other, but the
                        // later edge is 2.8px from the measured damage endpoint.
                        // Initial tolerance must not become another drift budget.
                        val lossPixels = if (at == fixture.lossAt) 1.4f else 2.8f
                        a.copy(payload = hp.copy(barLeft = 42, barRight = 235,
                            filledFraction = fixture.after - lossPixels / 189f))
                    }
                    mode == "relocated" && at > fixture.lossAt ->
                        a.copy(payload = hp.copy(barLeft = hp.barLeft + 3, barRight = hp.barRight + 3))
                    mode == "healing" && at > fixture.lossAt ->
                        a.copy(payload = hp.copy(filledFraction = hp.filledFraction + 3f / (hp.barRight - hp.barLeft - 4)))
                    mode == "wrong initial endpoint" -> a.copy(payload = hp.copy(filledFraction = hp.filledFraction + .04f))
                    else -> a
                }
            }
            val outputs = samples.flatMap { inference.accept(it) } + inference.flush()
            assertEquals(mode, 2, outputs.size)
            assertEquals(setOf("negative-loss", "negative-pulse"), outputs.flatMap {
                it.predecessorIds.map { id -> id.value }
            }.toSet())
            assertTrue(mode, outputs.none { "HP_PLATEAU_CONTINUITY" in it.payload.evidenceKinds })
        }
    }

    private data class PixelPlateauSample(val at: Long, val fraction: Float, val left: Int, val right: Int)
    private data class PixelIncineratePlateau(
        val lossAt: Long, val pulseAt: Long, val before: Float, val after: Float,
        val samples: List<PixelPlateauSample>,
    ) {
        fun articles(prefix: String): List<RealityArticle> = buildList {
            add(RealityArticle(ArticleId("$prefix-loss"), lossAt / 1_000_000L, lossAt / 1_000_000L,
                SourceId("recorded-plateau"), ActiveHpBarDamageTickMeasured(
                    ActivePokemonSide.PLAYER, before, after, before - after), monotonicTimeNanos = lossAt))
            samples.forEachIndexed { index, sample ->
                add(RealityArticle(ArticleId("$prefix-hp-$index"), sample.at / 1_000_000L, sample.at / 1_000_000L,
                    SourceId("recorded-plateau"), com.example.overdex.battle.custody.ActiveHpBarMeasured(
                        ActivePokemonSide.PLAYER, sample.left, 780, sample.right, 798, sample.fraction, 672, 1419),
                    monotonicTimeNanos = sample.at))
            }
            add(RealityArticle(ArticleId("$prefix-pulse"), pulseAt / 1_000_000L, pulseAt / 1_000_000L,
                SourceId("recorded-plateau"), HpBarBorderPulse(ActivePokemonSide.PLAYER,
                    ApertureStatus.PRESENT, .96f, 13), monotonicTimeNanos = pulseAt))
        }.sortedBy { it.monotonicTimeNanos }
    }

    // Pixel 5486f7ad, 2026-11-06. Source times are relative to MatchRecordStarted;
    // the fixture retains measured X bounds/fractions, while Y stays a valid bar.
    private fun pixelIncineratePlateaus() = listOf(
        PixelIncineratePlateau(175_869_597_311L, 176_751_447_035L, .90909094f, .8042328f, listOf(
            PixelPlateauSample(175_869_597_311L, .8042328f, 42, 235),
            PixelPlateauSample(176_126_000_000L, .8042328f, 42, 235),
            PixelPlateauSample(176_221_000_000L, .8042328f, 42, 235),
            PixelPlateauSample(176_409_000_000L, .8031915f, 43, 235),
            PixelPlateauSample(176_564_000_000L, .8042328f, 42, 235),
            PixelPlateauSample(176_751_447_035L, .8128342f, 42, 233))),
        PixelIncineratePlateau(182_113_223_350L, 182_599_244_336L, .8031915f, .70212764f, listOf(
            PixelPlateauSample(182_113_223_350L, .7037037f, 42, 235),
            PixelPlateauSample(182_257_000_000L, .70212764f, 43, 235),
            PixelPlateauSample(182_428_000_000L, .7037037f, 42, 235),
            PixelPlateauSample(182_485_000_000L, .7074468f, 42, 234),
            PixelPlateauSample(182_599_244_336L, .7112299f, 42, 233))),
        PixelIncineratePlateau(187_833_249_805L, 188_823_943_758L, .7089947f, .6137566f, listOf(
            PixelPlateauSample(187_833_249_805L, .6137566f, 42, 235),
            PixelPlateauSample(188_010_000_000L, .6137566f, 42, 235),
            PixelPlateauSample(188_166_000_000L, .61170214f, 43, 235),
            PixelPlateauSample(188_211_000_000L, .61170214f, 43, 235),
            PixelPlateauSample(188_351_000_000L, .6137566f, 42, 235),
            PixelPlateauSample(188_403_000_000L, .6137566f, 42, 235),
            PixelPlateauSample(188_589_000_000L, .6137566f, 42, 235),
            PixelPlateauSample(188_652_000_000L, .6137566f, 42, 235),
            PixelPlateauSample(188_823_943_758L, .62234044f, 41, 233))),
    )

    @Test fun `recorded Golbat plateau stutter belongs to first hit while next HP decrease stays separate`() {
        // Moondrop b933d564, +21.667/+21.941/+22.223s. The middle onset
        // flashes on the same HP plateau; the last loss is distinct raw evidence.
        for (reverseDelivery in listOf(false, true)) {
            val inference = knownMoveInference("Golbat", "Wing Attack", 1_000_000_000L)
            val samples = golbatStutterSamples()
            val outputs = (if (reverseDelivery) samples.reversed() else samples)
                .flatMap { inference.accept(it) } + inference.flush()
            assertEquals(2, outputs.size)
            val first = outputs.first { it.observedArticle.monotonicTimeNanos == 21_667_000_000L }
            assertTrue(first.predecessorIds.contains(ArticleId("f2aa8852-453d-4b31-b4fb-70e005837a72")))
            assertTrue(first.predecessorIds.contains(ArticleId("791f8863-c1c9-46fc-9956-83ed970d87fa")))
            assertTrue(first.payload.evidenceKinds.contains("HP_BORDER_REPEAT_ON_PLATEAU"))
            assertTrue(first.payload.evidenceKinds.contains("HP_PLATEAU_CONTINUITY"))
            val second = outputs.first { it.observedArticle.monotonicTimeNanos == 22_223_000_000L }
            assertTrue(second.predecessorIds.contains(ArticleId("13f6d333-516c-4b29-9c4d-02b1c7bb09d3")))
            assertTrue(second.predecessorIds.contains(ArticleId("25ae4929-8487-413f-b7d4-fe546dd2f2b3")))
            assertTrue(!second.payload.evidenceKinds.contains("HP_BORDER_REPEAT_ON_PLATEAU"))
        }
    }

    @Test fun `repeat pulse does not add independent confidence or erase its raw predecessor`() {
        fun run(repeat: Boolean): FastMoveUseDerivation {
            val inference = knownMoveInference("Golbat", "Wing Attack", 1_000_000_000L)
            val samples = golbatStutterSamples().filter { it.monotonicTimeNanos!! <= 22_050_000_000L }
                .filter { repeat || it.id.value != "f2aa8852-453d-4b31-b4fb-70e005837a72" }
            samples.forEach { inference.accept(it) }
            return inference.flush().single()
        }
        val base = run(false)
        val stutter = run(true)
        assertEquals(base.confidence, stutter.confidence, 0f)
        assertTrue(stutter.predecessorIds.containsAll(base.predecessorIds))
        assertTrue(stutter.predecessorIds.contains(ArticleId("f2aa8852-453d-4b31-b4fb-70e005837a72")))
    }

    @Test fun `true half second move pulses stay separate even when next damage is below a pixel`() {
        val inference = knownMoveInference("Vaporeon", "Water Gun", 500_000_000L)
        inference.accept(article("loss", 1_000_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .8f, .7f, .1f)))
        inference.accept(article("flash", 1_000_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        for (millis in 1000..1500 step 100) inference.accept(hpSample("hp-$millis", millis * 1_000_000L, .7f))
        inference.accept(article("next-real-flash", 1_500_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        assertEquals(2, inference.flush().size)
    }

    @Test fun `late repeat receipt preserves grace for a contradictory boundary or distinct HP step`() {
        for (contradiction in listOf("defender replacement", "distinct HP step")) {
            val inference = knownMoveInference("Golbat", "Wing Attack", 1_000_000_000L)
            inference.accept(article("defender", 2, ActivePokemonSpeciesWitnessed(
                ActivePokemonSide.OPPONENT, "Combusken", 256)))
            inference.accept(article("loss", 1_000_000_000L,
                ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .8f, .7f, .1f))
                .copy(recordedAt = 10_000L))
            inference.accept(article("flash", 1_000_000_000L, pulse(ActivePokemonSide.OPPONENT))
                .copy(recordedAt = 10_000L))
            for (millis in listOf(1000, 1100, 1200)) {
                inference.accept(hpSample("hp-$millis", millis * 1_000_000L, .7f)
                    .copy(recordedAt = 10_100L))
            }
            assertTrue(inference.accept(article("late-repeat", 1_300_000_000L,
                pulse(ActivePokemonSide.OPPONENT)).copy(recordedAt = 11_250L)).isEmpty())
            // Source time has expired the original hit, and its receipt is over
            // 1.2s old, but the repeat has only just arrived. Keep it reversible.
            assertTrue(contradiction, inference.accept(article("watermark", 3_000_000_000L,
                RawTestimony("other reader")).copy(recordedAt = 11_251L)).isEmpty())
            val contradictory = if (contradiction == "defender replacement") {
                article("replacement", 1_250_000_000L, ActivePokemonSpeciesWitnessed(
                    ActivePokemonSide.OPPONENT, "Magcargo", 219))
            } else {
                article("next-loss", 1_250_000_000L,
                    ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .7f, .68f, .02f))
            }
            val outputs = inference.accept(contradictory.copy(recordedAt = 11_260L)) +
                inference.accept(article("settled", 3_500_000_000L, RawTestimony("other reader"))
                    .copy(recordedAt = 12_461L))
            assertEquals(contradiction, 2, outputs.size)
            assertEquals(setOf("loss", "flash"), outputs.first().predecessorIds.map { it.value }.toSet())
            val secondSources = if (contradiction == "defender replacement") setOf("late-repeat")
                else setOf("late-repeat", "next-loss")
            assertEquals(contradiction, secondSources, outputs.last().predecessorIds.map { it.value }.toSet())
            assertTrue(outputs.none { "HP_BORDER_REPEAT_ON_PLATEAU" in it.payload.evidenceKinds })
            assertTrue(inference.flush().isEmpty())
        }
    }

    @Test fun `absent continuity or untrusted duration cannot convert a second pulse to stutter`() {
        for (mode in listOf("missing samples", "changed geometry", "unknown duration")) {
            val inference = if (mode == "unknown duration") startedInference()
                else knownMoveInference("Golbat", "Wing Attack", 1_000_000_000L)
            val samples = golbatStutterSamples().filter { it.monotonicTimeNanos!! <= 22_050_000_000L }
                .filter { mode != "missing samples" || it.payload !is com.example.overdex.battle.custody.ActiveHpBarMeasured }
                .map { a ->
                    val hp = a.payload as? com.example.overdex.battle.custody.ActiveHpBarMeasured
                    if (mode == "changed geometry" && hp != null && a.monotonicTimeNanos!! >= 21_813_000_000L)
                        a.copy(payload = hp.copy(barLeft = hp.barLeft + 20, barRight = hp.barRight + 20)) else a
                }
            samples.forEach { inference.accept(it) }
            assertEquals(mode, 2, inference.flush().size)
        }
    }

    private fun knownMoveInference(species: String, move: String, duration: Long) = startedInference().also {
        it.accept(article("player", 1, ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, species, null)))
        it.observeIdentity(FastMoveIdentified(ActivePokemonSide.PLAYER, species, move, duration, null, 0,
            "CONFIGURED_PLAYER_TEAM_AND_ACTIVE_SPECIES"))
    }

    private fun hpSample(id: String, at: Long, fraction: Float) = article(id, at,
        com.example.overdex.battle.custody.ActiveHpBarMeasured(ActivePokemonSide.OPPONENT,
            402, 603, 594, 621, fraction, 672, 1493))

    private fun golbatStutterSamples(): List<RealityArticle> = buildList {
        add(article("f1bb488a-1dd0-409b-8c11-444be191ba9d", 21_667_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .9368421f, .9148936f, .021948457f)))
        add(article("791f8863-c1c9-46fc-9956-83ed970d87fa", 21_667_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        for ((millis, fraction) in listOf(21667L to .9148936f, 21724L to .9148936f, 21813L to .9148936f,
            21941L to .91052634f, 21991L to .91052634f, 22050L to .9148936f))
            add(hpSample("hp-$millis", millis * 1_000_000L, fraction))
        add(article("f2aa8852-453d-4b31-b4fb-70e005837a72", 21_941_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        add(article("13f6d333-516c-4b29-9c4d-02b1c7bb09d3", 22_223_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .9148936f, .8842105f, .0306831f)))
        for ((millis, fraction) in listOf(22223L to .8842105f, 22256L to .8842105f, 22295L to .8842105f,
            22346L to .8842105f, 22469L to .8842105f, 22638L to .88829786f, 22704L to .88829786f,
            22842L to .88829786f, 22901L to .8888889f))
            add(hpSample("hp-$millis", millis * 1_000_000L, fraction))
        add(article("25ae4929-8487-413f-b7d4-fe546dd2f2b3", 22_901_000_000L, pulse(ActivePokemonSide.OPPONENT)))
    }.sortedBy { it.monotonicTimeNanos }

    @Test fun `shield text fallback gates late pulse evidence and releases post charge attacks`() {
        val inference = startedInference()
        val shieldText = com.example.overdex.battle.observation.ShieldDecisionTextEvidence()
        assertEquals(null, shieldText.accept(2, "NOW", "OCR", 60_400_000_000L, 60400, "now"))
        val signal = shieldText.accept(1, "NOT", "OCR", 62_030_000_000L, 62030, "not")!!
        inference.accept(article("shield-text", signal.at, AttackIncoming))
        // Delayed measurements retain capture time, even after the pause is recognized.
        for (at in listOf(60_640_000_000L, 61_160_000_000L, 62_300_000_000L)) {
            assertTrue(inference.accept(article("pulse-$at", at, pulse(ActivePokemonSide.PLAYER))).isEmpty())
        }
        assertTrue(inference.flush().isEmpty())
        inference.accept(article("impact", 64_580_000_000L, ChargeMoveUsedAnnounced))
        inference.accept(article("resumed", 68_000_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertEquals(listOf("fast-move-use:resumed"), inference.flush().map { it.payload.useId })
    }

    @Test fun `measured combat enables counting when all countdown glyphs were missed`() {
        val inference = FastMoveUseInference()
        inference.accept(article("name", 20_000_000_000L,
            ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, "Abomasnow", 460)))
        inference.accept(article("shade", 21_000_000_000L,
            PlayerChargeMoveEnergyFillIncreased(listOf(.1f, 0f), listOf(.2f, 0f), listOf(0))))
        inference.accept(article("opening-flash", 22_000_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertTrue(inference.flush().isEmpty())
        inference.accept(article("first-hit", 24_760_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .9893617f, .9526316f, .03673011f)))
        val first = inference.flush().single()
        assertEquals("fast-move-use:first-hit", first.payload.useId)
        assertEquals(ActivePokemonSide.PLAYER, first.payload.attackingSide)
        assertEquals("Abomasnow", first.payload.attackerSpeciesName)
        assertEquals(24_760_000_000L, first.observedArticle.monotonicTimeNanos)
        assertEquals(listOf("first-hit"), first.predecessorIds.map { it.value })
        inference.accept(article("opponent-hit", 25_640_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, .99f, .91f, .08f)))
        assertEquals(ActivePokemonSide.OPPONENT, inference.flush().single().payload.attackingSide)
    }

    @Test fun `missing GO does not make charged damage a fast move or reopen an ended match`() {
        val inference = FastMoveUseInference()
        inference.accept(article("qte", 10_000_000_000L, com.example.overdex.battle.custody.GetReadyWitnessed))
        inference.accept(article("impact", 17_000_000_000L, ChargeMoveUsedAnnounced))
        inference.accept(article("charged-loss", 17_300_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, 1f, .5f, .5f)))
        assertTrue(inference.flush().isEmpty())
        inference.accept(article("resumed-hit", 19_000_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .5f, .4f, .1f)))
        assertEquals(1, inference.flush().size)
        inference.accept(article("end", 20_000_000_000L, MatchEnded(BattleResult.WIN)))
        inference.accept(article("late-hit", 19_500_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, .5f, .4f, .1f)))
        assertTrue(inference.flush().isEmpty())
    }

    @Test fun `delayed GO retains pending combat and charge pauses`() {
        val inference = FastMoveUseInference()
        inference.accept(article("hit", 5_000_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, 1f, .9f, .1f)))
        inference.accept(article("delayed-go", 4_000_000_000L, MatchStarted))
        assertEquals(1, inference.flush().size)
        inference.accept(article("charge", 8_000_000_000L, AttackIncoming))
        inference.accept(article("duplicate-go", 4_000_000_000L, MatchStarted))
        inference.accept(article("charge-loss", 9_000_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, 1f, .5f, .5f)))
        assertTrue(inference.flush().isEmpty())
    }

    @Test fun `late charge announcement discards charged damage but releases measured resumed hits`() {
        val inference = startedInference()
        inference.accept(article("qte", 30_815_000_000L, com.example.overdex.battle.custody.GetReadyWitnessed))
        inference.accept(article("charged-loss", 38_914_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .8f, .4f, .4f)))
        inference.accept(article("resumed-hit", 39_849_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        inference.accept(article("watermark", 41_500_000_000L, RawTestimony("later delivery")))
        // Both readings wait for the charge boundary. No charged hit leaks out
        // just because the usual eight-second QTE window has elapsed.
        assertTrue(inference.flush().isEmpty())
        val released = inference.accept(article("late-charge", 38_459_000_000L, ChargeMoveUsedAnnounced)) + inference.flush()
        assertEquals(listOf("fast-move-use:resumed-hit"), released.map { it.payload.useId })
        inference.accept(article("older-charged-loss", 38_800_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .8f, .4f, .4f)))
        assertTrue(inference.flush().isEmpty())
    }

    @Test fun `a later result frame cannot expire resumed hits before the delayed charge release arrives`() {
        val inference = startedInference()
        inference.accept(article("player", 107_181_000_000L,
            ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, "Corviknight", 823)))
        inference.accept(article("incoming", 108_174_000_000L, AttackIncoming))
        inference.accept(article("impact", 115_800_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, .9f, .7f, .2f)))
        inference.accept(article("status", 121_457_000_000L, RawTestimony("other reader")))
        val hits = listOf(118_512_000_000L, 119_966_000_000L)
        for (at in hits) inference.accept(article("tick-$at", at,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .05f, .02f, .03f)))
        assertTrue(inference.accept(article("result-frame", 126_916_000_000L, RawTestimony("frame"))).isEmpty())
        assertTrue(inference.flush().isEmpty())
        val release = article("release", 115_424_000_000L, ChargeMoveUsedAnnounced).copy(recordedAt = 128_021L)
        val uses = inference.accept(release) + inference.accept(release) + inference.flush()
        assertEquals(hits, uses.map { it.observedArticle.monotonicTimeNanos })
        assertTrue(uses.all { it.payload.attackerSpeciesName == "Corviknight" })
    }

    @Test fun `missing charge announcement cannot suppress every later hit`() {
        val inference = startedInference()
        inference.accept(article("qte", 1_000_000_000L, com.example.overdex.battle.custody.GetReadyWitnessed))
        inference.accept(article("inside", 8_000_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        inference.accept(article("later", 14_000_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        assertEquals(listOf("fast-move-use:later"), inference.flush().map { it.payload.useId })
    }

    @Test fun `late opening cue retains the completed charge tail and following measured attack`() {
        // Exact capture offsets of the recorded no-shields prompt and Mud Bomb.
        // The post-tail hit is synthetic evidence, not a claim about that archive.
        val promptAt = 141_205_292_316L
        val usedAt = 142_727_025_316L
        val resumedAt = usedAt + 750_000_001L
        for (opening in listOf(AttackIncoming, GetReadyWitnessed)) {
            for (order in listOf("capture order", "used before prompt", "hit before prompt")) {
                val inference = startedInference()
                val prompt = article("prompt", promptAt, opening).copy(recordedAt = 150_000L)
                val used = article("used", usedAt, ChargeMoveUsedAnnounced).copy(recordedAt = 150_000L)
                val loss = article("resumed-loss", resumedAt,
                    ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, .7f, .65f, .05f))
                    .copy(recordedAt = 150_001L)
                val pulse = article("resumed-pulse", resumedAt, pulse(ActivePokemonSide.PLAYER))
                    .copy(recordedAt = 150_001L)
                val sources = when (order) {
                    "capture order" -> listOf(prompt, used, loss, pulse)
                    "used before prompt" -> listOf(used, prompt, loss, pulse)
                    else -> listOf(used, loss, pulse, prompt)
                }
                val outputs = sources.flatMap(inference::accept) + inference.flush()
                val use = outputs.single()
                assertEquals("$opening / $order", resumedAt, use.observedArticle.monotonicTimeNanos)
                assertEquals(setOf(loss.id, pulse.id), use.predecessorIds.toSet())
                assertEquals(ActivePokemonSide.OPPONENT, use.payload.attackingSide)
                assertTrue(inference.accept(prompt.copy(id = ArticleId("duplicate-prompt"))).isEmpty())
                assertTrue(inference.accept(article("late-charge-loss", usedAt + 100_000_000L,
                    pulse(ActivePokemonSide.PLAYER))).isEmpty())
                assertTrue(inference.flush().isEmpty())
                inference.accept(article("next-hit", resumedAt + 1_000_000_000L, pulse(ActivePokemonSide.PLAYER)))
                assertEquals(listOf("fast-move-use:next-hit"), inference.flush().map { it.payload.useId })
            }
        }
    }

    @Test fun `earlier same phase cue extends its start without renewing an already completed end`() {
        val inference = startedInference()
        inference.accept(article("shield-controls", 141_500_000_000L, AttackIncoming))
        inference.accept(article("used", 142_727_025_316L, ChargeMoveUsedAnnounced))
        inference.accept(article("older-no-shields", 141_205_292_316L, AttackIncoming))
        inference.accept(article("in-extended-start", 141_300_000_000L, pulse(ActivePokemonSide.PLAYER)))
        inference.accept(article("after-tail", 143_500_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertEquals(listOf("fast-move-use:after-tail"), inference.flush().map { it.payload.useId })
    }

    @Test fun `late opening associates the next completed charge by capture order not delivery order`() {
        for (reverseUsedDelivery in listOf(false, true)) {
            val inference = startedInference()
            val completed = listOf(
                article("first-used", 20_000_000_000L, ChargeMoveUsedAnnounced),
                article("second-used", 28_000_000_000L, ChargeMoveUsedAnnounced),
            )
            (if (reverseUsedDelivery) completed.reversed() else completed).forEach(inference::accept)
            inference.accept(article("second-prompt", 26_000_000_000L, GetReadyWitnessed))
            inference.accept(article("first-prompt", 18_000_000_000L, AttackIncoming))
            val outputs = listOf(
                article("between-charges", 21_000_000_000L, pulse(ActivePokemonSide.PLAYER)),
                article("after-second", 29_000_000_000L, pulse(ActivePokemonSide.OPPONENT)),
            ).flatMap(inference::accept) + inference.flush()
            assertEquals(setOf("fast-move-use:between-charges", "fast-move-use:after-second"),
                outputs.map { it.payload.useId }.toSet())
        }
    }

    @Test fun `late prior prompt cannot close a genuinely newer charged phase`() {
        val inference = startedInference()
        inference.accept(article("first-used", 20_000_000_000L, ChargeMoveUsedAnnounced))
        inference.accept(article("second-prompt", 22_000_000_000L, GetReadyWitnessed))
        inference.accept(article("late-first-prompt", 18_000_000_000L, AttackIncoming))
        inference.accept(article("inside-second", 23_000_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        assertTrue(inference.flush().isEmpty())
        inference.accept(article("second-used", 24_000_000_000L, ChargeMoveUsedAnnounced))
        inference.accept(article("after-second", 25_000_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        assertEquals(listOf("fast-move-use:after-second"), inference.flush().map { it.payload.useId })
    }

    @Test fun `a new opening after impact starts its own phase even during the previous impact tail`() {
        val inference = startedInference()
        inference.accept(article("first-used", 20_000_000_000L, ChargeMoveUsedAnnounced))
        inference.accept(article("new-prompt", 20_500_000_000L, AttackIncoming))
        inference.accept(article("inside-new-phase", 21_000_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertTrue(inference.flush().isEmpty())
        inference.accept(article("new-used", 24_000_000_000L, ChargeMoveUsedAnnounced))
        inference.accept(article("after-new-phase", 25_000_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertEquals(listOf("fast-move-use:after-new-phase"), inference.flush().map { it.payload.useId })
    }

    @Test fun `late opening cannot borrow an incompatible completed phase across a boundary`() {
        for (boundary in listOf("replacement", "opposite phase", "unfinished phase", "too distant")) {
            val inference = startedInference()
            inference.accept(article("original", 1_000_000_000L, ActivePokemonSpeciesWitnessed(
                ActivePokemonSide.PLAYER, "Turtonator", 776)))
            if (boundary == "replacement") inference.accept(article("replacement", 19_000_000_000L,
                ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, "Camerupt", 323)))
            if (boundary == "opposite phase") inference.accept(article("different-opening", 19_000_000_000L,
                GetReadyWitnessed))
            if (boundary == "unfinished phase") inference.accept(article("unfinished-opening", 5_000_000_000L,
                GetReadyWitnessed))
            inference.accept(article("completed", 20_000_000_000L, ChargeMoveUsedAnnounced))
            val promptAt = if (boundary in setOf("too distant", "unfinished phase")) 1_000_000_001L
                else 18_000_000_000L
            inference.accept(article("older-incoming", promptAt, AttackIncoming))
            // A safe failed association retains the bounded ordinary pause. It
            // must not claim that this unrelated later impact completed it.
            val probeAt = if (promptAt < 10_000_000_000L) 10_000_000_000L else 21_000_000_000L
            inference.accept(article("not-released-by-unrelated-charge", probeAt, pulse(ActivePokemonSide.PLAYER)))
            assertTrue(boundary, inference.flush().isEmpty())
            inference.accept(article("bounded-resumption", 31_000_000_000L, pulse(ActivePokemonSide.PLAYER)))
            assertEquals(boundary, listOf("fast-move-use:bounded-resumption"),
                inference.flush().map { it.payload.useId })
        }
    }

    @Test fun `late opening cannot cross observation restart or revive an ended match`() {
        val restarted = startedInference()
        restarted.accept(article("old-used", 20_000_000_000L, ChargeMoveUsedAnnounced))
        restarted.accept(article("restart", 21_000_000_000L,
            com.example.overdex.battle.custody.ObservationRestartedByUser))
        restarted.accept(article("late-old-prompt", 18_000_000_000L, AttackIncoming))
        restarted.accept(article("new-start", 22_000_000_000L, MatchStarted))
        restarted.accept(article("new-hit", 23_000_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertEquals(listOf("fast-move-use:new-hit"), restarted.flush().map { it.payload.useId })

        val ended = startedInference()
        ended.accept(article("used", 20_000_000_000L, ChargeMoveUsedAnnounced))
        ended.accept(article("end", 21_000_000_000L, MatchEnded(BattleResult.LOSS)))
        ended.accept(article("late-old-prompt", 18_000_000_000L, GetReadyWitnessed))
        ended.accept(article("late-hit", 20_900_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertTrue(ended.flush().isEmpty())
    }

    @Test fun `ignored screen and older attempt damage cannot restart accounting`() {
        val inference = FastMoveUseInference()
        inference.accept(article("ignore", 10_000_000_000L, com.example.overdex.battle.custody.ScreenIgnoredByUser))
        val hit = article("old-hit", 11_000_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, 1f, .9f, .1f))
        inference.accept(hit)
        assertTrue(inference.flush().isEmpty())
        inference.accept(article("restart", 12_000_000_000L, com.example.overdex.battle.custody.ObservationRestartedByUser))
        inference.accept(hit)
        assertTrue(inference.flush().isEmpty())
        inference.accept(hit.copy(id = ArticleId("new-hit"), monotonicTimeNanos = 13_000_000_000L))
        assertEquals(1, inference.flush().size)
    }

    @Test fun `decision timer blocks impacts including late delivery after its clearance`() {
        val inference = startedInference()
        fun timer(seconds: Int?) = com.example.overdex.battle.custody.BattleDecisionTimerObserved(
            seconds, seconds?.toString().orEmpty(), "TEST")
        // The dial may arrive after a noisy HP pulse with a later capture time.
        inference.accept(article("early-noise", 1_100_000_000L, pulse(ActivePokemonSide.PLAYER)))
        inference.accept(article("dial", 1_000_000_000L, timer(4)))
        inference.accept(article("paused", 2_000_000_000L, pulse(ActivePokemonSide.PLAYER)))
        inference.accept(article("clear", 3_000_000_000L, timer(null)))
        inference.accept(article("late-noise", 2_500_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        assertTrue(inference.flush().isEmpty())
        inference.accept(article("real", 3_500_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertEquals("fast-move-use:real", inference.flush().single().payload.useId)
    }

    @Test fun `decision timer cannot suppress the rest of a match if clearance is missed`() {
        val inference = startedInference()
        inference.accept(article("dial", 1_000_000_000L,
            com.example.overdex.battle.custody.BattleDecisionTimerObserved(2, "2", "TEST")))
        inference.accept(article("paused", 3_500_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertTrue(inference.flush().isEmpty())
        inference.accept(article("resumed", 4_500_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertEquals("fast-move-use:resumed", inference.flush().single().payload.useId)
    }

    @Test fun `lingering badge after faint cannot attribute replacement attacks to the corpse`() {
        val inference = startedInference()
        val side = ActivePokemonSide.PLAYER
        inference.accept(article("camerupt", 1_000_000_000L, ActivePokemonSpeciesWitnessed(side, "Camerupt", 323)))
        inference.accept(article("ko", 2_000_000_000L,
            com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed(side, "Camerupt", 323, "BALLS")))
        inference.accept(article("stale-badge", 2_400_000_000L, ActivePokemonSpeciesWitnessed(side, "Camerupt", 323)))
        inference.accept(article("hit", 3_000_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        assertEquals(null, inference.flush().single().payload.attackerSpeciesName)
        inference.accept(article("replacement", 4_000_000_000L, ActivePokemonSpeciesWitnessed(side, "Galvantula", 596)))
        inference.accept(article("hit2", 5_000_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        assertEquals("Galvantula", inference.flush().single().payload.attackerSpeciesName)
    }

    @Test
    fun `audio cue fires at first impact before fusion and is not repeated for corroboration`() {
        val cues = mutableListOf<RealityArticle>()
        val inference = FastMoveUseInference { cues += it }
        inference.accept(article("start", 0, MatchStarted))
        assertTrue(inference.accept(article("pulse", 1_000_000_000L, pulse(ActivePokemonSide.PLAYER))).isEmpty())
        assertEquals(listOf("pulse"), cues.map { it.id.value })
        inference.accept(article("tick", 1_200_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, 1f, .9f, .1f)))
        assertEquals(1, cues.size)
        assertEquals(1, inference.flush().size)
    }

    @Test
    fun `late delivered pre-start measurements cannot become fast moves`() {
        val inference = FastMoveUseInference()
        inference.accept(article("start", 4_000_000_000L, MatchStarted))
        inference.accept(article("old-pulse", 3_500_000_000L, pulse(ActivePokemonSide.PLAYER)))
        inference.accept(article("old-fill", 3_600_000_000L,
            PlayerChargeMoveEnergyFillIncreased(listOf(0f, 0f), listOf(.1f, .1f), listOf(0, 1))))
        assertTrue(inference.flush().isEmpty())
    }

    @Test
    fun `late faint of a previous species does not erase current attack attribution`() {
        val inference = startedInference()
        inference.accept(article("vaporeon", 1_000_000_000L,
            ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, "Vaporeon", 134)))
        inference.accept(article("sealeo-faint", 2_000_000_000L,
            com.example.overdex.battle.custody.ActivePokemonFaintedWitnessed(ActivePokemonSide.OPPONENT, "Sealeo", 364, "BALLS")))
        inference.accept(article("hit", 2_100_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertEquals("Vaporeon", inference.flush().single().payload.attackerSpeciesName)
    }

    @Test
    fun `corroborating recipient measurements become one side-attributed use`() {
        val inference = startedInference()
        inference.accept(article("species", 100, ActivePokemonSpeciesWitnessed(
            ActivePokemonSide.OPPONENT, "Sealeo", 364
        )))

        assertEquals(0, inference.accept(article("pulse", 1_000_000_000, pulse(ActivePokemonSide.PLAYER))).size)
        assertEquals(0, inference.accept(article("visual", 1_120_000_000, visual(ActivePokemonSide.PLAYER))).size)
        assertEquals(0, inference.accept(article("cadence", 1_180_000_000, cadence(ActivePokemonSide.PLAYER))).size)
        val result = inference.accept(article("later", 2_700_000_000, RawTestimony("later"))).single()

        assertEquals(ActivePokemonSide.OPPONENT, result.payload.attackingSide)
        assertEquals(ActivePokemonSide.PLAYER, result.payload.damagedSide)
        assertEquals("Sealeo", result.payload.attackerSpeciesName)
        assertEquals("species", result.payload.appearanceId)
        assertEquals(
            listOf("HP_BORDER_PULSE", "RECIPIENT_VISUAL_ARTIFACT", "HP_BORDER_CADENCE"),
            result.payload.evidenceKinds
        )
        assertEquals(listOf("pulse", "visual", "cadence"), result.predecessorIds.map { it.value })
    }

    @Test
    fun `consecutive one-turn moves remain separate uses`() {
        val inference = startedInference()
        inference.accept(article("first", 1_000_000_000, pulse(ActivePokemonSide.PLAYER)))

        inference.accept(article("second", 1_500_000_000, pulse(ActivePokemonSide.PLAYER)))
        val (first, second) = inference.flush()

        assertNotEquals(first.payload.useId, second.payload.useId)
        assertEquals("fast-move-use:first", first.payload.useId)
        assertEquals("fast-move-use:second", second.payload.useId)
    }

    @Test
    fun `absent aperture output is preserved but is not a fast move use`() {
        val inference = startedInference()

        assertTrue(inference.accept(article(
            "absent",
            1_000_000_000,
            HpBarBorderPulse(ActivePokemonSide.PLAYER, ApertureStatus.ABSENT)
        )).isEmpty())
        assertTrue(inference.flush().isEmpty())
    }

    @Test
    fun `one measured damage tick records one use by the opposite side`() {
        val inference = startedInference()

        inference.accept(article(
            "damage",
            1_000_000_000,
            ActiveHpBarDamageTickMeasured(
                damagedSide = ActivePokemonSide.OPPONENT,
                beforeFraction = 0.72f,
                afterFraction = 0.66f,
                lostFraction = 0.06f
            )
        ))
        val use = inference.accept(article("later", 2_700_000_000, RawTestimony("later"))).single()

        assertEquals(ActivePokemonSide.PLAYER, use.payload.attackingSide)
        assertEquals(ActivePokemonSide.OPPONENT, use.payload.damagedSide)
        assertEquals(listOf("HP_DAMAGE_TICK"), use.payload.evidenceKinds)
    }

    @Test
    fun `simultaneous evidence stays separated by attacker side`() {
        val inference = startedInference()
        inference.accept(article("opponent-hit", 1_000_000_000, pulse(ActivePokemonSide.PLAYER)))
        inference.accept(article("player-hit", 1_050_000_000, pulse(ActivePokemonSide.OPPONENT)))

        val uses = inference.flush().map { it.payload }.sortedBy { it.attackingSide.name }

        assertEquals(listOf(ActivePokemonSide.OPPONENT, ActivePokemonSide.PLAYER), uses.map { it.attackingSide })
    }

    @Test
    fun `match end flushes the final observed use without waiting for another frame`() {
        val inference = startedInference()
        inference.accept(article("last-hit", 1_000_000_000, pulse(ActivePokemonSide.PLAYER)))

        val finalUse = inference.accept(
            article("end", 1_100_000_000, MatchEnded(BattleResult.WIN))
        ).single()

        assertEquals("fast-move-use:last-hit", finalUse.payload.useId)
    }

    @Test
    fun `species change closes the previous appearance before starting the next`() {
        val inference = startedInference()
        inference.accept(article("sneasel", 100, ActivePokemonSpeciesWitnessed(
            ActivePokemonSide.OPPONENT, "Sneasel", 215
        )))
        inference.accept(article("old-hit", 1_000_000_000, pulse(ActivePokemonSide.PLAYER)))

        val oldUse = inference.accept(article("sealeo", 1_100_000_000, ActivePokemonSpeciesWitnessed(
            ActivePokemonSide.OPPONENT, "Sealeo", 364
        ))).single()
        inference.accept(article("new-hit", 1_200_000_000, pulse(ActivePokemonSide.PLAYER)))
        val newUse = inference.flush().single()

        assertEquals("Sneasel", oldUse.payload.attackerSpeciesName)
        assertEquals("sneasel", oldUse.payload.appearanceId)
        assertEquals("Sealeo", newUse.payload.attackerSpeciesName)
        assertEquals("sealeo", newUse.payload.appearanceId)
    }

    @Test
    fun `charged move impact cannot masquerade as a fast move use`() {
        val inference = startedInference()
        inference.accept(article("charge-start", 1_000_000_000, AttackIncoming))
        inference.accept(article("charge-used", 5_000_000_000, ChargeMoveUsedAnnounced))

        assertTrue(inference.accept(article(
            "charged-impact", 5_200_000_000, pulse(ActivePokemonSide.PLAYER)
        )).isEmpty())
        assertTrue(inference.accept(article(
            "resumed-fast", 5_900_000_000, pulse(ActivePokemonSide.PLAYER)
        )).isEmpty())
        val result = inference.accept(article(
            "watermark", 7_600_000_001, RawTestimony("later")
        ))

        assertEquals(1, result.size)
        assertEquals("fast-move-use:resumed-fast", result.single().payload.useId)
    }

    @Test
    fun `idle motion shading and unclassified effects alone cannot establish a use`() {
        val inference = startedInference()
        inference.accept(article("motion", 1_000_000_000, ActiveHpBarMotionCadenceMeasured(
            ActivePokemonSide.PLAYER, 500_000_000, 8f, 4
        )))
        inference.accept(article("fill", 1_100_000_000, PlayerChargeMoveEnergyFillIncreased(
            listOf(0f, 0f), listOf(0.9f, 0.2f), listOf(0, 1)
        )))
        inference.accept(article("effect", 1_200_000_000, visual(ActivePokemonSide.OPPONENT)))

        assertTrue(inference.flush().isEmpty())
    }

    @Test
    fun `supporting motion keeps its provenance but impact determines use time`() {
        val inference = startedInference()
        inference.accept(article("motion", 1_000_000_000, ActiveHpBarMotionCadenceMeasured(
            ActivePokemonSide.PLAYER, 500_000_000, 8f, 4
        )))
        inference.accept(article("hit", 1_200_000_000, pulse(ActivePokemonSide.OPPONENT)))

        val use = inference.flush().single()
        assertEquals("hit", use.observedArticle.id.value)
        assertEquals(listOf("motion", "hit"), use.predecessorIds.map { it.value })
        assertEquals(ActivePokemonSide.PLAYER, use.payload.attackingSide)
    }

    @Test
    fun `countdown charge shading cannot become a pre-start fast move`() {
        val inference = FastMoveUseInference()

        inference.accept(article(
            "countdown-shade",
            900_000_000,
            com.example.overdex.battle.custody.PlayerChargeMoveEnergyFillIncreased(
                beforeBySlot = listOf(0.1f, 0.1f),
                afterBySlot = listOf(0.2f, 0.2f),
                changedSlots = listOf(0, 1)
            )
        ))
        inference.accept(article("start", 1_000_000_000, MatchStarted))

        assertTrue(inference.accept(article("watermark", 1_500_000_001, RawTestimony("later"))).isEmpty())
        assertTrue(inference.flush().isEmpty())
    }

    @Test
    fun `recorded Sealeo HP steps remain nine separate opponent uses`() {
        val inference = startedInference()
        inference.accept(article("sealeo", 36_800_000_000L,
            ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, "Sealeo", 364)))
        val inputs = requireNotNull(javaClass.getResourceAsStream("/battle/oct12/sealeo-damage-steps.tsv"))
            .bufferedReader().useLines { lines -> lines.filterNot { it.startsWith("#") }.map { line ->
                val (id, nanos, before, after) = line.split('\t')
                article(id, nanos.toLong(), ActiveHpBarDamageTickMeasured(
                    ActivePokemonSide.PLAYER, before.toFloat(), after.toFloat(), before.toFloat() - after.toFloat()))
            }.toList() }
        val uses = inputs.flatMap(inference::accept) + inference.flush()
        assertEquals(9, uses.size)
        assertEquals(inputs.map { it.id }, uses.map { it.observedArticle.id })
        assertEquals(inputs.map { it.monotonicTimeNanos }, uses.map { it.observedArticle.monotonicTimeNanos })
        assertTrue(uses.all { it.payload.attackingSide == ActivePokemonSide.OPPONENT && it.payload.attackerSpeciesName == "Sealeo" })
    }

    @Test
    fun `delayed entry request cannot split one hit or erase its known attacker`() {
        val inference = startedInference()
        inference.accept(article("sneasel", 21_000_000_000L,
            ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, "Sneasel", 215)))
        inference.accept(article("tick", 22_914_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, 1f, .95f, .05f)))
        inference.accept(article("request", 23_217_000_000L,
            com.example.overdex.battle.custody.SpeciesCheckMeasured(
                ActivePokemonSide.OPPONENT, 1, "OPENED", "ENTRY", 20_783_000_000L, 0, 1_500_000_000L)))
        inference.accept(article("pulse", 23_345_000_000L, pulse(ActivePokemonSide.PLAYER)))
        val use = inference.flush().single()
        assertEquals("Sneasel", use.payload.attackerSpeciesName)
        assertEquals(setOf("tick", "pulse"), use.predecessorIds.map { it.value }.toSet())
    }

    @Test
    fun `known Incinerate merges staggered flash and HP loss without generating uses from its duration`() {
        val inference = startedInference()
        inference.accept(article("camerupt", 1, ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, "Camerupt", 323)))
        inference.observeIdentity(com.example.overdex.battle.custody.FastMoveIdentified(
            ActivePokemonSide.PLAYER, "Camerupt", "Incinerate", 2_500_000_000L, null, 0,
            "CONFIGURED_PLAYER_TEAM_AND_ACTIVE_SPECIES"))
        assertTrue(inference.accept(article("idle", 50_000_000_000L, RawTestimony("idle"))).isEmpty())
        inference.accept(article("fill", 60_010_000_000L,
            PlayerChargeMoveEnergyFillIncreased(listOf(.1f, .1f), listOf(.2f, .2f), listOf(0, 1))))
        inference.accept(article("tick", 60_311_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .7f, .6f, .1f)))
        inference.accept(article("other-work", 61_100_000_000L, RawTestimony("later receipt")))
        inference.accept(article("pulse", 60_997_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        val use = inference.flush().single()
        assertEquals(60_311_000_000L, use.observedArticle.monotonicTimeNanos)
        assertEquals(setOf("tick", "pulse", "fill"), use.predecessorIds.map { it.value }.toSet())
    }

    @Test
    fun `late delivery corroborates the original hit rather than generating another`() {
        val inference = startedInference()
        inference.accept(article("tick", 1_000_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, .7f, .6f, .1f)))
        assertTrue(inference.accept(article("advanced", 2_100_000_000L, RawTestimony("receipt"))).isEmpty())
        inference.accept(article("late-pulse", 1_200_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertEquals(1, inference.flush().size)
    }

    @Test fun `slow HP receipt gets a corroboration window even after other readers advance`() {
        val inference = startedInference()
        inference.accept(article("greninja", 1, ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, "Greninja", 658)))
        inference.observeIdentity(com.example.overdex.battle.custody.FastMoveIdentified(
            ActivePokemonSide.PLAYER, "Greninja", "Water Shuriken", 1_500_000_000L, null, 0,
            "CONFIGURED_PLAYER_TEAM_AND_ACTIVE_SPECIES"))
        inference.accept(article("newer-frame", 3_200_000_000L, RawTestimony("other reader")))
        assertTrue(inference.accept(article("late-loss", 1_000_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .8f, .7f, .1f))
            .copy(recordedAt = 3_300L)).isEmpty())
        assertTrue(inference.accept(article("newer-frame-2", 3_600_000_000L, RawTestimony("other reader"))).isEmpty())
        inference.accept(article("late-flash", 1_790_000_000L, pulse(ActivePokemonSide.OPPONENT))
            .copy(recordedAt = 3_700L))
        val use = inference.flush().single()
        assertEquals(setOf("late-loss", "late-flash"), use.predecessorIds.map { it.value }.toSet())
        assertEquals(1_000_000_000L, use.observedArticle.monotonicTimeNanos)
    }

    @Test fun `known Water Gun keeps consecutive losses and flashes in their own half second cycles`() {
        val inference = startedInference()
        inference.accept(article("vaporeon", 1, ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, "Vaporeon", 134)))
        inference.observeIdentity(com.example.overdex.battle.custody.FastMoveIdentified(
            ActivePokemonSide.OPPONENT, "Vaporeon", "Water Gun", 500_000_000L, null, 0,
            "ACTIVE_SPECIES_UNIQUE_FAST_MOVE_REFERENCE_KNOWLEDGE"))
        repeat(3) { i ->
            val at = 1_000_000_000L + i * 500_000_000L
            inference.accept(article("loss-$i", at, ActiveHpBarDamageTickMeasured(
                ActivePokemonSide.PLAYER, .9f - i * .1f, .8f - i * .1f, .1f)))
            inference.accept(article("flash-$i", at + 100_000_000L, pulse(ActivePokemonSide.PLAYER)))
        }
        val uses = inference.flush()
        assertEquals(3, uses.size)
        uses.forEachIndexed { i, use ->
            assertEquals(setOf("loss-$i", "flash-$i"), use.predecessorIds.map { it.value }.toSet())
        }
    }

    @Test fun `measured opponent Incinerate combines the recorded staggered damage and pulse pairs`() {
        val inference = startedInference()
        inference.accept(article("camerupt", 1, ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, "Camerupt", 323)))
        inference.observeIdentity(com.example.overdex.battle.custody.FastMoveIdentified(
            ActivePokemonSide.OPPONENT, "Camerupt", "Incinerate", 2_500_000_000L,
            2_414_816_000L, 2, "BORDER_PULSE_CADENCE_AND_REFERENCE_KNOWLEDGE"))
        // Original Moondrop source times from the paired 19:42 battle.
        val uses = mutableListOf<FastMoveUseDerivation>()
        uses += inference.accept(article("loss1", 72_798_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, .5425532f, .3809524f, .1616008f)))
        uses += inference.accept(article("flash1", 73_453_000_000L, pulse(ActivePokemonSide.PLAYER)))
        uses += inference.accept(article("loss2", 75_690_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, .3809524f, .22751322f, .15343916f)))
        uses += inference.accept(article("flash2", 76_296_000_000L, pulse(ActivePokemonSide.PLAYER)))
        uses += inference.flush()
        assertEquals(2, uses.size)
        assertEquals(listOf(setOf("loss1", "flash1"), setOf("loss2", "flash2")),
            uses.map { it.predecessorIds.map { id -> id.value }.toSet() })
    }

    @Test fun `an energy preference alone does not widen opponent hit fusion`() {
        val inference = startedInference()
        inference.accept(article("camerupt", 1, ActivePokemonSpeciesWitnessed(ActivePokemonSide.OPPONENT, "Camerupt", 323)))
        inference.observeIdentity(com.example.overdex.battle.custody.FastMoveIdentified(
            ActivePokemonSide.OPPONENT, "Camerupt", "Incinerate", 2_500_000_000L,
            2_400_000_000L, 2, "BORDER_PULSE_CADENCE_AND_REFERENCE_KNOWLEDGE_HIGHER_ENERGY_TIE_BREAK_ASSUMPTION"))
        inference.accept(article("loss", 72_798_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.PLAYER, .6f, .5f, .1f)))
        inference.accept(article("flash", 73_453_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertEquals(2, inference.flush().size)
    }

    @Test fun `known long duration does not erase distinct compressed impact cycles`() {
        val inference = startedInference()
        inference.accept(article("turtonator", 1, ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, "Turtonator", 776)))
        inference.observeIdentity(FastMoveIdentified(ActivePokemonSide.PLAYER, "Turtonator", "Incinerate",
            2_500_000_000L, null, 0, "CONFIGURED_PLAYER_TEAM_AND_ACTIVE_SPECIES"))
        // Separate losses and onsets may be observed close together after lag.
        // A known duration is a fusion aid, not a minimum-interval deletion rule.
        repeat(2) { i ->
            val at = 1_000_000_000L + i * 420_000_000L
            inference.accept(article("loss-$i", at,
                ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .8f - i * .1f, .7f - i * .1f, .1f)))
            inference.accept(article("flash-$i", at + 100_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        }
        val uses = inference.flush()
        assertEquals(2, uses.size)
        uses.forEachIndexed { i, use ->
            assertEquals(setOf("loss-$i", "flash-$i"), use.predecessorIds.map { it.value }.toSet())
        }
    }

    @Test fun `long move phase allowance does not join evidence beyond half its cycle`() {
        val inference = startedInference()
        inference.accept(article("turtonator", 1, ActivePokemonSpeciesWitnessed(ActivePokemonSide.PLAYER, "Turtonator", 776)))
        inference.observeIdentity(FastMoveIdentified(ActivePokemonSide.PLAYER, "Turtonator", "Incinerate",
            2_500_000_000L, null, 0, "CONFIGURED_PLAYER_TEAM_AND_ACTIVE_SPECIES"))
        inference.accept(article("loss", 1_000_000_000L,
            ActiveHpBarDamageTickMeasured(ActivePokemonSide.OPPONENT, .8f, .7f, .1f)))
        inference.accept(article("later-flash", 2_300_000_000L, pulse(ActivePokemonSide.OPPONENT)))
        assertEquals(2, inference.flush().size)
    }

    @Test
    fun `two pulse onsets 420 ms apart remain separate even without a name`() {
        val inference = startedInference()
        inference.accept(article("pulse1", 1_000_000_000L, pulse(ActivePokemonSide.PLAYER)))
        inference.accept(article("pulse2", 1_420_000_000L, pulse(ActivePokemonSide.PLAYER)))
        assertEquals(2, inference.flush().size)
    }

    private fun startedInference() = FastMoveUseInference().also {
        it.accept(article("start", 0, MatchStarted))
    }

    private fun pulse(damagedSide: ActivePokemonSide) = HpBarBorderPulse(
        barSide = damagedSide,
        status = ApertureStatus.PRESENT,
        peakColorDistance = 0.3f,
        sampleCount = 6
    )

    private fun cadence(damagedSide: ActivePokemonSide) = ActiveHpBarBorderCadenceMeasured(
        damagedBarSide = damagedSide,
        intervalNanos = 500_000_000,
        peakColorDistance = 0.3f,
        sampleCount = 6
    )

    private fun visual(damagedSide: ActivePokemonSide) = FastMoveRecipientVisualArtifactMeasured(
        damagedSide = damagedSide,
        changedPixelFraction = 0.2f,
        meanColorDistance = 0.3f,
        meanRed = 0.8f,
        meanGreen = 0.2f,
        meanBlue = 0.1f,
        centroidX = 0.5f,
        centroidY = 0.5f,
        changedSampleCount = 40
    )

    private fun article(id: String, atNanos: Long, payload: com.example.overdex.battle.custody.TestimonyPayload) =
        RealityArticle(
            id = ArticleId(id),
            perceivedAt = atNanos / 1_000_000,
            recordedAt = atNanos / 1_000_000,
            sourceId = SourceId("TEST"),
            payload = payload,
            matchId = MatchId("match"),
            monotonicTimeNanos = atNanos
        )
}
