package com.neoloom.gui;

import java.awt.Color;
import java.awt.Font;
import java.awt.Cursor;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jiconfont.IconCode;
import jiconfont.icons.font_awesome.FontAwesome;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Env;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.LoomSettings;
import com.loom.ModelStorage;
import com.loom.modelmodules.ModelReview;
import com.loom.modelmodules.ModelSecurity;
import com.loom.modelmodules.ModelSecurity.Mode;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.nodes.LMStudioChatNode;
import com.loom.llamacpp.LlamaCppUtility;
import com.loom.localmodels.LocalModel;
import com.loom.localmodels.LocalModelManager;
import com.loom.localmodels.LocalModelManager.BackendStatus;
import com.loom.localmodels.LocalModelManager.Fit;
import com.loom.localmodels.LocalModelManager.Inventory;
import com.loom.localmodels.LocalModelManager.ModelStatus;
import com.loom.localmodels.LocalModelManager.UnloadReport;
import com.loom.localmodels.MemoryStatus;
import com.loom.localmodels.PerformanceProfile;
import com.loom.ollama.OllamaUtility;
import com.neoloom.main.AgentGuidance;
import com.neoloom.main.BuildSettings;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuFiles;
import com.neoloom.main.NeuGraph;
import com.neoloom.main.NeuTools;
import com.neoloom.main.OllamaAgentOption;
import com.neoloom.project.ContainerSettings;
import com.neoloom.project.NeuProject;
import com.neoloom.mcp.ClaudeConfigProfile;
import com.neoloom.mcp.CustomAgentTool;

/**
 * Unified application settings surface. Pages are registered with metadata so a
 * new settings area automatically participates in sidebar grouping and search.
 */
public class SettingsDisplay extends Display implements KeyListener {
    private static final long serialVersionUID = 1L;

    public static final int WIDTH = 1000;
    public static final int HEIGHT = 660;

    // Compact chrome in the project panel's style: a slim header, flat black
    // sidebar with file-tree-like rows, and hairlines instead of heavy cards.
    private static final int HEADER_HEIGHT = NeuUI.HEADER_HEIGHT;
    private static final int FOOTER_HEIGHT = NeuUI.FOOTER_HEIGHT;
    private static final int SIDEBAR_WIDTH = 236;
    private static final int PADDING = 22;
    private static final int ROW_HEIGHT = 38;
    private static final int SIDEBAR_ROW = 28;
    private static final int SECTION = 30;
    private static final Color BORDER = NeuUI.HAIRLINE;
    private static final Color TEXT = NeuUI.TEXT;
    private static final Color MUTED = NeuUI.MUTED;
    private static final Color DIM = NeuUI.DIM;
    private static final Color ACCENT = Neu.neuColor;

    private static final javax.swing.Icon SETTINGS_ICON;

