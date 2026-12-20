package com.example.overdex.battle.history

import com.example.overdex.battle.archive.*
import com.example.overdex.battle.observation.ChargedImpactHpSource
import kotlinx.serialization.Serializable

@Serializable
data class HpTravelKey(
    val speciesId: Int?,
    val species: String,
    val variant: String,
    val side: String,
    val width: Int,
    val height: Int,
    val crop: List<Int>?,
    // Without a recorded crop, there is no basis for comparing setups.
    val unverifiedSetupMatch: String?,
    val chargedImpact: Boolean,
)

@Serializable
data class HpTravelPoint(
    val centerX2: Int,
    val centerY2: Int,
    val matchId: String,
    val sourceNanos: Long,
    val hpArticleId: String,
    val identityArticleId: String,
    val variantArticleIds: List<String>,
)

@Serializable
data class HpTravelSpan(val high: HpTravelPoint, val low: HpTravelPoint) {
    val distance2 get() = low.centerY2 - high.centerY2
}

/** Center displacement excludes changes in bar width. The edges cover the entire observed bar. */
@Serializable
data class HpHorizontalTravel(
    val minCenterX2: Int,
    val maxCenterX2: Int,
    val minBarLeft: Int,
    val maxBarRight: Int,
    // Null if no single appearance supplied two distinct source times.
    val greatestSpan2: Int?,
    val samples: Int,
)

@Serializable
data class HpTravelProfile(
    val key: HpTravelKey,
    val high: HpTravelPoint,
    val low: HpTravelPoint,
    val greatestTravel: HpTravelSpan?,
    val samples: Int,
    val matches: Int = 1,
    // Older indexes retained X only at the two vertical extrema.
    val horizontal: HpHorizontalTravel? = null,
)

/** A derived Match History index, not a source of live HP or search presets. */
internal object HpTravelProjector {
    private val sides = setOf("PLAYER", "OPPONENT")
    private val resetReasons = setOf("ENTRY", "SWITCH", "EMPTY_HP")
    private const val IDENTITY_FRESHNESS_NS = 5_000_000_000L

    private data class Identity(
        val row: ArchivedRealityArticle, val species: ArchivedActivePokemonSpeciesWitnessed,
        val appearance: Long, val variant: String, val variantSources: List<String>,
    )

