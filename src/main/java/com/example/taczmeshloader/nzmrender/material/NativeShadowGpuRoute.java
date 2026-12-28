package com.example.taczmeshloader.nzmrender.material;

import com.example.taczmeshloader.nzmrender.NativeSkeletalMesh;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import com.example.taczmeshloader.render.OculusStateGuard;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import org.lwjgl.BufferUtils;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

import static org.lwjgl.opengl.GL40.*;

import com.example.taczmeshloader.nzmfx.ExGunFxProfile;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Experimental, render-thread-only route. CPU pose remains eager. No hooks are installed here. */
public final class NativeShadowGpuRoute extends RenderType {
    private static final Logger LOGGER = LogManager.getLogger("MeshyLoader");
    private static final String[] PREPARE_FILES = {"taczmeshloader:shaders/nzm_native/shadow_prepare/skin.vert",
        "taczmeshloader:shaders/nzm_native/shadow_prepare/filter.vert", "taczmeshloader:shaders/nzm_native/shadow_prepare/encode.geom"};
    private static final String[] PREPARE_SHA = {
        "78cff9d8f9eb33922f7b6249b691c45f81e8ffc8843aa40ea4f5bb6ee92422b3",
        "a88b1865a3d78b73211c4738ffa3b4d3a4d8b6b684d182ed31cbdd928549b761",
        "cb58f10b157f93783e933080599dba877b438fcf1b07db1a4bbd8bf0cc5a4f5f"
    };
    private static final int CAPACITY = 32, MAX_PENDING = 64;
    private static final EntryKey[] entries = new EntryKey[CAPACITY];
    private static final Ticket[] pending = new Ticket[MAX_PENDING];
    private static final TextureProof[] textures = new TextureProof[2];
    // Scratch only, never retained in a ticket. All entry points require the render thread.
    private static final IntBuffer attached = BufferUtils.createIntBuffer(2);
    private static final IntBuffer attachedCount = BufferUtils.createIntBuffer(1);
    private static final int[] viewport = new int[4];
    private static Source currentSource;
    private static Ticket activeTicket;
    private static NativeShadowGpuOwner owner;
    private static ProgramProof program;
    private static Object resources;
    private static String[] prepareSources;
    private static boolean filesChecked, filesValid, stopped, poisoned;
    private static ShaderInstance failedCandidate;
    private static int failedProgramId;
    private static int checkedPipelineVer = -1;
    private static long resourceGeneration, ownerGeneration;
    private static int entryCount, pendingCount;
    // Window counters: begin resets; finish observes. Neither controls routing or lifetime.
    private static long attempts, accepted, rejected, slotsDrawn, drawErrors, submissionErrors;
    private static long entryCreations, entryReuses, invalidations, cancelledTickets;

    private static final boolean IRIS_SHADOW_ROUTE_AVAILABLE;
    private static final Class<?> EXTENDED_SHADER_CLASS;
    private static final MethodHandle GET_CAPTURED_STATE_INSTANCE;
    private static final MethodHandle GET_RENDERED_ENTITY;
    private static final MethodHandle GET_RENDERED_BLOCK_ENTITY;
    private static final MethodHandle GET_RENDERED_ITEM;

    static {
        boolean avail = false;
        Class<?> extCls = null;
        MethodHandle getInst = null, getEnt = null, getBlockEnt = null, getItem = null;
        try {
            ClassLoader loader = NativeShadowGpuRoute.class.getClassLoader();
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            Class.forName("net.irisshaders.iris.shadows.ShadowRenderingState", false, loader);
            Class.forName("net.irisshaders.iris.gl.blending.DepthColorStorage", false, loader);
            extCls = Class.forName("net.irisshaders.iris.pipeline.programs.ExtendedShader", false, loader);
            Class<?> crsCls = Class.forName("net.irisshaders.iris.uniforms.CapturedRenderingState", false, loader);
            getInst = lookup.findStaticGetter(crsCls, "INSTANCE", crsCls)
                    .asType(MethodType.methodType(Object.class));
            getEnt = lookup.findVirtual(crsCls, "getCurrentRenderedEntity", MethodType.methodType(int.class))
                    .asType(MethodType.methodType(int.class, Object.class));
            getBlockEnt = lookup.findVirtual(crsCls, "getCurrentRenderedBlockEntity", MethodType.methodType(int.class))
                    .asType(MethodType.methodType(int.class, Object.class));
            getItem = lookup.findVirtual(crsCls, "getCurrentRenderedItem", MethodType.methodType(int.class))
                    .asType(MethodType.methodType(int.class, Object.class));
            avail = OculusStateGuard.isIrisPresent();
        } catch (Throwable ignored) {
        }
        IRIS_SHADOW_ROUTE_AVAILABLE = avail;
        EXTENDED_SHADER_CLASS = extCls;
        GET_CAPTURED_STATE_INSTANCE = getInst;
        GET_RENDERED_ENTITY = getEnt;
        GET_RENDERED_BLOCK_ENTITY = getBlockEnt;
        GET_RENDERED_ITEM = getItem;
    }

