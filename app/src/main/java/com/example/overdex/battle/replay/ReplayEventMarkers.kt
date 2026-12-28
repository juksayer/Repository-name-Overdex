package com.example.overdex.battle.replay

import com.example.overdex.battle.BattleSpeciesDisplay
import com.example.overdex.battle.archive.ArchivedBattleCryLocalized
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.ArchivedPlayerShieldCountMeasured
import com.example.overdex.battle.archive.ArchivedRealityArticle

/** A seek destination in the completed replay; it never adds an archived battle event. */
data class ReplayEventMarker(
    val id: String,
    val kind: ReplayEventMarkerKind,
    val atNanos: Long,
    val side: String?,
    val label: String,
    /** Original event time, or the time of the confirmed use that anchors an inferred beat. */
    val sourceAtNanos: Long = atNanos,
    val sourceArticleIds: List<String> = emptyList(),
    val finishingAttribution: ReplayFinishingAttribution? = null,
    val faintTiming: ReplayFaintTiming? = null,
    val corroboratedFaintId: String? = null,
    val inferenceExplanation: String? = null,
    /** Recorded performer for an effect whose subject is the affected Pokémon. */
    val causeSide: String? = null,
    val lastWitnessedAttack: ReplayLastWitnessedAttack? = null,
    val bestGuess: ReplayFinishingGuess? = null,
    val trainerCause: ReplayTrainerCorrection? = null,
    val supportingArticleIds: List<String> = emptyList(),
    /** Battlefield caption for this already-admitted Replay event. */
    val lifecycleAnnouncement: String? = null,
) {
    internal val initiatingSide: String? get() = when (kind) {
        ReplayEventMarkerKind.MATCH_START -> null
        ReplayEventMarkerKind.FAINT -> finishingAttribution?.attackingSide ?: causeSide ?: lastWitnessedAttack?.let {
            when (side) {
                "PLAYER" -> "OPPONENT"
                "OPPONENT" -> "PLAYER"
                else -> null
            }
        }
        ReplayEventMarkerKind.BUFF, ReplayEventMarkerKind.DEBUFF -> causeSide
        else -> side
    }?.takeIf { it == "PLAYER" || it == "OPPONENT" }

    val sideLabel: String get() = when (side) {
        "PLAYER" -> "YOU"
        "OPPONENT" -> "OPP"
        else -> if (kind == ReplayEventMarkerKind.MATCH_START) "" else "SIDE ?"
    }
    val description: String get() = listOfNotNull(sideLabel, label,
        trainerCause?.moveName?.let { "Trainer-corrected: $it" } ?: bestGuess?.let { "Best guess: ${it.moveName}" })
        .filter(String::isNotBlank).joinToString(" · ")
}

enum class ReplayEventMarkerKind(val shortLabel: String) {
    MATCH_START("GO"), CHARGED_MOVE("CM"), FAINT("KO"),
    BUFF("↑"), DEBUFF("↓"), ACTIVE_CHANGE("↔"), SHIELD("SH"), FAST_MOVE("FM"), POSSIBLE_CRY("CR?"),
    CONCESSION("END"), TIMEOUT("Time"),
}

/** Pure cursor navigation also keeps different events at the same instant reachable. */
object ReplayEventMarkerNavigation {
    fun currentIndex(markers: List<ReplayEventMarker>, cursor: Long, selectedId: String?): Int {
        val selected = markers.indexOfFirst { it.id == selectedId && it.atNanos == cursor }
        return if (selected >= 0) selected else markers.indexOfLast { it.atNanos <= cursor }
    }

    fun previousIndex(markers: List<ReplayEventMarker>, cursor: Long, selectedId: String?): Int? {
        val current = currentIndex(markers, cursor, selectedId)
        return (if (markers.getOrNull(current)?.atNanos == cursor) current - 1
            else markers.indexOfLast { it.atNanos < cursor })
            .takeIf { it in markers.indices }
    }

    fun nextIndex(markers: List<ReplayEventMarker>, cursor: Long, selectedId: String?): Int? {
        val selected = markers.indexOfFirst { it.id == selectedId && it.atNanos == cursor }
        return (if (selected >= 0) selected + 1 else markers.indexOfFirst { it.atNanos > cursor })
            .takeIf { it in markers.indices }
    }
}

internal object ReplayEventMarkers {
    /** The LCD has one seek stop for a faint and partial matches of its confirmed cry. */
    fun lcdMarkers(markers: List<ReplayEventMarker>): List<ReplayEventMarker> {
        val faintIds = markers.filter { it.kind == ReplayEventMarkerKind.FAINT }.map { it.id }.toSet()
        val corroboration = markers.filter { it.corroboratedFaintId in faintIds }.groupBy { it.corroboratedFaintId }
        return markers.filter { it.corroboratedFaintId !in faintIds }.map { marker ->
            val parts = corroboration[marker.id] ?: return@map marker
            marker.copy(sourceArticleIds = (marker.sourceArticleIds + parts.flatMap { it.sourceArticleIds }).distinct())
        }
    }

