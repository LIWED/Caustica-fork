package dev.comfyfluffy.caustica.rt.terrain;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** One-block air connectivity, compressed into two-level 8^3 macro / 4^3 micro uniform/mixed bricks. */
public final class RtFogExposureField {
    public static final int SIZE_X = 64, SIZE_Y = 48, SIZE_Z = 64, MACRO_BRICK = 8, BRICK = 4;
    public static final int CAPACITY = SIZE_X * SIZE_Y * SIZE_Z * 4
            + (SIZE_X / MACRO_BRICK) * (SIZE_Y / MACRO_BRICK) * (SIZE_Z / MACRO_BRICK) * 4
            + (SIZE_X / BRICK) * (SIZE_Y / BRICK) * (SIZE_Z / BRICK) * 4;
    static final int BLOCK_X = 1, BLOCK_Y = 2, BLOCK_Z = 4, UNKNOWN = 8;

    private RtFogExposureField() {}

    public record Field(int x, int y, int z, int sizeX, int sizeY, int sizeZ, byte[] packed) {}

    static Field build(int ox, int oy, int oz, int nx, int ny, int nz, byte[] barriers, int[] heights) {
        int count = nx * ny * nz;
        if (nx <= 0 || ny <= 0 || nz <= 0 || (nx | ny | nz) % MACRO_BRICK != 0
                || barriers.length != count || heights.length != nx * nz) {
            throw new IllegalArgumentException("Invalid fog field dimensions");
        }
        byte[] values = new byte[count];
        int[] queue = new int[count];
        int head = 0, tail = 0;
        for (int y = 0; y < ny; y++) for (int z = 0; z < nz; z++) for (int x = 0; x < nx; x++) {
            int i = x + z * nx + y * nx * nz;
            int block = barriers[i];
            if ((block & UNKNOWN) != 0) {
                values[i] = (byte) 255; // Unknown space keeps fog, but cannot seed known indoor cells.
            } else if ((block & 7) != 7 && oy + y >= heights[x + z * nx]) {
                values[i] = (byte) 255;
                queue[tail++] = i;
            }
        }
        while (head < tail) {
            int i = queue[head++];
            int next = (values[i] & 255) - 64;
            if (next <= 0) continue;
            int x = i % nx, z = i / nx % nz, y = i / (nx * nz);
            if (x > 0) tail = spread(i, i - 1, BLOCK_X, next, barriers, values, queue, tail);
            if (x + 1 < nx) tail = spread(i, i + 1, BLOCK_X, next, barriers, values, queue, tail);
            if (z > 0) tail = spread(i, i - nx, BLOCK_Z, next, barriers, values, queue, tail);
            if (z + 1 < nz) tail = spread(i, i + nx, BLOCK_Z, next, barriers, values, queue, tail);
            if (y > 0) tail = spread(i, i - nx * nz, BLOCK_Y, next, barriers, values, queue, tail);
            if (y + 1 < ny) tail = spread(i, i + nx * nz, BLOCK_Y, next, barriers, values, queue, tail);
        }
        // Only the finite field boundary fades back to the outdoor fallback. Do this AFTER propagation,
        // so these padding cells cannot become false sky sources inside a closed room or cave.
        for (int y = 0; y < ny; y++) for (int z = 0; z < nz; z++) for (int x = 0; x < nx; x++) {
            int edge = Math.min(Math.min(Math.min(x, nx - 1 - x), Math.min(y, ny - 1 - y)), Math.min(z, nz - 1 - z));
            int i = x + z * nx + y * nx * nz;
            if (edge < 2) values[i] = (byte) Math.max(values[i] & 255, edge == 0 ? 255 : 127);
        }
        return new Field(ox, oy, oz, nx, ny, nz, compress(connectedCorners(values, barriers, nx, ny, nz), nx, ny, nz));
    }

    private static int spread(int from, int to, int axis, int next, byte[] barriers,
                              byte[] values, int[] queue, int tail) {
        if (((barriers[from] | barriers[to]) & (axis | UNKNOWN)) == 0 && (values[to] & 255) < next) {
            values[to] = (byte) next;
            queue[tail++] = to; // Equal-cost multi-source BFS discovers every cell once.
        }
        return tail;
    }

