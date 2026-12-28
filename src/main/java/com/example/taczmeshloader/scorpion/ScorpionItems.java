package com.example.taczmeshloader.scorpion;

import com.example.taczmeshloader.util.TmlItemData;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.nbt.GunItemDataAccessor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import static com.example.taczmeshloader.scorpion.ScorpionState.*;

/** Standard server-thread TaCZ NBT only. Observation never grants ammunition write permission. */
public final class ScorpionItems {
    private static final String KEY = "TmlScorpion";
    private static final class SaveIdentity {
        final ItemStack stack;
        final Item item;
        final ResourceLocation gunId;
        final UUID instance;
        final String profile;
        final UUID lease;
        final ScorpionState state;
        int lastMirroredTotal = -1;

        SaveIdentity(ItemStack stack, Item item, ResourceLocation gunId,
                     UUID instance, String profile, UUID lease, ScorpionState state) {
            this.stack = stack;
            this.item = item;
            this.gunId = gunId;
            this.instance = instance;
            this.profile = profile;
            this.lease = lease;
            this.state = state;
        }

        ItemStack stack() { return stack; }
        Item item() { return item; }
        ResourceLocation gunId() { return gunId; }
        UUID instance() { return instance; }
        String profile() { return profile; }
        UUID lease() { return lease; }
        ScorpionState state() { return state; }
    }

    record ReconcileResult(boolean sawDelta, int applied) {
        static final ReconcileResult NONE = new ReconcileResult(false, 0);
    }
    private static final Map<ScorpionState, SaveIdentity> BY_STATE = new IdentityHashMap<>();
    private static final Map<ItemStack, SaveIdentity> BY_STACK = new IdentityHashMap<>();
    // Also retains failed handoffs: an uncertain write must never reopen native fire or acquisition.
    private static final Map<ItemStack, Boolean> HANDOFF = new IdentityHashMap<>();

