#version 150
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
uniform sampler2D FxHeldDepth;
uniform mat4 FxToHandClip;
uniform vec2 FxHandDepthRange;
uniform float FxHandDepthMin;
uniform float FxHandDepthMax;
uniform float FxHeldOcclusion;
uniform float FxGunOcclusion;
uniform int MaterialOperation;
uniform float TextureScale;
uniform float TexturePower;
uniform int TextureSrgb;
uniform int LdrOutput;
in vec4 sourceColor;
in vec2 texCoord;
in vec3 vViewPos;
in vec4 vClipPos;
in vec3 vViewNormal;
in float vBevel;
flat in vec2 vFacetDir;
flat in ivec2 atlas;
flat in int frameIndex;
flat in float frameMix;
flat in float meshAge;
flat in float meshSeed;
out vec4 fragColor;

vec3 linearToSrgb(vec3 c) {
    c = max(c, vec3(0.0));
    return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), c));
}

vec4 tonemapForLdr(vec4 hdrColor) {
    vec3 rgb = max(hdrColor.rgb, vec3(0.0));
    float a = clamp(hdrColor.a, 0.0, 1.0);
    float peak = max(rgb.r, max(rgb.g, rgb.b));
    if (peak <= 1e-6) {
        return vec4(0.0, 0.0, 0.0, a);
    }
    // Preserve authored chromaticity across arbitrary UE4 HDR boosts (e.g. [5000, 210, 742] magenta lightning)
    // while applying a smooth soft-shoulder luminance curve and subtle incandescent filament lift at dense centers.
    vec3 chroma = rgb / peak;
    float mappedPeak = 1.0 - exp(-peak);
    float hot = 0.22 * clamp(log2(max(peak, 1.0)) / 11.0, 0.0, 1.0) * smoothstep(0.65, 1.0, a);
    vec3 linearMapped = mix(chroma, vec3(1.0), hot) * mappedPeak;
    return vec4(clamp(linearToSrgb(linearMapped), vec3(0.0), vec3(1.0)), a);
}

// Multi-map unlit mesh blend graph (MaterialOperation == 4).
// Linear input textures; no additional sRGB transform. One seed is retained per particle.
vec4 sourceMeshBlendDynamic(float normalizedAge, float uniform01) {
    float t = clamp(normalizedAge, 0.0, 1.0);
    vec2 rRange = t <= 0.5
        ? mix(vec2(1.0), vec2(0.20000000298023224, 0.5), t / 0.5)
        : mix(vec2(0.20000000298023224, 0.5), vec2(0.0), (t - 0.5) / 0.5);
    const float bKnot = 0.05000000074505806;
    float b = t <= bKnot
        ? mix(0.6000000238418579, 0.10000000149011612, t / bKnot)
        : mix(0.10000000149011612, 0.0, (t - bKnot) / (1.0 - bKnot));
    const float aKnot = 0.20000000298023224;
    float a = t <= aKnot ? mix(0.6000000238418579, -1.0, t / aKnot) : -1.0;
    return vec4(mix(rRange.x, rRange.y, uniform01), 1.0 - t, b, a);
}

vec4 sourceMeshBlend(vec2 uv, vec4 particleColor, vec4 dynamic4) {
    // Smoke/light use periodic source UVs; these private textures retain default repeat addressing.
    float smokeBase = texture(Sampler0, fract(uv)).r;
    float smokeTiled = texture(Sampler0, fract(uv * vec2(8.0, 1.0))).r;
    float add9 = smokeBase + smokeTiled;
    float add8 = dynamic4.r + smokeBase;
    float if6 = add9 >= dynamic4.g ? 1.0 : dynamic4.r;
    float if5 = add9 < add8 ? if6 : 0.0;
    vec2 lightUV = uv * vec2(5.0, 1.0) + vec2(dynamic4.b, 0.0);
    vec4 light = texture(Sampler1, fract(lightUV));
    vec3 multiply20 = light.rgb * if5;
    vec3 emissive = multiply20 * particleColor.rgb;
    vec2 scanUV = vec2(uv.x + dynamic4.a, uv.y * 8.0);
    // Emulate source clamp-to-edge without changing the shared GL texture object's wrap state.
    vec2 edge = 0.5 / vec2(textureSize(Sampler2, 0));
    vec3 scan = texture(Sampler2, clamp(scanUV, edge, vec2(1.0) - edge)).rgb;
    vec3 opacityVector = clamp(multiply20 * (light.a * if6 * particleColor.a * scan), vec3(0.0), vec3(1.0));
    // Candidate inherited ConstantClamp [0,1] and scalar input truncation to .r.
    // Keep straight-alpha source RGB; do not fold opacity into HDR colour.
    return vec4(emissive, opacityVector.r);
}

