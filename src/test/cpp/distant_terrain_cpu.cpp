// Test-only adapter for the production Slang compiler's CPU texture interfaces.
// runtime.cpp is generated from distant_terrain.comp.slang without source mutation.
#include "runtime.cpp"
#include <cstring>
#include <algorithm>
#include <vector>

template<class T> struct MemoryTexture : IRWTexture {
    T* values;
    unsigned width, height;
    int& outOfBounds;
    T fallback{};
    MemoryTexture(float* data, int w, int h, int& errors)
        : values(reinterpret_cast<T*>(data)), width(w), height(h), outOfBounds(errors) {}
    TextureDimensions GetDimensions(int = -1) override {
        TextureDimensions d{};d.shape=SLANG_TEXTURE_2D;d.width=width;d.height=height;d.depth=1;d.numberOfLevels=1;
        return d;
    }
    void* refAt(const uint32_t* p) override {
        if(p[0]>=width || p[1]>=height) {outOfBounds++;return &fallback;}
        return &values[p[1]*width+p[0]];
    }
    void Load(const int32_t* p, void* result, size_t size) override {
        T value{};
        if(p[0]<0 || p[1]<0 || unsigned(p[0])>=width || unsigned(p[1])>=height) outOfBounds++;
        else value=values[p[1]*width+p[0]];
        std::memcpy(result,&value,std::min(sizeof(T),size));
    }
    void Sample(SamplerState, const float*, void* result, size_t size) override {outOfBounds++;std::memset(result,0,size);}
    void SampleLevel(SamplerState, const float*, float, void* result, size_t size) override {outOfBounds++;std::memset(result,0,size);}
};

extern "C" __declspec(dllexport)
int runDistantTerrainSurfaceCpu(float* uniform, float* output, float* input, float* depth, float* motion,
        float* protection, float* farColor, float* farDepth, float* farMetadata, int width, int height,
        int renderWidth, int renderHeight, int distantWidth, int distantHeight) {
    static_assert(sizeof(DistantParams_natural_0)<=544,"CPU parameter layout exceeds serialized buffer");
    static_assert(offsetof(DistantParams_natural_0,fogExposureAddress_0)==528,"CPU address offset drift");
    DistantParams_natural_0 params{};std::memcpy(&params,uniform,sizeof(params));
    int errors=0;
    MemoryTexture<Vector<float,4>> out(output,width,height,errors), color(input,width,height,errors);
    MemoryTexture<float> z(depth,renderWidth,renderHeight,errors);
    MemoryTexture<Vector<float,4>> protect(protection,renderWidth,renderHeight,errors);
    MemoryTexture<Vector<float,2>> mv(motion,renderWidth,renderHeight,errors);
    MemoryTexture<Vector<float,4>> dhColor(farColor,distantWidth,distantHeight,errors);
    MemoryTexture<float> dhDepth(farDepth,distantWidth,distantHeight,errors);
    MemoryTexture<Vector<float,4>> dhMetadata(farMetadata?farMetadata:farColor,distantWidth,distantHeight,errors);
    GlobalParams_0 globals{};
    globals.resultColor_0.texture=&out;globals.rtColor_0.texture=&color;
    globals.rtDepth_0.texture=&z;globals.rtMotion_0.texture=&mv;globals.rtProtection_0.texture=&protect;
    globals.distantColor_0.texture=&dhColor;globals.distantDepth_0.texture=&dhDepth;
    globals.distantSurfaceMetadata_0.texture=&dhMetadata;
    globals.parameters_0=&params;
    DispatchMode_0 mode{};globals.mode_0=&mode;
    ComputeVaryingInput dispatch{};
    dispatch.endGroupID={unsigned((width+7)/8),unsigned((height+7)/8),1u};
    main_0(&dispatch,nullptr,&globals);
    mode.guides_0=1;
    dispatch.endGroupID={unsigned((renderWidth+7)/8),unsigned((renderHeight+7)/8),1u};
    main_0(&dispatch,nullptr,&globals);
    return errors;
}

extern "C" __declspec(dllexport)
int runDistantTerrainInterfaceCpu(float* uniform, float* output, float* input, float* depth, float* motion,
        float* protection, float* farColor, float* farDepth, int width, int height,
        int renderWidth, int renderHeight, int distantWidth, int distantHeight) {
    return runDistantTerrainSurfaceCpu(uniform,output,input,depth,motion,protection,farColor,farDepth,nullptr,
            width,height,renderWidth,renderHeight,distantWidth,distantHeight);
}

// Existing scalar fixture callers retain their C ABI; expand 0/1 only at this test seam.
extern "C" __declspec(dllexport)
int runDistantTerrainCpu(float* uniform, float* output, float* input, float* depth, float* motion,
        float* protection, float* farColor, float* farDepth, int width, int height,
        int renderWidth, int renderHeight, int distantWidth, int distantHeight) {
    std::vector<float> interfaceValues(size_t(renderWidth)*renderHeight*4, 0.0f);
    for (size_t i=0;i<size_t(renderWidth)*renderHeight;++i) interfaceValues[i*4+3]=protection[i];
    return runDistantTerrainInterfaceCpu(uniform,output,input,depth,motion,interfaceValues.data(),farColor,farDepth,
            width,height,renderWidth,renderHeight,distantWidth,distantHeight);
}
