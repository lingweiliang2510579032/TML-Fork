#version 150
#extension GL_ARB_gpu_shader5 : require
// MI_EFX_Line_PYZ_01 translucent material shader (Line014897Core exact arithmetic).
uniform sampler2D Sampler0; // DissolveTex (T_EFX_glow_006)
uniform sampler2D Sampler1; // BaseTex (T_EFX_Color_PYZ_01)
uniform sampler2D Sampler2; // AlphaMask_B (T_EFX_Mask_henggang012)
uniform sampler2D Sampler3; // AlphaMask _A (T_Default_White_SRGB)
in vec4 sourceColor;
in vec2 texCoord;
flat in float meshAge;
out vec4 fragColor;

float Line014897Mad(float a, float b, float c) { return fma(a, b, c); }
vec2 Line014897Mad(vec2 a, vec2 b, vec2 c) { return fma(a, b, c); }
vec3 Line014897Mad(vec3 a, vec3 b, vec3 c) { return fma(a, b, c); }
vec4 Line014897Mad(vec4 a, vec4 b, vec4 c) { return fma(a, b, c); }

void Line014897Core(
    vec4 cb3[47], vec2 v2_xy, vec4 v3, vec4 v4,
    float cb0_62_w, float cb0_63_w, float cb0_67_z,
    sampler2D t2_s1, sampler2D t3_s2, sampler2D t4_s3, sampler2D t5_s4,
    out vec3 coreRgb, out float coreAlpha)
{
    precise vec4 r1, r2, r3, r4, r5, r6, r7;
    // ASM 061: add r1.xy, v2.xyxx, l(-0.500000, -0.500000, 0.000000, 0.000000)
    r1.xy = v2_xy.xy + vec2(-0.500000, -0.500000);
    // ASM 062: add r1.zw, v2.xxxy, cb3[27].xxxy
    r1.zw = v2_xy.xy + cb3[27].xy;
    // ASM 063: mul r1.zw, r1.zzzw, cb3[27].zzzw
    r1.zw = r1.zw * cb3[27].zw;
    // ASM 064: mul r2.x, cb0[63].w, l(0.010000)
    r2.x = cb0_63_w * 0.010000;
    // ASM 065: ge r2.y, r2.x, -r2.x
    bool cmp065 = (r2.x >= (-r2.x));
    // ASM 066: frc r2.x, |r2.x|
    r2.x = fract(abs(r2.x));
    // ASM 067: movc r2.x, r2.y, r2.x, -r2.x
    r2.x = (cmp065 ? r2.x : (-r2.x));
    // ASM 068: mul r2.x, r2.x, l(100.000000)
    r2.x = r2.x * 100.000000;
    // ASM 069: mad r1.zw, r2.xxxx, cb3[28].xxxy, r1.zzzw
    r1.zw = Line014897Mad(r2.xx, cb3[28].xy, r1.zw);
    // ASM 070: sample_b_indexable(texture2d)(float,float,float,float) r2.xyzw, r1.zwzz, t2.xyzw, s1, cb0[67].z
    r2.xyzw = texture(t2_s1, r1.zw, cb0_67_z);
    // ASM 071: dp4 r1.z, r2.xyzw, cb3[1].xyzw
    r1.z = dot(r2.xyzw, cb3[1].xyzw);
    // ASM 072: mad r1.w, v4.y, cb3[29].x, cb3[29].y
    r1.w = Line014897Mad(v4.y, cb3[29].x, cb3[29].y);
    // ASM 073: add r2.x, -cb3[28].w, l(-1.000000)
    r2.x = (-cb3[28].w) + -1.000000;
    // ASM 074: mad r1.w, r1.w, r2.x, cb3[28].w
    r1.w = Line014897Mad(r1.w, r2.x, cb3[28].w);
    // ASM 075: mad r1.z, r1.z, cb3[28].w, -r1.w
    r1.z = Line014897Mad(r1.z, cb3[28].w, (-r1.w));
    // ASM 076: mov_sat r1.w, r1.z
    r1.w = clamp(r1.z, 0.0, 1.0);
    // ASM 077: add_sat r2.x, r1.z, cb3[29].w
    r2.x = clamp(r1.z + cb3[29].w, 0.0, 1.0);
    // ASM 078: add r2.x, r1.w, -r2.x
    r2.x = r1.w + (-r2.x);
    // ASM 079: frc r2.y, r1.w
    r2.y = fract(r1.w);
    // ASM 080: add r1.z, r1.z, l(-1.000000)
    r1.z = r1.z + -1.000000;
    // ASM 081: min r1.z, |r1.z|, l(1.000000)
    r1.z = min(abs(r1.z), 1.000000);
    // ASM 082: add r1.z, -r1.z, l(1.000000)
    r1.z = (-r1.z) + 1.000000;
    // ASM 083: add r1.z, -r2.y, r1.z
    r1.z = (-r2.y) + r1.z;
    // ASM 084: mad r1.z, cb3[30].x, r1.z, r2.y
    r1.z = Line014897Mad(cb3[30].x, r1.z, r2.y);
    // ASM 085: mul r2.yzw, r1.zzzz, cb3[5].xxyz
    r2.yzw = r1.zzz * cb3[5].xyz;
    // ASM 086: mad r2.xyz, r2.xxxx, cb3[3].xyzx, r2.yzwy
    r2.xyz = Line014897Mad(r2.xxx, cb3[3].xyz, r2.yzw);
    // ASM 087: mul r1.z, cb3[30].z, l(6.283178)
    r1.z = cb3[30].z * 6.283178;
    // ASM 088: sincos r3.x, r4.x, r1.z
    r3.x = sin(r1.z);
    r4.x = cos(r1.z);
    // ASM 089: mov r5.x, -r3.x
    r5.x = (-r3.x);
    // ASM 090: mov r5.y, r4.x
    r5.y = r4.x;
    // ASM 091: dp2 r1.z, r5.yxyy, r1.xyxx
    r1.z = dot(r5.yx, r1.xy);
    // ASM 092: mov r5.z, r3.x
    r5.z = r3.x;
    // ASM 093: dp2 r2.w, r5.zyzz, r1.xyxx
    r2.w = dot(r5.zy, r1.xy);
    // ASM 094: add r3.x, r1.z, cb3[30].w
    r3.x = r1.z + cb3[30].w;
    // ASM 095: add r3.y, r2.w, cb3[31].x
    r3.y = r2.w + cb3[31].x;
    // ASM 096: add r3.xy, r3.xyxx, l(0.500000, 0.500000, 0.000000, 0.000000)
    r3.xy = r3.xy + vec2(0.500000, 0.500000);
    // ASM 097: mul r1.z, cb0[62].w, l(0.010000)
    r1.z = cb0_62_w * 0.010000;
    // ASM 098: ge r2.w, r1.z, -r1.z
    bool cmp098 = (r1.z >= (-r1.z));
    // ASM 099: frc r1.z, |r1.z|
    r1.z = fract(abs(r1.z));
    // ASM 100: movc r1.z, r2.w, r1.z, -r1.z
    r1.z = (cmp098 ? r1.z : (-r1.z));
    // ASM 101: mul r2.w, r1.z, l(100.000000)
    r2.w = r1.z * 100.000000;
    // ASM 102: mad r3.zw, -r1.zzzz, l(0.000000, 0.000000, 100.000000, 100.000000), v4.zzzw
    r3.zw = Line014897Mad((-r1.zz), vec2(100.000000, 100.000000), v4.zw);
    // ASM 103: mad r1.z, cb3[32].y, r3.z, r2.w
    r1.z = Line014897Mad(cb3[32].y, r3.z, r2.w);
    // ASM 104: mul r1.z, r1.z, cb3[32].z
    r1.z = r1.z * cb3[32].z;
    // ASM 105: mul r4.x, r1.z, cb3[32].w
    r4.x = r1.z * cb3[32].w;
    // ASM 106: mul r4.y, r1.z, cb3[33].x
    r4.y = r1.z * cb3[33].x;
    // ASM 107: mad r3.xy, r3.xyxx, cb3[31].yzyy, r4.xyxx
    r3.xy = Line014897Mad(r3.xy, cb3[31].yz, r4.xy);
    // ASM 108: sample_b_indexable(texture2d)(float,float,float,float) r4.xyzw, r3.xyxx, t3.xyzw, s2, cb0[67].z
    r4.xyzw = texture(t3_s2, r3.xy, cb0_67_z);
    // ASM 109: dp4 r1.z, r4.xyzw, cb3[9].xyzw
    r1.z = dot(r4.xyzw, cb3[9].xyzw);
    // ASM 110: ge r3.x, cb3[33].z, l(0.500000)
    bool cmp110 = (cb3[33].z >= 0.500000);
    // ASM 111: movc r4.xyzw, r3.xxxx, r4.xyzw, r1.zzzz
    r4.xyzw = mix(r1.zzzz, r4.xyzw, bvec4(cmp110, cmp110, cmp110, cmp110));
    // ASM 112: max r5.xyzw, r4.xyzw, l(0.000000, 0.000000, 0.000000, 0.000000)
    r5.xyzw = max(r4.xyzw, vec4(0.000000, 0.000000, 0.000000, 0.000000));
    // ASM 113: log r5.xyzw, r5.xyzw
    r5.xyzw = log2(r5.xyzw);
    // ASM 114: mul r5.xyzw, r5.xyzw, cb3[33].wwww
    r5.xyzw = r5.xyzw * cb3[33].wwww;
    // ASM 115: exp r5.xyzw, r5.xyzw
    r5.xyzw = exp2(r5.xyzw);
    // ASM 116: mul r5.xyzw, r5.xyzw, cb3[34].xxxx
    r5.xyzw = r5.xyzw * cb3[34].xxxx;
    // ASM 117: mad r4.xyzw, r4.xyzw, cb3[34].yyyy, -r5.xyzw
    r4.xyzw = Line014897Mad(r4.xyzw, cb3[34].yyyy, (-r5.xyzw));
    // ASM 118: mad r4.xyzw, cb3[34].zzzz, r4.xyzw, r5.xyzw
    r4.xyzw = Line014897Mad(cb3[34].zzzz, r4.xyzw, r5.xyzw);
    // ASM 119: mul r3.xyz, r4.xyzx, cb3[11].xyzx
    r3.xyz = r4.xyz * cb3[11].xyz;
    // ASM 120: mad_sat r1.z, cb3[11].w, r4.w, cb3[34].w
    r1.z = clamp(Line014897Mad(cb3[11].w, r4.w, cb3[34].w), 0.0, 1.0);
    // ASM 121: add r5.xy, v2.xyxx, cb3[35].yyyy
    r5.xy = v2_xy.xy + cb3[35].yy;
    // ASM 122: add r5.xy, r5.xyxx, cb3[13].xyxx
    r5.xy = r5.xy + cb3[13].xy;
    // ASM 123: mul r5.xy, r5.xyxx, cb3[36].xyxx
    r5.xy = r5.xy * cb3[36].xy;
    // ASM 124: mad r2.w, cb3[36].z, r3.w, r2.w
    r2.w = Line014897Mad(cb3[36].z, r3.w, r2.w);
    // ASM 125: mul r3.w, r2.w, cb3[36].w
    r3.w = r2.w * cb3[36].w;
    // ASM 126: mad r5.xy, r3.wwww, cb3[37].xyxx, r5.xyxx
    r5.xy = Line014897Mad(r3.ww, cb3[37].xy, r5.xy);
    // ASM 127: round_pi r5.zw, r5.xxxy
    r5.zw = ceil(r5.xy);
    // ASM 128: eq r5.zw, r5.zzzw, l(0.000000, 0.000000, 1.000000, 1.000000)
    bvec2 cmp128 = equal(r5.zw, vec2(1.000000, 1.000000));
    // ASM 129: movc r5.zw, r5.zzzw, l(0,0,0,0), cb3[38].xxxy
    r5.zw = mix(cb3[38].xy, vec2(0.0, 0.0), bvec2(cmp128.x, cmp128.y));
    // ASM 130: max r3.w, r5.w, r5.z
    r3.w = max(r5.w, r5.z);
    // ASM 131: add r3.w, -r3.w, l(1.000000)
    r3.w = (-r3.w) + 1.000000;
    // ASM 132: sample_b_indexable(texture2d)(float,float,float,float) r5.xyzw, r5.xyxx, t4.xyzw, s3, cb0[67].z
    r5.xyzw = texture(t4_s3, r5.xy, cb0_67_z);
    // ASM 133: mul r5.xyzw, r3.wwww, r5.xyzw
    r5.xyzw = r3.wwww * r5.xyzw;
    // ASM 134: dp4 r3.w, r5.xyzw, cb3[15].xyzw
    r3.w = dot(r5.xyzw, cb3[15].xyzw);
    // ASM 135: max r4.w, r3.w, l(0.000000)
    r4.w = max(r3.w, 0.000000);
    // ASM 136: log r4.w, r4.w
    r4.w = log2(r4.w);
    // ASM 137: mul r4.w, r4.w, cb3[38].z
    r4.w = r4.w * cb3[38].z;
    // ASM 138: exp r4.w, r4.w
    r4.w = exp2(r4.w);
    // ASM 139: mul r4.w, r4.w, cb3[38].w
    r4.w = r4.w * cb3[38].w;
    // ASM 140: mad r3.w, r3.w, cb3[39].x, -r4.w
    r3.w = Line014897Mad(r3.w, cb3[39].x, (-r4.w));
    // ASM 141: mad r3.w, cb3[39].y, r3.w, r4.w
    r3.w = Line014897Mad(cb3[39].y, r3.w, r4.w);
    // ASM 142: mul r4.w, cb3[39].z, l(6.283178)
    r4.w = cb3[39].z * 6.283178;
    // ASM 143: sincos r5.x, r6.x, r4.w
    r5.x = sin(r4.w);
    r6.x = cos(r4.w);
    // ASM 144: mov r7.x, -r5.x
    r7.x = (-r5.x);
    // ASM 145: mov r7.y, r6.x
    r7.y = r6.x;
    // ASM 146: dp2 r4.w, r7.yxyy, r1.xyxx
    r4.w = dot(r7.yx, r1.xy);
    // ASM 147: mov r7.z, r5.x
    r7.z = r5.x;
    // ASM 148: dp2 r1.x, r7.zyzz, r1.xyxx
    r1.x = dot(r7.zy, r1.xy);
    // ASM 149: add r5.x, r4.w, cb3[39].w
    r5.x = r4.w + cb3[39].w;
    // ASM 150: add r5.y, r1.x, cb3[40].x
    r5.y = r1.x + cb3[40].x;
    // ASM 151: add r1.xy, r5.xyxx, l(0.500000, 0.500000, 0.000000, 0.000000)
    r1.xy = r5.xy + vec2(0.500000, 0.500000);
    // ASM 152: mul r1.xy, r1.xyxx, cb3[40].yzyy
    r1.xy = r1.xy * cb3[40].yz;
    // ASM 153: mul r2.w, r2.w, cb3[40].w
    r2.w = r2.w * cb3[40].w;
    // ASM 154: mad r1.xy, r2.wwww, cb3[41].xyxx, r1.xyxx
    r1.xy = Line014897Mad(r2.ww, cb3[41].xy, r1.xy);
    // ASM 155: round_pi r5.xy, r1.xyxx
    r5.xy = ceil(r1.xy);
    // ASM 156: eq r5.xy, r5.xyxx, l(1.000000, 1.000000, 0.000000, 0.000000)
    bvec2 cmp156 = equal(r5.xy, vec2(1.000000, 1.000000));
    // ASM 157: movc r5.xy, r5.xyxx, l(0,0,0,0), cb3[42].zwzz
    r5.xy = mix(cb3[42].zw, vec2(0.0, 0.0), bvec2(cmp156.x, cmp156.y));
    // ASM 158: max r2.w, r5.y, r5.x
    r2.w = max(r5.y, r5.x);
    // ASM 159: add r2.w, -r2.w, l(1.000000)
    r2.w = (-r2.w) + 1.000000;
    // ASM 160: sample_b_indexable(texture2d)(float,float,float,float) r5.xyzw, r1.xyxx, t5.xyzw, s4, cb0[67].z
    r5.xyzw = texture(t5_s4, r1.xy, cb0_67_z);
    // ASM 161: mul r5.xyzw, r2.wwww, r5.xyzw
    r5.xyzw = r2.wwww * r5.xyzw;
    // ASM 162: dp4 r1.x, r5.xyzw, cb3[19].xyzw
    r1.x = dot(r5.xyzw, cb3[19].xyzw);
    // ASM 163: max r1.y, r1.x, l(0.000000)
    r1.y = max(r1.x, 0.000000);
    // ASM 164: log r1.y, r1.y
    r1.y = log2(r1.y);
    // ASM 165: mul r1.y, r1.y, cb3[43].x
    r1.y = r1.y * cb3[43].x;
    // ASM 166: exp r1.y, r1.y
    r1.y = exp2(r1.y);
    // ASM 167: mul r1.y, r1.y, cb3[43].y
    r1.y = r1.y * cb3[43].y;
    // ASM 168: mad r1.x, r1.x, cb3[43].z, -r1.y
    r1.x = Line014897Mad(r1.x, cb3[43].z, (-r1.y));
    // ASM 169: mad r1.x, cb3[43].w, r1.x, r1.y
    r1.x = Line014897Mad(cb3[43].w, r1.x, r1.y);
    // ASM 170: lt r1.y, l(0.500000), cb3[44].x
    bool cmp170 = (0.500000 < cb3[44].x);
    // ASM 171: mul r2.w, r1.x, r3.w
    r2.w = r1.x * r3.w;
    // ASM 172: add r1.x, r1.x, r3.w
    r1.x = r1.x + r3.w;
    // ASM 173: movc r1.x, r1.y, r2.w, r1.x
    r1.x = (cmp170 ? r2.w : r1.x);
    // ASM 174: mul r1.x, r1.x, r1.z
    r1.x = r1.x * r1.z;
    // ASM 175: dp3 r1.y, r3.xyzx, l(0.300000, 0.590000, 0.110000, 0.000000)
    r1.y = dot(r3.xyz, vec3(0.300000, 0.590000, 0.110000));
    // ASM 176: mad r4.xyz, -cb3[11].xyzx, r4.xyzx, r1.yyyy
    r4.xyz = Line014897Mad((-cb3[11].xyz), r4.xyz, r1.yyy);
    // ASM 177: mad r3.xyz, cb3[44].yyyy, r4.xyzx, r3.xyzx
    r3.xyz = Line014897Mad(cb3[44].yyy, r4.xyz, r3.xyz);
    // ASM 178: add r4.xyzw, v3.xyzw, cb3[23].xyzw
    r4.xyzw = v3.xyzw + cb3[23].xyzw;
    // ASM 179: mul r1.x, r1.x, r4.w
    r1.x = r1.x * r4.w;
    // ASM 180: mad r2.xyz, r3.xyzx, r4.xyzx, r2.xyzx
    r2.xyz = Line014897Mad(r3.xyz, r4.xyz, r2.xyz);
    // ASM 181: mul r1.x, r1.x, r1.w
    r1.x = r1.x * r1.w;
    coreRgb = r2.xyz;
    coreAlpha = r1.x;
}

