package com.example.taczmeshloader.scorpion;

import com.example.taczmeshloader.util.TmlItemData;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** Detached candidate. GunData must be replaced on reload, never edited in place.
 * Declaration validity is not permission to acquire a session or write ammunition.
 */
public final class ScorpionConfig {
    public enum Status { ABSENT, INVALID, VALID }
    public enum Failure { INVALID_DECLARATION, UNREPRESENTABLE_SPREAD, INVALID_GUN_ID }

    public record Resolution(Status status, Binding binding, Failure failure) {
        public Resolution {
            Objects.requireNonNull(status, "status");
            if ((status == Status.VALID) != (binding != null)
                    || (status == Status.INVALID) != (failure != null)) {
                throw new IllegalArgumentException("Inconsistent native control resolution");
            }
        }
        public boolean managed() { return status != Status.ABSENT; }
    }

    private record Cached(WeakReference<GunData> source, NativeDualControl control, Failure failure) {}
    private static final Map<GunData, Cached> CACHE = new WeakHashMap<>();
    private static final Resolution ABSENT = new Resolution(Status.ABSENT, null, null);

    public record Binding(ResourceLocation gunId, GunData source, NativeDualControl control) {
        public Binding {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(control, "control");
            if (!transportable(gunId) || control.profile().length() > NativeControlIdentity.MAX_ID_LENGTH) {
                throw new IllegalArgumentException("Nontransportable native control binding");
            }
        }
        public String profile() { return control.profile(); }
        public Rules rules() { return control.rules(); }
        public NativeDualControl.ModePolicy policy(Mode mode) { return control.policy(mode); }
        public Rules reloadRules(String skin, Mode mode, Target target) {
            var timing = control.reloadTiming(skin, mode, target);
            if (timing == null) return null;
            Rules firing = rules();
            return new Rules(firing.smg(), firing.shotgun(), timing.commitMs(), timing.durationMs(), firing.allocation());
        }
        public boolean sameSource(Binding other) {
            return other != null && source == other.source && gunId.equals(other.gunId)
                    && profile().equals(other.profile());
        }
    }

    /** Tagged standard TaCZ accessors only; arbitrary custom getters are not sandboxed. */
    public static Resolution inspect(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof IGun gun) || !TmlItemData.hasTag(stack)) return ABSENT;
        ResourceLocation gunId = gun.getGunId(stack);
        if (gunId == null) return ABSENT;
        GunData source = TimelessAPI.getCommonGunIndex(gunId).map(index -> index.getGunData()).orElse(null);
        return fromSource(gunId, source);
    }

    /** Registry-independent descriptor entry point. This does not grant item/session ownership. */
    public static Resolution fromSource(ResourceLocation gunId, GunData source) {
        if (source == null) return ABSENT;
        Map<String, Object> parameters = source.getScriptParam();
        if (parameters == null || !parameters.containsKey("tml_dual_control")) return ABSENT;
        if (!transportable(gunId)) return new Resolution(Status.INVALID, null, Failure.INVALID_GUN_ID);
        Cached cached = parsed(source, parameters);
        if (cached.failure() != null) return new Resolution(Status.INVALID, null, cached.failure());
        return new Resolution(Status.VALID, new Binding(gunId, source, cached.control()), null);
    }

    /** Invalid declarations remain managed, so callers cannot turn a parse error into ordinary fire. */
    public static boolean declared(ItemStack stack) { return inspect(stack).managed(); }

    /** Compatibility convenience for callers that distinguish absence from rejected definitions. */
    public static Binding resolve(ItemStack stack) {
        Resolution result = inspect(stack);
        if (result.status() == Status.INVALID) {
            throw new IllegalArgumentException("Invalid native control declaration: " + result.failure().name());
        }
        return result.binding();
    }

    private static boolean transportable(ResourceLocation gunId) {
        return gunId != null && !gunId.getPath().isEmpty()
                && gunId.toString().length() <= NativeControlIdentity.MAX_ID_LENGTH;
    }

    private static synchronized Cached parsed(GunData source, Map<String, Object> parameters) {
        Cached cached = CACHE.get(source);
        if (cached != null && cached.source().get() == source) return cached;
        NativeDualControl control = null;
        Failure failure = null;
        try {
            control = NativeDualControl.read(parameters);
            if (control == null || control.profile().length() > NativeControlIdentity.MAX_ID_LENGTH) {
                failure = Failure.INVALID_DECLARATION;
            }
        } catch (IllegalArgumentException malformed) {
            failure = Failure.INVALID_DECLARATION;
        }
        if (failure == null) {
            try {
                for (Mode mode : Mode.values()) {
                    NativeShotPolicy.project(control.rules().forMode(mode), control.policy(mode), 0, true, false);
                }
            } catch (NativeShotPolicy.SpreadRepresentationException unrepresentable) {
                failure = Failure.UNREPRESENTABLE_SPREAD;
            }
        }
        cached = new Cached(new WeakReference<>(source), failure == null ? control : null, failure);
        CACHE.put(source, cached);
        return cached;
    }

    /** Scales a single side's capacity proportionally with TaCZ extended magazine attachments. */
    public static int scaleCapacity(int baseSideCapacity, int baseTotalAmmo, int effectiveTotalAmmo) {
        if (baseTotalAmmo <= 0 || effectiveTotalAmmo <= 0 || effectiveTotalAmmo == baseTotalAmmo) {
            return baseSideCapacity;
        }
        int scaled = Math.round((float) baseSideCapacity * ((float) effectiveTotalAmmo / (float) baseTotalAmmo));
        return Math.max(1, Math.min(10000, scaled));
    }

    /** Returns Rules with SMG/SHOTGUN side capacities scaled for the currently installed extended mag. */
    public static Rules effectiveRules(ItemStack stack, Binding binding) {
        Rules base = binding.rules();
        int baseTotal = binding.source().getAmmoAmount();
        int extTotal = com.tacz.guns.util.AttachmentDataUtils.getAmmoCountWithAttachment(stack, binding.source());
        if (baseTotal <= 0 || extTotal <= 0 || extTotal == baseTotal) {
            return base;
        }
        ModeSpec smg = base.smg();
        ModeSpec sg = base.shotgun();
        int smgCap = Math.max(smg.ammoCost(), scaleCapacity(smg.capacity(), baseTotal, extTotal));
        int sgCap = Math.max(sg.ammoCost(), scaleCapacity(sg.capacity(), baseTotal, extTotal));
        if (smgCap == smg.capacity() && sgCap == sg.capacity()) {
            return base;
        }
        ModeSpec smgScaled = new ModeSpec(smgCap, smg.intervalMs(), smg.pellets(), smg.ammoCost(),
                smg.spread(), smg.damageMultiplier(), smg.automatic(), smg.damageAdjust());
        ModeSpec sgScaled = new ModeSpec(sgCap, sg.intervalMs(), sg.pellets(), sg.ammoCost(),
                sg.spread(), sg.damageMultiplier(), sg.automatic(), sg.damageAdjust());
        return new Rules(smgScaled, sgScaled, base.reloadCommitMs(), base.reloadDurationMs(), base.allocation());
    }

    /** Reload timing combined with attachment-scaled side capacities for the requested skin/mode/target. */
    public static Rules effectiveReloadRules(ItemStack stack, Binding binding, String skin, Mode mode, Target target) {
        var timing = binding.control().reloadTiming(skin, mode, target);
        if (timing == null) return null;
        Rules firing = effectiveRules(stack, binding);
        return new Rules(firing.smg(), firing.shotgun(), timing.commitMs(), timing.durationMs(), firing.allocation());
    }

    private ScorpionConfig() {}
}
