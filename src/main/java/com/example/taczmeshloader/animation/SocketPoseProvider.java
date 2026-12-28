package com.example.taczmeshloader.animation;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Multi-consumer, zero-allocation bone/socket pose registry for a model instance.
 *
 * <p>Allows independent subsystems (VFX emitters, Charms, Beams, Muzzles, Lasers,
 * legacy {@code setFxCaptureBones}) to register the bone names they need captured
 * without overwriting one another, while reusing preallocated {@link Matrix4f} slots
 * during per-frame hierarchy traversal.</p>
 */
public class SocketPoseProvider {

    private static final class PoseSlot {
        final Matrix4f matrix = new Matrix4f();
        final Matrix4f readCopy = new Matrix4f();
        volatile boolean capturedThisFrame = false;

        void resetForFrame() {
            capturedThisFrame = false;
        }
    }

    private final Map<Object, Set<String>> consumerBones = new LinkedHashMap<>();
    private final ConcurrentHashMap<String, PoseSlot> slotsByName = new ConcurrentHashMap<>();
    private final Deque<PoseSlot> slotPool = new ArrayDeque<>();
    private final AtomicLong version = new AtomicLong(0L);

    private volatile Set<String> allCapturedBonesView = Collections.emptySet();
    private volatile PoseSlot[] slotSnapshot = new PoseSlot[0];

    /**
     * Registers (or replaces) the set of captured bone names owned by {@code consumerKey}.
     * Other consumers' registrations remain untouched.
     *
     * <p>Idempotent fast-path: if {@code consumerKey} already has the exact same bone set,
     * returns immediately with zero heap allocations.</p>
     */
    public synchronized void registerCaptureBones(Object consumerKey, @Nullable Collection<String> boneNames) {
        Objects.requireNonNull(consumerKey, "consumerKey must not be null");
        if (boneNames == null || boneNames.isEmpty()) {
            unregisterConsumer(consumerKey);
            return;
        }

        Set<String> existing = consumerBones.get(consumerKey);
        if (existing != null && matchesExistingSet(existing, boneNames)) {
            return;
        }

        Set<String> cleaned = new LinkedHashSet<>(boneNames.size());
        for (String name : boneNames) {
            if (name != null && !name.isEmpty()) {
                cleaned.add(name);
            }
        }
        if (cleaned.isEmpty()) {
            unregisterConsumer(consumerKey);
            return;
        }
        if (cleaned.equals(existing)) {
            return;
        }

        consumerBones.put(consumerKey, cleaned);
        rebuildMergedStateLocked();
    }

    /**
     * Unregisters all capture bones associated with {@code consumerKey}.
     */
    public synchronized void unregisterConsumer(Object consumerKey) {
        if (consumerKey == null) return;
        if (consumerBones.remove(consumerKey) != null) {
            rebuildMergedStateLocked();
        }
    }

    /**
     * Returns an unmodifiable view of all unique bone names requested across all consumers.
     * Rebuilt only when registrations actually change.
     */
    public Set<String> allCapturedBones() {
        return allCapturedBonesView;
    }

    /**
     * Monotonic topology version incremented whenever {@link #allCapturedBones()} changes.
     */
    public long getVersion() {
        return version.get();
    }

    public boolean hasCaptureBones() {
        return !allCapturedBonesView.isEmpty();
    }

    public boolean isCaptureBone(@Nullable String name) {
        return name != null && !name.isEmpty() && allCapturedBonesView.contains(name);
    }

    /**
     * Marks the start of a new capture frame without allocating any objects.
     * Stale poses from bones hidden or skipped in the new frame will not be reported as active.
     */
    public void beginFrame() {
        PoseSlot[] slots = this.slotSnapshot;
        for (int i = 0; i < slots.length; i++) {
            slots[i].resetForFrame();
        }
    }

    /**
     * Captures a bone's accumulated model/view-space matrix into a preallocated slot.
     * Zero heap allocations for any registered bone.
     */
    public void captureBone(@Nullable String name, @Nullable Matrix4f pose) {
        captureBone(name, (Matrix4fc) pose);
    }

