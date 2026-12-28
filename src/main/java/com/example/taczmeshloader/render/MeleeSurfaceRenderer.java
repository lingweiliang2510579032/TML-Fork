package com.example.taczmeshloader.render;

import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.client.RenderedHand;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.opengl.*;
import java.nio.ByteBuffer;

/** Opt-in first-person knife surface. Private color, borrowed read-only hand depth, no scene capture. */
public final class MeleeSurfaceRenderer {
    private static final float[] ZERO_CLEAR = new float[]{0f, 0f, 0f, 0f};
    private static int fbo, color, width, height, vao;
    private static int maxDrawBuffers = -1;
    private static int cachedDepthFbo = -1, cachedDepthW = -1, cachedDepthH = -1;
    private static int cachedDepthType = 0, cachedDepthObj = 0, cachedDepthLevel = 0;
    private static boolean cachedMainStencil;
    private static int cachedMainDepthId = -1;
    private static boolean cachedDepthValid = false;
    private static int glErrorBudget = 4;
    private static long readyFrame=-1, consumedFrame=-1, calls, presented, lastError;
    private static Object readyWorld, readyModel;
    private static MeleeSurfaceMaterial readyMaterial;
    private static ItemStack readyStack=ItemStack.EMPTY;
    private static String readySkin="", readySkinKey="MeshSkin";
    private static final org.apache.logging.log4j.Logger LOG=org.apache.logging.log4j.LogManager.getLogger("MeshyLoader");
    private MeleeSurfaceRenderer() {}
    public static void invalidate() {
        readyFrame=-1;
        cachedDepthValid = false;
        cachedDepthFbo = -1;
        cachedMainStencil = false;
        cachedMainDepthId = -1;
        glErrorBudget = 4;
        if(fbo!=0) GL30.glDeleteFramebuffers(fbo);
        if(color!=0) GL11.glDeleteTextures(color);
        if(vao!=0) GL30.glDeleteVertexArrays(vao);
        fbo=color=vao=0;
    }
    private static boolean owner(Minecraft mc,ItemStack stack) {
        return mc.level!=null && mc.player!=null && !mc.player.isDeadOrDying()
                && mc.getCameraEntity()==mc.player && mc.options.getCameraType().isFirstPerson()
                && stack!=null && !stack.isEmpty()
                && ItemStack.matches(stack,RenderedHand.stack());
    }
    public static void capture(PolyMeshModel model,PoseStack pose,MeleeSurfaceMaterial material,ItemStack stack,
                               String skinKey,int light) {
        Minecraft mc=Minecraft.getInstance();
        if(material==null || MeleeSurfaceShader.surface==null || MeleeSurfaceShader.composite==null || !owner(mc,stack)) return;
        // Never render surfaces from Oculus shadow passes or an arbitrary GUI framebuffer.
        if(ScreenRenderTracker.isRenderingScreen()) return;
        int winW = mc.getWindow().getWidth();
        int winH = mc.getWindow().getHeight();
        if (GlStateManager.Viewport.x() != 0 || GlStateManager.Viewport.y() != 0
                || GlStateManager.Viewport.width() != winW || GlStateManager.Viewport.height() != winH) {
            return;
        }
        long renderFrame=BloomPostProcessor.currentFrameId();
        readyFrame=-1;
        try(State saved=new State(false)) {
            if(saved.drawFbo==0) return;
            com.mojang.blaze3d.pipeline.RenderTarget mainTarget = mc.getMainRenderTarget();
            boolean mainStencil = mainTarget != null && mainTarget.isStencilEnabled();
            int mainDepthId = mainTarget != null ? mainTarget.getDepthTextureId() : -1;
            if (!cachedDepthValid || cachedDepthFbo != saved.drawFbo || cachedDepthW != winW || cachedDepthH != winH
                    || mainStencil != cachedMainStencil || mainDepthId != cachedMainDepthId) {
                cachedDepthValid = false;
                cachedDepthFbo = saved.drawFbo;
                cachedDepthW = winW;
                cachedDepthH = winH;
                cachedMainStencil = mainStencil;
                cachedMainDepthId = mainDepthId;
                glErrorBudget = 4;
                if (GL11.glGetInteger(GL13.GL_SAMPLES) != 0) return;
                int dt = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
                int dp = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
                int dl = dt == GL11.GL_TEXTURE
                        ? GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL)
                        : 0;
                if (dp == 0 || (dt != GL11.GL_TEXTURE && dt != GL30.GL_RENDERBUFFER)) return;
                cachedDepthType = dt;
                cachedDepthObj = dp;
                cachedDepthLevel = dl;
                cachedDepthValid = true;
            }
            int depthType = cachedDepthType;
            int depth = cachedDepthObj;
            int depthLevel = cachedDepthLevel;
            ensureTarget(winW, winH);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, fbo);
            boolean attachedDepth = false;
            try {
                // Same actual hand depth and current glDepthRange/projection; neither copied nor cleared.
                if(depthType==GL11.GL_TEXTURE) GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,GL11.GL_TEXTURE_2D,depth,depthLevel);
                else GL30.glFramebufferRenderbuffer(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,GL30.GL_RENDERBUFFER,depth);
                attachedDepth = true;
                if (glErrorBudget > 0) {
                    if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                        cachedDepthValid = false;
                        return;
                    }
                }
                GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
                RenderSystem.disableScissor(); RenderSystem.disableCull();
                if (saved.stencil) GL11.glDisable(GL11.GL_STENCIL_TEST);
                if (saved.srgb) GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
                RenderSystem.colorMask(true,true,true,true);
                GL30.glClearBufferfv(GL11.GL_COLOR,0,ZERO_CLEAR);
                RenderSystem.enableDepthTest(); RenderSystem.depthFunc(GL11.GL_LEQUAL); RenderSystem.depthMask(false);
                ShaderInstance shader=MeleeSurfaceShader.surface;
                for(int i=0;i<4;i++) RenderSystem.setShaderTexture(i,material.textures[i]);
                float brightness=Math.max((light & 0xffff)/240f,((light>>>16)&0xffff)/240f);
                brightness=Math.max(0,Math.min(1,brightness));
                float seconds=(mc.level.getGameTime()+mc.getTimer().getGameTimeDeltaPartialTick(false))/20f;
                MeleeSurfaceShader.prepare(material,seconds,brightness);
                if (glErrorBudget > 0) {
                    while (GL11.glGetError() != GL11.GL_NO_ERROR) {}
                }
                RenderSystem.setShader(()->shader);
                model.renderSurfaceVbo(pose);
                shader.clear();
                if (glErrorBudget > 0) {
                    glErrorBudget--;
                    int error = GL11.glGetError();
                    if (error != GL11.GL_NO_ERROR) {
                        cachedDepthValid = false;
                        failure("capture GL " + error);
                        return;
                    }
                }
                readyFrame=renderFrame; readyWorld=mc.level; readyModel=model; readyMaterial=material;
                readyStack=RenderedHand.stack(); readySkinKey=skinKey;
                var readyTag=com.example.taczmeshloader.util.TmlItemData.getTag(readyStack);
   readySkin=readyTag!=null?readyTag.getString(skinKey):"";
                if(++calls%240==0 && com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                    LOG.info("[MeleeSurface] captures={} presents={} size={}x{} depthType={} depth={} sourceFbo={}",calls,presented,width,height,depthType,depth,saved.drawFbo);
                }
            } finally {
                // Do not retain another renderer's depth ownership beyond this synchronous capture.
                if (attachedDepth && fbo != 0) {
                    GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, fbo);
                    GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
                }
            }
        } catch(RuntimeException error) {
            cachedDepthValid = false;
            failure(error.toString());
        }
    }
    /** Existing after-hand hook, before particles: no surface frame means no work. */
    public static void present() {
        long frame=BloomPostProcessor.currentFrameId();
        if(readyFrame!=frame || consumedFrame==frame) return;
        consumedFrame=frame;
        Minecraft mc=Minecraft.getInstance();
        if(readyWorld!=mc.level || !owner(mc,readyStack) || RenderedHand.stack()!=readyStack
                || !readySkin.equals(com.example.taczmeshloader.util.TmlItemData.getTag(readyStack)!=null?com.example.taczmeshloader.util.TmlItemData.getTag(readyStack).getString(readySkinKey):"")) return;
        if(width!=mc.getWindow().getWidth() || height!=mc.getWindow().getHeight()) return;
        try(State saved=new State(true)) {
            if(saved.drawFbo==0) return;
            RenderSystem.disableDepthTest(); RenderSystem.depthMask(false); RenderSystem.disableCull(); RenderSystem.disableScissor();
            if (saved.stencil) GL11.glDisable(GL11.GL_STENCIL_TEST);
            if (saved.srgb) GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
            RenderSystem.colorMask(true,true,true,true);
            GL11.glDrawBuffer(saved.drawBuffer0); // Keep unrelated Oculus MRT outputs untouched.
            RenderSystem.setShaderTexture(0,color);
            ShaderInstance shader=MeleeSurfaceShader.composite;
            RenderSystem.setShader(()->shader);
            shader.setSampler("Sampler0",color);
            shader.apply();
            if(vao==0) vao=GL30.glGenVertexArrays();
            GL30.glBindVertexArray(vao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES,0,3);
            GL30.glBindVertexArray(0);
            shader.clear();
            if (glErrorBudget > 0) {
                glErrorBudget--;
                int error = GL11.glGetError();
                if (error != GL11.GL_NO_ERROR) {
                    failure("present GL " + error);
                    return;
                }
            }
            presented++;
        } catch(RuntimeException error) { failure(error.toString()); }
    }
    private static void ensureTarget(int w,int h) {
        if(fbo!=0 && w==width && h==height) return;
        invalidate(); width=w; height=h;
        color=GL11.glGenTextures(); GlStateManager._bindTexture(color);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL12.GL_CLAMP_TO_EDGE);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER,0);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL30.GL_RGBA16F,w,h,0,GL11.GL_RGBA,GL11.GL_FLOAT,(ByteBuffer)null);
        fbo=GL30.glGenFramebuffers(); GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,fbo);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL11.GL_TEXTURE_2D,color,0);
    }
    private static void failure(String reason) {
        long ns=System.nanoTime();
        if(ns-lastError>5_000_000_000L) { lastError=ns; LOG.warn("[MeleeSurface] skipped; original surface preserved: {}",reason); }
    }
    /** Minimal-stall state guard reading GlStateManager CPU mirrors cleanly instead of ~120 glGet* flushes. */
    private static final class State implements AutoCloseable {
        private static final int[] POOL_TEX = new int[12];
        private static final int[] POOL_LOGICAL = new int[12];
        private static int[] drawBuffersScratch;
        final int drawFbo;
        final boolean stencil;
        final boolean srgb;
        final boolean hasDrawBuffers;
        final int drawBuffer0;
        final int[] drawBuffers;
        final SurfaceGlState.Snapshot mirrors = new SurfaceGlState.Snapshot();

        State(boolean captureDrawBuffers) {
            this.mirrors.textures = POOL_TEX;
            this.mirrors.logicalTextures = POOL_LOGICAL;
            SurfaceGlState.captureGlStateMirrors(this.mirrors);
            this.drawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            this.stencil = GL11.glIsEnabled(GL11.GL_STENCIL_TEST);
            this.srgb = GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB);
            this.hasDrawBuffers = captureDrawBuffers;
            if (captureDrawBuffers) {
                if (maxDrawBuffers < 0) {
                    maxDrawBuffers = Math.max(1, GL11.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS));
                }
                if (drawBuffersScratch == null || drawBuffersScratch.length != maxDrawBuffers) {
                    drawBuffersScratch = new int[maxDrawBuffers];
                }
                for (int i = 0; i < drawBuffersScratch.length; i++) {
                    drawBuffersScratch[i] = GL11.glGetInteger(GL20.GL_DRAW_BUFFER0 + i);
                }
                this.drawBuffers = drawBuffersScratch;
                this.drawBuffer0 = drawBuffersScratch[0];
            } else {
                this.drawBuffers = null;
                this.drawBuffer0 = GL30.GL_COLOR_ATTACHMENT0;
            }
        }

        @Override
        public void close() {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
            if (hasDrawBuffers && drawBuffers != null) {
                GL20.glDrawBuffers(drawBuffers);
            }
            if (stencil) GL11.glEnable(GL11.GL_STENCIL_TEST); else GL11.glDisable(GL11.GL_STENCIL_TEST);
            if (srgb) GL11.glEnable(GL30.GL_FRAMEBUFFER_SRGB); else GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
            SurfaceGlState.restoreGlStateMirrors(this.mirrors);
        }
    }
}