const vec4 MATERIAL[47] = vec4[47](
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(1.0, 0.0, 0.0, 0.0),
    vec4(0.0, 0.0, 0.0, 1.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(0.0, 0.0, 0.0, 1.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(1.0, 1.0, 1.0, 1.0),
    vec4(1.0, 1.0, 1.0, 0.0),
    vec4(0.0, -0.20000000298023224, 0.0, 0.0),
    vec4(1.0, 0.0, 0.0, 0.0),
    vec4(1.2999999523162842, 5.0, 1.0, 0.0),
    vec4(1.0, 1.0, 1.0, 1.0),
    vec4(0.0, 0.5, -0.25, 0.0),
    vec4(0.0, 0.5, 0.5, 0.5),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(1.0, 0.0, 0.0, 0.0),
    vec4(4.0, 1.0, 1.0, 0.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(1.0, 0.0, 0.0, 0.0),
    vec4(1.0, 1.0, 1.0, 0.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(1.0, -0.0, -0.0, -0.0),
    vec4(0.0, 1.0, 1.0, 1.0),
    vec4(0.0, -0.32381001114845276, 3.0, 1.0),
    vec4(-1.2000000476837158, 0.0, 0.0, 3.0),
    vec4(0.10000000149011612, 0.6000000238418579, 0.0, 0.0),
    vec4(0.0, 1.0, 0.25, 0.0),
    vec4(-0.20000000298023224, 1.0, 1.0, 0.0),
    vec4(1.0, 0.0, 1.0, 0.0),
    vec4(0.0, 1.0, 1.0, 1.2999999523162842),
    vec4(5.0, 1.0, 0.0, 0.0),
    vec4(0.0, 0.0, 0.5, 0.0),
    vec4(1.0, 0.30000001192092896, 0.0, 1.0),
    vec4(-0.25, 0.0, 0.0, 0.0),
    vec4(0.0, 0.0, 4.0, 1.0),
    vec4(1.0, 0.0, 0.0, 0.0),
    vec4(0.0, 1.0, 1.0, 1.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(1.0, 1.0, 1.0, 0.0),
    vec4(1.0, 0.0, 0.0, 0.0),
    vec4(0.0, 0.0, 0.0, 0.0),
    vec4(-0.0, 1.0, 0.0, 0.0)
);

void main() {
    vec4 material[47] = MATERIAL;
    vec3 rgb;
    float alpha;
    Line014897Core(material, texCoord, sourceColor, vec4(0.0, 1.0, 1.0, 1.0),
                   meshAge, meshAge, 0.0,
                   Sampler0, Sampler1, Sampler2, Sampler3,
                   rgb, alpha);
    fragColor = vec4(clamp(rgb, vec3(0.0), vec3(1.0)), clamp(alpha, 0.0, 1.0));
}
