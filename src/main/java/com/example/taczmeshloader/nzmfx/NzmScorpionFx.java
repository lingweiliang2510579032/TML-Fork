package com.example.taczmeshloader.nzmfx;

import com.example.taczmeshloader.render.GpuStageTimer;
import com.example.taczmeshloader.scorpion.NativeProjectileOrigin;
import com.example.taczmeshloader.scorpion.ScorpionClock;
import com.example.taczmeshloader.scorpion.ScorpionConfig;
import com.example.taczmeshloader.scorpion.ScorpionItems;
import com.example.taczmeshloader.scorpion.ScorpionState;
import com.example.taczmeshloader.scorpion.client.ScorpionClient;
import com.example.taczmeshloader.scorpion.client.ScorpionClientView;
import com.example.taczmeshloader.util.TmlDebug;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.api.TimelessAPI;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Scorpion-only confirmed-shot bridge with its own source-data backend installed by default.
 * No fallback particles, fallback sound or changes to FxParticles/COP are made here.
 * Call update on the client thread, then render after the current gun pose has been sampled.
 */
public final class NzmScorpionFx {
    @FunctionalInterface
    public interface AnchorProvider {
        /** Full UE-source-centimetres to camera-relative view matrix for this frame and this side. */
        boolean sourceToView(ScorpionState.Side side, String socket, Matrix4f out);

        /** Calibrated view units per source centimetre, excluding emitter/component scale. */
        default float sourceUnitScale(ScorpionState.Side side) {
            return Float.NaN;
        }

        /** Current presentation-owned muzzle. Unknown providers do not invent an anchor. */
        default String muzzleSocket(ScorpionState.Side side) {
            return null;
        }

        default boolean muzzleToView(ScorpionState.Side side, Matrix4f out) {
            if (side == null) return false;
            String socket = muzzleSocket(side);
            return socket != null && !socket.isBlank() && sourceToView(side, socket, out);
        }
    }

    public record Shot(ScorpionState.Side side, long serial, long firedAtMs,
                       ScorpionState.Mode mode, String skinId) {}

    /**
     * Backend implementations must preserve source modules/materials/event mixing, and report
     * unsupported assets instead of replacing them.
     */
    public interface SourceBackend {
        default void update(ScorpionClientView.View view, long nowMs) {}
        default void confirmedShot(Shot shot, ScorpionClientView.View view, long nowMs) {}
        default void animation(ScorpionState.Side side, String sourceClip, float sourceSeconds, long startedAtMs, long nowMs) {}
        default void actorEvent(String sourceTag, long actionStartedAtMs, long nowMs) {}
        default void dryFire(ScorpionClientView.View view, ScorpionState.Side side, long pressStartedAtMs, long nowMs) {}
        default void dryFireReleased(ScorpionState.Side side) {}
        default void walking(boolean eligible, long nowMs) {}
        default void walking(boolean eligible, boolean hardStop, long nowMs) {
            walking(eligible, nowMs);
        }
        default void cancelWalking() {}
        default void inspecting(boolean active) {}
        default void endInspect(boolean interrupted) {
            if (interrupted) cancelInspect();
        }
        default void endInspect(boolean interrupted, long nowMs) {
            endInspect(interrupted);
        }
        default void cancelInspect() {}
        default void sourceVariable(String tag, int value) {}
        default int sourceVariableValue(String tag, int fallback) {
            return fallback;
        }
        default void reloadResources() { clear(); }
        void emitShot(Shot shot, AnchorProvider anchors, long nowMs);
        void render(PoseStack pose, MultiBufferSource buffers, AnchorProvider anchors, long nowMs);
        void clear();
    }

    public record Status(boolean backendInstalled, long coalescedShots, long overwrittenPendingShots,
                         long unavailableBackendShots, long unavailableAnchorFrames) {}

    private static final ScorpionFxSerials SERIALS = new ScorpionFxSerials();
    private static final Matrix4f ANCHOR = new Matrix4f();
    private static SourceBackend backend = new ScorpionNativeBackend();
    private static ScorpionClientView.View current;
    private static Shot leftPending, rightPending;
    private static long overwritten, unavailableBackend, unavailableAnchor;

