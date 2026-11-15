package dev.comfyfluffy.caustica.rt;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Check the compiled production callers, without loading Minecraft/Mixin classes or a Vulkan device. */
class RtReflexMarkerRoutingTest {
    private static final String REFLEX = "dev/comfyfluffy/caustica/rt/RtReflex";
    private static final String MIXINS = "dev/comfyfluffy/caustica/mixin/";

    @Test
    void callersCannotSupplyIndependentPresentIdsToFrameMarkers() throws IOException {
        for (String name : List.of("MinecraftMixin", "GameRendererMixin", "VulkanGpuSurfaceMixin")) {
            List<InvokeInstruction> markers = model(MIXINS + name).methods().stream()
                    .flatMap(m -> calls(m).stream()).filter(i -> reflexCall(i, "marker")).toList();
            assertFalse(markers.isEmpty(), name + " must still emit its existing markers");
            for (InvokeInstruction marker : markers) {
                assertTrue(marker.type().equalsString("(Lorg/lwjgl/vulkan/VkDevice;JI)V"),
                        name + " must let RtReflex select the application frame, not pass a WSI/sleep counter");
            }
        }
    }

    @Test
    void renderScopeHasNormalAndExceptionalCleanup() throws IOException {
        MethodModel wrapper = model(MIXINS + "MinecraftMixin").methods().stream()
                .filter(m -> calls(m).stream().anyMatch(i -> reflexCall(i, "enterRenderScope")))
                .findFirst().orElseThrow(() -> new AssertionError("renderFrame must own an application frame scope"));
        long ends = calls(wrapper).stream().filter(i -> reflexCall(i, "endRenderScope")).count();
        assertTrue(ends >= 2, "Scope cleanup must cover both normal return and the finally exception handler");
    }

    @Test
    void applicationFrameBindsAtActualRendererEntry() throws IOException {
        MethodModel renderer = model(MIXINS + "GameRendererMixin").methods().stream()
                .filter(m -> m.methodName().equalsString("caustica$beginOverlayFrame")).findFirst().orElseThrow();
        List<InvokeInstruction> calls = calls(renderer);
        int bind = indexOf(calls, "beginRenderFrame");
        int marker = indexOf(calls, "marker");
        assertTrue(bind >= 0 && marker > bind,
                "Actual renderer entry must bind the application ID before RENDERSUBMIT_START");
    }

    @Test
    void realPresentRetainsItsIndependentWsiSequence() throws IOException {
        MethodModel present = model(MIXINS + "VulkanGpuSurfaceMixin").methods().stream()
                .filter(m -> m.methodName().equalsString("caustica$presentWithReflex")).findFirst().orElseThrow();
        assertEquals(1, calls(present).stream().filter(i -> reflexCall(i, "advancePresentId")).count());
        assertTrue(calls(present).stream().anyMatch(i -> i.name().equalsString("pPresentIds")),
                "Keep the VkPresentIdKHR chain; do not fix marker IDs by removing WSI uniqueness");
    }

    @Test
    void contextualMarkerReadsApplicationStateWithoutAdvancingOtherSequences() throws IOException {
        MethodModel marker = model(REFLEX).methods().stream()
                .filter(m -> m.methodName().equalsString("marker")
                        && m.methodType().equalsString("(Lorg/lwjgl/vulkan/VkDevice;JI)V"))
                .findFirst().orElseThrow();
        List<InvokeInstruction> calls = calls(marker);
        assertTrue(calls.stream().anyMatch(i -> i.name().equalsString("pendingSimulationId")));
        assertTrue(calls.stream().anyMatch(i -> i.name().equalsString("currentRenderId")));
        assertFalse(calls.stream().anyMatch(i -> i.name().equalsString("nextPresentId")
                || i.name().equalsString("advancePresentId") || i.name().equalsString("nextSleepValue")),
                "Emitting a marker must not advance or use the WSI/sleep sequence");
    }

    private static int indexOf(List<InvokeInstruction> calls, String name) {
        for (int i = 0; i < calls.size(); i++) if (reflexCall(calls.get(i), name)) return i;
        return -1;
    }

    private static boolean reflexCall(InvokeInstruction call, String name) {
        return call.owner().name().equalsString(REFLEX) && call.name().equalsString(name);
    }

    private static List<InvokeInstruction> calls(MethodModel method) {
        return method.code().stream().flatMap(code -> code.elementStream())
                .filter(e -> e instanceof InvokeInstruction).map(e -> (InvokeInstruction) e).toList();
    }

    private static ClassModel model(String name) throws IOException {
        try (var in = RtReflexMarkerRoutingTest.class.getResourceAsStream("/" + name + ".class")) {
            assertNotNull(in, "Missing compiled production class " + name);
            return ClassFile.of().parse(in.readAllBytes());
        }
    }
}
