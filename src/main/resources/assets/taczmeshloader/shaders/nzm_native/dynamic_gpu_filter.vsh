#version 400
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
// FPP_FILTER_110_HELPERS_BEGIN
// HAS_Math_fma=false ONLY. Independent classification; original render math follows.
uniform samplerBuffer GpuSourcePositions; // unit 11, RGBA32F, flat emitted vertex order
// Experimental per-operation float rounding; hardware behavior must be measured.
float fp64Add(float a,float b) {
    precise double value=double(a)+double(b);
    return float(value);
}
float fp64Sub(float a,float b) {
    precise double value=double(a)-double(b);
    return float(value);
}
float fp64Mul(float a,float b) {
    precise double value=double(a)*double(b);
    return float(value);
}
vec3 fp64Add(vec3 a,vec3 b) {
    return vec3(fp64Add(a.x,b.x),fp64Add(a.y,b.y),fp64Add(a.z,b.z));
}
vec3 fp64Sub(vec3 a,vec3 b) {
    return vec3(fp64Sub(a.x,b.x),fp64Sub(a.y,b.y),fp64Sub(a.z,b.z));
}
vec3 fp64Mul(vec3 a,float b) {
    return vec3(fp64Mul(a.x,b),fp64Mul(a.y,b),fp64Mul(a.z,b));
}
float fpp110Madd(float a,float b,float c) {
    precise float product=fp64Mul(a,b);
    precise float result=fp64Add(product,c);
    return result;
}
float fpp110Palette(int bone,int offset) {
    return texelFetch(GpuPalette,bone*7+offset/4)[offset%4];
}
vec3 fpp110TransformBone(int bone,vec3 p) {
    precise vec3 result;
    result.x=fpp110Madd(fpp110Palette(bone,0),p.x,fpp110Madd(fpp110Palette(bone,4),p.y,fpp110Madd(fpp110Palette(bone,8),p.z,fpp110Palette(bone,12))));
    result.y=fpp110Madd(fpp110Palette(bone,1),p.x,fpp110Madd(fpp110Palette(bone,5),p.y,fpp110Madd(fpp110Palette(bone,9),p.z,fpp110Palette(bone,13))));
    result.z=fpp110Madd(fpp110Palette(bone,2),p.x,fpp110Madd(fpp110Palette(bone,6),p.y,fpp110Madd(fpp110Palette(bone,10),p.z,fpp110Palette(bone,14))));
    return result;
}
vec3 fpp110Posed(int vertex) {
    precise vec3 p=texelFetch(GpuSourcePositions,vertex).xyz;
    ivec2 range=texelFetch(GpuRanges,vertex).xy;
    int first=range.x,count=range.y;
    precise vec3 sum=vec3(0.0);
    for(int i=0;i<count;i++) {
        int address=first+i;
        int bone=texelFetch(GpuBones,address).x;
        precise float weight=texelFetch(GpuWeights,address).x;
        precise vec3 transformed=fpp110TransformBone(bone,p);
        precise vec3 weighted=fp64Mul(transformed,weight);
        sum=fp64Add(sum,weighted);
    }
    return sum;
}
bool fpp110Degenerate(int first) {
    precise vec3 p=fpp110Posed(first),q=fpp110Posed(first+1),r=fpp110Posed(first+2);
    precise vec3 u=fp64Sub(q,p),v=fp64Sub(r,p);
    precise vec3 n;
    n.x=fp64Sub(fp64Mul(u.y,v.z),fp64Mul(u.z,v.y));n.y=fp64Sub(fp64Mul(u.z,v.x),fp64Mul(u.x,v.z));n.z=fp64Sub(fp64Mul(u.x,v.y),fp64Mul(u.y,v.x));
    precise float area=fp64Add(fp64Add(fp64Mul(n.x,n.x),fp64Mul(n.y,n.y)),fp64Mul(n.z,n.z));
    return area<1e-16;
}
// FPP_FILTER_110_HELPERS_END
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

    // FPP118_FILTER_TAIL_BEGIN
    if(fpp110Degenerate((gl_VertexID/3)*3)) gl_Position=vec4(0,0,2,1);
    // FPP118_FILTER_TAIL_END
}
