package com.example.overdex.battle.archive

import com.example.overdex.battle.observation.BattleCropContracts

/** The first reservation lane: one bounded player badge check after a switch/faint cue. */
internal object PlayerSwitchBallReservation {
    const val SOURCE = "PLAYER_SWITCH_BALL_RESERVATION"
    const val CAPTURE = "PLAYER_POKE_BALLS_CAPTURE"
    const val LOOKBACK = "PLAYER_SWITCH_BADGE_LOOKBACK"
    const val WITNESS = "PLAYER_POKE_BALLS_WITNESS"
    const val OPENED = "OPENED"
    const val WINDOW_NANOS = 3_000_000_000L
    private const val PLAYER_ENTRY = "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS"
    private const val PLAYER_OVERLAY = "PLAYER_SPECIES_OVERLAY_PIPELINE"

    data class Check(val cue: ArchivedRealityArticle, val crops: List<ArchivedRealityArticle>,
                     val stopExclusive: Long = Long.MAX_VALUE)
    data class Review(val archive: MatchArchive, val blocked: Boolean = false)

    fun isCrop(row: ArchivedRealityArticle): Boolean = isCropSource(row.sourceId) &&
        (row.payload as? ArchivedCropCaptured)?.cropName == BattleCropContracts.playerPokeBalls.cropName

    fun isCropSource(source: String): Boolean = source == CAPTURE || source == LOOKBACK

    private fun isCount(row: ArchivedRealityArticle): Boolean = row.sourceId == WITNESS &&
        (row.payload as? ArchivedPlayerPokeBallCountMeasured)?.let { it.maximumCount == 3 && it.visibleCount in 1..3 } == true

    private fun isBoundary(row: ArchivedRealityArticle): Boolean =
        row.payload is ArchivedMatchEnded || row.payload == ArchivedObservationRestartedByUser ||
            row.payload == ArchivedScreenIgnoredByUser || row.payload is ArchivedObservationSessionStoppedByUser

    /**
     * Reconstruct the duty from the preceding sourced player appearance, not
     * the most recently delivered reading. A same-species recheck or unsided
     * banner is not a player handoff. Derived duties live in the reviewed copy.
     */
    private fun nativeHandoffs(ordered: List<ArchivedRealityArticle>): List<ArchivedRealityArticle> {
        val nativeNameCrops = ordered.filter {
            it.sourceId == "PLAYER_ACTIVE_SPECIES_TEXT_CAPTURE" &&
                (it.payload as? ArchivedCropCaptured)?.let { crop ->
                    crop.cropName == BattleCropContracts.playerActiveSpeciesText.cropName &&
                        crop.nativeTeamBadgePresent == true
                } == true
        }.associateBy { it.articleId }
        var startedAt: Long? = null
        var previous: ArchivedActivePokemonSpeciesWitnessed? = null
        return buildList {
            for (row in ordered) {
                val at = row.monotonicTimeNanos ?: continue
                when {
                    row.payload == ArchivedMatchStarted -> startedAt = at
                    isBoundary(row) -> { startedAt = null; previous = null }
                    row.sourceId in setOf(PLAYER_ENTRY, PLAYER_OVERLAY) -> {
                        val seen = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: continue
                        if (seen.side != "PLAYER" || seen.speciesName.isBlank()) continue
                        val prior = previous
                        val native = row.sourceId == PLAYER_ENTRY && !row.evidenceReferences.isNullOrEmpty() ||
                            row.sourceId == PLAYER_OVERLAY && row.evidenceReferences.orEmpty().any {
                                nativeNameCrops[it]?.monotonicTimeNanos == at
                            }
                        // Older saves may supply a lead through an uncited overlay,
                        // but only qualified pixels or a sided banner can change it.
                        if (!native && prior != null) continue
                        previous = seen
                        val start = startedAt ?: continue
                        if (at <= start || prior == null || !native) continue
                        val same = if (prior.speciesId != null && seen.speciesId != null)
                            prior.speciesId == seen.speciesId else prior.speciesName.equals(seen.speciesName, true)
                        if (!same) add(row.copy(articleId = "${row.articleId}:switch-badge-review",
                            sourceId = SOURCE, payload = ArchivedRawText(OPENED), predecessorIds = listOf(row.articleId),
                            confidence = null, sequenceNumber = null, evidenceReferences = listOf(row.articleId)))
                    }
                }
            }
        }
    }

