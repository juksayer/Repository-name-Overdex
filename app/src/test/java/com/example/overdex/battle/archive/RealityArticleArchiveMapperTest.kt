package com.example.overdex.battle.archive

import com.example.overdex.battle.custody.AttackIncoming
import com.example.overdex.battle.custody.ChargeMoveUsedAnnounced
import com.example.overdex.battle.custody.GetReadyWitnessed
import com.example.overdex.battle.custody.DeviceMotionPulseMeasured
import com.example.overdex.battle.custody.ChargeMoveQteVibrationPatternInferred
import com.example.overdex.battle.custody.MatchStarted
import com.example.overdex.battle.custody.MatchRecordStarted
import com.example.overdex.battle.custody.TeamSelectScanStartedByUser
import com.example.overdex.battle.custody.ScreenIgnoredByUser
import com.example.overdex.battle.custody.ObservationRestartedByUser
import com.example.overdex.battle.custody.ObservationSessionStoppedByUser
import com.example.overdex.battle.custody.VsScreenWitnessed
import com.example.overdex.battle.custody.PokemonIdentified
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.custody.SourceId
import com.example.overdex.battle.custody.TestimonyPayload
import com.example.overdex.battle.custody.WitnessOperating
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonTypesWitnessed
import com.example.overdex.battle.custody.ActiveHpBarMeasured
import com.example.overdex.battle.custody.ActiveHpBarMotionCadenceMeasured
import com.example.overdex.battle.custody.ActiveHpBarDamageTickMeasured
import com.example.overdex.battle.custody.PlayerChargeMoveEnergyFillIncreased
import com.example.overdex.battle.custody.PlayerChargeMoveEnergyFillCadenceMeasured
import com.example.overdex.battle.custody.PlayerTeamSlotConfigured
import com.example.overdex.battle.custody.PlayerPokeBallCountMeasured
import com.example.overdex.battle.custody.PlayerBenchHpMeasured
import com.example.overdex.battle.custody.PlayerInactiveHpBarMeasured
import com.example.overdex.battle.custody.ActiveHpBarBorderPulseObserved
import com.example.overdex.battle.custody.ApertureStatus
import com.example.overdex.battle.custody.HpBarBorderPulse
import com.example.overdex.battle.custody.FastMoveRecipientVisualArtifactMeasured
import com.example.overdex.battle.custody.FastMoveRecipientVisualCadenceMeasured
import com.example.overdex.battle.custody.FastMoveEffectiveness
import com.example.overdex.battle.custody.FastMoveEffectivenessWitnessed
import com.example.overdex.battle.custody.FastMoveUseObserved
import com.example.overdex.battle.custody.FastMoveSoundMeasured
import com.example.overdex.battle.custody.FastMoveSoundSearchScope
import com.example.overdex.battle.observation.MatchId
import com.example.overdex.model.PokemonType
import com.example.overdex.battle.reality.ArticleId
import com.example.overdex.battle.reality.RealityArticle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RealityArticleArchiveMapperTest {
    @Test fun `bench HP retains stable owner across screen positions and archive round trip`() {
        val owner = PlayerBenchHpMeasured(0, 2, "Gourgeist", 711, "owned-gourgeist-xxl", 1496, .625f)
        val before = article("bench-before", owner, predecessorIds = listOf(ArticleId("roster-owner")),
            evidenceReferences = listOf("inactive-crop-before"), monotonicTimeNanos = 1_000L)
        val after = article("bench-after", owner.copy(screenSlot = 1),
            predecessorIds = listOf(ArticleId("roster-owner")),
            evidenceReferences = listOf("inactive-crop-after"), monotonicTimeNanos = 2_000L)
        val archive = RealityArticleArchiveMapper.createArchive(matchA, listOf(before, after))
        val json = MatchArchiveSerializer.serialize(archive)
        val restored = MatchArchiveSerializer.deserialize(json)

        assertEquals(archive, restored)
        assertTrue(json.contains("\"kind\": \"player_bench_hp_measured\""))
        assertEquals(ArchivedPlayerBenchHpMeasured(0, 2, "Gourgeist", 711,
            "owned-gourgeist-xxl", 1496, .625f), restored.articles[0].payload)
        assertEquals(ArchivedPlayerBenchHpMeasured(1, 2, "Gourgeist", 711,
            "owned-gourgeist-xxl", 1496, .625f), restored.articles[1].payload)
        assertEquals(listOf(1_000L, 2_000L), restored.articles.map { it.monotonicTimeNanos })
        assertEquals(listOf("roster-owner"), restored.articles[1].predecessorIds)
        assertEquals(listOf("inactive-crop-after"), restored.articles[1].evidenceReferences)

        val streamed = java.io.ByteArrayOutputStream()
        MatchArchiveSerializer.serializeTo(archive, streamed)
        assertEquals(archive, MatchArchiveSerializer.deserialize(streamed.toString(Charsets.UTF_8.name())))
    }

    @Test fun `legacy slot only inactive HP remains unassigned and keeps its original wire fields`() {
        val json = kotlinx.serialization.json.Json { classDiscriminator = "kind" }
        val original = """{"kind":"player_inactive_hp_bar_measured","slot":0,"filledFraction":0.625}"""
        val decoded = json.decodeFromString(ArchivedTestimonyPayload.serializer(), original)

        assertEquals(ArchivedPlayerInactiveHpBarMeasured(0, .625f), decoded)
        assertEquals(decoded, RealityArticleArchiveMapper.map(article("legacy-bench",
            PlayerInactiveHpBarMeasured(0, .625f))).payload)
        assertEquals(json.parseToJsonElement(original), json.parseToJsonElement(
            json.encodeToString(ArchivedTestimonyPayload.serializer(), decoded)))
    }

    @Test fun `complete bar color preserves source time and references without an hp amount`() {
        val observation = com.example.overdex.battle.custody.CompleteHpBarObserved(
            ActivePokemonSide.OPPONENT, 40,80,240,96,400,300,196,0,100,
            "SUSTAINED_DAMAGE_COLOR",100L,50L,255f,100f,
            backgroundMaskedColumns=80, unmaskedUncertainColumns=0)
        val original = RealityArticleArchiveMapper.map(article("complete",observation,
            monotonicTimeNanos=200L,evidenceReferences=listOf("charge-phase")))
        val archive=MatchArchive(matchId="complete",articles=listOf(original))
        val restored=MatchArchiveSerializer.deserialize(MatchArchiveSerializer.serialize(archive))
        assertEquals(archive,restored)
        assertTrue(restored.articles.single().payload is ArchivedCompleteHpBarObserved)
        val payload = restored.articles.single().payload as ArchivedCompleteHpBarObserved
        assertEquals(80,payload.backgroundMaskedColumns)
        assertEquals(0,payload.unmaskedUncertainColumns)
        val legacy = MatchArchiveSerializer.deserialize(MatchArchiveSerializer.serialize(archive)
            .replace(Regex("[,]?\\s*\"backgroundMaskedColumns\"\\s*:\\s*80"), "")
            .replace(Regex("[,]?\\s*\"unmaskedUncertainColumns\"\\s*:\\s*0"), ""))
        val legacyPayload = legacy.articles.single().payload as ArchivedCompleteHpBarObserved
        assertEquals(0,legacyPayload.backgroundMaskedColumns)
        assertEquals(null,legacyPayload.unmaskedUncertainColumns)
    }

    @Test fun `localized cry and unresolved departure preserve timing and audio references`() {
        val cry = com.example.overdex.battle.custody.BattleCryLocalized(776, "reference-hash", .82f, 2_072_000_000)
        val candidate = com.example.overdex.battle.custody.RepeatCryDepartureCandidateObserved(
            776, null, listOf("player-appearance", "opponent-appearance"), listOf("cry-a", "cry-b"))
        val archive = MatchArchive(matchId="match-a", articles=listOf(
            RealityArticleArchiveMapper.map(article("cry-b", cry, monotonicTimeNanos=5_000_000_000,
                evidenceReferences=listOf("preserved-pcm"))),
            RealityArticleArchiveMapper.map(article("candidate", candidate, monotonicTimeNanos=5_000_000_000,
                evidenceReferences=listOf("cry-a", "cry-b", "player-appearance", "opponent-appearance")))))
        val restored = MatchArchiveSerializer.deserialize(MatchArchiveSerializer.serialize(archive))
        assertEquals(archive, restored)
        assertTrue(restored.articles[0].payload is ArchivedBattleCryLocalized)
        assertEquals(null, (restored.articles[1].payload as ArchivedRepeatCryDepartureCandidate).side)
    }

    @Test fun `experimental fill height and unknown values survive archive serialization`() {
        val measured = com.example.overdex.battle.custody.PlayerChargeButtonFillHeightMeasured(
            1, "EXPERIMENTAL_SEPARATOR", 180, 140, 72, 155f, 57f/144f, 2f,
            75, 1461, 665, 230, 816, 1808)
        val unknown = measured.copy(slot=2, status="UNKNOWN_RIM", centerX=null, centerY=null,
            radius=null, separatorY=null, fillHeightFraction=null)
        val archive = MatchArchive(matchId="match-a", articles=listOf(
            RealityArticleArchiveMapper.map(article("height", measured, monotonicTimeNanos=123L)),
            RealityArticleArchiveMapper.map(article("unknown", unknown, monotonicTimeNanos=123L))))
        val restored=MatchArchiveSerializer.deserialize(MatchArchiveSerializer.serialize(archive))
        assertEquals(archive,restored)
        val value=restored.articles.last().payload as ArchivedPlayerChargeButtonFillHeightMeasured
        assertEquals(null,value.fillHeightFraction)
        assertEquals("UNKNOWN_RIM",value.status)
    }


    @Test fun `active form binding archives separately from the original bare badge`() {
        val raw = RealityArticleArchiveMapper.map(article("badge", com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed(
            com.example.overdex.battle.custody.ActivePokemonSide.PLAYER, "Raichu", 26), monotonicTimeNanos = 100L))
        val bound = RealityArticleArchiveMapper.map(article("binding", com.example.overdex.battle.custody.PlayerActiveIdentityResolved(
            "Raichu", "Raichu (Alolan)", 26, 1, 100L, "OBSERVED_TEAM_SELECT_LEAD_AND_PLAYER_SPECIES"),
            monotonicTimeNanos = 100L).copy(predecessorIds = listOf(ArticleId("badge"), ArticleId("scan"))))
        val archive = MatchArchive(matchId = "match-a", articles = listOf(raw, bound))
        val restored = MatchArchiveSerializer.deserialize(MatchArchiveSerializer.serialize(archive))
        assertEquals(archive, restored)
        assertEquals("Raichu", (restored.articles.first().payload as ArchivedActivePokemonSpeciesWitnessed).speciesName)
        assertEquals(1, (restored.articles.last().payload as ArchivedPlayerActiveIdentityResolved).teamSlot)
        assertEquals(listOf("badge", "scan"), restored.articles.last().predecessorIds)
    }

    @Test fun `roster form and separation survive serialization and old roster records load`() {
        val payload = com.example.overdex.battle.custody.PlayerTeamRosterSlotWitnessed(
            1, "Raichu (Alolan)", 26, "fALOLA.s", 0.22f)
        val archived = RealityArticleArchiveMapper.map(article("form", payload,
            evidenceReferences = listOf("sprite-crop"), monotonicTimeNanos = 123L))
        val json = kotlinx.serialization.json.Json { classDiscriminator = "kind" }
        val decoded = json.decodeFromString(ArchivedRealityArticle.serializer(),
            json.encodeToString(ArchivedRealityArticle.serializer(), archived))
        assertEquals(archived, decoded)
        assertEquals("fALOLA.s", (decoded.payload as ArchivedPlayerTeamRosterSlotWitnessed).spriteVariant)
        val old = json.decodeFromString(ArchivedTestimonyPayload.serializer(),
            """{"kind":"player_team_roster_slot","slot":1,"speciesName":"Raichu","speciesId":26}""")
        assertEquals(ArchivedPlayerTeamRosterSlotWitnessed(1, "Raichu", 26), old)
    }

    @Test fun `HP pipeline summary retains typed statistics and timing through compact archive`() {
        val diagnostic = com.example.overdex.battle.observation.HpObservationDiagnostics()
        diagnostic.onFrameReceived(100L, 200L,
            com.example.overdex.model.observation.VisualFramePublication(7L, 11L, 150L), true)
        diagnostic.onLocationCompleted(100L, 210L, 250L,
            mapOf(ActivePokemonSide.PLAYER to "FOUND", ActivePokemonSide.OPPONENT to "RECOVERY_SCAN_THROTTLED"))
        diagnostic.onSubmission(ActivePokemonSide.PLAYER, 100L, 300L)
        diagnostic.onTimelineRecorded(ActivePokemonSide.PLAYER, 100L, 800L)
        val measured = requireNotNull(diagnostic.takeSummary(900L, null,
            com.example.overdex.battle.observation.HpDiagnosticSummaryReason.MATCH_END))
        val mapped = RealityArticleArchiveMapper.map(article("hp-pipeline", measured,
            monotonicTimeNanos = 900L).copy(sourceId = SourceId("HP_OBSERVATION_PIPELINE")))
        val selected = MatchArchiveArticleSelector.select(listOf(mapped), MatchArchiveExportMode.COMPACT_CITED_EVIDENCE)
        assertEquals(listOf(mapped), selected)
        val archive = MatchArchive(matchId = "match-a", articles = selected)
        val restored = MatchArchiveSerializer.deserialize(MatchArchiveSerializer.serialize(archive))
        assertEquals(archive, restored)
        val payload = restored.articles.single().payload as ArchivedHpObservationPipelineMeasured
        assertEquals("HP_OBSERVATION_PIPELINE", restored.articles.single().sourceId)
        assertEquals("MATCH_END", payload.reason)
        assertEquals(7L, payload.latestPublicationStreamId)
        assertEquals(11L, payload.latestPublicationSequenceNumber)
        assertEquals(40L, payload.window.locatorDuration.minimumNanos)
        assertEquals(500L, payload.window.player.submissionToTimeline.minimumNanos)
        assertEquals(1L, payload.window.opponent.missesByReason["RECOVERY_SCAN_THROTTLED"])
        assertEquals(0, payload.pendingSubmissions)
        assertEquals(emptyList<String>(), restored.articles.single().evidenceReferences ?: emptyList<String>())
    }

    @Test fun `HP pipeline summary preserves unknown metadata and empty timings instead of zero latency`() {
        val measured = com.example.overdex.battle.custody.HpObservationPipelineMeasured(
            windowStartedAtNanos = 100L, windowEndedAtNanos = 200L, reason = "SESSION_STOP",
            histogramUpperBoundsNanos = listOf(1L, Long.MAX_VALUE),
            window = com.example.overdex.battle.custody.HpPipelineStatistics(framesReceived = 2L,
                receivesWithoutPublicationMetadata = 2L),
            cumulative = com.example.overdex.battle.custody.HpPipelineStatistics(),
            pendingSubmissions = 0, oldestPendingAgeNanos = null,
            latestPublicationStreamId = null, latestPublicationSequenceNumber = null,
        )
        val archive = MatchArchive(matchId = "match-a", articles = listOf(
            RealityArticleArchiveMapper.map(article("unknown-hp-pipeline", measured))))
        val restored = MatchArchiveSerializer.deserialize(MatchArchiveSerializer.serialize(archive))
        assertEquals(archive, restored)
        val payload = restored.articles.single().payload as ArchivedHpObservationPipelineMeasured
        assertEquals(null, payload.latestPublicationStreamId)
        assertEquals(null, payload.window.publicationToReceipt.meanNanos)
        assertEquals(0L, payload.window.publicationToReceipt.sampleCount)
    }

    @Test fun `HP internal locator and post sampling statistics survive typed compact archive`() {
        val diagnostic = com.example.overdex.battle.observation.HpObservationDiagnostics()
        diagnostic.start(100L, null)
        diagnostic.onLocationCompleted(100L, 110L, 210L, mapOf(ActivePokemonSide.PLAYER to "FOUND"),
            com.example.overdex.battle.observation.HpBarLocatorTimings(true, 3L, 50L, mapOf(
                com.example.overdex.battle.observation.HpBarLocatorStage.LOCAL_SEARCH to
                    com.example.overdex.battle.observation.HpBarStageTiming(20L, 5L, 1),
                com.example.overdex.battle.observation.HpBarLocatorStage.PIXEL_EXTRACTION to
                    com.example.overdex.battle.observation.HpBarStageTiming(10L, null, 2),
            )))
        diagnostic.onPostLocatorSampling(ActivePokemonSide.PLAYER, 8L, null)
        val measured = requireNotNull(diagnostic.takeSummary(300L, null,
            com.example.overdex.battle.observation.HpDiagnosticSummaryReason.SESSION_STOP))
        val mapped = RealityArticleArchiveMapper.map(article("internal-hp-timing", measured))
        val selected = MatchArchiveArticleSelector.select(listOf(mapped), MatchArchiveExportMode.COMPACT_CITED_EVIDENCE)
        val archive = MatchArchive(matchId = "match-a", articles = selected)
        val restored = MatchArchiveSerializer.deserialize(MatchArchiveSerializer.serialize(archive))
        assertEquals(archive, restored)
        val payload = restored.articles.single().payload as ArchivedHpObservationPipelineMeasured
        val locator = requireNotNull(payload.window.locatorBreakdown)
        assertEquals(1L, locator.timedPasses)
        assertEquals(3L, locator.lockWait.minimumNanos)
        assertEquals(50L, locator.threadCpu.minimumNanos)
        assertEquals(2L, locator.pixelExtraction.calls)
        assertEquals(1L, locator.pixelExtraction.cpuUnavailablePasses)
        assertEquals(null, locator.pixelExtraction.threadCpu.meanNanos)
        val sampling = requireNotNull(payload.window.player.postLocatorSampling)
        assertEquals(8L, sampling.elapsed.minimumNanos)
        assertEquals(null, sampling.threadCpu.meanNanos)
        assertEquals(null, payload.window.opponent.postLocatorSampling)
    }

    @Test fun `older HP pipeline JSON loads without internal timing fields or invented CPU values`() {
        val json = kotlinx.serialization.json.Json { classDiscriminator = "kind" }
        val restored = json.decodeFromString(ArchivedTestimonyPayload.serializer(), """{
            "kind":"hp_observation_pipeline_measured",
            "windowStartedAtNanos":100,"windowEndedAtNanos":200,"reason":"PERIODIC",
            "histogramUpperBoundsNanos":[1,9223372036854775807],
            "window":{"framesReceived":2,"player":{"found":1}},"cumulative":{},
            "pendingSubmissions":0,"oldestPendingAgeNanos":null,
            "latestPublicationStreamId":null,"latestPublicationSequenceNumber":null
        }""") as ArchivedHpObservationPipelineMeasured
        assertEquals(2L, restored.window.framesReceived)
        assertEquals(1L, restored.window.player.found)
        assertEquals(null, restored.window.locatorBreakdown)
        assertEquals(null, restored.cumulative.locatorBreakdown)
        assertEquals(null, restored.window.player.postLocatorSampling)
        assertEquals(null, restored.window.opponent.postLocatorSampling)
    }

    private val matchA = MatchId("match-a")
    private val matchB = MatchId("match-b")

    @Test fun `species repair keeps damaged text basis and original evidence through compact archive`() {
        val raw = article("raw-species", RawTestimony("s armory"), monotonicTimeNanos = 500L)
        val identity = article("species", com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed(
            ActivePokemonSide.OPPONENT, "Skarmory", 227,
            ocrText = "s armory", ocrMatchBasis = "UNAMBIGUOUS_CATALOGUE_MISSING_LETTERS_1",
        ), evidenceReferences = listOf(raw.id.value), monotonicTimeNanos = 500L)
        val mapped = listOf(raw, identity).map(RealityArticleArchiveMapper::map)
        val selected = MatchArchiveArticleSelector.select(mapped, MatchArchiveExportMode.COMPACT_CITED_EVIDENCE)
        val json = kotlinx.serialization.json.Json { classDiscriminator = "kind" }
        val decoded = selected.map {
            json.decodeFromString(ArchivedRealityArticle.serializer(),
                json.encodeToString(ArchivedRealityArticle.serializer(), it))
        }
        assertEquals(mapped, decoded)
        assertEquals("s armory", (decoded.first().payload as ArchivedRawText).value)
        val resolved = decoded.last().payload as ArchivedActivePokemonSpeciesWitnessed
        assertEquals("Skarmory", resolved.speciesName)
        assertEquals("s armory", resolved.ocrText)
        assertEquals("UNAMBIGUOUS_CATALOGUE_MISSING_LETTERS_1", resolved.ocrMatchBasis)
        assertEquals(listOf("raw-species"), decoded.last().evidenceReferences)
        assertEquals(500L, decoded.last().monotonicTimeNanos)
        val legacy = json.decodeFromString(ArchivedTestimonyPayload.serializer(),
            """{"kind":"active_pokemon_species_witnessed","side":"OPPONENT","speciesName":"Sneasel","speciesId":215}""")
            as ArchivedActivePokemonSpeciesWitnessed
        assertEquals(null, legacy.ocrText)
        assertEquals(null, legacy.ocrMatchBasis)
    }

    @Test fun `OCR filtering preserves raw words crop footprint and source time through compact export`() {
        val footprint = com.example.overdex.model.observation.OcrBox(20f, -50f, 300f, 400f)
        val word = com.example.overdex.model.observation.OcrWordEvidence("Foul", 0,
            com.example.overdex.model.observation.OcrBox(30f, 1f, 60f, 14f), violetFraction = .2f,
            decision = "HUD_SIZE_COLOR_POSITION")
        val evidence = com.example.overdex.model.observation.OcrTextEvidence(
            "RAW", "Foul", "", listOf(word), 672, 20.16f)
        val crop = article("crop", com.example.overdex.battle.custody.CropCaptured(
            com.example.overdex.battle.artifact.CropArtifactReference("artifacts/crops/test.png", "hash", 100L),
            com.example.overdex.battle.observation.BattleCropProvenance("AnnouncementCrop", 672, 1493,
                com.example.overdex.battle.observation.BattleCropBounds(50, 453, 622, 509)), footprint),
            monotonicTimeNanos = 500L)
        val raw = article("raw", RawTestimony(evidence.rawText, evidence),
            evidenceReferences = listOf("crop"), monotonicTimeNanos = 500L)
        val accepted = article("accepted", RawTestimony(""), evidenceReferences = listOf("raw", "crop"),
            monotonicTimeNanos = 500L)
        val mapped = listOf(crop, raw, accepted).map(RealityArticleArchiveMapper::map)
        val compact = MatchArchiveArticleSelector.select(mapped, MatchArchiveExportMode.COMPACT_CITED_EVIDENCE)
        val json = kotlinx.serialization.json.Json { classDiscriminator = "kind" }
        val decoded = compact.map {
            json.decodeFromString(ArchivedRealityArticle.serializer(),
                json.encodeToString(ArchivedRealityArticle.serializer(), it))
        }
        assertEquals(mapped, decoded)
        assertEquals(footprint, (decoded.first().payload as ArchivedCropCaptured).overlayBounds)
        assertEquals(ArchivedRawText("Foul", evidence), decoded[1].payload)
        assertEquals(500L, decoded[2].monotonicTimeNanos)
        assertEquals(listOf("raw", "crop"), decoded[2].evidenceReferences)
    }

    @Test fun `old OCR and crop archives need no size or overlay metadata`() {
        val json = kotlinx.serialization.json.Json { classDiscriminator = "kind" }
        val raw = json.decodeFromString(ArchivedTestimonyPayload.serializer(),
            """{"kind":"raw_text","value":"Sneasel"}""") as ArchivedRawText
        val crop = json.decodeFromString(ArchivedTestimonyPayload.serializer(), """{
            "kind":"crop_captured","artifactPath":"artifacts/crops/a.png","sha256":"hash",
            "byteCount":100,"mediaType":"image/png","cropName":"species","sourceWidth":672,
            "sourceHeight":1493,"cropLeft":493,"cropTop":96,"cropRight":650,"cropBottom":128
        }""") as ArchivedCropCaptured
        assertEquals(null, raw.ocr)
        assertEquals(null, crop.overlayBounds)
        assertEquals("Sneasel", raw.value)
    }

    @Test fun `global HP coordinates preserve source dimensions and old archives remain crop relative`() {
        val payload = ActiveHpBarMeasured(ActivePokemonSide.OPPONENT, 395, 600, 587, 617, .9f, 672, 1493)
        val archived = RealityArticleArchiveMapper.map(article(id = "source-hp", payload = payload)).payload as ArchivedActiveHpBarMeasured
        assertEquals(672, archived.sourceWidth)
        assertEquals(1493, archived.sourceHeight)
        val legacy = kotlinx.serialization.json.Json.decodeFromString<ArchivedActiveHpBarMeasured>(
            """{"side":"OPPONENT","barLeft":10,"barTop":20,"barRight":200,"barBottom":37,"filledFraction":0.9}"""
        )
        assertEquals(null, legacy.sourceWidth)
        assertEquals(null, legacy.sourceHeight)
        assertEquals(null, legacy.fillColor)
    }

    @Test fun `measured HP fill colors retain geometry timing and provenance through archive serialization`() {
        val measuredColors = listOf("GREEN", "YELLOW", "RED", "EMPTY")
        val fractions = listOf(.9f, .4f, .1f, 0f)
        val mapped = measuredColors.mapIndexed { index, color ->
            RealityArticleArchiveMapper.map(article(
                id = "hp-color-$index",
                payload = ActiveHpBarMeasured(
                    side = ActivePokemonSide.OPPONENT,
                    barLeft = 240,
                    barTop = 600,
                    barRight = 432,
                    barBottom = 617,
                    filledFraction = fractions[index],
                    sourceWidth = 672,
                    sourceHeight = 1493,
                    fillColor = color
                ),
                evidenceReferences = listOf("impact-crop-$index"),
                monotonicTimeNanos = 1_000_000_000L + index
            ))
        }
        val archive = MatchArchive(matchId = "match-a", articles = mapped)
        val encoded = MatchArchiveSerializer.serialize(archive)
        val restored = MatchArchiveSerializer.deserialize(encoded)

        assertEquals(archive, restored)
        restored.articles.forEachIndexed { index, article ->
            val measured = article.payload as ArchivedActiveHpBarMeasured
            assertEquals(measuredColors[index], measured.fillColor)
            assertEquals(fractions[index], measured.filledFraction)
            assertEquals(240, measured.barLeft)
            assertEquals(600, measured.barTop)
            assertEquals(432, measured.barRight)
            assertEquals(617, measured.barBottom)
            assertEquals(672, measured.sourceWidth)
            assertEquals(1493, measured.sourceHeight)
            assertEquals(listOf("impact-crop-$index"), article.evidenceReferences)
            assertEquals(1_000_000_000L + index, article.monotonicTimeNanos)
        }
        assertTrue(encoded.contains("\"fillColor\""))
    }

    @Test fun `old global HP measurements decode with no sampled fill color`() {
        val json = kotlinx.serialization.json.Json { classDiscriminator = "kind" }
        val legacy = json.decodeFromString(ArchivedTestimonyPayload.serializer(), """{
            "kind":"active_hp_bar_measured","side":"OPPONENT","barLeft":240,"barTop":600,
            "barRight":432,"barBottom":617,"filledFraction":0.9,"sourceWidth":672,"sourceHeight":1493
        }""") as ArchivedActiveHpBarMeasured

        assertEquals(null, legacy.fillColor)
        assertEquals(672, legacy.sourceWidth)
        assertEquals(1493, legacy.sourceHeight)
        assertEquals(legacy, json.decodeFromString(ArchivedTestimonyPayload.serializer(),
            json.encodeToString(ArchivedTestimonyPayload.serializer(), legacy)))
    }

    @Test
    fun `player shield measurement survives archive serialization with provenance`() {
        val archived = RealityArticleArchiveMapper.map(article(
            id = "player-shield",
            payload = com.example.overdex.battle.custody.PlayerShieldCountMeasured(1),
            evidenceReferences = listOf("shield-crop-1", "shield-crop-2"),
            monotonicTimeNanos = 1_000_000_000L,
        ))
        val json = kotlinx.serialization.json.Json { classDiscriminator = "kind" }
        val encoded = json.encodeToString(ArchivedRealityArticle.serializer(), archived)
        val decoded = json.decodeFromString(ArchivedRealityArticle.serializer(), encoded)
        assertEquals(ArchivedPlayerShieldCountMeasured(1), decoded.payload)
        assertEquals(listOf("shield-crop-1", "shield-crop-2"), decoded.evidenceReferences)
        assertEquals(1_000_000_000L, decoded.monotonicTimeNanos)
    }

    @Test
    fun `maps raw text while preserving article provenance`() {
        val article = article(
            id = "article-1",
            payload = RawTestimony("Vaporeon"),
            predecessorIds = listOf(ArticleId("predecessor-1")),
            confidence = 0.85f,
            sequenceNumber = 17L,
            evidenceReferences = listOf("frame-17"),
            monotonicTimeNanos = 3_000_000L
        )

        val archived = RealityArticleArchiveMapper.map(article)

        assertEquals("article-1", archived.articleId)
        assertEquals("match-a", archived.matchId)
        assertEquals(100L, archived.perceivedAt)
        assertEquals(110L, archived.recordedAt)
        assertEquals("SPECIES_WITNESS", archived.sourceId)
        assertEquals(ArchivedRawText("Vaporeon"), archived.payload)
        assertEquals(listOf("predecessor-1"), archived.predecessorIds)
        assertEquals(0.85f, archived.confidence)
        assertEquals(17L, archived.sequenceNumber)
        assertEquals(listOf("frame-17"), archived.evidenceReferences)
        assertEquals(3_000_000L, archived.monotonicTimeNanos)
    }

    @Test
    fun `maps supported testimony payloads without reclassifying them`() {
        val recordStarted = RealityArticleArchiveMapper.map(
            article(id = "record-started", payload = MatchRecordStarted)
        )
        val vsScreen = RealityArticleArchiveMapper.map(
            article(id = "vs-screen", payload = VsScreenWitnessed)
        )
        val attack = RealityArticleArchiveMapper.map(
            article(id = "attack", payload = AttackIncoming)
        )
        val species = RealityArticleArchiveMapper.map(
            article(id = "species", payload = PokemonIdentified("Sneasel"))
        )
        val rawInt = RealityArticleArchiveMapper.map(
            article(id = "raw-int", payload = RawTestimony(25))
        )
        val matchStarted = RealityArticleArchiveMapper.map(
            article(id = "match-started", payload = MatchStarted)
        )

        assertEquals(ArchivedMatchRecordStarted, recordStarted.payload)
        assertEquals(ArchivedVsScreenWitnessed, vsScreen.payload)
        assertEquals(ArchivedAttackIncoming, attack.payload)
        assertEquals(ArchivedPokemonIdentified("Sneasel"), species.payload)
        assertEquals(ArchivedRawInt(25), rawInt.payload)
        assertEquals(ArchivedMatchStarted, matchStarted.payload)
    }

    @Test
    fun `maps witness operating coverage without treating it as an observation`() {
        val article = article(id = "coverage", payload = WitnessOperating(operating = true))

        assertEquals(ArchivedWitnessOperating(operating = true), RealityArticleArchiveMapper.map(article).payload)
    }

    @Test
    fun `maps field controls as typed testimony`() {
        assertEquals(
            ArchivedTeamSelectScanStartedByUser,
            RealityArticleArchiveMapper.map(article(id = "scan", payload = TeamSelectScanStartedByUser)).payload
        )
        assertEquals(
            ArchivedScreenIgnoredByUser,
            RealityArticleArchiveMapper.map(article(id = "ignore", payload = ScreenIgnoredByUser)).payload
        )
        assertEquals(
            ArchivedObservationRestartedByUser,
            RealityArticleArchiveMapper.map(article(id = "restart", payload = ObservationRestartedByUser)).payload
        )
        assertEquals(
            ArchivedObservationSessionStoppedByUser,
            RealityArticleArchiveMapper.map(article(id = "stop", payload = ObservationSessionStoppedByUser)).payload
        )
    }

    @Test
    fun `maps current team configuration as reference input`() {
        val payload = PlayerTeamSlotConfigured(
            slot = 2,
            speciesName = "Gourgeist",
            speciesId = 711,
            fastMoveName = "Incinerate",
            chargedMoveNames = listOf("Seed Bomb", "Shadow Ball")
        )

        assertEquals(
            ArchivedPlayerTeamSlotConfigured(2, "Gourgeist", 711, "Incinerate", listOf("Seed Bomb", "Shadow Ball")),
            RealityArticleArchiveMapper.map(article(id = "team-config", payload = payload)).payload
        )
    }

    @Test
    fun `maps typed announcement testimony without replacing its crop evidence`() {
        assertEquals(
            ArchivedGetReadyWitnessed,
            RealityArticleArchiveMapper.map(article(id = "get-ready", payload = GetReadyWitnessed)).payload
        )
        assertEquals(
            ArchivedChargeMoveUsedAnnounced,
            RealityArticleArchiveMapper.map(article(id = "charge-used", payload = ChargeMoveUsedAnnounced)).payload
        )
    }

    @Test
    fun `maps raw device motion separately from its charge move qte conclusion`() {
        assertEquals(
            ArchivedDeviceMotionPulseMeasured(80L, 1.2f, 0.7f, 8, "LINEAR_ACCELERATION"),
            RealityArticleArchiveMapper.map(article(
                id = "motion",
                payload = DeviceMotionPulseMeasured(80L, 1.2f, 0.7f, 8)
            )).payload
        )
        assertEquals(
            ArchivedChargeMoveQteVibrationPatternInferred(
                "PLAYER", 3, 2_000_000_000L, "THREE_SHORT_DEVICE_MOTION_PULSES"
            ),
            RealityArticleArchiveMapper.map(article(
                id = "qte",
                payload = ChargeMoveQteVibrationPatternInferred(
                    pulseCount = 3,
                    windowNanos = 2_000_000_000L
                )
            )).payload
        )
    }

    @Test
    fun `maps active type icon testimony with its original side and measurement`() {
        val payload = ActivePokemonTypesWitnessed(
            side = ActivePokemonSide.OPPONENT,
            types = listOf(PokemonType.DARK, PokemonType.ICE),
            similarity = 0.91f
        )

        assertEquals(
            ArchivedActivePokemonTypesWitnessed(
                side = "OPPONENT",
                types = listOf("DARK", "ICE"),
                similarity = 0.91f,
                basis = "POKEMON_GO_TYPE_ICON_REFERENCE_MATCH"
            ),
            RealityArticleArchiveMapper.map(article(id = "types", payload = payload)).payload
        )
    }

    @Test
    fun `maps active HP evidence without turning it into a faint or move claim`() {
        val payload = ActiveHpBarMeasured(
            side = ActivePokemonSide.OPPONENT,
            barLeft = 0,
            barTop = 775,
            barRight = 301,
            barBottom = 804,
            filledFraction = 0.71f
        )

        assertEquals(
            ArchivedActiveHpBarMeasured(
                side = "OPPONENT",
                barLeft = 0,
                barTop = 775,
                barRight = 301,
                barBottom = 804,
                filledFraction = 0.71f
            ),
            RealityArticleArchiveMapper.map(article(id = "active-hp", payload = payload)).payload
        )
    }

    @Test
    fun `maps player poke ball count as its own badge observation`() {
        assertEquals(
            ArchivedPlayerPokeBallCountMeasured(visibleCount = 1, maximumCount = 3),
            RealityArticleArchiveMapper.map(
                article(id = "player-balls", payload = PlayerPokeBallCountMeasured(1))
            ).payload
        )
    }

    @Test
    fun `maps HP cadence as a measurement rather than a move identity`() {
        val payload = ActiveHpBarMotionCadenceMeasured(
            movingSide = ActivePokemonSide.PLAYER,
            intervalNanos = 1_500_000_000L,
            verticalExcursionPixels = 42f,
            sampleCount = 7
        )

        assertEquals(
            ArchivedActiveHpBarMotionCadenceMeasured("PLAYER", 1_500_000_000L, 42f, 7),
            RealityArticleArchiveMapper.map(article(id = "cadence", payload = payload)).payload
        )
    }

    @Test
    fun `maps player charged control fill evidence and its independent cadence`() {
        assertEquals(
            ArchivedPlayerChargeMoveEnergyFillIncreased(
                listOf(0.1f, 0.2f), listOf(0.2f, 0.3f), listOf(0, 1)
            ),
            RealityArticleArchiveMapper.map(article(
                id = "energy-fill",
                payload = PlayerChargeMoveEnergyFillIncreased(
                    listOf(0.1f, 0.2f), listOf(0.2f, 0.3f), listOf(0, 1)
                )
            )).payload
        )
        assertEquals(
            ArchivedPlayerChargeMoveEnergyFillCadenceMeasured(500_000_000L, listOf(0, 1)),
            RealityArticleArchiveMapper.map(article(
                id = "energy-fill-cadence",
                payload = PlayerChargeMoveEnergyFillCadenceMeasured(500_000_000L, listOf(0, 1))
            )).payload
        )
    }

    @Test
    fun `maps each HP border pulse as an independent measurement`() {
        val payload = ActiveHpBarBorderPulseObserved(
            damagedBarSide = ActivePokemonSide.PLAYER,
            peakColorDistance = 0.42f,
            sampleCount = 6
        )

        assertEquals(
            ArchivedActiveHpBarBorderPulseObserved("PLAYER", 0.42f, 6),
            RealityArticleArchiveMapper.map(article(id = "pulse", payload = payload)).payload
        )
    }

    @Test
    fun `maps HP border aperture status without adding a battle conclusion`() {
        val payload = HpBarBorderPulse(
            barSide = ActivePokemonSide.PLAYER,
            status = ApertureStatus.PRESENT,
            peakColorDistance = 0.42f,
            sampleCount = 6,
            peakOrangeFraction = 0.31f,
            baselineWhiteFraction = 0.78f
        )

        assertEquals(
            ArchivedHpBarBorderPulse("PLAYER", "PRESENT", 0.42f, 6, 0.31f, 0.78f),
            RealityArticleArchiveMapper.map(article(id = "aperture-pulse", payload = payload)).payload
        )
    }

    @Test
    fun `maps recipient visual artifact features without claiming a move type`() {
        val payload = FastMoveRecipientVisualArtifactMeasured(
            damagedSide = ActivePokemonSide.OPPONENT,
            changedPixelFraction = 0.24f,
            meanColorDistance = 0.31f,
            meanRed = 0.8f,
            meanGreen = 0.2f,
            meanBlue = 0.1f,
            centroidX = 0.65f,
            centroidY = 0.42f,
            changedSampleCount = 138
        )

        assertEquals(
            ArchivedFastMoveRecipientVisualArtifactMeasured(
                "OPPONENT", 0.24f, 0.31f, 0.8f, 0.2f, 0.1f, 0.65f, 0.42f, 138
            ),
            RealityArticleArchiveMapper.map(article(id = "recipient-artifact", payload = payload)).payload
        )
    }

    @Test
    fun `maps fast move effectiveness without inventing a damaged side`() {
        val payload = FastMoveEffectivenessWitnessed(
            effectiveness = FastMoveEffectiveness.SUPER_EFFECTIVE,
            damagedSide = null,
            recognizedText = "SUPER EFFECTIVE!"
        )

        assertEquals(
            ArchivedFastMoveEffectivenessWitnessed(
                effectiveness = "SUPER_EFFECTIVE",
                damagedSide = null,
                recognizedText = "SUPER EFFECTIVE!"
            ),
            RealityArticleArchiveMapper.map(article(id = "effectiveness", payload = payload)).payload
        )
    }

    @Test
    fun `maps a fused fast move use with its appearance and evidence kinds`() {
        val payload = FastMoveUseObserved(
            useId = "fast-move-use:pulse-1",
            attackingSide = ActivePokemonSide.OPPONENT,
            damagedSide = ActivePokemonSide.PLAYER,
            appearanceId = "sealeo-appearance",
            attackerSpeciesName = "Sealeo",
            evidenceKinds = listOf("HP_BORDER_PULSE", "RECIPIENT_VISUAL_ARTIFACT")
        )

        assertEquals(
            ArchivedFastMoveUseObserved(
                useId = "fast-move-use:pulse-1",
                attackingSide = "OPPONENT",
                damagedSide = "PLAYER",
                appearanceId = "sealeo-appearance",
                attackerSpeciesName = "Sealeo",
                evidenceKinds = listOf("HP_BORDER_PULSE", "RECIPIENT_VISUAL_ARTIFACT"),
                basis = "FUSED_SIDE_ATTRIBUTED_FAST_MOVE_EVIDENCE"
            ),
            RealityArticleArchiveMapper.map(article(id = "use", payload = payload)).payload
        )
    }

    @Test
    fun `maps hp damage ticks as measurements on the damaged side`() {
        val payload = ActiveHpBarDamageTickMeasured(
            damagedSide = ActivePokemonSide.PLAYER,
            beforeFraction = 0.82f,
            afterFraction = 0.68f,
            lostFraction = 0.14f
        )

        assertEquals(
            ArchivedActiveHpBarDamageTickMeasured("PLAYER", 0.82f, 0.68f, 0.14f),
            RealityArticleArchiveMapper.map(article(id = "hp-tick", payload = payload)).payload
        )
    }

    @Test
    fun `maps recipient visual cadence independently from artifact appearance`() {
        val payload = FastMoveRecipientVisualCadenceMeasured(
            damagedSide = ActivePokemonSide.PLAYER,
            intervalNanos = 500_000_000L
        )

        assertEquals(
            ArchivedFastMoveRecipientVisualCadenceMeasured("PLAYER", 500_000_000L),
            RealityArticleArchiveMapper.map(article(id = "recipient-artifact-cadence", payload = payload)).payload
        )
    }

    @Test
    fun `maps fast move sound metadata without presenting it as a move identity`() {
        val payload = FastMoveSoundMeasured(
            audible = true,
            onsetOffsetNanos = 500_000_000L,
            soundDurationNanos = 220_000_000L,
            spectralCentroidHz = 930f,
            peakAmplitude = 0.43f,
            attackingSide = ActivePokemonSide.OPPONENT,
            soundOnsetMonotonicNanos = 1_500_000_000L,
        )

        assertEquals(
            ArchivedFastMoveSoundMeasured(
                true, 500_000_000L, 220_000_000L, 930f, 0.43f,
                "OPPONENT", 1_500_000_000L,
            ),
            RealityArticleArchiveMapper.map(article(id = "fast-sound", payload = payload)).payload
        )
    }

    @Test fun `reference sound rankings round trip and old recordings default to no reference proof`() {
        val candidate = com.example.overdex.battle.custody.FastMoveSoundCandidate("Spark", "sha", .98f, .92f,
            100_000_000L, 200_000_000L, 416_000_000L)
        val payload = FastMoveSoundMeasured(false, null, null, null, .3f,
            cueAttackingSide = ActivePokemonSide.PLAYER, analysisVersion = "spectral-sequence-v1",
            referenceCandidates = listOf(candidate, candidate.copy(moveName = "Tackle", similarity = .7f)), referenceMatchAccepted = true)
        val archived = RealityArticleArchiveMapper.map(article("reference", payload))
        val p = archived.payload as ArchivedFastMoveSoundMeasured
        assertEquals(null, p.attackingSide)
        assertEquals("PLAYER", p.cueAttackingSide)
        assertEquals("Spark", p.referenceCandidates.first().moveName)
        val json = kotlinx.serialization.json.Json { classDiscriminator = "kind" }
        assertEquals(archived, json.decodeFromString(ArchivedRealityArticle.serializer(),
            json.encodeToString(ArchivedRealityArticle.serializer(), archived)))
        val old = json.decodeFromString(ArchivedTestimonyPayload.serializer(),
            """{"kind":"fast_move_sound_measured","audible":false,"peakAmplitude":0.1}""") as ArchivedFastMoveSoundMeasured
        assertEquals(false, old.referenceMatchAccepted)
        assertEquals(emptyList<ArchivedFastMoveSoundCandidate>(), old.referenceCandidates)
        assertEquals(emptyList<ArchivedFastMoveSoundSearchScope>(), old.referenceSearchScopes)
    }

    @Test fun `sound search scopes preserve requested moves without claiming a missing reference was scored`() {
        val scopes = listOf(
            FastMoveSoundSearchScope(ActivePokemonSide.PLAYER, "Golbat", listOf("Wing Attack"),
                listOf("player-species", "configured-team")),
            FastMoveSoundSearchScope(ActivePokemonSide.OPPONENT, "Mawile", listOf("Fire Fang", "Ice Fang"),
                listOf("opponent-species")),
        )
        val candidate = com.example.overdex.battle.custody.FastMoveSoundCandidate(
            "Wing Attack", "reference-sha", .97f, .91f, 0L, 16_000_000L, 416_000_000L)
        val measured = FastMoveSoundMeasured(false, null, null, null, .3f,
            analysisVersion = "spectral-sequence-v1", referenceCandidates = listOf(candidate),
            referenceSearchScopes = scopes)
        val archive = RealityArticleArchiveMapper.createArchive(matchA, listOf(article("scoped-sound", measured)))
        val restored = MatchArchiveSerializer.deserialize(MatchArchiveSerializer.serialize(archive))
        assertEquals(archive, restored)
        assertEquals(1, restored.schemaVersion)
        val sound = restored.articles.single().payload as ArchivedFastMoveSoundMeasured
        assertEquals(listOf(
            ArchivedFastMoveSoundSearchScope("PLAYER", "Golbat", listOf("Wing Attack"),
                listOf("player-species", "configured-team")),
            ArchivedFastMoveSoundSearchScope("OPPONENT", "Mawile", listOf("Fire Fang", "Ice Fang"),
                listOf("opponent-species")),
        ), sound.referenceSearchScopes)
        assertEquals(listOf("Wing Attack"), sound.referenceCandidates.map { it.moveName })
        assertEquals(null, sound.attackingSide)
        assertEquals(false, sound.referenceMatchAccepted)
    }

    @Test fun `scope context IDs default empty when optional metadata is absent`() {
        val json = kotlinx.serialization.json.Json { classDiscriminator = "kind" }
        val sound = json.decodeFromString(ArchivedTestimonyPayload.serializer(), """
            {"kind":"fast_move_sound_measured","audible":false,"peakAmplitude":0.1,
             "referenceSearchScopes":[{"side":"OPPONENT","speciesName":"Combusken","moveNames":["Ember","Peck"]}]}
        """.trimIndent()) as ArchivedFastMoveSoundMeasured
        assertEquals(listOf(ArchivedFastMoveSoundSearchScope("OPPONENT", "Combusken", listOf("Ember", "Peck"))),
            sound.referenceSearchScopes)
        assertEquals(emptyList<String>(), sound.referenceSearchScopes.single().contextArticleIds)
        assertEquals(emptyList<ArchivedFastMoveSoundCandidate>(), sound.referenceCandidates)
    }

    @Test
    fun `creates archive only from articles belonging to requested match`() {
        val first = article(id = "first", payload = RawTestimony("One"))
        val second = article(id = "second", payload = RawTestimony("Two"))

        val archive = RealityArticleArchiveMapper.createArchive(
            matchId = matchA,
            articles = listOf(first, second)
        )

        assertEquals(1, archive.schemaVersion)
        assertEquals("match-a", archive.matchId)
        assertEquals(listOf("first", "second"), archive.articles.map { it.articleId })
    }

    @Test
    fun `rejects article without match membership`() {
        val article = article(
            id = "orphan",
            matchId = null,
            payload = RawTestimony("Unknown")
        )

        assertIllegalArgument("null matchId") {
            RealityArticleArchiveMapper.map(article)
        }
    }

    @Test
    fun `rejects articles belonging to another match`() {
        val foreignArticle = article(
            id = "foreign",
            matchId = matchB,
            payload = RawTestimony("Foreign")
        )

        assertIllegalArgument("does not match requested matchId") {
            RealityArticleArchiveMapper.createArchive(
                matchId = matchA,
                articles = listOf(foreignArticle)
            )
        }
    }

    @Test
    fun `rejects unsupported raw testimony without flattening it`() {
        val article = article(
            id = "unsupported",
            payload = RawTestimony(12345L)
        )

        assertIllegalArgument("Unsupported RawTestimony data type") {
            RealityArticleArchiveMapper.map(article)
        }
    }

    @Test
    fun `archive JSON round trips without changing records`() {
        val archive = MatchArchive(
            matchId = "match-a",
            articles = listOf(
                ArchivedRealityArticle(
                    articleId = "article-1",
                    matchId = "match-a",
                    perceivedAt = 100L,
                    recordedAt = 110L,
                    sourceId = "SPECIES_WITNESS",
                    payload = ArchivedPokemonIdentified("Vaporeon"),
                    predecessorIds = listOf("predecessor-1"),
                    confidence = 0.85f,
                    sequenceNumber = 17L,
                    evidenceReferences = listOf("frame-17")
                ),
                ArchivedRealityArticle(
                    articleId = "team-1",
                    matchId = "match-a",
                    perceivedAt = 101L,
                    recordedAt = 111L,
                    sourceId = "CURRENT_TEAM_CONFIGURATION",
                    payload = ArchivedPlayerTeamSlotConfigured(
                        1, "Gourgeist", 711, "Incinerate", listOf("Seed Bomb", "Shadow Ball")
                    ),
                    predecessorIds = emptyList(),
                    confidence = null,
                    sequenceNumber = 18L,
                    evidenceReferences = emptyList()
                )
            )
        )

        val restored = MatchArchiveSerializer.deserialize(
            MatchArchiveSerializer.serialize(archive)
        )

        assertEquals(archive, restored)
    }

    @Test
    fun `archive JSON uses kind as payload discriminator`() {
        val archive = MatchArchive(
            matchId = "match-a",
            articles = listOf(
                archivedArticle(payload = ArchivedAttackIncoming)
            )
        )

        val json = MatchArchiveSerializer.serialize(archive)

        assertTrue(json.contains("\"kind\": \"attack_incoming\""))
    }

    @Test
    fun `serializer rejects unsupported schema version`() {
        val archive = MatchArchive(
            schemaVersion = 2,
            matchId = "match-a",
            articles = emptyList()
        )

        assertIllegalArgument("Unsupported schema version") {
            MatchArchiveSerializer.serialize(archive)
        }
    }

    @Test
    fun `deserializer rejects unsupported schema version`() {
        val futureSchemaJson = """
            {
              "schemaVersion": 2,
              "matchId": "match-a",
              "articles": []
            }
        """.trimIndent()

        assertIllegalArgument("Unsupported schema version") {
            MatchArchiveSerializer.deserialize(futureSchemaJson)
        }
    }

    private fun article(
        id: String,
        payload: TestimonyPayload,
        matchId: MatchId? = matchA,
        predecessorIds: List<ArticleId> = emptyList(),
        confidence: Float? = null,
        sequenceNumber: Long? = null,
        evidenceReferences: List<String>? = null,
        monotonicTimeNanos: Long? = null
    ) = RealityArticle(
        id = ArticleId(id),
        perceivedAt = 100L,
        recordedAt = 110L,
        sourceId = SourceId("SPECIES_WITNESS"),
        payload = payload,
        predecessorIds = predecessorIds,
        confidence = confidence,
        sequenceNumber = sequenceNumber,
        evidenceReferences = evidenceReferences,
        matchId = matchId,
        monotonicTimeNanos = monotonicTimeNanos
    )

    private fun archivedArticle(
        payload: ArchivedTestimonyPayload
    ) = ArchivedRealityArticle(
        articleId = "article-1",
        matchId = "match-a",
        perceivedAt = 100L,
        recordedAt = 110L,
        sourceId = "SPECIES_WITNESS",
        payload = payload,
        predecessorIds = emptyList(),
        confidence = null,
        sequenceNumber = null,
        evidenceReferences = null
    )

    private fun assertIllegalArgument(
        expectedMessagePart: String,
        action: () -> Unit
    ) {
        try {
            action()
            fail("Expected IllegalArgumentException")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message?.contains(expectedMessagePart) == true)
        }
    }
}
