package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.CausticaConfig;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RtFrameCadenceTest {
    private static final long MS = 1_000_000L;
    private static final long REFRESH_180HZ = 5_555_556L;
    private static final long SWAP_A = 101L;
    private static final long SWAP_B = 202L;

    @Test
    void warmsUpThenPacesWithConservativeHeadroom() {
        RtFrameCadence cadence = new RtFrameCadence();
        long t = 1_000L * MS;
        long dt = 22_222_222L; // 45 real FPS -> 90 FG FPS

        // First call establishes swapchain + baseline timestamp; second call records 1st interval (warmup).
        assertEquals(0L, cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L));
        t += dt;
        assertEquals(0L, cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L));

        // 3rd call (2nd interval) activates pacing at 94% of dt/2 (~10.44 ms).
        t += dt;
        long spacing = cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
        long expected = ((dt / 2L) * RtFrameCadence.HEADROOM_NUMERATOR) / RtFrameCadence.HEADROOM_DENOMINATOR;
        assertEquals(expected, spacing, 50_000L);
    }

    @Test
    void bypassesPacingAtOrAboveHalfRefreshRate() {
        RtFrameCadence cadence = new RtFrameCadence();
        long t = 1_000L * MS;
        long dt = 11_111_111L; // 90 real FPS -> 180 FG FPS on 180 Hz display

        for (int i = 0; i < 8; i++) {
            assertEquals(0L, cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L),
                    "At 90 real FPS on 180 Hz, 1-refresh minimum already matches 50/50 cadence");
            t += dt;
        }
    }

    @Test
    void rejectsSingleFrameHitchWithoutInflatingSpacing() {
        RtFrameCadence cadence = new RtFrameCadence();
        long t = 1_000L * MS;
        long steady = 22 * MS;

        long baseline = 0L;
        for (int i = 0; i < 6; i++) {
            baseline = cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
            t += steady;
        }
        assertTrue(baseline > 9 * MS && baseline < 11 * MS);

        // Inject a single 95 ms chunk-upload hitch.
        t += 73 * MS; // total delta from previous = 95 ms
        long duringHitch = cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
        assertEquals(baseline, duringHitch, 100_000L, "Single hitch must not inflate spacing");

        // Next frame returns to steady 22 ms.
        t += steady;
        long afterHitch = cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
        assertEquals(baseline, afterHitch, 100_000L);
    }

    @Test
    void shrinksSpacingQuicklyWhenFramerateDoubles() {
        RtFrameCadence cadence = new RtFrameCadence();
        long t = 1_000L * MS;
        for (int i = 0; i < 7; i++) {
            cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
            t += 33 * MS; // 30 real FPS
        }
        long slowSpacing = cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
        assertTrue(slowSpacing > 14 * MS, "Expected ~15.5 ms spacing at 30 real FPS, got " + slowSpacing);

        // FPS jumps to 60 real FPS (16.7 ms). Within 2 fast frames spacing must drop noticeably to prevent queue buildup.
        t += 16_700_000L;
        cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
        t += 16_700_000L;
        long secondFast = cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
        assertTrue(secondFast < slowSpacing - 2 * MS,
                "Expected rapid downward adaptation on 2nd fast frame: slow=" + slowSpacing + " fast2=" + secondFast);

        t += 16_700_000L;
        long thirdFast = cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
        assertTrue(thirdFast < 10 * MS, "Expected convergence below 10 ms by 3rd fast frame, got " + thirdFast);
    }

    @Test
    void resetsOnGapSwapchainChangeOrZeroGenerated() {
        RtFrameCadence cadence = new RtFrameCadence();
        long t = 1_000L * MS;
        for (int i = 0; i < 5; i++) {
            cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
            t += 25 * MS;
        }
        assertTrue(cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L) > 10 * MS);

        // Long pause > 120 ms resets cadence and requires fresh warmup.
        t += 180 * MS;
        assertEquals(0L, cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L));
        t += 25 * MS;
        assertEquals(0L, cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L));
        t += 25 * MS;
        assertTrue(cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L) > 10 * MS);

        // Swapchain recreation resets immediately.
        t += 25 * MS;
        assertEquals(0L, cadence.spacing(SWAP_B, t, 1, REFRESH_180HZ, 0L, 0L));

        // Zero generated frames (fallback duplicate / FG off) resets.
        t += 25 * MS;
        assertEquals(0L, cadence.spacing(SWAP_B, t, 0, REFRESH_180HZ, 0L, 0L));
    }

    @Test
    void acquireBackpressureTrimsAndSevereStallDrainsQueue() {
        RtFrameCadence cadence = new RtFrameCadence();
        long t = 1_000L * MS;
        for (int i = 0; i < 6; i++) {
            cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
            t += 30 * MS;
        }
        long steady = cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
        assertTrue(steady > 13 * MS);

        // 5 ms acquire wait embedded inside a 30 ms frame implies effective render time was 25 ms, not 30 ms.
        t += 30 * MS;
        long trimmed = cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 5 * MS, 5 * MS);
        assertFalse(cadence.lastSkippedForBackpressure());
        assertTrue(trimmed < steady - MS,
                "Moderate acquire wait should trim spacing rather than inflate it: steady=" + steady + " trimmed=" + trimmed);

        // Severe 10 ms acquire stall skips pacing for one group to let the swapchain drain.
        t += 30 * MS;
        assertEquals(0L, cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 10 * MS, 10 * MS));
        assertTrue(cadence.lastSkippedForBackpressure());
    }

    @Test
    void capsSpacingAtLowFramerateAndDividesForMultiFrame() {
        RtFrameCadence cadence = new RtFrameCadence();
        long t = 1_000L * MS;
        for (int i = 0; i < 6; i++) {
            cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L);
            t += 100 * MS; // 10 real FPS -> uncapped would be 47 ms
        }
        assertEquals(RtFrameCadence.MAX_SPACING_NS,
                cadence.spacing(SWAP_A, t, 1, REFRESH_180HZ, 0L, 0L));

        // 3x MFG (generatedCount = 2 -> 3 slots per group): 30 ms -> 94% of 10 ms = 9.4 ms.
        cadence.reset();
        t = 10_000L * MS;
        long s = 0L;
        for (int i = 0; i < 6; i++) {
            s = cadence.spacing(SWAP_A, t, 2, REFRESH_180HZ, 0L, 0L);
            t += 30 * MS;
        }
        assertEquals(9_400_000L, s, 100_000L);
    }

    @Test
    void pacerLifecycleAndWaitIdleGuardsAreWiredWithoutExtPresentTiming() throws IOException {
        ClassModel surface = model("dev/comfyfluffy/caustica/mixin/VulkanGpuSurfaceMixin");
        List<InvokeInstruction> surfaceCalls = surface.methods().stream()
                .flatMap(m -> calls(m).stream()).toList();
        assertTrue(surfaceCalls.stream().anyMatch(i ->
                i.owner().name().equalsString("dev/comfyfluffy/caustica/rt/RtPresentPacer")
                        && i.name().equalsString("releaseAndWaitPacerQueue")),
                "VulkanGpuSurfaceMixin must release and drain pacerQueue before destroySwapchain/close");
        assertTrue(surfaceCalls.stream().anyMatch(i ->
                i.owner().name().equalsString("dev/comfyfluffy/caustica/rt/RtPresentPacer")
                        && i.name().equalsString("destroySwapchainSemaphores")),
                "VulkanGpuSurfaceMixin must reset paced binary semaphores after destroySwapchain");
        assertFalse(surfaceCalls.stream().anyMatch(i ->
                i.owner().name().stringValue().contains("EXTPresentTiming")
                        || i.owner().name().stringValue().contains("RtPresentTiming")),
                "Swapchain present path must not use VK_EXT_present_timing (stalls NVIDIA Windows VRR)");

        MethodModel waitIdle = model("dev/comfyfluffy/caustica/rt/RtContext").methods().stream()
                .filter(m -> m.methodName().equalsString("waitIdle")).findFirst().orElseThrow();
        List<InvokeInstruction> waitCalls = calls(waitIdle);
        int releaseIdx = -1;
        int deviceWaitIdx = -1;
        for (int i = 0; i < waitCalls.size(); i++) {
            InvokeInstruction call = waitCalls.get(i);
            if (call.owner().name().equalsString("dev/comfyfluffy/caustica/rt/RtPresentPacer")
                    && call.name().equalsString("releaseAllPending")) {
                releaseIdx = i;
            }
            if (call.name().equalsString("vkDeviceWaitIdle")) {
                deviceWaitIdx = i;
            }
        }
        assertTrue(releaseIdx >= 0 && deviceWaitIdx > releaseIdx,
                "RtContext.waitIdle must call RtPresentPacer.releaseAllPending() before vkDeviceWaitIdle()");

        ClassModel backend = model("dev/comfyfluffy/caustica/mixin/VulkanBackendMixin");
        List<InvokeInstruction> backendCalls = backend.methods().stream()
                .flatMap(m -> calls(m).stream()).toList();
        assertTrue(backendCalls.stream().anyMatch(i ->
                i.owner().name().equalsString("dev/comfyfluffy/caustica/rt/RtDeviceBringup")
                        && i.name().equalsString("reservePacerQueue")),
                "VulkanBackendMixin must reserve a dedicated FG pacer queue during device creation");
        assertTrue(backendCalls.stream().anyMatch(i ->
                i.owner().name().equalsString("dev/comfyfluffy/caustica/rt/RtDeviceBringup")
                        && i.name().equalsString("reservePresentQueue")),
                "VulkanBackendMixin must reserve an independent present queue to avoid graphicsQueue GPFIFO stalls");

        MethodModel reflexSleep = model("dev/comfyfluffy/caustica/rt/RtReflex").methods().stream()
                .filter(m -> m.methodName().equalsString("sleep")).findFirst().orElseThrow();
        assertTrue(calls(reflexSleep).stream().anyMatch(i ->
                i.owner().name().equalsString("dev/comfyfluffy/caustica/rt/RtFramePresenter")
                        && i.name().equalsString("isPacerActive")),
                "RtReflex.sleep must yield while RtPresentPacer is actively pacing to avoid serializing Frame N+1");
    }

    @Test
    void pacingSettingDefaultsOnAndHasBothTranslations() throws IOException {
        assertEquals("caustica.rt.fg.framePacing", CausticaConfig.Rt.Fg.FRAME_PACING.key());
        assertEquals("frame-generation.frame-pacing", CausticaConfig.Rt.Fg.FRAME_PACING.tomlPath());
        assertEquals(Boolean.TRUE, CausticaConfig.Rt.Fg.FRAME_PACING.defaultValue());

        for (String lang : new String[] { "/assets/caustica/lang/en_us.json", "/assets/caustica/lang/zh_cn.json" }) {
            try (InputStream in = RtFrameCadenceTest.class.getResourceAsStream(lang)) {
                assertNotNull(in, "Missing lang file " + lang);
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(text.contains("\"caustica.options.rt.frameGenerationPacing\""), lang + " missing label");
                assertTrue(text.contains("\"caustica.options.rt.frameGenerationPacing.tooltip\""), lang + " missing tooltip");
            }
        }
    }

    private static List<InvokeInstruction> calls(MethodModel method) {
        return method.code().stream().flatMap(code -> code.elementStream())
                .filter(e -> e instanceof InvokeInstruction).map(e -> (InvokeInstruction) e).toList();
    }

    private static ClassModel model(String name) throws IOException {
        try (var in = RtFrameCadenceTest.class.getResourceAsStream("/" + name + ".class")) {
            assertNotNull(in, "Missing compiled production class " + name);
            return ClassFile.of().parse(in.readAllBytes());
        }
    }
}
