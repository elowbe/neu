package com.loom.graph.nodes;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.loom.gpu.Texture;
import com.loom.graph.Graph;
import com.loom.gui.AppWindowDisplay;

class UiCanvasCloseTest {
	private int appCloseCount;
	private final GraphicsPanel panel = new GraphicsPanel(60) {
		@Override public void addDisplay(Display display) {
			// The render loop may access the mode as soon as the window is published.
			if (display instanceof AppWindowDisplay window)
				assertNotNull(window.getMode());
			super.addDisplay(display);
		}
		@Override public void init() {}
		@Override public void drawGui(Graphics2D g) {}
		@Override public void draw(Graphics2D g) {}
		@Override public void update(float delta) {}
		@Override public void onMouseDrag(ButtonType button) {}
		@Override public void onWindowClose() { appCloseCount++; }
	};

	@AfterEach
	void cleanup() {
		panel.destroy();
	}

	private CanvasDisplay runCloseScript(AppWindowDisplay parent) throws Exception {
		UiCanvasNode node = new UiCanvasNode(new Graph());
		node.setAttributeValue("camera", panel.getCamera(1));
		node.setAttributeValue("parent", parent);
		node.setAttributeValue("script", """
				void tick(Float delta) {
				    closeWindow()
				    closeWindow()
				}
				void destroy() { globals.cleaned = true }
				""");
		node.execute();
		CanvasDisplay canvas = (CanvasDisplay) node.getUIOutput();
		canvas.think(.016f);
		SwingUtilities.invokeAndWait(() -> {});
		assertEquals("", node.getAttribute("exception_log").getValue());
		assertEquals(canvas.isDestroyed(), Boolean.TRUE.equals(node.getGraph().globalStorage.get("cleaned")));
		return canvas;
	}

	@Test
	void closesOnlyTheContainingWindowInNeu() throws Exception {
		var window = new AppWindowDisplay(panel, panel.getCamera(1), "Game", 0, 0, true);
		var other = new AppWindowDisplay(panel, panel.getCamera(1), "Other", 0, 0, true);
		assertTrue(runCloseScript(window).isDestroyed());
		assertTrue(window.isDestroyed());
		assertFalse(other.isDestroyed());
		assertEquals(0, appCloseCount);
	}

	@Test
	void requestsNormalAppShutdownOnceForTheMainWindow() throws Exception {
		var window = new AppWindowDisplay(panel, panel.getCamera(1), "Game", 0, 0, false) {
			@Override public boolean isFrameHosted() { return true; }
		};
		runCloseScript(window);
		assertEquals(1, appCloseCount);
	}

	@Test
	void doesNothingWithoutAWindow() throws Exception {
		assertFalse(runCloseScript(null).isDestroyed());
		assertEquals(0, appCloseCount);
	}

	@Tag("external")
	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void gpuDestroyRunsOnceAfterPendingFrameBeforeDisposal(boolean timeout) throws Exception {
		Graph graph = new Graph();
		var ready = new CompletableFuture<CanvasDisplay>();
		UiCanvasNode node = new UiCanvasNode(graph) {
			@Override public void setUIOutput(Display display) {
				super.setUIOutput(display);
				ready.complete((CanvasDisplay) display);
			}
		};
		var rendering = new CountDownLatch(1);
		var resume = new CountDownLatch(1);
		var destroys = new AtomicInteger();
		graph.globalStorage.put("rendering", rendering);
		graph.globalStorage.put("resume", resume);
		graph.globalStorage.put("destroys", destroys);
		node.setAttributeValue("camera", panel.getCamera(1));
		node.setAttributeValue("script", """
				@Field Texture texture
				void setup(Gpu gpu) {
				    globals.owner = Thread.currentThread()
				    texture = gpu.texture(2, 2)
				    globals.texture = texture
				}
				void render(Gpu gpu) {
				    globals.rendering.countDown()
				    assert globals.resume.await(10, java.util.concurrent.TimeUnit.SECONDS)
				    globals.finished = true
				}
				void destroy() {
				    globals.destroys.incrementAndGet()
				    assert Thread.currentThread() == globals.owner
				    assert globals.finished
				    texture.linear()
				    texture.delete()
				    globals.cleaned = true
				}
				""");
		graph.isRunning = true;
		Thread run = Thread.ofPlatform().start(node::execute);
		Graphics2D graphics = new BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB).createGraphics();
		try {
			CanvasDisplay canvas = ready.get(10, TimeUnit.SECONDS);
			canvas.draw(graphics);
			assertTrue(rendering.await(5, TimeUnit.SECONDS), () -> node.getAttribute("exception_log").toString());
			Thread worker = (Thread) graph.globalStorage.get("owner");
			Texture texture = (Texture) graph.globalStorage.get("texture");
			assertThrows(IllegalStateException.class, texture::delete);
			if (timeout)
				graph.isRunning = false; // The last frame remains visible until a later display close.
			else
				graph.stop();
			run.join(3000);
			assertFalse(run.isAlive());
			assertEquals(0, destroys.get());
			resume.countDown();
			worker.join(5000);
			assertFalse(worker.isAlive());
			canvas.destroy();
			assertEquals("", node.getAttribute("exception_log").getValue());
			assertEquals(1, destroys.get());
			assertEquals(true, graph.globalStorage.get("cleaned"));
		} finally {
			resume.countDown();
			graph.stop();
			graphics.dispose();
		}
	}
}
