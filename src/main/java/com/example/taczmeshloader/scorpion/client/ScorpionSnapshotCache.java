package com.example.taczmeshloader.scorpion.client;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** World-scoped authoritative snapshots. No Minecraft classes, input or ammunition mutation. */
public final class ScorpionSnapshotCache<V> {
    public record Key(int entityId, UUID ownerId, UUID instanceId, UUID equipToken) {}
    public record Entry<V>(Key key, long serverTime, long revision, long sequence, V view) {}
    // UUID lookup avoids boxing entity IDs on the renderer path.
    private final Map<UUID, Entry<V>> entries = new HashMap<>();

    public Entry<V> get(int entityId, UUID ownerId) {
        Entry<V> entry = entries.get(ownerId);
        return entry != null && entry.key().entityId() == entityId ? entry : null;
    }

    public boolean accept(Key key, long serverTime, long revision, long sequence, V view) {
        Entry<V> old = entries.get(key.ownerId());
        if (old != null && old.key().entityId() == key.entityId()) {
            if (old.key().equals(key)) {
                // An observed equipment change retires this token, even before its replacement arrives.
                if (old.view() == null || revision < old.revision() || serverTime < old.serverTime()
                        || sequence < old.sequence()) return false;
            } else if (serverTime <= old.serverTime()) {
                // Revisions/sequences restart across equipment sessions; only server time orders tokens.
                return false;
            }
        }
        entries.put(key.ownerId(), new Entry<>(key, serverTime, revision, sequence, view));
        return true;
    }

    public void invalidate(int entityId, UUID ownerId) {
        Entry<V> old = get(entityId, ownerId);
        if (old != null && old.view() != null)
            entries.put(ownerId, new Entry<>(old.key(), old.serverTime(), old.revision(), old.sequence(), null));
    }

    /** Keep retired equipment stamps while its owner exists; forget owners that left the world. */
    public void prune(Predicate<Key> exists, Predicate<Entry<V>> equipped) {
        var iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            var slot = iterator.next();
            Entry<V> entry = slot.getValue();
            if (!exists.test(entry.key())) iterator.remove();
            else if (entry.view() != null && !equipped.test(entry))
                slot.setValue(new Entry<>(entry.key(), entry.serverTime(), entry.revision(), entry.sequence(), null));
        }
    }
    public void clear() { entries.clear(); }
}
