package com.example.taczmeshloader.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;
import java.io.InputStream;

/**
 * Raises TaCZ's universal pack converter per-file JSON limit from 16 MiB to 128 MiB so
 * high-polygon {@code poly_mesh} models convert cleanly without failing with {@code INVALID_DATA}.
 */
@Mixin(targets = "com.tacz.guns.resource.convert.UniversalPackConverter", remap = false)
public class UniversalPackConverterMixin {

    @Unique
    private static final int TML$MAX_CONVERT_BYTES = 128 * 1024 * 1024;

    @Inject(
            method = "readLimited(Ljava/io/InputStream;)[B",
            at = @At("HEAD"),
            cancellable = true,
            remap = false,
            require = 0
    )
    private static void tml$raiseJsonLimit(InputStream input, CallbackInfoReturnable<byte[]> cir) throws IOException {
        byte[] bytes = input.readNBytes(TML$MAX_CONVERT_BYTES + 1);
        if (bytes.length > TML$MAX_CONVERT_BYTES) {
            throw new IOException("Data file exceeds 128 MiB conversion limit");
        }
        cir.setReturnValue(bytes);
    }
}
