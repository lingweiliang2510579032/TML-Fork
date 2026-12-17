package com.example.taczmeshloader.nzmrender.material;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reload with the caller's resource reload; no hidden cross-pack registry or rig reordering. */
public final class NativeMaterials {
    public static final ResourceLocation DEFAULT_BINDINGS =
            ResourceLocation.fromNamespaceAndPath("taczmeshloader", "shaders/nzm_native/material_bindings.json");
    public static final ResourceLocation DEFAULT_CHARACTER_BINDINGS =
            ResourceLocation.fromNamespaceAndPath("taczmeshloader", "shaders/nzm_native/character_bindings.json");
    private final Map<String,NativeMaterial> materials;
    private final Map<String,Map<String,List<String>>> slots;
    private NativeMaterials(Map<String,NativeMaterial> materials, Map<String,Map<String,List<String>>> slots) {
        this.materials=Map.copyOf(materials); this.slots=Map.copyOf(slots);
    }
    public static NativeMaterials load(ResourceProvider resources) throws IOException { throw new IOException("Explicit weapon material resource is required"); }
    public static NativeMaterials load(ResourceProvider resources, ResourceLocation location) throws IOException {
        return loadFamily(resources,location,false);
    }
    public static NativeMaterials loadCharacter(ResourceProvider resources) throws IOException {
        throw new IOException("Explicit character material resource is required");
    }
    public static NativeMaterials loadCharacter(ResourceProvider resources, ResourceLocation location) throws IOException {
        return loadFamily(resources,location,true);
    }
    private static NativeMaterials loadFamily(ResourceProvider resources, ResourceLocation location, boolean character) throws IOException {
        try (var reader=resources.openAsReader(location)) {
            JsonObject root=JsonParser.parseReader(reader).getAsJsonObject();
            if (!(character?"nzm.character.materials.v1":"nzm.dynamic.materials.v1").equals(root.get("schema").getAsString()))
                throw new IllegalArgumentException("Unsupported NZM dynamic material bindings");
            Map<String,NativeMaterial> mats=new HashMap<>();
            for (var entry : root.getAsJsonObject("materials").entrySet()) {
                JsonObject data=entry.getValue().getAsJsonObject();
                int kind=data.get("kind").getAsInt();
                JsonArray t=data.getAsJsonArray("textures"), p=data.getAsJsonArray("params");
                boolean validTextureCount = t.size() == 8 || (!character && t.size() == 10);
                if (kind<0 || kind>(character?1:3) || !validTextureCount || p.size()!=48) throw new IllegalArgumentException("NZM binding dimensions");
                ResourceLocation[] textures=new ResourceLocation[t.size()]; float[] params=new float[48];
                for (int i=0;i<textures.length;i++) {
                    textures[i]=ResourceLocation.parse(t.get(i).getAsString());
                    if (resources.getResource(textures[i]).isEmpty()) throw new IOException("Missing NZM source texture: "+textures[i]);
                }
                for (int i=0;i<48;i++) {
                    params[i]=p.get(i).getAsFloat();
                    if (!Float.isFinite(params[i])) throw new IllegalArgumentException("Non-finite NZM material parameter");
                }
                float ratio=data.get("defaultRatio").getAsFloat(); int pattern=data.get("defaultPattern").getAsInt();
                if (!Float.isFinite(ratio) || ratio<0 || ratio>1 || pattern<0 || pattern>1)
                    throw new IllegalArgumentException("NZM default material selection");
                mats.put(entry.getKey(),new NativeMaterial(entry.getKey(),kind,textures,params,ratio,pattern,character));
            }
            Map<String,Map<String,List<String>>> slots=new HashMap<>();
            for (var appearance : root.getAsJsonObject("rigSlots").entrySet()) {
                Map<String,List<String>> rigs=new HashMap<>();
                for (var rig : appearance.getValue().getAsJsonObject().entrySet()) {
                    var names=new java.util.ArrayList<String>();
                    for (JsonElement id : rig.getValue().getAsJsonArray()) {
                        if (!mats.containsKey(id.getAsString())) throw new IllegalArgumentException("Unknown NZM slot binding");
                        names.add(id.getAsString());
                    }
                    rigs.put(rig.getKey(),List.copyOf(names));
                }
                slots.put(appearance.getKey(),Map.copyOf(rigs));
            }
            return new NativeMaterials(mats,slots);
        } catch (RuntimeException bad) { throw new IOException("Invalid NZM dynamic material bindings",bad); }
    }
    public NativeMaterial get(String id) {
        NativeMaterial result=materials.get(id);
        if (result==null) throw new IllegalArgumentException("Unknown NZM material: "+id);
        return result;
    }
    public NativeMaterial slot(String appearance, String rig, int sourceSlot) {
        Map<String,List<String>> rigs=slots.get(appearance);
        if (rigs==null || !rigs.containsKey(rig)) throw new IllegalArgumentException("Unresolved NZM rig/material: "+rig);
        return get(rigs.get(rig).get(sourceSlot));
    }
    public int size() { return materials.size(); }

    public java.util.Collection<ResourceLocation> texturesForAppearance(String appearance) {
        Map<String, List<String>> rigs = slots.get(appearance);
        if (rigs == null || rigs.isEmpty()) return List.of();
        java.util.Set<ResourceLocation> set = new java.util.LinkedHashSet<>();
        for (List<String> matIds : rigs.values()) {
            for (String matId : matIds) {
                NativeMaterial mat = materials.get(matId);
                if (mat == null) continue;
                for (ResourceLocation tex : mat.textures()) {
                    if (tex != null) set.add(tex);
                }
            }
        }
        return set;
    }

    public java.util.Collection<ResourceLocation> allTextures() {
        java.util.Set<ResourceLocation> set = new java.util.LinkedHashSet<>();
        for (NativeMaterial mat : materials.values()) {
            for (ResourceLocation tex : mat.textures()) {
                if (tex != null) set.add(tex);
            }
        }
        return set;
    }
}
