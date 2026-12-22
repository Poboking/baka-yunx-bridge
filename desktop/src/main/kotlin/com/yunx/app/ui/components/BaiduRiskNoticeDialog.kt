package com.yunx.app.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.font.FontWeight
import com.yunx.app.ui.viewmodel.DownloadViewModel

/** 首次下载百度网盘资源时的风控提示（仅首次弹出）。 */
@Composable
fun BaiduRiskNoticeDialog(viewModel: DownloadViewModel) {
    val visible by viewModel.baiduRiskNoticeVisible.collectAsState()
    FadeAlertDialog(
        visible = visible,
        onDismissRequest = viewModel::dismissBaiduRiskNotice,
        title = {
            Text(
                text = "下载提示",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Text(
                text = "使用百度网盘下载可能触发账号风控或临时限流。云析已强制单线程串行下载，请避免短时间频繁操作；如遇访问受限，请稍后再试。",
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            TextButton(onClick = viewModel::dismissBaiduRiskNotice) { Text("知道了") }
        }
    )
}