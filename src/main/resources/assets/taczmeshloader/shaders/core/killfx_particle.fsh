#version 150

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform float uAlphaMode;

in vec2 texCoord0;
in vec4 vertexColor;
in float vHdrGain;

out vec4 fragColor;

vec3 tonemapHuePreserving(vec3 hdr) {
    vec3 c = max(hdr, vec3(0.0));
    float peak = max(c.r, max(c.g, c.b));
    if (peak <= 1e-6) {
        return vec3(0.0);
    }
    vec3 chroma = c / peak;
    const float knee = 0.72;
    float mapped = peak <= knee
            ? peak
            : knee + (1.0 - knee) * (1.0 - exp(-(peak - knee) / (1.0 - knee)));
    return clamp(chroma * mapped, vec3(0.0), vec3(1.0));
}

vec3 neutralizeWarmSpriteForCoolTint(vec3 texRgb, vec3 tintRgb) {
    float luma = dot(texRgb, vec3(0.2126, 0.7152, 0.0722));
    float neutralVal = mix(luma, max(texRgb.r, max(texRgb.g, texRgb.b)), 0.45);
    float rSafe = max(tintRgb.r, 1e-4);
    float coolBlue = smoothstep(0.68, 0.85, tintRgb.b / rSafe);
    float coolGreen = smoothstep(0.98, 1.08, tintRgb.g / rSafe);
    float texWarmth = smoothstep(0.08, 0.35, (texRgb.r - texRgb.b) / max(texRgb.r, 1e-4));
    float neutralWeight = max(coolBlue, coolGreen) * texWarmth;
    return mix(texRgb, vec3(neutralVal), neutralWeight);
}

void main() {
    vec4 tex = texture(Sampler0, texCoord0);
    vec4 vCol = vertexColor * ColorModulator;
    float gain = clamp(vHdrGain, 0.0, 8.0);

    if (uAlphaMode < 0.5) {
        if (tex.a * vCol.a < (1.0 / 255.0)) {
            discard;
        }
        float rgbPeak = max(tex.r, max(tex.g, tex.b));
        float edgeMask = smoothstep(1.0 / 255.0, 5.0 / 255.0, max(rgbPeak, tex.a))
                       * smoothstep(1.0 / 255.0, 5.0 / 255.0, tex.a);
        if (edgeMask <= 1e-4) {
            discard;
        }
        float straightScale = min(1.0, tex.a / max(rgbPeak, 1e-4));
        vec3 baseTex = tex.rgb * straightScale;
        vec3 cleanTex = neutralizeWarmSpriteForCoolTint(baseTex, vCol.rgb);
        float rawMask = clamp(max(cleanTex.r, max(cleanTex.g, cleanTex.b)), 0.0, 1.0);
        if (rawMask <= (1.0 / 255.0)) {
            discard;
        }
        vec3 texChroma = cleanTex / max(rawMask, 1e-4);
        vec3 mappedPeak = tonemapHuePreserving(texChroma * vCol.rgb * gain);
        float glowProfile = mix(rawMask * rawMask, rawMask, 0.42);
        float w = vCol.a * edgeMask;
        float emitWeight = glowProfile * w;
        float cMax = max(mappedPeak.r, max(mappedPeak.g, mappedPeak.b));
        float cMin = min(mappedPeak.r, min(mappedPeak.g, mappedPeak.b));
        float sat = (cMax - cMin) / max(cMax, 1e-4);
        float coreOcc = rawMask * rawMask * w;
        float outA = clamp(cMax * coreOcc * mix(0.18, 0.65, sat), 0.0, 0.78);
        fragColor = vec4(mappedPeak * emitWeight, outA);
    } else {
        float effA = clamp(tex.a * vCol.a, 0.0, 1.0);
        if (effA < (1.0 / 255.0)) {
            discard;
        }
        vec3 cleanTex = neutralizeWarmSpriteForCoolTint(tex.rgb, vCol.rgb);
        vec3 mappedRgb = tonemapHuePreserving(cleanTex * vCol.rgb * gain);
        fragColor = vec4(mappedRgb * effA, effA);
    }
}
