package com.example.overdex.battle.observation

import com.example.overdex.data.BattleCalibration
import com.example.overdex.battle.timeline.observer.ObserverId
import com.example.overdex.battle.timeline.observer.ObservationSource as ObserverSource
import com.example.overdex.data.observation.RecognitionObservationMapper
import com.example.overdex.data.observation.SpeciesNameRecognizer
import com.example.overdex.model.observation.ObservationInput
import com.example.overdex.model.observation.ObservationSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Production observer responsible for identifying the opponent Pokémon species.
 *
 * This observer monitors the enemy name region of the screen and uses OCR
 * to recognize the species name.
 */
class SpeciesObserver(
    private val input: ObservationInput,
    private val calibration: BattleCalibration,
    override val observerId: ObserverId = ObserverId("SPECIES_OBSERVER", ObserverSource.SCREEN_CAPTURE),
    override val name: String = "Species Observer"
) : Observer {

    private var scope: CoroutineScope? = null

    override fun start(match: Match) {
        if (scope != null) return

        val newScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        scope = newScope

        newScope.launch {
            input.supplyFrames { frame ->
                match.incrementFrameCount()

                val assigned = frame.calibrationOr(calibration)
                if (assigned.isCalibrated()) {
                    val cropped = BattleCropResolver.resolve("SpeciesName", assigned.enemyNameRegion,
                        frame, minimumSize = 32)?.bitmap
                    if (cropped != null) {
                        val recognitionResult = SpeciesNameRecognizer.recognize(cropped)
                        
                        // We only submit if we have a confident recognition
                        recognitionResult.confidence?.let {
                            if (it >= 0.8f) {
                                val observation = RecognitionObservationMapper.map(
                                    regionId = "SpeciesName",
                                    result = recognitionResult,
                                    source = ObservationSource.OCR
                                )

                                if (observation != null) {
                                    // TODO: Fix domain mismatch between model.observation and battle.observation
                                    android.util.Log.d("SpeciesObserver", "Observed: $observation")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun stop() {
        scope?.cancel("Observer stopped")
        scope = null
    }

}
