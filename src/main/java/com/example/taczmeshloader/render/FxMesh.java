package com.example.taczmeshloader.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Matrix4f;

/** Immutable, bounded source mesh. Coordinates and wedge UVs are kept separate from unit conversion. */
public final class FxMesh {
    public final float[][] vertices;
    public final Matrix4f basis;
    public final float[] scaleMin, scaleMax, rotationMin, rotationMax;
    public final float[] rotationRateMin, rotationRateMax;
    public final float rotationRateUnitScale;
    public final float[][] scaleCurve;
    public final FxCurveEvaluator scaleCurveEval;
    public final FxCurveEvaluator rotationRateCurveEval;
    public final String rotationOrder, lockedAxes;

    private FxMesh(JsonObject json, int maxVertices) {
        this(json, maxVertices, null);
    }

    private FxMesh(JsonObject json, int maxVertices, @javax.annotation.Nullable java.util.Map<String, float[][]> sharedVertices) {
        rotationOrder = json.has("rotation_order") ? json.get("rotation_order").getAsString() : "xyz_euler";
        lockedAxes = json.has("locked_axes") ? json.get("locked_axes").getAsString() : "EDVLF_None";
        if (!"pitch_yaw_roll_candidate".equals(rotationOrder)
                && !"roll_pitch_yaw_candidate".equals(rotationOrder)
                && !"xyz_euler".equals(rotationOrder)) {
            throw new IllegalArgumentException("Mesh rotation convention must be explicit");
        }
        if (json.has("vertices_ref")) {
            if (sharedVertices == null) {
                throw new IllegalArgumentException("FX mesh vertices_ref requires extras.fx.mesh_vertices pool");
            }
            float[][] shared = sharedVertices.get(json.get("vertices_ref").getAsString());
            if (shared == null || shared.length == 0 || shared.length > maxVertices || shared.length % 3 != 0) {
                throw new IllegalArgumentException("FX mesh vertices_ref missing or invalid");
            }
            vertices = shared;
        } else {
            vertices = parseVerticesArray(json.getAsJsonArray("vertices"), maxVertices);
        }
        JsonArray b = json.getAsJsonArray("basis");
        if (b == null || b.size() != 3) throw new IllegalArgumentException("FX mesh needs explicit source basis");
        basis = parseBasis(b);
        scaleMin = vector(json, "scale_min", 1f);
        scaleMax = json.has("scale_max") ? vector(json, "scale_max", 1f) : scaleMin;
        rotationMin = vector(json, "rotation_min", 0f);
        rotationMax = json.has("rotation_max") ? vector(json, "rotation_max", 0f) : rotationMin;
        if (json.has("rotation_rate_min") != json.has("rotation_rate_max")) {
            throw new IllegalArgumentException("Mesh rotation rate requires both bounds");
        }
        float rateScale = parseRotationRateUnitScale(
                json.has("rotation_rate_units") ? json.get("rotation_rate_units").getAsString() : "turns_per_second");
        this.rotationRateUnitScale = rateScale;
        if (json.has("rotation_rate_min")) {
            rotationRateMin = scaleVec(vector(json, "rotation_rate_min", 0f), rateScale);
            rotationRateMax = scaleVec(vector(json, "rotation_rate_max", 0f), rateScale);
        } else {
            rotationRateMin = null;
            rotationRateMax = null;
        }
        if (json.has("rotation_rate_curve")) {
            rotationRateCurveEval = FxCurveEvaluator.parse(json.get("rotation_rate_curve"), 3);
        } else {
            rotationRateCurveEval = null;
        }
        if (json.has("scale_curve")) {
            JsonElement scEl = json.get("scale_curve");
            if (scEl.isJsonArray() && scEl.getAsJsonArray().size() > 4096) {
                throw new IllegalArgumentException("FX mesh scale curve too large");
            }
            scaleCurveEval = FxCurveEvaluator.parse(scEl, 3);
            scaleCurve = scaleCurveEval.toLinearSamples(32);
        } else {
            scaleCurve = new float[][]{{0, 1, 1, 1}};
            scaleCurveEval = FxCurveEvaluator.constant(1f, 1f, 1f);
        }
    }

    private static float parseRotationRateUnitScale(String units) {
        return switch (units) {
            case "turns_per_second", "turns/s" -> 1f;
            case "deg_per_second", "degrees_per_second", "deg/s" -> 1f / 360f;
            case "rad_per_second", "radians_per_second", "rad/s" -> (float) (1.0 / (Math.PI * 2.0));
            default -> throw new IllegalArgumentException("Unsupported mesh rotation rate units: " + units);
        };
    }

