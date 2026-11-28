package io.github.mangi.eta.ui.screens.terminal

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceUiStyle
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.app.ConsoleSessionUi
import java.time.Duration
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "zh-rCN-w360dp-h640dp-mdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
open class TerminalChromeTest {
    @Test fun environmentsAndNewSessionRemainVisibleOnNarrowScreensAndLargeFonts() {
        for (style in AppearanceUiStyle.entries) for (width in listOf(280, 360)) for (font in listOf(1f, 1.6f)) {
            val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
            val activity = controller.get()
            activity.enableEdgeToEdge()
            val frames = androidx.compose.runtime.BroadcastFrameClock()
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate + frames)
            val recomposer = androidx.compose.runtime.Recomposer(scope.coroutineContext)
            val environment = mutableStateOf(TerminalEnvironment.ALPINE)
            val selected = mutableStateOf("c1")
            var created = 0
            var closed: String? = null
            var header = Rect.Zero
            var tabRow = Rect.Zero
            var body = Rect.Zero
            try {
                mount(activity, scope, recomposer) {
                    AgentAppTheme(AppearanceSettings(uiStyle = style), applyInterfaceScale = false) {
                        CompositionLocalProvider(LocalDensity provides Density(1f, font)) {
                            Column(Modifier.width(width.dp)) {
                                TerminalToolbar(
                                    environment.value, TerminalEnvironment.DEBIAN, { environment.value = it },
                                    2, false, {}, {}, TerminalModeTarget.BLOCKS, {},
                                    modifier = Modifier.onGloballyPositioned { header = it.boundsInRoot() }, onBack = {},
                                )
                                Box(Modifier.onGloballyPositioned { tabRow = it.boundsInRoot() }) {
                                    ConsoleSessionTabs(listOf(
                                        ConsoleSessionUi("c1", TerminalEnvironment.ANDROID),
                                        ConsoleSessionUi("c2", TerminalEnvironment.DEBIAN),
                                    ), selected.value, { selected.value = it }, { closed = it }, { created++ })
                                }
                                Box(Modifier.fillMaxWidth().height(160.dp).onGloballyPositioned { body = it.boundsInRoot() })
                            }
                        }
                    }
                }
                fun advance() {
                    androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                    frames.sendFrame(android.os.SystemClock.uptimeMillis() * 1_000_000L)
                    val decor = activity.window.decorView
                    decor.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
                    decor.layout(0, 0, 360, 640)
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
                    findRoot(decor)?.measureAndLayoutForTest()
                }
                advance(); advance()
                fun nodes() = flatten(findRoot(activity.window.decorView)!!.semanticsOwner.unmergedRootSemanticsNode)
                fun environmentTab(label: String) = nodes().first { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab && text(it) == label }
                val android = activity.getString(R.string.terminal_tab_android)
                val linux = activity.getString(R.string.terminal_tab_linux)
                for (label in listOf(android, linux)) {
                    val node = environmentTab(label)
                    val bounds = node.boundsInRoot
                    assertTrue("$style width=$width font=$font: $label must be visible: $bounds", bounds.width > 40 && bounds.height > 20)
                    assertTrue("$style viewport=$width font=$font bounds=$bounds header=$header", bounds.left >= 0 && bounds.right <= width + 1)
                    assertTrue(bounds.top >= header.top && bounds.bottom <= header.bottom + 1)
                    flatten(node).forEach { textNode ->
                        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                        textNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                        layouts.forEach { result ->
                            // Miuix shrinks the text node to its ink width; paragraph occupancy alone
                            // is not clipping. Check visible characters and actual glyph positions.
                            assertEquals(result.layoutInput.text.length, result.getLineEnd(result.lineCount - 1, visibleEnd = true))
                            for (line in 0 until result.lineCount) {
                                assertFalse("$label must not be ellipsized at width=$width font=$font", result.isLineEllipsized(line))
                                val position = textNode.positionInRoot
                                assertTrue(position.x + result.getLineLeft(line) >= bounds.left - 1)
                                assertTrue(position.x + result.getLineRight(line) <= bounds.right + 1)
                                assertTrue(position.y + result.getLineBottom(line) <= bounds.bottom + 1)
                            }
                        }
                    }
                }
                assertEquals(header.bottom, tabRow.top, 1f)
                assertEquals(tabRow.bottom, body.top, 1f)
                assertEquals(true, environmentTab(linux).config.getOrNull(SemanticsProperties.Selected))
                environmentTab(android).config[SemanticsActions.OnClick].action!!.invoke()
                advance(); advance()
                assertEquals(TerminalEnvironment.ANDROID, environment.value)
                assertEquals(true, environmentTab(android).config.getOrNull(SemanticsProperties.Selected))
                val add = nodes().first { it.config.contains(SemanticsActions.OnClick) && descriptions(it).contains(activity.getString(R.string.terminal_new_session)) }
                assertTrue("New session must stay visible: viewport=$width bounds=${add.boundsInRoot} tabs=$tabRow", add.boundsInRoot.width > 20 && add.boundsInRoot.right <= width + 1)
                add.config[SemanticsActions.OnClick].action!!.invoke()
                assertEquals(1, created)
                // The second tab may be outside the horizontal viewport; the list exposes scrolling.
                nodes().firstOrNull { it.config.contains(SemanticsActions.ScrollToIndex) }
                    ?.config?.get(SemanticsActions.ScrollToIndex)?.action?.invoke(1)
                advance()
                val second = nodes().first { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab && text(it) == "$linux 2" }
                second.config[SemanticsActions.OnClick].action!!.invoke()
                assertEquals("c2", selected.value)
                val close = nodes().last { it.config.contains(SemanticsActions.OnClick) && descriptions(it).contains(activity.getString(R.string.terminal_close_session) + " $linux 2") }
                close.config[SemanticsActions.OnClick].action!!.invoke()
                assertEquals("c2", closed)
            } finally { recomposer.cancel(); scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); controller.pause().stop().destroy() }
        }
    }
    @Test fun overflowMenuRetainsSessionTaskAndModeActions() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val calls = IntArray(3)
        activity.enableEdgeToEdge()
        val frames = androidx.compose.runtime.BroadcastFrameClock()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate + frames)
        val recomposer = androidx.compose.runtime.Recomposer(scope.coroutineContext)
        try {
            mount(activity, scope, recomposer) {
                AgentAppTheme(AppearanceSettings(uiStyle = AppearanceUiStyle.COUI), applyInterfaceScale = false) {
                    TerminalToolbar(TerminalEnvironment.ANDROID, TerminalEnvironment.DEBIAN, {}, 2, false,
                        { calls[0]++ }, { calls[1]++ }, TerminalModeTarget.BLOCKS, { calls[2]++ }, onBack = {})
                }
            }
            fun advance() {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                frames.sendFrame(android.os.SystemClock.uptimeMillis() * 1_000_000L)
                val decor = activity.window.decorView
                decor.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
                decor.layout(0, 0, 360, 640)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
                findRoot(decor)?.measureAndLayoutForTest()
            }
            advance(); advance()
            val labels = listOf(R.string.terminal_sessions, R.string.terminal_daemon_tasks, R.string.terminal_block_mode)
            for ((index, resource) in labels.withIndex()) {
                val nodes = flatten(findRoot(activity.window.decorView)!!.semanticsOwner.unmergedRootSemanticsNode)
                nodes.last { it.config.contains(SemanticsActions.OnClick) && descriptions(it).contains(activity.getString(R.string.terminal_manage_title)) }
                    .config[SemanticsActions.OnClick].action!!.invoke()
                advance(); advance()
                val manager = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
                val windows = org.robolectric.util.ReflectionHelpers.getField<List<View>>(manager, "mViews")
                windows.forEach { view ->
                    view.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.AT_MOST))
                    view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                    findRoot(view)?.measureAndLayoutForTest()
                }
                val popupNodes = windows.flatMap { view -> findRoot(view)?.let { flatten(it.semanticsOwner.unmergedRootSemanticsNode) }.orEmpty() }
                val label = activity.getString(resource)
                assertTrue("Missing menu $label: " + popupNodes.joinToString { "${text(it)}:${it.config.contains(SemanticsActions.OnClick)}" }, popupNodes.any { it.config.contains(SemanticsActions.OnClick) && text(it) == label })
                popupNodes.last { it.config.contains(SemanticsActions.OnClick) && text(it) == label }
                    .config[SemanticsActions.OnClick].action!!.invoke()
                advance()
                assertEquals(1, calls[index])
            }
        } finally { recomposer.cancel(); scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); controller.pause().stop().destroy() }
    }
    private fun mount(activity: ComponentActivity, scope: kotlinx.coroutines.CoroutineScope,
                      recomposer: androidx.compose.runtime.Recomposer, content: @androidx.compose.runtime.Composable () -> Unit) {
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        activity.setContentView(androidx.compose.ui.platform.ComposeView(activity).apply {
            setParentCompositionContext(recomposer)
            setContent { Box { content() } }
        })
    }
    private fun findRoot(view: View): ViewRootForTest? {
        if (view is ViewRootForTest) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findRoot(view.getChildAt(i))?.let { return it }
        return null
    }
    private fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
    private fun text(node: SemanticsNode): String = (node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty() + node.children.joinToString("") { text(it) })
    private fun descriptions(node: SemanticsNode): List<String> = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.children.flatMap(::descriptions)
}

/** Older Robolectric native Skia cannot compile Miuix AGSL layout(color).
 * Keep API-33 layout/action coverage, with native typography exercised above on API 36. */
@Config(sdk = [33], application = Application::class, qualifiers = "zh-rCN-w360dp-h640dp-mdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.LEGACY)
class TerminalChromeAndroid13Test : TerminalChromeTest()
