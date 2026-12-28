package com.example.taczmeshloader.gunext;

import javax.annotation.Nullable;

/** Duck interface applied to TaCZ {@code EntityKineticBullet} via {@code GunExtBulletMixin}. */
public interface GunExtBulletAccess {
    @Nullable
    GunExtBulletData tml$getGunExtBulletData();

    void tml$setGunExtBulletData(@Nullable GunExtBulletData data);
}
