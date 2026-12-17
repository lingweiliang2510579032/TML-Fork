#version 150
// Source-parameter adaptation + BC5 Normal & RAM PBR shading.
uniform sampler2D Tex0; uniform sampler2D Tex1; uniform sampler2D Tex2; uniform sampler2D Tex3;
uniform sampler2D Tex4; uniform sampler2D Tex5; uniform sampler2D Tex6;
uniform sampler2D Tex7; uniform sampler2D Tex8;
uniform sampler2D Sampler1; uniform sampler2D Sampler2;
uniform int NzmKind;
uniform vec4 NzmP0; uniform vec4 NzmP1; uniform vec4 NzmP2; uniform vec4 NzmP3;
uniform vec4 NzmP4; uniform vec4 NzmP5; uniform vec4 NzmP6; uniform vec4 NzmP7;
uniform vec4 NzmP8; uniform vec4 NzmP9; uniform vec4 NzmP10; uniform vec4 NzmP11;
vec4 NzmParams[12];
uniform float NzmTime;
uniform vec3 NzmRestMin; uniform vec3 NzmRestSpan;
uniform vec4 NzmState; // surface alpha, array ratio, atlas pattern, linear HDR target flag
uniform ivec2 NzmLightUV; uniform ivec2 NzmOverlayUV;
in vec2 sourceUV; in vec4 sourceColor; in vec3 restPosition;
in vec3 eyePosition; in vec3 eyeNormal;
out vec4 fragColor;
const float PI=3.141592653589793;
const float TAU=6.283185307179586;
vec3 linearRGB(vec3 c) {
    c=max(c,vec3(0.0));
    return mix(c/12.92,pow((c+0.055)/1.055,vec3(2.4)),step(vec3(0.04045),c));
}
vec3 srgbRGB(vec3 c) {
    return mix(c*12.92,1.055*pow(max(c,vec3(0)),vec3(1.0/2.4))-0.055,step(vec3(0.0031308),c));
}
vec4 colorSample(sampler2D s, vec2 uv) {
    vec4 c=texture(s,uv);
    return vec4(linearRGB(c.rgb),c.a);
}
vec2 pan(vec2 uv, vec4 tilingSpeed, vec2 offset) { return uv*tilingSpeed.xy+NzmTime*tilingSpeed.zw+offset; }
vec3 nzmWeaponDecodeBC5(vec2 rg) {
    vec2 xy=clamp(rg*2.0-1.0,vec2(-1.0),vec2(1.0));
    float z=sqrt(max(1.0-dot(xy,xy),0.0));
    return normalize(vec3(xy,z));
}
vec3 nzmWeaponNormalAdapter(vec2 rg,vec3 dx,vec3 dy,vec2 ux,vec2 uy,float strength) {
    float n2=dot(eyeNormal,eyeNormal);
    vec3 n=n2>1e-12?eyeNormal*inversesqrt(n2):vec3(0.0,0.0,1.0);
    float posScale=max(length(dx),length(dy));
    float uvScale=max(max(abs(ux.x),abs(ux.y)),max(abs(uy.x),abs(uy.y)));
    if(posScale<1e-7||uvScale<1e-7) return n;
    dx/=posScale; dy/=posScale; ux/=uvScale; uy/=uvScale;
    float det=ux.x*uy.y-ux.y*uy.x;
    if(abs(det)<1e-6) return n;
    vec3 t=(dx*uy.y-dy*ux.y)/det;
    vec3 rawB=(-dx*uy.x+dy*ux.x)/det;
    t-=n*dot(n,t);
    float t2=dot(t,t);
    if(t2<1e-6) return n;
    t*=inversesqrt(t2);
    vec3 b=cross(n,t);
    float b2=dot(b,b);
    if(b2<1e-6) return n;
    b*=inversesqrt(b2);
    if(dot(b,rawB)<0.0) b=-b;
    vec3 m=nzmWeaponDecodeBC5(rg);
    m.xy*=strength;
    return normalize(t*m.x+b*m.y+n*m.z);
}
vec3 nzmEvalLight(vec3 l,vec3 lc,vec3 n,vec3 v,float nv,float roughness,vec3 f0,vec3 diffuseColor) {
    float nl=max(dot(n,l),0.0);
    if(nl<=0.0) return vec3(0.0);
    vec3 h=normalize(v+l);
    float nh=max(dot(n,h),0.0);
    float vh=max(dot(v,h),0.0);
    float a=roughness*roughness;
    float a2=a*a;
    float d=nh*nh*(a2-1.0)+1.0;
    float D=a2/(PI*d*d);
    float k=(roughness+1.0)*(roughness+1.0)*0.125;
    float G=(nv/(nv*(1.0-k)+k))*(nl/(nl*(1.0-k)+k));
    vec3 F=f0+(1.0-f0)*pow(max(1.0-vh,0.0),5.0);
    vec3 spec=(D*G/max(4.0*nl*nv,0.001))*F;
    vec3 diff=(1.0-F)*diffuseColor/PI;
    return (diff+spec)*lc*(nl*PI);
}
vec3 nzmEnvBrdfApprox(vec3 f0,float roughness,float nv) {
    vec4 c0=vec4(-1.0,-0.0275,-0.572,0.022);
    vec4 c1=vec4(1.0,0.0425,1.04,-0.04);
    vec4 r=roughness*c0+c1;
    float a004=min(r.x*r.x,exp2(-9.28*nv))*r.x+r.y;
    vec2 ab=vec2(-1.04,1.04)*a004+r.zw;
    return f0*ab.x+clamp(50.0*f0.g,0.0,1.0)*ab.y;
}
vec3 nzmWeaponSurfaceShade(vec3 base,vec3 n,vec3 ramTexel,float roughnessScale,float clearCoat) {
    // UE4 RAM (.zyxw swizzle in 155519.asm): R=Roughness, G=AO, B=Metallic, Specular default=0.5.
    float roughness=clamp(ramTexel.r*roughnessScale,0.045,1.0);
    float ao=mix(1.0,clamp(ramTexel.g,0.0,1.0),0.85);
    float metallic=clamp(ramTexel.b,0.0,1.0);
    float v2=dot(eyePosition,eyePosition);
    vec3 v=v2>1e-12?-eyePosition*inversesqrt(v2):vec3(0.0,0.0,1.0);
    float nv=max(dot(n,v),0.001);
    vec3 f0=mix(vec3(0.04),base,metallic);
    vec3 diffuseColor=base*(1.0-metallic);
    vec3 l1=normalize(vec3(0.42,0.68,0.60));
    vec3 l2=normalize(vec3(-0.62,0.25,0.74));
    vec3 l3=normalize(vec3(-0.45,0.65,-0.61));
    vec3 direct=nzmEvalLight(l1,vec3(0.95,0.93,0.89),n,v,nv,roughness,f0,diffuseColor)
               +nzmEvalLight(l2,vec3(0.32,0.36,0.42),n,v,nv,roughness,f0,diffuseColor)
               +nzmEvalLight(l3,vec3(0.28,0.30,0.35),n,v,nv,roughness,f0,diffuseColor);
    float hemi=0.5+0.5*clamp(n.y,-1.0,1.0);
    vec3 envDiffuse=diffuseColor*mix(vec3(0.18,0.19,0.22),vec3(0.36,0.38,0.42),hemi)*ao;
    vec3 refl=reflect(-v,n);
    float rHemi=smoothstep(-0.25,0.65,refl.y);
    float horizonBand=exp(-8.0*refl.y*refl.y)*(1.0-0.6*roughness);
    float sunLobe=pow(max(dot(refl,l1),0.0),mix(18.0,2.0,roughness))*(1.0-0.55*roughness);
    vec3 envRad=mix(vec3(0.22,0.23,0.27),vec3(0.78,0.84,0.94),rHemi)
               +vec3(0.42,0.44,0.48)*horizonBand
               +vec3(0.55,0.52,0.48)*sunLobe;
    float specAO=clamp(pow(nv+ao,exp2(-16.0*roughness-1.0))-1.0+ao,0.0,1.0);
    vec3 envSpec=nzmEnvBrdfApprox(f0,roughness,nv)*envRad*specAO;
    vec3 coat=vec3(0.0);
    if(clearCoat>0.0) {
        float coatF=0.04+0.96*pow(max(1.0-nv,0.0),5.0);
        float coatSun=pow(max(dot(refl,l1),0.0),36.0);
        vec3 coatEnv=mix(vec3(0.25,0.26,0.30),vec3(0.88,0.92,1.0),rHemi)+vec3(0.85,0.82,0.78)*coatSun;
        coat=coatF*coatEnv*clearCoat*specAO;
    }
    return direct*ao+envDiffuse+envSpec+coat;
}
void weapon(out vec3 base, out vec3 emission) {
    base=colorSample(Tex0,sourceUV).rgb;
    vec4 e=colorSample(Tex1,sourceUV);
    emission=e.rgb*NzmParams[0].rgb*NzmParams[0].a*NzmParams[10].z;
    vec2 buv=pan(sourceUV,NzmParams[3],NzmParams[4].xy);
    if (NzmParams[4].z>0.5) {
        vec2 a=NzmParams[10].y>0.5?vec2(restPosition.y,dot(restPosition,NzmParams[11].xyz)):sourceUV;
        a=pan(a,NzmParams[1],NzmParams[2].xy);
        if (NzmParams[10].w>0.5) a+=(dot(texture(Tex3,buv),NzmParams[7])-0.5)*NzmParams[2].zw;
        float mask=clamp(dot(texture(Tex2,a),NzmParams[6]),0.0,1.0);
        mask*=mix(1.0,e.a,NzmParams[10].x);
        vec4 b=NzmParams[9]; float blink=mix(b.x,b.y,0.5+0.5*sin(TAU*(b.z*NzmTime+b.w)));
        // Keep moving light on authored emissive regions instead of flooding the entire receiver.
        emission+=e.rgb*mask*NzmParams[5].rgb*NzmParams[5].a*blink;
    }
    if (NzmParams[4].w>0.5) emission+=e.rgb*colorSample(Tex3,buv).rgb*NzmParams[8].rgb;
}
void bodyLayer(bool second, out vec3 base, out vec3 emission) {
    vec4 c=second?colorSample(Tex1,sourceUV):colorSample(Tex0,sourceUV);
    base=c.rgb;
    vec4 e=second?colorSample(Tex3,sourceUV):colorSample(Tex2,sourceUV);
    vec4 color=second?NzmParams[1]:NzmParams[0];
    float d=second?NzmParams[2].y:NzmParams[2].x;
    emission=mix(e.rgb,vec3(dot(e.rgb,vec3(0.2126,0.7152,0.0722))),d)*color.rgb*color.a;
    vec4 noise=texture(Tex4,pan(sourceUV,NzmParams[3],vec2(0)));
    vec2 distortion=texture(Tex5,sourceUV*NzmParams[5].xy).rg-0.5;
    vec4 gradient=texture(Tex6,pan(sourceUV,NzmParams[4],vec2(0))+distortion*NzmParams[2].w);
    float flow=dot(noise.rg,NzmParams[5].zw);
    float grad=dot(gradient.rgb,NzmParams[6].rgb);
    emission+=e.a*sourceColor.a*NzmParams[2].z*flow*grad*(second?NzmParams[8].rgb:NzmParams[7].rgb);
}
// NzmState.z: 0/1 = discrete pattern; >=2 = transition encoded as 2 + 2*startPattern + switchRatio.
// Port of the source base-pass shader (M_Weapon_Unique_LYXW, Switch Mode 0): rest-space Y/Z normalised by the
// primitive bounds, polar coordinates around the bounds centre (Y x2.5), u = 2*ratio - radius (+ noise) into the
// clamped gradient; its alpha step selects BaseColor #0/#1 and its R/G channels form the edge glow.
void body(out vec3 base, out vec3 emission) {
    float z=NzmState.z;
    if (z<1.5) { bodyLayer(z>0.5,base,emission); return; }
    bool startSecond=z>=3.5;
    float k=clamp(z-(startSecond?4.0:2.0),0.0,1.0);
    vec2 span=max(NzmRestSpan.yz,vec2(1e-3));
    vec2 q=(restPosition.yz-(NzmRestMin.yz+span))/span;            // [-1,0], like (P-max)/(max-min)
    vec2 d=vec2(q.x*2.5+1.25,q.y+0.5);
    float radius=length(d);
    float angle=fract(atan(d.y,d.x)/TAU);
    vec4 n=texture(Tex5,q*NzmParams[5].xy)-0.5;
    float dist=NzmParams[2].w*(startSecond?n.r:n.g);
    vec2 guv=vec2(clamp(2.0*k-radius+dist,0.004,0.996),-angle+dist);
    vec4 g=texture(Tex6,guv);
    float s=g.a>=0.1?1.0:0.0;
    float mask=startSecond?s*g.a:1.0-s*g.a;                             // 1 -> BaseColor #0
    if (mask >= 0.999) {
        bodyLayer(false, base, emission);
    } else if (mask <= 0.001) {
        bodyLayer(true, base, emission);
    } else {
        vec3 b0,e0,b1,e1;
        bodyLayer(false,b0,e0); bodyLayer(true,b1,e1);
        base=mix(b1,b0,mask);
        emission=mix(e1,e0,mask);
    }
    vec3 ringColor=startSecond?NzmParams[11].rgb:NzmParams[10].rgb;     // Gradient R Color #0/#1
    emission+=ringColor*(g.r*NzmParams[6].x+g.g*NzmParams[6].y)*0.3;
}
void glitter(out vec3 base, out vec3 emission) {
    float ratio=clamp(NzmState.y,0.0,1.0);
    vec4 portrait=ratio<=0.001?colorSample(Tex0,sourceUV)
                 :ratio>=0.999?colorSample(Tex1,sourceUV)
                 :mix(colorSample(Tex0,sourceUV),colorSample(Tex1,sourceUV),ratio);
    float portraitAlpha=portrait.a;
    vec4 pivotCfg=NzmParams[10];
    if (pivotCfg.w>0.0) {
        float pivotMask=1.0-smoothstep(pivotCfg.w-0.35,pivotCfg.w+0.35,length(restPosition-pivotCfg.xyz));
        portraitAlpha*=pivotMask;
    }
    base=mix(mix(NzmParams[0].rgb,NzmParams[1].rgb,ratio),portrait.rgb,portraitAlpha);
    vec4 sand=NzmParams[4]; float mask=mix(1.0,1.0-sourceColor.r,sand.w);
    float bgMask=mask*(1.0-portraitAlpha*0.85);
    float stars=texture(Tex2,sourceUV*sand.x+vec2(0,NzmTime*sand.y)).g;
    emission=bgMask*stars*sand.z*0.75*mix(NzmParams[2].rgb,NzmParams[3].rgb,ratio);
    for (int i=0;i<2;i++) {
        vec4 p=NzmParams[5+i]; float angle=NzmTime*p.y*TAU;
        float c=cos(angle),s=sin(angle);
        vec2 v=(sourceUV-0.5)*p.x;
        vec2 u=vec2(v.x*c+v.y*s,-v.x*s+v.y*c)+0.5+vec2(0,NzmTime*p.z);
        vec4 particle=i==0?colorSample(Tex3,u):colorSample(Tex4,u);
        emission+=particle.rgb*particle.a*p.w*sourceColor.a*bgMask*NzmParams[7+i].rgb*NzmParams[9].x*0.35;
    }
    emission+=portrait.rgb*portraitAlpha*min(NzmParams[9].y,0.35)*0.45;
}
void glass(out vec3 base, out vec3 emission, out float alpha) {
    vec3 n=eyeNormal/max(length(eyeNormal),1e-8);
    vec3 v=-eyePosition/max(length(eyePosition),1e-8);
    if (dot(n,v)<0.0) n=-n;
    float facing=clamp(dot(n,v),0.0,1.0);
    float f=pow(1.0-facing,max(NzmParams[2].x+1.0,6.0));
    vec3 l1=normalize(vec3(0.42,0.68,0.60));
    vec3 h=normalize(v+l1);
    float spec=pow(max(dot(n,h),0.0),160.0);
    alpha=clamp(f*0.06+spec*0.22,0.0,0.26);
    vec3 tint=max(NzmParams[0].rgb,vec3(0.95,0.97,1.0));
    base=vec3(0.0);
    emission=tint*(f*0.14+spec*0.95);
}
void main() {
    vec3 dPosX=dFdx(eyePosition), dPosY=dFdy(eyePosition);
    vec2 dUvX=dFdx(sourceUV), dUvY=dFdy(sourceUV);
    // ShaderInstance JSON supports scalar/vector uniforms, not a vec4-array upload.
    NzmParams[0]=NzmP0; NzmParams[1]=NzmP1; NzmParams[2]=NzmP2; NzmParams[3]=NzmP3;
    NzmParams[4]=NzmP4; NzmParams[5]=NzmP5; NzmParams[6]=NzmP6; NzmParams[7]=NzmP7;
    NzmParams[8]=NzmP8; NzmParams[9]=NzmP9; NzmParams[10]=NzmP10; NzmParams[11]=NzmP11;
    vec3 base,emission; float alpha=1.0;
    vec2 normalRG=vec2(0.5); vec3 ramSample=vec3(0.5,1.0,0.0);
    float roughnessScale=1.0; float clearCoat=0.0;
    if (NzmKind==0) {
        weapon(base,emission);
        normalRG=texture(Tex4,sourceUV).rg;
        ramSample=texture(Tex5,sourceUV).rgb;
    } else if (NzmKind==1) {
        body(base,emission);
        normalRG=texture(Tex7,sourceUV).rg;
        ramSample=texture(Tex8,sourceUV).rgb;
        roughnessScale=max(NzmParams[9].x,1.0);
    } else if (NzmKind==2) {
        glitter(base,emission);
        normalRG=texture(Tex6,sourceUV).rg;
        ramSample=texture(Tex5,sourceUV).rgb;
    } else {
        glass(base,emission,alpha);
    }
    // Packed vanilla light/overlay are per-draw uniforms; UV1/UV2 are reserved for source position.
    vec4 overlay=texelFetch(Sampler1,clamp(NzmOverlayUV,ivec2(0),max(textureSize(Sampler1,0)-1,ivec2(0))),0);
    vec3 light=linearRGB(texelFetch(Sampler2,clamp(NzmLightUV/16,ivec2(0),max(textureSize(Sampler2,0)-1,ivec2(0))),0).rgb);
    base=mix(linearRGB(overlay.rgb),base,overlay.a);
    vec3 shaded=base;
    if (NzmKind<2) {
        vec3 n=nzmWeaponNormalAdapter(normalRG,dPosX,dPosY,dUvX,dUvY,1.0);
        shaded=nzmWeaponSurfaceShade(base,n,ramSample,roughnessScale,clearCoat);
    } else if (NzmKind==2) {
        vec3 n=nzmWeaponNormalAdapter(normalRG,dPosX,dPosY,dUvX,dUvY,1.0);
        float nl=max(dot(n,normalize(vec3(0.42,0.68,0.60))),0.0);
        shaded=base*(0.64+0.22*nl);
    }
    vec3 lightMul=NzmKind==2?mix(vec3(0.45),vec3(1.0),light):light;
    vec3 radiance=max(shaded*lightMul+max(emission,vec3(0)),vec3(0));
    if (NzmKind==2) {
        vec3 hi=max(radiance-vec3(0.75),vec3(0.0));
        radiance=min(radiance,vec3(0.75))+hi/(vec3(1.0)+hi*2.0);
    }
    vec3 outRgb=NzmState.w>0.5?radiance:srgbRGB(radiance);
    if (any(isnan(outRgb))||any(isinf(outRgb))) outRgb=vec3(0.0);
    fragColor=vec4(clamp(outRgb,vec3(0.0),vec3(65000.0)),clamp(alpha*NzmState.x,0.0,1.0));
}
