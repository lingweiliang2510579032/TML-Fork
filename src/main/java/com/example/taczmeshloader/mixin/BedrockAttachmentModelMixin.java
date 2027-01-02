package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.render.ReticleDepthRenderTypes;
import com.example.taczmeshloader.tacz.TaczPolyMeshAttachmentModel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.tacz.guns.client.model.BedrockAttachmentModel;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value = BedrockAttachmentModel.class, remap = false)
public class BedrockAttachmentModelMixin {

    @Shadow
    protected List<List<BedrockPart>> divisionNodePaths;

    @Unique
    private boolean tml$isDivisionPath(List<BedrockPart> candidate) {
        if (candidate == null || candidate.isEmpty() || this.divisionNodePaths == null || this.divisionNodePaths.isEmpty()) {
            return false;
        }
        BedrockPart candLeaf = candidate.get(candidate.size() - 1);
        for (List<BedrockPart> divPath : this.divisionNodePaths) {
            if (divPath == candidate) {
                return true;
            }
            if (divPath != null && !divPath.isEmpty() && divPath.get(divPath.size() - 1) == candLeaf) {
                return true;
            }
        }
        return false;
    }

    @ModifyVariable(
            method = "renderTempPart(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;"
                    + "Lnet/minecraft/client/renderer/RenderType;IILjava/util/List;FLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"),
            argsOnly = true,
            require = 0
    )
    private RenderType tml$useShaderDepthReticleRenderType(RenderType original,
                                                           PoseStack poseStack,
                                                           ItemDisplayContext transformType,
                                                           RenderType renderTypeArg,
                                                           int light,
                                                           int overlay,
                                                           List<BedrockPart> path,
                                                           float alpha,
                                                           MultiBufferSource bufferSource) {
        if (transformType != null && transformType.firstPerson()
                && ReticleDepthRenderTypes.isUsingShaderPack()
                && tml$isDivisionPath(path)) {
            ResourceLocation tex = ReticleDepthRenderTypes.currentAttachmentTexture();
            if (tex != null) {
                return ReticleDepthRenderTypes.divisionRenderType(tex);
            }
        }
        return original;
    }

    @Inject(
            method = "renderDivisionOnly",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;disableDepthTest()V", shift = At.Shift.AFTER),
            require = 0
    )
    private void tml$enableAlwaysDepthForShaderDivision(CallbackInfo ci) {
        if (ReticleDepthRenderTypes.isUsingShaderPack()) {
            ReticleDepthRenderTypes.applyShaderDivisionDepthState();
        }
    }

    @Inject(method = "renderDivisionOnly", at = @At("RETURN"), require = 0)
    private void tml$restoreLequalAfterShaderDivision(CallbackInfo ci) {
        if (ReticleDepthRenderTypes.isUsingShaderPack()) {
            ReticleDepthRenderTypes.restorePostDivisionDepthState();
        }
    }

    /**
     * 【TacZ 1.2.0（公式 NeoForge 版）対応】TacZ 1.2.0 で renderTempPart に「不透明度 alpha」と
     * 「描画先バッファ」の引数が追加され、引数違いの版が 2 つになった（7 引数版は 8 引数版を呼ぶだけ）。
     * 旧引数のままでは Mixin の適用に失敗してクラッシュするため、実際の描画を行う
     * 8 引数版を引数の型まで明示して狙う（NeoForge は実行時も Minecraft の正式名なので明示できる）。
     * 描画先バッファは TacZ が使っているものをそのままメッシュ描画にも渡す。
     */
    @Inject(method = "renderTempPart(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/renderer/RenderType;IILjava/util/List;FLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"))
    private void meshyloader$renderOcularMesh(PoseStack poseStack, ItemDisplayContext transformType,
                                              RenderType renderType, int light, int overlay,
                                              List<BedrockPart> path, float alpha, MultiBufferSource bufferSource,
                                              CallbackInfo ci) {
        if ((Object) this instanceof TaczPolyMeshAttachmentModel polyModel) {
            polyModel.renderStencilPartMesh(poseStack, transformType, renderType, path, light, overlay, bufferSource);
        }
    }

    /**
     * 【TacZ 1.2.0 新スコープレンズ対応】TacZ がレンズの範囲を計算する処理（captureLensBounds）の
     * 先頭に割り込み、メッシュの接眼部の頂点も範囲の計算に加える。
     * 詳細は {@link TaczPolyMeshAttachmentModel#captureLensMeshBounds} を参照。
     *
     * <p>captureLensBounds は同名の別版が無いため名前だけで指定する（全ローダー共通）。
     * require = 0：TacZ の今後の更新でこの処理が無くなっても、クラッシュはさせない。</p>
     */
    @Inject(method = "captureLensBounds", at = @At("HEAD"), require = 0)
    private void meshyloader$captureLensMeshBounds(PoseStack poseStack, List<BedrockPart> path,
                                                   VertexConsumer bounds, CallbackInfo ci) {
        if ((Object) this instanceof TaczPolyMeshAttachmentModel polyModel) {
            polyModel.captureLensMeshBounds(poseStack, path, bounds);
        }
    }
}
