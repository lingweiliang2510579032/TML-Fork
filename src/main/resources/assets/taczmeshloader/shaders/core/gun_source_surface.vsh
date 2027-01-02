#version 150
in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
out vec4 sourceColor;
out vec2 localUV;
out vec3 viewPosition;
out vec3 viewNormal;
flat out float age;
flat out float particleSeed;
flat out int heldSource;
flat out ivec2 atlas;
flat out int frameIndex;
flat out float frameMix;
out vec3 sourceMaterialViewNormal;

uniform vec4 UvScaleOffset;
uniform float DepthBias;
uniform sampler2D Sampler6;
out vec3 surfaceMcIrradiance;
void main(){vec4 p=ModelViewMat*vec4(Position,1);viewPosition=p.xyz;viewNormal=mat3(ModelViewMat)*Normal;sourceMaterialViewNormal=transpose(inverse(mat3(ModelViewMat)))*Normal;vec4 clip=ProjMat*p;clip.z-=DepthBias*clip.w;gl_Position=clip;
vec3 mcLight=texelFetch(Sampler6,clamp(UV2/16,ivec2(0),ivec2(15)),0).rgb;
surfaceMcIrradiance=mix(mcLight/12.92,pow((mcLight+0.055)/1.055,vec3(2.4)),step(vec3(0.04045),mcLight));
localUV=UV0*UvScaleOffset.xy+UvScaleOffset.zw;sourceColor=vec4(1);age=0;particleSeed=0;heldSource=1;atlas=ivec2(0);frameIndex=0;frameMix=0;}