    private static short[] readCapturedIds() {
        try {
            Object ids = GET_CAPTURED_STATE_INSTANCE.invokeExact();
            return new short[]{
                    (short) (int) GET_RENDERED_ENTITY.invokeExact(ids),
                    (short) (int) GET_RENDERED_BLOCK_ENTITY.invokeExact(ids),
                    (short) (int) GET_RENDERED_ITEM.invokeExact(ids)
            };
        } catch (Throwable t) {
            throw new IllegalStateException("SHADOW_ROUTE_CAPTURED_IDS", t);
        }
    }

    private NativeShadowGpuRoute() {
        super("tml_unused_shadow_route", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS,
                256, false, false, () -> {}, () -> {});
    }

    public static final class Source implements AutoCloseable {
        private final Source previous;
        private final MultiBufferSource buffers;
        private final Player player;
        private boolean closed;
        private Source(MultiBufferSource buffers, Player player) {
            this.previous = currentSource;
            this.buffers = buffers;
            this.player = player;
            currentSource = this;
        }
        @Override public void close() {
            RenderSystem.assertOnRenderThread();
            if (closed || currentSource != this) throw new IllegalStateException("SHADOW_ROUTE_SOURCE_ORDER");
            closed = true;
            currentSource = previous;
        }
    }

    public static Source source(MultiBufferSource buffers, Player player) {
        RenderSystem.assertOnRenderThread();
        return new Source(buffers, player);
    }

    /** Read-only hook for an external diagnostic, not a measurement switch. */
    public static String activeRig() { return activeTicket == null ? null : activeTicket.rig; }

    private record EntryKey(NativeSkeletalMesh mesh, int slot, boolean reverse,
                            NativeShadowGpuOwner.Entry entry) {}
    private record TextureProof(SimpleTexture object, int id) {}
    private record Slot(NativeShadowGpuOwner.Entry entry, ByteBuffer palette, ByteBuffer model,
                        TextureProof texture) {}

    private static final class Ticket {
        final String rig;
        final long generation;
        final DrawState state;
        final short entity, blockEntity, item;
        Slot[] slots;
        ProgramProof proof;
        int pendingIndex = -1;
        boolean committed, drawn, cancelled;
        Ticket(String rig, DrawState state, Slot[] slots, ProgramProof proof) {
            this.rig = rig;
            this.state = state;
            this.slots = slots;
            this.proof = proof;
            this.generation = resourceGeneration;
            short[] ids = readCapturedIds();
            entity = ids[0];
            blockEntity = ids[1];
            item = ids[2];
        }
        void release() { slots = null; proof = null; }
    }

    private static final class ProgramProof {
        final ShaderInstance shader;
        final Object vertexProgram, fragmentProgram;
        final int id, vertex, fragment, texUniform, alphaUniform;
        NativeShadowGpuMesh.AppliedProgram applied;
        ProgramProof(ShaderInstance shader, int vertex, int fragment) {
            this.shader = shader;
            id = shader.getId();
            vertexProgram = shader.getVertexProgram();
            fragmentProgram = shader.getFragmentProgram();
            this.vertex = vertex;
            this.fragment = fragment;
            int loc = glGetUniformLocation(id, "tex");
            if (loc < 0) loc = glGetUniformLocation(id, "gtexture");
            texUniform = loc;
            alphaUniform = glGetUniformLocation(id, "iris_currentAlphaTest");
        }
        boolean matches(ShaderInstance candidate) {
            return candidate == shader && shader.getId() == id
                    && shader.getVertexProgram() == vertexProgram && shader.getFragmentProgram() == fragmentProgram
                    && glIsProgram(id) && glIsShader(vertex) && glIsShader(fragment)
                    && attachmentsMatch(id, vertex, fragment);
        }
    }

    public static boolean trySubmit(NativeSkeletalMesh mesh, NativeMaterials materials, String appearance,
                                    String rig, PoseStack stack, DrawState state) {
        return trySubmit(mesh,materials,appearance,rig,stack,state,null);
    }

