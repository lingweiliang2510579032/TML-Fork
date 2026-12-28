#version 150
#moj_import <fog.glsl>

uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
uniform float GameTime;
in vec2 markUv;
in vec4 markColor;
in float vertexDistance;
in vec3 viewPos;
out vec4 fragColor;

float markTri(float x) {
    return 4.0 * abs(fract(x) - 0.5) - 1.0;
}

float hash21(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

vec2 hash22(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

float voidNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float voidNebula(vec2 p, float tSec) {
    vec2 q = vec2(voidNoise(p + vec2(tSec * 0.07, -tSec * 0.05)),
                  voidNoise(p + vec2(5.2 - tSec * 0.06, 1.3 + tSec * 0.04)));
    float n1 = voidNoise(p + 1.85 * q);
    float n2 = voidNoise(p * 2.15 - 1.45 * q + vec2(tSec * 0.09, 0.0));
    return clamp(0.55 * n1 + 0.45 * n2, 0.0, 1.0);
}

float voidStars(vec2 uv, float scale, float tSec, float seed) {
    vec2 gv = fract(uv * scale) - 0.5;
    vec2 id = floor(uv * scale);
    vec2 rnd = hash22(id + vec2(seed * 0.13, seed * 0.29));
    float present = step(0.42, hash21(id + vec2(7.1, 13.7)));
    vec2 sp = gv - (rnd - 0.5) * 0.58;
    float d = length(sp);
    float core = smoothstep(0.14, 0.0, d);
    float twinkle = 0.60 + 0.40 * sin(tSec * (2.5 + 3.0 * rnd.x) + rnd.y * 6.2831);
    return core * twinkle * present;
}

void main() {
    vec2 p = markUv * 2.0 - 1.0;
    float seed = markColor.r * 255.0;
    float alpha = 0.0;
    vec3 color = vec3(0.035, 0.028, 0.021);
    bool emissive = false;

    if (markColor.b > 0.36 && markColor.b < 0.44) {
        // Style 100: Deep forward sword cleave gouge with continuous chipped stone bevel
        float xNorm = clamp(p.x, -1.0, 1.0);
        float taper = pow(max(0.0, 1.0 - xNorm * xNorm), 0.65) * (0.86 + 0.14 * (1.0 - xNorm));
        float bend = (markTri(p.x * 4.5 + seed * 0.13) * 0.022 + markTri(p.x * 11.0 + seed * 0.27) * 0.010) * taper;
        float d = abs(p.y - bend);
        float aa = max(fwidth(d), 0.014);
        float groove = 0.145 * taper;
        float core = 1.0 - smoothstep(groove, groove + aa, d);
        float rimW = (0.28 + 0.08 * clamp(markTri(p.x * 7.5 + seed * 0.19), -1.0, 1.0)) * taper;
        float rim = 1.0 - smoothstep(rimW, rimW + aa * 1.25, d);
        alpha = max(core * 0.94, rim * 0.36) * markColor.a;
        float highlight = smoothstep(0.04 * taper, 0.16 * taper + 0.02, p.y - bend) * rim * (1.0 - core * 0.8);
        color = mix(vec3(0.016, 0.014, 0.012), vec3(0.38, 0.35, 0.30), highlight);
    } else if ((markColor.b > 0.58 && markColor.b < 0.68) || (markColor.b > 0.76 && markColor.b < 0.84)) {
        // Style 160: Elongated Blue Shattered Void Rift along the sword cleave (self-emissive)
        // Style 204: Pure Void Slash (center cosmic blue blade cut only, without Voronoi glass shards/cracks)
        emissive = true;
        bool withShards = markColor.b < 0.72;
        float yScale = withShards ? 1.0 : 1.8;
        float tSec = GameTime * 1200.0;

        vec3 dp1 = dFdx(viewPos);
        vec3 dp2 = dFdy(viewPos);
        vec2 duv1 = dFdx(markUv);
        vec2 duv2 = dFdy(markUv);
        vec3 nRaw = cross(dp1, dp2);
        vec2 parallax = vec2(0.0);
        if (length(nRaw) > 1e-6 && dot(dp1, dp1) > 1e-10 && dot(dp2, dp2) > 1e-10) {
            vec3 N = normalize(nRaw);
            vec3 dp2perp = cross(dp2, N);
            vec3 dp1perp = cross(N, dp1);
            vec3 T = dp2perp * duv1.x + dp1perp * duv2.x;
            vec3 B = dp2perp * duv1.y + dp1perp * duv2.y;
            float invmax = inversesqrt(max(dot(T, T), dot(B, B)) + 1e-10);
            T *= invmax;
            B *= invmax;
            vec3 V = normalize(viewPos);
            float ndv = max(abs(dot(V, N)), 0.30);
            parallax = vec2(dot(V, T), dot(V, B)) / ndv;
            float pLen = length(parallax);
            if (pLen > 1.25) {
                parallax *= 1.25 / pLen;
            }
        }

        float edgeMask = withShards
                ? (1.0 - smoothstep(0.84, 0.98, abs(p.x))) * (1.0 - smoothstep(0.76, 0.96, abs(p.y)))
                : (1.0 - smoothstep(0.84, 0.98, abs(p.x))) * (1.0 - smoothstep(0.84, 0.98, abs(p.y)));
        float taper = pow(max(0.0, 1.0 - p.x * p.x), 0.72);
        float spine = (markTri(p.x * 3.8 + seed * 0.13) * 0.048
                     + markTri(p.x * 9.5 + seed * 0.27) * 0.020) * taper * yScale;
        float yRel = p.y - spine;
        float jag = 0.018 * markTri(p.x * 16.0 - seed * 0.31)
                  + 0.010 * markTri(p.x * 31.0 + seed * 0.43);
        float coreW = max(0.0, (0.165 + 0.045 * markTri(p.x * 6.5 - seed * 0.19) + jag) * taper * yScale);
        float d = abs(yRel);
        float aa = max(fwidth(d), 0.008 * yScale);
        float spanMask = smoothstep(0.01, 0.07, taper);
        float coreMask = (1.0 - smoothstep(coreW, coreW + aa, d)) * spanMask;

        // 3-depth parallax cosmic blue void interior
        float yTex = yRel / yScale;
        vec2 parTex = vec2(parallax.x, parallax.y / yScale);
        vec2 vUv0 = vec2(p.x * 2.1, yTex * 1.4) + parTex * 0.16;
        vec2 vUv1 = vec2(p.x * 3.5, yTex * 2.2) + parTex * 0.32;
        vec2 vUv2 = vec2(p.x * 5.2, yTex * 3.4) + parTex * 0.52;
        float nebA = voidNebula(vUv0, tSec);
        float nebB = voidNebula(vUv1 * 1.35 + vec2(3.1, -1.7), -tSec * 0.85);
        float nebFil = pow(clamp(nebA * 0.60 + nebB * 0.55, 0.0, 1.0), 1.65);
        float ribWave = 0.5 + 0.5 * sin(vUv2.x * 3.8 + nebB * 5.2 - tSec * 1.35);
        float stars = voidStars(vUv1, 6.2, tSec, seed) * 0.90
                    + voidStars(vUv2, 10.5, tSec * 1.25, seed + 19.0) * 1.15;

        vec3 abyssCol = vec3(0.012, 0.032, 0.125);
        vec3 royalBlue = vec3(0.055, 0.28, 0.82);
        vec3 violetTint = vec3(0.26, 0.19, 0.88);
        vec3 cyanFilament = vec3(0.20, 0.72, 1.0);
        vec3 voidCol = mix(abyssCol, royalBlue, smoothstep(0.22, 0.78, nebA));
        voidCol = mix(voidCol, violetTint, smoothstep(0.55, 0.92, nebB) * 0.42);
        voidCol += cyanFilament * (nebFil * 0.48 + pow(ribWave, 3.0) * 0.24);
        voidCol += vec3(0.80, 0.97, 1.0) * min(stars, 1.3);

        // Luminous dimensional tear rim
        float rimDist = abs(d - coreW);
        float tearRim = (1.0 - smoothstep(0.0, 0.038 * taper * yScale + aa, rimDist)) * spanMask;
        float outerHalo = (1.0 - smoothstep(0.0, 0.14 * taper * yScale + aa * 2.0, max(0.0, d - coreW))) * spanMask;
        float pulse = 0.88 + 0.12 * sin(tSec * 3.1 + p.x * 4.5);

        if (withShards) {
            // Polygonal shattered space-glass Voronoi shards around both flanks of the long cleave
            vec2 q = vec2(p.x * 5.4 + seed * 0.07, yRel * 2.75);
            vec2 nCell = floor(q);
            vec2 fCell = fract(q);
            float f1 = 8.0;
            float f2 = 8.0;
            vec2 bestR = vec2(0.0);
            float cellHash = 0.5;
            for (int j = -1; j <= 1; j++) {
                for (int i = -1; i <= 1; i++) {
                    vec2 g = vec2(float(i), float(j));
                    vec2 id = nCell + g;
                    vec2 o = hash22(id);
                    vec2 r = g + (0.14 + 0.72 * o) - fCell;
                    float dist2 = dot(r, r);
                    if (dist2 < f1) {
                        f2 = f1;
                        f1 = dist2;
                        bestR = r;
                        cellHash = o.x;
                    } else if (dist2 < f2) {
                        f2 = dist2;
                    }
                }
            }
            float edgeDist = sqrt(f2) - sqrt(f1);
            float sideReach = (0.38 + 0.44 * cellHash) * pow(taper, 0.65);
            float inGlass = (1.0 - smoothstep(sideReach * 0.78, sideReach + 0.16, d)) * (1.0 - coreMask * 0.92);

            vec3 shardNorm = normalize(vec3((bestR.x) * 1.4, (bestR.y) * 1.4, 0.85));
            float facetGlint = pow(max(0.0, dot(shardNorm, normalize(vec3(parallax * 0.65 + vec2(0.18, 0.24), 0.78)))), 4.0);
            vec3 shardCol = mix(vec3(0.032, 0.14, 0.42), vec3(0.15, 0.56, 0.98), cellHash * 0.75 + 0.20)
                          + vec3(0.55, 0.92, 1.0) * (facetGlint * 0.52);
            float shardAlpha = inGlass * (0.30 + 0.34 * cellHash + 0.18 * facetGlint);

            float crackW = 0.052 - 0.030 * clamp(d / max(0.22, taper), 0.0, 1.0);
            float crackCore = 1.0 - smoothstep(crackW * 0.25, crackW, edgeDist);
            float crackHalo = 1.0 - smoothstep(crackW * 0.6, crackW * 2.1, edgeDist);
            float crackFalloff = (1.0 - smoothstep(sideReach * 0.65, sideReach + 0.26, d)) * (1.0 - coreMask * 0.90) * spanMask;
            float crackMask = crackCore * crackFalloff;
            float crackHaloMask = crackHalo * crackFalloff;

            vec3 outCol = shardCol * shardAlpha;
            outCol = mix(outCol, vec3(0.12, 0.62, 1.0), clamp(outerHalo * 0.55 + crackHaloMask * 0.50, 0.0, 0.85));
            outCol = mix(outCol, voidCol, coreMask);
            outCol += vec3(0.22, 0.78, 1.0) * (crackMask * 0.82 * pulse);
            outCol = mix(outCol, vec3(0.84, 0.98, 1.0), clamp(tearRim * 0.92 + crackCore * crackFalloff * 0.42, 0.0, 1.0));

            color = clamp(outCol, 0.0, 1.0);
            alpha = clamp(max(coreMask * 0.96, max(tearRim * 0.98, max(crackMask * 0.92, max(crackHaloMask * 0.42, max(shardAlpha, outerHalo * 0.46))))) * edgeMask * markColor.a, 0.0, 1.0);
        } else {
            vec3 outCol = vec3(0.14, 0.68, 1.0) * pulse;
            outCol = mix(outCol, voidCol, coreMask);
            outCol = mix(outCol, vec3(0.86, 0.98, 1.0), clamp(tearRim * 0.94, 0.0, 1.0));

            color = clamp(outCol, 0.0, 1.0);
            alpha = clamp(max(coreMask * 0.96, max(tearRim * 0.98, outerHalo * 0.50)) * edgeMask * markColor.a, 0.0, 1.0);
        }
    } else if (markColor.b > 0.685 && markColor.b < 0.745) {
        // Style 180: Unified jagged ground impact shatter crater (rays + Y-forks + rock-plate fractures + central pit)
        float radial = length(p);
        float ang = atan(p.y, p.x);
        float rPit = radial
                + 0.024 * markTri(ang * 0.79577 + seed * 0.13)
                + 0.014 * markTri(ang * 1.43239 - seed * 0.21);
        float pitCore = 1.0 - smoothstep(0.072, 0.115, rPit);
        float pitRim = 1.0 - smoothstep(0.140, 0.205, rPit);
        float scorch = pow(max(0.0, 1.0 - radial / 0.38), 1.8) * 0.24;

        float cracks = 0.0;
        float chips = 0.0;
        float aa = max(fwidth(radial) * 1.25, 0.0045);

        for (int i = 0; i < 9; i++) {
            float baseA = 0.36;
            if (i == 1) baseA = 0.78;
            else if (i == 2) baseA = 1.24;
            else if (i == 3) baseA = 1.82;
            else if (i == 4) baseA = 2.52;
            else if (i == 5) baseA = -0.39;
            else if (i == 6) baseA = -0.92;
            else if (i == 7) baseA = -1.48;
            else if (i == 8) baseA = -2.26;

            float fi = float(i);
            float ja = baseA + 0.07 * sin(seed * 0.37 + fi * 2.13);
            float ca = cos(ja);
            float sa = sin(ja);
            float along = p.x * ca + p.y * sa;
            float across = -p.x * sa + p.y * ca;

            float zig = (markTri(along * 2.6 + fi * 0.37 + seed * 0.11) * 0.034
                    + markTri(along * 6.3 + fi * 0.71 + seed * 0.19) * 0.015)
                    * smoothstep(0.03, 0.16, along);
            float dRay = abs(across - zig);
            float rayLen = 0.66 + 0.27 * (0.5 + 0.5 * sin(fi * 19.31 + seed * 0.71));
            float tAlong = clamp(along / rayLen, 0.0, 1.0);
            float span = step(0.03, along) * (1.0 - smoothstep(rayLen * 0.88, rayLen, along));
            float hw = 0.016 * (1.0 - 0.88 * tAlong) + 0.0018;

            cracks = max(cracks, (1.0 - smoothstep(hw, hw + aa, dRay)) * span);
            chips = max(chips, (1.0 - smoothstep(hw * 2.3, hw * 2.3 + aa * 1.8, dRay)) * span);

            if (i == 0 || i == 1 || i == 3 || i == 5 || i == 6 || i == 8) {
                float rSplit = 0.24 + 0.18 * mod(fi * 3.0, 4.0) / 3.0;
                float zigSp = markTri(rSplit * 2.6 + fi * 0.37 + seed * 0.11) * 0.034
                        + markTri(rSplit * 6.3 + fi * 0.71 + seed * 0.19) * 0.015;
                vec2 sOrigin = vec2(ca * rSplit - sa * zigSp, sa * rSplit + ca * zigSp);
                float bAng = ja + (mod(fi, 2.0) < 0.5 ? 0.56 : -0.58);
                float cb = cos(bAng);
                float sb = sin(bAng);
                vec2 relB = p - sOrigin;
                float bAl = relB.x * cb + relB.y * sb;
                float bZig = markTri(bAl * 4.1 + fi * 0.53) * 0.014 * smoothstep(0.0, 0.10, bAl);
                float bAc = -relB.x * sb + relB.y * cb - bZig;
                float bLen = 0.24 + 0.12 * mod(fi, 2.0);
                float bSpan = step(0.0, bAl) * (1.0 - smoothstep(bLen * 0.86, bLen, bAl));
                float bHw = 0.009 * (1.0 - 0.85 * clamp(bAl / bLen, 0.0, 1.0)) + 0.0015;
                cracks = max(cracks, (1.0 - smoothstep(bHw, bHw + aa, abs(bAc))) * bSpan);
            }
        }

        // Polygonal broken rock-plate fracture arcs anchored cleanly inside the ray cluster
        float rPoly1 = 0.255 + 0.016 * markTri(ang * 1.114 + seed * 0.17);
        float gate1 = smoothstep(-0.05, 0.22, sin(ang * 3.0 + seed * 0.6 + 3.0));
        float cleaveGap = smoothstep(0.08, 0.14, abs(p.y));
        float ring1 = (1.0 - smoothstep(0.0065, 0.0065 + aa, abs(radial - rPoly1))) * gate1 * cleaveGap;
        cracks = max(cracks, ring1 * 0.86);

        float rPoly2 = 0.42 + 0.018 * markTri(ang * 1.751 + seed * 0.29);
        float gate2 = smoothstep(0.18, 0.45, sin(ang * 3.0 + seed * 0.8 - 1.2) * cos(ang * 2.0 + 0.4));
        float ring2 = (1.0 - smoothstep(0.0052, 0.0052 + aa, abs(radial - rPoly2))) * gate2 * cleaveGap;
        cracks = max(cracks, ring2 * 0.82);

        float edgeFade = 1.0 - smoothstep(0.90, 0.99, radial);
        alpha = max(max(pitCore * 0.90, cracks * 0.88), max(pitRim * 0.30, max(chips * 0.26, scorch)))
                * edgeFade * markColor.a;
        float litSlope = 0.5 + 0.5 * sin(ang + 0.85);
        float bevel = clamp(chips - cracks, 0.0, 1.0) * litSlope;
        color = mix(vec3(0.024, 0.021, 0.018), vec3(0.35, 0.32, 0.27), bevel);
    } else if (markColor.b > 0.85) {
        // Existing Style 255: blunt pit mark
        float radial = length(p);
        float edge = 0.56 + 0.10 * sin(atan(p.y, p.x) * 7.0 + seed);
        float radialAA = max(fwidth(radial), 0.015);
        float center = 1.0 - smoothstep(edge * 0.65, edge * 0.65 + radialAA, radial);
        float edgeRim = 1.0 - smoothstep(edge, edge + radialAA, radial);
        alpha = max(center * 0.82, edgeRim * 0.28) * markColor.a;
        color = mix(vec3(0.035, 0.028, 0.021), vec3(0.36, 0.33, 0.28), edgeRim - center);
    } else {
        // Existing Styles 0 (straight), 64 (curved), 128 (wedge)
        float taper = max(0.0, 1.0 - p.x * p.x);
        float bend = (sin(p.x * 19.0 + seed) * 0.06 + sin(p.x * 47.0 + seed * 1.7) * 0.025) * taper;
        bool curved = markColor.b > 0.20 && markColor.b < 0.35;
        bool wedge = markColor.b > 0.45 && markColor.b < 0.56;
        if (curved) bend += 0.28 * taper;
        float d = abs(p.y - bend);
        float aa = max(fwidth(d), 0.015);
        float groove = wedge ? 0.15 * taper * (0.7 + p.x * 0.3) : 0.075 * taper;
        float core = 1.0 - smoothstep(groove, groove + aa, d);
        float rim = 1.0 - smoothstep(0.15 * taper, 0.15 * taper + aa, d);
        float chip = (1.0 - smoothstep(0.04, 0.04 + aa, abs(d - 0.33 * taper)))
                * smoothstep(0.4, 0.85, sin(p.x * 37.0 + seed));
        alpha = max(core * 0.88, max(rim * 0.26, chip * 0.38)) * markColor.a;
        float highlight = smoothstep(0.03, 0.12, p.y - bend) * rim;
        color = mix(vec3(0.035, 0.028, 0.021), vec3(0.36, 0.33, 0.28), highlight);
    }

    if (alpha < 0.003) discard;
    if (!emissive) color *= markColor.g;
    fragColor = linear_fog(vec4(color, alpha), vertexDistance, FogStart, FogEnd, FogColor);
}
