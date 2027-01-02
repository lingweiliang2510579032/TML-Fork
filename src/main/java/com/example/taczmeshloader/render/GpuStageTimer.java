package com.example.taczmeshloader.render;

import com.example.taczmeshloader.util.TmlDebug;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

import java.util.Arrays;

/**
 * Asynchronous OpenGL {@code GL_TIME_ELAPSED} + CPU {@code System.nanoTime()} segmented stage profiler.
 *
 * <p>Uses a ring pool of query objects and polls {@code GL_QUERY_RESULT_AVAILABLE} several frames later,
 * so it never stalls the GPU command stream. OpenGL forbids nested {@code GL_TIME_ELAPSED} queries, so nested
 * stage scopes automatically split the outer GPU query into before/after segments.</p>
 */
public final class GpuStageTimer {

    public enum Stage {
        POLY_GUN("Poly枪身"),
        POLY_BONE("Poly逐骨"),
        POLY_LINEFX("Poly线效/表面"),
        NZM_GUN("NZM枪/手/角"),
        SHADOW("阴影Pass"),
        FX_PARTICLES("粒子FX"),
        KILLFX("终结KillFX"),
        SCENE_CAP("场景/深度捕获"),
        BLOOM("泛光Bloom"),
        CHARM("挂件Charm");

        public final String label;

        Stage(String label) {
            this.label = label;
        }
    }

    public static final int STAGE_COUNT = Stage.values().length;
    private static final int POOL_SIZE = 512;
    private static final int MAX_STACK = 8;

    private static boolean initialized;
    private static boolean gpuSupported;

    private static final int[] queryIds = new int[POOL_SIZE];
    private static final int[] pendingQuerySlot = new int[POOL_SIZE];
    private static final int[] pendingStage = new int[POOL_SIZE];
    private static final long[] pendingFrame = new long[POOL_SIZE];
    private static final boolean[] slotInUse = new boolean[POOL_SIZE];
    private static int freeSearchIdx = 0;
    private static int ringHead = 0;
    private static int ringTail = 0;
    private static int ringCount = 0;

    private static final int[] stageStack = new int[MAX_STACK];
    private static final long[] cpuStartStack = new long[MAX_STACK];
    private static int stackDepth = 0;
    private static int activeGpuQuerySlot = -1;
    private static boolean externalQueryDetectedThisFrame = false;

    private static long currentFrameId = 0;
    private static boolean inWorldFrame = false;

    // CPU accumulators per frame -> window
    private static final long[] frameCpuNs = new long[STAGE_COUNT];
    private static final long[] windowCpuSumNs = new long[STAGE_COUNT];
    private static final long[] windowCpuMaxNs = new long[STAGE_COUNT];

    // GPU accumulators per completed frame -> window
    private static long accumulatingGpuFrameId = -1;
    private static final long[] accumulatingGpuFrameNs = new long[STAGE_COUNT];
    private static final long[] windowGpuSumNs = new long[STAGE_COUNT];
    private static final long[] windowGpuMaxNs = new long[STAGE_COUNT];
    private static int windowGpuFrames = 0;

    private GpuStageTimer() {}

    private static void ensureInit() {
        if (initialized) return;
        initialized = true;
        try {
            var caps = GL.getCapabilities();
            if (caps != null && (caps.OpenGL33 || caps.GL_ARB_timer_query)) {
                GL15.glGenQueries(queryIds);
                int err = GL11.glGetError();
                gpuSupported = (err == GL11.GL_NO_ERROR && queryIds[0] != 0);
            }
        } catch (Throwable t) {
            gpuSupported = false;
        }
    }

    public static void beginFrame(boolean renderLevel) {
        if (!TmlDebug.PERF || !RenderSystem.isOnRenderThread()) return;
        ensureInit();
        inWorldFrame = renderLevel;
        if (!renderLevel) return;
        currentFrameId++;
        stackDepth = 0;
        activeGpuQuerySlot = -1;
        externalQueryDetectedThisFrame = false;
        Arrays.fill(frameCpuNs, 0L);
        if (gpuSupported && (currentFrameId == 1 || (currentFrameId & 63L) == 0L)) {
            try {
                int ext = GL15.glGetQueryi(GL33.GL_TIME_ELAPSED, GL15.GL_CURRENT_QUERY);
                if (ext != 0) {
                    externalQueryDetectedThisFrame = true;
                }
            } catch (Throwable t) {
                gpuSupported = false;
            }
        }
    }