vec4 sourceSample(vec2 uv) {
    vec4 value = texture(Sampler0, uv);
    if (TextureSrgb != 0) value.rgb = mix(value.rgb / 12.92,
            pow((value.rgb + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), value.rgb));
    return value;
}

void main() {
    if (MaterialOperation == 7) {
        vec4 h = texture(Sampler0, texCoord);
        if (h.a * sourceColor.a < 0.1) discard;
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }
    if (MaterialOperation == 8) {
        vec2 screenUV = (vClipPos.xy / max(vClipPos.w, 1e-4)) * 0.5 + 0.5;
        vec3 N = dot(vViewNormal, vViewNormal) > 1e-8 ? normalize(vViewNormal) : vec3(0.0, 0.0, 1.0);
        vec4 det = texture(Sampler0, texCoord);

        float bevelMask = smoothstep(0.45, 0.88, vBevel);
        vec2 microN = (det.gb - 0.5) * 0.006;
        vec2 refractVec = (N.xy * 0.022 + vFacetDir * (0.012 + 0.010 * meshSeed) + microN)
                        * TextureScale * mix(1.0, 1.55, bevelMask);
        vec2 dispVec = refractVec * (0.11 + 0.14 * bevelMask) + vec2(0.0018, -0.0010) * (0.4 + bevelMask);

        vec2 uvR = clamp(screenUV + refractVec + dispVec, vec2(0.002), vec2(0.998));
        vec2 uvG = clamp(screenUV + refractVec,           vec2(0.002), vec2(0.998));
        vec2 uvB = clamp(screenUV + refractVec - dispVec, vec2(0.002), vec2(0.998));
        vec3 refracted = vec3(
            texture(Sampler1, uvR).r,
            texture(Sampler1, uvG).g,
            texture(Sampler1, uvB).b
        );

        vec3 L1 = normalize(vec3(0.45, 0.72, 0.53));
        vec3 L2 = normalize(vec3(-0.62, 0.30, 0.72));
        float ndotv = clamp(abs(N.z), 0.0, 1.0);
        float fresnel = pow(1.0 - ndotv, 3.2);
        float spec1 = pow(max(0.0, dot(N, L1)), 36.0);
        float spec2 = pow(max(0.0, dot(N, L2)), 24.0);

        vec3 shardTint = mix(vec3(0.86, 0.54, 0.68), vec3(0.62, 0.70, 0.90), meshSeed);
        float absorption = mix(0.66, 0.78, ndotv);
        vec3 glassBody = refracted * mix(vec3(1.0), shardTint, 0.46) * absorption;

        float sheenMask = clamp(det.r * 0.55 + fresnel * 0.50, 0.0, 1.0);
        vec3 mirrorSheen = mix(vec3(0.95, 0.36, 0.62), vec3(0.74, 0.86, 1.0), meshSeed) * (sheenMask * 0.24);

        float bevelLit = clamp(0.35 + 0.65 * max(dot(N, L1), dot(N, L2)), 0.0, 1.0);
        glassBody *= mix(1.0, mix(0.28, 0.85, bevelLit), bevelMask * 0.90);
        vec3 bevelRim = mix(vec3(1.0, 0.52, 0.76), vec3(0.82, 0.94, 1.0), meshSeed);
        vec3 edgeHighlight = mix(bevelRim, vec3(1.0, 0.97, 1.0), 0.50) * (bevelMask * (0.28 + 0.62 * bevelLit));

        vec3 facetGlint = vec3(1.0, 0.96, 1.0) * (spec1 * 0.55 + spec2 * 0.28)
                        + bevelRim * (det.r * 0.22 + det.a * bevelMask * 0.26);

        vec3 finalRgb = clamp(glassBody + mirrorSheen + edgeHighlight + facetGlint, 0.0, 1.0);
        float finalAlpha = clamp(sourceColor.a * mix(0.88, 0.98, bevelMask), 0.0, 1.0);
        fragColor = vec4(finalRgb, finalAlpha);
        return;
    }
    vec4 outColor;
    if (MaterialOperation == 4) {
        outColor = sourceMeshBlend(texCoord, sourceColor, sourceMeshBlendDynamic(meshAge, meshSeed));
    } else {
        vec4 texel = sourceSample(texCoord);
        if (frameMix > 0.0 && frameIndex + 1 < atlas.x * atlas.y) {
            ivec2 cell = ivec2(frameIndex % atlas.x, frameIndex / atlas.x);
            ivec2 nextCell = ivec2((frameIndex + 1) % atlas.x, (frameIndex + 1) / atlas.x);
            texel = mix(texel, sourceSample(texCoord + vec2(nextCell - cell) / vec2(atlas)), frameMix);
        }
        const float blackFloor = 2.0 / 255.0;
        const float invFloorSpan = 255.0 / 253.0;
        vec3 cleanRgb = max(vec3(0.0), (texel.rgb - vec3(blackFloor)) * invFloorSpan);
        float cleanR = max(0.0, (texel.r - blackFloor) * invFloorSpan);
        float cleanA = texel.a <= blackFloor ? 0.0 : (texel.a - blackFloor) * invFloorSpan;
        if (MaterialOperation == 1) {
            float shapedR = pow(cleanR, TexturePower) * TextureScale;
            outColor = vec4(sourceColor.rgb, clamp(shapedR, 0.0, 1.0) * sourceColor.a);
        } else if (MaterialOperation == 2) {
            outColor = vec4(pow(max(vec3(0.0), cleanRgb * TextureScale), vec3(TexturePower)) * sourceColor.rgb, sourceColor.a);
        } else if (MaterialOperation == 3) {
            outColor = vec4(cleanRgb * TextureScale * sourceColor.rgb, 1.0);
        } else {
            vec3 shapedRgb = (TextureScale != 1.0 || TexturePower != 1.0)
                    ? pow(cleanRgb, vec3(TexturePower)) * TextureScale
                    : cleanRgb;
            outColor = vec4(shapedRgb * sourceColor.rgb, cleanA * sourceColor.a);
        }
    }
    if (FxGunOcclusion > 0.0 && FxHeldOcclusion > 0.0) {
        vec4 handClip = FxToHandClip * vec4(vViewPos, 1.0);
        if (handClip.w > 0.0) {
            vec3 ndc = handClip.xyz / handClip.w;
            vec2 handUV = ndc.xy * 0.5 + 0.5;
            if (all(greaterThanEqual(handUV, vec2(0.0))) && all(lessThanEqual(handUV, vec2(1.0)))
                    && ndc.z >= -1.0 && ndc.z <= 1.0) {
                float particleDepth = mix(FxHandDepthRange.x, FxHandDepthRange.y, ndc.z * 0.5 + 0.5);
                float surfaceDepth = texture(FxHeldDepth, handUV).r;
                if (surfaceDepth >= FxHandDepthMin && surfaceDepth < FxHandDepthMax && particleDepth > surfaceDepth + 0.000015) {
                    outColor.a *= 1.0 - FxHeldOcclusion;
                    if (outColor.a <= 0.001) discard;
                }
            }
        }
    }
    if (LdrOutput != 0) {
        fragColor = tonemapForLdr(outColor);
    } else {
        vec3 rgb = clamp(outColor.rgb, vec3(0.0), vec3(65000.0));
        fragColor = vec4(rgb, clamp(outColor.a, 0.0, 1.0));
    }
}
