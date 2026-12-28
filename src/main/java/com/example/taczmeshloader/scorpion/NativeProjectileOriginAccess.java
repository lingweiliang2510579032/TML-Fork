package com.example.taczmeshloader.scorpion;

/** Immutable birth metadata retained by the projectile mixin; callers never reparse NBT per frame. */
public interface NativeProjectileOriginAccess {
    NativeProjectileOrigin tml$getProjectileOrigin();
    void tml$setProjectileOrigin(NativeProjectileOrigin origin);
}
