package com.loom.agent;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import javax.swing.ButtonGroup;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import com.jinteractive.gui.neo.HostDialogs;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Column;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Row;
import com.jinteractive.gui.callbacks.ChatlogCallback;
import com.jinteractive.gui.neo.ChatlogDisplay;
import com.jinteractive.gui.neo.chat.ChatIcons;
import com.jinteractive.gui.neo.chat.ChatSession;
import com.jinteractive.gui.neo.chat.ChatSubmission;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.gui.LoomUiTheme;

/**
 * A self-contained AI agent chat: sessions, attachments and media (via the embedded
 * {@link ChatlogDisplay}), plus a toolbar that picks each session's provider, model
 * and Claude account, and a panel listing the graph tools the agent can call.
 * <p>
 * The layout adapts to its size. Width and height may be fixed or left at 0 to fill
 * the surrounding container or window; the toolbar condenses on narrow sizes and
 * the tools panel docks beside the chat only when there is room for both.
 * <p>
 * A session's Claude account (CLAUDE_CONFIG_DIR) is bound the first time the session
 * talks to Claude and cannot change afterwards; choosing another account starts a
 * new chat with it.
 */
public class AgentChatDisplay extends Display {

	/** Events for the owning node. Called on UI or agent threads; keep them quick. */
	public interface Listener {
		default void onChatlogChanged(String sessionId, JSONArray chatlog) {
		}

		default void onSessionChanged(String sessionId, JSONArray chatlog) {
		}

		default void onReply(String sessionId, String reply) {
		}
	}

	private static final String META_KEY = "agent";
	private static final int MIN_WIDTH = 320;
	private static final int MIN_HEIGHT = 360;
	/** Width from which the tools panel docks beside the chat. */
	private static final int DOCK_WIDTH = 980;
	/** Below this width provider, model and account collapse into one menu. */
	private static final int COMPACT_WIDTH = 600;
	private static final long OLLAMA_MODELS_TTL_MS = 30_000;

	private static final int HIT_PROVIDER = 1;
	private static final int HIT_MODEL = 2;
	private static final int HIT_PROFILE = 3;
	private static final int HIT_COMBINED = 4;
	private static final int HIT_TOOLS = 5;
	private static final int HIT_EFFORT = 6;
	/** Pill icon slot holding a padlock: the session's Claude account is fixed. */
	private static final int ICON_LOCK = -2;

	private static final Color CLAUDE_COLOR = new Color(0xD97757);
	private static final Color OPENAI_COLOR = new Color(0x10A37F);
	private static final Color OLLAMA_COLOR = new Color(0xE6E6E6);
	private static final Color WARNING = new Color(0xFFB84D);

	private record Hit(int kind, float x, float y, float w, float h) {
		boolean contains(float px, float py) {
			return px >= x && py >= y && px <= x + w && py <= y + h;
		}
	}

	private static final class ToolStats {
		int calls;
		int running;
		long lastDurationMs = -1;
		boolean lastError;
	}

	private final ChatlogDisplay chat;
	private final ChatlogDisplay.ChatTheme theme = LoomUiTheme.chatTheme();
	private final Object lock = new Object();

	private Font baseFont;
	private Font smallFont;
	private Font boldFont;
	private float unit = 1f;

	private volatile int requestedWidth;
	private volatile int requestedHeight;
	private int width = 800;
	private int height = 640;
	private int toolbarH;
	private int panelW;
	private boolean compact;

	private volatile List<AgentTool> tools = List.of();
	private volatile Predicate<String> toolHandled = name -> true;
	private volatile AgentToolExecutor executor;
	private volatile String systemPrompt = "";
	private volatile Listener listener;

	private volatile AgentProviderType stickyProvider = AgentProviderType.OLLAMA;
	private final Map<AgentProviderType, String> stickyModels = new EnumMap<>(AgentProviderType.class);
	private volatile ClaudeProfile stickyProfile = ClaudeProfile.DEFAULT;
	private volatile List<ClaudeProfile> profiles = ClaudeProfile.saved();
	/** Thinking effort per provider for new sessions; absent means the backend's default. */
	private final Map<AgentProviderType, String> stickyEfforts = new EnumMap<>(AgentProviderType.class);
	private volatile int maxThinkingTokens;
	private volatile JSONObject ollamaOptions;

	private final Map<String, AgentTurn> turns = new ConcurrentHashMap<>();
	private final Map<String, String> statuses = new ConcurrentHashMap<>();
	private final Map<String, ToolStats> toolStats = new ConcurrentHashMap<>();

	private volatile List<String> ollamaModels = List.of();
	private volatile String ollamaError;
	private volatile long ollamaModelsAt;
	private volatile boolean ollamaLoading;

	private final List<Hit> hits = new ArrayList<>();
	private Hit hover;
	private boolean panelOpen = false;
	private float panelScroll;
	private float panelContentH;
	private float time;

	/** Snapshot of the active session's choices, refreshed each frame. */
	private String activeId;
	private AgentProviderType activeProvider = AgentProviderType.OLLAMA;
	private String activeModel = "";
	private ClaudeProfile activeProfile = ClaudeProfile.DEFAULT;
	private boolean activeLocked;
	private String activeEffort = "";

	public AgentChatDisplay(GraphicsPanel graphicsPanel, String label, Font font) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
		focusable = false;
		hoverable = true;
		movable = false;
		applyFont(font != null ? font : Fonts.FONT_SMALL);

