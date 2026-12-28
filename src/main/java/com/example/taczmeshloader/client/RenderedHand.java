package com.example.taczmeshloader.client;

import com.github.mcmodderanchor.simplebedrockmodel.v1.client.handler.FirstPersonRenderHandler;
import net.minecraft.world.item.ItemStack;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Uses the same item as the first-person renderer, including its outgoing put-away animation. */
public final class RenderedHand {
    private static final MethodHandle KEEPING_GET_RENDERER;
    private static final MethodHandle KEEPING_GET_CURRENT_ITEM;
    private static final MethodHandle SBM_SHOULD_LOCK_VANILLA;

    static {
        MethodHandle getRenderer = null;
        MethodHandle getCurrentItem = null;
        MethodHandle shouldLockVanilla = null;
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        try {
            Class<?> keepingType = Class.forName("com.tacz.guns.api.client.other.KeepingItemRenderer");
            getRenderer = lookup.findStatic(keepingType, "getRenderer", MethodType.methodType(keepingType));
            getCurrentItem = lookup.findVirtual(keepingType, "getCurrentItem", MethodType.methodType(ItemStack.class));
        } catch (Throwable ignored) {
            // TaCZ 1.2.0+ delegates all first-person guns to SBM FirstPersonRenderHandler.
        }
        try {
            Class<?> handlerType = Class.forName(
                    "com.github.mcmodderanchor.simplebedrockmodel.v1.client.handler.FirstPersonRenderHandler");
            shouldLockVanilla = lookup.findStatic(handlerType, "shouldLockVanilla", MethodType.methodType(boolean.class));
        } catch (Throwable ignored) {
            // Older environments without SBM FirstPersonRenderHandler fall back to main-hand diff.
        }
        KEEPING_GET_RENDERER = getRenderer;
        KEEPING_GET_CURRENT_ITEM = getCurrentItem;
        SBM_SHOULD_LOCK_VANILLA = shouldLockVanilla;
    }

    private RenderedHand() {}

    public static ItemStack stack() {
        try {
            var animation = FirstPersonRenderHandler.getActiveAnimationInstance();
            if (animation != null) {
                ItemStack current = animation.currentItem();
                if (current != null && !current.isEmpty()) return current;
            }
        } catch (Throwable ignored) {
        }
        if (KEEPING_GET_RENDERER != null && KEEPING_GET_CURRENT_ITEM != null) {
            try {
                Object renderer = KEEPING_GET_RENDERER.invoke();
                if (renderer != null) {
                    ItemStack current = (ItemStack) KEEPING_GET_CURRENT_ITEM.invoke(renderer);
                    return current == null ? ItemStack.EMPTY : current;
                }
            } catch (Throwable ignored) {
            }
        }
        return ItemStack.EMPTY;
    }

    public static boolean isSheathing() {
        if (SBM_SHOULD_LOCK_VANILLA != null) {
            try {
                return (boolean) SBM_SHOULD_LOCK_VANILLA.invokeExact();
            } catch (Throwable ignored) {
            }
        }
        return false;
    }
}
