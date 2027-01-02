package com.example.taczmeshloader.util;

import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;

/** Common-safe helper for matching string and numeric NBT tags uniformly in {@code nbt_match} rules. */
public final class NbtMatchUtil {
    private NbtMatchUtil() {}

    public static String readMatchString(@Nullable CompoundTag tag, @Nullable String key) {
        if (tag == null || key == null || key.isEmpty() || !tag.contains(key)) {
            return "";
        }
        Tag raw = tag.get(key);
        if (raw == null) return "";
        if (raw instanceof StringTag s) {
            return s.getAsString();
        }
        if (raw instanceof ByteTag b) {
            return Byte.toString(b.getAsByte());
        }
        if (raw instanceof FloatTag || raw instanceof DoubleTag) {
            double d = ((NumericTag) raw).getAsDouble();
            if (Double.isFinite(d) && d == Math.rint(d) && Math.abs(d) <= Long.MAX_VALUE) {
                return Long.toString((long) d);
            }
            return Double.toString(d);
        }
        if (raw instanceof NumericTag n) {
            return Long.toString(n.getAsLong());
        }
        return raw.getAsString();
    }
}
