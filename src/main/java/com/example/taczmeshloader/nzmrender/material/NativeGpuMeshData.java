package com.example.taczmeshloader.nzmrender.material;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/** Immutable bind/source attributes and full skin weights; no renderer initialization. */
public final class NativeGpuMeshData {
    private static final int VERTEX_STRIDE = 44;
    private final ByteBuffer vertices;
    private final IntBuffer weightRanges;
    private final IntBuffer boneIndices;
    private final FloatBuffer weights;
    private final int vertexCount;
    private final int influenceCount;
    private final int boneCount;

    private NativeGpuMeshData(ByteBuffer vertices, IntBuffer weightRanges,
                              IntBuffer boneIndices, FloatBuffer weights,
                              int vertexCount, int influenceCount, int boneCount) {
        this.vertices = vertices.asReadOnlyBuffer().order(ByteOrder.nativeOrder());
        this.weightRanges = weightRanges.asReadOnlyBuffer();
        this.boneIndices = boneIndices.asReadOnlyBuffer();
        this.weights = weights.asReadOnlyBuffer();
        this.vertexCount = vertexCount;
        this.influenceCount = influenceCount;
        this.boneCount = boneCount;
    }

    /**
     * Expands source indices into TRIANGLES, including degenerate triangles.
     * Positions/normals are ActorX bind data; sourceRest has ALREADY had Y mirroring undone.
     * Influence offsets count elements, not bytes, in original wedge/weight order, including
     * unreferenced wedges. Repeated emitted wedges share the same range. No weights are
     * normalized, sorted, dropped or capped. Input arrays must be stable during this call.
     */
    public static NativeGpuMeshData create(float[][] positions, float[][] normals, float[][] uv,
                                           int[][] rgba, float[][] sourceRest, int[][] weightBones,
                                           float[][] weights, int[] triangleIndices, boolean reverse,
                                           SourceBounds bounds, int boneCount) {
        if (positions == null || normals == null || uv == null || rgba == null
                || sourceRest == null || weightBones == null || weights == null
                || triangleIndices == null || bounds == null) {
            throw new IllegalArgumentException("Null NZM GPU mesh input");
        }
        int wedgeCount = positions.length;
        if (wedgeCount == 0 || normals.length != wedgeCount || uv.length != wedgeCount
                || rgba.length != wedgeCount || sourceRest.length != wedgeCount
                || weightBones.length != wedgeCount || weights.length != wedgeCount) {
            throw new IllegalArgumentException("NZM GPU wedge count mismatch or empty mesh");
        }
        if (boneCount <= 0) throw new IllegalArgumentException("Invalid NZM GPU bone count");
        int vertexCount = triangleIndices.length;
        if (vertexCount == 0 || vertexCount % 3 != 0) {
            throw new IllegalArgumentException("Expected nonempty NZM GPU triangle triples");
        }
        int vertexBytes = checkedBytes(vertexCount, VERTEX_STRIDE);
        int rangeBytes = checkedBytes(vertexCount, 2 * Integer.BYTES);

        // Size preflight precedes all allocations and influence scans. Use long so that
        // repeated/shared input rows cannot wrap either the element or byte count.
        long influenceTotal = 0;
        for (int wedge = 0; wedge < wedgeCount; wedge++) {
            if (weightBones[wedge] == null || weights[wedge] == null
                    || weightBones[wedge].length != weights[wedge].length) {
                throw new IllegalArgumentException("NZM GPU weight dimensions at wedge " + wedge);
            }
            influenceTotal += weights[wedge].length;
        }
        int influenceBytes = checkedBytes(influenceTotal, Integer.BYTES);
        int influenceCount = (int) influenceTotal;
        for (int index : triangleIndices) {
            if (index < 0 || index >= wedgeCount) {
                throw new IllegalArgumentException("NZM GPU triangle index outside wedges");
            }
        }
        for (int wedge = 0; wedge < wedgeCount; wedge++) {
            requireVector(positions[wedge], 3, "position", wedge);
            requireVector(normals[wedge], 3, "normal", wedge);
            requireVector(uv[wedge], 2, "UV", wedge);
            requireVector(sourceRest[wedge], 3, "source rest", wedge);
            int[] color = rgba[wedge];
            if (color == null || color.length != 4) {
                throw new IllegalArgumentException("NZM GPU RGBA dimensions at wedge " + wedge);
            }
            for (int channel : color) {
                if (channel < 0 || channel > 255) {
                    throw new IllegalArgumentException("NZM GPU RGBA must be unsigned bytes");
                }
            }
            // Validate even unreferenced wedges, using the existing bounds tolerance.
            bounds.encodeX(sourceRest[wedge][0]);
            bounds.encodeY(sourceRest[wedge][1]);
            bounds.encodeZ(sourceRest[wedge][2]);
            float total = 0;
            for (int influence = 0; influence < weights[wedge].length; influence++) {
                int bone = weightBones[wedge][influence];
                float weight = weights[wedge][influence];
                if (bone < 0 || bone >= boneCount || !Float.isFinite(weight) || weight < 0) {
                    throw new IllegalArgumentException("Invalid NZM GPU skin weight at wedge " + wedge);
                }
                total += weight;
            }
            // Match NativeSkeletalMesh's float accumulation and tolerance, without repair.
            if (!Float.isFinite(total) || Math.abs(total - 1) > 1e-4f) {
                throw new IllegalArgumentException("NZM GPU skin weights do not sum to one");
            }
        }

        ByteBuffer vertexData = direct(vertexBytes);
        IntBuffer ranges = direct(rangeBytes).asIntBuffer();
        IntBuffer bones = direct(influenceBytes).asIntBuffer();
        FloatBuffer weightData = direct(influenceBytes).asFloatBuffer();
        int[] offsets = new int[wedgeCount];
        for (int wedge = 0; wedge < wedgeCount; wedge++) {
            offsets[wedge] = bones.position();
            bones.put(weightBones[wedge]);
            weightData.put(weights[wedge]);
        }
        for (int triangle = 0; triangle < vertexCount; triangle += 3) {
            for (int corner = 0; corner < 3; corner++) {
                int sourceCorner = reverse && corner != 0 ? 3 - corner : corner;
                int wedge = triangleIndices[triangle + sourceCorner];
                float[] position = positions[wedge];
                float[] normal = normals[wedge];
                float[] rest = sourceRest[wedge];
                vertexData.putFloat(position[0]).putFloat(position[1]).putFloat(position[2]);
                vertexData.putInt(packColor(rgba[wedge]));
                vertexData.putFloat(uv[wedge][0]).putFloat(uv[wedge][1]);
                vertexData.putInt((bounds.encodeX(rest[0]) & 65535)
                        | ((bounds.encodeY(rest[1]) & 65535) << 16));
                vertexData.putInt(bounds.encodeZ(rest[2]) & 65535);
                vertexData.putFloat(normal[0]).putFloat(normal[1]).putFloat(normal[2]);
                ranges.put(offsets[wedge]).put(weights[wedge].length);
            }
        }
        vertexData.flip();
        ranges.flip();
        bones.flip();
        weightData.flip();
        return new NativeGpuMeshData(vertexData, ranges, bones, weightData,
                vertexCount, influenceCount, boneCount);
    }

