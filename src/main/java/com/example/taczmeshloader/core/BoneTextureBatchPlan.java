package com.example.taczmeshloader.core;

import javax.annotation.Nullable;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Pre-indexed per-bone texture batching plan with compact {@code int[] boneIds} per group.
 *
 * <p>When no bone uses UV scrolling (e.g. a model with 6 per-bone texture bones), groups and
 * {@code int[] boneIds} are built once at plan construction and {@link #update(float)} returns
 * in {@code O(1)} with zero hashing or allocations.</p>
 */
public final class BoneTextureBatchPlan<T> {

    private static final int[] EMPTY_INTS = new int[0];

    public static final class Entry<T> {
        public final String bone;
        final String textureKey;
        final String tintKey;
        public final T texture;
        public final boolean glow;
        public final float[] scroll;
        public final float[] tint;
        public final float alpha;
        public final int passOrder;

        public Entry(String bone, String rawTexture, T texture, boolean glow,
                     float[] scroll, float alpha, float[] tint) {
            this(bone, rawTexture, texture, glow, scroll, alpha, tint, glow ? 1 : 0);
        }

        /** passOrder: 0=opaque, 1=glow_opaque, 2=translucent, 3=additive. */
        public Entry(String bone, String rawTexture, T texture, boolean glow,
                     float[] scroll, float alpha, float[] tint, int passOrder) {
            this.bone = bone;
            this.textureKey = String.valueOf(rawTexture);
            this.texture = texture;
            this.glow = glow;
            this.scroll = scroll;
            this.alpha = Math.round(alpha * 100f) / 100f;
            this.tint = tint;
            this.tintKey = tint == null ? "w" : (Math.round(tint[0] * 100f) + ","
                    + Math.round(tint[1] * 100f) + "," + Math.round(tint[2] * 100f));
            this.passOrder = passOrder;
        }
    }

    public final class Group extends AbstractSet<String> {
        private final int index;
        private int head, tail, size, signature;
        private int uBits, vBits;
        private final int[] boneIds;
        private int boneIdCount;
        public T texture;
        public boolean glow;
        public int passOrder;
        public float u, v, alpha;
        public float[] tint;

        private Group(int index, int boneIdCapacity) {
            this.index = index;
            this.boneIds = boneIdCapacity > 0 ? new int[boneIdCapacity] : EMPTY_INTS;
        }

        public int[] rawBoneIds() {
            return boneIds;
        }

        public int boneIdCount() {
            return boneIdCount;
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public boolean contains(Object bone) {
            Integer entry = boneIndices.get(bone);
            return entry != null && groupOfEntry[entry] == index;
        }

        @Override
        public Iterator<String> iterator() {
            return new Iterator<>() {
                int cursor = head;

                @Override
                public boolean hasNext() {
                    return cursor != -1;
                }

                @Override
                public String next() {
                    if (cursor == -1) throw new NoSuchElementException();
                    String result = entries.get(cursor).bone;
                    cursor = nextEntry[cursor];
                    return result;
                }
            };
        }
    }

    private final List<Entry<T>> entries;
    private final int[][] entryBoneIds;
    private final Map<String, Integer> boneIndices = new HashMap<>();
    private final int[] signatures, buckets, nextEntry, groupOfEntry, groupOrder;
    private final List<Group> groups;
    private final boolean hasScrollingEntries;
    private int groupCount;

    public BoneTextureBatchPlan(List<Entry<T>> entries) {
        this(entries, null);
    }

    public BoneTextureBatchPlan(List<Entry<T>> entries, @Nullable PolyMeshPoseCache poseCache) {
        this.entries = List.copyOf(entries);
        int n = this.entries.size();
        this.signatures = new int[n];
        this.nextEntry = new int[n];
        this.groupOfEntry = new int[n];
        this.groupOrder = new int[n];
        this.entryBoneIds = new int[n][];

        Map<String, Integer> signatureIds = new HashMap<>();
        boolean anyScroll = false;
        int totalBoneIds = 0;

        for (int i = 0; i < n; i++) {
            Entry<T> e = this.entries.get(i);
            String signature = e.textureKey + "|" + e.alpha + "|" + e.tintKey;
            Integer id = signatureIds.get(signature);
            if (id == null) {
                id = signatureIds.size();
                signatureIds.put(signature, id);
            }
            signatures[i] = id;
            if (boneIndices.put(e.bone, i) != null) {
                throw new IllegalArgumentException("Duplicate bone: " + e.bone);
            }
            if (e.glow && e.scroll != null && (e.scroll[0] != 0f || e.scroll[1] != 0f)) {
                anyScroll = true;
            }
            int[] resolved = poseCache != null ? poseCache.boneIds(e.bone) : null;
            if (resolved != null && resolved.length > 0) {
                entryBoneIds[i] = resolved;
                totalBoneIds += resolved.length;
            } else {
                entryBoneIds[i] = EMPTY_INTS;
            }
        }
        this.hasScrollingEntries = anyScroll;

        ArrayList<Group> storage = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            storage.add(new Group(i, totalBoneIds));
        }
        this.groups = List.copyOf(storage);

        int capacity = 1;
        while (capacity < Math.max(2L, n * 2L)) {
            capacity <<= 1;
        }
        this.buckets = new int[capacity];

        rebuildGroups(0f);
    }

    public int size() {
        return groupCount;
    }

    public Group group(int index) {
        if (index < 0 || index >= groupCount) {
            throw new IndexOutOfBoundsException(index);
        }
        return groups.get(groupOrder[index]);
    }

    /** O(1) no-op when no entry uses UV scroll; zero-allocation bucket update otherwise. */
    public void update(float time) {
        if (!hasScrollingEntries) {
            return;
        }
        rebuildGroups(time);
    }

    private void rebuildGroups(float time) {
        Arrays.fill(buckets, -1);
        groupCount = 0;
        for (int i = 0; i < entries.size(); i++) {
            Entry<T> e = entries.get(i);
            float u = 0f, v = 0f;
            if (e.glow && e.scroll != null) {
                u = (time * e.scroll[0]) % 1.0f;
                v = (time * e.scroll[1]) % 1.0f;
            }
            u = Math.round(u * 1024f) / 1024f;
            v = Math.round(v * 1024f) / 1024f;
            int ub = Float.floatToIntBits(u), vb = Float.floatToIntBits(v), sig = signatures[i];
            int hash = sig * 0x9e3779b9 + ub * 31 + vb;
            int slot = (hash ^ (hash >>> 16)) & (buckets.length - 1);
            Group group;
            while (true) {
                int found = buckets[slot];
                if (found == -1) {
                    group = groups.get(groupCount);
                    buckets[slot] = groupCount++;
                    group.signature = sig;
                    group.uBits = ub;
                    group.vBits = vb;
                    group.head = -1;
                    group.tail = -1;
                    group.size = 0;
                    group.boneIdCount = 0;
                    group.glow = false;
                    group.passOrder = 0;
                    group.texture = null;
                    break;
                }
                group = groups.get(found);
                if (group.signature == sig && group.uBits == ub && group.vBits == vb) {
                    break;
                }
                slot = (slot + 1) & (buckets.length - 1);
            }
            nextEntry[i] = -1;
            if (group.tail == -1) {
                group.head = i;
            } else {
                nextEntry[group.tail] = i;
            }
            group.tail = i;
            group.size++;
            groupOfEntry[i] = group.index;
            int[] ids = entryBoneIds[i];
            for (int k = 0; k < ids.length; k++) {
                group.boneIds[group.boneIdCount++] = ids[k];
            }
            group.glow |= e.glow;
            if (e.passOrder > group.passOrder) {
                group.passOrder = e.passOrder;
            }
            if (e.texture != null) {
                group.texture = e.texture;
            }
            group.u = u;
            group.v = v;
            group.alpha = e.alpha;
            group.tint = e.tint;
        }
        // Stable insertion sort by passOrder: opaque(0) -> glow_opaque(1) -> translucent(2) -> additive(3).
        for (int i = 0; i < groupCount; i++) {
            groupOrder[i] = i;
        }
        for (int i = 1; i < groupCount; i++) {
            int keyIdx = groupOrder[i];
            int keyPass = groups.get(keyIdx).passOrder;
            int j = i - 1;
            while (j >= 0 && groups.get(groupOrder[j]).passOrder > keyPass) {
                groupOrder[j + 1] = groupOrder[j];
                j--;
            }
            groupOrder[j + 1] = keyIdx;
        }
    }
}
