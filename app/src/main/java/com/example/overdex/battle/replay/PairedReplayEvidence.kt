package com.example.overdex.battle.replay

import com.example.overdex.battle.archive.*
import com.example.overdex.model.PokemonType
import kotlin.math.abs

/** An explicitly reviewed correspondence, not an assumed shared device clock. */
internal data class PairedReplayAnchor(val primaryArticleId: String, val secondaryArticleId: String)

/** Original article and archive identity remain available even after clock and side mapping. */
internal data class PairedReplayObservation(
    val archiveId: String,
    val article: ArchivedRealityArticle,
    val offsetNanos: Long,
    val side: String,
    val species: String?,
    val kind: Kind,
    val moveName: String? = null,
    val fastMove: PairedFastMoveSupport? = null,
) {
    enum class Kind { FAST_MOVE, CHARGED_MOVE, FAINT }
}

internal data class PairedReplayEvent(
    val observations: List<PairedReplayObservation>,
    /** A nearby alternative makes coincidence unresolved; it must not be silently suppressed. */
    val ambiguous: Boolean,
)

internal data class PairedChargeBanner(
    val banner: ArchivedRealityArticle,
    val crop: ArchivedRealityArticle,
    val release: ArchivedRealityArticle,
    val species: String,
    val move: String,
    val sourceOffsetNanos: Long,
    val mappedOffsetNanos: Long,
    val alignmentResidualNanos: Long,
) {
    val latestMappedOffsetNanos get() = mappedOffsetNanos + alignmentResidualNanos
}

internal data class PairedReplayEvidence(
    val secondaryClockOffsetNanos: Long,
    val anchorResidualNanos: Long,
    val events: List<PairedReplayEvent>,
    val alignedIdentities: List<ReplayIdentityObservation> = emptyList(),
    val peerChargeBanners: List<PairedChargeBanner> = emptyList(),
)

/**
 * Source-preserving preparation for paired playback. No KO cause is inferred here.
 * One-to-one matching is permitted only when both sides have a unique counterpart;
 * unresolved nearby observations survive as separate, explicitly ambiguous events.
 */
internal object PairedReplayEvidenceBuilder {
    private const val MAX_ANCHOR_RESIDUAL = 750_000_000L
    private const val MATCH_WINDOW = 450_000_000L

    /** Unique mirrored entry/move announcements are proposed anchors, never match identification. */
    fun proposedAnchors(primary: MatchArchive, secondary: MatchArchive): List<PairedReplayAnchor> {
        fun keys(archive: MatchArchive, reverse: Boolean): Map<Pair<String, String>, List<ArchivedRealityArticle>> =
            archive.withQualifiedBattleIdentities().articles.filter { it.monotonicTimeNanos != null }.mapNotNull { a ->
                val p = a.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@mapNotNull null
                val text = p.ocrText?.trim()?.uppercase()?.replace(Regex("[^A-Z0-9]"), "") ?: return@mapNotNull null
                if (!(text.startsWith("GO") || text.contains("USED")) || p.side !in setOf("PLAYER", "OPPONENT")) return@mapNotNull null
                val side = if (!reverse) p.side else if (p.side == "PLAYER") "OPPONENT" else "PLAYER"
                (side to text) to a
            }.groupBy({ it.first }, { it.second })
        val a = keys(primary, false)
        val b = keys(secondary, true)
        val pStart = start(primary)
        val sStart = start(secondary)
        val proposed = a.flatMap { (key, left) ->
            val right = b[key].orEmpty()
            fun near(x: ArchivedRealityArticle, y: ArchivedRealityArticle) =
                abs((x.monotonicTimeNanos!! - pStart) - (y.monotonicTimeNanos!! - sStart)) <= 1_500_000_000L
            left.mapNotNull { x ->
                val y = right.filter { near(x, it) }.singleOrNull() ?: return@mapNotNull null
                if (left.count { near(it, y) } != 1) null else PairedReplayAnchor(x.articleId, y.articleId)
            }
        }
        // An entry animation may appear much earlier on one client. Keep only
        // the consensus cluster; do not drag an otherwise sound alignment to it.
        val byPrimary = primary.articles.associateBy { it.articleId }
        val bySecondary = secondary.articles.associateBy { it.articleId }
        val offsets = proposed.associateWith { anchor ->
            (byPrimary.getValue(anchor.primaryArticleId).monotonicTimeNanos!! - pStart) -
                (bySecondary.getValue(anchor.secondaryArticleId).monotonicTimeNanos!! - sStart)
        }
        val center = offsets.values.sorted().let { if (it.isEmpty()) return emptyList() else it[it.size / 2] }
        return proposed.filter { abs(offsets.getValue(it) - center) <= MAX_ANCHOR_RESIDUAL }
    }

