package com.yunx.app.data.download

/** 网盘失败的玩家可读分类。分类只影响提示文案，不改变下载策略。 */
enum class CloudFailureKind {
    RESOURCE_GONE,
    LINK_EXPIRED,
    SHARE_CANCELLED,
    EXTRACT_CODE,
    LOGIN_REQUIRED,
    LOGIN_EXPIRED,
    RATE_LIMITED,
    NETWORK,
    STORAGE,
    PARTIAL,
    GENERIC
}

data class CloudIssue(
    val kind: CloudFailureKind,
    val title: String,
    val message: String,
    val detail: String = ""
)

/** 网盘直链已确定失效/受限时抛出：任务直接失败，不再对确定无效的链接做整轮重试。 */
class CloudAccessException(val issue: CloudIssue) : IllegalStateException(issue.message)

/** 下载页待弹窗展示的网盘失败任务。 */
data class CloudDownloadAlert(
    val taskId: Long,
    val fileName: String,
    val platform: String,
    val issue: CloudIssue,
    val shareUrl: String = ""
)

object CloudIssueClassifier {

    private val loginWords = listOf(
        "请先登录", "需要登录", "未登录", "请重新登录", "登录已过期", "登录过期",
        "登录态无效", "登录态失效", "登录态已失效", "登录已失效", "登录态过期",
        "登录状态已失效", "登录状态无效", "登录信息已失效",
        "cookie已失效", "cookie 已失效", "账号被下线", "授权已过期",
        "unauthorized", "not login", "token expired", "invalid token"
    )
    private val extractWords = listOf(
        "提取码", "密码错误", "分享密钥", "pass code", "passcode", "errno=-12"
    )
    private val cancelledShareWords = listOf(
        "取消分享", "分享已取消", "分享被取消", "分享已失效", "分享不存在", "分享链接不存在",
        "分享链接无效", "分享已过期", "分享过期", "分享已被删除", "分享文件已被取消",
        "share not found", "share expired", "share cancelled", "link not found"
    )
    private val resourceGoneWords = listOf(
        "文件不存在", "不存在或已被删除", "已被删除", "文件已删除", "文件被删除",
        "资源已失效", "资源不存在", "资源失效", "文件已失效", "文件失效", "链接已失效",
        "链接失效", "链接已过期", "分享链接已失效", "31066", "该文件不存在", "文件不存在或已被删除"
    )
    private val linkExpiredWords = listOf(
        "直链已过期", "直链失效", "直链已失效", "下载地址已失效", "下载地址失效",
        "下载地址暂时不可用", "下载链接已失效", "下载链接失效", "下载链接已过期",
        "签名已过期", "sign error", "signerror", "验证已过期", "下载验证已过期",
        "返回 html", "http 403", "http 404", "http 410", "errno=403"
    )
    private val rateLimitWords = listOf(
        "限流", "过于频繁", "请求频繁", "请求过多", "操作频繁", "风控", "账号异常",
        "安全验证", "访问验证", "人机验证", "验证未通过", "需要验证", "验证码",
        "captcha", "too many requests", "rate limit", "http 429", "errno=429",
        "31326", "errno=8888", "error_code=8888"
    )
    private val storageWords = listOf(
        "空间不足", "磁盘空间", "存储权限", "无法保存", "保存到下载目录失败",
        "无法创建目录", "磁盘已满"
    )
    private val networkWords = listOf(
        "timeout", "timed out", "超时", "连接失败", "无法连接", "连接被重置",
        "failed to connect", "connection reset", "unknownhost", "unable to resolve",
        "broken pipe", "socket", "network is unreachable", "服务暂时不可用",
        "服务响应异常", "http 500", "http 502", "http 503", "http 504"
    )
    private val technicalHtmlWords = listOf(
        "返回 html", "text/html"
    )

