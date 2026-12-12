package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import org.junit.Assert.*
import org.junit.Test

class ReplayRecordedFinishingCreditsTest {
    private val use = row("use", 35, ArchivedFastMoveUseObserved("occurrence", "PLAYER", "OPPONENT",
        attackerSpeciesName = "Gallade", evidenceKinds = listOf("HP_DAMAGE_TICK"), basis = "test"))
    private val faint = row("faint", 43, ArchivedActivePokemonFaintedWitnessed("OPPONENT", "Cradily", 346, "count"))
    private val hit = ArchivedFinishingHitCredited("faint", "PLAYER", "Gallade", "OPPONENT", "Cradily",
        "Confusion", "FAST", "use", "SOURCE_LINKED_FAST_MOVE_DAMAGE_TO_ZERO", 35, 36)
    private val ko = ReplayKnockout("OPPONENT", "Cradily", 1, 43, 43, null, listOf("faint"))

    private fun row(id: String, at: Long, p: ArchivedTestimonyPayload, refs: List<String> = emptyList()) =
        ArchivedRealityArticle(id, "match", at, at, if (p is ArchivedFinishingHitCredited) "FINISHING_HIT_INTERPRETER" else "witness",
            p, refs, null, null, null, at)

    private fun decision(id: String, p: ArchivedFinishingHitCredited) =
        row(id, p.landingAtNanos, p, listOf(p.moveArticleId, p.faintArticleId))

    private fun read(rows: List<ArchivedRealityArticle>, losses: List<ReplayKnockout> = listOf(ko),
                     charges: List<ReplayFinishingChargeCandidate> = emptyList(),
                     sameEpisode: (Long, Long) -> Boolean = { first, second -> first == second }) =
        ReplayRecordedFinishingCredits.read(MatchArchive(matchId = "match", articles = rows), losses, charges,
            emptyList(), { side, _ -> if (side == "PLAYER") ReplayCombatant("Gallade", 475, 1)
                else ReplayCombatant("Cradily", 346, 1) }, { _, _ -> 1L }, sameAnnouncementEpisode = sameEpisode)

    @Test fun latestDecisionInLedgerOrderCanWithdrawOrReplaceCreditToTheSameFaint() {
        val first = decision("original", hit)
        val revoked = decision("revoked", hit.copy(valid = false))
        val rows = listOf(use, faint, first, revoked)
        assertTrue(read(rows).isEmpty())
        val reinstated = read(rows + decision("new-credit", hit)).single()
        assertEquals(36L, reinstated.landingAtNanos)
        assertNull(reinstated.reception)
        assertEquals(listOf("use"), reinstated.moveArticleIds)
        assertTrue("new-credit" in reinstated.corroboratingArticleIds)
    }

    @Test fun creditCannotCreateAMissingAttackFaintOrChangeTheRecipient() {
        val credit = decision("credit", hit)
        assertTrue(read(listOf(faint, credit)).isEmpty())
        assertTrue(read(listOf(use, credit)).isEmpty())
        assertTrue(read(listOf(use, faint, credit), emptyList()).isEmpty())
        assertTrue(read(listOf(use, faint, decision("bad-side", hit.copy(damagedSide = "PLAYER")))).isEmpty())
    }

    @Test fun aBadgeFreeAnnouncementCreditKeepsTheSpecificThrowAndCryInReplay() {
        val prior = row("first", 15, ArchivedRawText("X used Psychic!")).copy(sourceId = "ANNOUNCEMENT_WITNESS")
        val finish = prior.copy(articleId = "second", monotonicTimeNanos = 35)
        val cry = row("cry", 36, ArchivedBattleCryLocalized(346, "reference", .94f, 500L, "cry-waveform-v1"))
        val live = hit.copy(moveKind = "CHARGED", moveName = "Psychic", moveArticleId = "second",
            cryArticleId = "cry", basis = com.example.overdex.battle.inference.LiveFinishingHitResolver.LEAD_BANNER)
        val rows = listOf(prior, finish, cry, faint, decision("credit", live).copy(evidenceReferences = listOf("cry")))
        val first = ReplayFinishingChargeCandidate("PLAYER", "Psychic", 10, 15, 16, setOf("first"), true)
        val second = ReplayFinishingChargeCandidate("PLAYER", "Psychic", 30, 35, 36, setOf("second"), true)
        assertEquals(listOf("second"), read(rows, charges = listOf(first, second)).single().moveArticleIds)
        assertTrue(read(rows, charges = listOf(first, second.copy(confirmedBlocked = true))).isEmpty())
        assertTrue(read(rows - cry, charges = listOf(first, second)).isEmpty())
    }

