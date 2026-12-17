package com.example.taczmeshloader.nzmrender.material;

import org.joml.Matrix4f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Owned CPU upload data. No pose, filtering, normalization, renderer or GL calls.
 * Supply complete original triangles (one material slot or slots concatenated in order).
 * Inputs must not be mutated during a call; after return no input storage is retained.
 * Buffers are heap-backed, read-only, little endian, with fresh cursors on every getter.
 */
public final class NativeShadowGpuData {
    public static final int SOURCE_STRIDE = 20;
    public static final int WEIGHT_STRIDE = 8;
    public static final int ATTRIBUTE_STRIDE = 32;
    public static final int TRIANGLE_STRIDE = 20;
    public static final int MATRIX_STRIDE = 64;

    private final ByteBuffer source;
    private final ByteBuffer weights;
    private final ByteBuffer attributes;
    private final ByteBuffer triangles;
    private final int vertexCount;
    private final int influenceCount;
    private final int triangleCount;
    private final int boneCount;

    private NativeShadowGpuData(ByteBuffer source, ByteBuffer weights, ByteBuffer attributes,
                                ByteBuffer triangles, int vertices, int influences,
                                int triangleCount, int bones) {
        this.source = finish(source);
        this.weights = finish(weights);
        this.attributes = finish(attributes);
        this.triangles = finish(triangles);
        this.vertexCount = vertices;
        this.influenceCount = influences;
        this.triangleCount = triangleCount;
        this.boneCount = bones;
    }

    public static NativeShadowGpuData create(float[][] positions, float[][] uv, int[][] colors,
                                             int[][] weightBones, float[][] weights, int[] triangles,
                                             int bones, boolean reverse, int overlay, int light,
                                             short entity, short blockEntity, short item) {
        require(positions != null && uv != null && colors != null && weightBones != null
                && weights != null && triangles != null, "Null mesh array");
        int vertices = positions.length;
        require(uv.length == vertices && colors.length == vertices
                && weightBones.length == vertices && weights.length == vertices, "Vertex count mismatch");
        require(triangles.length % 3 == 0, "Incomplete triangle");
        int sourceBytes = checkedBytes(vertices, SOURCE_STRIDE, "source");
        int attributeBytes = checkedBytes(vertices, ATTRIBUTE_STRIDE, "attributes");
        int triangleBytes = checkedBytes(triangles.length / 3, TRIANGLE_STRIDE, "triangles");
        checkedBytes(bones, MATRIX_STRIDE, "palette");

        // Preflight dimensions and all capacities before payload buffers or nested value scans.
        long influences = 0;
        for (int v = 0; v < vertices; v++) {
            require(positions[v] != null && positions[v].length == 3, "Position dimensions");
            require(uv[v] != null && uv[v].length == 2, "UV dimensions");
            require(colors[v] != null && colors[v].length == 4, "Color dimensions");
            require(weightBones[v] != null && weights[v] != null
                    && weightBones[v].length == weights[v].length, "Influence dimensions");
            influences += weights[v].length;
        }
        int weightBytes = checkedBytes(influences, WEIGHT_STRIDE, "weights");
        for (int v = 0; v < vertices; v++) {
            for (float value : positions[v]) finite(value, "position");
            for (float value : uv[v]) finite(value, "uv");
            for (int color : colors[v]) require(color >= 0 && color <= 255, "Color outside unsigned byte");
            for (int j = 0; j < weights[v].length; j++) {
                require(weightBones[v][j] >= 0 && weightBones[v][j] < bones, "Bone index out of range");
                finite(weights[v][j], "weight");
                require(weights[v][j] >= 0f, "Negative weight");
            }
        }
        for (int index : triangles) require(index >= 0 && index < vertices, "Vertex index out of range");
        for (int i = 0; i < triangles.length; i += 3) {
            int a = triangles[i], b = triangles[i + (reverse ? 2 : 1)], c = triangles[i + (reverse ? 1 : 2)];
            finite(midUv(uv, a, b, c, 0), "midUV");
            finite(midUv(uv, a, b, c, 1), "midUV");
        }

        ByteBuffer source = allocate(sourceBytes), packedWeights = allocate(weightBytes);
        ByteBuffer attributes = allocate(attributeBytes), packedTriangles = allocate(triangleBytes);
        int offset = 0;
        for (int v = 0; v < vertices; v++) {
            for (float value : positions[v]) raw(source, value);
            source.putInt(offset).putInt(weights[v].length);
            for (int j = 0; j < weights[v].length; j++) {
                packedWeights.putInt(weightBones[v][j]);
                raw(packedWeights, weights[v][j]);
            }
            offset += weights[v].length;
            int[] rgba = colors[v];
            attributes.putInt(rgba[0] | (rgba[1] << 8) | (rgba[2] << 16) | (rgba[3] << 24));
            raw(attributes, uv[v][0]); raw(attributes, uv[v][1]);
            attributes.putInt(overlay).putInt(light);
            attributes.putInt((entity & 0xffff) | ((blockEntity & 0xffff) << 16));
            attributes.putInt(item & 0xffff).putInt(0);
        }
        for (int i = 0; i < triangles.length; i += 3) {
            int a = triangles[i], b = triangles[i + (reverse ? 2 : 1)], c = triangles[i + (reverse ? 1 : 2)];
            packedTriangles.putInt(a).putInt(b).putInt(c);
            raw(packedTriangles, midUv(uv, a, b, c, 0));
            raw(packedTriangles, midUv(uv, a, b, c, 1));
        }
        return new NativeShadowGpuData(source, packedWeights, attributes, packedTriangles,
                vertices, (int) influences, triangles.length / 3, bones);
    }

