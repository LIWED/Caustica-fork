package dev.comfyfluffy.caustica.client;

import com.mojang.serialization.Codec;
import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.CausticaConfig.BooleanSetting;
import dev.comfyfluffy.caustica.CausticaConfig.FloatSetting;
import dev.comfyfluffy.caustica.CausticaConfig.IntSetting;
import dev.comfyfluffy.caustica.CausticaConfig.StringSetting;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.network.chat.Component;

/**
 * Builds the {@link OptionInstance} widgets displayed on the Caustica video pages
 * (injected by {@code VideoSettingsScreenMixin}). Each option is bound straight to a {@link CausticaConfig}
 * runtime setting: the initial value is read from the current config, and the value-update listener writes
 * back through {@code set(...)} so changes take effect on the next frame.
 *
 * <p>Only settings the renderer re-reads per-frame are exposed here — toggles that would require a device or
 * buffer-pool rebuild (worker threads, OMM, max-entity capacities, PBR material flags) are intentionally
 * left to the {@code -Dcaustica.*} startup surface. DLSS-RR enablement and quality are exceptions: the render resolution
 * is queried from NGX for the chosen quality mode on every resize (see
 * {@code RtDlssRr.queryOptimalRenderSize}), and the RR feature itself is recreated live whenever
 * {@code quality} changes (see {@code RtDlssRr.ensureFeature}), so it is safe to expose here.
 */
public final class RtVideoOptions {
    private RtVideoOptions() {
    }

    // Build widgets only for the current page, so returning after a config change
    // always reflects the live values and does not allocate offscreen controls.
    public record Section(String titleKey, Supplier<OptionInstance<?>[]> build) {
        public OptionInstance<?>[] options() { return build.get(); }
    }

    public record Page(String id, Section... sections) {}
    public record Category(String id, Page... pages) {}

    private static Section section(String id, Supplier<OptionInstance<?>[]> build) {
        return new Section("caustica.options.rt.section." + id, build);
    }

