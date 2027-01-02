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
import com.tacz.guns.entity.shooter.LivingEntityReload;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(value = LivingEntityReload.class, remap = false)
public abstract class ScorpionServerReloadMixin {
    @WrapOperation(method="lambda$reload$0", at=@At(value="INVOKE",
            target="Lcom/tacz/guns/entity/shooter/LivingEntityShoot;getShootCoolDown()J"), require=0)
    private long tml$automaticSideCooldown(com.tacz.guns.entity.shooter.LivingEntityShoot shoot, Operation<Long> original) {
        long value = original.call(shoot);
        return ScorpionServer.automaticReloadCooldown(shooter, data, value);
    }
    @Shadow @Final private LivingEntity shooter;
    @Shadow @Final private ShooterDataHolder data;
    @Inject(method = "reload", at = @At("HEAD"), cancellable = true, require = 0)
    private void tml$tokenRequired(CallbackInfo ci) {
        boolean scorpion = ScorpionItems.isScorpion(shooter.getMainHandItem())
                || (data.currentGunItem != null && ScorpionItems.isScorpion(data.currentGunItem.get()));
        if (scorpion && !ScorpionServer.actionAllowed(shooter)) ci.cancel();
    }

    // Invocation-local Share values survive nested calls without sharing a ThreadLocal or mixin field.
    @WrapOperation(method="lambda$reload$0", at=@At(value="NEW", target="com/tacz/guns/api/event/common/GunReloadEvent"), require=0)
    private com.tacz.guns.api.event.common.GunReloadEvent tml$captureReloadOwner(LivingEntity entity, ItemStack stack, LogicalSide side,
            Operation<com.tacz.guns.api.event.common.GunReloadEvent> original,
            @Share("tml$publication") LocalRef<BooleanSupplier> lease,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry) {
        if(lease.get()==null) lease.set(ScorpionServer.holderPublicationLease(entity,stack));
        return original.call(entity,stack,side); // Freeze before constructor-side KubeJS callbacks too.
    }
    @WrapOperation(method="lambda$reload$0", at=@At(value="INVOKE", target="Lnet/neoforged/bus/api/IEventBus;post(Lnet/neoforged/bus/api/Event;)Lnet/neoforged/bus/api/Event;"), require=0)
    private Event tml$reloadEvent(IEventBus bus, Event event, Operation<Event> original,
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
    @WrapOperation(method="tickReloadState", at=@At(value="INVOKE", target="Lcom/tacz/guns/api/item/gun/AbstractGunItem;tickReload(Lcom/tacz/guns/entity/shooter/ShooterDataHolder;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/LivingEntity;)Lcom/tacz/guns/api/entity/ReloadState;"), require=0)
    private com.tacz.guns.api.entity.ReloadState tml$captureTickOwner(com.tacz.guns.api.item.gun.AbstractGunItem item,
            ShooterDataHolder holder, ItemStack stack, LivingEntity entity,
            Operation<com.tacz.guns.api.entity.ReloadState> original,
            @Share("tml$publication") LocalRef<BooleanSupplier> lease,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry) {
        if(lease.get()==null) lease.set(ScorpionServer.holderPublicationLease(entity,stack));
        var result=original.call(item,holder,stack,entity);
        return entry.get()!=null && entry.get().getAsBoolean() && lease.get()!=null && lease.get().getAsBoolean() ? result : new com.tacz.guns.api.entity.ReloadState();
    }
    @WrapOperation(method={"lambda$reload$0","tickReloadState"}, at=@At(value="FIELD", opcode=Opcodes.PUTFIELD,
            target="Lcom/tacz/guns/entity/shooter/ShooterDataHolder;reloadStateType:Lcom/tacz/guns/api/entity/ReloadState$StateType;"), require=0)
    private void tml$reloadStatePublication(ShooterDataHolder holder, com.tacz.guns.api.entity.ReloadState.StateType state,
            Operation<Void> original, @Share("tml$publication") LocalRef<BooleanSupplier> lease,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry) {
        if(entry.get()!=null && entry.get().getAsBoolean() && (lease.get()==null || lease.get().getAsBoolean())) original.call(holder,state);
    }
    @WrapOperation(method={"lambda$reload$0","tickReloadState"}, at=@At(value="FIELD", opcode=Opcodes.PUTFIELD,
            target="Lcom/tacz/guns/entity/shooter/ShooterDataHolder;reloadTimestamp:J"), require=0)
    private void tml$reloadTimePublication(ShooterDataHolder holder, long value,
            Operation<Void> original, @Share("tml$publication") LocalRef<BooleanSupplier> lease,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry) {
        if(entry.get()!=null && entry.get().getAsBoolean() && (lease.get()==null || lease.get().getAsBoolean())) original.call(holder,value);
    }

    @Inject(method="lambda$reload$0", at=@At("HEAD"), require=0)
    private void tml$reloadEntry(com.tacz.guns.api.item.gun.AbstractGunItem item, ItemStack stack,
            com.tacz.guns.resource.index.CommonGunIndex index, CallbackInfo ci,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry,
            @Share("tml$publication") LocalRef<BooleanSupplier> lease) {
        entry.set(ScorpionServer.holderInvocationLease(shooter,data));
        lease.set(ScorpionServer.holderPublicationLease(shooter,stack));
    }
    @Inject(method="tickReloadState", at=@At("HEAD"), require=0)
    private void tml$tickEntry(CallbackInfoReturnable<com.tacz.guns.api.entity.ReloadState> cir,
            @Share("tml$entry") LocalRef<BooleanSupplier> entry) {
        entry.set(ScorpionServer.holderInvocationLease(shooter,data));
    }
}
