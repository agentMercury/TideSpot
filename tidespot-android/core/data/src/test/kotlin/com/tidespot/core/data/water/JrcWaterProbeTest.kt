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
 * 校验探针（CHG-93）：JRC GSW occurrence 瓦片出现频率高 → 补判内陆水体；否则/失败 → null（只补不提）。
 */
class JrcWaterProbeTest {

    private lateinit var server: MockWebServer
    private var responder: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(404) }
    private val paths = mutableListOf<String>()

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.requestUrl!!.encodedPath
                return responder(request)
            }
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

    private fun okPng(bytes: ByteArray) = MockResponse().setResponseCode(200)
        .setHeader("Content-Type", "image/png")
        .setBody(Buffer().write(bytes))

    private fun probe(threshold: Int = 50) = JrcWaterProbe(
        tilesBase = server.url("/").toString(),
        ioDispatcher = UnconfinedTestDispatcher(),
        occurrenceThreshold = threshold,
    )

    @Test
    fun `高出现频率_补判内陆水体_请求走occurrence层`() = runTest {
        responder = { okPng(fixture("jrc_occurrence_xihu_z13.png")) }
        assertEquals(WaterBodyType.INLAND_WATER, probe().probe(30.245, 120.148))
        assertEquals("/global-surface-water/tiles2021/occurrence/13/6830/3373.png", paths.last(),
            "请求路径应为 JRC occurrence z13 瓦片（实际=${paths.last()}）")
    }

    @Test
    fun `阈值高于实测频率_不提供正向证据返回null`() = runTest {
        // 实测蓝通道 ≈249；把阈值设到 250 以上即可模拟「未达阈值 → 无结论」。
        responder = { okPng(fixture("jrc_occurrence_xihu_z13.png")) }
        assertNull(probe(threshold = 256).probe(30.245, 120.148), "阈值过高 → null（只补不提，绝不判陆地）")
    }

    @Test
    fun `请求失败_返回null`() = runTest {
        responder = { MockResponse().setResponseCode(404) }
        assertNull(probe().probe(30.245, 120.148))
    }
}
