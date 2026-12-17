package com.example.taczmeshloader.bow;

import javax.annotation.Nullable;

/** Duck interface applied to TaCZ {@code EntityKineticBullet} via {@code ChargeBulletMixin}. */
public interface ChargeArrowAccess {
    @Nullable
    ChargeArrowData tml$getChargeArrowData();

    void tml$setChargeArrowData(@Nullable ChargeArrowData data);
}