    public static boolean trySubmit(NativeSkeletalMesh mesh, NativeMaterials materials, String appearance,
                                    String rig, PoseStack stack, DrawState state, com.example.taczmeshloader.nzmrender.NativeShadowPose ownedPose) {
        if (!IRIS_SHADOW_ROUTE_AVAILABLE) return false;
long nzmWorkStarted=com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();try{
        if (!Boolean.parseBoolean(System.getProperty("tml.shadowGpuRoute", "true"))) return false;
        RenderSystem.assertOnRenderThread();
        attempts++;
        Source source = currentSource;
        Minecraft mc = Minecraft.getInstance();
        if (stopped || poisoned || source == null || source.buffers == null || source.player == null
                || source.player != mc.player || !OculusStateGuard.isShadowPass()
                || activeTicket != null
                || !("left_weapon".equals(rig) || "right_weapon".equals(rig))
                || mesh == null || materials == null || stack == null || state == null
                || !ExGunFxProfile.get().supportsShadowAppearance(appearance, mesh.materialCount())
                || ExGunFxProfile.get().shadowGpuTextures().length < 2
                || ExGunFxProfile.get().shadowGpuTextureSha256().length < 2
                || Float.floatToRawIntBits(state.alpha()) != Float.floatToRawIntBits(1f)
                || org.joml.Options.USE_MATH_FMA || pendingCount == MAX_PENDING) return reject();
        for (int slot = 0; slot < 2; slot++) {
            NativeMaterial material;
            try { material = materials.slot(appearance, rig, slot); }
            catch (IllegalArgumentException | IndexOutOfBoundsException unsupported) { return reject(); }
            if (material.character || material.translucent() || material.textures.length == 0) return reject();
        }
        Object nowResources = mc.getResourceManager();
        if (resources == null) resources = nowResources;
        // A changed manager is not an implicit invalidation; require the explicit lifecycle hook.
        if (resources != nowResources || !checkFiles() || !checkProgram()) return reject();
        if (glGetBoolean(GL_TRANSFORM_FEEDBACK_BUFFER_ACTIVE) || glIsEnabled(GL_RASTERIZER_DISCARD)
                || glGetQueryi(GL_PRIMITIVES_GENERATED, GL_CURRENT_QUERY) != 0
                || glGetQueryi(GL_TRANSFORM_FEEDBACK_PRIMITIVES_WRITTEN, GL_CURRENT_QUERY) != 0) return reject();
        if (!checkTextures()) return reject();
        boolean reverse = stack.last().pose().determinant() >= 0;
        int needed = 0;
        for (int slot = 0; slot < 2; slot++) if (findEntry(mesh, slot, reverse) == null) needed++;
        if (entryCount + needed > CAPACITY) return reject();
        Slot[] slots = new Slot[2];
        try {
            // Separate immutable model and palette snapshots for each slot, after eager CPU pose.
            for (int slot = 0; slot < 2; slot++) {
                var entry = entry(mesh, slot, reverse);
                slots[slot] = new Slot(entry, ownedPose==null?entry.paletteSnapshot():ownedPose.paletteSnapshot(mesh,entry.data()),
                        NativeShadowGpuData.snapshotModel(stack.last().pose()), textures[slot]);
            }
        } catch (IllegalArgumentException unsupportedData) { return reject(); }
        Ticket ticket = new Ticket(rig, state, slots, program);
        RenderType type = type(ticket);
        // May flush an older, already committed ticket. Never catch its errors as a fallback.
        VertexConsumer out;
        try { out = source.buffers.getBuffer(type); } // Exactly one call per whole gun.
        catch (RuntimeException | Error failure) { ticket.release(); throw failure; }
        if (out == null || out.getClass() != BufferBuilder.class) { ticket.release(); return reject(); }
        BufferBuilder builder = (BufferBuilder) out;
        if (!builder.building() || !builder.isCurrentBatchEmpty() || source != currentSource
                || ticket.generation != resourceGeneration || !validResources(ticket)
                || !OculusStateGuard.isShadowPass()
                || !ticket.proof.matches(GameRenderer.getRendertypeEntityCutoutNoCullShader())) {
            ticket.release();
            return reject();
        }
        register(ticket);
        // COMMIT BOUNDARY: even a partial first vertex forbids CPU replay.
        ticket.committed = true;
        try {
            for (int i = 0; i < 4; i++) out.vertex(0, 0, 0, 1, 1, 1, 1, 0, 0,
                    state.packedOverlay(), state.packedLight(), 0, 1, 0);
        } catch (RuntimeException | Error failure) {
            submissionErrors++;
            poisoned = true;
            cancel(ticket);
            throw failure;
        }
        accepted++; // This successful return is the only original-CPU-skip count.
        return true;
    
}finally{com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(10,nzmWorkStarted);}
}

