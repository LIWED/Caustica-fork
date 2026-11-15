package dev.comfyfluffy.caustica.rt;
import org.joml.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RtLodProjectionTest {
    @Test void extendsReverseDepthWithoutChangingScreenRays(){
        for(float near:new float[]{.01f,.05f,.5f})for(float aspect:new float[]{.6f,1.77f,3.2f}){
            Matrix4f original=new Matrix4f().perspective(1.2f,aspect,768,near,true);
            Matrix4f actual=new Matrix4f(original);assertTrue(RtLodProjection.extend(actual,10000));
            for(float distance:new float[]{near,100,768,4096,9999}){
                var a=original.transform(new Vector4f(.1f*distance,.2f*distance,-distance,1));
                var b=actual.transform(new Vector4f(.1f*distance,.2f*distance,-distance,1));
                assertEquals(a.x/a.w,b.x/b.w,1e-6);assertEquals(a.y/a.w,b.y/b.w,1e-6);
                assertTrue(b.z/b.w>=-1e-6&&b.z/b.w<=1.00001);
            }
        }
    }
    @Test void unsupportedMatricesRemainUntouched(){
        Matrix4f p=new Matrix4f();Matrix4f old=new Matrix4f(p);assertFalse(RtLodProjection.extend(p,10000));assertEquals(old,p);
        p=new Matrix4f().perspective(1,1,768,.05f,true).m02(.1f);old=new Matrix4f(p);assertFalse(RtLodProjection.extend(p,10000));assertEquals(old,p);
    }
    @Test void indexKindsNeverWrap(){
        for(int kind:new int[]{0,0x400000,0x800000,0xc00000}){
            assertEquals(kind|0x3fffff,dev.comfyfluffy.caustica.rt.accel.RtInstanceIndex.checked(kind,0x3fffff));
            assertThrows(IllegalArgumentException.class,()->dev.comfyfluffy.caustica.rt.accel.RtInstanceIndex.checked(kind,0x400000));
        }
    }
}