    @JvmOverloads
    fun build(
        primary: MatchArchive,
        secondary: MatchArchive,
        anchors: List<PairedReplayAnchor>,
        fastMoveTypesByName: Map<String, PokemonType> = emptyMap(),
    ): PairedReplayEvidence {
        require(primary.matchId != secondary.matchId)
        require(anchors.size >= 2 && anchors.map { it.primaryArticleId }.distinct().size == anchors.size &&
            anchors.map { it.secondaryArticleId }.distinct().size == anchors.size)
        val pStart = start(primary)
        val sStart = start(secondary)
        val pById = primary.articles.associateBy { it.articleId }
        val sById = secondary.articles.associateBy { it.articleId }
        val offsets = anchors.map { anchor ->
            val p = requireNotNull(pById[anchor.primaryArticleId])
            val s = requireNotNull(sById[anchor.secondaryArticleId])
            require(p.payload::class == s.payload::class) { "Anchor types differ" }
            (requireNotNull(p.monotonicTimeNanos) - pStart) - (requireNotNull(s.monotonicTimeNanos) - sStart)
        }.sorted()
        val offset = offsets[offsets.size / 2]
        val residual = offsets.maxOf { abs(it - offset) }
        require(residual <= MAX_ANCHOR_RESIDUAL) { "Anchor alignment is inconsistent" }
        val primaryRows = primary.withQualifiedBattleIdentities().articles
        val secondaryRows = secondary.withQualifiedBattleIdentities().articles
        val primaryFastMoves = PairedFastMoveSources(primary, primaryRows, pStart, fastMoveTypesByName)
        val secondaryFastMoves = PairedFastMoveSources(secondary, secondaryRows, sStart, fastMoveTypesByName)
        val left = observations(primary, primaryRows, pStart, 0, false) { row ->
            primaryFastMoves.support(row, secondaryFastMoves, -offset, residual)
        }
        val right = observations(secondary, secondaryRows, sStart, offset, true) { row ->
            secondaryFastMoves.support(row, primaryFastMoves, offset, residual)
        }
        val pCandidates = left.associateWith { p -> right.filter { compatible(p, it, residual) } }
        val sCandidates = right.associateWith { s -> left.filter { compatible(it, s, residual) } }
        val consumed = mutableSetOf<PairedReplayObservation>()
        val events = mutableListOf<PairedReplayEvent>()
        for (p in left) {
            val candidates = pCandidates.getValue(p)
            val s = candidates.singleOrNull()?.takeIf { sCandidates.getValue(it).size == 1 }
            if (s != null) {
                consumed += s
                // Timing and species alone cannot prove that two observations
                // are the same hit; playback must surface this as a candidate.
                events += PairedReplayEvent(listOf(p, s), true)
            } else events += PairedReplayEvent(listOf(p), candidates.isNotEmpty())
        }
        right.filterNot { it in consumed }.forEach { s ->
            events += PairedReplayEvent(listOf(s), sCandidates.getValue(s).isNotEmpty())
        }
        val identities = secondaryRows.mapNotNull { row ->
            val identity = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@mapNotNull null
            val side = when (identity.side) {
                "OPPONENT" -> "PLAYER"
                "PLAYER" -> "OPPONENT"
                else -> return@mapNotNull null
            }
            val refs = row.evidenceReferences.orEmpty().mapNotNull(sById::get)
            val source = when (row.sourceId) {
                "${identity.side}_SPECIES_OVERLAY_PIPELINE" -> refs.singleOrNull {
                    val crop = it.payload as? ArchivedCropCaptured
                    crop?.cropName == (if (side == "PLAYER") "OpponentActiveSpeciesTextCrop" else "PlayerActiveSpeciesTextCrop") &&
                        crop.nativeTeamBadgePresent != false && (crop.nativeTeamBadgePresent == true ||
                        identity.ocrText?.trim().equals(identity.speciesName, true))
                }
                "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" -> refs.singleOrNull {
                    it.sourceId == "ANNOUNCEMENT_WITNESS" &&
                        (it.payload as? ArchivedRawText)?.value?.trim()?.equals("Go, ${identity.speciesName}!", true) == true
                }
                else -> null
            } ?: return@mapNotNull null
            val captured = source.monotonicTimeNanos?.takeIf { it >= sStart } ?: return@mapNotNull null
            if (row.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" &&
                archivedEntrySide(identity.speciesName, captured, secondaryRows) != identity.side) return@mapNotNull null
            ReplayIdentityObservation(side, identity.speciesName, identity.speciesId, pStart + captured - sStart + offset,
                "PAIRED BADGE OR ENTRY", sourceId = row.sourceId, confidence = row.confidence, articleId = row.articleId,
                evidenceArticleIds = listOf(secondary.matchId, source.articleId, row.articleId).distinct())
        }
        return PairedReplayEvidence(offset, residual, events.sortedBy { it.observations.minOf { o -> o.offsetNanos } },
            identities, peerChargeBanners(secondary, sStart, offset, residual))
    }

