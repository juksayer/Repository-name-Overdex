package com.example.overdex.battle.archive

import com.example.overdex.battle.audio.measureSavedMoveAudio
import com.example.overdex.battle.replay.*
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The unmodified Pixel archive includes the old exporter's three derived rows after DRAINED. */
class RecordedSimultaneousFaintTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun bothCriesResolveBeforeTheFirstReplayEvenWhenTheSecondArrivedAfterGoodEffort() {
        val file = File(System.getenv("ODX_1255_ARCHIVE") ?: "")
        assumeTrue("Requires the December 21 12:55 Pixel recording archive", file.isFile)
        val saved = ZipFile(file).use { zip ->
            val original = MatchArchiveSerializer.deserialize(zip.getInputStream(zip.getEntry("timeline.json"))
                .bufferedReader().use { it.readText() })
            assertEquals("1b24f040-1a4b-4306-9b5a-e73f64200780", original.matchId)
            val end = original.articles.single { it.payload is ArchivedMatchEnded }
            val gate = original.articles.single { it.sourceId == MatchEndAttackCredit.GATE_SOURCE &&
                (it.payload as ArchivedRawText).value == "DRAINED" }
            val lastCry = original.articles.single { (it.payload as? ArchivedBattleCryLocalized)?.analysisVersion ==
                "ending-overlapping-cries-v1" }
            val arrived = mutableListOf<ArchivedRealityArticle>()
            val hear: SimultaneousSoundLookup = { rows, player, opponent, from, through ->
                measureSavedMoveAudio(zip, rows, player, opponent, from, through)
            }
            // The ledger's append order breaks recordedAt ties. Never sort ingestion by the capture clock.
            val inputs = original.articles.takeWhile { it != gate } + gate
            assertEquals(3, original.articles.size - inputs.size)
            assertTrue(original.articles.takeLast(3).all { it.articleId.startsWith(end.articleId + ":ending-") })
            for (row in inputs.sortedBy { it.recordedAt }) {
                arrived.add(row)
                if (row == end || row == lastCry) {
                    val partial = original.copy(articles = arrived.toList())
                    assertFalse(MatchEndAttackCredit.ready(partial, requireMarker = true))
                    assertSame(partial, MatchEndAttackCredit.resolve(partial, simultaneousSounds = hear))
                    println("Pending at ${row.recordedAt} · ${row.sourceId}")
                }
            }
            assertTrue(end.recordedAt < lastCry.recordedAt && lastCry.recordedAt < gate.recordedAt)
            assertTrue(lastCry.monotonicTimeNanos!! < end.monotonicTimeNanos!!)
            val input = original.copy(articles = arrived)
            val resolved = MatchEndAttackCredit.resolve(input, simultaneousSounds = hear)
            checkSaved(resolved)
            assertEquals(gate.recordedAt, resolved.articles.single { it.payload is ArchivedMatchEnded }.recordedAt)
            checkSaved(resolved.forExport(MatchArchiveExportMode.COMPACT_CITED_EVIDENCE))
            assertEquals(resolved, MatchEndAttackCredit.resolve(resolved, simultaneousSounds = hear))
            assertEquals(ArchivedMatchEnded("LOSS"), end.payload)
            assertTrue(resolved.supersededDecisions.contains(end))
            assertTrue(resolved.supersededDecisions.all { it.payload is ArchivedMatchEnded ||
                it.payload is ArchivedActivePokemonFaintedWitnessed })
            assertTrue((resolved.articles + resolved.supersededDecisions).containsAll(arrived))
            assertEquals(2, resolved.articles.count { it.payload is ArchivedFinishingHitCredited })
            val target = temp.newFile("first-open.odxmatch.zip")
            target.outputStream().use { MatchArchivePackageWriter.write(resolved.forExport(MatchArchiveExportMode.TIMELINE_ONLY), it) }
            val fromDisk = target.inputStream().use { MatchArchivePackageReader.read(it) }
            assertEquals(resolved.copy(mediaIncluded = false), fromDisk)
            checkSaved(fromDisk)
            // Old installs may open the original one-sided save. Reconcile its decision as well.
            val requested = mutableListOf<String>()
            var opens = 0
            val archived: SimultaneousSoundLookup = { rows, player, opponent, from, through ->
                measureSavedMoveAudio(zip, rows, player, opponent, from, through,
                    openArchive = { opens++; file.inputStream() },
                    read = { audio -> requested.add(audio.sha256); null })
            }
            val legacy = MatchEndAttackCredit.resolve(original, simultaneousSounds = archived)
            assertEquals(3, requested.distinct().size)
            assertEquals(1, opens)
            assertEquals(MatchEndAttackCredit.resolve(original, simultaneousSounds = hear), legacy)
            assertSame(legacy, MatchEndAttackCredit.resolve(legacy, simultaneousSounds = archived))
            assertEquals(1, opens)
            checkSaved(legacy)
            assertEquals(1, legacy.articles.count { (it.payload as? ArchivedFinishingHitCredited)?.valid == false })
            checkReplay(legacy)
            System.getenv("ODX_1255_OUTPUT")?.let { out ->
                File(out, "first-open.json").outputStream().use { MatchArchiveSerializer.serializeTo(resolved, it) }
            }
            fromDisk
        }
        checkReplay(saved)
        checkReplay(saved.forExport(MatchArchiveExportMode.COMPACT_CITED_EVIDENCE))
        // A pre-cadence draw has the same testimony and only the earlier cry for impact.
        val cry = saved.articles.mapNotNull { row ->
            row.monotonicTimeNanos?.takeIf {
                (row.payload as? ArchivedActivePokemonFaintedWitnessed)?.basis == MatchEndSimultaneousFaint.BASIS
            }
        }.min()
        val prior = saved.copy(articles = saved.articles.map { row ->
            val hit = row.payload as? ArchivedFinishingHitCredited ?: return@map row
            row.copy(payload = hit.copy(landingAtNanos = cry))
        })
        checkReplay(prior)
        val red = prior.articles.last { (it.payload as? ArchivedActiveHpBarMeasured)?.fillColor == "RED" }
        val later = red.copy(articleId = "later-live", monotonicTimeNanos = cry - 100_000_000L)
        val fallback = MatchReplayModel(prior.copy(articles = prior.articles + later))
        assertEquals(listOf(cry, cry), fallback.finishingAttributions.map { it.landingAtNanos })
    }

    private fun checkSaved(archive: MatchArchive) {
        val rows = archive.articles
        val byId = rows.associateBy { it.articleId }
        assertEquals(rows.size, byId.size)
        val start = rows.single { it.payload == ArchivedMatchStarted }.monotonicTimeNanos!!
        assertEquals("DRAW", rows.mapNotNull { (it.payload as? ArchivedMatchEnded)?.result }.single())
        assertTrue(rows.any { it.sourceId == "GOOD_EFFORT_WITNESS" &&
            (it.payload as? ArchivedRawText)?.value?.filter(Char::isLetter) == "GOODEFFORT" })
        val losses = rows.mapNotNull { it.payload as? ArchivedActivePokemonFaintedWitnessed }
        assertEquals(listOf("Annihilape", "Corviknight", "Gourgeist", "Lanturn", "Oranguru", "Sableye"),
            losses.map { it.speciesName.orEmpty() }.sorted())
        val credits = rows.mapNotNull { it.payload as? ArchivedFinishingHitCredited }.associateBy { it.faintArticleId }
        assertEquals(2, credits.size)
        for ((side, owner, name, target) in expected) {
            val loss = rows.single { (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.speciesName == target }
            val victim = loss.payload as ArchivedActivePokemonFaintedWitnessed
            val hit = credits.getValue(loss.articleId)
            assertTrue(hit.valid)
            assertEquals(MatchEndSimultaneousFaint.BASIS, hit.basis)
            assertEquals(listOf(side, owner, "FAST", name, victim.side, target),
                listOf(hit.attackingSide, hit.attackerSpeciesName, hit.moveKind, hit.moveName, hit.damagedSide, hit.recipientSpeciesName))
            assertNotEquals(side, victim.side)
            val call = byId.getValue(requireNotNull(hit.cryArticleId))
            assertEquals(victim.speciesId, (call.payload as ArchivedBattleCryLocalized).speciesId)
            assertEquals(loss.monotonicTimeNanos, call.monotonicTimeNanos)
            assertEquals(199.290, (loss.monotonicTimeNanos!! - start) / 1e9, .001)
            assertEquals(if (owner == "Annihilape") 198.032 else 197.029, (hit.moveSourceAtNanos - start) / 1e9, .002)
            val audio = byId.getValue(hit.moveArticleId)
            assertEquals(hit.moveSourceAtNanos, (audio.payload as ArchivedDepartureFastMoveSoundMeasured).excerptAtNanos)
            assertTrue(audio.evidenceReferences.orEmpty().any { byId[it]?.payload is ArchivedAudioCaptured })
            // The video brackets the disappearance of both live edges independently of the cries.
            assertTrue("landing ${(hit.landingAtNanos - start) / 1e9}",
                hit.landingAtNanos - start in 198_209_040_000L..198_240_040_000L)
            val sources = rows.single { it.payload == hit }.evidenceReferences.orEmpty()
            assertEquals(2, sources.count { byId[it]?.payload is ArchivedActiveHpBarDamageTickMeasured })
            println("Saved DRAW · $owner $name → $target · sound ${(hit.moveSourceAtNanos-start)/1e9} · impact ${(hit.landingAtNanos-start)/1e9} · faint ${(loss.monotonicTimeNanos-start)/1e9}")
        }
    }

    private val expected = listOf(listOf("PLAYER", "Annihilape", "Low Kick", "Gourgeist"),
        listOf("OPPONENT", "Gourgeist", "Incinerate", "Annihilape"))

    private fun checkReplay(saved: MatchArchive) {
        val model = MatchReplayModel(saved, mapOf("Annihilape" to 979, "Gourgeist" to 711, "Lanturn" to 171,
            "Oranguru" to 765, "Corviknight" to 823, "Sableye" to 302))
        val end = saved.articles.single { it.payload is ArchivedMatchEnded }.monotonicTimeNanos!!
        // Snapshot the shared decision before asking for any markers or scenes.
        val committed = model.finalizedCredits
        val pair = committed.filter { it.basis == MatchEndSimultaneousFaint.BASIS }
        assertEquals(expected.map { it.drop(1) }.toSet(), pair.map { listOf(it.attacker, it.move, it.recipient) }.toSet())
        assertTrue(pair.all { c -> c.sources.isNotEmpty() && c.sources.all { it.articleId in c.citations } })
        val links = model.finishingAttributions.filter { it.basis == MatchEndSimultaneousFaint.BASIS }
        println("Replay credits ${links.map { listOf(it.attackerSpeciesName, it.moveName, it.recipientSpeciesName) }}")
        assertEquals(2, links.size)
        val allFaints = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT }
        assertEquals(allFaints.map { it.label }.toString(), 6, allFaints.size)
        assertTrue(allFaints.map { it.label }.toString(), allFaints.any { it.label.startsWith("Faint · Oranguru") })
        val at = links.map { it.landingAtNanos }.distinct().single()
        assertTrue(at - model.matchStartNanos!! in 198_209_040_000L..198_240_040_000L)
        model.sceneAt(end)
        model.sceneAt(model.startNanos)
        assertSame(committed, model.finalizedCredits)
        assertEquals(allFaints.size, committed.size)
        val last = model.sceneAt(at - 1)
        assertTrue(last.playerHp!!.filledFraction!! > 0f)
        assertTrue(last.opponentHp!!.filledFraction!! > 0f)
        val scene = model.sceneAt(at)
        for (bar in listOf(scene.playerHp!!, scene.opponentHp!!)) {
            assertEquals(0f, bar.filledFraction)
            assertTrue(bar.damageTrailFraction!! > 0f)
            assertTrue(bar.damageTimingReconstructed)
        }
        assertEquals(2, scene.fastMoveActions.size)
        val between = model.sceneAt(at + 500_000_000)
        assertFalse(between.player!!.isFainted || between.opponent!!.isFainted)
        assertTrue(between.fastMoveActions.isEmpty())
        for (t in listOf(at + 500_000_000, links.maxOf { it.faintSourceAtNanos })) {
            val sample = model.sceneAt(t)
            for (bar in listOf(sample.playerHp!!, sample.opponentHp!!)) {
                assertEquals(0f, bar.filledFraction)
                assertNull(bar.damageTrailFraction)
                assertFalse(bar.borderPulse)
            }
        }
        // The independently credited attack occupies the next beat. No filler kick.
        val before = model.sceneAt(at - 350_000_000)
        assertFalse(before.fastMoveActions.any { it.side == "PLAYER" && it.finishingAssociation == null })
        for ((side, owner, move, target) in expected) {
            val link = links.single { it.attackingSide == side }
            assertEquals(listOf(owner, move, target), listOf(link.attackerSpeciesName, link.moveName, link.recipientSpeciesName))
            assertNull(link.reception)
            val faints = model.eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT && it.side == link.recipientSide && target in it.label }
            assertEquals(faints.toString(), 1, faints.size)
            assertEquals(link, faints.single().finishingAttribution)
            assertEquals(1, model.eventMarkers.count { it.kind == ReplayEventMarkerKind.FAST_MOVE && it.finishingAttribution == link })
            assertEquals(1, scene.fastMoveActions.count { it.finishingAssociation == link && it.progress == 1f })
        }
        val after = model.sceneAt(end)
        assertEquals("DRAW", after.outcome)
        assertEquals(0, after.playerResources.pokeBalls)
        assertEquals(0, after.opponentResources.pokeBalls)
        assertTrue(after.fastMoveActions.isEmpty())
        model.sceneAt(at - 6_000_000_000)
        assertEquals(scene, model.sceneAt(at))
        assertEquals(after, model.sceneAt(end))
    }
}
