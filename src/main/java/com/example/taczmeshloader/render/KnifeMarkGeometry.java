package com.example.taczmeshloader.render;

import java.util.Arrays;

/** Clips a slash to one collision-shape face; coordinates stay local to its block. */
public final class KnifeMarkGeometry {
    public static final double SURFACE_OFFSET = 0.0008;
    private KnifeMarkGeometry() {}

    /** Triangle vertices contain local XYZ and original slash UV, five floats per vertex. */
    public static float[] clippedSlash(int axis, int sign, double plane, double centerU, double centerV,
                                       double minU, double minV, double maxU, double maxV,
                                       double angle, double length, double width) {
        double[] inputs = {plane, centerU, centerV, minU, minV, maxU, maxV, angle, length, width};
        for (double value : inputs) if (!Double.isFinite(value)) return new float[0];
        if (axis < 0 || axis > 2 || Math.abs(sign) != 1 || minU >= maxU || minV >= maxV
                || length <= 0 || width <= 0) return new float[0];
        double[][] a = new double[12][4], b = new double[12][4];
        double cos = Math.cos(angle), sin = Math.sin(angle);
        for (int i = 0; i < 4; i++) {
            double u = i == 0 || i == 3 ? 0 : 1, v = i < 2 ? 0 : 1;
            double x = (u - .5) * length, y = (v - .5) * width;
            a[i][0] = centerU + cos * x - sin * y;
            a[i][1] = centerV + sin * x + cos * y;
            a[i][2] = u; a[i][3] = v;
        }
        int count = 4;
        for (int edge = 0; edge < 4 && count > 0; edge++) {
            int coordinate = edge < 2 ? 0 : 1;
            double bound = edge == 0 ? minU : edge == 1 ? maxU : edge == 2 ? minV : maxV;
            boolean lower = edge == 0 || edge == 2;
            int written = 0;
            double[] previous = a[count - 1];
            boolean previousInside = lower ? previous[coordinate] >= bound : previous[coordinate] <= bound;
            for (int i = 0; i < count; i++) {
                double[] current = a[i];
                boolean inside = lower ? current[coordinate] >= bound : current[coordinate] <= bound;
                if (inside != previousInside) {
                    double t = (bound - previous[coordinate]) / (current[coordinate] - previous[coordinate]);
                    for (int j = 0; j < 4; j++) b[written][j] = previous[j] + t * (current[j] - previous[j]);
                    b[written++][coordinate] = bound;
                }
                if (inside) System.arraycopy(current, 0, b[written++], 0, 4);
                previous = current; previousInside = inside;
            }
            double[][] swap = a; a = b; b = swap; count = written;
        }
        if (count < 3) return new float[0];
        float[] result = new float[(count - 2) * 15];
        int written = 0;
        for (int triangle = 1; triangle + 1 < count; triangle++) {
            double area = (a[triangle][0] - a[0][0]) * (a[triangle + 1][1] - a[0][1])
                    - (a[triangle][1] - a[0][1]) * (a[triangle + 1][0] - a[0][0]);
            if (Math.abs(area) < 1e-12) continue;
            for (int index : new int[]{0, triangle, triangle + 1}) {
                double u = a[index][0], v = a[index][1], normal = plane + sign * SURFACE_OFFSET;
                result[written++] = (float) (axis == 0 ? normal : u);
                result[written++] = (float) (axis == 1 ? normal : v);
                result[written++] = (float) (axis == 2 ? normal : axis == 0 ? u : v);
                result[written++] = (float) a[index][2]; result[written++] = (float) a[index][3];
            }
        }
        return written == result.length ? result : Arrays.copyOf(result, written);
    }
}
