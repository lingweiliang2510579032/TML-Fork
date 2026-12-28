package com.example.taczmeshloader.nzmrender;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import java.util.Set;

/** Resource choices are owned by one presentation, with no global weapon table or muzzle default. */
public record NativePresentationBindings(ResourceLocation weaponMaterials, String leftMuzzle, String rightMuzzle) {
    public static NativePresentationBindings read(JsonObject root) {
        if (root == null) throw new IllegalArgumentException("Missing native presentation");
        String resource = text(root.get("weapon_materials"));
        ResourceLocation materials = ResourceLocation.tryParse(resource);
        if (materials == null || !resource.equals(materials.toString()) || materials.getPath().isEmpty())
            throw new IllegalArgumentException("Invalid native weapon material resource");
        JsonElement value = root.get("muzzle_sockets");
        if (value == null || !value.isJsonObject()) throw new IllegalArgumentException("Missing native muzzle sockets");
        JsonObject sockets = value.getAsJsonObject();
        if (!sockets.keySet().equals(Set.of("left", "right"))) throw new IllegalArgumentException("Invalid native muzzle sides");
        return new NativePresentationBindings(materials, text(sockets.get("left")), text(sockets.get("right")));
    }
    private static String text(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Missing native presentation string");
        String result = value.getAsString();
        if (result.isBlank() || result.length() > 32767 || result.indexOf('\0') >= 0)
            throw new IllegalArgumentException("Invalid native presentation string");
        return result;
    }
}
