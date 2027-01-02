#version 150

uniform float uDistortStrength;
uniform float uDistortFalloff;
uniform float uTime;
uniform float uSpeed;

in vec2 texCoord0;

out vec4 fragColor;

void main() {
    vec2 centered = texCoord0 * 2.0 - 1.0;
    float r = length(centered);
    if (r >= 1.0) discard;
    float edgeFade = pow(clamp(1.0 - r, 0.0, 1.0), max(0.25, uDistortFalloff));
    float ripple = 0.72 + 0.28 * sin(r * 16.0 - uTime * uSpeed * 6.0);
    // Gravitational lensing pulls screen samples radially toward the singularity center.
    vec2 dir = r > 1e-4 ? (-centered / r) : vec2(0.0);
    vec2 offsetPx = dir * (uDistortStrength * edgeFade * ripple);
    fragColor = vec4(max(offsetPx.x, 0.0), max(offsetPx.y, 0.0), max(-offsetPx.x, 0.0), max(-offsetPx.y, 0.0));
}
