package dev.comfyfluffy.caustica.rt.terrain;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import net.minecraft.world.phys.shapes.Shapes;
import static org.junit.jupiter.api.Assertions.*;

final class RtFogExposureFieldTest {
    private static final int N = 16;
    private static int index(int x, int y, int z) { return x + z * N + y * N * N; }

    private static byte[] room() {
        byte[] blocks = new byte[N * N * N];
        for (int y = 1; y <= 7; y++) for (int z = 4; z <= 11; z++) for (int x = 4; x <= 11; x++) {
            if (x == 4 || x == 11 || z == 4 || z == 11 || y == 1 || y == 7) blocks[index(x,y,z)] = 7;
        }
        return blocks;
    }

    private static int[] heights() {
        int[] heights = new int[N * N];
        for (int z = 4; z <= 11; z++) for (int x = 4; x <= 11; x++) heights[x + z * N] = 8;
        return heights;
    }

    private static RtFogExposureField.Field field(byte[] blocks) {
        return RtFogExposureField.build(0, 0, 0, N, N, N, blocks, heights());
    }

    @Test
    void exposedAirCompressesToUniformBricks() {
        var field = RtFogExposureField.build(0, 0, 0, N, N, N, new byte[N*N*N], new int[N*N]);
        int macroBricks = N / RtFogExposureField.MACRO_BRICK;
        int bricks = N / RtFogExposureField.BRICK;
        assertEquals((macroBricks * macroBricks * macroBricks + bricks * bricks * bricks) * 4, field.packed().length);
        for (int y=0;y<N;y++) for(int z=0;z<N;z++) for(int x=0;x<N;x++)
            assertEquals(255, RtFogExposureField.at(field,x,y,z));
    }

    @Test
    void closedGlassRoomStaysClearAndOutsideRetainsFog() {
        byte[] blocks=room();
        blocks[index(4,3,7)] = RtFogExposureField.blockedAxes(Shapes.block());
        var field=field(blocks);
        for (int y=2;y<7;y++) for(int z=5;z<11;z++) for(int x=5;x<11;x++)
            assertEquals(0, RtFogExposureField.at(field,x,y,z));
        assertEquals(255, RtFogExposureField.at(field,3,3,7));
        assertEquals(255, RtFogExposureField.at(field,8,8,8));
    }

    @Test
    void openWindowOnlyAdmitsFogAlongReachableCellsAndFadesInward() {
        byte[] blocks=room();
        blocks[index(4,3,7)] = 0;
        var field=field(blocks);
        int opening=RtFogExposureField.at(field,4,3,7), first=RtFogExposureField.at(field,5,3,7);
        int second=RtFogExposureField.at(field,6,3,7), third=RtFogExposureField.at(field,7,3,7);
        assertTrue(opening>first&&first>second&&second>third&&third>=0);
        assertEquals(0, RtFogExposureField.at(field,10,3,7));
    }

    @Test
    void doorRotationChangesWhichAxisCanPassFog() {
        byte[] blocks=room();
        byte closed=RtFogExposureField.blockedAxes(Shapes.box(0,0,0,0.1875,1,1));
        byte opened=RtFogExposureField.blockedAxes(Shapes.box(0,0,0,1,1,0.1875));
        assertEquals(1, closed);
        assertEquals(4, opened);
        for (int y=2;y<=3;y++) blocks[index(4,y,7)]=closed;
        assertEquals(0, RtFogExposureField.at(field(blocks),5,3,7));
        for (int y=2;y<=3;y++) blocks[index(4,y,7)]=opened;
        assertTrue(RtFogExposureField.at(field(blocks),5,3,7)>0);
    }

    @Test
    void collisionProjectionDoesNotMistakeFenceBoundsForAWall() {
        var fence=Shapes.or(Shapes.box(.375,0,.375,.625,1,.625),
                Shapes.box(0,.375,.4375,1,.5625,.5625),
                Shapes.box(.4375,.375,0,.5625,.5625,1));
        assertEquals(0, RtFogExposureField.blockedAxes(fence));
        assertEquals(2, RtFogExposureField.blockedAxes(Shapes.box(0,0,0,1,.1875,1)));
        assertEquals(7, RtFogExposureField.blockedAxes(Shapes.block()));
    }