    /** Fresh native-order, direct, read-only view with position zero and exact limit. */
    public ByteBuffer vertices() {
        return vertices.asReadOnlyBuffer().order(ByteOrder.nativeOrder());
    }

    /** Pairs of (influence element offset, count), one pair per emitted vertex. */
    public IntBuffer weightRanges() { return weightRanges.asReadOnlyBuffer(); }
    public IntBuffer boneIndices() { return boneIndices.asReadOnlyBuffer(); }
    public FloatBuffer weights() { return weights.asReadOnlyBuffer(); }
    public int vertexCount() { return vertexCount; }
    public int influenceCount() { return influenceCount; }
    public int boneCount() { return boneCount; }

    private static ByteBuffer direct(int bytes) {
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
    }

    private static int checkedBytes(long elements, int elementBytes) {
        if (elements < 0 || elements > Integer.MAX_VALUE / elementBytes) {
            throw new IllegalArgumentException("NZM GPU buffer exceeds integer byte capacity");
        }
        return (int) (elements * elementBytes);
    }

    private static void requireVector(float[] value, int size, String name, int wedge) {
        if (value == null || value.length != size) {
            throw new IllegalArgumentException("NZM GPU " + name + " dimensions at wedge " + wedge);
        }
        for (float component : value) {
            if (!Float.isFinite(component)) {
                throw new IllegalArgumentException("Non-finite NZM GPU " + name + " at wedge " + wedge);
            }
        }
    }

    private static int packColor(int[] color) {
        // Deliberately retain SourceVertex's byte -> float -> integer contract.
        float r = color[0] / 255f, g = color[1] / 255f;
        float b = color[2] / 255f, a = color[3] / 255f;
        return ((int) (r * 255f) & 255) | (((int) (g * 255f) & 255) << 8)
                | (((int) (b * 255f) & 255) << 16) | (((int) (a * 255f) & 255) << 24);
    }
}
