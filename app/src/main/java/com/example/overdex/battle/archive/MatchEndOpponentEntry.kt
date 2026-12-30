package com.example.overdex.battle.archive

import android.content.Context
import com.example.overdex.battle.audio.statSoundSha256
import com.example.overdex.battle.inference.VerifiedHpFaintResolver
import com.example.overdex.battle.observation.TeamRosterSpeciesAttributor
import com.example.overdex.battle.replay.ArchivedImpactFrameRecognizer
import com.example.overdex.data.HistoricalCatalogue
import com.example.overdex.data.observation.SharedLatinTextRecognizer
import com.google.mlkit.common.MlKitException
import java.io.IOException

/** Recover a missing opponent send-in from the short vacancy after a witnessed late faint. */
internal object MatchEndOpponentEntry {
    private const val SECOND = 1_000_000_000L
    private const val SOURCE = "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS"
    private const val BASIS = "ARCHIVED_NATIVE_SEND_IN_AFTER_OPPONENT_FAINT"
    private val sendIn = Regex("""Go,\s*([\p{L}\p{N}][\p{L}\p{M}\p{N} .’'♀♂-]{0,36})!""", RegexOption.IGNORE_CASE)
    private val sha256 = Regex("[0-9a-f]{64}")

    private data class Vacancy(
        val faint: ArchivedRealityArticle, val count: ArchivedRealityArticle,
        val crops: List<ArchivedRealityArticle>, val roster: List<ArchivedRealityArticle>,
        val rosterNames: Collection<String>,
    )

    fun candidates(archive: MatchArchive): List<ArchivedRealityArticle> = vacancy(archive)?.crops.orEmpty()

