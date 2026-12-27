package dev.comfyfluffy.caustica.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.device.GpuDebugOptions;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanFeatureSets;
import com.mojang.renderpearl.backend.vulkan.VulkanPhysicalDevice;
import com.mojang.renderpearl.backend.vulkan.init.FeatureSet;
import com.mojang.renderpearl.backend.vulkan.init.VulkanFeature;
import dev.comfyfluffy.caustica.CausticaMod;
import dev.comfyfluffy.caustica.rt.RtDeviceBringup;
import dev.comfyfluffy.caustica.rt.VulkanDiagnostics;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures2;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan12Features;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Vulkan device-negotiation hook: adds the device extensions the Caustica runtime needs to the extension
 * list vanilla enables at vkCreateDevice time.
 *
 * <p>FFX resolves vkGetImageMemoryRequirements2KHR etc. through
 * vkGetDeviceProcAddr using the KHR-suffixed extension names; per Vulkan spec
 * that returns NULL unless the corresponding extension was enabled — even
 * though the functionality is core since 1.1 — and FFX then calls the NULL
 * pointer (verified: crash at amd_fidelityfx_vk.dll+0x1e5b0 building
 * VkMemoryRequirements2). Enabling the alias extensions is a behavioral no-op
 * for the rest of the engine.
 */
@Mixin(VulkanBackend.class)
public abstract class VulkanBackendMixin {
	@Unique
	private static final String CREATE_FRONTEND =
			"createDevice(Lcom/mojang/renderpearl/api/device/GpuDebugOptions;)Lcom/mojang/renderpearl/api/device/GpuDevice;";
	@Unique
	private static final String CREATE_VK_DEVICE =
			"createDevice(Lcom/mojang/renderpearl/backend/vulkan/init/FeatureSet;"
			+ "Lcom/mojang/renderpearl/backend/vulkan/VulkanPhysicalDevice;)Lorg/lwjgl/vulkan/VkDevice;";

	private static final VulkanFeature STORAGE_IMAGE_WRITE_WITHOUT_FORMAT =
			new VulkanFeature(VulkanFeatureSets.VK10_FEATURES_STRUCT, "shaderStorageImageWriteWithoutFormat",
					VkPhysicalDeviceFeatures.SHADERSTORAGEIMAGEWRITEWITHOUTFORMAT);
	private static final List<VulkanFeature> SDK_SHADER_FEATURES = List.of(
			STORAGE_IMAGE_WRITE_WITHOUT_FORMAT,
			new VulkanFeature(VulkanFeatureSets.VK10_FEATURES_STRUCT, "shaderInt16", VkPhysicalDeviceFeatures.SHADERINT16),
			new VulkanFeature(VulkanFeatureSets.VK12_FEATURES_STRUCT, "shaderFloat16", VkPhysicalDeviceVulkan12Features.SHADERFLOAT16));

	private static final List<String> CAUSTICA_WANTED_EXTENSIONS = List.of(
			// FFX (FSR)
			"VK_KHR_get_memory_requirements2",
			"VK_KHR_dedicated_allocation",
			// NGX (DLSS) — NVIDIA-only; skipped on other vendors. (The NGX instance
			// extension VK_KHR_get_physical_device_properties2 needs an instance hook;
			// DLSS relies on it being core/enabled at instance level.)
			"VK_NVX_binary_import",
			"VK_NVX_image_view_handle",
			"VK_KHR_push_descriptor");

	private static final Set<String> loggedMissingSdkFeatures = new HashSet<>();

