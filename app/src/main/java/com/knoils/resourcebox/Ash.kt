package com.knoils.resourcebox

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import android.graphics.RenderEffect as AndroidEffect

// 湮灭：从右下角开始，整块内容化成碎粒往上飘散，正在碎的地方有一圈余烬。清空和取消收藏时用。

/** 单独一行碎完、下面几行再补上来，各用多久 */
const val ASH_ROW = 900
const val ASH_FOLD = 300

private const val ASH = """
uniform shader content;
uniform float2 size;
uniform float t;
uniform float unit;
layout(color) uniform half4 ember;
float hash(float2 p) {
    p = fract(p * float2(0.1031, 0.1030));
    p += dot(p, p.yx + 33.33);
    return fract((p.x + p.y) * p.x);
}
float grain(float2 p) {
    float2 i = floor(p);
    float2 f = p - i;
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), f.x), mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), f.x), f.y);
}
float age(float2 p) {
    float2 q = 1.0 - p / size;
    float order = 0.52 * q.x + 0.2 * q.y + 0.13 * grain(p / (18.0 * unit));
    return clamp((t * 1.15 - order) / 0.5, 0.0, 1.0);
}
float2 drift(float2 p, float a) {
    float sway = grain(p / (46.0 * unit) + 7.0) - 0.5;
    return unit * float2(26.0 * a * a + 50.0 * sway * a, -78.0 * a * a);
}
half4 main(float2 xy) {
    float2 src = xy - drift(xy, age(xy));
    src = xy - drift(src, age(src));
    src = xy - drift(src, age(src));
    float reach = age(src);
    if (reach <= 0.0) { return content.eval(xy); }
    if (reach >= 1.0) { return half4(0.0); }
    float cell = 2.4 * unit;
    float2 home = floor(src / cell);
    float4 sum = float4(0.0);
    for (int i = 0; i < 9; i++) {
        float2 id = home + float2(mod(float(i), 3.0) - 1.0, floor(float(i) / 3.0) - 1.0);
        float2 c = (id + 0.5) * cell;
        float h = hash(id);
        float a = age(c);
        float life = clamp(a * (1.0 + 0.7 * h), 0.0, 1.0);
        float angle = 6.2832 * hash(id + 19.0);
        float2 at = c + float2(cos(angle), sin(angle)) * cell * 0.9 * life;
        float r = cell * mix(0.75, 0.22, smoothstep(0.0, 0.6, life));
        float ink = clamp((r - length(src - at)) / unit + 0.5, 0.0, 1.0) * (1.0 - smoothstep(0.45, 1.0, life));
        float4 k = float4(content.eval(src - at + c));
        float edge = smoothstep(0.0, 0.05, life) * (1.0 - smoothstep(0.06, 0.2, life)) * 0.4;
        float spark = step(0.86, h) * smoothstep(0.05, 0.2, life);
        k.rgb = mix(mix(k.rgb, float3(k.a), 0.22 * smoothstep(0.1, 0.4, life)), float3(ember.rgb) * k.a, max(edge * h, spark));
        k *= ink;
        sum = k + sum * (1.0 - k.a);
    }
    sum = mix(float4(content.eval(xy)), sum, smoothstep(0.0, 0.08, reach));
    return half4(sum * mix(1.0, smoothstep(0.0, 20.0 * unit, xy.y), smoothstep(0.0, 0.2, reach)));
}
"""

private val ashShader by lazy { if (Build.VERSION.SDK_INT >= 33) RuntimeShader(ASH) else null }

/** progress 从 0 到 1 碎完。Android 13 以下画不了碎粒，改成缩小淡出。lift 是允许碎粒飘出上边缘多高 */
@Composable
fun Modifier.ash(lift: Dp = 0.dp, progress: () -> Float): Modifier {
    val ember = LocalExtra.current.neon.mid
    return layout { content, limits ->
        val up = lift.roundToPx()
        val placed = content.measure(limits.offset(vertical = up))
        layout(placed.width, placed.height - up) { placed.place(0, -up) }
    }.graphicsLayer {
        val t = progress()
        if (t <= 0f) return@graphicsLayer
        // shortcut: 展开了几十条的长卡片超出显卡单张画面的上限，也只缩小淡出；真有人在意再改成只碎屏幕内的部分
        if (Build.VERSION.SDK_INT < 33 || size.height > 8000f) { alpha = 1f - t; scaleX = 1f - 0.08f * t; scaleY = scaleX; return@graphicsLayer }
        val shader = ashShader!!
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("t", t)
        shader.setFloatUniform("unit", density)
        shader.setColorUniform("ember", ember.toArgb())
        renderEffect = AndroidEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }.padding(top = lift)
}
