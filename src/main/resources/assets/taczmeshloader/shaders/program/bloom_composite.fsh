#version 150

// Stage 4: Additive HDR bloom composite with luminance adaptation and highlight shoulder.
// When AdditiveOnly != 0 (shaderpack mode), outputs only bloom glow for hardware GL_ONE/GL_ONE blend.

uniform sampler2D DiffuseSampler;
uniform sampler2D Background;
uniform vec2 OutSize;
uniform float BloomIntensive;
uniform float BloomBase;
uniform float BloomThresholdUp;
uniform float BloomThresholdDown;
uniform int AdditiveOnly;

in vec2 texCoord;
out vec4 fragColor;

float calculateLuminance(vec3 color) {
    return dot(color, vec3(0.2126, 0.7152, 0.0722));
}

void main() {
    vec3 bloom = max(texture(DiffuseSampler, texCoord).rgb, vec3(0.0));
    if (AdditiveOnly != 0) {
        fragColor = vec4(bloom * BloomIntensive, 0.0);
        return;
    }

    vec4 bg = texture(Background, texCoord);
    float luminance = clamp(calculateLuminance(bg.rgb), 0.0, 1.0);
    float bloomFactor = clamp((1.0 - luminance) * (BloomThresholdUp - BloomThresholdDown)
            + BloomThresholdDown + BloomBase, 0.0, 2.0);

    vec3 glow = bloom * (BloomIntensive * bloomFactor);
    vec3 hdrBlend = glow / (vec3(1.0) + max(bg.rgb, vec3(0.0)) * 0.5);
    fragColor = vec4(bg.rgb + hdrBlend, bg.a);
}
