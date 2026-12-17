#version 150

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Light0_Direction;
uniform vec3 Light1_Direction;
uniform vec3 BonePivot;
uniform sampler2D Sampler6;
uniform int SurfaceMcLightingEnabled;

out vec2 vTexCoord0;
out vec3 vModelRestPos;
out vec4 vVertexColor;
out vec3 vLitTint;
out float vFogDist;

void main() {
    vec4 viewPos = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * viewPos;
    vFogDist = length(viewPos.xyz);

    // Reconstruct un-animated model-space coordinates from PolyMesh's pivot-relative VBO bake.
    vModelRestPos = vec3(
        Position.x * 16.0 + BonePivot.x,
        BonePivot.y - Position.y * 16.0,
        Position.z * 16.0 + BonePivot.z
    );

    float nLen = length(Normal);
    vec3 safeNormal = nLen > 1e-6 ? (Normal / nLen) : vec3(0.0, 1.0, 0.0);
    vec3 viewNormal = mat3(ModelViewMat) * safeNormal;
    float vnLen = length(viewNormal);
    vec3 unitN = vnLen > 1e-6 ? (viewNormal / vnLen) : vec3(0.0, 1.0, 0.0);

    vec3 l0 = length(Light0_Direction) > 1e-6 ? normalize(Light0_Direction) : vec3(0.0, 1.0, 0.0);
    vec3 l1 = length(Light1_Direction) > 1e-6 ? normalize(Light1_Direction) : vec3(0.0, 1.0, 0.0);
    float d0 = max(0.0, dot(l0, unitN));
    float d1 = max(0.0, dot(l1, unitN));
    float dirLight = min(1.0, 0.55 + (d0 + d1) * 0.45);

    vec3 mcLight = (SurfaceMcLightingEnabled == 1)
        ? texelFetch(Sampler6, clamp(UV2 / 16, ivec2(0), ivec2(15)), 0).rgb
        : vec3(1.0);

    vTexCoord0 = UV0;
    vVertexColor = Color;
    vLitTint = mcLight * dirLight;
}