    static {
        jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
        SETTINGS_ICON = jiconfont.swing.IconFontSwing.buildIcon(jiconfont.icons.font_awesome.FontAwesome.COG, 17,
                NeuUI.accent());
    }
    private static final Cursor TEXT_FIELD_CURSOR = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR);

    /** Metadata used to build and search the settings tree. */
    public record PageInfo(String id, String category, String label, String title, String description) {
        public PageInfo {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("A settings page needs a stable id");
            }
            category = category == null || category.isBlank() ? "Other" : category;
            label = label == null || label.isBlank() ? id : label;
            title = title == null || title.isBlank() ? label : title;
            description = description == null ? "" : description;
        }
    }

    /**
     * Extension point for future settings. Registering a page is enough to add it
     * to the categorized sidebar and settings search.
     */
    public interface SettingsPage {
        PageInfo info();

        void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area);

        default void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
        }

        default void onScroll(SettingsDisplay host, int amount, Rectangle area) {
        }

        default String validate() {
            return null;
        }

        default void save() throws Exception {
        }

        default void onClose() {
        }
    }

    /**
     * A view that takes over the whole window below the title bar, such as the
     * tool picker. It gets every click, scroll and key while open.
     */
    public interface SettingsOverlay {
        void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area);

        default void onOpen(SettingsDisplay host) {
        }

        default void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
        }

        default void onScroll(SettingsDisplay host, int amount, Rectangle area) {
        }

        /** Return true to stop the settings window handling the key itself. */
        default boolean onKeyPressed(SettingsDisplay host, KeyEvent event) {
            return false;
        }

        default void onClose() {
        }
    }

    /** Small reusable text model shared by built-in and third-party pages. */
    public static final class TextEditor {
        private static final int HISTORY_LIMIT = 100;

        private record EditorState(String value, int caret, int selectionStart, int selectionEnd) {
        }

        private String value;
        /** The value last loaded from or written to settings; see {@link #isModified()}. */
        private String savedValue;
        private final String placeholder;
        private int caret;
        private int selectionStart = -1;
        private int selectionEnd = -1;
        private int visibleStart;
        private MultilineLayout multiline;
        private Rectangle bounds = new Rectangle();
        private Runnable changeListener;
        private final Deque<EditorState> undoHistory = new ArrayDeque<>();
        private final Deque<EditorState> redoHistory = new ArrayDeque<>();

        public TextEditor(String value, String placeholder) {
            this.value = value == null ? "" : value;
            this.savedValue = this.value;
            this.placeholder = placeholder == null ? "" : placeholder;
            caret = this.value.length();
        }

        static TextEditor multiline(String value, String placeholder) {
            TextEditor editor = new TextEditor(value, placeholder);
            editor.multiline = new MultilineLayout();
            return editor;
        }

        void scroll(int amount) {
            if (multiline != null) multiline.scroll(-amount * 3);
        }

        public String getValue() {
            return value;
        }

        /** True when the trimmed value differs from the last loaded or saved value. */
        public boolean isModified() {
            return !value.trim().equals(savedValue.trim());
        }

        /** Makes the current value the baseline for {@link #isModified()}. */
        public void markSaved() {
            savedValue = value;
        }

        public void setValue(String value) {
            String replacement = value == null ? "" : value;
            if (this.value.equals(replacement)) {
                return;
            }
            checkpoint();
            this.value = replacement;
            caret = this.value.length();
            clearSelection();
            changed();
        }

        /** Where the editor was last drawn, for hit testing. */
        public Rectangle bounds() {
            return bounds;
        }

        public void onChange(Runnable listener) {
            changeListener = listener;
        }

        private void changed() {
            if (changeListener != null) {
                changeListener.run();
            }
        }

        private boolean hasSelection() {
            return selectionStart >= 0 && selectionEnd >= 0 && selectionStart != selectionEnd;
        }

        private int selectionLow() {
            return Math.min(selectionStart, selectionEnd);
        }

        private int selectionHigh() {
            return Math.max(selectionStart, selectionEnd);
        }

        private void clearSelection() {
            selectionStart = -1;
            selectionEnd = -1;
        }

        private EditorState snapshot() {
            return new EditorState(value, caret, selectionStart, selectionEnd);
        }

        private void checkpoint() {
            EditorState current = snapshot();
            if (undoHistory.isEmpty() || !undoHistory.peekLast().equals(current)) {
                undoHistory.addLast(current);
                while (undoHistory.size() > HISTORY_LIMIT) {
                    undoHistory.removeFirst();
                }
            }
            redoHistory.clear();
        }

        private void restore(EditorState state) {
            value = state.value();
            caret = Math.max(0, Math.min(state.caret(), value.length()));
            selectionStart = state.selectionStart();
            selectionEnd = state.selectionEnd();
            changed();
        }

        private void undo() {
            if (undoHistory.isEmpty()) {
                return;
            }
            redoHistory.addLast(snapshot());
            restore(undoHistory.removeLast());
        }

        private void redo() {
            if (redoHistory.isEmpty()) {
                return;
            }
            undoHistory.addLast(snapshot());
            restore(redoHistory.removeLast());
        }
    }

    private record PageHit(Rectangle bounds, SettingsPage page) {
    }

    private final List<SettingsPage> pages = new ArrayList<>();
    private volatile List<PageHit> pageHits = List.of();
    private volatile List<Rectangle> textCursorBounds = List.of();
    private volatile List<Rectangle> buttonCursorBounds = List.of();
    private transient List<PageHit> buildingPageHits;
    private transient List<Rectangle> buildingTextCursorBounds;
    private transient List<Rectangle> buildingButtonCursorBounds;
    private final TextEditor settingsSearch = new TextEditor("", "Search settings...");
    private SettingsPage selectedPage;
    /** Sidebar list scrolling, for when the pages don't fit above the footer. */
    private float sidebarScroll, sidebarScrollTarget, sidebarMaxScroll;
    /** Space kept under the sidebar's last row. */
    private static final int SIDEBAR_BOTTOM_PAD = 18;
    private SettingsOverlay overlay;
    private TextEditor activeEditor;
    private String statusMessage = "";
    private boolean statusIsError;
    private boolean caretVisible = true;
    private float caretTimer;
    private final Rectangle closeBounds = new Rectangle();
    private final Rectangle cancelBounds = new Rectangle();
    private final Rectangle saveBounds = new Rectangle();
    private boolean showing;
    private boolean draggingSelection;
    private int dragAnchor;
    private TextEditor lastClickedEditor;
    private long lastClickTime;
    private int clickCount;
    private final Neu neu;
    private final boolean tutorialPreview;
    private final NeuGraph buildGraphContext;
    /** The open project, if any: its settings get their own pages and build settings save to project.json. */
    private final NeuProject projectContext;
    private final NeuUI.Motion motion = new NeuUI.Motion();
    private long pageChangedNanos = System.nanoTime();

    public SettingsDisplay(GraphicsPanel panel) {
		this(panel, Neu.mainNodeGraph);
	}

    public SettingsDisplay(GraphicsPanel panel, NeuGraph buildGraphContext) {
        this(panel, buildGraphContext, false);
    }

    /** A separate, read-only window so touring pages cannot save or discard an open edit. */
    public static SettingsDisplay tutorialPreview(Neu neu) {
        return new SettingsDisplay(neu, Neu.mainNodeGraph, true);
    }

    private SettingsDisplay(GraphicsPanel panel, NeuGraph buildGraphContext, boolean tutorialPreview) {
        super(panel, panel.getCamera(4), new Box(0, 0, WIDTH, HEIGHT));
        this.tutorialPreview = tutorialPreview;
        neu = panel instanceof Neu ? (Neu) panel : null;
        this.buildGraphContext = buildGraphContext;
        this.projectContext = neu != null ? neu.currentProject() : null;
        focusable = true;
        movable = false;
        elevation = Integer.MAX_VALUE - 2;
        if (!tutorialPreview) panel.addKeyListener(this);

        registerPage(new GeneralPage());
        registerPage(new SecurityPage());
        registerPage(new ToolsPage());
        registerPage(new AgentPage());
        if (!tutorialPreview) registerPage(new AgentStatisticsPage(readSettingsJson()));
        registerPage(new ClaudeCodePage());
        registerPage(new AgentToolsPage());
        registerPage(new McpServersPage(tutorialPreview ? new JSONObject() : readSettingsJson()));
        registerPage(new ComfyUIPage());
        registerPage(new OllamaPage());
        registerPage(new LocalModelsPage());
        registerPage(new ModelStoragePage());
        if (projectContext != null) {
            registerPage(new ProjectPage());
        }
        registerPage(new BuildSettingsPage());
        if (projectContext != null) {
            registerPage(new ContainerPage());
        }
        registerPage(new EnvironmentPage());
        selectPage("ai.comfyui");
    }

    public boolean usesBuildGraph(NeuGraph graph) {
        return buildGraphContext == graph && projectContext == (neu != null ? neu.currentProject() : null);
    }

    /** True when this window was opened for {@code project} (or for no project when null). */
    public boolean usesProject(NeuProject project) {
        return projectContext == project;
    }

    public void show() {
        showing = true;
        enabled = !tutorialPreview;
        motion.open();
        bounds.position.x = -WIDTH / 2f;
        bounds.position.y = -HEIGHT / 2f;
        bringToFront();
        if (!tutorialPreview) takeFocus();
    }

    /** Local hit regions from the page's actual layout, including the example profile row. */
    public Rectangle tutorialControlBounds() {
        return switch (selectedPage) {
        case ComfyUIPage page -> page.url.bounds();
        case OllamaPage page -> page.url.bounds();
        case AgentPage page -> page.effortCard;
        case ClaudeCodePage page -> page.addBounds;
        case EnvironmentPage page -> page.previewBounds();
        default -> pageArea();
        };
    }

    public Rectangle tutorialProfileBounds() {
        if (selectedPage instanceof ClaudeCodePage page && !page.entries.isEmpty()) {
            var entry = page.entries.getFirst();
            return entry.label.bounds().union(entry.path.bounds());
        }
        return null;
    }

    public void cancel() {
        close(false);
    }

    private void close(boolean save) {
        if (save && !saveChanges()) {
            return;
        }
        closeOverlay();
        draggingSelection = false;
        activeEditor = null;
        motion.close();
    }

    @Override
    public boolean onScreen() {
        return true;
    }

    @Override
    public void paint(Graphics2D g2d) {
        if (showing) {
            bounds.position.x = -WIDTH / 2f;
            bounds.position.y = -HEIGHT / 2f;
        } else {
            bounds.position.x = -1000000;
            bounds.position.y = -1000000;
        }
        super.paint(g2d);
    }

    public final void registerPage(SettingsPage page) {
        if (page == null || page.info() == null) {
            throw new IllegalArgumentException("Settings page and metadata are required");
        }
        for (SettingsPage existing : pages) {
            if (existing.info().id().equals(page.info().id())) {
                throw new IllegalArgumentException("Duplicate settings page id: " + page.info().id());
            }
        }
        pages.add(page);
        if (selectedPage == null) {
            selectedPage = page;
        }
    }

    public final void selectPage(String id) {
        for (SettingsPage page : pages) {
            if (page.info().id().equals(id)) {
                showPage(page);
                activeEditor = null;
                statusMessage = "";
                return;
            }
        }
    }

    public void openOverlay(SettingsOverlay next) {
        closeOverlay();
        overlay = next;
        pageChangedNanos = System.nanoTime();
        activeEditor = null;
        draggingSelection = false;
        statusMessage = "";
        next.onOpen(this);
    }

    public void closeOverlay() {
        SettingsOverlay closing = overlay;
        overlay = null;
        activeEditor = null;
        draggingSelection = false;
        if (closing != null) {
            pageChangedNanos = System.nanoTime();
            closing.onClose();
        }
    }

    /** Switches pages, replaying the content reveal when the page actually changes. */
    private void showPage(SettingsPage page) {
        if (selectedPage != page) {
            pageChangedNanos = System.nanoTime();
        }
        selectedPage = page;
    }

    private Rectangle overlayArea() {
        return new Rectangle(1, HEADER_HEIGHT + 1, WIDTH - 2, HEIGHT - HEADER_HEIGHT - 2);
    }

    public boolean saveChanges() {
        if (tutorialPreview) return false;
        for (SettingsPage page : pages) {
            String validation = page.validate();
            if (validation != null && !validation.isBlank()) {
                showPage(page);
                activeEditor = null;
                statusMessage = validation;
                statusIsError = true;
                return false;
            }
        }

        try {
            for (SettingsPage page : pages) {
                page.save();
            }
            statusMessage = "Settings saved";
            statusIsError = false;
            return true;
        } catch (Exception ex) {
            ex.printStackTrace();
            statusMessage = "Could not save settings: " + ex.getMessage();
            statusIsError = true;
            return false;
        }
    }

    @Override
    public void destroy() {
        if (tutorialPreview) {
            finishClose();
            return;
        }
        // Closing from outside still animates; the real teardown waits for it
        draggingSelection = false;
        activeEditor = null;
        motion.close();
    }

    private void finishClose() {
        if (destroyed) {
            return;
        }
        showing = false;
        pages.forEach(SettingsPage::onClose);
        closeOverlay();
        graphicsPanel.removeKeyListener(this);
        super.destroy();
    }

    @Override
    public void draw(Graphics2D graphics) {
        float eased = motion.frame();
        if (motion.finished()) {
            finishClose();
            return;
        }
        beginCursorRegionFrame();
        Graphics2D g2d = (Graphics2D) graphics.create();
        try {
            NeuUI.enterWindow(g2d, this, WIDTH, HEIGHT, eased);
            NeuUI.shell(g2d, WIDTH, HEIGHT);
            g2d.clip(NeuUI.shellShape(WIDTH, HEIGHT));

            drawTitleBar(g2d);

            SettingsOverlay current = overlay;
            if (current != null) {
                Graphics2D content = (Graphics2D) g2d.create();
                try {
                    NeuUI.reveal(content, (System.nanoTime() - pageChangedNanos) / 1e9f);
                    current.draw(this, content, overlayArea());
                } finally {
                    content.dispose();
                }
                return;
            }

            NeuUI.verticalDivider(g2d, SIDEBAR_WIDTH, HEADER_HEIGHT + 1, HEIGHT - HEADER_HEIGHT - FOOTER_HEIGHT - 1);

            drawSidebar(g2d);

            Rectangle pageArea = pageArea();
            if (selectedPage != null) {
                // A new page fades and rises into place
                Graphics2D content = (Graphics2D) g2d.create();
                try {
                    NeuUI.reveal(content, (System.nanoTime() - pageChangedNanos) / 1e9f);
                    selectedPage.draw(this, content, pageArea);
                } finally {
                    content.dispose();
                }
            }

            drawFooter(g2d);
        } finally {
            g2d.dispose();
            publishCursorRegionFrame();
        }
    }

    /** Animated 0..1 hover for a control at {@code rect}; pages and overlays share the window's clock. */
    float hover(Object key, Rectangle rect) {
        return motion.hover(key, motion.interactive() && rect.contains(localMouse()));
    }

    NeuUI.Motion motion() {
        return motion;
    }

    private void beginCursorRegionFrame() {
        buildingPageHits = new ArrayList<>();
        buildingTextCursorBounds = new ArrayList<>();
        buildingButtonCursorBounds = new ArrayList<>();
    }

    private void publishCursorRegionFrame() {
        pageHits = List.copyOf(buildingPageHits);
        textCursorBounds = List.copyOf(buildingTextCursorBounds);
        buttonCursorBounds = List.copyOf(buildingButtonCursorBounds);
        buildingPageHits = null;
        buildingTextCursorBounds = null;
        buildingButtonCursorBounds = null;
    }

    private void registerTextCursorBounds(Rectangle bounds) {
        if (buildingTextCursorBounds != null) {
            buildingTextCursorBounds.add(new Rectangle(bounds));
        }
    }

    void registerButtonCursorBounds(Rectangle bounds) {
        if (buildingButtonCursorBounds != null) {
            buildingButtonCursorBounds.add(new Rectangle(bounds));
        }
    }

    private void drawTitleBar(Graphics2D g2d) {
        String subtitle = overlay == null && selectedPage != null
                ? selectedPage.info().category() + "  /  " + selectedPage.info().label()
                : null;
        NeuUI.header(g2d, WIDTH, HEADER_HEIGHT, tutorialPreview ? "Settings preview" : "Settings", subtitle, icon(FontAwesome.COG, 13, NeuUI.accent()),
                NeuUI.accent());
        NeuUI.placeClose(closeBounds, WIDTH, HEADER_HEIGHT);
        registerButtonCursorBounds(closeBounds);
        NeuUI.closeButton(g2d, closeBounds, hover("close", closeBounds));
    }

    private void drawFooter(Graphics2D g2d) {
        int top = HEIGHT - FOOTER_HEIGHT;
        NeuUI.divider(g2d, 0, top, WIDTH);

        int buttonY = top + (FOOTER_HEIGHT - 32) / 2;
        saveBounds.setBounds(WIDTH - PADDING - 88, buttonY, 88, 32);
        cancelBounds.setBounds(saveBounds.x - 96, buttonY, 88, 32);
        registerButtonCursorBounds(cancelBounds);
        NeuUI.button(g2d, cancelBounds, "Cancel", NeuUI.ButtonStyle.GHOST, hover("modal:Cancel", cancelBounds));
        drawModalButton(g2d, saveBounds, "Save", true);

        int centerY = top + FOOTER_HEIGHT / 2;
        if (statusMessage.isBlank()) {
            int x = NeuUI.hint(g2d, PADDING, centerY, NeuUI.shortcut("S"), "Save");
            NeuUI.hint(g2d, x, centerY, "Esc", "Cancel");
        } else {
            g2d.setFont(NeuUI.smallFont());
            FontMetrics metrics = g2d.getFontMetrics();
            g2d.setColor(statusIsError ? NeuUI.DANGER : NeuUI.SUCCESS);
            g2d.fill(new java.awt.geom.Ellipse2D.Float(PADDING, centerY - 3, 6, 6));
            g2d.drawString(clipText(metrics, statusMessage, cancelBounds.x - PADDING - 30), PADDING + 14,
                    NeuUI.baseline(metrics, centerY));
        }
    }

    private void drawModalButton(Graphics2D g2d, Rectangle rect, String label, boolean primary) {
        registerButtonCursorBounds(rect);
        NeuUI.button(g2d, rect, label, primary ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.SECONDARY,
                hover("modal:" + label, rect));
    }

    private void drawSidebar(Graphics2D g2d) {
        Rectangle searchBounds = new Rectangle(10, HEADER_HEIGHT + 10, SIDEBAR_WIDTH - 20, 32);
        drawTextInput(g2d, settingsSearch, searchBounds, false);

        String query = settingsSearch.getValue().trim().toLowerCase(Locale.ROOT);
        LinkedHashMap<String, List<SettingsPage>> grouped = new LinkedHashMap<>();
        for (SettingsPage page : pages) {
            PageInfo info = page.info();
            String haystack = (info.category() + " " + info.label() + " " + info.title() + " "
                    + info.description()).toLowerCase(Locale.ROOT);
            if (query.isBlank() || haystack.contains(query)) {
                grouped.computeIfAbsent(info.category(), ignored -> new ArrayList<>()).add(page);
            }
        }

        // Lay the rows out first, so the selection highlight can glide beneath them
        record Row(SettingsPage page, Rectangle bounds) {
        }
        List<Row> rows = new ArrayList<>();
        List<Object[]> headings = new ArrayList<>();
        int listTop = HEADER_HEIGHT + 50;
        int listBottom = HEIGHT - FOOTER_HEIGHT;
        int viewHeight = listBottom - listTop;
        sidebarScroll += (sidebarScrollTarget - sidebarScroll) * 0.35f;
        if (Math.abs(sidebarScroll - sidebarScrollTarget) < 0.5f) {
            sidebarScroll = sidebarScrollTarget;
        }
        int y = listTop + 2 - Math.round(sidebarScroll);
        for (var category : grouped.entrySet()) {
            headings.add(new Object[] { category.getKey(), y + SECTION / 2 });
            y += SECTION;
            for (SettingsPage page : category.getValue()) {
                rows.add(new Row(page, new Rectangle(4, y, SIDEBAR_WIDTH - 9, SIDEBAR_ROW)));
                y += SIDEBAR_ROW;
            }
            y += 6;
        }
        float contentHeight = y + Math.round(sidebarScroll) - listTop + SIDEBAR_BOTTOM_PAD;
        sidebarMaxScroll = Math.max(0, contentHeight - viewHeight);
        sidebarScrollTarget = Math.max(0, Math.min(sidebarMaxScroll, sidebarScrollTarget));

        // Scrolls under the search box and stops short of the footer
        Shape sidebarClip = g2d.getClip();
        g2d.clipRect(0, listTop, SIDEBAR_WIDTH, viewHeight);
        Rectangle listView = new Rectangle(0, listTop, SIDEBAR_WIDTH, viewHeight);

        // Section headers like the project panel's FILES / CHANGES
        g2d.setFont(NeuUI.labelFont());
        g2d.setColor(MUTED);
        for (Object[] heading : headings) {
            g2d.drawString(((String) heading[0]).toUpperCase(Locale.ROOT), 12,
                    NeuUI.baseline(g2d.getFontMetrics(), (Integer) heading[1]));
        }

        Rectangle selectedRow = null;
        for (Row row : rows) {
            if (row.page() == selectedPage) {
                selectedRow = row.bounds();
            }
        }
        float selectionY = selectedRow == null ? -1 : motion.glide("sidebarSelection", selectedRow.y, 26f);
        float selectionAlpha = motion.glide("sidebarSelectionAlpha", selectedRow == null ? 0f : 1f, 20f);
        if (selectedRow != null) {
            NeuUI.selection(g2d, new Rectangle(selectedRow.x, Math.round(selectionY), selectedRow.width,
                    selectedRow.height), 0.8f * selectionAlpha, false);
        }

        Font labelFont = Neu.font_small.deriveFont(13f);
        for (Row row : rows) {
            Rectangle bounds = row.bounds();
            boolean selected = row.page() == selectedPage;
            float hover = hover("page:" + row.page().info().id(), bounds);
            if (!selected && hover > 0.01f) {
                g2d.setColor(NeuUI.withAlpha(NeuUI.HOVER, hover));
                g2d.fill(NeuUI.round(bounds, 14));
            }
            float lit = motion.glide("pageLit:" + row.page().info().id(), selected ? 1f : 0f, 18f);
            float cy = (float) bounds.getCenterY();
            javax.swing.Icon pageIcon = icon(pageIcon(row.page().info()), 12,
                    NeuUI.mix(NeuUI.mix(DIM, MUTED, hover), NeuUI.accent(), lit));
            pageIcon.paintIcon(null, g2d, 14 + (16 - pageIcon.getIconWidth()) / 2,
                    Math.round(cy - pageIcon.getIconHeight() / 2f));
            g2d.setFont(labelFont);
            g2d.setColor(NeuUI.mix(NeuUI.mix(new Color(0xC8C8D0), TEXT, hover), Color.white, lit));
            g2d.drawString(row.page().info().label(), 38, NeuUI.baseline(g2d.getFontMetrics(), cy));
            Rectangle visible = bounds.intersection(listView);
            if (!visible.isEmpty()) {
                buildingPageHits.add(new PageHit(visible, row.page()));
                registerButtonCursorBounds(visible);
            }
        }

        if (grouped.isEmpty()) {
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString("No matching settings", 24, y + 10);
        }
        g2d.setClip(sidebarClip);
        NeuUI.scrollThumb(g2d, SIDEBAR_WIDTH - 8, listTop, viewHeight, contentHeight, sidebarScroll);
    }

    private Rectangle pageArea() {
        return new Rectangle(SIDEBAR_WIDTH + 28, HEADER_HEIGHT + 18, WIDTH - SIDEBAR_WIDTH - 56,
                HEIGHT - HEADER_HEIGHT - FOOTER_HEIGHT - 36);
    }

    /** A sidebar icon for each page, like the project panel's file icons. */
    private static IconCode pageIcon(PageInfo info) {
        return switch (info.id()) {
        case "application.general" -> FontAwesome.SLIDERS;
        case "application.security" -> FontAwesome.SHIELD;
        case "application.tools" -> FontAwesome.WRENCH;
        case "ai.agent" -> FontAwesome.MAGIC;
        case "ai.statistics" -> FontAwesome.BAR_CHART;
        case "ai.claude" -> FontAwesome.TERMINAL;
        case "ai.agent-tools" -> FontAwesome.PLUG;
        case "ai.mcp-servers" -> FontAwesome.EXCHANGE;
        case "ai.comfyui" -> FontAwesome.SITEMAP;
        case "ai.ollama" -> FontAwesome.SERVER;
        case "ai.local-models" -> FontAwesome.MICROCHIP;
        case "ai.models" -> FontAwesome.DATABASE;
        case "build.packaging" -> FontAwesome.ARCHIVE;
        case "build.container" -> FontAwesome.CUBES;
        case "project.general" -> FontAwesome.CUBE;
        case "runtime.environment" -> FontAwesome.CODE;
        default -> switch (info.category()) {
            case "Artificial Intelligence" -> FontAwesome.MAGIC;
            case "Build" -> FontAwesome.ROCKET;
            case "Project" -> FontAwesome.CUBE;
            default -> FontAwesome.COG;
            };
        };
    }

    private static javax.swing.Icon icon(IconCode code, int size, Color color) {
        return ProjectPanelDisplay.icon(code, size, color);
    }

    /**
     * A flat section in the project panel's manner: the faintest wash and a
     * divider-weight edge, instead of NeuUI's raised card.
     */
    static void card(Graphics2D g2d, Rectangle rect) {
        card(g2d, rect, 0f);
    }

    static void card(Graphics2D g2d, Rectangle rect, float hover) {
        g2d.setColor(NeuUI.withAlpha(Color.white, 0.02f + 0.03f * hover));
        g2d.fill(NeuUI.round(rect, 14));
        g2d.setStroke(new java.awt.BasicStroke(1f));
        g2d.setColor(NeuUI.mix(NeuUI.DIVIDER, NeuUI.HAIRLINE, hover));
        g2d.draw(NeuUI.outline(rect, 14));
    }

    @Override
    public void think(Float delta) {
        if (motion.finished()) {
            finishClose();
            return;
        }
        caretTimer += delta;
        if (draggingSelection && activeEditor != null) {
            updateDragSelection(localMouse());
        }
        updateHoverCursor();
    }

    private void updateHoverCursor() {
        java.awt.Point mouse = localMouse();
        for (Rectangle bounds : textCursorBounds) {
            if (bounds.contains(mouse)) {
                hoverCursor = TEXT_FIELD_CURSOR;
                return;
            }
        }
        for (Rectangle bounds : buttonCursorBounds) {
            if (bounds.contains(mouse)) {
                hoverCursor = graphicsPanel.getHand();
                return;
            }
        }
        hoverCursor = graphicsPanel.getDef();
    }

    private void updateDragSelection(java.awt.Point mouse) {
        if (activeEditor == null) {
            return;
        }
        int target = activeEditor.multiline == null ? caretAtX(activeEditor, mouse.x)
                : activeEditor.multiline.hit(activeEditor, mouse.x, mouse.y);
        activeEditor.caret = target;
        activeEditor.selectionStart = dragAnchor;
        activeEditor.selectionEnd = target;
        caretVisible = true;
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        if (button != ButtonType.LEFT || !motion.interactive()) {
            return;
        }
        Vector2D local = mouse.sub(bounds.position);

        SettingsOverlay current = overlay;
        if (current != null) {
            if (closeBounds.contains(local.x, local.y)) {
                closeOverlay();
            } else {
                current.onMouseDown(this, local, overlayArea());
            }
            return;
        }
        if (closeBounds.contains(local.x, local.y) || cancelBounds.contains(local.x, local.y)) {
            cancel();
            return;
        }
        if (saveBounds.contains(local.x, local.y)) {
            close(true);
            return;
        }
        if (settingsSearch.bounds.contains(local.x, local.y)) {
            focusEditor(settingsSearch, (int) local.x);
            return;
        }
        for (PageHit hit : pageHits) {
            if (hit.bounds().contains(local.x, local.y)) {
                showPage(hit.page());
                activeEditor = null;
                draggingSelection = false;
                statusMessage = "";
                return;
            }
        }

        if (selectedPage != null) {
            selectedPage.onMouseDown(this, local, pageArea());
        }
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        if (button == ButtonType.LEFT) {
            draggingSelection = false;
        }
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        Vector2D local = mouse.sub(bounds.position);
        SettingsOverlay current = overlay;
        if (current != null) {
            current.onScroll(this, amount, overlayArea());
            return;
        }
        if (local.x >= 0 && local.x < SIDEBAR_WIDTH && local.y > HEADER_HEIGHT + 50
                && local.y < HEIGHT - FOOTER_HEIGHT) {
            sidebarScrollTarget = Math.max(0, Math.min(sidebarMaxScroll, sidebarScrollTarget - amount * 34));
            return;
        }
        if (selectedPage != null && pageArea().contains(local.x, local.y)) {
            selectedPage.onScroll(this, amount, pageArea());
        }
    }

    @Override
    public void onFocus() {
    }

    public void focusEditor(TextEditor editor, int mouseX) {
        focusAt(editor, caretAtX(editor, mouseX));
    }

    private void focusAt(TextEditor editor, int clickedCaret) {
        if (activeEditor != editor) {
            motion.reset("caret");
        }
        activeEditor = editor;
        long now = System.currentTimeMillis();
        if (lastClickedEditor == editor && now - lastClickTime <= 400L) {
            clickCount++;
        } else {
            clickCount = 1;
        }
        lastClickedEditor = editor;
        lastClickTime = now;

        if (clickCount == 2) {
            selectWordAt(editor, clickedCaret);
            draggingSelection = false;
        } else if (clickCount >= 3) {
            editor.selectionStart = 0;
            editor.selectionEnd = editor.value.length();
            editor.caret = editor.value.length();
            draggingSelection = false;
            clickCount = 0;
        } else {
            editor.clearSelection();
            editor.caret = clickedCaret;
            dragAnchor = clickedCaret;
            editor.selectionStart = clickedCaret;
            editor.selectionEnd = clickedCaret;
            draggingSelection = true;
        }
        caretVisible = true;
        caretTimer = 0f;
        takeFocus();
    }

    public void focusEditor(TextEditor editor) {
        if (activeEditor != editor) {
            motion.reset("caret");
        }
        activeEditor = editor;
        editor.caret = editor.value.length();
        editor.clearSelection();
        draggingSelection = false;
        caretVisible = true;
        caretTimer = 0f;
        takeFocus();
    }

    public void clearEditorFocus() {
        activeEditor = null;
        draggingSelection = false;
    }

    private void selectWordAt(TextEditor editor, int caret) {
        if (editor.value.isEmpty()) {
            editor.clearSelection();
            editor.caret = 0;
            return;
        }
        int index = Math.max(0, Math.min(caret, editor.value.length() - 1));
        boolean word = isWordCharacter(editor.value.charAt(index));
        int start = index;
        int end = index + 1;
        while (start > 0 && isWordCharacter(editor.value.charAt(start - 1)) == word) {
            start--;
        }
        while (end < editor.value.length() && isWordCharacter(editor.value.charAt(end)) == word) {
            end++;
        }
        editor.selectionStart = start;
        editor.selectionEnd = end;
        editor.caret = end;
    }

    private static boolean isWordCharacter(char character) {
        return Character.isLetterOrDigit(character) || character == '_';
    }

    public boolean isActive(TextEditor editor) {
        return activeEditor == editor;
    }

    /** Wrapped rows keep offsets into the original text so copying never adds soft breaks. */
    private static final class MultilineLayout {
        private record Row(int start, int end) {}
        private final List<Row> rows = new ArrayList<>();
        private FontMetrics metrics;
        private String text;
        private int width, lineHeight, visibleRows, first, lastCaret = -1;

        private void layout(TextEditor editor, FontMetrics fm) {
            int available = editor.bounds.width - 28;
            if (editor.value == text && width == available && metrics == fm) return;
            metrics = fm;
            text = editor.value;
            width = available;
            lineHeight = fm.getHeight() + 3;
            visibleRows = Math.max(1, (editor.bounds.height - 16) / lineHeight);
            rows.clear();
            int start = 0;
            while (start < text.length()) {
                int end = start, space = -1, pixels = 0;
                while (end < text.length() && text.charAt(end) != '\n') {
                    int cp = text.codePointAt(end);
                    pixels += fm.charWidth(cp);
                    if (pixels > width && end > start) {
                        if (space > start) end = space;
                        break;
                    }
                    end += Character.charCount(cp);
                    if (Character.isWhitespace(cp)) space = end;
                }
                rows.add(new Row(start, end));
                start = end < text.length() && text.charAt(end) == '\n' ? end + 1 : end;
            }
            if (text.isEmpty() || text.endsWith("\n")) rows.add(new Row(text.length(), text.length()));
            scroll(0);
        }

        private void scroll(int delta) {
            first = Math.max(0, Math.min(rows.size() - visibleRows, first + delta));
        }

        private int rowAt(int offset) {
            int i = 0;
            while (i + 1 < rows.size() && rows.get(i + 1).start <= offset) i++;
            return i;
        }

        private int x(Row row, int offset) {
            return metrics.stringWidth(text.substring(row.start, Math.clamp(offset, row.start, row.end)));
        }

        private int offset(int index, int pixels) {
            Row row = rows.get(index);
            int pos = row.start;
            while (pos < row.end) {
                int next = text.offsetByCodePoints(pos, 1);
                if (pixels < (x(row, pos) + x(row, next)) / 2) break;
                pos = next;
            }
            // At a soft break the boundary itself belongs to the following row.
            if (index + 1 < rows.size() && pos == rows.get(index + 1).start)
                return text.offsetByCodePoints(pos, -1);
            return pos;
        }

        private int hit(TextEditor editor, int mouseX, int mouseY) {
            layout(editor, metrics);
            int row = first + Math.floorDiv(mouseY - editor.bounds.y - 8, lineHeight);
            return offset(Math.clamp(row, 0, rows.size() - 1), mouseX - editor.bounds.x - 11);
        }

        private int vertical(TextEditor editor, int direction) {
            layout(editor, metrics);
            int row = rowAt(editor.caret);
            int target = Math.clamp(row + direction, 0, rows.size() - 1);
            return offset(target, x(rows.get(row), editor.caret));
        }
    }

    void focusEditor(TextEditor editor, int mouseX, int mouseY) {
        if (editor.multiline == null) focusEditor(editor, mouseX);
        else focusAt(editor, editor.multiline.hit(editor, mouseX, mouseY));
    }

    void drawMultiline(Graphics2D g, TextEditor editor, Rectangle rect) {
        registerTextCursorBounds(rect);
        editor.bounds = rect;
        boolean active = isActive(editor);
        NeuUI.input(g, rect, motion.glide(editor, active ? 1f : 0f, 20f), false);
        g.setFont(NeuUI.bodyFont());
        MultilineLayout lines = editor.multiline;
        lines.layout(editor, g.getFontMetrics());
        int current = lines.rowAt(editor.caret);
        if (active && lines.lastCaret != editor.caret) {
            lines.first = Math.clamp(lines.first, current - lines.visibleRows + 1, current);
        }
        lines.lastCaret = active ? editor.caret : -1;
        int x = rect.x + 11, top = rect.y + 8;
        Shape clip = g.getClip();
        g.clipRect(rect.x + 5, top, rect.width - 10, rect.height - 16);
        for (int i = lines.first; i < Math.min(lines.rows.size(), lines.first + lines.visibleRows); i++) {
            var row = lines.rows.get(i);
            int y = top + (i - lines.first) * lines.lineHeight;
            if (active && editor.hasSelection() && editor.selectionLow() <= row.end()
                    && editor.selectionHigh() > row.start()) {
                int from = lines.x(row, editor.selectionLow());
                int to = lines.x(row, editor.selectionHigh());
                NeuUI.textSelection(g, x + from, y, Math.max(2, to - from), lines.lineHeight);
            }
            g.setColor(lines.text.isEmpty() ? DIM : TEXT);
            g.drawString(lines.text.isEmpty() ? editor.placeholder : lines.text.substring(row.start(), row.end()),
                    x, y + lines.metrics.getAscent());
            if (active && !editor.hasSelection() && i == current)
                NeuUI.caret(g, motion, x + lines.x(row, editor.caret), y, lines.lineHeight - 2, caretTimer);
        }
        g.setClip(clip);
        NeuUI.scrollThumb(g, rect.x + rect.width - 8, top, lines.visibleRows * lines.lineHeight,
                lines.rows.size() * lines.lineHeight, lines.first * lines.lineHeight);
    }

    public void drawTextInput(Graphics2D g2d, TextEditor editor, Rectangle rect, boolean error) {
        registerTextCursorBounds(rect);
        editor.bounds = new Rectangle(rect);
        boolean active = activeEditor == editor;
        NeuUI.input(g2d, rect, motion.glide(editor, active ? 1f : 0f, 20f), error);

        g2d.setFont(NeuUI.bodyFont());
        FontMetrics fm = g2d.getFontMetrics();
        int innerWidth = Math.max(1, rect.width - 18);
        String value = editor.value;
        if (active) {
            editor.visibleStart = visibleStart(fm, value, editor.caret, innerWidth);
        } else {
            editor.visibleStart = 0;
        }
        int visibleEnd = visibleEnd(fm, value, editor.visibleStart, innerWidth);
        String visible = value.substring(editor.visibleStart, visibleEnd);
        int baseline = rect.y + (rect.height + fm.getAscent() - fm.getDescent()) / 2;

        Shape oldClip = g2d.getClip();
        g2d.clipRect(rect.x + 8, rect.y + 2, innerWidth + 1, rect.height - 4);
        if (visible.isEmpty() && !editor.placeholder.isEmpty()) {
            g2d.setColor(DIM);
            g2d.drawString(editor.placeholder, rect.x + 11, baseline);
        } else {
            int textX = rect.x + 11;
            if (editor.hasSelection()) {
                int low = Math.max(editor.visibleStart, editor.selectionLow());
                int high = Math.min(visibleEnd, editor.selectionHigh());
                if (low < high) {
                    int selectionX = textX + fm.stringWidth(value.substring(editor.visibleStart, low));
                    int selectionWidth = fm.stringWidth(value.substring(low, high));
                    NeuUI.textSelection(g2d, selectionX, rect.y + 7, selectionWidth, rect.height - 14);
                }
            }
            g2d.setColor(TEXT);
            g2d.drawString(visible, textX, baseline);
        }

        if (active && !editor.hasSelection()) {
            // Caret glides to its spot and pulses softly, Spotlight style
            float targetX = rect.x + 11
                    + fm.stringWidth(value.substring(editor.visibleStart, Math.min(editor.caret, visibleEnd)));
            NeuUI.caret(g2d, motion, targetX, rect.y + 8, rect.height - 16, caretTimer);
        }
        g2d.setClip(oldClip);
    }

    public void drawButton(Graphics2D g2d, Rectangle rect, String label, boolean emphasized) {
        drawButton(g2d, rect, label, emphasized ? NeuUI.ButtonStyle.PRIMARY : NeuUI.ButtonStyle.SECONDARY);
    }

    public void drawButton(Graphics2D g2d, Rectangle rect, String label, NeuUI.ButtonStyle style) {
        registerButtonCursorBounds(rect);
        NeuUI.button(g2d, rect, label, style, hover(NeuUI.key(label, rect), rect));
    }

    private int caretAtX(TextEditor editor, int mouseX) {
        FontMetrics fm = graphicsPanel.getFontMetrics(Neu.font_small);
        int relative = mouseX - editor.bounds.x - 9;
        int start = Math.max(0, Math.min(editor.visibleStart, editor.value.length()));
        if (relative <= 0) {
            return start;
        }
        int previousWidth = 0;
        for (int i = start + 1; i <= editor.value.length(); i++) {
            int width = fm.stringWidth(editor.value.substring(start, i));
            if (relative < previousWidth + (width - previousWidth) / 2) {
                return i - 1;
            }
            if (relative <= width) {
                return i;
            }
            previousWidth = width;
        }
        return editor.value.length();
    }

    private static int visibleStart(FontMetrics fm, String value, int caret, int width) {
        int start = 0;
        caret = Math.max(0, Math.min(caret, value.length()));
        while (start < caret && fm.stringWidth(value.substring(start, caret)) > width) {
            start++;
        }
        return start;
    }

    private static int visibleEnd(FontMetrics fm, String value, int start, int width) {
        int end = start;
        while (end < value.length() && fm.stringWidth(value.substring(start, end + 1)) <= width) {
            end++;
        }
        return end;
    }

    java.awt.Point localMouse() {
        Vector2D mouse = getCamera().getWorldMouse().sub(bounds.position);
        return new java.awt.Point((int) mouse.x, (int) mouse.y);
    }

    @Override
    public void keyPressed(KeyEvent event) {
        if (motion.isClosing() || !showing) {
            return;
        }
        SettingsOverlay current = overlay;
        if (current != null && current.onKeyPressed(this, event)) {
            return;
        }
        boolean command = event.isControlDown() || event.isMetaDown();
        if (command && event.getKeyCode() == KeyEvent.VK_S) {
            close(true);
            return;
        }
        if (event.getKeyCode() == KeyEvent.VK_ESCAPE) {
            cancel();
            return;
        }
        if (activeEditor == null) {
            return;
        }
        TextEditor editor = activeEditor;

        if (command && event.getKeyCode() == KeyEvent.VK_Z) {
            if (event.isShiftDown()) {
                editor.redo();
            } else {
                editor.undo();
            }
            draggingSelection = false;
            return;
        }
        if (command && event.getKeyCode() == KeyEvent.VK_Y) {
            editor.redo();
            draggingSelection = false;
            return;
        }

        if (command && event.getKeyCode() == KeyEvent.VK_A) {
            editor.selectionStart = 0;
            editor.selectionEnd = editor.value.length();
            editor.caret = editor.value.length();
            return;
        }
        if (command && event.getKeyCode() == KeyEvent.VK_C) {
            copySelection(editor, false);
            return;
        }
        if (command && event.getKeyCode() == KeyEvent.VK_X) {
            copySelection(editor, true);
            return;
        }
        if (command && event.getKeyCode() == KeyEvent.VK_V) {
            replaceSelection(editor, clipboardText());
            return;
        }

        switch (event.getKeyCode()) {
        case KeyEvent.VK_LEFT -> moveCaret(editor, editor.caret - 1, event.isShiftDown());
        case KeyEvent.VK_RIGHT -> moveCaret(editor, editor.caret + 1, event.isShiftDown());
        case KeyEvent.VK_UP, KeyEvent.VK_DOWN -> {
            if (editor.multiline != null) {
                int direction = event.getKeyCode() == KeyEvent.VK_UP ? -1 : 1;
                moveCaret(editor, editor.multiline.vertical(editor, direction), event.isShiftDown());
            }
        }
        case KeyEvent.VK_HOME -> moveCaret(editor, 0, event.isShiftDown());
        case KeyEvent.VK_END -> moveCaret(editor, editor.value.length(), event.isShiftDown());
        case KeyEvent.VK_BACK_SPACE -> backspace(editor);
        case KeyEvent.VK_DELETE -> deleteForward(editor);
        case KeyEvent.VK_ENTER -> {
            if (editor.multiline != null) replaceSelection(editor, "\n");
            else activeEditor = null;
        }
        default -> { }
        }
        caretVisible = true;
        caretTimer = 0f;
    }

    private void moveCaret(TextEditor editor, int target, boolean selecting) {
        target = Math.max(0, Math.min(target, editor.value.length()));
        if (selecting) {
            if (editor.selectionStart < 0) {
                editor.selectionStart = editor.caret;
            }
            editor.selectionEnd = target;
        } else {
            editor.clearSelection();
        }
        editor.caret = target;
    }

    private void backspace(TextEditor editor) {
        if (editor.hasSelection()) {
            replaceSelection(editor, "");
        } else if (editor.caret > 0) {
            editor.checkpoint();
            editor.value = editor.value.substring(0, editor.caret - 1) + editor.value.substring(editor.caret);
            editor.caret--;
            editor.changed();
        }
    }

    private void deleteForward(TextEditor editor) {
        if (editor.hasSelection()) {
            replaceSelection(editor, "");
        } else if (editor.caret < editor.value.length()) {
            editor.checkpoint();
            editor.value = editor.value.substring(0, editor.caret) + editor.value.substring(editor.caret + 1);
            editor.changed();
        }
    }

    private void replaceSelection(TextEditor editor, String replacement) {
        replacement = replacement == null ? "" : replacement.replace("\r\n", "\n").replace('\r', '\n');
        if (editor.multiline == null) replacement = replacement.replace("\n", "");
        int start = editor.hasSelection() ? editor.selectionLow() : editor.caret;
        int end = editor.hasSelection() ? editor.selectionHigh() : editor.caret;
        String updated = editor.value.substring(0, start) + replacement + editor.value.substring(end);
        if (updated.equals(editor.value)) {
            return;
        }
        editor.checkpoint();
        editor.value = updated;
        editor.caret = start + replacement.length();
        editor.clearSelection();
        editor.changed();
    }

    private void copySelection(TextEditor editor, boolean cut) {
        if (!editor.hasSelection()) {
            return;
        }
        String selected = editor.value.substring(editor.selectionLow(), editor.selectionHigh());
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(selected), null);
        } catch (Exception ignored) {
            return;
        }
        if (cut) {
            replaceSelection(editor, "");
        }
    }

    private static String clipboardText() {
        try {
            Object value = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
            return value == null ? "" : value.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    @Override
    public void keyTyped(KeyEvent event) {
        if (activeEditor == null || event.isControlDown() || event.isMetaDown()) {
            return;
        }
        char character = event.getKeyChar();
        if (character != KeyEvent.CHAR_UNDEFINED && !Character.isISOControl(character)) {
            replaceSelection(activeEditor, String.valueOf(character));
            caretVisible = true;
            caretTimer = 0f;
        }
    }

    @Override
    public void keyReleased(KeyEvent event) {
    }

    private abstract class FormPage implements SettingsPage {
        protected Rectangle cardBounds = new Rectangle();

        protected int drawHeader(Graphics2D g2d, Rectangle area) {
            PageInfo info = info();
            g2d.setFont(Neu.font_small_bold.deriveFont(16f));
            g2d.setColor(TEXT);
            g2d.drawString(info.title(), area.x, area.y + 18);
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString(clipText(g2d.getFontMetrics(), info.description(), area.width), area.x, area.y + 40);
            return area.y + 62;
        }

        protected void drawCard(Graphics2D g2d, Rectangle card) {
            cardBounds = new Rectangle(card);
            card(g2d, card);
        }

        /** A field's label and help line, clipped to the card's right edge. */
        protected void drawFieldLabel(Graphics2D g2d, String label, String help, int x, int y) {
            int width = cardBounds.width > 0 ? cardBounds.x + cardBounds.width - 20 - x : Integer.MAX_VALUE;
            drawFieldLabel(g2d, label, help, x, y, width);
        }

        /**
         * A field's label and help line, clipped to {@code width} so a column's text
         * never runs into the column beside it.
         */
        protected void drawFieldLabel(Graphics2D g2d, String label, String help, int x, int y, int width) {
            g2d.setFont(NeuUI.buttonFont());
            g2d.setColor(TEXT);
            g2d.drawString(clipText(g2d.getFontMetrics(), label, width), x, y);
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString(clipText(g2d.getFontMetrics(), help, width), x, y + 18);
        }

        protected void drawCheckbox(Graphics2D g2d, Rectangle bounds, boolean checked, String label) {
            registerButtonCursorBounds(bounds);
            Rectangle box = new Rectangle(bounds.x, bounds.y + 3, 20, 20);
            float on = motion.glide("check:" + label, checked ? 1f : 0f, 20f);
            NeuUI.checkbox(g2d, box, on, hover("checkHover:" + label, bounds));
            g2d.setFont(NeuUI.buttonFont());
            g2d.setColor(TEXT);
            g2d.drawString(label, bounds.x + 30, bounds.y + 18);
        }
    }

    private final class GeneralPage extends FormPage {
        private Rectangle developerModeBounds = new Rectangle();
        private boolean developerMode = neu != null && neu.isDeveloperModeEnabled();
        private final TextEditor maxFrameRate = new TextEditor(
                String.valueOf(neu != null ? neu.getMaxFrameRate() : Neu.DEFAULT_MAX_FRAME_RATE),
                String.valueOf(Neu.DEFAULT_MAX_FRAME_RATE));
        private Rectangle frameRateResetBounds = new Rectangle();

        @Override
        public PageInfo info() {
            return new PageInfo("application.general", "General", "General", "General",
                    "Configure Neu's application-wide behavior.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            Rectangle card = new Rectangle(area.x, y, area.width, 112);
            drawCard(g2d, card);

            developerModeBounds = new Rectangle(card.x + 20, card.y + 20, card.width - 40, 64);
            drawCheckbox(g2d, developerModeBounds, developerMode, "Developer Mode");
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString("Show developer-only controls, including the Utilities menu.",
                    developerModeBounds.x + 29, developerModeBounds.y + 42);

            Rectangle performance = new Rectangle(area.x, card.y + card.height + 16, area.width, 133);
            drawCard(g2d, performance);
            int x = performance.x + 20;
            drawFieldLabel(g2d, "Maximum frame rate", "Frames per second, " + Neu.MIN_MAX_FRAME_RATE + " to "
                    + Neu.MAX_MAX_FRAME_RATE + ". Lower it to save power; logic always runs at 60 per second.", x,
                    performance.y + 28);
            drawTextInput(g2d, maxFrameRate, new Rectangle(x, performance.y + 57, 120, 38), validate() != null);
            frameRateResetBounds = new Rectangle(x + 136, performance.y + 58, 160, 36);
            drawButton(g2d, frameRateResetBounds, "Default (" + Neu.DEFAULT_MAX_FRAME_RATE + ")", false);
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            if (developerModeBounds.contains(local.x, local.y)) {
                developerMode = !developerMode;
                clearEditorFocus();
            } else if (maxFrameRate.bounds.contains(local.x, local.y)) {
                focusEditor(maxFrameRate, (int) local.x);
            } else if (frameRateResetBounds.contains(local.x, local.y)) {
                maxFrameRate.setValue(String.valueOf(Neu.DEFAULT_MAX_FRAME_RATE));
                clearEditorFocus();
            } else {
                clearEditorFocus();
            }
        }

        private Integer frameRate() {
            try {
                int value = Integer.parseInt(maxFrameRate.getValue().trim());
                return value >= Neu.MIN_MAX_FRAME_RATE && value <= Neu.MAX_MAX_FRAME_RATE ? value : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }

        @Override
        public String validate() {
            return frameRate() == null ? "Maximum frame rate must be a whole number from " + Neu.MIN_MAX_FRAME_RATE
                    + " to " + Neu.MAX_MAX_FRAME_RATE + "." : null;
        }

        @Override
        public void save() throws Exception {
            int fps = frameRate();
            LoomSettings.edit(json -> {
                json.put(Neu.DEVELOPER_MODE_SETTING, developerMode);
                json.put(Neu.MAX_FRAME_RATE_SETTING, fps);
            });
            maxFrameRate.setValue(String.valueOf(fps));
            maxFrameRate.markSaved();
            if (neu != null) {
                neu.setDeveloperModeEnabled(developerMode);
                neu.setMaxFrameRate(fps);
            }
        }
    }

    private final class SecurityPage extends FormPage {
        private ModelSecurity saved = tutorialPreview ? ModelSecurity.DEFAULT : ModelSecurity.load();
        private Mode mode = saved.mode();
        private boolean remote = saved.allowRemote();
        private boolean downloads = saved.askDownloads();
        private boolean remember = saved.rememberTrust();
        private final Rectangle[] modes = {new Rectangle(), new Rectangle(), new Rectangle()};
        private final Rectangle remoteBounds = new Rectangle(), downloadsBounds = new Rectangle(),
                rememberBounds = new Rectangle(), resetBounds = new Rectangle();

        @Override public PageInfo info() {
            return new PageInfo("application.security", "General", "Code Execution", "Code Execution Security",
                    "Control how Neu reviews and runs Python model modules. Code runs with your account’s permissions.");
        }

        @Override public void draw(SettingsDisplay host, Graphics2D g, Rectangle area) {
            int y = drawHeader(g, area);
            int x = area.x + 20, width = area.width - 40;
            drawCard(g, new Rectangle(area.x, y, area.width, 145));
            drawFieldLabel(g, "Unapproved model code", switch (mode) {
                case AGENT -> "Review automatically. Ask me if the agent flags a risk, fails or cannot decide.";
                case ASK -> "Ask me first. I can choose agent review for a module in the approval dialog.";
                case BLOCK -> "Prevent new model runs and package resolution, including previously trusted modules.";
            }, x, y + 26);
            int step = (width + 8) / modes.length;
            for (Mode choice : Mode.values()) {
                Rectangle button = modes[choice.ordinal()];
                button.setBounds(x + choice.ordinal() * step, y + 60, step - 8, 34);
                drawButton(g, button, switch (choice) {
                    case AGENT -> "Agent review";
                    case ASK -> "Ask first";
                    case BLOCK -> "Block execution";
                }, choice == mode);
            }
            g.setFont(NeuUI.smallFont());
            g.setColor(MUTED);
            g.drawString("The selected AI model receives the code and manifest. Reviews can miss unsafe code.", x, y + 121);

            y += 157;
            drawCard(g, new Rectangle(area.x, y, area.width, 204));
            option(g, remoteBounds, x, y + 12, width, remote, "Allow external review providers",
                    "Allow Codex, Claude, OpenRouter and Ollama. Turn off to use only Neu’s built-in local model or ask me.");
            option(g, downloadsBounds, x, y + 76, width, downloads, "Review downloads and dependencies myself",
                    "Ask me about unapproved modules that declare external model files or Python packages.");
            option(g, rememberBounds, x, y + 140, width, remember, "Remember approvals",
                    "Allow session and project trust and reuse agent verdicts. Turn off to ignore saved approvals.");

            y += 216;
            drawCard(g, new Rectangle(area.x, y, area.width, 70));
            resetBounds.setBounds(x + width - 160, y + 18, 160, 34);
            drawFieldLabel(g, "Approval history", "Forget all session decisions and saved project approvals.",
                    x, y + 27, width - 176);
            drawButton(g, resetBounds, "Clear approvals", NeuUI.ButtonStyle.DANGER);
        }

        private void option(Graphics2D g, Rectangle box, int x, int y, int width, boolean checked,
                String label, String help) {
            box.setBounds(x, y, width, 52);
            drawCheckbox(g, box, checked, label);
            g.setFont(NeuUI.smallFont());
            g.setColor(MUTED);
            g.drawString(clipText(g.getFontMetrics(), help, width - 30), x + 30, y + 40);
        }

        @Override public void onMouseDown(SettingsDisplay host, Vector2D point, Rectangle area) {
            if (tutorialPreview || graphicsPanel.getInputController().isManualMouseMode()) return;
            clearEditorFocus();
            for (Mode choice : Mode.values()) {
                if (modes[choice.ordinal()].contains(point.x, point.y)) mode = choice;
            }
            if (remoteBounds.contains(point.x, point.y)) remote = !remote;
            if (downloadsBounds.contains(point.x, point.y)) downloads = !downloads;
            if (rememberBounds.contains(point.x, point.y)) remember = !remember;
            if (resetBounds.contains(point.x, point.y)) {
                NeuModal.choose(graphicsPanel, "Clear all model approvals?",
                        "Immediately forget approvals for every project and graph. Running models will continue.",
                        choice -> {
                            if (choice != 1 || graphicsPanel.getInputController().isManualMouseMode()) return;
                            try {
                                ModelReview.resetAll();
                                statusMessage = "Model approvals cleared";
                                statusIsError = false;
                            } catch (IOException failure) {
                                statusMessage = "Could not clear approvals. " + failure.getMessage();
                                statusIsError = true;
                            }
                        }, "Cancel", "Clear approvals");
            }
        }

        @Override public void save() throws IOException {
            var updated = new ModelSecurity(mode, remote, downloads, remember);
            if (!updated.equals(saved)) {
                updated.save();
                saved = updated;
            }
        }
    }

    private final class AgentPage extends FormPage {
        private record EffortRow(String group, String label, String help) {
        }

        private record OptionHit(Rectangle bounds, String group, String value) {
        }

        private final EffortRow[] rows = {
                new EffortRow(AIChatDisplay.EFFORT_GROUP_OPENAI, "Codex", "OpenAI models via the Codex CLI."),
                new EffortRow(AIChatDisplay.EFFORT_GROUP_ANTHROPIC, "Claude Code",
                        "Anthropic models via Claude Code."),
                new EffortRow(AIChatDisplay.EFFORT_GROUP_OPENROUTER, "OpenRouter", "Set OPENROUTER_API_KEY in Runtime."),
                new EffortRow(AIChatDisplay.EFFORT_GROUP_LOCAL, "Local models", "Ollama and other local models.") };
        private final TextEditor instructions;
        private final TextEditor stepLimit;
        private final Rectangle defaultLimitBounds = new Rectangle();
        private final Rectangle unlimitedBounds = new Rectangle();
        private final LinkedHashMap<String, String> efforts = new LinkedHashMap<>();
        private final List<OptionHit> optionHits = new ArrayList<>();
        private final Rectangle effortCard = new Rectangle();

        private AgentPage() {
            JSONObject settings = readSettingsJson();
            Integer limit = AgentGuidance.parseStepLimit(settings.optString(AgentGuidance.STEP_LIMIT));
            stepLimit = new TextEditor(String.valueOf(tutorialPreview || limit == null
                    ? AgentGuidance.DEFAULT_STEP_LIMIT : limit), "Steps");
            instructions = TextEditor.multiline(tutorialPreview ? "Explain your changes before editing the graph."
                    : settings.optString(AgentGuidance.CUSTOM_INSTRUCTIONS, ""),
                    "Describe your preferences for the agent…");
            JSONObject saved = settings.optJSONObject(Neu.REASONING_EFFORT_SETTING);
            for (EffortRow row : rows) {
                String fallback = AIChatDisplay.defaultReasoningEffort(row.group());
                String value = saved == null ? fallback : saved.optString(row.group(), fallback);
                efforts.put(row.group(), AIChatDisplay.normalizeReasoningEffortForGroup(row.group(), value));
            }
        }

        @Override
        public PageInfo info() {
            return new PageInfo("ai.agent", "Artificial Intelligence", "AI Agent", "AI Agent",
                    "Set thinking levels, the step limit and custom instructions for the AI panel.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            int x = area.x + 20;

            effortCard.setBounds(area.x, y, area.width, 47 + rows.length * 44);
            drawCard(g2d, effortCard);
            optionHits.clear();
            int rowY = effortCard.y + 22;
            g2d.setFont(Neu.font_small_bold);
            g2d.setColor(TEXT);
            g2d.drawString("Thinking level", x, rowY);
            rowY += 15;
            for (EffortRow row : rows) {
                g2d.setFont(NeuUI.smallFont());
                g2d.setColor(TEXT);
                g2d.drawString(row.label(), x, rowY + 14);
                g2d.setColor(MUTED);
                g2d.drawString(row.help(), x, rowY + 32);
                int optionX = x + 230;
                String[] options = AIChatDisplay.reasoningEffortOptions(row.group());
                int optionW = Math.max(56, Math.min(80, (effortCard.x + effortCard.width - 20 - optionX) / options.length - 6));
                for (String option : options) {
                    Rectangle bounds = new Rectangle(optionX, rowY, optionW, 32);
                    drawButton(g2d, bounds, option, option.equals(efforts.get(row.group())));
                    optionHits.add(new OptionHit(bounds, row.group(), option));
                    optionX += optionW + 6;
                }
                rowY += 44;
            }

            int top = effortCard.y + effortCard.height + 10;
            Rectangle limitCard = new Rectangle(area.x, top, area.width, 66);
            drawCard(g2d, limitCard);
            int inputX = area.x + area.width - 20 - 342;
            drawFieldLabel(g2d, "Step limit per message", "OpenRouter and local models. Use 0 for unlimited.",
                    x, top + 24, inputX - x - 8);
            Integer limit = AgentGuidance.parseStepLimit(stepLimit.value);
            drawTextInput(g2d, stepLimit, new Rectangle(inputX, top + 16, 100, 34), limit == null);
            defaultLimitBounds.setBounds(inputX + 108, top + 16, 126, 34);
            unlimitedBounds.setBounds(inputX + 242, top + 16, 100, 34);
            drawButton(g2d, defaultLimitBounds, "Default (" + AgentGuidance.DEFAULT_STEP_LIMIT + ")", false);
            drawButton(g2d, unlimitedBounds, "Unlimited", limit != null && limit == 0);

            top = limitCard.y + limitCard.height + 10;
            Rectangle card = new Rectangle(area.x, top, area.width, area.y + area.height - top);
            drawCard(g2d, card);
            drawFieldLabel(g2d, "Custom instructions",
                    "Saved instructions apply to every chat from the next message. Leave blank to clear.", x, top + 24);
            drawMultiline(g2d, instructions, new Rectangle(x, top + 54, card.width - 40, card.height - 68));
        }

        @Override
        public void onScroll(SettingsDisplay host, int amount, Rectangle area) {
            instructions.scroll(amount);
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            clearEditorFocus();
            if (stepLimit.bounds.contains(local.x, local.y)) {
                focusEditor(stepLimit, (int) local.x);
                return;
            }
            if (defaultLimitBounds.contains(local.x, local.y)) {
                stepLimit.setValue(String.valueOf(AgentGuidance.DEFAULT_STEP_LIMIT));
                return;
            }
            if (unlimitedBounds.contains(local.x, local.y)) {
                stepLimit.setValue("0");
                return;
            }
            if (instructions.bounds.contains(local.x, local.y)) {
                focusEditor(instructions, (int) local.x, (int) local.y);
                return;
            }
            for (OptionHit hit : optionHits) {
                if (hit.bounds().contains(local.x, local.y)) {
                    efforts.put(hit.group(), hit.value());
                    return;
                }
            }
        }

        @Override
        public String validate() {
            return AgentGuidance.parseStepLimit(stepLimit.value) == null
                    ? "Enter a whole number of steps from 1 to 2,147,483,647, or 0 for unlimited." : null;
        }

        @Override
        public void save() throws Exception {
            int limit = AgentGuidance.parseStepLimit(stepLimit.value);
            LoomSettings.edit(json -> {
                json.put(AgentGuidance.STEP_LIMIT, limit);
                if (instructions.value.isBlank()) json.remove(AgentGuidance.CUSTOM_INSTRUCTIONS);
                else json.put(AgentGuidance.CUSTOM_INSTRUCTIONS, instructions.value);
                json.remove("ai_agent_mode");
                json.put(Neu.REASONING_EFFORT_SETTING, new JSONObject(efforts));
            });
            stepLimit.setValue(String.valueOf(limit));
            stepLimit.markSaved();
            if (neu != null) {
                neu.applyAiSettings();
            }
        }
    }

    private final class ClaudeCodePage extends FormPage {
        private final class ConfigEntry {
            private final String id;
            private final TextEditor label;
            private final TextEditor path;
            private boolean confirmDelete;

            private ConfigEntry(String id, String label, String path) {
                this.id = id;
                this.label = new TextEditor(label, "Label, e.g. Work");
                this.path = new TextEditor(path, "Path to a CLAUDE_CONFIG_DIR folder");
            }
        }

        private record ConfigHit(ConfigEntry entry, Rectangle label, Rectangle path, Rectangle browse,
                Rectangle delete) {
        }

        private final List<ConfigEntry> entries = new ArrayList<>();
        private final List<ConfigHit> rowHits = new ArrayList<>();
        private Rectangle addBounds = new Rectangle();
        private Rectangle listBounds = new Rectangle();
        private int scrollOffset;
        private int maxScroll;

        private ClaudeCodePage() {
            if (tutorialPreview) {
                entries.add(new ConfigEntry("example", "Work",
                        new File(System.getProperty("user.home"), ".claude-work").getAbsolutePath()));
                return;
            }
            JSONArray saved = readSettingsJson().optJSONArray(ClaudeConfigProfile.SETTINGS_KEY);
            for (ClaudeConfigProfile profile : ClaudeConfigProfile.fromJson(saved)) {
                entries.add(new ConfigEntry(profile.id(), profile.label(), profile.path()));
            }
        }

        @Override
        public PageInfo info() {
            return new PageInfo("ai.claude", "Artificial Intelligence", "Claude Code", "Claude Code",
                    "Label Claude Code config directories (CLAUDE_CONFIG_DIR), e.g. one per account.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            addBounds = new Rectangle(area.x + area.width - 136, y, 136, 36);
            drawButton(g2d, addBounds, "+ Add config", false);
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString("\"Default\" is always available and uses Claude Code's usual config.", area.x, y + 15);
            g2d.drawString("Pick one in the AI panel. It locks for the session; clear the chat to switch.",
                    area.x, y + 32);

            int tableY = y + 50;
            int listHeight = area.y + area.height - (tableY + 25) - 10;
            listBounds = new Rectangle(area.x, tableY + 25, area.width, listHeight);
            g2d.setFont(NeuUI.labelFont());
            g2d.setColor(DIM);
            g2d.drawString("LABEL", area.x + 12, tableY + 14);
            g2d.drawString("CONFIG DIRECTORY", area.x + 202, tableY + 14);

            card(g2d, listBounds);

            int rowHeight = 46;
            maxScroll = Math.max(0, entries.size() * rowHeight + 10 - listBounds.height);
            scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
            rowHits.clear();

            if (entries.isEmpty()) {
                g2d.setFont(Neu.font_small);
                g2d.setColor(MUTED);
                g2d.drawString("No configs yet. Add one to choose between Claude accounts in the AI panel.",
                        listBounds.x + 14, listBounds.y + 30);
            }

            Shape oldClip = g2d.getClip();
            g2d.clipRect(listBounds.x + 1, listBounds.y + 1, listBounds.width - 2, listBounds.height - 2);
            int rowY = listBounds.y + 6 - scrollOffset;
            for (ConfigEntry entry : entries) {
                Rectangle labelRect = new Rectangle(listBounds.x + 10, rowY, 180, 36);
                Rectangle deleteRect = new Rectangle(listBounds.x + listBounds.width - 82, rowY, 70, 36);
                Rectangle browseRect = new Rectangle(deleteRect.x - 80, rowY, 72, 36);
                Rectangle pathRect = new Rectangle(labelRect.x + labelRect.width + 10, rowY,
                        browseRect.x - (labelRect.x + labelRect.width + 18), 36);
                if (rowY + 36 >= listBounds.y && rowY <= listBounds.y + listBounds.height) {
                    drawTextInput(g2d, entry.label, labelRect, false);
                    drawTextInput(g2d, entry.path, pathRect, !tutorialPreview && isMissingDirectory(entry));
                    drawButton(g2d, browseRect, "Browse", false);
                    drawButton(g2d, deleteRect, entry.confirmDelete ? "Delete?" : "Remove",
                            entry.confirmDelete ? NeuUI.ButtonStyle.DANGER_FILLED : NeuUI.ButtonStyle.DANGER);
                    rowHits.add(new ConfigHit(entry, labelRect, pathRect, browseRect, deleteRect));
                }
                rowY += rowHeight;
            }
            g2d.setClip(oldClip);

            if (maxScroll > 0) {
                int thumbHeight = Math.max(24, listBounds.height * listBounds.height / (listBounds.height + maxScroll));
                int thumbY = listBounds.y + (scrollOffset * (listBounds.height - thumbHeight)) / maxScroll;
                NeuUI.scrollThumb(g2d, listBounds.x + listBounds.width - 5 - 2, thumbY + 2, thumbHeight - 4);
            }
        }

        private boolean isMissingDirectory(ConfigEntry entry) {
            String path = entry.path.getValue().trim();
            return !path.isEmpty() && !new File(path).isDirectory();
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            if (addBounds.contains(local.x, local.y)) {
                ConfigEntry entry = new ConfigEntry(ClaudeConfigProfile.create("", "").id(), "", "");
                entries.add(entry);
                scrollOffset = Integer.MAX_VALUE;
                focusEditor(entry.label);
                return;
            }
            for (ConfigHit hit : rowHits) {
                if (hit.label().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(hit.entry());
                    focusEditor(hit.entry().label, (int) local.x);
                    return;
                }
                if (hit.path().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(hit.entry());
                    focusEditor(hit.entry().path, (int) local.x);
                    return;
                }
                if (hit.browse().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(null);
                    clearEditorFocus();
                    browseDirectory(hit.entry().path, "Select Claude Config Directory");
                    return;
                }
                if (hit.delete().contains(local.x, local.y)) {
                    if (hit.entry().confirmDelete) {
                        clearEditorFocus();
                        entries.remove(hit.entry());
                    } else {
                        cancelDeleteConfirmations(hit.entry());
                        hit.entry().confirmDelete = true;
                    }
                    return;
                }
            }
            cancelDeleteConfirmations(null);
            clearEditorFocus();
        }

        @Override
        public void onScroll(SettingsDisplay host, int amount, Rectangle area) {
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset - amount * 34));
        }

        @Override
        public String validate() {
            Set<String> labels = new HashSet<>();
            for (ConfigEntry entry : entries) {
                String label = entry.label.getValue().trim();
                String path = entry.path.getValue().trim();
                if (label.isEmpty() && path.isEmpty()) {
                    continue; // blank rows are dropped on save
                }
                if (path.isEmpty()) {
                    return "Claude config \"" + label + "\" needs a directory.";
                }
                if (isNewMissingDirectory(entry.path)) {
                    return "Claude config directory does not exist: " + path;
                }
                String key = (label.isEmpty() ? path : label).toLowerCase(Locale.ROOT);
                if (!labels.add(key)) {
                    return "Claude config labels must be unique: " + (label.isEmpty() ? path : label);
                }
            }
            return null;
        }

        @Override
        public void save() throws Exception {
            List<ClaudeConfigProfile> profiles = new ArrayList<>();
            for (ConfigEntry entry : entries) {
                String path = entry.path.getValue().trim();
                if (!path.isEmpty()) {
                    profiles.add(new ClaudeConfigProfile(entry.id, entry.label.getValue(),
                            new File(path).getAbsolutePath()));
                }
                entry.path.markSaved();
            }
            LoomSettings.edit(json -> json.put(ClaudeConfigProfile.SETTINGS_KEY, ClaudeConfigProfile.toJson(profiles)));
            if (neu != null) {
                neu.applyAiSettings();
            }
        }

        private void cancelDeleteConfirmations(ConfigEntry except) {
            for (ConfigEntry entry : entries) {
                if (entry != except) {
                    entry.confirmDelete = false;
                }
            }
        }
    }

    /**
     * .neu files the AI agent may run as tools. Each row: an on/off checkbox, the
     * tool name the agent calls, the file, and what it does (which the agent reads
     * to decide when to use it). The graph's Module Inputs become the arguments.
     */
    private final class AgentToolsPage extends FormPage {
        private final class AgentToolEntry {
            private final String id;
            private final TextEditor name;
            private final TextEditor path;
            private final TextEditor description;
            private boolean enabled;
            private boolean confirmDelete;

            private AgentToolEntry(CustomAgentTool tool) {
                this.id = tool.id();
                this.name = new TextEditor(tool.name(), "tool_name");
                this.path = new TextEditor(tool.path(), "Path to a .neu file");
                this.description = new TextEditor(tool.description(),
                        "What it does and when the agent should use it");
                this.enabled = tool.enabled();
            }
        }

        private record AgentToolHit(AgentToolEntry entry, Rectangle toggle, Rectangle name, Rectangle path,
                Rectangle browse, Rectangle delete, Rectangle description) {
        }

        private static final int ROW_HEIGHT = 118;

        private final List<AgentToolEntry> entries = new ArrayList<>();
        private final List<AgentToolHit> rowHits = new ArrayList<>();
        private Rectangle addBounds = new Rectangle();
        private Rectangle listBounds = new Rectangle();
        private int scrollOffset;
        private int maxScroll;

        private AgentToolsPage() {
            for (CustomAgentTool tool : CustomAgentTool.fromJson(
                    readSettingsJson().optJSONArray(CustomAgentTool.SETTINGS_KEY))) {
                entries.add(new AgentToolEntry(tool));
            }
        }

        @Override
        public PageInfo info() {
            return new PageInfo("ai.agent-tools", "Artificial Intelligence", "Agent Tools", "Agent Tools",
                    "Give the AI agent your own .neu graphs as tools it can call.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            addBounds = new Rectangle(area.x + area.width - 136, y, 136, 36);
            drawButton(g2d, addBounds, "+ Add tool", true);
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            FontMetrics metrics = g2d.getFontMetrics();
            int helpWidth = addBounds.x - area.x - 16;
            int lineHeight = Math.max(17, metrics.getHeight());
            int helpY = y;
            for (String hint : List.of("Module Inputs define tool arguments. Module Outputs define the result.",
                    "Untick a tool to hide it from the agent starting with the next message.")) {
                for (String line : wrapLines(metrics, hint, helpWidth, Integer.MAX_VALUE)) {
                    g2d.drawString(line, area.x, helpY + metrics.getAscent());
                    helpY += lineHeight;
                }
            }

            int tableY = Math.max(addBounds.y + addBounds.height, helpY) + 14;
            int listHeight = area.y + area.height - (tableY + 25) - 10;
            listBounds = new Rectangle(area.x, tableY + 25, area.width, listHeight);
            g2d.setFont(NeuUI.labelFont());
            g2d.setColor(DIM);
            g2d.drawString("ON", area.x + 10, tableY + 14);
            g2d.drawString("TOOL NAME", area.x + 44, tableY + 14);
            g2d.drawString(".NEU FILE  /  DESCRIPTION", area.x + 236, tableY + 14);

            card(g2d, listBounds);

            maxScroll = Math.max(0, entries.size() * ROW_HEIGHT + 10 - listBounds.height);
            scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
            rowHits.clear();

            if (entries.isEmpty()) {
                g2d.setFont(Neu.font_small);
                g2d.setColor(MUTED);
                g2d.drawString("No agent tools yet. Use + Add tool to pick a .neu file.", listBounds.x + 14,
                        listBounds.y + 30);
            }

            Shape oldClip = g2d.getClip();
            g2d.clipRect(listBounds.x + 1, listBounds.y + 1, listBounds.width - 2, listBounds.height - 2);
            int rowY = listBounds.y + 8 - scrollOffset;
            for (int i = 0; i < entries.size(); i++) {
                AgentToolEntry entry = entries.get(i);
                Rectangle toggleRect = new Rectangle(listBounds.x + 6, rowY, 30, 36);
                Rectangle nameRect = new Rectangle(listBounds.x + 44, rowY, 180, 36);
                Rectangle deleteRect = new Rectangle(listBounds.x + listBounds.width - 82, rowY, 70, 36);
                Rectangle browseRect = new Rectangle(deleteRect.x - 80, rowY, 72, 36);
                Rectangle pathRect = new Rectangle(nameRect.x + nameRect.width + 10, rowY,
                        browseRect.x - (nameRect.x + nameRect.width + 18), 36);
                Rectangle descriptionRect = new Rectangle(pathRect.x, rowY + 44,
                        deleteRect.x + deleteRect.width - pathRect.x, 36);
                if (rowY + ROW_HEIGHT >= listBounds.y && rowY <= listBounds.y + listBounds.height) {
                    if (i > 0) {
                        NeuUI.divider(g2d, listBounds.x + 10, rowY - 8, listBounds.width - 20);
                    }
                    registerButtonCursorBounds(toggleRect);
                    Rectangle box = new Rectangle(toggleRect.x + 5, toggleRect.y + 8, 20, 20);
                    NeuUI.checkbox(g2d, box, motion.glide("agentToolOn:" + entry.id, entry.enabled ? 1f : 0f, 20f),
                            hover("agentToolHover:" + entry.id, toggleRect));

                    java.awt.Composite oldComposite = g2d.getComposite();
                    if (!entry.enabled) {
                        g2d.setComposite(java.awt.AlphaComposite.getInstance(java.awt.AlphaComposite.SRC_OVER, 0.5f));
                    }
                    drawTextInput(g2d, entry.name, nameRect, nameError(entry) != null);
                    drawTextInput(g2d, entry.path, pathRect, isMissingNeuFile(entry));
                    drawTextInput(g2d, entry.description, descriptionRect, false);
                    g2d.setFont(NeuUI.smallFont());
                    g2d.setColor(MUTED);
                    g2d.drawString(entry.enabled ? "Enabled" : "Disabled", nameRect.x + 2, rowY + 66);
                    String signature = CustomAgentTool.signature(entry.path.getValue());
                    String footer = entry.path.getValue().isBlank() ? "Pick a .neu file."
                            : signature == null ? "Not a readable .neu file." : signature;
                    g2d.setColor(signature == null ? NeuUI.DANGER : DIM);
                    g2d.drawString(clipText(g2d.getFontMetrics(), footer, descriptionRect.width - 4),
                            descriptionRect.x + 2, rowY + 98);
                    g2d.setComposite(oldComposite);

                    drawButton(g2d, browseRect, "Browse", false);
                    drawButton(g2d, deleteRect, entry.confirmDelete ? "Delete?" : "Remove",
                            entry.confirmDelete ? NeuUI.ButtonStyle.DANGER_FILLED : NeuUI.ButtonStyle.DANGER);
                    rowHits.add(new AgentToolHit(entry, toggleRect, nameRect, pathRect, browseRect, deleteRect,
                            descriptionRect));
                }
                rowY += ROW_HEIGHT;
            }
            g2d.setClip(oldClip);

            if (maxScroll > 0) {
                int thumbHeight = Math.max(24, listBounds.height * listBounds.height / (listBounds.height + maxScroll));
                int thumbY = listBounds.y + (scrollOffset * (listBounds.height - thumbHeight)) / maxScroll;
                NeuUI.scrollThumb(g2d, listBounds.x + listBounds.width - 5 - 2, thumbY + 2, thumbHeight - 4);
            }
        }

        private boolean isMissingNeuFile(AgentToolEntry entry) {
            String path = entry.path.getValue().trim();
            return !path.isEmpty() && !isNeuFile(path);
        }

        private String nameError(AgentToolEntry entry) {
            if (entry.name.getValue().isBlank() && entry.path.getValue().isBlank()) {
                return null;
            }
            return CustomAgentTool.nameProblem(entry.name.getValue());
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            if (addBounds.contains(local.x, local.y)) {
                cancelDeleteConfirmations(null);
                clearEditorFocus();
                NeuFileChooser.open(graphicsPanel, "Select Agent Tool .neu File", NeuFiles.projects(), chosen -> {
                    AgentToolEntry entry = new AgentToolEntry(new CustomAgentTool(null,
                            uniqueName(CustomAgentTool.suggestName(chosen.getAbsolutePath())),
                            chosen.getAbsolutePath(), "", true));
                    entries.add(entry);
                    scrollOffset = Integer.MAX_VALUE;
                    focusEditor(entry.description);
                    statusMessage = "Describe what the tool does so the agent knows when to use it, then Save.";
                    statusIsError = false;
                }, "neu");
                return;
            }
            for (AgentToolHit hit : rowHits) {
                AgentToolEntry entry = hit.entry();
                if (hit.toggle().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(null);
                    clearEditorFocus();
                    entry.enabled = !entry.enabled;
                    return;
                }
                if (hit.name().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(entry);
                    focusEditor(entry.name, (int) local.x);
                    return;
                }
                if (hit.path().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(entry);
                    focusEditor(entry.path, (int) local.x);
                    return;
                }
                if (hit.description().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(entry);
                    focusEditor(entry.description, (int) local.x);
                    return;
                }
                if (hit.browse().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(null);
                    clearEditorFocus();
                    File current = new File(entry.path.getValue().trim());
                    NeuFileChooser.open(graphicsPanel, "Select Agent Tool .neu File",
                            current.isFile() ? current : NeuFiles.projects(), chosen -> {
                                entry.path.setValue(chosen.getAbsolutePath());
                                if (entry.name.getValue().isBlank()) {
                                    entry.name.setValue(uniqueName(CustomAgentTool.suggestName(chosen.getAbsolutePath())));
                                }
                            }, "neu");
                    return;
                }
                if (hit.delete().contains(local.x, local.y)) {
                    if (entry.confirmDelete) {
                        clearEditorFocus();
                        entries.remove(entry);
                    } else {
                        cancelDeleteConfirmations(entry);
                        entry.confirmDelete = true;
                    }
                    return;
                }
            }
            cancelDeleteConfirmations(null);
            clearEditorFocus();
        }

        private String uniqueName(String name) {
            Set<String> taken = new HashSet<>();
            for (AgentToolEntry entry : entries) {
                taken.add(entry.name.getValue().trim().toLowerCase(Locale.ROOT));
            }
            String candidate = name;
            for (int i = 2; taken.contains(candidate.toLowerCase(Locale.ROOT)); i++) {
                candidate = name + "_" + i;
            }
            return candidate;
        }

        @Override
        public void onScroll(SettingsDisplay host, int amount, Rectangle area) {
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset - amount * 34));
        }

        @Override
        public String validate() {
            Set<String> names = new HashSet<>();
            for (AgentToolEntry entry : entries) {
                String name = entry.name.getValue().trim();
                String path = entry.path.getValue().trim();
                if (path.isEmpty()) {
                    if (name.isEmpty() && entry.description.getValue().isBlank()) {
                        continue; // blank rows are dropped on save
                    }
                    return "Agent tool \"" + name + "\" needs a .neu file.";
                }
                if (!isNeuFile(path)) {
                    return "Agent tool file must be an existing .neu file: " + path;
                }
                String problem = CustomAgentTool.nameProblem(name);
                if (problem != null) {
                    return "Agent tool name \"" + name + "\" " + problem + ".";
                }
                if (!names.add(name.toLowerCase(Locale.ROOT))) {
                    return "Agent tool names must be unique: " + name;
                }
            }
            return null;
        }

        @Override
        public void save() throws Exception {
            List<CustomAgentTool> tools = new ArrayList<>();
            for (AgentToolEntry entry : entries) {
                String path = entry.path.getValue().trim();
                if (!path.isEmpty()) {
                    tools.add(new CustomAgentTool(entry.id, entry.name.getValue(), new File(path).getAbsolutePath(),
                            entry.description.getValue(), entry.enabled));
                }
            }
            LoomSettings.edit(json -> json.put(CustomAgentTool.SETTINGS_KEY, CustomAgentTool.toJson(tools)));
        }

        private void cancelDeleteConfirmations(AgentToolEntry except) {
            for (AgentToolEntry entry : entries) {
                if (entry != except) {
                    entry.confirmDelete = false;
                }
            }
        }
    }

    private final class ToolsPage extends FormPage {
        private final class ToolEntry {
            private final String id;
            private final TextEditor name;
            private final TextEditor path;
            private boolean confirmDelete;

            private ToolEntry(String id, String name, String path) {
                this.id = id;
                this.name = new TextEditor(name, "Tool name");
                this.path = new TextEditor(path, "Path to a .neu file");
            }
        }

        private record ToolHit(ToolEntry entry, Rectangle name, Rectangle path, Rectangle browse,
                Rectangle delete) {
        }

        private final List<ToolEntry> entries = new ArrayList<>();
        private final List<ToolHit> rowHits = new ArrayList<>();
        private Rectangle addBounds = new Rectangle();
        private Rectangle listBounds = new Rectangle();
        private int scrollOffset;
        private int maxScroll;

        private List<NeuTools.Tool> original;

        private ToolsPage() {
            try {
                original = NeuTools.loadForEditing();
            } catch (Exception error) {
                error.printStackTrace();
                return;
            }
            for (NeuTools.Tool tool : original) {
                entries.add(new ToolEntry(tool.id(), tool.name(), tool.path()));
            }
        }

        @Override
        public PageInfo info() {
            return new PageInfo("application.tools", "General", "Tools", "Tools",
                    "Mark any .neu file as a tool to run it from the Tools menu or the spotlight.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            addBounds = new Rectangle(area.x + area.width - 136, y, 136, 36);
            drawButton(g2d, addBounds, "+ Add tools", true);
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString("Type \"tool:\" in the spotlight to search and run your tools.", area.x, y + 15);
            g2d.drawString("Tools run in the background; the file stays wherever it is.", area.x, y + 32);

            int tableY = y + 50;
            int listHeight = area.y + area.height - (tableY + 25) - 10;
            listBounds = new Rectangle(area.x, tableY + 25, area.width, listHeight);
            g2d.setFont(NeuUI.labelFont());
            g2d.setColor(DIM);
            g2d.drawString("NAME", area.x + 12, tableY + 14);
            g2d.drawString(".NEU FILE", area.x + 202, tableY + 14);

            card(g2d, listBounds);

            int rowHeight = 46;
            maxScroll = Math.max(0, entries.size() * rowHeight + 10 - listBounds.height);
            scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
            rowHits.clear();

            if (entries.isEmpty()) {
                g2d.setFont(Neu.font_small);
                g2d.setColor(MUTED);
                g2d.drawString(original == null ? "Could not read tools. Reopen Settings to retry."
                        : "No tools yet. Use + Add tools to find graphs on this computer.",
                        listBounds.x + 14, listBounds.y + 30);
            }

            Shape oldClip = g2d.getClip();
            g2d.clipRect(listBounds.x + 1, listBounds.y + 1, listBounds.width - 2, listBounds.height - 2);
            int rowY = listBounds.y + 6 - scrollOffset;
            for (ToolEntry entry : entries) {
                Rectangle nameRect = new Rectangle(listBounds.x + 10, rowY, 180, 36);
                Rectangle deleteRect = new Rectangle(listBounds.x + listBounds.width - 82, rowY, 70, 36);
                Rectangle browseRect = new Rectangle(deleteRect.x - 80, rowY, 72, 36);
                Rectangle pathRect = new Rectangle(nameRect.x + nameRect.width + 10, rowY,
                        browseRect.x - (nameRect.x + nameRect.width + 18), 36);
                if (rowY + 36 >= listBounds.y && rowY <= listBounds.y + listBounds.height) {
                    drawTextInput(g2d, entry.name, nameRect, false);
                    drawTextInput(g2d, entry.path, pathRect, isMissingNeuFile(entry));
                    drawButton(g2d, browseRect, "Browse", false);
                    drawButton(g2d, deleteRect, entry.confirmDelete ? "Delete?" : "Remove",
                            entry.confirmDelete ? NeuUI.ButtonStyle.DANGER_FILLED : NeuUI.ButtonStyle.DANGER);
                    rowHits.add(new ToolHit(entry, nameRect, pathRect, browseRect, deleteRect));
                }
                rowY += rowHeight;
            }
            g2d.setClip(oldClip);

            if (maxScroll > 0) {
                int thumbHeight = Math.max(24, listBounds.height * listBounds.height / (listBounds.height + maxScroll));
                int thumbY = listBounds.y + (scrollOffset * (listBounds.height - thumbHeight)) / maxScroll;
                NeuUI.scrollThumb(g2d, listBounds.x + listBounds.width - 5 - 2, thumbY + 2, thumbHeight - 4);
            }
        }

        private boolean isMissingNeuFile(ToolEntry entry) {
            String path = entry.path.getValue().trim();
            return !path.isEmpty() && !isNeuFile(path);
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            if (addBounds.contains(local.x, local.y)) {
                cancelDeleteConfirmations(null);
                if (original == null) {
                    return;
                }
                openOverlay(new AddToolsOverlay(recentFiles(), this::contains, this::addTools));
                return;
            }
            for (ToolHit hit : rowHits) {
                if (hit.name().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(hit.entry());
                    focusEditor(hit.entry().name, (int) local.x);
                    return;
                }
                if (hit.path().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(hit.entry());
                    focusEditor(hit.entry().path, (int) local.x);
                    return;
                }
                if (hit.browse().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(null);
                    clearEditorFocus();
                    File current = new File(hit.entry().path.getValue().trim());
                    NeuFileChooser.open(graphicsPanel, "Select Tool .neu File", current.isFile() ? current : NeuFiles.projects(), chosen -> {
                        hit.entry().path.setValue(chosen.getAbsolutePath());
                        if (hit.entry().name.getValue().isBlank()) {
                            hit.entry().name.setValue(NeuTools.defaultName(chosen.getAbsolutePath()));
                        }
                    }, "neu");
                    return;
                }
                if (hit.delete().contains(local.x, local.y)) {
                    if (hit.entry().confirmDelete) {
                        clearEditorFocus();
                        entries.remove(hit.entry());
                    } else {
                        cancelDeleteConfirmations(hit.entry());
                        hit.entry().confirmDelete = true;
                    }
                    return;
                }
            }
            cancelDeleteConfirmations(null);
            clearEditorFocus();
        }

        private List<String> recentFiles() {
            List<String> recent = new ArrayList<>();
            if (neu != null) {
                JSONArray paths = neu.getRecentFiles();
                for (int i = 0; i < paths.length(); i++) {
                    recent.add(paths.optString(i));
                }
            }
            return recent;
        }

        /** Takes the picker's choices; they are kept once the user saves settings. */
        private void addTools(List<NeuTools.Tool> tools) {
            int added = 0;
            for (NeuTools.Tool tool : tools) {
                if (contains(tool.file())) {
                    continue;
                }
                entries.add(new ToolEntry(tool.id(), uniqueName(tool.name()), tool.path()));
                added++;
            }
            if (added > 0) {
                scrollOffset = Integer.MAX_VALUE;
                statusMessage = "Added " + added + " tool" + (added == 1 ? "" : "s") + ". Save to keep "
                        + (added == 1 ? "it." : "them.");
                statusIsError = false;
            }
        }

        private String uniqueName(String name) {
            Set<String> taken = new HashSet<>();
            for (ToolEntry entry : entries) {
                taken.add(entry.name.getValue().trim().toLowerCase(Locale.ROOT));
            }
            String candidate = name;
            for (int i = 2; taken.contains(candidate.toLowerCase(Locale.ROOT)); i++) {
                candidate = name + " (" + i + ")";
            }
            return candidate;
        }

        private boolean contains(File file) {
            for (ToolEntry entry : entries) {
                String path = entry.path.getValue().trim();
                if (!path.isEmpty() && NeuTools.samePath(path, file.getAbsolutePath())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public void onScroll(SettingsDisplay host, int amount, Rectangle area) {
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset - amount * 34));
        }

        @Override
        public String validate() {
            Set<String> names = new HashSet<>();
            for (ToolEntry entry : entries) {
                String path = entry.path.getValue().trim();
                if (path.isEmpty()) {
                    if (entry.name.getValue().isBlank()) {
                        continue; // blank rows are dropped on save
                    }
                    return "Tool \"" + entry.name.getValue().trim() + "\" needs a .neu file.";
                }
                if (!isNeuFile(path)) {
                    return "Tool file must be an existing .neu file: " + path;
                }
                String name = entry.name.getValue().isBlank() ? NeuTools.defaultName(path)
                        : entry.name.getValue().trim();
                if (!names.add(name.toLowerCase(Locale.ROOT))) {
                    return "Tool names must be unique: " + name;
                }
            }
            return null;
        }

        @Override
        public void save() throws Exception {
            List<NeuTools.Tool> tools = new ArrayList<>();
            for (ToolEntry entry : entries) {
                String path = entry.path.getValue().trim();
                if (!path.isEmpty()) {
                    tools.add(new NeuTools.Tool(entry.id, entry.name.getValue(), new File(path).getAbsolutePath()));
                }
            }
            if (original == null || original.equals(tools)) {
                return;
            }
            NeuTools.saveChanges(original, tools);
            original = tools;
            if (neu != null) {
                neu.refreshShortcutsAsync();
            }
        }

        private void cancelDeleteConfirmations(ToolEntry except) {
            for (ToolEntry entry : entries) {
                if (entry != except) {
                    entry.confirmDelete = false;
                }
            }
        }
    }

    private static boolean isNeuFile(String path) {
        return path.toLowerCase(Locale.ROOT).endsWith(".neu") && new File(path).isFile();
    }

    private final class ComfyUIPage extends FormPage {
        private final TextEditor url = new TextEditor(
                LoomComfyUI.COMFY_URL == null ? "http://localhost:8188" : LoomComfyUI.COMFY_URL,
                "http://localhost:8188");
        private Rectangle resetBounds = new Rectangle();

        @Override
        public PageInfo info() {
            return new PageInfo("ai.comfyui", "Artificial Intelligence", "ComfyUI", "ComfyUI",
                    "Configure image and video generation connectivity.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            Rectangle card = new Rectangle(area.x, y, area.width, 124);
            drawCard(g2d, card);

            int x = card.x + 20;
            int width = card.width - 40;
            drawFieldLabel(g2d, "Server URL", "The ComfyUI API endpoint Neu connects to.", x, card.y + 28);
            drawTextInput(g2d, url, new Rectangle(x, card.y + 57, width, 38), false);

            resetBounds = new Rectangle(card.x, card.y + card.height + 16, 160, 36);
            drawButton(g2d, resetBounds, "Restore defaults", false);
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            if (url.bounds.contains(local.x, local.y)) {
                focusEditor(url, (int) local.x);
            } else if (resetBounds.contains(local.x, local.y)) {
                url.setValue("http://localhost:8188");
                clearEditorFocus();
            } else {
                clearEditorFocus();
            }
        }

        @Override
        public String validate() {
            return validateHttpUrl(url.getValue(), "ComfyUI");
        }

        @Override
        public void save() throws Exception {
            String normalizedUrl = normalizeUrl(url.getValue(), "http://localhost:8188");
            LoomComfyUI.COMFY_URL = normalizedUrl;
            LoomComfyUI.clearObjectInfoCache();
            LoomSettings.edit(json -> {
                json.put("comfy_url", normalizedUrl);
                json.remove("comfy_relay_host");
                json.remove("comfy_dir");
            });
        }
    }

    private final class OllamaPage extends FormPage {
        private static final String DEFAULT_URL = "http://localhost:11434";
        private final TextEditor url = new TextEditor(
                OllamaUtility.HOST_URL == null ? DEFAULT_URL : OllamaUtility.HOST_URL, DEFAULT_URL);
        private final Rectangle resetUrl = new Rectangle();
        private final Rectangle resetOptions = new Rectangle();
        private final LinkedHashMap<OllamaAgentOption, TextEditor> fields = new LinkedHashMap<>();

        OllamaPage() {
            JSONObject options = OllamaAgentOption.load();
            for (OllamaAgentOption option : OllamaAgentOption.values()) {
                String placeholder = switch (option) {
                case CONTEXT -> "Auto · based on memory and model";
                case MAX_TOKENS -> "Auto · 25% of context, at least 4,096";
                default -> option.defaultValue.toString();
                };
                fields.put(option, new TextEditor(options.optString(option.key), placeholder));
            }
        }

        @Override
        public PageInfo info() {
            return new PageInfo("ai.ollama", "Artificial Intelligence", "Ollama", "Ollama",
                    "Configure the server and the AI agent’s context length, maximum tokens, temperature and sampling.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            int x = area.x + 20;
            int width = area.width - 40;
            drawCard(g2d, new Rectangle(area.x, y, area.width, 106));
            drawFieldLabel(g2d, "Server URL", "The Ollama endpoint used by Neu’s AI features.", x, y + 24);
            resetUrl.setBounds(x + width - 116, y + 54, 116, 34);
            drawTextInput(g2d, url, new Rectangle(x, y + 54, width - 126, 34),
                    validateHttpUrl(url.getValue(), "Ollama") != null);
            drawButton(g2d, resetUrl, "Reset URL", false);

            y += 118;
            drawCard(g2d, new Rectangle(area.x, y, area.width, 340));
            drawFieldLabel(g2d, "AI agent", "Changes apply on the next message. Clear a field to use its default.",
                    x, y + 24, width - 170);
            resetOptions.setBounds(x + width - 158, y + 14, 158, 32);
            drawButton(g2d, resetOptions, "Restore defaults", false);

            int column = (width - 20) / 2;
            int i = 0;
            for (var field : fields.entrySet()) {
                OllamaAgentOption option = field.getKey();
                TextEditor editor = field.getValue();
                int left = x + (i % 2) * (column + 20);
                int top = y + 72 + (i / 2) * 92;
                drawFieldLabel(g2d, option.label, option.help, left, top, column);
                drawTextInput(g2d, editor, new Rectangle(left, top + 30, column, 34),
                        option.error(editor.getValue()) != null);
                i++;
            }
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            clearEditorFocus();
            if (url.bounds.contains(local.x, local.y)) {
                focusEditor(url, (int) local.x);
            } else if (resetUrl.contains(local.x, local.y)) {
                url.setValue(DEFAULT_URL);
            } else if (resetOptions.contains(local.x, local.y)) {
                fields.forEach((option, editor) -> editor.setValue(
                        option.defaultValue == null ? "" : option.defaultValue.toString()));
            } else {
                for (TextEditor editor : fields.values()) {
                    if (editor.bounds.contains(local.x, local.y)) {
                        focusEditor(editor, (int) local.x);
                        return;
                    }
                }
            }
        }

        @Override
        public String validate() {
            String error = validateHttpUrl(url.getValue(), "Ollama");
            if (error != null) return error;
            for (var field : fields.entrySet()) {
                error = field.getKey().error(field.getValue().getValue());
                if (error != null) return error;
            }
            return null;
        }

        @Override
        public void save() {
            String normalized = normalizeUrl(url.getValue(), DEFAULT_URL);
            JSONObject options = new JSONObject();
            fields.forEach((option, editor) -> options.put(option.key, option.parse(editor.getValue())));
            LoomSettings.edit(json -> {
                json.put("llm_server_url", normalized);
                json.put("ollama_host", normalized);
                json.put(OllamaAgentOption.SETTINGS_KEY, options);
            });
            OllamaUtility.HOST_URL = normalized;
        }
    }

    private final class LocalModelsPage extends FormPage {
        private record RowHit(Rectangle bounds, Runnable action) {
        }

        private interface Action {
            String run() throws Exception;
        }

        private static final long REFRESH_MILLIS = 2500;
        private static final int ROW_HEIGHT = 50;
        private static final int BUTTON_WIDTH = 78;
        private static final int SCROLLBAR_GUTTER = 12;
        private static final int NOTICE_LINE_HEIGHT = 17;
        private static final int NOTICE_MAX_LINES = 4;
        private static final int ACTIVITY_LINES = 3;
        /** A meter's neutral segment: lighter than the accent under every form of color blindness. */
        private final Color meterOther = new Color(0xB8B8B8);
        private final Color meterTrack = new Color(0x242424);

        private final LocalModelManager manager = LocalModelManager.get();
        private final TextEditor lmStudioUrl = new TextEditor(LocalModelManager.lmStudioUrl(),
                LMStudioChatNode.DEFAULT_SERVER_URL);
        private final TextEditor llamaServerUrl = new TextEditor(LocalModelManager.llamaServerUrl(),
                LlamaCppUtility.DEFAULT_HOST_URL);
        private final Set<String> working = ConcurrentHashMap.newKeySet();
        private PerformanceProfile.Mode mode = manager.mode();
        private boolean managed = manager.managed();
        private volatile String notice = "";
        private volatile boolean noticeIsError;
        private long lastRefresh;
        private int scrollOffset;
        private int maxScroll;
        private Rectangle content = new Rectangle();
        private Rectangle managedBounds = new Rectangle();
        private Rectangle unloadAllBounds = new Rectangle();
        private List<RowHit> hits = List.of();

        @Override
        public PageInfo info() {
            return new PageInfo("ai.local-models", "Artificial Intelligence", "Local Models", "Local Models",
                    "See every local model, what is loaded, and how memory is being used.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            long now = System.currentTimeMillis();
            if (now - lastRefresh > REFRESH_MILLIS) {
                lastRefresh = now;
                manager.refreshInBackground();
            }
            int top = drawHeader(g2d, area) - 12;
            content = new Rectangle(area.x, top, area.width, area.y + area.height - top - 14);
            List<RowHit> frameHits = new ArrayList<>();
            Inventory inventory = manager.latestInventory();

            Shape oldClip = g2d.getClip();
            g2d.clipRect(content.x, content.y, content.width, content.height);
            int width = content.width - SCROLLBAR_GUTTER;
            int y = content.y - scrollOffset;
            if (inventory == null) {
                g2d.setFont(Neu.font_small);
                g2d.setColor(MUTED);
                g2d.drawString("Checking this computer...", content.x, y + 24);
                y += 40;
            } else {
                y = drawMachine(g2d, inventory, y, width, frameHits);
                y = drawNotice(g2d, y, width);
                y = drawModels(g2d, inventory, y, width, frameHits);
                y = drawActivity(g2d, y, width);
                y = drawServers(g2d, y, width);
            }
            g2d.setClip(oldClip);
            hits = frameHits;

            maxScroll = Math.max(0, y + scrollOffset - content.y - content.height);
            scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
            if (maxScroll > 0) {
                int thumbHeight = Math.max(24, content.height * content.height / (content.height + maxScroll));
                int thumbY = content.y + (scrollOffset * (content.height - thumbHeight)) / maxScroll;
                NeuUI.scrollThumb(g2d, content.x + content.width - 5 - 2, thumbY + 2, thumbHeight - 4);
            }
        }

        private int drawMachine(Graphics2D g2d, Inventory inventory, int y, int width, List<RowHit> frameHits) {
            Rectangle card = new Rectangle(content.x, y, width, 176);
            drawCard(g2d, card);
            int x = card.x + 18;
            int innerWidth = card.width - 36;
            MemoryStatus memory = inventory.memory();
            PerformanceProfile profile = PerformanceProfile.forMachine(memory, mode);

            int modeWidth = 84;
            int modesX = card.x + card.width - 18 - 3 * modeWidth - 8;
            int titleWidth = modesX - x - 12;
            g2d.setFont(Neu.font_small_bold);
            g2d.setColor(TEXT);
            g2d.drawString(clipText(g2d.getFontMetrics(), memoryTitle(memory), titleWidth), x, card.y + 26);
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString(clipText(g2d.getFontMetrics(), profile.tier() + " profile · fits models up to about "
                    + LocalModelManager.formatBytes(profile.largestModelBytes()), titleWidth), x, card.y + 45);

            PerformanceProfile.Mode[] modes = PerformanceProfile.Mode.values();
            for (int i = 0; i < modes.length; i++) {
                Rectangle bounds = new Rectangle(modesX + i * (modeWidth + 4), card.y + 14, modeWidth, 32);
                drawButton(g2d, bounds, modes[i].label, modes[i] == mode);
                PerformanceProfile.Mode choice = modes[i];
                frameHits.add(new RowHit(bounds, () -> mode = choice));
            }

            drawMeter(g2d, new Rectangle(x, card.y + 60, innerWidth, 10), inventory, profile);
            drawLegend(g2d, x, card.y + 92, inventory, profile);

            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            String plan = mode.description + ". Idle models unload after " + profile.idleMinutes() + " min.";
            g2d.drawString(clipText(g2d.getFontMetrics(), plan, innerWidth), x, card.y + 116);

            managedBounds = new Rectangle(x, card.y + 128, innerWidth, 34);
            drawCheckbox(g2d, managedBounds, managed, "Only load models that fit");
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString(clipText(g2d.getFontMetrics(), "Unloads idle models to make room, and never touches one in use.",
                    innerWidth - 29), x + 29, card.y + 160);
            return card.y + card.height + 16;
        }

        private String memoryTitle(MemoryStatus memory) {
            String ram = LocalModelManager.formatBytes(memory.ramTotalBytes());
            if (memory.unified()) {
                return ram + " unified memory";
            }
            if (memory.gpuTotalBytes() > 0) {
                return ram + " memory + " + LocalModelManager.formatBytes(memory.gpuTotalBytes()) + " "
                        + memory.gpuName();
            }
            return ram + " memory";
        }

        private void drawMeter(Graphics2D g2d, Rectangle bar, Inventory inventory, PerformanceProfile profile) {
            long total = Math.max(1, inventory.memory().totalBytes());
            long free = Math.max(0, inventory.memory().freeBytes());
            long used = Math.max(0, total - free);
            long models = Math.min(inventory.loadedBytes(), used);
            int modelWidth = (int) (bar.width * models / total);
            int usedWidth = (int) (bar.width * used / total);

            g2d.setColor(meterTrack);
            g2d.fillRoundRect(bar.x, bar.y, bar.width, bar.height, 4, 4);
            // A 2px gap separates the segments, so they never rely on color alone.
            if (usedWidth > modelWidth + 2) {
                int otherX = bar.x + (modelWidth > 0 ? modelWidth + 2 : 0);
                g2d.setColor(meterOther);
                g2d.fillRoundRect(otherX, bar.y, bar.x + usedWidth - otherX, bar.height, 4, 4);
            }
            if (modelWidth > 0) {
                g2d.setColor(ACCENT);
                g2d.fillRoundRect(bar.x, bar.y, modelWidth, bar.height, 4, 4);
            }
            int reserveX = bar.x + bar.width - (int) (bar.width * Math.min(profile.reserveBytes(), total) / total);
            g2d.setColor(TEXT);
            g2d.fillRect(reserveX, bar.y - 3, 2, bar.height + 6);
        }

        private void drawLegend(Graphics2D g2d, int x, int y, Inventory inventory, PerformanceProfile profile) {
            long total = inventory.memory().totalBytes();
            long free = Math.max(0, inventory.memory().freeBytes());
            long used = Math.max(0, total - free);
            long models = Math.min(inventory.loadedBytes(), used);
            int next = drawLegendEntry(g2d, x, y, ACCENT, "Models", models);
            next = drawLegendEntry(g2d, next, y, meterOther, "Other apps", used - models);
            next = drawLegendEntry(g2d, next, y, meterTrack, "Free", free);
            g2d.setColor(TEXT);
            g2d.fillRect(next, y - 11, 2, 12);
            g2d.setColor(MUTED);
            g2d.drawString("Kept free " + LocalModelManager.formatBytes(profile.reserveBytes()), next + 8, y);
        }

        private int drawLegendEntry(Graphics2D g2d, int x, int y, Color color, String label, long bytes) {
            g2d.setColor(color);
            g2d.fillRoundRect(x, y - 10, 10, 10, 3, 3);
            g2d.setColor(BORDER);
            g2d.drawRoundRect(x, y - 10, 10, 10, 3, 3);
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            String text = label + " " + LocalModelManager.formatBytes(bytes);
            g2d.drawString(text, x + 16, y);
            return x + 16 + g2d.getFontMetrics().stringWidth(text) + 18;
        }

        /** Refusals say what to do next, so unlike the status line this never clips them. */
        private int drawNotice(Graphics2D g2d, int y, int width) {
            String text = notice;
            if (text.isBlank()) {
                return y;
            }
            g2d.setFont(NeuUI.smallFont());
            FontMetrics metrics = g2d.getFontMetrics();
            List<String> lines = wrapLines(metrics, text, width - 36, NOTICE_MAX_LINES);
            Rectangle box = new Rectangle(content.x, y, width, 18 + lines.size() * NOTICE_LINE_HEIGHT);
            card(g2d, box);
            if (noticeIsError) {
                g2d.setColor(NeuUI.withAlpha(NeuUI.DANGER, 0.12f));
                g2d.fill(NeuUI.round(box, NeuUI.CARD_ARC));
                g2d.setColor(NeuUI.withAlpha(NeuUI.DANGER, 0.6f));
                g2d.draw(NeuUI.outline(box, NeuUI.CARD_ARC));
            }
            g2d.setColor(TEXT);
            int lineY = box.y + 21;
            for (String line : lines) {
                g2d.drawString(line, box.x + 18, lineY);
                lineY += NOTICE_LINE_HEIGHT;
            }
            return box.y + box.height + 14;
        }

        private int drawModels(Graphics2D g2d, Inventory inventory, int y, int width, List<RowHit> frameHits) {
            g2d.setFont(Neu.font_small_bold);
            g2d.setColor(TEXT);
            g2d.drawString("Models", content.x, y + 18);
            boolean anyLoaded = inventory.models().stream().anyMatch(status -> status.model().isLoaded());
            unloadAllBounds = new Rectangle(content.x + width - 108, y, 108, 28);
            if (anyLoaded) {
                drawButton(g2d, unloadAllBounds, "Unload all", false);
                frameHits.add(new RowHit(unloadAllBounds, this::unloadAll));
            }
            y += 38;
            for (BackendStatus backend : inventory.backends()) {
                if (backend.models().isEmpty() && backend.url().isEmpty()) {
                    continue;
                }
                y = drawBackend(g2d, backend, y, width, frameHits);
            }
            return y + 6;
        }

        private int drawBackend(Graphics2D g2d, BackendStatus backend, int y, int width, List<RowHit> frameHits) {
            String state = !backend.running() ? "Not running at " + backend.url()
                    : !backend.note().isBlank() ? backend.note()
                    : backend.models().isEmpty() ? "Running, with no models" : "";
            g2d.setFont(Neu.font_small_bold.deriveFont(12f));
            g2d.setColor(MUTED);
            g2d.drawString(backend.label(), content.x, y + 14);
            int labelWidth = g2d.getFontMetrics().stringWidth(backend.label());
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(DIM);
            g2d.drawString(clipText(g2d.getFontMetrics(), state, width - labelWidth - 12), content.x + labelWidth + 12,
                    y + 14);
            y += 24;
            for (ModelStatus status : backend.models()) {
                drawRow(g2d, status, y, width, frameHits);
                y += ROW_HEIGHT;
            }
            return y + 8;
        }

        private void drawRow(Graphics2D g2d, ModelStatus status, int y, int width, List<RowHit> frameHits) {
            Rectangle row = new Rectangle(content.x, y, width, ROW_HEIGHT - 4);
            if (row.y + row.height < content.y || row.y > content.y + content.height) {
                return;
            }
            LocalModel model = status.model();
            boolean inMemory = model.state() != LocalModel.State.NOT_LOADED;
            card(g2d, row, hover("modelRow:" + model.ref(), row));

            int dotY = row.y + row.height / 2 - 4;
            if (inMemory) {
                g2d.setColor(ACCENT);
                g2d.fillOval(row.x + 14, dotY, 8, 8);
            } else {
                g2d.setColor(DIM);
                g2d.drawOval(row.x + 14, dotY, 8, 8);
            }

            Rectangle button = new Rectangle(row.x + row.width - BUTTON_WIDTH - 10, row.y + 9, BUTTON_WIDTH, 28);
            int rightEdge = button.x - 14;
            int textX = row.x + 34;

            String size = model.diskBytes() >= 0 ? LocalModelManager.formatBytes(model.diskBytes()) : "Size unknown";
            String state = statusText(status);
            g2d.setFont(NeuUI.smallFont());
            FontMetrics small = g2d.getFontMetrics();
            int stateWidth = Math.min(small.stringWidth(state), (rightEdge - textX) * 3 / 4);
            g2d.setColor(TEXT);
            g2d.drawString(size, rightEdge - small.stringWidth(size), row.y + 19);
            g2d.setColor(inMemory ? TEXT : MUTED);
            g2d.drawString(clipText(small, state, stateWidth), rightEdge - stateWidth, row.y + 37);

            String details = model.details();
            int detailsWidth = rightEdge - textX - stateWidth - 12;
            g2d.setColor(MUTED);
            g2d.drawString(clipText(small, details, Math.max(0, detailsWidth)), textX, row.y + 37);
            g2d.setFont(Neu.font_small_bold.deriveFont(13f));
            g2d.setColor(TEXT);
            g2d.drawString(clipText(g2d.getFontMetrics(), model.name(), rightEdge - textX - small.stringWidth(size) - 12),
                    textX, row.y + 19);

            if (working.contains(model.ref())) {
                drawRowLabel(g2d, button, "Working");
            } else if (inMemory && model.canUnload()) {
                drawButton(g2d, button, "Unload", false);
                frameHits.add(new RowHit(button, () -> unload(model)));
            } else if (inMemory) {
                drawRowLabel(g2d, button, "Fixed");
            } else if (model.canLoad() && status.fit() != Fit.TOO_LARGE) {
                drawButton(g2d, button, "Load", false);
                frameHits.add(new RowHit(button, () -> load(model)));
            }
        }

        private void drawRowLabel(Graphics2D g2d, Rectangle button, String label) {
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(DIM);
            FontMetrics metrics = g2d.getFontMetrics();
            g2d.drawString(label, button.x + (button.width - metrics.stringWidth(label)) / 2, button.y + 19);
        }

        private String statusText(ModelStatus status) {
            LocalModel model = status.model();
            if (model.state() == LocalModel.State.LOADING) {
                return "Loading";
            }
            if (!model.isLoaded()) {
                if (!status.fitNote().isBlank()) {
                    return status.fitNote();
                }
                if (status.requiredBytes() > 0) {
                    return "Needs " + (status.estimated() ? "about " : "")
                            + LocalModelManager.formatBytes(status.requiredBytes());
                }
                return "Not loaded";
            }
            StringBuilder text = new StringBuilder(status.busy() ? "In use" : "Loaded");
            if (model.memoryBytes() > 0) {
                text.append(" · ").append(LocalModelManager.formatBytes(model.memoryBytes()));
            }
            if (model.gpuPercent() >= 0 && model.gpuPercent() < 100) {
                text.append(" · ").append(model.gpuPercent()).append("% GPU");
            }
            if (model.expiresAt() != null && !status.busy()) {
                long minutes = Duration.between(Instant.now(), model.expiresAt()).toMinutes();
                text.append(" · unloads in ").append(Math.max(1, minutes)).append(" min");
            }
            return text.toString();
        }

        private int drawActivity(Graphics2D g2d, int y, int width) {
            List<String> activity = manager.activity();
            if (activity.isEmpty()) {
                return y;
            }
            g2d.setFont(Neu.font_small_bold.deriveFont(12f));
            g2d.setColor(MUTED);
            g2d.drawString("Recent", content.x, y + 12);
            y += 20;
            g2d.setFont(NeuUI.smallFont());
            FontMetrics metrics = g2d.getFontMetrics();
            for (String line : activity.subList(0, Math.min(ACTIVITY_LINES, activity.size()))) {
                g2d.setColor(DIM);
                g2d.drawString(clipText(metrics, line, width), content.x, y + 12);
                y += 18;
            }
            return y + 12;
        }

        private int drawServers(Graphics2D g2d, int y, int width) {
            Rectangle card = new Rectangle(content.x, y, width, 112);
            drawCard(g2d, card);
            int x = card.x + 18;
            int fieldWidth = (card.width - 48) / 2;
            drawFieldLabel(g2d, "LM Studio", "Server address. Needs version 0.4 or newer.", x, card.y + 24,
                    fieldWidth);
            drawTextInput(g2d, lmStudioUrl, new Rectangle(x, card.y + 56, fieldWidth, 38), false);
            int secondX = x + fieldWidth + 12;
            drawFieldLabel(g2d, "llama.cpp", "Start llama-server with no model to manage it.", secondX, card.y + 24);
            drawTextInput(g2d, llamaServerUrl, new Rectangle(secondX, card.y + 56, fieldWidth, 38), false);
            return card.y + card.height + 8;
        }

        private void load(LocalModel model) {
            run(model.ref(), "Loading " + model.name(), () -> {
                manager.load(model.ref());
                return "";
            });
        }

        private void unload(LocalModel model) {
            run(model.ref(), "Unloading " + model.name(), () -> report(manager.unload(model.ref())));
        }

        private void unloadAll() {
            run("all", "Unloading all models", () -> report(manager.unloadAll()));
        }

        private String report(UnloadReport report) throws IOException {
            if (!report.success()) {
                throw new IOException(report.summary());
            }
            return report.summary();
        }

        /** Loads take minutes and servers can hang, so nothing here may run on the UI thread. */
        private void run(String key, String name, Action action) {
            if (!working.add(key)) {
                return;
            }
            notice = "";
            Thread thread = new Thread(() -> {
                try {
                    notice = action.run();
                    noticeIsError = false;
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (Exception ex) {
                    notice = ex.getMessage() == null ? name + " failed." : ex.getMessage();
                    noticeIsError = true;
                } finally {
                    working.remove(key);
                    manager.refreshInBackground();
                }
            }, "local-models-action");
            thread.setDaemon(true);
            thread.start();
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            if (!content.contains(local.x, local.y)) {
                clearEditorFocus();
                return;
            }
            if (lmStudioUrl.bounds.contains(local.x, local.y)) {
                focusEditor(lmStudioUrl, (int) local.x);
                return;
            }
            if (llamaServerUrl.bounds.contains(local.x, local.y)) {
                focusEditor(llamaServerUrl, (int) local.x);
                return;
            }
            clearEditorFocus();
            if (managedBounds.contains(local.x, local.y)) {
                managed = !managed;
                return;
            }
            for (RowHit hit : hits) {
                if (hit.bounds().contains(local.x, local.y)) {
                    hit.action().run();
                    return;
                }
            }
        }

        @Override
        public void onScroll(SettingsDisplay host, int amount, Rectangle area) {
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset - amount * 34));
        }

        @Override
        public String validate() {
            String problem = validateHttpUrl(lmStudioUrl.getValue(), "LM Studio");
            return problem != null ? problem : validateHttpUrl(llamaServerUrl.getValue(), "llama.cpp");
        }

        @Override
        public void save() throws Exception {
            String lmStudio = normalizeUrl(lmStudioUrl.getValue(), LMStudioChatNode.DEFAULT_SERVER_URL);
            String llamaServer = normalizeUrl(llamaServerUrl.getValue(), LlamaCppUtility.DEFAULT_HOST_URL);
            LoomSettings.edit(json -> {
                json.put(LocalModelManager.SETTING_MANAGED, managed);
                json.put(LocalModelManager.SETTING_MODE, mode.setting());
                json.put(LocalModelManager.SETTING_LMSTUDIO_URL, lmStudio);
                json.put(LocalModelManager.SETTING_LLAMACPP_URL, llamaServer);
            });
        }
    }

    private final class ModelStoragePage extends FormPage {
        private final TextEditor directory = new TextEditor(ModelStorage.configuredDirectory(),
                "Neu's application data folder");
        private Rectangle browseBounds = new Rectangle();
        private Rectangle moveBounds = new Rectangle();
        private Rectangle resetBounds = new Rectangle();
        private boolean moveExisting = true;

        @Override
        public PageInfo info() {
            return new PageInfo("ai.models", "Artificial Intelligence", "Model Storage", "Model Storage",
                    "Choose the drive or folder that holds downloaded AI models.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            Rectangle card = new Rectangle(area.x, y, area.width, 212);
            drawCard(g2d, card);
            int x = card.x + 20;
            int width = card.width - 40;
            drawFieldLabel(g2d, "Location", "Select a drive or folder, or leave empty for Neu's application data.",
                    x, card.y + 28);
            browseBounds = new Rectangle(card.x + card.width - 102, card.y + 57, 82, 38);
            drawTextInput(g2d, directory, new Rectangle(x, card.y + 57, width - 92, 38), false);
            drawButton(g2d, browseBounds, "Browse", false);

            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString(freeSpace(), x, card.y + 114);

            moveBounds = new Rectangle(x, card.y + 130, width, 64);
            drawCheckbox(g2d, moveBounds, moveExisting, "Move existing models");
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString("Otherwise they stay where they are and download again when needed.",
                    moveBounds.x + 29, moveBounds.y + 42);

            int noteY = card.y + card.height + 24;
            g2d.drawString("Ollama and LM Studio keep models in their own apps; set their locations there.", area.x, noteY);
            g2d.setColor(TEXT);
            g2d.drawString(clipText(g2d.getFontMetrics(), ModelStorage.moveStatus(), area.width), area.x, noteY + 24);

            resetBounds = new Rectangle(card.x, noteY + 40, 160, 36);
            drawButton(g2d, resetBounds, "Restore defaults", false);
        }

        private String freeSpace() {
            String path = directory.getValue().trim();
            File location = path.isEmpty() ? ModelStorage.defaultRoot().toFile() : new File(path);
            long free = location.getUsableSpace();
            return free > 0 ? String.format(Locale.ROOT, "%.1f GB free on this drive", free / 1e9) : "Drive not available";
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            if (directory.bounds.contains(local.x, local.y)) {
                focusEditor(directory, (int) local.x);
            } else if (browseBounds.contains(local.x, local.y)) {
                browseDirectory(directory, "Select Model Storage Drive or Folder");
            } else if (moveBounds.contains(local.x, local.y)) {
                moveExisting = !moveExisting;
                clearEditorFocus();
            } else if (resetBounds.contains(local.x, local.y)) {
                directory.setValue("");
                clearEditorFocus();
            } else {
                clearEditorFocus();
            }
        }

        @Override
        public String validate() {
            if (ModelStorage.isMoving()) {
                return "Models are still moving. Try again when that finishes.";
            }
            if (isNewMissingDirectory(directory)) {
                return "The model storage location does not exist or is not a folder.";
            }
            return null;
        }

        @Override
        public void save() throws Exception {
            String value = directory.getValue().trim();
            if (value.equals(ModelStorage.configuredDirectory())) {
                return;
            }
            Path target = value.isEmpty() ? null : ModelStorage.resolveSelection(Path.of(value));
            if (target != null) {
                directory.setValue(target.toString());
            }
            directory.markSaved();
            if (!moveExisting) {
                ModelStorage.relocate(target, false);
                return;
            }
            // Copying can take many minutes; the result is reported on this page.
            Thread move = new Thread(() -> {
                try {
                    ModelStorage.relocate(target, true);
                } catch (Exception ex) {
                    ex.printStackTrace();
                }
            }, "model-storage-move");
            move.setDaemon(true);
            move.start();
        }
    }

    private final class BuildSettingsPage extends FormPage {
        private final NeuGraph buildGraph = buildGraphContext;
        private final BuildSettings loaded = projectContext != null ? projectContext.buildProfile().settings()
                : buildGraph == null ? BuildSettings.defaults() : buildGraph.getBuildProfile().settings();
        private final TextEditor version = new TextEditor(loaded.appVersion(), "1.0.0");
        private final TextEditor identifier = new TextEditor(loaded.identifier(), "com.example.app");
        private final TextEditor vendor = new TextEditor(loaded.vendor(), "Your name or company");
        private final TextEditor description = new TextEditor(loaded.description(), "Application description");
        private final TextEditor javaOptions = new TextEditor(loaded.javaOptions(), "Optional, e.g. -Xmx2g");
        private Rectangle consoleBounds = new Rectangle();
        private Rectangle perUserBounds = new Rectangle();
        private boolean windowsConsole = loaded.windowsConsole();
        private boolean windowsPerUser = loaded.windowsPerUser();

        @Override
        public PageInfo info() {
            return new PageInfo("build.packaging", "Build", "Packaging", "Build & Packaging",
                    projectContext != null ? "Installer metadata saved in " + projectContext.name() + "'s project.json."
                            : "Installer metadata saved in the current .neu file.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            Rectangle card = new Rectangle(area.x, y, area.width, 350);
            drawCard(g2d, card);
            int x = card.x + 20;
            int gap = 16;
            int half = (card.width - 40 - gap) / 2;

            drawFieldLabel(g2d, "App version", "Numeric MAJOR.MINOR.PATCH, used by installers.", x, card.y + 27,
                    half);
            drawFieldLabel(g2d, "Package identifier", "App-specific by default; set it to pin it.", x + half + gap,
                    card.y + 27);
            drawTextInput(g2d, version, new Rectangle(x, card.y + 54, half, 38), false);
            drawTextInput(g2d, identifier, new Rectangle(x + half + gap, card.y + 54, half, 38), false);

            drawFieldLabel(g2d, "Vendor", "Publisher shown in installer metadata.", x, card.y + 124, half);
            drawFieldLabel(g2d, "Description", "Short description embedded in the package.", x + half + gap,
                    card.y + 124);
            drawTextInput(g2d, vendor, new Rectangle(x, card.y + 151, half, 38), false);
            drawTextInput(g2d, description, new Rectangle(x + half + gap, card.y + 151, half, 38), false);

            drawFieldLabel(g2d, "Java options", "Optional JVM arguments baked into native launchers.", x, card.y + 221);
            drawTextInput(g2d, javaOptions, new Rectangle(x, card.y + 248, card.width - 40, 38), false);

            consoleBounds = new Rectangle(x, card.y + 303, half, 28);
            perUserBounds = new Rectangle(x + half + gap, card.y + 303, half, 28);
            drawCheckbox(g2d, consoleBounds, windowsConsole, "Windows console launcher");
            drawCheckbox(g2d, perUserBounds, windowsPerUser, "Install Windows app per user");
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            if (version.bounds.contains(local.x, local.y)) {
                focusEditor(version, (int) local.x);
            } else if (identifier.bounds.contains(local.x, local.y)) {
                focusEditor(identifier, (int) local.x);
            } else if (vendor.bounds.contains(local.x, local.y)) {
                focusEditor(vendor, (int) local.x);
            } else if (description.bounds.contains(local.x, local.y)) {
                focusEditor(description, (int) local.x);
            } else if (javaOptions.bounds.contains(local.x, local.y)) {
                focusEditor(javaOptions, (int) local.x);
            } else if (consoleBounds.contains(local.x, local.y)) {
                windowsConsole = !windowsConsole;
                clearEditorFocus();
            } else if (perUserBounds.contains(local.x, local.y)) {
                windowsPerUser = !windowsPerUser;
                clearEditorFocus();
            } else {
                clearEditorFocus();
            }
        }

        private BuildSettings values() {
            return new BuildSettings(version.getValue(), identifier.getValue(), vendor.getValue(),
                    description.getValue(), javaOptions.getValue(),
                    BuildSettings.stableUpgradeUuid(identifier.getValue()), windowsConsole, windowsPerUser);
        }

        @Override
        public String validate() {
            return values().validate();
        }

        @Override
        public void save() throws Exception {
            if (neu != null && projectContext != null) {
                neu.saveProjectBuildSettings(values());
                return;
            }
            if (neu == null || buildGraph == null) {
                throw new IllegalStateException("No active .neu graph is available");
            }
            neu.saveBuildSettings(buildGraph, values(), true);
        }
    }

    /** Name, version, description and entry point of the open project. */
    private final class ProjectPage extends FormPage {
        private final NeuProject project = projectContext;
        private final TextEditor name = new TextEditor(project.name(), "Project name");
        private final TextEditor version = new TextEditor(project.version(), "1.0.0");
        private final TextEditor description = new TextEditor(project.description(), "What this project does");
        private final TextEditor main = new TextEditor(project.main(), NeuProject.DEFAULT_MAIN);
        private Rectangle revealBounds = new Rectangle();
        private Rectangle librariesBounds = new Rectangle();

        @Override
        public PageInfo info() {
            return new PageInfo("project.general", "Project", "General", "Project",
                    "Settings for " + project.name() + ", saved in its project.json.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            Rectangle card = new Rectangle(area.x, y, area.width, 306);
            drawCard(g2d, card);
            int x = card.x + 20;
            int gap = 16;
            int half = (card.width - 40 - gap) / 2;
            drawFieldLabel(g2d, "Name", "Shown in the project panel and build names.", x, card.y + 27, half);
            drawFieldLabel(g2d, "Version", "MAJOR.MINOR.PATCH.", x + half + gap, card.y + 27);
            drawTextInput(g2d, name, new Rectangle(x, card.y + 54, half, 38), name.getValue().isBlank());
            drawTextInput(g2d, version, new Rectangle(x + half + gap, card.y + 54, half, 38), false);
            drawFieldLabel(g2d, "Description", "A sentence about the project, also used as the image description.",
                    x, card.y + 124);
            drawTextInput(g2d, description, new Rectangle(x, card.y + 151, card.width - 40, 38), false);
            drawFieldLabel(g2d, "Entry point", "The graph Run and Build start from, relative to the project.", x,
                    card.y + 221);
            drawTextInput(g2d, main, new Rectangle(x, card.y + 248, card.width - 40, 38),
                    !new File(project.root(), main.getValue().trim()).isFile());
            int infoY = card.y + card.height + 30;
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString(clipText(g2d.getFontMetrics(), "Location: " + project.root().getAbsolutePath(), area.width),
                    area.x, infoY);
            g2d.drawString("Layout: src/ graphs · lib/ standard library modules · bin/ build output", area.x,
                    infoY + 20);
            revealBounds = new Rectangle(area.x, infoY + 36, 170, 36);
            drawButton(g2d, revealBounds, "Open Project Folder", false);
            librariesBounds = new Rectangle(revealBounds.x + revealBounds.width + 10, revealBounds.y, 170, 36);
            drawButton(g2d, librariesBounds, "Manage Libraries…", false);
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            if (name.bounds.contains(local.x, local.y)) {
                focusEditor(name, (int) local.x);
            } else if (version.bounds.contains(local.x, local.y)) {
                focusEditor(version, (int) local.x);
            } else if (description.bounds.contains(local.x, local.y)) {
                focusEditor(description, (int) local.x);
            } else if (main.bounds.contains(local.x, local.y)) {
                focusEditor(main, (int) local.x);
            } else if (revealBounds.contains(local.x, local.y)) {
                clearEditorFocus();
                try {
                    java.awt.Desktop.getDesktop().open(project.root());
                } catch (Exception ignored) {
                }
            } else if (librariesBounds.contains(local.x, local.y)) {
                clearEditorFocus();
                if (neu != null) {
                    neu.showLibraries();
                }
            } else {
                clearEditorFocus();
            }
        }

        @Override
        public String validate() {
            if (name.getValue().isBlank()) {
                return "The project needs a name.";
            }
            if (!version.getValue().trim().matches("[0-9]+\\.[0-9]+\\.[0-9]+([-+][0-9A-Za-z.-]+)?")) {
                return "Project version must look like 1.0.0.";
            }
            String entry = main.getValue().trim();
            if (!entry.toLowerCase(Locale.ROOT).endsWith(".neu")) {
                return "The entry point must be a .neu file.";
            }
            if (!new File(project.root(), entry).isFile()) {
                return "The entry point " + entry + " does not exist in the project.";
            }
            return null;
        }

        @Override
        public void save() throws Exception {
            if (neu != null) {
                neu.saveProjectDetails(name.getValue(), version.getValue(), description.getValue(), main.getValue());
            }
        }
    }

    /** How the project is packaged as an OCI container image. */
    private final class ContainerPage extends FormPage {
        private final ContainerSettings loaded = projectContext.container();
        private final TextEditor image = new TextEditor(loaded.image(), projectContext.slug());
        private final TextEditor tag = new TextEditor(loaded.tag(), "app version");
        private final TextEditor baseImage = new TextEditor(loaded.baseImage(), ContainerSettings.DEFAULT_BASE_IMAGE);
        private final TextEditor ports = new TextEditor(loaded.ports(), "e.g. 8080, 9000/udp");
        private final TextEditor env = new TextEditor(loaded.env(), "KEY=value, OTHER=value");
        private final TextEditor platform = new TextEditor(loaded.platform(), "host default (e.g. linux/amd64)");
        private ContainerSettings.Engine engine = loaded.engine();
        private boolean saveArchive = loaded.saveArchive();
        private Rectangle engineBounds = new Rectangle();
        private Rectangle archiveBounds = new Rectangle();

        @Override
        public PageInfo info() {
            return new PageInfo("build.container", "Build", "Container", "Container Image",
                    "Package the project as an OCI image that runs anywhere Docker or Kubernetes does.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            Rectangle card = new Rectangle(area.x, y, area.width, 392);
            drawCard(g2d, card);
            int x = card.x + 20;
            int gap = 16;
            int half = (card.width - 40 - gap) / 2;
            drawFieldLabel(g2d, "Image name", "Registry path allowed, e.g. ghcr.io/me/app.", x, card.y + 27, half);
            drawFieldLabel(g2d, "Tag", "Blank uses the app version, plus :latest.", x + half + gap, card.y + 27);
            drawTextInput(g2d, image, new Rectangle(x, card.y + 54, half, 38), false);
            drawTextInput(g2d, tag, new Rectangle(x + half + gap, card.y + 54, half, 38), false);

            drawFieldLabel(g2d, "Base image", "Needs Java 21. Default: Eclipse Temurin JRE.", x, card.y + 124, half);
            drawFieldLabel(g2d, "Platform", "Optional target, for servers with another CPU.", x + half + gap,
                    card.y + 124);
            drawTextInput(g2d, baseImage, new Rectangle(x, card.y + 151, half, 38), false);
            drawTextInput(g2d, platform, new Rectangle(x + half + gap, card.y + 151, half, 38), false);

            drawFieldLabel(g2d, "Exposed ports", "Ports the graph listens on.", x, card.y + 221, half);
            drawFieldLabel(g2d, "Environment", "Default variables baked into the image.", x + half + gap,
                    card.y + 221);
            drawTextInput(g2d, ports, new Rectangle(x, card.y + 248, half, 38), false);
            drawTextInput(g2d, env, new Rectangle(x + half + gap, card.y + 248, half, 38), false);

            drawFieldLabel(g2d, "Container engine", "Click to cycle between auto, docker and podman.", x,
                    card.y + 318);
            engineBounds = new Rectangle(x, card.y + 340, 150, 34);
            drawButton(g2d, engineBounds, engine.name().toLowerCase(Locale.ROOT), false);
            archiveBounds = new Rectangle(x + half + gap, card.y + 330, half, 50);
            drawCheckbox(g2d, archiveBounds, saveArchive, "Save image archive (.tar)");
            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(MUTED);
            g2d.drawString("For docker load on machines without a registry.", archiveBounds.x + 29,
                    archiveBounds.y + 40);

            int noteY = card.y + card.height + 26;
            g2d.drawString(clipText(g2d.getFontMetrics(),
                    "Without Docker or Podman, Build still writes a ready-to-build context to bin/container.",
                    area.width), area.x, noteY);
            g2d.drawString(clipText(g2d.getFontMetrics(),
                    "Images run graphs headless; graphs with UI windows need a desktop target.", area.width),
                    area.x, noteY + 20);
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            for (TextEditor editor : List.of(image, tag, baseImage, platform, ports, env)) {
                if (editor.bounds.contains(local.x, local.y)) {
                    focusEditor(editor, (int) local.x);
                    return;
                }
            }
            clearEditorFocus();
            if (engineBounds.contains(local.x, local.y)) {
                ContainerSettings.Engine[] all = ContainerSettings.Engine.values();
                engine = all[(engine.ordinal() + 1) % all.length];
            } else if (archiveBounds.contains(local.x, local.y)) {
                saveArchive = !saveArchive;
            }
        }

        private ContainerSettings values() {
            return new ContainerSettings(image.getValue(), tag.getValue(), baseImage.getValue(), ports.getValue(),
                    env.getValue(), platform.getValue(), engine, saveArchive);
        }

        @Override
        public String validate() {
            return values().validate();
        }

        @Override
        public void save() throws Exception {
            if (neu != null) {
                neu.saveProjectContainerSettings(values());
            }
        }
    }

    private final class EnvironmentPage extends FormPage {
        private static final String[] QUICK_KEYS = { "OPENAI_API_KEY", "OPENROUTER_API_KEY", "CLAUDE_API_KEY", "GROQ_API_KEY",
                "CLAUDE_CLI_PATH", "CODEX_CLI_PATH" };

        private final class EnvEntry {
            private final TextEditor key;
            private final TextEditor value;
            private boolean confirmDelete;

            private EnvEntry(String key, String value) {
                this.key = new TextEditor(key, "VARIABLE_NAME");
                this.value = new TextEditor(value, "Value");
            }
        }

        private record EnvHit(EnvEntry entry, Rectangle key, Rectangle value, Rectangle delete) {
        }

        private final List<EnvEntry> entries = new ArrayList<>();
        private final List<EnvHit> rowHits = new ArrayList<>();
        private final List<Rectangle> quickHits = new ArrayList<>();
        private final TextEditor filter = new TextEditor("", "Filter variables...");
        private Rectangle addBounds = new Rectangle();
        private Rectangle quickBounds = new Rectangle();
        private Rectangle listBounds = new Rectangle();
        private boolean quickOpen;
        private int scrollOffset;
        private int maxScroll;

        private EnvironmentPage() {
            if (tutorialPreview) {
                // Never read or display the user's keys during onboarding.
                entries.add(new EnvEntry("API_BASE_URL", "https://example.com"));
                entries.add(new EnvEntry("DEMO_API_KEY", "demo-only"));
            } else {
                loadEnvironment();
            }
        }

        private Rectangle previewBounds() {
            Rectangle area = quickBounds.union(addBounds);
            for (EnvHit hit : rowHits) area.add(hit.key());
            return area;
        }

        @Override
        public PageInfo info() {
            return new PageInfo("runtime.environment", "Runtime", "Environment Variables", "Environment Variables",
                    "Manage values exposed to Neu and graph executions.");
        }

        @Override
        public void draw(SettingsDisplay host, Graphics2D g2d, Rectangle area) {
            int y = drawHeader(g2d, area);
            addBounds = new Rectangle(area.x + area.width - 116, y, 116, 36);
            quickBounds = new Rectangle(addBounds.x - 112, y, 102, 36);
            drawTextInput(g2d, filter, new Rectangle(area.x, y, area.width - 240, 36), false);
            drawButton(g2d, quickBounds, "Quick add", false);
            drawButton(g2d, addBounds, "+ Add", false);

            int tableY = y + 50;
            int listHeight = area.y + area.height - (tableY + 25) - 28;
            listBounds = new Rectangle(area.x, tableY + 25, area.width, listHeight);
            g2d.setFont(NeuUI.labelFont());
            g2d.setColor(DIM);
            g2d.drawString("NAME", area.x + 12, tableY + 14);
            g2d.drawString("VALUE", area.x + 238, tableY + 14);

            card(g2d, listBounds);

            List<EnvEntry> visibleEntries = filteredEntries();
            int rowHeight = 46;
            int contentHeight = visibleEntries.size() * rowHeight + 10;
            maxScroll = Math.max(0, contentHeight - listBounds.height);
            scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
            rowHits.clear();

            Shape oldClip = g2d.getClip();
            g2d.clipRect(listBounds.x + 1, listBounds.y + 1, listBounds.width - 2, listBounds.height - 2);
            int rowY = listBounds.y + 6 - scrollOffset;
            for (EnvEntry entry : visibleEntries) {
                Rectangle keyRect = new Rectangle(listBounds.x + 10, rowY, 216, 36);
                Rectangle deleteRect = new Rectangle(listBounds.x + listBounds.width - 82, rowY, 70, 36);
                Rectangle valueRect = new Rectangle(keyRect.x + keyRect.width + 10, rowY,
                        deleteRect.x - (keyRect.x + keyRect.width + 20), 36);
                if (rowY + 36 >= listBounds.y && rowY <= listBounds.y + listBounds.height) {
                    drawTextInput(g2d, entry.key, keyRect, false);
                    drawTextInput(g2d, entry.value, valueRect, false);
                    drawButton(g2d, deleteRect, entry.confirmDelete ? "Delete?" : "Remove",
                            entry.confirmDelete ? NeuUI.ButtonStyle.DANGER_FILLED : NeuUI.ButtonStyle.DANGER);
                    rowHits.add(new EnvHit(entry, keyRect, valueRect, deleteRect));
                }
                rowY += rowHeight;
            }
            g2d.setClip(oldClip);

            if (maxScroll > 0) {
                int thumbHeight = Math.max(24, listBounds.height * listBounds.height / (listBounds.height + maxScroll));
                int thumbY = listBounds.y + (scrollOffset * (listBounds.height - thumbHeight)) / maxScroll;
                NeuUI.scrollThumb(g2d, listBounds.x + listBounds.width - 5 - 2, thumbY + 2, thumbHeight - 4);
            }

            g2d.setFont(NeuUI.smallFont());
            g2d.setColor(DIM);
            g2d.drawString(entries.size() + (entries.size() == 1 ? " variable" : " variables")
                    + "  •  Stored locally in Neu's env file", area.x, listBounds.y + listBounds.height + 18);

            drawQuickPopup(g2d);
        }

        private void drawQuickPopup(Graphics2D g2d) {
            quickHits.clear();
            if (!quickOpen) {
                motion.reset("quickPopup");
                return;
            }
            int itemHeight = 32;
            int popupWidth = 190;
            Rectangle popup = new Rectangle(quickBounds.x + quickBounds.width - popupWidth,
                    quickBounds.y + quickBounds.height + 6, popupWidth, QUICK_KEYS.length * itemHeight + 8);
            float open = motion.glideFrom("quickPopup", 0f, 1f, 24f);
            Graphics2D pg = (Graphics2D) g2d.create();
            try {
                NeuUI.popIn(pg, popup, open);
                NeuUI.popup(pg, popup);
                pg.setFont(NeuUI.bodyFont());
                for (int index = 0; index < QUICK_KEYS.length; index++) {
                    Rectangle item = new Rectangle(popup.x + 4, popup.y + 4 + index * itemHeight, popup.width - 8,
                            itemHeight);
                    float hover = hover("quick:" + index, item);
                    NeuUI.selection(pg, item, hover, false);
                    pg.setColor(NeuUI.mix(MUTED, Color.white, hover));
                    pg.drawString(QUICK_KEYS[index], item.x + 12, NeuUI.baseline(pg.getFontMetrics(), (float) item.getCenterY()));
                    quickHits.add(item);
                    registerButtonCursorBounds(item);
                }
            } finally {
                pg.dispose();
            }
        }

        @Override
        public void onMouseDown(SettingsDisplay host, Vector2D local, Rectangle area) {
            if (filter.bounds.contains(local.x, local.y)) {
                focusEditor(filter, (int) local.x);
                return;
            }
            if (addBounds.contains(local.x, local.y)) {
                EnvEntry entry = new EnvEntry("", "");
                entries.add(entry);
                filter.setValue("");
                scrollOffset = Integer.MAX_VALUE;
                focusEditor(entry.key);
                return;
            }
            if (quickBounds.contains(local.x, local.y)) {
                quickOpen = !quickOpen;
                clearEditorFocus();
                return;
            }
            if (quickOpen) {
                for (int index = 0; index < quickHits.size(); index++) {
                    if (quickHits.get(index).contains(local.x, local.y)) {
                        addOrFocusQuickKey(QUICK_KEYS[index]);
                        quickOpen = false;
                        return;
                    }
                }
                quickOpen = false;
            }

            for (EnvHit hit : rowHits) {
                if (hit.key().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(hit.entry());
                    focusEditor(hit.entry().key, (int) local.x);
                    return;
                }
                if (hit.value().contains(local.x, local.y)) {
                    cancelDeleteConfirmations(hit.entry());
                    focusEditor(hit.entry().value, (int) local.x);
                    return;
                }
                if (hit.delete().contains(local.x, local.y)) {
                    if (hit.entry().confirmDelete) {
                        if (activeEditor == hit.entry().key || activeEditor == hit.entry().value) {
                            clearEditorFocus();
                        }
                        entries.remove(hit.entry());
                    } else {
                        cancelDeleteConfirmations(hit.entry());
                        hit.entry().confirmDelete = true;
                    }
                    return;
                }
            }
            cancelDeleteConfirmations(null);
            clearEditorFocus();
        }

        @Override
        public void onScroll(SettingsDisplay host, int amount, Rectangle area) {
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset - amount * 34));
        }

        @Override
        public String validate() {
            Set<String> keys = new HashSet<>();
            for (EnvEntry entry : entries) {
                String key = entry.key.getValue().trim();
                if (key.isEmpty()) {
                    continue;
                }
                if (!keys.add(key)) {
                    return "Environment variable names must be unique: " + key;
                }
            }
            return null;
        }

        @Override
        public void save() throws Exception {
            Properties properties = new Properties();
            for (EnvEntry entry : entries) {
                String key = entry.key.getValue().trim();
                if (!key.isEmpty()) {
                    properties.setProperty(key, entry.value.getValue());
                }
            }
            try (FileOutputStream output = new FileOutputStream(NeuFiles.file("env"))) {
                properties.store(output, null);
            }
            Env.reload();
        }

        private void loadEnvironment() {
            File file = NeuFiles.file("env");
            if (!file.isFile()) {
                return;
            }
            Properties properties = new Properties();
            try (FileInputStream input = new FileInputStream(file)) {
                properties.load(input);
                properties.stringPropertyNames().stream().sorted(String.CASE_INSENSITIVE_ORDER)
                        .forEach(key -> entries.add(new EnvEntry(key, properties.getProperty(key, ""))));
            } catch (Exception ex) {
                statusMessage = "Could not load environment variables";
                statusIsError = true;
            }
        }

        private List<EnvEntry> filteredEntries() {
            String query = filter.getValue().trim().toLowerCase(Locale.ROOT);
            if (query.isEmpty()) {
                return new ArrayList<>(entries);
            }
            List<EnvEntry> result = new ArrayList<>();
            for (EnvEntry entry : entries) {
                if (entry.key.getValue().toLowerCase(Locale.ROOT).contains(query)
                        || entry.value.getValue().toLowerCase(Locale.ROOT).contains(query)) {
                    result.add(entry);
                }
            }
            return result;
        }

        private void addOrFocusQuickKey(String key) {
            filter.setValue("");
            for (EnvEntry entry : entries) {
                if (entry.key.getValue().equalsIgnoreCase(key)) {
                    focusEditor(entry.value);
                    return;
                }
            }
            EnvEntry entry = new EnvEntry(key, "");
            entries.add(entry);
            scrollOffset = Integer.MAX_VALUE;
            focusEditor(entry.value);
        }

        private void cancelDeleteConfirmations(EnvEntry except) {
            for (EnvEntry entry : entries) {
                if (entry != except) {
                    entry.confirmDelete = false;
                }
            }
        }
    }

    private void browseDirectory(TextEditor target, String title) {
        File current = new File(target.getValue().trim());
        NeuFileChooser.folder(graphicsPanel, title, current.isDirectory() ? current : null, true,
                file -> target.setValue(file.getAbsolutePath()));
    }

    /**
     * Only a directory the user just typed or picked has to exist. A saved one may sit on an
     * external drive that is unplugged right now, and that must not block saving other settings.
     */
    private static boolean isNewMissingDirectory(TextEditor editor) {
        String path = editor.getValue().trim();
        return editor.isModified() && !path.isEmpty() && !new File(path).isDirectory();
    }

    private static String validateHttpUrl(String value, String label) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty()) {
            return null;
        }
        try {
            URI uri = new URI(normalized);
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    || uri.getHost() == null) {
                return label + " URL must be a valid http:// or https:// address.";
            }
        } catch (Exception ignored) {
            return label + " URL must be a valid http:// or https:// address.";
        }
        return null;
    }

    private static String normalizeUrl(String value, String fallback) {
        String normalized = value == null ? "" : value.trim();
        if (normalized.isEmpty()) {
            normalized = fallback;
        }
        return normalized.replaceAll("/+$", "");
    }

    private static JSONObject readSettingsJson() {
        try {
            File file = NeuFiles.settings();
            if (file.isFile()) {
                return new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            }
        } catch (Exception ex) {
            ex.printStackTrace();
        }
        return new JSONObject();
    }

    private static List<String> wrapLines(FontMetrics metrics, String text, int width, int maxLines) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split("\\s+")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (metrics.stringWidth(candidate) <= width || line.isEmpty()) {
                line = new StringBuilder(candidate);
            } else {
                lines.add(line.toString());
                line = new StringBuilder(word);
            }
        }
        lines.add(line.toString());
        if (lines.size() <= maxLines) {
            return lines;
        }
        List<String> kept = new ArrayList<>(lines.subList(0, maxLines));
        kept.set(maxLines - 1, clipText(metrics, kept.get(maxLines - 1) + " " + lines.get(maxLines), width));
        return kept;
    }

    private static String clipText(FontMetrics metrics, String text, int width) {
        if (metrics.stringWidth(text) <= width) {
            return text;
        }
        String suffix = "…";
        int end = text.length();
        while (end > 0 && metrics.stringWidth(text.substring(0, end) + suffix) > width) {
            end--;
        }
        return text.substring(0, end) + suffix;
    }
}
