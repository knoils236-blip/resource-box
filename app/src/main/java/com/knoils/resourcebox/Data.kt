package com.knoils.resourcebox

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

const val CONTACT_EMAIL = "contact@example.com"
/** 检查更新时看这个 GitHub 仓库的最新 Release */
const val REPO = "knoils236-blip/resource-box"

fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }

/** optString 会把 JSON null 变成 "null" */
fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key)
fun List<Any>.toJson() = JSONArray(this)
fun json(vararg pairs: Pair<String, Any?>) = JSONObject().apply { pairs.forEach { (k, v) -> put(k, v) } }

data class Category(val id: String, val name: String)

data class Resource(
    val id: String, val title: String, val cover: String = "", val category: String = "", val tags: List<String> = emptyList(),
    val version: String = "", val size: String = "", val isTop: Boolean = false, val hasSite: Boolean = false,
    val views: Long = 0, val createTime: String = "", val updateTime: String = "", val status: String = "on", val relReason: String = ""
)

fun JSONObject.toResource() = Resource(
    str("_id"), str("title"), str("cover"), str("category"), optJSONArray("tags").strings(), str("version"), str("size"),
    optBoolean("isTop"), str("jumpUrl").isNotEmpty(), optLong("views"), str("createTime"), str("updateTime"), str("status"), str("relReason")
)

data class Step(val title: String = "", val content: String = "", val image: String = "")
data class Link(val platform: String = "", val url: String = "", val code: String = "", val note: String = "")

fun JSONArray?.toSteps() = objects().map { Step(it.str("title"), it.str("content"), it.str("image")) }
fun JSONArray?.toLinks() = objects().map { Link(it.str("platform"), it.str("url"), it.str("code"), it.str("note")) }

data class Detail(
    val base: Resource, val description: String, val features: List<String>, val screenshots: List<String>, val steps: List<Step>,
    val docHtml: String, val links: List<Link>, val copyright: String, val jumpUrl: String, val related: List<Resource>
)

fun JSONObject.toDetail() = Detail(
    toResource(), str("description"), optJSONArray("features").strings(), optJSONArray("screenshots").strings().filter { it.isNotEmpty() },
    optJSONArray("installSteps").toSteps(), str("stepsDocHtml"), optJSONArray("downloadLinks").toLinks(), str("copyright"), str("jumpUrl"),
    optJSONArray("related").objects().map { it.toResource() }
)

/** 收藏、浏览记录里的一条 */
data class Saved(val id: String, val title: String, val cover: String, val time: Long = System.currentTimeMillis())

/** 本地存储 */
object Store {
    private lateinit var sp: SharedPreferences
    fun init(context: Context) { sp = context.getSharedPreferences("store", Context.MODE_PRIVATE) }

    operator fun get(key: String): String? = sp.getString(key, null)
    operator fun set(key: String, value: String?) = sp.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()

    fun cached(key: String, ttlMs: Long): String? {
        val raw = JSONObject(this[key] ?: return null)
        return if (System.currentTimeMillis() - raw.getLong("ts") in 0..ttlMs) raw.getString("v") else null
    }
    fun cache(key: String, value: String) { this[key] = json("ts" to System.currentTimeMillis(), "v" to value).toString() }

    fun saved(key: String): List<Saved> =
        JSONArray(this[key] ?: "[]").objects().map { Saved(it.str("_id"), it.str("title"), it.str("cover"), it.optLong("time")) }
    fun setSaved(key: String, list: List<Saved>) {
        this[key] = if (list.isEmpty()) null else
            list.map { json("_id" to it.id, "title" to it.title, "cover" to it.cover, "time" to it.time) }.toJson().toString()
    }

    fun addHistory(item: Saved) = setSaved(HISTORY, (listOf(item) + saved(HISTORY).filter { it.id != item.id }).take(50))

    val searchHistory get() = JSONArray(this[SEARCH] ?: "[]").strings()
    fun addSearch(word: String) { this[SEARCH] = (listOf(word) + searchHistory.filter { it != word }).take(10).toJson().toString() }

    /** 详情缓存每个资源一条，启动时清掉过期的，避免越积越多 */
    fun pruneDetails() = sp.all.keys.filter { it.startsWith("detail_") && cached(it, DETAIL_TTL) == null }.forEach { this[it] = null }

    /** 换人登录前清掉跟人有关的记录 */
    fun forget() {
        listOf(HISTORY, SEARCH, FAV).forEach { this[it] = null }
        sp.all.keys.filter { it.startsWith("detail_") || it.startsWith("relink_sent_") }.forEach { this[it] = null }
    }

    const val FAV = "fav_ids"
    const val HISTORY = "view_history"
    const val SEARCH = "search_history"
    const val DETAIL_TTL = 3 * 60_000L
}
