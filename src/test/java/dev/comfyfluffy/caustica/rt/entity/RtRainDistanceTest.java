package dev.comfyfluffy.caustica.rt.entity;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import static org.junit.jupiter.api.Assertions.*;

final class RtRainDistanceTest {
    @Test
    void thunderAddsDropsWithoutMovingOrdinaryRainOrSnow() {
        List<RtWeatherSnapshot.Column> columns = RtWeatherCaptureTest.rainField(0, 0, 64, 88);
        RtWeatherSnapshot base = new RtWeatherSnapshot(columns, List.of(columns.getFirst()), 1f, 10, 2L, 2.02f);
        RtWeatherSnapshot.View view = new RtWeatherSnapshot.View(0.5, 70, 0.5);
        var ordinary = base.mesh(0, 0, 0, view, view, 2f).quads();
        var storm = base.withThunder(1f).mesh(0, 0, 0, view, view, 2f).quads();
        var ramp = base.withThunder(0.5f).mesh(0, 0, 0, view, view, 2f).quads();
        long ordinaryRain = ordinary.stream().filter(q -> q.kind() == RtWeatherSnapshot.Kind.RAIN).count();
        long stormRain = storm.stream().filter(q -> q.kind() == RtWeatherSnapshot.Kind.RAIN).count();
        assertTrue(stormRain > ordinaryRain * 1.9 && stormRain < ordinaryRain * 2.1);
        assertTrue(new HashSet<>(storm).containsAll(ordinary), "Storm must preserve every ordinary ribbon and its history");
        assertTrue(new HashSet<>(ramp).containsAll(ordinary), "Ramping thunder must not displace ordinary rain");
        assertTrue(ramp.size() > ordinary.size() && ramp.size() <= storm.size());
        assertEquals(ordinary.stream().filter(q -> q.kind() == RtWeatherSnapshot.Kind.SNOW).toList(),
                storm.stream().filter(q -> q.kind() == RtWeatherSnapshot.Kind.SNOW).toList());
        System.out.println("Thunder rain population: " + ordinaryRain + " -> " + stormRain);
    }

    @Test
    void expandedFootprintPreservesSanitizedThunderAndDryWeatherStaysEmpty() {
        RtWeatherSnapshot base = new RtWeatherSnapshot(List.of(), List.of(), 1f, 10, 1L, 2f).withThunder(0.75f);
        RtWeatherSnapshot.View view = new RtWeatherSnapshot.View(0.5, 70, 0.5);
        RtWeatherSnapshot expanded = RtRainField.extend(base, view,
                (x, z, y, r) -> new RtWeatherSnapshot.Column(x, z, 64, 80, 0, 0, 0));
        assertEquals(0.75f, expanded.thunder());
        assertEquals(1f, base.withThunder(2f).thunder());
        assertEquals(0f, base.withThunder(Float.NaN).thunder());
        assertTrue(RtWeatherSnapshot.empty(1L).withThunder(1f).mesh(0, 0, 0, view, view, 0f).quads().isEmpty());
    }

    @Test
    void expandedFootprintReachesDistantRainWithoutChangingSnowRadius() {
        RtWeatherSnapshot.Column snow=new RtWeatherSnapshot.Column(0,0,64,76,0,0,0);
        RtWeatherSnapshot original=new RtWeatherSnapshot(List.of(),List.of(snow),1f,10,1L,2f);
        RtWeatherSnapshot expanded=RtRainField.extend(original,new RtWeatherSnapshot.View(.5,70,.5),
                (x,z,y,r) -> Math.abs(x)==20 && z==0 ? null : new RtWeatherSnapshot.Column(x,z,64,80,0,0,0));
        assertEquals(10,original.radius());
        assertEquals(10,expanded.radius());
        assertEquals(48,expanded.rainRadius());
        assertEquals(original.snowColumns(),expanded.snowColumns());
        assertTrue(expanded.rainColumns().stream().anyMatch(c -> c.x()==40 && c.z()==0));
        assertFalse(expanded.rainColumns().stream().anyMatch(c -> Math.abs(c.x())==20 && c.z()==0));
        assertTrue(expanded.rainColumns().size()<=97*97);
    }

    @Test
    void farRainHasBoundedPixelSizedSupportAndMatchingPreviousWidths() {
        List<RtWeatherSnapshot.Column> columns=new ArrayList<>();
        for(int z=-3;z<=3;z++) for(int x=28;x<=34;x++) columns.add(new RtWeatherSnapshot.Column(x,z,64,76,0,0,0));
        RtWeatherSnapshot snapshot=new RtWeatherSnapshot(columns,List.of(),1f,48,2L,2.02f);
        RtWeatherSnapshot.View view=new RtWeatherSnapshot.View(.5,70,.5,.002f);
        List<RtWeatherSnapshot.Quad> quads=snapshot.mesh(0,0,0,view,view,2f).quads();
        assertFalse(quads.isEmpty());
        for(RtWeatherSnapshot.Quad q:quads) {
            double x=0,y=0,z=0;
            for(RtWeatherSnapshot.Vertex v:q.vertices()){x+=v.x()*.25;y+=v.y()*.25;z+=v.z()*.25;}
            double distance=Math.sqrt((x-.5)*(x-.5)+(y-70)*(y-70)+(z-.5)*(z-.5));
            assertTrue(q.vertices().getFirst().halfWidth()>=Math.min(.06,distance*.002*.49),
                    "Rain beyond30m must not remain a0.01m subpixel line");
            assertTrue(q.vertices().getFirst().halfWidth()<=.06001f);
        }
    }

