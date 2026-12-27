package dev.comfyfluffy.caustica.rt;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtLodBobbingProjectionTest {
    @Test void actualVanillaWalkingMustKeepTheDistantPathEnabled() throws Exception {
        for(float phase:new float[]{0,.125f,.5f,.875f,1.5f}) {
            Matrix4f p=VanillaBobbing.apply(new Matrix4f().perspective(1.2f,16f/9,512,.05f,true),phase,.1f);
            assertTrue(RtLodProjection.extend(p,10000),"actual vanilla grounded bob disabled distant shading at phase "+phase);
        }
    }
    @Test void stopWalkStopKeepsOwnershipAndProjectedScreenRays() throws Exception {
        int disabled=0;
        for(int frame=0;frame<100;frame++) {
            float amplitude=frame<10||frame>=90?0:frame<70?.1f:.1f*(90-frame)/20;
            Matrix4f p=VanillaBobbing.apply(new Matrix4f().perspective(1.2f,1.7f,512,.05f,true),frame*.07f,amplitude);
            Matrix4f old=new Matrix4f(p);
            if(!RtLodProjection.extend(p,20000)){disabled++;continue;}
            float[] a=old.get(new float[16]),b=p.get(new float[16]);
            for(int i=0;i<16;i++)if(i%4!=2)assertEquals(Float.floatToRawIntBits(a[i]),Float.floatToRawIntBits(b[i]),"screen ray changed");
            Matrix4f bob=VanillaBobbing.apply(new Matrix4f(),frame*.07f,amplitude).invert();
            for(float distance:new float[]{.05f,64,512,8192,19999}) {
                Vector4f point=bob.transform(new Vector4f(.1f*distance,-.15f*distance,-distance,1));
                var clip=p.transform(new Vector4f(point));
                assertTrue(clip.z/clip.w>=-1e-6&&clip.z/clip.w<=1.00001,"walked far surface clipped");
            }
        }
        assertEquals(0,disabled,"stop/walk transitions switch the native receiver off");
    }
    @Test void affineCameraEffectsRetainNearPlaneAndInfiniteReverseDepth() {
        java.util.Random random=new java.util.Random(20261108L);
        for(int i=0;i<200;i++) {
            Matrix4f effect=new Matrix4f().translate(random.nextFloat()*.2f-.1f,random.nextFloat()*.2f-.1f,random.nextFloat()*.2f-.1f)
                    .rotateXYZ(random.nextFloat()*.12f-.06f,random.nextFloat()*.12f-.06f,random.nextFloat()*.12f-.06f)
                    .scale(.92f+random.nextFloat()*.16f,1,1);
            Matrix4f base=new Matrix4f().perspective(.8f+random.nextFloat(),.6f+random.nextFloat()*2,512,.05f,true);
            if((i&1)!=0)base.m11(-base.m11());
            Matrix4f p=new Matrix4f(base).mul(effect);assertTrue(RtLodProjection.extend(p,20000));
            Matrix4f inverse=new Matrix4f(effect).invert();
            for(float distance:new float[]{.05f,128,8192,19999}) {
                var point=inverse.transform(new Vector4f(.1f*distance,-.1f*distance,-distance,1));
                var clip=p.transform(point);
                assertTrue(clip.z/clip.w>=-1e-6&&clip.z/clip.w<=1.00001);
            }
            Matrix4f infinite=new Matrix4f().zero().m00(1.3f).m11(1.3f).m23(-1).m32(.05f).mul(effect);
            Matrix4f old=new Matrix4f(infinite);assertTrue(RtLodProjection.extend(infinite,20000));assertEquals(old,infinite);
        }
    }
}
