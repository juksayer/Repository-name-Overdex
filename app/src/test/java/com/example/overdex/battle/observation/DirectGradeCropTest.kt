package com.example.overdex.battle.observation

import com.example.overdex.battle.artifact.CropArtifactReference
import com.example.overdex.battle.custody.*
import com.example.overdex.battle.reality.InMemoryRealityTimeline
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.battle.timeline.observer.ObservationSource
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.data.observation.OcrHeightProfile
import com.example.overdex.data.observation.OcrPriority
import com.example.overdex.model.observation.OcrTextEvidence
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class DirectGradeCropTest {
    @Test fun `accepted grade arms HP while publication waits and remains a single cited reading on restart`() = runBlocking {
        val ledger = InMemoryTestimonyCustody()
        val blocked = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val custody = object : TestimonyCustody by ledger {
            override val testimonyFlow = ledger.testimonyFlow.onEach {
                if (it.payload is CropCaptured) {
                    blocked.complete(Unit)
                    resume.await()
                }
            }
        }
        val match = Match("direct-grade", custody = custody, realityTimeline = InMemoryRealityTimeline(),
            pokemonKnowledge = FakePokemonKnowledge())
        val cues = CopyOnWriteArrayList<AcceptedChargeCaptureCue>()
        val armed = CompletableDeferred<Unit>()
        val detach = match.acceptedChargeCapturePreparation.attach {
            cues.add(it)
            armed.complete(Unit)
        }
        val reads = CopyOnWriteArrayList<RealityArticle>()
        val reader = object : AnnouncementCropReader {
            override suspend fun <T> withReadingTurn(priority: OcrPriority, block: suspend (AnnouncementCropReadingTurn) -> T) =
                block(object : AnnouncementCropReadingTurn {
                    override val nativeReadNanos = 1L
                    override val readCount = 1
                    override suspend fun recognize(article: RealityArticle, profile: OcrHeightProfile): List<OcrTextEvidence> {
                        reads.add(article)
                        return listOf(OcrTextEvidence("RAW", "NICE!", "NICE!", emptyList(), 896, null))
                    }
                })
        }
        val grade = BattleWitnessContracts.qteProgressTextCapture
        val witness = PersistedAnnouncementWitness(reader,
            observerId = ObserverId("QTE_PROGRESS_TEXT_WITNESS", ObservationSource.SCREEN_CAPTURE),
            cropContract = BattleCropContracts.qteProgressText)
        fun capture(at: Long) = ledger.submitTestimony(SourceId(grade.witnessId), CropCaptured(
            CropArtifactReference("artifacts/crops/$at.png", "f".repeat(64), 1),
            BattleCropProvenance(BattleCropContracts.qteProgressText.cropName, 896, 1892,
                BattleCropBounds(100, 400, 700, 500))), 345L, null, emptyList(), at)
        try {
            withTimeout(5000) {
                capture(match.observationAttemptStartedAtNanos - 1)
                val first = capture(System.nanoTime())
                blocked.await()
                witness.start(match)
                armed.await()
                assertTrue(match.realityTimeline.getArticles().none { it.payload is CropCaptured })
                resume.complete(Unit)
                val receipt = ledger.testimonyFlow.first { it.sourceId.id == "QTE_PROGRESS_TEXT_WITNESS" }
                match.awaitEvidenceQueueDrained()
                val original = match.awaitRawArticlePublished(first.sequenceNumber)
                val accepted = match.awaitRawArticlePublished(receipt.sequenceNumber)
                val raw = match.realityTimeline.getArticles().single { it.sourceId.id == "QTE_PROGRESS_TEXT_WITNESS_OCR" }
                assertEquals(original.id.value, cues.single().cropArticleId)
                assertEquals(listOf(original.id.value), raw.evidenceReferences)
                assertEquals(listOf(original.id.value, raw.id.value), accepted.evidenceReferences)
                assertEquals(original.monotonicTimeNanos, accepted.monotonicTimeNanos)
                assertEquals(original.perceivedAt, accepted.perceivedAt)
                witness.stop()
                witness.start(match)
                val next = capture(System.nanoTime())
                ledger.testimonyFlow.first { it.sourceId.id == "QTE_PROGRESS_TEXT_WITNESS" &&
                    it.monotonicTimeNanos == next.monotonicTimeNanos }
                match.awaitEvidenceQueueDrained()
                assertEquals(listOf(first.sequenceNumber, next.sequenceNumber), reads.map { it.sequenceNumber })
                assertEquals(2, cues.size)
                assertEquals(2, ledger.getRecords().count { it.sourceId.id == "QTE_PROGRESS_TEXT_WITNESS" })
            }
        } finally {
            resume.complete(Unit)
            witness.stop()
            detach()
            match.release()
        }
    }
}
