package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.render.BloomPostProcessor;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.example.taczmeshloader.nzmrender.material.*;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import java.nio.FloatBuffer;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Candidate only. A proven normal-world begin hook and a proven final target are mandatory.
 * Render thread only; owns CPU rendered buffers and palette copies, borrows persistent GPU meshes.
 * No first-person contract, Oculus lock manipulation, FBO binding or depth-disable operation.
 */
@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid="taczmeshloader", value=net.minecraftforge.api.distmarker.Dist.CLIENT)
public final class NativeWorldLatePass {
    private static final int MAX_BATCHES=256, MAX_CPU_VERTICES=500_000;
    private static final long MAX_VERTICES=2_000_000, MAX_PALETTE_BYTES=4*1024*1024;
    private static final BufferBuilder BUILDER=new BufferBuilder(65536);
    private static final java.lang.reflect.Method NATIVE_BEGIN=nativeBegin();
    private static final List<Command> PENDING=new ArrayList<>();
    private static Capture active;
    private static long frame, epoch, vertices, paletteBytes, lastOpenedFrame;
    private static int cpuVertices;
    private static boolean open;
    private static Object admittedPipeline;
    private static long captures,queued,drawn,skipped,invalidTarget,cpuDrawn,gpuDrawn;
    public static com.google.gson.JsonObject diagnostics(){
        var r=new com.google.gson.JsonObject();r.addProperty("captures",captures);r.addProperty("queued",queued);
        r.addProperty("drawn",drawn);r.addProperty("skipped",skipped);r.addProperty("invalidTarget",invalidTarget);r.addProperty("cpuDrawn",cpuDrawn);r.addProperty("gpuDrawn",gpuDrawn);return r;
    }
    private NativeWorldLatePass() {}

    /** Caller must prove this is the normal world pass, excluding shadow/reflection/GUI passes.
     * Call exactly once after Bloom's frame counter advances and before entity item rendering.
     */
    public static void beginWorldFrame() {
        RenderSystem.assertOnRenderThread();
        cancel();
        long now=BloomPostProcessor.currentFrameId();
        if(now<=0 || now==lastOpenedFrame) return;
        // A rejected/invalidated frame must not reopen, even if its pipeline returns.
        lastOpenedFrame=now;
        Minecraft mc=Minecraft.getInstance();
        if(mc.level==null || ScreenRenderTracker.isRenderingScreen()) return;
        Object pipeline=NativeWorldRenderBridge.supportedPipeline();
        if(pipeline==null || !NativeWorldRenderBridge.normalPass()) return;
        admittedPipeline=pipeline; frame=now; open=true;
    }
    public static boolean hasPending() {
        return !PENDING.isEmpty();
    }

