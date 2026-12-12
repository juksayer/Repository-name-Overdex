package com.example.overdex.battle.observation

import com.example.overdex.battle.audio.CryWaveformAcceptance
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.ActivePokemonSpeciesWitnessed
import com.example.overdex.battle.custody.CropCaptured
import com.example.overdex.battle.custody.BattleCryLocalized
import com.example.overdex.battle.custody.RawTestimony
import com.example.overdex.battle.reality.RealityArticle
import kotlin.math.abs

/** Recover a damaged send-in label only during a separately witnessed change of opponent. */
internal class CorroboratedOpponentEntry {
    data class Entry(val banner: RealityArticle, val badge: RealityArticle, val cry: RealityArticle) {
        val references get() = listOf(banner.id.value, badge.id.value, cry.id.value)
        val species get() = (badge.payload as ActivePokemonSpeciesWitnessed).copy(
            ocrText = (banner.payload as RawTestimony).data.toString(),
            ocrMatchBasis = "SEND_IN_WITH_NATIVE_BADGE_AND_LOCALIZED_CRY")
    }

    private val banners = ArrayDeque<RealityArticle>()
    private val badges = ArrayDeque<RealityArticle>()
    private val nativeCrops = ArrayDeque<RealityArticle>()
    private val cries = ArrayDeque<RealityArticle>()
    private val confirmed = ArrayDeque<Pair<Int?, Long>>()
    private val RealityArticle.at get() = requireNotNull(monotonicTimeNanos)

    fun accept(row: RealityArticle, playerRoster: Collection<String>, unresolvedBanner: Boolean = false): List<Entry> {
        if (row.monotonicTimeNanos == null) return emptyList()
        val buffer = when (val p = row.payload) {
            is CropCaptured -> if (row.sourceId.id == "OPPONENT_ACTIVE_SPECIES_TEXT_CAPTURE" &&
                p.cropProvenance.cropName == "OpponentActiveSpeciesTextCrop" && p.nativeTeamBadgePresent == true)
                nativeCrops else return emptyList()
            is RawTestimony -> if (unresolvedBanner && row.sourceId.id == "ANNOUNCEMENT_WITNESS") banners else return emptyList()
            is ActivePokemonSpeciesWitnessed -> if (row.sourceId.id == "OPPONENT_SPECIES_OVERLAY_PIPELINE" &&
                p.side == ActivePokemonSide.OPPONENT && p.speciesId != null) badges else return emptyList()
            is BattleCryLocalized -> if (row.sourceId.id == "LOCALIZED_BATTLE_CRY_WITNESS" &&
                p.correlation in CryWaveformAcceptance.MIN_CORRELATION..1f && p.durationNanos > 0 &&
                p.referenceSha256.isNotBlank()) cries else return emptyList()
            else -> return emptyList()
        }
        buffer.addLast(row)
        if (buffer.size > 32) buffer.removeFirst()
        if (banners.isEmpty() || playerRoster.map(TeamRosterSpeciesAttributor::speciesKey).distinct().size != 3) return emptyList()
        val entries = mutableListOf<Entry>()
        for (banner in banners.toList()) {
            val field = EntryAnnouncementSpeciesTextResolver.entryField((banner.payload as RawTestimony).data.toString()) ?: continue
            val nearby = badges.filter { it.at - banner.at in 0..8_000_000_000L }
            val badge = nearby.minByOrNull { it.at } ?: continue
            if (!hasNativeCrop(badge)) continue
            val identity = badge.payload as ActivePokemonSpeciesWitnessed
            if (nearby.any { (it.payload as ActivePokemonSpeciesWitnessed).speciesId != identity.speciesId } ||
                playerRoster.any { TeamRosterSpeciesAttributor.speciesKey(it) == TeamRosterSpeciesAttributor.speciesKey(identity.speciesName) } ||
                !identity.ocrText.equals(identity.speciesName, true) || !supports(field, identity.speciesName)) continue
            val previous = badges.filter { it.at < banner.at }.maxByOrNull { it.at } ?: continue
            if (!hasNativeCrop(previous) || (previous.payload as ActivePokemonSpeciesWitnessed).speciesId == identity.speciesId) continue
            val cry = cries.filter { (it.payload as BattleCryLocalized).speciesId == identity.speciesId &&
                abs(it.at - banner.at) <= 3_000_000_000L }.minByOrNull { abs(it.at - banner.at) } ?: continue
            banners.remove(banner)
            if (confirmed.any { (species, at) -> species == identity.speciesId && abs(at - banner.at) <= 2_000_000_000L }) continue
            entries += Entry(banner, badge, cry)
            confirmed.addLast(identity.speciesId to banner.at)
            if (confirmed.size > 16) confirmed.removeFirst()
        }
        return entries
    }

    private fun hasNativeCrop(badge: RealityArticle): Boolean = nativeCrops.any { crop ->
        crop.at == badge.at && crop.id.value in badge.evidenceReferences.orEmpty()
    }

    private fun supports(field: String, species: String): Boolean {
        val read = SpeciesOcrTypography.normalizeLabel(field)
        val name = SpeciesOcrTypography.normalizeLabel(species)
        return read.length >= 5 && read.length * 4 >= name.length * 3 &&
            read.take(2) == name.take(2) && read.takeLast(2) == name.takeLast(2) &&
            SpeciesOcrTypography.boundedWeightedDistance(read, name, 9) <= 9
    }
}
