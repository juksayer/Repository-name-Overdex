package com.example.overdex.battle.replay

import com.example.overdex.battle.inference.DepartureCryFaint
import com.example.overdex.battle.inference.LegalChargedMoveTextResolver
import com.example.overdex.battle.inference.isRevisableVisualFaint
import com.example.overdex.battle.archive.ArchivedPlayerBenchHpMeasured
import com.example.overdex.battle.archive.ArchivedSpeciesCheckMeasured
import com.example.overdex.battle.archive.ArchivedCompleteHpBarObserved
import com.example.overdex.battle.observation.BattleCropContracts
import com.example.overdex.battle.archive.ArchivedObservationRestartedByUser
import com.example.overdex.battle.archive.ArchivedObservationSessionStoppedByUser
import com.example.overdex.battle.archive.ArchivedScreenIgnoredByUser

import com.example.overdex.battle.BattleSpeciesDisplay
import com.example.overdex.battle.inference.LiveFinishingHitResolver
import com.example.overdex.battle.archive.ArchivedStatChangeSoundMeasured
import com.example.overdex.battle.archive.ArchivedStatChangeObserved

import com.example.overdex.battle.archive.ArchivedBattleCryCandidatesMeasured
import com.example.overdex.battle.archive.ArchivedBattleCryLocalized
import com.example.overdex.battle.archive.ArchivedFinishingHitCredited
import com.example.overdex.battle.archive.ArchivedActiveHpBarBorderPulseObserved
import com.example.overdex.battle.archive.ArchivedHpBarBorderPulse
import com.example.overdex.battle.archive.ArchivedActiveHpBarDamageTickMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMeasured
import com.example.overdex.battle.observation.ActiveHpBarDamageTickDetector
import com.example.overdex.battle.archive.ArchivedActiveHpBarBorderCadenceMeasured
import com.example.overdex.battle.archive.ArchivedActiveHpBarMotionCadenceMeasured
import com.example.overdex.battle.archive.ArchivedActivePokemonSpeciesWitnessed
import com.example.overdex.battle.archive.ArchivedActivePokemonFaintedWitnessed
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import com.example.overdex.battle.observation.MoveTextAliases
import com.example.overdex.battle.archive.ArchivedMatchEnded
import com.example.overdex.battle.archive.ArchivedMatchResultMusicMeasured
import com.example.overdex.battle.archive.ArchivedMatchResultMusicCompared
import com.example.overdex.battle.archive.MatchEndAttackCredit
import com.example.overdex.battle.archive.ArchivedMatchStarted
import com.example.overdex.battle.archive.ArchivedFastMoveEnergyDerived
import com.example.overdex.battle.archive.ArchivedFastMoveEffectivenessWitnessed
import com.example.overdex.battle.archive.ArchivedFastMoveIdentified
import com.example.overdex.battle.archive.ArchivedFastMoveRecipientVisualArtifactMeasured
import com.example.overdex.battle.archive.ArchivedFastMoveRecipientVisualCadenceMeasured
import com.example.overdex.battle.archive.ArchivedFastMoveUseObserved
import com.example.overdex.battle.archive.ArchivedFastMoveSoundMeasured
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.FastMoveSoundMeasured
import com.example.overdex.battle.inference.RecipientAudioSupport
import com.example.overdex.battle.inference.fastMoveIdentitySupportsEnergy
import com.example.overdex.battle.archive.ArchivedPlayerChargeMoveEnergyFillIncreased
import com.example.overdex.battle.archive.ArchivedPlayerChargeMoveEnergyFillCadenceMeasured
import com.example.overdex.battle.archive.ArchivedPlayerActiveIdentityResolved
import com.example.overdex.battle.archive.ArchivedPlayerChargeMoveLabelRead
import com.example.overdex.battle.archive.ArchivedPlayerChargeButtonTouchWitnessed
import com.example.overdex.battle.archive.ArchivedChargedMoveEnergySpent
import com.example.overdex.battle.archive.ArchivedChargeMoveQteVibrationPatternInferred
import com.example.overdex.battle.archive.ArchivedChargeMoveUsedAnnounced
import com.example.overdex.battle.archive.ArchivedCountdownGlyphWitnessed
import com.example.overdex.battle.archive.ArchivedDeviceMotionPulseMeasured
import com.example.overdex.battle.archive.ArchivedGetReadyWitnessed
import com.example.overdex.battle.archive.ArchivedAttackIncoming
import com.example.overdex.battle.inference.FastMoveUseEvidence
import com.example.overdex.battle.inference.ChargedHpCameraGuard
import com.example.overdex.battle.archive.ArchivedPokemonIdentified
import com.example.overdex.battle.archive.ArchivedRealityArticle
import com.example.overdex.battle.archive.ArchivedPlayerShieldCountMeasured
import com.example.overdex.battle.archive.ArchivedOpponentBattleResourceCountMeasured
import com.example.overdex.battle.archive.ArchivedPlayerPokeBallCountMeasured
import com.example.overdex.battle.archive.ArchivedRawText
import com.example.overdex.battle.archive.ArchivedAudioCaptured
import com.example.overdex.battle.archive.ArchivedVsScreenWitnessed
import com.example.overdex.battle.archive.ArchivedPlayerTeamRosterSlotWitnessed
import com.example.overdex.battle.archive.ArchivedPlayerTeamSlotConfigured
import com.example.overdex.battle.archive.ArchivedPlayerTeamConfiguration
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.MatchEndConcession
import com.example.overdex.battle.archive.withWitnessedBattleStart
import com.example.overdex.battle.archive.withQualifiedBattleIdentities
import com.example.overdex.battle.archive.badgeBattleBoundary
import com.example.overdex.battle.archive.hasPreBattleScreen
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.model.Move
import com.example.overdex.model.PokemonType
import kotlin.math.abs
import kotlin.math.max

/** Pure projection of archive evidence into replay-safe scene state. */
class MatchReplayModel(
    private val archive: MatchArchive,
    private val speciesIdsByName: Map<String, Int> = emptyMap(),
    private val archivedCropIdentities: List<ReplayIdentityObservation> = emptyList(),
    private val fastMoveTypesByName: Map<String, PokemonType> = emptyMap(),
    private val fastMovesBySpeciesName: Map<String, List<Move>> = emptyMap(),
    private val chargedMoveTypesByName: Map<String, PokemonType> = emptyMap(),
    private val chargedMovesBySpeciesName: Map<String, List<Move>> = emptyMap(),
    val audioRecovery: ReplayAudioRecovery = ReplayAudioRecovery(),
    private val impactEvidence: ReplayImpactEvidence? = null,
    private val lastOpponentFastEvidence: ReplayLastOpponentFastEvidence? = null,
    private val retainedSliverEvidence: ReplayRetainedSliverEvidence = ReplayRetainedSliverEvidence(),
    private val recoveredEndingAnnouncements: List<ReplayEndingAnnouncement> = emptyList(),
    private val endingDarkCropIds: List<String> = emptyList(),
    private val alignedIdentities: List<ReplayIdentityObservation> = emptyList(),
    private val shieldPanelReadings: List<ReplayShieldPanelReading> = emptyList(),
    private val shieldImpactReadings: List<ReplayShieldImpactReading> = emptyList(),
    videoReview: ReplayVideoReview? = null,
    private val likelyConcessionContradicted: Boolean = false,
) {
    internal fun pairedWith(evidence: PairedReplayEvidence) = MatchReplayModel(
        archive, speciesIdsByName, archivedCropIdentities, fastMoveTypesByName, fastMovesBySpeciesName,
        chargedMoveTypesByName, chargedMovesBySpeciesName, audioRecovery, impactEvidence, lastOpponentFastEvidence,
        retainedSliverEvidence, recoveredEndingAnnouncements, endingDarkCropIds, evidence.alignedIdentities, shieldPanelReadings, shieldImpactReadings, checkedVideoReview,
        likelyConcessionContradicted,
    ).also { it.peerChargeBanners = evidence.peerChargeBanners }

    private var peerChargeBanners: List<PairedChargeBanner> = emptyList()

    /** Original testimony, including superseded conclusions, remains available for inspection. */
    val timedArticles: List<ArchivedRealityArticle> = archive.articles
        .filter { it.monotonicTimeNanos != null }
        .sortedBy { it.monotonicTimeNanos }
    // Keep invalid historical sensor output in timedArticles, outside the evidence used by Replay.
    private val battleArchive = ReplayLastBallReview.apply(archive.copy(articles = archive.articles.filterNot { article ->
        when (val reading = article.payload) {
            is ArchivedPlayerPokeBallCountMeasured -> reading.visibleCount == 0
            is ArchivedOpponentBattleResourceCountMeasured -> reading.resource == "POKE_BALLS" && reading.visibleCount == 0
            else -> false
        }
    }), retainedSliverEvidence.lastBallReadings).withQualifiedBattleIdentities().withWitnessedBattleStart()
    private val checkedVideoReview = videoReview?.checked(archive)
    private val reviewedVideoClock = checkedVideoReview?.calibratedClock(archive)
    private val reviewedCountdown = checkedVideoReview?.let { review ->
        reviewedVideoClock?.let { clock -> review.countdown?.resolve(archive, review, clock) }
    }
    internal val reviewedCountdownStartNanos = reviewedCountdown?.startNanos
    internal val reviewedGoAtNanos = reviewedCountdown?.goAtNanos ?: reviewedVideoClock?.visualGoAtNanos
    private val finishingCreditRows = reviewedBannerCredits(archive)
    private val teamLossProjection = ReplayTeamLossProjection(battleArchive)
    private val hpFaintProjection = ReplayVerifiedHpFaintProjection(battleArchive, teamLossProjection.articles)
    private val terminalFaintProjection = ReplayTerminalChargedFaintProjection(battleArchive, hpFaintProjection.articles, audioRecovery.cries)
    private val replayArticles = ReplayEndingAnnouncements.apply(terminalFaintProjection.articles + listOfNotNull(reviewedVideoDeparture()), recoveredEndingAnnouncements)
        .filter { it.monotonicTimeNanos != null }
        .sortedBy { it.monotonicTimeNanos }
    private fun reviewedVideoDeparture(): ArchivedRealityArticle? {
        val review = checkedVideoReview ?: return null
        val departure = review.departure ?: return null
        val start = timedArticles.singleOrNull { it.articleId == review.startArticleId }?.monotonicTimeNanos ?: return null
        val at = review.at(departure.videoNanos, start)
        val rows = terminalFaintProjection.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
        val count = rows.singleOrNull { it.articleId == departure.lastBallArticleId } ?: return null
        val owner = rows.lastOrNull { row ->
            val p = row.payload as? ArchivedActivePokemonSpeciesWitnessed
            p?.side == "OPPONENT" && row.monotonicTimeNanos!! <= at
        } ?: return null
        val species = owner.payload as ArchivedActivePokemonSpeciesWitnessed
        if (species.speciesId != departure.speciesId || !species.speciesName.equals(departure.species, true)) return null
        if (rows.any { row ->
                val p = row.payload
                row.monotonicTimeNanos!! > at && when (p) {
                    is ArchivedActivePokemonSpeciesWitnessed -> p.side == "OPPONENT" && p.speciesId != departure.speciesId
                    is ArchivedCompleteHpBarObserved -> p.side == "OPPONENT" && p.liveColumns > 0
                    is ArchivedActiveHpBarMeasured -> p.side == "OPPONENT" && p.filledFraction > 0f
                    else -> false
                }
            } || rows.any { row -> (row.payload as? ArchivedActivePokemonFaintedWitnessed)?.let {
                it.side == "OPPONENT" && it.speciesId == departure.speciesId
            } == true }) return null
        return count.copy(
            articleId = "reviewed-video:${review.recordingSha256}:${departure.videoNanos}",
            sourceId = "REPLAY_VIDEO_REVIEW_DEPARTURE", monotonicTimeNanos = at,
            payload = ArchivedActivePokemonFaintedWitnessed("OPPONENT", departure.species, departure.speciesId, ReplayVideoReview.DEPARTURE_BASIS),
            evidenceReferences = listOf(count.articleId, owner.articleId), predecessorIds = emptyList(), sequenceNumber = null,
            confidence = null,
        )
    }
    private val recoveredEndingAnnouncementIds = recoveredEndingAnnouncements.mapTo(hashSetOf()) { it.cropArticleId }
    private val matchResult = replayArticles.firstOrNull { it.payload is ArchivedMatchEnded }
    internal val matchEndNanos = matchResult?.monotonicTimeNanos
    // Publication can arrive late; the source clock decides whether an action
    // belongs to this battle. Retain every original Article in timedArticles.
    private val actionArticles = replayArticles.takeWhile {
        matchEndNanos == null || it.monotonicTimeNanos!! <= matchEndNanos
    }

    /** Recreated display beats retain their original witnesses separately. */
    val countdown: ReplayCountdown? = ReplayCountdown.from(replayArticles)
    val recordingStartNanos: Long = replayArticles.firstOrNull()?.monotonicTimeNanos ?: 0L
    private val recordingEndNanos: Long = replayArticles.lastOrNull()?.monotonicTimeNanos ?: recordingStartNanos
    // A recording that begins at GO still needs room to display 3, 2, 1.
    // This is presentation pre-roll; no archived timestamp is changed.
    val startNanos: Long = minOf(recordingStartNanos, countdown?.startNanos ?: recordingStartNanos)
    // Leave enough presentation time for an ending pose even when the result
    // is the final article. This does not append a fictional Timeline event.
    val endNanos: Long by lazy { maxOf(
        recordingEndNanos,
        replayArticles.filter { it.payload is ArchivedMatchEnded || it.payload is ArchivedActivePokemonFaintedWitnessed }
            .maxOfOrNull { article ->
                val at = article.monotonicTimeNanos!!
                // A final accepted attack may still be travelling when the
                // result/faint appears. Finish it before the ending pose.
                maxOf(at, recordedChargedMoveUses.filter { it.isCompleted && it.animationAtNanos <= at }
                    .maxOfOrNull { it.impactAtNanos } ?: at) + ReplayFaintPose.DURATION_NANOS
            } ?: startNanos,
        countdown?.endNanos ?: startNanos,
        resultVisual?.visibleThroughNanos ?: startNanos,
    ) }
    /** First established match boundary. Its source may be the first battlefield observation. */
    val matchStartNanos: Long? = replayArticles
        .firstOrNull { it.payload is ArchivedMatchStarted }
        ?.monotonicTimeNanos
    // A first observation made mid-combat cannot exclude earlier motion or HP evidence.
    private val recordedOpeningNanos = replayArticles.firstOrNull { it.payload is ArchivedMatchStarted &&
        it.sourceId != com.example.overdex.battle.inference.BattleStartEvidence.SOURCE }?.monotonicTimeNanos
    private val playerTeamConfiguration = ArchivedPlayerTeamConfiguration(replayArticles)
    private val configuredPlayerMembers = playerTeamConfiguration.recordsAt()
        .map { it.payload as ArchivedPlayerTeamSlotConfigured }
    private val playerButtonSprite by lazy { ReplayPlayerButtonSprite(replayArticles, configuredPlayerMembers, matchStartNanos) }
    private val configuredPlayerMovesBySpecies = configuredPlayerMembers.groupBy {
        normalizeSpeciesName(it.speciesName)
    }.mapValues { (_, members) -> members.map { it.fastMoveName }.distinct().singleOrNull() }

    // A replay receives a completed archive, not a live stream. Build the identity
    // tracks once so every frame can use facts learned anywhere in that archive.
    private val canonicalSpecies = speciesIdsByName.entries.associateBy { normalizeSpeciesName(it.key) }
    private val reconstructedTracks = reconstructAnnouncementTracks()
    private val recoveredPlayerIdentities = ReplayPlayerIdentityRecovery.recover(replayArticles, configuredPlayerMembers)
    private val retainedCharge = impactEvidence?.frame?.takeIf { frame ->
        (frame.chargeSound?.let { sound -> sound.moveName == frame.move && sound.estimatedOnsetNanos == frame.at &&
            sound.fragments.all { part -> timedArticles.any { row -> row.matchId == archive.matchId &&
                row.articleId == part.articleId && row.monotonicTimeNanos == part.captureAtNanos &&
                (row.payload as? ArchivedAudioCaptured)?.sha256 == part.audioSha256 } } }
            ?: timedArticles.any { it.matchId == archive.matchId && it.articleId == frame.announcementCropId && it.monotonicTimeNanos == frame.at }) &&
            timedArticles.any { it.matchId == archive.matchId && it.articleId == frame.profileId && it.monotonicTimeNanos == frame.landing } &&
            replayArticles.filter { it.monotonicTimeNanos!! <= frame.at }.mapNotNull { it.payload as? ArchivedActivePokemonSpeciesWitnessed }
                .lastOrNull { it.side == "OPPONENT" }?.speciesName?.let { !it.equals(frame.actor.speciesName, true) } == true
    }
    private val cropTracks = (qualifiedCropIdentities(archivedCropIdentities, battleArchive.articles, playerTeamConfiguration) + alignedIdentities + listOfNotNull(retainedCharge?.takeIf { it.chargeSound == null }?.let { f ->
        ReplayIdentityObservation("PLAYER", f.actor.speciesName, f.actor.speciesId, f.at, "SOURCE-MATCHED MOVE ANNOUNCEMENT",
            articleId = f.announcementCropId, evidenceArticleIds = listOf(f.announcementCropId, f.frameSha256))
    }))
        .sortedBy { it.atNanos }
        .partition { it.side == "PLAYER" }
    /** Menus remain part of the record, but the reanimated battlefield begins at battle evidence. */
    private val battlePresentationStartNanos = sequenceOf(
        countdown?.startNanos,
        replayArticles.firstNotNullOfOrNull { article ->
            when (val payload = article.payload) {
                ArchivedVsScreenWitnessed,
                is ArchivedCountdownGlyphWitnessed,
                is ArchivedActivePokemonSpeciesWitnessed -> article.monotonicTimeNanos
                is ArchivedRawText -> article.monotonicTimeNanos?.takeIf {
                    article.sourceId == "ANNOUNCEMENT_WITNESS" &&
                        ENTRY_PATTERN.matches(payload.value.trim())
                }
                else -> null
            }
        },
        reconstructedTracks.first.minOfOrNull { it.atNanos },
        reconstructedTracks.second.minOfOrNull { it.atNanos },
        cropTracks.first.minOfOrNull { it.atNanos },
        cropTracks.second.minOfOrNull { it.atNanos },
    ).filterNotNull().minOrNull() ?: startNanos
    private val configuredOpeningPlayer = configuredPlayerMembers.firstOrNull { it.slot == 1 }
        ?.takeUnless { configuredLeadContradicted(replayArticles) }?.let { lead ->
        val witnessedLead = playerTeamConfiguration.rosterSlotsAt(matchStartNanos ?: battlePresentationStartNanos,
            includeConfigured = false)[1]
        listOf(ReplayIdentityObservation("PLAYER", lead.speciesName, lead.speciesId, battlePresentationStartNanos,
            "CURRENT TEAM CONFIGURATION", playerTeamSlot = lead.slot.takeIf { lead.speciesName.equals(witnessedLead, true) }))
    }.orEmpty()
    private val reviewedPlayerEntry = checkedVideoReview?.entry?.let { entry ->
        val review = requireNotNull(checkedVideoReview)
        val start = matchStartNanos ?: return@let null
        ReplayIdentityObservation("PLAYER", entry.species, entry.speciesId, review.at(entry.videoNanos, start),
            "REVIEWED VIDEO ENTRY", sourceId = ReplayVideoReview.ENTRY_SOURCE,
            evidenceArticleIds = listOf(entry.cropArticleId))
    }
    private val playerIdentityTrack = ReplayIdentityTrack.from(
        replayArticles,
        "PLAYER",
        configuredOpeningPlayer + reconstructedTracks.first + cropTracks.first + recoveredPlayerIdentities + listOfNotNull(reviewedPlayerEntry),
        battlePresentationStartNanos,
        matchStartNanos,
        checkedVideoReview?.cameraHpArticleIds.orEmpty().toSet(),
    )
    private val opponentIdentityEvidence =
        reconstructedTracks.second + cropTracks.second + listOfNotNull(teamLossProjection.recoveredOpponentIdentity)
    private val baselineOpponentTrack = ReplayIdentityTrack.from(
        replayArticles,
        "OPPONENT",
        opponentIdentityEvidence,
        battlePresentationStartNanos,
        matchStartNanos,
    )
    internal val entranceWindows = baselineOpponentTrack.entranceWindows().mapNotNull { (gap, old, next) ->
        val id = next.speciesId ?: return@mapNotNull null
        val roster = configuredPlayerMembers
        if (roster.size != 3 || roster.map { it.slot }.toSet() != setOf(1, 2, 3) || roster.any { it.speciesId == id || it.speciesId == old.speciesId } ||
            playerIdentityTrack.appearances().any { it.speciesId == id || it.speciesId == old.speciesId }) return@mapNotNull null
        val moves = fastMovesBySpeciesName.entries.firstOrNull { it.key.equals(next.speciesName, true) }
            ?.value.orEmpty().map { it.name }.filterNot { name -> roster.any { it.fastMoveName.equals(name, true) } }
        ReplayEntranceWindow(gap, old, next, moves.toSet())
    }.take(6)
    private val entrances = if (audioRecovery.entranceSounds.isEmpty()) emptyList() else {
        val source = replayArticles.associateBy { it.articleId }
        entranceWindows.mapNotNull { ReplayEntranceAudio.resolve(it, audioRecovery.entranceSounds, source) }
    }
    private val archivedHpEntrances = baselineOpponentTrack.entranceWindows().mapNotNull { (_, old, next) ->
        if (entrances.any { it.identity.speciesId == next.speciesId && it.identity.atNanos in old.atNanos..next.atNanos }) {
            return@mapNotNull null
        }
        val playerSpecies = (configuredPlayerMembers.map { it.speciesId } +
            playerIdentityTrack.appearances().mapNotNull { it.speciesId }).toSet()
        ReplayArchiveHpHandoff.recover(replayArticles, old, next, playerSpecies)
    }
    private val opponentIdentityTrack = if (entrances.isEmpty() && archivedHpEntrances.isEmpty()) baselineOpponentTrack
    else ReplayIdentityTrack.from(replayArticles, "OPPONENT", opponentIdentityEvidence +
        entrances.map { it.identity } + archivedHpEntrances, battlePresentationStartNanos, matchStartNanos)
    private val knockoutTrack = ReplayKnockoutTrack(replayArticles, mapOf(
        "PLAYER" to playerIdentityTrack.appearances(), "OPPONENT" to opponentIdentityTrack.appearances(),
    ), teamLossProjection.resolutionsByArticleId, hpFaintProjection.resolutionsByArticleId,
        terminalFaintProjection.resolutionsByArticleId, hpFaintProjection.corroboratingFaintsBySide, teamLossProjection.faintLimits,
        terminalVisualIntervals = terminalFaintProjection.visualIntervalsByArticleId)
    private val playerResourceTrack by lazy { resourceTrack("PLAYER", "LOSS") }
    private val opponentResourceTrack by lazy { resourceTrack("OPPONENT", "WIN") }

    private fun resourceTrack(side: String, defeatedResult: String): ReplayResourceTrack {
        val finalCry = if (savedConcession != null || playerConcession != null ||
            (matchResult?.payload as? ArchivedMatchEnded)?.result != defeatedResult) null else {
            presentedKnockouts.singleOrNull {
                it.side == side && it.replacementAtNanos == null && it.basis == MatchEndAttackCredit.BASIS
            }?.let { faint ->
                val link = finishingAttributions.singleOrNull { it.recipientSide == side &&
                    it.recipientAppearanceAtNanos == faint.appearanceAtNanos &&
                    it.faintSourceAtNanos == faint.recordedAtNanos && it.basis == MatchEndAttackCredit.BASIS }
                (finishingEvidence.faintTiming(faint, link) as? ReplayFaintTiming.Cry)?.onset?.atNanos
                    ?.takeIf { it <= requireNotNull(matchResult?.monotonicTimeNanos) }
            }
        }
        return ReplayResourceTrack(replayArticles, side, presentedKnockouts, finalCry)
    }
    private val statChanges = ReplayStatChanges(replayArticles, ::combatantFor)
    private val hpEvidence = ReplayHpEvidence(replayArticles, hpFaintProjection.contradictedEmptyEvidence.keys)
    private val cameraPulses = ReplayCameraTransitionPulse(replayArticles, { from, through ->
        playerIdentityTrack.appearanceStartAt(from) == playerIdentityTrack.appearanceStartAt(through) &&
            opponentIdentityTrack.appearanceStartAt(from) == opponentIdentityTrack.appearanceStartAt(through)
    }, hpEvidence::accepts)
    /** Auditable presentation qualification; original Articles and derived uses remain archived. */
    internal val cameraTransitionPulseDecisions get() = cameraPulses.decisions
    private val chargedEffectivenessWindow = com.example.overdex.battle.inference.ChargedMoveEffectivenessWindow().apply {
        replayArticles.forEach { article ->
            val text = (article.payload as? ArchivedRawText)?.value
            if (article.payload is ArchivedChargeMoveUsedAnnounced || article.payload is ArchivedChargedMoveEnergySpent ||
                (article.sourceId == "ANNOUNCEMENT_WITNESS" && text != null &&
                    com.example.overdex.battle.inference.ChargedMoveEffectivenessWindow.isMoveAnnouncement(text))) {
                article.monotonicTimeNanos?.let(::observeImpact)
            }
        }
    }
    private val identifiedFastMoveArticles = replayArticles
        .filterNot { article ->
            val move = article.payload as? ArchivedFastMoveIdentified
            move?.basis?.startsWith("SIDE_LOCATED_EFFECTIVENESS_TEXT") == true &&
                chargedEffectivenessWindow.contains(article.monotonicTimeNanos!!)
        }
        .filter { (it.payload as? ArchivedFastMoveIdentified)?.basis?.startsWith(CHARGE_FILL_BASIS) == false }
        .filter(playerTeamConfiguration::acceptsDerivedEvidence)
    private val identifiedFastMoves = identifiedFastMoveArticles.map { it.payload as ArchivedFastMoveIdentified }
    private val possibleFastMoves = fastMovesBySpeciesName.entries.associate {
        normalizeSpeciesName(it.key) to it.value
    }
    private val possibleChargedMoves = chargedMovesBySpeciesName.entries.associate {
        normalizeSpeciesName(it.key) to it.value.filterNot(Move::isFast)
    }
    private val playerChargedMoveLoadout = ReplayChargedMoveLoadout(replayArticles, chargedMovesBySpeciesName, ::combatantFor)
    private val bufferedMoveCache = mutableMapOf<String, Move?>()
    private val replayArticlesById = replayArticles.associateBy(ArchivedRealityArticle::articleId)
    private val replayQteMilestonesByPatternId = reconstructQteMilestones()
    private val replayQteMilestones = replayQteMilestonesByPatternId.values
        .flatten()
        .distinctBy { "${it.side}:${it.atNanos}:${it.label}" }
        .sortedBy { it.atNanos }
    private val chargeTransitions = ReplayChargeTransitions(replayArticles) { combatantFor("PLAYER", it) }
    private val shieldBlocks = ReplayShieldExchange.episodes(timedArticles.filter { it.matchId == archive.matchId }).flatMap { phase ->
        recoveredEndingAnnouncements.mapNotNull { reading ->
            val banner = phase.banners.firstOrNull { it.articleId == reading.cropArticleId } ?: return@mapNotNull null
            val actor = NAMED_MOVE_PATTERN.matchEntire(reading.text)?.groupValues?.get(1) ?: return@mapNotNull null
            val at = banner.monotonicTimeNanos!!
            if (!combatantFor("OPPONENT", at)?.speciesName.equals(actor, true)) return@mapNotNull null
            val block = phase.impactFor(banner, reading.blockedCropId)?.row ?: return@mapNotNull null
            if (listOf("PLAYER", "OPPONENT").any { appearanceAt(it, at) != appearanceAt(it, block.monotonicTimeNanos!!) }) return@mapNotNull null
            at to block
        }
    }.toMap()
    private val decisionTimers = ReplayDecisionTimers(replayArticles, knockoutTrack.knockouts, shieldBlocks.values.map { it.articleId }.toSet())
    private val fastMoveChargeWindows = fastMoveExclusionWindows()
    private val recordedFastMoveUses = reconstructFastMoveUses()
    // Source charge boundaries determine ordinary-play exclusions. A later
    // display fit must not feed back into accepted Fast Move times or counts.
    private val sourceChargedMoveUses = withRecoveredAudioCharges(reconstructChargedMoveUses()).let { uses ->
        val frame = retainedCharge?.takeIf { candidate ->
            candidate.chargeSound == null || combatantFor("PLAYER", candidate.at)?.let { active ->
                !active.isFainted && active.speciesId == candidate.actor.speciesId
            } == true
        }
        if (frame == null || uses.any { it.isCompleted && kotlin.math.abs(it.sourceAtNanos-frame.at) <= 600_000_000L }) uses
        else (uses + ReplayChargedMoveUse("PLAYER", frame.at, frame.at, frame.move, 1, setOf("SOURCE_MATCHED_ANNOUNCEMENT"),
            articleIds = setOf(frame.announcementCropId,frame.frameSha256))).sortedBy { it.sourceAtNanos }
    }.map { recorded ->
        val block = shieldBlocks[recorded.sourceAtNanos]?.takeIf { recorded.side == "OPPONENT" && recorded.isCompleted }
        val use = if (block == null) recorded else recorded.copy(
            visualDurationNanos = (block.monotonicTimeNanos!! - recorded.animationAtNanos).coerceAtLeast(1L),
            visualFinishByNanos = block.monotonicTimeNanos,
            articleIds = recorded.articleIds + block.articleId, evidenceKinds = recorded.evidenceKinds + "BLOCKED_ON_RECIPIENT_BAR")
        // The recorded battlefield can change before our decorative wind-up
        // finishes. Fit the slam/flight before that change rather than dropping
        // the throw or attaching the old move to the incoming Pokémon.
        val nextEntry = listOfNotNull(
            playerIdentityTrack.nextAppearanceAfter(use.animationAtNanos),
            opponentIdentityTrack.nextAppearanceAfter(use.animationAtNanos),
        ).minOrNull()
        val beforeKo = knockoutTrack.knockouts.firstOrNull {
            nextEntry != null && it.side != use.side && it.replacementAtNanos == nextEntry &&
                it.presentationAtNanos > use.preparationAtNanos
        }?.presentationAtNanos
        val deadline = listOfNotNull(nextEntry, beforeKo).minOrNull()
        if (use.isCompleted && deadline != null && deadline < use.impactAtNanos) {
            val release = minOf(use.animationAtNanos, deadline - 300_000_000L).coerceAtLeast(use.preparationAtNanos)
            use.copy(animationAtNanos = release, visualDurationNanos = (deadline - release).coerceAtLeast(1),
                evidenceKinds = use.evidenceKinds + "PRESENTATION_FIT_BEFORE_SPECIES_CHANGE")
        } else use
    }
    // Overlapping accepted pulse patterns can each start their own inferred
    // Nice/Great/Excellent run. Keep their physical testimony for haptics, but
    // never let a second run lower the supported grade of the same charge.
    private val visualReplayQteMilestones = highestSupportedQteMilestones()
    private val ordinaryFastCycles = scheduleFastMoves()
    private val exchangeArticles = actionArticles.filter { it.matchId == archive.matchId }
    private val sliverChanges = ReplaySliverExchange.changesOnBothSides(exchangeArticles, retainedSliverEvidence)
    private fun availableFastMoves(side: String, at: Long) = combatantFor(side, at)?.speciesName
        ?.let { possibleFastMoves[normalizeSpeciesName(it)] }.orEmpty()
    private val sliverHits = ReplaySliverExchange.hits(
        exchangeArticles, sliverChanges, audioRecovery, ordinaryFastCycles, ::availableFastMoves, ::identifiedMoveFor,
        ::sameFastMoveExchange, ::combatantFor, ::appearanceAt,
    )
    private val fastMoveCycles = (ordinaryFastCycles + sliverHits).sortedBy { it.impactAtNanos }
    private val recordedChargedMoveUses by lazy {
        sourceChargedMoveUses.map { use ->
            val nextFastStart = fastMoveCycles.firstOrNull {
                it.witness.side == use.side && it.startedAtNanos > use.animationAtNanos
            }?.startedAtNanos
            if (use.isCompleted && nextFastStart != null && nextFastStart < use.visualEndAtNanos) {
                // Keep this completed throw visible, but finish its decorative
                // flight/hold before the actor begins its next supported attack.
                // Fast impacts, HP, source clocks and Article IDs are unchanged.
                use.copy(
                    visualDurationNanos = minOf(use.visualDurationNanos, nextFastStart - use.animationAtNanos),
                    visualFinishByNanos = nextFastStart,
                    evidenceKinds = use.evidenceKinds + "PRESENTATION_FIT_BEFORE_NEXT_FAST_MOVE",
                )
            } else use
        }
    }
    private data class SeenPlayerShield(val use: ReplayChargedMoveUse, val frame: ArchivedRealityArticle) {
        val at get() = frame.monotonicTimeNanos!!
    }

    private val seenPlayerShields by lazy {
        val rows = timedArticles.filter { it.matchId == archive.matchId }
        val moves = rows.filter(ReplayShieldPanel::incoming)
        shieldPanelReadings.distinct().mapNotNull { reading ->
            val frame = rows.singleOrNull { it.articleId == reading.cropArticleId &&
                (it.payload as? ArchivedCropCaptured)?.sha256 == reading.sha256 } ?: return@mapNotNull null
            val source = moves.singleOrNull { ReplayShieldPanel.eligible(frame, it.monotonicTimeNanos!!) }
                ?: return@mapNotNull null
            val at = frame.monotonicTimeNanos!!
            val moveAt = source.monotonicTimeNanos!!
            val use = recordedChargedMoveUses.singleOrNull {
                it.side == "OPPONENT" && it.isCompleted && source.articleId in it.articleIds
            } ?: return@mapNotNull null
            if (listOf("PLAYER", "OPPONENT").any {
                    combatantFor(it, at) == null || appearanceAt(it, at) != appearanceAt(it, moveAt)
                } || rows.any {
                    it.monotonicTimeNanos!! in at..moveAt && (isReplayPlayerChargeCue(it) ||
                        isReplayConnectionInterruption(it) || it.payload is ArchivedMatchEnded ||
                        it.payload is ArchivedObservationRestartedByUser ||
                        it.payload is ArchivedObservationSessionStoppedByUser)
                }) return@mapNotNull null
            SeenPlayerShield(use, frame)
        }
    }

    private fun disguiseCapable(side: String, at: Long): Boolean = combatantFor(side, at)?.let {
        it.speciesId == 778 || it.speciesName.startsWith("Mimikyu", ignoreCase = true)
    } == true

    // The Disguise announcement can arrive before the active species reader
    // catches up. Tie that direct evidence to one throw independently of it.
    private val disguiseBreaks by lazy {
        actionArticles.mapNotNull { row ->
            if (row.sourceId !in setOf("ANNOUNCEMENT_WITNESS", "MATCH_OUTCOME_TEXT_WITNESS") ||
                (row.payload as? ArchivedRawText)?.value?.trim()?.replace('’', '\'')
                    ?.trimEnd('!', '.')?.equals("Mimikyu's disguise is busted", ignoreCase = true) != true)
                return@mapNotNull null
            val at = row.monotonicTimeNanos!!
            recordedChargedMoveUses.singleOrNull { it.isCompleted && it.side.isBattleSide() &&
                at - it.sourceAtNanos in 0..4_000_000_000L
            }?.takeIf { use -> actionArticles.none { boundary ->
                boundary.monotonicTimeNanos!! in (use.sourceAtNanos + 1)..at &&
                    (isReplayAttackIncomingCue(boundary) || isReplayGetReadyCue(boundary) ||
                        isReplayConnectionInterruption(boundary) || boundary.payload is ArchivedMatchEnded)
            } }?.let { it to row.articleId }
        }.groupBy({ it.first }, { it.second })
    }

    private data class ShieldImpact(
        val row: ArchivedRealityArticle,
        val use: ReplayChargedMoveUse,
        val panel: Boolean,
        val sourceIds: List<String>,
    ) {
        val at get() = row.monotonicTimeNanos!!
    }

    private val matchedShieldImpacts by lazy {
        if (shieldImpactReadings.isEmpty()) return@lazy emptyList()
        val uses = recordedChargedMoveUses
        val localRows = timedArticles.filter { it.matchId == archive.matchId }
        val outcomeShields = ReplayVisibleShield.outcomeShieldEvidence(localRows)
        shieldImpactReadings.distinct().mapNotNull { reading ->
            val row = localRows.firstOrNull { it.articleId == reading.cropId } ?: return@mapNotNull null
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            val outcome = outcomeShields[row.articleId]
            if (outcome == null && !ReplayVisibleShield.eligible(row)) return@mapNotNull null
            val use = uses.singleOrNull { at - it.sourceAtNanos in ReplayVisibleShield.impactRange }
                ?.takeIf { it.isCompleted && it.side.isBattleSide() } ?: return@mapNotNull null
            if (outcome != null && (!reading.visiblePanel || use.moveName == null ||
                    use.sourceAtNanos != outcome.charge.monotonicTimeNanos ||
                    outcome.banner.articleId !in use.articleIds)) return@mapNotNull null
            val recipient = oppositeSide(use.side)
            val nativeOwner = outcome == null && use.articleIds.mapNotNull(replayArticlesById::get).any { source ->
                val move = source.payload as? ArchivedChargedMoveEnergySpent
                source.sourceId == "CHARGED_MOVE_ANNOUNCEMENT_INTERPRETER" &&
                    move != null && move.side == use.side && move.speciesName.isNotBlank()
            }
            // An exact native release supplies the attacking side during a badge
            // recheck. The actual panel can still be shown for the known recipient.
            // This does not restore the missing attacker's sprite or HP state.
            if (listOf(use.side, recipient).any { side ->
                    appearanceAt(side, at) != appearanceAt(side, use.sourceAtNanos) ||
                        (combatantFor(side, use.sourceAtNanos) == null &&
                            !(side == use.side && reading.visiblePanel && nativeOwner))
                } || actionArticles.any { boundary ->
                    boundary.monotonicTimeNanos!! in (use.sourceAtNanos + 1)..at &&
                        (isReplayAttackIncomingCue(boundary) || isReplayPlayerChargeCue(boundary) ||
                            isReplayConnectionInterruption(boundary) || boundary.payload is ArchivedMatchEnded ||
                            boundary.payload is ArchivedActivePokemonFaintedWitnessed ||
                            boundary.payload is ArchivedObservationRestartedByUser ||
                            boundary.payload is ArchivedObservationSessionStoppedByUser ||
                            boundary.payload is ArchivedScreenIgnoredByUser)
                }) return@mapNotNull null
            val sources = if (outcome == null) listOf(row.articleId) else listOf(
                row.articleId, outcome.block.articleId, outcome.charge.articleId,
                outcome.banner.articleId, outcome.announcementCrop.articleId,
            )
            ShieldImpact(row, use, reading.visiblePanel, sources)
        }
    }

    // Three claims can share an exchange without inheriting each other's evidence.
    private val chargedDefense by lazy {
        val charges = recordedChargedMoveUses.filter { it.isCompleted }
        val defenses = mutableMapOf<ReplayChargedMoveUse, ReplayChargeDefense>()
        fun confirm(use: ReplayChargedMoveUse, at: Long, impact: Boolean = false,
                    sourceIds: List<String>, kind: ReplayDefenseClaim = ReplayDefenseClaim.BLOCK,
                    supportIds: List<String> = emptyList()) {
            val old = defenses[use] ?: ReplayChargeDefense()
            val sources = (old.sourceArticleIds + sourceIds + supportIds).distinct()
            defenses[use] = when (kind) {
                ReplayDefenseClaim.BLOCK -> old.copy(
                    blockAt = minOf(at, old.blockAt ?: at),
                    impact = if (impact) minOf(at, old.impact ?: at) else old.impact,
                    sourceArticleIds = sources)
                ReplayDefenseClaim.PANEL -> old.copy(panelAt = minOf(at, old.panelAt ?: at), sourceArticleIds = sources)
                ReplayDefenseClaim.SPEND -> old.copy(spendAt = minOf(at, old.spendAt ?: at), sourceArticleIds = sources)
            }
        }
        fun samePair(use: ReplayChargedMoveUse, at: Long) =
            listOf("PLAYER", "OPPONENT").all { appearanceAt(it, use.sourceAtNanos) == appearanceAt(it, at) }
        val review = checkedVideoReview
        val start = matchStartNanos
        if (review != null && start != null) for (charge in review.charges) {
            val banner = replayArticlesById[charge.bannerArticleId] ?: continue
            val use = charges.singleOrNull { it.side == "OPPONENT" && it.moveName.equals(charge.move, true) &&
                it.sourceAtNanos == banner.monotonicTimeNanos &&
                combatantFor(it.side, it.sourceAtNanos)?.speciesName.equals(charge.species, true) } ?: continue
            val block = review.at(charge.blockVideoNanos, start)
            if (samePair(use, block)) {
                val ids = listOf(banner.articleId) + banner.evidenceReferences.orEmpty()
                confirm(use, block, impact = true, sourceIds = ids)
                confirm(use, block, sourceIds = ids, kind = ReplayDefenseClaim.PANEL)
            }
        }
        for (reading in matchedShieldImpacts) {
            confirm(reading.use, reading.at, sourceIds = reading.sourceIds,
                kind = if (reading.panel) ReplayDefenseClaim.PANEL else ReplayDefenseClaim.BLOCK)
        }
        for ((use, ids) in disguiseBreaks) {
            val at = ids.mapNotNull(replayArticlesById::get).mapNotNull { it.monotonicTimeNanos }.minOrNull() ?: continue
            confirm(use, at, sourceIds = ids)
        }
        for (use in charges) {
            val row = shieldBlocks[use.sourceAtNanos] ?: continue
            val at = row.monotonicTimeNanos ?: continue
            if ("BLOCKED_ON_RECIPIENT_BAR" in use.evidenceKinds) confirm(use, at, impact = true, sourceIds = listOf(row.articleId))
        }
        val rows = actionArticles.filter { it.matchId == archive.matchId }
        val rowsById = rows.associateBy { it.articleId }
        fun uninterrupted(use: ReplayChargedMoveUse, at: Long) = rows.none { other ->
            other.monotonicTimeNanos!! in (use.sourceAtNanos + 1)..at &&
                (isReplayPlayerChargeCue(other) || isReplayAttackIncomingCue(other) || isReplayConnectionInterruption(other) ||
                    other.payload is ArchivedMatchEnded || other.payload is ArchivedObservationRestartedByUser ||
                    other.payload is ArchivedObservationSessionStoppedByUser || other.payload is ArchivedScreenIgnoredByUser)
        }
        for (row in rows) {
            if ((row.payload as? ArchivedRawText)?.value?.lineSequence()?.any { it.trim().equals("Blocked!", true) } != true) continue
            val at = row.monotonicTimeNanos!!
            val defendingSide = com.example.overdex.battle.observation.FastMoveEffectivenessSources
                .damagedSide(row.sourceId)?.name
            if (defendingSide != null) {
                // A sided native callout can linger after the charge camera
                // returns. Give it a bounded window, not a later charge to block.
                val use = charges.singleOrNull { it.side == oppositeSide(defendingSide) &&
                    at - it.sourceAtNanos in 0..4_500_000_000L } ?: continue
                if (!samePair(use, at) || listOf(use.side, defendingSide).any { combatantFor(it, use.sourceAtNanos) == null } ||
                    charges.any { it != use && it.sourceAtNanos in (use.sourceAtNanos + 1)..at } ||
                    !uninterrupted(use, at)) continue
                // The text may still be visible after ordinary play resumes.
                // Keep the charge's existing visual timing rather than moving its impact to the text frame.
                confirm(use, at, impact = false, sourceIds = listOf(row.articleId))
            } else if (row.sourceId in setOf("MATCH_OUTCOME_TEXT_WITNESS", "ANNOUNCEMENT_WITNESS")) {
                // An unsided flash identifies a recipient only if a single charge explains it.
                charges.singleOrNull { at - it.sourceAtNanos in -250_000_000L..2_000_000_000L }
                    ?.takeIf { it.side.isBattleSide() && samePair(it, at) && uninterrupted(it, at) }
                    ?.let { confirm(it, at, impact = true, sourceIds = listOf(row.articleId)) }
            }
        }
        for (shield in seenPlayerShields) confirm(shield.use, shield.at,
            sourceIds = listOf(shield.frame.articleId), kind = ReplayDefenseClaim.PANEL)
        val publishedBlocks = rows.filter { row ->
            row.sourceId in setOf("MATCH_OUTCOME_TEXT_WITNESS", "ANNOUNCEMENT_WITNESS") &&
                (row.payload as? ArchivedRawText)?.value?.lineSequence()?.any { it.trim().equals("Blocked!", true) } == true
        }
        for (marker in ReplayEventMarkers.shields(rows)) {
            val before = rowsById[marker.sourceArticleIds.first()] ?: continue
            val after = rowsById[marker.sourceArticleIds.last()] ?: continue
            fun shieldCount(row: ArchivedRealityArticle) = when (val p = row.payload) {
                is ArchivedPlayerShieldCountMeasured -> p.visibleCount
                is ArchivedOpponentBattleResourceCountMeasured -> p.visibleCount
                else -> null
            }
            val drop = (shieldCount(before) ?: continue) - (shieldCount(after) ?: continue)
            if (drop == 2 && marker.side?.isBattleSide() == true) {
                // A 2→0 reading doesn't time two uses by itself. Attribute only an
                // exhaustive pair of distinct, positively blocked opposing releases.
                val prior = before.monotonicTimeNanos!!
                val candidates = recordedChargedMoveUses.filter {
                    it.side != marker.side && it.sourceAtNanos in (prior + 1)..marker.atNanos
                }
                if (candidates.size == drop && candidates.all {
                        it.isCompleted && it.moveName != null && oppositeSide(it.side) == marker.side &&
                            it !in disguiseBreaks && !disguiseCapable(marker.side, it.sourceAtNanos) &&
                            listOf(it.side, marker.side).all { side -> combatantFor(side, it.sourceAtNanos) != null }
                    } && rows.none { row ->
                        row.monotonicTimeNanos!! in (prior + 1)..marker.atNanos &&
                            (isReplayConnectionInterruption(row) || row.payload is ArchivedMatchEnded ||
                                row.payload is ArchivedObservationRestartedByUser ||
                                row.payload is ArchivedObservationSessionStoppedByUser ||
                                row.payload is ArchivedScreenIgnoredByUser)
                    }) {
                    val blocked = candidates.mapNotNull { use ->
                        val text = publishedBlocks.firstOrNull { row ->
                            val at = row.monotonicTimeNanos!!
                            at <= marker.atNanos && at - use.sourceAtNanos in 0..4_500_000_000L &&
                                samePair(use, at) && uninterrupted(use, at) && charges.none { other ->
                                    other != use && other.sourceAtNanos in (use.sourceAtNanos + 1)..at
                                }
                        } ?: return@mapNotNull null
                        use to text
                    }
                    if (blocked.size == drop && blocked.map { it.second.monotonicTimeNanos }.distinct().size == drop) {
                        for ((use, text) in blocked) {
                            confirm(use, text.monotonicTimeNanos!!, sourceIds = listOf(text.articleId))
                            confirm(use, marker.atNanos, sourceIds = marker.sourceArticleIds,
                                kind = ReplayDefenseClaim.SPEND, supportIds = listOf(text.articleId))
                        }
                    }
                }
            }
            if (drop != 1) continue
            // A late generic BLOCKED read is usable when the defender's own
            // one-shield loss brackets the same, uniquely owned charge. Its
            // source clock is evidence, not the projectile's landing clock.
            val lossAt = marker.atNanos
            val priorAt = before.monotonicTimeNanos!!
            val lateUse = recordedChargedMoveUses.singleOrNull {
                it.side != marker.side && it.sourceAtNanos in (priorAt + 1)..lossAt
            }
            if (lateUse != null && lateUse.isCompleted && oppositeSide(lateUse.side) == marker.side) {
                // Crop-local BLOCKED can be paired with a later team-level count;
                // the recipient is checked at impact, not against the later active slot.
                val nativeBlock = matchedShieldImpacts.firstOrNull { it.use == lateUse &&
                    it.at in priorAt..lossAt && (it.panel || lossAt - it.at <= 30_000_000_000L) }
                if (nativeBlock != null && (nativeBlock.panel || lateUse !in disguiseBreaks)) confirm(lateUse, lossAt, sourceIds = marker.sourceArticleIds, kind = ReplayDefenseClaim.SPEND,
                    supportIds = listOf(nativeBlock.row.articleId))
                // A later read measures the whole team's count, not the
                // newly active recipient. If the pairing changed, anchor the
                // earlier exchange to its own retained recipient impact bar.
                val chargeAt = lateUse.sourceAtNanos
                val barImpact = rows.firstOrNull { evidence ->
                    val stamp = evidence.monotonicTimeNanos!!
                    val hp = evidence.payload as? ArchivedActiveHpBarMeasured
                    evidence.sourceId == "CHARGED_IMPACT_${marker.side}_HP_BAR_FRAME_WITNESS" &&
                        hp != null && hp.side == marker.side && stamp - chargeAt in 1_200_000_000L..3_400_000_000L &&
                        samePair(lateUse, stamp)
                }
                if (lossAt - chargeAt in 5_000_000_001L..30_000_000_000L &&
                    lateUse.moveName != null && lateUse !in disguiseBreaks &&
                    !disguiseCapable(marker.side, chargeAt) && (samePair(lateUse, lossAt) || barImpact != null) &&
                    listOf(lateUse.side, marker.side).all { combatantFor(it, chargeAt) != null } &&
                    rows.none { other ->
                        val stamp = other.monotonicTimeNanos!!
                        stamp in (chargeAt + 1)..lossAt && (isReplayConnectionInterruption(other) ||
                            other.payload is ArchivedMatchEnded || other.payload is ArchivedActivePokemonFaintedWitnessed ||
                            other.payload is ArchivedObservationRestartedByUser ||
                            other.payload is ArchivedObservationSessionStoppedByUser ||
                            other.payload is ArchivedScreenIgnoredByUser ||
                            (if (lateUse.side == "PLAYER") isReplayGetReadyCue(other) else isReplayAttackIncomingCue(other)))
                    }) confirm(lateUse, lossAt, sourceIds = marker.sourceArticleIds, kind = ReplayDefenseClaim.SPEND,
                        supportIds = listOfNotNull(barImpact?.articleId))
            }
            if (lateUse != null && lateUse.isCompleted && lateUse.moveName != null &&
                lateUse.side.isBattleSide() && oppositeSide(lateUse.side) == marker.side &&
                lossAt - lateUse.sourceAtNanos in 0..5_000_000_000L && samePair(lateUse, lossAt) &&
                listOf(lateUse.side, marker.side).all { combatantFor(it, lateUse.sourceAtNanos) != null } &&
                rows.none { row ->
                    row.monotonicTimeNanos!! in (lateUse.sourceAtNanos + 1)..lossAt &&
                        (isReplayPlayerChargeCue(row) || isReplayAttackIncomingCue(row) || isReplayConnectionInterruption(row) ||
                            row.payload is ArchivedActivePokemonFaintedWitnessed || row.payload is ArchivedMatchEnded ||
                            row.payload is ArchivedObservationRestartedByUser ||
                            row.payload is ArchivedObservationSessionStoppedByUser || row.payload is ArchivedScreenIgnoredByUser)
                }) {
                val hints = publishedBlocks.filter { row ->
                    row.monotonicTimeNanos!! in lateUse.sourceAtNanos..lossAt && samePair(lateUse, row.monotonicTimeNanos)
                }
                if (hints.isNotEmpty() && lateUse !in disguiseBreaks) confirm(lateUse, lossAt, sourceIds = marker.sourceArticleIds, kind = ReplayDefenseClaim.SPEND,
                    supportIds = hints.map { it.articleId })
            }
            // Include unknown owners in the ambiguity check, and never assign
            // a delayed count across a replacement or to two possible charges.
            charges.singleOrNull { it.side != marker.side &&
                it.sourceAtNanos > before.monotonicTimeNanos!! &&
                (it.sourceAtNanos <= marker.atNanos + 250_000_000L ||
                    (it.shieldPromptAtNanos?.let { prompt -> marker.atNanos in prompt..it.sourceAtNanos } == true))
            }?.takeIf { use -> oppositeSide(use.side) == marker.side && use !in disguiseBreaks && samePair(use, marker.atNanos) &&
                marker.atNanos - use.sourceAtNanos <= if (marker.side == "PLAYER") 4_000_000_000L else 3_000_000_000L }?.let { confirm(it, marker.atNanos, sourceIds = marker.sourceArticleIds, kind = ReplayDefenseClaim.SPEND) }
        }
        defenses
    }

    private val finishingChargeCandidates by lazy {
        recordedChargedMoveUses.map { use -> ReplayFinishingChargeCandidate(use.side, use.moveName,
            use.preparationAtNanos, use.sourceAtNanos, use.impactAtNanos, use.articleIds, use.isCompleted,
            confirmedBlocked = use in chargedDefense,
            uniquelyOwned = use.side.isBattleSide() && ("CHARGED_MOVE_ANNOUNCEMENT" !in use.evidenceKinds ||
                archivedChargeSideProof(use.sourceAtNanos)?.first == use.side)) }
    }
    private fun appearanceAt(side: String, at: Long) = identityTrackFor(side).appearanceStartAt(at)
    private fun nextAppearance(side: String, at: Long) = identityTrackFor(side).nextAppearanceAfter(at)
    private val finishingEvidence by lazy {
        ReplayFinishingEvidence(battleArchive.articles.filter { it.matchId == archive.matchId }, hpEvidence,
            finishingChargeCandidates, fastMoveCycles, ::combatantFor, ::appearanceAt, ::nextAppearance,
            audioRecovery.cries + audioRecovery.terminalWholeCries)
    }
    private val sliverDepartures by lazy {
        ReplaySliverExchange.departures(exchangeArticles, sliverChanges,
            audioRecovery, knockoutTrack.knockouts, ::combatantFor, ::appearanceAt, ::nextAppearance,
            finishingEvidence::hasLivingHpAfter)
    }
    private val terminalChargeDeparture by lazy { finishingEvidence.terminalCharge() ?: finishingEvidence.repeatCryCharge(recoveredEndingAnnouncements) }
    private val retainedVisualFinish by lazy {
        if (creditPublicationPending) return@lazy null
        ReplayRetainedDeparture.resolve(battleArchive.articles.filter { it.matchId == archive.matchId },
            retainedSliverEvidence.visualDepartures, ::combatantFor, ::appearanceAt, ::nextAppearance,
        ) { moveId -> finishingChargeCandidates.any { moveId in it.articleIds && it.confirmedBlocked } }
            ?.takeUnless { finish -> knockoutTrack.knockouts.any {
                it.side == finish.faint.side && it.appearanceAtNanos == finish.faint.appearanceAtNanos &&
                    it.basis != MatchEndAttackCredit.BASIS
            } }
    }
    private val returnedOpponentDeparture by lazy {
        teamLossProjection.recoveredOpponentIdentity?.let(finishingEvidence::returnedOpponentDeparture)
    }
    private val presentedKnockouts by lazy {
        val slivers = sliverDepartures.map { it.faint }
        val charge = terminalChargeDeparture?.faint?.takeUnless { candidate -> (knockoutTrack.knockouts + slivers).any {
            it.side == candidate.side && it.appearanceAtNanos == candidate.appearanceAtNanos
        } }
        val visual = retainedVisualFinish?.faint?.takeUnless { candidate ->
            (slivers + listOfNotNull(charge)).any { it.side == candidate.side && it.appearanceAtNanos == candidate.appearanceAtNanos }
        }
        val returning = returnedOpponentDeparture?.let { recovered ->
            val entry = recovered.identity
            ReplayKnockout(entry.side, entry.speciesName, entry.atNanos, recovered.cry.atNanos,
                recovered.cry.atNanos, null, recovered.references, basis = ReplayReturnedOpponentDeparture.BASIS,
                timing = ReplayFaintTiming.Cry(recovered.cry))
        }?.takeUnless { faint -> (knockoutTrack.knockouts + slivers + listOfNotNull(charge, visual)).any {
            it.side == faint.side && it.appearanceAtNanos == faint.appearanceAtNanos
        } }
        val departures = slivers + listOfNotNull(charge, visual, returning)
        val resolved = if (departures.isEmpty()) knockoutTrack.knockouts else {
            val appearances = departures.map { it.side to it.appearanceAtNanos }.toSet()
            knockoutTrack.bounded(knockoutTrack.knockouts.filterNot { (it.side to it.appearanceAtNanos) in appearances } + departures)
        }
        val aliveAt = savedConcession?.lastLivingHpAtNanos ?: return@lazy resolved
        resolved.filter { it.presentationAtNanos < aliveAt }
    }

    /** Cut combat playback at a resolved last-active cry. Keep result testimony on its own clock. */
    internal val combatEndNanos: Long? by lazy {
        savedConcession?.let { return@lazy it.atNanos }
        val losingSide = when ((matchResult?.payload as? ArchivedMatchEnded)?.result) {
            "WIN" -> "OPPONENT"
            "LOSS" -> "PLAYER"
            else -> return@lazy matchEndNanos
        }
        presentedKnockouts.singleOrNull { it.side == losingSide && it.basis in setOf(DepartureCryFaint.LAST, MatchEndAttackCredit.BASIS, ReplayVideoReview.DEPARTURE_BASIS) &&
            it.replacementAtNanos == null && it.recordedAtNanos <= requireNotNull(matchEndNanos)
        }?.recordedAtNanos ?: matchEndNanos
    }

    private val lastOpponentFastLink by lazy {
        val evidence = lastOpponentFastEvidence ?: return@lazy null
        val at = replayArticles.singleOrNull { it.articleId == evidence.cryId }?.monotonicTimeNanos ?: return@lazy null
        val owner = combatantFor(evidence.attackingSide, at) ?: return@lazy null
        val target = combatantFor(evidence.recipientSide, at) ?: return@lazy null
        ReplayLastOpponentFastFinish.resolve(evidence, replayArticles.filter { it.matchId == archive.matchId }, owner, target,
            appearanceAt(evidence.attackingSide, at), appearanceAt(evidence.recipientSide, at), endingDarkCropIds)
    }

    /** One decision per recipient appearance, shared by markers and both projectile schedules. */
    val finishingAttributions: List<ReplayFinishingAttribution> get() = finishingSelection.links

    private val creditPublicationPending by lazy {
        archive.articles.any { it.matchId == archive.matchId && it.sourceId == MatchEndAttackCredit.GATE_SOURCE } &&
            !MatchEndAttackCredit.ready(archive, requireMarker = true)
    }

    /** Readiness only: require the projected final KO to cite a decision already on disk.
     * Optional Replay readers can add context, but a recovered or guessed finish never opens this gate. */
    internal fun hasPlayableSavedFinish(savedArchive: MatchArchive): Boolean {
        if (savedArchive.matchId != archive.matchId || creditPublicationPending || playerConcession != null || savedConcession != null) return false
        val saved = savedArchive.articles.filter { it.matchId == archive.matchId }
        val result = matchResult ?: return false
        if (saved.singleOrNull { it.payload is ArchivedMatchEnded } != result) return false
        val winning = when ((result.payload as ArchivedMatchEnded).result) {
            "WIN" -> "PLAYER"
            "LOSS" -> "OPPONENT"
            else -> return false
        }
        val end = result.monotonicTimeNanos ?: return false
        val losing = oppositeSide(winning)
        val ko = presentedKnockouts.singleOrNull {
            it.side == losing && it.replacementAtNanos == null && it.recordedAtNanos <= end
        } ?: return false
        val link = finishingAttributions.singleOrNull {
            it.attackingSide == winning && it.recipientSide == losing &&
                it.recipientAppearanceAtNanos == ko.appearanceAtNanos && !it.moveName.isNullOrBlank()
        } ?: return false
        // Replay uses the last revision in ledger order, including withdrawals.
        val latest = saved.filter { it.sourceId == "FINISHING_HIT_INTERPRETER" && it.payload is ArchivedFinishingHitCredited }
            .associateBy { (it.payload as ArchivedFinishingHitCredited).faintArticleId }
        return link.faintArticleIds.any { faintId ->
            val decision = latest[faintId] ?: return@any false
            val hit = decision.payload as ArchivedFinishingHitCredited
            hit.valid && hit.basis != MatchEndAttackCredit.BASIS && hit.moveKind in setOf("CHARGED", "FAST") &&
                decision.articleId in link.corroboratingArticleIds && hit.moveArticleId in link.moveArticleIds &&
                saved.any { it.articleId == hit.moveArticleId } &&
                saved.any { it.articleId == faintId && it.payload is ArchivedActivePokemonFaintedWitnessed &&
                    it.monotonicTimeNanos == ko.recordedAtNanos }
        }
    }

    private val finishingSelection by lazy {
        if (creditPublicationPending) return@lazy ReplayFinishingAttributions.evaluate(emptyList()) { null }
        val charges = finishingChargeCandidates
        val acceptsHp = { article: ArchivedRealityArticle -> hpEvidence.confirmsLiveHp(article) }
        val evidence = finishingEvidence
        val observed = evidence.observed(knockoutTrack.knockouts)
        val count = ReplayFinishingChargeAssociator.resolve(replayArticles, charges, knockoutTrack.knockouts,
            fastMoveCycles, ::combatantFor, ::appearanceAt, ::nextAppearance, acceptsHp, evidence::countImpactSupport)
        val fastAudio = ReplayFinishingFastAssociator.resolve(replayArticles, audioRecovery.mixedCandidates,
            fastMoveCycles, knockoutTrack.knockouts, ::combatantFor, ::appearanceAt, acceptsHp)
        val sliverLinks = ReplaySliverExchange.associate(sliverDepartures, sliverHits, audioRecovery,
            ::combatantFor, ::appearanceAt, ::availableFastMoves)
        val terminalAudio = ReplayTerminalAudioAssociation.resolve(replayArticles, audioRecovery, charges,
            fastMoveCycles, ::combatantFor, ::appearanceAt, ::nextAppearance, acceptsHp, ::audioReferencesMissingAt)
        val cryCharge = ReplayTerminalAudioAssociation.announcedFinish(replayArticles, audioRecovery, charges, ::combatantFor, ::appearanceAt, ::nextAppearance, evidence::witnessedDamagedBar)
        val frameLink = retainedCharge?.let { frame ->
            charges.singleOrNull { it.sourceAtNanos == frame.at && frame.announcementCropId in it.articleIds } ?: return@let null
            ReplayImpactFinish.associate(requireNotNull(impactEvidence), replayArticles, combatantFor("PLAYER", frame.at),
                combatantFor("OPPONENT", frame.at), appearanceAt("PLAYER", frame.at), appearanceAt("OPPONENT", frame.at),
                nextAppearance("OPPONENT", frame.at), nextAppearance("PLAYER", frame.at))
        }
        val counters = ReplayShieldCounter.associate(audioRecovery.cryOverlapEffects, exchangeArticles, shieldBlocks.values,
            knockoutTrack.knockouts, ::combatantFor, ::appearanceAt, ::identifiedMoveFor, ::availableFastMoves,
            hpEvidence::acceptsSingleHit, ::sameFastMoveExchange)
        val missingTick = ReplayMissingTickFinish.resolve(exchangeArticles, identifiedFastMoveArticles, sliverChanges, fastMoveCycles,
            ::combatantFor, ::appearanceAt, ::sameFastMoveExchange)
        val returnCharge = returnedOpponentDeparture?.takeIf { finish ->
            presentedKnockouts.any { it.side == finish.identity.side && it.appearanceAtNanos == finish.identity.atNanos &&
                it.basis == ReplayReturnedOpponentDeparture.BASIS }
        }?.let(evidence::chargeForReturnedOpponent)
        val recovered = observed + count + evidence.countChargeWithDeparture(knockoutTrack.knockouts) + fastAudio + sliverLinks + terminalAudio + counters +
            listOfNotNull(evidence.incomingCryFinish(audioRecovery, retainedSliverEvidence.impactLights), cryCharge, frameLink, lastOpponentFastLink, terminalChargeDeparture?.candidate, missingTick, returnCharge)
        val visual = retainedVisualFinish?.takeIf { it.faint in presentedKnockouts }?.credit
        fun superseded(link: ReplayFinishingAttribution) = visual?.let {
            it.recipientSide == link.recipientSide && it.recipientAppearanceAtNanos == link.recipientAppearanceAtNanos &&
                it.moveArticleIds.any(link.moveArticleIds::contains)
        } == true
        val live = ReplayRecordedFinishingCredits.read(archive, presentedKnockouts, charges, recovered, ::combatantFor, ::appearanceAt, finishingCreditRows, ::sameChargeAnnouncementEpisode,
            teamLossProjection.matchEndChargeEvidenceByFaintId).filterNot(::superseded)
        // The completed ledger has already selected the final occurrence for this appearance.
        val endDecisions = live.filter { it.basis == MatchEndAttackCredit.BASIS }
        val establishedCandidates = live + listOfNotNull(visual) + recovered.filterNot { suggestion ->
            superseded(suggestion) || endDecisions.any { it.recipientSide == suggestion.recipientSide &&
                it.recipientAppearanceAtNanos == suggestion.recipientAppearanceAtNanos }
        }
        val mixedAtDeparture = presentedKnockouts.mapNotNull { faint ->
            if (faint.basis != DepartureCryFaint.LAST) return@mapNotNull null
            val at = faint.recordedAtNanos
            val attacker = oppositeSide(faint.side)
            val owner = combatantFor(attacker, at) ?: return@mapNotNull null
            val handoff = terminalFaintProjection.finalPlayerHandoffReferences
            if (faint.side == "PLAYER" && handoff.isNotEmpty() && faint.sourceArticleIds.containsAll(handoff)) {
                ReplayLastOpponentFastFinish.afterPlayerHandoff(exchangeArticles, faint, owner, appearanceAt(attacker, at),
                    availableFastMoves(attacker, at), availableFastMoves(faint.side, at), audioRecovery, ::appearanceAt)?.let {
                    return@mapNotNull it
                }
            }
            if (establishedCandidates.any {
                    it.recipientSide == faint.side && it.recipientAppearanceAtNanos == faint.appearanceAtNanos
                }) return@mapNotNull null
            val name = identifiedMoveFor(attacker, at) ?: return@mapNotNull null
            val duration = recordedMoveDuration(attacker, owner.speciesName, name, at) ?: return@mapNotNull null
            ReplayLastOpponentFastFinish.mixedAtConfirmedDeparture(actionArticles, faint, owner,
                appearanceAt(attacker, at), name, duration, ::appearanceAt)
        }
        val known = establishedCandidates + mixedAtDeparture
        val finalLookback = presentedKnockouts.mapNotNull { ko ->
            if (known.any { it.recipientSide == ko.side && it.recipientAppearanceAtNanos == ko.appearanceAtNanos }) null
            else evidence.finalLookback(ko)
        }
        val (eligible, expired) = (known + finalLookback).partition { link ->
            link.basis == MatchEndAttackCredit.BASIS || link !is ReplayFinishingFastAssociation || withinFinishingMoveWindow(link)
        }
        val selection = ReplayFinishingAttributions.evaluate(eligible) {
            if (savedConcession?.let { decision -> it.faintSourceAtNanos >= decision.lastLivingHpAtNanos } == true) {
                return@evaluate "Both Pokémon still had HP before the likely concession."
            }
            val ko = presentedKnockouts.singleOrNull { faint ->
                faint.side == it.recipientSide && faint.appearanceAtNanos == it.recipientAppearanceAtNanos
            }
            evidence.finalInterveningReason(it, ko, ::recordedMoveDuration) ?:
                if (it.basis == MatchEndAttackCredit.BASIS) null else evidence.rejectionReason(it, knockoutTrack.knockouts)
        }
        // Recovered cries and sliver departures use the same team budget as
        // ordinary knockouts. Several references to one appearance spend one slot.
        val admitted = presentedKnockouts.mapTo(mutableSetOf()) { it.side to it.appearanceAtNanos }
        for ((side, candidates) in selection.links.groupBy { it.recipientSide }) {
            val occupied = presentedKnockouts.filter { it.side == side }.map { it.recordedAtNanos }
            val recovered = candidates.filter { (side to it.recipientAppearanceAtNanos) !in admitted }
            teamLossProjection.faintLimits.getValue(side).select(recovered, occupied) { it.faintSourceAtNanos }
                .forEach { admitted += side to it.recipientAppearanceAtNanos }
        }
        val (credited, excess) = selection.links.partition { (it.recipientSide to it.recipientAppearanceAtNanos) in admitted }
        ReplayFinishingAttributions.Selection(credited, selection.rejections +
            expired.map { ReplayFinishingAttributions.Rejection(it, "The faint falls outside the Fast Move timing window.") } +
            excess.map { ReplayFinishingAttributions.Rejection(it, "The team count rules out another faint.") })
    }

    /** Explain the marker selected in Events using the same resolved appearance and credit as playback. */
    fun faintDecision(marker: ReplayEventMarker): ReplayFaintDecision? {
        if (marker.kind != ReplayEventMarkerKind.FAINT) return null
        return faintDecisions[marker.id]
    }

    private val sourceIndex by lazy {
        ReplayEventSourceIndex(archive.articles.filter { it.matchId == archive.matchId },
            replayArticles.filter { it.matchId == archive.matchId }) { row ->
            val text = (row.payload as? ArchivedRawText)?.value?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
            if (text.isNotBlank()) text.take(140) else payloadLabel(row.payload)
        }
    }

    /** Recorded and reconstructed sources for the selected LCD event, not a new event. */
    internal fun eventSources(marker: ReplayEventMarker): List<ReplayEventSource> =
        sourceIndex.read(marker, faintDecision(marker)?.entries.orEmpty())

    internal fun recordedEventSource(id: String): ReplayEventSource? = sourceIndex.recorded(id)

    private val faintDecisions by lazy {
        val reader = ReplayFaintDecisionReader(replayArticles, replayArticlesById, finishingChargeCandidates,
            ::appearanceAt, finishingEvidence, hpEvidence, finishingSelection.rejections)
        eventMarkers.filter { it.kind == ReplayEventMarkerKind.FAINT }.associate { marker ->
            val appearance = marker.finishingAttribution?.recipientAppearanceAtNanos ?: presentedKnockouts.firstOrNull {
                marker.id == "faint:${it.side}:${it.appearanceAtNanos}"
            }?.appearanceAtNanos
            marker.id to reader.read(marker, appearance)
        }
    }

    private fun recordedMoveDuration(side: String, species: String?, name: String?, at: Long): Long? {
        if (name == null || species == null) return null
        val saved = identifiedFastMoveArticles.lastOrNull { row ->
            val id = row.payload as ArchivedFastMoveIdentified
            row.monotonicTimeNanos!! <= at && id.side == side && normalizeSpeciesName(id.speciesName) == normalizeSpeciesName(species) &&
                normalizeSpeciesName(id.moveName) == normalizeSpeciesName(name)
        }?.payload as? ArchivedFastMoveIdentified
        return listOf(saved?.moveDurationNanos, possibleMoveFor(side, at, name)?.turns?.toLong()?.times(REPLAY_TURN_NANOS))
            .firstOrNull { it != null && it in REPLAY_TURN_NANOS..10 * REPLAY_TURN_NANOS }
    }

    /** A late ball count supplies an upper bound. Only an actual faint clock or a living lower
     * bound can prove that an otherwise supported attack was too early. */
    private fun withinFinishingMoveWindow(link: ReplayFinishingFastAssociation): Boolean {
        val duration = recordedMoveDuration(link.attackingSide, link.attackerSpeciesName, link.moveName, link.moveSourceAtNanos)
            ?: return true
        val ko = presentedKnockouts.singleOrNull { it.side == link.recipientSide && it.appearanceAtNanos == link.recipientAppearanceAtNanos }
        val earliest = when (val timing = finishingEvidence.faintTiming(ko, link)) {
            is ReplayFaintTiming.Cry -> timing.onset.atNanos
            is ReplayFaintTiming.ZeroHp -> timing.frame.atNanos
            is ReplayFaintTiming.Window -> timing.after?.atNanos
            else -> null
        } ?: return true
        return earliest <= link.moveSourceAtNanos || ReplayMissingTickFinish.eligible(link.moveSourceAtNanos, earliest, duration)
    }

    val finishingChargeAssociations: List<ReplayFinishingChargeAssociation> by lazy {
        finishingAttributions.filterIsInstance<ReplayFinishingChargeAssociation>()
    }
    val finishingFastMoveAssociations: List<ReplayFinishingFastAssociation> by lazy {
        finishingAttributions.filterIsInstance<ReplayFinishingFastAssociation>()
    }

    // A delayed badge records when the loss was confirmed. An independently
    // timed cry can put the recipient's visible faint at the marker.
    private val playbackKnockouts by lazy {
        presentedKnockouts.map { faint ->
            val link = finishingAttributions.singleOrNull { it.recipientSide == faint.side &&
                it.recipientAppearanceAtNanos == faint.appearanceAtNanos }
            if (link != null) {
                return@map if (link is ReplayFinishingChargeAssociation && link.basis == MatchEndAttackCredit.BASIS &&
                    link.landingAtNanos > faint.presentationAtNanos)
                    faint.copy(presentationAtNanos = link.landingAtNanos) else faint
            }
            val cry = finishingEvidence.faintTiming(faint, null) as? ReplayFaintTiming.Cry ?: return@map faint
            faint.copy(presentationAtNanos = minOf(cry.onset.atNanos, faint.presentationAtNanos), timing = cry)
        }.sortedBy { it.presentationAtNanos }
    }

    private val supportedPresentationCycles by lazy {
        val inferred = finishingFastMoveAssociations.filter {
            it.basis in ReplayLastOpponentFastFinish.bases || it.basis == ReplayLastOpponentFastFinish.MIXED_NEAR_DEPARTURE ||
                it.basis == ReplayLastOpponentFastFinish.CONFIRMED_PLAYER_HANDOFF ||
                it.basis == ReplayMissingTickFinish.BASIS || it.basis == ReplayShieldCounter.BASIS ||
                it.basis == MatchEndAttackCredit.BASIS || it.basis == LiveFinishingHitResolver.CRY_EFFECT || (it.basis in setOf(LiveFinishingHitResolver.AUDIBLE_FAST, LiveFinishingHitResolver.CRY_AFTER_AUDIO) &&
                    fastMoveCycles.none { cycle -> cycle.witness.articleIds.any(it.moveArticleIds::contains) })
        }.map { link ->
            val type = if (link.basis in ReplayLastOpponentFastFinish.bases) lastOpponentFastEvidence?.attackingMoves?.get(link.moveName)?.type
                else link.moveName?.let { possibleMoveFor(link.attackingSide, link.moveSourceAtNanos, it)?.type }
            val start = if (link.basis == ReplayMissingTickFinish.BASIS) {
                val duration = requireNotNull(recordedMoveDuration(link.attackingSide, link.attackerSpeciesName, link.moveName, link.moveSourceAtNanos))
                link.impactAtNanos - duration
            } else if (link.basis == MatchEndAttackCredit.BASIS) {
                val duration = recordedMoveDuration(link.attackingSide, link.attackerSpeciesName, link.moveName, link.moveSourceAtNanos) ?: 300_000_000L
                maxOf(link.attackerAppearanceAtNanos, link.recipientAppearanceAtNanos, link.impactAtNanos - duration)
            } else if (link.basis == LiveFinishingHitResolver.AUDIBLE_FAST)
                maxOf(link.attackerAppearanceAtNanos, link.recipientAppearanceAtNanos, link.impactAtNanos - 300_000_000L)
                else link.moveSourceAtNanos
            ReplayFastMoveCycle(ReplayFastMoveWitness(link.attackingSide, link.moveSourceAtNanos, link.moveName,
                type, link.impactAtNanos - start, start, link.impactAtNanos + 120_000_000L,
                setOf(link.basis), link.moveArticleIds.toSet(), setOf(link.moveSourceAtNanos,link.impactAtNanos)),
                start, link.impactAtNanos)
        }
        (fastMoveCycles + inferred + finishingEvidence.pendingFastCycles.filter { cycle -> finishingFastMove(cycle) != null })
            .map { cycle ->
                val link = finishingFastMove(cycle) ?: return@map cycle
                val landing = link.reception?.atNanos ?: link.impactAtNanos
                // A pending cycle may carry only its impact. Once that same
                // occurrence has earned named credit, use it for the projectile too.
                val name = cycle.witness.moveName ?: link.moveName
                val type = cycle.witness.type ?: name?.let { possibleMoveFor(link.attackingSide, link.moveSourceAtNanos, it)?.type }
                cycle.copy(witness = cycle.witness.copy(moveName = name, type = type),
                    startedAtNanos = minOf(cycle.startedAtNanos, landing), impactAtNanos = landing)
            }.distinctBy { finishingFastMove(it) ?: it }
            .sortedBy { it.impactAtNanos }
    }

    /** A native loss can interrupt playback before Replay knows who left.
     * The first sample is a baseline; repeated, rising or ambiguous reads
     * do not prove a transition. This clock does not confer faint credit. */
    private val fastMoveCountCuts by lazy {
        listOf("PLAYER", "OPPONENT").flatMap { side ->
            ReplayFastMoveRhythm.countCuts(actionArticles.asSequence().mapNotNull { article ->
                val count = nativeBallCount(side, article)
                val at = article.monotonicTimeNanos
                if (at == null || count == null || at < (matchStartNanos ?: battlePresentationStartNanos)) null
                else at to count
            })
        }
    }

    /** Decoration is added only after HP, energy and finishing attribution have consumed the evidence. */
    private val presentedFastCycles by lazy {
        val end = combatEndNanos ?: recordingEndNanos
        // A capture can stop during an independently supported flight. Only a
        // resolved terminal cry cuts that flight schedule short of result confirmation.
        val original = if (combatEndNanos == matchEndNanos) supportedPresentationCycles
            else supportedPresentationCycles.filter { it.impactAtNanos <= end }
        val supported = ReplayCompressedHpSteps.fit(original, actionArticles, hpEvidence,
            uninterrupted = { from, until ->
                hpDisplayCuts.higher(from)?.let { it > until } != false &&
                    sameFastMoveExchange(from, until) && until < end
            }, fixed = { finishingFastMove(it) != null })
        val cuts = buildList {
            addAll(playerIdentityTrack.hpAppearancesAt(end).map { it.start })
            addAll(opponentIdentityTrack.hpAppearancesAt(end).map { it.start })
            addAll(fastMoveCountCuts)
            addAll(presentedKnockouts.map { it.presentationAtNanos })
            addAll(finishingAttributions.map { it.landingAtNanos })
            addAll(actionArticles.filter(::isReplayConnectionInterruption).map { it.monotonicTimeNanos!! })
        }
        val hp = ReplayRhythmHp(replayArticles, hpEvidence, supported)
        val chargeWindows = fastMoveChargeWindows + chargeTransitions.speculativeQteWindows(supported) + recordedChargedMoveUses.map { use ->
            use.preparationAtNanos..if (use.isCompleted) chargePresentation(use).impactAtNanos else use.lastEvidenceAtNanos
        }
        // A QTE timeout or the end of a decorative flight is not a witnessed return
        // to ordinary combat. Either side's next supported cycle, or the charge
        // buttons becoming visible on the battlefield, can reopen both clocks.
        val ordinaryStarts = (supported.map { it.startedAtNanos } + chargeTransitions.visibleControlTimes).sorted()
        val charges = chargeWindows.map { phase ->
            val resumed = ordinaryStarts.firstOrNull { it > phase.last }
            phase.first..(resumed?.minus(1) ?: end)
        }
        val terminalHold = chargeTransitions.speculativeTerminalWindow(supported, hpEvidence)
        val blackoutHold = if (endingDarkCropIds.isEmpty()) null else matchEndNanos?.let { resultAt ->
            val lastActivity = listOfNotNull(
                supported.maxOfOrNull { maxOf(it.impactAtNanos, it.witness.sourceTimesNanos.maxOrNull() ?: Long.MIN_VALUE) },
                cuts.maxOrNull(), ordinaryStarts.lastOrNull(),
                recordedChargedMoveUses.maxOfOrNull { it.lastEvidenceAtNanos },
                actionArticles.lastOrNull { hpEvidence.confirmsLiveHp(it) }?.monotonicTimeNanos,
            ).maxOrNull() ?: Long.MIN_VALUE
            ReplayEndingAnnouncements.terminalBlackout(actionArticles, endingDarkCropIds, resultAt, lastActivity)
        }
        val witnessedBlackout = resultVisual?.blackoutAtNanos?.takeIf { it < end }?.let { it..end }
        ReplayFastMoveRhythm.present(supported, matchStartNanos ?: battlePresentationStartNanos,
            end, cuts, charges + listOfNotNull(terminalHold, blackoutHold, witnessedBlackout),
            ::bothActiveForRhythm, hp::contradicts,
            fixedImpact = { it.hpDisplayStep != null || finishingFastMove(it) != null }, oneReception = hp::oneReception)
    }

    private val pendingFastMoves by lazy { fastMovesAlreadyInFlightAtWarning() }

    // These receipts are already in the HP and energy records. Recover their missed
    // animation after rhythm, damage fitting and finishing attribution are settled.
    private val fastMovePlaybackCycles by lazy {
        val pending = pendingFastMoves.map { it.cycle }
        (presentedFastCycles.filterNot { cycle -> ReplayFastMoveRhythm.INFERRED in cycle.witness.evidenceKinds &&
            pending.any { hit -> hit.witness.side == cycle.witness.side &&
                hit.startedAtNanos < cycle.visibleUntilNanos && cycle.startedAtNanos < hit.visibleUntilNanos }
        } + pending).sortedBy { it.impactAtNanos }
    }

    private fun fastMovesAlreadyInFlightAtWarning(): List<ReplayPendingFastMove> {
        val preparations = sourceChargedMoveUses.filter { charge ->
            charge.isCompleted && charge.side == "OPPONENT" && charge.articleIds.any { id ->
                replayArticlesById[id]?.let { cue -> isReplayAttackIncomingCue(cue) &&
                    cue.monotonicTimeNanos == charge.preparationAtNanos } == true
            }
        }
        if (preparations.isEmpty()) return emptyList()
        val supported = presentedFastCycles.filterNot { ReplayFastMoveRhythm.INFERRED in it.witness.evidenceKinds }
        val scheduledIds = supported.flatMapTo(mutableSetOf()) { it.witness.articleIds }
        val soundRows = actionArticles.mapNotNull { row ->
            (row.payload as? ArchivedFastMoveSoundMeasured)?.asScopedFastSound()?.let { row to it }
        }
        val candidates = actionArticles.mapNotNull { row ->
            val use = row.payload as? ArchivedFastMoveUseObserved ?: return@mapNotNull null
            val impact = row.monotonicTimeNanos ?: return@mapNotNull null
            if (row.matchId != archive.matchId || use.attackingSide != "PLAYER" || use.damagedSide != "OPPONENT" ||
                "HP_DAMAGE_TICK" !in use.evidenceKinds || row.articleId in scheduledIds || !hpEvidence.accepts(row)) return@mapNotNull null
            val charge = preparations.singleOrNull { impact in it.preparationAtNanos until it.sourceAtNanos }
                ?: return@mapNotNull null
            val cue = charge.preparationAtNanos
            val damage = (row.predecessorIds + row.evidenceReferences.orEmpty()).distinct().mapNotNull(replayArticlesById::get)
                .singleOrNull { receipt -> receipt.matchId == archive.matchId && receipt.monotonicTimeNanos == impact &&
                    receipt.payload is ArchivedActiveHpBarDamageTickMeasured } ?: return@mapNotNull null
            val tick = damage.payload as ArchivedActiveHpBarDamageTickMeasured
            if (damage.articleId in scheduledIds || tick.damagedSide != use.damagedSide ||
                tick.afterFraction !in 0f..1f || tick.afterFraction == 0f ||
                tick.beforeFraction !in 0f..1f || tick.beforeFraction <= tick.afterFraction ||
                !hpEvidence.acceptsSingleHit(damage)) return@mapNotNull null
            val player = combatantFor(use.attackingSide, impact) ?: return@mapNotNull null
            val recipient = combatantFor(use.damagedSide, impact) ?: return@mapNotNull null
            val declaredOwner = use.attackerSpeciesName
            if (declaredOwner != null && normalizeSpeciesName(declaredOwner) != normalizeSpeciesName(player.speciesName)) return@mapNotNull null
            val active = mapOf(ActivePokemonSide.PLAYER to player.speciesName, ActivePokemonSide.OPPONENT to recipient.speciesName)
            val (audioRow, audio) = soundRows.mapNotNull sound@{ (soundRow, sound) ->
                val at = soundRow.monotonicTimeNanos ?: return@sound null
                if (soundRow.matchId != archive.matchId || at >= cue || soundRow.articleId in scheduledIds) return@sound null
                val match = FastMoveUseEvidence.recipientAudioSupport(sound, at, ActivePokemonSide.OPPONENT, impact, active)
                    ?: return@sound null
                if (match.segmentEndNanos < cue && match.occurrenceAtNanos < cue) soundRow to match else null
            }.singleOrNull() ?: return@mapNotNull null
            val duration = recordedMoveDuration(use.attackingSide, player.speciesName, audio.moveName, impact)
                ?: return@mapNotNull null
            val neighboringHits = supported.filter { it.witness.side == use.attackingSide }
            val lastHit = neighboringHits.lastOrNull { it.impactAtNanos < impact }
            val start = maxOf(impact - duration, lastHit?.visibleUntilNanos ?: Long.MIN_VALUE,
                appearanceAt(use.attackingSide, impact), appearanceAt(use.damagedSide, impact),
                matchStartNanos ?: battlePresentationStartNanos)
            if (start > audio.occurrenceAtNanos || !pendingFastMoveContinuity(start, impact, cue) ||
                neighboringHits.any { it.impactAtNanos >= impact && it.startedAtNanos <= impact }) return@mapNotNull null
            val end = minOf(charge.sourceAtNanos, combatEndNanos ?: recordingEndNanos)
            if (end <= impact) return@mapNotNull null
            val type = fastMoveTypesByName[normalizeSpeciesName(audio.moveName)]
                ?: possibleMoveFor(use.attackingSide, impact, audio.moveName)?.type
            val witness = ReplayFastMoveWitness(use.attackingSide, impact, audio.moveName, type, duration, start, end,
                use.evidenceKinds.toSet() + FastMoveUseEvidence.MATCHED_AUDIO + PENDING_FAST_MOVE_DURING_INCOMING,
                setOf(row.articleId, damage.articleId, audioRow.articleId) + audio.contextArticleIds + charge.articleIds,
                setOf(impact, audio.occurrenceAtNanos), listOf(ReplayFastMoveDamage(impact, tick.beforeFraction, tick.afterFraction)),
                archivedUseWithDamage = true)
            ReplayPendingFastMove(ReplayFastMoveCycle(witness, start, impact, timingAdjusted = impact - start != duration),
                cue, audioRow.articleId)
        }
        // Several rows may cite one occurrence, but one clip cannot independently
        // establish two separate receptions within the same tolerance window.
        return candidates.groupBy { it.soundArticleId }.values.mapNotNull { rows ->
            rows.distinctBy { it.cycle.impactAtNanos }.singleOrNull()
        }
    }

    private fun pendingFastMoveContinuity(from: Long, through: Long, cue: Long): Boolean =
        listOf("PLAYER", "OPPONENT").all { side ->
            identityTrackFor(side).stableObservation(from, through) != null && canPerformReplayAction(side, from, through)
        } && fastMoveChargeWindows.none { it.first != cue && it.first <= through && it.last >= from } &&
            actionArticles.none { row -> row.monotonicTimeNanos in from..through &&
                (isReplayPlayerChargeCue(row) || isReplayConnectionInterruption(row) || when (row.payload) {
                    is ArchivedActivePokemonFaintedWitnessed, is ArchivedMatchEnded, is ArchivedChargeMoveUsedAnnounced,
                    is ArchivedObservationRestartedByUser, is ArchivedObservationSessionStoppedByUser, is ArchivedScreenIgnoredByUser -> true
                    else -> false
                }) }

    private fun bothActiveForRhythm(side: String, start: Long, landing: Long): Boolean =
        listOf(side, oppositeSide(side)).all { participant ->
            val actor = combatantFor(participant, start) ?: return@all false
            val appearance = appearanceAt(participant, start)
            appearance == appearanceAt(participant, landing) &&
                knockoutForCombatant(participant, actor, landing, presentedKnockouts) == null &&
                finishingAttributions.none { it.recipientSide == participant &&
                    it.recipientAppearanceAtNanos == appearance && it.landingAtNanos <= landing }
        }

    private fun finishingFastMove(cycle: ReplayFastMoveCycle): ReplayFinishingFastAssociation? =
        finishingFastMoveAssociations.singleOrNull { link ->
            link.attackingSide == cycle.witness.side &&
                (link.impactAtNanos == cycle.impactAtNanos || link.basis == MatchEndAttackCredit.BASIS || link.basis == LiveFinishingHitResolver.AUDIBLE_FAST ||
                    (link.reception != null && link.moveSourceAtNanos in cycle.witness.sourceTimesNanos)) &&
                cycle.witness.articleIds.any(link.moveArticleIds::contains)
        }

    private fun finishingCharge(use: ReplayChargedMoveUse): ReplayFinishingChargeAssociation? =
        finishingChargeAssociations.singleOrNull { link ->
            link.attackingSide == use.side && link.moveSourceAtNanos == use.sourceAtNanos &&
                use.articleIds.any(link.moveArticleIds::contains)
        }

    /** Supply terminal attribution without moving the earlier hit or changing the evidence track. */
    private fun recoveredDepartureOwner(knockout: ReplayKnockout): ReplayLastWitnessedAttack? {
        if (knockout.basis != DepartureCryFaint.LAST || knockout.replacementAtNanos != null ||
            knockout.sourceArticleIds.any(withdrawnFaintCredits::contains)) return null
        val at = (knockout.timing as? ReplayFaintTiming.Cry)?.onset?.atNanos ?: return null
        val attacker = oppositeSide(knockout.side)
        val owner = combatantFor(attacker, at) ?: return null
        if (presentedKnockouts.any { it.side == attacker && it.appearanceAtNanos == appearanceAt(attacker, at) &&
                it.presentationAtNanos <= at }) return null
        return ReplayLastWitnessedAttack(at, owner.speciesName, null, false, knockout.sourceArticleIds, ownerOnly = true)
    }

    private fun lastWitnessedAttack(knockout: ReplayKnockout): ReplayLastWitnessedAttack? {
        val victim = knockout.side
        val result = (matchResult?.payload as? ArchivedMatchEnded)?.result
        if ((result != null && result != (if (victim == "OPPONENT") "WIN" else "LOSS")) ||
            knockout.replacementAtNanos != null) return null
        val by = when (val timing = knockout.timing) {
            is ReplayFaintTiming.Cry -> timing.onset.atNanos
            is ReplayFaintTiming.ZeroHp -> timing.frame.atNanos
            is ReplayFaintTiming.Window -> timing.by.atNanos
            else -> knockout.recordedAtNanos
        }
        val lastCount = actionArticles.lastOrNull { row ->
            row.monotonicTimeNanos!! <= by && nativeBallCount(victim, row) != null
        }
        val onLastPokemon = lastCount?.let { nativeBallCount(victim, it) == 1 } == true
        if (knockout.basis != DepartureCryFaint.LAST && !onLastPokemon) return null
        return lastWitnessedAttack(victim, knockout.appearanceAtNanos, by, knockout.appearanceAtNanos)
            ?: lastCount?.takeIf { onLastPokemon }?.let { terminalAppearanceOwner(knockout, it, by) }
    }

    private fun nativeBallCount(side: String, row: ArchivedRealityArticle): Int? = when (val payload = row.payload) {
        is ArchivedOpponentBattleResourceCountMeasured -> payload.visibleCount.takeIf {
            side == "OPPONENT" && row.sourceId == "OPPONENT_POKE_BALLS_WITNESS" &&
                payload.resource == "POKE_BALLS" && payload.maximumCount == 3
        }
        is ArchivedPlayerPokeBallCountMeasured -> payload.visibleCount.takeIf {
            side == "PLAYER" && row.sourceId == "PLAYER_POKE_BALLS_WITNESS" && payload.maximumCount == 3
        }
        else -> null
    }

    /** Credit the opposing appearance when the loss is established and the actual attack remains unknown. */
    private fun terminalAppearanceOwner(
        knockout: ReplayKnockout, lastCount: ArchivedRealityArticle, by: Long,
    ): ReplayLastWitnessedAttack? {
        if (playerConcession != null || knockout.sourceArticleIds.any(withdrawnFaintCredits::contains) ||
            matchEndNanos?.let { by > it } == true) return null

        // Zero HP bounds when the faint was seen. An earlier supported live
        // reading, or the appearance itself, bounds when it could have happened.
        val after = when (val timing = knockout.timing) {
            is ReplayFaintTiming.Window -> timing.after
            is ReplayFaintTiming.ZeroHp -> knockout.sourceArticleIds.mapNotNull(replayArticlesById::get)
                .filter { row ->
                    val bar = row.payload as? ArchivedActiveHpBarMeasured
                    bar?.side == knockout.side && bar.filledFraction > 0f && row.monotonicTimeNanos!! < by
                }.maxByOrNull { it.monotonicTimeNanos!! }
                ?.let { ReplayTimeBound(it.monotonicTimeNanos!!, it.articleId) }
            else -> return null
        }
        val from = maxOf(after?.atNanos ?: knockout.appearanceAtNanos, knockout.appearanceAtNanos)
        if (from > by || actionArticles.any { it.monotonicTimeNanos!! in from..by && isReplayConnectionInterruption(it) }) {
            return null
        }
        val attacker = oppositeSide(knockout.side)
        val appearance = appearanceAt(attacker, from)
        val owner = identityTrackFor(attacker).stableObservation(from, by) ?: return null
        if (presentedKnockouts.any { it.side == attacker && it.appearanceAtNanos == appearance &&
                it.presentationAtNanos <= by }) return null

        val sources = knockout.sourceArticleIds + listOfNotNull(after?.articleId, owner.articleId, lastCount.articleId) +
            owner.evidenceArticleIds
        return ReplayLastWitnessedAttack(by, owner.speciesName, null, false, sources.distinct(),
            ownerOnly = true, attackerAppearanceAtNanos = appearance)
    }

    private fun lastWitnessedAttack(
        victim: String, fromEvidence: Long, by: Long, recipientAppearance: Long?,
    ): ReplayLastWitnessedAttack? {
        val winner = oppositeSide(victim)
        fun sameRecipient(at: Long) = recipientAppearance == null || appearanceAt(victim, at) == recipientAppearance
        val interruption = actionArticles.lastOrNull { it.monotonicTimeNanos!! <= by && isReplayConnectionInterruption(it) }
            ?.monotonicTimeNanos ?: Long.MIN_VALUE
        val from = maxOf(fromEvidence, interruption)
        if (from > by) return null
        val localSurvivalAt by lazy {
            actionArticles.asReversed().asSequence()
                .dropWhile { it.monotonicTimeNanos!! > by }
                .takeWhile { it.monotonicTimeNanos!! >= from }
                .filter { (it.payload as? ArchivedActiveHpBarDamageTickMeasured)?.damagedSide == victim }
                .firstNotNullOfOrNull { hpEvidence.corroboratedPostHitSurvivalAt(it, by, ::sameRecipient) }
        }
        // Judge survival after reception. A red sliver during a move's windup
        // can still be the HP that the hit goes on to remove.
        fun survived(receipt: Long) = recipientAppearance != null && receipt < by &&
            sameRecipient(receipt) && ((localSurvivalAt ?: Long.MIN_VALUE) > receipt ||
                finishingEvidence.hasLivingHpAfter(victim, recipientAppearance, receipt + 1, by))
        val origin = battleArchive.articles.filter { it.matchId == archive.matchId }
            .groupBy { it.articleId }.mapNotNull { (id, copies) -> copies.distinct().singleOrNull()?.let { id to it } }.toMap()
        val candidates = origin.values.mapNotNull { row ->
            val p = row.payload as? ArchivedFastMoveUseObserved ?: return@mapNotNull null
            val at = row.monotonicTimeNanos ?: return@mapNotNull null
            val performer = p.attackerSpeciesName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (p.attackingSide != winner || p.damagedSide != victim || at !in from..by ||
                !sameRecipient(at) ||
                fastMoveChargeWindows.any { at in it }) return@mapNotNull null
            val active = combatantFor(winner, at) ?: return@mapNotNull null
            if (normalizeSpeciesName(active.speciesName) != normalizeSpeciesName(performer)) return@mapNotNull null
            val receipt = if ("HP_DAMAGE_TICK" in p.evidenceKinds) {
                (row.predecessorIds + row.evidenceReferences.orEmpty()).mapNotNull(origin::get)
                    .filter { source ->
                        val tick = source.payload as? ArchivedActiveHpBarDamageTickMeasured ?: return@filter false
                        val time = source.monotonicTimeNanos ?: return@filter false
                        tick.damagedSide == victim && time in at..by && sameRecipient(time) &&
                            appearanceAt(winner, time) == appearanceAt(winner, at)
                    }.maxByOrNull { it.monotonicTimeNanos!! }
            } else null
            if (survived(receipt?.monotonicTimeNanos ?: at)) return@mapNotNull null
            ReplayLastWitnessedAttack(at, active.speciesName, identifiedMoveFor(winner, at), false, listOf(row.articleId))
        } + finishingChargeCandidates.mapNotNull { charge ->
            val at = charge.sourceAtNanos
            if (charge.side != winner || !charge.completed || !charge.uniquelyOwned || charge.confirmedBlocked ||
                at !in from..by || !sameRecipient(at) ||
                appearanceAt(winner, charge.preparationAtNanos) != appearanceAt(winner, at) ||
                survived(charge.impactAtNanos)) return@mapNotNull null
            val evidence = charge.articleIds.filter { it in origin }.sorted().takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val active = combatantFor(winner, at) ?: return@mapNotNull null
            ReplayLastWitnessedAttack(at, active.speciesName, charge.moveName, true, evidence)
        }
        return ReplayLastWitnessedAttack.latest(candidates)
    }

    private fun faintMarker(
        knockout: ReplayKnockout?, link: ReplayFinishingAttribution?, marker: ReplayEventMarker,
    ): ReplayEventMarker {
        val timing = finishingEvidence.faintTiming(knockout, link)
        val at = when (timing) {
            is ReplayFaintTiming.Cry -> timing.onset.atNanos
            is ReplayFaintTiming.Window -> {
                // At the replacement frame the incoming sprite already owns the screen.
                // Seek within the displayed window while the outgoing appearance is visible.
                val replacement = knockout?.replacementAtNanos
                if (replacement != null && timing.by.atNanos >= replacement)
                    maxOf(knockout.presentationAtNanos, link?.landingAtNanos ?: Long.MIN_VALUE,
                        timing.after?.atNanos?.plus(1) ?: Long.MIN_VALUE)
                        .coerceAtMost(replacement - 1)
                else timing.by.atNanos
            }
            else -> knockout?.presentationAtNanos ?: marker.atNanos
        }
        val seekAt = if (link is ReplayFinishingChargeAssociation && link.basis == MatchEndAttackCredit.BASIS &&
            link.landingAtNanos > link.faintSourceAtNanos) maxOf(at, link.landingAtNanos) else at
        return marker.copy(atNanos = seekAt, faintTiming = timing, sourceArticleIds = when (timing) {
            is ReplayFaintTiming.Cry -> (marker.sourceArticleIds + timing.onset.articleId).distinct()
            is ReplayFaintTiming.Window -> (marker.sourceArticleIds + listOfNotNull(timing.after?.articleId, timing.by.articleId)).distinct()
            else -> marker.sourceArticleIds
        })
    }

    private fun identityTrackFor(side: String) = if (side == "PLAYER") playerIdentityTrack else opponentIdentityTrack

    private val energyTrack = ReplayEnergyTrack(actionArticles.filter {
        it.payload !is ArchivedFastMoveEnergyDerived || playerTeamConfiguration.acceptsDerivedEvidence(it)
    }, ::combatantFor, fastMoveCycles) { side, at -> identityTrackFor(side).uncertain(at) }
    private val allowHistoricalHp: (ArchivedRealityArticle) -> Boolean = { article ->
        article.monotonicTimeNanos?.let { at -> fastMoveChargeWindows.none { at in it } } == true
    }
    private val hpDisplayCuts by lazy {
        val end = matchEndNanos ?: recordingEndNanos
        java.util.TreeSet<Long>().apply {
            addAll(playerIdentityTrack.hpAppearancesAt(end).map { it.start })
            addAll(opponentIdentityTrack.hpAppearancesAt(end).map { it.start })
            addAll(fastMoveCountCuts)
            addAll(presentedKnockouts.map { it.presentationAtNanos })
            addAll(finishingAttributions.map { it.landingAtNanos })
            addAll(fastMoveChargeWindows.map { it.first })
            addAll(chargeTransitions.speculativeQteWindows(supportedPresentationCycles).map { it.first })
            addAll(recordedChargedMoveUses.map { it.preparationAtNanos })
            addAll(actionArticles.filter(::isReplayConnectionInterruption).mapNotNull { it.monotonicTimeNanos })
            add(end)
        }
    }
    private fun hpTrack(side: String) =
        ReplayHpTrack(replayArticles, side, hpEvidence, presentedFastCycles, allowHistoricalHp,
            sameAppearance = { from, until ->
                combatantFor(side, from) != null && appearanceAt(side, from) == appearanceAt(side, until)
            }, pendingIncomingCycles = pendingFastMoves.map { it.cycle },
            sameAttackerAppearance = { from, until ->
                val attacker = oppositeSide(side)
                combatantFor(attacker, from) != null && appearanceAt(attacker, from) == appearanceAt(attacker, until)
            }, pendingRestorationArticles = timedArticles,
            pendingTrailReviews = checkedVideoReview?.pendingHpTrails.orEmpty(),
            pendingTrailReviewToSource = { pts ->
                checkedVideoReview?.let { review -> matchStartNanos?.let { review.visualTime(it, reviewedVideoClock)(pts) } }
            }, pendingTrailRecipientMatches = { name, at -> combatantFor(side, at)?.speciesName.equals(name, true) },
            sameBattlefieldAppearances = { from, until ->
                listOf("PLAYER", "OPPONENT").all { owner ->
                    combatantFor(owner, from) != null && appearanceAt(owner, from) == appearanceAt(owner, until)
                }
            },
        ) { from, until ->
            hpDisplayCuts.higher(from)?.let { it > until } != false
        }

    private val playerHpTrack by lazy { hpTrack("PLAYER") }
    private val opponentHpTrack by lazy { hpTrack("OPPONENT") }
    private val replayHapticEvents = buildList {
        addAll(replayQteMilestones.filter { it.hapticSupported }
            .map { ReplayHapticEvent(it.atNanos, pulseCount = 1) })
        actionArticles.forEach { article ->
            val vibration = article.payload as? ArchivedChargeMoveQteVibrationPatternInferred
                ?: return@forEach
            if (replayQteMilestonesByPatternId.containsKey(article.articleId)) return@forEach
            // Older archives may contain only the accepted aggregate pattern,
            // without predecessor links to its physical pulses.
            val hapticAt = article.monotonicTimeNanos ?: return@forEach
            if (matchEndNanos != null && hapticAt + vibration.windowNanos >= matchEndNanos) return@forEach
            val corroborated = actionArticles.any { support ->
                val supportAt = support.monotonicTimeNanos ?: return@any false
                abs(supportAt - hapticAt) <= CHARGE_MOVE_SEQUENCE_MERGE_NANOS &&
                    (support.payload is ArchivedGetReadyWitnessed ||
                        support.payload is ArchivedChargeMoveUsedAnnounced ||
                        support.payload is ArchivedChargedMoveEnergySpent)
            }
            if (corroborated) {
                add(ReplayHapticEvent(hapticAt, pulseCount = vibration.pulseCount.coerceAtLeast(1)))
            }
        }
    }.distinctBy { "${it.atNanos}:${it.pulseCount}" }.sortedBy { it.atNanos }

    fun crossedArticleBoundary(fromNanos: Long, toNanos: Long): Boolean {
        if (fromNanos == toNanos) return false
        val lower = minOf(fromNanos, toNanos)
        val upper = maxOf(fromNanos, toNanos)
        return replayArticles.any { it.monotonicTimeNanos!! > lower && it.monotonicTimeNanos!! <= upper }
    }

    /** Haptic testimony crossed during forward playback. Scrubbing stays silent. */
    /** Presentation-only sounds share the animation schedule; unknown names stay silent. */
    val attackSoundEvents: List<ReplayAttackSoundEvent> by lazy {
        (fastMovePlaybackCycles.mapNotNull { cycle ->
            val name = cycle.witness.moveName ?: return@mapNotNull null
            if (!canPerformReplayAction(cycle.witness.side, cycle.startedAtNanos, cycle.startedAtNanos)) return@mapNotNull null
            ReplayAttackSoundEvent(cycle.startedAtNanos, name, false, cycle.witness.side,
                finishingFastMove(cycle), cycle.witness.evidenceKinds, cycle.impactAtNanos)
        } + recordedChargedMoveUses.mapNotNull { recorded ->
            val use = withArchivedContact(recorded, chargePresentation(recorded))
            val name = use.moveName ?: return@mapNotNull null
            if (use.animationAtNanos > (combatEndNanos ?: Long.MAX_VALUE)) return@mapNotNull null
            if (!use.isCompleted || !canPerformReplayAction(use.side, use.preparationAtNanos, use.animationAtNanos)) return@mapNotNull null
            ReplayAttackSoundEvent(use.animationAtNanos, name, true, use.side)
        }).sortedBy { it.atNanos }
    }

    private val savedConcession by lazy {
        checkedVideoReview?.let { ReviewedQteConcession.resolve(archive, it) }?.let { return@lazy it }
        if (likelyConcessionContradicted) return@lazy null
        MatchEndConcession.saved(archive)?.takeUnless { decision ->
            replayArticles.any { row ->
                val basis = (row.payload as? ArchivedActivePokemonFaintedWitnessed)?.basis
                row.matchId == archive.matchId && row.monotonicTimeNanos in decision.firstLivingHpAtNanos..decision.resultAtNanos &&
                    (basis == ReplayVideoReview.DEPARTURE_BASIS || isRevisableVisualFaint(basis))
            }
        }
    }

    private val savedConcessionMarker by lazy {
        val decision = savedConcession ?: return@lazy null
        val outcome = if (decision.result == "WIN") "Win" else "Loss"
        val active = combatantFor(decision.concedingSide, decision.lastLivingHpAtNanos)?.displayName
        val subject = active?.let { " · $it on field" }.orEmpty()
        val label = if (decision.reviewedQte) "$outcome by concession$subject" else "$outcome by likely concession$subject"
        val explanation = when {
            decision.reviewedQte && checkedVideoReview?.qteBlackout != null ->
                "Reviewed video: QTE targets remained on screen through the blackout before any release or finishing hit."
            decision.reviewedQte ->
                "Reviewed video: the camera cut to the living opponent and back during the same QTE, before any finishing hit."
            else -> "Both Pokémon still had HP when the field went dark. The recorded result followed."
        }
        ReplayEventMarker("inferred-concession:${decision.atNanos}", ReplayEventMarkerKind.CONCESSION,
            decision.resultAtNanos, decision.concedingSide, label,
            sourceAtNanos = decision.atNanos, sourceArticleIds = decision.sourceArticleIds,
            inferenceExplanation = explanation)
    }

    private val playerConcession by lazy {
        if (savedConcession != null) return@lazy null
        matchResult?.let { result ->
            ReplayPlayerConcession.resolve(actionArticles, timedArticles, result, endingDarkCropIds, hpEvidence)
                ?.let concession@{ marker ->
                    val present = combatantFor("PLAYER", marker.sourceAtNanos) ?: return@concession marker
                    marker.copy(label = "Loss by concession · ${present.displayName} on field · Inferred")
                }
        }
    }

    private val withdrawnFaintCredits by lazy {
        finishingCreditRows.map { it.payload as ArchivedFinishingHitCredited }
            .associateBy { it.faintArticleId }.filterValues { !it.valid }.keys
    }
    private val recordedFaintOwners by lazy {
        ReplayRecordedFinishingCredits.readOwners(archive, finishingCreditRows)
    }

    /** Seek destinations reuse the same completed-archive projections as the battlefield. */
    val eventMarkers: List<ReplayEventMarker> by lazy {
        buildList<ReplayEventMarker> {
            playerConcession?.let(::add)
            savedConcessionMarker?.let(::add)
            val goAt = reviewedCountdown?.goAtNanos ?: matchStartNanos ?: countdown?.takeUnless {
                it.timingBasis == ReplayCountdownTiming.PRESENTATION_ONLY
            }?.goAtNanos
            goAt?.let { at ->
                val recordedStart = replayArticles.firstOrNull { it.payload is ArchivedMatchStarted }
                val observedGo = countdown?.observations.orEmpty().filter { it.glyph == "GO" && it.atNanos == at }
                val sourceStart = recordedStart?.monotonicTimeNanos ?: at
                add(ReplayEventMarker("match-start:$sourceStart", ReplayEventMarkerKind.MATCH_START, at, null,
                    when {
                        reviewedCountdown != null -> "Match start · reviewed GO"
                        observedGo.isNotEmpty() -> "Match start · GO"
                        recordedStart?.sourceId == com.example.overdex.battle.inference.BattleStartEvidence.SOURCE -> "Match start · first battle evidence"
                        recordedStart != null -> "Match start"
                        else -> "Match start · estimated boundary"
                    },
                    sourceAtNanos = sourceStart,
                    sourceArticleIds = reviewedCountdown?.evidenceArticleIds
                        ?: if (recordedStart != null) (recordedStart.predecessorIds + recordedStart.articleId) + observedGo.map { it.articleId }
                        else countdown?.evidenceArticleIds.orEmpty()))
            }
            recordedChargedMoveUses.forEach { recorded ->
                val use = chargePresentation(recorded)
                if (!use.isCompleted || use.animationAtNanos > (combatEndNanos ?: Long.MAX_VALUE) ||
                    !canPerformReplayAction(use.side, use.preparationAtNanos, use.animationAtNanos)) return@forEach
                val association = finishingCharge(use)
                val defense = chargedDefense[recorded]
                val blockIds = defense?.sourceArticleIds.orEmpty()
                add(ReplayEventMarker("charge:${use.side}:${use.sourceAtNanos}:${use.articleIds.sorted().joinToString()}",
                    ReplayEventMarkerKind.CHARGED_MOVE, use.animationAtNanos,
                    use.side.takeIf { it.isBattleSide() }, "Charged move · ${use.moveName ?: "name unknown"}" +
                        (if ("RECONSTRUCTED_FROM_ORIGINAL_AUDIO_FRAGMENTS" in use.evidenceKinds) " · audio reconstruction" else "") +
                        if (association != null) " · KO" else "",
                    sourceAtNanos = use.sourceAtNanos,
                    sourceArticleIds = association?.evidenceArticleIds ?: (use.articleIds.sorted() + blockIds).distinct(),
                    finishingAttribution = association,
                    inferenceExplanation = (listOfNotNull(pairedChargeBannerFor(recorded, use)?.let { banner ->
                        ("Visual release timing estimated from the paired recording. " +
                            "Peer banner at %.3f s after GO. Alignment residual %.3f s.").format(java.util.Locale.ROOT,
                            banner.sourceOffsetNanos / 1e9, banner.alignmentResidualNanos / 1e9)
                    }) + defense?.let {
                        listOfNotNull(
                            describeBlock(recorded).takeIf { _ -> it.blockAt != null },
                            "Protect Shield visible in saved footage.".takeIf { _ -> it.panelAt != null },
                            "Shield spend confirmed by a count decrease.".takeIf { _ -> it.spendAt != null },
                            "Shield animation reconstructed from the count change.".takeIf { _ -> it.spendAt != null && it.panelAt == null },
                            "Shield spend not confirmed for this attack.".takeIf { _ -> it.spendAt == null },
                        )
                    }.orEmpty()).joinToString(" ").takeIf { it.isNotBlank() }))
            }
            addAll(ReplayEventMarkers.fastMoves(fastMovePlaybackCycles) { side, at -> combatantFor(side, at)?.displayName }.map { marker ->
                val link = finishingFastMoveAssociations.singleOrNull {
                    it.attackingSide == marker.side && it.impactAtNanos == marker.atNanos &&
                        marker.sourceArticleIds.any(it.moveArticleIds::contains)
                }
                if (link == null) marker else marker.copy(
                    label = marker.label + if (link.basis in setOf(ReplayMissingTickFinish.BASIS, MatchEndAttackCredit.BASIS)) " · inferred KO" else " · KO",
                    inferenceExplanation = if (link.basis == ReplayMissingTickFinish.BASIS)
                        "Landing inferred from the preceding hits, the remaining HP changing color, and the recipient’s faint cry."
                        else if (link.basis == MatchEndAttackCredit.BASIS) "KO credited to the winning Pokémon’s last recorded attack against this opponent."
                        else marker.inferenceExplanation,
                    sourceAtNanos = if (link.basis == ReplaySliverExchange.BASIS) link.moveSourceAtNanos else marker.sourceAtNanos,
                    sourceArticleIds = link.evidenceArticleIds, finishingAttribution = link)
            })
            presentedKnockouts.forEach { knockout ->
                val association = finishingAttributions.singleOrNull { it.recipientSide == knockout.side &&
                    it.recipientAppearanceAtNanos == knockout.appearanceAtNanos }
                val contested = finishingSelection.rejections.any { rejection ->
                    rejection.reason == ReplayFinalKoWindow.CONFLICT &&
                        rejection.candidate.recipientSide == knockout.side &&
                        rejection.candidate.recipientAppearanceAtNanos == knockout.appearanceAtNanos
                }
                val guess = if (association == null && !contested && !creditPublicationPending && playerConcession == null)
                    finishingEvidence.countChargeGuess(knockout) else null
                val fallback = if (association == null && !contested && !creditPublicationPending &&
                    knockout.basis !in setOf(ReplayBurstFaint.BASIS, ReplayBurstFaint.LAST_BURST)) {
                    knockout.sourceArticleIds.mapNotNull(recordedFaintOwners::get).distinct().singleOrNull()
                        ?: lastWitnessedAttack(knockout) ?: recoveredDepartureOwner(knockout)
                } else null
                add(faintMarker(knockout, association, ReplayEventMarker("faint:${knockout.side}:${knockout.appearanceAtNanos}",
                    ReplayEventMarkerKind.FAINT, knockout.recordedAtNanos, knockout.side, "Faint · ${BattleSpeciesDisplay.name(knockout.speciesName)}" +
                        (association?.let { " · ${it.creditLabel()}" } ?: fallback?.let { " · ${it.label}" + if (it.ownerOnly) "" else " · last witnessed" } ?: "") +
                        (if (knockout.basis in setOf(ReplaySliverExchange.DEPARTURE, ReplayChargeDeparture.BASIS,
                            ReplayFinishingEvidence.REPEAT_CHARGE, ReplayBurstFaint.BASIS, ReplayBurstFaint.LAST_BURST, ReplayRetainedDeparture.BASIS)) " · inferred" else "") +
                        (if (knockout.basis in setOf(ReplayBurstFaint.BASIS, ReplayBurstFaint.LAST_BURST) && association == null) " · finishing move unknown" else ""),
                    sourceAtNanos = association?.faintSourceAtNanos ?: knockout.recordedAtNanos,
                    sourceArticleIds = association?.evidenceArticleIds
                        ?: (knockout.sourceArticleIds + fallback?.sourceArticleIds.orEmpty()).distinct(),
                    finishingAttribution = association,
                    lastWitnessedAttack = fallback,
                    bestGuess = guess,
                    lifecycleAnnouncement = "${BattleSpeciesDisplay.name(knockout.speciesName)} fainted!")))
            }
            finishingFastMoveAssociations.filter { (it.basis in ReplayLastOpponentFastFinish.bases || it.basis == ReplayMissingTickFinish.BASIS) &&
                presentedKnockouts.none { ko -> ko.side == it.recipientSide && ko.appearanceAtNanos == it.recipientAppearanceAtNanos }
            }.forEach { link ->
                add(faintMarker(null, link, ReplayEventMarker("recovered-faint:${link.recipientSide}:${link.recipientAppearanceAtNanos}",
                    ReplayEventMarkerKind.FAINT, link.faintSourceAtNanos, link.recipientSide,
                    "Faint · ${link.recipientSpeciesName} · ${link.creditLabel()} · inferred",
                    sourceAtNanos = link.faintSourceAtNanos, sourceArticleIds = link.evidenceArticleIds, finishingAttribution = link,
                    lifecycleAnnouncement = "${BattleSpeciesDisplay.name(link.recipientSpeciesName)} fainted!")))
            }
            finishingChargeAssociations.filter { it.basis in setOf(ReplayFinishingEvidence.INCOMING_WHOLE_CRY, ReplayFinishingEvidence.INCOMING_CRY, ReplayTerminalAudioAssociation.BASIS, ReplayTerminalAudioAssociation.ANNOUNCED, ReplayTerminalAudioAssociation.ANNOUNCED_PARTIAL, ReplayImpactFinish.BASIS, ReplaySoundMatchedBanner.BASIS) &&
                presentedKnockouts.none { ko -> ko.side == it.recipientSide && ko.appearanceAtNanos == it.recipientAppearanceAtNanos }
            }.forEach { link ->
                add(faintMarker(null, link, ReplayEventMarker("recovered-faint:${link.recipientSide}:${link.recipientAppearanceAtNanos}",
                    ReplayEventMarkerKind.FAINT, link.faintSourceAtNanos, link.recipientSide,
                    "Faint · ${BattleSpeciesDisplay.name(link.recipientSpeciesName)} · ${link.creditLabel()}" +
                        if (link.basis == ReplayTerminalAudioAssociation.BASIS) " · audio reconstruction" else "",
                    sourceAtNanos = link.faintSourceAtNanos, sourceArticleIds = link.evidenceArticleIds,
                    finishingAttribution = link,
                    lifecycleAnnouncement = "${BattleSpeciesDisplay.name(link.recipientSpeciesName)} fainted!")))
            }
            addAll(ReplayUnnamedOpponentFaints.markers(battleArchive, this).map { marker ->
                // An unnamed zero-HP marker already proves this was the last
                // opponent slot, and cites its one-ball reading first.
                if (creditPublicationPending) return@map marker
                val zero = marker.faintTiming as? ReplayFaintTiming.ZeroHp ?: return@map marker
                val one = replayArticlesById[marker.sourceArticleIds.firstOrNull()]?.monotonicTimeNanos
                    ?: return@map marker
                val fallback = lastWitnessedAttack("OPPONENT", one, zero.frame.atNanos, null) ?: return@map marker
                marker.copy(label = "${marker.label} · ${fallback.label} · last witnessed",
                    lastWitnessedAttack = fallback)
            })
            val cryTimedFaints = filter { it.kind == ReplayEventMarkerKind.FAINT && it.faintTiming is ReplayFaintTiming.Cry }
            audioRecovery.partialCryCandidates.forEach { cry ->
                val player = combatantFor("PLAYER", cry.estimatedOnsetNanos)
                val opponent = combatantFor("OPPONENT", cry.estimatedOnsetNanos)
                val side = ReplayEventMarkers.crySide(cry.speciesId, player?.speciesId, opponent?.speciesId)
                val actor = listOfNotNull(player, opponent).firstOrNull { it.speciesId == cry.speciesId }
                val label = actor?.displayName ?: "#${cry.speciesId}"
                val supportsFaint = side != null && (sliverDepartures.any { it.cry == cry } ||
                    finishingChargeAssociations.any { link ->
                        link.recipientSide == side &&
                            appearanceAt(side, cry.estimatedOnsetNanos) == link.recipientAppearanceAtNanos &&
                            when (link.basis) {
                                ReplayTerminalAudioAssociation.ANNOUNCED_PARTIAL, ReplaySoundMatchedBanner.BASIS ->
                                    cry.fragments.any { it.articleId in link.faintArticleIds }
                                ReplayFinishingEvidence.INCOMING_WHOLE_CRY, ReplayTerminalAudioAssociation.ANNOUNCED ->
                                    audioRecovery.terminalWholeCries.any { whole ->
                                        whole.estimatedOnsetNanos == link.faintSourceAtNanos &&
                                            whole.fragments.any { it.articleId in link.faintArticleIds } &&
                                            ReplayEventMarkers.sameCryOccurrence(cry, whole)
                                    }
                                else -> false
                            }
                    })
                val sameFaint = if (supportsFaint) cryTimedFaints.singleOrNull { marker ->
                    val sliver = sliverDepartures.any {
                        it.cry == cry && it.faint.side == side && it.bound.atNanos == marker.atNanos &&
                            cry.fragments.any { part -> part.articleId in marker.sourceArticleIds }
                    }
                    marker.side == side && (sliver || audioRecovery.terminalWholeCries.any { whole ->
                        whole.estimatedOnsetNanos == marker.atNanos &&
                            whole.fragments.any { it.articleId in marker.sourceArticleIds } &&
                            ReplayEventMarkers.sameCryOccurrence(cry, whole)
                    })
                } else null
                val handoffAudioIds = terminalFaintProjection.handoffDepartureAudioIds
                val handoffFaint = if (side == "PLAYER" && handoffAudioIds.isNotEmpty())
                    cryTimedFaints.singleOrNull { marker -> marker.side == side &&
                        audioRecovery.cries.any { whole ->
                            whole.fragments.any { it.estimatedOnsetNanos == marker.atNanos &&
                                it.articleId in handoffAudioIds && it.articleId in marker.sourceArticleIds } &&
                                ReplayEventMarkers.sameCryOccurrence(cry, whole)
                        } } else null
                val recordedFaint = if (side == null) null else cryTimedFaints.singleOrNull { marker ->
                    val onset = (marker.faintTiming as ReplayFaintTiming.Cry).onset
                    val localized = replayArticlesById[onset.articleId]
                    marker.side == side && localized != null && ReplayEventMarkers.sameCryOccurrence(cry, localized)
                }
                val corroboratedFaint = sameFaint ?: handoffFaint ?: recordedFaint
                val purpose = if (supportsFaint || corroboratedFaint != null) "supports faint" else "purpose unknown"
                add(ReplayEventMarker("partial-cry:${cry.speciesId}:${cry.estimatedOnsetNanos}",
                    ReplayEventMarkerKind.POSSIBLE_CRY, cry.estimatedOnsetNanos, side,
                    "Possible cry · $label · $purpose", sourceAtNanos = cry.fragments.minOf { it.captureAtNanos },
                    sourceArticleIds = cry.fragments.map { it.articleId }.distinct(), corroboratedFaintId = corroboratedFaint?.id))
            }
            addAll(ReplayEventMarkers.activeChanges(mapOf("PLAYER" to playerIdentityTrack.appearances(),
                "OPPONENT" to opponentIdentityTrack.appearances()), knockoutTrack.knockouts, replayArticlesById))
            addAll(statChanges.eventMarkers)
            addAll(ReplayEventMarkers.shields(actionArticles))
        }.filter { matchEndNanos == null || it.atNanos <= matchEndNanos || it.kind == ReplayEventMarkerKind.FAINT }
            .distinctBy { it.id }
            .sortedWith(compareBy<ReplayEventMarker> { it.atNanos }.thenBy { it.kind.ordinal }
                .thenBy { it.side.orEmpty() }.thenBy { it.id })
    }

    private val lifecycleAnnouncements by lazy {
        val lifecycle = eventMarkers.filter { it.lifecycleAnnouncement != null }
        val claimed = lifecycle.filter { it.kind == ReplayEventMarkerKind.ACTIVE_CHANGE }
            .flatMapTo(hashSetOf()) { it.sourceArticleIds }
        val recordedEntries = replayArticles.mapNotNull { article ->
            val entry = article.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@mapNotNull null
            val at = article.monotonicTimeNanos ?: return@mapNotNull null
            if (article.sourceId != "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" || article.articleId in claimed ||
                (matchEndNanos != null && at > matchEndNanos)
            ) return@mapNotNull null
            ReplayLifecycleCue(at, entry.side, "Go, ${BattleSpeciesDisplay.name(entry.speciesName)}!")
        }
        val reconstructedOpening = listOf(playerIdentityTrack, opponentIdentityTrack).mapNotNull { track ->
            val lead = track.appearances().firstOrNull() ?: return@mapNotNull null
            val article = lead.articleId?.let(replayArticlesById::get) ?: return@mapNotNull null
            val text = (article.payload as? ArchivedRawText)?.value ?: return@mapNotNull null
            val at = article.monotonicTimeNanos ?: return@mapNotNull null
            if (article.sourceId != "ANNOUNCEMENT_WITNESS" || !ENTRY_PATTERN.matches(text.trim()) ||
                (matchEndNanos != null && at > matchEndNanos)
            ) return@mapNotNull null
            ReplayLifecycleCue(at, lead.side, "Go, ${BattleSpeciesDisplay.name(lead.speciesName)}!")
        }
        (recordedEntries + reconstructedOpening + lifecycle.map {
            ReplayLifecycleCue(it.atNanos, it.side, requireNotNull(it.lifecycleAnnouncement))
        }).sortedBy { it.atNanos }
    }

    private fun lifecycleAnnouncementAt(cursor: Long): String? {
        val cues = lifecycleAnnouncements
        var low = 0
        var high = cues.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (cues[middle].atNanos <= cursor) low = middle + 1 else high = middle
        }
        // One current moment per side. If a faint and send-in share a frame,
        // retain both; a later send-in otherwise replaces the outgoing caption.
        return cues.subList(0, low).asReversed()
            .takeWhile { cursor - it.atNanos < 2_500_000_000L }
            .groupBy { it.side }
            .values.flatMap { side -> side.takeWhile { it.atNanos == side.first().atNanos }.asReversed() }
            .map { it.text }.distinct()
            .joinToString("\n").ifEmpty { null }
    }

    fun hapticEventsBetween(fromExclusiveNanos: Long, toInclusiveNanos: Long): List<ReplayHapticEvent> {
        if (toInclusiveNanos <= fromExclusiveNanos) return emptyList()
        return replayHapticEvents.filter { event ->
            event.atNanos > fromExclusiveNanos && event.atNanos <= toInclusiveNanos
        }
    }

    /**
     * A metadata-only estimate. This never opens Replay or runs its media readers.
     * No result means no terminal snapshot, even if the recording has a last frame.
     */
    internal fun historyFinish(): MatchHistoryFinish? {
        val result = (matchResult?.payload as? ArchivedMatchEnded)?.result
        if (result !in setOf("WIN", "LOSS", "DRAW")) return null
        val end = matchEndNanos ?: return null
        val start = matchStartNanos ?: battlePresentationStartNanos
        if (end <= start) return null
        val playerEnd = playerResourceTrack.stateAt(end)
        val opponentEnd = opponentResourceTrack.stateAt(end)
        val playerShieldReads = actionArticles.mapNotNull { article ->
            (article.payload as? com.example.overdex.battle.archive.ArchivedPlayerShieldCountMeasured)
                ?.takeIf { it.visibleCount in 0..2 }
                ?.let { article.monotonicTimeNanos!! to it.visibleCount }
        }
        val settledShields = playerEnd.shields?.takeIf { count ->
            val last = playerShieldReads.lastOrNull()
            last != null && last.second == count && (count == 0 || actionArticles.none {
                it.monotonicTimeNanos!! > last.first && (it.payload is ArchivedAttackIncoming ||
                    (it.payload as? ArchivedChargedMoveEnergySpent)?.side == "OPPONENT")
            })
        }
        fun side(side: String, resources: ReplayTeamResources): MatchHistoryFinishSide {
            val identities = identityTrackFor(side)
            val track = if (side == "PLAYER") playerHpTrack else opponentHpTrack
            val faints = presentedKnockouts.filter { it.side == side && it.recordedAtNanos in start..end }
            fun key(name: String) = name.uppercase(java.util.Locale.ROOT).filter(Char::isLetterOrDigit)
            val lost = faints.mapTo(hashSetOf()) { key(it.speciesName) }
            val appearances = identities.appearances().filter { it.atNanos <= end }
            // A visibly counted ball can outlast a supported last-Pokémon departure.
            // Reconcile only when three distinct losses are linked, not just because of a win.
            val remaining = if (lost.size == 3) 0 else resources.pokeBalls
            val current = identities.combatantAt(end)
            val benchHp = if (side != "PLAYER") emptyMap() else actionArticles
                .mapNotNull { article ->
                    (article.payload as? ArchivedPlayerBenchHpMeasured)?.let { reading ->
                        key(reading.speciesName) to (article.monotonicTimeNanos!! to reading.filledFraction)
                    }
                }.toMap()
            val rosterIds = if (side != "PLAYER") emptyMap() else actionArticles
                .mapNotNull { it.payload as? ArchivedPlayerTeamRosterSlotWitnessed }
                .associate { key(it.speciesName) to it.speciesId }
            val roster = buildList<Triple<String, Int?, Long?>> {
                addAll(appearances.map { seen -> Triple(seen.speciesName, seen.speciesId, seen.atNanos) })
                if (side == "PLAYER") latestArchivedPlayerRoster(actionArticles, end).forEach { seen ->
                    if (none { key(it.first) == key(seen) }) add(Triple(seen, rosterIds[key(seen)], null))
                }
            }
            val survivors = if (remaining == 0) emptyList() else roster
                .groupBy { key(it.first) }.values.map { it.last() }
                .filterNot { key(it.first) in lost }.mapNotNull { (name, id, entrance) ->
                    val onField = current?.speciesName?.let(::key) == key(name)
                    val next = entrance?.let(identities::nextAppearanceAfter)
                    val at = if (onField) end else next?.minus(1)
                    val measured = at?.let {
                        track.stateAt(it, identities.hpAppearancesAt(it), false, start)
                    }
                    val losingSide = (side == "PLAYER" && result == "LOSS") || (side == "OPPONENT" && result == "WIN")
                    // A nonzero badge can persist on the last defeated Pokémon. A stale
                    // pre-hit bar cannot establish that the losing active survived.
                    if (losingSide && (current == null || onField && measured?.currentHpConfirmed != true)) return@mapNotNull null
                    val hp = measured?.takeIf { it.currentHpConfirmed }?.filledFraction
                        ?: benchHp[key(name)]?.takeIf { !onField && it.first >= (next ?: start) }?.second
                        ?: measured?.lastSeenFraction
                    MatchHistorySurvivor(name, id, hp?.takeIf { it.isFinite() && it > 0f && it <= 1f },
                        energyTrack.supportedStateAt(side, name, end))
                }
            return MatchHistoryFinishSide(remaining, resources.shields,
                survivors.takeIf { remaining != null && it.size == remaining }.orEmpty())
        }
        val earlyEmpty = settledShields == 0 &&
            playerResourceTrack.stateAt(start + (end - start) / 2).shields == 0
        val laterCharge = actionArticles.any { it.payload is ArchivedAttackIncoming &&
            (it.monotonicTimeNanos ?: 0L) > start + (end - start) / 2 }
        return MatchHistoryFinish(side("PLAYER", playerEnd.copy(shields = settledShields)), side("OPPONENT", opponentEnd),
            earlyEmpty && laterCharge)
    }

    private data class ReviewedPlayerSendIn(
        val interval: ReplaySendInVisualInterval,
        val incoming: ReplayCombatant,
        val confirmedAtNanos: Long,
    )

    private val playerSendIns by lazy {
        val review = checkedVideoReview ?: return@lazy emptyList()
        val start = matchStartNanos ?: return@lazy emptyList()
        review.sendIns.mapNotNull { sendIn ->
            val interval = review.sendInInterval(sendIn, start, reviewedVideoClock) ?: return@mapNotNull null
            val outgoing = combatantFor("PLAYER", interval.departureAtNanos)
            val handoff = playerIdentityTrack.nextAppearanceAfter(interval.departureAtNanos) ?: return@mapNotNull null
            val latest = if (sendIn.arrivalFrame == null) interval.spriteAtNanos else interval.settledAtNanos + 1_000_000_000L
            if (outgoing?.speciesId != interval.previousSpeciesId || handoff !in interval.clearAtNanos..latest)
                return@mapNotNull null
            val incoming = combatantFor("PLAYER", handoff)?.takeIf { it.speciesId == interval.speciesId }
                ?: return@mapNotNull null
            val stableUntil = maxOf(interval.settledAtNanos, handoff)
            val stable = playerIdentityTrack.stableObservation(maxOf(handoff, interval.spriteAtNanos), stableUntil)
            if (stable?.speciesId != interval.speciesId ||
                actionArticles.any { row -> row.monotonicTimeNanos in interval.departureAtNanos..stableUntil &&
                    (isReplayConnectionInterruption(row) || row.payload == ArchivedObservationRestartedByUser ||
                        row.payload == ArchivedObservationSessionStoppedByUser || row.payload == ArchivedScreenIgnoredByUser) })
                return@mapNotNull null
            ReviewedPlayerSendIn(interval, incoming, handoff)
        }
    }

    private val reviewedOpponentSwitches by lazy {
        val review = checkedVideoReview ?: return@lazy emptyList()
        resolveReviewedOpponentSwitches(archive, review, review.opponentSwitches, reviewedVideoClock).filter { switch ->
            val from = switch.interval.departureAtNanos
            val confirmation = switch.incoming.identityEstablishedAtNanos
            combatantFor("OPPONENT", from - 1)?.speciesId == switch.outgoing.speciesId &&
                combatantFor("OPPONENT", confirmation)?.speciesId == switch.incoming.speciesId &&
                opponentIdentityTrack.appearances().none { appearance ->
                    appearance.atNanos in from..confirmation &&
                        (appearance.speciesId != switch.incoming.speciesId || appearance.atNanos < switch.interval.clearAtNanos)
                }
        }
    }

    private val reviewedFaintVisuals by lazy {
        val review = checkedVideoReview ?: return@lazy emptyMap()
        val start = matchStartNanos ?: return@lazy emptyMap()
        val visualAt = review.visualTime(start, reviewedVideoClock)
        review.faintMotion.mapNotNull { motion ->
            val row = timedArticles.single { it.articleId == motion.faintArticleId && it.matchId == archive.matchId }
            val faint = row.payload as ArchivedActivePokemonFaintedWitnessed
            val interval = motion.interval { requireNotNull(visualAt(it)) }
            val knockout = playbackKnockouts.singleOrNull { ko ->
                ko.side == faint.side && ko.speciesName.equals(faint.speciesName, true) &&
                    (ko.replacementAtNanos == null || interval.clearedAtNanos < ko.replacementAtNanos) &&
                    (motion.faintArticleId in ko.sourceArticleIds || motion.emptyBarArticleId in ko.sourceArticleIds ||
                        ko.recordedAtNanos == row.monotonicTimeNanos) &&
                    ko.appearanceAtNanos == appearanceAt(faint.side, interval.startedAtNanos)
            } ?: return@mapNotNull null
            if (combatantFor(faint.side, interval.startedAtNanos)?.speciesId != faint.speciesId || actionArticles.any { event ->
                    event.monotonicTimeNanos in interval.startedAtNanos..interval.clearedAtNanos &&
                        (event.payload == ArchivedObservationSessionStoppedByUser || event.payload == ArchivedObservationRestartedByUser ||
                            event.payload == ArchivedScreenIgnoredByUser || isReplayConnectionInterruption(event))
                }) return@mapNotNull null
            (knockout.side to knockout.appearanceAtNanos) to interval
        }.groupBy({ it.first }, { it.second }).mapNotNull { (appearance, timing) ->
            timing.distinct().singleOrNull()?.let { appearance to it }
        }.toMap()
    }

    private fun faintVisualAt(side: String, cursor: Long): ReplayFaintVisualInterval? {
        val appearance = appearanceAt(side, cursor)
        return reviewedReceivingFinishFor(side, appearance)?.faint ?: reviewedFaintVisuals[side to appearance]
            ?: archivedChargeVisualAt(side, cursor)?.departureVisual
            ?: knockoutTrack.visualIntervalAt(side, cursor, appearance, playbackKnockouts)
    }

    private fun reviewedReceivingFinishFor(side: String, appearance: Long): ReplayReceivingFinishVisual? {
        if (side != "PLAYER") return null
        return reviewedReceivingCharges.entries.singleOrNull { (use, visual) ->
            visual.finish != null && appearanceAt(side, use.sourceAtNanos) == appearance
        }?.value?.finish
    }

    private val reviewedFastMoveIntervals by lazy {
        val review = checkedVideoReview ?: return@lazy emptyList()
        val start = matchStartNanos ?: return@lazy emptyList()
        review.fastMoveMotion.mapNotNull { motion ->
            val pending = pendingFastMoves.singleOrNull { motion.useArticleId in it.cycle.witness.articleIds }
            ReplayFastMoveVisual.resolve(motion, review.videoAtGoNanos, review.visualTime(start, reviewedVideoClock),
                fastMovePlaybackCycles,
                canBridgeBoundary = { cycle, from -> reviewedVideoClock != null &&
                    crossesPriorAppearanceFaint(cycle, from) },
            ) { side, species, from, through ->
                val phaseFits = if (pending != null) from < pending.cueAtNanos && pendingFastMoveContinuity(from, through, pending.cueAtNanos)
                    else fastMoveChargeWindows.none { it.first <= through && it.last >= from }
                identityTrackFor(side).stableObservation(from, through)?.speciesName.equals(species, true) &&
                    identityTrackFor(oppositeSide(side)).stableObservation(from, through) != null &&
                    through < (combatEndNanos ?: Long.MAX_VALUE) && phaseFits &&
                    presentedKnockouts.none { faint ->
                        faint.presentationAtNanos in from..through && faint.appearanceAtNanos == appearanceAt(faint.side, from)
                    } &&
                    actionArticles.none { it.monotonicTimeNanos in from..through && isReplayConnectionInterruption(it) }
            }
        }
    }

    private fun crossesPriorAppearanceFaint(cycle: ReplayFastMoveCycle, from: Long): Boolean {
        val boundary = cycle.witness.windowStartNanos
        if (!cycle.witness.archivedUseWithDamage || boundary - from !in 1..2 * REPLAY_TURN_NANOS) return false
        val faints = replayArticles.filter { it.monotonicTimeNanos in from..boundary &&
            it.payload is ArchivedActivePokemonFaintedWitnessed }
        return faints.any { it.monotonicTimeNanos == boundary } && faints.all { row ->
            val faint = row.payload as ArchivedActivePokemonFaintedWitnessed
            faint.basis == ReplayTeamLossProjection.BASIS &&
                presentedKnockouts.any { knockout ->
                    knockout.side == faint.side && knockout.speciesName.equals(faint.speciesName, true) &&
                        knockout.recordedAtNanos == row.monotonicTimeNanos && knockout.presentationAtNanos < from &&
                        knockout.replacementAtNanos?.let { it <= from } == true &&
                        row.evidenceReferences.orEmpty().any { it in knockout.sourceArticleIds }
                }
        }
    }

    private val reviewedFastMoveEffects by lazy {
        val review = checkedVideoReview ?: return@lazy emptyList()
        val start = matchStartNanos ?: return@lazy emptyList()
        review.fastMoveEffects.mapNotNull { effect ->
            effect.resolve(fastMovePlaybackCycles, review.visualTime(start, reviewedVideoClock)) { from, through ->
                val defendingSide = oppositeSide(effect.side)
                val switches = reviewedOpponentSwitches.filter {
                    through >= it.interval.departureAtNanos && from < it.incoming.identityEstablishedAtNanos
                }
                val recipientMatches = if (switches.isEmpty()) {
                    identityTrackFor(defendingSide).stableObservation(from, through)
                        ?.speciesName.equals(effect.recipient, true)
                } else {
                    switches.singleOrNull()?.let { switch ->
                        defendingSide == "OPPONENT" && from >= switch.interval.spriteAtNanos &&
                            through < switch.incoming.identityEstablishedAtNanos &&
                            switch.incoming.speciesName.equals(effect.recipient, true)
                    } == true
                }
                recipientMatches &&
                    identityTrackFor(effect.side).stableObservation(from, through)?.speciesName.equals(effect.attacker, true) &&
                    through < (combatEndNanos ?: Long.MAX_VALUE) &&
                    fastMoveChargeWindows.none { it.first <= through && it.last >= from } &&
                    presentedKnockouts.none { it.presentationAtNanos in from..through } &&
                    actionArticles.none { it.monotonicTimeNanos in from..through && isReplayConnectionInterruption(it) }
            }
        }
    }

    private val resultVisual by lazy {
        val start = matchStartNanos ?: return@lazy null
        checkedVideoReview?.let { review -> reviewedVideoClock?.let { review.resolveResult(archive, it, start) } }
            ?: matchResult?.let { ReplayArchivedResultVisual.resolve(archive, start, it) }
    }

    fun sceneAt(monotonicTimeNanos: Long): ReplayScene {
        val combatEnd = combatEndNanos ?: Long.MAX_VALUE
        val articles = replayArticles.takeWhile { it.monotonicTimeNanos!! <= monotonicTimeNanos }
        val actions = actionArticles.takeWhile { it.monotonicTimeNanos!! <= monotonicTimeNanos }
        val speciesNames = articles.mapNotNull { (it.payload as? ArchivedPokemonIdentified)?.species }.distinct()
        val candidateArticle = articles.lastOrNull { it.payload is ArchivedBattleCryCandidatesMeasured }
        val candidate = candidateArticle?.payload as? ArchivedBattleCryCandidatesMeasured
        val latest = articles.lastOrNull()
        val countdownFrame = if (reviewedCountdown != null) reviewedCountdown.frameAt(monotonicTimeNanos)
            else countdown?.frameAt(monotonicTimeNanos)
        // An unfinished attempt can still show its actual observations. Once a
        // completed sequence is reconstructed, raw repeats cannot restart it.
        val countdownGlyph = countdownFrame?.glyph ?: if (countdown != null || reviewedCountdown != null) null else articles.asReversed().firstNotNullOfOrNull { article ->
            val glyph = article.payload as? ArchivedCountdownGlyphWitnessed ?: return@firstNotNullOfOrNull null
            val observedAt = article.monotonicTimeNanos ?: return@firstNotNullOfOrNull null
            glyph.glyph.takeIf { monotonicTimeNanos - observedAt < COUNTDOWN_GLYPH_VISUAL_NANOS }
        }
        val qteMilestone = displayedReplayQteMilestones.lastOrNull { milestone ->
            monotonicTimeNanos < combatEnd &&
            monotonicTimeNanos - milestone.atNanos in 0 until QTE_MILESTONE_VISUAL_NANOS
        }
        // The prebuilt tracks choose the correct known identity interval.
        val player = playbackCombatant("PLAYER", monotonicTimeNanos)
        val opponent = playbackCombatant("OPPONENT", monotonicTimeNanos)
        val receivingCharge = reviewedReceivingCharges.entries.singleOrNull { (_, visual) ->
            monotonicTimeNanos in visual.activeFrames
        }
        val receivingFinish = receivingCharge?.value?.finish
        // A ranked cry candidate stays measurable evidence only. It cannot
        // create a replay combatant or sprite without an identity article.

        val playerGeneratedEnergy = actions.sumOf { article ->
            (article.payload as? ArchivedFastMoveEnergyDerived)
                ?.takeIf { it.side == "PLAYER" && !it.basis.contains(CHARGE_FILL_BASIS) }
                ?.totalEnergyGenerated ?: 0
        }
        val opponentGeneratedEnergy = actions.sumOf { article ->
            (article.payload as? ArchivedFastMoveEnergyDerived)
                ?.takeIf { it.side == "OPPONENT" && !it.basis.contains(CHARGE_FILL_BASIS) }
                ?.totalEnergyGenerated ?: 0
        }
        val playerSpentEnergy = actions.sumOf { article ->
            (article.payload as? ArchivedChargedMoveEnergySpent)
                ?.takeIf { it.side == "PLAYER" }
                ?.energyCost ?: 0
        }
        val opponentSpentEnergy = actions.sumOf { article ->
            (article.payload as? ArchivedChargedMoveEnergySpent)
                ?.takeIf { it.side == "OPPONENT" }
                ?.energyCost ?: 0
        }
        // The impact schedule drives both projectiles and recipient HP. Its source
        // IDs/times remain available; no original testimony is retimed or replaced.
        val fastMoveActions = fastMovePlaybackCycles.mapNotNull { cycle ->
            val association = finishingFastMove(cycle)
            val action = cycle.actionAt(monotonicTimeNanos, includeTerminalImpact = association != null) ?: return@mapNotNull null
            if (receivingFinish != null && action.observedAtNanos.isEmpty() && action.damageObservationTimesNanos.isEmpty())
                return@mapNotNull null
            if (identityTrackFor(action.side).uncertain(monotonicTimeNanos)) return@mapNotNull null
            val actor = if (action.side == "PLAYER") player else opponent
            val faintAt = actor?.knockoutPresentationAtNanos
            if (actor?.isFainted == true && faintAt != null && action.startedAtNanos >= faintAt) return@mapNotNull null
            val inFlight = switchedFinisherInFlight(association, monotonicTimeNanos)
            if (association != null && ((!inFlight && appearanceAt(association.attackingSide, monotonicTimeNanos) != association.attackerAppearanceAtNanos) ||
                    appearanceAt(association.recipientSide, monotonicTimeNanos) != association.recipientAppearanceAtNanos))
                return@mapNotNull null
            if (!inFlight && !canPerformReplayAction(action.side, action.startedAtNanos, monotonicTimeNanos)) return@mapNotNull null
            action.copy(finishingAssociation = association, performerOnField = !inFlight)
        }.groupBy { it.side }.values.flatMap { actions ->
            // Hold the arriving icon briefly before drawing that side's next
            // cycle. Unknown-duration archives retain independently observed hits.
            if (actions.any { it.timingReconstructed }) {
                listOf(actions.firstOrNull { it.finishingAssociation != null && it.progress >= 1f } ?: actions.first())
            } else actions
        }
        val chargeMoveActions = recordedChargedMoveUses.mapNotNull { recordedUse ->
            val use = displayedCharge(recordedUse)
            val reviewed = reviewedChargeVisuals[recordedUse]?.interval
            val receiving = reviewedReceivingCharges[recordedUse]
            val capturedContact = archivedChargeVisuals[recordedUse]?.visual?.contactAtNanos
                ?.takeIf { receiving == null && reviewed == null }
            val ageNanos = monotonicTimeNanos - use.animationAtNanos
            val preparationStart = use.displayPreparationAtNanos
            val preparing = monotonicTimeNanos in preparationStart until use.animationAtNanos
            if (!preparing && "OPEN_CHARGE_SEQUENCE" in use.evidenceKinds) return@mapNotNull null
            val association = finishingCharge(use)
            val shielded = chargedDefense[recordedUse]?.showsShield == true && association == null &&
                appearanceAt(oppositeSide(use.side), use.sourceAtNanos) == appearanceAt(oppositeSide(use.side), monotonicTimeNanos)
            if (receiving != null && monotonicTimeNanos !in receiving.strikeFrames) return@mapNotNull null
            if (reviewed != null && monotonicTimeNanos !in reviewed.preparationAtNanos until reviewed.controlsReturnAtNanos)
                return@mapNotNull null
            if (receiving == null && reviewed == null && !preparing && monotonicTimeNanos !in use.animationAtNanos until use.visualEndAtNanos &&
                !(recordedUse in chargedDefense && ageNanos >= 0 && monotonicTimeNanos - use.impactAtNanos in 0 until 120_000_000L) &&
                (capturedContact ?: association?.landingAtNanos)
                    ?.let { monotonicTimeNanos - it in 0 until 120_000_000L } != true)
                return@mapNotNull null
            // A result closes new actions; it must not erase an already
            // witnessed finishing move while its projectile is in flight.
            if (use.preparationAtNanos > combatEnd || (use.isCompleted && use.animationAtNanos > combatEnd) ||
                    (!use.isCompleted && monotonicTimeNanos >= combatEnd)) return@mapNotNull null
            // A defensive prompt establishes the side even when the opposing badge is hidden.
            // Once the named release identifies its owner, judge that throw at its own source time.
            val ownershipAt = if (!preparing && use.isCompleted && use.moveName != null &&
                use.shieldPromptAtNanos != null && use.side == "OPPONENT" &&
                monotonicTimeNanos >= use.sourceAtNanos && combatantFor(use.side, use.preparationAtNanos) == null &&
                combatantFor(use.side, use.sourceAtNanos) != null) use.sourceAtNanos else use.preparationAtNanos
            val inFlight = switchedFinisherInFlight(association, monotonicTimeNanos)
            if (!inFlight && !canPerformReplayAction(use.side, ownershipAt, monotonicTimeNanos)) return@mapNotNull null
            if (association != null && ((!inFlight && appearanceAt(association.attackingSide, monotonicTimeNanos) != association.attackerAppearanceAtNanos) ||
                    appearanceAt(association.recipientSide, monotonicTimeNanos) != association.recipientAppearanceAtNanos))
                return@mapNotNull null
            // The grade's brief text may expire, but its growth lasts through
            // this charge's release. Cursor lookup also restores reverse scrubs.
            val milestone = visualReplayQteMilestones.lastOrNull {
                it.side == use.side && it.atNanos in use.preparationAtNanos..minOf(monotonicTimeNanos, use.animationAtNanos)
            }
            ReplayChargedMoveAction(
                side = use.side,
                moveName = use.moveName,
                startedAtNanos = use.animationAtNanos,
                progress = if (preparing) (monotonicTimeNanos - preparationStart).toFloat() /
                    (use.animationAtNanos - preparationStart) else receiving?.strikeProgressAt(monotonicTimeNanos)
                    ?: reviewed?.strikeProgressAt(monotonicTimeNanos)
                    ?: (ageNanos.toFloat() / use.visualDurationNanos).coerceIn(0f, 1f),
                evidenceKinds = use.evidenceKinds,
                phase = if (preparing) ReplayChargePhase.CHARGING else ReplayChargePhase.STRIKING,
                elapsedNanos = monotonicTimeNanos - preparationStart,
                type = use.moveName?.let { chargedMoveType(use.side, use.animationAtNanos, it) },
                qteLevel = milestone?.let { QTE_MILESTONE_LABELS.indexOf(it.label) + 1 } ?: 0,
                qteLevelProgress = milestone?.let {
                    ((monotonicTimeNanos - it.atNanos).toFloat() / 180_000_000L).coerceIn(0f, 1f)
                } ?: 1f,
                transition = use.transition,
                finishingAssociation = association,
                // The first saved text frame may follow the cry. At landing the
                // reconstructed action has already been released; the marker retains its source.
                announcementAtNanos = minOf(use.animationAtNanos.takeIf {
                    receiving != null || reviewed != null || PAIRED_BANNER_ESTIMATE in use.evidenceKinds
                }
                    ?: recordedUse.animationAtNanos, capturedContact ?: association?.landingAtNanos ?: Long.MAX_VALUE),
                hitsProtectShield = shielded,
                performerOnField = !inFlight,
            )
        }

        val protectShield = chargedDefense.entries.firstNotNullOfOrNull { (recorded, defense) ->
            val showAt = defense.panelAt ?: defense.spendAt ?: return@firstNotNullOfOrNull null
            val defending = oppositeSide(recorded.side)
            reviewedReceivingCharges[recorded]?.let { visual ->
                return@firstNotNullOfOrNull visual.shield?.shieldAt(monotonicTimeNanos, visual.contactAtNanos)
            }
            reviewedChargeVisuals[recorded]?.interval?.let { reviewed ->
                return@firstNotNullOfOrNull reviewed.shieldAt(monotonicTimeNanos, defending)
            }
            val use = displayedCharge(recorded)
            val age = monotonicTimeNanos - use.impactAtNanos
            val shieldStrikeAt = if (PAIRED_BANNER_ESTIMATE in use.evidenceKinds) chargePresentation(recorded).animationAtNanos
                else use.animationAtNanos
            val visibleAttack = chargeMoveActions.any { it.startedAtNanos == use.animationAtNanos &&
                it.side == use.side && it.hitsProtectShield &&
                    (monotonicTimeNanos >= shieldStrikeAt || monotonicTimeNanos >= showAt) }
            val fading = age in 0 until ReplayProtectShield.FADE_NANOS &&
                finishingCharge(use) == null && (matchEndNanos == null || monotonicTimeNanos <= matchEndNanos) &&
                listOf(use.side, defending).all { appearanceAt(it, use.sourceAtNanos) == appearanceAt(it, monotonicTimeNanos) }
            if (visibleAttack || fading) ReplayProtectShield(defending, age) else null
        }
        val camera = if (receivingCharge != null) receivingCharge.value.camera.takeIf {
            monotonicTimeNanos in it.startedAtNanos until it.clearAtNanos
        } else chargeCameraWindows.singleOrNull { monotonicTimeNanos in it.startedAtNanos until it.clearAtNanos }
        val receivingAnnouncement = receivingCharge?.let { (use, visual) ->
            when {
                visual.finish != null && monotonicTimeNanos < visual.finish.promptClearAtNanos -> "No Protect Shields remaining!"
                visual.finish != null && monotonicTimeNanos in visual.releaseAtNanos until visual.finish.bannerClearAtNanos ->
                    "${opponent?.displayName ?: "Opponent"} used ${use.moveName}!"
                visual.shield?.let { monotonicTimeNanos < it.shieldSelectedAtNanos } == true ->
                    "Attack incoming! Use a Protect Shield?"
                else -> null
            }
        } ?: reviewedReceivingCharges.entries.lastOrNull { (use, visual) ->
            visual.shield?.blockFrames?.contains(monotonicTimeNanos) == true &&
                listOf("PLAYER", "OPPONENT").all { appearanceAt(it, monotonicTimeNanos) == appearanceAt(it, use.sourceAtNanos) }
        }?.let { describeBlock(it.key) }
        return ReplayScene(
            combatEnded = monotonicTimeNanos >= combatEnd,
            protectShield = protectShield,
            player = player,
            opponent = opponent,
            playerSendInPose = playerSendIns.firstNotNullOfOrNull { ReplaySendInPose.at(it.interval, monotonicTimeNanos) },
            reviewedPlayerSprite = playerSendIns.firstNotNullOfOrNull { sendIn ->
                sendIn.incoming.takeIf { monotonicTimeNanos in sendIn.interval.spriteAtNanos until sendIn.confirmedAtNanos }
            },
            opponentSwitchArtwork = reviewedOpponentSwitches.firstNotNullOfOrNull { it.at(monotonicTimeNanos) },
            playerSendInMaterialization = playerSendIns.firstNotNullOfOrNull { sendIn ->
                val interval = sendIn.interval
                interval.materialization?.at(monotonicTimeNanos)?.takeIf {
                    val next = playerIdentityTrack.nextAppearanceAfter(maxOf(interval.spriteAtNanos, sendIn.confirmedAtNanos))
                    monotonicTimeNanos < minOf(next ?: Long.MAX_VALUE, matchEndNanos ?: Long.MAX_VALUE)
                }
            },
            opponentSendInMaterialization = reviewedOpponentSwitches.firstNotNullOfOrNull { switch ->
                switch.interval.materialization?.at(monotonicTimeNanos)?.takeIf {
                    monotonicTimeNanos < switch.incoming.identityEstablishedAtNanos
                }
            },
            reviewedFastMoveArtwork = reviewedFastMoveIntervals.mapNotNull { interval ->
                val cycle = interval.cycle
                if (reviewedFastMoveEffects.any { it.cycle == cycle }) return@mapNotNull null
                if (monotonicTimeNanos < minOf(cycle.startedAtNanos, interval.effectAtNanos)) return@mapNotNull null
                val finish = finishingFastMove(cycle)
                cycle.actionAt(maxOf(monotonicTimeNanos, cycle.startedAtNanos), includeTerminalImpact = finish != null)
                    ?.let { ReplayFastMoveArtwork(it.copy(finishingAssociation = finish), interval.artworkProgressAt(monotonicTimeNanos)) }
            } + reviewedFastMoveEffects.mapNotNull { effect ->
                effect.artworkAt(monotonicTimeNanos)?.let {
                    it.copy(scheduled = it.scheduled.copy(finishingAssociation = finishingFastMove(effect.cycle)))
                }
            },
            reviewedFastMoveBodyProgress = reviewedFastMoveIntervals.mapNotNull { interval ->
                val cycle = interval.cycle
                val progress = interval.bodyProgressAt(monotonicTimeNanos)
                    ?: 0f.takeIf { monotonicTimeNanos in cycle.startedAtNanos..cycle.impactAtNanos }
                progress?.let { cycle.witness.side to it }
            }.toMap(),
            playerFaintVisualInterval = player?.let { faintVisualAt("PLAYER", monotonicTimeNanos) },
            playerFaintBurst = receivingFinish?.burstFrames?.takeIf { monotonicTimeNanos in it },
            playerChargeImpactProgress = receivingCharge?.value?.takeIf {
                it.finish != null && monotonicTimeNanos in it.contactAtNanos until it.strikeClearAtNanos
            }?.let { ((monotonicTimeNanos - it.contactAtNanos).toDouble() / (it.strikeClearAtNanos - it.contactAtNanos)).toFloat() },
            opponentFaintVisualInterval = opponent?.let { faintVisualAt("OPPONENT", monotonicTimeNanos) },
            chargeFinishingVisual = archivedChargeVisuals.values.singleOrNull { monotonicTimeNanos in it.frames }?.visual,
            heldPlayerSprite = if (player == null) playerIdentityTrack.gapAt(monotonicTimeNanos)?.let { gap ->
                playerButtonSprite.at(monotonicTimeNanos, gap.times)
                    ?: reconfirmedHealthCheckSprite("PLAYER", monotonicTimeNanos, playerResourceTrack)
            } else null,
            heldOpponentSprite = if (opponent == null) reconfirmedHealthCheckSprite("OPPONENT", monotonicTimeNanos, opponentResourceTrack) else null,
            observedSpeciesNames = speciesNames,
            candidateSpeciesId = candidate?.candidates?.maxByOrNull { it.similarity }?.speciesId,
            candidateSimilarity = candidate?.candidates?.maxByOrNull { it.similarity }?.similarity,
            inferredPlayerConcession = playerConcession?.let { monotonicTimeNanos >= it.atNanos } == true,
            reviewedConcession = ReplayCorrectionSide.OPPONENT.takeIf {
                savedConcession?.let { it.reviewedQte && monotonicTimeNanos >= it.resultAtNanos } == true
            },
            likelyConcession = savedConcession?.takeIf { !it.reviewedQte && monotonicTimeNanos >= it.resultAtNanos }
                ?.let { if (it.concedingSide == "OPPONENT") ReplayCorrectionSide.OPPONENT else ReplayCorrectionSide.PLAYER },
            outcome = (articles.lastOrNull { it.payload is ArchivedMatchEnded }?.payload as? ArchivedMatchEnded)?.result,
            resultTransition = resultVisual?.at(monotonicTimeNanos),
            playerResources = playerResourceTrack.stateAt(monotonicTimeNanos),
            opponentResources = opponentResourceTrack.stateAt(monotonicTimeNanos),
            playerEnergy = player?.let { energyTrack.stateAt("PLAYER", it.speciesName, monotonicTimeNanos) },
            opponentEnergy = opponent?.let { energyTrack.stateAt("OPPONENT", it.speciesName, monotonicTimeNanos) },
            playerChargedMoves = playerChargedMoveLoadout.movesFor(player),
            playerGeneratedEnergy = playerGeneratedEnergy,
            opponentGeneratedEnergy = opponentGeneratedEnergy,
            playerSpentEnergy = playerSpentEnergy,
            opponentSpentEnergy = opponentSpentEnergy,
            fastMoveActions = fastMoveActions,
            chargedMoveActions = chargeMoveActions,
            chargeControlsHeld = receivingCharge != null,
            playerBodyInFrame = receivingCharge?.value?.playerBodyOutOfFrame?.contains(monotonicTimeNanos) != true,
            opponentBodyInFrame = receivingCharge?.value?.opponentBodyOutOfFrame?.contains(monotonicTimeNanos) != true,
            chargeFocus = reviewedChargeVisuals.values.firstNotNullOfOrNull { (interval) ->
                ReplayChargeFocus(interval.preparationAtNanos, interval.contactAtNanos, interval.controlsReturnAtNanos)
                    .takeIf { monotonicTimeNanos in it.startedAtNanos until it.finishByNanos }
            } ?: chargeFocusWindows.lastOrNull {
                monotonicTimeNanos >= it.startedAtNanos && monotonicTimeNanos < it.finishByNanos
            },
            chargeCamera = camera,
            playerFacesCamera = player != null && camera?.playerFrontFrames?.contains(monotonicTimeNanos) == true,
            statChanges = statChanges.at(monotonicTimeNanos),
            countdownGlyph = countdownGlyph,
            countdownFrame = countdownFrame,
            decisionTimer = decisionTimers.at(monotonicTimeNanos),
            qteMilestone = qteMilestone?.label,
            qteMilestoneSide = qteMilestone?.side,
            announcement = receivingAnnouncement ?: reviewedChargeVisuals.entries.firstOrNull { (_, visual) ->
                monotonicTimeNanos in visual.interval.contactAtNanos until visual.interval.controlsReturnAtNanos
            }?.let { describeBlock(it.key) } ?: blockedAnnouncementAt(monotonicTimeNanos)
            ?: chargeMoveActions.lastOrNull { it.side == "OPPONENT" &&
                (receivingFinish == null || monotonicTimeNanos < receivingFinish.bannerClearAtNanos) }?.let { action ->
                when {
                    monotonicTimeNanos < action.announcementAtNanos -> "Opponent charging…"
                    action.moveName != null -> "${opponent?.displayName ?: "Opponent"} used ${action.moveName}!"
                    else -> "Opponent used a charged move!"
                }
            } ?: articles.lastOrNull {
                val age = monotonicTimeNanos - (it.monotonicTimeNanos ?: Long.MIN_VALUE)
                age in 0..2_500_000_000L && it.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" &&
                    it.payload is ArchivedActivePokemonSpeciesWitnessed
            }?.let { "Go, ${BattleSpeciesDisplay.name((it.payload as ArchivedActivePokemonSpeciesWitnessed).speciesName)}!" }
                ?: chargeMoveActions.lastOrNull { it.moveName != null &&
                    (receivingFinish == null || monotonicTimeNanos < receivingFinish.bannerClearAtNanos) }?.let {
                    val actor = if (it.side == "PLAYER") player else opponent
                    val name = actor?.displayName ?: it.side
                    if (monotonicTimeNanos < it.announcementAtNanos) "$name charging…"
                    else "$name used ${it.moveName}!"
                },
            lifecycleAnnouncement = lifecycleAnnouncementAt(monotonicTimeNanos),
            latestEvidenceLabel = latest?.payload?.let(::payloadLabel) ?: "Awaiting first timed evidence",
            playerHp = player?.let { replayHpAt("PLAYER", it, monotonicTimeNanos) },
            opponentHp = opponent?.let { replayHpAt("OPPONENT", it, monotonicTimeNanos) },
        )
    }

    private fun describeBlock(use: ReplayChargedMoveUse): String {
        val attacker = combatantFor(use.side, use.sourceAtNanos)?.displayName
        val defender = combatantFor(oppositeSide(use.side), use.sourceAtNanos)?.displayName
        val move = use.moveName
        return when {
            defender == null || attacker == null -> "Charged Attack blocked."
            move != null -> "$defender blocked $attacker’s $move."
            else -> "$defender blocked one of $attacker’s Charged Attacks."
        }
    }

    private fun blockedAnnouncementAt(cursor: Long): String? = chargedDefense.entries
        .filter { (charge, defense) ->
            if (charge in reviewedReceivingCharges) return@filter false
            val observedAt = defense.blockAt ?: return@filter false
            val use = chargePresentation(charge)
            val from = maxOf(use.impactAtNanos, observedAt)
            cursor - from in 0 until 1_200_000_000L &&
                (matchEndNanos == null || cursor <= matchEndNanos) &&
                listOf(use.side, oppositeSide(use.side)).all { appearanceAt(it, use.sourceAtNanos) == appearanceAt(it, cursor) }
        }.maxByOrNull { it.value.blockAt!! }?.let { (charge, _) -> describeBlock(charge) }

    /** Fit the decorative flight to the chosen landing, with its evidence clock kept separately. */
    private fun chargePresentation(use: ReplayChargedMoveUse): ReplayChargedMoveUse {
        val blockedAt = chargedDefense[use]?.impact
        if (blockedAt != null && blockedAt != use.impactAtNanos) {
            // The impact crop can precede OCR of the announcement. Fit the
            // throw to the first confirmed block frame, keeping the source clock.
            val release = minOf(use.animationAtNanos, blockedAt - 300_000_000L)
            if (listOf("PLAYER", "OPPONENT").all { appearanceAt(it, release) == appearanceAt(it, blockedAt) }) {
                return use.copy(animationAtNanos = release, preparationAtNanos = minOf(use.preparationAtNanos, release),
                    visualDurationNanos = blockedAt - release, visualFinishByNanos = blockedAt)
            }
        }
        val link = finishingCharge(use) ?: return use
        if (link.landingAtNanos == use.impactAtNanos) return use
        val release = minOf(use.animationAtNanos, link.landingAtNanos - 300_000_000L)
            .coerceAtLeast(use.preparationAtNanos)
        return use.copy(animationAtNanos = release,
            visualDurationNanos = (link.landingAtNanos - release).coerceAtLeast(1),
            visualFinishByNanos = maxOf(link.landingAtNanos + 1, use.visualEndAtNanos))
    }

    private val pairedChargeBannerMatches by lazy {
        val start = matchStartNanos ?: return@lazy emptyMap<ReplayChargedMoveUse, List<PairedChargeBanner>>()
        peerChargeBanners.mapNotNull { banner ->
            val center = start + banner.mappedOffsetNanos
            val earliest = center - banner.alignmentResidualNanos
            val latest = start + banner.latestMappedOffsetNanos
            val use = recordedChargedMoveUses.singleOrNull {
                it.isCompleted && it.sourceAtNanos - center in 1..CHARGE_MOVE_VISUAL_NANOS &&
                    it.sourceAtNanos > latest && it.side.isBattleSide() &&
                    it.moveName.equals(banner.move, ignoreCase = true) && "NAMED_CHARGED_MOVE" in it.evidenceKinds
            } ?: return@mapNotNull null
            val defender = oppositeSide(use.side)
            val actor = combatantFor(use.side, use.sourceAtNanos) ?: return@mapNotNull null
            val target = combatantFor(defender, use.sourceAtNanos) ?: return@mapNotNull null
            // The peer's text may have no sided identity. The local pair must
            // uniquely establish both sides throughout the plausible interval.
            if (normalizeSpeciesName(actor.speciesName) != normalizeSpeciesName(banner.species) ||
                normalizeSpeciesName(target.speciesName) == normalizeSpeciesName(banner.species) ||
                earliest < use.displayPreparationAtNanos ||
                listOf(use.side, defender).any { side ->
                    combatantFor(side, earliest) == null ||
                        appearanceAt(side, earliest) != appearanceAt(side, use.sourceAtNanos)
                } || recordedChargedMoveUses.any {
                    it != use && it.isCompleted && it.sourceAtNanos in earliest..use.sourceAtNanos
                } || !sameChargeAnnouncementEpisode(earliest, use.sourceAtNanos) || actionArticles.any { row ->
                    row.monotonicTimeNanos!! in (earliest + 1)..use.sourceAtNanos &&
                        (isReplayConnectionInterruption(row) || row.payload is ArchivedObservationRestartedByUser ||
                            row.payload is ArchivedMatchEnded || row.payload is ArchivedActivePokemonFaintedWitnessed ||
                            (row.payload is ArchivedFastMoveUseObserved && hpEvidence.accepts(row)))
                }) return@mapNotNull null
            use to banner
        }.groupBy({ it.first }, { it.second })
    }

    private fun pairedChargeBannerFor(recorded: ReplayChargedMoveUse, presented: ReplayChargedMoveUse): PairedChargeBanner? {
        val start = matchStartNanos ?: return null
        val banner = pairedChargeBannerMatches[recorded]?.singleOrNull() ?: return null
        // Choose the later edge of the alignment range. Keep the original
        // local banner and both capture clocks for event inspection.
        val at = start + banner.latestMappedOffsetNanos
        if (at >= presented.animationAtNanos || replayQteMilestones.any {
                !it.inferredFromUnlinkedMotion && it.side == recorded.side &&
                    it.atNanos in (at + 1)..presented.animationAtNanos
            }) return null
        return banner
    }

    private val displayedReplayQteMilestones by lazy {
        val matchStart = matchStartNanos ?: return@lazy visualReplayQteMilestones
        val retimedPreparation = pairedChargeBannerMatches.keys.mapNotNull { use ->
            val local = chargePresentation(use)
            val peer = pairedChargeBannerFor(use, local) ?: return@mapNotNull null
            val end = matchStart + peer.latestMappedOffsetNanos
            use.side to (end + 1)..local.animationAtNanos
        }
        visualReplayQteMilestones.filterNot { milestone ->
            milestone.inferredFromUnlinkedMotion && retimedPreparation.any { (side, times) ->
                milestone.side == side && milestone.atNanos in times
            }
        }
    }

    private data class ReviewedChargeVisual(
        val interval: ReplayChargedMoveVisualInterval,
        val following: ReplayChargedMoveUse?,
        val camera: ReplayChargeCameraWindow?,
    )

    private val reviewedReceivingCharges by lazy {
        val review = checkedVideoReview ?: return@lazy emptyMap()
        if (review.receivingCharges.isEmpty() && review.receivingFinishes.isEmpty()) return@lazy emptyMap()
        val clock = reviewedVideoClock ?: return@lazy emptyMap()
        val start = matchStartNanos ?: return@lazy emptyMap()
        val end = combatEndNanos ?: return@lazy emptyMap()
        val localRows = timedArticles.filter { it.matchId == archive.matchId }
        val supports = ReplayVisibleShield.outcomeShieldEvidence(localRows)
        val acceptedShields = review.receivingCharges.mapNotNull { motion ->
            val support = supports[motion.shieldCropArticleId] ?: return@mapNotNull null
            val recorded = recordedChargedMoveUses.singleOrNull {
                it.isCompleted && it.side == "OPPONENT" && it.moveName.equals(motion.move, true) &&
                    it.sourceAtNanos == support.banner.monotonicTimeNanos && motion.bannerArticleId in it.articleIds
            } ?: return@mapNotNull null
            if (finishingCharge(recorded) != null || matchedShieldImpacts.none {
                    it.use == recorded && it.panel && it.row.articleId == motion.shieldCropArticleId
                }) return@mapNotNull null
            val visual = motion.resolve(clock, start, end, support,
                replayArticlesById[motion.preparationCropArticleId]) ?: return@mapNotNull null
            val through = visual.activeUntilNanos
            if (!opponentIdentityTrack.stableObservation(visual.preparationAtNanos, through)?.speciesName.equals(motion.species, true) ||
                !playerIdentityTrack.stableObservation(visual.preparationAtNanos, through)?.speciesName.equals(motion.defender, true) ||
                through >= end ||
                recordedChargedMoveUses.any { it != recorded && it.isCompleted && it.sourceAtNanos in visual.activeFrames } ||
                actionArticles.any { row -> row.monotonicTimeNanos!! in visual.activeFrames &&
                    (isReplayConnectionInterruption(row) || row.payload is ArchivedObservationRestartedByUser ||
                        row.payload is ArchivedObservationSessionStoppedByUser || row.payload is ArchivedScreenIgnoredByUser ||
                        row.payload is ArchivedActivePokemonFaintedWitnessed) }) return@mapNotNull null
            recorded to visual
        }
        val acceptedFinishes = review.receivingFinishes.mapNotNull { motion ->
            val localResult = matchResult ?: return@mapNotNull null
            val resultAt = localResult.monotonicTimeNanos ?: return@mapNotNull null
            if ((localResult.payload as? ArchivedMatchEnded)?.result != "LOSS" || savedConcession != null ||
                retainedSliverEvidence.impactLights.none { it.hasCore && it.cropId == motion.aftermathCropArticleId })
                return@mapNotNull null
            val banner = replayArticlesById[motion.bannerArticleId] ?: return@mapNotNull null
            val recorded = recordedChargedMoveUses.singleOrNull {
                it.isCompleted && it.side == "OPPONENT" && it.moveName.equals(motion.move, true) &&
                    it.sourceAtNanos == banner.monotonicTimeNanos && motion.bannerArticleId in it.articleIds
            } ?: return@mapNotNull null
            val link = finishingCharge(recorded) ?: return@mapNotNull null
            if (link.recipientSide != "PLAYER" || link.replacementAtNanos != null ||
                !link.attackerSpeciesName.equals(motion.species, true) || !link.recipientSpeciesName.equals(motion.defender, true) ||
                recorded in chargedDefense) return@mapNotNull null
            val visual = motion.resolve(clock, start, resultAt, replayArticlesById::get) ?: return@mapNotNull null
            val finish = requireNotNull(visual.finish)
            val through = finish.burstFrames.last
            val exchange = visual.preparationAtNanos..through
            if (link.faintSourceAtNanos !in visual.contactAtNanos..resultAt ||
                !opponentIdentityTrack.stableObservation(visual.preparationAtNanos, through)?.speciesName.equals(motion.species, true) ||
                !playerIdentityTrack.stableObservation(visual.preparationAtNanos, through)?.speciesName.equals(motion.defender, true) ||
                appearanceAt("OPPONENT", visual.preparationAtNanos) != link.attackerAppearanceAtNanos ||
                appearanceAt("PLAYER", visual.preparationAtNanos) != link.recipientAppearanceAtNanos ||
                recordedChargedMoveUses.any { it != recorded && it.isCompleted && it.sourceAtNanos in exchange } ||
                actionArticles.any { row -> row.monotonicTimeNanos!! in exchange &&
                    (isReplayConnectionInterruption(row) || row.payload is ArchivedObservationRestartedByUser ||
                        row.payload is ArchivedObservationSessionStoppedByUser || row.payload is ArchivedScreenIgnoredByUser) })
                return@mapNotNull null
            recorded to visual
        }
        val accepted = acceptedShields + acceptedFinishes
        accepted.filter { (_, visual) -> accepted.none { (_, other) ->
            other !== visual && visual.activeFrames.first <= other.activeFrames.last &&
                other.activeFrames.first <= visual.activeFrames.last
        } }.toMap()
    }

    private val reviewedChargeVisuals by lazy {
        val review = checkedVideoReview ?: return@lazy emptyMap()
        val start = matchStartNanos ?: return@lazy emptyMap()
        val visualAt = review.visualTime(start, reviewedVideoClock)
        val accepted = review.chargedMoveMotion.mapNotNull { motion ->
            val recorded = recordedChargedMoveUses.singleOrNull {
                it.isCompleted && it.side == "PLAYER" && it.moveName != null &&
                    motion.preparationArticleId in it.articleIds && motion.chargeArticleId in it.articleIds
            } ?: return@mapNotNull null
            if (finishingCharge(recorded) != null || matchedShieldImpacts.none {
                    it.use == recorded && it.panel && it.row.articleId == motion.shieldCropArticleId
                }) return@mapNotNull null
            val interval = motion.interval { requireNotNull(visualAt(it)) }
            val through = interval.followingPreparationAtNanos
            // The defender must stay stable from the strike onward. Preparation
            // may already be visible before the archive identifies the defender.
            val actor = combatantFor("PLAYER", recorded.sourceAtNanos) ?: return@mapNotNull null
            if (!playerIdentityTrack.stableObservation(interval.preparationAtNanos, through)?.speciesName.equals(actor.speciesName, true) ||
                !opponentIdentityTrack.stableObservation(interval.releaseAtNanos, through)?.speciesName.equals(motion.defender, true) ||
                through >= (combatEndNanos ?: Long.MAX_VALUE) ||
                actionArticles.any { row -> row.monotonicTimeNanos!! in interval.preparationAtNanos..through &&
                    (isReplayConnectionInterruption(row) || row.payload is ArchivedObservationRestartedByUser ||
                        row.payload is ArchivedScreenIgnoredByUser || row.payload is ArchivedActivePokemonFaintedWitnessed) } ||
                recordedChargedMoveUses.any { it != recorded && it.sourceAtNanos in interval.preparationAtNanos..through })
                return@mapNotNull null
            val following = recordedChargedMoveUses.singleOrNull {
                it != recorded && it.isCompleted && motion.followingChargeArticleId in it.articleIds &&
                    "RECONSTRUCTED_PREPARATION" in it.evidenceKinds && it.animationAtNanos >= through
            }
            val camera = motion.camera?.window(recorded.side) { requireNotNull(visualAt(it)) }
                ?.takeIf { window ->
                    canPerformReplayAction(recorded.side, window.startedAtNanos, interval.preparationAtNanos) &&
                        actionArticles.none { row -> row.monotonicTimeNanos!! in window.startedAtNanos until interval.preparationAtNanos &&
                            (isReplayConnectionInterruption(row) || row.payload is ArchivedObservationRestartedByUser) }
                }
            recorded to ReviewedChargeVisual(interval, following, camera)
        }
        accepted.filter { (_, candidate) -> accepted.none { (_, other) ->
            candidate !== other && candidate.interval.preparationAtNanos < other.interval.followingPreparationAtNanos &&
                other.interval.preparationAtNanos < candidate.interval.followingPreparationAtNanos
        } }.toMap()
    }

    private data class ArchivedChargeVisualWindow(
        val recipientSide: String,
        val recipientAppearance: Long,
        val frames: LongRange,
        val visual: ReplayArchivedChargeVisual,
    )

    private val archivedChargeVisuals by lazy {
        val end = matchEndNanos ?: return@lazy emptyMap()
        if (savedConcession != null || playerConcession != null) return@lazy emptyMap()
        val charges = recordedChargedMoveUses
        charges.mapNotNull { use ->
            if (use in reviewedReceivingCharges || use in reviewedChargeVisuals) return@mapNotNull null
            val credit = finishingCharge(use)?.takeIf { use.isCompleted && chargedDefense[use]?.showsShield != true }
                ?: return@mapNotNull null
            val nextUse = charges.firstOrNull { it.sourceAtNanos > use.sourceAtNanos }?.preparationAtNanos
            val until = minOf(end, nextUse ?: end, credit.replacementAtNanos ?: end,
                use.sourceAtNanos + 8_000_000_000L)
            val phase = use.preparationAtNanos..until
            if (phase.isEmpty() || credit.moveSourceAtNanos !in phase ||
                appearanceAt(credit.attackingSide, phase.first) != credit.attackerAppearanceAtNanos ||
                appearanceAt(credit.recipientSide, phase.first) != credit.recipientAppearanceAtNanos ||
                appearanceAt(credit.attackingSide, until - 1) != credit.attackerAppearanceAtNanos ||
                appearanceAt(credit.recipientSide, until - 1) != credit.recipientAppearanceAtNanos ||
                actionArticles.any { it.monotonicTimeNanos in phase && isReplayConnectionInterruption(it) }) return@mapNotNull null
            val visual = ReplayArchivedChargeVisuals.resolve(archive, credit, phase.first, phase.last) { nativeAppearance ->
                appearanceAt(credit.recipientSide, nativeAppearance)
            }
                ?: return@mapNotNull null
            use to ArchivedChargeVisualWindow(credit.recipientSide, credit.recipientAppearanceAtNanos, phase, visual)
        }.toMap()
    }

    private fun archivedChargeVisualAt(side: String, cursor: Long): ReplayArchivedChargeVisual? =
        archivedChargeVisuals.values.singleOrNull {
            it.recipientSide == side && cursor in it.frames && it.recipientAppearance == appearanceAt(side, cursor)
        }?.visual

    private fun withArchivedContact(recorded: ReplayChargedMoveUse, use: ReplayChargedMoveUse): ReplayChargedMoveUse {
        val contact = archivedChargeVisuals[recorded]?.visual?.contactAtNanos ?: return use
        if (contact <= use.preparationAtNanos) return use
        val nominalLaunch = if (use.animationAtNanos < contact) use.animationAtNanos else contact - 300_000_000L
        val launch = nominalLaunch.coerceIn(
            maxOf(use.preparationAtNanos, contact - CHARGE_MOVE_VISUAL_NANOS), contact - 1,
        )
        return use.copy(animationAtNanos = launch, visualDurationNanos = contact - launch,
            evidenceKinds = use.evidenceKinds + "CAPTURED_CHARGE_CONTACT")
    }

    private fun displayedCharge(recorded: ReplayChargedMoveUse): ReplayChargedMoveUse {
        val use = chargePresentation(recorded)
        reviewedReceivingCharges[recorded]?.let { visual ->
            return use.copy(preparationAtNanos = visual.preparationAtNanos, animationAtNanos = visual.releaseAtNanos,
                visualDurationNanos = visual.contactAtNanos - visual.releaseAtNanos,
                shieldPromptAtNanos = null, evidenceKinds = (use.evidenceKinds - "SHIELD_PROMPT") + "REVIEWED_RECEIVING_CHARGE")
        }
        reviewedChargeVisuals[recorded]?.interval?.let { visual ->
            return use.copy(preparationAtNanos = visual.preparationAtNanos, animationAtNanos = visual.releaseAtNanos,
                visualDurationNanos = visual.contactAtNanos - visual.releaseAtNanos,
                evidenceKinds = use.evidenceKinds + "REVIEWED_CHARGE_VISUAL")
        }
        if (archivedChargeVisuals[recorded]?.visual?.contactAtNanos != null) return withArchivedContact(recorded, use)
        reviewedChargeVisuals.values.singleOrNull { it.following == recorded }?.interval?.let { visual ->
            return use.copy(preparationAtNanos = maxOf(use.preparationAtNanos, visual.followingPreparationAtNanos))
        }
        if (peerChargeBanners.isEmpty()) return use
        val banner = pairedChargeBannerFor(recorded, use) ?: return use
        val start = requireNotNull(matchStartNanos) + banner.latestMappedOffsetNanos
        return use.copy(animationAtNanos = start, visualDurationNanos = use.impactAtNanos - start,
            visualFinishByNanos = use.visualEndAtNanos, evidenceKinds = use.evidenceKinds + PAIRED_BANNER_ESTIMATE)
    }

    private fun ReplayFinishingChargeAssociation.faintPoseAt() =
        when (basis) {
            ReplayImpactFinish.BASIS, ReplaySoundMatchedBanner.BASIS, ReplayTerminalAudioAssociation.ANNOUNCED_PARTIAL,
            ReplayChargeDeparture.BASIS, ReplayFinishingEvidence.REPEAT_CHARGE, ReplayRetainedDeparture.BASIS -> faintSourceAtNanos
            else -> presentationImpactAtNanos
        }

    private fun playbackCombatant(side: String, cursor: Long): ReplayCombatant? {
        val faint = applyFaintState(side, combatantFor(side, cursor), cursor, playbackKnockouts)
        val charged = applyFinishingChargeAssociation(side, faint, cursor)
        return applyFinishingFastAssociation(side, alignKnockoutPose(side, charged, cursor), cursor)
    }

    // Keep only the sprite through a corroborated visual recheck. Combat, HP and KO resolution
    // still use the original uncertain interval and its source timestamps.
    private fun reconfirmedHealthCheckSprite(side: String, cursor: Long, resources: ReplayResourceTrack): ReplayCombatant? {
        val track = identityTrackFor(side)
        val recheck = track.gapAt(cursor)?.takeIf {
            it.spriteRecheckOnly && it.times.last != Long.MAX_VALUE
        } ?: return null
        val gap = recheck.times
        val before = gap.first - 1
        val after = gap.last + 1
        // A departure hint is weaker than a lost ball or a new entry, but needs
        // a close native badge reconfirmation before we can retain the old sprite.
        if (!recheck.hpCheckOnly && (!track.nativeBadgeAt(after, side, replayArticlesById::get) || after - gap.first > 3_000_000_000L))
            return null
        val count = resources.stateAt(before).pokeBalls
        if (count == null || count < 1 || resources.stateAt(after).pokeBalls != count ||
            track.appearanceStartAt(before) != track.appearanceStartAt(after) ||
            playbackKnockouts.any {
                it.side == side && it.recordedAtNanos in gap &&
                    it.appearanceAtNanos == track.appearanceStartAt(before)
            }) return null
        val previous = playbackCombatant(side, before) ?: return null
        val confirmed = playbackCombatant(side, after) ?: return null
        return previous.takeIf { it.identityEstablishedAtNanos <= before && !it.isFainted && !confirmed.isFainted &&
            it.defeatedAtNanos == null && confirmed.defeatedAtNanos == null && it.speciesId != null &&
            it.speciesId == confirmed.speciesId && it.speciesName == confirmed.speciesName }
    }

    private fun applyFinishingChargeAssociation(side: String, combatant: ReplayCombatant?, cursor: Long): ReplayCombatant? {
        combatant ?: return null
        val link = finishingChargeAssociations.singleOrNull {
            it.recipientSide == side && cursor >= it.faintPoseAt() && cursor < (it.replacementAtNanos ?: Long.MAX_VALUE) &&
                identityTrackFor(side).appearanceStartAt(cursor) == it.recipientAppearanceAtNanos
        } ?: return combatant
        return combatant.copy(isFainted = true, faintedAtNanos = link.faintSourceAtNanos,
            knockoutPresentationAtNanos = link.faintPoseAt(),
            knockoutFinishByNanos = link.replacementAtNanos?.minus(100_000_000L),
            knockoutBasis = link.basis, knockoutSourceArticleIds = link.evidenceArticleIds,
            finishingChargeAssociation = link)
    }

    /** Delay only the pose when an incoming charge is already in flight at the recorded KO. */
    private fun alignKnockoutPose(side: String, combatant: ReplayCombatant?, cursor: Long): ReplayCombatant? {
        combatant ?: return null
        if (combatant.finishingChargeAssociation != null ||
            knockoutForCombatant(side, combatant, cursor, playbackKnockouts)?.timing is ReplayFaintTiming.Cry) return combatant
        val recordedAt = combatant.faintedAtNanos ?: combatant.defeatedAtNanos ?: return combatant
        val presentationAt = combatant.knockoutPresentationAtNanos ?: recordedAt
        val incoming = recordedChargedMoveUses.lastOrNull { use ->
            use.side.isBattleSide() && use.side != side && use.isCompleted &&
                presentationAt in use.animationAtNanos..use.impactAtNanos &&
                combatantFor(side, use.animationAtNanos)?.speciesName == combatant.speciesName
        }
        val aligned = maxOf(presentationAt, incoming?.impactAtNanos ?: presentationAt)
        return combatant.copy(knockoutPresentationAtNanos = aligned)
    }

    private fun replayHpAt(side: String, combatant: ReplayCombatant, cursor: Long): ReplayHpState? {
        val visualFinish = reviewedReceivingFinishFor(side, appearanceAt(side, cursor))
        if (visualFinish != null && cursor >= visualFinish.orangeFrames.first) {
            return if (cursor in visualFinish.orangeFrames)
                ReplayHpState(0f, damageTrailFraction = visualFinish.orangeFraction, damageTimingReconstructed = true)
            else null
        }
        val archivedVisual = archivedChargeVisualAt(side, cursor)
        val firstDamage = archivedVisual?.firstDamageAtNanos
        if (firstDamage != null && cursor >= firstDamage) {
            if (archivedVisual.departureVisual?.let { cursor >= it.startedAtNanos } == true) return null
            if (cursor < requireNotNull(archivedVisual.orangeDisplayUntilNanos)) {
                val filled = 0f.takeIf { archivedVisual.orangeHasVerifiedEmptyRemainder }
                return ReplayHpState(filled, damageTrailFraction = archivedVisual.orangeFraction)
            }
            if (archivedVisual.emptyAtNanos?.let { cursor >= it } == true) return ReplayHpState(0f)
        }
        val recordedKo = combatant.faintedAtNanos ?: combatant.defeatedAtNanos
        val poseAt = combatant.knockoutPresentationAtNanos ?: recordedKo
        val waitingForImpact = poseAt != null && cursor < poseAt
        val track = if (side == "PLAYER") playerHpTrack else opponentHpTrack
        val identities = if (side == "PLAYER") playerIdentityTrack else opponentIdentityTrack
        val sampleAt = if (waitingForImpact && recordedKo != null) minOf(cursor, recordedKo - 1) else cursor
        if (!waitingForImpact && combatant.defeatedAtNanos != null && !combatant.isFainted) return null
        if (!waitingForImpact && combatant.isFainted && poseAt != null && cursor - poseAt < 350_000_000L) {
            val beforeAt = minOf(recordedKo!!, poseAt) - 1
            val before = track.stateAt(beforeAt, identities.hpAppearancesAt(beforeAt), false, matchStartNanos)
            return ReplayHpState(0f, damageTrailFraction = before.filledFraction?.takeIf { it > 0f },
                borderPulse = cursor - poseAt < 180_000_000L, damageTimingReconstructed = poseAt != recordedKo)
        }
        return track.stateAt(sampleAt, identities.hpAppearancesAt(sampleAt), combatant.isFainted && !waitingForImpact, matchStartNanos)
    }

    /**
     * Builds exact Nice/Great/Excellent instants from accepted patterns. Older
     * archives can be repaired in memory from their retained short pulses and
     * charge-move cues; the archive itself and its raw evidence stay unchanged.
     */
    private fun reconstructQteMilestones(): Map<String, List<ReplayQteMilestone>> {
        val sequences = linkedMapOf<String, List<ReplayQteMilestone>>()
        val usedPulseIds = mutableSetOf<String>()

        actionArticles.forEach { article ->
            val vibration = article.payload as? ArchivedChargeMoveQteVibrationPatternInferred
                ?: return@forEach
            val expectedCount = vibration.pulseCount.coerceIn(1, QTE_MILESTONE_LABELS.size)
            val linkedPulses = article.predecessorIds
                .mapNotNull(replayArticlesById::get)
                .filter { it.payload is ArchivedDeviceMotionPulseMeasured }
                .filter { matchEndNanos == null || it.monotonicTimeNanos!! < matchEndNanos }
                .sortedBy { it.monotonicTimeNanos }
                .take(expectedCount)
            if (linkedPulses.size < expectedCount) return@forEach
            sequences[article.articleId] = linkedPulses.toMilestones(vibration.side)
            usedPulseIds += linkedPulses.map { it.articleId }
        }

        val getReadyCues = actionArticles.filter(::isReplayGetReadyCue)
        val chargeMoveCues = actionArticles.filter { it.payload is ArchivedChargeMoveUsedAnnounced }
        val namedAnnouncements = reconstructNamedChargedMoveAnnouncements()
        chargeMoveCues.forEach { closingCue ->
            val closingAt = closingCue.monotonicTimeNanos ?: return@forEach
            val alreadyCovered = sequences.values.flatten().any { milestone ->
                milestone.atNanos in (closingAt - REPLAY_QTE_CLOSE_ASSOCIATION_NANOS)..closingAt
            }
            if (alreadyCovered) return@forEach
            val getReady = replayArticles.lastOrNull { cue ->
                cue.monotonicTimeNanos!! in (closingAt - REPLAY_QTE_WINDOW_NANOS)..closingAt &&
                    (isReplayGetReadyCue(cue) || isReplayAttackIncomingCue(cue))
            }?.takeIf(::isReplayGetReadyCue)
            val namedSides = actionArticles.mapNotNull { article ->
                (article.payload as? ArchivedChargedMoveEnergySpent)?.side?.takeIf {
                    sameChargeAnnouncementEpisode(article.monotonicTimeNanos!!, closingAt)
                }
            } + namedAnnouncements.filter { sameChargeAnnouncementEpisode(it.animationAtNanos, closingAt) }.map { it.side }
            // Accelerometer pulses alone cannot attribute a generic "used" cue
            // to the player. An opponent's charge never contains our bubble QTE.
            if ("OPPONENT" in namedSides || (getReady == null && namedSides.distinct() != listOf("PLAYER"))) return@forEach
            val start = getReady?.monotonicTimeNanos ?: (closingAt - REPLAY_QTE_WINDOW_NANOS)
            val selected = latestPlausibleQteRun(
                shortReplayMotionPulses(usedPulseIds).filter { pulse ->
                    pulse.monotonicTimeNanos?.let { it in start..closingAt } == true
                }
            ).takeLast(QTE_MILESTONE_LABELS.size)
            val minimum = if (getReady != null) 1 else QTE_MILESTONE_LABELS.size
            if (selected.size < minimum) return@forEach
            sequences["reconstructed:${closingCue.articleId}"] = selected.toMilestones("PLAYER", inferredFromUnlinkedMotion = true)
            usedPulseIds += selected.map { it.articleId }
        }

        // A Get Ready cue and all three physical milestones are sufficient even
        // if the closing announcement witness did not survive in an old archive.
        // A result closes the opportunity, so motion after it cannot complete
        // an otherwise unsupported pre-result pulse run.
        getReadyCues.forEach { cue ->
            val cueAt = cue.monotonicTimeNanos ?: return@forEach
            val incomingAt = actionArticles.firstOrNull { it.monotonicTimeNanos!! > cueAt && isReplayAttackIncomingCue(it) }
                ?.monotonicTimeNanos
            val end = minOf(cueAt + REPLAY_QTE_WINDOW_NANOS, incomingAt ?: Long.MAX_VALUE,
                matchEndNanos ?: Long.MAX_VALUE)
            val alreadyCovered = sequences.values.flatten().any { milestone ->
                milestone.atNanos in cueAt..(cueAt + REPLAY_QTE_WINDOW_NANOS)
            }
            if (alreadyCovered) return@forEach
            val selected = latestPlausibleQteRun(
                shortReplayMotionPulses(usedPulseIds).filter { pulse ->
                    pulse.monotonicTimeNanos?.let { it in cueAt until end } == true
                }
            ).takeLast(QTE_MILESTONE_LABELS.size)
            if (selected.size < QTE_MILESTONE_LABELS.size) return@forEach
            sequences["reconstructed:${cue.articleId}"] = selected.toMilestones("PLAYER", inferredFromUnlinkedMotion = true)
            usedPulseIds += selected.map { it.articleId }
        }
        // A retained grade is independently useful when the earlier Get Ready
        // and later used-move banner were missed. Its exact source instant and
        // label are known; no earlier grades, haptics, move or hit are implied.
        actionArticles.forEach { article ->
            val grade = replayQteProgressGrade(article) ?: return@forEach
            val at = article.monotonicTimeNanos ?: return@forEach
            sequences["progress:${article.articleId}"] = listOf(
                ReplayQteMilestone(at, grade, "PLAYER", hapticSupported = false))
        }
        return sequences.mapValues { (_, milestones) ->
            milestones.filter { matchEndNanos == null || it.atNanos < matchEndNanos }
        }
    }

    private fun shortReplayMotionPulses(usedPulseIds: Set<String>): List<ArchivedRealityArticle> =
        actionArticles.filter { article ->
            if (article.articleId in usedPulseIds) return@filter false
            val pulse = article.payload as? ArchivedDeviceMotionPulseMeasured ?: return@filter false
            pulse.durationNanos in REPLAY_QTE_MIN_PULSE_NANOS..REPLAY_QTE_MAX_PULSE_NANOS
        }

    private fun latestPlausibleQteRun(source: List<ArchivedRealityArticle>): List<ArchivedRealityArticle> {
        var run = mutableListOf<ArchivedRealityArticle>()
        source.sortedBy { it.monotonicTimeNanos }.forEach { pulse ->
            val at = pulse.monotonicTimeNanos ?: return@forEach
            val previousAt = run.lastOrNull()?.monotonicTimeNanos
            when {
                previousAt == null -> run += pulse
                at - previousAt < REPLAY_QTE_MIN_INTER_PULSE_NANOS -> run[run.lastIndex] = pulse
                at - previousAt <= REPLAY_QTE_MAX_INTER_PULSE_NANOS -> run += pulse
                else -> run = mutableListOf(pulse)
            }
            while (run.size > QTE_MILESTONE_LABELS.size) run.removeAt(0)
        }
        return run
    }

    private fun List<ArchivedRealityArticle>.toMilestones(side: String, inferredFromUnlinkedMotion: Boolean = false): List<ReplayQteMilestone> =
        take(QTE_MILESTONE_LABELS.size).mapIndexed { index, pulse ->
            ReplayQteMilestone(
                atNanos = requireNotNull(pulse.monotonicTimeNanos),
                label = QTE_MILESTONE_LABELS[index],
                side = side,
                inferredFromUnlinkedMotion = inferredFromUnlinkedMotion,
            )
        }

    /** Display-only projection: retained pulse/grade clocks and haptics are unchanged. */
    private fun highestSupportedQteMilestones(): List<ReplayQteMilestone> {
        data class Episode(
            val chargeIndex: Int,
            val openingAt: Long?,
            val resumedFastMoveAt: Long?,
            val playerAppearanceAt: Long?,
            val opponentAppearanceAt: Long?,
        )
        val highestByEpisode = mutableMapOf<Episode, Int>()
        return replayQteMilestones.sortedWith(compareBy<ReplayQteMilestone> { it.atNanos }
            .thenByDescending { QTE_MILESTONE_LABELS.indexOf(it.label) }).filter { milestone ->
            val charge = sourceChargedMoveUses.withIndex().filter { (_, use) ->
                use.side == milestone.side && milestone.atNanos >= use.preparationAtNanos &&
                    if (use.isCompleted) milestone.atNanos <= use.impactAtNanos
                    else milestone.atNanos < use.animationAtNanos
            }.maxWithOrNull(compareBy<IndexedValue<ReplayChargedMoveUse>> { it.value.preparationAtNanos }
                .thenBy { it.index }) ?: return@filter false
            val preparationAt = charge.value.preparationAtNanos
            // Fresh preparation or ordinary play marks a new episode even if
            // an older accepted aggregate pattern overlaps that boundary.
            val openingAt = actionArticles.lastOrNull { article ->
                article.monotonicTimeNanos!! in preparationAt..milestone.atNanos &&
                    if (milestone.side == "PLAYER") isReplayGetReadyCue(article)
                    else isReplayAttackIncomingCue(article)
            }?.monotonicTimeNanos
            val resumedAt = actionArticles.lastOrNull { article ->
                article.monotonicTimeNanos!! in preparationAt..milestone.atNanos &&
                    article.payload is ArchivedFastMoveUseObserved && hpEvidence.accepts(article)
            }?.monotonicTimeNanos
            val episode = Episode(charge.index, openingAt, resumedAt,
                playerIdentityTrack.appearanceStartAt(milestone.atNanos),
                opponentIdentityTrack.appearanceStartAt(milestone.atNanos))
            val level = QTE_MILESTONE_LABELS.indexOf(milestone.label)
            if (level <= (highestByEpisode[episode] ?: -1)) false else {
                highestByEpisode[episode] = level
                true
            }
        }
    }


    private fun payloadLabel(payload: Any): String = when (payload) {
        is ArchivedMatchResultMusicMeasured -> "RESULT MUSIC: ${payload.theme}"
        is ArchivedMatchResultMusicCompared -> "RESULT MUSIC ${if (payload.agrees) "AGREES" else "CONFLICTS"}: ${payload.recordedResult}"
        is ArchivedStatChangeSoundMeasured -> "STAT SOUND: ${payload.cue.replace('_', ' ')}"
        is ArchivedStatChangeObserved -> "STAT CHANGE: ${payload.affectedSide ?: "SIDE UNCONFIRMED"} ${payload.stat} ${if (payload.direction > 0) "↑" else "↓"}" +
            payload.moveName?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
        is ArchivedPokemonIdentified -> "SPECIES: ${BattleSpeciesDisplay.name(payload.species)}"
        is ArchivedBattleCryCandidatesMeasured -> "BATTLE CRY CANDIDATE"
        is ArchivedActivePokemonFaintedWitnessed -> "FAINTED: ${payload.speciesName?.let(BattleSpeciesDisplay::name) ?: payload.side}"
        is ArchivedMatchEnded -> "MATCH ENDED: ${payload.result}"
        is ArchivedFastMoveIdentified -> "FAST MOVE: ${payload.moveName}"
        is ArchivedFastMoveEnergyDerived -> "FAST ENERGY: ${payload.moveName}"
        is ArchivedPlayerTeamSlotConfigured -> "CURRENT TEAM [${payload.slot}]: ${BattleSpeciesDisplay.name(payload.speciesName)} / ${payload.fastMoveName}"
        is ArchivedActiveHpBarMotionCadenceMeasured -> "FAST MOVE MOTION: ${payload.movingSide}"
        is ArchivedPlayerChargeMoveEnergyFillIncreased -> "PLAYER ENERGY FILL INCREASED"
        is ArchivedPlayerChargeMoveEnergyFillCadenceMeasured -> "PLAYER ENERGY FILL CADENCE"
        is ArchivedActiveHpBarBorderPulseObserved -> "FAST MOVE HIT: ${oppositeSide(payload.damagedBarSide)}"
        is ArchivedHpBarBorderPulse -> "HP BORDER PULSE: ${payload.barSide} ${payload.status}"
        is ArchivedActiveHpBarDamageTickMeasured -> "HP LOSS: ${payload.damagedSide} -${(payload.lostFraction * 100).toInt()}%"
        is ArchivedFastMoveRecipientVisualArtifactMeasured -> "FAST MOVE VISUAL: ${oppositeSide(payload.damagedSide)}"
        is ArchivedFastMoveUseObserved -> "FAST MOVE USE: ${payload.attackingSide}"
        is ArchivedFastMoveEffectivenessWitnessed -> "${payload.effectiveness.replace('_', ' ')}${payload.damagedSide?.let { " ON $it" }.orEmpty()}"
        is ArchivedChargedMoveEnergySpent -> "CHARGED ENERGY: ${payload.moveName} -${payload.energyCost}"
        is ArchivedDeviceMotionPulseMeasured -> "DEVICE MOTION PULSE"
        is ArchivedChargeMoveQteVibrationPatternInferred -> "CHARGE MOVE QTE: ${payload.pulseCount} PULSES"
        else -> payload::class.simpleName.orEmpty().replace("Archived", "")
    }

    private fun applyFinishingFastAssociation(side: String, combatant: ReplayCombatant?, cursor: Long): ReplayCombatant? {
        combatant ?: return null
        val link = finishingFastMoveAssociations.singleOrNull {
            it.recipientSide == side && cursor >= it.faintPoseAt() &&
                identityTrackFor(side).appearanceStartAt(cursor) == it.recipientAppearanceAtNanos &&
                TeamRosterSpeciesAttributor.speciesKey(it.recipientSpeciesName) ==
                    TeamRosterSpeciesAttributor.speciesKey(combatant.speciesName)
        } ?: return combatant
        if ((link.basis in ReplayLastOpponentFastFinish.bases || link.basis == ReplayMissingTickFinish.BASIS) && presentedKnockouts.none {
                it.side == side && it.appearanceAtNanos == link.recipientAppearanceAtNanos }) {
            return combatant.copy(isFainted = true, faintedAtNanos = link.faintSourceAtNanos,
                knockoutPresentationAtNanos = link.faintPoseAt(), knockoutBasis = link.basis,
                knockoutSourceArticleIds = link.evidenceArticleIds, finishingFastMoveAssociation = link)
        }
        val knockout = presentedKnockouts.singleOrNull { it.side == side &&
            it.appearanceAtNanos == link.recipientAppearanceAtNanos && it.recordedAtNanos == link.faintSourceAtNanos &&
            (it.replacementAtNanos == null || cursor < it.replacementAtNanos) } ?: return combatant
        return combatant.copy(isFainted = true, faintedAtNanos = knockout.recordedAtNanos,
            knockoutPresentationAtNanos = link.faintPoseAt(), knockoutFinishByNanos = knockout.finishByNanos,
            knockoutBasis = link.basis,
            knockoutSourceArticleIds = link.evidenceArticleIds,
            finishingFastMoveAssociation = link)
    }

    private fun knockoutForCombatant(
        side: String, combatant: ReplayCombatant, cursor: Long, available: List<ReplayKnockout>,
    ) = knockoutTrack.at(side, cursor, available)?.takeIf {
        TeamRosterSpeciesAttributor.speciesKey(it.speciesName) == TeamRosterSpeciesAttributor.speciesKey(combatant.speciesName)
    }

    private fun applyFaintState(
        side: String,
        combatant: ReplayCombatant?,
        cursor: Long,
        available: List<ReplayKnockout> = knockoutTrack.knockouts,
    ): ReplayCombatant? {
        combatant ?: return null
        val faint = knockoutForCombatant(side, combatant, cursor, available)
        if (faint == null) {
            val result = matchResult?.takeIf { it.monotonicTimeNanos!! <= cursor }
                ?: return combatant
            val lost = when ((result.payload as ArchivedMatchEnded).result.uppercase()) {
                "WIN" -> side == "OPPONENT"
                "LOSS" -> side == "PLAYER"
                else -> false
            }
            // The result proves defeat, not its cause (KO, forfeit, timeout).
            // End the loser's pose and hide stale HP without inventing a faint
            // witness, a zero-HP sample, or a Poké Ball count.
            return if (lost) combatant.copy(defeatedAtNanos = result.monotonicTimeNanos) else combatant
        }
        // A persistent team badge can be read again after the faint. That
        // repeated identity does not revive the combatant. Once a replacement
        // species is witnessed, sceneAt() selects that different combatant and
        // this species-specific faint no longer applies.
        // Repeated testimony/badge reads do not restart the KO gesture.
        return combatant.copy(isFainted = true, faintedAtNanos = faint.recordedAtNanos,
            knockoutPresentationAtNanos = faint.presentationAtNanos,
            knockoutFinishByNanos = faint.finishByNanos,
            knockoutBasis = faint.basis ?: if (faint.presentationAtNanos != faint.recordedAtNanos) "FAINT_FIT_BEFORE_REPLACEMENT" else "WITNESSED_FAINT",
            knockoutSourceArticleIds = faint.sourceArticleIds)
    }

    /** All captured attack claims, including ones that do not become decorative cycles. */
    val possibleDamageClaims: List<ReplayPossibleDamageClaim> = ReplayPossibleDamageClaims.collect(timedArticles)

    private fun audioReferencesMissingAt(at: Long): List<String> {
        val actors = listOfNotNull(combatantFor("PLAYER", at), combatantFor("OPPONENT", at))
        if (actors.size != 2 || actors.any { it.speciesId == null ||
                possibleFastMoves[normalizeSpeciesName(it.speciesName)].isNullOrEmpty() ||
                possibleChargedMoves[normalizeSpeciesName(it.speciesName)].isNullOrEmpty() }) return listOf("Unknown active move pool")
        val relevant = (actors.flatMap { actor ->
            possibleFastMoves[normalizeSpeciesName(actor.speciesName)].orEmpty().map { it.name } +
                possibleChargedMoves[normalizeSpeciesName(actor.speciesName)].orEmpty().map { it.name } + "Cry ${actor.speciesId}"
        } + timedArticles.flatMap { a -> when (val p = a.payload) {
            is ArchivedPlayerTeamSlotConfigured -> if (actors.any { normalizeSpeciesName(it.speciesName) == normalizeSpeciesName(p.speciesName) }) p.chargedMoveNames + p.fastMoveName else emptyList()
            is ArchivedFastMoveIdentified -> if (actors.any { normalizeSpeciesName(it.speciesName) == normalizeSpeciesName(p.speciesName) }) listOf(p.moveName) else emptyList()
            is ArchivedChargedMoveEnergySpent -> if (actors.any { normalizeSpeciesName(it.speciesName) == normalizeSpeciesName(p.speciesName) }) listOf(p.moveName) else emptyList()
            else -> emptyList()
        } }).map(::normalizeSpeciesName).toSet()
        val known = (possibleFastMoves.values.flatten() + possibleChargedMoves.values.flatten()).map { normalizeSpeciesName(it.name) }.toSet()
        return audioRecovery.unavailableReferences.filter { missing ->
            normalizeSpeciesName(missing) in relevant || (!missing.startsWith("Cry ") && normalizeSpeciesName(missing) !in known)
        }
    }

    private fun withRecoveredAudioCharges(existing: List<ReplayChargedMoveUse>): List<ReplayChargedMoveUse> {
        val recovered = audioRecovery.charges.mapNotNull { sound ->
            val at = sound.estimatedOnsetNanos
            val side = listOf("PLAYER", "OPPONENT").singleOrNull { side ->
                val actor = combatantFor(side, at) ?: return@singleOrNull false
                !actor.isFainted && possibleChargedMoves[normalizeSpeciesName(actor.speciesName)].orEmpty().any {
                    normalizeSpeciesName(it.name) == normalizeSpeciesName(sound.moveName)
                }
            } ?: return@mapNotNull null
            if (existing.any { it.isCompleted && kotlin.math.abs(it.sourceAtNanos - at) < 5_000_000_000L }) return@mapNotNull null
            if (listOf("PLAYER", "OPPONENT").any { side ->
                identityTrackFor(side).nextAppearanceAfter(at)?.let { it < at + sound.referenceDurationNanos } == true
            }) return@mapNotNull null
            ReplayChargedMoveUse(side, at, sound.fragments.maxOf { it.captureAtNanos }, sound.moveName, 5,
                setOf("RECONSTRUCTED_FROM_ORIGINAL_AUDIO_FRAGMENTS"),
                visualDurationNanos = sound.referenceDurationNanos,
                articleIds = sound.fragments.map { it.articleId }.toSet())
        }
        return (existing + recovered).sortedBy { it.animationAtNanos }
    }

    /**
     * A completed archive can combine the early Get Ready cue, later haptic
     * pattern, and named charge-move announcement. The strongest later evidence
     * selects the animation instant while every supporting kind stays visible.
     */
    private fun reconstructChargedMoveUses(): List<ReplayChargedMoveUse> {
        val reviewed = reviewedVideoCharges()
        val named = reconstructNamedChargedMoveAnnouncements().filterNot { use ->
            reviewed.any { review -> review.side == use.side && sameChargeAnnouncementEpisode(review.sourceAtNanos, use.sourceAtNanos) }
        } + reviewed.filterNot { use -> actionArticles.any {
            (it.payload as? ArchivedChargedMoveEnergySpent)?.let { spend -> spend.side == use.side &&
                spend.moveName.equals(use.moveName, true) && sameChargeAnnouncementEpisode(it.monotonicTimeNanos!!, use.sourceAtNanos) } == true
        } }
        val recorded = recordedBannerPerformances()
        val recoveredAnnouncements = named.map { use ->
            val performance = recorded.singleOrNull { it.side == use.side && it.moveName.equals(use.moveName, true) &&
                sameChargeAnnouncementEpisode(it.sourceAtNanos, use.sourceAtNanos) }
            if (performance == null) use else use.copy(articleIds = use.articleIds + performance.articleIds)
        } + recorded.filter { performance -> named.none { sameChargeAnnouncementEpisode(it.sourceAtNanos, performance.sourceAtNanos) } }
        val evidence = actionArticles.mapNotNull { article ->
            val atNanos = article.monotonicTimeNanos ?: return@mapNotNull null
            if (replayQteProgressGrade(article) != null) {
                return@mapNotNull ReplayChargedMoveUse(
                    "PLAYER", atNanos, atNanos, null, 1, setOf("QTE_PROGRESS_TEXT"),
                    articleIds = setOf(article.articleId))
            }
            if (isReplayGetReadyCue(article)) {
                val selected = selectedPlayerChargeAt(atNanos)
                val transition = chargeTransitions.forCue(article)
                return@mapNotNull ReplayChargedMoveUse(
                    "PLAYER", atNanos, atNanos, selected, 1,
                    setOf("GET_READY") + (if (selected != null) setOf("PLAYER_BUTTON_LABEL_AND_TOUCH") else emptySet()) +
                        listOfNotNull(transition?.basis),
                    preparationAtNanos = transition?.presentationAtNanos ?: atNanos,
                    transition = transition,
                    articleIds = setOf(article.articleId),
                )
            }
            if (isReplayAttackIncomingCue(article)) {
                val shieldPrompt = isReplayShieldPromptCue(article)
                val transition = chargeTransitions.forCue(article)
                return@mapNotNull ReplayChargedMoveUse(
                    side = "OPPONENT",
                    animationAtNanos = atNanos,
                    lastEvidenceAtNanos = atNanos,
                    moveName = null,
                    anchorPriority = 1,
                    evidenceKinds = setOf(if (shieldPrompt) "SHIELD_PROMPT" else "ATTACK_INCOMING") +
                        listOfNotNull(transition?.basis),
                    preparationAtNanos = transition?.presentationAtNanos ?: atNanos,
                    shieldPromptAtNanos = atNanos.takeIf { shieldPrompt },
                    transition = transition,
                    articleIds = setOf(article.articleId),
                )
            }
            when (val payload = article.payload) {
                is ArchivedChargeMoveQteVibrationPatternInferred -> ReplayChargedMoveUse(
                    side = payload.side,
                    animationAtNanos = atNanos,
                    lastEvidenceAtNanos = atNanos,
                    moveName = null,
                    anchorPriority = 2,
                    evidenceKinds = setOf("QTE_VIBRATION_PATTERN"),
                    articleIds = setOf(article.articleId),
                )
                is ArchivedChargedMoveEnergySpent -> ReplayChargedMoveUse(
                    side = payload.side,
                    animationAtNanos = atNanos,
                    lastEvidenceAtNanos = atNanos,
                    moveName = payload.moveName,
                    anchorPriority = 3,
                    evidenceKinds = setOf("NAMED_CHARGED_MOVE"),
                    articleIds = setOf(article.articleId),
                )
                ArchivedChargeMoveUsedAnnounced -> {
                    // Older recordings can prove a charge happened without
                    // resolving its performer. Keep that sequence visible in
                    // the centre; never assign it to the player by default.
                    if (recoveredAnnouncements.any { sameChargeAnnouncementEpisode(it.animationAtNanos, atNanos) } || actionArticles.any {
                            it.payload is ArchivedChargedMoveEnergySpent &&
                                sameChargeAnnouncementEpisode(it.monotonicTimeNanos!!, atNanos)
                        }) null else ReplayChargedMoveUse(
                        replayArticles.lastOrNull {
                            it.monotonicTimeNanos!! in (atNanos - CHARGE_MOVE_PREPARATION_MAX_NANOS) until atNanos &&
                                (isReplayPlayerChargeCue(it) || isReplayAttackIncomingCue(it))
                        }?.let { if (isReplayAttackIncomingCue(it)) "OPPONENT" else "PLAYER" } ?: "UNKNOWN",
                        atNanos, atNanos, null, 3, setOf("CHARGED_MOVE_ANNOUNCEMENT"),
                        articleIds = setOf(article.articleId),
                    )
                }
                else -> null
            }
        }.plus(recoveredAnnouncements).sortedBy { it.animationAtNanos }

        return evidence.groupBy { it.side }.values.flatMap { sideEvidence ->
            sideEvidence.fold(mutableListOf<ReplayChargedMoveUse>()) { merged, current ->
                // A pattern may begin after its charge announcement. Its original cue
                // identifies that episode even if another preparation has since begun.
                if ("QTE_VIBRATION_PATTERN" in current.evidenceKinds) {
                    val pattern = current.articleIds.singleOrNull()?.let(replayArticlesById::get)
                    val cues = pattern?.predecessorIds.orEmpty().mapNotNull(replayArticlesById::get)
                        .filter { isReplayGetReadyCue(it) || it.payload is ArchivedChargedMoveEnergySpent ||
                            it.payload is ArchivedChargeMoveUsedAnnounced }.map { it.articleId }
                    val owner = merged.indices.singleOrNull { i ->
                        merged[i].anchorPriority >= 3 && cues.any(merged[i].articleIds::contains)
                    }
                    if (owner != null) {
                        val charge = merged[owner]
                        merged[owner] = charge.copy(evidenceKinds = charge.evidenceKinds + current.evidenceKinds,
                            articleIds = charge.articleIds + current.articleIds)
                        return@fold merged
                    }
                }
                val previous = merged.lastOrNull()
                val progressInterrupted = previous != null &&
                    ("QTE_PROGRESS_TEXT" in previous.evidenceKinds || "QTE_PROGRESS_TEXT" in current.evidenceKinds) &&
                    (actionArticles.any { it.monotonicTimeNanos!! in (previous.lastEvidenceAtNanos + 1)..current.animationAtNanos &&
                        interruptsProgressPreparation(it) } || listOfNotNull(
                        playerIdentityTrack.nextAppearanceAfter(previous.lastEvidenceAtNanos),
                        opponentIdentityTrack.nextAppearanceAfter(previous.lastEvidenceAtNanos),
                    ).any { it <= current.animationAtNanos })
                if (previous != null && previous.anchorPriority >= 3 &&
                    "QTE_PROGRESS_TEXT" in current.evidenceKinds &&
                    current.animationAtNanos - previous.animationAtNanos in 0..750_000_000L &&
                    !progressInterrupted) {
                    // The grade can linger as the used-move banner fades in.
                    // Preserve its text without reopening a completed sequence.
                    merged[merged.lastIndex] = previous.copy(
                        lastEvidenceAtNanos = maxOf(previous.lastEvidenceAtNanos, current.lastEvidenceAtNanos),
                        evidenceKinds = previous.evidenceKinds + current.evidenceKinds,
                        articleIds = previous.articleIds + current.articleIds)
                } else if (
                    previous != null &&
                    previous.anchorPriority < 3 && !progressInterrupted &&
                    (current.animationAtNanos - (previous.transition?.cueAtNanos ?: previous.preparationAtNanos) <=
                        CHARGE_MOVE_PREPARATION_MAX_NANOS || canCloseOpponentShieldWindow(previous, current))
                ) {
                    val replaceAnchor = current.anchorPriority > previous.anchorPriority
                    merged[merged.lastIndex] = previous.copy(
                        animationAtNanos = if (replaceAnchor) current.animationAtNanos else previous.animationAtNanos,
                        lastEvidenceAtNanos = maxOf(previous.lastEvidenceAtNanos, current.lastEvidenceAtNanos),
                        moveName = current.moveName ?: previous.moveName,
                        anchorPriority = maxOf(previous.anchorPriority, current.anchorPriority),
                        evidenceKinds = previous.evidenceKinds + current.evidenceKinds,
                        shieldPromptAtNanos = previous.shieldPromptAtNanos ?: current.shieldPromptAtNanos,
                        transition = previous.transition ?: current.transition,
                        sourceAtNanos = if (replaceAnchor) current.sourceAtNanos else previous.sourceAtNanos,
                        articleIds = previous.articleIds + current.articleIds,
                    )
                } else {
                    merged += current
                }
                merged
            }
        }.sortedBy { it.animationAtNanos }.let { mergedUses -> mergedUses.mapIndexed { index, use ->
            if (use.anchorPriority < 3) {
                // An opening cue without a closing announcement still gets a
                // bounded charge-up. No grade, move name or impact is invented.
                val maximumEnd = use.shieldPromptAtNanos?.plus(OPPONENT_QTE_ESTIMATE_NANOS)
                    ?: ((use.transition?.cueAtNanos ?: use.preparationAtNanos) + CHARGE_MOVE_PREPARATION_MAX_NANOS)
                // Progress text proves only an in-progress phase. A subsequent
                // accepted action or identity boundary closes this display hint;
                // it cannot turn ordinary play into an extra ten-second QTE.
                val hasVisiblePreparation = "QTE_PROGRESS_TEXT" in use.evidenceKinds || use.shieldPromptAtNanos != null
                val nextAction = if (hasVisiblePreparation) actionArticles.firstOrNull {
                    it.monotonicTimeNanos!! > use.lastEvidenceAtNanos &&
                        (interruptsProgressPreparation(it) || isReplayConnectionInterruption(it) ||
                            it.payload is ArchivedObservationRestartedByUser ||
                            it.payload is ArchivedActivePokemonFaintedWitnessed)
                }?.monotonicTimeNanos else null
                val nextEntry = if (hasVisiblePreparation) listOfNotNull(
                    playerIdentityTrack.nextAppearanceAfter(use.lastEvidenceAtNanos),
                    opponentIdentityTrack.nextAppearanceAfter(use.lastEvidenceAtNanos),
                ).minOrNull() else null
                use.copy(animationAtNanos = minOf(maximumEnd, nextAction ?: Long.MAX_VALUE, nextEntry ?: Long.MAX_VALUE),
                    evidenceKinds = use.evidenceKinds + "OPEN_CHARGE_SEQUENCE")
            } else if (use.preparationAtNanos < use.animationAtNanos) use else {
                // Completed-record presentation can bridge an unobserved QTE
                // only after the last recorded attack and within ten seconds.
                // These bounds are not a new witnessed start time.
                val lower = maxOf(recordedOpeningNanos ?: startNanos,
                    use.animationAtNanos - CHARGE_MOVE_PREPARATION_MAX_NANOS)
                val lastAttack = recordedFastMoveUses.lastOrNull {
                    it.observedAtNanos in lower until use.animationAtNanos
                }?.observedAtNanos?.plus(FAST_MOVE_VISUAL_NANOS) ?: lower
                val previousCharge = mergedUses.take(index).lastOrNull {
                    it.anchorPriority == 3
                }?.animationAtNanos?.plus(CHARGE_MOVE_VISUAL_NANOS) ?: lower
                // A badge or announcement can confirm the same actor again at release.
                // Bound inferred preparation by the appearance or its last unresolved gap.
                val entry = if (use.side.isBattleSide()) identityTrackFor(use.side)
                    .hpAppearancesAt(use.animationAtNanos).lastOrNull()?.start ?: lower else lower
                val start = maxOf(lower, lastAttack, previousCharge, entry).coerceAtMost(use.animationAtNanos)
                use.copy(preparationAtNanos = start, evidenceKinds = use.evidenceKinds + "RECONSTRUCTED_PREPARATION")
            }
        } }
    }

    /** Attack Incoming can precede shield choice. Link a late announcement only inside the same exchange. */
    private fun canCloseOpponentShieldWindow(open: ReplayChargedMoveUse, completed: ReplayChargedMoveUse): Boolean {
        val prompt = open.shieldPromptAtNanos ?: return false
        val end = completed.animationAtNanos
        if (completed.side != "OPPONENT" || completed.anchorPriority < 3 ||
            end - prompt !in 0..CHARGE_MOVE_PREPARATION_MAX_NANOS) return false
        if (listOf(playerIdentityTrack, opponentIdentityTrack).any {
                it.nextAppearanceAfter(prompt)?.let { entry -> entry <= end } == true
            }) return false
        return actionArticles.none {
            it.monotonicTimeNanos!! in (prompt + 1) until end && (
                isReplayGetReadyCue(it) || isReplayConnectionInterruption(it) ||
                    it.payload is ArchivedObservationRestartedByUser || it.payload is ArchivedMatchEnded ||
                    it.payload is ArchivedActivePokemonFaintedWitnessed ||
                    it.payload is ArchivedFastMoveUseObserved ||
                    (it.payload as? ArchivedChargedMoveEnergySpent)?.side == "PLAYER")
        }
    }

    private fun interruptsProgressPreparation(article: ArchivedRealityArticle): Boolean =
        (article.payload is ArchivedFastMoveUseObserved && hpEvidence.accepts(article)) ||
            isReplayAttackIncomingCue(article) || isReplayGetReadyCue(article) ||
            (article.payload as? ArchivedChargedMoveEnergySpent)?.side == "OPPONENT"

    /** An aligned peer banner can arrive just after our projectile has left the screen. */
    internal fun alreadyPresentsPairedCharge(peer: PairedReplayObservation, at: Long): Boolean {
        val species = peer.species ?: return false
        val move = peer.moveName ?: return false
        val side = peer.side
        if (!side.isBattleSide() || peer.kind != PairedReplayObservation.Kind.CHARGED_MOVE) return false
        return recordedChargedMoveUses.singleOrNull { use ->
            use.isCompleted && use.side == side && move.equals(use.moveName, ignoreCase = true) &&
                abs(use.sourceAtNanos - at) <= CHARGE_MOVE_VISUAL_NANOS &&
                sameChargeAnnouncementEpisode(use.sourceAtNanos, at) &&
                combatantFor(side, use.sourceAtNanos)?.speciesName?.let(::normalizeSpeciesName) == normalizeSpeciesName(species) &&
                listOf(side, oppositeSide(side)).all { owner ->
                    val track = identityTrackFor(owner)
                    track.hpAppearancesAt(use.sourceAtNanos).lastOrNull() == track.hpAppearancesAt(at).lastOrNull()
                }
        } != null
    }

    /** A lingering announcement is supporting text, not another completed attack.
     * A fresh preparation starts a new episode even when the same move is reused.
     * Accepted energy-spend Articles themselves remain independent uses.
     */
    private fun sameChargeAnnouncementEpisode(firstAt: Long, secondAt: Long): Boolean {
        if (abs(firstAt - secondAt) > CHARGE_ANNOUNCEMENT_REPEAT_NANOS) return false
        val from = minOf(firstAt, secondAt)
        val to = maxOf(firstAt, secondAt)
        return replayArticles.none {
            it.monotonicTimeNanos!! > from && it.monotonicTimeNanos!! <= to &&
                (isReplayGetReadyCue(it) || isReplayAttackIncomingCue(it))
        }
    }

    /** Restore the specific announcement occurrence identified live, including its original crop.
     * Revisions are in custody order. Repeated sightings of one banner describe one performance. */
    private fun recordedBannerPerformances(): List<ReplayChargedMoveUse> {
        val latest = finishingCreditRows.associateBy { (it.payload as ArchivedFinishingHitCredited).faintArticleId }
        if (latest.isEmpty()) return emptyList()
        val ledger = archive.articles.associateBy { it.articleId }
        return latest.values.mapNotNull { article ->
            val hit = article.payload as ArchivedFinishingHitCredited
            if (!hit.valid || hit.moveKind != "CHARGED" || hit.attackingSide != "PLAYER" || hit.damagedSide != "OPPONENT" ||
                hit.basis !in LiveFinishingHitResolver.BANNER_BASES) return@mapNotNull null
            val refs = article.evidenceReferences.orEmpty().toSet()
            val banner = replayArticlesById[hit.moveArticleId] ?: return@mapNotNull null
            val at = banner.monotonicTimeNanos ?: return@mapNotNull null
            if (banner.articleId !in refs || hit.faintArticleId !in refs || hit.cryArticleId !in refs ||
                banner.sourceId != "ANNOUNCEMENT_WITNESS" || banner.payload !is ArchivedRawText ||
                at != hit.moveSourceAtNanos || !hit.attackerSpeciesName.equals(combatantFor(hit.attackingSide, at)?.speciesName, true)) return@mapNotNull null
            val loss = ledger[hit.faintArticleId]?.payload as? ArchivedActivePokemonFaintedWitnessed ?: return@mapNotNull null
            val cry = replayArticlesById[hit.cryArticleId]?.payload as? ArchivedBattleCryLocalized ?: return@mapNotNull null
            if (loss.side != hit.damagedSide || loss.speciesId != cry.speciesId || !loss.speciesName.equals(hit.recipientSpeciesName, true)) return@mapNotNull null
            val cue = refs.mapNotNull(replayArticlesById::get).singleOrNull { it.payload == ArchivedChargeMoveUsedAnnounced &&
                it.monotonicTimeNanos == at } ?: return@mapNotNull null
            if (actionArticles.any { it.payload is ArchivedChargedMoveEnergySpent && sameChargeAnnouncementEpisode(at, it.monotonicTimeNanos!!) }) return@mapNotNull null
            ReplayChargedMoveUse(hit.attackingSide, at, at, hit.moveName, 3, setOf("LIVE_RESOLVED_ANNOUNCEMENT"),
                articleIds = setOf(banner.articleId, cue.articleId))
        }.distinctBy { it.articleIds }
    }

    private fun reviewedVideoCharges(): List<ReplayChargedMoveUse> {
        val review = checkedVideoReview ?: return emptyList()
        return review.charges.mapNotNull { charge ->
            val banner = replayArticlesById[charge.bannerArticleId] ?: return@mapNotNull null
            val at = banner.monotonicTimeNanos ?: return@mapNotNull null
            val actor = combatantFor("OPPONENT", at) ?: return@mapNotNull null
            if (!actor.speciesName.equals(charge.species, true) ||
                combatantFor("PLAYER", at)?.speciesName.equals(charge.species, true)) return@mapNotNull null
            ReplayChargedMoveUse("OPPONENT", at, at, charge.move, 3,
                setOf("NAMED_CHARGED_MOVE", ReplayVideoReview.CHARGE_BASIS),
                articleIds = setOf(banner.articleId) + banner.evidenceReferences.orEmpty())
        }
    }

    /** Raw announcements remain usable even if live inference missed the energy article. */
    private fun reconstructNamedChargedMoveAnnouncements(): List<ReplayChargedMoveUse> {
        val recovered = mutableListOf<ReplayChargedMoveUse>()
        for (article in actionArticles) {
            if (article.sourceId != "ANNOUNCEMENT_WITNESS") continue
            val text = (article.payload as? ArchivedRawText)?.value ?: continue
            val match = text.lineSequence().mapNotNull { NAMED_MOVE_PATTERN.matchEntire(it.trim()) }
                .singleOrNull() ?: continue
            val at = article.monotonicTimeNanos!!
            val performer = normalizeSpeciesName(match.groupValues[1])
            val combatants = listOf("PLAYER", "OPPONENT").mapNotNull { side ->
                combatantFor(side, at)?.let { side to it }
            }
            val clippedUse = if (performer !in canonicalSpecies && possibleChargedMoves[performer].isNullOrEmpty())
                configuredClippedAnnouncement(article, match, combatants.toMap()) else null
            if (clippedUse != null) {
                if (actionArticles.none {
                        val spend = it.payload as? ArchivedChargedMoveEnergySpent
                        spend?.side == clippedUse.side && sameChargeAnnouncementEpisode(it.monotonicTimeNanos!!, at)
                    } && recovered.none { sameChargeAnnouncementEpisode(it.sourceAtNanos, at) && it.side == clippedUse.side }) {
                    recovered += clippedUse
                }
                continue
            }
            val candidates = combatants.flatMap { (side, combatant) ->
                val pool = possibleChargedMoves[normalizeSpeciesName(combatant.speciesName)].orEmpty()
                val reading = match.groupValues[2]
                // Older OCR sometimes ran a second HUD label into the sentence
                // after its exclamation mark. Only a complete, legal, exactly
                // named move by the visible actor can use that boundary.
                val resolver = com.example.overdex.battle.inference.LegalChargedMoveTextResolver
                val isolated = if (performer == normalizeSpeciesName(combatant.speciesName))
                    resolver.namedAnnouncementReading(reading, pool) else reading
                resolver.bestMatches(isolated, pool).map { Triple(side, combatant, it) }
            }
            val namedSides = combatants.filter {
                TeamRosterSpeciesAttributor.speciesKey(it.second.speciesName) ==
                    TeamRosterSpeciesAttributor.speciesKey(match.groupValues[1])
            }.map { it.first }.toSet()
            val eligible = if (namedSides.isNotEmpty()) candidates.filter { it.first in namedSides } else {
                // A nickname may be resolved by a unique legal move only when
                // both active movepools are known. A missing rival is not exclusion.
                val bothKnown = combatants.size == 2 && combatants.all { (_, combatant) ->
                    possibleChargedMoves[normalizeSpeciesName(combatant.speciesName)]?.isNotEmpty() == true
                }
                candidates.takeIf { bothKnown && performer !in canonicalSpecies && performer !in possibleChargedMoves }
                    .orEmpty()
            }
            var corroboration: ArchivedRealityArticle? = null
            val namedActor = combatants.singleOrNull { it.first in namedSides }
            val repeat = if (eligible.isEmpty() && namedActor != null) {
                repeatFromClippedBanner(article, match, namedActor.first, namedActor.second)?.let {
                    Triple(namedActor.first, namedActor.second, it)
                }
            } else null
            val supported = if (repeat != null) listOf(repeat) else if (eligible.isEmpty() && namedSides == setOf("PLAYER")) {
                val configured = configuredPlayerMembers.singleOrNull {
                    normalizeSpeciesName(it.speciesName) == performer
                } ?: continue
                val reading = normalizeSpeciesName(match.groupValues[2])
                val move = possibleChargedMoves[performer].orEmpty().filter {
                    val name = normalizeSpeciesName(it.name)
                    reading.length >= 7 && name.length == reading.length + 1 && name.startsWith(reading)
                }.distinctBy { it.name }.singleOrNull() ?: continue
                if (configured.chargedMoveNames.none { MoveTextAliases.matches(it, move.name) }) continue
                corroboration = actionArticles.firstOrNull { other ->
                    val otherAt = other.monotonicTimeNanos ?: return@firstOrNull false
                    other.sourceId == article.sourceId && otherAt > at && sameChargeAnnouncementEpisode(at, otherAt) &&
                        (other.payload as? ArchivedRawText)?.value?.lineSequence()?.any {
                            it.trim().equals(text.trim(), ignoreCase = true)
                        } == true
                } ?: continue
                listOf(Triple("PLAYER", combatants.single { it.first == "PLAYER" }.second,
                    com.example.overdex.battle.inference.LegalChargedMoveTextResolver.Match(move, 1, "REPEATED_CONFIGURED_MOVE_PREFIX")))
            } else eligible
            val bestRank = supported.minOfOrNull { it.third.repairRank } ?: continue
            val best = supported.filter { it.third.repairRank == bestRank }
            val phaseProof = if (best.map { it.first }.distinct().size > 1) archivedChargeSideProof(at) else null
            val candidate = (if (phaseProof != null) best.filter { it.first == phaseProof.first } else best)
                .singleOrNull() ?: continue
            val move = candidate.third.move
            if (actionArticles.any {
                    val spent = it.payload as? ArchivedChargedMoveEnergySpent ?: return@any false
                    spent.side == candidate.first &&
                        MoveTextAliases.matches(spent.moveName, move.name) &&
                        sameChargeAnnouncementEpisode(it.monotonicTimeNanos!!, at)
                }) continue
            if (recovered.any { it.side == candidate.first && it.moveName == move.name &&
                    sameChargeAnnouncementEpisode(it.animationAtNanos, at) }) continue
            recovered += ReplayChargedMoveUse(candidate.first, at, at, move.name, 3,
                setOf("NAMED_CHARGED_MOVE", "ARCHIVED_ANNOUNCEMENT_AND_REFERENCE_MOVE") +
                    listOfNotNull("REREAD_FROM_SAVED_ANNOUNCEMENT".takeIf { article.articleId in recoveredEndingAnnouncementIds }) +
                    listOfNotNull(candidate.third.repairBasis) +
                    if (phaseProof != null) setOf("SIDE_FROM_INDEPENDENT_CHARGE_PREPARATION") else emptySet(),
                articleIds = setOf(article.articleId) + phaseProof?.second.orEmpty() + listOfNotNull(corroboration?.articleId))
        }
        return recovered
    }

    /** An equipped name can restore a lost final repeated stroke when the native
     * badge identifies the speaker or the two known active move pools disambiguate it. */
    private fun configuredClippedAnnouncement(
        row: ArchivedRealityArticle, banner: MatchResult, actors: Map<String, ReplayCombatant>,
    ): ReplayChargedMoveUse? {
        val at = row.monotonicTimeNanos!!
        val player = actors["PLAYER"] ?: return null
        val opponent = actors["OPPONENT"] ?: return null
        val alias = banner.groupValues[1].trim()
        if (alias.length < 3 || actors.values.any { it.speciesName.equals(alias, true) } ||
            player.speciesName == opponent.speciesName || player.isFainted) return null
        val reading = banner.value.substring(banner.groups[2]!!.range.first)
        if (reading.contains(" used ", ignoreCase = true)) return null
        val stem = reading.substringBefore('!').trim()
        if (stem.length < 7) return null
        val equipped = configuredPlayerMembers.flatMap { member ->
            member.chargedMoveNames.filter { name ->
                LegalChargedMoveTextResolver.matchesConfiguredBanner(stem, name)
            }.map { member to it }
        }.singleOrNull() ?: return null
        if (!equipped.first.speciesName.equals(player.speciesName, true)) return null
        val cropId = announcementCropId(row) ?: return null
        fun nicknameKey(value: String) = value.filterNot(Char::isWhitespace).lowercase()
        fun missingSymbol(longer: String, shorter: String) = longer.length == shorter.length + 1 &&
            longer.indices.any { i -> !longer[i].isLetterOrDigit() && longer.removeRange(i, i + 1) == shorter }
        val normalizedMove = normalizeSpeciesName(equipped.second)
        val clipped = normalizedMove.endsWith("LL") && normalizeSpeciesName(stem) == normalizedMove.dropLast(1)
        val corroboration = if (clipped && replayArticlesById[cropId]?.sourceId == "ANNOUNCEMENT_CROP_CAPTURE")
            actionArticles.firstNotNullOfOrNull { other ->
                val time = other.monotonicTimeNanos!!
                if (other.sourceId != row.sourceId || time <= at || !sameChargeAnnouncementEpisode(at, time) ||
                    appearanceAt("PLAYER", time) != appearanceAt("PLAYER", at) ||
                    combatantFor("PLAYER", time)?.speciesId != player.speciesId ||
                    appearanceAt("OPPONENT", time) != appearanceAt("OPPONENT", at)) return@firstNotNullOfOrNull null
                val text = (other.payload as? ArchivedRawText)?.value?.trim() ?: return@firstNotNullOfOrNull null
                val next = NAMED_MOVE_PATTERN.matchEntire(text) ?: return@firstNotNullOfOrNull null
                if (nicknameKey(next.groupValues[1]) != nicknameKey(alias) ||
                    normalizeSpeciesName(next.groupValues[2]) != normalizedMove.dropLast(1)) return@firstNotNullOfOrNull null
                val nextCrop = announcementCropId(other)?.takeIf {
                    it != cropId && replayArticlesById[it]?.sourceId == "ANNOUNCEMENT_CROP_CAPTURE"
                } ?: return@firstNotNullOfOrNull null
                setOf(other.articleId, nextCrop)
            } else null
        val badge = replayArticles.lastOrNull {
            it.sourceId == "PLAYER_SPECIES_OVERLAY_PIPELINE_OCR_RAW" &&
                it.monotonicTimeNanos!! in maxOf(appearanceAt("PLAYER", at), at - CHARGE_MOVE_PREPARATION_MAX_NANOS)..at &&
                (it.payload as? ArchivedRawText)?.value?.let { value ->
                    val read = nicknameKey(value)
                    val named = nicknameKey(alias)
                    read == named || ((stem.equals(equipped.second, true) || corroboration != null) && named.any { c -> !c.isLetterOrDigit() } &&
                        (missingSymbol(named, read) || missingSymbol(read, named)))
                } == true
        }
        val badgeId = badge?.evidenceReferences.orEmpty().singleOrNull { id ->
            val source = replayArticlesById[id]
            val image = source?.payload as? ArchivedCropCaptured
            source != null && source.monotonicTimeNanos == badge?.monotonicTimeNanos &&
                image?.cropName == "PlayerActiveSpeciesTextCrop" && image.nativeTeamBadgePresent == true
        }
        val phase = archivedChargeSideProof(at)
        val corroboratingFrames = corroboration.orEmpty().takeIf { badgeId != null }.orEmpty()
        // An unterminated long reading can name the charge when only its last
        // doubled letter was lost and the same appearance performed a player QTE.
        if (corroboratingFrames.isEmpty() && '!' !in reading && (phase?.first != "PLAYER" || !equipped.second.endsWith("ll", true) ||
                !equipped.second.dropLast(1).equals(stem, true))) return null
        val ownerProof = if (badgeId != null) setOf(badge!!.articleId, badgeId)
        else if (phase?.first == "PLAYER") phase.second else {
            val playerPool = possibleChargedMoves[normalizeSpeciesName(player.speciesName)].orEmpty()
            val rivalPool = possibleChargedMoves[normalizeSpeciesName(opponent.speciesName)].orEmpty()
            if (playerPool.none { it.name.equals(equipped.second, true) } || rivalPool.isEmpty() ||
                rivalPool.any { it.name.equals(equipped.second, true) } ||
                LegalChargedMoveTextResolver.bestMatches(stem, playerPool + rivalPool).isNotEmpty()) return null
            emptySet()
        }
        val configuration = playerTeamConfiguration.recordsAt().single { it.payload == equipped.first }
        return ReplayChargedMoveUse("PLAYER", at, at, equipped.second, 3,
            setOf("NAMED_CHARGED_MOVE", if (badgeId != null) "CONFIGURED_MOVE_AND_NATIVE_NICKNAME_BADGE"
                else "CONFIGURED_MOVE_AND_DISTINCT_ACTIVE_MOVE_POOLS") +
                listOfNotNull("REPEATED_CONFIGURED_MOVE_PREFIX".takeIf { corroboratingFrames.isNotEmpty() }),
            articleIds = setOf(row.articleId, cropId, configuration.articleId) + ownerProof + corroboratingFrames)
    }

    private fun announcementCropId(row: ArchivedRealityArticle): String? =
        row.evidenceReferences.orEmpty().singleOrNull { id ->
            val source = replayArticlesById[id]
            source?.monotonicTimeNanos == row.monotonicTimeNanos &&
                (source?.payload as? ArchivedCropCaptured)?.cropName == "AnnouncementCrop"
        }

    /** A repeated final l can merge with the banner's exclamation mark under HUD text.
     * The earlier clean use corroborates spelling only. Its IDs and clock belong to that use.
     */
    private fun repeatFromClippedBanner(
        row: ArchivedRealityArticle, banner: MatchResult, side: String, actor: ReplayCombatant,
    ): LegalChargedMoveTextResolver.Match? {
        val reading = banner.groupValues[2]
        val boundary = reading.indexOf('!')
        if (boundary < 6 || reading.indexOf('!', boundary + 1) >= 0 ||
            reading.contains(" used ", ignoreCase = true)) return null
        val stem = reading.substring(0, boundary)
        if (!stem.endsWith('l', ignoreCase = true)) return null
        val at = row.monotonicTimeNanos!!
        if (row.evidenceReferences.orEmpty().mapNotNull(replayArticlesById::get).none {
                it.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" && it.monotonicTimeNanos == at &&
                    (it.payload as? ArchivedCropCaptured)?.cropName == "AnnouncementCrop"
            }) return null
        val moves = possibleChargedMoves[normalizeSpeciesName(actor.speciesName)].orEmpty()
        if (LegalChargedMoveTextResolver.bestMatches(stem, moves).isNotEmpty()) return null
        val move = moves.distinctBy { normalizeSpeciesName(it.name) }.singleOrNull {
            it.name.equals(stem + "l", ignoreCase = true)
        } ?: return null
        val appearance = identityTrackFor(side).appearanceStartAt(at)
        val cleanText = "${banner.groupValues[1]} used ${move.name}!"
        val established = actionArticles.any { prior ->
            val spent = prior.payload as? ArchivedChargedMoveEnergySpent
            val time = prior.monotonicTimeNanos!!
            spent?.side == side && spent.moveName.equals(move.name, ignoreCase = true) &&
                TeamRosterSpeciesAttributor.speciesKey(spent.speciesName) == TeamRosterSpeciesAttributor.speciesKey(actor.speciesName) &&
                at - time > CHARGE_ANNOUNCEMENT_REPEAT_NANOS &&
                identityTrackFor(side).appearanceStartAt(time) == appearance &&
                prior.predecessorIds.orEmpty().mapNotNull(replayArticlesById::get).any { original ->
                    original.monotonicTimeNanos == time && original.sourceId == "ANNOUNCEMENT_WITNESS" &&
                        (original.payload as? ArchivedRawText)?.value?.trim()?.equals(cleanText, ignoreCase = true) == true
                }
        }
        return if (established) LegalChargedMoveTextResolver.Match(move, 1, "PRIOR_NAMED_USE_AND_CLIPPED_REPEAT")
            else null
    }

    /** A mirror's move name is not sided. An uninterrupted, bounded preparation
     * can supply that missing side; opposite cues or actor changes keep it unknown. */
    private fun archivedChargeSideProof(at: Long): Pair<String, Set<String>>? {
        val cues = actionArticles.filter {
            it.monotonicTimeNanos!! in (at - CHARGE_MOVE_PREPARATION_MAX_NANOS)..at &&
                (isReplayGetReadyCue(it) || isReplayAttackIncomingCue(it))
        }
        val sides = cues.map { if (isReplayGetReadyCue(it)) "PLAYER" else "OPPONENT" }.distinct()
        val side = sides.singleOrNull() ?: return null
        val first = cues.minOf { it.monotonicTimeNanos!! }
        if (playerIdentityTrack.appearanceStartAt(first) != playerIdentityTrack.appearanceStartAt(at) ||
            opponentIdentityTrack.appearanceStartAt(first) != opponentIdentityTrack.appearanceStartAt(at)) return null
        if (actionArticles.any { article ->
                val time = article.monotonicTimeNanos!!
                val faint = article.payload as? ArchivedActivePokemonFaintedWitnessed
                val activeFaint = faint != null && (faint.speciesName == null ||
                    combatantFor(faint.side, first)?.speciesName?.let {
                        TeamRosterSpeciesAttributor.speciesKey(it) == TeamRosterSpeciesAttributor.speciesKey(faint.speciesName)
                    } == true)
                time > first && time < at &&
                    (activeFaint || article.payload is ArchivedMatchEnded || article.payload is ArchivedFastMoveUseObserved ||
                        article.payload is ArchivedObservationRestartedByUser || article.payload is ArchivedScreenIgnoredByUser ||
                        ((article.payload is ArchivedChargeMoveUsedAnnounced || article.payload is ArchivedChargedMoveEnergySpent) &&
                            !sameChargeAnnouncementEpisode(time, at)))
            }) return null
        return side to cues.map { it.articleId }.toSet()
    }

    private fun chargedMoveType(side: String, at: Long, name: String): PokemonType? =
        chargedMoveTypesByName[normalizeSpeciesName(name)] ?: combatantFor(side, at)?.speciesName?.let { species ->
            possibleChargedMoves[normalizeSpeciesName(species)]
                ?.singleOrNull { MoveTextAliases.matches(name, it.name) }?.type
        }

    /** A label and contact followed by Get Ready identify the preparation, not a completed impact. */
    private fun selectedPlayerChargeAt(readyAt: Long): String? {
        val contact = replayArticles.lastOrNull { it.payload is ArchivedPlayerChargeButtonTouchWitnessed &&
            it.monotonicTimeNanos!! in (readyAt - 2_000_000_000L)..readyAt } ?: return null
        val touch = contact.payload as ArchivedPlayerChargeButtonTouchWitnessed
        val contactAt = contact.monotonicTimeNanos!!
        if (!canPerformReplayAction("PLAYER", contactAt, readyAt)) return null
        if (replayArticles.any { isReplayAttackIncomingCue(it) &&
                it.monotonicTimeNanos!! in contactAt..readyAt }) return null
        val species = combatantFor("PLAYER", contactAt)?.speciesName ?: return null
        val label = replayArticles.lastOrNull {
            (it.payload as? ArchivedPlayerChargeMoveLabelRead)?.slot == touch.slot &&
                it.monotonicTimeNanos!! in (contactAt - 2_000_000_000L)..contactAt
        } ?: return null
        if (!canPerformReplayAction("PLAYER", label.monotonicTimeNanos!!, contactAt)) return null
        val name = normalizeSpeciesName((label.payload as ArchivedPlayerChargeMoveLabelRead).text)
        return possibleChargedMoves[normalizeSpeciesName(species)]
            ?.singleOrNull { MoveTextAliases.matches(name, it.name) }?.name
    }

    /** Separate framing lifetime from attack lifetime; a post-impact ease is not a move. */
    private val chargeFocusWindows: List<ReplayChargeFocus> by lazy {
        val boundaries = (playerIdentityTrack.hpAppearancesAt(Long.MAX_VALUE).map { it.start } +
            opponentIdentityTrack.hpAppearancesAt(Long.MAX_VALUE).map { it.start } +
            recordedChargedMoveUses.map { it.displayPreparationAtNanos } +
            replayArticles.filter { it.payload is ArchivedMatchEnded || it.payload is ArchivedMatchStarted ||
                it.payload is ArchivedObservationRestartedByUser }.mapNotNull { it.monotonicTimeNanos }).sorted()
        recordedChargedMoveUses.mapNotNull { recorded ->
            val use = withArchivedContact(recorded, chargePresentation(recorded))
            // A bare used-move banner does not invent an earlier preparation cue.
            val start = use.displayPreparationAtNanos
            if (!use.side.isBattleSide() || start >= use.animationAtNanos ||
                !canPerformReplayAction(use.side, start, start)) return@mapNotNull null
            val settleAt = if (use.isCompleted) use.impactAtNanos else use.animationAtNanos
            val boundary = boundaries.firstOrNull { it > start } ?: Long.MAX_VALUE
            val finish = shieldBlocks[use.sourceAtNanos]?.monotonicTimeNanos ?: (settleAt + 750_000_000L)
            ReplayChargeFocus(start, settleAt, minOf(finish, boundary))
        }
    }

    private val chargeCameraWindows: List<ReplayChargeCameraWindow> by lazy {
        val appearances = playerIdentityTrack.appearances() + opponentIdentityTrack.appearances()
        val stops = actionArticles.filter { row ->
            isReplayConnectionInterruption(row) || row.payload is ArchivedObservationRestartedByUser ||
                row.payload is ArchivedObservationSessionStoppedByUser || row.payload is ArchivedScreenIgnoredByUser
        }.mapNotNull { it.monotonicTimeNanos }
        val displayed = recordedChargedMoveUses.associateWith(::displayedCharge)
        displayed.mapNotNull { (recorded, use) ->
            reviewedReceivingCharges[recorded]?.camera?.let { return@mapNotNull it }
            reviewedChargeVisuals[recorded]?.camera?.let { return@mapNotNull it }
            val side = use.side
            if (!use.isCompleted || use.moveName == null || !side.isBattleSide()) return@mapNotNull null
            val witnessedPreparation = "GET_READY" in use.evidenceKinds || "ATTACK_INCOMING" in use.evidenceKinds ||
                "SHIELD_PROMPT" in use.evidenceKinds
            // A confirmed shield can anchor the receiving shot when the save
            // missed preparation. Only start reframing at the named release.
            if (!witnessedPreparation && chargedDefense[recorded]?.showsShield != true) return@mapNotNull null
            val release = use.animationAtNanos
            val from = if (witnessedPreparation) use.displayPreparationAtNanos else release
            val impact = use.impactAtNanos
            val defender = oppositeSide(side)
            if (from > release || release >= impact || combatantFor(side, from) == null ||
                combatantFor(defender, release) == null || !canPerformReplayAction(side, from, release) ||
                appearanceAt(defender, release) != appearanceAt(defender, impact)) return@mapNotNull null
            val nextUse = displayed.entries.filter { it.key != recorded }.map { it.value.displayPreparationAtNanos }
            val cuts = appearances.map { it.atNanos } + stops + nextUse + listOfNotNull(combatEndNanos)
            val clear = minOf(impact + 750_000_000L, cuts.filter { it > from }.minOrNull() ?: recordingEndNanos)
            if (clear <= impact) return@mapNotNull null
            ReplayChargeCameraWindow.estimated(side, from, release, impact, clear)
        }
    }

    private fun switchedFinisherInFlight(link: ReplayFinishingAttribution?, cursor: Long): Boolean {
        val hit = link?.reception ?: return false
        val owner = link.attackerAppearanceAtNanos
        return cursor >= link.moveSourceAtNanos && appearanceAt(link.attackingSide, cursor) != owner &&
            appearanceAt(link.attackingSide, hit.atNanos) != owner
    }

    private fun canPerformReplayAction(side: String, startedAt: Long, cursor: Long): Boolean {
        if (!side.isBattleSide()) return true
        val before = combatantFor(side, startedAt)
        val current = combatantFor(side, cursor)
        if (before?.speciesName != current?.speciesName || appearanceAt(side, startedAt) != appearanceAt(side, cursor)) return false
        // An unresolved side can still have raw attacks. A fainted known actor
        // cannot perform them, even if stale OCR repeated its name after the KO.
        return current == null || !applyFaintState(side, current, cursor)!!.isFainted
    }

    /** Exclude damage and flashes belonging to a charge sequence from Fast Moves. */
    private fun fastMoveExclusionWindows(): List<LongRange> {
        val namedCharges = replayArticles.filter {
            it.payload is ArchivedChargeMoveUsedAnnounced ||
                (it.sourceId == "ANNOUNCEMENT_WITNESS" &&
                    (it.payload as? ArchivedRawText)?.value?.let(MOVE_PATTERN::matches) == true)
        }.map { it.monotonicTimeNanos!! }
        // A preserved HP bar can remain in the charged-attack camera after
        // the used-move banner. Use that measured interval rather than turning
        // a late charged impact into another Fast Move. Old archives without
        // full-frame geometry retain the existing bounded banner fallback.
        val chargedHpCamera = ChargedHpCameraGuard()
        val chargeTimes = namedCharges.toSet()
        // A replacement may have a different ordinary bar height. Compare
        // geometry only within the existing identity intervals, not across a
        // KO or switch. Repeated readings of the same species are not changes.
        val cameraBoundaries = buildMap<Long, Boolean> {
            (playerIdentityTrack.hpAppearancesAt(Long.MAX_VALUE).map { it.start } +
                opponentIdentityTrack.hpAppearancesAt(Long.MAX_VALUE).map { it.start })
                .forEach { put(it, false) }
            replayArticles.forEach { article ->
                val faint = article.payload is ArchivedActivePokemonFaintedWitnessed
                if (faint || article.payload is ArchivedMatchStarted || article.payload is ArchivedMatchEnded) {
                    article.monotonicTimeNanos?.let { at -> put(at, get(at) == true || faint) }
                }
            }
        }.toSortedMap().entries.toList()
        var nextBoundary = 0
        replayArticles.forEach { article ->
            val at = article.monotonicTimeNanos!!
            while (nextBoundary < cameraBoundaries.size && cameraBoundaries[nextBoundary].key <= at) {
                val boundary = cameraBoundaries[nextBoundary++]
                chargedHpCamera.observeBoundary(boundary.key, includeImpactAtBoundary = boundary.value)
            }
            if (at in chargeTimes) chargedHpCamera.observeCharge(at)
            (article.payload as? ArchivedActiveHpBarMeasured)?.let { hp ->
                chargedHpCamera.observeHp(article.articleId, at, hp.side,
                    hp.barLeft, hp.barTop, hp.barRight, hp.barBottom,
                    hp.sourceWidth, hp.sourceHeight,
                    com.example.overdex.battle.observation.ChargedImpactHpSource.matches(article.sourceId))
            }
        }
        chargedHpCamera.advanceTo(recordingEndNanos)
        return replayArticles.mapNotNull { article ->
            val at = article.monotonicTimeNanos!!
            val maximumEnd = when {
                isReplayGetReadyCue(article) -> at + 8_000_000_000L
                isReplayAttackIncomingCue(article) -> at + 12_000_000_000L
                else -> return@mapNotNull null
            }
            val from = chargeTransitions.forCue(article)?.presentationAtNanos ?: at
            from..(namedCharges.firstOrNull { it in at..maximumEnd }?.let { shieldBlocks[it]?.monotonicTimeNanos ?: (it + 750_000_000L) } ?: maximumEnd)
        } + namedCharges.map { it..(shieldBlocks[it]?.monotonicTimeNanos ?: (it + 750_000_000L)) } + decisionTimers.windows + chargedHpCamera.windows()
    }

    /** Terminal ticks explicitly cited by a canonical use are consumed only by that occurrence. */
    private fun fastUseEvidenceIds(article: ArchivedRealityArticle): List<String> {
        val use = article.payload as? ArchivedFastMoveUseObserved ?: return article.predecessorIds
        val at = article.monotonicTimeNanos ?: return article.predecessorIds
        if ("HP_DAMAGE_TICK" !in use.evidenceKinds) return article.predecessorIds
        val terminalTicks = article.evidenceReferences.orEmpty().mapNotNull(replayArticlesById::get).filter {
            val damage = it.payload as? ArchivedActiveHpBarDamageTickMeasured ?: return@filter false
            val hitAt = it.monotonicTimeNanos ?: return@filter false
            damage.damagedSide == use.damagedSide && damage.afterFraction == 0f &&
                abs(hitAt - at) <= 350_000_000L &&
                appearanceAt(use.attackingSide, at) == appearanceAt(use.attackingSide, hitAt) &&
                appearanceAt(use.damagedSide, at) == appearanceAt(use.damagedSide, hitAt)
        }.map { it.articleId }
        return (article.predecessorIds + terminalTicks).distinct()
    }

    /** Coalesce same-hit corroboration while retaining independently observed uses. */
    private fun reconstructFastMoveUses(): List<ReplayFastMoveUse> {
        val matchEnd = replayArticles.firstOrNull { it.payload is ArchivedMatchEnded }?.monotonicTimeNanos
        val fusedUses = replayArticles.mapNotNull { article ->
            if (!hpEvidence.accepts(article)) return@mapNotNull null
            val payload = article.payload as? ArchivedFastMoveUseObserved ?: return@mapNotNull null
            val sourceIds = fastUseEvidenceIds(article)
            val damageSources = sourceIds.mapNotNull(replayArticlesById::get)
                .filter { it.payload is ArchivedActiveHpBarDamageTickMeasured }
            val pulseSources = article.predecessorIds.mapNotNull(replayArticlesById::get)
                .filter { it.payload is ArchivedHpBarBorderPulse || it.payload is ArchivedActiveHpBarBorderPulseObserved }
            val cameraOnlyPulse = pulseSources.isNotEmpty() && pulseSources.all { cameraPulses.rejectsPulse(it.articleId) }
            val kinds = payload.evidenceKinds.toSet().let { kinds ->
                if (damageSources.isNotEmpty() && damageSources.none(hpEvidence::acceptsSingleHit)) kinds - "HP_DAMAGE_TICK"
                else kinds
            }.let { if (cameraOnlyPulse) it - "HP_BORDER_PULSE" else it }
            // Remove this basis only. A simultaneous independently measured hit still counts.
            // If nothing establishes a use, release its predecessors for independent recovery.
            if (cameraOnlyPulse && !FastMoveUseEvidence.establishesUse(kinds)) return@mapNotNull null
            ReplayFastMoveUse(
                side = payload.attackingSide,
                observedAtNanos = article.monotonicTimeNanos ?: return@mapNotNull null,
                moveName = null,
                evidenceKinds = kinds,
                canonical = true,
                articleIds = (sourceIds + article.articleId).toSet(),
                sourceTimesNanos = setOf(article.monotonicTimeNanos!!),
            )
        }.filter { it.side.isBattleSide() }.sortedBy { it.observedAtNanos }
        val retainedIds = fusedUses.flatMap { it.articleIds }.toSet()
        val canonicalArticles = replayArticles.filter { it.payload is ArchivedFastMoveUseObserved && it.articleId in retainedIds }
        val canonicalIds = canonicalArticles.map { it.articleId }.toSet()
        val coveredEvidenceIds = canonicalArticles.flatMap(::fastUseEvidenceIds).toSet()

        val evidence = replayArticles.mapNotNull { article ->
            if (article.articleId in coveredEvidenceIds ||
                (article.payload is ArchivedFastMoveEnergyDerived && article.predecessorIds.any { it in canonicalIds })) {
                return@mapNotNull null
            }
            if (!hpEvidence.acceptsSingleHit(article)) return@mapNotNull null
            if (cameraPulses.rejectsPulse(article.articleId)) return@mapNotNull null
            val atNanos = article.monotonicTimeNanos ?: return@mapNotNull null
            when (val payload = article.payload) {
                is ArchivedHpBarBorderPulse -> payload
                    .takeIf { it.status == "PRESENT" }
                    ?.let {
                        ReplayFastMoveUse(
                            side = oppositeSide(it.barSide),
                            observedAtNanos = atNanos,
                            moveName = null,
                            evidenceKinds = setOf("HP_BORDER_PULSE")
                        )
                    }
                is ArchivedActiveHpBarBorderPulseObserved -> ReplayFastMoveUse(
                    side = oppositeSide(payload.damagedBarSide),
                    observedAtNanos = atNanos,
                    moveName = null,
                    evidenceKinds = setOf("HP_BORDER_PULSE")
                )
                is ArchivedActiveHpBarDamageTickMeasured -> ReplayFastMoveUse(
                    side = oppositeSide(payload.damagedSide),
                    observedAtNanos = atNanos,
                    moveName = null,
                    evidenceKinds = setOf("HP_DAMAGE_TICK")
                )
                is ArchivedFastMoveRecipientVisualArtifactMeasured -> ReplayFastMoveUse(
                    side = oppositeSide(payload.damagedSide),
                    observedAtNanos = atNanos,
                    moveName = null,
                    evidenceKinds = setOf("RECIPIENT_VISUAL_ARTIFACT")
                )
                is ArchivedActiveHpBarMotionCadenceMeasured -> ReplayFastMoveUse(
                    side = payload.movingSide,
                    observedAtNanos = atNanos,
                    moveName = null,
                    evidenceKinds = setOf("HP_BAR_MOTION_CADENCE")
                )
                is ArchivedActiveHpBarBorderCadenceMeasured -> ReplayFastMoveUse(
                    side = oppositeSide(payload.damagedBarSide),
                    observedAtNanos = atNanos,
                    moveName = null,
                    evidenceKinds = setOf("HP_BORDER_CADENCE")
                )
                is ArchivedFastMoveRecipientVisualCadenceMeasured -> ReplayFastMoveUse(
                    side = oppositeSide(payload.damagedSide),
                    observedAtNanos = atNanos,
                    moveName = null,
                    evidenceKinds = setOf("RECIPIENT_VISUAL_CADENCE")
                )
                is ArchivedPlayerChargeMoveEnergyFillIncreased -> ReplayFastMoveUse(
                    side = "PLAYER",
                    observedAtNanos = atNanos,
                    moveName = null,
                    evidenceKinds = setOf("PLAYER_CHARGE_FILL_INCREASE")
                )
                is ArchivedFastMoveEnergyDerived -> payload
                    .takeIf {
                        it.observedCompletedUses == 1 &&
                            it.side.isBattleSide() &&
                            !it.basis.contains(CHARGE_FILL_BASIS) &&
                            playerTeamConfiguration.acceptsDerivedEvidence(article)
                    }
                    ?.let {
                        ReplayFastMoveUse(
                            side = it.side,
                            observedAtNanos = atNanos,
                            moveName = it.moveName,
                            evidenceKinds = setOf("ENERGY_DERIVATION")
                        )
                    }
                else -> null
            }?.copy(articleIds = setOf(article.articleId), sourceTimesNanos = setOf(atNanos))
        }.filter { it.side.isBattleSide() }.sortedBy { it.observedAtNanos }

        // A canonical article suppresses only the raw witnesses that belong to
        // that same use. It must not erase an uncovered use elsewhere in the
        // match merely because at least one fused article survived archiving.
        val represented = fusedUses + evidence + recoverMeasuredHpSteps()
        val paired = recoverRecipientAudioUses(represented, coveredEvidenceIds)
        val occupied = represented + paired
        val mixedColorHits = ReplayMixedColorHitRecovery.recover(replayArticles, audioRecovery.mixedCandidates,
            { at -> identifiedMoveFor("PLAYER", at) },
            { move, at ->
                val species = combatantFor("OPPONENT", at)?.speciesName
                val possible = species?.let { possibleFastMoves[normalizeSpeciesName(it)] }
                possible?.takeIf { it.isNotEmpty() }?.let { moves -> moves.any { normalizeSpeciesName(it.name) == normalizeSpeciesName(move) } }
            }, ::sameFastMoveExchange).filterNot { recovered ->
                occupied.any { existing -> existing.side == "PLAYER" &&
                    FastMoveUseEvidence.establishesUse(existing.evidenceKinds) &&
                    abs(existing.observedAtNanos - recovered.atNanos) <= FAST_MOVE_WITNESS_MERGE_NANOS &&
                    sameFastMoveExchange(existing.observedAtNanos, recovered.atNanos) }
            }.map { recovered ->
                ReplayFastMoveUse("PLAYER", recovered.atNanos, recovered.moveName,
                    setOf(FastMoveUseEvidence.RECIPIENT_AUDIO_IMPACT, FastMoveUseEvidence.MATCHED_AUDIO,
                        "MIXED_AUDIO_COMPLETE_BAR_COLOR_CHANGE"),
                    articleIds = recovered.articleIds, sourceTimesNanos = recovered.sourceTimesNanos)
            }
        val cryHits = ReplayConfirmedCryHitRecovery.recover(replayArticles, audioRecovery.mixedCandidates,
            knockoutTrack.knockouts, { at ->
                val name = identifiedMoveFor("PLAYER", at)
                val duration = name?.let { possibleMoveFor("PLAYER", at, it)?.turns?.toLong()?.times(REPLAY_TURN_NANOS) }
                if (name != null && duration != null) name to duration else null
            }, { move, at ->
                val species = combatantFor("OPPONENT", at)?.speciesName
                species?.let { possibleFastMoves[normalizeSpeciesName(it)] }
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { moves -> moves.any { normalizeSpeciesName(it.name) == normalizeSpeciesName(move) } }
            }, ::combatantFor, { side, at -> identityTrackFor(side).appearanceStartAt(at) }, ::sameFastMoveExchange)
            .filterNot { recovered -> (occupied + mixedColorHits).any { existing ->
                existing.side == "PLAYER" && FastMoveUseEvidence.establishesUse(existing.evidenceKinds) &&
                    abs(existing.observedAtNanos - recovered.atNanos) <= FAST_MOVE_WITNESS_MERGE_NANOS &&
                    sameFastMoveExchange(existing.observedAtNanos, recovered.atNanos)
            } }.map { recovered ->
                ReplayFastMoveUse("PLAYER", recovered.atNanos, recovered.moveName,
                    setOf(FastMoveUseEvidence.CONFIRMED_FAINT_AUDIO_MOTION),
                    articleIds = recovered.articleIds, sourceTimesNanos = recovered.sourceTimesNanos)
            }
        return (occupied + mixedColorHits + cryHits)
            .groupBy { it.side }
            .values
            .flatMap { sideEvidence ->
            val ordered = sideEvidence.sortedWith(
                compareBy<ReplayFastMoveUse> { it.observedAtNanos }
                    .thenByDescending { it.canonical }
            )
            ordered.fold(mutableListOf<ReplayFastMoveUse>()) { merged, current ->
                val previous = merged.lastOrNull()
                if (
                    previous != null &&
                    !(previous.canonical && current.canonical) &&
                    (current.observedAtNanos == previous.observedAtNanos ||
                        (current.evidenceKinds intersect previous.evidenceKinds).none(FastMoveUseEvidence::isImpact)) &&
                    current.observedAtNanos - previous.observedAtNanos <= FAST_MOVE_WITNESS_MERGE_NANOS &&
                    sameFastMoveExchange(previous.observedAtNanos, current.observedAtNanos)
                ) {
                    merged[merged.lastIndex] = previous.copy(
                        observedAtNanos = if (!FastMoveUseEvidence.establishesUse(previous.evidenceKinds) &&
                            FastMoveUseEvidence.establishesUse(current.evidenceKinds)) current.observedAtNanos
                            else previous.observedAtNanos,
                        moveName = previous.moveName ?: current.moveName,
                        evidenceKinds = previous.evidenceKinds + current.evidenceKinds,
                        canonical = previous.canonical || current.canonical,
                        articleIds = previous.articleIds + current.articleIds,
                        sourceTimesNanos = previous.sourceTimesNanos + current.sourceTimesNanos,
                        damageTicks = previous.damageTicks + current.damageTicks,
                    )
                } else {
                    merged += current
                }
                merged
            }
        }.filter { use ->
            FastMoveUseEvidence.establishesUse(use.evidenceKinds) &&
                (matchStartNanos == null || use.observedAtNanos >= matchStartNanos) &&
                (matchEnd == null || use.observedAtNanos <= matchEnd) &&
                fastMoveChargeWindows.none { use.observedAtNanos in it }
        }.sortedBy { it.observedAtNanos }
    }

    /** Nearby effects belong together only while both actors and the phase are unchanged. */
    private fun sameFastMoveExchange(a: Long, b: Long): Boolean {
        val first = minOf(a, b)
        val last = maxOf(a, b)
        return playerIdentityTrack.appearanceStartAt(first) == playerIdentityTrack.appearanceStartAt(last) &&
            opponentIdentityTrack.appearanceStartAt(first) == opponentIdentityTrack.appearanceStartAt(last) &&
            fastMoveChargeWindows.none { it.first <= last && it.last >= first } &&
            replayArticles.none { boundary -> boundary.monotonicTimeNanos!! > first &&
                boundary.monotonicTimeNanos <= last &&
                (boundary.payload is ArchivedActivePokemonFaintedWitnessed || boundary.payload is ArchivedMatchEnded) }
    }

    /** Uses the same independent audio/transient rule as live fusion; originals stay untouched. */
    private fun recoverRecipientAudioUses(represented: List<ReplayFastMoveUse>, coveredIds: Set<String>): List<ReplayFastMoveUse> {
        val sounds = replayArticles.mapNotNull { article ->
            if (article.articleId in coveredIds) return@mapNotNull null
            val archived = article.payload as? ArchivedFastMoveSoundMeasured ?: return@mapNotNull null
            val sound = archived.asScopedFastSound() ?: return@mapNotNull null
            article to sound
        }
        data class Pairing(val visual: ArchivedRealityArticle, val sound: ArchivedRealityArticle,
            val support: RecipientAudioSupport)
        val pairs = replayArticles.flatMap { visual ->
            val p = visual.payload as? ArchivedFastMoveRecipientVisualArtifactMeasured ?: return@flatMap emptyList()
            val at = visual.monotonicTimeNanos ?: return@flatMap emptyList()
            val damagedSide = runCatching { ActivePokemonSide.valueOf(p.damagedSide) }.getOrNull() ?: return@flatMap emptyList()
            if (visual.articleId in coveredIds || p.changedSampleCount <= 0 ||
                !p.changedPixelFraction.isFinite() || p.changedPixelFraction !in .08f..1f ||
                !p.meanColorDistance.isFinite() || p.meanColorDistance !in .16f..1f) return@flatMap emptyList()
            val identities = ActivePokemonSide.entries.mapNotNull { side ->
                combatantFor(side.name, at)?.speciesName?.let { side to it }
            }.toMap()
            sounds.mapNotNull soundLoop@{ (article, sound) ->
                val soundAt = article.monotonicTimeNanos ?: return@soundLoop null
                // Completed Replay has both immutable sources. A live queue's
                // delivery budget is not a causal boundary: compare captured
                // onset/segment times and appearances below, even when one
                // reader published seconds later than the other.
                if (article.articleId == visual.articleId) return@soundLoop null
                val support = FastMoveUseEvidence.recipientAudioSupport(sound, soundAt, damagedSide, at, identities)
                    ?: return@soundLoop null
                val from = minOf(at, support.occurrenceAtNanos, support.segmentAtNanos)
                val through = maxOf(at, support.occurrenceAtNanos)
                // Cover a later reconstructed onset, but never extend the guard
                // through the segment tail that can ring after a real faint.
                if ((matchStartNanos != null && from < matchStartNanos) ||
                    fastMoveChargeWindows.any { it.first <= through && it.last >= from } ||
                    playerIdentityTrack.appearanceStartAt(from) != playerIdentityTrack.appearanceStartAt(through) ||
                    opponentIdentityTrack.appearanceStartAt(from) != opponentIdentityTrack.appearanceStartAt(through) ||
                    !canPerformReplayAction(support.attackingSide.name, from, through) ||
                    (through > at && !canPerformReplayAction(damagedSide.name, from, through))) return@soundLoop null
                // Canonical/HP evidence already occupies this hit's neighborhood.
                // Recovered audio never adds a second use beside that evidence.
                if (represented.any { existing ->
                        val first = minOf(existing.observedAtNanos, at)
                        val last = maxOf(existing.observedAtNanos, at)
                        existing.side == support.attackingSide.name &&
                            FastMoveUseEvidence.establishesUse(existing.evidenceKinds) &&
                            abs(existing.observedAtNanos - at) <= FAST_MOVE_WITNESS_MERGE_NANOS &&
                            sameFastMoveExchange(first, last)
                    }) return@soundLoop null
                Pairing(visual, article, support)
            }
        }.sortedWith(compareBy<Pairing> { it.support.distanceNanos }
            .thenBy { it.visual.monotonicTimeNanos }.thenBy { it.sound.articleId })
        val usedVisuals = mutableSetOf<String>()
        val usedSounds = mutableSetOf<String>()
        val selected = mutableListOf<RecipientAudioSupport>()
        return pairs.mapNotNull { pair ->
            if (pair.visual.articleId in usedVisuals || pair.sound.articleId in usedSounds || selected.any {
                    it.attackingSide == pair.support.attackingSide && it.moveName.equals(pair.support.moveName, true) &&
                        abs(it.occurrenceAtNanos - pair.support.occurrenceAtNanos) < 250_000_000L
                }) return@mapNotNull null
            usedVisuals += pair.visual.articleId
            usedSounds += pair.sound.articleId
            selected += pair.support
            val at = requireNotNull(pair.visual.monotonicTimeNanos)
            ReplayFastMoveUse(pair.support.attackingSide.name, at, null,
                setOf(FastMoveUseEvidence.RECIPIENT_AUDIO_IMPACT, FastMoveUseEvidence.MATCHED_AUDIO,
                    "RECIPIENT_VISUAL_ARTIFACT"),
                articleIds = (listOf(pair.visual.articleId, pair.sound.articleId) + pair.support.contextArticleIds).toSet(),
                sourceTimesNanos = setOf(at))
        }
    }

    /** Reconstruct missed hit testimony from independently recorded, corroborated HP steps. */
    private fun recoverMeasuredHpSteps(): List<ReplayFastMoveUse> {
        val boundaries = (playerIdentityTrack.hpAppearancesAt(Long.MAX_VALUE).map { it.start } +
            opponentIdentityTrack.hpAppearancesAt(Long.MAX_VALUE).map { it.start } +
            fastMoveChargeWindows.flatMap { listOf(it.first, it.last + 1) } +
            replayArticles.mapNotNull { article -> article.monotonicTimeNanos.takeIf {
                article.payload is ArchivedActivePokemonFaintedWitnessed || article.payload is ArchivedMatchEnded
            } }).distinct().sorted()
        return listOf("PLAYER", "OPPONENT").flatMap { damagedSide ->
            val detector = ActiveHpBarDamageTickDetector()
            var window: Long? = null
            var priorGeometry: ArchivedActiveHpBarMeasured? = null
            val samples = mutableMapOf<Long, ArchivedRealityArticle>()
            buildList {
                for (article in replayArticles) {
                    val hp = article.payload as? ArchivedActiveHpBarMeasured ?: continue
                    val at = article.monotonicTimeNanos!!
                    if (hp.side != damagedSide || !hpEvidence.accepts(article)) continue
                    if (matchStartNanos != null && at < matchStartNanos) continue
                    val start = boundaries.lastOrNull { it <= at }
                    if (start != window || fastMoveChargeWindows.any { at in it } ||
                        priorGeometry?.let { !replayHpBaselineContinues(it, hp) } == true) {
                        detector.reset()
                        samples.clear()
                        window = start
                    }
                    priorGeometry = hp
                    if (fastMoveChargeWindows.any { at in it }) continue
                    samples[at] = article
                    val tick = detector.accept(hp.filledFraction, article.confidence ?: 1f, at) ?: continue
                    val source = samples[tick.observedAtNanos] ?: continue
                    val side = oppositeSide(damagedSide)
                    if (!canPerformReplayAction(side, tick.observedAtNanos, tick.observedAtNanos)) continue
                    add(ReplayFastMoveUse(side, tick.observedAtNanos, null,
                        setOf("HP_DAMAGE_TICK", "REPLAY_CORROBORATED_HP_STEP"),
                        articleIds = setOf(source.articleId, article.articleId),
                        sourceTimesNanos = setOf(tick.observedAtNanos),
                        damageTicks = listOf(ReplayFastMoveDamage(tick.observedAtNanos, tick.beforeFraction, tick.afterFraction))))
                }
            }
        }
    }

    private fun scheduleFastMoves(): List<ReplayFastMoveCycle> {
        val damageById = replayArticles.filter {
            it.payload is ArchivedActiveHpBarDamageTickMeasured && hpEvidence.acceptsSingleHit(it)
        }.associateBy { it.articleId }
        val chargeWindows = fastMoveChargeWindows + sourceChargedMoveUses.map {
            // A progress-only phase has no witnessed strike/impact tail. Keep
            // the first ordinary action that closes it at its original instant.
            val end = if (!it.isCompleted && "QTE_PROGRESS_TEXT" in it.evidenceKinds)
                it.animationAtNanos - 1 else it.animationAtNanos + 750_000_000L
            it.preparationAtNanos..end
        }
        val terminalBoundaries = replayArticles.mapNotNull { article ->
            article.monotonicTimeNanos.takeIf { article.payload is ArchivedActivePokemonFaintedWitnessed ||
                article.payload is ArchivedMatchEnded }
        }.toSet()
        val boundaries = (playerIdentityTrack.hpAppearancesAt(Long.MAX_VALUE).map { it.start } +
            opponentIdentityTrack.hpAppearancesAt(Long.MAX_VALUE).map { it.start } +
            chargeWindows.flatMap { listOf(it.first, it.last + 1) } +
            replayArticles.mapNotNull { article ->
                article.monotonicTimeNanos.takeIf { article.payload is ArchivedActivePokemonFaintedWitnessed ||
                    article.payload is ArchivedMatchEnded }
            } + listOf(matchStartNanos ?: battlePresentationStartNanos)).distinct().sorted()
        return ReplayFastMoveSchedule.build(recordedFastMoveUses.mapNotNull { use ->
            val at = use.observedAtNanos
            if (chargeWindows.any { at in it } || !canPerformReplayAction(use.side, at, at)) return@mapNotNull null
            // A hit and the recipient's faint can share one captured instant.
            // That impact closes the outgoing interval; it does not start a
            // fresh full attack after the recipient has already left the field.
            val recipientSide = oppositeSide(use.side)
            val recipientFaintAt = applyFaintState(recipientSide, combatantFor(recipientSide, at), at)?.faintedAtNanos
            // Use the selected appearance's first faint, not repeated raw faint
            // testimony. A replacement can receive hits; a fallen actor cannot.
            if (recipientFaintAt != null && recipientFaintAt < at) return@mapNotNull null
            val hitsAtRecipientFaint = knockoutTrack.knockouts.any {
                it.side == recipientSide && it.recordedAtNanos == at &&
                    at <= (it.replacementAtNanos ?: Long.MAX_VALUE)
            }
            // A supported hit sharing the result's source instant also closes
            // ordinary play. Do not start its whole animation after the result.
            val hitsAtTerminalBoundary = hitsAtRecipientFaint || at == matchEndNanos
            val windowStart = boundaries.lastOrNull { if (hitsAtTerminalBoundary) it < at else it <= at } ?: at
            val windowEnd = boundaries.firstOrNull { if (hitsAtTerminalBoundary) it >= at else it > at } ?: Long.MAX_VALUE
            val bufferedMove = bufferedMoveFor(use.side, at)
            val name = identifiedMoveFor(use.side, at) ?: use.moveName ?: bufferedMove?.name
            val reference = name?.let { possibleMoveFor(use.side, at, it) }
            val actor = combatantFor(use.side, at)
            val species = actor?.speciesName
            val identified = identifiedFastMoves.lastOrNull {
                it.side == use.side && name != null && normalizeSpeciesName(it.moveName) == normalizeSpeciesName(name) &&
                    species != null && normalizeSpeciesName(it.speciesName) == normalizeSpeciesName(species)
            }
            // Prefer the reference captured with this match to a later data-set
            // revision; use the current move catalogue when the archive lacks it.
            val duration = listOf(identified?.moveDurationNanos, reference?.turns?.toLong()?.times(REPLAY_TURN_NANOS))
                .firstOrNull { it != null && it in REPLAY_TURN_NANOS..10 * REPLAY_TURN_NANOS }
            ReplayFastMoveWitness(
                use.side, at, name,
                name?.let { fastMoveTypesByName[normalizeSpeciesName(it)] } ?: reference?.type ?: bufferedMove?.type
                    ?: unambiguousFastMoveType(use.side, at),
                duration,
                windowStart,
                windowEnd,
                use.evidenceKinds, use.articleIds, use.sourceTimesNanos,
                damageTicks = use.damageTicks + use.articleIds.mapNotNull damage@{ id ->
                    val article = damageById[id] ?: return@damage null
                    val damage = article.payload as ArchivedActiveHpBarDamageTickMeasured
                    if (damage.damagedSide != oppositeSide(use.side) ||
                        !damage.beforeFraction.isFinite() || damage.beforeFraction !in 0f..1f ||
                        !damage.afterFraction.isFinite() || damage.afterFraction !in 0f..1f ||
                        damage.beforeFraction - damage.afterFraction < .006f) return@damage null
                    ReplayFastMoveDamage(article.monotonicTimeNanos!!, damage.beforeFraction, damage.afterFraction)
                },
                endsAtTerminalBoundary = windowEnd in terminalBoundaries,
                archivedUseWithDamage = use.canonical && "HP_DAMAGE_TICK" in use.evidenceKinds,
                supportedReferenceGain = reference?.takeIf { it.isFast && it.energy in 1..100 }?.let { move ->
                    val configured = if (use.side == "PLAYER" && actor != null && !ambiguousPlayerFastMoveOwner(actor))
                        configuredPlayerMovesBySpecies[normalizeSpeciesName(actor.speciesName)] else null
                    val fromTeam = configured != null && normalizeSpeciesName(configured) == normalizeSpeciesName(move.name)
                    move.energy.takeIf { fromTeam || identified?.basis?.let(::fastMoveIdentitySupportsEnergy) == true }
                },
            )
        })
    }

    private fun ambiguousPlayerFastMoveOwner(actor: ReplayCombatant): Boolean =
        '(' !in actor.speciesName && actor.playerTeamSlot == null && configuredPlayerMembers.count {
            TeamRosterSpeciesAttributor.speciesKey(it.speciesName) == TeamRosterSpeciesAttributor.speciesKey(actor.speciesName)
        } > 1

    private fun identifiedMoveFor(side: String, atNanos: Long): String? {
        val speciesName = when (side) {
            "PLAYER" -> playerIdentityTrack.combatantAt(atNanos)?.speciesName
            "OPPONENT" -> opponentIdentityTrack.combatantAt(atNanos)?.speciesName
            else -> null
        }
        if (side == "PLAYER" && speciesName != null) {
            val active = playerIdentityTrack.combatantAt(atNanos)
            val ambiguousBareName = active?.let(::ambiguousPlayerFastMoveOwner) == true
            if (!ambiguousBareName) configuredPlayerMovesBySpecies[normalizeSpeciesName(speciesName)]?.let { return it }
            if (ambiguousBareName) {
                val start = playerIdentityTrack.appearanceStartAt(atNanos)
                val end = playerIdentityTrack.nextAppearanceAfter(atNanos) ?: Long.MAX_VALUE
                return identifiedFastMoveArticles.filter { it.monotonicTimeNanos!! in start until end }
                    .map { it.payload as ArchivedFastMoveIdentified }.lastOrNull {
                        it.side == side && normalizeSpeciesName(it.speciesName) == normalizeSpeciesName(speciesName) &&
                            !it.basis.startsWith("CONFIGURED_PLAYER_TEAM")
                    }?.moveName
            }
        }
        if (side == "OPPONENT") {
            val start = opponentIdentityTrack.appearanceStartAt(atNanos)
            val entrance = entrances.singleOrNull { it.identity.speciesName.equals(speciesName, true) &&
                it.identity.atNanos == start && atNanos >= start }
            if (entrance?.move != null) {
                val end = opponentIdentityTrack.nextAppearanceAfter(start) ?: Long.MAX_VALUE
                val conflict = identifiedFastMoveArticles.any { row ->
                    val move = row.payload as ArchivedFastMoveIdentified
                    row.monotonicTimeNanos in start until end && move.side == side &&
                        move.speciesName.equals(speciesName, true) && !move.moveName.equals(entrance.move, true)
                }
                return if (conflict) null else entrance.move
            }
        }
        return identifiedFastMoves
            .asSequence()
            .filter { it.side == side }
            .filter { identified ->
                speciesName == null || normalizeSpeciesName(identified.speciesName) == normalizeSpeciesName(speciesName)
            }
            .lastOrNull()
            ?.moveName
    }

    /**
     * A move name remains undisclosed until cadence identifies it. Its type is
     * still known when every legal Fast Move for the active species shares the
     * same type, so replay may render that type without inventing a move name.
     */
    private fun unambiguousFastMoveType(side: String, atNanos: Long): PokemonType? {
        val speciesName = when (side) {
            "PLAYER" -> playerIdentityTrack.combatantAt(atNanos)?.speciesName
            "OPPONENT" -> opponentIdentityTrack.combatantAt(atNanos)?.speciesName
            else -> null
        } ?: return null
        return possibleFastMoves[normalizeSpeciesName(speciesName)]
            .orEmpty()
            .map { it.type }
            .distinct()
            .singleOrNull()
    }

    /**
     * Replay owns the complete record, so it may apply a move conclusion learned
     * later to earlier animation without changing the archived testimony. This
     * uses only cadence from the same active-species interval and still requires
     * three direct duration matches.
     */
    private fun bufferedMoveFor(side: String, atNanos: Long): Move? {
        val combatant = combatantFor(side, atNanos) ?: return null
        val cacheKey = "$side:${normalizeSpeciesName(combatant.speciesName)}:${combatant.identityEstablishedAtNanos}"
        return bufferedMoveCache.getOrPut(cacheKey) {
            val moves = possibleFastMoves[normalizeSpeciesName(combatant.speciesName)].orEmpty()
            if (moves.isEmpty()) return@getOrPut null
            REPLAY_CADENCE_BASIS_PRIORITY.firstNotNullOfOrNull { basis ->
                val intervals = replayArticles.mapNotNull { article ->
                    val observedAt = article.monotonicTimeNanos ?: return@mapNotNull null
                    val cadence = replayCadence(article.payload) ?: return@mapNotNull null
                    if (cadence.side != side || cadence.basis != basis) return@mapNotNull null
                    val active = combatantFor(side, observedAt) ?: return@mapNotNull null
                    if (normalizeSpeciesName(active.speciesName) != normalizeSpeciesName(combatant.speciesName)) {
                        return@mapNotNull null
                    }
                    if (observedAt - cadence.intervalNanos < active.identityEstablishedAtNanos) {
                        return@mapNotNull null
                    }
                    cadence.intervalNanos
                }
                resolveBufferedMove(moves, intervals)
            }
        }
    }

    private fun possibleMoveFor(side: String, atNanos: Long, moveName: String): Move? {
        val speciesName = combatantFor(side, atNanos)?.speciesName ?: return null
        return possibleFastMoves[normalizeSpeciesName(speciesName)]
            .orEmpty()
            .firstOrNull { normalizeSpeciesName(it.name) == normalizeSpeciesName(moveName) }
    }

    internal fun combatantFor(side: String, atNanos: Long): ReplayCombatant? = when (side) {
        "PLAYER" -> playerIdentityTrack.combatantAt(atNanos)
        "OPPONENT" -> opponentIdentityTrack.combatantAt(atNanos)
        else -> null
    }

    internal fun combatantAppearancesForSprites(): Pair<List<ReplayCombatant>, List<ReplayCombatant>> {
        fun sprites(track: ReplayIdentityTrack) = track.appearances().map { seen ->
            ReplayCombatant(seen.speciesName, seen.speciesId, seen.atNanos, seen.basis, playerTeamSlot = seen.playerTeamSlot)
        }
        val opponentSprites = sprites(opponentIdentityTrack) + reviewedOpponentSwitches.flatMap { listOf(it.outgoing, it.incoming) }
        return sprites(playerIdentityTrack) to opponentSprites
    }

    internal fun combatantAlternateFacingsForSprites(): List<ReplayCombatant> = chargeCameraWindows.mapNotNull { camera ->
        combatantFor("PLAYER", camera.playerFrontFrames.first)
    }.distinctBy { it.speciesId to it.speciesName }

    private fun replayCadence(payload: Any): ReplayCadence? = when (payload) {
        is ArchivedActiveHpBarBorderCadenceMeasured -> ReplayCadence(
            oppositeSide(payload.damagedBarSide), payload.intervalNanos, "HP_BORDER"
        )
        is ArchivedFastMoveRecipientVisualCadenceMeasured -> ReplayCadence(
            oppositeSide(payload.damagedSide), payload.intervalNanos, "RECIPIENT_VISUAL"
        )
        is ArchivedActiveHpBarMotionCadenceMeasured -> ReplayCadence(
            payload.movingSide, payload.intervalNanos, "HP_MOTION"
        )
        else -> null
    }

    private fun resolveBufferedMove(moves: List<Move>, intervals: List<Long>): Move? {
        if (intervals.size < REPLAY_REQUIRED_CADENCE_INTERVALS) return null
        val durationGroups = moves
            .filter { it.turns != null }
            .groupBy { it.turns!! * REPLAY_TURN_NANOS }
            .mapNotNull { (expected, sameDurationMoves) ->
                val tolerance = max(
                    REPLAY_MIN_CADENCE_TOLERANCE_NANOS,
                    (expected * REPLAY_RELATIVE_CADENCE_TOLERANCE).toLong()
                )
                val support = intervals.count { abs(it - expected) <= tolerance }
                support.takeIf { it >= REPLAY_REQUIRED_CADENCE_INTERVALS }
                    ?.let { ReplayMoveCandidate(sameDurationMoves, support) }
            }
        val strongestCount = durationGroups.maxOfOrNull { it.support } ?: return null
        val strongest = durationGroups.filter { it.support == strongestCount }.singleOrNull() ?: return null
        strongest.moves.singleOrNull()?.let { return it }
        val highestEnergy = strongest.moves.maxOfOrNull { it.energy } ?: return null
        return strongest.moves.filter { it.energy == highestEnergy }.singleOrNull()
    }

    /**
     * Older or interrupted recordings can contain exact announcement text even
     * when the typed species witness failed. A completed replay may use that
     * preserved text without changing the archive or pretending it was live OCR.
     */
    private fun reconstructAnnouncementTracks(): Pair<List<ReplayIdentityObservation>, List<ReplayIdentityObservation>> {
        if (canonicalSpecies.isEmpty()) return emptyList<ReplayIdentityObservation>() to emptyList()
        // Identity recovery precedes charge reconstruction. Use the recorded
        // boundary here; the presentation end also depends on those charges
        // and cannot be evaluated while their identity tracks are being built.
        val player = mutableListOf<ReplayIdentityObservation>()
        val opponent = mutableListOf<ReplayIdentityObservation>()
        replayArticles.forEach { article ->
            if (article.sourceId != "ANNOUNCEMENT_WITNESS") return@forEach
            val text = (article.payload as? ArchivedRawText)?.value?.trim() ?: return@forEach
            val announced = ENTRY_PATTERN.matchEntire(text)?.groupValues?.get(1)?.trim()
            val moveUser = MOVE_PATTERN.matchEntire(text)?.groupValues?.get(1)?.trim()
            val candidate = announced ?: moveUser ?: return@forEach
            val species = canonicalSpecies[normalizeSpeciesName(candidate)] ?: return@forEach
            val atNanos = article.monotonicTimeNanos ?: return@forEach
            val entryTransition = if (announced != null) archivedEntryTransition(species.key, atNanos, replayArticles) else null
            val side = if (announced != null) {
                archivedEntrySide(species.key, atNanos, replayArticles) ?: return@forEach
            } else {
                archivedNamedMoveSide(species.key, atNanos, replayArticles) ?: return@forEach
            }
            val entryBar = if (announced != null && side == "OPPONENT")
                ReplaySliverExchange.incomingBar(replayArticles, audioRecovery, species.value, atNanos) else null
            val observation = ReplayIdentityObservation(
                side = side,
                speciesName = species.key,
                speciesId = species.value,
                atNanos = entryBar?.firstSeenAt ?: atNanos,
                basis = "RECONSTRUCTED FROM ARCHIVED ANNOUNCEMENT",
                articleId = article.articleId,
                evidenceArticleIds = entryTransition?.evidenceArticleIds.orEmpty() + entryBar?.evidenceIds.orEmpty(),
            )
            val destination = if (side == "PLAYER") player else opponent
            if (destination.lastOrNull()?.speciesName != observation.speciesName) destination += observation
        }
        return player to opponent
    }

    companion object {
        private val ENTRY_PATTERN = Regex("^Go,\\s*(.+?)!*$", RegexOption.IGNORE_CASE)
        private val MOVE_PATTERN = Regex("^(.+?)\\s+used\\s+.+!*$", RegexOption.IGNORE_CASE)
        private val NAMED_MOVE_PATTERN = Regex("^(.+?)\\s+used\\s+(.+?)[!.]*$", RegexOption.IGNORE_CASE)

        private fun qualifiedCropIdentities(crops: List<ReplayIdentityObservation>, rows: List<ArchivedRealityArticle>,
            configuration: ArchivedPlayerTeamConfiguration): List<ReplayIdentityObservation> {
            if (crops.isEmpty()) return crops
            val boundary = rows.badgeBattleBoundary()?.monotonicTimeNanos
            val preBattleOnly = boundary == null && rows.hasPreBattleScreen()
            val byId by lazy { rows.associateBy { it.articleId } }
            return crops.filter { identity ->
                if (identity.basis != "RECONSTRUCTED FROM ARCHIVED SPECIES CROP") return@filter true
                if (preBattleOnly || (boundary != null && identity.atNanos < boundary)) return@filter false
                val exact = identity.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT")
                val source = identity.articleId?.let(byId::get)
                val crop = source?.payload as? ArchivedCropCaptured
                if (identity.articleId != null) {
                    val expected = if (identity.side == "PLAYER") BattleCropContracts.playerActiveSpeciesText.cropName
                        else BattleCropContracts.opponentActiveSpeciesText.cropName
                    if (crop?.cropName != expected || source?.monotonicTimeNanos != identity.atNanos) return@filter false
                }
                if (exact == false && (boundary == null || crop?.nativeTeamBadgePresent != true)) return@filter false
                exact == true || identity.side != "PLAYER" ||
                    !configuration.conflictsWithFullRoster(identity.speciesName, identity.atNanos)
            }
        }

        /** A saved slot establishes possible team membership. Only a battle appearance or use enters the audio pool. */
        fun audioParticipantNames(archive: MatchArchive, crops: List<ReplayIdentityObservation>): Set<String> {
            val rows = archive.withQualifiedBattleIdentities().withWitnessedBattleStart().articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
            val start = rows.badgeBattleBoundary()?.monotonicTimeNanos ?: return emptySet()
            val end = rows.filter { it.payload is ArchivedMatchEnded }.minOfOrNull { it.monotonicTimeNanos!! } ?: return emptySet()
            val configuration = ArchivedPlayerTeamConfiguration(rows)
            val selected = configuration.rosterSlotsAt(start).values.toSet()
            val sightings = mapOf("PLAYER" to linkedSetOf<String>(), "OPPONENT" to linkedSetOf())
            val otherEvidence = mapOf("PLAYER" to linkedSetOf<String>(), "OPPONENT" to linkedSetOf())
            qualifiedCropIdentities(crops.filter { it.atNanos in start..end }, rows, configuration)
                .forEach { sightings[it.side]?.add(it.speciesName) }
            for (row in rows) {
                if (row.monotonicTimeNanos!! !in start..end) continue
                when (val p = row.payload) {
                    is ArchivedActivePokemonSpeciesWitnessed -> {
                        if (row.sourceId != "DECISIVE_BATTLE_CRY_SPECIES_WITNESS") sightings[p.side]?.add(p.speciesName)
                    }
                    is ArchivedPlayerActiveIdentityResolved -> sightings.getValue("PLAYER").add(p.speciesName)
                    is ArchivedActivePokemonFaintedWitnessed -> p.speciesName?.let { otherEvidence[p.side]?.add(it) }
                    is ArchivedFastMoveIdentified -> otherEvidence[p.side]?.add(p.speciesName)
                    is ArchivedChargedMoveEnergySpent -> otherEvidence[p.side]?.add(p.speciesName)
                    is ArchivedRawText -> if (row.sourceId == "ANNOUNCEMENT_WITNESS") {
                        val text = p.value.trim()
                        val speaker = (ENTRY_PATTERN.matchEntire(text) ?: MOVE_PATTERN.matchEntire(text))
                            ?.groupValues?.get(1)?.trim()
                        selected.firstOrNull { it.equals(speaker, ignoreCase = true) }
                            ?.let { otherEvidence.getValue("PLAYER").add(it) }
                    }
                    else -> Unit
                }
            }
            return buildSet {
                for ((side, observed) in sightings) {
                    val corroborated = otherEvidence.getValue(side)
                    val named = observed + corroborated
                    val allowed = if (side == "PLAYER" && selected.size == 3) {
                        named.filter { name -> selected.any { it.equals(name, ignoreCase = true) } }
                    } else named
                    // With conflicting historical identities, only admit the unambiguous evidence tier.
                    val candidates = allowed.distinctBy(::normalizeSpeciesName)
                    val trusted = candidates.filter { it in observed }
                    val scoped = when {
                        candidates.size <= 3 -> candidates
                        trusted.size <= 3 -> trusted
                        else -> trusted.filter { it in corroborated }.takeIf { it.size <= 3 }.orEmpty()
                    }
                    addAll(scoped)
                }
            }
        }

        fun referencedSpeciesNames(archive: MatchArchive): Set<String> = buildSet {
            archive.withQualifiedBattleIdentities().withWitnessedBattleStart().articles.forEach { article ->
                when (val payload = article.payload) {
                    is ArchivedActivePokemonSpeciesWitnessed -> add(payload.speciesName)
                    is ArchivedPlayerActiveIdentityResolved -> add(payload.speciesName)
                    is ArchivedFastMoveIdentified -> add(payload.speciesName)
                    is ArchivedChargedMoveEnergySpent -> add(payload.speciesName)
                    is ArchivedActivePokemonFaintedWitnessed -> payload.speciesName?.let(::add)
                    is ArchivedPokemonIdentified -> add(payload.species)
                    is ArchivedPlayerTeamRosterSlotWitnessed -> add(payload.speciesName)
                    is ArchivedPlayerTeamSlotConfigured -> add(payload.speciesName)
                    is ArchivedRawText -> if (article.sourceId == "ANNOUNCEMENT_WITNESS") {
                        ENTRY_PATTERN.matchEntire(payload.value.trim())?.groupValues?.get(1)?.trim()?.let(::add)
                        MOVE_PATTERN.matchEntire(payload.value.trim())?.groupValues?.get(1)?.trim()?.let(::add)
                    }
                    else -> Unit
                }
            }
        }

        private fun normalizeSpeciesName(value: String): String =
            value.uppercase().filter(Char::isLetterOrDigit)
    }
}

private data class ReplayIdentityGap(
    val times: LongRange, val hpCheckOnly: Boolean, val spriteRecheckOnly: Boolean,
)

private class ReplayIdentityTrack private constructor(
    private val observations: List<ReplayIdentityObservation>,
    private val visibleFromNanos: Long,
    private val unresolved: List<ReplayIdentityGap>,
) {
    fun stableObservation(from: Long, through: Long): ReplayIdentityObservation? {
        if (from < visibleFromNanos || unresolved.any { it.times.first <= through && it.times.last >= from }) return null
        // A backfilled opening sprite does not establish source-time ownership.
        val owner = observations.lastOrNull { it.atNanos <= from } ?: return null
        if (owner.articleId == null && owner.evidenceArticleIds.isEmpty()) return null
        val species = normalize(owner.speciesName)
        // Also check for competing readings at the anchor itself.
        if (observations.any { it.atNanos in owner.atNanos..through && normalize(it.speciesName) != species }) return null
        return owner
    }

    fun entranceWindows(): List<Triple<Long, ReplayIdentityObservation, ReplayIdentityObservation>> = unresolved.mapNotNull { gap ->
        val last = gap.times.last
        if (last == Long.MAX_VALUE || last - gap.times.first > 40_000_000_000L) return@mapNotNull null
        val old = observations.lastOrNull { it.atNanos < gap.times.first } ?: return@mapNotNull null
        if (old.speciesId == null) return@mapNotNull null
        val next = observations.firstOrNull { it.atNanos == last + 1 && it.speciesId != null &&
            (it.basis == "RECONSTRUCTED FROM ARCHIVED ANNOUNCEMENT" ||
                it.sourceId == "OPPONENT_SPECIES_OVERLAY_PIPELINE" && it.evidenceArticleIds.isNotEmpty() ||
                it.basis.contains("CROP") && it.articleId != null) } ?: return@mapNotNull null
        if (old.speciesId == next.speciesId) null else Triple(gap.times.first, old, next)
    }

    fun gapAt(at: Long) = unresolved.firstOrNull { at in it.times }
    fun uncertain(at: Long) = gapAt(at) != null

    fun nativeBadgeAt(at: Long, side: String, rowFor: (String) -> ArchivedRealityArticle?): Boolean {
        val cropName = if (side == "PLAYER") "PlayerActiveSpeciesTextCrop" else "OpponentActiveSpeciesTextCrop"
        return observations.any { seen ->
            seen.atNanos == at && seen.sourceId == "${side}_SPECIES_OVERLAY_PIPELINE" && seen.speciesId != null &&
                seen.evidenceArticleIds.any crop@ { id ->
                    val row = rowFor(id) ?: return@crop false
                    val crop = row.payload as? ArchivedCropCaptured
                    row.monotonicTimeNanos == at && crop?.cropName == cropName && crop.nativeTeamBadgePresent == true
                }
        }
    }
    fun appearances(): List<ReplayIdentityObservation> = buildList {
        observations.groupBy { it.atNanos }.values.map { it.last() }.forEach { observation ->
            if (lastOrNull()?.speciesName?.let(::normalize) != normalize(observation.speciesName)) {
                add(if (isEmpty()) observation.copy(atNanos = visibleFromNanos) else observation)
            }
        }
    }
    private val hpAppearances = buildList<ReplayHpAppearance> {
        observations.forEach { observation ->
            val key = normalize(observation.speciesName)
            if (lastOrNull()?.speciesKey != key) {
                add(ReplayHpAppearance(key, if (isEmpty()) visibleFromNanos else observation.atNanos))
            }
        }
    }

    private val boundedHpAppearances = (hpAppearances + unresolved.flatMap { (gap) ->
        buildList {
            add(ReplayHpAppearance("", gap.first))
            if (gap.last < Long.MAX_VALUE) {
                val at = gap.last + 1
                val previous = hpAppearances.lastOrNull { it.start < gap.first }
                hpAppearances.lastOrNull { it.start <= at }?.let {
                    add(it.copy(start = at, reconfirmed = previous?.speciesKey == it.speciesKey))
                }
            }
        }
    }).sortedBy { it.start }

    fun hpAppearancesAt(cursorNanos: Long): List<ReplayHpAppearance> =
        boundedHpAppearances.takeWhile { it.start <= cursorNanos }

    fun nextAppearanceAfter(cursorNanos: Long): Long? = hpAppearances.firstOrNull { it.start > cursorNanos }?.start

    fun appearanceStartAt(cursorNanos: Long): Long {
        var index = observations.indexOfLast { it.atNanos <= cursorNanos }.coerceAtLeast(0)
        while (index > 0 && normalize(observations[index - 1].speciesName) == normalize(observations[index].speciesName)) {
            index--
        }
        return if (index == 0) visibleFromNanos else observations[index].atNanos
    }

    fun combatantAt(cursorNanos: Long): ReplayCombatant? {
        if (cursorNanos < visibleFromNanos || uncertain(cursorNanos)) return null
        // The first known combatant is available for the opening interval, but
        // its later establishment stays visible in the replay UI. Each later
        // identity article begins the next known interval.
        val observation = observations.lastOrNull { it.atNanos <= cursorNanos }
            ?: observations.firstOrNull()
            ?: return null
        return ReplayCombatant(
            observation.speciesName,
            observation.speciesId,
            observation.atNanos,
            observation.basis,
            playerTeamSlot = observation.playerTeamSlot,
        )
    }

    companion object {
        fun from(
            articles: List<ArchivedRealityArticle>,
            side: String,
            reconstructed: List<ReplayIdentityObservation>,
            visibleFromNanos: Long,
            matchStartNanos: Long? = null,
            reviewedCameraHp: Set<String> = emptySet(),
        ): ReplayIdentityTrack {
            val cropsById = articles.filter { it.payload is com.example.overdex.battle.archive.ArchivedCropCaptured }
                .associateBy { it.articleId }
            val observed = articles.mapNotNull { article ->
                val species = article.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return@mapNotNull null
                // Older archives have roster-attributed Gourgeist announcements
                // on the wrong side because the roster called it (Average).
                // Repair only the unsided announcement inference, never a badge.
                if (article.sourceId == "TEAM_SELECT_LEAD_INFERENCE" && configuredLeadContradicted(articles)) return@mapNotNull null
                val badgeCrop = if (article.sourceId == "${species.side}_SPECIES_OVERLAY_PIPELINE")
                    article.evidenceReferences.orEmpty().mapNotNull(cropsById::get).singleOrNull {
                        val crop = it.payload as com.example.overdex.battle.archive.ArchivedCropCaptured
                        crop.nativeTeamBadgePresent != false && crop.cropName ==
                            (if (species.side == "PLAYER") "PlayerActiveSpeciesTextCrop" else "OpponentActiveSpeciesTextCrop")
                    } else null
                // Compact archives may retain the OCR testimony and its image reference
                // without the crop article. This specific reader stamps the use with
                // the image capture clock; recordedAt is its later publication time.
                val compactBadgeRefs = article.evidenceReferences.orEmpty().takeIf {
                    cropsById.isEmpty() && article.sourceId == "${species.side}_SPECIES_OVERLAY_PIPELINE" &&
                        species.ocrMatchBasis?.startsWith("EXACT_CATALOGUE_TEXT") == true &&
                        species.ocrText?.trim().equals(species.speciesName, true)
                }.orEmpty()
                val at = badgeCrop?.monotonicTimeNanos ?: article.monotonicTimeNanos ?: return@mapNotNull null
                val entryTransition = if (article.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS")
                    archivedEntryTransition(species.speciesName, at, articles) else null
                val attributedSide = when (article.sourceId) {
                    "ANNOUNCEMENT_SPECIES_ROSTER_ATTRIBUTION_WITNESS" -> archivedNamedMoveSide(species.speciesName, at, articles)
                    "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" -> archivedEntrySide(species.speciesName, at, articles)
                    else -> species.side
                }
                if (attributedSide != side) return@mapNotNull null
                ReplayIdentityObservation(
                    side,
                    species.speciesName,
                    species.speciesId,
                    at,
                    if (attributedSide == species.side) "OBSERVED SPECIES" else "RECONSTRUCTED ANNOUNCEMENT SIDE / ACTIVE BADGE AND ROSTER",
                    sourceId = article.sourceId,
                    confidence = article.confidence,
                    articleId = article.articleId,
                    evidenceArticleIds = entryTransition?.evidenceArticleIds.orEmpty() + listOfNotNull(badgeCrop?.articleId) + compactBadgeRefs,
                )
            }
            val contradictedCries = observed.filter { candidate ->
                candidate.sourceId == DECISIVE_CRY_SOURCE &&
                    isBracketedCryContradiction(candidate, reconstructed + observed)
            }.associateBy { requireNotNull(it.articleId) }
            val timeAdjustedObserved = backdateImmediateOpeningPlayerSwitch(
                side = side,
                articles = articles,
                reconstructed = reconstructed,
                observed = observed.filterNot { it.articleId in contradictedCries },
                matchStartNanos = matchStartNanos,
            )
            // Completed replay can learn different intervals from different
            // evidence paths. One accepted identity must not discard switches
            // recovered from archived crops or announcements. At the same
            // instant, stronger live testimony sorts last and therefore wins.
            val formIdentity = if (side == "PLAYER") ReplayPlayerFormIdentity(articles, contradictedCries) else null
            val combined = ((reconstructed + timeAdjustedObserved).map { formIdentity?.refine(it) ?: it } +
                formIdentity?.observations().orEmpty()).sortedWith(
                compareBy<ReplayIdentityObservation> { it.atNanos }
                    .thenBy { identityBasisPriority(it.basis) }
            )
            // An HP discrepancy asks for another identity check. The last-ball badge
            // and a later, independently sided cry can confirm the same appearance.
            val lastBallIds = articles.filter { row ->
                val count = row.payload as? ArchivedOpponentBattleResourceCountMeasured
                row.sourceId == "OPPONENT_POKE_BALLS_WITNESS" && count?.resource == "POKE_BALLS" &&
                    count.maximumCount == 3 && count.visibleCount == 1
            }.mapTo(hashSetOf()) { it.articleId }
            val terminal = articles.filter { row ->
                val faint = row.payload as? ArchivedActivePokemonFaintedWitnessed
                row.sourceId == "REPLAY_TERMINAL_CHARGED_FAINT_PROJECTION" && side == "OPPONENT" &&
                    faint?.side == side && faint.speciesId != null && faint.basis == DepartureCryFaint.LAST &&
                    row.evidenceReferences.orEmpty().any(lastBallIds::contains)
            }
            val gaps = unresolvedIntervals(side, articles, combined, reviewedCameraHp).filterNot { gap ->
                gap.hpCheckOnly && terminal.any { row ->
                    val cryAt = requireNotNull(row.monotonicTimeNanos)
                    val id = (row.payload as ArchivedActivePokemonFaintedWitnessed).speciesId
                    cryAt in gap.times && combined.lastOrNull { it.atNanos <= gap.times.first }?.speciesId == id &&
                        combined.none { it.atNanos in gap.times.first..cryAt && it.speciesId != id }
                }
            }
            return ReplayIdentityTrack(combined, visibleFromNanos, gaps)
        }

        private fun unresolvedIntervals(side: String, articles: List<ArchivedRealityArticle>,
            observations: List<ReplayIdentityObservation>, reviewedCameraHp: Set<String>): List<ReplayIdentityGap> {
            val cameraHp = if (side == "PLAYER") {
                val changes = observations.zipWithNext().mapNotNull { (before, after) ->
                    after.atNanos.takeIf { normalize(before.speciesName) != normalize(after.speciesName) ||
                        (before.playerTeamSlot != null && after.playerTeamSlot != null && before.playerTeamSlot != after.playerTeamSlot) }
                }
                reviewedCameraHp + incomingChargeCameraHpIds(articles, changes)
            } else reviewedCameraHp
            val projectedLosses = articles.filter { row ->
                val faint = row.payload as? ArchivedActivePokemonFaintedWitnessed
                faint?.side == side && (faint.basis == ReplayTeamLossProjection.BASIS ||
                    row.sourceId == "${side}_POKEMON_FAINT_WITNESS" &&
                    faint.basis in setOf("${side}_POKE_BALL_COUNT_DECREASE",
                        "${side}_POKE_BALL_COUNT_DECREASE_WITH_BATTLE_CRY"))
            }.groupBy { it.monotonicTimeNanos }
            val badgeRows = articles.filter { it.sourceId == "${side}_SPECIES_OVERLAY_PIPELINE" }
                .flatMap { badge -> badge.evidenceReferences.orEmpty().map { it to badge.articleId } }
                .groupBy({ it.first }, { it.second })
            val checks = articles.mapNotNull { row ->
                val check = row.payload as? ArchivedSpeciesCheckMeasured ?: return@mapNotNull null
                if (check.side != side || check.status != "OPENED" ||
                    check.reason !in com.example.overdex.battle.observation.SpeciesCheckCoordinator.VERIFICATION_REASONS) return@mapNotNull null
                if (check.reason == "HP_CONTRADICTION" && row.evidenceReferences.orEmpty().singleOrNull() in cameraHp)
                    return@mapNotNull null
                // The count can catch up after the replacement has entered. Keep its
                // verified appearance when this exact drop was assigned to the outgoing Pokémon.
                if (check.reason == "BALL_DECREASE" && side == "OPPONENT" && observations.any { identity ->
                        identity.sourceId == ReplayLastBallReturn.SOURCE && identity.atNanos <= check.triggerMonotonicNanos &&
                            row.evidenceReferences.orEmpty().singleOrNull()?.let { it in identity.evidenceArticleIds } == true
                    }) return@mapNotNull null
                if (check.reason == "BALL_DECREASE" && confirmedReplacementBeforeCount(side, row,
                        check.triggerMonotonicNanos, observations, projectedLosses[check.triggerMonotonicNanos].orEmpty(),
                        badgeRows[row.evidenceReferences.orEmpty().singleOrNull()].orEmpty(), articles)) {
                    return@mapNotNull null
                }
                // The exact profile that opened this HP check is already
                // linked to the incoming appearance by the later badge.
                if (check.reason == "HP_CONTRADICTION" && observations.any { it.sourceId == "REPLAY_ARCHIVED_HP_HANDOFF" &&
                        it.atNanos <= check.triggerMonotonicNanos && row.evidenceReferences.orEmpty().any(it.evidenceArticleIds::contains) }) {
                    return@mapNotNull null
                }
                check
            }.sortedBy { it.triggerMonotonicNanos }
            val hp = com.example.overdex.battle.observation.AppearanceHpBudget()
            val result = mutableListOf<ReplayIdentityGap>()
            var hpCheckOnly = true
            var spriteRecheckOnly = true
            var i = 0
            var j = 0
            var since: Long? = null
            var species: String? = null
            for (row in articles) {
                val now = row.monotonicTimeNanos ?: continue
                while (j < checks.size && checks[j].triggerMonotonicNanos <= now) {
                    val check = checks[j++]
                    since = since ?: check.triggerMonotonicNanos
                    hpCheckOnly = hpCheckOnly && check.reason == "HP_CONTRADICTION"
                    spriteRecheckOnly = spriteRecheckOnly && check.reason in setOf("HP_CONTRADICTION", "DEPARTURE")
                }
                while (i < observations.size && observations[i].atNanos <= now) {
                    val seen = observations[i++]
                    val pending = since
                    if (pending != null && seen.atNanos >= pending &&
                        (seen.sourceId == ReplayVideoReview.ENTRY_SOURCE || seen.sourceId == ReplayLastBallReturn.SOURCE || seen.sourceId == "REPLAY_ENTRANCE_AUDIO" || seen.sourceId == "REPLAY_ARCHIVED_HP_HANDOFF" || seen.basis.startsWith("PAIRED") || seen.basis.contains("ANNOUNCEMENT") ||
                            (seen.sourceId == "${side}_SPECIES_OVERLAY_PIPELINE" && seen.evidenceArticleIds.isNotEmpty()) ||
                            seen.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" || seen.basis.contains("CROP"))) {
                        if (pending < seen.atNanos) result += ReplayIdentityGap(pending until seen.atNanos, hpCheckOnly, spriteRecheckOnly)
                        since = null
                        hpCheckOnly = true
                        spriteRecheckOnly = true
                        if (seen.speciesName.equals(species, true)) hp.reset(seen.atNanos)
                    }
                    if (!seen.speciesName.equals(species, true)) hp.beginAppearance(seen.speciesName, seen.atNanos)
                    species = seen.speciesName
                }
                val p = row.payload as? ArchivedCompleteHpBarObserved ?: continue
                if (row.articleId in cameraHp) continue
                if (species != null && since == null && p.side == side && row.evidenceReferences.isNullOrEmpty() &&
                    row.sourceId == "COMPLETE_${side}_HP_BAR_FRAME_WITNESS" &&
                    hp.contradicts(now, p.status, p.interiorColumns, p.liveColumns, p.damageColumns, p.unmaskedUncertainColumns)) {
                    since = now
                }
            }
            since?.let { result += ReplayIdentityGap(it..Long.MAX_VALUE, hpCheckOnly, spriteRecheckOnly) }
            return result
        }

        private fun confirmedReplacementBeforeCount(
            side: String,
            check: ArchivedRealityArticle,
            at: Long,
            observations: List<ReplayIdentityObservation>,
            losses: List<ArchivedRealityArticle>,
            recheckBadges: List<String>,
            articles: List<ArchivedRealityArticle>,
        ): Boolean {
            val count = check.evidenceReferences.orEmpty().singleOrNull() ?: return false
            // The archived faint and a Replay projection may both name the same
            // outgoing combatant. A conflicting loss owner keeps the check open.
            val linked = losses.filter { count in it.evidenceReferences.orEmpty() }
            val fainted = linked.map { (it.payload as ArchivedActivePokemonFaintedWitnessed).speciesId }
                .distinct().singleOrNull() ?: return linked.isEmpty() &&
                independentlyBracketedLastBallEntry(side, count, at, observations, articles)
            val refs = linked.flatMap { it.evidenceReferences.orEmpty() }.toSet()
            val entry = observations.lastOrNull {
                it.atNanos <= at && it.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" &&
                    it.speciesId != null && it.speciesId != fainted && it.articleId in refs
            } ?: return confirmedLastBallBadge(side, count, at, fainted, refs, observations, articles)
            val badge = observations.firstOrNull {
                it.atNanos > entry.atNanos && it.speciesId == entry.speciesId &&
                    it.sourceId == "${side}_SPECIES_OVERLAY_PIPELINE" && it.evidenceArticleIds.isNotEmpty() &&
                    (it.atNanos <= at && it.articleId in refs ||
                        // The targeted recheck can capture its confirming badge
                        // just after the delayed count. Require the same count
                        // in its custody chain, not merely a later familiar name.
                        it.atNanos > at && it.atNanos - at <= 2_000_000_000L &&
                        it.articleId in recheckBadges)
            } ?: return false
            return observations.lastOrNull { it.atNanos < entry.atNanos && it.speciesId != entry.speciesId }
                ?.speciesId == fainted && observations.none {
                it.atNanos in entry.atNanos..maxOf(at, badge.atNanos) && it.speciesId != entry.speciesId
            }
        }

        /** A delayed count can leave the outgoing owner unresolved without
         * undoing a separately witnessed entry. Keep only the confirmed sprite. */
        private fun independentlyBracketedLastBallEntry(side: String, countId: String, at: Long,
            observations: List<ReplayIdentityObservation>, articles: List<ArchivedRealityArticle>): Boolean {
            if (side != "OPPONENT") return false
            val byId = articles.groupBy { it.articleId }.mapValues { (_, rows) -> rows.distinct().singleOrNull() }
            fun count(row: ArchivedRealityArticle): Int? {
                val p = row.payload as? ArchivedOpponentBattleResourceCountMeasured ?: return null
                return p.visibleCount.takeIf { row.sourceId == "OPPONENT_POKE_BALLS_WITNESS" &&
                    p.resource == "POKE_BALLS" && p.maximumCount == 3 && it in 1..3 }
            }
            val loss = byId[countId] ?: return false
            if (loss.monotonicTimeNanos != at || count(loss) != 1 ||
                articles.lastOrNull { (it.monotonicTimeNanos ?: Long.MAX_VALUE) < at && count(it) != null }
                    ?.let(::count) != 2) return false
            fun exactBadge(obs: ReplayIdentityObservation): String? {
                val row = obs.articleId?.let(byId::get) ?: return null
                val p = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return null
                if (row.sourceId != "OPPONENT_SPECIES_OVERLAY_PIPELINE" ||
                    p.ocrMatchBasis?.startsWith("EXACT") != true || p.speciesId != obs.speciesId ||
                    row.confidence?.let { it in .80f..1f } != true) return null
                return obs.evidenceArticleIds.singleOrNull { id ->
                    val crop = byId[id]
                    crop?.monotonicTimeNanos == obs.atNanos &&
                        (crop?.payload as? ArchivedCropCaptured)?.nativeTeamBadgePresent == true
                }
            }
            val before = observations.lastOrNull { it.atNanos <= at } ?: return false
            val beforeCrop = exactBadge(before) ?: return false
            val entry = observations.lastOrNull { it.atNanos < before.atNanos &&
                it.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" } ?: return false
            val entryRow = entry.articleId?.let(byId::get) ?: return false
            val species = before.speciesId ?: return false
            if (entry.speciesId != species || before.articleId !in entryRow.evidenceReferences.orEmpty() ||
                before.atNanos - entry.atNanos > 3_000_000_000L || at - before.atNanos > 3_000_000_000L ||
                observations.lastOrNull { it.atNanos < entry.atNanos }?.speciesId.let { it == null || it == species }) return false
            val after = observations.firstOrNull { it.atNanos - at in 1..10_000_000_000L &&
                it.speciesId == species && exactBadge(it)?.let { id -> id != beforeCrop } == true } ?: return false
            return observations.none { it.atNanos in entry.atNanos..after.atNanos && it.speciesId != species } &&
                articles.none { row -> (row.monotonicTimeNanos ?: Long.MIN_VALUE) in at..after.atNanos &&
                    (count(row)?.let { it != 1 } == true || row.payload is ArchivedMatchEnded ||
                        row.payload == ArchivedObservationRestartedByUser || row.payload == ArchivedScreenIgnoredByUser ||
                        row.payload == ArchivedObservationSessionStoppedByUser) }
        }

        /** The prior loss can itself cite the incoming native badge. If that
         * leaves exactly one ball, a second exact native badge for the same
         * appearance keeps the count recheck from hiding the survivor. */
        private fun confirmedLastBallBadge(side: String, countId: String, at: Long, fainted: Int,
            refs: Set<String>, observations: List<ReplayIdentityObservation>, articles: List<ArchivedRealityArticle>): Boolean {
            if (side != "OPPONENT") return false
            val byId = articles.associateBy { it.articleId }
            val count = byId[countId] ?: return false
            val measured = count.payload as? ArchivedOpponentBattleResourceCountMeasured ?: return false
            if (count.sourceId != "OPPONENT_POKE_BALLS_WITNESS" || measured.resource != "POKE_BALLS" ||
                measured.visibleCount != 1 || measured.maximumCount != 3 || count.monotonicTimeNanos != at) return false
            fun exactNative(obs: ReplayIdentityObservation): Boolean {
                val row = obs.articleId?.let(byId::get) ?: return false
                val read = row.payload as? ArchivedActivePokemonSpeciesWitnessed ?: return false
                return obs.sourceId == "OPPONENT_SPECIES_OVERLAY_PIPELINE" && read.ocrMatchBasis?.startsWith("EXACT") == true &&
                    obs.evidenceArticleIds.any { id ->
                        val crop = byId[id]
                        crop?.monotonicTimeNanos == obs.atNanos &&
                            (crop?.payload as? ArchivedCropCaptured)?.nativeTeamBadgePresent == true
                    }
            }
            val entrance = observations.lastOrNull { it.atNanos <= at } ?: return false
            if (entrance.speciesId == null || entrance.speciesId == fainted || entrance.articleId !in refs ||
                at - entrance.atNanos !in 0..3_000_000_000L || !exactNative(entrance)) return false
            if (observations.lastOrNull { it.atNanos < entrance.atNanos && it.speciesId != entrance.speciesId }?.speciesId != fainted)
                return false
            val confirmed = observations.firstOrNull {
                it.atNanos - at in 1..16_000_000_000L && it.speciesId == entrance.speciesId && exactNative(it)
            } ?: return false
            return observations.none { it.atNanos in entrance.atNanos..confirmed.atNanos && it.speciesId != entrance.speciesId }
        }

        private fun isBracketedCryContradiction(
            candidate: ReplayIdentityObservation,
            all: List<ReplayIdentityObservation>,
        ): Boolean {
            val strongVisual = all.filter { observation ->
                observation.side == candidate.side &&
                    observation !== candidate &&
                    observation.sourceId != DECISIVE_CRY_SOURCE &&
                    (observation.sourceId?.contains("SPECIES_OVERLAY_PIPELINE") == true ||
                        observation.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" ||
                        observation.basis.contains("CROP") ||
                        observation.basis.contains("ANNOUNCEMENT"))
            }
            if (strongVisual.any { it.atNanos == candidate.atNanos &&
                    normalize(it.speciesName) == normalize(candidate.speciesName) }) return false
            val after = strongVisual.filter { it.atNanos > candidate.atNanos }.minByOrNull { it.atNanos } ?: return false
            val before = strongVisual.filter { it.atNanos < candidate.atNanos }.maxByOrNull { it.atNanos }
                ?: all.singleOrNull { it.side == "PLAYER" && candidate.side == "PLAYER" &&
                    it.basis == "CURRENT TEAM CONFIGURATION" && it.playerTeamSlot == 1 &&
                    it.atNanos <= candidate.atNanos }?.takeIf { lead ->
                    // The configured lead only has slot 1 here if party selection independently agreed.
                    val badge = strongVisual.filter { it.sourceId == "PLAYER_SPECIES_OVERLAY_PIPELINE" &&
                        it.confidence?.let { score -> score in .80f..1f } == true &&
                        it.atNanos - candidate.atNanos in 1..CRY_CONTRADICTION_WINDOW_NANOS }
                        .minByOrNull { it.atNanos }
                    badge != null && normalize(badge.speciesName) == normalize(lead.speciesName) &&
                        strongVisual.none { it.atNanos in candidate.atNanos..badge.atNanos &&
                            normalize(it.speciesName) != normalize(lead.speciesName) }
                }
                ?: return false
            return candidate.atNanos - before.atNanos <= CRY_CONTRADICTION_WINDOW_NANOS &&
                after.atNanos - candidate.atNanos <= CRY_CONTRADICTION_WINDOW_NANOS &&
                normalize(before.speciesName) == normalize(after.speciesName) &&
                normalize(candidate.speciesName) != normalize(before.speciesName)
        }

        /**
         * A completed archive may learn an immediate opening switch from badge
         * OCR only after that Pokemon has already attacked. Move the confirmed
         * identity back to its first player-hit evidence, without claiming it
         * was present before any battlefield evidence of the replacement.
         */
        private fun backdateImmediateOpeningPlayerSwitch(
            side: String,
            articles: List<ArchivedRealityArticle>,
            reconstructed: List<ReplayIdentityObservation>,
            observed: List<ReplayIdentityObservation>,
            matchStartNanos: Long?,
        ): List<ReplayIdentityObservation> {
            if (side != "PLAYER" || matchStartNanos == null) return observed
            val configuredLead = reconstructed.firstOrNull {
                it.basis == "CURRENT TEAM CONFIGURATION"
            } ?: return observed
            val replacement = observed
                .filter {
                    it.atNanos >= matchStartNanos &&
                        it.atNanos - matchStartNanos <= IMMEDIATE_OPENING_SWITCH_WINDOW_NANOS &&
                        normalize(it.speciesName) != normalize(configuredLead.speciesName)
                }
                .minByOrNull { it.atNanos }
                ?: return observed
            val firstPlayerHit = articles.firstNotNullOfOrNull { article ->
                val at = article.monotonicTimeNanos ?: return@firstNotNullOfOrNull null
                if (at !in matchStartNanos..replacement.atNanos) return@firstNotNullOfOrNull null
                val isPlayerHit = when (val payload = article.payload) {
                    is ArchivedFastMoveUseObserved -> payload.attackingSide == "PLAYER"
                    is ArchivedActiveHpBarDamageTickMeasured -> payload.damagedSide == "OPPONENT"
                    is ArchivedActiveHpBarBorderPulseObserved -> payload.damagedBarSide == "OPPONENT"
                    is ArchivedHpBarBorderPulse -> payload.barSide == "OPPONENT" && payload.status == "PRESENT"
                    is ArchivedFastMoveRecipientVisualArtifactMeasured -> payload.damagedSide == "OPPONENT"
                    else -> false
                }
                at.takeIf { isPlayerHit }
            } ?: return observed
            // A later badge must not steal attacks from a positively confirmed
            // lead. For nicknames, the paired charge labels are the confirmation
            // time even though the recovered appearance begins at the badge read.
            val supportingLeadIds = reconstructed.filter {
                normalize(it.speciesName) == normalize(configuredLead.speciesName) &&
                    it.basis.contains("BOTH CHARGE LABELS")
            }.flatMap { it.evidenceArticleIds }.toSet()
            val leadConfirmedAfterHit = articles.any { article ->
                val at = article.monotonicTimeNanos ?: return@any false
                if (at !in firstPlayerHit..replacement.atNanos) return@any false
                article.articleId in supportingLeadIds ||
                    ((article.payload as? ArchivedActivePokemonSpeciesWitnessed)?.let {
                        it.side == "PLAYER" && normalize(it.speciesName) == normalize(configuredLead.speciesName) &&
                            article.sourceId.contains("SPECIES_OVERLAY_PIPELINE")
                    } == true)
            }
            if (leadConfirmedAfterHit) return observed
            return observed.map {
                if (it.articleId == replacement.articleId) it.copy(
                    atNanos = firstPlayerHit,
                    basis = "OBSERVED SPECIES / FIRST PLAYER HIT",
                ) else it
            }
        }

        private fun normalize(value: String): String = value.uppercase().filter(Char::isLetterOrDigit)

        private fun identityBasisPriority(basis: String): Int = when {
            basis.startsWith("RESOLVED PLAYER IDENTITY") -> 4
            basis == "CURRENT TEAM CONFIGURATION" -> 0
            basis.contains("ANNOUNCEMENT") -> 1
            basis.contains("CROP") -> 2
            basis.startsWith("OBSERVED SPECIES") -> 3
            else -> 1
        }

        private const val DECISIVE_CRY_SOURCE = "DECISIVE_BATTLE_CRY_SPECIES_WITNESS"
        private const val CRY_CONTRADICTION_WINDOW_NANOS = 4_000_000_000L
        private const val IMMEDIATE_OPENING_SWITCH_WINDOW_NANOS = 10_000_000_000L
    }
}

@kotlinx.serialization.Serializable
data class ReplayIdentityObservation(
    val side: String,
    val speciesName: String,
    val speciesId: Int?,
    val atNanos: Long,
    val basis: String,
    val sourceId: String? = null,
    val confidence: Float? = null,
    val articleId: String? = null,
    val evidenceArticleIds: List<String> = emptyList(),
    val playerTeamSlot: Int? = null,
    val ocrMatchBasis: String? = null,
)

private data class ReplayLifecycleCue(val atNanos: Long, val side: String?, val text: String)

data class ReplayScene(
    /** The fixed replay coordinate system: PLAYER is left; OPPONENT is right. */
    val player: ReplayCombatant?,
    val opponent: ReplayCombatant?,
    val observedSpeciesNames: List<String>,
    val candidateSpeciesId: Int?,
    val candidateSimilarity: Float?,
    val outcome: String?,
    /** Energy generated from observed, identified fast-move cadence. */
    val playerGeneratedEnergy: Int,
    /** Energy generated from observed, identified fast-move cadence. */
    val opponentGeneratedEnergy: Int,
    /** Cost of named charged moves confirmed by preserved announcements. */
    val playerSpentEnergy: Int,
    /** Cost of named charged moves confirmed by preserved announcements. */
    val opponentSpentEnergy: Int,
    val fastMoveActions: List<ReplayFastMoveAction>,
    val chargedMoveActions: List<ReplayChargedMoveAction>,
    /** Complete, evenly spaced display sequence when continuation is established. */
    val countdownGlyph: String?,
    /** QTE grade milestone at the exact preserved physical pulse time. */
    val qteMilestone: String?,
    val qteMilestoneSide: String?,
    val latestEvidenceLabel: String,
    val announcement: String? = null,
    val playerResources: ReplayTeamResources = ReplayTeamResources(),
    val opponentResources: ReplayTeamResources = ReplayTeamResources(),
    val playerEnergy: ReplayEnergyState? = null,
    val opponentEnergy: ReplayEnergyState? = null,
    val playerHp: ReplayHpState? = null,
    val opponentHp: ReplayHpState? = null,
    val statChanges: List<ReplayStatChangeAction> = emptyList(),
    /** Presentation provenance; never presented as an original glyph witness. */
    val countdownFrame: ReplayCountdownFrame? = null,
    val decisionTimer: ReplayDecisionTimerState? = null,
    val playerChargedMoves: List<ReplayChargedMoveSlot> = emptyList(),
    /** Camera framing can ease out after impact without extending the attack. */
    val chargeFocus: ReplayChargeFocus? = null,
    val protectShield: ReplayProtectShield? = null,
    /** An attributed trainer entry, independent of the observed outcome. */
    val trainerConcession: ReplayCorrectionSide? = null,
    val inferredPlayerConcession: Boolean = false,
    val likelyConcession: ReplayCorrectionSide? = null,
    val reviewedConcession: ReplayCorrectionSide? = null,
    val heldPlayerSprite: ReplayCombatant? = null,
    val heldOpponentSprite: ReplayCombatant? = null,
    val combatEnded: Boolean = false,
    val lifecycleAnnouncement: String? = null,
    val playerFaintVisualInterval: ReplayFaintVisualInterval? = null,
    val playerFaintBurst: LongRange? = null,
    val playerChargeImpactProgress: Float? = null,
    val opponentFaintVisualInterval: ReplayFaintVisualInterval? = null,
    val chargeFinishingVisual: ReplayArchivedChargeVisual? = null,
    val playerSendInPose: ReplaySendInPose? = null,
    val reviewedPlayerSprite: ReplayCombatant? = null,
    val opponentSwitchArtwork: ReplayOpponentSwitchArtwork? = null,
    val playerSendInMaterialization: ReplaySendInMaterializationFrame? = null,
    val opponentSendInMaterialization: ReplaySendInMaterializationFrame? = null,
    val reviewedFastMoveArtwork: List<ReplayFastMoveArtwork> = emptyList(),
    val reviewedFastMoveBodyProgress: Map<String, Float> = emptyMap(),
    val chargeCamera: ReplayChargeCameraWindow? = null,
    val playerFacesCamera: Boolean = false,
    val chargeControlsHeld: Boolean = false,
    val playerBodyInFrame: Boolean = true,
    val opponentBodyInFrame: Boolean = true,
    val resultTransition: ReplayResultVisualFrame? = null,
) {
    internal val playerArtworkCombatant: ReplayCombatant? get() = reviewedPlayerSprite ?: player ?: heldPlayerSprite

    internal val playerArtworkMatchesState: Boolean
        get() = reviewedPlayerSprite == null || player?.speciesId == reviewedPlayerSprite.speciesId

    internal val opponentArtworkCombatant: ReplayCombatant?
        get() = if (opponentSwitchArtwork != null) opponentSwitchArtwork.combatant else opponent ?: heldOpponentSprite

    internal val opponentArtworkMatchesState: Boolean
        get() = opponentSwitchArtwork == null ||
            (opponent?.speciesId != null && opponent.speciesId == opponentArtworkCombatant?.speciesId)

    internal val fastMoveArtworkActions: List<ReplayFastMoveAction>
        get() {
            val playerCleared = playerSendInPose?.let { it.departureProgress == null && it.spriteOpacity == 0f } == true ||
                !playerArtworkMatchesState
            if (reviewedFastMoveArtwork.isEmpty() && !playerCleared) return fastMoveActions
            return fastMoveActions.filterNot { action ->
                (playerCleared && action.side == "PLAYER" && ReplayFastMoveRhythm.INFERRED in action.evidenceKinds) ||
                    reviewedFastMoveArtwork.any { it.matches(action) }
            } + reviewedFastMoveArtwork.mapNotNull { artwork ->
                artwork.progress?.let { artwork.scheduled.copy(progress = it, effectFade = artwork.effectFade) }
            }
        }
}

/** A reviewed cycle may still have no visible projectile at the current cursor. */
data class ReplayFastMoveArtwork(val scheduled: ReplayFastMoveAction, val progress: Float?, val effectFade: Float? = null) {
    internal fun matches(action: ReplayFastMoveAction): Boolean =
        scheduled.side == action.side && scheduled.startedAtNanos == action.startedAtNanos &&
            scheduled.impactAtNanos == action.impactAtNanos && scheduled.sourceArticleIds == action.sourceArticleIds
}

data class ReplayFastMoveAction(
    val side: String,
    val moveName: String?,
    val type: PokemonType?,
    val startedAtNanos: Long,
    val progress: Float,
    val evidenceKinds: Set<String> = emptySet(),
    val durationNanos: Long = 450_000_000L,
    val impactAtNanos: Long = startedAtNanos + durationNanos,
    val sourceArticleIds: Set<String> = emptySet(),
    val observedAtNanos: Set<Long> = emptySet(),
    /** Reference-duration presentation, not newly witnessed timing or energy. */
    val timingReconstructed: Boolean = false,
    /** Source times of attached HP damage observations; impactAtNanos is presentation timing. */
    val damageObservationTimesNanos: Set<Long> = emptySet(),
    val finishingAssociation: ReplayFinishingFastAssociation? = null,
    val performerOnField: Boolean = true,
    /** Cursor-driven fade of reviewed fire artwork. Null uses the ordinary projectile. */
    val effectFade: Float? = null,
)

data class ReplayChargedMoveAction(
    val side: String,
    val moveName: String?,
    val startedAtNanos: Long,
    val progress: Float,
    val evidenceKinds: Set<String> = emptySet(),
    val phase: ReplayChargePhase = ReplayChargePhase.STRIKING,
    val elapsedNanos: Long = 0L,
    val type: PokemonType? = null,
    val qteLevel: Int = 0,
    val qteLevelProgress: Float = 1f,
    /** Original rim interval and phase cue retained beside the presentation estimate. */
    val transition: ReplayChargeTransition? = null,
    val finishingAssociation: ReplayFinishingChargeAssociation? = null,
    /** Source-aligned banner boundary, even if the projectile was fitted to a separate impact. */
    val announcementAtNanos: Long = startedAtNanos,
    val hitsProtectShield: Boolean = false,
    val performerOnField: Boolean = true,
)

data class ReplayProtectShield(
    val defendingSide: String,
    val nanosSinceImpact: Long,
    val fadeNanos: Long = FADE_NANOS,
    val fadeDelayNanos: Long = 0,
) {
    companion object { const val FADE_NANOS = 280_000_000L }
}

enum class ReplayChargePhase { CHARGING, STRIKING }

data class ReplayHapticEvent(
    val atNanos: Long,
    val pulseCount: Int
)

private data class ReplayQteMilestone(
    val atNanos: Long, val label: String, val side: String,
    val hapticSupported: Boolean = true,
    val inferredFromUnlinkedMotion: Boolean = false,
)

private data class ReplayFastMoveUse(
    val side: String,
    val observedAtNanos: Long,
    val moveName: String?,
    val evidenceKinds: Set<String>,
    val canonical: Boolean = false,
    val articleIds: Set<String> = emptySet(),
    val sourceTimesNanos: Set<Long> = setOf(observedAtNanos),
    val damageTicks: List<ReplayFastMoveDamage> = emptyList(),
)

private enum class ReplayDefenseClaim { BLOCK, PANEL, SPEND }

private data class ReplayChargeDefense(
    val blockAt: Long? = null,
    val panelAt: Long? = null,
    val spendAt: Long? = null,
    val impact: Long? = null,
    val sourceArticleIds: List<String> = emptyList(),
) {
    val showsShield: Boolean get() = panelAt != null || spendAt != null
}

private data class ReplayChargedMoveUse(
    val side: String,
    val animationAtNanos: Long,
    val lastEvidenceAtNanos: Long,
    val moveName: String?,
    val anchorPriority: Int,
    val evidenceKinds: Set<String>,
    val preparationAtNanos: Long = animationAtNanos,
    val visualDurationNanos: Long = CHARGE_MOVE_VISUAL_NANOS,
    val transition: ReplayChargeTransition? = null,
    val sourceAtNanos: Long = animationAtNanos,
    val articleIds: Set<String> = emptySet(),
    val visualFinishByNanos: Long? = null,
    val shieldPromptAtNanos: Long? = null,
) {
    val displayPreparationAtNanos get() = shieldPromptAtNanos?.coerceAtMost(animationAtNanos) ?: preparationAtNanos
    val isCompleted get() = "OPEN_CHARGE_SEQUENCE" !in evidenceKinds
    val impactAtNanos get() = animationAtNanos + visualDurationNanos
    val visualEndAtNanos get() = minOf(visualFinishByNanos ?: Long.MAX_VALUE,
        impactAtNanos + if (visualDurationNanos < CHARGE_MOVE_VISUAL_NANOS) 0L else 120_000_000L)
}

private data class ReplayCadence(val side: String, val intervalNanos: Long, val basis: String)
private data class ReplayMoveCandidate(val moves: List<Move>, val support: Int)

data class ReplayCombatant(
    val speciesName: String,
    val speciesId: Int?,
    val identityEstablishedAtNanos: Long,
    val identityBasis: String = "OBSERVED SPECIES",
    val isFainted: Boolean = false,
    val faintedAtNanos: Long? = null,
    /** Result-only defeat; unlike isFainted, this makes no claim about KO or HP. */
    val defeatedAtNanos: Long? = null,
    /** Display-only impact alignment. The original faint/result instant above is retained. */
    val knockoutPresentationAtNanos: Long? = null,
    /** Fit the complete fall and colour drain before the next recorded identity. */
    val knockoutFinishByNanos: Long? = null,
    val knockoutBasis: String? = null,
    val knockoutSourceArticleIds: List<String> = emptyList(),
    val finishingChargeAssociation: ReplayFinishingChargeAssociation? = null,
    val finishingFastMoveAssociation: ReplayFinishingFastAssociation? = null,
    /** Explicit trainer attribution; not an automatically witnessed battle event. */
    val trainerFinishingMove: String? = null,
    val playerTeamSlot: Int? = null,
) {
    /** Presentation only; speciesName remains the original form/reference lookup key. */
    val displayName: String get() = BattleSpeciesDisplay.name(speciesName)
}

private data class ReplayPendingFastMove(val cycle: ReplayFastMoveCycle, val cueAtNanos: Long, val soundArticleId: String)

private const val PENDING_FAST_MOVE_DURING_INCOMING = "PENDING_FAST_MOVE_DURING_INCOMING"
private const val FAST_MOVE_VISUAL_NANOS = 450_000_000L
private const val COUNTDOWN_GLYPH_VISUAL_NANOS = 850_000_000L
private const val QTE_MILESTONE_VISUAL_NANOS = 700_000_000L
internal const val REPLAY_QTE_WINDOW_NANOS = 10_000_000_000L
private const val REPLAY_QTE_MIN_PULSE_NANOS = 25_000_000L
private const val REPLAY_QTE_MAX_PULSE_NANOS = 300_000_000L
private const val REPLAY_QTE_MIN_INTER_PULSE_NANOS = 80_000_000L
private const val REPLAY_QTE_MAX_INTER_PULSE_NANOS = 3_000_000_000L
private const val REPLAY_QTE_CLOSE_ASSOCIATION_NANOS = 1_500_000_000L
private const val CHARGE_MOVE_VISUAL_NANOS = 1_800_000_000L
private const val PAIRED_BANNER_ESTIMATE = "PAIRED_BANNER_TIMING_ESTIMATE"
private const val CHARGE_MOVE_SEQUENCE_MERGE_NANOS = 8_000_000_000L
private const val CHARGE_MOVE_PREPARATION_MAX_NANOS = 10_000_000_000L
private const val OPPONENT_QTE_ESTIMATE_NANOS = 9_500_000_000L
private const val CHARGE_ANNOUNCEMENT_REPEAT_NANOS = 4_000_000_000L
private const val FAST_MOVE_WITNESS_MERGE_NANOS = 450_000_000L
internal const val REPLAY_TURN_NANOS = 500_000_000L
private const val REPLAY_REQUIRED_CADENCE_INTERVALS = 3
private const val REPLAY_MIN_CADENCE_TOLERANCE_NANOS = 160_000_000L
private const val REPLAY_RELATIVE_CADENCE_TOLERANCE = 0.15
private val REPLAY_CADENCE_BASIS_PRIORITY = listOf(
    "HP_BORDER",
    "RECIPIENT_VISUAL",
    "HP_MOTION"
)
private const val CHARGE_FILL_BASIS = "CHARGE_MOVE_ENERGY_FILL"
private val QTE_MILESTONE_LABELS = listOf("NICE", "GREAT", "EXCELLENT")

private fun oppositeSide(side: String): String = when (side.uppercase()) {
    "PLAYER" -> "OPPONENT"
    "OPPONENT" -> "PLAYER"
    else -> side.uppercase()
}

private fun String.isBattleSide(): Boolean = this == "PLAYER" || this == "OPPONENT"
