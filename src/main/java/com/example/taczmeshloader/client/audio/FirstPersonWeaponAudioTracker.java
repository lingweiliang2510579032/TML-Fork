package com.example.taczmeshloader.client.audio;

import com.example.taczmeshloader.client.audio.WeaponAudioStateMachine.ActionCategory;
import com.example.taczmeshloader.client.audio.WeaponAudioStateMachine.SoundHandle;
import com.tacz.guns.api.client.other.KeepingItemRenderer;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.sound.GunSoundInstance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 客户端第一人称武器与近战动作音效生命周期追踪器（Forge 1.20.1 桥接层）。
 * <p>
 * 仅在主线程（渲染/Tick 线程）操作 SoundManager，自动回收已播完的 SoundInstance，
 * 并在切槽、主手武器身份切换、实际开火与同武器新动作/近战连挥时精确止音。
 */
@OnlyIn(Dist.CLIENT)
public final class FirstPersonWeaponAudioTracker {

    private static final WeaponAudioStateMachine STATE_MACHINE = new WeaponAudioStateMachine();
    private static final AtomicLong NEXT_ANIM_RUN_ID = new AtomicLong(1L);

    private record AnimContextFrame(@Nullable String animName, long runId) {}

    private static final ThreadLocal<ArrayDeque<AnimContextFrame>> ANIM_CTX_STACK =
            ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<ActionCategory> PENDING_DIRECT_CATEGORY = new ThreadLocal<>();
    private static final ThreadLocal<Integer> NETWORK_MESSAGE_DEPTH = ThreadLocal.withInitial(() -> 0);

    private static volatile Boolean lrTacticalLoaded;
    private static int cleanupTickCounter = 0;

    private FirstPersonWeaponAudioTracker() {}

    public static long nextAnimationRunId() {
        long id = NEXT_ANIM_RUN_ID.getAndIncrement();
        return id == 0L ? NEXT_ANIM_RUN_ID.getAndIncrement() : id;
    }

    public static void pushAnimationContext(@Nullable String animName, long runId) {
        ANIM_CTX_STACK.get().push(new AnimContextFrame(animName, runId));
    }

