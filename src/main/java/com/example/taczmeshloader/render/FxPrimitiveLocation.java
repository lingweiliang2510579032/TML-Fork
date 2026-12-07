package com.example.taczmeshloader.render;

import com.google.gson.JsonObject;
import java.util.function.DoubleSupplier;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Single UE3 primitive cylinder or sphere. All sampling/allocation happens at particle birth. */
public final class FxPrimitiveLocation {
    private final boolean sphere;
    private final int heightAxis, radial0, radial1;
    private final float radiusMin, radiusMax, heightMin, heightMax, scaleMin, scaleMax;
    private final float[] startMin, startMax;
    private final boolean[] positive, negative;
    private final boolean surfaceOnly, velocity, radialVelocity, adjustForWorldSpace;
    private final Matrix4f worldBasis, inverseWorldBasis;

    private FxPrimitiveLocation(JsonObject json) {
        String type = FxSpawnContract.string(json, "type");
        sphere = "sphere".equals(type);
        if (!sphere && !"cylinder".equals(type)) throw new IllegalArgumentException("Unsupported particle primitive");
        if (sphere) FxSpawnContract.keys(json, "type", "radius_min", "radius_max", "start_location_min", "start_location_max",
                "positive_axes", "negative_axes", "surface_only", "velocity", "velocity_scale_min", "velocity_scale_max", "world_basis");
        else FxSpawnContract.keys(json, "type", "height_axis", "radius_min", "radius_max", "height_min", "height_max",
                "start_location_min", "start_location_max", "positive_axes", "negative_axes", "surface_only", "velocity",
                "velocity_scale_min", "velocity_scale_max", "radial_velocity", "adjust_for_world_space", "world_basis");
        heightAxis = sphere ? 2 : switch (FxSpawnContract.string(json, "height_axis")) {
            case "X" -> 0; case "Y" -> 1; case "Z" -> 2;
            default -> throw new IllegalArgumentException("Unsupported cylinder height axis");
        };
        radial0 = heightAxis == 0 ? 1 : 0;
        radial1 = heightAxis == 2 ? 1 : 2;
        radiusMin = FxSpawnContract.number(json, "radius_min"); radiusMax = FxSpawnContract.number(json, "radius_max");
        heightMin = sphere ? 0 : FxSpawnContract.number(json, "height_min"); heightMax = sphere ? 0 : FxSpawnContract.number(json, "height_max");
        if (radiusMin < 0 || radiusMax < 0 || heightMin < 0 || heightMax < 0)
            throw new IllegalArgumentException("Cylinder dimensions must be nonnegative");
        scaleMin = FxSpawnContract.number(json, "velocity_scale_min"); scaleMax = FxSpawnContract.number(json, "velocity_scale_max");
        startMin = FxSpawnContract.vector(json, "start_location_min"); startMax = FxSpawnContract.vector(json, "start_location_max");
        positive = FxSpawnContract.axes(json, "positive_axes"); negative = FxSpawnContract.axes(json, "negative_axes");
        surfaceOnly = FxSpawnContract.bool(json, "surface_only"); velocity = FxSpawnContract.bool(json, "velocity");
        radialVelocity = !sphere && FxSpawnContract.bool(json, "radial_velocity");
        adjustForWorldSpace = !sphere && FxSpawnContract.bool(json, "adjust_for_world_space");
        worldBasis = json.has("world_basis") ? FxSpawnContract.basis(json, "world_basis") : null;
        inverseWorldBasis = worldBasis == null ? null : new Matrix4f(worldBasis).invert();
    }

    public static FxPrimitiveLocation parse(JsonObject json, boolean localSpace) {
        FxPrimitiveLocation result = new FxPrimitiveLocation(json);
        if (result.velocity && !localSpace && !result.adjustForWorldSpace && result.worldBasis == null)
            throw new IllegalArgumentException("World cylinder velocity needs explicit world_basis");
        return result;
    }

