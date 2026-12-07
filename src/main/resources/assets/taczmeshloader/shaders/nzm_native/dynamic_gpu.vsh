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
uniform isamplerBuffer GpuRanges;
uniform isamplerBuffer GpuBones;
uniform samplerBuffer GpuWeights;
uniform samplerBuffer GpuPalette;
uniform mat4 SubmissionPose;
uniform mat3 SubmissionNormal;
void main() {
    ivec2 range=texelFetch(GpuRanges,gl_VertexID).xy;
    vec3 p=vec3(0.0),n=vec3(0.0);
    for(int i=0;i<range.y;i++) {
        int bone=texelFetch(GpuBones,range.x+i).x;
        float weight=texelFetch(GpuWeights,range.x+i).x;
        int base=bone*7;
        mat4 skin=mat4(texelFetch(GpuPalette,base),texelFetch(GpuPalette,base+1),texelFetch(GpuPalette,base+2),texelFetch(GpuPalette,base+3));
        mat3 normal=mat3(texelFetch(GpuPalette,base+4).xyz,texelFetch(GpuPalette,base+5).xyz,texelFetch(GpuPalette,base+6).xyz);
        p+=(skin*vec4(Position,1.0)).xyz*weight;
        n+=(normal*Normal)*weight;
    }
    float lengthN=length(n);if(lengthN>1e-8)n/=lengthN;
    vec3 submittedPosition=(SubmissionPose*vec4(p,1.0)).xyz;
    vec3 sn=SubmissionNormal*n;
    float lengthSN=length(sn);
    vec3 submittedNormal=lengthSN>1e-8?sn/lengthSN:vec3(0.0,0.0,1.0);
    vec4 eye=ModelViewMat*vec4(submittedPosition,1.0);
    gl_Position=ProjMat*eye;
    eyePosition=eye.xyz;
    eyeNormal=transpose(inverse(mat3(ModelViewMat)))*submittedNormal;
    ivec3 bits=ivec3(UV1.x,UV1.y,UV2.x)&ivec3(65535);
    restPosition=NzmRestMin+vec3(bits)*(NzmRestSpan/65535.0); // UE source centimetres, caller undoes ActorX Y mirror.
    sourceUV=UV0;
    sourceColor=Color; // source UNORM bytes, LINEAR masks; not a display tint or alpha multiplier.
}
