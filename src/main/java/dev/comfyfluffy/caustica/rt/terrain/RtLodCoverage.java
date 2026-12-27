package dev.comfyfluffy.caustica.rt.terrain;

/** Immutable, bounded dense section grid. An unrepresentable transition disables LOD for that frame. */
public final class RtLodCoverage {
    public record Coverage(int minSectionX,int minSectionY,int minSectionZ,int sizeX,int sizeY,int sizeZ,int[] words,boolean valid) {}
    private RtLodCoverage() {}
    public static Coverage build(long[] keys){
        if(keys.length==0)return new Coverage(0,0,0,0,0,0,new int[0],true);
        int x0=Integer.MAX_VALUE,y0=x0,z0=x0,x1=Integer.MIN_VALUE,y1=x1,z1=x1;
        for(long k:keys){int x=(int)(k<<38>>38),z=(int)(k<<12>>38),y=(int)(k>>52);x0=Math.min(x0,x);y0=Math.min(y0,y);z0=Math.min(z0,z);x1=Math.max(x1,x);y1=Math.max(y1,y);z1=Math.max(z1,z);}
        long nx=(long)x1-x0+1,ny=(long)y1-y0+1,nz=(long)z1-z0+1;
        if(nx>1048576||ny>1048576||nz>1048576||nx*ny>1048576||nx*ny*nz>1048576)return new Coverage(0,0,0,0,0,0,new int[0],false);
        int sx=(int)nx,sy=(int)ny,sz=(int)nz;int[] bits=new int[(sx*sy*sz+31)/32];
        for(long k:keys){int x=(int)(k<<38>>38)-x0,z=(int)(k<<12>>38)-z0,y=(int)(k>>52)-y0;int i=x+z*sx+y*sx*sz;bits[i>>>5]|=1<<(i&31);}
        return new Coverage(x0,y0,z0,sx,sy,sz,bits,true);
    }
}