    @Test fun aRepeatMustCiteTheOpeningOfTheSameUnblockedCharge() {
        val opening = row("opening", 32, ArchivedRawText("Gallade used Psychic!")).copy(sourceId = "ANNOUNCEMENT_WITNESS")
        val repeat = opening.copy(articleId = "repeat", monotonicTimeNanos = 35)
        val cue = row("cue", 32, ArchivedChargeMoveUsedAnnounced, listOf("opening"))
        val cry = row("cry", 36, ArchivedBattleCryLocalized(346, "reference", .94f, 500L, "cry-waveform-v1"))
        val reviewed = hit.copy(moveKind = "CHARGED", moveName = "Psychic", moveArticleId = "repeat", cryArticleId = "cry",
            basis = com.example.overdex.battle.inference.LiveFinishingHitResolver.OVERLAPPING_BANNER)
        val decision = decision("credit", reviewed).copy(evidenceReferences = listOf("opening", "cue", "cry"))
        val rows = listOf(opening, repeat, cue, cry, faint, decision)
        val earlier = ReplayFinishingChargeCandidate("PLAYER", "Psychic", 10, 15, 16, setOf("earlier"), true)
        val use = ReplayFinishingChargeCandidate("PLAYER", "Psychic", 25, 32, 36, setOf("opening", "cue"), true)
        val link = read(rows, charges = listOf(earlier, use)) { a, b -> a == 32L && b == 35L }.single()
        assertEquals(32L, link.moveSourceAtNanos)
        assertEquals(setOf("opening", "repeat", "cue"), link.moveArticleIds.toSet())
        assertTrue(read(rows, charges = listOf(earlier, use)).isEmpty())
        assertTrue(read(rows - cue, charges = listOf(use)) { _, _ -> true }.isEmpty())
        assertTrue(read(rows, charges = listOf(earlier, use.copy(confirmedBlocked = true))) { _, _ -> true }.isEmpty())
    }

    @Test fun creditedChargeMustResolveToAnOwnedCompletedThrow() {
        val charge = row("charge", 35, ArchivedChargedMoveEnergySpent("PLAYER", "Gallade", "Psychic", 55, "announced"))
        val decision = decision("credit", hit.copy(moveKind = "CHARGED", moveName = "Psychic", moveArticleId = "charge"))
        val rows = listOf(charge, faint, decision)
        val source = ReplayFinishingChargeCandidate("PLAYER", "Psychic", 25, 35, 36, setOf("charge"), true)
        assertTrue(read(rows, charges = listOf(source.copy(completed = false))).isEmpty())
        assertTrue(read(rows, charges = listOf(source.copy(uniquelyOwned = false))).isEmpty())
        assertTrue(read(rows, charges = listOf(source)).single() is ReplayFinishingChargeAssociation)
    }

    @Test fun aSavedPlayerFaintUsesTheChargedImpactAfterTheIdentityRecheck() {
        val charge = row("charge", 35, ArchivedChargedMoveEnergySpent("OPPONENT", "Cradily", "Grass Knot", 50, "announced"))
        val loss = row("loss", 35, ArchivedActivePokemonFaintedWitnessed("PLAYER", "Gallade", 475, MatchEndAttackCredit.BASIS))
        val credit = ArchivedFinishingHitCredited("loss", "OPPONENT", "Cradily", "PLAYER", "Gallade",
            "Grass Knot", "CHARGED", "charge", MatchEndAttackCredit.BASIS, 35, 35)
        val archive = MatchArchive(matchId = "match", articles = listOf(charge, loss, decision("credited", credit)))
        val knockout = ReplayKnockout("PLAYER", "Gallade", 1, 35, 35, null, listOf("loss"))
        val impact = ReplayFinishingChargeCandidate("OPPONENT", "Grass Knot", 25, 35, 40, setOf("charge"), true)
        fun replay(candidate: ReplayFinishingChargeCandidate, switched: Boolean = false) =
            ReplayRecordedFinishingCredits.read(archive, listOf(knockout), listOf(candidate), emptyList(),
                actorAt = { side, at -> when {
                    side == "OPPONENT" -> ReplayCombatant("Cradily", 346, 1)
                    at >= 40 -> ReplayCombatant("Gallade", 475, 1)
                    else -> null
                } },
                appearanceAt = { side, at -> if (switched && side == "PLAYER" && at >= 40) 39L else 1L })
        val linked = replay(impact).single()
        assertEquals("PLAYER", linked.recipientSide)
        assertEquals("Cradily", linked.attackerSpeciesName)
        assertEquals(40L, linked.landingAtNanos)
        assertEquals(35L, linked.faintSourceAtNanos)
        assertNull(linked.reception)
        assertTrue(replay(impact.copy(confirmedBlocked = true)).isEmpty())
        assertTrue(replay(impact, switched = true).isEmpty())
    }

    @Test fun heardMoveUsesItsOffsetWithinTheClipAndKeepsTheCryBoundSeparateFromMeasuredDamage() {
        val audio = ArchivedFastMoveSoundMeasured(true, 0, 4, 1000f, peakAmplitude = .4f, referenceMatchAccepted = true,
            referenceSearchScopes = listOf(
                ArchivedFastMoveSoundSearchScope("PLAYER", "Gallade", listOf("Confusion")),
                ArchivedFastMoveSoundSearchScope("OPPONENT", "Cradily", listOf("Acid"))),
            referenceCandidates = listOf(
                ArchivedFastMoveSoundCandidate("Confusion", "best", .97f, .95f, 8, 3, 4),
                ArchivedFastMoveSoundCandidate("Acid", "other", .85f, .80f, 8, 3, 4)))
        val clip = row("clip", 30, audio).copy(sourceId = "FAST_MOVE_SOUND_WITNESS")
        val cry = row("cry", 43, ArchivedBattleCryLocalized(346, "reference", .96f, 500, "test"))
        val live = hit.copy(moveArticleId = "clip", moveSourceAtNanos = 35, landingAtNanos = 43,
            basis = com.example.overdex.battle.inference.LiveFinishingHitResolver.CRY_AFTER_AUDIO, cryArticleId = "cry")
        fun replay(link: ArchivedFinishingHitCredited) = read(listOf(clip, cry, faint,
            decision("credit", link).copy(evidenceReferences = listOf("cry"))))
        val link = replay(live).single()
        assertEquals(35L, link.moveSourceAtNanos)
        assertNull(link.reception)
        assertTrue(replay(live.copy(moveSourceAtNanos = 30)).isEmpty())
    }
}
