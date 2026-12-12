package com.example.overdex.model

import kotlinx.serialization.Serializable

@Serializable
enum class BattleMode(val label: String) {
    GO_BATTLE_LEAGUE("GO Battle League"),
    TEAM_LEADER("Team Leader"),
    ROCKET("Team GO Rocket"),
    UNCLASSIFIED("Unclassified"),
}
