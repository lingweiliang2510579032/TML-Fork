package com.example.taczmeshloader.tacz;

/** Allocation-free selection shared by the attachment renderer and contract checks. */
final class ScopeMeshPassPolicy {
    private ScopeMeshPassPolicy() {}
    static boolean customPass(boolean firstPersonScope, boolean compositing, boolean polyOcular) {
        return firstPersonScope && compositing && polyOcular;
    }
    static boolean hideOcular(boolean custom, boolean firstPerson, boolean scope, boolean sight) {
        return !custom && firstPerson && (scope || sight);
    }
    static boolean hideRing(boolean custom, boolean firstPerson, boolean scope) {
        return !custom && firstPerson && scope;
    }
}