    public static boolean accepting() {
        RenderSystem.assertOnRenderThread();
        Minecraft mc=Minecraft.getInstance();
        if(open && (frame!=BloomPostProcessor.currentFrameId() || mc.level==null
                || ScreenRenderTracker.isRenderingScreen()
                || admittedPipeline==null || NativeWorldRenderBridge.supportedPipeline()!=admittedPipeline)) cancel();
        return open && NativeWorldRenderBridge.normalPass();
    }
    public static Capture begin(Object owner, Player holder, ItemStack stack, BooleanSupplier ownerAlive) {
        RenderSystem.assertOnRenderThread();
        if(!accepting() || active!=null) throw new IllegalStateException("World capture unavailable or nested");
        Objects.requireNonNull(holder); Objects.requireNonNull(stack);
        InteractionHand hand=holder.getMainHandItem()==stack?InteractionHand.MAIN_HAND:
                holder.getOffhandItem()==stack?InteractionHand.OFF_HAND:null;
        if(hand==null || stack.isEmpty() || !holder.isAlive() || holder.isRemoved()
                || holder.level()!=Minecraft.getInstance().level)
            throw new IllegalStateException("World capture has no actual held stack");
        active=new Capture(Objects.requireNonNull(owner),holder,stack,hand,Objects.requireNonNull(ownerAlive));
        captures++;return active;
    }
    public static boolean acceptsGpu(MultiBufferSource.BufferSource source) {
        return NativeWorldRenderBridge.gpuEnabled && open && active!=null && !active.closed && active.source==source
                && accepting() && NativeGpuMaterialShaders.ready();
    }
    /** Bounds the producer's palette allocation too, before gpuPaletteSnapshot(). */
    public static boolean paletteFits(MultiBufferSource.BufferSource source,int bones) {
        if(active==null || active.source!=source) return true;
        return bones>0 && (long)bones*28*Float.BYTES<=MAX_PALETTE_BYTES-paletteBytes;
    }
    public static void captureGpu(MultiBufferSource.BufferSource source, RenderType type,
                                  NativeGpuMesh mesh, FloatBuffer palette) {
        RenderSystem.assertOnRenderThread();
        if(!acceptsGpu(source) || mesh.isInvalid()) throw new IllegalStateException("Expired world GPU capture");
        active.source.endBatch();
        int count=Math.multiplyExact(mesh.vertexCount()/3,4);
        long bytes=(long)palette.remaining()*Float.BYTES;
        checkLimit(count,bytes);
        Command cmd=new Command(active,Objects.requireNonNull(type));
        try {
            // asReadOnlyBuffer alone aliases caller storage; allocate and copy before another pose.
            cmd.palette=MemoryUtil.memAllocFloat(palette.remaining());
            cmd.palette.put(palette.duplicate()).flip();
            cmd.gpu=mesh; cmd.vertexCount=count;
            active.commands.add(cmd); vertices+=count; paletteBytes+=bytes;
        } catch(RuntimeException|Error failure) {cmd.release(); throw failure;}
    }
    /** Required BEFORE draw.buffer()/bulk/consumer writes. Only renderMaterials owns this source. */
    public static void reserveCpu(MultiBufferSource.BufferSource source, int count) {
        if(active==null || active.source!=source) return;
        active.ensureOpen(); active.source.endBatch();
        if(count<0 || count>MAX_CPU_VERTICES-cpuVertices) throw new IllegalStateException("World CPU budget exceeded");
        checkLimit(count,0);
        active.source.reserved=count;
    }
    private static void checkLimit(int count,long bytes) {
        if(PENDING.size()+active.commands.size()>=MAX_BATCHES || count>MAX_VERTICES-vertices
                || bytes>MAX_PALETTE_BYTES-paletteBytes)
            throw new IllegalStateException("World queue budget exceeded");
    }
    private static java.lang.reflect.Method nativeBegin() {
        try {return BufferBuilder.class.getMethod("iris$beginWithoutExtending",VertexFormat.Mode.class,VertexFormat.class);}
        catch(NoSuchMethodException absent) {return null;}
    }
    private static void beginNative(RenderType type) {
        if(NATIVE_BEGIN==null) {BUILDER.begin(type.mode(),type.format()); return;}
        try {NATIVE_BEGIN.invoke(BUILDER,type.mode(),type.format());}
        catch(ReflectiveOperationException failure) {throw new IllegalStateException("World native begin failed",failure);}
    }
    @net.minecraftforge.eventbus.api.SubscribeEvent(receiveCanceled=true)
    public static void beforeGui(net.minecraftforge.client.event.RenderGuiEvent.Pre event) {cancel();}
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void endFrame(net.minecraftforge.event.TickEvent.RenderTickEvent event) {
        if(event.phase==net.minecraftforge.event.TickEvent.Phase.END) cancel();
    }
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void logout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        if(RenderSystem.isOnRenderThread()) invalidateResources();
        else RenderSystem.recordRenderCall(NativeWorldLatePass::invalidateResources);
    }
    /** Call on render thread BEFORE GPU/material resource destruction (see lifecycle patch). */
    public static void invalidateResources() {RenderSystem.assertOnRenderThread(); epoch++; cancel();}
    public static void cancel() {
        RenderSystem.assertOnRenderThread(); open=false; admittedPipeline=null;
        try {if(active!=null) active.close();}
        finally {
            try {for(Command cmd:PENDING) cmd.release();}
            finally {PENDING.clear(); vertices=paletteBytes=0; cpuVertices=0; frame=0;}
        }
    }

    /** Proof supplied by the independently verified hook, NOT inferred from the current FBO.
     * evidence identifies a main-owner audit proving: world depth contents/resolution/samples,
     * normal-world camera, legal custom-shader stage and opaque/translucent ordering.
     * Attachment is the actual GL_DEPTH_ATTACHMENT object. Default framebuffer unsupported.
     * Object IDs alone cannot prove depth CONTENTS: caller must supply the same-frame proof.
     */
    public static final class FrameTarget {
        private final long frame, epoch;
        private final Object level;
        private final Camera camera;
        private final int fbo, depthType, depthName, samples;
        private final int textureLevel, textureLayer, cubeFace;
        private final boolean layered;
        private final int[] viewport;
        private final String evidence;
        public FrameTarget(long frame, int fbo, int depthType, int depthName, int samples,
                           int textureLevel, int textureLayer, int cubeFace, boolean layered,
                           int[] viewport, String evidence) {
            RenderSystem.assertOnRenderThread();
            this.frame=frame; this.epoch=NativeWorldLatePass.epoch;
            this.level=Minecraft.getInstance().level; this.camera=Minecraft.getInstance().gameRenderer.getMainCamera();
            this.fbo=fbo; this.depthType=depthType; this.depthName=depthName; this.samples=samples;
            this.textureLevel=textureLevel; this.textureLayer=textureLayer; this.cubeFace=cubeFace; this.layered=layered;
            this.viewport=Objects.requireNonNull(viewport).clone(); this.evidence=Objects.requireNonNull(evidence);
        }
        private boolean matches() {
            Minecraft mc=Minecraft.getInstance();
            if(evidence.isBlank() || viewport.length!=4 || fbo<=0 || depthName<=0 || samples<0
                    || (depthType!=GL11.GL_TEXTURE && depthType!=GL30.GL_RENDERBUFFER)
                    || frame!=NativeWorldLatePass.frame || frame!=BloomPostProcessor.currentFrameId()
                    || epoch!=NativeWorldLatePass.epoch || level==null || level!=mc.level
                    || camera!=mc.gameRenderer.getMainCamera() || GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)!=fbo)
                return false;
            int[] actual=new int[4]; GL11.glGetIntegerv(GL11.GL_VIEWPORT,actual);
            if(depthType==GL11.GL_TEXTURE && (
                    attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL)!=textureLevel
                    || attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LAYER)!=textureLayer
                    || attachment(GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_CUBE_MAP_FACE)!=cubeFace
                    || (attachment(org.lwjgl.opengl.GL32.GL_FRAMEBUFFER_ATTACHMENT_LAYERED)!=0)!=layered)) return false;
            return Arrays.equals(viewport,actual) && viewport[2]>0 && viewport[3]>0
                    && GL11.glGetInteger(org.lwjgl.opengl.GL13.GL_SAMPLES)==samples
                    && GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER)==GL30.GL_FRAMEBUFFER_COMPLETE
                    && GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,
                        GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE)==depthType
                    && GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,
                        GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME)==depthName;
        }
        private int attachment(int parameter) {
            return GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,parameter);
        }
    }
    /** No automatic hook provided. Unknown/mismatched target releases everything without drawing. */
    public static void present(FrameTarget target) {
        RenderSystem.assertOnRenderThread();
        try {
            if(!accepting() || !NativeWorldRenderBridge.finalPassReady(admittedPipeline) || active!=null || target==null || !target.matches() || PENDING.isEmpty()){invalidTarget++;return;}
            Matrix4f projection=new Matrix4f(RenderSystem.getProjectionMatrix());
            VertexSorting sorting=RenderSystem.getVertexSorting();
            float[] color=RenderSystem.getShaderColor().clone();
            double[] range=new double[2]; GL11.glGetDoublev(GL11.GL_DEPTH_RANGE,range);
            var view=RenderSystem.getModelViewStack(); view.pushPose();
            try(NativeGlState saved=new NativeGlState()) {
                for(Command cmd:PENDING) {
                    if(!cmd.valid() || !Arrays.equals(cmd.viewport,target.viewport)){skipped++;continue;}
                    RenderSystem.setProjectionMatrix(cmd.projection,cmd.sorting);
                    view.last().pose().set(cmd.view); RenderSystem.applyModelViewMatrix();
                    RenderSystem.setShaderColor(cmd.color[0],cmd.color[1],cmd.color[2],cmd.color[3]);
                    GL11.glDepthRange(cmd.range[0],cmd.range[1]);
                    try {
                        cmd.type.setupRenderState();
                        if(!NativeWorldRenderBridge.finalPassReady(admittedPipeline)
                                || !target.matches() || !GL11.glIsEnabled(GL11.GL_DEPTH_TEST)) return;
                        cmd.draw();drawn++;
                    }
                    finally {cmd.type.clearRenderState();}
                }
            } finally {
                BufferUploader.invalidate(); view.popPose(); RenderSystem.applyModelViewMatrix();
                RenderSystem.setProjectionMatrix(projection,sorting);
                RenderSystem.setShaderColor(color[0],color[1],color[2],color[3]); GL11.glDepthRange(range[0],range[1]);
            }
        } finally {cancel();}
    
    }
    public static final class Capture implements AutoCloseable {
        private final Object owner, level;
        private final Player holder;
        private final ItemStack stack, contents;
        private final InteractionHand hand;
        private final BooleanSupplier ownerAlive;
        private final long frame, epoch;
        private final Camera camera;
        private final Entity cameraEntity;
        private final CameraType cameraType;
        private final net.minecraft.world.phys.Vec3 cameraPosition;
        private final Quaternionf cameraRotation;
        private final Source source;
        private final List<Command> commands=new ArrayList<>();
        private boolean closed;
        private Capture(Object owner,Player holder,ItemStack stack,InteractionHand hand,BooleanSupplier ownerAlive) {
            Minecraft mc=Minecraft.getInstance();
            this.owner=owner; this.holder=holder; this.stack=stack; this.contents=stack.copy(); this.hand=hand;
            this.ownerAlive=ownerAlive; level=mc.level; frame=NativeWorldLatePass.frame; epoch=NativeWorldLatePass.epoch;
            camera=mc.gameRenderer.getMainCamera(); cameraEntity=mc.getCameraEntity(); cameraType=mc.options.getCameraType();
            cameraPosition=camera.getPosition(); cameraRotation=new Quaternionf(camera.rotation()); source=new Source(this);
        }
        private boolean valid() {
            Minecraft mc=Minecraft.getInstance();
            return owner!=null && ownerAlive.getAsBoolean() && epoch==NativeWorldLatePass.epoch
                    && frame==NativeWorldLatePass.frame && frame==BloomPostProcessor.currentFrameId()
                    && level!=null && level==mc.level && holder.level()==level && holder.isAlive() && !holder.isRemoved()
                    && holder.getItemInHand(hand)==stack && !stack.isEmpty() && ItemStack.matches(contents,stack)
                    && camera==mc.gameRenderer.getMainCamera() && cameraEntity!=null && cameraEntity==mc.getCameraEntity()
                    && cameraType==mc.options.getCameraType() && cameraPosition.equals(camera.getPosition())
                    && cameraRotation.equals(camera.rotation()) && !ScreenRenderTracker.isRenderingScreen();
        }
        private void ensureOpen() {
            RenderSystem.assertOnRenderThread();
            if(closed || active!=this || !accepting() || !valid()) throw new IllegalStateException("Expired world capture");
        }
        public MultiBufferSource.BufferSource buffers() {ensureOpen(); return source;}
        public void enqueue() {
            ensureOpen(); source.endBatch(); queued+=commands.size(); PENDING.addAll(commands); commands.clear(); closed=true; active=null;
        }
        @Override public void close() {
            RenderSystem.assertOnRenderThread(); if(closed) return;
            try {source.abort();}
            finally {
                for(Command cmd:commands) {
                    vertices-=cmd.vertexCount;
                    if(cmd.gpu==null) cpuVertices-=cmd.vertexCount;
                    if(cmd.palette!=null) paletteBytes-=(long)cmd.palette.capacity()*Float.BYTES;
                    cmd.release();
                }
                commands.clear(); closed=true; if(active==this) active=null;
            }
        }
    }
    private static final class Source extends MultiBufferSource.BufferSource implements NativeVertexBatch.UnextendedSource {
        private final Capture capture;
        private Command building;
        private int reserved=-1;
        private Source(Capture capture) {super(BUILDER,Map.of()); this.capture=capture;}
        @Override public VertexConsumer getBuffer(RenderType type) {
            capture.ensureOpen();
            if(building!=null && building.type==type) return BUILDER;
            if(building!=null) throw new IllegalStateException("World batch must be reserved separately");
            if(reserved<0 || type.format()!=DefaultVertexFormat.NEW_ENTITY || type.mode()!=VertexFormat.Mode.QUADS)
                throw new IllegalStateException("World CPU batch missing bounded reservation/layout");
            building=new Command(capture,type); beginNative(type); return BUILDER;
        }
        @Override public boolean supportsNativeBatch(RenderType type,VertexConsumer out) {
            return NATIVE_BEGIN!=null && active==capture && !capture.closed && building!=null
                    && building.type==type && out==BUILDER && BUILDER.building();
        }
        @Override public void endLastBatch() {endBatch();}
        @Override public void endBatch(RenderType type) {if(building!=null && building.type==type) endBatch();}
        @Override public void endBatch() {
            capture.ensureOpen(); if(building==null) return;
            Command cmd=building;
            if(NativeMaterialRenderTypes.requiresSorting(cmd.type)) BUILDER.setQuadSorting(cmd.sorting);
            cmd.buffer=BUILDER.endOrDiscardIfEmpty(); building=null;
            int expected=reserved; reserved=-1;
            if(cmd.buffer==null) return;
            cmd.vertexCount=cmd.buffer.drawState().vertexCount();
            if(cmd.vertexCount!=expected) {cmd.release(); throw new IllegalStateException("World CPU reservation mismatch");}
            capture.commands.add(cmd); vertices+=cmd.vertexCount; cpuVertices+=cmd.vertexCount;
        }
        private void abort() {building=null; reserved=-1; if(BUILDER.building()) BUILDER.end().release();}
    }
    private static final class Command {
        private final Capture capture;
        private final RenderType type;
        private final Matrix4f projection=new Matrix4f(RenderSystem.getProjectionMatrix());
        private final Matrix4f view=new Matrix4f(RenderSystem.getModelViewMatrix());
        private final VertexSorting sorting=RenderSystem.getVertexSorting();
        private final float[] color=RenderSystem.getShaderColor().clone();
        private final int[] viewport=new int[4];
        private final double[] range=new double[2];
        private int vertexCount;
        private BufferBuilder.RenderedBuffer buffer;
        private NativeGpuMesh gpu;
        private FloatBuffer palette;
        private Command(Capture capture,RenderType type) {
            this.capture=capture; this.type=type;
            GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport); GL11.glGetDoublev(GL11.GL_DEPTH_RANGE,range);
        }
        private boolean valid() {
            return capture.valid() && projection.isFinite() && view.isFinite()
                    && Float.isFinite(color[0]) && Float.isFinite(color[1]) && Float.isFinite(color[2]) && Float.isFinite(color[3])
                    && Double.isFinite(range[0]) && Double.isFinite(range[1])
                    && range[0]>=0 && range[1]<=1 && range[0]<=range[1] && (gpu==null || !gpu.isInvalid());
        }
        private void draw() {
            if(gpu!=null) {gpu.draw(palette.asReadOnlyBuffer()); gpuDrawn++;return;}
            if(buffer==null) return;
            VertexBuffer vbo=buffer.drawState().format().getImmediateDrawVertexBuffer();
            if(vbo.isInvalid()) throw new IllegalStateException("Invalid world VBO");
            BufferUploader.invalidate(); vbo.bind();
            BufferBuilder.RenderedBuffer uploaded=buffer; buffer=null;
            // VertexBuffer.upload owns release in finally, including upload exceptions.
            vbo.upload(uploaded);
            vbo.drawWithShader(RenderSystem.getModelViewMatrix(),RenderSystem.getProjectionMatrix(),RenderSystem.getShader());cpuDrawn++;
        }
        private void release() {
            gpu=null;
            if(palette!=null) {FloatBuffer owned=palette; palette=null; MemoryUtil.memFree(owned);}
            if(buffer!=null) {BufferBuilder.RenderedBuffer owned=buffer; buffer=null; owned.release();}
        }
    }
}
