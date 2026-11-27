import cutout_coverage;

RWStructuredBuffer<float2> data;

[shader("compute")]
[numthreads(1,1,1)]
void cutoutTests(uint3 id : SV_DispatchThreadID) {
    float2 atlas = float2(256,256);
    float4 rect = float4(0.25,0.5,16,16);
    float2 uv = float2(0.28125,0.53125);
    float2 lo, hi;
    bool valid = cutoutSpriteBounds(rect,atlas,uv,lo,hi);
    float2 result = float2(0);
    switch (id.x) {
    case 0:
        result = float2(cutoutBinaryAlpha(0.499),cutoutBinaryAlpha(0.5));
        break;
    case 1:
        result = float2(cutoutCoverage(0,float4(1),1),cutoutCoverage(1,float4(0),1));
        break;
    case 2:
        result = float2(cutoutCoverage(0,float4(0,1,0,1),2),cutoutCoverage(1,float4(0,1,0,1),2));
        break;
    case 3:
        result = float2(cutoutCoverage(0,float4(1),1.5),cutoutCoverage(1,float4(0),1.5));
        break;
    case 4:
        result = float2(cutoutCoverage(0,float4(0),8),cutoutCoverage(1,float4(1),8));
        break;
    case 5:
        result = float2(float(cutoutCoverageAccept(0,0)),float(cutoutCoverageAccept(1,1)));
        break;
    case 6:
        result = float2(float(cutoutCoverageAccept(0.25,0.249)),float(cutoutCoverageAccept(0.25,0.25)));
        break;
    case 7:
        result = float2(float(valid), (hi.x-lo.x)*256);
        break;
    case 8:
        result = float2(float(cutoutSpriteBounds(float4(0,0,1,1),atlas,uv,lo,hi)),
                        float(cutoutSpriteBounds(rect,atlas,float2(0.1,0.1),lo,hi)));
        break;
    case 9:
        result = float2(float(cutoutSpriteBounds(float4(0.99,0.5,16,16),atlas,uv,lo,hi)),
                        float(cutoutSpriteBounds(float4(0.25,0.5,512,512),atlas,uv,lo,hi)));
        break;
    case 10:
        result = (cutoutTapUv(lo,8,atlas,lo,hi,0,float2(0))-lo)*256;
        break;
    case 11:
        result = (cutoutTapUv(hi,8,atlas,lo,hi,3,float2(0.999))-hi)*256;
        break;
    case 12:
        result = (cutoutTapUv(uv,8,atlas,lo,hi,0,float2(0.5))-uv)*256;
        break;
    case 13:
        result = (cutoutTapUv(uv,100,atlas,lo,hi,3,float2(0.5))-uv)*256;
        break;
    case 14: {
        float3 p0=float3(0,0,0),p1=float3(1,0,0),p2=float3(0,1,0);
        float2 u0=float2(0.25,0.5),u1=u0+float2(1.0/16,0),u2=u0+float2(0,1.0/16);
        result=float2(cutoutFootprint(float2(0.05,0.005),10,atlas,p0,p1,p2,u0,u1,u2),
                      cutoutEdgeDensity(p0,p0,u0,u1,atlas));
        break;
    }
    case 15: {
        float count=0;
        for(uint i=0u;i<1024u;++i)
            count+=float(cutoutCoverageAccept(0.25,(float(i)+0.5)/1024.0));
        result=float2(count/1024.0,cutoutCoverage(0,float4(0.2,0.49,0.5,0.9),8));
        break;
    }
    }
    data[id.x]=result;
}
