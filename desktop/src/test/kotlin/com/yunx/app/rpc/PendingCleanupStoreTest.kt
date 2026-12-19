package com.yunx.app.rpc

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PendingCleanupStoreTest {

    // 风险：待清理队列不落盘/读回不去重或坏文件导致助手启动失败，临时目录清理义务丢失。
    @Test
    fun roundTripFiltersInvalidAndSurvivesCorruption() {
        val dir = Files.createTempDirectory("baka-cleanup-test").toFile()
        try {
            val file = File(dir, "pending-cleanups.json")
            val store = PendingCleanupStore(file)
            assertTrue(store.load().isEmpty())

            store.save(listOf(PendingCleanup("quark", "a"), PendingCleanup("quark", "b")))
            assertEquals(
                listOf(PendingCleanup("quark", "a"), PendingCleanup("quark", "b")),
                store.load()
            )
            assertTrue(file.isFile)

            file.writeText(
                """{"version":1,"items":[{"provider":"quark","dirFid":"x"},{"provider":"quark","dirFid":"x"},{"provider":"","dirFid":"y"},{"provider":"quark"},"bad"]}"""
            )
            assertEquals(listOf(PendingCleanup("quark", "x")), store.load())

            file.writeText("not json")
            assertTrue(store.load().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}