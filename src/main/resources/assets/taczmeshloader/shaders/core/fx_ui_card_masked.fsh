#version 150
#extension GL_ARB_gpu_shader5 : require
// Isolated exact-default MC adaptation. The gate must admit only frozen UI03/04/06/08.
// MC exposure is explicitly 1; sourceRuntimeViewKnown=false. Scene debug is disabled.
// texCoord already contains the CPU atlas cell mapping (4x1 or 4x4).
// PSUVIM_Linear/source7611/7615 take one sample; frameMix is not sampled or blended.
uniform sampler2D Sampler0;
in vec4 sourceColor;
in vec2 texCoord;
flat in float frameMix;
out vec4 fragColor;
// Rows 11/12 are unused fragment placeholders, not inferred source TrigMath values.
uniform vec4 UIRow4;
uniform vec4 UIRow6;
uniform vec4 UIRow9;
uniform vec4 UIRow10;
uniform vec4 UIRow13;
uniform vec4 UIRow14;
uniform vec4 UIRow15;
uniform vec4 UIRow16;
uniform vec4 UIRow17;
uniform vec4 UIRow18;
uniform float UIMCWorldTime;
uniform float UIMCParticleTime;
uniform float UIMCExposureInput;
// Isolated candidate only. Not yet compiled, installed, or accepted as GLSL parity.
// Requires GLSL 150 + GL_ARB_gpu_shader5 (fma); host supplies all material rows.
// Shared material rows are read from exact UI03/04/06/08 compiled expressions.
// The caller must provide the source UV/time and sampled texture contract.
vec2 uiSourceUV(vec2 inputUV, float particleTime, float worldTime, vec4 material[19]) {
    float angle = material[13].y * 6.283178;
    float s = sin(angle), c = cos(angle);
    vec2 centered = inputUV - vec2(0.5);
    vec2 uv = vec2(dot(vec2(c, -s), centered), dot(vec2(s, c), centered));
    uv = (uv + material[13].zw + vec2(0.5)) * material[14].xy;
    float x = worldTime * 0.01;
    float remainder = (x >= -x ? fract(abs(x)) : -fract(abs(x))) * 100.0;
    float seconds = fma(material[15].x, particleTime - remainder, remainder) * material[15].y;
    return fma(vec2(seconds), material[15].zw, uv);
}
vec4 uiAdjustSample(vec4 texel, vec4 material[19]) {
    float channel = dot(texel, material[4]);
    vec4 selected = material[16].y >= 0.5 ? texel : vec4(channel);
    vec4 adjusted = exp2(log2(max(selected, vec4(0.0))) * material[16].z) * material[16].w;
    return fma(vec4(material[17].y), fma(selected, vec4(material[17].x), -adjusted), adjusted);
}
bool uiMaskSurvives(vec4 adjusted, vec4 particleColor, vec4 material[19]) {
    vec3 colored = adjusted.rgb * material[6].rgb;
    float alpha = clamp(fma(material[6].w, adjusted.a, material[17].z), 0.0, 1.0);
    if (material[17].w > 0.5) alpha = dot(colored, vec3(0.3, 0.59, 0.11));
    alpha = -min(-(particleColor.a + material[9].w) * alpha, 0.0);
    return !(alpha - 0.3333 < 0.0);
}
// Source7611 RGB material slice. Exposure must be supplied from an explicit host
// bridge; this helper does not invent View values or implement scene debug modes.
vec3 uiMaterialColor(vec4 adjusted, vec4 particleColor, vec4 material[19], float exposureInput) {
    vec3 colored = adjusted.rgb * material[6].rgb;
    float luma = dot(colored, vec3(0.3, 0.59, 0.11));
    vec3 desaturated = fma(vec3(material[18].x), vec3(luma) - colored, colored);
    float exposure = 1.0 / (exposureInput / fma(exposureInput, 0.05, 0.95));
    vec3 negativeColor = min(-(desaturated * (particleColor.rgb + material[9].rgb) * exposure), vec3(0.0));
    return max(fma(vec3(material[18].z), negativeColor + material[10].rgb, -negativeColor), vec3(0.0));
}
// 7611 target0 RGB slice, source debug bounds mode disabled explicitly by host.
vec3 uiMaterialColorExact(vec4 adjusted, vec4 particleColor, vec4 material[19], float exposureInput) {
    vec3 colored = adjusted.rgb * material[6].rgb;
    float luma = dot(colored, vec3(0.3, 0.59, 0.11));
    vec3 difference = fma(-material[6].rgb, adjusted.rgb, vec3(luma));
    vec3 desaturated = fma(vec3(material[18].x), difference, colored);
    float exposure = 1.0 / (exposureInput / fma(exposureInput, 0.05, 0.95));
    vec3 negativeColor = min(-(desaturated * (particleColor.rgb + material[9].rgb) * exposure), vec3(0.0));
    return max(fma(vec3(material[18].z), negativeColor + material[10].rgb, -negativeColor), vec3(0.0));
}

void main() {
    vec4 Material[19] = vec4[19](
        vec4(0.0, 0.0, 0.0, 0.0),
        vec4(1.0, 1.0, 1.0, 1.0),
        vec4(1.0, 1.0, 1.0, 0.0),
        vec4(0.0, 0.0, 0.0, 0.0),
        UIRow4,
        vec4(1.0, 1.0, 1.0, 0.0),
        UIRow6,
        vec4(0.0, 0.0, 0.0, 0.0),
        vec4(0.0, 0.0, 0.0, 0.0),
        UIRow9,
        UIRow10,
        vec4(0.0, 0.0, 0.0, 0.0),
        vec4(0.0, 0.0, 0.0, 0.0),
        UIRow13,
        UIRow14,
        UIRow15,
        UIRow16,
        UIRow17,
        UIRow18);

    // Finite host times are observationally irrelevant only in this zero-pan default.
    // Keep the UV and FMA operations; these are not replaced by raw texCoord.
    vec2 uv = uiSourceUV(texCoord, UIMCParticleTime, UIMCWorldTime, Material);
    vec4 adjusted = uiAdjustSample(texture(Sampler0, uv, 0.0), Material);
    if (!uiMaskSurvives(adjusted, sourceColor, Material)) discard;
    fragColor = vec4(uiMaterialColorExact(adjusted, sourceColor, Material, UIMCExposureInput), 1.0);
}
