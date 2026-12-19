package com.example.taczmeshloader.scorpion.client;

import com.example.taczmeshloader.util.TmlItemData;
import com.example.taczmeshloader.scorpion.ScorpionState;
import com.example.taczmeshloader.scorpion.ScorpionNetwork;
import com.example.taczmeshloader.scorpion.ScorpionConfig;
import com.example.taczmeshloader.scorpion.NativeControlIdentity;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.nbt.GunItemDataAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import java.util.UUID;

/** Validated renderer entry point. Published frames contain server-authoritative state only. */
public final class ScorpionClientView {
    public record View(UUID instanceId, UUID equipToken, int slot, ScorpionState.Snapshot snapshot,
                       ScorpionState.Rules rules, String skinId, String reloadSkinId, long serverTimeMs, long receivedAtMs,
                       ScorpionEventTimes times, ScorpionConfig.Binding binding,
                       NativeControlIdentity identity, String gunIdText,
                       boolean smgNativeClientAutomatic, boolean shotgunNativeClientAutomatic) {
        public View {
            if (binding == null || identity == null || !identity.instance().equals(instanceId)
                    || !identity.token().equals(equipToken) || !identity.gunId().equals(binding.gunId())
                    || !identity.profile().equals(binding.profile()) || !identity.gunId().toString().equals(gunIdText))
                throw new IllegalArgumentException("Inconsistent native client binding");
        }
        public net.minecraft.resources.ResourceLocation gunId() { return identity.gunId(); }
        public String profile() { return identity.profile(); }
        public boolean nativeClientAutomatic() {
            return switch (mode()) { case SMG -> smgNativeClientAutomatic; case SHOTGUN -> shotgunNativeClientAutomatic; };
        }
        public ScorpionState.Mode mode() { return snapshot.mode(); }
        public int leftAmmo() { return snapshot.leftAmmo(); }
        public int rightAmmo() { return snapshot.rightAmmo(); }
        public ScorpionState.Target reloadKind() { return snapshot.reloadTarget(); }
        public long leftFireStartedAtMs() { return times.leftFireAtMs(); }
        public long rightFireStartedAtMs() { return times.rightFireAtMs(); }
        public long leftFireSerial() { return snapshot.leftShots(); }
        public long rightFireSerial() { return snapshot.rightShots(); }
        public long reloadStartedAtMs() { return times.reloadStartedAtMs(); }
        public long reloadCommitAtMs() { return times.reloadCommitAtMs(); }
        public long reloadEndsAtMs() { return times.reloadEndsAtMs(); }
        public boolean isSplitReload() { return snapshot.splitReload(); }
        public boolean sideReloading(ScorpionState.Side side) { return snapshot.sideReloading(side); }
        public long leftReloadStartedAtMs() { return times.leftReloadStartedAtMs(); }
        public long leftReloadCommitAtMs() { return times.leftReloadCommitAtMs(); }
        public long leftReloadEndsAtMs() { return times.leftReloadEndsAtMs(); }
        public long rightReloadStartedAtMs() { return times.rightReloadStartedAtMs(); }
        public long rightReloadCommitAtMs() { return times.rightReloadCommitAtMs(); }
        public long rightReloadEndsAtMs() { return times.rightReloadEndsAtMs(); }
        public long modeChangedAtMs() { return times.modeChangedAtMs(); }
        public boolean reloadCommitted() { return snapshot.reloadCommitted(); }
    }
    private static volatile View current;
    private static final ScorpionSnapshotCache<View> snapshots = new ScorpionSnapshotCache<>();
    private static ClientLevel world;
    /** Null when no validated, currently equipped Scorpion is active. Never mutates ammunition. */
    public static View current() { View view = current; return ScorpionClient.renderable(view) ? view : null; }
    /** Exact live main-hand references only. Unknown render/UI copies require an explicit holder. */
    public static View forStack(ItemStack stack) {
        var level = Minecraft.getInstance().level;
        if (level == null || level != world || stack == null || stack.isEmpty()) return null;
        var players = level.players();
        for (int i = 0; i < players.size(); i++) {
            Player player = players.get(i);
            if (player.getMainHandItem() == stack) return forEntity(player, stack);
        }
        return null;
    }
    /** Hand/world renderer API. Caller supplies the actual holder; GUI/ground/fixed contexts must not use it. */
    public static View forEntity(LivingEntity entity, ItemStack stack) {
        if (!(entity instanceof Player player) || !live(player)) return null;
        var entry = snapshots.get(player.getId(), player.getUUID());
        if (entry == null || entry.view() == null) return null;
        if (!equipped(player, entry.view())) {
            snapshots.invalidate(player.getId(), player.getUUID());
            return null;
        }
        if (matchesIdentity(stack, entry.view().identity(), entry.view().binding(), entry.view().gunIdText())) {
            return entry.view();
        }
        if (player == Minecraft.getInstance().player
                && stack != null && !stack.isEmpty()
                && stack == com.example.taczmeshloader.client.RenderedHand.stack()
                && stack.getItem() instanceof IGun
                && sameGunIdTag(stack, entry.view().gunIdText())) {
            var currentIndex = TimelessAPI.getCommonGunIndex(entry.view().identity().gunId()).orElse(null);
            if (currentIndex != null && currentIndex.getGunData() == entry.view().binding().source()) {
                return entry.view();
            }
        }
        return null;
    }
    private static boolean sameGunIdTag(ItemStack stack, String expected) {
        var tag = TmlItemData.getTag(stack);
        return tag != null && expected.equals(tag.getString(GunItemDataAccessor.GUN_ID_TAG));
    }
    private static boolean matchesIdentity(ItemStack stack, NativeControlIdentity identity,
                                           ScorpionConfig.Binding binding, String gunIdText) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof IGun)) return false;
        var nbt = TmlItemData.getTag(stack);
        if (nbt == null || !gunIdText.equals(nbt.getString(GunItemDataAccessor.GUN_ID_TAG))
                || !nbt.contains("TmlScorpion", Tag.TAG_COMPOUND)) return false;
        var data = nbt.getCompound("TmlScorpion");
        if (!data.contains("Instance", Tag.TAG_INT_ARRAY)) return false;
        int[] id = data.getIntArray("Instance");
        if (id.length != 4) return false;
        long most = ((long) id[0] << 32) | (id[1] & 0xffffffffL);
        long least = ((long) id[2] << 32) | (id[3] & 0xffffffffL);
        if (most != identity.instance().getMostSignificantBits() || least != identity.instance().getLeastSignificantBits()) return false;
        // The accepted immutable descriptor is invalid after a standard resource-object replacement.
        var currentIndex = TimelessAPI.getCommonGunIndex(identity.gunId()).orElse(null);
        return currentIndex != null && currentIndex.getGunData() == binding.source();
    }
    private static boolean live(Player player) {
        var level = Minecraft.getInstance().level;
        return level != null && level == world && player.level() == level
                && level.getEntity(player.getId()) == player && player.isAlive() && !player.isRemoved() && !player.isSpectator();
    }
    private static boolean equipped(Player player, View view) {
        // Remote selected hotbar slots are not replicated to this client; their main hand is authoritative here.
        return matchesIdentity(player.getMainHandItem(), view.identity(), view.binding(), view.gunIdText())
                && (player != Minecraft.getInstance().player || player.getInventory().selected == view.slot());
    }
    static View accept(Player player, ScorpionNetwork.State message, long now) {
        refreshWorld();
        if (!live(player) || (player == Minecraft.getInstance().player && player.getInventory().selected != message.slot())) return null;
        var resolution = ScorpionConfig.inspect(player.getMainHandItem());
        if (resolution.status() != ScorpionConfig.Status.VALID) return null;
        var binding = resolution.binding();
        var identity = message.identity();
        String gunIdText = identity.gunId().toString();
        if (!binding.gunId().equals(identity.gunId()) || !binding.profile().equals(identity.profile())
                || !matchesIdentity(player.getMainHandItem(), identity, binding, gunIdText)) return null;
        var key = new ScorpionSnapshotCache.Key(player.getId(), player.getUUID(), message.instance(), message.token());
        var previous = snapshots.get(player.getId(), player.getUUID());
        View old = previous == null ? null : previous.view();
        boolean same = old != null && previous.key().equals(key) && old.identity().equals(identity)
                && old.binding().sameSource(binding);
        ScorpionEventTimes times = ScorpionEventTimes.advance(same ? old.snapshot() : null,
                same ? old.times() : null, message.snapshot(), message.serverTime(), now);
        View view = new View(message.instance(), message.token(), message.slot(), message.snapshot(), message.rules(),
                message.skin(), message.reloadSkin(), message.serverTime(), now, times, binding, identity, gunIdText,
                message.smgNativeClientAutomatic(), message.shotgunNativeClientAutomatic());
        return snapshots.accept(key, message.serverTime(), message.snapshot().revision(), message.sequence(), view) ? view : null;
    }
    private static void refreshWorld() {
        var level = Minecraft.getInstance().level;
        if (world != level) { snapshots.clear(); current = null; world = level; }
    }
    /** Called even when the local player holds another gun. */
    static void tick() {
        refreshWorld();
        if (world == null || Minecraft.getInstance().player == null) { snapshots.clear(); current = null; return; }
        snapshots.prune(key -> world.getEntity(key.entityId()) instanceof Player player
                        && player.getUUID().equals(key.ownerId()) && live(player),
                entry -> equipped((Player) world.getEntity(entry.key().entityId()), entry.view()));
    }
    static View raw() { return current; }
    static void publish(View view) { current = view; }
    static void clear() { current = null; }
    static void clearAll() { snapshots.clear(); current = null; world = null; }
    private ScorpionClientView() {}
}
