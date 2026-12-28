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
uniform float FxHandDepthMin;
uniform float FxHandDepthMax;
uniform float FxHeldOcclusion;
uniform float FxGunOcclusion;
uniform mat4 ProjMat;
uniform vec2 FxViewport;
uniform float FxTime;
uniform int MaterialOperation;
uniform int MaterialPass;
uniform float SourceUnit;
uniform float u_DepthFadeDistance;
uniform float u_SubUVBlend;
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
// Source Texture.SRGB was not serialized: inherited true is a documented candidate default.
vec4 sourceSample(sampler2D image, vec2 uv) {
    vec4 value = texture(image, uv);
    value.rgb = mix(value.rgb / 12.92, pow((value.rgb + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), value.rgb));
    return value;
}
vec4 atlasSample() {
    int frame = clamp(frameIndex, 0, atlas.x * atlas.y - 1);
    ivec2 cell = ivec2(frame % atlas.x, frame / atlas.x);
    vec4 value = sourceSample(Sampler0, (localUV + vec2(cell)) / vec2(atlas));
    if (u_SubUVBlend > 0.5 && frameMix > 0.0 && frame + 1 < atlas.x * atlas.y) {
        ivec2 nextCell = ivec2((frame + 1) % atlas.x, (frame + 1) / atlas.x);
        value = mix(value, sourceSample(Sampler0, (localUV + vec2(nextCell)) / vec2(atlas)), frameMix);
    }
    return value;
}
float linearDepth(float windowDepth) {
    // Standard MC perspective projection. The captured texture and draw must share projection.
    return ProjMat[3][2] / (windowDepth * 2.0 - 1.0 + ProjMat[2][2]);
}
float sphereMask(vec2 uv, float radius, float hardness) {
    float distance = length(uv - vec2(0.5));
    if (hardness >= 1.0) return distance < radius ? 1.0 : 0.0;
    return clamp((1.0 - distance / radius) / max(1.0 - hardness, 0.00001), 0.0, 1.0);
}

// Generated from original M_Radial_Boost graph. Candidate only; no invented texture/alpha fallback.
// UV = original mesh UV0; cameraVectorTangent is normalized pixel-to-camera in mesh tangent space.
// particleColor is Cascade MeshEmitterVertexColor, not PSKX per-vertex colour. vertexColor is unused.
// Time is source material global elapsed seconds, not normalized particle age.
// Sampler WRAP is an inherited-default assumption (AddressX/Y not serialized).
// SRGB flags are explicit unresolved source-texture defaults, never inferred from names.
// Depth arguments MUST be original-equivalent unnormalized linear UE depth units. No constant-depth fallback.
struct FxRadialBoostInputs { vec2 uv; vec4 particleColor; vec4 dynamic4; float timeSeconds; vec3 cameraVectorTangent; vec4 vertexColor; };
struct FxRadialBoostParams { vec4 Color1; vec4 Color2; float X_Component; float Y_Component; float EdgeFadeOut; float TextureRotation; float DepthBiasAlpha; };
vec2 fxRadialBoostRotateUV(vec2 uv, vec2 center, float angle) {
    vec2 p = uv-center; float c=cos(angle), s=sin(angle);
    return vec2(c*p.x-s*p.y, s*p.x+c*p.y)+center;
}
vec4 fxRadialBoostSample(sampler2D image, vec2 uv, bool sourceSrgb) {
    vec4 result=texture(image,uv);
    if (sourceSrgb) result.rgb=mix(result.rgb/12.92,pow((result.rgb+0.055)/1.055,vec3(2.4)),step(vec3(0.04045),result.rgb));
    return result;
}
float fxRadialBoostDepthAlpha(float alpha, float bias, float biasScale, float sourceDepthUE, float destinationDepthUE) {
    // Epic UE3 DepthBiasBlendUsage equation; Alpha input retained as scalar opacity multiplier.
    float distance=destinationDepthUE-sourceDepthUE;
    float fadeDistance=(1.0-bias)*biasScale;
    if (distance<0.0) return 0.0;
    if (fadeDistance <= 0.0 || distance>fadeDistance) return alpha;
    return alpha*clamp(distance/fadeDistance,0.0,1.0);
}

FxRadialBoostParams fxRadialBoostOutParams() {
    FxRadialBoostParams result;
    result.Color1 = vec4(1.0, 0.24005317688, 0.127138257027, 5.0);
    result.X_Component = 1.0;
    result.Y_Component = 1.0;
    result.EdgeFadeOut = 3.0;
    result.TextureRotation = 0.5;
    result.Color2 = vec4(1.0, 0.289628326893, 0.0, 20.0);
    result.DepthBiasAlpha = 0.8;
    return result;
}

FxRadialBoostParams fxRadialBoostCenterParams() {
    FxRadialBoostParams result;
    result.Color1 = vec4(1.0, 0.211019575596, 0.0851098895073, 5.0);
    result.X_Component = 3.0;
    result.Y_Component = 1.0;
    result.EdgeFadeOut = 4.0;
    result.TextureRotation = 0.5;
    result.Color2 = vec4(1.0, 0.289628326893, 0.0, 20.0);
    result.DepthBiasAlpha = 0.8;
    return result;
}

vec3 fxRadialBoostEmissive(FxRadialBoostInputs inputs, FxRadialBoostParams params, sampler2D colorNoise, sampler2D noiseRay, bool colorNoiseSrgb, bool noiseRaySrgb, float sourceDepthUE, float destinationDepthUE) {
    vec4 n20851 = params.Color1; // MaterialExpressionVectorParameter_1
    vec3 n19029 = (n20851).rgb * vec3((n20851).a); // MaterialExpressionMultiply_17
    vec4 n20852 = params.Color2; // MaterialExpressionVectorParameter_2
    vec3 n19024 = (n20852).rgb * vec3((n20852).a); // MaterialExpressionMultiply_2
    vec2 n20219 = inputs.uv * vec2(1.0, 1.0); // MaterialExpressionTextureCoordinate_2
    float n17250 = (n20219).r; // MaterialExpressionComponentMask_2
    float n19028 = n17250 * n17250; // MaterialExpressionMultiply_15
    vec3 n18273 = mix(n19029, n19024, n19028); // MaterialExpressionLinearInterpolate_1
    vec4 n18396 = inputs.particleColor; // MaterialExpressionMeshEmitterVertexColor_1
    vec3 n19037 = n18273 * (n18396).rgb; // MaterialExpressionMultiply_5
    return n19037;
}


float fxRadialBoostOpacity(FxRadialBoostInputs inputs, FxRadialBoostParams params, sampler2D colorNoise, sampler2D noiseRay, bool colorNoiseSrgb, bool noiseRaySrgb, float sourceDepthUE, float destinationDepthUE) {
    vec2 n20218 = inputs.uv * vec2(1.0, 5.0); // MaterialExpressionTextureCoordinate_1
    float n19840 = params.X_Component; // MaterialExpressionScalarParameter_1
    float n19841 = params.Y_Component; // MaterialExpressionScalarParameter_2
    vec2 n17027 = vec2(n19840, n19841); // MaterialExpressionAppendVector_1
    vec2 n19035 = n20218 * n17027; // MaterialExpressionMultiply_22
    vec2 n20220 = inputs.uv * vec2(10.0, 8.0); // MaterialExpressionTextureCoordinate_3
    float n20777 = inputs.timeSeconds; // MaterialExpressionTime_1
    vec4 n18372 = inputs.dynamic4; // MaterialExpressionMeshEmitterDynamicParameter_1
    float n19041 = n20777 * (n18372).g; // MaterialExpressionMultiply_10
    vec2 n19396 = n20220 + n19041 * vec2(4.0, 0.0); // MaterialExpressionPanner_6
    vec4 n20555 = fxRadialBoostSample(colorNoise, n19396, colorNoiseSrgb); // MaterialExpressionTextureSample_7
    vec2 n19397 = n20220 + n19041 * vec2(10.0, 0.0); // MaterialExpressionPanner_7
    vec4 n20556 = fxRadialBoostSample(colorNoise, n19397, colorNoiseSrgb); // MaterialExpressionTextureSample_8
    float n16911 = (n20555).r + (n20556).r; // MaterialExpressionAdd_3
    float n17727 = 0.02; // MaterialExpressionConstant_7
    float n19025 = n16911 * n17727; // MaterialExpressionMultiply_11
    vec2 n16912 = n19035 + vec2(n19025); // MaterialExpressionAdd_5
    vec2 n19394 = n16912 + n19041 * vec2(4.0, -1.0); // MaterialExpressionPanner_1
    float n19843 = params.TextureRotation; // MaterialExpressionScalarParameter_4
    vec2 n19683 = fxRadialBoostRotateUV(n19394, vec2(0.5, 0.0), n19843 * 3.141592); // MaterialExpressionRotator_1
    vec4 n20553 = fxRadialBoostSample(noiseRay, n19683, noiseRaySrgb); // MaterialExpressionTextureSample_1
    vec3 n18087 = clamp((n20553).rgb, 0.0, 1.0); // MaterialExpressionConstantClamp_3
    vec2 n20221 = inputs.uv * vec2(1.5, 6.0); // MaterialExpressionTextureCoordinate_4
    vec2 n17028 = vec2(n19840, n19841); // MaterialExpressionAppendVector_3
    vec2 n19034 = n20221 * n17028; // MaterialExpressionMultiply_21
    vec2 n19395 = n19034 + n19041 * vec2(10.0, -1.0); // MaterialExpressionPanner_2
    vec2 n19684 = fxRadialBoostRotateUV(n19395, vec2(0.5, 0.5), n19843 * 3.141592); // MaterialExpressionRotator_2
    vec4 n20554 = fxRadialBoostSample(noiseRay, n19684, noiseRaySrgb); // MaterialExpressionTextureSample_2
    vec3 n18089 = clamp((n20554).rgb, 0.0, 1.0); // MaterialExpressionConstantClamp_6
    vec3 n16910 = n18087 + n18089; // MaterialExpressionAdd_2
    vec2 n20219 = inputs.uv * vec2(1.0, 1.0); // MaterialExpressionTextureCoordinate_2
    float n17249 = (n20219).r; // MaterialExpressionComponentMask_1
    float n19283 = 1.0 - n17249; // MaterialExpressionOneMinus_1
    float n17975 = (n19283 + -0.025) * 2.0; // MaterialExpressionConstantBiasScale_1
    float n18088 = clamp(n17975, 0.0, 1.0); // MaterialExpressionConstantClamp_4
    float n17250 = (n20219).r; // MaterialExpressionComponentMask_2
    float n19028 = n17250 * n17250; // MaterialExpressionMultiply_15
    float n19027 = n18088 * n19028; // MaterialExpressionMultiply_13
    vec3 n19039 = n16910 * vec3(n19027); // MaterialExpressionMultiply_7
    vec3 n19026 = n19039 * n19039; // MaterialExpressionMultiply_12
    vec3 n17058 = inputs.cameraVectorTangent; // MaterialExpressionCameraVector_1
    vec3 n17955 = vec3(0.0, 0.0, 1.0); // MaterialExpressionConstant3Vector_1
    float n18217 = dot(n17058, n17955); // MaterialExpressionDotProduct_1
    float n16685 = abs(n18217); // MaterialExpressionAbs_1
    float n19842 = params.EdgeFadeOut; // MaterialExpressionScalarParameter_3
    float n19598 = pow(n16685, n19842); // MaterialExpressionPower_1
    vec3 n19030 = n19026 * vec3(n19598); // MaterialExpressionMultiply_18
    vec4 n18396 = inputs.particleColor; // MaterialExpressionMeshEmitterVertexColor_1
    vec3 n19038 = n19030 * vec3((n18396).a); // MaterialExpressionMultiply_6
    float n19844 = params.DepthBiasAlpha; // MaterialExpressionScalarParameter_5
    float n18174 = fxRadialBoostDepthAlpha((n19038).r, n19844, 1024.0, sourceDepthUE, destinationDepthUE); // MaterialExpressionDepthBiasedAlpha_1
    return n18174;
}


float fxRadialBoostDistortion(FxRadialBoostInputs inputs, FxRadialBoostParams params, sampler2D colorNoise, sampler2D noiseRay, bool colorNoiseSrgb, bool noiseRaySrgb, float sourceDepthUE, float destinationDepthUE) {
    vec2 n20219 = inputs.uv * vec2(1.0, 1.0); // MaterialExpressionTextureCoordinate_2
    float n17249 = (n20219).r; // MaterialExpressionComponentMask_1
    float n19283 = 1.0 - n17249; // MaterialExpressionOneMinus_1
    float n17975 = (n19283 + -0.025) * 2.0; // MaterialExpressionConstantBiasScale_1
    float n18088 = clamp(n17975, 0.0, 1.0); // MaterialExpressionConstantClamp_4
    float n17250 = (n20219).r; // MaterialExpressionComponentMask_2
    float n19028 = n17250 * n17250; // MaterialExpressionMultiply_15
    float n19027 = n18088 * n19028; // MaterialExpressionMultiply_13
    vec3 n17058 = inputs.cameraVectorTangent; // MaterialExpressionCameraVector_1
    vec3 n17955 = vec3(0.0, 0.0, 1.0); // MaterialExpressionConstant3Vector_1
    float n18217 = dot(n17058, n17955); // MaterialExpressionDotProduct_1
    float n16685 = abs(n18217); // MaterialExpressionAbs_1
    float n19842 = params.EdgeFadeOut; // MaterialExpressionScalarParameter_3
    float n19598 = pow(n16685, n19842); // MaterialExpressionPower_1
    vec2 n20220 = inputs.uv * vec2(10.0, 8.0); // MaterialExpressionTextureCoordinate_3
    float n20777 = inputs.timeSeconds; // MaterialExpressionTime_1
    vec4 n18372 = inputs.dynamic4; // MaterialExpressionMeshEmitterDynamicParameter_1
    float n19041 = n20777 * (n18372).g; // MaterialExpressionMultiply_10
    vec2 n19396 = n20220 + n19041 * vec2(4.0, 0.0); // MaterialExpressionPanner_6
    vec4 n20555 = fxRadialBoostSample(colorNoise, n19396, colorNoiseSrgb); // MaterialExpressionTextureSample_7
    vec2 n19397 = n20220 + n19041 * vec2(10.0, 0.0); // MaterialExpressionPanner_7
    vec4 n20556 = fxRadialBoostSample(colorNoise, n19397, colorNoiseSrgb); // MaterialExpressionTextureSample_8
    float n16911 = (n20555).r + (n20556).r; // MaterialExpressionAdd_3
    float n18086 = clamp(n16911, 0.0, 1.0); // MaterialExpressionConstantClamp_2
    float n19040 = n19598 * n18086; // MaterialExpressionMultiply_9
    float n19033 = n19040 * (n18372).r; // MaterialExpressionMultiply_3
    vec4 n18396 = inputs.particleColor; // MaterialExpressionMeshEmitterVertexColor_1
    float n19036 = n19033 * (n18396).a; // MaterialExpressionMultiply_4
    float n19032 = n19598 * n19036; // MaterialExpressionMultiply_20
    float n19031 = n19027 * n19032; // MaterialExpressionMultiply_19
    float n19844 = params.DepthBiasAlpha; // MaterialExpressionScalarParameter_5
    float n18175 = fxRadialBoostDepthAlpha(n19031, n19844, 1024.0, sourceDepthUE, destinationDepthUE); // MaterialExpressionDepthBiasedAlpha_2
    return n18175;
}


vec4 fxRadialBoost_OutDynamic(float normalizedAge) { return vec4(mix(4.0, 1.0, normalizedAge), 2.0, 0.0, 0.0); }

vec4 fxRadialBoost_CoreDynamic(float normalizedAge) { return vec4(mix(1.0, 1.0, normalizedAge), 2.0, 0.0, 0.0); }

vec4 fxRadialBoost_CenterDynamic(float normalizedAge) { return vec4(mix(1.0, 0.0, normalizedAge), 2.0, 0.0, 0.0); }

// Spawn-time scale helpers use cooked LockedAxes results, then source SizeScale (.03,.03,.03).
// These scales are dimensionless. Mesh unit conversion and socket transform belong to the host.
vec3 fxRadialBoost_OutScale() { return vec3(0.75,0.5,0.5)*0.03; }
vec3 fxRadialBoost_CoreScale(vec2 random01) {
    vec2 size=mix(vec2(0.6,0.5),vec2(0.7,0.7),random01);
    return vec3(size.x,size.y,size.y)*0.03;
}
vec3 fxRadialBoost_CenterScale() { return vec3(0.75)*0.03; }
// UE source-axis turns. Sample ONCE per particle; this is not a continuous rotation-rate curve.
vec3 fxRadialBoostSpawnRotationTurns(float random01) { return vec3(mix(-1.0,1.0,random01),0.0,0.0); }
vec4 fxRadialBoostParticleColor(float normalizedAge) { return vec4(1.0); }





// UE3 source enums and target enums have different orders.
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
vec3 fxSourceReflectionVectorTangent(vec3 normalTS) {
 vec3 V=fxSourceCameraVectorTangent();
 // Normal comes from the reachable material Normal input; no flat-normal substitution.
 return -V+normalTS*dot(normalTS,V)*2.0;
}
vec3 fxSourceTransform(vec3 direction,int sourceSpace,int targetSpace) {
 mat3 T=fxSourceTangentToView();
 if(sourceSpace==2&&targetSpace==1)return T*direction;
 if(sourceSpace==3&&targetSpace==3)return transpose(T)*direction;
 if(sourceSpace==2&&targetSpace==3)return direction;
 if(sourceSpace==3&&targetSpace==1)return direction;
 if((sourceSpace==1||targetSpace==2)&&FxSourceLocalBasisReady==0)discard;
 if(FxSourceBasisReady==0)discard; // Unknown source-world basis fails closed.
 vec3 w;
 if(sourceSpace==0)w=direction;
 else if(sourceSpace==1)w=FxSourceLocalToWorld*direction;
 else if(sourceSpace==2)w=FxSourceViewToWorld*T*direction;
 else if(sourceSpace==3)w=FxSourceViewToWorld*direction;
 else {discard;return vec3(0);}
 if(targetSpace==0)return w;
 if(targetSpace==2)return inverse(FxSourceLocalToWorld)*w;
 vec3 v=inverse(FxSourceViewToWorld)*w;
 if(targetSpace==1)return v;
 if(targetSpace==3)return transpose(T)*v;
 discard;return vec3(0);
}
vec4 fxSourceSampleCube(int cubeIndex,vec3 d,bool srgb) {
 vec3 a=abs(d);if(max(a.x,max(a.y,a.z))<1e-20)discard;
 float face;vec2 uv;
 if(a.x>=a.y&&a.x>=a.z){if(d.x>=0.0){face=0;uv=vec2(-d.z,-d.y)/a.x;}else{face=1;uv=vec2(d.z,-d.y)/a.x;}}
 else if(a.y>=a.z){if(d.y>=0.0){face=2;uv=vec2(d.x,d.z)/a.y;}else{face=3;uv=vec2(d.x,-d.z)/a.y;}}
 else {if(d.z>=0.0){face=4;uv=vec2(d.x,-d.y)/a.z;}else{face=5;uv=vec2(-d.x,-d.y)/a.z;}}
 ivec2 sz;
 if(cubeIndex==0)sz=textureSize(Sampler0,0);else if(cubeIndex==1)sz=textureSize(Sampler1,0);
 else if(cubeIndex==2)sz=textureSize(Sampler2,0);else if(cubeIndex==3)sz=textureSize(Sampler3,0);
 else if(cubeIndex==4)sz=textureSize(Sampler4,0);else {discard;return vec4(0);}
 if(sz.x!=6*sz.y||sz.y<=0)discard;
 uv=clamp(uv*.5+.5,vec2(.5/float(sz.y)),vec2(1.0-.5/float(sz.y)));
 uv=vec2((face+uv.x)/6.0,uv.y);vec4 c;
 if(cubeIndex==0)c=textureLod(Sampler0,uv,0.0);else if(cubeIndex==1)c=textureLod(Sampler1,uv,0.0);
 else if(cubeIndex==2)c=textureLod(Sampler2,uv,0.0);else if(cubeIndex==3)c=textureLod(Sampler3,uv,0.0);else c=textureLod(Sampler4,uv,0.0);
 if(srgb)c.rgb=mix(c.rgb/12.92,pow((c.rgb+.055)/1.055,vec3(2.4)),step(vec3(.04045),c.rgb));
 return c;
}

uniform int FxSourceObjectReady;
uniform vec3 FxSourceObjectCenter;
uniform float FxSourceObjectRadius;
uniform mat4 FxSourceViewToWorldPosition;
// Recovered from original source cooked MI834 SM3 shader, not a replacement design.
// Contract: original UE world positions/radius; unnormalized tangent-space camera vector.
// Zero radius/view or simultaneous zero distance/pulse retains original exceptional arithmetic.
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

// SOURCE_KNIFE_BEGIN: generated source graphs; existing generic operations remain intact.
float sourceHermite(float a,float b,float ta,float tb,float t) {
    return (2.0*t*t*t-3.0*t*t+1.0)*a+(t*t*t-2.0*t*t+t)*ta+(-2.0*t*t*t+3.0*t*t)*b+(t*t*t-t*t)*tb;
}
float knifeSphere(vec2 a,vec2 b,float radius,float hardness) {
    float d=length(a-b);
    if (hardness>=1.0) return d<radius?1.0:0.0;
    return clamp((1.0-d/max(radius,0.000001))/max(1.0-hardness,0.000001),0.0,1.0);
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
    if (u_SubUVBlend > 0.5 && frameMix > 0.0 && frame + 1 < atlas.x * atlas.y) {
        ivec2 next=ivec2((frame+1)%atlas.x,(frame+1)/atlas.x);
        result=mix(result,knifeSample(image,(localUV+vec2(next))/vec2(atlas),srgb,ivec2(0)),frameMix);
    }
    return result;
}
vec3 knifeWorldToTangent(vec3 worldVector) {
    // Explicit coordinate-port choice: MC world axes stand in for source world axes.
    // UV derivatives preserve mirrored UV handedness without fabricating a mesh tangent stream.
    vec3 dpdx=dFdx(viewPosition),dpdy=dFdy(viewPosition);
    vec2 duvdx=dFdx(localUV),duvdy=dFdy(localUV);
    float det=duvdx.x*duvdy.y-duvdx.y*duvdy.x;
    if(abs(det)<0.00000001)return vec3(0.0); // Degenerate UV has no recoverable tangent frame.
    vec3 n=normalize(viewNormal);
    vec3 tangent=(dpdx*duvdy.y-dpdy*duvdx.y)/det;
    tangent-=n*dot(n,tangent);
    if(dot(tangent,tangent)<0.00000001)return vec3(0.0);
    tangent=normalize(tangent);
    vec3 sourceBitangent=(-dpdx*duvdy.x+dpdy*duvdx.x)/det;
    float handedness=dot(cross(n,tangent),sourceBitangent)<0.0?-1.0:1.0;
    vec3 bitangent=cross(n,tangent)*handedness;
    vec3 viewVector=mat3(ModelViewMat)*worldVector;
    return vec3(dot(viewVector,tangent),dot(viewVector,bitangent),dot(viewVector,n));
}
vec3 knifeRotateAboutAxis(vec3 position,vec3 pivot,vec3 axis,float angle) {
    if(dot(axis,axis)<0.00000001)return vec3(0.0);
    vec3 p=position-pivot;
    float c=cos(angle),s=sin(angle);
    // UE RotateAboutAxis returns a displacement; the source HueShift graph adds Position back.
    return p*c+cross(axis,p)*s+axis*dot(axis,p)*(1.0-c)-p;
}

void knifeMaterial100(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(6.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),0.0,0.0,0.0);
 vec4 n1 = sourceColor; // cd638b04afc9cb21a5dc84b6b04cd799:318 VertexColor
 vec4 n2 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // cd638b04afc9cb21a5dc84b6b04cd799:284 TextureSample
 vec3 n3 = ((n1).rgb*vec3((n2).g)); // cd638b04afc9cb21a5dc84b6b04cd799:164 Multiply
 float n4 = ((n2).g*(n1).a); // cd638b04afc9cb21a5dc84b6b04cd799:165 Multiply
 float n5 = 0.0010000000475; // cd638b04afc9cb21a5dc84b6b04cd799:238 ScalarParameter
 float n6 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n7 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n8 = (n6-n7); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n9 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n10 = (n8*n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n11 = clamp(n10,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n12 = n11; // cd638b04afc9cb21a5dc84b6b04cd799:153 MaterialFunctionCall
 float n13 = (n4*n12); // cd638b04afc9cb21a5dc84b6b04cd799:163 Multiply
 vec4 n14 = dynamic4; // cd638b04afc9cb21a5dc84b6b04cd799:147 DynamicParameter
 float n15 = ((n2).g*(n14).r); // cd638b04afc9cb21a5dc84b6b04cd799:162 Multiply
 emissive=n3; opacity=n13; distortion=vec2(n15);
}

void knifeMaterial101(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(6.0,1.0,clamp((age-(0.0))/1.0,0.0,1.0)):1.0),0.0,0.0,0.0);
 vec4 n1 = sourceColor; // cd638b04afc9cb21a5dc84b6b04cd799:318 VertexColor
 vec4 n2 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // cd638b04afc9cb21a5dc84b6b04cd799:284 TextureSample
 vec3 n3 = ((n1).rgb*vec3((n2).g)); // cd638b04afc9cb21a5dc84b6b04cd799:164 Multiply
 float n4 = ((n2).g*(n1).a); // cd638b04afc9cb21a5dc84b6b04cd799:165 Multiply
 float n5 = 0.0010000000475; // cd638b04afc9cb21a5dc84b6b04cd799:238 ScalarParameter
 float n6 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n7 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n8 = (n6-n7); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n9 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n10 = (n8*n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n11 = clamp(n10,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n12 = n11; // cd638b04afc9cb21a5dc84b6b04cd799:153 MaterialFunctionCall
 float n13 = (n4*n12); // cd638b04afc9cb21a5dc84b6b04cd799:163 Multiply
 vec4 n14 = dynamic4; // cd638b04afc9cb21a5dc84b6b04cd799:147 DynamicParameter
 float n15 = ((n2).g*(n14).r); // cd638b04afc9cb21a5dc84b6b04cd799:162 Multiply
 emissive=n3; opacity=n13; distortion=vec2(n15);
}

void knifeMaterial102(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:144 ScalarParameter
 vec4 n2 = vec4(0.12724429369,0.315527558327,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:183 VectorParameter
 float n3 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:31 Constant
 float n4 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:145 ScalarParameter
 vec2 n5 = localUV*vec2(1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:169 TextureCoordinate
 vec4 n6 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:40 Constant4Vector
 vec2 n7 = (n6).rg; // b4f3eba9521b88bd862835ba50c51d1c:21 ComponentMask
 vec2 n8 = (n5*n7); // b4f3eba9521b88bd862835ba50c51d1c:94 Multiply
 float n9 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:29 Constant
 vec2 n10 = (n7/vec2(n9)); // b4f3eba9521b88bd862835ba50c51d1c:51 Divide
 vec2 n11 = (n8-n10); // b4f3eba9521b88bd862835ba50c51d1c:165 Subtract
 float n12 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:30 Constant
 vec2 n13 = (n11*vec2(n12)); // b4f3eba9521b88bd862835ba50c51d1c:93 Multiply
 float n14 = dot(n13,n13); // b4f3eba9521b88bd862835ba50c51d1c:56 DotProduct
 float n15 = sqrt(n14); // b4f3eba9521b88bd862835ba50c51d1c:160 SquareRoot
 float n16 = (n4/n15); // b4f3eba9521b88bd862835ba50c51d1c:50 Divide
 float n17 = (n3+n16); // b4f3eba9521b88bd862835ba50c51d1c:11 Add
 vec3 n18 = ((n2).rgb*vec3(n17)); // b4f3eba9521b88bd862835ba50c51d1c:98 Multiply
 vec3 n19 = (vec3(n1)*n18); // b4f3eba9521b88bd862835ba50c51d1c:99 Multiply
 vec4 n20 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec3 n21 = (n19*(n20).rgb); // b4f3eba9521b88bd862835ba50c51d1c:96 Multiply
 vec4 n22 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec2 n23 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1429 TextureCoordinate
 vec2 n24 = n23; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:839 FunctionInput
 float n25 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:378 Constant
 float n26 = n25; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:840 FunctionInput
 float n27 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:379 Constant
 float n28 = n27; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:841 FunctionInput
 vec2 n29 = vec2(n26,n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:128 AppendVector
 vec2 n30 = (n24+n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:73 Add
 float n31 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:380 Constant
 float n32 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:381 Constant
 float n33 = n32; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:838 FunctionInput
 float n34 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:382 Constant
 float n35 = n34; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:842 FunctionInput
 float n36 = knifeSphere(n30,vec2(n31),n33,n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1345 SphereMask
 float n37 = n36; // b4f3eba9521b88bd862835ba50c51d1c:64 MaterialFunctionCall
 float n38 = (n37*n37); // b4f3eba9521b88bd862835ba50c51d1c:95 Multiply
 float n39 = (n38*n38); // b4f3eba9521b88bd862835ba50c51d1c:100 Multiply
 float n40 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:28 Constant
 float n41 = n40; // b4f3eba9521b88bd862835ba50c51d1c:163 StaticSwitchParameter
 float n42 = (n39*n41); // b4f3eba9521b88bd862835ba50c51d1c:91 Multiply
 float n43 = ((n22).a*n42); // b4f3eba9521b88bd862835ba50c51d1c:97 Multiply
 float n44 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:146 ScalarParameter
 float n45 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n46 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n47 = (n45-n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n48 = n44; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n49 = (n47*n48); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n50 = clamp(n49,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n51 = n50; // b4f3eba9521b88bd862835ba50c51d1c:66 MaterialFunctionCall
 float n52 = (n43*n51); // b4f3eba9521b88bd862835ba50c51d1c:92 Multiply
 emissive=n21; opacity=n52; distortion=vec2(0.0,0.0);
}

void knifeMaterial103(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec2 n1 = vec2(0.649999976158,1.0); // e779ed6759a35ce1855296672f9db1c0:614 Constant2Vector
 vec2 n2 = localUV*vec2(1.0,1.0); // e779ed6759a35ce1855296672f9db1c0:914 TextureCoordinate
 vec2 n3 = (n1*n2); // e779ed6759a35ce1855296672f9db1c0:686 Multiply
 vec2 n4 = (n3+FxTime*vec2(-0.125,0.0)); // e779ed6759a35ce1855296672f9db1c0:804 Panner
 vec4 n5 = knifeSample(Sampler0,n4,true,ivec2(0,1)); // e779ed6759a35ce1855296672f9db1c0:948 TextureSample
 vec2 n6 = localUV*vec2(1.0,1.0); // e779ed6759a35ce1855296672f9db1c0:915 TextureCoordinate
 vec2 n7 = vec2(0.800000011921,1.0); // e779ed6759a35ce1855296672f9db1c0:615 Constant2Vector
 vec2 n8 = (n6*n7); // e779ed6759a35ce1855296672f9db1c0:687 Multiply
 vec2 n9 = (n8+FxTime*vec2(0.0900000035763,0.0)); // e779ed6759a35ce1855296672f9db1c0:803 Panner
 vec4 n10 = knifeSample(Sampler0,n9,true,ivec2(0,1)); // e779ed6759a35ce1855296672f9db1c0:949 TextureSample
 vec3 n11 = ((n5).rgb+(n10).rgb); // e779ed6759a35ce1855296672f9db1c0:464 Add
 float n12 = 4.0; // e779ed6759a35ce1855296672f9db1c0:562 Constant
 vec4 n13 = sourceColor; // e779ed6759a35ce1855296672f9db1c0:680 MeshEmitterVertexColor
 vec3 n14 = (vec3(n12)*(n13).rgb); // e779ed6759a35ce1855296672f9db1c0:685 Multiply
 vec3 n15 = (n11*n14); // e779ed6759a35ce1855296672f9db1c0:690 Multiply
 emissive=n15; opacity=1.0; distortion=vec2(0.0,0.0);
}

void knifeMaterial104(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(1.998344,0.0,clamp((age-(4e-06))/0.999996,0.0,1.0)):0.0),(age<0.405706?sourceHermite(0.0,0.102165,0.0,0.308907970275,clamp((age-(-0.005949))/0.411655,0.0,1.0)):(age<1.002919?mix(0.102165,0.504422,clamp((age-(0.405706))/0.597213,0.0,1.0)):0.504422)),0.0,0.0);
 vec3 n1 = vec3(1.0,1.0,1.0); // 5c21255ef660f111f0bd75bad6b56264:191 Constant3Vector
 vec4 n2 = sourceColor; // 5c21255ef660f111f0bd75bad6b56264:375 VertexColor
 vec3 n3 = (n1*(n2).rgb); // 5c21255ef660f111f0bd75bad6b56264:253 Multiply
 vec4 n4 = sourceColor; // 5c21255ef660f111f0bd75bad6b56264:375 VertexColor
 vec2 n5 = localUV*vec2(1.0,1.0); // 5c21255ef660f111f0bd75bad6b56264:356 TextureCoordinate
 float n6 = 0.5; // 5c21255ef660f111f0bd75bad6b56264:168 Constant
 float n7 = knifeSphere(n5,vec2(n6),0.5,0.25); // 5c21255ef660f111f0bd75bad6b56264:329 SphereMask
 float n8 = (1.0-n7); // 5c21255ef660f111f0bd75bad6b56264:276 OneMinus
 float n9 = (1.0-n8); // 5c21255ef660f111f0bd75bad6b56264:275 OneMinus
 float n10 = 5.0; // 5c21255ef660f111f0bd75bad6b56264:169 Constant
 float n11 = pow(max(n9,0.0),n10); // 5c21255ef660f111f0bd75bad6b56264:286 Power
 float n12 = ((n4).a*n11); // 5c21255ef660f111f0bd75bad6b56264:254 Multiply
 float n13 = clamp(n12,0.0,1.0); // 5c21255ef660f111f0bd75bad6b56264:202 ConstantClamp
 emissive=n3; opacity=n13; distortion=vec2(0.0,0.0);
}

void knifeMaterial105(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(100.0,0.0,clamp((age-(0.8))/0.2,0.0,1.0)):0.0),0.0,0.0,0.0);
 vec4 n1 = sourceColor; // e7ba5ebf6c042abd747c76d68a1e912a:2129 VertexColor
 vec4 n2 = sourceColor; // e7ba5ebf6c042abd747c76d68a1e912a:2129 VertexColor
 vec2 n3 = localUV*vec2(1.0,1.0); // e7ba5ebf6c042abd747c76d68a1e912a:2006 TextureCoordinate
 vec4 n4 = vec4(0.5,0.5,0.0,1.0); // e7ba5ebf6c042abd747c76d68a1e912a:2125 VectorParameter
 vec2 n5 = ((n4).rgb).rg; // e7ba5ebf6c042abd747c76d68a1e912a:1495 ComponentMask
 float n6 = 0.5; // e7ba5ebf6c042abd747c76d68a1e912a:1912 ScalarParameter
 float n7 = 0.0; // e7ba5ebf6c042abd747c76d68a1e912a:1913 ScalarParameter
 float n8 = knifeSphere(n3,n5,n6,n7); // e7ba5ebf6c042abd747c76d68a1e912a:1928 SphereMask
 float n9 = 2.5; // e7ba5ebf6c042abd747c76d68a1e912a:1904 ScalarParameter
 float n10 = pow(max(n8,0.0),n9); // e7ba5ebf6c042abd747c76d68a1e912a:1827 Power
 float n11 = 1.0; // e7ba5ebf6c042abd747c76d68a1e912a:1907 ScalarParameter
 float n12 = (n10*n11); // e7ba5ebf6c042abd747c76d68a1e912a:1782 Multiply
 vec2 n13 = localUV*vec2(1.0,1.0); // e7ba5ebf6c042abd747c76d68a1e912a:2005 TextureCoordinate
 float n14 = 0.25; // e7ba5ebf6c042abd747c76d68a1e912a:1909 ScalarParameter
 float n15 = 0.0; // e7ba5ebf6c042abd747c76d68a1e912a:1910 ScalarParameter
 float n16 = knifeSphere(n13,n5,n14,n15); // e7ba5ebf6c042abd747c76d68a1e912a:1927 SphereMask
 float n17 = 1.0; // e7ba5ebf6c042abd747c76d68a1e912a:1908 ScalarParameter
 float n18 = (n16*n17); // e7ba5ebf6c042abd747c76d68a1e912a:1784 Multiply
 float n19 = (n12-n18); // e7ba5ebf6c042abd747c76d68a1e912a:1963 Subtract
 float n20 = clamp(n19,0.0,1.0); // e7ba5ebf6c042abd747c76d68a1e912a:1598 ConstantClamp
 vec2 n21 = localUV*vec2(1.0,1.0); // e7ba5ebf6c042abd747c76d68a1e912a:2007 TextureCoordinate
 float n22 = 0.34999999404; // e7ba5ebf6c042abd747c76d68a1e912a:1905 ScalarParameter
 float n23 = 0.0; // e7ba5ebf6c042abd747c76d68a1e912a:1906 ScalarParameter
 float n24 = knifeSphere(n21,n5,n22,n23); // e7ba5ebf6c042abd747c76d68a1e912a:1929 SphereMask
 float n25 = 1.0; // e7ba5ebf6c042abd747c76d68a1e912a:1567 Constant
 float n26 = pow(max(n24,0.0),n25); // e7ba5ebf6c042abd747c76d68a1e912a:1828 Power
 float n27 = 3.0; // e7ba5ebf6c042abd747c76d68a1e912a:1566 Constant
 float n28 = (n26*n27); // e7ba5ebf6c042abd747c76d68a1e912a:1783 Multiply
 float n29 = (n16-n28); // e7ba5ebf6c042abd747c76d68a1e912a:1964 Subtract
 float n30 = clamp(n29,0.0,1.0); // e7ba5ebf6c042abd747c76d68a1e912a:1599 ConstantClamp
 float n31 = (n20+n30); // e7ba5ebf6c042abd747c76d68a1e912a:1400 Add
 float n32 = clamp(n31,0.0,1.0); // e7ba5ebf6c042abd747c76d68a1e912a:1600 ConstantClamp
 float n33 = 0.40000000596; // e7ba5ebf6c042abd747c76d68a1e912a:1903 ScalarParameter
 float n34 = (n32*n33); // e7ba5ebf6c042abd747c76d68a1e912a:1785 Multiply
 float n35 = ((n2).a*n34); // e7ba5ebf6c042abd747c76d68a1e912a:1786 Multiply
 emissive=(n1).rgb; opacity=n35; distortion=vec2(0.0,0.0);
}

void knifeMaterial106(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(0.20000000298,0.5,10.0,0.0); // 9aff395b2bb6a657816f858973c71e10:1409 VectorParameter
 float n2 = 4.0; // 9aff395b2bb6a657816f858973c71e10:1309 ScalarParameter
 float n3 = 1.0; // 9aff395b2bb6a657816f858973c71e10:1310 ScalarParameter
 float n4 = 4.0; // 9aff395b2bb6a657816f858973c71e10:1069 Constant
 float n5 = n4; // 9aff395b2bb6a657816f858973c71e10:1033 ComponentMask
 float n6 = 0.0; // 9aff395b2bb6a657816f858973c71e10:1074 Constant
 vec2 n7 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1416 TextureCoordinate
 vec2 n8 = n7; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:735 FunctionInput
 float n9 = n2; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:731 FunctionInput
 float n10 = n3; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:732 FunctionInput
 vec2 n11 = vec2(n9,n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:113 AppendVector
 vec2 n12 = (n8/n11); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:540 Divide
 float n13 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:305 Constant
 float n14 = (n9*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1125 Multiply
 float n15 = (n13/n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:539 Divide
 float n16 = n6; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:733 FunctionInput
 float n17 = (n15*n16); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1126 Multiply
 float n18 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1502 Time
 float n19 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:734 FunctionInput
 float n20 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:730 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1129 Multiply
 float n22 = (n17+n21); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:37 Add
 float n23 = (n22*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1130 Multiply
 float n24 = fract(n23); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:594 Frac
 float n25 = (n9*n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1131 Multiply
 float n26 = floor(n25); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:580 Floor
 float n27 = fract(n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:593 Frac
 float n28 = (n10*n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1128 Multiply
 float n29 = floor(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:579 Floor
 vec2 n30 = vec2(n26,n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:111 AppendVector
 float n31 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:306 Constant
 float n32 = (n31/n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:541 Divide
 float n33 = (n31/n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:542 Divide
 vec2 n34 = vec2(n32,n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:112 AppendVector
 vec2 n35 = (n30*n34); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1127 Multiply
 vec2 n36 = (n12+n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:36 Add
 vec2 n37 = n36; // 9aff395b2bb6a657816f858973c71e10:1134 MaterialFunctionCall
 vec2 n38 = localUV*vec2(2.0,2.0); // 9aff395b2bb6a657816f858973c71e10:1348 TextureCoordinate
 vec2 n39 = (n38+FxTime*vec2(0.0,-1.0)); // 9aff395b2bb6a657816f858973c71e10:1238 Panner
 vec4 n40 = knifeSample(Sampler1,n39,true,ivec2(0,0)); // 9aff395b2bb6a657816f858973c71e10:1360 TextureSample
 vec2 n41 = ((n40).rgb).rg; // 9aff395b2bb6a657816f858973c71e10:1031 ComponentMask
 float n42 = 0.20000000298; // 9aff395b2bb6a657816f858973c71e10:1083 Constant
 vec2 n43 = (n41*vec2(n42)); // 9aff395b2bb6a657816f858973c71e10:1214 Multiply
 vec2 n44 = localUV*vec2(1.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1349 TextureCoordinate
 float n45 = (n44).r; // 9aff395b2bb6a657816f858973c71e10:1032 ComponentMask
 float n46 = (1.0-n45); // 9aff395b2bb6a657816f858973c71e10:1232 OneMinus
 float n47 = (n46*n45); // 9aff395b2bb6a657816f858973c71e10:1216 Multiply
 float n48 = 1.0; // 9aff395b2bb6a657816f858973c71e10:1071 Constant
 float n49 = (n47*n48); // 9aff395b2bb6a657816f858973c71e10:1217 Multiply
 vec2 n50 = (n43*vec2(n49)); // 9aff395b2bb6a657816f858973c71e10:1215 Multiply
 vec2 n51 = (n37+n50); // 9aff395b2bb6a657816f858973c71e10:983 Add
 float n52 = 1.0; // 9aff395b2bb6a657816f858973c71e10:1307 ScalarParameter
 vec2 n53 = fxRadialBoostRotateUV(n51,vec2(0.5,0.5),n52*6.28000020981); // 9aff395b2bb6a657816f858973c71e10:1258 Rotator
 vec4 n54 = knifeSample(Sampler0,n53,true,ivec2(1,1)); // 9aff395b2bb6a657816f858973c71e10:1381 TextureSampleParameter2D
 float n55 = 1.5; // 9aff395b2bb6a657816f858973c71e10:1082 Constant
 float n56 = pow(max((n54).r,0.0),n55); // 9aff395b2bb6a657816f858973c71e10:1250 Power
 float n57 = 4.0; // 9aff395b2bb6a657816f858973c71e10:1072 Constant
 float n58 = pow(max((n54).r,0.0),n57); // 9aff395b2bb6a657816f858973c71e10:1249 Power
 float n59 = 128.0; // 9aff395b2bb6a657816f858973c71e10:1081 Constant
 float n60 = (n58*n59); // 9aff395b2bb6a657816f858973c71e10:1209 Multiply
 float n61 = (n56+n60); // 9aff395b2bb6a657816f858973c71e10:980 Add
 vec3 n62 = ((n1).rgb*vec3(n61)); // 9aff395b2bb6a657816f858973c71e10:1213 Multiply
 vec2 n63 = localUV*vec2(1.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1347 TextureCoordinate
 float n64 = (n63).g; // 9aff395b2bb6a657816f858973c71e10:1030 ComponentMask
 float n65 = (1.0-n64); // 9aff395b2bb6a657816f858973c71e10:1231 OneMinus
 float n66 = (n65*n64); // 9aff395b2bb6a657816f858973c71e10:1212 Multiply
 float n67 = 5.0; // 9aff395b2bb6a657816f858973c71e10:1070 Constant
 float n68 = (n66*n67); // 9aff395b2bb6a657816f858973c71e10:1218 Multiply
 float n69 = 4.0; // 9aff395b2bb6a657816f858973c71e10:1080 Constant
 float n70 = pow(max(n68,0.0),n69); // 9aff395b2bb6a657816f858973c71e10:1252 Power
 vec3 n71 = (n62*vec3(n70)); // 9aff395b2bb6a657816f858973c71e10:1221 Multiply
 float n72 = 0.300000011921; // 9aff395b2bb6a657816f858973c71e10:1073 Constant
 float n73 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1501 Time
 float n74 = n72; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:729 FunctionInput
 float n75 = (n73/n74); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:538 Divide
 float n76 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:304 Constant
 float n77 = n76; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:728 FunctionInput
 float n78 = (n75+n77); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:35 Add
 float n79 = sin(n78*6.28318530718); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1325 Sine
 float n80 = (n79+1.0)*0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:469 ConstantBiasScale
 float n81 = n80; // 9aff395b2bb6a657816f858973c71e10:1135 MaterialFunctionCall
 vec3 n82 = vec3(0.0,0.0,facing); // 9aff395b2bb6a657816f858973c71e10:997 CameraVector
 vec3 n83 = vec3(0.0,0.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1099 Constant3Vector
 float n84 = dot(n82,n83); // 9aff395b2bb6a657816f858973c71e10:1116 DotProduct
 float n85 = abs(n84); // 9aff395b2bb6a657816f858973c71e10:954 Abs
 float n86 = clamp(n85,0.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1108 ConstantClamp
 float n87 = (n86*n86); // 9aff395b2bb6a657816f858973c71e10:1219 Multiply
 float n88 = (n81*n87); // 9aff395b2bb6a657816f858973c71e10:1220 Multiply
 float n89 = 1.0; // 9aff395b2bb6a657816f858973c71e10:1308 ScalarParameter
 float n90 = fxRadialBoostDepthAlpha(n88,n89,200.0,sourceDepthUE,destinationDepthUE); // 9aff395b2bb6a657816f858973c71e10:1111 DepthBiasedAlpha
 emissive=n71; opacity=n90; distortion=vec2(0.0,0.0);
}

void knifeMaterial107(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(0.20000000298,0.5,10.0,0.0); // 9aff395b2bb6a657816f858973c71e10:1410 VectorParameter
 float n2 = 4.0; // 9aff395b2bb6a657816f858973c71e10:1313 ScalarParameter
 float n3 = 3.0; // 9aff395b2bb6a657816f858973c71e10:1314 ScalarParameter
 float n4 = 0.0; // 9aff395b2bb6a657816f858973c71e10:1084 Constant
 float n5 = n4; // 9aff395b2bb6a657816f858973c71e10:1037 ComponentMask
 float n6 = 0.0; // 9aff395b2bb6a657816f858973c71e10:1088 Constant
 vec2 n7 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1416 TextureCoordinate
 vec2 n8 = n7; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:735 FunctionInput
 float n9 = n2; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:731 FunctionInput
 float n10 = n3; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:732 FunctionInput
 vec2 n11 = vec2(n9,n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:113 AppendVector
 vec2 n12 = (n8/n11); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:540 Divide
 float n13 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:305 Constant
 float n14 = (n9*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1125 Multiply
 float n15 = (n13/n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:539 Divide
 float n16 = n6; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:733 FunctionInput
 float n17 = (n15*n16); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1126 Multiply
 float n18 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1502 Time
 float n19 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:734 FunctionInput
 float n20 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:730 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1129 Multiply
 float n22 = (n17+n21); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:37 Add
 float n23 = (n22*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1130 Multiply
 float n24 = fract(n23); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:594 Frac
 float n25 = (n9*n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1131 Multiply
 float n26 = floor(n25); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:580 Floor
 float n27 = fract(n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:593 Frac
 float n28 = (n10*n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1128 Multiply
 float n29 = floor(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:579 Floor
 vec2 n30 = vec2(n26,n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:111 AppendVector
 float n31 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:306 Constant
 float n32 = (n31/n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:541 Divide
 float n33 = (n31/n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:542 Divide
 vec2 n34 = vec2(n32,n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:112 AppendVector
 vec2 n35 = (n30*n34); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1127 Multiply
 vec2 n36 = (n12+n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:36 Add
 vec2 n37 = n36; // 9aff395b2bb6a657816f858973c71e10:1137 MaterialFunctionCall
 vec2 n38 = localUV*vec2(1.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1350 TextureCoordinate
 vec2 n39 = (n38+FxTime*vec2(0.0,-4.0)); // 9aff395b2bb6a657816f858973c71e10:1239 Panner
 vec4 n40 = knifeSample(Sampler1,n39,true,ivec2(0,0)); // 9aff395b2bb6a657816f858973c71e10:1361 TextureSample
 vec2 n41 = ((n40).rgb).rg; // 9aff395b2bb6a657816f858973c71e10:1035 ComponentMask
 float n42 = 0.20000000298; // 9aff395b2bb6a657816f858973c71e10:1091 Constant
 vec2 n43 = (n41*vec2(n42)); // 9aff395b2bb6a657816f858973c71e10:1224 Multiply
 vec2 n44 = localUV*vec2(1.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1351 TextureCoordinate
 float n45 = (n44).r; // 9aff395b2bb6a657816f858973c71e10:1036 ComponentMask
 float n46 = (1.0-n45); // 9aff395b2bb6a657816f858973c71e10:1233 OneMinus
 float n47 = (n46*n45); // 9aff395b2bb6a657816f858973c71e10:1226 Multiply
 float n48 = 1.0; // 9aff395b2bb6a657816f858973c71e10:1085 Constant
 float n49 = (n47*n48); // 9aff395b2bb6a657816f858973c71e10:1227 Multiply
 vec2 n50 = (n43*vec2(n49)); // 9aff395b2bb6a657816f858973c71e10:1225 Multiply
 vec2 n51 = (n37+n50); // 9aff395b2bb6a657816f858973c71e10:986 Add
 vec4 n52 = knifeSample(Sampler0,n51,true,ivec2(1,1)); // 9aff395b2bb6a657816f858973c71e10:1383 TextureSampleParameter2D
 float n53 = 1.5; // 9aff395b2bb6a657816f858973c71e10:1090 Constant
 float n54 = pow(max((n52).r,0.0),n53); // 9aff395b2bb6a657816f858973c71e10:1255 Power
 float n55 = 8.0; // 9aff395b2bb6a657816f858973c71e10:1086 Constant
 float n56 = pow(max((n52).r,0.0),n55); // 9aff395b2bb6a657816f858973c71e10:1254 Power
 float n57 = 64.0; // 9aff395b2bb6a657816f858973c71e10:1089 Constant
 float n58 = (n56*n57); // 9aff395b2bb6a657816f858973c71e10:1222 Multiply
 float n59 = (n54+n58); // 9aff395b2bb6a657816f858973c71e10:985 Add
 vec3 n60 = ((n1).rgb*vec3(n59)); // 9aff395b2bb6a657816f858973c71e10:1223 Multiply
 float n61 = 0.10000000149; // 9aff395b2bb6a657816f858973c71e10:1087 Constant
 float n62 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1501 Time
 float n63 = n61; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:729 FunctionInput
 float n64 = (n62/n63); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:538 Divide
 float n65 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:304 Constant
 float n66 = n65; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:728 FunctionInput
 float n67 = (n64+n66); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:35 Add
 float n68 = sin(n67*6.28318530718); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1325 Sine
 float n69 = (n68+1.0)*0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:469 ConstantBiasScale
 float n70 = n69; // 9aff395b2bb6a657816f858973c71e10:1138 MaterialFunctionCall
 vec3 n71 = vec3(0.0,0.0,facing); // 9aff395b2bb6a657816f858973c71e10:998 CameraVector
 vec3 n72 = vec3(0.0,0.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1100 Constant3Vector
 float n73 = dot(n71,n72); // 9aff395b2bb6a657816f858973c71e10:1117 DotProduct
 float n74 = abs(n73); // 9aff395b2bb6a657816f858973c71e10:955 Abs
 float n75 = clamp(n74,0.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1109 ConstantClamp
 float n76 = (n75*n75); // 9aff395b2bb6a657816f858973c71e10:1228 Multiply
 float n77 = (n70*n76); // 9aff395b2bb6a657816f858973c71e10:1229 Multiply
 float n78 = 1.0; // 9aff395b2bb6a657816f858973c71e10:1312 ScalarParameter
 float n79 = fxRadialBoostDepthAlpha(n77,n78,200.0,sourceDepthUE,destinationDepthUE); // 9aff395b2bb6a657816f858973c71e10:1112 DepthBiasedAlpha
 emissive=n60; opacity=n79; distortion=vec2(0.0,0.0);
}

void knifeMaterial108(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(1.0,5.0,clamp((age-(0.0))/1.0,0.0,1.0)):5.0),2.0,10.0,0.0);
 vec4 n1 = sourceColor; // 4f128d3677c342e4aa3768db20c2756e:3146 VertexColor
 vec2 n2 = localUV*vec2(1.0,1.0); // 4f128d3677c342e4aa3768db20c2756e:3045 TextureCoordinate
 vec2 n3 = localUV*vec2(1.5,1.5); // 4f128d3677c342e4aa3768db20c2756e:3044 TextureCoordinate
 vec2 n4 = (n3+FxTime*vec2(-1.5,0.0)); // 4f128d3677c342e4aa3768db20c2756e:2953 Panner
 vec4 n5 = knifeSample(Sampler1,n4,true,ivec2(0,0)); // 4f128d3677c342e4aa3768db20c2756e:3080 TextureSample
 vec2 n6 = ((n5).rgb).rg; // 4f128d3677c342e4aa3768db20c2756e:2605 ComponentMask
 float n7 = 0.40000000596; // 4f128d3677c342e4aa3768db20c2756e:2990 ScalarParameter
 vec2 n8 = (n6*vec2(n7)); // 4f128d3677c342e4aa3768db20c2756e:2836 Multiply
 vec2 n9 = (n2+n8); // 4f128d3677c342e4aa3768db20c2756e:2512 Add
 vec4 n10 = knifeSample(Sampler0,n9,true,ivec2(0,0)); // 4f128d3677c342e4aa3768db20c2756e:3104 TextureSampleParameter2D
 vec4 n11 = dynamic4; // 4f128d3677c342e4aa3768db20c2756e:2761 DynamicParameter
 vec3 n12 = pow(max((n10).rgb,vec3(0.0)),vec3((n11).g)); // 4f128d3677c342e4aa3768db20c2756e:2965 Power
 vec4 n13 = dynamic4; // 4f128d3677c342e4aa3768db20c2756e:2761 DynamicParameter
 vec3 n14 = (n12*vec3((n13).b)); // 4f128d3677c342e4aa3768db20c2756e:2834 Multiply
 vec3 n15 = ((n1).rgb*n14); // 4f128d3677c342e4aa3768db20c2756e:2837 Multiply
 vec4 n16 = dynamic4; // 4f128d3677c342e4aa3768db20c2756e:2761 DynamicParameter
 vec3 n17 = pow(max((n10).rgb,vec3(0.0)),vec3((n16).r)); // 4f128d3677c342e4aa3768db20c2756e:2964 Power
 float n18 = 0.019999999553; // 4f128d3677c342e4aa3768db20c2756e:2650 Constant
 float n19 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n20 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n21 = (n19-n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n22 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n23 = (n21*n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n24 = clamp(n23,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n25 = n24; // 4f128d3677c342e4aa3768db20c2756e:2770 MaterialFunctionCall
 vec3 n26 = (n17*vec3(n25)); // 4f128d3677c342e4aa3768db20c2756e:2835 Multiply
 emissive=n15; opacity=(n26).x; distortion=vec2(0.0,0.0);
}

void knifeMaterial109(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(0.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),(age<1.0?sourceHermite(0.0,1.0,0.0,0.0,clamp((age-(0.2))/0.8,0.0,1.0)):1.0),mix(1.0,1.0,particleSeed),(0.0<1.0?mix(1.0,0.0,clamp((0.0-(0.0))/1.0,0.0,1.0)):0.0));
 vec4 n1 = vec4(1.0,1.0,1.0,1.0); // de018283dbb517ef33c6575feae493a6:1175 VectorParameter
 vec4 n2 = sourceColor; // de018283dbb517ef33c6575feae493a6:1213 VertexColor
 vec3 n3 = ((n1).rgb*(n2).rgb); // de018283dbb517ef33c6575feae493a6:594 Multiply
 vec4 n4 = knifeAtlasSample(Sampler0,true); // de018283dbb517ef33c6575feae493a6:1113 TextureSampleParameterSubUV
 vec3 n5 = (n4).rgb; // de018283dbb517ef33c6575feae493a6:961 StaticSwitchParameter
 float n6 = 1.0; // de018283dbb517ef33c6575feae493a6:898 ScalarParameter
 vec3 n7 = pow(max(n5,vec3(0.0)),vec3(n6)); // de018283dbb517ef33c6575feae493a6:770 Power
 float n8 = 1.0; // de018283dbb517ef33c6575feae493a6:897 ScalarParameter
 vec3 n9 = (n7*vec3(n8)); // de018283dbb517ef33c6575feae493a6:596 Multiply
 vec3 n10 = clamp(n9,vec3(0.0),vec3(1.0)); // de018283dbb517ef33c6575feae493a6:338 ConstantClamp
 vec4 n11 = sourceColor; // de018283dbb517ef33c6575feae493a6:1213 VertexColor
 vec3 n12 = (n10*vec3((n11).a)); // de018283dbb517ef33c6575feae493a6:593 Multiply
 float n13 = 0.0500000007451; // de018283dbb517ef33c6575feae493a6:900 ScalarParameter
 float n14 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n15 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n16 = (n14-n15); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n17 = n13; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n18 = (n16*n17); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n19 = clamp(n18,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n20 = n19; // de018283dbb517ef33c6575feae493a6:447 MaterialFunctionCall
 vec3 n21 = (n12*vec3(n20)); // de018283dbb517ef33c6575feae493a6:595 Multiply
 emissive=n3; opacity=(n21).x; distortion=vec2(0.0,0.0);
}

void knifeMaterial110(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.5,0.0,0.0,0.0);
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:144 ScalarParameter
 vec4 n2 = vec4(0.280223488808,0.485022962093,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:183 VectorParameter
 float n3 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:31 Constant
 float n4 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:145 ScalarParameter
 vec2 n5 = localUV*vec2(1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:169 TextureCoordinate
 vec4 n6 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:40 Constant4Vector
 vec2 n7 = (n6).rg; // b4f3eba9521b88bd862835ba50c51d1c:21 ComponentMask
 vec2 n8 = (n5*n7); // b4f3eba9521b88bd862835ba50c51d1c:94 Multiply
 float n9 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:29 Constant
 vec2 n10 = (n7/vec2(n9)); // b4f3eba9521b88bd862835ba50c51d1c:51 Divide
 vec2 n11 = (n8-n10); // b4f3eba9521b88bd862835ba50c51d1c:165 Subtract
 float n12 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:30 Constant
 vec2 n13 = (n11*vec2(n12)); // b4f3eba9521b88bd862835ba50c51d1c:93 Multiply
 float n14 = dot(n13,n13); // b4f3eba9521b88bd862835ba50c51d1c:56 DotProduct
 float n15 = sqrt(n14); // b4f3eba9521b88bd862835ba50c51d1c:160 SquareRoot
 float n16 = (n4/n15); // b4f3eba9521b88bd862835ba50c51d1c:50 Divide
 float n17 = (n3+n16); // b4f3eba9521b88bd862835ba50c51d1c:11 Add
 vec3 n18 = ((n2).rgb*vec3(n17)); // b4f3eba9521b88bd862835ba50c51d1c:98 Multiply
 vec3 n19 = (vec3(n1)*n18); // b4f3eba9521b88bd862835ba50c51d1c:99 Multiply
 vec4 n20 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec3 n21 = (n19*(n20).rgb); // b4f3eba9521b88bd862835ba50c51d1c:96 Multiply
 vec4 n22 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec2 n23 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1429 TextureCoordinate
 vec2 n24 = n23; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:839 FunctionInput
 float n25 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:378 Constant
 float n26 = n25; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:840 FunctionInput
 float n27 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:379 Constant
 float n28 = n27; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:841 FunctionInput
 vec2 n29 = vec2(n26,n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:128 AppendVector
 vec2 n30 = (n24+n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:73 Add
 float n31 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:380 Constant
 float n32 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:381 Constant
 float n33 = n32; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:838 FunctionInput
 float n34 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:382 Constant
 float n35 = n34; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:842 FunctionInput
 float n36 = knifeSphere(n30,vec2(n31),n33,n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1345 SphereMask
 float n37 = n36; // b4f3eba9521b88bd862835ba50c51d1c:64 MaterialFunctionCall
 float n38 = (n37*n37); // b4f3eba9521b88bd862835ba50c51d1c:95 Multiply
 float n39 = (n38*n38); // b4f3eba9521b88bd862835ba50c51d1c:100 Multiply
 float n40 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:28 Constant
 float n41 = n40; // b4f3eba9521b88bd862835ba50c51d1c:163 StaticSwitchParameter
 float n42 = (n39*n41); // b4f3eba9521b88bd862835ba50c51d1c:91 Multiply
 float n43 = ((n22).a*n42); // b4f3eba9521b88bd862835ba50c51d1c:97 Multiply
 float n44 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:146 ScalarParameter
 float n45 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n46 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n47 = (n45-n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n48 = n44; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n49 = (n47*n48); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n50 = clamp(n49,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n51 = n50; // b4f3eba9521b88bd862835ba50c51d1c:66 MaterialFunctionCall
 float n52 = (n43*n51); // b4f3eba9521b88bd862835ba50c51d1c:92 Multiply
 emissive=n21; opacity=n52; distortion=vec2(0.0,0.0);
}

void knifeMaterial111(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 float n1 = 50.0; // b4f3eba9521b88bd862835ba50c51d1c:130 ScalarParameter
 vec4 n2 = vec4(1.0,0.222032904625,0.0830715298653,1.0); // b4f3eba9521b88bd862835ba50c51d1c:179 VectorParameter
 vec3 n3 = (vec3(n1)*(n2).rgb); // b4f3eba9521b88bd862835ba50c51d1c:75 Multiply
 vec4 n4 = knifeAtlasSample(Sampler0,true); // b4f3eba9521b88bd862835ba50c51d1c:176 TextureSampleParameterSubUV
 vec3 n5 = (n3*(n4).rgb); // b4f3eba9521b88bd862835ba50c51d1c:76 Multiply
 vec4 n6 = dynamic4; // b4f3eba9521b88bd862835ba50c51d1c:59 DynamicParameter
 vec3 n7 = pow(max(n5,vec3(0.0)),vec3((n6).r)); // b4f3eba9521b88bd862835ba50c51d1c:123 Power
 vec4 n8 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:188 VertexColor
 vec3 n9 = (n7*(n8).rgb); // b4f3eba9521b88bd862835ba50c51d1c:77 Multiply
 vec4 n10 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:188 VertexColor
 float n11 = 0.899999976158; // b4f3eba9521b88bd862835ba50c51d1c:131 ScalarParameter
 float n12 = fxRadialBoostDepthAlpha((n10).a,n11,100.0,sourceDepthUE,destinationDepthUE); // b4f3eba9521b88bd862835ba50c51d1c:46 DepthBiasedAlpha
 emissive=n9; opacity=n12; distortion=vec2(0.0,0.0);
}

void knifeMaterial112(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:144 ScalarParameter
 vec4 n2 = vec4(0.280223488808,0.485022962093,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:183 VectorParameter
 float n3 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:31 Constant
 float n4 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:145 ScalarParameter
 vec2 n5 = localUV*vec2(1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:169 TextureCoordinate
 vec4 n6 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:40 Constant4Vector
 vec2 n7 = (n6).rg; // b4f3eba9521b88bd862835ba50c51d1c:21 ComponentMask
 vec2 n8 = (n5*n7); // b4f3eba9521b88bd862835ba50c51d1c:94 Multiply
 float n9 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:29 Constant
 vec2 n10 = (n7/vec2(n9)); // b4f3eba9521b88bd862835ba50c51d1c:51 Divide
 vec2 n11 = (n8-n10); // b4f3eba9521b88bd862835ba50c51d1c:165 Subtract
 float n12 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:30 Constant
 vec2 n13 = (n11*vec2(n12)); // b4f3eba9521b88bd862835ba50c51d1c:93 Multiply
 float n14 = dot(n13,n13); // b4f3eba9521b88bd862835ba50c51d1c:56 DotProduct
 float n15 = sqrt(n14); // b4f3eba9521b88bd862835ba50c51d1c:160 SquareRoot
 float n16 = (n4/n15); // b4f3eba9521b88bd862835ba50c51d1c:50 Divide
 float n17 = (n3+n16); // b4f3eba9521b88bd862835ba50c51d1c:11 Add
 vec3 n18 = ((n2).rgb*vec3(n17)); // b4f3eba9521b88bd862835ba50c51d1c:98 Multiply
 vec3 n19 = (vec3(n1)*n18); // b4f3eba9521b88bd862835ba50c51d1c:99 Multiply
 vec4 n20 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec3 n21 = (n19*(n20).rgb); // b4f3eba9521b88bd862835ba50c51d1c:96 Multiply
 vec4 n22 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec2 n23 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1429 TextureCoordinate
 vec2 n24 = n23; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:839 FunctionInput
 float n25 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:378 Constant
 float n26 = n25; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:840 FunctionInput
 float n27 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:379 Constant
 float n28 = n27; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:841 FunctionInput
 vec2 n29 = vec2(n26,n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:128 AppendVector
 vec2 n30 = (n24+n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:73 Add
 float n31 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:380 Constant
 float n32 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:381 Constant
 float n33 = n32; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:838 FunctionInput
 float n34 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:382 Constant
 float n35 = n34; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:842 FunctionInput
 float n36 = knifeSphere(n30,vec2(n31),n33,n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1345 SphereMask
 float n37 = n36; // b4f3eba9521b88bd862835ba50c51d1c:64 MaterialFunctionCall
 float n38 = (n37*n37); // b4f3eba9521b88bd862835ba50c51d1c:95 Multiply
 float n39 = (n38*n38); // b4f3eba9521b88bd862835ba50c51d1c:100 Multiply
 float n40 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:28 Constant
 float n41 = n40; // b4f3eba9521b88bd862835ba50c51d1c:163 StaticSwitchParameter
 float n42 = (n39*n41); // b4f3eba9521b88bd862835ba50c51d1c:91 Multiply
 float n43 = ((n22).a*n42); // b4f3eba9521b88bd862835ba50c51d1c:97 Multiply
 float n44 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:146 ScalarParameter
 float n45 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n46 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n47 = (n45-n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n48 = n44; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n49 = (n47*n48); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n50 = clamp(n49,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n51 = n50; // b4f3eba9521b88bd862835ba50c51d1c:66 MaterialFunctionCall
 float n52 = (n43*n51); // b4f3eba9521b88bd862835ba50c51d1c:92 Multiply
 emissive=n21; opacity=n52; distortion=vec2(0.0,0.0);
}

void knifeMaterial113(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(0.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),(age<1.0?sourceHermite(0.0,1.0,0.0,0.0,clamp((age-(0.2))/0.8,0.0,1.0)):1.0),mix(1.0,1.0,particleSeed),(0.0<1.0?mix(1.0,0.0,clamp((0.0-(0.0))/1.0,0.0,1.0)):0.0));
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:142 ScalarParameter
 vec4 n2 = vec4(1.0,0.761256217957,0.535860538483,1.0); // b4f3eba9521b88bd862835ba50c51d1c:182 VectorParameter
 vec4 n3 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // b4f3eba9521b88bd862835ba50c51d1c:175 TextureSampleParameter2D
 float n4 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:140 ScalarParameter
 vec3 n5 = pow(max((n3).rgb,vec3(0.0)),vec3(n4)); // b4f3eba9521b88bd862835ba50c51d1c:127 Power
 float n6 = 1.5; // b4f3eba9521b88bd862835ba50c51d1c:27 Constant
 vec3 n7 = pow(max((n3).rgb,vec3(0.0)),vec3(n6)); // b4f3eba9521b88bd862835ba50c51d1c:128 Power
 vec3 n8 = (n5+n7); // b4f3eba9521b88bd862835ba50c51d1c:10 Add
 float n9 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:143 ScalarParameter
 vec3 n10 = mix(n8,vec3(dot(n8,vec3(0.3,0.59,0.11))),n9); // b4f3eba9521b88bd862835ba50c51d1c:49 Desaturation
 vec3 n11 = ((n2).rgb*n10); // b4f3eba9521b88bd862835ba50c51d1c:90 Multiply
 vec3 n12 = (vec3(n1)*n11); // b4f3eba9521b88bd862835ba50c51d1c:89 Multiply
 vec4 n13 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:191 VertexColor
 vec3 n14 = (n12*(n13).rgb); // b4f3eba9521b88bd862835ba50c51d1c:86 Multiply
 vec4 n15 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:191 VertexColor
 float n16 = 0.0299999993294; // b4f3eba9521b88bd862835ba50c51d1c:139 ScalarParameter
 float n17 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n18 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n19 = (n17-n18); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n20 = n16; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n22 = clamp(n21,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n23 = n22; // b4f3eba9521b88bd862835ba50c51d1c:63 MaterialFunctionCall
 float n24 = ((n15).a*n23); // b4f3eba9521b88bd862835ba50c51d1c:87 Multiply
 emissive=n14; opacity=n24; distortion=vec2(0.0,0.0);
}

void knifeMaterial114(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.457372?sourceHermite(-1.0,-0.342575,0.04447027956,0.578984013196,clamp((age-(0.0))/0.457372,0.0,1.0)):(age<1.216667?sourceHermite(-0.342575,1.010526,0.961186225435,2.39776629107,clamp((age-(0.457372))/0.759295,0.0,1.0)):1.010526)),(age<1.0?mix(1.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),(age<1.0?sourceHermite(-1.0,1.5,0.203591,4.845595,clamp((age-(0.0))/1.0,0.0,1.0)):1.5),mix(0.0,1.0,particleSeed));
 vec4 n1 = vec4(0.5,1.0,10.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec4 n2 = vec4(0.5,1.0,10.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec3 n3 = ((n1).rgb*vec3((n2).a)); // 773e7506951acd62647d6f820ec41a5a:474 Multiply
 vec2 n4 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:742 TextureCoordinate
 float n5 = 0.0; // 773e7506951acd62647d6f820ec41a5a:300 Constant
 vec4 n6 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n7 = vec2(n5,(n6).b); // 773e7506951acd62647d6f820ec41a5a:220 AppendVector
 vec2 n8 = (n4+n7); // 773e7506951acd62647d6f820ec41a5a:182 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:772 TextureSample
 float n10 = 6.0; // 773e7506951acd62647d6f820ec41a5a:637 ScalarParameter
 float n11 = pow(max((n9).r,0.0),n10); // 773e7506951acd62647d6f820ec41a5a:609 Power
 float n12 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:298 Constant
 float n13 = ((n9).r*n12); // 773e7506951acd62647d6f820ec41a5a:457 Multiply
 float n14 = (n11+n13); // 773e7506951acd62647d6f820ec41a5a:184 Add
 vec2 n15 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:744 TextureCoordinate
 float n16 = (n15).g; // 773e7506951acd62647d6f820ec41a5a:280 ComponentMask
 float n17 = (1.0-n16); // 773e7506951acd62647d6f820ec41a5a:590 OneMinus
 float n18 = 3.0; // 773e7506951acd62647d6f820ec41a5a:305 Constant
 float n19 = pow(max(n17,0.0),n18); // 773e7506951acd62647d6f820ec41a5a:606 Power
 float n20 = 80.0; // 773e7506951acd62647d6f820ec41a5a:293 Constant
 float n21 = (n19*n20); // 773e7506951acd62647d6f820ec41a5a:469 Multiply
 float n22 = clamp(n21,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:388 ConstantClamp
 float n23 = (n14*n22); // 773e7506951acd62647d6f820ec41a5a:454 Multiply
 float n24 = clamp(n23,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:386 ConstantClamp
 vec3 n25 = (n3*vec3(n24)); // 773e7506951acd62647d6f820ec41a5a:473 Multiply
 vec4 n26 = vec4(0.10000000149,0.5,3.0,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec4 n27 = vec4(0.10000000149,0.5,3.0,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec3 n28 = ((n26).rgb*vec3((n27).a)); // 773e7506951acd62647d6f820ec41a5a:463 Multiply
 vec2 n29 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:745 TextureCoordinate
 vec4 n30 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n31 = vec2((n30).a,(n30).a); // 773e7506951acd62647d6f820ec41a5a:222 AppendVector
 vec2 n32 = (n29+n31); // 773e7506951acd62647d6f820ec41a5a:186 Add
 vec2 n33 = (n32+0.0*vec2(0.0,0.20000000298)); // 773e7506951acd62647d6f820ec41a5a:600 Panner
 vec4 n34 = knifeSample(Sampler2,n33,true,ivec2(0,0)); // 773e7506951acd62647d6f820ec41a5a:771 TextureSample
 float n35 = 0.5; // 773e7506951acd62647d6f820ec41a5a:304 Constant
 float n36 = ((n34).r*n35); // 773e7506951acd62647d6f820ec41a5a:475 Multiply
 vec2 n37 = localUV*vec2(1.20000004768,1.0); // 773e7506951acd62647d6f820ec41a5a:746 TextureCoordinate
 float n38 = 1.0; // 773e7506951acd62647d6f820ec41a5a:636 ScalarParameter
 vec2 n39 = (n37*vec2(n38)); // 773e7506951acd62647d6f820ec41a5a:468 Multiply
 float n40 = (n39).g; // 773e7506951acd62647d6f820ec41a5a:278 ComponentMask
 float n41 = FxTime; // 773e7506951acd62647d6f820ec41a5a:805 Time
 float n42 = (n40+n41); // 773e7506951acd62647d6f820ec41a5a:179 Add
 float n43 = 1.0; // 773e7506951acd62647d6f820ec41a5a:635 ScalarParameter
 vec2 n44 = (vec2(n43)*n37); // 773e7506951acd62647d6f820ec41a5a:467 Multiply
 float n45 = (n44).r; // 773e7506951acd62647d6f820ec41a5a:277 ComponentMask
 float n46 = (n16*n17); // 773e7506951acd62647d6f820ec41a5a:460 Multiply
 float n47 = 4.0; // 773e7506951acd62647d6f820ec41a5a:294 Constant
 float n48 = (n46*n47); // 773e7506951acd62647d6f820ec41a5a:461 Multiply
 float n49 = 1.0; // 773e7506951acd62647d6f820ec41a5a:295 Constant
 float n50 = pow(max(n48,0.0),n49); // 773e7506951acd62647d6f820ec41a5a:608 Power
 float n51 = FxTime; // 773e7506951acd62647d6f820ec41a5a:804 Time
 float n52 = -0.5; // 773e7506951acd62647d6f820ec41a5a:633 ScalarParameter
 float n53 = (n51*n52); // 773e7506951acd62647d6f820ec41a5a:465 Multiply
 float n54 = (n16+n53); // 773e7506951acd62647d6f820ec41a5a:185 Add
 float n55 = 4.0; // 773e7506951acd62647d6f820ec41a5a:638 ScalarParameter
 float n56 = (n54*n55); // 773e7506951acd62647d6f820ec41a5a:464 Multiply
 float n57 = sin(n56*6.28318530718); // 773e7506951acd62647d6f820ec41a5a:709 Sine
 float n58 = 0.0799999982119; // 773e7506951acd62647d6f820ec41a5a:634 ScalarParameter
 float n59 = (n57*n58); // 773e7506951acd62647d6f820ec41a5a:466 Multiply
 float n60 = (n50*n59); // 773e7506951acd62647d6f820ec41a5a:462 Multiply
 float n61 = (n45+n60); // 773e7506951acd62647d6f820ec41a5a:187 Add
 vec2 n62 = vec2(n42,n61); // 773e7506951acd62647d6f820ec41a5a:223 AppendVector
 float n63 = 6.28318309784; // 773e7506951acd62647d6f820ec41a5a:296 Constant
 vec2 n64 = fxRadialBoostRotateUV(n62,vec2(0.5,0.5),n63*0.25); // 773e7506951acd62647d6f820ec41a5a:631 Rotator
 vec2 n65 = (vec2(n36)+n64); // 773e7506951acd62647d6f820ec41a5a:180 Add
 vec4 n66 = knifeSample(Sampler3,vec2(0.0),false,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:769 TextureSample
 vec2 n67 = ((n66).rgb).rg; // 773e7506951acd62647d6f820ec41a5a:279 ComponentMask
 float n68 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:297 Constant
 vec2 n69 = mix(n65,n67,vec2(n68)); // 773e7506951acd62647d6f820ec41a5a:422 LinearInterpolate
 vec4 n70 = knifeSample(Sampler1,n69,true,ivec2(1,0)); // 773e7506951acd62647d6f820ec41a5a:770 TextureSample
 float n71 = 1.0; // 773e7506951acd62647d6f820ec41a5a:301 Constant
 float n72 = ((n70).r*n71); // 773e7506951acd62647d6f820ec41a5a:458 Multiply
 float n73 = (n15).r; // 773e7506951acd62647d6f820ec41a5a:276 ComponentMask
 float n74 = (1.0-n73); // 773e7506951acd62647d6f820ec41a5a:589 OneMinus
 float n75 = (n73*n74); // 773e7506951acd62647d6f820ec41a5a:479 Multiply
 float n76 = 2.0; // 773e7506951acd62647d6f820ec41a5a:306 Constant
 float n77 = pow(max(n75,0.0),n76); // 773e7506951acd62647d6f820ec41a5a:607 Power
 float n78 = 6.0; // 773e7506951acd62647d6f820ec41a5a:307 Constant
 float n79 = (n77*n78); // 773e7506951acd62647d6f820ec41a5a:478 Multiply
 float n80 = (n19*n79); // 773e7506951acd62647d6f820ec41a5a:471 Multiply
 float n81 = 5.0; // 773e7506951acd62647d6f820ec41a5a:302 Constant
 float n82 = (n80*n81); // 773e7506951acd62647d6f820ec41a5a:456 Multiply
 float n83 = clamp(n82,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:385 ConstantClamp
 float n84 = (n72*n83); // 773e7506951acd62647d6f820ec41a5a:459 Multiply
 vec2 n85 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:743 TextureCoordinate
 float n86 = 0.0; // 773e7506951acd62647d6f820ec41a5a:303 Constant
 vec4 n87 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n88 = vec2(n86,(n87).r); // 773e7506951acd62647d6f820ec41a5a:221 AppendVector
 vec2 n89 = (n85+n88); // 773e7506951acd62647d6f820ec41a5a:183 Add
 vec4 n90 = knifeSample(Sampler4,n89,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:768 TextureSample
 float n91 = (n84*(n90).g); // 773e7506951acd62647d6f820ec41a5a:472 Multiply
 float n92 = clamp(n91,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:387 ConstantClamp
 vec3 n93 = (n28*vec3(n92)); // 773e7506951acd62647d6f820ec41a5a:455 Multiply
 vec3 n94 = (n25+n93); // 773e7506951acd62647d6f820ec41a5a:181 Add
 vec4 n95 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 vec3 n96 = (n94*(n95).rgb); // 773e7506951acd62647d6f820ec41a5a:477 Multiply
 vec4 n97 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 float n98 = 0.899999976158; // 773e7506951acd62647d6f820ec41a5a:299 Constant
 vec3 n99 = vec3(0.0,0.0,facing); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:141 CameraVector
 vec3 n100 = vec3(0.0,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:451 Constant3Vector
 vec3 n101 = n100; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:716 FunctionInput
 float n102 = dot(n99,n101); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:572 DotProduct
 float n103 = abs(n102); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:2 Abs
 float n104 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:717 FunctionInput
 float n105 = pow(max(n103,0.0),n104); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1301 Power
 float n106 = n105; // 773e7506951acd62647d6f820ec41a5a:437 MaterialFunctionCall
 float n107 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n108 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n109 = (n107-n108); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n110 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n111 = (n109*n110); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n112 = clamp(n111,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n113 = n112; // 773e7506951acd62647d6f820ec41a5a:438 MaterialFunctionCall
 float n114 = (n106*n113); // 773e7506951acd62647d6f820ec41a5a:476 Multiply
 float n115 = ((n97).a*n114); // 773e7506951acd62647d6f820ec41a5a:470 Multiply
 emissive=n96; opacity=n115; distortion=vec2(0.0,0.0);
}

void knifeMaterial115(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec2 n1 = localUV*vec2(1.0,1.0); // 786292766387959188e112c4d09d2084:1659 TextureCoordinate
 float n2 = 30.0; // 786292766387959188e112c4d09d2084:923 Constant
 vec2 n3 = (n1*vec2(n2)); // 786292766387959188e112c4d09d2084:1392 Multiply
 float n4 = 0.019999999553; // 786292766387959188e112c4d09d2084:924 Constant
 vec2 n5 = (n3*vec2(n4)); // 786292766387959188e112c4d09d2084:1393 Multiply
 vec2 n6 = (n5+FxTime*vec2(0.10000000149,0.10000000149)); // 786292766387959188e112c4d09d2084:1479 Panner
 vec4 n7 = knifeSample(Sampler0,n6,true,ivec2(0,0)); // 786292766387959188e112c4d09d2084:1740 TextureSample
 float n8 = 0.10000000149; // 786292766387959188e112c4d09d2084:1553 ScalarParameter
 float n9 = FxTime; // 786292766387959188e112c4d09d2084:1778 Time
 float n10 = (n8*n9); // 786292766387959188e112c4d09d2084:1395 Multiply
 float n11 = fract(n10); // 786292766387959188e112c4d09d2084:1084 Frac
 float n12 = 360.0; // 786292766387959188e112c4d09d2084:925 Constant
 float n13 = (n11*n12); // 786292766387959188e112c4d09d2084:1394 Multiply
 vec3 n14 = vec3(1.0,1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:454 Constant3Vector
 vec3 n15 = knifeWorldToTangent(n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1528 Transform
 vec3 n16 = (n15/max(length(n15),0.000001)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1248 Normalize
 float n17 = 0.0872600004077; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:315 Constant
 float n18 = n13; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:762 FunctionInput
 float n19 = (n17*n18); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1152 Multiply
 vec4 n20 = vec4(n16,n19); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:119 AppendVector
 float n21 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:314 Constant
 vec3 n22 = (n7).rgb; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:761 FunctionInput
 vec3 n23 = knifeRotateAboutAxis(n22,vec3(n21),(n20).xyz,(n20).w); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1311 RotateAboutAxis
 vec3 n24 = (n23+n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:45 Add
 vec3 n25 = abs(n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:5 Abs
 vec3 n26 = n25; // 786292766387959188e112c4d09d2084:1231 MaterialFunctionCall
 vec3 n27 = clamp(n26,vec3(0.0),vec3(1.0)); // 786292766387959188e112c4d09d2084:1068 ConstantClamp
 float n28 = 0.25; // 786292766387959188e112c4d09d2084:929 Constant
 vec2 n29 = localUV*vec2(0.5,0.5); // 786292766387959188e112c4d09d2084:1663 TextureCoordinate
 vec2 n30 = (vec2(n28)+n29); // 786292766387959188e112c4d09d2084:528 Add
 float n31 = (n30).r; // 786292766387959188e112c4d09d2084:685 ComponentMask
 float n32 = 0.25; // 786292766387959188e112c4d09d2084:928 Constant
 vec2 n33 = (n29+vec2(n32)); // 786292766387959188e112c4d09d2084:527 Add
 float n34 = (n33).g; // 786292766387959188e112c4d09d2084:686 ComponentMask
 vec2 n35 = vec2(n31,n34); // 786292766387959188e112c4d09d2084:555 AppendVector
 float n36 = 6.28000020981; // 786292766387959188e112c4d09d2084:927 Constant
 vec2 n37 = fxRadialBoostRotateUV(n35,vec2(0.5,0.5),n36*6.28000020981); // 786292766387959188e112c4d09d2084:1534 Rotator
 vec4 n38 = knifeSample(Sampler1,n37,true,ivec2(1,1)); // 786292766387959188e112c4d09d2084:1735 TextureSample
 vec3 n39 = (n27*(n38).rgb); // 786292766387959188e112c4d09d2084:1396 Multiply
 vec4 n40 = vec4(1.0,1.0,1.0,1.0); // 786292766387959188e112c4d09d2084:1792 VectorParameter
 vec3 n41 = (n39*(n40).rgb); // 786292766387959188e112c4d09d2084:1383 Multiply
 vec2 n42 = localUV*vec2(1.0,1.0); // 786292766387959188e112c4d09d2084:1662 TextureCoordinate
 float n43 = (n42).g; // 786292766387959188e112c4d09d2084:684 ComponentMask
 float n44 = 2.0; // 786292766387959188e112c4d09d2084:926 Constant
 float n45 = pow(max(n43,0.0),n44); // 786292766387959188e112c4d09d2084:1493 Power
 vec2 n46 = vec2(0.649999976158,1.0); // 786292766387959188e112c4d09d2084:982 Constant2Vector
 vec2 n47 = localUV*vec2(1.0,1.0); // 786292766387959188e112c4d09d2084:1660 TextureCoordinate
 vec2 n48 = (n46*n47); // 786292766387959188e112c4d09d2084:1384 Multiply
 vec2 n49 = (n48+FxTime*vec2(-0.125,0.0)); // 786292766387959188e112c4d09d2084:1478 Panner
 vec4 n50 = knifeSample(Sampler2,n49,true,ivec2(0,1)); // 786292766387959188e112c4d09d2084:1739 TextureSample
 vec2 n51 = localUV*vec2(1.0,1.0); // 786292766387959188e112c4d09d2084:1661 TextureCoordinate
 vec2 n52 = vec2(0.800000011921,1.0); // 786292766387959188e112c4d09d2084:983 Constant2Vector
 vec2 n53 = (n51*n52); // 786292766387959188e112c4d09d2084:1385 Multiply
 vec2 n54 = (n53+FxTime*vec2(0.0900000035763,0.0)); // 786292766387959188e112c4d09d2084:1477 Panner
 vec4 n55 = knifeSample(Sampler2,n54,true,ivec2(0,1)); // 786292766387959188e112c4d09d2084:1741 TextureSample
 vec3 n56 = ((n50).rgb+(n55).rgb); // 786292766387959188e112c4d09d2084:525 Add
 vec3 n57 = (vec3(n45)*n56); // 786292766387959188e112c4d09d2084:1389 Multiply
 float n58 = 4.0; // 786292766387959188e112c4d09d2084:921 Constant
 vec4 n59 = sourceColor; // 786292766387959188e112c4d09d2084:1247 MeshEmitterVertexColor
 vec3 n60 = (vec3(n58)*(n59).rgb); // 786292766387959188e112c4d09d2084:1382 Multiply
 vec3 n61 = (n57*n60); // 786292766387959188e112c4d09d2084:1388 Multiply
 vec3 n62 = (n41*n61); // 786292766387959188e112c4d09d2084:1391 Multiply
 emissive=n62; opacity=1.0; distortion=vec2(0.0,0.0);
}

void knifeMaterial116(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(8.0,0.300000011921,6.0,0.0); // 03bede2c9ac8fbb368608baf3bcb8994:2039 VectorParameter
 float n2 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1894 ScalarParameter
 float n3 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1895 ScalarParameter
 float n4 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1527 Constant
 float n5 = n4; // 03bede2c9ac8fbb368608baf3bcb8994:1471 ComponentMask
 float n6 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1532 Constant
 vec2 n7 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1416 TextureCoordinate
 vec2 n8 = n7; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:735 FunctionInput
 float n9 = n2; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:731 FunctionInput
 float n10 = n3; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:732 FunctionInput
 vec2 n11 = vec2(n9,n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:113 AppendVector
 vec2 n12 = (n8/n11); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:540 Divide
 float n13 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:305 Constant
 float n14 = (n9*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1125 Multiply
 float n15 = (n13/n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:539 Divide
 float n16 = n6; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:733 FunctionInput
 float n17 = (n15*n16); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1126 Multiply
 float n18 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1502 Time
 float n19 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:734 FunctionInput
 float n20 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:730 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1129 Multiply
 float n22 = (n17+n21); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:37 Add
 float n23 = (n22*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1130 Multiply
 float n24 = fract(n23); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:594 Frac
 float n25 = (n9*n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1131 Multiply
 float n26 = floor(n25); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:580 Floor
 float n27 = fract(n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:593 Frac
 float n28 = (n10*n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1128 Multiply
 float n29 = floor(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:579 Floor
 vec2 n30 = vec2(n26,n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:111 AppendVector
 float n31 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:306 Constant
 float n32 = (n31/n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:541 Divide
 float n33 = (n31/n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:542 Divide
 vec2 n34 = vec2(n32,n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:112 AppendVector
 vec2 n35 = (n30*n34); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1127 Multiply
 vec2 n36 = (n12+n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:36 Add
 vec2 n37 = n36; // 03bede2c9ac8fbb368608baf3bcb8994:1640 MaterialFunctionCall
 vec2 n38 = localUV*vec2(2.0,2.0); // 03bede2c9ac8fbb368608baf3bcb8994:1952 TextureCoordinate
 vec2 n39 = (n38+FxTime*vec2(0.0,-1.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1804 Panner
 vec4 n40 = knifeSample(Sampler1,n39,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1974 TextureSample
 vec2 n41 = ((n40).rgb).rg; // 03bede2c9ac8fbb368608baf3bcb8994:1469 ComponentMask
 float n42 = 0.20000000298; // 03bede2c9ac8fbb368608baf3bcb8994:1536 Constant
 vec2 n43 = (n41*vec2(n42)); // 03bede2c9ac8fbb368608baf3bcb8994:1736 Multiply
 vec2 n44 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1953 TextureCoordinate
 float n45 = (n44).r; // 03bede2c9ac8fbb368608baf3bcb8994:1470 ComponentMask
 float n46 = (1.0-n45); // 03bede2c9ac8fbb368608baf3bcb8994:1792 OneMinus
 float n47 = (n46*n45); // 03bede2c9ac8fbb368608baf3bcb8994:1738 Multiply
 float n48 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1529 Constant
 float n49 = (n47*n48); // 03bede2c9ac8fbb368608baf3bcb8994:1739 Multiply
 vec2 n50 = (n43*vec2(n49)); // 03bede2c9ac8fbb368608baf3bcb8994:1737 Multiply
 vec2 n51 = (n37+n50); // 03bede2c9ac8fbb368608baf3bcb8994:1402 Add
 float n52 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1892 ScalarParameter
 vec2 n53 = fxRadialBoostRotateUV(n51,vec2(0.5,0.5),n52*6.28000020981); // 03bede2c9ac8fbb368608baf3bcb8994:1839 Rotator
 vec4 n54 = knifeSample(Sampler0,n53,true,ivec2(1,1)); // 03bede2c9ac8fbb368608baf3bcb8994:2001 TextureSampleParameter2D
 float n55 = 1.5; // 03bede2c9ac8fbb368608baf3bcb8994:1535 Constant
 float n56 = pow(max((n54).r,0.0),n55); // 03bede2c9ac8fbb368608baf3bcb8994:1824 Power
 float n57 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1530 Constant
 float n58 = pow(max((n54).r,0.0),n57); // 03bede2c9ac8fbb368608baf3bcb8994:1823 Power
 float n59 = 128.0; // 03bede2c9ac8fbb368608baf3bcb8994:1534 Constant
 float n60 = (n58*n59); // 03bede2c9ac8fbb368608baf3bcb8994:1733 Multiply
 float n61 = (n56+n60); // 03bede2c9ac8fbb368608baf3bcb8994:1401 Add
 vec3 n62 = ((n1).rgb*vec3(n61)); // 03bede2c9ac8fbb368608baf3bcb8994:1735 Multiply
 vec2 n63 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1951 TextureCoordinate
 float n64 = (n63).g; // 03bede2c9ac8fbb368608baf3bcb8994:1468 ComponentMask
 float n65 = (1.0-n64); // 03bede2c9ac8fbb368608baf3bcb8994:1791 OneMinus
 float n66 = (n65*n64); // 03bede2c9ac8fbb368608baf3bcb8994:1734 Multiply
 float n67 = 5.0; // 03bede2c9ac8fbb368608baf3bcb8994:1528 Constant
 float n68 = (n66*n67); // 03bede2c9ac8fbb368608baf3bcb8994:1740 Multiply
 float n69 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1533 Constant
 float n70 = pow(max(n68,0.0),n69); // 03bede2c9ac8fbb368608baf3bcb8994:1825 Power
 vec3 n71 = (n62*vec3(n70)); // 03bede2c9ac8fbb368608baf3bcb8994:1743 Multiply
 float n72 = 0.300000011921; // 03bede2c9ac8fbb368608baf3bcb8994:1531 Constant
 float n73 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1501 Time
 float n74 = n72; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:729 FunctionInput
 float n75 = (n73/n74); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:538 Divide
 float n76 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:304 Constant
 float n77 = n76; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:728 FunctionInput
 float n78 = (n75+n77); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:35 Add
 float n79 = sin(n78*6.28318530718); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1325 Sine
 float n80 = (n79+1.0)*0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:469 ConstantBiasScale
 float n81 = n80; // 03bede2c9ac8fbb368608baf3bcb8994:1641 MaterialFunctionCall
 vec3 n82 = vec3(0.0,0.0,facing); // 03bede2c9ac8fbb368608baf3bcb8994:1425 CameraVector
 vec3 n83 = vec3(0.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1585 Constant3Vector
 float n84 = dot(n82,n83); // 03bede2c9ac8fbb368608baf3bcb8994:1614 DotProduct
 float n85 = abs(n84); // 03bede2c9ac8fbb368608baf3bcb8994:1365 Abs
 float n86 = clamp(n85,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1599 ConstantClamp
 float n87 = (n86*n86); // 03bede2c9ac8fbb368608baf3bcb8994:1741 Multiply
 float n88 = (n81*n87); // 03bede2c9ac8fbb368608baf3bcb8994:1742 Multiply
 float n89 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1893 ScalarParameter
 float n90 = fxRadialBoostDepthAlpha(n88,n89,200.0,sourceDepthUE,destinationDepthUE); // 03bede2c9ac8fbb368608baf3bcb8994:1605 DepthBiasedAlpha
 emissive=n71; opacity=n90; distortion=vec2(0.0,0.0);
}

void knifeMaterial117(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(8.0,0.300000011921,6.0,0.0); // 03bede2c9ac8fbb368608baf3bcb8994:2040 VectorParameter
 float n2 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1898 ScalarParameter
 float n3 = 3.0; // 03bede2c9ac8fbb368608baf3bcb8994:1899 ScalarParameter
 float n4 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1537 Constant
 float n5 = n4; // 03bede2c9ac8fbb368608baf3bcb8994:1474 ComponentMask
 float n6 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1541 Constant
 vec2 n7 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1416 TextureCoordinate
 vec2 n8 = n7; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:735 FunctionInput
 float n9 = n2; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:731 FunctionInput
 float n10 = n3; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:732 FunctionInput
 vec2 n11 = vec2(n9,n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:113 AppendVector
 vec2 n12 = (n8/n11); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:540 Divide
 float n13 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:305 Constant
 float n14 = (n9*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1125 Multiply
 float n15 = (n13/n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:539 Divide
 float n16 = n6; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:733 FunctionInput
 float n17 = (n15*n16); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1126 Multiply
 float n18 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1502 Time
 float n19 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:734 FunctionInput
 float n20 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:730 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1129 Multiply
 float n22 = (n17+n21); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:37 Add
 float n23 = (n22*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1130 Multiply
 float n24 = fract(n23); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:594 Frac
 float n25 = (n9*n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1131 Multiply
 float n26 = floor(n25); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:580 Floor
 float n27 = fract(n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:593 Frac
 float n28 = (n10*n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1128 Multiply
 float n29 = floor(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:579 Floor
 vec2 n30 = vec2(n26,n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:111 AppendVector
 float n31 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:306 Constant
 float n32 = (n31/n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:541 Divide
 float n33 = (n31/n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:542 Divide
 vec2 n34 = vec2(n32,n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:112 AppendVector
 vec2 n35 = (n30*n34); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1127 Multiply
 vec2 n36 = (n12+n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:36 Add
 vec2 n37 = n36; // 03bede2c9ac8fbb368608baf3bcb8994:1642 MaterialFunctionCall
 vec2 n38 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1954 TextureCoordinate
 vec2 n39 = (n38+FxTime*vec2(0.0,-4.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1805 Panner
 vec4 n40 = knifeSample(Sampler1,n39,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1975 TextureSample
 vec2 n41 = ((n40).rgb).rg; // 03bede2c9ac8fbb368608baf3bcb8994:1472 ComponentMask
 float n42 = 0.20000000298; // 03bede2c9ac8fbb368608baf3bcb8994:1544 Constant
 vec2 n43 = (n41*vec2(n42)); // 03bede2c9ac8fbb368608baf3bcb8994:1746 Multiply
 vec2 n44 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1955 TextureCoordinate
 float n45 = (n44).r; // 03bede2c9ac8fbb368608baf3bcb8994:1473 ComponentMask
 float n46 = (1.0-n45); // 03bede2c9ac8fbb368608baf3bcb8994:1793 OneMinus
 float n47 = (n46*n45); // 03bede2c9ac8fbb368608baf3bcb8994:1748 Multiply
 float n48 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1538 Constant
 float n49 = (n47*n48); // 03bede2c9ac8fbb368608baf3bcb8994:1749 Multiply
 vec2 n50 = (n43*vec2(n49)); // 03bede2c9ac8fbb368608baf3bcb8994:1747 Multiply
 vec2 n51 = (n37+n50); // 03bede2c9ac8fbb368608baf3bcb8994:1404 Add
 vec4 n52 = knifeSample(Sampler0,n51,true,ivec2(1,1)); // 03bede2c9ac8fbb368608baf3bcb8994:2002 TextureSampleParameter2D
 float n53 = 1.5; // 03bede2c9ac8fbb368608baf3bcb8994:1543 Constant
 float n54 = pow(max((n52).r,0.0),n53); // 03bede2c9ac8fbb368608baf3bcb8994:1827 Power
 float n55 = 8.0; // 03bede2c9ac8fbb368608baf3bcb8994:1539 Constant
 float n56 = pow(max((n52).r,0.0),n55); // 03bede2c9ac8fbb368608baf3bcb8994:1826 Power
 float n57 = 64.0; // 03bede2c9ac8fbb368608baf3bcb8994:1542 Constant
 float n58 = (n56*n57); // 03bede2c9ac8fbb368608baf3bcb8994:1744 Multiply
 float n59 = (n54+n58); // 03bede2c9ac8fbb368608baf3bcb8994:1403 Add
 vec3 n60 = ((n1).rgb*vec3(n59)); // 03bede2c9ac8fbb368608baf3bcb8994:1745 Multiply
 float n61 = 0.10000000149; // 03bede2c9ac8fbb368608baf3bcb8994:1540 Constant
 float n62 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1501 Time
 float n63 = n61; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:729 FunctionInput
 float n64 = (n62/n63); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:538 Divide
 float n65 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:304 Constant
 float n66 = n65; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:728 FunctionInput
 float n67 = (n64+n66); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:35 Add
 float n68 = sin(n67*6.28318530718); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1325 Sine
 float n69 = (n68+1.0)*0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:469 ConstantBiasScale
 float n70 = n69; // 03bede2c9ac8fbb368608baf3bcb8994:1643 MaterialFunctionCall
 vec3 n71 = vec3(0.0,0.0,facing); // 03bede2c9ac8fbb368608baf3bcb8994:1426 CameraVector
 vec3 n72 = vec3(0.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1586 Constant3Vector
 float n73 = dot(n71,n72); // 03bede2c9ac8fbb368608baf3bcb8994:1615 DotProduct
 float n74 = abs(n73); // 03bede2c9ac8fbb368608baf3bcb8994:1366 Abs
 float n75 = clamp(n74,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1600 ConstantClamp
 float n76 = (n75*n75); // 03bede2c9ac8fbb368608baf3bcb8994:1750 Multiply
 float n77 = (n70*n76); // 03bede2c9ac8fbb368608baf3bcb8994:1751 Multiply
 float n78 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1897 ScalarParameter
 float n79 = fxRadialBoostDepthAlpha(n77,n78,200.0,sourceDepthUE,destinationDepthUE); // 03bede2c9ac8fbb368608baf3bcb8994:1606 DepthBiasedAlpha
 emissive=n60; opacity=n79; distortion=vec2(0.0,0.0);
}

void knifeMaterial118(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(20.0,2.5,0.20000000298,0.0); // 03bede2c9ac8fbb368608baf3bcb8994:2045 VectorParameter
 float n2 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1910 ScalarParameter
 float n3 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1911 ScalarParameter
 float n4 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1561 Constant
 float n5 = n4; // 03bede2c9ac8fbb368608baf3bcb8994:1484 ComponentMask
 float n6 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1566 Constant
 vec2 n7 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1416 TextureCoordinate
 vec2 n8 = n7; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:735 FunctionInput
 float n9 = n2; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:731 FunctionInput
 float n10 = n3; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:732 FunctionInput
 vec2 n11 = vec2(n9,n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:113 AppendVector
 vec2 n12 = (n8/n11); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:540 Divide
 float n13 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:305 Constant
 float n14 = (n9*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1125 Multiply
 float n15 = (n13/n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:539 Divide
 float n16 = n6; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:733 FunctionInput
 float n17 = (n15*n16); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1126 Multiply
 float n18 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1502 Time
 float n19 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:734 FunctionInput
 float n20 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:730 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1129 Multiply
 float n22 = (n17+n21); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:37 Add
 float n23 = (n22*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1130 Multiply
 float n24 = fract(n23); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:594 Frac
 float n25 = (n9*n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1131 Multiply
 float n26 = floor(n25); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:580 Floor
 float n27 = fract(n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:593 Frac
 float n28 = (n10*n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1128 Multiply
 float n29 = floor(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:579 Floor
 vec2 n30 = vec2(n26,n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:111 AppendVector
 float n31 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:306 Constant
 float n32 = (n31/n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:541 Divide
 float n33 = (n31/n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:542 Divide
 vec2 n34 = vec2(n32,n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:112 AppendVector
 vec2 n35 = (n30*n34); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1127 Multiply
 vec2 n36 = (n12+n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:36 Add
 vec2 n37 = n36; // 03bede2c9ac8fbb368608baf3bcb8994:1648 MaterialFunctionCall
 vec2 n38 = localUV*vec2(2.0,2.0); // 03bede2c9ac8fbb368608baf3bcb8994:1961 TextureCoordinate
 vec2 n39 = (n38+FxTime*vec2(0.0,-1.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1808 Panner
 vec4 n40 = knifeSample(Sampler1,n39,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1978 TextureSample
 vec2 n41 = ((n40).rgb).rg; // 03bede2c9ac8fbb368608baf3bcb8994:1482 ComponentMask
 float n42 = 0.20000000298; // 03bede2c9ac8fbb368608baf3bcb8994:1570 Constant
 vec2 n43 = (n41*vec2(n42)); // 03bede2c9ac8fbb368608baf3bcb8994:1771 Multiply
 vec2 n44 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1962 TextureCoordinate
 float n45 = (n44).r; // 03bede2c9ac8fbb368608baf3bcb8994:1483 ComponentMask
 float n46 = (1.0-n45); // 03bede2c9ac8fbb368608baf3bcb8994:1797 OneMinus
 float n47 = (n46*n45); // 03bede2c9ac8fbb368608baf3bcb8994:1773 Multiply
 float n48 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1563 Constant
 float n49 = (n47*n48); // 03bede2c9ac8fbb368608baf3bcb8994:1774 Multiply
 vec2 n50 = (n43*vec2(n49)); // 03bede2c9ac8fbb368608baf3bcb8994:1772 Multiply
 vec2 n51 = (n37+n50); // 03bede2c9ac8fbb368608baf3bcb8994:1410 Add
 float n52 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1908 ScalarParameter
 vec2 n53 = fxRadialBoostRotateUV(n51,vec2(0.5,0.5),n52*6.28000020981); // 03bede2c9ac8fbb368608baf3bcb8994:1843 Rotator
 vec4 n54 = knifeSample(Sampler0,n53,true,ivec2(1,1)); // 03bede2c9ac8fbb368608baf3bcb8994:2005 TextureSampleParameter2D
 float n55 = 1.5; // 03bede2c9ac8fbb368608baf3bcb8994:1569 Constant
 float n56 = pow(max((n54).r,0.0),n55); // 03bede2c9ac8fbb368608baf3bcb8994:1833 Power
 float n57 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1564 Constant
 float n58 = pow(max((n54).r,0.0),n57); // 03bede2c9ac8fbb368608baf3bcb8994:1832 Power
 float n59 = 128.0; // 03bede2c9ac8fbb368608baf3bcb8994:1568 Constant
 float n60 = (n58*n59); // 03bede2c9ac8fbb368608baf3bcb8994:1768 Multiply
 float n61 = (n56+n60); // 03bede2c9ac8fbb368608baf3bcb8994:1409 Add
 vec3 n62 = ((n1).rgb*vec3(n61)); // 03bede2c9ac8fbb368608baf3bcb8994:1770 Multiply
 vec2 n63 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1960 TextureCoordinate
 float n64 = (n63).g; // 03bede2c9ac8fbb368608baf3bcb8994:1481 ComponentMask
 float n65 = (1.0-n64); // 03bede2c9ac8fbb368608baf3bcb8994:1796 OneMinus
 float n66 = (n65*n64); // 03bede2c9ac8fbb368608baf3bcb8994:1769 Multiply
 float n67 = 5.0; // 03bede2c9ac8fbb368608baf3bcb8994:1562 Constant
 float n68 = (n66*n67); // 03bede2c9ac8fbb368608baf3bcb8994:1775 Multiply
 float n69 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1567 Constant
 float n70 = pow(max(n68,0.0),n69); // 03bede2c9ac8fbb368608baf3bcb8994:1834 Power
 vec3 n71 = (n62*vec3(n70)); // 03bede2c9ac8fbb368608baf3bcb8994:1778 Multiply
 float n72 = 0.300000011921; // 03bede2c9ac8fbb368608baf3bcb8994:1565 Constant
 float n73 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1501 Time
 float n74 = n72; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:729 FunctionInput
 float n75 = (n73/n74); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:538 Divide
 float n76 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:304 Constant
 float n77 = n76; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:728 FunctionInput
 float n78 = (n75+n77); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:35 Add
 float n79 = sin(n78*6.28318530718); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1325 Sine
 float n80 = (n79+1.0)*0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:469 ConstantBiasScale
 float n81 = n80; // 03bede2c9ac8fbb368608baf3bcb8994:1649 MaterialFunctionCall
 vec3 n82 = vec3(0.0,0.0,facing); // 03bede2c9ac8fbb368608baf3bcb8994:1429 CameraVector
 vec3 n83 = vec3(0.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1589 Constant3Vector
 float n84 = dot(n82,n83); // 03bede2c9ac8fbb368608baf3bcb8994:1618 DotProduct
 float n85 = abs(n84); // 03bede2c9ac8fbb368608baf3bcb8994:1369 Abs
 float n86 = clamp(n85,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1603 ConstantClamp
 float n87 = (n86*n86); // 03bede2c9ac8fbb368608baf3bcb8994:1776 Multiply
 float n88 = (n81*n87); // 03bede2c9ac8fbb368608baf3bcb8994:1777 Multiply
 float n89 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1909 ScalarParameter
 float n90 = fxRadialBoostDepthAlpha(n88,n89,200.0,sourceDepthUE,destinationDepthUE); // 03bede2c9ac8fbb368608baf3bcb8994:1609 DepthBiasedAlpha
 emissive=n71; opacity=n90; distortion=vec2(0.0,0.0);
}

void knifeMaterial119(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(20.0,5.0,0.300000011921,0.0); // 03bede2c9ac8fbb368608baf3bcb8994:2042 VectorParameter
 float n2 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1902 ScalarParameter
 float n3 = 3.0; // 03bede2c9ac8fbb368608baf3bcb8994:1903 ScalarParameter
 float n4 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1545 Constant
 float n5 = n4; // 03bede2c9ac8fbb368608baf3bcb8994:1477 ComponentMask
 float n6 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1549 Constant
 vec2 n7 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1416 TextureCoordinate
 vec2 n8 = n7; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:735 FunctionInput
 float n9 = n2; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:731 FunctionInput
 float n10 = n3; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:732 FunctionInput
 vec2 n11 = vec2(n9,n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:113 AppendVector
 vec2 n12 = (n8/n11); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:540 Divide
 float n13 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:305 Constant
 float n14 = (n9*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1125 Multiply
 float n15 = (n13/n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:539 Divide
 float n16 = n6; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:733 FunctionInput
 float n17 = (n15*n16); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1126 Multiply
 float n18 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1502 Time
 float n19 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:734 FunctionInput
 float n20 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:730 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1129 Multiply
 float n22 = (n17+n21); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:37 Add
 float n23 = (n22*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1130 Multiply
 float n24 = fract(n23); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:594 Frac
 float n25 = (n9*n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1131 Multiply
 float n26 = floor(n25); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:580 Floor
 float n27 = fract(n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:593 Frac
 float n28 = (n10*n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1128 Multiply
 float n29 = floor(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:579 Floor
 vec2 n30 = vec2(n26,n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:111 AppendVector
 float n31 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:306 Constant
 float n32 = (n31/n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:541 Divide
 float n33 = (n31/n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:542 Divide
 vec2 n34 = vec2(n32,n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:112 AppendVector
 vec2 n35 = (n30*n34); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1127 Multiply
 vec2 n36 = (n12+n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:36 Add
 vec2 n37 = n36; // 03bede2c9ac8fbb368608baf3bcb8994:1644 MaterialFunctionCall
 vec2 n38 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1956 TextureCoordinate
 vec2 n39 = (n38+FxTime*vec2(0.0,-4.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1806 Panner
 vec4 n40 = knifeSample(Sampler1,n39,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1976 TextureSample
 vec2 n41 = ((n40).rgb).rg; // 03bede2c9ac8fbb368608baf3bcb8994:1475 ComponentMask
 float n42 = 0.20000000298; // 03bede2c9ac8fbb368608baf3bcb8994:1552 Constant
 vec2 n43 = (n41*vec2(n42)); // 03bede2c9ac8fbb368608baf3bcb8994:1754 Multiply
 vec2 n44 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1957 TextureCoordinate
 float n45 = (n44).r; // 03bede2c9ac8fbb368608baf3bcb8994:1476 ComponentMask
 float n46 = (1.0-n45); // 03bede2c9ac8fbb368608baf3bcb8994:1794 OneMinus
 float n47 = (n46*n45); // 03bede2c9ac8fbb368608baf3bcb8994:1756 Multiply
 float n48 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1546 Constant
 float n49 = (n47*n48); // 03bede2c9ac8fbb368608baf3bcb8994:1757 Multiply
 vec2 n50 = (n43*vec2(n49)); // 03bede2c9ac8fbb368608baf3bcb8994:1755 Multiply
 vec2 n51 = (n37+n50); // 03bede2c9ac8fbb368608baf3bcb8994:1406 Add
 vec4 n52 = knifeSample(Sampler0,n51,true,ivec2(1,1)); // 03bede2c9ac8fbb368608baf3bcb8994:2003 TextureSampleParameter2D
 float n53 = 1.5; // 03bede2c9ac8fbb368608baf3bcb8994:1551 Constant
 float n54 = pow(max((n52).r,0.0),n53); // 03bede2c9ac8fbb368608baf3bcb8994:1829 Power
 float n55 = 8.0; // 03bede2c9ac8fbb368608baf3bcb8994:1547 Constant
 float n56 = pow(max((n52).r,0.0),n55); // 03bede2c9ac8fbb368608baf3bcb8994:1828 Power
 float n57 = 64.0; // 03bede2c9ac8fbb368608baf3bcb8994:1550 Constant
 float n58 = (n56*n57); // 03bede2c9ac8fbb368608baf3bcb8994:1752 Multiply
 float n59 = (n54+n58); // 03bede2c9ac8fbb368608baf3bcb8994:1405 Add
 vec3 n60 = ((n1).rgb*vec3(n59)); // 03bede2c9ac8fbb368608baf3bcb8994:1753 Multiply
 float n61 = 0.10000000149; // 03bede2c9ac8fbb368608baf3bcb8994:1548 Constant
 float n62 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1501 Time
 float n63 = n61; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:729 FunctionInput
 float n64 = (n62/n63); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:538 Divide
 float n65 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:304 Constant
 float n66 = n65; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:728 FunctionInput
 float n67 = (n64+n66); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:35 Add
 float n68 = sin(n67*6.28318530718); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1325 Sine
 float n69 = (n68+1.0)*0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:469 ConstantBiasScale
 float n70 = n69; // 03bede2c9ac8fbb368608baf3bcb8994:1645 MaterialFunctionCall
 vec3 n71 = vec3(0.0,0.0,facing); // 03bede2c9ac8fbb368608baf3bcb8994:1427 CameraVector
 vec3 n72 = vec3(0.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1587 Constant3Vector
 float n73 = dot(n71,n72); // 03bede2c9ac8fbb368608baf3bcb8994:1616 DotProduct
 float n74 = abs(n73); // 03bede2c9ac8fbb368608baf3bcb8994:1367 Abs
 float n75 = clamp(n74,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1601 ConstantClamp
 float n76 = (n75*n75); // 03bede2c9ac8fbb368608baf3bcb8994:1758 Multiply
 float n77 = (n70*n76); // 03bede2c9ac8fbb368608baf3bcb8994:1759 Multiply
 float n78 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1901 ScalarParameter
 float n79 = fxRadialBoostDepthAlpha(n77,n78,200.0,sourceDepthUE,destinationDepthUE); // 03bede2c9ac8fbb368608baf3bcb8994:1607 DepthBiasedAlpha
 emissive=n60; opacity=n79; distortion=vec2(0.0,0.0);
}

void knifeMaterial120(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(8.0,6.0,0.300000011921,0.0); // 03bede2c9ac8fbb368608baf3bcb8994:2046 VectorParameter
 float n2 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1914 ScalarParameter
 float n3 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1915 ScalarParameter
 float n4 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1571 Constant
 float n5 = n4; // 03bede2c9ac8fbb368608baf3bcb8994:1488 ComponentMask
 float n6 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1576 Constant
 vec2 n7 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1416 TextureCoordinate
 vec2 n8 = n7; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:735 FunctionInput
 float n9 = n2; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:731 FunctionInput
 float n10 = n3; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:732 FunctionInput
 vec2 n11 = vec2(n9,n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:113 AppendVector
 vec2 n12 = (n8/n11); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:540 Divide
 float n13 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:305 Constant
 float n14 = (n9*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1125 Multiply
 float n15 = (n13/n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:539 Divide
 float n16 = n6; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:733 FunctionInput
 float n17 = (n15*n16); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1126 Multiply
 float n18 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1502 Time
 float n19 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:734 FunctionInput
 float n20 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:730 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1129 Multiply
 float n22 = (n17+n21); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:37 Add
 float n23 = (n22*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1130 Multiply
 float n24 = fract(n23); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:594 Frac
 float n25 = (n9*n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1131 Multiply
 float n26 = floor(n25); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:580 Floor
 float n27 = fract(n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:593 Frac
 float n28 = (n10*n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1128 Multiply
 float n29 = floor(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:579 Floor
 vec2 n30 = vec2(n26,n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:111 AppendVector
 float n31 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:306 Constant
 float n32 = (n31/n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:541 Divide
 float n33 = (n31/n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:542 Divide
 vec2 n34 = vec2(n32,n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:112 AppendVector
 vec2 n35 = (n30*n34); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1127 Multiply
 vec2 n36 = (n12+n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:36 Add
 vec2 n37 = n36; // 03bede2c9ac8fbb368608baf3bcb8994:1650 MaterialFunctionCall
 vec2 n38 = localUV*vec2(2.0,2.0); // 03bede2c9ac8fbb368608baf3bcb8994:1964 TextureCoordinate
 vec2 n39 = (n38+FxTime*vec2(0.0,-1.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1809 Panner
 vec4 n40 = knifeSample(Sampler1,n39,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1979 TextureSample
 vec2 n41 = ((n40).rgb).rg; // 03bede2c9ac8fbb368608baf3bcb8994:1486 ComponentMask
 float n42 = 0.20000000298; // 03bede2c9ac8fbb368608baf3bcb8994:1580 Constant
 vec2 n43 = (n41*vec2(n42)); // 03bede2c9ac8fbb368608baf3bcb8994:1782 Multiply
 vec2 n44 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1965 TextureCoordinate
 float n45 = (n44).r; // 03bede2c9ac8fbb368608baf3bcb8994:1487 ComponentMask
 float n46 = (1.0-n45); // 03bede2c9ac8fbb368608baf3bcb8994:1799 OneMinus
 float n47 = (n46*n45); // 03bede2c9ac8fbb368608baf3bcb8994:1784 Multiply
 float n48 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1573 Constant
 float n49 = (n47*n48); // 03bede2c9ac8fbb368608baf3bcb8994:1785 Multiply
 vec2 n50 = (n43*vec2(n49)); // 03bede2c9ac8fbb368608baf3bcb8994:1783 Multiply
 vec2 n51 = (n37+n50); // 03bede2c9ac8fbb368608baf3bcb8994:1412 Add
 float n52 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1912 ScalarParameter
 vec2 n53 = fxRadialBoostRotateUV(n51,vec2(0.5,0.5),n52*6.28000020981); // 03bede2c9ac8fbb368608baf3bcb8994:1844 Rotator
 vec4 n54 = knifeSample(Sampler0,n53,true,ivec2(1,1)); // 03bede2c9ac8fbb368608baf3bcb8994:2006 TextureSampleParameter2D
 float n55 = 1.5; // 03bede2c9ac8fbb368608baf3bcb8994:1579 Constant
 float n56 = pow(max((n54).r,0.0),n55); // 03bede2c9ac8fbb368608baf3bcb8994:1836 Power
 float n57 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1574 Constant
 float n58 = pow(max((n54).r,0.0),n57); // 03bede2c9ac8fbb368608baf3bcb8994:1835 Power
 float n59 = 128.0; // 03bede2c9ac8fbb368608baf3bcb8994:1578 Constant
 float n60 = (n58*n59); // 03bede2c9ac8fbb368608baf3bcb8994:1779 Multiply
 float n61 = (n56+n60); // 03bede2c9ac8fbb368608baf3bcb8994:1411 Add
 vec3 n62 = ((n1).rgb*vec3(n61)); // 03bede2c9ac8fbb368608baf3bcb8994:1781 Multiply
 vec2 n63 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1963 TextureCoordinate
 float n64 = (n63).g; // 03bede2c9ac8fbb368608baf3bcb8994:1485 ComponentMask
 float n65 = (1.0-n64); // 03bede2c9ac8fbb368608baf3bcb8994:1798 OneMinus
 float n66 = (n65*n64); // 03bede2c9ac8fbb368608baf3bcb8994:1780 Multiply
 float n67 = 5.0; // 03bede2c9ac8fbb368608baf3bcb8994:1572 Constant
 float n68 = (n66*n67); // 03bede2c9ac8fbb368608baf3bcb8994:1786 Multiply
 float n69 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1577 Constant
 float n70 = pow(max(n68,0.0),n69); // 03bede2c9ac8fbb368608baf3bcb8994:1837 Power
 vec3 n71 = (n62*vec3(n70)); // 03bede2c9ac8fbb368608baf3bcb8994:1789 Multiply
 float n72 = 0.300000011921; // 03bede2c9ac8fbb368608baf3bcb8994:1575 Constant
 float n73 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1501 Time
 float n74 = n72; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:729 FunctionInput
 float n75 = (n73/n74); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:538 Divide
 float n76 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:304 Constant
 float n77 = n76; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:728 FunctionInput
 float n78 = (n75+n77); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:35 Add
 float n79 = sin(n78*6.28318530718); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1325 Sine
 float n80 = (n79+1.0)*0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:469 ConstantBiasScale
 float n81 = n80; // 03bede2c9ac8fbb368608baf3bcb8994:1651 MaterialFunctionCall
 vec3 n82 = vec3(0.0,0.0,facing); // 03bede2c9ac8fbb368608baf3bcb8994:1430 CameraVector
 vec3 n83 = vec3(0.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1590 Constant3Vector
 float n84 = dot(n82,n83); // 03bede2c9ac8fbb368608baf3bcb8994:1619 DotProduct
 float n85 = abs(n84); // 03bede2c9ac8fbb368608baf3bcb8994:1370 Abs
 float n86 = clamp(n85,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1604 ConstantClamp
 float n87 = (n86*n86); // 03bede2c9ac8fbb368608baf3bcb8994:1787 Multiply
 float n88 = (n81*n87); // 03bede2c9ac8fbb368608baf3bcb8994:1788 Multiply
 float n89 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1913 ScalarParameter
 float n90 = fxRadialBoostDepthAlpha(n88,n89,200.0,sourceDepthUE,destinationDepthUE); // 03bede2c9ac8fbb368608baf3bcb8994:1610 DepthBiasedAlpha
 emissive=n71; opacity=n90; distortion=vec2(0.0,0.0);
}

void knifeMaterial121(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(8.0,6.0,0.300000011921,0.0); // 03bede2c9ac8fbb368608baf3bcb8994:2043 VectorParameter
 float n2 = 4.0; // 03bede2c9ac8fbb368608baf3bcb8994:1906 ScalarParameter
 float n3 = 3.0; // 03bede2c9ac8fbb368608baf3bcb8994:1907 ScalarParameter
 float n4 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1553 Constant
 float n5 = n4; // 03bede2c9ac8fbb368608baf3bcb8994:1480 ComponentMask
 float n6 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1557 Constant
 vec2 n7 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1416 TextureCoordinate
 vec2 n8 = n7; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:735 FunctionInput
 float n9 = n2; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:731 FunctionInput
 float n10 = n3; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:732 FunctionInput
 vec2 n11 = vec2(n9,n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:113 AppendVector
 vec2 n12 = (n8/n11); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:540 Divide
 float n13 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:305 Constant
 float n14 = (n9*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1125 Multiply
 float n15 = (n13/n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:539 Divide
 float n16 = n6; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:733 FunctionInput
 float n17 = (n15*n16); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1126 Multiply
 float n18 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1502 Time
 float n19 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:734 FunctionInput
 float n20 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:730 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1129 Multiply
 float n22 = (n17+n21); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:37 Add
 float n23 = (n22*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1130 Multiply
 float n24 = fract(n23); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:594 Frac
 float n25 = (n9*n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1131 Multiply
 float n26 = floor(n25); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:580 Floor
 float n27 = fract(n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:593 Frac
 float n28 = (n10*n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1128 Multiply
 float n29 = floor(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:579 Floor
 vec2 n30 = vec2(n26,n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:111 AppendVector
 float n31 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:306 Constant
 float n32 = (n31/n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:541 Divide
 float n33 = (n31/n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:542 Divide
 vec2 n34 = vec2(n32,n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:112 AppendVector
 vec2 n35 = (n30*n34); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1127 Multiply
 vec2 n36 = (n12+n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:36 Add
 vec2 n37 = n36; // 03bede2c9ac8fbb368608baf3bcb8994:1646 MaterialFunctionCall
 vec2 n38 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1958 TextureCoordinate
 vec2 n39 = (n38+FxTime*vec2(0.0,-4.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1807 Panner
 vec4 n40 = knifeSample(Sampler1,n39,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1977 TextureSample
 vec2 n41 = ((n40).rgb).rg; // 03bede2c9ac8fbb368608baf3bcb8994:1478 ComponentMask
 float n42 = 0.20000000298; // 03bede2c9ac8fbb368608baf3bcb8994:1560 Constant
 vec2 n43 = (n41*vec2(n42)); // 03bede2c9ac8fbb368608baf3bcb8994:1762 Multiply
 vec2 n44 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1959 TextureCoordinate
 float n45 = (n44).r; // 03bede2c9ac8fbb368608baf3bcb8994:1479 ComponentMask
 float n46 = (1.0-n45); // 03bede2c9ac8fbb368608baf3bcb8994:1795 OneMinus
 float n47 = (n46*n45); // 03bede2c9ac8fbb368608baf3bcb8994:1764 Multiply
 float n48 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1554 Constant
 float n49 = (n47*n48); // 03bede2c9ac8fbb368608baf3bcb8994:1765 Multiply
 vec2 n50 = (n43*vec2(n49)); // 03bede2c9ac8fbb368608baf3bcb8994:1763 Multiply
 vec2 n51 = (n37+n50); // 03bede2c9ac8fbb368608baf3bcb8994:1408 Add
 vec4 n52 = knifeSample(Sampler0,n51,true,ivec2(1,1)); // 03bede2c9ac8fbb368608baf3bcb8994:2004 TextureSampleParameter2D
 float n53 = 1.5; // 03bede2c9ac8fbb368608baf3bcb8994:1559 Constant
 float n54 = pow(max((n52).r,0.0),n53); // 03bede2c9ac8fbb368608baf3bcb8994:1831 Power
 float n55 = 8.0; // 03bede2c9ac8fbb368608baf3bcb8994:1555 Constant
 float n56 = pow(max((n52).r,0.0),n55); // 03bede2c9ac8fbb368608baf3bcb8994:1830 Power
 float n57 = 64.0; // 03bede2c9ac8fbb368608baf3bcb8994:1558 Constant
 float n58 = (n56*n57); // 03bede2c9ac8fbb368608baf3bcb8994:1760 Multiply
 float n59 = (n54+n58); // 03bede2c9ac8fbb368608baf3bcb8994:1407 Add
 vec3 n60 = ((n1).rgb*vec3(n59)); // 03bede2c9ac8fbb368608baf3bcb8994:1761 Multiply
 float n61 = 0.10000000149; // 03bede2c9ac8fbb368608baf3bcb8994:1556 Constant
 float n62 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1501 Time
 float n63 = n61; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:729 FunctionInput
 float n64 = (n62/n63); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:538 Divide
 float n65 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:304 Constant
 float n66 = n65; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:728 FunctionInput
 float n67 = (n64+n66); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:35 Add
 float n68 = sin(n67*6.28318530718); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1325 Sine
 float n69 = (n68+1.0)*0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:469 ConstantBiasScale
 float n70 = n69; // 03bede2c9ac8fbb368608baf3bcb8994:1647 MaterialFunctionCall
 vec3 n71 = vec3(0.0,0.0,facing); // 03bede2c9ac8fbb368608baf3bcb8994:1428 CameraVector
 vec3 n72 = vec3(0.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1588 Constant3Vector
 float n73 = dot(n71,n72); // 03bede2c9ac8fbb368608baf3bcb8994:1617 DotProduct
 float n74 = abs(n73); // 03bede2c9ac8fbb368608baf3bcb8994:1368 Abs
 float n75 = clamp(n74,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1602 ConstantClamp
 float n76 = (n75*n75); // 03bede2c9ac8fbb368608baf3bcb8994:1766 Multiply
 float n77 = (n70*n76); // 03bede2c9ac8fbb368608baf3bcb8994:1767 Multiply
 float n78 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1905 ScalarParameter
 float n79 = fxRadialBoostDepthAlpha(n77,n78,200.0,sourceDepthUE,destinationDepthUE); // 03bede2c9ac8fbb368608baf3bcb8994:1608 DepthBiasedAlpha
 emissive=n60; opacity=n79; distortion=vec2(0.0,0.0);
}

void knifeMaterial122(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.5,0.0,0.0,0.0);
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:144 ScalarParameter
 vec4 n2 = vec4(0.12724429369,0.315527558327,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:183 VectorParameter
 float n3 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:31 Constant
 float n4 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:145 ScalarParameter
 vec2 n5 = localUV*vec2(1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:169 TextureCoordinate
 vec4 n6 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:40 Constant4Vector
 vec2 n7 = (n6).rg; // b4f3eba9521b88bd862835ba50c51d1c:21 ComponentMask
 vec2 n8 = (n5*n7); // b4f3eba9521b88bd862835ba50c51d1c:94 Multiply
 float n9 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:29 Constant
 vec2 n10 = (n7/vec2(n9)); // b4f3eba9521b88bd862835ba50c51d1c:51 Divide
 vec2 n11 = (n8-n10); // b4f3eba9521b88bd862835ba50c51d1c:165 Subtract
 float n12 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:30 Constant
 vec2 n13 = (n11*vec2(n12)); // b4f3eba9521b88bd862835ba50c51d1c:93 Multiply
 float n14 = dot(n13,n13); // b4f3eba9521b88bd862835ba50c51d1c:56 DotProduct
 float n15 = sqrt(n14); // b4f3eba9521b88bd862835ba50c51d1c:160 SquareRoot
 float n16 = (n4/n15); // b4f3eba9521b88bd862835ba50c51d1c:50 Divide
 float n17 = (n3+n16); // b4f3eba9521b88bd862835ba50c51d1c:11 Add
 vec3 n18 = ((n2).rgb*vec3(n17)); // b4f3eba9521b88bd862835ba50c51d1c:98 Multiply
 vec3 n19 = (vec3(n1)*n18); // b4f3eba9521b88bd862835ba50c51d1c:99 Multiply
 vec4 n20 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec3 n21 = (n19*(n20).rgb); // b4f3eba9521b88bd862835ba50c51d1c:96 Multiply
 vec4 n22 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec2 n23 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1429 TextureCoordinate
 vec2 n24 = n23; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:839 FunctionInput
 float n25 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:378 Constant
 float n26 = n25; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:840 FunctionInput
 float n27 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:379 Constant
 float n28 = n27; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:841 FunctionInput
 vec2 n29 = vec2(n26,n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:128 AppendVector
 vec2 n30 = (n24+n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:73 Add
 float n31 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:380 Constant
 float n32 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:381 Constant
 float n33 = n32; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:838 FunctionInput
 float n34 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:382 Constant
 float n35 = n34; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:842 FunctionInput
 float n36 = knifeSphere(n30,vec2(n31),n33,n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1345 SphereMask
 float n37 = n36; // b4f3eba9521b88bd862835ba50c51d1c:64 MaterialFunctionCall
 float n38 = (n37*n37); // b4f3eba9521b88bd862835ba50c51d1c:95 Multiply
 float n39 = (n38*n38); // b4f3eba9521b88bd862835ba50c51d1c:100 Multiply
 float n40 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:28 Constant
 float n41 = n40; // b4f3eba9521b88bd862835ba50c51d1c:163 StaticSwitchParameter
 float n42 = (n39*n41); // b4f3eba9521b88bd862835ba50c51d1c:91 Multiply
 float n43 = ((n22).a*n42); // b4f3eba9521b88bd862835ba50c51d1c:97 Multiply
 float n44 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:146 ScalarParameter
 float n45 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n46 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n47 = (n45-n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n48 = n44; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n49 = (n47*n48); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n50 = clamp(n49,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n51 = n50; // b4f3eba9521b88bd862835ba50c51d1c:66 MaterialFunctionCall
 float n52 = (n43*n51); // b4f3eba9521b88bd862835ba50c51d1c:92 Multiply
 emissive=n21; opacity=n52; distortion=vec2(0.0,0.0);
}

void knifeMaterial123(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.457372?sourceHermite(-1.0,-0.342575,0.04447027956,0.578984013196,clamp((age-(0.0))/0.457372,0.0,1.0)):(age<1.216667?sourceHermite(-0.342575,1.010526,0.961186225435,2.39776629107,clamp((age-(0.457372))/0.759295,0.0,1.0)):1.010526)),(age<1.0?mix(1.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),(age<1.0?sourceHermite(-1.0,1.5,0.203591,4.845595,clamp((age-(0.0))/1.0,0.0,1.0)):1.5),mix(0.0,1.0,particleSeed));
 vec4 n1 = vec4(0.5,1.0,10.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec4 n2 = vec4(0.5,1.0,10.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec3 n3 = ((n1).rgb*vec3((n2).a)); // 773e7506951acd62647d6f820ec41a5a:474 Multiply
 vec2 n4 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:742 TextureCoordinate
 float n5 = 0.0; // 773e7506951acd62647d6f820ec41a5a:300 Constant
 vec4 n6 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n7 = vec2(n5,(n6).b); // 773e7506951acd62647d6f820ec41a5a:220 AppendVector
 vec2 n8 = (n4+n7); // 773e7506951acd62647d6f820ec41a5a:182 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:772 TextureSample
 float n10 = 6.0; // 773e7506951acd62647d6f820ec41a5a:637 ScalarParameter
 float n11 = pow(max((n9).r,0.0),n10); // 773e7506951acd62647d6f820ec41a5a:609 Power
 float n12 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:298 Constant
 float n13 = ((n9).r*n12); // 773e7506951acd62647d6f820ec41a5a:457 Multiply
 float n14 = (n11+n13); // 773e7506951acd62647d6f820ec41a5a:184 Add
 vec2 n15 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:744 TextureCoordinate
 float n16 = (n15).g; // 773e7506951acd62647d6f820ec41a5a:280 ComponentMask
 float n17 = (1.0-n16); // 773e7506951acd62647d6f820ec41a5a:590 OneMinus
 float n18 = 3.0; // 773e7506951acd62647d6f820ec41a5a:305 Constant
 float n19 = pow(max(n17,0.0),n18); // 773e7506951acd62647d6f820ec41a5a:606 Power
 float n20 = 80.0; // 773e7506951acd62647d6f820ec41a5a:293 Constant
 float n21 = (n19*n20); // 773e7506951acd62647d6f820ec41a5a:469 Multiply
 float n22 = clamp(n21,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:388 ConstantClamp
 float n23 = (n14*n22); // 773e7506951acd62647d6f820ec41a5a:454 Multiply
 float n24 = clamp(n23,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:386 ConstantClamp
 vec3 n25 = (n3*vec3(n24)); // 773e7506951acd62647d6f820ec41a5a:473 Multiply
 vec4 n26 = vec4(10.0,3.0,0.20000000298,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec4 n27 = vec4(10.0,3.0,0.20000000298,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec3 n28 = ((n26).rgb*vec3((n27).a)); // 773e7506951acd62647d6f820ec41a5a:463 Multiply
 vec2 n29 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:745 TextureCoordinate
 vec4 n30 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n31 = vec2((n30).a,(n30).a); // 773e7506951acd62647d6f820ec41a5a:222 AppendVector
 vec2 n32 = (n29+n31); // 773e7506951acd62647d6f820ec41a5a:186 Add
 vec2 n33 = (n32+0.0*vec2(0.0,0.20000000298)); // 773e7506951acd62647d6f820ec41a5a:600 Panner
 vec4 n34 = knifeSample(Sampler2,n33,true,ivec2(0,0)); // 773e7506951acd62647d6f820ec41a5a:771 TextureSample
 float n35 = 0.5; // 773e7506951acd62647d6f820ec41a5a:304 Constant
 float n36 = ((n34).r*n35); // 773e7506951acd62647d6f820ec41a5a:475 Multiply
 vec2 n37 = localUV*vec2(1.20000004768,1.0); // 773e7506951acd62647d6f820ec41a5a:746 TextureCoordinate
 float n38 = 1.0; // 773e7506951acd62647d6f820ec41a5a:636 ScalarParameter
 vec2 n39 = (n37*vec2(n38)); // 773e7506951acd62647d6f820ec41a5a:468 Multiply
 float n40 = (n39).g; // 773e7506951acd62647d6f820ec41a5a:278 ComponentMask
 float n41 = FxTime; // 773e7506951acd62647d6f820ec41a5a:805 Time
 float n42 = (n40+n41); // 773e7506951acd62647d6f820ec41a5a:179 Add
 float n43 = 1.0; // 773e7506951acd62647d6f820ec41a5a:635 ScalarParameter
 vec2 n44 = (vec2(n43)*n37); // 773e7506951acd62647d6f820ec41a5a:467 Multiply
 float n45 = (n44).r; // 773e7506951acd62647d6f820ec41a5a:277 ComponentMask
 float n46 = (n16*n17); // 773e7506951acd62647d6f820ec41a5a:460 Multiply
 float n47 = 4.0; // 773e7506951acd62647d6f820ec41a5a:294 Constant
 float n48 = (n46*n47); // 773e7506951acd62647d6f820ec41a5a:461 Multiply
 float n49 = 1.0; // 773e7506951acd62647d6f820ec41a5a:295 Constant
 float n50 = pow(max(n48,0.0),n49); // 773e7506951acd62647d6f820ec41a5a:608 Power
 float n51 = FxTime; // 773e7506951acd62647d6f820ec41a5a:804 Time
 float n52 = -0.5; // 773e7506951acd62647d6f820ec41a5a:633 ScalarParameter
 float n53 = (n51*n52); // 773e7506951acd62647d6f820ec41a5a:465 Multiply
 float n54 = (n16+n53); // 773e7506951acd62647d6f820ec41a5a:185 Add
 float n55 = 4.0; // 773e7506951acd62647d6f820ec41a5a:638 ScalarParameter
 float n56 = (n54*n55); // 773e7506951acd62647d6f820ec41a5a:464 Multiply
 float n57 = sin(n56*6.28318530718); // 773e7506951acd62647d6f820ec41a5a:709 Sine
 float n58 = 0.0799999982119; // 773e7506951acd62647d6f820ec41a5a:634 ScalarParameter
 float n59 = (n57*n58); // 773e7506951acd62647d6f820ec41a5a:466 Multiply
 float n60 = (n50*n59); // 773e7506951acd62647d6f820ec41a5a:462 Multiply
 float n61 = (n45+n60); // 773e7506951acd62647d6f820ec41a5a:187 Add
 vec2 n62 = vec2(n42,n61); // 773e7506951acd62647d6f820ec41a5a:223 AppendVector
 float n63 = 6.28318309784; // 773e7506951acd62647d6f820ec41a5a:296 Constant
 vec2 n64 = fxRadialBoostRotateUV(n62,vec2(0.5,0.5),n63*0.25); // 773e7506951acd62647d6f820ec41a5a:631 Rotator
 vec2 n65 = (vec2(n36)+n64); // 773e7506951acd62647d6f820ec41a5a:180 Add
 vec4 n66 = knifeSample(Sampler3,vec2(0.0),false,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:769 TextureSample
 vec2 n67 = ((n66).rgb).rg; // 773e7506951acd62647d6f820ec41a5a:279 ComponentMask
 float n68 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:297 Constant
 vec2 n69 = mix(n65,n67,vec2(n68)); // 773e7506951acd62647d6f820ec41a5a:422 LinearInterpolate
 vec4 n70 = knifeSample(Sampler1,n69,true,ivec2(1,0)); // 773e7506951acd62647d6f820ec41a5a:770 TextureSample
 float n71 = 1.0; // 773e7506951acd62647d6f820ec41a5a:301 Constant
 float n72 = ((n70).r*n71); // 773e7506951acd62647d6f820ec41a5a:458 Multiply
 float n73 = (n15).r; // 773e7506951acd62647d6f820ec41a5a:276 ComponentMask
 float n74 = (1.0-n73); // 773e7506951acd62647d6f820ec41a5a:589 OneMinus
 float n75 = (n73*n74); // 773e7506951acd62647d6f820ec41a5a:479 Multiply
 float n76 = 2.0; // 773e7506951acd62647d6f820ec41a5a:306 Constant
 float n77 = pow(max(n75,0.0),n76); // 773e7506951acd62647d6f820ec41a5a:607 Power
 float n78 = 6.0; // 773e7506951acd62647d6f820ec41a5a:307 Constant
 float n79 = (n77*n78); // 773e7506951acd62647d6f820ec41a5a:478 Multiply
 float n80 = (n19*n79); // 773e7506951acd62647d6f820ec41a5a:471 Multiply
 float n81 = 5.0; // 773e7506951acd62647d6f820ec41a5a:302 Constant
 float n82 = (n80*n81); // 773e7506951acd62647d6f820ec41a5a:456 Multiply
 float n83 = clamp(n82,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:385 ConstantClamp
 float n84 = (n72*n83); // 773e7506951acd62647d6f820ec41a5a:459 Multiply
 vec2 n85 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:743 TextureCoordinate
 float n86 = 0.0; // 773e7506951acd62647d6f820ec41a5a:303 Constant
 vec4 n87 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n88 = vec2(n86,(n87).r); // 773e7506951acd62647d6f820ec41a5a:221 AppendVector
 vec2 n89 = (n85+n88); // 773e7506951acd62647d6f820ec41a5a:183 Add
 vec4 n90 = knifeSample(Sampler4,n89,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:768 TextureSample
 float n91 = (n84*(n90).g); // 773e7506951acd62647d6f820ec41a5a:472 Multiply
 float n92 = clamp(n91,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:387 ConstantClamp
 vec3 n93 = (n28*vec3(n92)); // 773e7506951acd62647d6f820ec41a5a:455 Multiply
 vec3 n94 = (n25+n93); // 773e7506951acd62647d6f820ec41a5a:181 Add
 vec4 n95 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 vec3 n96 = (n94*(n95).rgb); // 773e7506951acd62647d6f820ec41a5a:477 Multiply
 vec4 n97 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 float n98 = 0.899999976158; // 773e7506951acd62647d6f820ec41a5a:299 Constant
 vec3 n99 = vec3(0.0,0.0,facing); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:141 CameraVector
 vec3 n100 = vec3(0.0,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:451 Constant3Vector
 vec3 n101 = n100; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:716 FunctionInput
 float n102 = dot(n99,n101); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:572 DotProduct
 float n103 = abs(n102); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:2 Abs
 float n104 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:717 FunctionInput
 float n105 = pow(max(n103,0.0),n104); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1301 Power
 float n106 = n105; // 773e7506951acd62647d6f820ec41a5a:437 MaterialFunctionCall
 float n107 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n108 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n109 = (n107-n108); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n110 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n111 = (n109*n110); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n112 = clamp(n111,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n113 = n112; // 773e7506951acd62647d6f820ec41a5a:438 MaterialFunctionCall
 float n114 = (n106*n113); // 773e7506951acd62647d6f820ec41a5a:476 Multiply
 float n115 = ((n97).a*n114); // 773e7506951acd62647d6f820ec41a5a:470 Multiply
 emissive=n96; opacity=n115; distortion=vec2(0.0,0.0);
}

void knifeMaterial124(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.457372?sourceHermite(-1.0,-0.342575,0.04447027956,0.578984013196,clamp((age-(0.0))/0.457372,0.0,1.0)):(age<1.216667?sourceHermite(-0.342575,1.010526,0.961186225435,2.39776629107,clamp((age-(0.457372))/0.759295,0.0,1.0)):1.010526)),(age<1.0?mix(1.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),(age<1.0?sourceHermite(-1.0,1.5,0.203591,4.845595,clamp((age-(0.0))/1.0,0.0,1.0)):1.5),mix(0.0,1.0,particleSeed));
 vec4 n1 = vec4(10.0,1.0,2.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec4 n2 = vec4(10.0,1.0,2.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec3 n3 = ((n1).rgb*vec3((n2).a)); // 773e7506951acd62647d6f820ec41a5a:474 Multiply
 vec2 n4 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:742 TextureCoordinate
 float n5 = 0.0; // 773e7506951acd62647d6f820ec41a5a:300 Constant
 vec4 n6 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n7 = vec2(n5,(n6).b); // 773e7506951acd62647d6f820ec41a5a:220 AppendVector
 vec2 n8 = (n4+n7); // 773e7506951acd62647d6f820ec41a5a:182 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:772 TextureSample
 float n10 = 6.0; // 773e7506951acd62647d6f820ec41a5a:637 ScalarParameter
 float n11 = pow(max((n9).r,0.0),n10); // 773e7506951acd62647d6f820ec41a5a:609 Power
 float n12 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:298 Constant
 float n13 = ((n9).r*n12); // 773e7506951acd62647d6f820ec41a5a:457 Multiply
 float n14 = (n11+n13); // 773e7506951acd62647d6f820ec41a5a:184 Add
 vec2 n15 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:744 TextureCoordinate
 float n16 = (n15).g; // 773e7506951acd62647d6f820ec41a5a:280 ComponentMask
 float n17 = (1.0-n16); // 773e7506951acd62647d6f820ec41a5a:590 OneMinus
 float n18 = 3.0; // 773e7506951acd62647d6f820ec41a5a:305 Constant
 float n19 = pow(max(n17,0.0),n18); // 773e7506951acd62647d6f820ec41a5a:606 Power
 float n20 = 80.0; // 773e7506951acd62647d6f820ec41a5a:293 Constant
 float n21 = (n19*n20); // 773e7506951acd62647d6f820ec41a5a:469 Multiply
 float n22 = clamp(n21,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:388 ConstantClamp
 float n23 = (n14*n22); // 773e7506951acd62647d6f820ec41a5a:454 Multiply
 float n24 = clamp(n23,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:386 ConstantClamp
 vec3 n25 = (n3*vec3(n24)); // 773e7506951acd62647d6f820ec41a5a:473 Multiply
 vec4 n26 = vec4(1.5,0.0500000007451,1.20000004768,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec4 n27 = vec4(1.5,0.0500000007451,1.20000004768,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec3 n28 = ((n26).rgb*vec3((n27).a)); // 773e7506951acd62647d6f820ec41a5a:463 Multiply
 vec2 n29 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:745 TextureCoordinate
 vec4 n30 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n31 = vec2((n30).a,(n30).a); // 773e7506951acd62647d6f820ec41a5a:222 AppendVector
 vec2 n32 = (n29+n31); // 773e7506951acd62647d6f820ec41a5a:186 Add
 vec2 n33 = (n32+0.0*vec2(0.0,0.20000000298)); // 773e7506951acd62647d6f820ec41a5a:600 Panner
 vec4 n34 = knifeSample(Sampler2,n33,true,ivec2(0,0)); // 773e7506951acd62647d6f820ec41a5a:771 TextureSample
 float n35 = 0.5; // 773e7506951acd62647d6f820ec41a5a:304 Constant
 float n36 = ((n34).r*n35); // 773e7506951acd62647d6f820ec41a5a:475 Multiply
 vec2 n37 = localUV*vec2(1.20000004768,1.0); // 773e7506951acd62647d6f820ec41a5a:746 TextureCoordinate
 float n38 = 1.0; // 773e7506951acd62647d6f820ec41a5a:636 ScalarParameter
 vec2 n39 = (n37*vec2(n38)); // 773e7506951acd62647d6f820ec41a5a:468 Multiply
 float n40 = (n39).g; // 773e7506951acd62647d6f820ec41a5a:278 ComponentMask
 float n41 = FxTime; // 773e7506951acd62647d6f820ec41a5a:805 Time
 float n42 = (n40+n41); // 773e7506951acd62647d6f820ec41a5a:179 Add
 float n43 = 1.0; // 773e7506951acd62647d6f820ec41a5a:635 ScalarParameter
 vec2 n44 = (vec2(n43)*n37); // 773e7506951acd62647d6f820ec41a5a:467 Multiply
 float n45 = (n44).r; // 773e7506951acd62647d6f820ec41a5a:277 ComponentMask
 float n46 = (n16*n17); // 773e7506951acd62647d6f820ec41a5a:460 Multiply
 float n47 = 4.0; // 773e7506951acd62647d6f820ec41a5a:294 Constant
 float n48 = (n46*n47); // 773e7506951acd62647d6f820ec41a5a:461 Multiply
 float n49 = 1.0; // 773e7506951acd62647d6f820ec41a5a:295 Constant
 float n50 = pow(max(n48,0.0),n49); // 773e7506951acd62647d6f820ec41a5a:608 Power
 float n51 = FxTime; // 773e7506951acd62647d6f820ec41a5a:804 Time
 float n52 = -0.5; // 773e7506951acd62647d6f820ec41a5a:633 ScalarParameter
 float n53 = (n51*n52); // 773e7506951acd62647d6f820ec41a5a:465 Multiply
 float n54 = (n16+n53); // 773e7506951acd62647d6f820ec41a5a:185 Add
 float n55 = 4.0; // 773e7506951acd62647d6f820ec41a5a:638 ScalarParameter
 float n56 = (n54*n55); // 773e7506951acd62647d6f820ec41a5a:464 Multiply
 float n57 = sin(n56*6.28318530718); // 773e7506951acd62647d6f820ec41a5a:709 Sine
 float n58 = 0.0799999982119; // 773e7506951acd62647d6f820ec41a5a:634 ScalarParameter
 float n59 = (n57*n58); // 773e7506951acd62647d6f820ec41a5a:466 Multiply
 float n60 = (n50*n59); // 773e7506951acd62647d6f820ec41a5a:462 Multiply
 float n61 = (n45+n60); // 773e7506951acd62647d6f820ec41a5a:187 Add
 vec2 n62 = vec2(n42,n61); // 773e7506951acd62647d6f820ec41a5a:223 AppendVector
 float n63 = 6.28318309784; // 773e7506951acd62647d6f820ec41a5a:296 Constant
 vec2 n64 = fxRadialBoostRotateUV(n62,vec2(0.5,0.5),n63*0.25); // 773e7506951acd62647d6f820ec41a5a:631 Rotator
 vec2 n65 = (vec2(n36)+n64); // 773e7506951acd62647d6f820ec41a5a:180 Add
 vec4 n66 = knifeSample(Sampler3,vec2(0.0),false,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:769 TextureSample
 vec2 n67 = ((n66).rgb).rg; // 773e7506951acd62647d6f820ec41a5a:279 ComponentMask
 float n68 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:297 Constant
 vec2 n69 = mix(n65,n67,vec2(n68)); // 773e7506951acd62647d6f820ec41a5a:422 LinearInterpolate
 vec4 n70 = knifeSample(Sampler1,n69,true,ivec2(1,0)); // 773e7506951acd62647d6f820ec41a5a:770 TextureSample
 float n71 = 1.0; // 773e7506951acd62647d6f820ec41a5a:301 Constant
 float n72 = ((n70).r*n71); // 773e7506951acd62647d6f820ec41a5a:458 Multiply
 float n73 = (n15).r; // 773e7506951acd62647d6f820ec41a5a:276 ComponentMask
 float n74 = (1.0-n73); // 773e7506951acd62647d6f820ec41a5a:589 OneMinus
 float n75 = (n73*n74); // 773e7506951acd62647d6f820ec41a5a:479 Multiply
 float n76 = 2.0; // 773e7506951acd62647d6f820ec41a5a:306 Constant
 float n77 = pow(max(n75,0.0),n76); // 773e7506951acd62647d6f820ec41a5a:607 Power
 float n78 = 6.0; // 773e7506951acd62647d6f820ec41a5a:307 Constant
 float n79 = (n77*n78); // 773e7506951acd62647d6f820ec41a5a:478 Multiply
 float n80 = (n19*n79); // 773e7506951acd62647d6f820ec41a5a:471 Multiply
 float n81 = 5.0; // 773e7506951acd62647d6f820ec41a5a:302 Constant
 float n82 = (n80*n81); // 773e7506951acd62647d6f820ec41a5a:456 Multiply
 float n83 = clamp(n82,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:385 ConstantClamp
 float n84 = (n72*n83); // 773e7506951acd62647d6f820ec41a5a:459 Multiply
 vec2 n85 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:743 TextureCoordinate
 float n86 = 0.0; // 773e7506951acd62647d6f820ec41a5a:303 Constant
 vec4 n87 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n88 = vec2(n86,(n87).r); // 773e7506951acd62647d6f820ec41a5a:221 AppendVector
 vec2 n89 = (n85+n88); // 773e7506951acd62647d6f820ec41a5a:183 Add
 vec4 n90 = knifeSample(Sampler4,n89,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:768 TextureSample
 float n91 = (n84*(n90).g); // 773e7506951acd62647d6f820ec41a5a:472 Multiply
 float n92 = clamp(n91,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:387 ConstantClamp
 vec3 n93 = (n28*vec3(n92)); // 773e7506951acd62647d6f820ec41a5a:455 Multiply
 vec3 n94 = (n25+n93); // 773e7506951acd62647d6f820ec41a5a:181 Add
 vec4 n95 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 vec3 n96 = (n94*(n95).rgb); // 773e7506951acd62647d6f820ec41a5a:477 Multiply
 vec4 n97 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 float n98 = 0.899999976158; // 773e7506951acd62647d6f820ec41a5a:299 Constant
 vec3 n99 = vec3(0.0,0.0,facing); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:141 CameraVector
 vec3 n100 = vec3(0.0,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:451 Constant3Vector
 vec3 n101 = n100; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:716 FunctionInput
 float n102 = dot(n99,n101); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:572 DotProduct
 float n103 = abs(n102); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:2 Abs
 float n104 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:717 FunctionInput
 float n105 = pow(max(n103,0.0),n104); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1301 Power
 float n106 = n105; // 773e7506951acd62647d6f820ec41a5a:437 MaterialFunctionCall
 float n107 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n108 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n109 = (n107-n108); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n110 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n111 = (n109*n110); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n112 = clamp(n111,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n113 = n112; // 773e7506951acd62647d6f820ec41a5a:438 MaterialFunctionCall
 float n114 = (n106*n113); // 773e7506951acd62647d6f820ec41a5a:476 Multiply
 float n115 = ((n97).a*n114); // 773e7506951acd62647d6f820ec41a5a:470 Multiply
 emissive=n96; opacity=n115; distortion=vec2(0.0,0.0);
}

void knifeMaterial125(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.457372?sourceHermite(-1.0,-0.342575,0.04447027956,0.578984013196,clamp((age-(0.0))/0.457372,0.0,1.0)):(age<1.216667?sourceHermite(-0.342575,1.010526,0.961186225435,2.39776629107,clamp((age-(0.457372))/0.759295,0.0,1.0)):1.010526)),(age<1.0?mix(1.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),(age<1.0?sourceHermite(-1.0,1.5,0.203591,4.845595,clamp((age-(0.0))/1.0,0.0,1.0)):1.5),mix(0.0,1.0,particleSeed));
 vec4 n1 = vec4(1.0,2.0,10.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec4 n2 = vec4(1.0,2.0,10.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec3 n3 = ((n1).rgb*vec3((n2).a)); // 773e7506951acd62647d6f820ec41a5a:474 Multiply
 vec2 n4 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:742 TextureCoordinate
 float n5 = 0.0; // 773e7506951acd62647d6f820ec41a5a:300 Constant
 vec4 n6 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n7 = vec2(n5,(n6).b); // 773e7506951acd62647d6f820ec41a5a:220 AppendVector
 vec2 n8 = (n4+n7); // 773e7506951acd62647d6f820ec41a5a:182 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:772 TextureSample
 float n10 = 6.0; // 773e7506951acd62647d6f820ec41a5a:637 ScalarParameter
 float n11 = pow(max((n9).r,0.0),n10); // 773e7506951acd62647d6f820ec41a5a:609 Power
 float n12 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:298 Constant
 float n13 = ((n9).r*n12); // 773e7506951acd62647d6f820ec41a5a:457 Multiply
 float n14 = (n11+n13); // 773e7506951acd62647d6f820ec41a5a:184 Add
 vec2 n15 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:744 TextureCoordinate
 float n16 = (n15).g; // 773e7506951acd62647d6f820ec41a5a:280 ComponentMask
 float n17 = (1.0-n16); // 773e7506951acd62647d6f820ec41a5a:590 OneMinus
 float n18 = 3.0; // 773e7506951acd62647d6f820ec41a5a:305 Constant
 float n19 = pow(max(n17,0.0),n18); // 773e7506951acd62647d6f820ec41a5a:606 Power
 float n20 = 80.0; // 773e7506951acd62647d6f820ec41a5a:293 Constant
 float n21 = (n19*n20); // 773e7506951acd62647d6f820ec41a5a:469 Multiply
 float n22 = clamp(n21,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:388 ConstantClamp
 float n23 = (n14*n22); // 773e7506951acd62647d6f820ec41a5a:454 Multiply
 float n24 = clamp(n23,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:386 ConstantClamp
 vec3 n25 = (n3*vec3(n24)); // 773e7506951acd62647d6f820ec41a5a:473 Multiply
 vec4 n26 = vec4(0.0,0.62032532692,1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec4 n27 = vec4(0.0,0.62032532692,1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec3 n28 = ((n26).rgb*vec3((n27).a)); // 773e7506951acd62647d6f820ec41a5a:463 Multiply
 vec2 n29 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:745 TextureCoordinate
 vec4 n30 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n31 = vec2((n30).a,(n30).a); // 773e7506951acd62647d6f820ec41a5a:222 AppendVector
 vec2 n32 = (n29+n31); // 773e7506951acd62647d6f820ec41a5a:186 Add
 vec2 n33 = (n32+0.0*vec2(0.0,0.20000000298)); // 773e7506951acd62647d6f820ec41a5a:600 Panner
 vec4 n34 = knifeSample(Sampler2,n33,true,ivec2(0,0)); // 773e7506951acd62647d6f820ec41a5a:771 TextureSample
 float n35 = 0.5; // 773e7506951acd62647d6f820ec41a5a:304 Constant
 float n36 = ((n34).r*n35); // 773e7506951acd62647d6f820ec41a5a:475 Multiply
 vec2 n37 = localUV*vec2(1.20000004768,1.0); // 773e7506951acd62647d6f820ec41a5a:746 TextureCoordinate
 float n38 = 1.0; // 773e7506951acd62647d6f820ec41a5a:636 ScalarParameter
 vec2 n39 = (n37*vec2(n38)); // 773e7506951acd62647d6f820ec41a5a:468 Multiply
 float n40 = (n39).g; // 773e7506951acd62647d6f820ec41a5a:278 ComponentMask
 float n41 = FxTime; // 773e7506951acd62647d6f820ec41a5a:805 Time
 float n42 = (n40+n41); // 773e7506951acd62647d6f820ec41a5a:179 Add
 float n43 = 1.0; // 773e7506951acd62647d6f820ec41a5a:635 ScalarParameter
 vec2 n44 = (vec2(n43)*n37); // 773e7506951acd62647d6f820ec41a5a:467 Multiply
 float n45 = (n44).r; // 773e7506951acd62647d6f820ec41a5a:277 ComponentMask
 float n46 = (n16*n17); // 773e7506951acd62647d6f820ec41a5a:460 Multiply
 float n47 = 4.0; // 773e7506951acd62647d6f820ec41a5a:294 Constant
 float n48 = (n46*n47); // 773e7506951acd62647d6f820ec41a5a:461 Multiply
 float n49 = 1.0; // 773e7506951acd62647d6f820ec41a5a:295 Constant
 float n50 = pow(max(n48,0.0),n49); // 773e7506951acd62647d6f820ec41a5a:608 Power
 float n51 = FxTime; // 773e7506951acd62647d6f820ec41a5a:804 Time
 float n52 = -0.5; // 773e7506951acd62647d6f820ec41a5a:633 ScalarParameter
 float n53 = (n51*n52); // 773e7506951acd62647d6f820ec41a5a:465 Multiply
 float n54 = (n16+n53); // 773e7506951acd62647d6f820ec41a5a:185 Add
 float n55 = 4.0; // 773e7506951acd62647d6f820ec41a5a:638 ScalarParameter
 float n56 = (n54*n55); // 773e7506951acd62647d6f820ec41a5a:464 Multiply
 float n57 = sin(n56*6.28318530718); // 773e7506951acd62647d6f820ec41a5a:709 Sine
 float n58 = 0.0799999982119; // 773e7506951acd62647d6f820ec41a5a:634 ScalarParameter
 float n59 = (n57*n58); // 773e7506951acd62647d6f820ec41a5a:466 Multiply
 float n60 = (n50*n59); // 773e7506951acd62647d6f820ec41a5a:462 Multiply
 float n61 = (n45+n60); // 773e7506951acd62647d6f820ec41a5a:187 Add
 vec2 n62 = vec2(n42,n61); // 773e7506951acd62647d6f820ec41a5a:223 AppendVector
 float n63 = 6.28318309784; // 773e7506951acd62647d6f820ec41a5a:296 Constant
 vec2 n64 = fxRadialBoostRotateUV(n62,vec2(0.5,0.5),n63*0.25); // 773e7506951acd62647d6f820ec41a5a:631 Rotator
 vec2 n65 = (vec2(n36)+n64); // 773e7506951acd62647d6f820ec41a5a:180 Add
 vec4 n66 = knifeSample(Sampler3,vec2(0.0),false,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:769 TextureSample
 vec2 n67 = ((n66).rgb).rg; // 773e7506951acd62647d6f820ec41a5a:279 ComponentMask
 float n68 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:297 Constant
 vec2 n69 = mix(n65,n67,vec2(n68)); // 773e7506951acd62647d6f820ec41a5a:422 LinearInterpolate
 vec4 n70 = knifeSample(Sampler1,n69,true,ivec2(1,0)); // 773e7506951acd62647d6f820ec41a5a:770 TextureSample
 float n71 = 1.0; // 773e7506951acd62647d6f820ec41a5a:301 Constant
 float n72 = ((n70).r*n71); // 773e7506951acd62647d6f820ec41a5a:458 Multiply
 float n73 = (n15).r; // 773e7506951acd62647d6f820ec41a5a:276 ComponentMask
 float n74 = (1.0-n73); // 773e7506951acd62647d6f820ec41a5a:589 OneMinus
 float n75 = (n73*n74); // 773e7506951acd62647d6f820ec41a5a:479 Multiply
 float n76 = 2.0; // 773e7506951acd62647d6f820ec41a5a:306 Constant
 float n77 = pow(max(n75,0.0),n76); // 773e7506951acd62647d6f820ec41a5a:607 Power
 float n78 = 6.0; // 773e7506951acd62647d6f820ec41a5a:307 Constant
 float n79 = (n77*n78); // 773e7506951acd62647d6f820ec41a5a:478 Multiply
 float n80 = (n19*n79); // 773e7506951acd62647d6f820ec41a5a:471 Multiply
 float n81 = 5.0; // 773e7506951acd62647d6f820ec41a5a:302 Constant
 float n82 = (n80*n81); // 773e7506951acd62647d6f820ec41a5a:456 Multiply
 float n83 = clamp(n82,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:385 ConstantClamp
 float n84 = (n72*n83); // 773e7506951acd62647d6f820ec41a5a:459 Multiply
 vec2 n85 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:743 TextureCoordinate
 float n86 = 0.0; // 773e7506951acd62647d6f820ec41a5a:303 Constant
 vec4 n87 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n88 = vec2(n86,(n87).r); // 773e7506951acd62647d6f820ec41a5a:221 AppendVector
 vec2 n89 = (n85+n88); // 773e7506951acd62647d6f820ec41a5a:183 Add
 vec4 n90 = knifeSample(Sampler4,n89,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:768 TextureSample
 float n91 = (n84*(n90).g); // 773e7506951acd62647d6f820ec41a5a:472 Multiply
 float n92 = clamp(n91,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:387 ConstantClamp
 vec3 n93 = (n28*vec3(n92)); // 773e7506951acd62647d6f820ec41a5a:455 Multiply
 vec3 n94 = (n25+n93); // 773e7506951acd62647d6f820ec41a5a:181 Add
 vec4 n95 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 vec3 n96 = (n94*(n95).rgb); // 773e7506951acd62647d6f820ec41a5a:477 Multiply
 vec4 n97 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 float n98 = 0.899999976158; // 773e7506951acd62647d6f820ec41a5a:299 Constant
 vec3 n99 = vec3(0.0,0.0,facing); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:141 CameraVector
 vec3 n100 = vec3(0.0,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:451 Constant3Vector
 vec3 n101 = n100; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:716 FunctionInput
 float n102 = dot(n99,n101); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:572 DotProduct
 float n103 = abs(n102); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:2 Abs
 float n104 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:717 FunctionInput
 float n105 = pow(max(n103,0.0),n104); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1301 Power
 float n106 = n105; // 773e7506951acd62647d6f820ec41a5a:437 MaterialFunctionCall
 float n107 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n108 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n109 = (n107-n108); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n110 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n111 = (n109*n110); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n112 = clamp(n111,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n113 = n112; // 773e7506951acd62647d6f820ec41a5a:438 MaterialFunctionCall
 float n114 = (n106*n113); // 773e7506951acd62647d6f820ec41a5a:476 Multiply
 float n115 = ((n97).a*n114); // 773e7506951acd62647d6f820ec41a5a:470 Multiply
 emissive=n96; opacity=n115; distortion=vec2(0.0,0.0);
}

void knifeMaterial126(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.457372?sourceHermite(-1.0,-0.342575,0.04447027956,0.578984013196,clamp((age-(0.0))/0.457372,0.0,1.0)):(age<1.216667?sourceHermite(-0.342575,1.010526,0.961186225435,2.39776629107,clamp((age-(0.457372))/0.759295,0.0,1.0)):1.010526)),(age<1.0?mix(1.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),(age<1.0?sourceHermite(-1.0,1.5,0.203591,4.845595,clamp((age-(0.0))/1.0,0.0,1.0)):1.5),mix(0.0,1.0,particleSeed));
 vec4 n1 = vec4(1.0,10.0,2.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec4 n2 = vec4(1.0,10.0,2.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec3 n3 = ((n1).rgb*vec3((n2).a)); // 773e7506951acd62647d6f820ec41a5a:474 Multiply
 vec2 n4 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:742 TextureCoordinate
 float n5 = 0.0; // 773e7506951acd62647d6f820ec41a5a:300 Constant
 vec4 n6 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n7 = vec2(n5,(n6).b); // 773e7506951acd62647d6f820ec41a5a:220 AppendVector
 vec2 n8 = (n4+n7); // 773e7506951acd62647d6f820ec41a5a:182 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:772 TextureSample
 float n10 = 6.0; // 773e7506951acd62647d6f820ec41a5a:637 ScalarParameter
 float n11 = pow(max((n9).r,0.0),n10); // 773e7506951acd62647d6f820ec41a5a:609 Power
 float n12 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:298 Constant
 float n13 = ((n9).r*n12); // 773e7506951acd62647d6f820ec41a5a:457 Multiply
 float n14 = (n11+n13); // 773e7506951acd62647d6f820ec41a5a:184 Add
 vec2 n15 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:744 TextureCoordinate
 float n16 = (n15).g; // 773e7506951acd62647d6f820ec41a5a:280 ComponentMask
 float n17 = (1.0-n16); // 773e7506951acd62647d6f820ec41a5a:590 OneMinus
 float n18 = 3.0; // 773e7506951acd62647d6f820ec41a5a:305 Constant
 float n19 = pow(max(n17,0.0),n18); // 773e7506951acd62647d6f820ec41a5a:606 Power
 float n20 = 80.0; // 773e7506951acd62647d6f820ec41a5a:293 Constant
 float n21 = (n19*n20); // 773e7506951acd62647d6f820ec41a5a:469 Multiply
 float n22 = clamp(n21,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:388 ConstantClamp
 float n23 = (n14*n22); // 773e7506951acd62647d6f820ec41a5a:454 Multiply
 float n24 = clamp(n23,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:386 ConstantClamp
 vec3 n25 = (n3*vec3(n24)); // 773e7506951acd62647d6f820ec41a5a:473 Multiply
 vec4 n26 = vec4(0.0,1.0,0.104285478592,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec4 n27 = vec4(0.0,1.0,0.104285478592,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec3 n28 = ((n26).rgb*vec3((n27).a)); // 773e7506951acd62647d6f820ec41a5a:463 Multiply
 vec2 n29 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:745 TextureCoordinate
 vec4 n30 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n31 = vec2((n30).a,(n30).a); // 773e7506951acd62647d6f820ec41a5a:222 AppendVector
 vec2 n32 = (n29+n31); // 773e7506951acd62647d6f820ec41a5a:186 Add
 vec2 n33 = (n32+0.0*vec2(0.0,0.20000000298)); // 773e7506951acd62647d6f820ec41a5a:600 Panner
 vec4 n34 = knifeSample(Sampler2,n33,true,ivec2(0,0)); // 773e7506951acd62647d6f820ec41a5a:771 TextureSample
 float n35 = 0.5; // 773e7506951acd62647d6f820ec41a5a:304 Constant
 float n36 = ((n34).r*n35); // 773e7506951acd62647d6f820ec41a5a:475 Multiply
 vec2 n37 = localUV*vec2(1.20000004768,1.0); // 773e7506951acd62647d6f820ec41a5a:746 TextureCoordinate
 float n38 = 1.0; // 773e7506951acd62647d6f820ec41a5a:636 ScalarParameter
 vec2 n39 = (n37*vec2(n38)); // 773e7506951acd62647d6f820ec41a5a:468 Multiply
 float n40 = (n39).g; // 773e7506951acd62647d6f820ec41a5a:278 ComponentMask
 float n41 = FxTime; // 773e7506951acd62647d6f820ec41a5a:805 Time
 float n42 = (n40+n41); // 773e7506951acd62647d6f820ec41a5a:179 Add
 float n43 = 1.0; // 773e7506951acd62647d6f820ec41a5a:635 ScalarParameter
 vec2 n44 = (vec2(n43)*n37); // 773e7506951acd62647d6f820ec41a5a:467 Multiply
 float n45 = (n44).r; // 773e7506951acd62647d6f820ec41a5a:277 ComponentMask
 float n46 = (n16*n17); // 773e7506951acd62647d6f820ec41a5a:460 Multiply
 float n47 = 4.0; // 773e7506951acd62647d6f820ec41a5a:294 Constant
 float n48 = (n46*n47); // 773e7506951acd62647d6f820ec41a5a:461 Multiply
 float n49 = 1.0; // 773e7506951acd62647d6f820ec41a5a:295 Constant
 float n50 = pow(max(n48,0.0),n49); // 773e7506951acd62647d6f820ec41a5a:608 Power
 float n51 = FxTime; // 773e7506951acd62647d6f820ec41a5a:804 Time
 float n52 = -0.5; // 773e7506951acd62647d6f820ec41a5a:633 ScalarParameter
 float n53 = (n51*n52); // 773e7506951acd62647d6f820ec41a5a:465 Multiply
 float n54 = (n16+n53); // 773e7506951acd62647d6f820ec41a5a:185 Add
 float n55 = 4.0; // 773e7506951acd62647d6f820ec41a5a:638 ScalarParameter
 float n56 = (n54*n55); // 773e7506951acd62647d6f820ec41a5a:464 Multiply
 float n57 = sin(n56*6.28318530718); // 773e7506951acd62647d6f820ec41a5a:709 Sine
 float n58 = 0.0799999982119; // 773e7506951acd62647d6f820ec41a5a:634 ScalarParameter
 float n59 = (n57*n58); // 773e7506951acd62647d6f820ec41a5a:466 Multiply
 float n60 = (n50*n59); // 773e7506951acd62647d6f820ec41a5a:462 Multiply
 float n61 = (n45+n60); // 773e7506951acd62647d6f820ec41a5a:187 Add
 vec2 n62 = vec2(n42,n61); // 773e7506951acd62647d6f820ec41a5a:223 AppendVector
 float n63 = 6.28318309784; // 773e7506951acd62647d6f820ec41a5a:296 Constant
 vec2 n64 = fxRadialBoostRotateUV(n62,vec2(0.5,0.5),n63*0.25); // 773e7506951acd62647d6f820ec41a5a:631 Rotator
 vec2 n65 = (vec2(n36)+n64); // 773e7506951acd62647d6f820ec41a5a:180 Add
 vec4 n66 = knifeSample(Sampler3,vec2(0.0),false,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:769 TextureSample
 vec2 n67 = ((n66).rgb).rg; // 773e7506951acd62647d6f820ec41a5a:279 ComponentMask
 float n68 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:297 Constant
 vec2 n69 = mix(n65,n67,vec2(n68)); // 773e7506951acd62647d6f820ec41a5a:422 LinearInterpolate
 vec4 n70 = knifeSample(Sampler1,n69,true,ivec2(1,0)); // 773e7506951acd62647d6f820ec41a5a:770 TextureSample
 float n71 = 1.0; // 773e7506951acd62647d6f820ec41a5a:301 Constant
 float n72 = ((n70).r*n71); // 773e7506951acd62647d6f820ec41a5a:458 Multiply
 float n73 = (n15).r; // 773e7506951acd62647d6f820ec41a5a:276 ComponentMask
 float n74 = (1.0-n73); // 773e7506951acd62647d6f820ec41a5a:589 OneMinus
 float n75 = (n73*n74); // 773e7506951acd62647d6f820ec41a5a:479 Multiply
 float n76 = 2.0; // 773e7506951acd62647d6f820ec41a5a:306 Constant
 float n77 = pow(max(n75,0.0),n76); // 773e7506951acd62647d6f820ec41a5a:607 Power
 float n78 = 6.0; // 773e7506951acd62647d6f820ec41a5a:307 Constant
 float n79 = (n77*n78); // 773e7506951acd62647d6f820ec41a5a:478 Multiply
 float n80 = (n19*n79); // 773e7506951acd62647d6f820ec41a5a:471 Multiply
 float n81 = 5.0; // 773e7506951acd62647d6f820ec41a5a:302 Constant
 float n82 = (n80*n81); // 773e7506951acd62647d6f820ec41a5a:456 Multiply
 float n83 = clamp(n82,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:385 ConstantClamp
 float n84 = (n72*n83); // 773e7506951acd62647d6f820ec41a5a:459 Multiply
 vec2 n85 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:743 TextureCoordinate
 float n86 = 0.0; // 773e7506951acd62647d6f820ec41a5a:303 Constant
 vec4 n87 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n88 = vec2(n86,(n87).r); // 773e7506951acd62647d6f820ec41a5a:221 AppendVector
 vec2 n89 = (n85+n88); // 773e7506951acd62647d6f820ec41a5a:183 Add
 vec4 n90 = knifeSample(Sampler4,n89,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:768 TextureSample
 float n91 = (n84*(n90).g); // 773e7506951acd62647d6f820ec41a5a:472 Multiply
 float n92 = clamp(n91,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:387 ConstantClamp
 vec3 n93 = (n28*vec3(n92)); // 773e7506951acd62647d6f820ec41a5a:455 Multiply
 vec3 n94 = (n25+n93); // 773e7506951acd62647d6f820ec41a5a:181 Add
 vec4 n95 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 vec3 n96 = (n94*(n95).rgb); // 773e7506951acd62647d6f820ec41a5a:477 Multiply
 vec4 n97 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 float n98 = 0.899999976158; // 773e7506951acd62647d6f820ec41a5a:299 Constant
 vec3 n99 = vec3(0.0,0.0,facing); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:141 CameraVector
 vec3 n100 = vec3(0.0,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:451 Constant3Vector
 vec3 n101 = n100; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:716 FunctionInput
 float n102 = dot(n99,n101); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:572 DotProduct
 float n103 = abs(n102); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:2 Abs
 float n104 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:717 FunctionInput
 float n105 = pow(max(n103,0.0),n104); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1301 Power
 float n106 = n105; // 773e7506951acd62647d6f820ec41a5a:437 MaterialFunctionCall
 float n107 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n108 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n109 = (n107-n108); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n110 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n111 = (n109*n110); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n112 = clamp(n111,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n113 = n112; // 773e7506951acd62647d6f820ec41a5a:438 MaterialFunctionCall
 float n114 = (n106*n113); // 773e7506951acd62647d6f820ec41a5a:476 Multiply
 float n115 = ((n97).a*n114); // 773e7506951acd62647d6f820ec41a5a:470 Multiply
 emissive=n96; opacity=n115; distortion=vec2(0.0,0.0);
}

void knifeMaterial127(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.457372?sourceHermite(-1.0,-0.342575,0.04447027956,0.578984013196,clamp((age-(0.0))/0.457372,0.0,1.0)):(age<1.216667?sourceHermite(-0.342575,1.010526,0.961186225435,2.39776629107,clamp((age-(0.457372))/0.759295,0.0,1.0)):1.010526)),(age<1.0?mix(1.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),(age<1.0?sourceHermite(-1.0,1.5,0.203591,4.845595,clamp((age-(0.0))/1.0,0.0,1.0)):1.5),mix(0.0,1.0,particleSeed));
 vec4 n1 = vec4(0.5,1.0,10.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec4 n2 = vec4(0.5,1.0,10.0,1.0); // 773e7506951acd62647d6f820ec41a5a:810 VectorParameter
 vec3 n3 = ((n1).rgb*vec3((n2).a)); // 773e7506951acd62647d6f820ec41a5a:474 Multiply
 vec2 n4 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:742 TextureCoordinate
 float n5 = 0.0; // 773e7506951acd62647d6f820ec41a5a:300 Constant
 vec4 n6 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n7 = vec2(n5,(n6).b); // 773e7506951acd62647d6f820ec41a5a:220 AppendVector
 vec2 n8 = (n4+n7); // 773e7506951acd62647d6f820ec41a5a:182 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:772 TextureSample
 float n10 = 6.0; // 773e7506951acd62647d6f820ec41a5a:637 ScalarParameter
 float n11 = pow(max((n9).r,0.0),n10); // 773e7506951acd62647d6f820ec41a5a:609 Power
 float n12 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:298 Constant
 float n13 = ((n9).r*n12); // 773e7506951acd62647d6f820ec41a5a:457 Multiply
 float n14 = (n11+n13); // 773e7506951acd62647d6f820ec41a5a:184 Add
 vec2 n15 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:744 TextureCoordinate
 float n16 = (n15).g; // 773e7506951acd62647d6f820ec41a5a:280 ComponentMask
 float n17 = (1.0-n16); // 773e7506951acd62647d6f820ec41a5a:590 OneMinus
 float n18 = 3.0; // 773e7506951acd62647d6f820ec41a5a:305 Constant
 float n19 = pow(max(n17,0.0),n18); // 773e7506951acd62647d6f820ec41a5a:606 Power
 float n20 = 80.0; // 773e7506951acd62647d6f820ec41a5a:293 Constant
 float n21 = (n19*n20); // 773e7506951acd62647d6f820ec41a5a:469 Multiply
 float n22 = clamp(n21,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:388 ConstantClamp
 float n23 = (n14*n22); // 773e7506951acd62647d6f820ec41a5a:454 Multiply
 float n24 = clamp(n23,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:386 ConstantClamp
 vec3 n25 = (n3*vec3(n24)); // 773e7506951acd62647d6f820ec41a5a:473 Multiply
 vec4 n26 = vec4(1.0,0.600000023842,0.0500000007451,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec4 n27 = vec4(1.0,0.600000023842,0.0500000007451,1.0); // 773e7506951acd62647d6f820ec41a5a:809 VectorParameter
 vec3 n28 = ((n26).rgb*vec3((n27).a)); // 773e7506951acd62647d6f820ec41a5a:463 Multiply
 vec2 n29 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:745 TextureCoordinate
 vec4 n30 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n31 = vec2((n30).a,(n30).a); // 773e7506951acd62647d6f820ec41a5a:222 AppendVector
 vec2 n32 = (n29+n31); // 773e7506951acd62647d6f820ec41a5a:186 Add
 vec2 n33 = (n32+0.0*vec2(0.0,0.20000000298)); // 773e7506951acd62647d6f820ec41a5a:600 Panner
 vec4 n34 = knifeSample(Sampler2,n33,true,ivec2(0,0)); // 773e7506951acd62647d6f820ec41a5a:771 TextureSample
 float n35 = 0.5; // 773e7506951acd62647d6f820ec41a5a:304 Constant
 float n36 = ((n34).r*n35); // 773e7506951acd62647d6f820ec41a5a:475 Multiply
 vec2 n37 = localUV*vec2(1.20000004768,1.0); // 773e7506951acd62647d6f820ec41a5a:746 TextureCoordinate
 float n38 = 1.0; // 773e7506951acd62647d6f820ec41a5a:636 ScalarParameter
 vec2 n39 = (n37*vec2(n38)); // 773e7506951acd62647d6f820ec41a5a:468 Multiply
 float n40 = (n39).g; // 773e7506951acd62647d6f820ec41a5a:278 ComponentMask
 float n41 = FxTime; // 773e7506951acd62647d6f820ec41a5a:805 Time
 float n42 = (n40+n41); // 773e7506951acd62647d6f820ec41a5a:179 Add
 float n43 = 1.0; // 773e7506951acd62647d6f820ec41a5a:635 ScalarParameter
 vec2 n44 = (vec2(n43)*n37); // 773e7506951acd62647d6f820ec41a5a:467 Multiply
 float n45 = (n44).r; // 773e7506951acd62647d6f820ec41a5a:277 ComponentMask
 float n46 = (n16*n17); // 773e7506951acd62647d6f820ec41a5a:460 Multiply
 float n47 = 4.0; // 773e7506951acd62647d6f820ec41a5a:294 Constant
 float n48 = (n46*n47); // 773e7506951acd62647d6f820ec41a5a:461 Multiply
 float n49 = 1.0; // 773e7506951acd62647d6f820ec41a5a:295 Constant
 float n50 = pow(max(n48,0.0),n49); // 773e7506951acd62647d6f820ec41a5a:608 Power
 float n51 = FxTime; // 773e7506951acd62647d6f820ec41a5a:804 Time
 float n52 = -0.5; // 773e7506951acd62647d6f820ec41a5a:633 ScalarParameter
 float n53 = (n51*n52); // 773e7506951acd62647d6f820ec41a5a:465 Multiply
 float n54 = (n16+n53); // 773e7506951acd62647d6f820ec41a5a:185 Add
 float n55 = 4.0; // 773e7506951acd62647d6f820ec41a5a:638 ScalarParameter
 float n56 = (n54*n55); // 773e7506951acd62647d6f820ec41a5a:464 Multiply
 float n57 = sin(n56*6.28318530718); // 773e7506951acd62647d6f820ec41a5a:709 Sine
 float n58 = 0.0799999982119; // 773e7506951acd62647d6f820ec41a5a:634 ScalarParameter
 float n59 = (n57*n58); // 773e7506951acd62647d6f820ec41a5a:466 Multiply
 float n60 = (n50*n59); // 773e7506951acd62647d6f820ec41a5a:462 Multiply
 float n61 = (n45+n60); // 773e7506951acd62647d6f820ec41a5a:187 Add
 vec2 n62 = vec2(n42,n61); // 773e7506951acd62647d6f820ec41a5a:223 AppendVector
 float n63 = 6.28318309784; // 773e7506951acd62647d6f820ec41a5a:296 Constant
 vec2 n64 = fxRadialBoostRotateUV(n62,vec2(0.5,0.5),n63*0.25); // 773e7506951acd62647d6f820ec41a5a:631 Rotator
 vec2 n65 = (vec2(n36)+n64); // 773e7506951acd62647d6f820ec41a5a:180 Add
 vec4 n66 = knifeSample(Sampler3,vec2(0.0),false,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:769 TextureSample
 vec2 n67 = ((n66).rgb).rg; // 773e7506951acd62647d6f820ec41a5a:279 ComponentMask
 float n68 = 0.20000000298; // 773e7506951acd62647d6f820ec41a5a:297 Constant
 vec2 n69 = mix(n65,n67,vec2(n68)); // 773e7506951acd62647d6f820ec41a5a:422 LinearInterpolate
 vec4 n70 = knifeSample(Sampler1,n69,true,ivec2(1,0)); // 773e7506951acd62647d6f820ec41a5a:770 TextureSample
 float n71 = 1.0; // 773e7506951acd62647d6f820ec41a5a:301 Constant
 float n72 = ((n70).r*n71); // 773e7506951acd62647d6f820ec41a5a:458 Multiply
 float n73 = (n15).r; // 773e7506951acd62647d6f820ec41a5a:276 ComponentMask
 float n74 = (1.0-n73); // 773e7506951acd62647d6f820ec41a5a:589 OneMinus
 float n75 = (n73*n74); // 773e7506951acd62647d6f820ec41a5a:479 Multiply
 float n76 = 2.0; // 773e7506951acd62647d6f820ec41a5a:306 Constant
 float n77 = pow(max(n75,0.0),n76); // 773e7506951acd62647d6f820ec41a5a:607 Power
 float n78 = 6.0; // 773e7506951acd62647d6f820ec41a5a:307 Constant
 float n79 = (n77*n78); // 773e7506951acd62647d6f820ec41a5a:478 Multiply
 float n80 = (n19*n79); // 773e7506951acd62647d6f820ec41a5a:471 Multiply
 float n81 = 5.0; // 773e7506951acd62647d6f820ec41a5a:302 Constant
 float n82 = (n80*n81); // 773e7506951acd62647d6f820ec41a5a:456 Multiply
 float n83 = clamp(n82,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:385 ConstantClamp
 float n84 = (n72*n83); // 773e7506951acd62647d6f820ec41a5a:459 Multiply
 vec2 n85 = localUV*vec2(1.0,1.0); // 773e7506951acd62647d6f820ec41a5a:743 TextureCoordinate
 float n86 = 0.0; // 773e7506951acd62647d6f820ec41a5a:303 Constant
 vec4 n87 = dynamic4; // 773e7506951acd62647d6f820ec41a5a:451 MeshEmitterDynamicParameter
 vec2 n88 = vec2(n86,(n87).r); // 773e7506951acd62647d6f820ec41a5a:221 AppendVector
 vec2 n89 = (n85+n88); // 773e7506951acd62647d6f820ec41a5a:183 Add
 vec4 n90 = knifeSample(Sampler4,n89,true,ivec2(1,1)); // 773e7506951acd62647d6f820ec41a5a:768 TextureSample
 float n91 = (n84*(n90).g); // 773e7506951acd62647d6f820ec41a5a:472 Multiply
 float n92 = clamp(n91,0.0,1.0); // 773e7506951acd62647d6f820ec41a5a:387 ConstantClamp
 vec3 n93 = (n28*vec3(n92)); // 773e7506951acd62647d6f820ec41a5a:455 Multiply
 vec3 n94 = (n25+n93); // 773e7506951acd62647d6f820ec41a5a:181 Add
 vec4 n95 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 vec3 n96 = (n94*(n95).rgb); // 773e7506951acd62647d6f820ec41a5a:477 Multiply
 vec4 n97 = sourceColor; // 773e7506951acd62647d6f820ec41a5a:452 MeshEmitterVertexColor
 float n98 = 0.899999976158; // 773e7506951acd62647d6f820ec41a5a:299 Constant
 vec3 n99 = vec3(0.0,0.0,facing); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:141 CameraVector
 vec3 n100 = vec3(0.0,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:451 Constant3Vector
 vec3 n101 = n100; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:716 FunctionInput
 float n102 = dot(n99,n101); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:572 DotProduct
 float n103 = abs(n102); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:2 Abs
 float n104 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:717 FunctionInput
 float n105 = pow(max(n103,0.0),n104); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1301 Power
 float n106 = n105; // 773e7506951acd62647d6f820ec41a5a:437 MaterialFunctionCall
 float n107 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n108 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n109 = (n107-n108); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n110 = n98; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n111 = (n109*n110); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n112 = clamp(n111,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n113 = n112; // 773e7506951acd62647d6f820ec41a5a:438 MaterialFunctionCall
 float n114 = (n106*n113); // 773e7506951acd62647d6f820ec41a5a:476 Multiply
 float n115 = ((n97).a*n114); // 773e7506951acd62647d6f820ec41a5a:470 Multiply
 emissive=n96; opacity=n115; distortion=vec2(0.0,0.0);
}

// SOURCE_HELD_CORE_BEGIN
void knifeMaterial128(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:178 VectorParameter
 vec4 n2 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:187 VertexColor
 vec3 n3 = ((n1).rgb*(n2).rgb); // b4f3eba9521b88bd862835ba50c51d1c:74 Multiply
 vec2 n4 = localUV*vec2(1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:168 TextureCoordinate
 float n5 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:25 Constant
 float n6 = knifeSphere(n4,vec2(n5),0.5,0.0); // b4f3eba9521b88bd862835ba50c51d1c:159 SphereMask
 float n7 = (1.0-n6); // b4f3eba9521b88bd862835ba50c51d1c:120 OneMinus
 float n8 = (1.0-n7); // b4f3eba9521b88bd862835ba50c51d1c:121 OneMinus
 float n9 = 4.0; // b4f3eba9521b88bd862835ba50c51d1c:129 ScalarParameter
 float n10 = pow(max(n8,0.0),n9); // b4f3eba9521b88bd862835ba50c51d1c:122 Power
 vec4 n11 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:187 VertexColor
 float n12 = (n10*(n11).a); // b4f3eba9521b88bd862835ba50c51d1c:73 Multiply
 float n13 = fxRadialBoostDepthAlpha(n12,0.5,10.0,sourceDepthUE,destinationDepthUE); // b4f3eba9521b88bd862835ba50c51d1c:45 DepthBiasedAlpha
 emissive=n3; opacity=n13; distortion=vec2(0.0,0.0);
}

void knifeMaterial129(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(0.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),(age<1.0?sourceHermite(0.0,1.0,0.0,0.0,clamp((age-(0.2))/0.8,0.0,1.0)):1.0),mix(1.0,1.0,particleSeed),(0.0<1.0?mix(1.0,0.0,clamp((0.0-(0.0))/1.0,0.0,1.0)):0.0));
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:142 ScalarParameter
 vec4 n2 = vec4(1.0,0.761256217957,0.535860538483,1.0); // b4f3eba9521b88bd862835ba50c51d1c:182 VectorParameter
 vec4 n3 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // b4f3eba9521b88bd862835ba50c51d1c:175 TextureSampleParameter2D
 float n4 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:140 ScalarParameter
 vec3 n5 = pow(max((n3).rgb,vec3(0.0)),vec3(n4)); // b4f3eba9521b88bd862835ba50c51d1c:127 Power
 float n6 = 1.5; // b4f3eba9521b88bd862835ba50c51d1c:27 Constant
 vec3 n7 = pow(max((n3).rgb,vec3(0.0)),vec3(n6)); // b4f3eba9521b88bd862835ba50c51d1c:128 Power
 vec3 n8 = (n5+n7); // b4f3eba9521b88bd862835ba50c51d1c:10 Add
 float n9 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:143 ScalarParameter
 vec3 n10 = mix(n8,vec3(dot(n8,vec3(0.3,0.59,0.11))),n9); // b4f3eba9521b88bd862835ba50c51d1c:49 Desaturation
 vec3 n11 = ((n2).rgb*n10); // b4f3eba9521b88bd862835ba50c51d1c:90 Multiply
 vec3 n12 = (vec3(n1)*n11); // b4f3eba9521b88bd862835ba50c51d1c:89 Multiply
 vec4 n13 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:191 VertexColor
 vec3 n14 = (n12*(n13).rgb); // b4f3eba9521b88bd862835ba50c51d1c:86 Multiply
 vec4 n15 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:191 VertexColor
 float n16 = 0.0299999993294; // b4f3eba9521b88bd862835ba50c51d1c:139 ScalarParameter
 float n17 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n18 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n19 = (n17-n18); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n20 = n16; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n22 = clamp(n21,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n23 = n22; // b4f3eba9521b88bd862835ba50c51d1c:63 MaterialFunctionCall
 float n24 = ((n15).a*n23); // b4f3eba9521b88bd862835ba50c51d1c:87 Multiply
 emissive=n14; opacity=n24; distortion=vec2(0.0,0.0);
}

void knifeMaterial130(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(0.20000000298,0.40000000596,5.0,0.0); // 9aff395b2bb6a657816f858973c71e10:1392 VectorParameter
 vec2 n2 = localUV*vec2(1.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1334 TextureCoordinate
 vec2 n3 = (n2+FxTime*vec2(1.0,0.0)); // 9aff395b2bb6a657816f858973c71e10:1234 Panner
 vec4 n4 = knifeSample(Sampler1,n3,true,ivec2(0,0)); // 9aff395b2bb6a657816f858973c71e10:1353 TextureSample
 float n5 = 0.20000000298; // 9aff395b2bb6a657816f858973c71e10:1042 Constant
 float n6 = ((n4).r*n5); // 9aff395b2bb6a657816f858973c71e10:1149 Multiply
 vec2 n7 = localUV*vec2(2.0,2.0); // c1eae58767f1f77b6cc7e987a0c0542d:624 TextureCoordinate
 float n8 = 1.0; // c1eae58767f1f77b6cc7e987a0c0542d:207 Constant
 vec2 n9 = (n7-vec2(n8)); // c1eae58767f1f77b6cc7e987a0c0542d:597 Subtract
 vec2 n10 = n9; // c1eae58767f1f77b6cc7e987a0c0542d:357 FunctionInput
 float n11 = (n10).r; // c1eae58767f1f77b6cc7e987a0c0542d:140 ComponentMask
 float n12 = (n10).g; // c1eae58767f1f77b6cc7e987a0c0542d:141 ComponentMask
 float n13 = atan(n12,n11); // c1eae58767f1f77b6cc7e987a0c0542d:274 MaterialExpressionCustom
 float n14 = n13; // c1eae58767f1f77b6cc7e987a0c0542d:142 ComponentMask
 float n15 = 0.0; // c1eae58767f1f77b6cc7e987a0c0542d:208 Constant
 float n16 = 6.28318500519; // c1eae58767f1f77b6cc7e987a0c0542d:209 Constant
 float n17 = (n14/n16); // c1eae58767f1f77b6cc7e987a0c0542d:285 Divide
 float n18 = (n14+n16); // c1eae58767f1f77b6cc7e987a0c0542d:26 Add
 float n19 = (n18/n16); // c1eae58767f1f77b6cc7e987a0c0542d:284 Divide
 float n20 = (abs((n14-n15))<=1e-05?n17:((n14-n15)>0.0?n17:n19)); // c1eae58767f1f77b6cc7e987a0c0542d:465 MaterialExpressionIf
 float n21 = n20; // 9aff395b2bb6a657816f858973c71e10:1126 MaterialFunctionCall
 vec4 n22 = vec4(1.5,1.0,0.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1390 VectorParameter
 float n23 = (n21*(n22).r); // 9aff395b2bb6a657816f858973c71e10:1144 Multiply
 vec2 n24 = (n10*n10); // c1eae58767f1f77b6cc7e987a0c0542d:515 Multiply
 float n25 = (n24).r; // c1eae58767f1f77b6cc7e987a0c0542d:143 ComponentMask
 float n26 = (n24).g; // c1eae58767f1f77b6cc7e987a0c0542d:144 ComponentMask
 float n27 = (n25+n26); // c1eae58767f1f77b6cc7e987a0c0542d:27 Add
 float n28 = sqrt(n27); // c1eae58767f1f77b6cc7e987a0c0542d:572 SquareRoot
 float n29 = n28; // 9aff395b2bb6a657816f858973c71e10:1126 MaterialFunctionCall
 vec4 n30 = vec4(1.5,1.0,0.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1390 VectorParameter
 float n31 = (n29*(n30).g); // 9aff395b2bb6a657816f858973c71e10:1145 Multiply
 vec4 n32 = dynamic4; // 9aff395b2bb6a657816f858973c71e10:1118 DynamicParameter
 float n33 = pow(max(n31,0.0),(n32).g); // 9aff395b2bb6a657816f858973c71e10:1240 Power
 float n34 = 1.5; // 9aff395b2bb6a657816f858973c71e10:1260 ScalarParameter
 float n35 = FxTime; // 9aff395b2bb6a657816f858973c71e10:1388 Time
 float n36 = (n34*n35); // 9aff395b2bb6a657816f858973c71e10:1154 Multiply
 float n37 = (n33+n36); // 9aff395b2bb6a657816f858973c71e10:957 Add
 vec2 n38 = vec2(n23,n37); // 9aff395b2bb6a657816f858973c71e10:987 AppendVector
 vec2 n39 = (vec2(n6)+n38); // 9aff395b2bb6a657816f858973c71e10:956 Add
 vec4 n40 = knifeSample(Sampler0,n39,true,ivec2(0,0)); // 9aff395b2bb6a657816f858973c71e10:1363 TextureSampleParameter2D
 float n41 = 5.0; // 9aff395b2bb6a657816f858973c71e10:1262 ScalarParameter
 float n42 = 3.0; // 9aff395b2bb6a657816f858973c71e10:1261 ScalarParameter
 vec3 n43 = pow(max((n40).rgb,vec3(0.0)),vec3(n42)); // 9aff395b2bb6a657816f858973c71e10:1242 Power
 vec3 n44 = (vec3(n41)*n43); // 9aff395b2bb6a657816f858973c71e10:1146 Multiply
 vec3 n45 = ((n40).rgb+n44); // 9aff395b2bb6a657816f858973c71e10:960 Add
 vec2 n46 = localUV*vec2(1.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1336 TextureCoordinate
 vec2 n47 = (n46+FxTime*vec2(0.5,0.0)); // 9aff395b2bb6a657816f858973c71e10:1235 Panner
 vec4 n48 = knifeSample(Sampler1,n47,true,ivec2(0,0)); // 9aff395b2bb6a657816f858973c71e10:1354 TextureSample
 float n49 = 0.20000000298; // 9aff395b2bb6a657816f858973c71e10:1039 Constant
 float n50 = ((n48).r*n49); // 9aff395b2bb6a657816f858973c71e10:1152 Multiply
 vec2 n51 = localUV*vec2(2.0,2.0); // c1eae58767f1f77b6cc7e987a0c0542d:624 TextureCoordinate
 float n52 = 1.0; // c1eae58767f1f77b6cc7e987a0c0542d:207 Constant
 vec2 n53 = (n51-vec2(n52)); // c1eae58767f1f77b6cc7e987a0c0542d:597 Subtract
 vec2 n54 = n53; // c1eae58767f1f77b6cc7e987a0c0542d:357 FunctionInput
 float n55 = (n54).r; // c1eae58767f1f77b6cc7e987a0c0542d:140 ComponentMask
 float n56 = (n54).g; // c1eae58767f1f77b6cc7e987a0c0542d:141 ComponentMask
 float n57 = atan(n56,n55); // c1eae58767f1f77b6cc7e987a0c0542d:274 MaterialExpressionCustom
 float n58 = n57; // c1eae58767f1f77b6cc7e987a0c0542d:142 ComponentMask
 float n59 = 0.0; // c1eae58767f1f77b6cc7e987a0c0542d:208 Constant
 float n60 = 6.28318500519; // c1eae58767f1f77b6cc7e987a0c0542d:209 Constant
 float n61 = (n58/n60); // c1eae58767f1f77b6cc7e987a0c0542d:285 Divide
 float n62 = (n58+n60); // c1eae58767f1f77b6cc7e987a0c0542d:26 Add
 float n63 = (n62/n60); // c1eae58767f1f77b6cc7e987a0c0542d:284 Divide
 float n64 = (abs((n58-n59))<=1e-05?n61:((n58-n59)>0.0?n61:n63)); // c1eae58767f1f77b6cc7e987a0c0542d:465 MaterialExpressionIf
 float n65 = n64; // 9aff395b2bb6a657816f858973c71e10:1128 MaterialFunctionCall
 vec4 n66 = vec4(1.5,1.0,0.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1393 VectorParameter
 float n67 = (n65*(n66).r); // 9aff395b2bb6a657816f858973c71e10:1150 Multiply
 vec2 n68 = (n54*n54); // c1eae58767f1f77b6cc7e987a0c0542d:515 Multiply
 float n69 = (n68).r; // c1eae58767f1f77b6cc7e987a0c0542d:143 ComponentMask
 float n70 = (n68).g; // c1eae58767f1f77b6cc7e987a0c0542d:144 ComponentMask
 float n71 = (n69+n70); // c1eae58767f1f77b6cc7e987a0c0542d:27 Add
 float n72 = sqrt(n71); // c1eae58767f1f77b6cc7e987a0c0542d:572 SquareRoot
 float n73 = n72; // 9aff395b2bb6a657816f858973c71e10:1128 MaterialFunctionCall
 vec4 n74 = vec4(1.5,1.0,0.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1393 VectorParameter
 float n75 = (n73*(n74).g); // 9aff395b2bb6a657816f858973c71e10:1151 Multiply
 float n76 = 0.5; // 9aff395b2bb6a657816f858973c71e10:1041 Constant
 float n77 = pow(max(n75,0.0),n76); // 9aff395b2bb6a657816f858973c71e10:1243 Power
 float n78 = 0.0; // 9aff395b2bb6a657816f858973c71e10:1040 Constant
 float n79 = (n77+n78); // 9aff395b2bb6a657816f858973c71e10:962 Add
 vec2 n80 = vec2(n67,n79); // 9aff395b2bb6a657816f858973c71e10:988 AppendVector
 vec2 n81 = (vec2(n50)+n80); // 9aff395b2bb6a657816f858973c71e10:958 Add
 vec4 n82 = knifeSample(Sampler2,n81,true,ivec2(0,1)); // 9aff395b2bb6a657816f858973c71e10:1364 TextureSampleParameter2D
 vec3 n83 = (n45+(n82).rgb); // 9aff395b2bb6a657816f858973c71e10:959 Add
 float n84 = 5.0; // 9aff395b2bb6a657816f858973c71e10:1038 Constant
 vec3 n85 = (n83*vec3(n84)); // 9aff395b2bb6a657816f858973c71e10:1153 Multiply
 float n86 = 1.0; // 9aff395b2bb6a657816f858973c71e10:1263 ScalarParameter
 vec3 n87 = pow(max(n85,vec3(0.0)),vec3(n86)); // 9aff395b2bb6a657816f858973c71e10:1241 Power
 vec3 n88 = ((n1).rgb*n87); // 9aff395b2bb6a657816f858973c71e10:1148 Multiply
 vec3 n89 = (n88*n87); // 9aff395b2bb6a657816f858973c71e10:1156 Multiply
 vec4 n90 = sourceColor; // 9aff395b2bb6a657816f858973c71e10:1411 VertexColor
 vec2 n91 = localUV*vec2(1.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1335 TextureCoordinate
 float n92 = 0.5; // 9aff395b2bb6a657816f858973c71e10:1043 Constant
 float n93 = 0.5; // 9aff395b2bb6a657816f858973c71e10:1044 Constant
 float n94 = 0.0; // 9aff395b2bb6a657816f858973c71e10:1045 Constant
 float n95 = knifeSphere(n91,vec2(n92),n93,n94); // 9aff395b2bb6a657816f858973c71e10:1316 SphereMask
 vec2 n96 = localUV*vec2(1.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1337 TextureCoordinate
 vec4 n97 = vec4(2.0,2.0,0.0,1.0); // 9aff395b2bb6a657816f858973c71e10:1391 VectorParameter
 vec2 n98 = ((n97).rgb).rg; // 9aff395b2bb6a657816f858973c71e10:1028 ComponentMask
 vec2 n99 = (n96*n98); // 9aff395b2bb6a657816f858973c71e10:1147 Multiply
 vec4 n100 = dynamic4; // 9aff395b2bb6a657816f858973c71e10:1118 DynamicParameter
 float n101 = (n100).r; // 9aff395b2bb6a657816f858973c71e10:1027 ComponentMask
 float n102 = n101; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:699 FunctionInput
 float n103 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1350 MaterialExpressionStaticBool
 float n104 = n103; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:696 FunctionInput
 vec2 n105 = n99; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:702 FunctionInput
 vec4 n106 = knifeSample(Sampler3,n105,true,ivec2(0,0)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1472 MaterialExpressionTextureSample
 vec2 n107 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1427 TextureCoordinate
 vec2 n108 = n107; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:807 FunctionInput
 float n109 = 43758.5429688; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:363 Constant
 float n110 = n109; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:808 FunctionInput
 float n111 = fract(sin(dot(n108,vec2(12.9898,78.233)))*n110); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:514 MaterialExpressionCustom
 float n112 = n111; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1060 MaterialFunctionCall
 float n113 = (n104>0.5?(n106).r:n112); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1357 MaterialExpressionStaticSwitch
 float n114 = clamp(n113,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:483 ConstantClamp
 float n115 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:285 Constant
 float n116 = (n114+n115); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:31 Add
 float n117 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:286 Constant
 float n118 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:287 Constant
 float n119 = (abs((n102-n116))<=1e-05?n118:((n102-n116)>0.0?n117:n118)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1013 MaterialExpressionIf
 float n120 = n119; // 9aff395b2bb6a657816f858973c71e10:1127 MaterialFunctionCall
 float n121 = (n95*n120); // 9aff395b2bb6a657816f858973c71e10:1157 Multiply
 vec3 n122 = (vec3(n121)+(n82).rgb); // 9aff395b2bb6a657816f858973c71e10:961 Add
 vec3 n123 = clamp(n122,vec3(0.0),vec3(1.0)); // 9aff395b2bb6a657816f858973c71e10:1101 ConstantClamp
 vec3 n124 = (vec3((n90).a)*n123); // 9aff395b2bb6a657816f858973c71e10:1155 Multiply
 emissive=n89; opacity=(n124).x; distortion=vec2(0.0,0.0);
}

void knifeMaterial131(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(6.0,0.0787258148193,5.0,0.0); // 03bede2c9ac8fbb368608baf3bcb8994:2016 VectorParameter
 vec2 n2 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1936 TextureCoordinate
 vec2 n3 = (n2+FxTime*vec2(1.0,0.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1800 Panner
 vec4 n4 = knifeSample(Sampler1,n3,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1967 TextureSample
 float n5 = 0.20000000298; // 03bede2c9ac8fbb368608baf3bcb8994:1493 Constant
 float n6 = ((n4).r*n5); // 03bede2c9ac8fbb368608baf3bcb8994:1663 Multiply
 vec2 n7 = localUV*vec2(2.0,2.0); // c1eae58767f1f77b6cc7e987a0c0542d:624 TextureCoordinate
 float n8 = 1.0; // c1eae58767f1f77b6cc7e987a0c0542d:207 Constant
 vec2 n9 = (n7-vec2(n8)); // c1eae58767f1f77b6cc7e987a0c0542d:597 Subtract
 vec2 n10 = n9; // c1eae58767f1f77b6cc7e987a0c0542d:357 FunctionInput
 float n11 = (n10).r; // c1eae58767f1f77b6cc7e987a0c0542d:140 ComponentMask
 float n12 = (n10).g; // c1eae58767f1f77b6cc7e987a0c0542d:141 ComponentMask
 float n13 = atan(n12,n11); // c1eae58767f1f77b6cc7e987a0c0542d:274 MaterialExpressionCustom
 float n14 = n13; // c1eae58767f1f77b6cc7e987a0c0542d:142 ComponentMask
 float n15 = 0.0; // c1eae58767f1f77b6cc7e987a0c0542d:208 Constant
 float n16 = 6.28318500519; // c1eae58767f1f77b6cc7e987a0c0542d:209 Constant
 float n17 = (n14/n16); // c1eae58767f1f77b6cc7e987a0c0542d:285 Divide
 float n18 = (n14+n16); // c1eae58767f1f77b6cc7e987a0c0542d:26 Add
 float n19 = (n18/n16); // c1eae58767f1f77b6cc7e987a0c0542d:284 Divide
 float n20 = (abs((n14-n15))<=1e-05?n17:((n14-n15)>0.0?n17:n19)); // c1eae58767f1f77b6cc7e987a0c0542d:465 MaterialExpressionIf
 float n21 = n20; // 03bede2c9ac8fbb368608baf3bcb8994:1629 MaterialFunctionCall
 vec4 n22 = vec4(1.5,1.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:2014 VectorParameter
 float n23 = (n21*(n22).r); // 03bede2c9ac8fbb368608baf3bcb8994:1658 Multiply
 vec2 n24 = (n10*n10); // c1eae58767f1f77b6cc7e987a0c0542d:515 Multiply
 float n25 = (n24).r; // c1eae58767f1f77b6cc7e987a0c0542d:143 ComponentMask
 float n26 = (n24).g; // c1eae58767f1f77b6cc7e987a0c0542d:144 ComponentMask
 float n27 = (n25+n26); // c1eae58767f1f77b6cc7e987a0c0542d:27 Add
 float n28 = sqrt(n27); // c1eae58767f1f77b6cc7e987a0c0542d:572 SquareRoot
 float n29 = n28; // 03bede2c9ac8fbb368608baf3bcb8994:1629 MaterialFunctionCall
 vec4 n30 = vec4(1.5,1.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:2014 VectorParameter
 float n31 = (n29*(n30).g); // 03bede2c9ac8fbb368608baf3bcb8994:1659 Multiply
 vec4 n32 = dynamic4; // 03bede2c9ac8fbb368608baf3bcb8994:1620 DynamicParameter
 float n33 = pow(max(n31,0.0),(n32).g); // 03bede2c9ac8fbb368608baf3bcb8994:1810 Power
 float n34 = 1.5; // 03bede2c9ac8fbb368608baf3bcb8994:1845 ScalarParameter
 float n35 = FxTime; // 03bede2c9ac8fbb368608baf3bcb8994:2011 Time
 float n36 = (n34*n35); // 03bede2c9ac8fbb368608baf3bcb8994:1668 Multiply
 float n37 = (n33+n36); // 03bede2c9ac8fbb368608baf3bcb8994:1372 Add
 vec2 n38 = vec2(n23,n37); // 03bede2c9ac8fbb368608baf3bcb8994:1413 AppendVector
 vec2 n39 = (vec2(n6)+n38); // 03bede2c9ac8fbb368608baf3bcb8994:1371 Add
 vec4 n40 = knifeSample(Sampler0,n39,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1981 TextureSampleParameter2D
 float n41 = 5.0; // 03bede2c9ac8fbb368608baf3bcb8994:1847 ScalarParameter
 float n42 = 3.0; // 03bede2c9ac8fbb368608baf3bcb8994:1846 ScalarParameter
 vec3 n43 = pow(max((n40).rgb,vec3(0.0)),vec3(n42)); // 03bede2c9ac8fbb368608baf3bcb8994:1812 Power
 vec3 n44 = (vec3(n41)*n43); // 03bede2c9ac8fbb368608baf3bcb8994:1660 Multiply
 vec3 n45 = ((n40).rgb+n44); // 03bede2c9ac8fbb368608baf3bcb8994:1375 Add
 vec2 n46 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1938 TextureCoordinate
 vec2 n47 = (n46+FxTime*vec2(0.5,0.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1801 Panner
 vec4 n48 = knifeSample(Sampler1,n47,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1968 TextureSample
 float n49 = 0.20000000298; // 03bede2c9ac8fbb368608baf3bcb8994:1490 Constant
 float n50 = ((n48).r*n49); // 03bede2c9ac8fbb368608baf3bcb8994:1666 Multiply
 vec2 n51 = localUV*vec2(2.0,2.0); // c1eae58767f1f77b6cc7e987a0c0542d:624 TextureCoordinate
 float n52 = 1.0; // c1eae58767f1f77b6cc7e987a0c0542d:207 Constant
 vec2 n53 = (n51-vec2(n52)); // c1eae58767f1f77b6cc7e987a0c0542d:597 Subtract
 vec2 n54 = n53; // c1eae58767f1f77b6cc7e987a0c0542d:357 FunctionInput
 float n55 = (n54).r; // c1eae58767f1f77b6cc7e987a0c0542d:140 ComponentMask
 float n56 = (n54).g; // c1eae58767f1f77b6cc7e987a0c0542d:141 ComponentMask
 float n57 = atan(n56,n55); // c1eae58767f1f77b6cc7e987a0c0542d:274 MaterialExpressionCustom
 float n58 = n57; // c1eae58767f1f77b6cc7e987a0c0542d:142 ComponentMask
 float n59 = 0.0; // c1eae58767f1f77b6cc7e987a0c0542d:208 Constant
 float n60 = 6.28318500519; // c1eae58767f1f77b6cc7e987a0c0542d:209 Constant
 float n61 = (n58/n60); // c1eae58767f1f77b6cc7e987a0c0542d:285 Divide
 float n62 = (n58+n60); // c1eae58767f1f77b6cc7e987a0c0542d:26 Add
 float n63 = (n62/n60); // c1eae58767f1f77b6cc7e987a0c0542d:284 Divide
 float n64 = (abs((n58-n59))<=1e-05?n61:((n58-n59)>0.0?n61:n63)); // c1eae58767f1f77b6cc7e987a0c0542d:465 MaterialExpressionIf
 float n65 = n64; // 03bede2c9ac8fbb368608baf3bcb8994:1631 MaterialFunctionCall
 vec4 n66 = vec4(1.5,1.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:2017 VectorParameter
 float n67 = (n65*(n66).r); // 03bede2c9ac8fbb368608baf3bcb8994:1664 Multiply
 vec2 n68 = (n54*n54); // c1eae58767f1f77b6cc7e987a0c0542d:515 Multiply
 float n69 = (n68).r; // c1eae58767f1f77b6cc7e987a0c0542d:143 ComponentMask
 float n70 = (n68).g; // c1eae58767f1f77b6cc7e987a0c0542d:144 ComponentMask
 float n71 = (n69+n70); // c1eae58767f1f77b6cc7e987a0c0542d:27 Add
 float n72 = sqrt(n71); // c1eae58767f1f77b6cc7e987a0c0542d:572 SquareRoot
 float n73 = n72; // 03bede2c9ac8fbb368608baf3bcb8994:1631 MaterialFunctionCall
 vec4 n74 = vec4(1.5,1.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:2017 VectorParameter
 float n75 = (n73*(n74).g); // 03bede2c9ac8fbb368608baf3bcb8994:1665 Multiply
 float n76 = 0.5; // 03bede2c9ac8fbb368608baf3bcb8994:1492 Constant
 float n77 = pow(max(n75,0.0),n76); // 03bede2c9ac8fbb368608baf3bcb8994:1813 Power
 float n78 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1491 Constant
 float n79 = (n77+n78); // 03bede2c9ac8fbb368608baf3bcb8994:1377 Add
 vec2 n80 = vec2(n67,n79); // 03bede2c9ac8fbb368608baf3bcb8994:1414 AppendVector
 vec2 n81 = (vec2(n50)+n80); // 03bede2c9ac8fbb368608baf3bcb8994:1373 Add
 vec4 n82 = knifeSample(Sampler2,n81,true,ivec2(0,1)); // 03bede2c9ac8fbb368608baf3bcb8994:1982 TextureSampleParameter2D
 vec3 n83 = (n45+(n82).rgb); // 03bede2c9ac8fbb368608baf3bcb8994:1374 Add
 float n84 = 5.0; // 03bede2c9ac8fbb368608baf3bcb8994:1489 Constant
 vec3 n85 = (n83*vec3(n84)); // 03bede2c9ac8fbb368608baf3bcb8994:1667 Multiply
 float n86 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1848 ScalarParameter
 vec3 n87 = pow(max(n85,vec3(0.0)),vec3(n86)); // 03bede2c9ac8fbb368608baf3bcb8994:1811 Power
 vec3 n88 = ((n1).rgb*n87); // 03bede2c9ac8fbb368608baf3bcb8994:1662 Multiply
 vec3 n89 = (n88*n87); // 03bede2c9ac8fbb368608baf3bcb8994:1670 Multiply
 vec4 n90 = sourceColor; // 03bede2c9ac8fbb368608baf3bcb8994:2047 VertexColor
 vec2 n91 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1937 TextureCoordinate
 float n92 = 0.5; // 03bede2c9ac8fbb368608baf3bcb8994:1494 Constant
 float n93 = 0.5; // 03bede2c9ac8fbb368608baf3bcb8994:1495 Constant
 float n94 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1496 Constant
 float n95 = knifeSphere(n91,vec2(n92),n93,n94); // 03bede2c9ac8fbb368608baf3bcb8994:1917 SphereMask
 vec2 n96 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1939 TextureCoordinate
 vec4 n97 = vec4(2.0,2.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:2015 VectorParameter
 vec2 n98 = ((n97).rgb).rg; // 03bede2c9ac8fbb368608baf3bcb8994:1464 ComponentMask
 vec2 n99 = (n96*n98); // 03bede2c9ac8fbb368608baf3bcb8994:1661 Multiply
 vec4 n100 = dynamic4; // 03bede2c9ac8fbb368608baf3bcb8994:1620 DynamicParameter
 float n101 = (n100).r; // 03bede2c9ac8fbb368608baf3bcb8994:1463 ComponentMask
 float n102 = n101; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:699 FunctionInput
 float n103 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1350 MaterialExpressionStaticBool
 float n104 = n103; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:696 FunctionInput
 vec2 n105 = n99; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:702 FunctionInput
 vec4 n106 = knifeSample(Sampler3,n105,true,ivec2(0,0)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1472 MaterialExpressionTextureSample
 vec2 n107 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1427 TextureCoordinate
 vec2 n108 = n107; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:807 FunctionInput
 float n109 = 43758.5429688; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:363 Constant
 float n110 = n109; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:808 FunctionInput
 float n111 = fract(sin(dot(n108,vec2(12.9898,78.233)))*n110); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:514 MaterialExpressionCustom
 float n112 = n111; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1060 MaterialFunctionCall
 float n113 = (n104>0.5?(n106).r:n112); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1357 MaterialExpressionStaticSwitch
 float n114 = clamp(n113,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:483 ConstantClamp
 float n115 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:285 Constant
 float n116 = (n114+n115); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:31 Add
 float n117 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:286 Constant
 float n118 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:287 Constant
 float n119 = (abs((n102-n116))<=1e-05?n118:((n102-n116)>0.0?n117:n118)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1013 MaterialExpressionIf
 float n120 = n119; // 03bede2c9ac8fbb368608baf3bcb8994:1630 MaterialFunctionCall
 float n121 = (n95*n120); // 03bede2c9ac8fbb368608baf3bcb8994:1671 Multiply
 vec3 n122 = (vec3(n121)+(n82).rgb); // 03bede2c9ac8fbb368608baf3bcb8994:1376 Add
 vec3 n123 = clamp(n122,vec3(0.0),vec3(1.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1591 ConstantClamp
 vec3 n124 = (vec3((n90).a)*n123); // 03bede2c9ac8fbb368608baf3bcb8994:1669 Multiply
 emissive=n89; opacity=(n124).x; distortion=vec2(0.0,0.0);
}

void knifeMaterial132(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(20.0,5.0,0.300000011921,0.0); // 03bede2c9ac8fbb368608baf3bcb8994:2021 VectorParameter
 vec2 n2 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1940 TextureCoordinate
 vec2 n3 = (n2+FxTime*vec2(1.0,0.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1802 Panner
 vec4 n4 = knifeSample(Sampler1,n3,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1969 TextureSample
 float n5 = 0.20000000298; // 03bede2c9ac8fbb368608baf3bcb8994:1501 Constant
 float n6 = ((n4).r*n5); // 03bede2c9ac8fbb368608baf3bcb8994:1677 Multiply
 vec2 n7 = localUV*vec2(2.0,2.0); // c1eae58767f1f77b6cc7e987a0c0542d:624 TextureCoordinate
 float n8 = 1.0; // c1eae58767f1f77b6cc7e987a0c0542d:207 Constant
 vec2 n9 = (n7-vec2(n8)); // c1eae58767f1f77b6cc7e987a0c0542d:597 Subtract
 vec2 n10 = n9; // c1eae58767f1f77b6cc7e987a0c0542d:357 FunctionInput
 float n11 = (n10).r; // c1eae58767f1f77b6cc7e987a0c0542d:140 ComponentMask
 float n12 = (n10).g; // c1eae58767f1f77b6cc7e987a0c0542d:141 ComponentMask
 float n13 = atan(n12,n11); // c1eae58767f1f77b6cc7e987a0c0542d:274 MaterialExpressionCustom
 float n14 = n13; // c1eae58767f1f77b6cc7e987a0c0542d:142 ComponentMask
 float n15 = 0.0; // c1eae58767f1f77b6cc7e987a0c0542d:208 Constant
 float n16 = 6.28318500519; // c1eae58767f1f77b6cc7e987a0c0542d:209 Constant
 float n17 = (n14/n16); // c1eae58767f1f77b6cc7e987a0c0542d:285 Divide
 float n18 = (n14+n16); // c1eae58767f1f77b6cc7e987a0c0542d:26 Add
 float n19 = (n18/n16); // c1eae58767f1f77b6cc7e987a0c0542d:284 Divide
 float n20 = (abs((n14-n15))<=1e-05?n17:((n14-n15)>0.0?n17:n19)); // c1eae58767f1f77b6cc7e987a0c0542d:465 MaterialExpressionIf
 float n21 = n20; // 03bede2c9ac8fbb368608baf3bcb8994:1632 MaterialFunctionCall
 vec4 n22 = vec4(1.5,1.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:2018 VectorParameter
 float n23 = (n21*(n22).r); // 03bede2c9ac8fbb368608baf3bcb8994:1672 Multiply
 vec2 n24 = (n10*n10); // c1eae58767f1f77b6cc7e987a0c0542d:515 Multiply
 float n25 = (n24).r; // c1eae58767f1f77b6cc7e987a0c0542d:143 ComponentMask
 float n26 = (n24).g; // c1eae58767f1f77b6cc7e987a0c0542d:144 ComponentMask
 float n27 = (n25+n26); // c1eae58767f1f77b6cc7e987a0c0542d:27 Add
 float n28 = sqrt(n27); // c1eae58767f1f77b6cc7e987a0c0542d:572 SquareRoot
 float n29 = n28; // 03bede2c9ac8fbb368608baf3bcb8994:1632 MaterialFunctionCall
 vec4 n30 = vec4(1.5,1.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:2018 VectorParameter
 float n31 = (n29*(n30).g); // 03bede2c9ac8fbb368608baf3bcb8994:1673 Multiply
 vec4 n32 = dynamic4; // 03bede2c9ac8fbb368608baf3bcb8994:1621 DynamicParameter
 float n33 = pow(max(n31,0.0),(n32).g); // 03bede2c9ac8fbb368608baf3bcb8994:1814 Power
 float n34 = 1.5; // 03bede2c9ac8fbb368608baf3bcb8994:1849 ScalarParameter
 float n35 = FxTime; // 03bede2c9ac8fbb368608baf3bcb8994:2012 Time
 float n36 = (n34*n35); // 03bede2c9ac8fbb368608baf3bcb8994:1682 Multiply
 float n37 = (n33+n36); // 03bede2c9ac8fbb368608baf3bcb8994:1379 Add
 vec2 n38 = vec2(n23,n37); // 03bede2c9ac8fbb368608baf3bcb8994:1415 AppendVector
 vec2 n39 = (vec2(n6)+n38); // 03bede2c9ac8fbb368608baf3bcb8994:1378 Add
 vec4 n40 = knifeSample(Sampler0,n39,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1983 TextureSampleParameter2D
 float n41 = 5.0; // 03bede2c9ac8fbb368608baf3bcb8994:1851 ScalarParameter
 float n42 = 3.0; // 03bede2c9ac8fbb368608baf3bcb8994:1850 ScalarParameter
 vec3 n43 = pow(max((n40).rgb,vec3(0.0)),vec3(n42)); // 03bede2c9ac8fbb368608baf3bcb8994:1816 Power
 vec3 n44 = (vec3(n41)*n43); // 03bede2c9ac8fbb368608baf3bcb8994:1674 Multiply
 vec3 n45 = ((n40).rgb+n44); // 03bede2c9ac8fbb368608baf3bcb8994:1382 Add
 vec2 n46 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1942 TextureCoordinate
 vec2 n47 = (n46+FxTime*vec2(0.5,0.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1803 Panner
 vec4 n48 = knifeSample(Sampler1,n47,true,ivec2(0,0)); // 03bede2c9ac8fbb368608baf3bcb8994:1970 TextureSample
 float n49 = 0.20000000298; // 03bede2c9ac8fbb368608baf3bcb8994:1498 Constant
 float n50 = ((n48).r*n49); // 03bede2c9ac8fbb368608baf3bcb8994:1680 Multiply
 vec2 n51 = localUV*vec2(2.0,2.0); // c1eae58767f1f77b6cc7e987a0c0542d:624 TextureCoordinate
 float n52 = 1.0; // c1eae58767f1f77b6cc7e987a0c0542d:207 Constant
 vec2 n53 = (n51-vec2(n52)); // c1eae58767f1f77b6cc7e987a0c0542d:597 Subtract
 vec2 n54 = n53; // c1eae58767f1f77b6cc7e987a0c0542d:357 FunctionInput
 float n55 = (n54).r; // c1eae58767f1f77b6cc7e987a0c0542d:140 ComponentMask
 float n56 = (n54).g; // c1eae58767f1f77b6cc7e987a0c0542d:141 ComponentMask
 float n57 = atan(n56,n55); // c1eae58767f1f77b6cc7e987a0c0542d:274 MaterialExpressionCustom
 float n58 = n57; // c1eae58767f1f77b6cc7e987a0c0542d:142 ComponentMask
 float n59 = 0.0; // c1eae58767f1f77b6cc7e987a0c0542d:208 Constant
 float n60 = 6.28318500519; // c1eae58767f1f77b6cc7e987a0c0542d:209 Constant
 float n61 = (n58/n60); // c1eae58767f1f77b6cc7e987a0c0542d:285 Divide
 float n62 = (n58+n60); // c1eae58767f1f77b6cc7e987a0c0542d:26 Add
 float n63 = (n62/n60); // c1eae58767f1f77b6cc7e987a0c0542d:284 Divide
 float n64 = (abs((n58-n59))<=1e-05?n61:((n58-n59)>0.0?n61:n63)); // c1eae58767f1f77b6cc7e987a0c0542d:465 MaterialExpressionIf
 float n65 = n64; // 03bede2c9ac8fbb368608baf3bcb8994:1634 MaterialFunctionCall
 vec4 n66 = vec4(1.5,1.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:2022 VectorParameter
 float n67 = (n65*(n66).r); // 03bede2c9ac8fbb368608baf3bcb8994:1678 Multiply
 vec2 n68 = (n54*n54); // c1eae58767f1f77b6cc7e987a0c0542d:515 Multiply
 float n69 = (n68).r; // c1eae58767f1f77b6cc7e987a0c0542d:143 ComponentMask
 float n70 = (n68).g; // c1eae58767f1f77b6cc7e987a0c0542d:144 ComponentMask
 float n71 = (n69+n70); // c1eae58767f1f77b6cc7e987a0c0542d:27 Add
 float n72 = sqrt(n71); // c1eae58767f1f77b6cc7e987a0c0542d:572 SquareRoot
 float n73 = n72; // 03bede2c9ac8fbb368608baf3bcb8994:1634 MaterialFunctionCall
 vec4 n74 = vec4(1.5,1.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:2022 VectorParameter
 float n75 = (n73*(n74).g); // 03bede2c9ac8fbb368608baf3bcb8994:1679 Multiply
 float n76 = 0.5; // 03bede2c9ac8fbb368608baf3bcb8994:1500 Constant
 float n77 = pow(max(n75,0.0),n76); // 03bede2c9ac8fbb368608baf3bcb8994:1817 Power
 float n78 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1499 Constant
 float n79 = (n77+n78); // 03bede2c9ac8fbb368608baf3bcb8994:1384 Add
 vec2 n80 = vec2(n67,n79); // 03bede2c9ac8fbb368608baf3bcb8994:1416 AppendVector
 vec2 n81 = (vec2(n50)+n80); // 03bede2c9ac8fbb368608baf3bcb8994:1380 Add
 vec4 n82 = knifeSample(Sampler2,n81,true,ivec2(0,1)); // 03bede2c9ac8fbb368608baf3bcb8994:1984 TextureSampleParameter2D
 vec3 n83 = (n45+(n82).rgb); // 03bede2c9ac8fbb368608baf3bcb8994:1381 Add
 float n84 = 5.0; // 03bede2c9ac8fbb368608baf3bcb8994:1497 Constant
 vec3 n85 = (n83*vec3(n84)); // 03bede2c9ac8fbb368608baf3bcb8994:1681 Multiply
 float n86 = 1.0; // 03bede2c9ac8fbb368608baf3bcb8994:1852 ScalarParameter
 vec3 n87 = pow(max(n85,vec3(0.0)),vec3(n86)); // 03bede2c9ac8fbb368608baf3bcb8994:1815 Power
 vec3 n88 = ((n1).rgb*n87); // 03bede2c9ac8fbb368608baf3bcb8994:1676 Multiply
 vec3 n89 = (n88*n87); // 03bede2c9ac8fbb368608baf3bcb8994:1684 Multiply
 vec4 n90 = sourceColor; // 03bede2c9ac8fbb368608baf3bcb8994:2048 VertexColor
 vec2 n91 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1941 TextureCoordinate
 float n92 = 0.5; // 03bede2c9ac8fbb368608baf3bcb8994:1502 Constant
 float n93 = 0.5; // 03bede2c9ac8fbb368608baf3bcb8994:1503 Constant
 float n94 = 0.0; // 03bede2c9ac8fbb368608baf3bcb8994:1504 Constant
 float n95 = knifeSphere(n91,vec2(n92),n93,n94); // 03bede2c9ac8fbb368608baf3bcb8994:1918 SphereMask
 vec2 n96 = localUV*vec2(1.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:1943 TextureCoordinate
 vec4 n97 = vec4(2.0,2.0,0.0,1.0); // 03bede2c9ac8fbb368608baf3bcb8994:2019 VectorParameter
 vec2 n98 = ((n97).rgb).rg; // 03bede2c9ac8fbb368608baf3bcb8994:1466 ComponentMask
 vec2 n99 = (n96*n98); // 03bede2c9ac8fbb368608baf3bcb8994:1675 Multiply
 vec4 n100 = dynamic4; // 03bede2c9ac8fbb368608baf3bcb8994:1621 DynamicParameter
 float n101 = (n100).r; // 03bede2c9ac8fbb368608baf3bcb8994:1465 ComponentMask
 float n102 = n101; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:699 FunctionInput
 float n103 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1350 MaterialExpressionStaticBool
 float n104 = n103; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:696 FunctionInput
 vec2 n105 = n99; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:702 FunctionInput
 vec4 n106 = knifeSample(Sampler3,n105,true,ivec2(0,0)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1472 MaterialExpressionTextureSample
 vec2 n107 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1427 TextureCoordinate
 vec2 n108 = n107; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:807 FunctionInput
 float n109 = 43758.5429688; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:363 Constant
 float n110 = n109; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:808 FunctionInput
 float n111 = fract(sin(dot(n108,vec2(12.9898,78.233)))*n110); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:514 MaterialExpressionCustom
 float n112 = n111; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1060 MaterialFunctionCall
 float n113 = (n104>0.5?(n106).r:n112); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1357 MaterialExpressionStaticSwitch
 float n114 = clamp(n113,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:483 ConstantClamp
 float n115 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:285 Constant
 float n116 = (n114+n115); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:31 Add
 float n117 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:286 Constant
 float n118 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:287 Constant
 float n119 = (abs((n102-n116))<=1e-05?n118:((n102-n116)>0.0?n117:n118)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1013 MaterialExpressionIf
 float n120 = n119; // 03bede2c9ac8fbb368608baf3bcb8994:1633 MaterialFunctionCall
 float n121 = (n95*n120); // 03bede2c9ac8fbb368608baf3bcb8994:1685 Multiply
 vec3 n122 = (vec3(n121)+(n82).rgb); // 03bede2c9ac8fbb368608baf3bcb8994:1383 Add
 vec3 n123 = clamp(n122,vec3(0.0),vec3(1.0)); // 03bede2c9ac8fbb368608baf3bcb8994:1592 ConstantClamp
 vec3 n124 = (vec3((n90).a)*n123); // 03bede2c9ac8fbb368608baf3bcb8994:1683 Multiply
 emissive=n89; opacity=(n124).x; distortion=vec2(0.0,0.0);
}

// SOURCE_HELD_CORE_END
// SOURCE_KNIFE_END
void knifeMaterial200(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = sourceColor; // beefcb016db96bbf9d23991830a17fc3:99 VertexColor
 vec4 n2 = sourceColor; // beefcb016db96bbf9d23991830a17fc3:99 VertexColor
 vec2 n3 = localUV*vec2(1.0,1.0); // beefcb016db96bbf9d23991830a17fc3:85 TextureCoordinate
 vec2 n4 = vec2(0.5,0.5); // beefcb016db96bbf9d23991830a17fc3:31 Constant2Vector
 float n5 = knifeSphere(n3,n4,0.5,0.0); // beefcb016db96bbf9d23991830a17fc3:80 SphereMask
 float n6 = ((n2).a*n5); // beefcb016db96bbf9d23991830a17fc3:64 Multiply
 emissive=(n1).rgb; opacity=n6; distortion=vec2(0.0,0.0);
}
void knifeMaterial201(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(30.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),0.0,0.0,0.0);
 vec4 n1 = sourceColor; // cd638b04afc9cb21a5dc84b6b04cd799:318 VertexColor
 vec4 n2 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // cd638b04afc9cb21a5dc84b6b04cd799:284 TextureSample
 vec3 n3 = ((n1).rgb*vec3((n2).g)); // cd638b04afc9cb21a5dc84b6b04cd799:164 Multiply
 float n4 = ((n2).g*(n1).a); // cd638b04afc9cb21a5dc84b6b04cd799:165 Multiply
 float n5 = 0.0010000000475; // cd638b04afc9cb21a5dc84b6b04cd799:238 ScalarParameter
 float n6 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n7 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n8 = (n6-n7); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n9 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n10 = (n8*n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n11 = clamp(n10,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n12 = n11; // cd638b04afc9cb21a5dc84b6b04cd799:153 MaterialFunctionCall
 float n13 = (n4*n12); // cd638b04afc9cb21a5dc84b6b04cd799:163 Multiply
 vec4 n14 = dynamic4; // cd638b04afc9cb21a5dc84b6b04cd799:147 DynamicParameter
 float n15 = ((n2).g*(n14).r); // cd638b04afc9cb21a5dc84b6b04cd799:162 Multiply
 emissive=n3; opacity=n13; distortion=vec2(n15);
}
void knifeMaterial202(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec2 n1 = localUV*vec2(7.0,0.699999988079); // 221a02712a49e20d69049a277be8e50c:1891 TextureCoordinate
 vec2 n2 = (n1+FxTime*vec2(0.0,-2.0)); // 221a02712a49e20d69049a277be8e50c:1755 Panner
 vec2 n3 = localUV*vec2(1.0,1.0); // 221a02712a49e20d69049a277be8e50c:1893 TextureCoordinate
 vec4 n4 = knifeSample(Sampler1,n3,true,ivec2(0,0)); // 221a02712a49e20d69049a277be8e50c:1931 TextureSample
 float n5 = 0.0500000007451; // 221a02712a49e20d69049a277be8e50c:1455 Constant
 float n6 = ((n4).r*n5); // 221a02712a49e20d69049a277be8e50c:1642 Multiply
 vec2 n7 = (n2+vec2(n6)); // 221a02712a49e20d69049a277be8e50c:1297 Add
 vec4 n8 = knifeSample(Sampler0,n7,true,ivec2(0,0)); // 221a02712a49e20d69049a277be8e50c:1930 TextureSample
 vec4 n9 = sourceColor; // 221a02712a49e20d69049a277be8e50c:1603 MeshEmitterVertexColor
 vec3 n10 = ((n8).rgb*(n9).rgb); // 221a02712a49e20d69049a277be8e50c:1644 Multiply
 float n11 = 2.0; // 221a02712a49e20d69049a277be8e50c:1462 Constant
 vec3 n12 = pow(max(n10,vec3(0.0)),vec3(n11)); // 221a02712a49e20d69049a277be8e50c:1765 Power
 float n13 = 10.0; // 221a02712a49e20d69049a277be8e50c:1463 Constant
 vec3 n14 = (n12*vec3(n13)); // 221a02712a49e20d69049a277be8e50c:1646 Multiply
 vec3 n15 = (n14+n10); // 221a02712a49e20d69049a277be8e50c:1298 Add
 vec4 n16 = sourceColor; // 221a02712a49e20d69049a277be8e50c:1603 MeshEmitterVertexColor
 vec3 n17 = vec3(0.0,0.0,facing); // 221a02712a49e20d69049a277be8e50c:1359 CameraVector
 vec3 n18 = vec3(0.0,0.0,1.0); // 221a02712a49e20d69049a277be8e50c:1532 Constant3Vector
 float n19 = dot(n17,n18); // 221a02712a49e20d69049a277be8e50c:1557 DotProduct
 float n20 = abs(n19); // 221a02712a49e20d69049a277be8e50c:1285 Abs
 float n21 = 3.0; // 221a02712a49e20d69049a277be8e50c:1461 Constant
 float n22 = pow(max(n20,0.0),n21); // 221a02712a49e20d69049a277be8e50c:1764 Power
 float n23 = 2.0; // 221a02712a49e20d69049a277be8e50c:1456 Constant
 float n24 = (n22*n23); // 221a02712a49e20d69049a277be8e50c:1643 Multiply
 vec2 n25 = localUV*vec2(1.0,1.0); // 221a02712a49e20d69049a277be8e50c:1892 TextureCoordinate
 float n26 = (n25).g; // 221a02712a49e20d69049a277be8e50c:1410 ComponentMask
 float n27 = (1.0-n26); // 221a02712a49e20d69049a277be8e50c:1746 OneMinus
 float n28 = (n27*n27); // 221a02712a49e20d69049a277be8e50c:1638 Multiply
 float n29 = (n24*n28); // 221a02712a49e20d69049a277be8e50c:1637 Multiply
 float n30 = ((n16).a*n29); // 221a02712a49e20d69049a277be8e50c:1645 Multiply
 float n31 = 0.00249999994412; // 221a02712a49e20d69049a277be8e50c:1457 Constant
 float n32 = 5.0; // 221a02712a49e20d69049a277be8e50c:1788 ScalarParameter
 float n33 = (n31/n32); // 221a02712a49e20d69049a277be8e50c:1555 Divide
 float n34 = sourceDepthUE; // 221a02712a49e20d69049a277be8e50c:1759 PixelDepth
 float n35 = (n33*n34); // 221a02712a49e20d69049a277be8e50c:1639 Multiply
 float n36 = 2.0; // 221a02712a49e20d69049a277be8e50c:1789 ScalarParameter
 float n37 = pow(max(n35,0.0),n36); // 221a02712a49e20d69049a277be8e50c:1766 Power
 float n38 = 20000.0; // 221a02712a49e20d69049a277be8e50c:1459 Constant
 float n39 = (n37*n38); // 221a02712a49e20d69049a277be8e50c:1641 Multiply
 float n40 = 1.0; // 221a02712a49e20d69049a277be8e50c:1460 Constant
 float n41 = clamp(n39,0.0,n40); // original Clamp
 float n42 = (n30*n41); // 221a02712a49e20d69049a277be8e50c:1640 Multiply
 emissive=n15; opacity=n42; distortion=vec2(0.0,0.0);
}
void knifeMaterial203(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.5,0.0,0.0,0.0);
 float n1 = 4.0; // b4f3eba9521b88bd862835ba50c51d1c:142 ScalarParameter
 vec4 n2 = vec4(1.0,0.307010293007,0.194035112858,1.0); // b4f3eba9521b88bd862835ba50c51d1c:182 VectorParameter
 vec4 n3 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // b4f3eba9521b88bd862835ba50c51d1c:175 TextureSampleParameter2D
 float n4 = 1.5; // b4f3eba9521b88bd862835ba50c51d1c:140 ScalarParameter
 vec3 n5 = pow(max((n3).rgb,vec3(0.0)),vec3(n4)); // b4f3eba9521b88bd862835ba50c51d1c:127 Power
 float n6 = 1.5; // b4f3eba9521b88bd862835ba50c51d1c:27 Constant
 vec3 n7 = pow(max((n3).rgb,vec3(0.0)),vec3(n6)); // b4f3eba9521b88bd862835ba50c51d1c:128 Power
 vec3 n8 = (n5+n7); // b4f3eba9521b88bd862835ba50c51d1c:10 Add
 float n9 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:143 ScalarParameter
 vec3 n10 = mix(n8,vec3(dot(n8,vec3(0.3,0.59,0.11))),n9); // b4f3eba9521b88bd862835ba50c51d1c:49 Desaturation
 vec3 n11 = ((n2).rgb*n10); // b4f3eba9521b88bd862835ba50c51d1c:90 Multiply
 vec3 n12 = (vec3(n1)*n11); // b4f3eba9521b88bd862835ba50c51d1c:89 Multiply
 vec4 n13 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:191 VertexColor
 vec3 n14 = (n12*(n13).rgb); // b4f3eba9521b88bd862835ba50c51d1c:86 Multiply
 vec4 n15 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:191 VertexColor
 float n16 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:139 ScalarParameter
 float n17 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n18 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n19 = (n17-n18); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n20 = n16; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n22 = clamp(n21,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n23 = n22; // b4f3eba9521b88bd862835ba50c51d1c:63 MaterialFunctionCall
 float n24 = ((n15).a*n23); // b4f3eba9521b88bd862835ba50c51d1c:87 Multiply
 emissive=n14; opacity=n24; distortion=vec2(0.0,0.0);
}
void knifeMaterial204(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // 6c6a6a68209b61c2f0fe0be4b5003662:66 TextureSample
 emissive=(n1).rgb; opacity=1.0; distortion=vec2(0.0,0.0);
}
void knifeMaterial205(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = sourceColor; // ad5b10f75e4aa54745ec16333aa30b72:1324 MeshEmitterVertexColor
 float n2 = 0.5; // ad5b10f75e4aa54745ec16333aa30b72:1520 ScalarParameter
 float n3 = 3.0; // ad5b10f75e4aa54745ec16333aa30b72:1521 ScalarParameter
 vec4 n4 = dynamic4; // ad5b10f75e4aa54745ec16333aa30b72:1321 MeshEmitterDynamicParameter
 float n5 = (n4).g; // ad5b10f75e4aa54745ec16333aa30b72:1090 ComponentMask
 vec4 n6 = dynamic4; // ad5b10f75e4aa54745ec16333aa30b72:1321 MeshEmitterDynamicParameter
 vec2 n7 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1416 TextureCoordinate
 vec2 n8 = n7; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:735 FunctionInput
 float n9 = n2; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:731 FunctionInput
 float n10 = n3; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:732 FunctionInput
 vec2 n11 = vec2(n9,n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:113 AppendVector
 vec2 n12 = (n8/n11); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:540 Divide
 float n13 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:305 Constant
 float n14 = (n9*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1125 Multiply
 float n15 = (n13/n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:539 Divide
 float n16 = (n6).r; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:733 FunctionInput
 float n17 = (n15*n16); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1126 Multiply
 float n18 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1502 Time
 float n19 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:734 FunctionInput
 float n20 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:730 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1129 Multiply
 float n22 = (n17+n21); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:37 Add
 float n23 = (n22*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1130 Multiply
 float n24 = fract(n23); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:594 Frac
 float n25 = (n9*n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1131 Multiply
 float n26 = floor(n25); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:580 Floor
 float n27 = fract(n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:593 Frac
 float n28 = (n10*n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1128 Multiply
 float n29 = floor(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:579 Floor
 vec2 n30 = vec2(n26,n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:111 AppendVector
 float n31 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:306 Constant
 float n32 = (n31/n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:541 Divide
 float n33 = (n31/n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:542 Divide
 vec2 n34 = vec2(n32,n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:112 AppendVector
 vec2 n35 = (n30*n34); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1127 Multiply
 vec2 n36 = (n12+n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:36 Add
 vec2 n37 = n36; // ad5b10f75e4aa54745ec16333aa30b72:1300 MaterialFunctionCall
 float n38 = 0.5; // ad5b10f75e4aa54745ec16333aa30b72:1517 ScalarParameter
 vec2 n39 = fxRadialBoostRotateUV(n37,vec2(0.5,0.5),n38*3.1400001049); // ad5b10f75e4aa54745ec16333aa30b72:1511 Rotator
 vec2 n40 = (n39+FxTime*vec2(0.0,5.0)); // ad5b10f75e4aa54745ec16333aa30b72:1486 Panner
 vec4 n41 = knifeSample(Sampler0,n40,true,ivec2(0,0)); // ad5b10f75e4aa54745ec16333aa30b72:1726 TextureSample
 float n42 = 2.0; // ad5b10f75e4aa54745ec16333aa30b72:1519 ScalarParameter
 float n43 = pow(max((n41).r,0.0),n42); // ad5b10f75e4aa54745ec16333aa30b72:1491 Power
 vec3 n44 = ((n1).rgb*vec3(n43)); // ad5b10f75e4aa54745ec16333aa30b72:1329 Multiply
 vec2 n45 = localUV*vec2(1.0,1.0); // ad5b10f75e4aa54745ec16333aa30b72:1694 TextureCoordinate
 vec4 n46 = dynamic4; // ad5b10f75e4aa54745ec16333aa30b72:1321 MeshEmitterDynamicParameter
 float n47 = 0.0; // ad5b10f75e4aa54745ec16333aa30b72:1105 Constant
 vec2 n48 = vec2((n46).a,n47); // ad5b10f75e4aa54745ec16333aa30b72:997 AppendVector
 float n49 = -0.20000000298; // ad5b10f75e4aa54745ec16333aa30b72:1106 Constant
 vec2 n50 = (n48+vec2(n49)); // ad5b10f75e4aa54745ec16333aa30b72:941 Add
 float n51 = 1.20000004768; // ad5b10f75e4aa54745ec16333aa30b72:1107 Constant
 vec2 n52 = (n50*vec2(n51)); // ad5b10f75e4aa54745ec16333aa30b72:1332 Multiply
 vec2 n53 = (n45+n52); // ad5b10f75e4aa54745ec16333aa30b72:942 Add
 vec4 n54 = knifeSample(Sampler1,n53,true,ivec2(1,0)); // ad5b10f75e4aa54745ec16333aa30b72:1725 TextureSample
 vec3 n55 = (n44*(n54).rgb); // ad5b10f75e4aa54745ec16333aa30b72:1330 Multiply
 float n56 = 0.10000000149; // ad5b10f75e4aa54745ec16333aa30b72:1104 Constant
 float n57 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1501 Time
 float n58 = n56; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:729 FunctionInput
 float n59 = (n57/n58); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:538 Divide
 float n60 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:304 Constant
 float n61 = n60; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:728 FunctionInput
 float n62 = (n59+n61); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:35 Add
 float n63 = sin(n62*6.28318530718); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1325 Sine
 float n64 = (n63+1.0)*0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:469 ConstantBiasScale
 float n65 = n64; // ad5b10f75e4aa54745ec16333aa30b72:1301 MaterialFunctionCall
 vec3 n66 = vec3(0.0,0.0,facing); // ad5b10f75e4aa54745ec16333aa30b72:1020 CameraVector
 vec3 n67 = vec3(0.0,0.0,1.0); // ad5b10f75e4aa54745ec16333aa30b72:1214 Constant3Vector
 float n68 = dot(n66,n67); // ad5b10f75e4aa54745ec16333aa30b72:1257 DotProduct
 float n69 = abs(n68); // ad5b10f75e4aa54745ec16333aa30b72:938 Abs
 float n70 = clamp(n69,0.0,1.0); // ad5b10f75e4aa54745ec16333aa30b72:1228 ConstantClamp
 float n71 = 2.0; // ad5b10f75e4aa54745ec16333aa30b72:1515 ScalarParameter
 float n72 = pow(max(n70,0.0),n71); // ad5b10f75e4aa54745ec16333aa30b72:1492 Power
 vec2 n73 = localUV*vec2(1.0,1.0); // ad5b10f75e4aa54745ec16333aa30b72:1692 TextureCoordinate
 float n74 = (n73).r; // ad5b10f75e4aa54745ec16333aa30b72:1088 ComponentMask
 float n75 = 0.0; // ad5b10f75e4aa54745ec16333aa30b72:1518 ScalarParameter
 float n76 = 4.0; // ad5b10f75e4aa54745ec16333aa30b72:1516 ScalarParameter
 float n77 = n74; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:668 FunctionInput
 float n78 = n75; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:669 FunctionInput
 float n79 = (n77+n78); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:22 Add
 float n80 = n76; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:670 FunctionInput
 float n81 = (n79*n80); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1102 Multiply
 float n82 = n81; // ad5b10f75e4aa54745ec16333aa30b72:1299 MaterialFunctionCall
 float n83 = clamp(n82,0.0,1.0); // ad5b10f75e4aa54745ec16333aa30b72:1226 ConstantClamp
 vec2 n84 = localUV*vec2(1.0,1.0); // ad5b10f75e4aa54745ec16333aa30b72:1693 TextureCoordinate
 float n85 = (n84).r; // ad5b10f75e4aa54745ec16333aa30b72:1089 ComponentMask
 float n86 = (1.0-n85); // ad5b10f75e4aa54745ec16333aa30b72:1476 OneMinus
 float n87 = n86; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:668 FunctionInput
 float n88 = n75; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:669 FunctionInput
 float n89 = (n87+n88); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:22 Add
 float n90 = n76; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:670 FunctionInput
 float n91 = (n89*n90); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1102 Multiply
 float n92 = n91; // ad5b10f75e4aa54745ec16333aa30b72:1302 MaterialFunctionCall
 float n93 = clamp(n92,0.0,1.0); // ad5b10f75e4aa54745ec16333aa30b72:1227 ConstantClamp
 float n94 = (n83*n93); // ad5b10f75e4aa54745ec16333aa30b72:1327 Multiply
 float n95 = (n72*n94); // ad5b10f75e4aa54745ec16333aa30b72:1328 Multiply
 float n96 = (n65*n95); // ad5b10f75e4aa54745ec16333aa30b72:1331 Multiply
 emissive=n55; opacity=n96; distortion=vec2(0.0,0.0);
}
void knifeMaterial206(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(mix(0.0,3.0,particleSeed),mix(5.0,8.0,particleSeed),0.0,0.0);
 vec4 n1 = sourceColor; // 2178f0e20fb736870bb52a85baab2adf:266 MeshEmitterVertexColor
 float n2 = 1.0; // 2178f0e20fb736870bb52a85baab2adf:292 ScalarParameter
 float n3 = 4.0; // 2178f0e20fb736870bb52a85baab2adf:293 ScalarParameter
 vec4 n4 = dynamic4; // 2178f0e20fb736870bb52a85baab2adf:265 MeshEmitterDynamicParameter
 float n5 = (n4).g; // 2178f0e20fb736870bb52a85baab2adf:243 ComponentMask
 vec4 n6 = dynamic4; // 2178f0e20fb736870bb52a85baab2adf:265 MeshEmitterDynamicParameter
 vec2 n7 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1416 TextureCoordinate
 vec2 n8 = n7; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:735 FunctionInput
 float n9 = n2; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:731 FunctionInput
 float n10 = n3; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:732 FunctionInput
 vec2 n11 = vec2(n9,n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:113 AppendVector
 vec2 n12 = (n8/n11); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:540 Divide
 float n13 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:305 Constant
 float n14 = (n9*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1125 Multiply
 float n15 = (n13/n14); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:539 Divide
 float n16 = (n6).r; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:733 FunctionInput
 float n17 = (n15*n16); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1126 Multiply
 float n18 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1502 Time
 float n19 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:734 FunctionInput
 float n20 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:730 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1129 Multiply
 float n22 = (n17+n21); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:37 Add
 float n23 = (n22*n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1130 Multiply
 float n24 = fract(n23); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:594 Frac
 float n25 = (n9*n24); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1131 Multiply
 float n26 = floor(n25); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:580 Floor
 float n27 = fract(n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:593 Frac
 float n28 = (n10*n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1128 Multiply
 float n29 = floor(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:579 Floor
 vec2 n30 = vec2(n26,n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:111 AppendVector
 float n31 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:306 Constant
 float n32 = (n31/n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:541 Divide
 float n33 = (n31/n10); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:542 Divide
 vec2 n34 = vec2(n32,n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:112 AppendVector
 vec2 n35 = (n30*n34); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1127 Multiply
 vec2 n36 = (n12+n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:36 Add
 vec2 n37 = n36; // 2178f0e20fb736870bb52a85baab2adf:262 MaterialFunctionCall
 vec2 n38 = localUV*vec2(1.0,1.0); // 2178f0e20fb736870bb52a85baab2adf:296 TextureCoordinate
 vec2 n39 = (n38+FxTime*vec2(0.0,0.5)); // 2178f0e20fb736870bb52a85baab2adf:282 Panner
 vec4 n40 = knifeSample(Sampler1,n39,true,ivec2(0,0)); // 2178f0e20fb736870bb52a85baab2adf:301 TextureSample
 vec2 n41 = ((n40).rgb).rg; // 2178f0e20fb736870bb52a85baab2adf:241 ComponentMask
 float n42 = 0.20000000298; // 2178f0e20fb736870bb52a85baab2adf:255 Constant
 vec2 n43 = (n41*vec2(n42)); // 2178f0e20fb736870bb52a85baab2adf:269 Multiply
 vec2 n44 = localUV*vec2(1.0,1.0); // 2178f0e20fb736870bb52a85baab2adf:297 TextureCoordinate
 float n45 = (n44).r; // 2178f0e20fb736870bb52a85baab2adf:242 ComponentMask
 float n46 = (1.0-n45); // 2178f0e20fb736870bb52a85baab2adf:280 OneMinus
 float n47 = (n46*n45); // 2178f0e20fb736870bb52a85baab2adf:271 Multiply
 float n48 = 2.0; // 2178f0e20fb736870bb52a85baab2adf:246 Constant
 float n49 = (n47*n48); // 2178f0e20fb736870bb52a85baab2adf:272 Multiply
 vec2 n50 = (n43*vec2(n49)); // 2178f0e20fb736870bb52a85baab2adf:270 Multiply
 vec2 n51 = (n37+n50); // 2178f0e20fb736870bb52a85baab2adf:237 Add
 float n52 = 0.5; // 2178f0e20fb736870bb52a85baab2adf:289 ScalarParameter
 vec2 n53 = fxRadialBoostRotateUV(n51,vec2(0.5,0.5),n52*3.1400001049); // 2178f0e20fb736870bb52a85baab2adf:286 Rotator
 vec4 n54 = knifeSample(Sampler0,n53,true,ivec2(1,1)); // 2178f0e20fb736870bb52a85baab2adf:303 TextureSampleParameter2D
 float n55 = 1.5; // 2178f0e20fb736870bb52a85baab2adf:254 Constant
 float n56 = pow(max((n54).r,0.0),n55); // 2178f0e20fb736870bb52a85baab2adf:284 Power
 float n57 = 8.0; // 2178f0e20fb736870bb52a85baab2adf:247 Constant
 float n58 = pow(max((n54).r,0.0),n57); // 2178f0e20fb736870bb52a85baab2adf:283 Power
 float n59 = 16.0; // 2178f0e20fb736870bb52a85baab2adf:251 Constant
 float n60 = (n58*n59); // 2178f0e20fb736870bb52a85baab2adf:267 Multiply
 float n61 = (n56+n60); // 2178f0e20fb736870bb52a85baab2adf:236 Add
 vec3 n62 = ((n1).rgb*vec3(n61)); // 2178f0e20fb736870bb52a85baab2adf:268 Multiply
 float n63 = 0.10000000149; // 2178f0e20fb736870bb52a85baab2adf:249 Constant
 float n64 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1501 Time
 float n65 = n63; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:729 FunctionInput
 float n66 = (n64/n65); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:538 Divide
 float n67 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:304 Constant
 float n68 = n67; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:728 FunctionInput
 float n69 = (n66+n68); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:35 Add
 float n70 = sin(n69*6.28318530718); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1325 Sine
 float n71 = (n70+1.0)*0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:469 ConstantBiasScale
 float n72 = n71; // 2178f0e20fb736870bb52a85baab2adf:263 MaterialFunctionCall
 vec3 n73 = vec3(0.0,0.0,facing); // 2178f0e20fb736870bb52a85baab2adf:238 CameraVector
 vec3 n74 = vec3(0.0,0.0,1.0); // 2178f0e20fb736870bb52a85baab2adf:256 Constant3Vector
 float n75 = dot(n73,n74); // 2178f0e20fb736870bb52a85baab2adf:260 DotProduct
 float n76 = abs(n75); // 2178f0e20fb736870bb52a85baab2adf:234 Abs
 float n77 = clamp(n76,0.0,1.0); // 2178f0e20fb736870bb52a85baab2adf:257 ConstantClamp
 float n78 = (n77*n77); // 2178f0e20fb736870bb52a85baab2adf:275 Multiply
 float n79 = (n72*n78); // 2178f0e20fb736870bb52a85baab2adf:276 Multiply
 float n80 = 1.0; // 2178f0e20fb736870bb52a85baab2adf:291 ScalarParameter
 float n81 = fxRadialBoostDepthAlpha(n79,n80,200.0,sourceDepthUE,destinationDepthUE); // 2178f0e20fb736870bb52a85baab2adf:259 DepthBiasedAlpha
 vec2 n82 = localUV*vec2(1.0,1.0); // 2178f0e20fb736870bb52a85baab2adf:298 TextureCoordinate
 float n83 = (n82).r; // 2178f0e20fb736870bb52a85baab2adf:240 ComponentMask
 float n84 = (1.0-n83); // 2178f0e20fb736870bb52a85baab2adf:281 OneMinus
 float n85 = (n83*n84); // 2178f0e20fb736870bb52a85baab2adf:277 Multiply
 float n86 = 2.0; // 2178f0e20fb736870bb52a85baab2adf:252 Constant
 float n87 = pow(max(n85,0.0),n86); // 2178f0e20fb736870bb52a85baab2adf:285 Power
 float n88 = 5.0; // 2178f0e20fb736870bb52a85baab2adf:253 Constant
 float n89 = (n87*n88); // 2178f0e20fb736870bb52a85baab2adf:278 Multiply
 float n90 = clamp(n89,0.0,1.0); // 2178f0e20fb736870bb52a85baab2adf:258 ConstantClamp
 float n91 = (n81*n90); // 2178f0e20fb736870bb52a85baab2adf:279 Multiply
 emissive=n62; opacity=n91; distortion=vec2(0.0,0.0);
}
void knifeMaterial207(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(0.5,8.0,clamp((age-(0.0))/1.0,0.0,1.0)):8.0),2.0,50.0,0.0);
 vec4 n1 = sourceColor; // 4f128d3677c342e4aa3768db20c2756e:3146 VertexColor
 vec2 n2 = localUV*vec2(1.0,1.0); // 4f128d3677c342e4aa3768db20c2756e:3045 TextureCoordinate
 vec2 n3 = localUV*vec2(1.5,1.5); // 4f128d3677c342e4aa3768db20c2756e:3044 TextureCoordinate
 vec2 n4 = (n3+FxTime*vec2(-1.5,0.0)); // 4f128d3677c342e4aa3768db20c2756e:2953 Panner
 vec4 n5 = knifeSample(Sampler1,n4,true,ivec2(0,0)); // 4f128d3677c342e4aa3768db20c2756e:3080 TextureSample
 vec2 n6 = ((n5).rgb).rg; // 4f128d3677c342e4aa3768db20c2756e:2605 ComponentMask
 float n7 = 0.40000000596; // 4f128d3677c342e4aa3768db20c2756e:2990 ScalarParameter
 vec2 n8 = (n6*vec2(n7)); // 4f128d3677c342e4aa3768db20c2756e:2836 Multiply
 vec2 n9 = (n2+n8); // 4f128d3677c342e4aa3768db20c2756e:2512 Add
 vec4 n10 = knifeSample(Sampler0,n9,true,ivec2(0,0)); // 4f128d3677c342e4aa3768db20c2756e:3104 TextureSampleParameter2D
 vec4 n11 = dynamic4; // 4f128d3677c342e4aa3768db20c2756e:2761 DynamicParameter
 vec3 n12 = pow(max((n10).rgb,vec3(0.0)),vec3((n11).g)); // 4f128d3677c342e4aa3768db20c2756e:2965 Power
 vec4 n13 = dynamic4; // 4f128d3677c342e4aa3768db20c2756e:2761 DynamicParameter
 vec3 n14 = (n12*vec3((n13).b)); // 4f128d3677c342e4aa3768db20c2756e:2834 Multiply
 vec3 n15 = ((n1).rgb*n14); // 4f128d3677c342e4aa3768db20c2756e:2837 Multiply
 vec4 n16 = dynamic4; // 4f128d3677c342e4aa3768db20c2756e:2761 DynamicParameter
 vec3 n17 = pow(max((n10).rgb,vec3(0.0)),vec3((n16).r)); // 4f128d3677c342e4aa3768db20c2756e:2964 Power
 float n18 = 0.019999999553; // 4f128d3677c342e4aa3768db20c2756e:2650 Constant
 float n19 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n20 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n21 = (n19-n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n22 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n23 = (n21*n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n24 = clamp(n23,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n25 = n24; // 4f128d3677c342e4aa3768db20c2756e:2770 MaterialFunctionCall
 vec3 n26 = (n17*vec3(n25)); // 4f128d3677c342e4aa3768db20c2756e:2835 Multiply
 emissive=n15; opacity=(n26).x; distortion=vec2(0.0,0.0);
}
void knifeMaterial208(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(1.0,0.622198224068,0.275961875916,1.0); // 786e44aba9c423a0eeb9ccf0fbe0dfdf:829 VectorParameter
 float n2 = 200.0; // 786e44aba9c423a0eeb9ccf0fbe0dfdf:674 ScalarParameter
 vec4 n3 = knifeAtlasSample(Sampler0,true); // 786e44aba9c423a0eeb9ccf0fbe0dfdf:764 TextureSampleParameterSubUV
 vec3 n4 = clamp((n3).rgb,vec3(0.0),vec3(1.0)); // 786e44aba9c423a0eeb9ccf0fbe0dfdf:204 ConstantClamp
 float n5 = 4.0; // 786e44aba9c423a0eeb9ccf0fbe0dfdf:675 ScalarParameter
 vec3 n6 = pow(max(n4,vec3(0.0)),vec3(n5)); // 786e44aba9c423a0eeb9ccf0fbe0dfdf:523 Power
 vec3 n7 = (vec3(n2)*n6); // 786e44aba9c423a0eeb9ccf0fbe0dfdf:470 Multiply
 vec3 n8 = (n7+(n3).rgb); // 786e44aba9c423a0eeb9ccf0fbe0dfdf:59 Add
 float n9 = 0.300000011921; // 786e44aba9c423a0eeb9ccf0fbe0dfdf:673 ScalarParameter
 vec3 n10 = mix(n8,vec3(dot(n8,vec3(0.3,0.59,0.11))),n9); // 786e44aba9c423a0eeb9ccf0fbe0dfdf:229 Desaturation
 vec3 n11 = ((n1).rgb*n10); // 786e44aba9c423a0eeb9ccf0fbe0dfdf:471 Multiply
 vec4 n12 = sourceColor; // 786e44aba9c423a0eeb9ccf0fbe0dfdf:845 VertexColor
 vec3 n13 = (n11*(n12).rgb); // 786e44aba9c423a0eeb9ccf0fbe0dfdf:472 Multiply
 vec4 n14 = sourceColor; // 786e44aba9c423a0eeb9ccf0fbe0dfdf:845 VertexColor
 float n15 = 0.899999976158; // 786e44aba9c423a0eeb9ccf0fbe0dfdf:676 ScalarParameter
 float n16 = fxRadialBoostDepthAlpha((n14).a,n15,512.0,sourceDepthUE,destinationDepthUE); // 786e44aba9c423a0eeb9ccf0fbe0dfdf:217 DepthBiasedAlpha
 emissive=n13; opacity=n16; distortion=vec2(0.0,0.0);
}
void knifeMaterial209(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:144 ScalarParameter
 vec4 n2 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:183 VectorParameter
 float n3 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:31 Constant
 float n4 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:145 ScalarParameter
 vec2 n5 = localUV*vec2(1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:169 TextureCoordinate
 vec4 n6 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:40 Constant4Vector
 vec2 n7 = (n6).rg; // b4f3eba9521b88bd862835ba50c51d1c:21 ComponentMask
 vec2 n8 = (n5*n7); // b4f3eba9521b88bd862835ba50c51d1c:94 Multiply
 float n9 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:29 Constant
 vec2 n10 = (n7/vec2(n9)); // b4f3eba9521b88bd862835ba50c51d1c:51 Divide
 vec2 n11 = (n8-n10); // b4f3eba9521b88bd862835ba50c51d1c:165 Subtract
 float n12 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:30 Constant
 vec2 n13 = (n11*vec2(n12)); // b4f3eba9521b88bd862835ba50c51d1c:93 Multiply
 float n14 = dot(n13,n13); // b4f3eba9521b88bd862835ba50c51d1c:56 DotProduct
 float n15 = sqrt(n14); // b4f3eba9521b88bd862835ba50c51d1c:160 SquareRoot
 float n16 = (n4/n15); // b4f3eba9521b88bd862835ba50c51d1c:50 Divide
 float n17 = (n3+n16); // b4f3eba9521b88bd862835ba50c51d1c:11 Add
 vec3 n18 = ((n2).rgb*vec3(n17)); // b4f3eba9521b88bd862835ba50c51d1c:98 Multiply
 vec3 n19 = (vec3(n1)*n18); // b4f3eba9521b88bd862835ba50c51d1c:99 Multiply
 vec4 n20 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec3 n21 = (n19*(n20).rgb); // b4f3eba9521b88bd862835ba50c51d1c:96 Multiply
 vec4 n22 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec2 n23 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1429 TextureCoordinate
 vec2 n24 = n23; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:839 FunctionInput
 float n25 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:378 Constant
 float n26 = n25; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:840 FunctionInput
 float n27 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:379 Constant
 float n28 = n27; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:841 FunctionInput
 vec2 n29 = vec2(n26,n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:128 AppendVector
 vec2 n30 = (n24+n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:73 Add
 float n31 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:380 Constant
 float n32 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:381 Constant
 float n33 = n32; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:838 FunctionInput
 float n34 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:382 Constant
 float n35 = n34; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:842 FunctionInput
 float n36 = knifeSphere(n30,vec2(n31),n33,n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1345 SphereMask
 float n37 = n36; // b4f3eba9521b88bd862835ba50c51d1c:64 MaterialFunctionCall
 float n38 = (n37*n37); // b4f3eba9521b88bd862835ba50c51d1c:95 Multiply
 float n39 = (n38*n38); // b4f3eba9521b88bd862835ba50c51d1c:100 Multiply
 float n40 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:28 Constant
 float n41 = n40; // b4f3eba9521b88bd862835ba50c51d1c:163 StaticSwitchParameter
 float n42 = (n39*n41); // b4f3eba9521b88bd862835ba50c51d1c:91 Multiply
 float n43 = ((n22).a*n42); // b4f3eba9521b88bd862835ba50c51d1c:97 Multiply
 float n44 = 0.20000000298; // b4f3eba9521b88bd862835ba50c51d1c:146 ScalarParameter
 float n45 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n46 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n47 = (n45-n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n48 = n44; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n49 = (n47*n48); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n50 = clamp(n49,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n51 = n50; // b4f3eba9521b88bd862835ba50c51d1c:66 MaterialFunctionCall
 float n52 = (n43*n51); // b4f3eba9521b88bd862835ba50c51d1c:92 Multiply
 emissive=n21; opacity=n52; distortion=vec2(0.0,0.0);
}
void knifeMaterial210(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(-1.0,1.0,clamp((age-(0.0))/1.0,0.0,1.0)):1.0),0.0,0.0,0.0);
 vec4 n1 = vec4(1.0,1.0,1.0,1.0); // d5e8d993048b59248267766c164a16ab:2768 VectorParameter
 vec4 n2 = sourceColor; // d5e8d993048b59248267766c164a16ab:2477 MeshEmitterVertexColor
 vec2 n3 = localUV*vec2(1.0,1.0); // d5e8d993048b59248267766c164a16ab:2701 TextureCoordinate
 float n4 = 0.0; // d5e8d993048b59248267766c164a16ab:2354 Constant
 vec4 n5 = dynamic4; // d5e8d993048b59248267766c164a16ab:2475 MeshEmitterDynamicParameter
 float n6 = (n5).r; // d5e8d993048b59248267766c164a16ab:2332 ComponentMask
 vec2 n7 = vec2(n4,n6); // d5e8d993048b59248267766c164a16ab:2282 AppendVector
 vec2 n8 = (n3+n7); // d5e8d993048b59248267766c164a16ab:2249 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(0,1)); // d5e8d993048b59248267766c164a16ab:2740 TextureSampleParameter2D
 vec3 n10 = ((n2).rgb*(n9).rgb); // d5e8d993048b59248267766c164a16ab:2483 Multiply
 vec3 n11 = ((n1).rgb*n10); // d5e8d993048b59248267766c164a16ab:2484 Multiply
 vec4 n12 = sourceColor; // d5e8d993048b59248267766c164a16ab:2477 MeshEmitterVertexColor
 vec2 n13 = localUV*vec2(1.0,1.0); // d5e8d993048b59248267766c164a16ab:2702 TextureCoordinate
 float n14 = (n13).g; // d5e8d993048b59248267766c164a16ab:2331 ComponentMask
 float n15 = (1.0-n14); // d5e8d993048b59248267766c164a16ab:2581 OneMinus
 float n16 = (n15*n14); // d5e8d993048b59248267766c164a16ab:2479 Multiply
 float n17 = 2.0; // d5e8d993048b59248267766c164a16ab:2355 Constant
 float n18 = pow(max(n16,0.0),n17); // d5e8d993048b59248267766c164a16ab:2594 Power
 float n19 = 7.0; // d5e8d993048b59248267766c164a16ab:2356 Constant
 float n20 = (n18*n19); // d5e8d993048b59248267766c164a16ab:2480 Multiply
 float n21 = clamp(n20,0.0,1.0); // d5e8d993048b59248267766c164a16ab:2427 ConstantClamp
 float n22 = ((n12).a*n21); // d5e8d993048b59248267766c164a16ab:2481 Multiply
 emissive=n11; opacity=n22; distortion=vec2(0.0,0.0);
}
void knifeMaterial211(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(1.0,5.0,clamp((age-(0.0))/1.0,0.0,1.0)):5.0),2.0,50.0,0.0);
 vec4 n1 = sourceColor; // 4f128d3677c342e4aa3768db20c2756e:3146 VertexColor
 vec2 n2 = localUV*vec2(1.0,1.0); // 4f128d3677c342e4aa3768db20c2756e:3045 TextureCoordinate
 vec2 n3 = localUV*vec2(1.5,1.5); // 4f128d3677c342e4aa3768db20c2756e:3044 TextureCoordinate
 vec2 n4 = (n3+FxTime*vec2(-1.5,0.0)); // 4f128d3677c342e4aa3768db20c2756e:2953 Panner
 vec4 n5 = knifeSample(Sampler1,n4,true,ivec2(0,0)); // 4f128d3677c342e4aa3768db20c2756e:3080 TextureSample
 vec2 n6 = ((n5).rgb).rg; // 4f128d3677c342e4aa3768db20c2756e:2605 ComponentMask
 float n7 = 0.40000000596; // 4f128d3677c342e4aa3768db20c2756e:2990 ScalarParameter
 vec2 n8 = (n6*vec2(n7)); // 4f128d3677c342e4aa3768db20c2756e:2836 Multiply
 vec2 n9 = (n2+n8); // 4f128d3677c342e4aa3768db20c2756e:2512 Add
 vec4 n10 = knifeSample(Sampler0,n9,true,ivec2(0,0)); // 4f128d3677c342e4aa3768db20c2756e:3104 TextureSampleParameter2D
 vec4 n11 = dynamic4; // 4f128d3677c342e4aa3768db20c2756e:2761 DynamicParameter
 vec3 n12 = pow(max((n10).rgb,vec3(0.0)),vec3((n11).g)); // 4f128d3677c342e4aa3768db20c2756e:2965 Power
 vec4 n13 = dynamic4; // 4f128d3677c342e4aa3768db20c2756e:2761 DynamicParameter
 vec3 n14 = (n12*vec3((n13).b)); // 4f128d3677c342e4aa3768db20c2756e:2834 Multiply
 vec3 n15 = ((n1).rgb*n14); // 4f128d3677c342e4aa3768db20c2756e:2837 Multiply
 vec4 n16 = dynamic4; // 4f128d3677c342e4aa3768db20c2756e:2761 DynamicParameter
 vec3 n17 = pow(max((n10).rgb,vec3(0.0)),vec3((n16).r)); // 4f128d3677c342e4aa3768db20c2756e:2964 Power
 float n18 = 0.019999999553; // 4f128d3677c342e4aa3768db20c2756e:2650 Constant
 float n19 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n20 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n21 = (n19-n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n22 = n18; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n23 = (n21*n22); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n24 = clamp(n23,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n25 = n24; // 4f128d3677c342e4aa3768db20c2756e:2770 MaterialFunctionCall
 vec3 n26 = (n17*vec3(n25)); // 4f128d3677c342e4aa3768db20c2756e:2835 Multiply
 emissive=n15; opacity=(n26).x; distortion=vec2(0.0,0.0);
}
void knifeMaterial212(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(mix(1.0,0.0,particleSeed),0.0,0.0,0.0);
 float n1 = 0.5; // 57044a21c99486ba0b09884e6f8e00bf:3025 ScalarParameter
 vec4 n2 = vec4(1.0,1.0,1.0,1.0); // 57044a21c99486ba0b09884e6f8e00bf:3371 VectorParameter
 float n3 = 0.0; // 57044a21c99486ba0b09884e6f8e00bf:2204 Constant
 float n4 = 0.0299999993294; // 57044a21c99486ba0b09884e6f8e00bf:3026 ScalarParameter
 vec2 n5 = localUV*vec2(1.0,1.0); // 57044a21c99486ba0b09884e6f8e00bf:3132 TextureCoordinate
 vec4 n6 = vec4(1.0,1.0,1.0,1.0); // 57044a21c99486ba0b09884e6f8e00bf:2343 Constant4Vector
 vec2 n7 = (n6).rg; // 57044a21c99486ba0b09884e6f8e00bf:2100 ComponentMask
 vec2 n8 = (n5*n7); // 57044a21c99486ba0b09884e6f8e00bf:2632 Multiply
 float n9 = 2.0; // 57044a21c99486ba0b09884e6f8e00bf:2202 Constant
 vec2 n10 = (n7/vec2(n9)); // 57044a21c99486ba0b09884e6f8e00bf:2391 Divide
 vec2 n11 = (n8-n10); // 57044a21c99486ba0b09884e6f8e00bf:3073 Subtract
 float n12 = 0.5; // 57044a21c99486ba0b09884e6f8e00bf:2203 Constant
 vec2 n13 = (n11*vec2(n12)); // 57044a21c99486ba0b09884e6f8e00bf:2631 Multiply
 float n14 = dot(n13,n13); // 57044a21c99486ba0b09884e6f8e00bf:2396 DotProduct
 float n15 = sqrt(n14); // 57044a21c99486ba0b09884e6f8e00bf:3056 SquareRoot
 float n16 = (n4/n15); // 57044a21c99486ba0b09884e6f8e00bf:2390 Divide
 float n17 = (n3+n16); // 57044a21c99486ba0b09884e6f8e00bf:1940 Add
 vec2 n18 = fxRadialBoostRotateUV(localUV,vec2(0.5,0.5),FxTime*1.0); // 57044a21c99486ba0b09884e6f8e00bf:2992 Rotator
 vec4 n19 = knifeSample(Sampler0,n18,true,ivec2(0,0)); // 57044a21c99486ba0b09884e6f8e00bf:3266 TextureSample
 float n20 = (n17+(n19).r); // 57044a21c99486ba0b09884e6f8e00bf:1941 Add
 vec3 n21 = ((n2).rgb*vec3(n20)); // 57044a21c99486ba0b09884e6f8e00bf:2636 Multiply
 vec3 n22 = (vec3(n1)*n21); // 57044a21c99486ba0b09884e6f8e00bf:2637 Multiply
 vec4 n23 = sourceColor; // 57044a21c99486ba0b09884e6f8e00bf:3391 VertexColor
 vec3 n24 = (n22*(n23).rgb); // 57044a21c99486ba0b09884e6f8e00bf:2634 Multiply
 vec4 n25 = sourceColor; // 57044a21c99486ba0b09884e6f8e00bf:3391 VertexColor
 vec2 n26 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1429 TextureCoordinate
 vec2 n27 = n26; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:839 FunctionInput
 float n28 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:378 Constant
 float n29 = n28; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:840 FunctionInput
 float n30 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:379 Constant
 float n31 = n30; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:841 FunctionInput
 vec2 n32 = vec2(n29,n31); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:128 AppendVector
 vec2 n33 = (n27+n32); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:73 Add
 float n34 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:380 Constant
 float n35 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:381 Constant
 float n36 = n35; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:838 FunctionInput
 float n37 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:382 Constant
 float n38 = n37; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:842 FunctionInput
 float n39 = knifeSphere(n33,vec2(n34),n36,n38); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1345 SphereMask
 float n40 = n39; // 57044a21c99486ba0b09884e6f8e00bf:2462 MaterialFunctionCall
 float n41 = (n40*n40); // 57044a21c99486ba0b09884e6f8e00bf:2633 Multiply
 float n42 = (n41*n41); // 57044a21c99486ba0b09884e6f8e00bf:2638 Multiply
 float n43 = ((n25).a*n42); // 57044a21c99486ba0b09884e6f8e00bf:2635 Multiply
 float n44 = 0.00999999977648; // 57044a21c99486ba0b09884e6f8e00bf:3027 ScalarParameter
 float n45 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n46 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n47 = (n45-n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n48 = n44; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n49 = (n47*n48); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n50 = clamp(n49,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n51 = n50; // 57044a21c99486ba0b09884e6f8e00bf:2463 MaterialFunctionCall
 float n52 = (n43*n51); // 57044a21c99486ba0b09884e6f8e00bf:2630 Multiply
 emissive=n24; opacity=n52; distortion=vec2(0.0,0.0);
}
void knifeMaterial213(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(1.0,8.0,clamp((age-(0.0))/1.0,0.0,1.0)):8.0),0.0,0.0,0.0);
 vec4 n1 = sourceColor; // 4b09246d081be4ad12fbbc03b0483b21:3646 VertexColor
 vec2 n2 = localUV*vec2(1.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:3368 TextureCoordinate
 vec2 n3 = localUV*vec2(1.5,1.5); // 4b09246d081be4ad12fbbc03b0483b21:3367 TextureCoordinate
 vec2 n4 = (n3+FxTime*vec2(-1.5,0.0)); // 4b09246d081be4ad12fbbc03b0483b21:2871 Panner
 vec4 n5 = knifeSample(Sampler1,n4,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3417 TextureSample
 vec2 n6 = ((n5).rgb).rg; // 4b09246d081be4ad12fbbc03b0483b21:1899 ComponentMask
 float n7 = 0.20000000298; // 4b09246d081be4ad12fbbc03b0483b21:3173 ScalarParameter
 vec2 n8 = (n6*vec2(n7)); // 4b09246d081be4ad12fbbc03b0483b21:2744 Multiply
 vec2 n9 = (n2+n8); // 4b09246d081be4ad12fbbc03b0483b21:1686 Add
 vec4 n10 = knifeSample(Sampler0,n9,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3517 TextureSampleParameter2D
 vec4 n11 = dynamic4; // 4b09246d081be4ad12fbbc03b0483b21:2344 DynamicParameter
 vec3 n12 = pow(max((n10).rgb,vec3(0.0)),vec3((n11).r)); // 4b09246d081be4ad12fbbc03b0483b21:2917 Power
 emissive=(n1).rgb; opacity=(n12).x; distortion=vec2(0.0,0.0);
}
void knifeMaterial214(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = vec4(1.0,1.0,1.0,0.5); // 4537ea3db9c2db7a68393bd5a8cabf13:4776 VectorParameter
 vec4 n2 = vec4(1.0,1.0,1.0,0.5); // 4537ea3db9c2db7a68393bd5a8cabf13:4776 VectorParameter
 vec3 n3 = ((n1).rgb*vec3((n2).a)); // 4537ea3db9c2db7a68393bd5a8cabf13:4556 Multiply
 vec4 n4 = sourceColor; // 4537ea3db9c2db7a68393bd5a8cabf13:4786 VertexColor
 vec3 n5 = (n3*(n4).rgb); // 4537ea3db9c2db7a68393bd5a8cabf13:4557 Multiply
 vec4 n6 = knifeSample(Sampler0,localUV,true,ivec2(1,0)); // 4537ea3db9c2db7a68393bd5a8cabf13:4734 TextureSample
 float n7 = 1.0; // 4537ea3db9c2db7a68393bd5a8cabf13:4645 ScalarParameter
 vec3 n8 = pow(max((n6).rgb,vec3(0.0)),vec3(n7)); // 4537ea3db9c2db7a68393bd5a8cabf13:4610 Power
 vec4 n9 = sourceColor; // 4537ea3db9c2db7a68393bd5a8cabf13:4786 VertexColor
 vec3 n10 = (n8*vec3((n9).a)); // 4537ea3db9c2db7a68393bd5a8cabf13:4555 Multiply
 emissive=n5; opacity=(n10).x; distortion=vec2(0.0,0.0);
}
void knifeMaterial215(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(0.05,1.0,1.0,1.0);
 vec2 n1 = (localUV+FxTime*vec2(0.34999999404,0.0)); // b77b8cc8e93cb79108d4818664f11e1f:1134 Panner
 vec4 n2 = knifeSample(Sampler0,n1,true,ivec2(0,0)); // b77b8cc8e93cb79108d4818664f11e1f:1281 TextureSample
 float n3 = 2.0; // b77b8cc8e93cb79108d4818664f11e1f:902 Constant
 float n4 = pow(max((n2).r,0.0),n3); // b77b8cc8e93cb79108d4818664f11e1f:1151 Power
 float n5 = 16.0; // b77b8cc8e93cb79108d4818664f11e1f:898 Constant
 float n6 = (n4*n5); // b77b8cc8e93cb79108d4818664f11e1f:1024 Multiply
 vec2 n7 = localUV*vec2(1.0,1.0); // b77b8cc8e93cb79108d4818664f11e1f:1248 TextureCoordinate
 vec2 n8 = (n7+FxTime*vec2(1.0,0.0)); // b77b8cc8e93cb79108d4818664f11e1f:1133 Panner
 vec4 n9 = knifeSample(Sampler1,n8,true,ivec2(0,0)); // b77b8cc8e93cb79108d4818664f11e1f:1280 TextureSample
 float n10 = 1.0; // b77b8cc8e93cb79108d4818664f11e1f:903 Constant
 float n11 = pow(max((n9).r,0.0),n10); // b77b8cc8e93cb79108d4818664f11e1f:1152 Power
 float n12 = 2.0; // b77b8cc8e93cb79108d4818664f11e1f:895 Constant
 float n13 = pow(max((n9).r,0.0),n12); // b77b8cc8e93cb79108d4818664f11e1f:1149 Power
 float n14 = 32.0; // b77b8cc8e93cb79108d4818664f11e1f:896 Constant
 float n15 = (n13*n14); // b77b8cc8e93cb79108d4818664f11e1f:1018 Multiply
 float n16 = (n11+n15); // b77b8cc8e93cb79108d4818664f11e1f:783 Add
 float n17 = (n6*n16); // b77b8cc8e93cb79108d4818664f11e1f:1022 Multiply
 float n18 = 32.0; // b77b8cc8e93cb79108d4818664f11e1f:905 Constant
 vec2 n19 = localUV*vec2(0.25,0.25); // b77b8cc8e93cb79108d4818664f11e1f:1249 TextureCoordinate
 float n20 = (n19).r; // b77b8cc8e93cb79108d4818664f11e1f:880 ComponentMask
 vec4 n21 = dynamic4; // b77b8cc8e93cb79108d4818664f11e1f:995 DynamicParameter
 float n22 = (n20+(n21).r); // b77b8cc8e93cb79108d4818664f11e1f:786 Add
 float n23 = (n19).g; // b77b8cc8e93cb79108d4818664f11e1f:881 ComponentMask
 float n24 = (n23+(n21).r); // b77b8cc8e93cb79108d4818664f11e1f:788 Add
 vec2 n25 = vec2(n22,n24); // b77b8cc8e93cb79108d4818664f11e1f:834 AppendVector
 vec2 n26 = (n25+FxTime*vec2(0.0,0.20000000298)); // b77b8cc8e93cb79108d4818664f11e1f:1136 Panner
 float n27 = 1.0; // b77b8cc8e93cb79108d4818664f11e1f:904 Constant
 vec2 n28 = (vec2(0.0,0.0)+0.0*vec2(0.0,0.10000000149)); // b77b8cc8e93cb79108d4818664f11e1f:1135 Panner
 vec4 n29 = knifeSample(Sampler3,n28,true,ivec2(0,0)); // b77b8cc8e93cb79108d4818664f11e1f:1283 TextureSample
 vec3 n30 = (vec3(n27)*(n29).rgb); // b77b8cc8e93cb79108d4818664f11e1f:1029 Multiply
 vec2 n31 = (n30).rg; // b77b8cc8e93cb79108d4818664f11e1f:879 ComponentMask
 float n32 = 0.20000000298; // b77b8cc8e93cb79108d4818664f11e1f:906 Constant
 vec2 n33 = (n31*vec2(n32)); // b77b8cc8e93cb79108d4818664f11e1f:1030 Multiply
 vec2 n34 = (n26+n33); // b77b8cc8e93cb79108d4818664f11e1f:787 Add
 vec4 n35 = knifeSample(Sampler2,n34,true,ivec2(0,0)); // b77b8cc8e93cb79108d4818664f11e1f:1284 TextureSample
 float n36 = 0.00999999977648; // b77b8cc8e93cb79108d4818664f11e1f:908 Constant
 vec3 n37 = ((n35).rgb+vec3(n36)); // b77b8cc8e93cb79108d4818664f11e1f:789 Add
 vec2 n38 = localUV*vec2(1.0,1.0); // b77b8cc8e93cb79108d4818664f11e1f:1250 TextureCoordinate
 float n39 = 0.5; // b77b8cc8e93cb79108d4818664f11e1f:909 Constant
 float n40 = 0.5; // b77b8cc8e93cb79108d4818664f11e1f:911 Constant
 float n41 = 0.10000000149; // b77b8cc8e93cb79108d4818664f11e1f:913 Constant
 float n42 = knifeSphere(n38,vec2(n39),n40,n41); // b77b8cc8e93cb79108d4818664f11e1f:1227 SphereMask
 float n43 = 1.0; // b77b8cc8e93cb79108d4818664f11e1f:910 Constant
 float n44 = pow(max(n42,0.0),n43); // b77b8cc8e93cb79108d4818664f11e1f:1154 Power
 float n45 = 1.0; // b77b8cc8e93cb79108d4818664f11e1f:912 Constant
 float n46 = (n44*n45); // b77b8cc8e93cb79108d4818664f11e1f:1033 Multiply
 vec3 n47 = (n37*vec3(n46)); // b77b8cc8e93cb79108d4818664f11e1f:1032 Multiply
 float n48 = 2.0; // b77b8cc8e93cb79108d4818664f11e1f:907 Constant
 vec3 n49 = pow(max(n47,vec3(0.0)),vec3(n48)); // b77b8cc8e93cb79108d4818664f11e1f:1153 Power
 vec3 n50 = (vec3(n18)*n49); // b77b8cc8e93cb79108d4818664f11e1f:1028 Multiply
 vec3 n51 = (n50+n47); // b77b8cc8e93cb79108d4818664f11e1f:785 Add
 vec4 n52 = sourceColor; // b77b8cc8e93cb79108d4818664f11e1f:1353 VertexColor
 vec3 n53 = (n51*(n52).rgb); // b77b8cc8e93cb79108d4818664f11e1f:1031 Multiply
 vec3 n54 = (vec3(n17)*n53); // b77b8cc8e93cb79108d4818664f11e1f:1023 Multiply
 float n55 = 32.0; // b77b8cc8e93cb79108d4818664f11e1f:899 Constant
 vec3 n56 = (n54*vec3(n55)); // b77b8cc8e93cb79108d4818664f11e1f:1025 Multiply
 vec2 n57 = (localUV+FxTime*vec2(0.25,0.0)); // b77b8cc8e93cb79108d4818664f11e1f:1132 Panner
 vec4 n58 = knifeSample(Sampler4,n57,true,ivec2(0,0)); // b77b8cc8e93cb79108d4818664f11e1f:1279 TextureSample
 float n59 = 4.0; // b77b8cc8e93cb79108d4818664f11e1f:901 Constant
 vec3 n60 = pow(max((n58).rgb,vec3(0.0)),vec3(n59)); // b77b8cc8e93cb79108d4818664f11e1f:1150 Power
 vec3 n61 = (n60*vec3(n16)); // b77b8cc8e93cb79108d4818664f11e1f:1017 Multiply
 vec3 n62 = (n61*n53); // b77b8cc8e93cb79108d4818664f11e1f:1021 Multiply
 float n63 = 8.0; // b77b8cc8e93cb79108d4818664f11e1f:897 Constant
 vec3 n64 = (n62*vec3(n63)); // b77b8cc8e93cb79108d4818664f11e1f:1019 Multiply
 vec3 n65 = (n56+n64); // b77b8cc8e93cb79108d4818664f11e1f:784 Add
 vec4 n66 = sourceColor; // b77b8cc8e93cb79108d4818664f11e1f:1352 VertexColor
 vec3 n67 = (n65*(n66).rgb); // b77b8cc8e93cb79108d4818664f11e1f:1020 Multiply
 vec4 n68 = sourceColor; // b77b8cc8e93cb79108d4818664f11e1f:1352 VertexColor
 emissive=n67; opacity=(n68).a; distortion=vec2(0.0,0.0);
}
void knifeMaterial216(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 float n1 = 50.0; // b4f3eba9521b88bd862835ba50c51d1c:132 ScalarParameter
 vec4 n2 = vec4(1.0,0.222032994032,0.10000000149,1.0); // b4f3eba9521b88bd862835ba50c51d1c:180 VectorParameter
 vec3 n3 = (vec3(n1)*(n2).rgb); // b4f3eba9521b88bd862835ba50c51d1c:78 Multiply
 vec4 n4 = knifeAtlasSample(Sampler0,true); // b4f3eba9521b88bd862835ba50c51d1c:177 TextureSampleParameterSubUV
 vec3 n5 = (n3*(n4).rgb); // b4f3eba9521b88bd862835ba50c51d1c:79 Multiply
 vec4 n6 = dynamic4; // b4f3eba9521b88bd862835ba50c51d1c:60 DynamicParameter
 vec3 n7 = pow(max(n5,vec3(0.0)),vec3((n6).r)); // b4f3eba9521b88bd862835ba50c51d1c:124 Power
 vec4 n8 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:189 VertexColor
 vec3 n9 = (n7*(n8).rgb); // b4f3eba9521b88bd862835ba50c51d1c:80 Multiply
 vec4 n10 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:189 VertexColor
 float n11 = 0.899999976158; // b4f3eba9521b88bd862835ba50c51d1c:133 ScalarParameter
 float n12 = fxRadialBoostDepthAlpha((n10).a,n11,100.0,sourceDepthUE,destinationDepthUE); // b4f3eba9521b88bd862835ba50c51d1c:47 DepthBiasedAlpha
 emissive=n9; opacity=n12; distortion=vec2(0.0,0.0);
}
void knifeMaterial217(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.5,0.0,0.0,0.0);
 float n1 = 3.0; // b4f3eba9521b88bd862835ba50c51d1c:130 ScalarParameter
 vec4 n2 = vec4(0.5,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:179 VectorParameter
 vec3 n3 = (vec3(n1)*(n2).rgb); // b4f3eba9521b88bd862835ba50c51d1c:75 Multiply
 vec4 n4 = knifeAtlasSample(Sampler0,true); // b4f3eba9521b88bd862835ba50c51d1c:176 TextureSampleParameterSubUV
 vec3 n5 = (n3*(n4).rgb); // b4f3eba9521b88bd862835ba50c51d1c:76 Multiply
 vec4 n6 = dynamic4; // b4f3eba9521b88bd862835ba50c51d1c:59 DynamicParameter
 vec3 n7 = pow(max(n5,vec3(0.0)),vec3((n6).r)); // b4f3eba9521b88bd862835ba50c51d1c:123 Power
 vec4 n8 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:188 VertexColor
 vec3 n9 = (n7*(n8).rgb); // b4f3eba9521b88bd862835ba50c51d1c:77 Multiply
 vec4 n10 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:188 VertexColor
 float n11 = 0.899999976158; // b4f3eba9521b88bd862835ba50c51d1c:131 ScalarParameter
 float n12 = fxRadialBoostDepthAlpha((n10).a,n11,100.0,sourceDepthUE,destinationDepthUE); // b4f3eba9521b88bd862835ba50c51d1c:46 DepthBiasedAlpha
 emissive=n9; opacity=n12; distortion=vec2(0.0,0.0);
}
void knifeMaterial218(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(-1.0,1.0,clamp((age-(0.0))/1.0,0.0,1.0)):1.0),0.0,0.0,0.0);
 vec4 n1 = vec4(1.0,0.446837246418,0.235846757889,1.0); // d5e8d993048b59248267766c164a16ab:2768 VectorParameter
 vec4 n2 = sourceColor; // d5e8d993048b59248267766c164a16ab:2477 MeshEmitterVertexColor
 vec2 n3 = localUV*vec2(1.0,1.0); // d5e8d993048b59248267766c164a16ab:2701 TextureCoordinate
 float n4 = 0.0; // d5e8d993048b59248267766c164a16ab:2354 Constant
 vec4 n5 = dynamic4; // d5e8d993048b59248267766c164a16ab:2475 MeshEmitterDynamicParameter
 float n6 = (n5).r; // d5e8d993048b59248267766c164a16ab:2332 ComponentMask
 vec2 n7 = vec2(n4,n6); // d5e8d993048b59248267766c164a16ab:2282 AppendVector
 vec2 n8 = (n3+n7); // d5e8d993048b59248267766c164a16ab:2249 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(1,1)); // d5e8d993048b59248267766c164a16ab:2740 TextureSampleParameter2D
 vec3 n10 = ((n2).rgb*(n9).rgb); // d5e8d993048b59248267766c164a16ab:2483 Multiply
 vec3 n11 = ((n1).rgb*n10); // d5e8d993048b59248267766c164a16ab:2484 Multiply
 vec4 n12 = sourceColor; // d5e8d993048b59248267766c164a16ab:2477 MeshEmitterVertexColor
 vec2 n13 = localUV*vec2(1.0,1.0); // d5e8d993048b59248267766c164a16ab:2702 TextureCoordinate
 float n14 = (n13).g; // d5e8d993048b59248267766c164a16ab:2331 ComponentMask
 float n15 = (1.0-n14); // d5e8d993048b59248267766c164a16ab:2581 OneMinus
 float n16 = (n15*n14); // d5e8d993048b59248267766c164a16ab:2479 Multiply
 float n17 = 2.0; // d5e8d993048b59248267766c164a16ab:2355 Constant
 float n18 = pow(max(n16,0.0),n17); // d5e8d993048b59248267766c164a16ab:2594 Power
 float n19 = 7.0; // d5e8d993048b59248267766c164a16ab:2356 Constant
 float n20 = (n18*n19); // d5e8d993048b59248267766c164a16ab:2480 Multiply
 float n21 = clamp(n20,0.0,1.0); // d5e8d993048b59248267766c164a16ab:2427 ConstantClamp
 float n22 = ((n12).a*n21); // d5e8d993048b59248267766c164a16ab:2481 Multiply
 emissive=n11; opacity=n22; distortion=vec2(0.0,0.0);
}
void knifeMaterial300(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(10.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),0.0,0.0,0.0);
 vec4 n1 = sourceColor; // cd638b04afc9cb21a5dc84b6b04cd799:318 VertexColor
 vec4 n2 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // cd638b04afc9cb21a5dc84b6b04cd799:284 TextureSample
 vec3 n3 = ((n1).rgb*vec3((n2).g)); // cd638b04afc9cb21a5dc84b6b04cd799:164 Multiply
 float n4 = ((n2).g*(n1).a); // cd638b04afc9cb21a5dc84b6b04cd799:165 Multiply
 float n5 = 0.0010000000475; // cd638b04afc9cb21a5dc84b6b04cd799:238 ScalarParameter
 float n6 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n7 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n8 = (n6-n7); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n9 = n5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n10 = (n8*n9); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n11 = clamp(n10,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n12 = n11; // cd638b04afc9cb21a5dc84b6b04cd799:153 MaterialFunctionCall
 float n13 = (n4*n12); // cd638b04afc9cb21a5dc84b6b04cd799:163 Multiply
 vec4 n14 = dynamic4; // cd638b04afc9cb21a5dc84b6b04cd799:147 DynamicParameter
 float n15 = ((n2).g*(n14).r); // cd638b04afc9cb21a5dc84b6b04cd799:162 Multiply
 emissive=n3; opacity=n13; distortion=vec2(n15);
}

void knifeMaterial301(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:144 ScalarParameter
 vec4 n2 = vec4(0.12724429369,0.315527558327,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:183 VectorParameter
 float n3 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:31 Constant
 float n4 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:145 ScalarParameter
 vec2 n5 = localUV*vec2(1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:169 TextureCoordinate
 vec4 n6 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:40 Constant4Vector
 vec2 n7 = (n6).rg; // b4f3eba9521b88bd862835ba50c51d1c:21 ComponentMask
 vec2 n8 = (n5*n7); // b4f3eba9521b88bd862835ba50c51d1c:94 Multiply
 float n9 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:29 Constant
 vec2 n10 = (n7/vec2(n9)); // b4f3eba9521b88bd862835ba50c51d1c:51 Divide
 vec2 n11 = (n8-n10); // b4f3eba9521b88bd862835ba50c51d1c:165 Subtract
 float n12 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:30 Constant
 vec2 n13 = (n11*vec2(n12)); // b4f3eba9521b88bd862835ba50c51d1c:93 Multiply
 float n14 = dot(n13,n13); // b4f3eba9521b88bd862835ba50c51d1c:56 DotProduct
 float n15 = sqrt(n14); // b4f3eba9521b88bd862835ba50c51d1c:160 SquareRoot
 float n16 = (n4/n15); // b4f3eba9521b88bd862835ba50c51d1c:50 Divide
 float n17 = (n3+n16); // b4f3eba9521b88bd862835ba50c51d1c:11 Add
 vec3 n18 = ((n2).rgb*vec3(n17)); // b4f3eba9521b88bd862835ba50c51d1c:98 Multiply
 vec3 n19 = (vec3(n1)*n18); // b4f3eba9521b88bd862835ba50c51d1c:99 Multiply
 vec4 n20 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec3 n21 = (n19*(n20).rgb); // b4f3eba9521b88bd862835ba50c51d1c:96 Multiply
 vec4 n22 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec2 n23 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1429 TextureCoordinate
 vec2 n24 = n23; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:839 FunctionInput
 float n25 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:378 Constant
 float n26 = n25; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:840 FunctionInput
 float n27 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:379 Constant
 float n28 = n27; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:841 FunctionInput
 vec2 n29 = vec2(n26,n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:128 AppendVector
 vec2 n30 = (n24+n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:73 Add
 float n31 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:380 Constant
 float n32 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:381 Constant
 float n33 = n32; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:838 FunctionInput
 float n34 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:382 Constant
 float n35 = n34; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:842 FunctionInput
 float n36 = knifeSphere(n30,vec2(n31),n33,n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1345 SphereMask
 float n37 = n36; // b4f3eba9521b88bd862835ba50c51d1c:64 MaterialFunctionCall
 float n38 = (n37*n37); // b4f3eba9521b88bd862835ba50c51d1c:95 Multiply
 float n39 = (n38*n38); // b4f3eba9521b88bd862835ba50c51d1c:100 Multiply
 float n40 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:28 Constant
 float n41 = n40; // b4f3eba9521b88bd862835ba50c51d1c:163 StaticSwitchParameter
 float n42 = (n39*n41); // b4f3eba9521b88bd862835ba50c51d1c:91 Multiply
 float n43 = ((n22).a*n42); // b4f3eba9521b88bd862835ba50c51d1c:97 Multiply
 float n44 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:146 ScalarParameter
 float n45 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n46 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n47 = (n45-n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n48 = n44; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n49 = (n47*n48); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n50 = clamp(n49,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n51 = n50; // b4f3eba9521b88bd862835ba50c51d1c:66 MaterialFunctionCall
 float n52 = (n43*n51); // b4f3eba9521b88bd862835ba50c51d1c:92 Multiply
 emissive=n21; opacity=n52; distortion=vec2(0.0,0.0);
}

void knifeMaterial302(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.5,0.0,0.0,0.0);
 float n1 = 4.0; // b4f3eba9521b88bd862835ba50c51d1c:142 ScalarParameter
 vec4 n2 = vec4(1.0,0.42752790451,0.154950737953,1.0); // b4f3eba9521b88bd862835ba50c51d1c:182 VectorParameter
 vec4 n3 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // b4f3eba9521b88bd862835ba50c51d1c:175 TextureSampleParameter2D
 float n4 = 1.5; // b4f3eba9521b88bd862835ba50c51d1c:140 ScalarParameter
 vec3 n5 = pow(max((n3).rgb,vec3(0.0)),vec3(n4)); // b4f3eba9521b88bd862835ba50c51d1c:127 Power
 float n6 = 1.5; // b4f3eba9521b88bd862835ba50c51d1c:27 Constant
 vec3 n7 = pow(max((n3).rgb,vec3(0.0)),vec3(n6)); // b4f3eba9521b88bd862835ba50c51d1c:128 Power
 vec3 n8 = (n5+n7); // b4f3eba9521b88bd862835ba50c51d1c:10 Add
 float n9 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:143 ScalarParameter
 vec3 n10 = mix(n8,vec3(dot(n8,vec3(0.3,0.59,0.11))),n9); // b4f3eba9521b88bd862835ba50c51d1c:49 Desaturation
 vec3 n11 = ((n2).rgb*n10); // b4f3eba9521b88bd862835ba50c51d1c:90 Multiply
 vec3 n12 = (vec3(n1)*n11); // b4f3eba9521b88bd862835ba50c51d1c:89 Multiply
 vec4 n13 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:191 VertexColor
 vec3 n14 = (n12*(n13).rgb); // b4f3eba9521b88bd862835ba50c51d1c:86 Multiply
 vec4 n15 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:191 VertexColor
 float n16 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:139 ScalarParameter
 float n17 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n18 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n19 = (n17-n18); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n20 = n16; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n21 = (n19*n20); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n22 = clamp(n21,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n23 = n22; // b4f3eba9521b88bd862835ba50c51d1c:63 MaterialFunctionCall
 float n24 = ((n15).a*n23); // b4f3eba9521b88bd862835ba50c51d1c:87 Multiply
 emissive=n14; opacity=n24; distortion=vec2(0.0,0.0);
}

void knifeMaterial303(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:144 ScalarParameter
 vec4 n2 = vec4(1.0,0.235391616821,0.0964127182961,1.0); // b4f3eba9521b88bd862835ba50c51d1c:183 VectorParameter
 float n3 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:31 Constant
 float n4 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:145 ScalarParameter
 vec2 n5 = localUV*vec2(1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:169 TextureCoordinate
 vec4 n6 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:40 Constant4Vector
 vec2 n7 = (n6).rg; // b4f3eba9521b88bd862835ba50c51d1c:21 ComponentMask
 vec2 n8 = (n5*n7); // b4f3eba9521b88bd862835ba50c51d1c:94 Multiply
 float n9 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:29 Constant
 vec2 n10 = (n7/vec2(n9)); // b4f3eba9521b88bd862835ba50c51d1c:51 Divide
 vec2 n11 = (n8-n10); // b4f3eba9521b88bd862835ba50c51d1c:165 Subtract
 float n12 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:30 Constant
 vec2 n13 = (n11*vec2(n12)); // b4f3eba9521b88bd862835ba50c51d1c:93 Multiply
 float n14 = dot(n13,n13); // b4f3eba9521b88bd862835ba50c51d1c:56 DotProduct
 float n15 = sqrt(n14); // b4f3eba9521b88bd862835ba50c51d1c:160 SquareRoot
 float n16 = (n4/n15); // b4f3eba9521b88bd862835ba50c51d1c:50 Divide
 float n17 = (n3+n16); // b4f3eba9521b88bd862835ba50c51d1c:11 Add
 vec3 n18 = ((n2).rgb*vec3(n17)); // b4f3eba9521b88bd862835ba50c51d1c:98 Multiply
 vec3 n19 = (vec3(n1)*n18); // b4f3eba9521b88bd862835ba50c51d1c:99 Multiply
 vec4 n20 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec3 n21 = (n19*(n20).rgb); // b4f3eba9521b88bd862835ba50c51d1c:96 Multiply
 vec4 n22 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec2 n23 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1429 TextureCoordinate
 vec2 n24 = n23; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:839 FunctionInput
 float n25 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:378 Constant
 float n26 = n25; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:840 FunctionInput
 float n27 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:379 Constant
 float n28 = n27; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:841 FunctionInput
 vec2 n29 = vec2(n26,n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:128 AppendVector
 vec2 n30 = (n24+n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:73 Add
 float n31 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:380 Constant
 float n32 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:381 Constant
 float n33 = n32; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:838 FunctionInput
 float n34 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:382 Constant
 float n35 = n34; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:842 FunctionInput
 float n36 = knifeSphere(n30,vec2(n31),n33,n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1345 SphereMask
 float n37 = n36; // b4f3eba9521b88bd862835ba50c51d1c:64 MaterialFunctionCall
 float n38 = (n37*n37); // b4f3eba9521b88bd862835ba50c51d1c:95 Multiply
 float n39 = (n38*n38); // b4f3eba9521b88bd862835ba50c51d1c:100 Multiply
 float n40 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:28 Constant
 float n41 = n40; // b4f3eba9521b88bd862835ba50c51d1c:163 StaticSwitchParameter
 float n42 = (n39*n41); // b4f3eba9521b88bd862835ba50c51d1c:91 Multiply
 float n43 = ((n22).a*n42); // b4f3eba9521b88bd862835ba50c51d1c:97 Multiply
 float n44 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:146 ScalarParameter
 float n45 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n46 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n47 = (n45-n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n48 = n44; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n49 = (n47*n48); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n50 = clamp(n49,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n51 = n50; // b4f3eba9521b88bd862835ba50c51d1c:66 MaterialFunctionCall
 float n52 = (n43*n51); // b4f3eba9521b88bd862835ba50c51d1c:92 Multiply
 emissive=n21; opacity=n52; distortion=vec2(0.0,0.0);
}

void knifeMaterial304(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = sourceColor; // beefcb016db96bbf9d23991830a17fc3:99 VertexColor
 vec4 n2 = sourceColor; // beefcb016db96bbf9d23991830a17fc3:99 VertexColor
 vec2 n3 = localUV*vec2(1.0,1.0); // beefcb016db96bbf9d23991830a17fc3:85 TextureCoordinate
 vec2 n4 = vec2(0.5,0.5); // beefcb016db96bbf9d23991830a17fc3:31 Constant2Vector
 float n5 = knifeSphere(n3,n4,0.5,0.0); // beefcb016db96bbf9d23991830a17fc3:80 SphereMask
 float n6 = ((n2).a*n5); // beefcb016db96bbf9d23991830a17fc3:64 Multiply
 emissive=(n1).rgb; opacity=n6; distortion=vec2(0.0,0.0);
}

void knifeMaterial305(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(500.0,0.0,0.0,0.0);
 vec4 n1 = vec4(1.0,1.0,1.0,100.0); // a455f07a1901a303d3bb296f110ea980:4640 VectorParameter
 vec4 n2 = vec4(1.0,1.0,1.0,1000.0); // a455f07a1901a303d3bb296f110ea980:4641 VectorParameter
 vec4 n3 = vec4(1.0,1.0,1.0,1000.0); // a455f07a1901a303d3bb296f110ea980:4641 VectorParameter
 vec3 n4 = ((n2).rgb*vec3((n3).a)); // a455f07a1901a303d3bb296f110ea980:3796 Multiply
 vec2 n5 = localUV*vec2(1.0,1.0); // a455f07a1901a303d3bb296f110ea980:4370 TextureCoordinate
 vec2 n6 = vec2(0.0,0.0); // a455f07a1901a303d3bb296f110ea980:3210 Constant2Vector
 vec2 n7 = (n5+n6); // a455f07a1901a303d3bb296f110ea980:2602 Add
 vec2 n8 = localUV*vec2(1.0,1.0); // a455f07a1901a303d3bb296f110ea980:4369 TextureCoordinate
 vec2 n9 = (n8+FxTime*vec2(-1.0,0.0)); // a455f07a1901a303d3bb296f110ea980:4015 Panner
 vec4 n10 = knifeSample(Sampler1,n9,true,ivec2(0,0)); // a455f07a1901a303d3bb296f110ea980:4489 TextureSample
 vec4 n11 = knifeSample(Sampler1,n9,true,ivec2(0,0)); // a455f07a1901a303d3bb296f110ea980:4490 TextureSample
 float n12 = ((n10).r+(n11).g); // a455f07a1901a303d3bb296f110ea980:2599 Add
 float n13 = 0.15000000596; // a455f07a1901a303d3bb296f110ea980:4229 ScalarParameter
 float n14 = (n12*n13); // a455f07a1901a303d3bb296f110ea980:3792 Multiply
 vec2 n15 = localUV*vec2(1.0,1.0); // a455f07a1901a303d3bb296f110ea980:4371 TextureCoordinate
 float n16 = (n15).r; // a455f07a1901a303d3bb296f110ea980:2808 ComponentMask
 float n17 = (n16+0.0)*4.0; // a455f07a1901a303d3bb296f110ea980:3242 ConstantBiasScale
 float n18 = (n14*n17); // a455f07a1901a303d3bb296f110ea980:3793 Multiply
 vec2 n19 = (n7+vec2(n18)); // a455f07a1901a303d3bb296f110ea980:2600 Add
 vec4 n20 = knifeSample(Sampler0,n19,true,ivec2(1,0)); // a455f07a1901a303d3bb296f110ea980:4550 TextureSampleParameter2D
 float n21 = 10.0; // a455f07a1901a303d3bb296f110ea980:4228 ScalarParameter
 vec3 n22 = pow(max((n20).rgb,vec3(0.0)),vec3(n21)); // a455f07a1901a303d3bb296f110ea980:4083 Power
 vec3 n23 = (n4*n22); // a455f07a1901a303d3bb296f110ea980:3797 Multiply
 vec3 n24 = ((n1).rgb+n23); // a455f07a1901a303d3bb296f110ea980:2601 Add
 vec4 n25 = sourceColor; // a455f07a1901a303d3bb296f110ea980:4658 VertexColor
 vec3 n26 = (n24*(n25).rgb); // a455f07a1901a303d3bb296f110ea980:3791 Multiply
 vec2 n27 = localUV*vec2(1.0,1.0); // a455f07a1901a303d3bb296f110ea980:4372 TextureCoordinate
 float n28 = (n27).r; // a455f07a1901a303d3bb296f110ea980:2809 ComponentMask
 float n29 = (n28+-0.00999999977648)*2.0; // a455f07a1901a303d3bb296f110ea980:3243 ConstantBiasScale
 float n30 = clamp(n29,0.0,1.0); // a455f07a1901a303d3bb296f110ea980:3274 ConstantClamp
 vec3 n31 = (vec3(n30)*(n20).rgb); // a455f07a1901a303d3bb296f110ea980:3794 Multiply
 float n32 = 1.0; // a455f07a1901a303d3bb296f110ea980:4227 ScalarParameter
 vec3 n33 = pow(max(n31,vec3(0.0)),vec3(n32)); // a455f07a1901a303d3bb296f110ea980:4082 Power
 vec4 n34 = sourceColor; // a455f07a1901a303d3bb296f110ea980:4658 VertexColor
 vec3 n35 = (n33*vec3((n34).a)); // a455f07a1901a303d3bb296f110ea980:3789 Multiply
 float n36 = 0.0010000000475; // a455f07a1901a303d3bb296f110ea980:3078 Constant
 float n37 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n38 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n39 = (n37-n38); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n40 = n36; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n41 = (n39*n40); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n42 = clamp(n41,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n43 = n42; // a455f07a1901a303d3bb296f110ea980:3419 MaterialFunctionCall
 vec3 n44 = (n35*vec3(n43)); // a455f07a1901a303d3bb296f110ea980:3795 Multiply
 emissive=n26; opacity=(n44).x; distortion=vec2(0.0,0.0);
}

void knifeMaterial306(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 float n1 = 5.0; // 9f2aca644539cf9f3af77d609292a72d:659 ScalarParameter
 vec4 n2 = vec4(0.317436993122,1.0,1.0,1.0); // 9f2aca644539cf9f3af77d609292a72d:664 VectorParameter
 vec4 n3 = knifeAtlasSample(Sampler0,true); // 9f2aca644539cf9f3af77d609292a72d:662 TextureSampleParameterSubUV
 float n4 = 1.0; // 9f2aca644539cf9f3af77d609292a72d:661 ScalarParameter
 vec3 n5 = mix((n3).rgb,vec3(dot((n3).rgb,vec3(0.3,0.59,0.11))),n4); // 9f2aca644539cf9f3af77d609292a72d:653 Desaturation
 float n6 = 1.20000004768; // 9f2aca644539cf9f3af77d609292a72d:660 ScalarParameter
 vec3 n7 = pow(max(n5,vec3(0.0)),vec3(n6)); // 9f2aca644539cf9f3af77d609292a72d:657 Power
 vec3 n8 = ((n2).rgb*n7); // 9f2aca644539cf9f3af77d609292a72d:656 Multiply
 vec3 n9 = (vec3(n1)*n8); // 9f2aca644539cf9f3af77d609292a72d:655 Multiply
 vec4 n10 = sourceColor; // 9f2aca644539cf9f3af77d609292a72d:665 VertexColor
 vec3 n11 = (n9*(n10).rgb); // 9f2aca644539cf9f3af77d609292a72d:654 Multiply
 vec4 n12 = sourceColor; // 9f2aca644539cf9f3af77d609292a72d:665 VertexColor
 float n13 = 0.949999988079; // 9f2aca644539cf9f3af77d609292a72d:658 ScalarParameter
 float n14 = fxRadialBoostDepthAlpha((n12).a,n13,256.0,sourceDepthUE,destinationDepthUE); // 9f2aca644539cf9f3af77d609292a72d:652 DepthBiasedAlpha
 emissive=n11; opacity=n14; distortion=vec2(0.0,0.0);
}

void knifeMaterial307(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 
 emissive=vec3(0.0,0.0,0.0); opacity=1.0; distortion=vec2(0.0,0.0);
}

void knifeMaterial308(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 
 emissive=vec3(0.0,0.0,0.0); opacity=1.0; distortion=vec2(0.0,0.0);
}

void sourceToyMaterial500(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.3?mix(1.0,0.0,clamp((age-(0.0))/0.3,0.0,1.0)):0.0),0.0,0.0,0.0);
 
 emissive=vec3(0.0,0.0,0.0); opacity=1.0; distortion=vec2(0.0,0.0);
}

void sourceToyMaterial501(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(1.0,1.0,clamp((age-(0.0))/1.0,0.0,1.0)):1.0),(age<1.0?mix(1.0,1.5,clamp((age-(0.0))/1.0,0.0,1.0)):1.5),0.0,0.0);
 vec4 n1 = sourceColor; // ba6ec07fc03ed43e0ce852a64fee5b80:1651 VertexColor
 vec4 n2 = knifeSample(Sampler0,localUV,true,ivec2(1,1)); // ba6ec07fc03ed43e0ce852a64fee5b80:1643 TextureSample
 vec4 n3 = dynamic4; // ba6ec07fc03ed43e0ce852a64fee5b80:1589 DynamicParameter
 vec3 n4 = pow(max((n2).rgb,vec3(0.0)),vec3((n3).r)); // ba6ec07fc03ed43e0ce852a64fee5b80:1627 Power
 vec3 n5 = clamp(n4,vec3(0.0),vec3(1.0)); // ba6ec07fc03ed43e0ce852a64fee5b80:1586 ConstantClamp
 vec3 n6 = ((n1).rgb*n5); // ba6ec07fc03ed43e0ce852a64fee5b80:1616 Multiply
 vec4 n7 = knifeSample(Sampler0,localUV,true,ivec2(1,1)); // ba6ec07fc03ed43e0ce852a64fee5b80:1643 TextureSample
 float n8 = pow(max((n7).a,0.0),(n3).r); // ba6ec07fc03ed43e0ce852a64fee5b80:1626 Power
 float n9 = clamp(n8,0.0,1.0); // ba6ec07fc03ed43e0ce852a64fee5b80:1585 ConstantClamp
 vec4 n10 = sourceColor; // ba6ec07fc03ed43e0ce852a64fee5b80:1651 VertexColor
 float n11 = (n9*(n10).a); // ba6ec07fc03ed43e0ce852a64fee5b80:1617 Multiply
 emissive=n6; opacity=n11; distortion=vec2(0.0,0.0);
}

void sourceToyMaterial502(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = sourceColor; // ba6ec07fc03ed43e0ce852a64fee5b80:1650 VertexColor
 vec4 n2 = sourceColor; // ba6ec07fc03ed43e0ce852a64fee5b80:1596 MeshEmitterVertexColor
 vec3 n3 = ((n1).rgb*(n2).rgb); // ba6ec07fc03ed43e0ce852a64fee5b80:1614 Multiply
 vec4 n4 = sourceColor; // ba6ec07fc03ed43e0ce852a64fee5b80:1650 VertexColor
 vec4 n5 = sourceColor; // ba6ec07fc03ed43e0ce852a64fee5b80:1596 MeshEmitterVertexColor
 float n6 = ((n4).a*(n5).a); // ba6ec07fc03ed43e0ce852a64fee5b80:1615 Multiply
 vec4 n7 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // ba6ec07fc03ed43e0ce852a64fee5b80:1644 TextureSampleParameter2D
 vec3 n8 = (vec3(n6)*(n7).rgb); // ba6ec07fc03ed43e0ce852a64fee5b80:1613 Multiply
 emissive=n3; opacity=(n8).x; distortion=vec2(0.0,0.0);
}

void sourceToyMaterial503(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = sourceColor; // ba6ec07fc03ed43e0ce852a64fee5b80:1650 VertexColor
 vec4 n2 = sourceColor; // ba6ec07fc03ed43e0ce852a64fee5b80:1596 MeshEmitterVertexColor
 vec3 n3 = ((n1).rgb*(n2).rgb); // ba6ec07fc03ed43e0ce852a64fee5b80:1614 Multiply
 vec4 n4 = sourceColor; // ba6ec07fc03ed43e0ce852a64fee5b80:1650 VertexColor
 vec4 n5 = sourceColor; // ba6ec07fc03ed43e0ce852a64fee5b80:1596 MeshEmitterVertexColor
 float n6 = ((n4).a*(n5).a); // ba6ec07fc03ed43e0ce852a64fee5b80:1615 Multiply
 vec4 n7 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // ba6ec07fc03ed43e0ce852a64fee5b80:1644 TextureSampleParameter2D
 vec3 n8 = (vec3(n6)*(n7).rgb); // ba6ec07fc03ed43e0ce852a64fee5b80:1613 Multiply
 emissive=n3; opacity=(n8).x; distortion=vec2(0.0,0.0);
}

void sourceToyMaterial504(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec2 n1 = localUV*vec2(1.0,1.0); // 575907b1bf7c8a9e8aefca16989207fd:1112 TextureCoordinate
 vec2 n2 = vec2(1.70000004768,1.70000004768); // 575907b1bf7c8a9e8aefca16989207fd:714 Constant2Vector
 vec2 n3 = (n1*n2); // 575907b1bf7c8a9e8aefca16989207fd:906 Multiply
 vec2 n4 = vec2(-0.34999999404,-0.34999999404); // 575907b1bf7c8a9e8aefca16989207fd:715 Constant2Vector
 vec2 n5 = (n3+n4); // 575907b1bf7c8a9e8aefca16989207fd:580 Add
 vec4 n6 = knifeSample(Sampler0,n5,true,ivec2(1,1)); // 575907b1bf7c8a9e8aefca16989207fd:1126 TextureSample
 vec3 n7 = vec3(10.0,15.0,25.0); // 575907b1bf7c8a9e8aefca16989207fd:726 Constant3Vector
 vec3 n8 = (vec3((n6).b)*n7); // 575907b1bf7c8a9e8aefca16989207fd:905 Multiply
 vec4 n9 = knifeSample(Sampler0,n5,true,ivec2(1,1)); // 575907b1bf7c8a9e8aefca16989207fd:1126 TextureSample
 float n10 = 2.0; // 575907b1bf7c8a9e8aefca16989207fd:709 Constant
 float n11 = pow(max((n9).r,0.0),n10); // 575907b1bf7c8a9e8aefca16989207fd:942 Power
 float n12 = 5.0; // 575907b1bf7c8a9e8aefca16989207fd:710 Constant
 float n13 = (n11*n12); // 575907b1bf7c8a9e8aefca16989207fd:908 Multiply
 vec3 n14 = (n7*vec3(n13)); // 575907b1bf7c8a9e8aefca16989207fd:907 Multiply
 vec3 n15 = (n8+n14); // 575907b1bf7c8a9e8aefca16989207fd:581 Add
 float n16 = FxTime; // 575907b1bf7c8a9e8aefca16989207fd:1180 Time
 float n17 = 4.0; // 575907b1bf7c8a9e8aefca16989207fd:708 Constant
 float n18 = (n16*n17); // 575907b1bf7c8a9e8aefca16989207fd:909 Multiply
 float n19 = sin(n18*6.28318530718); // 575907b1bf7c8a9e8aefca16989207fd:1047 Sine
 float n20 = fract(n19); // 575907b1bf7c8a9e8aefca16989207fd:757 Frac
 float n21 = clamp(n20,0.00999999977648,9.98999977112); // 575907b1bf7c8a9e8aefca16989207fd:742 ConstantClamp
 vec3 n22 = (n15*vec3(n21)); // 575907b1bf7c8a9e8aefca16989207fd:910 Multiply
 vec4 n23 = sourceColor; // 575907b1bf7c8a9e8aefca16989207fd:1213 VertexColor
 vec3 n24 = (n22*(n23).rgb); // 575907b1bf7c8a9e8aefca16989207fd:904 Multiply
 emissive=n24; opacity=1.0; distortion=vec2(0.0,0.0);
}

void sourceToyMaterial505(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(0.0,0.0,0.0,0.0);
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:144 ScalarParameter
 vec4 n2 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:183 VectorParameter
 float n3 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:31 Constant
 float n4 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:145 ScalarParameter
 vec2 n5 = localUV*vec2(1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:169 TextureCoordinate
 vec4 n6 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:40 Constant4Vector
 vec2 n7 = (n6).rg; // b4f3eba9521b88bd862835ba50c51d1c:21 ComponentMask
 vec2 n8 = (n5*n7); // b4f3eba9521b88bd862835ba50c51d1c:94 Multiply
 float n9 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:29 Constant
 vec2 n10 = (n7/vec2(n9)); // b4f3eba9521b88bd862835ba50c51d1c:51 Divide
 vec2 n11 = (n8-n10); // b4f3eba9521b88bd862835ba50c51d1c:165 Subtract
 float n12 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:30 Constant
 vec2 n13 = (n11*vec2(n12)); // b4f3eba9521b88bd862835ba50c51d1c:93 Multiply
 float n14 = dot(n13,n13); // b4f3eba9521b88bd862835ba50c51d1c:56 DotProduct
 float n15 = sqrt(n14); // b4f3eba9521b88bd862835ba50c51d1c:160 SquareRoot
 float n16 = (n4/n15); // b4f3eba9521b88bd862835ba50c51d1c:50 Divide
 float n17 = (n3+n16); // b4f3eba9521b88bd862835ba50c51d1c:11 Add
 vec3 n18 = ((n2).rgb*vec3(n17)); // b4f3eba9521b88bd862835ba50c51d1c:98 Multiply
 vec3 n19 = (vec3(n1)*n18); // b4f3eba9521b88bd862835ba50c51d1c:99 Multiply
 vec4 n20 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec3 n21 = (n19*(n20).rgb); // b4f3eba9521b88bd862835ba50c51d1c:96 Multiply
 vec4 n22 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec2 n23 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1429 TextureCoordinate
 vec2 n24 = n23; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:839 FunctionInput
 float n25 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:378 Constant
 float n26 = n25; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:840 FunctionInput
 float n27 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:379 Constant
 float n28 = n27; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:841 FunctionInput
 vec2 n29 = vec2(n26,n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:128 AppendVector
 vec2 n30 = (n24+n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:73 Add
 float n31 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:380 Constant
 float n32 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:381 Constant
 float n33 = n32; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:838 FunctionInput
 float n34 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:382 Constant
 float n35 = n34; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:842 FunctionInput
 float n36 = knifeSphere(n30,vec2(n31),n33,n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1345 SphereMask
 float n37 = n36; // b4f3eba9521b88bd862835ba50c51d1c:64 MaterialFunctionCall
 float n38 = (n37*n37); // b4f3eba9521b88bd862835ba50c51d1c:95 Multiply
 float n39 = (n38*n38); // b4f3eba9521b88bd862835ba50c51d1c:100 Multiply
 float n40 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:28 Constant
 float n41 = n40; // b4f3eba9521b88bd862835ba50c51d1c:163 StaticSwitchParameter
 float n42 = (n39*n41); // b4f3eba9521b88bd862835ba50c51d1c:91 Multiply
 float n43 = ((n22).a*n42); // b4f3eba9521b88bd862835ba50c51d1c:97 Multiply
 float n44 = 0.20000000298; // b4f3eba9521b88bd862835ba50c51d1c:146 ScalarParameter
 float n45 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n46 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n47 = (n45-n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n48 = n44; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n49 = (n47*n48); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n50 = clamp(n49,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n51 = n50; // b4f3eba9521b88bd862835ba50c51d1c:66 MaterialFunctionCall
 float n52 = (n43*n51); // b4f3eba9521b88bd862835ba50c51d1c:92 Multiply
 emissive=n21; opacity=n52; distortion=vec2(0.0,0.0);
}

void sourceToyMaterial506(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 vec4 n1 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // 6c6a6a68209b61c2f0fe0be4b5003662:66 TextureSample
 emissive=(n1).rgb; opacity=1.0; distortion=vec2(0.0,0.0);
}

void sourceToyMaterial507(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 float n1 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:144 ScalarParameter
 vec4 n2 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:183 VectorParameter
 float n3 = 0.0; // b4f3eba9521b88bd862835ba50c51d1c:31 Constant
 float n4 = 0.10000000149; // b4f3eba9521b88bd862835ba50c51d1c:145 ScalarParameter
 vec2 n5 = localUV*vec2(1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:169 TextureCoordinate
 vec4 n6 = vec4(1.0,1.0,1.0,1.0); // b4f3eba9521b88bd862835ba50c51d1c:40 Constant4Vector
 vec2 n7 = (n6).rg; // b4f3eba9521b88bd862835ba50c51d1c:21 ComponentMask
 vec2 n8 = (n5*n7); // b4f3eba9521b88bd862835ba50c51d1c:94 Multiply
 float n9 = 2.0; // b4f3eba9521b88bd862835ba50c51d1c:29 Constant
 vec2 n10 = (n7/vec2(n9)); // b4f3eba9521b88bd862835ba50c51d1c:51 Divide
 vec2 n11 = (n8-n10); // b4f3eba9521b88bd862835ba50c51d1c:165 Subtract
 float n12 = 0.5; // b4f3eba9521b88bd862835ba50c51d1c:30 Constant
 vec2 n13 = (n11*vec2(n12)); // b4f3eba9521b88bd862835ba50c51d1c:93 Multiply
 float n14 = dot(n13,n13); // b4f3eba9521b88bd862835ba50c51d1c:56 DotProduct
 float n15 = sqrt(n14); // b4f3eba9521b88bd862835ba50c51d1c:160 SquareRoot
 float n16 = (n4/n15); // b4f3eba9521b88bd862835ba50c51d1c:50 Divide
 float n17 = (n3+n16); // b4f3eba9521b88bd862835ba50c51d1c:11 Add
 vec3 n18 = ((n2).rgb*vec3(n17)); // b4f3eba9521b88bd862835ba50c51d1c:98 Multiply
 vec3 n19 = (vec3(n1)*n18); // b4f3eba9521b88bd862835ba50c51d1c:99 Multiply
 vec4 n20 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec3 n21 = (n19*(n20).rgb); // b4f3eba9521b88bd862835ba50c51d1c:96 Multiply
 vec4 n22 = sourceColor; // b4f3eba9521b88bd862835ba50c51d1c:192 VertexColor
 vec2 n23 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1429 TextureCoordinate
 vec2 n24 = n23; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:839 FunctionInput
 float n25 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:378 Constant
 float n26 = n25; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:840 FunctionInput
 float n27 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:379 Constant
 float n28 = n27; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:841 FunctionInput
 vec2 n29 = vec2(n26,n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:128 AppendVector
 vec2 n30 = (n24+n29); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:73 Add
 float n31 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:380 Constant
 float n32 = 0.5; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:381 Constant
 float n33 = n32; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:838 FunctionInput
 float n34 = 0.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:382 Constant
 float n35 = n34; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:842 FunctionInput
 float n36 = knifeSphere(n30,vec2(n31),n33,n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1345 SphereMask
 float n37 = n36; // b4f3eba9521b88bd862835ba50c51d1c:64 MaterialFunctionCall
 float n38 = (n37*n37); // b4f3eba9521b88bd862835ba50c51d1c:95 Multiply
 float n39 = (n38*n38); // b4f3eba9521b88bd862835ba50c51d1c:100 Multiply
 float n40 = 1.0; // b4f3eba9521b88bd862835ba50c51d1c:28 Constant
 float n41 = n40; // b4f3eba9521b88bd862835ba50c51d1c:163 StaticSwitchParameter
 float n42 = (n39*n41); // b4f3eba9521b88bd862835ba50c51d1c:91 Multiply
 float n43 = ((n22).a*n42); // b4f3eba9521b88bd862835ba50c51d1c:97 Multiply
 float n44 = 0.20000000298; // b4f3eba9521b88bd862835ba50c51d1c:146 ScalarParameter
 float n45 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n46 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n47 = (n45-n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n48 = n44; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:837 FunctionInput
 float n49 = (n47*n48); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n50 = clamp(n49,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n51 = n50; // b4f3eba9521b88bd862835ba50c51d1c:66 MaterialFunctionCall
 float n52 = (n43*n51); // b4f3eba9521b88bd862835ba50c51d1c:92 Multiply
 emissive=n21; opacity=n52; distortion=vec2(0.0,0.0);
}

void sourceToyMaterial508(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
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
 emissive=n10; opacity=1.0; distortion=vec2(0.0,0.0);
}

void sourceMaterial509(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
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
 emissive=n52; opacity=1.0; distortion=vec2(0.0,0.0);
}
void sourceMaterial510(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.3?mix(1.0,0.0,clamp((age-(0.0))/0.3,0.0,1.0)):0.0),0.0,0.0,0.0);
 vec4 n1 = vec4(0.00999999977648,0.20000000298,1.0,1.0); // a23e66ad8891b1611875a8b4ec9af8a7:1197 VectorParameter
 vec4 n2 = vec4(0.10000000149,0.5,1.0,1.0); // a23e66ad8891b1611875a8b4ec9af8a7:1198 VectorParameter
 vec4 n3 = vec4(0.10000000149,0.5,1.0,1.0); // a23e66ad8891b1611875a8b4ec9af8a7:1198 VectorParameter
 vec3 n4 = ((n2).rgb*vec3((n3).a)); // a23e66ad8891b1611875a8b4ec9af8a7:995 Multiply
 vec2 n5 = localUV*vec2(1.0,1.0); // a23e66ad8891b1611875a8b4ec9af8a7:1129 TextureCoordinate
 vec2 n6 = vec2(0.0,0.0); // a23e66ad8891b1611875a8b4ec9af8a7:854 Constant2Vector
 vec2 n7 = (n5+n6); // a23e66ad8891b1611875a8b4ec9af8a7:740 Add
 vec2 n8 = localUV*vec2(1.0,1.0); // a23e66ad8891b1611875a8b4ec9af8a7:1128 TextureCoordinate
 vec2 n9 = (n8+FxTime*vec2(-1.0,0.0)); // a23e66ad8891b1611875a8b4ec9af8a7:1013 Panner
 vec4 n10 = knifeSample(Sampler1,n9,true,ivec2(0,0)); // a23e66ad8891b1611875a8b4ec9af8a7:1145 TextureSample
 vec4 n11 = knifeSample(Sampler1,n9,true,ivec2(0,0)); // a23e66ad8891b1611875a8b4ec9af8a7:1146 TextureSample
 float n12 = ((n10).r+(n11).g); // a23e66ad8891b1611875a8b4ec9af8a7:737 Add
 float n13 = 0.0; // a23e66ad8891b1611875a8b4ec9af8a7:1085 ScalarParameter
 float n14 = (n12*n13); // a23e66ad8891b1611875a8b4ec9af8a7:992 Multiply
 vec2 n15 = localUV*vec2(1.0,1.0); // a23e66ad8891b1611875a8b4ec9af8a7:1130 TextureCoordinate
 float n16 = (n15).r; // a23e66ad8891b1611875a8b4ec9af8a7:797 ComponentMask
 float n17 = (n16+0.0)*4.0; // a23e66ad8891b1611875a8b4ec9af8a7:859 ConstantBiasScale
 float n18 = (n14*n17); // a23e66ad8891b1611875a8b4ec9af8a7:993 Multiply
 vec2 n19 = (n7+vec2(n18)); // a23e66ad8891b1611875a8b4ec9af8a7:738 Add
 vec4 n20 = knifeSample(Sampler0,n19,true,ivec2(1,0)); // a23e66ad8891b1611875a8b4ec9af8a7:1167 TextureSampleParameter2D
 float n21 = 8.0; // a23e66ad8891b1611875a8b4ec9af8a7:1084 ScalarParameter
 vec3 n22 = pow(max((n20).rgb,vec3(0.0)),vec3(n21)); // a23e66ad8891b1611875a8b4ec9af8a7:1028 Power
 vec3 n23 = (n4*n22); // a23e66ad8891b1611875a8b4ec9af8a7:996 Multiply
 vec3 n24 = ((n1).rgb+n23); // a23e66ad8891b1611875a8b4ec9af8a7:739 Add
 vec4 n25 = sourceColor; // a23e66ad8891b1611875a8b4ec9af8a7:1202 VertexColor
 vec3 n26 = (n24*(n25).rgb); // a23e66ad8891b1611875a8b4ec9af8a7:991 Multiply
 vec2 n27 = localUV*vec2(1.0,1.0); // a23e66ad8891b1611875a8b4ec9af8a7:1131 TextureCoordinate
 float n28 = (n27).r; // a23e66ad8891b1611875a8b4ec9af8a7:798 ComponentMask
 float n29 = (n28+-0.00999999977648)*2.0; // a23e66ad8891b1611875a8b4ec9af8a7:860 ConstantBiasScale
 float n30 = clamp(n29,0.0,1.0); // a23e66ad8891b1611875a8b4ec9af8a7:870 ConstantClamp
 vec3 n31 = (vec3(n30)*(n20).rgb); // a23e66ad8891b1611875a8b4ec9af8a7:994 Multiply
 float n32 = 1.0; // a23e66ad8891b1611875a8b4ec9af8a7:1083 ScalarParameter
 vec3 n33 = pow(max(n31,vec3(0.0)),vec3(n32)); // a23e66ad8891b1611875a8b4ec9af8a7:1027 Power
 vec4 n34 = sourceColor; // a23e66ad8891b1611875a8b4ec9af8a7:1202 VertexColor
 vec3 n35 = (n33*vec3((n34).a)); // a23e66ad8891b1611875a8b4ec9af8a7:989 Multiply
 emissive=n26; opacity=(n35).x; distortion=vec2(0.0,0.0);
}
void sourceMaterial511(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.3?mix(1.0,0.0,clamp((age-(0.0))/0.3,0.0,1.0)):0.0),0.0,0.0,0.0);
 float n1 = 2.0; // beefcb016db96bbf9d23991830a17fc3:76 ScalarParameter
 vec4 n2 = vec4(1.0,0.150049030781,0.063151538372,1.0); // beefcb016db96bbf9d23991830a17fc3:94 VectorParameter
 float n3 = 4.0; // beefcb016db96bbf9d23991830a17fc3:22 Constant
 vec2 n4 = localUV*vec2(1.0,1.0); // beefcb016db96bbf9d23991830a17fc3:82 TextureCoordinate
 vec2 n5 = (n4+FxTime*vec2(1.0,0.0)); // beefcb016db96bbf9d23991830a17fc3:65 Panner
 vec4 n6 = knifeSample(Sampler0,n5,true,ivec2(0,0)); // beefcb016db96bbf9d23991830a17fc3:88 TextureSample
 vec2 n7 = localUV*vec2(1.0,1.0); // beefcb016db96bbf9d23991830a17fc3:83 TextureCoordinate
 vec2 n8 = vec2(0.333000004292,0.0); // beefcb016db96bbf9d23991830a17fc3:30 Constant2Vector
 vec2 n9 = (n7+n8); // beefcb016db96bbf9d23991830a17fc3:10 Add
 vec2 n10 = (n9+FxTime*vec2(1.0,0.0)); // beefcb016db96bbf9d23991830a17fc3:66 Panner
 vec4 n11 = knifeSample(Sampler0,n10,true,ivec2(0,0)); // beefcb016db96bbf9d23991830a17fc3:89 TextureSample
 float n12 = ((n6).r+(n11).g); // beefcb016db96bbf9d23991830a17fc3:9 Add
 float n13 = 1.0; // beefcb016db96bbf9d23991830a17fc3:77 ScalarParameter
 float n14 = pow(max(n12,0.0),n13); // beefcb016db96bbf9d23991830a17fc3:69 Power
 float n15 = (n3*n14); // beefcb016db96bbf9d23991830a17fc3:52 Multiply
 float n16 = (n15+n12); // beefcb016db96bbf9d23991830a17fc3:8 Add
 vec3 n17 = ((n2).rgb*vec3(n16)); // beefcb016db96bbf9d23991830a17fc3:51 Multiply
 vec3 n18 = (vec3(n1)*n17); // beefcb016db96bbf9d23991830a17fc3:55 Multiply
 vec4 n19 = sourceColor; // beefcb016db96bbf9d23991830a17fc3:96 VertexColor
 vec3 n20 = (n18*(n19).rgb); // beefcb016db96bbf9d23991830a17fc3:58 Multiply
 vec4 n21 = sourceColor; // beefcb016db96bbf9d23991830a17fc3:96 VertexColor
 float n22 = -0.25; // beefcb016db96bbf9d23991830a17fc3:25 Constant
 float n23 = 1.0; // beefcb016db96bbf9d23991830a17fc3:24 Constant
 vec2 n24 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1439 TextureCoordinate
 float n25 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:905 FunctionInput
 vec2 n26 = (n24*vec2(n25)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1235 Multiply
 float n27 = (n26).r; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:239 ComponentMask
 float n28 = (1.0-n27); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1272 OneMinus
 float n29 = fract(n28); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:616 Frac
 float n30 = n22; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:907 FunctionInput
 float n31 = n23; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:908 FunctionInput
 float n32 = n29; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:668 FunctionInput
 float n33 = n30; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:669 FunctionInput
 float n34 = (n32+n33); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:22 Add
 float n35 = n31; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:670 FunctionInput
 float n36 = (n34*n35); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1102 Multiply
 float n37 = n36; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1081 MaterialFunctionCall
 float n38 = clamp(n37,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:496 ConstantClamp
 float n39 = n38; // beefcb016db96bbf9d23991830a17fc3:41 MaterialFunctionCall
 float n40 = (n39*n39); // beefcb016db96bbf9d23991830a17fc3:59 Multiply
 float n41 = 0.0; // beefcb016db96bbf9d23991830a17fc3:27 Constant
 float n42 = 4.0; // beefcb016db96bbf9d23991830a17fc3:26 Constant
 vec2 n43 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1439 TextureCoordinate
 float n44 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:905 FunctionInput
 vec2 n45 = (n43*vec2(n44)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1235 Multiply
 float n46 = (n45).r; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:239 ComponentMask
 float n47 = fract(n46); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:615 Frac
 float n48 = n41; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:907 FunctionInput
 float n49 = n42; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:908 FunctionInput
 float n50 = n47; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:668 FunctionInput
 float n51 = n48; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:669 FunctionInput
 float n52 = (n50+n51); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:22 Add
 float n53 = n49; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:670 FunctionInput
 float n54 = (n52*n53); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1102 Multiply
 float n55 = n54; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1080 MaterialFunctionCall
 float n56 = clamp(n55,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:495 ConstantClamp
 float n57 = n56; // beefcb016db96bbf9d23991830a17fc3:40 MaterialFunctionCall
 float n58 = (n40*n57); // beefcb016db96bbf9d23991830a17fc3:54 Multiply
 float n59 = 0.0; // beefcb016db96bbf9d23991830a17fc3:28 Constant
 vec4 n60 = dynamic4; // beefcb016db96bbf9d23991830a17fc3:38 DynamicParameter
 float n61 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:689 FunctionInput
 float n62 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1349 StaticBool
 float n63 = n62; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:691 FunctionInput
 vec2 n64 = localUV*vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1412 TextureCoordinate
 vec2 n65 = n64; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:687 FunctionInput
 vec2 n66 = vec2(1.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:422 Constant2Vector
 vec2 n67 = n66; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:686 FunctionInput
 vec2 n68 = (n65*n67); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1112 Multiply
 float n69 = FxTime; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1498 Time
 float n70 = n59; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:693 FunctionInput
 float n71 = (n69*n70); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1114 Multiply
 vec2 n72 = (n68+n71*vec2(0.10000000149,0.10000000149)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1274 Panner
 vec4 n73 = knifeSample(Sampler1,n72,true,ivec2(0,0)); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1471 TextureSample
 float n74 = (n73).r; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1356 StaticSwitch
 float n75 = 1.0; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:690 FunctionInput
 float n76 = pow(max(n74,0.0),n75); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1298 Power
 float n77 = (n61*n76); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1113 Multiply
 float n78 = 0.20000000298; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:279 Constant
 float n79 = n78; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:692 FunctionInput
 float n80 = (n77+n79); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:29 Add
 float n81 = clamp(n80,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:480 ConstantClamp
 float n82 = (n60).r; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:694 FunctionInput
 float n83 = (1.0-n82); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1267 OneMinus
 float n84 = (n81-n83); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1367 Subtract
 float n85 = clamp(n84,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:481 ConstantClamp
 float n86 = n85; // beefcb016db96bbf9d23991830a17fc3:42 MaterialFunctionCall
 float n87 = (n58*n86); // beefcb016db96bbf9d23991830a17fc3:56 Multiply
 float n88 = ((n21).a*n87); // beefcb016db96bbf9d23991830a17fc3:57 Multiply
 float n89 = (n16*n88); // beefcb016db96bbf9d23991830a17fc3:53 Multiply
 float n90 = clamp(n89,0.0,1.0); // beefcb016db96bbf9d23991830a17fc3:33 ConstantClamp
 float n91 = 0.899999976158; // beefcb016db96bbf9d23991830a17fc3:23 Constant
 float n92 = fxRadialBoostDepthAlpha(n90,n91,200.0,sourceDepthUE,destinationDepthUE); // beefcb016db96bbf9d23991830a17fc3:36 DepthBiasedAlpha
 emissive=n20; opacity=n92; distortion=vec2(0.0,0.0);
}
void sourceMaterial512(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(1.0,0.0,clamp((age-(0.0))/1.0,0.0,1.0)):0.0),0.0,0.0,0.0);
 float n1 = 0.800000011921; // 9c25ef734aa23a76e2feffea0b251e93:1532 Constant
 vec3 n2 = fxSourceCameraVectorTangent(); // 9c25ef734aa23a76e2feffea0b251e93:1472 CameraVector
 vec3 n3 = vec3(0.0,0.0,1.0); // 9c25ef734aa23a76e2feffea0b251e93:1549 Constant3Vector
 float n4 = dot(n2,n3); // 9c25ef734aa23a76e2feffea0b251e93:1565 DotProduct
 float n5 = (1.0-n4); // 9c25ef734aa23a76e2feffea0b251e93:1667 OneMinus
 float n6 = 1.0; // 9c25ef734aa23a76e2feffea0b251e93:1530 Constant
 float n7 = pow(max(n5,0.0),n6); // 9c25ef734aa23a76e2feffea0b251e93:1675 Power
 float n8 = 2.0; // 9c25ef734aa23a76e2feffea0b251e93:1531 Constant
 float n9 = (n7*n8); // 9c25ef734aa23a76e2feffea0b251e93:1648 Multiply
 float n10 = 0.20000000298; // 9c25ef734aa23a76e2feffea0b251e93:1533 Constant
 vec4 n11 = sourceColor; // 9c25ef734aa23a76e2feffea0b251e93:1585 MeshEmitterVertexColor
 vec3 n12 = (vec3(n10)*(n11).rgb); // 9c25ef734aa23a76e2feffea0b251e93:1649 Multiply
 vec3 n13 = (n1>=n9?(n1>n9?n12:n12):(n11).rgb); // 9c25ef734aa23a76e2feffea0b251e93:1569 If
 emissive=n13; opacity=1.0; distortion=vec2(0.0,0.0);
}
void sourceMaterial513(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.25?mix(0.0,10.0,clamp((age-(0.0))/0.25,0.0,1.0)):(age<1.0?mix(10.0,0.0,clamp((age-(0.25))/0.75,0.0,1.0)):0.0)),0.0,0.0,0.0);
 vec4 n1 = knifeSample(Sampler1,localUV,false,ivec2(1,1)); // a9cb373484b0e1c8dee1ec759a5383be:864 TextureSampleParameter2D
 vec3 n2 = fxSourceReflectionVectorTangent((n1).rgb); // a9cb373484b0e1c8dee1ec759a5383be:692 ReflectionVector
 vec2 n3 = (n2).rg; // a9cb373484b0e1c8dee1ec759a5383be:152 ComponentMask
 float n4 = 3.0; // a9cb373484b0e1c8dee1ec759a5383be:719 ScalarParameter
 vec2 n5 = (n3/vec2(n4)); // a9cb373484b0e1c8dee1ec759a5383be:376 Divide
 vec2 n6 = (n5+FxTime*vec2(0.0,0.0)); // a9cb373484b0e1c8dee1ec759a5383be:637 Panner
 vec4 n7 = knifeSample(Sampler0,n6,true,ivec2(0,0)); // a9cb373484b0e1c8dee1ec759a5383be:826 TextureSample
 float n8 = 10.0; // a9cb373484b0e1c8dee1ec759a5383be:720 ScalarParameter
 float n9 = ((n7).r*n8); // a9cb373484b0e1c8dee1ec759a5383be:457 Multiply
 vec4 n10 = knifeSample(Sampler2,localUV,true,ivec2(1,1)); // a9cb373484b0e1c8dee1ec759a5383be:863 TextureSampleParameter2D
 vec3 n11 = mix((n10).rgb,vec3(dot((n10).rgb,vec3(0.3,0.59,0.11))),1.0); // a9cb373484b0e1c8dee1ec759a5383be:364 Desaturation
 vec3 n12 = (vec3(n9)+n11); // a9cb373484b0e1c8dee1ec759a5383be:16 Add
 vec4 n13 = sourceColor; // a9cb373484b0e1c8dee1ec759a5383be:938 VertexColor
 vec3 n14 = (n12*(n13).rgb); // a9cb373484b0e1c8dee1ec759a5383be:450 Multiply
 vec4 n15 = sourceColor; // a9cb373484b0e1c8dee1ec759a5383be:938 VertexColor
 vec4 n16 = knifeSample(Sampler2,localUV,true,ivec2(1,1)); // a9cb373484b0e1c8dee1ec759a5383be:863 TextureSampleParameter2D
 vec4 n17 = knifeSample(Sampler2,localUV,true,ivec2(1,1)); // a9cb373484b0e1c8dee1ec759a5383be:863 TextureSampleParameter2D
 float n18 = ((n16).r*(n17).a); // a9cb373484b0e1c8dee1ec759a5383be:454 Multiply
 float n19 = 2.0; // a9cb373484b0e1c8dee1ec759a5383be:185 Constant
 float n20 = (n18*n19); // a9cb373484b0e1c8dee1ec759a5383be:455 Multiply
 float n21 = ((n15).a*n20); // a9cb373484b0e1c8dee1ec759a5383be:451 Multiply
 float n22 = clamp(n21,0.0,1.0); // a9cb373484b0e1c8dee1ec759a5383be:324 ConstantClamp
 float n23 = destinationDepthUE; // a9cb373484b0e1c8dee1ec759a5383be:792 SceneDepth
 float n24 = sourceDepthUE; // a9cb373484b0e1c8dee1ec759a5383be:665 PixelDepth
 float n25 = (n23-n24); // a9cb373484b0e1c8dee1ec759a5383be:802 Subtract
 float n26 = 0.0500000007451; // a9cb373484b0e1c8dee1ec759a5383be:718 ScalarParameter
 float n27 = (n25*n26); // a9cb373484b0e1c8dee1ec759a5383be:452 Multiply
 float n28 = clamp(n27,0.0,1.0); // a9cb373484b0e1c8dee1ec759a5383be:325 ConstantClamp
 float n29 = n28; // a9cb373484b0e1c8dee1ec759a5383be:799 StaticSwitchParameter
 float n30 = (n22*n29); // a9cb373484b0e1c8dee1ec759a5383be:453 Multiply
 vec4 n31 = dynamic4; // a9cb373484b0e1c8dee1ec759a5383be:427 DynamicParameter
 vec3 n32 = ((n1).rgb*vec3((n31).r)); // a9cb373484b0e1c8dee1ec759a5383be:458 Multiply
 vec3 n33 = (vec3((n17).a)*n32); // a9cb373484b0e1c8dee1ec759a5383be:459 Multiply
 emissive=n14; opacity=n30; distortion=(n33).xy;
}
void sourceMaterial514(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,1.0,1.0,1.0);
 float n1 = 1.0; // cdf3d7928784017e5c36cfddf3fd2588:3079 Constant
 vec4 n2 = sourceColor; // cdf3d7928784017e5c36cfddf3fd2588:3233 VertexColor
 vec3 n3 = (vec3(n1)*(n2).rgb); // cdf3d7928784017e5c36cfddf3fd2588:3155 Multiply
 vec4 n4 = sourceColor; // cdf3d7928784017e5c36cfddf3fd2588:3233 VertexColor
 float n5 = -1.0; // cdf3d7928784017e5c36cfddf3fd2588:3086 Constant
 vec3 n6 = fxSourceCameraVectorTangent(); // cdf3d7928784017e5c36cfddf3fd2588:3057 CameraVector
 vec3 n7 = (vec3(n5)*n6); // cdf3d7928784017e5c36cfddf3fd2588:3153 Multiply
 vec3 n8 = fxSourceCameraVectorTangent(); // cdf3d7928784017e5c36cfddf3fd2588:3056 CameraVector
 vec2 n9 = localUV*vec2(1.0,1.0); // cdf3d7928784017e5c36cfddf3fd2588:3202 TextureCoordinate
 vec2 n10 = localUV*vec2(1.0,1.0); // cdf3d7928784017e5c36cfddf3fd2588:3203 TextureCoordinate
 vec2 n11 = (n10+FxTime*vec2(0.949999988079,1.0)); // cdf3d7928784017e5c36cfddf3fd2588:3181 Panner
 vec4 n12 = knifeSample(Sampler1,n11,true,ivec2(0,0)); // cdf3d7928784017e5c36cfddf3fd2588:3215 TextureSample
 float n13 = 0.0649999976158; // cdf3d7928784017e5c36cfddf3fd2588:3197 ScalarParameter
 float n14 = ((n12).b*n13); // cdf3d7928784017e5c36cfddf3fd2588:3149 Multiply
 vec2 n15 = (n9+vec2(n14)); // cdf3d7928784017e5c36cfddf3fd2588:3044 Add
 vec4 n16 = knifeSample(Sampler0,n15,false,ivec2(1,1)); // cdf3d7928784017e5c36cfddf3fd2588:3212 TextureSample
 vec2 n17 = ((n16).rgb).rg; // cdf3d7928784017e5c36cfddf3fd2588:3071 ComponentMask
 vec3 n18 = vec3(n17,sqrt(max(0.0,1.0-dot(n17,n17)))); // cdf3d7928784017e5c36cfddf3fd2588:3118 DeriveNormalZ
 float n19 = dot(n8,n18); // cdf3d7928784017e5c36cfddf3fd2588:3129 DotProduct
 vec3 n20 = (vec3(n19)*n18); // cdf3d7928784017e5c36cfddf3fd2588:3151 Multiply
 float n21 = 2.0; // cdf3d7928784017e5c36cfddf3fd2588:3085 Constant
 vec3 n22 = (n20*vec3(n21)); // cdf3d7928784017e5c36cfddf3fd2588:3152 Multiply
 vec3 n23 = (n7+n22); // cdf3d7928784017e5c36cfddf3fd2588:3046 Add
 vec3 n24 = fxSourceTransform(n23,2,0); // cdf3d7928784017e5c36cfddf3fd2588:3225 Transform
 vec4 n25 = vec4(0.0,0.0,1.0,1.0); // cdf3d7928784017e5c36cfddf3fd2588:3227 VectorParameter
 float n26 = dot(n24,(n25).rgb); // cdf3d7928784017e5c36cfddf3fd2588:3128 DotProduct
 float n27 = clamp(n26,0.0,1.0); // cdf3d7928784017e5c36cfddf3fd2588:3111 ConstantClamp
 vec4 n28 = knifeSample(Sampler0,n15,false,ivec2(1,1)); // cdf3d7928784017e5c36cfddf3fd2588:3212 TextureSample
 float n29 = (n27*(n28).b); // cdf3d7928784017e5c36cfddf3fd2588:3154 Multiply
 float n30 = 10.0; // cdf3d7928784017e5c36cfddf3fd2588:3087 Constant
 float n31 = pow(max(n29,0.0),n30); // cdf3d7928784017e5c36cfddf3fd2588:3187 Power
 float n32 = clamp(n31,0.0,1.0); // cdf3d7928784017e5c36cfddf3fd2588:3112 ConstantClamp
 vec3 n33 = fxSourceTransform(n18,2,0); // cdf3d7928784017e5c36cfddf3fd2588:3224 Transform
 float n34 = dot((n25).rgb,n33); // cdf3d7928784017e5c36cfddf3fd2588:3126 DotProduct
 float n35 = clamp(n34,0.20000000298,1.0); // cdf3d7928784017e5c36cfddf3fd2588:3109 ConstantClamp
 float n36 = (n35*(n28).b); // cdf3d7928784017e5c36cfddf3fd2588:3162 Multiply
 vec3 n37 = vec3(n17,sqrt(max(0.0,1.0-dot(n17,n17)))); // cdf3d7928784017e5c36cfddf3fd2588:3117 DeriveNormalZ
 float n38 = (abs((1.0-max(0.0,dot(n37,fxSourceCameraVectorTangent()))))<0.000001?0.0:pow(abs((1.0-max(0.0,dot(n37,fxSourceCameraVectorTangent())))),3.0)); // cdf3d7928784017e5c36cfddf3fd2588:3133 Fresnel
 float n39 = (n38*(n28).b); // cdf3d7928784017e5c36cfddf3fd2588:3161 Multiply
 float n40 = (n36*n39); // cdf3d7928784017e5c36cfddf3fd2588:3163 Multiply
 float n41 = (n32+n40); // cdf3d7928784017e5c36cfddf3fd2588:3045 Add
 float n42 = (n41*(n28).b); // cdf3d7928784017e5c36cfddf3fd2588:3150 Multiply
 float n43 = ((n4).a*n42); // cdf3d7928784017e5c36cfddf3fd2588:3159 Multiply
 float n44 = 1.0; // cdf3d7928784017e5c36cfddf3fd2588:3082 Constant
 vec3 n45 = (n37*vec3(n44)); // cdf3d7928784017e5c36cfddf3fd2588:3148 Multiply
 vec3 n46 = (n45*vec3((n28).b)); // cdf3d7928784017e5c36cfddf3fd2588:3156 Multiply
 emissive=n3; opacity=n43; distortion=(n46).xy;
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


// MC two-light GGX/Smith/Schlick/Burley port. Not a recovered source native BRDF.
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

void knifeMaterial309(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<1.0?mix(1.998344,0.0,clamp((age-(4e-06))/0.999996,0.0,1.0)):0.0),(age<0.405706?sourceHermite(0.0,0.102165,0.0,0.308907970275,clamp((age-(-0.005949))/0.411655,0.0,1.0)):(age<1.002919?mix(0.102165,0.504422,clamp((age-(0.405706))/0.597213,0.0,1.0)):0.504422)),0.0,0.0);
 vec4 n1 = vec4(1.0,1.0,1.0,1.0); // 88f3875988189805fba52803fa7c033b:6119 VectorParameter
 vec4 n2 = knifeSample(Sampler0,localUV,true,ivec2(0,0)); // 88f3875988189805fba52803fa7c033b:5963 TextureSample
 vec4 n3 = dynamic4; // 88f3875988189805fba52803fa7c033b:5059 DynamicParameter
 vec3 n4 = pow(max((n2).rgb,vec3(0.0)),vec3((n3).g)); // 88f3875988189805fba52803fa7c033b:5586 Power
 vec3 n5 = ((n1).rgb*n4); // 88f3875988189805fba52803fa7c033b:5158 Multiply
 vec4 n6 = dynamic4; // 88f3875988189805fba52803fa7c033b:5059 DynamicParameter
 vec3 n7 = (n5*vec3((n6).r)); // 88f3875988189805fba52803fa7c033b:5159 Multiply
 vec4 n8 = sourceColor; // 88f3875988189805fba52803fa7c033b:6169 VertexColor
 vec3 n9 = (n7*(n8).rgb); // 88f3875988189805fba52803fa7c033b:5160 Multiply
 emissive=n9; opacity=1.0; distortion=vec2(0.0,0.0);
}

void knifeMaterial310(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4((age<0.101539?sourceHermite(-0.666473,0.596447,0.843436285548,0.344522446966,clamp((age-(0.001445))/0.100094,0.0,1.0)):(age<0.998555?sourceHermite(0.596447,2.103867,3.08751920482,0.0,clamp((age-(0.101539))/0.897016,0.0,1.0)):2.103867)),(age<0.201774?sourceHermite(0.0,0.999527,1.2086068897,0.587550956724,clamp((age-(0.0))/0.201774,0.0,1.0)):(age<0.894705?sourceHermite(0.999527,1.507499,2.01776379511,-0.01001285295,clamp((age-(0.201774))/0.692931,0.0,1.0)):(age<0.987788?sourceHermite(1.507499,0.988169,-0.00134504935,-0.540434406103,clamp((age-(0.894705))/0.093083,0.0,1.0)):0.988169))),(age<0.101781?sourceHermite(-0.743482,-0.01323,0.078206711075,0.5122286836,clamp((age-(0.001706))/0.100075,0.0,1.0)):(age<0.997093?sourceHermite(-0.01323,1.835382,4.58260791578,0.0,clamp((age-(0.101781))/0.895312,0.0,1.0)):1.835382)),0.0);
 float n1 = 0.070000000298; // 7c3ded5c67ecae2be0a3a6576daa1d59:206 Constant
 vec2 n2 = localUV*vec2(1.0,1.0); // 7c3ded5c67ecae2be0a3a6576daa1d59:421 TextureCoordinate
 float n3 = -0.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:204 Constant
 vec2 n4 = (n2+vec2(n3)); // 7c3ded5c67ecae2be0a3a6576daa1d59:118 Add
 float n5 = 3.59999990463; // 7c3ded5c67ecae2be0a3a6576daa1d59:208 Constant
 float n6 = 2.0; // 7c3ded5c67ecae2be0a3a6576daa1d59:207 Constant
 vec4 n7 = dynamic4; // 7c3ded5c67ecae2be0a3a6576daa1d59:243 DynamicParameter
 float n8 = 0.10000000149; // 7c3ded5c67ecae2be0a3a6576daa1d59:213 Constant
 float n9 = ((n7).r+n8); // 7c3ded5c67ecae2be0a3a6576daa1d59:115 Add
 float n10 = (n6*n9); // 7c3ded5c67ecae2be0a3a6576daa1d59:341 Multiply
 float n11 = (n5/n10); // 7c3ded5c67ecae2be0a3a6576daa1d59:237 Divide
 vec2 n12 = (n4*vec2(n11)); // 7c3ded5c67ecae2be0a3a6576daa1d59:354 Multiply
 float n13 = 0.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:205 Constant
 vec2 n14 = (n12+vec2(n13)); // 7c3ded5c67ecae2be0a3a6576daa1d59:119 Add
 vec4 n15 = knifeSample(Sampler0,n14,true,ivec2(1,1)); // 7c3ded5c67ecae2be0a3a6576daa1d59:436 TextureSample
 vec4 n16 = vec4(0.747670412064,0.503277242184,0.114308141172,1.0); // 7c3ded5c67ecae2be0a3a6576daa1d59:452 VectorParameter
 vec3 n17 = ((n15).rgb*(n16).rgb); // 7c3ded5c67ecae2be0a3a6576daa1d59:353 Multiply
 vec3 n18 = (vec3(n1)*n17); // 7c3ded5c67ecae2be0a3a6576daa1d59:355 Multiply
 vec4 n19 = knifeSample(Sampler1,localUV,true,ivec2(1,1)); // 7c3ded5c67ecae2be0a3a6576daa1d59:432 TextureSample
 vec3 n20 = ((n16).rgb*(n19).rgb); // 7c3ded5c67ecae2be0a3a6576daa1d59:344 Multiply
 float n21 = 4.0; // 7c3ded5c67ecae2be0a3a6576daa1d59:203 Constant
 vec2 n22 = localUV*vec2(1.0,1.0); // 7c3ded5c67ecae2be0a3a6576daa1d59:420 TextureCoordinate
 float n23 = -0.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:209 Constant
 vec2 n24 = (n22+vec2(n23)); // 7c3ded5c67ecae2be0a3a6576daa1d59:108 Add
 float n25 = 2.0; // 7c3ded5c67ecae2be0a3a6576daa1d59:210 Constant
 float n26 = 1.0; // 7c3ded5c67ecae2be0a3a6576daa1d59:212 Constant
 vec4 n27 = dynamic4; // 7c3ded5c67ecae2be0a3a6576daa1d59:243 DynamicParameter
 float n28 = 0.10000000149; // 7c3ded5c67ecae2be0a3a6576daa1d59:214 Constant
 float n29 = ((n27).g+n28); // 7c3ded5c67ecae2be0a3a6576daa1d59:116 Add
 float n30 = (n26*n29); // 7c3ded5c67ecae2be0a3a6576daa1d59:343 Multiply
 float n31 = (n25/n30); // 7c3ded5c67ecae2be0a3a6576daa1d59:238 Divide
 vec2 n32 = (n24*vec2(n31)); // 7c3ded5c67ecae2be0a3a6576daa1d59:342 Multiply
 float n33 = 0.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:211 Constant
 vec2 n34 = (n32+vec2(n33)); // 7c3ded5c67ecae2be0a3a6576daa1d59:114 Add
 vec4 n35 = knifeSample(Sampler1,n34,true,ivec2(1,1)); // 7c3ded5c67ecae2be0a3a6576daa1d59:435 TextureSample
 vec3 n36 = ((n16).rgb*(n35).rgb); // 7c3ded5c67ecae2be0a3a6576daa1d59:351 Multiply
 vec3 n37 = (vec3(n21)*n36); // 7c3ded5c67ecae2be0a3a6576daa1d59:352 Multiply
 vec3 n38 = (n20+n37); // 7c3ded5c67ecae2be0a3a6576daa1d59:117 Add
 vec3 n39 = (n18+n38); // 7c3ded5c67ecae2be0a3a6576daa1d59:113 Add
 float n40 = 1.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:202 Constant
 vec4 n41 = vec4(1.0,0.690943241119,0.0784509181976,1.0); // 7c3ded5c67ecae2be0a3a6576daa1d59:453 VectorParameter
 vec2 n42 = localUV*vec2(1.0,1.0); // 7c3ded5c67ecae2be0a3a6576daa1d59:419 TextureCoordinate
 float n43 = -0.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:198 Constant
 vec2 n44 = (n42+vec2(n43)); // 7c3ded5c67ecae2be0a3a6576daa1d59:110 Add
 float n45 = 3.0; // 7c3ded5c67ecae2be0a3a6576daa1d59:199 Constant
 vec2 n46 = (n44*vec2(n45)); // 7c3ded5c67ecae2be0a3a6576daa1d59:349 Multiply
 float n47 = 0.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:200 Constant
 vec2 n48 = (n46+vec2(n47)); // 7c3ded5c67ecae2be0a3a6576daa1d59:111 Add
 vec4 n49 = knifeSample(Sampler1,n48,true,ivec2(1,1)); // 7c3ded5c67ecae2be0a3a6576daa1d59:433 TextureSample
 vec3 n50 = ((n41).rgb*(n49).rgb); // 7c3ded5c67ecae2be0a3a6576daa1d59:346 Multiply
 float n51 = 0.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:196 Constant
 vec4 n52 = knifeSample(Sampler2,vec2(0.0),true,ivec2(1,1)); // 7c3ded5c67ecae2be0a3a6576daa1d59:434 TextureSample
 vec3 n53 = mix((n52).rgb,vec3(dot((n52).rgb,vec3(0.3,0.59,0.11))),1.0); // 7c3ded5c67ecae2be0a3a6576daa1d59:235 Desaturation
 float n54 = 1.0; // 7c3ded5c67ecae2be0a3a6576daa1d59:197 Constant
 vec3 n55 = pow(max(n53,vec3(0.0)),vec3(n54)); // 7c3ded5c67ecae2be0a3a6576daa1d59:378 Power
 vec3 n56 = (vec3(n51)*n55); // 7c3ded5c67ecae2be0a3a6576daa1d59:348 Multiply
 vec3 n57 = ((n41).rgb*n56); // 7c3ded5c67ecae2be0a3a6576daa1d59:347 Multiply
 vec3 n58 = (n50+n57); // 7c3ded5c67ecae2be0a3a6576daa1d59:109 Add
 vec3 n59 = (vec3(n40)*n58); // 7c3ded5c67ecae2be0a3a6576daa1d59:350 Multiply
 float n60 = 1.0; // 7c3ded5c67ecae2be0a3a6576daa1d59:201 Constant
 vec3 n61 = pow(max(n59,vec3(0.0)),vec3(n60)); // 7c3ded5c67ecae2be0a3a6576daa1d59:379 Power
 vec3 n62 = (n39+n61); // 7c3ded5c67ecae2be0a3a6576daa1d59:112 Add
 vec4 n63 = sourceColor; // 7c3ded5c67ecae2be0a3a6576daa1d59:455 VertexColor
 vec3 n64 = (n62*(n63).rgb); // 7c3ded5c67ecae2be0a3a6576daa1d59:345 Multiply
 vec4 n65 = sourceColor; // 7c3ded5c67ecae2be0a3a6576daa1d59:455 VertexColor
 vec2 n66 = localUV*vec2(1.0,1.0); // 7c3ded5c67ecae2be0a3a6576daa1d59:418 TextureCoordinate
 float n67 = 0.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:193 Constant
 float n68 = 0.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:194 Constant
 float n69 = 0.5; // 7c3ded5c67ecae2be0a3a6576daa1d59:195 Constant
 float n70 = knifeSphere(n66,vec2(n67),n68,n69); // 7c3ded5c67ecae2be0a3a6576daa1d59:399 SphereMask
 float n71 = ((n65).a*n70); // 7c3ded5c67ecae2be0a3a6576daa1d59:340 Multiply
 float n72 = fxRadialBoostDepthAlpha(n71,0.5,10.0,sourceDepthUE,destinationDepthUE); // 7c3ded5c67ecae2be0a3a6576daa1d59:234 DepthBiasedAlpha
 emissive=n64; opacity=n72; distortion=vec2(0.0,0.0);
}

void knifeMaterial311(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(mix(1.0,3.0,particleSeed),(age<1.0?mix(1.0,0.0,clamp((age-(0.5))/0.5,0.0,1.0)):0.0),(age<0.5?mix(1.0,3.0,clamp((age-(0.0))/0.5,0.0,1.0)):3.0),mix(2.0,4.0,particleSeed));
 vec2 n1 = localUV*vec2(1.0,1.0); // 5f2b433560020a20c092a3b4e8a502ac:1788 TextureCoordinate
 vec4 n2 = dynamic4; // 5f2b433560020a20c092a3b4e8a502ac:1311 MeshEmitterDynamicParameter
 float n3 = 0.0; // 5f2b433560020a20c092a3b4e8a502ac:1200 Constant
 vec2 n4 = vec2((n2).a,n3); // 5f2b433560020a20c092a3b4e8a502ac:968 AppendVector
 vec2 n5 = (n1+n4); // 5f2b433560020a20c092a3b4e8a502ac:951 Add
 vec2 n6 = (n1+FxTime*vec2(0.5,0.0)); // 5f2b433560020a20c092a3b4e8a502ac:1589 Panner
 vec4 n7 = knifeSample(Sampler1,n6,true,ivec2(0,0)); // 5f2b433560020a20c092a3b4e8a502ac:1827 TextureSample
 vec2 n8 = ((n7).rgb).rg; // 5f2b433560020a20c092a3b4e8a502ac:1051 ComponentMask
 float n9 = 0.10000000149; // 5f2b433560020a20c092a3b4e8a502ac:1199 Constant
 vec2 n10 = (n8*vec2(n9)); // 5f2b433560020a20c092a3b4e8a502ac:1544 Multiply
 vec2 n11 = (n5+n10); // 5f2b433560020a20c092a3b4e8a502ac:950 Add
 float n12 = 0.0; // 5f2b433560020a20c092a3b4e8a502ac:1201 Constant
 vec2 n13 = fxRadialBoostRotateUV(n11,vec2(0.5,0.5),n12*3.1400001049); // 5f2b433560020a20c092a3b4e8a502ac:1637 Rotator
 vec4 n14 = knifeSample(Sampler0,n13,true,ivec2(0,0)); // 5f2b433560020a20c092a3b4e8a502ac:1826 TextureSample
 vec4 n15 = sourceColor; // 5f2b433560020a20c092a3b4e8a502ac:1316 MeshEmitterVertexColor
 vec3 n16 = (vec3((n14).r)+(n15).rgb); // 5f2b433560020a20c092a3b4e8a502ac:952 Add
 vec2 n17 = localUV*vec2(1.0,1.0); // 5f2b433560020a20c092a3b4e8a502ac:1787 TextureCoordinate
 float n18 = (n17).r; // 5f2b433560020a20c092a3b4e8a502ac:1050 ComponentMask
 float n19 = (1.0-n18); // 5f2b433560020a20c092a3b4e8a502ac:1560 OneMinus
 float n20 = (n18*n19); // 5f2b433560020a20c092a3b4e8a502ac:1539 Multiply
 float n21 = 1.0; // 5f2b433560020a20c092a3b4e8a502ac:1196 Constant
 float n22 = pow(max(n20,0.0),n21); // 5f2b433560020a20c092a3b4e8a502ac:1628 Power
 float n23 = 3.0; // 5f2b433560020a20c092a3b4e8a502ac:1197 Constant
 float n24 = (n22*n23); // 5f2b433560020a20c092a3b4e8a502ac:1541 Multiply
 float n25 = clamp(n24,0.0,1.0); // 5f2b433560020a20c092a3b4e8a502ac:1257 ConstantClamp
 float n26 = ((n14).r*n25); // 5f2b433560020a20c092a3b4e8a502ac:1543 Multiply
 vec4 n27 = sourceColor; // 5f2b433560020a20c092a3b4e8a502ac:1316 MeshEmitterVertexColor
 float n28 = (n26*(n27).a); // 5f2b433560020a20c092a3b4e8a502ac:1542 Multiply
 vec4 n29 = dynamic4; // 5f2b433560020a20c092a3b4e8a502ac:1311 MeshEmitterDynamicParameter
 vec2 n30 = localUV*vec2(1.0,1.0); // 5f2b433560020a20c092a3b4e8a502ac:1789 TextureCoordinate
 vec4 n31 = knifeSample(Sampler2,n30,true,ivec2(0,0)); // 5f2b433560020a20c092a3b4e8a502ac:1828 TextureSample
 float n32 = ((n29).g+(n31).r); // 5f2b433560020a20c092a3b4e8a502ac:953 Add
 float n33 = floor(n32); // 5f2b433560020a20c092a3b4e8a502ac:1272 Floor
 float n34 = (n28*n33); // 5f2b433560020a20c092a3b4e8a502ac:1545 Multiply
 float n35 = 1.20000004768; // 5f2b433560020a20c092a3b4e8a502ac:1198 Constant
 vec3 n36 = vec3(0.0,0.0,facing); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:141 CameraVector
 vec3 n37 = vec3(0.0,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:451 Constant3Vector
 vec3 n38 = n37; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:716 FunctionInput
 float n39 = dot(n36,n38); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:572 DotProduct
 float n40 = abs(n39); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:2 Abs
 float n41 = n35; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:717 FunctionInput
 float n42 = pow(max(n40,0.0),n41); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1301 Power
 float n43 = n42; // 5f2b433560020a20c092a3b4e8a502ac:1308 MaterialFunctionCall
 float n44 = (n34*n43); // 5f2b433560020a20c092a3b4e8a502ac:1540 Multiply
 emissive=n16; opacity=n44; distortion=vec2(0.0,0.0);
}

// Exact Custom2301 two-sided Fresnel. selectionTerm is explicit, not invented color.
vec3 sourceCustom2301(float facing, float powerValue, vec3 selectionTerm) {
    float base = abs(1.0-abs(facing));
    return vec3(base < 0.000001 ? 0.0 : pow(base,powerValue)) + selectionTerm;
}

void knifeMaterial312(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,(age<0.2?mix(20.0,10.0,clamp((age-(0.0))/0.2,0.0,1.0)):(age<0.6?mix(10.0,2.0,clamp((age-(0.2))/0.4,0.0,1.0)):2.0)),3.0,0.0);
 vec4 n1 = sourceColor; // 4b09246d081be4ad12fbbc03b0483b21:2471 MeshEmitterVertexColor
 vec2 n2 = (localUV+FxTime*vec2(-0.0500000007451,-0.40000000596)); // 4b09246d081be4ad12fbbc03b0483b21:2877 Panner
 vec4 n3 = knifeSample(Sampler1,n2,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3448 TextureSample
 float n4 = 0.5; // 4b09246d081be4ad12fbbc03b0483b21:2166 Constant
 float n5 = ((n3).r*n4); // 4b09246d081be4ad12fbbc03b0483b21:2797 Multiply
 vec2 n6 = localUV*vec2(2.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:3376 TextureCoordinate
 vec2 n7 = (n6+FxTime*vec2(0.0,-1.0)); // 4b09246d081be4ad12fbbc03b0483b21:2875 Panner
 vec2 n8 = (vec2(n5)+n7); // 4b09246d081be4ad12fbbc03b0483b21:1702 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3447 TextureSample
 float n10 = 3.0; // 4b09246d081be4ad12fbbc03b0483b21:2163 Constant
 vec3 n11 = pow(max((n9).rgb,vec3(0.0)),vec3(n10)); // 4b09246d081be4ad12fbbc03b0483b21:2928 Power
 float n12 = 100.0; // 4b09246d081be4ad12fbbc03b0483b21:2159 Constant
 vec3 n13 = (n11*vec3(n12)); // 4b09246d081be4ad12fbbc03b0483b21:2791 Multiply
 float n14 = 0.5; // 4b09246d081be4ad12fbbc03b0483b21:2164 Constant
 vec3 n15 = ((n9).rgb*vec3(n14)); // 4b09246d081be4ad12fbbc03b0483b21:2792 Multiply
 vec3 n16 = (n13+n15); // 4b09246d081be4ad12fbbc03b0483b21:1701 Add
 vec2 n17 = localUV*vec2(1.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:3377 TextureCoordinate
 vec4 n18 = vec4(2.0,0.5,0.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:3638 VectorParameter
 vec2 n19 = ((n18).rgb).rg; // 4b09246d081be4ad12fbbc03b0483b21:1903 ComponentMask
 vec2 n20 = (n17*n19); // 4b09246d081be4ad12fbbc03b0483b21:2789 Multiply
 float n21 = FxTime; // 4b09246d081be4ad12fbbc03b0483b21:3556 Time
 float n22 = -0.20000000298; // 4b09246d081be4ad12fbbc03b0483b21:2156 Constant
 float n23 = (n21*n22); // 4b09246d081be4ad12fbbc03b0483b21:2790 Multiply
 vec2 n24 = (n20+n23*vec2(0.300000011921,0.5)); // 4b09246d081be4ad12fbbc03b0483b21:2876 Panner
 float n25 = 0.0; // 4b09246d081be4ad12fbbc03b0483b21:2153 Constant
 float n26 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2152 Constant
 float n27 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2151 Constant
 float n28 = mix(n25,n26,n27); // 4b09246d081be4ad12fbbc03b0483b21:2420 LinearInterpolate
 float n29 = 0.00999999977648; // 4b09246d081be4ad12fbbc03b0483b21:2150 Constant
 float n30 = (n28*n29); // 4b09246d081be4ad12fbbc03b0483b21:2787 Multiply
 vec2 n31 = (n24+vec2(n30)); // 4b09246d081be4ad12fbbc03b0483b21:1698 Add
 vec4 n32 = knifeSample(Sampler2,n31,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3518 TextureSampleParameter2D
 vec4 n33 = knifeSample(Sampler2,n24,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3519 TextureSampleParameter2D
 vec2 n34 = vec2((n32).r,(n33).r); // 4b09246d081be4ad12fbbc03b0483b21:1732 AppendVector
 vec2 n35 = (n24-vec2(n30)); // 4b09246d081be4ad12fbbc03b0483b21:3311 Subtract
 vec4 n36 = knifeSample(Sampler2,n35,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3520 TextureSampleParameter2D
 vec3 n37 = vec3(n34,(n36).r); // 4b09246d081be4ad12fbbc03b0483b21:1733 AppendVector
 float n38 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2149 Constant
 float n39 = (1.0-n38); // 4b09246d081be4ad12fbbc03b0483b21:2858 OneMinus
 vec3 n40 = mix(n37,vec3(dot(n37,vec3(0.3,0.59,0.11))),n39); // 4b09246d081be4ad12fbbc03b0483b21:2313 Desaturation
 float n41 = 2.0; // 4b09246d081be4ad12fbbc03b0483b21:2154 Constant
 vec3 n42 = pow(max(n40,vec3(0.0)),vec3(n41)); // 4b09246d081be4ad12fbbc03b0483b21:2926 Power
 float n43 = 0.10000000149; // 4b09246d081be4ad12fbbc03b0483b21:2155 Constant
 vec3 n44 = (n42*vec3(n43)); // 4b09246d081be4ad12fbbc03b0483b21:2788 Multiply
 vec3 n45 = (n16+n44); // 4b09246d081be4ad12fbbc03b0483b21:1699 Add
 vec3 n46 = ((n1).rgb*n45); // 4b09246d081be4ad12fbbc03b0483b21:2793 Multiply
 vec4 n47 = sourceColor; // 4b09246d081be4ad12fbbc03b0483b21:2471 MeshEmitterVertexColor
 vec3 n48 = vec3(0.0,0.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:2236 Constant3Vector
 vec3 n49 = vec3(0.0,0.0,facing); // 4b09246d081be4ad12fbbc03b0483b21:1751 CameraVector
 float n50 = dot(n48,n49); // 4b09246d081be4ad12fbbc03b0483b21:2336 DotProduct
 float n51 = abs(n50); // 4b09246d081be4ad12fbbc03b0483b21:1588 Abs
 float n52 = 4.0; // 4b09246d081be4ad12fbbc03b0483b21:2147 Constant
 float n53 = pow(max(n51,0.0),n52); // 4b09246d081be4ad12fbbc03b0483b21:2925 Power
 float n54 = 3.0; // 4b09246d081be4ad12fbbc03b0483b21:2148 Constant
 float n55 = (n53*n54); // 4b09246d081be4ad12fbbc03b0483b21:2786 Multiply
 float n56 = (1.0-n51); // 4b09246d081be4ad12fbbc03b0483b21:2859 OneMinus
 float n57 = (n51*n56); // 4b09246d081be4ad12fbbc03b0483b21:2785 Multiply
 float n58 = 0.800000011921; // 4b09246d081be4ad12fbbc03b0483b21:2157 Constant
 float n59 = pow(max(n57,0.0),n58); // 4b09246d081be4ad12fbbc03b0483b21:2927 Power
 float n60 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2158 Constant
 float n61 = (n59*n60); // 4b09246d081be4ad12fbbc03b0483b21:2795 Multiply
 float n62 = (n55*n61); // 4b09246d081be4ad12fbbc03b0483b21:2796 Multiply
 vec3 n63 = ((n9).rgb+vec3(n62)); // 4b09246d081be4ad12fbbc03b0483b21:1700 Add
 vec3 n64 = (vec3((n47).a)*n63); // 4b09246d081be4ad12fbbc03b0483b21:2794 Multiply
 float n65 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n66 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n67 = (n65-n66); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n68 = 0.00999999977648; // original Vector4 PreviewValue 0f7fc32a00dff6ec54f53b4c34e2c5dd:837
 float n69 = (n67*n68); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n70 = clamp(n69,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n71 = n70; // 4b09246d081be4ad12fbbc03b0483b21:2458 MaterialFunctionCall
 vec3 n72 = (n64*vec3(n71)); // 4b09246d081be4ad12fbbc03b0483b21:2783 Multiply
 float n73 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2146 Constant
 vec3 n74 = sourceCustom2301(facing,n73,vec3(0.0)); // 4b09246d081be4ad12fbbc03b0483b21:2301 exact Custom; selection=0 gameplay assumption
 vec3 n75 = (vec3(1.0)-n74); // 4b09246d081be4ad12fbbc03b0483b21:2857 OneMinus
 vec3 n76 = (n72*n75); // 4b09246d081be4ad12fbbc03b0483b21:2784 Multiply
 float n77 = 2.0; // 4b09246d081be4ad12fbbc03b0483b21:2165 Constant
 vec3 n78 = pow(max(n76,vec3(0.0)),vec3(n77)); // 4b09246d081be4ad12fbbc03b0483b21:2924 Power
 emissive=n46; opacity=(n78).x; distortion=vec2(0.0,0.0);
}

void knifeMaterial313(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,(age<0.2?mix(20.0,10.0,clamp((age-(0.0))/0.2,0.0,1.0)):(age<0.6?mix(10.0,2.0,clamp((age-(0.2))/0.4,0.0,1.0)):2.0)),3.0,0.0);
 vec4 n1 = sourceColor; // 4b09246d081be4ad12fbbc03b0483b21:2471 MeshEmitterVertexColor
 vec2 n2 = (localUV+FxTime*vec2(-0.0500000007451,-0.40000000596)); // 4b09246d081be4ad12fbbc03b0483b21:2877 Panner
 vec4 n3 = knifeSample(Sampler1,n2,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3448 TextureSample
 float n4 = 0.5; // 4b09246d081be4ad12fbbc03b0483b21:2166 Constant
 float n5 = ((n3).r*n4); // 4b09246d081be4ad12fbbc03b0483b21:2797 Multiply
 vec2 n6 = localUV*vec2(2.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:3376 TextureCoordinate
 vec2 n7 = (n6+FxTime*vec2(0.0,-1.0)); // 4b09246d081be4ad12fbbc03b0483b21:2875 Panner
 vec2 n8 = (vec2(n5)+n7); // 4b09246d081be4ad12fbbc03b0483b21:1702 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3447 TextureSample
 float n10 = 3.0; // 4b09246d081be4ad12fbbc03b0483b21:2163 Constant
 vec3 n11 = pow(max((n9).rgb,vec3(0.0)),vec3(n10)); // 4b09246d081be4ad12fbbc03b0483b21:2928 Power
 float n12 = 100.0; // 4b09246d081be4ad12fbbc03b0483b21:2159 Constant
 vec3 n13 = (n11*vec3(n12)); // 4b09246d081be4ad12fbbc03b0483b21:2791 Multiply
 float n14 = 0.5; // 4b09246d081be4ad12fbbc03b0483b21:2164 Constant
 vec3 n15 = ((n9).rgb*vec3(n14)); // 4b09246d081be4ad12fbbc03b0483b21:2792 Multiply
 vec3 n16 = (n13+n15); // 4b09246d081be4ad12fbbc03b0483b21:1701 Add
 vec2 n17 = localUV*vec2(1.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:3377 TextureCoordinate
 vec4 n18 = vec4(2.0,0.5,0.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:3638 VectorParameter
 vec2 n19 = ((n18).rgb).rg; // 4b09246d081be4ad12fbbc03b0483b21:1903 ComponentMask
 vec2 n20 = (n17*n19); // 4b09246d081be4ad12fbbc03b0483b21:2789 Multiply
 float n21 = FxTime; // 4b09246d081be4ad12fbbc03b0483b21:3556 Time
 float n22 = -0.20000000298; // 4b09246d081be4ad12fbbc03b0483b21:2156 Constant
 float n23 = (n21*n22); // 4b09246d081be4ad12fbbc03b0483b21:2790 Multiply
 vec2 n24 = (n20+n23*vec2(0.300000011921,0.5)); // 4b09246d081be4ad12fbbc03b0483b21:2876 Panner
 float n25 = 0.0; // 4b09246d081be4ad12fbbc03b0483b21:2153 Constant
 float n26 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2152 Constant
 float n27 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2151 Constant
 float n28 = mix(n25,n26,n27); // 4b09246d081be4ad12fbbc03b0483b21:2420 LinearInterpolate
 float n29 = 0.00999999977648; // 4b09246d081be4ad12fbbc03b0483b21:2150 Constant
 float n30 = (n28*n29); // 4b09246d081be4ad12fbbc03b0483b21:2787 Multiply
 vec2 n31 = (n24+vec2(n30)); // 4b09246d081be4ad12fbbc03b0483b21:1698 Add
 vec4 n32 = knifeSample(Sampler2,n31,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3518 TextureSampleParameter2D
 vec4 n33 = knifeSample(Sampler2,n24,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3519 TextureSampleParameter2D
 vec2 n34 = vec2((n32).r,(n33).r); // 4b09246d081be4ad12fbbc03b0483b21:1732 AppendVector
 vec2 n35 = (n24-vec2(n30)); // 4b09246d081be4ad12fbbc03b0483b21:3311 Subtract
 vec4 n36 = knifeSample(Sampler2,n35,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3520 TextureSampleParameter2D
 vec3 n37 = vec3(n34,(n36).r); // 4b09246d081be4ad12fbbc03b0483b21:1733 AppendVector
 float n38 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2149 Constant
 float n39 = (1.0-n38); // 4b09246d081be4ad12fbbc03b0483b21:2858 OneMinus
 vec3 n40 = mix(n37,vec3(dot(n37,vec3(0.3,0.59,0.11))),n39); // 4b09246d081be4ad12fbbc03b0483b21:2313 Desaturation
 float n41 = 2.0; // 4b09246d081be4ad12fbbc03b0483b21:2154 Constant
 vec3 n42 = pow(max(n40,vec3(0.0)),vec3(n41)); // 4b09246d081be4ad12fbbc03b0483b21:2926 Power
 float n43 = 0.10000000149; // 4b09246d081be4ad12fbbc03b0483b21:2155 Constant
 vec3 n44 = (n42*vec3(n43)); // 4b09246d081be4ad12fbbc03b0483b21:2788 Multiply
 vec3 n45 = (n16+n44); // 4b09246d081be4ad12fbbc03b0483b21:1699 Add
 vec3 n46 = ((n1).rgb*n45); // 4b09246d081be4ad12fbbc03b0483b21:2793 Multiply
 vec4 n47 = sourceColor; // 4b09246d081be4ad12fbbc03b0483b21:2471 MeshEmitterVertexColor
 vec3 n48 = vec3(0.0,0.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:2236 Constant3Vector
 vec3 n49 = vec3(0.0,0.0,facing); // 4b09246d081be4ad12fbbc03b0483b21:1751 CameraVector
 float n50 = dot(n48,n49); // 4b09246d081be4ad12fbbc03b0483b21:2336 DotProduct
 float n51 = abs(n50); // 4b09246d081be4ad12fbbc03b0483b21:1588 Abs
 float n52 = 4.0; // 4b09246d081be4ad12fbbc03b0483b21:2147 Constant
 float n53 = pow(max(n51,0.0),n52); // 4b09246d081be4ad12fbbc03b0483b21:2925 Power
 float n54 = 3.0; // 4b09246d081be4ad12fbbc03b0483b21:2148 Constant
 float n55 = (n53*n54); // 4b09246d081be4ad12fbbc03b0483b21:2786 Multiply
 float n56 = (1.0-n51); // 4b09246d081be4ad12fbbc03b0483b21:2859 OneMinus
 float n57 = (n51*n56); // 4b09246d081be4ad12fbbc03b0483b21:2785 Multiply
 float n58 = 0.800000011921; // 4b09246d081be4ad12fbbc03b0483b21:2157 Constant
 float n59 = pow(max(n57,0.0),n58); // 4b09246d081be4ad12fbbc03b0483b21:2927 Power
 float n60 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2158 Constant
 float n61 = (n59*n60); // 4b09246d081be4ad12fbbc03b0483b21:2795 Multiply
 float n62 = (n55*n61); // 4b09246d081be4ad12fbbc03b0483b21:2796 Multiply
 vec3 n63 = ((n9).rgb+vec3(n62)); // 4b09246d081be4ad12fbbc03b0483b21:1700 Add
 vec3 n64 = (vec3((n47).a)*n63); // 4b09246d081be4ad12fbbc03b0483b21:2794 Multiply
 float n65 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n66 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n67 = (n65-n66); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n68 = 0.00999999977648; // original Vector4 PreviewValue 0f7fc32a00dff6ec54f53b4c34e2c5dd:837
 float n69 = (n67*n68); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n70 = clamp(n69,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n71 = n70; // 4b09246d081be4ad12fbbc03b0483b21:2458 MaterialFunctionCall
 vec3 n72 = (n64*vec3(n71)); // 4b09246d081be4ad12fbbc03b0483b21:2783 Multiply
 float n73 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2146 Constant
 vec3 n74 = sourceCustom2301(facing,n73,vec3(0.0)); // 4b09246d081be4ad12fbbc03b0483b21:2301 exact Custom; selection=0 gameplay assumption
 vec3 n75 = (vec3(1.0)-n74); // 4b09246d081be4ad12fbbc03b0483b21:2857 OneMinus
 vec3 n76 = (n72*n75); // 4b09246d081be4ad12fbbc03b0483b21:2784 Multiply
 float n77 = 2.0; // 4b09246d081be4ad12fbbc03b0483b21:2165 Constant
 vec3 n78 = pow(max(n76,vec3(0.0)),vec3(n77)); // 4b09246d081be4ad12fbbc03b0483b21:2924 Power
 emissive=n46; opacity=(n78).x; distortion=vec2(0.0,0.0);
}

void knifeMaterial314(float sourceDepthUE,float destinationDepthUE,float facing,out vec3 emissive,out float opacity,out vec2 distortion) {
 vec4 dynamic4=vec4(1.0,(age<0.2?mix(20.0,10.0,clamp((age-(0.0))/0.2,0.0,1.0)):(age<0.6?mix(10.0,2.0,clamp((age-(0.2))/0.4,0.0,1.0)):2.0)),3.0,0.0);
 vec4 n1 = sourceColor; // 4b09246d081be4ad12fbbc03b0483b21:2471 MeshEmitterVertexColor
 vec2 n2 = (localUV+FxTime*vec2(-0.0500000007451,-0.40000000596)); // 4b09246d081be4ad12fbbc03b0483b21:2877 Panner
 vec4 n3 = knifeSample(Sampler1,n2,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3448 TextureSample
 float n4 = 0.5; // 4b09246d081be4ad12fbbc03b0483b21:2166 Constant
 float n5 = ((n3).r*n4); // 4b09246d081be4ad12fbbc03b0483b21:2797 Multiply
 vec2 n6 = localUV*vec2(2.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:3376 TextureCoordinate
 vec2 n7 = (n6+FxTime*vec2(0.0,-1.0)); // 4b09246d081be4ad12fbbc03b0483b21:2875 Panner
 vec2 n8 = (vec2(n5)+n7); // 4b09246d081be4ad12fbbc03b0483b21:1702 Add
 vec4 n9 = knifeSample(Sampler0,n8,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3447 TextureSample
 float n10 = 3.0; // 4b09246d081be4ad12fbbc03b0483b21:2163 Constant
 vec3 n11 = pow(max((n9).rgb,vec3(0.0)),vec3(n10)); // 4b09246d081be4ad12fbbc03b0483b21:2928 Power
 float n12 = 100.0; // 4b09246d081be4ad12fbbc03b0483b21:2159 Constant
 vec3 n13 = (n11*vec3(n12)); // 4b09246d081be4ad12fbbc03b0483b21:2791 Multiply
 float n14 = 0.5; // 4b09246d081be4ad12fbbc03b0483b21:2164 Constant
 vec3 n15 = ((n9).rgb*vec3(n14)); // 4b09246d081be4ad12fbbc03b0483b21:2792 Multiply
 vec3 n16 = (n13+n15); // 4b09246d081be4ad12fbbc03b0483b21:1701 Add
 vec2 n17 = localUV*vec2(1.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:3377 TextureCoordinate
 vec4 n18 = vec4(2.0,0.5,0.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:3638 VectorParameter
 vec2 n19 = ((n18).rgb).rg; // 4b09246d081be4ad12fbbc03b0483b21:1903 ComponentMask
 vec2 n20 = (n17*n19); // 4b09246d081be4ad12fbbc03b0483b21:2789 Multiply
 float n21 = FxTime; // 4b09246d081be4ad12fbbc03b0483b21:3556 Time
 float n22 = -0.20000000298; // 4b09246d081be4ad12fbbc03b0483b21:2156 Constant
 float n23 = (n21*n22); // 4b09246d081be4ad12fbbc03b0483b21:2790 Multiply
 vec2 n24 = (n20+n23*vec2(0.300000011921,0.5)); // 4b09246d081be4ad12fbbc03b0483b21:2876 Panner
 float n25 = 0.0; // 4b09246d081be4ad12fbbc03b0483b21:2153 Constant
 float n26 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2152 Constant
 float n27 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2151 Constant
 float n28 = mix(n25,n26,n27); // 4b09246d081be4ad12fbbc03b0483b21:2420 LinearInterpolate
 float n29 = 0.00999999977648; // 4b09246d081be4ad12fbbc03b0483b21:2150 Constant
 float n30 = (n28*n29); // 4b09246d081be4ad12fbbc03b0483b21:2787 Multiply
 vec2 n31 = (n24+vec2(n30)); // 4b09246d081be4ad12fbbc03b0483b21:1698 Add
 vec4 n32 = knifeSample(Sampler2,n31,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3518 TextureSampleParameter2D
 vec4 n33 = knifeSample(Sampler2,n24,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3519 TextureSampleParameter2D
 vec2 n34 = vec2((n32).r,(n33).r); // 4b09246d081be4ad12fbbc03b0483b21:1732 AppendVector
 vec2 n35 = (n24-vec2(n30)); // 4b09246d081be4ad12fbbc03b0483b21:3311 Subtract
 vec4 n36 = knifeSample(Sampler2,n35,true,ivec2(0,0)); // 4b09246d081be4ad12fbbc03b0483b21:3520 TextureSampleParameter2D
 vec3 n37 = vec3(n34,(n36).r); // 4b09246d081be4ad12fbbc03b0483b21:1733 AppendVector
 float n38 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2149 Constant
 float n39 = (1.0-n38); // 4b09246d081be4ad12fbbc03b0483b21:2858 OneMinus
 vec3 n40 = mix(n37,vec3(dot(n37,vec3(0.3,0.59,0.11))),n39); // 4b09246d081be4ad12fbbc03b0483b21:2313 Desaturation
 float n41 = 2.0; // 4b09246d081be4ad12fbbc03b0483b21:2154 Constant
 vec3 n42 = pow(max(n40,vec3(0.0)),vec3(n41)); // 4b09246d081be4ad12fbbc03b0483b21:2926 Power
 float n43 = 0.10000000149; // 4b09246d081be4ad12fbbc03b0483b21:2155 Constant
 vec3 n44 = (n42*vec3(n43)); // 4b09246d081be4ad12fbbc03b0483b21:2788 Multiply
 vec3 n45 = (n16+n44); // 4b09246d081be4ad12fbbc03b0483b21:1699 Add
 vec3 n46 = ((n1).rgb*n45); // 4b09246d081be4ad12fbbc03b0483b21:2793 Multiply
 vec4 n47 = sourceColor; // 4b09246d081be4ad12fbbc03b0483b21:2471 MeshEmitterVertexColor
 vec3 n48 = vec3(0.0,0.0,1.0); // 4b09246d081be4ad12fbbc03b0483b21:2236 Constant3Vector
 vec3 n49 = vec3(0.0,0.0,facing); // 4b09246d081be4ad12fbbc03b0483b21:1751 CameraVector
 float n50 = dot(n48,n49); // 4b09246d081be4ad12fbbc03b0483b21:2336 DotProduct
 float n51 = abs(n50); // 4b09246d081be4ad12fbbc03b0483b21:1588 Abs
 float n52 = 4.0; // 4b09246d081be4ad12fbbc03b0483b21:2147 Constant
 float n53 = pow(max(n51,0.0),n52); // 4b09246d081be4ad12fbbc03b0483b21:2925 Power
 float n54 = 3.0; // 4b09246d081be4ad12fbbc03b0483b21:2148 Constant
 float n55 = (n53*n54); // 4b09246d081be4ad12fbbc03b0483b21:2786 Multiply
 float n56 = (1.0-n51); // 4b09246d081be4ad12fbbc03b0483b21:2859 OneMinus
 float n57 = (n51*n56); // 4b09246d081be4ad12fbbc03b0483b21:2785 Multiply
 float n58 = 0.800000011921; // 4b09246d081be4ad12fbbc03b0483b21:2157 Constant
 float n59 = pow(max(n57,0.0),n58); // 4b09246d081be4ad12fbbc03b0483b21:2927 Power
 float n60 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2158 Constant
 float n61 = (n59*n60); // 4b09246d081be4ad12fbbc03b0483b21:2795 Multiply
 float n62 = (n55*n61); // 4b09246d081be4ad12fbbc03b0483b21:2796 Multiply
 vec3 n63 = ((n9).rgb+vec3(n62)); // 4b09246d081be4ad12fbbc03b0483b21:1700 Add
 vec3 n64 = (vec3((n47).a)*n63); // 4b09246d081be4ad12fbbc03b0483b21:2794 Multiply
 float n65 = destinationDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1321 SceneDepth
 float n66 = sourceDepthUE; // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1291 PixelDepth
 float n67 = (n65-n66); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1393 Subtract
 float n68 = 0.00999999977648; // original Vector4 PreviewValue 0f7fc32a00dff6ec54f53b4c34e2c5dd:837
 float n69 = (n67*n68); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:1202 Multiply
 float n70 = clamp(n69,0.0,1.0); // 0f7fc32a00dff6ec54f53b4c34e2c5dd:493 ConstantClamp
 float n71 = n70; // 4b09246d081be4ad12fbbc03b0483b21:2458 MaterialFunctionCall
 vec3 n72 = (n64*vec3(n71)); // 4b09246d081be4ad12fbbc03b0483b21:2783 Multiply
 float n73 = 1.0; // 4b09246d081be4ad12fbbc03b0483b21:2146 Constant
 vec3 n74 = sourceCustom2301(facing,n73,vec3(0.0)); // 4b09246d081be4ad12fbbc03b0483b21:2301 exact Custom; selection=0 gameplay assumption
 vec3 n75 = (vec3(1.0)-n74); // 4b09246d081be4ad12fbbc03b0483b21:2857 OneMinus
 vec3 n76 = (n72*n75); // 4b09246d081be4ad12fbbc03b0483b21:2784 Multiply
 float n77 = 2.0; // 4b09246d081be4ad12fbbc03b0483b21:2165 Constant
 vec3 n78 = pow(max(n76,vec3(0.0)),vec3(n77)); // 4b09246d081be4ad12fbbc03b0483b21:2924 Power
 emissive=n46; opacity=(n78).x; distortion=vec2(0.0,0.0);
}

void sourceMaterial522(float sourceDepthUE, float destinationDepthUE, float facing,
                       out vec3 emissive, out float opacity, out vec2 distortion) {
    vec2 e0 = 0.5 / vec2(textureSize(Sampler0, 0));
    vec2 e1 = 0.5 / vec2(textureSize(Sampler1, 0));
    float shape = clamp(texture(Sampler0, clamp(localUV, e0, 1.0 - e0)).r, 0.0, 1.0);
    float maskX = clamp(texture(Sampler1, clamp(localUV, e1, 1.0 - e1)).r, 0.0, 1.0);
    float vSoft = smoothstep(0.0, 0.16, localUV.y) * smoothstep(1.0, 0.84, localUV.y);
    float tailSoft = smoothstep(1.0, 0.52, localUV.x) * smoothstep(0.0, 0.05, localUV.x);
    float envelope = shape * maskX * vSoft * tailSoft;

    float t = FxTime + particleSeed * 7.31;
    vec2 uvWarp = fract(localUV * vec2(1.0, 1.0) + t * vec2(-0.15, -0.04));
    float warpH = texture(Sampler3, uvWarp).r - 0.5;
    vec2 uvCaustic = fract(localUV * vec2(1.15, 0.95)
            + vec2(warpH * 0.16, warpH * 0.12)
            + t * vec2(-0.92, 0.28));
    float caustic = pow(max(texture(Sampler2, uvCaustic).b, 0.0), 1.25);

    vec2 uvNoise = fract(localUV * vec2(1.45, 1.05) + t * vec2(-0.62, 0.10));
    float noise = texture(Sampler4, uvNoise).r;

    float wisps = caustic * (0.40 + 1.15 * noise);
    float edgeFade = smoothstep(0.08, 0.44, facing);
    float energy = envelope * (0.14 + 1.75 * wisps);
    emissive = sourceColor.rgb * energy;
    opacity = clamp(sourceColor.a * envelope * (0.24 + 1.45 * wisps) * edgeFade, 0.0, 1.0);
    distortion = vec2(0.0);
}

void sourceMaterial523(float sourceDepthUE, float destinationDepthUE, float facing,
                       out vec3 emissive, out float opacity, out vec2 distortion) {
    float radial = pow(clamp(localUV.y, 0.0, 1.0), 2.5);
    float axial = smoothstep(0.0, 0.18, localUV.x) * smoothstep(1.0, 0.72, localUV.x);
    float envelope = radial * axial;

    float t = FxTime + particleSeed * 5.17;
    vec2 uvWarp = fract(vec2(localUV.x * 1.1 + t * 0.42, localUV.y));
    float warp = (texture(Sampler1, uvWarp).r - 0.5) * 0.11;
    vec2 uvFlow = fract(vec2(localUV.x * 1.45 + t * 1.15 + warp, localUV.y * 0.85 + warp * 0.5));
    float flow = pow(max(texture(Sampler0, uvFlow).b, 0.0), 1.2);
    vec2 uvStreak = fract(vec2(localUV.x + t * 1.65, localUV.y));
    float streak = texture(Sampler2, uvStreak).r;

    float edgeFade = smoothstep(0.06, 0.38, facing);
    float energy = envelope * (0.24 + 1.05 * flow + 0.50 * streak);
    emissive = sourceColor.rgb * energy;
    opacity = clamp(sourceColor.a * energy * edgeFade, 0.0, 1.0);
    distortion = vec2(0.0);
}

void sourceMaterial524(float sourceDepthUE, float destinationDepthUE, float facing,
                       out vec3 emissive, out float opacity, out vec2 distortion) {
    vec2 e2 = 0.5 / vec2(textureSize(Sampler2, 0));
    float maskX = clamp(texture(Sampler2, clamp(localUV, e2, 1.0 - e2)).r, 0.0, 1.0);
    float vCenter = pow(clamp(1.0 - abs(localUV.y - 0.5) * 2.0, 0.0, 1.0), 2.3);
    float uFade = smoothstep(0.0, 0.14, localUV.x) * smoothstep(1.0, 0.22, localUV.x);
    float envelope = maskX * vCenter * uFade;

    float t = FxTime + particleSeed * 3.89;
    vec2 uvFluid = fract(vec2(localUV.x * 1.25 - t * 1.35, localUV.y));
    float fluid = texture(Sampler0, uvFluid).r;
    vec2 uvCaustic = fract(vec2(localUV.x * 1.10 - t * 0.85, localUV.y + t * 0.16));
    float caustic = pow(max(texture(Sampler1, uvCaustic).b, 0.0), 1.2);

    float edgeFade = smoothstep(0.08, 0.42, facing);
    float energy = envelope * (0.24 + 1.15 * fluid + 0.65 * caustic);
    emissive = sourceColor.rgb * energy;
    opacity = clamp(sourceColor.a * envelope * (0.30 + 1.05 * fluid + 0.55 * caustic) * edgeFade, 0.0, 1.0);
    distortion = vec2(0.0);
}

void main() {
    float sourceDepthUE = linearDepth(gl_FragCoord.z) / SourceUnit;
    float destinationDepthUE = linearDepth(texture(FxSceneDepth, gl_FragCoord.xy / FxViewport).r) / SourceUnit;
    float separation = destinationDepthUE - sourceDepthUE;
    float facing = abs(dot(viewNormal / max(length(viewNormal), 0.000001),
                           -viewPosition / max(length(viewPosition), 0.000001)));
    vec3 emissive = vec3(0.0);
    float opacity = 0.0;
    float distortion = 0.0;
    vec2 sourceDistortion = vec2(0.0);
    if (MaterialOperation == 0) {
        // MI_Spark_White_SubUV: texture scale 3, Dynamic.PowerValue = 2.
        emissive = pow(max(atlasSample().rgb * 3.0, vec3(0.0)), vec3(2.0)) * sourceColor.rgb;
        opacity = fxRadialBoostDepthAlpha(sourceColor.a, 1.0, 100.0, sourceDepthUE, destinationDepthUE);
    } else if (MaterialOperation == 1) {
        emissive = sourceColor.rgb;
        opacity = atlasSample().r * sourceColor.a;
    } else if (MaterialOperation == 2) {
        // Correct FX_Amazon_Prologue instance, resolved from all 12 imported object paths.
        emissive = atlasSample().rgb * 50.0 * vec3(1.0, 0.2220329046, 0.0830715299) * sourceColor.rgb;
        opacity = fxRadialBoostDepthAlpha(sourceColor.a, 0.9, 100.0, sourceDepthUE, destinationDepthUE);
    } else if (MaterialOperation == 3) {
        vec3 texel = atlasSample().rgb;
        emissive = (30.0 * pow(texel, vec3(4.0)) + texel) * vec3(1.0, 0.15004903, 0.063151538) * 10.0 * sourceColor.rgb;
        // Original MF_Dissolve_Blend, Dynamic.R default 1 candidate; panning input explicitly 0.
        float dissolve = clamp(sourceSample(Sampler1, localUV).r + 0.2, 0.0, 1.0);
        opacity = fxRadialBoostDepthAlpha(facing * facing * dissolve * sourceColor.a, 0.9, 200.0, sourceDepthUE, destinationDepthUE);
    } else if (MaterialOperation == 4) {
        // Outer missing hardness follows original UDK class default 100%, not modern 80%.
        float inner = sphereMask(localUV, 0.49, 0.5);
        float ring = sphereMask(localUV, 0.5, 1.0) - inner * inner;
        emissive = ring * sourceColor.a * sourceColor.rgb;
        opacity = 1.0; // Original Opacity pin is disconnected.
        distortion = ring * sourceColor.a * mix(10.0, 0.0, age);
    } else if (MaterialOperation == 5) {
        // Correct FX_OilRig_WireFence instance. Use_Flicker inherited false is a candidate default.
        float radial = 0.1 / max(length((localUV - vec2(0.5)) * 0.5), 0.000001);
        emissive = vec3(1.0, 0.2353916168, 0.0964127183) * radial * sourceColor.rgb;
        opacity = sourceColor.a * pow(sphereMask(localUV, 0.5, 0.0), 4.0) * clamp(separation * 0.1, 0.0, 1.0);
    } else if (MaterialOperation >= 6 && MaterialOperation <= 8) {
        FxRadialBoostParams params = MaterialOperation == 8 ? fxRadialBoostCenterParams() : fxRadialBoostOutParams();
        vec4 dynamic4 = MaterialOperation == 6 ? fxRadialBoost_OutDynamic(age) :
                MaterialOperation == 7 ? fxRadialBoost_CoreDynamic(age) : fxRadialBoost_CenterDynamic(age);
        // Only camera tangent Z participates in this source graph; normal dot camera supplies it.
        FxRadialBoostInputs inputs = FxRadialBoostInputs(localUV, sourceColor, dynamic4, FxTime, vec3(0.0, 0.0, facing), vec4(0.0));
        emissive = fxRadialBoostEmissive(inputs, params, Sampler0, Sampler1, true, true, sourceDepthUE, destinationDepthUE);
        opacity = fxRadialBoostOpacity(inputs, params, Sampler0, Sampler1, true, true, sourceDepthUE, destinationDepthUE);
        distortion = fxRadialBoostDistortion(inputs, params, Sampler0, Sampler1, true, true, sourceDepthUE, destinationDepthUE);
    }
    // SOURCE_KNIFE_DISPATCH_BEGIN
    if (MaterialOperation == 100) knifeMaterial100(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 101) knifeMaterial101(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 102) knifeMaterial102(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 103) knifeMaterial103(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 104) knifeMaterial104(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 105) knifeMaterial105(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 106) knifeMaterial106(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 107) knifeMaterial107(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 108) knifeMaterial108(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 109) knifeMaterial109(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 110) knifeMaterial110(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 111) knifeMaterial111(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 112) knifeMaterial112(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 113) knifeMaterial113(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 114) knifeMaterial114(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 115) knifeMaterial115(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 116) knifeMaterial116(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 117) knifeMaterial117(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 118) knifeMaterial118(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 119) knifeMaterial119(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 120) knifeMaterial120(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 121) knifeMaterial121(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 122) knifeMaterial122(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 123) knifeMaterial123(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 124) knifeMaterial124(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 125) knifeMaterial125(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 126) knifeMaterial126(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 127) knifeMaterial127(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 128) knifeMaterial128(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 129) knifeMaterial129(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 130) knifeMaterial130(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 131) knifeMaterial131(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 132) knifeMaterial132(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    else if (MaterialOperation == 200) knifeMaterial200(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 201) knifeMaterial201(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 202) knifeMaterial202(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 203) knifeMaterial203(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 204) knifeMaterial204(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 205) knifeMaterial205(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 206) knifeMaterial206(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 207) knifeMaterial207(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 208) knifeMaterial208(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 209) knifeMaterial209(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 210) knifeMaterial210(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 211) knifeMaterial211(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 212) knifeMaterial212(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 213) knifeMaterial213(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 214) knifeMaterial214(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 215) knifeMaterial215(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 216) knifeMaterial216(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 217) knifeMaterial217(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 218) knifeMaterial218(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 300) knifeMaterial300(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 301) knifeMaterial301(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 302) knifeMaterial302(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 303) knifeMaterial303(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 304) knifeMaterial304(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 305) knifeMaterial305(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 306) knifeMaterial306(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 307) knifeMaterial307(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 308) knifeMaterial308(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 309) knifeMaterial309(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 310) knifeMaterial310(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 311) knifeMaterial311(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 520) knifeMaterial112(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 521) knifeMaterial203(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 522) sourceMaterial522(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 523) sourceMaterial523(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 524) sourceMaterial524(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 312) knifeMaterial312(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 313) knifeMaterial313(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
else if (MaterialOperation == 314) knifeMaterial314(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
// SOURCE_KNIFE_DISPATCH_END
    // Held-only occlusion: project this world-FX fragment back through the captured actual hand
    // matrices and depth range. Never compare raw depths from different projections.
    if ((heldSource != 0 || FxGunOcclusion > 0.0) && FxHeldOcclusion > 0.0 && MaterialPass == 0) {
        vec4 handClip = FxToHandClip * vec4(viewPosition, 1.0);
        if (handClip.w > 0.0) {
            vec3 ndc = handClip.xyz / handClip.w;
            vec2 handUV = ndc.xy * 0.5 + 0.5;
            if (all(greaterThanEqual(handUV, vec2(0.0))) && all(lessThanEqual(handUV, vec2(1.0)))
                    && ndc.z >= -1.0 && ndc.z <= 1.0) {
                float particleDepth = mix(FxHandDepthRange.x, FxHandDepthRange.y, ndc.z*0.5+0.5);
                float surfaceDepth = texture(FxHeldDepth, handUV).r;
                if (surfaceDepth >= FxHandDepthMin && surfaceDepth < FxHandDepthMax && particleDepth > surfaceDepth + 0.000015) {
                    opacity *= 1.0 - FxHeldOcclusion;
                    if (opacity <= 0.001) discard;
                }
            }
        }
    }
    if (MaterialOperation == 500) sourceToyMaterial500(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 501) sourceToyMaterial501(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 502) sourceToyMaterial502(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 503) sourceToyMaterial503(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 504) sourceToyMaterial504(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 505) sourceToyMaterial505(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 506) sourceToyMaterial506(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 507) sourceToyMaterial507(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if (MaterialOperation == 508) sourceToyMaterial508(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if(MaterialOperation==509)sourceMaterial509(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if(MaterialOperation==510)sourceMaterial510(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if(MaterialOperation==511)sourceMaterial511(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if(MaterialOperation==512)sourceMaterial512(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if(MaterialOperation==513)sourceMaterial513(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);
    if(MaterialOperation==514)sourceMaterial514(sourceDepthUE,destinationDepthUE,facing,emissive,opacity,sourceDistortion);

    if(FxSourceLitMode!=0){
      vec3 sd,ss,sn,se;float sm,sr,smetal;
      if(MaterialOperation==509&&FxSourceLitMode==1){
        sourceLitBody(sourceDepthUE,destinationDepthUE,facing,se,sm,sd,ss,sn,sr,smetal);
        if(sm<0.33329999446868896)discard;
        vec3 N=normalize(fxSourceTangentToView()*sn),V=fxSourceUnit(-viewPosition,vec3(0,0,1));
        emissive=se+sd*(1.0-smetal)*0.4;
        emissive+=0.6*fxSourceMcBrdf(sd,ss,smetal,sr,N,V,fxSourceUnit(Light0_Direction,vec3(0,0,1)));
        emissive+=0.6*fxSourceMcBrdf(sd,ss,smetal,sr,N,V,fxSourceUnit(Light1_Direction,vec3(0,0,1)));
        opacity=1.0;
      }else if(MaterialOperation==508&&FxSourceLitMode==2){
        // Authenticated paper HIGH cooked resource is lit. Explicit MC directional/ambient diffuse mapping.
        sourceLitPaper(sourceDepthUE,destinationDepthUE,facing,se,sm,sd,ss,sn,sr,smetal);
        if(FxSourceMaskClip<0.0)discard; // caller must explicitly supply evidenced or documented fallback threshold.
        if(sm<FxSourceMaskClip)discard;
        vec3 N=normalize(fxSourceTangentToView()*sn);
        float lit=0.4+0.6*max(dot(N,fxSourceUnit(Light0_Direction,vec3(0,0,1))),0.0)+0.6*max(dot(N,fxSourceUnit(Light1_Direction,vec3(0,0,1))),0.0);
        emissive=se+sd*(lit/3.141592653589793);opacity=1.0;
      }else discard;
    }

// Source reload-only LDR visual adaptation. Original material graphs/alpha remain intact.
// FX is drawn after Oculus final composite. Bound fragment RGB before normalized
// framebuffer source-color clamping, preserving hue and the original alpha.
// This explicit LDR adaptation is not the UE tone curve.
    if (MaterialPass == 0 && (MaterialOperation >= 520 && MaterialOperation <= 524)) {
        float reloadAlpha = clamp(opacity, 0.0, 1.0);
        if (reloadAlpha <= 0.0) {
            emissive = vec3(0.0);
        } else if (MaterialOperation == 520 && (any(isinf(emissive)) || any(isnan(emissive)))) {
            // The source radial 1/r is singular at exact UV center. Its mapped
            // limit retains the original tint/particle-color ratio.
            vec3 reloadHue = vec3(0.280223488808,0.485022962093,1.0) * max(sourceColor.rgb, vec3(0.0));
            float reloadHuePeak = max(reloadHue.r, max(reloadHue.g, reloadHue.b));
            emissive = reloadHuePeak > 0.0 ? reloadHue / reloadHuePeak : vec3(0.0);
        } else {
            vec3 reloadEmission = max(emissive, vec3(0.0));
            float reloadPeak = max(reloadEmission.r, max(reloadEmission.g, reloadEmission.b));
            emissive = reloadEmission / (1.0 + reloadPeak);
        }
    }

    if (u_DepthFadeDistance > 0.0 && MaterialPass == 0) {
        float fadeDepthBlocks = (destinationDepthUE - sourceDepthUE) * SourceUnit;
        opacity *= clamp(fadeDepthBlocks / u_DepthFadeDistance, 0.0, 1.0);
    }
    if (MaterialPass == 1) {
        // Source scalar distortion broadcasts to XY. Host pixel-offset mapping is an explicit port assumption.
        vec2 offset = MaterialOperation >= 100 ? sourceDistortion : vec2(distortion);
        fragColor = vec4(max(offset, vec2(0.0)), max(-offset, vec2(0.0)));
    } else {
        fragColor = vec4(emissive, clamp(opacity, 0.0, 1.0));
    }
}
