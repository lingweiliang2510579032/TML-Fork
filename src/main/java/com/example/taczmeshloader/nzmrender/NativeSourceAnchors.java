package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.nzmfx.NzmScorpionFx;
import com.example.taczmeshloader.scorpion.ScorpionState;
import org.joml.Matrix4f;

/** Rebound after the final pose; exactly one ActorX-to-UE reflection is supplied to FX. */
final class NativeSourceAnchors implements NzmScorpionFx.AnchorProvider {
    private final Matrix4f base = new Matrix4f();
    private final Matrix4f leftPlaced = new Matrix4f(), rightPlaced = new Matrix4f();
    private boolean placed;
    private NativeSkeletalMesh carrier, left, right;/*107:SHADOW_ADAPTER:Fields:BEGIN*/
    private NativeShadowPose shadowLeft, shadowRight;/*107:SHADOW_ADAPTER:Fields:END*/
    private String leftSocket, rightSocket, leftMuzzle, rightMuzzle;
    private NativeInspectionCharacters inspection;
    private String inspectionAction;
    private float inspectSeconds;

    void setCarrierContext(Matrix4f base, NativeSkeletalMesh carrier,
                           NativeInspectionCharacters inspection, String inspectionAction, float inspectSeconds) {
        if (base != null) this.base.set(base);
        this.carrier = carrier;
        this.inspection = inspection;
        this.inspectionAction = inspectionAction;
        this.inspectSeconds = inspectSeconds;
    }

    void bind(Matrix4f base, NativeSkeletalMesh carrier, NativeSkeletalMesh left, NativeSkeletalMesh right,
              String leftSocket, String rightSocket) {/*107:SHADOW_ADAPTER:ClearBindShort:BEGIN*/
        shadowLeft = null; shadowRight = null;/*107:SHADOW_ADAPTER:ClearBindShort:END*/
        bind(base, carrier, left, right, leftSocket, rightSocket, null, null);
    }

    void bind(Matrix4f base, NativeSkeletalMesh carrier, NativeSkeletalMesh left, NativeSkeletalMesh right,
              String leftSocket, String rightSocket, String leftMuzzle, String rightMuzzle) {/*107:SHADOW_ADAPTER:ClearBindFull:BEGIN*/
        shadowLeft = null; shadowRight = null;/*107:SHADOW_ADAPTER:ClearBindFull:END*/
        this.leftMuzzle = leftMuzzle; this.rightMuzzle = rightMuzzle;
        this.base.set(base);
        placed = false;
        this.carrier = carrier;
        this.left = left;
        this.right = right;
        this.leftSocket = leftSocket;
        this.rightSocket = rightSocket;
        this.inspection = null;
        this.inspectionAction = null;
    }

    void bindPlaced(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh left, NativeSkeletalMesh right,
              String leftSocket, String rightSocket) {/*107:SHADOW_ADAPTER:ClearPlacedShort:BEGIN*/
        shadowLeft = null; shadowRight = null;/*107:SHADOW_ADAPTER:ClearPlacedShort:END*/
        bindPlaced(leftBase, rightBase, left, right, leftSocket, rightSocket, null, null);
    }

    void bindPlaced(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh left, NativeSkeletalMesh right,
              String leftSocket, String rightSocket, String leftMuzzle, String rightMuzzle) {/*107:SHADOW_ADAPTER:ClearPlacedFull:BEGIN*/
        shadowLeft = null; shadowRight = null;/*107:SHADOW_ADAPTER:ClearPlacedFull:END*/
        this.leftMuzzle = leftMuzzle; this.rightMuzzle = rightMuzzle;
        leftPlaced.set(leftBase);
        rightPlaced.set(rightBase);
        this.left = left;
        this.right = right;
        this.leftSocket = leftSocket;
        this.rightSocket = rightSocket;
        this.inspection = null;
        this.inspectionAction = null;
        placed = true;
    }

    @Override
    public String muzzleSocket(ScorpionState.Side side) {
        return side == null ? null : side == ScorpionState.Side.LEFT ? leftMuzzle : rightMuzzle;
    }