    fun project(archive: MatchArchive): List<HpTravelProfile> {
        val rows = archive.articles.filter { it.matchId == archive.matchId && it.monotonicTimeNanos != null }
            .distinctBy { it.articleId }
        val start = rows.filter { it.payload is ArchivedMatchStarted }.minOfOrNull { it.monotonicTimeNanos!! }
            ?: return emptyList()
        val end = rows.filter {
            it.monotonicTimeNanos!! >= start && (it.payload is ArchivedMatchEnded ||
                it.payload is ArchivedMatchOutcomeLabelWitnessed || it.payload is ArchivedObservationSessionStoppedByUser)
        }.minOfOrNull { it.monotonicTimeNanos!! } ?: Long.MAX_VALUE
        val byId = rows.associateBy { it.articleId }
        val resolutions = rows.filter { it.payload is ArchivedPlayerActiveIdentityResolved }
            .flatMap { row -> row.predecessorIds.map { it to row } }.groupBy({ it.first }, { it.second })
        val crops = rows.mapNotNull { it.payload as? ArchivedCropCaptured }
            .filter { it.cropName in setOf("PlayerHpEvidenceCrop", "OpponentHpEvidenceCrop", "ChargedImpactHpCrop") }
            .filter { it.cropLeft in 0 until it.cropRight && it.cropRight <= it.sourceWidth &&
                it.cropTop in 0 until it.cropBottom && it.cropBottom <= it.sourceHeight }
            .groupBy { Triple(it.cropName, it.sourceWidth, it.sourceHeight) }
            .mapValues { (_, values) -> values.map { listOf(it.cropLeft, it.cropTop, it.cropRight, it.cropBottom) }.distinct() }
        val atTimes = rows.groupBy { it.monotonicTimeNanos!! }.toSortedMap()
        val triggers = rows.mapNotNull { row ->
            val check = row.payload as? ArchivedSpeciesCheckMeasured ?: return@mapNotNull null
            if (check.status != "OPENED" || check.reason !in resetReasons) return@mapNotNull null
            minOf(check.triggerMonotonicNanos, row.monotonicTimeNanos!!) to check.side
        }.groupBy({ it.first }, { it.second })
        val active = mutableMapOf<String, Identity>()
        val appearances = mutableMapOf<Pair<HpTravelKey, Long>, MutableList<HpTravelPoint>>()

        (atTimes.keys + triggers.keys).sorted().asSequence().takeWhile { it < end }.forEach time@ { at ->
            val events = atTimes[at].orEmpty()
            val blocked = triggers[at].orEmpty().toMutableSet()
            events.forEach { row ->
                when (val p = row.payload) {
                    ArchivedMatchRecordStarted, ArchivedTeamSelectPartyWitnessed,
                    ArchivedObservationRestartedByUser, ArchivedScreenIgnoredByUser,
                    ArchivedOutOfBattleMenuWitnessed -> blocked.addAll(sides)
                    is ArchivedActivePokemonFaintedWitnessed -> {
                        val current = active[p.side]?.species
                        if (p.speciesName == null || current == null || nameKey(p.speciesName) == nameKey(current.speciesName))
                            blocked.add(p.side)
                    }
                    else -> Unit
                }
            }
            blocked.forEach(active::remove)

            val witnessed = events.filter {
                it.payload is ArchivedActivePokemonSpeciesWitnessed &&
                    !it.sourceId.contains("INFERENCE") && it.payload.speciesName.isNotBlank()
            }.groupBy { (it.payload as ArchivedActivePokemonSpeciesWitnessed).side }
            witnessed.forEach side@ { (side, candidates) ->
                if (side !in sides) return@side
                val simultaneous = candidates.map { identity(it, at, resolutions[it.articleId].orEmpty(), byId) }
                if (simultaneous.map { Triple(it.species.speciesId, nameKey(it.species.speciesName), it.variant) }.distinct().size != 1) {
                    active.remove(side)
                    blocked.add(side)
                } else {
                    val next = simultaneous.minBy { it.row.articleId }
                    val prior = active[side]
                    val isEntry = candidates.any { it.sourceId == "ENTRY_ANNOUNCEMENT_SPECIES_WITNESS" }
                    val nextName = next.species.speciesName
                    val priorName = prior?.species?.speciesName.orEmpty()
                    if (prior == null || nameKey(priorName.substringBefore(" (")) != nameKey(nextName.substringBefore(" (")) ||
                        ('(' in nextName && '(' in priorName && nameKey(priorName) != nameKey(nextName)) ||
                        (prior.species.speciesId != null && next.species.speciesId != null &&
                            prior.species.speciesId != next.species.speciesId) || isEntry) {
                        active[side] = next
                        blocked.add(side)
                    } else {
                        // Bare reconfirmations do not erase a variant cited for this appearance.
                        val known = if (next.variant == UNKNOWN_VARIANT && prior.variant != UNKNOWN_VARIANT) prior else next
                        val changed = known.variant != prior.variant
                        if (changed) blocked.add(side)
                        active[side] = next.copy(species = known.species, appearance = if (changed) at else prior.appearance,
                            variant = known.variant, variantSources = known.variantSources)
                    }
                }
            }

            if (at < start) return@time
            events.filter { it.payload is ArchivedActiveHpBarMeasured }
                .groupBy { (it.payload as ArchivedActiveHpBarMeasured).side }.values.forEach sample@ { candidates ->
                if (candidates.distinctBy { it.sourceId to it.payload }.size != 1) return@sample
                val row = candidates.minBy { it.articleId }
                val hp = row.payload as? ArchivedActiveHpBarMeasured ?: return@sample
                val owner = active[hp.side] ?: return@sample
                if (hp.side in blocked || at <= owner.appearance ||
                    at - owner.row.monotonicTimeNanos!! > IDENTITY_FRESHNESS_NS) return@sample
                val width = hp.sourceWidth ?: return@sample
                val height = hp.sourceHeight ?: return@sample
                if (width !in 1..MAX_FRAME || height !in 1..MAX_FRAME ||
                    hp.barLeft !in 0 until hp.barRight || hp.barRight > width ||
                    hp.barTop !in 0 until hp.barBottom || hp.barBottom > height) return@sample
                val charged = ChargedImpactHpSource.matches(row.sourceId)
                val cropName = if (charged) "ChargedImpactHpCrop" else
                    if (hp.side == "PLAYER") "PlayerHpEvidenceCrop" else "OpponentHpEvidenceCrop"
                val regions = crops[Triple(cropName, width, height)].orEmpty()
                if (regions.size > 1) return@sample
                val crop = regions.singleOrNull()
                val key = HpTravelKey(owner.species.speciesId, owner.species.speciesName.substringBefore(" (").trim(),
                    owner.variant, hp.side, width, height, crop, archive.matchId.takeIf { crop == null }, charged)
                appearances.getOrPut(key to owner.appearance) { mutableListOf() }.add(HpTravelPoint(
                    hp.barLeft + hp.barRight, hp.barTop + hp.barBottom, archive.matchId, at, row.articleId,
                    owner.row.articleId, owner.variantSources))
            }
        }
        val perAppearance = appearances.map { (appearance, samples) ->
            val high = samples.minBy { it.centerY2 }
            val low = samples.maxBy { it.centerY2 }
            val left = samples.minOf { it.centerX2 }
            val right = samples.maxOf { it.centerX2 }
            // The side/time grouping above admits at most one point per source time.
            val hasSpan = samples.size >= 2
            fun reading(point: HpTravelPoint) =
                byId.getValue(point.hpArticleId).payload as ArchivedActiveHpBarMeasured
            HpTravelProfile(appearance.first, high, low,
                HpTravelSpan(high, low).takeIf { hasSpan }, samples.size,
                horizontal = HpHorizontalTravel(left, right,
                    samples.minOf { reading(it).barLeft }, samples.maxOf { reading(it).barRight },
                    (right - left).takeIf { hasSpan }, samples.size))
        }
        return mergeHpTravel(perAppearance).map { it.copy(matches = 1) }
    }

