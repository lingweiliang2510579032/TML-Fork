#version 150
in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec4 UvScaleOffset;
uniform float DepthBias;

out vec4 vertexColor;
out vec2 localUV;
out vec3 viewPosition;
out vec3 viewNormal;

void main() {
    vec4 p = ModelViewMat * vec4(Position, 1.0);
    viewPosition = p.xyz;
    viewNormal = transpose(inverse(mat3(ModelViewMat))) * Normal;
    vec4 clip = ProjMat * p;
    clip.z -= DepthBias * clip.w;
    gl_Position = clip;
    localUV = UV0 * UvScaleOffset.xy + UvScaleOffset.zw;
    vertexColor = Color;
}
