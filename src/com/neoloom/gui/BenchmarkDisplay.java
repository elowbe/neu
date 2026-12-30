package com.neoloom.gui;

import static com.neoloom.gui.AIChatDisplay.modelDisplayName;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import javax.swing.Icon;
import javax.swing.SwingUtilities;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.math.Vector2D;
import com.neoloom.benchmark.BenchmarkConfig;
import com.neoloom.benchmark.BenchmarkPrompts;
import com.neoloom.benchmark.BenchmarkResultsStore;
import com.neoloom.benchmark.BenchmarkRunner;
import com.neoloom.benchmark.BenchmarkScorer;
import com.neoloom.benchmark.BenchmarkSuite;
import com.neoloom.main.Neu;
import com.neoloom.mcp.LocalMcpAgent;
import com.neoloom.mcp.McpAgent;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * Developer-only benchmark utility, drawn inside Neu's window with {@link NeuUI}
 * like the Build and Settings windows. It configures runs and a queue of runs,
 * drives {@link BenchmarkRunner} (Neu's MCP agent against the bundled prompts),
 * and compares saved results. While a run is in progress the agent's
 * conversation for the current prompt (its thinking, text and tool calls) is
 * shown live, drawn by the AI panel's own chat renderer, and every result keeps
 * that conversation in its Agent tab.
 * <p>
 * Closing the window only hides it: a run keeps going, and reopening it from
 * Utilities shows its progress. {@link #shutdown()} cancels and tears it down.
 * <p>
 * All state changes, from input or from the runner's threads, are queued and
 * applied under one lock from {@link #think} and {@link #draw}, so drawing never
 * sees a half-applied update.
 */
public final class BenchmarkDisplay extends Display implements KeyListener {
	private static final int MIN_WIDTH = 980;
	private static final int MAX_WIDTH = 1320;
	private static final int MIN_HEIGHT = 660;
	private static final int MAX_HEIGHT = 920;
	private static final int MARGIN = 40;
	private static final int HEADER = NeuUI.HEADER_HEIGHT;
	private static final int FOOTER = 46;
	private static final int PAD = 20;
	private static final int LEFT_WIDTH = 348;
	private static final int FIELD_ROW = 44;
	private static final int CHECK_ROW = 32;
	private static final int SETTINGS_HEIGHT = 62 + FIELD_ROW * 5 + CHECK_ROW * 3 + 62;
	private static final int QUEUE_ROW = 34;
	private static final int RESULT_ROW = 36;
	private static final int POPUP_ROW = 30;
	private static final int STATUS_HEIGHT = 86;
	private static final int CHART_HEIGHT = 214;
	private static final int SERIES_WIDTH = 250;
	private static final long DOUBLE_CLICK_NANOS = 400_000_000L;
	private static final Set<String> AGENT_PROVIDERS = Set.of("anthropic", "openai", "openrouter", "ollama",
			LocalMcpAgent.PROVIDER);
	private static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 12);

	private static final Color TEXT = NeuUI.TEXT;
	private static final Color MUTED = NeuUI.MUTED;
	private static final Color DIM = NeuUI.DIM;

	private static final Icon HEADER_ICON;
	private static final Icon CARET_ICON;
	private static final Icon UP_ICON;
	private static final Icon DOWN_ICON;
	private static final Icon REMOVE_ICON;
	private static final Icon BACK_ICON;
	private static final Icon MINUS_ICON;
	private static final Icon PLUS_ICON;

	static {
		IconFontSwing.register(FontAwesome.getIconFont());
		HEADER_ICON = IconFontSwing.buildIcon(FontAwesome.TACHOMETER, 16, NeuUI.accent());
		CARET_ICON = IconFontSwing.buildIcon(FontAwesome.CHEVRON_DOWN, 10, MUTED);
		UP_ICON = IconFontSwing.buildIcon(FontAwesome.CHEVRON_UP, 10, MUTED);
		DOWN_ICON = IconFontSwing.buildIcon(FontAwesome.CHEVRON_DOWN, 10, MUTED);
		REMOVE_ICON = IconFontSwing.buildIcon(FontAwesome.TIMES, 11, MUTED);
		BACK_ICON = IconFontSwing.buildIcon(FontAwesome.ARROW_LEFT, 11, MUTED);
		MINUS_ICON = IconFontSwing.buildIcon(FontAwesome.MINUS, 10, MUTED);
		PLUS_ICON = IconFontSwing.buildIcon(FontAwesome.PLUS, 10, MUTED);
	}

	private enum DetailTab {
		SUMMARY("Summary"), AGENT("Agent"), CASES("Cases"), PROMPT("Prompt"), RAW("Raw");

		final String label;

		DetailTab(String label) {
			this.label = label;
		}
	}

	/** A clickable region recorded while drawing; the last one drawn under the mouse wins. */
	private record Hit(String key, Rectangle rect, Consumer<Click> action, boolean hand) {
	}

	private record Click(Point point, boolean shift, boolean doubled) {
	}

	private record ScrollArea(Rectangle rect, IntConsumer scroll) {
	}

	/** One line of the details view, already wrapped. */
	private record Line(String text, Font font, Color color, int height) {
	}

	private static final class Popup {
		final String key;
		final Rectangle anchor;
		final List<String> labels;
		final int selected;
		final IntConsumer pick;
		float scroll;

		Popup(String key, Rectangle anchor, List<String> labels, int selected, IntConsumer pick) {
			this.key = key;
			this.anchor = new Rectangle(anchor);
			this.labels = List.copyOf(labels);
			this.selected = selected;
			this.pick = pick;
		}
	}

	private final Neu owner;
	private final NeuUI.Motion motion = new NeuUI.Motion();
	private final Object lock = new Object();
	private final ConcurrentLinkedQueue<Runnable> pending = new ConcurrentLinkedQueue<>();
	private final BenchmarkRunner runner;
	private final int suiteSize;
	private final List<String> modelChoices = new ArrayList<>();
	private final List<String> modelLabels = new ArrayList<>();

	// Settings being edited
	private String model;
	private String reasoning;
	private int promptCount;
	private int timeoutSeconds;
	private long seed;
	private boolean shuffle;
	private boolean stopOnFailure;
	private boolean saveResponses;

	// Queue
	private final List<BenchmarkConfig> queue = new ArrayList<>();
	private final ArrayDeque<BenchmarkConfig> pendingQueue = new ArrayDeque<>();
	private int queueSelected = -1;
	private float queueScroll;
	private boolean queueRunning;
	private boolean queueStopRequested;
	private int queueTotal;
	private int queuePosition;

	// Run in flight
	private boolean runActive;
	private boolean stopping;
	private int progressDone;
	private int progressTotal;

	// Results being viewed
	private final List<JSONObject> history = new ArrayList<>();
	private final List<JSONObject> displayedResults = new ArrayList<>();
	private JSONObject viewedRun;
	private int resultSelected = -1;
	private float resultScroll;
	private int resultViewHeight = 1;
	private JSONObject store = new JSONObject();
	private Map<String, Double> passRates = Map.of();
	private float seriesScroll;

	// Status
	private String status = "Ready";
	private boolean statusError;
	private String activity = "";
	private String headline = "No completed run";
	private Color headlineColor = MUTED;

	// Details
	private JSONObject detailResult;
	private DetailTab detailTab = DetailTab.SUMMARY;
	private float detailScroll;
	private String detailMessage = "";
	private boolean replayArmed;
	private List<Line> detailLines = List.of();
	private String detailCacheKey = "";
	private long detailChangedNanos;

	// Agent conversations, drawn by the AI panel's chat renderer
	private final AIChatDisplay chatRenderer;
	/** The prompt running now: its conversation fills in as the agent works. */
	private AIChatDisplay.Conversation liveChat;
	private LiveAgentListener liveAgent;
	private final AIChatDisplay.ChatViewport liveView = new AIChatDisplay.ChatViewport();
	private String liveTitle = "";
	/** Conversations of finished results, by result identity, built once. */
	private final Map<JSONObject, AIChatDisplay.Conversation> resultChats = new java.util.IdentityHashMap<>();
	private final AIChatDisplay.ChatViewport detailView = new AIChatDisplay.ChatViewport();
	private volatile List<ChatMarkdown.Hit> transcriptHits = List.of();

	// Popup menu
	private Popup popup;
	private Rectangle popupRect;
	private boolean drawingPopup;

	// Per-frame layout
	private int width = MIN_WIDTH;
	private int height = MIN_HEIGHT;
	private volatile List<Hit> hits = List.of();
	private volatile List<ScrollArea> scrolls = List.of();
	private List<Hit> buildingHits;
	private List<ScrollArea> buildingScrolls;
	private boolean showing;
	/** Shift multiplies stepper steps by ten. */
	private volatile boolean shiftDown;
	private String lastClickKey;
	private long lastClickNanos;

	public BenchmarkDisplay(Neu owner, List<String> availableModels, String selectedModel) {
		super(owner, owner.getCamera(4), new Box(0, 0, MIN_WIDTH, MIN_HEIGHT));
		this.owner = owner;
		this.chatRenderer = owner.getAiChatDisplay();
		this.runner = new BenchmarkRunner(owner);
		this.suiteSize = BenchmarkSuite.bundled().size();
		focusable = true;
		movable = false;
		visible = false;
		elevation = Integer.MAX_VALUE - 3;

		JSONObject saved = BenchmarkResultsStore.load();
		List<BenchmarkConfig> savedQueue = BenchmarkResultsStore.queuedConfigs(saved);
		for (String choice : availableModels == null ? List.<String>of() : availableModels) {
			addModelChoice(choice);
		}
		addModelChoice(selectedModel);
		String fallbackModel = isAgentModel(selectedModel) ? selectedModel
				: modelChoices.isEmpty() ? LocalMcpAgent.PROVIDER + ":" + LocalMcpAgent.LFM3_TEXT : modelChoices.get(0);
		BenchmarkConfig fallback = new BenchmarkConfig(Math.min(10, suiteSize), 600, fallbackModel, "medium", true, 1L,
				false, true);
		BenchmarkConfig last = BenchmarkResultsStore.lastConfig(saved, fallback);
		if (!isAgentModel(last.model())) {
			// Saved from the script-only benchmark with a model the agent cannot drive.
			last = new BenchmarkConfig(last.promptCount(), last.timeoutSeconds(), fallbackModel,
					last.reasoningEffort(), last.shuffle(), last.seed(), last.stopOnFailure(), last.saveResponses());
		}
		applyConfig(last);
		for (BenchmarkConfig queued : savedQueue) {
			addModelChoice(queued.model());
			queue.add(queued);
		}
		owner.addKeyListener(this);
		refreshHistory(null);
	}

	/** Opens (or brings back) the window. */
	public void show() {
		enqueue(() -> {
			showing = true;
			visible = true;
			setEnabled(true);
			motion.open();
			bringToFront();
			takeFocus();
		});
		drain();
	}

	/** Hides the window; a run in progress keeps going. */
	public void hide() {
		popup = null;
		motion.close();
	}

	/** True while a run or a queue is in progress. */
	public boolean isBusy() {
		return runActive || queueRunning || runner.isRunning();
	}

	/** Cancels any run and removes the window for good. */
	public void shutdown() {
		synchronized (lock) {
			queueStopRequested = queueRunning;
			persistWorkspace();
		}
		runner.close();
		owner.removeKeyListener(this);
		super.destroy();
	}

	@Override
	public void destroy() {
		// Closing from elsewhere hides; shutdown() is the real teardown.
		hide();
	}

	@Override
	public boolean onScreen() {
		return true;
	}

	@Override
	public void paint(Graphics2D g2d) {
		int panelWidth = Math.max(1, graphicsPanel.getWidth());
		int panelHeight = Math.max(1, graphicsPanel.getHeight());
		width = bound(panelWidth - MARGIN * 2, Math.min(MIN_WIDTH, panelWidth - 16), MAX_WIDTH);
		height = bound(panelHeight - MARGIN * 2, Math.min(MIN_HEIGHT, panelHeight - 16), MAX_HEIGHT);
		bounds.size.x = width;
		bounds.size.y = height;
		bounds.position.x = -width / 2f;
		bounds.position.y = -height / 2f;
		super.paint(g2d);
	}

	@Override
	public void think(Float delta) {
		drain();
		if (showing && motion.finished()) {
			synchronized (lock) {
				showing = false;
				visible = false;
			}
		}
		if (!showing) {
			return;
		}
		Point mouse = localMouse();
		boolean overHand = false;
		for (Hit hit : hits) {
			if (hit.hand() && hit.rect().contains(mouse)) {
				overHand = true;
			}
		}
		hoverCursor = overHand ? graphicsPanel.getHand() : graphicsPanel.getDef();
	}

	@Override
	public void draw(Graphics2D graphics) {
		drain();
		synchronized (lock) {
			float eased = motion.frame();
			if (motion.finished()) {
				return;
			}
			buildingHits = new ArrayList<>();
			buildingScrolls = new ArrayList<>();
			Graphics2D g = (Graphics2D) graphics.create();
			try {
				NeuUI.enterWindow(g, this, width, height, eased);
				NeuUI.shell(g, width, height);
				g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
				drawHeader(g);
				drawSettings(g);
				drawQueue(g);
				drawStatus(g);
				if (detailResult != null) {
					drawDetails(g);
				} else if (isBusy() && liveChat != null && chatRenderer != null) {
					int bottom = height - FOOTER - PAD;
					int top = HEADER + PAD + STATUS_HEIGHT + 14;
					int split = top + Math.max(150, (bottom - top) * 9 / 25);
					drawResults(g, split);
					drawLiveAgent(g, new Rectangle(rightX(), split + 14, rightWidth(), bottom - split - 14));
				} else {
					drawResults(g, height - FOOTER - PAD - CHART_HEIGHT);
					drawChart(g);
				}
				drawFooter(g);
				drawPopup(g);
			} finally {
				g.dispose();
				hits = List.copyOf(buildingHits);
				scrolls = List.copyOf(buildingScrolls);
				buildingHits = null;
				buildingScrolls = null;
			}
		}
	}

	// Input: everything is queued and applied under the lock.

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!showing || button != ButtonType.LEFT || !motion.interactive()) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		Point point = new Point((int) local.x, (int) local.y);
		boolean shift = shiftDown;
		Hit target = null;
		for (Hit hit : hits) {
			if (hit.rect().contains(point)) {
				target = hit;
			}
		}
		if (target == null) {
			return;
		}
		long now = System.nanoTime();
		boolean doubled = target.key().equals(lastClickKey) && now - lastClickNanos < DOUBLE_CLICK_NANOS;
		lastClickKey = doubled ? null : target.key();
		lastClickNanos = now;
		Hit clicked = target;
		Click click = new Click(point, shift, doubled);
		enqueue(() -> clicked.action().accept(click));
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (!showing || !motion.interactive()) {
			return;
		}
		Vector2D local = mouse.sub(bounds.position);
		Point point = new Point((int) local.x, (int) local.y);
		ScrollArea target = null;
		for (ScrollArea area : scrolls) {
			if (area.rect().contains(point)) {
				target = area;
			}
		}
		if (target != null) {
			ScrollArea scrolled = target;
			enqueue(() -> scrolled.scroll().accept(amount));
		}
	}

	@Override
	public void onFocus() {
	}

	@Override
	public void keyPressed(KeyEvent event) {
		shiftDown = event.isShiftDown();
		if (!showing || !isFocused() || motion.isClosing()) {
			return;
		}
		int code = event.getKeyCode();
		boolean command = event.isControlDown() || event.isMetaDown();
		enqueue(() -> {
			if (code == KeyEvent.VK_ESCAPE) {
				if (popup != null) {
					popup = null;
				} else if (detailResult != null) {
					closeDetails();
				} else {
					hide();
				}
				return;
			}
			if (popup != null) {
				return;
			}
			if (detailResult != null) {
				if (command && code == KeyEvent.VK_C) {
					copyDetails();
				} else if (code == KeyEvent.VK_LEFT || code == KeyEvent.VK_RIGHT) {
					int next = Math.floorMod(detailTab.ordinal() + (code == KeyEvent.VK_LEFT ? -1 : 1),
							DetailTab.values().length);
					selectTab(DetailTab.values()[next]);
				}
				return;
			}
			if (displayedResults.isEmpty()) {
				return;
			}
			if (code == KeyEvent.VK_UP || code == KeyEvent.VK_DOWN) {
				int next = resultSelected < 0 ? 0 : resultSelected + (code == KeyEvent.VK_UP ? -1 : 1);
				selectResult(Math.max(0, Math.min(displayedResults.size() - 1, next)), true);
			} else if (code == KeyEvent.VK_ENTER && resultSelected >= 0) {
				openDetails(displayedResults.get(resultSelected));
			}
		});
	}

	@Override
	public void keyTyped(KeyEvent event) {
	}

	@Override
	public void keyReleased(KeyEvent event) {
		shiftDown = event.isShiftDown();
	}

	private void enqueue(Runnable action) {
		pending.add(action);
	}

	private void drain() {
		if (pending.isEmpty()) {
			return;
		}
		synchronized (lock) {
			Runnable action;
			while ((action = pending.poll()) != null) {
				try {
					action.run();
				} catch (RuntimeException error) {
					error.printStackTrace();
					setStatus("Benchmark window error: " + error.getMessage(), true);
				}
			}
		}
	}

	/**
	 * Feeds one prompt's agent events to its live conversation, through the same
	 * listener the AI panel uses, and keeps a one-line activity for the status card.
	 */
	private static final class LiveAgentListener implements McpAgent.Listener {
		private final AIChatDisplay.Conversation chat;
		private final McpAgentChatListener shown;
		private final Consumer<String> activity;

		LiveAgentListener(AIChatDisplay.Conversation chat, McpAgentChatListener shown, Consumer<String> activity) {
			this.chat = chat;
			this.shown = shown;
			this.activity = activity;
		}

		AIChatDisplay.Conversation chat() {
			return chat;
		}

		@Override
		public void onText(String delta) {
			if (shown != null) shown.onText(delta);
		}

		@Override
		public void onThinking(String delta) {
			if (shown != null) shown.onThinking(delta);
			activity.accept("Thinking…");
		}

		@Override
		public void onToolCall(String tool, String arguments) {
			if (shown != null) shown.onToolCall(tool, arguments);
			activity.accept("Calling " + tool);
		}

		@Override
		public void onToolResult(String tool, boolean isError, String result) {
			if (shown != null) shown.onToolResult(tool, isError, result);
			activity.accept(tool + (isError ? " failed" : " done"));
		}

		@Override
		public void onStatus(String status) {
			if (shown != null) shown.onStatus(status);
			activity.accept(status);
		}

		/** Closes the conversation with the prompt's outcome. */
		void finish(JSONObject result) {
			if (chat == null) return;
			chat.setRunning(false);
			String status = result.optString("status");
			if ("scored".equals(status)) {
				shown.finish(result.optString("response"));
			} else {
				shown.abort("cancelled".equals(status) ? AIChatDisplay.ChatMessage.MessageState.CANCELLED
						: AIChatDisplay.ChatMessage.MessageState.ERROR);
			}
			if (result.has("error")) {
				chat.addErrorMessage(result.optString("error"));
			}
		}
	}

	private String progressLabel(JSONObject benchmark) {
		return "Prompt " + (progressDone + 1) + " of " + Math.max(progressTotal, progressDone + 1) + " · "
				+ benchmark.optString("name");
	}

	// Header and footer

	private void drawHeader(Graphics2D g) {
		NeuUI.header(g, width, HEADER, "Agent Benchmark", isBusy() ? null : suiteSize + " bundled prompts · Neu's MCP agent builds "
				+ "each graph, then it is run and graded pass/fail", HEADER_ICON, NeuUI.accent());
		Rectangle close = new Rectangle();
		NeuUI.placeClose(close, width, HEADER);
		NeuUI.closeButton(g, close, hover("close", close));
		hit("close", close, click -> hide());
		int centerY = HEADER / 2;
		if (isBusy()) {
			int x = NeuUI.pill(g, queueRunning ? "QUEUE " + queuePosition + " / " + queueTotal : "RUNNING",
					close.x - 12, centerY, NeuUI.INFO);
			NeuUI.spinner(g, x - 14, centerY, 6);
		}
	}

	private void drawFooter(Graphics2D g) {
		int top = height - FOOTER;
		NeuUI.divider(g, 0, top, width);
		int centerY = top + FOOTER / 2;
		int x = NeuUI.hint(g, PAD, centerY, "Esc", detailResult != null ? "Back" : "Close");
		if (detailResult == null) {
			x = NeuUI.hint(g, x, centerY, "↑↓", "Select result");
			NeuUI.hint(g, x, centerY, "Enter", "Details");
		} else {
			x = NeuUI.hint(g, x, centerY, "←→", "Switch tab");
			NeuUI.hint(g, x, centerY, NeuUI.shortcut("C"), "Copy");
		}
		g.setFont(NeuUI.smallFont());
		g.setColor(DIM);
		String note = "Closing this window keeps a run going · results: " + BenchmarkResultsStore.file().getName();
		FontMetrics fm = g.getFontMetrics();
		note = NeuUI.fit(fm, note, width / 2);
		g.drawString(note, width - PAD - fm.stringWidth(note), NeuUI.baseline(fm, centerY));
	}

	// Left column: settings and queue

	private void drawSettings(Graphics2D g) {
		Rectangle card = new Rectangle(PAD, HEADER + PAD, LEFT_WIDTH, SETTINGS_HEIGHT);
		NeuUI.card(g, card);
		cardTitle(g, "Run settings", "Model and thinking level are passed to the agent.", card.x + 18, card.y + 30);
		boolean editable = !isBusy();
		int labelX = card.x + 18;
		int controlX = card.x + 112;
		int controlWidth = card.x + card.width - 16 - controlX;
		int y = card.y + 62;

		fieldLabel(g, "Model", labelX, y);
		dropdown(g, "model", new Rectangle(controlX, y, controlWidth, 34), modelDisplayName(model), modelLabels, editable,
				index -> setModel(modelChoices.get(index)));
		y += FIELD_ROW;

		List<String> efforts = reasoningChoices();
		fieldLabel(g, "Thinking", labelX, y);
		dropdown(g, "reasoning", new Rectangle(controlX, y, controlWidth, 34), reasoning, efforts, editable, index -> {
			reasoning = efforts.get(index);
			persistWorkspace();
		});
		y += FIELD_ROW;

		fieldLabel(g, "Prompts", labelX, y);
		stepper(g, "prompts", new Rectangle(controlX, y, controlWidth, 34), promptCount + " of " + suiteSize, editable,
				(step, shift) -> {
					promptCount = bound(promptCount + step * (shift ? 10 : 1), 1, suiteSize);
					persistWorkspace();
				});
		y += FIELD_ROW;

		fieldLabel(g, "Timeout", labelX, y);
		stepper(g, "timeout", new Rectangle(controlX, y, controlWidth, 34), durationText(timeoutSeconds) + " per prompt",
				editable, (step, shift) -> {
					timeoutSeconds = bound(timeoutSeconds + step * (shift ? 300 : 30), 30, 3600);
					persistWorkspace();
				});
		y += FIELD_ROW;

		fieldLabel(g, "Seed", labelX, y);
		stepper(g, "seed", new Rectangle(controlX, y, controlWidth, 34), shuffle ? String.valueOf(seed) : "Fixed order",
				editable && shuffle, (step, shift) -> {
					seed += step * (shift ? 10 : 1);
					persistWorkspace();
				});
		y += FIELD_ROW + 4;

		checkRow(g, "shuffle", new Rectangle(card.x + 12, y, card.width - 24, 28), "Shuffle prompt order", shuffle,
				editable, () -> {
					shuffle = !shuffle;
					persistWorkspace();
				});
		y += CHECK_ROW;
		checkRow(g, "stop", new Rectangle(card.x + 12, y, card.width - 24, 28), "Stop at the first failed prompt",
				stopOnFailure, editable, () -> {
					stopOnFailure = !stopOnFailure;
					persistWorkspace();
				});
		y += CHECK_ROW;
		checkRow(g, "save", new Rectangle(card.x + 12, y, card.width - 24, 28), "Save transcripts and graphs",
				saveResponses, editable, () -> {
					saveResponses = !saveResponses;
					persistWorkspace();
				});

		int buttonY = card.y + card.height - 52;
		int half = (card.width - 36 - 10) / 2;
		Rectangle add = new Rectangle(card.x + 18, buttonY, half, 36);
		Rectangle run = new Rectangle(add.x + half + 10, buttonY, half, 36);
		button(g, "addQueue", add, "Add to queue", NeuUI.ButtonStyle.SECONDARY, editable, click -> addToQueue());
		if (isBusy()) {
			button(g, "stop", run, stopping ? "Stopping…" : queueRunning ? "Stop queue" : "Stop",
					NeuUI.ButtonStyle.DANGER_FILLED, !stopping, click -> stopRun());
		} else {
			button(g, "run", run, "Run now", NeuUI.ButtonStyle.PRIMARY, true, click -> runCurrent());
		}
	}

	private void drawQueue(Graphics2D g) {
		int top = HEADER + PAD + SETTINGS_HEIGHT + 14;
		Rectangle card = new Rectangle(PAD, top, LEFT_WIDTH, height - FOOTER - PAD - top);
		if (card.height < 120) {
			return;
		}
		NeuUI.card(g, card);
		g.setFont(NeuUI.titleFont());
		g.setColor(TEXT);
		g.drawString("Queue", card.x + 18, card.y + 30);
		int titleEnd = card.x + 18 + g.getFontMetrics().stringWidth("Queue") + 10;
		NeuUI.pillAt(g, String.valueOf(queue.size()), titleEnd, card.y + 25, queue.isEmpty() ? DIM : NeuUI.accent());
		g.setFont(NeuUI.smallFont());
		g.setColor(MUTED);
		g.drawString("Runs top to bottom; finished items are removed.", card.x + 18, card.y + 50);

		boolean editable = !isBusy();
		Rectangle list = new Rectangle(card.x + 8, card.y + 62, card.width - 16, card.height - 62 - 58);
		int contentHeight = queue.size() * QUEUE_ROW;
		float maxScroll = Math.max(0, contentHeight - list.height);
		queueScroll = Math.max(0, Math.min(maxScroll, queueScroll));
		scrollArea(list, amount -> queueScroll = Math.max(0, Math.min(maxScroll, queueScroll - amount * QUEUE_ROW)));
		if (queue.isEmpty()) {
			g.setFont(NeuUI.smallFont());
			g.setColor(DIM);
			NeuUI.centerText(g, "Add settings to queue several runs.", list);
		}
		Graphics2D lg = (Graphics2D) g.create();
		try {
			lg.clip(list);
			for (int i = 0; i < queue.size(); i++) {
				int rowY = list.y + i * QUEUE_ROW - Math.round(queueScroll);
				if (rowY + QUEUE_ROW < list.y || rowY > list.y + list.height) {
					continue;
				}
				Rectangle row = new Rectangle(list.x, rowY, list.width, QUEUE_ROW - 2);
				Rectangle visibleRow = row.intersection(list);
				int index = i;
				boolean selected = i == queueSelected;
				boolean running = queueRunning && i == 0;
				float hover = hover("queue:" + i, visibleRow);
				NeuUI.hoverFill(lg, row, hover);
				NeuUI.selection(lg, row, motion.glide("queueSel:" + i, selected ? 1f : 0f, 20f) * 0.8f);
				hit("queue:" + i, visibleRow, click -> {
					queueSelected = index;
					if (click.doubled() && editable) {
						loadQueued(index);
					}
				});
				int textRight = row.x + row.width - 10;
				if ((selected || hover > 0.5f) && editable) {
					Rectangle remove = new Rectangle(textRight - 24, row.y + 4, 24, row.height - 8);
					Rectangle down = new Rectangle(remove.x - 26, remove.y, 24, remove.height);
					Rectangle up = new Rectangle(down.x - 26, remove.y, 24, remove.height);
					iconButton(lg, "qUp:" + i, up, UP_ICON, index > 0, click -> moveQueued(index, -1));
					iconButton(lg, "qDown:" + i, down, DOWN_ICON, index < queue.size() - 1,
							click -> moveQueued(index, 1));
					iconButton(lg, "qRemove:" + i, remove, REMOVE_ICON, true, click -> removeQueued(index));
					textRight = up.x - 6;
				}
				int textX = row.x + 14;
				if (running) {
					NeuUI.spinner(lg, textX + 5, (float) row.getCenterY(), 5);
					textX += 18;
				}
				BenchmarkConfig config = queue.get(i);
				lg.setFont(NeuUI.bodyFont());
				FontMetrics fm = lg.getFontMetrics();
				String title = NeuUI.fit(fm, (i + 1) + ". " + modelDisplayName(config.model()) + " · "
						+ AIChatDisplay.normalizeReasoningEffort(config.model(), config.reasoningEffort()),
						textRight - textX);
				lg.setColor(TEXT);
				lg.drawString(title, textX, row.y + 14);
				lg.setFont(NeuUI.smallFont());
				lg.setColor(MUTED);
				lg.drawString(NeuUI.fit(lg.getFontMetrics(), queueDetail(config), textRight - textX), textX,
						row.y + 28);
			}
		} finally {
			lg.dispose();
		}
		NeuUI.scrollThumb(g, list.x + list.width - 4, list.y, list.height, contentHeight, queueScroll);

		int buttonY = card.y + card.height - 50;
		int third = (card.width - 36 - 16) / 3;
		Rectangle load = new Rectangle(card.x + 18, buttonY, third, 34);
		Rectangle clear = new Rectangle(load.x + third + 8, buttonY, third, 34);
		Rectangle runQueue = new Rectangle(clear.x + third + 8, buttonY, third, 34);
		boolean selection = queueSelected >= 0 && queueSelected < queue.size();
		button(g, "qLoad", load, "Load", NeuUI.ButtonStyle.SECONDARY, editable && selection,
				click -> loadQueued(queueSelected));
		button(g, "qClear", clear, "Clear", NeuUI.ButtonStyle.DANGER, editable && !queue.isEmpty(),
				click -> clearQueue());
		button(g, "qRun", runQueue, "Run queue", NeuUI.ButtonStyle.PRIMARY, editable && !queue.isEmpty(),
				click -> startQueue());
	}

	// Right column

	private int rightX() {
		return PAD + LEFT_WIDTH + PAD;
	}

	private int rightWidth() {
		return width - rightX() - PAD;
	}

	private void drawStatus(Graphics2D g) {
		Rectangle card = new Rectangle(rightX(), HEADER + PAD, rightWidth(), STATUS_HEIGHT);
		NeuUI.card(g, card);
		g.setFont(NeuUI.headingFont());
		FontMetrics headingMetrics = g.getFontMetrics();
		int headlineWidth = headingMetrics.stringWidth(headline);
		g.setColor(headlineColor);
		g.drawString(headline, card.x + card.width - 20 - headlineWidth, card.y + 34);

		int textWidth = card.width - 40 - headlineWidth - 20;
		g.setFont(NeuUI.bodyFont());
		g.setColor(statusError ? NeuUI.DANGER : TEXT);
		g.drawString(NeuUI.fit(g.getFontMetrics(), status, textWidth), card.x + 20, card.y + 30);
		int activityX = card.x + 20;
		if (isBusy()) {
			NeuUI.spinner(g, activityX + 5, card.y + 49, 5);
			activityX += 18;
		}
		g.setFont(NeuUI.smallFont());
		g.setColor(MUTED);
		String detail = isBusy() ? (activity.isBlank() ? "Starting the agent…" : activity) : runSummary(viewedRun);
		g.drawString(NeuUI.fit(g.getFontMetrics(), detail, card.x + card.width - 20 - activityX), activityX,
				card.y + 53);
		Rectangle bar = new Rectangle(card.x + 20, card.y + card.height - 18, card.width - 40, 4);
		float value = progressTotal <= 0 ? 0f : progressDone / (float) progressTotal;
		if (isBusy() && progressTotal > 0) {
			NeuUI.progress(g, bar, motion.glide("progress", value, 8f), null);
			g.setFont(NeuUI.labelFont());
			g.setColor(DIM);
			String count = progressDone + " / " + progressTotal;
			g.drawString(count, card.x + card.width - 20 - g.getFontMetrics().stringWidth(count), bar.y - 6);
		} else if (viewedRun != null && BenchmarkResultsStore.strictPromptCount(viewedRun) > 0) {
			NeuUI.progress(g, bar, (float) BenchmarkResultsStore.strictPassRate(viewedRun) / 100f, NeuUI.SUCCESS);
		} else {
			NeuUI.progress(g, bar, 0f, null);
		}
	}

	/** The saved-run picker and the results table, whose card ends {@code 14} above {@code bottom}. */
	private void drawResults(Graphics2D g, int bottom) {
		int x = rightX();
		int w = rightWidth();
		int top = HEADER + PAD + STATUS_HEIGHT + 14;

		// Toolbar: saved run picker and result actions.
		Rectangle openGraph = new Rectangle(x + w - 124, top, 124, 34);
		Rectangle details = new Rectangle(openGraph.x - 98, top, 90, 34);
		Rectangle picker = new Rectangle(x, top, details.x - 10 - x, 34);
		List<String> labels = new ArrayList<>();
		int selectedRun = -1;
		for (int i = 0; i < history.size(); i++) {
			labels.add(runLabel(history.get(i)));
			if (history.get(i) == viewedRun) {
				selectedRun = i;
			}
		}
		String pickerText = runActive ? "Current run (in progress)"
				: selectedRun >= 0 ? labels.get(selectedRun) : history.isEmpty() ? "No saved runs yet" : "Choose a run";
		dropdown(g, "history", picker, pickerText, labels, !runActive && !history.isEmpty(),
				index -> viewRun(history.get(index)));
		JSONObject selected = selectedResult();
		button(g, "details", details, "Details", NeuUI.ButtonStyle.SECONDARY, selected != null,
				click -> openDetails(selected));
		boolean hasGraph = selected != null && selected.optJSONObject("final_graph") != null;
		button(g, "openGraph", openGraph, "Open graph", NeuUI.ButtonStyle.SECONDARY, hasGraph,
				click -> openResultGraph(selected));

		int listTop = top + 34 + 10;
		Rectangle card = new Rectangle(x, listTop, w, bottom - 14 - listTop);
		NeuUI.card(g, card);

		int[] columns = columns(card.width - 24);
		int headerY = card.y + 22;
		g.setFont(NeuUI.labelFont());
		g.setColor(DIM);
		String[] names = { "#", "BENCHMARK", "DOMAIN", "RESULT", "SCORE", "TOOLS", "TOKENS", "TIME" };
		int colX = card.x + 12;
		for (int c = 0; c < names.length; c++) {
			if (columns[c] > 0) {
				g.drawString(names[c], colX + 6, headerY);
			}
			colX += columns[c];
		}
		NeuUI.divider(g, card.x + 1, card.y + 34, card.width - 2);

		Rectangle list = new Rectangle(card.x + 6, card.y + 38, card.width - 12, card.height - 44);
		resultViewHeight = Math.max(1, list.height);
		int contentHeight = displayedResults.size() * RESULT_ROW;
		float maxScroll = Math.max(0, contentHeight - list.height);
		resultScroll = Math.max(0, Math.min(maxScroll, resultScroll));
		scrollArea(list, amount -> resultScroll = Math.max(0, Math.min(maxScroll, resultScroll - amount * RESULT_ROW)));
		if (displayedResults.isEmpty()) {
			g.setFont(NeuUI.bodyFont());
			g.setColor(DIM);
			NeuUI.centerText(g, runActive ? "The first result appears when its prompt finishes."
					: "Run the benchmark to see results here.", list);
		}
		Graphics2D lg = (Graphics2D) g.create();
		try {
			lg.clip(list);
			for (int i = 0; i < displayedResults.size(); i++) {
				int rowY = list.y + i * RESULT_ROW - Math.round(resultScroll);
				if (rowY + RESULT_ROW < list.y || rowY > list.y + list.height) {
					continue;
				}
				JSONObject result = displayedResults.get(i);
				Rectangle row = new Rectangle(list.x, rowY + 1, list.width, RESULT_ROW - 2);
				Rectangle visibleRow = row.intersection(list);
				int index = i;
				NeuUI.hoverFill(lg, row, hover("result:" + i, visibleRow));
				NeuUI.selection(lg, row, motion.glide("resultSel:" + i, i == resultSelected ? 1f : 0f, 20f) * 0.8f);
				hit("result:" + i, visibleRow, click -> {
					selectResult(index, false);
					if (click.doubled()) {
						openDetails(result);
					}
				});
				drawResultRow(lg, row, columns, i, result);
			}
		} finally {
			lg.dispose();
		}
		NeuUI.scrollThumb(g, list.x + list.width - 4, list.y, list.height, contentHeight, resultScroll);
	}

	/** Column widths for the results table; Domain and Tools drop out when narrow. */
	private static int[] columns(int available) {
		int index = 40;
		int result = 74;
		int score = 82;
		int tools = available > 760 ? 64 : 0;
		int tokens = 82;
		int time = 76;
		int domain = available > 680 ? Math.min(200, (available - 420) / 3) : 0;
		int name = available - index - result - score - tools - tokens - time - domain;
		return new int[] { index, name, domain, result, score, tools, tokens, time };
	}

	private void drawResultRow(Graphics2D g, Rectangle row, int[] columns, int index, JSONObject result) {
		int centerY = (int) row.getCenterY();
		int x = row.x + 6;
		g.setFont(NeuUI.smallFont());
		FontMetrics small = g.getFontMetrics();
		g.setColor(DIM);
		g.drawString(String.valueOf(index + 1), x + 6, NeuUI.baseline(small, centerY));
		x += columns[0];
		g.setFont(NeuUI.bodyFont());
		g.setColor(TEXT);
		g.drawString(NeuUI.fit(g.getFontMetrics(), result.optString("name", result.optString("benchmark_id")),
				columns[1] - 12), x + 6, NeuUI.baseline(g.getFontMetrics(), centerY));
		x += columns[1];
		g.setFont(NeuUI.smallFont());
		if (columns[2] > 0) {
			g.setColor(MUTED);
			g.drawString(NeuUI.fit(small, result.optString("domain"), columns[2] - 12), x + 6,
					NeuUI.baseline(small, centerY));
		}
		x += columns[2];
		boolean pass = BenchmarkScorer.isStrictPass(result);
		String outcome = pass ? "PASS" : statusLabel(result);
		NeuUI.pillAt(g, outcome, x + 6, centerY, pass ? NeuUI.SUCCESS : failureColor(result));
		x += columns[3];
		g.setFont(NeuUI.smallFont());
		g.setColor(TEXT);
		g.drawString(String.format("%.1f / %.0f", result.optDouble("score"), result.optDouble("max_score", 100)), x + 6,
				NeuUI.baseline(small, centerY));
		x += columns[4];
		if (columns[5] > 0) {
			g.setColor(MUTED);
			g.drawString(result.has("tool_calls") ? String.valueOf(result.optInt("tool_calls")) : "—", x + 6,
					NeuUI.baseline(small, centerY));
		}
		x += columns[5];
		g.setColor(MUTED);
		g.drawString(tokenText(result), x + 6, NeuUI.baseline(small, centerY));
		x += columns[6];
		g.drawString(result.has("duration_ms") ? durationText((int) Math.round(result.optLong("duration_ms") / 1000.0))
				: "—", x + 6, NeuUI.baseline(small, centerY));
	}

	/** The current prompt's agent conversation, live. */
	private void drawLiveAgent(Graphics2D g, Rectangle card) {
		NeuUI.card(g, card);
		cardTitle(g, "Agent", liveTitle, card.x + 18, card.y + 28);
		Rectangle area = new Rectangle(card.x + 8, card.y + 44, card.width - 16, card.height - 52);
		drawTranscript(g, liveChat, liveView, area);
	}

	/**
	 * Draws a conversation the way the AI panel does and routes clicks and the
	 * scroll wheel in {@code area} to it.
	 */
	private void drawTranscript(Graphics2D g, AIChatDisplay.Conversation chat, AIChatDisplay.ChatViewport view,
			Rectangle area) {
		view.setArea(area);
		Point mouse = localMouse();
		Graphics2D tg = (Graphics2D) g.create();
		try {
			tg.clip(area);
			transcriptHits = chatRenderer.paintTranscript(tg, view, chat, mouse.x, mouse.y);
		} finally {
			tg.dispose();
		}
		List<ChatMarkdown.Hit> clickable = transcriptHits;
		for (ChatMarkdown.Hit target : clickable) {
			Rectangle visible = target.bounds.intersection(area);
			if (!visible.isEmpty()) {
				hit("transcript:" + System.identityHashCode(target.owner) + ":" + target.kind, visible,
						click -> chatRenderer.handleTranscriptClick(clickable, view, click.point()));
			}
		}
		scrollArea(area, amount -> view.scrollAt(localMouse(), -amount * 48f));
	}

	/** A finished result's conversation, rebuilt from its saved transcript the way it was shown live. */
	private AIChatDisplay.Conversation conversationFor(JSONObject result) {
		AIChatDisplay.Conversation cached = resultChats.get(result);
		if (cached != null || chatRenderer == null) {
			return cached;
		}
		AIChatDisplay.Conversation chat = chatRenderer.newConversation();
		JSONObject benchmark = BenchmarkSuite.bundled().findById(result.optString("benchmark_id"));
		if (benchmark != null && BenchmarkResultsStore.isAgentRun(viewedRun)) {
			chat.addMessage(AIChatDisplay.ChatMessage.MessageRole.USER, BenchmarkPrompts.agentPrompt(benchmark));
		}
		McpAgentChatListener replay = new McpAgentChatListener(chat, null);
		JSONArray entries = result.optJSONArray("transcript");
		for (int i = 0; entries != null && i < entries.length(); i++) {
			JSONObject entry = entries.optJSONObject(i);
			if (entry == null) {
				continue;
			}
			switch (entry.optString("type")) {
			case "text" -> replay.onText(entry.optString("text"));
			case "thinking" -> replay.onThinking(entry.optString("text"));
			case "tool_call" -> replay.onToolCall(entry.optString("tool"), entry.optString("arguments"));
			case "tool_result" -> replay.onToolResult(entry.optString("tool"), entry.optBoolean("error"),
					entry.optString("result"));
			case "status" -> replay.onStatus(entry.optString("text"));
			default -> {
			}
			}
		}
		if (entries == null && !result.optString("response").isBlank()) {
			// Script-only results kept the generated script instead of a conversation.
			replay.onText("```\n" + result.optString("response").strip() + "\n```");
		}
		replay.finish(result.optString("response"));
		if (result.has("error")) {
			chat.addErrorMessage(result.optString("error"));
		}
		resultChats.put(result, chat);
		return chat;
	}

	private void drawChart(Graphics2D g) {
		int x = rightX();
		int w = rightWidth();
		Rectangle card = new Rectangle(x, height - FOOTER - PAD - CHART_HEIGHT, w, CHART_HEIGHT);
		NeuUI.card(g, card);
		NeuUI.sectionLabel(g, "Latest strict pass rate per model and thinking level", card.x + 18, card.y + 24);

		// Series toggles on the right.
		Rectangle series = new Rectangle(card.x + card.width - SERIES_WIDTH - 10, card.y + 36, SERIES_WIDTH,
				card.height - 46);
		NeuUI.verticalDivider(g, series.x - 8, card.y + 14, card.height - 28);
		List<String> names = new ArrayList<>(passRates.keySet());
		int contentHeight = names.size() * 28;
		float maxScroll = Math.max(0, contentHeight - series.height);
		seriesScroll = Math.max(0, Math.min(maxScroll, seriesScroll));
		scrollArea(series, amount -> seriesScroll = Math.max(0, Math.min(maxScroll, seriesScroll - amount * 28)));
		Graphics2D sg = (Graphics2D) g.create();
		try {
			sg.clip(series);
			for (int i = 0; i < names.size(); i++) {
				String name = names.get(i);
				Rectangle row = new Rectangle(series.x, series.y + i * 28 - Math.round(seriesScroll), series.width, 26);
				boolean on = BenchmarkResultsStore.isSeriesVisible(store, name);
				Rectangle visibleRow = row.intersection(series);
				float hover = hover("series:" + name, visibleRow);
				NeuUI.hoverFill(sg, row, hover);
				NeuUI.checkbox(sg, new Rectangle(row.x + 8, row.y + 5, 16, 16),
						motion.glide("seriesOn:" + name, on ? 1f : 0f, 22f), hover);
				sg.setFont(NeuUI.smallFont());
				sg.setColor(on ? TEXT : MUTED);
				sg.drawString(NeuUI.fit(sg.getFontMetrics(), seriesDisplayName(name), row.width - 40), row.x + 32,
						NeuUI.baseline(sg.getFontMetrics(), (float) row.getCenterY()));
				hit("series:" + name, visibleRow, click -> {
					BenchmarkResultsStore.setSeriesVisible(name, !on);
					store = BenchmarkResultsStore.load();
				});
			}
		} finally {
			sg.dispose();
		}
		NeuUI.scrollThumb(g, series.x + series.width - 4, series.y, series.height, contentHeight, seriesScroll);

		Rectangle plot = new Rectangle(card.x + 52, card.y + 42, series.x - 24 - (card.x + 52), card.height - 82);
		g.setFont(NeuUI.labelFont());
		FontMetrics fm = g.getFontMetrics();
		for (int tick = 0; tick <= 100; tick += 25) {
			int y = plot.y + plot.height - Math.round(plot.height * tick / 100f);
			g.setColor(NeuUI.DIVIDER);
			g.fillRect(plot.x, y, plot.width, 1);
			g.setColor(DIM);
			String label = String.valueOf(tick);
			g.drawString(label, plot.x - 10 - fm.stringWidth(label), NeuUI.baseline(fm, y));
		}
		List<Map.Entry<String, Double>> visibleSeries = passRates.entrySet().stream()
				.filter(entry -> BenchmarkResultsStore.isSeriesVisible(store, entry.getKey()))
				.sorted((a, b) -> {
					int byRate = Double.compare(b.getValue(), a.getValue());
					return byRate != 0 ? byRate : a.getKey().compareTo(b.getKey());
				}).toList();
		if (visibleSeries.isEmpty()) {
			g.setFont(NeuUI.bodyFont());
			g.setColor(DIM);
			NeuUI.centerText(g, passRates.isEmpty() ? "Run a benchmark to fill this chart."
					: "Every series is hidden. Tick one on the right.", plot);
			return;
		}
		int slot = Math.max(1, plot.width / visibleSeries.size());
		int barWidth = Math.max(4, Math.min(64, slot - 14));
		Color accent = NeuUI.accent();
		for (int i = 0; i < visibleSeries.size(); i++) {
			Map.Entry<String, Double> entry = visibleSeries.get(i);
			float value = (float) Math.max(0, Math.min(100, entry.getValue()));
			float shown = motion.glideFrom("barHeight:" + entry.getKey(), 0f, value, 6f);
			int barX = plot.x + i * slot + (slot - barWidth) / 2;
			int barHeight = Math.max(2, Math.round(plot.height * shown / 100f));
			int barY = plot.y + plot.height - barHeight;
			Rectangle barRect = new Rectangle(barX, barY, barWidth, barHeight);
			float hover = hover("bar:" + entry.getKey(), new Rectangle(barX, plot.y, barWidth, plot.height));
			g.setColor(NeuUI.withAlpha(accent, 0.30f + 0.25f * hover));
			g.fill(new RoundRectangle2D.Float(barRect.x, barRect.y, barRect.width, barRect.height, 8, 8));
			g.setColor(NeuUI.withAlpha(accent, 0.9f));
			g.fill(new RoundRectangle2D.Float(barRect.x, barRect.y, barRect.width, Math.min(3, barRect.height), 3, 3));
			g.setFont(NeuUI.labelFont());
			g.setColor(TEXT);
			String valueText = String.format("%.0f%%", value);
			g.drawString(valueText, barX + (barWidth - fm.stringWidth(valueText)) / 2, Math.max(plot.y + 10, barY - 6));
			if (slot >= 44) {
				String label = NeuUI.fit(fm, shortSeries(seriesDisplayName(entry.getKey())), slot - 6);
				g.setColor(hover > 0.5f ? TEXT : MUTED);
				g.drawString(label, plot.x + i * slot + (slot - fm.stringWidth(label)) / 2, plot.y + plot.height + 18);
			}
			if (hover > 0.5f) {
				g.setFont(NeuUI.smallFont());
				g.setColor(TEXT);
				String full = NeuUI.fit(g.getFontMetrics(), seriesDisplayName(entry.getKey()), plot.width);
				g.drawString(full, plot.x, plot.y + plot.height + 34);
			}
		}
	}

	// Details view

	private void drawDetails(Graphics2D g) {
		JSONObject result = detailResult;
		int x = rightX();
		int w = rightWidth();
		int top = HEADER + PAD + STATUS_HEIGHT + 14;
		Rectangle card = new Rectangle(x, top, w, height - FOOTER - PAD - top);
		Graphics2D cg = (Graphics2D) g.create();
		try {
			NeuUI.reveal(cg, (System.nanoTime() - detailChangedNanos) / 1e9f);
			NeuUI.card(cg, card);

			Rectangle back = new Rectangle(card.x + 12, card.y + 12, 74, 32);
			button(cg, "back", back, "Back", BACK_ICON, NeuUI.ButtonStyle.GHOST, true, click -> closeDetails());
			boolean pass = BenchmarkScorer.isStrictPass(result);
			String score = String.format("%.1f / %.0f", result.optDouble("score"), result.optDouble("max_score", 100));
			cg.setFont(NeuUI.labelFont());
			int pillLeft = NeuUI.pill(cg, pass ? "PASS" : statusLabel(result), card.x + card.width - 18,
					card.y + 28, pass ? NeuUI.SUCCESS : failureColor(result));
			cg.setFont(NeuUI.bodyFont());
			cg.setColor(MUTED);
			int scoreWidth = cg.getFontMetrics().stringWidth(score);
			cg.drawString(score, pillLeft - 12 - scoreWidth, card.y + 33);
			cg.setFont(NeuUI.titleFont());
			cg.setColor(TEXT);
			int titleX = back.x + back.width + 10;
			cg.drawString(NeuUI.fit(cg.getFontMetrics(), result.optString("name", result.optString("benchmark_id")),
					pillLeft - 24 - scoreWidth - titleX), titleX, card.y + 33);

			// Tabs
			int tabX = card.x + 16;
			int tabY = card.y + 54;
			cg.setFont(NeuUI.buttonFont());
			for (DetailTab tab : DetailTab.values()) {
				int tabWidth = cg.getFontMetrics().stringWidth(tab.label) + 28;
				Rectangle rect = new Rectangle(tabX, tabY, tabWidth, 30);
				float lit = motion.glide("tabLit:" + tab, tab == detailTab ? 1f : 0f, 20f);
				NeuUI.hoverFill(cg, rect, hover("tab:" + tab, rect));
				NeuUI.selection(cg, rect, lit * 0.8f, false);
				cg.setFont(NeuUI.buttonFont());
				cg.setColor(NeuUI.mix(MUTED, TEXT, lit));
				NeuUI.centerText(cg, tab.label, rect);
				hit("tab:" + tab, rect, click -> selectTab(tab));
				tabX += tabWidth + 6;
			}
			NeuUI.divider(cg, card.x + 1, tabY + 40, card.width - 2);

			// Content
			Rectangle content = new Rectangle(card.x + 20, tabY + 50, card.width - 40, card.height - (tabY + 50 - card.y)
					- 60);
			AIChatDisplay.Conversation chat = detailTab == DetailTab.AGENT ? conversationFor(result) : null;
			if (chat != null) {
				drawTranscript(cg, chat, detailView, new Rectangle(card.x + 8, content.y - 6, card.width - 16,
						content.height + 6));
			}
			List<Line> lines = chat != null ? List.of() : detailLines(content.width - 10);
			int contentHeight = 0;
			for (Line line : lines) {
				contentHeight += line.height();
			}
			float maxScroll = Math.max(0, contentHeight - content.height);
			detailScroll = Math.max(0, Math.min(maxScroll, detailScroll));
			scrollArea(content, amount -> detailScroll = Math.max(0, Math.min(maxScroll, detailScroll - amount * 40)));
			Graphics2D tg = (Graphics2D) cg.create();
			try {
				tg.clip(content);
				int y = content.y - Math.round(detailScroll);
				for (Line line : lines) {
					if (y + line.height() >= content.y && y <= content.y + content.height && !line.text().isEmpty()) {
						tg.setFont(line.font());
						tg.setColor(line.color());
						tg.drawString(line.text(), content.x, y + line.height() - 5);
					}
					y += line.height();
				}
			} finally {
				tg.dispose();
			}
			NeuUI.scrollThumb(cg, content.x + content.width - 2, content.y, content.height, contentHeight,
					detailScroll);

			// Actions
			int buttonY = card.y + card.height - 48;
			NeuUI.divider(cg, card.x + 1, buttonY - 10, card.width - 2);
			Rectangle open = new Rectangle(card.x + card.width - 16 - 140, buttonY, 140, 34);
			Rectangle copy = new Rectangle(open.x - 8 - 90, buttonY, 90, 34);
			Rectangle replay = new Rectangle(copy.x - 8 - 150, buttonY, 150, 34);
			boolean hasGraph = result.optJSONObject("final_graph") != null;
			button(cg, "openDetailGraph", open, "Open graph in tab", NeuUI.ButtonStyle.PRIMARY, hasGraph,
					click -> openResultGraph(result));
			button(cg, "copy", copy, "Copy", NeuUI.ButtonStyle.SECONDARY, true, click -> copyDetails());
			boolean legacyScript = !BenchmarkResultsStore.isAgentRun(viewedRun)
					&& !result.optString("response").isBlank();
			if (legacyScript) {
				button(cg, "replay", replay, replayArmed ? "Click again to run" : "Replay script",
						replayArmed ? NeuUI.ButtonStyle.DANGER_FILLED : NeuUI.ButtonStyle.SECONDARY, !isBusy(),
						click -> replayScript(result));
			}
			String message = detailMessage.isBlank() ? hasGraph ? "Opens a copy of the graph the agent built."
					: "This result kept no graph (saving was off, or it ran before the MCP agent)." : detailMessage;
			cg.setFont(NeuUI.smallFont());
			cg.setColor(MUTED);
			int messageRight = (legacyScript ? replay.x : copy.x) - 12;
			cg.drawString(NeuUI.fit(cg.getFontMetrics(), message, messageRight - card.x - 20), card.x + 20,
					NeuUI.baseline(cg.getFontMetrics(), buttonY + 17));
		} finally {
			cg.dispose();
		}
	}

	private List<Line> detailLines(int wrapWidth) {
		String key = System.identityHashCode(detailResult) + ":" + detailTab + ":" + wrapWidth;
		if (key.equals(detailCacheKey)) {
			return detailLines;
		}
		List<Line> lines = new ArrayList<>();
		switch (detailTab) {
		case SUMMARY -> summaryLines(lines, wrapWidth);
		case CASES -> caseLines(lines, wrapWidth);
		case AGENT -> transcriptLines(lines, wrapWidth);
		case PROMPT -> promptLines(lines, wrapWidth);
		case RAW -> {
			JSONObject raw = new JSONObject(detailResult.toString());
			JSONObject graph = raw.optJSONObject("final_graph");
			if (graph != null) {
				JSONArray nodes = graph.optJSONArray("nodes");
				raw.put("final_graph", "(" + (nodes == null ? 0 : nodes.length()) + " nodes; use Open graph)");
			}
			if (raw.has("transcript")) {
				raw.put("transcript", "(" + raw.getJSONArray("transcript").length() + " entries; see Transcript)");
			}
			mono(lines, raw.toString(2), TEXT, wrapWidth);
		}
		}
		detailLines = lines;
		detailCacheKey = key;
		return lines;
	}

	private void summaryLines(List<Line> lines, int width) {
		JSONObject result = detailResult;
		JSONObject run = viewedRun;
		heading(lines, "Result");
		field(lines, "Benchmark", result.optString("benchmark_id"), width);
		field(lines, "Domain", result.optString("domain"), width);
		field(lines, "Status", result.optString("status"), width);
		field(lines, "Strict result", BenchmarkScorer.isStrictPass(result) ? "PASS" : "FAIL", width);
		field(lines, "Score", String.format("%.1f / %.1f", result.optDouble("score"), result.optDouble("max_score", 100)),
				width);
		field(lines, "Duration", result.has("duration_ms") ? String.format("%,d ms", result.optLong("duration_ms"))
				: "Not recorded", width);
		if (result.has("tool_calls")) {
			field(lines, "Tool calls", result.optInt("tool_calls") + " (" + result.optInt("tool_errors") + " failed)",
					width);
		}
		field(lines, "Generated tokens", tokenText(result) + (result.has("token_count_scope")
				? " · estimated from the agent's visible text" : ""), width);
		if (run != null) {
			field(lines, "Model", modelDisplayName(run.optString("model", "Unknown")), width);
			field(lines, "Thinking", effortOf(run), width);
			field(lines, "Agent", BenchmarkResultsStore.isAgentRun(run) ? "MCP agent" : "Script-only generator (legacy)",
					width);
			field(lines, "Run started", run.optString("created_at", "Unknown").replace('T', ' '), width);
		}
		if (result.has("error")) {
			gap(lines);
			heading(lines, "Error");
			body(lines, result.optString("error"), NeuUI.DANGER, width);
		}
		gap(lines);
		heading(lines, "Rubric");
		JSONObject parts = result.optJSONObject("parts");
		if (parts == null) {
			body(lines, "No rubric breakdown is available.", MUTED, width);
			return;
		}
		for (String part : new String[] { "command_execution", "self_containment", "interface", "behavior" }) {
			JSONObject value = parts.optJSONObject(part);
			if (value == null) {
				continue;
			}
			String label = "command_execution".equals(part) ? "Agent run" : titleCase(part);
			boolean passed = value.optBoolean("passed");
			body(lines, (passed ? "✓  " : "✕  ") + label + "   "
					+ String.format("%.1f / %.1f", value.optDouble("score"), value.optDouble("max_score")),
					passed ? NeuUI.SUCCESS : NeuUI.DANGER, width);
			if (value.has("failure")) {
				body(lines, "    " + value.optString("failure"), MUTED, width);
			}
		}
	}

	private void caseLines(List<Line> lines, int width) {
		JSONObject benchmark = BenchmarkSuite.bundled().findById(detailResult.optString("benchmark_id"));
		if (benchmark == null) {
			body(lines, "This benchmark is no longer in the bundled suite.", MUTED, width);
			return;
		}
		JSONArray expected = benchmark.getJSONObject("verification").getJSONArray("cases");
		JSONObject parts = detailResult.optJSONObject("parts");
		JSONObject behavior = parts == null ? null : parts.optJSONObject("behavior");
		JSONArray actual = behavior == null ? null : behavior.optJSONArray("cases");
		for (int i = 0; i < expected.length(); i++) {
			JSONObject want = expected.getJSONObject(i);
			JSONObject got = actual != null && i < actual.length() ? actual.optJSONObject(i) : null;
			boolean passed = got != null && got.optBoolean("passed");
			body(lines, "Case " + (i + 1) + (got == null ? "   not evaluated" : passed ? "   ✓ pass" : "   ✕ fail"),
					got == null ? MUTED : passed ? NeuUI.SUCCESS : NeuUI.DANGER, width);
			mono(lines, "inputs    " + want.getJSONObject("inputs"), MUTED, width);
			mono(lines, "expected  " + want.getJSONObject("expected"), TEXT, width);
			if (got != null) {
				JSONObject actualOutputs = got.optJSONObject("actual");
				mono(lines, "actual    " + (actualOutputs == null ? "{}" : actualOutputs.toString()),
						passed ? TEXT : NeuUI.DANGER, width);
				JSONArray failures = got.optJSONArray("failures");
				if (failures != null && !failures.isEmpty()) {
					for (int f = 0; f < failures.length(); f++) {
						mono(lines, "          " + failures.opt(f), MUTED, width);
					}
				}
			}
			gap(lines);
		}
	}

	private void transcriptLines(List<Line> lines, int width) {
		JSONArray transcript = detailResult.optJSONArray("transcript");
		if (transcript == null) {
			String response = detailResult.optString("response");
			if (response.isBlank()) {
				body(lines, "No transcript was kept for this result.", MUTED, width);
			} else {
				heading(lines, "Generated Magic Hand script");
				mono(lines, response, TEXT, width);
			}
			return;
		}
		for (int i = 0; i < transcript.length(); i++) {
			JSONObject entry = transcript.optJSONObject(i);
			if (entry == null) {
				continue;
			}
			switch (entry.optString("type")) {
			case "text" -> body(lines, entry.optString("text").strip(), TEXT, width);
			case "tool_call" -> mono(lines, "→ " + entry.optString("tool") + "  " + entry.optString("arguments"),
					NeuUI.accent(), width);
			case "tool_result" -> mono(lines, "← " + entry.optString("tool") + "  " + entry.optString("result"),
					entry.optBoolean("error") ? NeuUI.DANGER : MUTED, width);
			case "status" -> body(lines, entry.optString("text"), DIM, width);
			default -> { }
			}
		}
		String reply = detailResult.optString("response");
		if (!reply.isBlank()) {
			gap(lines);
			heading(lines, "Final message");
			body(lines, reply, TEXT, width);
		}
	}

	private void promptLines(List<Line> lines, int width) {
		JSONObject benchmark = BenchmarkSuite.bundled().findById(detailResult.optString("benchmark_id"));
		if (benchmark == null) {
			body(lines, "This benchmark is no longer in the bundled suite.", MUTED, width);
			return;
		}
		body(lines, benchmark.optString("description"), MUTED, width);
		gap(lines);
		heading(lines, BenchmarkResultsStore.isAgentRun(viewedRun) ? "Request sent to the agent" : "Prompt");
		body(lines, BenchmarkResultsStore.isAgentRun(viewedRun) ? BenchmarkPrompts.agentPrompt(benchmark)
				: benchmark.optString("benchmark"), TEXT, width);
	}

	private void heading(List<Line> lines, String text) {
		lines.add(new Line(text.toUpperCase(Locale.ROOT), NeuUI.labelFont(), DIM, 24));
	}

	private void field(List<Line> lines, String label, String value, int width) {
		body(lines, label + ":  " + (value == null || value.isBlank() ? "—" : value), TEXT, width);
	}

	private void body(List<Line> lines, String text, Color color, int width) {
		Font font = NeuUI.bodyFont();
		for (String line : wrap(owner.getFontMetrics(font), text, width)) {
			lines.add(new Line(line, font, color, 21));
		}
	}

	private void mono(List<Line> lines, String text, Color color, int width) {
		for (String line : wrap(owner.getFontMetrics(MONO), text, width)) {
			lines.add(new Line(line, MONO, color, 17));
		}
	}

	private static void gap(List<Line> lines) {
		lines.add(new Line("", MONO, DIM, 12));
	}

	/** Word-wraps {@code text} to {@code width}, keeping its own line breaks and splitting long words. */
	static List<String> wrap(FontMetrics fm, String text, int width) {
		List<String> out = new ArrayList<>();
		for (String paragraph : (text == null ? "" : text).replace("\t", "    ").split("\r?\n", -1)) {
			if (fm.stringWidth(paragraph) <= width) {
				out.add(paragraph);
				continue;
			}
			StringBuilder line = new StringBuilder();
			int indentEnd = 0;
			while (indentEnd < paragraph.length() && paragraph.charAt(indentEnd) == ' ') {
				indentEnd++;
			}
			String indent = paragraph.substring(0, Math.min(indentEnd, 12));
			line.append(indent);
			for (String word : paragraph.substring(indentEnd).split(" ")) {
				String candidate = line.length() == indent.length() ? line + word : line + " " + word;
				if (fm.stringWidth(candidate) <= width) {
					line.setLength(0);
					line.append(candidate);
					continue;
				}
				if (line.length() > indent.length()) {
					out.add(line.toString());
					line.setLength(0);
					line.append(indent);
				}
				String rest = word;
				while (fm.stringWidth(indent + rest) > width && rest.length() > 1) {
					int cut = rest.length() - 1;
					while (cut > 1 && fm.stringWidth(indent + rest.substring(0, cut)) > width) {
						cut--;
					}
					out.add(indent + rest.substring(0, cut));
					rest = rest.substring(cut);
				}
				line.append(rest);
			}
			out.add(line.toString());
		}
		return out;
	}

	// Popup menu

	private void drawPopup(Graphics2D g) {
		Popup menu = popup;
		if (menu == null) {
			popupRect = null;
			return;
		}
		// Clicking anywhere outside the menu closes it.
		hit("popupBackdrop", new Rectangle(-4000, -4000, 8000 + width, 8000 + height), click -> popup = null, false);
		int rows = menu.labels.size();
		int popupHeight = Math.min(rows * POPUP_ROW + 8, 340);
		int popupWidth = Math.max(menu.anchor.width, 260);
		int x = Math.min(menu.anchor.x, width - PAD - popupWidth);
		int y = menu.anchor.y + menu.anchor.height + 6;
		if (y + popupHeight > height - 12) {
			y = Math.max(HEADER, menu.anchor.y - 6 - popupHeight);
		}
		Rectangle rect = new Rectangle(x, y, popupWidth, popupHeight);
		popupRect = rect;
		drawingPopup = true;
		Graphics2D pg = (Graphics2D) g.create();
		try {
			NeuUI.popIn(pg, rect, motion.glideFrom("popup:" + menu.key, 0f, 1f, 18f));
			NeuUI.popup(pg, rect);
			hit("popupBody", rect, click -> { }, false);
			Rectangle list = new Rectangle(rect.x + 4, rect.y + 4, rect.width - 8, rect.height - 8);
			int contentHeight = rows * POPUP_ROW;
			float maxScroll = Math.max(0, contentHeight - list.height);
			menu.scroll = Math.max(0, Math.min(maxScroll, menu.scroll));
			scrollArea(list, amount -> menu.scroll = Math.max(0, Math.min(maxScroll, menu.scroll - amount * POPUP_ROW)));
			pg.clip(list);
			for (int i = 0; i < rows; i++) {
				Rectangle row = new Rectangle(list.x, list.y + i * POPUP_ROW - Math.round(menu.scroll), list.width,
						POPUP_ROW - 2);
				if (row.y + row.height < list.y || row.y > list.y + list.height) {
					continue;
				}
				Rectangle visibleRow = row.intersection(list);
				int index = i;
				NeuUI.hoverFill(pg, row, hover("popupRow:" + menu.key + i, visibleRow));
				NeuUI.selection(pg, row, i == menu.selected ? 0.7f : 0f, false);
				pg.setFont(NeuUI.bodyFont());
				pg.setColor(i == menu.selected ? TEXT : NeuUI.mix(MUTED, TEXT, 0.6f));
				pg.drawString(NeuUI.fit(pg.getFontMetrics(), menu.labels.get(i), row.width - 20), row.x + 10,
						NeuUI.baseline(pg.getFontMetrics(), (float) row.getCenterY()));
				hit("popupRow:" + i, visibleRow, click -> {
					popup = null;
					menu.pick.accept(index);
				});
			}
			NeuUI.scrollThumb(g, list.x + list.width - 3, list.y, list.height, contentHeight, menu.scroll);
		} finally {
			pg.dispose();
			drawingPopup = false;
		}
	}

	// Controls

	private void cardTitle(Graphics2D g, String title, String help, int x, int y) {
		g.setFont(NeuUI.titleFont());
		g.setColor(TEXT);
		g.drawString(title, x, y);
		g.setFont(NeuUI.smallFont());
		g.setColor(MUTED);
		g.drawString(help, x, y + 20);
	}

	private void fieldLabel(Graphics2D g, String label, int x, int rowY) {
		g.setFont(NeuUI.buttonFont());
		g.setColor(TEXT);
		g.drawString(label, x, NeuUI.baseline(g.getFontMetrics(), rowY + 17));
	}

	private void dropdown(Graphics2D g, String key, Rectangle rect, String value, List<String> options,
			boolean enabled, IntConsumer pick) {
		boolean open = popup != null && popup.key.equals(key);
		float hover = enabled ? hover("dd:" + key, rect) : 0f;
		Graphics2D dg = (Graphics2D) g.create();
		try {
			if (!enabled) {
				NeuUI.fade(dg, NeuUI.currentAlpha(dg) * 0.5f);
			}
			NeuUI.input(dg, rect, motion.glide("ddOpen:" + key, open ? 1f : 0f, 20f), false);
			NeuUI.hoverFill(dg, rect, hover * 0.6f);
			dg.setFont(NeuUI.bodyFont());
			dg.setColor(value == null || value.isBlank() ? DIM : TEXT);
			dg.drawString(NeuUI.fit(dg.getFontMetrics(), value == null ? "" : value, rect.width - 40), rect.x + 12,
					NeuUI.baseline(dg.getFontMetrics(), (float) rect.getCenterY()));
			CARET_ICON.paintIcon(null, dg, rect.x + rect.width - 14 - CARET_ICON.getIconWidth(),
					(int) rect.getCenterY() - CARET_ICON.getIconHeight() / 2);
		} finally {
			dg.dispose();
		}
		if (enabled && !options.isEmpty()) {
			hit("dd:" + key, rect, click -> {
				if (open) {
					popup = null;
				} else {
					Popup menu = new Popup(key, rect, options, options.indexOf(value), pick);
					menu.scroll = Math.max(0, (menu.selected - 3) * POPUP_ROW);
					popup = menu;
				}
			});
		}
	}

	@FunctionalInterface
	private interface Step {
		void apply(int direction, boolean shift);
	}

	private void stepper(Graphics2D g, String key, Rectangle rect, String value, boolean enabled, Step step) {
		Graphics2D sg = (Graphics2D) g.create();
		try {
			if (!enabled) {
				NeuUI.fade(sg, NeuUI.currentAlpha(sg) * 0.5f);
			}
			NeuUI.input(sg, rect, 0f, false);
			sg.setFont(NeuUI.bodyFont());
			sg.setColor(TEXT);
			NeuUI.centerText(sg, NeuUI.fit(sg.getFontMetrics(), value, rect.width - 80), rect);
		} finally {
			sg.dispose();
		}
		Rectangle minus = new Rectangle(rect.x + 3, rect.y + 3, 30, rect.height - 6);
		Rectangle plus = new Rectangle(rect.x + rect.width - 33, rect.y + 3, 30, rect.height - 6);
		iconButton(g, key + ":minus", minus, MINUS_ICON, enabled, click -> step.apply(-1, click.shift()));
		iconButton(g, key + ":plus", plus, PLUS_ICON, enabled, click -> step.apply(1, click.shift()));
		if (enabled) {
			scrollArea(rect, amount -> step.apply(amount > 0 ? 1 : -1, false));
		}
	}

	private void checkRow(Graphics2D g, String key, Rectangle row, String label, boolean checked, boolean enabled,
			Runnable toggle) {
		float hover = enabled ? hover("check:" + key, row) : 0f;
		Graphics2D cg = (Graphics2D) g.create();
		try {
			if (!enabled) {
				NeuUI.fade(cg, NeuUI.currentAlpha(cg) * 0.5f);
			}
			NeuUI.hoverFill(cg, row, hover);
			NeuUI.checkbox(cg, new Rectangle(row.x + 6, row.y + (row.height - 18) / 2, 18, 18),
					motion.glide("checkOn:" + key, checked ? 1f : 0f, 22f), hover);
			cg.setFont(NeuUI.bodyFont());
			cg.setColor(TEXT);
			cg.drawString(label, row.x + 34, NeuUI.baseline(cg.getFontMetrics(), (float) row.getCenterY()));
		} finally {
			cg.dispose();
		}
		if (enabled) {
			hit("check:" + key, row, click -> toggle.run());
		}
	}

	private void button(Graphics2D g, String key, Rectangle rect, String label, NeuUI.ButtonStyle style,
			boolean enabled, Consumer<Click> action) {
		button(g, key, rect, label, null, style, enabled, action);
	}

	private void button(Graphics2D g, String key, Rectangle rect, String label, Icon icon, NeuUI.ButtonStyle style,
			boolean enabled, Consumer<Click> action) {
		NeuUI.button(g, rect, label, icon, style, enabled ? hover("btn:" + key, rect) : 0f, enabled);
		if (enabled) {
			hit("btn:" + key, rect, action);
		}
	}

	private void iconButton(Graphics2D g, String key, Rectangle rect, Icon icon, boolean enabled,
			Consumer<Click> action) {
		Graphics2D ig = (Graphics2D) g.create();
		try {
			if (!enabled) {
				NeuUI.fade(ig, NeuUI.currentAlpha(ig) * 0.35f);
			}
			NeuUI.button(ig, rect, null, icon, NeuUI.ButtonStyle.GHOST, enabled ? hover("icon:" + key, rect) : 0f,
					enabled);
		} finally {
			ig.dispose();
		}
		if (enabled) {
			hit("icon:" + key, rect, action);
		}
	}

	private float hover(Object key, Rectangle rect) {
		Point mouse = localMouse();
		boolean over = motion.interactive() && rect.contains(mouse)
				&& (drawingPopup || popupRect == null || !popupRect.contains(mouse));
		return motion.hover(key, over);
	}

	private void hit(String key, Rectangle rect, Consumer<Click> action) {
		hit(key, rect, action, true);
	}

	private void hit(String key, Rectangle rect, Consumer<Click> action, boolean hand) {
		if (buildingHits != null && rect != null && !rect.isEmpty()) {
			buildingHits.add(new Hit(key, new Rectangle(rect), action, hand));
		}
	}

	private void scrollArea(Rectangle rect, IntConsumer scroll) {
		if (buildingScrolls != null) {
			buildingScrolls.add(new ScrollArea(new Rectangle(rect), scroll));
		}
	}

	private Point localMouse() {
		Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
		return new Point((int) mouse.x, (int) mouse.y);
	}

	// Actions

	private void setModel(String value) {
		model = value;
		reasoning = AIChatDisplay.normalizeReasoningEffort(model, reasoning);
		persistWorkspace();
	}

	private List<String> reasoningChoices() {
		List<String> options = new ArrayList<>(
				Arrays.asList(AIChatDisplay.reasoningEffortOptions(AIChatDisplay.effortGroup(model))));
		if (reasoning != null && !options.contains(reasoning)) {
			options.add(reasoning);
		}
		return options;
	}

	private BenchmarkConfig editorConfig() {
		return new BenchmarkConfig(promptCount, timeoutSeconds, model, reasoning, shuffle, seed, stopOnFailure,
				saveResponses);
	}

	private void applyConfig(BenchmarkConfig config) {
		addModelChoice(config.model());
		model = config.model();
		reasoning = AIChatDisplay.normalizeReasoningEffort(config.model(), config.reasoningEffort());
		promptCount = bound(config.promptCount(), 1, suiteSize);
		timeoutSeconds = bound(config.timeoutSeconds(), 30, 3600);
		seed = config.seed();
		shuffle = config.shuffle();
		stopOnFailure = config.stopOnFailure();
		saveResponses = config.saveResponses();
	}

	private void persistWorkspace() {
		try {
			BenchmarkResultsStore.saveWorkspace(editorConfig(), List.copyOf(queue));
		} catch (RuntimeException error) {
			setStatus("Could not save benchmark settings: " + error.getMessage(), true);
		}
	}

	private void runCurrent() {
		if (isBusy()) {
			return;
		}
		if (!isAgentModel(model)) {
			setStatus("The MCP agent cannot run '" + model + "'. Pick an Anthropic, OpenAI, OpenRouter, Ollama or local model.",
					true);
			return;
		}
		queueStopRequested = false;
		persistWorkspace();
		startRun(editorConfig(), false);
	}

	private void stopRun() {
		queueStopRequested = queueRunning;
		stopping = true;
		runner.cancel();
		setStatus(queueRunning ? "Stopping the queue after the current prompt stops…"
				: "Stopping after the current prompt stops…", false);
	}

	private void startRun(BenchmarkConfig config, boolean queued) {
		closeDetails();
		displayedResults.clear();
		resultSelected = -1;
		resultScroll = 0;
		String effort = AIChatDisplay.normalizeReasoningEffort(config.model(), config.reasoningEffort());
		viewedRun = new JSONObject().put("model", config.model()).put("reasoning_effort", effort)
				.put("created_at", java.time.Instant.now().toString()).put("status", "running")
				.put("verification_mode", BenchmarkRunner.VERIFICATION_MODE)
				.put("settings", config.toJSON().put("effective_reasoning_effort", effort));
		runActive = true;
		stopping = false;
		progressDone = 0;
		progressTotal = config.promptCount();
		activity = "";
		headline = queued ? "Queue " + queuePosition + " / " + queueTotal : "Running";
		headlineColor = NeuUI.INFO;
		setStatus("Starting " + modelDisplayName(config.model()) + " · " + effort + "…", false);
		int queuedPosition = queuePosition;
		BenchmarkRunner.Listener listener = new BenchmarkRunner.Listener() {
			@Override
			public void onRunStarted(int total) {
				enqueue(() -> progressTotal = total);
			}

			@Override
			public void onPromptStarted(int index, int total, JSONObject benchmark) {
				String name = benchmark.optString("name");
				enqueue(() -> {
					activity = "";
					setStatus((queued ? "Queue " + queuedPosition + " / " + queueTotal + " · " : "") + "Prompt " + index
							+ " of " + total + ": " + name, false);
				});
			}

			@Override
			public McpAgent.Listener agentListener(JSONObject benchmark) {
				AIChatDisplay.Conversation chat = chatRenderer == null ? null : chatRenderer.newConversation();
				McpAgentChatListener shown = chat == null ? null : new McpAgentChatListener(chat, null);
				if (chat != null) {
					chat.addMessage(AIChatDisplay.ChatMessage.MessageRole.USER, BenchmarkPrompts.agentPrompt(benchmark));
					chat.setRunning(true);
				}
				String title = progressLabel(benchmark);
				LiveAgentListener live = new LiveAgentListener(chat, shown, line -> enqueue(() -> activity = line));
				enqueue(() -> {
					liveChat = chat;
					liveAgent = live;
					liveTitle = title;
					liveView.jumpToLatest();
				});
				return live;
			}

			@Override
			public void onPromptFinished(int index, int total, JSONObject result) {
				enqueue(() -> {
					LiveAgentListener live = liveAgent;
					if (live != null && live.chat() != null) {
						live.finish(result);
						// Keep what was shown live for this result's Agent tab.
						resultChats.put(result, live.chat());
					}
					progressDone = index;
					displayedResults.add(result);
					selectResult(displayedResults.size() - 1, true);
				});
			}

			@Override
			public void onRunFinished(JSONObject run) {
				enqueue(() -> handleRunFinished(config, queued, run));
			}

			@Override
			public void onRunFailed(Throwable error) {
				enqueue(() -> handleRunFailed(queued, error));
			}
		};
		try {
			runner.start(config, listener);
		} catch (RuntimeException error) {
			handleRunFailed(queued, error);
		}
	}

	private void handleRunFinished(BenchmarkConfig config, boolean queued, JSONObject run) {
		runActive = false;
		stopping = false;
		activity = "";
		refreshHistory(run);
		String summary = "Run " + run.optString("status").replace('_', ' ') + " · " + runSummary(run)
				+ (run.has("persistence_error") ? " · history could not be saved" : "");
		if (!queued) {
			setStatus(summary, run.has("persistence_error"));
			return;
		}
		boolean cancelled = "cancelled".equals(run.optString("status"));
		if (!cancelled) {
			consumeQueued(config);
		}
		if (queueStopRequested || cancelled) {
			finishQueue(summary + " · queue stopped; unfinished items were kept");
		} else if (pendingQueue.isEmpty()) {
			finishQueue(summary + " · queue complete (" + queueTotal + " / " + queueTotal + ")");
		} else {
			setStatus(summary + " · starting queue item " + (queuePosition + 1) + " of " + queueTotal, false);
			enqueue(this::startNextQueued);
		}
	}

	private void handleRunFailed(boolean queued, Throwable error) {
		runActive = false;
		stopping = false;
		activity = "";
		headline = "No score";
		headlineColor = MUTED;
		String message = "Benchmark failed: " + error.getMessage();
		if (queued) {
			finishQueue(message + " · queue halted; this item and the rest were kept");
		}
		setStatus(message, true);
	}

	private void addToQueue() {
		if (isBusy()) {
			return;
		}
		queue.add(editorConfig());
		queueSelected = queue.size() - 1;
		queueScroll = Float.MAX_VALUE;
		persistWorkspace();
		setStatus("Added to the queue (" + queue.size() + ").", false);
	}

	private void loadQueued(int index) {
		if (isBusy() || index < 0 || index >= queue.size()) {
			return;
		}
		applyConfig(queue.get(index));
		persistWorkspace();
		setStatus("Loaded queue item " + (index + 1) + " into the settings.", false);
	}

	private void removeQueued(int index) {
		if (isBusy() || index < 0 || index >= queue.size()) {
			return;
		}
		queue.remove(index);
		queueSelected = queue.isEmpty() ? -1 : Math.min(index, queue.size() - 1);
		persistWorkspace();
	}

	private void moveQueued(int index, int direction) {
		int to = index + direction;
		if (isBusy() || index < 0 || to < 0 || to >= queue.size()) {
			return;
		}
		queue.add(to, queue.remove(index));
		queueSelected = to;
		persistWorkspace();
	}

	private void clearQueue() {
		if (isBusy() || queue.isEmpty()) {
			return;
		}
		queue.clear();
		queueSelected = -1;
		persistWorkspace();
		setStatus("Cleared the queue.", false);
	}

	private void startQueue() {
		if (isBusy() || queue.isEmpty()) {
			return;
		}
		for (BenchmarkConfig config : queue) {
			if (!isAgentModel(config.model())) {
				setStatus("Queue item '" + config.model() + "' is not a model the MCP agent can run. Remove it first.",
						true);
				return;
			}
		}
		pendingQueue.clear();
		pendingQueue.addAll(queue);
		queueTotal = pendingQueue.size();
		queuePosition = 0;
		queueRunning = true;
		queueStopRequested = false;
		startNextQueued();
	}

	private void startNextQueued() {
		if (!queueRunning || queueStopRequested) {
			finishQueue("Queue stopped; unfinished items were kept.");
			return;
		}
		BenchmarkConfig config = pendingQueue.pollFirst();
		if (config == null) {
			finishQueue("Queue complete.");
			return;
		}
		queuePosition++;
		applyConfig(config);
		persistWorkspace();
		startRun(config, true);
	}

	private void consumeQueued(BenchmarkConfig config) {
		int index = queue.indexOf(config);
		if (index >= 0) {
			queue.remove(index);
			if (queueSelected >= queue.size()) {
				queueSelected = queue.size() - 1;
			}
		}
		persistWorkspace();
	}

	private void finishQueue(String message) {
		queueRunning = false;
		queueStopRequested = false;
		pendingQueue.clear();
		setStatus(message, false);
	}

	private void refreshHistory(JSONObject preferredRun) {
		store = BenchmarkResultsStore.load();
		passRates = BenchmarkResultsStore.latestPassRates(store);
		history.clear();
		JSONArray saved = store.optJSONArray("runs");
		if (saved != null) {
			for (int i = saved.length() - 1; i >= 0; i--) {
				JSONObject run = saved.optJSONObject(i);
				if (run != null) {
					history.add(run);
				}
			}
		}
		if (preferredRun != null) {
			history.removeIf(run -> preferredRun.optString("id").equals(run.optString("id")));
			history.add(0, preferredRun);
		}
		if (!history.isEmpty()) {
			viewRun(history.get(0));
		}
	}

	private void viewRun(JSONObject run) {
		closeDetails();
		viewedRun = run;
		displayedResults.clear();
		JSONArray results = run.optJSONArray("results");
		for (int i = 0; results != null && i < results.length(); i++) {
			JSONObject result = results.optJSONObject(i);
			if (result != null) {
				displayedResults.add(result);
			}
		}
		resultSelected = displayedResults.isEmpty() ? -1 : 0;
		resultScroll = 0;
		boolean passed = BenchmarkResultsStore.strictRunPassed(run);
		headline = String.format("%.1f%% pass", BenchmarkResultsStore.strictPassRate(run));
		headlineColor = passed ? NeuUI.SUCCESS : BenchmarkResultsStore.strictPassCount(run) > 0 ? NeuUI.WARNING
				: NeuUI.DANGER;
		if (!isBusy()) {
			setStatus(seriesDisplayName(BenchmarkResultsStore.seriesLabel(run)) + " · " + run.optString("created_at").replace('T', ' ')
					.replaceAll("\\.\\d+Z$", ""), false);
		}
	}

	private JSONObject selectedResult() {
		return resultSelected >= 0 && resultSelected < displayedResults.size() ? displayedResults.get(resultSelected)
				: null;
	}

	private void selectResult(int index, boolean reveal) {
		resultSelected = index;
		if (!reveal) {
			return;
		}
		float top = index * RESULT_ROW;
		if (top < resultScroll) {
			resultScroll = top;
		} else if (top + RESULT_ROW > resultScroll + resultViewHeight) {
			resultScroll = top + RESULT_ROW - resultViewHeight;
		}
	}

	private void openDetails(JSONObject result) {
		if (result == null) {
			return;
		}
		detailResult = result;
		detailScroll = 0;
		detailView.scrollToTop();
		detailMessage = "";
		replayArmed = false;
		detailCacheKey = "";
		detailChangedNanos = System.nanoTime();
	}

	private void closeDetails() {
		detailResult = null;
		replayArmed = false;
		detailCacheKey = "";
	}

	private void selectTab(DetailTab tab) {
		if (tab == detailTab) {
			return;
		}
		detailTab = tab;
		detailScroll = 0;
		detailView.scrollToTop();
	}

	private void copyDetails() {
		if (detailResult == null) {
			return;
		}
		StringBuilder text = new StringBuilder();
		List<Line> copied = detailLines;
		if (detailTab == DetailTab.AGENT) {
			copied = new ArrayList<>();
			transcriptLines(copied, Integer.MAX_VALUE / 4);
		}
		for (Line line : copied) {
			text.append(line.text()).append('\n');
		}
		try {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text.toString()), null);
			detailMessage = "Copied the " + detailTab.label.toLowerCase(Locale.ROOT) + " tab.";
		} catch (Exception error) {
			detailMessage = "Could not copy: " + error.getMessage();
		}
	}

	private void openResultGraph(JSONObject result) {
		JSONObject graph = result == null ? null : result.optJSONObject("final_graph");
		if (graph == null) {
			return;
		}
		String title = "Benchmark · " + result.optString("name", "result");
		// Off the draw lock: opening a tab waits on the event thread.
		SwingUtilities.invokeLater(() -> owner.openBenchmarkResultGraph(graph, title));
		hide();
	}

	/** Old script-only results can be replayed on the current graph; the first click arms it. */
	private void replayScript(JSONObject result) {
		if (!replayArmed) {
			replayArmed = true;
			detailMessage = "This edits the graph in the current tab. Click again to run it.";
			return;
		}
		replayArmed = false;
		detailMessage = "Magic Hand is running the script on the current graph…";
		owner.runBenchmarkMagicHandCode(result.optString("response"),
				message -> enqueue(() -> detailMessage = message));
	}

	private void setStatus(String text, boolean error) {
		status = text == null ? "" : text;
		statusError = error;
	}

	private void addModelChoice(String value) {
		if (isAgentModel(value) && !modelChoices.contains(value)) {
			modelChoices.add(value);
			modelLabels.add(modelDisplayName(value));
		}
	}

	/** Models the MCP agent can drive: "provider:model" for one of its providers. */
	static boolean isAgentModel(String model) {
		if (model == null) {
			return false;
		}
		int separator = model.indexOf(':');
		return separator > 0 && separator < model.length() - 1
				&& AGENT_PROVIDERS.contains(model.substring(0, separator).trim().toLowerCase(Locale.ROOT));
	}

	// Formatting

	/** Keep the stored series key intact for grouping and visibility preferences. */
	static String seriesDisplayName(String series) {
		int end = series.indexOf(" · ");
		return end < 0 ? modelDisplayName(series) : modelDisplayName(series.substring(0, end)) + series.substring(end);
	}

	private static String runLabel(JSONObject run) {
		String created = run.optString("created_at", "Unknown time").replace('T', ' ');
		if (created.length() > 16) {
			created = created.substring(0, 16);
		}
		return created + "  ·  " + seriesDisplayName(BenchmarkResultsStore.seriesLabel(run)) + "  ·  "
				+ String.format("%.0f%% pass", BenchmarkResultsStore.strictPassRate(run)) + "  ·  "
				+ BenchmarkResultsStore.strictPromptCount(run) + " prompts";
	}

	private static String runSummary(JSONObject run) {
		if (run == null) {
			return "Pick a model and press Run now. Each prompt gets a fresh graph in a temporary tab.";
		}
		String tokens = !run.has("total_generated_tokens") || run.isNull("total_generated_tokens")
				? "tokens unavailable"
				: (run.optBoolean("generated_tokens_estimated") ? "~" : "")
						+ String.format("%,d", run.optLong("total_generated_tokens")) + " tokens";
		return BenchmarkResultsStore.strictPassCount(run) + " passed of " + BenchmarkResultsStore.strictPromptCount(run)
				+ " · diagnostic score " + String.format("%.1f / 100", run.optDouble("score")) + " · " + tokens;
	}

	private static String queueDetail(BenchmarkConfig config) {
		return config.promptCount() + " prompts · " + durationText(config.timeoutSeconds()) + " each · "
				+ (config.shuffle() ? "seed " + config.seed() : "fixed order")
				+ (config.stopOnFailure() ? " · stop on failure" : "");
	}

	private static String statusLabel(JSONObject result) {
		String status = result.optString("status");
		return switch (status) {
		case "timeout" -> "TIMEOUT";
		case "cancelled" -> "STOPPED";
		case "error" -> "ERROR";
		default -> "FAIL";
		};
	}

	private static Color failureColor(JSONObject result) {
		return switch (result.optString("status")) {
		case "timeout", "cancelled" -> NeuUI.WARNING;
		default -> NeuUI.DANGER;
		};
	}

	private static String tokenText(JSONObject result) {
		if (!result.has("generated_tokens") || result.isNull("generated_tokens")) {
			return "—";
		}
		return (result.optBoolean("generated_tokens_estimated") ? "~" : "")
				+ String.format("%,d", result.optLong("generated_tokens"));
	}

	private static String durationText(int seconds) {
		if (seconds < 60) {
			return seconds + " s";
		}
		int minutes = seconds / 60;
		int rest = seconds % 60;
		return rest == 0 ? minutes + " min" : minutes + " min " + rest + " s";
	}

	private static String effortOf(JSONObject run) {
		String effort = run.optString("reasoning_effort");
		JSONObject settings = run.optJSONObject("settings");
		if (effort.isBlank() && settings != null) {
			effort = settings.optString("effective_reasoning_effort", settings.optString("reasoning_effort"));
		}
		return effort.isBlank() ? "unspecified" : effort;
	}

	private static String shortSeries(String series) {
		String value = series.contains(":") ? series.substring(series.indexOf(':') + 1) : series;
		return value;
	}

	private static String titleCase(String value) {
		StringBuilder out = new StringBuilder();
		for (String word : value.split("_")) {
			if (!out.isEmpty()) {
				out.append(' ');
			}
			out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
		}
		return out.toString();
	}

	private static int bound(int value, int minimum, int maximum) {
		return Math.max(minimum, Math.min(maximum, value));
	}
}
