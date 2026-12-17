#version 400 core
layout(points) in;
layout(triangle_strip,max_vertices=3) out;
flat in uint InputTriangle[];
uniform usamplerBuffer PosedWords;
uniform usamplerBuffer TriangleWords;
uniform usamplerBuffer AttributeWords;
uniform bool DrawOverride;
uniform uvec4 DrawWords;
flat out uvec4 Word0;
flat out uvec4 Word1;
flat out uvec4 Word2;
flat out uvec2 Word3;
uint attrWord(int vertex,int offset) {
    if (DrawOverride && offset>=3 && offset<=6) return DrawWords[offset-3];
    return texelFetch(AttributeWords,vertex*8+offset).r;
}
vec2 uv(int vertex) { return uintBitsToFloat(uvec2(attrWord(vertex,1),attrWord(vertex,2))); }
vec3 position(uint vertex,int offset) {
    int address=int(vertex)*6+offset;
    return uintBitsToFloat(uvec3(texelFetch(PosedWords,address).r,texelFetch(PosedWords,address+1).r,texelFetch(PosedWords,address+2).r));
}
int javaInt(float x) {
    if (isnan(x)) return 0;
    if (x>=2147483648.0) return 2147483647;
    if (x<=-2147483648.0) return (-2147483647-1);
    return int(x);
}
uint packNormI8(vec4 v) {
    precise vec4 scaled=v*127.0;
    uvec4 b=uvec4(javaInt(scaled.x),javaInt(scaled.y),javaInt(scaled.z),javaInt(scaled.w))&255u;
    return b.x|(b.y<<8)|(b.z<<16)|(b.w<<24);
}
float reciprocalLength(float s) { return s==0.0 ? 1.0 : float(1.0lf/sqrt(double(s))); }
void main() {
    int triangle=int(InputTriangle[0]);
    uvec3 indices=uvec3(texelFetch(TriangleWords,triangle*5).r,texelFetch(TriangleWords,triangle*5+1).r,texelFetch(TriangleWords,triangle*5+2).r);
    precise vec3 pp=position(indices.x,0),pq=position(indices.y,0),pr=position(indices.z,0);
    precise vec3 fu=pq-pp,fv=pr-pp;
    precise vec3 fn;
    fn.x=fu.y*fv.z-fu.z*fv.y;fn.y=fu.z*fv.x-fu.x*fv.z;fn.z=fu.x*fv.y-fu.y*fv.x;
    precise float area=(fn.x*fn.x+fn.y*fn.y)+fn.z*fn.z;
    if(area<1e-16) return;
    // Keep the original a,b,c,c quad computation even though the captured draw has three nondegenerate vertices.
    precise vec3 p0=position(indices.x,3),p1=position(indices.y,3),p2=position(indices.z,3),p3=p2;
    precise vec3 e0=p2-p0,e1=p3-p1;
    precise vec3 n;
    n.x=e0.y*e1.z-e0.z*e1.y;
    n.y=e0.z*e1.x-e0.x*e1.z;
    n.z=e0.x*e1.y-e0.y*e1.x;
    precise float n2=(n.x*n.x+n.y*n.y)+n.z*n.z;
    precise float lengthN=float(sqrt(double(n2)));
    if(lengthN!=0.0) n=vec3(float(double(n.x)/double(lengthN)),float(double(n.y)/double(lengthN)),float(double(n.z)/double(lengthN)));
    precise vec2 uv0=uv(int(indices.x)),uv1=uv(int(indices.y)),uv2=uv(int(indices.z));
    precise vec3 edge1=p1-p0,edge2=p2-p0;
    precise vec2 du1=uv1-uv0,du2=uv2-uv0;
    precise float determinant=du1.x*du2.y-du2.x*du1.y;
    precise float r=determinant==0.0 ? 1.0 : float(1.0lf/double(determinant));
    precise vec3 t=r*(du2.y*edge1-du1.y*edge2);
    precise float t2=(t.x*t.x+t.y*t.y)+t.z*t.z;
    precise float rt=reciprocalLength(t2);
    t=t*rt;
    precise vec3 b=r*((-du2.x)*edge1+du1.x*edge2);
    precise float b2=(b.x*b.x+b.y*b.y)+b.z*b.z;
    precise float rb=reciprocalLength(b2);
    b=b*rb;
    precise vec3 crossTN;
    crossTN.x=t.y*n.z-t.z*n.y;
    crossTN.y=t.z*n.x-t.x*n.z;
    crossTN.z=t.x*n.y-t.y*n.x;
    precise float handed=(b.x*crossTN.x+b.y*crossTN.y)+b.z*crossTN.z;
    uint normal=packNormI8(vec4(n,0.0));
    uint tangent=packNormI8(vec4(t,handed<0.0 ? -1.0 : 1.0));
    uint u=texelFetch(TriangleWords,triangle*5+3).r,v=texelFetch(TriangleWords,triangle*5+4).r;
    for(int i=0;i<3;i++) {
        int vertex=int(indices[i]),address=vertex*6+3;
        Word0=uvec4(texelFetch(PosedWords,address).r,texelFetch(PosedWords,address+1).r,texelFetch(PosedWords,address+2).r,attrWord(vertex,0));
        Word1=uvec4(attrWord(vertex,1),attrWord(vertex,2),attrWord(vertex,3),attrWord(vertex,4));
        Word2=uvec4(normal,attrWord(vertex,5),(attrWord(vertex,6)&65535u)|(u<<16),(u>>16)|(v<<16));
        Word3=uvec2((v>>16)|(tangent<<16),tangent>>16);
        gl_Position=vec4(0,0,0,1);EmitVertex();
    }
    EndPrimitive();
}
