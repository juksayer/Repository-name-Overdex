package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.audio.StatChangeSoundMatcher
import com.example.overdex.battle.audio.WavPcm16
import com.example.overdex.model.Move
import java.io.File
import java.util.zip.ZipFile
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedShieldCounterTest {
    @Test fun usesOriginalCryClipAndRequiresIndependentBlockAndLoss() {
        val path = System.getenv("OVERDEX_NOV21_HP_FIXTURE")
        assumeTrue(path != null)
        val root = File(requireNotNull(path))
        val file = root.listFiles()!!.single { it.name.endsWith(".odxmatch.zip") }
        val json = Json { ignoreUnknownKeys = true }
        val review = json.decodeFromString<ReplayReviewEvidence>(root.resolve("review.json").readText().substringAfter('\n'))
        val moves = json.decodeFromString<Map<String,List<Move>>>(root.resolve("moves.json").readText())
        val assets = File("src/main/assets")
        fun reference(name: String, speciesId: Int?, path: String): ReplayAudioReference {
            val bytes = assets.resolve(path).readBytes()
            return ReplayAudioReference(name,false,speciesId,ReplayRetainedAudioRecovery.sha(bytes),WavPcm16.decodeBundledReference(bytes)!!)
        }
        val refs = listOf(reference("Confusion",null,"fast_move_sounds/recorded_20261101_confusion_excerpt.wav"),
            reference("Acid",null,"fast_move_sounds/051-0_acid.wav"),
            reference("Cry 346",346,"cry_references/Addressable Assets/pm346.cry.wav"))
        ZipFile(file).use { zip ->
            val archive = MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().readText())
            val byId = archive.articles.associateBy { it.articleId }
            val reading = ReplayEndingAnnouncement("e7240a29-fca6-35b5-a592-b894886d5d6f","Cradily used Grass Knot!","db09b40b-0f53-4f95-ba5e-6e07405e532a")
            val block = byId.getValue(reading.blockedCropId!!).monotonicTimeNanos!!
            val (clipId,request) = ReplayShieldCounter.searches(archive.articles,setOf(block)).entries.single()
            val clip = byId.getValue(clipId)
            val audio = clip.payload as ArchivedAudioCaptured
            val bytes = zip.getInputStream(zip.getEntry(audio.artifactPath)).readBytes()
            assertEquals(audio.sha256,ReplayRetainedAudioRecovery.sha(bytes))
            val mono = StatChangeSoundMatcher.mono8k(WavPcm16.decode(bytes)!!)
            val original = mono.copyOf()
            val effect = requireNotNull(ReplayShieldCounter.measure(request,clip,mono,refs))
            assertEquals("Confusion",effect.effect.moveName)
            // The same residual must be left unnamed if a competing move fits equally well
            // or if one combatant's known reference was unavailable for comparison.
            val competing = refs.map { if (it.name == "Acid") refs.first().copy(name = "Acid") else it }
            assertNull(ReplayShieldCounter.measure(request, clip, mono, competing))
            assertNull(ReplayShieldCounter.measure(request, clip, mono, refs.filterNot { it.name == "Acid" }))
            val capture = clip.monotonicTimeNanos!!
            val alias = reference("Cry 346",346,"cry_references/pv346.wav")
            val recovered = ReplayRetainedAudioRecovery.recover(archive, refs + alias,
                captureWindow=capture..capture, shieldBlockTimes=setOf(block)) { artifact ->
                zip.getInputStream(zip.getEntry(artifact.artifactPath)).readBytes()
            }
            assertEquals(listOf(effect), recovered.cryOverlapEffects)
            val cryOnly = ShortArray(mono.size)
            val offset = ((request.cry.monotonicTimeNanos!!-clip.monotonicTimeNanos!!)*8000/1_000_000_000).toInt()
            StatChangeSoundMatcher.mono8k(refs.last().audio).copyInto(cryOnly, offset)
            assertNull(ReplayShieldCounter.measure(request,clip,cryOnly,refs))
            assertArrayEquals(original,mono)
            fun model(rows: List<ArchivedRealityArticle>, banners: List<ReplayEndingAnnouncement>) = MatchReplayModel(
                archive.copy(articles=rows), mapOf("Cradily" to 346,"Gallade" to 475), review.identities,
                fastMovesBySpeciesName=moves.mapValues { it.value.filter(Move::isFast) },
                chargedMovesBySpeciesName=moves.mapValues { it.value.filterNot(Move::isFast) },
                audioRecovery=review.audio.copy(cryOverlapEffects=listOf(effect)),
                recoveredEndingAnnouncements=banners, retainedSliverEvidence=review.retainedSliverEvidence)
            val repaired = model(archive.articles,listOf(reading))
            val events = repaired.eventMarkers.filter { it.atNanos in (block-2_000_000_000L)..(block+6_000_000_000L) }
            val link = repaired.finishingFastMoveAssociations.singleOrNull { it.recipientSpeciesName == "Cradily" }
            assertTrue("events: ${events.map { it.label to (it.atNanos-block) }}", link != null)
            assertEquals("Gallade", link!!.attackerSpeciesName)
            assertEquals("Confusion", link.moveName)
            assertNull(link.reception)
            assertEquals(request.cry.monotonicTimeNanos, link.landingAtNanos)
            assertEquals(2, events.count { it.kind == ReplayEventMarkerKind.FAST_MOVE && it.label.contains("Acid") && it.inferenceExplanation == null })
            assertTrue(model(archive.articles,listOf(reading.copy(blockedCropId=null))).finishingFastMoveAssociations.none { it.basis == ReplayShieldCounter.BASIS })
            val cryAt = request.cry.monotonicTimeNanos!!
            val liveBar = archive.articles.last { (it.payload as? ArchivedActiveHpBarMeasured)?.side == "OPPONENT" &&
                it.sourceId == "OPPONENT_ACTIVE_HP_BAR_WITNESS" && it.monotonicTimeNanos!! < block }
            val laterLive = liveBar.copy(
                articleId = "control:survived",
                monotonicTimeNanos = cryAt + 100_000_000L,
                payload = (liveBar.payload as ArchivedActiveHpBarMeasured).copy(fillColor = "RED")
            )
            assertTrue(ReplayHpEvidence(archive.articles + laterLive).confirmsLiveHp(laterLive))
            assertTrue(model(archive.articles + laterLive,listOf(reading)).finishingFastMoveAssociations.none { it.basis == ReplayShieldCounter.BASIS })
            val competitor = clip.copy(articleId="control:competing-use",monotonicTimeNanos=cryAt-250_000_000L,
                payload=ArchivedFastMoveUseObserved("other","PLAYER","OPPONENT",attackerSpeciesName="Gallade",
                    evidenceKinds=listOf("HP_DAMAGE_TICK"),basis="CONTROL"))
            assertTrue(model(archive.articles + competitor,listOf(reading)).finishingFastMoveAssociations.none { it.basis == ReplayShieldCounter.BASIS })
            val withoutFaint = archive.articles.filterNot { it.payload is ArchivedActivePokemonFaintedWitnessed ||
                it.payload is ArchivedOpponentBattleResourceCountMeasured }
            assertTrue(model(withoutFaint,listOf(reading)).finishingFastMoveAssociations.none { it.basis == ReplayShieldCounter.BASIS })
        }
    }
}
