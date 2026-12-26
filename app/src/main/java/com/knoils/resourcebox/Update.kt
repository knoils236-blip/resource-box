package com.knoils.resourcebox

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale

/** 检查与更新：从 GitHub 最新的 Release 找安装包，下载后交给系统安装。放在全局，离开「我的」页下载也不断 */
object Updater {
    private class Release(val version: String, val notes: String, val url: String, val size: Long)

    private val scope = MainScope()
    private val http = OkHttpClient()
    private var job: Job? = null
    private var ready: File? = null
    private var downloading = false
    /** 写在那一行右边的进度 */
    var hint by mutableStateOf(""); private set

    fun tap(context: Context) {
        val app = context.applicationContext
        val file = ready?.takeIf { it.exists() }
        when {
            file != null -> install(app, file)
            downloading -> Ui.dialog = DialogSpec("正在下载新版本", "离开这一页也会继续下载。", "停止下载", "继续") { job?.cancel() }
            job?.isActive != true -> run(app, "正在检查") {
                val new = latest()
                if (!isNewer(new.version, BuildConfig.VERSION_NAME)) Ui.toast("已经是最新版本")
                else Ui.dialog = DialogSpec(
                    "发现新版本 ${new.version}",
                    listOf(new.notes, "安装包 ${String.format(Locale.US, "%.1f", new.size / 1e6)} MB，下载完按系统提示安装，账号和记录都会保留。").filter { it.isNotEmpty() }.joinToString("\n\n"),
                    "下载", "以后再说"
                ) { fetch(app, new) }
            }
        }
    }

    private fun fetch(app: Context, new: Release) = run(app, "0%") {
        downloading = true
        try {
            val file = download(File(app.cacheDir, "update"), new)
            if (sameSigner(app, file)) { ready = file; install(app, file) }
            else { file.delete(); Ui.toast("手机上装的不是公开版，不能直接更新") }
        } finally { downloading = false }
    }

    private fun run(app: Context, text: String, block: suspend () -> Unit) {
        job = scope.launch {
            hint = text
            try {
                attempt({ Ui.toast(it.message!!, "打开网页") { app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$REPO/releases/latest")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, block)
            } finally { hint = if (ready != null) "点按安装" else "" }
        }
    }

    private suspend fun latest(): Release = get("https://api.github.com/repos/$REPO/releases/latest") { res ->
        val json = JSONObject(res.body.string())
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length()).map(assets::getJSONObject).find { it.getString("name").endsWith(".apk") } ?: throw NetError("新版本的安装包还没传好，请稍后再试")
        Release(json.getString("tag_name"), releaseNotes(json.str("body")), apk.getString("browser_download_url"), apk.getLong("size"))
    }

    private suspend fun download(dir: File, new: Release): File {
        val file = File(dir, "${new.version}.apk")
        if (file.length() == new.size) return file
        dir.deleteRecursively()
        dir.mkdirs()
        // 下完才改名，断在半路的不会被当成完整的
        val part = File(dir, "part")
        get(new.url) { res ->
            part.outputStream().use { out ->
                val from = res.body.byteStream()
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    ensureActive()
                    out.write(buffer, 0, n)
                    done += n
                    hint = "${done * 100 / new.size}%"
                }
            }
        }
        if (part.length() != new.size) throw NetError("安装包没有下完整，请重试")
        part.renameTo(file)
        return file
    }

    private suspend fun <T> get(url: String, read: kotlinx.coroutines.CoroutineScope.(Response) -> T): T = withContext(Dispatchers.IO) {
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { if (!it.isSuccessful) throw NetError("GitHub 没有响应，请稍后重试"); read(it) }
        } catch (e: IOException) {
            throw NetError("连不上 GitHub，请检查网络后重试")
        } catch (e: JSONException) {
            throw NetError("GitHub 返回异常，请稍后重试")
        }
    }

    /** 签名不同系统会拒绝安装，只说“与现有软件包冲突”，所以先查出来说清楚。新接口 GET_SIGNING_CERTIFICATES 在 Android 9 上读不出安装包文件的签名 */
    @Suppress("DEPRECATION")
    private suspend fun sameSigner(app: Context, file: File) = withContext(Dispatchers.IO) {
        val flag = PackageManager.GET_SIGNATURES
        val new = app.packageManager.getPackageArchiveInfo(file.path, flag)
        new?.packageName == app.packageName && new.signatures.contentEquals(app.packageManager.getPackageInfo(app.packageName, flag).signatures)
    }

    private fun install(app: Context, file: File) = app.startActivity(
        Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(app, "${app.packageName}.files", file), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}
