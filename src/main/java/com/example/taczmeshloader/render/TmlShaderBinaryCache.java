package com.example.taczmeshloader.render;

import com.example.taczmeshloader.mixin.ProgramIdAccessor;
import com.mojang.blaze3d.shaders.Program;
import com.mojang.blaze3d.shaders.Shader;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL41C;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Standard OpenGL 4.1 / ARB_get_program_binary in-memory and local disk cache scoped strictly
 * to taczmeshloader:* shaders. Eliminates repeated cold/warm glLinkProgram stalls on large
 * multi-material FX shaders while transparently falling back to standard linking if the GPU
 * driver rejects a stale binary or lacks binary format support.
 */
public final class TmlShaderBinaryCache {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String OWN_PREFIX = "taczmeshloader:";
    private static final int MAGIC = 0x544D4C31; // "TML1"
    private static final int MAX_BINARY_BYTES = 32 * 1024 * 1024;
    private static final long MIN_SAVE_LINK_MS = 25L;

    private static volatile boolean probed = false;
    private static volatile boolean supported = false;
    private static volatile String gpuIdentity = "";
    private static volatile Path cacheDir = null;

    private static final Map<String, CachedBinary> MEM_CACHE = new ConcurrentHashMap<>();

    // Single render-thread pending state (overwritten on each new link so external cancellations never leak).
    private static int pendingProgId = -1;
    private static String pendingKey = null;
    private static long pendingStartNanos = 0L;

    private static int memHits = 0;
    private static int diskHits = 0;
    private static int savedCount = 0;

    private TmlShaderBinaryCache() {}

    public static boolean isOwnShader(Shader shader) {
        if (shader instanceof ShaderInstance si) {
            String name = si.getName();
            return name != null && name.startsWith(OWN_PREFIX);
        }
        return false;
    }

