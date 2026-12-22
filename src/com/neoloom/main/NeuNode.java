package com.neoloom.main;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.Icon;

import jiconfont.icons.font_awesome.FontAwesome;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.OmniType;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.gui.nodes.Node.Control;
import com.jinteractive.gui.nodes.Node.Field;
import com.jinteractive.gui.nodes.Node.Port;
import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.gui.nodes.NodeGraphNavigator;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Env;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.Video;
import com.loom.Audio;
import com.loom.FileLoader;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.nodes.AdvancedHttpServerNode;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;
import com.loom.graph.nodes.EnvironmentVariableNode;
import com.loom.graph.nodes.GlobalNode;
import com.loom.graph.nodes.HttpServerNode;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.ModuleOutputNode;
import com.loom.graph.nodes.ScriptNode;
import com.loom.graph.nodes.ShaderApplyNode;
import com.loom.graph.nodes.StaticDataNode;
import com.loom.graph.nodes.TextNode;
import com.loom.localmodels.LocalModelManager;
import com.loom.ollama.OllamaUtility;
import com.neoloom.gui.NeuFileChooser;
import com.neoloom.gui.NeuUI;
import com.neoloom.gui.ProjectPanelDisplay;
import com.neoloom.gui.WildcardHighlighter;
import com.neoloom.project.StandardLibrary;

/**
 * Neu's Loom-backed node card. The card is one Display; fields, quick editors,
 * buttons and ports are plain state drawn and edited by the Node superclass.
 */