    fun classify(message: String?, platform: String = ""): CloudIssue {
        val raw = message?.trim().orEmpty()
        val lower = raw.lowercase()

        // 批量合并消息优先保留原始组合信息，但单项原因仍可识别分类。
        val batchPartial = raw.contains("个失败") && raw.startsWith("已加入")
        if (batchPartial && !raw.contains("下载失败")) {
            return CloudIssue(CloudFailureKind.PARTIAL, "部分文件下载失败", raw)
        }

        fun make(
            kind: CloudFailureKind,
            title: String,
            canonical: String
        ): CloudIssue {
            val readable = raw.takeIf { isPlayerReadable(it) && !batchPartial }
            return if (readable != null) {
                CloudIssue(kind, title, readable, "")
            } else {
                val detail = raw.takeIf {
                    it.isNotBlank() && it != canonical && it.length <= 200
                }.orEmpty()
                CloudIssue(kind, title, canonical, detail)
            }
        }

        // 1. 登录态
        if (lower.containsAny(loginWords) || raw.startsWith("请先登录")) {
            val needLogin = raw.startsWith("请先登录") || raw.contains("需要登录")
            return make(
                if (needLogin) CloudFailureKind.LOGIN_REQUIRED else CloudFailureKind.LOGIN_EXPIRED,
                if (needLogin) "需要登录" else "登录已过期",
                if (needLogin) "请先登录后再试。" else "登录状态已失效，请重新登录。"
            )
        }
        // 2. 提取码
        if (lower.containsAny(extractWords)) {
            return make(CloudFailureKind.EXTRACT_CODE, "提取码错误", "提取码错误，请检查后重新解析。")
        }
        // 3. 分享被取消/过期/不存在
        if (lower.containsAny(cancelledShareWords)) {
            return make(CloudFailureKind.SHARE_CANCELLED, "分享已失效", "分享链接已失效或被取消，请重新获取分享链接。")
        }
        // 4. 资源被删除/文件失效
        if (lower.containsAny(resourceGoneWords)) {
            return make(CloudFailureKind.RESOURCE_GONE, "资源已失效", "文件不存在或已被删除，请重新获取资源。")
        }
        // 5. 直链过期/签名错误
        if (lower.containsAny(linkExpiredWords) ||
            lower.containsAny(technicalHtmlWords) ||
            raw.startsWith("下载失败：链接已失效")
        ) {
            return make(CloudFailureKind.LINK_EXPIRED, "下载直链已失效", "下载直链已失效，请重新获取下载链接。")
        }
        // 6. 风控/限流
        if (lower.containsAny(rateLimitWords)) {
            return make(CloudFailureKind.RATE_LIMITED, "请求受限", "网盘触发限流或安全验证，请稍后再试。")
        }
        // 7. 本地存储
        if (lower.containsAny(storageWords)) {
            return make(CloudFailureKind.STORAGE, "无法保存文件", "本地磁盘空间不足或没有写入权限。")
        }
        // 8. 网络/服务端临时错误
        if (lower.containsAny(networkWords)) {
            return make(CloudFailureKind.NETWORK, "网络异常", "网络异常或网盘服务暂时不可用，请稍后重试。")
        }
        // 9. 全部失败且带原因：沿用下面的兜底/原因分类。
        // 10. 兜底：能识别为玩家可读的中文错误原文就直接展示，否则给统一提示。
        if (Regex("""^\d+ 个文件下载失败[：:]""").containsMatchIn(raw)) {
            return CloudIssue(CloudFailureKind.PARTIAL, "批量下载失败", raw)
        }
        val derivedTitle = Regex("""^([\u4e00-\u9fa5A-Za-z0-9（）()]{2,10}?失败)""")
            .find(raw)?.groupValues?.get(1)
        if (isPlayerReadable(raw)) {
            return CloudIssue(
                CloudFailureKind.GENERIC,
                derivedTitle ?: "下载失败",
                if (raw == derivedTitle) "请稍后重试。" else raw
            )
        }
        return if (derivedTitle != null && raw.length <= 160) {
            CloudIssue(
                CloudFailureKind.GENERIC,
                derivedTitle,
                "请稍后重试。",
                if (raw == derivedTitle) "" else raw
            )
        } else {
            CloudIssue(
                CloudFailureKind.GENERIC,
                "下载失败",
                "下载失败，请稍后重试。",
                raw.takeIf { it.isNotBlank() && it.length <= 200 }.orEmpty()
            )
        }
    }

