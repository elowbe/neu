package com.neoloom.gui;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONParserConfiguration;

import com.jinteractive.math.Vector2D;
import com.loom.LoomSettings;
import com.loom.comfyui.LoomComfyUI;
import com.neoloom.gui.SettingsDisplay.PageInfo;
import com.neoloom.gui.SettingsDisplay.TextEditor;
import com.neoloom.mcp.BlenderBridge;
import com.neoloom.mcp.McpConnections;
import com.neoloom.mcp.McpServerConfig;
import com.neoloom.mcp.McpServerConfig.Blender;
import com.neoloom.mcp.McpServerConfig.ComfyUI;
import com.neoloom.mcp.McpServerConfig.Http;
import com.neoloom.mcp.McpServerConfig.Stdio;

/** Edit a draft of the AI agent's server list. Only an explicit test may open a connection here. */
final class McpServersPage implements SettingsDisplay.SettingsPage {
	private static final int ROW = 52;
	private static final JSONParserConfiguration STRICT = new JSONParserConfiguration().withStrictMode();
	private enum Kind {
		BLENDER, COMFYUI, HTTP, STDIO;

		boolean builtin() {
			return this == BLENDER || this == COMFYUI;
		}
	}

	private static final class Draft {
		final Kind kind;
		final TextEditor name = new TextEditor("", "Server name");
		final TextEditor url = new TextEditor("", "https://example.com/mcp");
		final TextEditor command = new TextEditor("", "Executable name or full path");
		final TextEditor cwd = new TextEditor("", "Optional");
		final TextEditor args = TextEditor.multiline("", "[\"--flag\", \"value with spaces\"]");
		final TextEditor headers = TextEditor.multiline("", "{\"Authorization\": \"Bearer ${TOKEN}\"}");
		final TextEditor env = TextEditor.multiline("", "{\"API_KEY\": \"${API_KEY}\"}");
		final TextEditor host = new TextEditor("", new BlenderBridge().host());
		final TextEditor port = new TextEditor("", String.valueOf(new BlenderBridge().port()));
		final Rectangle row = new Rectangle();
		boolean enabled = true;

		Draft(Kind kind) {
			this.kind = kind;
		}

		Draft(McpServerConfig config) {
			this(switch (config.connection()) {
			case Blender b -> Kind.BLENDER;
			case ComfyUI c -> Kind.COMFYUI;
			case Http h -> Kind.HTTP;
			case Stdio s -> Kind.STDIO;
			});
			name.setValue(config.name());
			enabled = config.enabled();
			switch (config.connection()) {
			case ComfyUI c -> {}
			case Blender b -> {
				host.setValue(b.host());
				port.setValue(b.port());
			}
			case Http h -> {
				url.setValue(h.url());
				if (!h.headers().isEmpty()) headers.setValue(new JSONObject(h.headers()).toString(2));
			}
			case Stdio s -> {
				command.setValue(s.command());
				cwd.setValue(s.cwd());
				if (!s.args().isEmpty()) args.setValue(new JSONArray(s.args()).toString());
				if (!s.env().isEmpty()) env.setValue(new JSONObject(s.env()).toString(2));
			}
			}
		}

		List<TextEditor> fields() {
			return switch (kind) {
			case COMFYUI -> List.of();
			case BLENDER -> List.of(host, port);
			case HTTP -> List.of(name, url, headers);
			case STDIO -> List.of(name, command, args, cwd, env);
			};
		}

		McpServerConfig config() {
			return new McpServerConfig(name.getValue(), enabled, switch (kind) {
			case COMFYUI -> new ComfyUI();
			case BLENDER -> new Blender(host.getValue(), port.getValue());
			case HTTP -> new Http(url.getValue(), values(headers));
			case STDIO -> new Stdio(command.getValue(), arguments(), cwd.getValue(), values(env));
			});
		}

		private List<String> arguments() {
			try {
				return args.getValue().isBlank() ? List.of()
						: McpServerConfig.arguments(new JSONArray(args.getValue(), STRICT));
			} catch (JSONException e) {
				throw new IllegalArgumentException("Enter arguments as a JSON array of strings.");
			}
		}

