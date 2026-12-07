package com.example.taczmeshloader.client;

import com.mojang.blaze3d.platform.NativeImage;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Locale;

/** Decodes PNG via {@link NativeImage} and JPEG/STB formats directly via LWJGL {@link STBImage}. */
public final class TmlNativeImageIO {
    private TmlNativeImageIO() {}

    public static boolean hasImageExtension(String path) {
        if (path == null) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg");
    }

    public static NativeImage read(InputStream stream) throws IOException {
        byte[] data = stream.readAllBytes();
        if (isPng(data)) {
            return NativeImage.read(new ByteArrayInputStream(data));
        }
        return decodeWithStb(data);
    }

    private static boolean isPng(byte[] data) {
        return data.length >= 8
                && (data[0] & 0xFF) == 0x89
                && data[1] == 0x50
                && data[2] == 0x4E
                && data[3] == 0x47
                && data[4] == 0x0D
                && data[5] == 0x0A
                && data[6] == 0x1A
                && data[7] == 0x0A;
    }

    private static NativeImage decodeWithStb(byte[] data) throws IOException {
        if (data.length == 0) {
            throw new IOException("Empty image stream");
        }
        ByteBuffer input = MemoryUtil.memAlloc(data.length);
        ByteBuffer pixels = null;
        try {
            input.put(data).flip();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer wBuf = stack.mallocInt(1);
                IntBuffer hBuf = stack.mallocInt(1);
                IntBuffer cBuf = stack.mallocInt(1);
                pixels = STBImage.stbi_load_from_memory(input, wBuf, hBuf, cBuf, 4);
                if (pixels == null) {
                    throw new IOException("Could not decode image: " + STBImage.stbi_failure_reason());
                }
                int w = wBuf.get(0);
                int h = hBuf.get(0);
                NativeImage image = new NativeImage(NativeImage.Format.RGBA, w, h, false);
                for (int y = 0; y < h; y++) {
                    int rowBase = y * w * 4;
                    for (int x = 0; x < w; x++) {
                        int idx = rowBase + x * 4;
                        int r = pixels.get(idx) & 0xFF;
                        int g = pixels.get(idx + 1) & 0xFF;
                        int b = pixels.get(idx + 2) & 0xFF;
                        int a = pixels.get(idx + 3) & 0xFF;
                        image.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                    }
                }
                return image;
            }
        } finally {
            if (pixels != null) {
                STBImage.stbi_image_free(pixels);
            }
            MemoryUtil.memFree(input);
        }
    }
}
