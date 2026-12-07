package com.example.taczmeshloader.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Matrix4f;

/** Strict import contract, used only while loading definitions. */
public final class FxSpawnContract {
    private FxSpawnContract() {}

    static void keys(JsonObject value, String... allowed) {
        for (String key : value.keySet()) {
            boolean found = false;
            for (String name : allowed) if (name.equals(key)) { found = true; break; }
            if (!found) throw new IllegalArgumentException("Unsupported particle field: " + key);
        }
    }

    static float number(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("Particle value must be a number");
        float result = value.getAsFloat();
        if (!Float.isFinite(result)) throw new IllegalArgumentException("Non-finite particle value");
        return result;
    }

    public static float number(JsonObject value, String name) { return number(value.get(name)); }

    public static boolean bool(JsonObject value, String name) {
        JsonElement item = value.get(name);
        if (item == null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException("Particle boolean required: " + name);
        return item.getAsBoolean();
    }

    public static String string(JsonObject value, String name) {
        JsonElement item = value.get(name);
        if (item == null || !item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Particle string required: " + name);
        return item.getAsString();
    }

    static float[] vector(JsonObject value, String name) {
        JsonElement item = value.get(name);
        if (item == null || !item.isJsonArray() || item.getAsJsonArray().size() != 3)
            throw new IllegalArgumentException("Particle vector3 required: " + name);
        JsonArray array = item.getAsJsonArray();
        return new float[]{number(array.get(0)), number(array.get(1)), number(array.get(2))};
    }

    static boolean[] axes(JsonObject value, String name) {
        JsonElement item = value.get(name);
        if (item == null || !item.isJsonArray() || item.getAsJsonArray().size() != 3)
            throw new IllegalArgumentException("Particle boolean3 required: " + name);
        boolean[] result = new boolean[3];
        for (int i = 0; i < 3; i++) {
            JsonElement element = item.getAsJsonArray().get(i);
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean())
                throw new IllegalArgumentException("Particle axis must be boolean");
            result[i] = element.getAsBoolean();
        }
        return result;
    }

    public static Matrix4f basis(JsonObject value, String name) {
        JsonElement item = value.get(name);
        if (item == null || !item.isJsonArray() || item.getAsJsonArray().size() != 3)
            throw new IllegalArgumentException("Particle basis3 required: " + name);
        Matrix4f result = new Matrix4f();
        for (int row = 0; row < 3; row++) {
            JsonElement line = item.getAsJsonArray().get(row);
            if (!line.isJsonArray() || line.getAsJsonArray().size() != 3)
                throw new IllegalArgumentException("Particle basis row must have 3 numbers");
            for (int col = 0; col < 3; col++) result.set(col, row, number(line.getAsJsonArray().get(col)));
        }
        result.determineProperties();
        if (!Float.isFinite(result.determinant()) || Math.abs(result.determinant()) < 1e-30f)
            throw new IllegalArgumentException("Particle basis must be invertible");
        return result;
    }
}
