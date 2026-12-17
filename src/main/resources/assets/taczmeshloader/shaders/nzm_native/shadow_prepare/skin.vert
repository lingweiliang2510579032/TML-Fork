#version 400 core
uniform usamplerBuffer SourceWords;
uniform usamplerBuffer InfluenceWords;
uniform usamplerBuffer PaletteWords;
uniform usamplerBuffer ModelWords;
uniform int HasFma;
out uvec3 PosedBits;
out uvec3 WorldBits;

float madd(float a,float b,float c) {
    if(HasFma!=0) return fma(a,b,c);
    precise float product=a*b;
    precise float result=product+c;
    return result;
}
float palette(int bone,int offset) { return uintBitsToFloat(texelFetch(PaletteWords,bone*16+offset).r); }
float model(int offset) { return uintBitsToFloat(texelFetch(ModelWords,offset).r); }
vec3 transformBone(int bone,vec3 p) {
    precise vec3 result;
    result.x=madd(palette(bone,0),p.x,madd(palette(bone,4),p.y,madd(palette(bone,8),p.z,palette(bone,12))));
    result.y=madd(palette(bone,1),p.x,madd(palette(bone,5),p.y,madd(palette(bone,9),p.z,palette(bone,13))));
    result.z=madd(palette(bone,2),p.x,madd(palette(bone,6),p.y,madd(palette(bone,10),p.z,palette(bone,14))));
    return result;
}
void main() {
    int base=gl_VertexID*5;
    precise vec3 p=uintBitsToFloat(uvec3(texelFetch(SourceWords,base).r,texelFetch(SourceWords,base+1).r,texelFetch(SourceWords,base+2).r));
    int first=int(texelFetch(SourceWords,base+3).r),count=int(texelFetch(SourceWords,base+4).r);
    precise vec3 sum=vec3(0.0);
    for(int i=0;i<count;i++) {
        int address=(first+i)*2;
        int bone=int(texelFetch(InfluenceWords,address).r);
        precise float weight=uintBitsToFloat(texelFetch(InfluenceWords,address+1).r);
        precise vec3 transformed=transformBone(bone,p);
        precise vec3 weighted=transformed*weight;
        sum=sum+weighted;
    }
    precise vec3 world;
    // Vector4f(...,1).mul uses this nested order; multiplication by w is retained.
    precise float tx=model(12)*1.0,ty=model(13)*1.0,tz=model(14)*1.0;
    world.x=madd(model(0),sum.x,madd(model(4),sum.y,madd(model(8),sum.z,tx)));
    world.y=madd(model(1),sum.x,madd(model(5),sum.y,madd(model(9),sum.z,ty)));
    world.z=madd(model(2),sum.x,madd(model(6),sum.y,madd(model(10),sum.z,tz)));
    PosedBits=floatBitsToUint(sum);WorldBits=floatBitsToUint(world);
    gl_Position=vec4(0,0,0,1);
}
