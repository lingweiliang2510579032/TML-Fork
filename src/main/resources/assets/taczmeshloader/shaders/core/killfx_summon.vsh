#version 150

in vec3 Position;
in vec4 Color;
in vec2 UV0;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float uTime;
uniform vec4 uUvScroll;
uniform vec4 uTwist; // x=scale, y=axis(0=x,1=y,2=z), z=speed

out vec2 texCoord0;
out vec4 vertexColor;
out vec3 viewPos;

void main() {
    vec3 pos = Position;
    if (abs(uTwist.x) > 1e-5) {
        int axis = int(floor(uTwist.y + 0.5));
        float coord = axis == 0 ? pos.x : (axis == 2 ? pos.z : pos.y);
        float angle = coord * uTwist.x + uTime * uTwist.z;
        float c = cos(angle);
        float s = sin(angle);
        if (axis == 0) {
            pos.yz = vec2(pos.y * c - pos.z * s, pos.y * s + pos.z * c);
        } else if (axis == 2) {
            pos.xy = vec2(pos.x * c - pos.y * s, pos.x * s + pos.y * c);
        } else {
            pos.xz = vec2(pos.x * c - pos.z * s, pos.x * s + pos.z * c);
        }
    }
    vec4 vp = ModelViewMat * vec4(pos, 1.0);
    viewPos = vp.xyz;
    gl_Position = ProjMat * vp;
    texCoord0 = UV0 + uUvScroll.xy * uTime;
    vertexColor = Color;
}
