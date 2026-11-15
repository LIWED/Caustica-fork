package dev.comfyfluffy.caustica.rt;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Depth-only remapping of reverse-Z cameras, including vanilla's affine view effects. */
public final class RtLodProjection {
    private RtLodProjection() {}
    /**
     * Keep the applied depth mapping stable while the native far corners remain inside it.
     * Reconstructing world-space corner lengths is slightly rotation-dependent in FP32. Feeding
     * those last-bit changes directly to the history gate resets RR/FG continuously on a turn.
     * Grow conservatively, with one extra 1024-block interval of headroom; do not shrink while
     * LOD is active. A disable/re-enable starts again from the caller's ordinary 10000 range.
     * The per-ray native distance still uses the exact current-frame bound.
     */
    public static float retainFar(float required, float previous) {
        if (!Float.isFinite(required) || required <= 1) return Float.NaN;
        if (Float.isFinite(previous) && previous >= required) return previous;
        double expanded = Math.ceil((double) required / 1024.0) * 1024.0 + 1024.0;
        return (float) Math.min(Float.MAX_VALUE, Math.max(10000.0, expanded));
    }
    private record Depth(double a,double b) {}
    private static Depth depth(Matrix4fc p) {
        if(!p.isFinite())return null;
        double wx=p.m03(),wy=p.m13(),wz=p.m23();
        double length=wx*wx+wy*wy+wz*wz;
        if(!(length>1e-12))return null;
        // For P * affineCameraEffect, Z = -a*W + b*(0,0,0,1), even after bob/hurt.
        double a=-(p.m02()*wx+p.m12()*wy+p.m22()*wz)/length;
        double b=p.m32()+a*p.m33();
        double tolerance=1e-6*Math.max(1.0,Math.abs(a)*Math.sqrt(length));
        if(a<0||!(b>0)||!Double.isFinite(a)||!Double.isFinite(b)
                ||Math.abs(p.m02()+a*wx)>tolerance||Math.abs(p.m12()+a*wy)>tolerance
                ||Math.abs(p.m22()+a*wz)>tolerance)return null;
        return new Depth(a,b);
    }
    private static void setDepth(Matrix4f p,double a,double b) {
        p.m02((float)(-a*p.m03())).m12((float)(-a*p.m13()))
                .m22((float)(-a*p.m23())).m32((float)(b-a*p.m33()));
    }
    public static boolean extend(Matrix4f p,float far){
        if(!Float.isFinite(far)||far<=1)return false;
        Depth d=depth(p);if(d==null)return false;
        double near=d.b/(1.0+d.a);
        if(!(near>0)||near>=far)return false;
        if(d.a==0||d.b/d.a>=far)return true;
        double a=near/(far-near);
        setDepth(p,a,near*(1.0+a));return true;
    }
}
