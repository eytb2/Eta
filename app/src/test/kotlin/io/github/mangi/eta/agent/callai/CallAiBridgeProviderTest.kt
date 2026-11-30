package io.github.mangi.eta.agent.callai

import android.app.Application
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CallAiBridgeProviderTest {
    @Test fun callerUidMustBeSelfOrAnAllowedPackage() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(CallAiBridgeProvider.isCallerAllowed(context, 1234, 1234) { null })
        assertFalse(CallAiBridgeProvider.isCallerAllowed(context, 9000, 1234) { null })
        assertFalse(CallAiBridgeProvider.isCallerAllowed(context, 9000, 1234) { arrayOf("untrusted.app") })
        assertTrue(CallAiBridgeProvider.isCallerAllowed(context, 1000, 1234) { arrayOf("com.xiaomi.aiasst.service") })
    }

    @Test fun rejectedCallsCloseReceivedAudioDescriptors() {
        val provider = Robolectric.buildContentProvider(CallAiBridgeProvider::class.java).create().get()
        val pipe = ParcelFileDescriptor.createPipe()
        try {
            ShadowBinder.setCallingUid(70000)
            val result = provider.call(CallAiBridgeProvider.METHOD_CALL, null, Bundle().apply {
                putParcelable(CallAiServiceBackend.KEY_PCM_PFD, pipe[0])
                putString(CallAiServiceBackend.KEY_OP, CallAiServiceBackend.OP_ASR)
            })!!
            assertFalse(result.getBoolean(CallAiServiceBackend.KEY_OK))
            assertTrue(result.getString(CallAiServiceBackend.KEY_ERROR)!!.startsWith("unauthorized_caller"))
            assertThrows(IllegalStateException::class.java) { pipe[0].fd }
        } finally {
            ShadowBinder.setCallingUid(Process.myUid())
            pipe.forEach { runCatching { it.close() } }
        }
    }

    @Test fun resetRoundTripPreservesRequestIdentityAndUnknownOperationFailsExplicitly() {
        val provider = Robolectric.buildContentProvider(CallAiBridgeProvider::class.java).create().get()
        for (op in listOf(CallAiServiceBackend.OP_RESET, "unsupported")) {
            val result = provider.call(CallAiBridgeProvider.METHOD_CALL, null, Bundle().apply {
                putString(CallAiServiceBackend.KEY_REQUEST_ID, "request-1")
                putString(CallAiServiceBackend.KEY_OP, op)
            })!!
            assertEquals("request-1", result.getString(CallAiServiceBackend.KEY_REQUEST_ID))
            assertEquals(op == CallAiServiceBackend.OP_RESET, result.getBoolean(CallAiServiceBackend.KEY_OK))
        }
    }
}
