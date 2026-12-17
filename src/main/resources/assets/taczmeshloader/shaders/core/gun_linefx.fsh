#version 150
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
uniform float FxTime;
in vec2 localUV;
out vec4 fragColor;
vec2 fxRadialBoostRotateUV(vec2 uv, vec2 center, float angle) {
    vec2 p = uv-center; float c=cos(angle), s=sin(angle);
    return vec2(c*p.x-s*p.y, s*p.x+c*p.y)+center;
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
void main() {
    vec4 n1 = vec4(0.0,0.0929143428802,1.0,1.0); // d5e8d993048b59248267766c164a16ab:2785 MaterialExpressionVectorParameter constant-folded from original parameters
    vec4 n2 = knifeSample(Sampler0,localUV,true,ivec2(2,0)); // d5e8d993048b59248267766c164a16ab:2743 TextureSampleParameter2D
    vec3 n3 = ((n1).rgb*vec3((n2).b)); // d5e8d993048b59248267766c164a16ab:2522 Multiply
    float n4 = 0.0; // d5e8d993048b59248267766c164a16ab:2255 MaterialExpressionAdd constant-folded from original parameters
    vec3 n5 = (n3+vec3(n4)); // d5e8d993048b59248267766c164a16ab:2253 Add
    float n6 = 50.0; // d5e8d993048b59248267766c164a16ab:2651 MaterialExpressionScalarParameter constant-folded from original parameters
    vec3 n7 = (n5*vec3(n6)); // d5e8d993048b59248267766c164a16ab:2531 Multiply
    float n8 = 1.0; // d5e8d993048b59248267766c164a16ab:2449 MaterialExpressionIf constant-folded from original parameters
    vec3 n9 = (n7*vec3(n8)); // d5e8d993048b59248267766c164a16ab:2485 Multiply
    vec3 n10 = n9; // d5e8d993048b59248267766c164a16ab:2684 StaticSwitchParameter
    vec3 n11 = n10; // d5e8d993048b59248267766c164a16ab:2686 StaticSwitchParameter
    float n12 = 0.0; // d5e8d993048b59248267766c164a16ab:2250 MaterialExpressionAdd constant-folded from original parameters
    vec3 n13 = (n11+vec3(n12)); // d5e8d993048b59248267766c164a16ab:2279 Add
    float n14 = 0.0; // d5e8d993048b59248267766c164a16ab:2692 MaterialExpressionStaticSwitchParameter constant-folded from original parameters
    vec3 n15 = (n13+vec3(n14)); // d5e8d993048b59248267766c164a16ab:2259 Add
    vec3 n16 = vec3(0.0,0.0,0.0); // d5e8d993048b59248267766c164a16ab:2468 MaterialExpressionMaterialFunctionCall constant-folded from original parameters
    vec3 n17 = (n15+n16); // d5e8d993048b59248267766c164a16ab:2258 Add
    float n18 = 0.0; // d5e8d993048b59248267766c164a16ab:2455 MaterialExpressionLinearInterpolate constant-folded from original parameters
    vec3 n19 = (n17+vec3(n18)); // d5e8d993048b59248267766c164a16ab:2254 Add
    vec3 n20 = n19; // d5e8d993048b59248267766c164a16ab:2700 StaticSwitchParameter
    vec2 n21 = localUV*vec2(10.0,10.0); // d5e8d993048b59248267766c164a16ab:2706 TextureCoordinate
    vec2 n22 = (n21+FxTime*vec2(0.0,0.0)); // d5e8d993048b59248267766c164a16ab:2591 Panner
    float n23 = (n22).r; // d5e8d993048b59248267766c164a16ab:2338 ComponentMask
    float n24 = 30.0; // d5e8d993048b59248267766c164a16ab:2656 MaterialExpressionScalarParameter constant-folded from original parameters
    float n25 = (n23*n24); // d5e8d993048b59248267766c164a16ab:2537 Multiply
    float n26 = sin(n25*6.28318530718); // d5e8d993048b59248267766c164a16ab:2675 Sine
    float n27 = (n26*n26); // d5e8d993048b59248267766c164a16ab:2528 Multiply
    float n28 = (n22).g; // d5e8d993048b59248267766c164a16ab:2339 ComponentMask
    float n29 = (n28*n24); // d5e8d993048b59248267766c164a16ab:2547 Multiply
    float n30 = sin(n29*6.28318530718); // d5e8d993048b59248267766c164a16ab:2676 Sine
    float n31 = (n30*n30); // d5e8d993048b59248267766c164a16ab:2548 Multiply
    float n32 = (n27*n31); // d5e8d993048b59248267766c164a16ab:2542 Multiply
    float n33 = 5.0; // d5e8d993048b59248267766c164a16ab:2389 MaterialExpressionConstant constant-folded from original parameters
    float n34 = (n32*n33); // d5e8d993048b59248267766c164a16ab:2545 Multiply
    float n35 = floor(n34); // d5e8d993048b59248267766c164a16ab:2446 Floor
    vec4 n36 = vec4(0.0,0.0649999976158,5.0,1.0); // d5e8d993048b59248267766c164a16ab:2779 MaterialExpressionVectorParameter constant-folded from original parameters
    vec3 n37 = (vec3(n35)*(n36).rgb); // d5e8d993048b59248267766c164a16ab:2546 Multiply
    vec2 n38 = localUV*vec2(1.0,6.0); // d5e8d993048b59248267766c164a16ab:2707 TextureCoordinate
    float n39 = 1.0; // d5e8d993048b59248267766c164a16ab:2660 MaterialExpressionScalarParameter constant-folded from original parameters
    float n40 = FxTime; // d5e8d993048b59248267766c164a16ab:2765 Time
    float n41 = (n39*n40); // d5e8d993048b59248267766c164a16ab:2559 Multiply
    vec2 n42 = (n38+n41*vec2(0.0,0.600000023842)); // d5e8d993048b59248267766c164a16ab:2592 Panner
    float n43 = (n42).r; // d5e8d993048b59248267766c164a16ab:2340 ComponentMask
    float n44 = (n42).g; // d5e8d993048b59248267766c164a16ab:2341 ComponentMask
    vec2 n45 = vec2(n43,n44); // d5e8d993048b59248267766c164a16ab:2284 AppendVector
    vec4 n46 = knifeSample(Sampler1,n45,true,ivec2(1,0)); // d5e8d993048b59248267766c164a16ab:2732 TextureSample
    float n47 = 1.20000004768; // d5e8d993048b59248267766c164a16ab:2394 MaterialExpressionConstant constant-folded from original parameters
    float n48 = pow(max((n46).r,0.0),n47); // d5e8d993048b59248267766c164a16ab:2597 Power
    float n49 = 2.0; // d5e8d993048b59248267766c164a16ab:2390 MaterialExpressionConstant constant-folded from original parameters
    float n50 = (n48*n49); // d5e8d993048b59248267766c164a16ab:2554 Multiply
    float n51 = 5.0; // d5e8d993048b59248267766c164a16ab:2396 MaterialExpressionConstant constant-folded from original parameters
    float n52 = pow(max((n46).r,0.0),n51); // d5e8d993048b59248267766c164a16ab:2598 Power
    float n53 = 30.0; // d5e8d993048b59248267766c164a16ab:2395 MaterialExpressionConstant constant-folded from original parameters
    float n54 = (n52*n53); // d5e8d993048b59248267766c164a16ab:2558 Multiply
    float n55 = (n50+n54); // d5e8d993048b59248267766c164a16ab:2263 Add
    float n56 = 0.0; // d5e8d993048b59248267766c164a16ab:2391 MaterialExpressionConstant constant-folded from original parameters
    float n57 = (n55+n56); // d5e8d993048b59248267766c164a16ab:2264 Add
    float n58 = 2.0; // d5e8d993048b59248267766c164a16ab:2393 MaterialExpressionConstant constant-folded from original parameters
    float n59 = (n57*n58); // d5e8d993048b59248267766c164a16ab:2555 Multiply
    vec4 n60 = vec4(0.25,1.0,12.5,1.0); // d5e8d993048b59248267766c164a16ab:2780 MaterialExpressionVectorParameter constant-folded from original parameters
    vec3 n61 = (vec3(n59)*(n60).rgb); // d5e8d993048b59248267766c164a16ab:2556 Multiply
    vec3 n62 = (n37*n61); // d5e8d993048b59248267766c164a16ab:2552 Multiply
    float n63 = 1.0; // d5e8d993048b59248267766c164a16ab:2659 MaterialExpressionScalarParameter constant-folded from original parameters
    vec3 n64 = (n62*vec3(n63)); // d5e8d993048b59248267766c164a16ab:2553 Multiply
    vec4 n65 = knifeSample(Sampler2,localUV,true,ivec2(2,1)); // d5e8d993048b59248267766c164a16ab:2733 TextureSample
    vec3 n66 = (n64*vec3((n65).g)); // d5e8d993048b59248267766c164a16ab:2557 Multiply
    vec4 n67 = knifeSample(Sampler2,localUV,true,ivec2(2,1)); // d5e8d993048b59248267766c164a16ab:2733 TextureSample
    vec2 n68 = localUV*vec2(6.0,1.0); // d5e8d993048b59248267766c164a16ab:2709 TextureCoordinate
    float n69 = 1.0; // d5e8d993048b59248267766c164a16ab:2661 MaterialExpressionScalarParameter constant-folded from original parameters
    float n70 = FxTime; // d5e8d993048b59248267766c164a16ab:2766 Time
    float n71 = (n69*n70); // d5e8d993048b59248267766c164a16ab:2566 Multiply
    vec2 n72 = (n68+n71*vec2(0.600000023842,0.0)); // d5e8d993048b59248267766c164a16ab:2588 Panner
    float n73 = (n72).r; // d5e8d993048b59248267766c164a16ab:2342 ComponentMask
    float n74 = (n72).g; // d5e8d993048b59248267766c164a16ab:2343 ComponentMask
    vec2 n75 = vec2(n73,n74); // d5e8d993048b59248267766c164a16ab:2285 AppendVector
    float n76 = 1.57000005245; // d5e8d993048b59248267766c164a16ab:2405 MaterialExpressionConstant constant-folded from original parameters
    vec2 n77 = fxRadialBoostRotateUV(n75,vec2(0.5,0.5),n76*1.0); // d5e8d993048b59248267766c164a16ab:2611 Rotator
    vec4 n78 = knifeSample(Sampler1,n77,true,ivec2(1,0)); // d5e8d993048b59248267766c164a16ab:2726 TextureSample
    float n79 = 1.20000004768; // d5e8d993048b59248267766c164a16ab:2402 MaterialExpressionConstant constant-folded from original parameters
    float n80 = pow(max((n78).r,0.0),n79); // d5e8d993048b59248267766c164a16ab:2599 Power
    float n81 = 2.0; // d5e8d993048b59248267766c164a16ab:2399 MaterialExpressionConstant constant-folded from original parameters
    float n82 = (n80*n81); // d5e8d993048b59248267766c164a16ab:2562 Multiply
    float n83 = 5.0; // d5e8d993048b59248267766c164a16ab:2404 MaterialExpressionConstant constant-folded from original parameters
    float n84 = pow(max((n78).r,0.0),n83); // d5e8d993048b59248267766c164a16ab:2600 Power
    float n85 = 30.0; // d5e8d993048b59248267766c164a16ab:2403 MaterialExpressionConstant constant-folded from original parameters
    float n86 = (n84*n85); // d5e8d993048b59248267766c164a16ab:2565 Multiply
    float n87 = (n82+n86); // d5e8d993048b59248267766c164a16ab:2270 Add
    float n88 = 0.0; // d5e8d993048b59248267766c164a16ab:2400 MaterialExpressionConstant constant-folded from original parameters
    float n89 = (n87+n88); // d5e8d993048b59248267766c164a16ab:2271 Add
    float n90 = 2.0; // d5e8d993048b59248267766c164a16ab:2401 MaterialExpressionConstant constant-folded from original parameters
    float n91 = (n89*n90); // d5e8d993048b59248267766c164a16ab:2563 Multiply
    vec4 n92 = vec4(0.25,1.0,12.5,1.0); // d5e8d993048b59248267766c164a16ab:2782 MaterialExpressionVectorParameter constant-folded from original parameters
    vec3 n93 = (vec3(n91)*(n92).rgb); // d5e8d993048b59248267766c164a16ab:2564 Multiply
    vec3 n94 = (n37*n93); // d5e8d993048b59248267766c164a16ab:2487 Multiply
    vec3 n95 = (vec3((n67).r)*n94); // d5e8d993048b59248267766c164a16ab:2488 Multiply
    vec3 n96 = (n66+n95); // d5e8d993048b59248267766c164a16ab:2272 Add
    vec3 n97 = n96; // d5e8d993048b59248267766c164a16ab:2693 StaticSwitchParameter
    vec3 n98 = (n20+n97); // d5e8d993048b59248267766c164a16ab:2273 Add
    vec3 hdr=max(n98,vec3(0.0));
    if(max(hdr.r,max(hdr.g,hdr.b))<0.00001) discard;
    // Shared-runtime adapter: preserve source hue in an LDR additive target.
    vec3 mapped=hdr/(1.0+max(hdr.r,max(hdr.g,hdr.b)));
    fragColor=vec4(mix(mapped*12.92,1.055*pow(mapped,vec3(1.0/2.4))-0.055,step(vec3(0.0031308),mapped)),1.0);
}
