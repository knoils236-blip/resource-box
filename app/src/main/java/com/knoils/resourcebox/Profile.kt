package com.knoils.resourcebox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import android.graphics.RenderEffect as AndroidEffect

// 「我的」顶部的头像。上滑时变糊变黑，像液滴一样被前置摄像头吸进去；在顶部下拉时撑成满宽封面。

// ---------- 头像和昵称，只存在本机 ----------

private fun photoFile(context: Context) = File(context.filesDir, "avatar_${UUID.nameUUIDFromBytes(Account.email.toByteArray())}.jpg")

suspend fun loadPhoto(context: Context): ImageBitmap? = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(photoFile(context).path)?.asImageBitmap() }

/** uri 为空是恢复默认。读不了的图片抛 IOException */
suspend fun savePhoto(context: Context, uri: Uri?): ImageBitmap? = withContext(Dispatchers.IO) {
    if (uri == null) { photoFile(context).delete(); return@withContext null }
    val photo = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val k = 1080f / minOf(info.size.width, info.size.height)
        if (k < 1f) decoder.setTargetSize((info.size.width * k).toInt(), (info.size.height * k).toInt())
    }
    photoFile(context).outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    photo.asImageBitmap()
}

/** 自己起的昵称，没起就是空的。和邮箱 @ 前面一样的不算：那是没改就点了保存，传出去会露出邮箱 */
private val ownName get() = Store["name_${Account.email}"]?.takeIf { it != Account.email.substringBefore('@') }
private val isPublic get() = Store["public_${Account.email}"] != null
private fun faceJpg(context: Context): String? {
    val photo = BitmapFactory.decodeFile(photoFile(context).path) ?: return null
    val out = ByteArrayOutputStream()
    ThumbnailUtils.extractThumbnail(photo, 256, 256).compress(Bitmap.CompressFormat.JPEG, 85, out)
    return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}

/** 第一次发评论或私信前，把昵称和头像传上去给别人看。没发过言的人，资料一直只在本机 */
suspend fun appear(context: Context) {
    if (isPublic) return
    val fields = listOf("name" to ownName, "avatar" to withContext(Dispatchers.IO) { faceJpg(context) }).filter { it.second != null }
    Social.call("profile", "tint" to tintOf(Account.email), *fields.toTypedArray())
    Store["public_${Account.email}"] = "1"
}
suspend fun publishName() { if (isPublic) Social.call("profile", "name" to ownName.orEmpty()) }
suspend fun publishPhoto(context: Context) { if (isPublic) Social.call("profile", "avatar" to withContext(Dispatchers.IO) { faceJpg(context) }.orEmpty()) }

/** 换了手机：把以前公开过的昵称和头像取回来 */
suspend fun adopt(context: Context, me: JSONObject) {
    if (isPublic || !(me.optBoolean("named") || me.str("avatar").isNotEmpty())) return
    if (me.optBoolean("named") && ownName == null) Store["name_${Account.email}"] = me.str("name")
    val id = me.str("avatar")
    if (id.isNotEmpty() && !photoFile(context).exists()) Api.resolve(listOf(id))[id]?.let { url -> val (bytes) = Api.download(url); withContext(Dispatchers.IO) { photoFile(context).writeBytes(bytes) } }
    Store["public_${Account.email}"] = "1"
}

/** 没选照片时用流动褶皱当头像，颜色由邮箱决定，同一个账号总是同一种 */
private val DYES = listOf(
    Hues(Color(0xFF5C8F12), Color(0xFFA9E04B), Color(0xFFEBFAC4)), Hues(Color(0xFFB93A22), Color(0xFFFF7A59), Color(0xFFFFE0D0)),
    Hues(Color(0xFF1F4FB8), Color(0xFF5B95FF), Color(0xFFD6E6FF)), Hues(Color(0xFF4B2FA8), Color(0xFF8E74F5), Color(0xFFE4DCFF)),
    Hues(Color(0xFFB56A00), Color(0xFFFFB02E), Color(0xFFFFEFC7)), Hues(Color(0xFF0E6F73), Color(0xFF35C2BE), Color(0xFFCFF7F0))
)
private fun tintOf(email: String) = Math.floorMod(email.hashCode(), DYES.size)
private fun dye(email: String) = DYES[tintOf(email)]

