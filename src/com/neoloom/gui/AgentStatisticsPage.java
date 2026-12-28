package com.neoloom.gui;

import static com.neoloom.gui.NeuUI.*;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

import org.json.JSONObject;

import com.jinteractive.math.Vector2D;
import com.loom.agent.stats.AgentStats;
import com.loom.agent.stats.AgentStats.Calls;
import com.loom.agent.stats.AgentStats.Limit;
import com.loom.agent.stats.AgentStats.Model;
import com.loom.agent.stats.AgentStats.Snapshot;
import com.loom.agent.stats.AgentStats.Source;
import com.loom.agent.stats.CliUsage;
import com.loom.agent.stats.ProviderLimits;
import com.loom.agent.stats.ProviderLimits.Issue;
import com.neoloom.gui.SettingsDisplay.PageInfo;
import com.neoloom.mcp.ClaudeConfigProfile;
import com.neoloom.mcp.CustomAgentTool;
import com.neoloom.mcp.McpServerConfig;

/** Read-only dashboard. Database and provider queries stay off the paint thread. */
final class AgentStatisticsPage implements SettingsDisplay.SettingsPage {
	private static final int[] DAYS = { 1, 7, 30, 0 };
	private static final String[] PERIODS = { "Today", "7 days", "30 days", "All time" };
	private static final Color CLAUDE = new Color(0xE28761);
	private static final Color CODEX = new Color(0xCCCCD2);
	@FunctionalInterface
	interface QuotaLookup {
		CompletableFuture<Map<String, Issue>> refresh(List<String> dirs);
	}

	private final IntFunction<CompletableFuture<Snapshot>> loader;
	private final QuotaLookup query;
	private final List<String> configDirs;
	private CompletableFuture<Map<String, Issue>> refreshing;
	private Map<String, Issue> issues = Map.of();
	private long nextQuery;
	private final Map<String, String> profiles = new LinkedHashMap<>();
	private final List<Rectangle> ranges = new ArrayList<>();
	private final Rectangle usage = new Rectangle(), limits = new Rectangle(), refresh = new Rectangle();
	private int period = 2, scroll, maxScroll;
	private boolean showLimits, failed;
	private long reloadAt;
	private CompletableFuture<Snapshot> pending;
	private Snapshot data;

	AgentStatisticsPage(JSONObject settings) {
		this(ClaudeConfigProfile.fromJson(settings.optJSONArray(ClaudeConfigProfile.SETTINGS_KEY)), loader(settings), ProviderLimits::refresh);
	}

	private static IntFunction<CompletableFuture<Snapshot>> loader(JSONObject settings) {
		var configured = new ArrayList<Source>();
		for (var tool : CustomAgentTool.fromJson(settings.optJSONArray(CustomAgentTool.SETTINGS_KEY))) {
			configured.add(tool.usageSource());
		}
		for (var server : McpServerConfig.fromJson(settings.optJSONArray(McpServerConfig.SETTINGS_KEY), ignored -> {})) {
			configured.add(server.usageSource());
		}
		return days -> read(days, configured);
	}

	AgentStatisticsPage(List<ClaudeConfigProfile> configs, IntFunction<CompletableFuture<Snapshot>> loader,
			QuotaLookup query) {
		this.query = query;
		configDirs = configs.stream().map(ClaudeConfigProfile::path).toList();
		this.loader = loader;
		profiles.put("default", "Default");
		for (var config : configs) profiles.put(CliUsage.profile(config.path()), config.label());
	}

	@Override public PageInfo info() {
		return new PageInfo("ai.statistics", "Artificial Intelligence", "Statistics", "AI statistics",
				"Local token usage, estimated API costs, MCP servers, agent tools and provider limits.");
	}

	void load(long now) {
		if (showLimits && refreshing != null && refreshing.isDone()) {
			try {
				issues = refreshing.join();
			} catch (CompletionException e) {
				issues = Map.of("Codex", Issue.FAILED, "default", Issue.FAILED);
			}
			refreshing = null;
			pending = null;
			reloadAt = 0;
		}
		if (showLimits && refreshing == null && now >= nextQuery) {
			nextQuery = now + 60_000;
			refreshing = query.refresh(configDirs);
		}
		if (pending != null && pending.isDone()) {
			try {
				data = pending.join();
				failed = false;
			} catch (CompletionException e) {
				failed = true;
			}
			pending = null;
		}
		if (pending != null || now < reloadAt) return;
		reloadAt = now + 10_000;
		pending = loader.apply(DAYS[period]);
	}

