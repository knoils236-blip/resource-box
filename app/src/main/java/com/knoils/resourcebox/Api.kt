package com.knoils.resourcebox

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** 业务失败：接口正常返回但 code 不为 0。网络失败：请求本身没成功 */
sealed class ApiError(message: String) : Exception(message)
class BizError(val code: Int, message: String) : ApiError(message)
class NetError(message: String = "网络异常，请检查网络后重试") : ApiError(message)

/** 后端入口：所有请求都 POST 到 API_URL，正文是 { fn, token, data } */
object Api {
    private val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()
    private val slowHttp = http.newBuilder().callTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()

    suspend fun data(fn: String, vararg args: Pair<String, Any?>): JSONObject = raw(fn, json(*args)).optJSONObject("data") ?: JSONObject()

    suspend fun raw(fn: String, args: JSONObject): JSONObject {
        val token = Account.session ?: throw BizError(401, "请先登录")
        return try {
            post(fn, args, token)
        } catch (e: BizError) {
            // 在别的设备上改了密码，或服务端换了签名密钥
            if (e.code == 401) Account.expire(token)
            throw e
        }
    }

    /** 登录前就能调的账号接口 */
    suspend fun auth(action: String, vararg args: Pair<String, Any?>): JSONObject = post("auth", json("action" to action, *args), "").optJSONObject("data") ?: JSONObject()

    private suspend fun post(fn: String, args: JSONObject, token: String): JSONObject = withContext(Dispatchers.IO) {
        val body = json("fn" to fn, "token" to token, "data" to args).toString().toRequestBody("application/json".toMediaType())
        // 发验证码要等邮件服务器
        val client = if (fn == "auth") slowHttp else http
        val res = try {
            client.newCall(Request.Builder().url(BuildConfig.API_URL).post(body).build()).execute().use { JSONObject(it.body.string()) }
        } catch (e: InterruptedIOException) {
            throw NetError("请求超时，请稍后重试")
        } catch (e: IOException) {
            throw NetError()
        } catch (e: JSONException) {
            throw NetError("服务器返回异常，请稍后重试")
        }
        res.optJSONObject("urls")?.let { map -> map.keys().forEach { urls[it] = map.getString(it) to System.currentTimeMillis() } }
        val code = res.optInt("code", -1)
        if (code != 0) throw BizError(code, res.str("message").ifEmpty { "操作失败" })
        res
    }

    // ---------- cloud:// 图片 ----------

    private val urls = ConcurrentHashMap<String, Pair<String, Long>>()
    private fun fresh(id: String) = urls[id]?.takeIf { System.currentTimeMillis() - it.second < 3_600_000L }?.first

    /** 临时地址有时效，缓存 1 小时后重新换 */
    suspend fun resolve(ids: List<String>): Map<String, String> {
        val missing = ids.filter { it.startsWith("cloud://") && fresh(it) == null }.distinct()
        missing.chunked(200).forEach { data("urls", "ids" to it.toJson()) }
        return ids.mapNotNull { id -> fresh(id)?.let { id to it } }.toMap()
    }

    suspend fun resolveHtml(html: String): String {
        val map = resolve(Regex("cloud://[^\\s\"'<>)\\\\]+").findAll(html).map { it.value }.toList())
        return map.entries.sortedByDescending { it.key.length }.fold(html) { acc, (id, url) -> acc.replace(id, url.replace("&", "&amp;")) }
    }

    suspend fun upload(base64: String, ext: String): String = data("upload", "ext" to ext, "base64" to base64).getString("fileID")

    /** 下载远程图片，供 Markdown 文档转存 */
    suspend fun download(url: String): Pair<ByteArray, String> = withContext(Dispatchers.IO) {
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use {
                if (!it.isSuccessful) throw NetError()
                it.body.bytes() to it.body.contentType()?.subtype.orEmpty()
            }
        } catch (e: IOException) {
            throw NetError()
        } catch (e: IllegalArgumentException) {
            throw NetError()
        }
    }
}

/** 只接住接口错误，其余异常照常抛出 */
suspend fun <T> attempt(onError: (ApiError) -> Unit = {}, block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: ApiError) {
    onError(e)
    null
}
