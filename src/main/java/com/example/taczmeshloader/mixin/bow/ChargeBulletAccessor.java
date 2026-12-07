package com.example.taczmeshloader.mixin.bow;

import com.tacz.guns.entity.EntityKineticBullet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes TaCZ bullet physics/combat fields identical across TaCZ 1.1.8 and 1.2.0. */
@Mixin(value = EntityKineticBullet.class, remap = false)
public interface ChargeBulletAccessor {
    @Accessor("speed")
    void tml$setSpeed(float speed);

    @Accessor("gravity")
    void tml$setGravity(float gravity);

    @Accessor("pierce")
    int tml$getPierce();

    @Accessor("pierce")
    void tml$setPierce(int pierce);

    @Accessor("armorIgnore")
    void tml$setArmorIgnore(float armorIgnore);

    @Accessor("headShot")
    void tml$setHeadShot(float headShot);

    @Accessor("knockback")
    void tml$setKnockback(float knockback);

    @Accessor("explosion")
    void tml$setExplosion(boolean explosion);

    @Accessor("igniteEntity")
    void tml$setIgniteEntity(boolean igniteEntity);

    @Accessor("igniteBlock")
    void tml$setIgniteBlock(boolean igniteBlock);

    @Accessor("isTracerAmmo")
    void tml$setIsTracerAmmo(boolean isTracerAmmo);

    @Accessor("life")
    void tml$setLife(int life);
}
