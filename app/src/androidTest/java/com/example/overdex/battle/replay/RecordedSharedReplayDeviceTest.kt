package com.example.overdex.battle.replay

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.overdex.battle.archive.MatchArchivePackageReader
import com.example.overdex.comms.CommsConversation
import com.example.overdex.comms.CommsMessage
import com.example.overdex.comms.ConversationKind
import com.example.overdex.comms.FirebaseCommsBackend
import com.example.overdex.comms.TrainerReplayCodes
import com.example.overdex.data.GameMasterLoader
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.data.local.PokedexDatabase
import com.example.overdex.data.PokemonRepository
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RecordedSharedReplayDeviceTest {
    @Test fun recipientReplaysRecordedRockTombAndFairyWind() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("recordedCradilyShare") == "true")
        withTimeout(480_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val source = File(context.filesDir, "match_archives/2026-11-20_10-30-recovered-source-review.odxmatch.zip")
            val checksum = "e66c33550ca32269db62dd8fc2477f47a84486243306f92e45f00514b424d4db"
            assertEquals(checksum, ReplayRetainedAudioRecovery.sha(source.readBytes()))
            val archive = source.inputStream().use(MatchArchivePackageReader::read)
            val repo = PokemonRepository(
                PokedexDatabase.getDatabase(context).pokemonDao(), LocalSpriteProvider(context.assets), GameMasterLoader(context)
            )
            val lookup = ReplayReferenceLookup.fromRepository(repo::getPokemonByName, repo::getAllSpeciesNames)
            val senderView = requireNotNull(prepareReplay(context, archive, Uri.fromFile(source), lookup, {},
                openSavedRevision = { source.inputStream() }).replay)
            val rockTomb = senderView.model.eventMarkers.single {
                it.kind == ReplayEventMarkerKind.CHARGED_MOVE && it.label == "Charged move · Rock Tomb" && it.side == "OPPONENT"
            }
            val faint = senderView.model.eventMarkers.single { it.label == "Faint · Cradily · Fairy Wind by Jumpluff · inferred" }
            val credit = faint.finishingAttribution as ReplayFinishingFastAssociation
            val bytes = ReplayShare.encode(senderView)

            val sender = trainer(context)
            val recipient = trainer(context)
            val outsider = trainer(context)
            val room = CommsConversation(UUID.randomUUID().toString(), "Replay review", ConversationKind.DIRECT,
                listOf(sender.account, recipient.account), sender.account, System.currentTimeMillis())
            try {
                sender.backend.createConversation(room)
                val code = sender.codes.copyCode(sender.account, room.id, bytes)
                val denied = runCatching { outsider.codes.open(outsider.account, code) }.exceptionOrNull()
                assertEquals("Replay code unavailable for this account.", denied?.message)
                val message = CommsMessage(UUID.randomUUID().toString(), room.id, sender.account,
                    "Replay tester", code, System.currentTimeMillis())
                sender.backend.send(message)
                val delivered = recipient.backend.messages(room.id).first { rows -> rows.any { it.id == message.id } }
                    .single { it.id == message.id }
                val received = recipient.codes.open(recipient.account, delivered.text)
                assertFalse(received.archive.mediaIncluded)
                assertEquals(archive.articles, received.archive.articles)
                val model = requireNotNull(prepareReplay(context, received.archive, null, lookup, {},
                    sharedReadings = received.readings).replay).model
                assertEquals(rockTomb, model.eventMarkers.single { it.id == rockTomb.id })
                assertEquals(faint, model.eventMarkers.single { it.id == faint.id })
                val landing = model.sceneAt(credit.landingAtNanos)
                assertEquals(1f, landing.fastMoveActions.single { it.finishingAssociation == credit }.progress, .001f)
                assertEquals("Jumpluff", landing.player?.speciesName)
                assertEquals("Cradily", landing.opponent?.speciesName)
                assertTrue(model.sceneAt(faint.atNanos).opponent?.isFainted == true)
                assertEquals(landing, model.sceneAt(credit.landingAtNanos))
                assertEquals(checksum, ReplayRetainedAudioRecovery.sha(source.readBytes()))
                android.util.Log.i("REPLAY_SHARE_TEST", "Verified ${bytes.size} bytes with both markers and recipient landing")
            } finally {
                listOf(sender, recipient, outsider).forEach {
                    it.auth.signOut()
                    it.app.delete()
                }
            }
        }
    }

    private data class Trainer(val app: FirebaseApp, val auth: FirebaseAuth, val account: String,
                               val backend: FirebaseCommsBackend, val codes: TrainerReplayCodes)

    private suspend fun trainer(context: Context): Trainer {
        val id = UUID.randomUUID().toString()
        val app = FirebaseApp.initializeApp(context, FirebaseOptions.Builder().setProjectId("demo-overdex-comms")
            .setApplicationId("1:123:android:abc").setApiKey("local-emulator-key").build(), id)
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator("10.0.2.2", 9099) }
        val db = FirebaseFirestore.getInstance(app).apply { useEmulator("10.0.2.2", 8085) }
        val user = requireNotNull(auth.createUserWithEmailAndPassword("$id@example.invalid", "local-test-only").await().user)
        val backend = FirebaseCommsBackend(user.uid, auth, db)
        val code = (1..12).joinToString("") { kotlin.random.Random.nextInt(10).toString() }
        backend.saveProfile("Replay tester", code)
        return Trainer(app, auth, user.uid, backend, TrainerReplayCodes(auth, db))
    }
}
