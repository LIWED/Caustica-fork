package dev.comfyfluffy.caustica.rt;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtNativeSurfaceProbeLayoutTest {
    @Test void v1LayoutPreservesTheExistingPacket() {
        var p=RtNativeSurfaceProbe.layout(1252,754,626,377,false);
        assertEquals(1252L*754*4,p.nativeDepthOffset());
        assertEquals(1252L*754*8,p.guideDepthOffset());
        assertEquals(12272104,p.total());
        assertEquals(p.total(),p.baseBytes());assertTrue(p.regions().isEmpty());
    }
    @Test void v2RegionsStayInsideImagesAndUseAlignedNonoverlappingOffsets() {
        for(int[] sizes:new int[][]{{1252,754,626,377},{17,11,9,7},{1,1,1,1},{2560,1411,1280,706}}) {
            var p=RtNativeSurfaceProbe.layout(sizes[0],sizes[1],sizes[2],sizes[3],true);
            assertEquals(5,p.regions().size());long end=p.baseBytes();
            for(var r:p.regions()) {
                assertTrue(r.offset()>=end);assertEquals(0,r.offset()%8);
                boolean display=r.name().equals("denoised");
                assertTrue(r.x()>=0&&r.y()>=0&&r.width()>0&&r.height()>0);
                assertTrue(r.x()+r.width()<=sizes[display?0:2]);
                assertTrue(r.y()+r.height()<=sizes[display?1:3]);
                assertEquals(r.name().equals("motion")?2:4,r.components());
                end=r.offset()+r.bytes();
            }
            assertEquals(end,p.total());assertTrue(p.total()<64L*1024*1024);
        }
    }
    @Test void invalidDimensionsAndOverflowAreRejectedBeforeGpuWork() {
        assertThrows(IllegalArgumentException.class,()->RtNativeSurfaceProbe.layout(0,1,1,1,true));
        assertThrows(ArithmeticException.class,()->RtNativeSurfaceProbe.layout(Integer.MAX_VALUE,Integer.MAX_VALUE,1,1,true));
        assertTrue(RtNativeSurfaceProbe.layout(7680,4320,3840,2160,true).total()>64L*1024*1024);
    }
    @Test void alignmentPaddingIsZeroedWithoutChangingCapturedTexels() {
        var p=RtNativeSurfaceProbe.layout(1,1,1,1,true);
        byte[] bytes=new byte[Math.toIntExact(p.total())];java.util.Arrays.fill(bytes,(byte)7);
        RtNativeSurfaceProbe.clearPadding(bytes,p);
        for(int i=0;i<p.baseBytes();i++)assertEquals(7,bytes[i]);
        long end=p.baseBytes();
        for(var region:p.regions()) {
            for(int i=Math.toIntExact(end);i<region.offset();i++)assertEquals(0,bytes[i]);
            for(int i=Math.toIntExact(region.offset());i<region.offset()+region.bytes();i++)assertEquals(7,bytes[i]);
            end=region.offset()+region.bytes();
        }
    }
    @Test void v3AddsBoundedTypedOpaqueAndNativeColorRegions() {
        var p=RtNativeSurfaceProbe.layout(2560,1440,1280,720,3,true);
        assertEquals(10,p.regions().size());assertTrue(p.total()<64L*1024*1024);
        long end=p.baseBytes();
        for(var r:p.regions()) {
            assertEquals(0,r.offset()%8);assertTrue(r.offset()>=end);
            if(r.name().equals("opaqueDepth")){assertEquals("FLOAT32",r.format());assertEquals(1,r.components());}
            if(r.name().equals("nativeAlbedo")||r.name().equals("nativeColor")||r.name().equals("opaqueMetadata"))assertEquals("UNORM8",r.format());
            end=r.offset()+r.bytes();
        }
        assertEquals(end,p.total());
    }
    @Test void unsupportedNativeColorReadbackDoesNotCreateAnUnwrittenRegion() {
        var p=RtNativeSurfaceProbe.layout(1252,754,626,377,3,false);
        assertEquals(9,p.regions().size());assertFalse(p.regions().stream().anyMatch(r->r.name().equals("nativeColor")));
        assertThrows(IllegalArgumentException.class,()->RtNativeSurfaceProbe.layout(1,1,1,1,5,true));
    }
    @Test void v4CopiesOnlyTheBoundedSecondQueueRecordRegion() {
        var old=RtNativeSurfaceProbe.layout(2560,1411,1280,706,3,true);
        var p=RtNativeSurfaceProbe.layout(2560,1411,1280,706,4,true);
        assertEquals(12,p.regions().size());assertTrue(p.total()<64L*1024*1024);
        var r=p.regions().get(p.regions().size()-2);assertEquals("lightingContributions",r.name());assertEquals("UINT32",r.format());
        assertEquals(12,r.components());assertEquals(192L*128*48,r.bytes());assertEquals(old.total()+2*r.bytes(),p.total());
        assertEquals("lightingRayOrigins",p.regions().getLast().name());
        for(int y=0;y<r.height();y++) {
            long offset=((long)1280*706+(long)(r.y()+y)*1280+r.x())*48;
            assertTrue(offset>=1280L*706*48);assertTrue(offset+r.width()*48L<=1280L*706*96);
        }
    }
    @Test void lightingRequestRequiresTheExplicitVersionAndExactIdentifier() {
        assertTrue(RtNativeSurfaceProbe.lightingRequest("CAUSTICA_DH_SURFACE_V4 0123456789abcdef0123456789abcdef"));
        assertFalse(RtNativeSurfaceProbe.lightingRequest("CAUSTICA_DH_SURFACE_V3 0123456789abcdef0123456789abcdef"));
        assertFalse(RtNativeSurfaceProbe.lightingRequest("CAUSTICA_DH_SURFACE_V4 ../not-a-request"));
    }
}
