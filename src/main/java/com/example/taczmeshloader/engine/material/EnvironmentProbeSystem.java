package com.example.taczmeshloader.engine.material;

import org.joml.Vector3f;

/**
 * Procedural and pack-driven 3-band spherical harmonics (SH9) diffuse irradiance probe helper.
 * Contains strictly algorithmic baking logic with zero bundled third-party cubemap assets.
 *
 * <p>Uses the classic 7-{@code vec4} GPU packing ({@code shAr, shAg, shAb, shBr, shBg, shBb, shC})
 * so diffuse irradiance evaluation stays cheap (a handful of dot products per fragment).</p>
 */
public final class EnvironmentProbeSystem {
    public static final class Sh9Probe {
        public final float[] shAr = new float[4];
        public final float[] shAg = new float[4];
        public final float[] shAb = new float[4];
        public final float[] shBr = new float[4];
        public final float[] shBg = new float[4];
        public final float[] shBb = new float[4];
        public final float[] shC = new float[4];
        public final float envIntensity;

        public Sh9Probe(float envIntensity) {
            this.envIntensity = envIntensity;
        }

        /** Evaluates linear diffuse irradiance in world space (exact match to GLSL shader). */
        public void evaluate(float nx, float ny, float nz, Vector3f out) {
            float x1R = shAr[0] * nx + shAr[1] * ny + shAr[2] * nz + shAr[3];
            float x1G = shAg[0] * nx + shAg[1] * ny + shAg[2] * nz + shAg[3];
            float x1B = shAb[0] * nx + shAb[1] * ny + shAb[2] * nz + shAb[3];

            float vB0 = nx * ny, vB1 = ny * nz, vB2 = nz * nz, vB3 = nz * nx;
            float x2R = shBr[0] * vB0 + shBr[1] * vB1 + shBr[2] * vB2 + shBr[3] * vB3;
            float x2G = shBg[0] * vB0 + shBg[1] * vB1 + shBg[2] * vB2 + shBg[3] * vB3;
            float x2B = shBb[0] * vB0 + shBb[1] * vB1 + shBb[2] * vB2 + shBb[3] * vB3;

            float vC = nx * nx - ny * ny;
            out.set(
                    Math.max(0f, (x1R + x2R + shC[0] * vC) * envIntensity),
                    Math.max(0f, (x1G + x2G + shC[1] * vC) * envIntensity),
                    Math.max(0f, (x1B + x2B + shC[2] * vC) * envIntensity)
            );
        }
    }

    /** Neutral studio daylight sky/horizon/ground hemisphere baked directly via numerical SH projection. */
    public static final Sh9Probe STUDIO_DAYLIGHT = bakeHemisphere(
            new Vector3f(0.32f, 0.52f, 0.92f),
            new Vector3f(0.76f, 0.84f, 0.96f),
            new Vector3f(0.16f, 0.19f, 0.24f),
            1.0f
    );

    private EnvironmentProbeSystem() {}

    /**
     * Numerically projects an analytic sky-horizon-ground radiance field onto 3-band real
     * spherical harmonics using a Fibonacci sphere quadrature (256 samples, deterministic).
     */
    public static Sh9Probe bakeHemisphere(Vector3f zenith, Vector3f horizon, Vector3f ground, float intensity) {
        final int n = 256;
        final float goldenAngle = (float) (Math.PI * (3.0 - Math.sqrt(5.0)));
        final float weight = (float) ((4.0 * Math.PI) / n);
        float[][] c = new float[9][3];

        for (int i = 0; i < n; i++) {
            float y = 1f - (2f * (i + 0.5f)) / n;
            float r = (float) Math.sqrt(Math.max(0f, 1f - y * y));
            float theta = goldenAngle * i;
            float x = (float) Math.cos(theta) * r;
            float z = (float) Math.sin(theta) * r;

            float rr, rg, rb;
            if (y >= 0f) {
                float t = (float) Math.pow(y, 0.65);
                rr = horizon.x + (zenith.x - horizon.x) * t;
                rg = horizon.y + (zenith.y - horizon.y) * t;
                rb = horizon.z + (zenith.z - horizon.z) * t;
            } else {
                float t = Math.min(1f, -y * 1.8f);
                rr = horizon.x * 0.65f + (ground.x - horizon.x * 0.65f) * t;
                rg = horizon.y * 0.65f + (ground.y - horizon.y * 0.65f) * t;
                rb = horizon.z * 0.65f + (ground.z - horizon.z * 0.65f) * t;
            }

            float[] b = {
                    0.282095f,
                    0.488603f * y,
                    0.488603f * z,
                    0.488603f * x,
                    1.092548f * x * y,
                    1.092548f * y * z,
                    0.315392f * (3f * z * z - 1f),
                    1.092548f * x * z,
                    0.546274f * (x * x - y * y)
            };
            for (int k = 0; k < 9; k++) {
                c[k][0] += rr * b[k] * weight;
                c[k][1] += rg * b[k] * weight;
                c[k][2] += rb * b[k] * weight;
            }
        }

        // Apply Ramamoorthi-Hanrahan irradiance convolution constants (divide by PI inside A_l).
        float a0 = 0.886227f / (float) Math.PI;
        float a1 = 1.023328f / (float) Math.PI;
        float a2 = 0.495416f / (float) Math.PI;

        Sh9Probe p = new Sh9Probe(Math.max(0f, intensity));
        // L0 + L1 packed into shAr/shAg/shAb: (c3*x, c1*y, c2*z, c0)
        packL01(p.shAr, c, 0, a0, a1, a2);
        packL01(p.shAg, c, 1, a0, a1, a2);
        packL01(p.shAb, c, 2, a0, a1, a2);
        // L2 quadratic terms: (xy, yz, z^2, zx)
        packL2(p.shBr, c, 0, a2);
        packL2(p.shBg, c, 1, a2);
        packL2(p.shBb, c, 2, a2);
        // L2 (x^2 - y^2)
        p.shC[0] = a2 * 0.546274f * c[8][0];
        p.shC[1] = a2 * 0.546274f * c[8][1];
        p.shC[2] = a2 * 0.546274f * c[8][2];
        p.shC[3] = 1f;
        return p;
    }

    private static void packL01(float[] dst, float[][] c, int ch, float a0, float a1, float a2) {
        dst[0] = a1 * 0.488603f * c[3][ch];
        dst[1] = a1 * 0.488603f * c[1][ch];
        dst[2] = a1 * 0.488603f * c[2][ch];
        dst[3] = a0 * 0.282095f * c[0][ch] - a2 * 0.315392f * c[6][ch];
    }

    private static void packL2(float[] dst, float[][] c, int ch, float a2) {
        dst[0] = a2 * 1.092548f * c[4][ch];
        dst[1] = a2 * 1.092548f * c[5][ch];
        dst[2] = a2 * 3f * 0.315392f * c[6][ch];
        dst[3] = a2 * 1.092548f * c[7][ch];
    }
}