		private Map<String, String> values(TextEditor field) {
			try {
				return field.getValue().isBlank() ? Map.of()
						: McpServerConfig.values(new JSONObject(field.getValue(), STRICT));
			} catch (JSONException e) {
				throw new IllegalArgumentException("Enter " + (field == env ? "environment variables" : "headers")
						+ " as a JSON object of strings.");
			}
		}
	}

	private final List<Draft> entries = new ArrayList<>();
	private final Rectangle addHttp = new Rectangle(), addStdio = new Rectangle(), list = new Rectangle();
	private final Rectangle toggle = new Rectangle(), remove = new Rectangle(), test = new Rectangle();
	private Draft selected;
	private int scroll;
	private boolean confirmRemove, dirty;
	private String loadWarning;
	private record Status(String text, boolean error) {}
	private volatile Status status;
	private volatile Thread testing;

	McpServersPage(JSONObject settings) {
		var saved = settings.optJSONArray(McpServerConfig.SETTINGS_KEY);
		if (saved == null && settings.has(McpServerConfig.SETTINGS_KEY)) loadWarning = "Invalid MCP server list.";
		for (var config : McpServerConfig.fromJson(saved, warning -> loadWarning = warning)) {
			add(new Draft(config));
		}
		selected = entries.getFirst();
	}

	private void add(Draft entry) {
		entries.add(entry);
		for (var field : entry.fields()) field.onChange(this::changed);
	}

	private void changed() {
		dirty = true;
		cancelTest();
		confirmRemove = false;
	}

	@Override public PageInfo info() {
		return new PageInfo("ai.mcp-servers", "Artificial Intelligence", "MCP Servers", "MCP Servers",
				"Connect the AI agent to local commands and Streamable HTTP servers.");
	}