    /**
     * Overload accepting read-only {@link Matrix4fc} views.
     */
    public void captureBone(@Nullable String name, @Nullable Matrix4fc pose) {
        if (name == null || name.isEmpty() || pose == null) return;
        PoseSlot slot = slotsByName.get(name);
        if (slot == null) {
            slot = getOrCreateAdHocSlot(name);
        }
        slot.matrix.set(pose);
        slot.capturedThisFrame = true;
    }

    /**
     * Returns a reusable safe copy of the captured pose for {@code name}, or {@code null}
     * if {@code name} was not captured in the current frame.
     *
     * <p>Mutating the returned matrix does not corrupt internal pose storage, though the
     * returned instance may be refreshed on subsequent queries for the same bone.
     * Callers needing independent long-lived storage should use
     * {@link #copyCapturedPose(String, Matrix4f)}.</p>
     */
    @Nullable
    public Matrix4f getCapturedPose(@Nullable String name) {
        if (name == null || name.isEmpty()) return null;
        PoseSlot slot = slotsByName.get(name);
        if (slot == null || !slot.capturedThisFrame) return null;
        slot.readCopy.set(slot.matrix);
        return slot.readCopy;
    }

    /**
     * Zero-allocation read: copies the captured pose into {@code destination}.
     *
     * @return {@code true} if {@code name} was captured this frame and copied into {@code destination}
     */
    public boolean copyCapturedPose(@Nullable String name, Matrix4f destination) {
        if (name == null || name.isEmpty() || destination == null) return false;
        PoseSlot slot = slotsByName.get(name);
        if (slot == null || !slot.capturedThisFrame) return false;
        destination.set(slot.matrix);
        return true;
    }

    public boolean hasCapturedPose(@Nullable String name) {
        if (name == null || name.isEmpty()) return false;
        PoseSlot slot = slotsByName.get(name);
        return slot != null && slot.capturedThisFrame;
    }

    public synchronized void clear() {
        if (consumerBones.isEmpty() && slotsByName.isEmpty()) return;
        consumerBones.clear();
        for (PoseSlot slot : slotsByName.values()) {
            slot.resetForFrame();
            slotPool.push(slot);
        }
        slotsByName.clear();
        allCapturedBonesView = Collections.emptySet();
        slotSnapshot = new PoseSlot[0];
        version.incrementAndGet();
    }

    private synchronized PoseSlot getOrCreateAdHocSlot(String name) {
        PoseSlot slot = slotsByName.get(name);
        if (slot != null) return slot;
        slot = slotPool.isEmpty() ? new PoseSlot() : slotPool.pop();
        slot.resetForFrame();
        slotsByName.put(name, slot);
        refreshSlotSnapshotLocked();
        return slot;
    }

    private void rebuildMergedStateLocked() {
        Set<String> merged = new LinkedHashSet<>();
        for (Set<String> set : consumerBones.values()) {
            merged.addAll(set);
        }
        allCapturedBonesView = merged.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(merged);

        // Return unused slots to pool while keeping active ones intact across re-registrations.
        var it = slotsByName.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, PoseSlot> entry = it.next();
            if (!merged.contains(entry.getKey())) {
                entry.getValue().resetForFrame();
                slotPool.push(entry.getValue());
                it.remove();
            }
        }
        for (String bone : merged) {
            if (!slotsByName.containsKey(bone)) {
                PoseSlot recycled = slotPool.isEmpty() ? new PoseSlot() : slotPool.pop();
                recycled.resetForFrame();
                slotsByName.put(bone, recycled);
            }
        }
        refreshSlotSnapshotLocked();
        version.incrementAndGet();
    }

    private void refreshSlotSnapshotLocked() {
        slotSnapshot = slotsByName.values().toArray(new PoseSlot[0]);
    }

    private static boolean matchesExistingSet(Set<String> existing, Collection<String> incoming) {
        if (incoming instanceof Set<?>) {
            if (incoming.size() != existing.size()) return false;
            for (String s : incoming) {
                if (s == null || s.isEmpty() || !existing.contains(s)) return false;
            }
            return true;
        }
        if (incoming instanceof List<String> list && list.size() == existing.size() && list.size() <= 16) {
            for (int i = 0; i < list.size(); i++) {
                String s = list.get(i);
                if (s == null || s.isEmpty() || !existing.contains(s)) return false;
                for (int j = i + 1; j < list.size(); j++) {
                    if (s.equals(list.get(j))) return false;
                }
            }
            return true;
        }
        return false;
    }
}