    @Override
    public float sourceUnitScale(ScorpionState.Side side) {
        Matrix4f transform=(placed && side!=null)?(side==ScorpionState.Side.LEFT?leftPlaced:rightPlaced):base;
        org.joml.Vector3f scale=transform.getScale(new org.joml.Vector3f());
        float maximum=Math.max(scale.x,Math.max(scale.y,scale.z));
        float minimum=Math.min(scale.x,Math.min(scale.y,scale.z));
        float xy=transform.m00()*transform.m10()+transform.m01()*transform.m11()+transform.m02()*transform.m12();
        float xz=transform.m00()*transform.m20()+transform.m01()*transform.m21()+transform.m02()*transform.m22();
        float yz=transform.m10()*transform.m20()+transform.m11()*transform.m21()+transform.m12()*transform.m22();
        float shear=Math.max(Math.abs(xy),Math.max(Math.abs(xz),Math.abs(yz)));
        return Float.isFinite(maximum)&&minimum>0&&maximum-minimum<=maximum*1e-4f&&shear<=maximum*maximum*1e-4f?maximum:Float.NaN;
    }

    @Override
    public boolean sourceToView(ScorpionState.Side side, String socket, Matrix4f out) {
        if (socket == null) return false;
        if (socket.startsWith("char:")) {
            if (inspection == null || inspectionAction == null || carrier == null) return false;
            String rest = socket.substring(5);
            int colon = rest.indexOf(':');
            if (colon <= 0 || colon + 1 >= rest.length()) return false;
            return inspection.boneToView(inspectionAction, inspectSeconds, carrier, base,
                    rest.substring(0, colon), rest.substring(colon + 1), out);
        }
        if (side == null && carrier != null && carrier.hasBone(socket)) {
            out.set(base).mul(carrier.boneWorld(socket)).scale(1, -1, 1);
            return true;
        }
        if (placed) {
            if (socket.equals(leftSocket) || socket.equals(rightSocket)) {
                out.set(socket.equals(leftSocket) ? leftPlaced : rightPlaced).scale(1, -1, 1);
                return true;
            }
            if (side == null) return false;
/*107:SHADOW_ADAPTER:ReadPlaced:BEGIN*/            NativeShadowPose shadowWeapon = side == ScorpionState.Side.LEFT ? shadowLeft : shadowRight;
            if (shadowWeapon != null) {
                if (!shadowWeapon.hasBone(socket)) return false;
                out.set(side == ScorpionState.Side.LEFT ? leftPlaced : rightPlaced)
                        .mul(shadowWeapon.boneWorld(socket)).scale(1, -1, 1);
                return true;
            }
/*107:SHADOW_ADAPTER:ReadPlaced:END*/            NativeSkeletalMesh weapon = side == ScorpionState.Side.LEFT ? left : right;
            if (weapon == null || !weapon.hasBone(socket)) return false;
            out.set(side == ScorpionState.Side.LEFT ? leftPlaced : rightPlaced)
                    .mul(weapon.boneWorld(socket)).scale(1, -1, 1);
            return true;
        }
        if (carrier == null || socket == null) return false;
        if (socket.equals(leftSocket) || socket.equals(rightSocket)) {
            if (!carrier.hasBone(socket)) return false;
            out.set(base).mul(carrier.boneWorld(socket)).scale(1, -1, 1);
            return true;
        }
        if (side == null) return false;
        boolean isLeft = side == ScorpionState.Side.LEFT;
        NativeSkeletalMesh weapon = isLeft ? left : right;
        String attachment = isLeft ? leftSocket : rightSocket;
        if (weapon == null || !weapon.hasBone(socket) || !carrier.hasBone(attachment)) return false;
        out.set(base).mul(carrier.boneWorld(attachment)).mul(weapon.boneWorld(socket)).scale(1, -1, 1);
        return true;
    }
/*107:SHADOW_ADAPTER:ShadowPlacedShort:BEGIN*/
    void bindPlaced(Matrix4f leftBase, Matrix4f rightBase, NativeShadowPose left, NativeShadowPose right,
              String leftSocket, String rightSocket) {
        bindPlaced(leftBase, rightBase, left, right, leftSocket, rightSocket, null, null);
    }
/*107:SHADOW_ADAPTER:ShadowPlacedShort:END*//*107:SHADOW_ADAPTER:ShadowPlacedFull:BEGIN*/
    void bindPlaced(Matrix4f leftBase, Matrix4f rightBase, NativeShadowPose left, NativeShadowPose right,
              String leftSocket, String rightSocket, String leftMuzzle, String rightMuzzle) {
        this.leftMuzzle = leftMuzzle; this.rightMuzzle = rightMuzzle;
        leftPlaced.set(leftBase);
        rightPlaced.set(rightBase);
        this.left = null; this.shadowLeft = left;
        this.right = null; this.shadowRight = right;
        this.leftSocket = leftSocket;
        this.rightSocket = rightSocket;
        placed = true;
    }
/*107:SHADOW_ADAPTER:ShadowPlacedFull:END*/}
