package com.yunx.app.data.download

import com.yunx.app.data.db.DownloadTaskEntity

/**
 * 下载页列表的扁平化行。
 *
 * 文件夹组的子任务不再塞进同一个卡片 Column（展开时会一次性组合全部子项，
 * 上千文件时直接卡死），而是展开成独立的 LazyColumn item，由 LazyColumn
 * 按可视区域逐个组合/回收。
 */
internal sealed interface DownloadListRow {
    val key: String

    data class RootTask(val task: DownloadTaskEntity) : DownloadListRow {
        override val key: String get() = "root_${task.id}"
    }

    data class FolderHeader(
        val groupId: String,
        val folder: String,
        val saveRoot: String,
        val tasks: List<DownloadTaskEntity>,
        val expanded: Boolean
    ) : DownloadListRow {
        override val key: String get() = "folder_$groupId"
    }

    data class FolderChild(
        val groupId: String,
        val task: DownloadTaskEntity,
        /** 组内第一个子项：负责补卡片顶部的内边距 */
        val first: Boolean,
        /** 组内最后一个子项：负责圆角收尾和组间距 */
        val last: Boolean
    ) : DownloadListRow {
        override val key: String get() = "child_${groupId}_${task.id}"
    }
}

/**
 * 下载页列表数据准备：根任务 + 文件夹分组（表头，展开时再追加每个子任务）。
 *
 * 纯函数、不依赖 Compose，供 UI 在 `remember(tasks, ...)` 中缓存调用；
 * 进度统计（stats）高频刷新时不会重复分组排序。
 */
internal object DownloadListLayout {

    fun groupId(normalizedRoot: String, folder: String): String = "$normalizedRoot\u0000$folder"

    fun rows(
        tasks: List<DownloadTaskEntity>,
        globalSaveRoot: String?,
        collapsedGroupIds: Set<String>
    ): List<DownloadListRow> {
        // 单文件与文件夹组混排，统一按创建时间倒序（上游 #297）：
        // 以前组永远排在所有单文件之后，批量下载刚建完就沉到底部，像没加进来。
        // 失败项置顶是桌面既有行为，作为第一排序键保留。
        data class Entry(
            val failedRank: Int,
            val sortTime: Long,
            val key: String,
            val rows: List<DownloadListRow>
        )

        val entries = ArrayList<Entry>()

        // 根目录任务（无相对路径）
        tasks.filter { !it.fileName.contains('/') }
            .forEach { task ->
                entries += Entry(
                    failedRank = if (task.status == DownloadTaskEntity.STATUS_FAILED) 0 else 1,
                    sortTime = task.createTime,
                    key = "root_${task.id}",
                    rows = listOf(DownloadListRow.RootTask(task))
                )
            }

        // 文件夹下载任务：按「保存根目录 + 顶级目录」分组
        tasks.filter { it.fileName.contains('/') }
            .groupBy { DownloadGrouping.groupKey(it, globalSaveRoot) }
            .forEach { (groupKey, groupTasks) ->
                val (root, folder) = groupKey
                val gid = groupId(root, folder)
                val expanded = gid !in collapsedGroupIds
                val groupRows = ArrayList<DownloadListRow>(1 + if (expanded) groupTasks.size else 0)
                groupRows += DownloadListRow.FolderHeader(
                    groupId = gid,
                    folder = folder,
                    saveRoot = DownloadGrouping.folderSaveRoot(groupTasks.first(), globalSaveRoot),
                    tasks = groupTasks,
                    expanded = expanded
                )
                if (expanded) {
                    // 子任务同样失败置顶（其余保持原有顺序）
                    val ordered = groupTasks.sortedBy {
                        if (it.status == DownloadTaskEntity.STATUS_FAILED) 0 else 1
                    }
                    ordered.forEachIndexed { index, task ->
                        groupRows += DownloadListRow.FolderChild(
                            groupId = gid,
                            task = task,
                            first = index == 0,
                            last = index == ordered.lastIndex
                        )
                    }
                }
                entries += Entry(
                    failedRank = if (groupTasks.any { it.status == DownloadTaskEntity.STATUS_FAILED }) 0 else 1,
                    sortTime = groupTasks.maxOf { it.createTime },
                    key = "folder_$gid",
                    rows = groupRows
                )
            }

        return entries
            .sortedWith(
                compareBy<Entry> { it.failedRank }
                    .thenByDescending { it.sortTime }
                    .thenBy { it.key }
            )
            .flatMap { it.rows }
    }
}
