#version 150

uniform sampler2D Sampler0; // _MainTex
uniform sampler2D Sampler1; // _TwistTex (optional 2D UV distortion map)
uniform sampler2D Sampler2; // Scene depth (optional soft particle fade)
uniform sampler2D Sampler3; // _MaskTex (optional opt-in alpha mask)
uniform sampler2D Sampler4; // _DissolveTex (optional opt-in noise dissolve)
uniform sampler2D Sampler5; // _WaveTex (optional opt-in animated wave distortion)
uniform sampler2D Sampler6; // _MotionVectorTex (optional flipbook optical flow)
uniform vec4 ColorModulator;
uniform float uLitMix;
uniform float uTime;
uniform float uHdrScale;
uniform vec4 uFresnelRim;   // rgb + intensity
uniform float uFresnelPower;
uniform vec4 uMainTiling;   // xy = main tiling
uniform vec4 uTwistUv;      // xy = (_TwistScaleX, _TwistScale), zw = twist tiling
uniform vec4 uUvScrollMt;   // xy = main scroll, zw = twist scroll (MSParticle _UVScrollMTSpeed)
uniform vec4 uMsParams;     // x = hasTwistTex, y = todLight, z = softInvFade, w = toneMode (1=aces, 0=none)
uniform vec4 uRevFresnel;   // x = enabled, y = value, z = power, w = intensity
uniform vec2 uViewport;
uniform vec2 uNearFar;
uniform float uTodLuma;
uniform vec4 uVfxFlags;     // x=hasMask, y=hasDissolve, z=hasWave, w=hasMotionVector
uniform vec4 uFlipbook;     // x=cols, y=rows, z=fps, w=mvStrength
uniform vec4 uDissolveWave; // x=dissolveProg, y=edgeWidth, z=waveStrength, w=waveScrollU
uniform vec4 uVfxMode;      // x=premultiplyAlpha, y=onePassLinearHdr, z=irisCompressedDepth, w=dissolveEdgeIntensity
uniform vec4 uDissolveColor;// rgb=edgeColor, a=waveScrollV

in vec2 texCoord0;
in vec4 vertexColor;
in vec3 viewPos;

out vec4 fragColor;

vec3 msSrgbToLinear(vec3 c) {
    return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), c));
}

vec3 msLinearToSrgb(vec3 c) {
    c = max(c, vec3(0.0));
    return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), c));
}

vec3 msAces(vec3 x) {
    x = max(x, vec3(0.0));
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), vec3(0.0), vec3(1.0));
}

float msLinearizeDepth(float d, float nearP, float farP, float irisComp) {
    float z = d * 2.0 - 1.0;
    if (irisComp > 0.5) {
        z = clamp(z / 0.125, -1.0, 1.0);
    }
    return (2.0 * nearP * farP) / max(farP + nearP - z * (farP - nearP), 1e-4);
}

vec4 msSampleFlipbook(vec2 baseUv) {
    float cols = max(1.0, floor(uFlipbook.x + 0.5));
    float rows = max(1.0, floor(uFlipbook.y + 0.5));
    float totalFrames = max(1.0, cols * rows);
    float rawFrame = max(0.0, uTime * max(0.0, uFlipbook.z));
    float idxA = mod(floor(rawFrame), totalFrames);
    float idxB = mod(idxA + 1.0, totalFrames);
    float fracT = fract(rawFrame);
    vec2 cellA = vec2(mod(idxA, cols), floor(idxA / cols));
    vec2 cellB = vec2(mod(idxB, cols), floor(idxB / cols));
    vec2 localF = fract(baseUv);
    vec2 uvA = (cellA + localF) / vec2(cols, rows);
    vec2 uvB = (cellB + localF) / vec2(cols, rows);
    if (uVfxFlags.w > 0.5) {
        vec2 mv = (texture(Sampler6, uvA).rg * 2.0 - 1.0) * uFlipbook.w;
        vec4 sA = texture(Sampler0, uvA - mv * fracT);
        vec4 sB = texture(Sampler0, uvB + mv * (1.0 - fracT));
        return mix(sA, sB, fracT);
    }
    return mix(texture(Sampler0, uvA), texture(Sampler0, uvB), fracT);
}

