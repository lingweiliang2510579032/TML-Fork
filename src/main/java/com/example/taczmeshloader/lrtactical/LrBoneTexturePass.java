package com.example.taczmeshloader.lrtactical;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.MeshyRenderTypes;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import java.util.*;
/** Completes LR's base pass: PolyMeshModel excludes all per-bone texture overrides. */
public final class LrBoneTexturePass {
    private LrBoneTexturePass() {}
    public static void render(PolyMeshModel model, PoseStack pose, MultiBufferSource.BufferSource buffers,
                              ItemStack stack, String skinKey, int light, int overlay) {
        if (!model.hasBoneOverrides()) return;
        String skin = stack != null && stack.hasTag() ? stack.getTag().getString(skinKey) : "";
        Map<String,Set<String>> groups=new LinkedHashMap<>();
        Map<String,ResourceLocation> textures=new HashMap<>();
        for (var e:model.getBoneTextures(skin).entrySet()) {
            String id=e.getValue(); int colon=id.indexOf(':');
            String ns=colon<0?"minecraft":id.substring(0,colon), path=colon<0?id:id.substring(colon+1);
            if (!path.startsWith("textures/")) path="textures/"+path;
            if (!path.endsWith(".png")) path += ".png";
            ResourceLocation texture=ResourceLocation.tryParse(ns+":"+path);
            if(texture==null) continue;
            // Same distinction as PolyMeshModel: translucent marker belongs to the bone name.
            boolean glow=model.isGlowBone(e.getKey());
            String mode=glow?"glow":e.getKey().toLowerCase(Locale.ROOT).contains("translucent")?"glass":"opaque";
            // Glow values can differ per bone; don't merge distinct source tint/scroll/opacity.
            String key=texture+"|"+mode+(glow?"|"+e.getKey():"");
            groups.computeIfAbsent(key,k->new LinkedHashSet<>()).add(e.getKey());textures.put(key,texture);
        }
        // Opaque first; transparent and emissive overlays follow without writing depth.
        for(String mode:List.of("opaque","glass","glow")) for(var group:groups.entrySet()) {
            String bone=group.getValue().iterator().next();
            boolean glow=model.isGlowBone(bone);
            String actual=glow?"glow":bone.toLowerCase(Locale.ROOT).contains("translucent")?"glass":"opaque";
            if(!actual.equals(mode))continue;
            ResourceLocation texture=textures.get(group.getKey());
            RenderType type;
            float r=1,g=1,b=1,a=1;
            if(glow) {
                float[] scroll=model.getGlowScroll(bone);float t=(float)((System.nanoTime()/1e9)%3600);
                type=MeshyRenderTypes.starflow(texture,scroll==null?0:(t*scroll[0])%1,scroll==null?0:(t*scroll[1])%1);
                float[] tint=model.getGlowTint(bone,skin); if(tint!=null){r=tint[0];g=tint[1];b=tint[2];}
                a=model.getGlowAlpha(bone);
            } else type=actual.equals("glass")?MeshyRenderTypes.translucentGlass(texture):RenderType.entityCutoutNoCull(texture);
            model.renderBonesSubset(pose,buffers,type,group.getValue(),glow?15728880:light,overlay,r,g,b,a);
            if(!com.example.taczmeshloader.render.MeshyBuffers.endOculusBatch(buffers)) buffers.endBatch(type);
        }
    }
}
