package com.example.taczmeshloader.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.lwjgl.opengl.GL11;

import java.io.IOException;

/** Minimal FX shader wrapper for Scorpion unlit sprite/line passes on MC 1.21.1. */
final class FxShaderInstance extends ShaderInstance {
    enum Blend { ALPHA, ADDITIVE, DISTORTION, MASKED }

    private Blend fxBlend;
    private boolean restoreMaskedDepth;
    private boolean maskedDepthBefore;

    FxShaderInstance(ResourceProvider resources, ResourceLocation name, VertexFormat format, Blend blend) throws IOException {
        super(resources, name, format);
        this.fxBlend = blend;
    }

    void setBlend(Blend blend) {
        this.fxBlend = blend;
    }

    @Override
    public void apply() {
        for (int i = 0; i < 8; i++) {
            int id = RenderSystem.getShaderTexture(i);
            if (id > 0 && !GL11.glIsTexture(id)) {
                RenderSystem.setShaderTexture(i, 0);
            }
        }
        restoreMaskedDepth = fxBlend == Blend.MASKED;
        if (restoreMaskedDepth) {
            maskedDepthBefore = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        }
        super.apply();
        if (fxBlend == Blend.MASKED) {
            RenderSystem.depthMask(true);
        }
        applyBlend(fxBlend);
    }

    @Override
    public void clear() {
        try {
            super.clear();
        } finally {
            if (restoreMaskedDepth) {
                RenderSystem.depthMask(maskedDepthBefore);
                restoreMaskedDepth = false;
            }
        }
    }

    static void applyBlend(Blend blend) {
        if (blend == Blend.MASKED) {
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            return;
        }
        RenderSystem.enableBlend();
        if (blend == Blend.ADDITIVE) {
            RenderSystem.blendFuncSeparate(
                    GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                    GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        } else if (blend == Blend.DISTORTION) {
            RenderSystem.blendFuncSeparate(
                    GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE,
                    GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE);
        } else {
            RenderSystem.defaultBlendFunc();
        }
    }
}
