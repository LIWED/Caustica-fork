package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.CausticaConfig.Rt.DlssRr;
import dev.comfyfluffy.caustica.rt.pipeline.RtDlssRr;
import dev.comfyfluffy.caustica.rt.pipeline.RtDlssRr.Evaluation;
import dev.comfyfluffy.caustica.rt.pipeline.RtDlssRr.MaskSupport;

/** Shared PSR policy and the most recent renderer outcome. No pixel data is sampled here. */
public final class RtOpticalGuideStatus {
    private static final int MIRROR_DEPTH_MASK = 15;
    private static volatile Frame lastFrame;

    public enum Guide {
        MIRROR(1 << 15, "mirrorPsr"),
        MULTI_MIRROR(1 << 18, "multiMirrorPsr"),
        EMISSIVE(16, "emissivePsr"),
        REFLECTED_GLASS(32, "glassPsr"),
        DIRECT_GLASS(64, "directGlassPsr"),
        FLAT_NORMALS(128, "flatGlassOptics"),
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

        private boolean in(int flags) {
            return (flags & bit) != 0;
        }

        private int requested(boolean enabled) {
            return enabled ? bit : 0;
        }
    }

    public enum State {
        ALLOWED("allowed"), MASK_SUBMITTED("maskSubmitted"), OFF("off"), REQUESTED("requested"),
        NO_WORLD("noWorld"), RR_OFF("rrOff"), RR_UNAVAILABLE("rrUnavailable"),
        DEBUG_VIEW("debugView"), FRAME_GENERATION("frameGeneration"), DISTANT_HORIZONS("distantHorizons"),
        DEPTH_OF_FIELD("depthOfField"), MOTION_BLUR("motionBlur"), MIRROR_REQUIRED("mirrorRequired"),
        MORE_BOUNCES_REQUIRED("moreBouncesRequired"), DIRECT_REQUIRED("directRequired"),
        NORMALS_REQUIRED("normalsRequired"), TIR_REQUIRED("tirRequired"),
        OPTICAL_SOLVER_REQUIRED("opticalSolverRequired"), BRIDGE_REQUIRED("bridgeRequired");

        private final String suffix;

        State(String suffix) {
            this.suffix = suffix;
        }

        public String translationKey() {
            return "caustica.options.rt.guideStatus." + suffix;
        }
    }

    record Inputs(int debugView, boolean rr, boolean incompatibleFg, boolean dh, boolean dof, boolean blur,
                  int requested, int maxBounces, int mirrorLimit) {
        boolean rrPath() {
            return rr && debugView == 0;
        }

        boolean psrVariant() {
            return psrVariantRequested(debugView, rr, incompatibleFg, dh, dof, blur,
                    Guide.MIRROR.in(requested), Guide.DIRECT_GLASS.in(requested));
        }

        State compatibility(boolean distantFrame) {
            return blocker(rr, incompatibleFg, dh || distantFrame, dof, blur);
        }

        boolean fgMirrorMotionAllowed() {
            return rrPath() && compatibility(false) == null && Guide.MIRROR.in(requested);
        }

        int mirrorDepth() {
            return Guide.MULTI_MIRROR.in(requested) ? Math.min(maxBounces, Math.clamp(mirrorLimit, 1, 8)) : 1;
        }

        Plan resolve(boolean distantFrame, MaskSupport maskSupport) {
            State blocked = compatibility(distantFrame);
            boolean mirror = blocked == null && debugView != 10 && Guide.MIRROR.in(requested);
            int options = requested & Guide.FLAT_NORMALS.bit;
            if (mirror) options |= mirrorDepth() | (requested & (Guide.EMISSIVE.bit | Guide.REFLECTED_GLASS.bit));
            if (blocked == null && Guide.DIRECT_GLASS.in(requested)) options |= Guide.DIRECT_GLASS.bit;
            if (blocked == null) {
                if (mirror) options |= eligible(Guide.TRANSMITTED_MIRROR);
                options |= eligible(Guide.TIR) | eligible(Guide.WEDGE) | eligible(Guide.EDGE_FALLBACK);
            }
            if (Guide.TIR.in(options) && (debugView == 10
                    || (rrPath() && Guide.HISTORY_MASK.in(requested) && maskSupport == MaskSupport.PRESENT))) {
                options |= Guide.HISTORY_MASK.bit;
            }
            return new Plan(blocked, mirror ? Guide.MIRROR.bit : 0, options);
        }

        private int eligible(Guide guide) {
            return guide.in(requested) && dependency(guide) == null ? guide.bit : 0;
        }

        private State dependency(Guide guide) {
            return switch (guide) {
                case MULTI_MIRROR, EMISSIVE, REFLECTED_GLASS, TRANSMITTED_MIRROR ->
                    !Guide.MIRROR.in(requested) ? State.MIRROR_REQUIRED
                        : guide == Guide.MULTI_MIRROR && mirrorDepth() <= 1 ? State.MORE_BOUNCES_REQUIRED
                        : guide == Guide.TRANSMITTED_MIRROR && !Guide.DIRECT_GLASS.in(requested) ? State.DIRECT_REQUIRED
                        : null;
                case TIR, WEDGE, EDGE_FALLBACK, HISTORY_MASK ->
                    !Guide.DIRECT_GLASS.in(requested) ? State.DIRECT_REQUIRED
                        : !Guide.FLAT_NORMALS.in(requested) ? State.NORMALS_REQUIRED
                        : guide == Guide.HISTORY_MASK && !Guide.TIR.in(requested) ? State.TIR_REQUIRED
                        : guide == Guide.EDGE_FALLBACK && (requested & (Guide.TIR.bit | Guide.WEDGE.bit)) == 0
                            ? State.OPTICAL_SOLVER_REQUIRED : null;
                default -> null;
            };
        }
    }

