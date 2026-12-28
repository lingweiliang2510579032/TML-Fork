package com.example.taczmeshloader.render;

import com.tacz.guns.compat.oculus.OculusCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.fml.ModList;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

@OnlyIn(Dist.CLIENT)
public final class MeshyBuffers {

    private static final ThreadLocal<int[]> GUN_BRIDGE_DEPTH = ThreadLocal.withInitial(() -> new int[1]);
    private static final ThreadLocal<int[]> ATTACHMENT_BRIDGE_DEPTH = ThreadLocal.withInitial(() -> new int[1]);
    private static final MethodHandle END_BATCH_MBS;
    private static final MethodHandle END_BATCH_BS;

    static {
        MethodHandle mbs = null;
        MethodHandle bs = null;
        try {
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            try {
                mbs = lookup.findStatic(OculusCompat.class, "endBatch",
                        MethodType.methodType(boolean.class, MultiBufferSource.class));
            } catch (NoSuchMethodException ignored) {
                bs = lookup.findStatic(OculusCompat.class, "endBatch",
                        MethodType.methodType(boolean.class, MultiBufferSource.BufferSource.class));
            }
        } catch (Throwable ignored) {
        }
        END_BATCH_MBS = mbs;
        END_BATCH_BS = bs;
    }

    private MeshyBuffers() {}

    public static boolean enterGunBridgeIfRoot() {
        int[] d = GUN_BRIDGE_DEPTH.get();
        if (d[0] > 0) return false;
        d[0]++;
        return true;
    }

    public static void pushGunBridge() {
        GUN_BRIDGE_DEPTH.get()[0]++;
    }

    public static void popGunBridge() {
        int[] d = GUN_BRIDGE_DEPTH.get();
        if (d[0] > 0) d[0]--;
    }

    public static boolean enterAttachmentBridgeIfRoot() {
        int[] d = ATTACHMENT_BRIDGE_DEPTH.get();
        if (d[0] > 0) return false;
        d[0]++;
        return true;
    }

    public static void pushAttachmentBridge() {
        ATTACHMENT_BRIDGE_DEPTH.get()[0]++;
    }

    public static void popAttachmentBridge() {
        int[] d = ATTACHMENT_BRIDGE_DEPTH.get();
        if (d[0] > 0) d[0]--;
    }

    public static boolean endOculusBatch(MultiBufferSource buffer) {
        if (buffer == null) return false;
        try {
            if (END_BATCH_MBS != null) {
                return (boolean) END_BATCH_MBS.invokeExact(buffer);
            }
            if (END_BATCH_BS != null && buffer instanceof MultiBufferSource.BufferSource bs) {
                return (boolean) END_BATCH_BS.invokeExact(bs);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static boolean endOculusBatch(MultiBufferSource.BufferSource buffer) {
        return endOculusBatch((MultiBufferSource) buffer);
    }

    public static void endBatch(MultiBufferSource buffer, RenderType renderType) {
        if (buffer instanceof MultiBufferSource.BufferSource source) {
            source.endBatch(renderType);
        }
    }

    public static void flushCutout(MultiBufferSource buffer, ResourceLocation texture) {
        if (!endOculusBatch(buffer)) {
            endBatch(buffer, RenderType.entityCutoutNoCull(texture));
            endBatch(buffer, RenderType.entityCutout(texture));
        }
    }

    public static void flushTranslucent(MultiBufferSource buffer, ResourceLocation texture) {
        if (endOculusBatch(buffer)) return;
        if (!ModList.get().isLoaded("oculus") && buffer == Minecraft.getInstance().renderBuffers().bufferSource()) {
            MeshyBatchFlushHandler.markTranslucentPending(texture);
        } else {
            endBatch(buffer, RenderType.entityTranslucentCull(texture));
        }
    }
}
