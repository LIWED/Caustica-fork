package dev.comfyfluffy.caustica.rt;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.EXTPresentTiming;
import org.lwjgl.vulkan.KHRGetSurfaceCapabilities2;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceSurfaceInfo2KHR;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkPresentTimingInfoEXT;
import org.lwjgl.vulkan.VkPresentTimingSurfaceCapabilitiesEXT;
import org.lwjgl.vulkan.VkPresentTimingsInfoEXT;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSurfaceCapabilities2KHR;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;
import org.lwjgl.vulkan.VkSwapchainTimeDomainPropertiesEXT;

import static org.lwjgl.vulkan.EXTPresentTiming.VK_PRESENT_TIMING_INFO_PRESENT_AT_NEAREST_REFRESH_CYCLE_BIT_EXT;
import static org.lwjgl.vulkan.EXTPresentTiming.VK_PRESENT_TIMING_INFO_PRESENT_AT_RELATIVE_TIME_BIT_EXT;
import static org.lwjgl.vulkan.EXTPresentTiming.VK_SWAPCHAIN_CREATE_PRESENT_TIMING_BIT_EXT;
import static org.lwjgl.vulkan.EXTPresentTiming.VK_TIME_DOMAIN_PRESENT_STAGE_LOCAL_EXT;
import static org.lwjgl.vulkan.KHRSurface.VK_PRESENT_MODE_FIFO_KHR;
import static org.lwjgl.vulkan.KHRSurface.VK_PRESENT_MODE_FIFO_RELAXED_KHR;

/** Optional Vulkan presentation timing, queried for each surface and swapchain. */
public final class RtPresentTiming {
    public static final long UNAVAILABLE = -1L;

    private RtPresentTiming() {}

    public static boolean enableSwapchain(VkDevice device, VkSwapchainCreateInfoKHR createInfo, MemoryStack stack) {
        int mode = createInfo.presentMode();
        if (!device.getCapabilities().VK_EXT_present_timing
                || (mode != VK_PRESENT_MODE_FIFO_KHR && mode != VK_PRESENT_MODE_FIFO_RELAXED_KHR)) {
            return false;
        }
        VkPresentTimingSurfaceCapabilitiesEXT timing = VkPresentTimingSurfaceCapabilitiesEXT.calloc(stack).sType$Default();
        VkSurfaceCapabilities2KHR capabilities = VkSurfaceCapabilities2KHR.calloc(stack).sType$Default().pNext(timing.address());
        VkPhysicalDeviceSurfaceInfo2KHR surface = VkPhysicalDeviceSurfaceInfo2KHR.calloc(stack).sType$Default()
                .surface(createInfo.surface());
        if (KHRGetSurfaceCapabilities2.vkGetPhysicalDeviceSurfaceCapabilities2KHR(device.getPhysicalDevice(), surface, capabilities)
                != VK10.VK_SUCCESS || !timing.presentTimingSupported() || !timing.presentAtRelativeTimeSupported()) {
            return false;
        }
        createInfo.flags(createInfo.flags() | VK_SWAPCHAIN_CREATE_PRESENT_TIMING_BIT_EXT);
        return true;
    }

    public static long timeDomain(VkDevice device, long swapchain, MemoryStack stack) {
        VkSwapchainTimeDomainPropertiesEXT properties = VkSwapchainTimeDomainPropertiesEXT.calloc(stack).sType$Default();
        if (EXTPresentTiming.vkGetSwapchainTimeDomainPropertiesEXT(device, swapchain, properties, (java.nio.LongBuffer) null)
                != VK10.VK_SUCCESS || properties.timeDomainCount() == 0) {
            return UNAVAILABLE;
        }
        int count = properties.timeDomainCount();
        var domains = stack.mallocInt(count);
        var ids = stack.mallocLong(count);
        // LWJGL exposes the output pointers as getter-only even when the caller supplies both arrays.
        MemoryUtil.memPutAddress(properties.address() + VkSwapchainTimeDomainPropertiesEXT.PTIMEDOMAINS, MemoryUtil.memAddress(domains));
        MemoryUtil.memPutAddress(properties.address() + VkSwapchainTimeDomainPropertiesEXT.PTIMEDOMAINIDS, MemoryUtil.memAddress(ids));
        if (EXTPresentTiming.vkGetSwapchainTimeDomainPropertiesEXT(device, swapchain, properties, (java.nio.LongBuffer) null)
                != VK10.VK_SUCCESS) {
            return UNAVAILABLE;
        }
        for (int index = 0; index < properties.timeDomainCount(); index++) {
            // A host clock domain needs no stage-local target.
            if (domains.get(index) != VK_TIME_DOMAIN_PRESENT_STAGE_LOCAL_EXT) {
                return ids.get(index);
            }
        }
        return UNAVAILABLE;
    }

    public static int present(VkQueue queue, VkPresentInfoKHR info, long domain, long spacingNs) {
        if (spacingNs <= 0L || domain == UNAVAILABLE || info.swapchainCount() != 1) {
            return KHRSwapchain.vkQueuePresentKHR(queue, info);
        }
        long oldChain = info.pNext();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPresentTimingInfoEXT.Buffer timing = VkPresentTimingInfoEXT.calloc(1, stack).sType$Default()
                    .flags(VK_PRESENT_TIMING_INFO_PRESENT_AT_RELATIVE_TIME_BIT_EXT
                            | VK_PRESENT_TIMING_INFO_PRESENT_AT_NEAREST_REFRESH_CYCLE_BIT_EXT)
                    .timeDomainId(domain)
                    .targetTime(spacingNs);
            VkPresentTimingsInfoEXT timings = VkPresentTimingsInfoEXT.calloc(stack).sType$Default()
                    .pNext(oldChain)
                    .swapchainCount(1)
                    .pTimingInfos(timing);
            info.pNext(timings.address());
            try {
                return KHRSwapchain.vkQueuePresentKHR(queue, info);
            } finally {
                info.pNext(oldChain);
            }
        }
    }
}
