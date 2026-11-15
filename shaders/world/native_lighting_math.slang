module native_lighting_math;

public uint nativeMetadataLight(float4 metadata) {
    return uint(round(metadata.z*255.0))==192u?uint(round(metadata.w*255.0)):0u;
}
public uint nativeSkyLevel(uint light){return light&15u;}
public uint nativeBlockLevel(uint light){return (light>>4u)&15u;}
public float nativeAuthoredSss(bool nativeSurface,float stored){return nativeSurface?0.0:stored;}
