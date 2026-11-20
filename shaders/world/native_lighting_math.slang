module native_lighting_math;

public uint nativeMetadataLight(float4 metadata) {
    return uint(round(metadata.z*255.0))==192u?uint(round(metadata.w*255.0)):0u;
}
public uint nativeSkyLevel(uint light){return light&15u;}
public uint nativeBlockLevel(uint light){return (light>>4u)&15u;}
public float nativeAuthoredSss(bool nativeSurface,float stored){return nativeSurface?0.0:stored;}

public bool nativeDiffuseCanUseLightmap(uint light, bool opaque, float metal, bool delta) {
    return light != 0u && opaque && metal < 0.5 && !delta;
}

// Use the authored light levels for diffuse fill after the direct sun shadow.
// Block light is diffuse irradiance and therefore does not become emission.
public float3 nativeDiffuseFill(uint light, float normalY, float day, float rain, float thunder) {
    float sky = float(nativeSkyLevel(light)) / 15.0;
    float block = float(nativeBlockLevel(light)) / 15.0;
    float hemisphere = lerp(0.5, 1.0, saturate(normalY * 0.5 + 0.5));
    float storm = 1.0 - 0.45 * saturate(rain) - 0.25 * saturate(thunder);
    float3 skyColor = lerp(float3(0.0009, 0.0018, 0.0038), float3(0.28, 0.34, 0.43), saturate(day));
    return skyColor * (sky * sky * hemisphere * storm)
            + float3(0.16, 0.10, 0.065) * (block * block * block);
}
