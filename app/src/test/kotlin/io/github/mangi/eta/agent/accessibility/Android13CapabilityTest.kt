package io.github.mangi.eta.agent.accessibility

import android.content.ContextWrapper
import android.view.accessibility.AccessibilityNodeInfo
import io.github.mangi.eta.agent.device.ScrollDirection
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Android13CapabilityTest {
    @Test
    fun backgroundDisplayIsNotAdvertisedWithoutAndroid14FocusIsolation() {
        assertFalse(VirtualDisplayController.isBackendAvailable(rootAvailable = true, lsposedAvailable = true))
    }

    @Test
    fun receiverProtectionDoesNotReadPreferencesWithoutTrustedSenderIdentity() {
        assertFalse(AccessibilityProtectionClient.isSupported())
        // A detached context would fail if the unsupported path reached preference access.
        assertFalse(AccessibilityProtectionClient.isEnabled(ContextWrapper(null)))
    }

    @Test
    fun legacyScrollStillWorksWithoutInitializingAndroid14Actions() {
        @Suppress("DEPRECATION")
        val node = AccessibilityNodeInfo.obtain()
        try {
            node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            // Legacy FORWARD has no axis. The opposite vertical action supplies the evidence
            // required by ScrollAxisContract without making DOWN an exact-action match.
            node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP)
            node.isScrollable = true
            org.junit.Assert.assertTrue("Fixture actions: ${node.actionList.map { it.id }}",
                node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD })
            assertEquals(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
                AccessibilityScrollHeuristics.chooseScrollMethod(node, ScrollDirection.DOWN)?.actionId)
        } finally {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }
}