public class NeuNode extends com.jinteractive.gui.nodes.Node implements ValuableDisplay {
    private static final Pattern MODEL_OPTIONS_PATTERN = Pattern.compile("^#\\{([^}]+)}$");
    private static final Pattern OLLAMA_MODEL_OPTIONS_PATTERN = Pattern.compile(
            "^@\\{(?:ollama-)?models}$", Pattern.CASE_INSENSITIVE);
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();
    /** Remote Select options are shared by URL and refreshed off the UI thread. */
    private static final long REMOTE_OPTIONS_TTL_MS = 5000;
    private static final Map<String, RemoteOptions> REMOTE_OPTIONS = new ConcurrentHashMap<String, RemoteOptions>();
    private static final ExecutorService REMOTE_OPTIONS_EXECUTOR = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "NeuNode-Select-Options");
        thread.setDaemon(true);
        return thread;
    });
    private static final String[] TYPE_STRINGS = { "Text", "Select", "Number", "True/False", "JSON", "Image",
            "Video", "Audio", "List", "File", "Any" };
    private static final Class<?>[] CLASSES = { String.class, String[].class, Double.class, Boolean.class,
            JSONObject.class, BufferedImage.class, Video.class, Audio.class, JSONArray.class, File.class, Object.class };

    private Node node;
    final ArrayList<Field> inputs = new ArrayList<Field>();
    final ArrayList<Field> outputs = new ArrayList<Field>();
    final HashMap<Attribute, Field> attrMap = new HashMap<Attribute, Field>();
    private boolean rebuilding;
    private boolean synchronizingPorts;
    private boolean synchronizingControlValues;
    private float updateTimer;
    private String original = "";
    public JSONObject lastObj;

    public NeuNode(GraphicsPanel panel, NodeGraph nodeGraph, Vector2D position, Node node) {
        super(panel, panel.getCamera(), nodeGraph, addHyphen(node.getClass().getSimpleName()), position);
        this.node = node;
        normalizeModuleEndpointModel();
        setPreferredWidth(300);
        setBorderThickness(1f);
        updateTitle();
        updateBorderColor();
        construct();
    }

    /** A node participates in paint, hover and input only while its tab is active. */
    @Override
    public boolean isEffectivelyVisible() {
        return super.isEffectivelyVisible()
                && (Neu.mainNodeGraph == null || Neu.mainNodeGraph == nodeGraph);
    }

    @Override
    public void destroy() {
        if (isDestroyed()) return;
        super.destroy();
        if (node != null) node.destroy();
    }

    @Override
    public void think(Float delta) {
        setEnabled(!nodeGraph.readOnly);
        updateBorderColor();
        float frameDelta = delta == null ? 0f : delta;
        updateTimer += frameDelta;
        if (updateTimer >= 1f) {
            updateTimer = 0f;
            updateTitle();
            setInputs();
            syncVisualConnections();
        }
        super.think(delta);
    }

    /** Origin last checked by {@link #isLibraryModule}, and the answer; origins change only on import or refactor. */
    private String libraryCheckOrigin;
    private boolean libraryCheckResult;

    /** Whether this module node was imported from the standard library or a project's lib/ folder. */
    private boolean isLibraryModule(ModuleNode module) {
        String origin = module.properties.optString("origin", "").trim();
        if (!origin.equals(libraryCheckOrigin)) {
            libraryCheckOrigin = origin;
            libraryCheckResult = !origin.isEmpty() && StandardLibrary.isLibraryModule(new File(origin));
        }
        return libraryCheckResult;
    }

    // Keep the existing field origins and wire anchors, with room for a second line of timing.
    private static final int TITLE_HEIGHT = 54;
    private final Rectangle closeButton = new Rectangle();
    private Icon tileIcon;
    private Color tileColor;
    private FontAwesome tileGlyph;

    private FontAwesome nodeGlyph() {
        if (node instanceof ModuleInputNode) return FontAwesome.SIGN_IN;
        if (node instanceof ModuleOutputNode) return FontAwesome.SIGN_OUT;
        if (node instanceof ModuleNode module) return isLibraryModule(module) ? FontAwesome.BOOK : FontAwesome.CUBE;
        if (node instanceof StaticDataNode) return FontAwesome.FILE_O;
        if (node instanceof ScriptNode || node instanceof ShaderApplyNode) return FontAwesome.CODE;
        if (node instanceof TextNode) return FontAwesome.FONT;
        if (node instanceof AutoComfyUIWorkflowNode) return FontAwesome.SITEMAP;
        if (node instanceof GlobalNode || node instanceof EnvironmentVariableNode) return FontAwesome.SLIDERS;
        return FontAwesome.BOLT;
    }

    @Override
    protected int drawFrame(Graphics2D g, boolean showClose, boolean closeHovered) {
        int width = bounds.getWidth(), height = bounds.getHeight();
        boolean hover = isHovered() || isFocused();
        boolean running = node.getGraph() != null && node.getGraph().isRunning;
        Color border = getBorderColor();
        FontAwesome glyph = nodeGlyph();
        Color tint = running ? (node.complete ? NeuUI.SUCCESS : NeuUI.WARNING)
                : glyph == FontAwesome.BOOK ? NeuUI.LIBRARY
                : border == NeuUI.HAIRLINE ? NeuUI.accent() : NeuUI.mix(border, Color.WHITE, 0.36f);
        if (glyph != tileGlyph || !tint.equals(tileColor)) {
            tileGlyph = glyph;
            tileColor = tint;
            tileIcon = ProjectPanelDisplay.icon(glyph, 13, tint);
        }

        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(NeuUI.PANEL);
        g.fillRoundRect(0, 0, width, height, NeuUI.WINDOW_ARC, NeuUI.WINDOW_ARC);
        if (hover) {
            g.setColor(NeuUI.SURFACE);
            g.fillRoundRect(0, 0, width, height, NeuUI.WINDOW_ARC, NeuUI.WINDOW_ARC);
        }
        float stroke = drawSelectionBox || running ? 2f : getBorderThickness();
        g.setStroke(new BasicStroke(stroke));
        g.setColor(drawSelectionBox ? NeuUI.TEXT : hover ? NeuUI.mix(border, Color.WHITE, 0.15f) : border);
        g.draw(new RoundRectangle2D.Float(stroke / 2, stroke / 2, width - stroke, height - stroke,
                NeuUI.WINDOW_ARC, NeuUI.WINDOW_ARC));

        int cy = infoCenterY();
        NeuUI.iconTile(g, tileIcon, 14, cy - 12, 24, tint, hover ? 1f : 0f);
        NeuUI.placeClose(closeButton, width, TITLE_HEIGHT);
        int infoX = getDescription().isEmpty() ? -1 : closeButton.x - 18;
        int room = (infoX < 0 ? closeButton.x - 8 : infoX - 14) - 48;
        boolean timed = !getSubtitle().isEmpty();
        g.setFont(NeuUI.buttonFont());
        g.setColor(NeuUI.TEXT);
        g.drawString(NeuUI.fit(g.getFontMetrics(), getTitle(), room), 48,
                NeuUI.baseline(g.getFontMetrics(), timed ? cy - 8 : cy));
        if (timed) {
            g.setFont(NeuUI.smallFont());
            g.setColor(NeuUI.MUTED);
            g.drawString(NeuUI.fit(g.getFontMetrics(), getSubtitle(), room), 48,
                    NeuUI.baseline(g.getFontMetrics(), cy + 9));
        }
        g.setColor(NeuUI.HAIRLINE);
        g.fillRect(2, TITLE_HEIGHT - 1, width - 4, 1);
        // The shared flag also enables hit testing. Neu keeps the button visible at rest.
        if (showCloseOnHover) NeuUI.closeButton(g, closeButton, closeHovered ? 1f : 0f);
        g.setStroke(new BasicStroke(1f));
        return infoX;
    }

    @Override
    protected int infoCenterY() { return TITLE_HEIGHT / 2; }

    @Override
    protected boolean overClose(float x, float y) {
        NeuUI.placeClose(closeButton, bounds.getWidth(), TITLE_HEIGHT);
        return closeButton.contains(x, y);
    }

    @Override
    protected void styleFieldLabel(Graphics2D g, boolean showControl, boolean enabled) {
        g.setFont(showControl ? NeuUI.buttonFont() : NeuUI.bodyFont());
        g.setColor(!enabled ? NeuUI.DIM : showControl ? NeuUI.MUTED : NeuUI.TEXT);
    }

    @Override
    protected void drawSurface(Graphics2D g, Control control, int x, int y, int width, int height) {
        NeuUI.input(g, new Rectangle(x, y, width, height),
                control.isFocused() ? 1f : control.isHovered() && control.enabled ? 0.25f : 0f, false);
    }

    @Override
    protected void drawControl(Graphics2D g, Control control) {
        if (control.buttonAction == null && control.type != OmniType.BOOLEAN) {
            super.drawControl(g, control);
            return;
        }
        int x = Math.round(control.bounds.position.x - bounds.position.x);
        int y = Math.round(control.bounds.position.y - bounds.position.y);
        int width = control.bounds.getWidth(), height = control.bounds.getHeight();
        float hover = control.enabled && control.isHovered() ? 1f : 0f;
        if (control.buttonAction != null) {
            NeuUI.button(g, new Rectangle(x, y, width, height), control.getText(), null,
                    NeuUI.ButtonStyle.SECONDARY, hover, control.enabled);
        } else {
            boolean on = Boolean.TRUE.equals(control.getValue());
            NeuUI.toggle(g, new Rectangle(x, y + height / 2 - 9, 32, 18), on ? 1f : 0f, hover);
            g.setFont(NeuUI.bodyFont());
            g.setColor(control.enabled ? NeuUI.TEXT : NeuUI.DIM);
            g.drawString(on ? "Enabled" : "Disabled", x + 42, NeuUI.baseline(g.getFontMetrics(), y + height / 2));
        }
    }

    private void updateBorderColor() {
        if (node != null && node.getGraph() != null && node.getGraph().isRunning) {
            setBorderColor(node.complete ? Colors.lightgreen : Colors.orange);
            return;
        }
        if (node instanceof ModuleInputNode || node instanceof ModuleOutputNode) {
            Class<?> type = node instanceof ModuleInputNode
                    ? ((ModuleInputNode) node).type : ((ModuleOutputNode) node).type;
            setBorderColor(borderColorForEndpointType(type));
        } else if (node instanceof ModuleNode module) {
            setBorderColor(isLibraryModule(module) ? NeuUI.LIBRARY_OUTLINE : Colors.purple);
        } else if (node instanceof AutoComfyUIWorkflowNode) {
            setBorderColor(Colors.purple);
        } else if (node instanceof StaticDataNode) {
            setBorderColor(Colors.darkblue);
        } else if (node instanceof GlobalNode || node instanceof EnvironmentVariableNode) {
            setBorderColor(Colors.gray);
        } else {
            setBorderColor(NeuUI.HAIRLINE);
        }
    }

    static Color borderColorForEndpointType(Class<?> type) {
        if (type == null || type == Object.class) return Colors.darkbrown;
        if (type == String[].class) return Colors.lightbrown;
        if (type == String.class || CharSequence.class.isAssignableFrom(type)) return Colors.brown;
        if ((type.isPrimitive() && type != boolean.class) || Number.class.isAssignableFrom(type))
            return Colors.purple;
        if (type == boolean.class || type == Boolean.class) return Colors.yellow;
        if (JSONObject.class.isAssignableFrom(type) || Map.class.isAssignableFrom(type)) return Colors.green;
        if (Image.class.isAssignableFrom(type)) return Colors.blue;
        if (Video.class.isAssignableFrom(type)) return Colors.red;
        if (Audio.class.isAssignableFrom(type)) return Colors.orange;
        if (JSONArray.class.isAssignableFrom(type) || List.class.isAssignableFrom(type) || type.isArray())
            return Colors.pink;
        if (File.class.isAssignableFrom(type) || Path.class.isAssignableFrom(type)) return Colors.lightgray;
        return Colors.darkbrown;
    }

    public void construct() {
        rebuilding = true;
        try {
            for (Port port : new ArrayList<Port>(ports)) port.detach();
            clearFields();
            inputs.clear();
            outputs.clear();
            attrMap.clear();

            addNodeSpecificControls();
            for (Attribute attribute : new ArrayList<Attribute>(node.getAttributes())) {
                if (isDynamicAttribute(attribute)) continue;
                if (node instanceof AdvancedHttpServerNode && AdvancedHttpServerNode.isRouteAttribute(attribute))
                    continue;
                addAttributeField(attribute);
            }
            original = node.toString();
        } finally {
            rebuilding = false;
        }
        syncVisualConnections();
    }

    private void addNodeSpecificControls() {
        if (node instanceof ShaderApplyNode) {
            addAction("Shader input", "+ Add input", () -> addShaderAttribute("float", nextDynamicName("input")));
            for (Attribute attribute : new ArrayList<Attribute>(node.getAttributes()))
                if (isDynamicAttribute(attribute)) addDynamicInputEditor(attribute, true);
        } else if (node instanceof ScriptNode) {
            addAction("Script input", "+ Add input", () -> addScriptAttribute("Any", nextScriptInputName()));
            for (Attribute attribute : new ArrayList<Attribute>(node.getAttributes()))
                if (isDynamicAttribute(attribute)) addDynamicInputEditor(attribute, false);
        } else if (node instanceof StaticDataNode) {
            StaticDataNode data = (StaticDataNode) node;
            addAction("File", "Choose file", () -> chooseFileForStaticData(data));
            addAction("Data", "Reload", () -> reloadStaticData(data));
            String path = data.properties.optString("filePath", "");
            if (!path.isEmpty()) addAction("Source", new File(path).getName(), () -> openFile(path));
        } else if (node instanceof ModuleInputNode) {
            addModuleEndpointControls((ModuleInputNode) node);
        } else if (node instanceof ModuleOutputNode) {
            addModuleEndpointControls((ModuleOutputNode) node);
        } else if (node instanceof ModuleNode) {
            addModuleControls((ModuleNode) node);
        } else if (node instanceof AutoComfyUIWorkflowNode) {
            addWorkflowControls((AutoComfyUIWorkflowNode) node);
        } else if (node instanceof AdvancedHttpServerNode) {
            addAction("Routes", "+ Add route", () -> addAdvancedHttpRoute("GET", nextAdvancedHttpRoutePath()));
            addAction("Server", "Open in browser", this::openHttpServer);
            for (Attribute attribute : new ArrayList<Attribute>(node.getAttributes()))
                if (AdvancedHttpServerNode.isRouteAttribute(attribute)) addRouteEditor(attribute);
        } else if (node instanceof HttpServerNode) {
            addAction("Server", "Open in browser", this::openHttpServer);
        }
    }

    private boolean isDynamicAttribute(Attribute attribute) {
        return (node instanceof ShaderApplyNode || node instanceof ScriptNode)
                && attribute.label.startsWith("(") && attribute.label.contains(")");
    }

    private void addAction(String label, String buttonText, Runnable action) {
        super.addControl(label, Control.button(buttonText, action));
    }

    private void addModuleEndpointControls(ModuleInputNode endpoint) {
        Control name = Control.text(endpoint.label);
        name.multiline = name.wordwrap = false;
        name.changeAction = control -> endpoint.setLabel(control.getText().trim());
        super.addControl("Label", name);
        addTypeControl(endpoint.type, selected -> changeModuleEndpointType(endpoint, selected));
    }

    private void addModuleEndpointControls(ModuleOutputNode endpoint) {
        Control name = Control.text(endpoint.label);
        name.multiline = name.wordwrap = false;
        name.changeAction = control -> endpoint.setLabel(control.getText().trim());
        super.addControl("Label", name);
        addTypeControl(endpoint.type, selected -> changeModuleEndpointType(endpoint, selected));
    }

    private void addTypeControl(Class<?> current, java.util.function.Consumer<Class<?>> callback) {
        Control type = Control.select(String.join("\n", TYPE_STRINGS), classToString(current));
        type.changeAction = control -> {
            int index = control.getSelectedIndex();
            if (index >= 0 && index < CLASSES.length) callback.accept(CLASSES[index]);
        };
        super.addControl("Type", type);
    }

    private void changeModuleEndpointType(Node endpoint, Class<?> selected) {
        applyModuleEndpointType(endpoint, selected);
        construct();
    }

    private void normalizeModuleEndpointModel() {
        if (!(node instanceof ModuleInputNode) && !(node instanceof ModuleOutputNode)) return;
        Class<?> current = node instanceof ModuleInputNode
                ? ((ModuleInputNode) node).type : ((ModuleOutputNode) node).type;
        applyModuleEndpointType(node, stringToClass(classToString(current)));
    }

    private void applyModuleEndpointType(Node endpoint, Class<?> selected) {
        Attribute valueAttribute = endpoint.getAttribute("value");
        if (valueAttribute != null && valueAttribute.options != null && !valueAttribute.options.isBlank())
            endpoint.properties.put("options", valueAttribute.options);
        Object previous = endpoint.properties.opt("quick_value");
        if (endpoint instanceof ModuleInputNode) ((ModuleInputNode) endpoint).setType(selected);
        else if (endpoint instanceof ModuleOutputNode) ((ModuleOutputNode) endpoint).setType(selected);
        valueAttribute = endpoint.getAttribute("value");
        if (valueAttribute != null) {
            valueAttribute.options = selected == String[].class
                    ? endpoint.properties.optString("options", "") : null;
        }
        Object normalized = normalizeEndpointQuickValue(selected, previous);
        if (normalized == null) endpoint.properties.remove("quick_value");
        else endpoint.properties.put("quick_value", normalized);
    }

    static Object normalizeEndpointQuickValue(Class<?> type, Object value) {
        if (value == JSONObject.NULL) value = null;
        if (type == null || type == Object.class) return value;
        if (type == String.class) return value == null ? "" : String.valueOf(value);
        if (type == String[].class) {
            if (value instanceof String[] && ((String[]) value).length > 0) return ((String[]) value)[0];
            return value == null ? "" : String.valueOf(value);
        }
        if (type == Double.class) {
            if (value instanceof Number) return Double.valueOf(((Number) value).doubleValue());
            try { return Double.valueOf(String.valueOf(value)); }
            catch (Exception ignored) { return Double.valueOf(0d); }
        }
        if (type == Boolean.class) {
            if (value instanceof Boolean) return value;
            if (value instanceof Number) return ((Number) value).doubleValue() != 0d;
            return Boolean.valueOf(String.valueOf(value));
        }
        if (type == JSONObject.class) {
            if (value instanceof JSONObject) return value;
            try { return new JSONObject(value == null ? "{}" : String.valueOf(value)); }
            catch (Exception ignored) { return new JSONObject(); }
        }
        if (type == JSONArray.class) {
            if (value instanceof JSONArray) return value;
            if (value instanceof Iterable<?>) {
                JSONArray array = new JSONArray();
                for (Object element : (Iterable<?>) value) array.put(element);
                return array;
            }
            try { return new JSONArray(value == null ? "[]" : String.valueOf(value)); }
            catch (Exception ignored) { return new JSONArray(); }
        }
        if (type == File.class) {
            if (value instanceof File) return value;
            return value == null || String.valueOf(value).isBlank() ? null : new File(String.valueOf(value));
        }
        if (Image.class.isAssignableFrom(type)) {
            // The image control stores base64 text, which is also how it is saved;
            // dropping it here erased the module input's image whenever a card was built.
            if (value instanceof Image || value instanceof byte[]) return value;
            return value instanceof CharSequence && !value.toString().isBlank() ? value.toString() : null;
        }
        if (Video.class.isAssignableFrom(type)) return value instanceof Video ? value : null;
        if (Audio.class.isAssignableFrom(type)) return value instanceof Audio ? value : null;
        return value;
    }

    private void addModuleControls(ModuleNode module) {
        String origin = module.properties.optString("origin", "").trim();
        File file = origin.isEmpty() ? null : new File(origin);
        if (file != null && file.isFile()) {
            addAction("Module", "Edit", () -> { if (Neu.neu != null) Neu.neu.openFile(file); });
            addAction("Origin", "Reload", () -> {
                nodeGraph.createHistoricRecord(true);
                module.setModuleGraph(Graph.fromJSON(new JSONObject(FileLoader.loadExternalFile(file.getAbsolutePath()))));
                construct();
                if (Neu.mainNodeGraph != null) Neu.mainNodeGraph.refresh();
            });
        } else {
            addAction("Module", "Save to projects", () -> saveMissingModuleOrigin(module, origin));
        }
    }

    private void addWorkflowControls(AutoComfyUIWorkflowNode workflow) {
        String warning = workflow.properties.optString("workflowConversionWarning", "");
        if (!warning.isBlank()) addAction("Workflow needs attention", "Show import error", () -> {
            if (Neu.neu != null) Neu.neu.alert(warning);
        });
        addAction("Inputs", "Refresh workflow inputs", () -> {
            setInputs();
            nodeGraph.createHistoricRecord(true);
            LoomComfyUI.clearObjectInfoCache();
            workflow.refreshWorkflowInputs();
            construct();
        });
        File origin = new File(workflow.properties.optString("origin", ""));
        if (origin.isFile()) addAction("Workflow", "Reload workflow", () -> {
            HashMap<String, Attribute> connections = new HashMap<String, Attribute>();
            for (Attribute attribute : workflow.getAttributes())
                if (attribute.getConnected() != null) connections.put(attribute.label, attribute.getConnected());
            nodeGraph.createHistoricRecord(true);
            workflow.reloadWorkflow();
            for (Map.Entry<String, Attribute> entry : connections.entrySet()) {
                Attribute attribute = workflow.getAttribute(entry.getKey());
                if (attribute != null) attribute.connect(entry.getValue());
            }
            construct();
            if (Neu.mainNodeGraph != null) Neu.mainNodeGraph.refresh();
        });
        else addAction("Workflow", "Set origin", () -> chooseWorkflowOrigin(workflow));
        if (origin.isFile()) addAction("Workflow", FileBrowser.revealLabel(), () -> revealFile(origin));
    }

    private void chooseWorkflowOrigin(AutoComfyUIWorkflowNode workflow) {
        NeuFileChooser.open(graphicsPanel, "Choose Workflow JSON", null, file -> {
            workflow.properties.put("origin", file.getAbsolutePath());
            nodeGraph.createHistoricRecord(true);
            workflow.reloadWorkflow();
            construct();
            if (Neu.mainNodeGraph != null) Neu.mainNodeGraph.refresh();
        }, "json");
    }

    private void addAttributeField(Attribute attribute) {
        Class<?> type = attribute.getType();
        if (attribute.isInput()) {
            Object value = node.properties.has("quick_" + attribute.label)
                    ? node.properties.opt("quick_" + attribute.label) : attribute.getValue();
            Control control;
            if (attribute.hasOptions() || String[].class.isAssignableFrom(type)) {
                control = createSelectControl(attribute, value);
            } else if (Boolean.class.isAssignableFrom(type) || type == boolean.class) {
                control = Control.toggle(value instanceof Boolean ? (Boolean) value : Boolean.FALSE);
            } else if (type == Long.class || type == long.class || type == BigInteger.class) {
                // The shared number editor returns a 32-bit Integer. Seed widgets
                // need an exact decimal editor, including values above 2^53.
                control = Control.text(value == null ? "0" : value);
                control.multiline = control.wordwrap = false;
            } else if (isNumeric(type)) {
                control = Control.number(value instanceof Number ? (Number) value : Integer.valueOf(0));
                control.isInteger = isIntegerType(type);
            } else if (Image.class.isAssignableFrom(type) || Video.class.isAssignableFrom(type)) {
                control = new Control(OmniType.IMAGE, 25, 6);
                if (value != null) control.setValue(value);
            } else if (JSONObject.class.isAssignableFrom(type)) {
                control = new Control(OmniType.JSON, 30, 4);
                control.multiline = control.wordwrap = true;
                control.setValue(value == null ? new JSONObject() : value);
            } else if (JSONArray.class.isAssignableFrom(type) || List.class.isAssignableFrom(type)) {
                control = new Control(OmniType.JSON, 30, 4);
                control.multiline = control.wordwrap = true;
                control.setValue(value == null ? new JSONArray() : value);
            } else if (File.class.isAssignableFrom(type)) {
                control = new Control(OmniType.TEXT, 30, 1);
                control.multiline = false;
                control.setValue(value instanceof File ? ((File) value).getPath() : value == null ? "" : value);
            } else if (String.class.isAssignableFrom(type)) {
                int rows = node instanceof TextNode ? 12 : 1;
                control = new Control(OmniType.TEXT, node instanceof TextNode ? 60 : 30, rows);
                control.multiline = control.wordwrap = true;
                if (node instanceof TextNode) control.highlighter = WildcardHighlighter::highlight;
                control.setValue(value == null ? "" : value);
            } else {
                control = new Control(OmniType.ANY, 30, 1);
                control.setValue(value);
            }
            Field field = super.addInput(attribute.label, control);
            register(attribute, field);
            control.changeAction = changedControl -> {
                if (!synchronizingControlValues)
                    writeQuickValue(attribute, changedControl.getValue());
            };
        } else {
            Field field = super.addOutput(attribute.label);
            field.valueSupplier = attribute::getValue;
            register(attribute, field);
        }
    }

    private Control createSelectControl(Attribute attribute, Object value) {
        String sourceOptions = attribute.options == null ? "" : attribute.options;
        String resolved = isDynamicSelectOptions(sourceOptions)
                ? resolveDynamicSelectOptions(sourceOptions, attribute.label) : sourceOptions;
        Control select = Control.select(optionsIncludingSavedSelection(resolved, value), value);
        select.tickAction = new java.util.function.Consumer<Float>() {
            float timer = 1.5f; // remote options load asynchronously; pick them up quickly
            @Override public void accept(Float delta) {
                if (!isDynamicSelectOptions(attribute.options)) return;
                timer += delta == null ? 0f : delta;
                if (timer < 2f) return;
                timer = 0f;
                String next = resolveDynamicSelectOptions(attribute.options, attribute.label);
                Object selected = select.getValue();
                String displayed = optionsIncludingSavedSelection(next, selected);
                if (next != null && !displayed.equals(join(select.options, "\n"))) {
                    setSelectOptionsPreservingSelection(select, next, selected);
                }
            }
        };
        if ((node instanceof ModuleInputNode || node instanceof ModuleOutputNode)
                && String[].class.isAssignableFrom(attribute.getType())) {
            Control editor = new Control(OmniType.TEXT, 30, 4);
            editor.multiline = editor.wordwrap = true;
            String savedOptions = node.properties.optString("options", sourceOptions);
            editor.setValue(savedOptions);
            attribute.options = savedOptions;
            editor.changeAction = control -> {
                attribute.options = control.getText();
                node.properties.put("options", attribute.options);
                Object currentSelection = select.getValue();
                String displayedOptions = isDynamicSelectOptions(attribute.options)
                        ? resolveDynamicSelectOptions(attribute.options, attribute.label) : attribute.options;
                setSelectOptionsPreservingSelection(select, displayedOptions, currentSelection);
            };
            super.addControl(attribute.label + " options", editor);
        }
        return select;
    }

    /** Programmatic option refreshes must never masquerade as user selections. */
    private void setSelectOptionsPreservingSelection(Control select, String options, Object selected) {
        boolean wasSynchronizing = synchronizingControlValues;
        synchronizingControlValues = true;
        try {
            select.setOptions(optionsIncludingSavedSelection(options, selected));
            if (selected != null) select.setValue(selected);
        } finally {
            synchronizingControlValues = wasSynchronizing;
        }
    }

    /** Keeps a saved textual default visible while an async/stale option source catches up. */
    private static String optionsIncludingSavedSelection(String options, Object selected) {
        String source = options == null ? "" : options;
        if (!(selected instanceof CharSequence)) return source;
        String saved = selected.toString().trim();
        if (saved.isEmpty()) return source;
        for (String option : source.split("\\R"))
            if (saved.equals(option.trim())) return source;
        return source.isBlank() ? saved : source + "\n" + saved;
    }

    /** Keeps a Select endpoint's source editor, dropdown and serialized model in sync. */
    void setTerminalOptions(String terminalLabel, String options) {
        Attribute attribute = node == null ? null : node.getAttribute(terminalLabel);
        if (attribute == null) return;
        String normalized = options == null ? "" : options;
        attribute.options = normalized;
        if ((node instanceof ModuleInputNode || node instanceof ModuleOutputNode)
                && String[].class.isAssignableFrom(attribute.getType()))
            node.properties.put("options", normalized);

        Control editor = getControl(terminalLabel + " options");
        if (editor != null && !normalized.equals(editor.getText())) {
            editor.setValue(normalized);
            return; // Its change callback updates the dropdown while preserving selection.
        }

        Field field = attrMap.get(attribute);
        Control select = field == null ? null : field.control;
        if (select == null || select.type != OmniType.SELECT) return;
        Object selected = select.getValue();
        String displayedOptions = isDynamicSelectOptions(normalized)
                ? resolveDynamicSelectOptions(normalized, attribute.label) : normalized;
        setSelectOptionsPreservingSelection(select, displayedOptions, selected);
    }

    private void register(Attribute attribute, Field field) {
        attrMap.put(attribute, field);
        if (node instanceof AutoComfyUIWorkflowNode workflow)
            field.displayLabel = workflow.getDisplayLabel(attribute);
        (attribute.isInput() ? inputs : outputs).add(field);
        field.setColor(colorForType(attribute.getType()));
        field.port.contextAction = port -> createModuleEndpoint(attribute, port);
        if (attribute.isInput()) {
            field.port.connectAction = other -> {
                if (rebuilding || synchronizingPorts) return;
                Attribute source = attributeFor(other);
                if (source != null) attribute.connect(source);
            };
            field.port.disconnectAction = ignored -> {
                if (!rebuilding && !synchronizingPorts) attribute.disconnect();
            };
        }
    }

    /** Restores the terminal shortcut formerly owned by NeuDataTerminal. */
    private void createModuleEndpoint(Attribute attribute, Port port) {
        if (!(nodeGraph instanceof NeuGraph) || attribute == null || port == null) return;
        Neu host = graphicsPanel instanceof Neu ? (Neu) graphicsPanel : Neu.neu;
        if (host == null) return;

        String name = moduleEndpointName(attribute.label);
        Object value = node.properties.opt("quick_" + attribute.label);
        if (value == null && attribute.getConnected() == null) value = attribute.getValue();
        String script = buildCreateModuleEndpointScript(attribute,
                NodeGraphNavigator.getTerminalId(port), name, value);

        NeuGraph graph = (NeuGraph) nodeGraph;
        // Older graph-loading paths do not always initialize these references;
        // MagicHand needs both to animate and resolve the newly-created terminal.
        graph.setPanel(graphicsPanel);
        graph.setCamera(getCamera());
        MagicHand hand = new MagicHand(graph, getCamera());
        hand.cameraFollow = false;
        host.addMagicHand(hand);

        Thread macro = new Thread(() -> {
            try {
                hand.executeNewlineSequence(script, null);
            } catch (Throwable exception) {
                exception.printStackTrace();
            } finally {
                hand.destroy();
            }
        }, "Terminal-Module-Macro-" + node.getID());
        macro.setDaemon(true);
        macro.start();
    }

    static String buildCreateModuleEndpointScript(Attribute attribute, int terminalId, String name, Object value) {
        Class<?> nodeType = attribute.getType() == null ? Object.class : attribute.getType();
        if (attribute.isOutput()) {
            return "createoutput " + classToString(nodeType) + " " + quoteMagicHandArg(name + "_")
                    + "\ngetid @0 value"
                    + "\nconnect @1 " + terminalId;
        }

        boolean selectInput = attribute.hasOptions();
        String shortcutOptions = attribute.getOptionSource() != null
                ? attribute.getOptionSource() : attribute.options;
        StringBuilder script = new StringBuilder()
                .append("createinput ").append(selectInput ? "Select" : classToString(nodeType))
                .append(' ').append(quoteMagicHandArg(name))
                .append("\ngetid @0 output")
                .append("\nconnect @1 ").append(terminalId)
                .append("\ngetid @0 value");
        if (selectInput)
            script.append("\nsetoptions @3 ").append(quoteMagicHandArg(shortcutOptions));
        if (value != null && value != JSONObject.NULL)
            script.append("\ngoto @3\nset ").append(quoteMagicHandArg(value));
        return script.toString();
    }

    private static String moduleEndpointName(String label) {
        String name = label == null ? "" : label;
        if (name.contains(":"))
            name = name.substring(name.indexOf(':') + 1).replace(":", "").replace(" ", "").trim();
        return name;
    }

    private static String quoteMagicHandArg(Object value) {
        String text = value == null ? "" : String.valueOf(value);
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t") + "\"";
    }

    private Attribute attributeFor(Port port) {
        if (port == null || !(port.parentNode instanceof NeuNode)) return null;
        NeuNode owner = (NeuNode) port.parentNode;
        for (Map.Entry<Attribute, Field> entry : owner.attrMap.entrySet())
            if (entry.getValue().port == port) return entry.getKey();
        return null;
    }

    public void syncVisualConnections() {
        if (!(nodeGraph instanceof NeuGraph)) return;
        synchronizingPorts = true;
        try {
            NeuGraph graph = (NeuGraph) nodeGraph;
            for (Map.Entry<Attribute, Field> entry : attrMap.entrySet()) {
                Attribute input = entry.getKey();
                if (!input.isInput()) continue;
                Attribute source = input.getConnected();
                Port expected = null;
                if (source != null) {
                    NeuNode sourceNode = graph.findParentNode(source);
                    Field sourceField = sourceNode == null ? null : sourceNode.attrMap.get(source);
                    expected = sourceField == null ? null : sourceField.port;
                }
                if (entry.getValue().port.getConnected() != expected)
                    entry.getValue().port.setConnected(expected);
            }
        } finally {
            synchronizingPorts = false;
        }
    }

    /** Holds the graph's lock so a tick can't write stale controls over a history restore. */
    public void setInputs() {
        synchronized (nodeGraph == null ? this : nodeGraph) {
            setInputs(node);
        }
    }

    /** Shows the saved quick_ values in this card's input controls. */
    void loadQuickValues() {
        for (Map.Entry<String, Object> entry : node.properties.toMap().entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith("quick_")) continue;
            Field input = getInput(key.replace("quick_", ""));
            if (input != null && input.control != null) input.control.setValue(entry.getValue());
        }
    }

    public void setInputs(Node loomNode) {
        if (loomNode == null) return;
        loomNode.properties.put("x", bounds.position.x);
        loomNode.properties.put("y", bounds.position.y);
        for (Map.Entry<Attribute, Field> entry : attrMap.entrySet()) {
            Attribute attribute = entry.getKey();
            Field field = entry.getValue();
            // A refreshed Select may temporarily display a fallback. Actual user
            // selections are already persisted by changeAction, so never let the
            // periodic UI snapshot replace an existing saved default.
            if (attribute.isInput() && attribute.getConnected() == null && field.control != null
                    && !(field.control.type == OmniType.SELECT
                            && node.properties.has("quick_" + attribute.label)))
                writeQuickValue(attribute, field.control.getValue());
        }
    }

    private void writeQuickValue(Attribute attribute, Object rawValue) {
        Object value = coerceValue(attribute, rawValue);
        if (value == null) node.properties.remove("quick_" + attribute.label);
        else node.properties.put("quick_" + attribute.label, value);
    }

    /**
     * Writes an input through to the Loom model as well as its transient editor.
     * Programmatic callers cannot rely only on {@link Control#setValue(Object)}:
     * controls intentionally suppress their change callback when the displayed
     * value is unchanged, which used to make an idempotent MagicHand set disappear
     * on the next graph reset.
     */
    Object setInputFieldValue(Field field, Object rawValue) {
        if (field == null || !field.isInput())
            throw new IllegalArgumentException("the target is not an input field");
        Attribute attribute = attributeFor(field.port);
        if (attribute == null)
            throw new IllegalArgumentException("the input is no longer attached to its Loom attribute");
        if (attribute.getConnected() != null)
            throw new IllegalArgumentException("the input is connected");

        Object value = coerceValue(attribute, rawValue);
        String key = "quick_" + attribute.label;
        if (value == null) node.properties.remove(key);
        else node.properties.put(key, value);

        // Keep the currently loaded runtime graph and the UI in agreement. The
        // quick_ property remains the source of truth after Graph.reset().
        attribute.setValue(value);
        field.setValue(value);
        return field.getValue();
    }

    private Object coerceValue(Attribute attribute, Object value) {
        if (value == JSONObject.NULL) return null;
        if (attribute.hasOptions()) return attribute.coerceOptionValue(value);
        Class<?> type = attribute.getType();
        if (value instanceof String && (type == Long.class || type == long.class || type == BigInteger.class)) {
            try {
                String decimal = ((String) value).trim();
                if (type == BigInteger.class) return new BigInteger(decimal);
                return Long.valueOf(decimal);
            } catch (NumberFormatException invalidNumber) {
                return null;
            }
        }
        if (value instanceof Number) {
            Number number = (Number) value;
            if (type == Integer.class || type == int.class) return number.intValue();
            if (type == Long.class || type == long.class) return number.longValue();
            if (type == Float.class || type == float.class) return number.floatValue();
            if (type == Double.class || type == double.class) return number.doubleValue();
            if (type == BigInteger.class) return BigInteger.valueOf(number.longValue());
            if (type == BigDecimal.class) return BigDecimal.valueOf(number.doubleValue());
        }
        if (type == String.class) return value == null ? "" : String.valueOf(value);
        if (type == Boolean.class || type == boolean.class) {
            if (value instanceof Boolean) return value;
            return Boolean.valueOf(String.valueOf(value));
        }
        if (type == JSONObject.class && value instanceof JSONObject) return value;
        if (type == JSONArray.class && value instanceof JSONArray) return value;
        if (File.class.isAssignableFrom(type)) {
            if (value instanceof File) return value;
            return value == null || String.valueOf(value).isBlank() ? null : new File(String.valueOf(value));
        }
        return value;
    }

    public Field getInput(String label) {
        for (Field field : inputs) if (field.getLabel().equals(label)) return field;
        return null;
    }

    public Field getOutput(String label) {
        for (Field field : outputs) if (field.getLabel().equals(label)) return field;
        return null;
    }

    public Node getNode() { return node; }
    public void setNode(Node value) { node = value; }

    @Override public String getSaveString() {
        setInputs();
        JSONObject result = node.toJSON();
        result.put("x", bounds.position.x);
        result.put("y", bounds.position.y);
        return result.toString();
    }

    @Override public void loadFromSaveString(String saveString) { new JSONObject(saveString); }

    @Override public Object getValue() {
        return node instanceof ModuleInputNode ? node.properties.opt("quick_value") : null;
    }

    @Override public void setValue(Object value) {
        if (!(node instanceof ModuleInputNode)) return;
        Field field = getInput("value");
        if (field != null && field.control != null) setInputFieldValue(field, value);
    }

    public void updateTitle() {
        String title = addHyphen(node.getClass().getSimpleName());
        if (node.properties.has("title")) title = node.properties.optString("title", title);
        title = capitalize(title.replace("-", " ").replace(".neu", "").replace("/", " : "));
        String timing = "";
        if (node.startTime > 0 && !node.complete)
            timing = TimeFormatter.formatDuration(System.currentTimeMillis() - node.startTime);
        else if (node.executionTime > 0)
            timing = TimeFormatter.formatDuration(node.executionTime);
        setTitle(title);
        if (node.calculating) {
            String progress = node instanceof com.loom.graph.nodes.ModelTaskNode task ? task.progress
                    : node instanceof ModuleNode module ? module.modelProgress() : "";
            if (!progress.isBlank()) timing = progress + " " + timing;
        }
        setSubtitle(timing);
        setDescription(node.nodeDescription);
    }

    public void updateOriginal() { original = node.toString(); }

    public static Color getColor(String input) { return colorForType(stringToClass(input)); }

    public static String addHyphen(String input) {
        return camelToHyphenCase(input == null ? "" : input.replace("Node", "").replace("node", ""));
    }

    public static String camelToHyphenCase(String input) {
        if (input == null || input.isEmpty()) return input;
        StringBuilder result = new StringBuilder().append(Character.toLowerCase(input.charAt(0)));
        for (int i = 1; i < input.length(); i++) {
            char previous = input.charAt(i - 1), current = input.charAt(i);
            if (Character.isUpperCase(current) && !Character.isUpperCase(previous)) result.append('-');
            result.append(Character.toLowerCase(current));
        }
        return result.toString();
    }

    public String capitalize(String text) {
        if (text == null || text.isEmpty()) return text;
        StringBuilder result = new StringBuilder();
        boolean next = true;
        for (char character : text.toCharArray()) {
            if (Character.isLetter(character)) {
                result.append(next ? Character.toUpperCase(character) : Character.toLowerCase(character));
                next = false;
            } else { result.append(character); next = true; }
        }
        return result.toString();
    }

    public static Class<?> stringToClass(String type) {
        if (type != null) for (int i = 0; i < TYPE_STRINGS.length; i++)
            if (TYPE_STRINGS[i].equalsIgnoreCase(type.trim())) return CLASSES[i];
        // Names models and people reach for first; the guide lists Boolean too.
        if (type != null) switch (type.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "boolean", "bool", "truefalse": return Boolean.class;
            case "integer", "int", "float", "double", "decimal", "numeric": return Double.class;
            case "string", "str": return String.class;
            case "object", "json object", "jsonobject": return JSONObject.class;
            case "array", "jsonarray": return JSONArray.class;
            default: break;
        }
        return Object.class;
    }

    public static String classToString(Class<?> type) {
        if (type == null || type == Object.class) return "Any";
        if (type == String[].class) return "Select";
        if (type == String.class || CharSequence.class.isAssignableFrom(type)) return "Text";
        if (isNumeric(type)) return "Number";
        if (type == Boolean.class || type == boolean.class) return "True/False";
        if (JSONObject.class.isAssignableFrom(type)) return "JSON";
        if (Image.class.isAssignableFrom(type)) return "Image";
        if (Video.class.isAssignableFrom(type)) return "Video";
        if (Audio.class.isAssignableFrom(type)) return "Audio";
        if (JSONArray.class.isAssignableFrom(type) || List.class.isAssignableFrom(type)
                || type.isArray()) return "List";
        if (File.class.isAssignableFrom(type)) return "File";
        return "Any";
    }

    private static Color colorForType(Class<?> type) {
        return borderColorForEndpointType(type);
    }

    private static boolean isArrayOrList(Class<?> type) {
        return type != null && (type.isArray() || List.class.isAssignableFrom(type)
                || JSONArray.class.isAssignableFrom(type));
    }

    private static boolean isNumeric(Class<?> type) {
        return type != null && (Number.class.isAssignableFrom(type) || type == int.class || type == long.class
                || type == float.class || type == double.class || type == short.class || type == byte.class);
    }

    private static boolean isIntegerType(Class<?> type) {
        return type == Integer.class || type == Long.class || type == Short.class || type == Byte.class
                || type == int.class || type == long.class || type == short.class || type == byte.class
                || type == BigInteger.class;
    }

    public Field addStringInput(String name, String value) { return addStandaloneInput(name, OmniType.TEXT, value, String.class); }
    public Field addArrayInput(String name) { return addStandaloneInput(name, OmniType.ANY, null, JSONArray.class); }
    public Field addJSONInput(String name, JSONObject value) { return addStandaloneInput(name, OmniType.JSON, value, JSONObject.class); }
    public Field addFileInput(String name, JSONObject value) { return addStandaloneInput(name, OmniType.ANY, value, File.class); }
    public Field addImageInput(String name) { return addStandaloneInput(name, OmniType.IMAGE, null, BufferedImage.class); }
    public Field addVideoInput(String name) { return addStandaloneInput(name, OmniType.IMAGE, null, Video.class); }
    public Field addAudioInput(String name) { return addStandaloneInput(name, OmniType.ANY, null, Audio.class); }
    public Field addDoubleInput(String name, Double value) { return addStandaloneInput(name, OmniType.NUMBER, value, Double.class); }
    public Field addBigDecimalInput(String name, BigDecimal value) { return addStandaloneInput(name, OmniType.NUMBER, value, BigDecimal.class); }
    public Field addBigIntegerInput(String name, BigInteger value) { return addStandaloneNumber(name, value, BigInteger.class, true); }
    public Field addIntegerInput(String name, Integer value) { return addStandaloneNumber(name, value, Integer.class, true); }
    public Field addNumberInput(String name, Integer value) { return addStandaloneNumber(name, value, Number.class, false); }
    public Field addLongInput(String name, Long value) { return addStandaloneNumber(name, value, Long.class, true); }
    public Field addBoolInput(String name, Boolean value) { return addStandaloneInput(name, OmniType.BOOLEAN, value, Boolean.class); }

    public Field addSelectInput(Attribute attribute, String name, String options, String value, boolean edit) {
        Control control = Control.select(optionsIncludingSavedSelection(options, value), value);
        Field field = super.addInput(name, control);
        field.setColor(colorForType(attribute == null ? Object.class : attribute.getType()));
        if (attribute != null) {
            register(attribute, field);
            control.changeAction = changedControl -> {
                if (!synchronizingControlValues)
                    writeQuickValue(attribute, changedControl.getValue());
            };
        }
        return field;
    }

    private Field addStandaloneNumber(String name, Number value, Class<?> type, boolean integer) {
        Field field = addStandaloneInput(name, OmniType.NUMBER, value, type);
        field.control.isInteger = integer;
        return field;
    }

    private Field addStandaloneInput(String name, OmniType type, Object value, Class<?> valueType) {
        Control control = new Control(type);
        if (value != null) control.setValue(value);
        Field field = super.addInput(name, control);
        field.setColor(colorForType(valueType));
        if (!inputs.contains(field)) inputs.add(field);
        return field;
    }

    public Field addImageOutput(String name) { return addStandaloneOutput(name, BufferedImage.class); }
    public Field addVideoOutput(String name) { return addStandaloneOutput(name, Video.class); }
    public Field addAudioOutput(String name) { return addStandaloneOutput(name, Audio.class); }
    public Field addArrayOutput(String name) { return addStandaloneOutput(name, JSONArray.class); }
    public Field addNumberOutput(String name) { return addStandaloneOutput(name, Number.class); }
    public Field addBoolOutput(String name) { return addStandaloneOutput(name, Boolean.class); }
    public Field addJSONOutput(String name) { return addStandaloneOutput(name, JSONObject.class); }
    public Field addFileOutput(String name) { return addStandaloneOutput(name, File.class); }

    private Field addStandaloneOutput(String name, Class<?> type) {
        Field field = super.addOutput(name);
        field.setColor(colorForType(type));
        Attribute attribute = node == null ? null : node.getAttribute(name);
        if (attribute != null) { field.valueSupplier = attribute::getValue; register(attribute, field); }
        else if (!outputs.contains(field)) outputs.add(field);
        return field;
    }

    public void addShaderAttribute(String type, String name) {
        String resolvedName = name == null || name.trim().isEmpty() ? nextDynamicName("input") : name.trim();
        node.addAttribute(new Attribute(node, shaderClass(type), "(" + type + ") " + resolvedName, IOState.INPUT, false));
        construct();
    }

    public void removeShaderAttribute(String type, String name) { removeShaderAttribute("(" + type + ") " + name); }
    public void removeShaderAttribute(String label) { removeDynamicAttribute(label); }
    public boolean hasShaderAttribute(String type, String name) { return node.hasAttribute("(" + type + ") " + name); }
    public List<String> getShaderAttributes() { return getDynamicAttributes(); }

    public void addScriptAttribute(String type, String name) {
        String resolvedName = name == null || name.trim().isEmpty() ? nextScriptInputName() : name.trim();
        String label = "(" + type + ") " + resolvedName;
        if (!node.hasAttribute(label)) node.addAttribute(new Attribute(node, scriptClass(type), label, IOState.INPUT, false));
        construct();
    }

    public void removeScriptAttribute(String type, String name) { removeScriptAttribute("(" + type + ") " + name); }
    public void removeScriptAttribute(String label) { removeDynamicAttribute(label); }
    public boolean hasScriptAttribute(String type, String name) { return node.hasAttribute("(" + type + ") " + name); }
    public List<String> getScriptAttributes() { return getDynamicAttributes(); }

    private void removeDynamicAttribute(String label) {
        Attribute attribute = node.getAttribute(label);
        if (attribute != null) { attribute.disconnect(); node.getAttributes().remove(attribute); construct(); }
    }

    private List<String> getDynamicAttributes() {
        ArrayList<String> result = new ArrayList<String>();
        for (Attribute attribute : node.getAttributes()) if (attribute.label.startsWith("(") && attribute.label.contains(")"))
            result.add(attribute.label);
        return result;
    }

    private String nextDynamicName(String base) {
        int index = 1;
        while (true) {
            String candidate = index == 1 ? base : base + "-" + index;
            boolean used = false;
            for (String label : getDynamicAttributes()) if (label.endsWith(") " + candidate)) { used = true; break; }
            if (!used) return candidate;
            index++;
        }
    }

    private String nextScriptInputName() { return nextDynamicName("input"); }

    private void addDynamicInputEditor(Attribute attribute, boolean shader) {
        addAttributeField(attribute);
        int close = attribute.label.indexOf(')');
        String currentType = attribute.label.substring(1, close).trim();
        String currentName = attribute.label.substring(close + 1).trim();
        String options = shader ? "float\nvec2\nvec3\nvec4\ntexture"
                : "Any\nText\nNumber\nTrue/False\nJSON\nImage\nVideo\nAudio\nList";
        Control type = Control.select(options, currentType);
        type.changeAction = control -> replaceDynamicAttribute(attribute, String.valueOf(control.getValue()), currentName, shader);
        super.addControl("Type", type);
        Control name = Control.text(currentName);
        name.multiline = name.wordwrap = false;
        name.changeAction = control -> {
            String next = control.getText().trim();
            if (!next.isEmpty() && !next.equals(currentName)) replaceDynamicAttribute(attribute, currentType, next, shader);
        };
        super.addControl("Name", name);
        addAction("", "Remove input", () -> removeDynamicAttribute(attribute.label));
    }

    private void replaceDynamicAttribute(Attribute old, String type, String name, boolean shader) {
        String label = "(" + type + ") " + name;
        if (old == null || old.label.equals(label) || node.hasAttribute(label)) return;
        Object value = old.getValue();
        Attribute connected = old.getConnected();
        Attribute replacement = new Attribute(node, shader ? shaderClass(type) : scriptClass(type), label, IOState.INPUT, false);
        replacement.setValue(value);
        if (connected != null) replacement.connect(connected);
        node.getAttributes().remove(old);
        node.addAttribute(replacement);
        construct();
    }

    private static Class<?> shaderClass(String type) {
        if ("float".equals(type)) return Float.class;
        if ("texture".equals(type)) return BufferedImage.class;
        if ("vec2".equals(type) || "vec3".equals(type) || "vec4".equals(type)) return Float[].class;
        throw new IllegalArgumentException("Unsupported shader type: " + type);
    }

    private static Class<?> scriptClass(String type) {
        if ("Text".equals(type)) return String.class;
        if ("Number".equals(type)) return Number.class;
        if ("True/False".equals(type)) return Boolean.class;
        if ("JSON".equals(type)) return JSONObject.class;
        if ("Image".equals(type)) return BufferedImage.class;
        if ("Video".equals(type)) return Video.class;
        if ("Audio".equals(type)) return Audio.class;
        if ("List".equals(type)) return JSONArray.class;
        return Object.class;
    }

    public void addAdvancedHttpRoute(String method, String path) {
        String label = AdvancedHttpServerNode.formatRouteLabel(method, path);
        if (!node.hasAttribute(label)) node.addAttribute(new Attribute(node, Object.class, label, IOState.OUTPUT, false));
        construct();
    }

    public void removeAdvancedHttpRoute(String label) { removeDynamicAttribute(label); }

    private String nextAdvancedHttpRoutePath() {
        int index = 1;
        while (true) {
            String path = index == 1 ? "/route" : "/route-" + index;
            if (!node.hasAttribute(AdvancedHttpServerNode.formatRouteLabel("GET", path))) return path;
            index++;
        }
    }

    private void addRouteEditor(Attribute routeAttribute) {
        AdvancedHttpServerNode.Route route = AdvancedHttpServerNode.parseRouteLabel(routeAttribute.label);
        if (route == null) return;
        Field output = super.addOutput(routeAttribute.label);
        output.valueSupplier = routeAttribute::getValue;
        register(routeAttribute, output);
        Control method = Control.select(String.join("\n", AdvancedHttpServerNode.SUPPORTED_METHODS), route.method);
        method.changeAction = control -> replaceRoute(routeAttribute, String.valueOf(control.getValue()), route.path);
        super.addControl("Method", method);
        Control path = Control.text(route.path);
        path.multiline = path.wordwrap = false;
        path.changeAction = control -> replaceRoute(routeAttribute, route.method, control.getText());
        super.addControl("Path", path);
        addAction("", "Remove route", () -> removeAdvancedHttpRoute(routeAttribute.label));
    }

    private void replaceRoute(Attribute old, String method, String path) {
        String label = AdvancedHttpServerNode.formatRouteLabel(method, path);
        if (old.label.equals(label)) return;
        Attribute replacement = node.getAttribute(label);
        if (replacement == null) {
            replacement = new Attribute(node, Object.class, label, IOState.OUTPUT, false);
            node.addAttribute(replacement);
        }
        for (Attribute input : new ArrayList<Attribute>(node.getGraph().getAllConnected(old))) input.connect(replacement);
        node.getAttributes().remove(old);
        construct();
    }

    private void openHttpServer() {
        try {
            int port = 8080;
            Attribute portAttribute = node.getAttribute("port");
            if (portAttribute != null && portAttribute.getValue() instanceof Number)
                port = ((Number) portAttribute.getValue()).intValue();
            String basePath = "/";
            Attribute path = node.getAttribute("basePath");
            if (path != null && path.getValue() != null && !String.valueOf(path.getValue()).isEmpty())
                basePath = String.valueOf(path.getValue());
            if (!basePath.startsWith("/")) basePath = "/" + basePath;
            String scheme = "http";
            Attribute key = node.getAttribute("keystorePath"), password = node.getAttribute("keystorePassword");
            if (key != null && password != null && key.getValue() != null && password.getValue() != null
                    && !String.valueOf(key.getValue()).isEmpty() && !String.valueOf(password.getValue()).isEmpty())
                scheme = "https";
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(new URI(scheme + "://localhost:" + port + basePath));
        } catch (Exception exception) { exception.printStackTrace(); }
    }

    private void chooseFileForStaticData(StaticDataNode data) {
        String oldPath = data.properties.optString("filePath", "");
        NeuFileChooser.media(graphicsPanel, "Choose File for Static Data",
                oldPath.isEmpty() ? null : new File(oldPath).getParentFile(), selected -> loadStaticData(data, selected));
    }

    private void loadStaticData(StaticDataNode data, File selected) {
        try {
            String lower = selected.getName().toLowerCase();
            String type = lower.matches(".*\\.(jpg|jpeg|png|gif|bmp)$") ? "image"
                    : lower.matches(".*\\.(mp4|avi|mov|mkv)$") ? "video"
                    : Audio.isAudioFile(lower) ? "audio"
                    : lower.endsWith(".json") ? "json" : "text";
            data.properties.put("filePath", selected.getAbsolutePath());
            data.properties.put("dataType", type);
            // Video and audio stay on disk and load from their path.
            data.properties.put("rawData", "video".equals(type) || "audio".equals(type) ? ""
                    : Base64.getEncoder().encodeToString(Files.readAllBytes(selected.toPath())));
            construct();
        } catch (Exception exception) { exception.printStackTrace(); }
    }

    public void reloadStaticData(StaticDataNode data) {
        String path = data.properties.optString("filePath", "");
        if (path.isEmpty()) return;
        File file = new File(path);
        if (!file.isFile()) return;
        try {
            String type = data.properties.optString("dataType", "text");
            // Audio dropped in small enough to embed stays embedded; chosen files are read from their path.
            boolean fromPath = "video".equals(type)
                    || ("audio".equals(type) && data.properties.optString("rawData", "").isEmpty());
            data.properties.put("rawData", fromPath ? ""
                    : Base64.getEncoder().encodeToString(Files.readAllBytes(file.toPath())));
            construct();
        } catch (Exception exception) { exception.printStackTrace(); }
    }

    private void openFile(String path) {
        try { if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(new File(path)); }
        catch (Exception exception) { exception.printStackTrace(); }
    }

    private void revealFile(File file) {
        FileBrowser.reveal(file);
    }

    private void saveMissingModuleOrigin(ModuleNode module, String missingOrigin) {
        try {
            File file = writeModuleToProjects(module, missingOrigin);
            module.properties.put("origin", file.getAbsolutePath());
            construct();
            if (Neu.neu != null) Neu.neu.alert("Module saved: " + file.getAbsolutePath());
        } catch (Exception exception) {
            exception.printStackTrace();
            if (Neu.neu != null) Neu.neu.alert("Could not save module:\n" + exception.getMessage());
        }
    }

    static File writeModuleToProjects(ModuleNode module, String missingOrigin) throws Exception {
        Path projects = NeuFiles.projects().toPath();
        Files.createDirectories(projects);
        String requested = fileNameFromOrigin(missingOrigin);
        if (requested.isEmpty()) requested = module.properties.optString("title", "").trim();
        if (requested.isEmpty()) requested = "module-" + module.getID();
        requested = sanitizeModuleFileName(requested);
        String stem = requested.substring(0, requested.length() - 4);
        String contents = module.getModuleDefinitionString(4);
        for (int suffix = 1;; suffix++) {
            Path candidate = projects.resolve(suffix == 1 ? requested : stem + "-" + suffix + ".neu");
            try {
                Files.writeString(candidate, contents, StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE);
                return candidate.toFile();
            } catch (FileAlreadyExistsException ignored) { }
        }
    }

    static String fileNameFromOrigin(String origin) {
        if (origin == null || origin.trim().isEmpty()) return "";
        String normalized = origin.trim().replace('\\', '/');
        return normalized.substring(normalized.lastIndexOf('/') + 1);
    }

    static String sanitizeModuleFileName(String fileName) {
        String result = fileName.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        if (result.isEmpty()) result = "module";
        return result.toLowerCase().endsWith(".neu") ? result : result + ".neu";
    }

    private static boolean isComfyModelOptions(String options) {
        return options != null && MODEL_OPTIONS_PATTERN.matcher(options.trim()).matches();
    }

    private static boolean isOllamaModelOptions(String options) {
        return options != null && OLLAMA_MODEL_OPTIONS_PATTERN.matcher(options.trim()).matches();
    }

    private static boolean isLocalModelOptions(String options) {
        return options != null && LocalModelManager.MODEL_OPTION_SOURCE.equalsIgnoreCase(options.trim());
    }

    private static boolean isDynamicSelectOptions(String options) {
        return options != null && (isComfyModelOptions(options) || isOllamaModelOptions(options)
                || isLocalModelOptions(options) || options.trim().startsWith("${"));
    }

    private static String resolveDynamicSelectOptions(String options, String attributeName) {
        String modelPath = getComfyModelPath(options, attributeName);
        if (modelPath != null) return fetchComfyModelOptions(modelPath);
        if (isOllamaModelOptions(options)) return fetchOllamaModelOptions();
        if (isLocalModelOptions(options)) return LocalModelManager.get().modelOptions();
        if (options != null && options.trim().startsWith("${"))
            return join(getOptionsFromPath(options).toArray(new String[0]), "\n");
        return options;
    }

    private static String fetchOllamaModelOptions() {
        String base = OllamaUtility.HOST_URL == null || OllamaUtility.HOST_URL.isBlank()
                ? "http://localhost:11434" : OllamaUtility.HOST_URL;
        return cachedRemoteOptions(base.replaceAll("/+$", "") + "/api/tags", NeuNode::parseOllamaModels);
    }

    private static String parseOllamaModels(String body) {
        try {
            JSONArray models = new JSONObject(body).optJSONArray("models");
            ArrayList<String> result = new ArrayList<String>();
            if (models != null) for (int i = 0; i < models.length(); i++) {
                JSONObject model = models.optJSONObject(i);
                if (model == null) continue;
                String name = model.optString("name", model.optString("model", "")).trim();
                if (!name.isEmpty() && !result.contains(name)) result.add(name);
            }
            result.sort(String.CASE_INSENSITIVE_ORDER);
            return join(result.toArray(new String[0]), "\n");
        } catch (Exception exception) { return ""; }
    }

    private static List<String> getOptionsFromPath(String source) {
        ArrayList<String> result = new ArrayList<String>();
        File directory = new File(Env.replaceEnvVars(source));
        File[] files = directory.isDirectory() ? directory.listFiles(File::isFile) : null;
        if (files != null) for (File file : files) result.add(file.getName());
        result.sort(String::compareTo);
        return result;
    }

    private static String getComfyModelPath(String options, String attributeName) {
        if (options == null) return null;
        Matcher matcher = MODEL_OPTIONS_PATTERN.matcher(options.trim());
        if (!matcher.matches()) return null;
        String token = matcher.group(1).trim().replace('\\', '/');
        if ("model-folder".equals(token) && attributeName != null && !attributeName.trim().isEmpty())
            return attributeName.trim().replace('\\', '/');
        return token.startsWith("model-") ? token.substring("model-".length()) : token;
    }

    private static String fetchComfyModelOptions(String path) {
        if (path == null || path.isEmpty()) return "";
        String base = LoomComfyUI.COMFY_URL == null || LoomComfyUI.COMFY_URL.isEmpty()
                ? "http://localhost:8188" : LoomComfyUI.COMFY_URL;
        String url = base.replaceAll("/+$", "") + "/models/" + encodeModelPath(parseModelPath(path).folder);
        String body = cachedRemoteOptions(url, Function.identity());
        if (body.isEmpty()) return "";
        try {
            JSONArray files = extractModelFiles(body, path);
            ArrayList<String> result = new ArrayList<String>();
            for (int i = 0; i < files.length(); i++) if (!files.optString(i, "").isEmpty()) result.add(files.getString(i));
            return join(result.toArray(new String[0]), "\n");
        } catch (Exception exception) { return ""; }
    }

    /**
     * Returns the last response for {@code url} (parsed) without blocking, scheduling a
     * background refresh when stale. Every Select sharing a source shares one request, so
     * loading a graph with hundreds of model pickers no longer does hundreds of blocking GETs.
     */
    private static String cachedRemoteOptions(String url, Function<String, String> parser) {
        RemoteOptions entry = REMOTE_OPTIONS.computeIfAbsent(url, ignored -> new RemoteOptions());
        if (System.currentTimeMillis() - entry.fetchedAt > REMOTE_OPTIONS_TTL_MS
                && entry.inFlight.compareAndSet(false, true)) {
            try {
                REMOTE_OPTIONS_EXECUTOR.execute(() -> {
                    try {
                        HttpRequest request = HttpRequest.newBuilder().uri(URI.create(url))
                                .timeout(Duration.ofSeconds(8)).GET().build();
                        HttpResponse<String> response = HTTP_CLIENT.send(request,
                                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                        entry.body = response.statusCode() == 200 ? response.body() : "";
                    } catch (Exception exception) {
                        entry.body = "";
                    } finally {
                        entry.fetchedAt = System.currentTimeMillis();
                        entry.inFlight.set(false);
                    }
                });
            } catch (RuntimeException rejected) {
                entry.inFlight.set(false);
            }
        }
        String body = entry.body;
        return body == null || body.isEmpty() ? "" : parser.apply(body);
    }

    private static final class RemoteOptions {
        final AtomicBoolean inFlight = new AtomicBoolean();
        volatile long fetchedAt;
        volatile String body;
    }

    private static String encodeModelPath(String path) {
        StringBuilder result = new StringBuilder();
        for (String part : path.replace('\\', '/').split("/")) if (!part.isEmpty()) {
            if (result.length() > 0) result.append('/');
            result.append(URLEncoder.encode(part, StandardCharsets.UTF_8));
        }
        return result.toString();
    }

    private static JSONArray extractModelFiles(String body, String modelPath) {
        ModelPathRequest request = parseModelPath(modelPath);
        String trimmed = body == null ? "" : body.trim();
        JSONArray files;
        if (trimmed.startsWith("[")) files = new JSONArray(trimmed);
        else {
            JSONObject object = new JSONObject(trimmed);
            files = object.optJSONArray(request.folder);
            if (files == null && object.length() == 1) files = object.optJSONArray(object.keys().next());
        }
        return filterModelsBySubPath(files, request.subPath);
    }

    private static ModelPathRequest parseModelPath(String raw) {
        String normalized = raw.trim().replace('\\', '/');
        int slash = normalized.indexOf('/');
        String folder = slash < 0 ? normalized : normalized.substring(0, slash);
        String subPath = slash < 0 ? null : normalized.substring(slash + 1);
        return new ModelPathRequest(canonicalModelFolder(folder), subPath == null || subPath.isEmpty() ? null : subPath);
    }

    private static String canonicalModelFolder(String folder) {
        if ("checkpoint".equals(folder) || "ckpt".equals(folder)) return "checkpoints";
        if ("lora".equals(folder)) return "loras";
        if ("control_net".equals(folder) || "controlnets".equals(folder)) return "controlnet";
        return folder;
    }

    private static JSONArray filterModelsBySubPath(JSONArray files, String subPath) {
        if (files == null) return new JSONArray();
        if (subPath == null || subPath.trim().isEmpty()) return files;
        String prefix = subPath.trim().replace('\\', '/');
        JSONArray result = new JSONArray();
        for (int i = 0; i < files.length(); i++) {
            String path = files.optString(i, "").replace('\\', '/');
            if (path.equals(prefix) || path.startsWith(prefix + "/")) result.put(path);
        }
        return result;
    }

    private static final class ModelPathRequest {
        final String folder;
        final String subPath;
        ModelPathRequest(String folder, String subPath) { this.folder = folder; this.subPath = subPath; }
    }

    public static String join(String[] strings, String delimiter) {
        return strings == null ? "" : String.join(delimiter, strings);
    }

}
