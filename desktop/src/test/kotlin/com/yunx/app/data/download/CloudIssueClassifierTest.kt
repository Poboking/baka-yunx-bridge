package com.yunx.app.data.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudIssueClassifierTest {

    @Test
    fun `http status maps to player facing cloud failure`() {
        assertEquals(CloudFailureKind.LINK_EXPIRED, CloudIssueClassifier.fromHttp(403).kind)
        assertEquals(CloudFailureKind.RESOURCE_GONE, CloudIssueClassifier.fromHttp(404).kind)
        assertEquals(CloudFailureKind.RESOURCE_GONE, CloudIssueClassifier.fromHttp(410).kind)
        assertEquals(CloudFailureKind.LOGIN_EXPIRED, CloudIssueClassifier.fromHttp(401).kind)
        assertEquals(CloudFailureKind.RATE_LIMITED, CloudIssueClassifier.fromHttp(429).kind)
        assertEquals(CloudFailureKind.LINK_EXPIRED, CloudIssueClassifier.fromHttp(200, html = true).kind)
    }

    @Test
    fun `share gone and login errors are classified from api messages`() {
        assertEquals(CloudFailureKind.SHARE_CANCELLED, CloudIssueClassifier.classify("分享链接不存在或已被删除").kind)
        assertEquals(CloudFailureKind.LOGIN_EXPIRED, CloudIssueClassifier.classify("夸克登录态已失效，请重新登录").kind)
        assertEquals(CloudFailureKind.EXTRACT_CODE, CloudIssueClassifier.classify("提取码错误").kind)
        assertEquals(CloudFailureKind.RESOURCE_GONE, CloudIssueClassifier.classify("文件不存在或已被删除").kind)
    }

    @Test
    fun `batch failures keep first reason and trigger dialog only for errors`() {
        val message = cloudBatchMessage(2, 1, "分享链接不存在或已被删除")
        assertTrue(message.contains("1 个失败"))
        assertTrue(message.contains("分享链接不存在或已被删除"))
        assertNotNull(CloudIssueClassifier.issueOrNull(message))
        assertNull(CloudIssueClassifier.issueOrNull(cloudBatchMessage(3, 0, null)))
        assertNull(CloudIssueClassifier.issueOrNull("已中断批量下载"))
    }
}