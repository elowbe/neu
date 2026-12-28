package com.neoloom.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.io.File;
import java.nio.file.Path;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.prefs.Preferences;

import javax.imageio.ImageIO;
import javax.swing.Icon;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.FileDropTarget;
import com.jinteractive.gui.neo.chat.ChatMedia;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.LoomSettings;
import com.loom.graph.nodes.OllamaListModelsNode;
import com.neoloom.gui.AIChatDisplay.ChatMessage.MessageType;
import com.neoloom.gui.callbacks.AIChatCallback;
import com.neoloom.gui.callbacks.ConfirmCallback;
import com.jinteractive.gui.neo.HostDialogs;
import com.neoloom.gui.callbacks.TextInputCallback;
import com.neoloom.main.Neu;
import com.neoloom.mcp.AgentSession;
import com.neoloom.mcp.ClaudeConfigProfile;
import com.neoloom.mcp.LocalMcpAgent;

import jiconfont.IconCode;
import jiconfont.icons.font_awesome.FontAwesome;

/**
 * The AI agent chat panel, drawn like a modern agent chat (Claude Code, Codex).
 *
 * Messages: user turns as right-aligned bubbles, assistant replies as markdown
 * (code blocks, lists, inline code, links), tool calls as compact rows that
 * expand on click, and errors as cards. The view follows new output while it is
 * scrolled to the bottom and shows a "jump to latest" pill otherwise.
 *
 * Composer: grows with its text up to {@link #MAX_INPUT_LINES} lines, word
 * wraps, supports mouse and keyboard selection, undo/redo, word navigation,
 * {@code @} mentions of Neu projects (shown as badges, with suggestions while
 * typing) and {@code /} commands.
 *
 * Keys: Enter sends, Shift+Enter adds a line, Esc dismisses / clears,
 * Up at the first line recalls earlier messages, Cmd/Ctrl+Z undoes, Cmd/Ctrl+L
 * clears the chat.
 */
public class AIChatDisplay extends Display implements KeyListener, MouseListener, ValuableDisplay, FileDropTarget {
	private static final long serialVersionUID = 1L;

