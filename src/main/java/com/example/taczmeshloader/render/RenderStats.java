package com.example.taczmeshloader.render;

import com.example.taczmeshloader.config.TmlClientConfig;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 【計測用】メッシュがどの方法で、どれだけ描かれているかを数えて、5 秒ごとに latest.log へ書き出す。
 * 設定ファイルの debugStats が true のときだけ動く。毎フレーム {@link #onFrame()} を呼ぶこと
 * （ShaderStateTracker の毎フレーム処理から呼んでいる）。
 *
 * <p>配列の [0] は通常の描画、[1] はシェーダーの影の描画（太陽から見た 2 回目の描画）。</p>
 */
public final class RenderStats {

    private static final Logger LOGGER = LogManager.getLogger("TacZMeshLoader");

    /** AR に保存したメッシュで描いた回数（軽い） */
    public static final long[] arMeshDraws = new long[2];
    /** AR 用メッシュを新しく作った回数（ふつうは最初だけ。増え続けるなら毎回作り直している） */
    public static final long[] arMeshBuilds = new long[2];
    /** CPU で頂点を計算して送った頂点の数（重い） */
    public static final long[] cpuVertices = new long[2];
    /** VBO で描いた回数（軽い） */
    public static final long[] vboDraws = new long[2];

    private static long lastPrint = 0L;
    private static long frames = 0L;

    private RenderStats() {}

    /** 今が影の描画中なら 1、そうでなければ 0 */
    public static int pass() {
        try {
            return com.tacz.guns.compat.iris.IrisCompat.isRenderShadow() ? 1 : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 毎フレーム 1 回呼ぶ */
    public static void onFrame() {
        if (!TmlClientConfig.debugStats()) {
            lastPrint = 0L;
            return;
        }
        long now = System.currentTimeMillis();
        if (lastPrint == 0L) {
            lastPrint = now;
            reset();
            return;
        }
        frames++;
        if (now - lastPrint < 5000L) return;

        double sec = (now - lastPrint) / 1000.0;
        long f = Math.max(1L, frames);
        LOGGER.info("[TML Stats] FPS={} | 通常: ARメッシュ描画/フレーム={} ARメッシュ作成(5秒合計)={} CPU頂点/フレーム={} VBO描画/フレーム={}"
                        + " | 影: ARメッシュ描画/フレーム={} ARメッシュ作成(5秒合計)={} CPU頂点/フレーム={} VBO描画/フレーム={}",
                String.format("%.1f", frames / sec),
                arMeshDraws[0] / f, arMeshBuilds[0], cpuVertices[0] / f, vboDraws[0] / f,
                arMeshDraws[1] / f, arMeshBuilds[1], cpuVertices[1] / f, vboDraws[1] / f);
        reset();
        lastPrint = now;
    }

    private static void reset() {
        frames = 0L;
        for (int i = 0; i < 2; i++) {
            arMeshDraws[i] = 0L;
            arMeshBuilds[i] = 0L;
            cpuVertices[i] = 0L;
            vboDraws[i] = 0L;
        }
    }
}
