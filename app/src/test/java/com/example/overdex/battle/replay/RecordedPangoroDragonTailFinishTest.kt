package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.archive.ArchivedTerminalParticleObservations
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchArchiveSerializer
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class RecordedPangoroDragonTailFinishTest {
    @Test fun quagsireDepartureAndDistinctCriesSupportOnlyDragonTail() {
        val root = File(System.getenv("ODX_MATCH_BACKUPS") ?: "/mnt/overdex-backup/archives", "2026-11-28-moondrop-new")
        val source = File(root, "2026-11-27_20-59-42_cc1d31e2-7360-4344-b1d0-f0b0285333c8.odxmatch.zip")
        val prepared = File(root, "cache/7004b91878081252b6379652bb5bb1c1ad83c4e0b96c7957690af8f4cfd7b71c.json")
        assumeTrue(source.isFile && prepared.isFile)
        val checksum = "436827d98a5aeadf8f96c55a7753f38da072f833ea23c945db0fc6ed9db01e53"
        assertEquals(checksum, ReplayRetainedAudioRecovery.sha(source.readBytes()))
        val archive = ZipFile(source).use { zip ->
            MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().readText())
        }
        val original = MatchArchiveSerializer.serialize(archive)
        val evidence = Json.decodeFromString<ReplayReviewEvidence>(prepared.readText().substringAfter('\n'))
        val catalog = GameMasterLoader { File("src/main/assets/gamemaster.json").readText() }
        val pokemon = catalog.allPokemon()
        fun moves(fast: Boolean) = pokemon.associate { species ->
            species.speciesName to (if (fast) species.fastMoves else species.chargedMoves).mapNotNull { key ->
                catalog.getMove(key)?.let { move ->
                    Move(move.name, PokemonType.valueOf(move.type.uppercase()), move.power,
                        if (fast) move.energyGain else kotlin.math.abs(move.energy), fast, if (fast) move.turns else null)
                }
            }
        }
        val fast = moves(true)
        val charged = moves(false)
        val ids = pokemon.associate { it.speciesName to it.dex }
        fun model(match: MatchArchive) = MatchReplayModel(match, ids, evidence.identities,
            fastMovesBySpeciesName = fast, chargedMovesBySpeciesName = charged, audioRecovery = evidence.audio,
            impactEvidence = evidence.impact, lastOpponentFastEvidence = evidence.fastFinish,
            retainedSliverEvidence = evidence.retainedSliverEvidence, recoveredEndingAnnouncements = evidence.endingReview.announcements,
            endingDarkCropIds = evidence.endingReview.darkCropIds)
        fun faints(replay: MatchReplayModel, species: String) =
            replay.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT && it.side == "PLAYER" && species in it.label }

        val replay = model(archive)
        val start = requireNotNull(replay.matchStartNanos)
        val quagsire = faints(replay, "Quagsire").single()
        assertEquals(139.602, (quagsire.atNanos - start) / 1e9, .010)
        val pangoro = faints(replay, "Pangoro").single()
        val credit = replay.finishingFastMoveAssociations.single { it.recipientSpeciesName == "Pangoro" }
        assertEquals("Tyrunt", credit.attackerSpeciesName)
        assertEquals("Dragon Tail", credit.moveName)
        assertEquals(154.688, (credit.moveSourceAtNanos - start) / 1e9, .005)
        assertEquals(155.695, (pangoro.atNanos - start) / 1e9, .002)
        assertNull(credit.reception)
        assertEquals(credit, pangoro.finishingAttribution)
        assertFalse(replay.sceneAt(start + 154_375_000_000L).player!!.isFainted)
        assertTrue(replay.sceneAt(pangoro.atNanos).player!!.isFainted)
        assertTrue(replay.sceneAt(credit.landingAtNanos).fastMoveActions.any {
            it.moveName == "Dragon Tail" && it.progress == 1f && it.finishingAssociation == credit
        })
        assertTrue(replay.finishingAttributions.none { it.moveName == "Dragon Claw" })
        assertEquals(pangoro, faints(model(archive.copy(articles = archive.articles.reversed())), "Pangoro").single())

        val burst = archive.articles.single { row ->
            row.articleId in quagsire.sourceArticleIds && row.payload is ArchivedTerminalParticleObservations
        }
        val noDeparture = model(archive.copy(articles = archive.articles - burst))
        assertTrue(faints(noDeparture, "Quagsire").isEmpty())
        assertTrue(faints(noDeparture, "Pangoro").isEmpty())

        val playerBar = archive.articles.single { it.articleId.startsWith("aa97a67f") }
        assertTrue(playerBar.payload is ArchivedActiveHpBarMeasured)
        val livingBar = playerBar.copy(articleId = "control-living-player-hp",
            monotonicTimeNanos = quagsire.atNanos + 100_000_000L)
        val livingDeparture = model(archive.copy(articles = archive.articles + livingBar))
        assertTrue(faints(livingDeparture, "Quagsire").isEmpty())
        assertTrue(faints(livingDeparture, "Pangoro").isEmpty())
        assertTrue(livingDeparture.finishingAttributions.none { it.recipientSpeciesName == "Pangoro" })

        assertEquals(original, MatchArchiveSerializer.serialize(archive))
        assertEquals(checksum, ReplayRetainedAudioRecovery.sha(source.readBytes()))
    }
}
