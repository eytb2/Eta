package io.github.mangi.eta.core

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import io.github.mangi.eta.agent.voice.SpeechAudioLease
import io.github.mangi.eta.ui.isRuntimeShaderSupportedCompat
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 32, 33, 36], application = Application::class)
class Android12CompatibilityTest {
    @Test fun typedBundleAccessPreservesTypeChecksOnBothSidesOfApi33() {
        val bundle = Bundle().apply {
            putParcelable("one", Bundle().apply { putString("text", "payload") })
            putParcelableArrayList("many", arrayListOf(Bundle().apply { putInt("number", 7) }))
        }
        assertEquals("payload", bundle.getParcelableCompat("one", Bundle::class.java)!!.getString("text"))
        assertNull(bundle.getParcelableCompat("one", Intent::class.java))
        assertEquals(7, bundle.getParcelableArrayListCompat("many", Bundle::class.java)!!.single().getInt("number"))
        assertNull(bundle.getParcelableArrayListCompat("missing", Bundle::class.java))
    }
    @Test fun packageQueriesUseTheAvailableFrameworkOverloads() {
        val context = RuntimeEnvironment.getApplication()
        val pm = context.packageManager
        shadowOf(pm).installPackage(PackageInfo().apply {
            packageName = "compat.fixture"
            applicationInfo = ApplicationInfo().apply { packageName = "compat.fixture"; enabled = true }
        })
        assertEquals("compat.fixture", pm.getApplicationInfoCompat("compat.fixture").packageName)
        assertEquals("compat.fixture", pm.getPackageInfoCompat("compat.fixture").packageName)
        val intent = Intent("compat.service")
        shadowOf(pm).addResolveInfoForIntent(intent, ResolveInfo().apply {
            serviceInfo = ServiceInfo().apply { packageName = "compat.fixture"; name = "Service" }
        })
        assertEquals("compat.fixture", pm.queryIntentServicesCompat(intent).single().serviceInfo.packageName)
        assertTrue(pm.queryIntentActivitiesCompat(Intent("compat.missing")).isEmpty())
    }
    @Test fun legacyGraphicsAndNodeIdentityDoNotLoadApi33Objects() {
        assertEquals(Build.VERSION.SDK_INT >= 33, isRuntimeShaderSupportedCompat())
        @Suppress("DEPRECATION") val node = AccessibilityNodeInfo.obtain()
        assertNull(node.uniqueIdCompat)
    }
    @Test
    @Config(sdk = [31, 32])
    fun overlayBackUsesPairedKeyEventsAndReleasesItsListener() {
        val view = android.view.View(RuntimeEnvironment.getApplication())
        var backs = 0
        val registration = OverlayBackHandler.register(view) { backs++ }
        fun key(action: Int, code: Int = android.view.KeyEvent.KEYCODE_BACK) = android.view.KeyEvent(action, code)
        assertFalse(view.dispatchKeyEvent(key(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_A)))
        assertTrue(view.dispatchKeyEvent(key(android.view.KeyEvent.ACTION_DOWN)))
        assertEquals(0, backs)
        assertTrue(view.dispatchKeyEvent(key(android.view.KeyEvent.ACTION_UP)))
        assertEquals(1, backs)
        registration.close(); registration.close()
        assertFalse(view.dispatchKeyEvent(key(android.view.KeyEvent.ACTION_DOWN)))
        assertEquals(1, backs)
    }
    @Test fun speechLeaseCanRegisterAndReleaseOnAndroid12() {
        val app = RuntimeEnvironment.getApplication()
        if (Build.VERSION.SDK_INT < 33) {
            // Android grants the app's own signature permission at installation; Robolectric does not.
            shadowOf(app).grantPermissions(app.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        }
        val lease = SpeechAudioLease(app) {}
        try { lease.acquire(playback = false) } finally { lease.close() }
        // Releasing twice is supported by the shared audio coordinator.
        lease.close()
    }
}
