#version 150

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform int UnlitMode;

in vec4 vertexColor;
in vec4 lightMapColor;
in vec4 overlayColor;
in vec2 texCoord0;

out vec4 fragColor;

void main() {
    vec4 color = texture(Sampler0, texCoord0);
    if (UnlitMode != 0) {
        color *= vertexColor * ColorModulator;
        if (color.a < (1.0 / 255.0)) {
            discard;
        }
        fragColor = color;
    } else {
        if (color.a < (1.0 / 255.0)) {
            discard;
        }
        color *= vertexColor * ColorModulator;
        color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
        color *= lightMapColor;
        fragColor = color;
    }
}
