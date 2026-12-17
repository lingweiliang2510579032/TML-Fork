#version 150

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform float uLitMix;

in vec2 texCoord0;
in vec4 vertexColor;

out vec4 fragColor;

void main() {
    vec4 tex = texture(Sampler0, texCoord0);
    float effA = tex.a * vertexColor.a * ColorModulator.a;
    if (effA < (1.0 / 255.0)) {
        discard;
    }
    if (uLitMix < 0.5) {
        float rawMask = clamp(max(tex.r, max(tex.g, tex.b)), 0.0, 1.0);
        float m = 0.0;
        vec3 mappedPeak = vec3(0.0);
        if (rawMask > (1.0 / 255.0)) {
            vec3 hdr = max((tex.rgb / rawMask) * ColorModulator.rgb * 1.15, vec3(0.0));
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
        fragColor = vec4(mappedPeak * glowW, outA);
    } else {
        vec3 shade = mix(vec3(1.0), vertexColor.rgb, uLitMix);
        fragColor = vec4(tex.rgb * shade * ColorModulator.rgb, effA);
    }
}
