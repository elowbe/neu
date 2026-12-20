package com.jinteractive.render.vulkan;

import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.EXTDebugUtils.*;
import static org.lwjgl.vulkan.KHRPortabilityEnumeration.*;
import static org.lwjgl.vulkan.KHRSurface.VK_KHR_SURFACE_EXTENSION_NAME;
import static org.lwjgl.vulkan.KHRSwapchain.VK_KHR_SWAPCHAIN_EXTENSION_NAME;
import static org.lwjgl.vulkan.VK10.*;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkDebugUtilsMessengerCallbackDataEXT;
import org.lwjgl.vulkan.VkDebugUtilsMessengerCreateInfoEXT;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo;
import org.lwjgl.vulkan.VkExtensionProperties;
import org.lwjgl.vulkan.VkFormatProperties;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkLayerProperties;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkQueueFamilyProperties;

/**
 * Process-wide Vulkan instance, device and graphics queue shared by every
 * {@link VulkanRenderer}. Created lazily on first use; if creation fails the
 * failure is remembered and callers fall back to Java2D.
 */
public final class VulkanContext {

	private static VulkanContext instance;
	private static Throwable failure;

	/** Returns the shared context, creating it on first call, or throws if Vulkan is unusable. */
	public static synchronized VulkanContext get() {
		if (instance != null) {
			return instance;
		}
		if (failure != null) {
			throw new IllegalStateException("Vulkan unavailable", failure);
		}
		try {
			instance = new VulkanContext();
			return instance;
		} catch (Throwable t) {
			failure = t;
			throw new IllegalStateException("Vulkan unavailable", t);
		}
	}

	/** Non-throwing probe: true if a context exists or could be created. */
	public static boolean isAvailable() {
		try {
			get();
			return true;
		} catch (Throwable t) {
			return false;
		}
	}

	/** The reason Vulkan could not be initialised, or null. */
	public static synchronized Throwable getFailure() {
		return failure;
	}

	final VkInstance vkInstance;
	final VkPhysicalDevice physicalDevice;
	final VkDevice device;
	final VkQueue queue;
	final int queueFamily;
	final VkPhysicalDeviceMemoryProperties memoryProperties;
	final int depthStencilFormat;
	final boolean depthStencilHasDepth;
	final int maxSamples;
	final int maxImageDimension;
	final String deviceName;
	/** Guards vkQueueSubmit / vkQueuePresentKHR across renderers. */
	final Object queueLock = new Object();
	private long debugMessenger;

	private VulkanContext() {
		try {
			// LWJGL creates VK on class initialisation unless explicit init is configured.
			VK.getFunctionProvider();
		} catch (IllegalStateException notCreated) {
			VK.create();
		}
		boolean validation = Boolean.getBoolean("jinteractive.vk.validation");
		try (MemoryStack stack = MemoryStack.stackPush()) {
			// ---- instance
			Set<String> available = instanceExtensions(stack);
			List<String> extensions = new ArrayList<String>();
			extensions.add(VK_KHR_SURFACE_EXTENSION_NAME);
			String platformSurface = VulkanSurfaces.surfaceExtension();
			if (!available.contains(platformSurface)) {
				throw new IllegalStateException("Missing instance extension " + platformSurface);
			}
			extensions.add(platformSurface);
			int flags = 0;
			if (available.contains(VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME)) {
				// Needed when MoltenVK is reached through the Vulkan loader.
				extensions.add(VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME);
				flags |= VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR;
			}
			if (available.contains("VK_KHR_get_physical_device_properties2")) {
				extensions.add("VK_KHR_get_physical_device_properties2");
			}
			PointerBuffer layers = null;
			if (validation) {
				if (hasLayer(stack, "VK_LAYER_KHRONOS_validation")) {
					layers = stack.pointers(stack.UTF8("VK_LAYER_KHRONOS_validation"));
				}
				if (available.contains(VK_EXT_DEBUG_UTILS_EXTENSION_NAME)) {
					extensions.add(VK_EXT_DEBUG_UTILS_EXTENSION_NAME);
				} else {
					validation = false;
				}
			}
			PointerBuffer ppExt = stack.mallocPointer(extensions.size());
			for (String e : extensions) {
				ppExt.put(stack.UTF8(e));
			}
			ppExt.flip();
			VkApplicationInfo app = VkApplicationInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_APPLICATION_INFO)
					.pApplicationName(stack.UTF8("JInteractive")).pEngineName(stack.UTF8("JInteractive"))
					.apiVersion(VK_API_VERSION_1_0);
			VkInstanceCreateInfo ici = VkInstanceCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO)
					.flags(flags).pApplicationInfo(app).ppEnabledExtensionNames(ppExt).ppEnabledLayerNames(layers);
			PointerBuffer pInstance = stack.mallocPointer(1);
			check(vkCreateInstance(ici, null, pInstance), "vkCreateInstance");
			vkInstance = new VkInstance(pInstance.get(0), ici);
			if (validation) {
				installDebugMessenger(stack);
			}