    private fun vacancy(archive: MatchArchive): Vacancy? {
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
            .sortedWith(compareBy({ it.monotonicTimeNanos }, { it.articleId }))
        val end = rows.lastOrNull { it.payload is ArchivedMatchEnded }?.monotonicTimeNanos ?: return null
        val start = rows.lastOrNull { it.monotonicTimeNanos!! <= end && it.payload is ArchivedMatchStarted }
            ?.monotonicTimeNanos ?: return null
        val battle = rows.filter { it.monotonicTimeNanos!! in start..end }
        val faint = battle.lastOrNull { (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.side == "OPPONENT" } ?: return null
        val loss = faint.payload as ArchivedActivePokemonFaintedWitnessed
        val at = faint.monotonicTimeNanos!!
        if (end - at > 15 * SECOND || loss.speciesId == null || loss.speciesName.isNullOrBlank() ||
            faint.sourceId != "OPPONENT_POKEMON_FAINT_WITNESS" || faint.evidenceReferences.isNullOrEmpty() ||
            loss.basis !in setOf(VerifiedHpFaintResolver.BASIS, "OPPONENT_POKE_BALL_COUNT_DECREASE")) return null
        val cited = battle.filter { it.articleId in faint.evidenceReferences.orEmpty() && it.monotonicTimeNanos!! <= at }
        if (cited.none { r -> (r.payload as? ArchivedActivePokemonSpeciesWitnessed)?.let {
                it.side == "OPPONENT" && it.speciesId == loss.speciesId
            } == true }) return null
        // A fresh identity (including a return) already settles this appearance. A result cannot open a vacancy.
        if (battle.any { it.monotonicTimeNanos!! > at && (it.payload as? ArchivedActivePokemonSpeciesWitnessed)?.side == "OPPONENT" }) return null
        val count = battle.lastOrNull { row ->
            val p = row.payload as? ArchivedOpponentBattleResourceCountMeasured
            row.monotonicTimeNanos!! < at && row.sourceId == "OPPONENT_POKE_BALLS_WITNESS" &&
                p?.resource == "POKE_BALLS" && p.maximumCount == 3 && p.visibleCount in 1..3
        } ?: return null
        if ((count.payload as ArchivedOpponentBattleResourceCountMeasured).visibleCount < 2 ||
            battle.any { it.monotonicTimeNanos!! > count.monotonicTimeNanos!! && it.monotonicTimeNanos < at &&
                (it.payload as? ArchivedActivePokemonFaintedWitnessed)?.side == "OPPONENT" }) return null
        val crops = battle.filter { row ->
            val c = row.payload as? ArchivedCropCaptured
            row.monotonicTimeNanos!! > at && row.monotonicTimeNanos - at <= 4 * SECOND &&
                row.sourceId == "ANNOUNCEMENT_CROP_CAPTURE" && c?.cropName == "AnnouncementCrop" &&
                c.mediaType == "image/png" && c.byteCount in 1..128_000 &&
                c.overlayBounds == null && c.statusBarRows == 0 && c.sha256.matches(sha256) &&
                c.artifactPath == "artifacts/crops/sha256/${c.sha256}.png" &&
                c.cropLeft >= 0 && c.cropRight in (c.cropLeft + 1)..c.sourceWidth &&
                c.cropTop >= 0 && c.cropBottom in (c.cropTop + 1)..c.sourceHeight
        }.distinctBy { (it.payload as ArchivedCropCaptured).sha256 }.take(8)
        if (crops.isEmpty()) return null
        val team = ArchivedPlayerTeamConfiguration(rows)
        val names = team.rosterSlotsAt(start)
        if (names.keys != setOf(1, 2, 3) || names.values.any(String::isBlank)) return null
        val roster = team.recordsAt(start) + rows.filter { it.monotonicTimeNanos!! <= start &&
            (it.payload is ArchivedPlayerTeamRosterConfirmation || it.payload is ArchivedPlayerTeamRosterSlotWitnessed) }.takeLast(4)
        return Vacancy(faint, count, crops, roster, names.values)
    }

    suspend fun review(context: Context, archive: MatchArchive, read: (ArchivedCropCaptured) -> ByteArray?): MatchArchive {
        val catalogue = HistoricalCatalogue.resolve(context, archive) ?: return archive
        return reviewWith(catalogue, archive, read)
    }

    suspend fun reviewWith(catalogue: HistoricalCatalogue, archive: MatchArchive,
                           read: (ArchivedCropCaptured) -> ByteArray?): MatchArchive {
        require(catalogue.matches(archive))
        val species by lazy {
            catalogue.master.allPokemon().groupBy { it.speciesName.lowercase() }
        }
        return resolve(archive, { name ->
            species[name.lowercase()]?.map { it.speciesName to it.dex }?.distinct()?.singleOrNull()
        }, read) { crop, bytes ->
            val bitmap = ArchivedImpactFrameRecognizer.decode(bytes, crop.cropRight - crop.cropLeft, crop.cropBottom - crop.cropTop)
            if (bitmap == null) null else try {
                SharedLatinTextRecognizer.readText(bitmap)
            } catch (_: MlKitException) {
                null
            } finally {
                bitmap.recycle()
            }
        }
    }

    internal suspend fun resolve(archive: MatchArchive, lookup: (String) -> Pair<String, Int>?,
        read: (ArchivedCropCaptured) -> ByteArray?, recognize: suspend (ArchivedCropCaptured, ByteArray) -> String?): MatchArchive {
        val v = vacancy(archive) ?: return archive
        val rows = archive.articles.filter { it.matchId == archive.matchId }
        val previous = v.faint.payload as ArchivedActivePokemonFaintedWitnessed
        fun nameFrom(text: String?): String? = text?.lineSequence()?.mapNotNull {
            sendIn.matchEntire(it.trim())?.groupValues?.get(1)?.trim()
        }?.distinct()?.singleOrNull()
        data class Reading(val crop: ArchivedRealityArticle, val species: Pair<String, Int>, val typed: ArchivedRealityArticle?)
        val readings = mutableListOf<Reading>()
        for (row in v.crops) {
            val c = row.payload as ArchivedCropCaptured
            val bytes = try { read(c) } catch (_: IOException) { null } ?: continue
            if (bytes.size.toLong() != c.byteCount || statSoundSha256(bytes) != c.sha256) continue
            val typed = rows.filter { it.sourceId == "ANNOUNCEMENT_WITNESS" && it.monotonicTimeNanos == row.monotonicTimeNanos &&
                row.articleId in it.evidenceReferences.orEmpty() && nameFrom((it.payload as? ArchivedRawText)?.value) != null }
            val accepted = typed.mapNotNull { nameFrom((it.payload as ArchivedRawText).value) }.distinct()
            if (accepted.size > 1) return archive
            val name = accepted.singleOrNull() ?: nameFrom(recognize(c, bytes)) ?: continue
            val species = lookup(name)?.takeIf { it.first.equals(name, true) && it.second > 0 } ?: continue
            // A simultaneous player send-in, a mirror, or a reread of the outgoing species is ambiguous.
            if (species.second == previous.speciesId || v.rosterNames.any {
                TeamRosterSpeciesAttributor.speciesKey(it) == TeamRosterSpeciesAttributor.speciesKey(name)
            }) return archive
            readings += Reading(row, species, typed.firstOrNull())
        }
        val species = readings.map { it.species }.distinct().singleOrNull() ?: return archive
        if (readings.none { it.typed != null } && readings.map { it.crop.monotonicTimeNanos }.distinct().size < 2) return archive
        val first = readings.first().crop
        val references = (listOf(v.faint.articleId, v.count.articleId) + v.roster.map { it.articleId } +
            readings.map { it.crop.articleId } + readings.mapNotNull { it.typed?.articleId }).distinct()
        val entry = first.copy(articleId = "${first.articleId}:reviewed-opponent-entry", sourceId = SOURCE,
            payload = ArchivedActivePokemonSpeciesWitnessed("OPPONENT", species.first, species.second, "Go, ${species.first}!", BASIS),
            confidence = .95f, sequenceNumber = null, predecessorIds = references, evidenceReferences = references,
            recordedAt = rows.maxOf { it.recordedAt })
        if (rows.any { it.articleId == entry.articleId }) return archive
        return archive.copy(articles = archive.articles + entry)
    }
}
