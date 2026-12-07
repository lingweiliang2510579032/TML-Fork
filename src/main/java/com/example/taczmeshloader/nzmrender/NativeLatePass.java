package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.client.RenderedHand;
import com.example.taczmeshloader.render.BloomPostProcessor;
import com.example.taczmeshloader.render.FxSourceShader;
import com.example.taczmeshloader.render.GpuStageTimer;
import com.example.taczmeshloader.render.OculusStateGuard;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.WeakHashMap;

/** Render-thread-only first-person material commands, consumed after Oculus final (or hand pass) and before FX. */
@net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid = "taczmeshloader", value = net.minecraftforge.api.distmarker.Dist.CLIENT)
public final class NativeLatePass {
    private static final int MAX_BATCHES = 256;
    private static final long MAX_VERTICES = 2_000_000;
    private static final int MAX_HAND_DEPTH_FLOATS = 6 * 65536;
    private static final ResourceLocation WHITE_LOC = new ResourceLocation("taczmeshloader", "textures/fx/procedural_white.png");
    private static final Matrix4f IDENTITY_LIGHT_POSE = new Matrix4f();

    // RenderedBuffer stores an offset into its builder, not a borrowed view into mesh.pose().
    // Never clear/discard this builder while a command still owns a RenderedBuffer.
    private static final BufferBuilder BUILDER = new BufferBuilder(65536);
    private static final BufferBuilder TEE_DUMMY_BUILDER = new BufferBuilder(256);
    private static final Method NATIVE_BEGIN = nativeBegin();
    private static final List<Command> PENDING = new ArrayList<>();
    private static Capture active;
    private static Object latestOwner;
    private static long vertices;
    private static boolean gpuProbe = true;
    private static long gpuQueued, gpuDraws, gpuDrawVertices;

    // Deferred 1P hand execution (when Shaders OFF) and depth-only tee replay (when Shaders ON)
    private static DeferredHandTask deferredHands;
    private static final HandDepthTeeSource HAND_DEPTH_TEE = new HandDepthTeeSource();
    private static final Map<ResourceLocation, FloatArrayBucket> HAND_DEPTH_BUCKETS = new LinkedHashMap<>();
    private static long handDepthFrame;
    private static Matrix4f handDepthProj;
    private static Matrix4f handDepthModelView;
    private static VertexSorting handDepthSorting;
    private static final int[] handDepthViewport = new int[4];
    private static final double[] handDepthRange = new double[2];
    private static int handDepthTotalFloats;
    private static final Map<RenderType, ResourceLocation> RENDER_TYPE_TEXTURES =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static Method emptyTexCutoutMethod;
    private static boolean emptyTexMethodResolved;

    public static void setGpuForProbe(boolean enabled) {
        RenderSystem.assertOnRenderThread();
        cancel();
        gpuProbe = enabled;
    }

    public static long[] gpuCounters() {
        return new long[]{gpuProbe ? 1 : 0, gpuQueued, gpuDraws, gpuDrawVertices};
    }

    public static boolean acceptsGpu(MultiBufferSource.BufferSource source) {
        return gpuProbe && active != null && !active.closed && active.source == source
                && com.example.taczmeshloader.nzmrender.material.NativeGpuMaterialShaders.ready();
    }

    public static void captureGpu(MultiBufferSource.BufferSource source, RenderType type,
                                  com.example.taczmeshloader.nzmrender.material.NativeGpuMesh mesh, java.nio.FloatBuffer palette) {/*123:FPP_COMMAND_LIFECYCLE:CaptureGpuOpen:BEGIN*/
        boolean fppFiltered = mesh != null && mesh.isFppFilteredForWitness123();
        if (fppFiltered) NativeFppCommandLifecycle123.attempt();
        try {
/*123:FPP_COMMAND_LIFECYCLE:CaptureGpuOpen:END*/
            RenderSystem.assertOnRenderThread();
            if (!acceptsGpu(source) || mesh.isInvalid()) throw new IllegalStateException("GPU capture scope expired");
            active.ensureOpen();
            active.source.endBatch();
            if (PENDING.size() + active.commands.size() >= MAX_BATCHES)
                throw new IllegalStateException("NZM late batch limit exceeded");
            int equivalentVertices = Math.multiplyExact(mesh.vertexCount() / 3, 4);
            if (vertices + equivalentVertices > MAX_VERTICES)
                throw new IllegalStateException("NZM late vertex limit exceeded");
            Command command = new Command(active, Objects.requireNonNull(type));
            command.gpu = mesh;
            command.palette = palette.asReadOnlyBuffer();
            command.vertexCount = equivalentVertices;
            active.commands.add(command);
            vertices += equivalentVertices;
            gpuQueued++;/*123:FPP_COMMAND_LIFECYCLE:Owned:BEGIN*/
            if (fppFiltered) {
                command.fppTracked = true;
                NativeFppCommandLifecycle123.captured();
            }
/*123:FPP_COMMAND_LIFECYCLE:Owned:END*/
        /*123:FPP_COMMAND_LIFECYCLE:CaptureGpuClose:BEGIN*/
        } catch (RuntimeException | Error fppFailure) {
            if (fppFiltered) NativeFppCommandLifecycle123.rejected();
            throw fppFailure;
        }
/*123:FPP_COMMAND_LIFECYCLE:CaptureGpuClose:END*/
    }

