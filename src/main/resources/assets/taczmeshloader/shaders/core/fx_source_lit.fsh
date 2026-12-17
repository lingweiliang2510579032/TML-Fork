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
float linearDepth(float windowDepth) {
    // Standard MC perspective projection. The captured texture and draw must share projection.
    return ProjMat[3][2] / (windowDepth * 2.0 - 1.0 + ProjMat[2][2]);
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
vec4 knifeAtlasSample(sampler2D image,bool srgb) {
    int frame=clamp(frameIndex,0,atlas.x*atlas.y-1);
    ivec2 cell=ivec2(frame%atlas.x,frame/atlas.x);
    vec4 result=knifeSample(image,(localUV+vec2(cell))/vec2(atlas),srgb,ivec2(0));
    if(frameMix>0.0 && frame+1<atlas.x*atlas.y) {
        ivec2 next=ivec2((frame+1)%atlas.x,(frame+1)/atlas.x);
        result=mix(result,knifeSample(image,(localUV+vec2(next))/vec2(atlas),srgb,ivec2(0)),frameMix);
    }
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
void sourceLitPaper(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emission,out float mask,out vec3 diffuse,out vec3 specular,out vec3 normalTS,out float roughness,out float metallic){
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
vec2 n1 = localUV*vec2(1.0,1.0); // 41ff27c7156deb10d795647fe6bec4ee:96 TextureCoordinate
vec4 n2 = dynamic4; // 41ff27c7156deb10d795647fe6bec4ee:55 MeshEmitterDynamicParameter
float n3 = 1.0; // 41ff27c7156deb10d795647fe6bec4ee:44 Constant
vec2 n4 = vec2((n2).a,n3); // 41ff27c7156deb10d795647fe6bec4ee:14 AppendVector
vec2 n5 = (n1+n4); // 41ff27c7156deb10d795647fe6bec4ee:8 Add
vec4 n6 = knifeSample(Sampler0,n5,true,ivec2(0,0)); // 41ff27c7156deb10d795647fe6bec4ee:107 TextureSampleParameterMeshSubUV
float n7 = 0.5; // 41ff27c7156deb10d795647fe6bec4ee:81 ScalarParameter
vec3 n8 = ((n6).rgb*vec3(n7)); // 41ff27c7156deb10d795647fe6bec4ee:68 Multiply
vec4 n9 = sourceColor; // 41ff27c7156deb10d795647fe6bec4ee:58 MeshEmitterVertexColor
vec3 n10 = (n8*(n9).rgb); // 41ff27c7156deb10d795647fe6bec4ee:71 Multiply
vec4 n11 = knifeAtlasSample(Sampler1,true); // 41ff27c7156deb10d795647fe6bec4ee:60 MeshSubUV
float n12 = 0.899999976158; // 41ff27c7156deb10d795647fe6bec4ee:45 Constant
vec3 n13 = ((n6).rgb*vec3(n12)); // 41ff27c7156deb10d795647fe6bec4ee:67 Multiply
 emission=n10;mask=((n11).rgb).r;diffuse=n13;specular=vec3(0.0);normalTS=normalize(vec3(0,0,1));
 roughness=1.0;
 metallic=0.0;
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

void main() {
    float sourceDepthUE = linearDepth(gl_FragCoord.z) / SourceUnit;
    float destinationDepthUE = linearDepth(texture(FxSceneDepth, gl_FragCoord.xy / FxViewport).r) / SourceUnit;
    float facing = abs(dot(viewNormal / max(length(viewNormal), 0.000001),
                           -viewPosition / max(length(viewPosition), 0.000001)));
    vec3 sd, ss, sn, se;
    float sm, sr, smetal;
    vec3 emissive;
    if (MaterialOperation == 509 && FxSourceLitMode == 1) {
        sourceLitBody(sourceDepthUE, destinationDepthUE, facing, se, sm, sd, ss, sn, sr, smetal);
        if (sm < 0.33329999446868896) discard;
        vec3 N = normalize(fxSourceTangentToView() * sn);
        vec3 V = fxSourceUnit(-viewPosition, vec3(0, 0, 1));
        emissive = se + sd * (1.0 - smetal) * 0.4;
        emissive += 0.6 * fxSourceMcBrdf(sd, ss, smetal, sr, N, V, fxSourceUnit(Light0_Direction, vec3(0, 0, 1)));
        emissive += 0.6 * fxSourceMcBrdf(sd, ss, smetal, sr, N, V, fxSourceUnit(Light1_Direction, vec3(0, 0, 1)));
    } else if (MaterialOperation == 508 && FxSourceLitMode == 2) {
        sourceLitPaper(sourceDepthUE, destinationDepthUE, facing, se, sm, sd, ss, sn, sr, smetal);
        if (FxSourceMaskClip < 0.0) discard;
        if (sm < FxSourceMaskClip) discard;
        vec3 N = normalize(fxSourceTangentToView() * sn);
        float lit = 0.4 + 0.6 * max(dot(N, fxSourceUnit(Light0_Direction, vec3(0, 0, 1))), 0.0)
                        + 0.6 * max(dot(N, fxSourceUnit(Light1_Direction, vec3(0, 0, 1))), 0.0);
        emissive = se + sd * (lit / 3.141592653589793);
    } else {
        discard;
    }
    fragColor = vec4(emissive, 1.0);
}
