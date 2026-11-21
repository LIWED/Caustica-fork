package dev.comfyfluffy.caustica.compat.dh;

import java.io.IOException;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DhCapturePresetTest {
    @Test
    void capturingDoesNotFireDhConfigListeners() throws IOException {
        var writes = new ArrayList<String>();
        var node = new ClassNode(Opcodes.ASM9);
        try (var bytecode = getClass().getResourceAsStream("DhClientBridge.class")) {
            assertNotNull(bytecode);
            new ClassReader(bytecode).accept(node, ClassReader.SKIP_DEBUG);
        }
        for (var method : node.methods) {
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call
                        && call.owner.startsWith("com/seibel/distanthorizons/core/config/")
                        && (call.name.equals("set") || call.name.equals("setApiValue"))) {
                    writes.add(method.name + " calls " + call.owner + "." + call.name);
                }
            }
        }
        assertTrue(writes.isEmpty(), writes.toString());
    }
}
