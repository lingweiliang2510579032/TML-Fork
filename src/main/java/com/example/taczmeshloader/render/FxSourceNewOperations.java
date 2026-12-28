package com.example.taczmeshloader.render;

/** Numeric operation helper for source Cascade graphs defined in shader programs. */
public final class FxSourceNewOperations {
    private FxSourceNewOperations() {}

    public static int additional(String material) {
        if (material == null || !material.startsWith("source_")) return -1;
        try {
            int op = Integer.parseInt(material.substring(7));
            return (op >= 509 && op <= 514) ? op : -1;
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }
}