    private fun identity(
        row: ArchivedRealityArticle, at: Long, resolutions: List<ArchivedRealityArticle>,
        byId: Map<String, ArchivedRealityArticle>,
    ): Identity {
        val witnessed = row.payload as ArchivedActivePokemonSpeciesWitnessed
        val resolved = resolutions.mapNotNull { it.payload as? ArchivedPlayerActiveIdentityResolved }
            .filter { nameKey(it.observedSpeciesName) == nameKey(witnessed.speciesName) }
        val name = resolved.map { it.speciesName }.distinct().singleOrNull() ?: witnessed.speciesName
        val id = witnessed.speciesId ?: resolved.mapNotNull { it.speciesId }.distinct().singleOrNull()
        val form = name.substringAfter(" (", "").substringBeforeLast(')').trim()
        val cited = if (witnessed.side == "PLAYER") (row.predecessorIds + row.evidenceReferences.orEmpty() +
            resolutions.flatMap { it.predecessorIds }).mapNotNull(byId::get).distinctBy { it.articleId } else emptyList()
        val snapshotRows = cited.filter { source ->
            val slot = source.payload as? ArchivedPlayerTeamSlotConfigured ?: return@filter false
            slot.ownedPokemon != null && slot.speciesId == id &&
                resolved.any { it.teamSlot == slot.slot && nameKey(it.speciesName) == nameKey(slot.speciesName) }
        }
        val traits = snapshotRows.map {
            val card = (it.payload as ArchivedPlayerTeamSlotConfigured).ownedPokemon!!
            listOfNotNull(when {
                card.isShadow -> "Shadow"
                card.isPurified -> "Purified"
                else -> "Standard"
            }, "Shiny".takeIf { card.isShiny }, card.size.label.takeUnless { card.size.name == "UNKNOWN" })
        }.distinct().singleOrNull()
        val spriteRows = cited.filter { source ->
            val slot = source.payload as? ArchivedPlayerTeamRosterSlotWitnessed ?: return@filter false
            slot.spriteVariant != null && resolved.any {
                it.teamSlot == slot.slot && nameKey(it.speciesName) == nameKey(slot.speciesName)
            }
        }
        val sprite = spriteRows.mapNotNull { (it.payload as ArchivedPlayerTeamRosterSlotWitnessed).spriteVariant }
            .distinct().singleOrNull()
        val variant = buildList {
            if (form.isNotEmpty()) add(form)
            if (traits != null) addAll(traits)
            else add(if (sprite != null) "Sprite: $sprite" else UNKNOWN_VARIANT)
        }.joinToString(" · ")
        val references = (resolutions.map { it.articleId } + snapshotRows.map { it.articleId } +
            spriteRows.map { it.articleId }).distinct()
        return Identity(row, witnessed.copy(speciesName = name, speciesId = id), at, variant, references)
    }

    internal fun nameKey(text: String): String = text.uppercase(java.util.Locale.ROOT).filter(Char::isLetterOrDigit)
    private const val UNKNOWN_VARIANT = "Variant not verified"
    private const val MAX_FRAME = 65_536
}

internal fun mergeHpTravel(profiles: List<HpTravelProfile>): List<HpTravelProfile> =
    profiles.groupBy { it.key }.values.map { rows ->
        val horizontal = rows.mapNotNull { it.horizontal }
        rows.first().copy(
            high = rows.minBy { it.high.centerY2 }.high,
            low = rows.maxBy { it.low.centerY2 }.low,
            greatestTravel = rows.mapNotNull { it.greatestTravel }.maxByOrNull { it.distance2 },
            samples = rows.sumOf { it.samples },
            matches = rows.sumOf { it.matches },
            horizontal = if (horizontal.isEmpty()) null else HpHorizontalTravel(
                horizontal.minOf { it.minCenterX2 }, horizontal.maxOf { it.maxCenterX2 },
                horizontal.minOf { it.minBarLeft }, horizontal.maxOf { it.maxBarRight },
                horizontal.mapNotNull { it.greatestSpan2 }.maxOrNull(), horizontal.sumOf { it.samples },
            ),
        )
    }.sortedWith(compareBy({ it.key.side }, { it.key.variant }, { it.key.chargedImpact }, { -it.samples }))
