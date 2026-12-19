package com.yunx.app.rpc

import com.yunx.app.data.db.AppDatabase
import com.yunx.app.data.network.HttpClients
import com.yunx.app.data.network.SystemProxy
import com.yunx.app.data.prefs.SettingsRepository
import com.yunx.app.ui.jcef.JcefHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PrintWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private const val EXIT_CLEANUP_TIMEOUT_MS = 1_500L

/**
 * `--baka-rpc` 入口：stdio JSON Lines 伴随进程（协议 v1）。
 *
 * 约束：stdout **只**写协议行；`System.out` 已在 [com.yunx.app.MainKt] 最前面改道 stderr，
 * 这里拿到的 [out] 是改道之前捕获的真实 stdout。
 */
internal object BakaRpcServer {

    private sealed interface Inbound {
        class Request(val line: String) : Inbound
        object Eof : Inbound
    }

    private class ActiveRequest(val op: String, val job: Job)

    fun serve(input: InputStream, out: OutputStream, service: BakaRpcService) {
        serveLines(input, out) { op, body -> service.dispatch(op, body) }
    }

    /**
     * 读与执行分离的协议循环：读线程持续读 stdin，单 worker 线程按序串行执行请求。
     *
     * stdin EOF 是宿主退出信号：不阻塞在在途请求上——立刻取消它（挂着登录窗的 connect 会
     * 被取消并关窗），已排队的请求（例如取消后补发的 cleanup）仍按序跑完；cleanup 本身
     * 属于收尾，EOF 不取消它。返回后由 [runBakaRpcMode] 做持久队列兜底清理与收尾。
     */
    internal fun serveLines(
        input: InputStream,
        out: OutputStream,
        dispatch: suspend (String, JSONObject) -> JSONObject,
    ) {
        val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
        val writer = PrintWriter(out.writer(Charsets.UTF_8), false)
        val writeLock = Any()
        val queue = LinkedBlockingQueue<Inbound>()
        val active = AtomicReference<ActiveRequest?>(null)
        val closing = AtomicBoolean(false)

        val worker = Thread({
            while (true) {
                val item = queue.take()
                if (item === Inbound.Eof) break
                val line = (item as Inbound.Request).line.trim()
                if (line.isEmpty()) continue
                val response = try {
                    runRequest(line, dispatch, active, closing)
                } catch (_: CancellationException) {
                    // 宿主已关闭 stdin 走了，被取消的在途请求不再回响应。
                    null
                } ?: continue
                synchronized(writeLock) {
                    writer.println(response)
                    writer.flush()
                }
            }
        }, "baka-rpc-worker")
        worker.isDaemon = true
        worker.start()

        try {
            while (true) {
                val line = reader.readLine() ?: break
                queue.put(Inbound.Request(line))
            }
        } catch (_: Throwable) {
            // stdin 管道异常断开按 EOF 处理，与正常关闭走同一套收尾。
        } finally {
            closing.set(true)
            active.get()?.takeIf { it.op != "cleanup" }?.job?.cancel()
            queue.put(Inbound.Eof)
        }
        worker.join()
    }

    /** 单行请求 → 单行响应（可单测的纯分发）；被取消时抛 [CancellationException]。 */
    private fun runRequest(
        line: String,
        dispatch: suspend (String, JSONObject) -> JSONObject,
        active: AtomicReference<ActiveRequest?>,
        closing: AtomicBoolean,
    ): String? {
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
            val fields = runBlocking {
                val job = coroutineContext[Job]
                val current = job?.let { ActiveRequest(request.op, it) }
                if (current != null) active.set(current)
                try {
                    // closing 与 active 的读写都用原子变量定序：
                    // 要么这里看到 closing 自行取消，要么读线程一定能看到 active 并取消它。
                    if (closing.get() && request.op != "cleanup") {
                        throw CancellationException("rpc closing")
                    }
                    dispatch(request.op, request.body)
                } finally {
                    if (current != null) active.compareAndSet(current, null)
                }
            }
            BakaRpcProtocol.ok(request.id, fields).toString()
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            val mapped = BakaRpcProtocol.mapError(t)
            BakaRpcProtocol.error(request.id, mapped.code, mapped.message, mapped.detail).toString()
        }
    }
}

/** RPC 模式的运行壳：沿用用户设置里的代理，跑完协议循环后冲持久清理队列并收尾。 */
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
        // 退出前有限时间再冲一次待清理队列（含上次进程被硬杀遗留的条目）；
        // 冲不完的仍留在磁盘队列里，下次启动/下一次 cleanup 继续清。
        runCatching {
            runBlocking {
                withTimeoutOrNull(EXIT_CLEANUP_TIMEOUT_MS) {
                    service.dispatch("cleanup", JSONObject())
                }
            }
        }
        runCatching { AppDatabase.checkpointOnExit() }
        runCatching { JcefHolder.disposeQuietly() }
    }
}