void main() {
    // MSParticle 2D UV distortion: fract(_Time.z * _UVScrollMTSpeed.zwxy), where _Time.z = 2.0 * t.
    vec4 scroll = fract((uTime * 2.0) * uUvScrollMt.zwxy);
    vec2 twistOff = vec2(0.0);
    if (uMsParams.x > 0.5 && (abs(uTwistUv.x) > 1e-5 || abs(uTwistUv.y) > 1e-5)) {
        vec2 tUv = texCoord0 * uTwistUv.zw + scroll.xy;
        vec2 tSample = texture(Sampler1, tUv).rg;
        twistOff = tSample * uTwistUv.xy;
    }
    vec2 waveOff = vec2(0.0);
    if (uVfxFlags.z > 0.5) {
        vec2 wUv = texCoord0 + vec2(uDissolveWave.w, uDissolveColor.a) * uTime;
        waveOff = (texture(Sampler5, wUv).rg * 2.0 - 1.0) * uDissolveWave.z;
    }
    vec2 mainUv = texCoord0 * uMainTiling.xy + scroll.zw + twistOff + waveOff;
    vec4 tex = (uFlipbook.x > 1.5 || uFlipbook.y > 1.5)
            ? msSampleFlipbook(mainUv)
            : texture(Sampler0, mainUv);
    float effA = tex.a * vertexColor.a * ColorModulator.a;
    if (uVfxFlags.x > 0.5) {
        vec4 mTex = texture(Sampler3, texCoord0);
        effA *= clamp(mTex.r * mTex.a, 0.0, 1.0);
    }
    vec3 dissolveEdgeAdd = vec3(0.0);
    if (uVfxFlags.y > 0.5 && uDissolveWave.x > 1e-4) {
        float noise = texture(Sampler4, texCoord0).r;
        float prog = clamp(uDissolveWave.x, 0.0, 1.0);
        float edgeW = max(uDissolveWave.y, 1e-4);
        effA *= smoothstep(prog - edgeW, prog + edgeW, noise);
        float edgeBand = (1.0 - smoothstep(0.0, edgeW, abs(noise - prog))) * step(1e-4, prog);
        dissolveEdgeAdd = uDissolveColor.rgb * (edgeBand * uVfxMode.w);
    }
    if (effA < (1.0 / 255.0)) {
        discard;
    }

    vec3 N = vec3(0.0, 0.0, 1.0);
    vec3 V = vec3(0.0, 0.0, 1.0);
    bool haveNV = false;
    if (uFresnelRim.a > 1e-4 || uRevFresnel.x > 0.5) {
        vec3 dx = dFdx(viewPos);
        vec3 dy = dFdy(viewPos);
        vec3 nRaw = cross(dx, dy);
        if (dot(nRaw, nRaw) > 1e-12 && dot(viewPos, viewPos) > 1e-12) {
            N = normalize(nRaw);
            V = normalize(-viewPos);
            haveNV = true;
        }
    }

    vec3 rimAdd = vec3(0.0);
    float rfMul = 1.0;
    vec3 rimTint = vec3(1.0);
    if (uRevFresnel.x > 0.5 && haveNV) {
        // MSParticle _ReverseFresnel: alpha *= pow(abs(value - |N.V|), power) * intensity, rgb *= rim_color.
        float nv = abs(dot(N, V));
        float baseF = max(abs(uRevFresnel.y - nv), 1e-4);
        rfMul = clamp(exp2(log2(baseF) * max(0.05, uRevFresnel.z)) * uRevFresnel.w, 0.0, 1.0);
        rimTint = uFresnelRim.rgb;
    } else if (uFresnelRim.a > 1e-4 && haveNV) {
        float rim = pow(clamp(1.0 - abs(dot(N, V)), 0.0, 1.0), max(0.1, uFresnelPower));
        rimAdd = uFresnelRim.rgb * (rim * uFresnelRim.a);
    }

    effA *= rfMul;
    if (uMsParams.z > 1e-4 && uViewport.x > 1.0 && uViewport.y > 1.0) {
        vec2 sUv = clamp(gl_FragCoord.xy / uViewport, vec2(0.0), vec2(1.0));
        float sceneZ = msLinearizeDepth(texture(Sampler2, sUv).r, uNearFar.x, uNearFar.y, uVfxMode.z);
        float fragZ = msLinearizeDepth(gl_FragCoord.z, uNearFar.x, uNearFar.y, uVfxMode.z);
        float softT = clamp((sceneZ - fragZ) * uMsParams.z, 0.0, 1.0);
        effA *= softT * softT * (3.0 - 2.0 * softT);
    }
    if (effA < (1.0 / 255.0)) {
        discard;
    }

    float todMul = mix(1.0, clamp(uTodLuma, 0.3, 1.0), clamp(uMsParams.y, 0.0, 1.0));

    if (uVfxMode.y > 0.5) {
        vec3 linBase = msSrgbToLinear(tex.rgb * rimTint * ColorModulator.rgb) * max(0.0, uHdrScale);
        vec3 linExtra = msSrgbToLinear(max(rimAdd + dissolveEdgeAdd, vec3(0.0)));
        vec3 litMul = (uLitMix < 0.5) ? vec3(1.0) : mix(vec3(1.0), msSrgbToLinear(vertexColor.rgb), uLitMix);
        vec3 linOut = (linBase + linExtra) * litMul * todMul;
        if (uMsParams.w > 0.5) {
            linOut = msLinearToSrgb(msAces(linOut));
        }
        vec3 finalRgb = (uVfxMode.x > 0.5) ? (linOut * effA) : linOut;
        fragColor = vec4(finalRgb, effA);
        return;
    }

    vec4 legacyOut;
    if (uLitMix < 0.5) {
        float hdrScale = max(0.0, uHdrScale);
        if (hdrScale > 1.001) {
            vec3 rawEm = max((tex.rgb * rimTint * ColorModulator.rgb * hdrScale + rimAdd + dissolveEdgeAdd) * todMul, vec3(0.0));
            vec3 mapped;
            if (uMsParams.w > 0.5) {
                mapped = msLinearToSrgb(msAces(msSrgbToLinear(rawEm)));
            } else {
                mapped = rawEm / (vec3(1.0) + rawEm * 0.14);
            }
            float peak = max(rawEm.r, max(rawEm.g, rawEm.b));
            float glowW = clamp(max(peak, effA) * effA, 0.0, 1.0);
            float outA = clamp(effA * max(0.25, min(1.0, peak)), 0.0, 1.0);
            legacyOut = vec4(mapped * glowW, outA);
        } else {
            float rawMask = clamp(max(tex.r, max(tex.g, tex.b)), 0.0, 1.0);
            float m = 0.0;
            vec3 mappedPeak = vec3(0.0);
            if (rawMask > (1.0 / 255.0)) {
                vec3 hdr = max((tex.rgb / rawMask) * rimTint * ColorModulator.rgb * 1.15 * todMul, vec3(0.0));
                float peak = max(hdr.r, max(hdr.g, hdr.b));
                if (peak > 1e-6) {
                    vec3 chroma = hdr / peak;
                    const float knee = 0.72;
                    m = peak <= knee
                            ? peak
                            : knee + (1.0 - knee) * (1.0 - exp(-(peak - knee) / (1.0 - knee)));
                    mappedPeak = clamp(chroma * m, vec3(0.0), vec3(1.0));
                }
            }
            float glowW = rawMask * effA;
            float cMin = min(mappedPeak.r, min(mappedPeak.g, mappedPeak.b));
            float sat = (m - cMin) / max(m, 1e-4);
            float outA = clamp(m * (rawMask * glowW) * mix(0.15, 0.55, sat), 0.0, 0.65);
            legacyOut = vec4(mappedPeak * glowW + (rimAdd + dissolveEdgeAdd) * effA, clamp(outA + length(rimAdd + dissolveEdgeAdd) * effA * 0.25, 0.0, 0.9));
        }
    } else {
        vec3 shade = mix(vec3(1.0), vertexColor.rgb, uLitMix);
        legacyOut = vec4((tex.rgb * rimTint * shade * ColorModulator.rgb + rimAdd + dissolveEdgeAdd) * todMul, effA);
    }
    if (uVfxMode.x > 0.5) {
        legacyOut.rgb *= legacyOut.a;
    }
    fragColor = legacyOut;
}
