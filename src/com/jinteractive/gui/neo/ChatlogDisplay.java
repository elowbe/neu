package com.jinteractive.gui.neo;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FileDialog;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Frame;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.FileDropTarget;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.gui.callbacks.ChatlogCallback;
import com.jinteractive.gui.neo.chat.ChatAttachment;
import com.jinteractive.gui.neo.chat.ChatAudioPlayer;
import com.jinteractive.gui.neo.chat.ChatBadge;
import com.jinteractive.gui.neo.chat.ChatComposer;
import com.jinteractive.gui.neo.chat.ChatIcons;
import com.jinteractive.gui.neo.chat.ChatMarkdown;
import com.jinteractive.gui.neo.chat.ChatMedia;
import com.jinteractive.gui.neo.chat.ChatMessageContent;
import com.jinteractive.gui.neo.chat.ChatSession;
import com.jinteractive.gui.neo.chat.ChatSubmission;
import com.jinteractive.gui.neo.chat.ChatTextLayout;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.Video;

/**
 * Modern multi-session chat interface.
 *
 * The display owns its conversations: every tab is a {@link ChatSession} with its own
 * chatlog, draft and scroll position, optionally persisted to a JSON file. Messages render
 * as Markdown (code blocks with syntax highlighting and copy buttons, tables, task lists,
 * quotes, links) with selectable text, inline images/GIFs with a lightbox, embedded
 * video/audio players, collapsible reasoning and tool output, and per-message actions.
 * The composer supports multi-line editing, undo, pasted images and files, a file picker,
 * and OS drag-and-drop attachments.
 *
 * Graph integration: {@link #setSubmissionListener} receives each {@link ChatSubmission};
 * the listener reports progress with {@link #beginSubmission} and
 * {@link #completeSubmission}. While a submission runs, {@link #setValue} updates the
 * session it came from, and in-place edits of that chatlog (streaming) are picked up
 * automatically.
 */
public class ChatlogDisplay extends Display implements KeyListener, MouseListener, ValuableDisplay, FileDropTarget {
	private static final long serialVersionUID = 1L;

	public static class ChatTheme {
		public Color panelBackground = NeoTheme.BACKGROUND;
		public Color panelBorder = NeoTheme.BORDER;
		public Color panelBorderFocused = NeoTheme.ACCENT;
		public Color headerText = NeoTheme.ACCENT;
		public Color headerSubtext = NeoTheme.MUTED;
		public Color emptyText = NeoTheme.DIM;

		public Color userBubble = new Color(0x1C1C1C);
		public Color userText = NeoTheme.TEXT;
		public Color assistantBubble = NeoTheme.PANEL_HOVER;
		public Color assistantText = NeoTheme.TEXT;
		public Color systemBubble = NeoTheme.PANEL;
		public Color systemText = NeoTheme.MUTED;
		public Color bubbleBorder = NeoTheme.BORDER;
		public Color selectedOverlay = new Color(0x26FF3277, true);
		public Color roleLabel = NeoTheme.TEXT;

		public Color composerBackground = new Color(0x0E0E0E);
		public Color composerBorder = new Color(0x2C2C2C);
		public Color composerPlaceholder = NeoTheme.DIM;
		public Color composerText = NeoTheme.TEXT;
		public Color cursor = NeoTheme.ACCENT;
		public Color composerSelection = NeoTheme.SELECTION;

		public Color sendButton = NeoTheme.ACCENT;
		public Color sendButtonHover = NeoTheme.ACCENT_HOVER;
		public Color sendButtonDisabled = new Color(0x262626);
		public Color sendIcon = NeoTheme.TEXT;

		public Color accent = NeoTheme.ACCENT;
		public Color link = NeoTheme.ACCENT_HOVER;
		public Color muted = NeoTheme.MUTED;
		public Color dim = NeoTheme.DIM;
		public Color textSelection = NeoTheme.SELECTION;
		public Color divider = new Color(0x1A1A1A);
		public Color tabActive = new Color(0x1A1A1A);
		public Color tabHover = new Color(0x111111);
		public Color tabText = NeoTheme.MUTED;
		public Color tabActiveText = NeoTheme.TEXT;
		public Color buttonHover = new Color(0x1E1E1E);
		public Color icon = new Color(0x8C8C8C);
		public Color iconHover = NeoTheme.TEXT;
		public Color codeBackground = new Color(0x0B0B0B);
		public Color codeHeader = new Color(0x151515);
		public Color codeBorder = new Color(0x262626);
		public Color inlineCodeBackground = new Color(0x1E1E1E);
		public Color quoteBar = new Color(0x3A3A3A);
		public Color tableHeader = new Color(0x131313);
		public Color avatarBackground = NeoTheme.ACCENT;
		public Color avatarIcon = NeoTheme.TEXT;
		public Color scrollbar = new Color(0x3A3A3A);
		public Color scrollbarHover = new Color(0x5C5C5C);
		public Color overlay = new Color(0xE6000000, true);
		public Color dropOverlay = new Color(0xD9000000, true);
		public Color toastBackground = new Color(0x202020);
		public Color toastText = NeoTheme.TEXT;
		public Color error = new Color(0xFF6B6B);
		public Color mediaBackground = new Color(0x111111);
		public Color chipBackground = new Color(0x151515);
		public Color chipBorder = new Color(0x2A2A2A);
	}

	@FunctionalInterface
	public interface MessageSubmitCallback {
		void onMessageSubmitted(String message, JSONArray currentChatlog);
	}

	/** Receives every message the user sends (including edits and regenerations). */
	@FunctionalInterface
	public interface SubmissionListener {
		void onSubmit(ChatSubmission submission);
	}

	// ------------------------------------------------------------------ constants

	private static final int MAX_COLUMN_WIDTH = 780;
	private static final int MAX_CLOSED_SESSIONS = 20;
	private static final long CHANGE_NOTIFY_INTERVAL_MS = 150L;
	private static final long PERSIST_DELAY_MS = 900L;
	private static final Cursor HAND_CURSOR = new Cursor(Cursor.HAND_CURSOR);
	private static final Cursor TEXT_CURSOR = new Cursor(Cursor.TEXT_CURSOR);
	private static final Cursor DEFAULT_CURSOR = Cursor.getDefaultCursor();
	private static final String[] SIGNATURE_KEYS = { "role", "content", "reasoning", "reasoning_content", "thinking",
			"tool_calls", "attachments", "images", "name", "function_call" };

	private static final int ACTION_COPY = 1;
	private static final int ACTION_EDIT = 2;
	private static final int ACTION_RETRY = 3;
	private static final int ACTION_DELETE = 4;

	private static final int HIT_NONE = 0;
	private static final int HIT_TEXT = 1;
	private static final int HIT_LINK = 2;
	private static final int HIT_ACTION = 3;
	private static final int HIT_COPY_CODE = 4;
	private static final int HIT_TOGGLE = 5;
	private static final int HIT_MEDIA = 6;
	private static final int HIT_PLAYER = 7;
	private static final int HIT_BODY_IMAGE = 8;

	private static final int PRESS_NONE = 0;
	private static final int PRESS_LINK = 1;
	private static final int PRESS_MEDIA = 2;
	private static final int PRESS_BODY_IMAGE = 3;
	private static final int PRESS_TAB = 4;
	private static final int PRESS_DRAFT_ATTACHMENT = 5;

	// ------------------------------------------------------------------ state

	private final Object lock = new Object();

	private final String label;
	private int fixedWidth;
	private int fixedHeight;
	private int minWidth;
	private int maxWidth;
	private Font baseFont;
	private Font smallFont;
	private Font smallBoldFont;
	private Font tabFont;
	private Font titleFont;
	private Font emptyTitleFont;
	private Font monoFont;
	private float unit = 1f;
	private ChatTheme theme = new ChatTheme();
	private ChatTextLayout.Style assistantStyle;
	private ChatTextLayout.Style userStyle;
	private ChatTextLayout.Style mutedStyle;

	private boolean appendSubmittedMessage = true;
	private boolean fadeInEnabled = true;
	private boolean markdownEnabled = true;
	private boolean attachmentsEnabled = true;
	private boolean showTabs = true;
	private boolean autoRefreshEnabled = true;
	private long refreshInterval = 0L;
	private long lastRefresh;
	private String placeholder;

	private final List<SessionState> sessions = new ArrayList<>();
	private SessionState active;
	private SessionState routing;
	private final Deque<ChatSession> closedSessions = new ArrayDeque<>();
	private volatile JSONArray publishedChatlog = new JSONArray();

	private List<MessageView> views = new ArrayList<>();
	private boolean initialSync = true;
	private boolean snapScroll = true;
	private float scrollY;
	private float targetScrollY;
	private float contentHeight;
	private int viewportY;
	private int viewportH;
	private int columnX;
	private int columnW;
	private float typingIndicatorTop = -1;
	private int tabBarHeight;

	private final ChatComposer composer = new ChatComposer();
	private boolean composerFocused = true;
	private boolean composerDragging;
	private int composerX;
	private int composerY;
	private int composerW;
	private int composerH;
	private int composerTextX;
	private int composerTextY;
	private int composerTextW;
	private int composerLineHeight;
	private int composerVisibleLines = 1;
	private int composerScrollLine;
	private FontMetrics composerMetrics;
	private FontMetrics smallMetrics;
	private Rect attachButton;
	private Rect sendButton;
	private Rect editCancelButton;
	private final List<Rect> draftChips = new ArrayList<>();
	private final Map<String, ChatAttachment> tokenAttachments = new java.util.HashMap<>();
	private int previewTop;
	private int previewHeight;
	private float previewScroll;
	private float previewContentWidth;
	private int editingIndex = -1;
	private float cursorBlink;
	private boolean cursorVisible = true;
	private int typedBurstStart = -1;
	private int typedBurstCount;
	private long lastTypedNanos;

	private final List<Rect> tabRects = new ArrayList<>();
	private Rect newTabButton;
	private Rect menuButton;
	private float tabScroll;
	private float tabContentWidth;
	private float tabAreaX;
	private float tabAreaW;
	private SessionState renaming;
	private final ChatComposer renameField = new ChatComposer();
	private SessionState draggingTab;
	private float tabDragOffset;

	private float mouseX = -1;
	private float mouseY = -1;
	private boolean selecting;
	private SelPos selectionAnchor;
	private SelPos selectionFocus;
	private final TreeSet<Integer> selectedMessages = new TreeSet<>();
	private int messageSelectionAnchor = -1;
	private boolean draggingScrollbar;
	private float scrollbarGrab;
	private float scrollbarAlpha;
	private long lastScrollActivity;
	private String hoverLink;
	private MessageView hoverView;
	private int pressKind = PRESS_NONE;
	private Object pressTarget;
	private float pressX;
	private float pressY;
	private long lastClickTime;
	private float lastClickX;
	private float lastClickY;
	private int clickCount;
	private MediaView pressedPlayer;
	private boolean dropHover;
	private long dropHoverTime;
	private String toast;
	private long toastTime;
	private String copiedCode;
	private long copiedCodeTime;
	private MessageView copiedMessage;
	private long copiedMessageTime;
	private boolean popupShown;

	private List<ChatAttachment> lightboxItems = Collections.emptyList();
	private int lightboxIndex = -1;
	private Rect lightboxClose;
	private Rect lightboxOpen;
	private Rect lightboxPrev;
	private Rect lightboxNext;

	private float time;

	public ChatlogCallback callback;
	public MessageSubmitCallback submitCallback;
	private SubmissionListener submissionListener;

	private File persistenceFile;
	private boolean persistDirty;
	private long persistDirtyTime;
	private final ExecutorService persistExecutor;
	private boolean destroyed;

	// ------------------------------------------------------------------ model classes

	private static final class Rect {
		float x;
		float y;
		float w;
		float h;
		Object data;

		Rect(float x, float y, float w, float h) {
			this.x = x;
			this.y = y;
			this.w = w;
			this.h = h;
		}

		Rect(float x, float y, float w, float h, Object data) {
			this(x, y, w, h);
			this.data = data;
		}

		boolean contains(float px, float py) {
			return px >= x && px <= x + w && py >= y && py <= y + h;
		}
	}

	private static final class SelPos implements Comparable<SelPos> {
		final int view;
		final int offset;

		SelPos(int view, int offset) {
			this.view = view;
			this.offset = offset;
		}

		@Override
		public int compareTo(SelPos other) {
			return view != other.view ? Integer.compare(view, other.view) : Integer.compare(offset, other.offset);
		}
	}

	private static final class SessionState {
		final ChatSession session;
		final List<ChatAttachment> draftAttachments = new ArrayList<>();
		ChatSubmission echoSubmission;
		/** Assistant message created by the last plain-string setValue, updated by later strings. */
		JSONObject stringReply;
		ChatSubmission pending;
		boolean awaiting;
		boolean unread;
		float scrollY;
		boolean pinned = true;
		JSONArray notifiedSnapshot = new JSONArray();
		int notifiedLength;
		boolean changePending;
		long lastNotify;
		JSONArray observedLog;
		int observedLength = -1;
		Object observedLastContent;

		SessionState(ChatSession session) {
			this.session = session;
		}
	}

	private static final class Hit {
		int kind = HIT_NONE;
		MessageView view;
		int viewIndex = -1;
		MediaView media;
		String link;
		ChatTextLayout.CodeRegion code;
		ChatTextLayout.ImageRegion image;
		int action;
		int offset = -1;
	}

	private final class MediaView {
		final ChatAttachment attachment;
		float x;
		float y;
		float w;
		float h;
		boolean tile;
		volatile NeoVideoPlayer player;
		volatile ChatAudioPlayer audio;
		volatile boolean playerLoading;
		volatile String playerError;
		volatile boolean disposed;

		MediaView(ChatAttachment attachment) {
			this.attachment = attachment;
		}

		boolean contains(float px, float contentY) {
			return px >= x && px <= x + w && contentY >= y && contentY <= y + h;
		}

		boolean wantsPlayer() {
			return attachment.isVideo() || attachment.isAudio();
		}

		boolean hasPlayer() {
			return player != null || audio != null;
		}

		void dispose() {
			disposed = true;
			ChatAudioPlayer currentAudio = audio;
			audio = null;
			if (currentAudio != null) {
				currentAudio.dispose();
			}
			NeoVideoPlayer current = player;
			player = null;
			if (current != null) {
				try {
					current.destroy();
				} catch (Exception ignored) {
				}
			}
		}
	}

	private final class MessageView {
		JSONObject source;
		final Object[] signature = new Object[SIGNATURE_KEYS.length];
		boolean echo;
		int index;
		ChatMessageContent content;
		float enter = 1f;
		float revealed = -1f;

		ChatTextLayout body;
		String bodyText;
		int bodyWidth = -1;
		ChatTextLayout.Style bodyStyle;
		int bodyImageSignature;
		ChatTextLayout reasoningLayout;
		String reasoningText;
		int reasoningWidth = -1;
		boolean reasoningExpanded;
		boolean reasoningToggled;
		boolean expanded;

		List<MediaView> media = new ArrayList<>();
		final List<Rect> actions = new ArrayList<>();
		Rect toggle;
		float top;
		float height;
		float bodyX;
		float bodyY;
		float bubbleX;
		float bubbleY;
		float bubbleW;
		float bubbleH;
		float headerY = -1;
		float toolY;
		float reasoningY = -1;
		float cardX;
		float cardY;
		float cardW;
		float cardH;
		boolean hidden;
		boolean showHeader;

		MessageView(JSONObject source, int index, boolean echo) {
			this.source = source;
			this.index = index;
			this.echo = echo;
			captureSignature();
			refreshContent();
		}

		void captureSignature() {
			for (int i = 0; i < SIGNATURE_KEYS.length; i++) {
				signature[i] = source == null ? null : source.opt(SIGNATURE_KEYS[i]);
			}
		}

		boolean signatureChanged() {
			for (int i = 0; i < SIGNATURE_KEYS.length; i++) {
				Object current = source == null ? null : source.opt(SIGNATURE_KEYS[i]);
				if (current != signature[i]) {
					return true;
				}
			}
			return false;
		}

		void refreshContent() {
			ChatMessageContent previous = content;
			content = ChatMessageContent.parse(source);
			List<MediaView> next = new ArrayList<>();
			for (ChatAttachment attachment : content.media) {
				MediaView existing = null;
				for (MediaView old : media) {
					if (old.attachment.equals(attachment) && !next.contains(old)) {
						existing = old;
						break;
					}
				}
				next.add(existing != null ? existing : new MediaView(attachment));
			}
			for (MediaView old : media) {
				if (!next.contains(old)) {
					old.dispose();
				}
			}
			media = next;
			if (previous != null && revealed >= 0 && content.text.length() < revealed) {
				revealed = content.text.length();
			}
			if (!isCollapsibleCard() || previous == null) {
				expanded = expanded || !isCollapsibleCard() || defaultExpanded();
			}
		}

		boolean defaultExpanded() {
			return "system".equals(content.role) || "developer".equals(content.role) ? content.text.length() < 280 : false;
		}

		boolean isUser() {
			return "user".equals(content.role);
		}

		boolean isAssistantLike() {
			return !isUser() && !isCollapsibleCard();
		}

		boolean isCollapsibleCard() {
			String role = content.role;
			return "system".equals(role) || "developer".equals(role) || "tool".equals(role) || "function".equals(role)
					|| "ipython".equals(role);
		}

		boolean isToolCard() {
			return "tool".equals(content.role) || "function".equals(content.role) || "ipython".equals(content.role);
		}

		String visibleText() {
			String text = content.text;
			if (revealed < 0 || revealed >= text.length()) {
				return text;
			}
			int cut = Math.max(0, (int) revealed);
			if (cut > 0 && cut < text.length() && Character.isLowSurrogate(text.charAt(cut))) {
				cut--;
			}
			return text.substring(0, cut);
		}

		boolean isEmptyAssistant() {
			return isAssistantLike() && content.text.isBlank() && content.reasoning.isBlank() && content.media.isEmpty()
					&& content.toolCalls.isEmpty();
		}

		void dispose() {
			for (MediaView mv : media) {
				mv.dispose();
			}
		}

		void ensureBody(Graphics2D g, ChatTextLayout.Style style, boolean markdown, String text, int width) {
			ensureBody(g, style, markdown, text, width, Collections.emptyMap());
		}

		void ensureBody(Graphics2D g, ChatTextLayout.Style style, boolean markdown, String text, int width,
				Map<String, String> badges) {
			int imageSignature = body != null ? imageSignature(body) : 0;
			String key = badges.isEmpty() ? text : text + "\u0000" + badges;
			if (body != null && width == bodyWidth && style == bodyStyle && key.equals(bodyText)
					&& imageSignature == bodyImageSignature) {
				return;
			}
			List<ChatMarkdown.Block> blocks = markdown ? ChatMarkdown.parse(text) : ChatMarkdown.parsePlain(text, badges);
			body = ChatTextLayout.layout(blocks, width, style, g::getFontMetrics, ChatlogDisplay::imageSize);
			bodyText = key;
			bodyWidth = width;
			bodyStyle = style;
			bodyImageSignature = imageSignature(body);
		}

		void ensureReasoning(Graphics2D g, int width) {
			String text = content.reasoning;
			if (reasoningLayout != null && width == reasoningWidth && text.equals(reasoningText)) {
				return;
			}
			reasoningLayout = ChatTextLayout.layout(ChatMarkdown.parse(text), width, mutedStyle, g::getFontMetrics,
					ChatlogDisplay::imageSize);
			reasoningText = text;
			reasoningWidth = width;
		}
	}

	private static int imageSignature(ChatTextLayout layout) {
		int signature = 0;
		for (ChatTextLayout.ImageRegion region : layout.images) {
			ChatMedia.ImageEntry entry = ChatMedia.peek(region.url);
			signature = signature * 31 + (entry == null ? 0 : entry.isReady() ? 2 : entry.loading ? 1 : 3);
		}
		return signature;
	}

	private static Dimension imageSize(String url) {
		ChatMedia.ImageEntry entry = ChatMedia.image(url);
		if (entry != null && entry.isReady()) {
			return new Dimension(entry.naturalWidth, entry.naturalHeight);
		}
		return null;
	}

	// ------------------------------------------------------------------ construction

	public ChatlogDisplay(GraphicsPanel graphicsPanel, String label, int minWidth, int maxWidth, Font baseFont) {
		super(graphicsPanel, graphicsPanel.getCamera(1), new Box(0, 0, 1, 1));
		this.label = label;
		this.minWidth = Math.max(280, minWidth);
		this.maxWidth = Math.max(this.minWidth, maxWidth);
		this.fixedWidth = this.maxWidth;
		this.fixedHeight = 560;
		this.focusable = true;
		this.persistExecutor = Executors.newSingleThreadExecutor(runnable -> {
			Thread thread = new Thread(runnable, "ChatlogPersistence");
			thread.setDaemon(true);
			return thread;
		});
		applyFont(baseFont != null ? baseFont : Fonts.FONT_SMALL);
		SessionState first = new SessionState(new ChatSession());
		sessions.add(first);
		active = first;
		publishedChatlog = first.session.getChatlog();

		composer.setTokenMeasurer(path -> ChatBadge.width(composerMetrics, path));

		graphicsPanel.addKeyListener(this);
		graphicsPanel.addMouseListener(this);
		graphicsPanel.setFocusTraversalKeysEnabled(false);
	}

	@Override
	public void destroy() {
		synchronized (lock) {
			if (destroyed) {
				return;
			}
			destroyed = true;
			flushPersistence(true);
			for (MessageView view : views) {
				view.dispose();
			}
			views = new ArrayList<>();
		}
		persistExecutor.shutdown();
		if (graphicsPanel != null) {
			graphicsPanel.removeKeyListener(this);
			graphicsPanel.removeMouseListener(this);
		}
		submitCallback = null;
		submissionListener = null;
		callback = null;
		super.destroy();
	}

	@Override
	public boolean isDestroyed() {
		return destroyed || super.isDestroyed();
	}

	// ------------------------------------------------------------------ configuration

	public void setTheme(ChatTheme theme) {
		if (theme == null) {
			return;
		}
		synchronized (lock) {
			this.theme = theme;
			rebuildStyles();
		}
	}

	public ChatTheme getTheme() {
		return theme;
	}

	public void setDefaultFont(Font font) {
		if (font == null) {
			return;
		}
		synchronized (lock) {
			applyFont(font);
		}
	}

	private void applyFont(Font font) {
		this.baseFont = font;
		float size = font.getSize2D();
		this.unit = Math.max(0.75f, size / 14f);
		this.smallFont = font.deriveFont(Font.PLAIN, size * 0.86f);
		this.smallBoldFont = font.deriveFont(Font.BOLD, size * 0.86f);
		this.tabFont = font.deriveFont(Font.PLAIN, size * 0.88f);
		this.titleFont = font.deriveFont(Font.BOLD, size * 0.98f);
		this.emptyTitleFont = font.deriveFont(Font.BOLD, size * 1.55f);
		this.monoFont = isMonospaced(font) ? font : new Font(Font.MONOSPACED, Font.PLAIN, Math.round(size));
		rebuildStyles();
	}

	private static boolean isMonospaced(Font font) {
		FontMetrics fm = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics().getFontMetrics(font);
		return fm.charWidth('i') == fm.charWidth('W') && fm.charWidth('.') == fm.charWidth('m');
	}

	private void rebuildStyles() {
		assistantStyle = createStyle(baseFont, theme.assistantText);
		userStyle = createStyle(baseFont, theme.userText);
		mutedStyle = createStyle(baseFont.deriveFont(baseFont.getSize2D() * 0.94f), theme.muted);
		for (MessageView view : views) {
			view.body = null;
			view.reasoningLayout = null;
		}
	}

	private ChatTextLayout.Style createStyle(Font font, Color text) {
		ChatTextLayout.Style style = new ChatTextLayout.Style();
		style.font = font;
		style.mono = monoFont.deriveFont(font.getSize2D());
		style.text = text;
		style.muted = theme.muted;
		style.link = theme.link;
		style.inlineCodeBackground = theme.inlineCodeBackground;
		style.inlineCodeText = text;
		style.codeBackground = theme.codeBackground;
		style.codeHeader = theme.codeHeader;
		style.codeBorder = theme.codeBorder;
		style.codeLabel = theme.muted;
		style.quoteBar = theme.quoteBar;
		style.rule = theme.codeBorder;
		style.tableBorder = theme.codeBorder;
		style.tableHeader = theme.tableHeader;
		style.checkboxChecked = theme.accent;
		style.checkbox = theme.dim;
		style.maxImageHeight = Math.round(320 * unit);
		style.badgeBackground = withAlpha(theme.accent, 38);
		style.badgeBorder = withAlpha(theme.accent, 110);
		style.badgeText = text;
		style.badgeIcon = theme.accent;
		return style;
	}

