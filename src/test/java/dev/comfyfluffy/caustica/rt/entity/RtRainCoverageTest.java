package dev.comfyfluffy.caustica.rt.entity;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

final class RtRainCoverageTest {
    @Test
    void rainOccupiesAllCentralSkyQuadrantsAcrossWorldPositionsAndPhases() {
        int minimumQuadrant=100000;
        for(int[] origin:new int[][]{{0,0},{37,-19},{-53,71}}) {
            List<RtWeatherSnapshot.Column> columns=new ArrayList<>();
            for(int z=-8;z<=8;z++) for(int x=-8;x<=8;x++) columns.add(new RtWeatherSnapshot.Column(
                    origin[0]+x,origin[1]+z,52,76,0f,0f,0));
            for(float time:new float[]{0f,8f,24f}) for(double[] offset:new double[][]{{.5,.5},{.17,.32},{.98,.98},{.02,.83}}) {
                RtWeatherSnapshot.View view=new RtWeatherSnapshot.View(origin[0]+offset[0],64,origin[1]+offset[1]);
                List<RtWeatherSnapshot.Quad> quads=new RtWeatherSnapshot(columns,List.of(),1f,8,1L,time)
                        .mesh(origin[0],0,origin[1],view,view,time).quads();
                int[] quadrants=new int[4];
                for(RtWeatherSnapshot.Quad q:quads) {
                    double[] centre=centre(q);
                    double dx=centre[0]+origin[0]-view.x(),dy=centre[1]-view.y(),dz=centre[2]+origin[1]-view.z();
                    if(dy>1 && Math.abs(dx/dy)<.3 && Math.abs(dz/dy)<.3) quadrants[(dx>=0?1:0)|(dz>=0?2:0)]++;
                    assertFacesCamera(q,view.x()-origin[0],view.y(),view.z()-origin[1]);
                }
                for(int count:quadrants) {
                    minimumQuadrant=Math.min(minimumQuadrant,count);
                    assertTrue(count>=3,"The central sky needs a distributed 3D rain population, including near zenith");
                }
                assertTrue(quads.size()<=columns.size()*15,"Bound rain mesh cost to one ribbon per1.875vertical metres");
            }
        }
        System.out.println("36 sky/view/time cases: minimum rain population per central quadrant="+minimumQuadrant);
    }

    @Test
    void completeRainFootprintsStayAboveTheActualNeighbouringRoof() {
        List<RtWeatherSnapshot.Column> columns=RtWeatherCaptureTest.rainField(0,0,64,88);
        columns=new ArrayList<>(columns);
        columns.removeIf(c->c.x()==1 && c.z()==0);
        columns.add(new RtWeatherSnapshot.Column(1,0,72,88,0f,0f,0));
        for(float time:new float[]{0f,.4544f,2f,8f}) {
            RtWeatherSnapshot.View view=new RtWeatherSnapshot.View(.5,68,.5);
            List<RtWeatherSnapshot.Quad> quads=new RtWeatherSnapshot(columns,List.of(),1f,4,1L,time)
                    .mesh(0,0,0,view,view,time).quads();
            assertFalse(quads.isEmpty());
            for(RtWeatherSnapshot.Quad q:quads) for(RtWeatherSnapshot.Vertex v:q.vertices()) {
                int x=(int)Math.floor(v.x()),z=(int)Math.floor(v.z());
                assertTrue(v.y()>=(x==1 && z==0?72:64) && v.y()<=88);
            }
        }
    }

    @Test
    void windHasLocalVariationWhileKeepingADominantDirection() {
        RtWeatherSnapshot.View view=new RtWeatherSnapshot.View(.5,70,.5);
        List<RtWeatherSnapshot.Quad> quads=new RtWeatherSnapshot(RtWeatherCaptureTest.rainField(0,0,64,76),
                List.of(),1f,5,2L,2.02f).mesh(0,0,0,view,view,2f).quads();
        double min=1,max=-1;
        for(RtWeatherSnapshot.Quad q:quads) {
            double mx=0,my=0;
            for(RtWeatherSnapshot.Vertex v:q.vertices()){mx+=v.motionX();my+=v.motionY();}
            double slope=mx/my;
            assertTrue(slope<-.04 && slope>-.20);
            min=Math.min(min,slope);max=Math.max(max,slope);
        }
        assertTrue(max-min>.02);
    }

    private static double[] centre(RtWeatherSnapshot.Quad q) {
        double[] c=new double[3];
        for(RtWeatherSnapshot.Vertex v:q.vertices()){c[0]+=v.x()*.25;c[1]+=v.y()*.25;c[2]+=v.z()*.25;}
        return c;
    }
    private static void assertFacesCamera(RtWeatherSnapshot.Quad q,double x,double y,double z) {
        RtWeatherSnapshot.Vertex a=q.vertices().get(0),b=q.vertices().get(1),c=q.vertices().get(3);
        double ax=b.x()-a.x(),ay=b.y()-a.y(),az=b.z()-a.z(),bx=c.x()-a.x(),by=c.y()-a.y(),bz=c.z()-a.z();
        double nx=ay*bz-az*by,ny=az*bx-ax*bz,nz=ax*by-ay*bx;
        double[] p=centre(q);double dx=x-p[0],dy=y-p[1],dz=z-p[2];
        double normalLength=Math.sqrt(nx*nx+ny*ny+nz*nz),distance=Math.sqrt(dx*dx+dy*dy+dz*dz);
        assertTrue(normalLength>1e-7,"End-on ribbons must retain finite geometry rather than a tangent sheet");
        assertTrue(Math.abs((nx*dx+ny*dy+nz*dz)/(normalLength*distance))>.998,"Every ribbon faces its camera ray");
    }
}