    private static void ensureProbed() {
        if (probed) return;
        probed = true;
        try {
            var caps = GL.getCapabilities();
            boolean hasExt = caps != null && (caps.OpenGL41 || caps.GL_ARB_get_program_binary);
            int numFormats = hasExt ? GL11C.glGetInteger(GL41C.GL_NUM_PROGRAM_BINARY_FORMATS) : 0;
            if (hasExt && numFormats > 0) {
                String renderer = GL11C.glGetString(GL11C.GL_RENDERER);
                String version = GL11C.glGetString(GL11C.GL_VERSION);
                gpuIdentity = (renderer != null ? renderer : "unknown") + "|" + (version != null ? version : "unknown");
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.gameDirectory != null) {
                    cacheDir = mc.gameDirectory.toPath().resolve(".cache").resolve("taczmeshloader-shader-bin");
                }
                supported = true;
                LOGGER.info("[TML ShaderCache] Enabled ({} binary format(s), dir={})", numFormats, cacheDir);
            } else {
                supported = false;
            }
        } catch (Throwable t) {
            supported = false;
            LOGGER.warn("[TML ShaderCache] Disabled: {}", t.toString());
        }
    }

    private static String computeKey(Shader shader) {
        if (shader == null) return null;
        try {
            Program vs = shader.getVertexProgram();
            Program fs = shader.getFragmentProgram();
            if (!(vs instanceof ProgramIdAccessor vsAcc) || !(fs instanceof ProgramIdAccessor fsAcc)) {
                return null;
            }
            int vsId = vsAcc.tml$getShaderId();
            int fsId = fsAcc.tml$getShaderId();
            if (vsId <= 0 || fsId <= 0) return null;
            String vsSrc = GL20C.glGetShaderSource(vsId);
            String fsSrc = GL20C.glGetShaderSource(fsId);
            if (vsSrc == null || vsSrc.isEmpty() || fsSrc == null || fsSrc.isEmpty()) return null;

            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update("TMLSB1|".getBytes(StandardCharsets.UTF_8));
            md.update(gpuIdentity.getBytes(StandardCharsets.UTF_8));
            md.update((byte) '|');
            if (shader instanceof ShaderInstance si && si.getVertexFormat() != null) {
                List<String> attrs = si.getVertexFormat().getElementAttributeNames();
                for (String a : attrs) {
                    md.update(a.getBytes(StandardCharsets.UTF_8));
                    md.update((byte) ',');
                }
            }
            md.update((byte) '|');
            md.update(vsSrc.getBytes(StandardCharsets.UTF_8));
            md.update((byte) '|');
            md.update(fsSrc.getBytes(StandardCharsets.UTF_8));
            byte[] digest = md.digest();
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >>> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String shaderLabel(Shader shader) {
        if (shader instanceof ShaderInstance si && si.getName() != null) {
            return si.getName();
        }
        return "program#" + (shader != null ? shader.getId() : 0);
    }

    static CachedBinary readDisk(Path dir, String key) {
        if (dir == null || key == null) return null;
        Path file = dir.resolve(key + ".bin");
        if (!Files.isRegularFile(file)) return null;
        try (DataInputStream in = new DataInputStream(Files.newInputStream(file))) {
            int magic = in.readInt();
            int format = in.readInt();
            int len = in.readInt();
            if (magic != MAGIC || len <= 0 || len > MAX_BINARY_BYTES) {
                Files.deleteIfExists(file);
                return null;
            }
            byte[] data = in.readNBytes(len);
            if (data.length != len) {
                Files.deleteIfExists(file);
                return null;
            }
            return new CachedBinary(format, data);
        } catch (Throwable t) {
            try {
                Files.deleteIfExists(file);
            } catch (Throwable ignored) {
            }
            return null;
        }
    }

    private static void deleteDisk(Path dir, String key) {
        if (dir == null || key == null) return;
        try {
            Files.deleteIfExists(dir.resolve(key + ".bin"));
        } catch (Throwable ignored) {
        }
    }

    static void writeDisk(Path dir, String key, CachedBinary bin) {
        if (dir == null || key == null || bin == null) return;
        try {
            Files.createDirectories(dir);
            Path target = dir.resolve(key + ".bin");
            Path tmp = dir.resolve(key + ".bin.tmp");
            try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(tmp))) {
                out.writeInt(MAGIC);
                out.writeInt(bin.format);
                out.writeInt(bin.bytes.length);
                out.write(bin.bytes);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Throwable atomicUnsupported) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Throwable t) {
            LOGGER.warn("[TML ShaderCache] Failed writing {}: {}", key, t.toString());
        }
    }

    private static void drainGlErrors() {
        for (int i = 0; i < 8; i++) {
            if (GL11C.glGetError() == GL11C.GL_NO_ERROR) break;
        }
    }

    public static boolean tryLinkCached(Shader shader) {
        pendingProgId = -1;
        pendingKey = null;
        pendingStartNanos = 0L;
        ensureProbed();
        if (!supported || shader == null) return false;
        String key = computeKey(shader);
        if (key == null) return false;

        int progId = shader.getId();
        pendingProgId = progId;
        pendingKey = key;

        boolean fromMem = true;
        CachedBinary bin = MEM_CACHE.get(key);
        if (bin == null) {
            fromMem = false;
            bin = readDisk(cacheDir, key);
        }
        if (bin == null) return false;

        ByteBuffer buf = MemoryUtil.memAlloc(bin.bytes.length);
        try {
            buf.put(bin.bytes).flip();
            drainGlErrors();
            GL41C.glProgramBinary(progId, bin.format, buf);
            int err = GL11C.glGetError();
            int linked = GL20C.glGetProgrami(progId, GL20C.GL_LINK_STATUS);
            if (err == GL11C.GL_NO_ERROR && linked == GL11C.GL_TRUE) {
                if (!fromMem) {
                    MEM_CACHE.put(key, bin);
                    diskHits++;
                } else {
                    memHits++;
                }
                pendingProgId = -1;
                pendingKey = null;
                pendingStartNanos = 0L;
                LOGGER.info("[TML ShaderCache] {} HIT for {} ({} B)", fromMem ? "MEM" : "DISK", shaderLabel(shader), bin.bytes.length);
                return true;
            }
            MEM_CACHE.remove(key);
            deleteDisk(cacheDir, key);
            drainGlErrors();
            LOGGER.info("[TML ShaderCache] Discarded stale binary for {} (err={}, linked={})", shaderLabel(shader), err, linked);
            return false;
        } catch (Throwable t) {
            MEM_CACHE.remove(key);
            deleteDisk(cacheDir, key);
            return false;
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    public static void prepareForLink(Shader shader) {
        if (!supported || shader == null) return;
        try {
            GL41C.glProgramParameteri(shader.getId(), GL41C.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GL11C.GL_TRUE);
            pendingStartNanos = System.nanoTime();
        } catch (Throwable ignored) {
        }
    }

    public static void saveLinkedIfSlow(Shader shader) {
        if (!supported || shader == null) return;
        int progId = shader.getId();
        String key = pendingKey;
        long startNanos = pendingStartNanos;
        boolean matches = pendingProgId == progId && key != null && startNanos > 0L;
        pendingProgId = -1;
        pendingKey = null;
        pendingStartNanos = 0L;
        if (!matches) return;

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        if (elapsedMs < MIN_SAVE_LINK_MS) return;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (GL20C.glGetProgrami(progId, GL20C.GL_LINK_STATUS) != GL11C.GL_TRUE) return;
            int binLen = GL20C.glGetProgrami(progId, GL41C.GL_PROGRAM_BINARY_LENGTH);
            if (binLen <= 0 || binLen > MAX_BINARY_BYTES) return;

            IntBuffer outLen = stack.mallocInt(1);
            IntBuffer outFmt = stack.mallocInt(1);
            ByteBuffer direct = MemoryUtil.memAlloc(binLen);
            try {
                drainGlErrors();
                GL41C.glGetProgramBinary(progId, outLen, outFmt, direct);
                int err = GL11C.glGetError();
                int actualLen = outLen.get(0);
                if (err != GL11C.GL_NO_ERROR || actualLen <= 0 || actualLen > binLen) return;
                byte[] bytes = new byte[actualLen];
                direct.position(0);
                direct.get(bytes, 0, actualLen);
                CachedBinary bin = new CachedBinary(outFmt.get(0), bytes);
                MEM_CACHE.put(key, bin);
                writeDisk(cacheDir, key, bin);
                savedCount++;
                LOGGER.info("[TML ShaderCache] Saved {} ({} ms, {} B, totals: memHit={} diskHit={} saved={})",
                        shaderLabel(shader), elapsedMs, actualLen, memHits, diskHits, savedCount);
            } finally {
                MemoryUtil.memFree(direct);
            }
        } catch (Throwable t) {
            LOGGER.warn("[TML ShaderCache] Failed capturing binary for {}: {}", shaderLabel(shader), t.toString());
        }
    }

    static final class CachedBinary {
        final int format;
        final byte[] bytes;

        CachedBinary(int format, byte[] bytes) {
            this.format = format;
            this.bytes = bytes;
        }
    }
}