    // Each vertex averages only mutually reachable neighbouring cells. Open air shares corner values;
    // opposite sides of a wall do not. Eight four-bit corner values fit in one uint per mixed cell.
    private static int[] connectedCorners(byte[] values, byte[] barriers, int nx, int ny, int nz) {
        int[] packed = new int[values.length];
        int[] cells = new int[8], parent = new int[8], sum = new int[8], count = new int[8];
        for (int y=0;y<=ny;y++) for (int z=0;z<=nz;z++) for (int x=0;x<=nx;x++) {
            Arrays.fill(sum,0); Arrays.fill(count,0);
            for (int k=0;k<8;k++) {
                int cx=x-1+(k&1), cz=z-1+((k>>1)&1), cy=y-1+((k>>2)&1);
                cells[k]=cx<0||cx>=nx||cz<0||cz>=nz||cy<0||cy>=ny ? -1 : cx+cz*nx+cy*nx*nz;
                parent[k]=k;
            }
            for (int k=0;k<8;k++) for (int step=1;step<=4;step*=2) {
                if ((k&step)!=0 || cells[k]<0 || cells[k|step]<0) continue;
                int axis=step==1?BLOCK_X:step==2?BLOCK_Z:BLOCK_Y;
                if (((barriers[cells[k]]|barriers[cells[k|step]])&(axis|UNKNOWN))==0)
                    parent[root(parent,k)]=root(parent,k|step);
            }
            for (int k=0;k<8;k++) if(cells[k]>=0) {
                int r=root(parent,k);
                sum[r]+=values[cells[k]]&255;
                count[r]++;
            }
            for (int k=0;k<8;k++) if(cells[k]>=0) {
                int r=root(parent,k), level=Math.round(15.0f*sum[r]/(255.0f*count[r]));
                packed[cells[k]]|=level<<((k^7)*4);
            }
        }
        return packed;
    }

    private static int root(int[] parent,int i) {
        while(parent[i]!=i) i=parent[i];
        return i;
    }

    private static byte[] compress(int[] values, int nx, int ny, int nz) {
        int bx8 = nx / MACRO_BRICK, by8 = ny / MACRO_BRICK, bz8 = nz / MACRO_BRICK;
        int macroWords = bx8 * by8 * bz8;
        int bx = nx / BRICK, by = ny / BRICK, bz = nz / BRICK;
        int headerBytes = (macroWords + bx * by * bz) * 4;
        byte[] packed = new byte[headerBytes + values.length * 4];
        ByteBuffer headers = ByteBuffer.wrap(packed).order(ByteOrder.LITTLE_ENDIAN);
        int cursor = headerBytes;
        for (int y = 0; y < ny; y += BRICK) for (int z = 0; z < nz; z += BRICK) for (int x = 0; x < nx; x += BRICK) {
            int first = values[x + z * nx + y * nx * nz], level=first&15;
            boolean uniform = first==level*0x11111111;
            for (int dy = 0; dy < BRICK && uniform; dy++) for (int dz = 0; dz < BRICK && uniform; dz++) {
                for (int dx = 0; dx < BRICK; dx++) {
                    if (values[x + dx + (z + dz) * nx + (y + dy) * nx * nz] != first) {
                        uniform = false;
                        break;
                    }
                }
            }
            int header = (macroWords + x / BRICK + z / BRICK * bx + y / BRICK * bx * bz) * 4;
            headers.putInt(header, uniform ? level : 0x80000000 | cursor / 4);
            if (!uniform) {
                for (int dy = 0; dy < BRICK; dy++) for (int dz = 0; dz < BRICK; dz++) {
                    for(int dx=0;dx<BRICK;dx++) {
                        headers.putInt(cursor,values[x+dx+(z+dz)*nx+(y+dy)*nx*nz]);
                        cursor+=4;
                    }
                }
            }
        }
        for (int my = 0; my < by8; my++) for (int mz = 0; mz < bz8; mz++) for (int mx = 0; mx < bx8; mx++) {
            int subBase = macroWords + (mx * 2) + (mz * 2) * bx + (my * 2) * bx * bz;
            int firstHeader = headers.getInt(subBase * 4);
            boolean macroUniform = firstHeader >= 0;
            for (int dy = 0; dy < 2 && macroUniform; dy++) for (int dz = 0; dz < 2 && macroUniform; dz++) {
                for (int dx = 0; dx < 2; dx++) {
                    if (headers.getInt((subBase + dx + dz * bx + dy * bx * bz) * 4) != firstHeader) {
                        macroUniform = false;
                        break;
                    }
                }
            }
            headers.putInt((mx + mz * bx8 + my * bx8 * bz8) * 4, macroUniform ? firstHeader : 0x80000000);
        }
        return Arrays.copyOf(packed, cursor);
    }