		chat = new ChatlogDisplay(graphicsPanel, label, MIN_WIDTH, 4000, baseFont);
		chat.setTheme(theme);
		chat.movable = false;
		chat.visible = true;
		chat.hidden = false;
		chat.tether(this);
		chat.tetherOffset = new Vector2D(0, 0);
		chat.setSubmissionListener(this::onSubmit);
		chat.callback = new ChatlogCallback() {
			@Override
			public void onNewMessage(JSONObject message, JSONArray updatedChatlog) {
			}

			@Override
			public void onMessageDelete(int deletedIndex, JSONObject deletedMessage, JSONArray updatedChatlog) {
			}

			@Override
			public void onChatClear() {
			}

			@Override
			public void onMessageSelect(int[] selectedIndices) {
			}

			@Override
			public void onChatlogChange(JSONArray oldChatlog, JSONArray newChatlog) {
				Listener current = listener;
				if (current != null) {
					current.onChatlogChanged(chat.getActiveSessionId(), newChatlog);
				}
			}

			@Override
			public void onSessionChange(String sessionId, JSONArray chatlog) {
				Listener current = listener;
				if (current != null) {
					current.onSessionChanged(sessionId, chatlog);
				}
			}

			@Override
			public void onStopRequested(String sessionId) {
				AgentTurn turn = turns.get(sessionId);
				if (turn != null) {
					turn.cancel();
				}
			}
		};
		bounds.size.x = width;
		bounds.size.y = height;
	}

	// ------------------------------------------------------------------
	// Configuration
	// ------------------------------------------------------------------

	public ChatlogDisplay getChat() {
		return chat;
	}

	/** Width and height in pixels; 0 or less fills the container or window. */
	public void setRequestedSize(int width, int height) {
		this.requestedWidth = width;
		this.requestedHeight = height;
	}

	/** Tools offered to the model; {@code handled} tells whether the graph answers a tool. */
	public void setTools(List<AgentTool> tools, Predicate<String> handled) {
		this.tools = List.copyOf(tools);
		this.toolHandled = handled == null ? name -> true : handled;
	}

	public void setToolExecutor(AgentToolExecutor executor) {
		this.executor = executor;
	}

	public void setSystemPrompt(String systemPrompt) {
		this.systemPrompt = systemPrompt == null ? "" : systemPrompt;
	}

	public void setListener(Listener listener) {
		this.listener = listener;
	}

	/**
	 * Choices for sessions that have none yet. {@code claudeProfile} is a profile id,
	 * label or directory; blank keeps the app's selection.
	 */
	public void setDefaults(String provider, String model, String claudeProfile) {
		AgentProviderType type = AgentProviderType.parse(provider, AgentProviderType.OLLAMA);
		stickyProvider = type;
		if (model != null && !model.isBlank()) {
			synchronized (stickyModels) {
				stickyModels.put(type, model.trim());
			}
		}
		List<ClaudeProfile> known = new ArrayList<>(ClaudeProfile.saved());
		ClaudeProfile resolved = ClaudeProfile.resolve(claudeProfile, known);
		if (resolved == null) {
			resolved = ClaudeProfile.resolve(ClaudeProfile.selectedId(), known);
		}
		if (resolved != null) {
			addProfile(known, resolved);
		}
		profiles = known;
		stickyProfile = resolved == null ? ClaudeProfile.DEFAULT : resolved;
	}

	/**
	 * Thinking defaults. {@code effort} becomes the starting effort of new sessions for
	 * every provider that supports it; {@code maxThinkingTokens} (0 for none) and
	 * {@code ollamaOptions} apply to every turn.
	 */
	public void setThinkingDefaults(String effort, int maxThinkingTokens, JSONObject ollamaOptions) {
		synchronized (stickyEfforts) {
			stickyEfforts.clear();
			for (AgentProviderType type : AgentProviderType.values()) {
				String level = type.normalizeEffort(effort);
				if (level != null) {
					stickyEfforts.put(type, level);
				}
			}
		}
		this.maxThinkingTokens = Math.max(0, maxThinkingTokens);
		this.ollamaOptions = ollamaOptions == null || ollamaOptions.isEmpty() ? null : new JSONObject(ollamaOptions.toMap());
	}

	public void setHistoryFile(File file) {
		if (file != null) {
			chat.setPersistenceFile(file);
		}
	}

	public void setPlaceholder(String placeholder) {
		chat.setPlaceholder(placeholder);
	}

	/** Stops every running turn, e.g. when the graph stops. */
	public void cancelAll() {
		for (AgentTurn turn : turns.values()) {
			turn.cancel();
		}
	}

	@Override
	public void destroy() {
		cancelAll();
		super.destroy();
		chat.destroy();
	}

	@Override
	public boolean isDestroyed() {
		// Display's constructor registers this display before chat exists.
		return super.isDestroyed() || (chat != null && chat.isDestroyed());
	}

	// ------------------------------------------------------------------
	// Sessions
	// ------------------------------------------------------------------

	/** The session's agent settings, created from the current defaults on first use. */
	private JSONObject agentMeta(ChatSession session) {
		JSONObject metadata = session.getMetadata();
		boolean created = false;
		JSONObject agent;
		synchronized (metadata) {
			agent = metadata.optJSONObject(META_KEY);
			if (agent == null) {
				AgentProviderType provider = stickyProvider;
				agent = new JSONObject().put("provider", provider.id).put("model", stickyModel(provider))
						.put("effort", stickyEffort(provider)).put("profile", stickyProfile.toJson())
						.put("profileLocked", false);
				metadata.put(META_KEY, agent);
				created = true;
			}
		}
		if (created) {
			chat.sessionMetadataChanged();
		}
		return agent;
	}

	private String stickyModel(AgentProviderType provider) {
		synchronized (stickyModels) {
			String model = stickyModels.get(provider);
			return model != null ? model : provider.defaultModel();
		}
	}

	private String stickyEffort(AgentProviderType provider) {
		synchronized (stickyEfforts) {
			return stickyEfforts.getOrDefault(provider, "");
		}
	}

	private void updateMeta(String sessionId, java.util.function.Consumer<JSONObject> change) {
		ChatSession session = chat.getSession(sessionId);
		if (session == null) {
			return;
		}
		JSONObject agent = agentMeta(session);
		synchronized (session.getMetadata()) {
			change.accept(agent);
		}
		chat.sessionMetadataChanged();
	}

	private void refreshActiveSnapshot() {
		ChatSession session = chat.getActiveSession();
		JSONObject agent = agentMeta(session);
		synchronized (session.getMetadata()) {
			activeId = session.id;
			activeProvider = AgentProviderType.parse(agent.optString("provider"), stickyProvider);
			activeModel = agent.optString("model", "");
			activeProfile = ClaudeProfile.fromJson(agent.optJSONObject("profile"));
			activeLocked = agent.optBoolean("profileLocked", false);
			String effort = activeProvider.normalizeEffort(agent.optString("effort", ""));
			activeEffort = effort == null ? "" : effort;
		}
	}

	// ------------------------------------------------------------------
	// Running the agent
	// ------------------------------------------------------------------

	private void onSubmit(ChatSubmission submission) {
		Thread.ofVirtual().name("AgentChat-" + submission.sessionId).start(() -> runSubmission(submission));
	}

	private void runSubmission(ChatSubmission submission) {
		String sessionId = submission.sessionId;
		AgentTurn previous = turns.get(sessionId);
		if (previous != null) {
			// A stopped turn may still be unwinding; let it finish writing first.
			previous.cancel();
			previous.awaitDone(5000);
		}
		ChatSession session = chat.getSession(sessionId);
		if (session == null) {
			chat.completeSubmission(submission);
			return;
		}
		JSONObject agent = agentMeta(session);
		AgentProviderType provider;
		String model;
		String effort;
		String configDir = null;
		boolean bound = false;
		synchronized (session.getMetadata()) {
			provider = AgentProviderType.parse(agent.optString("provider"), stickyProvider);
			model = agent.optString("model", "");
			if (model.isBlank()) {
				model = provider.defaultModel();
			}
			effort = provider.normalizeEffort(agent.optString("effort", ""));
			if (provider == AgentProviderType.CLAUDE) {
				if (!agent.optBoolean("profileLocked", false)) {
					agent.put("profileLocked", true);
					bound = true;
				}
				configDir = ClaudeProfile.fromJson(agent.optJSONObject("profile")).configDir();
			}
		}
		if (bound) {
			chat.sessionMetadataChanged();
		}

		chat.beginSubmission(submission);
		JSONArray history = new JSONArray();
		chat.editSessionChatlog(sessionId, log -> {
			boolean present = false;
			for (int i = 0; i < log.length(); i++) {
				Object entry = log.opt(i);
				if (entry == submission.userMessage) {
					present = true;
					break;
				}
				history.put(entry);
			}
			if (!present) {
				log.put(submission.userMessage);
			}
		});

		AgentTurn turn = new AgentTurn(chat, sessionId, provider, model, executor, text -> setStatus(sessionId, text),
				new AgentTurn.ToolObserver() {
					@Override
					public void onToolStarted(String tool) {
						ToolStats stats = toolStats.computeIfAbsent(tool, ignored -> new ToolStats());
						synchronized (stats) {
							stats.running++;
						}
					}

					@Override
					public void onToolFinished(String tool, AgentToolResult result, long durationMs) {
						ToolStats stats = toolStats.computeIfAbsent(tool, ignored -> new ToolStats());
						synchronized (stats) {
							stats.running = Math.max(0, stats.running - 1);
							stats.calls++;
							stats.lastDurationMs = durationMs;
							stats.lastError = result.isError();
						}
					}
				});
		turns.put(sessionId, turn);
		try {
			AgentRequest request = new AgentRequest(model, composeSystemPrompt(), history, submission.userMessage,
					tools, configDir, effort, maxThinkingTokens, ollamaOptions);
			String reply = turn.execute(request);
			Listener current = listener;
			if (current != null && reply != null && !reply.isBlank()) {
				current.onReply(sessionId, reply);
			}
		} finally {
			turns.remove(sessionId, turn);
			statuses.remove(sessionId);
			chat.completeSubmission(submission);
		}
	}

	private String composeSystemPrompt() {
		String base = systemPrompt.isBlank() ? "You are a helpful assistant." : systemPrompt.trim();
		if (tools.isEmpty()) {
			return base;
		}
		return base + "\n\nUse the provided tools when they help. Images, video, audio, files and links that a tool "
				+ "returns are shown to the user in the chat automatically, so summarize results instead of "
				+ "repeating file paths. Attached files are listed with their paths, which you can pass to tools.";
	}

	private void setStatus(String sessionId, String text) {
		if (text == null) {
			statuses.remove(sessionId);
		} else {
			statuses.put(sessionId, text);
		}
	}

	// ------------------------------------------------------------------
	// Layout
	// ------------------------------------------------------------------

	private void applyFont(Font font) {
		baseFont = font;
		float size = font.getSize2D();
		unit = Math.max(0.75f, size / 14f);
		smallFont = font.deriveFont(Font.PLAIN, Math.max(10f, size * 0.9f));
		boldFont = font.deriveFont(Font.BOLD, size);
	}

	private int px(float value) {
		return Math.round(value * unit);
	}

	/** Space available inside the nearest sized container, else the visible window. */
	private float[] availableSize() {
		float zoom = getCamera() != null && getCamera().zoom > 0 ? getCamera().zoom : 1f;
		float w = graphicsPanel.getWidth() / zoom - px(48);
		float h = graphicsPanel.getHeight() / zoom - px(48);
		for (Display parent = getTether(); parent != null; parent = parent.getTether()) {
			if (parent instanceof Column column) {
				if (column.maximumWidth > 0) {
					w = Math.min(w, column.maximumWidth - px(40));
				}
				if (column.maximumHeight > 0) {
					h = Math.min(h, column.maximumHeight - px(40));
				}
				break;
			}
			if (parent instanceof Row row && row.maximumWidth > 0) {
				w = Math.min(w, row.maximumWidth - px(30));
			}
		}
		return new float[] { w, h };
	}

	private void layout() {
		float[] available = availableSize();
		int w = requestedWidth > 0 ? requestedWidth : Math.round(available[0]);
		int h = requestedHeight > 0 ? requestedHeight : Math.round(available[1]);
		width = Math.max(MIN_WIDTH, w);
		height = Math.max(MIN_HEIGHT, h);
		bounds.size.x = width;
		bounds.size.y = height;

		toolbarH = px(height < 460 ? 40 : 46);
		compact = width < px(COMPACT_WIDTH);
		boolean dock = panelOpen && !tools.isEmpty() && width >= px(DOCK_WIDTH);
		panelW = dock ? Math.max(px(260), Math.min(px(360), Math.round(width * 0.27f))) : 0;
		int gap = dock ? px(10) : 0;
		chat.setFixedSize(width - panelW - gap, height - toolbarH);
		chat.tetherOffset.x = 0;
		chat.tetherOffset.y = toolbarH;
	}

	// ------------------------------------------------------------------
	// Frame
	// ------------------------------------------------------------------

	@Override
	public void think(Float delta) {
		if (chat == null || isDestroyed()) {
			return;
		}
		time += delta == null ? 0f : Math.min(delta, 0.25f);
		refreshActiveSnapshot();
		synchronized (lock) {
			layout();
			Hit next = null;
			if (isHovered() && getCamera() != null) {
				Vector2D mouse = getCamera().getWorldMouse();
				float mx = mouse.x - bounds.position.x;
				float my = mouse.y - bounds.position.y;
				for (Hit hit : hits) {
					if (hit.contains(mx, my)) {
						next = hit;
					}
				}
			}
			hover = next;
			hoverCursor = next != null ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : null;
		}
		chat.sleeping = sleeping;
		graphicsPanel.putAbove(chat, this);
	}

	@Override
	public void draw(Graphics2D target) {
		if (chat == null) {
			return;
		}
		Graphics2D g = (Graphics2D) target.create();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
			synchronized (lock) {
				hits.clear();
				drawToolbar(g);
				if (panelW > 0) {
					drawToolsPanel(g, width - panelW, toolbarH, panelW, height - toolbarH);
				}
			}
		} finally {
			g.dispose();
		}
	}

	private void drawToolbar(Graphics2D g) {
		int radius = px(14);
		int barH = toolbarH - px(6);
		g.setColor(theme.panelBackground);
		g.fill(new RoundRectangle2D.Float(0, 0, width, barH, radius, radius));
		g.setColor(theme.panelBorder);
		g.setStroke(new BasicStroke(1f));
		g.draw(new RoundRectangle2D.Float(0.5f, 0.5f, width - 1, barH - 1, radius, radius));

		int pillH = barH - px(12);
		float y = (barH - pillH) / 2f;
		float x = px(10);
		float right = width - px(10);

		// Tools button on the right.
		if (!tools.isEmpty()) {
			String label = compact ? String.valueOf(tools.size()) : "Tools " + tools.size();
			float w = pillWidth(g, label, true, false);
			right -= w;
			boolean active = panelOpen && width >= px(DOCK_WIDTH);
			drawPill(g, new Hit(HIT_TOOLS, right, y, w, pillH), label, null, ChatIcons.TOOL, active, false);
			right -= px(8);
		}

		AgentProviderType provider = activeProvider;
		String model = activeModel.isBlank() ? defaultModelLabel(provider) : activeModel;
		if (compact) {
			String label = provider.label + " · " + model + (activeEffort.isEmpty() ? "" : " · " + effortLabel(activeEffort));
			float max = Math.max(px(80), right - x - px(30));
			float w = Math.min(max, pillWidth(g, label, false, true));
			drawPill(g, new Hit(HIT_COMBINED, x, y, w, pillH), label, colorOf(provider), -1, false, true);
			x += w + px(8);
		} else {
			float w = pillWidth(g, provider.label, false, true);
			drawPill(g, new Hit(HIT_PROVIDER, x, y, w, pillH), provider.label, colorOf(provider), -1, false, true);
			x += w + px(6);
			float maxModel = Math.max(px(90), Math.min(px(240), right - x - px(250)));
			w = Math.min(maxModel, pillWidth(g, model, false, true));
			drawPill(g, new Hit(HIT_MODEL, x, y, w, pillH), model, null, ChatIcons.SPARK, false, true);
			x += w + px(6);
			String effort = effortLabel(activeEffort);
			w = pillWidth(g, effort, true, true);
			drawPill(g, new Hit(HIT_EFFORT, x, y, w, pillH), effort, null, ChatIcons.THINK, false, true);
			x += w + px(6);
			if (provider == AgentProviderType.CLAUDE) {
				String label = activeProfile.label();
				float maxProfile = Math.max(px(90), Math.min(px(200), right - x - px(80)));
				w = Math.min(maxProfile, pillWidth(g, label, true, true));
				drawPill(g, new Hit(HIT_PROFILE, x, y, w, pillH), label, null, activeLocked ? ICON_LOCK : ChatIcons.CHAT,
						false, true);
				x += w + px(6);
			}
		}

		// Status of the active session fills the space between.
		String status = activeId == null ? null : statuses.get(activeId);
		if (status != null && right - x > px(60)) {
			FontMetrics fm = g.getFontMetrics(smallFont);
			float cx = x + px(12);
			ChatIcons.spinner(g, cx, barH / 2f, px(5), time, theme.accent);
			g.setFont(smallFont);
			g.setColor(theme.muted);
			String text = ellipsize(fm, status, right - cx - px(14));
			g.drawString(text, cx + px(10), barH / 2f + (fm.getAscent() - fm.getDescent()) / 2f);
		}
	}

	private static String effortLabel(String effort) {
		if (effort == null || effort.isBlank()) {
			return "Auto";
		}
		return effort.equals("xhigh") ? "Extra high" : Character.toUpperCase(effort.charAt(0)) + effort.substring(1);
	}

	private String defaultModelLabel(AgentProviderType provider) {
		String model = provider.defaultModel();
		return model.isBlank() ? (ollamaModels.isEmpty() ? "auto" : ollamaModels.get(0)) : model;
	}

	private float pillWidth(Graphics2D g, String label, boolean icon, boolean chevron) {
		FontMetrics fm = g.getFontMetrics(smallFont);
		return px(12) + (icon ? px(18) : px(14)) + fm.stringWidth(label) + (chevron ? px(18) : 0) + px(10);
	}

	private void drawPill(Graphics2D g, Hit hit, String label, Color dot, int icon, boolean selected,
			boolean chevron) {
		hits.add(hit);
		boolean hovered = hover != null && hover.kind() == hit.kind();
		float r = hit.h();
		g.setColor(selected ? withAlpha(theme.accent, 46) : hovered ? theme.buttonHover : theme.chipBackground);
		g.fill(new RoundRectangle2D.Float(hit.x(), hit.y(), hit.w(), hit.h(), r, r));
		g.setColor(selected ? withAlpha(theme.accent, 140) : theme.chipBorder);
		g.draw(new RoundRectangle2D.Float(hit.x() + 0.5f, hit.y() + 0.5f, hit.w() - 1, hit.h() - 1, r, r));
		float cx = hit.x() + px(12);
		float cy = hit.y() + hit.h() / 2f;
		if (dot != null) {
			float d = px(8);
			g.setColor(dot);
			g.fill(new java.awt.geom.Ellipse2D.Float(cx - d / 2f + px(2), cy - d / 2f, d, d));
			cx += px(14);
		} else if (icon == ICON_LOCK) {
			drawLock(g, cx - px(1), cy - px(6), px(11), hovered ? theme.iconHover : theme.icon);
			cx += px(16);
		} else if (icon >= 0) {
			ChatIcons.draw(g, icon, cx - px(2), cy - px(7), px(14), hovered || selected ? theme.iconHover : theme.icon);
			cx += px(16);
		}
		FontMetrics fm = g.getFontMetrics(smallFont);
		float textMax = hit.x() + hit.w() - cx - (chevron ? px(22) : px(10));
		g.setFont(smallFont);
		g.setColor(hovered || selected ? theme.tabActiveText : theme.tabText);
		g.drawString(ellipsize(fm, label, textMax), cx, cy + (fm.getAscent() - fm.getDescent()) / 2f);
		if (chevron) {
			ChatIcons.draw(g, ChatIcons.CHEVRON_DOWN, hit.x() + hit.w() - px(20), cy - px(6), px(12), theme.icon);
		}
	}

	private void drawLock(Graphics2D g, float x, float y, float size, Color color) {
		g.setColor(color);
		g.setStroke(new BasicStroke(Math.max(1.2f, size * 0.13f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		float bodyY = y + size * 0.45f;
		g.draw(new java.awt.geom.Arc2D.Float(x + size * 0.2f, y, size * 0.6f, size * 0.7f, 0, 180,
				java.awt.geom.Arc2D.OPEN));
		g.drawLine(Math.round(x + size * 0.2f), Math.round(y + size * 0.35f), Math.round(x + size * 0.2f),
				Math.round(bodyY));
		g.drawLine(Math.round(x + size * 0.8f), Math.round(y + size * 0.35f), Math.round(x + size * 0.8f),
				Math.round(bodyY));
		g.fill(new RoundRectangle2D.Float(x, bodyY, size, size * 0.6f, size * 0.2f, size * 0.2f));
	}

	private void drawToolsPanel(Graphics2D g, int x, int y, int w, int h) {
		int radius = px(14);
		g.setColor(theme.panelBackground);
		g.fill(new RoundRectangle2D.Float(x, y, w, h, radius, radius));
		g.setColor(theme.panelBorder);
		g.draw(new RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1, h - 1, radius, radius));

		Graphics2D clip = (Graphics2D) g.create();
		try {
			clip.clip(new RoundRectangle2D.Float(x, y, w, h, radius, radius));
			int pad = px(14);
			float cy = y + pad;
			FontMetrics bold = clip.getFontMetrics(boldFont);
			FontMetrics small = clip.getFontMetrics(smallFont);
			clip.setFont(boldFont);
			clip.setColor(theme.tabActiveText);
			ChatIcons.draw(clip, ChatIcons.TOOL, x + pad, cy, px(16), theme.accent);
			clip.drawString("Tools", x + pad + px(22), cy + bold.getAscent() - px(2));
			clip.setFont(smallFont);
			clip.setColor(theme.dim);
			String count = tools.size() + (tools.size() == 1 ? " tool" : " tools");
			clip.drawString(count, x + w - pad - small.stringWidth(count), cy + bold.getAscent() - px(2));
			cy += bold.getHeight() + px(12);
			float listTop = cy;

			float viewH = y + h - listTop - pad;
			panelScroll = Math.max(0, Math.min(panelScroll, Math.max(0, panelContentH - viewH)));
			clip.clipRect(x, Math.round(listTop), w, Math.round(viewH + pad));
			float rowY = listTop - panelScroll;
			int textW = w - pad * 2 - px(20);
			for (AgentTool tool : tools) {
				float rowStart = rowY;
				List<String> description = wrap(small, tool.description(), textW, 3);
				ToolStats stats = toolStats.get(tool.name());
				int calls;
				int running;
				long last;
				boolean lastError;
				if (stats == null) {
					calls = running = 0;
					last = -1;
					lastError = false;
				} else {
					synchronized (stats) {
						calls = stats.calls;
						running = stats.running;
						last = stats.lastDurationMs;
						lastError = stats.lastError;
					}
				}
				boolean handled = toolHandled.test(tool.name());
				float rowH = px(12) + bold.getHeight() + description.size() * small.getHeight() + px(6)
						+ small.getHeight() + px(10);
				clip.setColor(running > 0 ? withAlpha(theme.accent, 26) : theme.chipBackground);
				clip.fill(new RoundRectangle2D.Float(x + pad, rowY, w - pad * 2, rowH, px(10), px(10)));
				clip.setColor(running > 0 ? withAlpha(theme.accent, 120) : theme.chipBorder);
				clip.draw(new RoundRectangle2D.Float(x + pad + 0.5f, rowY + 0.5f, w - pad * 2 - 1, rowH - 1, px(10),
						px(10)));
				float tx = x + pad + px(10);
				float ty = rowY + px(10) + bold.getAscent();
				clip.setFont(boldFont);
				clip.setColor(theme.tabActiveText);
				clip.drawString(ellipsize(bold, tool.name(), textW - px(16)), tx, ty);
				if (running > 0) {
					ChatIcons.spinner(clip, x + w - pad - px(16), ty - bold.getAscent() / 2f + px(1), px(5), time,
							theme.accent);
				}
				clip.setFont(smallFont);
				clip.setColor(theme.muted);
				ty += bold.getDescent() + px(2);
				for (String line : description) {
					ty += small.getHeight();
					clip.drawString(line, tx, ty - small.getDescent());
				}
				ty += px(6) + small.getHeight();
				String footer;
				if (!handled) {
					clip.setColor(WARNING);
					footer = "No AgentToolResponse node for this tool";
				} else if (running > 0) {
					clip.setColor(theme.accent);
					footer = running == 1 ? "Running…" : running + " calls running…";
				} else if (calls == 0) {
					clip.setColor(theme.dim);
					footer = "Not used yet";
				} else {
					clip.setColor(lastError ? theme.error : theme.dim);
					footer = "Used " + calls + "×" + (last >= 0 ? " · last " + formatDuration(last) : "")
							+ (lastError ? " · failed" : "");
				}
				clip.drawString(ellipsize(small, footer, textW), tx, ty - small.getDescent());
				rowY = rowStart + rowH + px(8);
			}
			panelContentH = rowY + panelScroll - listTop;
		} finally {
			clip.dispose();
		}
	}

	private static String formatDuration(long ms) {
		return ms < 1000 ? ms + " ms" : String.format(java.util.Locale.ROOT, "%.1f s", ms / 1000.0);
	}

	private static Color colorOf(AgentProviderType provider) {
		return switch (provider) {
		case CLAUDE -> CLAUDE_COLOR;
		case OPENAI -> OPENAI_COLOR;
		case OPENROUTER -> new Color(0x99A9FF);
		case OLLAMA -> OLLAMA_COLOR;
		};
	}

	private static Color withAlpha(Color color, int alpha) {
		return new Color(color.getRed(), color.getGreen(), color.getBlue(), alpha);
	}

	private static String ellipsize(FontMetrics fm, String text, float max) {
		if (text == null) {
			return "";
		}
		if (fm.stringWidth(text) <= max) {
			return text;
		}
		String ellipsis = "…";
		int end = text.length();
		while (end > 0 && fm.stringWidth(text.substring(0, end)) + fm.stringWidth(ellipsis) > max) {
			end--;
		}
		return end <= 0 ? ellipsis : text.substring(0, end).stripTrailing() + ellipsis;
	}

	private static List<String> wrap(FontMetrics fm, String text, int width, int maxLines) {
		List<String> lines = new ArrayList<>();
		if (text == null || text.isBlank()) {
			return lines;
		}
		StringBuilder line = new StringBuilder();
		for (String word : text.trim().split("\\s+")) {
			String candidate = line.length() == 0 ? word : line + " " + word;
			if (fm.stringWidth(candidate) <= width || line.length() == 0) {
				line.setLength(0);
				line.append(candidate);
				continue;
			}
			lines.add(line.toString());
			line.setLength(0);
			line.append(word);
			if (lines.size() == maxLines) {
				break;
			}
		}
		if (lines.size() < maxLines && line.length() > 0) {
			lines.add(line.toString());
		} else if (lines.size() == maxLines) {
			String last = lines.get(maxLines - 1);
			lines.set(maxLines - 1, ellipsize(fm, last + " …", width));
		}
		for (int i = 0; i < lines.size(); i++) {
			lines.set(i, ellipsize(fm, lines.get(i), width));
		}
		return lines;
	}

	// ------------------------------------------------------------------
	// Input
	// ------------------------------------------------------------------

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		Hit hit;
		synchronized (lock) {
			hit = null;
			float mx = mouse.x - bounds.position.x;
			float my = mouse.y - bounds.position.y;
			for (Hit candidate : hits) {
				if (candidate.contains(mx, my)) {
					hit = candidate;
				}
			}
		}
		if (hit == null) {
			return;
		}
		Vector2D screen = getCamera().getScreenMouse();
		int sx = Math.round(screen.x);
		int sy = Math.round(screen.y);
		String sessionId = activeId;
		switch (hit.kind()) {
		case HIT_PROVIDER -> show(providerMenu(sessionId), sx, sy);
		case HIT_MODEL -> showModelMenu(sessionId, sx, sy);
		case HIT_EFFORT -> show(effortMenu(sessionId), sx, sy);
		case HIT_PROFILE -> show(profileMenu(sessionId), sx, sy);
		case HIT_COMBINED -> show(combinedMenu(sessionId), sx, sy);
		case HIT_TOOLS -> {
			if (width >= px(DOCK_WIDTH)) {
				synchronized (lock) {
					panelOpen = !panelOpen;
				}
			} else {
				show(toolsMenu(), sx, sy);
			}
		}
		default -> {
		}
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		synchronized (lock) {
			float mx = mouse.x - bounds.position.x;
			if (panelW > 0 && mx >= width - panelW) {
				panelScroll += amount * px(36);
			}
		}
	}

	@Override
	public void onFocus() {
	}

	private void show(JPopupMenu menu, int x, int y) {
		SwingUtilities.invokeLater(() -> menu.show(graphicsPanel, x, y));
	}

	// ------------------------------------------------------------------
	// Menus
	// ------------------------------------------------------------------

	private JPopupMenu providerMenu(String sessionId) {
		JPopupMenu menu = new JPopupMenu();
		fillProviderItems(menu, sessionId);
		return menu;
	}

	private void fillProviderItems(java.awt.Container menu, String sessionId) {
		ButtonGroup group = new ButtonGroup();
		for (AgentProviderType type : AgentProviderType.values()) {
			String hint = switch (type) {
			case OLLAMA -> " — local models";
			case CLAUDE -> " — Claude Code login";
			case OPENAI -> " — Codex login";
			case OPENROUTER -> " — OPENROUTER_API_KEY";
			};
			JCheckBoxMenuItem item = new JCheckBoxMenuItem(type.label + hint, type == activeProvider);
			group.add(item);
			item.addActionListener(event -> chooseProvider(sessionId, type));
			menu.add(item);
		}
	}

	private void chooseProvider(String sessionId, AgentProviderType type) {
		stickyProvider = type;
		String model = stickyModel(type);
		String effort = stickyEffort(type);
		updateMeta(sessionId, agent -> agent.put("provider", type.id).put("model", model).put("effort", effort));
		if (type == AgentProviderType.OLLAMA) {
			loadOllamaModels(false);
		}
	}

	private void chooseModel(String sessionId, AgentProviderType type, String model) {
		synchronized (stickyModels) {
			stickyModels.put(type, model);
		}
		updateMeta(sessionId, agent -> agent.put("model", model));
	}

	private JPopupMenu effortMenu(String sessionId) {
		JPopupMenu menu = new JPopupMenu();
		fillEffortItems(menu, sessionId);
		return menu;
	}

	private void fillEffortItems(java.awt.Container menu, String sessionId) {
		AgentProviderType type = activeProvider;
		JMenuItem header = new JMenuItem("Thinking effort" + (maxThinkingTokens > 0 && type != AgentProviderType.OPENAI
				? " (max " + maxThinkingTokens + " tokens)" : ""));
		header.setEnabled(false);
		menu.add(header);
		addSeparator(menu);
		ButtonGroup group = new ButtonGroup();
		List<String> levels = new ArrayList<>();
		levels.add("");
		levels.addAll(type.effortLevels());
		for (String level : levels) {
			String label = level.isEmpty() ? "Auto (model default)" : effortLabel(level);
			JCheckBoxMenuItem item = new JCheckBoxMenuItem(label, level.equals(activeEffort));
			group.add(item);
			item.addActionListener(event -> chooseEffort(sessionId, type, level));
			menu.add(item);
		}
	}

	private void chooseEffort(String sessionId, AgentProviderType type, String effort) {
		synchronized (stickyEfforts) {
			if (effort.isEmpty()) {
				stickyEfforts.remove(type);
			} else {
				stickyEfforts.put(type, effort);
			}
		}
		updateMeta(sessionId, agent -> agent.put("effort", effort));
	}

	private void showModelMenu(String sessionId, int x, int y) {
		JPopupMenu menu = new JPopupMenu();
		fillModelItems(menu, sessionId);
		show(menu, x, y);
	}

	private void fillModelItems(java.awt.Container menu, String sessionId) {
		AgentProviderType type = activeProvider;
		List<String> models = type == AgentProviderType.OLLAMA ? ollamaModels : type.suggestedModels();
		if (type == AgentProviderType.OLLAMA) {
			loadOllamaModels(false);
			if (models.isEmpty()) {
				JMenuItem info = new JMenuItem(ollamaLoading ? "Loading models…"
						: ollamaError != null ? "Ollama unavailable: " + ollamaError : "No models installed");
				info.setEnabled(false);
				menu.add(info);
			}
		}
		ButtonGroup group = new ButtonGroup();
		String current = activeModel.isBlank() ? type.defaultModel() : activeModel;
		for (String model : models) {
			JCheckBoxMenuItem item = new JCheckBoxMenuItem(model, model.equals(current));
			group.add(item);
			item.addActionListener(event -> chooseModel(sessionId, type, model));
			menu.add(item);
		}
		if (current != null && !current.isBlank() && !models.contains(current)) {
			JCheckBoxMenuItem item = new JCheckBoxMenuItem(current, true);
			item.setEnabled(false);
			menu.add(item);
		}
		addSeparator(menu);
		JMenuItem custom = new JMenuItem("Other model…");
		custom.addActionListener(event -> {
			HostDialogs.input("Model", type.label + " model name", current, value -> {
				if (value != null && !value.isBlank())
					chooseModel(sessionId, type, value.trim());
			});
		});
		menu.add(custom);
		if (type == AgentProviderType.OLLAMA) {
			JMenuItem refresh = new JMenuItem("Refresh model list");
			refresh.addActionListener(event -> loadOllamaModels(true));
			menu.add(refresh);
		}
	}

	private JPopupMenu profileMenu(String sessionId) {
		JPopupMenu menu = new JPopupMenu();
		fillProfileItems(menu, sessionId);
		return menu;
	}

	private void fillProfileItems(java.awt.Container menu, String sessionId) {
		List<ClaudeProfile> known = new ArrayList<>(ClaudeProfile.saved());
		for (ClaudeProfile profile : profiles) {
			addProfile(known, profile);
		}
		addProfile(known, activeProfile);
		profiles = known;
		boolean locked = activeLocked;
		JMenuItem header = new JMenuItem(locked ? "This chat is locked to " + activeProfile.label()
				: "Claude account for this chat");
		header.setEnabled(false);
		menu.add(header);
		addSeparator(menu);
		ButtonGroup group = new ButtonGroup();
		for (ClaudeProfile profile : known) {
			String label = profile.label() + (profile.isDefault() ? "" : "  (" + profile.path() + ")");
			boolean selected = profile.id().equals(activeProfile.id());
			if (locked && !selected) {
				JMenuItem item = new JMenuItem("New chat with " + label);
				item.addActionListener(event -> newChatWithProfile(profile));
				menu.add(item);
			} else {
				JCheckBoxMenuItem item = new JCheckBoxMenuItem(label, selected);
				item.setEnabled(!locked);
				group.add(item);
				item.addActionListener(event -> chooseProfile(sessionId, profile));
				menu.add(item);
			}
		}
		addSeparator(menu);
		JMenuItem custom = new JMenuItem(locked ? "New chat with another config directory…" : "Other config directory…");
		custom.addActionListener(event -> {
			HostDialogs.input("Claude account", "CLAUDE_CONFIG_DIR to use (run `CLAUDE_CONFIG_DIR=<dir> claude` once to log in)",
					"", value -> {
						if (value == null || value.isBlank()) return;
						ClaudeProfile profile = ClaudeProfile.resolve(value, profiles);
						if (locked) newChatWithProfile(profile);
						else chooseProfile(sessionId, profile);
					});
		});
		menu.add(custom);
	}

	private static void addProfile(List<ClaudeProfile> profiles, ClaudeProfile profile) {
		for (ClaudeProfile known : profiles) {
			if (known.id().equals(profile.id())) {
				return;
			}
		}
		profiles.add(profile);
	}

	private void chooseProfile(String sessionId, ClaudeProfile profile) {
		ChatSession session = chat.getSession(sessionId);
		if (session == null) {
			return;
		}
		JSONObject agent = agentMeta(session);
		boolean changed;
		synchronized (session.getMetadata()) {
			// Enforced here as well as in the menu: a bound session never changes account.
			changed = !agent.optBoolean("profileLocked", false);
			if (changed) {
				agent.put("profile", profile.toJson());
			}
		}
		if (changed) {
			stickyProfile = profile;
			chat.sessionMetadataChanged();
		}
	}

	private void newChatWithProfile(ClaudeProfile profile) {
		stickyProfile = profile;
		stickyProvider = AgentProviderType.CLAUDE;
		String sessionId = chat.createSession(null);
		updateMeta(sessionId, agent -> agent.put("provider", AgentProviderType.CLAUDE.id)
				.put("model", stickyModel(AgentProviderType.CLAUDE)).put("profile", profile.toJson())
				.put("profileLocked", false));
	}

	private JPopupMenu combinedMenu(String sessionId) {
		JPopupMenu menu = new JPopupMenu();
		JMenu provider = new JMenu("Provider: " + activeProvider.label);
		fillProviderItems(provider, sessionId);
		menu.add(provider);
		JMenu model = new JMenu("Model: " + (activeModel.isBlank() ? defaultModelLabel(activeProvider) : activeModel));
		fillModelItems(model, sessionId);
		menu.add(model);
		JMenu effort = new JMenu("Thinking: " + effortLabel(activeEffort));
		fillEffortItems(effort, sessionId);
		menu.add(effort);
		if (activeProvider == AgentProviderType.CLAUDE) {
			JMenu profile = new JMenu("Claude account: " + activeProfile.label() + (activeLocked ? " (locked)" : ""));
			fillProfileItems(profile, sessionId);
			menu.add(profile);
		}
		if (!tools.isEmpty()) {
			menu.addSeparator();
			JMenu toolItems = new JMenu("Tools (" + tools.size() + ")");
			fillToolItems(toolItems);
			menu.add(toolItems);
		}
		return menu;
	}

	private JPopupMenu toolsMenu() {
		JPopupMenu menu = new JPopupMenu();
		fillToolItems(menu);
		return menu;
	}

	private void fillToolItems(java.awt.Container menu) {
		for (AgentTool tool : tools) {
			String description = tool.description().length() > 90 ? tool.description().substring(0, 89) + "…"
					: tool.description();
			String warning = toolHandled.test(tool.name()) ? "" : "  ⚠ no AgentToolResponse";
			JMenuItem item = new JMenuItem("<html><b>" + escape(tool.name()) + "</b>" + escape(warning)
					+ (description.isEmpty() ? "" : "<br><span style='color:gray'>" + escape(description) + "</span>")
					+ "</html>");
			item.setEnabled(false);
			menu.add(item);
		}
	}

	private static void addSeparator(java.awt.Container menu) {
		if (menu instanceof JPopupMenu popup) {
			popup.addSeparator();
		} else if (menu instanceof JMenu submenu) {
			submenu.addSeparator();
		}
	}

	private static String escape(String text) {
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	private void loadOllamaModels(boolean force) {
		if (ollamaLoading || (!force && System.currentTimeMillis() - ollamaModelsAt < OLLAMA_MODELS_TTL_MS)) {
			return;
		}
		ollamaLoading = true;
		Thread.ofVirtual().name("AgentChat-ollama-models").start(() -> {
			try {
				ollamaModels = List.copyOf(OllamaAgentProvider.listModels());
				ollamaError = null;
			} catch (Exception e) {
				ollamaError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
			} finally {
				ollamaModelsAt = System.currentTimeMillis();
				ollamaLoading = false;
			}
		});
	}

	/** Starts loading the Ollama model list when that provider is in use. */
	public void prefetchModels() {
		if (stickyProvider == AgentProviderType.OLLAMA) {
			loadOllamaModels(false);
		}
	}
}