    /** A banner with no sided identity article can constrain an already attributed local use. */
    private fun peerChargeBanners(peer: MatchArchive, start: Long, offset: Long, residual: Long): List<PairedChargeBanner> {
        val rows = peer.articles.filter { it.matchId == peer.matchId }
        val byId = rows.groupBy { it.articleId }
        return rows.mapNotNull { release ->
            if (release.payload != ArchivedChargeMoveUsedAnnounced ||
                release.sourceId != "CHARGE_MOVE_USED_ANNOUNCEMENT_WITNESS") return@mapNotNull null
            val at = release.monotonicTimeNanos?.takeIf { it >= start } ?: return@mapNotNull null
            val banner = release.evidenceReferences.orEmpty().mapNotNull { byId[it]?.singleOrNull() }
                .singleOrNull { it.sourceId == "ANNOUNCEMENT_WITNESS" && it.monotonicTimeNanos == at }
                ?: return@mapNotNull null
            val text = (banner.payload as? ArchivedRawText)?.value?.trim()?.replace(Regex("\\s+"), " ")
                ?: return@mapNotNull null
            val match = COMPLETE_USED_BANNER.matchEntire(text) ?: return@mapNotNull null
            val crop = banner.evidenceReferences.orEmpty().mapNotNull { byId[it]?.singleOrNull() }.singleOrNull {
                val captured = it.payload as? ArchivedCropCaptured
                it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" && it.monotonicTimeNanos == at &&
                    captured?.cropName == "AnnouncementCrop" && captured.overlayBounds == null &&
                    captured.mediaType == "image/png" && captured.byteCount > 0 &&
                    captured.artifactPath == "artifacts/crops/sha256/${captured.sha256}.png" &&
                    captured.cropLeft in 0 until captured.cropRight && captured.cropRight <= captured.sourceWidth &&
                    captured.cropTop in 0 until captured.cropBottom && captured.cropBottom <= captured.sourceHeight
            } ?: return@mapNotNull null
            PairedChargeBanner(banner, crop, release, match.groupValues[1], match.groupValues[2], at - start, at - start + offset, residual)
        }.distinctBy { it.banner.articleId }
    }

    private val COMPLETE_USED_BANNER = Regex("([^!?.]+?) used ([^!?.]+)!", RegexOption.IGNORE_CASE)

    private fun start(archive: MatchArchive): Long = requireNotNull(archive.withWitnessedBattleStart().articles.singleOrNull {
        it.payload is ArchivedMatchStarted && it.monotonicTimeNanos != null
    }?.monotonicTimeNanos) { "Exactly one timed Match Start is required" }

    private fun observations(
        archive: MatchArchive,
        qualifiedRows: List<ArchivedRealityArticle>,
        start: Long,
        shift: Long,
        reverse: Boolean,
        fastMoveSupport: (ArchivedRealityArticle) -> PairedFastMoveSupport?,
    ): List<PairedReplayObservation> {
        val originals = archive.articles.associateBy { it.articleId }
        return qualifiedRows.mapNotNull { a ->
            val at = a.monotonicTimeNanos ?: return@mapNotNull null
            val (side, species, kind, moveName) = when (val p = a.payload) {
                is ArchivedFastMoveUseObserved -> listOf(p.attackingSide, p.attackerSpeciesName, PairedReplayObservation.Kind.FAST_MOVE, null)
                is ArchivedActivePokemonFaintedWitnessed -> listOf(p.side, p.speciesName, PairedReplayObservation.Kind.FAINT, null)
                is ArchivedActivePokemonSpeciesWitnessed -> {
                    val text = p.ocrText?.trim() ?: return@mapNotNull null
                    val prefix = "${p.speciesName} used "
                    if (!text.startsWith(prefix, ignoreCase = true) || !text.endsWith('!')) return@mapNotNull null
                    val move = text.substring(prefix.length, text.length - 1).trim().replace(Regex("\\s+"), " ")
                    if (move.isEmpty()) return@mapNotNull null
                    listOf(p.side, p.speciesName, PairedReplayObservation.Kind.CHARGED_MOVE, move)
                }
                else -> return@mapNotNull null
            }
            val rawSide = side as? String ?: return@mapNotNull null
            if (rawSide !in setOf("PLAYER", "OPPONENT")) return@mapNotNull null
            val mapped = if (!reverse) rawSide else if (rawSide == "PLAYER") "OPPONENT" else "PLAYER"
            val original = originals.getValue(a.articleId)
            val fastMove = if (kind == PairedReplayObservation.Kind.FAST_MOVE) fastMoveSupport(original) else null
            PairedReplayObservation(archive.matchId, original, at - start + shift, mapped, species as String?,
                kind as PairedReplayObservation.Kind, fastMove?.moveName ?: moveName as String?, fastMove)
        }
    }

    private fun compatible(a: PairedReplayObservation, b: PairedReplayObservation, residual: Long): Boolean =
        a.kind == b.kind && a.side == b.side && a.species != null && b.species != null &&
            a.species.equals(b.species, ignoreCase = true) &&
            (a.kind != PairedReplayObservation.Kind.CHARGED_MOVE || a.moveName.equals(b.moveName, ignoreCase = true)) &&
            abs(a.offsetNanos - b.offsetNanos) <= MATCH_WINDOW + residual
}
