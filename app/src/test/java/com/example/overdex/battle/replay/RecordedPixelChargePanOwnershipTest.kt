package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.observation.ActiveHpBarMeasurement
import com.example.overdex.battle.observation.BattleCropBounds
import com.example.overdex.battle.observation.ChargedImpactHpSource
import com.example.overdex.battle.observation.ChargedImpactHpWatchPolicy
import com.example.overdex.battle.observation.CompleteHpBarSample
import com.example.overdex.battle.observation.HpBarFillColor
import com.example.overdex.battle.observation.TrackedTerminalHpBarSample
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Pixel 4 XL, Dec 21 at 10:58. Playback uses only the unedited ZIP. Video times are assertions. */
class RecordedPixelChargePanOwnershipTest {
    private fun recording(): MatchArchive {
        val path = System.getenv("OVERDEX_PIXEL_CHARGE_PAN_ARCHIVE")
        assumeTrue("Set OVERDEX_PIXEL_CHARGE_PAN_ARCHIVE to the original 10:58 Pixel ZIP", path != null)
        return ZipFile(File(requireNotNull(path))).use { zip ->
            zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().use {
                MatchArchiveSerializer.deserialize(it.readText())
            }
        }
    }

    private fun withRecording(check: MatchReplayModel.(Long) -> Unit) {
        val archive = recording()
        val original = MatchArchiveSerializer.serialize(archive)
        val start = archive.articles.single { it.payload is ArchivedMatchStarted }.monotonicTimeNanos!!
        val model = MatchReplayModel(archive)
        model.check(start)
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
    }

    private fun ReplayScene.expectPlayer(name: String, hp: Float) {
        assertEquals(name, player?.speciesName)
        assertEquals("$name HP", hp, requireNotNull(playerHp?.filledFraction), .01f)
    }