    public static void endFrame() {
        if (!TmlDebug.PERF || !inWorldFrame || !RenderSystem.isOnRenderThread()) return;
        while (stackDepth > 0) {
            endInternal(stageStack[stackDepth - 1]);
        }
        for (int i = 0; i < STAGE_COUNT; i++) {
            long ns = frameCpuNs[i];
            windowCpuSumNs[i] += ns;
            if (ns > windowCpuMaxNs[i]) windowCpuMaxNs[i] = ns;
        }
        if (gpuSupported) {
            drainAvailableGpuQueries();
        }
        inWorldFrame = false;
    }

    public static int push(Stage stage) {
        if (!TmlDebug.PERF || !inWorldFrame || stage == null || !RenderSystem.isOnRenderThread()) {
            return -1;
        }
        if (stackDepth >= MAX_STACK) return -1;
        int ord = stage.ordinal();
        if (activeGpuQuerySlot >= 0) {
            stopActiveGpuSegment();
        }
        stageStack[stackDepth] = ord;
        cpuStartStack[stackDepth] = System.nanoTime();
        stackDepth++;
        startGpuSegment(ord);
        return ord;
    }

    public static void pop(int token) {
        if (token < 0 || !TmlDebug.PERF || !inWorldFrame || stackDepth <= 0 || !RenderSystem.isOnRenderThread()) {
            return;
        }
        endInternal(token);
    }

    /** Convenience AutoCloseable scope for try-with-resources when zero-alloc lambda isn't needed. */
    public static void addCpuOnly(Stage stage, long elapsedNs) {
        if (!TmlDebug.PERF || !inWorldFrame || stage == null || elapsedNs <= 0) return;
        frameCpuNs[stage.ordinal()] += elapsedNs;
    }

    private static void endInternal(int expectedOrd) {
        if (stackDepth <= 0) return;
        int topIdx = stackDepth - 1;
        int ord = stageStack[topIdx];
        long started = cpuStartStack[topIdx];
        stackDepth--;
        if (activeGpuQuerySlot >= 0) {
            stopActiveGpuSegment();
        }
        long elapsed = System.nanoTime() - started;
        if (elapsed > 0 && ord >= 0 && ord < STAGE_COUNT) {
            frameCpuNs[ord] += elapsed;
            // Subtract inner CPU time from parent stage so CPU stages are exclusive like GPU segments
            if (stackDepth > 0) {
                int parentOrd = stageStack[stackDepth - 1];
                frameCpuNs[parentOrd] -= elapsed;
            }
        }
        if (stackDepth > 0) {
            startGpuSegment(stageStack[stackDepth - 1]);
        }
    }

    private static void startGpuSegment(int stageOrd) {
        if (!gpuSupported || externalQueryDetectedThisFrame || ringCount >= POOL_SIZE) return;
        if (stackDepth == 1) {
            try {
                if (GL15.glGetQueryi(GL33.GL_TIME_ELAPSED, GL15.GL_CURRENT_QUERY) != 0) {
                    externalQueryDetectedThisFrame = true;
                    return;
                }
            } catch (Throwable t) {
                gpuSupported = false;
                return;
            }
        }
        int slot = allocateQuerySlot();
        if (slot < 0) return;
        try {
            GL15.glBeginQuery(GL33.GL_TIME_ELAPSED, queryIds[slot]);
            slotInUse[slot] = true;
            activeGpuQuerySlot = slot;
            pendingQuerySlot[ringTail] = slot;
            pendingStage[ringTail] = stageOrd;
            pendingFrame[ringTail] = currentFrameId;
            ringTail = (ringTail + 1) % POOL_SIZE;
            ringCount++;
        } catch (Throwable t) {
            gpuSupported = false;
            activeGpuQuerySlot = -1;
        }
    }

    private static void stopActiveGpuSegment() {
        if (activeGpuQuerySlot < 0) return;
        activeGpuQuerySlot = -1;
        if (!gpuSupported) return;
        try {
            GL15.glEndQuery(GL33.GL_TIME_ELAPSED);
        } catch (Throwable t) {
            gpuSupported = false;
        }
    }

    private static int allocateQuerySlot() {
        for (int i = 0; i < POOL_SIZE; i++) {
            int idx = (freeSearchIdx + i) % POOL_SIZE;
            if (!slotInUse[idx]) {
                freeSearchIdx = (idx + 1) % POOL_SIZE;
                return idx;
            }
        }
        return -1;
    }

