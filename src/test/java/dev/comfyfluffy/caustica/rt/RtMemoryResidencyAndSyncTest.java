package dev.comfyfluffy.caustica.rt;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Regression guards for VRAM priority ordering, Reflex NPE fix, and FG UI/barrier hygiene. */
class RtMemoryResidencyAndSyncTest {

    @Test
    void memoryPriorityTiersKeepHotTargetsAboveNgxDefaultAndColdPagesBelow() {
        assertTrue(RtContext.MEMORY_PRIORITY_CRITICAL <= 1.0f);
        assertTrue(RtContext.MEMORY_PRIORITY_CRITICAL > RtContext.MEMORY_PRIORITY_HIGH);
        assertTrue(RtContext.MEMORY_PRIORITY_HIGH > RtContext.MEMORY_PRIORITY_DEFAULT);
        assertEquals(0.5f, RtContext.MEMORY_PRIORITY_DEFAULT);
        assertTrue(RtContext.MEMORY_PRIORITY_DEFAULT > RtContext.MEMORY_PRIORITY_LOW);
        assertTrue(RtContext.MEMORY_PRIORITY_LOW >= 0.0f);
    }

    @Test
    void reflexSuspendPassesNonNullSleepModeStruct() throws IOException {
        ClassModel model = loadClass("dev/comfyfluffy/caustica/rt/RtReflex");
        MethodModel suspend = model.methods().stream()
                .filter(m -> m.methodName().equalsString("suspendUncappedPacing"))
                .findFirst().orElseThrow();
        List<InvokeInstruction> calls = invocations(suspend);
        assertTrue(calls.stream().anyMatch(c -> c.owner().name().equalsString("org/lwjgl/vulkan/VkLatencySleepModeInfoNV")
                        && c.name().equalsString("lowLatencyMode")),
                "suspendUncappedPacing must build a VkLatencySleepModeInfoNV with lowLatencyMode(false) instead of passing null");
        assertTrue(calls.stream().anyMatch(c -> c.owner().name().equalsString("org/lwjgl/vulkan/NVLowLatency2")
                        && c.name().equalsString("vkSetLatencySleepModeNV")),
                "suspendUncappedPacing must still invoke vkSetLatencySleepModeNV");
    }

    @Test
    void fgInterpolateGuardsStaleUiAndEmitsMemoryBarrier() throws IOException {
        ClassModel model = loadClass("dev/comfyfluffy/caustica/rt/RtComposite");
        MethodModel interp = model.methods().stream()
                .filter(m -> m.methodName().equalsString("fgInterpolate"))
                .findFirst().orElseThrow();
        List<InvokeInstruction> calls = invocations(interp);
        int uiGuard = indexOf(calls, "dev/comfyfluffy/caustica/rt/RtUiOverlay", "wasClearedThisFrame");
        int barrier = indexOf(calls, "com/mojang/renderpearl/backend/vulkan/VulkanCommandEncoder", "memoryBarrier");
        int evaluate = indexOf(calls, "dev/comfyfluffy/caustica/rt/pipeline/RtDlssFg", "evaluate");
        assertTrue(uiGuard >= 0, "fgInterpolate must guard pUI with RtUiOverlay.wasClearedThisFrame()");
        assertTrue(barrier >= 0 && evaluate > barrier,
                "fgInterpolate must emit a memoryBarrier before calling RtDlssFg.evaluate");
    }

    private static int indexOf(List<InvokeInstruction> calls, String owner, String name) {
        for (int i = 0; i < calls.size(); i++) {
            if (calls.get(i).owner().name().equalsString(owner) && calls.get(i).name().equalsString(name)) {
                return i;
            }
        }
        return -1;
    }

    private static List<InvokeInstruction> invocations(MethodModel method) {
        return method.code().stream().flatMap(code -> code.elementStream())
                .filter(e -> e instanceof InvokeInstruction).map(e -> (InvokeInstruction) e).toList();
    }

    private static ClassModel loadClass(String internalName) throws IOException {
        try (var in = RtMemoryResidencyAndSyncTest.class.getResourceAsStream("/" + internalName + ".class")) {
            assertNotNull(in, "Missing compiled class " + internalName);
            return ClassFile.of().parse(in.readAllBytes());
        }
    }
}