    /** ABI name retained; includes INVALID and pending authority handoff, never a fixed gun ID. */
    public static boolean isScorpion(ItemStack stack) {
        return stack != null && !stack.isEmpty() && (BY_STACK.containsKey(stack) || HANDOFF.containsKey(stack)
                || ScorpionConfig.declared(stack) || pendingPayload(stack));
    }
    /** Read-only ABI: null until explicit acquisition creates an Instance. */
    public static UUID instance(ItemStack stack) {
        CompoundTag tag = data(stack);
        return tag.hasUUID("Instance") ? tag.getUUID("Instance") : null;
    }
    static boolean matchesInstance(ItemStack stack, UUID expected) {
        return expected != null && expected.equals(instance(stack));
    }
    private static CompoundTag data(ItemStack stack) {
        CompoundTag root = TmlItemData.getTag(stack);
        if (root == null || !root.contains(KEY)) return new CompoundTag();
        if (!root.contains(KEY, Tag.TAG_COMPOUND)) throw bad("Invalid control compound");
        return root.getCompound(KEY);
    }
    private static boolean pendingPayload(ItemStack stack) {
        CompoundTag root = TmlItemData.getTag(stack);
        if (root == null || !root.contains(KEY)) return false;
        if (!root.contains(KEY, Tag.TAG_COMPOUND)) return true;
        CompoundTag tag = root.getCompound(KEY);
        if (!tag.contains("Schema")) return tag.contains("Left") || tag.contains("Right")
                || tag.contains("Authority") || tag.contains("Profile") || tag.contains("Lease");
        // Malformed native markers stay managed until validated by the controlled handoff entry.
        return !validNativeMarker(stack, tag);
    }
    private static ResourceLocation gunId(ItemStack stack) {
        CompoundTag root = TmlItemData.getTag(stack);
        if (stack.isEmpty() || !(stack.getItem() instanceof GunItemDataAccessor) || root == null
                || !root.contains(GunItemDataAccessor.GUN_ID_TAG, Tag.TAG_STRING)) return null;
        ResourceLocation id = ResourceLocation.tryParse(root.getString(GunItemDataAccessor.GUN_ID_TAG));
        return id != null && !id.getPath().isEmpty() && id.toString().length() <= NativeControlIdentity.MAX_ID_LENGTH ? id : null;
    }
    private static int nativeTotal(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof GunItemDataAccessor)) throw bad("Unsupported gun accessor");
        CompoundTag root = TmlItemData.getTag(stack);
        if (root == null) root = new CompoundTag();
        String countKey = GunItemDataAccessor.GUN_CURRENT_AMMO_COUNT_TAG;
        String chamberKey = GunItemDataAccessor.GUN_HAS_BULLET_IN_BARREL;
        if ((root.contains(countKey) && !root.contains(countKey, Tag.TAG_INT))
                || (root.contains(chamberKey) && !root.contains(chamberKey, Tag.TAG_BYTE))) throw bad("Invalid native ammunition type");
        int chamber = root.getByte(chamberKey);
        long total = (long) root.getInt(countKey) + chamber;
        if (root.getInt(countKey) < 0 || chamber < 0 || chamber > 1 || total > 40000) throw bad("Invalid native ammunition total");
        return (int) total;
    }
    private static int total(CompoundTag tag) {
        if (!tag.contains("Left", Tag.TAG_INT) || !tag.contains("Right", Tag.TAG_INT)) throw bad("Missing physical ledger");
        int left = tag.getInt("Left"), right = tag.getInt("Right");
        if (left < 0 || right < 0 || left > 20000 || right > 20000) throw bad("Invalid physical ledger");
        return left + right;
    }
    private static ScorpionState neutral(int total) {
        if (total < 0 || total > 40000) throw bad("Unrepresentable physical total");
        return ScorpionState.restore((total + 1) / 2, total / 2, Mode.SMG, -1, -1, 0, 0, 0);
    }
    private static ScorpionState gameplay(CompoundTag tag) {
        total(tag);
        for (String key : new String[]{"LeftAt", "RightAt", "LeftShots", "RightShots", "Revision"})
            if (!tag.contains(key, Tag.TAG_LONG)) throw bad("Invalid saved timing or serial");
        if (!tag.contains("Mode", Tag.TAG_STRING) || tag.getLong("LeftAt") < -1 || tag.getLong("RightAt") < -1)
            throw bad("Invalid saved mode or timing");
        return ScorpionState.restore(tag.getInt("Left"), tag.getInt("Right"), Mode.valueOf(tag.getString("Mode")),
                tag.getLong("LeftAt"), tag.getLong("RightAt"), tag.getLong("LeftShots"), tag.getLong("RightShots"), tag.getLong("Revision"));
    }
    private static boolean noGameplay(CompoundTag tag) {
        for (String key : new String[]{"Left", "Right", "Mode", "LeftAt", "RightAt", "LeftShots", "RightShots", "Revision", "Profile", "Lease"})
            if (tag.contains(key)) return false;
        return true;
    }
    private static boolean validNativeMarker(ItemStack stack, CompoundTag tag) {
        ResourceLocation id = gunId(stack);
        return tag.contains("Schema", Tag.TAG_INT) && tag.getInt("Schema") == 2
                && tag.contains("Authority", Tag.TAG_STRING) && tag.getString("Authority").equals("native")
                && tag.hasUUID("Instance") && tag.contains("GunId", Tag.TAG_STRING)
                && id != null && id.toString().equals(tag.getString("GunId")) && noGameplay(tag);
    }
    private static int schema(ItemStack stack, CompoundTag tag) {
        if (!tag.contains("Schema")) {
            if (!noGameplay(tag) || tag.contains("Authority") || tag.contains("GunId")
                    || (tag.contains("Instance") && !tag.hasUUID("Instance"))) throw bad("Incomplete saved control state");
            return 0;
        }
        if (!tag.contains("Schema", Tag.TAG_INT)) throw bad("Invalid schema type");
        int schema = tag.getInt("Schema");
        if (schema == 1) {
            if (tag.contains("Profile") || tag.contains("Authority") || tag.contains("Lease") || tag.contains("GunId")
                    || !tag.hasUUID("Instance")) throw bad("Invalid unprofiled schema");
            total(tag); return 1;
        }
        if (schema != 2) throw bad("Unknown control schema");
        if (validNativeMarker(stack, tag)) return 0;
        String profile = tag.getString("Profile");
        ResourceLocation parsed = ResourceLocation.tryParse(profile), id = gunId(stack);
        if (!tag.contains("Authority", Tag.TAG_STRING) || !tag.getString("Authority").equals("dual")
                || !tag.contains("Profile", Tag.TAG_STRING) || parsed == null || parsed.getPath().isEmpty()
                || !profile.equals(parsed.toString()) || profile.length() > NativeControlIdentity.MAX_ID_LENGTH
                || !tag.hasUUID("Instance") || !tag.hasUUID("Lease") || !tag.contains("GunId", Tag.TAG_STRING)
                || id == null || !id.toString().equals(tag.getString("GunId"))) throw bad("Invalid profiled authority");
        total(tag); return 2;
    }
    /** Detached observation, including during a single-side native projection. No UUID/NBT/cache mutation. */
    public static ScorpionState load(ItemStack stack) {
        SaveIdentity owner = BY_STACK.get(stack);
        if (owner != null && owns(stack, owner.state())) {
            return owner.state().copyForObservation();
        }
        CompoundTag tag = data(stack);
        return schema(stack, tag) == 0 ? neutral(nativeTotal(stack)) : gameplay(tag);
    }
    /** Pure preparation. Kept separate so the player-holder reservation precedes the first write. */
    static ScorpionState prepare(ItemStack stack, ScorpionConfig.Binding binding) {
        if (BY_STACK.containsKey(stack) || HANDOFF.containsKey(stack) || !binding.gunId().equals(gunId(stack)))
            throw bad("Item already owned or nonstandard gun identity");
        CompoundTag tag = data(stack); int schema = schema(stack, tag);
        if (schema == 0) return neutral(nativeTotal(stack));
        boolean restore = schema == 1 ? binding.control().statePolicy().adoptUnprofiledV1()
                : binding.profile().equals(tag.getString("Profile"));
        ScorpionState state = restore ? gameplay(tag) : neutral(total(tag));
        state.clearFutureShotTimes(ScorpionClock.nowMillis());
        return state;
    }
    static void acquire(ItemStack stack, ScorpionConfig.Binding binding, UUID instance, UUID token, ScorpionState state) {
        if (BY_STACK.containsKey(stack) || BY_STATE.containsKey(state) || HANDOFF.containsKey(stack)
                || !binding.gunId().equals(gunId(stack)) || !binding.sameSource(ScorpionConfig.inspect(stack).binding()))
            throw bad("Acquisition source or ownership changed");
        UUID saved = instance(stack);
        if (instance == null || token == null || (saved != null && !saved.equals(instance))) throw bad("Acquisition Instance changed");
        SaveIdentity owner = new SaveIdentity(stack, stack.getItem(), binding.gunId(), instance, binding.profile(), token, state);
        BY_STACK.put(stack, owner); BY_STATE.put(state, owner);
        // Registered before publication. Failure deliberately retains the reservation for diagnosis.
        writeTag(owner); mirror(owner, state.snapshot().leftAmmo() + state.snapshot().rightAmmo(), false);
    }
    private static boolean physical(SaveIdentity owner) {
        ItemStack stack = owner.stack();
        return !stack.isEmpty() && stack.getItem() == owner.item() && owner.gunId().equals(gunId(stack));
    }
    static boolean owns(ItemStack stack, ScorpionState state) {
        SaveIdentity o = BY_STATE.get(state);
        if (o == null || o.stack() != stack || BY_STACK.get(stack) != o || !physical(o)) return false;
        CompoundTag tag = data(stack);
        return tag.contains("Schema", Tag.TAG_INT) && tag.getInt("Schema") == 2 && tag.getString("Authority").equals("dual")
                && tag.getString("Profile").equals(o.profile()) && tag.getString("GunId").equals(o.gunId().toString())
                && tag.hasUUID("Instance") && o.instance().equals(tag.getUUID("Instance"))
                && tag.hasUUID("Lease") && o.lease().equals(tag.getUUID("Lease"));
    }
    private static CompoundTag marker(SaveIdentity o, String authority) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Schema", 2); tag.putString("Authority", authority); tag.putString("GunId", o.gunId().toString());
        tag.putUUID("Instance", o.instance()); return tag;
    }
    private static void writeTag(SaveIdentity o) {
        if (!physical(o) || BY_STACK.get(o.stack()) != o || BY_STATE.get(o.state()) != o) throw bad("Save identity lost");
        Snapshot s = o.state().snapshot(); CompoundTag tag = marker(o, "dual");
        tag.putString("Profile", o.profile()); tag.putUUID("Lease", o.lease());
        tag.putInt("Left", s.leftAmmo()); tag.putInt("Right", s.rightAmmo()); tag.putString("Mode", s.mode().name());
        tag.putLong("LeftAt", s.leftShotAt()); tag.putLong("RightAt", s.rightShotAt());
        tag.putLong("LeftShots", s.leftShots()); tag.putLong("RightShots", s.rightShots()); tag.putLong("Revision", s.revision());
        TmlItemData.updateTag(o.stack(), root -> root.put(KEY, tag));
    }
    static void project(ItemStack stack, ScorpionState state, int total, boolean chamber) {
        SaveIdentity owner = BY_STATE.get(state);
        if (owner == null || !owns(stack, state)) throw bad("Projection ownership lost");
        mirror(owner, total, chamber);
    }
    private static void mirror(SaveIdentity owner, int total, boolean chamber) {
        if (total < 0 || total > 40000 || (chamber && total == 0) || !owns(owner.stack(), owner.state()))
            throw bad("Native mirror ownership lost");
        IGun gun = (IGun) owner.item();
        gun.setCurrentAmmoCount(owner.stack(), total - (chamber ? 1 : 0));
        if (!owns(owner.stack(), owner.state())) throw bad("Native chamber ownership lost");
        gun.setBulletInBarrel(owner.stack(), chamber);
        owner.lastMirroredTotal = total;
    }
    /**
     * Reads server-side native magazine writes performed between shots (e.g., enchantments,
     * potions, attachments) and applies the signed delta safely within [0, maxCapacity].
     */
    static ReconcileResult reconcileExternalNativeAmmo(ItemStack stack, ScorpionState state, int maxCapacity) {
        SaveIdentity owner = BY_STATE.get(state);
        if (owner == null || !owns(stack, state) || owner.lastMirroredTotal < 0) return ReconcileResult.NONE;
        int current;
        try {
            current = nativeTotal(stack);
        } catch (IllegalArgumentException ignored) {
            return ReconcileResult.NONE;
        }
        int delta = current - owner.lastMirroredTotal;
        if (delta == 0) return ReconcileResult.NONE;
        int applied = state.applyExternalDelta(delta, maxCapacity);
        owner.lastMirroredTotal = current;
        return new ReconcileResult(true, applied);
    }
    public static void save(ItemStack stack, ScorpionState state) { saveOwned(stack, state); }
    static boolean saveOwned(ItemStack stack, ScorpionState state) {
        if (!owns(stack, state)) return false;
        SaveIdentity owner = BY_STATE.get(state); writeTag(owner);
        Snapshot s = state.snapshot(); mirror(owner, s.leftAmmo() + s.rightAmmo(), false); return true;
    }
    static void release(ItemStack stack, ScorpionState state, boolean toNative) {
        if (!saveOwned(stack, state)) throw bad("Retirement save ownership lost");
        SaveIdentity owner = BY_STATE.get(state);
        if (toNative) {
            if (ScorpionConfig.inspect(stack).managed()) throw bad("Native handoff no longer absent");
            // Mirror committed first; only then retire the entire old gameplay payload.
            CompoundTag retired = marker(owner, "native");
            TmlItemData.updateTag(stack, root -> root.put(KEY, retired));
        }
        BY_STACK.remove(stack); BY_STATE.remove(state);
    }
    static void evictDisowned(ItemStack stack, ScorpionState state) {
        if (stack != null) BY_STACK.remove(stack);
        if (state != null) BY_STATE.remove(state);
    }
    /** Restart/removal path with no live session. Invalid data is managed and never clamped or retried. */
    static void handoffUnowned(ItemStack stack) {
        if (!pendingPayload(stack) || BY_STACK.containsKey(stack) || HANDOFF.containsKey(stack)
                || ScorpionConfig.inspect(stack).managed()) return;
        Item item = stack.getItem(); ResourceLocation id = gunId(stack); CompoundTag old = data(stack).copy();
        int schema = schema(stack, old);
        if (schema == 0) return;
        int amount = total(old); UUID instance = old.getUUID("Instance");
        if (id == null) throw bad("Unsupported native handoff identity");
        HANDOFF.put(stack, true);
        IGun gun = (IGun) item;
        if (stack.getItem() != item || !id.equals(gunId(stack)) || !old.equals(data(stack))) throw bad("Handoff identity changed");
        gun.setCurrentAmmoCount(stack, amount);
        if (stack.getItem() != item || !id.equals(gunId(stack)) || !old.equals(data(stack))) throw bad("Handoff chamber identity changed");
        gun.setBulletInBarrel(stack, false);
        if (stack.getItem() != item || !id.equals(gunId(stack)) || !old.equals(data(stack))) throw bad("Handoff marker identity changed");
        CompoundTag tag = new CompoundTag(); tag.putInt("Schema", 2); tag.putString("Authority", "native");
        tag.putString("GunId", id.toString()); tag.putUUID("Instance", instance);
        TmlItemData.updateTag(stack, root -> root.put(KEY, tag)); HANDOFF.remove(stack);
    }
    private static IllegalArgumentException bad(String reason) { return new IllegalArgumentException(reason); }
    private ScorpionItems() {}
}
