package com.example.taczmeshloader.render;

import com.example.taczmeshloader.core.PolyMeshModel;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import java.io.IOException;
import java.util.*;

/** Original body02 full EmissiveColor; only geo models explicitly carrying extras.linefx opt in. */
@EventBusSubscriber(modid="taczmeshloader", value=Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class GunLineFx extends RenderType {
    private static final Map<PolyMeshModel,Material> MATERIALS=Collections.synchronizedMap(new WeakHashMap<>());
    private static final long START=System.nanoTime();
    private static ShaderInstance shader;
    private GunLineFx(String n, VertexFormat f, VertexFormat.Mode m, int s, boolean c, boolean sort, Runnable setup, Runnable clear) {
        super(n,f,m,s,c,sort,setup,clear);
    }
    @SubscribeEvent public static void register(RegisterShadersEvent event) throws IOException {
        event.registerShader(new FxShaderInstance(event.getResourceProvider(),ResourceLocation.fromNamespaceAndPath("taczmeshloader", "gun_linefx"),
                DefaultVertexFormat.NEW_ENTITY,FxShaderInstance.Blend.ADDITIVE),s->shader=s);
    }
    public static void configure(PolyMeshModel model, JsonObject geo) {
        MATERIALS.remove(model);
        if(!geo.has("extras") || !geo.getAsJsonObject("extras").has("linefx")) return;
        JsonObject config=geo.getAsJsonObject("extras").getAsJsonObject("linefx");
        if(config.getAsJsonArray("textures").size()!=3) throw new IllegalArgumentException("LineFX requires three source textures");
        ResourceLocation a=texture(config.getAsJsonArray("textures").get(0).getAsString());
        ResourceLocation b=texture(config.getAsJsonArray("textures").get(1).getAsString());
        ResourceLocation c=texture(config.getAsJsonArray("textures").get(2).getAsString());
        Set<String> skins=new HashSet<>();
        config.getAsJsonArray("skins").forEach(e->skins.add(e.getAsString()));
        RenderType type=create("meshy_gun_linefx",DefaultVertexFormat.NEW_ENTITY,VertexFormat.Mode.QUADS,256,false,false,
                CompositeState.builder().setShaderState(new RenderStateShard.ShaderStateShard(()->shader))
                .setTextureState(RenderStateShard.MultiTextureStateShard.builder().add(a,true,false).add(b,true,false).add(c,true,false).build())
                .setTransparencyState(ADDITIVE_TRANSPARENCY).setCullState(NO_CULL)
                .setLightmapState(NO_LIGHTMAP).setOverlayState(NO_OVERLAY).setWriteMaskState(COLOR_WRITE)
                .setDepthTestState(LEQUAL_DEPTH_TEST).createCompositeState(false));
        MATERIALS.put(model,new Material(Set.copyOf(skins),type,List.of(a,b,c)));
    }
    public static List<ResourceLocation> getTextures(PolyMeshModel model) {
        Material m = model == null ? null : MATERIALS.get(model);
        return m == null ? List.of() : m.textures;
    }
    private static ResourceLocation texture(String id) {
        ResourceLocation key=ResourceLocation.parse(id);
        return ResourceLocation.fromNamespaceAndPath(key.getNamespace(),"textures/"+key.getPath()+".png");
    }
    public static void render(PolyMeshModel model, PoseStack pose, String skin) {
        Material material=MATERIALS.get(model);
        if(material==null || shader==null || !material.skins.contains(skin)) return;
        ShaderInstance previous=RenderSystem.getShader();
        material.type.setupRenderState();
        try {
            shader.safeGetUniform("FxTime").set((float)((System.nanoTime()-START)*1.0e-9));
            // The source 01 pieces are per-bone texture overrides. This existing traversal
            // excludes them, player arms, translucent meshes, and inspect-hidden surfaces.
            model.renderSurfaceVbo(pose);
        } finally {
            material.type.clearRenderState();
            RenderSystem.setShader(()->previous);
        }
    }
    private record Material(Set<String> skins,RenderType type,List<ResourceLocation> textures) {}
}