    private fun isPlayerReadable(raw: String): Boolean {
        if (raw.isBlank() || raw.length > 160) return false
        if (raw.none { it.code in 0x4E00..0x9FFF }) return false
        if (Regex("""HTTP\s*\d{3}""", RegexOption.IGNORE_CASE).containsMatchIn(raw)) return false
        if (Regex("""errno\s*=|error_code\s*=""", RegexOption.IGNORE_CASE).containsMatchIn(raw)) return false
        if (raw.contains("Exception") || raw.contains("text/html", ignoreCase = true)) return false
        return raw != "下载失败"
    }

    /** 响应状态码 → 网盘失败分类（仅用于 4xx 这类确定性错误）。 */
    fun fromHttp(code: Int, html: Boolean = false): CloudIssue {
        if (html) {
            return CloudIssue(CloudFailureKind.LINK_EXPIRED, "下载直链已失效", "下载直链已失效或需要重新获取。")
        }
        return when (code) {
            401 -> CloudIssue(
                CloudFailureKind.LOGIN_EXPIRED, "登录已过期", "登录状态已失效，请重新登录。",
                "HTTP 401"
            )
            403 -> CloudIssue(
                CloudFailureKind.LINK_EXPIRED, "下载直链已失效", "下载直链已失效或无访问权限，请重新获取下载链接。",
                "HTTP 403"
            )
            404, 410 -> CloudIssue(
                CloudFailureKind.RESOURCE_GONE, "资源已失效", "文件不存在或已被删除，请重新获取资源。",
                "HTTP $code"
            )
            429 -> CloudIssue(
                CloudFailureKind.RATE_LIMITED, "请求受限", "网盘触发限流或安全验证，请稍后再试。",
                "HTTP 429"
            )
            else -> CloudIssue(
                CloudFailureKind.GENERIC, "下载失败", "下载失败，请稍后重试。",
                "HTTP $code"
            )
        }
    }

    /** 是否值得用弹窗提示（普通成功提示仍走 Snackbar）。 */
    fun issueOrNull(message: String?): CloudIssue? {
        val raw = message?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (raw.startsWith("已中断")) return null
        if (raw.endsWith("为空") || raw.contains("文件夹为空")) return null
        if (raw.startsWith("已加入") && !raw.contains("个失败")) return null
        val failureSignals = listOf(
            "失败", "错误", "失效", "过期", "不存在", "取消分享", "分享已取消",
            "不可用", "频繁", "限流", "风控", "验证", "请先登录", "未登录", "登录态",
            "登录已过期", "空间不足", "权限不足", "无权限", "异常", "超时", "无法",
            "被删除", "已被删除", "缺少", "未返回"
        )
        val lower = raw.lowercase()
        if (!lower.containsAny(failureSignals)) return null
        return classify(raw)
    }

    private fun String.containsAny(words: List<String>): Boolean = words.any { contains(it) }
}

/** 批量加入下载任务后的统一提示；失败时把首个真实原因带出来，供弹窗定位。 */
fun cloudBatchMessage(okCount: Int, failCount: Int, firstError: String?): String {
    if (failCount <= 0) return "已加入 $okCount 个下载任务"
    val reason = CloudIssueClassifier.classify(firstError).message
    return if (okCount == 0) {
        "$failCount 个文件下载失败：$reason"
    } else {
        "已加入 $okCount 个下载任务，$failCount 个失败：$reason"
    }
}