	@Override public void draw(SettingsDisplay ui, Graphics2D g, Rectangle area) {
		int x = area.x, y = area.y, right = x + area.width;
		g.setFont(NeuUI.headingFont().deriveFont(16f));
		g.setColor(NeuUI.TEXT);
		g.drawString(info().title(), x, y + 18);
		addStdio.setBounds(right - 216, y, 104, 34);
		addHttp.setBounds(right - 104, y, 104, 34);
		ui.drawButton(g, addStdio, "+ Stdio", false);
		ui.drawButton(g, addHttp, "+ HTTP", false);
		g.setFont(NeuUI.smallFont());
		g.setColor(NeuUI.MUTED);
		g.drawString("Saved changes apply from the next AI message.", x, y + 40);
		y += 58;
		list.setBounds(x, y, 184, area.height - 58);
		drawList(ui, g);
		Rectangle detail = new Rectangle(x + 196, y, area.width - 196, list.height);
		SettingsDisplay.card(g, detail);
		x = detail.x + 16;
		right -= 16;
		int width = right - x;
		boolean builtin = selected.kind.builtin();
		toggle.setBounds(x, y + 12, 102, 28);
		ui.registerButtonCursorBounds(toggle);
		NeuUI.checkbox(g, new Rectangle(x, y + 16, 20, 20), selected.enabled ? 1f : 0f, ui.hover("mcpOn", toggle));
		g.setFont(NeuUI.buttonFont());
		g.setColor(NeuUI.TEXT);
		g.drawString("Enabled", x + 28, y + 31);
		if (builtin) {
			NeuUI.pill(g, "Built-in", right, y + 26, NeuUI.accent());
		} else {
			remove.setBounds(right - 94, y + 10, 94, 32);
			ui.drawButton(g, remove, confirmRemove ? "Remove?" : "Remove",
					confirmRemove ? NeuUI.ButtonStyle.DANGER_FILLED : NeuUI.ButtonStyle.DANGER);
		}
		NeuUI.divider(g, x, y + 50, width);
		if (selected.kind == Kind.COMFYUI) {
			label(g, "ComfyUI", x, y + 80);
			help(g, "Build, run and add workflows as Auto ComfyUI nodes.", x, y + 103);
			label(g, "Server URL", x, y + 150);
			help(g, NeuUI.fit(g.getFontMetrics(NeuUI.smallFont()), LoomComfyUI.baseUrl(), width), x, y + 173);
			help(g, "Change this URL in Artificial Intelligence → ComfyUI.", x, y + 200);
		} else if (selected.kind == Kind.BLENDER) {
			label(g, "Blender", x, y + 80);
			help(g, "Open Blender 5.1 or later and start the Blender Lab MCP add-on.", x, y + 103);
			help(g, "Neu can inspect the scene, run Python, render views and export models.", x, y + 123);
			field(ui, g, "Host", selected.host, x, y + 158, width - 124, 34);
			field(ui, g, "Port", selected.port, right - 112, y + 158, 112, 34);
			help(g, "Leave blank to use BLENDER_MCP_HOST and BLENDER_MCP_PORT.", x, y + 237);
			help(g, "Renders and exports require Blender on this computer.", x, y + 257);
		} else {
			field(ui, g, "Server name", selected.name, x, y + 60, width, 34);
			if (selected.kind == Kind.HTTP) {
				field(ui, g, "Streamable HTTP URL", selected.url, x, y + 124, width, 34);
				field(ui, g, "Headers  ·  JSON object", selected.headers, x, y + 188, width, 112);
				help(g, "Use ${VARIABLE} for secrets. Literal values are saved in plain text.", x, y + 349);
			} else {
				field(ui, g, "Command", selected.command, x, y + 124, width, 34);
				field(ui, g, "Arguments  ·  JSON array", selected.args, x, y + 188, width, 62);
				int half = (width - 12) / 2;
				field(ui, g, "Working directory", selected.cwd, x, y + 280, half, 34);
				field(ui, g, "Environment  ·  JSON object", selected.env, x + half + 12, y + 280, half, 62);
				help(g, "Use ${VARIABLE} for secrets.", x, y + 359);
			}
		}
		int bottom = detail.y + detail.height;
		NeuUI.divider(g, x, bottom - 87, width);
		test.setBounds(x, bottom - 74, 142, 34);
		ui.drawButton(g, test, testing == null ? "Test connection" : "Cancel test", false);
		Status result = status;
		if (result != null) {
			g.setFont(NeuUI.smallFont());
			g.setColor(result.error ? NeuUI.DANGER : NeuUI.SUCCESS);
			g.drawString(NeuUI.fit(g.getFontMetrics(), result.text, width - 154), x + 154, bottom - 52);
		}
		help(g, loadWarning == null ? "Only trust servers whose tools the agent may run without asking." : loadWarning,
				x, bottom - 15);
	}

	private void drawList(SettingsDisplay ui, Graphics2D g) {
		SettingsDisplay.card(g, list);
		var clip = g.getClip();
		g.clip(list);
		scroll = Math.clamp(scroll, 0, Math.max(0, entries.size() * ROW + 10 - list.height));
		int y = list.y + 5 - scroll;
		for (Draft entry : entries) {
			entry.row.setBounds(list.x + 4, y, list.width - 10, ROW - 2);
			y += ROW;
			if (!entry.row.intersects(list)) continue;
			ui.registerButtonCursorBounds(entry.row.intersection(list));
			float hover = ui.hover(entry, entry.row);
			NeuUI.selection(g, entry.row, entry == selected ? 0.85f : hover * 0.35f, entry == selected);
			String name = switch (entry.kind) {
			case BLENDER -> "Blender";
			case COMFYUI -> "ComfyUI";
			default -> entry.name.getValue().strip();
			};
			int x = entry.row.x + 12;
			g.setFont(NeuUI.buttonFont());
			g.setColor(NeuUI.TEXT);
			g.drawString(NeuUI.fit(g.getFontMetrics(), name.isEmpty() ? "New server" : name, list.width - 34),
					x, entry.row.y + 20);
			String type = switch (entry.kind) { case BLENDER, COMFYUI -> "Built-in"; case HTTP -> "HTTP"; case STDIO -> "Stdio"; };
			help(g, type + (entry.enabled ? "  ·  Enabled" : "  ·  Off"), x, entry.row.y + 38);
		}
		g.setClip(clip);
		NeuUI.scrollThumb(g, list.x + list.width - 6, list.y, list.height, entries.size() * ROW + 10, scroll);
	}

