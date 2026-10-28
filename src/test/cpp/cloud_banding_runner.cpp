// CPU implementation of the GPU's repeat/trilinear RGBA8 texture semantics.
// Density, shape, lighting and integration remain generated production Slang.
#include "cloud_generated.cpp"
#include <cmath>
#include <cstring>

class CloudTexture final : public ITexture {
    const unsigned char* data;

public:
    explicit CloudTexture(const unsigned char* pixels) : data(pixels) {}

    TextureDimensions GetDimensions(int = -1) override {
        TextureDimensions dimensions = {};
        dimensions.width = dimensions.height = dimensions.depth = 64;
        dimensions.numberOfLevels = 1;
        dimensions.shape = SLANG_TEXTURE_3D;
        return dimensions;
    }

    void Load(const int32_t* position, void* destination, size_t bytes) override {
        float color[4];
        const unsigned char* pixel = data + (((position[2] & 63) * 64
                + (position[1] & 63)) * 64 + (position[0] & 63)) * 4;
        for (int channel = 0; channel < 4; ++channel) color[channel] = pixel[channel] / 255.0f;
        std::memcpy(destination, color, bytes);
    }

    void Sample(SamplerState sampler, const float* position, void* destination, size_t bytes) override {
        SampleLevel(sampler, position, 0, destination, bytes);
    }

    void SampleLevel(SamplerState, const float* position, float, void* destination, size_t bytes) override {
        float x = position[0] * 64 - 0.5f;
        float y = position[1] * 64 - 0.5f;
        float z = position[2] * 64 - 0.5f;
        int ix = int(std::floor(x)), iy = int(std::floor(y)), iz = int(std::floor(z));
        float fraction[3] = {x - ix, y - iy, z - iz};
        float result[4] = {};
        for (int dz = 0; dz < 2; ++dz) {
            for (int dy = 0; dy < 2; ++dy) {
                for (int dx = 0; dx < 2; ++dx) {
                    float weight = (dx ? fraction[0] : 1 - fraction[0])
                            * (dy ? fraction[1] : 1 - fraction[1])
                            * (dz ? fraction[2] : 1 - fraction[2]);
                    const unsigned char* pixel = data + ((((iz + dz) & 63) * 64
                            + ((iy + dy) & 63)) * 64 + ((ix + dx) & 63)) * 4;
                    for (int channel = 0; channel < 4; ++channel)
                        result[channel] += weight * pixel[channel] / 255.0f;
                }
            }
        }
        std::memcpy(destination, result, bytes);
    }
};

extern "C" __declspec(dllexport) void runCloudImage(const unsigned char* noise, float* output,
        int width, int height, float cameraY, int frame, int referenceBudget,
        float coverage, float vertical) {
    CloudTexture texture(noise);
    Vector<float, 4> parameters[3] = {
        {float(width), float(height), vertical, float(referenceBudget)},
        {100.0f, cameraY, 100.0f, float(frame)},
        {coverage, 0.0f, 0.0f, 0.0f}
    };
    GlobalParams_0 globals = {};
    globals.results_0.data = reinterpret_cast<Vector<float, 4>*>(output);
    globals.results_0.count = size_t(width) * height;
    globals.config_0.data = parameters;
    globals.config_0.count = 3;
    globals.volumeCloudNoise_0.texture_0.texture = &texture;
    ComputeVaryingInput dispatch = {};
    dispatch.endGroupID = {unsigned(width), unsigned(height), 1};
    cloudBandingTest(&dispatch, nullptr, &globals);
}
