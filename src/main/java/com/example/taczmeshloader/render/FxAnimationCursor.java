package com.example.taczmeshloader.render;

/** Notification cursor with actual runner end provenance; no per-frame allocations. */
public final class FxAnimationCursor {
    private Object runner;
    private float previous=-1f;
    private boolean changed,cancelled,naturalEnded,terminated;
    public boolean advance(Object current,float progress,float at) {
        changed=cancelled=naturalEnded=false;
        Object old=runner;
        boolean rewind=current==old && progress<previous;
        int oldReason=FxAnimationEndReason.reason(old);
        if(old!=null && (old!=current || rewind || oldReason!=FxAnimationEndReason.NONE) && !terminated) {
            cancelled=oldReason!=FxAnimationEndReason.NATURAL;
            naturalEnded=oldReason==FxAnimationEndReason.NATURAL;
            terminated=true;
        }
        if(current!=old || rewind) {
            changed=true;runner=current;previous=-1f;terminated=false;
        }
        if(current==null || !Float.isFinite(progress) || progress<0f) {
            changed=old!=null;runner=null;previous=-1f;terminated=false;return false;
        }
        int reason=FxAnimationEndReason.reason(current);
        if(reason!=FxAnimationEndReason.NONE) {
            if(!terminated) {
                cancelled|=reason==FxAnimationEndReason.CANCELLED;
                naturalEnded|=reason==FxAnimationEndReason.NATURAL;
                terminated=true;
            }
            previous=progress;return false;
        }
        if(terminated) { changed=true;previous=-1f;terminated=false; }
        boolean fire=Float.isFinite(at)&&at>=0f&&at>previous&&at<=progress;
        previous=progress;return fire;
    }
    public boolean changed(){return changed;}
    public boolean cancelled(){return cancelled;}
    public boolean naturalEnded(){return naturalEnded;}
}
