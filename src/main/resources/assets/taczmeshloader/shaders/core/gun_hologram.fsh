#version 150

uniform sampler2D Sampler0;
uniform float FxTime;
uniform vec4 UvScroll;
uniform vec4 UvFlipbook;
uniform vec4 PbrFlipbookWrap;
uniform vec4 HoloTintAlpha;
uniform vec4 HoloScanline;
uniform vec4 HoloGlitch;
uniform vec4 HoloExtra;
uniform vec4 HoloParams2; // x=lodBias, y=parallax

in vec4 vertexColor;
in vec2 localUV;
in vec3 viewPosition;
in vec3 viewNormal;

out vec4 fragColor;

float holoHash(float n) {
    return fract(sin(n) * 43758.5453123);
}

vec2 holoTangentViewDir() {
    vec3 N = dot(viewNormal, viewNormal) > 1e-12 ? normalize(viewNormal) : vec3(0.0, 0.0, 1.0);
    vec3 V = dot(viewPosition, viewPosition) > 1e-12 ? normalize(-viewPosition) : vec3(0.0, 0.0, 1.0);
    vec3 dx = dFdx(viewPosition);
    vec3 dy = dFdy(viewPosition);
    vec2 a = dFdx(localUV);
    vec2 b = dFdy(localUV);
    float d = a.x * b.y - a.y * b.x;
    if (abs(d) <= 1e-10) return vec2(0.0);
    vec3 fallback = abs(N.z) < 0.99 ? normalize(cross(vec3(0.0, 0.0, 1.0), N)) : vec3(1.0, 0.0, 0.0);
    vec3 T = (dx * b.y - dy * a.y) / d;
    vec3 Braw = (-dx * b.x + dy * a.x) / d;
    T = T - N * dot(N, T);
    T = dot(T, T) > 1e-12 ? normalize(T) : fallback;
    vec3 B = cross(N, T);
    if (dot(B, Braw) < 0.0) B = -B;
    float vz = max(abs(dot(N, V)), 0.15);
    return vec2(dot(T, V), dot(B, V)) / vz;
}

vec2 holoCellUV(vec2 rawUv) {
    vec2 uv = rawUv + UvScroll.xy * FxTime + UvScroll.zw;
    float cols = max(1.0, UvFlipbook.x);
    float rows = max(1.0, UvFlipbook.y);
    bool wrapRepeat = PbrFlipbookWrap.x > 0.5;
    bool halfInset = PbrFlipbookWrap.y > 0.5;
    vec2 cellUv = wrapRepeat ? fract(uv) : clamp(uv, vec2(0.0), vec2(1.0));
    if (halfInset) {
        vec2 texSz = max(vec2(textureSize(Sampler0, 0)), vec2(1.0));
        // Reserve 2 px border when mip-bias sampling is enabled so mip levels 1..2 never bleed across cells.
        float borderPx = HoloParams2.x < -1e-4 ? 2.0 : 0.5;
        vec2 pad = min(borderPx / texSz * vec2(cols, rows), vec2(0.49));
        cellUv = clamp(cellUv, pad, vec2(1.0) - pad);
    }
    if (UvFlipbook.z > 0.0 && (cols > 1.0 || rows > 1.0)) {
        float total = max(1.0, min(cols * rows, UvFlipbook.w > 0.0 ? UvFlipbook.w : cols * rows));
        float fidx = floor(mod(max(0.0, FxTime) * UvFlipbook.z, total));
        float col = mod(fidx, cols);
        float row = floor(fidx / cols);
        return (cellUv + vec2(col, row)) / vec2(cols, rows);
    }
    return cellUv;
}

vec4 sampleHoloLinear(vec2 uv) {
    float bias = HoloParams2.x;
    vec4 v = abs(bias) > 1e-4 ? texture(Sampler0, uv, bias) : texture(Sampler0, uv);
    v.rgb = mix(v.rgb / 12.92, pow((v.rgb + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), v.rgb));
    return v;
}

