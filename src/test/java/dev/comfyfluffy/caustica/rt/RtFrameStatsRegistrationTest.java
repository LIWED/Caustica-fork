package dev.comfyfluffy.caustica.rt;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import static org.junit.jupiter.api.Assertions.*;

final class RtFrameStatsRegistrationTest {
    @Test void splitTracePassesUseTheProductionStageLookup() {
        // A nonzero token is the same path used after startStage() succeeds in an enabled frame.
        assertAll(
                () -> assertDoesNotThrow(() -> RtFrameStats.FRAME.endStage("frame.tracePrimary", System.nanoTime())),
                () -> assertDoesNotThrow(() -> RtFrameStats.FRAME.endStage("frame.traceIndirect", System.nanoTime())));
    }

    @Test void weatherCounterUsesTheProductionCounterLookup() {
        assertDoesNotThrow(() -> resolveCounter("weatherColumnsCaptured"));
    }

    @Test void allLiteralFrameCallSitesResolveAgainstTheActualProfile() throws Exception {
        var checks = new ArrayList<Executable>();
        var call = Pattern.compile("RtFrameStats\\.FRAME\\.(stage|endStage|count)\\(([^;]*?)\\)", Pattern.DOTALL);
        var literal = Pattern.compile("\"([^\"]+)\"");
        try (var paths = Files.walk(Path.of("src/main/java"))) {
            for (Path path : paths.filter(p -> p.toString().endsWith(".java")).toList()) {
                var calls = call.matcher(Files.readString(path));
                while (calls.find()) {
                    boolean counter = calls.group(1).equals("count");
                    var names = literal.matcher(calls.group(2));
                    while (names.find()) {
                        String name = names.group(1);
                        String origin = path + ": " + name;
                        checks.add(() -> assertDoesNotThrow(() -> {
                            if (counter) resolveCounter(name);
                            else RtFrameStats.FRAME.endStage(name, System.nanoTime());
                        }, origin));
                    }
                }
            }
        }
        assertTrue(checks.size() > 40, "Exercise real composite, terrain and entity call sites");
        assertAll("Every literal frame statistic resolves in the production registry", checks);
    }

    @Test void zeroStartRemainsAnInactiveNoOpAndUnknownActiveStagesStillFail() {
        assertDoesNotThrow(() -> RtFrameStats.FRAME.endStage("unregistered.inactive", 0L));
        var error = assertThrows(IllegalArgumentException.class,
                () -> RtFrameStats.FRAME.endStage("unregistered.active", System.nanoTime()));
        assertTrue(error.getMessage().contains("unregistered.active"));
    }

    private static void resolveCounter(String name) throws Throwable {
        // Exercise the exact registry and resolver called by count(), without bootstrapping Minecraft
        // merely to enable the optional profiler. Do not duplicate a test-side list of valid names.
        Field field = RtFrameStats.Profile.class.getDeclaredField("counterIndices");
        field.setAccessible(true);
        Method lookup = RtFrameStats.Profile.class.getDeclaredMethod("indexOf", Map.class, String.class);
        lookup.setAccessible(true);
        try {
            lookup.invoke(null, field.get(RtFrameStats.FRAME), name);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