    @Test
    void leafFreeSkyHeightKeepsForestAirOpenAndUndergroundHasNoSkySeed() {
        int[] underground=new int[N*N];
        Arrays.fill(underground,100);
        var cave=RtFogExposureField.build(0,0,0,N,N,N,new byte[N*N*N],underground);
        assertEquals(0,RtFogExposureField.at(cave,8,8,8));
        var forest=RtFogExposureField.build(0,0,0,N,N,N,new byte[N*N*N],new int[N*N]);
        assertEquals(255,RtFogExposureField.at(forest,8,8,8));
    }

    @Test
    void unloadedCellsKeepFogButCannotSeedKnownCoveredAir() {
        byte[] blocks=new byte[N*N*N];
        blocks[index(8,8,8)] = 15;
        int[] covered=new int[N*N];
        Arrays.fill(covered,100);
        var field=RtFogExposureField.build(0,0,0,N,N,N,blocks,covered);
        assertEquals(255,RtFogExposureField.at(field,8,8,8));
        assertEquals(0,RtFogExposureField.at(field,7,8,8));
        assertEquals(0,RtFogExposureField.at(field,8,7,8));
    }

    @Test
    void fieldBoundaryFadesToOutdoorWithoutSeedingTheInterior() {
        int[] heights = new int[N*N];
        Arrays.fill(heights,100);
        var field=RtFogExposureField.build(0,0,0,N,N,N,new byte[N*N*N],heights);
        assertTrue(RtFogExposureField.at(field,0,8,8)>RtFogExposureField.at(field,1,8,8));
        assertTrue(RtFogExposureField.at(field,1,8,8)>RtFogExposureField.at(field,2,8,8));
        assertEquals(0,RtFogExposureField.at(field,3,8,8));
        assertEquals(0,RtFogExposureField.at(field,8,8,8));
    }

    @Test
    void reachableAirSharesFaceCornersButGlassDoesNotAverageAcrossTheWall() {
        byte[] blocks=room();
        blocks[index(4,3,7)]=0;
        var field=field(blocks);
        for(int y=0;y<N;y++) for(int z=0;z<N;z++) for(int x=0;x<N-1;x++) {
            if(((blocks[index(x,y,z)]|blocks[index(x+1,y,z)])&1)!=0) continue;
            int left=RtFogExposureField.cornerWord(field,x,y,z);
            int right=RtFogExposureField.cornerWord(field,x+1,y,z);
            for(int corner=0;corner<8;corner+=2)
                assertEquals((left>>>((corner+1)*4))&15,(right>>>(corner*4))&15);
        }
        var closed=field(room());
        assertNotEquals(RtFogExposureField.cornerWord(closed,3,3,7),
                RtFogExposureField.cornerWord(closed,4,3,7));
        assertEquals(0,RtFogExposureField.cornerWord(closed,5,3,7));
    }

    @Test
    void exportsProductionPackedFieldForSlangTraversalChecks() throws Exception {
        int nx=RtFogExposureField.SIZE_X, ny=RtFogExposureField.SIZE_Y, nz=RtFogExposureField.SIZE_Z;
        byte[] blocks=new byte[nx*ny*nz];
        int[] heights=new int[nx*nz];
        for(int y=15;y<=22;y++) for(int z=28;z<=36;z++) for(int x=28;x<=36;x++) {
            if(x==28||x==36||z==28||z==36||y==15||y==22) blocks[x+z*nx+y*nx*nz]=7;
            heights[x+z*nx]=7; // World Y of the first sky cell above this roof, field origin Y=-16.
        }
        blocks[28+32*nx+18*nx*nz]=0;
        var field=RtFogExposureField.build(-32,-16,-32,nx,ny,nz,blocks,heights);
        assertTrue(field.packed().length<=RtFogExposureField.CAPACITY);
        byte[] values=new byte[blocks.length];
        for(int y=0;y<ny;y++) for(int z=0;z<nz;z++) for(int x=0;x<nx;x++)
            values[x+z*nx+y*nx*nz]=(byte)RtFogExposureField.at(field,x,y,z);
        Path dir=Path.of("build/fog-phase2");
        Files.createDirectories(dir);
        Files.write(dir.resolve("field-fixture.bin"),field.packed());
        Files.write(dir.resolve("field-values.bin"),values);
        var corners=java.nio.ByteBuffer.allocate(blocks.length*4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for(int y=0;y<ny;y++) for(int z=0;z<nz;z++) for(int x=0;x<nx;x++)
            corners.putInt(RtFogExposureField.cornerWord(field,x,y,z));
        Files.write(dir.resolve("field-corners.bin"),corners.array());
    }
}
