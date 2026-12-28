package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.render.BloomPostProcessor;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.*;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

/** World render bridge retaining the validated target, depth and shader-state gates. */
@Mod.EventBusSubscriber(modid="taczmeshloader",value=Dist.CLIENT)
public final class NativeWorldRenderBridge {
    public static boolean gpuEnabled=true;
    private static final int[] VIEWPORT_SCRATCH=new int[4];

    private static volatile boolean irisResolved;
    private static MethodHandle MH_ARE_SHADOWS;
    private static MethodHandle MH_GET_PIPELINE_MANAGER;
    private static MethodHandle MH_GET_PIPELINE_NULLABLE;
    private static Class<?> SHADER_PIPELINE_CLASS;
    private static MethodHandle MH_SHOULD_OVERRIDE_SHADERS;
    private static MethodHandle MH_IS_DEPTH_COLOR_LOCKED;

    private static void ensureIrisResolved() {
        if (irisResolved) return;
        synchronized (NativeWorldRenderBridge.class) {
            if (irisResolved) return;
            try {
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                ClassLoader cl = NativeWorldRenderBridge.class.getClassLoader();
                Class<?> shadowCls = Class.forName("net.irisshaders.iris.shadows.ShadowRenderingState", false, cl);
                MH_ARE_SHADOWS = lookup.unreflect(shadowCls.getMethod("areShadowsCurrentlyBeingRendered"));
                Class<?> irisCls = Class.forName("net.irisshaders.iris.Iris", false, cl);
                java.lang.reflect.Method pmMethod = irisCls.getMethod("getPipelineManager");
                MH_GET_PIPELINE_MANAGER = lookup.unreflect(pmMethod);
                MH_GET_PIPELINE_NULLABLE = lookup.unreflect(pmMethod.getReturnType().getMethod("getPipelineNullable"));
                Class<?> spCls = Class.forName("net.irisshaders.iris.pipeline.ShaderRenderingPipeline", false, cl);
                SHADER_PIPELINE_CLASS = spCls;
                MH_SHOULD_OVERRIDE_SHADERS = lookup.unreflect(spCls.getMethod("shouldOverrideShaders"));
                Class<?> dcsCls = Class.forName("net.irisshaders.iris.gl.blending.DepthColorStorage", false, cl);
                MH_IS_DEPTH_COLOR_LOCKED = lookup.unreflect(dcsCls.getMethod("isDepthColorLocked"));
            } catch (Throwable ignored) {
                MH_ARE_SHADOWS = null;
                MH_GET_PIPELINE_MANAGER = null;
                MH_GET_PIPELINE_NULLABLE = null;
                SHADER_PIPELINE_CLASS = null;
                MH_SHOULD_OVERRIDE_SHADERS = null;
                MH_IS_DEPTH_COLOR_LOCKED = null;
            } finally {
                irisResolved = true;
            }
        }
    }

    public static void setGpu(boolean value){NativeWorldLatePass.cancel();gpuEnabled=value;}
    private static boolean shadow() throws Throwable {
        ensureIrisResolved();
        if (MH_ARE_SHADOWS == null) throw new ClassNotFoundException("Iris unavailable");
        return (boolean) MH_ARE_SHADOWS.invokeExact();
    }
    public static boolean normalPass() {
        ensureIrisResolved();
        if (MH_ARE_SHADOWS == null) return false;
        try { return !(boolean) MH_ARE_SHADOWS.invokeExact(); } catch (Throwable e) { return false; }
    }
    /** Admission proves only the supported contract, not final-pass shader state.
     * Never manufacture a pipeline; missing optional APIs fail closed.
     */
    static Object supportedPipeline() {
        ensureIrisResolved();
        if (MH_GET_PIPELINE_MANAGER == null || MH_GET_PIPELINE_NULLABLE == null || SHADER_PIPELINE_CLASS == null) return null;
        try {
            Object manager = MH_GET_PIPELINE_MANAGER.invoke();
            if (manager == null) return null;
            Object pipeline = MH_GET_PIPELINE_NULLABLE.invoke(manager);
            return SHADER_PIPELINE_CLASS.isInstance(pipeline) ? pipeline : null;
        } catch (Throwable failure) { return null; }
    }
    /** Rechecked before presentation and each draw; only here require override=false. */
    static boolean finalPassReady(Object admitted) {
        ensureIrisResolved();
        if (MH_SHOULD_OVERRIDE_SHADERS == null || MH_IS_DEPTH_COLOR_LOCKED == null) return false;
        try {
            if (admitted == null || supportedPipeline() != admitted) return false;
            boolean override = (boolean) MH_SHOULD_OVERRIDE_SHADERS.invoke(admitted);
            boolean locked = (boolean) MH_IS_DEPTH_COLOR_LOCKED.invokeExact();
            return !override && !locked && !shadow();
        } catch (Throwable failure) { return false; }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void stage(RenderLevelStageEvent event) {
        if(event.getStage()==RenderLevelStageEvent.Stage.AFTER_SKY){
            if(normalPass()){NativeWorldLatePass.beginWorldFrame();NativeWorldLatePass.accepting();}
        } else if(event.getStage()==RenderLevelStageEvent.Stage.AFTER_LEVEL){
            try{
                if(!NativeWorldLatePass.hasPending()){NativeWorldLatePass.cancel();return;}
                if(!NativeWorldLatePass.accepting())return;
                GL11.glGetIntegerv(GL11.GL_VIEWPORT,VIEWPORT_SCRATCH);
                int fbo=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
                int type=attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
                if(fbo<=0||type!=GL11.GL_TEXTURE){NativeWorldLatePass.cancel();return;}
                var target=new NativeWorldLatePass.FrameTarget(BloomPostProcessor.currentFrameId(),fbo,type,
                    attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME),GL11.glGetInteger(GL13.GL_SAMPLES),
                    attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL),attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LAYER),
                    attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_CUBE_MAP_FACE),attachment(GL32.GL_FRAMEBUFFER_ATTACHMENT_LAYERED)!=0,VIEWPORT_SCRATCH,
                    "runtime-world-stage-probe-v2/run-1/audit.json; validated target gates, transparency and multiplayer unverified");
                NativeWorldLatePass.present(target);
            }catch(RuntimeException|LinkageError e){NativeWorldLatePass.cancel();}
        }
    }
    private static int attachment(int parameter){return GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,parameter);}
}
