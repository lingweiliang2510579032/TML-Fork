package com.example.taczmeshloader.mixin.scorpion;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import java.util.function.BooleanSupplier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.LogicalSide;
import org.objectweb.asm.Opcodes;
import com.example.taczmeshloader.scorpion.ScorpionItems;
import com.example.taczmeshloader.scorpion.ScorpionServer;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.entity.shooter.LivingEntityShoot;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(value = LivingEntityShoot.class, remap = false)
public abstract class ScorpionServerShootMixin {
    @WrapOperation(method="shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;JFZ)Lcom/tacz/guns/api/entity/ShootResult;", at=@At(value="FIELD", opcode=Opcodes.GETFIELD,
            target="Lcom/tacz/guns/entity/shooter/ShooterDataHolder;reloadStateType:Lcom/tacz/guns/api/entity/ReloadState$StateType;"), require=0)
    private com.tacz.guns.api.entity.ReloadState.StateType tml$independentReloadRead(ShooterDataHolder holder,
            Operation<com.tacz.guns.api.entity.ReloadState.StateType> original) {
        var value = original.call(holder);
        return holder == data && com.example.taczmeshloader.scorpion.ScorpionScope.independentFireDuringReload(shooter)
                ? com.tacz.guns.api.entity.ReloadState.StateType.NOT_RELOADING : value;
    }
    @Shadow @Final private LivingEntity shooter;
    @Shadow @Final private ShooterDataHolder data;
    @Inject(method = "shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;JFZ)Lcom/tacz/guns/api/entity/ShootResult;", at = @At("HEAD"), cancellable = true, require = 0)
    private void tml$sideRequired(CallbackInfoReturnable<ShootResult> cir,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry) {
        entry.set(ScorpionServer.holderInvocationLease(shooter,data));
        boolean scorpion = ScorpionItems.isScorpion(shooter.getMainHandItem())
                || (data.currentGunItem != null && ScorpionItems.isScorpion(data.currentGunItem.get()));
        if (scorpion && !ScorpionServer.fireAllowed(shooter)) cir.setReturnValue(ShootResult.UNKNOWN_FAIL);
    }

    @WrapOperation(method="shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;JFZ)Lcom/tacz/guns/api/entity/ShootResult;", at=@At(value="NEW", target="com/tacz/guns/api/event/common/GunShootEvent"), require=0)
    private com.tacz.guns.api.event.common.GunShootEvent tml$captureShootOwner(LivingEntity entity, ItemStack stack, LogicalSide side,
            Operation<com.tacz.guns.api.event.common.GunShootEvent> original,
            @Share("tml$publication") LocalRef<BooleanSupplier> lease,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry) {
        if(lease.get()==null) lease.set(ScorpionServer.holderPublicationLease(entity,stack));
        return original.call(entity,stack,side);
    }
    @WrapOperation(method="shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;JFZ)Lcom/tacz/guns/api/entity/ShootResult;", at=@At(value="INVOKE", target="Lnet/neoforged/bus/api/IEventBus;post(Lnet/neoforged/bus/api/Event;)Lnet/neoforged/bus/api/Event;"), require=0)
    private Event tml$shootEvent(IEventBus bus, Event event, Operation<Event> original,
            @Share("tml$publication") LocalRef<BooleanSupplier> lease,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry) {
        Event posted = original.call(bus, event);
        boolean denied = entry.get() == null || !entry.get().getAsBoolean()
                || lease.get() == null || !lease.get().getAsBoolean();
        if (denied && posted instanceof ICancellableEvent cancellable) {
            cancellable.setCanceled(true);
        }
        return posted;
    }
    @WrapOperation(method="shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;JFZ)Lcom/tacz/guns/api/entity/ShootResult;", at={
            @At(value="FIELD", opcode=Opcodes.PUTFIELD,target="Lcom/tacz/guns/entity/shooter/ShooterDataHolder;lastShootTimestamp:J"),
            @At(value="FIELD", opcode=Opcodes.PUTFIELD,target="Lcom/tacz/guns/entity/shooter/ShooterDataHolder;heatTimestamp:J"),
            @At(value="FIELD", opcode=Opcodes.PUTFIELD,target="Lcom/tacz/guns/entity/shooter/ShooterDataHolder;shootTimestamp:J")}, require=0)
    private void tml$shootTimePublication(ShooterDataHolder holder, long value,
            Operation<Void> original, @Share("tml$publication") LocalRef<BooleanSupplier> lease,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry) {
        if(entry.get()!=null && entry.get().getAsBoolean() && lease.get()!=null && lease.get().getAsBoolean()) original.call(holder,value);
    }
    @WrapOperation(method="shoot(Ljava/util/function/Supplier;Ljava/util/function/Supplier;JFZ)Lcom/tacz/guns/api/entity/ShootResult;", at=@At(value="FIELD", opcode=Opcodes.PUTFIELD,
            target="Lcom/tacz/guns/entity/shooter/ShooterDataHolder;chargeProgress:F"), require=0)
    private void tml$shootChargePublication(ShooterDataHolder holder, float value,
            Operation<Void> original, @Share("tml$publication") LocalRef<BooleanSupplier> lease,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry) {
        if(entry.get()!=null && entry.get().getAsBoolean() && lease.get()!=null && lease.get().getAsBoolean()) original.call(holder,value);
    }
}