/** 评论和私信里的圆头像 */
@Composable
fun Face(p: Person, size: Dp) = Box(Modifier.size(size).clip(CircleShape).background(DYES[p.tint].let { Brush.linearGradient(listOf(it.crest, it.base, it.shadow)) }), Alignment.Center) {
    val letter = p.name.substring(0, p.name.offsetByCodePoints(0, 1)).uppercase()
    Text(letter, fontSize = with(LocalDensity.current) { (size * 0.42f).toSp() }, fontWeight = FontWeight.SemiBold, color = Color(0xD9101216))
    if (p.avatar.isNotEmpty()) AsyncImage(p.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

// ---------- 下拉展开 ----------

/** 松手后该不该停在展开。open 是拉之前的状态，e 是拉到了几成，v 是松手速度（向下为正） */
fun staysOpen(open: Boolean, e: Float, v: Float) = if (open) e > 0.8f && v > -600f else e > 0.25f || (e > 0.06f && v > 2500f)

/** 松手后头像该不该收进摄像头。c 是收到了几成，v 是松手速度（向下为正） */
fun foldsAway(c: Float, v: Float) = if (abs(v) > 300f) v < 0f else c > 0.5f

/** 展开和吸入共用的快慢，越小越慢。65 大约 0.6 秒走完 */
private const val PACE = 65f

/** 接着手指的速度走，但不超过这段路该有的快慢，甩得再快也看得清过程 */
private suspend fun travel(from: Float, to: Float, v: Float, onStep: (Float) -> Unit) {
    val top = abs(to - from) * sqrt(PACE) / 2
    animate(from, to, v.coerceIn(-top, top), spring(1f, PACE, (abs(to - from) / 1000).coerceAtLeast(1e-4f))) { value, _ -> onStep(value) }
}

class Pull(private val scope: CoroutineScope, private val scroll: ScrollState, private val onSnap: () -> Unit) {
    /** 0 是圆头像，1 是满宽封面 */
    var e by mutableFloatStateOf(0f); private set
    var open by mutableStateOf(false); private set
    /** 展开比平时高出多少像素 */
    var range = 1f
    /** 上滑多少像素头像收完 */
    var away = 1
    private var job: Job? = null
    private var folding: Job? = null

    private fun fold(to: Boolean, v: Float) {
        folding = scope.launch {
            scroll.scroll {
                var at = scroll.value.toFloat()
                travel(at, if (to) away.toFloat() else 0f, -v) { at += scrollBy(it - at) }
            }
        }
    }

    fun go(to: Boolean, v: Float = 0f) {
        if (to != open) onSnap()
        open = to
        job?.cancel()
        job = scope.launch { travel(e, if (to) 1f else 0f, v / range) { e = it.coerceIn(0f, 1f) } }
    }

    val link = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y >= 0f || e == 0f) return Offset.Zero
            job?.cancel()
            val used = maxOf(available.y, -e * range)
            e = (e + used / range).coerceAtLeast(0f)
            if (e == 0f) open = false
            return Offset(0f, used)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (available.y <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
            job?.cancel()
            e = (e + available.y / range * 0.65f).coerceAtMost(1f)
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (e == 1f && open) return Velocity.Zero
            val v = available.y
            val y = scroll.value
            if (e > 0f) go(staysOpen(open, e, v), v)
            // 头像收放的这一段不让惯性一冲而过
            else if (y in 1 until away || (y in away..away * 3 / 2 && v > 300f)) fold(foldsAway(y.toFloat() / away, v), v)
            else return Velocity.Zero
            return available
        }

        // 从下面一路滑上来，正好停在半路
        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (scroll.value in 1 until away && folding?.isActive != true) fold(foldsAway(scroll.value.toFloat() / away, 0f), 0f)
            return Velocity.Zero
        }
    }
}

// ---------- 尺寸 ----------

private val RADIUS = 48.dp
/** 手指上滑多远，头像收完；这期间列表只上移 FOLD_RISE，走得比手指慢一些 */
val FOLD_AWAY = 150.dp
val FOLD_RISE = 100.dp
fun headHeight(top: Dp) = top + 188.dp
fun coverHeight(width: Dp, height: Dp) = minOf(width, height * 0.5f).coerceAtLeast(240.dp)
val COVER_FOOT = 56.dp

