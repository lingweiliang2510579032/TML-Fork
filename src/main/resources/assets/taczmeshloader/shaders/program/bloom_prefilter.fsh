#version 150

// Stage 1: Symmetric Karis-weighted 13-tap downsample + soft threshold/knee.
// Eliminates single-pixel spark aliasing while preserving saturated HDR colors.

uniform sampler2D DiffuseSampler;
uniform vec2 InSize;
uniform vec2 OutSize;
uniform float BloomThreshold;
uniform float BloomSoftKnee;

in vec2 texCoord;
out vec4 fragColor;

float karisWeight(vec3 col) {
    float peak = max(col.r, max(col.g, col.b));
    return 1.0 / (1.0 + peak);
}

void main() {
    vec2 t = 1.0 / max(InSize, vec2(1.0));

    vec3 a = texture(DiffuseSampler, texCoord + vec2(-2.0 * t.x,  2.0 * t.y)).rgb;
    vec3 b = texture(DiffuseSampler, texCoord + vec2(       0.0,  2.0 * t.y)).rgb;
    vec3 c = texture(DiffuseSampler, texCoord + vec2( 2.0 * t.x,  2.0 * t.y)).rgb;
    vec3 d = texture(DiffuseSampler, texCoord + vec2(-2.0 * t.x,        0.0)).rgb;
    vec3 e = texture(DiffuseSampler, texCoord).rgb;
    vec3 f = texture(DiffuseSampler, texCoord + vec2( 2.0 * t.x,        0.0)).rgb;
    vec3 g = texture(DiffuseSampler, texCoord + vec2(-2.0 * t.x, -2.0 * t.y)).rgb;
    vec3 h = texture(DiffuseSampler, texCoord + vec2(       0.0, -2.0 * t.y)).rgb;
    vec3 i = texture(DiffuseSampler, texCoord + vec2( 2.0 * t.x, -2.0 * t.y)).rgb;

    vec3 j = texture(DiffuseSampler, texCoord + vec2(-t.x,  t.y)).rgb;
    vec3 k = texture(DiffuseSampler, texCoord + vec2( t.x,  t.y)).rgb;
    vec3 l = texture(DiffuseSampler, texCoord + vec2(-t.x, -t.y)).rgb;
    vec3 m = texture(DiffuseSampler, texCoord + vec2( t.x, -t.y)).rgb;

    vec3 g0 = (a + b + d + e) * 0.25;
    vec3 g1 = (b + c + e + f) * 0.25;
    vec3 g2 = (d + e + g + h) * 0.25;
    vec3 g3 = (e + f + h + i) * 0.25;
    vec3 g4 = (j + k + l + m) * 0.25;

    float w0 = karisWeight(g0) * 0.125;
    float w1 = karisWeight(g1) * 0.125;
    float w2 = karisWeight(g2) * 0.125;
    float w3 = karisWeight(g3) * 0.125;
    float w4 = karisWeight(g4) * 0.5;

    float weightSum = max(w0 + w1 + w2 + w3 + w4, 1.0e-5);
    vec3 color = max((g0 * w0 + g1 * w1 + g2 * w2 + g3 * w3 + g4 * w4) / weightSum, vec3(0.0));

    float brightness = max(color.r, max(color.g, color.b));
    float knee = max(BloomThreshold * BloomSoftKnee, 1.0e-4);
    float soft = clamp(brightness - BloomThreshold + knee, 0.0, 2.0 * knee);
    soft = (soft * soft) / (4.0 * knee + 1.0e-5);
    float contrib = max(soft, brightness - BloomThreshold) / max(brightness, 1.0e-4);

    fragColor = vec4(color * max(contrib, 0.0), 1.0);
}
