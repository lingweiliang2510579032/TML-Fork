#version 150
#moj_import <fog.glsl>

uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
in vec2 markUv;
in vec4 markColor;
in float vertexDistance;
out vec4 fragColor;

void main() {
    vec2 p = markUv * 2.0 - 1.0;
    float seed = markColor.r * 255.0;
    float taper = max(0.0, 1.0 - p.x * p.x);
    float bend = (sin(p.x * 19.0 + seed) * 0.06 + sin(p.x * 47.0 + seed * 1.7) * 0.025) * taper;
    bool curved = markColor.b > 0.20 && markColor.b < 0.35;
    bool wedge = markColor.b > 0.45 && markColor.b < 0.60;
    if (curved) bend += 0.28 * taper;
    float d = abs(p.y - bend);
    float aa = max(fwidth(d), 0.015);
    float groove = wedge ? 0.15 * taper * (0.7 + p.x * 0.3) : 0.075 * taper;
    float core = 1.0 - smoothstep(groove, groove + aa, d);
    float rim = 1.0 - smoothstep(0.15 * taper, 0.15 * taper + aa, d);
    float chip = (1.0 - smoothstep(0.04, 0.04 + aa, abs(d - 0.33 * taper)))
            * smoothstep(0.4, 0.85, sin(p.x * 37.0 + seed));
    float alpha = max(core * 0.88, max(rim * 0.26, chip * 0.38)) * markColor.a;
    float highlight = smoothstep(0.03, 0.12, p.y - bend) * rim;
    vec3 color = mix(vec3(0.035, 0.028, 0.021), vec3(0.36, 0.33, 0.28), highlight);
    if (markColor.b > 0.85) {
        float radial = length(p);
        float edge = 0.56 + 0.10 * sin(atan(p.y, p.x) * 7.0 + seed);
        float radialAA = max(fwidth(radial), 0.015);
        float center = 1.0 - smoothstep(edge * 0.65, edge * 0.65 + radialAA, radial);
        float edgeRim = 1.0 - smoothstep(edge, edge + radialAA, radial);
        alpha = max(center * 0.82, edgeRim * 0.28) * markColor.a;
        color = mix(vec3(0.035, 0.028, 0.021), vec3(0.36, 0.33, 0.28), edgeRim - center);
    }
    if (alpha < 0.003) discard;
    color *= markColor.g;
    fragColor = linear_fog(vec4(color, alpha), vertexDistance, FogStart, FogEnd, FogColor);
}
