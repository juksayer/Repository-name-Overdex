package com.example.overdex.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.FastMoveIdentified
import com.example.overdex.battle.observation.DroidballOverlayPresentation
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.components.BattleOverlay
import org.junit.Rule
import org.junit.Test

class FastMoveAudioPreferenceHudDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun confirmedFastMoveStaysWithItsPokemonThroughASwitchAndReturn() {
        val p = DroidballOverlayPresentation
        fun showDragonair() = p.recordOpponentSpecies("Dragonair", 148,
            listOf("Dragon Breath" to PokemonType.DRAGON, "Iron Tail" to PokemonType.STEEL),
            listOf("Aqua Tail" to PokemonType.WATER))
        try {
            p.reset()
            showDragonair()
            p.recordOpponentFastMoveCandidates("Dragonair", listOf("Dragon Breath", "Iron Tail"), "Dragon Breath")
            p.recordBattleBadgePresent()
            p.showBattleHud(userRequested = true)
            compose.setContent {
                Box(Modifier.fillMaxSize().background(Color(0xFF48827B))) { BattleOverlay(panelWidthPx = 415) }
            }
            compose.onNodeWithText("Aqua Tail").assertIsDisplayed()
            compose.onNodeWithText("D. Breath", substring = true).assertDoesNotExist()
            compose.onNodeWithText("Iron Tail").assertDoesNotExist()
            compose.runOnIdle {
                p.recordOpponentFastMove(FastMoveIdentified(ActivePokemonSide.OPPONENT, "Dragonair",
                    "Dragon Breath", 500_000_000L, null, 0, "AUDIO_REFERENCE"))
            }
            compose.onNodeWithText("✓ D. Breath").assertIsDisplayed()
            compose.onNodeWithContentDescription("Dragon Breath, dragon type", useUnmergedTree = true)
                .assertIsDisplayed().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                    "Confirmed move"))
            compose.onNodeWithText("Favored · low confidence", substring = true).assertDoesNotExist()
            compose.onNodeWithText("Iron Tail").assertDoesNotExist()
            compose.runOnIdle {
                p.recordOpponentSpecies("Sealeo", 364, listOf("Powder Snow" to PokemonType.ICE), emptyList())
            }
            compose.onNodeWithText("Powder Snow").assertIsDisplayed()
            compose.onNodeWithText("✓ D. Breath").assertDoesNotExist()
            compose.runOnIdle { showDragonair() }
            compose.onNodeWithText("✓ D. Breath").assertIsDisplayed()
            compose.onNodeWithText("Iron Tail").assertDoesNotExist()
        } finally { p.reset() }
    }
}
