package com.example.taczmeshloader.nzmrender;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import java.util.function.Supplier;

/** An invocation-owned holder and lazy snapshots of the actual model's item frames. */
public final class NativeHeldItemScope implements AutoCloseable {
    private static final ThreadLocal<NativeHeldItemScope> ACTIVE = new ThreadLocal<>();
    private static final long[] COUNTS = new long[5];
    private final NativeHeldItemScope previous;
    private final Player player;
    private final PoseStack stack;
    private final ItemStack item;
    private final ItemDisplayContext context;
    private final Supplier<Matrix4f[]> capture;
    private Matrix4f[] hands;
    private boolean sampled, rendered, closed;

    public NativeHeldItemScope(Player player, PoseStack stack, ItemStack item,
                               ItemDisplayContext context, Supplier<Matrix4f[]> capture) {
        this.previous=ACTIVE.get(); this.player=player; this.stack=stack; this.item=item;
        this.context=context; this.capture=capture;
        ACTIVE.set(this); COUNTS[0]++;
    }
    static NativeHeldItemScope current(PoseStack stack, ItemStack item, ItemDisplayContext context) {
        NativeHeldItemScope scope=ACTIVE.get();
        if(scope==null || scope.closed || scope.stack!=stack || scope.item!=item || scope.context!=context) return null;
        COUNTS[1]++; return scope;
    }
    Player player() { return player; }
    boolean claimRender() {
        if(rendered) return false;
        rendered=true;
        return true;
    }
    Matrix4f[] hands() {
        if(!sampled) { sampled=true; hands=capture.get(); COUNTS[hands==null?3:2]++; }
        return hands;
    }
    public static long[] diagnostics() { return COUNTS.clone(); }
    @Override public void close() {
        if(closed || ACTIVE.get()!=this) throw new IllegalStateException("Held-item scopes closed out of order");
        closed=true;
        if(previous==null) ACTIVE.remove(); else ACTIVE.set(previous);
        COUNTS[4]++;
    }
}
