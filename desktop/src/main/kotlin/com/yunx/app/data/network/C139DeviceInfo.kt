package com.yunx.app.data.network

import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.util.Locale
import java.util.UUID
import java.util.prefs.Preferences

/**
 * 139 个人云盘口令 XML 接口使用的运行时设备信息（桌面移植，对应上游 #231）。
 *
 * 不要在常量里写死厂商、型号、分辨率或设备 ID：这些字段从当前运行环境读取；
 * 设备 ID 使用本应用安装时随机生成并持久化的值，不读取任何硬件标识。
 * 该动态生成只用于口令 XML 请求；普通分享/个人盘固定设备头保持原样。
 */
data class C139DeviceInfo(
    val appVersion: String,
    val manufacturer: String,
    val model: String,
    val deviceId: String,
    val osVersion: String,
    val screen: String,
    val language: String,
    val channel: String,
    val mmSource: String
) {
    /** 口令 XML 接口的 `x-DeviceInfo` / `x-yun-client-info` 共用的 App 格式。 */
    fun appDeviceInfo(): String =
        "1|127.0.0.1|1|$appVersion|$manufacturer|$model|$deviceId|" +
            "02-00-00-00-00-00|android $osVersion|$screen|$language||||$mmSource|0|"

    /** 口令 XML 接口的 `x-yun-user-agent`。 */
    fun appUserAgent(): String = "android|$model|android $osVersion|mCloud$appVersion-$mmSource"

    companion object {
        private const val KEY_DEVICE_ID = "installation_id"
        private const val FALLBACK_ID = "00000000000000000000000000000000"

        private val prefs: Preferences = Preferences.userRoot().node("yunx/c139_device")

        @Volatile
        private var cached: C139DeviceInfo? = null

        /** 从当前系统环境与本地安装 ID 生成请求头信息（首次调用后缓存）。 */
        fun fromSystem(): C139DeviceInfo = cached ?: synchronized(this) {
            cached ?: C139DeviceInfo(
                appVersion = C139Constants.SHARE_CODE_APP_VERSION,
                manufacturer = sanitizeField(System.getProperty("os.name").orEmpty().ifBlank { "Desktop" }),
                model = sanitizeField(System.getProperty("os.arch").orEmpty().ifBlank { "Desktop Device" }),
                deviceId = installationId(),
                osVersion = sanitizeField(System.getProperty("os.version").orEmpty().ifBlank { "Unknown" }),
                screen = screenSize(),
                language = sanitizeField(Locale.getDefault().language.ifBlank { "zh" }),
                channel = C139Constants.SHARE_CODE_APP_CHANNEL,
                mmSource = C139Constants.SHARE_CODE_MM_SOURCE
            ).also { cached = it }
        }

        /** 仅供未初始化环境/测试路径；不会读取或伪造真实硬件信息。 */
        fun fallback(): C139DeviceInfo = C139DeviceInfo(
            appVersion = C139Constants.SHARE_CODE_APP_VERSION,
            manufacturer = "Android",
            model = "Android Device",
            deviceId = FALLBACK_ID,
            osVersion = "Unknown",
            screen = "0X0",
            language = "zh",
            channel = C139Constants.SHARE_CODE_APP_CHANNEL,
            mmSource = C139Constants.SHARE_CODE_MM_SOURCE
        )

        private fun installationId(): String = synchronized(this) {
            val saved = runCatching { prefs.get(KEY_DEVICE_ID, null) }.getOrNull()
                ?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
            if (saved != null) return saved
            val value = UUID.randomUUID().toString().replace("-", "")
            runCatching { prefs.put(KEY_DEVICE_ID, value) }
            value
        }

        private fun screenSize(): String = runCatching {
            if (GraphicsEnvironment.isHeadless()) return@runCatching "0X0"
            val size = Toolkit.getDefaultToolkit().screenSize
            "${size.width}X${size.height}"
        }.getOrDefault("0X0")

        private fun sanitizeField(value: String): String =
            value.replace('|', ' ').replace('\n', ' ').replace('\r', ' ').trim()
    }
}