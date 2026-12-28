package com.example.taczmeshloader.client;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import javax.annotation.Nullable;

/**
 * Client-only duck interface exposing {@code GunDisplayInstance.displayId}.
 */
@OnlyIn(Dist.CLIENT)
public interface GunDisplayIdAccess {
    @Nullable
    ResourceLocation taczmeshloader$displayId();
}
