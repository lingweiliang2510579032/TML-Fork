#version 150

// Stage 2: Dual-filter 5-tap downsample with GL_LINEAR bilinear taps.

uniform sampler2D DiffuseSampler;
uniform vec2 InSize;
uniform vec2 OutSize;

in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec2 t = 1.0 / max(InSize, vec2(1.0));
    vec4 sum = texture(DiffuseSampler, texCoord) * 4.0;
    sum += texture(DiffuseSampler, texCoord + vec2(-t.x, -t.y));
    sum += texture(DiffuseSampler, texCoord + vec2( t.x, -t.y));
    sum += texture(DiffuseSampler, texCoord + vec2(-t.x,  t.y));
    sum += texture(DiffuseSampler, texCoord + vec2( t.x,  t.y));
    fragColor = sum * 0.125;
}
