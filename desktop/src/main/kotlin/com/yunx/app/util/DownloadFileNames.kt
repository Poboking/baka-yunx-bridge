package com.yunx.app.util

/**
 * 下载文件名的归一化（纯函数，可单测；上游 #228 / issue #215）。
 *
 * 文件名不是我们起的：它来自服务端 `Content-Disposition`、引擎落盘名，或某条链路的 MIME 兜底。
 * 这里只修**已经被搞坏**的两种形态，别的一概原样返回：
 *
 * ① 同名冲突后缀被顶到扩展名后面：`x.apk (1)` → `x (1).apk`。
 * ② MIME 兜底扩展名叠在真扩展名后面：`x.md.txt` → `x.md`（只对文本类内层扩展名白名单动手）。
 *
 * ★ 故意不动 [com.yunx.app.data.download.DownloadSaver.nameCandidates] 里的 `_时间戳` 命名：
 *   改了会让老任务的 savePath 对不上，把已完成的任务变成幽灵。
 */
object DownloadFileNames {

    /** 末尾的冲突序号：`x.apk (1)` / `x.apk（1）`；只认 1~3 位数字，避免把年份当冲突序号 */
    private val CONFLICT_SUFFIX_REGEX = Regex("""^(.+?)[\s\u3000]*[（(](\d{1,3})[)）]$""")

    /** 两层扩展名且最外层是 `.txt`：`x.md.txt` → stem=`x`、inner=`md` */
    private val TXT_OVER_TEXT_REGEX =
        Regex("""^(.+)\.([A-Za-z][A-Za-z0-9]{0,7})\.txt$""", RegexOption.IGNORE_CASE)

    private val TEXT_EXTENSIONS = setOf(
        "md", "markdown", "txt", "text", "json", "jsonl", "log", "ini", "cfg", "conf", "properties",
        "csv", "tsv", "yml", "yaml", "xml", "html", "htm", "css", "scss", "less",
        "js", "mjs", "cjs", "ts", "jsx", "tsx", "vue",
        "kt", "kts", "java", "py", "rb", "php", "go", "rs", "c", "h", "cc", "cpp", "hpp", "cs",
        "sh", "bash", "zsh", "bat", "ps1", "sql", "toml", "gradle", "pro", "gitignore", "lock"
    )

    /** 归一化下载文件名；没有可修的形态时返回原值（只做首尾空白裁剪）。 */
    fun normalize(raw: String): String {
        val name = raw.trim()
        if (name.isEmpty()) return raw
        val stripped = stripRedundantTxt(name)
        return restoreConflictSuffix(stripped).ifEmpty { name }
    }

    private fun stripRedundantTxt(name: String): String {
        val match = TXT_OVER_TEXT_REGEX.matchEntire(name) ?: return name
        val stem = match.groupValues[1]
        val inner = match.groupValues[2]
        if (inner.lowercase() !in TEXT_EXTENSIONS) return name
        return "$stem.$inner"
    }

    private fun restoreConflictSuffix(name: String): String {
        val match = CONFLICT_SUFFIX_REGEX.matchEntire(name) ?: return name
        val base = match.groupValues[1].trimEnd()
        val index = match.groupValues[2]
        val dot = base.lastIndexOf('.')
        if (dot <= 0 || dot == base.length - 1) return name
        val stem = base.substring(0, dot)
        val ext = base.substring(dot + 1)
        if (stem.isBlank() || ext.any { it.isWhitespace() || it == '(' || it == '（' }) return name
        return "$stem ($index).$ext"
    }
}