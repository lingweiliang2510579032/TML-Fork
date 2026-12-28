#version 150
in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 NzmRestMin;
uniform vec3 NzmRestSpan;
out vec2 sourceUV;
out vec4 sourceColor;
out vec3 restPosition;
out vec3 eyePosition;
out vec3 eyeNormal;
void main() {
    vec4 eye=ModelViewMat*vec4(Position,1.0);
    gl_Position=ProjMat*eye;
    eyePosition=eye.xyz;
    eyeNormal=transpose(inverse(mat3(ModelViewMat)))*Normal;
    ivec3 bits=ivec3(UV1.x,UV1.y,UV2.x)&ivec3(65535);
    restPosition=NzmRestMin+vec3(bits)*(NzmRestSpan/65535.0); // UE source centimetres, caller undoes ActorX Y mirror.
    sourceUV=UV0;
    sourceColor=Color; // source UNORM bytes, LINEAR masks; not a display tint or alpha multiplier.
}
