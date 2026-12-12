package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.ArchivedTerminalParticleObservations
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.battle.archive.MatchEndConcession
import com.example.overdex.battle.custody.TerminalParticleSample
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReplayArchivedChargeVisualTest {
    private val f = ArchivedChargeVisualFixture

    @Test fun `three native cues keep separate clocks and cited archive rows`() {
        val initial = f.archive()
        val before = MatchArchiveSerializer.serialize(initial)
        val visual = requireNotNull(resolve(initial))
        assertEquals(f.SIDE, visual.recipientSide)
        assertEquals(f.CONTACT, visual.contactAtNanos)
        assertEquals(f.DAMAGE, visual.firstDamageAtNanos)
        assertEquals(ReplayFaintVisualInterval(f.DEPARTURE, f.CLEAR, contraction = true), visual.departureVisual)
        assertEquals(setOf("live", "particle-0", "particle-1"), visual.contactArticleIds.toSet())
        assertEquals("orange", visual.firstDamageArticleId)
        assertEquals(setOf("particle-5", "particle-6", "particle-7", "particle-8"), visual.departureArticleIds.toSet())
        assertEquals(26f / 192f, requireNotNull(visual.orangeFraction), 0f)
        assertEquals(f.FADE, visual.orangeDisplayUntilNanos)
        val delayed = initial.articles.reversed().mapIndexed { index, article ->
            article.copy(recordedAt = 60_000L + index)
        }
        assertEquals(visual, resolve(initial.copy(articles = delayed + delayed.first { it.articleId == "particle-1" })))
        assertEquals(before, MatchArchiveSerializer.serialize(initial))
    }

    @Test fun `missing obstructed or wrong side contact leaves other native cues intact`() {
        val archive = f.archive()
        val noContact = archive.copy(articles = archive.articles.filterNot { it.articleId == "particle-0" })
        val sourceGap = archive.rewriteParticle("particle-0") { sample -> sample.copy(status = "SOURCE_GAP") }
        val offTarget = archive.rewriteParticle("particle-1") { sample ->
            sample.copy(flashes = sample.flashes.map { it.copy(x = 260.0) })
        }
        val wrongSide = archive.copy(articles = archive.articles.map { article ->
            if (article.articleId != "particle-1") article else article.copy(
                payload = (article.payload as ArchivedTerminalParticleObservations).copy(requestedRecipient = "PLAYER"))
        })
        for (control in listOf(noContact, sourceGap, offTarget, wrongSide)) {
            val visual = requireNotNull(resolve(control))
            assertNull(visual.contactAtNanos)
            assertEquals(f.DAMAGE, visual.firstDamageAtNanos)
            assertEquals(f.DEPARTURE, visual.departureVisual?.startedAtNanos)
        }
    }

    @Test fun `unqualified damage unavailable departure and a surviving column cannot invent their cues`() {
        val archive = f.archive()
        val damage = archive.articles.single { it.articleId == "orange" }
        val uncertain = damage.copy(payload = (damage.payload as ArchivedCompleteHpBarObserved).copy(unmaskedUncertainColumns = 1))
        val lateStart = damage.copy(payload = (damage.payload as ArchivedCompleteHpBarObserved).copy(candidateStartedAtNanos = f.CONTACT))
        for (replacement in listOf(uncertain, lateStart)) {
            val withoutQualifiedOrange = requireNotNull(resolve(archive.copy(articles = archive.articles - damage + replacement)))
            assertNull(withoutQualifiedOrange.contactAtNanos)
            assertNull(withoutQualifiedOrange.firstDamageAtNanos)
            assertEquals(f.DEPARTURE, withoutQualifiedOrange.departureVisual?.startedAtNanos)
        }
        val missingClear = archive.rewriteParticle("particle-8") { it.copy(status = "SOURCE_GAP") }
        val isolatedDeparture = requireNotNull(resolve(missingClear))
        assertEquals(f.CONTACT, isolatedDeparture.contactAtNanos)
        assertEquals(f.DAMAGE, isolatedDeparture.firstDamageAtNanos)
        assertNull(isolatedDeparture.departureVisual)

        val survival = f.row("restored-one-column", f.DEPARTURE + f.MS, f.hp("LIVE_COLOR", live = 1), f.BAR_SOURCE)
        assertNull(resolve(archive.copy(articles = archive.articles + survival)))
        val sameFrameConflict = survival.copy(monotonicTimeNanos = f.DAMAGE)
        val disputed = archive.copy(articles = archive.articles + sameFrameConflict)
        val unambiguousOnly = requireNotNull(resolve(disputed))
        assertNull(unambiguousOnly.contactAtNanos)
        assertNull(unambiguousOnly.firstDamageAtNanos)
        assertEquals(unambiguousOnly, resolve(disputed.copy(articles = disputed.articles.reversed())))
        assertNull(resolve(f.archive(includeVisuals = false)))
        assertNull(resolve(archive, f.credit.copy(recipientAppearanceAtNanos = f.GO + f.MS))?.firstDamageAtNanos)
    }

    @Test fun `presentation preserves one original KO and supports repeatable seeking`() {
        val base = MatchReplayModel(f.archive(includeVisuals = false))
        val candidate = f.archive()
        val model = MatchReplayModel(candidate)
        val link = base.finishingChargeAssociations.single { it.moveSourceAtNanos == f.RELEASE }
        val actual = model.finishingChargeAssociations.single { it.moveSourceAtNanos == f.RELEASE }
        assertEquals(link, actual)
        assertEquals(base.eventMarkers.filter { it.finishingAttribution != null },
            model.eventMarkers.filter { it.finishingAttribution != null })
        val marker = model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && it.finishingAttribution == actual }
        assertEquals(f.FAINT, marker.sourceAtNanos)
        assertEquals(f.ATTACKER, actual.attackerSpeciesName)
        assertEquals(f.RECIPIENT, actual.recipientSpeciesName)

        val blocked = model.sceneAt(f.SHIELD)
        assertNull(blocked.chargeFinishingVisual)
        assertTrue(blocked.chargedMoveActions.none { it.finishingAssociation != null })

        val strike = model.sceneAt(f.CONTACT)
        assertEquals(f.CONTACT, strike.chargeFinishingVisual?.contactAtNanos)
        assertEquals(f.RECIPIENT, strike.opponent?.speciesName)
        assertEquals(26f / 192f, requireNotNull(strike.opponentHp?.filledFraction), 0f)
        assertNull(strike.opponentHp?.damageTrailFraction)
        val projectile = strike.chargedMoveActions.single { it.finishingAssociation == actual }
        assertFalse(projectile.hitsProtectShield)
        assertEquals(1f, ReplayChargePose.at(projectile, player = true).projectileProgress, 0f)

        val orange = model.sceneAt(f.DAMAGE)
        assertEquals(0f, requireNotNull(orange.opponentHp?.filledFraction), 0f)
        assertEquals(26f / 192f, requireNotNull(orange.opponentHp?.damageTrailFraction), 0f)
        assertNull(ReplayCombatantEndPose.at(orange.opponent, f.DAMAGE, false, orange.opponentFaintVisualInterval))

        val empty = model.sceneAt(f.FADE)
        assertEquals(0f, requireNotNull(empty.opponentHp?.filledFraction), 0f)
        assertNull(empty.opponentHp?.damageTrailFraction)

        val midDeparture = (f.DEPARTURE + f.CLEAR) / 2
        val departing = model.sceneAt(midDeparture)
        val pose = requireNotNull(ReplayCombatantEndPose.at(departing.opponent, midDeparture, false,
            departing.opponentFaintVisualInterval))
        assertEquals(.5f, pose.scale, .0001f)
        assertNull(departing.opponentHp)
        val cleared = model.sceneAt(f.CLEAR)
        assertEquals(0f, requireNotNull(ReplayCombatantEndPose.at(cleared.opponent, f.CLEAR, false,
            cleared.opponentFaintVisualInterval)).opacity, 0f)
        assertTrue(model.sceneAt(actual.landingAtNanos).chargedMoveActions.none { it.finishingAssociation == actual })
        assertEquals("WIN", model.sceneAt(f.RESULT).outcome)
        assertEquals(departing, model.sceneAt(midDeparture))
        assertEquals(orange, model.sceneAt(f.DAMAGE))
        assertEquals(strike, model.sceneAt(f.CONTACT))
    }

    @Test fun `coherent orange with an uncertain remainder displays damage without asserting zero HP`() {
        val archive = f.archive()
        val rows = archive.articles.map { article ->
            if (article.articleId != "orange") article else article.copy(payload =
                f.hp("UNRESOLVED_COLOR", damage = 26).copy(unmaskedUncertainColumns = 4, coherentDamageColor = true))
        }
        val input = archive.copy(articles = rows)
        val visual = requireNotNull(resolve(input))
        assertEquals(f.DAMAGE, visual.firstDamageAtNanos)
        assertFalse(visual.orangeHasVerifiedEmptyRemainder)
        val model = MatchReplayModel(input)
        val hp = requireNotNull(model.sceneAt(f.DAMAGE).opponentHp)
        assertNull(hp.filledFraction)
        assertEquals(26f / 192f, requireNotNull(hp.damageTrailFraction), 0f)
        assertEquals(MatchReplayModel(archive).finishingAttributions, model.finishingAttributions)

        val red = f.row("surviving-red-column", f.DEPARTURE + f.MS,
            f.hp("LIVE_COLOR", live = 1), f.BAR_SOURCE)
        val surviving = input.copy(articles = rows + red)
        assertNull(resolve(surviving))
        assertNull(MatchReplayModel(surviving).sceneAt(f.DAMAGE).chargeFinishingVisual)
    }

    @Test fun `a recorded concession preserves the completed charge without assigning finishing visuals`() {
        val archive = f.archive(includeVisuals = false)
        val base = archive.articles.filterNot { it.articleId in setOf("faint", "credit") }.map {
            if (it.articleId == "result") it.copy(sourceId = "BATTLE_INTERPRETER") else it
        }
        val living = f.hp("LIVE_COLOR", live = 26)
        val player = f.row("player-living", f.DEPARTURE - 300 * f.MS,
            living.copy(side = "PLAYER", barLeft = 100, barRight = 300), "COMPLETE_PLAYER_HP_BAR_FRAME_WITNESS")
        val opponent = f.row("opponent-living", f.DEPARTURE - 200 * f.MS,
            living.copy(barLeft = 600, barRight = 800), f.BAR_SOURCE)
        val hash = "a".repeat(64)
        val darkImage = ArchivedCropCaptured("artifacts/crops/sha256/$hash.png", hash, 256, "image/png",
            "AnnouncementCrop", 1080, 2400, 240, 350, 840, 450)
        val darkStart = f.row("dark-start", f.DEPARTURE, darkImage, "ANNOUNCEMENT_CROP_CAPTURE")
        val darkTail = f.row("dark-tail", f.DEPARTURE + 220 * f.MS, darkImage, "ANNOUNCEMENT_CROP_CAPTURE")
        val authored = archive.copy(articles = base + listOf(player, opponent, darkStart, darkTail))
        val saved = MatchEndConcession.resolve(authored, listOf(darkStart.articleId, darkTail.articleId))
        assertEquals("OPPONENT", requireNotNull(MatchEndConcession.saved(saved)).concedingSide)

        val model = MatchReplayModel(saved)
        val result = model.sceneAt(f.RESULT)
        assertEquals(ReplayCorrectionSide.OPPONENT, result.likelyConcession)
        assertEquals("WIN", result.outcome)
        assertTrue(model.finishingChargeAssociations.isEmpty())
        assertTrue(model.eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT })
        assertTrue(model.eventMarkers.any { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && it.sourceAtNanos == f.RELEASE })
        for (time in listOf(f.CONTACT, f.DAMAGE, f.DEPARTURE, f.RESULT)) assertNull(model.sceneAt(time).chargeFinishingVisual)
    }

    @Test fun `December 7 Mimikyu concession keeps WIN and the prior Dedenne faint in the genuine archive`() {
        val path = System.getenv("OVERDEX_REPLAY_CONCESSION_ARCHIVE")
            ?: "/mnt/overdex-backup/archives/overdex-demo-20261207.9ZGqX7/take.wbd85s/" +
                "2026-12-07_08-58-39_58cc1f6e-75be-44e7-9e3e-3eec632d6fdb.odxmatch.zip"
        val input = File(path)
        assumeTrue("The original December 7 concession archive is unavailable", input.isFile)
        val original = "13c3f988b6a06c383c0081b2bb0c42c90e778216e36d97bc1d1431336da79c43"
        assertEquals(original, ReplayRetainedAudioRecovery.sha(input.readBytes()))
        val archive = input.inputStream().use(MatchArchivePackageReader::read)
        val model = MatchReplayModel(archive)
        val result = requireNotNull(model.matchEndNanos)
        val faintMarkers = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT }
        val dedenne = faintMarkers.single { "Dedenne" in it.label }
        assertTrue(dedenne.sourceAtNanos < result)
        assertTrue(faintMarkers.none { "Mimikyu" in it.label })
        assertTrue(model.finishingAttributions.none { it.recipientSpeciesName == "Mimikyu" })
        for (at in listOf(dedenne.sourceAtNanos, (dedenne.sourceAtNanos + result) / 2, result)) {
            assertNull(model.sceneAt(at).chargeFinishingVisual)
        }
        assertEquals("WIN", model.sceneAt(result).outcome)
        assertEquals(original, ReplayRetainedAudioRecovery.sha(input.readBytes()))
    }

    private fun resolve(archive: MatchArchive, credit: ReplayFinishingChargeAssociation = f.credit) =
        ReplayArchivedChargeVisuals.resolve(archive, credit, f.PREPARATION, f.RESULT)

    private fun MatchArchive.rewriteParticle(id: String, update: (TerminalParticleSample) -> TerminalParticleSample,
    ): MatchArchive = copy(articles = articles.map { article ->
        if (article.articleId != id) article else {
            val p = article.payload as ArchivedTerminalParticleObservations
            article.copy(payload = p.copy(samples = p.samples.map(update)))
        }
    })
}