    fun checks(rows: List<ArchivedRealityArticle>, matchId: String): List<Check> {
        val ordered = rows.filter { it.matchId == matchId && it.monotonicTimeNanos != null }
            .sortedWith(compareBy({ it.monotonicTimeNanos }, {
                // The native banner is the boundary; a same-frame overlay is corroboration.
                when {
                    it.payload == ArchivedMatchStarted -> 0
                    it.sourceId == PLAYER_ENTRY -> 1
                    else -> 2
                }
            }, { it.articleId }))
        val explicit = ordered.filter {
            it.sourceId == SOURCE && (it.payload as? ArchivedRawText)?.value == OPENED && !it.evidenceReferences.isNullOrEmpty()
        }
        val native = nativeHandoffs(ordered)
        val byId = ordered.associateBy { it.articleId }
        fun citedSpecies(cue: ArchivedRealityArticle): ArchivedActivePokemonSpeciesWitnessed? =
            cue.evidenceReferences.orEmpty().firstNotNullOfOrNull {
                (byId[it]?.payload as? ArchivedActivePokemonSpeciesWitnessed)?.takeIf { p -> p.side == "PLAYER" }
            }
        val cues = (explicit + native).distinctBy { it.monotonicTimeNanos }.sortedBy { it.monotonicTimeNanos }
            .filter { cue ->
                // An overlay can publish before the earlier banner. If both independently
                // open a duty for the same entrance, keep the earlier source window.
                val current = citedSpecies(cue)
                val prior = native.lastOrNull { it.monotonicTimeNanos!! <= cue.monotonicTimeNanos!! }
                val previous = prior?.let(::citedSpecies)
                val resetBetween = prior != null && ordered.any {
                    isBoundary(it) && it.monotonicTimeNanos!! in (prior.monotonicTimeNanos!! + 1)..cue.monotonicTimeNanos!!
                }
                prior?.monotonicTimeNanos == cue.monotonicTimeNanos || current == null ||
                    previous == null || resetBetween || !current.speciesName.equals(previous.speciesName, ignoreCase = true)
            }
        val captures = ordered.filter(::isCrop)
        val boundaries = ordered.filter { isBoundary(it) || it.payload == ArchivedMatchStarted }
        return cues.mapIndexedNotNull { index, cue ->
            val from = cue.monotonicTimeNanos!!
            if (from !in 0..Long.MAX_VALUE - WINDOW_NANOS - 1) return@mapIndexedNotNull null
            val boundary = boundaries.firstOrNull { it.monotonicTimeNanos!! > from }?.monotonicTimeNanos
            val nextCue = cues.getOrNull(index + 1)?.monotonicTimeNanos
            val stop = minOf(boundary ?: Long.MAX_VALUE, nextCue ?: Long.MAX_VALUE, from + WINDOW_NANOS + 1)
            Check(cue, captures.filter { it.monotonicTimeNanos!! in from until stop }
                .distinctBy { it.monotonicTimeNanos }, stop)
        }
    }

    /**
     * Review a source-ordered copy. A missing/failed image is distinct from a
     * decoded image with no readable badge. The live ledger remains untouched.
     */
    fun review(archive: MatchArchive, checks: List<Check>, read: (ArchivedCropCaptured) -> PixelRead): Review {
        val added = mutableListOf<ArchivedRealityArticle>()
        val matchRows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
        val boundaries = matchRows.filter { isBoundary(it) || it.payload == ArchivedMatchStarted }
        val savedCounts = matchRows.filter(::isCount)
        for (check in checks) {
            val from = check.cue.monotonicTimeNanos!!
            val windowEnd = check.crops.lastOrNull()?.monotonicTimeNanos ?: from
            val previousReset = boundaries.filter { it.monotonicTimeNanos!! <= from }
                .maxOfOrNull { it.monotonicTimeNanos!! } ?: Long.MIN_VALUE
            val nextReset = boundaries.filter { it.monotonicTimeNanos!! > windowEnd }
                .minOfOrNull { it.monotonicTimeNanos!! } ?: Long.MAX_VALUE
            // Search backward and forward for bounds. Neither surrounding
            // reading can supply a replacement for a missing source frame.
            val ceiling = savedCounts.filter { it.monotonicTimeNanos!! in previousReset until from }
                .maxByOrNull { it.monotonicTimeNanos!! }?.ballCount() ?: 3
            val floor = savedCounts.filter { it.monotonicTimeNanos!! > windowEnd && it.monotonicTimeNanos < nextReset }
                .minByOrNull { it.monotonicTimeNanos!! }?.ballCount() ?: 1
            val pairs = mutableListOf<Triple<ArchivedRealityArticle, ArchivedRealityArticle, Int>>()
            var previous: Pair<ArchivedRealityArticle, Int>? = null
            var failed = false
            for (row in check.crops) {
                val readout = read(row.payload as ArchivedCropCaptured)
                if (readout == PixelRead.Failed) failed = true
                val count = (readout as? PixelRead.Decoded)?.count?.takeIf { it in floor..ceiling }
                val earlier = previous
                previous = count?.let { row to it }
                if (count != null && earlier?.second == count) pairs += Triple(earlier.first, row, count)
            }
            if (failed) return Review(archive, blocked = true)
            if (matchRows.none { it.articleId == check.cue.articleId }) added += check.cue
            // Preserve every reading on its own clock. A pair backing an
            // existing count does not publish a second count for that change.
            val cited = savedCounts.flatMapTo(hashSetOf()) { it.evidenceReferences.orEmpty() }
            val corroborated = pairs.filter { (a, b, value) -> a.articleId in cited && b.articleId in cited &&
                savedCounts.any { it.ballCount() == value &&
                    it.evidenceReferences.orEmpty().containsAll(listOf(a.articleId, b.articleId)) } }
            val recovered = pairs.filter { it !in corroborated }.distinctBy { it.third }
            for ((first, second, count) in recovered) {
                if (corroborated.any { it.third == count }) continue
                added += first.copy(articleId = "${check.cue.articleId}:ball-count:$count",
                    sourceId = WITNESS, payload = ArchivedPlayerPokeBallCountMeasured(count, 3),
                    predecessorIds = listOf(check.cue.articleId), confidence = null, sequenceNumber = null,
                    evidenceReferences = listOf(first.articleId, second.articleId))
            }
            if (pairs.isEmpty()) added += check.cue.copy(articleId = "${check.cue.articleId}:not-observed",
                payload = ArchivedRawText("NOT_OBSERVED"), predecessorIds = listOf(check.cue.articleId),
                sequenceNumber = null, evidenceReferences = check.crops.map { it.articleId })
        }
        return Review(if (added.isEmpty()) archive else archive.copy(articles = archive.articles + added))
    }

    private fun ArchivedRealityArticle.ballCount() = (payload as ArchivedPlayerPokeBallCountMeasured).visibleCount

    sealed interface PixelRead {
        data class Decoded(val count: Int?) : PixelRead
        data object Failed : PixelRead
    }
}