private fun ease(from: Float, to: Float, x: Float): Float { val t = ((x - from) / (to - from)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }
private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/** 屏幕顶部中间的摄像头开孔，坐标相对窗口。没有开孔、或开孔在边上时为空 */
@Composable
private fun rememberPit(): Rect? {
    val view = LocalView.current
    return remember(view, LocalConfiguration.current) {
        val cutout = view.rootWindowInsets?.displayCutout ?: return@remember null
        val path = if (Build.VERSION.SDK_INT >= 31) cutout.cutoutPath else null
        if (path != null) android.graphics.RectF().also { path.computeBounds(it, true) }.let { Rect(it.left, it.top, it.right, it.bottom) }
        else cutout.boundingRects.firstOrNull()?.let { Rect(it.left.toFloat(), maxOf(it.top, it.bottom - it.width()).toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
    }
}

/** 头像轮廓和摄像头开孔融成一个形状，靠近开孔的地方是黑的；展开时底部渐隐到页面里 */
private const val HEAD = """
uniform shader content;
uniform float4 body;
uniform float corner;
uniform float4 pit;
uniform float neck;
uniform float dark;
uniform float melt;
uniform float rim;
float box(float2 p, float2 c, float2 h, float r) {
    float2 q = abs(p - c) - h + float2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - r;
}
half4 main(float2 xy) {
    float a = box(xy, (body.xy + body.zw) * 0.5, (body.zw - body.xy) * 0.5, corner);
    float d = a;
    float ink = dark;
    if (pit.w > 0.5) {
        float b = box(xy, pit.xy, pit.zw, min(pit.z, pit.w));
        float m = max(neck - abs(a - b), 0.0) / neck;
        d = min(a, b) - m * m * neck * 0.25;
        ink = max(ink, smoothstep(-0.75, 0.0, (a - b) / neck));
    }
    float mask = clamp(0.5 - d, 0.0, 1.0);
    float y = clamp((xy.y - body.y) / (body.w - body.y), 0.0, 1.0);
    mask *= 1.0 - melt * smoothstep(0.5, 0.94, y);
    if (mask <= 0.0) { return half4(0.0); }
    float3 rgb = content.eval(clamp(xy, body.xy + float2(1.0), body.zw - float2(1.0))).rgb * (1.0 - ink);
    rgb = mix(rgb, float3(1.0), rim * (1.0 - melt) * smoothstep(-2.5, -0.5, d));
    return half4(half3(rgb * mask), half(mask));
}
"""

/** 头像、名字和邮箱。跟着 scroll 和 pull 变形，自己不接触摸 */
@Composable
fun ProfileHead(name: String, photo: ImageBitmap?, scroll: ScrollState, pull: Pull, cover: Dp, top: Dp) {
    val extra = LocalExtra.current
    val folds = LocalFolds.current
    val type = MaterialTheme.typography
    val email = Account.email
    val hues = remember(email) { dye(email) }
    val letter = rememberTextMeasurer().let { m -> remember(m, name) { m.measure(name.take(1).uppercase(), type.displaySmall.copy(fontSize = 40.sp, fontWeight = FontWeight.SemiBold, color = Color(0xD9101216))) } }
    val hole = rememberPit()
    val cloth = remember { if (Build.VERSION.SDK_INT >= 33) RuntimeShader(FOLDS) else null }
    val head = remember { if (Build.VERSION.SDK_INT >= 33) RuntimeShader(HEAD) else null }
    val layer = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    fun fold() = (scroll.value / pull.away.toFloat()).coerceIn(0f, 1f)

    Spacer(Modifier.fillMaxWidth().height(cover + COVER_FOOT).onGloballyPositioned { at = it.positionInRoot() }.drawBehind {
        val c = fold()
        val e = pull.e
        if (c == 1f) return@drawBehind
        val middle = size.width / 2
        // 开孔不在头像正上方时，就从屏幕上沿垂下来
        val pit = hole?.translate(-at)?.takeIf { abs(it.center.x - middle) < 40.dp.toPx() } ?: Rect(Offset(middle, 0f), 0f)
        val r = mix(RADIUS.toPx(), minOf(pit.height / 2, 12.dp.toPx()) * 0.8f, ease(0f, 1f, c))
        val rest = Rect(Offset(middle, mix((top + 56.dp).toPx(), pit.center.y, c)), r)
        val body = lerp(rest, Rect(0f, 0f, size.width, cover.toPx()), e)
        val corner = body.minDimension / 2 * (1f - e).pow(1.3f)
        val blur = 12.dp.toPx() * ease(0.08f, 0.6f, c)
        val dark = ease(0.4f, 0.8f, c)

        val paint: DrawScope.() -> Unit = {
            val area = body.inflate(blur * 2)   // 多画一圈，糊开后边上才不会发虚
            if (photo != null) {
                val k = maxOf(area.width / photo.width, area.height / photo.height)
                val w = (area.width / k).toInt().coerceAtMost(photo.width)
                val h = (area.height / k).toInt().coerceAtMost(photo.height)
                drawImage(photo, IntOffset((photo.width - w) / 2, (photo.height - h) / 2), IntSize(w, h), IntOffset(area.left.toInt(), area.top.toInt()), IntSize(area.width.toInt() + 1, area.height.toInt() + 1), filterQuality = FilterQuality.Medium)
            } else {
                translate(body.left, body.top) {
                    if (cloth != null && Build.VERSION.SDK_INT >= 33) {
                        cloth.cloth(body.size, folds.seconds, hues)
                        drawRect(ShaderBrush(cloth), Offset(-blur * 2, -blur * 2), area.size)
                    } else drawRect(Brush.linearGradient(listOf(hues.crest, hues.base, hues.shadow), Offset.Zero, Offset(body.width, body.height)), Offset(-blur * 2, -blur * 2), area.size)
                }
                val k = body.height / (RADIUS.toPx() * 2)
                scale(k, k, body.center) { drawText(letter, topLeft = body.center - Offset(letter.size.width / 2f, letter.size.height / 2f), alpha = (1f - e * 2.5f).coerceAtLeast(0f)) }
            }
        }
        if (head != null && Build.VERSION.SDK_INT >= 33) {
            // 开孔先鼓成一颗横着的胶囊去接头像，吞下去后再缩回原样
            val swell = ease(0f, 0.22f, c) * (1f - ease(0.82f, 1f, c))
            head.setFloatUniform("body", body.left, body.top, body.right, body.bottom)
            head.setFloatUniform("corner", corner)
            head.setFloatUniform("pit", pit.center.x, pit.center.y, mix(pit.width / 2, 42.dp.toPx(), swell), if (c == 0f) 0f else mix(pit.height / 2, 15.dp.toPx(), swell))
            head.setFloatUniform("neck", 30.dp.toPx() * ease(0f, 0.25f, c) * (1f - ease(0.8f, 0.98f, c)) + 0.01f)
            head.setFloatUniform("dark", dark)
            head.setFloatUniform("melt", ease(0.15f, 0.9f, e))
            head.setFloatUniform("rim", if (extra.dark) 0.28f else 0.4f)
            layer.renderEffect = headEffect(head, blur)
            // 密度要明着传：省略时 Compose 会把绘制作用域自己当密度，块里一换算 dp 就无限递归
            layer.record(Density(density, fontScale), layoutDirection, IntSize(size.width.toInt(), size.height.toInt())) { paint() }
            drawLayer(layer)
        } else clipPath(Path().apply { addRoundRect(RoundRect(body, CornerRadius(corner))) }) {
            paint()
            drawRect(Color.Black.copy(alpha = dark), body.topLeft, body.size)
        }
        // 封面顶到了状态栏底下，压一层底色让时间和电量看得清
        if (e > 0f) drawRect(Brush.verticalGradient(listOf(extra.cloth.base.copy(alpha = 0.5f * e), Color.Transparent), endY = (top + 24.dp).toPx()), size = Size(size.width, (top + 24.dp).toPx()))
    })

    Column(Modifier.fillMaxWidth().padding(horizontal = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        var half by remember { mutableFloatStateOf(0f) }
        Text(
            name, Modifier.onSizeChanged { half = it.height / 2f }.graphicsLayer {
                val c = fold()
                val y = mix(mix((top + 132.dp).toPx(), (cover - 2.dp).toPx(), pull.e), (top + 32.dp).toPx(), c)
                translationY = y - half
                scaleX = mix(1f, 0.72f, c)
                scaleY = scaleX
            }.semantics { heading() },
            style = type.headlineSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(
            email, Modifier.graphicsLayer {
                val c = fold()
                translationY = mix((top + 152.dp).toPx(), (cover + 18.dp).toPx(), pull.e) - half * 2 - FOLD_RISE.toPx() * c
                alpha = 1f - ease(0.2f, 0.7f, c)
            },
            style = type.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@RequiresApi(33)
private fun headEffect(head: RuntimeShader, blur: Float): RenderEffect {
    val shape = AndroidEffect.createRuntimeShaderEffect(head, "content")
    return (if (blur < 0.5f) shape else AndroidEffect.createChainEffect(shape, AndroidEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))).asComposeRenderEffect()
}
