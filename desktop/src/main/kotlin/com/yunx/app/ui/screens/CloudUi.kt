package com.yunx.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yunx.app.data.download.CloudIssueClassifier
import com.yunx.app.ui.components.FadeAlertDialog

/** 云盘页全屏加载态：除转圈外给出明确状态文案。 */
@Composable
internal fun CloudListLoading(label: String = "正在加载目录…") {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 云盘页加载失败：把底层异常翻译成玩家可读的标题与说明，并提供返回/重试。 */
@Composable
internal fun CloudListError(
    message: String,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    backLabel: String = "返回"
) {
    val issue = remember(message) { CloudIssueClassifier.classify(message) }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = issue.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = issue.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onBack) { Text(backLabel) }
                TextButton(onClick = onRetry) { Text("重试") }
            }
        }
    }
}

/** 目录选择类弹窗（移动/转存）内的紧凑加载态。 */
@Composable
internal fun CloudPickerLoading(label: String = "正在加载目录…") {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 目录选择类弹窗内的加载失败态：可读原因 + 重试，不让用户只能关闭弹窗。 */
@Composable
internal fun CloudPickerError(message: String, onRetry: () -> Unit) {
    val issue = remember(message) { CloudIssueClassifier.classify(message) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = issue.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = issue.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onRetry) { Text("重试") }
        }
    }
}

/** 刷新按钮：刷新中显示进度并禁用重复点击，避免把旧列表刷没或叠加请求。 */
@Composable
internal fun CloudRefreshButton(refreshing: Boolean, onRefresh: () -> Unit) {
    IconButton(onClick = onRefresh, enabled = !refreshing) {
        if (refreshing) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .semantics { contentDescription = "正在刷新" },
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        } else {
            Icon(imageVector = Icons.Outlined.Refresh, contentDescription = "刷新")
        }
    }
}

/**
 * 操作进行中弹窗：仅当存在可中断的批量/文件夹下载进度时才显示「停止」，
 * 其它请求不提供点了也没用的假取消按钮。
 */
@Composable
internal fun CloudOperationDialog(
    operating: Boolean,
    progress: String?,
    onCancel: () -> Unit,
    title: String = "处理中",
    stoppable: Boolean = progress != null
) {
    val cancellable = stoppable && progress != null
    var stopping by remember(operating) { mutableStateOf(false) }
    FadeAlertDialog(
        visible = operating,
        onDismissRequest = {},
        title = { Text(title) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = progress ?: "正在处理，请稍候…",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        },
        confirmButton = {},
        dismissButton = if (cancellable) {
            {
                TextButton(
                    onClick = {
                        stopping = true
                        onCancel()
                    },
                    enabled = !stopping
                ) {
                    Text(
                        text = if (stopping) "正在停止…" else "停止",
                        color = if (stopping) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                }
            }
        } else {
            null
        }
    )
}

/** 删除前二次确认：统一弹窗样式与后果说明；按钮语义明确（取消 / 删除）。 */
@Composable
internal fun CloudDeleteConfirmDialog(
    visible: Boolean,
    targetLabel: String,
    consequence: String = "删除后将移入回收站。",
    confirmEnabled: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    FadeAlertDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = { Text("删除文件") },
        text = { Text("确定要删除${targetLabel}吗？$consequence") },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = confirmEnabled) {
                Text("删除", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}