    @Test
    void expandedEmitterLodKeepsFarRainAndAReasonableMeshBudget() {
        RtWeatherSnapshot base=new RtWeatherSnapshot(List.of(),List.of(),1f,10,1L,2f);
        RtWeatherSnapshot.View view=new RtWeatherSnapshot.View(.5,70,.5,.002f);
        RtWeatherSnapshot field=RtRainField.extend(base,view,(x,z,y,r)->new RtWeatherSnapshot.Column(x,z,64,80,0,0,0));
        List<RtWeatherSnapshot.Quad> quads=field.mesh(0,0,0,view,view,1.98f).quads();
        long far=quads.stream().filter(q -> distance(q,view)>30).count();
        assertTrue(far>200,"LOD must retain rain beyond30m");
        assertTrue(quads.size()<14000,"Expanded rain must not generate a full-density48m field");
        var storm=field.withThunder(1f).mesh(0,0,0,view,view,1.98f).quads();
        assertTrue(storm.size()>quads.size()*1.9 && storm.size()<quads.size()*2.1);
        assertTrue(storm.size()<28000,"Storm doubles the population while retaining ordinary emitter LOD");
        System.out.println("Expanded storm rain: "+storm.size()+" ribbons before frustum culling");
        assertTrue(field.rainColumns().size()==97*97,"Footprint metadata must remain complete despite emitter LOD");
        assertTrue(field.mesh(0,0,0,view,view,2f,(x,y,z,a,b,c)->false).quads().isEmpty());
        double minSpeed=100,maxSpeed=0;
        for(RtWeatherSnapshot.Quad q:quads) if(distance(q,view)>36) {
            double displacement=0;
            for(RtWeatherSnapshot.Vertex v:q.vertices()) displacement+=v.motionY()*.25;
            double speed=-displacement/(2f-1.98f);
            minSpeed=Math.min(minSpeed,speed);maxSpeed=Math.max(maxSpeed,speed);
        }
        assertTrue(minSpeed>=8.799 && maxSpeed<=11.001,"Actual ribbon-centre motion must stay within8.8-11blocks/s");
        assertTrue(maxSpeed-minSpeed>1.8,"Far LOD must not select only slow drops from correlated hash bits");
        System.out.println("Expanded rain: "+quads.size()+" ribbons total, "+far+" beyond30m before frustum culling");
        System.out.println("Far rain speed range: "+minSpeed+" to "+maxSpeed+" blocks/s");
    }

    @Test
    void changingPixelSupportStillReprojectsToActualPreviousCorners() {
        List<RtWeatherSnapshot.Column> columns=new ArrayList<>();
        for(int z=-3;z<=3;z++) for(int x=28;x<=34;x++) columns.add(new RtWeatherSnapshot.Column(x,z,64,76,0,0,0));
        RtWeatherSnapshot before=new RtWeatherSnapshot(columns,List.of(),1f,48,1L,2f);
        RtWeatherSnapshot after=new RtWeatherSnapshot(columns,List.of(),1f,48,2L,2.02f);
        RtWeatherSnapshot.View oldView=new RtWeatherSnapshot.View(.5,70,.5,.0015f);
        RtWeatherSnapshot.View view=new RtWeatherSnapshot.View(.7,70.2,.65,.002f);
        List<RtWeatherSnapshot.Quad> old=before.mesh(0,0,0,oldView,oldView,2f).quads();
        int checked=0;
        for(RtWeatherSnapshot.Quad q:after.mesh(0,0,0,view,oldView,2f).quads()) {
            RtWeatherSnapshot.Vertex a=q.vertices().getFirst();
            for(RtWeatherSnapshot.Quad previous:old) {
                RtWeatherSnapshot.Vertex b=previous.vertices().getFirst();
                if(a.u()!=b.u() || a.v()!=b.v()) continue;
                double dx=a.x()-a.motionX()-b.x(),dy=a.y()-a.motionY()-b.y(),dz=a.z()-a.motionZ()-b.z();
                if(dx*dx+dy*dy+dz*dz>1e-6) continue;
                for(int i=0;i<4;i++) {
                    RtWeatherSnapshot.Vertex current=q.vertices().get(i), prior=previous.vertices().get(i);
                    assertEquals(prior.x(),current.x()-current.motionX(),1e-5f);
                    assertEquals(prior.y(),current.y()-current.motionY(),1e-5f);
                    assertEquals(prior.z(),current.z()-current.motionZ(),1e-5f);
                }
                checked++;break;
            }
        }
        assertTrue(checked>old.size()*.85);
    }

    @Test
    void dryCaptureDoesNotQueryTheExpandedWorld() {
        RtWeatherSnapshot dry=RtWeatherSnapshot.empty(1L);
        assertSame(dry,RtRainField.extend(dry,new RtWeatherSnapshot.View(0,70,0),
                (x,z,y,r)->{throw new AssertionError("Dry weather must not sample world metadata");}));
    }

    private static double distance(RtWeatherSnapshot.Quad q,RtWeatherSnapshot.View view) {
        double x=0,z=0;
        for(RtWeatherSnapshot.Vertex v:q.vertices()){x+=v.x()*.25;z+=v.z()*.25;}
        return Math.hypot(x-view.x(),z-view.z());
    }
}