void main() {
    vec2 cellUv = localUV;
    if (abs(HoloParams2.y) > 1e-5) {
        cellUv += holoTangentViewDir() * HoloParams2.y;
    }

    float glitchStrength = max(0.0, HoloGlitch.x);
    float glitchSpeed = max(0.0, HoloGlitch.y);
    if (glitchStrength > 1e-5) {
        float tBand = floor(FxTime * glitchSpeed * 12.0);
        float rowBand = floor(cellUv.y * 28.0);
        float gate = step(0.86, holoHash(rowBand * 17.3 + tBand * 41.7));
        float shift = (holoHash(rowBand * 9.1 + tBand * 23.5) * 2.0 - 1.0) * glitchStrength * gate;
        cellUv.x += shift;
    }

    float rgbShift = HoloScanline.w;
    vec4 center;
    vec3 color;
    float alpha;
    if (abs(rgbShift) > 1e-5) {
        vec2 rUv = holoCellUV(cellUv + vec2(rgbShift, 0.0));
        vec2 gUv = holoCellUV(cellUv);
        vec2 bUv = holoCellUV(cellUv - vec2(rgbShift, 0.0));
        vec4 cR = sampleHoloLinear(rUv);
        center = sampleHoloLinear(gUv);
        vec4 cB = sampleHoloLinear(bUv);
        color = vec3(cR.r, center.g, cB.b);
        alpha = max(center.a, max(cR.a, cB.a) * 0.5);
    } else {
        center = sampleHoloLinear(holoCellUV(cellUv));
        color = center.rgb;
        alpha = center.a;
    }

    if (alpha < (1.0 / 255.0)) discard;
    // Opt-in fwidth edge anti-aliasing (HoloExtra.z > 0) eliminates hard cutout specks at steep angles.
    if (HoloExtra.z > 1e-4) {
        float edgeW = max(fwidth(alpha) * HoloExtra.z, 1e-4);
        alpha = smoothstep(0.05 - edgeW, 0.05 + edgeW, alpha);
        if (alpha < (1.0 / 255.0)) discard;
    }

    float scanDensity = max(0.0, HoloScanline.x);
    float scanSpeed = HoloScanline.y;
    float scanStrength = clamp(HoloScanline.z, 0.0, 1.0);
    float scanMul = 1.0;
    if (scanDensity > 0.0 && scanStrength > 1e-4) {
        float wave = 0.5 + 0.5 * sin((localUV.y * scanDensity + FxTime * scanSpeed) * 6.2831853);
        scanMul = mix(1.0, 0.35 + 0.65 * wave, scanStrength);
    }

    float flickerStrength = clamp(HoloGlitch.z, 0.0, 1.0);
    float flickerMul = 1.0;
    if (flickerStrength > 1e-4) {
        float n = holoHash(floor(FxTime * 24.0) * 13.7);
        flickerMul = mix(1.0, 0.72 + 0.28 * n, flickerStrength);
    }

    float fresnelFade = max(0.0, HoloExtra.x);
    float fadeMul = 1.0;
    if (fresnelFade > 1e-4) {
        vec3 N = dot(viewNormal, viewNormal) > 1e-12 ? normalize(viewNormal) : vec3(0.0, 0.0, 1.0);
        vec3 V = dot(viewPosition, viewPosition) > 1e-12 ? normalize(-viewPosition) : vec3(0.0, 0.0, 1.0);
        float nv = clamp(abs(dot(N, V)), 0.0, 1.0);
        fadeMul = pow(nv, fresnelFade);
    }

    float hdrScale = max(0.0, HoloExtra.y);
    vec3 outLinear = color * HoloTintAlpha.rgb * vertexColor.rgb * scanMul * flickerMul * hdrScale;
    float outA = clamp(alpha * HoloTintAlpha.a * vertexColor.a * fadeMul * scanMul, 0.0, 1.0);
    if (outA < (1.0 / 255.0)) discard;

    if (hdrScale > 1.001) {
        outLinear = outLinear / (vec3(1.0) + outLinear * 0.16);
    }
    vec3 disp = mix(outLinear * 12.92, 1.055 * pow(max(outLinear, vec3(0.0)), vec3(1.0 / 2.4)) - 0.055,
                    step(vec3(0.0031308), outLinear));
    fragColor = vec4(disp, outA);
}
