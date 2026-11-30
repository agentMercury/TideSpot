package com.tidespot.core.data.water

import com.tidespot.core.domain.model.WaterBodyType
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 主水体探针（CHG-93）：OpenFreeMap 矢量瓦片命中/未命中/失败三态（MockWebServer 回放真实 fixture）。
 */
class OsmWaterProbeTest {

    private lateinit var server: MockWebServer
    private var responder: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(404) }

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = responder(request)
        }
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    private fun fixture(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/water/$name")) { "missing fixture: $name" }
            .use { it.readBytes() }

    private fun okPbf(bytes: ByteArray) = MockResponse().setResponseCode(200)
        .setHeader("Content-Type", "application/x-protobuf")
        .setBody(Buffer().write(bytes))

    private fun probe() = OsmWaterProbe(
        planetBase = server.url("/").toString(),
        ioDispatcher = UnconfinedTestDispatcher(),
    )

    @Test
    fun `湖面点_命中lake判内陆水体`() = runTest {
        responder = { okPbf(fixture("vector_water_xihu_z14.pbf")) }
        assertEquals(WaterBodyType.INLAND_WATER, probe().probe(30.245, 120.148))
    }

    @Test
    fun `陆地瓦片_点在所有水体外判陆地`() = runTest {
        responder = { okPbf(fixture("vector_land_tianhe_z14.pbf")) }
        assertEquals(WaterBodyType.LAND, probe().probe(23.131, 113.322))
    }

    @Test
    fun `请求失败_返回null_无结论`() = runTest {
        responder = { MockResponse().setResponseCode(500) }
        assertNull(probe().probe(30.245, 120.148))
    }
}
