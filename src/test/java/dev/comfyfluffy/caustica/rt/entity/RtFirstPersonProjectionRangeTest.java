package dev.comfyfluffy.caustica.rt.entity;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class RtFirstPersonProjectionRangeTest {
    private static Matrix4f reversed(float near,float far,float aspect,float sign){
        return new Matrix4f().zero().m00(1.4f/aspect).m11(sign*1.4f).m22(near/(far-near)).m23(-1).m32(far*near/(far-near));
    }
    @Test void extendingWorldFarRangeKeepsHandTransformAffineAndPreservesHudScreenPose(){
        for(float sign:new float[]{-1,1}) {
            float aspect=16f/9;var base=reversed(.05f,512,aspect,sign);var world=reversed(.05f,20000,aspect,sign);
            var view=new Matrix4f().rotateY(.4f).rotateX(-.2f);
            var transform=RtFirstPersonProjection.captureTransform(world,base,view,80,aspect);
            assertEquals(0,transform.m03(),1e-6);assertEquals(0,transform.m13(),1e-6);assertEquals(0,transform.m23(),1e-6);assertEquals(1,transform.m33(),1e-6);
            float focal=1f/(float)Math.tan(Math.toRadians(80)*.5);
            var hud=new Matrix4f(base).m00(focal/aspect).m11(sign*focal);
            var actual=new Matrix4f(world).mul(view).mul(transform);var expected=new Matrix4f(hud).mul(view);
            for(float x:new float[]{-.2f,.2f})for(float y:new float[]{-.3f,.3f}) {
                var a=actual.transform(new Vector4f(x,y,-1.2f,1));var e=expected.transform(new Vector4f(x,y,-1.2f,1));
                assertEquals(e.x/e.w,a.x/a.w,1e-5);assertEquals(e.y/e.w,a.y/a.w,1e-5);
            }
        }
    }
}
