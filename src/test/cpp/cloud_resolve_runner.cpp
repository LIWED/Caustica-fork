// Execute complete 8x8 dispatch groups, including ragged edges.
#include "resolve.cpp"
#include <cassert>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <vector>

using Color = Vector<float, 4>;
struct Image final : IRWTexture {
    unsigned w, h;
    std::vector<Color> pixels;
    int reads = 0;
    float lastU = 0;
    Image(unsigned width, unsigned height, Color c) : w(width), h(height), pixels(w*h,c) {}
    TextureDimensions GetDimensions(int) override { return {}; }
    void* refAt(const uint32_t* p) override {
        assert(p[0] < w && p[1] < h);
        return &pixels[p[1]*w+p[0]];
    }
    void Load(const int32_t* p, void* out, size_t bytes) override {
        std::memcpy(out, refAt(reinterpret_cast<const uint32_t*>(p)), bytes);
    }
    void Sample(SamplerState, const float*, void*, size_t) override { assert(false); }
    void SampleLevel(SamplerState, const float* uv, float, void* out, size_t bytes) override {
        assert(uv[0] > 0 && uv[1] > 0 && uv[0] < 1 && uv[1] < 1);
        ++reads;
        lastU = uv[0];
        // The history fixture is spatially uniform.
        std::memcpy(out, &pixels[0], bytes);
    }
};

int main() {
    static_assert(sizeof(CloudScreenPush_0) == 32);
    for (unsigned phase = 0; phase < 4; ++phase) {
        for (unsigned w : {1u, 8u, 17u}) for (unsigned h : {1u, 6u, 13u}) {
            unsigned a=(w+1)/2, b=(h+1)/2;
            Image blocks(a,b,{0.6f,0.4f,0.2f,0.45f}), distance(a,b,{300,1,0,0});
            Image output(w,h,{0,0,0,1}), history(w,h,{0,0,0,-128});
            WorldPush_natural_0 frame = {};
            frame.frameIndex_0 = phase;
            auto& inv=frame.invViewProj_0.data_0;
            inv[0].x=inv[1].y=inv[3].z=1;
            inv[2].w=inv[3].w=0.5f;
            auto& prev=frame.prevViewProj_0.data_0;
            prev[0].x=prev[1].y=prev[2].w=1;
            CloudScreenPush_0 pc = {};
            pc.size_0={w,h};
            GlobalParams_0 g = {};
            g.screenPc_0=&pc;
            g.frames_0.data=&frame;
            g.frames_0.count=1;
            g.cloudBlocks_0.texture=&blocks;
            g.cameraCloud_0.texture=&output;
            g.cloudDistances_0.texture=&distance;
            g.previousCloud_0.texture_0.texture=&history;
            ComputeVaryingInput dispatch = {};
            dispatch.endGroupID={(w+7)/8,(h+7)/8,1};
            auto run=[&](){ probeResolve(&dispatch,nullptr,&g); };
            run();
            assert(history.reads==0);
            for (auto c:output.pixels) assert(std::abs(c.w-0.45f)<1e-5f);
            if (w==17 && h==13) {
                // A single bad block must not flash at the exact phase.
                auto& hot=blocks.pixels[3*a+4];
                hot.x=4.6f;
                run();
                for (auto c:output.pixels) assert(c.x<3.0f);
                hot.x=0.6f;
            }
            if (w<8 || h<6) continue;
            pc.valid_0=1;
            blocks.pixels[0].w=-1;
            for (unsigned y=0;y<2;y++) for(unsigned x=0;x<2;x++) output.pixels[y*w+x].w=-128;
            run();
            assert(history.reads>0);
            for (unsigned y=0;y<h;y++) for(unsigned x=0;x<w;x++)
                assert(std::abs(output.pixels[y*w+x].w-((x<2&&y<2)?-128.f:0.45f))<1e-5f);
            blocks.pixels.back().x=0.95f;
            history.pixels[0]={10,10,10,0.45f};
            run();
            assert(output.pixels[(h-2)*w+w-2].x>0.61f);
            for (auto c:output.pixels) assert(c.x<0.972f);
            // For a fixed interior pixel, camera translation and wind must
            // move the lookup in the projected direction. Ignore the other
            // pixels so dispatch order cannot affect this check.
            for (auto& pixel:output.pixels) pixel.w=-128;
            auto& center=output.pixels[(h/2)*w+w/2];
            center.w=1;
            run();
            float still=history.lastU;
            assert(std::abs(still-(w/2+0.5f)/w)<1e-5f);
            frame.camDelta_0.x=1;
            run();
            assert(history.lastU>still);
            frame.camDelta_0.x=0;
            pc.elapsed_0=0.1f;
            frame.cloudAnchor_0.w=1;
            run();
            assert(history.lastU>still);
            if (w == 17 && h == 13) {
                // The sampled ray missed, but adjacent cloudy cells still
                // contribute to this pixel. Their motion must follow the wind.
                auto k = (h/4)*a + w/4;
                auto saved = blocks.pixels[k];
                auto location = distance.pixels[k];
                blocks.pixels[k] = {0,0,0,1};
                distance.pixels[k] = {0,0,0,0};
                history.reads = 0;
                run();
                assert(history.reads == 1 && history.lastU > still);
                frame.camDelta_0.x = -1;
                run();
                assert(history.lastU < still);
                frame.camDelta_0.x = 0;
                // A genuine clear region must not look up cloud history.
                auto savedBlocks = blocks.pixels;
                for (auto& pixel : blocks.pixels) pixel = {0,0,0,1};
                history.reads = 0;
                run();
                assert(history.reads == 0 && center.w == 1);
                blocks.pixels = savedBlocks;
                blocks.pixels[k] = saved;
                distance.pixels[k] = location;
            }
            pc.previousJitter_0.x=0.4f;
            run();
            assert(history.lastU<still);
            history.pixels[0].w=0.99f;
            run();
            assert(std::abs(center.w-0.45f)<1e-5f);
            history.reads=0;
            prev[2].w=-1;
            run();
            assert(history.reads==0);
        }
    }
    std::puts("PASS cloud resolve: 36 size/phase cases, clipping, invalid history, clamping, motion, jitter, wind and cuts");
}