    public static final List<Category> CATEGORIES = List.of(
            new Category("rendering",
                new Page("render",
                    section("rays", () -> new OptionInstance<?>[] {
                            spp(), maxBounces(), checkerboardDiffuseGi()
                    }),
                    section("scene", () -> new OptionInstance<?>[] {
                            entities(), particles()
                    }),
                    section("terrain", () -> new OptionInstance<?>[] {
                            distantHorizons(), distantRayTracing(), distantLowResolution()
                    })),
                new Page("dlss",
                    section("rr", () -> new OptionInstance<?>[] {
                            dlssRrEnabled(), dlssQuality(), dlssPreset()
                    }),
                    section("fg", () -> new OptionInstance<?>[] {
                            fgEnabled(), fgFramePacing(), reflexMode()
                    })),
                new Page("light",
                    section("surface", () -> new OptionInstance<?>[] {
                            fogFactor("ambientLight", CausticaConfig.Rt.Composite.AMBIENT_LIGHT, 300),
                            fogFactor("directLight", CausticaConfig.Rt.Composite.DIRECT_LIGHT, 300)
                    }),
                    section("bounce", () -> new OptionInstance<?>[] {
                            fogFactor("indirectLight", CausticaConfig.Rt.Composite.INDIRECT_LIGHT, 300),
                            fogFactor("emissiveLight", CausticaConfig.Rt.Composite.EMISSIVE_LIGHT, 300)
                    })),
                new Page("display",
                    section("ev", () -> new OptionInstance<?>[] {
                            exposureMode(), manualEv()
                    }),
                    section("hdr", () -> new OptionInstance<?>[] {
                            hdrEnabled(), hdrPaperWhite(), hdrPeak()
                    })),
                new Page("camera",
                    section("lens", () -> new OptionInstance<?>[] {
                            zoomFactor(), motionBlur(), motionBlurStrength()
                    }),
                    section("bloom", () -> new OptionInstance<?>[] {
                            bloom(), bloomStrength(), bloomQuality()
                    }),
                    section("focus", () -> new OptionInstance<?>[] {
                            depthOfField(), depthOfFieldMode(), depthOfFieldFocusDistance(),
                            depthOfFieldStrength(), depthOfFieldQuality(), depthOfFieldForegroundQuality()
                    })),
                new Page("materials",
                    section("pom", () -> new OptionInstance<?>[] {
                            parallax(), parallaxDepth(), cutoutCoverage(), opacityMicromap()
                    }),
                    section("sss", () -> new OptionInstance<?>[] {
                            sss(), sssStrength(), sssQuality()
                    }))),
            new Category("atmosphere",
                new Page("weather",
                    section("rain", () -> new OptionInstance<?>[] {
                            bool("caustica.options.rt.dryBiomeRain", CausticaConfig.Rt.Composite.DRY_BIOME_RAIN),
                            cloudPercent("caustica.options.rt.stormFlash", CausticaConfig.Rt.Composite.STORM_FLASH),
                            bool("caustica.options.rt.variableClouds", CausticaConfig.Rt.Composite.VARIABLE_CLOUDS),
                            bool("caustica.options.rt.cloudLayerWeather", CausticaConfig.Rt.Composite.CLOUD_LAYER_WEATHER),
                            clearingSeconds(),
                            bool("caustica.options.rt.parallelRainColumns", CausticaConfig.Rt.Composite.PARALLEL_RAIN_COLUMNS),
                            cloudPercent("caustica.options.rt.rainBreakRays", CausticaConfig.Rt.Composite.RAIN_BREAK_RAYS)
                    }),
                    section("sun", () -> new OptionInstance<?>[] {
                            cloudPercent("caustica.options.rt.dayContrast", CausticaConfig.Rt.Composite.DAY_CONTRAST),
                            cloudPercent("caustica.options.rt.sunGlare", CausticaConfig.Rt.Composite.SUN_GLARE),
                            sunSize(),
                            cloudPercent("caustica.options.rt.skyBlue", CausticaConfig.Rt.Composite.SKY_BLUE)
                    }),
                    section("twilight", () -> new OptionInstance<?>[] {
                            sunsetHalo(),
                            fogFactor("sunsetWidth", CausticaConfig.Rt.Composite.SUNSET_WIDTH, 20, 130),
                            fogFactor("moonGlow", CausticaConfig.Rt.Composite.MOON_GLOW, 200),
                            fogFactor("starTwinkle", CausticaConfig.Rt.Composite.STAR_TWINKLE, 200)
                    })),
                new Page("clouds",
                    section("coverage", () -> new OptionInstance<?>[] {
                            planarClouds(), cloudMode(), cloudType(), cloudCoverage(), cloudDensity(),
                            cloudSpeed()
                    }),
                    section("quality", () -> new OptionInstance<?>[] {
                            fogBlocks("cloudHeightOffset", CausticaConfig.Rt.Composite.CLOUD_HEIGHT_OFFSET, -64, 512),
                            fogBlocks("cloudDistance", CausticaConfig.Rt.Composite.CLOUD_DISTANCE, 512, 16384),
                            cloudLayers(), cloudQuality(), cloudSamples(),
                            bool("caustica.options.rt.cloudFarDetail", CausticaConfig.Rt.Composite.CLOUD_FAR_DETAIL)
                    })),
                new Page("shape",
                    section("shape", () -> new OptionInstance<?>[] {
                            bool("caustica.options.rt.cloudProfiles", CausticaConfig.Rt.Composite.CLOUD_PROFILES),
                            bool("caustica.options.rt.cloudStratocumulus", CausticaConfig.Rt.Composite.CLOUD_STRATOCUMULUS),
                            bool("caustica.options.rt.cloudUpper", CausticaConfig.Rt.Composite.CLOUD_UPPER),
                            cloudPercent("caustica.options.rt.cloudSoftness", CausticaConfig.Rt.Composite.CLOUD_SOFTNESS),
                            cloudPercent("caustica.options.rt.cloudRelief", CausticaConfig.Rt.Composite.CLOUD_RELIEF),
                            cloudPercent("caustica.options.rt.cloudTowers", CausticaConfig.Rt.Composite.CLOUD_TOWERS),
                            cloudPercent("caustica.options.rt.cloudFractus", CausticaConfig.Rt.Composite.CLOUD_FRACTUS),
                            cloudPercent("caustica.options.rt.cloudShear", CausticaConfig.Rt.Composite.CLOUD_SHEAR),
                            cloudPercent("caustica.options.rt.cloudMiddle", CausticaConfig.Rt.Composite.CLOUD_MIDDLE),
                            cloudPercent("caustica.options.rt.cloudCirrus", CausticaConfig.Rt.Composite.CLOUD_CIRRUS),
                            bool("caustica.options.rt.cloudSculptedEdges", CausticaConfig.Rt.Composite.CLOUD_SCULPTED_EDGES)
                    }),
                    section("volumes", () -> new OptionInstance<?>[] {
                            bool("caustica.options.rt.cloudVoxelTower", CausticaConfig.Rt.Composite.CLOUD_VOXEL_TOWER),
                            cloudModel(),
                            bool("caustica.options.rt.cloudGroups", CausticaConfig.Rt.Composite.CLOUD_GROUPS),
                            bool("caustica.options.rt.cloudMultipleTowers", CausticaConfig.Rt.Composite.CLOUD_MULTIPLE_TOWERS),
                            bool("caustica.options.rt.cloudWeather", CausticaConfig.Rt.Composite.CLOUD_WEATHER),
                            bool("caustica.options.rt.cloudDistanceSkip", CausticaConfig.Rt.Composite.CLOUD_DISTANCE_SKIP)
                    })),
                new Page("shadows",
                    section("cloudLight", () -> new OptionInstance<?>[] {
                            cloudPercent("caustica.options.rt.cloudSunlight", CausticaConfig.Rt.Composite.CLOUD_SUNLIGHT),
                            bool("caustica.options.rt.cloudPhiFwd", CausticaConfig.Rt.Composite.CLOUD_PHI_FWD),
                            bool("caustica.options.rt.cloudBoundary", CausticaConfig.Rt.Composite.CLOUD_BOUNDARY),
                            cloudPercent("caustica.options.rt.cloudDiffuse", CausticaConfig.Rt.Composite.CLOUD_DIFFUSE),
                            cloudPercent("caustica.options.rt.cloudSilver", CausticaConfig.Rt.Composite.CLOUD_SILVER),
                            cloudPercent("caustica.options.rt.cloudWarmth", CausticaConfig.Rt.Composite.CLOUD_WARMTH)
                    }),
                    section("cloudShadows", () -> new OptionInstance<?>[] {
                            bool("caustica.options.rt.cloudShadowCache", CausticaConfig.Rt.Composite.CLOUD_SHADOW_CACHE),
                            cloudPercent("caustica.options.rt.cloudShadowStrength", CausticaConfig.Rt.Composite.CLOUD_SHADOW_STRENGTH),
                            cloudPercent("caustica.options.rt.cloudLayerShadow", CausticaConfig.Rt.Composite.CLOUD_LAYER_SHADOW),
                            cloudPercent("caustica.options.rt.cloudGapRays", CausticaConfig.Rt.Composite.CLOUD_GAP_RAYS),
                            bool("caustica.options.rt.cloudLightVolume", CausticaConfig.Rt.Composite.CLOUD_LIGHT_VOLUME)
                    })),
                new Page("fog",
                    section("fog", () -> new OptionInstance<?>[] {
                            airFog(), airFogStrength(), airFogVisibility(), airFogBase(),
                            fogFactor("airFogDepth", CausticaConfig.Rt.Composite.AIR_FOG_DEPTH, 300),
                            fogFactor("airFogAmbient", CausticaConfig.Rt.Composite.AIR_FOG_AMBIENT, 200),
                            fogQuality("airFogQuality", CausticaConfig.Rt.Composite.AIR_FOG_QUALITY),
                            airFogIndirectQuality()
                    }),
                    section("time", () -> new OptionInstance<?>[] {
                            airFogMorning(), airFogNoon(), airFogEvening(), airFogNight(), airFogRain(),
                            airFogThunder()
                    })),
                new Page("shafts",
                    section("beams", () -> new OptionInstance<?>[] {
                            volumetricLight(),
                            fogFactor("shaftStrength", CausticaConfig.Rt.Composite.SHAFT_STRENGTH, 400),
                            fogFactor("shaftWarmth", CausticaConfig.Rt.Composite.SHAFT_WARMTH, 100),
                            fogBlocks("shaftDistance", CausticaConfig.Rt.Composite.SHAFT_DISTANCE, 32, 512),
                            fogFactor("shaftFocus", CausticaConfig.Rt.Composite.SHAFT_FOCUS, 90),
                            fogFactor("shaftCloudContrast", CausticaConfig.Rt.Composite.SHAFT_CLOUD_CONTRAST, 300),
                            volumetricAbsorption()
                    }),
                    section("mist", () -> new OptionInstance<?>[] {
                            airFogLowLayer(), airFogLayerStrength(), airFogLayerHeight(), airFogLayerThickness(),
                            airFogShelter()
                    }),
                    section("patch", () -> new OptionInstance<?>[] {
                            airFogPatches(), airFogPatchStrength(), airFogPatchScale(), airFogPatchSpeed()
                    }))),
            new Category("optics",
                new Page("water",
                    section("water", () -> new OptionInstance<?>[] {
                            waterSystem(), waterTransparency(),
                            bool("caustica.options.rt.waterHeightCache", CausticaConfig.Rt.Composite.WATER_HEIGHT_CACHE),
                            waterMode("waterIndirect", CausticaConfig.Rt.Composite.WATER_INDIRECT, List.of(0, 1, 2)),
                            bool("caustica.options.rt.water05Ripples", CausticaConfig.Rt.Composite.WATER_V05_RIPPLES),
                            waterMode("water05Caustics", CausticaConfig.Rt.Composite.WATER_V05_CAUSTICS, List.of(0, 1, 2)),
                            fogFactor("waterGlitter", CausticaConfig.Rt.Composite.WATER_GLITTER, 200),
                            fogFactor("hpWaterFoam", CausticaConfig.Rt.Composite.HPWATER_FOAM, 200)
                    }),
                    section("waves", () -> new OptionInstance<?>[] {
                            waterWaves(), waterWaveStrength(),
                            fogFactor("waterWaveDensity", CausticaConfig.Rt.Composite.WATER_WAVE_DENSITY, 200),
                            fogFactor("waterWaveHeave", CausticaConfig.Rt.Composite.WATER_WAVE_HEAVE, 250),
                            fogFactor("hpWaterRippleStrength", CausticaConfig.Rt.Composite.HPWATER_RIPPLE_STRENGTH, 200)
                    })),
                new Page("underwater",
                    section("underwater", () -> new OptionInstance<?>[] {
                            waterFog(), waterFogStrength(),
                            fogQuality("waterFogQuality", CausticaConfig.Rt.Composite.WATER_FOG_QUALITY),
                            fogFactor("waterFogTurquoise", CausticaConfig.Rt.Composite.WATER_FOG_TURQUOISE, 100),
                            fogFactor("waterShaftStrength", CausticaConfig.Rt.Composite.WATER_SHAFT_STRENGTH, 300)
                    }),
                    section("caustics", () -> new OptionInstance<?>[] {
                            hpWaterCausticMode(),
                            fogFactor("hpWaterCausticStrength", CausticaConfig.Rt.Composite.HPWATER_CAUSTIC_STRENGTH, 200),
                            fogFactor("hpWaterDispersion", CausticaConfig.Rt.Composite.HPWATER_DISPERSION, 200),
                            hpWaterCausticDepth()
                    })),
                new Page("psr",
                    section("mirror", () -> new OptionInstance<?>[] {
                            mirrorPsr(), multiMirrorPsr(), psrMirrorLimit(), emissivePsr()
                    }),
                    section("glass", () -> new OptionInstance<?>[] {
                            directGlassPsr(), flatGlassOptics(), glassTirPsr(), glassDisocclusionMask()
                    }),
                    section("experimental", () -> new OptionInstance<?>[] {
                            glassPsr(), transmittedMirrorPsr(), glassWedgePsr(), glassEdgeFallback()
                    })),
                new Page("debug",
                    section("diagnostics", () -> new OptionInstance<?>[] {
                            debugView(), rrResetEveryFrame()
                    })))
    );

