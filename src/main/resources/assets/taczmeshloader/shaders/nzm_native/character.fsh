#version 150
// Independent character adapter. PSAR/RAM channels and blink waveform are documented hypotheses.
uniform sampler2D Tex0;
uniform sampler2D Tex1;
uniform sampler2D Tex2;
uniform sampler2D Tex3;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
uniform int NzmKind;
uniform int NzmDebug;
uniform float NzmTime;
uniform vec4 NzmP0;
uniform vec4 NzmP1;
uniform vec4 NzmP2;
uniform vec4 NzmState;
uniform ivec2 NzmLightUV;
uniform ivec2 NzmOverlayUV;
in vec2 sourceUV;
in vec3 eyePosition;
in vec3 eyeNormal;
out vec4 fragColor;
const float PI=3.141592653589793;
vec3 linearRGB(vec3 s) { s=max(s,vec3(0.0)); return mix(s/12.92,pow((s+0.055)/1.055,vec3(2.4)),step(vec3(.04045),s)); }
vec3 srgbRGB(vec3 s) { s=max(s,vec3(0)); return mix(12.92*s,1.055*pow(s,vec3(1.0/2.4))-.055,step(vec3(.0031308),s)); }
ivec2 wrapTexel(ivec2 p,ivec2 size) { return (p%size+size)%size; }
vec3 safeNorm(vec3 v, vec3 fallback) {
    float len2=dot(v,v);
    return (len2>1e-12 && !isnan(len2) && !isinf(len2)) ? v*inversesqrt(len2) : fallback;
}
vec4 colorSample(sampler2D image,vec2 uv) {
    vec4 c=texture(image,uv);
    return vec4(linearRGB(c.rgb),c.a);
}
vec3 mappedNormal() {
    vec3 n=safeNorm(eyeNormal,vec3(0.0,0.0,1.0));vec3 dx=dFdx(eyePosition),dy=dFdy(eyePosition);
    vec2 tx=dFdx(sourceUV),ty=dFdy(sourceUV);
    float posScale=max(length(dx),length(dy));
    float uvScale=max(max(abs(tx.x),abs(tx.y)),max(abs(ty.x),abs(ty.y)));
    if(posScale<1e-7||uvScale<1e-7) return n;
    dx/=posScale;dy/=posScale;tx/=uvScale;ty/=uvScale;
    float det=tx.x*ty.y-tx.y*ty.x;
    if(abs(det)<1e-6) return n; // Point probes / degenerate UVs use the supplied vertex normal.
    vec3 t=(dx*ty.y-dy*tx.y)/det;t-=n*dot(n,t);
    if(dot(t,t)<1e-6) return n;
    t=safeNorm(t,vec3(1.0,0.0,0.0));vec3 rawB=(-dx*ty.x+dy*tx.x)/det;
    vec3 b=safeNorm(cross(n,t),n);
    if(dot(b,rawB)<0.0) b=-b;
    vec2 xy=(texture(Tex1,sourceUV).rg*2.0-1.0)*NzmP0.y;
    vec3 map=vec3(xy,sqrt(max(1.0-dot(xy,xy),0.0)));
    return safeNorm(t*map.x+b*map.y+n*map.z,n);
}
vec3 surfaceLight(vec3 base,vec3 n,vec3 v,float rough,float metal,float ao,float specular) {
    vec3 l=normalize(vec3(-.4,.6,.7)),h=safeNorm(v+l,l);
    float nl=max(dot(n,l),0.0),nv=max(dot(n,v),.0001),nh=max(dot(n,h),0.0),vh=clamp(dot(v,h),0.0,1.0);
    float a=rough*rough,a2=a*a,d=nh*nh*(a2-1.0)+1.0;
    float distribution=a2/(PI*d*d);float k=(rough+1.0)*(rough+1.0)/8.0;
    float geometry=(nv/(nv*(1.0-k)+k))*(nl/(nl*(1.0-k)+k));
    vec3 f0=mix(vec3(.08*specular),base,metal),f=f0+(1.0-f0)*pow(max(1.0-vh,0.0),5.0);
    vec3 spec=distribution*geometry*f/max(4.0*nl*nv,.0001);
    vec3 direct=((1.0-f)*(1.0-metal)*base/PI+spec)*nl*PI;
    return direct+base*ao*.24; // Neutral ambient adapter, not an SSS implementation.
}
void main() {
    vec3 base=colorSample(Tex0,sourceUV).rgb;
    vec4 surfaceChannels=texture(Tex3,sourceUV);
    float rough,metal,ao,specular;vec3 emission=vec3(0);
    if(NzmKind==0) {
        rough=clamp(surfaceChannels.a*NzmP0.x,.045,1.0);ao=surfaceChannels.b;specular=surfaceChannels.g;
        metal=clamp(texture(Tex2,sourceUV).r*NzmP0.z,0.0,1.0);
        // surfaceChannels.r retained as profile information; screen-space SSS is not implemented.
    } else {
        rough=clamp(surfaceChannels.r*NzmP0.x,.045,1.0);ao=surfaceChannels.g;metal=surfaceChannels.b;specular=.5;
        vec4 e=colorSample(Tex2,sourceUV);
        float wave=.5+.5*sin(2.0*PI*NzmP1.x*NzmTime);
        float blink=mix(1.0,mix(NzmP1.y,NzmP1.z,wave),NzmP2.x);
        emission=e.rgb*blink*NzmP0.w*mix(1.0,e.a,clamp(NzmP1.w,0.0,1.0));
    }
    vec3 n=mappedNormal(),v=safeNorm(-eyePosition,vec3(0.0,0.0,1.0));
    vec4 overlay=texelFetch(Sampler1,clamp(NzmOverlayUV,ivec2(0),ivec2(15)),0);
    base=mix(linearRGB(overlay.rgb),base,overlay.a);
    vec3 light=linearRGB(texelFetch(Sampler2,clamp(NzmLightUV/16,ivec2(0),ivec2(15)),0).rgb);
    vec3 radiance=surfaceLight(base,n,v,rough,metal,ao,specular)*light+emission;
    if(NzmDebug==1) radiance=base;
    else if(NzmDebug==2) radiance=emission;
    else if(NzmDebug==3) radiance=n*.5+.5;
    else if(NzmDebug==4) radiance=NzmKind==0?vec3(.9,.4,.2):vec3(.1,.6,.9);
    else if(NzmDebug==5) radiance=vec3(rough,ao,metal);
    vec3 outRgb=NzmState.w>.5?max(radiance,vec3(0)):srgbRGB(radiance);
    if(any(isnan(outRgb))||any(isinf(outRgb))) outRgb=vec3(0.0);
    fragColor=vec4(clamp(outRgb,vec3(0.0),vec3(65000.0)),clamp(NzmState.x,0.0,1.0));
}
