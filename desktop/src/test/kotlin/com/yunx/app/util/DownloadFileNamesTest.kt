package com.yunx.app.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 文件名归一化单测（上游 #228 / issue #215）。
 * 断言重点是「只修该修的」——归一化跑在每次下载任务入口，误伤正常文件名代价更大。
 */
class DownloadFileNamesTest {

    @Test
    fun `apk 的冲突序号挪回扩展名前面`() {
        assertEquals("x (1).apk", DownloadFileNames.normalize("x.apk (1)"))
        assertEquals("x (2).apk", DownloadFileNames.normalize("x.apk(2)"))
        assertEquals("x (1).apk", DownloadFileNames.normalize("x.apk（1）"))
        assertEquals("报告 (1).apk", DownloadFileNames.normalize("  报告.apk (1)  "))
    }

    @Test
    fun `文本类扩展名后面的兜底 txt 去掉`() {
        assertEquals("README.md", DownloadFileNames.normalize("README.md.txt"))
        assertEquals("x.MD", DownloadFileNames.normalize("x.MD.txt"))
        assertEquals("app.log", DownloadFileNames.normalize("app.log.txt"))
        assertEquals("data.json", DownloadFileNames.normalize("data.json.txt"))
    }

    @Test
    fun `非文本类扩展名后面的 txt 保留`() {
        assertEquals("x.zip.txt", DownloadFileNames.normalize("x.zip.txt"))
        assertEquals("x.exe.txt", DownloadFileNames.normalize("x.exe.txt"))
        assertEquals("x.tar.txt", DownloadFileNames.normalize("x.tar.txt"))
    }

    @Test
    fun `正常名字一律原样返回`() {
        assertEquals("x.apk", DownloadFileNames.normalize("x.apk"))
        assertEquals("x.tar.gz", DownloadFileNames.normalize("x.tar.gz"))
        assertEquals("没有扩展名", DownloadFileNames.normalize("没有扩展名"))
        assertEquals("photo (3).jpg", DownloadFileNames.normalize("photo (3).jpg"))
        assertEquals("下载 (1)", DownloadFileNames.normalize("下载 (1)"))
        assertEquals("x.txt", DownloadFileNames.normalize("x.txt"))
    }

    @Test
    fun `只剩畸形名字时不做二次变形`() {
        assertEquals("x.apk (1) (2)", DownloadFileNames.normalize("x.apk (1) (2)"))
        assertEquals("会议记录 (2026).md", DownloadFileNames.normalize("会议记录 (2026).md"))
        assertEquals("x (1).md", DownloadFileNames.normalize("x.md (1)"))
        assertEquals("x.md (1).txt", DownloadFileNames.normalize("x.md (1).txt"))
    }
}