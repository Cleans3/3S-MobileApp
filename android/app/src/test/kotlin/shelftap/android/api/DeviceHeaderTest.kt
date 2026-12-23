package shelftap.android.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.ConnectionSpec
import okhttp3.Request

/** X-Device-Id goes to the API on every request and to nobody else. */
class DeviceHeaderTest {
    @Test
    fun onlyTheApiHostGetsTheDeviceIdAlsoAcrossARedirect() = MockWebServer().use { api ->
        MockWebServer().use { other ->
            api.start()
            other.start()
            val client = Net.imageClient(Net.baseClient(api.url("/"), emptyList(), listOf(ConnectionSpec.CLEARTEXT)) { "device-1" })
            api.enqueue(MockResponse.Builder().code(302).addHeader("Location", other.url("/cover").toString()).build())
            other.enqueue(MockResponse.Builder().code(200).build())

            client.newCall(Request.Builder().url(api.url("/api/catalog")).build()).execute().close()

            assertEquals("device-1", api.takeRequest().headers[Net.DEVICE_HEADER])
            assertNull(other.takeRequest().headers[Net.DEVICE_HEADER])
        }
    }
}
