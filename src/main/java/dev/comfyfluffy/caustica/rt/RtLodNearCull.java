package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.compat.dh.LodMeshDecoder;
import dev.comfyfluffy.caustica.compat.dh.LodMeshSource;
import dev.comfyfluffy.caustica.rt.terrain.RtLodCoverage;
import java.util.BitSet;

/** Proves only geometry that the existing near any-hit test rejects for every ray. */
final class RtLodNearCull {
    record Bounds(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {}
    static final class Proof {
        private final long[] sections;
        private final int baseX,baseY,baseZ;
        // Coverage is immutable; validation and this cache belong to the render thread.
        private RtLodCoverage.Coverage checked;
        private boolean checkedResult;
        Proof(long[] sections,int x,int y,int z) {
            if(sections.length>4096)throw new IllegalArgumentException("Near proof too large");
            this.sections=sections.clone();baseX=x;baseY=y;baseZ=z;
        }
        public long[] sections(){return sections.clone();}
        boolean matches(RtLodCoverage.Coverage c){return matches(c,baseX,baseY,baseZ);}
        boolean matches(RtLodCoverage.Coverage c,int x,int y,int z) {
            if(Math.floorDiv(x,1024)!=Math.floorDiv(baseX,1024)||Math.floorDiv(y,1024)!=Math.floorDiv(baseY,1024)||Math.floorDiv(z,1024)!=Math.floorDiv(baseZ,1024))return false;
            if(c==checked)return checkedResult;
            if(c==null||!c.valid())return false;
            boolean result=true;
            for(long k:sections)if(!covered(c,(int)(k<<38>>38),(int)(k>>52),(int)(k<<12>>38))){result=false;break;}
            checked=c;return checkedResult=result;
        }
    }
    record Filtered(LodMeshDecoder.Decoded data,Proof proof) {}
    private static final long MAX_PROOF_CELLS=4096;
    private RtLodNearCull() {}

    /** Leaves every unproven quad byte-for-byte equivalent; retains exact section dependencies. */
    static Filtered filter(LodMeshSource.Mesh mesh,LodMeshDecoder.Decoded full,RtLodCoverage.Coverage c,int bx,int by,int bz) {
        int quads=full.positions().length/12;
        if(c==null||!c.valid()||quads==0||full.positions().length%12!=0||full.indices().length!=quads*6||full.primitiveWords().length!=quads*8)return new Filtered(full,null);
        int[] corners={0,1,2,2,3,0};
        for(int q=0;q<quads;q++)for(int i=0;i<6;i++)if(full.indices()[q*6+i]!=q*4+corners[i])return new Filtered(full,null);
        var required=new BitSet();boolean[] keep=new boolean[quads];int kept=0,requiredCount=0;
        for(int q=0;q<quads;q++) {
            double x0=Double.POSITIVE_INFINITY,y0=x0,z0=x0,x1=Double.NEGATIVE_INFINITY,y1=x1,z1=x1;
            for(int v=0;v<4;v++) {
                int i=q*12+v*3;double x=(double)mesh.originX()+full.positions()[i],y=(double)mesh.originY()+full.positions()[i+1],z=(double)mesh.originZ()+full.positions()[i+2];
                x0=Math.min(x0,x);y0=Math.min(y0,y);z0=Math.min(z0,z);x1=Math.max(x1,x);y1=Math.max(y1,y);z1=Math.max(z1,z);
            }
            var b=new Bounds(x0,y0,z0,x1,y1,z1);
            boolean remove=fullyCovered(b,c,bx,by,bz);
            if(remove) {
                int ax=lower(x0,bx),ay=lower(y0,by),az=lower(z0,bz),ex=upper(x1,bx),ey=upper(y1,by),ez=upper(z1,bz),added=0;
                for(int y=ay;y<=ey;y++)for(int z=az;z<=ez;z++)for(int x=ax;x<=ex;x++)if(!required.get(index(c,x,y,z)))added++;
                if(requiredCount+added>4096)remove=false;
                else {
                    for(int y=ay;y<=ey;y++)for(int z=az;z<=ez;z++)for(int x=ax;x<=ex;x++)required.set(index(c,x,y,z));
                    requiredCount+=added;
                }
            }
            keep[q]=!remove;if(!remove)kept++;
        }
        if(kept==quads)return new Filtered(full,null);
        float[] positions=new float[kept*12];int[] indices=new int[kept*6],words=new int[kept*8];
        for(int q=0,k=0;q<quads;q++)if(keep[q]) {
            System.arraycopy(full.positions(),q*12,positions,k*12,12);
            System.arraycopy(full.primitiveWords(),q*8,words,k*8,8);
            for(int i=0;i<6;i++)indices[k*6+i]=k*4+corners[i];k++;
        }
        long[] keys=new long[requiredCount];int cursor=0;
        for(int i=required.nextSetBit(0);i>=0;i=required.nextSetBit(i+1)) {
            int x=c.minSectionX()+i%c.sizeX(),z=c.minSectionZ()+i/c.sizeX()%c.sizeZ(),y=c.minSectionY()+i/(c.sizeX()*c.sizeZ());
            keys[cursor++]=((long)y<<52)|(((long)z&0x3ffffffL)<<26)|((long)x&0x3ffffffL);
        }
        return new Filtered(new LodMeshDecoder.Decoded(positions,indices,words),new Proof(keys,bx,by,bz));
    }
    private static int index(RtLodCoverage.Coverage c,int x,int y,int z){return (x-c.minSectionX())+(z-c.minSectionZ())*c.sizeX()+(y-c.minSectionY())*c.sizeX()*c.sizeZ();}
    private static boolean covered(RtLodCoverage.Coverage c,int x,int y,int z) {
        if(x<c.minSectionX()||y<c.minSectionY()||z<c.minSectionZ()||x>=(long)c.minSectionX()+c.sizeX()||y>=(long)c.minSectionY()+c.sizeY()||z>=(long)c.minSectionZ()+c.sizeZ())return false;
        int i=index(c,x,y,z);return i>=0&&(i>>>5)<c.words().length&&(c.words()[i>>>5]&(1<<(i&31)))!=0;
    }

    /** Runs on the decoder worker; only six numbers survive release of raw and decoded arrays. */
    static Bounds bounds(LodMeshSource.Mesh mesh,LodMeshDecoder.Decoded decoded) {
        float[] positions=decoded.positions();
        if(decoded.triangles()==0||positions.length==0||positions.length%3!=0)return null;
        double x0=Double.POSITIVE_INFINITY,y0=x0,z0=x0;
        double x1=Double.NEGATIVE_INFINITY,y1=x1,z1=x1;
        for(int i=0;i<positions.length;i+=3) {
            double x=(double)mesh.originX()+positions[i];
            double y=(double)mesh.originY()+positions[i+1];
            double z=(double)mesh.originZ()+positions[i+2];
            if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z))return null;
            x0=Math.min(x0,x);y0=Math.min(y0,y);z0=Math.min(z0,z);
            x1=Math.max(x1,x);y1=Math.max(y1,y);z1=Math.max(z1,z);
        }
        return new Bounds(x0,y0,z0,x1,y1,z1);
    }

    static boolean fullyCovered(Bounds b,RtLodCoverage.Coverage c,int baseX,int baseY,int baseZ) {
        if(b==null||c==null||!c.valid()||c.sizeX()<=0||c.sizeY()<=0||c.sizeZ()<=0)return false;
        if(!valid(b.minX,b.maxX)||!valid(b.minY,b.maxY)||!valid(b.minZ,b.maxZ))return false;
        long grid=(long)c.sizeX()*c.sizeY()*c.sizeZ();
        if(grid<=0||grid>1_048_576||c.words().length<(grid+31)/32)return false;
        // Includes the production inward-normal bias for all six faces, micro offsets already
        // present in decoded vertices, and float errors in the same rebased coordinate space.
        int x0=lower(b.minX,baseX),y0=lower(b.minY,baseY),z0=lower(b.minZ,baseZ);
        int x1=upper(b.maxX,baseX),y1=upper(b.maxY,baseY),z1=upper(b.maxZ,baseZ);
        if(x0<c.minSectionX()||y0<c.minSectionY()||z0<c.minSectionZ()
                ||x1>=(long)c.minSectionX()+c.sizeX()||y1>=(long)c.minSectionY()+c.sizeY()
                ||z1>=(long)c.minSectionZ()+c.sizeZ())return false;
        long cells=((long)x1-x0+1)*((long)y1-y0+1)*((long)z1-z0+1);
        if(cells<=0||cells>MAX_PROOF_CELLS)return false;
        for(int y=y0;y<=y1;y++)for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++) {
            int i=(x-c.minSectionX())+(z-c.minSectionZ())*c.sizeX()
                    +(y-c.minSectionY())*c.sizeX()*c.sizeZ();
            if((c.words()[i>>>5]&(1<<(i&31)))==0)return false;
        }
        return true;
    }
    private static boolean valid(double lo,double hi){return Double.isFinite(lo)&&Double.isFinite(hi)&&lo<=hi;}
    private static double margin(double value,int base){
        long bucket=(long)Math.floorDiv(base,1024)*1024;
        double worst=Math.max(Math.abs(value-bucket),Math.abs(value-(bucket+1023)));
        return .04+16.0*Math.ulp((float)worst);
    }
    private static int lower(double value,int base){return (int)Math.floor((value-margin(value,base))/16.0);}
    private static int upper(double value,int base){return (int)Math.floor((value+margin(value,base))/16.0);}
}
