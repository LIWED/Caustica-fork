package dev.comfyfluffy.caustica.rt;

import dev.comfyfluffy.caustica.CausticaMod;
import java.io.InputStream;
import java.nio.IntBuffer;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.KHRAccelerationStructure;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;

/** Bounded allocation-event diagnostics, not a residency or live-allocation tracker. */
final class RtMemoryTypeProbe {
    private static final boolean ENABLED = enabled();
    private static final long MIN_BYTES = 1L << 20;
    private static final int MAX_RECORDS = 128;
    private static final int AS_STORAGE = KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR;
    private static final Set<String> SEEN = new HashSet<>();
    private static int records;
    private static long describedAllocator;
    private static boolean failed;

    private RtMemoryTypeProbe() {}

    private static boolean enabled() {
        String override = System.getProperty("caustica.rt.memoryTypeDiagnostic");
        if (override != null) return Boolean.parseBoolean(override);
        try (InputStream in = RtMemoryTypeProbe.class.getResourceAsStream("/caustica/memory-type-diagnostics.properties")) {
            if (in == null) return false;
            Properties properties = new Properties();
            properties.load(in);
            return Boolean.parseBoolean(properties.getProperty("enabled", "false"));
        } catch (Exception ignored) {
            return false;
        }
    }

    static synchronized void observe(RtContext ctx, long allocation, VmaAllocationInfo info,
                                     long requestedBytes, int usage, boolean requestedHost,
                                     int hostAccessFlags, int allocatorUsage, String label) {
        if (!ENABLED || failed || records >= MAX_RECORDS) return;
        if ((usage & (VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | AS_STORAGE)) == 0) return;
        if (requestedBytes < MIN_BYTES) return;
        String category = category(label);
        String key = category + ':' + info.memoryType() + ':' + requestedHost + ':'
                + hostAccessFlags + ':' + (63 - Long.numberOfLeadingZeros(requestedBytes));
        if (!SEEN.add(key)) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer pointer = stack.mallocPointer(1);
            Vma.vmaGetMemoryProperties(ctx.vma(), pointer);
            if (pointer.get(0) == 0L) throw new IllegalStateException("VMA memory properties unavailable");
            VkPhysicalDeviceMemoryProperties properties = VkPhysicalDeviceMemoryProperties.create(pointer.get(0));
            if (describedAllocator != ctx.vma()) {
                describedAllocator = ctx.vma();
                describe(properties);
            }
            int type = info.memoryType();
            if (type < 0 || type >= properties.memoryTypeCount()) throw new IllegalStateException("Invalid allocation memory type");
            int heap = properties.memoryTypes(type).heapIndex();
            if (heap < 0 || heap >= properties.memoryHeapCount()) throw new IllegalStateException("Invalid allocation memory heap");
            IntBuffer flags = stack.mallocInt(1);
            Vma.vmaGetAllocationMemoryProperties(ctx.vma(), allocation, flags);
            int actualFlags = flags.get(0);
            records++;
            String json = "{\"event\":\"allocation\",\"record\":" + records
                    + ",\"category\":\"" + quote(category) + "\",\"label\":\"" + quote(label)
                    + "\",\"requestedBytes\":" + requestedBytes + ",\"allocationBytes\":" + info.size()
                    + ",\"usage\":" + usage + ",\"requestedHost\":" + requestedHost
                    + ",\"hostAccessFlags\":" + hostAccessFlags + ",\"allocatorUsage\":" + allocatorUsage
                    + ",\"cpuMapped\":" + (info.pMappedData() != 0L) + ",\"memoryType\":" + type
                    + ",\"heap\":" + heap + ",\"memoryFlags\":" + actualFlags
                    + ",\"heapFlags\":" + properties.memoryHeaps(heap).flags()
                    + ",\"heapBytes\":" + properties.memoryHeaps(heap).size()
                    + ",\"deviceLocal\":" + ((actualFlags & VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) != 0)
                    + ",\"hostVisible\":" + ((actualFlags & VK10.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) != 0)
                    + ",\"hostCached\":" + ((actualFlags & VK10.VK_MEMORY_PROPERTY_HOST_CACHED_BIT) != 0)
                    + ",\"hostCoherent\":" + ((actualFlags & VK10.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) != 0) + "}";
            CausticaMod.LOGGER.info("[RT memory type] {}", json);
        } catch (RuntimeException | LinkageError failure) {
            failed = true;
            CausticaMod.LOGGER.warn("[RT memory type] {}", "{\"event\":\"probe-error\",\"message\":\"" + quote(failure.toString()) + "\"}");
        }
    }

    private static void describe(VkPhysicalDeviceMemoryProperties properties) {
        StringBuilder json = new StringBuilder("{\"event\":\"memory-types\",\"scope\":\"allocation type, not physical residency\",\"types\":[");
        for (int i = 0; i < properties.memoryTypeCount(); i++) {
            if (i != 0) json.append(',');
            json.append("{\"index\":").append(i).append(",\"heap\":").append(properties.memoryTypes(i).heapIndex())
                    .append(",\"flags\":").append(properties.memoryTypes(i).propertyFlags()).append('}');
        }
        json.append("],\"heaps\":[");
        for (int i = 0; i < properties.memoryHeapCount(); i++) {
            if (i != 0) json.append(',');
            json.append("{\"index\":").append(i).append(",\"bytes\":").append(properties.memoryHeaps(i).size())
                    .append(",\"flags\":").append(properties.memoryHeaps(i).flags()).append('}');
        }
        json.append("]}");
        CausticaMod.LOGGER.info("[RT memory type] {}", json.toString());
    }

    private static String category(String label) {
        for (String prefix : new String[] {"material table", "terrain section table", "terrain light hierarchy arena",
                "entity geometry table", "entity motion arena", "entity geometry", "block entity", "particle geometry",
                "LOD primitive attributes", "LOD geometry table", "LOD near coverage", "path continuation queue", "rt local fog"}) {
            if (label.startsWith(prefix)) return prefix;
        }
        return label.replaceAll("[0-9]+", "*");
    }

    private static String quote(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t");
    }
}
