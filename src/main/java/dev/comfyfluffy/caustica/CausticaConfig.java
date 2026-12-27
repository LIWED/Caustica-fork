package dev.comfyfluffy.caustica;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.electronwill.nightconfig.core.file.FileNotFoundAction;
import com.electronwill.nightconfig.toml.TomlFormat;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntUnaryOperator;
import java.util.function.UnaryOperator;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Central mutable runtime configuration. Each setting resolves its value, in order of precedence, from a
 * {@code -Dcaustica.*} system property, then the {@code config/caustica.toml} file, then a hardcoded
 * default. The settings UI and any other code call the same {@code set(...)} methods, and {@link #save()}
 * writes the current values back to the TOML file.
 *
 * <p>The system property namespace ({@code caustica.rt.foo}) and the TOML layout are independent: the file
 * uses real nested tables (e.g. {@code [omm]} with a {@code subdivision} key) grouped for readability, while
 * the property namespace stays flat and dotted for convenient one-off {@code -D} overrides.
 */
public final class CausticaConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("Caustica");
    private static final List<RuntimeSetting<?>> SETTINGS = new CopyOnWriteArrayList<>();

    private static final Path CONFIG_PATH = resolveConfigPath();
    private static final CommentedFileConfig FILE = loadFile(CONFIG_PATH);

    private CausticaConfig() {
    }

    public static List<RuntimeSetting<?>> settings() {
        return List.copyOf(SETTINGS);
    }

    public static Path configPath() {
        return CONFIG_PATH;
    }

    public static void reloadFromSystemProperties() {
        for (RuntimeSetting<?> setting : SETTINGS) {
            setting.reloadFromSystemProperties();
        }
    }

    /**
     * Forces every settings holder to class-initialize so all settings are registered (and have applied
     * their file values). Call before {@link #save()} to write a complete file, and once at startup so the
     * file round-trips the full surface even for settings the renderer has not touched yet.
     */
    public static void ensureRegistered() {
        @SuppressWarnings("unused")
        Object[] touch = {
            Rt.ENABLED, Rt.Composite.SPP, Rt.Composite.MAX_BOUNCES, Rt.Terrain.ASYNC_DISPATCH_PER_PASS, Rt.Omm.ENABLED,
            Rt.Entities.ENABLED, Rt.Entities.GLOW_ENABLED, Rt.EntityTextures.MAX_TEXTURES, Rt.DlssRr.ENABLED, Rt.Fg.ENABLED,
            Rt.Reflex.ENABLED, Rt.Exposure.MODE, Rt.FrameStats.ENABLED,
            Rt.Composite.PLANAR_CLOUDS, Rt.Composite.CLOUD_MODE, Rt.Composite.CLOUD_QUALITY,
            Rt.Composite.CLOUD_COVERAGE, Rt.Composite.CLOUD_DENSITY, Rt.Composite.CLOUD_SPEED,
            Rt.Composite.CLOUD_DISTANCE, Rt.Composite.CLOUD_TYPE, Rt.Composite.CLOUD_HEIGHT_OFFSET,
            Rt.Composite.CLOUD_TOWERS, Rt.Composite.CLOUD_FRACTUS, Rt.Composite.CLOUD_SHEAR,
            Rt.Composite.CLOUD_RELIEF, Rt.Composite.CLOUD_MIDDLE, Rt.Composite.CLOUD_CIRRUS,
            Rt.Composite.CLOUD_PHI_FWD, Rt.Composite.CLOUD_BOUNDARY, Rt.Composite.CLOUD_DIFFUSE, Rt.Composite.CLOUD_SILVER, Rt.Composite.CLOUD_WARMTH, Rt.Composite.SKY_BLUE,
            Rt.Composite.AMBIENT_LIGHT, Rt.Composite.DIRECT_LIGHT,
            Rt.Composite.INDIRECT_LIGHT, Rt.Composite.EMISSIVE_LIGHT,
            Rt.Composite.DRY_BIOME_RAIN, Rt.Composite.VARIABLE_CLOUDS, Rt.Composite.CLEARING_SECONDS,
            Rt.Composite.PARALLEL_RAIN_COLUMNS, Rt.Composite.RAIN_BREAK_RAYS, Rt.Composite.STORM_FLASH, Rt.Composite.DAY_CONTRAST,
            Rt.Composite.SUN_GLARE, Rt.Composite.CLOUD_SUNLIGHT,
            Rt.Composite.CLOUD_WEATHER, Rt.Composite.CLOUD_SOFTNESS, Rt.Composite.CLOUD_MODEL, Rt.Composite.CLOUD_MULTIPLE_TOWERS, Rt.Composite.CLOUD_DISTANCE_SKIP,
            Rt.Composite.CLOUD_GROUPS, Rt.Composite.CLOUD_VOXEL_TOWER,
            Rt.Composite.CLOUD_STRATOCUMULUS, Rt.Composite.CLOUD_UPPER, Rt.Composite.CLOUD_LAYER_WEATHER,
            Rt.Composite.CLOUD_PROFILES, Rt.Composite.CLOUD_SCULPTED_EDGES, Rt.Composite.CLOUD_LIGHT_VOLUME, Rt.Composite.CLOUD_FAR_DETAIL,
            Rt.Composite.CLOUD_SHADOW_CACHE, Rt.Composite.CLOUD_SHADOW_STRENGTH, Rt.Composite.CLOUD_LAYER_SHADOW, Rt.Composite.CLOUD_GAP_RAYS,
            Rt.Lights.RIS_CANDIDATES, Rt.Overlay.BLOCK_OUTLINE_ENABLED, Rt.Diagnostics.HEAVY_CRASH_DIAGNOSTICS,
            Rt.Hdr.ENABLED, Ngx.PATH,
        };
    }

    /** Reset all Caustica settings, including options exposed only at startup. */
    public static void resetDefaults() {
        ensureRegistered();
        for (RuntimeSetting<?> setting : SETTINGS) setting.reset();
    }

    /** Writes the default config file if it does not exist yet. */
    public static void saveIfMissing() {
        ensureRegistered();
        if (FILE.valueMap().isEmpty()) {
            save();
        }
    }

    /** Serializes all registered settings to the TOML config file. */
    public static synchronized void save() {
        ensureRegistered();
        writeComments();
        for (RuntimeSetting<?> setting : SETTINGS) {
            setting.writeToFile(FILE);
        }
        FILE.save();
    }

    private static void writeComments() {
        FILE.setComment("enabled",
                " Caustica RT renderer configuration.\n"
                        + " A matching -Dcaustica.* system property overrides the value below.");
        FILE.setComment("terrain",
                " Render-thread terrain work is bounded by dispatch/result counts per streaming pass.\n"
                        + " Buffer fill and BLAS/OMM preparation run on workers. max-inflight-sections bounds\n"
                        + " the complete snapshot -> worker -> GPU build -> publication lifecycle.\n"
                        + " upload-kib-per-pass limits submitted geometry copies (0 = unlimited).\n"
                        + " An oversized section runs alone. BLAS scratch and light grids are separate.");
        FILE.setComment("frame-generation",
                " DLSS Frame Generation. Default off; gated additionally by hardware/driver availability.\n"
                        + " frame-pacing: spaces generated and real frames evenly via a dedicated-queue timeline\n"
                        + " semaphore pacer (works on both fixed-Hz and VRR/G-SYNC without VK_EXT_present_timing\n"
                        + " driver stalls; live toggleable).\n"
                        + " lite-mode: enables DLSSG.LiteCandidateBlendingEnabled (SDK 310.9.16+) and skips\n"
                        + " HUDless copy + UI recomposition to reduce FG GPU overhead and raise effective 2x FPS\n"
                        + " scaling on mid-range GPUs (live toggleable; slight motion/UI stability trade-off).\n"
                        + " multi-frame-count: frames generated per rendered frame (1 = 2x, 2 = 3x, ...), clamped\n"
                        + " at runtime to the driver's reported DLSSG.MultiFrameCountMax.");
        FILE.setComment("reflex",
                " NVIDIA Reflex (VK_NV_low_latency2). Default off; gated additionally by device support.\n"
                        + " minimum-interval-us: 0 = no framerate cap (Reflex just paces submission).");
        FILE.setComment("lights",
                " RIS direct lighting from block emitters (torches, glowstone, lava, ...): per diffuse\n"
                        + " vertex, resample ris-candidates power-weighted proposals and spend one shadow ray on\n"
                        + " the survivor. ris-candidates = 0 disables it entirely (emitters just gather on direct\n"
                        + " hit, same as with no NEE). Power-weighted sampling and the local per-section light\n"
                        + " grid are always active whenever RIS is on. min-fill-ratio drops emissive footprints\n"
                        + " below that fraction of their bounding rectangle (speckle/sparse crossed planes), so\n"
                        + " only reasonably compact glows become lights. stats/dump/dump-radius are debug logging.");
        FILE.setComment("hdr",
                " HDR display output (ST.2084/PQ). When enabled the swapchain is created in PQ automatically\n"
                        + " (falls back to SDR if the surface doesn't advertise it). paper-white-nits / peak-nits\n"
                        + " drive the scene-HDR -> display mapping.");
    }

    private static Path resolveConfigPath() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve("caustica.toml");
        } catch (Throwable t) {
            return Path.of("config", "caustica.toml");
        }
    }

    private static CommentedFileConfig loadFile(Path path) {
        CommentedFileConfig config = CommentedFileConfig.builder(path, TomlFormat.instance())
                .onFileNotFound(FileNotFoundAction.CREATE_EMPTY)
                .preserveInsertionOrder()
                .sync()
                .build();
        try {
            config.load();
        } catch (Exception e) {
            LOGGER.warn("Failed to read Caustica config {}: {}", path, e.toString());
        }
        return config;
    }

    private static Boolean fileBoolean(String tomlPath) {
        return FILE.contains(tomlPath) ? FILE.<Boolean>get(tomlPath) : null;
    }

    private static Number fileNumber(String tomlPath) {
        return FILE.contains(tomlPath) ? FILE.<Number>get(tomlPath) : null;
    }

    private static String fileString(String tomlPath) {
        return FILE.contains(tomlPath) ? FILE.<String>get(tomlPath) : null;
    }

    public interface RuntimeSetting<T> {
        /** The {@code -Dcaustica.*} system property name that overrides this setting. */
        String key();

        /** The dotted path of this setting inside the nested {@code config/caustica.toml} tables. */
        String tomlPath();

        T defaultValue();

        T get();

        void set(T value);

        // FloatSetting.set accepts external units (e.g. degrees), whereas
        // defaultValue() is already transformed. Null selects the stored default.
        default void reset() { set(null); }

        void reloadFromSystemProperties();

        /** Writes this setting's current value into the given config at {@link #tomlPath()}. */
        void writeToFile(CommentedConfig config);
    }

    public static final class BooleanSetting implements RuntimeSetting<Boolean> {
        private final String key;
        private final String tomlPath;
        private final boolean defaultValue;
        private volatile boolean value;

        private BooleanSetting(String key, String tomlPath, boolean defaultValue) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.defaultValue = defaultValue;
            this.value = resolveInitial();
            SETTINGS.add(this);
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public String tomlPath() {
            return tomlPath;
        }

        @Override
        public Boolean defaultValue() {
            return defaultValue;
        }

        @Override
        public Boolean get() {
            return value;
        }

        public boolean value() {
            return value;
        }

        @Override
        public void set(Boolean value) {
            this.value = value != null ? value : defaultValue;
        }

        @Override
        public void reloadFromSystemProperties() {
            set(Boolean.parseBoolean(System.getProperty(key, Boolean.toString(defaultValue))));
        }

        @Override
        public void writeToFile(CommentedConfig config) {
            config.set(tomlPath, value);
        }

        private boolean resolveInitial() {
            String prop = System.getProperty(key);
            if (prop != null) {
                return Boolean.parseBoolean(prop.trim());
            }
            Boolean fromFile = fileBoolean(tomlPath);
            return fromFile != null ? fromFile : defaultValue;
        }
    }

    public static final class IntSetting implements RuntimeSetting<Integer> {
        private final String key;
        private final String tomlPath;
        private final int defaultValue;
        private final IntUnaryOperator sanitize;
        private volatile int value;

        private IntSetting(String key, String tomlPath, int defaultValue, IntUnaryOperator sanitize) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.defaultValue = sanitize.applyAsInt(defaultValue);
            this.sanitize = sanitize;
            this.value = resolveInitial();
            SETTINGS.add(this);
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public String tomlPath() {
            return tomlPath;
        }

        @Override
        public Integer defaultValue() {
            return defaultValue;
        }

        @Override
        public Integer get() {
            return value;
        }

        public int value() {
            return value;
        }

        @Override
        public void set(Integer value) {
            this.value = sanitize.applyAsInt(value != null ? value : defaultValue);
        }

        @Override
        public void reloadFromSystemProperties() {
            String prop = System.getProperty(key);
            if (prop == null) {
                this.value = defaultValue;
                return;
            }
            try {
                this.value = sanitize.applyAsInt(Integer.parseInt(prop.trim()));
            } catch (NumberFormatException e) {
                this.value = defaultValue;
            }
        }

        @Override
        public void writeToFile(CommentedConfig config) {
            config.set(tomlPath, value);
        }

        private int resolveInitial() {
            String prop = System.getProperty(key);
            if (prop != null) {
                try {
                    return sanitize.applyAsInt(Integer.parseInt(prop.trim()));
                } catch (NumberFormatException e) {
                    return defaultValue;
                }
            }
            Number fromFile = fileNumber(tomlPath);
            return fromFile != null ? sanitize.applyAsInt(fromFile.intValue()) : defaultValue;
        }
    }

    public static final class FloatSetting implements RuntimeSetting<Float> {
        private final String key;
        private final String tomlPath;
        private final float defaultValue;
        // Maps a raw external number (system property, file, or the constructor's raw default) into the
        // stored value domain, e.g. degrees -> radians.
        private final DoubleUnaryOperator inputTransform;
        // Inverse of inputTransform: maps the stored value domain back to the raw external domain (e.g.
        // radians -> degrees) for writeToFile, so a value round-trips through the file unchanged instead
        // of having inputTransform re-applied to an already-transformed number on the next load.
        private final DoubleUnaryOperator outputTransform;
        // Idempotent guard on a value-domain number (clamp / finite check); safe to apply to any source.
        private final DoubleUnaryOperator valueClamp;
        private volatile float value;

        private FloatSetting(String key, String tomlPath, float rawDefault, DoubleUnaryOperator inputTransform,
                             DoubleUnaryOperator outputTransform, DoubleUnaryOperator valueClamp) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.inputTransform = inputTransform;
            this.outputTransform = outputTransform;
            this.valueClamp = valueClamp;
            this.defaultValue = (float) valueClamp.applyAsDouble(inputTransform.applyAsDouble(rawDefault));
            this.value = resolveInitial();
            SETTINGS.add(this);
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public String tomlPath() {
            return tomlPath;
        }

        @Override
        public Float defaultValue() {
            return defaultValue;
        }

        @Override
        public Float get() {
            return value;
        }

        public float value() {
            return value;
        }

        @Override
        public void set(Float value) {
            if (value == null) {
                this.value = defaultValue;
            } else {
                this.value = (float) valueClamp.applyAsDouble(inputTransform.applyAsDouble(value));
            }
        }

        @Override
        public void reloadFromSystemProperties() {
            String prop = System.getProperty(key);
            if (prop == null) {
                this.value = defaultValue;
                return;
            }
            try {
                this.value = (float) valueClamp.applyAsDouble(inputTransform.applyAsDouble(Double.parseDouble(prop.trim())));
            } catch (NumberFormatException e) {
                this.value = defaultValue;
            }
        }

        @Override
        public void writeToFile(CommentedConfig config) {
            // Round-trip through Float.toString() so the file gets the shortest decimal that reproduces
            // this float (e.g. "0.6"), not outputTransform's raw double with float's binary noise spelled
            // out to 17 digits (e.g. 0.6000000487130328).
            float raw = (float) outputTransform.applyAsDouble(value);
            config.set(tomlPath, Double.parseDouble(Float.toString(raw)));
        }

        private float resolveInitial() {
            String prop = System.getProperty(key);
            if (prop != null) {
                try {
                    return (float) valueClamp.applyAsDouble(inputTransform.applyAsDouble(Double.parseDouble(prop.trim())));
                } catch (NumberFormatException e) {
                    return defaultValue;
                }
            }
            Number fromFile = fileNumber(tomlPath);
            if (fromFile == null) {
                return defaultValue;
            }
            return (float) valueClamp.applyAsDouble(inputTransform.applyAsDouble(fromFile.doubleValue()));
        }
    }

    public static final class StringSetting implements RuntimeSetting<String> {
        private final String key;
        private final String tomlPath;
        private final String defaultValue;
        private final UnaryOperator<String> sanitize;
        private volatile String value;

        private StringSetting(String key, String tomlPath, String defaultValue, UnaryOperator<String> sanitize) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.defaultValue = sanitize.apply(defaultValue);
            this.sanitize = sanitize;
            this.value = resolveInitial();
            SETTINGS.add(this);
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public String tomlPath() {
            return tomlPath;
        }

        @Override
        public String defaultValue() {
            return defaultValue;
        }

        @Override
        public String get() {
            return value;
        }

        @Override
        public void set(String value) {
            this.value = sanitize.apply(value != null ? value : defaultValue);
        }

        @Override
        public void reloadFromSystemProperties() {
            set(System.getProperty(key, defaultValue));
        }

        @Override
        public void writeToFile(CommentedConfig config) {
            config.set(tomlPath, value);
        }

        private String resolveInitial() {
            String prop = System.getProperty(key);
            if (prop != null) {
                return sanitize.apply(prop);
            }
            String fromFile = fileString(tomlPath);
            return sanitize.apply(fromFile != null ? fromFile : defaultValue);
        }
    }

    public static final class OptionalStringSetting implements RuntimeSetting<String> {
        private final String key;
        private final String tomlPath;
        private volatile String value;

        private OptionalStringSetting(String key, String tomlPath) {
            this.key = key;
            this.tomlPath = tomlPath;
            this.value = resolveInitial();
            SETTINGS.add(this);
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public String tomlPath() {
            return tomlPath;
        }

        @Override
        public String defaultValue() {
            return null;
        }

        @Override
        public String get() {
            return value;
        }

        @Override
        public void set(String value) {
            this.value = value;
        }

        @Override
        public void reloadFromSystemProperties() {
            this.value = System.getProperty(key);
        }

        @Override
        public void writeToFile(CommentedConfig config) {
            if (value != null) {
                config.set(tomlPath, value);
            } else {
                config.remove(tomlPath);
            }
        }

        private String resolveInitial() {
            String prop = System.getProperty(key);
            return prop != null ? prop : fileString(tomlPath);
        }
    }

    public static final class Rt {
        public static final BooleanSetting ENABLED = bool("caustica.rt", "enabled", true);
        public static final IntSetting WORKER_THREADS =
                intAtLeast("caustica.rt.workerThreads", "worker-threads", defaultWorkerThreads(), 1);

        private Rt() {
        }

        public static final class Composite {
            public static final BooleanSetting DISTANT_HORIZONS =
                    bool("caustica.rt.distantHorizons", "composite.distant-horizons", true);
            public static final BooleanSetting DISTANT_RAY_TRACING =
                    bool("caustica.rt.distantRayTracing", "composite.distant-ray-tracing", false);
            public static final BooleanSetting DISTANT_LOW_RESOLUTION =
                    bool("caustica.rt.distantLowResolution", "composite.distant-low-resolution", false);
            public static final BooleanSetting DEPTH_OF_FIELD =
                    bool("caustica.rt.depthOfField", "composite.depth-of-field", false);
            public static final FloatSetting DEPTH_OF_FIELD_STRENGTH =
                    clampedFloat("caustica.rt.depthOfFieldStrength", "composite.depth-of-field-strength", 1.0f, 0.0f, 2.0f);
            public static final IntSetting DEPTH_OF_FIELD_QUALITY =
                    clampedInt("caustica.rt.depthOfFieldQuality", "composite.depth-of-field-quality", 1, 0, 5);
            public static final IntSetting DEPTH_OF_FIELD_MODE =
                    clampedInt("caustica.rt.depthOfFieldMode", "composite.depth-of-field-mode", 0, 0, 1);
            public static final IntSetting DEPTH_OF_FIELD_FOCUS_DISTANCE =
                    clampedInt("caustica.rt.depthOfFieldFocusDistance", "composite.depth-of-field-focus-distance", 96, 8, 512);
            public static final IntSetting DEPTH_OF_FIELD_FOREGROUND_QUALITY =
                    clampedInt("caustica.rt.depthOfFieldForegroundQuality", "composite.depth-of-field-foreground-quality", 1, 0, 5);
            public static final BooleanSetting MOTION_BLUR =
                    bool("caustica.rt.motionBlur", "composite.motion-blur", false);
            public static final FloatSetting MOTION_BLUR_STRENGTH =
                    clampedFloat("caustica.rt.motionBlurStrength", "composite.motion-blur-strength", 1.0f, 0.0f, 2.0f);
            public static final BooleanSetting BLOOM =
                    bool("caustica.rt.bloom", "composite.bloom", true);
            public static final FloatSetting BLOOM_STRENGTH =
                    clampedFloat("caustica.rt.bloomStrength", "composite.bloom-strength", 1.0f, 0.0f, 2.0f);
            public static final IntSetting BLOOM_QUALITY =
                    clampedInt("caustica.rt.bloomQuality", "composite.bloom-quality", 1, 0, 2);
            public static final FloatSetting ZOOM_FACTOR =
                    clampedFloat("caustica.rt.zoomFactor", "composite.zoom-factor", 3.0f, 1.0f, 8.0f);
            public static final BooleanSetting PARALLAX =
                    bool("caustica.rt.parallax", "composite.parallax", true);
            public static final FloatSetting PARALLAX_DEPTH =
                    clampedFloat("caustica.rt.parallaxDepth", "composite.parallax-depth", 1.0f, 0.0f, 2.0f);
            public static final BooleanSetting SSS =
                    bool("caustica.rt.sss", "composite.sss", true);
            public static final FloatSetting SSS_STRENGTH =
                    clampedFloat("caustica.rt.sssStrength", "composite.sss-strength", 1.0f, 0.0f, 2.0f);
            public static final IntSetting SSS_QUALITY =
                    clampedInt("caustica.rt.sssQuality", "composite.sss-quality", 1, 0, 2);
            public static final IntSetting DEBUG_VIEW = intValue("caustica.rt.debugView", "composite.debug-view", 0);
            public static final IntSetting SPP = intAtLeast("caustica.rt.spp", "composite.spp", 1, 1);
            public static final IntSetting MAX_BOUNCES =
                    clampedInt("caustica.rt.maxBounces", "composite.max-bounces", 4, 1, 8);
            public static final BooleanSetting WATER_WAVES =
                    bool("caustica.rt.waterWaves", "composite.water-waves", true);
            // Stable IDs shared by the settings menu and world_common.slang.
            public static final int WATER_CLASSIC = 0;
            public static final int WATER_HP = 1;
            public static final int WATER_V05 = 2;
            public static final IntSetting WATER_SYSTEM =
                    clampedInt("caustica.rt.waterSystem", "composite.water-system", WATER_HP, WATER_CLASSIC, WATER_V05);
            public static final BooleanSetting WATER_HEIGHT_CACHE =
                    bool("caustica.rt.waterHeightCache", "composite.water-height-cache", true);
            public static final IntSetting WATER_INDIRECT =
                    clampedInt("caustica.rt.waterIndirect", "composite.water-indirect", 0, 0, 2);
            public static final BooleanSetting WATER_V05_RIPPLES =
                    bool("caustica.rt.water05Ripples", "composite.water-05-ripples", false);
            public static final IntSetting WATER_V05_CAUSTICS =
                    clampedInt("caustica.rt.water05Caustics", "composite.water-05-caustics", 0, 0, 2);
            // 0 = Physical RGB 3-wavelength photon splatting, 1 = Fast single-channel normal-driven dispersion.
            public static final IntSetting HPWATER_CAUSTIC_MODE =
                    clampedInt("caustica.rt.hpWaterCausticMode", "composite.hpwater-caustic-mode", 0, 0, 1);
            public static final FloatSetting HPWATER_RIPPLE_STRENGTH =
                    clampedFloat("caustica.rt.hpWaterRippleStrength", "composite.hpwater-ripple-strength", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting HPWATER_CAUSTIC_STRENGTH =
                    clampedFloat("caustica.rt.hpWaterCausticStrength", "composite.hpwater-caustic-strength", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting HPWATER_DISPERSION =
                    clampedFloat("caustica.rt.hpWaterDispersion", "composite.hpwater-dispersion", 1.0f, 0.0f, 2.0f);
            public static final IntSetting HPWATER_CAUSTIC_DEPTH =
                    clampedInt("caustica.rt.hpWaterCausticDepth", "composite.hpwater-caustic-depth", 48, 12, 96);
            public static final FloatSetting HPWATER_FOAM =
                    clampedFloat("caustica.rt.hpWaterFoam", "composite.hpwater-foam", 0.25f, 0.0f, 2.0f);
            public static final FloatSetting WATER_WAVE_STRENGTH =
                    clampedFloat("caustica.rt.waterWaveStrength", "composite.water-wave-strength", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting WATER_WAVE_DENSITY =
                    clampedFloat("caustica.rt.waterWaveDensity", "composite.water-wave-density", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting WATER_WAVE_HEAVE =
                    clampedFloat("caustica.rt.waterWaveHeave", "composite.water-wave-heave", 1.0f, 0.0f, 2.5f);
            public static final BooleanSetting WATER_FOG =
                    bool("caustica.rt.waterFog", "composite.water-fog", true);
            public static final FloatSetting WATER_FOG_STRENGTH =
                    clampedFloat("caustica.rt.waterFogStrength", "composite.water-fog-strength", 1.0f, 0.0f, 2.0f);
            public static final IntSetting WATER_FOG_QUALITY =
                    clampedInt("caustica.rt.waterFogQuality", "composite.water-fog-quality", 1, 0, 2);
            public static final FloatSetting WATER_SHAFT_STRENGTH =
                    clampedFloat("caustica.rt.waterShaftStrength", "composite.water-shaft-strength", 1.0f, 0.0f, 3.0f);
            public static final FloatSetting WATER_FOG_TURQUOISE =
                    clampedFloat("caustica.rt.waterFogTurquoise", "composite.water-fog-turquoise", 0.42f, 0.0f, 1.0f);
            public static final FloatSetting WATER_TRANSPARENCY =
                    clampedFloat("caustica.rt.waterTransparency", "composite.water-transparency", 1.0f, 0.0f, 2.0f);
            public static final BooleanSetting AIR_FOG =
                    bool("caustica.rt.airFog", "composite.air-fog", true);
            public static final FloatSetting AIR_FOG_STRENGTH =
                    clampedFloat("caustica.rt.airFogStrength", "composite.air-fog-strength", 1.0f, 0.0f, 2.0f);
            // Far haze = visibility extinction x strength x base x weather x time. The low layer uses
            // the same reference extinction and overall multipliers, with its own weather/time shape.
            public static final FloatSetting AIR_FOG_BASE =
                    clampedFloat("caustica.rt.airFogBase", "composite.air-fog-base", 1.0f, 0.0f, 4.0f);
            public static final FloatSetting AIR_FOG_RAIN =
                    clampedFloat("caustica.rt.airFogRain", "composite.air-fog-rain", 1.5f, 0.0f, 4.0f);
            public static final FloatSetting AIR_FOG_THUNDER =
                    clampedFloat("caustica.rt.airFogThunder", "composite.air-fog-thunder", 1.5f, 0.0f, 4.0f);
            public static final FloatSetting AIR_FOG_MORNING =
                    clampedFloat("caustica.rt.airFogMorning", "composite.air-fog-morning", 1.0f, 0.0f, 3.0f);
            public static final FloatSetting AIR_FOG_NOON =
                    clampedFloat("caustica.rt.airFogNoon", "composite.air-fog-noon", 0.18f, 0.0f, 1.5f);
            public static final FloatSetting AIR_FOG_EVENING =
                    clampedFloat("caustica.rt.airFogEvening", "composite.air-fog-evening", 0.65f, 0.0f, 3.0f);
            public static final FloatSetting AIR_FOG_NIGHT =
                    clampedFloat("caustica.rt.airFogNight", "composite.air-fog-night", 0.45f, 0.0f, 3.0f);
            public static final IntSetting AIR_FOG_VISIBILITY =
                    clampedInt("caustica.rt.airFogVisibility", "composite.air-fog-visibility", 768, 64, 4096);
            public static final BooleanSetting AIR_FOG_LOW_LAYER =
                    bool("caustica.rt.airFogLowLayer", "composite.air-fog-low-layer", true);
            public static final FloatSetting AIR_FOG_LAYER_STRENGTH =
                    clampedFloat("caustica.rt.airFogLayerStrength", "composite.air-fog-layer-strength", 1.0f, 0.0f, 2.0f);
            public static final IntSetting AIR_FOG_LAYER_HEIGHT =
                    clampedInt("caustica.rt.airFogLayerHeight", "composite.air-fog-layer-height", 64, -64, 320);
            public static final IntSetting AIR_FOG_LAYER_THICKNESS =
                    clampedInt("caustica.rt.airFogLayerThickness", "composite.air-fog-layer-thickness", 16, 2, 128);
            public static final BooleanSetting AIR_FOG_PATCHES =
                    bool("caustica.rt.airFogPatches", "composite.air-fog-patches", true);
            public static final IntSetting AIR_FOG_INDIRECT_QUALITY =
                    clampedInt("caustica.rt.airFogIndirectQuality", "composite.air-fog-indirect-quality", 1, 0, 1);
            public static final FloatSetting AIR_FOG_PATCH_STRENGTH =
                    clampedFloat("caustica.rt.airFogPatchStrength", "composite.air-fog-patch-strength", 0.55f, 0.0f, 2.0f);
            public static final IntSetting AIR_FOG_PATCH_SCALE =
                    clampedInt("caustica.rt.airFogPatchScale", "composite.air-fog-patch-scale", 48, 16, 128);
            public static final FloatSetting AIR_FOG_PATCH_SPEED =
                    clampedFloat("caustica.rt.airFogPatchSpeed", "composite.air-fog-patch-speed", 1.0f, 0.0f, 2.0f);
            public static final BooleanSetting AIR_FOG_SHELTER =
                    bool("caustica.rt.airFogShelter", "composite.air-fog-shelter", true);
            public static final FloatSetting SUNSET_HALO =
                    clampedFloat("caustica.rt.sunsetHalo", "composite.sunset-halo", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting WATER_GLITTER =
                    clampedFloat("caustica.rt.waterGlitter", "composite.water-glitter", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting MOON_GLOW =
                    clampedFloat("caustica.rt.moonGlow", "composite.moon-glow", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting STAR_TWINKLE =
                    clampedFloat("caustica.rt.starTwinkle", "composite.star-twinkle", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting SUNSET_WIDTH =
                    clampedFloat("caustica.rt.sunsetWidth", "composite.sunset-width", 0.68f, 0.20f, 1.3f);
            public static final IntSetting AIR_FOG_QUALITY =
                    clampedInt("caustica.rt.airFogQuality", "composite.air-fog-quality", 1, 0, 2);
            public static final FloatSetting SHAFT_STRENGTH =
                    clampedFloat("caustica.rt.shaftStrength", "composite.shaft-strength", 1.65f, 0.0f, 4.0f);
            public static final FloatSetting SHAFT_WARMTH =
                    clampedFloat("caustica.rt.shaftWarmth", "composite.shaft-warmth", 0.60f, 0.0f, 1.0f);
            public static final IntSetting SHAFT_DISTANCE =
                    clampedInt("caustica.rt.shaftDistance", "composite.shaft-distance", 256, 32, 512);
            public static final FloatSetting SHAFT_FOCUS =
                    clampedFloat("caustica.rt.shaftFocus", "composite.shaft-focus", 0.62f, 0.0f, 0.9f);
            public static final FloatSetting SHAFT_CLOUD_CONTRAST =
                    clampedFloat("caustica.rt.shaftCloudContrast", "composite.shaft-cloud-contrast", 1.6f, 0.0f, 3.0f);
            public static final FloatSetting AIR_FOG_AMBIENT =
                    clampedFloat("caustica.rt.airFogAmbient", "composite.air-fog-ambient", 0.9f, 0.0f, 2.0f);
            public static final FloatSetting AIR_FOG_DEPTH =
                    clampedFloat("caustica.rt.airFogDepth", "composite.air-fog-depth", 1.0f, 0.0f, 3.0f);
            public static final BooleanSetting VOLUMETRIC_LIGHT =
                    bool("caustica.rt.volumetricLight", "composite.volumetric-light", true);
            public static final FloatSetting VOLUMETRIC_ABSORPTION =
                    clampedFloat("caustica.rt.volumetricAbsorption", "composite.volumetric-absorption", 1.0f, 0.0f, 2.0f);
            public static final BooleanSetting PLANAR_CLOUDS =
                    bool("caustica.rt.planarClouds", "composite.planar-clouds", true);
            // Preserve the historical master switch and opt into the more expensive model separately.
            public static final StringSetting CLOUD_MODE =
                    string("caustica.rt.cloudMode", "composite.cloud-mode", "planar", Composite::sanitizeCloudMode);
            public static final IntSetting CLOUD_QUALITY =
                    clampedInt("caustica.rt.cloudQuality", "composite.cloud-quality", 1, 0, 2);
            public static final IntSetting CLOUD_LAYERS =
                    clampedInt("caustica.rt.cloudLayers", "composite.cloud-layers", 2, 1, 3);
            public static final IntSetting CLOUD_SAMPLES =
                    clampedInt("caustica.rt.cloudSamples", "composite.cloud-samples", 24, 8, 64);
            public static final FloatSetting CLOUD_COVERAGE =
                    clampedFloat("caustica.rt.cloudCoverage", "composite.cloud-coverage", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting CLOUD_DENSITY =
                    clampedFloat("caustica.rt.cloudDensity", "composite.cloud-density", 1.0f, 0.0f, 2.0f);
            public static final FloatSetting CLOUD_SPEED =
                    clampedFloat("caustica.rt.cloudSpeed", "composite.cloud-speed", 1.0f, 0.0f, 2.0f);
            public static final IntSetting CLOUD_DISTANCE =
                    clampedInt("caustica.rt.cloudDistance", "composite.cloud-distance", 10240, 512, 16384);
            public static final IntSetting CLOUD_HEIGHT_OFFSET =
                    clampedInt("caustica.rt.cloudHeightOffset", "composite.cloud-height-offset", 0, -64, 512);
            public static final IntSetting CLOUD_TYPE =
                    clampedInt("caustica.rt.cloudType", "composite.cloud-type", 0, 0, 4);
            public static final FloatSetting CLOUD_TOWERS =
                    clampedFloat("caustica.rt.cloudTowers", "composite.cloud-towers", 1f, 0f, 2f);
            public static final FloatSetting CLOUD_FRACTUS =
                    clampedFloat("caustica.rt.cloudFractus", "composite.cloud-fractus", 1f, 0f, 2f);
            public static final FloatSetting CLOUD_SHEAR =
                    clampedFloat("caustica.rt.cloudShear", "composite.cloud-shear", 1f, 0f, 2f);
            public static final FloatSetting CLOUD_RELIEF =
                    clampedFloat("caustica.rt.cloudRelief", "composite.cloud-relief", 1f, 0f, 2f);
            public static final FloatSetting CLOUD_MIDDLE =
                    clampedFloat("caustica.rt.cloudMiddle", "composite.cloud-middle", 1f, 0f, 2f);
            public static final FloatSetting CLOUD_CIRRUS =
                    clampedFloat("caustica.rt.cloudCirrus", "composite.cloud-cirrus", 1f, 0f, 2f);
            public static final BooleanSetting CLOUD_PHI_FWD =
                    bool("caustica.rt.cloudPhiFwd", "composite.cloud-phi-fwd", true);
            public static final BooleanSetting CLOUD_BOUNDARY =
                    bool("caustica.rt.cloudBoundary", "composite.cloud-boundary", true);
            public static final FloatSetting CLOUD_DIFFUSE =
                    clampedFloat("caustica.rt.cloudDiffuse", "composite.cloud-diffuse", 1f, 0f, 2f);
            public static final FloatSetting CLOUD_SILVER =
                    clampedFloat("caustica.rt.cloudSilver", "composite.cloud-silver", 1f, 0f, 2f);
            public static final FloatSetting CLOUD_WARMTH =
                    clampedFloat("caustica.rt.cloudWarmth", "composite.cloud-warmth", 1f, 0f, 2f);
            public static final FloatSetting SKY_BLUE =
                    clampedFloat("caustica.rt.skyBlue", "composite.sky-blue", 1f, 0f, 2f);
            public static final FloatSetting AMBIENT_LIGHT =
                    clampedFloat("caustica.rt.ambientLight", "composite.ambient-light", 1f, 0f, 3f);
            public static final FloatSetting DIRECT_LIGHT =
                    clampedFloat("caustica.rt.directLight", "composite.direct-light", 1f, 0f, 3f);
            public static final FloatSetting INDIRECT_LIGHT =
                    clampedFloat("caustica.rt.indirectLight", "composite.indirect-light", 1f, 0f, 3f);
            public static final FloatSetting EMISSIVE_LIGHT =
                    clampedFloat("caustica.rt.emissiveLight", "composite.emissive-light", 1f, 0f, 3f);
            public static final BooleanSetting VARIABLE_CLOUDS =
                    bool("caustica.rt.variableClouds", "composite.variable-clouds", true);
            public static final IntSetting CLEARING_SECONDS =
                    clampedInt("caustica.rt.clearingSeconds", "composite.clearing-seconds", 120, 0, 360);
            public static final BooleanSetting PARALLEL_RAIN_COLUMNS =
                    bool("caustica.rt.parallelRainColumns", "composite.parallel-rain-columns", true);
            public static final FloatSetting RAIN_BREAK_RAYS =
                    clampedFloat("caustica.rt.rainBreakRays", "composite.rain-break-rays", 1f, 0f, 2f);
            public static final FloatSetting STORM_FLASH =
                    clampedFloat("caustica.rt.stormFlash", "composite.storm-flash", 1f, 0f, 2f);
            public static final FloatSetting DAY_CONTRAST =
                    clampedFloat("caustica.rt.dayContrast", "composite.day-contrast", 1f, 0f, 2f);
            public static final FloatSetting SUN_GLARE =
                    clampedFloat("caustica.rt.sunGlare", "composite.sun-glare", 1f, 0f, 2f);
            public static final FloatSetting CLOUD_SUNLIGHT =
                    clampedFloat("caustica.rt.cloudSunlight", "composite.cloud-sunlight", 1f, 0f, 2f);
            public static final BooleanSetting DRY_BIOME_RAIN =
                    bool("caustica.rt.dryBiomeRain", "composite.dry-biome-rain", true);
            public static final BooleanSetting CLOUD_WEATHER =
                    bool("caustica.rt.cloudWeather", "composite.cloud-weather", true);
            public static final FloatSetting CLOUD_SOFTNESS =
                    clampedFloat("caustica.rt.cloudSoftness", "composite.cloud-softness", 1f, 0f, 2f);
            public static final IntSetting CLOUD_MODEL =
                    clampedInt("caustica.rt.cloudModel", "composite.cloud-model", 1, 0, 4);
            public static final BooleanSetting CLOUD_MULTIPLE_TOWERS =
                    bool("caustica.rt.cloudMultipleTowers", "composite.cloud-multiple-towers", true);
            public static final BooleanSetting CLOUD_DISTANCE_SKIP =
                    bool("caustica.rt.cloudDistanceSkip", "composite.cloud-distance-skip", true);
            public static final BooleanSetting CLOUD_GROUPS =
                    bool("caustica.rt.cloudGroups", "composite.cloud-groups", true);
            public static final BooleanSetting CLOUD_VOXEL_TOWER =
                    bool("caustica.rt.cloudVoxelTower", "composite.cloud-voxel-tower", true);
            public static final BooleanSetting CLOUD_STRATOCUMULUS =
                    bool("caustica.rt.cloudStratocumulus", "composite.cloud-stratocumulus", true);
            public static final BooleanSetting CLOUD_UPPER =
                    bool("caustica.rt.cloudUpper", "composite.cloud-upper", true);
            public static final BooleanSetting CLOUD_LAYER_WEATHER =
                    bool("caustica.rt.cloudLayerWeather", "composite.cloud-layer-weather", true);
            public static final BooleanSetting CLOUD_PROFILES =
                    bool("caustica.rt.cloudProfiles", "composite.cloud-profiles", true);
            public static final BooleanSetting CLOUD_SCULPTED_EDGES =
                    bool("caustica.rt.cloudSculptedEdges", "composite.cloud-sculpted-edges", true);
            public static final BooleanSetting CLOUD_LIGHT_VOLUME =
                    bool("caustica.rt.cloudLightVolume", "composite.cloud-light-volume", true);
            public static final BooleanSetting CLOUD_FAR_DETAIL =
                    bool("caustica.rt.cloudFarDetail", "composite.cloud-far-detail", true);
            public static final BooleanSetting CLOUD_SHADOW_CACHE =
                    bool("caustica.rt.cloudShadowCache", "composite.cloud-shadow-cache", true);
            public static final FloatSetting CLOUD_SHADOW_STRENGTH =
                    clampedFloat("caustica.rt.cloudShadowStrength", "composite.cloud-shadow-strength", 1f, 0f, 2f);
            public static final FloatSetting CLOUD_LAYER_SHADOW =
                    clampedFloat("caustica.rt.cloudLayerShadow", "composite.cloud-layer-shadow", 1f, 0f, 2f);
            public static final FloatSetting CLOUD_GAP_RAYS =
                    clampedFloat("caustica.rt.cloudGapRays", "composite.cloud-gap-rays", 1f, 0f, 2f);
            public static final FloatSetting SUN_ANGULAR_RADIUS =
                    radians("caustica.rt.sunAngularRadius", "composite.sun-angular-radius-deg", 0.6f);
            public static final FloatSetting MOON_ANGULAR_RADIUS =
                    radians("caustica.rt.moonAngularRadius", "composite.moon-angular-radius-deg", 1.5f);
            public static final FloatSetting SUN_NOON_SOUTH_TILT =
                    radians("caustica.rt.sunNoonSouthDeg", "composite.sun-noon-south-tilt-deg", 30.0f);
            public static final FloatSetting JITTER_SIGN_X =
                    finiteFloat("caustica.rt.jitterSignX", "composite.jitter-sign-x", 1.0f);
            public static final FloatSetting JITTER_SIGN_Y =
                    finiteFloat("caustica.rt.jitterSignY", "composite.jitter-sign-y", -1.0f);

            private static String sanitizeCloudMode(String value) {
                return value != null && "volume".equalsIgnoreCase(value.trim()) ? "volume" : "planar";
            }

            private Composite() {
            }
        }

        public static final class Terrain {
            // External keys retain their historical "per-tick" names for config compatibility; terrain
            // streaming is render-pass driven and these Java names reflect the actual scheduling unit.
            public static final IntSetting ASYNC_DISPATCH_PER_PASS =
                    intAtLeast("caustica.rt.asyncDispatchPerTick", "terrain.async-dispatch-per-tick", 32, 0);
            public static final IntSetting COMPLETION_RESULTS_PER_PASS =
                    intAtLeast("caustica.rt.sectionResultsPerTick", "terrain.section-results-per-tick", 32, 0);
            public static final IntSetting MAX_INFLIGHT_SECTIONS =
                    intAtLeast("caustica.rt.maxInflightSections", "terrain.max-inflight-sections", 32, 0);
            public static final IntSetting UPLOAD_KIB_PER_PASS =
                    intAtLeast("caustica.rt.uploadKiBPerPass", "terrain.upload-kib-per-pass", 2048, 0);
            public static final IntSetting SECTION_TABLE_INITIAL_CAPACITY =
                    intAtLeast("caustica.rt.sectionTableInitialCapacity", "terrain.section-table-initial-capacity", 512, 1);
            public static final IntSetting REBASE_DISTANCE_BLOCKS =
                    intAtLeast("caustica.rt.rebaseDistanceBlocks", "terrain.rebase-distance-blocks", 128, 0);
            public static final BooleanSetting BLAS_COMPACTION =
                    bool("caustica.rt.blasCompaction", "terrain.blas-compaction", true);

            private Terrain() {
            }
        }

        /** RIS block-emitter lights. {@code ris-candidates = 0} disables everything. */
        public static final class Lights {
            public static final IntSetting RIS_CANDIDATES =
                    intAtLeast("caustica.rt.risCandidates", "lights.ris-candidates", 8, 0);
            public static final FloatSetting MIN_FILL_RATIO =
                    finiteFloat("caustica.rt.lightMinFillRatio", "lights.min-fill-ratio", 0.25f);
            // Per-frame shared 256-slot local / 8192-slot global presample pools cause frame-wide
            // correlated strobing in dense multi-light scenes (e.g. indoor lamps with p < 1/256).
            // Default off: each pixel draws independently from the O(1) Vose alias tables while
            // retaining exact single-light cell inline encoding.
            public static final BooleanSetting PRESAMPLE_POOL =
                    bool("caustica.rt.lightPresamplePool", "lights.presample-pool", false);
            public static final BooleanSetting RADIANCE_CACHE =
                    bool("caustica.rt.radianceCache", "lights.radiance-cache", true);
            public static final BooleanSetting CHECKERBOARD_DIFFUSE_GI =
                    bool("caustica.rt.checkerboardDiffuseGi", "lights.checkerboard-diffuse-gi", true);
            public static final BooleanSetting HANDHELD_LIGHT =
                    bool("caustica.rt.handheldLight", "lights.handheld-light", true);
            public static final BooleanSetting STATS = bool("caustica.rt.lightStats", "lights.stats", false);
            public static final BooleanSetting DUMP = bool("caustica.rt.lightDump", "lights.dump", false);
            public static final IntSetting DUMP_RADIUS =
                    intAtLeast("caustica.rt.lightDumpRadius", "lights.dump-radius", 12, 1);

            private Lights() {
            }
        }

        public static final class Omm {
            public static final BooleanSetting ENABLED = bool("caustica.rt.omm", "omm.enabled", true);
            public static final IntSetting SUBDIVISION =
                    clampedInt("caustica.rt.ommSubdivision", "omm.subdivision", 4, 0, 6);
            public static final BooleanSetting STATS = bool("caustica.rt.ommStats", "omm.stats", false);

            private Omm() {
            }
        }

        public static final class Entities {
            public static final BooleanSetting ENABLED = bool("caustica.rt.entities", "entities.enabled", true);
            public static final BooleanSetting PARTICLES_ENABLED =
                    bool("caustica.rt.particles", "particles.enabled", true);
            public static final BooleanSetting GLOW_ENABLED =
                    bool("caustica.rt.glow", "entities.glow.enabled", true);
            public static final BooleanSetting NAME_TAGS_ENABLED =
                    bool("caustica.rt.nameTags", "entities.name-tags.enabled", true);
            /** Debug-only: render each model submission twice and require bitwise-identical CPU captures. */
            public static final BooleanSetting CAPTURE_PARITY =
                    bool("caustica.rt.entityCaptureParity", "entities.debug.capture-parity", false);
            public static final IntSetting MAX_ORDINARY_ENTITIES =
                    intAtLeast("caustica.rt.maxOrdinaryEntities", "entities.max-ordinary-entities", 1024, 0);
            public static final IntSetting MAX_BLOCK_ENTITIES =
                    intAtLeast("caustica.rt.maxBlockEntities", "entities.block-entities.max-entities", 1024, 0);
            public static final IntSetting MAX_PARTICLES =
                    intAtLeast("caustica.rt.maxParticles", "particles.max-particles", 1024, 0);
            public static final IntSetting BE_VIEW_CHUNKS =
                    intAtLeast("caustica.rt.beViewChunks", "entities.block-entities.view-chunks", 8, 0);
            public static final IntSetting BE_BUILDS_PER_FRAME =
                    intAtLeast("caustica.rt.beBuildsPerFrame", "entities.block-entities.builds-per-frame", 64, 0);
            public static final BooleanSetting REFIT_ENABLED =
                    bool("caustica.rt.entityRefit", "entities.refit.enabled", true);

            private Entities() {
            }

            public static int maxEntities() {
                return Math.addExact(Math.addExact(
                        MAX_ORDINARY_ENTITIES.value(), MAX_BLOCK_ENTITIES.value()), MAX_PARTICLES.value());
            }

            public static int entityListCapacity() {
                return Math.max(16, maxEntities());
            }

            public static int entityMapCapacity() {
                // Fastutil expected-size constructors apply their own load-factor headroom.
                return Math.max(16, MAX_ORDINARY_ENTITIES.value());
            }
        }

        public static final class EntityTextures {
            public static final IntSetting MAX_TEXTURES =
                    intAtLeast("caustica.rt.maxEntityTextures", "entities.textures.max-textures", 256, 1);
            public static final BooleanSetting PBR = bool("caustica.rt.entityPbr", "entities.textures.pbr", true);

            private EntityTextures() {
            }
        }

        public static final class Overlay {
            public static final BooleanSetting BLOCK_OUTLINE_ENABLED =
                    bool("caustica.rt.blockOutline", "overlay.block-outline.enabled", true);

            private Overlay() {
            }
        }

        public static final class DlssRr {
            public static final BooleanSetting ENABLED = bool("caustica.rt.dlssRr", "dlss-rr.enabled", true);
            public static final BooleanSetting MIRROR_PSR =
                    bool("caustica.rt.mirrorPsr", "dlss-rr.mirror-psr", false);
            public static final BooleanSetting MULTI_MIRROR_PSR =
                    bool("caustica.rt.multiMirrorPsr", "dlss-rr.multi-mirror-psr", true);
            public static final IntSetting PSR_MIRROR_LIMIT =
                    intAtLeast("caustica.rt.psrMirrorLimit", "dlss-rr.psr-mirror-limit", 4, 1);
            public static final BooleanSetting EMISSIVE_PSR =
                    bool("caustica.rt.emissivePsr", "dlss-rr.emissive-psr", false);
            public static final BooleanSetting GLASS_PSR =
                    bool("caustica.rt.glassPsr", "dlss-rr.glass-psr", false);
            public static final BooleanSetting DIRECT_GLASS_PSR =
                    bool("caustica.rt.directGlassPsr", "dlss-rr.direct-glass-psr", false);
            public static final BooleanSetting FLAT_GLASS_OPTICS =
                    bool("caustica.rt.flatGlassOptics", "dlss-rr.flat-glass-optics", false);
            public static final BooleanSetting TRANSMITTED_MIRROR_PSR =
                    bool("caustica.rt.transmittedMirrorPsr", "dlss-rr.transmitted-mirror-psr", false);
            public static final BooleanSetting GLASS_TIR_PSR =
                    bool("caustica.rt.glassTirPsr", "dlss-rr.glass-tir-psr", false);
            public static final BooleanSetting GLASS_WEDGE_PSR =
                    bool("caustica.rt.glassWedgePsr", "dlss-rr.glass-wedge-psr", false);
            public static final BooleanSetting GLASS_EDGE_FALLBACK =
                    bool("caustica.rt.glassEdgeFallback", "dlss-rr.glass-edge-fallback", false);
            public static final BooleanSetting GLASS_DISOCCLUSION_MASK =
                    bool("caustica.rt.glassDisocclusionMask", "dlss-rr.glass-disocclusion-mask", false);
            public static final BooleanSetting RESET_HISTORY_EVERY_FRAME =
                    bool("caustica.rt.rrResetEveryFrame", "dlss-rr.reset-history-every-frame", false);
            public static final BooleanSetting CUTOUT_COVERAGE =
                    bool("caustica.rt.cutoutCoverage", "dlss-rr.cutout-coverage", false);
            public static final IntSetting PRESET = intValue("caustica.rt.dlssRr.preset", "dlss-rr.preset", 0);
            public static final IntSetting QUALITY = intValue("caustica.rt.dlssRr.quality", "dlss-rr.quality", 0);

            private DlssRr() {
            }
        }

        /** DLSS Frame Generation. Default off; gated additionally by hardware/driver availability. */
        public static final class Fg {
            public static final BooleanSetting ENABLED = bool("caustica.rt.fg", "frame-generation.enabled", false);
            public static final BooleanSetting FRAME_PACING =
                    bool("caustica.rt.fg.framePacing", "frame-generation.frame-pacing", true);
            public static final BooleanSetting LITE_MODE =
                    bool("caustica.rt.fg.liteMode", "frame-generation.lite-mode", false);
            public static final IntSetting MULTI_FRAME_COUNT =
                    intAtLeast("caustica.rt.fg.multiFrameCount", "frame-generation.multi-frame-count", 1, 1);

            private Fg() {
            }
        }

        /**
         * NVIDIA Reflex ({@code VK_NV_low_latency2}). Default off; gated additionally by device support.
         * Phase 0 (extension + capability probe only, see {@code RtDeviceBringup}/{@code RtReflex}) — the
         * per-frame sleep call + latency markers + the swapchain {@code VkSwapchainLatencyCreateInfoNV} the
         * spec requires for {@code vkSetLatencySleepModeNV} to take effect land in a later phase.
         */
        public static final class Reflex {
            public static final BooleanSetting ENABLED = bool("caustica.rt.reflex", "reflex.enabled", false);
            public static final BooleanSetting LOW_LATENCY_BOOST =
                    bool("caustica.rt.reflex.boost", "reflex.low-latency-boost", false);
            public static final IntSetting MINIMUM_INTERVAL_US =
                    intAtLeast("caustica.rt.reflex.minIntervalUs", "reflex.minimum-interval-us", 0, 0);

            private Reflex() {
            }
        }

        public static final class Exposure {
            public static final StringSetting MODE =
                    string("caustica.rt.exposure.mode", "exposure.mode", "auto", Exposure::sanitizeMode);
            public static final FloatSetting MANUAL_EV =
                    finiteFloat("caustica.rt.exposure.manualEv", "exposure.manual-ev", 0.0f);
            public static final FloatSetting KEY = exposureScale("caustica.rt.exposure.key", "exposure.key", 0.18f);
            public static final FloatSetting MIN_EV =
                    finiteFloat("caustica.rt.exposure.minEv", "exposure.min-ev", -1.5f);
            public static final FloatSetting MAX_EV =
                    finiteFloat("caustica.rt.exposure.maxEv", "exposure.max-ev", 4.0f);
            public static final FloatSetting ADAPT_UP =
                    exposureScale("caustica.rt.exposure.adaptUp", "exposure.adapt-up", 0.12f);
            public static final FloatSetting ADAPT_DOWN =
                    exposureScale("caustica.rt.exposure.adaptDown", "exposure.adapt-down", 0.35f);

            private Exposure() {
            }

            public static float minEv() {
                return Math.min(MIN_EV.value(), MAX_EV.value());
            }

            public static float maxEv() {
                return Math.max(MIN_EV.value(), MAX_EV.value());
            }

            public static float clampScale(float value) {
                return Math.clamp(value, 1.0e-4f, 1.0e4f);
            }

            private static String sanitizeMode(String value) {
                if ("auto".equalsIgnoreCase(value)) {
                    return "auto";
                }
                if ("manual".equalsIgnoreCase(value)) {
                    return "manual";
                }
                return "auto";
            }
        }

        /** Render-frame timing + hitch logging. See {@code RtFrameStats}. */
        public static final class FrameStats {
            public static final BooleanSetting ENABLED = bool("caustica.rt.frameStats", "frame-stats.enabled", false);

            private FrameStats() {
            }
        }

        /** Startup Vulkan inventory + {@code VK_EXT_device_fault} reporting on device loss. See {@code VulkanDiagnostics}. */
        public static final class Diagnostics {
            /** Heavy driver-side crash diagnostics: vendor diagnostics-config extensions (shader debug
             * info, resource tracking, automatic checkpoints, shader error reporting) and the
             * {@code deviceFaultVendorBinary} feature (vendor-format crash dump on device loss). Off by
             * default: measured ~10x BLAS build time / -20% fps when enabled. Plain {@code deviceFault}
             * reporting (fault addresses + vendor records) is always on and unaffected. Turn on only
             * while chasing a live device-loss crash. */
            public static final BooleanSetting HEAVY_CRASH_DIAGNOSTICS =
                    bool("caustica.rt.heavyCrashDiagnostics", "diagnostics.heavy-crash-diagnostics", false);

            private Diagnostics() {
            }
        }

        /**
         * HDR display output. When enabled the swapchain is created in PQ (ST.2084/HDR10 — the display-ready
         * encoding both HDR10 swapchains and DLSS Frame Generation require; whatever pixel format the surface
         * pairs with that color space, commonly a 10-bit UNORM), falling back to SDR if the surface doesn't
         * advertise it. The nit values drive the scene-HDR → display mapping: SDR paper white maps to
         * {@code paperWhiteNits}, and highlights roll off toward {@code peakNits}.
         */
        public static final class Hdr {
            public static final BooleanSetting ENABLED = bool("caustica.rt.hdr", "hdr.enabled", false);
            public static final FloatSetting PAPER_WHITE_NITS =
                    clampedFloat("caustica.rt.hdr.paperWhiteNits", "hdr.paper-white-nits", 200.0f, 80.0f, 500.0f);
            public static final FloatSetting PEAK_NITS =
                    clampedFloat("caustica.rt.hdr.peakNits", "hdr.peak-nits", 1000.0f, 80.0f, 5000.0f);

            // Snapshot of ENABLED as resolved at startup (system property / config file), before any
            // in-session edit from the options screen. The swapchain's pixel format (PQ vs SDR) is fixed
            // at surface-creation time, so flipping ENABLED later cannot change what's actually presented
            // until a restart — every runtime/rendering check reads this frozen value via enabled(),
            // never ENABLED directly, so the live toggle is a no-op for the current session.
            private static final boolean ENABLED_AT_STARTUP = ENABLED.value();

            private Hdr() {
            }

            /** Whether the HDR display path (world HDR + PQ swapchain + UI overlay) is active this session. */
            public static boolean enabled() {
                return ENABLED_AT_STARTUP;
            }

            /** Whether {@link #ENABLED} has been changed since startup and needs a restart to take effect. */
            public static boolean pendingRestart() {
                return ENABLED.value() != ENABLED_AT_STARTUP;
            }

            /** Absolute nits SDR paper white maps to in the PQ encode (ST.2084 is referenced to 10000 nits). */
            public static float paperWhiteNits() {
                return PAPER_WHITE_NITS.value();
            }

            /** Highlight headroom above paper white, in paper-white-referred units ({@code >= 1}). */
            public static float headroom() {
                return Math.max(1.0f, PEAK_NITS.value() / Math.max(1.0f, PAPER_WHITE_NITS.value()));
            }
        }
    }

    public static final class Ngx {
        public static final OptionalStringSetting PATH = optionalString("caustica.ngx.path", "ngx.path");

        private Ngx() {
        }
    }

    private static BooleanSetting bool(String key, String tomlPath, boolean fallback) {
        return new BooleanSetting(key, tomlPath, fallback);
    }

    private static StringSetting string(String key, String tomlPath, String fallback, UnaryOperator<String> sanitize) {
        return new StringSetting(key, tomlPath, fallback, sanitize);
    }

    private static OptionalStringSetting optionalString(String key, String tomlPath) {
        return new OptionalStringSetting(key, tomlPath);
    }

    private static IntSetting intValue(String key, String tomlPath, int fallback) {
        return new IntSetting(key, tomlPath, fallback, v -> v);
    }

    private static IntSetting intAtLeast(String key, String tomlPath, int fallback, int min) {
        return new IntSetting(key, tomlPath, fallback, v -> Math.max(min, v));
    }

    private static IntSetting clampedInt(String key, String tomlPath, int fallback, int min, int max) {
        return new IntSetting(key, tomlPath, fallback, v -> Math.clamp(v, min, max));
    }

    private static FloatSetting finiteFloat(String key, String tomlPath, float fallback) {
        return new FloatSetting(key, tomlPath, fallback, v -> v, v -> v, v -> Double.isFinite(v) ? v : fallback);
    }

    private static FloatSetting exposureScale(String key, String tomlPath, float fallback) {
        return new FloatSetting(key, tomlPath, fallback, v -> v, v -> v, v -> Math.clamp(v, 1.0e-4, 1.0e4));
    }

    private static FloatSetting clampedFloat(String key, String tomlPath, float fallback, float min, float max) {
        return new FloatSetting(key, tomlPath, fallback, v -> v, v -> v, v -> Math.clamp(v, min, max));
    }

    private static FloatSetting radians(String key, String tomlPath, float fallbackDegrees) {
        return new FloatSetting(key, tomlPath, fallbackDegrees, Math::toRadians, Math::toDegrees, v -> Double.isFinite(v) ? v : 0.0);
    }

    private static int defaultWorkerThreads() {
        return Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4);
    }
}
