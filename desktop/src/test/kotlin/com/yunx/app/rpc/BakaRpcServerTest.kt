package com.yunx.app.rpc

import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BakaRpcServerTest {

    // 风险：宿主关闭 stdin 时请求还阻塞在 connect 登录窗上，读线程与执行线程串行导致 EOF 读不到、
    // 登录窗不关、进程被 Job 硬杀。
    @Test
    fun eofCancelsInFlightRequestAndReturns() {
        val input = PipedInputStream()
        val feed = PipedOutputStream(input)
        val out = ByteArrayOutputStream()
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val worker = thread(name = "serve-test") {
            BakaRpcServer.serveLines(input, out) { op, _ ->
                if (op == "connect") {
                    started.countDown()
                    try {
                        delay(60_000)
                    } finally {
                        cancelled.countDown()
                    }
                }
                JSONObject()
            }
        }
        feed.write("{\"id\":1,\"op\":\"connect\"}\n".toByteArray(Charsets.UTF_8))
        feed.flush()
        assertTrue(started.await(2, TimeUnit.SECONDS))
        feed.close()
        assertTrue(cancelled.await(2, TimeUnit.SECONDS))
        worker.join(2000)
        assertFalse(worker.isAlive)
        assertFalse(out.toString(Charsets.UTF_8.name()).contains("\"id\":1"))
    }

    // 风险：EOF 取消在途请求时把后面已排队的 cleanup 一起丢掉，云端临时目录不再清理。
    @Test
    fun queuedCleanupStillRunsAfterEofCancelsInFlightRequest() {
        val input = PipedInputStream()
        val feed = PipedOutputStream(input)
        val out = ByteArrayOutputStream()
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val cleaned = CountDownLatch(1)
        val worker = thread(name = "serve-test") {
            BakaRpcServer.serveLines(input, out) { op, _ ->
                when (op) {
                    "connect" -> {
                        started.countDown()
                        try {
                            delay(60_000)
                        } finally {
                            cancelled.countDown()
                        }
                    }

                    "cleanup" -> cleaned.countDown()
                }
                JSONObject()
            }
        }
        feed.write("{\"id\":1,\"op\":\"connect\"}\n{\"id\":2,\"op\":\"cleanup\"}\n".toByteArray(Charsets.UTF_8))
        feed.flush()
        assertTrue(started.await(2, TimeUnit.SECONDS))
        feed.close()
        assertTrue(cancelled.await(2, TimeUnit.SECONDS))
        assertTrue(cleaned.await(2, TimeUnit.SECONDS))
        worker.join(2000)
        assertFalse(worker.isAlive)
        val text = out.toString(Charsets.UTF_8.name())
        assertTrue(text.contains("\"id\":2"))
        assertFalse(text.contains("\"id\":1"))
    }

    // 风险：EOF 把正在执行的 cleanup 本身取消，清理中途被打断且不留重试。
    @Test
    fun eofLetsInFlightCleanupFinish() {
        val input = PipedInputStream()
        val feed = PipedOutputStream(input)
        val out = ByteArrayOutputStream()
        val started = CountDownLatch(1)
        val finished = AtomicBoolean(false)
        val worker = thread(name = "serve-test") {
            BakaRpcServer.serveLines(input, out) { op, _ ->
                if (op == "cleanup") {
                    started.countDown()
                    delay(250)
                    finished.set(true)
                }
                JSONObject()
            }
        }
        feed.write("{\"id\":7,\"op\":\"cleanup\"}\n".toByteArray(Charsets.UTF_8))
        feed.flush()
        assertTrue(started.await(2, TimeUnit.SECONDS))
        feed.close()
        worker.join(3000)
        assertFalse(worker.isAlive)
        assertTrue(finished.get())
        assertTrue(out.toString(Charsets.UTF_8.name()).contains("\"id\":7"))
    }
}