    public static void popAnimationContext() {
        ArrayDeque<AnimContextFrame> stack = ANIM_CTX_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    public static void enterNetworkMessage() {
        NETWORK_MESSAGE_DEPTH.set(NETWORK_MESSAGE_DEPTH.get() + 1);
    }

    public static void exitNetworkMessage() {
        int depth = NETWORK_MESSAGE_DEPTH.get();
        if (depth <= 1) {
            NETWORK_MESSAGE_DEPTH.set(0);
        } else {
            NETWORK_MESSAGE_DEPTH.set(depth - 1);
        }
    }

    private static boolean isInNetworkMessage() {
        return NETWORK_MESSAGE_DEPTH.get() > 0;
    }

    public static void beginDirectActionSound(@Nullable Entity entity, ActionCategory category) {
        if (isInNetworkMessage() || !isLocalFirstPersonTarget(entity)) {
            PENDING_DIRECT_CATEGORY.remove();
            return;
        }
        PENDING_DIRECT_CATEGORY.set(category);
        Minecraft mc = Minecraft.getInstance();
        long nowMs = System.currentTimeMillis();
        runOnMainThread(mc, () -> {
            syncHeldWeaponContext(mc);
            STATE_MACHINE.onDirectActionTriggered(category, nowMs);
        });
    }

    public static void endDirectActionSound() {
        PENDING_DIRECT_CATEGORY.remove();
    }

    public static void onDirectDisplaySoundReturned(@Nullable Entity entity, @Nullable GunSoundInstance instance) {
        ActionCategory category = PENDING_DIRECT_CATEGORY.get();
        if (category == null || instance == null || isInNetworkMessage() || !isLocalFirstPersonTarget(entity)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        long nowMs = System.currentTimeMillis();
        runOnMainThread(mc, () -> {
            syncHeldWeaponContext(mc);
            STATE_MACHINE.onSoundPlayed(new McSoundHandle(instance), category, 0L, null, nowMs);
        });
    }

    public static void onAnimationSoundPlayed(@Nullable Entity entity,
                                              @Nullable ResourceLocation soundName,
                                              @Nullable GunSoundInstance instance) {
        boolean inNet = isInNetworkMessage();
        if (inNet || !isLocalFirstPersonTarget(entity)) {
            return;
        }
        AnimContextFrame frame = ANIM_CTX_STACK.get().peek();
        String animName = frame != null ? frame.animName() : null;
        long runId = frame != null ? frame.runId() : nextAnimationRunId();
        String soundId = soundName != null ? soundName.toString() : null;

        ActionCategory category = WeaponAudioStateMachine.classify(null, animName, soundId, false);
        Minecraft mc = Minecraft.getInstance();
        long nowMs = System.currentTimeMillis();
        runOnMainThread(mc, () -> {
            syncHeldWeaponContext(mc);
            SoundHandle handle = instance != null ? new McSoundHandle(instance) : null;
            STATE_MACHINE.onSoundPlayed(handle, category, runId, animName, nowMs);
        });
    }

    public static void onLocalPlayerShoot(@Nullable Entity entity) {
        if (isInNetworkMessage()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || entity != mc.player) {
            return;
        }
        runOnMainThread(mc, STATE_MACHINE::onLocalPlayerFire);
    }

    public static void onLocalPlayerConfirmedFire() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return;
        }
        runOnMainThread(mc, STATE_MACHINE::onLocalPlayerFire);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            if (STATE_MACHINE.getActiveCount() > 0) {
                STATE_MACHINE.reset();
            }
            return;
        }
        syncHeldWeaponContext(mc);
        if (++cleanupTickCounter >= 10) {
            cleanupTickCounter = 0;
            STATE_MACHINE.pruneInactive();
        }
    }

    @SubscribeEvent
    public static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        Minecraft mc = Minecraft.getInstance();
        runOnMainThread(mc, STATE_MACHINE::reset);
    }

    private static void syncHeldWeaponContext(Minecraft mc) {
        LocalPlayer player = mc != null ? mc.player : null;
        if (player == null) {
            return;
        }
        int slot = player.getInventory().selected;
        String heldDesc = describeItemStack(player.getMainHandItem());
        String slotKey = slot + ":" + heldDesc;

        String renderedDesc = "";
        try {
            KeepingItemRenderer renderer = KeepingItemRenderer.getRenderer();
            if (renderer != null) {
                ItemStack keeping = renderer.getCurrentItem();
                if (keeping != null) {
                    renderedDesc = describeItemStack(keeping);
                }
            }
        } catch (Throwable ignored) {
        }
        STATE_MACHINE.onWeaponContextUpdate(slotKey, renderedDesc);
    }

    private static String describeItemStack(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "empty";
        }
        IGun iGun = IGun.getIGunOrNull(stack);
        if (iGun != null) {
            ResourceLocation gunId = iGun.getGunId(stack);
            return "gun:" + (gunId != null ? gunId : "unknown");
        }
        if (isLrTacticalLoaded()) {
            try {
                String lrDesc = LrAudioItemBridge.tryDescribeCustomItem(stack);
                if (lrDesc != null) {
                    return lrDesc;
                }
            } catch (Throwable ignored) {
            }
        }
        ResourceLocation itemKey = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return "item:" + (itemKey != null ? itemKey : stack.getItem().getClass().getName());
    }

    private static boolean isLrTacticalLoaded() {
        Boolean cached = lrTacticalLoaded;
        if (cached == null) {
            cached = ModList.get().isLoaded("lrtactical");
            lrTacticalLoaded = cached;
        }
        return cached;
    }

    private static boolean isLocalFirstPersonTarget(@Nullable Entity entity) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || entity != mc.player) {
            return false;
        }
        return mc.options == null || mc.options.getCameraType().isFirstPerson();
    }

    private static void runOnMainThread(@Nullable Minecraft mc, Runnable task) {
        if (mc == null) {
            return;
        }
        if (mc.isSameThread()) {
            task.run();
        } else {
            mc.execute(task);
        }
    }

    private static final class McSoundHandle implements SoundHandle {
        private final SoundInstance instance;
        private boolean stopped = false;

        McSoundHandle(SoundInstance instance) {
            this.instance = instance;
        }

        @Override
        public boolean isActive() {
            if (stopped || instance == null) {
                return false;
            }
            Minecraft mc = Minecraft.getInstance();
            SoundManager sm = mc != null ? mc.getSoundManager() : null;
            return sm != null && sm.isActive(instance);
        }

        @Override
        public void stop() {
            if (stopped || instance == null) {
                return;
            }
            stopped = true;
            try {
                if (instance instanceof GunSoundInstance gunSound) {
                    gunSound.setStop();
                }
                Minecraft mc = Minecraft.getInstance();
                SoundManager sm = mc != null ? mc.getSoundManager() : null;
                if (sm != null) {
                    sm.stop(instance);
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