    private NativeLatePass() {}

    private static Method nativeBegin() {
        try {
            return BufferBuilder.class.getMethod("iris$beginWithoutExtending", VertexFormat.Mode.class, VertexFormat.class);
        } catch (NoSuchMethodException absent) {
            return null;
        }
    }

    /** These commands use our own shader after Oculus final, never the shader-pack entity attributes. */
    private static void beginNative(RenderType type) {
        beginNative(type.mode(), type.format());
    }

    private static void beginNative(VertexFormat.Mode mode, VertexFormat format) {
        if (NATIVE_BEGIN == null) {
            BUILDER.begin(mode, format);
            return;
        }
        try {
            NATIVE_BEGIN.invoke(BUILDER, mode, format);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot begin NZM native vertex buffer", failure);
        }
    }

    /** Schedules 1P hands to render directly in present() right after depth clear under 45-deg weapon projection. */
    public static void deferHands(Object owner, ItemStack stack, Runnable drawTask) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(stack, "stack");
        Objects.requireNonNull(drawTask, "drawTask");
        latestOwner = owner;
        deferredHands = new DeferredHandTask(owner, stack, drawTask);
    }

    /** True if {@code owner} already queued deferred 1P commands/hands for the current frame. */
    public static boolean hasPendingFor(Object owner) {
        return owner != null && owner == latestOwner && (!PENDING.isEmpty() || deferredHands != null);
    }

    /** Wraps the active BufferSource during gbuffers_hand (Shaders ON) to tee arm vertices for depth-only prepass. */
    static MultiBufferSource beginHandDepthTee(MultiBufferSource.BufferSource delegate) {
        RenderSystem.assertOnRenderThread();
        long curFrame = BloomPostProcessor.currentFrameId();
        if (handDepthFrame != curFrame || handDepthProj == null) {
            clearHandDepth();
            handDepthFrame = curFrame;
            handDepthProj = new Matrix4f(RenderSystem.getProjectionMatrix());
            handDepthModelView = new Matrix4f(RenderSystem.getModelViewMatrix());
            handDepthSorting = RenderSystem.getVertexSorting();
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, handDepthViewport);
            GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, handDepthRange);
        }
        HAND_DEPTH_TEE.attach(delegate);
        return HAND_DEPTH_TEE;
    }

    static void endHandDepthTee() {
        HAND_DEPTH_TEE.detach();
    }

    private static void clearHandDepth() {
        HAND_DEPTH_TEE.detach();
        for (FloatArrayBucket bucket : HAND_DEPTH_BUCKETS.values()) {
            bucket.size = 0;
        }
        handDepthTotalFloats = 0;
        handDepthFrame = 0;
        handDepthProj = null;
        handDepthModelView = null;
        handDepthSorting = null;
    }

    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void beforeGui(net.minecraftforge.client.event.RenderGuiEvent.Pre event) {
        // The final hook precedes GUI. Anything still pending missed its frame and must be released.
        if (!PENDING.isEmpty() || deferredHands != null || handDepthTotalFloats > 0) cancel();
    }

    /** Use only from the local FIRST_PERSON, non-shadow, non-GUI material branch. */
    public static Capture begin(Object owner, ItemStack stack) {
        RenderSystem.assertOnRenderThread();
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(stack, "stack");
        if (active != null) throw new IllegalStateException("Nested NZM late capture");
        Minecraft mc = Minecraft.getInstance();
        if (latestOwner != owner || (!PENDING.isEmpty() && !PENDING.get(0).valid(mc))) cancel();
        latestOwner = owner;
        active = new Capture(owner, stack);
        return active;
    }

    /** The concrete BufferSource is accepted unchanged by NativeSkeletalMesh.renderMaterials. */
    public static MultiBufferSource.BufferSource captureBufferSource() {
        RenderSystem.assertOnRenderThread();
        if (active == null) throw new IllegalStateException("No NZM late capture");
        return active.buffers();
    }

    /** Abort on resource reload, disconnect, abandoned hand pass, or a cancelled render frame. */
    public static void cancel() {
        RenderSystem.assertOnRenderThread();
        if (active != null) active.close();
        for (Command command : PENDING) command.release();
        PENDING.clear();
        deferredHands = null;
        clearHandDepth();
        vertices = 0;
        latestOwner = null;
    }

    /** Once per frame, after shader-pack final (or hand pass), before external FX. No FBO is rebound. */
    public static void present() {/*123:FPP_COMMAND_LIFECYCLE:PresentOpen:BEGIN*/
        Command fppCurrent = null;
        try {
/*123:FPP_COMMAND_LIFECYCLE:PresentOpen:END*/
            int[] fppPrior = com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.stateBefore();
            try {
                long nzmWorkStarted = com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();
                int nzmPreviousPass = nzmWorkStarted != 0 ? com.example.taczmeshloader.nzmrender.NativeWorkTiming.enter(true) : -1;
                try {
                    RenderSystem.assertOnRenderThread();
                    if (active != null) {
                        cancel();
                        return;
                    }
                    if (PENDING.isEmpty() && deferredHands == null && handDepthTotalFloats == 0) return;

                    OculusStateGuard.ensureUnlockedForComposite();
                    int gpuTimerTok = GpuStageTimer.push(GpuStageTimer.Stage.NZM_GUN);
                    try {
                        Minecraft mc = Minecraft.getInstance();
                        Matrix4f projection = new Matrix4f(RenderSystem.getProjectionMatrix());
                        VertexSorting sorting = RenderSystem.getVertexSorting();
                        float[] color = RenderSystem.getShaderColor().clone();
                        double[] previousDepthRange = new double[2];
                        GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, previousDepthRange);
                        var modelView = RenderSystem.getModelViewStack();
                        modelView.pushPose();
                        try (NativeGlState saved = new NativeGlState()) {
                            GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
                            // Clear world/hand depth before replaying 1P late meshes and FX so world blocks or
                            // shader depth compression never clip Scorpion viewmodel particles.
                            RenderSystem.depthMask(true);
                            GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
                            int[] viewport = new int[4];
                            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);

                            // 1. Render deferred 1P hands once under 45-deg weapon projection right after depth clear
                            if (deferredHands != null) {
                                DeferredHandTask hands = deferredHands;
                                deferredHands = null;
                                if (hands.valid(mc) && Arrays.equals(viewport, hands.viewport)) {
                                    OculusStateGuard.ensureUnlockedForComposite();
                                    RenderSystem.colorMask(true, true, true, true);
                                    GL30.glColorMaski(0, true, true, true, true);
                                    RenderSystem.enableDepthTest();
                                    RenderSystem.depthFunc(GL11.GL_LEQUAL);
                                    RenderSystem.depthMask(true);
                                    RenderSystem.setProjectionMatrix(hands.projection, hands.sorting);
                                    modelView.last().pose().set(hands.modelView);
                                    RenderSystem.applyModelViewMatrix();
                                    GL11.glDepthRange(hands.depthRange[0], hands.depthRange[1]);
                                    RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                                    com.mojang.blaze3d.platform.Lighting.setupLevel(IDENTITY_LIGHT_POSE);
                                    mc.gameRenderer.overlayTexture().setupOverlayColor();
                                    mc.gameRenderer.lightTexture().turnOnLightLayer();
                                    try {
                                        hands.drawTask.run();
                                        mc.renderBuffers().bufferSource().endBatch();
                                    } finally {
                                        mc.gameRenderer.overlayTexture().teardownOverlayColor();
                                        mc.gameRenderer.lightTexture().turnOffLightLayer();
                                        GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
                                    }
                                }
                            } else if (handDepthTotalFloats >= 24
                                    && handDepthProj != null
                                    && handDepthFrame == BloomPostProcessor.currentFrameId()
                                    && Arrays.equals(viewport, handDepthViewport)) {
                                replayHandDepthPrepass(modelView, saved);
                            }

                            // 2. Replay queued weapon, inspection character, and FX commands against clean hand+gun depth
                            for (Command command : PENDING) {
                                if (!command.valid(mc) || !Arrays.equals(viewport, command.viewport)) /*123:FPP_COMMAND_LIFECYCLE:InvalidOpen:BEGIN*/ {
                                    command.fppDiscard(3);/*123:FPP_COMMAND_LIFECYCLE:InvalidOpen:END*/
                                    continue;/*123:FPP_COMMAND_LIFECYCLE:InvalidClose:BEGIN*/
                                }
                                fppCurrent = command;/*123:FPP_COMMAND_LIFECYCLE:InvalidClose:END*/
                                RenderSystem.setProjectionMatrix(command.projection, command.sorting);
                                modelView.last().pose().set(command.modelView);
                                RenderSystem.applyModelViewMatrix();
                                GL11.glDepthRange(command.depthRange[0], command.depthRange[1]);
                                float[] c = command.color;
                                RenderSystem.setShaderColor(c[0], c[1], c[2], c[3]);
                                try {
                                    // Material RenderType retains immutable bounds/state and binds uniforms here.
                                    command.type.setupRenderState();
                                    command.draw();
                                } finally {
                                    command.type.clearRenderState();
                                }/*123:FPP_COMMAND_LIFECYCLE:CurrentClear:BEGIN*/
                                fppCurrent = null;/*123:FPP_COMMAND_LIFECYCLE:CurrentClear:END*/
                            }
/*123:FPP_COMMAND_LIFECYCLE:PreReleaseFailure:BEGIN*/
                        } catch (RuntimeException | Error fppFailure) {
                            if (fppCurrent != null) fppCurrent.fppFailure();
                            for (Command command : PENDING) command.fppDiscard(4);
                            throw fppFailure;
/*123:FPP_COMMAND_LIFECYCLE:PreReleaseFailure:END*/
                        } finally {
                            // NativeGlState also invalidates before restoring its saved VAO.
                            BufferUploader.invalidate();
                            modelView.popPose();
                            RenderSystem.applyModelViewMatrix();
                            RenderSystem.setProjectionMatrix(projection, sorting);
                            RenderSystem.setShaderColor(color[0], color[1], color[2], color[3]);
                            GL11.glDepthRange(previousDepthRange[0], previousDepthRange[1]);
                            cancel();
                            OculusStateGuard.resetVanillaBlendModeCache();
                        }
                    } finally {
                        GpuStageTimer.pop(gpuTimerTok);
                    }
                } finally {
                    com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(9, nzmWorkStarted);
                    com.example.taczmeshloader.nzmrender.NativeWorkTiming.leave(nzmPreviousPass);
                }
            } finally {
                com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.stateAfter(fppPrior, "present");
            }
