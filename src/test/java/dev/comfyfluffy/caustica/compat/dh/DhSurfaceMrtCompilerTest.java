package dev.comfyfluffy.caustica.compat.dh;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.device.HintsAndWorkarounds;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
import com.mojang.renderpearl.frontend.shaders.GlslCompiler;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;
import java.lang.reflect.Proxy;
import java.nio.*;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Compile the ports with RenderPearl and verify the MRT attachment locations and stage inputs. */
class DhSurfaceMrtCompilerTest {
    private java.lang.reflect.Field deviceField;
    private Object previousDevice;

    @BeforeEach
    void setCompilerDeviceHints() throws ReflectiveOperationException {
        deviceField = RenderSystem.class.getDeclaredField("DEVICE");
        deviceField.setAccessible(true);
        previousDevice = deviceField.get(null);
        var info = new DeviceInfo("Shader test", "", "", true, "Vulkan", 1.0f, null, null, Set.of(),
                new HintsAndWorkarounds(false, false, false, false), null);
        // RenderPearl reads the current device workarounds before compiling GLSL.
        deviceField.set(null, Proxy.newProxyInstance(GpuDevice.class.getClassLoader(), new Class<?>[]{GpuDevice.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getDeviceInfo")) return info;
                    throw new UnsupportedOperationException(method.getName());
                }));
    }

    @AfterEach
    void restoreCompilerDevice() throws IllegalAccessException {
        if (deviceField != null) deviceField.set(null, previousDevice);
    }

    private static byte[] resource(String name)throws Exception {
        try(var in=DhSurfaceMrtCompilerTest.class.getResourceAsStream("/fixtures/dh-native/"+name)) {
            assertNotNull(in);return in.readAllBytes();
        }
    }
    private static Map<String,Integer> locations(ByteBuffer source,int storage) {
        var words=source.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        Map<Integer,String> names=new HashMap<>();Map<Integer,Integer> locations=new HashMap<>();Set<Integer> variables=new HashSet<>();
        for(int i=5;i<words.limit();) {
            int size=words.get(i)>>>16,opcode=words.get(i)&65535;
            if(opcode==5) {
                byte[] data=new byte[(size-2)*4];
                for(int j=0;j<data.length;j++)data[j]=(byte)(words.get(i+2+j/4)>>>((j%4)*8));
                int end=0;while(end<data.length&&data[end]!=0)end++;
                names.put(words.get(i+1),new String(data,0,end,java.nio.charset.StandardCharsets.UTF_8));
            }
            if(opcode==71&&size>=4&&words.get(i+2)==30)locations.put(words.get(i+1),words.get(i+3));
            if(opcode==59&&words.get(i+3)==storage)variables.add(words.get(i+2));
            i+=size;
        }
        Map<String,Integer> result=new TreeMap<>();
        for(int variable:variables)if(locations.containsKey(variable))result.put(names.get(variable),locations.get(variable));
        return result;
    }
    @Test void actualMinecraftCompilerKeepsLitAlbedoAndMetadataInTheirAttachments()throws Exception {
        verify(DhSurfaceShaders.adapt(resource("vert.vsh"), resource("frag.fsh")), 9,
                Map.of("fragColor", 0, "causticaSurfaceAlbedo", 1, "causticaSurfaceMeta", 2));
    }

