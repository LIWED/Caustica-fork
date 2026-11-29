module lighting_probe;
import world_core;

public void lightingProbeBegin(bool unsplit) {}
public bool lightingProbeOwnsSplit(uint nextRecord, uint pixelIndex, uint pixelCount) { return false; }
public void lightingProbeOpticalHit(uint record, float3 origin, float3 direction, bool water,
        bool nativeExit, bool nativeContinuation, bool columnReflection) {}
public void lightingProbeOpticalRadiance(uint record, float3 radiance) {}
public bool lightingProbeWantsPrimarySun() { return false; }
public void lightingProbeRecordPrimarySun(VisibilityResult shadow, float cloudTransmittance) {}
public void lightingProbeHit(uint flags) {}
public void lightingProbeAdd(uint channel, float3 value) {}
public void lightingProbeSource(uint kind, float3 value, float3 source, uint sourceFlags,
        float3 rayOrigin, uint bounce) {}
public void lightingProbeFinish(bool opticalWritten) {}
