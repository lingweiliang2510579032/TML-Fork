package com.example.taczmeshloader.nzmfx;

import com.google.gson.JsonObject;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.object;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.str;

/**
 * Generalized UE4 Cascade camera-facing mesh orientation for all bCameraFacing == true mesh emitters
 * (Expression_01..10, Fire_01/Fire_02 muzzle flashes, Inspect_005_HD/Inspect_006 rings, etc.).
 */
final class ScorpionMeshFacingCandidate {
    private static final float EPS2 = 1e-8f;

    private ScorpionMeshFacingCandidate() {}

    static boolean isTarget(JsonObject data, JsonObject system, JsonObject emitter, JsonObject modules) {
        if (modules == null) return false;
        JsonObject mesh = object(modules, "ParticleModuleTypeDataMesh");
        return flag(mesh, "bCameraFacing");
    }

    static Matrix4f orient(Matrix4f frame, Vector3f position, Vector3f angles, Vector3f size, Quaternionf cameraRotation) {
        return orient(frame, position, angles, size, cameraRotation, 0f, "XAxisFacing_ZUp", true);
    }

    /**
     * View space: camera at origin, forward -Z; UE world +Z is MC world +Y.
     * Supports XAxisFacing* (default in UE4 when CameraFacingOption is null/empty), *YAxisFacing, and *ZAxisFacing,
     * both camera-direction and camera-position facing, arbitrary RollPitchYaw/MeshRotation angles, and sprite spin.
     */
    static Matrix4f orient(Matrix4f frame, Vector3f position, Vector3f angles, Vector3f size,
                           Quaternionf cameraRotation, float spriteSpinRad,
                           String facingOption, boolean faceCameraDirection) {
        if (!finite(frame) || !finite(position) || !finite(angles) || !finite(size) || !Float.isFinite(spriteSpinRad)
                || !Float.isFinite(cameraRotation.x) || !Float.isFinite(cameraRotation.y)
                || !Float.isFinite(cameraRotation.z) || !Float.isFinite(cameraRotation.w)) {
            return null;
        }
        if (frame.m03() != 0f || frame.m13() != 0f || frame.m23() != 0f || frame.m33() != 1f) return null;
        float q2 = cameraRotation.lengthSquared();
        if (!Float.isFinite(q2) || q2 <= EPS2) return null;

        Vector3f oldX = new Vector3f(frame.m00(), frame.m01(), frame.m02());
        Vector3f oldY = new Vector3f(frame.m10(), frame.m11(), frame.m12());
        Vector3f oldZ = new Vector3f(frame.m20(), frame.m21(), frame.m22());
        if (!unit(oldX) || !unit(oldY) || !unit(oldZ)) return null;
        float det = oldX.dot(new Vector3f(oldY).cross(oldZ));
        if (!Float.isFinite(det) || Math.abs(det) <= 1e-6f) return null;
        float parity = det < 0f ? -1f : 1f;
        oldZ.sub(new Vector3f(oldX).mul(oldX.dot(oldZ)));
        if (oldZ.lengthSquared() <= EPS2 || !unit(oldZ)) return null;
        oldY.set(oldZ).cross(oldX).mul(parity);

        Vector3f toCamera = new Vector3f(0f, 0f, 1f);
        if (!faceCameraDirection) {
            Vector3f dirToEye = new Vector3f(-position.x, -position.y, -position.z);
            if (dirToEye.lengthSquared() > EPS2 && unit(dirToEye)) {
                toCamera.set(dirToEye);
            }
        }

        String opt = facingOption == null ? "" : facingOption;
        boolean useWorldZUp = opt.contains("ZUp");
        Vector3f up = useWorldZUp
                ? new Vector3f(0f, 1f, 0f).rotate(new Quaternionf(cameraRotation).normalize().conjugate())
                : new Vector3f(0f, 1f, 0f);
        up.sub(new Vector3f(toCamera).mul(toCamera.dot(up)));
        if (up.lengthSquared() <= EPS2 || !unit(up)) {
            // Fallback orthogonal up when looking straight at world zenith/nadir
            up.set(Math.abs(toCamera.y) < 0.9f ? 0f : 1f, Math.abs(toCamera.y) < 0.9f ? 1f : 0f, 0f);
            up.sub(new Vector3f(toCamera).mul(toCamera.dot(up)));
            if (up.lengthSquared() <= EPS2 || !unit(up)) return null;
        }

        Matrix4f oldBasis = basis(oldX, oldY, oldZ);
        Matrix4f facingBasis;
        if (opt.contains("ZAxisFacing")) {
            Vector3f faceZ = toCamera;
            Vector3f faceY = up;
            Vector3f faceX = new Vector3f(faceY).cross(faceZ).mul(parity);
            if (!unit(faceX)) return null;
            facingBasis = basis(faceX, faceY, faceZ);
            if (spriteSpinRad != 0f) facingBasis.rotateZ(spriteSpinRad);
        } else if (opt.contains("YAxisFacing")) {
            Vector3f faceY = toCamera;
            Vector3f faceZ = up;
            Vector3f faceX = new Vector3f(faceY).cross(faceZ).mul(parity);
            if (!unit(faceX)) return null;
            facingBasis = basis(faceX, faceY, faceZ);
            if (spriteSpinRad != 0f) facingBasis.rotateY(spriteSpinRad);
        } else {
            // Default UE4 XAxisFacing*
            Vector3f faceX = toCamera;
            Vector3f faceZ = up;
            Vector3f faceY = new Vector3f(faceZ).cross(faceX).mul(parity);
            if (!unit(faceY)) return null;
            facingBasis = basis(faceX, faceY, faceZ);
            if (spriteSpinRad != 0f) facingBasis.rotateX(spriteSpinRad);
        }

        Matrix4f out = facingBasis.mul(oldBasis.transpose()).mul(frame)
                .rotateXYZ(angles.x, angles.y, angles.z).scale(size).setTranslation(position);
        return finite(out) ? out : null;
    }

