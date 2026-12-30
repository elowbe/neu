package com.neoloom.gui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.jinteractive.main.Camera;
import com.jinteractive.math.Vector2D;
import com.loom.LoomSettings;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuGraph;
import com.neoloom.main.OllamaAgentOption;

class OllamaSettingsTest {
	private static class Panel extends Neu {
		@Override public void init() {}
	}

	@Test void editValidateSaveAndReset(@TempDir Path root) throws Exception {
		System.setProperty("app.dir", root.toString());
		AppDirs.init("OllamaSettingsTest");
		LoomSettings.edit(settings -> settings.put("unrelated", "keep"));
		Panel panel = new Panel();
		panel.setSize(1200, 800);
		while (panel.cameras.size() < 5) panel.cameras.add(new Camera(panel));
		var settings = new SettingsDisplay(panel, new NeuGraph());
		settings.selectPage("ai.ollama");
		settings.show();
		var selected = SettingsDisplay.class.getDeclaredField("selectedPage");
		selected.setAccessible(true);
		var page = (SettingsDisplay.SettingsPage) selected.get(settings);
		var image = new BufferedImage(1000, 660, BufferedImage.TYPE_INT_ARGB);
		var g = image.createGraphics();
		try {
			settings.draw(g);
			edit(panel, settings, page, 330, 195, "https://myserver.test/");
			edit(panel, settings, page, 330, 360, "4096.5");
			assertTrue(page.validate().contains("Context length"));
			edit(panel, settings, page, 330, 360, "24576");
			edit(panel, settings, page, 700, 360, "3072");
			edit(panel, settings, page, 330, 450, "0");
			edit(panel, settings, page, 700, 450, "1.15");
			edit(panel, settings, page, 330, 540, "25");
			edit(panel, settings, page, 700, 540, "1.2");
			assertTrue(page.validate().contains("Top P"));
			edit(panel, settings, page, 700, 540, "0.8");
			assertNull(page.validate());
			assertFalse(LoomSettings.loadOrCreate().has(OllamaAgentOption.SETTINGS_KEY));
			page.save();
			JSONObject expected = new JSONObject().put("num_ctx", 24576).put("num_predict", 3072)
					.put("temperature", 0).put("repeat_penalty", 1.15).put("top_k", 25).put("top_p", 0.8);
			assertTrue(expected.similar(OllamaAgentOption.load()));
			page.onMouseDown(settings, new Vector2D(850, 275), null);
			page.save();
			var saved = LoomSettings.loadOrCreate();
			assertEquals("keep", saved.getString("unrelated"));
			assertEquals("https://myserver.test", saved.getString("llm_server_url"));
			var defaults = OllamaAgentOption.load();
			assertFalse(defaults.has("num_ctx"));
			assertFalse(defaults.has("num_predict"));
			assertEquals(0.2, defaults.getDouble("temperature"));
		} finally {
			g.dispose();
			settings.cancel();
		}
	}

	private static void edit(Panel panel, SettingsDisplay settings, SettingsDisplay.SettingsPage page,
			int x, int y, String text) {
		page.onMouseDown(settings, new Vector2D(x, y), null);
		settings.keyPressed(new KeyEvent(panel, KeyEvent.KEY_PRESSED, 0, KeyEvent.CTRL_DOWN_MASK, KeyEvent.VK_A, 'a'));
		for (char c : text.toCharArray())
			settings.keyTyped(new KeyEvent(panel, KeyEvent.KEY_TYPED, 0, 0, KeyEvent.VK_UNDEFINED, c));
	}
}