    private static float[] scaleVec(float[] v, float factor) {
        if (factor == 1f) return v;
        return new float[]{v[0] * factor, v[1] * factor, v[2] * factor};
    }

    public static Matrix4f parseBasis(JsonArray b) {
        if (b == null || b.size() != 3) throw new IllegalArgumentException("FX basis shape");
        Matrix4f basis = new Matrix4f();
        for (int row = 0; row < 3; row++) {
            if (b.get(row).getAsJsonArray().size() != 3) throw new IllegalArgumentException("FX mesh basis shape");
            for (int col = 0; col < 3; col++) {
                basis.set(col, row, finite(b.get(row).getAsJsonArray().get(col).getAsFloat()));
            }
        }
        // Indexed writes do not refresh JOML's identity/orthonormal fast-path flags.
        basis.determineProperties();
        return basis;
    }

    private static float finite(float v) {
        if (!Float.isFinite(v)) throw new IllegalArgumentException("Non-finite FX mesh data");
        return v;
    }

    public static float[] vector(JsonObject json, String key, float fallback) {
        if (!json.has(key)) return new float[]{fallback, fallback, fallback};
        JsonArray a = json.getAsJsonArray(key);
        if (a.size() != 3) throw new IllegalArgumentException("FX vector requires 3 components: " + key);
        return new float[]{finite(a.get(0).getAsFloat()), finite(a.get(1).getAsFloat()), finite(a.get(2).getAsFloat())};
    }

    public static FxMesh parse(JsonObject json) {
        return parse(json, false);
    }

    public static float[][] parseVerticesArray(JsonArray rows, int maxVertices) {
        if (rows == null || rows.size() == 0 || rows.size() > maxVertices || rows.size() % 3 != 0) {
            throw new IllegalArgumentException("FX mesh must contain bounded complete triangles");
        }
        float[][] out = new float[rows.size()][];
        for (int i = 0; i < out.length; i++) {
            JsonArray row = rows.get(i).getAsJsonArray();
            if (row.size() != 5 && row.size() != 8) {
                throw new IllegalArgumentException("FX mesh vertex requires xyzuv and optional normal xyz");
            }
            out[i] = new float[row.size()];
            for (int j = 0; j < row.size(); j++) out[i][j] = finite(row.get(j).getAsFloat());
        }
        return out;
    }

    /** Only explicit held source meshes need the higher bound; existing callers retain 4096 triangles. */
    public static FxMesh parse(JsonObject json, boolean held) {
        return parse(json, held, (java.util.Map<String, float[][]>) null);
    }

    public static FxMesh parse(JsonObject json, boolean held, @javax.annotation.Nullable java.util.Map<String, float[][]> sharedVertices) {
        try {
            return new FxMesh(json, held ? 32768 : 12288, sharedVertices);
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Malformed source FX mesh", error);
        }
    }

    public static FxMesh parse(JsonObject json, boolean held, JsonObject rate) {
        return parse(json, held, rate, null);
    }

    public static FxMesh parse(JsonObject json, boolean held, @javax.annotation.Nullable JsonObject rate,
                               @javax.annotation.Nullable java.util.Map<String, float[][]> sharedVertices) {
        if (rate == null) return parse(json, held, sharedVertices);
        if (json.has("rotation_rate_min") || json.has("rotation_rate_max")) {
            throw new IllegalArgumentException("Duplicate mesh rotation rate definitions");
        }
        if (!rate.has("min") || !rate.has("max")) {
            throw new IllegalArgumentException("Mesh rotation rate requires min/max");
        }
        String units = rate.has("units") ? rate.get("units").getAsString() : "turns_per_second";
        parseRotationRateUnitScale(units);
        for (String key : rate.keySet()) {
            if (!key.equals("units") && !key.equals("min") && !key.equals("max") && !key.equals("curve")) {
                throw new IllegalArgumentException("Unsupported mesh rotation rate field: " + key);
            }
        }
        JsonObject combined = new JsonObject();
        for (var entry : json.entrySet()) combined.add(entry.getKey(), entry.getValue());
        combined.addProperty("rotation_rate_units", units);
        combined.add("rotation_rate_min", rate.get("min"));
        combined.add("rotation_rate_max", rate.get("max"));
        if (rate.has("curve")) combined.add("rotation_rate_curve", rate.get("curve"));
        return parse(combined, held, sharedVertices);
    }
}