    private static void drainAvailableGpuQueries() {
        while (ringCount > 0) {
            int slot = pendingQuerySlot[ringHead];
            long frame = pendingFrame[ringHead];
            // Wait at least 2 frames before polling so results are ready without driver sync
            if (currentFrameId - frame < 2 && ringCount < POOL_SIZE - 32) {
                break;
            }
            int available;
            try {
                available = GL15.glGetQueryObjecti(queryIds[slot], GL15.GL_QUERY_RESULT_AVAILABLE);
            } catch (Throwable t) {
                gpuSupported = false;
                return;
            }
            if (available == 0) {
                if (ringCount >= POOL_SIZE - 16) {
                    // Drop oldest unready query rather than ever stalling on GL_QUERY_RESULT
                    slotInUse[slot] = false;
                    ringHead = (ringHead + 1) % POOL_SIZE;
                    ringCount--;
                    continue;
                }
                break;
            }
            long gpuNs = GL33.glGetQueryObjectui64(queryIds[slot], GL15.GL_QUERY_RESULT);
            int stageOrd = pendingStage[ringHead];
            slotInUse[slot] = false;
            ringHead = (ringHead + 1) % POOL_SIZE;
            ringCount--;

            if (accumulatingGpuFrameId != frame) {
                flushAccumulatingGpuFrame();
                accumulatingGpuFrameId = frame;
            }
            if (stageOrd >= 0 && stageOrd < STAGE_COUNT && gpuNs > 0) {
                accumulatingGpuFrameNs[stageOrd] += gpuNs;
            }
        }
    }

    private static void flushAccumulatingGpuFrame() {
        if (accumulatingGpuFrameId < 0) return;
        for (int i = 0; i < STAGE_COUNT; i++) {
            long ns = accumulatingGpuFrameNs[i];
            windowGpuSumNs[i] += ns;
            if (ns > windowGpuMaxNs[i]) windowGpuMaxNs[i] = ns;
            accumulatingGpuFrameNs[i] = 0L;
        }
        windowGpuFrames++;
        accumulatingGpuFrameId = -1;
    }

    public static String consumeSummaryAndReset(int cpuFrames) {
        flushAccumulatingGpuFrame();
        double cDiv = Math.max(1, cpuFrames) * 1_000_000.0;
        double gDiv = Math.max(1, windowGpuFrames) * 1_000_000.0;
        boolean hasGpu = gpuSupported && windowGpuFrames > 0;

        StringBuilder sb = new StringBuilder(256);
        double totalCpuAvg = 0.0;
        double totalGpuAvg = 0.0;
        Stage[] stages = Stage.values();
        for (int i = 0; i < STAGE_COUNT; i++) {
            double cAvg = Math.max(0.0, windowCpuSumNs[i] / cDiv);
            double cMax = Math.max(0.0, windowCpuMaxNs[i] / 1_000_000.0);
            double gAvg = hasGpu ? (windowGpuSumNs[i] / gDiv) : 0.0;
            double gMax = hasGpu ? (windowGpuMaxNs[i] / 1_000_000.0) : 0.0;
            totalCpuAvg += cAvg;
            totalGpuAvg += gAvg;
            if (cAvg >= 0.005 || gAvg >= 0.005 || cMax >= 0.20 || gMax >= 0.20) {
                if (sb.length() > 0) sb.append(" | ");
                if (hasGpu) {
                    sb.append(String.format(java.util.Locale.ROOT,
                            "%s cpu=%.2f(max %.2f) gpu=%.2f(max %.2f)ms",
                            stages[i].label, cAvg, cMax, gAvg, gMax));
                } else {
                    sb.append(String.format(java.util.Locale.ROOT,
                            "%s cpu=%.2f(max %.2f)ms",
                            stages[i].label, cAvg, cMax));
                }
            }
        }
        Arrays.fill(windowCpuSumNs, 0L);
        Arrays.fill(windowCpuMaxNs, 0L);
        Arrays.fill(windowGpuSumNs, 0L);
        Arrays.fill(windowGpuMaxNs, 0L);
        windowGpuFrames = 0;

        String header = hasGpu
                ? String.format(java.util.Locale.ROOT, "TML总计 cpu=%.2fms gpu=%.2fms", totalCpuAvg, totalGpuAvg)
                : String.format(java.util.Locale.ROOT, "TML总计 cpu=%.2fms (GPUQuery不可用)", totalCpuAvg);
        return sb.length() == 0 ? header : (header + " :: " + sb);
    }
}
