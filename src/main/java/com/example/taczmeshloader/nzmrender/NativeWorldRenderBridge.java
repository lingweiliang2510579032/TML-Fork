package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.render.BloomPostProcessor;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.*;

/** World render bridge retaining the validated target, depth and shader-state gates. */
@Mod.EventBusSubscriber(modid="taczmeshloader",value=Dist.CLIENT)
public final class NativeWorldRenderBridge {
    public static boolean gpuEnabled=true;
    public static void setGpu(boolean value){NativeWorldLatePass.cancel();gpuEnabled=value;}
    private static boolean shadow() throws ReflectiveOperationException {
        return (Boolean)Class.forName("net.irisshaders.iris.shadows.ShadowRenderingState")
            .getMethod("areShadowsCurrentlyBeingRendered").invoke(null);
    }
    public static boolean normalPass() {
        try{return !shadow();}catch(ReflectiveOperationException|RuntimeException|LinkageError e){return false;}
    }
    /** Admission proves only the supported contract, not final-pass shader state.
     * Never manufacture a pipeline; missing optional APIs fail closed.
     */
    static Object supportedPipeline() {
        try {
            Object manager=Class.forName("net.irisshaders.iris.Iris").getMethod("getPipelineManager").invoke(null);
            if(manager==null) return null;
            Object pipeline=manager.getClass().getMethod("getPipelineNullable").invoke(manager);
            return Class.forName("net.irisshaders.iris.pipeline.ShaderRenderingPipeline").isInstance(pipeline)?pipeline:null;
        } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {return null;}
    }
    /** Rechecked before presentation and each draw; only here require override=false. */
    static boolean finalPassReady(Object admitted) {
        try {
            if(admitted==null || supportedPipeline()!=admitted) return false;
            Class<?> contract=Class.forName("net.irisshaders.iris.pipeline.ShaderRenderingPipeline");
            boolean override=(Boolean)contract.getMethod("shouldOverrideShaders").invoke(admitted);
            boolean locked=(Boolean)Class.forName("net.irisshaders.iris.gl.blending.DepthColorStorage").getMethod("isDepthColorLocked").invoke(null);
            return !override && !locked && !shadow();
        } catch(ReflectiveOperationException|RuntimeException|LinkageError failure) {return false;}
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void stage(RenderLevelStageEvent event) {
        if(event.getStage()==RenderLevelStageEvent.Stage.AFTER_SKY){
            if(normalPass()){NativeWorldLatePass.beginWorldFrame();NativeWorldLatePass.accepting();}
        } else if(event.getStage()==RenderLevelStageEvent.Stage.AFTER_LEVEL){
            try{
                if(!NativeWorldLatePass.accepting())return;
                int[] vp=new int[4];GL11.glGetIntegerv(GL11.GL_VIEWPORT,vp);
                int fbo=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
                int type=attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
                if(fbo<=0||type!=GL11.GL_TEXTURE){NativeWorldLatePass.cancel();return;}
                var target=new NativeWorldLatePass.FrameTarget(BloomPostProcessor.currentFrameId(),fbo,type,
                    attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME),GL11.glGetInteger(GL13.GL_SAMPLES),
                    attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL),attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LAYER),
                    attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_CUBE_MAP_FACE),attachment(GL32.GL_FRAMEBUFFER_ATTACHMENT_LAYERED)!=0,vp,
                    "runtime-world-stage-probe-v2/run-1/audit.json; validated target gates, transparency and multiplayer unverified");
                NativeWorldLatePass.present(target);
            }catch(RuntimeException|LinkageError e){NativeWorldLatePass.cancel();}
        }
    
    }
    private static int attachment(int parameter){return GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,parameter);}
}
