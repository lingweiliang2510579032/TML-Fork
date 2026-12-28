package com.example.taczmeshloader.nzmrender;

/** Constructor-only structural filtering; never infer permanence from a sampled pose. */
final class NativePermanentTriangleFilter {
    private NativePermanentTriangleFilter() {}

    // Inputs are the validated, immutable source arrays owned by NativeSkeletalMesh.
    static int[] filter(float[][] positions, int[][] bones, float[][] weights, int[] indices) {
        int retained = 0;
        for (int i = 0; i < indices.length; i += 3) {
            if (!duplicateEdge(positions, bones, weights, indices, i)) retained += 3;
        }
        if (retained == indices.length) return indices;
        int[] result = new int[retained];
        int cursor = 0;
        for (int i = 0; i < indices.length; i += 3) {
            if (duplicateEdge(positions, bones, weights, indices, i)) continue;
            result[cursor++] = indices[i];
            result[cursor++] = indices[i + 1];
            result[cursor++] = indices[i + 2];
        }
        return result;
    }

    private static boolean duplicateEdge(float[][] p, int[][] b, float[][] w, int[] ids, int i) {
        return same(p, b, w, ids[i], ids[i + 1])
                || same(p, b, w, ids[i + 1], ids[i + 2])
                || same(p, b, w, ids[i + 2], ids[i]);
    }

    private static boolean same(float[][] p, int[][] b, float[][] w, int a, int c) {
        for (int k = 0; k < 3; k++) {
            if (!Float.isFinite(p[a][k]) || !Float.isFinite(p[c][k])
                    || Float.floatToRawIntBits(p[a][k]) != Float.floatToRawIntBits(p[c][k])) return false;
        }
        if (b[a].length != b[c].length || w[a].length != w[c].length) return false;
        for (int j = 0; j < w[a].length; j++) {
            if (b[a][j] != b[c][j] || !Float.isFinite(w[a][j]) || !Float.isFinite(w[c][j])
                    || Float.floatToRawIntBits(w[a][j]) != Float.floatToRawIntBits(w[c][j])) return false;
        }
        return true;
    }

    /** Exact current CPU QUADS to cached GPU TRIANGLES correspondence, no allocation. */
    static boolean matches(int[] indices, boolean reverse, int[] order, int submitted) {
        if (indices.length == 0 || submitted != (long) indices.length / 3 * 4) return false;
        for (int i = 0, q = 0; i < indices.length; i += 3, q += 4) {
            int a = indices[i], b = indices[i + (reverse ? 2 : 1)], c = indices[i + (reverse ? 1 : 2)];
            if (order[q] != a || order[q + 1] != b || order[q + 2] != c || order[q + 3] != c) return false;
        }
        return true;
    }
}