	private static void label(Graphics2D g, String text, int x, int y) {
		g.setFont(NeuUI.buttonFont());
		g.setColor(NeuUI.TEXT);
		g.drawString(text, x, y);
	}

	private static void help(Graphics2D g, String text, int x, int y) {
		g.setFont(NeuUI.smallFont());
		g.setColor(NeuUI.MUTED);
		g.drawString(text, x, y);
	}

	private static void field(SettingsDisplay ui, Graphics2D g, String title, TextEditor field,
			int x, int y, int width, int height) {
		label(g, title, x, y + 14);
		Rectangle box = new Rectangle(x, y + 22, width, height);
		if (height > 34) ui.drawMultiline(g, field, box);
		else ui.drawTextInput(g, field, box, false);
	}

	@Override public void onScroll(SettingsDisplay ui, int amount, Rectangle area) {
		var point = ui.localMouse();
		if (list.contains(point)) scroll -= amount * 32;
		else for (TextEditor field : selected.fields()) if (field.bounds().contains(point)) field.scroll(amount);
	}

	@Override public void onMouseDown(SettingsDisplay ui, Vector2D local, Rectangle area) {
		int x = (int) local.x, y = (int) local.y;
		ui.clearEditorFocus();
		if (!selected.kind.builtin() && remove.contains(x, y)) {
			if (confirmRemove) {
				entries.remove(selected);
				select(entries.getFirst());
				dirty = true;
			} else confirmRemove = true;
			return;
		}
		confirmRemove = false;
		if (addHttp.contains(x, y) || addStdio.contains(x, y)) {
			Draft entry = new Draft(addHttp.contains(x, y) ? Kind.HTTP : Kind.STDIO);
			add(entry);
			select(entry);
			ui.focusEditor(entry.name);
			dirty = true;
		} else if (list.contains(x, y)) {
			for (Draft entry : entries) if (entry.row.contains(x, y)) select(entry);
		} else if (toggle.contains(x, y)) {
			selected.enabled = !selected.enabled;
			changed();
		} else if (test.contains(x, y)) {
			if (testing != null) cancelTest();
			else testConnection();
		} else {
			for (TextEditor field : selected.fields()) {
				if (field.bounds().contains(x, y)) ui.focusEditor(field, x, y);
			}
		}
	}

	private void select(Draft draft) {
		cancelTest();
		selected = draft;
		int top = entries.indexOf(draft) * ROW;
		scroll = Math.min(top, Math.max(scroll, top + ROW + 10 - list.height));
	}

	private void testConnection() {
		McpServerConfig config;
		try {
			config = selected.config();
		} catch (IllegalArgumentException error) {
			status = new Status(error.getMessage(), true);
			return;
		}
		testing = Thread.ofVirtual().unstarted(() -> {
			Status result;
			try (McpConnections servers = new McpConnections()) {
				result = new Status(servers.test(config), false);
			} catch (Exception error) {
				result = new Status(error.getMessage() == null ? "Connection failed" : error.getMessage(), true);
			}
			synchronized (this) {
				if (testing == Thread.currentThread()) {
					status = result;
					testing = null;
				}
			}
		});
		testing.start();
	}

	private synchronized void cancelTest() {
		if (testing != null) testing.interrupt();
		testing = null;
		status = null;
	}

	@Override public void onClose() {
		cancelTest();
	}

	@Override public String validate() {
		Set<String> names = new HashSet<>();
		for (Draft entry : entries) {
			try {
				if (!names.add(entry.config().name().toLowerCase(Locale.ROOT)))
					throw new IllegalArgumentException("MCP server names must be unique.");
			} catch (IllegalArgumentException error) {
				select(entry);
				status = new Status(error.getMessage(), true);
				return error.getMessage();
			}
		}
		return null;
	}

	@Override public void save() {
		if (!dirty) return;
		JSONArray configs = new JSONArray();
		for (var entry : entries) configs.put(entry.config().toJson());
		LoomSettings.edit(json -> json.put(McpServerConfig.SETTINGS_KEY, configs));
		dirty = false;
	}
}
