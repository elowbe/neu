package com.jinteractive.render.vulkan;

import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK10.*;

import java.awt.Canvas;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashMap;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

/**
 * Executes {@link DrawList}s on a Vulkan swapchain attached to an AWT canvas.
 * <p>
 * Everything is drawn with one pipeline layout: a combined image sampler and a
 * small push constant block. Pipelines differ only in blend mode and stencil
 * usage and are created on first use.
 */
final class VulkanRenderer {

	// ---- blend modes
	static final int BLEND_SRC_OVER = 0;
	static final int BLEND_SRC = 1;
	static final int BLEND_CLEAR = 2;

	// ---- stencil modes (bit 7 = shape clip, bits 0-6 = fill winding)
	static final int S_NONE = 0;
	static final int S_CLIP_TEST = 1;
	static final int S_FILL_NONZERO = 2;
	static final int S_FILL_EVENODD = 3;
	static final int S_FILL_UNION = 4;
	static final int S_COVER = 5;
	static final int S_COVER_CLIP = 6;
	static final int S_CLIP_RESET = 7;
	static final int S_CLIP_SET = 8;
	private static final int STENCIL_MODES = 9;

	// ---- samplers
	static final int SAMPLER_NEAREST_CLAMP = 0;
	static final int SAMPLER_LINEAR_CLAMP = 1;
	static final int SAMPLER_NEAREST_REPEAT = 2;
	static final int SAMPLER_LINEAR_REPEAT = 3;
	static final int SAMPLER_LINEAR_MIRROR = 4;
	static final int SAMPLER_COUNT = 5;

	static int key(int blend, int stencilMode) {
		return blend | stencilMode << 2;
	}

	private static final int FRAMES_IN_FLIGHT = 2;
	private static final long UINT64_MAX = -1L;

	private final VulkanContext ctx;
	private final VkDevice device;
	private final int samples;

	// ---- surface / swapchain (guarded by this)
	private long surface = NULL;
	private long metalLayer = NULL;
	private double contentScale = 1;
	private long swapchain = NULL;
	private long[] swapImages = new long[0];
	private long[] swapViews = new long[0];
	private long[] framebuffers = new long[0];
	private long[] renderFinished = new long[0];
	private int swapFormat = VK_FORMAT_UNDEFINED;
	private int extentW, extentH;
	private boolean needsRecreate;
	private int presentMode = VK_PRESENT_MODE_FIFO_KHR;

	private long msaaImage = NULL, msaaMemory = NULL, msaaView = NULL;
	private long dsImage = NULL, dsMemory = NULL, dsView = NULL;

	private long renderPass = NULL;
	private int renderPassFormat = VK_FORMAT_UNDEFINED;
	private long pipelineLayout = NULL, descriptorSetLayout = NULL, pipelineCache = NULL;
	private long vertModule = NULL, fragModule = NULL;
	private final long[] pipelines = new long[3 * 4 * STENCIL_MODES + 16];
	private final long[] samplers = new long[SAMPLER_COUNT];
	private final ArrayList<Long> descriptorPools = new ArrayList<Long>();

	private final Frame[] frames = new Frame[FRAMES_IN_FLIGHT];
	private long frameNumber;

	private final ArrayList<TextureRef> liveTextures = new ArrayList<TextureRef>();

	/** Pending one-shot frame capture (GPU readback of the next presented frame). */
	private volatile java.util.function.Consumer<java.awt.image.BufferedImage> captureRequest;
	private boolean swapchainCopyable;

	/** Captures the next presented frame and hands it to {@code callback} on the render thread. */
	void requestCapture(java.util.function.Consumer<java.awt.image.BufferedImage> callback) {
		captureRequest = callback;
	}
	private final ArrayList<Deferred> deferred = new ArrayList<Deferred>();

	private static final class Deferred {
		final long frame;
		final Runnable action;

		Deferred(long frame, Runnable action) {
			this.frame = frame;
			this.action = action;
		}
	}

	private final class Frame {
		long pool;
		VkCommandBuffer cmd;
		long fence;
		long acquired;
		long vertexBuffer = NULL, vertexMemory = NULL, vertexMapped = NULL;
		long vertexCapacity;
		long stagingBuffer = NULL, stagingMemory = NULL, stagingMapped = NULL;
		long stagingCapacity;
		long submittedFrame = -1;
	}

	VulkanRenderer(VulkanContext ctx) {
		this.ctx = ctx;
		this.device = ctx.device;
		this.samples = ctx.maxSamples;
		String vsync = System.getProperty("jinteractive.vk.vsync", "true");
		if (!Boolean.parseBoolean(vsync)) {
			presentMode = -1; // resolved against the surface's modes
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			createStaticObjects(stack);
			for (int i = 0; i < FRAMES_IN_FLIGHT; i++) {
				frames[i] = createFrame(stack);
			}
		}
	}

	int maxTextureDimension() {
		return ctx.maxImageDimension;
	}

	boolean hasSurface() {
		return surface != NULL;
	}

	/** The CAMetalLayer on macOS, 0 elsewhere. */
	long metalLayerHandle() {
		return metalLayer;
	}

	// ==================================================================
	// Static objects
	// ==================================================================

	private void createStaticObjects(MemoryStack stack) {
		LongBuffer p = stack.mallocLong(1);
		VkPipelineCacheCreateInfo pcci = VkPipelineCacheCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO);
		VulkanContext.check(vkCreatePipelineCache(device, pcci, null, p), "vkCreatePipelineCache");
		pipelineCache = p.get(0);

