package com.yunx.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yunx.app.data.download.CloudFailureKind
import com.yunx.app.data.download.CloudIssue
import com.yunx.app.data.download.CloudIssueClassifier
import com.yunx.app.ui.SnackbarController
import com.yunx.app.ui.viewmodel.DownloadViewModel

/** 单个网盘失败弹窗（窗口内覆盖层；不用原生 AlertDialog）。 */
@Composable
fun CloudIssueDialog(issue: CloudIssue?, onDismiss: () -> Unit) {
    var lastIssue by remember { mutableStateOf(issue) }
    if (issue != null) lastIssue = issue
    val shown = issue ?: lastIssue
    FadeAlertDialog(
        visible = issue != null,
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = shown?.title ?: "操作失败",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            shown?.let { current ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = current.message,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (current.detail.isNotBlank() && current.detail != current.message) {
                        Text(
                            text = current.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("知道了") }
        }
    )
}

/**
 * 网盘页 cloudMessage 的统一展示：
 * - 成功/普通信息继续走 Snackbar；
 * - 失败、失效、登录过期、限流等错误用弹窗展示。
 */
@Composable
fun CloudMessageHandler(message: String?, onConsumed: () -> Unit) {
    val issue = remember(message) { CloudIssueClassifier.issueOrNull(message) }
    LaunchedEffect(message) {
        if (message != null && issue == null) {
            SnackbarController.show(message)
            onConsumed()
        }
    }
    CloudIssueDialog(issue = issue, onDismiss = onConsumed)
}

/** 下载页全局网盘失败弹窗：任务失败后无论当前在哪个 Tab 都能看到对应原因。 */
@Composable
fun CloudFailureAlertsDialog(viewModel: DownloadViewModel) {
    val alerts by viewModel.cloudFailureAlerts.collectAsState()
    var lastAlerts by remember { mutableStateOf(alerts) }
    if (alerts.isNotEmpty()) lastAlerts = alerts
    val shown = if (alerts.isNotEmpty()) alerts else lastAlerts
    val first = shown.firstOrNull()

    val title = when {
        shown.isEmpty() || first == null -> "网盘下载失败"
        shown.size == 1 -> first.issue.title
        shown.all { it.issue.kind == first.issue.kind } && first.issue.kind != CloudFailureKind.GENERIC -> first.issue.title
        else -> "多个网盘任务下载失败"
    }
    val message = if (shown.size <= 1) {
        first?.issue?.message ?: "下载失败，请稍后重试。"
    } else {
        val lines = shown.take(5).joinToString("\n") { "${it.fileName}：${it.issue.message}" }
        if (shown.size > 5) "$lines\n另有 ${shown.size - 5} 个任务失败，可在下载列表查看。" else lines
    }
    val detail = if (shown.size == 1) first?.issue?.detail.orEmpty() else ""

    FadeAlertDialog(
        visible = alerts.isNotEmpty(),
        onDismissRequest = { viewModel.dismissCloudFailureAlerts() },
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = message, style = MaterialTheme.typography.bodyMedium)
                if (detail.isNotBlank() && detail != message) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { viewModel.dismissCloudFailureAlerts() }) { Text("知道了") }
        }
    )
}