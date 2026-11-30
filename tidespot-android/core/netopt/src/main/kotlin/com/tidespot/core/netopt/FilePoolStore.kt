package com.tidespot.core.netopt

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File

/**
 * 优选池与探测分数的本地文件持久化（P1；P2 增 lastRunEpochMs）。
 *
 * 文件为单个 JSON 对象：
 *   { "pool": { "host": ["ip1","ip2"] }, "scores": { "ip": 0.87 }, "lastRunEpochMs": 1700000000000 }
 *
 * - 读写失败一律吞掉并返回空值（绝不因 IO 异常影响 App）；
 * - 写入采用「先写临时文件再原子改名」尽量降低半写损坏风险；
 * - lastRunEpochMs 让进程重启/换网去抖能从持久化恢复「上次成功刷新时间」，避免重复探测。
 */
class FilePoolStore(private val file: File) {

    /** 读取持久化优选池；缺失/损坏 → 空池。 */
    fun loadPool(): DnsPool = try {
        if (!file.exists()) DnsPool.empty()
        else DnsPool.fromJson(readRoot()["pool"]?.toString() ?: "{}")
    } catch (_: Exception) {
        DnsPool.empty()
    }

    /** 读取持久化探测分数（IP → EWMA 分）。 */
    fun loadScores(): Map<String, Double> = try {
        val scoresObj = readRoot()["scores"] as? JsonObject ?: return emptyMap()
        scoresObj.mapNotNull { (ip, v) -> (v as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.let { ip to it } }.toMap()
    } catch (_: Exception) {
        emptyMap()
    }

    /** 读取上次成功刷新时间（epoch 毫秒；缺失/损坏 → 0）。 */
    fun loadLastRunEpochMs(): Long = try {
        (readRoot()["lastRunEpochMs"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
    } catch (_: Exception) {
        0L
    }

    /** 同时保存池、分数与刷新时间戳。 */
    fun save(pool: DnsPool, scores: Map<String, Double>, lastRunEpochMs: Long = 0L) {
        try {
            val root = buildJsonObject {
                put("pool", Json.parseToJsonElement(pool.toJson()))
                put("scores", buildJsonObject { for ((ip, s) in scores) put(ip, JsonPrimitive(s)) })
                if (lastRunEpochMs > 0L) put("lastRunEpochMs", JsonPrimitive(lastRunEpochMs))
            }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                // 改名失败兜底直接写
                file.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
            // 忽略：持久化失败不影响内存态（NetOptState 仍生效，直到进程重启）
        }
    }

    private fun readRoot(): JsonObject =
        Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject

    companion object {
        const val FILE_NAME = "netopt-pool.json"

        fun default(context: Context): FilePoolStore =
            FilePoolStore(File(context.filesDir, FILE_NAME))

        fun at(file: File): FilePoolStore = FilePoolStore(file)
    }
}