	@WrapOperation(method = CREATE_FRONTEND,
			at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/vulkan/init/FeatureSet;"
					+ "isSupported(Lorg/lwjgl/vulkan/VkPhysicalDevice;Ljava/util/Set;)Z"))
	private boolean caustica$preferNvidiaCheckpoints(FeatureSet featureSet, org.lwjgl.vulkan.VkPhysicalDevice vkPhysicalDevice,
			Set<String> availableExtensions, Operation<Boolean> original, @Local VulkanPhysicalDevice physicalDevice) {
		if (featureSet == VulkanFeatureSets.AMD_BUFFER_MARKER_FEATURESET && "NVIDIA".equals(physicalDevice.vendorName())
				&& availableExtensions.contains("VK_NV_device_diagnostic_checkpoints")) {
			return false;
		}
		return original.call(featureSet, vkPhysicalDevice, availableExtensions);
	}

	@ModifyExpressionValue(method = CREATE_FRONTEND,
			at = @At(value = "NEW", target = "(Ljava/lang/String;Ljava/util/Collection;)"
					+ "Lcom/mojang/renderpearl/backend/vulkan/init/FeatureSet;"))
	private FeatureSet caustica$addDeviceFeatures(FeatureSet selected, @Local VulkanPhysicalDevice physicalDevice) {
		var augmented = new ArrayList<>(selected.extensions());
		for (String extension : CAUSTICA_WANTED_EXTENSIONS) {
			if (augmented.contains(extension)) {
				continue;
			}
			if (physicalDevice.hasDeviceExtension(extension)) {
				augmented.add(extension);
				CausticaMod.LOGGER.info("Enabling device extension {} for the Caustica runtime", extension);
			} else {
				CausticaMod.LOGGER.warn("Device extension {} not supported by {} — upscaling will be unavailable",
						extension, physicalDevice.deviceName());
			}
		}
		VulkanDiagnostics.addDeviceFaultExtension(augmented, physicalDevice);
		RtDeviceBringup.addExtensions(augmented, physicalDevice);
		Set<VulkanFeature> features = new LinkedHashSet<>(selected.features());
		caustica$addCoreDeviceFeatures(features, physicalDevice);
		VulkanDiagnostics.addDeviceFaultFeature(features);
		RtDeviceBringup.addFeatures(features, physicalDevice);
		VulkanDiagnostics.logEnabledExtensions(augmented);
		return new FeatureSet(selected.name(), new LinkedHashSet<>(augmented), features, selected.condition());
	}

	private void caustica$addCoreDeviceFeatures(Set<VulkanFeature> features, VulkanPhysicalDevice physicalDevice) {
		for (VulkanFeature feature : SDK_SHADER_FEATURES) {
			if (!caustica$supportsFeature(physicalDevice, feature)) {
				if (loggedMissingSdkFeatures.add(feature.name())) {
					CausticaMod.LOGGER.warn("Device [{}] lacks {}; FSR/DLSS SDK shaders may fail validation",
							physicalDevice.deviceName(), feature.name());
				}
				continue;
			}

			if (features.add(feature)) {
				CausticaMod.LOGGER.info("Enabling Vulkan feature {} for FSR/DLSS SDK shaders", feature.name());
			}
		}
	}

	private static boolean caustica$supportsFeature(VulkanPhysicalDevice physicalDevice, VulkanFeature feature) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkPhysicalDeviceFeatures2 deviceFeatures = VkPhysicalDeviceFeatures2.calloc(stack).sType$Default();
			feature.struct().findOrCreateStructInPNextChain(deviceFeatures, stack);
			VK12.vkGetPhysicalDeviceFeatures2(physicalDevice.vkPhysicalDevice(), deviceFeatures);
			return feature.get(deviceFeatures);
		}
	}

	/**
	 * P0 verification — once the RT-augmented device is created, confirm the RT entry
	 * points loaded and log the RT/AS limits. {@code device} is the local assigned just
	 * before {@code createVma} runs.
	 */
	@Inject(
			method = CREATE_FRONTEND,
			at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanBackend;createVma(Lorg/lwjgl/vulkan/VkDevice;)J"))
	private void caustica$probeRayTracing(GpuDebugOptions debugOptions,
			CallbackInfoReturnable<GpuDevice> cir, @Local VkDevice device) {
		VulkanDiagnostics.probe(device);
		RtDeviceBringup.probe(device);
	}

	@Inject(
			method = CREATE_VK_DEVICE,
			at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK12;vkCreateDevice(Lorg/lwjgl/vulkan/VkPhysicalDevice;Lorg/lwjgl/vulkan/VkDeviceCreateInfo;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Lorg/lwjgl/PointerBuffer;)I"))
	private static void caustica$augmentDeviceCreateInfo(FeatureSet featureSet, VulkanPhysicalDevice physicalDevice,
			CallbackInfoReturnable<VkDevice> cir, @Local VkDeviceCreateInfo deviceCreateInfo) {
		RtDeviceBringup.reserveComputeQueue(deviceCreateInfo, physicalDevice, MemoryStack.stackGet());
		RtDeviceBringup.reservePacerQueue(deviceCreateInfo, physicalDevice, MemoryStack.stackGet());
		RtDeviceBringup.reservePresentQueue(deviceCreateInfo, physicalDevice, MemoryStack.stackGet());
		VulkanDiagnostics.attachNvDiagnosticsConfig(deviceCreateInfo, MemoryStack.stackGet());
	}
}