    public static List<Section> runtimeSections() {
        return CATEGORIES.stream().flatMap(c -> java.util.Arrays.stream(c.pages()))
                .flatMap(p -> java.util.Arrays.stream(p.sections())).toList();
    }

    /** Flat view retained for callers that do not display group headings. */
    public static OptionInstance<?>[] runtimeOptions() {
        return runtimeSections().stream()
                .flatMap(section -> java.util.Arrays.stream(section.options()))
                .toArray(OptionInstance<?>[]::new);
    }

    private static OptionInstance<String> exposureMode() {
        StringSetting setting = CausticaConfig.Rt.Exposure.MODE;
        return new OptionInstance<>(
            "caustica.options.rt.exposureMode",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.exposureMode.tooltip")),
            // CycleButton (used for Enum values) already prepends "caption: " itself (DisplayState.
            // NAME_AND_VALUE), so this must return only the value's text, not caption + value again.
            (caption, value) -> Component.translatable("caustica.options.rt.exposureMode." + value),
            new OptionInstance.Enum<>(List.of("auto", "manual"), Codec.STRING),
            setting.get(),
            setting::set);
    }

    private static OptionInstance<Boolean> distantHorizons() {
        return bool("caustica.options.rt.distantHorizons", CausticaConfig.Rt.Composite.DISTANT_HORIZONS);
    }
    private static OptionInstance<Boolean> distantRayTracing() {
        return bool("caustica.options.rt.distantRayTracing", CausticaConfig.Rt.Composite.DISTANT_RAY_TRACING);
    }

    private static OptionInstance<Boolean> distantLowResolution() {
        return bool("caustica.options.rt.distantLowResolution", CausticaConfig.Rt.Composite.DISTANT_LOW_RESOLUTION);
    }

    private static OptionInstance<Integer> manualEv() {
        FloatSetting setting = CausticaConfig.Rt.Exposure.MANUAL_EV;
        return new OptionInstance<>(
            "caustica.options.rt.manualEv",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.manualEv.tooltip")),
            (caption, tenths) -> {
                float ev = tenths / 10.0f;
                String sign = ev > 0.0f ? "+" : "";
                return Options.genericValueLabel(caption,
                        Component.literal(sign + String.format(Locale.ROOT, "%.1f EV", ev)));
            },
            new OptionInstance.IntRange(-50, 50),
            Math.clamp(Math.round(setting.value() * 10.0f), -50, 50),
            tenths -> setting.set(tenths / 10.0f));
    }

