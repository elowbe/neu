package com.neoloom.gui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.math.Vector2D;
import com.loom.modelmodules.ModelReview;
import com.loom.modelmodules.ModelSecurity;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuGraph;

class ExecutionSecurityTest {
	private static class Panel extends Neu {
		@Override public void init() {}
	}

	@Test void controlsPersistOnlyOnSave(@TempDir Path root) throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("app.dir", root.toString());
		AppDirs.init("SecurityTest");
		assertEquals(ModelSecurity.DEFAULT, ModelSecurity.load());
		Panel panel = new Panel();
		panel.setSize(1200, 800);
		while (panel.cameras.size() < 5) panel.cameras.add(new Camera(panel));
		var settings = new SettingsDisplay(panel, new NeuGraph());
		settings.selectPage("application.security");
		settings.show();
		var image = new BufferedImage(1000, 660, BufferedImage.TYPE_INT_ARGB);
		var g = image.createGraphics();
		try {
			for (int i = 0; i < 100 && !settings.motion().interactive(); i++) {
				settings.draw(g);
				Thread.sleep(10);
			}
			assertTrue(settings.motion().interactive());
			var selected = SettingsDisplay.class.getDeclaredField("selectedPage");
			selected.setAccessible(true);
			var page = (SettingsDisplay.SettingsPage) selected.get(settings);
			assertEquals("application.security", page.info().id());
			panel.getInputController().setManualMouseMode(true);
			click(settings, 855, 201);
			panel.getInputController().setManualMouseMode(false);
			page.save();
			assertEquals(ModelSecurity.DEFAULT, ModelSecurity.load());
			click(settings, 571, 201);
			click(settings, 294, 309);
			click(settings, 294, 373);
			click(settings, 294, 437);
			assertEquals(ModelSecurity.DEFAULT, ModelSecurity.load());
			page.save();
			var saved = new ModelSecurity(ModelSecurity.Mode.ASK, false, true, false);
			assertEquals(saved, ModelSecurity.load());
			Path folder = AppDirs.path("model-trust").toPath();
			Path grant = Files.writeString(folder.resolve("a".repeat(64) + ".txt"), "approval");
			ModelReview.resetAll();
			assertFalse(Files.exists(grant));
			assertEquals(saved, ModelSecurity.load());
			Files.writeString(folder.resolve("policy.json"), "invalid");
			assertEquals(ModelSecurity.Mode.BLOCK, ModelSecurity.load().mode());
		} finally {
			g.dispose();
			settings.cancel();
		}
	}

	private static void click(SettingsDisplay settings, int x, int y) {
		settings.onMouseDown(new Vector2D(settings.bounds.position.x + x, settings.bounds.position.y + y), ButtonType.LEFT);
	}
}
