import rr_guide_math;
import first_interface_guide;

RWStructuredBuffer<float2> data;

[shader("compute")]
[numthreads(1, 1, 1)]
void rrGuideTests(uint3 id : SV_DispatchThreadID) {
    // Simple perspective with screen NDC = xy/z, positive z in front.
    float4x4 vp = float4x4(1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,1,0);
    float2 size = float2(1000, 800);
    float3 n = float3(0,0,1);
    float3 surface = float3(0,0,4);
    float3 hit = float3(1,0,2);
    float3 zero = float3(0);
    float2 result = float2(0);
    switch (id.x) {
    case 0:
        // Virtual hit at (1,0,6); static even with a biased probe hit.
        result = reflectionHitMotion(vp,vp,surface,n,n,zero,hit,zero,zero,size);
        break;
    case 1:
        result = reflectionHitMotion(vp,vp,surface,n,n,zero,hit,zero,float3(1,0,0),size);
        break;
    case 2:
        result = reflectionHitMotion(vp,vp,surface,n,n,zero,hit,float3(0.6,0,0),zero,size);
        break;
    case 3:
        // Reflector was half a block closer: previous virtual hit z=5.
        result = reflectionHitMotion(vp,vp,surface,n,n,float3(0,0,0.5),hit,zero,zero,size);
        break;
    case 4:
        result = reflectionSkyMotion(vp,vp,float3(0.2,0,-1),n,n,size);
        break;
    case 5:
        // A translated projection must not affect a direction at infinity.
        float4x4 translated = float4x4(1,0,0,10, 0,1,0,3, 0,0,1,0, 0,0,1,0);
        result = reflectionSkyMotion(vp,translated,float3(0.2,0,-1),n,n,size);
        break;
    case 6:
        // Previous view points 90 degrees about Z; virtual direction (0.2,0,1) -> (0,0.2,1).
        float4x4 rotated = float4x4(0,-1,0,0, 1,0,0,0, 0,0,1,0, 0,0,1,0);
        result = reflectionSkyMotion(vp,rotated,float3(0.2,0,-1),n,n,size);
        break;
    case 7:
        result = reflectionGuideMotion(vp,vp,float4(0,0,1,1),float4(1,0,-1,1),size);
        break;
    case 8:
        result = reflectionGuideMotion(vp,vp,float4(0,0,1,1),float4(1,0,0.000001,1),size);
        break;
    case 9:
        // A changed wave normal moves the virtual sky direction. 45-degree normal reflects
        // (0,0,-1) toward +X; previous plane faces 22.5 degrees, so NDC x=1.
        result = reflectionSkyMotion(vp,vp,float3(0,0,-1),n,
                float3(0.3826834324,0,0.9238795325),size);
        break;
    case 10: {
        PsrVirtualGeometry g = unfoldMirrorGuide(surface,n,n,zero,hit,zero,float3(0,0,1));
        result = float2(g.position.z, g.normal.z);
        break;
    }
    case 11: {
        PsrVirtualGeometry g = unfoldMirrorGuide(surface,n,n,float3(0,0,0.5),hit,float3(0.6,0,0),float3(0,1,0));
        result = float2(g.previousPosition.x, g.previousPosition.z);
        break;
    }
    case 12:
        result = float2(float(psrMirrorEligible(true,true,1,0,0,true,false)),
                        float(psrMirrorEligible(true,true,0.99,0,0,true,false)));
        break;
    case 13:
        result = float2(float(psrMirrorEligible(true,false,1,0,0,true,false)),
                        float(psrMirrorEligible(false,true,1,0,0,true,false)));
        break;
    case 14:
        result = float2(float(psrMirrorEligible(true,true,1,1,0,true,false)),
                        float(psrMirrorEligible(true,true,1,0,0,true,true)));
        break;
    case 15:
        result = float2(float(psrEndpointReason(true,false,0,0,n)),
                        float(psrEndpointReason(true,true,0,0,n)));
        break;
    case 16:
        result = float2(float(psrEndpointReason(true,false,1,0,n)),
                        float(psrEndpointReason(false,false,0,0,n)));
        break;
    case 17: {
        PsrVirtualGeometry g = unfoldMirrorGuide(surface,n,n,zero,hit,zero,n);
        bool valid = psrProjectionValid(vp,vp,g,zero,size);
        g.previousPosition.z = -1.0;
        result = float2(float(valid),float(psrProjectionValid(vp,vp,g,zero,size)));
        break;
    }
    case 18: {
        PsrVirtualGeometry g = unfoldMirrorGuide(surface,n,n,zero,hit,zero,n);
        g.previousPosition = float3(1,0,0.000001);
        result = float2(float(psrProjectionValid(vp,vp,g,zero,size)),
                        float(psrMirrorEligible(true,true,1,0,0,false,false)));
        break;
    }
    case 19:
        result = float2(float(psrEndpointReason(true,false,0,0.2,n)),
                        float(psrEndpointReason(true,false,0,0,zero)));
        break;
    case 20:
        result = psrReasonColor(PSR_APPLIED).xy;
        break;
    case 21:
        result = psrReasonColor(PSR_INVALID_GEOMETRY).xy;
        break;
    case 22: {
        float4x4 hw = float4x4(1,0,0,0, 0,1,0,0, 0,0,0,0.1, 0,0,1,0);
        var g = firstInterfaceGuide(hw,hw,float3(0.013,-0.029,5),true,zero,zero,size);
        result = float2(g.depth,length(g.motion));
        break;
    }
    case 23: {
        var g = firstInterfaceGuide(vp,vp,float3(0,0,5),true,float3(0.5,0,0),float3(0.1,0.25,0),size);
        result = g.motion;
        break;
    }
    case 24: {
        var g = firstInterfaceGuide(vp,vp,float3(0,0,5),false,float3(5,3,1),float3(2,3,-8),size);
        result = float2(g.depth,length(g.motion));
        break;
    }
    case 25: {
        float4x4 prev = float4x4(1,0,0.2,9, 0,1,0,4, 0,0,1,0, 0,0,1,0);
        var g = firstInterfaceGuide(vp,prev,float3(0,0,1),false,float3(5,3,1),zero,size);
        result = g.motion;
        break;
    }
    case 26: {
        var g = firstInterfaceGuide(vp,vp,float3(0,0,5),true,float3(0,0,-6),zero,size);
        result = float2(g.depth,length(g.motion));
        break;
    }
    case 27: {
        var g = firstInterfaceGuide(vp,vp,float3(0,0,-5),true,zero,zero,size);
        result = float2(g.depth,length(g.motion));
        break;
    }
    case 28: {
        var g = firstInterfaceGuide(vp,vp,float3(0,0,1),true,float3(500,0,0),zero,size);
        result = float2(g.depth,length(g.motion));
        break;
    }
    }
    data[id.x] = result;
}