    private static OptionInstance<Integer> spp() {
        IntSetting setting = CausticaConfig.Rt.Composite.SPP;
        return new OptionInstance<>(
            "caustica.options.rt.spp",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.spp.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption, value),
            new OptionInstance.IntRange(1, 8),
            Math.clamp(setting.value(), 1, 8),
            setting::set);
    }

    private static OptionInstance<Integer> maxBounces() {
        IntSetting setting = CausticaConfig.Rt.Composite.MAX_BOUNCES;
        return new OptionInstance<>(
            "caustica.options.rt.maxBounces",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.maxBounces.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption, value),
            new OptionInstance.IntRange(2, 8),
            Math.clamp(setting.value(), 2, 8),
            setting::set);
    }

    private static OptionInstance<Integer> sunSize() {
        // Stored in radians via the degrees->radians sanitizer; the slider works in tenths of a degree.
        FloatSetting setting = CausticaConfig.Rt.Composite.SUN_ANGULAR_RADIUS;
        int initialTenths = Math.clamp(Math.round((float) Math.toDegrees(setting.value()) * 10.0f), 1, 50);
        return new OptionInstance<>(
            "caustica.options.rt.sunSize",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.sunSize.tooltip")),
            (caption, tenths) -> Options.genericValueLabel(caption, Component.literal(String.format("%.1f°", tenths / 10.0))),
            new OptionInstance.IntRange(1, 50),
            initialTenths,
            tenths -> setting.set(tenths / 10.0f));
    }

    private static OptionInstance<Boolean> entities() {
        return bool("caustica.options.rt.entities", CausticaConfig.Rt.Entities.ENABLED);
    }

    private static OptionInstance<Boolean> particles() {
        return bool("caustica.options.rt.particles", CausticaConfig.Rt.Entities.PARTICLES_ENABLED);
    }

    private static OptionInstance<Boolean> parallax() {
        return bool("caustica.options.rt.parallax", CausticaConfig.Rt.Composite.PARALLAX);
    }

    private static OptionInstance<Integer> parallaxDepth() {
        FloatSetting setting = CausticaConfig.Rt.Composite.PARALLAX_DEPTH;
        return new OptionInstance<>(
            "caustica.options.rt.parallaxDepth",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.parallaxDepth.tooltip")),
            (caption, percent) -> Options.genericValueLabel(caption, Component.literal(percent + "%")),
            new OptionInstance.IntRange(0, 200),
            Math.clamp(Math.round(setting.value() * 100.0f), 0, 200),
            percent -> setting.set(percent / 100.0f));
    }

    private static OptionInstance<Boolean> depthOfField() {
        return bool("caustica.options.rt.depthOfField", CausticaConfig.Rt.Composite.DEPTH_OF_FIELD);
    }

    private static OptionInstance<Boolean> sss() {
        return bool("caustica.options.rt.sss", CausticaConfig.Rt.Composite.SSS);
    }

    private static OptionInstance<Integer> sssStrength() {
        return fogFactor("sssStrength", CausticaConfig.Rt.Composite.SSS_STRENGTH, 200);
    }

    private static OptionInstance<Integer> sssQuality() {
        IntSetting setting = CausticaConfig.Rt.Composite.SSS_QUALITY;
        return new OptionInstance<>(
            "caustica.options.rt.sssQuality",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.sssQuality.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption,
                    Component.translatable("caustica.options.rt.sssQuality." + value)),
            new OptionInstance.IntRange(0, 2),
            Math.clamp(setting.value(), 0, 2),
            setting::set);
    }

    private static OptionInstance<Boolean> bloom() {
        return bool("caustica.options.rt.bloom", CausticaConfig.Rt.Composite.BLOOM);
    }

    private static OptionInstance<Integer> bloomStrength() {
        return fogFactor("bloomStrength", CausticaConfig.Rt.Composite.BLOOM_STRENGTH, 200);
    }

    private static OptionInstance<Integer> bloomQuality() {
        IntSetting setting = CausticaConfig.Rt.Composite.BLOOM_QUALITY;
        return new OptionInstance<>(
            "caustica.options.rt.bloomQuality",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.bloomQuality.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption,
                    Component.translatable("caustica.options.rt.bloomQuality." + value)),
            new OptionInstance.IntRange(0, 2),
            Math.clamp(setting.value(), 0, 2),
            setting::set);
    }

    private static OptionInstance<Boolean> motionBlur() {
        return bool("caustica.options.rt.motionBlur", CausticaConfig.Rt.Composite.MOTION_BLUR);
    }

    private static OptionInstance<Integer> motionBlurStrength() {
        FloatSetting setting = CausticaConfig.Rt.Composite.MOTION_BLUR_STRENGTH;
        return new OptionInstance<>(
            "caustica.options.rt.motionBlurStrength",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.motionBlurStrength.tooltip")),
            (caption, percent) -> Options.genericValueLabel(caption, Component.literal(percent + "%")),
            new OptionInstance.IntRange(0, 200),
            Math.clamp(Math.round(setting.value() * 100.0f), 0, 200),
            percent -> setting.set(percent / 100.0f));
    }

    private static OptionInstance<Integer> depthOfFieldMode() {
        IntSetting setting = CausticaConfig.Rt.Composite.DEPTH_OF_FIELD_MODE;
        return new OptionInstance<>(
            "caustica.options.rt.depthOfFieldMode",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.depthOfFieldMode.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption,
                    Component.translatable("caustica.options.rt.depthOfFieldMode." + value)),
            new OptionInstance.IntRange(0, 1),
            Math.clamp(setting.value(), 0, 1),
            setting::set);
    }

    private static OptionInstance<Integer> depthOfFieldFocusDistance() {
        IntSetting setting = CausticaConfig.Rt.Composite.DEPTH_OF_FIELD_FOCUS_DISTANCE;
        return new OptionInstance<>(
            "caustica.options.rt.depthOfFieldFocusDistance",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.depthOfFieldFocusDistance.tooltip")),
            (caption, blocks) -> Options.genericValueLabel(caption,
                    Component.translatable("caustica.options.rt.depthOfFieldFocusDistance.units", blocks)),
            new OptionInstance.IntRange(8, 512),
            Math.clamp(setting.value(), 8, 512),
            setting::set);
    }

    private static OptionInstance<Integer> depthOfFieldStrength() {
        FloatSetting setting = CausticaConfig.Rt.Composite.DEPTH_OF_FIELD_STRENGTH;
        return new OptionInstance<>(
            "caustica.options.rt.depthOfFieldStrength",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.depthOfFieldStrength.tooltip")),
            (caption, percent) -> Options.genericValueLabel(caption, Component.literal(percent + "%")),
            new OptionInstance.IntRange(0, 200),
            Math.clamp(Math.round(setting.value() * 100.0f), 0, 200),
            percent -> setting.set(percent / 100.0f));
    }

    private static OptionInstance<Integer> depthOfFieldQuality() {
        IntSetting setting = CausticaConfig.Rt.Composite.DEPTH_OF_FIELD_QUALITY;
        return new OptionInstance<>(
            "caustica.options.rt.depthOfFieldQuality",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.depthOfFieldQuality.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption,
                    Component.translatable("caustica.options.rt.depthOfFieldQuality." + value)),
            new OptionInstance.IntRange(0, 5),
            Math.clamp(setting.value(), 0, 5),
            setting::set);
    }

    private static OptionInstance<Integer> depthOfFieldForegroundQuality() {
        IntSetting setting = CausticaConfig.Rt.Composite.DEPTH_OF_FIELD_FOREGROUND_QUALITY;
        return new OptionInstance<>(
            "caustica.options.rt.depthOfFieldForegroundQuality",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.depthOfFieldForegroundQuality.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption,
                    Component.translatable("caustica.options.rt.depthOfFieldForegroundQuality." + value)),
            new OptionInstance.IntRange(0, 5),
            Math.clamp(setting.value(), 0, 5),
            setting::set);
    }

    private static OptionInstance<Integer> zoomFactor() {
        FloatSetting setting = CausticaConfig.Rt.Composite.ZOOM_FACTOR;
        return new OptionInstance<>(
            "caustica.options.rt.zoomFactor",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.zoomFactor.tooltip")),
            (caption, tenths) -> Options.genericValueLabel(caption,
                    Component.literal(String.format(Locale.ROOT, "%.1f×", tenths / 10.0f))),
            new OptionInstance.IntRange(10, 80),
            Math.clamp(Math.round(setting.value() * 10.0f), 10, 80),
            tenths -> setting.set(tenths / 10.0f));
    }

    private static OptionInstance<Integer> waterSystem() {
        return waterMode("waterSystem", CausticaConfig.Rt.Composite.WATER_SYSTEM,
                List.of(CausticaConfig.Rt.Composite.WATER_CLASSIC, CausticaConfig.Rt.Composite.WATER_HP,
                        CausticaConfig.Rt.Composite.WATER_V05));
    }

    private static OptionInstance<Integer> hpWaterCausticMode() {
        return waterMode("hpWaterCausticMode", CausticaConfig.Rt.Composite.HPWATER_CAUSTIC_MODE, List.of(0, 1));
    }

    private static OptionInstance<Integer> hpWaterCausticDepth() {
        IntSetting setting = CausticaConfig.Rt.Composite.HPWATER_CAUSTIC_DEPTH;
        return new OptionInstance<>(
            "caustica.options.rt.hpWaterCausticDepth",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.hpWaterCausticDepth.tooltip")),
            (caption, blocks) -> Options.genericValueLabel(caption,
                    Component.translatable("caustica.options.rt.hpWaterCausticDepth.value", blocks)),
            new OptionInstance.IntRange(12, 96),
            Math.clamp(setting.value(), 12, 96),
            setting::set);
    }

    private static OptionInstance<Integer> waterMode(String name, IntSetting setting, List<Integer> modes) {
        String key = "caustica.options.rt." + name;
        return new OptionInstance<>(key,
            OptionInstance.cachedConstantTooltip(Component.translatable(key + ".tooltip")),
            (caption, value) -> Component.translatable(key + "." + value),
            new OptionInstance.Enum<>(modes, Codec.INT), setting.value(), setting::set);
    }

    private static OptionInstance<Boolean> waterWaves() {
        return bool("caustica.options.rt.waterWaves", CausticaConfig.Rt.Composite.WATER_WAVES);
    }

    private static OptionInstance<Integer> waterWaveStrength() {
        FloatSetting setting = CausticaConfig.Rt.Composite.WATER_WAVE_STRENGTH;
        return new OptionInstance<>(
            "caustica.options.rt.waterWaveStrength",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.waterWaveStrength.tooltip")),
            (caption, percent) -> Options.genericValueLabel(caption, Component.literal(percent + "%")),
            new OptionInstance.IntRange(0, 200),
            Math.clamp(Math.round(setting.value() * 100.0f), 0, 200),
            percent -> setting.set(percent / 100.0f));
    }

    private static OptionInstance<Boolean> waterFog() {
        return bool("caustica.options.rt.waterFog", CausticaConfig.Rt.Composite.WATER_FOG);
    }

    private static OptionInstance<Integer> waterFogStrength() {
        FloatSetting setting = CausticaConfig.Rt.Composite.WATER_FOG_STRENGTH;
        return new OptionInstance<>(
            "caustica.options.rt.waterFogStrength",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.waterFogStrength.tooltip")),
            (caption, percent) -> Options.genericValueLabel(caption, Component.literal(percent + "%")),
            new OptionInstance.IntRange(0, 200),
            Math.clamp(Math.round(setting.value() * 100.0f), 0, 200),
            percent -> setting.set(percent / 100.0f));
    }

    private static OptionInstance<Integer> waterTransparency() {
        FloatSetting setting = CausticaConfig.Rt.Composite.WATER_TRANSPARENCY;
        return new OptionInstance<>(
            "caustica.options.rt.waterTransparency",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.waterTransparency.tooltip")),
            (caption, percent) -> Options.genericValueLabel(caption, Component.literal(percent + "%")),
            new OptionInstance.IntRange(0, 200),
            Math.clamp(Math.round(setting.value() * 100.0f), 0, 200),
            percent -> setting.set(percent / 100.0f));
    }

    private static OptionInstance<Boolean> airFog() {
        return bool("caustica.options.rt.airFog", CausticaConfig.Rt.Composite.AIR_FOG);
    }

    private static OptionInstance<Integer> airFogStrength() {
        FloatSetting setting = CausticaConfig.Rt.Composite.AIR_FOG_STRENGTH;
        return new OptionInstance<>(
            "caustica.options.rt.airFogStrength",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.airFogStrength.tooltip")),
            (caption, percent) -> Options.genericValueLabel(caption, Component.literal(percent + "%")),
            new OptionInstance.IntRange(0, 200),
            Math.clamp(Math.round(setting.value() * 100.0f), 0, 200),
            percent -> setting.set(percent / 100.0f));
    }

    /**
     * Percent-labelled option over one of the fog factors shared by the CPU air profile.
     */
    private static OptionInstance<Integer> fogFactor(String key, FloatSetting setting, int maxPercent) {
        return fogFactor(key, setting, 0, maxPercent);
    }

    private static OptionInstance<Integer> fogFactor(String key, FloatSetting setting, int minPercent, int maxPercent) {
        return new OptionInstance<>(
            "caustica.options.rt." + key,
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt." + key + ".tooltip")),
            (caption, percent) -> Options.genericValueLabel(caption, Component.literal(percent + "%")),
            new OptionInstance.IntRange(minPercent, maxPercent),
            Math.clamp(Math.round(setting.value() * 100.0f), minPercent, maxPercent),
            percent -> setting.set(percent / 100.0f));
    }

    private static OptionInstance<Integer> airFogBase() {
        return fogFactor("airFogBase", CausticaConfig.Rt.Composite.AIR_FOG_BASE, 400);
    }

    private static OptionInstance<Integer> airFogRain() {
        return fogFactor("airFogRain", CausticaConfig.Rt.Composite.AIR_FOG_RAIN, 400);
    }

    private static OptionInstance<Integer> airFogThunder() {
        return fogFactor("airFogThunder", CausticaConfig.Rt.Composite.AIR_FOG_THUNDER, 400);
    }

    private static OptionInstance<Integer> airFogMorning() {
        return fogFactor("airFogMorning", CausticaConfig.Rt.Composite.AIR_FOG_MORNING, 300);
    }

    private static OptionInstance<Integer> airFogNoon() {
        return fogFactor("airFogNoon", CausticaConfig.Rt.Composite.AIR_FOG_NOON, 150);
    }

    private static OptionInstance<Integer> airFogEvening() {
        return fogFactor("airFogEvening", CausticaConfig.Rt.Composite.AIR_FOG_EVENING, 300);
    }

    private static OptionInstance<Integer> airFogNight() {
        return fogFactor("airFogNight", CausticaConfig.Rt.Composite.AIR_FOG_NIGHT, 300);
    }

    private static OptionInstance<Integer> airFogVisibility() {
        return fogBlocks("airFogVisibility", CausticaConfig.Rt.Composite.AIR_FOG_VISIBILITY, 64, 4096);
    }

    private static OptionInstance<Boolean> airFogLowLayer() {
        return bool("caustica.options.rt.airFogLowLayer", CausticaConfig.Rt.Composite.AIR_FOG_LOW_LAYER);
    }

    private static OptionInstance<Integer> airFogLayerStrength() {
        return fogFactor("airFogLayerStrength", CausticaConfig.Rt.Composite.AIR_FOG_LAYER_STRENGTH, 200);
    }

    private static OptionInstance<Integer> airFogLayerHeight() {
        return fogBlocks("airFogLayerHeight", CausticaConfig.Rt.Composite.AIR_FOG_LAYER_HEIGHT, -64, 320);
    }

    private static OptionInstance<Integer> airFogLayerThickness() {
        return fogBlocks("airFogLayerThickness", CausticaConfig.Rt.Composite.AIR_FOG_LAYER_THICKNESS, 2, 128);
    }

    private static OptionInstance<Integer> fogBlocks(String key, IntSetting setting, int min, int max) {
        return new OptionInstance<>(
            "caustica.options.rt." + key,
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt." + key + ".tooltip")),
            (caption, blocks) -> Options.genericValueLabel(caption,
                    Component.translatable("caustica.options.rt.fogBlocks", blocks)),
            new OptionInstance.IntRange(min, max),
            Math.clamp(setting.value(), min, max),
            setting::set);
    }

    private static OptionInstance<Boolean> airFogPatches() {
        return bool("caustica.options.rt.airFogPatches", CausticaConfig.Rt.Composite.AIR_FOG_PATCHES);
    }

    private static OptionInstance<Integer> airFogIndirectQuality() {
        IntSetting setting = CausticaConfig.Rt.Composite.AIR_FOG_INDIRECT_QUALITY;
        String key = "caustica.options.rt.airFogIndirectQuality";
        return new OptionInstance<>(key,
            OptionInstance.cachedConstantTooltip(Component.translatable(key + ".tooltip")),
            (caption, value) -> Component.translatable(key + "." + value),
            new OptionInstance.Enum<>(List.of(1, 0), Codec.INT),
            setting.value(),
            setting::set);
    }

    private static OptionInstance<Integer> airFogPatchStrength() {
        return fogFactor("airFogPatchStrength", CausticaConfig.Rt.Composite.AIR_FOG_PATCH_STRENGTH, 200);
    }

    private static OptionInstance<Integer> airFogPatchScale() {
        return fogBlocks("airFogPatchScale", CausticaConfig.Rt.Composite.AIR_FOG_PATCH_SCALE, 16, 128);
    }

    private static OptionInstance<Integer> airFogPatchSpeed() {
        return fogFactor("airFogPatchSpeed", CausticaConfig.Rt.Composite.AIR_FOG_PATCH_SPEED, 200);
    }

    private static OptionInstance<Boolean> airFogShelter() {
        return bool("caustica.options.rt.airFogShelter", CausticaConfig.Rt.Composite.AIR_FOG_SHELTER);
    }

    private static OptionInstance<Integer> sunsetHalo() {
        return fogFactor("sunsetHalo", CausticaConfig.Rt.Composite.SUNSET_HALO, 200);
    }

    private static OptionInstance<Integer> fogQuality(String name, IntSetting setting) {
        String key = "caustica.options.rt." + name;
        return new OptionInstance<>(key,
            OptionInstance.cachedConstantTooltip(Component.translatable(key + ".tooltip")),
            (caption, value) -> Options.genericValueLabel(caption, Component.translatable(key + "." + value)),
            new OptionInstance.Enum<>(List.of(0, 1, 2), Codec.INT),
            setting.value(), setting::set);
    }

    private static OptionInstance<Boolean> volumetricLight() {
        return bool("caustica.options.rt.volumetricLight", CausticaConfig.Rt.Composite.VOLUMETRIC_LIGHT);
    }

    private static OptionInstance<Integer> volumetricAbsorption() {
        FloatSetting setting = CausticaConfig.Rt.Composite.VOLUMETRIC_ABSORPTION;
        return new OptionInstance<>(
            "caustica.options.rt.volumetricAbsorption",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.volumetricAbsorption.tooltip")),
            (caption, percent) -> Options.genericValueLabel(caption, Component.literal(percent + "%")),
            new OptionInstance.IntRange(0, 200),
            Math.clamp(Math.round(setting.value() * 100.0f), 0, 200),
            percent -> setting.set(percent / 100.0f));
    }

    private static OptionInstance<Boolean> planarClouds() {
        return bool("caustica.options.rt.planarClouds", CausticaConfig.Rt.Composite.PLANAR_CLOUDS);
    }

    private static OptionInstance<String> cloudMode() {
        StringSetting setting = CausticaConfig.Rt.Composite.CLOUD_MODE;
        return new OptionInstance<>(
            "caustica.options.rt.cloudMode",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.cloudMode.tooltip")),
            (caption, value) -> Component.translatable("caustica.options.rt.cloudMode." + value),
            new OptionInstance.Enum<>(List.of("planar", "volume"), Codec.STRING),
            setting.get(),
            setting::set);
    }

    private static OptionInstance<Integer> clearingSeconds() {
        IntSetting setting = CausticaConfig.Rt.Composite.CLEARING_SECONDS;
        String key = "caustica.options.rt.clearingSeconds";
        return new OptionInstance<>(key,
            OptionInstance.cachedConstantTooltip(Component.translatable(key + ".tooltip")),
            (caption, v) -> Options.genericValueLabel(caption, Component.translatable(key + ".value", v)),
            new OptionInstance.IntRange(0, 360), setting.value(), setting::set);
    }

    private static OptionInstance<Integer> cloudType() {
        IntSetting setting = CausticaConfig.Rt.Composite.CLOUD_TYPE;
        String key = "caustica.options.rt.cloudType";
        return new OptionInstance<>(key,
            OptionInstance.cachedConstantTooltip(Component.translatable(key + ".tooltip")),
            (caption, type) -> Options.genericValueLabel(caption, Component.translatable(key + "." + type)),
            new OptionInstance.Enum<>(List.of(0, 1, 2, 3, 4), Codec.INT),
            setting.value(), setting::set);
    }

    private static OptionInstance<Integer> cloudModel() {
        IntSetting setting = CausticaConfig.Rt.Composite.CLOUD_MODEL;
        String key = "caustica.options.rt.cloudModel";
        return new OptionInstance<>(key,
            OptionInstance.cachedConstantTooltip(Component.translatable(key + ".tooltip")),
            (caption, type) -> Options.genericValueLabel(caption, Component.translatable(key + "." + type)),
            new OptionInstance.Enum<>(List.of(0, 1, 2, 3, 4), Codec.INT),
            setting.value(), setting::set);
    }

    private static OptionInstance<Integer> cloudQuality() {
        IntSetting setting = CausticaConfig.Rt.Composite.CLOUD_QUALITY;
        return new OptionInstance<>(
            "caustica.options.rt.cloudQuality",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.cloudQuality.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption,
                    Component.translatable("caustica.options.rt.cloudQuality." + value)),
            new OptionInstance.IntRange(0, 2),
            Math.clamp(setting.value(), 0, 2),
            setting::set);
    }

    private static OptionInstance<Integer> cloudCoverage() {
        return cloudPercent("caustica.options.rt.cloudCoverage", CausticaConfig.Rt.Composite.CLOUD_COVERAGE);
    }

    private static OptionInstance<Integer> cloudLayers() {
        IntSetting setting = CausticaConfig.Rt.Composite.CLOUD_LAYERS;
        return new OptionInstance<>(
            "caustica.options.rt.cloudLayers",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.cloudLayers.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption, Component.literal(Integer.toString(value))),
            new OptionInstance.IntRange(1, 3),
            Math.clamp(setting.value(), 1, 3),
            setting::set);
    }

    private static OptionInstance<Integer> cloudSamples() {
        IntSetting setting = CausticaConfig.Rt.Composite.CLOUD_SAMPLES;
        return new OptionInstance<>(
            "caustica.options.rt.cloudSamples",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.cloudSamples.tooltip")),
            (caption, value) -> Options.genericValueLabel(caption, Component.literal(Integer.toString(value))),
            new OptionInstance.IntRange(8, 64),
            Math.clamp(setting.value(), 8, 64),
            setting::set);
    }

    private static OptionInstance<Integer> cloudDensity() {
        return cloudPercent("caustica.options.rt.cloudDensity", CausticaConfig.Rt.Composite.CLOUD_DENSITY);
    }

    private static OptionInstance<Integer> cloudSpeed() {
        return cloudPercent("caustica.options.rt.cloudSpeed", CausticaConfig.Rt.Composite.CLOUD_SPEED);
    }

    private static OptionInstance<Integer> cloudPercent(String key, FloatSetting setting) {
        return new OptionInstance<>(key,
            OptionInstance.cachedConstantTooltip(Component.translatable(key + ".tooltip")),
            (caption, percent) -> Options.genericValueLabel(caption, Component.literal(percent + "%")),
            new OptionInstance.IntRange(0, 200),
            Math.clamp(Math.round(setting.value() * 100.0f), 0, 200),
            percent -> setting.set(percent / 100.0f));
    }

    // NVSDK_NGX_PerfQuality_Value, ordered performance -> quality for the slider. Per NVIDIA's DLSS-RR
    // programming guide, Ray Reconstruction only supports Performance(0), Balanced(1), Quality(2),
    // Ultra-Performance(3), and DLAA(5) — Ultra Quality(4) is not a valid PerfQualityValue for RR (its
    // optimal-settings query returns a zeroed render size for it) and is deliberately excluded here.
    private static final List<Integer> DLSS_QUALITY_ORDER = List.of(3, 0, 1, 2, 5);

    private static OptionInstance<Boolean> dlssRrEnabled() {
        return bool("caustica.options.rt.dlssRr", CausticaConfig.Rt.DlssRr.ENABLED);
    }

    private static OptionInstance<Boolean> mirrorPsr() {
        return bool("caustica.options.rt.mirrorPsr", CausticaConfig.Rt.DlssRr.MIRROR_PSR);
    }

    private static OptionInstance<Boolean> multiMirrorPsr() {
        return bool("caustica.options.rt.multiMirrorPsr", CausticaConfig.Rt.DlssRr.MULTI_MIRROR_PSR);
    }

    private static OptionInstance<Integer> psrMirrorLimit() {
        IntSetting setting = CausticaConfig.Rt.DlssRr.PSR_MIRROR_LIMIT;
        String key = "caustica.options.rt.psrMirrorLimit";
        return new OptionInstance<>(key,
                OptionInstance.cachedConstantTooltip(Component.translatable(key + ".tooltip")),
                (caption, value) -> Options.genericValueLabel(caption, value),
                new OptionInstance.IntRange(1, 8), Math.clamp(setting.value(), 1, 8), setting::set);
    }

    private static OptionInstance<Boolean> emissivePsr() {
        return bool("caustica.options.rt.emissivePsr", CausticaConfig.Rt.DlssRr.EMISSIVE_PSR);
    }

    private static OptionInstance<Boolean> glassPsr() {
        return bool("caustica.options.rt.glassPsr", CausticaConfig.Rt.DlssRr.GLASS_PSR);
    }

    private static OptionInstance<Boolean> directGlassPsr() {
        return bool("caustica.options.rt.directGlassPsr", CausticaConfig.Rt.DlssRr.DIRECT_GLASS_PSR);
    }

    private static OptionInstance<Boolean> flatGlassOptics() {
        return bool("caustica.options.rt.flatGlassOptics", CausticaConfig.Rt.DlssRr.FLAT_GLASS_OPTICS);
    }

    private static OptionInstance<Boolean> transmittedMirrorPsr() {
        return bool("caustica.options.rt.transmittedMirrorPsr", CausticaConfig.Rt.DlssRr.TRANSMITTED_MIRROR_PSR);
    }

    private static OptionInstance<Boolean> glassTirPsr() {
        return bool("caustica.options.rt.glassTirPsr", CausticaConfig.Rt.DlssRr.GLASS_TIR_PSR);
    }

    private static OptionInstance<Boolean> glassWedgePsr() {
        return bool("caustica.options.rt.glassWedgePsr", CausticaConfig.Rt.DlssRr.GLASS_WEDGE_PSR);
    }

    private static OptionInstance<Boolean> glassEdgeFallback() {
        return bool("caustica.options.rt.glassEdgeFallback", CausticaConfig.Rt.DlssRr.GLASS_EDGE_FALLBACK);
    }

    private static OptionInstance<Boolean> glassDisocclusionMask() {
        return bool("caustica.options.rt.glassDisocclusionMask", CausticaConfig.Rt.DlssRr.GLASS_DISOCCLUSION_MASK);
    }

    private static OptionInstance<Boolean> rrResetEveryFrame() {
        return bool("caustica.options.rt.rrResetEveryFrame", CausticaConfig.Rt.DlssRr.RESET_HISTORY_EVERY_FRAME);
    }

    private static OptionInstance<Boolean> cutoutCoverage() {
        return bool("caustica.options.rt.cutoutCoverage", CausticaConfig.Rt.DlssRr.CUTOUT_COVERAGE);
    }

    private static OptionInstance<Boolean> opacityMicromap() {
        return bool("caustica.options.rt.omm", CausticaConfig.Rt.Omm.ENABLED);
    }

    private static OptionInstance<Integer> dlssQuality() {
        IntSetting setting = CausticaConfig.Rt.DlssRr.QUALITY;
        int initialQuality = DLSS_QUALITY_ORDER.contains(setting.value()) ? setting.value() : 0;
        int initialPosition = DLSS_QUALITY_ORDER.indexOf(initialQuality);
        return new OptionInstance<>(
            "caustica.options.rt.dlssQuality",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.dlssQuality.tooltip")),
            (caption, position) -> Options.genericValueLabel(caption,
                    Component.translatable("caustica.options.rt.dlssQuality." + DLSS_QUALITY_ORDER.get(position))),
            new OptionInstance.IntRange(0, DLSS_QUALITY_ORDER.size() - 1),
            initialPosition,
            position -> setting.set(DLSS_QUALITY_ORDER.get(position)));
    }

    private static OptionInstance<String> dlssPreset() {
        IntSetting setting = CausticaConfig.Rt.DlssRr.PRESET;
        String initial = switch (setting.value()) {
            case 4 -> "d";
            case 5 -> "e";
            case 6 -> "f";
            default -> "auto";
        };
        return new OptionInstance<>(
            "caustica.options.rt.dlssPreset",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.dlssPreset.tooltip")),
            (caption, value) -> Component.translatable("caustica.options.rt.dlssPreset." + value),
            new OptionInstance.Enum<>(List.of("auto", "d", "e", "f"), Codec.STRING),
            initial,
            mode -> setting.set(switch (mode) {
                case "d" -> 4;
                case "e" -> 5;
                case "f" -> 6;
                default -> 0;
            }));
    }

    private static OptionInstance<Boolean> checkerboardDiffuseGi() {
        return bool("caustica.options.rt.checkerboardDiffuseGi", CausticaConfig.Rt.Lights.CHECKERBOARD_DIFFUSE_GI);
    }

    private static OptionInstance<Boolean> fgEnabled() {
        return bool("caustica.options.rt.frameGeneration", CausticaConfig.Rt.Fg.ENABLED);
    }

    private static OptionInstance<Boolean> fgFramePacing() {
        return bool("caustica.options.rt.frameGenerationPacing", CausticaConfig.Rt.Fg.FRAME_PACING);
    }

    private static OptionInstance<String> reflexMode() {
        String initial = !CausticaConfig.Rt.Reflex.ENABLED.value()
                ? "off"
                : (CausticaConfig.Rt.Reflex.LOW_LATENCY_BOOST.value() ? "boost" : "on");
        return new OptionInstance<>(
            "caustica.options.rt.reflex",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.reflex.tooltip")),
            (caption, value) -> Component.translatable("caustica.options.rt.reflex." + value),
            new OptionInstance.Enum<>(List.of("off", "on", "boost"), Codec.STRING),
            initial,
            mode -> {
                boolean enabled = !"off".equals(mode);
                boolean boost = "boost".equals(mode);
                CausticaConfig.Rt.Reflex.ENABLED.set(enabled);
                CausticaConfig.Rt.Reflex.LOW_LATENCY_BOOST.set(boost);
            });
    }

    private static OptionInstance<Boolean> hdrEnabled() {
        return bool("caustica.options.rt.hdr", CausticaConfig.Rt.Hdr.ENABLED);
    }

    private static OptionInstance<Integer> hdrPaperWhite() {
        FloatSetting setting = CausticaConfig.Rt.Hdr.PAPER_WHITE_NITS;
        return new OptionInstance<>(
            "caustica.options.rt.hdrPaperWhite",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.hdrPaperWhite.tooltip")),
            (caption, nits) -> Options.genericValueLabel(caption, Component.literal(nits + " nits")),
            new OptionInstance.IntRange(80, 1000),
            Math.clamp(Math.round(setting.value()), 80, 1000),
            nits -> setting.set(nits.floatValue()));
    }

    private static OptionInstance<Integer> hdrPeak() {
        FloatSetting setting = CausticaConfig.Rt.Hdr.PEAK_NITS;
        return new OptionInstance<>(
            "caustica.options.rt.hdrPeak",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.hdrPeak.tooltip")),
            (caption, nits) -> Options.genericValueLabel(caption, Component.literal(nits + " nits")),
            new OptionInstance.IntRange(80, 10000),
            Math.clamp(Math.round(setting.value()), 80, 10000),
            nits -> setting.set(nits.floatValue()));
    }

    private static OptionInstance<Integer> debugView() {
        IntSetting setting = CausticaConfig.Rt.Composite.DEBUG_VIEW;
        return new OptionInstance<>(
            "caustica.options.rt.debugView",
            OptionInstance.cachedConstantTooltip(Component.translatable("caustica.options.rt.debugView.tooltip")),
            // CycleButton (used for Enum values) already prepends "caption: " itself (DisplayState.
            // NAME_AND_VALUE), so this must return only the value's text, not caption + value again.
            (caption, value) -> Component.translatable("caustica.options.rt.debugView." + value),
            new OptionInstance.Enum<>(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10), Codec.INT),
            Math.clamp(setting.value(), 0, 10),
            setting::set);
    }

    private static OptionInstance<Boolean> bool(String captionKey, BooleanSetting setting) {
        return OptionInstance.createBoolean(
            captionKey,
            OptionInstance.cachedConstantTooltip(Component.translatable(captionKey + ".tooltip")),
            setting.value(),
            setting::set);
    }
}
