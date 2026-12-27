package dev.comfyfluffy.caustica.rt;

import static dev.comfyfluffy.caustica.rt.RtOpticalGuideStatus.Guide.*;
import static dev.comfyfluffy.caustica.rt.RtOpticalGuideStatus.State.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.comfyfluffy.caustica.rt.RtOpticalGuideStatus.Frame;
import dev.comfyfluffy.caustica.rt.RtOpticalGuideStatus.Inputs;
import dev.comfyfluffy.caustica.rt.RtOpticalGuideStatus.Menu;
import dev.comfyfluffy.caustica.rt.pipeline.RtDlssRr.Evaluation;
import dev.comfyfluffy.caustica.rt.pipeline.RtDlssRr.MaskSupport;
import org.junit.jupiter.api.Test;

class RtOpticalGuideStatusTest {
    private static final int MIRROR_FLAG = 1 << 15;
    private static final int MULTI_REQUEST = 1 << 18;
    private static final int GLASS = 64 | 128 | 512 | 4096;

    @Test
    void onlyAllowsOpticalGuidesWithSdrTwoTimesFrameGeneration() {
        assertFalse(RtOpticalGuideStatus.incompatibleFrameGeneration(false, true, 3));
        assertFalse(RtOpticalGuideStatus.incompatibleFrameGeneration(true, false, 1));
        assertTrue(RtOpticalGuideStatus.incompatibleFrameGeneration(true, true, 1));
        assertTrue(RtOpticalGuideStatus.incompatibleFrameGeneration(true, false, 2));
        for (boolean dof : new boolean[]{false, true}) {
            for (boolean blur : new boolean[]{false, true}) {
                var supported = new Inputs(0, true,
                        RtOpticalGuideStatus.incompatibleFrameGeneration(true, false, 1),
                        false, dof, blur, GLASS | MIRROR_FLAG, 8, 4);
                assertTrue(supported.psrVariant());
                var plan = supported.resolve(false, MaskSupport.PRESENT);
                assertTrue(plan.allows(DIRECT_GLASS));
                assertTrue(plan.allows(MIRROR));
                assertTrue(plan.allows(TIR));
                assertTrue(supported.fgMirrorMotionAllowed());
                assertTrue(plan.mask());
                assertFalse(supported.resolve(false, MaskSupport.MISSING).mask());
            }
        }
        assertFalse(new Inputs(0, true, false, false, false, false, GLASS, 8, 4).fgMirrorMotionAllowed());
        assertFalse(new Inputs(9, true, false, false, false, false, MIRROR_FLAG, 8, 4).fgMirrorMotionAllowed());
        assertFalse(new Inputs(0, true, false, true, false, false, MIRROR_FLAG, 8, 4).fgMirrorMotionAllowed());
    }

    @Test
    void preservesLegacyFlagAndVariantRules() {
        for (int requestedBits = 0; requestedBits < 2048; requestedBits++) {
            int requested = (requestedBits & 511) << 4;
            if ((requestedBits & 512) != 0) requested |= MIRROR_FLAG;
            if ((requestedBits & 1024) != 0) requested |= MULTI_REQUEST;
            for (int runtime = 0; runtime < 128; runtime++) {
                boolean rr = (runtime & 1) != 0;
                boolean incompatibleFg = (runtime & 2) != 0;
                boolean dh = (runtime & 4) != 0;
                boolean dof = (runtime & 8) != 0;
                boolean blur = (runtime & 16) != 0;
                boolean captured = (runtime & 32) != 0;
                boolean shim = (runtime & 64) != 0;
                for (int debug : new int[]{0, 4, 8, 9, 10}) {
                    for (int bounces : new int[]{1, 8}) {
                        var inputs = new Inputs(debug, rr, incompatibleFg, dh, dof, blur, requested, bounces, 4);
                        boolean compatible = rr && !incompatibleFg && !dh && !captured;
                        boolean mirror = compatible && debug != 10 && (requested & MIRROR_FLAG) != 0;
                        int options = mirror ? ((requested & MULTI_REQUEST) != 0 ? Math.min(bounces, 4) : 1)
                                | (requested & 48) : 0;
                        if (compatible) options |= requested & 64;
                        options |= requested & 128;
                        if (mirror && (options & 64) != 0) options |= requested & 256;
                        if ((options & 192) == 192) options |= requested & 1536;
                        if ((options & 1536) != 0) options |= requested & 2048;
                        if ((options & 512) != 0 && (debug == 10
                                || (rr && debug == 0 && shim && (requested & 4096) != 0))) options |= 4096;
                        boolean variant = debug == 8 || debug == 9 || debug == 10
                                || (rr && !incompatibleFg && !dh && (requested & (MIRROR_FLAG | 64)) != 0);
                        var actual = inputs.resolve(captured, shim ? MaskSupport.PRESENT : MaskSupport.MISSING);
                        if (options != actual.options() || (mirror ? MIRROR_FLAG : 0) != actual.flags()
                                || variant != inputs.psrVariant()) {
                            fail("Legacy PSR flag mismatch for " + inputs + ", captured=" + captured + ", shim=" + shim);
                        }
                    }
                }
            }
        }
    }

