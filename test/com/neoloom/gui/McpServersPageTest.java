package com.neoloom.gui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.math.Vector2D;
import com.loom.LoomSettings;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuGraph;
import com.neoloom.mcp.McpServerConfig;

class McpServersPageTest {
	private static class Panel extends Neu {
		@Override public void init() {}
	}

	@Test void editValidateAndSave(@TempDir Path root) throws Exception {
		System.setProperty("app.dir", root.toString());
		AppDirs.init("McpSettingsTest");
		LoomSettings.edit(settings -> settings.put("unrelated", "keep"));
		Panel panel = new Panel();
		panel.setSize(1200, 800);
		while (panel.cameras.size() < 5) panel.cameras.add(new Camera(panel));
		var settings = new SettingsDisplay(panel, new NeuGraph());
		settings.selectPage("ai.mcp-servers");
		settings.show();
		var image = new BufferedImage(1000, 660, BufferedImage.TYPE_INT_ARGB);
		var g = image.createGraphics();
		try {
			for (int i = 0; i < 100 && !settings.motion().interactive(); i++) {
				settings.draw(g);
				Thread.sleep(10);
			}
			assertTrue(settings.motion().interactive());
			var field = SettingsDisplay.class.getDeclaredField("selectedPage");
			field.setAccessible(true);
			var page = (McpServersPage) field.get(settings);
			settings.draw(g);
			click(settings, 486, 148); // Disable the built-in.
			click(settings, 899, 320);
			type(panel, settings, "9821");
			click(settings, 300, 204); // Select the built-in ComfyUI server.
			settings.draw(g);
			click(settings, 486, 148);
			click(settings, 906, 80);
			settings.draw(g);
			type(panel, settings, "library");
			assertNotNull(page.validate());
			click(settings, 546, 283);
			type(panel, settings, "https://example.com/mcp");
			click(settings, 545, 362);
			type(panel, settings, "{\"Authorization\": \"Bearer ${TOKEN}\"}");
			assertNull(page.validate());
			settings.draw(g);
			click(settings, 781, 82);
			settings.draw(g);
			type(panel, settings, "local");
			click(settings, 546, 283);
			type(panel, settings, "example-server");
			click(settings, 545, 362);
			type(panel, settings, "[\"a b\"");
			assertNotNull(page.validate());
			click(settings, 902, 343);
			settings.keyPressed(new KeyEvent(panel, KeyEvent.KEY_PRESSED, 0, 0, KeyEvent.VK_END, KeyEvent.CHAR_UNDEFINED));
			type(panel, settings, "]");
			assertNull(page.validate());
			settings.draw(g);
			assertFalse(LoomSettings.loadOrCreate().has(McpServerConfig.SETTINGS_KEY));
			page.save();
			JSONObject saved = LoomSettings.loadOrCreate();
			assertEquals("keep", saved.getString("unrelated"));
			var servers = saved.getJSONArray(McpServerConfig.SETTINGS_KEY);
			assertEquals(4, servers.length());
			assertFalse(servers.getJSONObject(0).getBoolean("enabled"));
			assertEquals("comfyui", servers.getJSONObject(1).getString("type"));
			assertFalse(servers.getJSONObject(1).getBoolean("enabled"));
			assertEquals("9821", servers.getJSONObject(0).getString("port"));
			assertEquals("Bearer ${TOKEN}", servers.getJSONObject(2).getJSONObject("headers").getString("Authorization"));
			assertEquals("a b", servers.getJSONObject(3).getJSONArray("args").getString(0));
			assertNull(new McpServersPage(saved).validate());
			click(settings, 906, 147);
			click(settings, 906, 147);
			page.save();
			assertEquals(3, LoomSettings.loadOrCreate().getJSONArray(McpServerConfig.SETTINGS_KEY).length());
			settings.selectPage("ai.agent");
			settings.draw(g);
		} finally {
			g.dispose();
			settings.cancel();
		}
	}

	private static void click(SettingsDisplay settings, int x, int y) {
		settings.onMouseDown(new Vector2D(settings.bounds.position.x + x, settings.bounds.position.y + y), ButtonType.LEFT);
	}

	private static void type(Panel panel, SettingsDisplay settings, String text) {
		for (char c : text.toCharArray())
			settings.keyTyped(new KeyEvent(panel, KeyEvent.KEY_TYPED, 0, 0, KeyEvent.VK_UNDEFINED, c));
	}
}