    /** Explicit installation is required; installing a backend never replays old shot serials. */
    public static void install(SourceBackend sourceBackend) {
        clear();
        backend = Objects.requireNonNull(sourceBackend, "sourceBackend");
    }

    public static ScorpionState.Target activeSingleReloadTarget() {
        ScorpionClientView.View v = current;
        if (v == null || !v.binding().control().singleSideAutoReload()) return ScorpionState.Target.NONE;
        ScorpionState.Target kind = v.reloadKind();
        return (kind == ScorpionState.Target.LEFT || kind == ScorpionState.Target.RIGHT) ? kind : ScorpionState.Target.NONE;
    }

    public static void update(ScorpionClientView.View view, long nowMs) {
        if (view == null) {
            clear();
            return;
        }
        if (current != null && (!current.instanceId().equals(view.instanceId())
                || !current.equipToken().equals(view.equipToken()) || current.slot() != view.slot())) clear();
        if (current != null && (view.leftFireSerial() < current.leftFireSerial()
                || view.rightFireSerial() < current.rightFireSerial())) clear();
        if (current != null && !Objects.equals(current.skinId(), view.skinId())) {
            leftPending = rightPending = null;
            if (backend != null) backend.clear();
        }
        int changed = SERIALS.observe(view.instanceId(), view.equipToken(), view.slot(),
                view.leftFireSerial(), view.rightFireSerial());
        current = view;
        backend.update(view, nowMs);
        if ((changed & ScorpionFxSerials.LEFT) != 0) {
            if (leftPending != null) overwritten++;
            leftPending = new Shot(ScorpionState.Side.LEFT, view.leftFireSerial(),
                    view.leftFireStartedAtMs(), view.mode(), view.skinId());
            backend.confirmedShot(leftPending, view, nowMs);
        }
        if ((changed & ScorpionFxSerials.RIGHT) != 0) {
            if (rightPending != null) overwritten++;
            rightPending = new Shot(ScorpionState.Side.RIGHT, view.rightFireSerial(),
                    view.rightFireStartedAtMs(), view.mode(), view.skinId());
            backend.confirmedShot(rightPending, view, nowMs);
        }
        if (changed != 0) {
            com.example.taczmeshloader.client.audio.FirstPersonWeaponAudioTracker.onLocalPlayerConfirmedFire();
        }
    }

    /** Call once per sampled rig; null side is the shared arms track. Source seconds are not Minecraft ticks. */
    public static void animation(ScorpionState.Side side, String sourceClip, float sourceSeconds, long startedAtMs, long nowMs) {
        if (current != null && sourceClip != null && Float.isFinite(sourceSeconds)) {
            backend.animation(side, sourceClip, sourceSeconds, startedAtMs, nowMs);
        }
    }

    /** Actual actor/runner start, not an animation notify. */
    public static void actorEvent(String sourceTag, long actionStartedAtMs, long nowMs) {
        if (current != null) backend.actorEvent(sourceTag, actionStartedAtMs, nowMs);
    }

    /** Local physical press edge only; release must rearm this side. Does not consume any shot serial. */
    public static void dryFire(ScorpionClientView.View view, ScorpionState.Side side, long nowMs) {
        actorDryFire(view, side, nowMs, nowMs);
    }

    /** A genuine local actor press, with the same stable press start on repeated callbacks. Not a clip notify. */
    public static void actorDryFire(ScorpionClientView.View view, ScorpionState.Side side, long pressStartedAtMs, long nowMs) {
        if (view != null && view == current && view == ScorpionClientView.current() && side != null) {
            backend.dryFire(view, side, pressStartedAtMs, nowMs);
        }
    }

    /** Physical release, or input cancellation on focus/GUI loss. No sound is posted here. */
    public static void dryFireReleased(ScorpionState.Side side) {
        backend.dryFireReleased(side);
    }

