package com.example.taczmeshloader.mixin.scorpion;

import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.resource.pojo.data.gun.ExtraDamage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.LinkedList;

/** Exposes TaCZ bullet distance-damage curve for data-driven per-mode overrides. */
@Mixin(value = EntityKineticBullet.class, remap = false)
public interface EntityKineticBulletAccessor {
    @Accessor("damageAmount")
    LinkedList<ExtraDamage.DistanceDamagePair> tml$getDamageAmount();

    @Accessor("damageAmount")
    void tml$setDamageAmount(LinkedList<ExtraDamage.DistanceDamagePair> pairs);

    @Accessor("distanceAmount")
    float tml$getDistanceAmount();

    @Accessor("distanceAmount")
    void tml$setDistanceAmount(float distance);
}
