package com.neoloom.gui;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.jinteractive.main.Camera;
import com.jinteractive.math.Vector2D;
import com.loom.agent.stats.AgentStats;
import com.loom.agent.stats.CliUsage;
import com.neoloom.main.Neu;
import com.neoloom.mcp.ClaudeConfigProfile;

class AgentStatisticsPageTest {
	private static class Panel extends Neu {
		@Override public void init() {}
	}

	@Test void dashboard(@TempDir Path root) throws Exception {
		System.setProperty("app.dir", root.toString());
		AppDirs.init("AgentStatisticsPageTest");
		var panel = new Panel();
		panel.setSize(1200, 800);
		while (panel.cameras.size() < 5) panel.cameras.add(new Camera(panel));
		var settings = new SettingsDisplay(panel);
		settings.selectPage("ai.statistics");
		var area = new Rectangle(15, 15, 708, 512);
		var image = new BufferedImage(738, 542, BufferedImage.TYPE_INT_RGB);
		var g = image.createGraphics();
		g.setBackground(java.awt.Color.BLACK);
		g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		try {
			long now = Instant.now().getEpochSecond();
			var data = new AgentStats.Snapshot(List.of(
					new AgentStats.Model("openai:gpt-6.3-astra", 1000000, 180000, 10000, 34060, 7.98),
					new AgentStats.Model("anthropic:claude-opus-5-6", 350000, 10500, 3025, 18601, 1.22)),
					List.of(new AgentStats.Calls(AgentStats.Source.builtInServer("ComfyUI"), 29, 1, 31000),
							new AgentStats.Calls(AgentStats.Source.builtInServer("Blender"), 17, 1, 2500),
							new AgentStats.Calls(AgentStats.Source.server("docs"), 5, 0, 44)),
					List.of(new AgentStats.Calls(AgentStats.Source.tool("a", "resize_image", "Resize Image.neu"), 18, 1, 3400),
							new AgentStats.Calls(AgentStats.Source.tool("b", "echo", "Echo.neu"), 0, 0, 0)),
					List.of(new AgentStats.Limit("Codex", "default", "Weekly", 99d, "", now + 600000, now),
							new AgentStats.Limit("Claude", CliUsage.profile("p"), "Session", 100d, "", now + 2600, now),
							new AgentStats.Limit("Claude", CliUsage.profile("w"), "Session", 100d, "", now + 15000, now),
							new AgentStats.Limit("Claude", CliUsage.profile("p"), "Weekly", 70d, "", now + 7300, now),
							new AgentStats.Limit("Claude", CliUsage.profile("w"), "Weekly", 91d, "", now + 439200, now),
							new AgentStats.Limit("Claude", CliUsage.profile("w"), "Fable", 100d, "", now + 439200, now)));
			var window = new AtomicInteger();
			var queries = new AtomicInteger();
			var page = new AgentStatisticsPage(List.of(ClaudeConfigProfile.create("Personal", "p"),
					ClaudeConfigProfile.create("Work", "w")), days -> {
						window.set(days);
						return CompletableFuture.completedFuture(data);
					}, dirs -> {
						assertEquals(List.of("p", "w"), dirs);
						queries.incrementAndGet();
						return CompletableFuture.completedFuture(Map.of());
					});
			for (String tab : List.of("usage", "limits")) {
				if (tab.equals("limits")) page.onMouseDown(settings, new Vector2D(300, 30), area);
				page.draw(settings, g, area);
				assertEquals(tab.equals("limits") ? 1 : 0, queries.get());
				assertEquals(30, window.get());
				page.draw(settings, g, area);
				g.clearRect(0, 0, image.getWidth(), image.getHeight());
				page.draw(settings, g, area);
				if (Boolean.getBoolean("neu.test.renderStats"))
					javax.imageio.ImageIO.write(image, "png", Path.of("target/stats-" + tab + ".png").toFile());
				int[] before = image.getRGB(15, 85, 708, 440, null, 0, 708);
				page.onScroll(settings, -40, area);
				g.clearRect(0, 0, image.getWidth(), image.getHeight());
				page.draw(settings, g, area);
				int[] after = image.getRGB(15, 85, 708, 440, null, 0, 708);
				if (tab.equals("limits")) assertArrayEquals(before, after, "Codex and Claude fit without scrolling");
				else assertFalse(java.util.Arrays.equals(before, after));
			}
			assertEquals(1, queries.get());
			page.onMouseDown(settings, new Vector2D(670, 30), area);
			page.draw(settings, g, area);
			assertEquals(2, queries.get());
			long later = System.currentTimeMillis() + 61_000;
			page.load(later);
			assertEquals(3, queries.get());
			page.load(later + 1000);
			assertEquals(3, queries.get());
			page.onMouseDown(settings, new Vector2D(200, 30), area);
			page.draw(settings, g, area);
			page.onMouseDown(settings, new Vector2D(430, 30), area);
			page.draw(settings, g, area);
			page.load(later + 120_000);
			assertEquals(3, queries.get());
			assertEquals(1, window.get());
		} finally {
			g.dispose();
			settings.cancel();
		}
	}
}