	private static CompletableFuture<Snapshot> read(int days, List<Source> configured) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return AgentStats.read(days, configured);
			} catch (SQLException e) {
				throw new CompletionException(e);
			}
		});
	}

	@Override public void onMouseDown(SettingsDisplay ui, Vector2D point, Rectangle area) {
		if (showLimits && refresh.contains(point.x, point.y)) {
			if (refreshing == null) nextQuery = 0;
			return;
		}
		if (usage.contains(point.x, point.y) || limits.contains(point.x, point.y)) {
			if (showLimits == limits.contains(point.x, point.y)) return;
			showLimits = !showLimits;
			if (showLimits && refreshing == null) nextQuery = 0;
		} else {
			int i = 0;
			while (i < ranges.size() && !ranges.get(i).contains(point.x, point.y)) i++;
			if (i == ranges.size()) return;
			period = i;
		}
		scroll = 0;
		pending = null;
		data = null;
		failed = false;
		reloadAt = 0;
	}

	@Override public void onScroll(SettingsDisplay ui, int amount, Rectangle area) {
		scroll = Math.clamp(scroll - amount * 36, 0, maxScroll);
	}

	@Override public void draw(SettingsDisplay ui, Graphics2D g, Rectangle area) {
		load(System.currentTimeMillis());
		int x = area.x, y = area.y, w = area.width;
		text(g, "AI statistics", x, y + 21, 155, titleFont(), TEXT);
		usage.setBounds(x + 155, y, 85, 31);
		limits.setBounds(x + 246, y, 85, 31);
		ui.drawButton(g, usage, "Usage", !showLimits);
		ui.drawButton(g, limits, "Limits", showLimits);
		ranges.clear();
		if (showLimits) {
			refresh.setBounds(x + w - 92, y, 92, 31);
			ui.drawButton(g, refresh, refreshing == null ? "Refresh" : "Checking…", false);
		} else {
			refresh.setBounds(0, 0, 0, 0);
			for (int i = 0; i < DAYS.length; i++) {
				var button = new Rectangle(x + w - (4 - i) * 82 + 5, y, 77, 31);
				ui.drawButton(g, button, PERIODS[i], period == i);
				ranges.add(button);
			}
		}
		String note = showLimits ? "Percentage left   ·   Checks provider accounts every minute while open   ·   No prompts sent"
				: "On this device   ·   Standard API estimates in USD   ·   Cached reads and writes are included in input";
		if (AgentStats.missedWrites()) note = "Some activity could not be saved. Check your app data folder.";
		if (failed) note = "Could not read agent-stats.sqlite. Check your app data folder.";
		text(g, note, x, y + 53, w, smallFont(), failed || AgentStats.missedWrites() ? WARNING : MUTED);
		if (data == null) {
			if (!failed) text(g, showLimits ? "Checking account limits…" : "Loading local statistics…", x, y + 94, w, bodyFont(), MUTED);
			return;
		}
		int top = y + 70, height = area.height - 70;
		var content = (Graphics2D) g.create();
		content.clipRect(x, top, w, height);
		int start = top - scroll;
		int end = showLimits ? limits(content, x, start, w - 10) : usage(content, x, start, w - 10);
		content.dispose();
		maxScroll = Math.max(0, end - start - height);
		scroll = Math.min(scroll, maxScroll);
		scrollThumb(g, x + w - 4, top, height, end - start, scroll);
	}

	private int usage(Graphics2D g, int x, int y, int w) {
		long input = 0, generated = 0;
		double cost = 0;
		boolean partial = false;
		for (var m : data.models()) {
			input += m.input();
			generated += m.generated();
			if (m.cost() == null) partial = true;
			else cost += m.cost();
		}
		long servers = data.servers().stream().mapToLong(Calls::count).sum();
		long tools = data.tools().stream().mapToLong(Calls::count).sum();
		int step = (w + 8) / 5;
		metric(g, x, y, step - 8, "Generated", number(generated), INFO);
		metric(g, x + step, y, step - 8, "Input tokens", number(input), TEXT);
		metric(g, x + step * 2, y, step - 8, partial ? "Est. cost · partial" : "Est. cost", money(cost), SUCCESS);
		metric(g, x + step * 3, y, step - 8, "MCP calls", number(servers), TEXT);
		metric(g, x + step * 4, y, w - step * 4, ".neu tool calls", number(tools), TEXT);
		y += 92;
		text(g, "Models", x, y, 230, titleFont(), TEXT);
		String[] captions = { "Input", "Cache read", "Cache write", "Generated", "Est. cost" };
		for (int i = 0; i < 5; i++) right(g, captions[i], x + w - (4 - i) * 98, y, 96, MUTED);
		y += 12;
		if (data.models().isEmpty()) y = empty(g, x, y, w, "No token counts reported in this period.");
		for (var model : data.models()) {
			divider(g, x, y, w);
			String[] id = model.name().split(":", 2);
			text(g, id[id.length - 1], x, y + 19, w - 500, buttonFont(), TEXT);
			text(g, id[0], x, y + 35, w - 500, smallFont(), MUTED);
			String[] values = { number(model.input()), number(model.cached()), number(model.written()),
					number(model.generated()), model.cost() == null ? "Unpriced" : money(model.cost()) };
			for (int i = 0; i < 5; i++)
				right(g, values[i], x + w - (4 - i) * 98, y + 24, 96, i == 3 ? INFO : TEXT);
			if (generated > 0) {
				g.setColor(INFO);
				g.fillRoundRect(x, y + 42, (int) Math.round(w * (double) model.generated() / generated), 2, 2, 2);
			}
			y += 49;
		}
		y = calls(g, x, y + 28, w, "MCP servers", data.servers(), false);
		y = calls(g, x, y + 28, w, "Agent tools (.neu)", data.tools(), true);
		text(g, "Costs use base token rates, excluding plan fees and surcharges. Unpriced models are excluded.",
				x, y + 20, w, smallFont(), MUTED);
		return y + 36;
	}

	private static int calls(Graphics2D g, int x, int y, int w, String title, List<Calls> rows, boolean tools) {
		text(g, title, x, y, 350, titleFont(), TEXT);
		right(g, "Avg. time", x + w - 252, y, 78, MUTED);
		right(g, "Calls", x + w - 170, y, 80, MUTED);
		right(g, "Errors", x + w - 95, y, 70, MUTED);
		right(g, "Success", x + w, y, 85, MUTED);
		y += 12;
		if (rows.isEmpty()) return empty(g, x, y, w, tools ? "Add a .neu file in Agent Tools to track calls here."
				: "No MCP servers configured.");
		for (var row : rows) {
			divider(g, x, y, w);
			text(g, row.source().name(), x, y + (tools ? 18 : 22), 350, bodyFont(), TEXT);
			if (row.source().isBuiltInServer()) pill(g, "Built-in", x + 148, y + 17, MUTED);
			if (tools) text(g, row.source().filename(), x, y + 35, 350, smallFont(), MUTED);
			double ms = row.count() == 0 ? 0 : (double) row.millis() / row.count();
			String time = row.count() == 0 ? "—" : ms >= 1000 ? String.format(Locale.US, "%.1fs", ms / 1000)
					: ms < 1 ? "<1ms" : Math.round(ms) + "ms";
			right(g, time, x + w - 252, y + 22, 78, MUTED);
			right(g, number(row.count()), x + w - 170, y + 22, 80, TEXT);
			right(g, number(row.errors()), x + w - 95, y + 22, 70, row.errors() == 0 ? MUTED : WARNING);
			right(g, row.count() == 0 ? "—" : percent(100.0 * (row.count() - row.errors()) / row.count()),
					x + w, y + 22, 85, TEXT);
			y += tools ? 44 : 34;
		}
		return y;
	}

	private int limits(Graphics2D g, int x, int y, int w) {
		long now = Instant.now().getEpochSecond();
		for (String provider : List.of("Codex", "Claude")) {
			boolean codex = provider.equals("Codex");
			Color color = codex ? CODEX : CLAUDE;
			text(g, provider, x, y + 16, 160, titleFont(), color);
			var windows = data.limits().stream().filter(l -> provider.equals(l.provider()) && profiles.containsKey(l.profile()))
					.filter(l -> codex || issues.get(l.profile()) != Issue.NO_PLAN)
					.sorted(Comparator.comparingInt(l -> switch (l.window()) {
					case "Session" -> 0;
					case "Weekly" -> 1;
					default -> 2;
					})).collect(Collectors.groupingBy(Limit::window, LinkedHashMap::new, Collectors.toList()));
			String problem = codex ? (issues.containsKey("Codex") ? issues.get("Codex").message : "") : claudeIssues();
			if (!problem.isEmpty() && !windows.isEmpty())
				text(g, problem, x + 110, y + 15, w - 110, smallFont(), WARNING);
			y += 29;
			if (windows.isEmpty()) {
				String hint = codex ? "Check your Codex login." : "Check Claude Code logins and update the CLI.";
				y = empty(g, x, y, w, refreshing != null ? "Checking account limits…"
						: (problem.isEmpty() ? "Limits unavailable" : problem) + ". " + hint);
			}
			for (var entry : windows.entrySet()) {
				var rows = entry.getValue();
				var avg = rows.stream().filter(l -> current(l, now) && l.remaining() != null)
						.mapToDouble(Limit::remaining).average();
				int height = 18 + 56 * ((rows.size() + 1) / 2);
				SettingsDisplay.card(g, new Rectangle(x, y, w, height));
				text(g, entry.getKey(), x + 14, y + 25, 154, buttonFont(), TEXT);
				String amount = avg.isPresent() ? percent(avg.getAsDouble()) : "—";
				text(g, amount, x + 14, y + 54, 93, headingFont().deriveFont(24f), TEXT);
				if (avg.isPresent()) text(g, rows.size() > 1 ? "avg left" : "left", x + 96, y + 53, 70, smallFont(), MUTED);
				int step = (w - 183) / Math.min(2, rows.size());
				for (int i = 0; i < rows.size(); i++) {
					var l = rows.get(i);
					String label = profiles.get(l.profile());
					boolean cached = issues.containsKey(codex ? "Codex" : l.profile());
					bar(g, x + 174 + i % 2 * step, y + 10 + i / 2 * 56, step - 6, l, label, color, now, cached);
				}
				y += height + 9;
			}
			y += 12;
		}
		text(g, "Ollama & local models", x, y + 16, w, titleFont(), TEXT);
		return empty(g, x, y + 29, w, "Local inference has no plan quota. Ollama does not report account limits here.");
	}

	private String claudeIssues() {
		var problems = new ArrayList<String>();
		for (var profile : profiles.entrySet()) {
			String id = profile.getKey();
			var issue = issues.get(id);
			if (issue == null) continue;
			// Users with named profiles may have no default login.
			if ("default".equals(id) && profiles.size() > 1 && issue == Issue.NO_PLAN) continue;
			problems.add(profile.getValue() + " · " + issue.message);
		}
		return String.join("   ", problems);
	}

	private static boolean current(Limit l, long now) {
		return l.reset() > 0 ? l.reset() > now : now - l.observed() < 86400;
	}

	private static void bar(Graphics2D g, int x, int y, int w, Limit l, String label, Color color, long now, boolean cached) {
		boolean active = current(l, now);
		g.setColor(SURFACE_BORDER);
		g.fillRoundRect(x, y, w, 31, 10, 10);
		if (active && l.remaining() != null) {
			g.setColor(withAlpha(color, .43f));
			g.fillRoundRect(x, y, (int) Math.round(w * l.remaining() / 100), 31, 10, 10);
		}
		String value = !active ? "Expired" : l.remaining() == null ? l.status() : percent(l.remaining());
		text(g, label, x + 9, y + 20, w - 112, buttonFont(), TEXT);
		right(g, value, x + w - 9, y + 20, 98, active ? TEXT : MUTED);
		String reset = !active ? "Awaiting update" : l.reset() <= 0 ? "No reset time" : "Resets in " + duration(l.reset() - now);
		String age = duration(now - l.observed()) + " ago";
		if (cached) age = "Cached " + age;
		int ageWidth = g.getFontMetrics(smallFont()).stringWidth(age);
		text(g, reset, x, y + 47, w - ageWidth - 6, smallFont(), MUTED);
		right(g, age, x + w, y + 47, ageWidth, cached ? WARNING : MUTED);
	}

	private static String duration(long seconds) {
		if (seconds < 60) return "<1m";
		if (seconds < 3600) return seconds / 60 + "m";
		if (seconds < 86400) return seconds / 3600 + "h " + seconds / 60 % 60 + "m";
		return seconds / 86400 + "d " + seconds / 3600 % 24 + "h";
	}

	private static int empty(Graphics2D g, int x, int y, int w, String message) {
		SettingsDisplay.card(g, new Rectangle(x, y, w, 44));
		text(g, message, x + 14, y + 27, w - 28, bodyFont(), MUTED);
		return y + 46;
	}

	private static void metric(Graphics2D g, int x, int y, int w, String label, String value, Color color) {
		SettingsDisplay.card(g, new Rectangle(x, y, w, 64));
		text(g, label, x + 12, y + 21, w - 24, smallFont(), MUTED);
		Font font = headingFont();
		if (g.getFontMetrics(font).stringWidth(value) > w - 24) font = titleFont();
		text(g, value, x + 12, y + 48, w - 24, font, color);
	}

	private static String number(long n) { return String.format(Locale.US, "%,d", n); }
	private static String percent(double n) {
		if (n > 0 && n < 1) return "<1%";
		if (n > 99 && n < 100) return ">99%";
		return Math.round(n) + "%";
	}
	private static String money(double n) {
		return n > 0 && n < .01 ? "<$0.01" : String.format(Locale.US, "$%,.2f", n);
	}

	private static void right(Graphics2D g, String s, int x, int y, int width, Color color) {
		var metrics = g.getFontMetrics(smallFont());
		String fitted = fit(metrics, s, width);
		text(g, fitted, x - metrics.stringWidth(fitted), y, width, smallFont(), color);
	}

	private static void text(Graphics2D g, String s, int x, int y, int width, Font font, Color color) {
		g.setFont(font);
		g.setColor(color);
		g.drawString(fit(g.getFontMetrics(), s, width), x, y);
	}
}
