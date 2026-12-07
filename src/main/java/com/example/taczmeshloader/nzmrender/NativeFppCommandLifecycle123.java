package com.example.taczmeshloader.nzmrender;

import com.google.gson.JsonObject;

/** Render-thread diagnostics only. No command, capture, mesh, owner or exception is retained. */
public final class NativeFppCommandLifecycle123 {
    private static long attempts, rejected, captured, submitted, drawStarted, drawReturned;
    private static long failures, enqueueFailures, presentFailures;
    private static long releasedDrawn, releasedCancelled, releasedFailed, releasedUnsubmitted;
    private static long releasedUnsubmittedFailed, outstanding, outstandingSubmitted;
    private static final long[] releaseReasons = new long[9];
    private NativeFppCommandLifecycle123() {}

    static void attempt() { attempts++; }
    static void rejected() { rejected++; }
    static void captured() { captured++; outstanding++; }
    static void submitted() { submitted++; outstandingSubmitted++; }
    static void drawStarted() { drawStarted++; }
    static void drawReturned() { drawReturned++; }
    static void failed() { failures++; }
    static void enqueueFailed() { enqueueFailures++; }
    static void presentFailed() { presentFailures++; }

    // Reasons: 1=capture close, 2=cancel (caller unspecified), 3=invalid context/viewport,
    // 4=present failure remainder, 5=enqueue failure, 6=command failure,
    // 7=draw returned, 8=draw returned but later command cleanup failed.
    static void released(boolean wasSubmitted, boolean wasDrawn, boolean wasFailed, int reason) {
        outstanding--;
        if (wasSubmitted) outstandingSubmitted--;
        if (!wasSubmitted) {
            releasedUnsubmitted++;
            if (wasFailed) releasedUnsubmittedFailed++;
        } else if (wasDrawn) releasedDrawn++;
        else if (wasFailed) releasedFailed++;
        else releasedCancelled++;
        releaseReasons[reason]++;
    }

    /** Lifetime counters, deliberately not reset by the legacy timed-window begin/finish. */
    public static JsonObject snapshot() {
        JsonObject out = new JsonObject();
        out.addProperty("schema", "fpp-command-lifecycle-123-v1");
        out.addProperty("scope", "render-thread-lifetime");
        out.addProperty("captureAttempts", attempts);
        out.addProperty("captureRejected", rejected);
        out.addProperty("captured", captured);
        out.addProperty("submitted", submitted);
        out.addProperty("drawStarted", drawStarted);
        out.addProperty("drawReturned", drawReturned);
        out.addProperty("commandFailures", failures);
        out.addProperty("enqueueFailureEvents", enqueueFailures);
        out.addProperty("presentFailureEvents", presentFailures);
        out.addProperty("releasedDrawn", releasedDrawn);
        out.addProperty("releasedCancelled", releasedCancelled);
        out.addProperty("releasedFailed", releasedFailed);
        out.addProperty("releasedUnsubmitted", releasedUnsubmitted);
        out.addProperty("releasedUnsubmittedFailed", releasedUnsubmittedFailed);
        out.addProperty("outstanding", outstanding);
        out.addProperty("outstandingSubmitted", outstandingSubmitted);
        out.addProperty("captureBalanced", attempts == rejected + captured);
        out.addProperty("ownershipBalanced", captured == releasedDrawn + releasedCancelled
                + releasedFailed + releasedUnsubmitted + outstanding);
        out.addProperty("submissionBalanced", submitted == releasedDrawn + releasedCancelled
                + releasedFailed + outstandingSubmitted);
        JsonObject reasons = new JsonObject();
        reasons.addProperty("unknown", releaseReasons[0]);
        reasons.addProperty("captureClosedWithoutEnqueue", releaseReasons[1]);
        reasons.addProperty("cancelCallerUnspecified", releaseReasons[2]);
        reasons.addProperty("invalidContextOrViewport", releaseReasons[3]);
        reasons.addProperty("presentFailureRemainder", releaseReasons[4]);
        reasons.addProperty("enqueueFailure", releaseReasons[5]);
        reasons.addProperty("commandFailure", releaseReasons[6]);
        reasons.addProperty("drawReturned", releaseReasons[7]);
        reasons.addProperty("drawReturnedThenFailure", releaseReasons[8]);
        out.add("releaseReasons", reasons);
        return out;
    }
}
