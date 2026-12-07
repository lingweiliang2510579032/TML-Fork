#version 150

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
uniform sampler2D Sampler3;
uniform sampler2D Sampler4;
uniform sampler2D Sampler5;

uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

uniform int DissolveMode;
uniform int DissolveSubMode;
uniform vec4 DissolveParams; // x=control, y=edgeWidth, z=fxTime, w=alphaCutoff
uniform vec4 CeilParams;     // x=ceilValue, y=ceilStrength, z=ceilPow, w=patternSpeed
uniform vec4 UvTransform;    // xy=scale, zw=offset -> origUV
uniform vec4 SweepPlane;     // xyz,w
uniform int SweepSource;     // 0=modelRestPos, 1=origUV
uniform vec4 SweepFlags;     // x=clampCoord01, y=maskChannel, z=gridGlowStrength, w=hasGridGlow
uniform vec3 EdgeColor1;
uniform vec3 EdgeColor2;
uniform vec4 GridColor;      // rgb=color, w=tileScale

in vec2 vTexCoord0;
in vec3 vModelRestPos;
in vec4 vVertexColor;
in vec3 vLitTint;
in float vFogDist;

out vec4 fragColor;

float pickChannel(vec4 v, int ch) {
    if (ch == 0) return v.r;
    if (ch == 1) return v.g;
    if (ch == 2) return v.b;
    return v.a;
}

void main() {
    vec4 baseTex = texture(Sampler0, vTexCoord0) * vVertexColor * ColorModulator;
    float cutoff = DissolveParams.w;

    if (DissolveMode == 0) {
        if (baseTex.a < 0.1) discard;
        fragColor = vec4(baseTex.rgb * vLitTint, 1.0);
        return;
    }

    vec2 origUV = vTexCoord0 * UvTransform.xy + UvTransform.zw;
    vec2 safeUV = clamp(origUV, vec2(0.0005), vec2(0.9995));
    float control = DissolveParams.x;
    float edgeW = DissolveParams.y;
    float fxTime = DissolveParams.z;
    int maskCh = int(SweepFlags.y + 0.5);

    vec3 hdrEdge = vec3(0.0);

    if (DissolveMode == 1) {
        float n = clamp(texture(Sampler1, fract(origUV)).r, 0.0, 1.0);
        float maskVal = pickChannel(texture(Sampler2, safeUV), maskCh);
        float maskGate = clamp(maskVal * 5.0, 0.0, 1.0);

        float a = (control > n) ? 1.0 : 0.0;
        float h = (control > (n + edgeW)) ? 1.0 : 0.0;
        float opacity = baseTex.a * mix(1.0, a * maskVal, maskGate);
        if (opacity < cutoff) discard;

        float gridScale = max(CeilParams.x, 1.0);
        vec2 q = ceil(origUV * gridScale) / gridScale;
        vec2 n1 = texture(Sampler3, fract(q + fxTime * vec2(0.1, 0.1))).rg;
        vec2 n2 = texture(Sampler3, fract(q + vec2(0.118, 0.66) + fxTime * vec2(-0.1, 0.1))).rg;
        vec2 u = n1 + n2;
        vec3 cn1 = pow(max(abs(texture(Sampler4, fract(u)).rgb), vec3(1e-6)), vec3(4.0));
        vec3 cn2 = texture(Sampler4, fract(3.0 * origUV)).rgb;
        hdrEdge = maskGate * abs(5.0 * EdgeColor1 * (h - a)) * 20.0 * cn1 * EdgeColor2 * cn2;
    } else if (DissolveMode == 2) {
        vec2 gridUV = ceil(origUV * CeilParams.x) * 0.025;
        vec2 panUV = fract(gridUV + (CeilParams.w * fxTime) * vec2(1.0, 1.0));
        float ceilNoise = clamp(texture(Sampler1, panUV).r, 0.0, 1.0);
        float blockWave = pow(ceilNoise, CeilParams.z) * CeilParams.y * 0.2;

        float rawCoord = (SweepSource == 1)
            ? (SweepPlane.x * origUV.x + SweepPlane.y * origUV.y + SweepPlane.w)
            : dot(vec4(vModelRestPos, 1.0), SweepPlane);
        float baseCoord = (SweepFlags.x > 0.5) ? clamp(rawCoord, 0.0, 1.0) : rawCoord;

        if (DissolveSubMode == 0) {
            float coord = baseCoord + blockWave;
            float keep0 = (coord < control) ? 1.0 : 0.0;
            float keep1 = ((coord + edgeW) < control) ? 1.0 : 0.0;
            if (baseTex.a * keep0 < cutoff) discard;
            float band = abs(keep1 - keep0);
            hdrEdge = EdgeColor1 * band;
        } else if (DissolveSubMode == 1) {
            float coord = baseCoord + blockWave;
            float hide0 = (coord < control) ? 1.0 : 0.0;
            float hide1 = ((coord + edgeW) < control) ? 1.0 : 0.0;
            float keep = 1.0 - hide1;
            if (baseTex.a * keep < cutoff) discard;
            float band = abs(hide1 - hide0);
            hdrEdge = EdgeColor1 * band;
        } else if (DissolveSubMode == 2) {
            float hideMask = pickChannel(texture(Sampler2, safeUV), maskCh);
            float coord = baseCoord * hideMask + blockWave;
            float appear0 = (coord < control) ? hideMask : 0.0;
            float appear1 = ((coord + edgeW) < control) ? hideMask : 0.0;
            float opacity = baseTex.a * clamp((1.0 - hideMask) + appear0, 0.0, 1.0);
            if (opacity < cutoff) discard;
            float band = abs(appear1 - appear0) * step(0.1, hideMask);
            hdrEdge = EdgeColor1 * band;
        } else {
            float m = pickChannel(texture(Sampler2, safeUV), maskCh);
            float coord = baseCoord + blockWave;
            float mk0 = (coord < control) ? m : 0.0;
            float mk1 = ((coord + edgeW) < control) ? m : 0.0;
            float opacity = baseTex.a * clamp((1.0 - m) + mk0, 0.0, 1.0);
            if (opacity < cutoff) discard;
            hdrEdge = EdgeColor1 * abs(mk1 - mk0);
        }

        if (SweepFlags.w > 0.5 && SweepFlags.z > 0.001) {
            float tile = texture(Sampler3, fract(origUV * GridColor.w + vec2(0.0, -0.08 * fxTime))).r;
            float grad = pow(clamp(texture(Sampler4, safeUV).r, 0.0, 1.0), 1.5);
            float edgeGlowMask = pow(clamp(texture(Sampler5, safeUV).r, 0.0, 1.0), 3.0);
            hdrEdge += GridColor.rgb * SweepFlags.z * (tile * grad * 2.6 + edgeGlowMask * 0.65);
        }
    }

    vec3 litBase = baseTex.rgb * vLitTint;
    vec3 mappedEdge = hdrEdge / (vec3(1.0) + max(hdrEdge, vec3(0.0)));
    vec3 outRgb = clamp(litBase + mappedEdge, 0.0, 1.0);

    if (FogEnd > FogStart && FogColor.a > 0.0) {
        float fogFactor = clamp((FogEnd - vFogDist) / (FogEnd - FogStart), 0.0, 1.0);
        outRgb = mix(FogColor.rgb, outRgb, 1.0 - (1.0 - fogFactor) * FogColor.a);
    }

    fragColor = vec4(outRgb, 1.0);
}
