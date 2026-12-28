package com.example.taczmeshloader.client;

import com.example.taczmeshloader.nzmrender.material.NativeMaterialShaders;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.tacz.guns.compat.oculus.OculusCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.lwjgl.opengl.GL11;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Decodes and precision-scales gunpack PNGs asynchronously off the render thread, supporting
 * priority promotion ({@link #enqueuePriority}) for hotbar/held weapons, kill effects, and shadow
 * routes, bounded native-image backpressure for bulk background preloads, and a strict 1.5 ms
 * per-frame GL upload budget on the render thread.
 */
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class TmlAsyncTexturePreloader {

    public record DecodedImage(TextureMetadataSection metadata, NativeImage image, int cap) implements AutoCloseable {
        @Override
        public void close() {
            if (image != null) image.close();
        }
    }

    private record WarmEntry(ResourceLocation location, boolean pbr, boolean reloadExisting, boolean priority) {}

    private static final long FRAME_BUDGET_NS = 1_500_000L;
    private static final int MAX_LOW_PRIORITY_DECODED_BUFFER = 48;

    private static final ConcurrentHashMap<ResourceLocation, DecodedImage> DECODED = new ConcurrentHashMap<>();
    private static final Set<ResourceLocation> QUEUED = ConcurrentHashMap.newKeySet();
    private static final Set<ResourceLocation> PRIORITY_QUEUED = ConcurrentHashMap.newKeySet();
    private static final Set<ResourceLocation> UPLOADED = ConcurrentHashMap.newKeySet();
    private static final Set<ResourceLocation> UPLOADED_PBR = ConcurrentHashMap.newKeySet();
    private static final Queue<WarmEntry> PRIORITY_UPLOAD_QUEUE = new ConcurrentLinkedQueue<>();
    private static final Queue<WarmEntry> UPLOAD_QUEUE = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger GENERATION = new AtomicInteger();
    private static final Object BACKPRESSURE_LOCK = new Object();

    private static final AtomicInteger PRIORITY_TID = new AtomicInteger(1);
    private static final ExecutorService PRIORITY_EXECUTOR = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "TML-TexPriority-" + PRIORITY_TID.getAndIncrement());
        t.setDaemon(true);
        return t;
    });

    private static final ExecutorService LOW_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TML-TexPreload-Low");
        t.setDaemon(true);
        t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 2));
        return t;
    });

    private static volatile boolean pbrDeleteResolved;
    private static Object pbrDeleteManager;
    private static Method pbrOnDeleteMethod;

    private TmlAsyncTexturePreloader() {}

    private static void ensurePbrDeleteResolved() {
        if (pbrDeleteResolved) return;
        synchronized (TmlAsyncTexturePreloader.class) {
            if (pbrDeleteResolved) return;
            try {
                Class<?> cls = Class.forName("net.irisshaders.iris.texture.pbr.PBRTextureManager");
                pbrDeleteManager = cls.getField("INSTANCE").get(null);
                pbrOnDeleteMethod = cls.getMethod("onDeleteTexture", int.class);
            } catch (Throwable ignored) {
                pbrDeleteManager = null;
                pbrOnDeleteMethod = null;
            } finally {
                pbrDeleteResolved = true;
            }
        }
    }

    public static void clear() {
        GENERATION.incrementAndGet();
        PRIORITY_UPLOAD_QUEUE.clear();
        UPLOAD_QUEUE.clear();
        PRIORITY_QUEUED.clear();
        QUEUED.clear();
        UPLOADED.clear();
        UPLOADED_PBR.clear();
        for (var it = DECODED.values().iterator(); it.hasNext(); ) {
            DecodedImage entry = it.next();
            it.remove();
            try { entry.close(); } catch (Throwable ignored) {}
        }
        notifyBackpressure();
    }

    private static void notifyBackpressure() {
        synchronized (BACKPRESSURE_LOCK) {
            BACKPRESSURE_LOCK.notifyAll();
        }
    }

    public static DecodedImage pollDecoded(ResourceLocation location) {
        if (location == null) return null;
        DecodedImage entry = DECODED.remove(location);
        if (entry == null) return null;
        notifyBackpressure();
        if (entry.cap() != TmlTextureQuality.maxDimension()) {
            try { entry.close(); } catch (Throwable ignored) {}
            return null;
        }
        return entry;
    }

    private static void discardDecodedIfPresent(ResourceLocation location) {
        if (location == null) return;
        DecodedImage stale = DECODED.remove(location);
        if (stale != null) {
            try { stale.close(); } catch (Throwable ignored) {}
            notifyBackpressure();
        }
    }

    /**
     * High-priority async decode + GL upload promotion.
     * Promotes textures even if they were previously submitted via {@link #enqueue} and have not yet
     * been uploaded to OpenGL, draining {@code PRIORITY_UPLOAD_QUEUE} ahead of bulk {@code UPLOAD_QUEUE}.
     */
    public static void enqueuePriority(ResourceManager rm, Map<ResourceLocation, Boolean> textures) {
        if (rm == null || textures == null || textures.isEmpty()) return;
        int gen = GENERATION.get();
        List<WarmEntry> todo = new ArrayList<>(textures.size());
        for (var entry : textures.entrySet()) {
            ResourceLocation loc = entry.getKey();
            if (loc == null || !TmlPackOwnership.isOwnedTexture(loc)) continue;
            boolean pbr = Boolean.TRUE.equals(entry.getValue());
            TmlTextureQuality.markExplicitInTextureManager(loc);
            if (UPLOADED.contains(loc) && (!pbr || UPLOADED_PBR.contains(loc))) {
                continue;
            }
            if (PRIORITY_QUEUED.add(loc)) {
                todo.add(new WarmEntry(loc, pbr, false, true));
            }
        }
        if (todo.isEmpty()) return;
        CompletableFuture.runAsync(() -> decodeBatchPriority(rm, todo, gen), PRIORITY_EXECUTOR);
    }

    public static void enqueue(ResourceManager rm, Map<ResourceLocation, Boolean> textures) {
        if (rm == null || textures == null || textures.isEmpty()) return;
        int gen = GENERATION.get();
        List<WarmEntry> todo = new ArrayList<>(textures.size());
        for (var entry : textures.entrySet()) {
            ResourceLocation loc = entry.getKey();
            if (loc == null || !TmlPackOwnership.isOwnedTexture(loc)) continue;
            boolean pbr = Boolean.TRUE.equals(entry.getValue());
            TmlTextureQuality.markExplicitInTextureManager(loc);
            if (UPLOADED.contains(loc) && (!pbr || UPLOADED_PBR.contains(loc))) {
                continue;
            }
            if (PRIORITY_QUEUED.contains(loc)) {
                continue;
            }
            if (QUEUED.add(loc)) {
                todo.add(new WarmEntry(loc, pbr, false, false));
            }
        }
        if (todo.isEmpty()) return;
        CompletableFuture.runAsync(() -> decodeBatchLow(rm, todo, gen), LOW_EXECUTOR);
    }

    public static void enqueueDecodeOnly(ResourceManager rm, ResourceLocation loc) {
        if (rm == null || loc == null || !TmlPackOwnership.isOwnedTexture(loc)) return;
        int gen = GENERATION.get();
        CompletableFuture.runAsync(() -> decodeOneIfNeeded(rm, loc, gen), PRIORITY_EXECUTOR);
    }

    public static void enqueueQualityReload(ResourceManager rm, Collection<ResourceLocation> locs) {
        if (rm == null || locs == null || locs.isEmpty()) return;
        int gen = GENERATION.get();
        List<WarmEntry> todo = new ArrayList<>(locs.size());
        for (ResourceLocation loc : locs) {
            if (loc != null && TmlPackOwnership.isOwnedTexture(loc)) {
                todo.add(new WarmEntry(loc, true, true, true));
            }
        }
        if (todo.isEmpty()) return;
        CompletableFuture.runAsync(() -> decodeBatchPriority(rm, todo, gen), PRIORITY_EXECUTOR);
    }

    private static void decodeBatchPriority(ResourceManager rm, List<WarmEntry> todo, int gen) {
        boolean shadersActive = isShaderPackActiveSafe();
        for (WarmEntry entry : todo) {
            if (GENERATION.get() != gen) return;
            ResourceLocation loc = entry.location();
            if (!entry.reloadExisting() && UPLOADED.contains(loc) && (!entry.pbr() || UPLOADED_PBR.contains(loc))) {
                PRIORITY_QUEUED.remove(loc);
                continue;
            }
            if (entry.pbr() && shadersActive) {
                ResourceLocation normal = derivePbr(loc, "_n");
                if (normal != null && rm.getResource(normal).isPresent()) {
                    if (entry.reloadExisting()) decodeOneForce(rm, normal, gen);
                    else decodeOneIfNeeded(rm, normal, gen);
                }
                ResourceLocation specular = derivePbr(loc, "_s");
                if (specular != null && rm.getResource(specular).isPresent()) {
                    if (entry.reloadExisting()) decodeOneForce(rm, specular, gen);
                    else decodeOneIfNeeded(rm, specular, gen);
                }
            }
            boolean ready = entry.reloadExisting()
                    ? decodeOneForce(rm, loc, gen)
                    : decodeOneIfNeeded(rm, loc, gen);
            if (ready) {
                PRIORITY_UPLOAD_QUEUE.add(entry);
            } else {
                PRIORITY_QUEUED.remove(loc);
            }
        }
    }

    private static void decodeBatchLow(ResourceManager rm, List<WarmEntry> todo, int gen) {
        for (WarmEntry entry : todo) {
            if (GENERATION.get() != gen) return;
            ResourceLocation loc = entry.location();
            if (PRIORITY_QUEUED.contains(loc)
                    || (UPLOADED.contains(loc) && (!entry.pbr() || UPLOADED_PBR.contains(loc)))) {
                QUEUED.remove(loc);
                continue;
            }
            awaitLowPriorityCapacity(gen);
            if (GENERATION.get() != gen) return;
            if (PRIORITY_QUEUED.contains(loc)
                    || (UPLOADED.contains(loc) && (!entry.pbr() || UPLOADED_PBR.contains(loc)))) {
                QUEUED.remove(loc);
                continue;
            }
            if (entry.pbr() && isShaderPackActiveSafe()) {
                ResourceLocation normal = derivePbr(loc, "_n");
                if (normal != null && rm.getResource(normal).isPresent()) decodeOneIfNeeded(rm, normal, gen);
                ResourceLocation specular = derivePbr(loc, "_s");
                if (specular != null && rm.getResource(specular).isPresent()) decodeOneIfNeeded(rm, specular, gen);
            }
            if (decodeOneIfNeeded(rm, loc, gen)) {
                UPLOAD_QUEUE.add(entry);
            } else {
                QUEUED.remove(loc);
            }
        }
    }

    private static void awaitLowPriorityCapacity(int gen) {
        if (DECODED.size() < MAX_LOW_PRIORITY_DECODED_BUFFER) return;
        synchronized (BACKPRESSURE_LOCK) {
            while (DECODED.size() >= MAX_LOW_PRIORITY_DECODED_BUFFER && GENERATION.get() == gen) {
                try {
                    BACKPRESSURE_LOCK.wait(50L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private static boolean isShaderPackActiveSafe() {
        try {
            return OculusCompat.isUsingRenderPack();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean decodeOneIfNeeded(ResourceManager rm, ResourceLocation loc, int gen) {
        DecodedImage existing = DECODED.get(loc);
        if (existing != null && existing.cap() == TmlTextureQuality.maxDimension()) {
            return true;
        }
        return decodeOneForce(rm, loc, gen);
    }

    private static boolean decodeOneForce(ResourceManager rm, ResourceLocation loc, int gen) {
        if (GENERATION.get() != gen) return false;
        Optional<Resource> opt = rm.getResource(loc);
        if (opt.isEmpty()) return false;
        try {
            Resource resource = opt.get();
            TextureMetadataSection metadata = null;
            try {
                metadata = resource.metadata().getSection(TextureMetadataSection.SERIALIZER).orElse(null);
            } catch (Throwable ignored) {}
            NativeImage raw;
            try (InputStream stream = resource.open()) {
                raw = TmlNativeImageIO.read(stream);
            }
            int cap = TmlTextureQuality.maxDimension();
            NativeImage scaled = TmlTextureQuality.scaleIfNeeded(loc, raw);
            DecodedImage prepared = new DecodedImage(metadata, scaled, cap);
            if (GENERATION.get() != gen) {
                prepared.close();
                return false;
            }
            DecodedImage prev = DECODED.put(loc, prepared);
            if (prev != null) {
                try { prev.close(); } catch (Throwable ignored) {}
            }
            return true;
        } catch (Throwable ex) {
            LogManager.getLogger("MeshyLoader").debug("[AsyncTexturePreload] Skip {}: {}", loc, ex.getMessage());
            return false;
        }
    }

    private static ResourceLocation derivePbr(ResourceLocation loc, String suffix) {
        String path = loc.getPath();
        if (!path.endsWith(".png")) return null;
        String base = path.substring(0, path.length() - 4);
        if (base.endsWith("_n") || base.endsWith("_s")) return null;
        return new ResourceLocation(loc.getNamespace(), base + suffix + ".png");
    }

    @SubscribeEvent
    public static void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (PRIORITY_UPLOAD_QUEUE.isEmpty() && UPLOAD_QUEUE.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null || mc.getResourceManager() == null) return;
        TextureManager tm = mc.getTextureManager();
        ResourceManager rm = mc.getResourceManager();

        long budget = (mc.level == null) ? 6_000_000L : FRAME_BUDGET_NS;
        long deadline = System.nanoTime() + budget;
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            while (true) {
                WarmEntry entry = PRIORITY_UPLOAD_QUEUE.poll();
                if (entry == null) {
                    entry = UPLOAD_QUEUE.poll();
                }
                if (entry == null) break;

                ResourceLocation loc = entry.location();
                if (entry.priority()) {
                    PRIORITY_QUEUED.remove(loc);
                } else {
                    QUEUED.remove(loc);
                }

                if (!entry.reloadExisting() && UPLOADED.contains(loc) && (!entry.pbr() || UPLOADED_PBR.contains(loc))) {
                    discardDecodedEntryAndCompanions(loc, entry.pbr());
                    continue;
                }

                if (rm.getResource(loc).isEmpty()) {
                    discardDecodedEntryAndCompanions(loc, entry.pbr());
                    continue;
                }

                if (entry.reloadExisting()) {
                    AbstractTexture existing = tm.getTexture(loc, null);
                    if (existing != null && existing.getClass() == SimpleTexture.class) {
                        SimpleTexture simple = (SimpleTexture) existing;
                        simple.bind();
                        int minFilter = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
                        int wrapS = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S);
                        deleteOculusPbr(simple.getId());
                        try {
                            simple.load(rm);
                        } catch (Exception ignored) {}
                        if (minFilter == GL11.GL_LINEAR) {
                            simple.setFilter(true, false);
                        }
                        if (wrapS == GL11.GL_REPEAT) {
                            simple.bind();
                            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
                            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
                        }
                        UPLOADED.add(loc);
                        if (entry.pbr() && OculusCompat.isUsingRenderPack()) {
                            MeshTextureWarmup.warmPbr(simple.getId());
                            UPLOADED_PBR.add(loc);
                        }
                    }
                } else {
                    var texture = tm.getTexture(loc);
                    UPLOADED.add(loc);
                    if (entry.pbr() && OculusCompat.isUsingRenderPack()) {
                        MeshTextureWarmup.warmPbr(texture.getId());
                        UPLOADED_PBR.add(loc);
                    }
                }

                // Release any unconsumed NativeImage buffers (e.g. if texture was already registered or shaders off)
                discardDecodedEntryAndCompanions(loc, entry.pbr());
                NativeMaterialShaders.invalidateTextureParamCache();

                if (System.nanoTime() >= deadline) break;
            }
        } finally {
            GlStateManager._bindTexture((binding > 0 && GL11.glIsTexture(binding)) ? binding : 0);
        }
    }

    private static void discardDecodedEntryAndCompanions(ResourceLocation loc, boolean pbr) {
        discardDecodedIfPresent(loc);
        if (pbr) {
            discardDecodedIfPresent(derivePbr(loc, "_n"));
            discardDecodedIfPresent(derivePbr(loc, "_s"));
        }
    }

    private static void deleteOculusPbr(int textureId) {
        if (textureId == 0) return;
        ensurePbrDeleteResolved();
        if (pbrDeleteManager == null || pbrOnDeleteMethod == null) return;
        try {
            pbrOnDeleteMethod.invoke(pbrDeleteManager, textureId);
        } catch (Throwable ignored) {}
    }
}
