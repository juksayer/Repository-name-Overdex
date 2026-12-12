package com.example.overdex.ui.screens.observatory

import java.security.MessageDigest

/** A recognizable venue family in native battle footage, independent of the backdrop. */
internal enum class RecordedBattlefield(val label: String) {
    OUTDOOR_WOODLAND_COURT("Outdoor wooded court"),
}

internal enum class RecordedBattlefieldLighting(val label: String) {
    DAYLIGHT("Daylight"),
    DUSK("Dusk"),
    NIGHT("Night"),
}

/** A later visual review, kept separate from original Timeline articles and viewer preferences. */
internal data class RecordedBattlefieldReview(
    val battlefield: RecordedBattlefield,
    val lighting: RecordedBattlefieldLighting?,
    val recordingSha256: String,
    val recordingOffsetsMillis: List<Long>,
    // Evidence-only reviews do not change playback artwork or offer a new preference.
    val replayArena: ReplayArenaChoice? = null,
)

internal object ReplayBattlefieldCatalog {
    // Keys are SHA-256 digests of exact Match IDs. No private recording or raw Match ID ships.
    // A row applies only to the reviewed match, never to a league, opponent, date, or game mode.
    private val reviewedMatches = mapOf(
        "0fd139dd46e97f494557feda854c892db4c0ae113ef5297dc632f680c46e8951" to
            RecordedBattlefieldReview(
                RecordedBattlefield.OUTDOOR_WOODLAND_COURT,
                RecordedBattlefieldLighting.NIGHT,
                "55040a7cc04707e1aadd3202ace0e1b8c2aef5716b6e2cd479e4e5ac389fed40",
                listOf(90_000L, 110_000L),
                replayArena = ReplayArenaChoice.WOODLAND_COURT,
            ),
        "bb7ac5354fed75c06b6d3dc78fb1b779f15c753475386abf77e057edb2c56df3" to
            RecordedBattlefieldReview(
                RecordedBattlefield.OUTDOOR_WOODLAND_COURT,
                RecordedBattlefieldLighting.DUSK,
                "7c66e2aa8e64db02e3a6bd2e4d555f05826a2c0af288cdaf112ffbc7558ef17e",
                listOf(85_000L, 130_000L),
            ),
        "9302d9497458e01d4c123dc273af068f934020edfc83cce0b6d5cf7cf9dbc89b" to
            RecordedBattlefieldReview(
                RecordedBattlefield.OUTDOOR_WOODLAND_COURT,
                RecordedBattlefieldLighting.DAYLIGHT,
                "f3a757b9161230da91abd485e869b823eb1b6d9d8b0889e3a6ab6ac6692076f8",
                listOf(85_000L, 130_000L),
            ),
    )

    fun reviewFor(matchId: String): RecordedBattlefieldReview? =
        reviewedMatches[MessageDigest.getInstance("SHA-256").digest(matchId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(java.util.Locale.ROOT, it.toInt() and 0xff) }]
}
