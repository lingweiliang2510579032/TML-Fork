package com.example.taczmeshloader.client;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

import java.util.Collection;
import java.util.Map;

/** Minimal no-op texture preloader stub; textures load on demand via TextureManager. */
public final class TmlAsyncTexturePreloader {
    private TmlAsyncTexturePreloader() {}

    public static void enqueue(ResourceManager rm, Collection<ResourceLocation> ids) {}

    public static void enqueuePriority(ResourceManager rm, Collection<ResourceLocation> ids) {}

    public static void enqueue(ResourceManager rm, Map<ResourceLocation, Boolean> ids) {}

    public static void enqueuePriority(ResourceManager rm, Map<ResourceLocation, Boolean> ids) {}

    public static void enqueue(ResourceManager rm, ResourceLocation id) {}
}
