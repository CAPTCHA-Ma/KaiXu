package com.kaixu.desktop.platform

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*

/** One isolated WebView2 session. Only course JSON crosses the process boundary. */
internal object TongjiBrowser {
    private val files = listOf("TongjiBrowser.exe", "TongjiBrowser.exe.config", "Microsoft.Web.WebView2.Core.dll",
        "Microsoft.Web.WebView2.WinForms.dll", "WebView2Loader.dll", "LICENSE.txt")

    suspend fun read(accent: String): String? = withContext(Dispatchers.IO) {
        require(System.getProperty("os.name").startsWith("Windows")) { "同济教务导入需要 Windows 桌面端。" }
        val dir = Files.createTempDirectory("kaixu-tongji-").toFile()
        try {
            fun copy(resource: String, name: String) {
                val stream = TongjiBrowser::class.java.getResourceAsStream(resource)
                requireNotNull(stream) { "缺少教务登录组件，请重新安装 Windows 客户端。" }
                stream.use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
            }
            files.forEach { copy("/tongji/$it", it) }
            copy("/tongji-extract.js", "tongji-extract.js")
            val process = ProcessBuilder(File(dir, "TongjiBrowser.exe").absolutePath, accent)
                .directory(dir).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            coroutineScope {
                val data = async { process.inputStream.use { it.readNBytes(1_048_577) } }
                try {
                    val code = runInterruptible { process.waitFor() }
                    require(code != 3) { "已有教务登录窗口打开，请先完成或关闭该窗口。" }
                    require(code != 4) { "未能清除教务登录信息，请关闭教务窗口后重试。" }
                    require(code == 0) { "无法打开教务页面，请检查 Microsoft Edge WebView2 运行时。" }
                    val bytes = data.await()
                    require(bytes.size <= 1_048_576) { "课表内容过多，请选择单个学期。" }
                    bytes.decodeToString(throwOnInvalidSequence = true).ifBlank { null }
                } finally {
                    process.outputStream.close()
                    // Give the browser time to clear site data on cancellation.
                    if (process.isAlive && !process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
                }
            }
        } finally {
            // Windows can hold the helper binaries briefly after process termination.
            withContext(NonCancellable) {
                for (attempt in 1..10) {
                    if (dir.deleteRecursively()) break
                    delay(120)
                }
            }
        }
    }
}
