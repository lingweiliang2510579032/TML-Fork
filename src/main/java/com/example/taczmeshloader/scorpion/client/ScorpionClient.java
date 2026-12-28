package com.example.taczmeshloader.scorpion.client;

import com.example.taczmeshloader.compat.TaczClockCompat;
import com.example.taczmeshloader.scorpion.*;
import com.example.taczmeshloader.nzmfx.NzmScorpionFx;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.client.animation.statemachine.GunAnimationConstant;
import com.tacz.guns.client.input.AimKey;
import com.tacz.guns.client.input.ShootKey;
import com.tacz.guns.client.sound.SoundPlayManager;
import com.tacz.guns.resource.modifier.custom.SilenceModifier;
import com.tacz.guns.api.entity.IGunOperator;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import com.example.taczmeshloader.util.TmlItemData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;

@EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class ScorpionClient {
    private static final ResourceLocation HUD_OVERLAY = ResourceLocation.fromNamespaceAndPath("tacz", "tac_gun_hud_overlay");
    private record HudText(Snapshot snapshot, String ammo, String status) {}
    private static HudText hudText;
    private static long sequence, lastHeldAt;
    private static int held;
    private static boolean releaseRequired = true;
    private static final ScorpionInputLatch inputLatch = new ScorpionInputLatch();
    private static Side effectSide;
    private static ItemStack equippedStack = ItemStack.EMPTY;

    public static boolean active() {
        var player = Minecraft.getInstance().player;
        return player != null && ScorpionItems.isScorpion(player.getMainHandItem());
    }
    static boolean matches(ScorpionClientView.View view) {
        return renderable(view);
    }
    /** Validated local renderer lookup; the normal path allocates no UUIDs or NBT values. */
    static boolean renderable(ScorpionClientView.View view) {
        var player = Minecraft.getInstance().player;
        return view != null && player != null && player.isAlive() && !player.isSpectator()
                && ScorpionClientView.forEntity(player, player.getMainHandItem()) == view;
    }
    /** Pose continuation only: the renderer still requires a confirmed shot serial before starting fire. */
    public static boolean triggerHeld(ItemStack gun, ScorpionState.Side side) {
        var view = ScorpionClientView.raw();
        var player = Minecraft.getInstance().player;
        return side != null && gun != null && player != null && renderable(view)
                && (gun == player.getMainHandItem()
                || (gun == com.example.taczmeshloader.client.RenderedHand.stack()
                && sameGunId(gun, view.gunIdText())))
                && (held & (1 << side.ordinal())) != 0;
    }

    private static boolean sameGunId(ItemStack stack, String expectedGunId) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof com.tacz.guns.api.item.IGun)) return false;
        var tag = TmlItemData.getTag(stack);
        return tag != null
                && expectedGunId.equals(tag.getString(com.tacz.guns.api.item.nbt.GunItemDataAccessor.GUN_ID_TAG));
    }
    private static void releaseDryFire(int released) {
        if ((released & 1) != 0) NzmScorpionFx.dryFireReleased(Side.LEFT);
        if ((released & 2) != 0) NzmScorpionFx.dryFireReleased(Side.RIGHT);
    }
    public static void receive(ScorpionNetwork.State message) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !(mc.level.getEntity(message.entityId()) instanceof Player owner)) return;
        if (!owner.getUUID().equals(message.ownerUuid())) return;
        ScorpionClientView.View old = ScorpionClientView.forEntity(owner, owner.getMainHandItem());
        long now = ScorpionClock.nowMillis();
        var view = ScorpionClientView.accept(owner, message, now);
        if (view == null) return;
        NzmScorpionFx.updateRemote(owner, view, now);
        if (owner != mc.player) return;
        boolean same = old != null && old.identity().equals(view.identity()) && old.binding().sameSource(view.binding());
        if (!same) {
            releaseDryFire(held);
            inputLatch.clear();
            held = 0; releaseRequired = true;
        }
        sequence = Math.max(sequence, message.sequence() + 1);
        equippedStack = mc.player.getMainHandItem();
        ScorpionClientView.publish(view);
        NzmScorpionFx.update(view, now);
        updateHud(view);
        if (same) {
            for (Side side : Side.values()) {
                if (view.snapshot().shots(side) > old.snapshot().shots(side)) effect(side);
            }
            boolean reloadEventChanged = view.snapshot().reloading()
                    && (view.snapshot().reloadStartedAt() != old.snapshot().reloadStartedAt()
                    || (view.snapshot().leftReloadStartedAt() > 0L && view.snapshot().leftReloadStartedAt() != old.snapshot().leftReloadStartedAt())
                    || (view.snapshot().rightReloadStartedAt() > 0L && view.snapshot().rightReloadStartedAt() != old.snapshot().rightReloadStartedAt()));
            if (reloadEventChanged && !NzmScorpionFx.ownsSound(equippedStack)) {
                TimelessAPI.getGunDisplay(mc.player.getMainHandItem()).ifPresent(display -> SoundPlayManager.playReloadSound(mc.player, display, false));
            }
            if (view.mode() != old.mode()) {
                if (!NzmScorpionFx.ownsSound(equippedStack))
                    TimelessAPI.getGunDisplay(mc.player.getMainHandItem()).ifPresent(display -> SoundPlayManager.playFireSelectSound(mc.player, display));
            }
        }
    }
    /** Side visible to native GunFireEvent listeners for muzzle/ejection integrations during that callback. */
    public static Side effectSide() { return effectSide; }
    private static void effect(Side side) {
        var mc = Minecraft.getInstance();
        var eventView = ScorpionClientView.current();
        if (mc.player == null || eventView == null) return;
        ItemStack stack = mc.player.getMainHandItem();
        Side previousEffectSide = effectSide;
        effectSide = side;
        try {
            // Native listeners supply TaCZ camera recoil, first-person recoil and casing behavior.
            if (NeoForge.EVENT_BUS.post(new GunFireEvent(mc.player, stack, LogicalSide.CLIENT)).isCanceled()) return;
            if (stack != mc.player.getMainHandItem() || ScorpionClientView.current() != eventView) return;
            TimelessAPI.getGunDisplay(stack).ifPresent(display -> {
                if (display.getAnimationStateMachine() != null) display.getAnimationStateMachine().trigger(GunAnimationConstant.INPUT_SHOOT);
                if (!NzmScorpionFx.ownsSound(stack)) TimelessAPI.getCommonGunIndex(eventView.gunId()).ifPresent(index -> {
                    var cache = IGunOperator.fromLivingEntity(mc.player).getCacheProperty();
                    boolean silenced = cache != null && cache.<it.unimi.dsi.fastutil.Pair<Integer, Boolean>>getCache(SilenceModifier.ID).right();
                    if (silenced) SoundPlayManager.playSilenceSound(mc.player, display, index.getGunData());
                    else SoundPlayManager.playShootSound(mc.player, display, index.getGunData());
                });
            });
        } finally { effectSide = previousEffectSide; }
    }
    public static void request(ScorpionNetwork.Action action) {
        var mc = Minecraft.getInstance(); var view = ScorpionClientView.raw();
        if (!matches(view) || mc.player == null) return;
        long base = IClientPlayerGunOperator.fromLocalPlayer(mc.player).getDataHolder().clientBaseTimestamp;
        if (base < 0) return;
        ScorpionNetwork.sendToServer(new ScorpionNetwork.Input(view.gunId(), view.slot(),
                view.instanceId(), view.equipToken(), sequence++, TaczClockCompat.nowMillis() - base, action, held, view.profile()));
    }
    @SubscribeEvent public static void mousePress(net.neoforged.neoforge.client.event.InputEvent.MouseButton.Post event) {
        var mc = Minecraft.getInstance();
        if (event.getAction() != org.lwjgl.glfw.GLFW.GLFW_PRESS || !active() || releaseRequired
                || mc.screen != null || !mc.isWindowActive() || mc.isPaused()) return;
        int mask = (ShootKey.SHOOT_KEY.matchesMouse(event.getButton()) ? 1 : 0)
                | (AimKey.AIM_KEY.matchesMouse(event.getButton()) ? 2 : 0);
        inputLatch.press(mask);
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        ScorpionClientView.tick();
        var mc = Minecraft.getInstance(); var view = ScorpionClientView.raw();
        if (!matches(view)) {
            NzmScorpionFx.cancelWalking();
            releaseDryFire(held);
            inputLatch.clear();
            held = 0; lastHeldAt = 0; releaseRequired = true; equippedStack = ItemStack.EMPTY; hudText = null; ScorpionClientView.clear(); return;
        }
        equippedStack = mc.player.getMainHandItem();
        if (!mc.options.getCameraType().isFirstPerson() || mc.options.hideGui) NzmScorpionFx.cancelWalking();
        int down = inputLatch.sample((ShootKey.SHOOT_KEY.isDown() ? 1 : 0) | (AimKey.AIM_KEY.isDown() ? 2 : 0));
        if (mc.screen != null || !mc.isWindowActive() || mc.isPaused()) {
            NzmScorpionFx.cancelWalking();
            inputLatch.clear();
            releaseDryFire(held);
            if (held != 0) { held = 0; request(ScorpionNetwork.Action.HELD); }
            releaseRequired = true; return;
        }
        if (releaseRequired) {
            if (down == 0) releaseRequired = false;
            else down = 0;
        }
        long now = ScorpionClock.nowMillis();
        int pressed = down & ~held;
        releaseDryFire(held & ~down);
        for (Side side : Side.values()) {
            boolean sideBlocked = view.binding().control().singleSideAutoReload()
                    ? com.example.taczmeshloader.nzmrender.NativeSidePose.blocked(view.reloadKind(), side)
                    : view.snapshot().reloading();
            if (!sideBlocked && (pressed & (1 << side.ordinal())) != 0 && view.snapshot().ammo(side) == 0) {
                NzmScorpionFx.dryFire(view, side, now);
            }
        }
        if (down != held || now - lastHeldAt >= 200) {
            held = down; request(ScorpionNetwork.Action.HELD); lastHeldAt = now;
        }
        // The server owns the firing clock; input sends only actual edges and bounded heartbeats.
    }
    private static void updateHud(ScorpionClientView.View view) {
        Snapshot state = view.snapshot();
        if (hudText != null) {
            Snapshot old = hudText.snapshot();
            if (old.leftAmmo() == state.leftAmmo() && old.rightAmmo() == state.rightAmmo()
                    && old.mode() == state.mode() && old.reloadTarget() == state.reloadTarget()
                    && old.splitReload() == state.splitReload()) return;
        }
        String mode = state.mode() == Mode.SMG ? "冲锋枪" : "霰弹枪";
        String reload = state.splitReload() ? " · 双侧独立换弹" : switch (state.reloadTarget()) {
            case NONE -> ""; case LEFT -> " · 左侧换弹"; case RIGHT -> " · 右侧换弹"; case BOTH -> " · 双侧换弹";
        };
        hudText = new HudText(state, "左 " + state.leftAmmo() + "  |  右 " + state.rightAmmo(), mode + reload);
    }
    @SubscribeEvent public static void hud(RenderGuiLayerEvent.Pre event) {
        if (!HUD_OVERLAY.equals(event.getName())) return;
        var view = ScorpionClientView.current();
        if (view == null && !active()) return;
        event.setCanceled(true);
        var mc = Minecraft.getInstance(); HudText text = hudText;
        if (view == null || text == null || mc.options.hideGui) return;
        var graphics = event.getGuiGraphics(); int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        graphics.drawString(mc.font, text.ammo(), width - mc.font.width(text.ammo()) - 16, height - 43, 0xFFFFFF);
        graphics.drawString(mc.font, text.status(), width - mc.font.width(text.status()) - 16, height - 29, 0xBBBBBB);
    }
    @SubscribeEvent public static void logout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        NzmScorpionFx.cancelWalking();
        releaseDryFire(held);
        inputLatch.clear();
        held = 0;
        lastHeldAt = 0;
        sequence = 0;
        releaseRequired = true;
        equippedStack = ItemStack.EMPTY;
        hudText = null;
        ScorpionClientView.clearAll();
        NzmScorpionFx.clear();
    }
    private ScorpionClient() {}
}
