package com.yunx.app.rpc

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.foundation.layout.fillMaxSize
import com.yunx.app.ui.GlobalSnackbarHost
import com.yunx.app.ui.SnackbarController
import com.yunx.app.ui.jcef.JcefHolder
import com.yunx.app.ui.login.BaiduLoginScreen
import com.yunx.app.ui.login.C139LoginScreen
import com.yunx.app.ui.login.GuangYaLoginScreen
import com.yunx.app.ui.login.ILanzouLoginScreen
import com.yunx.app.ui.login.Pan115LoginScreen
import com.yunx.app.ui.login.Pan123LoginScreen
import com.yunx.app.ui.login.QuarkLoginScreen
import com.yunx.app.ui.login.UCLoginScreen
import com.yunx.app.ui.login.XunleiLoginScreen
import com.yunx.app.ui.login.XunleiVerifyWebViewScreen
import com.yunx.app.ui.login.XunleiWebLoginScreen
import com.yunx.app.ui.theme.ComposeEmptyActivityTheme
import com.yunx.app.ui.viewmodel.BaiduAccountViewModel
import com.yunx.app.ui.viewmodel.C139AccountViewModel
import com.yunx.app.ui.viewmodel.GuangYaAccountViewModel
import com.yunx.app.ui.viewmodel.ILanzouAccountViewModel
import com.yunx.app.ui.viewmodel.Pan115AccountViewModel
import com.yunx.app.ui.viewmodel.Pan123AccountViewModel
import com.yunx.app.ui.viewmodel.QuarkAccountViewModel
import com.yunx.app.ui.viewmodel.UCAccountViewModel
import com.yunx.app.ui.viewmodel.XunleiAccountViewModel
import com.yunx.app.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JFrame
import javax.swing.SwingUtilities

/**
 * `--baka-rpc` 模式下的登录窗口：复用上游各网盘自带的 Compose 登录页（JCEF 登录面板 + 加密落库），
 * 但不启动主界面、不注册托盘、不产生任何 stdout 输出。
 *
 * 用 Swing `JFrame` + `ComposePanel` 而不是 `application {}`：一个伴随进程可能被多次调用 `connect`，
 * `application` 生命周期只适合单次运行。
 */
internal object BakaRpcLogin {

    private const val JCEF_WARMUP_MS = 20_000L
    private val JCEF_LOGIN_PROVIDERS = setOf("quark", "uc", "baidu", "c139", "pan115")

    suspend fun show(provider: String, service: BakaRpcService, timeoutMs: Long): Boolean {
        // 夸克 / UC / 百度优先走内嵌 Chromium 登录；等它就绪后再开窗，避免先闪一下粘贴 Cookie 教程。
        // 初始化失败或超时也继续打开，由上游登录页自动落到粘贴 Cookie 兜底。
        if (provider in JCEF_LOGIN_PROVIDERS) {
            JcefHolder.initInBackground()
            val deadline = System.nanoTime() + JCEF_WARMUP_MS * 1_000_000L
            while (!JcefHolder.isAvailable() && JcefHolder.initFailure == null && System.nanoTime() < deadline) {
                delay(200)
            }
        }

        val result = CompletableDeferred<Boolean>()
        val finished = AtomicBoolean(false)
        var frameRef: JFrame? = null

        fun finish(ok: Boolean) {
            if (finished.compareAndSet(false, true)) {
                result.complete(ok)
                val frame = frameRef
                if (frame != null) {
                    SwingUtilities.invokeLater { runCatching { frame.dispose() } }
                }
            }
        }

        SwingUtilities.invokeLater {
            try {
                val frame = JFrame(windowTitle(provider))
                frameRef = frame
                frame.defaultCloseOperation = JFrame.DO_NOTHING_ON_CLOSE
                frame.addWindowListener(object : WindowAdapter() {
                    override fun windowClosing(e: WindowEvent?) = finish(false)
                })
                val panel = ComposePanel()
                panel.setContent {
                    ComposeEmptyActivityTheme {
                        Box(modifier = Modifier.fillMaxSize()) {
                            LoginContent(
                                provider = provider,
                                service = service,
                                onBack = { finish(false) },
                                onSaved = { finish(true) }
                            )
                            GlobalSnackbarHost()
                        }
                    }
                }
                frame.contentPane.add(panel)
                frame.setSize(1050, 780)
                frame.setLocationRelativeTo(null)
                frame.isVisible = true
                frame.toFront()
                frame.requestFocus()
            } catch (t: Throwable) {
                runCatching { Log.e("BakaRpc", "打开登录窗口失败: ${t.javaClass.name}") }
                finish(false)
            }
        }

        val ok = try {
            withTimeoutOrNull(timeoutMs) { result.await() } ?: false
        } finally {
            // 超时、协程被取消（宿主关闭 stdin）或异常都必须把窗口关掉，不能让登录窗留在桌面上。
            finish(false)
            // 等待 EDT 处理完窗口释放，避免下一个请求进来时还残留旧窗口；取消路径也要等完。
            runCatching { withContext(NonCancellable + Dispatchers.Main) { delay(50) } }
        }
        return ok
    }

