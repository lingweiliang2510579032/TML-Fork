package com.example.taczmeshloader.render;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import java.lang.reflect.Field;
/** Reads Minecraft's owned lightmap texture without invoking its stateful light-layer setup. */
public final class SurfaceMcLightmapBinding {
    private static final Field LIGHTMAP = resolveLightmapField();
    private static Field resolveLightmapField() {
        try {
            Field f = LightTexture.class.getDeclaredField("lightTexture");
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException ignored) {
            for (Field f : LightTexture.class.getDeclaredFields()) {
                if (f.getType() == DynamicTexture.class) {
                    f.setAccessible(true);
                    return f;
                }
            }
            return null;
        }
    }
    private SurfaceMcLightmapBinding() {}
    public static void bind(ShaderInstance shader) {
        var available = shader.getUniform("SurfaceMcLightingEnabled");
        if (available == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.gameRenderer == null || LIGHTMAP == null) {
            available.set(0);
            return;
        }
        int texture;
        try {
            DynamicTexture dt = (DynamicTexture) LIGHTMAP.get(mc.gameRenderer.lightTexture());
            texture = dt == null ? 0 : dt.getId();
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("MC_LIGHTMAP_ACCESS_FAILED", e);
        }
        SurfaceSamplerBinding.bind(shader, "Sampler6", texture);
        available.set(texture > 0 ? 1 : 0);
    }
}
