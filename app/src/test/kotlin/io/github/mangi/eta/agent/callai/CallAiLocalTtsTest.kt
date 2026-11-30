package io.github.mangi.eta.agent.callai

import android.app.Application
import android.content.*
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import io.github.mangi.eta.data.model.CallAiSettings
import io.github.mangi.eta.data.model.CallAiTtsBackend
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CallAiLocalTtsTest {
    private fun voice(name: String, locale: Locale = Locale.CHINA, network: Boolean = false, features: Set<String> = emptySet()) =
        Voice(name, locale, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, network, features)

    @Test fun networkAndUninstalledVoicesAreNeverSelected() {
        val voices = listOf(voice("cloud", network = true), voice("missing", features = setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)))
        assertNull(CallAiLocalTts.chooseVoice(voices, "", Locale.CHINA, "cloud"))
        assertNull(CallAiLocalTts.chooseVoice(voices, "cloud", Locale.CHINA, "cloud"))
    }
    @Test fun prefersTextLocaleAndExplicitOfflineVoice() {
        val voices = listOf(voice("english", Locale.US), voice("chinese"))
        assertEquals("chinese", CallAiLocalTts.chooseVoice(voices, "", Locale.CHINA, "english")!!.name)
        assertEquals("english", CallAiLocalTts.chooseVoice(voices, "english", Locale.CHINA, null)!!.name)
        assertNull(CallAiLocalTts.chooseVoice(voices, "unknown", Locale.CHINA, null))
    }
    @Test fun unavailableRequestedEngineCannotSilentlyBindGoogleInstead() {
        var binds = 0
        val base = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun bindService(service: Intent, connection: ServiceConnection, flags: Int): Boolean { binds++; return true }
        }
        val context = CallAiLocalTts.EngineOnlyContext(base, CallAiLocalTts.SHERPA_ENGINE)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { }
            override fun onServiceDisconnected(name: ComponentName) { }
        }
        assertFalse(context.bindService(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE).setPackage("com.google.android.tts"), connection, 1))
        assertEquals(0, binds)
        assertTrue(context.bindService(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE).setPackage(CallAiLocalTts.SHERPA_ENGINE), connection, 1))
        assertEquals(1, binds)
        assertSame(context, context.applicationContext)
    }
    @Test fun existingStoredBackendNamesRemainCompatible() {
        assertEquals(CallAiTtsBackend.AUTO, Json.decodeFromString<CallAiSettings>("{\"ttsBackend\":\"AUTO\"}").ttsBackend)
        val local = CallAiSettings(ttsBackend = CallAiTtsBackend.LOCAL_OFFLINE)
        assertEquals(local, Json.decodeFromString<CallAiSettings>(Json.encodeToString(CallAiSettings.serializer(), local)))
    }
}
