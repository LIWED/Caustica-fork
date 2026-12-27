package dev.comfyfluffy.caustica.compat.dh;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Original decoder for the pinned 16-byte DH vertex layout; produces owned RT arrays. */
public final class LodMeshDecoder {
    public record Decoded(float[] positions,int[] indices,int[] primitiveWords) {
        public int triangles(){return indices.length/3;}
        public long bytes(){return (long)positions.length*4+(long)indices.length*4+(long)primitiveWords.length*4;}
    }
    private LodMeshDecoder() {}
    public static Decoded decode(LodMeshSource.Mesh mesh) {
        long raw=mesh.bytes();
        if(raw>32L*1024*1024)throw new IllegalArgumentException("Single LOD mesh exceeds decode budget");
        int quads=0;
        for(var group:List.of(mesh.opaque(),mesh.transparent()))for(byte[] b:group){if((b.length&63)!=0)throw new IllegalArgumentException("Partial DH quad");quads=Math.addExact(quads,b.length/64);}
        float[] positions=new float[Math.multiplyExact(quads,12)];int[] indices=new int[Math.multiplyExact(quads,6)];int[] prim=new int[Math.multiplyExact(quads,8)];
        int q=0;
        for(int pass=0;pass<2;pass++)for(byte[] bytes:pass==0?mesh.opaque():mesh.transparent()){
            ByteBuffer b=ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder());
            for(int start=0;start<bytes.length;start+=64){
                int face=Byte.toUnsignedInt(b.get(start+13)),material=Byte.toUnsignedInt(b.get(start+12));
                if(face>5||material>15)throw new IllegalArgumentException("Unsupported DH face/material");
                if(material==14)continue;
                int surfaceMaterial = LodWaterSurface.surfaceMaterial(material, Byte.toUnsignedInt(b.get(start + 11)));
                float shade=mesh.shade()[face];
                if(!Float.isFinite(shade)||shade<=0||shade>1.001f)throw new IllegalArgumentException("No trustworthy generation-time shade");
                int[] color=new int[4];
                for(int v=0;v<4;v++){
                    int o=start+v*16;
                    if(Byte.toUnsignedInt(b.get(o+13))!=face||Byte.toUnsignedInt(b.get(o+12))!=material)throw new IllegalArgumentException("Mixed quad face/material");
                    int meta=Short.toUnsignedInt(b.getShort(o+6));
                    int p=q*12+v*3;
                    positions[p]=Short.toUnsignedInt(b.getShort(o))+micro((meta>>8)&3);
                    positions[p+1]=LodWaterSurface.alignedY(Short.toUnsignedInt(b.getShort(o+2)),surfaceMaterial);
                    positions[p+2]=Short.toUnsignedInt(b.getShort(o+4))+micro((meta>>12)&3);
                    int rgba=Byte.toUnsignedInt(b.get(o+11))<<24;
                    for(int c=0;c<3;c++)rgba|=Math.clamp(Math.round(Byte.toUnsignedInt(b.get(o+8+c))/shade),0,255)<<(c*8);
                    color[v]=rgba;
                }
                int[] corners={0,1,2,2,3,0};
                int surface=face|(surfaceMaterial<<8)|(pass<<16);
                for(int i=0;i<6;i++)indices[q*6+i]=q*4+corners[i];
                for(int t=0;t<2;t++){int p=q*8+t*4;for(int c=0;c<3;c++)prim[p+c]=color[corners[t*3+c]];prim[p+3]=surface;}
                q++;
            }
        }
        if(q!=quads)return new Decoded(java.util.Arrays.copyOf(positions,q*12),java.util.Arrays.copyOf(indices,q*6),java.util.Arrays.copyOf(prim,q*8));
        return new Decoded(positions,indices,prim);
    }
    private static float micro(int value){return value==1?.01f:value==3?-.01f:0;}
}