/*123:FPP_COMMAND_LIFECYCLE:PresentClose:BEGIN*/
        } catch (RuntimeException | Error fppFailure) {
            NativeFppCommandLifecycle123.presentFailed();
            if (fppCurrent != null) fppCurrent.fppFailure();
            for (Command command : PENDING) command.fppDiscard(4);
            throw fppFailure;
        }
/*123:FPP_COMMAND_LIFECYCLE:PresentClose:END*/
    }

    private static void replayHandDepthPrepass(com.mojang.blaze3d.vertex.PoseStack modelView, NativeGlState saved) {
        ShaderInstance depthShader = FxSourceShader.get(false, FxSourceShader.HAND_DEPTH_PREPASS, 1f, 1f, false);
        if (depthShader == null) return;
        VertexBuffer vbo = DefaultVertexFormat.NEW_ENTITY.getImmediateDrawVertexBuffer();
        if (vbo.isInvalid()) return;

        RenderSystem.setProjectionMatrix(handDepthProj, handDepthSorting);
        modelView.last().pose().set(handDepthModelView);
        RenderSystem.applyModelViewMatrix();
        GL11.glDepthRange(handDepthRange[0], handDepthRange[1]);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.disableBlend();
        RenderSystem.colorMask(false, false, false, false);
        try {
            for (var entry : HAND_DEPTH_BUCKETS.entrySet()) {
                FloatArrayBucket bucket = entry.getValue();
                int quadFloats = (bucket.size / 24) * 24;
                if (quadFloats == 0) continue;
                RenderSystem.setShaderTexture(0, entry.getKey());
                ShaderInstance applied = FxSourceShader.get(false, FxSourceShader.HAND_DEPTH_PREPASS, 1f, 1f, false);
                if (applied == null) continue;
                beginNative(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
                float[] d = bucket.data;
                for (int i = 0; i < quadFloats; i += 6) {
                    BUILDER.vertex(d[i], d[i + 1], d[i + 2],
                            1f, 1f, 1f, d[i + 5],
                            d[i + 3], d[i + 4],
                            33, 16,
                            0f, 0f, 1f);
                }
                BufferBuilder.RenderedBuffer rendered = BUILDER.endOrDiscardIfEmpty();
                if (rendered == null) continue;
                BufferUploader.invalidate();
                vbo.bind();
                vbo.upload(rendered);
                vbo.drawWithShader(handDepthModelView, handDepthProj, applied);
            }
        } finally {
            RenderSystem.colorMask(saved.colorMask[0], saved.colorMask[1], saved.colorMask[2], saved.colorMask[3]);
        }
    }

    private static final class DeferredHandTask {
        final Object owner, world, player;
        final ItemStack stack, contents;
        final long frame;
        final Matrix4f projection, modelView;
        final VertexSorting sorting;
        final int[] viewport = new int[4];
        final double[] depthRange = new double[2];
        final Runnable drawTask;

        DeferredHandTask(Object owner, ItemStack stack, Runnable drawTask) {
            Minecraft mc = Minecraft.getInstance();
            this.owner = owner;
            this.stack = stack;
            this.contents = stack.copy();
            this.world = mc.level;
            this.player = mc.player;
            this.frame = BloomPostProcessor.currentFrameId();
            this.projection = new Matrix4f(RenderSystem.getProjectionMatrix());
            this.modelView = new Matrix4f(RenderSystem.getModelViewMatrix());
            this.sorting = RenderSystem.getVertexSorting();
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, depthRange);
            this.drawTask = drawTask;
        }

        boolean valid(Minecraft mc) {
            return projection.isFinite() && modelView.isFinite() && frame != 0 && frame == BloomPostProcessor.currentFrameId()
                    && owner == latestOwner && world != null && world == mc.level
                    && player != null && player == mc.player && mc.getCameraEntity() == player
                    && mc.options.getCameraType().isFirstPerson() && !ScreenRenderTracker.isRenderingScreen()
                    && !stack.isEmpty() && RenderedHand.stack() == stack && ItemStack.matches(contents, stack);
        }
    }

    private static final class FloatArrayBucket {
        float[] data = new float[6 * 256];
        int size;

        void pushVertex(float x, float y, float z, float u, float v, float a) {
            if (handDepthTotalFloats + 6 > MAX_HAND_DEPTH_FLOATS) return;
            if (size + 6 > data.length) {
                data = Arrays.copyOf(data, Math.min(MAX_HAND_DEPTH_FLOATS, data.length * 2));
            }
            data[size++] = x;
            data[size++] = y;
            data[size++] = z;
            data[size++] = u;
            data[size++] = v;
            data[size++] = a;
            handDepthTotalFloats += 6;
        }
    }

    private static ResourceLocation resolveRenderTypeTexture(RenderType type) {
        if (type == null) return WHITE_LOC;
        ResourceLocation cached = RENDER_TYPE_TEXTURES.get(type);
        if (cached != null) return cached;
        ResourceLocation resolved = extractTextureReflective(type);
        RENDER_TYPE_TEXTURES.put(type, resolved);
        return resolved;
    }

    private static ResourceLocation extractTextureReflective(RenderType type) {
        try {
            if (!emptyTexMethodResolved) {
                emptyTexMethodResolved = true;
                for (Method m : RenderStateShard.EmptyTextureStateShard.class.getDeclaredMethods()) {
                    if (m.getParameterCount() == 0 && Optional.class.isAssignableFrom(m.getReturnType())) {
                        m.setAccessible(true);
                        emptyTexCutoutMethod = m;
                        break;
                    }
                }
            }
            if (emptyTexCutoutMethod == null) return WHITE_LOC;
            for (Class<?> c = type.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    Object stateObj = f.get(type);
                    if (stateObj == null) continue;
                    if (stateObj instanceof RenderStateShard.EmptyTextureStateShard shard) {
                        Optional<?> opt = (Optional<?>) emptyTexCutoutMethod.invoke(shard);
                        if (opt != null && opt.isPresent() && opt.get() instanceof ResourceLocation rl) return rl;
                    }
                    for (Class<?> sc = stateObj.getClass(); sc != null && sc != Object.class; sc = sc.getSuperclass()) {
                        for (Field sf : sc.getDeclaredFields()) {
                            if (java.lang.reflect.Modifier.isStatic(sf.getModifiers())) continue;
                            if (RenderStateShard.EmptyTextureStateShard.class.isAssignableFrom(sf.getType())) {
                                sf.setAccessible(true);
                                Object shard = sf.get(stateObj);
                                if (shard != null) {
                                    Optional<?> opt = (Optional<?>) emptyTexCutoutMethod.invoke(shard);
                                    if (opt != null && opt.isPresent() && opt.get() instanceof ResourceLocation rl) {
                                        return rl;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return WHITE_LOC;
    }

    private static final class HandDepthTeeSource extends MultiBufferSource.BufferSource {
        private MultiBufferSource.BufferSource delegate;
        private final TeeVertexConsumer tee = new TeeVertexConsumer();

        HandDepthTeeSource() {
            super(TEE_DUMMY_BUILDER, Map.of());
        }

        void attach(MultiBufferSource.BufferSource delegate) {
            this.delegate = delegate;
        }

        void detach() {
            this.delegate = null;
            this.tee.reset();
        }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            if (delegate == null) throw new IllegalStateException("HandDepthTeeSource not attached");
            VertexConsumer real = delegate.getBuffer(type);
            VertexFormat.Mode mode = type.mode();
            if (mode != VertexFormat.Mode.QUADS && mode != VertexFormat.Mode.TRIANGLES) {
                return real;
            }
            ResourceLocation tex = resolveRenderTypeTexture(type);
            FloatArrayBucket bucket = HAND_DEPTH_BUCKETS.computeIfAbsent(tex, k -> new FloatArrayBucket());
            tee.bind(real, bucket, mode == VertexFormat.Mode.TRIANGLES);
            return tee;
        }

        @Override
        public void endLastBatch() {
            if (delegate != null) delegate.endLastBatch();
        }

        @Override
        public void endBatch() {
            if (delegate != null) delegate.endBatch();
        }

        @Override
        public void endBatch(RenderType type) {
            if (delegate != null) delegate.endBatch(type);
        }
    }

    private static final class TeeVertexConsumer implements VertexConsumer {
        private VertexConsumer delegate;
        private FloatArrayBucket bucket;
        private boolean trianglesMode;
        private int triCount;
        private float vx, vy, vz, vu, vv, va = 1f;
        private boolean hasPos;

        void bind(VertexConsumer delegate, FloatArrayBucket bucket, boolean trianglesMode) {
            this.delegate = delegate;
            this.bucket = bucket;
            this.trianglesMode = trianglesMode;
            this.triCount = 0;
            this.hasPos = false;
            this.va = 1f;
        }

        void reset() {
            this.delegate = null;
            this.bucket = null;
            this.triCount = 0;
            this.hasPos = false;
        }

        private void record(float x, float y, float z, float u, float v, float a) {
            if (bucket == null) return;
            bucket.pushVertex(x, y, z, u, v, a);
            if (trianglesMode && ++triCount == 3) {
                triCount = 0;
                bucket.pushVertex(x, y, z, u, v, a);
            }
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            this.vx = (float) x;
            this.vy = (float) y;
            this.vz = (float) z;
            this.hasPos = true;
            delegate.vertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            this.va = (a & 0xFF) / 255f;
            delegate.color(r, g, b, a);
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            this.vu = u;
            this.vv = v;
            delegate.uv(u, v);
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            delegate.overlayCoords(u, v);
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            delegate.uv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            delegate.normal(x, y, z);
            return this;
        }

        @Override
        public void endVertex() {
            if (hasPos) {
                record(vx, vy, vz, vu, vv, va);
                hasPos = false;
                va = 1f;
            }
            delegate.endVertex();
        }

        @Override
        public void defaultColor(int r, int g, int b, int a) {
            delegate.defaultColor(r, g, b, a);
        }

        @Override
        public void unsetDefaultColor() {
            delegate.unsetDefaultColor();
        }

        @Override
        public void vertex(float x, float y, float z, float r, float g, float b, float a,
                           float u, float v, int packedOverlay, int packedLight, float nx, float ny, float nz) {
            record(x, y, z, u, v, a);
            delegate.vertex(x, y, z, r, g, b, a, u, v, packedOverlay, packedLight, nx, ny, nz);
        }
    }

    /** Transaction: enqueue only after all intended renderMaterials calls succeed; close aborts otherwise. */
    public static final class Capture implements AutoCloseable {
        private final Object owner;
        private final ItemStack stack;
        private final CapturingSource source;
        private final List<Command> commands = new ArrayList<>();
        private boolean closed;

        private Capture(Object owner, ItemStack stack) {
            this.owner = owner;
            this.stack = stack;
            source = new CapturingSource(this);
        }

        public MultiBufferSource.BufferSource buffers() {
            ensureOpen();
            return source;
        }

        public void enqueue() {/*123:FPP_COMMAND_LIFECYCLE:EnqueueOpen:BEGIN*/
            try {
/*123:FPP_COMMAND_LIFECYCLE:EnqueueOpen:END*/
                ensureOpen();
                source.endBatch();
                PENDING.addAll(commands);/*123:FPP_COMMAND_LIFECYCLE:Submit:BEGIN*/
                for (Command command : commands) command.fppSubmit();
/*123:FPP_COMMAND_LIFECYCLE:Submit:END*/
                commands.clear();
                closed = true;
                active = null;
            /*123:FPP_COMMAND_LIFECYCLE:EnqueueClose:BEGIN*/
            } catch (RuntimeException | Error fppFailure) {
                boolean fppAny = false;
                for (Command command : commands) {
                    if (command.fppTracked && !command.fppReleased) fppAny = true;
                    command.fppFailure();
                    command.fppDiscard(5);
                }
                if (fppAny) NativeFppCommandLifecycle123.enqueueFailed();
                throw fppFailure;
            }
/*123:FPP_COMMAND_LIFECYCLE:EnqueueClose:END*/
        }

        private void ensureOpen() {
            RenderSystem.assertOnRenderThread();
            if (closed || active != this) throw new IllegalStateException("Closed NZM late capture");
        }

        @Override
        public void close() {
            RenderSystem.assertOnRenderThread();
            if (closed) return;
            try {
                source.abort();
            } finally {
                for (Command command : commands) {
/*123:FPP_COMMAND_LIFECYCLE:CaptureClose:BEGIN*/
                    command.fppDiscard(1);
/*123:FPP_COMMAND_LIFECYCLE:CaptureClose:END*/
                    vertices -= command.vertexCount;
                    command.release();
                }
                commands.clear();
                closed = true;
                if (active == this) active = null;
            }
        }
    }

    /** A private source prevents vanilla/Oculus shared buffers from receiving these vertices. */
    private static final class CapturingSource extends MultiBufferSource.BufferSource implements com.example.taczmeshloader.nzmrender.material.NativeVertexBatch.UnextendedSource {
        private final Capture capture;
        private Command building;

        private CapturingSource(Capture capture) {
            super(BUILDER, Map.of());
            this.capture = capture;
        }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            capture.ensureOpen();
            if (building != null && building.type == type) return BUILDER;
            endBatch();
            if (PENDING.size() + capture.commands.size() >= MAX_BATCHES)
                throw new IllegalStateException("NZM late batch limit exceeded");
            building = new Command(capture, Objects.requireNonNull(type));
            beginNative(type);
            building.nativeBatchReady = true;
            return BUILDER;
        }

        @Override
        public boolean supportsNativeBatch(RenderType type, VertexConsumer out) {
            return RenderSystem.isOnRenderThread() && NATIVE_BEGIN != null
                    && !capture.closed && active == capture
                    && building != null && building.nativeBatchReady
                    && type != null && building.type == type && out == BUILDER && BUILDER.building()
                    && type.format() == DefaultVertexFormat.NEW_ENTITY
                    && type.mode() == VertexFormat.Mode.QUADS;
        }

        @Override
        public void endLastBatch() {
            endBatch();
        }

        @Override
        public void endBatch(RenderType type) {
            capture.ensureOpen();
            if (building != null && building.type == type) endBatch();
        }

        @Override
        public void endBatch() {
            capture.ensureOpen();
            Command command = building;
            if (command == null) return;
            // Keep building attached until end succeeds so close() can abort an exceptional batch.
            // setQuadSorting snapshots quad centres immediately. All vertices must exist first.
            if (command.type.mode() == VertexFormat.Mode.QUADS
                    && com.example.taczmeshloader.nzmrender.material.NativeMaterialRenderTypes.requiresSorting(command.type))
                BUILDER.setQuadSorting(command.sorting);
            BufferBuilder.RenderedBuffer rendered = BUILDER.endOrDiscardIfEmpty();
            building = null;
            if (rendered == null) return;
            command.buffer = rendered;
            command.vertexCount = rendered.drawState().vertexCount();
            if (vertices + command.vertexCount > MAX_VERTICES) {
                command.release();
                throw new IllegalStateException("NZM late vertex limit exceeded");
            }
            capture.commands.add(command);
            vertices += command.vertexCount;
        }

        private void abort() {
            if (building == null) return;
            building = null;
            if (BUILDER.building()) BUILDER.end().release();
        }
    }

    private static final class Command {
        boolean nativeBatchReady;/*123:FPP_COMMAND_LIFECYCLE:CommandFields:BEGIN*/
        // Per-command primitive witness state; never adds a registry/reference owner.
        private boolean fppTracked, fppSubmitted, fppStarted, fppDrawReturned, fppFailed, fppReleased;
        private int fppReleaseReason;
/*123:FPP_COMMAND_LIFECYCLE:CommandFields:END*/
        final Object owner, world, player;
        final ItemStack stack, contents;
        final long frame;
        final RenderType type;
        final Matrix4f projection, modelView;
        final VertexSorting sorting;
        final int[] viewport = new int[4];
        final float[] color;
        final double[] depthRange = new double[2];
        BufferBuilder.RenderedBuffer buffer;
        com.example.taczmeshloader.nzmrender.material.NativeGpuMesh gpu;
        java.nio.FloatBuffer palette;
        int vertexCount;

        Command(Capture capture, RenderType type) {
            Minecraft mc = Minecraft.getInstance();
            owner = capture.owner;
            stack = capture.stack;
            contents = stack.copy();
            world = mc.level;
            player = mc.player;
            frame = BloomPostProcessor.currentFrameId();
            this.type = type;
            projection = new Matrix4f(RenderSystem.getProjectionMatrix());
            modelView = new Matrix4f(RenderSystem.getModelViewMatrix());
            sorting = RenderSystem.getVertexSorting();
            color = RenderSystem.getShaderColor().clone();
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, depthRange);
        }

        boolean valid(Minecraft mc) {
            return projection.isFinite() && modelView.isFinite() && frame != 0 && frame == BloomPostProcessor.currentFrameId()
                    && owner == latestOwner && world != null && world == mc.level
                    && player != null && player == mc.player && mc.getCameraEntity() == player
                    && mc.options.getCameraType().isFirstPerson() && !ScreenRenderTracker.isRenderingScreen()
                    && !stack.isEmpty() && RenderedHand.stack() == stack && ItemStack.matches(contents, stack);
        }

        void draw() {
            if (gpu != null) {/*123:FPP_COMMAND_LIFECYCLE:DrawStart:BEGIN*/
                fppDrawing();/*123:FPP_COMMAND_LIFECYCLE:DrawStart:END*/
                gpu.draw(palette);/*123:FPP_COMMAND_LIFECYCLE:DrawReturned:BEGIN*/
                fppDrawn();/*123:FPP_COMMAND_LIFECYCLE:DrawReturned:END*/
                gpuDraws++;
                gpuDrawVertices += gpu.vertexCount();
                return;
            }
            if (buffer == null) return;
            // Bind before ownership transfer: a failing/invalid bind leaves release to the queue.
            VertexBuffer vbo = buffer.drawState().format().getImmediateDrawVertexBuffer();
            if (vbo.isInvalid()) throw new IllegalStateException("Invalid NZM late VBO");
            BufferUploader.invalidate();
            vbo.bind();
            BufferBuilder.RenderedBuffer uploaded = buffer;
            buffer = null;
            // On this render thread a valid VBO cannot close between the check and upload.
            // VertexBuffer.upload releases in its own finally, including upload exceptions.
            vbo.upload(uploaded);
            vbo.drawWithShader(RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        }

/*123:FPP_COMMAND_LIFECYCLE:CommandMethods:BEGIN*/
        private void fppSubmit() {
            if (!fppTracked || fppReleased || fppSubmitted) return;
            fppSubmitted = true;
            NativeFppCommandLifecycle123.submitted();
        }

        private void fppDrawing() {
            if (!fppTracked || fppReleased || fppStarted) return;
            fppStarted = true;
            NativeFppCommandLifecycle123.drawStarted();
        }

        private void fppDrawn() {
            if (!fppTracked || fppReleased || fppDrawReturned) return;
            fppDrawReturned = true;
            NativeFppCommandLifecycle123.drawReturned();
        }

        private void fppFailure() {
            if (!fppTracked || fppReleased || fppFailed) return;
            fppFailed = true;
            NativeFppCommandLifecycle123.failed();
        }

        private void fppDiscard(int reason) {
            if (fppTracked && !fppReleased && !fppDrawReturned && fppReleaseReason == 0)
                fppReleaseReason = reason;
        }

        private void fppRelease() {
            if (!fppTracked || fppReleased) return;
            fppReleased = true;
            int reason = fppDrawReturned ? (fppFailed ? 8 : 7)
                    : fppFailed && fppSubmitted ? 6
                    : fppReleaseReason != 0 ? fppReleaseReason : fppSubmitted ? 2 : 1;
            NativeFppCommandLifecycle123.released(fppSubmitted, fppDrawReturned, fppFailed, reason);
        }
/*123:FPP_COMMAND_LIFECYCLE:CommandMethods:END*/

        void release() {
/*123:FPP_COMMAND_LIFECYCLE:Release:BEGIN*/
            fppRelease();
/*123:FPP_COMMAND_LIFECYCLE:Release:END*/
            gpu = null;
            palette = null;
            if (buffer == null) return;
            BufferBuilder.RenderedBuffer discarded = buffer;
            buffer = null;
            discarded.release();
        }
    }
}