    private static boolean reject() { rejected++; return false; }

    private static RenderType type(Ticket ticket) {
        ShaderStateShard shader = new ShaderStateShard(GameRenderer::getRendertypeEntityCutoutNoCullShader) {
            @Override public void setupRenderState() {
                try {
                    require(!poisoned && ticket.committed && !ticket.cancelled && !ticket.drawn && activeTicket == null
                            && ticket.generation == resourceGeneration && validResources(ticket), "TICKET_SETUP");
                    require(ticket.proof.matches(GameRenderer.getRendertypeEntityCutoutNoCullShader()), "SETUP_PROGRAM");
                    super.setupRenderState();
                    activeTicket = ticket;
                } catch (RuntimeException | Error failure) {
                    failDraw(ticket);
                    throw failure;
                }
            }
            @Override public void clearRenderState() {
                boolean complete = activeTicket == ticket && ticket.drawn && !ticket.cancelled;
                try { super.clearRenderState(); }
                catch (RuntimeException | Error failure) {
                    drawErrors++;
                    poisoned = true;
                    throw failure;
                }
                finally {
                    if (activeTicket == ticket) activeTicket = null;
                    unregister(ticket);
                    ticket.release();
                }
                if (!complete) {
                    drawErrors++;
                    poisoned = true;
                    throw new IllegalStateException("SHADOW_ROUTE_TICKET_NOT_DRAWN");
                }
            }
        };
        ResourceLocation[] tex = ExGunFxProfile.get().shadowGpuTextures();
        if (tex.length < 2) throw new IllegalStateException("SHADOW_ROUTE_NO_PROFILE_TEXTURES");
        var state = CompositeState.builder().setShaderState(shader)
                .setTextureState(new TextureStateShard(tex[0], true, false))
                .setTransparencyState(NO_TRANSPARENCY).setDepthTestState(LEQUAL_DEPTH_TEST).setCullState(NO_CULL)
                .setLightmapState(LIGHTMAP).setOverlayState(OVERLAY).setWriteMaskState(COLOR_DEPTH_WRITE)
                .createCompositeState(false);
        return RenderType.create("tml_shadow_gpu_route_" + ticket.rig, DefaultVertexFormat.NEW_ENTITY,
                VertexFormat.Mode.QUADS, 256, false, false, state);
    }

