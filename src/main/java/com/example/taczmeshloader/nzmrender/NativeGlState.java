package com.example.taczmeshloader.nzmrender;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;

public final class NativeGlState implements AutoCloseable {
    final int drawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
            readFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
    final int[] viewport = new int[4], drawBuffers = new int[GL11.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS)];
    final int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE),
            program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),
            vao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
    final int array = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING),
            unpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
    final int[] textures = new int[16], samplers = new int[16], logicalTextures = new int[12];
    final int textureBuffer = GL11.glGetInteger(GL31.GL_TEXTURE_BUFFER);
    final int[] bufferTextures = new int[5];
    final boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST),
            cull = GL11.glIsEnabled(GL11.GL_CULL_FACE),
            scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST),
            stencil = GL11.glIsEnabled(GL11.GL_STENCIL_TEST),
            srgb = GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB);
    final boolean depthWrite = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK),
            blend = GL11.glIsEnabled(GL11.GL_BLEND);
    final int depthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC),
            srcRGB = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB),
            dstRGB = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB),
            srcA = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA),
            dstA = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA),
            eqRGB = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB),
            eqA = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA);
    final boolean[] colorMask = new boolean[4];
    final boolean[][] masks = new boolean[drawBuffers.length][4];
    final boolean[] indexedBlend = new boolean[drawBuffers.length];
    final int[][] indexedBlendValues = new int[drawBuffers.length][6];
    final ShaderInstance shader = RenderSystem.getShader();

    public NativeGlState() {
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        for (int i = 0; i < drawBuffers.length; i++) drawBuffers[i] = GL11.glGetInteger(GL20.GL_DRAW_BUFFER0 + i);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer mask = stack.malloc(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
            for (int i = 0; i < 4; i++) colorMask[i] = mask.get(i) != 0;
            int[] names = {
                    GL14.GL_BLEND_SRC_RGB, GL14.GL_BLEND_DST_RGB,
                    GL14.GL_BLEND_SRC_ALPHA, GL14.GL_BLEND_DST_ALPHA,
                    GL20.GL_BLEND_EQUATION_RGB, GL20.GL_BLEND_EQUATION_ALPHA
            };
            for (int i = 0; i < drawBuffers.length; i++) {
                GL30.glGetBooleani_v(GL11.GL_COLOR_WRITEMASK, i, mask);
                for (int k = 0; k < 4; k++) masks[i][k] = mask.get(k) != 0;
                indexedBlend[i] = GL30.glIsEnabledi(GL11.GL_BLEND, i);
                for (int k = 0; k < 6; k++) indexedBlendValues[i][k] = GL30.glGetIntegeri(names[k], i);
            }
        }
        for (int i = 0; i < 16; i++) {
            if (i < 12) logicalTextures[i] = RenderSystem.getShaderTexture(i);
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + i);
            textures[i] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            samplers[i] = GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, i);
        }
        for (int i = 0; i < 5; i++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + 11 + i);
            bufferTextures[i] = GL11.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
        }
        GL13.glActiveTexture(active);
    }

    @Override
    public void close() {
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, drawFbo);
        if (readFbo != drawFbo) {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
        }
        GL20.glDrawBuffers(drawBuffers);
        GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        if (depth) RenderSystem.enableDepthTest(); else RenderSystem.disableDepthTest();
        RenderSystem.depthFunc(depthFunc);
        RenderSystem.depthMask(depthWrite);
        if (cull) RenderSystem.enableCull(); else RenderSystem.disableCull();
        if (scissor) GlStateManager._enableScissorTest(); else GlStateManager._disableScissorTest();
        set(GL11.GL_STENCIL_TEST, stencil);
        set(GL30.GL_FRAMEBUFFER_SRGB, srgb);
        RenderSystem.colorMask(colorMask[0], colorMask[1], colorMask[2], colorMask[3]);
        if (blend) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
        GlStateManager._blendFuncSeparate(srcRGB, dstRGB, srcA, dstA);
        GL20.glBlendEquationSeparate(eqRGB, eqA);
        for (int i = 0; i < drawBuffers.length; i++) {
            GL30.glColorMaski(i, masks[i][0], masks[i][1], masks[i][2], masks[i][3]);
            if (indexedBlend[i]) GL30.glEnablei(GL11.GL_BLEND, i); else GL30.glDisablei(GL11.GL_BLEND, i);
            int[] v = indexedBlendValues[i];
            GL40.glBlendFuncSeparatei(i, v[0], v[1], v[2], v[3]);
            GL40.glBlendEquationSeparatei(i, v[4], v[5]);
        }
        // Finish logical texture callbacks before restoring actual bindings.
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        for (int i = 0; i < 12; i++) {
            int safeLog = (logicalTextures[i] > 0 && GL11.glIsTexture(logicalTextures[i])) ? logicalTextures[i] : 0;
            RenderSystem.setShaderTexture(i, safeLog);
        }
        boolean highTextureCache = true;
        for (int i = 0; i < 16; i++) {
            if (i < 12 || highTextureCache) {
                GlStateManager._activeTexture(GL13.GL_TEXTURE0 + i);
            }
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + i);
            int safeTex = (textures[i] > 0 && GL11.glIsTexture(textures[i])) ? textures[i] : 0;
            // Iris expands the cache; vanilla has only 12 entries.
            if (i < 12 || highTextureCache) {
                try {
                    GlStateManager._bindTexture(safeTex);
                } catch (ArrayIndexOutOfBoundsException noHighTextureCache) {
                    if (i < 12) throw noHighTextureCache;
                    highTextureCache = false;
                    GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                }
            }
            // Raw writes bypass an already-equal but stale cache entry.
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, safeTex);
            int safeSampler = (samplers[i] > 0 && GL33.glIsSampler(samplers[i])) ? samplers[i] : 0;
            GL33.glBindSampler(i, safeSampler);
        }
        for (int i = 0; i < 5; i++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + 11 + i);
            int safeBufTex = (bufferTextures[i] > 0 && GL11.glIsTexture(bufferTextures[i])) ? bufferTextures[i] : 0;
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, safeBufTex);
        }
        int safeTbo = (textureBuffer > 0 && GL15.glIsBuffer(textureBuffer)) ? textureBuffer : 0;
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, safeTbo);
        int safeCacheActive = (!highTextureCache && active >= GL13.GL_TEXTURE0 + 12) ? GL13.GL_TEXTURE0 : active;
        GlStateManager._activeTexture(safeCacheActive);
        GL13.glActiveTexture(active);
        BufferUploader.invalidate();
        int safeVao = (vao > 0 && GL30.glIsVertexArray(vao)) ? vao : 0;
        int safeArray = (array > 0 && GL15.glIsBuffer(array)) ? array : 0;
        int safeUnpack = (unpack > 0 && GL15.glIsBuffer(unpack)) ? unpack : 0;
        GL30.glBindVertexArray(safeVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, safeArray);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, safeUnpack);
        RenderSystem.setShader(() -> shader);
        int safeProgram = (program > 0 && GL20.glIsProgram(program)) ? program : 0;
        GlStateManager._glUseProgram(safeProgram);
    }

    private static void set(int cap, boolean value) {
        if (value) GL11.glEnable(cap); else GL11.glDisable(cap);
    }
}