		VkDescriptorSetLayoutBinding.Buffer binding = VkDescriptorSetLayoutBinding.calloc(1, stack);
		binding.get(0).binding(0).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1)
				.stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
		VkDescriptorSetLayoutCreateInfo dslci = VkDescriptorSetLayoutCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO).pBindings(binding);
		VulkanContext.check(vkCreateDescriptorSetLayout(device, dslci, null, p), "vkCreateDescriptorSetLayout");
		descriptorSetLayout = p.get(0);

		VkPushConstantRange.Buffer push = VkPushConstantRange.calloc(1, stack);
		push.get(0).stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT).offset(0).size(16);
		VkPipelineLayoutCreateInfo plci = VkPipelineLayoutCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO).pSetLayouts(stack.longs(descriptorSetLayout))
				.pPushConstantRanges(push);
		VulkanContext.check(vkCreatePipelineLayout(device, plci, null, p), "vkCreatePipelineLayout");
		pipelineLayout = p.get(0);

		vertModule = shaderModule(stack, "shaders/ui.vert.spv");
		fragModule = shaderModule(stack, "shaders/ui.frag.spv");

		for (int i = 0; i < SAMPLER_COUNT; i++) {
			boolean linear = i == SAMPLER_LINEAR_CLAMP || i == SAMPLER_LINEAR_REPEAT || i == SAMPLER_LINEAR_MIRROR;
			int address = (i == SAMPLER_NEAREST_REPEAT || i == SAMPLER_LINEAR_REPEAT) ? VK_SAMPLER_ADDRESS_MODE_REPEAT
					: i == SAMPLER_LINEAR_MIRROR ? VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT
							: VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
			VkSamplerCreateInfo sci = VkSamplerCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
					.magFilter(linear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST)
					.minFilter(linear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST)
					.mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST).addressModeU(address).addressModeV(address)
					.addressModeW(address).maxLod(0f).borderColor(VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK);
			VulkanContext.check(vkCreateSampler(device, sci, null, p), "vkCreateSampler");
			samplers[i] = p.get(0);
		}
	}

	private long shaderModule(MemoryStack stack, String resource) {
		byte[] code;
		try (InputStream in = VulkanRenderer.class.getResourceAsStream(resource)) {
			if (in == null) {
				throw new IllegalStateException("Missing shader " + resource);
			}
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			byte[] buf = new byte[4096];
			int n;
			while ((n = in.read(buf)) > 0) {
				out.write(buf, 0, n);
			}
			code = out.toByteArray();
		} catch (IOException e) {
			throw new IllegalStateException("Cannot read shader " + resource, e);
		}
		ByteBuffer bytes = memAlloc(code.length);
		try {
			bytes.put(code).flip();
			VkShaderModuleCreateInfo ci = VkShaderModuleCreateInfo.calloc(stack)
					.sType(VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO).pCode(bytes);
			LongBuffer p = stack.mallocLong(1);
			VulkanContext.check(vkCreateShaderModule(device, ci, null, p), "vkCreateShaderModule");
			return p.get(0);
		} finally {
			memFree(bytes);
		}
	}

	private Frame createFrame(MemoryStack stack) {
		Frame f = new Frame();
		LongBuffer p = stack.mallocLong(1);
		VkCommandPoolCreateInfo cpci = VkCommandPoolCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO).flags(VK_COMMAND_POOL_CREATE_TRANSIENT_BIT)
				.queueFamilyIndex(ctx.queueFamily);
		VulkanContext.check(vkCreateCommandPool(device, cpci, null, p), "vkCreateCommandPool");
		f.pool = p.get(0);
		VkCommandBufferAllocateInfo cbai = VkCommandBufferAllocateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO).commandPool(f.pool)
				.level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(1);
		PointerBuffer pcb = stack.mallocPointer(1);
		VulkanContext.check(vkAllocateCommandBuffers(device, cbai, pcb), "vkAllocateCommandBuffers");
		f.cmd = new VkCommandBuffer(pcb.get(0), device);
		VkFenceCreateInfo fci = VkFenceCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_FENCE_CREATE_INFO)
				.flags(VK_FENCE_CREATE_SIGNALED_BIT);
		VulkanContext.check(vkCreateFence(device, fci, null, p), "vkCreateFence");
		f.fence = p.get(0);
		f.acquired = semaphore(stack);
		return f;
	}

	private long semaphore(MemoryStack stack) {
		VkSemaphoreCreateInfo sci = VkSemaphoreCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO);
		LongBuffer p = stack.mallocLong(1);
		VulkanContext.check(vkCreateSemaphore(device, sci, null, p), "vkCreateSemaphore");
		return p.get(0);
	}

	// ==================================================================
	// Surface
	// ==================================================================

	/** Creates the surface for {@code canvas} if needed. Returns false if the canvas isn't ready. */
	synchronized boolean ensureSurface(Canvas canvas, double scale) {
		if (surface != NULL) {
			if (Math.abs(scale - contentScale) > 1e-6) {
				contentScale = scale;
				VulkanSurfaces.setContentScale(metalLayer, scale);
				needsRecreate = true;
			}
			return true;
		}
		if (!canvas.isDisplayable() || canvas.getWidth() <= 0 || canvas.getHeight() <= 0) {
			return false;
		}
		VulkanSurfaces.Created c = VulkanSurfaces.create(canvas, ctx.vkInstance, scale);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			IntBuffer supported = stack.mallocInt(1);
			vkGetPhysicalDeviceSurfaceSupportKHR(ctx.physicalDevice, ctx.queueFamily, c.surface, supported);
			if (supported.get(0) == VK_FALSE) {
				vkDestroySurfaceKHR(ctx.vkInstance, c.surface, null);
				VulkanSurfaces.releaseMetalLayer(canvas, c.metalLayer);
				throw new IllegalStateException("Queue family cannot present to this surface");
			}
		}
		surface = c.surface;
		metalLayer = c.metalLayer;
		contentScale = scale;
		needsRecreate = true;
		return true;
	}

	/** Destroys swapchain and surface (canvas going away). Safe to call from any thread. */
	synchronized void destroySurface(Canvas canvas) {
		if (surface == NULL) {
			return;
		}
		vkDeviceWaitIdle(device);
		destroySwapchain(true);
		vkDestroySurfaceKHR(ctx.vkInstance, surface, null);
		surface = NULL;
		VulkanSurfaces.releaseMetalLayer(canvas, metalLayer);
		metalLayer = NULL;
	}

	private void destroySwapchain(boolean includeSwapchain) {
		for (long fb : framebuffers) {
			vkDestroyFramebuffer(device, fb, null);
		}
		framebuffers = new long[0];
		for (long v : swapViews) {
			vkDestroyImageView(device, v, null);
		}
		swapViews = new long[0];
		for (long s : renderFinished) {
			vkDestroySemaphore(device, s, null);
		}
		renderFinished = new long[0];
		destroyImage(msaaImage, msaaMemory, msaaView);
		msaaImage = msaaMemory = msaaView = NULL;
		destroyImage(dsImage, dsMemory, dsView);
		dsImage = dsMemory = dsView = NULL;
		if (includeSwapchain && swapchain != NULL) {
			vkDestroySwapchainKHR(device, swapchain, null);
			swapchain = NULL;
		}
	}

	private void destroyImage(long image, long memory, long view) {
		if (view != NULL) {
			vkDestroyImageView(device, view, null);
		}
		if (image != NULL) {
			vkDestroyImage(device, image, null);
		}
		if (memory != NULL) {
			vkFreeMemory(device, memory, null);
		}
	}

	/** (Re)creates the swapchain. Returns false when the surface currently has no area. */
	private boolean createSwapchain(MemoryStack stack, int wantW, int wantH) {
		VkSurfaceCapabilitiesKHR caps = VkSurfaceCapabilitiesKHR.malloc(stack);
		VulkanContext.check(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(ctx.physicalDevice, surface, caps),
				"vkGetPhysicalDeviceSurfaceCapabilitiesKHR");
		int w = wantW, h = wantH;
		if (caps.currentExtent().width() != 0xFFFFFFFF) {
			w = caps.currentExtent().width();
			h = caps.currentExtent().height();
		}
		w = Math.max(caps.minImageExtent().width(), Math.min(caps.maxImageExtent().width(), w));
		h = Math.max(caps.minImageExtent().height(), Math.min(caps.maxImageExtent().height(), h));
		if (w <= 0 || h <= 0) {
			return false;
		}
		vkDeviceWaitIdle(device);

		// format
		IntBuffer count = stack.mallocInt(1);
		vkGetPhysicalDeviceSurfaceFormatsKHR(ctx.physicalDevice, surface, count, null);
		VkSurfaceFormatKHR.Buffer formats = VkSurfaceFormatKHR.malloc(count.get(0), stack);
		vkGetPhysicalDeviceSurfaceFormatsKHR(ctx.physicalDevice, surface, count, formats);
		int format = formats.get(0).format(), colorSpace = formats.get(0).colorSpace();
		for (int i = 0; i < formats.capacity(); i++) {
			int f = formats.get(i).format();
			// UNORM (not sRGB): blend in the same gamma space Java2D does.
			if ((f == VK_FORMAT_B8G8R8A8_UNORM || f == VK_FORMAT_R8G8B8A8_UNORM)
					&& formats.get(i).colorSpace() == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
				format = f;
				colorSpace = formats.get(i).colorSpace();
				break;
			}
		}
		if (format == VK_FORMAT_UNDEFINED) {
			format = VK_FORMAT_B8G8R8A8_UNORM;
		}

		// present mode
		int mode = VK_PRESENT_MODE_FIFO_KHR;
		if (presentMode != VK_PRESENT_MODE_FIFO_KHR) {
			vkGetPhysicalDeviceSurfacePresentModesKHR(ctx.physicalDevice, surface, count, null);
			IntBuffer modes = stack.mallocInt(count.get(0));
			vkGetPhysicalDeviceSurfacePresentModesKHR(ctx.physicalDevice, surface, count, modes);
			for (int i = 0; i < modes.capacity(); i++) {
				if (modes.get(i) == VK_PRESENT_MODE_MAILBOX_KHR) {
					mode = VK_PRESENT_MODE_MAILBOX_KHR;
				} else if (modes.get(i) == VK_PRESENT_MODE_IMMEDIATE_KHR && mode != VK_PRESENT_MODE_MAILBOX_KHR) {
					mode = VK_PRESENT_MODE_IMMEDIATE_KHR;
				}
			}
		}

		int imageCount = Math.max(caps.minImageCount(), 2) + 1;
		if (caps.maxImageCount() > 0) {
			imageCount = Math.min(imageCount, caps.maxImageCount());
		}
		int composite = (caps.supportedCompositeAlpha() & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) != 0
				? VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR
				: Integer.lowestOneBit(caps.supportedCompositeAlpha());

		int usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
		swapchainCopyable = (caps.supportedUsageFlags() & VK_IMAGE_USAGE_TRANSFER_SRC_BIT) != 0;
		if (swapchainCopyable) {
			usage |= VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
		}
		long old = swapchain;
		destroySwapchain(false);
		VkSwapchainCreateInfoKHR sci = VkSwapchainCreateInfoKHR.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR).surface(surface).minImageCount(imageCount)
				.imageFormat(format).imageColorSpace(colorSpace).imageArrayLayers(1)
				.imageUsage(usage).imageSharingMode(VK_SHARING_MODE_EXCLUSIVE)
				.preTransform(caps.currentTransform()).compositeAlpha(composite).presentMode(mode).clipped(true)
				.oldSwapchain(old);
		sci.imageExtent().width(w).height(h);
		LongBuffer p = stack.mallocLong(1);
		int err = vkCreateSwapchainKHR(device, sci, null, p);
		if (old != NULL) {
			vkDestroySwapchainKHR(device, old, null);
		}
		swapchain = NULL;
		VulkanContext.check(err, "vkCreateSwapchainKHR");
		swapchain = p.get(0);
		swapFormat = format;
		extentW = w;
		extentH = h;

		vkGetSwapchainImagesKHR(device, swapchain, count, null);
		LongBuffer images = stack.mallocLong(count.get(0));
		vkGetSwapchainImagesKHR(device, swapchain, count, images);
		swapImages = new long[images.capacity()];
		swapViews = new long[images.capacity()];
		renderFinished = new long[images.capacity()];
		for (int i = 0; i < swapImages.length; i++) {
			swapImages[i] = images.get(i);
			swapViews[i] = imageView(stack, swapImages[i], format, VK_IMAGE_ASPECT_COLOR_BIT, null);
			renderFinished[i] = semaphore(stack);
		}

		if (renderPass == NULL || renderPassFormat != format) {
			destroyPipelines();
			if (renderPass != NULL) {
				vkDestroyRenderPass(device, renderPass, null);
			}
			renderPass = createRenderPass(stack, format);
			renderPassFormat = format;
		}

		// attachments
		int dsAspect = VK_IMAGE_ASPECT_STENCIL_BIT | (ctx.depthStencilHasDepth ? VK_IMAGE_ASPECT_DEPTH_BIT : 0);
		long[] ds = attachment(stack, ctx.depthStencilFormat, VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT, dsAspect,
				w, h);
		dsImage = ds[0];
		dsMemory = ds[1];
		dsView = ds[2];
		if (samples > 1) {
			long[] ms = attachment(stack, format, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT, VK_IMAGE_ASPECT_COLOR_BIT, w, h);
			msaaImage = ms[0];
			msaaMemory = ms[1];
			msaaView = ms[2];
		}
		framebuffers = new long[swapImages.length];
		for (int i = 0; i < swapImages.length; i++) {
			LongBuffer att = samples > 1 ? stack.longs(msaaView, dsView, swapViews[i]) : stack.longs(swapViews[i], dsView);
			VkFramebufferCreateInfo fci = VkFramebufferCreateInfo.calloc(stack)
					.sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO).renderPass(renderPass).pAttachments(att).width(w)
					.height(h).layers(1);
			VulkanContext.check(vkCreateFramebuffer(device, fci, null, p), "vkCreateFramebuffer");
			framebuffers[i] = p.get(0);
		}
		needsRecreate = false;
		return true;
	}

	/** Multisampled transient attachment: {image, memory, view}. */
	private long[] attachment(MemoryStack stack, int format, int usage, int aspect, int w, int h) {
		VkImageCreateInfo ici = VkImageCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
				.imageType(VK_IMAGE_TYPE_2D).format(format).mipLevels(1).arrayLayers(1).samples(samples)
				.tiling(VK_IMAGE_TILING_OPTIMAL).usage(usage | VK_IMAGE_USAGE_TRANSIENT_ATTACHMENT_BIT)
				.sharingMode(VK_SHARING_MODE_EXCLUSIVE).initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
		ici.extent().width(w).height(h).depth(1);
		LongBuffer p = stack.mallocLong(1);
		VulkanContext.check(vkCreateImage(device, ici, null, p), "vkCreateImage(attachment)");
		long image = p.get(0);
		VkMemoryRequirements req = VkMemoryRequirements.malloc(stack);
		vkGetImageMemoryRequirements(device, image, req);
		// Lazily allocated memory is free (tile memory) on Apple and mobile GPUs.
		int type = ctx.findMemoryType(req.memoryTypeBits(), VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT,
				VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT | VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT);
		VkMemoryAllocateInfo mai = VkMemoryAllocateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
				.allocationSize(req.size()).memoryTypeIndex(type);
		VulkanContext.check(vkAllocateMemory(device, mai, null, p), "vkAllocateMemory(attachment)");
		long mem = p.get(0);
		vkBindImageMemory(device, image, mem, 0);
		long view = imageView(stack, image, format, aspect, null);
		return new long[] { image, mem, view };
	}

	private long imageView(MemoryStack stack, long image, int format, int aspect, int[] swizzle) {
		VkImageViewCreateInfo ci = VkImageViewCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
				.image(image).viewType(VK_IMAGE_VIEW_TYPE_2D).format(format);
		if (swizzle != null) {
			ci.components().r(swizzle[0]).g(swizzle[1]).b(swizzle[2]).a(swizzle[3]);
		}
		ci.subresourceRange().aspectMask(aspect).baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
		LongBuffer p = stack.mallocLong(1);
		VulkanContext.check(vkCreateImageView(device, ci, null, p), "vkCreateImageView");
		return p.get(0);
	}

	private long createRenderPass(MemoryStack stack, int format) {
		boolean msaa = samples > 1;
		VkAttachmentDescription.Buffer att = VkAttachmentDescription.calloc(msaa ? 3 : 2, stack);
		int i = 0;
		// colour (multisampled when MSAA, otherwise the swapchain image)
		att.get(i++).format(format).samples(samples).loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
				.storeOp(msaa ? VK_ATTACHMENT_STORE_OP_DONT_CARE : VK_ATTACHMENT_STORE_OP_STORE)
				.stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE).stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
				.initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
				.finalLayout(msaa ? VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL : VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
		// stencil
		att.get(i++).format(ctx.depthStencilFormat).samples(samples).loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
				.storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE).stencilLoadOp(VK_ATTACHMENT_LOAD_OP_CLEAR)
				.stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE).initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
				.finalLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
		if (msaa) {
			att.get(i).format(format).samples(VK_SAMPLE_COUNT_1_BIT).loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
					.storeOp(VK_ATTACHMENT_STORE_OP_STORE).stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
					.stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE).initialLayout(VK_IMAGE_LAYOUT_UNDEFINED)
					.finalLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
		}
		VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack);
		colorRef.get(0).attachment(0).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
		VkAttachmentReference dsRef = VkAttachmentReference.calloc(stack).attachment(1)
				.layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
		VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack);
		subpass.get(0).pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS).colorAttachmentCount(1)
				.pColorAttachments(colorRef).pDepthStencilAttachment(dsRef);
		if (msaa) {
			VkAttachmentReference.Buffer resolveRef = VkAttachmentReference.calloc(1, stack);
			resolveRef.get(0).attachment(2).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
			subpass.get(0).pResolveAttachments(resolveRef);
		}
		VkSubpassDependency.Buffer dep = VkSubpassDependency.calloc(1, stack);
		dep.get(0).srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
				.srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT
						| VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT)
				.dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT
						| VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT)
				.srcAccessMask(0).dstAccessMask(
						VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
		VkRenderPassCreateInfo rpci = VkRenderPassCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO).pAttachments(att).pSubpasses(subpass)
				.pDependencies(dep);
		LongBuffer p = stack.mallocLong(1);
		VulkanContext.check(vkCreateRenderPass(device, rpci, null, p), "vkCreateRenderPass");
		return p.get(0);
	}

	// ==================================================================
	// Pipelines
	// ==================================================================

	private void destroyPipelines() {
		for (int i = 0; i < pipelines.length; i++) {
			if (pipelines[i] != NULL) {
				vkDestroyPipeline(device, pipelines[i], null);
				pipelines[i] = NULL;
			}
		}
	}

	private long pipeline(int key) {
		long p = pipelines[key];
		if (p == NULL) {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				p = createPipeline(stack, key & 3, key >>> 2);
			}
			pipelines[key] = p;
		}
		return p;
	}

	private static void stencilOp(VkStencilOpState s, int fail, int pass, int compare) {
		s.failOp(fail).passOp(pass).depthFailOp(VK_STENCIL_OP_KEEP).compareOp(compare).compareMask(0xFF)
				.writeMask(0xFF).reference(0);
	}

	private long createPipeline(MemoryStack stack, int blend, int stencilMode) {
		VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
		ByteBuffer main = stack.UTF8("main");
		stages.get(0).sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO).stage(VK_SHADER_STAGE_VERTEX_BIT)
				.module(vertModule).pName(main);
		stages.get(1).sType(VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO).stage(VK_SHADER_STAGE_FRAGMENT_BIT)
				.module(fragModule).pName(main);

		VkVertexInputBindingDescription.Buffer bind = VkVertexInputBindingDescription.calloc(1, stack);
		bind.get(0).binding(0).stride(DrawList.VERTEX_SIZE).inputRate(VK_VERTEX_INPUT_RATE_VERTEX);
		VkVertexInputAttributeDescription.Buffer attrs = VkVertexInputAttributeDescription.calloc(3, stack);
		attrs.get(0).location(0).binding(0).format(VK_FORMAT_R32G32_SFLOAT).offset(0);
		attrs.get(1).location(1).binding(0).format(VK_FORMAT_R32G32_SFLOAT).offset(8);
		attrs.get(2).location(2).binding(0).format(VK_FORMAT_R8G8B8A8_UNORM).offset(16);
		VkPipelineVertexInputStateCreateInfo vin = VkPipelineVertexInputStateCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO).pVertexBindingDescriptions(bind)
				.pVertexAttributeDescriptions(attrs);
		VkPipelineInputAssemblyStateCreateInfo ia = VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO)
				.topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);
		VkPipelineViewportStateCreateInfo vp = VkPipelineViewportStateCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO).viewportCount(1).scissorCount(1);
		VkPipelineRasterizationStateCreateInfo rs = VkPipelineRasterizationStateCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO).polygonMode(VK_POLYGON_MODE_FILL)
				.cullMode(VK_CULL_MODE_NONE).frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE).lineWidth(1f);
		VkPipelineMultisampleStateCreateInfo ms = VkPipelineMultisampleStateCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO).rasterizationSamples(samples);

		VkPipelineDepthStencilStateCreateInfo ds = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO).depthTestEnable(false)
				.depthWriteEnable(false).depthCompareOp(VK_COMPARE_OP_ALWAYS);
		boolean colorWrite = true;
		switch (stencilMode) {
		case S_NONE:
			ds.stencilTestEnable(false);
			break;
		case S_CLIP_TEST:
			ds.stencilTestEnable(true);
			stencilOp(ds.front(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_KEEP, VK_COMPARE_OP_EQUAL);
			stencilOp(ds.back(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_KEEP, VK_COMPARE_OP_EQUAL);
			break;
		case S_FILL_NONZERO:
			ds.stencilTestEnable(true);
			stencilOp(ds.front(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_INCREMENT_AND_WRAP, VK_COMPARE_OP_ALWAYS);
			stencilOp(ds.back(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_DECREMENT_AND_WRAP, VK_COMPARE_OP_ALWAYS);
			colorWrite = false;
			break;
		case S_FILL_EVENODD:
			ds.stencilTestEnable(true);
			stencilOp(ds.front(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_INVERT, VK_COMPARE_OP_ALWAYS);
			stencilOp(ds.back(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_INVERT, VK_COMPARE_OP_ALWAYS);
			colorWrite = false;
			break;
		case S_FILL_UNION:
			ds.stencilTestEnable(true);
			// Idempotent: overlapping pieces mark a pixel once (reference = 1).
			stencilOp(ds.front(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_REPLACE, VK_COMPARE_OP_ALWAYS);
			stencilOp(ds.back(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_REPLACE, VK_COMPARE_OP_ALWAYS);
			colorWrite = false;
			break;
		case S_COVER:
			ds.stencilTestEnable(true);
			stencilOp(ds.front(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_ZERO, VK_COMPARE_OP_NOT_EQUAL);
			stencilOp(ds.back(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_ZERO, VK_COMPARE_OP_NOT_EQUAL);
			break;
		case S_COVER_CLIP:
			ds.stencilTestEnable(true);
			stencilOp(ds.front(), VK_STENCIL_OP_ZERO, VK_STENCIL_OP_ZERO, VK_COMPARE_OP_LESS);
			stencilOp(ds.back(), VK_STENCIL_OP_ZERO, VK_STENCIL_OP_ZERO, VK_COMPARE_OP_LESS);
			break;
		case S_CLIP_RESET:
			ds.stencilTestEnable(true);
			stencilOp(ds.front(), VK_STENCIL_OP_REPLACE, VK_STENCIL_OP_REPLACE, VK_COMPARE_OP_ALWAYS);
			stencilOp(ds.back(), VK_STENCIL_OP_REPLACE, VK_STENCIL_OP_REPLACE, VK_COMPARE_OP_ALWAYS);
			colorWrite = false;
			break;
		case S_CLIP_SET:
			ds.stencilTestEnable(true);
			stencilOp(ds.front(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_REPLACE, VK_COMPARE_OP_NOT_EQUAL);
			stencilOp(ds.back(), VK_STENCIL_OP_KEEP, VK_STENCIL_OP_REPLACE, VK_COMPARE_OP_NOT_EQUAL);
			colorWrite = false;
			break;
		default:
			throw new IllegalArgumentException("stencil mode " + stencilMode);
		}

		VkPipelineColorBlendAttachmentState.Buffer cba = VkPipelineColorBlendAttachmentState.calloc(1, stack);
		VkPipelineColorBlendAttachmentState b = cba.get(0);
		b.colorWriteMask(colorWrite ? 0xF : 0);
		switch (blend) {
		case BLEND_SRC:
			b.blendEnable(false);
			break;
		case BLEND_CLEAR:
			b.blendEnable(true).srcColorBlendFactor(VK_BLEND_FACTOR_ZERO).dstColorBlendFactor(VK_BLEND_FACTOR_ZERO)
					.colorBlendOp(VK_BLEND_OP_ADD).srcAlphaBlendFactor(VK_BLEND_FACTOR_ZERO)
					.dstAlphaBlendFactor(VK_BLEND_FACTOR_ZERO).alphaBlendOp(VK_BLEND_OP_ADD);
			break;
		default:
			b.blendEnable(true).srcColorBlendFactor(VK_BLEND_FACTOR_ONE)
					.dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA).colorBlendOp(VK_BLEND_OP_ADD)
					.srcAlphaBlendFactor(VK_BLEND_FACTOR_ONE).dstAlphaBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
					.alphaBlendOp(VK_BLEND_OP_ADD);
		}
		VkPipelineColorBlendStateCreateInfo cb = VkPipelineColorBlendStateCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO).pAttachments(cba);
		VkPipelineDynamicStateCreateInfo dyn = VkPipelineDynamicStateCreateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO)
				.pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR,
						VK_DYNAMIC_STATE_STENCIL_REFERENCE, VK_DYNAMIC_STATE_STENCIL_COMPARE_MASK,
						VK_DYNAMIC_STATE_STENCIL_WRITE_MASK));
		VkGraphicsPipelineCreateInfo.Buffer gp = VkGraphicsPipelineCreateInfo.calloc(1, stack);
		gp.get(0).sType(VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO).pStages(stages).pVertexInputState(vin)
				.pInputAssemblyState(ia).pViewportState(vp).pRasterizationState(rs).pMultisampleState(ms)
				.pDepthStencilState(ds).pColorBlendState(cb).pDynamicState(dyn).layout(pipelineLayout)
				.renderPass(renderPass).subpass(0);
		LongBuffer p = stack.mallocLong(1);
		VulkanContext.check(vkCreateGraphicsPipelines(device, pipelineCache, gp, null, p), "vkCreateGraphicsPipelines");
		return p.get(0);
	}

	// ==================================================================
	// Buffers and textures
	// ==================================================================

	/** Host visible buffer: {buffer, memory, mapped address}. */
	private long[] hostBuffer(MemoryStack stack, long size, int usage) {
		VkBufferCreateInfo bci = VkBufferCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO)
				.size(size).usage(usage).sharingMode(VK_SHARING_MODE_EXCLUSIVE);
		LongBuffer p = stack.mallocLong(1);
		VulkanContext.check(vkCreateBuffer(device, bci, null, p), "vkCreateBuffer");
		long buffer = p.get(0);
		VkMemoryRequirements req = VkMemoryRequirements.malloc(stack);
		vkGetBufferMemoryRequirements(device, buffer, req);
		int type = ctx.findMemoryType(req.memoryTypeBits(),
				VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
				VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
		VkMemoryAllocateInfo mai = VkMemoryAllocateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
				.allocationSize(req.size()).memoryTypeIndex(type);
		VulkanContext.check(vkAllocateMemory(device, mai, null, p), "vkAllocateMemory(buffer)");
		long mem = p.get(0);
		vkBindBufferMemory(device, buffer, mem, 0);
		PointerBuffer mapped = stack.mallocPointer(1);
		VulkanContext.check(vkMapMemory(device, mem, 0, VK_WHOLE_SIZE, 0, mapped), "vkMapMemory");
		return new long[] { buffer, mem, mapped.get(0) };
	}

	private void ensureVertexCapacity(Frame f, long bytes) {
		if (bytes <= f.vertexCapacity) {
			return;
		}
		if (f.vertexBuffer != NULL) {
			vkDestroyBuffer(device, f.vertexBuffer, null);
			vkFreeMemory(device, f.vertexMemory, null);
		}
		long cap = Math.max(bytes + bytes / 2, 1 << 20);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			long[] b = hostBuffer(stack, cap, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT);
			f.vertexBuffer = b[0];
			f.vertexMemory = b[1];
			f.vertexMapped = b[2];
		}
		f.vertexCapacity = cap;
	}

	private void ensureStagingCapacity(Frame f, long bytes) {
		if (bytes <= f.stagingCapacity) {
			return;
		}
		if (f.stagingBuffer != NULL) {
			vkDestroyBuffer(device, f.stagingBuffer, null);
			vkFreeMemory(device, f.stagingMemory, null);
		}
		long cap = Math.max(bytes + bytes / 4, 4 << 20);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			long[] b = hostBuffer(stack, cap, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
			f.stagingBuffer = b[0];
			f.stagingMemory = b[1];
			f.stagingMapped = b[2];
		}
		f.stagingCapacity = cap;
	}

	private static int vkFormat(TextureRef t) {
		switch (t.format) {
		case TextureRef.FORMAT_RGBA:
			return VK_FORMAT_R8G8B8A8_UNORM;
		case TextureRef.FORMAT_R8:
			return VK_FORMAT_R8_UNORM;
		default:
			return VK_FORMAT_B8G8R8A8_UNORM;
		}
	}

	private static int[] swizzle(TextureRef t) {
		switch (t.swizzle) {
		case TextureRef.SWIZZLE_OPAQUE:
			return new int[] { VK_COMPONENT_SWIZZLE_IDENTITY, VK_COMPONENT_SWIZZLE_IDENTITY,
					VK_COMPONENT_SWIZZLE_IDENTITY, VK_COMPONENT_SWIZZLE_ONE };
		case TextureRef.SWIZZLE_ABGR:
			// bytes A,B,G,R land in channels r,g,b,a
			return new int[] { VK_COMPONENT_SWIZZLE_A, VK_COMPONENT_SWIZZLE_B, VK_COMPONENT_SWIZZLE_G,
					VK_COMPONENT_SWIZZLE_R };
		case TextureRef.SWIZZLE_GRAY:
			return new int[] { VK_COMPONENT_SWIZZLE_R, VK_COMPONENT_SWIZZLE_R, VK_COMPONENT_SWIZZLE_R,
					VK_COMPONENT_SWIZZLE_ONE };
		default:
			return null;
		}
	}

	private void createTexture(MemoryStack stack, TextureRef t) {
		int format = vkFormat(t);
		VkImageCreateInfo ici = VkImageCreateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
				.imageType(VK_IMAGE_TYPE_2D).format(format).mipLevels(1).arrayLayers(1).samples(VK_SAMPLE_COUNT_1_BIT)
				.tiling(VK_IMAGE_TILING_OPTIMAL).usage(VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
				.sharingMode(VK_SHARING_MODE_EXCLUSIVE).initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
		ici.extent().width(t.width).height(t.height).depth(1);
		LongBuffer p = stack.mallocLong(1);
		VulkanContext.check(vkCreateImage(device, ici, null, p), "vkCreateImage(texture)");
		t.image = p.get(0);
		VkMemoryRequirements req = VkMemoryRequirements.malloc(stack);
		vkGetImageMemoryRequirements(device, t.image, req);
		int type = ctx.findMemoryType(req.memoryTypeBits(), 0, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
		VkMemoryAllocateInfo mai = VkMemoryAllocateInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO)
				.allocationSize(req.size()).memoryTypeIndex(type);
		VulkanContext.check(vkAllocateMemory(device, mai, null, p), "vkAllocateMemory(texture)");
		t.memory = p.get(0);
		vkBindImageMemory(device, t.image, t.memory, 0);
		t.view = imageView(stack, t.image, format, VK_IMAGE_ASPECT_COLOR_BIT, swizzle(t));
		liveTextures.add(t);
	}

	private void destroyTexture(TextureRef t) {
		if (t.destroyed || t.image == NULL) {
			t.destroyed = true;
			return;
		}
		t.destroyed = true;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			for (int i = 0; i < t.descriptorSets.length; i++) {
				if (t.descriptorSets[i] != NULL) {
					long pool = descriptorPoolOf(t.descriptorSets[i]);
					if (pool != NULL) {
						vkFreeDescriptorSets(device, pool, stack.longs(t.descriptorSets[i]));
					}
					t.descriptorSets[i] = NULL;
				}
			}
		}
		destroyImage(t.image, t.memory, t.view);
		t.image = t.memory = t.view = NULL;
		liveTextures.remove(t);
	}

	private final HashMap<Long, Long> setToPool = new HashMap<Long, Long>();

	private long descriptorPoolOf(long set) {
		Long pool = setToPool.remove(set);
		return pool == null ? NULL : pool;
	}

	private long descriptorSet(MemoryStack stack, TextureRef t, int sampler) {
		long set = t.descriptorSets[sampler];
		if (set != NULL) {
			return set;
		}
		LongBuffer p = stack.mallocLong(1);
		int err = VK_ERROR_OUT_OF_POOL_MEMORY_KHR_VALUE;
		if (!descriptorPools.isEmpty()) {
			err = allocateSet(stack, descriptorPools.get(descriptorPools.size() - 1), p);
		}
		if (err != VK_SUCCESS) {
			VkDescriptorPoolSize.Buffer sizes = VkDescriptorPoolSize.calloc(1, stack);
			sizes.get(0).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1024);
			VkDescriptorPoolCreateInfo dpci = VkDescriptorPoolCreateInfo.calloc(stack)
					.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
					.flags(VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT).maxSets(1024).pPoolSizes(sizes);
			LongBuffer pp = stack.mallocLong(1);
			VulkanContext.check(vkCreateDescriptorPool(device, dpci, null, pp), "vkCreateDescriptorPool");
			descriptorPools.add(pp.get(0));
			VulkanContext.check(allocateSet(stack, pp.get(0), p), "vkAllocateDescriptorSets");
		}
		set = p.get(0);
		setToPool.put(set, descriptorPools.get(descriptorPools.size() - 1));
		VkDescriptorImageInfo.Buffer info = VkDescriptorImageInfo.calloc(1, stack);
		info.get(0).sampler(samplers[sampler]).imageView(t.view).imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
		VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);
		write.get(0).sType(VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET).dstSet(set).dstBinding(0)
				.descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(1).pImageInfo(info);
		vkUpdateDescriptorSets(device, write, null);
		t.descriptorSets[sampler] = set;
		return set;
	}

	private static final int VK_ERROR_OUT_OF_POOL_MEMORY_KHR_VALUE = -1000069000;

	private int allocateSet(MemoryStack stack, long pool, LongBuffer out) {
		VkDescriptorSetAllocateInfo ai = VkDescriptorSetAllocateInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO).descriptorPool(pool)
				.pSetLayouts(stack.longs(descriptorSetLayout));
		return vkAllocateDescriptorSets(device, ai, out);
	}

	// ==================================================================
	// Frame
	// ==================================================================

	/**
	 * Renders and presents one recorded frame. Texture uploads are always
	 * submitted, even when presenting isn't possible (no surface yet, zero size,
	 * swapchain out of date), so the recorder's caches never get out of sync.
	 * Returns true if the frame was presented.
	 */
	synchronized boolean render(DrawList dl) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			boolean present = surface != NULL;
			if (present && (swapchain == NULL || needsRecreate || needsResize(stack, dl))) {
				present = createSwapchain(stack, dl.fbWidth, dl.fbHeight);
			}
			Frame f = frames[(int) (frameNumber % FRAMES_IN_FLIGHT)];
			vkWaitForFences(device, f.fence, true, UINT64_MAX);
			runDeferred(frameNumber - FRAMES_IN_FLIGHT);

			int imageIndex = -1;
			if (present) {
				IntBuffer pIndex = stack.mallocInt(1);
				int err = vkAcquireNextImageKHR(device, swapchain, 1_000_000_000L, f.acquired, NULL, pIndex);
				if (err == VK_SUCCESS || err == VK_SUBOPTIMAL_KHR) {
					imageIndex = pIndex.get(0);
					if (err == VK_SUBOPTIMAL_KHR) {
						needsRecreate = true;
					}
				} else if (err == VK_ERROR_OUT_OF_DATE_KHR) {
					needsRecreate = true;
				} else if (err != VK_TIMEOUT && err != VK_NOT_READY) {
					VulkanContext.check(err, "vkAcquireNextImageKHR");
				}
				present = imageIndex >= 0;
			}
			if (!present && dl.uploads.isEmpty() && dl.released.isEmpty()) {
				return false;
			}
			vkResetFences(device, f.fence);

			// ---- copy vertices and uploads into this frame's buffers
			long vbytes = (long) dl.vertexCount * DrawList.VERTEX_SIZE;
			if (present && vbytes > 0) {
				ensureVertexCapacity(f, vbytes);
				memCopy(dl.vertices, f.vertexMapped, vbytes);
			}
			long stagingBytes = dl.stagingBytes();
			if (stagingBytes > 0) {
				ensureStagingCapacity(f, stagingBytes);
				dl.stage(f.stagingMapped);
			}

			VkCommandBuffer cmd = f.cmd;
			vkResetCommandPool(device, f.pool, 0);
			VkCommandBufferBeginInfo bi = VkCommandBufferBeginInfo.calloc(stack)
					.sType(VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO)
					.flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
			vkBeginCommandBuffer(cmd, bi);
			recordUploads(stack, cmd, f, dl);
			java.util.function.Consumer<java.awt.image.BufferedImage> capture = null;
			long[] captureBuffer = null;
			if (present) {
				recordDraws(stack, cmd, f, dl, imageIndex);
				capture = captureRequest;
				if (capture != null && swapchainCopyable) {
					captureRequest = null;
					captureBuffer = hostBuffer(stack, (long) extentW * extentH * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT);
					recordCapture(stack, cmd, swapImages[imageIndex], captureBuffer[0]);
				} else {
					capture = null;
				}
			}
			VulkanContext.check(vkEndCommandBuffer(cmd), "vkEndCommandBuffer");

			VkSubmitInfo si = VkSubmitInfo.calloc(stack).sType(VK_STRUCTURE_TYPE_SUBMIT_INFO)
					.pCommandBuffers(stack.pointers(cmd));
			int presentErr = VK_SUCCESS;
			if (present) {
				si.waitSemaphoreCount(1).pWaitSemaphores(stack.longs(f.acquired))
						.pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT))
						.pSignalSemaphores(stack.longs(renderFinished[imageIndex]));
			}
			synchronized (ctx.queueLock) {
				VulkanContext.check(vkQueueSubmit(ctx.queue, si, f.fence), "vkQueueSubmit");
				if (present) {
					VkPresentInfoKHR pi = VkPresentInfoKHR.calloc(stack).sType(VK_STRUCTURE_TYPE_PRESENT_INFO_KHR)
							.pWaitSemaphores(stack.longs(renderFinished[imageIndex])).swapchainCount(1)
							.pSwapchains(stack.longs(swapchain)).pImageIndices(stack.ints(imageIndex));
					presentErr = vkQueuePresentKHR(ctx.queue, pi);
				}
			}
			f.submittedFrame = frameNumber;
			scheduleReleases(dl);
			frameNumber++;
			if (captureBuffer != null) {
				vkWaitForFences(device, f.fence, true, UINT64_MAX);
				java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(extentW, extentH,
						java.awt.image.BufferedImage.TYPE_INT_RGB);
				int[] px = ((java.awt.image.DataBufferInt) img.getRaster().getDataBuffer()).getData();
				memIntBuffer(captureBuffer[2], px.length).get(px);
				if (swapFormat == VK_FORMAT_R8G8B8A8_UNORM) {
					for (int i = 0; i < px.length; i++) {
						int v = px[i];
						px[i] = (v & 0xFF) << 16 | (v & 0xFF00) | (v >>> 16) & 0xFF;
					}
				}
				vkDestroyBuffer(device, captureBuffer[0], null);
				vkFreeMemory(device, captureBuffer[1], null);
				try {
					capture.accept(img);
				} catch (Throwable t) {
					t.printStackTrace();
				}
			}
			if (presentErr == VK_ERROR_OUT_OF_DATE_KHR || presentErr == VK_SUBOPTIMAL_KHR) {
				needsRecreate = true;
			} else if (presentErr != VK_SUCCESS) {
				VulkanContext.check(presentErr, "vkQueuePresentKHR");
			}
			return present;
		}
	}

	private void recordCapture(MemoryStack stack, VkCommandBuffer cmd, long image, long buffer) {
		VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack);
		barrier.get(0).sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER).oldLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR)
				.newLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL).srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
				.dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).image(image)
				.srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT).dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT);
		barrier.get(0).subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
		vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, null,
				null, barrier);
		VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
		region.get(0).bufferOffset(0);
		region.get(0).imageSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
		region.get(0).imageExtent().set(extentW, extentH, 1);
		vkCmdCopyImageToBuffer(cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer, region);
		barrier.get(0).oldLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL).newLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR)
				.srcAccessMask(VK_ACCESS_TRANSFER_READ_BIT).dstAccessMask(0);
		vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, null, null,
				barrier);
	}

	private boolean needsResize(MemoryStack stack, DrawList dl) {
		VkSurfaceCapabilitiesKHR caps = VkSurfaceCapabilitiesKHR.malloc(stack);
		if (vkGetPhysicalDeviceSurfaceCapabilitiesKHR(ctx.physicalDevice, surface, caps) != VK_SUCCESS) {
			return true;
		}
		int w = caps.currentExtent().width(), h = caps.currentExtent().height();
		if (w == 0xFFFFFFFF) {
			w = dl.fbWidth;
			h = dl.fbHeight;
		}
		return w != extentW || h != extentH;
	}

	private void scheduleReleases(DrawList dl) {
		if (dl.released.isEmpty()) {
			return;
		}
		final ArrayList<TextureRef> list = new ArrayList<TextureRef>(dl.released);
		deferred.add(new Deferred(frameNumber, new Runnable() {
			@Override
			public void run() {
				for (TextureRef t : list) {
					destroyTexture(t);
				}
			}
		}));
	}

	private void runDeferred(long completedFrame) {
		for (int i = 0; i < deferred.size();) {
			Deferred d = deferred.get(i);
			if (d.frame <= completedFrame) {
				deferred.remove(i);
				d.action.run();
			} else {
				i++;
			}
		}
	}

	private void recordUploads(MemoryStack stack, VkCommandBuffer cmd, Frame f, DrawList dl) {
		if (dl.uploads.isEmpty()) {
			// Textures referenced by draws must exist even without uploads (shouldn't happen).
			return;
		}
		VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack);
		VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
		for (DrawList.Upload u : dl.uploads) {
			TextureRef t = u.texture;
			if (t.destroyed) {
				continue;
			}
			if (t.image == NULL) {
				createTexture(stack, t);
			}
			barrier.get(0).sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
					.oldLayout(t.initialized ? VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL : VK_IMAGE_LAYOUT_UNDEFINED)
					.newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL).srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
					.dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).image(t.image).srcAccessMask(0)
					.dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
			barrier.get(0).subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).baseMipLevel(0).levelCount(1)
					.baseArrayLayer(0).layerCount(1);
			vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
					VK_PIPELINE_STAGE_TRANSFER_BIT, 0, null, null, barrier);
			region.get(0).bufferOffset(u.arenaOffset).bufferRowLength(0).bufferImageHeight(0);
			region.get(0).imageSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(0).baseArrayLayer(0)
					.layerCount(1);
			region.get(0).imageOffset().set(u.x, u.y, 0);
			region.get(0).imageExtent().set(u.w, u.h, 1);
			vkCmdCopyBufferToImage(cmd, f.stagingBuffer, t.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
			barrier.get(0).oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
					.newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL).srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
					.dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
			vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0, null,
					null, barrier);
			t.initialized = true;
		}
	}

	private void recordDraws(MemoryStack stack, VkCommandBuffer cmd, Frame f, DrawList dl, int imageIndex) {
		VkClearValue.Buffer clear = VkClearValue.calloc(samples > 1 ? 3 : 2, stack);
		clear.get(0).color().float32(0, dl.clearR).float32(1, dl.clearG).float32(2, dl.clearB).float32(3, dl.clearA);
		clear.get(1).depthStencil().depth(1f).stencil(0);
		VkRenderPassBeginInfo rpbi = VkRenderPassBeginInfo.calloc(stack)
				.sType(VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO).renderPass(renderPass)
				.framebuffer(framebuffers[imageIndex]).pClearValues(clear);
		rpbi.renderArea().offset().set(0, 0);
		rpbi.renderArea().extent().set(extentW, extentH);
		vkCmdBeginRenderPass(cmd, rpbi, VK_SUBPASS_CONTENTS_INLINE);

		VkViewport.Buffer viewport = VkViewport.calloc(1, stack);
		viewport.get(0).x(0).y(0).width(extentW).height(extentH).minDepth(0).maxDepth(1);
		vkCmdSetViewport(cmd, 0, viewport);
		if (dl.vertexCount > 0 && dl.cmdCount > 0) {
			vkCmdBindVertexBuffers(cmd, 0, stack.longs(f.vertexBuffer), stack.longs(0));
			ByteBuffer push = stack.malloc(16);
			float invW = 2f / Math.max(1, dl.fbWidth), invH = 2f / Math.max(1, dl.fbHeight);
			VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
			long boundPipeline = NULL, boundSet = NULL;
			int lastFlags = -1, lastRef = -1, lastCmp = -1, lastWrite = -1;
			int lsx = -1, lsy = -1, lsw = -1, lsh = -1;
			int[] c = dl.cmds;
			for (int i = 0; i < dl.cmdCount; i++) {
				int o = i * DrawList.CMD_INTS;
				int count = c[o + DrawList.C_COUNT];
				if (count == 0) {
					continue;
				}
				TextureRef tex = dl.cmdTextures[i];
				if (tex == null || tex.destroyed) {
					continue;
				}
				if (tex.image == NULL || !tex.initialized) {
					continue;
				}
				int sx = Math.max(0, Math.min(c[o + DrawList.C_SX], extentW));
				int sy = Math.max(0, Math.min(c[o + DrawList.C_SY], extentH));
				int sw = Math.max(0, Math.min(c[o + DrawList.C_SW], extentW - sx));
				int sh = Math.max(0, Math.min(c[o + DrawList.C_SH], extentH - sy));
				if (sw == 0 || sh == 0) {
					continue;
				}
				long pipe = pipeline(c[o + DrawList.C_PIPELINE]);
				if (pipe != boundPipeline) {
					vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipe);
					boundPipeline = pipe;
				}
				if (sx != lsx || sy != lsy || sw != lsw || sh != lsh) {
					scissor.get(0).offset().set(sx, sy);
					scissor.get(0).extent().set(sw, sh);
					vkCmdSetScissor(cmd, 0, scissor);
					lsx = sx;
					lsy = sy;
					lsw = sw;
					lsh = sh;
				}
				int ref = c[o + DrawList.C_STENCIL_REF], cmp = c[o + DrawList.C_COMPARE_MASK],
						write = c[o + DrawList.C_WRITE_MASK];
				if (ref != lastRef) {
					vkCmdSetStencilReference(cmd, VK_STENCIL_FACE_FRONT_AND_BACK, ref);
					lastRef = ref;
				}
				if (cmp != lastCmp) {
					vkCmdSetStencilCompareMask(cmd, VK_STENCIL_FACE_FRONT_AND_BACK, cmp);
					lastCmp = cmp;
				}
				if (write != lastWrite) {
					vkCmdSetStencilWriteMask(cmd, VK_STENCIL_FACE_FRONT_AND_BACK, write);
					lastWrite = write;
				}
				long set = descriptorSet(stack, tex, c[o + DrawList.C_SAMPLER]);
				if (set != boundSet) {
					vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout, 0, stack.longs(set),
							null);
					boundSet = set;
				}
				int flags = c[o + DrawList.C_TEXFLAGS];
				if (flags != lastFlags) {
					push.putFloat(0, invW).putFloat(4, invH).putInt(8, flags).putInt(12, 0);
					vkCmdPushConstants(cmd, pipelineLayout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT,
							0, push);
					lastFlags = flags;
				}
				vkCmdDraw(cmd, count, 1, c[o + DrawList.C_FIRST], 0);
			}
		}
		vkCmdEndRenderPass(cmd);
	}

	/** Releases every GPU object. The renderer is unusable afterwards. */
	synchronized void dispose(Canvas canvas) {
		vkDeviceWaitIdle(device);
		destroySurface(canvas);
		destroySwapchain(true);
		for (TextureRef t : new ArrayList<TextureRef>(liveTextures)) {
			destroyTexture(t);
		}
		runDeferred(Long.MAX_VALUE);
		destroyPipelines();
		for (Frame f : frames) {
			if (f == null) {
				continue;
			}
			if (f.vertexBuffer != NULL) {
				vkDestroyBuffer(device, f.vertexBuffer, null);
				vkFreeMemory(device, f.vertexMemory, null);
			}
			if (f.stagingBuffer != NULL) {
				vkDestroyBuffer(device, f.stagingBuffer, null);
				vkFreeMemory(device, f.stagingMemory, null);
			}
			vkDestroyFence(device, f.fence, null);
			vkDestroySemaphore(device, f.acquired, null);
			vkDestroyCommandPool(device, f.pool, null);
		}
		for (long pool : descriptorPools) {
			vkDestroyDescriptorPool(device, pool, null);
		}
		descriptorPools.clear();
		for (long s : samplers) {
			vkDestroySampler(device, s, null);
		}
		if (renderPass != NULL) {
			vkDestroyRenderPass(device, renderPass, null);
		}
		vkDestroyShaderModule(device, vertModule, null);
		vkDestroyShaderModule(device, fragModule, null);
		vkDestroyPipelineLayout(device, pipelineLayout, null);
		vkDestroyDescriptorSetLayout(device, descriptorSetLayout, null);
		vkDestroyPipelineCache(device, pipelineCache, null);
	}
}