    @Test fun liveWatchHoldsSixAttackerReadsAndKeepsBothRecipientReadingsInPublicationOrder() {
        val rows = recording().articles
        val player = ActivePokemonSide.PLAYER
        val watch = ChargedImpactHpWatchPolicy()
        val first = rows.first { it.payload is ArchivedActiveHpBarMeasured }
        val frame = first.payload as ArchivedActiveHpBarMeasured
        val width = requireNotNull(frame.sourceWidth)
        val height = requireNotNull(frame.sourceHeight)
        watch.request(width, height, requireNotNull(first.monotonicTimeNanos))
        val held = mutableMapOf<Long, Long>()
        val accepted = mutableMapOf<Long, HpBarFillColor>()
        val profiles = mutableMapOf<Long, CompleteHpBarSample>()

        // The preparation receipt cites the crop delivered directly to the live reader.
        // For Rock Tomb the interpreted Attack Incoming article arrived after the pan.
        for (row in rows) {
            val at = row.monotonicTimeNanos ?: continue
            when (val p = row.payload) {
                is ArchivedRawText -> if (row.sourceId == "CHARGED_HP_CAPTURE_SCHEDULING" &&
                    p.value.startsWith("stage=EARLY_PREPARATION kind=ATTACK_INCOMING result=PREPARED")) {
                    watch.prepare(player, at, row.evidenceReferences.orEmpty().single())
                }
                ArchivedChargeMoveUsedAnnounced -> watch.impact(at, row.articleId)
                is ArchivedCompleteHpBarObserved -> if (p.side == player.name) {
                    profiles[at] = CompleteHpBarSample(
                        BattleCropBounds(p.barLeft, p.barTop, p.barRight, p.barBottom),
                        requireNotNull(row.confidence), p.interiorColumns, p.liveColumns, p.damageColumns,
                        p.status == "DAMAGE_COLOR" || p.status == "SUSTAINED_DAMAGE_COLOR",
                        p.railBrightness, p.backgroundBrightness,
                    )
                }
                is ArchivedActiveHpBarMeasured -> {
                    val side = ActivePokemonSide.valueOf(p.side)
                    val bar = ActiveHpBarMeasurement(p.barLeft, p.barTop, p.barRight, p.barBottom,
                        p.filledFraction, requireNotNull(row.confidence))
                    when (row.sourceId) {
                        "${p.side}_ACTIVE_HP_BAR_WITNESS" -> watch.seed(side, bar, at)
                        ChargedImpactHpSource.id(player) -> {
                            val request = requireNotNull(watch.request(width, height, at))
                            assertTrue(request.cueArticleIds.containsAll(row.evidenceReferences.orEmpty()))
                            val sequence = requireNotNull(row.sequenceNumber)
                            val dispute = watch.disputedPlayerBar(side, bar, at, profiles[at])
                            if (dispute != null) {
                                held[sequence] = dispute.at
                            } else {
                                val color = HpBarFillColor.valueOf(requireNotNull(p.fillColor))
                                assertTrue(watch.accept(request, TrackedTerminalHpBarSample(bar, color), at))
                                accepted[sequence] = color
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
        assertEquals(setOf(1220L, 3062L, 3064L, 3069L, 4012L, 4031L), held.keys)
        // #1230 completes a newer pair after #1220. Only the #1192/#1194 pair was available then.
        assertEquals(rows.single { it.sequenceNumber == 1194L }.monotonicTimeNanos, held[1220L])
        assertEquals(mapOf(1263L to HpBarFillColor.GREEN, 3127L to HpBarFillColor.EMPTY), accepted)
    }

    @Test fun shieldedAnnihilapeKeepsItsOwnHpThroughThePanAndOnReturn() = withRecording { start ->
        fun at(ms: Long) = sceneAt(start + ms * 1_000_000)
        val pan = at(27_370)
        assertEquals("PLAYER", pan.protectShield?.defendingSide)
        assertEquals("Cradily", pan.opponent?.speciesName)
        assertEquals(.10f, requireNotNull(pan.opponentHp?.filledFraction), .01f)
        pan.expectPlayer("Annihilape", .845f)
        assertNull(pan.playerHp?.damageTrailFraction)
        at(28_720).expectPlayer("Annihilape", .843f)
        at(29_740).expectPlayer("Annihilape", .843f)
        at(30_000).expectPlayer("Annihilape", .773f)
        at(32_100).expectPlayer("Annihilape", .63f)
        at(34_100).expectPlayer("Annihilape", .48f)
        at(142_500).expectPlayer("Annihilape", .48f)
        at(158_870).expectPlayer("Annihilape", .315f)
        assertEquals(pan, at(27_370))
    }

    @Test fun onlyTheFirstIncomingBrutalSwingIsShieldedAndTheSecondHasItsOwnPendingDamage() =
        withRecording { start ->
            fun at(ms: Long) = sceneAt(start + ms * 1_000_000)
            // The player's BLOCKED! at 0:59.842 precedes the second announcement. The shield
            // count did not catch up until 1:05.931, when the camera was already on Runerigus.
            val first = at(56_700)
            first.expectPlayer("Oranguru", .90f)
            assertEquals("PLAYER", first.protectShield?.defendingSide)
            val blocked = first.chargedMoveActions.single()
            assertEquals("Brutal Swing", blocked.moveName)
            assertEquals("OPPONENT", blocked.side)
            assertTrue(blocked.hitsProtectShield)

            val pan = at(65_940)
            pan.expectPlayer("Oranguru", .895f)
            assertEquals("Runerigus", pan.opponent?.speciesName)
            assertNull(pan.playerHp?.damageTrailFraction)
            assertNull(pan.protectShield)
            at(67_050).expectPlayer("Oranguru", .895f)

            // #2453 sees 117 live columns plus 77 pending, not the upper 52% bar from #2414.
            val second = at(67_440)
            val hit = second.chargedMoveActions.single()
            assertEquals("Brutal Swing", hit.moveName)
            assertEquals("OPPONENT", hit.side)
            assertTrue(hit.announcementAtNanos > blocked.announcementAtNanos)
            assertTrue(!hit.hitsProtectShield)
            assertNull(second.protectShield)
            second.expectPlayer("Oranguru", 117f / 250)
            val hp = requireNotNull(second.playerHp)
            assertEquals(194f / 250, requireNotNull(hp.damageTrailFraction), .001f)
            assertTrue(!hp.currentHpConfirmed)
            // Ordinary read #2510 still has six orange columns in the co-timed profile #2508.
            at(68_880).expectPlayer("Oranguru", .456f)
            assertEquals(first, at(56_700))
            assertEquals(second, at(67_440))
        }

    @Test fun repeatedAttackerBarsDoNotDamageOranguruBeforeTheFatalBrutalSwing() = withRecording { start ->
        fun at(ms: Long) = sceneAt(start + ms * 1_000_000)
        val before = at(89_450)
        before.expectPlayer("Oranguru", .365f)
        // Three attacker reads during the pan. The first visible recipient change is at 1:31.101.
        for (time in listOf(90_020L, 90_300L, 90_600L, 91_050L)) {
            val pan = at(time)
            assertEquals("Runerigus", pan.opponent?.speciesName)
            assertEquals(.315f, requireNotNull(pan.opponentHp?.filledFraction), .01f)
            pan.expectPlayer("Oranguru", .365f)
            assertNull(pan.playerHp?.damageTrailFraction)
        }
        val orange = at(91_307)
        assertEquals("Oranguru", orange.player?.speciesName)
        assertNull(orange.playerHp?.filledFraction)
        assertEquals(.36f, requireNotNull(orange.playerHp?.damageTrailFraction), .001f)
        assertTrue(orange.playerHp?.remainingHpUnresolvedAfterImpact == true)
        assertTrue(orange.player?.isFainted == false)
        assertEquals("Brutal Swing", orange.chargedMoveActions.single().moveName)
        val faint = eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && it.side == "PLAYER" }
        assertEquals(92_222L, (faint.sourceAtNanos - start + 500_000) / 1_000_000)
        assertNull(at(93_000).player)
        assertEquals(before, at(89_450))
    }

    @Test fun rockTombLowersCorviknightOnlyAfterTheCameraLeavesRunerigus() = withRecording { start ->
        fun at(ms: Long) = sceneAt(start + ms * 1_000_000)
        for (time in listOf(122_530L, 123_120L, 123_650L)) {
            val pan = at(time)
            assertEquals("Runerigus", pan.opponent?.speciesName)
            assertEquals(.196f, requireNotNull(pan.opponentHp?.filledFraction), .01f)
            pan.expectPlayer("Corviknight", .784f)
            assertNull(pan.playerHp?.damageTrailFraction)
        }
        // The video changes at 2:03.711. The first saved ordinary reading after impact is 2:05.033.
        // The fitted projectile ends at +124.431. The return confirms the
        // amount, while the earlier presentation remains an estimate.
        at(124_420).expectPlayer("Corviknight", .784f)
        val impact = at(124_440)
        impact.expectPlayer("Corviknight", .484f)
        val hp = requireNotNull(impact.playerHp)
        assertEquals(.784f, requireNotNull(hp.damageTrailFraction), .01f)
        assertTrue(hp.damageTimingReconstructed && hp.estimatedBetweenMeasurements && !hp.currentHpConfirmed)
        assertNull(hp.lastDamageSourceAtNanos)
        val after = at(125_040)
        assertNull(after.playerHp?.damageTrailFraction)
        assertTrue(after.playerHp?.estimatedBetweenMeasurements == false)
        assertEquals(impact, at(124_440))
        after.expectPlayer("Corviknight", .484f)
        at(128_430).expectPlayer("Corviknight", .339f)
        at(122_530).expectPlayer("Corviknight", .784f)
        assertEquals(after, at(125_040))
    }
}
