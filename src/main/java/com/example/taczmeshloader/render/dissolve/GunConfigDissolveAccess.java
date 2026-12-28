package com.example.taczmeshloader.render.dissolve;

/** Attaches parsed {@link MeshDissolveConfig} data onto a {@code GunConfig} instance. */
public interface GunConfigDissolveAccess {
    void tml$setDissolveConfig(MeshDissolveConfig config);
    MeshDissolveConfig tml$getDissolveConfig();
}
