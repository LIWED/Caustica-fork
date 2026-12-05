package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.CausticaConfig;
import dev.comfyfluffy.caustica.rt.pipeline.RtDlssRr;

/**
 * Reports whether a guide reached the last successful RR evaluation. Pixel-level
 * acceptance still depends on the shader's optical path checks.
 */
public final class RtOpticalGuideStatus {
    private static final int MIRROR_DEPTH_MASK = 15;
    private static final int NORMALS = 128;
    private static final int OBSERVED = 1 << 16;
    private static final int RR_EVALUATED = 1 << 17;
    private static volatile int lastFrame;

    public enum Guide {
        MIRROR(1 << 15, "mirrorPsr"),
        MULTI_MIRROR(1 << 18, "multiMirrorPsr"),
        EMISSIVE(16, "emissivePsr"),
        REFLECTED_GLASS(32, "glassPsr"),
        DIRECT_GLASS(64, "directGlassPsr"),
        TRANSMITTED_MIRROR(256, "transmittedMirrorPsr"),
        TIR(512, "glassTirPsr"),
        WEDGE(1024, "glassWedgePsr"),
        EDGE_FALLBACK(2048, "glassEdgeFallback"),
        HISTORY_MASK(4096, "glassDisocclusionMask");

        private final int bit;
        private final String option;

        Guide(int bit, String option) {
            this.bit = bit;
            this.option = option;
        }

        public String titleKey() {
            return "caustica.options.rt." + option;
        }
    }

    public enum State {
        ACTIVE("active"), OFF("off"), NO_WORLD("noWorld"),
        RR_OFF("rrOff"), DEBUG_VIEW("debugView"), FRAME_GENERATION("frameGeneration"),
        DISTANT_HORIZONS("distantHorizons"), DEPTH_OF_FIELD("depthOfField"),
        MOTION_BLUR("motionBlur"), MIRROR_REQUIRED("mirrorRequired"),
        DIRECT_REQUIRED("directRequired"), NORMALS_REQUIRED("normalsRequired"),
        TIR_REQUIRED("tirRequired"), OPTICAL_SOLVER_REQUIRED("opticalSolverRequired"),
        BRIDGE_REQUIRED("bridgeRequired"), WAITING_FOR_FRAME("waitingForFrame"),
        RR_NOT_EVALUATED("rrNotEvaluated"), NOT_SUBMITTED("notSubmitted");

        private final String suffix;

        State(String suffix) {
            this.suffix = suffix;
        }

        public String translationKey() {
            return "caustica.options.rt.guideStatus." + suffix;
        }
    }

    private RtOpticalGuideStatus() {}

    /** A null result indicates that the virtual guides can be constructed. */
    public static State compatibilityBlocker(boolean rrGuides, boolean fg,
            boolean distant, boolean dof, boolean blur) {
        if (!rrGuides) return State.RR_OFF;
        if (fg) return State.FRAME_GENERATION;
        if (distant) return State.DISTANT_HORIZONS;
        if (dof) return State.DEPTH_OF_FIELD;
        if (blur) return State.MOTION_BLUR;
        return null;
    }

    static void observe(int frame) {
        lastFrame = frame;
    }

    static int frameBits(boolean rrDone, boolean psrVariant, boolean mirror, int options) {
        if (!rrDone) return OBSERVED;
        if (!psrVariant) return OBSERVED | RR_EVALUATED;
        int frame = OBSERVED | RR_EVALUATED | options;
        if (mirror) frame |= Guide.MIRROR.bit;
        if (mirror && (options & MIRROR_DEPTH_MASK) > 1) frame |= Guide.MULTI_MIRROR.bit;
        return frame;
    }

    static void clear() {
        lastFrame = 0;
    }

    private static int requested() {
        return (CausticaConfig.Rt.DlssRr.MIRROR_PSR.value() ? Guide.MIRROR.bit : 0)
                | (CausticaConfig.Rt.DlssRr.MULTI_MIRROR_PSR.value() ? Guide.MULTI_MIRROR.bit : 0)
                | (CausticaConfig.Rt.DlssRr.EMISSIVE_PSR.value() ? Guide.EMISSIVE.bit : 0)
                | (CausticaConfig.Rt.DlssRr.GLASS_PSR.value() ? Guide.REFLECTED_GLASS.bit : 0)
                | (CausticaConfig.Rt.DlssRr.DIRECT_GLASS_PSR.value() ? Guide.DIRECT_GLASS.bit : 0)
                | (CausticaConfig.Rt.DlssRr.TRANSMITTED_MIRROR_PSR.value() ? Guide.TRANSMITTED_MIRROR.bit : 0)
                | (CausticaConfig.Rt.DlssRr.GLASS_TIR_PSR.value() ? Guide.TIR.bit : 0)
                | (CausticaConfig.Rt.DlssRr.GLASS_WEDGE_PSR.value() ? Guide.WEDGE.bit : 0)
                | (CausticaConfig.Rt.DlssRr.GLASS_EDGE_FALLBACK.value() ? Guide.EDGE_FALLBACK.bit : 0)
                | (CausticaConfig.Rt.DlssRr.GLASS_DISOCCLUSION_MASK.value() ? Guide.HISTORY_MASK.bit : 0)
                | (CausticaConfig.Rt.DlssRr.FLAT_GLASS_OPTICS.value() ? NORMALS : 0);
    }

    public static State state(Guide guide, boolean inWorld) {
        return state(guide, requested(), inWorld, RtComposite.opticalGuideBlocker(),
                RtDlssRr.INSTANCE.hasDisocclusionMask(), lastFrame);
    }

    static State state(Guide guide, int requested, boolean inWorld, State blocker, boolean bridge, int frame) {
        if ((requested & guide.bit) == 0) return State.OFF;
        if ((guide == Guide.MULTI_MIRROR || guide == Guide.EMISSIVE
                || guide == Guide.REFLECTED_GLASS || guide == Guide.TRANSMITTED_MIRROR)
                && (requested & Guide.MIRROR.bit) == 0) return State.MIRROR_REQUIRED;
        if ((guide == Guide.TRANSMITTED_MIRROR || guide == Guide.TIR
                || guide == Guide.WEDGE || guide == Guide.EDGE_FALLBACK || guide == Guide.HISTORY_MASK)
                && (requested & Guide.DIRECT_GLASS.bit) == 0) return State.DIRECT_REQUIRED;
        if ((guide == Guide.TIR || guide == Guide.WEDGE || guide == Guide.EDGE_FALLBACK || guide == Guide.HISTORY_MASK)
                && (requested & NORMALS) == 0) return State.NORMALS_REQUIRED;
        if (guide == Guide.HISTORY_MASK && (requested & Guide.TIR.bit) == 0) return State.TIR_REQUIRED;
        if (guide == Guide.EDGE_FALLBACK && (requested & (Guide.TIR.bit | Guide.WEDGE.bit)) == 0)
            return State.OPTICAL_SOLVER_REQUIRED;
        if (!inWorld) return State.NO_WORLD;
        if (blocker != null) return blocker;
        if ((frame & OBSERVED) == 0) return State.WAITING_FOR_FRAME;
        if ((frame & RR_EVALUATED) == 0) return State.RR_NOT_EVALUATED;
        if (guide == Guide.HISTORY_MASK && !bridge) return State.BRIDGE_REQUIRED;
        return (frame & guide.bit) != 0 ? State.ACTIVE : State.NOT_SUBMITTED;
    }
}
