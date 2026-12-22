package com.focusflow.app.design.glass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

/**
 * 液态玻璃着色器（AGSL，Android 13 / API 33+）。
 *
 * 光学模型移植自 LiquidGlass（https://www.shenduzhiyou.com，MIT）：
 *  - 120 设计单位的光学尺度（圆角矩形 SDF、倒角高度场、法线、边缘折射带）；
 *  - 边缘带内的透镜折射（bendCurve = 1.6）与 RGB 色散；
 *  - 中心清晰 / 边缘磨砂的清晰玻璃，或整片磨砂的毛玻璃（blur > 0）；
 *  - 顶部反射、内阴影环带、侧向边缘高光、菲涅尔与底部暖色焦散；
 *  - clear（透明折射玻璃）与 tinted（实色玻璃）两种材质。
 *
 * 只作用于玻璃背景层，文字与图标作为独立内容层绘制在玻璃之上，保持锐利清晰。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
object LiquidGlassShader {

    private const val SHADER = """
uniform shader content;
uniform float2 uSize;
uniform float uUnit;
uniform float uDevicePx;
uniform float2 uHalf;
uniform float uRadius;
uniform float uBevel;
uniform float uEdgeBand;
uniform float uBendCurve;
uniform float uRefract;
uniform float uDisp;
uniform float uBlur;
uniform float uEdgeBlur;
uniform float uTextured;
uniform float uTintAlpha;
uniform float uSaturation;
uniform float uEdgeClear;
uniform float4 uTintColor;
uniform float4 uSurface;
uniform float uRim;
uniform float uRimWidth;
uniform float uFresnel;
uniform float uInner;
uniform float uTopRefl;
uniform float uTopBase;
uniform float uCaustic;

float sdRoundBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r, r);
    return length(max(q, float2(0.0, 0.0))) + min(max(q.x, q.y), 0.0) - r;
}

float heightAt(float2 p, float bevel) {
    float t = pow(clamp(-sdRoundBox(p, uHalf, uRadius) / bevel, 0.0, 1.0), 1.0 / 1.4);
    return sqrt(1.0 - (1.0 - t) * (1.0 - t));
}

float4 tap(float2 d) {
    float2 px = clamp(d * uUnit, float2(0.5, 0.5), uSize - float2(0.5, 0.5));
    half4 c = content.eval(px);
    return float4(c.r, c.g, c.b, c.a);
}

float4 blurred(float2 d, float sigma) {
    float s = max(sigma, 0.0001);
    float2 ax = float2(s, 0.0);
    float2 ay = float2(0.0, s);
    float2 dg = float2(s * 0.7071, s * 0.7071);
    float4 acc = tap(d) * 2.0;
    acc += tap(d + ax) + tap(d - ax) + tap(d + ay) + tap(d - ay);
    acc += (tap(d + dg) + tap(d - dg) + tap(d + float2(-dg.x, dg.y)) + tap(d + float2(dg.x, -dg.y))) * 0.7;
    return acc / 8.8;
}

float3 dim3(float3 k) {
    return pow(clamp(k, float3(0.0, 0.0, 0.0), float3(1.0, 1.0, 1.0)), float3(1.0 / 2.2, 1.0 / 2.2, 1.0 / 2.2));
}

half4 main(float2 coord) {
    float2 local = coord / uUnit - uHalf;
    float d = sdRoundBox(local, uHalf, uRadius);
    float aa = max(0.75 / uUnit, 0.2);
    float mask = 1.0 - smoothstep(-aa, aa, d);
    if (mask <= 0.001) {
        return half4(0.0, 0.0, 0.0, 0.0);
    }

    float e = 1.25;
    float h = heightAt(local, uBevel);
    float gx = heightAt(local + float2(e, 0.0), uBevel) - h;
    float gy = heightAt(local + float2(0.0, e), uBevel) - h;
    float2 grad = float2(gx, gy) / e;
    float2 dir = normalize(float2(
        sdRoundBox(local + float2(e, 0.0), uHalf, uRadius) - d,
        sdRoundBox(local + float2(0.0, e), uHalf, uRadius) - d
    ) + float2(0.000001, 0.000001));
    float depth = clamp(1.0 - h, 0.0, 1.0);
    float edge = 1.0 - smoothstep(0.0, uBevel * uEdgeBand, -d);
    float normalZ = 1.0 / sqrt(1.0 + dot(grad * 42.0, grad * 42.0));

    float3 glass = float3(0.0, 0.0, 0.0);
    if (uTextured > 0.5) {
        float bendEdge = clamp(edge, 0.0, 1.0);
        float2 bend = -dir * uRefract * pow(bendEdge, uBendCurve);
        float split = uDisp * 0.35;
        float sigma = max(uBlur, uEdgeBlur * pow(bendEdge, 1.3));
        float2 base = uHalf + local;
        if (sigma > 0.3) {
            if (split > 0.004) {
                float4 cr = blurred(base + bend * (1.0 + split), sigma);
                float4 cg = blurred(base + bend, sigma);
                float4 cb = blurred(base + bend * (1.0 - split), sigma);
                glass = float3(cr.r, cg.g, cb.b);
            } else {
                float4 c0 = blurred(base + bend, sigma);
                glass = float3(c0.r, c0.g, c0.b);
            }
        } else {
            if (split > 0.004) {
                glass = float3(
                    tap(base + bend * (1.0 + split)).r,
                    tap(base + bend).g,
                    tap(base + bend * (1.0 - split)).b
                );
            } else {
                float4 c0 = tap(base + bend);
                glass = float3(c0.r, c0.g, c0.b);
            }
        }
        if (abs(uSaturation - 1.0) > 0.001) {
            float l = dot(glass, float3(0.2126, 0.7152, 0.0722));
            glass = max(mix(float3(l, l, l), glass, uSaturation), float3(0.0, 0.0, 0.0));
        }
        glass = mix(glass, float3(uTintColor.r, uTintColor.g, uTintColor.b), clamp(uTintAlpha, 0.0, 1.0));
    } else {
        glass = mix(float3(uSurface.r, uSurface.g, uSurface.b), float3(uTintColor.r, uTintColor.g, uTintColor.b), 1.0 - edge * uEdgeClear);
    }

    // 顶部反射
    float nx = local.x / max(uHalf.x, 0.5);
    float ny = local.y / max(uHalf.y, 0.5);
    float top = ((1.0 - smoothstep(-0.05, 0.75, ny)) * (1.0 - nx * 0.12) * uTopRefl * 0.6 + uTopBase);
    glass *= dim3(float3(1.0, 1.0, 1.0) - float3(1.0, 1.0, 0.72) * top);

    // 内阴影：贴近边缘的宽暗带 + 左侧深环
    float up = clamp(-dir.y, 0.0, 1.0);
    float right = clamp(dir.x, 0.0, 1.0);
    float left = clamp(-dir.x, 0.0, 1.0);
    float down = clamp(dir.y, 0.0, 1.0);
    float innerBand = smoothstep(uBevel * -0.19, uBevel * -0.024, d);
    glass *= dim3(float3(1.0, 1.0, 1.0) - float3(1.0, 1.0, 1.0) * innerBand * (up + left * 0.6 + right * 0.3 + down * 0.15) * uInner * 2.2);
    float deepBand = smoothstep(uBevel * -0.73, uBevel * -0.13, d);
    glass *= dim3(float3(1.0, 1.0, 1.0) - float3(1.0, 1.0, 1.0) * deepBand * left * uInner * 2.0);
    float hx = (d + uBevel * 0.45) / (uBevel * 0.26);
    float ring = exp(-hx * hx);
    glass *= dim3(float3(1.0, 1.0, 1.0) - float3(1.0, 1.0, 1.0) * ring * (right * 0.9 + up * 0.5 + left * 0.4 + down * 0.3) * uInner * 1.5);

    // 边缘高光 + 菲涅尔（静止光来自上方，侧缘 studio 受光）
    float fresnel = pow(clamp(1.0 - normalZ, 0.0, 1.0), 6.0);
    float rimW = max(uDevicePx * 1.1, 1.0) * uRimWidth;
    float rimLine = 1.0 - smoothstep(0.0, rimW * 1.6, abs(d + rimW * 1.8));
    float fall = exp(-(local.y / 30.0) * (local.y / 30.0));
    float studio = right * right * fall * 0.9 + down * down * 0.2 + left * left * 0.55;
    glass += float3(1.0, 1.0, 1.0) * (rimLine * studio * uRim + fresnel * right * uFresnel);

    // 底部暖色焦散
    glass += float3(1.0, 0.92, 0.86) * smoothstep(0.72, 0.98, depth) * down * uCaustic;

    float3 outc = clamp(glass, float3(0.0, 0.0, 0.0), float3(1.0, 1.0, 1.0));
    return half4(half(outc.r), half(outc.g), half(outc.b), half(mask));
}
"""

    /**
     * 创建参考 LiquidGlass 光学模型的 AGSL 玻璃效果。
     * 尺寸单位均为像素；色散、刻度按参考默认值换算为 120 设计单位尺度。
     */
    fun createLiquidEffect(
        width: Float,
        height: Float,
        cornerRadiusPx: Float,
        density: Float,
        textured: Boolean,
        tintColor: Color,
        tintAlpha: Float,
        surfaceColor: Color,
        refraction: Float,
        dispersion: Float,
        blurPx: Float,
        saturation: Float,
        strength: Float,
        edgeClear: Float,
        rimTune: Float,
        rimWidth: Float,
        fresnelTune: Float,
        innerTune: Float,
        reflectionTune: Float,
        causticTune: Float
    ): ComposeRenderEffect? {
        if (width <= 1f || height <= 1f) return null
        return runCatching {
            val unitPx = (height / 120f).coerceAtLeast(0.001f)
            val halfX = width * 0.5f / unitPx
            val halfY = height * 0.5f / unitPx
            val radius = (cornerRadiusPx / unitPx).coerceIn(0f, minOf(halfX, halfY))
            val bevel = minOf(50.4f, radius * 1.2f).coerceAtLeast(2f)
            val edgeBlurDesign = (0.8f * density) / unitPx
            val blurDesign = blurPx / unitPx

            val shader = RuntimeShader(SHADER)
            shader.setFloatUniform("uSize", width, height)
            shader.setFloatUniform("uUnit", unitPx)
            shader.setFloatUniform("uDevicePx", 1f / unitPx)
            shader.setFloatUniform("uHalf", halfX, halfY)
            shader.setFloatUniform("uRadius", radius)
            shader.setFloatUniform("uBevel", bevel)
            shader.setFloatUniform("uEdgeBand", 0.35f)
            shader.setFloatUniform("uBendCurve", 1.6f)
            shader.setFloatUniform("uRefract", 44f * refraction.coerceAtLeast(0f))
            shader.setFloatUniform("uDisp", dispersion.coerceAtLeast(0f))
            shader.setFloatUniform("uBlur", blurDesign.coerceAtLeast(0f))
            shader.setFloatUniform("uEdgeBlur", edgeBlurDesign.coerceAtLeast(0f))
            shader.setFloatUniform("uTextured", if (textured) 1f else 0f)
            shader.setFloatUniform("uTintAlpha", tintAlpha.coerceIn(0f, 1f))
            shader.setFloatUniform("uSaturation", saturation.coerceAtLeast(0f))
            shader.setFloatUniform("uEdgeClear", edgeClear.coerceIn(0f, 1f))
            shader.setFloatUniform("uTintColor", tintColor.red, tintColor.green, tintColor.blue, 1f)
            shader.setFloatUniform("uSurface", surfaceColor.red, surfaceColor.green, surfaceColor.blue, 1f)
            shader.setFloatUniform("uRim", 0.55f * strength * rimTune)
            shader.setFloatUniform("uRimWidth", rimWidth.coerceAtLeast(0.05f))
            shader.setFloatUniform("uFresnel", 0.02f * strength * fresnelTune)
            shader.setFloatUniform("uInner", 0.1f * strength * innerTune)
            shader.setFloatUniform("uTopRefl", 0.3f * strength * reflectionTune)
            shader.setFloatUniform("uTopBase", 0.02f * strength * reflectionTune)
            shader.setFloatUniform("uCaustic", 0.08f * strength * causticTune)

            android.graphics.RenderEffect
                .createRuntimeShaderEffect(shader, "content")
                .asComposeRenderEffect()
        }.onFailure {
            android.util.Log.w("LiquidGlass", "AGSL shader init failed, fallback to painted glass", it)
        }.getOrNull()
    }
}
