package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedAerialAcePairTest {
    private val archiveDir = File(System.getenv("OVERDEX_NOV22_PAIR_DIR")
        ?: "/mnt/overdex-backup/archives/2026-11-22-paired-1426")
    private val file = archiveDir.listFiles().orEmpty().singleOrNull { it.name.endsWith("d2895133-75c6-47ab-a7b2-34a41d70c3bd.odxmatch.zip") }

    @Test fun missingGoDoesNotHideTheFinalIncomingChargeOrManufactureItsCause() {
        val dir = File(System.getenv("OVERDEX_NOV22_1421_DIR") ?: "/mnt/overdex-backup/archives/2026-11-22-pixel-1421")
        val file = dir.resolve("2026-11-22_14-21-50_3fea080a-e76a-441d-8050-6f2309e7f21a.odxmatch.zip")
        assumeTrue(file.isFile)
        val archive = file.inputStream().use(MatchArchivePackageReader::read)
        val audio = Json.decodeFromString<ReplayAudioRecovery>(javaClass.getResource("/replay/pixel-1421-gourgeist-cries.json")!!.readText())
        val rows = archive.articles
        fun build(evidence: List<ArchivedRealityArticle> = rows, sounds: ReplayAudioRecovery = audio) =
            MatchReplayModel(archive.copy(articles = evidence), speciesIdsByName = mapOf("Jumpluff" to 189, "Gourgeist" to 711),
                audioRecovery = sounds)
        val replay = build()
        val link = replay.finishingChargeAssociations.single { it.moveName == "Aerial Ace" }
        assertEquals("OPPONENT", link.attackingSide)
        assertEquals("Jumpluff", link.attackerSpeciesName)
        assertEquals("Gourgeist", com.example.overdex.battle.BattleSpeciesDisplay.name(link.recipientSpeciesName))
        assertNotNull(replay.matchStartNanos)
        assertNull(link.reception)
        val marker = replay.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && it.finishingAttribution == link }
        assertTrue(marker.faintTiming is ReplayFaintTiming.Cry)
        assertEquals(marker.atNanos, link.landingAtNanos)
        assertEquals(link, replay.sceneAt(marker.atNanos).chargedMoveActions.single { it.moveName == "Aerial Ace" }.finishingAssociation)
        assertTrue(replay.sceneAt(marker.atNanos + 2_000_000_000L).player!!.isFainted)
        assertEquals(link, build(rows.reversed()).finishingChargeAssociations.single { it.moveName == "Aerial Ace" })
        fun unresolved(model: MatchReplayModel) = assertFalse(model.finishingChargeAssociations.any { it.moveName == "Aerial Ace" })
        unresolved(build(sounds = audio.copy(terminalWholeCries = emptyList())))
        unresolved(build(sounds = audio.copy(cries = audio.cries.filter { it.estimatedOnsetNanos >= link.moveSourceAtNanos })))
        val shield = rows.last { it.payload is ArchivedPlayerShieldCountMeasured && it.monotonicTimeNanos!! <= link.moveSourceAtNanos }
        unresolved(build(rows.map { if (it == shield) it.copy(payload = (it.payload as ArchivedPlayerShieldCountMeasured).copy(visibleCount = 1)) else it }))
        val later = link.landingAtNanos + 500_000_000L
        val switch = rows.first { it.payload is ArchivedSpeciesCheckMeasured }
        val rival = rows.first { it.payload is ArchivedFastMoveUseObserved }
        val survivor = rows.last { (it.payload as? ArchivedCompleteHpBarObserved)?.let { p -> p.side == "PLAYER" && p.status == "LIVE_COLOR" } == true }
        for (contrary in listOf(switch.copy(payload = (switch.payload as ArchivedSpeciesCheckMeasured).copy(
            reason = "SWITCH", status = "OPENED", triggerMonotonicNanos = later)), rival, survivor,
            shield.copy(sourceId = "ANNOUNCEMENT_WITNESS", payload = ArchivedRawText("Surrender?")))) {
            unresolved(build(rows + contrary.copy(articleId = "contrary", monotonicTimeNanos = later)))
        }
    }

    @Test fun laterShadowBallHasItsOwnBannerAndPlayerOwner() {
        assumeTrue(file != null)
        val archive = file!!.inputStream().use(MatchArchivePackageReader::read)
        val rows = archive.articles
        val clean = rows.single { it.articleId.startsWith("ed79a594-") }
        val later = rows.single { it.articleId.startsWith("1a27b362-") }
        val at = later.monotonicTimeNanos!!
        val pool = listOf(Move("Shadow Ball", PokemonType.GHOST, 100, 55, false),
            Move("Seed Bomb", PokemonType.GRASS, 55, 45, false))
        fun build(evidence: List<ArchivedRealityArticle>, moves: List<Move> = pool) = MatchReplayModel(
            archive.copy(articles = evidence), chargedMovesBySpeciesName = mapOf(
                "Gourgeist" to moves, "Gourgeist (Average)" to moves))
        val model = build(rows)
        fun laterActions(m: MatchReplayModel) = m.sceneAt(at + 300_000_000L).chargedMoveActions
        val action = laterActions(model).single()
        assertEquals("Shadow Ball", action.moveName)
        assertEquals("PLAYER", action.side)
        assertNull(action.finishingAssociation)
        assertEquals("Shadow Ball", model.sceneAt(clean.monotonicTimeNanos!! + 300_000_000L)
            .chargedMoveActions.single().moveName)
        assertEquals(action, laterActions(build(rows.reversed())).single())
        fun unresolved(m: MatchReplayModel) = assertTrue(laterActions(m).none { it.moveName == "Shadow Ball" })
        unresolved(build(rows - clean))
        unresolved(build(rows - later))
        unresolved(build(rows.map { if (it == later) it.copy(payload = ArchivedRawText("Gourgeist used Shadow B!ore sats")) else it }))
        unresolved(build(rows.map { if (it == later) it.copy(payload = ArchivedRawText("Gourgeist used Shadow Bal! Jumpluff used Aerial Ace!")) else it }))
        unresolved(build(rows, pool + Move("Shadow Bal", PokemonType.GHOST, 100, 55, false)))
    }

    @Test fun onlyTheUnshieldedAerialAceReceivesCredit() {
        assumeTrue(file != null)
        val archive = file!!.inputStream().use(MatchArchivePackageReader::read)
        val go = archive.articles.single { it.payload is ArchivedMatchStarted }.monotonicTimeNanos!!
        val reading = Json.decodeFromString<ReplayAudioRecovery>(javaClass.getResource("/replay/pixel-aerial-ace-cries.json")!!.readText())
        val lights = ZipFile(file).use { zip ->
            archive.articles.filter { it.sourceId == "CHARGED_IMPACT_HP_CAPTURE" && it.monotonicTimeNanos!! > go + 130_000_000_000L }
                .mapNotNull { row ->
                    val crop = row.payload as? ArchivedCropCaptured ?: return@mapNotNull null
                    val image = zip.getInputStream(zip.getEntry(crop.artifactPath)).use(ImageIO::read)
                    ReplayImpactLight.measure(row.articleId, image.width, image.height, image::getRGB)
                }
        }
        assertEquals(listOf(true, false), lights.map { it.hasCore })
        fun replay(rows: List<ArchivedRealityArticle> = archive.articles, light: List<ReplayImpactLight> = lights,
                   audio: ReplayAudioRecovery = reading) = MatchReplayModel(archive.copy(articles = rows),
            speciesIdsByName = mapOf("Jumpluff" to 189, "Gourgeist" to 711),
            chargedMovesBySpeciesName = mapOf("Jumpluff" to listOf(Move("Aerial Ace", PokemonType.FLYING, 55, 40, false))),
            audioRecovery = audio, retainedSliverEvidence = ReplayRetainedSliverEvidence(impactLights = light))
        val model = replay()
        ReplayKoScore.check("Gourgeist second Aerial Ace", model, model.eventMarkers.singleOrNull {
            it.kind == ReplayEventMarkerKind.FAINT && it.side == "PLAYER" && "Gourgeist" in it.label
        }, "Gourgeist", "Jumpluff", "Aerial Ace")
        val second = model.finishingChargeAssociations.single { it.moveName == "Aerial Ace" }
        assertEquals("Jumpluff", second.attackerSpeciesName)
        assertEquals(711, model.sceneAt(second.moveSourceAtNanos).player?.speciesId)
        assertEquals("PLAYER", second.recipientSide)
        assertTrue(second.moveSourceAtNanos - go in 133_000_000_000L..133_010_000_000L)
        assertNull(second.reception)
        for (offset in listOf(132_465_384_215L, 132_629_561_993L, 134_892_428_660L)) {
            assertNull("The original archive did not capture this visual cue", model.sceneAt(go + offset).chargeFinishingVisual)
        }
        val first = model.sceneAt(go + 106_950_000_000L)
        assertNull("A block and an aggregate count drop do not identify this shield spend", first.protectShield)
        assertTrue(first.announcement.orEmpty().contains("blocked", ignoreCase = true))
        assertNull(first.chargedMoveActions.single { it.moveName == "Aerial Ace" }.finishingAssociation)
        assertFalse(first.player!!.isFainted)
        assertEquals(second, model.sceneAt(second.landingAtNanos).chargedMoveActions.single { it.moveName == "Aerial Ace" }.finishingAssociation)
        assertTrue(model.sceneAt(go + 136_000_000_000L).player!!.isFainted)
        assertEquals(1, model.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAINT && it.finishingAttribution == second })
        assertEquals(first, model.sceneAt(go + 106_950_000_000L))
        assertEquals(second, replay(archive.articles.reversed()).finishingChargeAssociations.single { it.moveName == "Aerial Ace" })

        fun noCredit(m: MatchReplayModel) = assertFalse(m.finishingChargeAssociations.any { it.moveName == "Aerial Ace" })
        noCredit(replay(light = lights.take(1)))
        noCredit(replay(light = lights.drop(1)))
        noCredit(replay(audio = reading.copy(cries = reading.cries.filter { it.estimatedOnsetNanos < go + 130_000_000_000L })))
        val hp = archive.articles.last { (it.payload as? ArchivedActiveHpBarMeasured)?.side == "PLAYER" }
        val switch = archive.articles.first { it.payload is ArchivedSpeciesCheckMeasured }
        val at = second.landingAtNanos + 200_000_000L
        for (contrary in listOf(hp, switch.copy(payload = (switch.payload as ArchivedSpeciesCheckMeasured).copy(
            reason = "SWITCH", status = "OPENED", triggerMonotonicNanos = at)), hp.copy(payload = ArchivedRawText("Surrender?")))) {
            noCredit(replay(archive.articles + contrary.copy(articleId = "control", monotonicTimeNanos = at)))
        }
    }
}