    static boolean faceCameraDirection(JsonObject meshModule) {
        return meshModule != null && flag(meshModule, "bFaceCameraDirectionRatherThanPosition");
    }

    static String facingOption(JsonObject meshModule) {
        return meshModule == null ? "" : str(meshModule, "CameraFacingOption");
    }

    private static boolean flag(JsonObject p, String name) {
        return p != null && p.has(name) && !p.get(name).isJsonNull() && p.get(name).getAsBoolean();
    }

    private static boolean unit(Vector3f v) {
        float n2 = v.lengthSquared();
        if (!Float.isFinite(n2) || n2 <= 0f) return false;
        v.mul(1f / (float) Math.sqrt(n2));
        return finite(v);
    }

    private static Matrix4f basis(Vector3f x, Vector3f y, Vector3f z) {
        return new Matrix4f().m00(x.x).m01(x.y).m02(x.z)
                .m10(y.x).m11(y.y).m12(y.z).m20(z.x).m21(z.y).m22(z.z);
    }

    private static boolean finite(Vector3f v) {
        return Float.isFinite(v.x) && Float.isFinite(v.y) && Float.isFinite(v.z);
    }

    private static boolean finite(Matrix4f m) {
        return Float.isFinite(m.m00()) && Float.isFinite(m.m01()) && Float.isFinite(m.m02()) && Float.isFinite(m.m03())
                && Float.isFinite(m.m10()) && Float.isFinite(m.m11()) && Float.isFinite(m.m12()) && Float.isFinite(m.m13())
                && Float.isFinite(m.m20()) && Float.isFinite(m.m21()) && Float.isFinite(m.m22()) && Float.isFinite(m.m23())
                && Float.isFinite(m.m30()) && Float.isFinite(m.m31()) && Float.isFinite(m.m32()) && Float.isFinite(m.m33());
    }
}