    /** A new command-owned column-major palette, exactly boneCount matrices. */
    public ByteBuffer snapshotPalette(Matrix4f[] skin) {
        require(skin != null && skin.length == boneCount, "Palette bone count mismatch");
        int bytes = checkedBytes(skin.length, MATRIX_STRIDE, "palette");
        float[][] copy = new float[skin.length][];
        for (int i = 0; i < skin.length; i++) copy[i] = matrixValues(skin[i]);
        ByteBuffer result = allocate(bytes);
        for (float[] matrix : copy) for (float value : matrix) raw(result, value);
        return finish(result);
    }

    /** A new command-owned model matrix; singular finite matrices remain valid. */
    public static ByteBuffer snapshotModel(Matrix4f model) {
        float[] copy = matrixValues(model);
        ByteBuffer result = allocate(MATRIX_STRIDE);
        for (float value : copy) raw(result, value);
        return finish(result);
    }

    public ByteBuffer source() { return view(source); }
    public ByteBuffer weights() { return view(weights); }
    public ByteBuffer attributes() { return view(attributes); }
    public ByteBuffer triangles() { return view(triangles); }
    public int vertexCount() { return vertexCount; }
    public int influenceCount() { return influenceCount; }
    public int triangleCount() { return triangleCount; }
    public int boneCount() { return boneCount; }

    private static float midUv(float[][] uv, int a, int b, int c, int axis) {
        // Preserve +0 start and four separate float additions; no average reassociation.
        float sum = 0f;
        sum += uv[a][axis]; sum += uv[b][axis]; sum += uv[c][axis]; sum += uv[c][axis];
        return sum / 4f;
    }

    private static float[] matrixValues(Matrix4f matrix) {
        require(matrix != null, "Null matrix");
        float[] copy = matrix.get(new float[16]);
        for (float value : copy) finite(value, "matrix");
        return copy;
    }

    private static int checkedBytes(long count, int stride, String name) {
        require(count >= 0 && stride > 0 && count <= Integer.MAX_VALUE / stride,
                "Buffer capacity overflow: " + name);
        return (int) (count * stride);
    }

    private static void finite(float value, String name) {
        require(Float.isFinite(value), "Non-finite " + name);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    private static void raw(ByteBuffer target, float value) { target.putInt(Float.floatToRawIntBits(value)); }
    private static ByteBuffer allocate(int bytes) { return ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN); }
    private static ByteBuffer finish(ByteBuffer buffer) { buffer.flip(); return view(buffer); }
    private static ByteBuffer view(ByteBuffer buffer) { return buffer.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN); }
}