	public void setFixedSize(int width, int height) {
		synchronized (lock) {
			this.fixedWidth = Math.max(280, width);
			this.fixedHeight = Math.max(300, height);
		}
	}

	public void setAppendSubmittedMessage(boolean appendSubmittedMessage) {
		this.appendSubmittedMessage = appendSubmittedMessage;
	}

	public boolean isAppendSubmittedMessage() {
		return appendSubmittedMessage;
	}

	/** Enables entrance animations and smooth reveal of streamed text. */
	public void setFadeInEnabled(boolean fadeInEnabled) {
		synchronized (lock) {
			this.fadeInEnabled = fadeInEnabled;
			if (!fadeInEnabled) {
				for (MessageView view : views) {
					view.enter = 1f;
					view.revealed = -1f;
				}
			}
		}
	}

	public boolean isFadeInEnabled() {
		return fadeInEnabled;
	}

	public void setMarkdownEnabled(boolean markdownEnabled) {
		synchronized (lock) {
			this.markdownEnabled = markdownEnabled;
			for (MessageView view : views) {
				view.body = null;
			}
		}
	}

	public boolean isMarkdownEnabled() {
		return markdownEnabled;
	}

	public void setAttachmentsEnabled(boolean attachmentsEnabled) {
		this.attachmentsEnabled = attachmentsEnabled;
	}

	public boolean isAttachmentsEnabled() {
		return attachmentsEnabled;
	}

	public void setShowTabs(boolean showTabs) {
		this.showTabs = showTabs;
	}

	public boolean isShowTabs() {
		return showTabs;
	}

	public void setPlaceholder(String placeholder) {
		this.placeholder = placeholder;
	}

	public void setSubmitCallback(MessageSubmitCallback submitCallback) {
		this.submitCallback = submitCallback;
	}

	public void setSubmissionListener(SubmissionListener listener) {
		this.submissionListener = listener;
	}

	/** When disabled, in-place edits to a chatlog are only shown after {@link #forceRefresh()}. */
	public void setAutoRefreshEnabled(boolean enabled) {
		this.autoRefreshEnabled = enabled;
	}

	public boolean isAutoRefreshEnabled() {
		return autoRefreshEnabled;
	}

	public void setRefreshInterval(long intervalMs) {
		this.refreshInterval = Math.max(0L, intervalMs);
	}

	public void toggleAutoRefresh() {
		setAutoRefreshEnabled(!autoRefreshEnabled);
	}

	public void forceRefresh() {
		synchronized (lock) {
			for (MessageView view : views) {
				view.refreshContent();
				view.body = null;
			}
			syncViews();
		}
	}

	// ------------------------------------------------------------------ persistence

	/**
	 * Persists all sessions to {@code file} (JSON). Existing history in the file replaces
	 * the current sessions; otherwise the current sessions are written to it.
	 */
	public void setPersistenceFile(File file) {
		synchronized (lock) {
			this.persistenceFile = file;
			if (file == null) {
				return;
			}
			if (file.isFile()) {
				try {
					String json = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
					if (!json.isBlank()) {
						loadSessionsJson(new JSONObject(json), false);
					}
				} catch (Exception e) {
					System.err.println("ChatlogDisplay: could not read chat history " + file + ": " + e.getMessage());
				}
			} else {
				markDirty();
			}
		}
	}

	public File getPersistenceFile() {
		return persistenceFile;
	}

	private void markDirty() {
		persistDirty = true;
		persistDirtyTime = System.currentTimeMillis();
	}

