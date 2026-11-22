package dev.comfyfluffy.caustica.compat.dh;

import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.vulkan.glsl.GlslCompiler;
import com.mojang.blaze3d.vulkan.glsl.IntermediaryShaderModule;
import com.mojang.blaze3d.vulkan.VulkanBindGroupLayout.Entry;
import com.mojang.blaze3d.vulkan.VulkanBindGroupLayout.VulkanBindGroupEntryType;
import java.nio.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Minecraft's real compiler rewrites locations; source declarations alone do not prove the MRT ABI. */
class DhSurfaceMrtCompilerTest {
    private static byte[] resource(String name)throws Exception {
        try(var in=DhSurfaceMrtCompilerTest.class.getResourceAsStream("/fixtures/dh-native/"+name)) {
            assertNotNull(in);return in.readAllBytes();
        }
    }
    private static String name(Object record)throws Exception {
        var method=record.getClass().getMethod("name");method.setAccessible(true);
        return (String)method.invoke(record);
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
        verify(DhSurfaceShaders.packOpaque(nativeSources), 4, Map.of("fragColor", 0));
        verify(DhSurfaceShaders.packOpaque(DhSurfaceShaders.adapt(nativeSources)), 7,
                Map.of("fragColor", 0, "causticaSurfaceAlbedo", 1, "causticaSurfaceMeta", 2));
    }

    private static void verify(DhSurfaceShaders.Sources adapted, int inputCount, Map<String, Integer> attachments) throws Exception {
        try(var compiler=new GlslCompiler();var vertex=compiler.createIntermediary("dh-mrt-vs",adapted.vertex(),ShaderType.VERTEX);
            var fragment=compiler.createIntermediary("dh-mrt-fs",adapted.fragment(),ShaderType.FRAGMENT)) {
            // GlslCompiler.compile builds this name list and rebinds the fragment before GPU module creation.
            List<String> names=new ArrayList<>();for(Object output:vertex.outputs())names.add(name(output));
            List<Entry> bindings=new ArrayList<>();Set<String> added=new HashSet<>();
            for(IntermediaryShaderModule module:List.of(vertex,fragment)) {
                for(Object uniform:module.uniformBuffers()){String n=name(uniform);if(added.add(n))bindings.add(new Entry(VulkanBindGroupEntryType.UNIFORM_BUFFER,n,null));}
                for(Object sampler:module.samplers()){String n=name(sampler);if(added.add(n))bindings.add(new Entry(VulkanBindGroupEntryType.SAMPLED_IMAGE,n,null));}
            }
            fragment.rebind(names,bindings);
            var outputs=locations(vertex.spirv(),3);var inputs=locations(fragment.spirv(),1);
            assertEquals(inputCount,inputs.size());
            assertEquals(inputCount,outputs.size());
            for(var input:inputs.entrySet())assertEquals(outputs.get(input.getKey()),input.getValue(),"Stage interface: "+input.getKey());
            assertEquals(attachments, locations(fragment.spirv(),3));
            assertTrue(added.contains("uLightMap") && added.contains("uBlockAtlas"));
        }
    }
}
