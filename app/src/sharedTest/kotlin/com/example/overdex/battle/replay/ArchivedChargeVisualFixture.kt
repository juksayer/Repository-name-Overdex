package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedFinishingHitCredited
import com.example.overdex.battle.archive.ArchivedGetReadyWitnessed
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedTerminalParticleObservations
import com.example.overdex.battle.archive.ArchivedTestimonyPayload
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.custody.TerminalFlashFeature
import com.example.overdex.battle.custody.TerminalParticleFeature
import com.example.overdex.battle.custody.TerminalParticleSample
import com.example.overdex.battle.inference.LiveFinishingHitResolver

internal object ArchivedChargeVisualFixture {
    const val MATCH = "test-archive-charge-visual-cues"
    const val MS = 1_000_000L
    const val GO = 1_000 * MS
    const val SHIELD = 4_500 * MS
    const val PREPARATION = 11_000 * MS
    const val RELEASE = 12_800 * MS
    const val CONTACT = 13_000 * MS
    const val DAMAGE = 13_200 * MS
    const val FADE = 13_800 * MS
    const val DEPARTURE = 14_000 * MS
    const val CLEAR = 14_240 * MS
    const val FAINT = 14_650 * MS
    const val RESULT = 16_000 * MS
    const val MOVE = "Earth Power"
    const val ATTACKER = "Camerupt"
    const val RECIPIENT = "Sealeo"
    const val SIDE = "OPPONENT"
    const val BAR_SOURCE = "COMPLETE_OPPONENT_HP_BAR_FRAME_WITNESS"

    val credit = ReplayFinishingChargeAssociation("PLAYER", ATTACKER, GO, SIDE, RECIPIENT,
        GO, MOVE, RELEASE, FAINT, FAINT, null, listOf("release"), listOf("faint"), emptyList())

    fun archive(includeVisuals: Boolean = true): MatchArchive {
        val base = listOf(
            row("start", GO, ArchivedMatchStarted),
            row("player", GO, ArchivedActivePokemonSpeciesWitnessed("PLAYER", ATTACKER, 323)),
            row("opponent", GO, ArchivedActivePokemonSpeciesWitnessed(SIDE, RECIPIENT, 364)),
            row("first-ready", 3_000 * MS, ArchivedGetReadyWitnessed),
            row("first-charge", 4_000 * MS,
                ArchivedChargedMoveEnergySpent("PLAYER", ATTACKER, MOVE, 55, "ANNOUNCEMENT")),
            row("first-announced", 4_000 * MS, ArchivedChargeMoveUsedAnnounced, refs = listOf("first-charge")),
            row("before-shield", 4_100 * MS, ArchivedOpponentBattleResourceCountMeasured("SHIELDS", 1, 2)),
            row("blocked", SHIELD, ArchivedRawText("BLOCKED!"), "ANNOUNCEMENT_WITNESS"),
            row("after-shield", SHIELD + 100 * MS, ArchivedOpponentBattleResourceCountMeasured("SHIELDS", 0, 2)),
            row("last-ball", 10_900 * MS, ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3)),
            row("prepare", PREPARATION, ArchivedGetReadyWitnessed),
            row("no-shields", PREPARATION + 100 * MS, ArchivedOpponentBattleResourceCountMeasured("SHIELDS", 0, 2)),
            row("release", RELEASE, ArchivedChargedMoveEnergySpent("PLAYER", ATTACKER, MOVE, 55, "ANNOUNCEMENT")),
            row("announcement", RELEASE, ArchivedChargeMoveUsedAnnounced, refs = listOf("release")),
            row("last-red-hp", CONTACT - 60 * MS,
                ArchivedActiveHpBarMeasured(SIDE, 400, 500, 600, 517, 26f / 192f, 1080, 2400, "RED"),
                "OPPONENT_ACTIVE_HP_BAR_WITNESS"),
            row("live", CONTACT - 60 * MS, hp("LIVE_COLOR", live = 26), BAR_SOURCE),
            row("faint", FAINT, ArchivedActivePokemonFaintedWitnessed(SIDE, RECIPIENT, 364, "independent")),
            row("credit", FAINT, ArchivedFinishingHitCredited("faint", "PLAYER", ATTACKER, SIDE, RECIPIENT,
                MOVE, "CHARGED", "release", LiveFinishingHitResolver.TERMINAL_CHARGE, RELEASE, FAINT),
                "FINISHING_HIT_INTERPRETER", listOf("faint", "release")),
            row("result", RESULT, ArchivedMatchEnded("WIN")),
        )
        return MatchArchive(matchId = MATCH, mediaIncluded = false,
            articles = (base + if (includeVisuals) visualRows() else emptyList()).sortedBy { it.monotonicTimeNanos })
    }

    private fun visualRows(): List<ArchivedRealityArticle> {
        val samples = listOf(
            particle(CONTACT - 60 * MS, null, 1, status = "BASELINE"),
            particle(CONTACT, CONTACT - 60 * MS, 2,
                flash = TerminalFlashFeature(500.0, 687.0, 17_000, 168, 126, .80)),
            particle(CONTACT + 60 * MS, CONTACT, 3),
            particle(DAMAGE, CONTACT + 60 * MS, 4),
            particle(DEPARTURE - 60 * MS, DAMAGE, 5),
            particle(DEPARTURE, DEPARTURE - 60 * MS, 6,
                flash = TerminalFlashFeature(500.0, 622.0, 6_000, 100, 80, .75), particles = true),
            particle(DEPARTURE + 60 * MS, DEPARTURE, 7,
                flash = TerminalFlashFeature(500.0, 622.0, 2_300, 60, 50, .77)),
            particle(DEPARTURE + 120 * MS, DEPARTURE + 60 * MS, 8),
            particle(CLEAR, DEPARTURE + 120 * MS, 9),
        )
        return listOf(
            row("orange", DAMAGE, hp("DAMAGE_COLOR", damage = 26, candidate = DAMAGE), BAR_SOURCE),
            row("clear-hp", FADE, hp("VISIBLE_EMPTY"), BAR_SOURCE),
        ) + samples.mapIndexed { index, sample ->
            row("particle-$index", CLEAR + (index + 1) * MS,
                ArchivedTerminalParticleObservations(SIDE, PREPARATION, RESULT, listOf(sample),
                    ended = index == samples.lastIndex, totalSamples = index + 1), "TERMINAL_PARTICLE_WITNESS")
        }
    }

    fun hp(status: String, live: Int = 0, damage: Int = 0, candidate: Long? = null): ArchivedCompleteHpBarObserved =
        ArchivedCompleteHpBarObserved(SIDE, 400, 500, 600, 517, 1080, 2400, 192, live, damage,
            status, candidate, GO, .95f, .15f, unmaskedUncertainColumns = 0)

    fun row(id: String, at: Long, payload: ArchivedTestimonyPayload, source: String = "TEST",
        refs: List<String> = emptyList()): ArchivedRealityArticle = ArchivedRealityArticle(
        id, MATCH, at / MS, at / MS, source, payload, emptyList(), .97f, null, refs, at)

    private fun particle(at: Long, previousAt: Long?, sequence: Long, status: String = "SAMPLED",
        flash: TerminalFlashFeature? = null, particles: Boolean = false): TerminalParticleSample =
        TerminalParticleSample(at, at / MS, previousAt, status, 1080, 2400, listOf(200, 400, 850, 1100),
            8, sequence, MS, if (particles) (0..3).map {
                TerminalParticleFeature(491.0 + it * 6, 620.0, 6, 2, 3, .9, .8, .7, .8)
            } else emptyList(), listOfNotNull(flash))
}
