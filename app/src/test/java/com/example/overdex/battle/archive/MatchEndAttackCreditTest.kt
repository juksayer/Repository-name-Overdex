package com.example.overdex.battle.archive

import com.example.overdex.battle.audio.Pcm16Audio
import com.example.overdex.battle.audio.Pcm16WavEncoder
import com.example.overdex.battle.audio.WavPcm16
import com.example.overdex.battle.audio.statSoundSha256
import com.example.overdex.battle.replay.*
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class MatchEndAttackCreditTest {
    private fun row(id: String, at: Long, payload: ArchivedTestimonyPayload) = ArchivedRealityArticle(
        id, "match", at, at, "TEST", payload, emptyList(), null, at, emptyList(), at)
    private fun decisiveMatch(result: String): MatchArchive {
        val attacker = if (result == "LOSS") "OPPONENT" else "PLAYER"
        val recipient = if (attacker == "PLAYER") "OPPONENT" else "PLAYER"
        return MatchArchive(matchId = "match", articles = listOf(
            row("entry", 1, ArchivedActivePokemonSpeciesWitnessed(recipient, "Vaporeon", 134)),
            row("golbat", 2, ArchivedActivePokemonSpeciesWitnessed(attacker, "Golbat", 42)),
            row("wing", 2, ArchivedFastMoveIdentified(attacker, "Golbat", "Wing Attack", 1_000_000_000, null, 1, "known")),
            row("charge", 30, ArchivedChargedMoveEnergySpent(attacker, "Golbat", "Shadow Ball", 55, "announcement")),
            row("older", 20, ArchivedFastMoveUseObserved("a", attacker, recipient, null, "Golbat", emptyList(), "observed")),
            row("faint", 45, ArchivedActivePokemonFaintedWitnessed(recipient, "Vaporeon", 134, "VERIFIED_RED_TO_EMPTY_HP")),
            row("end", 50, ArchivedMatchEnded(result))))
    }

    @Test fun tieInAttackTimesShieldOrWithdrawalCannotBeResolvedByOrder() {
        for (result in listOf("WIN", "LOSS")) {
            val base = decisiveMatch(result)
            val use = base.articles.single { it.articleId == "older" }.copy(monotonicTimeNanos = 30L)
            val blocked = row("blocked", 31, ArchivedRawText("Blocked!"))
            for (extra in listOf(use, blocked)) {
                for (rows in listOf(base.articles + extra, listOf(extra) + base.articles)) {
                    val input = base.copy(articles = rows)
                    assertTrue(FinishingCreditContract.decisions(MatchEndAttackCredit.resolve(input)).isEmpty())
                }
            }
            val assessed = MatchEndAttackCredit.resolve(base)
            val first = FinishingCreditContract.decisions(assessed).single()
            val withdrawal = first.copy(articleId = "withdrawn", payload =
                (first.payload as ArchivedFinishingHitCredited).copy(valid = false))
            val input = assessed.copy(articles = assessed.articles + withdrawal)
            assertEquals(input, MatchEndAttackCredit.resolve(input))
        }
    }

    @Test fun chargesAndFastMovesCompeteOnSourceTimeWhenFaintAlreadyEstablished() {
        for (outcome in listOf("WIN", "LOSS")) {
            val archive = decisiveMatch(outcome)
            val charged = MatchEndAttackCredit.resolve(archive)
            val credit = charged.articles.mapNotNull { it.payload as? ArchivedFinishingHitCredited }.single()
            assertEquals("charge", credit.moveArticleId)
            val fresh = archive.articles.first { it.articleId == "older" }.copy(articleId = "last", monotonicTimeNanos = 40)
            val withLateRead = archive.copy(articles = archive.articles + fresh)
            val reviewed = MatchEndAttackCredit.resolve(withLateRead)
            assertEquals(withLateRead.articles, reviewed.articles.take(withLateRead.articles.size))
            assertEquals(1, reviewed.articles.count { it.payload is ArchivedActivePokemonFaintedWitnessed })
            assertEquals("last", reviewed.articles.mapNotNull { it.payload as? ArchivedFinishingHitCredited }.single().moveArticleId)
            assertEquals(reviewed, MatchEndAttackCredit.resolve(reviewed))
        }
    }

    @Test fun resultAndAttackDoNotInventAFaintOrCreditOnEitherSide() {
        for (result in listOf("WIN", "LOSS")) {
            val base = decisiveMatch(result)
            val side = if (result == "WIN") "OPPONENT" else "PLAYER"
            val lastBall = if (side == "OPPONENT") ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3)
                else ArchivedPlayerPokeBallCountMeasured(1, 3)
            val source = base.copy(articles = base.articles.filterNot { it.articleId == "faint" } +
                row("last-ball", 25, lastBall))
            assertEquals(source, MatchEndAttackCredit.resolve(source))
        }
    }

    @Test fun fastFinishAtTwoDurationsPlusCaptureGraceIsEligibleButOneNanosecondLaterIsTooLate() {
        for (result in listOf("WIN", "LOSS")) {
            val archive = decisiveMatch(result)
            val rows = archive.articles.filterNot { it.articleId == "charge" }
            val at = requireNotNull(rows.first { it.articleId == "older" }.monotonicTimeNanos)
            val faint = rows.first { it.articleId == "faint" }
            val cutoff = at + 2_000_000_000L + 25_000_000L
            fun atFaint(time: Long, basis: String) = archive.copy(articles = rows.map { row ->
                when (row.articleId) {
                    "faint" -> faint.copy(monotonicTimeNanos = time, recordedAt = time + 2_000_000_000L,
                        payload = (faint.payload as ArchivedActivePokemonFaintedWitnessed).copy(basis = basis))
                    "end" -> row.copy(monotonicTimeNanos = time + 1_000_000_000L)
                    else -> row
                }
            }.reversed())
            val eligible = atFaint(cutoff, "VERIFIED_RED_TO_EMPTY_HP")
            val saved = MatchEndAttackCredit.resolve(eligible)
            assertEquals("older", (saved.articles.last().payload as ArchivedFinishingHitCredited).moveArticleId)
            val late = atFaint(cutoff + 1, "VERIFIED_RED_TO_EMPTY_HP")
            assertEquals(late, MatchEndAttackCredit.resolve(late))

            // A late count is an upper bound, even when the faint identity is settled.
            val side = (faint.payload as ArchivedActivePokemonFaintedWitnessed).side
            val count = atFaint(cutoff + 1, "${side}_POKE_BALL_COUNT_DECREASE")
            assertTrue(MatchEndAttackCredit.resolve(count).articles.last().payload is ArchivedFinishingHitCredited)

            // A saved fallback cannot bypass the same cutoff on review.
            val valid = saved.articles.last()
            val stale = late.copy(articles = late.articles + valid.copy(
                payload = (valid.payload as ArchivedFinishingHitCredited).copy(landingAtNanos = cutoff + 1)))
            val checked = MatchEndAttackCredit.resolve(stale)
            assertEquals(stale.articles, checked.articles.dropLast(1))
            assertFalse((checked.articles.last().payload as ArchivedFinishingHitCredited).valid)
            assertTrue("faint" in checked.articles.last().evidenceReferences.orEmpty())
            assertEquals(checked, MatchEndAttackCredit.resolve(checked))
        }
    }

    @Test fun resultCannotMakeACitedCountDropTerminal() {
        for (outcome in listOf("WIN", "LOSS")) for (previous in 1..3) {
            val archive = decisiveMatch(outcome)
            val side = if (outcome == "WIN") "OPPONENT" else "PLAYER"
            fun count(id: String, at: Long, n: Int) = row(id, at, if (side == "PLAYER")
                ArchivedPlayerPokeBallCountMeasured(n, 3) else ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", n, 3))
                .copy(sourceId = "${side}_POKE_BALLS_WITNESS")
            val cut = archive.copy(articles = archive.articles.map { r ->
                val loss = r.payload as? ArchivedActivePokemonFaintedWitnessed ?: return@map r
                r.copy(payload = loss.copy(basis = "${side}_POKE_BALL_COUNT_DECREASE"),
                    evidenceReferences = listOf("before", "after"))
            } + count("before", 15, previous) + count("after", 45, previous - 1))
            assertEquals(cut, MatchEndAttackCredit.resolve(cut))
        }
    }

    @Test fun zeroDoesNotReplaceLastValidBallOnEitherSide() {
        for (result in listOf("WIN", "LOSS")) {
            val archive = decisiveMatch(result)
            fun balls(count: Int) = if (result == "WIN") ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", count, 3)
                else ArchivedPlayerPokeBallCountMeasured(count, 3)
            val zero = row("invalid-zero", 43, balls(0))
            val clip = row("audio", 44, ArchivedAudioCaptured("test.wav", "hash", 32044, "audio/wav",
                8000, 1, 2_000_000_000L, "TEST", "PLAYBACK_POKEMON_GO"))
            val rows = archive.articles.filterNot { it.articleId == "faint" } + zero + clip
            for (validCount in listOf(null, 1, 2)) {
                val input = archive.copy(articles = (rows + listOfNotNull(
                    validCount?.let { row("last-valid", 41, balls(it)) })).reversed())
                var clipsOffered = 0
                val saved = MatchEndAttackCredit.resolve(input) { clips, _, victim ->
                    assertEquals(134, victim)
                    assertEquals(listOf(clip), clips)
                    clipsOffered += clips.size
                    finalCry(45)
                }
                assertEquals(if (validCount == 1) 1 else 0, clipsOffered)
                assertEquals(input.articles, saved.articles.take(input.articles.size))
                if (validCount == 1) {
                    val decision = saved.articles.last()
                    assertTrue(decision.payload is ArchivedFinishingHitCredited)
                    assertTrue("last-valid" in decision.evidenceReferences.orEmpty())
                    assertFalse("invalid-zero" in decision.evidenceReferences.orEmpty())
                } else {
                    assertEquals(input, saved)
                }
            }
        }
    }

    @Test fun aLateCryPreservesTheFaintAndOnlyANearerMatchedUseGetsCredit() {
        val archive = decisiveMatch("WIN")
        val cryAt = 4_000_000_000L
        val source = archive.copy(articles = archive.articles.filterNot { it.articleId in setOf("faint", "charge") }
            .map { if (it.articleId == "end") it.copy(monotonicTimeNanos = cryAt + 1) else it } +
            row("last-ball", 25, ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3)))
        val unresolved = MatchEndAttackCredit.resolve(source) { _, _, _ -> finalCry(cryAt) }
        assertEquals(source.articles, unresolved.articles.take(source.articles.size))
        assertEquals(cryAt, unresolved.articles.single { it.payload is ArchivedActivePokemonFaintedWitnessed }.monotonicTimeNanos)
        assertTrue(unresolved.articles.none { it.payload is ArchivedFinishingHitCredited })
        assertEquals(unresolved, MatchEndAttackCredit.resolve(unresolved))

        val laterOnset = cryAt - 2_000_000_000L
        val rescued = MatchEndAttackCredit.resolve(source, laterSound = { _, known, _, _ ->
            MatchEndFastSound(ArchivedDepartureFastMoveSoundMeasured(known.moveName, "ref", laterOnset, emptyList()), emptyList())
        }) { _, _, _ -> finalCry(cryAt) }
        val credit = rescued.articles.mapNotNull { it.payload as? ArchivedFinishingHitCredited }.single()
        assertEquals(laterOnset, credit.moveSourceAtNanos)
        assertEquals(cryAt, credit.landingAtNanos)
    }

    private fun finalCry(at: Long) = ReplayPartialCryCandidate(134, at,
        listOf(ReplayAudioFragment("audio", at, "hash", "ref", 0, 0, 200_000_000, .95f)), .2f)

    @Test fun postChargeSurvivalLetsSaveFindTheLaterFastMoveBeforeReplayOpens() {
        val faintAt = 4_600_000_000L
        val fastAt = 3_700_000_000L
        for (outcome in listOf("WIN", "LOSS")) {
            val input = survivedCharge(outcome, faintAt)
            val attacker = if (outcome == "WIN") "PLAYER" else "OPPONENT"
            val recipient = if (outcome == "WIN") "OPPONENT" else "PLAYER"
            val reviewed = MatchEndAttackCredit.resolve(input, laterSound = { _, known, chargeAt, cryAt ->
                assertEquals(attacker, known.side)
                assertEquals("Golbat", known.speciesName)
                assertEquals(30L, chargeAt)
                assertEquals(faintAt, cryAt)
                MatchEndFastSound(ArchivedDepartureFastMoveSoundMeasured("Wing Attack", "ref", fastAt,
                    emptyList()), listOf("audio"))
            }) { _, _, _ -> finalCry(faintAt) }
            assertEquals(input.articles, reviewed.articles.take(input.articles.size))
            assertEquals(1, reviewed.articles.count { it.payload is ArchivedActivePokemonFaintedWitnessed })
            val article = reviewed.articles.single { it.payload is ArchivedFinishingHitCredited }
            val credit = article.payload as ArchivedFinishingHitCredited
            assertEquals(attacker, credit.attackingSide)
            assertEquals(recipient, credit.damagedSide)
            assertEquals("Wing Attack", credit.moveName)
            assertEquals("FAST", credit.moveKind)
            assertEquals(fastAt, credit.moveSourceAtNanos)
            assertEquals(faintAt, credit.landingAtNanos)
            assertTrue("survival" in article.evidenceReferences.orEmpty())
            assertEquals(reviewed, MatchEndAttackCredit.resolve(reviewed))
        }
    }

    @Test fun settledPostChargeHpVetoesTheChargeButAPreImpactBarDoesNot() {
        val faintAt = 4_600_000_000L
        val input = survivedCharge("WIN", faintAt)
        assertEquals(input, MatchEndAttackCredit.resolve(input))
        val unresolved = MatchEndAttackCredit.resolve(input) { _, _, _ -> finalCry(faintAt) }
        assertEquals(1, unresolved.articles.count { it.payload is ArchivedActivePokemonFaintedWitnessed })
        assertTrue(unresolved.articles.none { it.payload is ArchivedFinishingHitCredited })

        val inputWithOtherSideSound = MatchEndAttackCredit.resolve(input, laterSound = { _, _, _, _ ->
            MatchEndFastSound(ArchivedDepartureFastMoveSoundMeasured("Water Gun", "ref", 3_700_000_000,
                emptyList()), listOf("audio"))
        }) { _, _, _ -> finalCry(faintAt) }
        assertEquals(unresolved, inputWithOtherSideSound)

        val beforeImpact = input.copy(articles = input.articles.map {
            if (it.articleId == "survival") it.copy(monotonicTimeNanos = 500_000_000L) else it
        })
        val charged = MatchEndAttackCredit.resolve(beforeImpact) { _, _, _ -> finalCry(faintAt) }
        assertEquals("Shadow Ball", charged.articles.mapNotNull { it.payload as? ArchivedFinishingHitCredited }.single().moveName)
    }

    @Test fun theExistingDepartureCryIsReusedOnlyAcrossAnUninterruptedAppearance() {
        val faintAt = 4_600_000_000L
        val input = survivedCharge("WIN", faintAt)
        val cry = row("localized-cry", faintAt, ArchivedBattleCryLocalized(134, "ref", .97f, 650_000_000, "localized"))
        val faint = row("recorded-faint", faintAt, ArchivedActivePokemonFaintedWitnessed("OPPONENT", "Vaporeon", 134,
            "VERIFIED_RED_TO_EMPTY_HP")).copy(evidenceReferences = listOf(cry.articleId))
        val source = input.copy(articles = input.articles + cry + faint)
        val reviewed = MatchEndAttackCredit.resolve(source, laterSound = { _, _, _, _ ->
            MatchEndFastSound(ArchivedDepartureFastMoveSoundMeasured("Wing Attack", "ref", 3_700_000_000,
                emptyList()), listOf("audio"))
        })
        assertEquals(source.articles, reviewed.articles.take(source.articles.size))
        assertEquals(1, reviewed.articles.count { it.payload is ArchivedBattleCryLocalized })
        assertEquals(1, reviewed.articles.count { it.payload is ArchivedActivePokemonFaintedWitnessed })
        val credit = reviewed.articles.mapNotNull { it.payload as? ArchivedFinishingHitCredited }.single()
        assertEquals(cry.articleId, credit.cryArticleId)
        assertEquals(faint.articleId, credit.faintArticleId)

        val switched = source.copy(articles = source.articles +
            row("returned-golbat", 3_800_000_000L, ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Golbat", 42))
                .copy(sourceId = "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS"))
        assertEquals(switched, MatchEndAttackCredit.resolve(switched, laterSound = { _, _, _, _ ->
            error("The earlier appearance cannot claim the later audio")
        }))
    }

    private fun survivedCharge(outcome: String, faintAt: Long): MatchArchive {
        val archive = decisiveMatch(outcome)
        val side = if (outcome == "WIN") "OPPONENT" else "PLAYER"
        val count = if (outcome == "WIN") ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3)
            else ArchivedPlayerPokeBallCountMeasured(1, 3)
        return archive.copy(articles = (archive.articles.filterNot { it.articleId in setOf("faint", "end") } +
            row("last-ball", 25, count) + liveBar("before-charge", 29, appearance = 1, side = side) +
            liveBar("survival", 3_200_000_000, appearance = 1, side = side) +
            row("audio", 3_650_000_000, ArchivedAudioCaptured("test.wav", "hash", 32044, "audio/wav",
                8000, 1, 2_000_000_000L, "TEST", "PLAYBACK_POKEMON_GO")) +
            row("end", faintAt + 1_000_000_000, ArchivedMatchEnded(outcome))).reversed())
    }

    @Test fun sameAppearanceLivingBarWithdrawsOldFallbackButNotAnotherAppearancesHp() {
        val base = decisiveMatch("WIN")
        val source = base.copy(articles = base.articles.filterNot { it.articleId in setOf("charge", "faint") } +
            row("legacy-faint", 20, ArchivedActivePokemonFaintedWitnessed("OPPONENT", "Vaporeon", 134, MatchEndAttackCredit.BASIS))
                .copy(sourceId = "MATCH_END_INTERPRETER") +
            row("legacy-credit", 20, ArchivedFinishingHitCredited("legacy-faint", "PLAYER", "Golbat",
                "OPPONENT", "Vaporeon", "Wing Attack", "FAST", "older", MatchEndAttackCredit.BASIS, 20, 20, null))
                .copy(sourceId = "FINISHING_HIT_INTERPRETER", evidenceReferences = listOf("end", "legacy-faint", "older")) +
            liveBar("prior", 19, appearance = 1))
        val living = source.copy(articles = source.articles + liveBar("survival", 23, appearance = 1))
        val checked = MatchEndAttackCredit.resolve(living)
        assertEquals(living.articles, checked.articles.dropLast(1))
        assertFalse((checked.articles.last().payload as ArchivedFinishingHitCredited).valid)
        assertTrue("survival" in checked.articles.last().evidenceReferences.orEmpty())
        assertEquals(checked, MatchEndAttackCredit.resolve(checked))
        for (hp in listOf(liveBar("other", 23, appearance = 22),
            liveBar("weak", 23, appearance = 1).copy(confidence = .7f),
            liveBar("unbound", 23, appearance = null))) {
            val noVeto = source.copy(articles = source.articles + hp)
            assertEquals(noVeto, MatchEndAttackCredit.resolve(noVeto))
        }
    }

    private fun liveBar(id: String, at: Long, appearance: Long?, side: String = "OPPONENT") =
        row(id, at, ArchivedCompleteHpBarObserved(side, 300, 500, 490, 515, 672, 1493,
            188, 96, 0, "LIVE_COLOR", null, appearance, 255f, 140f)).copy(confidence = .99f)

    @Test fun savedMoondropMorpekoAndCradilyEndingsDisagreeForTheRightReason() {
        val path = System.getenv("OVERDEX_MORPEKO_REPLAY_FIXTURE")
        val cradily = System.getenv("OVERDEX_NATURAL_CRADILY_REPLAY_FIXTURE")
        assumeTrue("Local Moondrop saves required", path != null && cradily != null)
        fun read(path: String) = File(path).inputStream().use(MatchArchivePackageReader::read)
        val original = read(path!!)
        val reviewed = MatchEndAttackCredit.resolve(original)
        assertEquals(original.articles, reviewed.articles.dropLast(1))
        val withdrawal = reviewed.articles.last()
        val credit = withdrawal.payload as ArchivedFinishingHitCredited
        assertEquals("Morpeko", credit.recipientSpeciesName)
        assertEquals("Incinerate", credit.moveName)
        assertFalse(credit.valid)
        val byId = original.articles.associateBy { it.articleId }
        assertTrue(withdrawal.evidenceReferences.orEmpty().any {
            val hp = byId[it]?.payload as? ArchivedCompleteHpBarObserved
            hp?.liveColumns == 96 && hp.damageColumns == 0
        })
        assertFalse(MatchReplayModel(reviewed).eventMarkers.any {
            it.kind == ReplayEventMarkerKind.FAINT && it.label.contains("Morpeko")
        })
        assertEquals("WIN", (reviewed.articles.single { it.payload is ArchivedMatchEnded }.payload as ArchivedMatchEnded).result)
        val withoutLegacyGuess = original.copy(articles = original.articles.filterNot {
            it.sourceId == "MATCH_END_INTERPRETER" || it.payload is ArchivedFinishingHitCredited
        })
        assertEquals(withoutLegacyGuess, MatchEndAttackCredit.resolve(withoutLegacyGuess))
        val natural = read(cradily!!)
        assertEquals(natural, MatchEndAttackCredit.resolve(natural))
        assertTrue(MatchReplayModel(natural).eventMarkers.any {
            it.kind == ReplayEventMarkerKind.FAINT && it.label.contains("Cradily") && it.label.contains("Razor Leaf")
        })
        assertFalse(MatchReplayModel(natural).hasPlayableSavedFinish(natural))

        // Re-run the save path from the recorded audio, with an invalid read after the valid one-ball badge.
        val savedCredit = natural.articles.single {
            (it.payload as? ArchivedFinishingHitCredited)?.recipientSpeciesName == "Cradily"
        }
        val expected = savedCredit.payload as ArchivedFinishingHitCredited
        val derivedIds = setOf(savedCredit.articleId, expected.faintArticleId, expected.cryArticleId)
        val end = natural.articles.single { it.payload is ArchivedMatchEnded }
        val zero = end.copy(articleId = "test-zero-ball", sourceId = "OPPONENT_POKE_BALLS_WITNESS",
            payload = ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 0, 3))
        val input = natural.copy(articles = natural.articles.filterNot { it.articleId in derivedIds } + zero)
        val rebuilt = ZipFile(cradily).use { zip ->
            MatchEndAttackCredit.resolve(input) { clips, ids, target ->
                val root = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
                val refs = ids.map { id ->
                    val bytes = File(root, "cry_references/pv%03d.wav".format(id)).readBytes()
                    ReplayAudioReference("cry-$id", false, id, statSoundSha256(bytes), WavPcm16.decodeBundledReference(bytes)!!)
                }
                MatchEndAttackCredit.cryFromClips(clips, refs, target) { audio ->
                    zip.getInputStream(zip.getEntry(audio.artifactPath)).use { it.readBytes() }
                }
            }
        }
        assertEquals(input.articles, rebuilt.articles.take(input.articles.size))
        assertEquals(expected, rebuilt.articles.last().payload)
        assertFalse(zero.articleId in rebuilt.articles.last().evidenceReferences.orEmpty())
    }

    @Test fun onlyEndAndDrainedMovesAllowCreditAndLaterUnreadChargeVetoesOlderFastMove() {
        val complete = decisiveMatch("LOSS")
        val raw = complete.copy(articles = complete.articles.filterNot { it.articleId == "charge" } +
            row("incoming", 25, ArchivedAttackIncoming))
        val pending = row("gate-pending", 50, ArchivedRawText("PENDING")).copy(sourceId = MatchEndAttackCredit.GATE_SOURCE)
        val drained = pending.copy(articleId = "gate-drained", recordedAt = pending.recordedAt + 1,
            payload = ArchivedRawText("DRAINED"))
        val withGate = raw.copy(articles = raw.articles + pending + drained)
        val charge = complete.articles.first { it.articleId == "charge" }
        val pendingWithMove = raw.copy(articles = raw.articles + pending + charge)
        assertEquals(pendingWithMove, MatchEndAttackCredit.resolve(pendingWithMove))
        assertEquals(withGate, MatchEndAttackCredit.resolve(withGate))
        assertTrue(MatchEndAttackCredit.needsEndingMoveReview(withGate))
        assertFalse(MatchEndAttackCredit.needsEndingMoveReview(pendingWithMove))
        val ready = pendingWithMove.copy(articles = pendingWithMove.articles + drained)
        assertEquals("charge", MatchEndAttackCredit.resolve(ready).articles
            .mapNotNull { it.payload as? ArchivedFinishingHitCredited }.single().moveArticleId)
        assertFalse(MatchEndAttackCredit.needsEndingMoveReview(ready))
        assertTrue(MatchEndAttackCredit.ready(ready.copy(articles = ready.articles.reversed())))
        val tied = pendingWithMove.copy(articles = pendingWithMove.articles + drained.copy(recordedAt = pending.recordedAt))
        assertTrue(MatchEndAttackCredit.ready(tied.copy(articles = tied.articles.reversed())))
        val conflicting = tied.copy(articles = tied.articles + pending.copy(articleId = "gate-unresolved",
            payload = ArchivedRawText("UNRESOLVED")))
        assertFalse(MatchEndAttackCredit.ready(conflicting))
        assertTrue(MatchEndAttackCredit.needsEndingMoveReview(conflicting))
        val withoutEnd = ready.copy(articles = ready.articles.filterNot { it.payload is ArchivedMatchEnded })
        assertEquals(withoutEnd, MatchEndAttackCredit.resolve(withoutEnd))
    }

    @Test fun originalHydroPumpLossWithdrawsStoredWaterGunGuess() {
        val path = System.getenv("ODX_HYDRO_LOSS_ARCHIVE")
        assumeTrue("Original Hydro Pump loss archive required", path != null)
        ZipFile(path!!).use { zip ->
            val original = MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().readText())
            assertTrue(MatchEndAttackCredit.needsEndingMoveReview(original))
            val reviewed = MatchEndAttackCredit.resolve(original)
            assertEquals(original.articles, reviewed.articles.take(original.articles.size))
            val revisions = reviewed.articles.mapNotNull { it.payload as? ArchivedFinishingHitCredited }
            assertEquals("Water Gun", revisions.last().moveName)
            assertFalse(revisions.last().valid)
            assertEquals(reviewed, MatchEndAttackCredit.resolve(reviewed))
        }
    }

    @Test fun knownOnFieldRecipientCanBeEstablishedByItsOwnAttack() {
        val source = decisiveMatch("WIN")
        val waterGun = row("water", 3, ArchivedFastMoveUseObserved("water", "OPPONENT", "PLAYER", null,
            "Vaporeon", emptyList(), "observed"))
        val archived = source.copy(articles = source.articles.filter { it.articleId != "entry" } + waterGun)
        val decision = MatchEndAttackCredit.resolve(archived).articles.mapNotNull { it.payload as? ArchivedFinishingHitCredited }.single()
        assertEquals("Vaporeon", decision.recipientSpeciesName)
        assertEquals("Golbat", decision.attackerSpeciesName)
        assertEquals("Shadow Ball", decision.moveName)
    }

    @Test fun adjacentClipsSupplyOneCryOnTheirOriginalClock() {
        val random = java.util.Random(77)
        fun noise() = ShortArray(3200) { random.nextInt(32000).toShort() }
        val target = noise()
        fun ref(id: Int, samples: ShortArray) = ReplayAudioReference("cry-$id", false, id, "ref-$id",
            com.example.overdex.battle.audio.Pcm16Audio(8000, 1, samples))
        val refs = listOf(ref(134, target), ref(42, noise()))
        val start = 9_000_000_000L
        val first = ReplayPartialCryRecovery.Window(target.copyOfRange(0, 1600), "first", start, "a")
        val second = ReplayPartialCryRecovery.Window(target.copyOfRange(1600, 3200), "second", start + 200_000_000, "b")
        assertTrue(ReplayPartialCryRecovery.measureWindows(listOf(first), refs).isEmpty())
        val cry = ReplayPartialCryRecovery.measureWindows(listOf(first, second), refs).single()
        assertEquals(134, cry.speciesId)
        assertEquals(start, cry.estimatedOnsetNanos)
        assertEquals(setOf("first", "second"), cry.fragments.map { it.articleId }.toSet())
        assertTrue(ReplayPartialCryRecovery.measureWindows(listOf(first, second.copy(at = start + 900_000_000)), refs).isEmpty())
    }

    private val wholeStart = 10_000_000_000L
    private val wholeOnset = wholeStart + 1_000_000_000L
    private val wholeMoveAt = wholeStart + 800_000_000L
    private val wholeEnd = wholeStart + 3_000_000_000L

    private fun wholeMatch(result: String = "WIN"): MatchArchive {
        val winner = if (result == "WIN") "PLAYER" else "OPPONENT"
        val loser = if (winner == "PLAYER") "OPPONENT" else "PLAYER"
        return MatchArchive(matchId = "match", articles = listOf(
            row("entry", 1_000_000_000L, ArchivedActivePokemonSpeciesWitnessed(loser, "Vaporeon", 134))
                .copy(sourceId = "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS"),
            row("golbat", 1_200_000_000L, ArchivedActivePokemonSpeciesWitnessed(winner, "Golbat", 42)),
            row("last-ball", 3_000_000_000L, if (loser == "OPPONENT")
                ArchivedOpponentBattleResourceCountMeasured("POKE_BALLS", 1, 3) else ArchivedPlayerPokeBallCountMeasured(1, 3)),
            row("identity", 4_000_000_000L, ArchivedFastMoveIdentified(winner, "Golbat", "Wing Attack",
                1_000_000_000L, null, 1, "known")),
            row("use", wholeMoveAt, ArchivedFastMoveUseObserved("wing", winner, loser, null, "Golbat",
                listOf("HP_DAMAGE_TICK"), "observed")),
            row("end", wholeEnd, ArchivedMatchEnded(result)),
        ))
    }

    private fun wholeReferences(): List<ReplayAudioReference> {
        val random = java.util.Random(81)
        // This complete 300 ms cry cannot supply two disjoint 200 ms fragments.
        return listOf(134, 42).map { id -> ReplayAudioReference("cry-$id", false, id, "ref-$id",
            Pcm16Audio(8000, 1, ShortArray(2400) { random.nextInt(32000).toShort() })) }
    }

    private fun wholeClip(id: String, at: Long, reference: ShortArray, offsets: List<Int> = listOf(8000)):
        Pair<ArchivedRealityArticle, ByteArray> {
        val pcm = ShortArray(16000)
        offsets.forEach { reference.copyInto(pcm, it) }
        val bytes = ByteArray(pcm.size * 2)
        pcm.forEachIndexed { index, sample ->
            bytes[index * 2] = sample.toByte()
            bytes[index * 2 + 1] = (sample.toInt() shr 8).toByte()
        }
        val wav = Pcm16WavEncoder.encode(bytes, 8000, 1)
        val sha = statSoundSha256(wav)
        return row(id, at, ArchivedAudioCaptured("artifacts/audio/sha256/$sha.wav", sha, wav.size.toLong(),
            "audio/wav", 8000, 1, 2_000_000_000L, "FINAL_HP_EXCHANGE", "PLAYBACK_POKEMON_GO")) to wav
    }

    @Test fun aCompleteNativeCrySavesOneFinishingDecisionWhenFragmentMatchingCannot() {
        val refs = wholeReferences()
        val clip = wholeClip("full", wholeStart, refs.first().audio.samples)
        val overlap = wholeClip("overlap", wholeStart + 250_000_000L, refs.first().audio.samples, listOf(6000))
        val clips = listOf(clip, overlap)
        val read = clips.associate { (row, bytes) -> (row.payload as ArchivedAudioCaptured).sha256 to bytes }
        val archive = wholeMatch().let { it.copy(articles = (it.articles + clips.map { pair -> pair.first }).reversed()) }
        val reviewed = MatchEndAttackCredit.resolve(archive, checkWholeCry = { audio, ids, target, window ->
            assertEquals(setOf(42, 134), ids)
            assertEquals(wholeMoveAt..wholeEnd, window)
            MatchEndAttackCredit.wholeCryFromClips(audio, refs, target, window) { read[it.sha256] }
        }) { audio, _, target ->
            MatchEndAttackCredit.cryFromClips(audio, refs, target) { read[it.sha256] }.also { assertNull(it) }
        }
        assertEquals(archive.articles, reviewed.articles.take(archive.articles.size))
        val cry = reviewed.articles.single { it.payload is ArchivedBattleCryLocalized }
        assertEquals("match-end-full-waveform-v1", (cry.payload as ArchivedBattleCryLocalized).analysisVersion)
        assertEquals(wholeOnset, cry.monotonicTimeNanos)
        assertTrue(cry.evidenceReferences.orEmpty().single() in setOf("full", "overlap"))
        val faint = reviewed.articles.single { it.payload is ArchivedActivePokemonFaintedWitnessed }
        val credit = reviewed.articles.mapNotNull { it.payload as? ArchivedFinishingHitCredited }.single()
        assertEquals(faint.articleId, credit.faintArticleId)
        assertEquals(cry.articleId, credit.cryArticleId)
        assertEquals("Golbat", credit.attackerSpeciesName)
        assertEquals("Wing Attack", credit.moveName)
        assertEquals("Vaporeon", credit.recipientSpeciesName)
        assertEquals(wholeMoveAt, credit.moveSourceAtNanos)
        assertEquals(wholeOnset, credit.landingAtNanos)
        assertEquals(reviewed, MatchEndAttackCredit.resolve(reviewed))
    }

    @Test fun wholeWaveformChecksOnlyTheTerminalSourceRangeAndRequiresTheFullLineup() {
        val refs = wholeReferences()
        val victim = refs.first()
        fun measure(clip: Pair<ArchivedRealityArticle, ByteArray>, lineup: List<ReplayAudioReference> = refs,
            window: LongRange = wholeMoveAt..wholeEnd) =
            MatchEndAttackCredit.wholeCryFromClips(listOf(clip.first), lineup, 134, window) { clip.second }

        val complete = wholeClip("full", wholeStart, victim.audio.samples)
        assertNotNull(measure(complete))
        assertNull(measure(complete, listOf(victim)))
        assertNull(measure(complete, listOf(victim, refs.last().copy(audio = victim.audio))))
        assertNull(measure(complete, window = (wholeOnset + 1)..wholeEnd))
        assertNull(measure(complete, window = wholeMoveAt..(wholeOnset + 100_000_000)))
        assertNull(measure(wholeClip("early", wholeStart, victim.audio.samples, listOf(2400))))
        assertNull(measure(wholeClip("competitor", wholeStart, refs.last().audio.samples)))
        val distinct = wholeClip("distinct", wholeStart + 1_000_000_000L, victim.audio.samples)
        val wavs = listOf(complete, distinct).associate { (row, bytes) -> (row.payload as ArchivedAudioCaptured).sha256 to bytes }
        assertNull(MatchEndAttackCredit.wholeCryFromClips(listOf(complete.first, distinct.first), refs,
            134, wholeMoveAt..wholeEnd) { wavs[it.sha256] })
    }

    @Test fun aCompleteCryCannotOverrideMirrorsContinuedCombatShieldsOrConcession() {
        val refs = wholeReferences()
        val clip = wholeClip("full", wholeStart, refs.first().audio.samples)
        val disallowed = listOf(
            wholeMatch().let { archive -> archive.copy(articles = archive.articles + row("mirror", wholeOnset - 1,
                ArchivedActivePokemonSpeciesWitnessed("PLAYER", "Vaporeon", 134))) },
            wholeMatch().let { archive -> archive.copy(articles = archive.articles + row("replacement", wholeOnset + 1,
                ArchivedActivePokemonSpeciesWitnessed("OPPONENT", "Sealeo", 364))) },
            wholeMatch().let { archive -> archive.copy(articles = archive.articles + row("still-attacking", wholeOnset + 1,
                ArchivedFastMoveUseObserved("water", "OPPONENT", "PLAYER", null, "Vaporeon", listOf("HP_DAMAGE_TICK"), "observed"))) },
            wholeMatch().let { archive -> archive.copy(articles = archive.articles + listOf(
                row("charge", wholeMoveAt + 1, ArchivedChargedMoveEnergySpent("PLAYER", "Golbat", "Shadow Ball", 55, "announcement")),
                row("block", wholeOnset - 1, ArchivedRawText("Blocked!")).copy(sourceId = "ANNOUNCEMENT_WITNESS"))) },
            wholeMatch("LOSS").let { archive -> archive.copy(articles = archive.articles +
                row("prompt", wholeOnset - 1, ArchivedRawText("Surrender and exit?")).copy(sourceId = "MATCH_OUTCOME_TEXT_WITNESS")) },
        )
        for (input in disallowed) {
            val archive = input.copy(articles = input.articles + clip.first)
            assertEquals(archive, MatchEndAttackCredit.resolve(archive, checkWholeCry = { audio, _, target, window ->
                MatchEndAttackCredit.wholeCryFromClips(audio, refs, target, window) { clip.second }
            }))
        }
    }

    @Test fun originalMoondropFirstOpen() {
        val path = System.getenv("OVERDEX_WING_1638_ARCHIVE")
        assumeTrue("Original 4:38 Moondrop archive required", path != null)
        ZipFile(path!!).use { zip ->
            val original = MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().readText())
            val reviewed = MatchEndAttackCredit.resolve(original, { rows, known, use, cry ->
                laterMatchEndSound(rows, known, use, cry, { name, hash ->
                    val asset = "src/main/assets/fast_move_sounds/017-0_wing_attack.wav"
                    val bytes = listOf(File(asset), File("app", asset)).first { it.isFile }.readBytes()
                    assertEquals(hash, statSoundSha256(bytes))
                    ReplayAudioReference(name, false, null, hash, WavPcm16.decodeBundledReference(bytes)!!)
                }, { p -> zip.getInputStream(zip.getEntry(p.artifactPath)).use { it.readBytes() } })
            }) { clips, ids, target ->
                val root = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
                val refs = ids.map { id ->
                    val bytes = File(root, "cry_references/pv%03d.wav".format(id)).readBytes()
                    ReplayAudioReference("cry-$id", false, id, statSoundSha256(bytes), WavPcm16.decodeBundledReference(bytes)!!)
                }
                MatchEndAttackCredit.cryFromClips(clips, refs, target) { p -> zip.getInputStream(zip.getEntry(p.artifactPath)).use { it.readBytes() } }
            }
            assertEquals(original.articles, reviewed.articles.take(original.articles.size))
            val credit = reviewed.articles.mapNotNull { it.payload as? ArchivedFinishingHitCredited }.single { it.recipientSpeciesName == "Vaporeon" }
            val go = original.articles.single { it.payload == ArchivedMatchStarted }.monotonicTimeNanos!!
            assertTrue("Use the later performance heard in the video", credit.moveSourceAtNanos - go in 75_440_000_000..75_480_000_000)
            assertNotNull("Final cry was captured across the retained clips", credit.cryArticleId)
            // Independently re-read clips around the two Vaporeon cries as Replay does.
            val root = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
            val references = original.articles.mapNotNull { (it.payload as? ArchivedActivePokemonSpeciesWitnessed)?.speciesId }
                .distinct().map { id ->
                    val bytes = File(root, "cry_references/pv%03d.wav".format(id)).readBytes()
                    ReplayAudioReference("cry-$id", false, id, statSoundSha256(bytes), WavPcm16.decodeBundledReference(bytes)!!)
                }
            val partials = original.articles.flatMap { row ->
                val audio = row.payload as? ArchivedAudioCaptured ?: return@flatMap emptyList()
                val at = row.monotonicTimeNanos ?: return@flatMap emptyList()
                if (at - go !in 55_000_000_000L..57_000_000_000L && at - go !in 75_000_000_000L..77_000_000_000L)
                    return@flatMap emptyList()
                val bytes = zip.getInputStream(zip.getEntry(audio.artifactPath)).use { it.readBytes() }
                ReplayPartialCryRecovery.measure(WavPcm16.decode(bytes)!!, row.articleId, at, audio.sha256, references).filter { it.speciesId == 134 }
            }
            val replay = MatchReplayModel(MatchArchiveSerializer.deserialize(MatchArchiveSerializer.serialize(reviewed)),
                audioRecovery = ReplayAudioRecovery(partialCryCandidates = partials))
            val link = replay.finishingAttributions.single { it.recipientSpeciesName == "Vaporeon" }
            assertEquals("Golbat", link.attackerSpeciesName)
            assertEquals("Wing Attack", link.moveName)
            assertEquals(1, replay.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT && it.finishingAttribution == link })
            assertEquals(1, replay.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAST_MOVE && it.finishingAttribution == link })
            val faint = replay.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && it.finishingAttribution == link }
            val cries = replay.eventMarkers.filter { it.kind == ReplayEventMarkerKind.POSSIBLE_CRY }
            val entrance = cries.filter { it.atNanos - go in 55_000_000_000L..57_000_000_000L }
            val departure = cries.filter { kotlin.math.abs(it.atNanos - faint.atNanos) <= 5_000_000L }
            assertTrue("Entrance cry was recovered independently", entrance.isNotEmpty())
            assertTrue("Departure cry was recovered independently", departure.isNotEmpty())
            assertTrue(entrance.all { it.corroboratedFaintId == null })
            assertTrue(departure.all { it.corroboratedFaintId == faint.id && it.label.endsWith("supports faint") })
            val lcd = ReplayEventMarkers.lcdMarkers(replay.eventMarkers)
            assertTrue(lcd.containsAll(entrance))
            assertTrue(departure.none { part -> lcd.any { it.id == part.id } })
            val lcdFaint = lcd.single { it.id == faint.id }
            assertTrue(lcdFaint.sourceArticleIds.containsAll(departure.flatMap { it.sourceArticleIds }))
            assertEquals(link, lcdFaint.finishingAttribution)
            val hit = replay.sceneAt(link.landingAtNanos).fastMoveActions.single { it.finishingAssociation == link }
            assertEquals(1f, hit.progress, 0.0001f)
            val result = reviewed.articles.single { it.payload is ArchivedMatchEnded }.monotonicTimeNanos!!
            var time = link.landingAtNanos + 100_000_000L
            while (time <= result) {
                assertFalse("Opponent kept attacking after the finish", replay.sceneAt(time).fastMoveActions.any { it.side == "OPPONENT" })
                time += 100_000_000L
            }
        }
    }
}