    public static final class Sample {
        public final Vector3f offset = new Vector3f();
        private final Vector3f start = new Vector3f(), scratch = new Vector3f();
        private float scale;
    }

    public Sample sample(DoubleSupplier random) {
        Sample result = new Sample();
        for (int axis = 0; axis < 3; axis++)
            result.start.setComponent(axis, range(startMin[axis], startMax[axis], random));
        float radius = range(radiusMin, radiusMax, random);
        float halfHeight = range(heightMin, heightMax, random) * 0.5f;
        Vector3f direction = result.scratch;
        for (int attempt = 0; ; attempt++) {
            for (int axis = 0; axis < 3; axis++) {
                float fraction = (float) random.getAsDouble();
                float value = positive[axis] ? (negative[axis] ? fraction * 2 - 1 : fraction)
                        : (negative[axis] ? -fraction : 0);
                direction.setComponent(axis, value);
            }
            if (sphere) break;
            float a = direction.get(radial0) * radius, b = direction.get(radial1) * radius;
            if (a * a + b * b <= radius * radius || attempt >= 50) break;
        }
        if (sphere) {
            float square = direction.lengthSquared();
            // UE FVector.Normalize leaves a tiny nonzero vector unchanged, rather than replacing it.
            float inverseLength = square > 1e-8f ? (float) (1.0 / Math.sqrt(square)) : 1;
            for (int axis = 0; axis < 3; axis++) {
                float raw = direction.get(axis), normal = raw * inverseLength;
                float limit = Math.abs(normal) * radius;
                float offset = (surfaceOnly ? normal : raw) * radius;
                result.offset.setComponent(axis, clamp(offset, -limit, limit));
            }
            result.offset.add(result.start);
            result.scale = velocity ? range(scaleMin, scaleMax, random) : 0;
            return result;
        }
        float a = direction.get(radial0), b = direction.get(radial1);
        float square = a * a + b * b;
        float inverseLength = square > 1e-8f ? (float) (1.0 / Math.sqrt(square)) : 0;
        float na = a * inverseLength, nb = b * inverseLength;
        float h = direction.get(heightAxis) * halfHeight;
        boolean cap = Math.abs(Math.abs(h) - halfHeight) < 1e-8f;
        float x = surfaceOnly && !cap ? na * radius : a * radius;
        float y = surfaceOnly && !cap ? nb * radius : b * radius;
        float maxA = Math.abs(na) * radius, maxB = Math.abs(nb) * radius;
        result.offset.setComponent(radial0, clamp(x, -maxA, maxA));
        result.offset.setComponent(radial1, clamp(y, -maxB, maxB));
        result.offset.setComponent(heightAxis, clamp(h, -halfHeight, halfHeight));
        result.offset.add(result.start);
        result.scale = velocity ? range(scaleMin, scaleMax, random) : 0;
        return result;
    }

    /** sourceToSimulation = motion_basis for local particles, birth pose * basis otherwise. */
    public void velocity(Sample sample, boolean localSpace, Matrix4f sourceToSimulation, Vector3f out) {
        if (!velocity) { out.zero(); return; }
        if (localSpace || adjustForWorldSpace) {
            out.set(sample.offset).sub(sample.start);
            if (radialVelocity && localSpace) out.setComponent(heightAxis, 0);
            sourceToSimulation.transformDirection(out);
        } else {
            sourceToSimulation.transformDirection(out.set(sample.offset));
            worldBasis.transformDirection(sample.scratch.set(sample.start));
            out.sub(sample.scratch);
            if (radialVelocity) {
                inverseWorldBasis.transformDirection(out);
                out.setComponent(heightAxis, 0);
                worldBasis.transformDirection(out);
            }
        }
        out.mul(sample.scale);
    }

    private static float range(float min, float max, DoubleSupplier random) {
        // Match Constant's absence of a random draw, and Uniform's endpoint interpolation.
        return min == max ? min : min + (max - min) * (float) random.getAsDouble();
    }
    private static float clamp(float value, float min, float max) { return value < min ? min : value < max ? value : max; }
}
