package com.yunx.app.rpc

import com.yunx.app.data.db.AppDatabase
import com.yunx.app.data.network.HttpClients
import com.yunx.app.data.network.SystemProxy
import com.yunx.app.data.prefs.SettingsRepository
import com.yunx.app.ui.jcef.JcefHolder
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PrintWriter

/**
 * `--baka-rpc` 入口：stdio JSON Lines 伴随进程（协议 v1）。
 *
 * 约束：stdout **只**写协议行；`System.out` 已在 [com.yunx.app.MainKt] 最前面改道 stderr，
 * 这里拿到的 [out] 是改道之前捕获的真实 stdout。
 */
internal object BakaRpcServer {

    fun serve(input: InputStream, out: OutputStream, service: BakaRpcService) {
        val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
        val writer = PrintWriter(out.writer(Charsets.UTF_8), false)
        while (true) {
            val line = reader.readLine() ?: break
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            writer.println(handleLine(trimmed, service))
            writer.flush()
        }
    }

    /** 单行请求 → 单行响应（可单测的纯分发）。 */
    internal fun handleLine(line: String, service: BakaRpcService): String {
        val request = try {
            BakaRpcProtocol.parseRequest(line)
        } catch (t: Throwable) {
            return BakaRpcProtocol.error(
                id = null,
                code = RpcCodes.PARSE_FAILED,
                message = "请求无法解析",
                detail = BakaRpcProtocol.sanitizeDetail(t.javaClass.simpleName)
            ).toString()
        }
        return try {
            val fields = runBlocking { service.dispatch(request.op, request.body) }
            BakaRpcProtocol.ok(request.id, fields).toString()
        } catch (t: Throwable) {
            val mapped = BakaRpcProtocol.mapError(t)
            BakaRpcProtocol.error(request.id, mapped.code, mapped.message, mapped.detail).toString()
        }
    }
}

/** RPC 模式的运行壳：沿用用户设置里的代理，跑完协议循环后 checkpoint 收尾。 */
internal fun runBakaRpcMode(out: OutputStream) {
    runCatching {
        val settings = SettingsRepository()
        when (settings.proxyMode) {
            SettingsRepository.PROXY_MODE_MANUAL -> {
                if (settings.proxyHost.isNotBlank()) {
                    HttpClients.setProxy(settings.proxyHost, settings.proxyPort)
                } else {
                    HttpClients.setProxy(null, 0)
                }
            }

            SettingsRepository.PROXY_MODE_SYSTEM -> when (val info = SystemProxy.inspect()) {
                is SystemProxy.Inspect.Proxy -> HttpClients.setProxy(info.host, info.port)
                else -> HttpClients.setProxy(null, 0)
            }

            else -> HttpClients.setProxy(null, 0)
        }
        HttpClients.setHttp2Enabled(settings.http2Enabled)
    }

    val service = BakaRpcService()
    try {
        BakaRpcServer.serve(System.`in`, out, service)
    } finally {
        runCatching { AppDatabase.checkpointOnExit() }
        runCatching { JcefHolder.disposeQuietly() }
    }
}