	// Layout
	private static final int PADDING = 16;
	/** Header row (identity, new chat), the same height as the project panel's header. */
	private static final int HEADER_ROW = TabBarDisplay.HEIGHT;
	/** Control bar under the header: model, thinking level and Claude profile pickers. */
	private static final int CONTROL_BAR = 40;
	private static final int TOOLBAR_HEIGHT = HEADER_ROW + CONTROL_BAR;
	private static final int SECTION_GAP = 10;
	private static final int MIN_HEIGHT = 400;
	private static final int MIN_WIDTH = 440;
	/** Width the panel opens at until the user drags its left edge. */
	public static final int DEFAULT_PANEL_WIDTH = 625;
	public static final int MAX_PANEL_WIDTH = 1400;
	/** How wide the grab strip on the left edge is. */
	private static final int RESIZE_GRAB = 6;
	private static final Cursor RESIZE_CURSOR = Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR);
	private static final int CORNER_RADIUS = 12;
	private static final int CHAT_PAD_X = 10;
	private static final int CHAT_PAD_TOP = 12;
	private static final int CHAT_PAD_BOTTOM = 16;
	private static final int SCROLLBAR_ROOM = 8;
	private static final int GUTTER = 20;
	private static final int SUBAGENT_MAX_HEIGHT = 360;
	private static final int LOG_PAD = 8;
	private static final int LOG_RAIL = 14;
	private static final int MESSAGE_GAP = 18;
	private static final int TOOL_GAP = 4;
	private static final int STATUS_GAP = 10;
	private static final int USER_PAD_X = 12;
	private static final int USER_PAD_Y = 9;
	private static final int CARD_PAD = 12;
	private static final int INPUT_PAD_X = 14;
	private static final int INPUT_PAD_TOP = 12;
	private static final int ACTION_ROW = 30;
	private static final int ACTION_BUTTON = 28;
	private static final int MAX_INPUT_LINES = 8;
	private static final int CODE_LINE_CAP = 24;
	private static final int SUGGESTION_ROWS = 7;
	private static final int SUGGESTION_ROW_HEIGHT = 28;
	private static final float SCROLL_STEP = 48f;
	private static final int ATTACH_THUMB = 48;
	private static final int MESSAGE_THUMB = 96;
	private static final int THUMB_GAP = 8;
	private static final int THUMB_MAX_SIDE = 360;
	private static final int MAX_ATTACHMENTS = 10;
	private static final int FILE_CARD_HEIGHT = 52;

	// Colors (dark theme, Neu accent)
	private static final Color BACKGROUND_COLOR = Colors.black;
	private static final Color CHAT_BACKGROUND = Colors.black;
	private static final Color INPUT_BACKGROUND = new Color(0x1C1C20);
	private static final Color COMPOSER_BACKGROUND = new Color(0x0B0B0D);
	private static final Color TEXT_COLOR = NeuUI.TEXT;
	private static final Color SECONDARY_TEXT = NeuUI.MUTED;
	private static final Color FAINT_TEXT = NeuUI.DIM;
	private static final Color USER_MESSAGE_BG = new Color(0x1158A6);
	private static final Color ASSISTANT_MESSAGE_BG = new Color(0x1C1C20);
	private static final Color SYSTEM_MESSAGE_BG = new Color(0x1A2C3D);
	private static final Color USER_BUBBLE = new Color(0x141417);
	private static final Color USER_BUBBLE_BORDER = new Color(0x2A2A30);
	private static final Color SELECTION_COLOR = new Color(0x264F78);
	private static final Color TYPING_INDICATOR = NeuUI.INFO;
	private static final Color ERROR_COLOR = NeuUI.DANGER;
	private static final Color ERROR_CARD = new Color(0x1F0F12);
	private static final Color SUCCESS_COLOR = NeuUI.SUCCESS;
	private static final Color BUTTON_HOVER = new Color(0x2A2A30);
	private static final Color ROW_HOVER = new Color(0x111114);
	private static final Color SEND_BUTTON_COLOR = new Color(0x238636);
	private static final Color SEND_BUTTON_HOVER = new Color(0x2EA043);
	private static final Color CLEAR_BUTTON_COLOR = new Color(0xDA3633);
	private static final Color MENTION_TEXT = new Color(0xFFB3C9);
	private static final Color MENTION_QUERY = new Color(0xFF8FB1);

	private static final Cursor TEXT_CURSOR = new Cursor(Cursor.TEXT_CURSOR);
	private static final Cursor HAND_CURSOR = new Cursor(Cursor.HAND_CURSOR);
	private static final Cursor DEFAULT_CURSOR = Cursor.getDefaultCursor();

	private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("h:mm a");
	private static final DateTimeFormatter SNIP_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

	// Each CLI has a different effort contract. Keep these provider-specific so a
	// value selected for one CLI can never be forwarded unchanged to the other.
	private static final String[] CODEX_REASONING_EFFORT_OPTIONS = { "none", "low", "medium", "high", "xhigh",
			"max" };
	private static final String[] CLAUDE_REASONING_EFFORT_OPTIONS = { "low", "medium", "high", "xhigh", "max" };
	private static final String[] LOCAL_REASONING_EFFORT_OPTIONS = { "off", "on", "low", "medium", "high" };

	/** How a message is drawn. */
	private enum Kind {
		USER, ASSISTANT, THINKING, TOOL, STATUS, ERROR, INTERACTIVE, SUBAGENT
	}

	/** Commands offered when the input starts with '/'. */
	private enum SlashCommand {
		NEW("new", "Start a new chat"), STOP("stop", "Stop the running agent"), MODEL("model", "Choose a model"),
		COPY("copy", "Copy the last response"), SNIP("snip", "Snip part of the window and attach it (or drop files in)"),
		HELP("help", "Show tips and shortcuts");

		final String name;
		final String description;

		SlashCommand(String name, String description) {
			this.name = name;
			this.description = description;
		}
	}

	private record Suggestion(NeuFileMentions.Entry file, SlashCommand command) {
	}

	private record MessageBox(ChatMessage message, Rectangle bounds) {
	}

	/**
	 * One row of the transcript: a message, or (when {@code message} is null) the
	 * header of a run of tool calls, whose expanded state lives on {@code head}.
	 */
	private record Row(ChatMessage message, ChatMessage head, int tools, int thoughts, ChatMessage latest) {
		boolean isGroupHeader() {
			return message == null;
		}
	}

	private record InputSnapshot(String text, int line, int column) {
	}

	private static final String HIT_TOOL = "tool";
	private static final String HIT_ACCESS = "subagent-access";
	private static final String HIT_SUBAGENT = "subagent";
	private static final String HIT_STOP_CHILD = "stop-subagent";
	private static final String HIT_GROUP = "group";
	private static final String HIT_CHIP = "chip";
	private static final String HIT_JUMP = "jump";
	private static final String HIT_IMAGE = "image";

	private static final String[] STARTER_PROMPTS = { "Explain what this graph does",
			"Find and fix problems in this graph", "Add a node that resizes the output image" };

	// Components
	private String label;
	private ChatMarkdown.Theme theme;
	private final NeuFileMentions mentions = NeuFileMentions.shared();
	/** The conversation on screen; {@link #messages} is its message list. */
	private Conversation conversation;
	private List<ChatMessage> messages;

	// Chat scrolling: the message list's area and scroll state
	private final ChatViewport view = new ChatViewport();
	private ChatViewport draggedViewport;
	private int scrollDragStartY;
	private float scrollDragStartPos;

	// Text input
	private List<String> inputLines;
	private int cursorLine = 0;
	private int cursorColumn = 0;
	private boolean cursorBlink = true;
	private float cursorTimer = 0;
	private boolean hasInputSelection = false;
	private int selectionStartLine = -1;
	private int selectionStartColumn = -1;
	private int selectionEndLine = -1;
	private int selectionEndColumn = -1;
	private int stickyCaretX = -1;
	private boolean caretScrollPending;
	private final Deque<InputSnapshot> undoStack = new ArrayDeque<>();
	private final Deque<InputSnapshot> redoStack = new ArrayDeque<>();
	private boolean lastEditWasTyping;
	private long lastTypingAt;

	// Input area scrolling
	private int inputScrollOffset = 0;
	private int maxInputScrollOffset = 0;
	private FontMetrics inputFm;
	private int inputWrapWidth = 400;

	// Message history navigation
	private List<String> messageHistory;
	private int historyIndex = -1;
	private String currentInputBackup = "";

	// Interaction
	private boolean isDragging = false;
	private int dragAnchorLine;
	private int dragAnchorColumn;
	private boolean lastMouseDownInInput;
	private boolean shiftHeld;
	private JPopupMenu contextMenu;
	private JMenuItem copyMessageItem;
	private ChatMessage contextMessage;

	// Frame state, rebuilt on every draw and read by mouse handling
	private volatile List<ChatMarkdown.Hit> frameHits = List.of();
	private volatile List<MessageBox> frameBoxes = List.of();
	private Rectangle toolbarRect = new Rectangle();
	private Rectangle composerRect = new Rectangle();
	private Rectangle inputTextRect = new Rectangle();

	// Suggestions popup (@ projects, / commands)
	private boolean suggestionsOpen;
	private boolean suggestingCommands;
	private int suggestionAnchorLine = -1;
	private int suggestionAnchorColumn = -1;
	private String suggestionQuery = "";
	private List<Suggestion> suggestions = List.of();
	private int suggestionIndex;
	private int suggestionScroll;
	private boolean suggestionsStale;
	private int dismissedAnchorLine = -1;
	private int dismissedAnchorColumn = -1;
	private Rectangle suggestionRect;
	private final List<Rectangle> suggestionRowBounds = new ArrayList<>();
	private Point lastMouse = new Point();

	// Snips attached to the next message, and thumbnails of every snip on screen
	/** The draft's snips: the on-screen conversation's list, so each tab keeps its own. */
	private List<File> attachments;
	private final List<Rectangle> attachmentBounds = new ArrayList<>();
	private final List<Rectangle> attachmentRemoveBounds = new ArrayList<>();
	private final Rectangle snipButton = new Rectangle();
	private volatile boolean snipping;
	private final Map<File, BufferedImage> thumbnails = new ConcurrentHashMap<>();
	/** Snips whose thumbnail load has started; never retried, so a broken file is not read every frame. */
	private final Set<File> thumbnailsRequested = ConcurrentHashMap.newKeySet();
	private final Set<File> thumbnailsFailed = ConcurrentHashMap.newKeySet();
	/** True while files are dragged over the panel, from the OS or the project panel. */
	private volatile boolean dropHover;

	// Toast
	private volatile String toastText;
	private volatile long toastUntil;

	// UI Buttons
	private Rectangle modelButton;
	private final Rectangle subagentButton = new Rectangle();
	/** Empty follows the parent. An explicit model stays pinned even while its server is offline. */
	private String subagentModel = "";
	private boolean choosingSubagent;
	private Rectangle claudeConfigButton;
	private final Rectangle thinkingButton = new Rectangle();
	private Rectangle newChatButton;
	private Rectangle sendButton;
	private Rectangle stopButton;
	private boolean claudeConfigButtonHovered = false;
	private boolean modelButtonHovered = false;
	private String selectedModel = "openai:gpt-6.1-sol";
	// Provider -> models (rendered grouped in dropdown). Order preserved via
	// LinkedHashMap
	private Map<String, List<String>> providerModels = new LinkedHashMap<>();
	// Back-compat flattened list of models ("provider:model"). Keep updated when
	// providerModels changes
	private List<String> availableModels = new ArrayList<>();

	private boolean modelDropdownOpen = false;
	// Dropdown scrolling state
	private int dropdownScrollOffset = 0;
	private int maxDropdownScrollOffset = 0;
	private Rectangle modelDropdownRect; // viewport rect for dropdown

	private record ModelItem(Rectangle bounds, String id) {}

	private final List<ModelItem> modelDropdownItems = new ArrayList<>();

	// Thinking level per effort group ("openai", "anthropic", "local"); set from
	// the AI settings page.
	private final Map<String, String> reasoningEffortByGroup = new LinkedHashMap<>();
	private boolean thinkingDropdownOpen = false;
	private final List<Rectangle> thinkingDropdownItemBounds = new ArrayList<>();

	// Claude Code config dirs (CLAUDE_CONFIG_DIR). DEFAULT is always first.
	private List<ClaudeConfigProfile> claudeConfigProfiles = List.of(ClaudeConfigProfile.DEFAULT);
	private String selectedClaudeConfigId = ClaudeConfigProfile.DEFAULT.id();
	private boolean claudeConfigDropdownOpen = false;
	private final List<Rectangle> claudeConfigDropdownItemBounds = new ArrayList<>();

	// Callbacks for AI integration
	public AIChatCallback callback;

	// State
	private boolean destroyed = false;
	private int width = 700;
	private int height = 500;
	/** The width the user picked by dragging the left edge; the host may show less on a small window. */
	private int panelWidth = DEFAULT_PANEL_WIDTH;
	private volatile boolean panelOpen;
	private float shownWidth;
	private boolean resizing;
	private float resizeGlow;

	// Countdown completion callback (similar spirit to ConfirmCallback)
	public interface CountdownCallback {
		void onComplete();
	}

	/** One independent log. Only its header belongs to the parent conversation. */
	static final class SubagentLog {
		final ChatMessage header;
		final int id;
		final String model, summary;
		final Conversation transcript;
		final ChatViewport viewport = new ChatViewport();
		// Older saved chats did not record a grant. Never infer it from today's settings.
		final Map<String, List<String>> access;
		final int toolCount;
		final ChatViewport accessView = new ChatViewport();
		boolean showingAccess;
		private ChatMessage accessMessage;
		private final long started = System.nanoTime();
		private volatile long duration;
		private volatile Runnable stop;

		SubagentLog(ChatMessage header, int id, String model, Conversation transcript, Runnable stop, long duration,
				Map<String, List<String>> access) {
			this.access = access;
			toolCount = access == null ? 0 : access.values().stream().mapToInt(List::size).sum();
			accessView.scrollToTop();
			this.header = header;
			this.id = id;
			this.model = model;
			this.transcript = transcript;
			this.stop = stop;
			this.duration = duration;
			summary = transcript.messages.isEmpty() ? "" : transcript.messages.getFirst().content.strip().replaceAll("\\s+", " ");
		}

		List<ChatMessage> visibleMessages() {
			if (!showingAccess) return List.copyOf(transcript.messages);
			if (accessMessage == null) {
				StringBuilder text = new StringBuilder();
				if (access.isEmpty()) text.append("No MCP tools are available to this subagent.");
				access.forEach((server, names) -> {
					if (!text.isEmpty()) text.append("\n\n");
					text.append("**").append(server).append("** · ").append(names.size());
					for (String tool : names) text.append("\n`").append(tool).append("`");
				});
				accessMessage = new ChatMessage(header.id + "_access", ChatMessage.MessageRole.SYSTEM, text.toString());
				accessMessage.exportable = false;
			}
			return List.of(accessMessage);
		}

		long elapsedMillis() {
			long fixed = duration;
			return fixed < 0 ? (System.nanoTime() - started) / 1_000_000 : fixed;
		}

		synchronized void requestStop() {
			if (stop == null) return;
			Thread.ofVirtual().name("Stop subagent " + id).start(stop);
			stop = null;
		}

		synchronized void finish(ChatMessage.MessageState state) {
			duration = elapsedMillis();
			stop = null;
			header.setState(state);
		}
	}

	/**
	 * A chat message. Rendering state (its laid-out text, whether its details are
	 * expanded) lives here too so it survives scrolling and tab switches.
	 */
	public static class ChatMessage {
		public boolean exportable = true;

		public enum MessageType {
			TEXT, CONFIRM, ASK, COUNTDOWN
		}

		public enum MessageRole {
			USER("You", USER_MESSAGE_BG), ASSISTANT("AI", ASSISTANT_MESSAGE_BG), SYSTEM("System", SYSTEM_MESSAGE_BG);

			public final String displayName;
			public final Color backgroundColor;

			MessageRole(String displayName, Color backgroundColor) {
				this.displayName = displayName;
				this.backgroundColor = backgroundColor;
			}
		}

		public enum MessageState {
			SENDING, STREAMING, COMPLETE, ERROR, CANCELLED, WAITING
		}

		private String id;
		private MessageRole role;
		private volatile String content;
		private volatile String displayContent; // Content with markdown stripped
		private volatile MessageState state;
		private long timestamp;
		private String metadata;
		private boolean isSelected = false;
		private volatile int version;
		/** Snips the user attached to this message. */
		private volatile List<File> images = List.of();

		// Interactive message support
		private MessageType type = MessageType.TEXT;
		private ConfirmCallback confirmCallback;
		private TextInputCallback askCallback;
		private CountdownCallback countdownCallback;
		private Rectangle confirmButtonBounds;
		private Rectangle cancelButtonBounds;
		private boolean confirmHandled = false;
		private boolean askHandled = false;

		// Countdown specifics
		private long countdownDurationMs = 0L;
		private long countdownStartTimeMs = 0L;

		// Streaming decrypt animation support
		private volatile long lastContentUpdateTime = System.currentTimeMillis();
		private static final int STREAM_DECRYPT_WINDOW = 18; // number of trailing characters to obfuscate briefly
		private static final int STREAM_DECRYPT_SPEED_MS_PER_CHAR = 50; // lower is faster reveal

		// Rendering state
		private boolean expanded;
		volatile ToolDetails.Result toolResult;
		volatile String toolInput;
		SubagentLog subagent;
		private ToolDetails details;
		private ToolDetails.Result renderedResult;
		private int detailsVersion = -1;
		/** Set on the first message of a run of tool calls: the whole run is shown. */
		private boolean groupExpanded;
		private ChatMarkdown.Layout layout;
		private int layoutVersion = -1;
		private int layoutWidth = -1;
		private boolean layoutExpanded;
		private Kind layoutKind;

		public ChatMessage(String id, MessageRole role, String content) {
			this(id, role, content, MessageState.COMPLETE);
		}

		public ChatMessage(String id, MessageRole role, String content, MessageState state) {
			this.id = id;
			this.role = role;
			this.content = content != null ? content : "";
			this.state = state;
			this.timestamp = System.currentTimeMillis();
			this.metadata = "";
			processContent();
		}

		public static ChatMessage createConfirmMessage(String id, MessageRole role, String content,
				ConfirmCallback callback) {
			ChatMessage msg = new ChatMessage(id, role, content, MessageState.WAITING);
			msg.type = MessageType.CONFIRM;
			msg.confirmCallback = callback;
			return msg;
		}

		public static ChatMessage createAskMessage(String id, MessageRole role, String content,
				TextInputCallback callback) {
			ChatMessage msg = new ChatMessage(id, role, content, MessageState.WAITING);
			msg.type = MessageType.ASK;
			msg.askCallback = callback;
			return msg;
		}

		public static ChatMessage createCountdownMessage(String id, MessageRole role, String content, long durationMs,
				CountdownCallback callback) {
			ChatMessage msg = new ChatMessage(id, role, content, MessageState.WAITING);
			msg.type = MessageType.COUNTDOWN;
			msg.countdownDurationMs = Math.max(0L, durationMs);
			msg.countdownStartTimeMs = System.currentTimeMillis();
			msg.countdownCallback = callback;
			// countdown messages generally not exportable as chat text
			msg.exportable = false;
			return msg;
		}

		private void processContent() {
			displayContent = stripMarkdown(content);
			version++;
		}

		private String stripMarkdown(String text) {
			if (text == null)
				return "";

			// Remove code blocks
			text = text.replaceAll("```[\\s\\S]*?```", "");
			text = text.replaceAll("`([^`]+)`", "$1");

			// Remove headers
			text = text.replaceAll("^#{1,6}\\s+", "");
			text = text.replaceAll("\\n#{1,6}\\s+", "\n");

			// Remove bold/italic
			text = text.replaceAll("\\*\\*([^*]+)\\*\\*", "$1");
			text = text.replaceAll("\\*([^*]+)\\*", "$1");
			text = text.replaceAll("__([^_]+)__", "$1");
			text = text.replaceAll("_([^_]+)_", "$1");

			// Remove lists markers
			text = text.replaceAll("^[-*+]\\s+", "");
			text = text.replaceAll("\\n[-*+]\\s+", "\n");
			text = text.replaceAll("^\\d+\\.\\s+", "");
			text = text.replaceAll("\\n\\d+\\.\\s+", "\n");

			// Replace links with just the text
			text = text.replaceAll("\\[([^\\]]+)\\]\\([^\\)]+\\)", "$1");

			// Clean up extra whitespace
			text = text.replaceAll("\\n{3,}", "\n\n");

			return text.trim();
		}

		/** True for the tool-call lines McpAgentChatListener writes ("Tool: name\n..."). */
		/** The model's reasoning: drawn as a collapsible row, never exported as chat context. */
		volatile boolean thinking;

		public boolean isThinking() {
			return thinking;
		}

		boolean isToolCall() {
			return role == MessageRole.SYSTEM && type == MessageType.TEXT && content.startsWith("Tool: ");
		}

		// Getters and setters
		public String getId() {
			return id;
		}

		public MessageRole getRole() {
			return role;
		}

		public String getContent() {
			return content;
		}

		public String getDisplayContent() {
			return displayContent;
		}

		public MessageState getState() {
			return state;
		}

		public long getTimestamp() {
			return timestamp;
		}

		public String getMetadata() {
			return metadata;
		}

		public boolean isSelected() {
			return isSelected;
		}

		public void setContent(String content) {
			this.content = content != null ? content : "";
			processContent();
			this.lastContentUpdateTime = System.currentTimeMillis();
		}

		public void setState(MessageState state) {
			this.state = state;
		}

		public void setMetadata(String metadata) {
			this.metadata = metadata != null ? metadata : "";
		}

		public void setSelected(boolean selected) {
			this.isSelected = selected;
		}

		public List<File> getImages() {
			return images;
		}

		public void setImages(List<File> images) {
			this.images = images == null ? List.of() : List.copyOf(images);
		}

		public void appendContent(String additionalContent) {
			if (additionalContent != null) {
				this.content += additionalContent;
				processContent();
				this.lastContentUpdateTime = System.currentTimeMillis();
			}
		}
	}

	public AIChatDisplay(GraphicsPanel graphicsPanel, String label, int width, int height, Font baseFont) {
		super(graphicsPanel, graphicsPanel.getCamera(3), new Box(0, 0, width, height));
		visible = false;
		this.label = label;
		this.width = Math.max(MIN_WIDTH, width);
		this.height = Math.max(MIN_HEIGHT, height);
		this.conversation = new Conversation(this);
		this.messages = conversation.messages;
		this.attachments = conversation.draftImages;
		this.inputLines = new ArrayList<>();
		this.inputLines.add("");
		this.messageHistory = new ArrayList<>();
		this.historyIndex = -1;
		this.currentInputBackup = "";

		// Initialize default provider/model lists
		initializeDefaultProviders();

		// Initialize UI buttons
		this.modelButton = new Rectangle();
		this.claudeConfigButton = new Rectangle();
		this.newChatButton = new Rectangle();
		this.sendButton = new Rectangle();
		this.stopButton = new Rectangle();

		bounds.size.x = this.width;
		bounds.size.y = this.height;

		graphicsPanel.addKeyListener(this);
		graphicsPanel.addMouseListener(this);
		focusable = true;

		setupContextMenu();
		mentions.refresh();
	}

	private void initializeDefaultProviders() {
		// Preserve insertion order in dropdown
		providerModels.clear();
		// openai runs through the Codex CLI and anthropic through the Claude Code CLI,
		// so these have to be slugs those CLIs still serve.
		providerModels.put("openai",
				Arrays.asList("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.1-terra", "gpt-6.1-sol", "gpt-6-astra",
						"gpt-6-sol", "gpt-6-luna", "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna"));
		providerModels.put("anthropic",
				Arrays.asList("claude-opus-5-6", "claude-sonnet-5-6", "claude-opus-5-5",
						"claude-fable-5-2", "claude-fable-5-1", "claude-sonnet-5-5",
						"claude-haiku-5-5", "claude-opus-5", "claude-fable-5", "claude-sonnet-5", "claude-haiku-4-5"));
		// Models Neu runs itself, with no server: LFM3 through the System One worker.
		providerModels.put(LocalMcpAgent.PROVIDER, Arrays.asList(LocalMcpAgent.LFM3_TEXT));

		// Ollama: initially empty; will auto-populate from local Ollama
		providerModels.put("ollama", new ArrayList<>());
		rebuildAvailableModels();
		if (!availableModels.isEmpty()) {
			selectedModel = availableModels.get(0);
		}
		restoreSavedModel();
		String child = savedModel(SUBAGENT_MODEL_KEY);
		if (child != null) subagentModel = child;
		// Auto-populate Ollama models in background
		refreshOllamaModelsAsync();
	}

	private static final String SELECTED_MODEL_KEY = "selectedModel";
	private static final String SUBAGENT_MODEL_KEY = "subagentModel";

	private static Preferences preferences() {
		return Preferences.userRoot().node("com/neoloom/aichat");
	}

	/** The model last picked in the selector, or null. */
	private static String savedModel(String key) {
		try {
			String saved = preferences().get(key, null);
			return saved == null || saved.isBlank() ? null : saved;
		} catch (Exception e) {
			return null;
		}
	}

	private static void saveModel(String key, String model) {
		try {
			preferences().put(key, model);
			preferences().flush();
		} catch (Exception e) {
			// Preferences unavailable: the choice just won't persist
		}
	}

	/** Selects the saved model if it is currently available. */
	private boolean restoreSavedModel() {
		String saved = savedModel(SELECTED_MODEL_KEY);
		if (saved != null && availableModels.contains(saved)) {
			selectedModel = saved;
			return true;
		}
		return false;
	}

	/**
	 * Picks a fallback when the selection disappears from the list, without
	 * overwriting the saved choice (e.g. an Ollama model while Ollama is down).
	 */
	private void ensureSelectionAvailable() {
		if (!availableModels.contains(selectedModel) && !restoreSavedModel() && !availableModels.isEmpty()) {
			selectedModel = availableModels.get(0);
		}
	}

	private void rebuildAvailableModels() {
		availableModels.clear();
		for (Map.Entry<String, List<String>> e : providerModels.entrySet()) {
			String provider = e.getKey();
			for (String model : e.getValue()) {
				availableModels.add(provider + ":" + model);
			}
		}
	}

	private void setupContextMenu() {
		contextMenu = new JPopupMenu();

		copyMessageItem = new JMenuItem("Copy Message");
		copyMessageItem.addActionListener(e -> {
			if (contextMessage != null) {
				copyToClipboard(contextMessage.getContent());
				showToast("Copied message");
			}
		});
		contextMenu.add(copyMessageItem);
		contextMenu.addSeparator();

		JMenuItem copyItem = new JMenuItem("Copy");
		copyItem.addActionListener(e -> copySelectedText());
		contextMenu.add(copyItem);

		JMenuItem pasteItem = new JMenuItem("Paste");
		pasteItem.addActionListener(e -> pasteText());
		contextMenu.add(pasteItem);

		JMenuItem clearInputItem = new JMenuItem("Clear Input");
		clearInputItem.addActionListener(e -> clearInput());
		contextMenu.add(clearInputItem);

		contextMenu.addSeparator();

		JMenuItem clearChatItem = new JMenuItem("Clear Chat");
		clearChatItem.addActionListener(e -> requestNewChat());
		contextMenu.add(clearChatItem);

		contextMenu.addSeparator();

		JMenuItem selectAllItem = new JMenuItem("Select All");
		selectAllItem.addActionListener(e -> selectAllInput());
		contextMenu.add(selectAllItem);
	}

	// ------------------------------------------------------------------
	// Drawing
	// ------------------------------------------------------------------

	@Override
	public void draw(Graphics2D g2d) {
		Font saveFont = g2d.getFont();
		Shape saveClip = g2d.getClip();
		theme = ChatMarkdown.Theme.current(theme);

		bounds.size.x = width;
		bounds.size.y = height;

		Vector2D worldMouse = getCamera().getWorldMouse();
		int mx = (int) (worldMouse.x - bounds.getX());
		int my = (int) (worldMouse.y - bounds.getY());
		List<ChatMarkdown.Hit> hits = new ArrayList<>();
		List<MessageBox> boxes = new ArrayList<>();

		// Draw label
		if (label != null && !label.trim().isEmpty()) {
			g2d.setFont(Fonts.FONT.deriveFont(Font.BOLD));
			String labelText = "  " + this.label + "  ";
			int labelWidth = g2d.getFontMetrics().stringWidth(labelText);
			int labelHeight = g2d.getFontMetrics().getHeight();
			g2d.setColor(NeuUI.accent());
			g2d.fillRoundRect(0, -labelHeight + 5, labelWidth, labelHeight + 5, 12, 12);
			g2d.setColor(Colors.black);
			g2d.drawString(labelText, 0, -3);
		}

		// Draw main background
		g2d.setColor(BACKGROUND_COLOR);
		g2d.fillRect(0, 0, width + 1, height + 10);

		// The composer sizes itself to its text, and the chat takes what is left.
		layoutFrame(g2d);

		drawChatArea(g2d, view, messages, conversation, true, mx, my, hits, boxes);
		conversation.checklist.draw(g2d, theme, conversation.isRunning() && !conversation.isStopping(), mx, my);
		drawComposer(g2d, mx, my);
		drawToolbar(g2d, toolbarRect);
		drawResizeEdge(g2d);

		// Overlays last so they sit on top of everything
		if (suggestionsOpen) {
			drawSuggestions(g2d, mx, my);
		} else {
			suggestionRect = null;
		}
		if (modelDropdownOpen) {
			drawModelDropdown(g2d);
		}
		if (claudeConfigDropdownOpen) {
			drawClaudeConfigDropdown(g2d);
		}
		if (thinkingDropdownOpen) {
			drawThinkingDropdown(g2d);
		}
		if (dropHover) {
			drawDropOverlay(g2d);
		}
		drawToast(g2d);

		frameHits = hits;
		frameBoxes = boxes;
		g2d.setClip(saveClip);
		g2d.setFont(saveFont);
	}

	/** Places the toolbar, composer and chat area for this frame. */
	private void layoutFrame(Graphics2D g2d) {
		inputFm = g2d.getFontMetrics(theme.input);
		int innerWidth = width - PADDING * 2;
		inputWrapWidth = Math.max(60, innerWidth - INPUT_PAD_X * 2 - 6);
		List<WrappedLine> wrapped = wrapInputText(inputFm, inputWrapWidth);
		int lineHeight = inputFm.getHeight();
		int visibleLines = Math.max(1, Math.min(MAX_INPUT_LINES, wrapped.size()));
		int chatTop = TOOLBAR_HEIGHT + SECTION_GAP;
		int checklistTop = chatTop + SECTION_GAP + 40;
		AgentChecklist checklist = conversation.checklist;
		int controls = INPUT_PAD_TOP + 6 + ACTION_ROW + 6;
		int checklistSpace = checklist.minimumSpace();
		int room = height - PADDING - checklistTop - checklistSpace - controls;
		List<Rectangle> thumbs = thumbLayout(attachments, inputWrapWidth, ATTACH_THUMB);
		int attachHeight = thumbs.isEmpty() ? 0 : extentY(thumbs) + THUMB_GAP;
		if (checklistSpace > 0) {
			// Even with ten attachments, leave space for a line of text and the checklist.
			if (attachHeight + lineHeight > room) {
				int columns = (thumbs.size() + 1) / 2;
				int cell = (inputWrapWidth + THUMB_GAP) / columns;
				for (int i = 0; i < thumbs.size(); i++) {
					thumbs.get(i).setBounds(i % columns * cell, i / columns * (32 + THUMB_GAP), cell - THUMB_GAP, 32);
				}
				attachHeight = extentY(thumbs) + THUMB_GAP;
			}
			visibleLines = Math.clamp((room - attachHeight) / lineHeight, 1, visibleLines);
		}
		int textHeight = visibleLines * lineHeight;
		if (textHeight < inputTextRect.height) caretScrollPending = true;
		int composerHeight = controls + attachHeight + textHeight;

		toolbarRect.setBounds(0, 0, width, TOOLBAR_HEIGHT);
		composerRect.setBounds(PADDING, height - PADDING - composerHeight, innerWidth, composerHeight);
		inputTextRect.setBounds(composerRect.x + INPUT_PAD_X, composerRect.y + INPUT_PAD_TOP + attachHeight,
				inputWrapWidth, textHeight);
		attachmentBounds.clear();
		attachmentRemoveBounds.clear();
		for (Rectangle thumb : thumbs) {
			thumb.translate(composerRect.x + INPUT_PAD_X, composerRect.y + INPUT_PAD_TOP);
			attachmentBounds.add(thumb);
			attachmentRemoveBounds.add(new Rectangle(thumb.x + thumb.width - 18, thumb.y + 2, 16, 16));
		}
		checklist.layout(composerRect, checklistTop);
		int chatBottom = checklist.bounds.isEmpty() ? composerRect.y : checklist.bounds.y;
		view.area.setBounds(PADDING, chatTop, innerWidth, Math.max(40, chatBottom - SECTION_GAP - chatTop));

		maxInputScrollOffset = Math.max(0, wrapped.size() * lineHeight - textHeight);
		if (caretScrollPending) {
			int caretY = caretVisualLine(wrapped) * lineHeight;
			if (caretY < inputScrollOffset) {
				inputScrollOffset = caretY;
			} else if (caretY + lineHeight > inputScrollOffset + textHeight) {
				inputScrollOffset = caretY + lineHeight - textHeight;
			}
			caretScrollPending = false;
		}
		inputScrollOffset = Math.max(0, Math.min(maxInputScrollOffset, inputScrollOffset));

		// Action buttons sit at the composer's bottom right: send, with stop beside it while running.
		int by = composerRect.y + composerRect.height - 6 - ACTION_ROW + (ACTION_ROW - ACTION_BUTTON) / 2;
		int bx = composerRect.x + composerRect.width - 10 - ACTION_BUTTON;
		boolean running = conversation.isRunning();
		boolean hasText = canSend();
		if (running && !hasText) {
			stopButton.setBounds(bx, by, ACTION_BUTTON, ACTION_BUTTON);
			sendButton.setBounds(0, 0, 0, 0);
		} else if (running) {
			sendButton.setBounds(bx, by, ACTION_BUTTON, ACTION_BUTTON);
			stopButton.setBounds(bx - ACTION_BUTTON - 8, by, ACTION_BUTTON, ACTION_BUTTON);
		} else {
			sendButton.setBounds(bx, by, ACTION_BUTTON, ACTION_BUTTON);
			stopButton.setBounds(0, 0, 0, 0);
		}
		// The snip button sits left of them.
		int leftmost = stopButton.width > 0 ? Math.min(stopButton.x, sendButton.width > 0 ? sendButton.x : bx) : bx;
		snipButton.setBounds(leftmost - 8 - ACTION_BUTTON, by, ACTION_BUTTON, ACTION_BUTTON);
	}

	/** True when there is something to send: text, or at least one attached snip. */
	private boolean canSend() {
		return !getInputText().isBlank() || !attachments.isEmpty();
	}

	/**
	 * The header, styled like the project panel's: an identity row with "New
	 * chat", then a bar of pill pickers for the model, its thinking level and
	 * (for Claude models) the Claude Code profile.
	 */
	private void drawToolbar(Graphics2D g2d, Rectangle r) {
		NeuUI.hints(g2d);
		g2d.setColor(NeuUI.PANEL);
		g2d.fillRect(r.x, r.y, r.width, r.height);

		// Identity row
		g2d.setColor(NeuUI.HAIRLINE);
		g2d.fillRect(r.x, r.y + HEADER_ROW - 1, r.width, 1);
		float headerMid = r.y + HEADER_ROW / 2f;
		g2d.setFont(NeuUI.buttonFont());
		FontMetrics bfm = g2d.getFontMetrics();
		int newWidth = bfm.stringWidth("New chat") + 40;
		newChatButton.setBounds(r.x + r.width - 8 - newWidth, Math.round(headerMid - 14), newWidth, 28);
		boolean canUndo = canUndoNewChat();
		boolean canClear = canUndo || !messages.isEmpty();
		NeuUI.button(g2d, newChatButton, canUndo ? "Undo" : "New chat",
				icon(canUndo ? FontAwesome.UNDO : FontAwesome.PLUS, 11, canClear ? TEXT_COLOR : FAINT_TEXT),
				NeuUI.ButtonStyle.GHOST, canClear && newChatButton.contains(lastMouse) ? 1f : 0f, canClear);
		g2d.setFont(Neu.font_small_bold.deriveFont(13f));
		FontMetrics tfm = g2d.getFontMetrics();
		int titleX = r.x + 14;
		g2d.setColor(TEXT_COLOR);
		g2d.drawString("Agent", titleX, NeuUI.baseline(tfm, headerMid));
		int maxChildWidth = Math.min(300, newChatButton.x - titleX - 136);
		String childLabel = "Subagents · Same as parent";
		if (!subagentModel.isEmpty()) {
			String label = modelDisplayName(subagentModel);
			childLabel = "Subagents · " + label.substring(label.indexOf(':') + 1);
		} else if (bfm.stringWidth(childLabel) + 36 > maxChildWidth) {
			childLabel = "Subagents · Parent";
		}
		int childWidth = Math.min(maxChildWidth, bfm.stringWidth(childLabel) + 36);
		subagentButton.setBounds(newChatButton.x - childWidth - 8, newChatButton.y, childWidth, 28);
		drawPill(g2d, subagentButton, null, null, childLabel, modelDropdownOpen && choosingSubagent, true);
		if (conversation.isRunning()) {
			g2d.setFont(NeuUI.smallFont());
			FontMetrics sfm = g2d.getFontMetrics();
			String status = conversation.isStopping() ? "stopping…" : "working…";
			int statusX = titleX + tfm.stringWidth("Agent") + 8;
			g2d.setColor(NeuUI.accent());
			g2d.drawString(ellipsize(sfm, status, Math.max(0, subagentButton.x - 8 - statusX)), statusX,
					NeuUI.baseline(sfm, headerMid));
		}

		// Control bar
		int barY = r.y + HEADER_ROW;
		g2d.setColor(NeuUI.DIVIDER);
		g2d.fillRect(r.x, barY + CONTROL_BAR - 1, r.width, 1);
		int pillY = barY + 6;
		int pillH = CONTROL_BAR - 12;
		int left = r.x + PADDING - 6;
		int right = r.x + r.width - PADDING + 6;
		g2d.setFont(NeuUI.buttonFont());
		FontMetrics pfm = g2d.getFontMetrics();

		boolean showConfig = showClaudeConfigPicker();
		if (showConfig) {
			int configWidth = Math.min(170, Math.max(110, pfm.stringWidth(claudeConfigText()) + 50));
			claudeConfigButton.setBounds(right - configWidth, pillY, configWidth, pillH);
			right = claudeConfigButton.x - 6;
		} else {
			claudeConfigButton.setBounds(0, 0, 0, 0);
			claudeConfigDropdownOpen = false;
		}
		boolean showThinking = reasoningEffortOptionsForModel(selectedModel).length > 0;
		if (showThinking) {
			int thinkingWidth = pfm.stringWidth(capitalize(getReasoningEffort())) + 50;
			thinkingButton.setBounds(right - thinkingWidth, pillY, thinkingWidth, pillH);
			right = thinkingButton.x - 6;
		} else {
			thinkingButton.setBounds(0, 0, 0, 0);
			thinkingDropdownOpen = false;
		}
		modelButton.setBounds(left, pillY, Math.max(80, right - left), pillH);

		drawModelButton(g2d);
		if (showThinking) {
			drawPill(g2d, thinkingButton, icon(FontAwesome.LIGHTBULB_O, 13, NeuUI.WARNING), null,
					capitalize(getReasoningEffort()), thinkingDropdownOpen, true);
		}
		if (showConfig) {
			drawClaudeConfigButton(g2d);
		}
	}

	/** A rounded picker like the project panel's branch pill: icon, text, caret. */
	private void drawPill(Graphics2D g2d, Rectangle b, Icon leading, String prefix, String text, boolean open,
			boolean enabled) {
		float hover = enabled && (open || b.contains(lastMouse)) ? 1f : 0f;
		g2d.setColor(NeuUI.withAlpha(Color.white, 0.03f + 0.08f * hover));
		g2d.fill(NeuUI.round(b, 16));
		float cy = b.y + b.height / 2f;
		int x = b.x + 9;
		if (leading != null) {
			leading.paintIcon(null, g2d, x, Math.round(cy - leading.getIconHeight() / 2f));
			x += leading.getIconWidth() + 7;
		}
		g2d.setFont(NeuUI.buttonFont());
		FontMetrics fm = g2d.getFontMetrics();
		int available = b.x + b.width - 22 - x;
		if (prefix != null && !prefix.isEmpty() && fm.stringWidth(prefix + "  " + text) <= available) {
			g2d.setColor(SECONDARY_TEXT);
			g2d.drawString(prefix, x, NeuUI.baseline(fm, cy));
			x += fm.stringWidth(prefix + "  ");
			available -= fm.stringWidth(prefix + "  ");
		}
		g2d.setColor(enabled ? TEXT_COLOR : SECONDARY_TEXT);
		g2d.drawString(ellipsize(fm, text, available), x, NeuUI.baseline(fm, cy));
		Icon caret = icon(open ? FontAwesome.CARET_UP : FontAwesome.CARET_DOWN, 11, SECONDARY_TEXT);
		caret.paintIcon(null, g2d, b.x + b.width - 16, Math.round(cy - caret.getIconHeight() / 2f));
	}

	private static final Pattern OPENAI_MODEL = Pattern.compile("openai:gpt-(\\d+(?:\\.\\d+)?)-([a-z]+)");
	private static final Pattern CLAUDE_MODEL = Pattern.compile("anthropic:claude-([a-z]+)-(\\d+(?:-\\d+)?)");

	/** Presentation only. Preferences, callbacks and provider requests keep the original ID. */
	static String modelDisplayName(String id) {
		Matcher openai = OPENAI_MODEL.matcher(id);
		if (openai.matches()) {
			return capitalize(openai.group(2)) + " " + openai.group(1);
		}
		Matcher claude = CLAUDE_MODEL.matcher(id);
		if (claude.matches()) {
			return capitalize(claude.group(1)) + " " + claude.group(2).replace('-', '.');
		}
		return id;
	}

	private void drawModelButton(Graphics2D g2d) {
		String model = modelDisplayName(selectedModel);
		int separator = model.indexOf(':');
		String provider = separator < 0 ? "" : model.substring(0, separator);
		model = model.substring(separator + 1);
		drawPill(g2d, modelButton, icon(FontAwesome.BOLT, 13, NeuUI.accent()), provider, model,
				modelDropdownOpen && !choosingSubagent, true);
	}

	private static Icon icon(IconCode code, int size, Color color) {
		return ProjectPanelDisplay.icon(code, size, color);
	}

	private static String capitalize(String value) {
		if ("xhigh".equals(value)) {
			return "Extra high";
		}
		return value == null || value.isEmpty() ? "" : Character.toUpperCase(value.charAt(0)) + value.substring(1);
	}

	/** A dropdown row: soft hover wash, accent text and a check when current. */
	private void drawMenuRow(Graphics2D g2d, Rectangle item, String text, String detail, boolean current,
			boolean usable) {
		if (usable && item.contains(lastMouse)) {
			g2d.setColor(NeuUI.withAlpha(Color.white, 0.08f));
			g2d.fill(NeuUI.round(new Rectangle(item.x + 4, item.y + 1, item.width - 8, item.height - 2), 12));
		}
		g2d.setFont(NeuUI.bodyFont());
		FontMetrics fm = g2d.getFontMetrics();
		float cy = item.y + item.height / 2f;
		int textX = item.x + 14;
		int textRight = item.x + item.width - 30;
		Color color = current ? NeuUI.accent() : usable ? TEXT_COLOR : FAINT_TEXT;
		g2d.setColor(color);
		String main = ellipsize(fm, text, textRight - textX);
		g2d.drawString(main, textX, NeuUI.baseline(fm, cy));
		if (detail != null && !detail.isEmpty()) {
			int detailX = textX + fm.stringWidth(main) + 10;
			g2d.setFont(NeuUI.smallFont());
			FontMetrics dfm = g2d.getFontMetrics();
			if (detailX < textRight - 20) {
				g2d.setColor(FAINT_TEXT);
				g2d.drawString(ellipsize(dfm, detail, textRight - detailX), detailX, NeuUI.baseline(dfm, cy));
			}
		}
		if (current) {
			Icon check = icon(FontAwesome.CHECK, 11, NeuUI.accent());
			check.paintIcon(null, g2d, item.x + item.width - 24, Math.round(cy - check.getIconHeight() / 2f));
		}
	}

	/** A small filled triangle pointing down, or up when {@code open}. */
	private static void drawChevron(Graphics2D g2d, int x, int centerY, boolean open, Color color) {
		g2d.setColor(color);
		int[] xs = { x, x + 7, x + 3 };
		int[] ys = open ? new int[] { centerY + 2, centerY + 2, centerY - 2 }
				: new int[] { centerY - 2, centerY - 2, centerY + 2 };
		g2d.fillPolygon(xs, ys, 3);
	}

	/**
	 * The profile picker only matters for models served by the Claude Code CLI,
	 * and only once there is a profile to choose or a session pinned to one.
	 */
	private boolean showClaudeConfigPicker() {
		return (EFFORT_GROUP_ANTHROPIC.equals(providerFor(selectedModel))
				|| EFFORT_GROUP_ANTHROPIC.equals(providerFor(subagentModel))) && (claudeConfigProfiles.size() > 1
				|| (conversation.claudeConfigDir != null && !conversation.claudeConfigDir.isEmpty()));
	}

	private String claudeConfigText() {
		return isClaudeConfigLocked() ? conversation.claudeConfigLabel : getSelectedClaudeConfig().label();
	}

	private void drawClaudeConfigButton(Graphics2D g2d) {
		boolean locked = isClaudeConfigLocked();
		Icon leading = locked ? icon(FontAwesome.LOCK, 12, SECONDARY_TEXT)
				: icon(FontAwesome.USER_CIRCLE_O, 13, NeuUI.INFO);
		drawPill(g2d, claudeConfigButton, leading, null, claudeConfigText(), claudeConfigDropdownOpen, !locked);
	}

	private static final int CLAUDE_CONFIG_ROW_HEIGHT = 28;
	private static final int MENU_LABEL_HEIGHT = 26;

	private Rectangle claudeConfigDropdownRect() {
		int width = Math.max(claudeConfigButton.width, 340);
		// Right-aligned under the button, but never past the panel's left edge.
		int x = Math.max(PADDING, claudeConfigButton.x + claudeConfigButton.width - width);
		return new Rectangle(x, claudeConfigButton.y + claudeConfigButton.height + 6, width,
				MENU_LABEL_HEIGHT + claudeConfigProfiles.size() * CLAUDE_CONFIG_ROW_HEIGHT + 10);
	}

	private void drawClaudeConfigDropdown(Graphics2D g2d) {
		Rectangle r = claudeConfigDropdownRect();
		boolean locked = isClaudeConfigLocked();
		NeuUI.popup(g2d, r);
		NeuUI.sectionLabel(g2d, locked ? "SESSION LOCKED · CLEAR CHAT TO SWITCH" : "CLAUDE CODE PROFILE", r.x + 14,
				r.y + 18);
		claudeConfigDropdownItemBounds.clear();
		for (int i = 0; i < claudeConfigProfiles.size(); i++) {
			ClaudeConfigProfile profile = claudeConfigProfiles.get(i);
			Rectangle item = new Rectangle(r.x, r.y + MENU_LABEL_HEIGHT + i * CLAUDE_CONFIG_ROW_HEIGHT, r.width,
					CLAUDE_CONFIG_ROW_HEIGHT);
			claudeConfigDropdownItemBounds.add(item);
			boolean usable = !locked || isSessionConfig(profile);
			boolean current = locked ? isSessionConfig(profile) : profile.id().equals(selectedClaudeConfigId);
			drawMenuRow(g2d, item, profile.label(), profile.path(), current, usable);
		}
	}

	private static final int THINKING_ROW_HEIGHT = 28;

	private Rectangle thinkingDropdownRect() {
		int rows = reasoningEffortOptionsForModel(selectedModel).length;
		int width = Math.max(thinkingButton.width, 220);
		int x = Math.max(PADDING, thinkingButton.x + thinkingButton.width - width);
		return new Rectangle(x, thinkingButton.y + thinkingButton.height + 6, width,
				MENU_LABEL_HEIGHT + rows * THINKING_ROW_HEIGHT + 10);
	}

	private void drawThinkingDropdown(Graphics2D g2d) {
		String[] options = reasoningEffortOptionsForModel(selectedModel);
		Rectangle r = thinkingDropdownRect();
		NeuUI.popup(g2d, r);
		NeuUI.sectionLabel(g2d, "THINKING · " + thinkingSourceLabel(selectedModel), r.x + 14, r.y + 18);
		thinkingDropdownItemBounds.clear();
		String current = getReasoningEffort();
		for (int i = 0; i < options.length; i++) {
			Rectangle item = new Rectangle(r.x, r.y + MENU_LABEL_HEIGHT + i * THINKING_ROW_HEIGHT, r.width,
					THINKING_ROW_HEIGHT);
			thinkingDropdownItemBounds.add(item);
			drawMenuRow(g2d, item, capitalize(options[i]), thinkingDetail(options[i]), options[i].equals(current),
					true);
		}
	}

	/** Who interprets the level, shown in the thinking menu's label. */
	private static String thinkingSourceLabel(String model) {
		return switch (providerFor(model)) {
		case "openai" -> "CODEX";
		case "anthropic" -> "CLAUDE CODE";
		case "ollama" -> "OLLAMA";
		default -> "LOCAL";
		};
	}

	private static String thinkingDetail(String level) {
		return switch (level) {
		case "none", "off" -> "answer directly";
		case "on" -> "think before answering";
		case "low" -> "fastest";
		case "medium" -> "balanced";
		case "high" -> "thorough";
		case "xhigh" -> "very thorough";
		case "max" -> "slowest, most careful";
		default -> "";
		};
	}

	private boolean isSessionConfig(ClaudeConfigProfile profile) {
		return conversation.claudeConfigDir != null
				&& conversation.claudeConfigDir.equals(AgentSession.normalizeConfigDir(profile.path()));
	}

	// Utility to clip text with ellipsis to fit width
	private String ellipsize(FontMetrics fm, String text, int maxWidth) {
		return ChatMarkdown.ellipsize(fm, text, maxWidth);
	}

	private void openModelDropdown(boolean subagent) {
		choosingSubagent = subagent;
		modelDropdownOpen = true;
		dropdownScrollOffset = 0;
		modelDropdownRect = null;
		modelDropdownItems.clear();
		refreshOllamaModelsAsync();
	}

	private void drawModelDropdown(Graphics2D g2d) {
		Rectangle anchor = choosingSubagent ? subagentButton : modelButton;
		int dropdownWidth = Math.max(anchor.width, 260);
		int dropdownX = choosingSubagent ? anchor.x + anchor.width - dropdownWidth : anchor.x;
		int dropdownY = anchor.y + anchor.height + 6;
		String selected = choosingSubagent ? subagentModel : selectedModel;
		int rowHeight = 28;
		int maxViewportHeight = Math.max(120, Math.min(500, height - dropdownY - PADDING));

		// Precompute total content height: headers + models
		int rows = choosingSubagent ? 1 : 0;
		for (Map.Entry<String, List<String>> e : providerModels.entrySet()) {
			rows += 1; // header
			rows += e.getValue().size();
		}
		int contentHeight = rows * rowHeight + 8; // padding
		int viewportHeight = Math.min(contentHeight, maxViewportHeight);

		NeuUI.popup(g2d, new Rectangle(dropdownX, dropdownY, dropdownWidth, viewportHeight));

		Shape oldClip = g2d.getClip();
		g2d.clip(new Rectangle(dropdownX + 2, dropdownY + 2, dropdownWidth - 4, viewportHeight - 4));
		modelDropdownRect = new Rectangle(dropdownX, dropdownY, dropdownWidth, viewportHeight);

		maxDropdownScrollOffset = Math.max(0, contentHeight - viewportHeight);
		dropdownScrollOffset = Math.max(0, Math.min(maxDropdownScrollOffset, dropdownScrollOffset));

		modelDropdownItems.clear();
		boolean anyHovered = false;
		int yCursor = dropdownY + 4 - dropdownScrollOffset;
		if (choosingSubagent) {
			Rectangle same = new Rectangle(dropdownX, yCursor, dropdownWidth, rowHeight);
			modelDropdownItems.add(new ModelItem(same, ""));
			drawMenuRow(g2d, same, "Same as parent", null, selected.isEmpty(), true);
			anyHovered = same.contains(lastMouse);
			yCursor += rowHeight;
		}

		for (Map.Entry<String, List<String>> e : providerModels.entrySet()) {
			String provider = e.getKey();
			List<String> models = e.getValue();

			// Header row (non-clickable)
			Rectangle headerRect = new Rectangle(dropdownX, yCursor, dropdownWidth, rowHeight);
			NeuUI.sectionLabel(g2d, provider.toUpperCase(Locale.ROOT), headerRect.x + 14,
					Math.round(NeuUI.baseline(g2d.getFontMetrics(NeuUI.labelFont()), headerRect.y + headerRect.height / 2f + 2)));
			yCursor += rowHeight;

			for (String model : models) {
				Rectangle itemRect = new Rectangle(dropdownX, yCursor, dropdownWidth, rowHeight);
				String fullName = provider + ":" + model;
				modelDropdownItems.add(new ModelItem(itemRect, fullName));
				if (itemRect.intersects(modelDropdownRect)) {
					anyHovered |= itemRect.contains(lastMouse);
					String label = modelDisplayName(fullName);
					drawMenuRow(g2d, itemRect, label.substring(label.indexOf(':') + 1), null,
							fullName.equals(selected), true);
				}
				yCursor += rowHeight;
			}
		}
		this.dropdownHovered = anyHovered;
		g2d.setClip(oldClip);

		if (maxDropdownScrollOffset > 0) {
			int barX = dropdownX + dropdownWidth - 8;
			int railY = dropdownY + 4;
			int railH = viewportHeight - 8;
			int thumbH = Math.max(20, (railH * railH) / (railH + maxDropdownScrollOffset));
			int thumbY = railY + (dropdownScrollOffset * (railH - thumbH)) / Math.max(1, maxDropdownScrollOffset);
			g2d.setColor(NeuUI.withAlpha(Color.white, 0.18f));
			g2d.fillRoundRect(barX, thumbY, 4, thumbH, 4, 4);
		}
	}

	// ------------------------------------------------------------------
	// Chat area
	// ------------------------------------------------------------------

	private void drawChatArea(Graphics2D g2d, ChatViewport vp, List<ChatMessage> source, Conversation conv,
			boolean emptyState, int mx, int my, List<ChatMarkdown.Hit> hits, List<MessageBox> boxes) {
		Rectangle area = vp.area;
		g2d.setColor(CHAT_BACKGROUND);
		g2d.fillRect(area.x, area.y, area.width, area.height);

		List<ChatMessage> snapshot = new ArrayList<>(source);
		boolean working = conv.isRunning();
		if (snapshot.isEmpty() && !working) {
			vp.logs = List.of();
			vp.scrollThumb.setBounds(0, 0, 0, 0);
			vp.maxScrollOffset = 0;
			vp.scrollPos = vp.scrollTarget = 0;
			if (emptyState) {
				drawEmptyState(g2d, area, mx, my, hits);
			}
			return;
		}

		int x = area.x + CHAT_PAD_X;
		int w = area.width - CHAT_PAD_X * 2 - SCROLLBAR_ROOM;

		// The parent reserves just the visible height of each log. Its complete layout
		// still drives the child's scrollbar, clipping and message interaction.
		int logLimit = Math.min(SUBAGENT_MAX_HEIGHT, Math.max(1, area.height / 2));
		Transcript layout = measureTranscript(g2d, snapshot, w, logLimit);
		int workingHeight = working ? workingRowHeight(g2d) : 0;
		int workingGap = working && !snapshot.isEmpty() ? MESSAGE_GAP : 0;
		vp.measureContent(CHAT_PAD_TOP + layout.height + workingGap + workingHeight + CHAT_PAD_BOTTOM);
		updateScroll(vp);

		Shape oldClip = g2d.getClip();
		g2d.clip(area);
		int y = area.y + CHAT_PAD_TOP - Math.round(vp.scrollPos);
		drawRows(g2d, vp, layout, x, y, w, mx, my, hits, boxes);
		if (working) {
			drawWorkingRow(g2d, conv, x, y + layout.height + workingGap, w, workingHeight);
		}
		g2d.setClip(oldClip);
		drawScrollbar(g2d, vp, mx, my);
		drawJumpToLatest(g2d, vp, mx, my, hits);
	}

	private record Transcript(List<MeasuredRow> rows, int height) {}
	private record MeasuredRow(Row row, int gap, int height, Transcript log, int visibleHeight) {}

	private Transcript measureTranscript(Graphics2D g, List<ChatMessage> messages, int width, int logLimit) {
		List<Row> rows = groupToolRuns(messages);
		List<MeasuredRow> measured = new ArrayList<>(rows.size());
		int total = 0;
		Row previous = null;
		for (Row row : rows) {
			ChatMessage m = row.message();
			int height = row.isGroupHeader() ? toolRowHeight(g) : messageHeight(g, m, width);
			int gap = previous == null ? 0 : gapBetween(previous, row);
			Transcript log = null;
			int visible = 0;
			if (m != null && m.subagent != null && m.expanded) {
				log = measureTranscript(g, m.subagent.visibleMessages(), width - GUTTER - LOG_RAIL, logLimit);
				visible = Math.min(logLimit, log.height + 2 * LOG_PAD);
			}
			measured.add(new MeasuredRow(row, gap, height, log, visible));
			total += gap + height + visible;
			previous = row;
		}
		return new Transcript(measured, total);
	}

	private void drawRows(Graphics2D g, ChatViewport vp, Transcript layout, int x, int y, int width,
			int mx, int my, List<ChatMarkdown.Hit> hits, List<MessageBox> boxes) {
		Rectangle area = vp.area;
		boolean mouseInChat = area.contains(mx, my);
		List<ChatViewport> visibleLogs = new ArrayList<>();
		for (MeasuredRow item : layout.rows) {
			y += item.gap;
			Row row = item.row;
			Rectangle box = new Rectangle(x, y, width, item.height);
			boolean visible = area.intersects(box);
			if (row.isGroupHeader()) {
				if (visible) drawGroupHeader(g, row, box, mx, my, hits);
			} else {
				ChatMessage message = row.message();
				boxes.add(new MessageBox(message, box));
				if (visible) {
					boolean hover = mouseInChat && my >= y - 4 && my < y + item.height + 4;
					drawMessage(g, message, box, hover, mx, my, hits);
				}
			}
			y += item.height;
			if (item.log != null) {
				Rectangle body = new Rectangle(x, y, width, item.visibleHeight);
				if (area.intersects(body)) {
					SubagentLog log = row.message().subagent;
					ChatViewport child = log.showingAccess ? log.accessView : log.viewport;
					visibleLogs.add(child);
					drawLog(g, child, item.log, body, mx, my, hits, boxes, !log.showingAccess);
				}
				y += item.visibleHeight;
			}
		}
		vp.logs = visibleLogs;
	}

	private void drawLog(Graphics2D g, ChatViewport child, Transcript layout, Rectangle body, int mx, int my,
			List<ChatMarkdown.Hit> hits, List<MessageBox> boxes, boolean liveLog) {
		child.setArea(body);
		child.measureContent(layout.height + 2 * LOG_PAD);
		updateScroll(child);
		Shape clip = g.getClip();
		g.clip(body);
		g.setColor(USER_BUBBLE_BORDER);
		g.fillRect(body.x + 9, body.y, 2, body.height);
		int firstHit = hits.size(), firstBox = boxes.size();
		drawRows(g, child, layout, body.x + GUTTER, body.y + LOG_PAD - Math.round(child.scrollPos),
				body.width - GUTTER - LOG_RAIL, mx, my, hits, boxes);
		drawScrollbar(g, child, mx, my);
		if (liveLog) drawJumpToLatest(g, child, mx, my, hits);
		Rectangle visible = g.getClipBounds();
		g.setClip(clip);

		// Clipping graphics alone would leave hidden links and tools clickable over adjacent cards.
		hits.subList(firstHit, hits.size()).removeIf(hit -> !clipTo(hit.bounds, visible));
		boxes.subList(firstBox, boxes.size()).removeIf(box -> !clipTo(box.bounds, visible));
	}

	private static boolean clipTo(Rectangle bounds, Rectangle visible) {
		if (!visible.intersects(bounds)) return false;
		if (!visible.contains(bounds)) bounds.setBounds(bounds.intersection(visible));
		return true;
	}

	/** Eases the scroll position toward its target; follows the bottom when stuck to it. */
	private static void updateScroll(ChatViewport vp) {
		long now = System.nanoTime();
		float dt = vp.lastFrameNanos == 0 ? 0.016f : Math.min(0.1f, (now - vp.lastFrameNanos) / 1e9f);
		vp.lastFrameNanos = now;
		int max = vp.maxScrollOffset;
		if (vp.stickToBottom && !vp.draggingScrollbar) {
			vp.scrollTarget = max;
			vp.scrollPos = max;
			vp.unreadBelow = false;
			return;
		}
		vp.scrollTarget = Math.max(0, Math.min(max, vp.scrollTarget));
		if (vp.draggingScrollbar) {
			vp.scrollPos = vp.scrollTarget;
		} else {
			float step = (float) (1 - Math.exp(-dt * 18));
			vp.scrollPos += (vp.scrollTarget - vp.scrollPos) * step;
			if (Math.abs(vp.scrollTarget - vp.scrollPos) < 0.5f) {
				vp.scrollPos = vp.scrollTarget;
			}
		}
		vp.scrollPos = Math.max(0, Math.min(max, vp.scrollPos));
		if (!vp.draggingScrollbar && vp.scrollTarget >= max - 1 && Math.abs(vp.scrollPos - vp.scrollTarget) < 1) {
			vp.stickToBottom = true;
			vp.unreadBelow = false;
		}
	}

	private static void drawScrollbar(Graphics2D g2d, ChatViewport vp, int mx, int my) {
		Rectangle area = vp.area;
		if (vp.maxScrollOffset <= 0 || area.height < 32) {
			vp.scrollThumb.setBounds(0, 0, 0, 0);
			return;
		}
		int railY = area.y + 4;
		int railH = area.height - 8;
		int thumbH = Math.min(railH, Math.max(24, (railH * railH) / (railH + vp.maxScrollOffset)));
		int thumbY = railY + Math.round(vp.scrollPos * (railH - thumbH) / Math.max(1, vp.maxScrollOffset));
		int barX = area.x + area.width - 6;
		vp.scrollThumb.setBounds(barX - 6, thumbY, 14, thumbH);
		boolean active = vp.draggingScrollbar || vp.scrollThumb.contains(mx, my);
		g2d.setColor(active ? Colors.lightgray : BUTTON_HOVER);
		g2d.fillRoundRect(barX, thumbY, active ? 5 : 4, thumbH, 4, 4);
	}

	private void drawJumpToLatest(Graphics2D g2d, ChatViewport vp, int mx, int my, List<ChatMarkdown.Hit> hits) {
		Rectangle area = vp.area;
		if (area.height < 80 || vp.stickToBottom || vp.maxScrollOffset - vp.scrollPos < 24) {
			return;
		}
		g2d.setFont(theme.small);
		FontMetrics fm = g2d.getFontMetrics();
		String text = vp.unreadBelow ? "New messages" : "Jump to latest";
		int w = fm.stringWidth(text) + 34;
		int h = 24;
		Rectangle r = new Rectangle(area.x + (area.width - w) / 2, area.y + area.height - h - 10, w, h);
		boolean hover = r.contains(mx, my);
		g2d.setColor(hover ? INPUT_BACKGROUND : USER_BUBBLE);
		g2d.fillRoundRect(r.x, r.y, r.width, r.height, h, h);
		g2d.setColor(vp.unreadBelow ? Neu.neuColor : USER_BUBBLE_BORDER);
		g2d.drawRoundRect(r.x, r.y, r.width, r.height, h, h);
		g2d.setColor(TEXT_COLOR);
		Stroke old = g2d.getStroke();
		g2d.setStroke(new BasicStroke(1.6f));
		int ax = r.x + 13;
		int ay = r.y + h / 2;
		g2d.drawLine(ax, ay - 5, ax, ay + 4);
		g2d.drawLine(ax - 4, ay, ax, ay + 4);
		g2d.drawLine(ax + 4, ay, ax, ay + 4);
		g2d.setStroke(old);
		g2d.drawString(text, r.x + 24, r.y + (h + fm.getAscent()) / 2 - 1);
		hits.add(new ChatMarkdown.Hit(r, HIT_JUMP, null, vp));
	}

	private void drawEmptyState(Graphics2D g2d, Rectangle area, int mx, int my, List<ChatMarkdown.Hit> hits) {
		FontMetrics titleFm = g2d.getFontMetrics(theme.heading);
		FontMetrics bodyFm = g2d.getFontMetrics(theme.body);
		FontMetrics smallFm = g2d.getFontMetrics(theme.small);
		int chipH = bodyFm.getHeight() + 12;
		int blockH = titleFm.getHeight() + 6 + bodyFm.getHeight() + 22 + STARTER_PROMPTS.length * (chipH + 8) + 14
				+ smallFm.getHeight();
		int y = area.y + Math.max(12, (area.height - blockH) / 2);
		int cx = area.x + area.width / 2;

		// Accent mark
		g2d.setColor(Neu.neuColor);
		g2d.fillOval(cx - 4, y - 16, 8, 8);

		g2d.setFont(theme.heading);
		g2d.setColor(TEXT_COLOR);
		String title = "What should we build?";
		g2d.drawString(title, cx - titleFm.stringWidth(title) / 2, y + titleFm.getAscent());
		y += titleFm.getHeight() + 6;

		g2d.setFont(theme.body);
		g2d.setColor(SECONDARY_TEXT);
		String subtitle = ellipsize(bodyFm, "Ask the agent to create, explain or fix nodes in this graph.",
				area.width - 40);
		g2d.drawString(subtitle, cx - bodyFm.stringWidth(subtitle) / 2, y + bodyFm.getAscent());
		y += bodyFm.getHeight() + 22;

		for (String prompt : STARTER_PROMPTS) {
			int w = Math.min(area.width - 40, bodyFm.stringWidth(prompt) + 32);
			Rectangle chip = new Rectangle(cx - w / 2, y, w, chipH);
			boolean hover = chip.contains(mx, my);
			g2d.setColor(hover ? USER_BUBBLE : Colors.black);
			g2d.fillRoundRect(chip.x, chip.y, chip.width, chip.height, chipH, chipH);
			g2d.setColor(hover ? Neu.neuColor : USER_BUBBLE_BORDER);
			g2d.drawRoundRect(chip.x, chip.y, chip.width, chip.height, chipH, chipH);
			g2d.setColor(hover ? TEXT_COLOR : new Color(0xC9D1D9));
			g2d.drawString(ellipsize(bodyFm, prompt, w - 32), chip.x + 16,
					chip.y + (chipH + bodyFm.getAscent()) / 2 - 2);
			hits.add(new ChatMarkdown.Hit(chip, HIT_CHIP, prompt, null));
			y += chipH + 8;
		}
		y += 14;
		g2d.setFont(theme.small);
		g2d.setColor(FAINT_TEXT);
		String tips = "@ reference a project   / commands   shift+enter new line";
		g2d.drawString(tips, cx - smallFm.stringWidth(tips) / 2, y + smallFm.getAscent());
	}

	private int workingRowHeight(Graphics2D g2d) {
		return g2d.getFontMetrics(theme.body).getHeight() + 4;
	}

	private void drawWorkingRow(Graphics2D g2d, Conversation conv, int x, int y, int w, int h) {
		long now = System.currentTimeMillis();
		int cy = y + h / 2;
		boolean stopping = conv.isStopping();
		drawSpinner(g2d, x + 7, cy, stopping ? Colors.orange : Neu.neuColor, now);
		g2d.setFont(theme.body);
		FontMetrics fm = g2d.getFontMetrics();
		int tx = x + GUTTER;
		int baseline = cy + fm.getAscent() / 2 - 1;
		String status = stopping ? "Stopping…" : "Working…";
		g2d.setColor(stopping ? Colors.orange : TEXT_COLOR);
		g2d.drawString(status, tx, baseline);
		tx += fm.stringWidth(status + " ");
		long started = conv.runStartedAt;
		String detail = started > 0 ? formatElapsed(now - started) : "";
		g2d.setColor(SECONDARY_TEXT);
		g2d.drawString(detail, tx, baseline);
	}

	private static String formatElapsed(long millis) {
		long seconds = Math.max(0, millis) / 1000;
		if (seconds < 60) {
			return seconds + "s";
		}
		return (seconds / 60) + "m " + String.format("%02d", seconds % 60) + "s";
	}

	// ------------------------------------------------------------------
	// Messages
	// ------------------------------------------------------------------

	private Kind kindOf(ChatMessage m) {
		if (m.subagent != null) return Kind.SUBAGENT;
		if (m.type != MessageType.TEXT) {
			return Kind.INTERACTIVE;
		}
		if (m.thinking) {
			return Kind.THINKING;
		}
		if (m.isToolCall()) {
			return Kind.TOOL;
		}
		if (m.state == ChatMessage.MessageState.ERROR) {
			return Kind.ERROR;
		}
		switch (m.role) {
		case USER:
			return Kind.USER;
		case ASSISTANT:
			return Kind.ASSISTANT;
		default:
			return Kind.STATUS;
		}
	}

	/**
	 * Lays the messages out as rows, folding each run of two or more consecutive
	 * tool calls (with any reasoning between them) behind a header row. Collapsed,
	 * the run is that one row, which shows its newest step; chat text is never folded.
	 */
	private List<Row> groupToolRuns(List<ChatMessage> messages) {
		List<Row> rows = new ArrayList<>(messages.size());
		int i = 0;
		while (i < messages.size()) {
			int end = i;
			int tools = 0;
			int thoughts = 0;
			while (end < messages.size()) {
				Kind kind = kindOf(messages.get(end));
				if (kind == Kind.TOOL) {
					tools++;
				} else if (kind == Kind.THINKING) {
					thoughts++;
				} else {
					break;
				}
				end++;
			}
			if (tools < 2) {
				// Not a run worth folding: emit what was scanned (or the next message) as is.
				int stop = Math.max(end, i + 1);
				for (int k = i; k < stop; k++) {
					rows.add(new Row(messages.get(k), null, 0, 0, null));
				}
				i = stop;
				continue;
			}
			ChatMessage head = messages.get(i);
			rows.add(new Row(null, head, tools, thoughts, messages.get(end - 1)));
			if (head.groupExpanded) {
				for (int k = i; k < end; k++) {
					rows.add(new Row(messages.get(k), head, 0, 0, null));
				}
			}
			i = end;
		}
		return rows;
	}

	private int gapBetween(Row previous, Row current) {
		if (previous.isGroupHeader() || current.isGroupHeader()) {
			return current.head() != null && current.head() == previous.head() ? TOOL_GAP : STATUS_GAP;
		}
		return gapBetween(previous.message(), current.message());
	}

	private int gapBetween(ChatMessage previous, ChatMessage current) {
		Kind a = kindOf(previous);
		Kind b = kindOf(current);
		boolean rowA = a == Kind.TOOL || a == Kind.THINKING;
		boolean rowB = b == Kind.TOOL || b == Kind.THINKING;
		if (rowA && rowB) {
			return TOOL_GAP;
		}
		if (rowA || rowB || a == Kind.STATUS || b == Kind.STATUS) {
			return STATUS_GAP;
		}
		return MESSAGE_GAP;
	}

	private int userBubbleMax(int w) {
		return Math.max(120, (int) (w * 0.82));
	}

	/** The message's text laid out for {@code width}, cached until it changes. */
	private ChatMarkdown.Layout layoutFor(Graphics2D g2d, ChatMessage m, Kind kind, int width) {
		if (m.layout == null || m.layoutVersion != m.version || m.layoutWidth != width
				|| m.layoutExpanded != m.expanded || m.layoutKind != kind) {
			if (kind == Kind.THINKING) {
				m.layout = ChatMarkdown.layout(g2d, theme, m.content.strip(), width, ChatMarkdown.Style.MUTED, mentions,
						true, CODE_LINE_CAP);
			} else {
				ChatMarkdown.Style base = kind == Kind.STATUS ? ChatMarkdown.Style.MUTED : ChatMarkdown.Style.NORMAL;
				m.layout = ChatMarkdown.layout(g2d, theme, m.content, width, base, mentions, m.expanded,
						CODE_LINE_CAP);
			}
			m.layoutVersion = m.version;
			m.layoutWidth = width;
			m.layoutExpanded = m.expanded;
			m.layoutKind = kind;
		}
		return m.layout;
	}

	private int messageHeight(Graphics2D g2d, ChatMessage m, int w) {
		Kind kind = kindOf(m);
		int line = g2d.getFontMetrics(theme.body).getHeight();
		switch (kind) {
		case SUBAGENT:
			return g2d.getFontMetrics(theme.bold).getHeight() + g2d.getFontMetrics(theme.small).getHeight() + 20;
		case USER: {
			int inner = userBubbleMax(w) - USER_PAD_X * 2;
			List<Rectangle> thumbs = thumbLayout(m.images, inner, MESSAGE_THUMB);
			int text = m.content.isBlank() && !thumbs.isEmpty() ? 0 : layoutFor(g2d, m, kind, inner).height;
			int images = thumbs.isEmpty() ? 0 : extentY(thumbs) + (text > 0 ? THUMB_GAP : 0);
			return text + images + USER_PAD_Y * 2;
		}
		case ASSISTANT:
		case STATUS:
			return Math.max(line, layoutFor(g2d, m, kind, w - GUTTER).height);
		case ERROR:
			return Math.max(line, layoutFor(g2d, m, kind, w - GUTTER - CARD_PAD * 2).height) + CARD_PAD * 2;
		case TOOL: {
			int row = toolRowHeight(g2d);
			if (!m.expanded || toolDetail(m).isBlank()) {
				return row;
			}
			return row + 4 + detailsFor(m).measure(g2d, theme, w - GUTTER);
		}
		case THINKING: {
			int row = toolRowHeight(g2d);
			if (!m.expanded || m.content.isBlank()) {
				return row;
			}
			return row + 4 + layoutFor(g2d, m, kind, w - GUTTER).height;
		}
		case INTERACTIVE:
		default:
			return CARD_PAD + layoutFor(g2d, m, kind, w - CARD_PAD * 2).height + interactiveExtra(g2d, m) + CARD_PAD;
		}
	}

	private int toolRowHeight(Graphics2D g2d) {
		return g2d.getFontMetrics(theme.body).getHeight() + 8;
	}

	private int interactiveExtra(Graphics2D g2d, ChatMessage m) {
		int line = g2d.getFontMetrics(theme.body).getHeight();
		if (m.state == ChatMessage.MessageState.WAITING) {
			if (m.type == MessageType.CONFIRM && !m.confirmHandled) {
				return 12 + 28;
			}
			if (m.type == MessageType.ASK && !m.askHandled) {
				return 8 + line + 6 + 28;
			}
			if (m.type == MessageType.COUNTDOWN) {
				return 8 + g2d.getFontMetrics(theme.body.deriveFont(18f)).getHeight();
			}
			return 0;
		}
		if (m.state == ChatMessage.MessageState.CANCELLED || m.state == ChatMessage.MessageState.ERROR) {
			return 6 + g2d.getFontMetrics(theme.small).getHeight();
		}
		return 0;
	}

	private void drawMessage(Graphics2D g2d, ChatMessage m, Rectangle box, boolean hover, int mx, int my,
			List<ChatMarkdown.Hit> hits) {
		Kind kind = kindOf(m);
		switch (kind) {
		case SUBAGENT:
			drawSubagent(g2d, m, box, mx, my, hits);
			break;
		case USER:
			drawUserMessage(g2d, m, box, hover, mx, my, hits);
			break;
		case ASSISTANT:
			drawAssistantMessage(g2d, m, box, hover, mx, my, hits);
			break;
		case STATUS:
			drawStatusMessage(g2d, m, box, mx, my, hits);
			break;
		case ERROR:
			drawErrorMessage(g2d, m, box, hover, mx, my, hits);
			break;
		case TOOL:
			drawToolMessage(g2d, m, box, hover, mx, my, hits);
			break;
		case THINKING:
			drawThinkingMessage(g2d, m, box, mx, my, hits);
			break;
		default:
			drawInteractiveMessage(g2d, m, box, mx, my, hits);
			break;
		}
	}

	private void drawSubagent(Graphics2D g, ChatMessage m, Rectangle box, int mx, int my,
			List<ChatMarkdown.Hit> hits) {
		SubagentLog log = m.subagent;
		FontMetrics bold = g.getFontMetrics(theme.bold);
		FontMetrics small = g.getFontMetrics(theme.small);
		int cy = box.y + 8 + bold.getHeight() / 2;
		int left = box.x + 26, right = box.x + box.width - 10;
		boolean hover = box.contains(mx, my);
		g.setColor(hover ? INPUT_BACKGROUND : USER_BUBBLE);
		g.fillRoundRect(box.x, box.y, box.width, box.height, 14, 14);
		g.setColor(hover ? SECONDARY_TEXT : USER_BUBBLE_BORDER);
		g.drawRoundRect(box.x, box.y, box.width - 1, box.height - 1, 14, 14);
		drawDisclosure(g, box.x + 12, cy, m.expanded, TEXT_COLOR);
		g.setFont(theme.small);
		ChatMessage.MessageState state = m.state;
		boolean running = state == ChatMessage.MessageState.STREAMING;
		boolean canStop = running && log.stop != null;
		if (canStop) {
			int width = small.stringWidth("Stop") + 18;
			Rectangle stop = new Rectangle(right - width, cy - 11, width, 22);
			g.setColor(stop.contains(mx, my) ? ERROR_CARD : BUTTON_HOVER);
			g.fillRoundRect(stop.x, stop.y, width, stop.height, 10, 10);
			g.setColor(stop.contains(mx, my) ? ERROR_COLOR : TEXT_COLOR);
			g.drawString("Stop", stop.x + 9, NeuUI.baseline(small, cy));
			hits.add(new ChatMarkdown.Hit(stop, HIT_STOP_CHILD, null, m));
			right = stop.x - 10;
		}
		String status = switch (state) {
		case COMPLETE -> "Completed";
		case ERROR -> "Failed";
		case CANCELLED -> "Cancelled";
		default -> canStop ? "Running" : "Stopping";
		};
		long elapsed = log.elapsedMillis();
		String time = elapsed < 1000 && !running ? elapsed + "ms" : formatElapsed(elapsed);
		String detail = status + " · " + time;
		right -= small.stringWidth(detail);
		g.setColor(switch (state) {
		case COMPLETE -> SUCCESS_COLOR;
		case ERROR -> ERROR_COLOR;
		case CANCELLED -> SECONDARY_TEXT;
		default -> NeuUI.INFO;
		});
		g.drawString(detail, right, NeuUI.baseline(small, cy));
		if (running) {
			drawSpinner(g, right - 12, cy, NeuUI.INFO, System.currentTimeMillis());
			right -= 22;
		}
		g.setColor(TEXT_COLOR);
		g.setFont(theme.bold);
		String title = "Subagent " + log.id;
		g.drawString(title, left, NeuUI.baseline(bold, cy));
		int modelX = left + bold.stringWidth(title) + 10;
		g.setColor(SECONDARY_TEXT);
		g.setFont(theme.small);
		String metadata = log.model;
		if (m.expanded) {
			int calls = 0;
			for (ChatMessage child : log.transcript.messages) if (child.isToolCall()) calls++;
			metadata = calls + (calls == 1 ? " tool call" : " tool calls");
		}
		g.drawString(ellipsize(small, metadata, Math.max(0, right - modelX - 10)), modelX, NeuUI.baseline(small, cy));
		int baseline = box.y + box.height - 8 - small.getDescent();
		int textRight = box.x + box.width - 10;
		Rectangle toggle = new Rectangle(box);
		if (canStop) toggle.width -= small.stringWidth("Stop") + 28;
		if (log.access != null) {
			String label = log.showingAccess ? "Back to log"
					: "Access · " + log.toolCount + (log.toolCount == 1 ? " tool" : " tools");
			int width = small.stringWidth(label) + 12;
			Rectangle button = new Rectangle(textRight - width, baseline - small.getAscent() - 2,
					width, small.getHeight() + 4);
			g.setColor(button.contains(mx, my) ? BUTTON_HOVER : USER_BUBBLE_BORDER);
			g.fillRoundRect(button.x, button.y, button.width, button.height, 9, 9);
			g.setColor(button.contains(mx, my) ? TEXT_COLOR : NeuUI.INFO);
			g.drawString(label, button.x + 6, baseline);
			hits.add(new ChatMarkdown.Hit(button, HIT_ACCESS, null, m));
			textRight = button.x - 8;
			toggle.width = button.x - box.x;
		}
		g.setColor(SECONDARY_TEXT);
		g.drawString(ellipsize(small, m.expanded ? log.model : log.summary, textRight - left), left, baseline);
		hits.add(new ChatMarkdown.Hit(toggle, HIT_SUBAGENT, null, m));
	}

	private void drawUserMessage(Graphics2D g2d, ChatMessage m, Rectangle box, boolean hover, int mx, int my,
			List<ChatMarkdown.Hit> hits) {
		int maxBubble = userBubbleMax(box.width);
		int inner = maxBubble - USER_PAD_X * 2;
		List<Rectangle> thumbs = thumbLayout(m.images, inner, MESSAGE_THUMB);
		boolean hasText = !m.content.isBlank() || thumbs.isEmpty();
		ChatMarkdown.Layout layout = layoutFor(g2d, m, Kind.USER, inner);
		int contentWidth = Math.max(hasText ? layout.contentWidth : 0, extentX(thumbs));
		int bubbleWidth = Math.min(maxBubble, Math.max(40, contentWidth + USER_PAD_X * 2));
		int bx = box.x + box.width - bubbleWidth;
		g2d.setColor(USER_BUBBLE);
		g2d.fillRoundRect(bx, box.y, bubbleWidth, box.height, 16, 16);
		g2d.setColor(hover ? Colors.gray : USER_BUBBLE_BORDER);
		g2d.drawRoundRect(bx, box.y, bubbleWidth, box.height, 16, 16);
		int textHeight = 0;
		if (hasText) {
			ChatMarkdown.draw(g2d, theme, layout, bx + USER_PAD_X, box.y + USER_PAD_Y, TEXT_COLOR, 0, 0, mx, my, hits,
					m);
			textHeight = layout.height + THUMB_GAP;
		}
		for (int i = 0; i < thumbs.size(); i++) {
			Rectangle thumb = thumbs.get(i);
			thumb.translate(bx + USER_PAD_X, box.y + USER_PAD_Y + textHeight);
			drawThumbnail(g2d, m.images.get(i), thumb, thumb.contains(mx, my));
			hits.add(new ChatMarkdown.Hit(thumb, HIT_IMAGE, m.images.get(i).getPath(), m));
		}
		if (hover) {
			drawMessageActions(g2d, m, bx - 8, box.y + 2, true, mx, my, hits);
		}
	}

	private void drawAssistantMessage(Graphics2D g2d, ChatMessage m, Rectangle box, boolean hover, int mx, int my,
			List<ChatMarkdown.Hit> hits) {
		long now = System.currentTimeMillis();
		boolean streaming = m.state == ChatMessage.MessageState.STREAMING;
		FontMetrics fm = g2d.getFontMetrics(theme.body);
		int dotY = box.y + fm.getHeight() / 2;
		Color accent = Neu.neuColor;
		if (streaming) {
			int alpha = (int) (150 + 105 * Math.sin(now * 0.006));
			accent = new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), Math.max(0, Math.min(255, alpha)));
		}
		g2d.setColor(accent);
		g2d.fillOval(box.x + 3, dotY - 4, 8, 8);

		ChatMarkdown.Layout layout = layoutFor(g2d, m, Kind.ASSISTANT, box.width - GUTTER);
		int obfuscate = 0;
		if (streaming) {
			int window = Math.min(ChatMessage.STREAM_DECRYPT_WINDOW, layout.textLength);
			int revealed = (int) (Math.max(0, now - m.lastContentUpdateTime)
					/ ChatMessage.STREAM_DECRYPT_SPEED_MS_PER_CHAR);
			obfuscate = Math.max(0, window - revealed);
		}
		ChatMarkdown.draw(g2d, theme, layout, box.x + GUTTER, box.y, TEXT_COLOR, obfuscate, now, mx, my, hits, m);
		if (hover && !streaming && !m.content.isBlank()) {
			drawMessageActions(g2d, m, box.x + box.width, box.y - 2, true, mx, my, hits);
		}
	}

	private void drawStatusMessage(Graphics2D g2d, ChatMessage m, Rectangle box, int mx, int my,
			List<ChatMarkdown.Hit> hits) {
		FontMetrics fm = g2d.getFontMetrics(theme.body);
		int cy = box.y + fm.getHeight() / 2;
		g2d.setColor(FAINT_TEXT);
		g2d.drawOval(box.x + 4, cy - 3, 6, 6);
		ChatMarkdown.Layout layout = layoutFor(g2d, m, Kind.STATUS, box.width - GUTTER);
		ChatMarkdown.draw(g2d, theme, layout, box.x + GUTTER, box.y, SECONDARY_TEXT, 0, 0, mx, my, hits, m);
	}

	private void drawErrorMessage(Graphics2D g2d, ChatMessage m, Rectangle box, boolean hover, int mx, int my,
			List<ChatMarkdown.Hit> hits) {
		g2d.setColor(ERROR_CARD);
		g2d.fillRoundRect(box.x, box.y, box.width, box.height, 12, 12);
		g2d.setColor(new Color(ERROR_COLOR.getRed(), ERROR_COLOR.getGreen(), ERROR_COLOR.getBlue(), 160));
		g2d.drawRoundRect(box.x, box.y, box.width, box.height, 12, 12);
		FontMetrics fm = g2d.getFontMetrics(theme.body);
		int cx = box.x + CARD_PAD + 6;
		int cy = box.y + CARD_PAD + fm.getHeight() / 2;
		g2d.setColor(ERROR_COLOR);
		g2d.fillOval(cx - 6, cy - 6, 12, 12);
		g2d.setColor(Colors.black);
		g2d.fillRect(cx - 1, cy - 4, 2, 5);
		g2d.fillRect(cx - 1, cy + 2, 2, 2);
		ChatMarkdown.Layout layout = layoutFor(g2d, m, Kind.ERROR, box.width - GUTTER - CARD_PAD * 2);
		ChatMarkdown.draw(g2d, theme, layout, box.x + CARD_PAD + GUTTER, box.y + CARD_PAD, TEXT_COLOR, 0, 0, mx, my,
				hits, m);
		if (hover) {
			drawMessageActions(g2d, m, box.x + box.width - 6, box.y + 4, false, mx, my, hits);
		}
	}

	/** Tool name without the CLI's MCP prefix, e.g. "mcp__neu__get_graph" -> "get_graph". */
	private static String toolName(ChatMessage m) {
		String content = m.content;
		int newline = content.indexOf('\n');
		String name = (newline < 0 ? content : content.substring(0, newline)).substring("Tool: ".length()).strip();
		if (name.startsWith("mcp__")) {
			int second = name.indexOf("__", 5);
			if (second > 0) {
				name = name.substring(second + 2);
			}
		}
		return name;
	}

	private static ToolDetails detailsFor(ChatMessage m) {
		ToolDetails.Result result = m.toolResult;
		if (m.details == null || m.detailsVersion != m.version || m.renderedResult != result) {
			m.detailsVersion = m.version;
			m.renderedResult = result;
			m.details = new ToolDetails(toolDetail(m), result, m.state == ChatMessage.MessageState.ERROR, m.toolInput);
		}
		return m.details;
	}

	private static String toolDetail(ChatMessage m) {
		int newline = m.content.indexOf('\n');
		return newline < 0 ? "" : m.content.substring(newline + 1).strip();
	}

	/** One line describing the call: its result once there is one, else its arguments. */
	private static String toolSummary(ChatMessage m) {
		ToolDetails.Result result = m.toolResult;
		if (result != null) {
			String summary = result.summary();
			if (!summary.isEmpty()) return summary;
		}
		String detail = toolDetail(m);
		int arrow = detail.lastIndexOf("\n→ ");
		String source = arrow >= 0 ? detail.substring(arrow + 3) : detail.startsWith("→ ") ? detail.substring(2) : detail;
		if (source.startsWith("{") || source.startsWith("[")) return "JSON";
		for (String line : source.split("\n")) {
			String trimmed = line.strip();
			if (!trimmed.isEmpty() && !trimmed.equals("{") && !trimmed.equals("[")) {
				return trimmed.replaceAll("\\s+", " ");
			}
		}
		return "";
	}

	private void drawToolMessage(Graphics2D g2d, ChatMessage m, Rectangle box, boolean hover, int mx, int my,
			List<ChatMarkdown.Hit> hits) {
		int rowH = toolRowHeight(g2d);
		Rectangle row = new Rectangle(box.x - 4, box.y, box.width + 4, rowH);
		boolean rowHover = row.contains(mx, my);
		if (rowHover) {
			g2d.setColor(ROW_HOVER);
			g2d.fillRoundRect(row.x, row.y, row.width, row.height, 8, 8);
		}
		int cy = box.y + rowH / 2;
		long now = System.currentTimeMillis();
		switch (m.state) {
		case STREAMING:
		case SENDING:
		case WAITING:
			drawSpinner(g2d, box.x + 7, cy, Neu.neuColor, now);
			break;
		case ERROR:
			drawCross(g2d, box.x + 7, cy, ERROR_COLOR);
			break;
		case CANCELLED:
			g2d.setColor(SECONDARY_TEXT);
			g2d.fillRect(box.x + 3, cy, 8, 2);
			break;
		default:
			drawCheck(g2d, box.x + 7, cy, SUCCESS_COLOR);
			break;
		}

		FontMetrics bold = g2d.getFontMetrics(theme.bold);
		FontMetrics body = g2d.getFontMetrics(theme.body);
		int baseline = cy + body.getAscent() / 2 - 1;
		int tx = box.x + GUTTER;
		String name = toolName(m);
		int chevronSpace = 18;
		g2d.setFont(theme.bold);
		g2d.setColor(m.state == ChatMessage.MessageState.ERROR ? ERROR_COLOR : TEXT_COLOR);
		String shownName = ellipsize(bold, name, box.width - GUTTER - chevronSpace);
		g2d.drawString(shownName, tx, baseline);
		tx += bold.stringWidth(shownName) + 10;
		String summary = toolSummary(m);
		int room = box.x + box.width - chevronSpace - tx;
		if (!summary.isEmpty() && room > 30) {
			g2d.setFont(theme.body);
			g2d.setColor(SECONDARY_TEXT);
			g2d.drawString(ellipsize(body, summary, room), tx, baseline);
		}
		boolean hasDetail = !toolDetail(m).isBlank();
		if (hasDetail) {
			drawDisclosure(g2d, box.x + box.width - 10, cy, m.expanded, rowHover ? TEXT_COLOR : SECONDARY_TEXT);
			hits.add(new ChatMarkdown.Hit(row, HIT_TOOL, null, m));
		}
		if (m.expanded && hasDetail) {
			ToolDetails details = detailsFor(m);
			details.measure(g2d, theme, box.width - GUTTER);
			details.draw(g2d, box.x + GUTTER, box.y + rowH + 4, mx, my, hits, m);
		}
	}

	/** The header of a folded run of tool calls: "12 tool calls" and a chevron that shows them all. */
	private void drawGroupHeader(Graphics2D g2d, Row group, Rectangle box, int mx, int my,
			List<ChatMarkdown.Hit> hits) {
		int rowH = box.height;
		Rectangle row = new Rectangle(box.x - 4, box.y, box.width + 4, rowH);
		boolean rowHover = row.contains(mx, my);
		if (rowHover) {
			g2d.setColor(ROW_HOVER);
			g2d.fillRoundRect(row.x, row.y, row.width, row.height, 8, 8);
		}
		boolean expanded = group.head().groupExpanded;
		int cy = box.y + rowH / 2;
		drawDisclosure(g2d, box.x + 7, cy, expanded, rowHover ? TEXT_COLOR : SECONDARY_TEXT);
		FontMetrics body = g2d.getFontMetrics(theme.body);
		int baseline = cy + body.getAscent() / 2 - 1;
		String label = group.tools() + " tool calls"
				+ (group.thoughts() > 0 ? ", " + group.thoughts() + (group.thoughts() == 1 ? " thought" : " thoughts")
						: "");
		g2d.setFont(theme.body);
		g2d.setColor(rowHover ? TEXT_COLOR : SECONDARY_TEXT);
		int right = box.x + box.width;
		String shownLabel = ellipsize(body, label, box.width - GUTTER);
		g2d.drawString(shownLabel, box.x + GUTTER, baseline);
		int tx = box.x + GUTTER + body.stringWidth(shownLabel) + 12;
		hits.add(new ChatMarkdown.Hit(row, HIT_GROUP, null, group.head()));
		ChatMessage latest = group.latest();
		if (expanded || latest == null || right - tx < 60) {
			return;
		}
		// Collapsed: the newest step sits on this same row.
		g2d.setColor(FAINT_TEXT);
		g2d.fillOval(tx - 7, cy - 1, 3, 3);
		tx += 6;
		boolean thinking = latest.thinking;
		boolean running = latest.state == ChatMessage.MessageState.STREAMING
				|| latest.state == ChatMessage.MessageState.SENDING
				|| latest.state == ChatMessage.MessageState.WAITING;
		int ix = tx + 7;
		if (running) {
			drawSpinner(g2d, ix, cy, thinking ? SECONDARY_TEXT : Neu.neuColor, System.currentTimeMillis());
		} else if (thinking) {
			g2d.setColor(FAINT_TEXT);
			for (int i = 0; i < 3; i++) {
				g2d.fillOval(tx + 2 + i * 4, cy - 1, 3, 3);
			}
		} else if (latest.state == ChatMessage.MessageState.ERROR) {
			drawCross(g2d, ix, cy, ERROR_COLOR);
		} else if (latest.state == ChatMessage.MessageState.CANCELLED) {
			g2d.setColor(SECONDARY_TEXT);
			g2d.fillRect(tx + 3, cy, 8, 2);
		} else {
			drawCheck(g2d, ix, cy, SUCCESS_COLOR);
		}
		tx += 20;
		String name;
		if (thinking) {
			name = running ? "Thinking…" : "Thought";
			g2d.setFont(theme.body);
			g2d.setColor(SECONDARY_TEXT);
		} else {
			name = toolName(latest);
			g2d.setFont(theme.bold);
			g2d.setColor(latest.state == ChatMessage.MessageState.ERROR ? ERROR_COLOR : TEXT_COLOR);
		}
		FontMetrics nameFm = g2d.getFontMetrics();
		String shownName = ellipsize(nameFm, name, Math.max(0, right - tx));
		g2d.drawString(shownName, tx, baseline);
	}

	/**
	 * The model's reasoning as one collapsible row: "Thinking" with its latest
	 * line while it streams, then its first line; the whole text when expanded.
	 */
	private void drawThinkingMessage(Graphics2D g2d, ChatMessage m, Rectangle box, int mx, int my,
			List<ChatMarkdown.Hit> hits) {
		int rowH = toolRowHeight(g2d);
		Rectangle row = new Rectangle(box.x - 4, box.y, box.width + 4, rowH);
		boolean rowHover = row.contains(mx, my);
		if (rowHover) {
			g2d.setColor(ROW_HOVER);
			g2d.fillRoundRect(row.x, row.y, row.width, row.height, 8, 8);
		}
		int cy = box.y + rowH / 2;
		boolean streaming = m.state == ChatMessage.MessageState.STREAMING;
		if (streaming) {
			drawSpinner(g2d, box.x + 7, cy, SECONDARY_TEXT, System.currentTimeMillis());
		} else {
			g2d.setColor(FAINT_TEXT);
			for (int i = 0; i < 3; i++) {
				g2d.fillOval(box.x + 2 + i * 4, cy - 1, 3, 3);
			}
		}
		FontMetrics body = g2d.getFontMetrics(theme.body);
		int baseline = cy + body.getAscent() / 2 - 1;
		int tx = box.x + GUTTER;
		int chevronSpace = 18;
		String title = streaming ? "Thinking…" : "Thought";
		g2d.setFont(theme.body);
		g2d.setColor(SECONDARY_TEXT);
		g2d.drawString(title, tx, baseline);
		tx += body.stringWidth(title) + 10;
		String summary = thinkingSummary(m.content, streaming);
		int room = box.x + box.width - chevronSpace - tx;
		if (!summary.isEmpty() && room > 30) {
			g2d.setColor(FAINT_TEXT);
			g2d.drawString(ellipsize(body, summary, room), tx, baseline);
		}
		if (!m.content.isBlank()) {
			drawDisclosure(g2d, box.x + box.width - 10, cy, m.expanded, rowHover ? TEXT_COLOR : SECONDARY_TEXT);
			hits.add(new ChatMarkdown.Hit(row, HIT_TOOL, null, m));
		}
		if (m.expanded && !m.content.isBlank()) {
			ChatMarkdown.Layout layout = layoutFor(g2d, m, Kind.THINKING, box.width - GUTTER);
			ChatMarkdown.draw(g2d, theme, layout, box.x + GUTTER, box.y + rowH + 4, SECONDARY_TEXT, 0, 0, mx, my,
					hits, m);
		}
	}

	/** The line a collapsed thinking row shows: the newest one while streaming, else the first. */
	static String thinkingSummary(String content, boolean newest) {
		String[] lines = content == null ? new String[0] : content.strip().split("\n");
		for (int i = 0; i < lines.length; i++) {
			String line = lines[newest ? lines.length - 1 - i : i].strip();
			if (!line.isEmpty()) {
				return line.replaceAll("\\s+", " ");
			}
		}
		return "";
	}

	private void drawInteractiveMessage(Graphics2D g2d, ChatMessage m, Rectangle box, int mx, int my,
			List<ChatMarkdown.Hit> hits) {
		boolean waiting = m.state == ChatMessage.MessageState.WAITING;
		g2d.setColor(Colors.black);
		g2d.fillRoundRect(box.x, box.y, box.width, box.height, 14, 14);
		Stroke oldStroke = g2d.getStroke();
		g2d.setStroke(new BasicStroke(waiting ? 1.6f : 1f));
		g2d.setColor(waiting ? Neu.neuColor : USER_BUBBLE_BORDER);
		g2d.drawRoundRect(box.x, box.y, box.width, box.height, 14, 14);
		g2d.setStroke(oldStroke);

		ChatMarkdown.Layout layout = layoutFor(g2d, m, Kind.INTERACTIVE, box.width - CARD_PAD * 2);
		ChatMarkdown.draw(g2d, theme, layout, box.x + CARD_PAD, box.y + CARD_PAD, TEXT_COLOR, 0, 0, mx, my, hits, m);
		int y = box.y + CARD_PAD + layout.height;
		FontMetrics fm = g2d.getFontMetrics(theme.body);
		int bx = box.x + CARD_PAD;

		if (m.type == MessageType.CONFIRM && waiting && !m.confirmHandled) {
			int buttonsY = y + 12;
			m.confirmButtonBounds = new Rectangle(bx, buttonsY, 110, 28);
			m.cancelButtonBounds = new Rectangle(bx + 110 + 10, buttonsY, 110, 28);
			drawPillButton(g2d, m.confirmButtonBounds, "Confirm", SEND_BUTTON_COLOR, SEND_BUTTON_HOVER, mx, my);
			drawPillButton(g2d, m.cancelButtonBounds, "Cancel", Colors.darkgray, BUTTON_HOVER, mx, my);
		} else if (m.type == MessageType.ASK && waiting && !m.askHandled) {
			g2d.setFont(theme.body);
			g2d.setColor(SECONDARY_TEXT);
			g2d.drawString("Type your answer below, then press Enter or Submit", bx, y + 8 + fm.getAscent());
			int buttonsY = y + 8 + fm.getHeight() + 6;
			m.confirmButtonBounds = new Rectangle(bx, buttonsY, 110, 28);
			m.cancelButtonBounds = new Rectangle(bx + 110 + 10, buttonsY, 110, 28);
			drawPillButton(g2d, m.confirmButtonBounds, "Submit", SEND_BUTTON_COLOR, SEND_BUTTON_HOVER, mx, my);
			drawPillButton(g2d, m.cancelButtonBounds, "Cancel", Colors.darkgray, BUTTON_HOVER, mx, my);
		} else {
			m.confirmButtonBounds = null;
			m.cancelButtonBounds = null;
			if (m.type == MessageType.COUNTDOWN && waiting) {
				long remaining = Math.max(0L,
						m.countdownDurationMs - Math.max(0L, System.currentTimeMillis() - m.countdownStartTimeMs));
				Font timeFont = theme.body.deriveFont(18f);
				g2d.setFont(timeFont);
				FontMetrics tfm = g2d.getFontMetrics();
				String timeText = formatDuration(remaining);
				g2d.setColor(remaining <= 5000 ? ERROR_COLOR : TYPING_INDICATOR);
				g2d.drawString(timeText, box.x + (box.width - tfm.stringWidth(timeText)) / 2,
						y + 8 + tfm.getAscent());
			} else if (m.state == ChatMessage.MessageState.CANCELLED || m.state == ChatMessage.MessageState.ERROR) {
				g2d.setFont(theme.small);
				g2d.setColor(m.state == ChatMessage.MessageState.ERROR ? ERROR_COLOR : SECONDARY_TEXT);
				g2d.drawString(m.state == ChatMessage.MessageState.ERROR ? "Error" : "Cancelled", bx,
						y + 6 + g2d.getFontMetrics().getAscent());
			}
		}
	}

	private void drawPillButton(Graphics2D g2d, Rectangle r, String text, Color color, Color hoverColor, int mx,
			int my) {
		boolean hover = r.contains(mx, my);
		g2d.setColor(hover ? hoverColor : color);
		g2d.fillRoundRect(r.x, r.y, r.width, r.height, r.height, r.height);
		g2d.setFont(theme.body);
		FontMetrics fm = g2d.getFontMetrics();
		g2d.setColor(Colors.white);
		g2d.drawString(text, r.x + (r.width - fm.stringWidth(text)) / 2, r.y + (r.height + fm.getAscent()) / 2 - 2);
	}

	/**
	 * Copy button plus the time the message was sent, drawn on hover. {@code anchorX}
	 * is the right edge of the group.
	 */
	private void drawMessageActions(Graphics2D g2d, ChatMessage m, int anchorX, int y, boolean showTime, int mx,
			int my, List<ChatMarkdown.Hit> hits) {
		int size = 20;
		Rectangle copy = new Rectangle(anchorX - size, y, size, size);
		boolean hover = copy.contains(mx, my);
		g2d.setColor(hover ? INPUT_BACKGROUND : Colors.black);
		g2d.fillRoundRect(copy.x, copy.y, copy.width, copy.height, 6, 6);
		g2d.setColor(hover ? Colors.gray : USER_BUBBLE_BORDER);
		g2d.drawRoundRect(copy.x, copy.y, copy.width, copy.height, 6, 6);
		g2d.setColor(hover ? TEXT_COLOR : SECONDARY_TEXT);
		g2d.drawRoundRect(copy.x + 5, copy.y + 7, 7, 8, 2, 2);
		g2d.drawRoundRect(copy.x + 8, copy.y + 4, 7, 8, 2, 2);
		hits.add(new ChatMarkdown.Hit(copy, ChatMarkdown.HIT_COPY, m.content, m));
		if (showTime) {
			g2d.setFont(theme.small);
			FontMetrics fm = g2d.getFontMetrics();
			String time = CLOCK.format(Instant.ofEpochMilli(m.timestamp).atZone(ZoneId.systemDefault()));
			int tw = fm.stringWidth(time);
			int tx = copy.x - 6 - tw;
			g2d.setColor(Colors.black);
			g2d.fillRect(tx - 3, y + 2, tw + 6, size - 4);
			g2d.setColor(SECONDARY_TEXT);
			g2d.drawString(time, tx, y + (size + fm.getAscent()) / 2 - 1);
		}
	}

	private static void drawSpinner(Graphics2D g2d, int cx, int cy, Color color, long now) {
		Stroke old = g2d.getStroke();
		g2d.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g2d.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 60));
		g2d.drawOval(cx - 5, cy - 5, 10, 10);
		g2d.setColor(color);
		int angle = (int) (-(now / 3) % 360);
		g2d.drawArc(cx - 5, cy - 5, 10, 10, angle, 100);
		g2d.setStroke(old);
	}

	static void drawCheck(Graphics2D g2d, int cx, int cy, Color color) {
		Stroke old = g2d.getStroke();
		g2d.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g2d.setColor(color);
		g2d.drawPolyline(new int[] { cx - 4, cx - 1, cx + 4 }, new int[] { cy, cy + 3, cy - 3 }, 3);
		g2d.setStroke(old);
	}

	private static void drawCross(Graphics2D g2d, int cx, int cy, Color color) {
		Stroke old = g2d.getStroke();
		g2d.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g2d.setColor(color);
		g2d.drawLine(cx - 3, cy - 3, cx + 3, cy + 3);
		g2d.drawLine(cx - 3, cy + 3, cx + 3, cy - 3);
		g2d.setStroke(old);
	}

	/** A chevron pointing right (collapsed) or down (expanded). */
	static void drawDisclosure(Graphics2D g2d, int cx, int cy, boolean expanded, Color color) {
		Stroke old = g2d.getStroke();
		g2d.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g2d.setColor(color);
		if (expanded) {
			g2d.drawPolyline(new int[] { cx - 4, cx, cx + 4 }, new int[] { cy - 2, cy + 2, cy - 2 }, 3);
		} else {
			g2d.drawPolyline(new int[] { cx - 2, cx + 2, cx - 2 }, new int[] { cy - 4, cy, cy + 4 }, 3);
		}
		g2d.setStroke(old);
	}

	private static String formatDuration(long millis) {
		long totalSeconds = Math.max(0L, millis) / 1000L;
		long minutes = totalSeconds / 60L;
		long seconds = totalSeconds % 60L;
		long centiseconds = (Math.max(0L, millis) % 1000L) / 10L;
		return String.format("%02d:%02d.%02d", minutes, seconds, centiseconds);
	}

	// ------------------------------------------------------------------
	// Composer
	// ------------------------------------------------------------------

	private boolean hasPendingAsk() {
		for (int i = messages.size() - 1; i >= 0; i--) {
			ChatMessage message = messages.get(i);
			if (message.type == MessageType.ASK && !message.askHandled
					&& message.getState() == ChatMessage.MessageState.WAITING) {
				return true;
			}
		}
		return false;
	}

	private void drawComposer(Graphics2D g2d, int mx, int my) {
		Rectangle r = composerRect;
		boolean asking = hasPendingAsk();
		Stroke oldStroke = g2d.getStroke();
		NeuUI.input(g2d, r, asking ? 1f : isFocused() ? 0.6f : 0f, false);
		g2d.setStroke(oldStroke);

		for (int i = 0; i < attachmentBounds.size() && i < attachments.size(); i++) {
			Rectangle thumb = attachmentBounds.get(i);
			drawThumbnail(g2d, attachments.get(i), thumb, thumb.contains(mx, my));
			Rectangle x = attachmentRemoveBounds.get(i);
			boolean hoverX = x.contains(mx, my);
			g2d.setColor(hoverX ? CLEAR_BUTTON_COLOR : new Color(0, 0, 0, 190));
			g2d.fillOval(x.x, x.y, x.width, x.height);
			drawCross(g2d, x.x + x.width / 2, x.y + x.height / 2, Colors.white);
		}

		drawInputText(g2d);

		if (getInputText().isEmpty()) {
			g2d.setFont(theme.input);
			g2d.setColor(SECONDARY_TEXT);
			String placeholder = asking ? "Type your answer…"
					: conversation.isRunning() ? "Add a note for the agent…"
							: !attachments.isEmpty() ? "Say what to do with the attachments…"
									: "Ask the agent to build or change this graph…";
			g2d.drawString(ellipsize(g2d.getFontMetrics(), placeholder, inputTextRect.width), inputTextRect.x,
					inputTextRect.y + inputFm.getAscent());
		}

		if (maxInputScrollOffset > 0) {
			int railH = inputTextRect.height;
			int thumbH = Math.max(12, (railH * railH) / (railH + maxInputScrollOffset));
			int thumbY = inputTextRect.y + (inputScrollOffset * (railH - thumbH)) / maxInputScrollOffset;
			g2d.setColor(BUTTON_HOVER);
			g2d.fillRoundRect(r.x + r.width - 7, thumbY, 3, thumbH, 3, 3);
		}

		// Action row: hints on the left, stop/send on the right
		int rowTop = r.y + r.height - 6 - ACTION_ROW;
		g2d.setFont(theme.small);
		FontMetrics sfm = g2d.getFontMetrics();
		int hintBaseline = rowTop + (ACTION_ROW + sfm.getAscent()) / 2 - 1;
		int hintRight = snipButton.x - 10;
		String hint;
		if (historyIndex != -1) {
			hint = "history " + (historyIndex + 1) + "/" + messageHistory.size() + "  ·  down for newer  ·  esc clear";
		} else if (asking) {
			hint = "enter submit answer  ·  shift+enter new line";
		} else {
			hint = "@ projects  ·  / commands  ·  snip or drop files  ·  shift+enter new line";
		}
		g2d.setColor(historyIndex != -1 ? TYPING_INDICATOR : FAINT_TEXT);
		g2d.drawString(ellipsize(sfm, hint, hintRight - r.x - INPUT_PAD_X), r.x + INPUT_PAD_X, hintBaseline);

		drawSnipButton(g2d, mx, my);
		if (stopButton.width > 0) {
			boolean stopping = conversation.isStopping();
			boolean hover = stopButton.contains(mx, my);
			g2d.setColor(stopping ? Colors.orange : hover ? Colors.red : Colors.darkred);
			g2d.fillOval(stopButton.x, stopButton.y, stopButton.width, stopButton.height);
			g2d.setColor(Colors.white);
			int cx = stopButton.x + stopButton.width / 2;
			int cy = stopButton.y + stopButton.height / 2;
			g2d.fillRoundRect(cx - 5, cy - 5, 10, 10, 3, 3);
		}
		if (sendButton.width > 0) {
			boolean canSend = canSend();
			boolean hover = sendButton.contains(mx, my);
			Color accent = NeuUI.accent();
			g2d.setColor(canSend ? (hover ? NeuUI.mix(accent, Color.white, 0.14f) : accent) : BUTTON_HOVER);
			g2d.fillOval(sendButton.x, sendButton.y, sendButton.width, sendButton.height);
			g2d.setColor(canSend ? NeuUI.readableOn(accent) : SECONDARY_TEXT);
			int cx = sendButton.x + sendButton.width / 2;
			int cy = sendButton.y + sendButton.height / 2;
			Stroke old = g2d.getStroke();
			g2d.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g2d.drawLine(cx, cy + 6, cx, cy - 6);
			g2d.drawPolyline(new int[] { cx - 5, cx, cx + 5 }, new int[] { cy - 1, cy - 6, cy - 1 }, 3);
			g2d.setStroke(old);
		}
	}

	/** A crop-marks glyph: two corner brackets with a dashed region between them. */
	private void drawSnipButton(Graphics2D g2d, int mx, int my) {
		Rectangle b = snipButton;
		boolean hover = b.contains(mx, my);
		boolean full = attachments.size() >= MAX_ATTACHMENTS;
		if (hover && !full || snipping) {
			g2d.setColor(BUTTON_HOVER);
			g2d.fillOval(b.x, b.y, b.width, b.height);
		}
		Color ink = full ? FAINT_TEXT : hover || snipping ? TEXT_COLOR : SECONDARY_TEXT;
		int cx = b.x + b.width / 2;
		int cy = b.y + b.height / 2;
		Stroke old = g2d.getStroke();
		g2d.setColor(ink);
		g2d.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g2d.drawPolyline(new int[] { cx - 7, cx - 7, cx - 2 }, new int[] { cy - 2, cy - 7, cy - 7 }, 3);
		g2d.drawPolyline(new int[] { cx + 2, cx + 7, cx + 7 }, new int[] { cy + 7, cy + 7, cy + 2 }, 3);
		g2d.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] { 2f, 2f },
				0f));
		g2d.drawRect(cx - 4, cy - 4, 8, 8);
		g2d.setStroke(old);
	}

	/** Paints an attachment filling {@code r}: a picture cropped to its rounded corners, or a file card. */
	private void drawThumbnail(Graphics2D g2d, File image, Rectangle r, boolean hover) {
		if (showsAsCard(image)) {
			drawFileCard(g2d, image, r, hover);
			return;
		}
		BufferedImage thumb = thumbnail(image);
		Graphics2D g = (Graphics2D) g2d.create();
		try {
			RoundRectangle2D shape = new RoundRectangle2D.Float(r.x, r.y, r.width, r.height, 10, 10);
			g.setColor(INPUT_BACKGROUND);
			g.fill(shape);
			if (thumb != null) {
				g.clip(shape);
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
				// Cover the box, cropping whichever side overflows.
				double scale = Math.max(r.width / (double) thumb.getWidth(), r.height / (double) thumb.getHeight());
				int w = (int) Math.ceil(thumb.getWidth() * scale);
				int h = (int) Math.ceil(thumb.getHeight() * scale);
				g.drawImage(thumb, r.x + (r.width - w) / 2, r.y + (r.height - h) / 2, w, h, null);
				if (isVideoFile(image)) {
					drawPlayGlyph(g, r);
				}
				g.setClip(g2d.getClip());
			} else {
				g.setFont(theme.small);
				g.setColor(SECONDARY_TEXT);
				String label = !thumbnailsFailed.contains(image) ? "…" : image.isFile() ? "image" : "missing";
				FontMetrics fm = g.getFontMetrics();
				g.drawString(label, r.x + (r.width - fm.stringWidth(label)) / 2,
						r.y + (r.height + fm.getAscent()) / 2 - 2);
			}
			g.setColor(hover ? Colors.gray : USER_BUBBLE_BORDER);
			g.draw(shape);
		} finally {
			g.dispose();
		}
	}

	/** A small play badge centred on a video's frame. */
	private static void drawPlayGlyph(Graphics2D g, Rectangle r) {
		int d = Math.max(14, Math.min(28, Math.min(r.width, r.height) / 2));
		int cx = r.x + r.width / 2;
		int cy = r.y + r.height / 2;
		g.setColor(new Color(0, 0, 0, 150));
		g.fillOval(cx - d / 2, cy - d / 2, d, d);
		int t = d / 3;
		Polygon play = new Polygon(new int[] { cx - t / 2, cx - t / 2, cx + t * 2 / 3 },
				new int[] { cy - t * 2 / 3, cy + t * 2 / 3, cy }, 3);
		g.setColor(Colors.white);
		g.fillPolygon(play);
	}

	/** A file that has no picture to show: its type badge, name and size. */
	private void drawFileCard(Graphics2D g2d, File file, Rectangle r, boolean hover) {
		Graphics2D g = (Graphics2D) g2d.create();
		try {
			RoundRectangle2D shape = new RoundRectangle2D.Float(r.x, r.y, r.width, r.height, 10, 10);
			g.setColor(INPUT_BACKGROUND);
			g.fill(shape);
			g.clip(shape);
			int pad = Math.max(6, r.height / 8);
			int badge = Math.min(r.height - pad * 2, 40);
			int bx = r.x + pad;
			int by = r.y + (r.height - badge) / 2;
			String type = file.isDirectory() ? "DIR" : fileTypeLabel(file);
			g.setColor(fileTypeColor(file));
			g.fillRoundRect(bx, by, badge, badge, 8, 8);
			g.setFont(theme.small.deriveFont(Font.BOLD, Math.max(8f, Math.min(11f, badge / 3.2f))));
			FontMetrics bfm = g.getFontMetrics();
			g.setColor(Colors.white);
			g.drawString(type, bx + (badge - bfm.stringWidth(type)) / 2, by + (badge + bfm.getAscent()) / 2 - 2);

			int tx = bx + badge + pad;
			int textWidth = r.x + r.width - tx - (r.height <= ATTACH_THUMB ? 18 : pad);
			g.setFont(theme.small);
			FontMetrics fm = g.getFontMetrics();
			String detail = fileDetail(file);
			boolean twoLines = r.height >= fm.getHeight() * 2 + 4;
			int nameY = twoLines ? r.y + r.height / 2 - 2 : r.y + (r.height + fm.getAscent()) / 2 - 2;
			g.setColor(file.exists() ? TEXT_COLOR : SECONDARY_TEXT);
			g.drawString(ellipsize(fm, file.getName(), textWidth), tx, nameY);
			if (twoLines) {
				g.setColor(SECONDARY_TEXT);
				g.drawString(ellipsize(fm, detail, textWidth), tx, nameY + fm.getHeight());
			}
			g.setClip(g2d.getClip());
			g.setColor(hover ? Colors.gray : USER_BUBBLE_BORDER);
			g.draw(shape);
		} finally {
			g.dispose();
		}
	}

	/** The dashed "drop here" frame over the whole panel while files are dragged onto it. */
	private void drawDropOverlay(Graphics2D g2d) {
		Graphics2D g = (Graphics2D) g2d.create();
		try {
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setColor(new Color(BACKGROUND_COLOR.getRed(), BACKGROUND_COLOR.getGreen(), BACKGROUND_COLOR.getBlue(), 215));
			g.fillRect(0, 0, width, height);
			int inset = PADDING;
			g.setColor(Neu.neuColor);
			g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f,
					new float[] { 8f, 6f }, 0f));
			g.drawRoundRect(inset, inset, width - inset * 2, height - inset * 2, 16, 16);
			String title = attachments.size() >= MAX_ATTACHMENTS ? "This message is full"
					: "Drop to attach to your message";
			String sub = "Images, documents, videos and other files";
			g.setFont(theme.input.deriveFont(Font.BOLD));
			FontMetrics tfm = g.getFontMetrics();
			int cy = height / 2;
			g.setColor(TEXT_COLOR);
			g.drawString(title, (width - tfm.stringWidth(title)) / 2, cy);
			g.setFont(theme.small);
			FontMetrics sfm = g.getFontMetrics();
			g.setColor(SECONDARY_TEXT);
			g.drawString(sub, (width - sfm.stringWidth(sub)) / 2, cy + sfm.getHeight() + 4);
		} finally {
			g.dispose();
		}
	}

	/** Up to four letters of the file's extension, upper case, or "FILE". */
	private static String fileTypeLabel(File file) {
		String ext = extensionOf(file);
		if (ext.isEmpty()) {
			return "FILE";
		}
		ext = ext.toUpperCase(Locale.ROOT);
		return ext.length() > 4 ? ext.substring(0, 4) : ext;
	}

	private static Color fileTypeColor(File file) {
		if (file.isDirectory()) {
			return new Color(0x6E7681);
		}
		return switch (extensionOf(file)) {
		case "pdf" -> new Color(0xC2413B);
		case "doc", "docx", "rtf", "odt", "pages" -> new Color(0x2F6FD0);
		case "xls", "xlsx", "csv", "tsv", "ods", "numbers" -> new Color(0x2E8B57);
		case "ppt", "pptx", "key", "odp" -> new Color(0xD0742F);
		case "mp4", "m4v", "mov", "mkv", "webm", "avi", "mpg", "mpeg" -> new Color(0x8A4FD0);
		case "wav", "ogg", "mp3", "flac", "m4a", "mid", "midi" -> new Color(0xC23B8A);
		case "neu" -> Neu.neuColor;
		default -> new Color(0x57606A);
		};
	}

	/** "PDF · 2.4 MB", "Folder"… */
	private static String fileDetail(File file) {
		if (file.isDirectory()) {
			return "Folder";
		}
		if (!file.isFile()) {
			return "Missing";
		}
		String ext = extensionOf(file);
		return (ext.isEmpty() ? "File" : ext.toUpperCase(Locale.ROOT)) + "  ·  " + ChatMedia.humanSize(file.length());
	}

	private static String extensionOf(File file) {
		String name = file.getName();
		int dot = name.lastIndexOf('.');
		return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	private static boolean isVideoFile(File file) {
		return switch (extensionOf(file)) {
		case "mp4", "m4v", "mov", "mkv", "webm", "avi", "mpg", "mpeg" -> true;
		default -> false;
		};
	}

	/** True when a picture can be made for the file: an image, a video frame, a waveform or a 3D model. */
	private static boolean previewable(File file) {
		return file.isFile() && DynamicPreview.supportedPath(file.toPath());
	}

	/** True when the file is drawn as a card rather than a picture. */
	private boolean showsAsCard(File file) {
		return !previewable(file) || thumbnailsFailed.contains(file) && !DynamicPreview.imagePath(file.toPath());
	}

	/**
	 * Boxes for {@code images} as thumbnails {@code thumbHeight} tall, wrapping
	 * at {@code maxWidth}, relative to the top left of the area they fill.
	 */
	private List<Rectangle> thumbLayout(List<File> images, int maxWidth, int thumbHeight) {
		List<Rectangle> boxes = new ArrayList<>();
		int x = 0;
		int y = 0;
		int rowHeight = 0;
		for (File image : images) {
			// File cards stay compact; pictures get the full height.
			int h = showsAsCard(image) ? Math.min(thumbHeight, FILE_CARD_HEIGHT) : thumbHeight;
			int w = Math.min(maxWidth, thumbWidth(image, h));
			if (x > 0 && x + w > maxWidth) {
				x = 0;
				y += rowHeight + THUMB_GAP;
				rowHeight = 0;
			}
			boxes.add(new Rectangle(x, y, w, h));
			x += w + THUMB_GAP;
			rowHeight = Math.max(rowHeight, h);
		}
		return boxes;
	}

	/** The thumbnail's width at {@code height}, keeping its aspect within 1:2 and 3:1. */
	private int thumbWidth(File image, int height) {
		if (showsAsCard(image)) {
			return 170;
		}
		BufferedImage thumb = thumbnail(image);
		if (thumb == null) {
			return height * 4 / 3;
		}
		int w = Math.round(height * thumb.getWidth() / (float) thumb.getHeight());
		return Math.max(height / 2, Math.min(height * 3, w));
	}

	private static int extentX(List<Rectangle> boxes) {
		int right = 0;
		for (Rectangle box : boxes) {
			right = Math.max(right, box.x + box.width);
		}
		return right;
	}

	private static int extentY(List<Rectangle> boxes) {
		int bottom = 0;
		for (Rectangle box : boxes) {
			bottom = Math.max(bottom, box.y + box.height);
		}
		return bottom;
	}

	/** The cached thumbnail for {@code image}, or null while it loads in the background or if it cannot. */
	private BufferedImage thumbnail(File image) {
		BufferedImage cached = thumbnails.get(image);
		if (cached != null || !thumbnailsRequested.add(image)) {
			return cached;
		}
		ChatMedia.runAsync(() -> {
			try {
				BufferedImage thumb = DynamicPreview.thumbnail(image.toPath(), THUMB_MAX_SIDE, 0);
				if (thumb != null) {
					thumbnails.put(image, thumb);
					return;
				}
			} catch (Throwable e) {
				// Drawn as a placeholder, or as a file card.
			}
			thumbnailsFailed.add(image);
		});
		return null;
	}

	private static BufferedImage scaleDown(BufferedImage image, int maxSide) {
		int longest = Math.max(image.getWidth(), image.getHeight());
		if (longest <= maxSide) {
			return image;
		}
		double factor = maxSide / (double) longest;
		int w = Math.max(1, (int) Math.round(image.getWidth() * factor));
		int h = Math.max(1, (int) Math.round(image.getHeight() * factor));
		BufferedImage scaled = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = scaled.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.drawImage(image, 0, 0, w, h, null);
		g.dispose();
		return scaled;
	}

	// Span kinds used to color the input text
	private static final byte SPAN_PLAIN = 0;
	private static final byte SPAN_MENTION = 1;
	private static final byte SPAN_QUERY = 2;
	private static final byte SPAN_COMMAND = 3;
	private static final byte SPAN_CODE = 4;

	/** Per-character highlight kinds for one input line. */
	private byte[] spansFor(int lineIndex, String line) {
		byte[] spans = new byte[line.length()];
		if (lineIndex == 0 && line.startsWith("/")) {
			int end = 1;
			while (end < line.length() && !Character.isWhitespace(line.charAt(end))) {
				end++;
			}
			Arrays.fill(spans, 0, end, SPAN_COMMAND);
		}
		int tick = -1;
		for (int i = 0; i < line.length(); i++) {
			if (line.charAt(i) == '`') {
				if (tick < 0) {
					tick = i;
				} else {
					Arrays.fill(spans, tick, i + 1, SPAN_CODE);
					tick = -1;
				}
			}
		}
		if (suggestionsOpen && !suggestingCommands && suggestionAnchorLine == lineIndex) {
			int end = Math.min(line.length(), lineIndex == cursorLine ? cursorColumn : line.length());
			for (int i = Math.max(0, suggestionAnchorColumn); i < end; i++) {
				spans[i] = SPAN_QUERY;
			}
		}
		for (NeuFileMentions.Mention mention : mentions.findMentions(line)) {
			Arrays.fill(spans, mention.start(), Math.min(line.length(), mention.end()), SPAN_MENTION);
		}
		return spans;
	}

	private static Color spanColor(byte kind) {
		switch (kind) {
		case SPAN_MENTION:
			return MENTION_TEXT;
		case SPAN_QUERY:
			return MENTION_QUERY;
		case SPAN_COMMAND:
			return TYPING_INDICATOR;
		case SPAN_CODE:
			return ChatMarkdown.CODE_TEXT;
		default:
			return TEXT_COLOR;
		}
	}

	private void drawInputText(Graphics2D g2d) {
		g2d.setFont(theme.input);
		FontMetrics fm = inputFm;
		Rectangle tr = inputTextRect;
		Shape oldClip = g2d.getClip();
		g2d.clip(new Rectangle(tr.x - 4, tr.y, tr.width + 8, tr.height));

		List<WrappedLine> wrappedLines = wrapInputText(fm, tr.width);
		int lineHeight = fm.getHeight();
		int caretLine = caretVisualLine(wrappedLines);
		byte[][] spans = new byte[inputLines.size()][];
		Color accent = Neu.neuColor;
		Color badgeFill = new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 45);
		Color badgeBorder = new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 150);

		for (int i = 0; i < wrappedLines.size(); i++) {
			WrappedLine wl = wrappedLines.get(i);
			int y = tr.y + i * lineHeight - inputScrollOffset;
			if (y + lineHeight < tr.y || y > tr.y + tr.height) {
				continue;
			}
			String original = inputLines.get(wl.originalLine);
			if (spans[wl.originalLine] == null) {
				spans[wl.originalLine] = spansFor(wl.originalLine, original);
			}
			byte[] lineSpans = spans[wl.originalLine];

			// Mention badges behind the text
			int c = wl.startColumn;
			while (c < wl.endColumn) {
				if (lineSpans[c] != SPAN_MENTION) {
					c++;
					continue;
				}
				int end = c;
				while (end < wl.endColumn && lineSpans[end] == SPAN_MENTION) {
					end++;
				}
				int x1 = tr.x + fm.stringWidth(original.substring(wl.startColumn, c));
				int x2 = tr.x + fm.stringWidth(original.substring(wl.startColumn, end));
				g2d.setColor(badgeFill);
				g2d.fillRoundRect(x1 - 1, y + 1, x2 - x1 + 2, lineHeight - 2, 6, 6);
				g2d.setColor(badgeBorder);
				g2d.drawRoundRect(x1 - 1, y + 1, x2 - x1 + 2, lineHeight - 2, 6, 6);
				c = end;
			}

			if (hasInputSelection) {
				drawWrappedLineSelection(g2d, wl, tr.x, y, fm);
			}

			// Text, in runs of one color
			int run = wl.startColumn;
			while (run < wl.endColumn) {
				byte kind = lineSpans[run];
				int end = run;
				while (end < wl.endColumn && lineSpans[end] == kind) {
					end++;
				}
				int x = tr.x + fm.stringWidth(original.substring(wl.startColumn, run));
				g2d.setColor(spanColor(kind));
				g2d.drawString(original.substring(run, end), x, y + fm.getAscent());
				run = end;
			}

			if (isFocused() && cursorBlink && i == caretLine) {
				int col = Math.max(0, Math.min(cursorColumn - wl.startColumn, wl.text.length()));
				int caretX = tr.x + fm.stringWidth(wl.text.substring(0, col));
				g2d.setColor(Colors.white);
				g2d.fillRect(caretX, y + 2, 2, lineHeight - 4);
			}
		}
		g2d.setClip(oldClip);
	}

	// Helper class for wrapped lines in input area
	private static class WrappedLine {
		String text; // The actual text content of this wrapped line
		int originalLine; // Which original input line this belongs to
		int startColumn; // Starting column in the original line
		int endColumn; // Ending column in the original line

		public WrappedLine(String text, int originalLine, int startColumn, int endColumn) {
			this.text = text;
			this.originalLine = originalLine;
			this.startColumn = startColumn;
			this.endColumn = endColumn;
		}
	}

	/** Wraps the input at word boundaries, breaking inside a word only when it is wider than a line. */
	private List<WrappedLine> wrapInputText(FontMetrics fm, int maxWidth) {
		List<WrappedLine> wrappedLines = new ArrayList<>();
		for (int lineIndex = 0; lineIndex < inputLines.size(); lineIndex++) {
			String line = inputLines.get(lineIndex);
			if (line.isEmpty() || fm == null) {
				wrappedLines.add(new WrappedLine(line, lineIndex, 0, line.length()));
				continue;
			}
			int start = 0;
			while (start < line.length()) {
				int end = start;
				int w = 0;
				while (end < line.length()) {
					int cw = fm.charWidth(line.charAt(end));
					if (w + cw > maxWidth && end > start) {
						break;
					}
					w += cw;
					end++;
				}
				if (end < line.length()) {
					// Prefer breaking after the last space; a run of spaces stays on this line.
					int space = line.lastIndexOf(' ', end);
					if (space >= start && space < end) {
						end = space + 1;
					} else if (space == end) {
						while (end < line.length() && line.charAt(end) == ' ') {
							end++;
						}
					}
				}
				wrappedLines.add(new WrappedLine(line.substring(start, end), lineIndex, start, end));
				start = end;
			}
		}
		return wrappedLines;
	}

	/** The input as wrapped in the last frame. */
	private List<WrappedLine> currentWrap() {
		return wrapInputText(inputFm, inputWrapWidth);
	}

	/** Index of the wrapped line holding the caret. */
	private int caretVisualLine(List<WrappedLine> wrapped) {
		int fallback = 0;
		for (int i = 0; i < wrapped.size(); i++) {
			WrappedLine wl = wrapped.get(i);
			if (wl.originalLine != cursorLine) {
				continue;
			}
			if (cursorColumn >= wl.startColumn && cursorColumn < wl.endColumn) {
				return i;
			}
			fallback = i;
		}
		return fallback;
	}

	private void drawWrappedLineSelection(Graphics2D g2d, WrappedLine wrappedLine, int x, int y, FontMetrics fm) {
		int selStartLine = Math.min(selectionStartLine, selectionEndLine);
		int selEndLine = Math.max(selectionStartLine, selectionEndLine);
		boolean forward = selectionStartLine < selectionEndLine
				|| (selectionStartLine == selectionEndLine && selectionStartColumn <= selectionEndColumn);
		int selStartCol = forward ? selectionStartColumn : selectionEndColumn;
		int selEndCol = forward ? selectionEndColumn : selectionStartColumn;

		if (wrappedLine.originalLine < selStartLine || wrappedLine.originalLine > selEndLine) {
			return;
		}
		int startCol = 0;
		int endCol = wrappedLine.text.length();
		if (wrappedLine.originalLine == selStartLine) {
			startCol = Math.max(0, selStartCol - wrappedLine.startColumn);
		}
		if (wrappedLine.originalLine == selEndLine) {
			endCol = Math.min(wrappedLine.text.length(), selEndCol - wrappedLine.startColumn);
		}
		boolean lineBreakSelected = wrappedLine.originalLine < selEndLine
				&& wrappedLine.endColumn == inputLines.get(wrappedLine.originalLine).length();
		if (startCol < endCol || (lineBreakSelected && startCol <= endCol)) {
			int selectionX = x + fm.stringWidth(wrappedLine.text.substring(0, Math.max(0, Math.min(startCol,
					wrappedLine.text.length()))));
			int selectionWidth = fm.stringWidth(wrappedLine.text.substring(Math.max(0, startCol),
					Math.max(Math.max(0, startCol), endCol)));
			if (lineBreakSelected) {
				selectionWidth += fm.charWidth(' ');
			}
			g2d.setColor(SELECTION_COLOR);
			g2d.fillRect(selectionX, y + 1, selectionWidth, fm.getHeight() - 2);
		}
	}

	// ------------------------------------------------------------------
	// Suggestions popup
	// ------------------------------------------------------------------

	private void drawSuggestions(Graphics2D g2d, int mx, int my) {
		FontMetrics body = g2d.getFontMetrics(theme.body);
		FontMetrics small = g2d.getFontMetrics(theme.small);
		int rows = Math.min(SUGGESTION_ROWS, Math.max(1, suggestions.size()));
		int header = small.getHeight() + 10;
		int footer = small.getHeight() + 8;
		int h = header + rows * SUGGESTION_ROW_HEIGHT + footer;
		int y = Math.max(view.area.y, composerRect.y - h - 6);
		Rectangle r = new Rectangle(composerRect.x, y, composerRect.width, h);
		suggestionRect = r;
		suggestionRowBounds.clear();

		g2d.setColor(new Color(0x0D1117));
		g2d.fillRoundRect(r.x, r.y, r.width, r.height, 12, 12);
		g2d.setColor(USER_BUBBLE_BORDER);
		g2d.drawRoundRect(r.x, r.y, r.width, r.height, 12, 12);

		g2d.setFont(theme.small);
		g2d.setColor(SECONDARY_TEXT);
		String title;
		if (suggestingCommands) {
			title = "COMMANDS";
		} else if (suggestions.isEmpty()) {
			title = mentions.isIndexing() ? "INDEXING PROJECTS…"
					: "NO PROJECTS MATCH \"" + suggestionQuery.toUpperCase(Locale.ROOT) + "\"";
		} else {
			title = suggestionQuery.isEmpty() ? "RECENT PROJECTS" : "PROJECTS";
		}
		g2d.drawString(ellipsize(small, title, r.width - 24), r.x + 12, r.y + 6 + small.getAscent());

		Shape oldClip = g2d.getClip();
		g2d.clip(new Rectangle(r.x, r.y + header, r.width, rows * SUGGESTION_ROW_HEIGHT));
		for (int i = 0; i < rows && suggestionScroll + i < suggestions.size(); i++) {
			int index = suggestionScroll + i;
			Suggestion s = suggestions.get(index);
			Rectangle row = new Rectangle(r.x + 4, r.y + header + i * SUGGESTION_ROW_HEIGHT, r.width - 8,
					SUGGESTION_ROW_HEIGHT);
			suggestionRowBounds.add(row);
			boolean selected = index == suggestionIndex;
			if (selected) {
				g2d.setColor(BUTTON_HOVER);
				g2d.fillRoundRect(row.x, row.y + 1, row.width, row.height - 2, 8, 8);
				g2d.setColor(Neu.neuColor);
				g2d.fillRoundRect(row.x, row.y + 6, 3, row.height - 12, 3, 3);
			}
			int baseline = row.y + (row.height + body.getAscent()) / 2 - 2;
			int tx = row.x + 12;
			if (s.command() != null) {
				g2d.setFont(theme.bold);
				g2d.setColor(TYPING_INDICATOR);
				String name = "/" + s.command().name;
				g2d.drawString(name, tx, baseline);
				tx += Math.max(80, g2d.getFontMetrics().stringWidth(name) + 16);
				g2d.setFont(theme.body);
				g2d.setColor(SECONDARY_TEXT);
				g2d.drawString(ellipsize(body, s.command().description, row.x + row.width - 12 - tx), tx, baseline);
			} else {
				NeuFileMentions.Entry entry = s.file();
				ChatMarkdown.drawDocIcon(g2d, tx, row.y + (row.height - 10) / 2, selected ? MENTION_TEXT : SECONDARY_TEXT);
				tx += 16;
				String age = formatAge(entry.modified());
				int ageWidth = small.stringWidth(age);
				int right = row.x + row.width - 12 - ageWidth - 12;
				g2d.setFont(theme.body);
				g2d.setColor(TEXT_COLOR);
				String name = ellipsize(body, entry.name(), right - tx);
				g2d.drawString(name, tx, baseline);
				tx += body.stringWidth(name) + 10;
				if (!entry.folder().isEmpty() && right - tx > 30) {
					g2d.setColor(SECONDARY_TEXT);
					g2d.drawString(ellipsize(body, entry.folder() + "/", right - tx), tx, baseline);
				}
				g2d.setFont(theme.small);
				g2d.setColor(FAINT_TEXT);
				g2d.drawString(age, row.x + row.width - 12 - ageWidth, baseline);
			}
		}
		g2d.setClip(oldClip);

		if (suggestions.size() > rows) {
			int railY = r.y + header;
			int railH = rows * SUGGESTION_ROW_HEIGHT;
			int thumbH = Math.max(16, railH * rows / suggestions.size());
			int thumbY = railY + (railH - thumbH) * suggestionScroll / Math.max(1, suggestions.size() - rows);
			g2d.setColor(BUTTON_HOVER);
			g2d.fillRoundRect(r.x + r.width - 6, thumbY, 3, thumbH, 3, 3);
		}

		g2d.setFont(theme.small);
		g2d.setColor(FAINT_TEXT);
		String keys = suggestingCommands ? "up/down navigate  ·  enter run  ·  esc dismiss"
				: "up/down navigate  ·  enter/tab insert  ·  esc dismiss";
		g2d.drawString(ellipsize(small, keys, r.width - 24), r.x + 12, r.y + r.height - 6 - small.getDescent());
	}

	private static String formatAge(long modified) {
		long diff = Math.max(0, System.currentTimeMillis() - modified);
		long minutes = diff / 60000;
		if (minutes < 1) {
			return "now";
		}
		if (minutes < 60) {
			return minutes + "m";
		}
		long hours = minutes / 60;
		if (hours < 24) {
			return hours + "h";
		}
		long days = hours / 24;
		if (days < 14) {
			return days + "d";
		}
		if (days < 60) {
			return (days / 7) + "w";
		}
		if (days < 365) {
			return (days / 30) + "mo";
		}
		return (days / 365) + "y";
	}

	private void showToast(String text) {
		toastText = text;
		toastUntil = System.currentTimeMillis() + 1800;
	}

	private void drawToast(Graphics2D g2d) {
		String text = toastText;
		long remaining = toastUntil - System.currentTimeMillis();
		if (text == null || remaining <= 0) {
			return;
		}
		g2d.setFont(theme.small);
		FontMetrics fm = g2d.getFontMetrics();
		int w = fm.stringWidth(text) + 24;
		int h = fm.getHeight() + 10;
		int x = composerRect.x + (composerRect.width - w) / 2;
		int y = view.area.y + view.area.height - h;
		int alpha = (int) Math.min(255, remaining / 2);
		g2d.setColor(new Color(0x21, 0x26, 0x2D, alpha));
		g2d.fillRoundRect(x, y, w, h, h, h);
		g2d.setColor(new Color(TEXT_COLOR.getRed(), TEXT_COLOR.getGreen(), TEXT_COLOR.getBlue(), alpha));
		g2d.drawString(text, x + 12, y + (h + fm.getAscent()) / 2 - 1);
	}

	private boolean dropdownHovered;

	/** Groups models by which thinking-level scale they use. */
	public static final String EFFORT_GROUP_OPENAI = "openai";
	public static final String EFFORT_GROUP_ANTHROPIC = "anthropic";
	public static final String EFFORT_GROUP_LOCAL = "local";
	public static final String DEFAULT_REASONING_EFFORT = "medium";

	/** "openai", "anthropic" or "local" for {@code model} ("provider:model"). */
	public static String effortGroup(String model) {
		String provider = providerFor(model);
		if (EFFORT_GROUP_OPENAI.equals(provider) || EFFORT_GROUP_ANTHROPIC.equals(provider)) {
			return provider;
		}
		return EFFORT_GROUP_LOCAL;
	}

	/** Thinking levels the CLI or model server behind {@code group} accepts. */
	public static String[] reasoningEffortOptions(String group) {
		if (EFFORT_GROUP_OPENAI.equals(group)) {
			return CODEX_REASONING_EFFORT_OPTIONS.clone();
		}
		if (EFFORT_GROUP_ANTHROPIC.equals(group)) {
			return CLAUDE_REASONING_EFFORT_OPTIONS.clone();
		}
		return LOCAL_REASONING_EFFORT_OPTIONS.clone();
	}

	/**
	 * Thinking levels {@code model} ("provider:model") itself accepts, a subset of
	 * its group's scale; empty when the model has no thinking control.
	 */
	public static String[] reasoningEffortOptionsForModel(String model) {
		String provider = providerFor(model);
		int separator = model == null ? -1 : model.indexOf(':');
		String name = separator < 0 ? "" : model.substring(separator + 1).toLowerCase(Locale.ROOT);
		switch (provider) {
		case EFFORT_GROUP_OPENAI:
			return CODEX_REASONING_EFFORT_OPTIONS.clone();
		case EFFORT_GROUP_ANTHROPIC:
			// Claude Code's --effort is not supported by Haiku 4.5.
			return name.startsWith("claude-haiku-4") ? new String[0] : CLAUDE_REASONING_EFFORT_OPTIONS.clone();
		case "ollama":
			// Ollama takes low/medium/high only for gpt-oss, which cannot turn thinking
			// off; every other model takes a plain on/off.
			return name.contains("gpt-oss") ? new String[] { "low", "medium", "high" } : new String[] { "off", "on" };
		case LocalMcpAgent.PROVIDER:
			// LFM3's reasoning is either on or off.
			return new String[] { "off", "on" };
		default:
			return new String[0];
		}
	}

	/**
	 * Snaps the group's stored {@code effort} to the nearest level {@code model}
	 * accepts, so switching models never sends a level the model rejects.
	 */
	public static String reasoningEffortForModel(String model, String effort) {
		String value = normalizeReasoningEffort(model, effort);
		List<String> options = Arrays.asList(reasoningEffortOptionsForModel(model));
		if (options.isEmpty() || options.contains(value)) {
			return value;
		}
		boolean off = "off".equals(value) || "none".equals(value);
		if (options.contains("on")) {
			return off ? "off" : "on";
		}
		if (off || "low".equals(value)) {
			return options.get(0);
		}
		if (("xhigh".equals(value) || "max".equals(value)) && options.contains("high")) {
			return "high";
		}
		return options.contains("medium") ? "medium" : options.get(0);
	}

	/** Normalizes {@code effort} to a level valid for {@code group}. */
	public static String normalizeReasoningEffortForGroup(String group, String effort) {
		String sample = EFFORT_GROUP_OPENAI.equals(group) || EFFORT_GROUP_ANTHROPIC.equals(group) ? group + ":model"
				: "ollama:model";
		return normalizeReasoningEffort(sample, effort);
	}

	private static String providerFor(String model) {
		if (model == null) {
			return "";
		}
		int separator = model.indexOf(':');
		return (separator < 0 ? "" : model.substring(0, separator)).toLowerCase().trim();
	}

	/**
	 * Converts legacy or cross-provider values to an effort accepted by the CLI
	 * that serves {@code model}. This is public so callers can repeat the check at
	 * the inference boundary instead of trusting UI state.
	 */
	public static String normalizeReasoningEffort(String model, String effort) {
		String provider = providerFor(model);
		String value = effort == null ? "" : effort.toLowerCase().trim();
		if ("openai".equals(provider)) {
			if (Arrays.asList(CODEX_REASONING_EFFORT_OPTIONS).contains(value)) {
				return value;
			}
			if ("off".equals(value)) {
				return "none";
			}
			if ("minimal".equals(value)) {
				return "low";
			}
			return "medium";
		}
		if ("anthropic".equals(provider)) {
			if (Arrays.asList(CLAUDE_REASONING_EFFORT_OPTIONS).contains(value)) {
				return value;
			}
			if ("on".equals(value)) {
				return "medium";
			}
			// Claude Code does not expose a disabled/none effort, so legacy disabled
			// values become its least expensive supported level.
			return "low";
		}
		return Arrays.asList(LOCAL_REASONING_EFFORT_OPTIONS).contains(value) ? value : "off";
	}

	public String getReasoningEffort(String group) {
		return normalizeReasoningEffortForGroup(group,
				reasoningEffortByGroup.getOrDefault(group, DEFAULT_REASONING_EFFORT));
	}

	/** Sets the thinking level used for every model in {@code group}. */
	public void setReasoningEffort(String group, String effort) {
		reasoningEffortByGroup.put(group, normalizeReasoningEffortForGroup(group, effort));
	}

	/** Thinking level for the selected model, picked in the panel or on the AI settings page. */
	public String getReasoningEffort() {
		return reasoningEffortForModel(selectedModel, getReasoningEffort(effortGroup(selectedModel)));
	}

	// ------------------------------------------------------------------
	// Claude Code config (CLAUDE_CONFIG_DIR)
	// ------------------------------------------------------------------

	/** Replaces the configured profiles; the built-in default is always kept first. */
	public void setClaudeConfigProfiles(List<ClaudeConfigProfile> profiles) {
		List<ClaudeConfigProfile> updated = new ArrayList<>();
		updated.add(ClaudeConfigProfile.DEFAULT);
		if (profiles != null) {
			for (ClaudeConfigProfile profile : profiles) {
				if (profile != null && !ClaudeConfigProfile.DEFAULT.id().equals(profile.id())) {
					updated.add(profile);
				}
			}
		}
		claudeConfigProfiles = List.copyOf(updated);
		if (findClaudeConfig(selectedClaudeConfigId) == null) {
			selectedClaudeConfigId = ClaudeConfigProfile.DEFAULT.id();
		}
	}

	public List<ClaudeConfigProfile> getClaudeConfigProfiles() {
		return claudeConfigProfiles;
	}

	public ClaudeConfigProfile getSelectedClaudeConfig() {
		// A restored tab may use a different account from the last active tab.
		// Only select a profile still configured by the user.
		if (isClaudeConfigLocked()) {
			for (ClaudeConfigProfile profile : claudeConfigProfiles) {
				if (isSessionConfig(profile)) return profile;
			}
		}
		ClaudeConfigProfile selected = findClaudeConfig(selectedClaudeConfigId);
		return selected == null ? ClaudeConfigProfile.DEFAULT : selected;
	}

	/** CLAUDE_CONFIG_DIR picked in the panel, or null for the CLI default. */
	public String getSelectedClaudeConfigDir() {
		return getSelectedClaudeConfig().configDir();
	}

	/**
	 * Picks the Claude config for the next session.
	 *
	 * @return false if the current session is locked to a different config
	 */
	public boolean setSelectedClaudeConfig(String id) {
		ClaudeConfigProfile profile = findClaudeConfig(id);
		if (profile == null) {
			return false;
		}
		if (isClaudeConfigLocked() && !isSessionConfig(profile)) {
			return false;
		}
		selectedClaudeConfigId = profile.id();
		return true;
	}

	/** True once the session's first message has pinned its Claude config. */
	public boolean isClaudeConfigLocked() {
		return conversation.claudeConfigDir != null;
	}

	private ClaudeConfigProfile findClaudeConfig(String id) {
		for (ClaudeConfigProfile profile : claudeConfigProfiles) {
			if (profile.id().equals(id)) {
				return profile;
			}
		}
		return null;
	}

	/**
	 * Locks the session to the selected Claude config on its first message, and
	 * refuses to send if the selection no longer matches (for example because the
	 * profile's path was edited in settings mid-session).
	 */
	private boolean claimClaudeConfigForSession() {
		ClaudeConfigProfile selected = getSelectedClaudeConfig();
		String requested = AgentSession.normalizeConfigDir(selected.path());
		if (conversation.claudeConfigDir == null) {
			conversation.claudeConfigDir = requested;
			conversation.claudeConfigLabel = selected.label();
			return true;
		}
		if (conversation.claudeConfigDir.equals(requested)) {
			return true;
		}
		addErrorMessage("This session is using the Claude config \"" + conversation.claudeConfigLabel
				+ "\". Clear the chat to start a new session before switching to \"" + selected.label() + "\".");
		return false;
	}

	// ------------------------------------------------------------------
	// Frame updates and mouse
	// ------------------------------------------------------------------

	private Point relative(Vector2D mouse) {
		return new Point((int) (mouse.x - bounds.getX()), (int) (mouse.y - bounds.getY()));
	}

	@Override
	public void think(Float delta) {
		setCamera(graphicsPanel.getCamera(1));
		cursorTimer += delta * 2;
		if (cursorTimer > 1) {
			cursorBlink = !cursorBlink;
			cursorTimer = 0;
		}

		Point mouse = relative(getCamera().getWorldMouse());
		boolean moved = !mouse.equals(lastMouse);
		lastMouse = mouse;

		if (resizing) {
			if (graphicsPanel.getInputController().lmd) {
				// The panel is pinned to the window's right edge, so its width is the distance
				// from there to the mouse. The edge comes from the window, not from this frame's
				// bounds, which may still hold last frame's width.
				float right = graphicsPanel.getWidth() / 2 + 1;
				panelWidth = clampPanelWidth(Math.round(right - getCamera().getWorldMouse().x));
			} else {
				resizing = false;
				if (callback != null) {
					callback.onPanelWidthChanged(panelWidth);
				}
			}
		}
		boolean edgeHot = resizing || (isHovered() && isEnabled() && overResizeEdge(mouse));
		resizeGlow = NeuUI.damp(resizeGlow, edgeHot ? 1f : 0f, 18f, delta);
		if (resizeGlow < 0.01f) {
			resizeGlow = 0;
		}

		if (isDragging) {
			dragSelectTo(mouse);
		}
		ChatViewport drag = draggedViewport;
		if (drag != null) {
			int travel = Math.max(1, drag.area.height - 8 - drag.scrollThumb.height);
			drag.stickToBottom = false;
			drag.scrollTarget = Math.clamp(scrollDragStartPos
					+ (mouse.y - scrollDragStartY) * (float) drag.maxScrollOffset / travel, 0, drag.maxScrollOffset);
		}

		// Hovering a suggestion row selects it, but only when the mouse actually moves,
		// so it does not fight the arrow keys.
		if (suggestionsOpen && moved && suggestionRect != null && suggestionRect.contains(mouse)) {
			for (int i = 0; i < suggestionRowBounds.size(); i++) {
				if (suggestionRowBounds.get(i).contains(mouse)) {
					suggestionIndex = suggestionScroll + i;
				}
			}
		}
		// Results computed before the first scan finished are refreshed once it has.
		if (suggestionsOpen && suggestionsStale && !mentions.isIndexing()) {
			suggestionsStale = false;
			recomputeSuggestions(true);
		}

		if (isHovered() && isEnabled()) {
			modelButtonHovered = modelButton.contains(mouse);
			claudeConfigButtonHovered = claudeConfigButton.contains(mouse);
			hoverCursor = resizing || overResizeEdge(mouse) ? RESIZE_CURSOR : cursorAt(mouse);
		} else if (resizing) {
			hoverCursor = RESIZE_CURSOR;
		} else {
			modelButtonHovered = false;
			claudeConfigButtonHovered = false;
		}

		// Countdowns finish whether or not the panel is hovered.
		long now = System.currentTimeMillis();
		for (ChatMessage m : messages) {
			if (m.type == ChatMessage.MessageType.COUNTDOWN && m.getState() == ChatMessage.MessageState.WAITING
					&& now - m.countdownStartTimeMs >= m.countdownDurationMs) {
				m.setState(ChatMessage.MessageState.COMPLETE);
				if (m.countdownCallback != null) {
					Thread thread = new Thread(() -> {
						try {
							m.countdownCallback.onComplete();
						} catch (Throwable ignore) {
						}
					});
					thread.setDaemon(true);
					thread.start();
				}
			}
		}
	}

	private Cursor cursorAt(Point p) {
		if (modelDropdownOpen && modelDropdownRect != null && modelDropdownRect.contains(p)) {
			return dropdownHovered ? HAND_CURSOR : DEFAULT_CURSOR;
		}
		if (claudeConfigDropdownOpen && claudeConfigDropdownRect().contains(p)) {
			return HAND_CURSOR;
		}
		if (thinkingDropdownOpen && thinkingDropdownRect().contains(p)) {
			return HAND_CURSOR;
		}
		if (suggestionsOpen && suggestionRect != null && suggestionRect.contains(p)) {
			return HAND_CURSOR;
		}
		if (modelButton.contains(p) || subagentButton.contains(p) || claudeConfigButton.contains(p) || thinkingButton.contains(p)
				|| newChatButton.contains(p) || conversation.checklist.bounds.contains(p)
				|| sendButton.contains(p) || stopButton.contains(p) || snipButton.contains(p)
				|| attachmentAt(p) >= 0 || hitAt(p) != null || isOverConfirmButtons(p)) {
			return HAND_CURSOR;
		}
		if (composerRect.contains(p)) {
			return TEXT_CURSOR;
		}
		return DEFAULT_CURSOR;
	}

	/** The clickable region under {@code p} from the last frame, topmost first. */
	private ChatMarkdown.Hit hitAt(Point p) {
		List<ChatMarkdown.Hit> hits = frameHits;
		for (int i = hits.size() - 1; i >= 0; i--) {
			ChatMarkdown.Hit hit = hits.get(i);
			if (!hit.bounds.contains(p)) {
				continue;
			}
			// Content scrolled under the toolbar or composer is not clickable.
			if ((hit.owner instanceof ChatMessage || hit.owner instanceof ChatViewport) && !view.area.contains(p)) {
				continue;
			}
			return hit;
		}
		return null;
	}

	private boolean isOverConfirmButtons(Point p) {
		for (ChatMessage message : messages) {
			boolean interactive = (message.type == ChatMessage.MessageType.CONFIRM && !message.confirmHandled)
					|| (message.type == ChatMessage.MessageType.ASK && !message.askHandled);
			if (interactive && ((message.confirmButtonBounds != null && message.confirmButtonBounds.contains(p))
					|| (message.cancelButtonBounds != null && message.cancelButtonBounds.contains(p)))) {
				return true;
			}
		}
		return false;
	}

	private ChatMessage messageAt(Point p) {
		if (!view.area.contains(p)) {
			return null;
		}
		for (MessageBox box : frameBoxes) {
			if (box.bounds().contains(p)) {
				return box.message();
			}
		}
		return null;
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!isHovered() || !isEnabled()) {
			return;
		}
		Point p = relative(mouse);
		lastMouseDownInInput = false;
		if (button != ButtonType.LEFT) {
			return;
		}
		if (overResizeEdge(p)) {
			resizing = true;
			modelDropdownOpen = false;
			claudeConfigDropdownOpen = false;
			thinkingDropdownOpen = false;
			return;
		}

		if (suggestionsOpen && suggestionRect != null && suggestionRect.contains(p)) {
			for (int i = 0; i < suggestionRowBounds.size(); i++) {
				if (suggestionRowBounds.get(i).contains(p)) {
					suggestionIndex = suggestionScroll + i;
					acceptSuggestion();
					break;
				}
			}
			return;
		}

		if (modelDropdownOpen) {
			if (modelDropdownRect != null && modelDropdownRect.contains(p)) {
				for (ModelItem item : modelDropdownItems) {
					if (!item.bounds().contains(p)) continue;
					if (choosingSubagent) {
						subagentModel = item.id();
						saveModel(SUBAGENT_MODEL_KEY, subagentModel);
					} else {
						selectedModel = item.id();
						saveModel(SELECTED_MODEL_KEY, selectedModel);
						if (callback != null) callback.onModelChanged(selectedModel);
					}
					break;
				}
			}
			modelDropdownOpen = false;
			return;
		}

		if (claudeConfigDropdownOpen) {
			if (!claudeConfigButton.contains(p)) {
				for (int i = 0; i < claudeConfigDropdownItemBounds.size() && i < claudeConfigProfiles.size(); i++) {
					if (claudeConfigDropdownItemBounds.get(i).contains(p)) {
						ClaudeConfigProfile profile = claudeConfigProfiles.get(i);
						// Locked sessions ignore other configs; the backend rejects them too.
						if (setSelectedClaudeConfig(profile.id())) {
							claudeConfigDropdownOpen = false;
							if (callback != null) {
								callback.onClaudeConfigChanged(profile);
							}
						}
						return;
					}
				}
			}
			claudeConfigDropdownOpen = false;
			return;
		}

		if (thinkingDropdownOpen) {
			if (!thinkingButton.contains(p)) {
				String[] options = reasoningEffortOptionsForModel(selectedModel);
				for (int i = 0; i < thinkingDropdownItemBounds.size() && i < options.length; i++) {
					if (thinkingDropdownItemBounds.get(i).contains(p)) {
						String group = effortGroup(selectedModel);
						setReasoningEffort(group, options[i]);
						if (callback != null) {
							callback.onReasoningEffortChanged(group, getReasoningEffort(group));
						}
						break;
					}
				}
			}
			thinkingDropdownOpen = false;
			return;
		}

		if (modelButton.contains(p) || subagentButton.contains(p)) {
			openModelDropdown(subagentButton.contains(p));
			return;
		}
		if (thinkingButton.contains(p)) {
			thinkingDropdownOpen = true;
			return;
		}
		if (claudeConfigButton.contains(p)) {
			claudeConfigDropdownOpen = true;
			return;
		}
		if (newChatButton.contains(p)) {
			if (canUndoNewChat()) {
				undoNewChat();
			} else if (!messages.isEmpty()) {
				requestNewChat();
			}
			return;
		}
		if (conversation.checklist.bounds.contains(p)) {
			conversation.checklist.toggle();
			return;
		}
		if (stopButton.contains(p)) {
			stopMessage();
			return;
		}
		if (sendButton.contains(p)) {
			if (canSend() && !submitActiveAsk()) {
				sendMessage();
			}
			return;
		}
		if (snipButton.contains(p)) {
			startSnip();
			return;
		}
		int attachment = attachmentAt(p);
		if (attachment >= 0) {
			File image = attachments.get(attachment);
			if (attachmentRemoveBounds.get(attachment).contains(p)) {
				attachments.remove(image);
			} else if (callback != null) {
				callback.onImageClicked(image);
			}
			return;
		}
		ChatViewport scroll = view.at(p.x, p.y);
		if (scroll.scrollThumb.contains(p)) {
			draggedViewport = scroll;
			scroll.draggingScrollbar = true;
			scrollDragStartY = p.y;
			scrollDragStartPos = scroll.scrollPos;
			return;
		}
		if (handleConfirmButtonsClick(p)) {
			return;
		}
		ChatMarkdown.Hit hit = hitAt(p);
		if (hit != null) {
			handleHit(hit);
			return;
		}
		if (composerRect.contains(p)) {
			lastMouseDownInInput = true;
			int[] position = positionAt(p);
			if (shiftHeld) {
				if (!hasInputSelection) {
					startSelection();
				}
				cursorLine = position[0];
				cursorColumn = position[1];
				updateSelection();
				dragAnchorLine = selectionStartLine;
				dragAnchorColumn = selectionStartColumn;
			} else {
				clearInputSelection();
				cursorLine = position[0];
				cursorColumn = position[1];
				dragAnchorLine = cursorLine;
				dragAnchorColumn = cursorColumn;
			}
			stickyCaretX = -1;
			isDragging = true;
			resetCursorBlink();
			updateSuggestions();
		}
	}

	private void handleHit(ChatMarkdown.Hit hit) {
		handleHit(hit, view);
	}

	private void handleHit(ChatMarkdown.Hit hit, ChatViewport viewport) {
		ChatMessage owner = hit.owner instanceof ChatMessage ? (ChatMessage) hit.owner : null;
		if (owner != null) viewport = viewport.at(hit.bounds.getCenterX(), hit.bounds.getCenterY());
		switch (hit.kind) {
		case ChatMarkdown.HIT_LINK:
			if (callback != null && hit.payload != null) {
				callback.onLinkClicked(hit.payload);
			}
			break;
		case ChatMarkdown.HIT_FILE: {
			NeuFileMentions.Entry entry = mentions.resolve(hit.payload);
			if (entry == null) {
				showToast("Project not found: " + hit.payload);
			} else if (callback != null) {
				callback.onFileReferenceClicked(entry.file());
			}
			break;
		}
		case ToolDetails.COPY_VALUE:
		case ChatMarkdown.HIT_COPY:
			String value = hit.kind.equals(ToolDetails.COPY_VALUE) ? owner.details.copyValue(hit) : hit.payload;
			if (value != null) {
				copyToClipboard(value);
				showToast("Copied to clipboard");
			}
			break;
		case ToolDetails.TOGGLE, ToolDetails.MORE, ToolDetails.RAW, ToolDetails.MEDIA:
			if (owner != null && owner.details != null) {
				ToolMedia media = owner.details.click(hit);
				if (media != null && graphicsPanel instanceof Neu neu) media.open(neu, this::showToast);
				else viewport.revealExpansion(hit.bounds);
			}
			break;
		case ChatMarkdown.HIT_TOGGLE:
		case HIT_TOOL:
			if (owner != null) {
				owner.expanded = !owner.expanded;
				if (owner.expanded && owner.isToolCall()) viewport.revealExpansion(hit.bounds);
			}
			break;
		case HIT_STOP_CHILD:
			owner.subagent.requestStop();
			break;
		case HIT_ACCESS:
			owner.subagent.showingAccess = !owner.subagent.showingAccess;
			owner.expanded = true;
			viewport.revealExpansion(hit.bounds);
			break;
		case HIT_SUBAGENT:
			owner.subagent.showingAccess = false;
			owner.expanded = !owner.expanded;
			if (owner.expanded) viewport.revealExpansion(hit.bounds);
			break;
		case HIT_GROUP:
			if (owner != null) {
				owner.groupExpanded = !owner.groupExpanded;
				if (owner.groupExpanded) viewport.revealExpansion(hit.bounds);
			}
			break;
		case HIT_CHIP:
			setInputText(hit.payload);
			Display.setFocused(this);
			break;
		case HIT_JUMP:
			ChatViewport target = (ChatViewport) hit.owner;
			target.scrollTarget = target.maxScrollOffset;
			target.unreadBelow = false;
			break;
		case HIT_IMAGE:
			if (callback != null) {
				callback.onImageClicked(new File(hit.payload));
			}
			break;
		default:
			break;
		}
	}

	/** Index of the attached snip under {@code p} in the composer, or -1. */
	private int attachmentAt(Point p) {
		for (int i = 0; i < attachmentBounds.size() && i < attachments.size(); i++) {
			if (attachmentBounds.get(i).contains(p)) {
				return i;
			}
		}
		return -1;
	}

	/** Extends the selection to the mouse while dragging, scrolling the input at its edges. */
	private void dragSelectTo(Point p) {
		if (inputFm != null) {
			int lineHeight = inputFm.getHeight();
			if (p.y < inputTextRect.y) {
				inputScrollOffset = Math.max(0, inputScrollOffset - lineHeight / 2);
			} else if (p.y > inputTextRect.y + inputTextRect.height) {
				inputScrollOffset = Math.min(maxInputScrollOffset, inputScrollOffset + lineHeight / 2);
			}
		}
		int[] position = positionAt(p);
		cursorLine = position[0];
		cursorColumn = position[1];
		if (cursorLine != dragAnchorLine || cursorColumn != dragAnchorColumn) {
			hasInputSelection = true;
			selectionStartLine = dragAnchorLine;
			selectionStartColumn = dragAnchorColumn;
			selectionEndLine = cursorLine;
			selectionEndColumn = cursorColumn;
		} else {
			clearInputSelection();
		}
	}

	/** {line, column} of the input position nearest {@code p}. */
	private int[] positionAt(Point p) {
		List<WrappedLine> wrapped = currentWrap();
		if (inputFm == null || wrapped.isEmpty()) {
			return new int[] { cursorLine, cursorColumn };
		}
		int lineHeight = inputFm.getHeight();
		int visual = (p.y - inputTextRect.y + inputScrollOffset) / Math.max(1, lineHeight);
		if (p.y < inputTextRect.y) {
			visual = (inputScrollOffset - 1) / Math.max(1, lineHeight);
		}
		visual = Math.max(0, Math.min(wrapped.size() - 1, visual));
		WrappedLine line = wrapped.get(visual);
		return new int[] { line.originalLine, columnAtX(line, p.x - inputTextRect.x) };
	}

	/** Column in {@code line} whose caret position is nearest {@code x}. */
	private int columnAtX(WrappedLine line, int x) {
		int best = 0;
		int bestDistance = Integer.MAX_VALUE;
		for (int i = 0; i <= line.text.length(); i++) {
			int distance = Math.abs(inputFm.stringWidth(line.text.substring(0, i)) - x);
			if (distance < bestDistance) {
				bestDistance = distance;
				best = i;
			}
		}
		int column = line.startColumn + best;
		// A soft-wrapped line's end is the next line's start; keep the caret on this one.
		boolean lastSegment = line.endColumn >= inputLines.get(line.originalLine).length();
		if (!lastSegment && column >= line.endColumn && line.endColumn > line.startColumn) {
			column = line.endColumn - 1;
		}
		return column;
	}

	private boolean handleConfirmButtonsClick(Point p) {
		for (ChatMessage message : messages) {
			if (message.type == ChatMessage.MessageType.CONFIRM && !message.confirmHandled) {
				boolean onConfirm = message.confirmButtonBounds != null && message.confirmButtonBounds.contains(p);
				boolean onCancel = message.cancelButtonBounds != null && message.cancelButtonBounds.contains(p);
				if (onConfirm || onCancel) {
					message.confirmHandled = true;
					if (message.confirmCallback != null) {
						try {
							new Thread(() -> {
								message.confirmCallback.act(onConfirm);
								message.state = ChatMessage.MessageState.COMPLETE;
							}).start();
						} catch (Throwable t) {
							message.state = ChatMessage.MessageState.ERROR;
						}
					} else {
						message.state = ChatMessage.MessageState.COMPLETE;
					}
					if (onCancel) {
						message.state = ChatMessage.MessageState.CANCELLED;
					}
					return true;
				}
			} else if (message.type == ChatMessage.MessageType.ASK && !message.askHandled) {
				boolean onSubmit = message.confirmButtonBounds != null && message.confirmButtonBounds.contains(p);
				boolean onCancel = message.cancelButtonBounds != null && message.cancelButtonBounds.contains(p);
				if (onSubmit || onCancel) {
					message.askHandled = true;
					if (onSubmit) {
						String answer = getInputText().trim();
						if (!answer.isEmpty()) {
							addMessage(ChatMessage.MessageRole.USER, answer);
						}
						clearInput();
						if (message.askCallback != null) {
							try {
								new Thread(() -> {
									message.askCallback.act(answer);
									message.state = ChatMessage.MessageState.COMPLETE;
								}).start();
							} catch (Throwable t) {
								message.state = ChatMessage.MessageState.ERROR;
							}
						} else {
							message.state = ChatMessage.MessageState.COMPLETE;
						}
					} else {
						message.state = ChatMessage.MessageState.CANCELLED;
					}
					return true;
				}
			}
		}
		return false;
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		isDragging = false;
		if (draggedViewport != null) {
			draggedViewport.draggingScrollbar = false;
			draggedViewport = null;
		}
		if (button == ButtonType.LEFT && isHovered()) {
			ChatMessage clickedMessage = messageAt(relative(mouse));
			if (clickedMessage != null && callback != null) {
				callback.onMessageInteraction(clickedMessage);
			}
		}
	}

	@Override
	public void mouseClicked(MouseEvent e) {
		if (!isHovered() || !isEnabled()) {
			return;
		}
		if (e.getButton() == MouseEvent.BUTTON3) {
			contextMessage = messageAt(lastMouse);
			copyMessageItem.setEnabled(contextMessage != null);
			contextMenu.show(graphicsPanel, e.getX(), e.getY());
		} else if (e.getButton() == MouseEvent.BUTTON1 && lastMouseDownInInput) {
			if (e.getClickCount() == 2) {
				selectWordAtCaret();
			} else if (e.getClickCount() >= 3) {
				selectLineAtCaret();
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		if (!isHovered() || !isEnabled()) {
			return;
		}
		Point p = relative(mouse);
		if (modelDropdownOpen && modelDropdownRect != null && modelDropdownRect.contains(p)) {
			dropdownScrollOffset = Math.max(0, Math.min(maxDropdownScrollOffset, dropdownScrollOffset - amount * 20));
			return;
		}
		if (suggestionsOpen && suggestionRect != null && suggestionRect.contains(p)) {
			int maxScroll = Math.max(0, suggestions.size() - SUGGESTION_ROWS);
			suggestionScroll = Math.max(0, Math.min(maxScroll, suggestionScroll - amount));
			return;
		}
		if (conversation.checklist.bounds.contains(p)) {
			conversation.checklist.scroll(amount);
			return;
		}
		if (composerRect.contains(p)) {
			int step = inputFm == null ? 20 : inputFm.getHeight();
			inputScrollOffset = Math.max(0, Math.min(maxInputScrollOffset, inputScrollOffset - amount * step));
			return;
		}
		view.scrollAt(p, -amount * SCROLL_STEP);
	}

	/** Scrolls the chat by {@code pixels} (positive is down), leaving follow mode when moving up. */
	private void scrollChatBy(float pixels) {
		view.scrollBy(pixels);
	}

	@Override
	public void onBlur() {
		isDragging = false;
		closeSuggestions();
	}

	// ------------------------------------------------------------------
	// Keyboard
	// ------------------------------------------------------------------

	@Override
	public void keyPressed(KeyEvent e) {
		if (e.getKeyCode() == KeyEvent.VK_SHIFT) {
			shiftHeld = true;
		}
		if (!isFocused() || !isEnabled()) {
			return;
		}

		boolean mac = Settings.isMac();
		boolean command = mac ? e.isMetaDown() : e.isControlDown();
		boolean word = mac ? e.isAltDown() : e.isControlDown();
		boolean shift = e.isShiftDown();
		String before = getInputText();
		int code = e.getKeyCode();

		switch (code) {
		case KeyEvent.VK_ENTER:
			if (suggestionsOpen && !suggestions.isEmpty()) {
				acceptSuggestion();
			} else if (shift || e.isAltDown()) {
				recordUndo(false);
				insertNewLine();
			} else if (!submitActiveAsk()) {
				sendMessage();
			}
			e.consume();
			break;

		case KeyEvent.VK_TAB:
			if (suggestionsOpen && !suggestions.isEmpty()) {
				acceptSuggestion();
			}
			e.consume();
			break;

		case KeyEvent.VK_ESCAPE:
			if (suggestionsOpen) {
				dismissSuggestions();
			} else if (modelDropdownOpen || claudeConfigDropdownOpen || thinkingDropdownOpen) {
				modelDropdownOpen = false;
				claudeConfigDropdownOpen = false;
				thinkingDropdownOpen = false;
			} else if (hasInputSelection) {
				clearInputSelection();
			} else if (!getInputText().isEmpty()) {
				recordUndo(false);
				clearInput();
			}
			break;

		case KeyEvent.VK_BACK_SPACE:
			recordUndo(false);
			if (mac && e.isMetaDown() && !hasInputSelection) {
				deleteToLineStart();
			} else if (word && !hasInputSelection) {
				deleteWordLeft();
			} else {
				handleBackspace();
			}
			break;

		case KeyEvent.VK_DELETE:
			recordUndo(false);
			if (word && !hasInputSelection) {
				deleteWordRight();
			} else {
				handleDelete();
			}
			break;

		case KeyEvent.VK_LEFT:
			if (mac && e.isMetaDown()) {
				moveCursorHome(shift);
			} else if (word) {
				moveWord(-1, shift);
			} else {
				moveCursorLeft(shift);
			}
			break;

		case KeyEvent.VK_RIGHT:
			if (mac && e.isMetaDown()) {
				moveCursorEnd(shift);
			} else if (word) {
				moveWord(1, shift);
			} else {
				moveCursorRight(shift);
			}
			break;

		case KeyEvent.VK_UP:
			if (suggestionsOpen && !suggestions.isEmpty()) {
				moveSuggestion(-1);
			} else if (command) {
				moveToDocumentEdge(-1, shift);
			} else if (!shift && caretVisualLine(currentWrap()) == 0 && !messageHistory.isEmpty()
					&& (historyIndex != -1 || getInputText().isEmpty() || !getInputText().contains("\n"))) {
				navigateHistoryUp();
			} else {
				moveCursorVertical(-1, shift);
			}
			e.consume();
			break;

		case KeyEvent.VK_DOWN:
			if (suggestionsOpen && !suggestions.isEmpty()) {
				moveSuggestion(1);
			} else if (command) {
				moveToDocumentEdge(1, shift);
			} else {
				List<WrappedLine> wrapped = currentWrap();
				if (!shift && historyIndex != -1 && caretVisualLine(wrapped) == wrapped.size() - 1) {
					navigateHistoryDown();
				} else {
					moveCursorVertical(1, shift);
				}
			}
			e.consume();
			break;

		case KeyEvent.VK_HOME:
			moveCursorHome(shift);
			break;

		case KeyEvent.VK_END:
			moveCursorEnd(shift);
			break;

		case KeyEvent.VK_PAGE_UP:
			scrollChatBy(-view.area.height * 0.85f);
			break;

		case KeyEvent.VK_PAGE_DOWN:
			scrollChatBy(view.area.height * 0.85f);
			break;

		case KeyEvent.VK_A:
			if (command) {
				selectAllInput();
			}
			break;

		case KeyEvent.VK_C:
			if (command) {
				copySelectedText();
			}
			break;

		case KeyEvent.VK_V:
			if (command) {
				recordUndo(false);
				pasteText();
			}
			break;

		case KeyEvent.VK_X:
			if (command) {
				recordUndo(false);
				cutText();
			}
			break;

		case KeyEvent.VK_Z:
			if (command) {
				if (shift) {
					redo();
				} else {
					undo();
				}
			}
			break;

		case KeyEvent.VK_Y:
			if (command && !mac) {
				redo();
			}
			break;

		case KeyEvent.VK_J:
			if (command && shift && !conversation.checklist.bounds.isEmpty()) {
				conversation.checklist.toggle();
				e.consume();
			}
			break;

		case KeyEvent.VK_L:
			if (command) {
				requestNewChat();
			}
			break;

		default:
			break;
		}

		if (code != KeyEvent.VK_SHIFT && code != KeyEvent.VK_CONTROL && code != KeyEvent.VK_ALT
				&& code != KeyEvent.VK_META && code != KeyEvent.VK_ESCAPE && code != KeyEvent.VK_UP
				&& code != KeyEvent.VK_DOWN && code != KeyEvent.VK_ENTER && code != KeyEvent.VK_TAB) {
			updateSuggestions();
		}
		if (callback != null && !before.equals(getInputText())) {
			callback.onTyping(getInputText());
		}
	}

	@Override
	public void keyTyped(KeyEvent e) {
		if (!isFocused() || !isEnabled()) {
			return;
		}
		char c = e.getKeyChar();
		if (c == KeyEvent.CHAR_UNDEFINED || Character.isISOControl(c)) {
			return;
		}
		boolean mac = Settings.isMac();
		// Shortcuts are handled in keyPressed. AltGr arrives as Ctrl+Alt on Windows,
		// and Option composes characters on macOS, so both still type.
		if (e.isMetaDown() || (e.isControlDown() && !e.isAltDown()) || (!mac && e.isAltDown() && !e.isControlDown())) {
			return;
		}
		recordUndo(true);
		insertCharacter(c);
		updateSuggestions();
		if (callback != null) {
			callback.onTyping(getInputText());
		}
	}

	@Override
	public void keyReleased(KeyEvent e) {
		if (e.getKeyCode() == KeyEvent.VK_SHIFT) {
			shiftHeld = false;
		}
	}

	// ------------------------------------------------------------------
	// Suggestions
	// ------------------------------------------------------------------

	/** Opens, updates or closes the popup for the token at the caret. */
	private void updateSuggestions() {
		if (hasInputSelection || !isFocused()) {
			closeSuggestions();
			return;
		}
		String line = getCurrentInputLine();
		int col = Math.max(0, Math.min(cursorColumn, line.length()));

		// "/command" as the whole first word of a one-line message
		if (cursorLine == 0 && inputLines.size() == 1 && line.startsWith("/") && col >= 1
				&& line.substring(0, col).indexOf(' ') < 0) {
			openSuggestions(true, 0, 0, line.substring(1, col));
			return;
		}

		int anchor = -1;
		int quoted = line.lastIndexOf("@\"", Math.max(0, col - 1));
		if (quoted >= 0 && quoted < col && NeuFileMentions.canStartMention(line, quoted)) {
			int close = line.indexOf('"', quoted + 2);
			if (close < 0 || close >= col) {
				anchor = quoted;
			}
		}
		if (anchor < 0) {
			for (int i = col - 1; i >= 0; i--) {
				char c = line.charAt(i);
				if (c == '@') {
					if (NeuFileMentions.canStartMention(line, i)) {
						anchor = i;
					}
					break;
				}
				if (Character.isWhitespace(c) || c == '"') {
					break;
				}
			}
		}
		if (anchor < 0) {
			closeSuggestions();
			return;
		}
		String query = line.substring(anchor + 1, col);
		if (query.startsWith("\"")) {
			query = query.substring(1);
		}
		openSuggestions(false, cursorLine, anchor, query);
	}

	private void openSuggestions(boolean commands, int line, int column, String query) {
		if (line == dismissedAnchorLine && column == dismissedAnchorColumn) {
			suggestionsOpen = false;
			return;
		}
		boolean sameAnchor = suggestionsOpen && suggestingCommands == commands && suggestionAnchorLine == line
				&& suggestionAnchorColumn == column;
		boolean sameQuery = sameAnchor && suggestionQuery.equals(query);
		suggestingCommands = commands;
		suggestionAnchorLine = line;
		suggestionAnchorColumn = column;
		suggestionQuery = query;
		if (!sameQuery) {
			recomputeSuggestions(false);
		}
		if (commands && suggestions.isEmpty()) {
			// Nothing to run: let Enter send the text as a message.
			suggestionsOpen = false;
			return;
		}
		suggestionsOpen = true;
	}

	private void recomputeSuggestions(boolean keepSelection) {
		List<Suggestion> list = new ArrayList<>();
		String q = suggestionQuery.toLowerCase(Locale.ROOT);
		if (suggestingCommands) {
			for (SlashCommand command : SlashCommand.values()) {
				if (command.name.startsWith(q)) {
					list.add(new Suggestion(null, command));
				}
			}
			for (SlashCommand command : SlashCommand.values()) {
				if (!command.name.startsWith(q) && command.name.contains(q)) {
					list.add(new Suggestion(null, command));
				}
			}
		} else {
			suggestionsStale = mentions.isIndexing();
			for (NeuFileMentions.Entry entry : mentions.search(suggestionQuery, 50)) {
				list.add(new Suggestion(entry, null));
			}
		}
		suggestions = list;
		if (!keepSelection) {
			suggestionIndex = 0;
			suggestionScroll = 0;
		}
		suggestionIndex = Math.max(0, Math.min(suggestions.size() - 1, suggestionIndex));
	}

	private void moveSuggestion(int direction) {
		if (suggestions.isEmpty()) {
			return;
		}
		suggestionIndex = Math.floorMod(suggestionIndex + direction, suggestions.size());
		if (suggestionIndex < suggestionScroll) {
			suggestionScroll = suggestionIndex;
		} else if (suggestionIndex >= suggestionScroll + SUGGESTION_ROWS) {
			suggestionScroll = suggestionIndex - SUGGESTION_ROWS + 1;
		}
	}

	private void closeSuggestions() {
		suggestionsOpen = false;
		suggestions = List.of();
	}

	/** Esc: hide the popup for this '@' or '/' until the caret leaves it. */
	private void dismissSuggestions() {
		dismissedAnchorLine = suggestionAnchorLine;
		dismissedAnchorColumn = suggestionAnchorColumn;
		closeSuggestions();
	}

	private void acceptSuggestion() {
		if (!suggestionsOpen || suggestions.isEmpty()) {
			return;
		}
		Suggestion suggestion = suggestions.get(Math.max(0, Math.min(suggestions.size() - 1, suggestionIndex)));
		if (suggestion.command() != null) {
			recordUndo(false);
			replaceInput("");
			closeSuggestions();
			runCommand(suggestion.command());
			return;
		}
		recordUndo(false);
		String line = inputLines.get(suggestionAnchorLine);
		int end = Math.min(cursorColumn, line.length());
		boolean quoted = suggestionAnchorColumn + 1 < line.length() && line.charAt(suggestionAnchorColumn + 1) == '"';
		if (quoted) {
			int close = line.indexOf('"', suggestionAnchorColumn + 2);
			end = close >= 0 ? close + 1 : line.length();
		} else {
			while (end < line.length() && !Character.isWhitespace(line.charAt(end))) {
				end++;
			}
		}
		String token = NeuFileMentions.token(suggestion.file().path());
		String after = line.substring(end);
		String insert = after.startsWith(" ") ? token : token + " ";
		inputLines.set(suggestionAnchorLine, line.substring(0, suggestionAnchorColumn) + insert + after);
		cursorLine = suggestionAnchorLine;
		cursorColumn = suggestionAnchorColumn + insert.length() + (after.startsWith(" ") ? 1 : 0);
		clearInputSelection();
		closeSuggestions();
		resetCursorBlink();
	}

	private void runCommand(SlashCommand command) {
		switch (command) {
		case NEW:
			requestNewChat();
			break;
		case STOP:
			if (conversation.isRunning()) {
				stopMessage();
				showToast("Stopping the agent…");
			} else {
				showToast("The agent is not running");
			}
			break;
		case MODEL:
			openModelDropdown(false);
			break;
		case COPY: {
			for (int i = messages.size() - 1; i >= 0; i--) {
				ChatMessage m = messages.get(i);
				if (m.getRole() == ChatMessage.MessageRole.ASSISTANT && m.type == MessageType.TEXT && !m.thinking
						&& !m.getContent().isBlank()) {
					copyToClipboard(m.getContent());
					showToast("Copied the last response");
					return;
				}
			}
			showToast("No response to copy yet");
			break;
		}
		case SNIP:
			startSnip();
			break;
		case HELP: {
			String id = conversation.addMessage(ChatMessage.MessageRole.SYSTEM, "**Tips**\n"
					+ "- Type `@` to reference a Neu project; the agent gets its path and can inspect it or add it as a module.\n"
					+ "- Type `/` for commands: /new, /stop, /model, /copy, /snip.\n"
					+ "- Click the snip button (or type /snip) and drag over part of the window to show the agent "
					+ "what you mean; paste an image to attach it too.\n"
					+ "- Enter sends, Shift+Enter adds a line, Up recalls earlier messages.\n"
					+ "- Esc dismisses suggestions, clears the input, or stops a running agent.\n"
					+ "- Click the progress bar or press Cmd/Ctrl+Shift+J to toggle the checklist.\n"
					+ "- Click a tool call to see its arguments and result; click a project badge to open it.");
			ChatMessage message = conversation.getMessage(id);
			if (message != null) {
				message.exportable = false;
			}
			break;
		}
		default:
			break;
		}
	}

	private static void copyToClipboard(String text) {
		try {
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text == null ? "" : text),
					null);
		} catch (Exception e) {
			// Clipboard unavailable (headless); nothing to do.
		}
	}

	/**
	 * {@code message} with the location of every {@code @project} it mentions
	 * appended, for sending to the agent. The chat shows the message as typed.
	 */
	public String expandFileMentions(String message) {
		return mentions.expand(message);
	}

	// ------------------------------------------------------------------
	// Messages
	// ------------------------------------------------------------------

	// Message management methods: all of them act on the conversation on screen.
	public String addMessage(ChatMessage.MessageRole role, String content) {
		return conversation.addMessage(role, content);
	}

	public String addConfirmMessage(String content, ConfirmCallback confirmCallback) {
		return conversation.addConfirmMessage(content, confirmCallback);
	}

	public String addConfirmMessage(ChatMessage.MessageRole role, String content, ConfirmCallback confirmCallback) {
		return conversation.addConfirmMessage(role, content, confirmCallback);
	}

	public String addStreamingMessage(ChatMessage.MessageRole role, String initialContent) {
		return conversation.addStreamingMessage(role, initialContent);
	}

	public String addAskMessage(String content, TextInputCallback askCallback) {
		return conversation.addAskMessage(content, askCallback);
	}

	public String addAskMessage(ChatMessage.MessageRole role, String content, TextInputCallback askCallback) {
		return conversation.addAskMessage(role, content, askCallback);
	}

	public boolean updateMessage(String messageId, String content) {
		return conversation.updateMessage(messageId, content);
	}

	public ChatMessage getMessage(String messageId) {
		return conversation.getMessage(messageId);
	}

	public boolean appendToMessage(String messageId, String additionalContent) {
		return conversation.appendToMessage(messageId, additionalContent);
	}

	public boolean setMessageState(String messageId, ChatMessage.MessageState state) {
		return conversation.setMessageState(messageId, state);
	}

	/**
	 * Adds a message that reads as a failure rather than as something the AI said.
	 * It is kept out of the exported chatlog so it never becomes context for the
	 * next request.
	 */
	public String addErrorMessage(String content) {
		return conversation.addErrorMessage(content);
	}

	// Public API: create a countdown message
	public String addCountdownMessage(String content, long durationMs, CountdownCallback callback) {
		return conversation.addCountdownMessage(content, durationMs, callback);
	}

	public String addCountdownMessage(ChatMessage.MessageRole role, String content, long durationMs,
			CountdownCallback callback) {
		return conversation.addCountdownMessage(role, content, durationMs, callback);
	}

	/**
	 * One chat with the agent: its messages, the Claude config it is locked to,
	 * and whether a run is in flight. Each tab keeps its own, and an agent run
	 * writes to the conversation it started in even after the user switches tabs.
	 */
	public static final class Conversation {
		private final AIChatDisplay owner;
		final List<ChatMessage> messages = new CopyOnWriteArrayList<>();
		/**
		 * Normalized CLAUDE_CONFIG_DIR this conversation is locked to ("" for the
		 * default), or null until its first message. Cleared only by starting a new
		 * session; the backend's AgentSession enforces the same rule.
		 */
		String claudeConfigDir;
		String claudeConfigLabel;
		// View state kept while another tab's conversation is on screen
		private float scrollTarget;
		private boolean stickToBottom = true;
		private boolean unread;
		private String draft = "";
		/** Snips attached to the unsent draft. */
		final List<File> draftImages = new CopyOnWriteArrayList<>();
		volatile AgentChecklist checklist = new AgentChecklist();
		private volatile boolean running;
		private volatile boolean stopping;
		private volatile long runStartedAt;
		/** The chat replaced by the last new chat, kept until a message is sent so it can be undone. */
		private volatile ClearedChat beforeNewChat;

		private Conversation(AIChatDisplay owner) {
			this.owner = owner;
		}

		/** True while an agent run belongs to this conversation. */
		public boolean isRunning() {
			return running;
		}

		/** Marks a run as started or finished; finishing also clears the stop request. */
		public void setRunning(boolean running) {
			if (running && !this.running) {
				checklist = new AgentChecklist();
				runStartedAt = System.currentTimeMillis();
			}
			this.running = running;
			if (!running) {
				stopping = false;
			}
		}

		/** True once the user pressed Stop and the run has not wound down yet. */
		public boolean isStopping() {
			return stopping;
		}

		public void setStopping(boolean stopping) {
			this.stopping = stopping;
		}

		ChatMessage addSubagent(int id, String model, String task, Map<String, List<String>> access, Runnable stop) {
			ChatMessage card = new ChatMessage(nextId(), ChatMessage.MessageRole.SYSTEM,
					"Subagent " + id + " · " + model, ChatMessage.MessageState.STREAMING);
			card.exportable = false;
			Conversation transcript = new Conversation(owner);
			transcript.addMessage(ChatMessage.MessageRole.USER, task);
			card.subagent = new SubagentLog(card, id, model, transcript, stop, -1, access);
			messages.add(card);
			follow(false);
			return card;
		}

		public boolean isEmpty() {
			return messages.isEmpty();
		}

		private String nextId() {
			return "msg_" + System.currentTimeMillis() + "_" + messages.size();
		}

		public String addMessage(ChatMessage.MessageRole role, String content) {
			return addMessage(role, content, List.of());
		}

		/** Adds a message showing {@code images} (the user's snips) under its text. */
		public String addMessage(ChatMessage.MessageRole role, String content, List<File> images) {
			String id = nextId();
			ChatMessage message = new ChatMessage(id, role, content);
			message.setImages(images);
			messages.add(message);
			follow(role == ChatMessage.MessageRole.USER);
			return id;
		}

		public String addConfirmMessage(String content, ConfirmCallback confirmCallback) {
			return addConfirmMessage(ChatMessage.MessageRole.ASSISTANT, content, confirmCallback);
		}

		public String addConfirmMessage(ChatMessage.MessageRole role, String content,
				ConfirmCallback confirmCallback) {
			String id = nextId();
			messages.add(ChatMessage.createConfirmMessage(id, role, content, confirmCallback));
			// The user has to act on it, so bring it into view.
			follow(true);
			return id;
		}

		public String addStreamingMessage(ChatMessage.MessageRole role, String initialContent) {
			String id = nextId();
			messages.add(new ChatMessage(id, role, initialContent, ChatMessage.MessageState.STREAMING));
			follow(false);
			return id;
		}

		public String addAskMessage(String content, TextInputCallback askCallback) {
			return addAskMessage(ChatMessage.MessageRole.ASSISTANT, content, askCallback);
		}

		/**
		 * Starts a streaming row for the model's reasoning. It is collapsed, kept
		 * out of the exported chatlog, and completed with {@link #setMessageState}.
		 */
		public String addThinkingMessage(String initialContent) {
			String id = nextId();
			ChatMessage message = new ChatMessage(id, ChatMessage.MessageRole.ASSISTANT, initialContent,
					ChatMessage.MessageState.STREAMING);
			message.thinking = true;
			message.exportable = false;
			messages.add(message);
			follow(false);
			return id;
		}

		public String addAskMessage(ChatMessage.MessageRole role, String content, TextInputCallback askCallback) {
			String id = nextId();
			messages.add(ChatMessage.createAskMessage(id, role, content, askCallback));
			follow(true);
			return id;
		}

		public boolean updateMessage(String messageId, String content) {
			ChatMessage message = getMessage(messageId);
			if (message == null) {
				return false;
			}
			message.setContent(content);
			return true;
		}

		public ChatMessage getMessage(String messageId) {
			for (ChatMessage message : messages) {
				if (message.getId().equals(messageId)) {
					return message;
				}
			}
			return null;
		}

		public boolean appendToMessage(String messageId, String additionalContent) {
			ChatMessage message = getMessage(messageId);
			if (message == null) {
				return false;
			}
			message.appendContent(additionalContent);
			return true;
		}

		public boolean setMessageState(String messageId, ChatMessage.MessageState state) {
			ChatMessage message = getMessage(messageId);
			if (message == null) {
				return false;
			}
			message.setState(state);
			return true;
		}

		/** @see AIChatDisplay#addErrorMessage(String) */
		public String addErrorMessage(String content) {
			String id = addMessage(ChatMessage.MessageRole.SYSTEM, content);
			ChatMessage message = getMessage(id);
			if (message != null) {
				message.setState(ChatMessage.MessageState.ERROR);
				message.exportable = false;
			}
			return id;
		}

		public String addCountdownMessage(String content, long durationMs, CountdownCallback callback) {
			return addCountdownMessage(ChatMessage.MessageRole.ASSISTANT, content, durationMs, callback);
		}

		public String addCountdownMessage(ChatMessage.MessageRole role, String content, long durationMs,
				CountdownCallback callback) {
			String id = nextId();
			ChatMessage message = ChatMessage.createCountdownMessage(id, role, content, durationMs, callback);
			message.exportable = false;
			messages.add(message);
			follow(true);
			return id;
		}

		/**
		 * New content arrived. The view keeps following it if it was scrolled to the
		 * bottom; otherwise the "new messages" pill appears instead of yanking the
		 * user away from what they are reading.
		 */
		public void scrollToBottom() {
			follow(false);
		}

		private void follow(boolean force) {
			if (owner.conversation == this) {
				owner.followNewContent(force);
			} else if (force) {
				stickToBottom = true;
			} else if (!stickToBottom) {
				unread = true;
			}
		}

		/** Immutable copies for the session writer. Tool previews stay out of model context. */
		private record SavedSubagent(int id, String model, long elapsed, List<SavedMessage> messages,
				Map<String, List<String>> access) {}
		private record SavedTool(String input, String output, List<File> attachments, String folder) {}

		private record SavedMessage(String id, ChatMessage.MessageRole role, String content,
				ChatMessage.MessageState state, long timestamp, boolean exportable, List<File> images,
				SavedSubagent subagent, SavedTool tool) {
			JSONObject json() {
				JSONObject value = new JSONObject().put("id", id).put("role", role.name()).put("content", content)
						.put("state", state.name()).put("timestamp", timestamp).put("exportable", exportable);
				if (!images.isEmpty()) value.put("images", filePaths(images));
				if (subagent != null) {
					JSONArray rows = new JSONArray();
					for (SavedMessage message : subagent.messages) rows.put(message.json());
					JSONObject child = new JSONObject().put("id", subagent.id).put("model", subagent.model)
							.put("elapsed", subagent.elapsed).put("messages", rows);
					if (subagent.access != null) child.put("access", new JSONObject(subagent.access));
					value.put("subagent", child);
				}
				if (tool != null) {
					value.put("tool", new JSONObject().put("input", tool.input).put("output", tool.output)
							.put("attachments", filePaths(tool.attachments)).put("folder", tool.folder));
				}
				return value;
			}
		}

		public record Snapshot(List<SavedMessage> messages, String draft, List<File> attachments,
				String configDir, String configLabel, boolean interrupted) {
			public boolean empty() {
				return messages.isEmpty() && draft.isEmpty() && attachments.isEmpty() && configDir == null;
			}

			public JSONObject json() {
				JSONArray rows = new JSONArray();
				for (SavedMessage message : messages) rows.put(message.json());
				return new JSONObject().put("messages", rows).put("draft", draft)
						.put("attachments", filePaths(attachments)).put("configDir", configDir)
						.put("configLabel", configLabel).put("interrupted", interrupted);
			}
		}

		/** Keep the original mention text. exportMessages expands it for the current project at send time. */
		public Snapshot snapshot() {
			return new Snapshot(savedMessages(false), owner.conversation == this ? owner.getInputText() : draft,
					List.copyOf(draftImages), claudeConfigDir, claudeConfigLabel, running);
		}

		private List<SavedMessage> savedMessages(boolean nested) {
			List<SavedMessage> rows = new ArrayList<>();
			for (ChatMessage m : messages) {
				if (m.thinking || m.type == MessageType.COUNTDOWN || m.type == MessageType.CONFIRM) continue;
				SubagentLog log = m.subagent;
				SavedSubagent child = log == null ? null : new SavedSubagent(log.id, log.model,
						log.elapsedMillis(), log.transcript.savedMessages(true), log.access);
				SavedTool tool = null;
				if (nested && m.isToolCall()) {
					ToolDetails.Result result = m.toolResult;
					tool = new SavedTool(m.toolInput, result == null ? null : result.text(),
							result == null ? List.of() : result.attachments(),
							result == null || result.folder() == null ? null : result.folder().toString());
				}
				rows.add(new SavedMessage(m.id, m.role, m.content, m.state, m.timestamp, m.exportable, m.images, child, tool));
			}
			return List.copyOf(rows);
		}

		/** Loads an idle tab. Callbacks, tool handles and credentials belong to the old process. */
		public void restore(JSONObject saved, AgentSession session) {
			List<ChatMessage> restored = restoreMessages(saved.getJSONArray("messages"), false);
			String config = saved.optString("configDir", null);
			if (config != null) session.bind(config);
			claudeConfigDir = config;
			claudeConfigLabel = saved.optString("configLabel", "Default");
			draft = saved.optString("draft");
			draftImages.addAll(readFiles(saved.optJSONArray("attachments")));
			messages.addAll(restored);
			if (saved.optBoolean("interrupted")) {
				ChatMessage notice = new ChatMessage(nextId(), ChatMessage.MessageRole.SYSTEM,
						"Neu closed during this reply. Send a message to continue.");
				notice.exportable = false;
				messages.add(notice);
			}
		}

		private List<ChatMessage> restoreMessages(JSONArray rows, boolean nested) {
			List<ChatMessage> restored = new ArrayList<>();
			for (int i = 0; i < rows.length(); i++) {
				ChatMessage m = readMessage(rows.getJSONObject(i), i);
				switch (m.state) {
				case SENDING, STREAMING, WAITING -> m.state = ChatMessage.MessageState.CANCELLED;
				default -> {}
				}
				JSONObject child = rows.getJSONObject(i).optJSONObject("subagent");
				if (!nested && child != null) {
					Conversation transcript = new Conversation(owner);
					transcript.messages.addAll(restoreMessages(child.getJSONArray("messages"), true));
					m.exportable = false;
					JSONObject savedAccess = child.optJSONObject("access");
					Map<String, List<String>> access = null;
					if (savedAccess != null) {
						access = new LinkedHashMap<>();
						for (String server : savedAccess.keySet().stream().sorted().toList()) {
							JSONArray names = savedAccess.getJSONArray(server);
							List<String> tools = new ArrayList<>();
							for (int j = 0; j < names.length(); j++) tools.add(names.getString(j));
							access.put(server, List.copyOf(tools));
						}
					}
					m.subagent = new SubagentLog(m, child.getInt("id"), child.getString("model"), transcript,
							null, Math.max(0, child.optLong("elapsed")), access);
				}
				JSONObject tool = rows.getJSONObject(i).optJSONObject("tool");
				if (nested && tool != null) {
					m.toolInput = tool.optString("input", null);
					if (tool.has("output")) {
						String text = tool.getString("output");
						m.toolResult = new ToolDetails.Result(text, ToolDetails.json(text),
								readFiles(tool.optJSONArray("attachments")),
								tool.has("folder") ? Path.of(tool.getString("folder")) : null, null);
					}
				}
				restored.add(m);
			}
			return restored;
		}

		/**
		 * The chatlog sent to the agent as context: role and content of exportable
		 * messages, with {@code @project} mentions in user turns resolved to paths
		 * and attached snips listed as {@code images} paths.
		 */
		public JSONArray exportMessages() {
			JSONArray messagesArray = new JSONArray();
			for (ChatMessage message : messages) {
				if (message.exportable == false) {
					continue;
				}
				if (message.type == MessageType.CONFIRM || message.type == MessageType.COUNTDOWN)
					continue;
				JSONObject msgJson = new JSONObject();
				msgJson.put("role", message.getRole().name().toLowerCase());
				String content = message.getContent();
				if (message.getRole() == ChatMessage.MessageRole.USER) {
					content = owner.mentions.expand(content);
				}
				msgJson.put("content", content);
				putImages(msgJson, message);
				messagesArray.put(msgJson);
			}
			return messagesArray;
		}
	}

	private static JSONArray filePaths(List<File> files) {
		JSONArray paths = new JSONArray();
		for (File file : files) paths.put(file.getAbsolutePath());
		return paths;
	}

	private static List<File> readFiles(JSONArray paths) {
		List<File> files = new ArrayList<>();
		for (int i = 0; paths != null && i < paths.length(); i++) files.add(new File(paths.getString(i)));
		return files;
	}

	private static void putImages(JSONObject json, ChatMessage message) {
		if (!message.getImages().isEmpty()) json.put("images", filePaths(message.getImages()));
	}

	private void followNewContent(boolean force) {
		if (force) {
			view.stickToBottom = true;
			view.unreadBelow = false;
		} else if (!view.stickToBottom) {
			view.unreadBelow = true;
		}
	}

	/**
	 * Where a chat's message list is drawn and how far it is scrolled. The panel
	 * keeps one for its own chat; another display keeps its own to show a
	 * conversation with {@link AIChatDisplay#paintTranscript}.
	 */
	public static final class ChatViewport {
		final Rectangle area = new Rectangle();
		/** Eases toward scrollTarget; follows the newest output while stickToBottom. */
		volatile float scrollPos;
		volatile float scrollTarget;
		volatile int maxScrollOffset;
		volatile boolean stickToBottom = true;
		volatile boolean unreadBelow;
		long lastFrameNanos;
		boolean draggingScrollbar;
		final Rectangle scrollThumb = new Rectangle();
		private volatile List<ChatViewport> logs = List.of();

		private ChatViewport at(double x, double y) {
			if (area.contains(x, y)) {
				for (ChatViewport log : logs) if (log.area.contains(x, y)) return log;
			}
			return this;
		}

		/** Wheel events move the log under the pointer, passing through at its limits. */
		void scrollAt(Point point, float pixels) {
			ChatViewport target = at(point.x, point.y);
			if (target != this && (pixels < 0 ? target.scrollPos <= 0 : target.scrollPos >= target.maxScrollOffset)) {
				target = this;
			}
			target.scrollBy(pixels);
		}

		private int contentHeight;
		private volatile Rectangle expandedRow;

		/** Reveal the new content without scrolling its disclosure control out of reach. */
		void revealExpansion(Rectangle row) {
			stickToBottom = false;
			expandedRow = row;
		}

		void measureContent(int total) {
			maxScrollOffset = Math.max(0, total - area.height);
			Rectangle row = expandedRow;
			expandedRow = null;
			if (row != null && total > contentHeight) {
				int overflow = row.y + row.height + (total - contentHeight) + 8 - (area.y + area.height);
				int room = row.y - area.y - 8;
				scrollTarget = scrollPos + Math.max(0, Math.min(room, overflow));
			}
			contentHeight = total;
		}

		/** Where the message list goes, in the painting display's coordinates. */
		public void setArea(Rectangle bounds) {
			area.setBounds(bounds);
		}

		/** Scrolls by {@code pixels} (positive is down); scrolling up stops following new output. */
		public void scrollBy(float pixels) {
			if (pixels < 0) {
				stickToBottom = false;
			}
			if (stickToBottom) {
				return;
			}
			scrollTarget = Math.max(0, Math.min(maxScrollOffset, scrollTarget + pixels));
		}

		/** Follows the newest output again. */
		public void jumpToLatest() {
			stickToBottom = true;
			unreadBelow = false;
		}

		/** Shows the start of the conversation and stops following new output. */
		public void scrollToTop() {
			stickToBottom = false;
			unreadBelow = false;
			scrollPos = scrollTarget = 0;
		}
	}

	/**
	 * Draws {@code conv}'s messages exactly as this panel draws its own chat,
	 * into {@code vp}'s area of another display, and returns the clickable regions
	 * for {@link #handleTranscriptClick}. Call it from the render thread.
	 */
	public List<ChatMarkdown.Hit> paintTranscript(Graphics2D g2d, ChatViewport vp, Conversation conv, int mx,
			int my) {
		theme = ChatMarkdown.Theme.current(theme);
		List<ChatMarkdown.Hit> hits = new ArrayList<>();
		Shape clip = g2d.getClip();
		try {
			drawChatArea(g2d, vp, conv.messages, conv, false, mx, my, hits, new ArrayList<>());
		} finally {
			g2d.setClip(clip);
		}
		return hits;
	}

	/**
	 * Acts on a click at {@code p} in a transcript drawn by {@link #paintTranscript}:
	 * expands tool calls and thinking, opens links, copies. True if it hit something.
	 */
	public boolean handleTranscriptClick(List<ChatMarkdown.Hit> hits, ChatViewport vp, Point p) {
		for (int i = hits.size() - 1; i >= 0; i--) {
			ChatMarkdown.Hit hit = hits.get(i);
			if (!hit.bounds.contains(p) || !vp.area.contains(p)) {
				continue;
			}
			switch (hit.kind) {
			case HIT_JUMP -> ((ChatViewport) hit.owner).jumpToLatest();
			case ChatMarkdown.HIT_LINK, ChatMarkdown.HIT_COPY, ChatMarkdown.HIT_TOGGLE, HIT_TOOL, HIT_GROUP, HIT_SUBAGENT, HIT_ACCESS, HIT_STOP_CHILD,
					ToolDetails.TOGGLE, ToolDetails.MORE, ToolDetails.RAW, ToolDetails.MEDIA, ToolDetails.COPY_VALUE -> handleHit(hit, vp);
			default -> {
			}
			}
			return true;
		}
		return false;
	}

	/** A new, empty conversation that can be shown in this panel. */
	public Conversation newConversation() {
		return new Conversation(this);
	}

	/** The conversation on screen. */
	public Conversation getConversation() {
		return conversation;
	}

	/**
	 * Shows {@code next} in the panel, keeping the outgoing conversation's scroll
	 * position and unsent input so they come back with it.
	 */
	public void setConversation(Conversation next) {
		if (next == null || next == conversation) {
			return;
		}
		if (next.owner != this) {
			throw new IllegalArgumentException("The conversation belongs to another chat panel.");
		}
		conversation.scrollTarget = view.scrollPos;
		conversation.stickToBottom = view.stickToBottom;
		conversation.unread = view.unreadBelow;
		conversation.draft = getInputText();
		conversation = next;
		view.logs = List.of();
		messages = next.messages;
		attachments = next.draftImages;
		modelDropdownOpen = false;
		claudeConfigDropdownOpen = false;
		thinkingDropdownOpen = false;
		closeSuggestions();
		replaceInput(next.draft);
		clearMessageHistory();
		for (ChatMessage message : next.messages) {
			if (message.role == ChatMessage.MessageRole.USER) addToMessageHistory(message.content);
		}
		undoStack.clear();
		redoStack.clear();
		historyIndex = -1;
		view.scrollPos = view.scrollTarget = next.scrollTarget;
		view.stickToBottom = next.stickToBottom;
		view.unreadBelow = next.unread;
	}

	/** What a new chat replaced: enough to put the old conversation back. */
	private record ClearedChat(List<ChatMessage> messages, String configDir, String configLabel, AgentChecklist checklist) {
	}

	/**
	 * Asks before starting a new chat. An empty chat has nothing to lose, so it is
	 * cleared without asking.
	 */
	public void requestNewChat() {
		if (conversation.isRunning() || messages.isEmpty()) {
			clearChat();
			return;
		}
		Conversation target = conversation;
		HostDialogs.choose("New chat",
				"Start a new chat? The current conversation is cleared. You can undo this until you send a message.",
				new String[] { "New chat", "Cancel" }, choice -> {
					if (choice == 0 && conversation == target) {
						clearChat();
					}
				});
	}

	/** True while the last new chat can still be undone: nothing has been sent since. */
	public boolean canUndoNewChat() {
		return conversation.beforeNewChat != null && messages.isEmpty() && !conversation.isRunning();
	}

	/** Brings back the conversation the last new chat replaced, with its Claude config. */
	public void undoNewChat() {
		ClearedChat previous = conversation.beforeNewChat;
		if (previous == null || !canUndoNewChat()) {
			return;
		}
		if (callback != null) {
			try {
				callback.onChatRestored(previous.configDir());
			} catch (IllegalStateException e) {
				showToast(e.getMessage());
				return;
			}
		}
		conversation.beforeNewChat = null;
		conversation.claudeConfigDir = previous.configDir();
		conversation.claudeConfigLabel = previous.configLabel();
		conversation.checklist = previous.checklist();
		messages.addAll(previous.messages());
		clearMessageHistory();
		for (ChatMessage message : messages) {
			if (message.role == ChatMessage.MessageRole.USER) addToMessageHistory(message.content);
		}
		followNewContent(true);
		if (callback != null) {
			callback.onChatSaved();
		}
		showToast("Restored the previous chat");
	}

	/** Clears the chat and starts a new agent session, unlocking the Claude config. */
	public void clearChat() {
		if (conversation.isRunning()) {
			addMessage(ChatMessage.MessageRole.SYSTEM, "Stop the agent before starting a new session.");
			return;
		}
		if (!messages.isEmpty()) {
			conversation.beforeNewChat = new ClearedChat(List.copyOf(messages), conversation.claudeConfigDir,
					conversation.claudeConfigLabel, conversation.checklist);
		}
		conversation.checklist = new AgentChecklist();
		messages.clear();
		clearMessageHistory();
		view.scrollPos = view.scrollTarget = 0;
		view.maxScrollOffset = 0;
		view.stickToBottom = true;
		view.unreadBelow = false;
		conversation.claudeConfigDir = null;
		conversation.claudeConfigLabel = null;

		if (callback != null) {
			callback.onChatCleared();
		}
	}

	public List<ChatMessage> getMessages() {
		return new ArrayList<>(messages);
	}

	/** Scrolls to the newest message and keeps following new output. */
	public void scrollToBottom() {
		followNewContent(true);
	}

	// Input management methods
	public String getInputText() {
		return String.join("\n", inputLines);
	}

	/** Replaces the input, putting the caret at the end. */
	public void setInputText(String text) {
		replaceInput(text);
		historyIndex = -1;
		currentInputBackup = "";
		undoStack.clear();
		redoStack.clear();
	}

	/** Replaces the input text without touching history browsing or undo. */
	private void replaceInput(String text) {
		inputLines.clear();
		if (text != null) {
			inputLines.addAll(Arrays.asList(text.split("\n", -1)));
		}
		if (inputLines.isEmpty()) {
			inputLines.add("");
		}
		cursorLine = inputLines.size() - 1;
		cursorColumn = inputLines.get(cursorLine).length();
		clearInputSelection();
		stickyCaretX = -1;
		inputScrollOffset = 0;
		caretScrollPending = true;
		updateSuggestions();
	}

	public void clearInput() {
		replaceInput("");
		historyIndex = -1;
		currentInputBackup = "";
	}

	// Model management
	public String getSelectedModel() {
		return selectedModel;
	}

	public String getSubagentModel() {
		return subagentModel.isEmpty() ? selectedModel : subagentModel;
	}

	public void setSelectedModel(String model) {
		if (model == null || model.trim().isEmpty())
			return;
		// Accept both "provider:model" and legacy "model" only
		if (model.contains(":")) {
			if (availableModels.contains(model)) {
				this.selectedModel = model;
				saveModel(SELECTED_MODEL_KEY, model);
			}
			return;
		}
		// Legacy: try to find a provider that contains this model name
		for (Map.Entry<String, List<String>> e : providerModels.entrySet()) {
			if (e.getValue().contains(model)) {
				this.selectedModel = e.getKey() + ":" + model;
				saveModel(SELECTED_MODEL_KEY, this.selectedModel);
				return;
			}
		}
	}

	public List<String> getAvailableModels() {
		return new ArrayList<>(availableModels);
	}

	public void setAvailableModels(List<String> models) {
		// Back-compat: directly set flattened list (expects entries like
		// "provider:model" or just model)
		List<String> flattened = new ArrayList<>();
		for (String m : models) {
			if (m == null)
				continue;
			String val = m.trim();
			if (val.isEmpty())
				continue;
			flattened.add(val);
		}
		this.availableModels = flattened;
		// Try to keep selected model, else pick first
		ensureSelectionAvailable();
	}

	public Map<String, List<String>> getProviderModels() {
		// Return a copy to avoid external mutation
		Map<String, List<String>> copy = new LinkedHashMap<>();
		for (Map.Entry<String, List<String>> e : providerModels.entrySet()) {
			copy.put(e.getKey(), new ArrayList<>(e.getValue()));
		}
		return copy;
	}

	public void setProviderModels(Map<String, List<String>> providersToModels) {
		if (providersToModels == null || providersToModels.isEmpty())
			return;
		providerModels.clear();
		// Preserve order if caller passed LinkedHashMap; otherwise, natural iteration
		// order
		for (Map.Entry<String, List<String>> e : providersToModels.entrySet()) {
			String provider = e.getKey();
			List<String> models = e.getValue() != null ? e.getValue() : new ArrayList<>();
			providerModels.put(provider, new ArrayList<>(models));
		}
		rebuildAvailableModels();
		ensureSelectionAvailable();
	}

	// ------------------------------------------------------------------
	// Provider limit detection
	// ------------------------------------------------------------------

	/**
	 * Wording the Claude Code and Codex CLIs (and the APIs behind them) use when a
	 * plan, rate, or credit limit stops a request. Matched case-insensitively.
	 */
	private static final String[] LIMIT_PHRASES = { "usage limit reached", "hit your usage limit",
			"usage limit exceeded", "rate limit exceeded", "rate limit reached", "rate_limit_error",
			"insufficient_quota", "credit balance is too low" };

	/**
	 * Wording that means a limit only when it comes from a failure - the model
	 * itself may well write "limit reached" into the code it generates.
	 */
	private static final String[] WEAK_LIMIT_PHRASES = { "limit reached", "limit will reset", "too many requests",
			"quota exceeded", "out of credits", "429" };

	/** Markers that the text is a failure report rather than model output. */
	private static final String[] ERROR_MARKERS = { "error", "exception", "failed", "cli exited", "cli reported" };

	private static final Pattern RESET_EPOCH = Pattern.compile("\\|(\\d{10,13})\\b");
	private static final Pattern RESET_PHRASE = Pattern
			.compile("(?i)reset[sn]?\\s+((?:at|in|on)\\s+[^.\\n]{1,40})");

	/**
	 * Checks CLI output for a usage/rate limit failure.
	 *
	 * @param text  anything the provider produced - a stream chunk, a final
	 *              response, or an error string
	 * @param model the selected "provider:model" string, used to name the CLI that
	 *              ran out of quota
	 * @return a message to show the user, or null when this is not a limit failure
	 */
	public static String describeProviderLimit(String text, String model) {
		if (text == null || text.isBlank()) {
			return null;
		}
		String lower = text.toLowerCase();
		boolean limited = containsAny(lower, LIMIT_PHRASES);
		if (!limited && containsAny(lower, ERROR_MARKERS)) {
			limited = containsAny(lower, WEAK_LIMIT_PHRASES);
		}
		if (!limited) {
			return null;
		}

		StringBuilder sb = new StringBuilder();
		sb.append(cliNameFor(model, lower)).append(" hit its usage limit, so Magic Hand can't generate any more code.");
		String reset = describeResetTime(text);
		if (reset != null) {
			sb.append(" Your limit resets ").append(reset).append('.');
		}
		sb.append("\n\nStopping here. Wait for the limit to reset, or pick a different model from the dropdown above.");
		sb.append("\n\nReported by the CLI: ").append(firstMeaningfulLine(text));
		return sb.toString();
	}

	private static boolean containsAny(String lower, String[] phrases) {
		for (String phrase : phrases) {
			if (lower.contains(phrase)) {
				return true;
			}
		}
		return false;
	}

	/** Names the CLI behind the selected model, falling back to the error text. */
	private static String cliNameFor(String model, String lowerText) {
		String lowerModel = model == null ? "" : model.toLowerCase();
		if (lowerModel.startsWith("anthropic") || lowerModel.contains("claude")) {
			return "The Claude Code CLI";
		}
		if (lowerModel.startsWith("openai") || lowerModel.contains("gpt")) {
			return "The Codex CLI";
		}
		if (lowerText.contains("claude")) {
			return "The Claude Code CLI";
		}
		if (lowerText.contains("codex")) {
			return "The Codex CLI";
		}
		return "The AI CLI";
	}

	/**
	 * Pulls a reset time out of the error. Claude reports it as a unix timestamp
	 * after a pipe ("usage limit reached|1735689600"); other wording is quoted back
	 * as-is.
	 */
	private static String describeResetTime(String text) {
		Matcher epoch = RESET_EPOCH.matcher(text);
		if (epoch.find()) {
			try {
				long value = Long.parseLong(epoch.group(1));
				long millis = epoch.group(1).length() > 10 ? value : value * 1000L;
				ZonedDateTime reset = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault());
				// Reset times often land on the next day, so only drop the day part when
				// it really is later today.
				String pattern = reset.toLocalDate().equals(ZonedDateTime.now().toLocalDate()) ? "h:mm a"
						: "EEE h:mm a";
				return "at " + DateTimeFormatter.ofPattern(pattern).format(reset);
			} catch (Exception e) {
				// Fall through to the phrase match below.
			}
		}
		Matcher phrase = RESET_PHRASE.matcher(text);
		if (phrase.find()) {
			return phrase.group(1).trim();
		}
		return null;
	}

	private static String firstMeaningfulLine(String text) {
		for (String line : text.split("\\R")) {
			String trimmed = line.trim();
			if (!trimmed.isEmpty()) {
				return trimmed.length() > 200 ? trimmed.substring(0, 200) + "..." : trimmed;
			}
		}
		return text.trim();
	}

	// Convenience: update just the Ollama models (e.g., from external code)
	public void setOllamaModels(List<String> ollamaModels) {
		if (ollamaModels == null)
			return;
		providerModels.put("ollama", new ArrayList<>(ollamaModels));
		rebuildAvailableModels();
		ensureSelectionAvailable();
	}

	// Auto-populate Ollama models using Loom-Runtime's OllamaListModelsNode helpers
	private void refreshOllamaModelsAsync() {
		new Thread(() -> {
			try {
				String ollamaUrl = LoomSettings.applyConfiguredOllamaUrl();
				JSONObject response = OllamaListModelsNode.fetchAvailableModels(ollamaUrl);
				JSONArray arr = response.optJSONArray("models");
				if (arr == null)
					arr = new JSONArray();
				List<String> names = OllamaListModelsNode.extractModelNames(arr);
				if (names == null)
					names = new ArrayList<>();
				// Update provider map
				providerModels.put("ollama", new ArrayList<>(names));
				rebuildAvailableModels();
				// A saved Ollama model only becomes available once this list loads.
				String saved = savedModel(SELECTED_MODEL_KEY);
				if (saved != null && !saved.equals(selectedModel) && availableModels.contains(saved)) {
					selectedModel = saved;
				}
			} catch (Throwable t) {
				// Ignore: Ollama may not be running
			}
		}).start();
	}

	// ------------------------------------------------------------------
	// Sending
	// ------------------------------------------------------------------

	private void sendMessage() {
		String message = getInputText().trim();
		List<File> images = List.copyOf(attachments);
		if (message.isEmpty() && images.isEmpty()) {
			return;
		}
		if (!claimClaudeConfigForSession()) {
			return;
		}
		conversation.beforeNewChat = null;
		if (!message.isEmpty()) {
			addToMessageHistory(message);
		}
		recordUndo(false);
		clearInput();
		attachments.clear();
		closeSuggestions();
		followNewContent(true);
		if (callback != null) {
			callback.onMessageSent(message, images);
		}
	}

	/** The snips attached to the next message. */
	public List<File> getAttachments() {
		return List.copyOf(attachments);
	}

	/**
	 * Lets the user drag over part of the Neu window and attaches what they
	 * select to the next message. The chat panel hides while the window is
	 * captured, so the snip shows what is behind it.
	 */
	public void startSnip() {
		if (snipping) {
			return;
		}
		if (attachments.size() >= MAX_ATTACHMENTS) {
			showToast("Up to " + MAX_ATTACHMENTS + " attachments per message");
			return;
		}
		snipping = true;
		closeSuggestions();
		modelDropdownOpen = false;
		claudeConfigDropdownOpen = false;
		thinkingDropdownOpen = false;
		boolean wasVisible = visible;
		List<File> target = attachments;
		WindowSnipper.begin(graphicsPanel, () -> visible = false, () -> visible = wasVisible, image -> {
			snipping = false;
			attachImage(image, target);
			Display.setFocused(this);
		}, () -> {
			snipping = false;
			Display.setFocused(this);
		});
	}

	/** Saves {@code image} with the chat's snips and attaches it to the next message. */
	public void attachImage(BufferedImage image) {
		attachImage(image, attachments);
	}

	/** Saves in the background, then adds to {@code target}: the draft that was on screen when the snip began. */
	private void attachImage(BufferedImage image, List<File> target) {
		Thread saver = new Thread(() -> {
			try {
				File file = saveSnip(image);
				thumbnails.put(file, scaleDown(image, THUMB_MAX_SIDE));
				thumbnailsRequested.add(file);
				target.add(file);
				caretScrollPending = true;
			} catch (IOException | RuntimeException e) {
				showToast("Could not save the snip: " + e.getMessage());
			}
		}, "Chat-Snip");
		saver.setDaemon(true);
		saver.start();
	}

	/** Attaches an image file that already exists, such as one pasted from Finder. */
	public boolean attachImageFile(File file) {
		return attachFile(file);
	}

	/**
	 * Attaches a file or folder that already exists (an image, document, video…)
	 * to the next message. The agent gets its path and opens it with its file tools.
	 */
	public boolean attachFile(File file) {
		if (file == null || !file.exists()) {
			return false;
		}
		File absolute = file.getAbsoluteFile();
		if (attachments.size() >= MAX_ATTACHMENTS || attachments.contains(absolute)) {
			return false;
		}
		attachments.add(absolute);
		caretScrollPending = true;
		return true;
	}

	/**
	 * Attaches dropped or pasted files, saying so when some did not fit.
	 * Returns the number attached.
	 */
	public int attachFiles(List<File> files) {
		int attached = 0;
		int skipped = 0;
		for (File file : files) {
			if (file == null || attachments.contains(file.getAbsoluteFile())) {
				continue;
			}
			if (attachFile(file)) {
				attached++;
			} else {
				skipped++;
			}
		}
		if (skipped > 0) {
			showToast(attachments.size() >= MAX_ATTACHMENTS
					? "Up to " + MAX_ATTACHMENTS + " attachments per message"
					: "Could not attach " + skipped + (skipped == 1 ? " file" : " files"));
		}
		return attached;
	}

	/** Shows or hides the drop frame, for drags the panel can't see itself (from the project panel). */
	public void setDropHover(boolean hover) {
		dropHover = hover;
	}

	@Override
	public boolean onFilesDragOver(List<File> files) {
		dropHover = true;
		return true;
	}

	@Override
	public void onFilesDragExit() {
		dropHover = false;
	}

	@Override
	public boolean onFilesDropped(List<File> files) {
		dropHover = false;
		if (files == null || files.isEmpty()) {
			return false;
		}
		attachFiles(files);
		Display.setFocused(this);
		return true;
	}

	/** Writes {@code image} as a PNG into the app's chat-snips folder. */
	static File saveSnip(BufferedImage image) throws IOException {
		File dir = AppDirs.dir("chat-snips");
		String stamp = LocalDateTime.now().format(SNIP_STAMP);
		File file = new File(dir, "snip-" + stamp + ".png");
		for (int i = 2; file.exists(); i++) {
			file = new File(dir, "snip-" + stamp + "-" + i + ".png");
		}
		if (!ImageIO.write(image, "png", file)) {
			throw new IOException("no PNG writer");
		}
		return file;
	}

	private void stopMessage() {
		if (callback != null) {
			callback.onMessageStopped();
		}
	}

	// If there is an active ASK message, submit current input as its answer
	private boolean submitActiveAsk() {
		for (int i = messages.size() - 1; i >= 0; i--) {
			ChatMessage message = messages.get(i);
			if (message.type == ChatMessage.MessageType.ASK && !message.askHandled
					&& message.getState() != ChatMessage.MessageState.COMPLETE
					&& message.getState() != ChatMessage.MessageState.CANCELLED) {
				String answer = getInputText().trim();
				message.askHandled = true;
				if (!answer.isEmpty()) {
					addMessage(ChatMessage.MessageRole.USER, answer);
				}
				clearInput();
				if (message.askCallback != null) {
					try {
						new Thread(() -> {
							message.askCallback.act(answer);
							message.setState(ChatMessage.MessageState.COMPLETE);
						}).start();
					} catch (Throwable t) {
						message.setState(ChatMessage.MessageState.ERROR);
					}
				} else {
					message.setState(ChatMessage.MessageState.COMPLETE);
				}
				return true;
			}
		}
		return false;
	}

	// ------------------------------------------------------------------
	// Editing
	// ------------------------------------------------------------------

	private void leaveHistory() {
		if (historyIndex != -1) {
			historyIndex = -1;
			currentInputBackup = "";
		}
	}

	private void insertCharacter(char c) {
		leaveHistory();
		if (hasInputSelection) {
			deleteSelection();
		}
		String currentLine = getCurrentInputLine();
		int col = Math.min(cursorColumn, currentLine.length());
		inputLines.set(cursorLine, currentLine.substring(0, col) + c + currentLine.substring(col));
		cursorColumn = col + 1;
		stickyCaretX = -1;
		resetCursorBlink();
	}

	private void insertNewLine() {
		leaveHistory();
		if (hasInputSelection) {
			deleteSelection();
		}
		String currentLine = getCurrentInputLine();
		int col = Math.min(cursorColumn, currentLine.length());
		inputLines.set(cursorLine, currentLine.substring(0, col));
		inputLines.add(cursorLine + 1, currentLine.substring(col));
		cursorLine++;
		cursorColumn = 0;
		stickyCaretX = -1;
		resetCursorBlink();
	}

	private void handleBackspace() {
		leaveHistory();
		if (hasInputSelection) {
			deleteSelection();
		} else if (cursorColumn > 0) {
			String currentLine = getCurrentInputLine();
			int start = cursorColumn - 1;
			// A mention badge is deleted as a whole.
			for (NeuFileMentions.Mention mention : mentions.findMentions(currentLine)) {
				if (mention.end() == cursorColumn) {
					start = mention.start();
					break;
				}
			}
			inputLines.set(cursorLine, currentLine.substring(0, start) + currentLine.substring(cursorColumn));
			cursorColumn = start;
		} else if (cursorLine > 0) {
			String currentLine = getCurrentInputLine();
			cursorLine--;
			cursorColumn = inputLines.get(cursorLine).length();
			inputLines.set(cursorLine, inputLines.get(cursorLine) + currentLine);
			inputLines.remove(cursorLine + 1);
		}
		clearInputSelection();
		stickyCaretX = -1;
		resetCursorBlink();
	}

	private void handleDelete() {
		leaveHistory();
		if (hasInputSelection) {
			deleteSelection();
		} else {
			String currentLine = getCurrentInputLine();
			if (cursorColumn < currentLine.length()) {
				int end = cursorColumn + 1;
				for (NeuFileMentions.Mention mention : mentions.findMentions(currentLine)) {
					if (mention.start() == cursorColumn) {
						end = mention.end();
						break;
					}
				}
				inputLines.set(cursorLine, currentLine.substring(0, cursorColumn) + currentLine.substring(end));
			} else if (cursorLine < inputLines.size() - 1) {
				String nextLine = inputLines.get(cursorLine + 1);
				inputLines.set(cursorLine, currentLine + nextLine);
				inputLines.remove(cursorLine + 1);
			}
		}
		clearInputSelection();
		stickyCaretX = -1;
		resetCursorBlink();
	}

	/** Start of the word before {@code column}, skipping spaces first. */
	private static int wordStartBefore(String line, int column) {
		int c = Math.min(column, line.length());
		while (c > 0 && Character.isWhitespace(line.charAt(c - 1))) {
			c--;
		}
		while (c > 0 && !Character.isWhitespace(line.charAt(c - 1))) {
			c--;
		}
		return c;
	}

	/** End of the word after {@code column}, skipping spaces first. */
	private static int wordEndAfter(String line, int column) {
		int c = Math.max(0, column);
		while (c < line.length() && Character.isWhitespace(line.charAt(c))) {
			c++;
		}
		while (c < line.length() && !Character.isWhitespace(line.charAt(c))) {
			c++;
		}
		return c;
	}

	private void deleteWordLeft() {
		if (cursorColumn == 0) {
			handleBackspace();
			return;
		}
		leaveHistory();
		String line = getCurrentInputLine();
		int start = wordStartBefore(line, cursorColumn);
		inputLines.set(cursorLine, line.substring(0, start) + line.substring(cursorColumn));
		cursorColumn = start;
		stickyCaretX = -1;
		resetCursorBlink();
	}

	private void deleteWordRight() {
		String line = getCurrentInputLine();
		if (cursorColumn >= line.length()) {
			handleDelete();
			return;
		}
		leaveHistory();
		int end = wordEndAfter(line, cursorColumn);
		inputLines.set(cursorLine, line.substring(0, cursorColumn) + line.substring(end));
		stickyCaretX = -1;
		resetCursorBlink();
	}

	private void deleteToLineStart() {
		if (cursorColumn == 0) {
			handleBackspace();
			return;
		}
		leaveHistory();
		String line = getCurrentInputLine();
		inputLines.set(cursorLine, line.substring(Math.min(cursorColumn, line.length())));
		cursorColumn = 0;
		stickyCaretX = -1;
		resetCursorBlink();
	}

	// ------------------------------------------------------------------
	// Caret movement
	// ------------------------------------------------------------------

	private void beginCaretMove(boolean shiftDown) {
		if (shiftDown && !hasInputSelection) {
			startSelection();
		}
	}

	private void endCaretMove(boolean shiftDown) {
		if (shiftDown) {
			updateSelection();
			if (selectionStartLine == selectionEndLine && selectionStartColumn == selectionEndColumn) {
				clearInputSelection();
			}
		} else {
			clearInputSelection();
		}
		resetCursorBlink();
	}

	/** Collapses a selection to one of its ends; true if there was one. */
	private boolean collapseSelection(boolean toStart) {
		if (!hasInputSelection) {
			return false;
		}
		boolean forward = selectionStartLine < selectionEndLine
				|| (selectionStartLine == selectionEndLine && selectionStartColumn <= selectionEndColumn);
		boolean useStart = toStart == forward;
		cursorLine = useStart ? selectionStartLine : selectionEndLine;
		cursorColumn = useStart ? selectionStartColumn : selectionEndColumn;
		clearInputSelection();
		resetCursorBlink();
		return true;
	}

	private void moveCursorLeft(boolean shiftDown) {
		stickyCaretX = -1;
		if (!shiftDown && collapseSelection(true)) {
			return;
		}
		beginCaretMove(shiftDown);
		if (cursorColumn > 0) {
			cursorColumn--;
		} else if (cursorLine > 0) {
			cursorLine--;
			cursorColumn = getCurrentInputLine().length();
		}
		endCaretMove(shiftDown);
	}

	private void moveCursorRight(boolean shiftDown) {
		stickyCaretX = -1;
		if (!shiftDown && collapseSelection(false)) {
			return;
		}
		beginCaretMove(shiftDown);
		if (cursorColumn < getCurrentInputLine().length()) {
			cursorColumn++;
		} else if (cursorLine < inputLines.size() - 1) {
			cursorLine++;
			cursorColumn = 0;
		}
		endCaretMove(shiftDown);
	}

	private void moveWord(int direction, boolean shiftDown) {
		stickyCaretX = -1;
		beginCaretMove(shiftDown);
		String line = getCurrentInputLine();
		if (direction < 0) {
			if (cursorColumn == 0 && cursorLine > 0) {
				cursorLine--;
				cursorColumn = getCurrentInputLine().length();
			} else {
				cursorColumn = wordStartBefore(line, cursorColumn);
			}
		} else {
			if (cursorColumn >= line.length() && cursorLine < inputLines.size() - 1) {
				cursorLine++;
				cursorColumn = 0;
			} else {
				cursorColumn = wordEndAfter(line, cursorColumn);
			}
		}
		endCaretMove(shiftDown);
	}

	/** Moves the caret one wrapped line up or down, keeping its horizontal position. */
	private void moveCursorVertical(int direction, boolean shiftDown) {
		beginCaretMove(shiftDown);
		List<WrappedLine> wrapped = currentWrap();
		int visual = caretVisualLine(wrapped);
		int target = visual + direction;
		if (inputFm == null) {
			cursorLine = Math.max(0, Math.min(inputLines.size() - 1, cursorLine + direction));
			cursorColumn = Math.min(cursorColumn, getCurrentInputLine().length());
		} else if (target < 0) {
			cursorLine = 0;
			cursorColumn = 0;
		} else if (target >= wrapped.size()) {
			cursorLine = inputLines.size() - 1;
			cursorColumn = getCurrentInputLine().length();
		} else {
			WrappedLine current = wrapped.get(visual);
			if (stickyCaretX < 0) {
				int col = Math.max(0, Math.min(cursorColumn - current.startColumn, current.text.length()));
				stickyCaretX = inputFm.stringWidth(current.text.substring(0, col));
			}
			WrappedLine line = wrapped.get(target);
			cursorLine = line.originalLine;
			cursorColumn = columnAtX(line, stickyCaretX);
		}
		int keepX = stickyCaretX;
		endCaretMove(shiftDown);
		stickyCaretX = keepX;
	}

	private void moveToDocumentEdge(int direction, boolean shiftDown) {
		stickyCaretX = -1;
		beginCaretMove(shiftDown);
		if (direction < 0) {
			cursorLine = 0;
			cursorColumn = 0;
		} else {
			cursorLine = inputLines.size() - 1;
			cursorColumn = getCurrentInputLine().length();
		}
		endCaretMove(shiftDown);
	}

	private void moveCursorHome(boolean shiftDown) {
		stickyCaretX = -1;
		beginCaretMove(shiftDown);
		cursorColumn = 0;
		endCaretMove(shiftDown);
	}

	private void moveCursorEnd(boolean shiftDown) {
		stickyCaretX = -1;
		beginCaretMove(shiftDown);
		cursorColumn = getCurrentInputLine().length();
		endCaretMove(shiftDown);
	}

	// Selection methods
	private void startSelection() {
		hasInputSelection = true;
		selectionStartLine = cursorLine;
		selectionStartColumn = cursorColumn;
		selectionEndLine = cursorLine;
		selectionEndColumn = cursorColumn;
	}

	private void updateSelection() {
		if (hasInputSelection) {
			selectionEndLine = cursorLine;
			selectionEndColumn = cursorColumn;
		}
	}

	private void clearInputSelection() {
		hasInputSelection = false;
		selectionStartLine = -1;
		selectionStartColumn = -1;
		selectionEndLine = -1;
		selectionEndColumn = -1;
	}

	private void selectAllInput() {
		if (!inputLines.isEmpty() && !getInputText().isEmpty()) {
			hasInputSelection = true;
			selectionStartLine = 0;
			selectionStartColumn = 0;
			selectionEndLine = inputLines.size() - 1;
			selectionEndColumn = inputLines.get(inputLines.size() - 1).length();
			cursorLine = selectionEndLine;
			cursorColumn = selectionEndColumn;
			closeSuggestions();
		}
	}

	private void selectWordAtCaret() {
		String line = getCurrentInputLine();
		if (line.isEmpty()) {
			return;
		}
		int col = Math.min(cursorColumn, line.length());
		int start = col;
		int end = col;
		boolean space = col < line.length() ? Character.isWhitespace(line.charAt(col))
				: Character.isWhitespace(line.charAt(col - 1));
		while (start > 0 && Character.isWhitespace(line.charAt(start - 1)) == space) {
			start--;
		}
		while (end < line.length() && Character.isWhitespace(line.charAt(end)) == space) {
			end++;
		}
		selectRange(cursorLine, start, end);
	}

	private void selectLineAtCaret() {
		selectRange(cursorLine, 0, getCurrentInputLine().length());
	}

	private void selectRange(int line, int start, int end) {
		if (start == end) {
			return;
		}
		hasInputSelection = true;
		selectionStartLine = line;
		selectionStartColumn = start;
		selectionEndLine = line;
		selectionEndColumn = end;
		cursorLine = line;
		cursorColumn = end;
		closeSuggestions();
		resetCursorBlink();
	}

	private void deleteSelection() {
		if (!hasInputSelection)
			return;

		boolean forward = selectionStartLine < selectionEndLine
				|| (selectionStartLine == selectionEndLine && selectionStartColumn <= selectionEndColumn);
		int startLine = forward ? selectionStartLine : selectionEndLine;
		int endLine = forward ? selectionEndLine : selectionStartLine;
		int startCol = forward ? selectionStartColumn : selectionEndColumn;
		int endCol = forward ? selectionEndColumn : selectionStartColumn;

		String first = inputLines.get(startLine);
		String last = inputLines.get(endLine);
		String merged = first.substring(0, Math.min(startCol, first.length()))
				+ last.substring(Math.min(endCol, last.length()));
		for (int i = endLine; i > startLine; i--) {
			inputLines.remove(i);
		}
		inputLines.set(startLine, merged);

		cursorLine = startLine;
		cursorColumn = Math.min(startCol, merged.length());
		clearInputSelection();
	}

	// Clipboard methods
	private void copySelectedText() {
		if (hasInputSelection) {
			copyToClipboard(getSelectedInputText());
		}
	}

	private void cutText() {
		if (hasInputSelection) {
			copySelectedText();
			deleteSelection();
			resetCursorBlink();
		}
	}

	private void pasteText() {
		try {
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			if (pasteImage(clipboard)) {
				return;
			}
			String text = (String) clipboard.getData(DataFlavor.stringFlavor);
			if (text != null) {
				leaveHistory();
				if (hasInputSelection) {
					deleteSelection();
				}
				insertText(text);
			}
		} catch (Exception e) {
			// Handle clipboard errors silently
		}
	}

	/**
	 * Attaches the clipboard's image, or its image files, when it holds no text.
	 * Returns false if there was nothing to attach.
	 */
	private boolean pasteImage(Clipboard clipboard) throws Exception {
		if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
			return false;
		}
		if (clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor)) {
			List<File> files = new ArrayList<>();
			for (Object item : (List<?>) clipboard.getData(DataFlavor.javaFileListFlavor)) {
				if (item instanceof File file) {
					files.add(file);
				}
			}
			return attachFiles(files) > 0;
		}
		if (clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
			if (attachments.size() >= MAX_ATTACHMENTS) {
				showToast("Up to " + MAX_ATTACHMENTS + " attachments per message");
				return true;
			}
			java.awt.Image image = (java.awt.Image) clipboard.getData(DataFlavor.imageFlavor);
			BufferedImage copy = new BufferedImage(Math.max(1, image.getWidth(null)), Math.max(1, image.getHeight(null)),
					BufferedImage.TYPE_INT_RGB);
			Graphics2D g = copy.createGraphics();
			g.drawImage(image, 0, 0, null);
			g.dispose();
			attachImage(copy);
			return true;
		}
		return false;
	}

	private void insertText(String text) {
		leaveHistory();
		StringBuilder clean = new StringBuilder(text.length());
		for (char c : text.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ").toCharArray()) {
			if (c == '\n' || !Character.isISOControl(c)) {
				clean.append(c);
			}
		}
		String[] lines = clean.toString().split("\n", -1);
		String currentLine = getCurrentInputLine();
		int col = Math.min(cursorColumn, currentLine.length());
		String beforeCursor = currentLine.substring(0, col);
		String afterCursor = currentLine.substring(col);
		if (lines.length == 1) {
			inputLines.set(cursorLine, beforeCursor + lines[0] + afterCursor);
			cursorColumn = col + lines[0].length();
		} else {
			inputLines.set(cursorLine, beforeCursor + lines[0]);
			for (int i = 1; i < lines.length - 1; i++) {
				inputLines.add(cursorLine + i, lines[i]);
			}
			inputLines.add(cursorLine + lines.length - 1, lines[lines.length - 1] + afterCursor);
			cursorLine += lines.length - 1;
			cursorColumn = lines[lines.length - 1].length();
		}
		stickyCaretX = -1;
		resetCursorBlink();
	}

	private String getSelectedInputText() {
		if (!hasInputSelection)
			return "";

		boolean forward = selectionStartLine < selectionEndLine
				|| (selectionStartLine == selectionEndLine && selectionStartColumn <= selectionEndColumn);
		int startLine = forward ? selectionStartLine : selectionEndLine;
		int endLine = forward ? selectionEndLine : selectionStartLine;
		int startCol = forward ? selectionStartColumn : selectionEndColumn;
		int endCol = forward ? selectionEndColumn : selectionStartColumn;

		if (startLine == endLine) {
			String line = inputLines.get(startLine);
			return line.substring(Math.min(startCol, line.length()), Math.min(endCol, line.length()));
		}

		StringBuilder sb = new StringBuilder();
		for (int i = startLine; i <= endLine; i++) {
			String line = inputLines.get(i);
			if (i == startLine) {
				sb.append(line.substring(Math.min(startCol, line.length())));
			} else if (i == endLine) {
				sb.append(line.substring(0, Math.min(endCol, line.length())));
			} else {
				sb.append(line);
			}
			if (i < endLine) {
				sb.append("\n");
			}
		}
		return sb.toString();
	}

	// ------------------------------------------------------------------
	// Undo
	// ------------------------------------------------------------------

	private InputSnapshot snapshot() {
		return new InputSnapshot(getInputText(), cursorLine, cursorColumn);
	}

	/**
	 * Saves the input before an edit. Consecutive typing is grouped into one undo
	 * step until the user pauses.
	 */
	private void recordUndo(boolean typing) {
		long now = System.currentTimeMillis();
		if (typing && lastEditWasTyping && now - lastTypingAt < 1200 && !hasInputSelection) {
			lastTypingAt = now;
			return;
		}
		InputSnapshot current = snapshot();
		if (undoStack.isEmpty() || !undoStack.peek().equals(current)) {
			undoStack.push(current);
			while (undoStack.size() > 200) {
				undoStack.removeLast();
			}
		}
		redoStack.clear();
		lastEditWasTyping = typing;
		lastTypingAt = now;
	}

	private void undo() {
		InputSnapshot current = snapshot();
		while (!undoStack.isEmpty()) {
			InputSnapshot previous = undoStack.pop();
			if (!previous.text().equals(current.text())) {
				redoStack.push(current);
				restore(previous);
				return;
			}
		}
	}

	private void redo() {
		if (redoStack.isEmpty()) {
			return;
		}
		undoStack.push(snapshot());
		restore(redoStack.pop());
	}

	private void restore(InputSnapshot state) {
		replaceInput(state.text());
		cursorLine = Math.max(0, Math.min(inputLines.size() - 1, state.line()));
		cursorColumn = Math.max(0, Math.min(getCurrentInputLine().length(), state.column()));
		lastEditWasTyping = false;
		resetCursorBlink();
	}

	// ------------------------------------------------------------------
	// Message history
	// ------------------------------------------------------------------

	private void addToMessageHistory(String message) {
		if (message.trim().isEmpty()) {
			return;
		}
		if (!messageHistory.isEmpty() && messageHistory.get(messageHistory.size() - 1).equals(message)) {
			return;
		}
		messageHistory.add(message);
		if (messageHistory.size() > 100) {
			messageHistory.remove(0);
		}
	}

	private void navigateHistoryUp() {
		if (messageHistory.isEmpty()) {
			return;
		}
		if (historyIndex == -1) {
			currentInputBackup = getInputText();
		}
		if (historyIndex < messageHistory.size() - 1) {
			historyIndex++;
			replaceInput(messageHistory.get(messageHistory.size() - 1 - historyIndex));
		}
	}

	private void navigateHistoryDown() {
		if (historyIndex > 0) {
			historyIndex--;
			replaceInput(messageHistory.get(messageHistory.size() - 1 - historyIndex));
		} else if (historyIndex == 0) {
			historyIndex = -1;
			replaceInput(currentInputBackup);
		}
	}

	public void clearMessageHistory() {
		messageHistory.clear();
		historyIndex = -1;
		currentInputBackup = "";
	}

	public List<String> getMessageHistory() {
		return new ArrayList<>(messageHistory);
	}

	public void setMessageHistory(List<String> history) {
		this.messageHistory = new ArrayList<>(history);
		this.historyIndex = -1;
		this.currentInputBackup = "";
	}

	// Utility methods
	private String getCurrentInputLine() {
		if (cursorLine >= 0 && cursorLine < inputLines.size()) {
			return inputLines.get(cursorLine);
		}
		return "";
	}

	private void resetCursorBlink() {
		cursorBlink = true;
		cursorTimer = 0;
		caretScrollPending = true;
	}

	@Override
	public void onFocus() {
		resetCursorBlink();
	}

	@Override
	public void mousePressed(MouseEvent e) {
	}

	@Override
	public void mouseReleased(MouseEvent e) {
	}

	@Override
	public void mouseEntered(MouseEvent e) {
	}

	@Override
	public void mouseExited(MouseEvent e) {
	}

	@Override
	public Object getValue() {
		return getInputText();
	}

	@Override
	public void setValue(Object value) {
		if (value != null) {
			setInputText(value.toString());
		}
	}

	// Public API for AI integration
	public void setCallback(AIChatCallback callback) {
		this.callback = callback;
	}

	/** The width the user dragged the panel to. */
	public int getPanelWidth() {
		return panelWidth;
	}

	public boolean isPanelOpen() {
		return panelOpen;
	}

	/** The live picker for the tour, falling back to model choice before a profile exists. */
	public Rectangle tutorialPickerBounds(boolean profile) {
		return new Rectangle(profile && !claudeConfigButton.isEmpty() ? claudeConfigButton : modelButton);
	}

	public void togglePanel() {
		panelOpen = !panelOpen;
		if (!panelOpen && isFocused()) {
			Display.setFocused(null);
		}
	}

	public int occupiedWidth() {
		return Math.round(shownWidth);
	}

	/** Slide the full-width chat off the right edge so text stays wrapped the same throughout. */
	public void placePanel(float windowRight, float top, float dt) {
		shownWidth = NeuUI.slidePanelWidth(shownWidth, panelOpen ? width : 0, dt);
		bounds.position.set(windowRight - occupiedWidth() + 1, top);
		if (!snipping) {
			visible = shownWidth > 0;
		}
	}

	/** Restores a saved width; ignored mid-drag. */
	public void setPanelWidth(int value) {
		if (!resizing) {
			panelWidth = clampPanelWidth(value);
		}
	}

	private static int clampPanelWidth(int value) {
		return Math.max(MIN_WIDTH, Math.min(MAX_PANEL_WIDTH, value));
	}

	private boolean overResizeEdge(Point p) {
		return panelOpen && shownWidth == width && p.x >= 0 && p.x < RESIZE_GRAB && p.y >= 0 && p.y < height;
	}

	/**
	 * The left edge: a thin gray border, matching the project panel's right edge,
	 * that lights up in the accent while it can be, or is being, dragged.
	 */
	private void drawResizeEdge(Graphics2D g) {
		g.setColor(NeuUI.mix(EDGE_COLOR, NeuUI.accent(), resizeGlow));
		g.fill(new java.awt.geom.Rectangle2D.Float(0, 0, 1 + resizeGlow, height));
	}

	/** Same gray as the project panel's right edge. */
	private static final Color EDGE_COLOR = new Color(0x1C1C20);

	public void resize(int newWidth, int newHeight) {
		int nextWidth = Math.max(MIN_WIDTH, newWidth);
		if (shownWidth == width) {
			shownWidth = nextWidth;
		}
		this.width = nextWidth;
		this.height = Math.max(MIN_HEIGHT, newHeight);
		bounds.size.x = this.width;
		bounds.size.y = this.height;
	}

	public boolean isDestroyed() {
		return destroyed;
	}

	public void destroy() {
		destroyed = true;
		callback = null;
	}

	public JSONArray exportMessages() {
		return conversation.exportMessages();
	}

	public String exportMessagesAsPlainText() {
		StringBuilder sb = new StringBuilder();
		for (ChatMessage message : messages) {
			if (message.type == MessageType.CONFIRM || message.type == MessageType.COUNTDOWN) {
				continue; // skip confirm prompts
			}
			if (message.type == MessageType.ASK) {
				// The user's answer is already a separate USER message.
				sb.append("AI: ").append(message.getDisplayContent()).append("\n");
				continue;
			}
			switch (message.getRole()) {
			case USER:
				sb.append("You: ").append(message.getDisplayContent()).append("\n");
				break;
			case ASSISTANT:
				sb.append("AI: ").append(message.getDisplayContent()).append("\n");
				break;
			case SYSTEM:
				sb.append("System: ").append(message.getDisplayContent()).append("\n");
				break;
			}
		}
		return sb.toString();
	}

	private static ChatMessage readMessage(JSONObject json, int index) {
		ChatMessage.MessageRole role;
		try {
			role = ChatMessage.MessageRole.valueOf(json.optString("role", "USER").toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			role = ChatMessage.MessageRole.USER;
		}
		ChatMessage.MessageState state;
		try {
			state = ChatMessage.MessageState.valueOf(json.optString("state", "COMPLETE").toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			state = ChatMessage.MessageState.COMPLETE;
		}
		String id = json.optString("id", "msg_" + System.currentTimeMillis() + "_" + index);
		ChatMessage message = new ChatMessage(id, role, json.optString("content"), state);
		message.timestamp = json.optLong("timestamp", message.timestamp);
		message.exportable = json.optBoolean("exportable", true);
		message.setImages(readFiles(json.optJSONArray("images")));
		return message;
	}

	public void importMessages(JSONArray messagesArray) {
		if (!conversation.isRunning()) conversation.checklist = new AgentChecklist();
		messages.clear();
		for (int i = 0; i < messagesArray.length(); i++) {
			messages.add(readMessage(messagesArray.getJSONObject(i), i));
		}
		view.scrollPos = view.scrollTarget = 0;
		followNewContent(true);
	}

	public String exportMessagesAsString() {
		return exportMessages().toString(4);
	}

	public void importMessagesFromString(String jsonString) {
		try {
			JSONArray messagesArray = new JSONArray(jsonString);
			importMessages(messagesArray);
		} catch (Exception e) {
			System.err.println("Error parsing JSON: " + e.getMessage());
		}
	}
}
