package com.loom.gpu;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL11.glIsTexture;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.loom.GLContextManager;

@Tag("external")
class CanvasGpuRendererTest {
	@Test
	void freesResourcesEvenWhenSetupAndDestroyThrow() throws InterruptedException {
		var owner = new AtomicReference<Thread>();
		var texture = new AtomicReference<Texture>();
		var warnings = new ArrayList<String>();
		try (var renderer = new CanvasGpuRenderer(gpu -> {
			owner.set(Thread.currentThread());
			texture.set(gpu.texture(2, 2));
			throw new IllegalStateException("setup failed");
		}, null, () -> {
			assertSame(owner.get(), Thread.currentThread());
			assertTrue(glIsTexture(texture.get().getId()));
			throw new IllegalStateException("destroy failed");
		}, warnings::add)) {
			var failure = assertThrows(IllegalStateException.class, () -> renderer.frame(4, 4, 0, 0, false, 5000));
			assertEquals("setup failed", failure.getMessage());
		}
		owner.get().join(5000);
		assertFalse(owner.get().isAlive());
		assertTrue(warnings.stream().anyMatch(w -> w.contains("destroy failed")), warnings::toString);
		// The shared master context would keep the texture alive if disposal had been skipped.
		GLContextManager.ensureContext();
		try {
			assertFalse(glIsTexture(texture.get().getId()));
		} finally {
			GLContextManager.cleanupThread();
			GLContextManager.cleanupAll();
		}
	}
}
