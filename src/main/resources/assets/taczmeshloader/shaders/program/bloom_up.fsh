#version 150

// Stage 3: 9-tap tent upsample blended with current downsample mip via BloomScatter.

uniform sampler2D DiffuseSampler;
uniform sampler2D AddTexture;
uniform vec2 InSize;
uniform vec2 OutSize;
uniform float BloomSpread;
uniform float BloomScatter;

in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec2 t = BloomSpread / max(InSize, vec2(1.0));

    vec4 c = texture(DiffuseSampler, texCoord + vec2(-t.x, -t.y));
    c += texture(DiffuseSampler, texCoord + vec2( 0.0, -t.y)) * 2.0;
    c += texture(DiffuseSampler, texCoord + vec2( t.x, -t.y));
    c += texture(DiffuseSampler, texCoord + vec2(-t.x,  0.0)) * 2.0;
    c += texture(DiffuseSampler, texCoord) * 4.0;
    c += texture(DiffuseSampler, texCoord + vec2( t.x,  0.0)) * 2.0;
    c += texture(DiffuseSampler, texCoord + vec2(-t.x,  t.y));
    c += texture(DiffuseSampler, texCoord + vec2( 0.0,  t.y)) * 2.0;
    c += texture(DiffuseSampler, texCoord + vec2( t.x,  t.y));
    c *= 1.0 / 16.0;

    vec4 baseMip = texture(AddTexture, texCoord);
    fragColor = mix(baseMip, c, clamp(BloomScatter, 0.0, 1.0));
}
