package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import java.io.File
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedGolbatLastAppearanceTest {
    private val root = File(System.getenv("ODX_MATCH_BACKUPS") ?: "/mnt/overdex-backup/archives")

    @Test fun eveningHandoff() = checkReplay("2026-11-24-moondrop-1930",
        "final/2026-11-24_19-30-01_8ba1cb7b-8150-4ca2-8d02-73881794e2f4.odxmatch.zip", "review-evidence.json", 79_277L, true)

    @Test fun morningControl() = checkReplay("2026-11-24-moondrop-morning",
        "2026-11-24_10-08-06_cf51a2cd-1477-4cd8-aaec-3369e4da559e.odxmatch.zip", "10-08-07d0320c.json", 75_584L, false)

    private fun checkReplay(directory: String, filename: String, reviewFile: String, expectedMs: Long, recheck: Boolean) {
        val backup = File(root, directory)
        val file = File(backup, filename)
        assumeTrue("Recorded archive required", file.isFile)
        val review = Json { ignoreUnknownKeys = true }.decodeFromString<ReplayReviewEvidence>(File(backup, reviewFile).readText())
        ZipFile(file).use { zip ->
            val archive = MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json")).bufferedReader().readText())
            val rows = archive.articles.sortedBy { it.monotonicTimeNanos }
            val end = requireNotNull(rows.first { it.payload is ArchivedMatchEnded }.monotonicTimeNanos)
            val readings = ReplayLastBallReview.candidates(rows, end).mapNotNull { (frame, box) ->
                val crop = ReplayEndingHpFrames.crop(frame)!!
                val bytes = zip.getEntry(crop.artifactPath)?.let { zip.getInputStream(it).use { input -> input.readBytes() } } ?: return@mapNotNull null
                assertEquals(crop.sha256, ReplayRetainedAudioRecovery.sha(bytes))
                val image = ImageIO.read(bytes.inputStream())
                ReplayLastBallReview.inspect(frame, box, image::getRGB)
            }
            if (recheck) assertTrue("Native one-ball reading", readings.isNotEmpty())
            val gm = GameMasterLoader { File("src/main/assets/gamemaster.json").readText() }
            val names = (MatchReplayModel.referencedSpeciesNames(archive) + review.identities.map { it.speciesName }).associateWith { name ->
                gm.allPokemon().firstOrNull { it.speciesName.equals(name, true) }
            }
            fun moves(fast: Boolean) = names.mapValues { (_, species) ->
                (if (fast) species?.fastMoves else species?.chargedMoves).orEmpty().mapNotNull(gm::getMove).map {
                    Move(name = it.name, type = PokemonType.valueOf(it.type.uppercase()), damage = it.power,
                        energy = if (fast) it.energyGain else kotlin.math.abs(it.energy), isFast = fast, turns = it.turns.takeIf { fast })
                }
            }
            fun build(input: MatchArchive = archive, balls: List<ReplayLastBallReading> = readings) = MatchReplayModel(input, names.mapNotNull { (name, species) -> species?.let { name to it.dex } }.toMap(),
                review.identities, fastMovesBySpeciesName = moves(true), chargedMovesBySpeciesName = moves(false),
                audioRecovery = review.audio, impactEvidence = review.impact, lastOpponentFastEvidence = review.fastFinish,
                retainedSliverEvidence = review.retainedSliverEvidence.copy(lastBallReadings = balls),
                recoveredEndingAnnouncements = review.endingReview.announcements, endingDarkCropIds = review.endingReview.darkCropIds)
            val model = build()
            val go = requireNotNull(model.matchStartNanos)
            val faints = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT && "Vaporeon" in it.label }
            assertEquals("Vaporeon faints", 1, faints.size)
            val faint = faints.single()
            val uses = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.CHARGED_MOVE && "Shadow Ball" in it.label }
            assertEquals("Named charged moves performed", 2, uses.size)
            assertNull(uses.first().finishingAttribution)
            assertEquals(false, model.sceneAt(uses.first().atNanos).opponent?.isFainted)
            if (recheck) for (ms in 66_535L..expectedMs step 50L) {
                assertEquals("Active at ${ms}ms", "Vaporeon", model.sceneAt(go + ms * 1_000_000).opponent?.speciesName)
            }
            val link = requireNotNull(faint.finishingAttribution) { faint.label }
            assertEquals(link, uses.last().finishingAttribution)
            assertEquals("Golbat", link.attackerSpeciesName)
            assertEquals("Vaporeon", link.recipientSpeciesName)
            assertEquals("Shadow Ball", link.moveName)
            assertEquals(expectedMs, (faint.atNanos - go) / 1_000_000)
            assertEquals(faint.atNanos, link.landingAtNanos)
            val record = requireNotNull(model.faintDecision(faint))
            assertEquals(link, record.credit)
            assertNull(model.faintDecision(uses.first()))
            fun time(ms: Long) = go + ms * 1_000_000
            val first = record.entries.single { it.description.startsWith("Earlier Shadow Ball") }
            assertEquals(uses.first().sourceAtNanos, first.atNanos)
            assertTrue(first.sourceArticleIds.isNotEmpty())
            val credited = record.entries.single { "credited use" in it.description }
            assertEquals(uses.last().sourceAtNanos, credited.atNanos)
            assertTrue("Owner and recipient", listOf("Shadow Ball", "Golbat", "Vaporeon").all { it in credited.description })
            assertEquals(link.moveArticleIds, credited.sourceArticleIds)
            val cry = record.entries.single { "departure cry" in it.description }
            assertEquals(faint.atNanos, cry.atNanos)
            assertEquals(listOf((faint.faintTiming as ReplayFaintTiming.Cry).onset.articleId), cry.sourceArticleIds)
            println("FAINT DECISION " + directory + " " + record.entries.joinToString("\n") {
                "${kotlin.math.round((it.atNanos-go)/1_000_000.0).toLong()} ms  ${it.description}  ${it.sourceArticleIds.joinToString()}"
            })
            if (recheck) {
                assertTrue(record.entries.any { "One opponent Poké Ball" in it.description &&
                    "97358c8d-8111-4441-b6eb-0126eee257af" in it.sourceArticleIds })
                assertTrue(record.entries.any { "Entry announcement · Vaporeon" in it.description })
                assertTrue(record.entries.any { "44/188" in it.description && it.atNanos in time(70_639) until time(70_640) })
                assertTrue(record.entries.any { "exact damage frame is unknown" in it.description })
            }
            val landing = model.sceneAt(faint.atNanos)
            assertTrue(landing.chargedMoveActions.any { it.finishingAssociation == link && it.progress == 1f })
            assertEquals(true, landing.opponent?.isFainted)
            assertFalse(model.sceneAt(faint.atNanos - 1).combatEnded)
            assertEquals(landing, model.sceneAt(faint.atNanos))
            if (recheck) {
                val noBadge = build(balls = emptyList())
                assertTrue(noBadge.finishingAttributions.none { it.recipientSpeciesName == "Vaporeon" })
                // A separate departure cue is stronger than an HP-only identity query.
                val trigger = rows.first { (it.payload as? ArchivedSpeciesCheckMeasured)?.let { p ->
                    p.side == "OPPONENT" && p.reason == "HP_CONTRADICTION" && p.status == "OPENED" &&
                        p.triggerMonotonicNanos in go + 66_500_000_000L..faint.atNanos
                } == true }
                val departure = trigger.copy(payload = (trigger.payload as ArchivedSpeciesCheckMeasured).copy(reason = "DEPARTURE"))
                val disputed = build(archive.copy(articles = archive.articles.map { if (it == trigger) departure else it }))
                assertNull(disputed.sceneAt(uses.last().atNanos).opponent)
                assertTrue(disputed.finishingAttributions.none { it.recipientSpeciesName == "Vaporeon" })
            }
        }
    }
}
