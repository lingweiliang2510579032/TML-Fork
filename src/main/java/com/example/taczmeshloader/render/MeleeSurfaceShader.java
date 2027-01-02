package com.example.taczmeshloader.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import java.io.IOException;

@EventBusSubscriber(modid="taczmeshloader",value=Dist.CLIENT,bus = EventBusSubscriber.Bus.MOD)
public final class MeleeSurfaceShader {
    static ShaderInstance surface, composite;
    static FxShaderInstance handTranslucent;
    @SubscribeEvent public static void register(RegisterShadersEvent event) throws IOException {
        event.registerShader(new FxShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath("taczmeshloader", "melee_surface"),
                DefaultVertexFormat.NEW_ENTITY,FxShaderInstance.Blend.ALPHA),s->surface=s);
        event.registerShader(new FxShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath("taczmeshloader", "melee_surface_composite"),
                DefaultVertexFormat.POSITION,FxShaderInstance.Blend.ALPHA),s->composite=s);
        event.registerShader(new FxShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath("taczmeshloader", "hand_translucent"),
                DefaultVertexFormat.NEW_ENTITY,FxShaderInstance.Blend.ALPHA),s->handTranslucent=(FxShaderInstance)s);
        MeleeSurfaceRenderer.invalidate();
        MeleeTranslucentHandPass.release();
    }
    static void prepare(MeleeSurfaceMaterial m,float time,float light) {
        surface.safeGetUniform("ColorB").set(m.colorB[0],m.colorB[1],m.colorB[2]);
        surface.safeGetUniform("ColorR").set(m.colorR[0],m.colorR[1],m.colorR[2]);
        surface.safeGetUniform("ColorFlash").set(m.colorFlash[0],m.colorFlash[1],m.colorFlash[2]);
        surface.safeGetUniform("Emission").set(m.global,m.interval,m.pulse,time);
        surface.safeGetUniform("Specular").set(m.specular);
        surface.safeGetUniform("ToneMap").set(m.toneMap);
        surface.safeGetUniform("Pbr").set(m.roughMultiply,m.roughPower,m.metallic,m.exposure);
        surface.safeGetUniform("Lighting").set(m.ambientMin+(m.ambientMax-m.ambientMin)*light,
                m.directMin+(m.directMax-m.directMin)*light);
    }
}
