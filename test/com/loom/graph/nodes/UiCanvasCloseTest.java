package com.loom.graph.nodes;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Graphics2D;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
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
}
