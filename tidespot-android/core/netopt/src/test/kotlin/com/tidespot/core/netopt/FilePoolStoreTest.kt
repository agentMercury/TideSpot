package com.tidespot.core.netopt

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilePoolStoreTest {

    private val file: File = File.createTempFile("netopt-pool-test", ".json").also { it.delete() }
    private val store = FilePoolStore.at(file)

    @AfterTest
    fun clean() {
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
    }

    @Test
    fun missingFileReturnsEmpty() {
        assertTrue(store.loadPool().isEmpty())
        assertTrue(store.loadScores().isEmpty())
    }

    @Test
    fun saveThenLoadRoundTrips() {
        val pool = DnsPool.fromEntries(mapOf("api.open-meteo.com" to listOf("1.2.3.4", "5.6.7.8")))
        store.save(pool, mapOf("1.2.3.4" to 0.87, "5.6.7.8" to 0.5))

        val loaded = store.loadPool()
        assertEquals(listOf("1.2.3.4", "5.6.7.8"), loaded.addresses("api.open-meteo.com").map { it.hostAddress })
        val scores = store.loadScores()
        assertEquals(0.87, scores["1.2.3.4"]!!, 1e-9)
        assertEquals(0.5, scores["5.6.7.8"]!!, 1e-9)
    }

    @Test
    fun corruptFileReturnsEmpty() {
        file.writeText("not json", Charsets.UTF_8)
        assertTrue(store.loadPool().isEmpty())
        assertTrue(store.loadScores().isEmpty())
        assertEquals(0L, store.loadLastRunEpochMs())
    }

    @Test
    fun saveThenLoadLastRunEpochMs() {
        val pool = DnsPool.fromEntries(mapOf("api.open-meteo.com" to listOf("1.2.3.4")))
        store.save(pool, emptyMap(), lastRunEpochMs = 1_700_000_000_000L)
        assertEquals(1_700_000_000_000L, store.loadLastRunEpochMs())
        // 未写入时间戳时读取为 0
        val file2 = File.createTempFile("netopt-pool-test2", ".json").also { it.delete() }
        try {
            FilePoolStore.at(file2).save(pool, emptyMap())
            assertEquals(0L, FilePoolStore.at(file2).loadLastRunEpochMs())
        } finally {
            file2.delete()
            File(file2.parentFile, file2.name + ".tmp").delete()
        }
    }
}
