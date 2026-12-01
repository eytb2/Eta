package io.github.mangi.eta.agent.callai

import android.app.Application
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CallAiSpeechCancellationTest {
    @Test fun deadlineClosesSocketWhileWaitingForHeaders() = verifyCancellation(false)
    @Test fun deadlineClosesSocketWhileReadingResponseBody() = verifyCancellation(true)

    private fun verifyCancellation(sendHeaders: Boolean) {
        ServerSocket(0).use { server ->
            server.soTimeout = 5000
            val closed = CountDownLatch(1)
            val executor = Executors.newSingleThreadExecutor()
            val work = executor.submit {
                server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.getInputStream()
                    val header = StringBuilder()
                    while (!header.endsWith("\r\n\r\n")) {
                        val value = input.read()
                        check(value >= 0)
                        header.append(value.toChar())
                    }
                    val length = Regex("(?i)Content-Length: (\\d+)").find(header)!!.groupValues[1].toInt()
                    repeat(length) { check(input.read() >= 0) }
                    if (sendHeaders) {
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 1000\r\n\r\n".toByteArray())
                            flush()
                        }
                    }
                    while (input.read() >= 0) { }
                    closed.countDown()
                }
            }
            try {
                val config = AgentModelClient.ModelConfig(baseUrl = "http://127.0.0.1:${server.localPort}/v1", apiKey = "", model = "test-asr", systemPrompt = "")
                runBlocking {
                    try {
                        withTimeout(1000) { CallAiOpenAiSpeechClient.transcribeOpenAi(config, ByteArray(3200), "") }
                        fail("A stalled server must not outlive the operation deadline")
                    } catch (_: TimeoutCancellationException) { }
                }
                assertTrue("Cancellation must close the underlying socket, including during body reads", closed.await(3, TimeUnit.SECONDS))
                work.get(1, TimeUnit.SECONDS)
            } finally { executor.shutdownNow() }
        }
    }
}
