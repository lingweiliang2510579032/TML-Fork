package com.example.taczmeshloader.nzmrender.material;

import com.example.taczmeshloader.nzmrender.NativeSkeletalMesh;
import com.mojang.blaze3d.systems.RenderSystem;

import java.nio.ByteBuffer;
import java.util.Objects;

/** Render-thread owner of one bounded set of shadow meshes and their shared programs. */
public final class NativeShadowGpuOwner implements AutoCloseable {
    private final Thread thread;
    private final Entry[] entries;
    private final NativeShadowGpuMesh.Programs programs;
    private int size;
    private boolean closed;

    public NativeShadowGpuOwner(String skinVertex, String filterVertex, String encodeGeometry, int capacity) {
        RenderSystem.assertOnRenderThread();
        thread = Thread.currentThread();
        if (capacity <= 0) throw new IllegalArgumentException("SHADOW_OWNER_CAPACITY");
        Objects.requireNonNull(skinVertex, "skinVertex");
        Objects.requireNonNull(filterVertex, "filterVertex");
        Objects.requireNonNull(encodeGeometry, "encodeGeometry");
        // Preserve the live probe's admission boundary; FMA mode has not been validated.
        if (org.joml.Options.USE_MATH_FMA) throw new IllegalStateException("SHADOW_OWNER_UNVALIDATED_FMA_MODE");
        entries = new Entry[capacity];
        // No allocating registration or other fallible work follows successful construction.
        programs = new NativeShadowGpuMesh.Programs(skinVertex, filterVertex, encodeGeometry);
    }

    /** Identity key: the exact source mesh object, material slot and winding direction. */
    public Entry entry(NativeSkeletalMesh mesh, int material, boolean reverse) {
        requireOpen();
        Objects.requireNonNull(mesh, "mesh");
        for (int i = 0; i < size; i++) {
            Entry entry = entries[i];
            if (entry.mesh == mesh && entry.material == material && entry.reverse == reverse) return entry;
        }
        if (size == entries.length) throw new IllegalStateException("SHADOW_OWNER_CAPACITY_EXHAUSTED");
        NativeShadowGpuData data = mesh.shadowGpuData(material, reverse, 0, 0, (short) 0, (short) 0, (short) 0);
        // Allocate the Java holder before acquiring this mesh's GL resources.
        Entry entry = new Entry(this, mesh, material, reverse, data);
        entry.gpu = new NativeShadowGpuMesh(programs, data.vertexCount(), data.triangleCount(), data.boneCount(),
                data.source(), data.weights(), data.attributes(), data.triangles(), false);
        entries[size] = entry;
        size++;
        return entry;
    }

    private void requireThread() {
        RenderSystem.assertOnRenderThread();
        if (thread != Thread.currentThread()) throw new IllegalStateException("SHADOW_OWNER_THREAD");
    }

    private void requireOpen() {
        requireThread();
        if (closed) throw new IllegalStateException("SHADOW_OWNER_CLOSED");
    }

    /** Invalidate every entry first, then attempt every owned mesh, then shared programs. */
    @Override
    public void close() {
        requireThread();
        if (closed) return;
        closed = true;
        for (int i = 0; i < size; i++) {
            Entry entry = entries[i];
            entry.invalid = true;
            entry.mesh = null;
            entry.data = null;
        }
        Throwable failure = null;
        for (int i = 0; i < size; i++) {
            Entry entry = entries[i];
            try {
                entry.gpu.close();
            } catch (RuntimeException | Error cleanupFailure) {
                failure = retainFailure(failure, cleanupFailure);
            } finally {
                entry.gpu = null;
                entries[i] = null;
            }
        }
        size = 0;
        try {
            programs.close();
        } catch (RuntimeException | Error cleanupFailure) {
            failure = retainFailure(failure, cleanupFailure);
        }
        if (failure instanceof RuntimeException) throw (RuntimeException) failure;
        if (failure instanceof Error) throw (Error) failure;
    }

    private static Throwable retainFailure(Throwable first, Throwable next) {
        if (first == null) return next;
        if (first != next) {
            try {
                first.addSuppressed(next);
            } catch (RuntimeException | Error ignored) {
                // Suppression itself can fail (for example OOM); keep first and continue cleanup.
            }
        }
        return first;
    }

    /** Borrowed access to owner resources; an entry has no independent close or revival. */
    public static final class Entry {
        private final NativeShadowGpuOwner owner;
        private final int material;
        private final boolean reverse;
        private NativeSkeletalMesh mesh;
        private NativeShadowGpuData data;
        private NativeShadowGpuMesh gpu;
        private boolean invalid;

        private Entry(NativeShadowGpuOwner owner, NativeSkeletalMesh mesh, int material,
                      boolean reverse, NativeShadowGpuData data) {
            this.owner = owner;
            this.mesh = mesh;
            this.material = material;
            this.reverse = reverse;
            this.data = data;
        }

        public NativeShadowGpuData data() {
            requireOpen();
            return data;
        }

        /** Call only after a successful immediate CPU pose; each call copies the current skin. */
        public ByteBuffer paletteSnapshot() {
            requireOpen();
            return mesh.shadowGpuPaletteSnapshot(data);
        }

        /** Synchronous draw; target is borrowed and never retained or destroyed here. */
        public void draw(NativeShadowGpuMesh.AppliedProgram target, ByteBuffer palette, ByteBuffer model,
                         int overlay, int light, short entity, short blockEntity, short item) {
            requireOpen();
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(palette, "palette");
            Objects.requireNonNull(model, "model");
            gpu.drawApplied(target, palette, model, overlay, light, entity, blockEntity, item);
        }

        private void requireOpen() {
            owner.requireThread();
            if (invalid || owner.closed) throw new IllegalStateException("SHADOW_ENTRY_CLOSED");
        }
    }
}
