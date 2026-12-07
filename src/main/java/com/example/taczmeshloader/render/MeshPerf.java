package com.example.taczmeshloader.render;

import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.util.TmlDebug;
import com.tacz.guns.compat.oculus.OculusCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;

import java.util.Arrays;
import java.util.Locale;

/**
 * Unified frame-level CPU + async GPU ({@code GL_TIME_ELAPSED}) performance telemetry.
 *
 * <p>Covers all TML rendering paths: PolyMesh gun/bone/linefx, NZM native gun/hands/characters,
 * shadow pass, CFHD + NZM particles, KillFX 3D summons + particles, scene/depth capture, Bloom, and charms.</p>
 */
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MeshPerf {

    private MeshPerf() {}

    /** PolyMesh sub-slots: body (= total - others), bone texture, starflow, emissive, total, linefx. */
    public static final int BODY = 0, BONE = 1, STAR = 2, EMIS = 3, TOTAL = 4, LINEFX = 5;
    public static final int FX = 0, BLOOM = 1;

    private static final long[] ACC = new long[6];
    private static final long[] EFFECT_ACC = new long[2];
    private static final long[] EFFECT_MAX = new long[2];
    private static int worldFrames = 0;
    private static long gcN = -1, gcMs = -1;
    private static int logged = 0;
    private static final int LOG_LIMIT = 500;
    private static String lastSkinId = "";

    private static boolean inFp = false;

    public static void setFirstPerson(boolean v) {
        inFp = v;
    }

    public static void add(int slot, long ns) {
        if (inFp && ns > 0 && slot >= 0 && slot < ACC.length) {
            ACC[slot] += ns;
        }
    }

    /** Records standalone effect CPU time; consolidated into the unified 200-frame [Perf] line. */
    public static void recordEffect(int slot, long ns) {
        if (!TmlDebug.PERF || ns <= 0 || slot < FX || slot > BLOOM) return;
        EFFECT_ACC[slot] += ns;
        EFFECT_MAX[slot] = Math.max(EFFECT_MAX[slot], ns);
    }

    public static void frameDone(long drawNs, int fps, boolean firstPerson, String skinId) {
        if (!inFp) return;
        add(TOTAL, drawNs);
        if (skinId != null && !skinId.isEmpty()) {
            lastSkinId = skinId;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onRenderTickStart(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        Minecraft mc = Minecraft.getInstance();
        boolean inWorld = mc.level != null && mc.player != null && !mc.isPaused();
        GpuStageTimer.beginFrame(inWorld);
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onRenderTickEnd(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        // Always enforce clean Oculus/GL state before Minecraft's final blitToScreen!
        OculusStateGuard.beforePresent();

        if (!TmlDebug.PERF) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.isPaused()) return;

        GpuStageTimer.endFrame();
        if (gcN < 0) {
            long[] initGc = gcTotals();
            gcN = initGc[0];
            gcMs = initGc[1];
        }
        if (++worldFrames < 200) return;

        long[] gc = gcTotals();
        String held = describeHeld(mc.player.getMainHandItem());
        boolean shaders = false;
        try {
            shaders = OculusCompat.isUsingRenderPack();
        } catch (Throwable ignored) {
        }
        String stageSummary = GpuStageTimer.consumeSummaryAndReset(worldFrames);

        if (logged++ < LOG_LIMIT) {
            LogManager.getLogger("MeshyLoader").info(
                    String.format(Locale.ROOT,
                            "[Perf] FPS=%d shaders=%s weapon=%s skin=%s | %s | GC +%d/+%dms (%df)",
                            mc.getFps(), shaders ? "ON" : "OFF", held,
                            lastSkinId.isEmpty() ? "-" : lastSkinId,
                            stageSummary,
                            gc[0] - gcN, gc[1] - gcMs, worldFrames));
        }

        Arrays.fill(ACC, 0L);
        Arrays.fill(EFFECT_ACC, 0L);
        Arrays.fill(EFFECT_MAX, 0L);
        worldFrames = 0;
        lastSkinId = "";
        gcN = gc[0];
        gcMs = gc[1];
    }

    private static String describeHeld(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "empty";
        var id = SkinWeapon.id(stack);
        if (id == null) return stack.getItem().toString();
        String skin = stack.hasTag() ? stack.getTag().getString("MeshSkin") : "";
        return skin.isEmpty() ? id.toString() : (id + "#" + skin);
    }

    private static long[] gcTotals() {
        long c = 0, t = 0;
        try {
            for (java.lang.management.GarbageCollectorMXBean b
                    : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
                if (b.getCollectionCount() > 0) c += b.getCollectionCount();
                if (b.getCollectionTime() > 0) t += b.getCollectionTime();
            }
        } catch (Throwable ignored) {
        }
        return new long[]{c, t};
    }
}