    static int at(Field field, int x, int y, int z) {
        int packed=cornerWord(field,x,y,z), sum=0;
        for(int k=0;k<8;k++) sum+=(packed>>>(k*4))&15;
        return Math.round(sum*255.0f/120.0f);
    }

    static int cornerWord(Field field, int x, int y, int z) {
        int bx8 = field.sizeX / MACRO_BRICK, by8 = field.sizeY / MACRO_BRICK, bz8 = field.sizeZ / MACRO_BRICK;
        int macroWords = bx8 * by8 * bz8;
        ByteBuffer buf = ByteBuffer.wrap(field.packed).order(ByteOrder.LITTLE_ENDIAN);
        int macro = x / MACRO_BRICK + z / MACRO_BRICK * bx8 + y / MACRO_BRICK * bx8 * bz8;
        int macroHeader = buf.getInt(macro * 4);
        if (macroHeader >= 0) return macroHeader * 0x11111111;
        int brick = macroWords + x / BRICK + z / BRICK * (field.sizeX / BRICK)
                + y / BRICK * (field.sizeX / BRICK) * (field.sizeZ / BRICK);
        int header = buf.getInt(brick * 4);
        if (header >= 0) return header*0x11111111;
        int local = x % BRICK + z % BRICK * BRICK + y % BRICK * BRICK * BRICK;
        return buf.getInt(((header&0x7fffffff)+local)*4);
    }

    /** Detect complete projected planes, rather than treating a fence's bounding box as a solid wall. */
    static byte blockedAxes(VoxelShape shape) {
        if (shape.isEmpty()) return 0;
        List<AABB> boxes = shape.toAabbs();
        int mask = 0;
        for (int axis = 0; axis < 3; axis++) if (coversProjection(boxes, axis)) mask |= 1 << axis;
        return (byte) mask;
    }

    private static boolean coversProjection(List<AABB> boxes, int axis) {
        int u = (axis + 1) % 3, v = (axis + 2) % 3;
        TreeSet<Double> us = new TreeSet<>(List.of(0.0, 1.0));
        TreeSet<Double> vs = new TreeSet<>(List.of(0.0, 1.0));
        for (AABB box : boxes) {
            us.add(Math.clamp(min(box, u), 0, 1)); us.add(Math.clamp(max(box, u), 0, 1));
            vs.add(Math.clamp(min(box, v), 0, 1)); vs.add(Math.clamp(max(box, v), 0, 1));
        }
        Double[] ua = us.toArray(Double[]::new), va = vs.toArray(Double[]::new);
        for (int i = 1; i < ua.length; i++) for (int j = 1; j < va.length; j++) {
            double a = (ua[i - 1] + ua[i]) * 0.5, b = (va[j - 1] + va[j]) * 0.5;
            boolean covered = false;
            for (AABB box : boxes) if (a >= min(box, u) && a <= max(box, u)
                    && b >= min(box, v) && b <= max(box, v)) { covered = true; break; }
            if (!covered) return false;
        }
        return true;
    }

    private static double min(AABB a, int axis) { return axis == 0 ? a.minX : axis == 1 ? a.minY : a.minZ; }
    private static double max(AABB a, int axis) { return axis == 0 ? a.maxX : axis == 1 ? a.maxY : a.maxZ; }
}