    @Test
    void distinguishesEligibleAndActuallySubmittedMask() {
        var current = new Inputs(0, true, false, false, false, false, GLASS, 8, 4);
        var plan = current.resolve(false, MaskSupport.PRESENT);
        assertTrue(plan.mask());
        assertEquals(REQUESTED, new Menu(current, true, false, MaskSupport.UNKNOWN, null).state(HISTORY_MASK));
        assertEquals(ALLOWED, new Menu(current, true, false, MaskSupport.PRESENT,
                new Frame(current, plan, MaskSupport.PRESENT, Evaluation.COMPLETE)).state(HISTORY_MASK));
        var actual = new Frame(current, plan, MaskSupport.PRESENT, Evaluation.MASK_SUBMITTED);
        var menu = new Menu(current, true, false, MaskSupport.PRESENT, actual);
        assertEquals(MASK_SUBMITTED, menu.state(HISTORY_MASK));
        assertEquals(ALLOWED, menu.state(TIR));
        assertEquals(ALLOWED, menu.state(FLAT_NORMALS));
        assertEquals(NO_WORLD, new Menu(current, false, false, MaskSupport.PRESENT, actual).state(HISTORY_MASK));

        var disabled = new Inputs(0, true, false, false, false, false, GLASS & ~64, 8, 4);
        assertEquals(DIRECT_REQUIRED, new Menu(disabled, true, false, MaskSupport.PRESENT, actual).state(HISTORY_MASK));
        var reenabled = new Frame(disabled, disabled.resolve(false, MaskSupport.PRESENT),
                MaskSupport.PRESENT, Evaluation.COMPLETE);
        assertEquals(REQUESTED, new Menu(current, true, false, MaskSupport.PRESENT, reenabled).state(HISTORY_MASK));
        assertEquals(RR_UNAVAILABLE, new Menu(current, true, true, MaskSupport.UNKNOWN, null).state(HISTORY_MASK));
        assertEquals(RR_UNAVAILABLE, new Menu(current, true, false, MaskSupport.PRESENT,
                new Frame(current, plan, MaskSupport.PRESENT, Evaluation.UNAVAILABLE)).state(HISTORY_MASK));
        var oldShim = current.resolve(false, MaskSupport.MISSING);
        assertFalse(oldShim.mask());
        assertEquals(BRIDGE_REQUIRED, new Menu(current, true, false, MaskSupport.MISSING,
                new Frame(current, oldShim, MaskSupport.MISSING, Evaluation.COMPLETE)).state(HISTORY_MASK));
    }

    @Test
    void reportsExactCompatibilityAndDependencies() {
        for (int blocked = 0; blocked < 3; blocked++) {
            var inputs = new Inputs(0, blocked != 0, blocked == 1, blocked == 2,
                    true, true, GLASS, 8, 4);
            var menu = new Menu(inputs, true, false, MaskSupport.PRESENT, null);
            assertEquals(new RtOpticalGuideStatus.State[]{RR_OFF, FRAME_GENERATION, DISTANT_HORIZONS}[blocked],
                    menu.state(TIR));
            assertFalse(inputs.resolve(false, MaskSupport.PRESENT).allows(TIR));
        }
        for (boolean dof : new boolean[]{false, true}) {
            for (boolean blur : new boolean[]{false, true}) {
                var active = new Inputs(0, true, false, false, dof, blur, GLASS | MIRROR_FLAG, 8, 4);
                var plan = active.resolve(false, MaskSupport.PRESENT);
                assertTrue(plan.allows(MIRROR));
                assertTrue(plan.allows(DIRECT_GLASS));
                assertTrue(plan.allows(TIR));
                assertTrue(plan.mask());
                var frame = new Frame(active, plan, MaskSupport.PRESENT, Evaluation.MASK_SUBMITTED);
                var menu = new Menu(active, true, false, MaskSupport.PRESENT, frame);
                assertEquals(ALLOWED, menu.state(MIRROR));
                assertEquals(ALLOWED, menu.state(DIRECT_GLASS));
                assertEquals(ALLOWED, menu.state(TIR));
                assertEquals(MASK_SUBMITTED, menu.state(HISTORY_MASK));
            }
        }
        var current = new Inputs(0, true, false, false, false, false, GLASS, 8, 4);
        assertEquals(DISTANT_HORIZONS, new Menu(current, true, false, MaskSupport.PRESENT,
                new Frame(current, current.resolve(true, MaskSupport.PRESENT), MaskSupport.PRESENT,
                        Evaluation.COMPLETE)).state(TIR));
        var debug = new Inputs(10, true, false, false, false, false, GLASS | MIRROR_FLAG, 8, 4);
        var preview = debug.resolve(false, MaskSupport.MISSING);
        assertTrue(preview.mask());
        assertFalse(preview.allows(MIRROR));
        assertEquals(DEBUG_VIEW, new Menu(debug, true, false, MaskSupport.MISSING,
                new Frame(debug, preview, MaskSupport.MISSING, Evaluation.NOT_ATTEMPTED)).state(HISTORY_MASK));

        assertEquals(OFF, stateFor(TIR, 0));
        assertEquals(NORMALS_REQUIRED, stateFor(TIR, GLASS & ~128));
        assertEquals(TIR_REQUIRED, stateFor(HISTORY_MASK, GLASS & ~512));
        assertEquals(MIRROR_REQUIRED, stateFor(TRANSMITTED_MIRROR, GLASS | 256));
        assertEquals(OPTICAL_SOLVER_REQUIRED, stateFor(EDGE_FALLBACK, 64 | 128 | 2048));
        var oneBounce = new Inputs(0, true, false, false, false, false, MIRROR_FLAG | MULTI_REQUEST, 1, 4);
        assertEquals(MORE_BOUNCES_REQUIRED, new Menu(oneBounce, true, false, MaskSupport.PRESENT, null).state(MULTI_MIRROR));
    }

    private static RtOpticalGuideStatus.State stateFor(RtOpticalGuideStatus.Guide guide, int requested) {
        return new Menu(new Inputs(0, true, false, false, false, false, requested, 8, 4),
                true, false, MaskSupport.PRESENT, null).state(guide);
    }
}
