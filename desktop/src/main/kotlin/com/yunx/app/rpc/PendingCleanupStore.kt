package com.yunx.app.rpc

import com.yunx.app.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 待清理的云端临时转存目录；只存定位信息，凭证在清理时从账号仓库现取，不落盘。 */
internal data class PendingCleanup(val provider: String, val dirFid: String)

/**
 * 待清理临时目录的持久队列：登记即落盘、清理完成才移除。
 * 助手被硬杀或崩溃时内存队列会丢，落盘后下次启动/下一次 cleanup 仍能继续清理。
 */
internal class PendingCleanupStore(private val file: File) {

    fun load(): List<PendingCleanup> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val items = root.optJSONArray("items") ?: return@runCatching emptyList<PendingCleanup>()
            val out = ArrayList<PendingCleanup>()
            val seen = HashSet<String>()
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val provider = item.optString("provider").trim()
                val dirFid = item.optString("dirFid").trim()
                if (provider.isEmpty() || dirFid.isEmpty()) continue
                if (seen.add("$provider|$dirFid")) out.add(PendingCleanup(provider, dirFid))
            }
            out
        }.onFailure {
            Log.w("BakaRpc", "读取待清理队列失败: ${it.javaClass.simpleName}")
        }.getOrDefault(emptyList())
    }

    fun save(items: Collection<PendingCleanup>) {
        runCatching {
            file.parentFile?.mkdirs()
            val array = JSONArray()
            for (item in items) {
                array.put(JSONObject().put("provider", item.provider).put("dirFid", item.dirFid))
            }
            val root = JSONObject().put("version", 1).put("items", array)
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            try {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: Throwable) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }.onFailure {
            Log.w("BakaRpc", "写入待清理队列失败: ${it.javaClass.simpleName}")
        }
    }
}