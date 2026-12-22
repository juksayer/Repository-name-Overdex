package com.example.overdex.battle.archive

import com.example.overdex.battle.archive.PlayerSwitchBallReservation.PixelRead
import com.example.overdex.battle.observation.BattleCropContracts
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlayerSwitchBallReservationTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun `pending source frames survive a compact ZIP and finish in either arrival order`() {
        val root = files.newFolder()
        val image = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/xS8AAAAASUVORK5CYII=")
        val hash = MessageDigest.getInstance("SHA-256").digest(image).joinToString("") { "%02x".format(it) }
        val path = "artifacts/crops/sha256/$hash.png"
        File(root, path).apply { parentFile.mkdirs(); writeBytes(image) }
        val one = crop("one", 1100, hash, path, image.size)
        val two = crop("two", 1250, hash, path, image.size)
        val unrelated = crop("unrelated", 700, hash, path, image.size)
        val result = row("result", 3000, "RESULT", ArchivedMatchEnded("WIN"))
        val first = listOf(result, cue, one, two, unrelated, trigger)
        val second = listOf(result, cue, two, one, unrelated, trigger)
        for ((index, order) in listOf(first, second).withIndex()) {
            val compact = MatchArchiveArticleSelector.select(order, MatchArchiveExportMode.COMPACT_CITED_EVIDENCE)
            assertEquals(order.filterNot { it == unrelated }, compact)
            val zip = files.newFile("switch-$index.odxmatch.zip")
            zip.outputStream().use { MatchArchivePackageWriter.write(archive(compact), it, root) }
            val reopened = MatchArchivePackageReader.read(zip.inputStream(), root,
                MatchArchivePackageReader.ArtifactPolicy.IMPORT_AND_VERIFY)
            val checks = PlayerSwitchBallReservation.checks(reopened.articles, "A")
            val review = PlayerSwitchBallReservation.review(reopened, checks) { PixelRead.Decoded(2) }
            assertFalse(review.blocked)
            assertEquals(compact, review.archive.articles.dropLast(1))
            val count = review.archive.articles.last()
            assertEquals(ArchivedPlayerPokeBallCountMeasured(2, 3), count.payload)
            assertEquals("A", count.matchId)
            assertEquals(one.monotonicTimeNanos, count.monotonicTimeNanos)
            assertEquals(one.perceivedAt, count.perceivedAt)
            assertEquals(listOf("one", "two"), count.evidenceReferences)
            assertEquals(listOf("reservation"), count.predecessorIds)
            assertEquals(compact, MatchArchivePackageReader.read(zip.inputStream()).articles)
        }
    }

    @Test fun `one frame duplicate clock or next match cannot invent a count`() {
        val a = archive(listOf(trigger, cue, crop("one", 1100), crop("duplicate", 1100),
            crop("foreign", 1200).copy(matchId = "B"), crop("too-late", 4100)))
        val checks = PlayerSwitchBallReservation.checks(a.articles, "A")
        assertEquals(1, checks.single().crops.size)
        val review = PlayerSwitchBallReservation.review(a, checks) { PixelRead.Decoded(2) }
        assertFalse(review.blocked)
        assertEquals(ArchivedRawText("NOT_OBSERVED"), review.archive.articles.last().payload)
    }

    @Test fun `unavailable media blocks but completed empty search is explicit and original is immutable`() {
        val a = archive(listOf(trigger, cue, crop("one", 1100), crop("two", 1200)))
        val checks = PlayerSwitchBallReservation.checks(a.articles, "A")
        assertSame(a, PlayerSwitchBallReservation.review(a, checks) { PixelRead.Failed }.also {
            assertTrue(it.blocked)
        }.archive)
        val empty = PlayerSwitchBallReservation.review(a, checks) { PixelRead.Decoded(null) }
        assertFalse(empty.blocked)
        assertEquals(ArchivedRawText("NOT_OBSERVED"), empty.archive.articles.last().payload)
        assertEquals(4, a.articles.size)
    }

    @Test fun `already delivered count cannot skip scrutiny or duplicate the checked pair`() {
        val first = crop("first", 1100, "a".repeat(64))
        val second = crop("second", 1200, "b".repeat(64))
        val last = crop("last", 1300, "c".repeat(64))
        val count = row("confirmed", 1100, PlayerSwitchBallReservation.WITNESS,
            ArchivedPlayerPokeBallCountMeasured(2, 3)).copy(recordedAt = 5000,
                evidenceReferences = listOf("first", "second"))
        val a = archive(listOf(trigger, cue, count, first, second, last))
        val checks = PlayerSwitchBallReservation.checks(a.articles, "A")
        var decoded = 0
        assertSame(a, PlayerSwitchBallReservation.review(a, checks) {
            decoded++
            PixelRead.Decoded(2)
        }.archive)
        assertEquals(3, decoded)
        assertTrue(PlayerSwitchBallReservation.review(a, checks) {
            if (it.sha256 == "c".repeat(64)) PixelRead.Failed else PixelRead.Decoded(2)
        }.blocked)
    }

    @Test fun `false departure stays optional and the first compact snapshot preserves unclaimed crops`() {
        val start = row("go", 100, "BATTLE", ArchivedMatchStarted)
        val lead = player("lead", 100, "Turtonator")
        val hint = row("departure", 900, "TEST_CUE", ArchivedRawText("DEPARTURE"))
        val frames = listOf(crop("one", 1100), crop("two", 1250))
        val win = row("win", 2000, "RESULT", ArchivedMatchEnded("WIN"))
        val first = listOf(start, lead, hint, win) + frames
        val compact = MatchArchiveArticleSelector.select(first, MatchArchiveExportMode.COMPACT_CITED_EVIDENCE)
        assertTrue(compact.containsAll(frames))
        assertTrue(PlayerSwitchBallReservation.checks(compact, "A").isEmpty())
        val late = player("handoff", 1000, "Camerupt").copy(recordedAt = 2700)
        val reviewed = archive(compact + late)
        val duties = PlayerSwitchBallReservation.checks(reviewed.articles, "A")
        val result = PlayerSwitchBallReservation.review(reviewed, duties) { PixelRead.Decoded(3) }
        assertEquals(ArchivedPlayerPokeBallCountMeasured(3, 3), result.archive.articles.last().payload)
        assertEquals(1100_000_000L, result.archive.articles.last().monotonicTimeNanos)
        assertEquals(listOf("one", "two"), result.archive.articles.last().evidenceReferences)
    }

    @Test fun `nearby real handoffs do not share or collapse their source windows`() {
        val a = archive(listOf(row("go", 100, "BATTLE", ArchivedMatchStarted),
            player("lead", 100, "Turtonator"), player("one", 1000, "Camerupt"),
            player("two", 2000, "Gourgeist"), crop("early", 1500), crop("late", 2100)))
        val duties = PlayerSwitchBallReservation.checks(a.articles, "A")
        assertEquals(listOf(listOf("early"), listOf("late")), duties.map { it.crops.map { c -> c.articleId } })
    }

    @Test fun `actual Moondrop handoffs keep their anchors irrespective of article delivery order`() {
        val input = System.getenv("OVERDEX_SWITCH_SEARCH_ARCHIVE")
        org.junit.Assume.assumeTrue(!input.isNullOrBlank() && File(input).isFile)
        val original = File(input!!).inputStream().use { MatchArchivePackageReader.read(it) }
        val forward = PlayerSwitchBallReservation.checks(original.articles, original.matchId)
        val backward = PlayerSwitchBallReservation.checks(original.articles.reversed(), original.matchId)
        assertEquals(forward, backward)
        val lookup = original.articles.associateBy { it.articleId }
        val camerupt = forward.single { it.cue.evidenceReferences == listOf("c834947c-869d-4861-8099-d1883e89ecb9") }
        assertEquals(lookup["c834947c-869d-4861-8099-d1883e89ecb9"]!!.monotonicTimeNanos, camerupt.cue.monotonicTimeNanos)
        assertEquals(listOf("8f8b4b03-b6c2-4870-909c-1af6321600e5"), camerupt.crops.map { it.articleId })
        val gourgeist = forward.single { it.cue.evidenceReferences == listOf("1239d3e2-26bb-4c19-a48f-ba306fe74847") }
        assertTrue(gourgeist.crops.isEmpty())
        val tested = PlayerSwitchBallReservation.review(original, listOf(camerupt, gourgeist)) { PixelRead.Decoded(3) }
        assertEquals(2, tested.archive.articles.drop(original.articles.size).count { it.payload == ArchivedRawText("NOT_OBSERVED") })
        assertFalse(tested.archive.articles.drop(original.articles.size).any { it.payload is ArchivedPlayerPokeBallCountMeasured })
    }

    @Test fun `late duplicate report leaves a separate returning Camerupt intact`() {
        val firstEntry = player("first-entry", 1000, "Camerupt")
        val laterCue = cue.copy(articleId = "same-entrance-late", monotonicTimeNanos = 1500_000_000L,
            evidenceReferences = listOf("later-overlay"))
        val badgeCrop = crop("native-name", 1500).let { row ->
            row.copy(sourceId = "PLAYER_ACTIVE_SPECIES_TEXT_CAPTURE",
                payload = (row.payload as ArchivedCropCaptured).copy(
                    cropName = BattleCropContracts.playerActiveSpeciesText.cropName, nativeTeamBadgePresent = true))
        }
        val laterOverlay = player("later-overlay", 1500, "Camerupt").copy(sourceId = "PLAYER_SPECIES_OVERLAY_PIPELINE",
            evidenceReferences = listOf(badgeCrop.articleId))
        val timeline = listOf(laterCue, laterOverlay, badgeCrop, row("go", 100, "BATTLE", ArchivedMatchStarted),
            player("lead", 100, "Turtonator"), firstEntry, player("switch-away", 3000, "Gourgeist"),
            player("return", 5000, "Camerupt"), crop("first-pair-a", 1200), crop("first-pair-b", 1600),
            crop("return-a", 5100), crop("return-b", 5300))
        val checks = PlayerSwitchBallReservation.checks(timeline, "A")
        assertEquals(listOf(listOf("first-entry"), listOf("switch-away"), listOf("return")), checks.map { it.cue.evidenceReferences })
        assertEquals(listOf("first-pair-a", "first-pair-b"), checks[0].crops.map { it.articleId })
        assertEquals(listOf("return-a", "return-b"), checks[2].crops.map { it.articleId })
    }

    @Test fun `live trial badge opens Gourgeist duty but cannot borrow the late pair or the unread return`() {
        val input = System.getenv("OVERDEX_CAPTURE_BURST_TRIAL")
        org.junit.Assume.assumeTrue(!input.isNullOrBlank() && File(input).isFile)
        val original = File(input!!).inputStream().use { MatchArchivePackageReader.read(it) }
        fun find(a: MatchArchive) = PlayerSwitchBallReservation.checks(a.articles, a.matchId)
        val checks = find(original)
        val gourgeist = checks.single { check ->
            check.cue.evidenceReferences.orEmpty().any { it.startsWith("8b0dce39-") }
        }
        assertTrue(gourgeist.crops.isEmpty())
        assertEquals(checks, find(original.copy(articles = original.articles.reversed())))
        // The exact camera evidence stays missing in the original. A two-frame
        // owned-source control at the same cue proves the new lane independently.
        val at = requireNotNull(gourgeist.cue.monotonicTimeNanos)
        val source = original.articles.first { PlayerSwitchBallReservation.isCrop(it) }
        val first = source.copy(articleId = "owned-A", sourceId = PlayerSwitchBallReservation.LOOKBACK, monotonicTimeNanos = at)
        val second = first.copy(articleId = "owned-B", monotonicTimeNanos = at + 200_000_000)
        val late = first.copy(articleId = "receipt-only", monotonicTimeNanos = at + 5_200_000_000L)
        val control = original.copy(articles = original.articles + listOf(first, second, late))
        val filled = find(control).single { it.cue.articleId == gourgeist.cue.articleId }
        assertEquals(listOf("owned-A", "owned-B"), filled.crops.map { it.articleId })
        val review = PlayerSwitchBallReservation.review(control, listOf(filled)) { PixelRead.Decoded(3) }
        assertEquals(at, review.archive.articles.last().monotonicTimeNanos)
        assertEquals(listOf("owned-A", "owned-B"), review.archive.articles.last().evidenceReferences)
        assertTrue(gourgeist.crops.isEmpty())
    }

    @Test fun `real archived badge pixels resolve a source-valid pair without moving either frame`() {
        val input = System.getenv("OVERDEX_SWITCH_SEARCH_ARCHIVE")
        org.junit.Assume.assumeTrue(!input.isNullOrBlank() && File(input).isFile)
        val file = File(input!!)
        val original = file.inputStream().use { MatchArchivePackageReader.read(it) }
        val frames = listOf("68b1e9f3-a0eb-425d-b4c9-8ee493dfdc22", "793422b6-d845-4854-ae40-53747805dda5")
            .map { id -> original.articles.single { it.articleId == id } }
        val first = frames.first()
        // A controlled duty, not a claim that this is Gourgeist's real switch time.
        val check = PlayerSwitchBallReservation.Check(first.copy(articleId = "controlled",
            sourceId = PlayerSwitchBallReservation.SOURCE,
            payload = ArchivedRawText(PlayerSwitchBallReservation.OPENED)), frames)
        val withoutCount = original.copy(articles = original.articles.filterNot {
            it.articleId == "2b1b76d1-b27e-4ec0-a582-ffa918157c89"
        })
        java.util.zip.ZipFile(file).use { zip ->
            val reviewed = PlayerSwitchBallReservation.review(withoutCount, listOf(check)) { crop ->
                val entry = zip.getEntry(crop.artifactPath)
                val image = zip.getInputStream(entry).use { javax.imageio.ImageIO.read(it) }
                PixelRead.Decoded(com.example.overdex.battle.observation.OpponentBattleResourceCounter
                    .pokeBallCount(image.width, image.height, crop.overlayBounds) { x, y -> image.getRGB(x, y) })
            }
            assertFalse(reviewed.blocked)
            val count = reviewed.archive.articles.last()
            assertEquals(ArchivedPlayerPokeBallCountMeasured(3, 3), count.payload)
            assertEquals(first.monotonicTimeNanos, count.monotonicTimeNanos)
            assertEquals(frames.map { it.articleId }, count.evidenceReferences)
        }
    }

    private fun player(id: String, ms: Long, name: String) = row(id, ms, "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS",
        ArchivedActivePokemonSpeciesWitnessed("PLAYER", name)).copy(evidenceReferences = listOf("$id-banner"))

    private val trigger = row("cue", 1000, "TEST_CUE", ArchivedRawText("switch"))
    private val cue = row("reservation", 1000, PlayerSwitchBallReservation.SOURCE,
        ArchivedRawText(PlayerSwitchBallReservation.OPENED)).copy(evidenceReferences = listOf("cue"))

    private fun archive(rows: List<ArchivedRealityArticle>) = MatchArchive(matchId = "A", articles = rows)

    private fun crop(id: String, ms: Long, sha: String = "a".repeat(64), path: String = "fixture.png", size: Int = 1) =
        row(id, ms, PlayerSwitchBallReservation.CAPTURE, ArchivedCropCaptured(path, sha, size.toLong(),
            "image/png", BattleCropContracts.playerPokeBalls.cropName, 1080, 2400, 10, 10, 11, 11))

    private fun row(id: String, ms: Long, source: String, p: ArchivedTestimonyPayload) =
        ArchivedRealityArticle(id, "A", ms, ms + 10, source, p, emptyList(), null, null, null, ms * 1_000_000L)
}
