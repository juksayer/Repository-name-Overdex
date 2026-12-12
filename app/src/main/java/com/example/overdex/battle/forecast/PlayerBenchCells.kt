package com.example.overdex.battle.forecast

/** Presents the witnessed party order; it does not identify a screen crop or a tap. */
internal object PlayerBenchCells {
    data class Layout(val inactiveTopToBottom: List<String>?, val choiceLeftToRight: List<String>?)

    fun project(roster: List<String>, appearances: Map<Long, String>, faints: Map<String, Long>): Layout? {
        if (roster.size != 3 || roster.distinct().size != 3 || appearances.isEmpty() ||
            !roster.containsAll(appearances.values) || !roster.containsAll(faints.keys)) return null
        var previous: String? = null
        for ((at, name) in appearances.toSortedMap()) {
            if (name == previous) continue // A repeated badge is not a new entrance.
            // A same-time faint and replacement can belong to the outgoing Pokémon.
            if (faints[name]?.let { at > it } == true) return null
            previous = name
        }
        val active = previous ?: return null
        val remaining = roster.filterNot { it == active || it in faints }
        return if (active in faints) {
            // Do not assign a side to a lone choice. The prompt and choice-card
            // animation require separate native evidence.
            Layout(null, remaining.takeIf { it.size == 2 })
        } else {
            Layout(remaining, null)
        }
    }
}
