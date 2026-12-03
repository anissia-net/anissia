package anissia.android.notifications

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.*
import org.junit.Test

class TokenRefreshBodyTest {
    private val limit = 16 * 1024

    @Test fun readsEmptyAndExactlyMaximumSizedResponses() {
        assertArrayEquals(byteArrayOf(), readTokenRefreshBody(ByteArrayInputStream(byteArrayOf()), limit))
        val bytes = ByteArray(limit) { (it % 256).toByte() }
        assertArrayEquals(bytes, readTokenRefreshBody(ByteArrayInputStream(bytes), limit))
    }

    @Test fun collectsPartialNetworkReadsUsingAndroid12CompatibleApis() {
        val bytes = "{\"code\":\"ok\",\"data\":{\"subscribed\":true}}".toByteArray()
        val input = object : ByteArrayInputStream(bytes) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                super.read(buffer, offset, minOf(length, 3))

            override fun readNBytes(length: Int): ByteArray =
                throw AssertionError("readNBytes is unavailable on Android 12")
        }
        assertArrayEquals(bytes, readTokenRefreshBody(input, limit))
    }

    @Test fun rejectsOversizedResponseWithoutReadingTheRest() {
        val input = ByteArrayInputStream(ByteArray(limit * 4))
        assertNull(readTokenRefreshBody(input, limit))
        assertEquals(limit * 3 - 1, input.available())
    }

    @Test(expected = IOException::class) fun preservesNetworkErrorsForRetry() {
        val input = object : InputStream() {
            override fun read(): Int = throw IOException("Connection closed")
        }
        readTokenRefreshBody(input, limit)
    }
}