			// ---- physical device: prefer discrete, then integrated, then anything
			IntBuffer count = stack.mallocInt(1);
			check(vkEnumeratePhysicalDevices(vkInstance, count, null), "vkEnumeratePhysicalDevices");
			if (count.get(0) == 0) {
				throw new IllegalStateException("No Vulkan devices");
			}
			PointerBuffer devices = stack.mallocPointer(count.get(0));
			check(vkEnumeratePhysicalDevices(vkInstance, count, devices), "vkEnumeratePhysicalDevices");
			VkPhysicalDevice best = null;
			int bestScore = -1, bestFamily = -1;
			for (int i = 0; i < devices.capacity(); i++) {
				VkPhysicalDevice pd = new VkPhysicalDevice(devices.get(i), vkInstance);
				int family = graphicsFamily(pd, stack);
				if (family < 0 || !deviceExtensions(pd, stack).contains(VK_KHR_SWAPCHAIN_EXTENSION_NAME)) {
					continue;
				}
				VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.malloc();
				vkGetPhysicalDeviceProperties(pd, props);
				int type = props.deviceType();
				props.free();
				int score;
				switch (type) {
				case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU:
					score = 3;
					break;
				case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU:
					score = 2;
					break;
				case VK_PHYSICAL_DEVICE_TYPE_CPU:
					score = 0;
					break;
				default:
					score = 1;
				}
				if (score > bestScore) {
					best = pd;
					bestScore = score;
					bestFamily = family;
				}
			}
			if (best == null) {
				throw new IllegalStateException("No Vulkan device with graphics + swapchain support");
			}
			physicalDevice = best;
			queueFamily = bestFamily;
			VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.malloc(stack);
			vkGetPhysicalDeviceProperties(physicalDevice, props);
			deviceName = props.deviceNameString();
			maxImageDimension = props.limits().maxImageDimension2D();
			int sampleMask = props.limits().framebufferColorSampleCounts()
					& props.limits().framebufferStencilSampleCounts();
			int wanted = Integer.getInteger("jinteractive.vk.samples", 4);
			int samples = 1;
			for (int s = 1; s <= 64 && s <= wanted; s <<= 1) {
				if ((sampleMask & s) != 0) {
					samples = s;
				}
			}
			maxSamples = samples;

			memoryProperties = VkPhysicalDeviceMemoryProperties.malloc();
			vkGetPhysicalDeviceMemoryProperties(physicalDevice, memoryProperties);

			// ---- stencil format: stencil-only is ideal, otherwise any packed format
			int[] candidates = { VK_FORMAT_S8_UINT, VK_FORMAT_D24_UNORM_S8_UINT, VK_FORMAT_D32_SFLOAT_S8_UINT,
					VK_FORMAT_D16_UNORM_S8_UINT };
			int chosen = VK_FORMAT_UNDEFINED;
			for (int f : candidates) {
				int features;
				try (MemoryStack frame = stack.push()) {
					VkFormatProperties fp = VkFormatProperties.malloc(frame);
					vkGetPhysicalDeviceFormatProperties(physicalDevice, f, fp);
					features = fp.optimalTilingFeatures();
				}
				if ((features & VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT) != 0) {
					chosen = f;
					break;
				}
			}
			if (chosen == VK_FORMAT_UNDEFINED) {
				throw new IllegalStateException("No stencil attachment format");
			}
			depthStencilFormat = chosen;
			depthStencilHasDepth = chosen != VK_FORMAT_S8_UINT;

