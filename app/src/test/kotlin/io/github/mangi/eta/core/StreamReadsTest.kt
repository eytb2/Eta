package io.github.mangi.eta.core

import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.*
import org.junit.Test

class StreamReadsTest {
    @Test fun boundsDoNotConsumeBytesPastTheRequestedLimit() {
        val input = ByteArrayInputStream(byteArrayOf(1, 2, 3, 4))
        assertArrayEquals(byteArrayOf(1, 2), input.readNBytesCompat(2))
        assertEquals(3, input.read())
        assertArrayEquals(byteArrayOf(4), input.readNBytesCompat(10))
        assertArrayEquals(byteArrayOf(), input.readNBytesCompat(1))
    }
    @Test fun shortAndZeroLengthReadsDoNotLoseDataOrSpin() {
        val source = ByteArrayInputStream(byteArrayOf(1, 2, 3))
        var zero = true
        val input = object : InputStream() {
            override fun read(): Int = source.read()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (zero) { zero = false; return 0 }
                return source.read(buffer, offset, minOf(1, length))
            }
        }
        assertArrayEquals(byteArrayOf(1, 2, 3), input.readNBytesCompat(100))
    }
    @Test fun zeroAndNegativeLimitsMatchTheStreamContract() {
        val input = ByteArrayInputStream(byteArrayOf(7))
        assertArrayEquals(byteArrayOf(), input.readNBytesCompat(0))
        assertEquals(7, input.read())
        assertThrows(IllegalArgumentException::class.java) { input.readNBytesCompat(-1) }
    }
}