    fun crySide(speciesId: Int, playerId: Int?, opponentId: Int?): String? = when {
        playerId == null || opponentId == null || playerId == opponentId -> null
        speciesId == playerId -> "PLAYER"
        speciesId == opponentId -> "OPPONENT"
        else -> null
    }

    private const val CRY_ONSET_TOLERANCE_NANOS = 5_000_000L

    /** A saved faint decision may already cite the localized cry and its original audio. */
    fun sameCryOccurrence(partial: ReplayPartialCryCandidate, localized: ArchivedRealityArticle): Boolean {
        val cry = localized.payload as? ArchivedBattleCryLocalized ?: return false
        val onset = localized.monotonicTimeNanos ?: return false
        return partial.speciesId == cry.speciesId && cry.referenceSha256.isNotBlank() &&
            kotlin.math.abs(partial.estimatedOnsetNanos - onset) <= CRY_ONSET_TOLERANCE_NANOS &&
            partial.fragments.any { part ->
                part.articleId in localized.evidenceReferences.orEmpty() && part.referenceSha256 == cry.referenceSha256 &&
                    kotlin.math.abs(part.estimatedOnsetNanos - onset) <= CRY_ONSET_TOLERANCE_NANOS
            }
    }

    /** Adjacent clips may capture the same waveform without sharing an article ID. */
    fun sameCryOccurrence(partial: ReplayPartialCryCandidate, whole: ReplayRecoveredCry): Boolean =
        partial.speciesId == whole.speciesId &&
            kotlin.math.abs(partial.estimatedOnsetNanos - whole.estimatedOnsetNanos) <= CRY_ONSET_TOLERANCE_NANOS &&
            partial.fragments.any { part -> whole.fragments.any { fit ->
                part.referenceSha256.isNotBlank() && part.referenceSha256 == fit.referenceSha256 &&
                    kotlin.math.abs(part.estimatedOnsetNanos - fit.estimatedOnsetNanos) <= CRY_ONSET_TOLERANCE_NANOS
            } }

    /** One marker per resolved animation, not one per contributing witness. */
    fun fastMoves(cycles: List<ReplayFastMoveCycle>, actorAt: (String, Long) -> String? = { _, _ -> null }):
        List<ReplayEventMarker> = cycles.map { cycle ->
        val use = cycle.witness
        if (cycle.hpDisplayStep != null) {
            return@map ReplayEventMarker(
                id = "hp-step:${use.side}:${cycle.impactAtNanos}",
                kind = ReplayEventMarkerKind.FAST_MOVE, atNanos = cycle.impactAtNanos, side = use.side,
                label = "HP step · ${use.moveName ?: "Fast move"} · timing estimated",
                sourceAtNanos = use.observedAtNanos, sourceArticleIds = use.articleIds.sorted(),
                supportingArticleIds = cycle.cadenceSourceArticleIds.sorted(),
                inferenceExplanation = when {
                    ReplayPostChargeHit.BASIS in use.evidenceKinds ->
                        "The HP loss matches an earlier hit on the same Pokémon. The recorded sound helps estimate timing only."
                    ReplayFastMoveHpTiming.OPENING in use.evidenceKinds ->
                        "Opening hits and HP between them are estimated from GO, the first measured HP and later matching losses."
                    ReplayFastMoveHpTiming.INTERMEDIATE in use.evidenceKinds ->
                        "An intermediate HP reading and later losses support a separate hit here."
                    else -> "Separate measured HP losses are shown at the move's reconstructed impact cadence."
                },
            )
        }
        if (ReplayFastMoveRhythm.HP_RECEPTION in use.evidenceKinds) {
            val actor = actorAt(use.side, cycle.startedAtNanos) ?: "the attacker"
            return@map ReplayEventMarker(
                id = "rhythm-hp:${use.side}:${cycle.impactAtNanos}",
                kind = ReplayEventMarkerKind.FAST_MOVE, atNanos = cycle.impactAtNanos, side = use.side,
                label = "Hit observed · ${use.moveName ?: "move unknown"}${if (use.moveName != null) " inferred" else ""}",
                sourceAtNanos = use.observedAtNanos, sourceArticleIds = use.articleIds.sorted(),
                supportingArticleIds = cycle.cadenceSourceArticleIds.sorted(),
                inferenceExplanation = "The HP bar shows one hit here. The move name follows $actor’s earlier rhythm, not a separate identification of this use.",
            )
        }
        if (ReplayFastMoveRhythm.INFERRED in use.evidenceKinds) {
            val turns = requireNotNull(use.durationNanos) / 500_000_000L
            val actor = actorAt(use.side, cycle.startedAtNanos) ?: "this Pokémon"
            return@map ReplayEventMarker(
                id = "rhythm:${use.side}:${cycle.impactAtNanos}",
                kind = ReplayEventMarkerKind.FAST_MOVE, atNanos = cycle.impactAtNanos, side = use.side,
                label = "Inferred · ${use.moveName}", sourceAtNanos = use.observedAtNanos,
                supportingArticleIds = cycle.cadenceSourceArticleIds.sorted(),
                inferenceExplanation = "Expected from $actor’s last confirmed ${use.moveName}, every " +
                    if (turns == 1L) "turn." else "$turns turns.",
            )
        }
        ReplayEventMarker(
            id = "fast:${use.side}:${use.observedAtNanos}:${use.articleIds.sorted().joinToString()}",
            kind = ReplayEventMarkerKind.FAST_MOVE,
            atNanos = cycle.impactAtNanos,
            side = use.side,
            label = "Fast move · ${use.moveName ?: "name unknown"}" +
                when {
                    "REPLAY_CONFIRMED_FAINT_AUDIO_MOTION" in use.evidenceKinds -> " · landing estimated from cry"
                    REVIEWED_SOURCE_FAST_MOVE in use.evidenceKinds -> " · video reviewed"
                    cycle.timingAdjusted -> " · timing estimated"
                    else -> ""
                },
            sourceAtNanos = use.observedAtNanos,
            sourceArticleIds = use.articleIds.sorted(),
            supportingArticleIds = cycle.cadenceSourceArticleIds.sorted(),
            inferenceExplanation = when {
                REVIEWED_SOURCE_FAST_MOVE in use.evidenceKinds ->
                    "The move sound and the recording support this hit. Playback lands it on the first clear HP change."
                REVIEWED_FAST_MOVE_RECEPTION in use.evidenceKinds ->
                    "Playback lands the hit on the first clear HP change in the recording. The animation start is estimated."
                PAIRED_DAMAGE_RECEIPT !in use.evidenceKinds -> null
                cycle.timingAdjusted -> "The paired match recorded the hit. Playback uses the local recording to time the landing."
                else -> "The paired match recorded the hit. Playback uses the aligned time from that recording."
            },
        )
    }

