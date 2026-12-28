package com.example.taczmeshloader.compat.ar;

import com.example.taczmeshloader.core.PolyMesh;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * Accelerated Rendering (AR) との統合ポイント（Forge 1.20.1 版からの移植）。
 *
 * <p>このクラス自身のメソッドには AR 固有の型を一切登場させず、AR のクラスを実際に参照する処理は
 * すべて {@link ARCompatImpl} に分離する。AR が入っていない環境では ARCompatImpl
 * （ひいては AR 自体のクラス）が一切読み込まれないため、クラッシュしない。</p>
 *
 * <p>AR が入っているかどうかは、TacZ 本体の判定（{@code com.tacz.guns.compat.ar.ARCompat.LOADED}）を
 * そのまま使う（TacZ が起動時に判定済み。プラットフォームごとの判定方法の違いを気にしなくてよい）。</p>
 */
public final class ARCompat {

    private ARCompat() {
    }

    public static boolean isLoaded() {
        return com.tacz.guns.compat.ar.ARCompat.LOADED;
    }

    /** 指定した VertexConsumer が AR の加速対象のバッファかどうか。AR が無ければ常に false。 */
    public static boolean isAccelerated(VertexConsumer vertexConsumer) {
        return isLoaded() && ARCompatImpl.isAccelerated(vertexConsumer);
    }

    /** PolyMesh 用の AR 描画ハンドルを作る（中身は AR 固有の型なので Object で受け渡す）。AR が無ければ null。 */
    public static Object createRenderer(PolyMesh polyMesh) {
        return isLoaded() ? ARCompatImpl.createRenderer(polyMesh) : null;
    }

    /** AR 経由で描く。描けたら true（false のときは呼び出し側が通常描画で描く）。 */
    public static boolean render(Object rendererHandle, VertexConsumer consumer,
                                 Matrix4f transform, Matrix3f normal,
                                 int light, int overlay, int color) {
        if (!isLoaded() || rendererHandle == null) {
            return false;
        }
        return ARCompatImpl.render(rendererHandle, consumer, transform, normal, light, overlay, color);
    }

    /** AR 側に保存したメッシュを捨てる（シェーダー切り替え時・破棄時）。 */
    public static void invalidate(Object rendererHandle) {
        if (isLoaded() && rendererHandle != null) {
            ARCompatImpl.invalidate(rendererHandle);
        }
    }
}
