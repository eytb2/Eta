package io.github.mangi.eta.ui

import android.app.Application
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import io.github.mangi.eta.agent.voice.EtaAssistantWave
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.app.LocalBlurEnabled
import io.github.mangi.eta.ui.components.TopBarBackdrop
import io.github.mangi.eta.ui.components.rememberTopBarBackdrop
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 32], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class Android12GraphicsTest {
    @Test fun bothThemesComposeWithSolidBackdropAndLegacyVoiceFeedback() {
        for (style in AppearanceUiStyle.entries) {
            val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
            try {
                var composed = false
                controller.get().setContent {
                    AgentAppTheme(AppearanceSettings(uiStyle = style, blurEnabled = true), applyInterfaceScale = false) {
                        val enabled = LocalBlurEnabled.current
                        val backdrop = rememberTopBarBackdrop()
                        SideEffect { assertFalse(enabled); assertNull(backdrop); composed = true }
                        TopBarBackdrop(backdrop) { EtaAssistantWave(active = false, level = { .5f }) }
                    }
                }
                val view = controller.get().findViewById<View>(android.R.id.content)
                view.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, 1080, 1920)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
                assertTrue("$style must compose on Android 12", composed)
            } finally { controller.pause().stop().destroy() }
        }
    }
}
