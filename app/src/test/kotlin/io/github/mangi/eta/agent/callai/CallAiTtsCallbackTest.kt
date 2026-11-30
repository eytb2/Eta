package io.github.mangi.eta.agent.callai

import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

class CallAiTtsCallbackTest {
    @Test fun nativeCallbackHasTheTypedBoxedSignatureSherpaRequires() {
        val method = CallAiTtsCallback::class.java.getMethod("invoke", FloatArray::class.java)
        assertEquals(Int::class.javaObjectType, method.returnType)
        val active = AtomicBoolean(true)
        val callback = CallAiTtsCallback { active.get() }
        assertEquals(1, method.invoke(callback, floatArrayOf(0f)))
        active.set(false)
        assertEquals(0, method.invoke(callback, floatArrayOf(0f)))
    }
}