    /** Local FPP movement adaptation, separate from source actor/animation events. */
    public static void walking(boolean idle, long nowMs) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        boolean baseValid = current != null && current == ScorpionClientView.current()
                && player != null && mc.options.getCameraType().isFirstPerson() && !mc.options.hideGui
                && mc.screen == null && mc.isWindowActive() && !mc.isPaused()
                && player.isAlive() && !player.isSpectator() && !player.isPassenger()
                && player.onGround() && !player.isFallFlying() && !player.isSwimming()
                && (!player.isSprinting() || player.isCrouching())
                && idle && !current.snapshot().reloading()
                && !ScorpionClient.triggerHeld(player.getMainHandItem(), ScorpionState.Side.LEFT)
                && !ScorpionClient.triggerHeld(player.getMainHandItem(), ScorpionState.Side.RIGHT)
                && ScorpionNativeAudio.walkEasterSkin(current.skinId());
        boolean moving = baseValid
                && (player.input.forwardImpulse != 0 || player.input.leftImpulse != 0)
                && (Math.pow(player.getX() - player.xo, 2) + Math.pow(player.getZ() - player.zo, 2) > 1.0e-8);
        backend.walking(moving, !baseValid, nowMs);
    }

    public static void cancelWalking() {
        backend.cancelWalking();
    }

    public static void inspecting(boolean active) {
        if (backend != null) backend.inspecting(active);
    }

    public static void endInspect(boolean interrupted) {
        endInspect(interrupted, ScorpionClock.nowMillis());
    }

    public static void endInspect(boolean interrupted, long nowMs) {
        if (backend != null) backend.endInspect(interrupted, nowMs);
    }

    public static void cancelInspect() {
        endInspect(true);
    }

    public static void sourceVariable(String tag, int value) {
        if (current != null && backend != null) backend.sourceVariable(tag, value);
    }

    public static Optional<float[]> resolveTracerColor(NativeProjectileOrigin origin) {
        if (origin == null) return Optional.empty();
        ScorpionClientView.View live = current;
        if (live != null && Objects.equals(live.instanceId(), origin.identity().instance())
                && Objects.equals(live.equipToken(), origin.identity().token())) {
            ExGunFxProfile profile = ExGunFxProfile.get();
            String varName = profile.dualTracerStateVariable();
            int stateVal = (varName.isEmpty() || backend == null) ? 0 : backend.sourceVariableValue(varName, 0);
            return profile.resolveDualTracerColor(live.skinId(), stateVal, origin.side());
        }
        return ScorpionRemoteFx.resolveTracerColor(origin);
    }

    public static Map<ResourceLocation, Boolean> preloadAsync(ResourceManager rm, String namespace) {
        return ScorpionNativeAudio.preload(rm, namespace);
    }

    public static void reloadResources() {
        ExGunFxProfile.invalidate();
        clear();
        ScorpionRemoteFx.clear();
        backend.reloadResources();
    }

    public static void updateRemote(Player owner, ScorpionClientView.View view, long nowMs) {
        ScorpionRemoteFx.update(owner, view, nowMs);
    }

    public static void tickRemote(long nowMs) {
        ScorpionRemoteFx.tick(nowMs);
    }

    public static void animationRemote(Player owner, ScorpionState.Side side, String sourceClip, float sourceSeconds, long startedAtMs, long nowMs) {
        ScorpionRemoteFx.animation(owner, side, sourceClip, sourceSeconds, startedAtMs, nowMs);
    }

    public static void actorEventRemote(Player owner, String sourceTag, long actionStartedAtMs, long nowMs) {
        ScorpionRemoteFx.actorEvent(owner, sourceTag, actionStartedAtMs, nowMs);
    }

    public static void renderRemote(Player owner, PoseStack pose, MultiBufferSource buffers, AnchorProvider anchors, long nowMs) {
        int tok = GpuStageTimer.push(GpuStageTimer.Stage.FX_PARTICLES);
        try {
            ScorpionRemoteFx.render(owner, pose, buffers, anchors, nowMs);
        } finally {
            GpuStageTimer.pop(tok);
        }
    }

    public static int remoteContexts() {
        return ScorpionRemoteFx.count();
    }

    public static NativeStatus remoteStatus(UUID owner) {
        return ScorpionRemoteFx.status(owner);
    }

    public static Status remoteSerialStatus(UUID owner) {
        return ScorpionRemoteFx.serialStatus(owner);
    }

    /** Read-only ownership policy, for CLIENT TaCZ sound gates; independent of camera and cache arrival order. */
    public static boolean ownsSound(ItemStack stack) {
        return stack != null && com.example.taczmeshloader.util.TmlItemData.hasTag(stack) && ScorpionItems.isScorpion(stack);
    }

    public static boolean ownsSound(ResourceLocation gunId) {
        if (gunId == null) return false;
        var index = TimelessAPI.getCommonGunIndex(gunId).orElse(null);
        return index != null && ScorpionConfig.fromSource(gunId, index.getGunData()).managed();
    }

    public record NativeStatus(long audioPlayed, long audioExpired, long audioLate, long missingAudio, long unsupportedAudio,
                               long particleDraws, long missingMaterials, long missingMeshes, long unsupportedParticleModules) {}

    public static NativeStatus nativeStatus() {
        return backend instanceof ScorpionNativeBackend nativeBackend ? nativeBackend.status() : null;
    }

    public static void render(PoseStack pose, MultiBufferSource buffers, AnchorProvider anchors, long nowMs) {
        int tok = GpuStageTimer.push(GpuStageTimer.Stage.FX_PARTICLES);
        try {
            ScorpionClientView.View live = ScorpionClientView.current();
            DIAG.renderCalls++;
            if (live == null || current == null || !live.instanceId().equals(current.instanceId())
                    || !live.equipToken().equals(current.equipToken()) || live.slot() != current.slot()
                    || !Objects.equals(live.skinId(), current.skinId())) {
                if (live == null) DIAG.liveNull++;
                else if (current == null) DIAG.currentNull++;
                else DIAG.mismatch++;
                DIAG.report(nowMs);
                clear();
                return;
            }
            if (backend == null) {
                if (leftPending != null) unavailableBackend++;
                if (rightPending != null) unavailableBackend++;
                leftPending = rightPending = null;
                return;
            }
            if (leftPending != null && emit(leftPending, anchors, nowMs)) leftPending = null;
            if (rightPending != null && emit(rightPending, anchors, nowMs)) rightPending = null;
            backend.render(pose, buffers, anchors, nowMs);
            DIAG.rendered++;
            DIAG.report(nowMs);
        } finally {
            GpuStageTimer.pop(tok);
        }
    }

    /** Throttled diagnostics gated on TmlDebug.ENABLED (-Dtml.debug=true). */
    private static final class Diag {
        static final boolean ENABLED = TmlDebug.ENABLED && Boolean.parseBoolean(System.getProperty("tml.nzmFxDiag", "true"));
        long renderCalls, rendered, liveNull, currentNull, mismatch, emitted;
        long lastLogMs, lastCalls = -1;

        void report(long nowMs) {
            if (!ENABLED || nowMs - lastLogMs < 3000 || renderCalls == lastCalls) return;
            lastLogMs = nowMs;
            lastCalls = renderCalls;
            NativeStatus s = nativeStatus();
            com.mojang.logging.LogUtils.getLogger().info("[NzmFxDiag] calls={} rendered={} liveNull={} currentNull={} mismatch={} emitted={} anchorFail={} backend={} status={}",
                    renderCalls, rendered, liveNull, currentNull, mismatch, emitted, unavailableAnchor,
                    backend == null ? "none" : backend.getClass().getSimpleName(), s);
        }
    }

    private static final Diag DIAG = new Diag();

    private static boolean emit(Shot shot, AnchorProvider anchors, long nowMs) {
        if (!anchors.muzzleToView(shot.side(), ANCHOR)) {
            unavailableAnchor++;
            return false;
        }
        backend.emitShot(shot, anchors, nowMs);
        DIAG.emitted++;
        return true;
    }

    public static Status status() {
        return new Status(backend != null, SERIALS.coalescedShots(), overwritten,
                unavailableBackend, unavailableAnchor);
    }

    public static void clear() {
        current = null;
        leftPending = rightPending = null;
        SERIALS.reset();
        if (backend != null) backend.clear();
    }

    private NzmScorpionFx() {}
}
