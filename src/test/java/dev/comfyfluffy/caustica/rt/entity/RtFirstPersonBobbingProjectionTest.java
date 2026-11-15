package dev.comfyfluffy.caustica.rt.entity;
import dev.comfyfluffy.caustica.rt.RtLodProjection;
import dev.comfyfluffy.caustica.rt.VanillaBobbing;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtFirstPersonBobbingProjectionTest {
    @Test void actualBobbingAndExtendedDepthKeepTheOriginalHudScreenPose() throws Exception {
        for(float phase:new float[]{0,.25f,.5f,.75f}) {
            float aspect=16f/9;
            Matrix4f base=VanillaBobbing.apply(new Matrix4f().perspective(1.2f,aspect,512,.05f,true),phase,.1f);
            Matrix4f world=new Matrix4f(base);assertTrue(RtLodProjection.extend(world,20000));
            Matrix4f view=new Matrix4f().rotateY(.4f).rotateX(-.2f);
            Matrix4f transform=RtFirstPersonProjection.captureTransform(world,base,view,80,aspect);
            float focal=1f/(float)Math.tan(Math.toRadians(80)*.5);
            Matrix4f expected=new Matrix4f(base).m00(focal/aspect).m11(focal).mul(view);
            Matrix4f actual=new Matrix4f(world).mul(view).mul(transform);
            for(float x:new float[]{-.3f,.3f})for(float y:new float[]{-.3f,.3f})for(float z:new float[]{-.4f,-1.2f,-3f}) {
                var a=actual.transform(new Vector4f(x,y,z,1));var e=expected.transform(new Vector4f(x,y,z,1));
                assertEquals(e.x/e.w,a.x/a.w,1e-5,"HUD X pose changed by bob depth remap");
                assertEquals(e.y/e.w,a.y/a.w,1e-5,"HUD Y pose changed by bob depth remap");
            }
        }
    }
}