    record Plan(State blocker, int flags, int options) {
        boolean mask() { return Guide.HISTORY_MASK.in(options); }

        boolean allows(Guide guide) {
            return switch (guide) {
                case MIRROR -> Guide.MIRROR.in(flags);
                case MULTI_MIRROR -> Guide.MIRROR.in(flags) && (options & MIRROR_DEPTH_MASK) > 1;
                default -> guide.in(options);
            };
        }
    }

    record Frame(Inputs inputs, Plan plan, MaskSupport maskSupport, Evaluation evaluation) {}

    private RtOpticalGuideStatus() {}

    static boolean incompatibleFrameGeneration(boolean fg, boolean hdr, int generatedFrames) {
        return fg && (hdr || generatedFrames != 1);
    }

    private static State blocker(boolean rr, boolean incompatibleFg, boolean dh, boolean dof, boolean blur) {
        if (!rr) return State.RR_OFF;
        if (incompatibleFg) return State.FRAME_GENERATION;
        if (dh) return State.DISTANT_HORIZONS;
        if (dof) return State.DEPTH_OF_FIELD;
        if (blur) return State.MOTION_BLUR;
        return null;
    }

    public static boolean psrVariantRequested(int debugView, boolean rr, boolean incompatibleFg, boolean dh,
            boolean dof, boolean blur, boolean mirror, boolean direct) {
        if (debugView == 8 || debugView == 9 || debugView == 10) return true;
        return blocker(rr, incompatibleFg, dh, dof, blur) == null && (mirror || direct);
    }

    static Inputs readInputs(int debugView, boolean incompatibleFg, boolean dh, boolean dof, boolean blur, int maxBounces) {
        int requests = Guide.MIRROR.requested(DlssRr.MIRROR_PSR.value())
                | Guide.MULTI_MIRROR.requested(DlssRr.MULTI_MIRROR_PSR.value())
                | Guide.EMISSIVE.requested(DlssRr.EMISSIVE_PSR.value())
                | Guide.REFLECTED_GLASS.requested(DlssRr.GLASS_PSR.value())
                | Guide.DIRECT_GLASS.requested(DlssRr.DIRECT_GLASS_PSR.value())
                | Guide.FLAT_NORMALS.requested(DlssRr.FLAT_GLASS_OPTICS.value())
                | Guide.TRANSMITTED_MIRROR.requested(DlssRr.TRANSMITTED_MIRROR_PSR.value())
                | Guide.TIR.requested(DlssRr.GLASS_TIR_PSR.value())
                | Guide.WEDGE.requested(DlssRr.GLASS_WEDGE_PSR.value())
                | Guide.EDGE_FALLBACK.requested(DlssRr.GLASS_EDGE_FALLBACK.value())
                | Guide.HISTORY_MASK.requested(DlssRr.GLASS_DISOCCLUSION_MASK.value());
        return new Inputs(debugView, RtDlssRr.enabled(), incompatibleFg, dh, dof, blur, requests, maxBounces,
                DlssRr.PSR_MIRROR_LIMIT.value());
    }

    static void observe(Frame frame) {
        lastFrame = frame;
    }

    static void clear() {
        lastFrame = null;
    }

    public static Menu menu(boolean inWorld) {
        var rr = RtDlssRr.INSTANCE;
        return new Menu(RtComposite.opticalGuideInputs(), inWorld, rr.unavailable(), rr.maskSupport(), lastFrame);
    }

    public record Menu(Inputs current, boolean inWorld, boolean rrUnavailable, MaskSupport maskSupport, Frame last) {
        public State state(Guide guide) {
            if (!guide.in(current.requested)) return State.OFF;
            if (!inWorld) return State.NO_WORLD;
            Frame matching = last != null && last.inputs.equals(current) ? last : null;
            if (guide == Guide.FLAT_NORMALS) {
                return matching != null && matching.plan.allows(guide) ? State.ALLOWED : State.REQUESTED;
            }
            State dependency = current.dependency(guide);
            if (dependency != null) return dependency;
            if (current.debugView != 0) return State.DEBUG_VIEW;
            State blocked = matching == null ? current.compatibility(false) : matching.plan.blocker;
            if (blocked != null) return blocked;
            if (rrUnavailable || (matching != null && matching.evaluation == Evaluation.UNAVAILABLE)) {
                return State.RR_UNAVAILABLE;
            }
            if (guide == Guide.HISTORY_MASK && maskSupport == MaskSupport.MISSING) return State.BRIDGE_REQUIRED;
            if (matching == null || !matching.plan.allows(guide)
                    || !current.psrVariant() || !matching.evaluation.successful()) return State.REQUESTED;
            if (guide == Guide.HISTORY_MASK) {
                return maskSupport == MaskSupport.PRESENT && matching.maskSupport == maskSupport
                        && matching.evaluation == Evaluation.MASK_SUBMITTED ? State.MASK_SUBMITTED : State.ALLOWED;
            }
            return State.ALLOWED;
        }
    }
}
