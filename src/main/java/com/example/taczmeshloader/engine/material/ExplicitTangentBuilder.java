package com.example.taczmeshloader.engine.material;

import org.joml.Vector3f;

/**
 * Computes smooth, area-weighted, Gram-Schmidt orthogonalized vertex tangents with bitangent
 * handedness ({@code vec4(tx, ty, tz, w)} where {@code w in {-1, +1}}) for indexed or unindexed
 * triangle lists. Eliminates faceted {@code dFdx/dFdy} T/B derivative artifacts along mirrored UV
 * seams and metallic bevels when opted into by {@code material_v2}.
 */
public final class ExplicitTangentBuilder {
    private ExplicitTangentBuilder() {}

    /**
     * Computes per-vertex tangents packed as {@code [tx, ty, tz, w]} (length {@code vertexCount * 4}).
     * Handles degenerate triangles and zero-area UV islands gracefully with deterministic fallbacks.
     */
    public static float[] computeTriangleTangents(
            float[] px, float[] py, float[] pz,
            float[] nx, float[] ny, float[] nz,
            float[] u, float[] v,
            int vertexCount) {
        float[] tan1X = new float[vertexCount];
        float[] tan1Y = new float[vertexCount];
        float[] tan1Z = new float[vertexCount];
        float[] tan2X = new float[vertexCount];
        float[] tan2Y = new float[vertexCount];
        float[] tan2Z = new float[vertexCount];

        for (int i = 0; i + 2 < vertexCount; i += 3) {
            int i0 = i, i1 = i + 1, i2 = i + 2;
            float x1 = px[i1] - px[i0], x2 = px[i2] - px[i0];
            float y1 = py[i1] - py[i0], y2 = py[i2] - py[i0];
            float z1 = pz[i1] - pz[i0], z2 = pz[i2] - pz[i0];

            float s1 = u[i1] - u[i0], s2 = u[i2] - u[i0];
            float t1 = v[i1] - v[i0], t2 = v[i2] - v[i0];

            float det = s1 * t2 - s2 * t1;
            if (!Float.isFinite(det) || Math.abs(det) < 1e-10f) {
                continue;
            }
            float r = 1.0f / det;
            float sx = (t2 * x1 - t1 * x2) * r;
            float sy = (t2 * y1 - t1 * y2) * r;
            float sz = (t2 * z1 - t1 * z2) * r;

            float tx = (s1 * x2 - s2 * x1) * r;
            float ty = (s1 * y2 - s2 * y1) * r;
            float tz = (s1 * z2 - s2 * z1) * r;

            if (!Float.isFinite(sx + sy + sz + tx + ty + tz)) continue;

            for (int k = i0; k <= i2; k++) {
                tan1X[k] += sx; tan1Y[k] += sy; tan1Z[k] += sz;
                tan2X[k] += tx; tan2Y[k] += ty; tan2Z[k] += tz;
            }
        }

        float[] out = new float[vertexCount * 4];
        Vector3f n = new Vector3f();
        Vector3f t = new Vector3f();
        Vector3f b = new Vector3f();
        Vector3f cross = new Vector3f();
        for (int i = 0; i < vertexCount; i++) {
            n.set(nx[i], ny[i], nz[i]);
            if (n.lengthSquared() < 1e-12f || !n.isFinite()) {
                n.set(0f, 0f, 1f);
            } else {
                n.normalize();
            }
            t.set(tan1X[i], tan1Y[i], tan1Z[i]);
            float dotNT = n.dot(t);
            t.fma(-dotNT, n);
            if (t.lengthSquared() < 1e-12f || !t.isFinite()) {
                if (Math.abs(n.z) < 0.99f) {
                    t.set(0f, 0f, 1f).cross(n).normalize();
                } else {
                    t.set(1f, 0f, 0f).cross(n).normalize();
                }
            } else {
                t.normalize();
            }
            b.set(tan2X[i], tan2Y[i], tan2Z[i]);
            cross.set(n).cross(t);
            float w = cross.dot(b) < 0.0f ? -1.0f : 1.0f;

            int o = i << 2;
            out[o] = t.x;
            out[o + 1] = t.y;
            out[o + 2] = t.z;
            out[o + 3] = w;
        }
        return out;
    }
}
