package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.audio.WavPcm16
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedOpponentEntranceTest {
    @Test fun pixelArchiveResolvesOpponentFromCryAndLaterSidedIdentity() {
        val dir = File("/mnt/overdex-backup/archives/2026-11-22-paired-1426")
        val file = dir.listFiles()?.singleOrNull { "d2895133" in it.name && it.extension == "zip" }
        assumeTrue("Requires the Nov 22 Pixel archive", file != null)
        val archive = file!!.inputStream().use(MatchArchivePackageReader::read)
        val ids = mapOf("Jumpluff" to 189, "Gallade" to 475, "Golbat" to 42, "Gourgeist" to 711)
        val fairyWind = Move("Fairy Wind", PokemonType.FAIRY, 3, 9, true, 2)
        val moves = mapOf("Jumpluff" to listOf(fairyWind))
        fun model(audio: ReplayAudioRecovery) = MatchReplayModel(archive, ids, fastMovesBySpeciesName = moves, audioRecovery = audio)
        val baseline = model(ReplayAudioRecovery())
        val go = requireNotNull(baseline.matchStartNanos)
        val windows = baseline.entranceWindows
        val handoff = requireNotNull(windows.singleOrNull { it.confirmation.speciesId == 189 }) { windows.toString() }
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        fun ref(path: String, name: String, id: Int? = null): ReplayAudioReference {
            val bytes = File(assets, path).readBytes()
            return ReplayAudioReference(name, false, id, ReplayRetainedAudioRecovery.sha(bytes), requireNotNull(WavPcm16.decodeBundledReference(bytes)))
        }
        val references = listOf(ref("cry_references/pv475.wav", "Gallade", 475),
            ref("cry_references/pv189.wav", "Jumpluff", 189), ref("fast_move_sounds/584-0_fairy_wind_fast.wav", "Fairy Wind"))
        val clips = ReplayEntranceAudio.clips(archive, windows)
        val sounds = ZipFile(file).use { zip ->
            ReplayEntranceAudio.measure(clips, windows, references, {}) { clip ->
                zip.getInputStream(zip.getEntry(clip.artifactPath)).use { it.readBytes() }
            }
        }
        val evidence = archive.articles.associateBy { it.articleId }
        val arrival = requireNotNull(ReplayEntranceAudio.resolve(handoff, sounds, evidence)) { sounds.toString() }
        assertEquals("Fairy Wind", arrival.move)
        assertNull(ReplayEntranceAudio.resolve(handoff, sounds.filterNot { it.speciesId == 475 }, evidence))
        assertNull(ReplayEntranceAudio.resolve(handoff, sounds.filterNot { it.speciesId == 189 }, evidence))
        val one = sounds.first { it.name == "Fairy Wind" }
        assertNull(ReplayEntranceAudio.resolve(handoff, sounds.filter { it.speciesId != null } + listOf(one, one), evidence)?.move)
        assertNull("Missing cry clip leaves the handoff unresolved", ReplayEntranceAudio.resolve(
            handoff, sounds, evidence - sounds.first { it.speciesId == 189 }.fragment.articleId))
        val mirror = archive.copy(articles = archive.articles.map { row ->
            val slot = row.payload as? ArchivedPlayerTeamSlotConfigured
            if (slot?.slot == 1) row.copy(payload = slot.copy(speciesId = 189, speciesName = "Jumpluff")) else row
        })
        assertTrue(MatchReplayModel(mirror, ids, fastMovesBySpeciesName = moves).entranceWindows.none {
            it.confirmation.speciesId == 189
        })
        val competing = sounds.filter { it.name == "Fairy Wind" }.map { it.copy(name = "Other move") }
        val disputed = handoff.copy(moveNames = handoff.moveNames + "Other move")
        assertNull(ReplayEntranceAudio.resolve(disputed, sounds + competing, evidence)?.move)
        val fixed = model(ReplayAudioRecovery(entranceSounds = sounds))
        for (ms in listOf(83000L, 90000L, 100000L, 83000L)) {
            assertEquals("Opponent at $ms", "Jumpluff", fixed.sceneAt(go + ms * 1_000_000L).opponent?.speciesName)
        }
        assertEquals("Gallade", fixed.sceneAt(go + 78_000_000_000L).opponent?.speciesName)
        val markers = fixed.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAST_MOVE &&
            it.side == "OPPONENT" && it.atNanos - go in 82_000_000_000L..90_000_000_000L }
        assertTrue(markers.toString(), markers.isNotEmpty() && markers.all {
            "Fairy Wind" in it.label && fixed.sceneAt(it.atNanos).opponent?.speciesName == "Jumpluff"
        })
        val attacks = fixed.attackSoundEvents.filter { it.side == "OPPONENT" && it.atNanos-go in 82_000_000_000L..90_000_000_000L }
        assertTrue(attacks.toString(), attacks.isNotEmpty() && attacks.all { it.moveName == "Fairy Wind" &&
            fixed.sceneAt(it.atNanos).opponent?.speciesName == "Jumpluff" })
    }
}
