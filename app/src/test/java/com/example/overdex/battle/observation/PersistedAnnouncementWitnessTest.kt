package com.example.overdex.battle.observation

import com.example.overdex.battle.artifact.CropArtifactReference
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.GetReadyWitnessed
import com.example.overdex.battle.custody.InMemoryTestimonyCustody
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.custody.TestimonyCustody
import com.example.overdex.battle.custody.TestimonyRecord
import com.example.overdex.battle.reality.InMemoryRealityTimeline
import com.example.overdex.battle.reality.RealityArticle
import com.example.overdex.data.observation.OcrHeightProfile
import com.example.overdex.data.observation.OcrPriority
import com.example.overdex.data.observation.OcrWorkScheduler
import com.example.overdex.model.observation.OcrTextEvidence
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/** Exercises admission, immutable source custody and cancellation without Android/native OCR. */
class PersistedAnnouncementWitnessTest {
    @Test fun `direct reader records two crops while Timeline publication is held`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val ledger = InMemoryTestimonyCustody()
        val custody = object : TestimonyCustody by ledger {
            override val testimonyFlow = flow {
                gate.await()
                emitAll(ledger.testimonyFlow)
            }
        }
        val timeline = InMemoryRealityTimeline()
        val match = Match("direct-announcement-test", custody = custody, realityTimeline = timeline,
            pokemonKnowledge = object : FakePokemonKnowledge() {
                override fun chargedMoveNames() = setOf("rock tomb")
            })
        val at = System.nanoTime() - 1_000_000L
        val recordedText = "Cradily used Rock Tomb!':E"
        val reader = ControlledReader(read = { listOf(text(recordedText)) })
        val witness = PersistedAnnouncementWitness(reader, directCapture = true)
        try {
            witness.start(match)
            for (index in 0..1) {
                val record = ledger.submitTestimony(SourceId(BattleWitnessContracts.announcementCropCapture.witnessId),
                    CropCaptured(CropArtifactReference("artifacts/crops/crop-$index.png", "a".repeat(64), 1),
                        BattleCropProvenance("AnnouncementCrop", 1080, 2400, BattleCropBounds(100, 400, 900, 600))),
                    987L + index, null, emptyList(), at + index)
                match.offerAnnouncementCrop(record)
                reader.request(index).admit.complete(Unit)
                await { ledger.getRecords().filterIsInstance<TestimonyRecord>()
                    .count { it.sourceId.id == "ANNOUNCEMENT_WITNESS" } == index + 1 }
            }
            assertTrue(timeline.getArticles().isEmpty())
            gate.complete(Unit)
            withTimeout(5_000) { match.awaitAcceptedEvidencePublished() }
            val articles = timeline.getArticles()
            val byId = articles.associateBy { it.id.value }
            val accepted = articles.filter { it.sourceId.id == "ANNOUNCEMENT_WITNESS" }
            assertEquals(2, accepted.size)
            accepted.forEach { row ->
                assertEquals("Cradily used Rock Tomb!", (row.payload as RawTestimony).data)
                val (cropId, rawId) = row.evidenceReferences.orEmpty()
                val crop = byId.getValue(cropId)
                val raw = byId.getValue(rawId)
                assertEquals(recordedText, (raw.payload as RawTestimony).data)
                assertEquals(crop.monotonicTimeNanos, row.monotonicTimeNanos)
                assertEquals(crop.perceivedAt, row.perceivedAt)
            }
        } finally {
            gate.complete(Unit)
            witness.stop()
            match.release()
        }
    }

    @Test fun `protected impact frame survives ordinary ingress overflow and keeps original evidence clock`() = runBlocking {
        val custody = InMemoryTestimonyCustody()
        val timeline = InMemoryRealityTimeline()
        val match = Match("protected-announcement-test", custody = custody, realityTimeline = timeline,
            pokemonKnowledge = FakePokemonKnowledge())
        val at = System.nanoTime() - 3_000_000_000L
        fun deliver(label: String, millis: Long, paired: Boolean, rank: TransientTextProbe.Reading? = null) {
            val capture = if (paired) BattleWitnessContracts.chargedImpactAnnouncementCapture
                else BattleWitnessContracts.announcementCropCapture
            val record = custody.submitTestimony(SourceId(capture.witnessId),
                CropCaptured(CropArtifactReference("artifacts/crops/$label.png", "a".repeat(64), 1),
                    BattleCropProvenance("AnnouncementCrop", 672, 1493, BattleCropBounds(50, 318, 622, 375))),
                1000L + millis, null, emptyList(), at + millis * 1_000_000)
            match.offerAnnouncementCrop(record, rank)
        }
        val reader = ControlledReader(read = {
            listOf(text(if (it.label() == "hydro-clearer") "Vaporeon used Hydro Pump!" else ""))
        })
        val witness = PersistedAnnouncementWitness(reader, directCapture = true)
        try {
            fun rank(signature: Long, score: Float) = TransientTextProbe.Reading(score, true, signature,
                TransientTextProbe.PixelBounds(74, 16, 488, 46))
            deliver("hydro-first", 0, true, rank(1, .89f))
            deliver("hydro-clearer", 1235, true, rank(2, .96f))
            repeat(32) { deliver("blank-$it", 1300L + it * 5, false) }
            witness.start(match)
            reader.request().admit.complete(Unit)
            await { custody.getRecords().filterIsInstance<TestimonyRecord>()
                .any { it.sourceId.id == "ANNOUNCEMENT_WITNESS" } }
            withTimeout(5_000) { match.awaitAcceptedEvidencePublished() }
            assertEquals("hydro-clearer", reader.reads.single().label())
            val accepted = timeline.getArticles().single { it.sourceId.id == "ANNOUNCEMENT_WITNESS" }
            assertEquals("Vaporeon used Hydro Pump!", (accepted.payload as RawTestimony).data)
            assertEquals(at + 1_235_000_000L, accepted.monotonicTimeNanos)
            assertEquals(2235L, accepted.perceivedAt)
            val crop = timeline.getArticles().single { it.id.value == accepted.evidenceReferences!!.first() }
            assertEquals("hydro-clearer", crop.label())
            val latency = timeline.getArticles().single { it.sourceId.id == "ANNOUNCEMENT_WITNESS_LATENCY" }
            assertTrue((latency.payload as RawTestimony).data.toString().contains("selection=PROTECTED_CHARGED_BANNER"))
        } finally {
            witness.stop()
            match.release()
        }
    }

    @Test fun `real result waits for the previously admitted announcement before sealing credit`() = runBlocking {
        val custody = InMemoryTestimonyCustody()
        val timeline = InMemoryRealityTimeline()
        val match = Match("credit-drain-announcements", custody = custody, realityTimeline = timeline,
            pokemonKnowledge = FakePokemonKnowledge())
        val reader = ControlledReader(read = { listOf(text("Vaporeon used Hydro Pump!")) })
        val witness = PersistedAnnouncementWitness(reader, directCapture = true)
        val at = System.nanoTime() - 1_000_000_000L
        val gate = "MATCH_MOVE_PUBLICATION_GATE"
        try {
            witness.start(match)
            val record = custody.submitTestimony(SourceId(BattleWitnessContracts.announcementCropCapture.witnessId),
                CropCaptured(CropArtifactReference("artifacts/crops/hydro.png", "a".repeat(64), 1),
                    BattleCropProvenance("AnnouncementCrop", 672, 1493, BattleCropBounds(50, 318, 622, 375))),
                2000L, null, emptyList(), at)
            match.offerAnnouncementCrop(record)
            val read = reader.request()
            match.awaitArchiveEvidencePublished()
            assertTrue(timeline.getArticles().none { it.sourceId.id == gate || it.sourceId.id == "FINISHING_HIT_INTERPRETER" })

            custody.submitTestimony(SourceId("YOU_WIN_WITNESS"), RawTestimony("YOU WIN!"),
                2500L, null, emptyList(), at + 500_000_000L)
            await { timeline.getArticles().any { it.sourceId.id == gate } }
            assertFalse(match.movePublicationBarrier.beginCapture())
            val archive = launch { match.awaitArchiveEvidencePublished() }
            assertFalse(archive.isCompleted)
            assertEquals(listOf("PENDING"), timeline.getArticles().filter { it.sourceId.id == gate }
                .map { (it.payload as RawTestimony).data })
            // Detaching the Match at a session boundary must not cancel the old reader.
            witness.stop()
            read.admit.complete(Unit)
            withTimeout(5_000) { archive.join() }
            val rows = timeline.getArticles()
            val named = rows.indexOfFirst { it.sourceId.id == "ANNOUNCEMENT_WITNESS" }
            val complete = rows.indexOfLast { it.sourceId.id == gate }
            assertTrue(named in 0 until complete)
            assertEquals(at, rows[named].monotonicTimeNanos)
            assertEquals("DRAINED", (rows[complete].payload as RawTestimony).data)
        } finally {
            witness.stop()
            match.release()
        }
    }

    @Test fun `only a complete named move terminates a noisy banner at its exclamation mark`() {
        val names = setOf("shadow ball")
        val banner = "X!X used Shadow Ball!"
        for (suffix in listOf("':", "AB", "Fake used Rock Tomb!", "\nCloud used Ice Beam!")) {
            assertEquals(banner, extractCompleteUsedAnnouncement(banner + suffix, names))
        }
        for (text in listOf("X!X used Shadow Bal!D", "X!X used Shadow BallD", "X!X used Shadow Bal!\nY used Shadow Ball!", "Get Ready! X")) {
            assertEquals(text, extractCompleteUsedAnnouncement(text, names))
        }
    }

    @Test fun `line selection leaves wrapped or competing moves to existing interpretation`() {
        listOf("Cradily used\nRock Tomb!", "Cradily used Rock Tomb!\nCradily used Grass Knot!",
            "Get Ready!\nE").forEach { assertEquals(it, extractCompleteUsedAnnouncement(it)) }
    }

    @Test fun `readable banner survives a later blank across eight seconds of shared backend contention`() = runBlocking {
        val reader = ControlledReader(read = { article ->
            listOf(text(if (article.label() == "banner") "Camerupt used Rock Tomb!" else ""))
        }, inspect = { article -> if (article.label() == "banner") visual(1) else null })
        val fixture = Fixture(reader)
        try {
            fixture.clock.set(fixture.at + 1_000_000_000L)
            fixture.start()
            val banner = fixture.capture("banner", fixture.at + 200_000_000L, wall = 50_123L)
            val waiting = reader.request()
            val blank = fixture.capture("sky", fixture.at + 300_000_000L)
            fixture.clock.set(fixture.at + 9_000_000_000L)
            waiting.admit.complete(Unit)
            fixture.awaitAccepted(1)
            assertEquals(listOf(banner.id), reader.reads.map { it.id })
            val accepted = fixture.accepted().single()
            assertEquals("Camerupt used Rock Tomb!", (accepted.payload as RawTestimony).data)
            assertEquals(banner.monotonicTimeNanos, accepted.monotonicTimeNanos)
            assertEquals(banner.perceivedAt, accepted.perceivedAt)
            assertTrue(banner.id.value in accepted.evidenceReferences.orEmpty())
            assertFalse(blank.id.value in accepted.evidenceReferences.orEmpty())
            assertTrue(fixture.latencies().single().contains("selection=TEXT_KEYFRAME"))
            assertTrue(fixture.latencies().single().contains("queueMs=8000"))
            reader.request(index = 1).admit.complete(Unit)
            fixture.awaitAccepted(2)
            assertEquals(listOf(banner.id, blank.id), reader.reads.map { it.id })
            assertEquals(2, fixture.timeline.getArticles().count { it.payload is CropCaptured })
        } finally { fixture.close() }
    }

    @Test fun `distinct queued phases each release and reacquire a native turn with their own source clocks`() = runBlocking {
        val reader = ControlledReader(read = { listOf(text(it.label())) }, inspect = {
            when (it.label()) { "ready" -> visual(1); "used" -> visual(2); else -> null }
        })
        val fixture = Fixture(reader)
        try {
            fixture.clock.set(fixture.at + 1_000_000_000L)
            fixture.start()
            val ready = fixture.capture("ready", fixture.at + 200_000_000L)
            val first = reader.request()
            val used = fixture.capture("used", fixture.at + 1_100_000_000L)
            fixture.capture("sky", fixture.at + 1_300_000_000L)
            fixture.clock.set(fixture.at + 8_000_000_000L)
            first.admit.complete(Unit)
            fixture.awaitAccepted(1)
            val second = reader.request(index = 1)
            assertTrue(first.finished.isCompleted)
            assertEquals(OcrPriority.TRANSIENT, second.priority)
            second.admit.complete(Unit)
            fixture.awaitAccepted(2)
            assertEquals(listOf(ready.id, used.id), reader.reads.map { it.id })
            assertEquals(listOf(ready.monotonicTimeNanos, used.monotonicTimeNanos),
                fixture.accepted().map { it.monotonicTimeNanos })
        } finally { fixture.close() }
    }

    @Test fun `dedicated QTE crop retains a short nice frame before a blank without inventing an announcement`() = runBlocking {
        val reader = ControlledReader(read = { listOf(text(if (it.label() == "nice") "NICE!" else "")) },
            inspect = { if (it.label() == "nice") visual(3) else null })
        val fixture = Fixture(reader, BattleCropContracts.qteProgressText)
        try {
            fixture.start()
            val nice = fixture.capture("nice", fixture.at + 200_000_000L)
            val request = reader.request()
            fixture.capture("sky", fixture.at + 300_000_000L)
            request.admit.complete(Unit)
            fixture.awaitAccepted(1)
            val accepted = fixture.accepted().single()
            assertEquals("QTE_PROGRESS_TEXT_WITNESS", accepted.sourceId.id)
            assertEquals("NICE!", (accepted.payload as RawTestimony).data)
            assertEquals(nice.monotonicTimeNanos, accepted.monotonicTimeNanos)
            assertTrue(fixture.timeline.getArticles().none { it.sourceId.id == "ANNOUNCEMENT_WITNESS" })
        } finally { fixture.close() }
    }

    @Test fun `late Get Ready reopens a directly inspected grade crop with its own source clock`() = runBlocking {
        val inspected = CompletableDeferred<Unit>()
        val reader = ControlledReader(read = { listOf(text("GREAT!")) }, inspect = {
            inspected.complete(Unit)
            TransientTextProbe.Reading(0f, false, 0L, null)
        })
        val fixture = Fixture(reader, BattleCropContracts.qteProgressText)
        try {
            fixture.clock.set(fixture.at + 2_000_000_000L)
            fixture.start()
            val crop = fixture.capture("faint-lettering", fixture.at + 1_000_000_000L)
            withTimeout(5_000) { inspected.await() }
            assertTrue(reader.requests.isEmpty())
            fixture.custody.submitTestimony(SourceId("ANNOUNCEMENT_WITNESS"), GetReadyWitnessed,
                11_345L, null, emptyList(), fixture.at)
            reader.request().admit.complete(Unit)
            fixture.awaitAccepted(1)
            assertEquals(crop.id, reader.reads.single().id)
            assertEquals(crop.monotonicTimeNanos, fixture.accepted().single().monotonicTimeNanos)
            assertEquals("GREAT!", (fixture.accepted().single().payload as RawTestimony).data)
        } finally { fixture.close() }
    }

    @Test fun `visual probe failure still admits the latest crop to ordinary OCR`() = runBlocking {
        val reader = ControlledReader(read = { listOf(text("Get Ready!")) }, inspect = { error("probe failure") })
        val fixture = Fixture(reader)
        try {
            fixture.start()
            val crop = fixture.capture("fallback", fixture.at)
            reader.request().admit.complete(Unit)
            fixture.awaitAccepted(1)
            assertEquals(listOf(crop.id), reader.reads.map { it.id })
            assertTrue(fixture.latencies().single().contains("selection=LATEST_FALLBACK"))
        } finally { fixture.close() }
    }

    @Test fun `clearer same episode frame captured during blank native read survives even after the banner disappears`() =
        checkRetry("")

    @Test fun `partial move is retained and the stronger followup still receives a native turn`() =
        checkRetry("Camerupt used Rock Tom")

    @Test fun `a known complete move without punctuation may finish without retrying`() {
        val names = setOf("aura wheel")
        assertTrue(needsAnnouncementRetry("Morpeko used Aura Whee", names))
        assertFalse(needsAnnouncementRetry("Morpeko used Aura Wheel", names))
        assertFalse(needsAnnouncementRetry("Morpeko used Aura Wheel!", names))
        assertFalse(needsAnnouncementRetry("Get Ready!", names))
    }

    private fun checkRetry(initial: String) = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val reader = ControlledReader(read = {
            if (it.label() == "fading") {
                reading.complete(Unit)
                finish.await()
                listOf(text(initial))
            } else listOf(text("Camerupt used Rock Tomb!"))
        }, inspect = {
            when (it.label()) {
                "fading" -> visual(1)
                "clear" -> visual(1).copy(score = .99f)
                else -> null
            }
        })
        val fixture = Fixture(reader)
        try {
            fixture.start()
            fixture.capture("fading", fixture.at)
            reader.request().admit.complete(Unit)
            reading.await()
            val clear = fixture.capture("clear", fixture.at + 100_000_000L, wall = 65_432L)
            fixture.capture("gone", fixture.at + 200_000_000L)
            finish.complete(Unit)
            fixture.awaitAccepted(1)
            reader.request(index = 1).admit.complete(Unit)
            fixture.awaitAccepted(2)
            assertEquals(initial, (fixture.accepted().first().payload as RawTestimony).data)
            val recovered = fixture.accepted().last()
            assertEquals("Camerupt used Rock Tomb!", (recovered.payload as RawTestimony).data)
            assertEquals(clear.monotonicTimeNanos, recovered.monotonicTimeNanos)
            assertEquals(clear.perceivedAt, recovered.perceivedAt)
            assertEquals(clear.id, reader.reads.last().id)
            assertTrue(clear.id.value in recovered.evidenceReferences.orEmpty())
        } finally { finish.complete(Unit); fixture.close() }
    }

    @Test fun `stop during a visual probe refuses its late offer and native request`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val reader = ControlledReader(read = { listOf(text("Get Ready!")) }, inspect = {
            withContext(NonCancellable) { started.complete(Unit); finish.await(); visual(1) }
        })
        val fixture = Fixture(reader)
        try {
            fixture.start()
            fixture.capture("late-probe", fixture.at)
            started.await()
            fixture.witness.stop()
            finish.complete(Unit)
            delay(25)
            assertTrue(reader.requests.isEmpty())
            assertTrue(fixture.accepted().isEmpty())
        } finally { finish.complete(Unit); fixture.close() }
    }

    @Test fun `busy shared backend selects the newest crop only after transient admission`() = runBlocking {
        val scheduler = OcrWorkScheduler()
        val releaseBackend = CompletableDeferred<Unit>()
        val blocker = launch(start = CoroutineStart.UNDISPATCHED) {
            scheduler.run(OcrPriority.NORMAL) { releaseBackend.await() }
        }
        val reads = CopyOnWriteArrayList<RealityArticle>()
        val reader = object : AnnouncementCropReader {
            override suspend fun <T> withReadingTurn(priority: OcrPriority,
                block: suspend (AnnouncementCropReadingTurn) -> T): T = scheduler.run(priority) {
                block(turn { article -> reads += article; listOf(text("Camerupt used Earth Power!")) })
            }
        }
        val fixture = Fixture(reader)
        try {
            fixture.start()
            repeat(30) { fixture.capture("queued-$it", fixture.at + it) }
            await { scheduler.waitingCount(OcrPriority.TRANSIENT) == 1 }
            assertTrue(reads.isEmpty())
            val latest = fixture.capture("fresh", fixture.at + 100, wall = 54_321L)
            releaseBackend.complete(Unit)
            blocker.join()
            fixture.awaitAccepted(1)
            assertEquals(listOf(latest.id), reads.map { it.id })
            assertEquals(31, fixture.timeline.getArticles().count { it.payload is CropCaptured })
            val latency = fixture.latencies().single()
            assertTrue(latency.contains("priority=TRANSIENT"))
            assertTrue(latency.contains("replacedPendingTotal=30"))
        } finally {
            releaseBackend.complete(Unit)
            blocker.cancel()
            fixture.close()
        }
    }

    @Test fun `raw and threshold readings share one admitted turn and retain their exact crop provenance`() = runBlocking {
        val raw = text("", treatment = "RAW")
        val threshold = text("Camerupt used Earth Power!", treatment = "THRESHOLD_185_2X")
        lateinit var fixture: Fixture
        val reader = ControlledReader {
            fixture.clock.addAndGet(300_000_000L)
            listOf(raw, threshold)
        }
        fixture = Fixture(reader)
        try {
            fixture.clock.set(fixture.at + 10_000_000_000L)
            fixture.start()
            fixture.capture("old", fixture.at + 9_000_000_000L)
            val request = reader.request()
            fixture.clock.set(fixture.at + 16_000_000_000L)
            val crop = fixture.capture("fresh", fixture.at + 15_500_000_000L, wall = 78_901L)
            request.admit.complete(Unit)
            fixture.awaitAccepted(1)
            assertEquals(1, reader.requests.size)
            assertEquals(OcrPriority.TRANSIENT, request.priority)
            assertEquals(listOf(crop.id), reader.reads.map { it.id })
            val articles = fixture.timeline.getArticles()
            val originals = articles.filter { it.sourceId.id == "ANNOUNCEMENT_WITNESS_OCR" }
            assertEquals(listOf(raw, threshold), originals.map { (it.payload as RawTestimony).ocr })
            assertEquals(listOf("", "Camerupt used Earth Power!"), originals.map { (it.payload as RawTestimony).data })
            val accepted = articles.single { it.sourceId.id == "ANNOUNCEMENT_WITNESS" }
            assertEquals("Camerupt used Earth Power!", (accepted.payload as RawTestimony).data)
            assertEquals(listOf(crop.id.value) + originals.map { it.id.value }, accepted.evidenceReferences)
            originals.forEach { assertEquals(listOf(crop.id.value), it.evidenceReferences) }
            (originals + accepted + articles.single { it.sourceId.id == "ANNOUNCEMENT_WITNESS_LATENCY" }).forEach {
                assertEquals(crop.perceivedAt, it.perceivedAt)
                assertEquals(crop.monotonicTimeNanos, it.monotonicTimeNanos)
            }
            val latency = fixture.latencies().single()
            assertTrue(latency.contains("queueMs=6000"))
            assertTrue(latency.contains("captureToAdmissionMs=500"))
            assertTrue(latency.contains("nativeReadMs=200"))
            assertTrue(latency.contains("passes=2"))
            assertTrue(latency.contains("processingMs=300"))
            assertTrue(latency.contains("totalMs=800"))
        } finally { fixture.close() }
    }

    @Test fun `new crop captured during a native read becomes the next admitted read`() = runBlocking {
        val firstStarted = CompletableDeferred<Unit>()
        val finishFirst = CompletableDeferred<Unit>()
        val reader = ControlledReader { article ->
            if (article.label() == "first") { firstStarted.complete(Unit); finishFirst.await() }
            listOf(text(article.label()))
        }
        val fixture = Fixture(reader)
        try {
            fixture.start()
            val first = fixture.capture("first", fixture.at)
            reader.request().admit.complete(Unit)
            firstStarted.await()
            fixture.capture("replaced", fixture.at + 1)
            val last = fixture.capture("last", fixture.at + 2)
            finishFirst.complete(Unit)
            reader.request(index = 1).admit.complete(Unit)
            fixture.awaitAccepted(2)
            assertEquals(listOf(first.id, last.id), reader.reads.map { it.id })
            assertEquals(listOf("first", "last"), fixture.accepted().map { (it.payload as RawTestimony).data })
        } finally { finishFirst.complete(Unit); fixture.close() }
    }

    @Test fun `filtered raw text remains evidence without being promoted to an accepted announcement`() = runBlocking {
        val reading = OcrTextEvidence("RAW", "background words", "", emptyList(), 1080, null)
        val reader = ControlledReader { listOf(reading) }
        val fixture = Fixture(reader)
        try {
            fixture.start()
            val crop = fixture.capture("filtered", fixture.at)
            reader.request().admit.complete(Unit)
            fixture.awaitAccepted(1)
            val raw = fixture.timeline.getArticles().single { it.sourceId.id == "ANNOUNCEMENT_WITNESS_OCR" }
            assertEquals(RawTestimony("background words", reading), raw.payload)
            assertEquals(listOf(crop.id.value), raw.evidenceReferences)
            val accepted = fixture.accepted().single()
            assertEquals(RawTestimony(""), accepted.payload)
            assertEquals(listOf(crop.id.value, raw.id.value), accepted.evidenceReferences)
        } finally { fixture.close() }
    }

    @Test fun `nonincreasing source times are ignored for scheduling but kept in the timeline`() = runBlocking {
        val reader = ControlledReader { listOf(text(it.label())) }
        val fixture = Fixture(reader)
        try {
            fixture.start()
            fixture.capture("first", fixture.at)
            val firstTurn = reader.request()
            fixture.capture("equal", fixture.at)
            fixture.capture("older", fixture.at - 1)
            firstTurn.admit.complete(Unit)
            fixture.awaitAccepted(1)
            fixture.capture("new", fixture.at + 1)
            reader.request(index = 1).admit.complete(Unit)
            fixture.awaitAccepted(2)
            assertEquals(listOf("first", "new"), reader.reads.map { it.label() })
            assertEquals(4, fixture.timeline.getArticles().count { it.payload is CropCaptured })
        } finally { fixture.close() }
    }

    @Test fun `a failed native read does not terminate later announcement reads`() = runBlocking {
        val reader = ControlledReader {
            if (it.label() == "bad") error("simulated native read failure")
            listOf(text("Camerupt used Earth Power!"))
        }
        val fixture = Fixture(reader)
        try {
            fixture.start()
            fixture.capture("bad", fixture.at)
            val bad = reader.request()
            bad.admit.complete(Unit)
            bad.finished.await()
            await { fixture.latencies().size == 1 }
            fixture.capture("good", fixture.at + 1)
            reader.request(index = 1).admit.complete(Unit)
            fixture.awaitAccepted(1)
            assertEquals(listOf("bad", "good"), reader.reads.map { it.label() })
            assertEquals(2, fixture.latencies().size)
            assertEquals(1, fixture.timeline.getArticles().count { it.sourceId.id == "ANNOUNCEMENT_WITNESS_OCR" })
        } finally { fixture.close() }
    }

    @Test fun `stop during an uncancellable native read refuses late text and latency publication`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val completed = CompletableDeferred<Unit>()
        val reader = ControlledReader {
            withContext(NonCancellable) {
                started.complete(Unit)
                completed.await()
                listOf(text("Camerupt used Earth Power!"))
            }
        }
        val fixture = Fixture(reader)
        try {
            fixture.start()
            fixture.capture("late", fixture.at)
            val request = reader.request()
            request.admit.complete(Unit)
            started.await()
            fixture.witness.stop()
            completed.complete(Unit)
            request.finished.await()
            fixture.match.awaitAcceptedEvidencePublished()
            assertTrue(fixture.timeline.getArticles().none { it.sourceId.id.startsWith("ANNOUNCEMENT_WITNESS") })
            assertTrue(request.cancelled)
        } finally { completed.complete(Unit); fixture.close() }
    }

    @Test fun `stop while waiting for admission selects no crop`() = runBlocking {
        val reader = ControlledReader { listOf(text("late")) }
        val fixture = Fixture(reader)
        try {
            fixture.start()
            fixture.capture("waiting", fixture.at)
            val request = reader.request()
            fixture.witness.stop()
            request.admit.complete(Unit)
            request.finished.await()
            assertTrue(reader.reads.isEmpty())
            assertTrue(fixture.accepted().isEmpty())
            assertTrue(fixture.latencies().isEmpty())
        } finally { fixture.close() }
    }

    private class Fixture(reader: AnnouncementCropReader,
        private val cropContract: BattleCropContract = BattleCropContracts.announcement) {
        val custody = InMemoryTestimonyCustody()
        val timeline = InMemoryRealityTimeline()
        val match = Match("announcement-reader-test", custody = custody, realityTimeline = timeline,
            pokemonKnowledge = FakePokemonKnowledge())
        val at = System.nanoTime()
        val clock = AtomicLong(at + 10_000_000_000L)
        private val source = if (cropContract == BattleCropContracts.qteProgressText)
            "QTE_PROGRESS_TEXT_WITNESS" else "ANNOUNCEMENT_WITNESS"
        val witness = PersistedAnnouncementWitness(reader, clock::get,
            observerId = ObserverId(source, ObservationSource.SCREEN_CAPTURE),
            cropContract = cropContract, dispatcher = Dispatchers.Unconfined)
        fun start() = witness.start(match)
        suspend fun capture(label: String, sourceTime: Long, wall: Long = 12_345L): RealityArticle {
            val capture = if (cropContract == BattleCropContracts.qteProgressText)
                BattleWitnessContracts.qteProgressTextCapture else BattleWitnessContracts.announcementCropCapture
            val record = custody.submitTestimony(SourceId(capture.witnessId), CropCaptured(
                CropArtifactReference("artifacts/crops/$label.png", "a".repeat(64), 1),
                BattleCropProvenance(cropContract.cropName, 1080, 2400,
                    BattleCropBounds(100, 400, 900, 600))), wall, null, emptyList(), sourceTime)
            match.awaitAcceptedEvidencePublished()
            return timeline.getArticles().single { it.sequenceNumber == record.sequenceNumber }
        }
        fun accepted() = timeline.getArticles().filter { it.sourceId.id == source }
        fun latencies() = timeline.getArticles().filter { it.sourceId.id == "${source}_LATENCY" }
            .map { (it.payload as RawTestimony).data.toString() }
        suspend fun awaitAccepted(count: Int) { await { accepted().size == count }; match.awaitAcceptedEvidencePublished() }
        fun close() { witness.stop(); match.release() }
    }

    private class ControlledReader(
        private val inspect: suspend (RealityArticle) -> TransientTextProbe.Reading? = { null },
        private val read: suspend (RealityArticle) -> List<OcrTextEvidence>,
    ) : AnnouncementCropReader {
        override suspend fun inspect(article: RealityArticle) = inspect.invoke(article)
        class Request(val priority: OcrPriority) {
            val admit = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Unit>()
            @Volatile var cancelled = false
        }
        val requests = CopyOnWriteArrayList<Request>()
        val reads = CopyOnWriteArrayList<RealityArticle>()
        override suspend fun <T> withReadingTurn(priority: OcrPriority,
            block: suspend (AnnouncementCropReadingTurn) -> T): T {
            val request = Request(priority)
            requests += request
            return try {
                request.admit.await()
                block(turn { article -> reads += article; read(article) })
            } finally {
                request.cancelled = !currentCoroutineContext().isActive
                request.finished.complete(Unit)
            }
        }
        suspend fun request(index: Int = 0): Request { await { requests.size > index }; return requests[index] }
    }

    companion object {
        private fun visual(signature: Long) = TransientTextProbe.Reading(.9f, true, signature, null)
        private fun RealityArticle.label() = (payload as CropCaptured).artifact.relativePath
            .substringAfterLast('/').removeSuffix(".png")
        private fun text(value: String, treatment: String = "RAW") =
            OcrTextEvidence(treatment, value, value, emptyList(), 1080, null)
        private fun turn(read: suspend (RealityArticle) -> List<OcrTextEvidence>) = object : AnnouncementCropReadingTurn {
            override var nativeReadNanos = 0L
            override var readCount = 0
            override suspend fun recognize(article: RealityArticle, profile: OcrHeightProfile): List<OcrTextEvidence> {
                return try { read(article).also { readCount += it.size; nativeReadNanos += it.size * 100_000_000L } }
                catch (error: Exception) { readCount++; nativeReadNanos += 100_000_000L; throw error }
            }
        }
        private suspend fun await(condition: () -> Boolean) = withTimeout(5_000) {
            while (!condition()) delay(5)
        }
    }
}