    /** Invoke immediately after the host shader.apply, before its zero-area indexed draw. */
    public static void draw(ShaderInstance shader, int count, String mode, int objectVao) {
long nzmWorkStarted=activeTicket!=null?com.example.taczmeshloader.nzmrender.NativeWorkTiming.start():0;int nzmPreviousPass=nzmWorkStarted!=0?com.example.taczmeshloader.nzmrender.NativeWorkTiming.enter(false):-1;try{
        Ticket ticket = activeTicket;
        if (ticket == null) return;
        int gpuTimerTok = com.example.taczmeshloader.render.GpuStageTimer.push(com.example.taczmeshloader.render.GpuStageTimer.Stage.SHADOW);
        try {
            RenderSystem.assertOnRenderThread();
            require(!poisoned && !ticket.cancelled && !ticket.drawn && ticket.generation == resourceGeneration
                    && validResources(ticket), "DRAW_GENERATION");
            ProgramProof proof = ticket.proof;
            require(OculusStateGuard.isShadowPass()
                    && EXTENDED_SHADER_CLASS != null && EXTENDED_SHADER_CLASS.isInstance(shader)
                    && isShadowEntityShaderName(shader.getName()) && proof.matches(shader)
                    && GameRenderer.getRendertypeEntityCutoutNoCullShader() == shader
                    && glGetInteger(GL_CURRENT_PROGRAM) == proof.id && count == 6 && "QUADS".equals(mode)
                    && objectVao != 0 && glGetInteger(GL_VERTEX_ARRAY_BINDING) == objectVao
                    && !OculusStateGuard.isDepthColorLocked() && glIsEnabled(GL_DEPTH_TEST)
                    && glGetBoolean(GL_DEPTH_WRITEMASK) && !glIsEnabled(GL_RASTERIZER_DISCARD)
                    && !glGetBoolean(GL_TRANSFORM_FEEDBACK_BUFFER_ACTIVE), "DRAW_CONTEXT");
            require(glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING) != 0
                    && glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE, "DRAW_FBO");
            glGetIntegerv(GL_VIEWPORT, viewport);
            require(viewport[0] == 0 && viewport[1] == 0 && viewport[2] == viewport[3]
                    && viewport[2] >= 256 && viewport[2] <= 8192, "DRAW_VIEWPORT");
            require(glGetUniformi(proof.id, proof.texUniform) == 0, "DRAW_UNIFORMS_TEX");
            if (proof.alphaUniform >= 0) {
                float alpha = glGetUniformf(proof.id, proof.alphaUniform);
                require(Float.isFinite(alpha) && alpha >= 0f && alpha <= 1f, "DRAW_UNIFORMS_ALPHA");
            }
            if (proof.applied == null) proof.applied = new NativeShadowGpuMesh.AppliedProgram(proof.id);
            int oldActive = glGetInteger(GL_ACTIVE_TEXTURE);
            glActiveTexture(GL_TEXTURE0);
            int oldTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
            try {
                require(glGetInteger(GL_SAMPLER_BINDING) == 0, "DRAW_SAMPLER");
                // Validate both mutable sampling states before drawing either full slot.
                for (Slot slot : ticket.slots) {
                    glBindTexture(GL_TEXTURE_2D, slot.texture.id);
                    require(samplingValid(), "DRAW_TEXTURE_SAMPLING");
                }
                for (int slot = 0; slot < 2; slot++) {
                    Slot command = ticket.slots[slot];
                    glBindTexture(GL_TEXTURE_2D, command.texture.id);
                    command.entry.draw(proof.applied, command.palette, command.model,
                            ticket.state.packedOverlay(), ticket.state.packedLight(),
                            ticket.entity, ticket.blockEntity, ticket.item);
                    slotsDrawn++;
                }
            } finally {
                try { glBindTexture(GL_TEXTURE_2D, (oldTexture > 0 && glIsTexture(oldTexture)) ? oldTexture : 0); }
                finally { glActiveTexture(oldActive); }
            }
            ticket.drawn = true;
            // Keep the lightweight active ticket through host clear for external activeRig().
            ticket.release();
        } catch (RuntimeException | Error failure) {
            failDraw(ticket);
            throw failure; // Never suppress a partial GPU draw or replay it on the CPU.
        } finally {
            com.example.taczmeshloader.render.GpuStageTimer.pop(gpuTimerTok);
        }
    
}finally{com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(11,nzmWorkStarted);com.example.taczmeshloader.nzmrender.NativeWorkTiming.leave(nzmPreviousPass);}
}

    private static void failDraw(Ticket ticket) {
        drawErrors++;
        poisoned = true;
        cancel(ticket);
        if (activeTicket == ticket) activeTicket = null;
    }
    private static void register(Ticket ticket) {
        for (int i = 0; i < pending.length; i++) if (pending[i] == null) {
            pending[i] = ticket; ticket.pendingIndex = i; pendingCount++; return;
        }
        throw new IllegalStateException("SHADOW_ROUTE_PENDING_CAPACITY");
    }
    private static void unregister(Ticket ticket) {
        if (ticket.pendingIndex < 0) return;
        pending[ticket.pendingIndex] = null;
        ticket.pendingIndex = -1;
        pendingCount--;
    }
    private static void cancel(Ticket ticket) {
        ticket.cancelled = true;
        unregister(ticket);
        ticket.release();
    }

    private static NativeShadowGpuOwner.Entry findEntry(NativeSkeletalMesh mesh, int slot, boolean reverse) {
        for (int i = 0; i < entryCount; i++) {
            EntryKey key = entries[i];
            if (key.mesh == mesh && key.slot == slot && key.reverse == reverse) return key.entry;
        }
        return null;
    }
    private static NativeShadowGpuOwner.Entry entry(NativeSkeletalMesh mesh, int slot, boolean reverse) {
        var existing = findEntry(mesh, slot, reverse);
        if (existing != null) { entryReuses++; return existing; }
        if (owner == null) {
            owner = new NativeShadowGpuOwner(prepareSources[0], prepareSources[1], prepareSources[2], CAPACITY);
            ownerGeneration++;
        }
        var created = owner.entry(mesh, slot, reverse);
        entries[entryCount++] = new EntryKey(mesh, slot, reverse, created);
        entryCreations++;
        return created;
    }

    private static boolean isShadowEntityShaderName(String name) {
        return "shadow_entities_cutout".equals(name) || "shadow_entities".equals(name);
    }

    /** Files are read and hashed at most once per explicit resource generation, including failures. */
    private static boolean checkFiles() {
        if (filesChecked) return filesValid;
        filesChecked = true;
        var manager = Minecraft.getInstance().getResourceManager();
        ResourceLocation[] tex = ExGunFxProfile.get().shadowGpuTextures();
        String[] texSha = ExGunFxProfile.get().shadowGpuTextureSha256();
        if (tex.length < 2 || texSha.length < 2) {
            LOGGER.warn("[NativeShadowGpuRoute] checkFiles failed: profile has < 2 shadow textures");
            return false;
        }
        try {
            for (int i = 0; i < 2; i++) {
                ResourceLocation t = tex[i];
                if (manager.getResource(new ResourceLocation(t.getNamespace(), t.getPath() + ".mcmeta")).isPresent()) {
                    LOGGER.warn("[NativeShadowGpuRoute] checkFiles failed: unexpected .mcmeta for {}", t);
                    return false;
                }
                try (var input = manager.getResourceOrThrow(t).open()) {
                    String got = sha(input.readAllBytes());
                    if (!texSha[i].equals(got)) {
                        LOGGER.warn("[NativeShadowGpuRoute] checkFiles sha256 mismatch for {}: expected={} got={}", t, texSha[i], got);
                        return false;
                    }
                }
            }
            String[] sources = new String[3];
            for (int i = 0; i < 3; i++) {
                byte[] bytes;
                try (var input = manager.getResourceOrThrow(new ResourceLocation(PREPARE_FILES[i])).open()) {
                    bytes = input.readAllBytes();
                }
                byte[] normalized = normalizeLineEndings(bytes);
                String got = sha(normalized);
                if (!PREPARE_SHA[i].equals(got)) {
                    LOGGER.warn("[NativeShadowGpuRoute] checkFiles prepare shader sha256 mismatch for {}: expected={} got={}", PREPARE_FILES[i], PREPARE_SHA[i], got);
                    return false;
                }
                sources[i] = new String(normalized, StandardCharsets.UTF_8);
            }
            prepareSources = sources;
            filesValid = true;
            return true;
        } catch (IOException unavailable) {
            LOGGER.warn("[NativeShadowGpuRoute] checkFiles IO error: {}", unavailable.toString());
            return false;
        }
    }

    /** No apply here. Re-validates cleanly across Oculus shader-pack reloads without resource reload. */
    private static boolean checkProgram() {
        ShaderInstance candidate = GameRenderer.getRendertypeEntityCutoutNoCullShader();
        if (EXTENDED_SHADER_CLASS == null || !EXTENDED_SHADER_CLASS.isInstance(candidate)
                || !isShadowEntityShaderName(candidate.getName())) return false;
        int pipeVer = com.example.taczmeshloader.render.OculusStateGuard.pipelineVersion();
        if (program != null && checkedPipelineVer == pipeVer && program.matches(candidate)) {
            return true;
        }
        int id = candidate.getId();
        if (candidate == failedCandidate && id == failedProgramId && checkedPipelineVer == pipeVer) {
            return false;
        }
        program = null;
        checkedPipelineVer = pipeVer;
        if (id == 0 || !glIsProgram(id) || glGetProgrami(id, GL_LINK_STATUS) != GL_TRUE
                || candidate.getVertexProgram() == null || candidate.getFragmentProgram() == null
                || glGetProgrami(id, GL_ATTACHED_SHADERS) != 2) {
            LOGGER.warn("[NativeShadowGpuRoute] checkProgram rejected {} (id={}): invalid GL link/shader attachment state", candidate.getName(), id);
            failedCandidate = candidate;
            failedProgramId = id;
            return false;
        }
        readAttachments(id);
        if (attachedCount.get(0) != 2) {
            LOGGER.warn("[NativeShadowGpuRoute] checkProgram rejected {} (id={}): attached shader count={}", candidate.getName(), id, attachedCount.get(0));
            failedCandidate = candidate;
            failedProgramId = id;
            return false;
        }
        int vertex = 0, fragment = 0;
        for (int i = 0; i < 2; i++) {
            int s = attached.get(i), kind = glGetShaderi(s, GL_SHADER_TYPE);
            if (kind == GL_VERTEX_SHADER && vertex == 0) vertex = s;
            else if (kind == GL_FRAGMENT_SHADER && fragment == 0) fragment = s;
            else {
                LOGGER.warn("[NativeShadowGpuRoute] checkProgram rejected {} (id={}): unexpected shader type {}", candidate.getName(), id, kind);
                failedCandidate = candidate;
                failedProgramId = id;
                return false;
            }
        }
        NativeShadowGpuMesh.ActiveAttr[] resolvedAttrs = NativeShadowGpuMesh.resolveEntityAttributes(id);
        if (vertex == 0 || fragment == 0 || resolvedAttrs == null) {
            LOGGER.warn("[NativeShadowGpuRoute] checkProgram rejected {} (id={}): unsupported entity attribute layout", candidate.getName(), id);
            failedCandidate = candidate;
            failedProgramId = id;
            return false;
        }
        ProgramProof proof = new ProgramProof(candidate, vertex, fragment);
        if (proof.texUniform < 0) {
            LOGGER.warn("[NativeShadowGpuRoute] checkProgram rejected {} (id={}): missing tex/gtexture uniform", candidate.getName(), id);
            failedCandidate = candidate;
            failedProgramId = id;
            return false;
        }
        LOGGER.info("[NativeShadowGpuRoute] accepted shader {} (id={}, pipeVer={}, attrs={}, alphaUniform={})",
                candidate.getName(), id, pipeVer, resolvedAttrs.length, proof.alphaUniform);
        failedCandidate = null;
        failedProgramId = 0;
        program = proof;
        return true;
    }
    private static void readAttachments(int id) {
        attached.clear(); attachedCount.clear();
        glGetAttachedShaders(id, attachedCount, attached);
    }
    private static boolean attachmentsMatch(int id, int vertex, int fragment) {
        if (glGetProgrami(id, GL_ATTACHED_SHADERS) != 2) return false;
        readAttachments(id);
        return attachedCount.get(0) == 2 && ((attached.get(0) == vertex && attached.get(1) == fragment)
                || (attached.get(0) == fragment && attached.get(1) == vertex));
    }

    private static boolean checkTextures() {
        var manager = Minecraft.getInstance().getTextureManager();
        ResourceLocation[] tex = ExGunFxProfile.get().shadowGpuTextures();
        if (tex.length < 2) return false;
        int oldActive = glGetInteger(GL_ACTIVE_TEXTURE);
        glActiveTexture(GL_TEXTURE0);
        int oldTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
        try {
            if (glGetInteger(GL_SAMPLER_BINDING) != 0) return false;
            for (int slot = 0; slot < 2; slot++) {
                var loaded = manager.getTexture(tex[slot]);
                if (loaded == null || loaded.getClass() != SimpleTexture.class) return false;
                int id = loaded.getId();
                if (id == 0 || !glIsTexture(id)) return false;
                TextureProof proof = textures[slot];
                if (proof != null && (proof.object != loaded || proof.id != id)) {
                    if (pendingCount != 0 || activeTicket != null) return false;
                    proof = null;
                    textures[slot] = null;
                }
                glBindTexture(GL_TEXTURE_2D, id);
                if (!samplingValid()) {
                    loaded.setFilter(true, false);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
                }
                if (proof == null) {
                    if (!storageValid()) return false;
                    textures[slot] = new TextureProof((SimpleTexture) loaded, id);
                }
                if (!samplingValid()) return false;
            }
            return true;
        } finally {
            try { glBindTexture(GL_TEXTURE_2D, (oldTexture > 0 && glIsTexture(oldTexture)) ? oldTexture : 0); }
            finally { glActiveTexture(oldActive); }
        }
    }
    private static boolean validResources(Ticket ticket) {
        ResourceLocation[] tex = ExGunFxProfile.get().shadowGpuTextures();
        if (tex.length < 2 || ticket.slots == null || ticket.proof == null || resources != Minecraft.getInstance().getResourceManager()) return false;
        var manager = Minecraft.getInstance().getTextureManager();
        for (int slot = 0; slot < 2; slot++) {
            TextureProof proof = ticket.slots[slot].texture;
            if (manager.getTexture(tex[slot]) != proof.object || proof.object.getId() != proof.id || !glIsTexture(proof.id)) return false;
        }
        return true;
    }
    private static boolean storageValid() {
        int internal = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_INTERNAL_FORMAT);
        int width = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH);
        int height = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_HEIGHT);
        if (width < 256 || height < 256 || (width & (width - 1)) != 0 || (height & (height - 1)) != 0
                || (internal != GL_RGBA8 && internal != GL_RGBA)
                || glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_COMPRESSED) != 0) return false;
        int[] bits = {GL_TEXTURE_RED_SIZE, GL_TEXTURE_GREEN_SIZE, GL_TEXTURE_BLUE_SIZE, GL_TEXTURE_ALPHA_SIZE};
        int[] types = {GL_TEXTURE_RED_TYPE, GL_TEXTURE_GREEN_TYPE, GL_TEXTURE_BLUE_TYPE, GL_TEXTURE_ALPHA_TYPE};
        for (int i = 0; i < 4; i++) if (glGetTexLevelParameteri(GL_TEXTURE_2D, 0, bits[i]) != 8
                || glGetTexLevelParameteri(GL_TEXTURE_2D, 0, types[i]) != GL_UNSIGNED_NORMALIZED) return false;
        return true;
    }
    private static boolean samplingValid() {
        return glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER) == GL_LINEAR
                && glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER) == GL_LINEAR
                && glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S) == GL_REPEAT
                && glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T) == GL_REPEAT
                && glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL) == 0
                && glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL) == 0
                && glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_SWIZZLE_R) == GL_RED
                && glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_SWIZZLE_G) == GL_GREEN
                && glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_SWIZZLE_B) == GL_BLUE
                && glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_SWIZZLE_A) == GL_ALPHA;
    }

    public static void invalidate(String reason) {
        RenderSystem.assertOnRenderThread();
        boolean interrupted = pendingCount != 0 || activeTicket != null || currentSource != null;
        resourceGeneration++;
        invalidations++;
        for (Ticket ticket : pending) if (ticket != null) { cancelledTickets++; cancel(ticket); }
        activeTicket = null;
        if (interrupted) poisoned = true;
        try {
            // Keep the reference through close; never null it before attempting owned GL cleanup.
            if (owner != null) owner.close();
        } catch (RuntimeException | Error failure) {
            poisoned = true;
            throw failure;
        } finally {
            owner = null;
            Arrays.fill(entries, null); entryCount = 0;
            Arrays.fill(textures, null);
            program = null; resources = null; prepareSources = null;
            failedCandidate = null; failedProgramId = 0; checkedPipelineVer = -1;
            filesChecked = filesValid = false;
        }
        // A queued CPU skip must never silently disappear on reload/shutdown.
        if (interrupted) throw new IllegalStateException("SHADOW_ROUTE_INVALIDATION_WITH_PENDING_OR_SCOPE");
    }
    public static void shutdown() {
        RenderSystem.assertOnRenderThread();
        stopped = true;
        invalidate("minecraft_close");
    }
    public static void begin() {
        RenderSystem.assertOnRenderThread();
        attempts = accepted = rejected = slotsDrawn = drawErrors = submissionErrors = 0;
        entryCreations = entryReuses = invalidations = cancelledTickets = 0;
    }
    public static JsonObject finish() {
        RenderSystem.assertOnRenderThread();
        JsonObject r = new JsonObject();
        r.addProperty("enabled", Boolean.parseBoolean(System.getProperty("tml.shadowGpuRoute", "true")));
        r.addProperty("attempts", attempts); r.addProperty("accepted", accepted); r.addProperty("rejected", rejected);
        r.addProperty("slotsDrawn", slotsDrawn); r.addProperty("drawErrors", drawErrors);
        r.addProperty("submissionErrors", submissionErrors); r.addProperty("pendingTickets", pendingCount);
        r.addProperty("sourceScopeCleared", currentSource == null); r.addProperty("ticketCleared", activeTicket == null);
        r.addProperty("ownerInitialized", owner != null); r.addProperty("ownerGeneration", ownerGeneration);
        r.addProperty("resourceGeneration", resourceGeneration); r.addProperty("ownerEntries", entryCount);
        r.addProperty("entryCreations", entryCreations); r.addProperty("entryReuses", entryReuses);
        r.addProperty("invalidations", invalidations); r.addProperty("cancelledTickets", cancelledTickets);
        r.addProperty("poisoned", poisoned); r.addProperty("shutdown", stopped);
        return r;
    }
    /** Normalizes CRLF to LF before integrity hashing so text line endings never break GPU shadow routing. */
    private static byte[] normalizeLineEndings(byte[] bytes) {
        int outLen = bytes.length;
        for (int i = 0; i < bytes.length - 1; i++) {
            if (bytes[i] == '\r' && bytes[i + 1] == '\n') outLen--;
        }
        if (outLen == bytes.length) return bytes;
        byte[] out = new byte[outLen];
        int w = 0;
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] == '\r' && i + 1 < bytes.length && bytes[i + 1] == '\n') continue;
            out[w++] = bytes[i];
        }
        return out;
    }
    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("SHADOW_ROUTE_" + reason);
    }
}
