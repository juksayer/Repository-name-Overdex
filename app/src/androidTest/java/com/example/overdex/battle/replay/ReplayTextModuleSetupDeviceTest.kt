package com.example.overdex.battle.replay

import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.data.observation.SharedLatinTextRecognizer
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in, emulator setup only. Ordinary connected tests do not request downloads. */
@RunWith(AndroidJUnit4::class)
class ReplayTextModuleSetupDeviceTest {
    @Test fun installLatinReaderAndRecheckRecordedShieldCrop() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("installTextReader") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = ModuleInstall.getClient(context)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val deadline = android.os.SystemClock.elapsedRealtime() + 150_000L
        fun available() = Tasks.await(client.areModulesAvailable(recognizer), 15, TimeUnit.SECONDS).areModulesAvailable()
        try {
            if (!available()) {
                val request = ModuleInstallRequest.newBuilder().addApi(recognizer).setListener { update ->
                    Log.i("REPLAY_TEXT_SETUP", "install state=${update.installState}, error=${update.errorCode}")
                }.build()
                val response = Tasks.await(client.installModules(request), 25, TimeUnit.SECONDS)
                Log.i("REPLAY_TEXT_SETUP", "requested Latin reader install session=${response.sessionId}")
                while (!available() && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(4_000L)
            }
            assertTrue("Google Play services did not make the Latin text reader available", available())
            SharedLatinTextRecognizer.warmUp()
            Log.i("REPLAY_TEXT_SETUP", "Latin text reader loaded and processed test pixels")
        } finally {
            recognizer.close()
        }
        val file = File(context.filesDir, "recheck-fixtures/shield.odxmatch.zip")
        assertTrue("The recorded shield fixture is not installed", file.exists())
        val archive = MatchArchivePackageReader.read(file.inputStream())
        val model = MatchReplayModel(archive)
        val go = requireNotNull(model.matchStartNanos)
        val marker = ReplayEventMarker("fixture-faint", ReplayEventMarkerKind.FAINT, go + 36_058_000_000L, "OPPONENT", "Cradily")
        val window = ReplayEvidenceRecheck.window(marker, go, model.matchEndNanos)
        val report = ReplayEvidenceRecheck.read(context, Uri.fromFile(file), archive, marker, window, emptyList(), emptyMap())
        assertFalse(report.frameTextUnavailable)
        val blocked = report.findings.singleOrNull { "Shielded charge" in it.description && "Grass Knot" in it.description }
        assertNotNull("No linked shield block in the actual footage: $report", blocked)
        assertEquals(2, blocked!!.sourceArticleIds.size)
        Log.i("REPLAY_TEXT_SETUP", "Verified ${blocked.description} · ${blocked.sourceArticleIds}")
    }
}
