package com.example.taczmeshloader.render.dissolve;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Thread-scoped context shared between a first-person gun model and its mounted attachment models
 * during a single synchronous {@code render} call, with client-tick &amp; state-transition
 * interrupt guards so dissolve never gets stuck mid-animation.
 */
@Mod.EventBusSubscriber(modid = "taczmeshloader", bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class MeshDissolveContext {
    private static boolean activeFpGun = false;
    private static float activeInspectSeconds = -1.0f;
    private static float activeDissolveProgress = 0.0f;
    private static String activeSkinId = "base";
    private static ItemStack activeGunStack = ItemStack.EMPTY;
    private static int lastTrackedSlot = -1;
    private static ItemStack lastTrackedStack = ItemStack.EMPTY;

    private static volatile Class<?> cachedShadowStateClass = null;
    private static volatile java.lang.reflect.Method cachedShadowMethod = null;
    private static volatile boolean shadowLookupAttempted = false;

    private MeshDissolveContext() {}

    public static void pushFpGun(ItemStack stack, float inspectSeconds, String skinId) {
        activeFpGun = true;
        activeInspectSeconds = inspectSeconds;
        activeSkinId = (skinId == null || skinId.isEmpty()) ? "base" : skinId;
        activeGunStack = (stack == null) ? ItemStack.EMPTY : stack;
        if (inspectSeconds < 0.0f) {
            activeDissolveProgress = 0.0f;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            lastTrackedSlot = mc.player.getInventory().selected;
            lastTrackedStack = activeGunStack.isEmpty() ? ItemStack.EMPTY : activeGunStack.copy();
        }
    }

    public static void popFpGun() {
        activeFpGun = false;
        activeInspectSeconds = -1.0f;
        activeSkinId = "base";
        activeGunStack = ItemStack.EMPTY;
    }

    public static void popFpGunIfActive() {
        if (activeFpGun) {
            popFpGun();
        }
    }

    public static void setActiveDissolveProgress(float progress) {
        if (!activeFpGun || Float.isNaN(progress) || progress <= 0.0f) {
            activeDissolveProgress = 0.0f;
        } else {
            activeDissolveProgress = Math.min(1.0f, progress);
        }
    }

    public static float getActiveDissolveProgress() {
        return activeDissolveProgress;
    }

    /** Immediately clears any active dissolve progress and queued deferred draws. */
    public static void clearActiveDissolve() {
        activeInspectSeconds = -1.0f;
        activeDissolveProgress = 0.0f;
        MeshDissolveLateQueue.clear();
    }

    /** Full reset on disconnect, world unload, or resource reload. */
    public static void reset() {
        popFpGun();
        activeDissolveProgress = 0.0f;
        lastTrackedSlot = -1;
        lastTrackedStack = ItemStack.EMPTY;
        MeshDissolveLateQueue.clear();
    }

    public static boolean hasActiveFpGun() {
        return activeFpGun;
    }

    public static float getInspectSeconds() {
        return activeInspectSeconds;
    }

    public static String getSkinId() {
        return activeSkinId;
    }

    public static ItemStack getGunStack() {
        return activeGunStack;
    }

    /**
     * Checks global client conditions under which inspect dissolve must abort immediately
     * (no world/player, GUI screen open, sprinting, or non-first-person camera).
     */
    public static boolean isGloballyInterrupted() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) {
            return true;
        }
        if (mc.screen != null || mc.player.isSprinting()) {
            return true;
        }
        return mc.options == null || !mc.options.getCameraType().isFirstPerson();
    }

    /**
     * Checks whether the inspect animation for {@code stack} was interrupted by weapon switch,
     * slot change, item drop, GUI opening, sprinting, or camera mode switch.
     */
    public static boolean isInspectInterrupted(ItemStack stack) {
        if (isGloballyInterrupted() || stack == null || stack.isEmpty()) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        ItemStack held = mc.player.getMainHandItem();
        if (held.isEmpty() || !ItemStack.isSameItem(held, stack)) {
            return true;
        }
        int curSlot = mc.player.getInventory().selected;
        if (lastTrackedSlot >= 0 && curSlot != lastTrackedSlot) {
            clearActiveDissolve();
            lastTrackedSlot = curSlot;
            lastTrackedStack = held.copy();
            return true;
        }
        if (stack != held && !hasSameGunIdentity(held, stack)) {
            return true;
        }
        return false;
    }

    private static boolean hasSameGunIdentity(ItemStack a, ItemStack b) {
        if (!ItemStack.isSameItem(a, b)) {
            return false;
        }
        CompoundTag ta = a.getTag();
        CompoundTag tb = b.getTag();
        if (ta == null || tb == null) {
            return ta == tb;
        }
        if (ta.contains("GunId") || tb.contains("GunId")) {
            return ta.getString("GunId").equals(tb.getString("GunId"))
                    && ta.getString("GunCurrentSkinId").equals(tb.getString("GunCurrentSkinId"));
        }
        return ItemStack.isSameItemSameTags(a, b);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) {
            if (activeFpGun || activeDissolveProgress > 0.0f || lastTrackedSlot >= 0 || MeshDissolveLateQueue.hasEntries()) {
                reset();
            }
            return;
        }
        int curSlot = mc.player.getInventory().selected;
        ItemStack held = mc.player.getMainHandItem();
        boolean swapped = (lastTrackedSlot >= 0 && curSlot != lastTrackedSlot)
                || (!lastTrackedStack.isEmpty() && (held.isEmpty() || !hasSameGunIdentity(held, lastTrackedStack)));
        if (swapped || isGloballyInterrupted()) {
            if (activeInspectSeconds >= 0.0f || activeDissolveProgress > 0.0f || MeshDissolveLateQueue.hasEntries()) {
                clearActiveDissolve();
            }
            lastTrackedSlot = curSlot;
            lastTrackedStack = held.isEmpty() ? ItemStack.EMPTY : held.copy();
        } else if (held.isEmpty()) {
            lastTrackedSlot = curSlot;
            lastTrackedStack = ItemStack.EMPTY;
        }
    }

    @SubscribeEvent
    public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    /** Returns true while Iris/Oculus is actively rendering the shadow map pass. */
    public static boolean isShadowPass() {
        if (!net.minecraftforge.fml.ModList.get().isLoaded("oculus")) {
            return false;
        }
        if (!shadowLookupAttempted) {
            shadowLookupAttempted = true;
            for (String clsName : new String[]{
                    "net.irisshaders.iris.shadows.ShadowRenderingState",
                    "net.coderbot.iris.shadows.ShadowRenderingState"
            }) {
                try {
                    Class<?> cls = Class.forName(clsName);
                    cachedShadowMethod = cls.getMethod("areShadowsCurrentlyBeingRendered");
                    cachedShadowStateClass = cls;
                    break;
                } catch (Throwable ignored) {
                }
            }
        }
        if (cachedShadowMethod == null || cachedShadowStateClass == null) {
            return false;
        }
        try {
            Object res = cachedShadowMethod.invoke(null);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