    fun activeChanges(
        appearancesBySide: Map<String, List<ReplayIdentityObservation>>,
        knockouts: List<ReplayKnockout>,
        articlesById: Map<String, ArchivedRealityArticle> = emptyMap(),
    ): List<ReplayEventMarker> = appearancesBySide.flatMap { (side, appearances) ->
        // The lead's first recognition is an identity, not a switch into battle.
        appearances.drop(1).map { appearance ->
            val afterKo = knockouts.any { it.side == side && it.replacementAtNanos == appearance.atNanos }
            val source = appearance.articleId?.let(articlesById::get)
            val archivedEntrance = source?.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" ||
                (source?.sourceId == "ANNOUNCEMENT_WITNESS" &&
                    (source.payload as? com.example.overdex.battle.archive.ArchivedRawText)?.value
                        ?.trim()?.startsWith("Go,", ignoreCase = true) == true)
            ReplayEventMarker(
                id = "entry:$side:${appearance.atNanos}",
                kind = ReplayEventMarkerKind.ACTIVE_CHANGE,
                atNanos = appearance.atNanos,
                side = side,
                // An entry without a known faint cannot establish why the previous actor left.
                label = "${if (afterKo) "Send in" else "Active change"} → ${BattleSpeciesDisplay.name(appearance.speciesName)}",
                lifecycleAnnouncement = if (afterKo || archivedEntrance) {
                    "Go, ${BattleSpeciesDisplay.name(appearance.speciesName)}!"
                } else {
                    "${BattleSpeciesDisplay.name(appearance.speciesName)} is now active!"
                },
                sourceAtNanos = source?.monotonicTimeNanos ?: appearance.atNanos,
                sourceArticleIds = (listOfNotNull(appearance.articleId) + appearance.evidenceArticleIds).distinct(),
            )
        }
    }

    fun shields(articles: List<ArchivedRealityArticle>): List<ReplayEventMarker> = buildList {
        val previousBySide = mutableMapOf<String, Pair<Int, String>>()
        articles.sortedBy { it.monotonicTimeNanos }.forEach { article ->
            val at = article.monotonicTimeNanos ?: return@forEach
            val (side, count) = when (val payload = article.payload) {
                is ArchivedPlayerShieldCountMeasured -> "PLAYER" to payload.visibleCount
                is ArchivedOpponentBattleResourceCountMeasured -> {
                    if (payload.resource != "SHIELDS") return@forEach
                    "OPPONENT" to payload.visibleCount
                }
                else -> return@forEach
            }
            if (count !in 0..2) return@forEach
            val previous = previousBySide[side]
            if (previous == null || count <= previous.first) {
                previousBySide[side] = count to article.articleId
            }
            if (previous == null || count >= previous.first) return@forEach
            val used = previous.first - count
            add(ReplayEventMarker("shield:${article.articleId}", ReplayEventMarkerKind.SHIELD, at, side,
                if (used == 1) "Shield used" else "$used shields used · exact instants unknown",
                sourceArticleIds = listOf(previous.second, article.articleId)))
        }
    }
}
