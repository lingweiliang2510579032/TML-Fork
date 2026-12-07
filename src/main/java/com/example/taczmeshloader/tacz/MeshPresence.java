package com.example.taczmeshloader.tacz;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.model.BedrockAttachmentModel;
import com.tacz.guns.client.model.BedrockGunModel;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.client.resource.index.ClientAttachmentIndex;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.apache.commons.lang3.tuple.Pair;

import java.util.Optional;

@OnlyIn(Dist.CLIENT)
public final class MeshPresence {

    private MeshPresence() {}

    public static boolean gunUsesMesh(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return false;

        Optional<GunDisplayInstance> display = TimelessAPI.getGunDisplay(stack);
        if (display.isPresent()) {
            GunDisplayInstance instance = display.get();
            if (isMeshGun(instance.getGunModel())) return true;
            Pair<BedrockGunModel, ResourceLocation> lod = instance.getLodModel();
            if (lod != null && isMeshGun(lod.getLeft())) return true;
        }

        for (AttachmentType type : AttachmentType.values()) {
            if (type == AttachmentType.NONE) continue;
            ItemStack attachment = gun.getAttachment(stack, type);
            if (attachment.isEmpty()) {
                attachment = gun.getBuiltinAttachment(stack, type);
            }
            if (attachment.isEmpty()) continue;
            IAttachment iAttachment = IAttachment.getIAttachmentOrNull(attachment);
            if (iAttachment == null) continue;
            Optional<ClientAttachmentIndex> index = TimelessAPI.getClientAttachmentIndex(iAttachment.getAttachmentId(attachment));
            if (index.isPresent()) {
                if (isMeshAttachment(index.get().getAttachmentModel())) return true;
                Pair<BedrockAttachmentModel, ResourceLocation> lod = index.get().getLodModel();
                if (lod != null && isMeshAttachment(lod.getLeft())) return true;
            }
        }
        return false;
    }

    private static boolean isMeshGun(BedrockGunModel model) {
        return (model instanceof TaczPolyMeshGunModel mesh && mesh.hasPolyMesh())
                || (model instanceof com.example.taczmeshloader.rig.RigGunModel rig && rig.hasRig())
                || (model instanceof com.example.taczmeshloader.nzmrender.NativeGunModel);
    }

    private static boolean isMeshAttachment(BedrockAttachmentModel model) {
        return model instanceof TaczPolyMeshAttachmentModel mesh && mesh.hasPolyMesh();
    }
}
