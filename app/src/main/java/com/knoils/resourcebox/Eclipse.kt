package com.knoils.resourcebox

import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// 深浅色开关：滑块里的图标走一遍日食，月牙被遮成光环，再长出光芒变成太阳；天亮时光从开关处铺满全屏。

private const val DAWN = 0.66f
private const val DAY = 0.96f
private const val LENGTH = 1800

private fun ease(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

/** 天光：t 是日食的进度，0 深夜，1 白天 */
class Daylight(dark: Boolean, private val scope: CoroutineScope, private val screen: GraphicsLayer) {
    val t = Animatable(if (dark) 0f else 1f)
    /** 正在去往的一边，切换途中再点就掉头 */
    var day by mutableStateOf(!dark)
        private set
    val light get() = ease(DAWN, DAY, t.value)
    /** 换主题前的整屏画面，盖在新画面上，随光线退场 */
    var before by mutableStateOf<ImageBitmap?>(null)
        private set
    /** 开关的位置：光从这里来，它自己不被旧画面盖住 */
    var sun by mutableStateOf(Rect.Zero)
    private var job: Job? = null

    /** 播放切换，天刚亮（或刚暗）时调用 apply 换主题 */
    fun go(toDay: Boolean, apply: () -> Unit) {
        job?.cancel()
        day = toDay
        job = scope.launch {
            try {
                val gate = if (toDay) DAWN else DAY
                if (toDay == t.value < gate) run(gate)
                before = screen.toImageBitmap()
                apply()
                run(if (toDay) 1f else 0f)
            } finally { before = null }
        }
    }

    /** 主题被系统改了，开关跟过去 */
    fun follow(dark: Boolean) {
        if (job?.isActive == true || day != dark) return
        day = !dark
        job = scope.launch { run(if (dark) 0f else 1f) }
    }

    private suspend fun run(to: Float) { t.animateTo(to, tween((abs(to - t.value) * LENGTH).toInt(), easing = LinearEasing)) }
}

val LocalDaylight = staticCompositionLocalOf<Daylight> { error("没有天光") }

/** 换主题前的画面：天亮时被光从开关处推开，天黑时缩回开关处 */
@Composable
fun NightAndDay(sky: Daylight) {
    val old = sky.before ?: return
    Spacer(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawBehind {
        drawImage(old)
        val reach = maxOf(1f, sky.light * size.maxDimension * 1.9f)
        val lit = Brush.radialGradient(0f to Color.Black, 0.55f to Color.Black, 1f to Color.Transparent, center = sky.sun.center, radius = reach)
        drawRect(lit, blendMode = if (sky.day) BlendMode.DstOut else BlendMode.DstIn)
        drawRoundRect(Color.Black, sky.sun.topLeft, sky.sun.size, CornerRadius(sky.sun.height / 2), blendMode = BlendMode.DstOut)
    })
}

/** 长度都以槽高为 1；k 是滑块中心，side 是没选中的小图标的位置 */
private const val ECLIPSE = """
uniform float2 box;
uniform float k;
uniform float light;
uniform float cover;
uniform float corona;
uniform float flare;
uniform float disc;
uniform float beam;
uniform float2 side;
float bell(float x) { return exp(-x * x); }
float pill(float2 p, float2 h) { return length(float2(max(abs(p.x) - h.x + h.y, 0.0), p.y)) - h.y; }
float stick(float2 p, float2 dir, float a, float b, float w) { return length(p - dir * clamp(dot(p, dir), a, b)) - w; }
float rays(float2 q, float a, float b, float w) {
    float2 p = abs(q);
    if (p.y > p.x) { p = p.yx; }
    return min(stick(p, float2(1.0, 0.0), a, b, w), stick(p, float2(0.7071, 0.7071), a, b, w));
}
float crescent(float2 q, float r, float gone) {
    return max(length(q) - r, r * mix(1.04, 0.99, gone) - length(q - float2(0.885, -0.735) * r * (1.0 - gone)));
}
half4 main(float2 xy) {
    float h = box.y;
    float aa = 0.75 / h;
    float2 q = xy / h;
    float2 c = q - box / h * 0.5;
    float2 trough = float2(box.x / h * 0.5, 0.5);
    float d = pill(c, trough);
    float mask = clamp(0.5 - d / aa * 0.75, 0.0, 1.0);
    if (mask <= 0.0) { return half4(0.0); }
    float3 gold = float3(1.0, 0.80, 0.50);

    float3 col = mix(float3(0.045, 0.05, 0.06), float3(0.80, 0.81, 0.835), light);
    col = mix(col, mix(float3(0.24, 0.25, 0.28), float3(0.70, 0.71, 0.74), light), bell((d + 0.008) / 0.009));

    float2 o = q - float2(k, 0.5);
    float2 body = float2(0.544, 0.44);
    float e = pill(o, body);
    col *= 1.0 - (0.30 - 0.14 * light) * exp(-max(e, 0.0) / 0.05);

    float2 m = q - side;
    float ring = min(abs(length(m) - 0.052) - 0.006, rays(m, 0.086, 0.108, 0.006));
    float small = abs(crescent(m, 0.11, 0.0) + 0.006) - 0.006;
    float outline = light > 0.5 ? small : ring;
    float shown = clamp(0.5 - outline / aa * 0.75, 0.0, 1.0) * clamp((abs(k - side.x) - 0.75) / 0.4, 0.0, 1.0);
    col = mix(col, light > 0.5 ? float3(0.27, 0.25, 0.25) : float3(0.82), shown * smoothstep(0.0, 0.03, e));

    float3 knob = mix(float3(0.15, 0.16, 0.18), float3(0.985, 0.985, 0.99), light);
    float far = length(o);
    float bright = clamp(0.5 - crescent(o, 0.14, cover) / aa * 0.75, 0.0, 1.0) * (1.0 - smoothstep(0.93, 1.0, cover));
    knob += gold * corona * 0.30 * exp(-max(far - 0.14, 0.0) / 0.05);
    float3 face = mix(float3(0.035, 0.03, 0.03), float3(0.21, 0.19, 0.18), light);
    knob = mix(knob, face, clamp(0.5 - (far - disc) / aa * 0.75, 0.0, 1.0) * smoothstep(0.35, 1.0, cover));
    float beams = clamp(0.5 - rays(o, disc + 0.040 * beam, disc + 0.082 * beam, 0.0115) / aa * 0.75, 0.0, 1.0) * smoothstep(0.0, 0.25, beam);
    knob = mix(knob, mix(gold * 1.1, face, smoothstep(0.05, 0.45, light)), beams);
    knob = mix(knob, mix(float3(1.0, 0.99, 0.98), float3(1.0, 0.95, 0.85), cover), bright);
    float3 fire = mix(float3(0.93, 0.66, 0.38), float3(1.0, 0.97, 0.90), smoothstep(-0.12, 0.12, o.x - o.y * 0.6));
    knob = mix(knob, fire, corona * bell((far - 0.14) / 0.0075));
    float spark = length(o - float2(0.125, -0.063));
    knob += float3(1.0, 0.93, 0.78) * flare * (exp(-spark / 0.018) * 1.4 + 0.25 * exp(-spark / 0.07));

    col = mix(col, knob, clamp(0.5 - e / aa * 0.75, 0.0, 1.0));
    return half4(half3(clamp(col, 0.0, 1.0)) * half(mask), half(mask));
}
"""

/** 滑块位置：先滑到中间，日食时几乎停住，天亮后滑完。数值照参考视频逐帧量的 */
private val PATH = listOf(0f to 0f, 0.24f to 0.24f, 0.33f to 0.38f, 0.40f to 0.46f, 0.45f to 0.495f, 0.61f to 0.526f, 0.66f to 0.545f, 0.72f to 0.605f, 0.80f to 0.726f, 0.91f to 0.90f, 1f to 1f)
private fun travel(t: Float): Float {
    val i = PATH.indexOfLast { it.first <= t }.coerceAtMost(PATH.size - 2)
    val (a, x) = PATH[i]; val (b, y) = PATH[i + 1]
    return x + (y - x) * (t - a) / (b - a)
}

@RequiresApi(33)
@Composable
fun EclipseSwitch(sky: Daylight, onFlip: (day: Boolean) -> Unit) {
    val shader = remember { RuntimeShader(ECLIPSE) }
    val pull = with(LocalDensity.current) { 12.dp.toPx() }
    var pulled by remember { mutableFloatStateOf(0f) }
    Spacer(
        Modifier.size(128.dp, 55.dp).onGloballyPositioned { sky.sun = it.boundsInRoot() }
            .toggleable(!sky.day, remember { MutableInteractionSource() }, null, role = Role.Switch) { onFlip(!sky.day) }
            // 也可以直接拨：往另一边拨就切换
            .draggable(rememberDraggableState { pulled += it }, Orientation.Horizontal, onDragStarted = { pulled = 0f }, onDragStopped = { if (abs(pulled) > pull && pulled < 0 != sky.day) onFlip(!sky.day) })
            .semantics { contentDescription = "深色" }
            .drawBehind {
                val t = sky.t.value
                val light = sky.light
                val h = size.height
                val right = size.width / h - 0.606f
                val slot = right - 0.606f
                shader.setFloatUniform("box", size.width, h)
                shader.setFloatUniform("k", right - slot * travel(t))
                shader.setFloatUniform("light", light)
                shader.setFloatUniform("cover", ease(0.28f, 0.45f, t))
                shader.setFloatUniform("corona", ease(0.35f, 0.50f, t) * (1 - ease(0.67f, 0.73f, t)))
                shader.setFloatUniform("flare", ease(0.47f, 0.59f, t) * (1 - ease(0.60f, 0.67f, t)))
                shader.setFloatUniform("disc", 0.14f - 0.063f * ease(0.66f, 0.97f, t))
                shader.setFloatUniform("beam", ease(0.655f, 0.74f, t))
                shader.setFloatUniform("side", if (light > 0.5f) right else 0.606f, 0.5f)
                drawRect(ShaderBrush(shader))
            }
    )
}
