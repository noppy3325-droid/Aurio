package jp.noppy.lumamusic.ui

import androidx.compose.ui.unit.dp
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.effects.runtimeShaderEffect

/** The source is a live, position-aligned recording of the page behind this surface. */
internal fun BackdropEffectScope.glassOptics(
    radius: Float,
    dark: Boolean,
    highQuality: Boolean,
    selection: Boolean,
    press: Float,
    effects: GlassEffects,
    protectForeground: Boolean,
) {
    if (!effects.refraction && !effects.highlight && !effects.tint) return
    val rim = (if (selection) 8.6f else 7.2f + press).dp.toPx()
    val shift = (if (selection) 6.7f else 4.5f + press).dp.toPx()
    val quality = if (highQuality) 1.16f else 1f
    runtimeShaderEffect("AurioGlassOptics", GlassShader, "scene") {
        setFloatUniform("extent", size.width, size.height)
        setFloatUniform("inset", padding, padding)
        setFloatUniform("radius", radius)
        setFloatUniform("rimWidth", rim)
        setFloatUniform("travel", if (effects.refraction) shift * quality else 0f)
        setFloatUniform("rimLight", if (effects.highlight) .23f + .05f * press else 0f)
        setFloatUniform("glintWidth", .9f.dp.toPx())
        setFloatUniform("adaptive", if (effects.tint) 1f else 0f)
        setFloatUniform("darkSurface", if (dark) 1f else 0f)
        setFloatUniform("selectionDepth", if (selection) 1f else 0f)
        setFloatUniform("foregroundProtection", if (protectForeground) 1f else 0f)
        setFloatUniform("contrastStep", 9.dp.toPx())
    }
}

// Rounded-rectangle distance and its local normal determine how far a ray
// bends. The optical centre samples the original coordinates. The rim applies
// a soft displacement inward and catches light on the upper-left side.
private const val GlassShader = """
    uniform shader scene;
    uniform float2 extent;
    uniform float2 inset;
    uniform float radius;
    uniform float rimWidth;
    uniform float travel;
    uniform float rimLight;
    uniform float glintWidth;
    uniform float adaptive;
    uniform float darkSurface;
    uniform float selectionDepth;
    uniform float foregroundProtection;
    uniform float contrastStep;

    half4 main(float2 pixel) {
        float2 centre = extent * 0.5;
        float2 position = pixel - inset - centre;
        float2 box = abs(position) - (centre - radius);
        float2 corner = max(box, 0.0);
        float cornerLength = length(corner);
        float distanceInside = radius - cornerLength - min(max(box.x, box.y), 0.0);
        float2 nearestSide = box.x > box.y ? float2(1.0, 0.0) : float2(0.0, 1.0);
        float2 normal = sign(position) * (cornerLength > 0.001 ? corner / cornerLength : nearestSide);
        float edge = 1.0 - smoothstep(0.0, rimWidth, distanceInside);
        float2 samplePoint = pixel - normal * (travel * edge);
        float2 low = float2(0.5);
        float2 high = max(low, inset * 2.0 + extent - 0.5);
        half4 ray = scene.eval(clamp(samplePoint, low, high));
        float3 colour = ray.rgb / max(ray.a, 0.001);
        float3 weights = float3(0.2126, 0.7152, 0.0722);
        float luminance = dot(colour, weights);

        if (adaptive > 0.5) {
            // Correct the tones closest to the foreground ink. Preserve more
            // of the source in compatible tones and saturated artwork.
            float largest = max(colour.r, max(colour.g, colour.b));
            float smallest = min(colour.r, min(colour.g, colour.b));
            float chroma = smoothstep(0.08, 0.46, largest - smallest);
            float depth = clamp(position.y / extent.y + 0.5, 0.0, 1.0);
            if (darkSurface > 0.5) {
                float energy = dot(colour * colour, weights);
                float limit = mix(0.117, 0.155, chroma);
                float scale = sqrt(min(1.0, (0.075 + energy * (limit - 0.075)) / max(energy, 0.001)));
                colour = mix(colour * scale, float3(1.0), mix(0.014, 0.009, depth));
            } else {
                float lowTone = 1.0 - smoothstep(0.24, 0.86, luminance);
                colour = mix(colour, float3(1.0), mix(0.52, 0.42, chroma) * lowTone);
                colour *= 1.0 - mix(0.024, 0.044, depth);
            }
            colour = min(colour + selectionDepth * mix(0.028, 0.018, depth), float3(1.0));
            if (foregroundProtection > 0.5 && depth > 0.16 && depth < 0.86) {
                float2 neighbourPoint = samplePoint + float2(contrastStep, contrastStep * 0.65);
                half4 neighbour = scene.eval(clamp(neighbourPoint, low, high));
                float adjacentLuminance = dot(neighbour.rgb / max(neighbour.a, 0.001), weights);
                float localContrast = smoothstep(0.09, 0.31, abs(luminance - adjacentLuminance));
                float band = smoothstep(0.16, 0.33, depth) * (1.0 - smoothstep(0.70, 0.86, depth));
                float safeTone = darkSurface > 0.5 ? 0.21 : 0.90;
                colour = mix(colour, float3(safeTone), 0.24 * localContrast * band);
            }
        }

        if (rimLight > 0.0) {
            float rim = 1.0 - smoothstep(0.0, glintWidth, distanceInside);
            float facing = dot(normal, float2(-0.6, -0.8));
            float gleam = clamp(facing, 0.0, 1.0) * (0.91 - 0.54 * luminance);
            float occlusion = clamp(-facing, 0.0, 1.0) * (0.07 + 0.16 * luminance);
            colour = mix(colour, float3(1.0), rimLight * gleam * rim);
            colour *= 1.0 - rimLight * occlusion * rim;
        }
        return half4(half3(colour) * ray.a, ray.a);
    }
"""
