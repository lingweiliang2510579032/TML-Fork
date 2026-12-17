package com.example.taczmeshloader.render;

import java.util.ArrayList;
import java.util.TreeSet;

/** Exact piecewise polynomial integral of capped, nonnegative linear rate curves. */
final class FxRateIntegral {
    private record Segment(double start, double end, double a, double b, double c, double total) {
        double area(double x) { return x * (a + x * (b / 2 + x * c / 3)); }
    }
    private final ArrayList<Segment> segments = new ArrayList<>();
    FxRateIntegral(double duration, double rate, float[][] rates, float[][] scales) {
        this(duration, rate, rates, scales, 128);
    }
    FxRateIntegral(double duration, double rate, float[][] rates, float[][] scales, double rateLimit) {
        if (!Double.isFinite(rateLimit) || rateLimit <= 0 || rateLimit > 4096)
            throw new IllegalArgumentException("Invalid emission rate limit");
        validate(rates); validate(scales);
        TreeSet<Double> knots = new TreeSet<>(); knots.add(0d); knots.add(duration);
        for (float[][] curve : new float[][][]{rates, scales}) if (curve != null)
            for (float[] point : curve) if (point[0] > 0 && point[0] < duration) knots.add((double)point[0]);
        Double[] times = knots.toArray(new Double[0]); double total = 0;
        for (int i = 1; i < times.length; i++) {
            double lo = times[i-1], hi = times[i], len = hi-lo;
            double r = value(rates, lo, rate), s = value(scales, lo, 1);
            double dr = (value(rates, hi, rate)-r)/len, ds = (value(scales, hi, 1)-s)/len;
            double a=r*s, b=r*ds+s*dr, c=dr*ds;
            TreeSet<Double> cuts = new TreeSet<>(); cuts.add(0d); cuts.add(len);
            roots(c,b,a-rateLimit,len,cuts);
            Double[] points=cuts.toArray(new Double[0]);
            for(int j=1;j<points.length;j++) {
                double x=points[j-1], y=points[j], mid=(x+y)/2;
                boolean capped=a+b*mid+c*mid*mid>=rateLimit;
                Segment seg=new Segment(lo+x,lo+y,capped?rateLimit:a+b*x+c*x*x,capped?0:b+2*c*x,capped?0:c,total);
                segments.add(seg); total+=seg.area(y-x);
            }
        }
    }
    static void validate(float[][] curve) {
        if(curve==null) return;
        if(curve.length==0 || curve.length>4096) throw new IllegalArgumentException("Invalid emission curve size");
        double previous=-1;
        for(float[] p:curve) {
            if(p==null || p.length!=2 || !Float.isFinite(p[0]) || !Float.isFinite(p[1]) || p[0]<0 || p[0]<=previous || p[1]<0)
                throw new IllegalArgumentException("Invalid emission curve point");
            previous=p[0];
        }
    }
    private static double value(float[][] curve,double t,double fallback) {
        if(curve==null) return Math.max(0,fallback);
        if(t<=curve[0][0]) return curve[0][1];
        if(t>=curve[curve.length-1][0]) return curve[curve.length-1][1];
        int lo=1,hi=curve.length-1;
        while(lo<hi) {int mid=(lo+hi)/2; if(curve[mid][0]<t) lo=mid+1; else hi=mid;}
        float[] a=curve[lo-1],b=curve[lo]; return a[1]+((double)b[1]-a[1])*((t-a[0])/((double)b[0]-a[0]));
    }
    private static void roots(double a,double b,double c,double len,TreeSet<Double> cuts) {
        if(a==0) { if(b!=0) add(-c/b,len,cuts); return; }
        double d=b*b-4*a*c;
        if(d<0) return;
        double q=-0.5*(b+Math.copySign(Math.sqrt(d),b));
        add(q/a,len,cuts); if(q!=0) add(c/q,len,cuts);
    }
    private static void add(double x,double len,TreeSet<Double> cuts) { if(x>0 && x<len && Double.isFinite(x)) cuts.add(x); }
    double cumulative(double t) {
        if(t<=0 || segments.isEmpty()) return 0;
        int lo=0,hi=segments.size()-1;
        while(lo<hi) {int mid=(lo+hi)/2; if(segments.get(mid).end<t) lo=mid+1; else hi=mid;}
        Segment s=segments.get(lo); return s.total+s.area(Math.max(0,Math.min(t,s.end)-s.start));
    }
    double birth(long n) {
        if(segments.isEmpty()) return Double.POSITIVE_INFINITY;
        int left=0,right=segments.size()-1;
        while(left<right) {int mid=(left+right)/2; Segment s=segments.get(mid);
            if(s.total+s.area(s.end-s.start)<n) left=mid+1; else right=mid;}
        Segment s=segments.get(left);
        if(s.total+s.area(s.end-s.start)<n) return Double.POSITIVE_INFINITY;
        double lo=0,hi=s.end-s.start;
        for(int i=0;i<56;i++) {double mid=(lo+hi)/2; if(s.total+s.area(mid)<n) lo=mid; else hi=mid;}
        return s.start+(lo+hi)/2;
    }
}
