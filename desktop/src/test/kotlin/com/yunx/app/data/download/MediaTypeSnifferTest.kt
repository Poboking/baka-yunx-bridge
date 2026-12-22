package com.yunx.app.data.download

import org.junit.Assert.assertEquals
import org.junit.Test

/** 扩展名按文件头纠正的纯逻辑单测（上游 #297）。 */
class MediaTypeSnifferTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private val png = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0)
    private val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0, 0, 0, 0, 0, 0, 0)
    private val webp = bytes(0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0, 0x57, 0x45, 0x42, 0x50)
    private val gif = bytes(0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0, 0, 0, 0, 0, 0)

    @Test
    fun correctsImageExtensionMismatchByMagicBytes() {
        assertEquals("a.png", MediaTypeSniffer.correctImageName(png, "a.jpg"))
        assertEquals("作品_1.webp", MediaTypeSniffer.correctImageName(webp, "作品_1.png"))
        assertEquals("标题/封面_1.png", MediaTypeSniffer.correctImageName(png, "标题/封面_1.jpg"))
    }

    @Test
    fun keepsNameWhenFormatMatchesOrNotAnImage() {
        assertEquals("a.jpg", MediaTypeSniffer.correctImageName(jpeg, "a.jpg"))
        assertEquals("a.jpeg", MediaTypeSniffer.correctImageName(jpeg, "a.jpeg"))
        assertEquals("a.gif", MediaTypeSniffer.correctImageName(gif, "a.gif"))
        assertEquals("song.m4a", MediaTypeSniffer.correctImageName(png, "song.m4a"))
        assertEquals("pack.zip", MediaTypeSniffer.correctImageName(png, "pack.zip"))
        assertEquals("a.jpg", MediaTypeSniffer.correctImageName(bytes(1, 2, 3, 4), "a.jpg"))
        assertEquals("a.jpg", MediaTypeSniffer.correctImageName(null as ByteArray?, "a.jpg"))
    }
}