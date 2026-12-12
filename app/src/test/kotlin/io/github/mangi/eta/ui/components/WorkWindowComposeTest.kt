package io.github.mangi.eta.ui.components

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.tool.AgentPlanStep
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.ui.app.AgentAppTheme
import java.time.Duration
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "zh-rCN-w360dp-h640dp-mdpi")
class WorkWindowComposeTest {
    @Test fun minimizeAndRestoreKeepsChatMounted() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val frames = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        val recomposer = Recomposer(scope.coroutineContext)
        val state = WorkWindowState().apply {
            open = true
            plan = ChatPlan("Example", listOf(AgentPlanStep("Read", "completed"),
                AgentPlanStep("Build", "in_progress"), AgentPlanStep("Verify", "pending")))
        }
        try {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            val host = ComposeView(activity)
            host.setParentCompositionContext(recomposer)
            activity.setContentView(host)
            host.setContent {
                AgentAppTheme(AppearanceSettings()) {
                    androidx.compose.foundation.layout.Box {
                        top.yukonga.miuix.kmp.basic.Text("Chat")
                        if (state.open) WorkWindow(state, false)
                    }
                }
            }
            fun root(v: View): ViewRootForTest? {
                if (v is ViewRootForTest) return v
                if (v is ViewGroup) for (i in 0 until v.childCount) root(v.getChildAt(i))?.let { return it }
                return null
            }
            fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
            fun nodes(): List<SemanticsNode> {
                repeat(2) {
                    Snapshot.sendApplyNotifications()
                    frames.sendFrame(android.os.SystemClock.uptimeMillis() * 1_000_000L)
                    host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
                    host.layout(0, 0, 360, 640)
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
                    root(host)?.measureAndLayoutForTest()
                }
                return flatten(checkNotNull(root(host)).semanticsOwner.unmergedRootSemanticsNode).also { tree ->
                    assertTrue(tree.any { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Chat" } == true })
                }
            }
            fun click(label: Int) {
                val title = activity.getString(label)
                val node = nodes().single {
                    title in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
                        it.config.getOrNull(SemanticsActions.OnClick)?.label == title
                }
                assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
            }
            val labels = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            assertTrue(labels.containsAll(listOf("Read", "Build", "Verify", "1 / 3")))
            assertFalse(labels.any { it.contains("审批") || it.contains("批准") || it.contains("验收") })
            click(R.string.work_resize)
            click(R.string.work_minimize)
            assertTrue(state.minimized)
            click(R.string.work_restore)
            assertFalse(state.minimized)
            click(R.string.work_close)
            assertFalse(state.open)
            nodes()
        } finally {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }
}
