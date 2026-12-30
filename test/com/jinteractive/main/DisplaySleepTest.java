package com.jinteractive.main;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Graphics2D;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.CanvasDisplay;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Row;
import com.loom.graph.Graph;
import com.loom.graph.nodes.UiCameraNode;
import com.loom.graph.nodes.UiWindowNode;
import com.loom.gui.AppWindowDisplay;

class DisplaySleepTest {
	private final GraphicsPanel panel = new GraphicsPanel(60) {
		@Override public void init() {}
		@Override public void drawGui(Graphics2D g) {}
		@Override public void draw(Graphics2D g) {}
		@Override public void update(float delta) {}
		@Override public void onMouseDrag(ButtonType button) {}
	};

	@AfterEach
	void cleanup() {
		Display.setFocused(null);
		UiCameraNode.GRAPHICS_PANEL = null;
		panel.stop();
	}

	@Test
	void savedOptionFollowsWindowAndChildFocus() {
		UiCameraNode.GRAPHICS_PANEL = panel;
		Graph source = new Graph();
		UiWindowNode node = new UiWindowNode(source);
		assertEquals(false, node.getAttribute("keep-display-awake").getValue());
		node.properties.put("quick_keep-display-awake", true).put("quick_title", "Player")
				.put("quick_x", 0).put("quick_y", 0);
		Graph loaded = Graph.fromJSON(source.toJSON());
		loaded.execute();
		AppWindowDisplay window = (AppWindowDisplay) ((UiWindowNode) loaded.findNode(node.getID())).getUIOutput();
		assertTrue(window.isKeepDisplayAwake());
		assertFalse(window.requestsDisplayAwake());
		window.takeFocus();
		assertTrue(window.requestsDisplayAwake());

		CanvasDisplay child = new CanvasDisplay(panel, panel.getCamera(1), new Box(0, 0, 80, 60));
		child.getInputSource().simulate(List.of());
		window.add(Row.wrap(child));
		child.takeFocus();
		assertTrue(window.requestsDisplayAwake());
		AppWindowDisplay other = new AppWindowDisplay(panel, panel.getCamera(1), "Other", 0, 0, true);
		other.takeFocus();
		assertFalse(window.requestsDisplayAwake());
		assertFalse(other.requestsDisplayAwake());
		child.takeFocus();
		window.hidden = true;
		assertFalse(window.requestsDisplayAwake());
		window.hidden = false;
		assertTrue(window.requestsDisplayAwake());
		loaded.stop();
		assertFalse(window.requestsDisplayAwake());
	}

	@Test
	void builtWindowUsesFrameFocusEvenWithoutFocusedControls() throws InterruptedException {
		AppWindowDisplay window = new AppWindowDisplay(panel, panel.getCamera(1), "Player", 0, 0, false) {
			@Override public boolean isFrameHosted() { return true; }
		};
		window.setKeepDisplayAwake(true);
		AtomicBoolean focused = new AtomicBoolean(false);
		var events = new LinkedBlockingQueue<String>();
		DisplaySleep sleep = new DisplaySleep(focused::get, () -> {
			events.add("acquired");
			try {
				Thread.sleep(Long.MAX_VALUE);
			} catch (InterruptedException release) {
				events.add("released");
			}
		});
		try {
			sleep.update(window.requestsDisplayAwake());
			assertTrue(events.isEmpty());
			focused.set(true);
			for (int i = 0; i < 60; i++) sleep.update(window.requestsDisplayAwake());
			assertEquals("acquired", events.poll(2, TimeUnit.SECONDS));
			focused.set(false);
			sleep.update(window.requestsDisplayAwake());
			assertEquals("released", events.poll(2, TimeUnit.SECONDS));
			focused.set(true);
			sleep.update(window.requestsDisplayAwake());
			assertEquals("acquired", events.poll(2, TimeUnit.SECONDS));
			window.setKeepDisplayAwake(false);
			sleep.update(window.requestsDisplayAwake());
			assertEquals("released", events.poll(2, TimeUnit.SECONDS));
		} finally {
			sleep.update(false);
		}
	}
}