    @Test void packedOpaqueLinksInBothCaptureModes() throws Exception {
        var nativeSources = DhSurfaceShaders.nativeSources(resource("vert.vsh"), resource("frag.fsh"));
        verify(DhSurfaceShaders.packOpaque(nativeSources), 4, Map.of("fragColor", 0), true, true);
        verify(DhSurfaceShaders.packOpaque(DhSurfaceShaders.adapt(nativeSources)), 7,
                Map.of("fragColor", 0, "causticaSurfaceAlbedo", 1, "causticaSurfaceMeta", 2), true, true);
        verify(DhSurfaceShaders.adaptRtOnly(nativeSources), 8,
                Map.of("causticaSurfaceAlbedo", 0, "causticaSurfaceMeta", 1), false, true);
        verify(DhSurfaceShaders.packOpaque(DhSurfaceShaders.adaptRtOnly(nativeSources)), 6,
                Map.of("causticaSurfaceAlbedo", 0, "causticaSurfaceMeta", 1), false, true);
        verify(DhSurfaceShaders.fastMaterial(DhSurfaceShaders.adaptRtOnly(nativeSources), true), 6,
                Map.of("causticaSurfaceAlbedo", 0, "causticaSurfaceMeta", 1), false, false);
        verify(DhSurfaceShaders.fastMaterial(DhSurfaceShaders.adapt(nativeSources), false), 7,
                Map.of("fragColor", 0, "causticaSurfaceAlbedo", 1, "causticaSurfaceMeta", 2), true, false);
    }

    private static void verify(DhSurfaceShaders.Sources adapted, int inputCount, Map<String, Integer> attachments) throws Exception {
        verify(adapted, inputCount, attachments, true, true);
    }

    private static void verify(DhSurfaceShaders.Sources adapted, int inputCount, Map<String, Integer> attachments,
            boolean expectLightMap, boolean expectBlockAtlas) throws Exception {
        ShaderSource source = new ShaderSource() {
            @Override public String getShader(Identifier id, ShaderType type) {
                return type == ShaderType.VERTEX ? adapted.vertex() : adapted.fragment();
            }
            @Override public CachedIncludeSource getInclude(Identifier id) { return null; }
            @Override public void close() {}
        };
        try (var compiler = new GlslCompiler(true, true);
             var vertex = compiler.compileToSpv("dh-mrt-vs", adapted.vertex(), ShaderType.VERTEX, ShaderDefines.EMPTY, source);
             var fragment = compiler.compileToSpv("dh-mrt-fs", adapted.fragment(), ShaderType.FRAGMENT, ShaderDefines.EMPTY, source)) {
            var outputs = locations(vertex.spv(), 3);
            var inputs = locations(fragment.spv(), 1);
            assertEquals(inputCount, inputs.size());
            assertEquals(inputCount, outputs.size());
            // RenderPearl's PipelineBuilder links the two varying interfaces by name.
            assertEquals(outputs.keySet(), inputs.keySet(), "Stage interface");
            assertEquals(attachments, locations(fragment.spv(), 3));
            Set<String> uniforms = new HashSet<>();
            vertex.reflect().descriptors().forEach(descriptor -> uniforms.add(descriptor.name()));
            fragment.reflect().descriptors().forEach(descriptor -> uniforms.add(descriptor.name()));
            assertEquals(expectLightMap, uniforms.contains("uLightMap"), "uLightMap");
            assertEquals(expectBlockAtlas, uniforms.contains("uBlockAtlas"), "uBlockAtlas");
            if (expectBlockAtlas && attachments.size() >= 2) {
                assertEquals(1, countOpcode(fragment.spv(), 87), "Expected single OpImageSampleImplicitLod");
                assertEquals(1, countOpcode(fragment.spv(), 103), "Expected single OpImageQuerySizeLod");
            }
            if (!expectBlockAtlas) {
                assertEquals(0, countOpcode(fragment.spv(), 87), "Expected zero OpImageSampleImplicitLod in fast material");
                assertEquals(0, countOpcode(fragment.spv(), 103), "Expected zero OpImageQuerySizeLod in fast material");
            }
            if (attachments.size() >= 2) {
                assertEquals(1, countOpcode(fragment.spv(), 207), "Expected single OpDPdx");
                assertEquals(1, countOpcode(fragment.spv(), 208), "Expected single OpDPdy");
            }
        }
    }

    private static int countOpcode(ByteBuffer source, int targetOpcode) {
        var words = source.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        int count = 0;
        for (int i = 5; i < words.limit(); ) {
            int size = words.get(i) >>> 16, opcode = words.get(i) & 65535;
            if (opcode == targetOpcode) count++;
            i += size;
        }
        return count;
    }
}
