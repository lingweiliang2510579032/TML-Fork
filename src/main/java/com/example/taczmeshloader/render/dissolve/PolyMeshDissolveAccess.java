package com.example.taczmeshloader.render.dissolve;

import net.minecraft.resources.ResourceLocation;

import java.util.Map;

/** Per-model storage and transient frame state for data-driven mesh dissolve rendering. */
public interface PolyMeshDissolveAccess {
    void tml$setDissolveConfig(MeshDissolveConfig config);
    MeshDissolveConfig tml$getDissolveConfig();

    void tml$beginFrame(boolean firstPersonActive, float inspectSeconds, String skinId);
    void tml$endFrame();

    boolean tml$isFirstPersonActive();
    float tml$getInspectSeconds();
    String tml$getSkinId();
    boolean tml$hasActiveLayerThisFrame();

    void tml$setCutoutFrame(ResourceLocation baseTexture, int quantizedLight);
    ResourceLocation tml$getCutoutTexture();
    int tml$getCutoutQuantizedLight();

    void tml$pushSubsetTextures(Map<String, ResourceLocation> textures);
    void tml$popSubsetTextures();
    ResourceLocation tml$getCurrentBoneTexture(String boneName);

    void tml$pushBone(String boneName);
    void tml$popBone();
    String tml$peekBone();
}
