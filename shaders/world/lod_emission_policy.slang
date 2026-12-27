module lod_emission_policy;
import world_common;

// The bounded DH triangle field is an incomplete visibility proxy. Its material classes cannot
// turn open/extruded columns into reliable secondary emitters. Native camera/validated interface
// surfaces keep their visible emission; ordinary near/PBR emitters retain the original MIS rule.
public bool surfaceMayGatherEmission(uint flags,uint bounce,float emission,bool sampledEmitter,bool showCelestial) {
    if(!(emission>0.0)|| (sampledEmitter&&!showCelestial))return false;
    bool unverifiedLod=(flags&PAYLOAD_LOD)!=0u&&(flags&PAYLOAD_NATIVE_SURFACE)==0u;
    return bounce==0u||!unverifiedLod;
}