	private void flushPersistence(boolean force) {
		if (persistenceFile == null || !persistDirty) {
			return;
		}
		if (!force && System.currentTimeMillis() - persistDirtyTime < PERSIST_DELAY_MS) {
			return;
		}
		persistDirty = false;
		saveDraftToSession();
		final String json;
		try {
			json = getSessionsJson(true).toString();
		} catch (Exception e) {
			System.err.println("ChatlogDisplay: could not serialise chat history: " + e.getMessage());
			return;
		}
		final File target = persistenceFile;
		Runnable write = () -> {
			try {
				File parent = target.getAbsoluteFile().getParentFile();
				if (parent != null && !parent.isDirectory()) {
					parent.mkdirs();
				}
				File temp = new File(target.getAbsolutePath() + ".tmp");
				Files.write(temp.toPath(), json.getBytes(StandardCharsets.UTF_8));
				try {
					Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
							StandardCopyOption.ATOMIC_MOVE);
				} catch (IOException atomicFailed) {
					Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
				}
			} catch (Exception e) {
				System.err.println("ChatlogDisplay: could not save chat history " + target + ": " + e.getMessage());
			}
		};
		if (persistExecutor.isShutdown()) {
			write.run();
		} else {
			persistExecutor.submit(write);
		}
	}

	// ------------------------------------------------------------------ sessions API

	public List<ChatSession> getSessions() {
		synchronized (lock) {
			List<ChatSession> list = new ArrayList<>();
			for (SessionState state : sessions) {
				list.add(state.session);
			}
			return list;
		}
	}

	public ChatSession getActiveSession() {
		synchronized (lock) {
			return active.session;
		}
	}

	public String getActiveSessionId() {
		synchronized (lock) {
			return active.session.id;
		}
	}

	public boolean setActiveSession(String sessionId) {
		synchronized (lock) {
			SessionState state = findSession(sessionId);
			if (state == null) {
				return false;
			}
			activate(state);
			return true;
		}
	}

	/** Opens a new empty tab and makes it active; returns its id. */
	public String createSession(String title) {
		synchronized (lock) {
			SessionState state = newSession();
			if (title != null && !title.isBlank()) {
				state.session.setTitle(title, true);
			}
			return state.session.id;
		}
	}

	public boolean closeSession(String sessionId) {
		synchronized (lock) {
			SessionState state = findSession(sessionId);
			if (state == null) {
				return false;
			}
			closeSession(state);
			return true;
		}
	}

	/** Summary (and optionally chatlogs) of every session, for outputs and persistence. */
	public JSONObject getSessionsJson(boolean includeChatlogs) {
		synchronized (lock) {
			JSONObject root = new JSONObject();
			root.put("version", 1);
			root.put("activeSessionId", active.session.id);
			JSONArray list = new JSONArray();
			for (SessionState state : sessions) {
				JSONObject json = state.session.toJson(includeChatlogs);
				json.put("awaiting", state.awaiting);
				list.put(json);
			}
			root.put("sessions", list);
			return root;
		}
	}

	public JSONArray getSessionsSummary() {
		return getSessionsJson(false).getJSONArray("sessions");
	}

	/** Replaces all sessions with the ones in {@code json} ({@code {"sessions": [...]}}). */
	public void setSessionsJson(JSONObject json) {
		synchronized (lock) {
			loadSessionsJson(json, true);
		}
	}

	private void loadSessionsJson(JSONObject json, boolean persist) {
		JSONArray list = json.optJSONArray("sessions");
		if (list == null) {
			return;
		}
		List<SessionState> loaded = new ArrayList<>();
		for (int i = 0; i < list.length(); i++) {
			JSONObject item = list.optJSONObject(i);
			if (item != null) {
				loaded.add(new SessionState(ChatSession.fromJson(item)));
			}
		}
		if (loaded.isEmpty()) {
			loaded.add(new SessionState(new ChatSession()));
		}
		for (MessageView view : views) {
			view.dispose();
		}
		views = new ArrayList<>();
		sessions.clear();
		sessions.addAll(loaded);
		SessionState target = findSession(json.optString("activeSessionId", ""));
		active = null;
		activate(target != null ? target : sessions.get(sessions.size() - 1));
		if (persist) {
			markDirty();
		}
	}

	private SessionState findSession(String id) {
		if (id == null) {
			return null;
		}
		for (SessionState state : sessions) {
			if (state.session.id.equals(id)) {
				return state;
			}
		}
		return null;
	}

	private SessionState stateFor(String sessionId) {
		SessionState state = findSession(sessionId);
		if (state == null && routing != null && routing.session.id.equals(sessionId)) {
			state = routing;
		}
		return state;
	}

	private SessionState newSession() {
		SessionState state = new SessionState(new ChatSession());
		int index = sessions.indexOf(active);
		sessions.add(index < 0 ? sessions.size() : index + 1, state);
		activate(state);
		markDirty();
		return state;
	}

	private void closeSession(SessionState state) {
		int index = sessions.indexOf(state);
		if (index < 0) {
			return;
		}
		if (renaming == state) {
			renaming = null;
		}
		if (state.session.messageCount() > 0) {
			closedSessions.push(state.session);
			while (closedSessions.size() > MAX_CLOSED_SESSIONS) {
				closedSessions.removeLast();
			}
		}
		sessions.remove(index);
		if (sessions.isEmpty()) {
			SessionState fresh = new SessionState(new ChatSession());
			sessions.add(fresh);
			activate(fresh);
		} else if (state == active) {
			activate(sessions.get(Math.max(0, Math.min(index, sessions.size()) - (index >= sessions.size() ? 1 : 0))));
		}
		markDirty();
	}

	private void reopenClosedSession() {
		ChatSession session = closedSessions.poll();
		if (session == null) {
			showToast("No recently closed chats");
			return;
		}
		SessionState state = new SessionState(session);
		int index = sessions.indexOf(active);
		sessions.add(index + 1, state);
		activate(state);
		markDirty();
	}

	private void duplicateSession(SessionState state) {
		SessionState copy = new SessionState(state.session.duplicate());
		sessions.add(sessions.indexOf(state) + 1, copy);
		activate(copy);
		markDirty();
	}

	private void activate(SessionState state) {
		if (state == null) {
			return;
		}
		if (active == state && !views.isEmpty()) {
			return;
		}
		if (active != null) {
			saveDraftToSession();
			active.scrollY = scrollY;
			for (MessageView view : views) {
				view.dispose();
			}
		}
		views = new ArrayList<>();
		active = state;
		state.unread = false;
		composer.resetText(state.session.getDraftText());
		composerScrollLine = 0;
		editingIndex = -1;
		clearTextSelection();
		selectedMessages.clear();
		initialSync = true;
		snapScroll = true;
		scrollY = state.scrollY;
		targetScrollY = state.scrollY;
		syncViews();
		state.notifiedSnapshot = shallowCopy(state.session.getChatlog());
		state.notifiedLength = state.notifiedSnapshot.length();
		state.changePending = false;
		publishedChatlog = state.session.getChatlog();
		ensureActiveTabVisible();
		if (callback != null) {
			callback.onSessionChange(state.session.id, state.session.getChatlog());
		}
		markDirty();
	}

	private void saveDraftToSession() {
		if (active != null) {
			active.session.setDraftText(composer.getText());
		}
	}

	// ------------------------------------------------------------------ chatlog API

	public void setChatlog(JSONArray chatlog) {
		synchronized (lock) {
			replaceChatlog(active, chatlog != null ? chatlog : new JSONArray());
			clearTextSelection();
			active.pinned = true;
			snapScroll = true;
		}
	}

	public JSONArray getChatlog() {
		synchronized (lock) {
			return active.session.getChatlog();
		}
	}

	/** The session with {@code sessionId}, or null when it has been closed. */
	public ChatSession getSession(String sessionId) {
		synchronized (lock) {
			SessionState state = stateFor(sessionId);
			return state == null ? null : state.session;
		}
	}

	/**
	 * Edits a session's live chatlog under the display lock, then refreshes that session.
	 * Lets a host stream into any tab, not only the active one, without racing the
	 * renderer. Returns false when the session no longer exists.
	 */
	public boolean editSessionChatlog(String sessionId, java.util.function.Consumer<JSONArray> edit) {
		synchronized (lock) {
			SessionState state = stateFor(sessionId);
			if (state == null) {
				return false;
			}
			JSONArray log = state.session.getChatlog();
			edit.accept(log);
			replaceChatlog(state, log);
			return true;
		}
	}

	/** Schedules the history to be saved after a host changed session metadata. */
	public void sessionMetadataChanged() {
		synchronized (lock) {
			markDirty();
		}
	}

	public void addMessage(String role, String content) {
		JSONObject message = new JSONObject();
		message.put("role", role);
		message.put("content", content);
		addMessage(message);
	}

	/** Appends a message to the active session's chatlog. */
	public void addMessage(JSONObject message) {
		if (message == null) {
			return;
		}
		synchronized (lock) {
			active.session.getChatlog().put(message);
			active.pinned = true;
			active.session.touch();
			syncViews();
			markDirty();
		}
	}

	public void deleteMessage(int index) {
		synchronized (lock) {
			JSONArray log = active.session.getChatlog();
			if (index < 0 || index >= log.length()) {
				return;
			}
			JSONObject deleted = log.optJSONObject(index);
			JSONArray updated = new JSONArray();
			for (int i = 0; i < log.length(); i++) {
				if (i != index) {
					updated.put(log.opt(i));
				}
			}
			replaceChatlog(active, updated);
			clearTextSelection();
			selectedMessages.clear();
			if (callback != null && deleted != null) {
				callback.onMessageDelete(index, deleted, updated);
			}
		}
	}

	public void clearAllMessages() {
		synchronized (lock) {
			active.echoSubmission = null;
			replaceChatlog(active, new JSONArray());
			clearTextSelection();
			selectedMessages.clear();
			if (callback != null) {
				callback.onChatClear();
			}
		}
	}

	private void deleteSelectedMessages() {
		synchronized (lock) {
			if (selectedMessages.isEmpty()) {
				return;
			}
			JSONArray log = active.session.getChatlog();
			JSONArray updated = new JSONArray();
			for (int i = 0; i < log.length(); i++) {
				if (!selectedMessages.contains(i)) {
					updated.put(log.opt(i));
				}
			}
			selectedMessages.clear();
			replaceChatlog(active, updated);
			notifySelectionChanged();
		}
	}

	public JSONArray getSelectedMessages() {
		synchronized (lock) {
			JSONArray selected = new JSONArray();
			JSONArray log = active.session.getChatlog();
			for (int index : selectedMessages) {
				if (index >= 0 && index < log.length()) {
					selected.put(log.opt(index));
				}
			}
			return selected;
		}
	}

	public int[] getSelectedMessageIndices() {
		synchronized (lock) {
			return selectedMessages.stream().mapToInt(Integer::intValue).toArray();
		}
	}

	public void selectMessages(int[] indices) {
		synchronized (lock) {
			selectedMessages.clear();
			if (indices != null) {
				int count = active.session.messageCount();
				for (int index : indices) {
					if (index >= 0 && index < count) {
						selectedMessages.add(index);
					}
				}
			}
			notifySelectionChanged();
		}
	}

	public int getMessageCount() {
		synchronized (lock) {
			return active.session.messageCount();
		}
	}

	public boolean hasSelection() {
		synchronized (lock) {
			return !selectedMessages.isEmpty() || hasTextSelection();
		}
	}

	public JSONObject getMessage(int index) {
		synchronized (lock) {
			return active.session.getChatlog().optJSONObject(index);
		}
	}

	/** True while the active session waits for a response to a submitted message. */
	public boolean isAwaitingResponse() {
		synchronized (lock) {
			return active.awaiting;
		}
	}

	/** Lets graphs drive the typing indicator / stop button manually. */
	public void setAwaitingResponse(boolean awaiting) {
		synchronized (lock) {
			active.awaiting = awaiting;
		}
	}

	/** Attaches files to the composer of the active session. */
	public void addAttachments(List<File> files) {
		if (files == null || files.isEmpty()) {
			return;
		}
		synchronized (lock) {
			int added = 0;
			List<String> existing = composer.getTokens();
			for (File file : files) {
				if (file == null || !file.exists()) {
					continue;
				}
				String path = file.getAbsolutePath();
				if (existing.contains(path)) {
					continue;
				}
				composer.insertToken(path);
				existing.add(path);
				added++;
			}
			composerFocused = true;
			if (added > 0) {
				takeFocus();
			}
		}
	}

	/**
	 * Files referenced by badges in the composer plus any extra attachments (e.g. embedded
	 * images carried over when editing a message), in order and without duplicates.
	 */
	public List<ChatAttachment> getDraftAttachments() {
		synchronized (lock) {
			return draftItems();
		}
	}

	private List<ChatAttachment> draftItems() {
		List<ChatAttachment> items = new ArrayList<>();
		for (String path : composer.getTokens()) {
			ChatAttachment attachment = tokenAttachments.computeIfAbsent(path, ChatAttachment::fromSource);
			if (!items.contains(attachment)) {
				items.add(attachment);
			}
		}
		for (ChatAttachment extra : active.draftAttachments) {
			if (!items.contains(extra)) {
				items.add(extra);
			}
		}
		return items;
	}

	/**
	 * Replaces each file badge in {@code raw} with a numbered reference such as
	 * {@code <image1>} and fills {@code attachments} (in reference order, each carrying its
	 * tag). Extra attachments without a badge are tagged and appended.
	 */
	private String referenceText(String raw, List<ChatAttachment> attachments) {
		Map<String, ChatAttachment> byPath = new java.util.LinkedHashMap<>();
		Map<String, Integer> counters = new java.util.HashMap<>();
		StringBuilder out = new StringBuilder();
		int i = 0;
		while (i < raw.length()) {
			char c = raw.charAt(i);
			if (c == ChatComposer.TOKEN_START) {
				int close = raw.indexOf(ChatComposer.TOKEN_END, i + 1);
				if (close < 0) {
					i++;
					continue;
				}
				String path = raw.substring(i + 1, close);
				ChatAttachment tagged = byPath.computeIfAbsent(path, key -> {
					ChatAttachment base = tokenAttachments.computeIfAbsent(key, ChatAttachment::fromSource);
					return base.withRef(nextRef(base, counters));
				});
				out.append('<').append(tagged.ref).append('>');
				i = close + 1;
				continue;
			}
			if (c != ChatComposer.TOKEN_END) {
				out.append(c);
			}
			i++;
		}
		attachments.addAll(byPath.values());
		for (ChatAttachment extra : active.draftAttachments) {
			if (!attachments.contains(extra)) {
				attachments.add(extra.ref != null ? extra : extra.withRef(nextRef(extra, counters)));
			}
		}
		return out.toString();
	}

	private static String nextRef(ChatAttachment attachment, Map<String, Integer> counters) {
		String prefix = attachment.refPrefix();
		return prefix + counters.merge(prefix, 1, Integer::sum);
	}

	/** Tags attachments that have no reference yet, numbering after any existing tags. */
	private static List<ChatAttachment> withRefs(List<ChatAttachment> attachments) {
		Map<String, Integer> counters = new java.util.HashMap<>();
		for (ChatAttachment attachment : attachments) {
			if (attachment.ref != null) {
				java.util.regex.Matcher m = java.util.regex.Pattern.compile("([a-z]+)(\\d+)").matcher(attachment.ref);
				if (m.matches()) {
					counters.merge(m.group(1), Integer.parseInt(m.group(2)), Math::max);
				}
			}
		}
		List<ChatAttachment> result = new ArrayList<>();
		for (ChatAttachment attachment : attachments) {
			result.add(attachment.ref != null ? attachment : attachment.withRef(nextRef(attachment, counters)));
		}
		return result;
	}

	/** Maps the references (and raw local paths) in a message's text to its media sources. */
	private static Map<String, String> badgeMap(MessageView view) {
		Map<String, String> badges = new java.util.LinkedHashMap<>();
		String text = view.content.text;
		Map<String, List<ChatAttachment>> byKind = new java.util.HashMap<>();
		for (MediaView mv : view.media) {
			ChatAttachment attachment = mv.attachment;
			byKind.computeIfAbsent(attachment.refPrefix(), k -> new ArrayList<>()).add(attachment);
			if (attachment.ref != null && text.contains("<" + attachment.ref + ">")) {
				badges.put("<" + attachment.ref + ">", attachment.source);
			}
			if (ChatMedia.toLocalFile(attachment.source) != null && text.contains(attachment.source)) {
				badges.put(attachment.source, attachment.source);
			}
		}
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("<(image|video|audio|file|folder)(\\d+)>").matcher(text);
		while (m.find()) {
			if (badges.containsKey(m.group())) {
				continue;
			}
			List<ChatAttachment> candidates = byKind.get(m.group(1));
			int n = Integer.parseInt(m.group(2));
			if (candidates != null && n >= 1 && n <= candidates.size()) {
				badges.put(m.group(), candidates.get(n - 1).source);
			}
		}
		return badges;
	}

	private void removeDraftItem(ChatAttachment attachment) {
		if (!composer.removeToken(attachment.source)) {
			active.draftAttachments.remove(attachment);
		}
	}

	private void replaceChatlog(SessionState state, JSONArray log) {
		if (state.session.getChatlog() != log) {
			state.session.setChatlog(log);
		}
		state.session.autoTitle(state.echoSubmission != null ? state.echoSubmission.text : null);
		state.session.touch();
		state.changePending = true;
		resolveEcho(state);
		if (state == active) {
			publishedChatlog = log;
			syncViews();
		} else {
			observe(state);
		}
		markDirty();
	}

	// ------------------------------------------------------------------ submissions

	/**
	 * Marks {@code submission} as being processed: until it completes, {@link #setValue}
	 * updates the session the submission came from even if another tab is active.
	 */
	public void beginSubmission(ChatSubmission submission) {
		synchronized (lock) {
			if (submission == null) {
				return;
			}
			submission.markStarted();
			SessionState state = stateFor(submission.sessionId);
			if (state != null) {
				routing = state;
				state.awaiting = true;
			}
		}
	}

	/** Ends a submission: clears the typing state and commits the optimistic user message. */
	public void completeSubmission(ChatSubmission submission) {
		synchronized (lock) {
			if (submission == null) {
				return;
			}
			submission.markCompleted();
			SessionState state = stateFor(submission.sessionId);
			if (routing != null && routing.session.id.equals(submission.sessionId)) {
				routing = null;
			}
			if (state == null) {
				return;
			}
			if (state.pending == submission) {
				state.pending = null;
				state.awaiting = false;
			}
			if (state.echoSubmission == submission) {
				JSONArray log = state.session.getChatlog();
				if (!containsSubmission(log, submission)) {
					JSONArray merged = new JSONArray();
					int insertAt = Math.max(0, Math.min(submission.historyLength, log.length()));
					for (int i = 0; i < log.length(); i++) {
						if (i == insertAt) {
							merged.put(submission.userMessage);
						}
						merged.put(log.opt(i));
					}
					if (insertAt >= log.length()) {
						merged.put(submission.userMessage);
					}
					state.echoSubmission = null;
					replaceChatlog(state, merged);
				} else {
					state.echoSubmission = null;
				}
			}
			if (state != active) {
				state.unread = true;
			} else {
				syncViews();
			}
			markDirty();
		}
	}

	/** Stops waiting for the active response and notifies the callback. */
	public void requestStop() {
		synchronized (lock) {
			stopActive();
		}
	}

	private void stopActive() {
		SessionState state = active;
		if (!state.awaiting) {
			return;
		}
		state.awaiting = false;
		if (callback != null) {
			callback.onStopRequested(state.session.id);
		}
		for (MessageView view : views) {
			view.revealed = -1f;
		}
		showToast("Stopped");
	}

	private boolean containsSubmission(JSONArray log, ChatSubmission submission) {
		String expected = submission.text.trim();
		int length;
		try {
			length = log.length();
		} catch (Exception e) {
			return false;
		}
		int start = Math.max(0, Math.min(submission.historyLength, length) - 1);
		for (int i = length - 1; i >= start; i--) {
			JSONObject message = log.optJSONObject(i);
			if (message == null || !"user".equalsIgnoreCase(message.optString("role"))) {
				continue;
			}
			if (message == submission.userMessage) {
				return true;
			}
			String text = ChatMessageContent.textOf(message);
			if (expected.isEmpty() || text.equals(expected) || text.endsWith(expected) || text.startsWith(expected)) {
				return true;
			}
		}
		return false;
	}

	private void resolveEcho(SessionState state) {
		if (state.echoSubmission != null && containsSubmission(state.session.getChatlog(), state.echoSubmission)) {
			state.echoSubmission = null;
		}
	}

	/**
	 * Sends a message from the active session as if the user typed it. Returns the
	 * submission, or {@code null} when a response is already in progress.
	 */
	public ChatSubmission sendMessage(String text, List<ChatAttachment> attachments) {
		synchronized (lock) {
			if (active.awaiting) {
				return null;
			}
			List<ChatAttachment> list = attachments == null ? new ArrayList<>() : new ArrayList<>(attachments);
			String value = text == null ? "" : text.strip();
			if (value.isEmpty() && list.isEmpty()) {
				return null;
			}
			submit(active, value, list, -1, false);
			return active.pending != null ? active.pending : null;
		}
	}

	// ------------------------------------------------------------------ remote control (e.g. web mirrors)

	/** The label shown in the header. */
	public String getLabel() {
		return label;
	}

	public String getPlaceholder() {
		return placeholder;
	}

	/** True while {@code sessionId} waits for a response to a submitted message. */
	public boolean isAwaitingResponse(String sessionId) {
		synchronized (lock) {
			SessionState state = stateFor(sessionId);
			return state != null && state.awaiting;
		}
	}

	/** True when {@code sessionId} received messages since it was last shown. */
	public boolean isUnread(String sessionId) {
		synchronized (lock) {
			SessionState state = findSession(sessionId);
			return state != null && state.unread;
		}
	}

	/**
	 * The user message shown optimistically for {@code sessionId} until the chatlog
	 * contains it, or null.
	 */
	public JSONObject getPendingEcho(String sessionId) {
		synchronized (lock) {
			SessionState state = stateFor(sessionId);
			if (state == null || state.echoSubmission == null
					|| containsSubmission(state.session.getChatlog(), state.echoSubmission)) {
				return null;
			}
			return state.echoSubmission.userMessage;
		}
	}

	/** Whether messages can be edited and regenerated (a submission listener is set). */
	public boolean canResubmit() {
		return submissionListener != null;
	}

	/**
	 * Regenerates the assistant reply at {@code index} of the active session by sending
	 * the user message before it again. Returns false when that is not possible.
	 */
	public boolean regenerateMessage(int index) {
		synchronized (lock) {
			if (active.awaiting || submissionListener == null) {
				return false;
			}
			JSONArray log = active.session.getChatlog();
			for (int i = Math.min(index, log.length()) - 1; i >= 0; i--) {
				JSONObject message = log.optJSONObject(i);
				if (message != null && "user".equalsIgnoreCase(message.optString("role"))) {
					resubmitAt(i, null, true);
					return true;
				}
			}
			return false;
		}
	}

	/**
	 * Replaces the user message at {@code index} of the active session with {@code text}
	 * (keeping its attachments) and sends it, dropping everything after it.
	 */
	public boolean editMessage(int index, String text) {
		synchronized (lock) {
			if (active.awaiting || submissionListener == null) {
				return false;
			}
			JSONObject message = active.session.getChatlog().optJSONObject(index);
			if (message == null || !"user".equalsIgnoreCase(message.optString("role"))) {
				return false;
			}
			resubmitAt(index, text == null ? "" : text.strip(), false);
			return true;
		}
	}

	private void resubmitAt(int userIndex, String replacementText, boolean regenerate) {
		ChatMessageContent user = ChatMessageContent.parse(active.session.getChatlog().optJSONObject(userIndex));
		List<ChatAttachment> attachments = new ArrayList<>();
		for (ChatAttachment attachment : user.media) {
			attachments.add(materializedAttachment(attachment));
		}
		String text = replacementText != null ? replacementText : user.text;
		if (text.isEmpty() && attachments.isEmpty()) {
			return;
		}
		if (editingIndex >= 0) {
			cancelEdit();
		}
		submit(active, text, attachments, userIndex, regenerate);
	}

	private void submitComposer() {
		if (active.awaiting) {
			showToast("A response is in progress — press stop to cancel it");
			return;
		}
		List<ChatAttachment> attachments = new ArrayList<>();
		String text = referenceText(composer.getText(), attachments).strip();
		if (text.isEmpty() && attachments.isEmpty()) {
			return;
		}
		int replaced = editingIndex;
		composer.clear();
		active.draftAttachments.clear();
		active.session.setDraftText("");
		editingIndex = -1;
		submit(active, text, attachments, replaced, false);
	}

	private void submit(SessionState state, String text, List<ChatAttachment> attachments, int truncateAt,
			boolean regenerate) {
		if (truncateAt >= 0) {
			JSONArray log = state.session.getChatlog();
			JSONArray truncated = new JSONArray();
			for (int i = 0; i < Math.min(truncateAt, log.length()); i++) {
				truncated.put(log.opt(i));
			}
			replaceChatlog(state, truncated);
		}
		ChatSubmission submission = new ChatSubmission(state.session.id, text, withRefs(attachments),
				state.session.getChatlog(), truncateAt, regenerate);
		boolean tracked = submissionListener != null;
		if (appendSubmittedMessage) {
			state.echoSubmission = submission;
		}
		state.pending = tracked ? submission : null;
		state.awaiting = tracked;
		state.pinned = true;
		clearTextSelection();
		state.session.autoTitle(text);
		state.session.touch();
		markDirty();
		if (state == active) {
			syncViews();
		}
		if (submissionListener != null) {
			submissionListener.onSubmit(submission);
		}
		if (submitCallback != null) {
			submitCallback.onMessageSubmitted(text, state.session.getChatlog());
		}
		if (!tracked) {
			completeSubmission(submission);
		}
	}

	// ------------------------------------------------------------------ view sync

	private void syncViews() {
		if (active == null) {
			return;
		}
		SessionState state = active;
		JSONArray log = state.session.getChatlog();
		resolveEcho(state);
		List<MessageView> previous = views;
		Map<JSONObject, MessageView> byIdentity = new IdentityHashMap<>();
		for (MessageView view : previous) {
			if (view.source != null) {
				byIdentity.put(view.source, view);
			}
		}
		List<MessageView> next = new ArrayList<>();
		boolean structural = false;
		boolean contentChanged = false;
		int length;
		try {
			length = log.length();
		} catch (Exception e) {
			return;
		}
		int previousCount = 0;
		for (MessageView view : previous) {
			if (!view.echo) {
				previousCount++;
			}
		}
		for (int i = 0; i < length; i++) {
			JSONObject message;
			Object raw = log.opt(i);
			if (raw instanceof JSONObject) {
				message = (JSONObject) raw;
			} else if (raw == null) {
				continue;
			} else {
				message = new JSONObject().put("role", "system").put("content", raw.toString());
			}
			MessageView view = byIdentity.remove(message);
			if (view == null && i < previous.size() && !previous.get(i).echo && sameMessage(previous.get(i), message)) {
				view = previous.get(i);
				byIdentity.remove(view.source);
				view.source = message;
				view.captureSignature();
			}
			if (view == null) {
				MessageView reused = findEchoView(previous, message);
				if (reused != null) {
					view = reused;
					view.source = message;
					view.echo = false;
					view.captureSignature();
					view.refreshContent();
				}
			}
			if (view == null) {
				view = new MessageView(message, i, false);
				boolean appended = i >= previousCount;
				view.enter = fadeInEnabled && !initialSync && appended ? 0f : 1f;
				if (fadeInEnabled && !initialSync && appended && state.awaiting && view.isAssistantLike()) {
					view.revealed = 0f;
				}
				structural = true;
			} else if (view.signatureChanged()) {
				int before = view.content.text.length();
				view.captureSignature();
				view.refreshContent();
				if (fadeInEnabled && !initialSync && state.awaiting && view.isAssistantLike() && i == length - 1
						&& view.revealed < 0 && view.content.text.length() > before) {
					view.revealed = before;
				}
				contentChanged = true;
			}
			if (view.index != i) {
				structural = true;
			}
			view.index = i;
			view.echo = false;
			next.add(view);
		}
		if (state.echoSubmission != null) {
			MessageView echoView = null;
			for (MessageView view : previous) {
				if (view.echo && view.source == state.echoSubmission.userMessage) {
					echoView = view;
				}
			}
			if (echoView == null) {
				echoView = new MessageView(state.echoSubmission.userMessage, -1, true);
				echoView.enter = fadeInEnabled && !initialSync ? 0f : 1f;
				structural = true;
			}
			echoView.index = -1;
			next.add(echoView);
		}
		for (MessageView view : previous) {
			if (!next.contains(view)) {
				view.dispose();
				structural = true;
			}
		}
		if (structural) {
			clearTextSelection();
			selectedMessages.removeIf(index -> index >= length);
		}
		views = next;
		if (structural || contentChanged) {
			state.changePending = true;
			state.session.autoTitle(state.echoSubmission != null ? state.echoSubmission.text : null);
		}
		state.observedLog = log;
		state.observedLength = length;
		initialSync = false;
	}

	private MessageView findEchoView(List<MessageView> previous, JSONObject message) {
		if (!"user".equalsIgnoreCase(message.optString("role"))) {
			return null;
		}
		for (MessageView view : previous) {
			if (view.echo && view.content != null
					&& ChatMessageContent.textOf(message).equals(view.content.text.trim())) {
				return view;
			}
		}
		return null;
	}

	private static boolean sameMessage(MessageView view, JSONObject message) {
		if (view.source == null) {
			return false;
		}
		if (!view.source.optString("role").equals(message.optString("role"))) {
			return false;
		}
		Object a = view.source.opt("content");
		Object b = message.opt("content");
		if (a == b) {
			return true;
		}
		if (a instanceof String && b instanceof String) {
			return a.equals(b);
		}
		if (a instanceof JSONArray && b instanceof JSONArray) {
			JSONArray x = (JSONArray) a;
			JSONArray y = (JSONArray) b;
			return x.length() == y.length() && x.toString().equals(y.toString());
		}
		return false;
	}

	/** Cheap change detection for inactive sessions with a running response. */
	private void observe(SessionState state) {
		JSONArray log = state.session.getChatlog();
		int length = log.length();
		Object lastContent = length > 0 && log.opt(length - 1) instanceof JSONObject
				? ((JSONObject) log.opt(length - 1)).opt("content")
				: null;
		if (log != state.observedLog || length != state.observedLength || lastContent != state.observedLastContent) {
			state.observedLog = log;
			state.observedLength = length;
			state.observedLastContent = lastContent;
			resolveEcho(state);
			state.session.touch();
			markDirty();
		}
	}

	private static JSONArray shallowCopy(JSONArray source) {
		JSONArray copy = new JSONArray();
		try {
			for (int i = 0; i < source.length(); i++) {
				Object item = source.opt(i);
				if (item instanceof JSONObject) {
					JSONObject object = (JSONObject) item;
					String[] names = JSONObject.getNames(object);
					copy.put(names == null ? new JSONObject() : new JSONObject(object, names));
				} else {
					copy.put(item);
				}
			}
		} catch (Exception ignored) {
		}
		return copy;
	}

	private void flushChangeNotifications(long now) {
		SessionState state = active;
		if (!state.changePending || now - state.lastNotify < CHANGE_NOTIFY_INTERVAL_MS) {
			return;
		}
		state.changePending = false;
		state.lastNotify = now;
		JSONArray log = state.session.getChatlog();
		JSONArray old = state.notifiedSnapshot;
		int oldLength = state.notifiedLength;
		state.notifiedSnapshot = shallowCopy(log);
		state.notifiedLength = state.notifiedSnapshot.length();
		markDirty();
		if (callback == null) {
			return;
		}
		callback.onChatlogChange(old, log);
		if (state.notifiedLength > oldLength && state.notifiedLength > 0) {
			JSONObject last = log.optJSONObject(state.notifiedLength - 1);
			if (last != null) {
				callback.onNewMessage(last, log);
			}
		}
	}

	// ------------------------------------------------------------------ value

	@Override
	public Object getValue() {
		return publishedChatlog;
	}

	@Override
	public void setValue(Object value) {
		synchronized (lock) {
			if (value instanceof JSONObject && ((JSONObject) value).has("sessions")) {
				loadSessionsJson((JSONObject) value, true);
				return;
			}
			SessionState target = routing != null ? routing : active;
			if (value instanceof String && !isJsonArrayText((String) value)) {
				setAssistantReply(target, (String) value);
				return;
			}
			JSONArray log = toChatlog(value);
			replaceChatlog(target, log);
			if (target == active && routing == null) {
				clearTextSelection();
			}
		}
	}

	private static boolean isJsonArrayText(String text) {
		String trimmed = text.trim();
		if (!trimmed.startsWith("[")) {
			return false;
		}
		try {
			new JSONArray(trimmed);
			return true;
		} catch (Exception e) {
			return false;
		}
	}

	/**
	 * Shows {@code text} as the assistant's reply in {@code state}. Repeated strings (for
	 * example a streamed output wired to a set-value node) update the same message until
	 * the user sends another message; a pending optimistic user message is committed first
	 * so the reply appears after it.
	 */
	private void setAssistantReply(SessionState state, String text) {
		if (text == null || text.isBlank()) {
			return;
		}
		JSONArray log = state.session.getChatlog();
		int length = log.length();
		JSONObject last = length > 0 ? log.optJSONObject(length - 1) : null;
		if (state.stringReply != null && last == state.stringReply && state.echoSubmission == null) {
			state.stringReply.put("content", text);
			state.session.touch();
			state.changePending = true;
			if (state == active) {
				syncViews();
			}
			markDirty();
			return;
		}
		JSONArray next = new JSONArray();
		for (int i = 0; i < length; i++) {
			next.put(log.opt(i));
		}
		if (state.echoSubmission != null) {
			ChatSubmission echo = state.echoSubmission;
			if (!containsSubmission(log, echo)) {
				next.put(echo.userMessage);
			}
			state.echoSubmission = null;
		}
		JSONObject reply = new JSONObject().put("role", "assistant").put("content", text);
		next.put(reply);
		state.stringReply = reply;
		replaceChatlog(state, next);
	}

	private static JSONArray toChatlog(Object value) {
		if (value instanceof JSONArray) {
			return (JSONArray) value;
		}
		if (value instanceof JSONObject) {
			JSONObject object = (JSONObject) value;
			Object nested = object.opt("chatlog");
			if (nested == null) {
				nested = object.opt("messages");
			}
			if (nested instanceof JSONArray) {
				return (JSONArray) nested;
			}
			return new JSONArray().put(object);
		}
		if (value instanceof List) {
			return new JSONArray((List<?>) value);
		}
		if (value instanceof String) {
			String text = ((String) value).trim();
			if (text.isEmpty()) {
				return new JSONArray();
			}
			try {
				return new JSONArray(text);
			} catch (Exception e) {
				return new JSONArray().put(new JSONObject().put("role", "assistant").put("content", value));
			}
		}
		return new JSONArray();
	}

	// ------------------------------------------------------------------ geometry helpers

	private int px(float value) {
		return Math.round(value * unit);
	}

	private Vector2D toLocal(Vector2D world) {
		return new Vector2D(world.x - bounds.getX(), world.y - bounds.getY());
	}

	private boolean inside(float x, float y) {
		return x >= 0 && y >= 0 && x <= fixedWidth && y <= fixedHeight;
	}

	private float maxScroll() {
		return Math.max(0f, contentHeight - viewportH);
	}

	private float toContentY(float localY) {
		return localY - viewportY + scrollY;
	}

	private float toScreenY(float contentY) {
		return contentY - scrollY + viewportY;
	}

	private boolean inViewport(float x, float y) {
		return y >= viewportY && y <= viewportY + viewportH && x >= 0 && x <= fixedWidth;
	}

	private boolean showHint() {
		return fixedHeight >= 460;
	}

	// ------------------------------------------------------------------ drawing

	@Override
	public void draw(Graphics2D target) {
		if (active == null) {
			// Display's constructor registers this display before ours has run.
			return;
		}
		synchronized (lock) {
			bounds.size.x = fixedWidth;
			bounds.size.y = fixedHeight;
			Graphics2D g = (Graphics2D) target.create();
			try {
				g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
				g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
				layoutFrame(g);
				drawPanel(g);
				drawTabBar(g);
				drawTranscript(g);
				drawScrollbar(g);
				drawJumpButton(g);
				drawPreviewStrip(g);
				drawComposer(g);
				drawHint(g);
				drawToast(g);
				drawDropOverlay(g);
				drawLightbox(g);
			} finally {
				g.dispose();
			}
		}
	}

	private void layoutFrame(Graphics2D g) {
		smallMetrics = g.getFontMetrics(smallFont);
		tabBarHeight = px(46);
		int margin = px(18);
		columnW = Math.min(fixedWidth - margin * 2, px(MAX_COLUMN_WIDTH));
		columnX = (fixedWidth - columnW) / 2;
		layoutComposer(g);
		viewportY = tabBarHeight + 1;
		viewportH = Math.max(40, composerY - previewHeight - px(12) - viewportY);
		layoutTabs(g);
		layoutMessages(g);
	}

	private void layoutComposer(Graphics2D g) {
		composerX = columnX;
		composerW = columnW;
		FontMetrics fm = g.getFontMetrics(baseFont);
		composerMetrics = fm;
		int padX = px(16);
		composerTextW = Math.max(40, composerW - padX * 2);
		List<int[]> lines = composer.layout(fm, composerTextW);
		composerLineHeight = Math.round(fm.getHeight() * 1.18f);
		int maxLines = fixedHeight < 440 ? 4 : 8;
		composerVisibleLines = Math.max(1, Math.min(lines.size(), maxLines));
		int bannerH = editingIndex >= 0 ? px(30) : 0;
		int toolbarH = px(42);
		composerH = px(14) + bannerH + composerVisibleLines * composerLineHeight + px(2) + toolbarH;
		int bottom = showHint() ? px(26) : px(12);
		composerY = fixedHeight - bottom - composerH;
		composerTextX = composerX + padX;
		composerTextY = composerY + px(14) + bannerH;
		int toolbarY = composerY + composerH - toolbarH;
		int buttonSize = px(32);
		attachButton = attachmentsEnabled
				? new Rect(composerX + px(10), toolbarY + (toolbarH - buttonSize) / 2f - px(2), buttonSize, buttonSize)
				: null;
		sendButton = new Rect(composerX + composerW - px(10) - buttonSize, toolbarY + (toolbarH - buttonSize) / 2f - px(2),
				buttonSize, buttonSize);
		editCancelButton = bannerH > 0 ? new Rect(composerX + composerW - px(34), composerY + px(8), px(22), px(22)) : null;

		// Previews of every referenced file, pinned just above the input.
		draftChips.clear();
		List<ChatAttachment> items = draftItems();
		float chipH = px(64);
		previewHeight = items.isEmpty() ? 0 : Math.round(chipH + px(16));
		previewTop = composerY - previewHeight;
		float chipY = previewTop + px(6);
		float x = 0;
		for (ChatAttachment attachment : items) {
			float chipW = attachment.isImage() ? chipH : px(220);
			draftChips.add(new Rect(composerX + px(4) + x - previewScroll, chipY, chipW, chipH, attachment));
			x += chipW + px(10);
		}
		previewContentWidth = Math.max(0, x - px(10));
		float maxPreviewScroll = Math.max(0, previewContentWidth - (composerW - px(8)));
		previewScroll = Math.max(0, Math.min(previewScroll, maxPreviewScroll));

		int caretLine = composer.caretLine();
		if (caretLine < composerScrollLine) {
			composerScrollLine = caretLine;
		} else if (caretLine >= composerScrollLine + composerVisibleLines) {
			composerScrollLine = caretLine - composerVisibleLines + 1;
		}
		composerScrollLine = Math.max(0, Math.min(composerScrollLine, lines.size() - composerVisibleLines));
	}

	private void layoutTabs(Graphics2D g) {
		tabRects.clear();
		float x = px(12);
		if (label != null && !label.isBlank()) {
			x += g.getFontMetrics(titleFont).stringWidth(label.trim()) + px(16);
		}
		int buttonSize = px(28);
		float right = fixedWidth - px(10);
		menuButton = new Rect(right - buttonSize, (tabBarHeight - buttonSize) / 2f, buttonSize, buttonSize);
		right -= buttonSize + px(6);
		if (!showTabs) {
			newTabButton = null;
			tabAreaX = x;
			tabAreaW = 0;
			return;
		}
		float available = Math.max(60, right - buttonSize - px(6) - x);
		int count = sessions.size();
		float gap = px(4);
		float tabW = Math.max(px(112), Math.min(px(210), (available - gap * (count - 1)) / Math.max(1, count)));
		tabContentWidth = count * tabW + Math.max(0, count - 1) * gap;
		tabAreaX = x;
		tabAreaW = available;
		tabScroll = Math.max(0, Math.min(tabScroll, Math.max(0, tabContentWidth - available)));
		float tabH = px(30);
		float tabY = (tabBarHeight - tabH) / 2f;
		for (int i = 0; i < count; i++) {
			float tx = x + i * (tabW + gap) - tabScroll;
			SessionState state = sessions.get(i);
			if (draggingTab == state) {
				tx = Math.max(x, Math.min(x + available - tabW, mouseX - tabDragOffset));
			}
			tabRects.add(new Rect(tx, tabY, tabW, tabH, state));
		}
		float plusX = Math.min(x + tabContentWidth - tabScroll + px(6), right - buttonSize);
		newTabButton = new Rect(plusX, (tabBarHeight - buttonSize) / 2f, buttonSize, buttonSize);
	}

	private void ensureActiveTabVisible() {
		int index = sessions.indexOf(active);
		if (index < 0 || tabRects.isEmpty() || tabAreaW <= 0) {
			return;
		}
		float tabW = tabRects.get(0).w;
		float gap = px(4);
		float left = index * (tabW + gap);
		float right = left + tabW;
		if (left < tabScroll) {
			tabScroll = left;
		} else if (right > tabScroll + tabAreaW) {
			tabScroll = right - tabAreaW;
		}
	}

	private void layoutMessages(Graphics2D g) {
		float y = px(22);
		List<MessageView> list = views;
		boolean awaiting = active.awaiting;
		MessageView last = list.isEmpty() ? null : list.get(list.size() - 1);
		String previousRole = null;
		for (int i = 0; i < list.size(); i++) {
			MessageView view = list.get(i);
			boolean isLast = view == last;
			view.hidden = isLast && awaiting && view.isEmptyAssistant();
			view.showHeader = view.isAssistantLike() && (previousRole == null || !isAssistantRole(previousRole));
			view.top = y;
			if (view.hidden) {
				view.height = 0;
				previousRole = view.content.role;
				continue;
			}
			view.height = measure(g, view, isLast);
			y += view.height + px(18);
			previousRole = view.content.role;
		}
		typingIndicatorTop = -1;
		if (awaiting && (last == null || last.hidden || !last.isAssistantLike())) {
			typingIndicatorTop = y;
			y += px(34) + px(18);
		}
		contentHeight = y + px(4);
		float max = maxScroll();
		if (active.pinned) {
			targetScrollY = max;
		}
		if (snapScroll) {
			scrollY = active.pinned ? max : Math.min(scrollY, max);
			targetScrollY = scrollY;
			snapScroll = false;
		}
		targetScrollY = Math.max(0, Math.min(targetScrollY, max));
		scrollY = Math.max(0, Math.min(scrollY, max));
	}

	private static boolean isAssistantRole(String role) {
		return !"user".equals(role) && !"system".equals(role) && !"developer".equals(role) && !"tool".equals(role)
				&& !"function".equals(role) && !"ipython".equals(role);
	}

	/** Lays out one message; positions are in content coordinates. Returns its height. */
	private float measure(Graphics2D g, MessageView view, boolean isLast) {
		float y = view.top;
		view.actions.clear();
		view.toggle = null;
		view.headerY = -1;
		view.reasoningY = -1;
		int padX = px(14);
		int padY = px(10);
		if (view.isUser()) {
			float maxBubble = columnW * 0.82f;
			y = layoutMedia(view, columnX + columnW, y, maxBubble, true);
			String text = view.content.mediaOnly ? "" : view.content.text;
			if (!text.isBlank()) {
				int bodyWidth = Math.max(40, Math.round(maxBubble - padX * 2));
				view.ensureBody(g, userStyle, false, text, bodyWidth, badgeMap(view));
				view.bubbleW = Math.min(maxBubble, view.body.getContentWidth() + padX * 2 + 1);
				view.bubbleH = view.body.getHeight() + padY * 2;
				view.bubbleX = columnX + columnW - view.bubbleW;
				view.bubbleY = y;
				view.bodyX = view.bubbleX + padX;
				view.bodyY = y + padY;
				y += view.bubbleH;
			} else {
				view.body = null;
				view.bodyText = null;
			}
			y += px(4);
			float buttonSize = px(28);
			float ax = columnX + columnW - buttonSize;
			view.actions.add(new Rect(ax, y, buttonSize, buttonSize, ACTION_COPY));
			if (submissionListener != null && !view.echo) {
				ax -= buttonSize + px(2);
				view.actions.add(new Rect(ax, y, buttonSize, buttonSize, ACTION_EDIT));
			}
			y += buttonSize;
			return y - view.top;
		}
		if (view.isCollapsibleCard()) {
			int headerH = px(36);
			view.cardX = columnX;
			view.cardY = y;
			view.cardW = columnW;
			view.toggle = new Rect(columnX, y, columnW, headerH);
			float cardH = headerH;
			if (view.expanded && !view.content.text.isBlank()) {
				int bodyWidth = Math.max(40, columnW - px(28));
				String text = view.isToolCard() && !view.content.text.contains("```")
						? "```" + guessLanguage(view.content.text) + "\n" + view.content.text + "\n```"
						: view.content.text;
				view.ensureBody(g, view.isToolCard() ? assistantStyle : mutedStyle, markdownEnabled || view.isToolCard(),
						text, bodyWidth);
				view.bodyX = columnX + px(14);
				view.bodyY = y + headerH;
				cardH += view.body.getHeight() + px(12);
			}
			y = layoutMedia(view, columnX + px(14), y + cardH + (view.media.isEmpty() ? 0 : px(8)), columnW - px(28),
					false);
			view.cardH = cardH;
			return Math.max(cardH, y - view.top);
		}
		if (view.showHeader) {
			view.headerY = y;
			y += px(32);
		}
		view.toolY = y;
		if (!view.content.toolCalls.isEmpty()) {
			y += view.content.toolCalls.size() * (px(30) + px(6));
		}
		if (!view.content.reasoning.isBlank() || view.content.reasoningOpen) {
			view.reasoningY = y;
			FontMetrics fm = g.getFontMetrics(smallFont);
			String label = reasoningLabel(view, isLast);
			view.toggle = new Rect(columnX, y, fm.stringWidth(label) + px(54), px(28));
			boolean streamingReasoning = isLast && active.awaiting && view.content.text.isBlank();
			if (!view.reasoningToggled) {
				view.reasoningExpanded = streamingReasoning;
			}
			y += px(30);
			if (view.reasoningExpanded && !view.content.reasoning.isBlank()) {
				view.ensureReasoning(g, Math.max(40, columnW - px(16)));
				y += px(4) + view.reasoningLayout.getHeight() + px(10);
			}
		}
		y = layoutMedia(view, columnX, y, columnW, false);
		String text = view.content.mediaOnly ? "" : view.visibleText();
		if (!text.isEmpty()) {
			view.ensureBody(g, assistantStyle, markdownEnabled, text, columnW);
			view.bodyX = columnX;
			view.bodyY = y;
			y += view.body.getHeight();
		} else {
			view.body = null;
			view.bodyText = null;
		}
		boolean streaming = isLast && active.awaiting;
		if (!streaming) {
			y += px(6);
			float buttonSize = px(28);
			float ax = columnX - px(6);
			view.actions.add(new Rect(ax, y, buttonSize, buttonSize, ACTION_COPY));
			ax += buttonSize + px(2);
			if (submissionListener != null && isLastAssistant(view)) {
				view.actions.add(new Rect(ax, y, buttonSize, buttonSize, ACTION_RETRY));
				ax += buttonSize + px(2);
			}
			view.actions.add(new Rect(ax, y, buttonSize, buttonSize, ACTION_DELETE));
			y += buttonSize;
		} else {
			y += px(6);
		}
		return y - view.top;
	}

	private String reasoningLabel(MessageView view, boolean isLast) {
		boolean streaming = isLast && active.awaiting && (view.content.reasoningOpen || view.content.text.isBlank());
		return streaming ? "Thinking…" : "Thought process";
	}

	private static String guessLanguage(String text) {
		String trimmed = text.trim();
		if ((trimmed.startsWith("{") && trimmed.endsWith("}")) || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
			return "json";
		}
		return "text";
	}

	private boolean isLastAssistant(MessageView view) {
		for (int i = views.size() - 1; i >= 0; i--) {
			MessageView candidate = views.get(i);
			if (candidate.isAssistantLike()) {
				return candidate == view;
			}
			if (candidate.isUser()) {
				return false;
			}
		}
		return false;
	}

	/** Positions media (image grid, players, file cards); returns the y after them. */
	private float layoutMedia(MessageView view, float anchorX, float y, float maxW, boolean alignRight) {
		if (view.media.isEmpty()) {
			return y;
		}
		float gap = px(8);
		List<MediaView> images = new ArrayList<>();
		List<MediaView> others = new ArrayList<>();
		for (MediaView mv : view.media) {
			if (mv.attachment.isImage()) {
				images.add(mv);
			} else {
				others.add(mv);
			}
		}
		if (images.size() == 1) {
			MediaView mv = images.get(0);
			ChatMedia.ImageEntry entry = ChatMedia.image(mv.attachment.source);
			float maxH = px(320);
			float w;
			float h;
			if (entry != null && entry.isReady() && entry.naturalWidth > 0) {
				float scale = Math.min(1f, Math.min(maxW / entry.naturalWidth, maxH / entry.naturalHeight));
				w = Math.max(px(48), entry.naturalWidth * scale);
				h = Math.max(px(48), entry.naturalHeight * scale);
			} else {
				w = Math.min(maxW, px(280));
				h = px(190);
			}
			mv.w = w;
			mv.h = h;
			mv.x = alignRight ? anchorX - w : anchorX;
			mv.y = y;
			mv.tile = false;
			y += h + gap;
		} else if (images.size() > 1) {
			int columns = Math.min(3, images.size());
			float tile = Math.min(px(150), (maxW - gap * (columns - 1)) / columns);
			int rows = (images.size() + columns - 1) / columns;
			for (int i = 0; i < images.size(); i++) {
				MediaView mv = images.get(i);
				int row = i / columns;
				int col = i % columns;
				int inRow = Math.min(columns, images.size() - row * columns);
				float rowWidth = inRow * tile + (inRow - 1) * gap;
				float startX = alignRight ? anchorX - rowWidth : anchorX;
				mv.x = startX + col * (tile + gap);
				mv.y = y + row * (tile + gap);
				mv.w = tile;
				mv.h = tile;
				mv.tile = true;
			}
			y += rows * (tile + gap);
		}
		for (MediaView mv : others) {
			float w;
			float h;
			if (mv.playerError != null) {
				w = Math.min(maxW, px(320));
				h = px(58);
			} else if (mv.attachment.isVideo()) {
				w = Math.min(maxW, px(480));
				NeoVideoPlayer player = mv.player;
				float aspect = player != null && player.getVideoWidth() > 0 && player.getVideoHeight() > 0
						? (float) player.getVideoHeight() / player.getVideoWidth()
						: 9f / 16f;
				h = Math.max(px(140), Math.min(px(360), w * aspect));
				if (h == px(360)) {
					w = Math.max(px(200), h / aspect);
				}
			} else if (mv.attachment.isAudio()) {
				w = Math.min(maxW, px(400));
				h = px(64);
			} else {
				w = Math.min(maxW, px(280));
				h = px(58);
			}
			mv.w = w;
			mv.h = h;
			mv.x = alignRight ? anchorX - w : anchorX;
			mv.y = y;
			mv.tile = false;
			y += h + gap;
		}
		return y;
	}

	private void drawPanel(Graphics2D g) {
		int arc = px(20);
		g.setColor(theme.panelBackground);
		g.fillRoundRect(0, 0, fixedWidth, fixedHeight, arc, arc);
		Stroke old = g.getStroke();
		g.setStroke(new BasicStroke(dropHover ? 2f : 1.5f));
		g.setColor(dropHover ? theme.accent : isFocused() ? theme.panelBorderFocused : theme.panelBorder);
		g.drawRoundRect(0, 0, fixedWidth - 1, fixedHeight - 1, arc, arc);
		g.setStroke(old);
	}

	private void drawTabBar(Graphics2D g) {
		g.setColor(theme.divider);
		g.fillRect(px(1), tabBarHeight, fixedWidth - px(2), 1);
		if (label != null && !label.isBlank()) {
			g.setFont(titleFont);
			FontMetrics fm = g.getFontMetrics();
			g.setColor(theme.headerText);
			g.drawString(label.trim(), px(14), (tabBarHeight - fm.getHeight()) / 2 + fm.getAscent());
		}
		if (showTabs) {
			Shape oldClip = g.getClip();
			g.clipRect(Math.round(tabAreaX) - 2, 0, Math.round(tabAreaW + px(40)), tabBarHeight);
			for (Rect rect : tabRects) {
				if (((SessionState) rect.data) != draggingTab) {
					drawTab(g, rect);
				}
			}
			for (Rect rect : tabRects) {
				if (((SessionState) rect.data) == draggingTab) {
					drawTab(g, rect);
				}
			}
			g.setClip(oldClip);
			if (newTabButton != null) {
				drawIconButton(g, newTabButton, ChatIcons.PLUS, px(16), false);
			}
		}
		drawIconButton(g, menuButton, ChatIcons.MORE, px(16), false);
	}

	private void drawTab(Graphics2D g, Rect rect) {
		SessionState state = (SessionState) rect.data;
		boolean isActive = state == active;
		boolean hovered = rect.contains(mouseX, mouseY) && mouseY < tabBarHeight;
		int arc = px(12);
		if (isActive) {
			g.setColor(theme.tabActive);
			g.fillRoundRect(Math.round(rect.x), Math.round(rect.y), Math.round(rect.w), Math.round(rect.h), arc, arc);
		} else if (hovered) {
			g.setColor(theme.tabHover);
			g.fillRoundRect(Math.round(rect.x), Math.round(rect.y), Math.round(rect.w), Math.round(rect.h), arc, arc);
		}
		g.setFont(tabFont);
		FontMetrics fm = g.getFontMetrics();
		float textX = rect.x + px(12);
		float closeSize = px(18);
		boolean showClose = isActive || hovered;
		float textRight = rect.x + rect.w - px(10) - (showClose ? closeSize + px(4) : 0);
		if (state.awaiting) {
			float pulse = 0.55f + 0.45f * (float) Math.sin(time * 5f);
			g.setColor(withAlpha(theme.accent, Math.round(255 * pulse)));
			float r = px(3.5f);
			g.fill(new java.awt.geom.Ellipse2D.Float(textX, rect.y + rect.h / 2f - r, r * 2, r * 2));
			textX += r * 2 + px(7);
		} else if (state.unread && !isActive) {
			g.setColor(theme.accent);
			float r = px(3);
			g.fill(new java.awt.geom.Ellipse2D.Float(textX, rect.y + rect.h / 2f - r, r * 2, r * 2));
			textX += r * 2 + px(7);
		}
		int baseline = Math.round(rect.y + (rect.h - fm.getHeight()) / 2f + fm.getAscent());
		if (renaming == state) {
			float fieldX = rect.x + px(6);
			float fieldW = rect.w - px(12);
			g.setColor(theme.panelBackground);
			g.fillRoundRect(Math.round(fieldX), Math.round(rect.y + px(3)), Math.round(fieldW), Math.round(rect.h - px(6)),
					px(8), px(8));
			g.setColor(theme.accent);
			g.drawRoundRect(Math.round(fieldX), Math.round(rect.y + px(3)), Math.round(fieldW), Math.round(rect.h - px(6)),
					px(8), px(8));
			String value = renameField.getText();
			Shape oldClip = g.getClip();
			g.clipRect(Math.round(fieldX + px(4)), Math.round(rect.y), Math.round(fieldW - px(8)), Math.round(rect.h));
			float tx = fieldX + px(6);
			float caretX = fm.stringWidth(value.substring(0, Math.min(renameField.getCaret(), value.length())));
			float shift = Math.max(0, caretX - (fieldW - px(18)));
			if (renameField.hasSelection()) {
				float s0 = fm.stringWidth(value.substring(0, renameField.getSelectionStart()));
				float s1 = fm.stringWidth(value.substring(0, renameField.getSelectionEnd()));
				g.setColor(theme.composerSelection);
				g.fillRect(Math.round(tx + s0 - shift), Math.round(rect.y + px(7)), Math.round(s1 - s0),
						Math.round(rect.h - px(14)));
			}
			g.setColor(theme.tabActiveText);
			g.drawString(value, tx - shift, baseline);
			if (cursorVisible) {
				g.setColor(theme.cursor);
				g.fillRect(Math.round(tx + caretX - shift), Math.round(rect.y + px(8)), 2, Math.round(rect.h - px(16)));
			}
			g.setClip(oldClip);
			return;
		}
		g.setColor(isActive ? theme.tabActiveText : theme.tabText);
		g.drawString(ellipsize(state.session.getTitle(), fm, textRight - textX), textX, baseline);
		if (showClose) {
			Rect close = tabCloseRect(rect);
			boolean closeHovered = close.contains(mouseX, mouseY);
			if (closeHovered) {
				g.setColor(theme.buttonHover);
				g.fillRoundRect(Math.round(close.x), Math.round(close.y), Math.round(close.w), Math.round(close.h), px(6),
						px(6));
			}
			ChatIcons.draw(g, ChatIcons.CLOSE, close.x + px(3), close.y + px(3), close.w - px(6),
					closeHovered ? theme.iconHover : theme.icon);
		}
	}

	private Rect tabCloseRect(Rect tab) {
		float size = px(18);
		return new Rect(tab.x + tab.w - px(8) - size, tab.y + (tab.h - size) / 2f, size, size);
	}

	private void drawIconButton(Graphics2D g, Rect rect, int icon, float iconSize, boolean active) {
		if (rect == null) {
			return;
		}
		boolean hovered = rect.contains(mouseX, mouseY);
		if (hovered || active) {
			g.setColor(theme.buttonHover);
			g.fillRoundRect(Math.round(rect.x), Math.round(rect.y), Math.round(rect.w), Math.round(rect.h), px(10), px(10));
		}
		ChatIcons.draw(g, icon, rect.x + (rect.w - iconSize) / 2f, rect.y + (rect.h - iconSize) / 2f, iconSize,
				hovered || active ? theme.iconHover : theme.icon);
	}

	private void drawTranscript(Graphics2D g) {
		Graphics2D clipped = (Graphics2D) g.create();
		try {
			clipped.clipRect(px(1), viewportY, fixedWidth - px(2), viewportH);
			List<MessageView> list = views;
			if (list.isEmpty() && typingIndicatorTop < 0) {
				drawEmptyState(clipped);
				return;
			}
			float top = scrollY - px(60);
			float bottom = scrollY + viewportH + px(60);
			for (int i = 0; i < list.size(); i++) {
				MessageView view = list.get(i);
				if (view.hidden || view.top + view.height < top || view.top > bottom) {
					continue;
				}
				drawMessage(clipped, view, i);
			}
			if (typingIndicatorTop >= 0) {
				drawTypingIndicator(clipped, toScreenY(typingIndicatorTop));
			}
		} finally {
			clipped.dispose();
		}
	}

	private void drawEmptyState(Graphics2D g) {
		float centerY = viewportY + viewportH * 0.42f;
		float circle = px(46);
		float cx = fixedWidth / 2f;
		g.setColor(withAlpha(theme.accent, 40));
		g.fill(new java.awt.geom.Ellipse2D.Float(cx - circle / 2f, centerY - circle - px(18), circle, circle));
		ChatIcons.draw(g, ChatIcons.SPARK, cx - px(11), centerY - circle / 2f - px(18) - px(11), px(22), theme.accent);
		g.setFont(emptyTitleFont);
		FontMetrics fm = g.getFontMetrics();
		String title = label != null && !label.isBlank() ? label.trim() : "How can I help?";
		title = ellipsize(title, fm, columnW);
		g.setColor(theme.assistantText);
		g.drawString(title, cx - fm.stringWidth(title) / 2f, centerY + fm.getAscent() - px(4));
		g.setFont(smallFont);
		FontMetrics small = g.getFontMetrics();
		String subtitle = attachmentsEnabled ? "Send a message, or drop images, videos and files to attach them."
				: "Send a message to start the conversation.";
		g.setColor(theme.muted);
		List<String> lines = wrapPlain(subtitle, small, Math.min(columnW, px(420)));
		float y = centerY + fm.getHeight() + px(6);
		for (String line : lines) {
			g.drawString(line, cx - small.stringWidth(line) / 2f, y + small.getAscent());
			y += small.getHeight() + px(2);
		}
	}

	private void drawMessage(Graphics2D g, MessageView view, int viewIndex) {
		float offset = viewportY - scrollY;
		Graphics2D vg = g;
		boolean animating = fadeInEnabled && view.enter < 1f;
		if (animating) {
			vg = (Graphics2D) g.create();
			float eased = 1f - (float) Math.pow(1f - view.enter, 3);
			vg.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.max(0f, Math.min(1f, eased))));
			vg.translate(0, (1f - eased) * px(10));
		}
		try {
			if (!view.echo && selectedMessages.contains(view.index)) {
				vg.setColor(theme.selectedOverlay);
				vg.fillRoundRect(columnX - px(10), Math.round(view.top + offset - px(6)), columnW + px(20),
						Math.round(view.height + px(12)), px(14), px(14));
			}
			if (view.isUser()) {
				drawMedia(vg, view, offset);
				if (view.body != null) {
					vg.setColor(theme.userBubble);
					int arc = px(20);
					vg.fillRoundRect(Math.round(view.bubbleX), Math.round(view.bubbleY + offset), Math.round(view.bubbleW),
							Math.round(view.bubbleH), arc, arc);
					drawBody(vg, view, viewIndex, view.body, view.bodyX, view.bodyY + offset);
				}
			} else if (view.isCollapsibleCard()) {
				drawCard(vg, view, viewIndex, offset);
			} else {
				if (view.headerY >= 0) {
					drawAssistantHeader(vg, view.headerY + offset, assistantName(view));
				}
				float toolY = view.toolY + offset;
				for (String call : view.content.toolCalls) {
					drawToolChip(vg, call, toolY);
					toolY += px(30) + px(6);
				}
				if (view.reasoningY >= 0) {
					drawReasoning(vg, view, offset);
				}
				drawMedia(vg, view, offset);
				if (view.body != null) {
					drawBody(vg, view, viewIndex, view.body, view.bodyX, view.bodyY + offset);
					MessageView last = views.isEmpty() ? null : views.get(views.size() - 1);
					if (view == last && active.awaiting) {
						float[] caret = view.body.caretAfterLastText();
						if (caret != null) {
							float pulse = 0.5f + 0.5f * (float) Math.sin(time * 7f);
							vg.setColor(withAlpha(theme.accent, Math.round(120 + 135 * pulse)));
							float r = px(4.5f);
							vg.fill(new java.awt.geom.Ellipse2D.Float(view.bodyX + caret[0] + px(5),
									view.bodyY + offset + caret[1] - caret[2] / 2f - r + px(2), r * 2, r * 2));
						}
					}
				}
			}
			boolean showActions = !view.actions.isEmpty() && (view == hoverView || isLastAssistant(view) || copiedMessage == view);
			if (showActions) {
				for (Rect action : view.actions) {
					drawAction(vg, view, action, offset);
				}
			}
		} finally {
			if (animating) {
				vg.dispose();
			}
		}
	}

	private String assistantName(MessageView view) {
		if (view.content.name != null && !view.content.name.isBlank()) {
			return view.content.name;
		}
		if (view.content.model != null && !view.content.model.isBlank()) {
			return view.content.model;
		}
		String role = view.content.role;
		if ("assistant".equals(role)) {
			return "Assistant";
		}
		return Character.toUpperCase(role.charAt(0)) + role.substring(1);
	}

	private void drawAssistantHeader(Graphics2D g, float y, String name) {
		float size = px(24);
		g.setColor(theme.avatarBackground);
		g.fill(new java.awt.geom.Ellipse2D.Float(columnX, y, size, size));
		ChatIcons.draw(g, ChatIcons.SPARK, columnX + px(6), y + px(6), size - px(12), theme.avatarIcon);
		g.setFont(smallBoldFont);
		FontMetrics fm = g.getFontMetrics();
		g.setColor(theme.roleLabel);
		g.drawString(ellipsize(name, fm, columnW - size - px(10)), columnX + size + px(9),
				y + (size - fm.getHeight()) / 2f + fm.getAscent());
	}

	private void drawToolChip(Graphics2D g, String call, float y) {
		g.setFont(smallFont);
		FontMetrics fm = g.getFontMetrics();
		float h = px(30);
		String text = ellipsize(call, fm, columnW - px(52));
		float w = Math.min(columnW, fm.stringWidth(text) + px(44));
		g.setColor(theme.chipBackground);
		g.fillRoundRect(columnX, Math.round(y), Math.round(w), Math.round(h), px(10), px(10));
		g.setColor(theme.chipBorder);
		g.drawRoundRect(columnX, Math.round(y), Math.round(w) - 1, Math.round(h) - 1, px(10), px(10));
		ChatIcons.draw(g, ChatIcons.TOOL, columnX + px(10), y + (h - px(14)) / 2f, px(14), theme.muted);
		g.setColor(theme.muted);
		g.drawString(text, columnX + px(32), y + (h - fm.getHeight()) / 2f + fm.getAscent());
	}

	private void drawReasoning(Graphics2D g, MessageView view, float offset) {
		Rect toggle = view.toggle;
		if (toggle == null) {
			return;
		}
		float y = toggle.y + offset;
		boolean hovered = toggle.contains(mouseX, toContentY(mouseY)) && inViewport(mouseX, mouseY);
		if (hovered) {
			g.setColor(theme.buttonHover);
			g.fillRoundRect(Math.round(toggle.x - px(6)), Math.round(y), Math.round(toggle.w), Math.round(toggle.h), px(10),
					px(10));
		}
		boolean isLast = !views.isEmpty() && views.get(views.size() - 1) == view;
		String label = reasoningLabel(view, isLast);
		boolean thinking = label.startsWith("Thinking");
		Color color = hovered ? theme.iconHover : theme.muted;
		if (thinking) {
			ChatIcons.spinner(g, toggle.x + px(7), y + toggle.h / 2f, px(6), time, theme.accent);
		} else {
			ChatIcons.draw(g, ChatIcons.THINK, toggle.x, y + (toggle.h - px(15)) / 2f, px(15), color);
		}
		g.setFont(smallFont);
		FontMetrics fm = g.getFontMetrics();
		float textX = toggle.x + px(22);
		if (thinking) {
			drawShimmerText(g, label, textX, y + (toggle.h - fm.getHeight()) / 2f + fm.getAscent(), fm);
		} else {
			g.setColor(color);
			g.drawString(label, textX, y + (toggle.h - fm.getHeight()) / 2f + fm.getAscent());
		}
		ChatIcons.draw(g, view.reasoningExpanded ? ChatIcons.CHEVRON_DOWN : ChatIcons.CHEVRON_RIGHT,
				textX + fm.stringWidth(label) + px(6), y + (toggle.h - px(12)) / 2f, px(12), color);
		if (view.reasoningExpanded && view.reasoningLayout != null) {
			float bodyY = view.reasoningY + px(30) + px(4) + offset;
			g.setColor(theme.quoteBar);
			g.fillRoundRect(columnX + px(2), Math.round(bodyY), px(2), Math.round(view.reasoningLayout.getHeight()), 2, 2);
			ChatTextLayout.DrawState state = new ChatTextLayout.DrawState();
			state.imagePainter = this::paintBodyImage;
			state.labelFont = smallFont;
			// bodyY is already on screen (it includes -scrollY), like drawBody's y.
			state.visibleTop = viewportY - bodyY - px(40);
			state.visibleBottom = state.visibleTop + viewportH + px(80);
			view.reasoningLayout.draw(g, columnX + px(16), bodyY, state);
		}
	}

	private void drawShimmerText(Graphics2D g, String text, float x, float baseline, FontMetrics fm) {
		float cursor = x;
		float wave = (time * 1.4f) % 1.6f - 0.3f;
		for (int i = 0; i < text.length(); i++) {
			String ch = String.valueOf(text.charAt(i));
			float position = (float) i / Math.max(1, text.length() - 1);
			float glow = Math.max(0f, 1f - Math.abs(position - wave) * 4f);
			int base = theme.muted.getRed();
			int value = Math.min(255, Math.round(base + (255 - base) * glow));
			g.setColor(new Color(value, value, value));
			g.drawString(ch, cursor, baseline);
			cursor += fm.stringWidth(ch);
		}
	}

	private void drawCard(Graphics2D g, MessageView view, int viewIndex, float offset) {
		int arc = px(14);
		float y = view.cardY + offset;
		g.setColor(theme.systemBubble);
		g.fillRoundRect(Math.round(view.cardX), Math.round(y), Math.round(view.cardW), Math.round(view.cardH), arc, arc);
		g.setColor(theme.bubbleBorder);
		g.drawRoundRect(Math.round(view.cardX), Math.round(y), Math.round(view.cardW) - 1, Math.round(view.cardH) - 1, arc,
				arc);
		Rect toggle = view.toggle;
		boolean hovered = toggle != null && toggle.contains(mouseX, toContentY(mouseY)) && inViewport(mouseX, mouseY);
		Color color = hovered ? theme.iconHover : theme.muted;
		int icon = view.isToolCard() ? ChatIcons.TOOL : ChatIcons.CHAT;
		float headerH = px(36);
		ChatIcons.draw(g, icon, view.cardX + px(12), y + (headerH - px(14)) / 2f, px(14), color);
		g.setFont(smallBoldFont);
		FontMetrics fm = g.getFontMetrics();
		String title = view.isToolCard() ? "Tool result" + (view.content.name != null ? " · " + view.content.name : "")
				: "developer".equals(view.content.role) ? "Developer instructions" : "System prompt";
		float textX = view.cardX + px(34);
		float baseline = y + (headerH - fm.getHeight()) / 2f + fm.getAscent();
		g.setColor(color);
		g.drawString(title, textX, baseline);
		float chevronX = view.cardX + view.cardW - px(26);
		if (!view.expanded) {
			g.setFont(smallFont);
			FontMetrics small = g.getFontMetrics();
			String preview = view.content.text.replaceAll("\\s+", " ").trim();
			float previewX = textX + fm.stringWidth(title) + px(10);
			g.setColor(theme.dim);
			g.drawString(ellipsize(preview, small, chevronX - previewX - px(8)), previewX, baseline);
		}
		ChatIcons.draw(g, view.expanded ? ChatIcons.CHEVRON_DOWN : ChatIcons.CHEVRON_RIGHT, chevronX,
				y + (headerH - px(12)) / 2f, px(12), color);
		if (view.expanded && view.body != null) {
			drawBody(g, view, viewIndex, view.body, view.bodyX, view.bodyY + offset);
		}
		drawMedia(g, view, offset);
	}

	private void drawBody(Graphics2D g, MessageView view, int viewIndex, ChatTextLayout layout, float x, float y) {
		ChatTextLayout.DrawState state = new ChatTextLayout.DrawState();
		int[] range = selectionRangeFor(viewIndex, layout);
		if (range != null) {
			state.selectionStart = range[0];
			state.selectionEnd = range[1];
		}
		state.selection = theme.textSelection;
		state.hoverLink = hoverLink;
		state.mouseX = mouseX - x;
		state.mouseY = mouseY - y;
		state.copiedCode = copiedCode;
		state.imagePainter = this::paintBodyImage;
		state.labelFont = smallFont;
		state.copyHover = theme.buttonHover;
		state.visibleTop = viewportY - y - px(40);
		state.visibleBottom = viewportY + viewportH - y + px(40);
		layout.draw(g, x, y, state);
	}

	private void paintBodyImage(Graphics2D g, ChatTextLayout.ImageRegion region, float x, float y) {
		boolean hovered = mouseX >= x && mouseX <= x + region.w && mouseY >= y && mouseY <= y + region.h
				&& inViewport(mouseX, mouseY);
		paintImage(g, region.url, x, y, region.w, region.h, false, px(12), hovered);
	}

	private void paintImage(Graphics2D g, String source, float x, float y, float w, float h, boolean cover, int arc,
			boolean hovered) {
		ChatMedia.ImageEntry entry = ChatMedia.image(source);
		Graphics2D ig = (Graphics2D) g.create();
		try {
			RoundRectangle2D.Float shape = new RoundRectangle2D.Float(x, y, w, h, arc, arc);
			ig.clip(shape);
			ig.setColor(theme.mediaBackground);
			ig.fill(shape);
			if (entry != null && entry.isReady()) {
				BufferedImage image = entry.isAnimated() ? entry.frameAt(System.currentTimeMillis()) : entry.image;
				if (image != null) {
					float iw = image.getWidth();
					float ih = image.getHeight();
					float scale = cover ? Math.max(w / iw, h / ih) : Math.min(w / iw, h / ih);
					float dw = iw * scale;
					float dh = ih * scale;
					ig.drawImage(image, Math.round(x + (w - dw) / 2f), Math.round(y + (h - dh) / 2f), Math.round(dw),
							Math.round(dh), null);
				}
			} else if (entry == null || entry.loading) {
				ChatIcons.spinner(ig, x + w / 2f, y + h / 2f, px(9), time, theme.muted);
			} else {
				float icon = px(22);
				ChatIcons.draw(ig, ChatIcons.IMAGE, x + (w - icon) / 2f, y + h / 2f - icon, icon, theme.dim);
				ig.setFont(smallFont);
				FontMetrics fm = ig.getFontMetrics();
				String message = ellipsize("Image unavailable", fm, w - px(12));
				ig.setColor(theme.dim);
				ig.drawString(message, x + (w - fm.stringWidth(message)) / 2f, y + h / 2f + px(6) + fm.getAscent());
			}
			if (hovered) {
				ig.setColor(new Color(255, 255, 255, 18));
				ig.fill(shape);
			}
		} finally {
			ig.dispose();
		}
		g.setColor(withAlpha(theme.bubbleBorder, 200));
		g.draw(new RoundRectangle2D.Float(x, y, w - 1, h - 1, arc, arc));
	}

	private void drawMedia(Graphics2D g, MessageView view, float offset) {
		for (MediaView mv : view.media) {
			float x = mv.x;
			float y = mv.y + offset;
			if (y + mv.h < viewportY - px(40) || y > viewportY + viewportH + px(40)) {
				continue;
			}
			boolean hovered = mouseX >= x && mouseX <= x + mv.w && mouseY >= y && mouseY <= y + mv.h
					&& inViewport(mouseX, mouseY);
			if (mv.attachment.isImage()) {
				paintImage(g, mv.attachment.source, x, y, mv.w, mv.h, mv.tile, px(14), hovered);
			} else if (mv.wantsPlayer()) {
				drawPlayer(g, mv, x, y, hovered);
			} else {
				drawFileCard(g, mv.attachment, x, y, mv.w, mv.h, hovered);
			}
		}
	}

	private void drawPlayer(Graphics2D g, MediaView mv, float x, float y, boolean hovered) {
		NeoVideoPlayer player = mv.player;
		int arc = px(14);
		if (mv.playerError != null) {
			drawFileCard(g, mv.attachment, x, y, mv.w, mv.h, hovered, "Can't play here · click to open");
			return;
		}
		ChatAudioPlayer audio = mv.audio;
		if (mv.attachment.isAudio()) {
			if (audio != null) {
				audio.draw(g, x, y, mv.w, mv.h, mv.attachment.name, smallFont, theme.chipBackground, theme.chipBorder,
						theme.accent, theme.muted, theme.assistantText, mouseX, mouseY, time);
			} else {
				drawFileCard(g, mv.attachment, x, y, mv.w, mv.h, hovered, "Loading…");
			}
			return;
		}
		if (player != null) {
			syncPlayerBounds(mv, x, y);
			Graphics2D pg = (Graphics2D) g.create();
			try {
				pg.translate(x, y);
				pg.clip(new RoundRectangle2D.Float(0, 0, mv.w, mv.h, arc, arc));
				player.draw(pg);
			} finally {
				pg.dispose();
			}
			return;
		}
		g.setColor(theme.mediaBackground);
		g.fillRoundRect(Math.round(x), Math.round(y), Math.round(mv.w), Math.round(mv.h), arc, arc);
		g.setColor(theme.bubbleBorder);
		g.drawRoundRect(Math.round(x), Math.round(y), Math.round(mv.w) - 1, Math.round(mv.h) - 1, arc, arc);
		if (mv.playerError != null) {
			drawFileCard(g, mv.attachment, x, y, mv.w, mv.h, hovered, "Can't play here · click to open");
		} else {
			ChatIcons.spinner(g, x + mv.w / 2f, y + mv.h / 2f, px(10), time, theme.muted);
		}
	}

	private void syncPlayerBounds(MediaView mv, float screenX, float screenY) {
		NeoVideoPlayer player = mv.player;
		if (player == null) {
			return;
		}
		player.setWidth(Math.max(1, mv.w));
		player.setHeight(Math.max(1, mv.h));
		player.bounds.position.x = bounds.position.x + screenX;
		player.bounds.position.y = bounds.position.y + screenY;
	}

	private void drawFileCard(Graphics2D g, ChatAttachment attachment, float x, float y, float w, float h,
			boolean hovered) {
		drawFileCard(g, attachment, x, y, w, h, hovered, null);
	}

	private void drawFileCard(Graphics2D g, ChatAttachment attachment, float x, float y, float w, float h,
			boolean hovered, String note) {
		int arc = px(12);
		g.setColor(hovered ? theme.buttonHover : theme.chipBackground);
		g.fillRoundRect(Math.round(x), Math.round(y), Math.round(w), Math.round(h), arc, arc);
		g.setColor(theme.chipBorder);
		g.drawRoundRect(Math.round(x), Math.round(y), Math.round(w) - 1, Math.round(h) - 1, arc, arc);
		float box = Math.min(h - px(16), px(38));
		float bx = x + px(9);
		float by = y + (h - box) / 2f;
		g.setColor(withAlpha(theme.accent, 46));
		g.fillRoundRect(Math.round(bx), Math.round(by), Math.round(box), Math.round(box), px(9), px(9));
		boolean webLink = attachment.kind == ChatMedia.Kind.FILE && ChatMedia.isUrl(attachment.source);
		int icon = attachment.kind == ChatMedia.Kind.FOLDER ? ChatIcons.FOLDER
				: attachment.isVideo() ? ChatIcons.VIDEO
						: attachment.isAudio() ? ChatIcons.AUDIO
								: attachment.isImage() ? ChatIcons.IMAGE : webLink ? ChatIcons.EXTERNAL : ChatIcons.FILE;
		float iconSize = box * 0.5f;
		ChatIcons.draw(g, icon, bx + (box - iconSize) / 2f, by + (box - iconSize) / 2f, iconSize, theme.accent);
		float textX = bx + box + px(10);
		float textW = x + w - textX - px(10);
		g.setFont(smallBoldFont);
		FontMetrics fm = g.getFontMetrics();
		g.setColor(theme.assistantText);
		float nameY = y + h / 2f - px(2);
		g.drawString(ellipsize(attachment.name, fm, textW), textX, nameY);
		g.setFont(smallFont);
		FontMetrics small = g.getFontMetrics();
		String ext = ChatMedia.extension(attachment.source);
		String kind = attachment.kind == ChatMedia.Kind.FOLDER ? "Folder"
				: webLink ? "Link · " + linkHost(attachment.source)
				: ext != null ? ext.toUpperCase() : attachment.kind.name().charAt(0) + attachment.kind.name().substring(1).toLowerCase();
		String detail = attachment.size >= 0 && attachment.kind != ChatMedia.Kind.FOLDER
				? kind + " · " + ChatMedia.humanSize(attachment.size)
				: kind;
		if (note != null) {
			detail = kind + " · " + note;
		}
		g.setColor(theme.muted);
		g.drawString(ellipsize(detail, small, textW), textX, nameY + small.getHeight());
	}

	private static String linkHost(String url) {
		try {
			String host = java.net.URI.create(url.trim()).getHost();
			return host == null ? url : host.startsWith("www.") ? host.substring(4) : host;
		} catch (IllegalArgumentException e) {
			return url;
		}
	}

	private void drawAction(Graphics2D g, MessageView view, Rect action, float offset) {
		int kind = (Integer) action.data;
		float y = action.y + offset;
		boolean hovered = mouseX >= action.x && mouseX <= action.x + action.w && mouseY >= y && mouseY <= y + action.h
				&& inViewport(mouseX, mouseY);
		if (hovered) {
			g.setColor(theme.buttonHover);
			g.fillRoundRect(Math.round(action.x), Math.round(y), Math.round(action.w), Math.round(action.h), px(8), px(8));
		}
		int icon;
		switch (kind) {
		case ACTION_COPY:
			icon = copiedMessage == view ? ChatIcons.CHECK : ChatIcons.COPY;
			break;
		case ACTION_EDIT:
			icon = ChatIcons.EDIT;
			break;
		case ACTION_RETRY:
			icon = ChatIcons.RETRY;
			break;
		default:
			icon = ChatIcons.TRASH;
			break;
		}
		float size = px(15);
		ChatIcons.draw(g, icon, action.x + (action.w - size) / 2f, y + (action.h - size) / 2f, size,
				hovered ? theme.iconHover : theme.icon);
	}

	private void drawTypingIndicator(Graphics2D g, float y) {
		drawAssistantHeader(g, y, "Assistant");
		float dotsX = columnX + px(24) + px(9) + g.getFontMetrics(smallBoldFont).stringWidth("Assistant") + px(12);
		float centerY = y + px(12);
		for (int i = 0; i < 3; i++) {
			float phase = time * 6f - i * 0.7f;
			float lift = (float) Math.max(0, Math.sin(phase)) * px(3);
			float alpha = 0.35f + 0.65f * (float) Math.max(0, Math.sin(phase));
			g.setColor(withAlpha(theme.assistantText, Math.round(255 * alpha)));
			float r = px(3);
			g.fill(new java.awt.geom.Ellipse2D.Float(dotsX + i * px(10), centerY - r - lift, r * 2, r * 2));
		}
	}

	private void drawScrollbar(Graphics2D g) {
		float max = maxScroll();
		if (max <= 0 || scrollbarAlpha <= 0.01f) {
			return;
		}
		float trackX = fixedWidth - px(9);
		float trackTop = viewportY + px(4);
		float trackH = viewportH - px(8);
		float thumbH = Math.max(px(28), trackH * viewportH / contentHeight);
		float thumbY = trackTop + (trackH - thumbH) * (scrollY / max);
		boolean hovered = mouseX >= fixedWidth - px(16) && inViewport(mouseX, mouseY);
		Color color = hovered || draggingScrollbar ? theme.scrollbarHover : theme.scrollbar;
		g.setColor(withAlpha(color, Math.round(color.getAlpha() * scrollbarAlpha)));
		g.fillRoundRect(Math.round(trackX), Math.round(thumbY), px(5), Math.round(thumbH), px(5), px(5));
	}

	private Rect jumpButtonRect() {
		float size = px(34);
		return new Rect(fixedWidth / 2f - size / 2f, viewportY + viewportH - size - px(10), size, size);
	}

	private boolean showJumpButton() {
		return !active.pinned && maxScroll() - scrollY > px(120);
	}

	private void drawJumpButton(Graphics2D g) {
		if (!showJumpButton()) {
			return;
		}
		Rect rect = jumpButtonRect();
		boolean hovered = rect.contains(mouseX, mouseY);
		g.setColor(hovered ? theme.buttonHover : theme.tabActive);
		g.fill(new java.awt.geom.Ellipse2D.Float(rect.x, rect.y, rect.w, rect.h));
		g.setColor(theme.chipBorder);
		g.draw(new java.awt.geom.Ellipse2D.Float(rect.x, rect.y, rect.w - 1, rect.h - 1));
		float icon = px(16);
		ChatIcons.draw(g, ChatIcons.ARROW_DOWN, rect.x + (rect.w - icon) / 2f, rect.y + (rect.h - icon) / 2f, icon,
				theme.iconHover);
	}

	private void drawComposer(Graphics2D g) {
		int arc = px(26);
		g.setColor(theme.composerBackground);
		g.fillRoundRect(composerX, composerY, composerW, composerH, arc, arc);
		Stroke oldStroke = g.getStroke();
		g.setStroke(new BasicStroke(1.2f));
		boolean focused = isFocused() && composerFocused;
		g.setColor(dropHover ? theme.accent : focused ? new Color(0x3C3C3C) : theme.composerBorder);
		g.drawRoundRect(composerX, composerY, composerW - 1, composerH - 1, arc, arc);
		g.setStroke(oldStroke);

		if (editingIndex >= 0) {
			g.setFont(smallFont);
			FontMetrics fm = g.getFontMetrics();
			float bannerY = composerY + px(10);
			ChatIcons.draw(g, ChatIcons.EDIT, composerX + px(16), bannerY + px(4), px(13), theme.accent);
			g.setColor(theme.muted);
			g.drawString("Editing message — send to replace it and everything after", composerX + px(36),
					bannerY + (px(22) - fm.getHeight()) / 2f + fm.getAscent());
			if (editCancelButton != null) {
				drawIconButton(g, editCancelButton, ChatIcons.CLOSE, px(12), false);
			}
		}

		drawComposerText(g);

		if (attachButton != null) {
			drawIconButton(g, attachButton, ChatIcons.PLUS, px(17), false);
		}
		boolean awaiting = active.awaiting;
		boolean canSend = !composer.isBlank() || !active.draftAttachments.isEmpty();
		boolean hovered = sendButton.contains(mouseX, mouseY);
		Color fill = awaiting ? Color.WHITE
				: canSend ? (hovered ? theme.sendButtonHover : theme.sendButton) : theme.sendButtonDisabled;
		g.setColor(fill);
		g.fill(new java.awt.geom.Ellipse2D.Float(sendButton.x, sendButton.y, sendButton.w, sendButton.h));
		float icon = px(awaiting ? 15 : 16);
		Color iconColor = awaiting ? Color.BLACK : canSend ? theme.sendIcon : theme.dim;
		ChatIcons.draw(g, awaiting ? ChatIcons.STOP : ChatIcons.SEND, sendButton.x + (sendButton.w - icon) / 2f,
				sendButton.y + (sendButton.h - icon) / 2f, icon, iconColor);
	}

	private void drawPreviewStrip(Graphics2D g) {
		if (draftChips.isEmpty()) {
			return;
		}
		Graphics2D sg = (Graphics2D) g.create();
		try {
			sg.clipRect(composerX - px(6), previewTop, composerW + px(12), previewHeight);
			for (Rect chip : draftChips) {
				ChatAttachment attachment = (ChatAttachment) chip.data;
				boolean hovered = chip.contains(mouseX, mouseY);
				if (attachment.isImage()) {
					paintImage(sg, attachment.source, chip.x, chip.y, chip.w, chip.h, true, px(12), hovered);
				} else {
					drawFileCard(sg, attachment, chip.x, chip.y, chip.w, chip.h, hovered,
							ChatMedia.toLocalFile(attachment.source) != null && !new File(attachment.source).exists()
									? "missing"
									: null);
				}
				Rect remove = chipRemoveRect(chip);
				boolean removeHovered = remove.contains(mouseX, mouseY);
				sg.setColor(removeHovered ? theme.accent : new Color(0x2E2E2E));
				sg.fill(new java.awt.geom.Ellipse2D.Float(remove.x, remove.y, remove.w, remove.h));
				sg.setColor(theme.panelBackground);
				sg.draw(new java.awt.geom.Ellipse2D.Float(remove.x, remove.y, remove.w, remove.h));
				ChatIcons.draw(sg, ChatIcons.CLOSE, remove.x + px(4), remove.y + px(4), remove.w - px(8), Color.WHITE);
			}
		} finally {
			sg.dispose();
		}
		if (previewContentWidth > composerW - px(8)) {
			float trackW = composerW - px(8);
			float thumbW = Math.max(px(30), trackW * trackW / previewContentWidth);
			float maxScroll = previewContentWidth - trackW;
			float thumbX = composerX + px(4) + (trackW - thumbW) * (previewScroll / Math.max(1, maxScroll));
			g.setColor(theme.scrollbar);
			g.fillRoundRect(Math.round(thumbX), previewTop + previewHeight - px(5), Math.round(thumbW), px(3), px(3), px(3));
		}
	}

	private Rect chipRemoveRect(Rect chip) {
		float size = px(18);
		return new Rect(chip.x + chip.w - size - px(3), chip.y + px(3), size, size);
	}

	private void drawComposerText(Graphics2D g) {
		FontMetrics fm = composerMetrics;
		if (fm == null) {
			return;
		}
		g.setFont(baseFont);
		String text = composer.getText();
		List<int[]> lines = composer.getLines();
		int lineH = composerLineHeight;
		float baselineOffset = (lineH - fm.getHeight()) / 2f + fm.getAscent();
		Shape oldClip = g.getClip();
		g.clipRect(composerTextX - px(2), composerTextY, composerTextW + px(4), composerVisibleLines * lineH);
		if (text.isEmpty()) {
			g.setColor(theme.composerPlaceholder);
			String hint = placeholder != null && !placeholder.isBlank() ? placeholder
					: label != null && !label.isBlank() ? "Message " + label.trim() + "…" : "Message…";
			g.drawString(ellipsize(hint, fm, composerTextW), composerTextX, composerTextY + baselineOffset);
		} else {
			int selectionStart = composer.getSelectionStart();
			int selectionEnd = composer.getSelectionEnd();
			for (int i = composerScrollLine; i < lines.size() && i < composerScrollLine + composerVisibleLines; i++) {
				int[] range = lines.get(i);
				float lineTop = composerTextY + (i - composerScrollLine) * lineH;
				if (composer.hasSelection() && selectionEnd > range[0] && selectionStart < Math.max(range[1], range[0] + 1)) {
					int a = Math.max(range[0], selectionStart);
					int b = Math.max(a, Math.min(range[1], selectionEnd));
					float x0 = composer.measure(range[0], a);
					float x1 = composer.measure(range[0], b);
					boolean includesNewline = selectionEnd > range[1] && range[1] < text.length() && text.charAt(range[1]) == '\n';
					if (includesNewline) {
						x1 += fm.charWidth(' ');
					}
					g.setColor(theme.composerSelection);
					g.fillRect(Math.round(composerTextX + x0), Math.round(lineTop), Math.max(1, Math.round(x1 - x0)), lineH);
				}
				drawComposerLine(g, text, range[0], range[1], lineTop, lineH, baselineOffset, fm);
			}
		}
		if (isFocused() && composerFocused && cursorVisible && renaming == null && lightboxIndex < 0) {
			int line = composer.caretLine();
			if (line >= composerScrollLine && line < composerScrollLine + composerVisibleLines) {
				float caretX = composerTextX + composer.caretX();
				float lineTop = composerTextY + (line - composerScrollLine) * lineH;
				g.setColor(theme.cursor);
				g.fillRect(Math.round(caretX), Math.round(lineTop + (lineH - fm.getHeight()) / 2f + 1), 2,
						fm.getHeight() - 2);
			}
		}
		g.setClip(oldClip);
	}

	/** Draws one visual line of the composer, rendering file tokens as badges. */
	private void drawComposerLine(Graphics2D g, String text, int start, int end, float lineTop, int lineH,
			float baselineOffset, FontMetrics fm) {
		float x = composerTextX;
		int i = start;
		while (i < end) {
			char c = text.charAt(i);
			if (c == ChatComposer.TOKEN_START) {
				int close = text.indexOf(ChatComposer.TOKEN_END, i + 1);
				int tokenEnd = close < 0 ? end : close;
				String path = text.substring(i + 1, Math.min(tokenEnd, text.length()));
				ChatBadge.draw(g, path, x, lineTop, lineH, fm, withAlpha(theme.accent, 38), withAlpha(theme.accent, 110),
						theme.composerText, theme.accent);
				x += ChatBadge.width(fm, path);
				i = close < 0 ? end : close + 1;
				continue;
			}
			int runEnd = i;
			while (runEnd < end && text.charAt(runEnd) != ChatComposer.TOKEN_START) {
				runEnd++;
			}
			String run = text.substring(i, runEnd).replace("\t", "    ").replace("\n", "");
			g.setFont(baseFont);
			g.setColor(theme.composerText);
			g.drawString(run, x, lineTop + baselineOffset);
			x += fm.stringWidth(text.substring(i, runEnd));
			i = runEnd;
		}
	}

	private void drawHint(Graphics2D g) {
		if (!showHint()) {
			return;
		}
		g.setFont(smallFont.deriveFont(smallFont.getSize2D() * 0.92f));
		FontMetrics fm = g.getFontMetrics();
		String hint = active.awaiting ? "Generating a response… press the stop button to cancel"
				: attachmentsEnabled ? "Enter to send · Shift+Enter for a new line · Drop or paste files to attach"
						: "Enter to send · Shift+Enter for a new line";
		if (fm.stringWidth(hint) > columnW) {
			hint = "Enter to send · Shift+Enter for a new line";
		}
		hint = ellipsize(hint, fm, columnW);
		g.setColor(theme.dim);
		float y = composerY + composerH + (fixedHeight - composerY - composerH - fm.getHeight()) / 2f + fm.getAscent();
		g.drawString(hint, fixedWidth / 2f - fm.stringWidth(hint) / 2f, y);
	}

	private void drawToast(Graphics2D g) {
		if (toast == null) {
			return;
		}
		long age = System.currentTimeMillis() - toastTime;
		if (age > 1800) {
			toast = null;
			return;
		}
		float alpha = age < 150 ? age / 150f : age > 1500 ? 1f - (age - 1500) / 300f : 1f;
		g.setFont(smallFont);
		FontMetrics fm = g.getFontMetrics();
		String text = ellipsize(toast, fm, columnW - px(40));
		float w = fm.stringWidth(text) + px(28);
		float h = px(32);
		float x = fixedWidth / 2f - w / 2f;
		float y = composerY - h - px(14) - (showJumpButton() ? px(44) : 0);
		g.setColor(withAlpha(theme.toastBackground, Math.round(240 * alpha)));
		g.fillRoundRect(Math.round(x), Math.round(y), Math.round(w), Math.round(h), Math.round(h), Math.round(h));
		g.setColor(withAlpha(theme.toastText, Math.round(255 * alpha)));
		g.drawString(text, x + px(14), y + (h - fm.getHeight()) / 2f + fm.getAscent());
	}

	private void drawDropOverlay(Graphics2D g) {
		if (!dropHover) {
			return;
		}
		int arc = px(20);
		g.setColor(theme.dropOverlay);
		g.fillRoundRect(0, 0, fixedWidth, fixedHeight, arc, arc);
		Stroke old = g.getStroke();
		g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f, new float[] { 10f, 8f },
				time * 30f));
		g.setColor(theme.accent);
		int inset = px(14);
		g.drawRoundRect(inset, inset, fixedWidth - inset * 2, fixedHeight - inset * 2, arc, arc);
		g.setStroke(old);
		float icon = px(40);
		float cy = fixedHeight / 2f;
		ChatIcons.draw(g, ChatIcons.UPLOAD, fixedWidth / 2f - icon / 2f, cy - icon - px(14), icon, theme.accent);
		g.setFont(emptyTitleFont.deriveFont(emptyTitleFont.getSize2D() * 0.8f));
		FontMetrics fm = g.getFontMetrics();
		String title = "Drop files to attach";
		g.setColor(theme.assistantText);
		g.drawString(title, fixedWidth / 2f - fm.stringWidth(title) / 2f, cy + fm.getAscent());
		g.setFont(smallFont);
		FontMetrics small = g.getFontMetrics();
		String subtitle = "Images, videos, audio and documents";
		g.setColor(theme.muted);
		g.drawString(subtitle, fixedWidth / 2f - small.stringWidth(subtitle) / 2f, cy + fm.getHeight() + px(6) + small.getAscent());
	}

	private void drawLightbox(Graphics2D g) {
		if (lightboxIndex < 0 || lightboxIndex >= lightboxItems.size()) {
			lightboxClose = lightboxOpen = lightboxPrev = lightboxNext = null;
			return;
		}
		ChatAttachment item = lightboxItems.get(lightboxIndex);
		int arc = px(20);
		g.setColor(theme.overlay);
		g.fillRoundRect(0, 0, fixedWidth, fixedHeight, arc, arc);
		float margin = px(56);
		float top = px(54);
		float bottom = px(44);
		float maxW = fixedWidth - margin * 2;
		float maxH = fixedHeight - top - bottom;
		ChatMedia.ImageEntry entry = ChatMedia.image(item.source);
		if (entry != null && entry.isReady()) {
			BufferedImage image = entry.isAnimated() ? entry.frameAt(System.currentTimeMillis()) : entry.image;
			float scale = Math.min(maxW / entry.naturalWidth, maxH / entry.naturalHeight);
			scale = Math.min(scale, Math.max(1f, 2f * Math.min(maxW / entry.naturalWidth, 1f)));
			float w = entry.naturalWidth * scale;
			float h = entry.naturalHeight * scale;
			float x = (fixedWidth - w) / 2f;
			float y = top + (maxH - h) / 2f;
			Graphics2D ig = (Graphics2D) g.create();
			try {
				ig.clip(new RoundRectangle2D.Float(x, y, w, h, px(10), px(10)));
				ig.drawImage(image, Math.round(x), Math.round(y), Math.round(w), Math.round(h), null);
			} finally {
				ig.dispose();
			}
		} else {
			ChatIcons.spinner(g, fixedWidth / 2f, top + maxH / 2f, px(12), time, theme.muted);
		}
		g.setFont(smallBoldFont);
		FontMetrics fm = g.getFontMetrics();
		String name = item.name;
		if (entry != null && entry.isReady()) {
			name += "  ·  " + entry.naturalWidth + "×" + entry.naturalHeight;
		}
		float buttonSize = px(32);
		lightboxClose = new Rect(fixedWidth - px(14) - buttonSize, px(12), buttonSize, buttonSize);
		lightboxOpen = new Rect(lightboxClose.x - buttonSize - px(6), px(12), buttonSize, buttonSize);
		g.setColor(theme.assistantText);
		g.drawString(ellipsize(name, fm, lightboxOpen.x - px(30)), px(18), px(12) + (buttonSize - fm.getHeight()) / 2f + fm.getAscent());
		drawIconButton(g, lightboxOpen, ChatIcons.EXTERNAL, px(16), false);
		drawIconButton(g, lightboxClose, ChatIcons.CLOSE, px(16), false);
		if (lightboxItems.size() > 1) {
			float navSize = px(40);
			lightboxPrev = new Rect(px(10), top + maxH / 2f - navSize / 2f, navSize, navSize);
			lightboxNext = new Rect(fixedWidth - px(10) - navSize, top + maxH / 2f - navSize / 2f, navSize, navSize);
			for (Rect rect : new Rect[] { lightboxPrev, lightboxNext }) {
				boolean hovered = rect.contains(mouseX, mouseY);
				g.setColor(hovered ? new Color(0x2A2A2A) : new Color(0x1A1A1A));
				g.fill(new java.awt.geom.Ellipse2D.Float(rect.x, rect.y, rect.w, rect.h));
			}
			float icon = px(18);
			ChatIcons.draw(g, ChatIcons.CHEVRON_LEFT, lightboxPrev.x + (navSize - icon) / 2f, lightboxPrev.y + (navSize - icon) / 2f,
					icon, Color.WHITE);
			ChatIcons.draw(g, ChatIcons.CHEVRON_RIGHT, lightboxNext.x + (navSize - icon) / 2f, lightboxNext.y + (navSize - icon) / 2f,
					icon, Color.WHITE);
			g.setFont(smallFont);
			FontMetrics small = g.getFontMetrics();
			String counter = (lightboxIndex + 1) + " / " + lightboxItems.size();
			g.setColor(theme.muted);
			g.drawString(counter, fixedWidth / 2f - small.stringWidth(counter) / 2f,
					fixedHeight - bottom / 2f - small.getHeight() / 2f + small.getAscent());
		} else {
			lightboxPrev = lightboxNext = null;
		}
	}

	// ------------------------------------------------------------------ think

	@Override
	public void think(Float delta) {
		if (active == null) {
			// Display's constructor registers this display before ours has run.
			return;
		}
		synchronized (lock) {
			if (destroyed) {
				return;
			}
			float dt = delta == null ? 0f : Math.max(0f, Math.min(delta, 0.25f));
			time += dt;
			long now = System.currentTimeMillis();

			if (autoRefreshEnabled && now - lastRefresh >= refreshInterval) {
				lastRefresh = now;
				pollChanges();
			}

			cursorBlink += dt;
			if (cursorBlink >= 0.53f) {
				cursorBlink = 0f;
				cursorVisible = !cursorVisible;
			}
			for (MessageView view : views) {
				if (view.enter < 1f) {
					view.enter = Math.min(1f, view.enter + dt * 4.5f);
				}
				if (view.revealed >= 0) {
					float target = view.content.text.length();
					float remaining = target - view.revealed;
					if (remaining <= 0.5f) {
						// Stay "caught up" while streaming so the next chunk animates in too.
						view.revealed = active.awaiting && isLastView(view) ? target : -1f;
					} else {
						float speed = Math.max(90f, remaining * 5f);
						view.revealed = Math.min(target, view.revealed + speed * dt);
					}
				}
			}

			float smoothing = Math.min(1f, dt * 14f);
			if (!draggingScrollbar) {
				scrollY += (targetScrollY - scrollY) * smoothing;
				if (Math.abs(targetScrollY - scrollY) < 0.5f) {
					scrollY = targetScrollY;
				}
			}
			boolean scrollbarWanted = draggingScrollbar || now - lastScrollActivity < 900
					|| (mouseX >= fixedWidth - px(24) && inViewport(mouseX, mouseY) && isHovered());
			scrollbarAlpha += ((scrollbarWanted ? 1f : 0f) - scrollbarAlpha) * Math.min(1f, dt * 10f);

			if (copiedCode != null && now - copiedCodeTime > 1600) {
				copiedCode = null;
			}
			if (copiedMessage != null && now - copiedMessageTime > 1600) {
				copiedMessage = null;
			}
			if (dropHover && now - dropHoverTime > 450) {
				dropHover = false;
			}

			Vector2D local = toLocal(getCamera().getWorldMouse());
			mouseX = (float) local.x;
			mouseY = (float) local.y;
			convertTypedFileDrop();
			updateDrags(now);
			updateHover();
			tickPlayers(dt);
			flushChangeNotifications(now);
			flushPersistence(false);
			publishedChatlog = active.session.getChatlog();
		}
	}

	private boolean isLastView(MessageView view) {
		return !views.isEmpty() && views.get(views.size() - 1) == view;
	}

	private void pollChanges() {
		JSONArray log = active.session.getChatlog();
		boolean changed = log != active.observedLog || safeLength(log) != active.observedLength;
		if (!changed) {
			for (MessageView view : views) {
				if (!view.echo && view.signatureChanged()) {
					changed = true;
					break;
				}
			}
		}
		if (changed) {
			syncViews();
			active.session.touch();
		}
		for (SessionState state : sessions) {
			if (state != active && (state.awaiting || state.pending != null)) {
				observe(state);
			}
		}
		if (routing != null && routing != active && !sessions.contains(routing)) {
			observe(routing);
		}
	}

	private static int safeLength(JSONArray log) {
		try {
			return log.length();
		} catch (Exception e) {
			return -1;
		}
	}

	private void updateDrags(long now) {
		if (selecting) {
			SelPos pos = selectionPositionAt(mouseX, mouseY);
			if (pos != null) {
				selectionFocus = pos;
			}
			float edge = px(28);
			if (mouseY < viewportY + edge) {
				active.pinned = false;
				targetScrollY = Math.max(0, targetScrollY - (viewportY + edge - mouseY) * 0.6f);
				lastScrollActivity = now;
			} else if (mouseY > viewportY + viewportH - edge) {
				targetScrollY = Math.min(maxScroll(), targetScrollY + (mouseY - (viewportY + viewportH - edge)) * 0.6f);
				lastScrollActivity = now;
			}
		}
		if (composerDragging && composerMetrics != null) {
			composer.setCaret(composerIndexAt(mouseX, mouseY), true);
			cursorVisible = true;
			cursorBlink = 0;
		}
		if (draggingScrollbar) {
			float max = maxScroll();
			float trackTop = viewportY + px(4);
			float trackH = viewportH - px(8);
			float thumbH = Math.max(px(28), trackH * viewportH / Math.max(1, contentHeight));
			float ratio = (mouseY - scrollbarGrab - trackTop) / Math.max(1, trackH - thumbH);
			scrollY = targetScrollY = Math.max(0, Math.min(max, ratio * max));
			active.pinned = scrollY >= max - 1;
			lastScrollActivity = now;
		}
		if (draggingTab != null && !tabRects.isEmpty()) {
			float tabW = tabRects.get(0).w + px(4);
			int from = sessions.indexOf(draggingTab);
			float center = mouseX - tabDragOffset + tabW / 2f - tabAreaX + tabScroll;
			int to = Math.max(0, Math.min(sessions.size() - 1, (int) Math.floor(center / tabW)));
			if (from >= 0 && to != from) {
				sessions.remove(from);
				sessions.add(to, draggingTab);
				markDirty();
			}
		}
	}

	private void updateHover() {
		String link = null;
		MessageView hovered = null;
		Cursor cursor = DEFAULT_CURSOR;
		String tip = "";
		if (isHovered() && inside(mouseX, mouseY) && lightboxIndex < 0) {
			if (mouseY < tabBarHeight) {
				for (Rect rect : tabRects) {
					if (rect.contains(mouseX, mouseY)) {
						cursor = HAND_CURSOR;
						tip = ((SessionState) rect.data).session.getTitle();
					}
				}
				if ((newTabButton != null && newTabButton.contains(mouseX, mouseY))) {
					cursor = HAND_CURSOR;
					tip = "New chat";
				} else if (menuButton != null && menuButton.contains(mouseX, mouseY)) {
					cursor = HAND_CURSOR;
					tip = "Chat options";
				}
			} else if (previewHeight > 0 && mouseY >= previewTop && mouseY < composerY) {
				for (Rect chip : draftChips) {
					if (chip.contains(mouseX, mouseY)) {
						cursor = HAND_CURSOR;
						ChatAttachment attachment = (ChatAttachment) chip.data;
						tip = chipRemoveRect(chip).contains(mouseX, mouseY) ? "Remove attachment" : attachment.source;
					}
				}
			} else if (mouseY >= composerY && mouseY <= composerY + composerH && mouseX >= composerX
					&& mouseX <= composerX + composerW) {
				cursor = TEXT_CURSOR;
				if (sendButton.contains(mouseX, mouseY)) {
					cursor = HAND_CURSOR;
					tip = active.awaiting ? "Stop generating" : "Send message";
				} else if (attachButton != null && attachButton.contains(mouseX, mouseY)) {
					cursor = HAND_CURSOR;
					tip = "Attach files";
				} else {
					if (editCancelButton != null && editCancelButton.contains(mouseX, mouseY)) {
						cursor = HAND_CURSOR;
						tip = "Cancel editing";
					}
				}
			} else if (inViewport(mouseX, mouseY)) {
				if (showJumpButton() && jumpButtonRect().contains(mouseX, mouseY)) {
					cursor = HAND_CURSOR;
					tip = "Scroll to latest";
				} else {
					Hit hit = hitTest(mouseX, mouseY);
					hovered = hit.view != null ? hit.view : viewAtContentY(toContentY(mouseY));
					switch (hit.kind) {
					case HIT_LINK:
						link = hit.link;
						cursor = HAND_CURSOR;
						tip = ChatMedia.abbreviate(hit.link);
						break;
					case HIT_ACTION:
						cursor = HAND_CURSOR;
						tip = actionLabel(hit.action);
						break;
					case HIT_COPY_CODE:
					case HIT_TOGGLE:
					case HIT_BODY_IMAGE:
						cursor = HAND_CURSOR;
						break;
					case HIT_MEDIA:
						cursor = HAND_CURSOR;
						tip = hit.media.attachment.name;
						break;
					case HIT_PLAYER:
						cursor = DEFAULT_CURSOR;
						break;
					case HIT_TEXT:
						cursor = TEXT_CURSOR;
						break;
					default:
						break;
					}
				}
			}
		} else if (lightboxIndex >= 0 && isHovered()) {
			cursor = DEFAULT_CURSOR;
			for (Rect rect : new Rect[] { lightboxClose, lightboxOpen, lightboxPrev, lightboxNext }) {
				if (rect != null && rect.contains(mouseX, mouseY)) {
					cursor = HAND_CURSOR;
				}
			}
		}
		if (selecting) {
			cursor = TEXT_CURSOR;
		}
		hoverLink = link;
		if (!selecting) {
			hoverView = hovered;
		}
		hoverCursor = cursor;
		if (!tip.equals(tooltip)) {
			tooltip = tip;
			tooltipTimer = 0;
		}
	}

	private String actionLabel(int action) {
		switch (action) {
		case ACTION_COPY:
			return "Copy";
		case ACTION_EDIT:
			return "Edit message";
		case ACTION_RETRY:
			return "Regenerate response";
		case ACTION_DELETE:
			return "Delete message";
		default:
			return "";
		}
	}

	private void tickPlayers(float dt) {
		float top = scrollY - px(400);
		float bottom = scrollY + viewportH + px(400);
		for (MessageView view : views) {
			for (MediaView mv : view.media) {
				if (!mv.wantsPlayer()) {
					continue;
				}
				boolean visible = mv.y + mv.h >= top && mv.y <= bottom && !view.hidden && mv.w > 0;
				if (visible) {
					ensurePlayer(mv);
				}
				NeoVideoPlayer player = mv.player;
				if (player != null) {
					syncPlayerBounds(mv, mv.x, toScreenY(mv.y));
					if (visible) {
						try {
							player.think(dt);
						} catch (Exception ignored) {
						}
					} else if (player.isPlaying()) {
						player.pause();
					}
				}
			}
		}
	}

	private void ensurePlayer(MediaView mv) {
		if (mv.hasPlayer() || mv.playerLoading || mv.playerError != null || mv.disposed) {
			return;
		}
		mv.playerLoading = true;
		ChatMedia.runAsync(() -> {
			try {
				File file = ChatMedia.materialize(mv.attachment.source);
				if (file == null || !file.isFile()) {
					throw new IOException("file not found");
				}
				if (mv.attachment.isAudio()) {
					ChatAudioPlayer audio = new ChatAudioPlayer(file);
					synchronized (lock) {
						if (mv.disposed || destroyed) {
							return;
						}
						mv.audio = audio;
					}
					audio.load();
					return;
				}
				NeoVideoPlayer player = new NeoVideoPlayer(getCamera(), file.getAbsolutePath());
				player.detach();
				player.setLooping(false);
				player.setAudioEnabled(true);
				synchronized (lock) {
					if (mv.disposed || destroyed) {
						player.destroy();
					} else {
						mv.player = player;
					}
				}
			} catch (Throwable t) {
				mv.playerError = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
			} finally {
				mv.playerLoading = false;
			}
		});
	}

	// ------------------------------------------------------------------ hit testing

	private MessageView viewAtContentY(float contentY) {
		for (MessageView view : views) {
			if (!view.hidden && contentY >= view.top - px(9) && contentY <= view.top + view.height + px(9)) {
				return view;
			}
		}
		return null;
	}

	private Hit hitTest(float x, float y) {
		Hit hit = new Hit();
		if (!inViewport(x, y)) {
			return hit;
		}
		float contentY = toContentY(y);
		List<MessageView> list = views;
		for (int i = 0; i < list.size(); i++) {
			MessageView view = list.get(i);
			if (view.hidden || contentY < view.top - px(9) || contentY > view.top + view.height + px(9)) {
				continue;
			}
			hit.view = view;
			hit.viewIndex = i;
			boolean actionsVisible = view == hoverView || isLastAssistant(view) || copiedMessage == view;
			for (Rect action : view.actions) {
				if (actionsVisible && action.contains(x, contentY)) {
					hit.kind = HIT_ACTION;
					hit.action = (Integer) action.data;
					return hit;
				}
			}
			if (view.toggle != null && view.toggle.contains(x, contentY)) {
				hit.kind = HIT_TOGGLE;
				return hit;
			}
			for (MediaView mv : view.media) {
				if (mv.contains(x, contentY)) {
					hit.media = mv;
					hit.kind = mv.hasPlayer() ? HIT_PLAYER : HIT_MEDIA;
					return hit;
				}
			}
			if (view.reasoningExpanded && view.reasoningLayout != null && view.reasoningY >= 0) {
				float ry = view.reasoningY + px(34);
				String link = view.reasoningLayout.linkAt(x - columnX - px(16), contentY - ry);
				if (link != null) {
					hit.kind = HIT_LINK;
					hit.link = link;
					return hit;
				}
			}
			ChatTextLayout body = view.body;
			if (body != null) {
				float bx = x - view.bodyX;
				float by = contentY - view.bodyY;
				ChatTextLayout.CodeRegion code = body.copyButtonAt(bx, by);
				if (code != null) {
					hit.kind = HIT_COPY_CODE;
					hit.code = code;
					return hit;
				}
				ChatTextLayout.ImageRegion image = body.imageAt(bx, by);
				if (image != null) {
					hit.kind = HIT_BODY_IMAGE;
					hit.image = image;
					return hit;
				}
				String link = body.linkAt(bx, by);
				if (link != null) {
					hit.kind = HIT_LINK;
					hit.link = link;
					hit.offset = body.offsetAt(bx, by);
					return hit;
				}
				boolean inBody = by >= -px(4) && by <= body.getHeight() + px(4) && bx >= -px(8)
						&& bx <= body.getWidth() + px(8);
				if (inBody) {
					hit.kind = HIT_TEXT;
					hit.offset = body.offsetAt(bx, by);
					return hit;
				}
			}
			return hit;
		}
		return hit;
	}

	/** Selection position for drag-selecting across messages. */
	private SelPos selectionPositionAt(float x, float y) {
		List<MessageView> list = views;
		if (list.isEmpty()) {
			return null;
		}
		float contentY = toContentY(Math.max(viewportY, Math.min(viewportY + viewportH, y)));
		if (y < viewportY) {
			contentY = toContentY(viewportY) - 1;
		}
		int best = -1;
		for (int i = 0; i < list.size(); i++) {
			MessageView view = list.get(i);
			if (view.hidden || view.body == null) {
				continue;
			}
			if (contentY >= view.top - px(9)) {
				best = i;
			}
		}
		if (best < 0) {
			for (int i = 0; i < list.size(); i++) {
				if (!list.get(i).hidden && list.get(i).body != null) {
					return new SelPos(i, 0);
				}
			}
			return null;
		}
		MessageView view = list.get(best);
		ChatTextLayout body = view.body;
		float by = contentY - view.bodyY;
		if (by < 0) {
			return new SelPos(best, 0);
		}
		if (by > body.getHeight()) {
			return new SelPos(best, body.getPlainLength());
		}
		return new SelPos(best, body.offsetAt(x - view.bodyX, by));
	}

	private int[] selectionRangeFor(int viewIndex, ChatTextLayout layout) {
		if (!hasTextSelection()) {
			return null;
		}
		SelPos a = selectionAnchor.compareTo(selectionFocus) <= 0 ? selectionAnchor : selectionFocus;
		SelPos b = a == selectionAnchor ? selectionFocus : selectionAnchor;
		if (viewIndex < a.view || viewIndex > b.view) {
			return null;
		}
		if (viewIndex >= views.size() || views.get(viewIndex).body != layout) {
			return null;
		}
		int start = viewIndex == a.view ? a.offset : 0;
		int end = viewIndex == b.view ? b.offset : layout.getPlainLength();
		return start < end ? new int[] { start, end } : null;
	}

	private boolean hasTextSelection() {
		return selectionAnchor != null && selectionFocus != null && selectionAnchor.compareTo(selectionFocus) != 0;
	}

	private void clearTextSelection() {
		selectionAnchor = null;
		selectionFocus = null;
		selecting = false;
	}

	private String selectedText() {
		if (!hasTextSelection()) {
			return "";
		}
		SelPos a = selectionAnchor.compareTo(selectionFocus) <= 0 ? selectionAnchor : selectionFocus;
		SelPos b = a == selectionAnchor ? selectionFocus : selectionAnchor;
		StringBuilder sb = new StringBuilder();
		for (int i = a.view; i <= b.view && i < views.size(); i++) {
			ChatTextLayout body = views.get(i).body;
			if (body == null) {
				continue;
			}
			int start = i == a.view ? a.offset : 0;
			int end = i == b.view ? b.offset : body.getPlainLength();
			if (end <= start) {
				continue;
			}
			if (sb.length() > 0) {
				sb.append("\n\n");
			}
			sb.append(body.substring(start, end));
		}
		return sb.toString();
	}

	private void selectAllText() {
		int first = -1;
		int last = -1;
		for (int i = 0; i < views.size(); i++) {
			if (views.get(i).body != null) {
				if (first < 0) {
					first = i;
				}
				last = i;
			}
		}
		if (first < 0) {
			return;
		}
		selectionAnchor = new SelPos(first, 0);
		selectionFocus = new SelPos(last, views.get(last).body.getPlainLength());
	}

	private int composerIndexAt(float x, float y) {
		int line = composerScrollLine + (int) Math.floor((y - composerTextY) / Math.max(1, composerLineHeight));
		return composer.indexAt(line, x - composerTextX);
	}

	// ------------------------------------------------------------------ mouse

	private static boolean isLeft(ButtonType button) {
		return button != null && button.name().endsWith("_LEFT") || button == ButtonType.LEFT;
	}

	private static boolean hasShift(ButtonType button) {
		return button != null && button.name().contains("SHIFT");
	}

	private static boolean hasShortcut(ButtonType button) {
		return button != null && button.name().contains("CTRL");
	}

	@Override
	public void onMouseDown(Vector2D mouse, ButtonType button) {
		synchronized (lock) {
			if (!isEnabled() || destroyed) {
				return;
			}
			Vector2D local = toLocal(mouse);
			float x = (float) local.x;
			float y = (float) local.y;
			mouseX = x;
			mouseY = y;
			if (!inside(x, y) || !isHovered()) {
				if (renaming != null) {
					commitRename();
				}
				return;
			}
			long now = System.currentTimeMillis();
			if (isLeft(button)) {
				if (now - lastClickTime < 450 && Math.abs(x - lastClickX) < 5 && Math.abs(y - lastClickY) < 5) {
					clickCount++;
				} else {
					clickCount = 1;
				}
				lastClickTime = now;
				lastClickX = x;
				lastClickY = y;
			}
			pressKind = PRESS_NONE;
			pressTarget = null;
			pressX = x;
			pressY = y;

			if (lightboxIndex >= 0) {
				handleLightboxPress(x, y, button);
				return;
			}
			if (button == ButtonType.MIDDLE) {
				Rect tab = tabAt(x, y);
				if (tab != null) {
					closeSession((SessionState) tab.data);
				}
				return;
			}
			if (!isLeft(button)) {
				return;
			}
			if (y < tabBarHeight) {
				handleTabBarPress(x, y);
				return;
			}
			if (renaming != null) {
				commitRename();
			}
			if (previewHeight > 0 && y >= previewTop && y < composerY) {
				for (Rect chip : draftChips) {
					if (chipRemoveRect(chip).contains(x, y)) {
						removeDraftItem((ChatAttachment) chip.data);
						return;
					}
					if (chip.contains(x, y)) {
						pressKind = PRESS_DRAFT_ATTACHMENT;
						pressTarget = chip.data;
						return;
					}
				}
				return;
			}
			if (x >= composerX && x <= composerX + composerW && y >= composerY && y <= composerY + composerH) {
				handleComposerPress(x, y, button);
				return;
			}
			composerFocused = false;
			if (showJumpButton() && jumpButtonRect().contains(x, y)) {
				active.pinned = true;
				targetScrollY = maxScroll();
				return;
			}
			if (maxScroll() > 0 && x >= fixedWidth - px(16) && inViewport(x, y)) {
				startScrollbarDrag(y);
				return;
			}
			if (!inViewport(x, y)) {
				return;
			}
			handleTranscriptPress(mouse, x, y, button);
		}
	}

	private void handleTabBarPress(float x, float y) {
		if (menuButton != null && menuButton.contains(x, y)) {
			Point screen = graphicsPanel.getMousePosition();
			if (screen != null) {
				showContextMenu(screen.x, screen.y, true);
			}
			return;
		}
		if (newTabButton != null && newTabButton.contains(x, y)) {
			newSession();
			return;
		}
		Rect tab = tabAt(x, y);
		if (tab == null) {
			if (renaming != null) {
				commitRename();
			}
			return;
		}
		SessionState state = (SessionState) tab.data;
		if (renaming == state) {
			return;
		}
		if (renaming != null) {
			commitRename();
		}
		if (tabCloseRect(tab).contains(x, y) && (state == active || tab.contains(x, y))) {
			closeSession(state);
			return;
		}
		if (clickCount >= 2 && state == active) {
			startRename(state);
			return;
		}
		activate(state);
		draggingTab = state;
		tabDragOffset = x - tab.x;
		pressKind = PRESS_TAB;
	}

	private Rect tabAt(float x, float y) {
		if (y > tabBarHeight || x < tabAreaX - 2 || x > tabAreaX + tabAreaW + px(40)) {
			return null;
		}
		for (Rect rect : tabRects) {
			if (rect.contains(x, y)) {
				return rect;
			}
		}
		return null;
	}

	private void handleComposerPress(float x, float y, ButtonType button) {
		composerFocused = true;
		clearTextSelection();
		if (sendButton.contains(x, y)) {
			if (active.awaiting) {
				stopActive();
			} else {
				submitComposer();
			}
			return;
		}
		if (attachButton != null && attachButton.contains(x, y)) {
			openFileChooser();
			return;
		}
		if (editCancelButton != null && editCancelButton.contains(x, y)) {
			cancelEdit();
			return;
		}
		if (y >= composerTextY - px(6)) {
			int index = composerIndexAt(x, y);
			if (clickCount == 2) {
				composer.selectWordAt(index);
			} else if (clickCount >= 3) {
				composer.selectLineAt(index);
			} else {
				composer.setCaret(index, hasShift(button));
				composerDragging = true;
			}
		}
		cursorVisible = true;
		cursorBlink = 0;
	}

	private void startScrollbarDrag(float y) {
		float max = maxScroll();
		float trackTop = viewportY + px(4);
		float trackH = viewportH - px(8);
		float thumbH = Math.max(px(28), trackH * viewportH / Math.max(1, contentHeight));
		float thumbY = trackTop + (trackH - thumbH) * (scrollY / Math.max(1, max));
		if (y >= thumbY && y <= thumbY + thumbH) {
			scrollbarGrab = y - thumbY;
		} else {
			scrollbarGrab = thumbH / 2f;
		}
		draggingScrollbar = true;
		active.pinned = false;
	}

	private void handleTranscriptPress(Vector2D mouse, float x, float y, ButtonType button) {
		Hit hit = hitTest(x, y);
		boolean shortcut = hasShortcut(button);
		boolean shift = hasShift(button);
		switch (hit.kind) {
		case HIT_ACTION:
			performAction(hit.view, hit.action);
			return;
		case HIT_COPY_CODE:
			copyToClipboard(hit.code.code);
			copiedCode = hit.code.code;
			copiedCodeTime = System.currentTimeMillis();
			return;
		case HIT_TOGGLE:
			if (hit.view.isCollapsibleCard()) {
				hit.view.expanded = !hit.view.expanded;
			} else {
				hit.view.reasoningExpanded = !hit.view.reasoningExpanded;
				hit.view.reasoningToggled = true;
			}
			return;
		case HIT_PLAYER:
			if (hit.media.audio != null) {
				hit.media.audio.click(x, y, hit.media.x, toScreenY(hit.media.y), hit.media.w, hit.media.h,
						smallMetrics);
				return;
			}
			pressedPlayer = hit.media;
			syncPlayerBounds(hit.media, hit.media.x, toScreenY(hit.media.y));
			hit.media.player.onMouseDown(mouse, ButtonType.LEFT);
			return;
		case HIT_MEDIA:
			pressKind = PRESS_MEDIA;
			pressTarget = hit.media;
			return;
		case HIT_BODY_IMAGE:
			pressKind = PRESS_BODY_IMAGE;
			pressTarget = hit.image.url;
			return;
		case HIT_LINK:
			pressKind = PRESS_LINK;
			pressTarget = hit.link;
			break;
		default:
			break;
		}
		if (shortcut && hit.view != null && !hit.view.echo) {
			int index = hit.view.index;
			if (shift && messageSelectionAnchor >= 0) {
				for (int i = Math.min(messageSelectionAnchor, index); i <= Math.max(messageSelectionAnchor, index); i++) {
					selectedMessages.add(i);
				}
			} else if (!selectedMessages.remove(index)) {
				selectedMessages.add(index);
				messageSelectionAnchor = index;
			}
			notifySelectionChanged();
			return;
		}
		if (!selectedMessages.isEmpty()) {
			selectedMessages.clear();
			notifySelectionChanged();
		}
		if (hit.view == null || hit.view.body == null || hit.offset < 0) {
			if (!shift) {
				clearTextSelection();
			}
			SelPos pos = selectionPositionAt(x, y);
			if (pos != null && !shift) {
				selectionAnchor = selectionFocus = pos;
				selecting = true;
			}
			return;
		}
		SelPos pos = new SelPos(hit.viewIndex, hit.offset);
		if (clickCount == 2) {
			int[] word = hit.view.body.wordAt(hit.offset);
			selectionAnchor = new SelPos(hit.viewIndex, word[0]);
			selectionFocus = new SelPos(hit.viewIndex, word[1]);
			return;
		}
		if (clickCount >= 3) {
			int[] line = hit.view.body.lineAt(hit.offset);
			selectionAnchor = new SelPos(hit.viewIndex, line[0]);
			selectionFocus = new SelPos(hit.viewIndex, line[1]);
			return;
		}
		if (shift && selectionAnchor != null) {
			selectionFocus = pos;
		} else {
			selectionAnchor = selectionFocus = pos;
		}
		selecting = true;
	}

	private void handleLightboxPress(float x, float y, ButtonType button) {
		if (lightboxClose != null && lightboxClose.contains(x, y)) {
			closeLightbox();
		} else if (lightboxOpen != null && lightboxOpen.contains(x, y)) {
			ChatMedia.open(lightboxItems.get(lightboxIndex).source);
		} else if (lightboxPrev != null && lightboxPrev.contains(x, y)) {
			stepLightbox(-1);
		} else if (lightboxNext != null && lightboxNext.contains(x, y)) {
			stepLightbox(1);
		} else if (isLeft(button)) {
			closeLightbox();
		}
	}

	@Override
	public void onMouseUp(Vector2D mouse, ButtonType button) {
		synchronized (lock) {
			Vector2D local = toLocal(mouse);
			float x = (float) local.x;
			float y = (float) local.y;
			if (pressedPlayer != null) {
				MediaView mv = pressedPlayer;
				pressedPlayer = null;
				if (mv.player != null) {
					syncPlayerBounds(mv, mv.x, toScreenY(mv.y));
					mv.player.onMouseUp(mouse, ButtonType.LEFT);
				}
			}
			boolean click = Math.abs(x - pressX) < 5 && Math.abs(y - pressY) < 5;
			if (click && pressKind != PRESS_NONE && isLeft(button)) {
				switch (pressKind) {
				case PRESS_LINK:
					clearTextSelection();
					ChatMedia.open((String) pressTarget);
					break;
				case PRESS_MEDIA: {
					MediaView mv = (MediaView) pressTarget;
					if (mv.attachment.isImage()) {
						openLightbox(mv.attachment.source);
					} else {
						ChatMedia.open(mv.attachment.source);
					}
					break;
				}
				case PRESS_BODY_IMAGE:
					openLightbox((String) pressTarget);
					break;
				case PRESS_DRAFT_ATTACHMENT: {
					ChatAttachment attachment = (ChatAttachment) pressTarget;
					if (attachment.isImage()) {
						lightboxItems = Collections.singletonList(attachment);
						lightboxIndex = 0;
					} else {
						ChatMedia.open(attachment.source);
					}
					break;
				}
				default:
					break;
				}
			}
			pressKind = PRESS_NONE;
			pressTarget = null;
			selecting = false;
			composerDragging = false;
			if (draggingScrollbar) {
				draggingScrollbar = false;
			}
			if (draggingTab != null) {
				draggingTab = null;
				ensureActiveTabVisible();
			}
		}
	}

	@Override
	public void onScroll(Vector2D mouse, int amount) {
		synchronized (lock) {
			if (!isHovered() || destroyed) {
				return;
			}
			Vector2D local = toLocal(mouse);
			float x = (float) local.x;
			float y = (float) local.y;
			if (!inside(x, y) || lightboxIndex >= 0) {
				return;
			}
			if (y < tabBarHeight && showTabs) {
				tabScroll = Math.max(0, Math.min(Math.max(0, tabContentWidth - tabAreaW), tabScroll - amount * px(40)));
				return;
			}
			if (previewHeight > 0 && y >= previewTop && y < composerY) {
				previewScroll -= amount * px(48);
				return;
			}
			if (y >= composerY && y <= composerY + composerH) {
				int lines = composer.getLines().size();
				composerScrollLine = Math.max(0, Math.min(lines - composerVisibleLines, composerScrollLine - amount));
				return;
			}
			float max = maxScroll();
			targetScrollY = Math.max(0, Math.min(max, targetScrollY - amount * px(48)));
			if (amount > 0) {
				active.pinned = false;
			}
			if (targetScrollY >= max - 2) {
				active.pinned = true;
			}
			lastScrollActivity = System.currentTimeMillis();
		}
	}

	@Override
	public void onFocus() {
		synchronized (lock) {
			cursorVisible = true;
			cursorBlink = 0;
		}
	}

	@Override
	public void onBlur() {
		synchronized (lock) {
			if (renaming != null) {
				commitRename();
			}
		}
	}

	// ------------------------------------------------------------------ actions

	private void performAction(MessageView view, int action) {
		switch (action) {
		case ACTION_COPY:
			copyToClipboard(view.content.text.isBlank() && !view.content.media.isEmpty()
					? view.content.media.get(0).source
					: view.content.text);
			copiedMessage = view;
			copiedMessageTime = System.currentTimeMillis();
			break;
		case ACTION_EDIT:
			startEdit(view);
			break;
		case ACTION_RETRY:
			regenerate(view);
			break;
		case ACTION_DELETE:
			if (!view.echo) {
				deleteMessage(view.index);
			}
			break;
		default:
			break;
		}
	}

	private void startEdit(MessageView view) {
		if (view.echo || view.index < 0 || submissionListener == null) {
			return;
		}
		if (active.awaiting) {
			showToast("Wait for the response to finish before editing");
			return;
		}
		editingIndex = view.index;
		String text = view.content.text;
		active.draftAttachments.clear();
		List<String> tokens = new ArrayList<>();
		Map<String, String> badges = badgeMap(view);
		for (ChatAttachment attachment : view.content.media) {
			File local = ChatMedia.toLocalFile(attachment.source);
			if (local != null && local.exists()) {
				String path = local.getAbsolutePath();
				boolean placed = false;
				for (Map.Entry<String, String> badge : badges.entrySet()) {
					if (badge.getValue().equals(attachment.source) && text.contains(badge.getKey())) {
						text = text.replace(badge.getKey(), ChatComposer.token(path));
						placed = true;
					}
				}
				if (!placed) {
					tokens.add(path);
				}
			} else {
				active.draftAttachments.add(attachment);
			}
		}
		composer.setText(text);
		for (String path : tokens) {
			composer.insertToken(path);
		}
		composerFocused = true;
		takeFocus();
	}

	private void cancelEdit() {
		if (editingIndex >= 0) {
			editingIndex = -1;
			composer.clear();
			active.draftAttachments.clear();
		}
	}

	private void regenerate(MessageView assistant) {
		if (active.awaiting || submissionListener == null) {
			return;
		}
		JSONArray log = active.session.getChatlog();
		int userIndex = -1;
		for (int i = Math.min(assistant.index, log.length()) - 1; i >= 0; i--) {
			JSONObject message = log.optJSONObject(i);
			if (message != null && "user".equalsIgnoreCase(message.optString("role"))) {
				userIndex = i;
				break;
			}
		}
		if (userIndex < 0) {
			showToast("Nothing to regenerate");
			return;
		}
		ChatMessageContent user = ChatMessageContent.parse(log.optJSONObject(userIndex));
		List<ChatAttachment> attachments = new ArrayList<>();
		for (ChatAttachment attachment : user.media) {
			attachments.add(materializedAttachment(attachment));
		}
		submit(active, user.text, attachments, userIndex, true);
	}

	/** Converts embedded data URLs to files so regenerated messages can be sent again. */
	private ChatAttachment materializedAttachment(ChatAttachment attachment) {
		if (!ChatMedia.isDataUrl(attachment.source)) {
			return attachment;
		}
		try {
			File file = ChatMedia.materialize(attachment.source);
			return file != null ? ChatAttachment.fromFile(file).withRef(attachment.ref) : attachment;
		} catch (IOException e) {
			return attachment;
		}
	}

	private void openLightbox(String source) {
		List<ChatAttachment> items = new ArrayList<>();
		int index = 0;
		for (MessageView view : views) {
			for (MediaView mv : view.media) {
				if (mv.attachment.isImage() && !items.contains(mv.attachment)) {
					if (mv.attachment.source.equals(source)) {
						index = items.size();
					}
					items.add(mv.attachment);
				}
			}
			if (view.body != null) {
				for (ChatTextLayout.ImageRegion region : view.body.images) {
					ChatAttachment attachment = new ChatAttachment(region.url, region.alt.isBlank() ? null : region.alt,
							ChatMedia.Kind.IMAGE, null, -1);
					if (!items.contains(attachment)) {
						if (region.url.equals(source)) {
							index = items.size();
						}
						items.add(attachment);
					}
				}
			}
		}
		if (items.isEmpty()) {
			items.add(ChatAttachment.fromSource(source));
		}
		lightboxItems = items;
		lightboxIndex = Math.max(0, Math.min(index, items.size() - 1));
		clearTextSelection();
	}

	private void closeLightbox() {
		lightboxIndex = -1;
		lightboxItems = Collections.emptyList();
	}

	private void stepLightbox(int direction) {
		if (lightboxItems.isEmpty()) {
			return;
		}
		lightboxIndex = Math.floorMod(lightboxIndex + direction, lightboxItems.size());
	}

	private void showToast(String message) {
		toast = message;
		toastTime = System.currentTimeMillis();
	}

	private void copyToClipboard(String text) {
		try {
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			clipboard.setContents(new StringSelection(text == null ? "" : text), null);
		} catch (Exception e) {
			showToast("Clipboard unavailable");
		}
	}

	private void copySelection() {
		if (hasTextSelection()) {
			copyToClipboard(selectedText());
			showToast("Copied");
			return;
		}
		if (!selectedMessages.isEmpty()) {
			copyToClipboard(transcript(new ArrayList<>(selectedMessages)));
			showToast("Copied " + selectedMessages.size() + (selectedMessages.size() == 1 ? " message" : " messages"));
		}
	}

	private String transcript(List<Integer> indices) {
		StringBuilder sb = new StringBuilder();
		JSONArray log = active.session.getChatlog();
		for (int index : indices) {
			JSONObject message = log.optJSONObject(index);
			if (message == null) {
				continue;
			}
			ChatMessageContent content = ChatMessageContent.parse(message);
			if (sb.length() > 0) {
				sb.append("\n\n");
			}
			sb.append(content.role.toUpperCase()).append(": ").append(content.text);
		}
		return sb.toString();
	}

	private String exportMarkdown(SessionState state) {
		StringBuilder sb = new StringBuilder();
		sb.append("# ").append(state.session.getTitle()).append("\n\n");
		JSONArray log = state.session.getChatlog();
		for (int i = 0; i < log.length(); i++) {
			JSONObject message = log.optJSONObject(i);
			if (message == null) {
				continue;
			}
			ChatMessageContent content = ChatMessageContent.parse(message);
			String role = content.role.isEmpty() ? "assistant" : content.role;
			sb.append("### ").append(Character.toUpperCase(role.charAt(0))).append(role.substring(1)).append("\n\n");
			if (!content.reasoning.isBlank()) {
				sb.append("> ").append(content.reasoning.replace("\n", "\n> ")).append("\n\n");
			}
			for (ChatAttachment attachment : content.media) {
				if (!ChatMedia.isDataUrl(attachment.source)) {
					sb.append(attachment.isImage() ? "![" + attachment.name + "](" + attachment.source + ")"
							: "[" + attachment.name + "](" + attachment.source + ")").append("\n\n");
				}
			}
			sb.append(content.text).append("\n\n");
		}
		return sb.toString();
	}

	private void notifySelectionChanged() {
		if (callback != null) {
			callback.onMessageSelect(selectedMessages.stream().mapToInt(Integer::intValue).toArray());
		}
	}

	private void startRename(SessionState state) {
		renaming = state;
		renameField.resetText(state.session.getTitle());
		renameField.selectAll();
		cursorVisible = true;
	}

	private void commitRename() {
		if (renaming == null) {
			return;
		}
		String value = renameField.getText().trim();
		if (!value.isEmpty()) {
			renaming.session.setTitle(value, true);
		}
		renaming = null;
		markDirty();
	}

	// ------------------------------------------------------------------ files & clipboard

	@Override
	public boolean onFilesDropped(List<File> files) {
		synchronized (lock) {
			dropHover = false;
			if (files == null || files.isEmpty() || destroyed) {
				return false;
			}
		}
		addAttachments(files);
		synchronized (lock) {
			if (attachmentsEnabled) {
				showToast(files.size() == 1 ? "Attached " + files.get(0).getName() : "Attached " + files.size() + " files");
			}
		}
		return true;
	}

	/** Shows the drop highlight; called repeatedly while a drag hovers the display. */
	@Override
	public boolean onFilesDragOver(List<File> files) {
		synchronized (lock) {
			dropHover = true;
			dropHoverTime = System.currentTimeMillis();
			return true;
		}
	}

	@Override
	public void onFilesDragExit() {
		synchronized (lock) {
			dropHover = false;
		}
	}

	private void openFileChooser() {
		SwingUtilities.invokeLater(() -> {
			try {
				Window window = SwingUtilities.getWindowAncestor(graphicsPanel);
				FileDialog dialog = window instanceof Frame ? new FileDialog((Frame) window, "Attach files", FileDialog.LOAD)
						: window instanceof Dialog ? new FileDialog((Dialog) window, "Attach files", FileDialog.LOAD)
								: new FileDialog((Frame) null, "Attach files", FileDialog.LOAD);
				dialog.setMultipleMode(true);
				dialog.setVisible(true);
				File[] files = dialog.getFiles();
				if (files != null && files.length > 0) {
					addAttachments(Arrays.asList(files));
				}
			} catch (Exception e) {
				System.err.println("ChatlogDisplay: file chooser failed: " + e.getMessage());
			}
		});
	}

	private void exportSession(SessionState state) {
		final String markdown;
		synchronized (lock) {
			markdown = exportMarkdown(state);
		}
		SwingUtilities.invokeLater(() -> {
			try {
				Window window = SwingUtilities.getWindowAncestor(graphicsPanel);
				FileDialog dialog = window instanceof Frame ? new FileDialog((Frame) window, "Export chat", FileDialog.SAVE)
						: new FileDialog((Frame) null, "Export chat", FileDialog.SAVE);
				String name = state.session.getTitle().replaceAll("[^A-Za-z0-9 _-]", "").trim();
				dialog.setFile((name.isEmpty() ? "chat" : name) + ".md");
				dialog.setVisible(true);
				if (dialog.getFile() != null) {
					File file = new File(dialog.getDirectory(), dialog.getFile());
					Files.write(file.toPath(), markdown.getBytes(StandardCharsets.UTF_8));
					synchronized (lock) {
						showToast("Exported to " + file.getName());
					}
				}
			} catch (Exception e) {
				synchronized (lock) {
					showToast("Export failed: " + e.getMessage());
				}
			}
		});
	}

	@SuppressWarnings("unchecked")
	private void pasteIntoComposer() {
		try {
			Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
			Transferable contents = clipboard.getContents(null);
			if (contents == null) {
				return;
			}
			if (attachmentsEnabled && contents.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
				List<File> files = (List<File>) contents.getTransferData(DataFlavor.javaFileListFlavor);
				if (files != null && !files.isEmpty()) {
					addAttachments(files);
					return;
				}
			}
			if (attachmentsEnabled && contents.isDataFlavorSupported(DataFlavor.imageFlavor)
					&& !contents.isDataFlavorSupported(DataFlavor.stringFlavor)) {
				Image image = (Image) contents.getTransferData(DataFlavor.imageFlavor);
				if (image != null) {
					BufferedImage buffered = new BufferedImage(Math.max(1, image.getWidth(null)),
							Math.max(1, image.getHeight(null)), BufferedImage.TYPE_INT_ARGB);
					Graphics2D g = buffered.createGraphics();
					g.drawImage(image, 0, 0, null);
					g.dispose();
					File file = ChatMedia.savePastedImage(buffered);
					addAttachments(Collections.singletonList(file));
					showToast("Pasted image attached");
					return;
				}
			}
			if (contents.isDataFlavorSupported(DataFlavor.stringFlavor)) {
				String text = (String) contents.getTransferData(DataFlavor.stringFlavor);
				if (text != null) {
					List<File> files = text.length() < 8000 ? filesFromText(text) : Collections.emptyList();
					if (!files.isEmpty()) {
						addAttachments(files);
					} else {
						composer.insert(text);
					}
				}
			}
		} catch (Exception e) {
			showToast("Paste failed");
		}
	}

	// ------------------------------------------------------------------ context menu

	@Override
	public void mouseClicked(MouseEvent e) {
		if (e.getButton() == MouseEvent.BUTTON3 && !popupShown) {
			showContextMenuIfHovered(e.getX(), e.getY());
		}
		popupShown = false;
	}

	@Override
	public void mousePressed(MouseEvent e) {
		if (e.isPopupTrigger() && e.getButton() != MouseEvent.BUTTON3) {
			popupShown = showContextMenuIfHovered(e.getX(), e.getY());
		}
	}

	@Override
	public void mouseReleased(MouseEvent e) {
	}

	private boolean showContextMenuIfHovered(int x, int y) {
		synchronized (lock) {
			if (!isHovered() || !isEnabled() || destroyed) {
				return false;
			}
			if (!inside(mouseX, mouseY)) {
				return false;
			}
		}
		showContextMenu(x, y, false);
		return true;
	}

	private void showContextMenu(int screenX, int screenY, boolean sessionMenuOnly) {
		JPopupMenu menu = new JPopupMenu();
		synchronized (lock) {
			if (lightboxIndex >= 0) {
				ChatAttachment item = lightboxItems.get(lightboxIndex);
				addItem(menu, "Open", () -> ChatMedia.open(item.source));
				addItem(menu, "Copy " + (ChatMedia.isUrl(item.source) ? "URL" : "Path"), () -> copyToClipboard(item.source));
				addItem(menu, "Close Viewer", this::closeLightbox);
				SwingUtilities.invokeLater(() -> menu.show(graphicsPanel, screenX, screenY));
				return;
			}
			if (!sessionMenuOnly) {
				Hit hit = mouseY < tabBarHeight || mouseY > composerY ? new Hit() : hitTest(mouseX, mouseY);
				Rect tab = tabAt(mouseX, mouseY);
				if (tab != null) {
					SessionState state = (SessionState) tab.data;
					addItem(menu, "Rename Chat…", () -> {
						activate(state);
						startRename(state);
					});
					addItem(menu, "Duplicate Chat", () -> duplicateSession(state));
					addItem(menu, "Export as Markdown…", () -> exportSession(state));
					menu.addSeparator();
					addItem(menu, "Close Chat", () -> closeSession(state));
					addItem(menu, "Close Other Chats", () -> {
						for (SessionState other : new ArrayList<>(sessions)) {
							if (other != state) {
								closeSession(other);
							}
						}
					});
					SwingUtilities.invokeLater(() -> menu.show(graphicsPanel, screenX, screenY));
					return;
				}
				if (hasTextSelection()) {
					String selected = selectedText();
					addItem(menu, "Copy", () -> {
						copyToClipboard(selected);
						showToast("Copied");
					});
				}
				if (hit.link != null) {
					String link = hit.link;
					addItem(menu, "Open Link", () -> ChatMedia.open(link));
					addItem(menu, "Copy Link", () -> copyToClipboard(link));
					menu.addSeparator();
				}
				if (hit.media != null || hit.image != null) {
					String source = hit.media != null ? hit.media.attachment.source : hit.image.url;
					boolean image = hit.image != null || hit.media.attachment.isImage();
					if (image) {
						addItem(menu, "View Image", () -> openLightbox(source));
					}
					addItem(menu, "Open", () -> ChatMedia.open(source));
					if (ChatMedia.toLocalFile(source) != null) {
						addItem(menu, "Show in Folder", () -> ChatMedia.reveal(source));
					}
					if (!ChatMedia.isDataUrl(source)) {
						addItem(menu, "Copy " + (ChatMedia.isUrl(source) ? "URL" : "Path"), () -> copyToClipboard(source));
					}
					menu.addSeparator();
				}
				if (hit.view != null) {
					MessageView view = hit.view;
					addItem(menu, "Copy Message", () -> {
						copyToClipboard(view.content.text);
						showToast("Copied message");
					});
					if (view.isUser() && submissionListener != null && !view.echo) {
						addItem(menu, "Edit Message", () -> startEdit(view));
					}
					if (view.isAssistantLike() && submissionListener != null && isLastAssistant(view)) {
						addItem(menu, "Regenerate Response", () -> regenerate(view));
					}
					if (!view.echo) {
						addItem(menu, selectedMessages.contains(view.index) ? "Deselect Message" : "Select Message", () -> {
							if (!selectedMessages.remove(view.index)) {
								selectedMessages.add(view.index);
							}
							notifySelectionChanged();
						});
						addItem(menu, "Delete Message", () -> deleteMessage(view.index));
					}
					menu.addSeparator();
				}
				if (!selectedMessages.isEmpty()) {
					int count = selectedMessages.size();
					addItem(menu, "Copy Selected Messages (" + count + ")", this::copySelection);
					addItem(menu, "Delete Selected Messages (" + count + ")", this::deleteSelectedMessages);
					menu.addSeparator();
				}
				addItem(menu, "Select All Text", this::selectAllText);
				addItem(menu, "Select All Messages", () -> {
					selectedMessages.clear();
					for (int i = 0; i < active.session.messageCount(); i++) {
						selectedMessages.add(i);
					}
					notifySelectionChanged();
				});
				menu.addSeparator();
			}
			SessionState state = active;
			addItem(menu, "New Chat", this::newSession);
			if (!closedSessions.isEmpty()) {
				addItem(menu, "Reopen Closed Chat", this::reopenClosedSession);
			}
			addItem(menu, "Rename Chat…", () -> startRename(state));
			addItem(menu, "Duplicate Chat", () -> duplicateSession(state));
			addItem(menu, "Export as Markdown…", () -> exportSession(state));
			menu.addSeparator();
			addItem(menu, "Clear Messages", this::clearAllMessages);
			addItem(menu, "Close Chat", () -> closeSession(state));
		}
		SwingUtilities.invokeLater(() -> menu.show(graphicsPanel, screenX, screenY));
	}

	private void addItem(JPopupMenu menu, String text, Runnable action) {
		JMenuItem item = new JMenuItem(text);
		item.addActionListener(event -> {
			synchronized (lock) {
				action.run();
			}
		});
		menu.add(item);
	}

	@Override
	public void mouseEntered(MouseEvent e) {
	}

	@Override
	public void mouseExited(MouseEvent e) {
	}

	// ------------------------------------------------------------------ keyboard

	@Override
	public void keyPressed(KeyEvent e) {
		synchronized (lock) {
			if (!isFocused() || !isEnabled() || destroyed) {
				return;
			}
			boolean mac = Settings.isMac();
			boolean shortcut = mac ? e.isMetaDown() : e.isControlDown();
			boolean wordModifier = mac ? e.isAltDown() : e.isControlDown();
			boolean shift = e.isShiftDown();
			int code = e.getKeyCode();
			cursorVisible = true;
			cursorBlink = 0;

			if (lightboxIndex >= 0) {
				if (code == KeyEvent.VK_ESCAPE || code == KeyEvent.VK_SPACE) {
					closeLightbox();
				} else if (code == KeyEvent.VK_LEFT) {
					stepLightbox(-1);
				} else if (code == KeyEvent.VK_RIGHT) {
					stepLightbox(1);
				}
				e.consume();
				return;
			}
			if (renaming != null) {
				handleRenameKey(e, shortcut, wordModifier, shift);
				return;
			}
			if (e.isControlDown() && code == KeyEvent.VK_TAB) {
				cycleSession(shift ? -1 : 1);
				e.consume();
				return;
			}
			if (shortcut) {
				switch (code) {
				case KeyEvent.VK_T:
					if (shift) {
						reopenClosedSession();
					} else {
						newSession();
					}
					e.consume();
					return;
				case KeyEvent.VK_C:
					if (composerFocused && composer.hasSelection()) {
						copyToClipboard(composer.getSelectedText());
					} else {
						copySelection();
					}
					e.consume();
					return;
				case KeyEvent.VK_X:
					if (composer.hasSelection()) {
						copyToClipboard(composer.cut());
					}
					e.consume();
					return;
				case KeyEvent.VK_V:
					composerFocused = true;
					pasteIntoComposer();
					e.consume();
					return;
				case KeyEvent.VK_A:
					if (composerFocused && !composer.isEmpty()) {
						composer.selectAll();
					} else {
						selectAllText();
					}
					e.consume();
					return;
				case KeyEvent.VK_Z:
					if (shift) {
						composer.redo();
					} else {
						composer.undo();
					}
					e.consume();
					return;
				case KeyEvent.VK_Y:
					if (!mac) {
						composer.redo();
						e.consume();
					}
					return;
				case KeyEvent.VK_ENTER:
					submitComposer();
					e.consume();
					return;
				case KeyEvent.VK_UP:
					if (!composerFocused || composer.isEmpty()) {
						targetScrollY = 0;
						active.pinned = false;
						e.consume();
						return;
					}
					break;
				case KeyEvent.VK_DOWN:
					if (!composerFocused || composer.isEmpty()) {
						active.pinned = true;
						targetScrollY = maxScroll();
						e.consume();
						return;
					}
					break;
				default:
					if (code >= KeyEvent.VK_1 && code <= KeyEvent.VK_9 && showTabs) {
						int index = code == KeyEvent.VK_9 ? sessions.size() - 1 : code - KeyEvent.VK_1;
						if (index < sessions.size()) {
							activate(sessions.get(index));
						}
						e.consume();
						return;
					}
					break;
				}
			}
			if (code == KeyEvent.VK_ESCAPE) {
				if (editingIndex >= 0) {
					cancelEdit();
				} else if (hasTextSelection() || !selectedMessages.isEmpty()) {
					clearTextSelection();
					if (!selectedMessages.isEmpty()) {
						selectedMessages.clear();
						notifySelectionChanged();
					}
				} else if (composer.hasSelection()) {
					composer.collapseSelection();
				}
				e.consume();
				return;
			}
			if (code == KeyEvent.VK_PAGE_UP || code == KeyEvent.VK_PAGE_DOWN) {
				float page = viewportH * 0.85f;
				targetScrollY = Math.max(0, Math.min(maxScroll(), targetScrollY + (code == KeyEvent.VK_PAGE_UP ? -page : page)));
				active.pinned = targetScrollY >= maxScroll() - 2;
				lastScrollActivity = System.currentTimeMillis();
				e.consume();
				return;
			}
			if (!composerFocused) {
				if (code == KeyEvent.VK_UP || code == KeyEvent.VK_DOWN) {
					targetScrollY = Math.max(0, Math.min(maxScroll(), targetScrollY + (code == KeyEvent.VK_UP ? -px(48) : px(48))));
					active.pinned = targetScrollY >= maxScroll() - 2;
					lastScrollActivity = System.currentTimeMillis();
					e.consume();
					return;
				}
				if (code != KeyEvent.VK_ENTER && code != KeyEvent.VK_BACK_SPACE && code != KeyEvent.VK_DELETE
						&& code != KeyEvent.VK_LEFT && code != KeyEvent.VK_RIGHT && code != KeyEvent.VK_HOME
						&& code != KeyEvent.VK_END && code != KeyEvent.VK_TAB) {
					return;
				}
				composerFocused = true;
			}
			handleComposerKey(e, code, shortcut, wordModifier, shift, mac);
		}
	}

	private void handleComposerKey(KeyEvent e, int code, boolean shortcut, boolean wordModifier, boolean shift,
			boolean mac) {
		switch (code) {
		case KeyEvent.VK_ENTER:
			if (shift || e.isAltDown()) {
				composer.insert("\n");
			} else {
				submitComposer();
			}
			e.consume();
			break;
		case KeyEvent.VK_BACK_SPACE:
			composer.backspace(wordModifier, mac && shortcut);
			e.consume();
			break;
		case KeyEvent.VK_DELETE:
			composer.deleteForward(wordModifier);
			e.consume();
			break;
		case KeyEvent.VK_LEFT:
		case KeyEvent.VK_RIGHT: {
			int direction = code == KeyEvent.VK_LEFT ? -1 : 1;
			if (mac && shortcut) {
				composer.moveToLineEdge(direction > 0, false, shift);
			} else {
				composer.moveHorizontal(direction, wordModifier, shift);
			}
			e.consume();
			break;
		}
		case KeyEvent.VK_UP:
			if (composer.isEmpty() && editingIndex < 0 && !shift) {
				editLastUserMessage();
			} else if (mac && shortcut) {
				composer.moveToLineEdge(false, true, shift);
			} else if (!composer.moveVertical(-1, shift)) {
				composer.moveToLineEdge(false, true, shift);
			}
			e.consume();
			break;
		case KeyEvent.VK_DOWN:
			if (mac && shortcut) {
				composer.moveToLineEdge(true, true, shift);
			} else if (!composer.moveVertical(1, shift)) {
				composer.moveToLineEdge(true, true, shift);
			}
			e.consume();
			break;
		case KeyEvent.VK_HOME:
			composer.moveToLineEdge(false, e.isControlDown(), shift);
			e.consume();
			break;
		case KeyEvent.VK_END:
			composer.moveToLineEdge(true, e.isControlDown(), shift);
			e.consume();
			break;
		case KeyEvent.VK_TAB:
			composer.insert("    ");
			e.consume();
			break;
		default:
			break;
		}
	}

	private void editLastUserMessage() {
		for (int i = views.size() - 1; i >= 0; i--) {
			MessageView view = views.get(i);
			if (view.isUser() && !view.echo) {
				startEdit(view);
				return;
			}
		}
	}

	private void handleRenameKey(KeyEvent e, boolean shortcut, boolean wordModifier, boolean shift) {
		switch (e.getKeyCode()) {
		case KeyEvent.VK_ENTER:
			commitRename();
			break;
		case KeyEvent.VK_ESCAPE:
			renaming = null;
			break;
		case KeyEvent.VK_BACK_SPACE:
			renameField.backspace(wordModifier, false);
			break;
		case KeyEvent.VK_DELETE:
			renameField.deleteForward(wordModifier);
			break;
		case KeyEvent.VK_LEFT:
			renameField.moveHorizontal(-1, wordModifier, shift);
			break;
		case KeyEvent.VK_RIGHT:
			renameField.moveHorizontal(1, wordModifier, shift);
			break;
		case KeyEvent.VK_HOME:
			renameField.moveToLineEdge(false, true, shift);
			break;
		case KeyEvent.VK_END:
			renameField.moveToLineEdge(true, true, shift);
			break;
		case KeyEvent.VK_A:
			if (shortcut) {
				renameField.selectAll();
			}
			break;
		case KeyEvent.VK_V:
			if (shortcut) {
				try {
					String text = (String) Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
					renameField.insert(text.replaceAll("\\s+", " "));
				} catch (Exception ignored) {
				}
			}
			break;
		default:
			break;
		}
		e.consume();
	}

	private void cycleSession(int direction) {
		if (sessions.size() < 2) {
			return;
		}
		int index = sessions.indexOf(active);
		activate(sessions.get(Math.floorMod(index + direction, sessions.size())));
	}

	@Override
	public void keyTyped(KeyEvent e) {
		synchronized (lock) {
			if (!isFocused() || !isEnabled() || destroyed || lightboxIndex >= 0) {
				return;
			}
			boolean mac = Settings.isMac();
			if ((mac && e.isMetaDown()) || (!mac && e.isControlDown() && !e.isAltDown())) {
				return;
			}
			char c = e.getKeyChar();
			if (c == KeyEvent.CHAR_UNDEFINED || Character.isISOControl(c)) {
				return;
			}
			if (renaming != null) {
				renameField.insert(String.valueOf(c));
				return;
			}
			composerFocused = true;
			long now = System.nanoTime();
			if (typedBurstStart < 0 || now - lastTypedNanos > 25_000_000L) {
				typedBurstStart = composer.hasSelection() ? composer.getSelectionStart() : composer.getCaret();
				typedBurstCount = 0;
			}
			composer.insert(String.valueOf(c));
			typedBurstCount++;
			lastTypedNanos = now;
			if (Character.isWhitespace(c) && typedBurstCount <= 1) {
				tokenizePathBeforeCaret();
			}
			cursorVisible = true;
			cursorBlink = 0;
		}
	}

	/**
	 * When the OS delivers a file drop as text (macOS types the path into the focused
	 * window if no drop target claims it), the characters arrive far faster than anyone
	 * can type. Converts such a burst back into attachments if it names existing files.
	 */
	private void convertTypedFileDrop() {
		if (typedBurstStart < 0 || System.nanoTime() - lastTypedNanos < 60_000_000L) {
			return;
		}
		int start = typedBurstStart;
		int count = typedBurstCount;
		typedBurstStart = -1;
		typedBurstCount = 0;
		int end = composer.getCaret();
		if (count < 4 || start < 0 || end <= start || end > composer.length()) {
			return;
		}
		String burst = composer.getText().substring(start, end);
		List<File> files = burst.indexOf(ChatComposer.TOKEN_START) >= 0 ? new ArrayList<>() : filesFromText(burst);
		if (files.isEmpty()) {
			tokenizePathBeforeCaret();
			return;
		}
		List<String> paths = new ArrayList<>();
		for (File file : files) {
			paths.add(file.getAbsolutePath());
		}
		composer.replaceWithTokens(start, end, paths);
	}

	/**
	 * Turns an existing file path that ends at the caret (ignoring whitespace just typed)
	 * into a badge, so typed or pasted paths display like dropped files.
	 */
	private void tokenizePathBeforeCaret() {
		String text = composer.getText();
		int caret = composer.getCaret();
		int pathEnd = caret;
		while (pathEnd > 0 && Character.isWhitespace(text.charAt(pathEnd - 1)) && text.charAt(pathEnd - 1) != '\n') {
			pathEnd--;
		}
		if (pathEnd <= 0 || text.charAt(pathEnd - 1) == ChatComposer.TOKEN_END) {
			return;
		}
		int lineStart = text.lastIndexOf('\n', pathEnd - 1) + 1;
		int tokenEnd = text.lastIndexOf(ChatComposer.TOKEN_END, pathEnd - 1);
		int searchFrom = Math.max(lineStart, tokenEnd + 1);
		for (int start = searchFrom; start < pathEnd; start++) {
			boolean boundary = start == searchFrom || Character.isWhitespace(text.charAt(start - 1));
			if (!boundary) {
				continue;
			}
			String candidate = text.substring(start, pathEnd);
			File file = existingFile(candidate);
			if (file != null && file.isFile()) {
				String path = file.getAbsolutePath();
				composer.replaceWithTokens(start, pathEnd, Collections.singletonList(path));
				composer.setCaret(start + ChatComposer.token(path).length() + (caret - pathEnd)
						+ (caret == pathEnd ? 1 : 0), false);
				return;
			}
		}
	}

	/** Parses dropped-path text (one or more paths or file: URLs) into existing files. */
	static List<File> filesFromText(String text) {
		List<File> files = new ArrayList<>();
		String trimmed = text == null ? "" : text.trim();
		if (trimmed.isEmpty()) {
			return files;
		}
		File whole = existingFile(trimmed);
		if (whole != null) {
			files.add(whole);
			return files;
		}
		List<String> candidates = new ArrayList<>();
		if (trimmed.indexOf('\n') >= 0) {
			for (String line : trimmed.split("\\r?\\n")) {
				if (!line.isBlank()) {
					candidates.add(line.trim());
				}
			}
		} else {
			// Space-separated paths: split before each token that starts a new path.
			StringBuilder current = new StringBuilder();
			for (String token : trimmed.split(" ")) {
				boolean startsPath = token.startsWith("/") || token.startsWith("~/") || token.startsWith("file:")
						|| token.matches("^[A-Za-z]:\\\\.*");
				if (startsPath && current.length() > 0 && !current.toString().endsWith("\\")) {
					candidates.add(current.toString());
					current.setLength(0);
				}
				if (current.length() > 0) {
					current.append(' ');
				}
				current.append(token);
			}
			if (current.length() > 0) {
				candidates.add(current.toString());
			}
		}
		for (String candidate : candidates) {
			File file = existingFile(candidate);
			if (file == null) {
				return new ArrayList<>();
			}
			files.add(file);
		}
		return files;
	}

	private static File existingFile(String candidate) {
		String value = candidate.trim();
		if ((value.startsWith("'") && value.endsWith("'")) || (value.startsWith("\"") && value.endsWith("\""))) {
			value = value.substring(1, value.length() - 1);
		}
		value = value.replace("\\ ", " ");
		if (!(value.startsWith("/") || value.startsWith("~/") || value.startsWith("file:")
				|| value.matches("^[A-Za-z]:\\\\.*"))) {
			return null;
		}
		File file = ChatMedia.toLocalFile(value);
		return file != null && file.exists() ? file.getAbsoluteFile() : null;
	}

	@Override
	public void keyReleased(KeyEvent e) {
	}

	// ------------------------------------------------------------------ text helpers

	private static String ellipsize(String text, FontMetrics fm, float width) {
		if (text == null) {
			return "";
		}
		String single = text.replace('\n', ' ');
		if (fm.stringWidth(single) <= width) {
			return single;
		}
		String ellipsis = "…";
		int end = single.length();
		while (end > 0 && fm.stringWidth(single.substring(0, end)) + fm.stringWidth(ellipsis) > width) {
			end--;
		}
		return end <= 0 ? ellipsis : single.substring(0, end).trim() + ellipsis;
	}

	private static List<String> wrapPlain(String text, FontMetrics fm, float width) {
		List<String> lines = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			String candidate = line.length() == 0 ? word : line + " " + word;
			if (fm.stringWidth(candidate) > width && line.length() > 0) {
				lines.add(line.toString());
				line = new StringBuilder(word);
			} else {
				line = new StringBuilder(candidate);
			}
		}
		if (line.length() > 0) {
			lines.add(line.toString());
		}
		return lines;
	}

	private static Color withAlpha(Color color, int alpha) {
		return new Color(color.getRed(), color.getGreen(), color.getBlue(), Math.max(0, Math.min(255, alpha)));
	}

	// ------------------------------------------------------------------ media compatibility

	public List<Video> getAllVideos() {
		List<Video> videos = new ArrayList<>();
		synchronized (lock) {
			for (MessageView view : views) {
				for (MediaView mv : view.media) {
					if (mv.player != null && mv.player.getVideoPath() != null) {
						try {
							videos.add(Video.loadFromFile(mv.player.getVideoPath()));
						} catch (Exception ignored) {
						}
					}
				}
			}
		}
		return videos;
	}

	public boolean hasPlayingVideos() {
		synchronized (lock) {
			for (MessageView view : views) {
				for (MediaView mv : view.media) {
					if ((mv.player != null && mv.player.isPlaying()) || (mv.audio != null && mv.audio.isPlaying())) {
						return true;
					}
				}
			}
			return false;
		}
	}

	public void pauseAllVideos() {
		synchronized (lock) {
			for (MessageView view : views) {
				for (MediaView mv : view.media) {
					if (mv.player != null) {
						mv.player.pause();
					}
					if (mv.audio != null) {
						mv.audio.pause();
					}
				}
			}
		}
	}

	public String getMediaStats() {
		synchronized (lock) {
			int total = 0;
			int images = 0;
			int players = 0;
			int loading = 0;
			for (MessageView view : views) {
				for (MediaView mv : view.media) {
					total++;
					if (mv.attachment.isImage()) {
						ChatMedia.ImageEntry entry = ChatMedia.peek(mv.attachment.source);
						if (entry != null && entry.isReady()) {
							images++;
						} else {
							loading++;
						}
					} else if (mv.player != null) {
						players++;
					} else if (mv.playerLoading) {
						loading++;
					}
				}
			}
			return "media=" + total + ", images=" + images + ", players=" + players + ", loading=" + loading;
		}
	}

	public static void clearVideoCache() {
		ChatMedia.clearCache();
	}

	public static String getVideoCacheStats() {
		return "Image cache entries: " + ChatMedia.cacheSize();
	}

	public static void setVideoCacheLimits(int maxVideos, long maxMemoryMB) {
	}

	public int getMinWidth() {
		return minWidth;
	}

	public int getMaxWidth() {
		return maxWidth;
	}
}
