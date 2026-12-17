#version 150
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
uniform sampler2D Sampler3;
uniform sampler2D Sampler4;
uniform sampler2D Sampler5;
uniform mat4 ModelViewMat;
uniform sampler2D FxSceneDepth;
uniform sampler2D FxHeldDepth;
uniform mat4 FxToHandClip;
uniform vec2 FxHandDepthRange;
uniform float FxHeldOcclusion;
uniform mat4 ProjMat;
uniform vec2 FxViewport;
uniform float FxTime;
uniform int MaterialOperation;
uniform int MaterialPass;
uniform float SourceUnit;
in vec4 sourceColor;
in vec2 localUV;
in vec3 viewPosition;
in vec3 viewNormal;
flat in float age;
flat in float particleSeed;
flat in int heldSource;
flat in ivec2 atlas;
flat in int frameIndex;
flat in float frameMix;
out vec4 fragColor;
vec4 sourceSample(sampler2D image, vec2 uv) {
    vec4 value = texture(image, uv);
    value.rgb = mix(value.rgb / 12.92, pow((value.rgb + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), value.rgb));
    return value;
}
in vec3 sourceMaterialViewNormal;
uniform mat3 FxSourceViewToWorld;
uniform mat3 FxSourceLocalToWorld;
uniform int FxSourceBasisReady;
uniform int FxSourceLocalBasisReady;
vec3 fxSourceUnit(vec3 v,vec3 fallback) { return dot(v,v)>1e-20?normalize(v):fallback; }
mat3 fxSourceTangentToView() {
 vec3 N=fxSourceUnit(sourceMaterialViewNormal,vec3(0,0,1));
 vec3 x=dFdx(viewPosition),y=dFdy(viewPosition);vec2 a=dFdx(localUV),b=dFdy(localUV);
 float d=a.x*b.y-a.y*b.x;
 vec3 fallback=abs(N.z)<.99?normalize(cross(vec3(0,0,1),N)):vec3(1,0,0);
 vec3 T=abs(d)>1e-12?(x*b.y-y*a.y)/d:fallback;
 vec3 Braw=abs(d)>1e-12?(-x*b.x+y*a.x)/d:cross(N,T);
 T=fxSourceUnit(T-N*dot(N,T),fallback);
 vec3 B=fxSourceUnit(cross(N,T),vec3(0,1,0));
 if(dot(B,Braw)<0.0)B=-B;
 return mat3(T,B,N);
}
vec3 fxSourceCameraVectorTangent() {
 return transpose(fxSourceTangentToView())*fxSourceUnit(-viewPosition,vec3(0,0,1));
}
uniform int FxSourceObjectReady;
uniform vec3 FxSourceObjectCenter;
uniform float FxSourceObjectRadius;
uniform mat4 FxSourceViewToWorldPosition;
vec3 sourceOriginalItemGlow(vec3 objectCenter, float objectRadius, vec3 worldPosition,
                         vec3 tangentCameraVector, float gameTime, float itemEffectOnOff) {
    float phase = -dot(objectCenter, vec3(0.001953125))
                - worldPosition.z * 0.000500000024
                + gameTime * 0.4000000059604645 + 0.5;
    float sine = abs(sin(fract(phase) * 6.28318548 - 3.14159274));
    float root = sine >= 9.99999997e-7 ? sqrt(sine) : 0.0;
    float q = distance(objectCenter, worldPosition) / (min(root, 10.0) * objectRadius);
    float radial = min(abs(q) >= 9.99999997e-7 ? pow(abs(q), 5.0) : 0.0, 1.5);
    float vz = normalize(tangentCameraVector).z;
    float edge = vz >= 0.0 ? abs(1.0 - vz) : 1.0;
    float fresnel = edge >= 9.99999997e-7 ? pow(edge, 1.5) : 0.0;
    return itemEffectOnOff * radial * fresnel * vec3(0.519999981, 0.779999971, 1.0);
}
vec3 fxSourceOriginalItemGlow(float itemEffectOnOff) {
 // MI834 inherits the certified original scalar default zero; no runtime forced-one override.
 if(itemEffectOnOff==0.0)return vec3(0.0);
 if(FxSourceObjectReady==0)discard;
 vec3 world=(FxSourceViewToWorldPosition*vec4(viewPosition,1.0)).xyz;
 return sourceOriginalItemGlow(FxSourceObjectCenter,FxSourceObjectRadius,world,
                            fxSourceCameraVectorTangent(),FxTime,itemEffectOnOff);
}
vec4 knifeSample(sampler2D image,vec2 uv,bool srgb,ivec2 address) {
    vec2 edge=0.5/vec2(textureSize(image,0));
    for(int i=0;i<2;i++) {
        if(address[i]==2)uv[i]=1.0-abs(mod(uv[i],2.0)-1.0);
        if(address[i]!=0)uv[i]=clamp(uv[i],edge[i],1.0-edge[i]);
    }
    vec4 result=texture(image,uv);
    if(srgb)result.rgb=mix(result.rgb/12.92,pow((result.rgb+0.055)/1.055,vec3(2.4)),step(vec3(0.04045),result.rgb));
    return result;
}
void sourceLitBody(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emission,out float mask,out vec3 diffuse,out vec3 specular,out vec3 normalTS,out float roughness,out float metallic){
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
float n1 = 0.0; // a2272a5804328012ed3751f76ceab433:1647 Constant
float n2 = n1; // a2272a5804328012ed3751f76ceab433:5130 StaticSwitchParameter
float n3 = 0.0; // a2272a5804328012ed3751f76ceab433:1638 Constant
float n4 = n3; // a2272a5804328012ed3751f76ceab433:5139 StaticSwitchParameter
float n5 = 0.0; // a2272a5804328012ed3751f76ceab433:1640 Constant
float n6 = n5; // a2272a5804328012ed3751f76ceab433:5137 StaticSwitchParameter
float n7 = 0.0; // a2272a5804328012ed3751f76ceab433:1643 Constant
float n8 = n7; // a2272a5804328012ed3751f76ceab433:5138 StaticSwitchParameter
float n9 = (n6+n8); // a2272a5804328012ed3751f76ceab433:280 Add
float n10 = (n4+n9); // a2272a5804328012ed3751f76ceab433:279 Add
float n11 = (n2+n10); // a2272a5804328012ed3751f76ceab433:293 Add
float n12 = 0.0; // a2272a5804328012ed3751f76ceab433:1634 Constant
float n13 = n12; // a2272a5804328012ed3751f76ceab433:5134 StaticSwitchParameter
float n14 = (n11+n13); // a2272a5804328012ed3751f76ceab433:285 Add
float n15 = 0.0; // a2272a5804328012ed3751f76ceab433:4514 ScalarParameter
vec3 n16 = fxSourceOriginalItemGlow(n15); // a2272a5804328012ed3751f76ceab433:2568 MaterialFunctionCall
vec3 n17 = (vec3(n14)+n16); // a2272a5804328012ed3751f76ceab433:284 Add
float n18 = 0.0; // a2272a5804328012ed3751f76ceab433:1632 Constant
vec4 n19 = vec4(1.0,0.0,0.0500000007451,1.0); // a2272a5804328012ed3751f76ceab433:6234 VectorParameter
vec4 n20 = vec4(1.0,0.221595004201,0.0,1.0); // a2272a5804328012ed3751f76ceab433:6235 VectorParameter
vec3 n21 = fxSourceCameraVectorTangent(); // a2272a5804328012ed3751f76ceab433:573 CameraVector
vec2 n22 = localUV*vec2(1.0,1.0); // a2272a5804328012ed3751f76ceab433:5411 TextureCoordinate
vec2 n23 = n22; // a2272a5804328012ed3751f76ceab433:5135 StaticSwitchParameter
vec4 n24 = knifeSample(Sampler1,n23,false,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5787 TextureSampleParameter2D
vec4 n25 = knifeSample(Sampler1,n23,false,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5787 TextureSampleParameter2D
vec2 n26 = vec2((n24).a,(n25).g); // a2272a5804328012ed3751f76ceab433:483 AppendVector
float n27 = 1.0; // a2272a5804328012ed3751f76ceab433:1637 Constant
vec3 n28 = vec3(n26,n27); // a2272a5804328012ed3751f76ceab433:484 AppendVector
float n29 = 2.0; // a2272a5804328012ed3751f76ceab433:1636 Constant
vec3 n30 = (n28*vec3(n29)); // a2272a5804328012ed3751f76ceab433:3273 Multiply
float n31 = -1.0; // a2272a5804328012ed3751f76ceab433:1645 Constant
vec3 n32 = (n30+vec3(n31)); // a2272a5804328012ed3751f76ceab433:289 Add
vec3 n33 = vec3((n32).xy,sqrt(max(0.0,1.0-dot((n32).xy,(n32).xy)))); // a2272a5804328012ed3751f76ceab433:2117 DeriveNormalZ
vec3 n34 = n33; // a2272a5804328012ed3751f76ceab433:5126 StaticSwitchParameter
vec4 n35 = vec4(1.0,1.0,1.0,1.0); // a2272a5804328012ed3751f76ceab433:6240 VectorParameter
vec3 n36 = (n34*(n35).rgb); // a2272a5804328012ed3751f76ceab433:3272 Multiply
vec3 n37 = vec3(-1.0,1.0,1.0); // a2272a5804328012ed3751f76ceab433:1887 Constant3Vector
vec3 n38 = (n36*n37); // a2272a5804328012ed3751f76ceab433:3271 Multiply
vec2 n39 = localUV*vec2(0.5,0.5); // a2272a5804328012ed3751f76ceab433:5413 TextureCoordinate
vec4 n40 = knifeSample(Sampler2,n39,true,ivec2(0,0)); // a2272a5804328012ed3751f76ceab433:5541 TextureSample
vec3 n41 = mix(n36,n38,(n40).rgb); // a2272a5804328012ed3751f76ceab433:2402 LinearInterpolate
vec3 n42 = vec3(0.25,0.25,1.0); // a2272a5804328012ed3751f76ceab433:1886 Constant3Vector
vec3 n43 = (n41*n42); // a2272a5804328012ed3751f76ceab433:3270 Multiply
float n44 = dot(n21,n43); // a2272a5804328012ed3751f76ceab433:2175 DotProduct
vec4 n45 = knifeSample(Sampler0,vec2(n44),true,ivec2(1,0)); // a2272a5804328012ed3751f76ceab433:5542 TextureSample
vec3 n46 = mix((n19).rgb,(n20).rgb,vec3((n45).r)); // a2272a5804328012ed3751f76ceab433:2406 LinearInterpolate
float n47 = 4.0; // a2272a5804328012ed3751f76ceab433:4504 ScalarParameter
float n48 = ((n45).r*n47); // a2272a5804328012ed3751f76ceab433:3260 Multiply
float n49 = 0.0; // a2272a5804328012ed3751f76ceab433:4509 ScalarParameter
float n50 = (n48*n49); // a2272a5804328012ed3751f76ceab433:3269 Multiply
vec3 n51 = mix(vec3(n18),n46,vec3(n50)); // a2272a5804328012ed3751f76ceab433:2403 LinearInterpolate
vec3 n52 = (n17+n51); // a2272a5804328012ed3751f76ceab433:282 Add
float n53 = 1.0; // a2272a5804328012ed3751f76ceab433:1644 Constant
float n54 = n53; // a2272a5804328012ed3751f76ceab433:5140 StaticSwitchParameter
vec2 n55 = localUV*vec2(1.0,1.0); // a2272a5804328012ed3751f76ceab433:5409 TextureCoordinate
vec2 n56 = n55; // a2272a5804328012ed3751f76ceab433:5131 StaticSwitchParameter
vec2 n57 = n56; // a2272a5804328012ed3751f76ceab433:5132 StaticSwitchParameter
vec4 n58 = knifeSample(Sampler3,n57,true,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5800 TextureSampleParameter2D
float n59 = (n54*(n58).a); // a2272a5804328012ed3751f76ceab433:3274 Multiply
float n60 = clamp(n59,0.0,1.0); // a2272a5804328012ed3751f76ceab433:2040 ConstantClamp
float n65 = n60; // certified disabled-dither branch // a2272a5804328012ed3751f76ceab433:2401 LinearInterpolate
float n66 = clamp(n65,0.0,2.0); // a2272a5804328012ed3751f76ceab433:2041 ConstantClamp
vec4 n67 = vec4(1.0,1.0,1.0,1.0); // a2272a5804328012ed3751f76ceab433:6236 VectorParameter
vec4 n68 = knifeSample(Sampler3,n57,true,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5800 TextureSampleParameter2D
vec3 n69 = ((n67).rgb*(n68).rgb); // a2272a5804328012ed3751f76ceab433:3255 Multiply
vec4 n70 = knifeSample(Sampler5,n57,false,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5796 TextureSampleParameter2D
float n71 = 1.0; // a2272a5804328012ed3751f76ceab433:4532 ScalarParameter
float n72 = pow(max((n70).a,0.0),n71); // a2272a5804328012ed3751f76ceab433:3802 Power
float n73 = 1.0; // a2272a5804328012ed3751f76ceab433:4534 ScalarParameter
float n74 = (n72*n73); // a2272a5804328012ed3751f76ceab433:3300 Multiply
float n75 = clamp(n74,0.0,1.0); // a2272a5804328012ed3751f76ceab433:2039 ConstantClamp
vec3 n76 = (n69*vec3(n75)); // a2272a5804328012ed3751f76ceab433:3297 Multiply
float n77 = 0.40000000596; // a2272a5804328012ed3751f76ceab433:4495 ScalarParameter
vec3 n78 = n41; // a2272a5804328012ed3751f76ceab433:5127 StaticSwitchParameter
 emission=n52;mask=n66;diffuse=n76;specular=vec3(n77);normalTS=normalize(n78);
 roughness=abs(n70.g*0.949999988079071)<0.000001?0.0:pow(abs(n70.g*0.949999988079071),1.100000023841858);
 metallic=clamp(n70.r*1.100000023841858,0.0,1.0);
}
uniform int FxSourceLitMode;
uniform float FxSourceMaskClip;
uniform vec3 Light0_Direction;uniform vec3 Light1_Direction;
vec3 fxSourceMcBrdf(vec3 diffuse,vec3 specular,float metallic,float roughness,vec3 N,vec3 V,vec3 L){
 const float pi=3.141592653589793;float nl=max(dot(N,L),0.0),nv=max(dot(N,V),0.0001);if(nl<=0.0)return vec3(0);
 vec3 H=fxSourceUnit(V+L,N);float nh=max(dot(N,H),0.0),lh=max(dot(L,H),0.0);
 float r=clamp(roughness,0.04,1.0),a=r*r,a2=a*a,q=nh*nh*(a2-1.0)+1.0;
 float D=a2/(pi*q*q),k=(r+1.0)*(r+1.0)/8.0;
 float G=(nl/(nl*(1.0-k)+k))*(nv/(nv*(1.0-k)+k));
 // Explicit port convention: dielectric specular scalar maps through 0.08; source value remains .4.
 vec3 F0=mix(clamp(specular*0.08,0.0,1.0),clamp(diffuse,0.0,1.0),metallic);
 vec3 F=F0+(vec3(1)-F0)*pow(1.0-lh,5.0);
 float fd90=0.5+2.0*lh*lh*r;
 float fd=(1.0+(fd90-1.0)*pow(1.0-nl,5.0))*(1.0+(fd90-1.0)*pow(1.0-nv,5.0));
 return ((vec3(1)-F)*diffuse*(1.0-metallic)*fd/pi+D*G*F/max(4.0*nl*nv,0.0001))*nl;
}
uniform vec3 SurfaceObjectCenterView;uniform int SurfaceObjectCenterReady;uniform int SurfaceMode;uniform float SurfaceDistortionPixels;uniform sampler2D SceneColor;uniform sampler2D SceneDepth;
void sourceGlass(out vec3 diffuse,out vec3 specular,out vec3 normalTS,out float roughness,out float metallic,out float opacity,out vec2 distortion){
vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
vec2 n1 = localUV*vec2(1.0,1.0); // a2272a5804328012ed3751f76ceab433:5470 TextureCoordinate
vec2 n2 = n1; // a2272a5804328012ed3751f76ceab433:5244 StaticSwitchParameter
vec4 n3 = knifeSample(Sampler0,n2,false,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5888 TextureSampleParameter2D
vec4 n4 = knifeSample(Sampler0,n2,false,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5888 TextureSampleParameter2D
vec2 n5 = vec2((n3).a,(n4).g); // a2272a5804328012ed3751f76ceab433:515 AppendVector
float n6 = 1.0; // a2272a5804328012ed3751f76ceab433:1795 Constant
vec3 n7 = vec3(n5,n6); // a2272a5804328012ed3751f76ceab433:516 AppendVector
float n8 = 2.0; // a2272a5804328012ed3751f76ceab433:1794 Constant
vec3 n9 = (n7*vec3(n8)); // a2272a5804328012ed3751f76ceab433:3567 Multiply
float n10 = -1.0; // a2272a5804328012ed3751f76ceab433:1796 Constant
vec3 n11 = (n9+vec3(n10)); // a2272a5804328012ed3751f76ceab433:382 Add
vec3 n12 = vec3((n11).xy,sqrt(max(0.0,1.0-dot((n11).xy,(n11).xy)))); // a2272a5804328012ed3751f76ceab433:2123 DeriveNormalZ
vec3 n13 = n12; // a2272a5804328012ed3751f76ceab433:5236 StaticSwitchParameter
vec4 n14 = vec4(1.0,1.0,1.0,1.0); // a2272a5804328012ed3751f76ceab433:6325 VectorParameter
vec3 n15 = (n13*(n14).rgb); // a2272a5804328012ed3751f76ceab433:3566 Multiply
vec3 n16 = vec3(-1.0,1.0,1.0); // a2272a5804328012ed3751f76ceab433:1910 Constant3Vector
vec3 n17 = (n15*n16); // a2272a5804328012ed3751f76ceab433:3565 Multiply
vec2 n18 = localUV*vec2(0.5,0.5); // a2272a5804328012ed3751f76ceab433:5471 TextureCoordinate
vec4 n19 = knifeSample(Sampler1,n18,true,ivec2(0,0)); // a2272a5804328012ed3751f76ceab433:5556 TextureSample
vec3 n20 = mix(n15,n17,(n19).rgb); // a2272a5804328012ed3751f76ceab433:2462 LinearInterpolate
vec3 n21 = n20; // a2272a5804328012ed3751f76ceab433:5237 StaticSwitchParameter
vec4 n22 = vec4(1.0,1.0,1.0,1.0); // a2272a5804328012ed3751f76ceab433:6324 VectorParameter
vec2 n23 = localUV*vec2(1.0,1.0); // a2272a5804328012ed3751f76ceab433:5467 TextureCoordinate
vec2 n24 = n23; // a2272a5804328012ed3751f76ceab433:5239 StaticSwitchParameter
vec2 n25 = n24; // a2272a5804328012ed3751f76ceab433:5241 StaticSwitchParameter
vec4 n26 = knifeSample(Sampler2,n25,true,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5894 TextureSampleParameter2D
vec3 n27 = ((n22).rgb*(n26).rgb); // a2272a5804328012ed3751f76ceab433:3558 Multiply
vec4 n28 = knifeSample(Sampler3,n25,false,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5893 TextureSampleParameter2D
float n29 = 1.0; // a2272a5804328012ed3751f76ceab433:4811 ScalarParameter
float n30 = pow(max((n28).a,0.0),n29); // a2272a5804328012ed3751f76ceab433:3840 Power
float n31 = 0.5; // a2272a5804328012ed3751f76ceab433:4813 ScalarParameter
float n32 = (n30*n31); // a2272a5804328012ed3751f76ceab433:3580 Multiply
float n33 = clamp(n32,0.0,1.0); // a2272a5804328012ed3751f76ceab433:2087 ConstantClamp
vec3 n34 = (n27*vec3(n33)); // a2272a5804328012ed3751f76ceab433:3579 Multiply
float n35 = 0.40000000596; // a2272a5804328012ed3751f76ceab433:4794 ScalarParameter
vec4 n36 = knifeSample(Sampler3,n25,false,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5893 TextureSampleParameter2D
float n37 = 0.949999988079; // a2272a5804328012ed3751f76ceab433:4791 ScalarParameter
float n38 = ((n36).g*n37); // a2272a5804328012ed3751f76ceab433:3571 Multiply
float n39 = 1.10000002384; // a2272a5804328012ed3751f76ceab433:4792 ScalarParameter
float n40 = pow(max(n38,0.0),n39); // a2272a5804328012ed3751f76ceab433:3841 Power
float n41 = n40; // a2272a5804328012ed3751f76ceab433:5238 StaticSwitchParameter
float n42 = n41; // a2272a5804328012ed3751f76ceab433:5242 StaticSwitchParameter
vec4 n43 = knifeSample(Sampler3,n25,false,ivec2(2,0)); // a2272a5804328012ed3751f76ceab433:5893 TextureSampleParameter2D
float n44 = 1.0; // a2272a5804328012ed3751f76ceab433:4810 ScalarParameter
float n45 = ((n43).r*n44); // a2272a5804328012ed3751f76ceab433:3559 Multiply
float n46 = clamp(n45,0.0,1.0); // a2272a5804328012ed3751f76ceab433:2086 ConstantClamp
float n47 = n46; // a2272a5804328012ed3751f76ceab433:5245 StaticSwitchParameter
float n48 = (1.0-n33); // a2272a5804328012ed3751f76ceab433:3696 OneMinus
float n49 = 1.0; // a2272a5804328012ed3751f76ceab433:4803 ScalarParameter
float n50 = (abs((1.0-max(0.0,dot(n21,fxSourceCameraVectorTangent()))))<0.000001?0.0:pow(abs((1.0-max(0.0,dot(n21,fxSourceCameraVectorTangent())))),1.0)); // a2272a5804328012ed3751f76ceab433:2194 Fresnel
float n51 = 1.0; // a2272a5804328012ed3751f76ceab433:4805 ScalarParameter
float n52 = pow(max(n50,0.0),n51); // a2272a5804328012ed3751f76ceab433:3839 Power
float n53 = mix(n48,n49,n52); // a2272a5804328012ed3751f76ceab433:2464 LinearInterpolate
float n54 = 0.0; // a2272a5804328012ed3751f76ceab433:1793 Constant
vec3 n55 = SurfaceObjectCenterView/SourceUnit; // a2272a5804328012ed3751f76ceab433:3643 ObjectWorldPosition
vec3 n56 = vec3(0.0); // a2272a5804328012ed3751f76ceab433:583 CameraWorldPosition
float n57 = distance(n55,n56); // a2272a5804328012ed3751f76ceab433:2150 Distance
float n58 = 0.0; // a2272a5804328012ed3751f76ceab433:4804 ScalarParameter
float n59 = (n57/n58); // a2272a5804328012ed3751f76ceab433:2160 Divide
float n60 = -0.800000011921; // a2272a5804328012ed3751f76ceab433:4806 ScalarParameter
float n61 = (n59+n60); // a2272a5804328012ed3751f76ceab433:386 Add
float n62 = clamp(n61,0.0,1.0); // a2272a5804328012ed3751f76ceab433:2088 ConstantClamp
float n63 = mix(n54,n53,n62); // a2272a5804328012ed3751f76ceab433:2461 LinearInterpolate
float n64 = 0.0; // a2272a5804328012ed3751f76ceab433:4798 ScalarParameter
float n65 = 0.25; // a2272a5804328012ed3751f76ceab433:1792 Constant
float n66 = (n64+n65); // a2272a5804328012ed3751f76ceab433:380 Add
float n67 = mix(n53,n63,n66); // a2272a5804328012ed3751f76ceab433:2463 LinearInterpolate
vec2 n68 = localUV*vec2(1.0,1.0); // a2272a5804328012ed3751f76ceab433:5469 TextureCoordinate
float n69 = 1.0; // a2272a5804328012ed3751f76ceab433:4795 ScalarParameter
vec2 n70 = (n68*vec2(n69)); // a2272a5804328012ed3751f76ceab433:3562 Multiply
vec4 n71 = knifeSample(Sampler4,n70,true,ivec2(0,0)); // a2272a5804328012ed3751f76ceab433:5557 TextureSample
float n72 = 0.10000000149; // a2272a5804328012ed3751f76ceab433:4800 ScalarParameter
vec3 n73 = ((n71).rgb*vec3(n72)); // a2272a5804328012ed3751f76ceab433:3563 Multiply
vec3 n74 = fxSourceCameraVectorTangent(); // a2272a5804328012ed3751f76ceab433:580 CameraVector
float n75 = dot(n74,n21); // a2272a5804328012ed3751f76ceab433:2182 DotProduct
float n76 = 0.10000000149; // a2272a5804328012ed3751f76ceab433:4802 ScalarParameter
float n77 = (n75*n76); // a2272a5804328012ed3751f76ceab433:3564 Multiply
vec3 n78 = (n73+vec3(n77)); // a2272a5804328012ed3751f76ceab433:381 Add
vec3 n79 = n78; // a2272a5804328012ed3751f76ceab433:5243 StaticSwitchParameter
diffuse=n34;
specular=vec3(n35);
normalTS=n21;
roughness=n42;
metallic=n47;
opacity=n67;
distortion=(n79).xy;
normalTS=fxSourceUnit(normalTS,vec3(0,0,1));}
vec3 surfaceLinearToDisplay(vec3 value){
 vec3 c=max(value,vec3(0));
 return mix(c*12.92,1.055*pow(c,vec3(1.0/2.4))-0.055,step(vec3(0.0031308),c));
}
uniform int SurfaceMcLightingEnabled;
in vec3 surfaceMcIrradiance;
vec3 surfaceMcEnvironment(vec3 occludedDiffuse,vec3 specular,float metallic,float roughness,float ao,float nv){
 float r=clamp(roughness,0.0,1.0);
 vec4 fit=vec4(1.0,0.0425,1.04,-0.04)+r*vec4(-1.0,-0.0275,-0.572,0.022);
 float fitted=min(fit.x*fit.x,exp2(-9.28*clamp(nv,0.0,1.0)))*fit.x+fit.y;
 vec2 integrated=vec2(fit.z-1.04*fitted,fit.w+1.04*fitted);
 vec3 base=ao>0.000001?clamp(occludedDiffuse/ao,0.0,1.0):vec3(0);
 vec3 f0=mix(clamp(specular*0.08,0.0,1.0),base,metallic);
 vec3 reflected=clamp(f0*integrated.x+vec3(integrated.y),0.0,1.0);
 vec3 scattered=(vec3(1.0)-reflected)*(1.0-metallic);
 return ao*(scattered*base+reflected);
}
uniform sampler2D Sampler7;
uniform int SurfaceSceneEnabled;
uniform int PbrFlags;
uniform int PbrAlphaMode;
uniform vec4 PbrMaterial;
uniform vec4 PbrBaseColor;
uniform vec4 PbrEmissive;
uniform vec4 PbrChannels;
uniform vec4 PbrNormalParams;
uniform vec4 UvScroll;
uniform vec4 UvFlipbook;
uniform vec4 DualFlowParams;
uniform vec4 DualFlowBlend;
float pbrChannel(vec4 c, int ch) {
 if (ch == 1) return c.g;
 if (ch == 2) return c.b;
 if (ch == 3) return c.a;
 return c.r;
}
vec2 pbrAnimatedUV(vec2 baseUv) {
 vec2 uv = baseUv + UvScroll.xy * FxTime + UvScroll.zw;
 float cols = max(1.0, UvFlipbook.x);
 float rows = max(1.0, UvFlipbook.y);
 if (UvFlipbook.z > 0.0 && (cols > 1.0 || rows > 1.0)) {
  float total = max(1.0, min(cols * rows, UvFlipbook.w > 0.0 ? UvFlipbook.w : cols * rows));
  float fidx = floor(mod(max(0.0, FxTime) * UvFlipbook.z, total));
  float col = mod(fidx, cols);
  float row = floor(fidx / cols);
  uv = (fract(uv) + vec2(col, row)) / vec2(cols, rows);
 }
 return uv;
}
vec4 pbrApplyDualFlow(vec4 primary, vec4 flowSample, float weight, int mode) {
 float w = clamp(weight, 0.0, 1.0);
 if (mode == 1) return mix(primary, flowSample, w);
 if (mode == 2) return vec4(primary.rgb + flowSample.rgb * weight, clamp(primary.a + flowSample.a * w, 0.0, 1.0));
 if (mode == 3) return mix(primary, primary * flowSample, w);
 vec3 interf = clamp(primary.rgb * flowSample.rgb * 2.0 + 0.25 * (primary.rgb + flowSample.rgb), vec3(0.0), vec3(4.0));
 return vec4(mix(primary.rgb, interf, w), primary.a);
}
void genericPbrSurface(out vec3 emissive, out vec3 diffuse, out vec3 specular, out vec3 normalTS,
                       out float roughness, out float metallic, out float ao, out float opacity) {
 vec2 animUv = pbrAnimatedUV(localUV);
 vec2 baseUv = PbrNormalParams.y > 0.5 ? localUV : animUv;
 bool hasDiffuse = (PbrFlags & 1) != 0;
 bool hasNormal = (PbrFlags & 2) != 0;
 bool hasRoughness = (PbrFlags & 4) != 0;
 bool hasMetallic = (PbrFlags & 8) != 0;
 bool hasAo = (PbrFlags & 16) != 0;
 bool hasEmissive = (PbrFlags & 32) != 0;
 bool hasDualTex = (PbrFlags & 64) != 0;
 bool packedOrm = (PbrFlags & 128) != 0;
 bool normalFlipY = (PbrFlags & 256) != 0;

 int dfMode = int(floor(DualFlowBlend.y + 0.5));
 int dfTarget = int(floor(DualFlowBlend.z + 0.5));
 float dfWeight = DualFlowBlend.x;
 bool dfActive = dfWeight > 0.0001 && (hasDualTex || abs(DualFlowParams.x) > 0.0 || abs(DualFlowParams.y) > 0.0 || abs(DualFlowParams.z - 1.0) > 0.0 || abs(DualFlowParams.w - 1.0) > 0.0);
 if (dfTarget == 0) dfTarget = hasEmissive ? 2 : 1;
 vec2 flowUv = localUV * DualFlowParams.zw + DualFlowParams.xy * FxTime;

 vec4 baseTex = hasDiffuse ? sourceSample(Sampler0, baseUv) : vec4(1.0);
 if (dfActive && (dfTarget == 1 || dfTarget == 3)) {
  vec4 flowSample = hasDualTex ? sourceSample(Sampler7, flowUv) : sourceSample(Sampler0, flowUv);
  baseTex = pbrApplyDualFlow(baseTex, flowSample, dfWeight, dfMode);
 }
 diffuse = baseTex.rgb * PbrBaseColor.rgb * sourceColor.rgb;
 opacity = baseTex.a * PbrBaseColor.a * sourceColor.a;
 if (PbrAlphaMode == 1 && opacity < PbrChannels.w) discard;

 normalTS = vec3(0.0, 0.0, 1.0);
 if (hasNormal) {
  vec3 nm = texture(Sampler1, baseUv).xyz * 2.0 - 1.0;
  if (normalFlipY) nm.y = -nm.y;
  nm.xy *= PbrNormalParams.x;
  normalTS = fxSourceUnit(vec3(nm.xy, max(nm.z, 0.0001)), vec3(0.0, 0.0, 1.0));
 }

 vec4 ormSample = (packedOrm || hasRoughness) ? texture(Sampler2, baseUv) : vec4(1.0);
 roughness = PbrMaterial.x;
 if (packedOrm || hasRoughness) roughness *= pbrChannel(ormSample, int(floor(PbrChannels.x + 0.5)));
 roughness = clamp(roughness, 0.04, 1.0);

 metallic = PbrMaterial.y;
 if (hasMetallic) metallic *= pbrChannel(texture(Sampler3, baseUv), int(floor(PbrChannels.y + 0.5)));
 else if (packedOrm) metallic *= pbrChannel(ormSample, int(floor(PbrChannels.y + 0.5)));
 metallic = clamp(metallic, 0.0, 1.0);

 float aoSample = 1.0;
 if (hasAo) aoSample = pbrChannel(texture(Sampler4, baseUv), int(floor(PbrChannels.z + 0.5)));
 else if (packedOrm) aoSample = pbrChannel(ormSample, int(floor(PbrChannels.z + 0.5)));
 ao = mix(1.0, clamp(aoSample, 0.0, 1.0), clamp(PbrMaterial.z, 0.0, 1.0));
 specular = vec3(PbrMaterial.w);

 vec4 emisSample = hasEmissive ? sourceSample(Sampler5, animUv) : vec4(1.0);
 if (dfActive && (dfTarget == 2 || dfTarget == 3)) {
  vec4 flowSample = hasDualTex ? sourceSample(Sampler7, flowUv) : sourceSample(Sampler5, flowUv);
  emisSample = pbrApplyDualFlow(emisSample, flowSample, dfWeight, dfMode);
 }
 if (hasEmissive || dot(PbrEmissive.rgb, PbrEmissive.rgb) > 0.000001) {
  emissive = emisSample.rgb * PbrEmissive.rgb * PbrEmissive.a;
 } else {
  emissive = vec3(0.0);
 }
}
void main(){
 float sourceDepthUE=max(-viewPosition.z,0.0)/SourceUnit;float destinationDepthUE=sourceDepthUE;float facing=abs(dot(fxSourceUnit(sourceMaterialViewNormal,vec3(0,0,1)),fxSourceUnit(-viewPosition,vec3(0,0,1))));
 vec3 se=vec3(0),sd,ss,sn;float sm=1.0,sr,smetal,sao=1.0,opacity=1.0;vec2 distortion=vec2(0);
 if(SurfaceMode==1){sourceLitBody(sourceDepthUE,destinationDepthUE,facing,se,sm,sd,ss,sn,sr,smetal);if(sm<0.33329999446868896)discard;}
 else if(SurfaceMode==2){if(SurfaceObjectCenterReady!=1)discard;sourceGlass(sd,ss,sn,sr,smetal,opacity,distortion);}
 else if(SurfaceMode==3){genericPbrSurface(se,sd,ss,sn,sr,smetal,sao,opacity);}
 else discard;
 smetal=clamp(smetal,0.0,1.0);vec3 N=fxSourceUnit(fxSourceTangentToView()*sn,vec3(0,0,1));vec3 V=fxSourceUnit(-viewPosition,vec3(0,0,1));
 vec3 direct0=0.6*fxSourceMcBrdf(sd,ss,smetal,sr,N,V,fxSourceUnit(Light0_Direction,vec3(0,0,1)));
 vec3 direct1=0.6*fxSourceMcBrdf(sd,ss,smetal,sr,N,V,fxSourceUnit(Light1_Direction,vec3(0,0,1)));
 vec3 lit=se+sd*(1.0-smetal)*0.4*sao;
 lit+=(direct0+direct1)*sao;
 if(SurfaceMode==1&&SurfaceMcLightingEnabled==1){
  float ao=clamp(knifeSample(Sampler5,localUV,false,ivec2(2,0)).a,0.0,1.0);
  vec3 environment=surfaceMcEnvironment(sd,ss,smetal,sr,ao,abs(dot(N,V)));
  lit=se+surfaceMcIrradiance*(0.4*environment+direct0+direct1);
 }else if(SurfaceMode==3&&SurfaceMcLightingEnabled==1){
  vec3 environment=surfaceMcEnvironment(sd*sao,ss,smetal,sr,sao,abs(dot(N,V)));
  lit=se+surfaceMcIrradiance*(0.4*environment+(direct0+direct1)*sao);
 }
 lit=surfaceLinearToDisplay(lit);
 if(SurfaceMode==1){fragColor=vec4(lit,1);return;}
 if(SurfaceMode==3){
  if(SurfaceSceneEnabled==1){
   vec2 uv=gl_FragCoord.xy/FxViewport;
   vec3 through=texture(SceneColor,clamp(uv,vec2(0),vec2(1))).rgb;
   fragColor=vec4(mix(through,lit,clamp(opacity,0.0,1.0)),1);
  }else{
   fragColor=vec4(lit,PbrAlphaMode==2?clamp(opacity,0.0,1.0):1.0);
  }
  return;
 }
 vec2 uv=gl_FragCoord.xy/FxViewport;vec2 displaced=clamp(uv+vec2(distortion.x,-distortion.y)*SurfaceDistortionPixels/FxViewport,vec2(0),vec2(1));
 // This explicit MC screen mapping preserves original graph Distortion, with D3D-down -> GL-up Y.
 if(texture(SceneDepth,displaced).r<gl_FragCoord.z-0.00001)displaced=uv;
 vec3 through=texture(SceneColor,displaced).rgb;
 // Already composed against the independent snapshot: alpha one avoids blending the scene twice.
 fragColor=vec4(mix(through,lit,clamp(opacity,0.0,1.0)),1);
}
