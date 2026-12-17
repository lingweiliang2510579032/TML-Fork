#version 150
#extension GL_ARB_shader_bit_encoding : enable
in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int MaterialOperation;
out vec4 sourceColor;
out vec2 texCoord;
out vec3 vViewPos;
out vec4 vClipPos;
out vec3 vViewNormal;
out float vBevel;
flat out vec2 vFacetDir;
flat out ivec2 atlas;
flat out int frameIndex;
flat out float frameMix;
flat out float meshAge;
flat out float meshSeed;
void main() {
    vec4 viewPos = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * viewPos;
    vViewPos = viewPos.xyz;
    vClipPos = gl_Position;
    vec3 vn = mat3(ModelViewMat) * Normal;
    vViewNormal = dot(vn, vn) > 1e-8 ? normalize(vn) : vec3(0.0, 0.0, 1.0);
    texCoord = UV0;
    vBevel = 0.0;
    vFacetDir = vec2(0.0);
    if (MaterialOperation == 4) {
        // NEW_ENTITY uses signed shorts for UV1; recover the entire age payload.
        sourceColor = vec4(exp2(Color.rgb * 16.0) - 1.0, Color.a);
        meshAge = float(UV1.x & 65535) / 65535.0;
        meshSeed = float(UV1.y & 32767) / 32767.0;
        atlas = ivec2(1);
        frameIndex = 0;
        frameMix = 0.0;
    } else if (MaterialOperation == 6) {
        // Line004836Uv with identity UV basis (cb3[25].xy=(1,0), cb3[26].xy=(0,1)) and lossless float32 alpha/age in UV1/UV2.
        vec2 r0 = UV0 - vec2(0.5);
        texCoord = r0 + vec2(0.5);
        float exactAlpha = intBitsToFloat((UV1.x & 65535) | ((UV1.y & 65535) << 16));
        sourceColor = vec4(Color.rgb, exactAlpha);
        meshAge = intBitsToFloat((UV2.x & 65535) | ((UV2.y & 65535) << 16));
        meshSeed = 0.0;
        atlas = ivec2(1);
        frameIndex = 0;
        frameMix = 0.0;
    } else if (MaterialOperation == 8) {
        sourceColor = Color;
        vBevel = clamp(float(UV1.x) / 1000.0, 0.0, 1.0);
        meshSeed = clamp(float(UV1.y) / 1000.0, 0.0, 1.0);
        vFacetDir = (vec2(float(UV2.x), float(UV2.y)) / 1000.0) * 2.0 - 1.0;
        atlas = ivec2(1);
        frameIndex = 0;
        frameMix = 0.0;
        meshAge = 0.0;
    } else {
        sourceColor = vec4(Color.rgb * (float(UV2.x) / 16.0), Color.a);
        atlas = ivec2(UV1.x & 31, (UV1.x >> 5) & 31);
        frameIndex = UV1.y;
        frameMix = float(UV2.y) / 255.0;
        meshAge = 0.0;
        meshSeed = 0.0;
    }
}
