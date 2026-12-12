package com.example.overdex.battle.observation

import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.example.overdex.OverdexApplication
import com.example.overdex.presentation.DroidballJourney
import com.example.overdex.ui.PokedexViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A translucent, isolated consent host; it never opens or draws the ODX-Fi shell. */
class DroidballConsentActivity : ComponentActivity() {
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val token = result.data
        val go = pokemonGoIntent()
        if (result.resultCode != RESULT_OK || token == null || DroidballService.isRunning() || go == null) {
            finish()
            return@registerForActivityResult
        }

        val viewModel = ViewModelProvider(
            application as OverdexApplication,
            ViewModelProvider.AndroidViewModelFactory.getInstance(application),
        )[PokedexViewModel::class.java]
        lifecycleScope.launch {
            var ownsDeployment = false
            var handedOff = false
            try {
                // Claim only an idle deployment. A duplicate consent result must not
                // stop a session started by another Activity.
                ownsDeployment = viewModel.deployInstrumentFromShade(result.resultCode, token)
                if (!ownsDeployment) return@launch

                // Keep this consent host foreground while the service promotes itself, including
                // on devices that require a visible Activity for its optional microphone type.
                val runtime = DroidballService.runtimeState.first { it != DroidballRuntimeState.STARTING }
                if (runtime == DroidballRuntimeState.ACTIVE) {
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
                    // Bring the existing game task forward without clearing/resetting it.
                    startActivity(go)
                    viewModel.isOverdexVisible = false
                    DroidballService.setInstrumentVisible(false)
                    DroidballJourney.departInField()
                    handedOff = true
                } else {
                    Toast.makeText(this@DroidballConsentActivity, "Could not start Droidball.", Toast.LENGTH_LONG).show()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: RuntimeException) {
                Log.e("DROIDBALL_LAUNCH", "Unable to deploy from notification", error)
                Toast.makeText(this@DroidballConsentActivity, "Could not start Droidball.", Toast.LENGTH_LONG).show()
            } finally {
                if (ownsDeployment && !handedOff) viewModel.stopObservation()
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (DroidballService.isRunning()) {
            finish()
            return
        }
        if (savedInstanceState != null) return // Android restores the pending consent result.
        if (pokemonGoIntent() == null) {
            Toast.makeText(this, "Pokémon GO is not installed.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "Allow Overdex to draw over apps, then tap Start again.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        runCatching {
            val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            consent.launch(projectionManager.createScreenCaptureIntent())
        }.onFailure {
            Log.e("DROIDBALL_LAUNCH", "Unable to request screen sharing", it)
            Toast.makeText(this, "Could not open screen sharing.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun pokemonGoIntent(): Intent? =
        packageManager.getLaunchIntentForPackage("com.nianticlabs.pokemongo")
            ?.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
