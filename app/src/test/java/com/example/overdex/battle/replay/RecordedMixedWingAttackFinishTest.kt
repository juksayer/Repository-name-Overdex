package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.ArchivedAudioCaptured
import com.example.overdex.battle.archive.ArchivedFastMoveSoundMeasured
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

class RecordedMixedWingAttackFinishTest {
    @Test fun finalCryAndSideScopedSoundsCreditOnlyTheFinishingWingAttack() {
        val root = File(System.getenv("ODX_MATCH_BACKUPS") ?: "/mnt/overdex-backup/archives", "2026-11-27-moondrop-1959")
        val source = File(root, "2026-11-27_19-59-34_5c050d38-b642-463b-993e-6141ec03c2b0.odxmatch.zip")
        val prepared = File(root, "78404d2f7d84ff8809e77e331568eb999c0f628792c441fdc0e7916c5506c304.json")
        assumeTrue(source.isFile && prepared.isFile)
        val checksum = "e2d512c5f2962c8f5325749d558bb3cdf516f88e159d892a4bce75f83607f9aa"
        assertEquals(checksum, ReplayRetainedAudioRecovery.sha(source.readBytes()))
        val archive = ZipFile(source).use { zip ->
            MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().readText())
        }
        val original = MatchArchiveSerializer.serialize(archive)
        val evidence = Json.decodeFromString<ReplayReviewEvidence>(prepared.readText().substringAfter('\n'))
        val catalog = GameMasterLoader { File("src/main/assets/gamemaster.json").readText() }
        val fast = catalog.allPokemon().associate { pokemon ->
            pokemon.speciesName to pokemon.fastMoves.mapNotNull { key ->
                catalog.getMove(key)?.let { Move(it.name, PokemonType.valueOf(it.type.uppercase()), it.power,
                    it.energyGain, true, it.turns) }
            }
        }
        val ids = catalog.allPokemon().associate { it.speciesName to it.dex }
        fun model(match: MatchArchive, audio: ReplayAudioRecovery = evidence.audio) =
            MatchReplayModel(match, ids, evidence.identities, fastMovesBySpeciesName = fast, audioRecovery = audio,
                retainedSliverEvidence = evidence.retainedSliverEvidence)
        fun vaporeonFaint(model: MatchReplayModel) =
            model.eventMarkers.single { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }

        val replay = model(archive)
        val start = requireNotNull(replay.matchStartNanos)
        val link = replay.finishingFastMoveAssociations.single { it.recipientSpeciesName == "Vaporeon" }
        assertEquals("Golbat", link.attackerSpeciesName)
        assertEquals("Wing Attack", link.moveName)
        assertEquals(78.051, (link.moveSourceAtNanos - start) / 1e9, .002)
        assertNull(link.reception)
        val faint = vaporeonFaint(replay)
        assertEquals(79.086, (faint.atNanos - start) / 1e9, .002)
        assertEquals(link, faint.finishingAttribution)
        assertTrue(replay.sceneAt(link.landingAtNanos).fastMoveActions.any {
            it.moveName == "Wing Attack" && it.progress == 1f && it.finishingAssociation == link
        })
        assertFalse(replay.sceneAt(faint.atNanos - 1).opponent!!.isFainted)
        assertTrue(replay.sceneAt(faint.atNanos).opponent!!.isFainted)
        assertTrue(replay.eventMarkers.none {
            it.kind == ReplayEventMarkerKind.FAST_MOVE && it.side == "OPPONENT" && it.atNanos >= link.landingAtNanos
        })
        assertTrue(replay.sceneAt(faint.atNanos + 600_000_000L).fastMoveActions.none { it.side == "OPPONENT" })
        assertEquals(faint, vaporeonFaint(model(archive.copy(articles = archive.articles.reversed()))))

        val linkedRows = archive.articles.filter { it.articleId in link.moveArticleIds }
        assertEquals(2, linkedRows.count { it.payload is ArchivedAudioCaptured })
        val withheld = linkedRows.first { it.payload is ArchivedFastMoveSoundMeasured }
        val incomplete = model(archive.copy(articles = archive.articles - withheld))
        val ownerOnly = vaporeonFaint(incomplete)
        assertNull(ownerOnly.finishingAttribution)
        assertEquals("Golbat", ownerOnly.lastWitnessedAttack?.attackerSpeciesName)
        assertTrue(ownerOnly.lastWitnessedAttack?.ownerOnly == true)

        val mixed = withheld.payload as ArchivedFastMoveSoundMeasured
        val opponentFit = mixed.referenceCandidates.single { it.moveName == "Water Gun" }
        val overlapped = withheld.copy(payload = mixed.copy(referenceCandidates = mixed.referenceCandidates.map {
            if (it.moveName == "Wing Attack") it.copy(matchingOffsetNanos = opponentFit.matchingOffsetNanos) else it
        }))
        val ambiguous = model(archive.copy(articles = archive.articles.map { if (it == withheld) overlapped else it }))
        assertNull(vaporeonFaint(ambiguous).finishingAttribution)

        val noFinalCry = evidence.audio.copy(cries = evidence.audio.cries.filter { it.estimatedOnsetNanos < link.moveSourceAtNanos })
        assertTrue(model(archive, noFinalCry).eventMarkers.none { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label })
        assertEquals(original, MatchArchiveSerializer.serialize(archive))
        assertEquals(checksum, ReplayRetainedAudioRecovery.sha(source.readBytes()))
    }
}
