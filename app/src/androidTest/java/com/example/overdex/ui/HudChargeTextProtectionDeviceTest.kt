package com.example.overdex.ui

import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.overdex.battle.custody.ActivePokemonSide
import com.example.overdex.battle.custody.FastMoveIdentified
import com.example.overdex.battle.forecast.OpponentEnergyHud
import com.example.overdex.battle.observation.DroidballOverlayPresentation
import com.example.overdex.battle.observation.droidballOverlayWindowFlags
import com.example.overdex.data.BattleCalibration
import com.example.overdex.model.PokemonType
import com.example.overdex.ui.components.BattleOverlay
import com.example.overdex.ui.components.BattleHudOverlayGeometry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HudChargeTextProtectionDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun dockedWindowKeepsMovesAndBenchReadinessVisibleThroughChargePhase() {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.FINGERPRINT.contains("generic") ||
            Build.MODEL.contains("Emulator")) { "Use a disposable emulator for HUD fixtures" }
        val p = DroidballOverlayPresentation
        lateinit var window: FrameLayout
        lateinit var manager: WindowManager
        compose.runOnUiThread {
            val activity = compose.activity
            activity.setContentView(object : View(activity) {
                override fun onDraw(canvas: Canvas) { canvas.drawColor(android.graphics.Color.rgb(55, 112, 144)) }
            })
            p.reset()
            p.recordOpponentSpecies("Sealeo", 364, emptyList(), emptyList())
            p.recordOpponentSpecies("Sneasel", 215, listOf("Snarl" to PokemonType.DARK, "Feint Attack" to PokemonType.DARK),
                listOf("Thunder Punch" to PokemonType.ELECTRIC, "Ice Punch" to PokemonType.ICE,
                    "Brick Break" to PokemonType.FIGHTING, "Avalanche" to PokemonType.ICE,
                    "Foul Play" to PokemonType.DARK, "Aerial Ace" to PokemonType.FLYING))
            p.recordBattleBadgePresent()
            p.showBattleHud(userRequested = true)
            p.beginEnergyForecast("docked-test")
            p.setOpponentEnergyHud("docked-test", OpponentEnergyHud(readyBench = setOf("SEALEO")))
            manager = activity.getSystemService(WindowManager::class.java)
            val bounds = manager.maximumWindowMetrics.bounds
            val box = BattleHudOverlayGeometry.defaultPanelBox(bounds.width(), bounds.height(), bounds.height(),
                BattleCalibration(announcementRegion = com.example.overdex.model.AnchorRegion(.0744f, .2134f, .8512f, .0375f)),
                activity.resources.displayMetrics.density)
            window = FrameLayout(activity).apply {
                setViewTreeLifecycleOwner(activity)
                setViewTreeViewModelStoreOwner(activity)
                setViewTreeSavedStateRegistryOwner(activity)
                addView(ComposeView(activity).apply { setContent { BattleOverlay(panelWidthPx = box.width, maxBattlePanelHeightPx = box.height, overlapsNativeBadge = false, badgeJointPx = box.badgeJointPx) } },
                    FrameLayout.LayoutParams(-2, -2))
            }
            manager.addView(window, WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, droidballOverlayWindowFlags(false),
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = box.left; y = box.top })
        }
        try {
            val moves = listOf("Snarl", "Feint Attack", "Thunder Punch", "Ice Punch",
                "Brick Break", "Avalanche", "Foul Play", "Aerial Ace")
            fun assertAllMovesVisible(pool: List<String>) = pool.forEach { name ->
                compose.onNodeWithTag("move-text:$name", useUnmergedTree = true).assertIsDisplayed()
            }
            assertAllMovesVisible(moves)
            val switch = compose.onNodeWithText("Top · Safer switch: Turtonator", useUnmergedTree = true)
            val nameOnly = compose.onNodeWithTag("safer-switch-name", useUnmergedTree = true)
            val recommendedCard = compose.onNodeWithTag("recommended-player-bench", useUnmergedTree = true)
            switch.assertDoesNotExist()
            compose.runOnUiThread {
                p.setSaferSwitchHint("docked-test", com.example.overdex.battle.forecast.SaferSwitchHint(
                    "Sneasel", "Turtonator", 776, emptyList()))
            }
            nameOnly.assertIsDisplayed()
            recommendedCard.assertDoesNotExist()
            assertAllMovesVisible(moves)
            compose.runOnUiThread {
                p.setSaferSwitchHint("docked-test", com.example.overdex.battle.forecast.SaferSwitchHint(
                    "Sneasel", "Turtonator", 776, emptyList(), cardConflict = true))
            }
            compose.onNodeWithText("Safer switch: Turtonator · check cards", useUnmergedTree = true)
                .assertIsDisplayed()
            recommendedCard.assertDoesNotExist()
            assertAllMovesVisible(moves)
            compose.runOnUiThread {
                p.setSaferSwitchHint("docked-test", com.example.overdex.battle.forecast.SaferSwitchHint("Sneasel", "Turtonator", 776, listOf(
                    com.example.overdex.battle.forecast.SaferSwitchCell("Turtonator", 776),
                    com.example.overdex.battle.forecast.SaferSwitchCell("Camerupt", 323))))
            }
            switch.assertIsDisplayed()
            recommendedCard.assertIsDisplayed()
            compose.onNodeWithText("Bottom · Camerupt", useUnmergedTree = true).assertIsDisplayed()
            nameOnly.assertDoesNotExist()
            compose.onNodeWithTag("player-bench", useUnmergedTree = true).assertIsDisplayed()
            assertAllMovesVisible(moves)
            compose.runOnUiThread { p.setSaferSwitchHint("docked-test", null) }
            switch.assertDoesNotExist()
            compose.runOnUiThread {
                p.recordOpponentFastMove(FastMoveIdentified(ActivePokemonSide.OPPONENT, "Sneasel",
                    "Snarl", 1_500_000_000L, null, 0, "EFFECTIVENESS_TEXT"))
            }
            compose.onNodeWithText("✓ Snarl", useUnmergedTree = true).assertIsDisplayed()
            val bench = compose.onNodeWithContentDescription("Estimated Charged Move ready on the bench", useUnmergedTree = true)
            bench.assertIsDisplayed()
            val rosterBefore = compose.onNodeWithContentDescription("Sneasel sprite", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            var expandedHeight = 0
            val origin = IntArray(2)
            compose.runOnUiThread { expandedHeight = window.height; window.getLocationOnScreen(origin) }
            compose.runOnUiThread { p.setChargeTextProtection(true) }
            compose.onNodeWithText("✓ Snarl", useUnmergedTree = true).assertIsDisplayed()
            bench.assertIsDisplayed()
            val rosterProtected = compose.onNodeWithContentDescription("Sneasel sprite", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(rosterBefore, rosterProtected)
            compose.waitForIdle()
            compose.runOnUiThread {
                val protectedOrigin = IntArray(2).also(window::getLocationOnScreen)
                assertEquals(origin.toList(), protectedOrigin.toList())
                assertEquals("Native capture footprint stays fixed", expandedHeight, window.height)
            }
            // Confirmed fast-move evidence narrows the candidates in the existing model.
            assertAllMovesVisible(moves - "Feint Attack")
            compose.onNodeWithTag("move-text:Feint Attack", useUnmergedTree = true).assertDoesNotExist()
            assertEquals(rosterBefore, compose.onNodeWithContentDescription("Sneasel sprite", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
            compose.runOnUiThread { p.markOpponentFainted("Sealeo") }
            bench.assertDoesNotExist()
        } finally { compose.runOnUiThread { manager.removeViewImmediate(window); p.reset() } }
    }
}