			// ---- logical device
			Set<String> devExt = deviceExtensions(physicalDevice, stack);
			List<String> enable = new ArrayList<String>();
			enable.add(VK_KHR_SWAPCHAIN_EXTENSION_NAME);
			if (devExt.contains("VK_KHR_portability_subset")) {
				enable.add("VK_KHR_portability_subset");
			}
			PointerBuffer ppDevExt = stack.mallocPointer(enable.size());
			for (String e : enable) {
				ppDevExt.put(stack.UTF8(e));
			}
			ppDevExt.flip();
			VkDeviceQueueCreateInfo.Buffer qci = VkDeviceQueueCreateInfo.calloc(1, stack);
			qci.get(0).sType(VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO).queueFamilyIndex(queueFamily)
					.pQueuePriorities(stack.floats(1f));
			VkDeviceCreateInfo dci = VkDeviceCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO)
					.pQueueCreateInfos(qci).ppEnabledExtensionNames(ppDevExt);
			PointerBuffer pDevice = stack.mallocPointer(1);
			check(vkCreateDevice(physicalDevice, dci, null, pDevice), "vkCreateDevice");
			device = new VkDevice(pDevice.get(0), physicalDevice, dci);
			PointerBuffer pQueue = stack.mallocPointer(1);
			vkGetDeviceQueue(device, queueFamily, 0, pQueue);
			queue = new VkQueue(pQueue.get(0), device);
		}
		System.out.println("[JInteractive] Vulkan renderer on " + deviceName + " (MSAA " + maxSamples + "x)");
	}

	/** Index of a memory type matching {@code typeBits} with all {@code required} flags, preferring {@code preferred}. */
	int findMemoryType(int typeBits, int required, int preferred) {
		int fallback = -1;
		for (int i = 0; i < memoryProperties.memoryTypeCount(); i++) {
			if ((typeBits & (1 << i)) == 0) {
				continue;
			}
			int f = memoryProperties.memoryTypes(i).propertyFlags();
			if ((f & required) != required) {
				continue;
			}
			if ((f & preferred) == preferred) {
				return i;
			}
			if (fallback < 0) {
				fallback = i;
			}
		}
		if (fallback < 0) {
			throw new IllegalStateException("No suitable memory type");
		}
		return fallback;
	}

	private static int graphicsFamily(VkPhysicalDevice pd, MemoryStack stack) {
		try (MemoryStack frame = stack.push()) {
			IntBuffer count = frame.mallocInt(1);
			vkGetPhysicalDeviceQueueFamilyProperties(pd, count, null);
			VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.malloc(count.get(0), frame);
			vkGetPhysicalDeviceQueueFamilyProperties(pd, count, families);
			for (int i = 0; i < families.capacity(); i++) {
				if ((families.get(i).queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0) {
					return i;
				}
			}
			return -1;
		}
	}

	private static Set<String> instanceExtensions(MemoryStack stack) {
		try (MemoryStack frame = stack.push()) {
			IntBuffer count = frame.mallocInt(1);
			vkEnumerateInstanceExtensionProperties((java.nio.ByteBuffer) null, count, null);
			VkExtensionProperties.Buffer props = VkExtensionProperties.malloc(count.get(0), frame);
			vkEnumerateInstanceExtensionProperties((java.nio.ByteBuffer) null, count, props);
			Set<String> out = new HashSet<String>();
			for (int i = 0; i < props.capacity(); i++) {
				out.add(props.get(i).extensionNameString());
			}
			return out;
		}
	}

	private static Set<String> deviceExtensions(VkPhysicalDevice pd, MemoryStack stack) {
		try (MemoryStack frame = stack.push()) {
			IntBuffer count = frame.mallocInt(1);
			vkEnumerateDeviceExtensionProperties(pd, (java.nio.ByteBuffer) null, count, null);
			VkExtensionProperties.Buffer props = VkExtensionProperties.malloc(count.get(0), frame);
			vkEnumerateDeviceExtensionProperties(pd, (java.nio.ByteBuffer) null, count, props);
			Set<String> out = new HashSet<String>();
			for (int i = 0; i < props.capacity(); i++) {
				out.add(props.get(i).extensionNameString());
			}
			return out;
		}
	}

	private static boolean hasLayer(MemoryStack stack, String name) {
		try (MemoryStack frame = stack.push()) {
			IntBuffer count = frame.mallocInt(1);
			vkEnumerateInstanceLayerProperties(count, null);
			VkLayerProperties.Buffer props = VkLayerProperties.malloc(count.get(0), frame);
			vkEnumerateInstanceLayerProperties(count, props);
			for (int i = 0; i < props.capacity(); i++) {
				if (name.equals(props.get(i).layerNameString())) {
					return true;
				}
			}
			return false;
		}
	}

	private void installDebugMessenger(MemoryStack stack) {
		VkDebugUtilsMessengerCreateInfoEXT ci = VkDebugUtilsMessengerCreateInfoEXT.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_DEBUG_UTILS_MESSENGER_CREATE_INFO_EXT)
				.messageSeverity(VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT
						| VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT)
				.messageType(VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT | VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT
						| VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT)
				.pfnUserCallback((severity, type, pData, user) -> {
					VkDebugUtilsMessengerCallbackDataEXT data = VkDebugUtilsMessengerCallbackDataEXT.create(pData);
					System.err.println("[Vulkan] " + data.pMessageString());
					return VK_FALSE;
				});
		java.nio.LongBuffer p = stack.mallocLong(1);
		if (vkCreateDebugUtilsMessengerEXT(vkInstance, ci, null, p) == VK_SUCCESS) {
			debugMessenger = p.get(0);
		}
	}

	static void check(int err, String what) {
		if (err != VK_SUCCESS) {
			throw new IllegalStateException(what + " failed: " + errorName(err));
		}
	}

	static String errorName(int err) {
		switch (err) {
		case VK_SUCCESS:
			return "VK_SUCCESS";
		case VK_NOT_READY:
			return "VK_NOT_READY";
		case VK_TIMEOUT:
			return "VK_TIMEOUT";
		case VK_INCOMPLETE:
			return "VK_INCOMPLETE";
		case VK_ERROR_OUT_OF_HOST_MEMORY:
			return "VK_ERROR_OUT_OF_HOST_MEMORY";
		case VK_ERROR_OUT_OF_DEVICE_MEMORY:
			return "VK_ERROR_OUT_OF_DEVICE_MEMORY";
		case VK_ERROR_INITIALIZATION_FAILED:
			return "VK_ERROR_INITIALIZATION_FAILED";
		case VK_ERROR_DEVICE_LOST:
			return "VK_ERROR_DEVICE_LOST";
		case VK_ERROR_EXTENSION_NOT_PRESENT:
			return "VK_ERROR_EXTENSION_NOT_PRESENT";
		case VK_ERROR_INCOMPATIBLE_DRIVER:
			return "VK_ERROR_INCOMPATIBLE_DRIVER";
		case VK_ERROR_LAYER_NOT_PRESENT:
			return "VK_ERROR_LAYER_NOT_PRESENT";
		case VK_ERROR_FEATURE_NOT_PRESENT:
			return "VK_ERROR_FEATURE_NOT_PRESENT";
		case -1000001004:
			return "VK_ERROR_OUT_OF_DATE_KHR";
		case 1000001003:
			return "VK_SUBOPTIMAL_KHR";
		case -1000000000:
			return "VK_ERROR_SURFACE_LOST_KHR";
		default:
			return "VkResult(" + err + ")";
		}
	}

	@SuppressWarnings("unused")
	private void destroyDebug() {
		if (debugMessenger != NULL) {
			vkDestroyDebugUtilsMessengerEXT(vkInstance, debugMessenger, null);
		}
	}
}
