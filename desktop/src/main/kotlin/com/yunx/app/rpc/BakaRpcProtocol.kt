package com.yunx.app.rpc

import com.yunx.app.util.LogRedactor
import org.json.JSONArray
import org.json.JSONObject

/**
 * Baka Launcher 伴随进程协议 v1（stdio JSON Lines）。
 *
 * 请求：{"id":1,"op":"hello"}
 * 响应：{"id":1,"ok":true,...} / {"id":1,"ok":false,"code":"NETDISK_...","message":"...","detail":"..."}
 *
 * 稳定错误码与主启动器 engine/source/yunx.rs 的契约一致；message 是给玩家看的一句话，
 * detail 只放可脱敏的技术信息，绝不包含 Cookie / token。
 */
internal const val RPC_PROTOCOL_VERSION = 1
internal val RPC_KINDS = listOf("yunx")

/** caps 只列出实际实现了 connect / resolve / direct 的登录型网盘，不虚报上游没有的平台。 */
internal val RPC_CAPS = listOf(
    "quark", "uc", "xunlei", "baidu", "c139", "pan123", "pan115", "guangya", "ilanzou"
)

internal object RpcCodes {
    const val UNSUPPORTED = "NETDISK_UNSUPPORTED"
    const val AUTH_REQUIRED = "NETDISK_AUTH_REQUIRED"
    const val SHARE_EXPIRED = "NETDISK_SHARE_EXPIRED"
    const val RATE_LIMITED = "NETDISK_RATE_LIMITED"
    const val DOWNLOAD_BLOCKED = "NETDISK_DOWNLOAD_BLOCKED"
    const val PARSE_FAILED = "NETDISK_PARSE_FAILED"
    const val SIDECAR_UNAVAILABLE = "NETDISK_SIDECAR_UNAVAILABLE"
    const val SIDECAR_VERSION = "NETDISK_SIDECAR_VERSION"
}

internal class RpcException(
    val code: String,
    override val message: String,
    val detail: String? = null
) : Exception(message)

internal data class RpcRequest(
    val id: Any?,
    val op: String,
    val body: JSONObject
) {
    fun stringOrNull(key: String): String? {
        if (!body.has(key) || body.isNull(key)) return null
        return body.optString(key).trim().takeIf { it.isNotEmpty() }
    }
}

internal object BakaRpcProtocol {

    fun parseRequest(line: String): RpcRequest {
        val json = JSONObject(line)
        val id = if (json.has("id") && !json.isNull("id")) json.get("id") else null
        val op = if (json.has("op") && !json.isNull("op")) json.optString("op", "") else ""
        return RpcRequest(id = id, op = op.trim(), body = json)
    }

    fun ok(id: Any?, fields: JSONObject = JSONObject()): JSONObject {
        val out = JSONObject()
        out.put("id", id ?: JSONObject.NULL)
        out.put("ok", true)
        val keys = fields.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key == "id" || key == "ok") continue
            out.put(key, fields.get(key))
        }
        return out
    }

    fun error(id: Any?, code: String, message: String, detail: String?): JSONObject {
        val out = JSONObject()
        out.put("id", id ?: JSONObject.NULL)
        out.put("ok", false)
        out.put("code", code)
        out.put("message", message)
        if (!detail.isNullOrBlank()) out.put("detail", sanitizeDetail(detail))
        return out
    }

    fun helloFields(version: String): JSONObject = JSONObject()
        .put("v", RPC_PROTOCOL_VERSION)
        .put("kinds", JSONArray(RPC_KINDS))
        .put("caps", JSONArray(RPC_CAPS))
        .put("build", "baka-yunx-bridge/$version")

    /** detail 是技术字段：URL 与 Cookie/token 赋值一律脱敏并截断，防止凭据经协议/IPC 日志外泄。 */
    fun sanitizeDetail(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val redacted = LogRedactor.line(raw)
        return if (redacted.length <= 500) redacted else redacted.take(500) + "…"
    }

    /**
     * 把上游异常映射成主启动器认得的稳定 code。
     * 顺序很重要：先判登录失效，再判分享失效/限流，避免「登录已过期」被当成「分享已过期」。
     */
    fun mapError(throwable: Throwable): RpcException {
        if (throwable is RpcException) return throwable
        val raw = throwable.message?.takeIf { it.isNotBlank() } ?: throwable.javaClass.simpleName
        val lower = raw.lowercase()
        val code = when {
            // 「user is not authorized, hitcode:106」也含 unauthorized，必须先于登录失效判定。
            DOWNLOAD_BLOCKED_HINTS.any { lower.contains(it) } -> RpcCodes.DOWNLOAD_BLOCKED
            AUTH_HINTS.any { lower.contains(it) } -> RpcCodes.AUTH_REQUIRED
            SHARE_EXPIRED_HINTS.any { lower.contains(it) } -> RpcCodes.SHARE_EXPIRED
            RATE_HINTS.any { lower.contains(it) } -> RpcCodes.RATE_LIMITED
            else -> RpcCodes.PARSE_FAILED
        }
        val message = when (code) {
            RpcCodes.DOWNLOAD_BLOCKED -> "网盘账号下载受限，请稍后重试或更换账号"
            RpcCodes.AUTH_REQUIRED -> "请先登录网盘账号"
            RpcCodes.SHARE_EXPIRED -> "分享链接已失效"
            RpcCodes.RATE_LIMITED -> "请求过于频繁，请稍后再试"
            else -> "网盘链接解析失败"
        }
        return RpcException(
            code = code,
            message = message,
            detail = sanitizeDetail("${throwable.javaClass.simpleName}: $raw")
        )
    }

    /**
     * 网盘侧对账号/分享的下载限制，不是链接解析失败也不是登录失效：
     * 百度 PCS 31326 hitcode（账号被限流/风控）、违规操作文案、转存黑名单 9013/9019。
     * 不放裸 errno 编号（如 errno=118），避免和其他网盘的同号错误串味。
     */
    private val DOWNLOAD_BLOCKED_HINTS = listOf(
        "hitcode",
        "user is not authorized",
        "errno=31326",
        "违规操作",
        "black uid",
        "errno=9013",
        "errno=9019"
    )

    private val AUTH_HINTS = listOf(
        "请先登录",
        "需要先登录",
        "未登录",
        "需要登录",
        "登录已过期",
        "重新登录",
        "cookie 校验失败",
        "cookie校验失败",
        "cookie 无效",
        "cookie无效",
        "身份验证失败",
        "errno=-6",
        "unauthorized",
        "invalid cookie",
        "auth required"
    )

    private val SHARE_EXPIRED_HINTS = listOf(
        "分享已失效",
        "分享已过期",
        "分享不存在",
        "链接已失效",
        "链接已过期",
        "已失效",
        "share expired",
        "share not found"
    )

    private val RATE_HINTS = listOf(
        "频繁",
        "限流",
        "too many",
        "rate limit",
        "429",
        "稍后再试"
    )
}