    private fun windowTitle(provider: String): String = when (provider) {
        "quark" -> "云析 - 夸克网盘登录"
        "uc" -> "云析 - UC 网盘登录"
        "baidu" -> "云析 - 百度网盘登录"
        "pan123" -> "云析 - 123 云盘登录"
        "xunlei" -> "云析 - 迅雷网盘登录"
        "c139" -> "云析 - 139 云盘登录"
        "pan115" -> "云析 - 115 网盘登录"
        "guangya" -> "云析 - 光鸭云盘登录"
        "ilanzou" -> "云析 - 蓝奏云优享版登录"
        else -> "云析 - 网盘登录"
    }

    @Composable
    private fun LoginContent(
        provider: String,
        service: BakaRpcService,
        onBack: () -> Unit,
        onSaved: () -> Unit
    ) {
        when (provider) {
            "quark" -> {
                val vm = remember { QuarkAccountViewModel(service.quarkAccountRepository) }
                QuarkLoginScreen(viewModel = vm, onBack = onBack, onSaved = onSaved)
            }

            "uc" -> {
                val vm = remember { UCAccountViewModel(service.ucAccountRepository) }
                UCLoginScreen(viewModel = vm, onBack = onBack, onSaved = onSaved)
            }

            "baidu" -> {
                val vm = remember { BaiduAccountViewModel(service.baiduAccountRepository) }
                BaiduLoginScreen(viewModel = vm, onBack = onBack, onSaved = onSaved)
            }

            "pan123" -> {
                val vm = remember { Pan123AccountViewModel(service.pan123AccountRepository) }
                Pan123LoginScreen(viewModel = vm, onBack = onBack, onSaved = onSaved)
            }

            "xunlei" -> {
                val vm = remember { XunleiAccountViewModel(service.xunleiAccountRepository) }
                var mode by remember { mutableStateOf("normal") }
                var verifyUrl by remember { mutableStateOf("") }
                var verifyDeviceId by remember { mutableStateOf("") }
                when (mode) {
                    "web" -> XunleiWebLoginScreen(
                        viewModel = vm,
                        onBack = { mode = "normal" },
                        onSaved = onSaved
                    )

                    "verify" -> XunleiVerifyWebViewScreen(
                        verifyUrl = verifyUrl,
                        deviceId = verifyDeviceId,
                        onResult = { success, _ ->
                            mode = "normal"
                            if (success) {
                                SnackbarController.show("验证完成，正在自动登录…")
                                vm.retryLoginAfterVerify()
                            } else {
                                SnackbarController.show("验证未完成，请重试")
                            }
                        },
                        onBack = { mode = "normal" }
                    )

                    else -> XunleiLoginScreen(
                        viewModel = vm,
                        onBack = onBack,
                        onSaved = onSaved,
                        onVerify = { url, deviceId ->
                            verifyUrl = url
                            verifyDeviceId = deviceId
                            mode = "verify"
                        },
                        onWebLogin = { mode = "web" }
                    )
                }
            }

            "c139" -> {
                val vm = remember { C139AccountViewModel(service.c139AccountRepository) }
                C139LoginScreen(viewModel = vm, onBack = onBack, onSaved = onSaved)
            }

            "pan115" -> {
                val vm = remember { Pan115AccountViewModel(service.pan115AccountRepository) }
                Pan115LoginScreen(viewModel = vm, onBack = onBack, onSaved = onSaved)
            }

            "guangya" -> {
                val vm = remember { GuangYaAccountViewModel(service.guangyaAccountRepository) }
                GuangYaLoginScreen(viewModel = vm, onBack = onBack, onSaved = onSaved)
            }

            "ilanzou" -> {
                val vm = remember { ILanzouAccountViewModel(service.ilanzouAccountRepository) }
                ILanzouLoginScreen(viewModel = vm, onBack = onBack, onSaved = onSaved)
            }
        }
    }
}
