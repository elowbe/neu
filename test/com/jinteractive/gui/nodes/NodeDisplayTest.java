package com.jinteractive.gui.nodes;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.awt.Cursor;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

import javax.imageio.ImageIO;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.OmniType;
import com.jinteractive.gui.SelectionBoxDisplay;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.gui.nodes.Node.Control;
import com.jinteractive.gui.nodes.Node.Field;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/** Headless regression checks for the independent one-display node system. */
public final class NodeDisplayTest {

    @Test
    void regression() {
        main(new String[] {});
    }

    public static void main(String[] args) {
        System.setProperty("java.awt.headless", "true");
        GraphicsPanel panel = createPanel();
        NodeGraph graph = new NodeGraph();
        TestNode source = new TestNode(panel, graph, "Image Input", new Vector2D(50, 60));
        TestNode target = new TestNode(panel, graph, "Composite", new Vector2D(480, 145));

        Control path = new Control(OmniType.TEXT, 28, 1);
        path.setValue("assets/portrait.png");
        Field image = source.addInput("Path", path).setColor(new java.awt.Color(35, 145, 255));
        Field alpha = source.addOutput("alpha mask").setColor(new java.awt.Color(180, 78, 235));
        alpha.valueSupplier = () -> "mask";
        Control notes = new Control(OmniType.TEXT, 28, 1);
        notes.multiline = notes.wordwrap = true;
        notes.setValue("first line\nsecond line");
        source.addControl("Notes", notes);

        Field base = target.addInput("base image").setColor(new java.awt.Color(35, 145, 255));
        String longOption = "A complete option label that must remain fully visible outside the card";
        Control blend = Control.select("Normal\nMultiply\nScreen\n" + longOption, "Normal");
        target.addInput("Blend", blend);
        Control opacity = Control.number(85);
        opacity.isInteger = true;
        opacity.setClamp(0, 100);
        target.addInput("Opacity", opacity);
        Control invert = Control.toggle(false);
        target.addInput("Invert Mask", invert);
        int[] buttonPresses = { 0 };
        target.addControl("Action", Control.button("Render", () -> buttonPresses[0]++));
        Field result = target.addOutput("result").setColor(new java.awt.Color(255, 170, 0));
        result.valueSupplier = () -> "rendered";
        ValuableDisplay resultValue = result;
        check("rendered".equals(resultValue.getValue()),
                "a node field must expose its effective value through the compatibility interface");

        source.think(0f);
        target.think(0f);
        check(panel.getDisplays().size() == 2, "only the two nodes may be panel-managed displays");
        for (Display display : panel.getDisplays())
            check(display instanceof Node, "node controls and ports must not enter the display registry");
        check(source.fields.size() == 3 && source.ports.size() == 2,
                "fields and ports must remain plain node-owned state");
        check(graph.allPorts.size() == 7, "the graph must register only connectable node ports");

        drag(panel, graph, source, alpha.port, target, base.port);
        check(base.port.getConnected() == alpha.port, "terminal-to-terminal drag must connect across nodes");
        check("mask".equals(base.getValue()), "a connected input must read its source value");
        ValuableDisplay connectedValue = base;
        check("mask".equals(connectedValue.getValue()),
                "the compatibility interface must read a connected input's source value");
        check(target.getConnections().contains("base image"), "connections must save by stable field name");

        Field sharedBase = target.addInput("alternate base").setColor(new java.awt.Color(35, 145, 255));
        target.think(0f);
        graph.beginConnection(sharedBase.port);
        graph.finishConnection(base.port);
        check(sharedBase.port.getConnected() == alpha.port,
                "dropping an input onto a connected peer input must reuse the peer's output");
        graph.beginConnection(image.port);
        graph.finishConnection(base.port);
        check(image.port.getConnected() == alpha.port,
                "connected-input reuse must work when the hovered peer is on a different node");

        Vector2D outputHover = new Vector2D(alpha.port.getCenter().x + 4, alpha.port.getCenter().y);
        setMouse(panel, outputHover);
        Display.setHovered(null);
        source.tick(0f);
        check(source.isHovered() && source.hoverCursor != null
                        && source.hoverCursor.getType() == Cursor.HAND_CURSOR,
                "a data terminal outside the card edge must own hover and select the hand cursor");
        int[] contextInvocations = { 0 };
        alpha.port.contextAction = ignored -> contextInvocations[0]++;
        source.onMouseDown(outputHover, ButtonType.CTRL_RIGHT);
        check(contextInvocations[0] == 1,
                "modified right-click must invoke a node-owned terminal context action");
        check(source.getBorderThickness() == 3f, "node cards must use a three-pixel outer border");

        check(notes.bounds.getHeight() > 34, "hard newlines must expand a multiline text control");
        selectText(panel, source, notes, 6, 17);
        check("line\nsecond".equals(notes.selectedText()),
                "mouse dragging must select text across rendered lines");
        String beforeCommandEnter = notes.getText();
        int commandMask = Settings.isMac() ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
        source.keyPressed(new KeyEvent(panel, KeyEvent.KEY_PRESSED, 1L, commandMask,
                KeyEvent.VK_ENTER, '\n'));
        check(beforeCommandEnter.equals(notes.getText()),
                "command/control-enter must not insert a newline into node text inputs");
        StringBuilder longNotes = new StringBuilder();
        for (int i = 0; i < 40; i++) longNotes.append("Long node input line ").append(i).append('\n');
        notes.setValue(longNotes.toString());
        source.think(0f);
        int cappedTextHeight = notes.bounds.getHeight();
        source.onScroll(notes.bounds.getCenter(), -1);
        check(notes.getScrollLine() > 0,
                "long node text inputs must scroll independently with the mouse wheel");
        check(notes.bounds.getHeight() == cappedTextHeight && cappedTextHeight < 400,
                "scrollable text must keep a bounded node height");
        setMouse(panel, notes.bounds.getCenter());
        source.think(0f);
        Display.setHovered(source);
        panel.getCamera().setScrollNotZoom(false);
        float zoomBeforeTextScroll = panel.getCamera().zoomTarget;
        panel.getCamera().onScroll(-1, false, false);
        check(panel.getCamera().zoomTarget == zoomBeforeTextScroll,
                "the camera must not zoom while the wheel is over a scrollable node text area");
        panel.getCamera().setScrollNotZoom(true);

        Control numeric = Control.number(12.5d);
        numeric.selectAll();
        numeric.replaceSelection("not-a-number");
        check(Double.valueOf(12.5d).equals(numeric.getValue()) && "12.5".equals(numeric.getText()),
                "number editors must reject non-numeric keyboard and paste input");
        numeric.replaceSelection("3.25");
        check(Double.valueOf(3.25d).equals(numeric.getValue()),
                "number editors must expose a Double value");

        int closedWidth = target.bounds.getWidth(), closedHeight = target.bounds.getHeight();
        click(panel, target, blend.bounds.getCenter());
        target.think(0f);
        check(target.bounds.getWidth() == closedWidth && target.bounds.getHeight() == closedHeight,
                "opening a selector must not resize its node");
        check(blend.overlayBounds.getWidth() > blend.bounds.getWidth(),
                "selector overlays must widen independently for complete option labels");
        Object opacityBeforeOverlayClick = opacity.getValue();
        Vector2D overlappingOption = new Vector2D(blend.overlayBounds.position.x + 24,
                blend.overlayBounds.position.y + OPTION_ROW_HEIGHT * 2 + OPTION_ROW_HEIGHT / 2);
        int[] underlayPresses = { 0 };
        TestNode underlay = new TestNode(panel, graph, "Underlay", new Vector2D(0, 0));
        Control underlayButton = Control.button("Must not fire", () -> underlayPresses[0]++);
        underlay.addControl("Underlay", underlayButton);
        underlay.bounds.position = underlay.bounds.position.add(
                overlappingOption.sub(underlayButton.bounds.getCenter()));
        setMouse(panel, overlappingOption);
        underlay.think(0f);
        target.bringToFront();
        target.think(0f);
        Display.setHovered(target);
        target.onMouseDown(overlappingOption, ButtonType.LEFT);
        underlay.onMouseDown(overlappingOption, ButtonType.LEFT);
        target.onMouseUp(overlappingOption, ButtonType.LEFT);
        check("Screen".equals(blend.getValue()),
                "an open selector must own clicks above lower node controls");
        check(opacityBeforeOverlayClick.equals(opacity.getValue()),
                "controls geometrically beneath a selector overlay must not receive its click");
        check(underlayPresses[0] == 0,
                "a selector overlay must block mouse input to displays beneath its node");
        underlay.destroy();
        click(panel, target, blend.bounds.getCenter());
        target.think(0f);
        Vector2D fullWidthOption = new Vector2D(
                blend.overlayBounds.position.x + blend.overlayBounds.size.x - 8,
                blend.overlayBounds.position.y + OPTION_ROW_HEIGHT * 3 + OPTION_ROW_HEIGHT / 2);
        setMouse(panel, fullWidthOption);
        Display.setHovered(null);
        target.tick(0f);
        check(target.isHovered(), "selector overlays outside the card must retain pointer ownership");
        target.onMouseDown(fullWidthOption, ButtonType.LEFT);
        target.onMouseUp(fullWidthOption, ButtonType.LEFT);
        check(longOption.equals(blend.getValue()), "overlay options must remain selectable at their full width");

        hover(panel, source, alpha.port.getCenter());
        BufferedImage highlightedWires = renderWires(graph);
        check(countColor(highlightedWires, Color.WHITE.getRGB()) > 0,
                "hovering a connected terminal must highlight all of its connection lines white");

        graph.beginConnection(result.port);
        setMouse(panel, new Vector2D(780, 420));
        source.onMouseUp(new Vector2D(780, 420), ButtonType.MIDDLE);
        check(graph.getDraggingPort() == result.port,
                "releasing a middle-button camera pan must preserve active wiring mode");
        hover(panel, source, alpha.port.getCenter());
        source.onMouseDown(alpha.port.getCenter(), ButtonType.MIDDLE);
        check(base.port.getConnected() == alpha.port && graph.getDraggingPort() == result.port,
                "middle-button panning over a terminal must neither disconnect it nor cancel wiring");
        setMouse(panel, new Vector2D(780, 420));
        BufferedImage wirePreview = renderWires(graph);
        check(countColor(wirePreview, Color.WHITE.getRGB()) > 0,
                "an active terminal drag must draw a visible white wire to the mouse");
        graph.finishConnection(null);

        click(panel, target, invert.bounds.getCenter());
        check(Boolean.TRUE.equals(invert.getValue()), "checkbox interaction must toggle its value");
        click(panel, target, target.getField("Action").control.bounds.getCenter());
        check(buttonPresses[0] == 1, "button interaction must invoke its action exactly once");
        opacity.setValue(250);
        check(Integer.valueOf(100).equals(opacity.getValue()), "number controls must honor clamps");
        blend.setValue("Screen");
        check("Screen".equals(blend.getValue()), "select controls must preserve typed selections");

        BufferedImage visible = render(graph, source, target);
        long visibleInk = ink(visible);
        target.hidden = true;
        BufferedImage hidden = render(graph, source, target);
        check(ink(hidden) < visibleInk, "hidden nodes and their connection endpoints must not render");
        check(target.visible && target.hidden, "hidden must not overwrite the independent visible flag");
        target.hidden = false;
        target.visible = false;
        BufferedImage invisible = render(graph, source, target);
        check(ink(invisible) == ink(hidden), "invisible nodes must suppress the same complete scene as hidden nodes");
        target.visible = true;

        SelectionBoxDisplay selection = new SelectionBoxDisplay(panel, panel.getCamera(), "",
                new Box(0, 0, 1, 1), Color.WHITE);
        selection.contained.add(source);
        selection.contained.add(target);
        source.drawSelectionBox = target.drawSelectionBox = true;
        Vector2D dragStart = new Vector2D(source.bounds.position.x + source.bounds.size.x / 2,
                alpha.bounds.position.y + 14);
        setMouse(panel, dragStart);
        Display.setHovered(source);
        source.think(0f);
        target.think(0f);
        panel.getInputController().lmd = true;
        source.onMouseDown(dragStart, ButtonType.LEFT);
        check(source.isMouseHold(), "empty space in a selected node must initiate dragging");
        paintSelectionFrame(selection, source, target);
        Vector2D sourceBeforeDrag = source.bounds.position.clone();
        Vector2D targetBeforeDrag = target.bounds.position.clone();
        setMouse(panel, dragStart.add(new Vector2D(70, 45)));
        paintSelectionFrame(selection, source, target);
        Vector2D sourceDelta = source.bounds.position.sub(sourceBeforeDrag);
        Vector2D targetDelta = target.bounds.position.sub(targetBeforeDrag);
        check(sourceDelta.x == 70 && sourceDelta.y == 45,
                "the selected node under the pointer must follow an empty-space drag");
        check(targetDelta.x == sourceDelta.x && targetDelta.y == sourceDelta.y,
                "every selected node must preserve its offset during a group drag");
        source.onMouseUp(getMouseWorld(panel), ButtonType.LEFT);
        panel.getInputController().lmd = false;
        selection.deselect();
        selection.destroy();

        SelectionBoxDisplay tabSelection = new SelectionBoxDisplay(panel, panel.getCamera(), "",
                new Box(-1000, -1000, 4000, 4000), Color.WHITE);
        target.tabActive = false;
        tabSelection.select();
        check(tabSelection.contained.contains(source) && !tabSelection.contained.contains(target),
                "selection rectangles must ignore nodes whose tab is not currently active");
        tabSelection.deselect();
        tabSelection.destroy();
        target.tabActive = true;

        Vector2D fastDragStart = new Vector2D(target.bounds.position.x + 80, target.bounds.position.y + 24);
        setMouse(panel, fastDragStart);
        Display.setHovered(target);
        target.think(0f);
        panel.getInputController().lmd = true;
        target.onMouseDown(fastDragStart, ButtonType.LEFT);
        paintNode(target);
        Vector2D beforeFastDrag = target.bounds.position.clone();
        setMouse(panel, fastDragStart.add(new Vector2D(420, 260)));
        target.think(0f);
        paintNode(target);
        check(target.bounds.position.sub(beforeFastDrag).length() > 0,
                "a node drag must remain latched when the pointer outruns the title bar");
        target.onMouseUp(getMouseWorld(panel), ButtonType.LEFT);
        panel.getInputController().lmd = false;

        if (args.length > 0) write(args[0], render(graph, source, target));

        Color highlightColor = new Color(255, 0, 255);
        TestNode highlighted = new TestNode(panel, graph, "Highlighted", new Vector2D(50, 400));
        Control styled = new Control(OmniType.TEXT, 28, 2);
        styled.setValue("plain [styled]\nsecond line");
        highlighted.addInput("Prompt", styled);
        long plainInk = countColor(render(graph, highlighted), highlightColor.getRGB());
        styled.highlighter = (text, caret) -> {
            Color[] colors = new Color[text.length()];
            java.util.Arrays.fill(colors, text.indexOf('['), text.indexOf(']') + 1, highlightColor);
            return new Node.TextHighlight(colors, new int[0]);
        };
        check(plainInk == 0 && countColor(render(graph, highlighted), highlightColor.getRGB()) > 0,
                "a highlighter must colour exactly the characters it styles");
        styled.enabled = false;
        check(countColor(render(graph, highlighted), highlightColor.getRGB()) == 0,
                "disabled text controls must stay plain");
        highlighted.destroy();

        source.destroy();
        target.destroy();
        check(graph.allPorts.isEmpty(), "destroying nodes must unregister every port");
        check(panel.getDisplays().stream().allMatch(Display::isDestroyed),
                "destroying nodes must leave no live child displays behind");
        System.out.println("Independent node-display tests passed");
    }

    private static void click(GraphicsPanel panel, Node node, Vector2D worldPoint) {
        Vector2D screen = panel.getCamera().worldToScreen(worldPoint);
        panel.getInputController().setManualMouseMode(true);
        panel.getInputController().setManualMousePosition(screen.x, screen.y);
        node.think(0f);
        Display.setHovered(node);
        node.onMouseDown(worldPoint, ButtonType.LEFT);
        node.onMouseUp(worldPoint, ButtonType.LEFT);
    }

    private static void drag(GraphicsPanel panel, NodeGraph graph, Node source, Node.Port sourcePort,
            Node target, Node.Port targetPort) {
        hover(panel, source, sourcePort.getCenter());
        source.onMouseDown(sourcePort.getCenter(), ButtonType.LEFT);
        check(graph.getDraggingPort() == sourcePort, "pressing a terminal must start a wire drag");
        hover(panel, target, targetPort.getCenter());
        // Mouse-up is deliberately delivered to the source, as GraphicsPanel sends
        // release events to every display and registry order must not affect wiring.
        source.onMouseUp(targetPort.getCenter(), ButtonType.LEFT);
    }

    private static void hover(GraphicsPanel panel, Node node, Vector2D worldPoint) {
        setMouse(panel, worldPoint);
        node.think(0f);
        Display.setHovered(node);
    }

    private static Vector2D getMouseWorld(GraphicsPanel panel) {
        return panel.getCamera().getWorldMouse().clone();
    }

    private static void paintSelectionFrame(SelectionBoxDisplay selection, Node... nodes) {
        BufferedImage image = new BufferedImage(900, 650, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            selection.draw(graphics);
            for (Node node : nodes) node.paint(graphics);
        } finally {
            graphics.dispose();
        }
    }

    private static void paintNode(Node node) {
        BufferedImage image = new BufferedImage(900, 650, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try { node.paint(graphics); }
        finally { graphics.dispose(); }
    }

    private static final int OPTION_ROW_HEIGHT = 28;

    private static void selectText(GraphicsPanel panel, Node node, Control control, int from, int to) {
        java.awt.FontMetrics metrics = panel.getFontMetrics(Fonts.FONT_SMALL.deriveFont(13f));
        String value = control.getText();
        int newline = value.indexOf('\n');
        Vector2D start = textPoint(control, value, from, newline, metrics);
        Vector2D end = textPoint(control, value, to, newline, metrics);
        setMouse(panel, start);
        node.think(0f);
        Display.setHovered(node);
        node.onMouseDown(start, ButtonType.LEFT);
        setMouse(panel, end);
        node.think(0f);
        node.onMouseUp(end, ButtonType.LEFT);
    }

    private static Vector2D textPoint(Control control, String value, int index, int newline,
            java.awt.FontMetrics metrics) {
        boolean secondLine = newline >= 0 && index > newline;
        int lineStart = secondLine ? newline + 1 : 0;
        int columnEnd = Math.max(lineStart, Math.min(index, value.length()));
        float x = control.bounds.position.x + 11
                + metrics.stringWidth(value.substring(lineStart, columnEnd));
        float y = control.bounds.position.y + 6 + metrics.getHeight() * (secondLine ? 1.5f : .5f);
        return new Vector2D(x, y);
    }

    private static void setMouse(GraphicsPanel panel, Vector2D worldPoint) {
        Vector2D screen = panel.getCamera().worldToScreen(worldPoint);
        panel.getInputController().setManualMouseMode(true);
        panel.getInputController().setManualMousePosition(screen.x, screen.y);
    }

    private static BufferedImage renderWires(NodeGraph graph) {
        BufferedImage image = new BufferedImage(900, 650, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try { graph.drawConnections(graphics); }
        finally { graphics.dispose(); }
        return image;
    }

    private static long countColor(BufferedImage image, int rgb) {
        long count = 0;
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++)
            if (image.getRGB(x, y) == rgb) count++;
        return count;
    }

    private static BufferedImage render(NodeGraph graph, Node... nodes) {
        BufferedImage image = new BufferedImage(900, 650, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graph.drawConnections(graphics);
            for (Node node : nodes) if (node.isEffectivelyVisible()) {
                graphics.translate(node.bounds.position.x, node.bounds.position.y);
                node.draw(graphics);
                graphics.translate(-node.bounds.position.x, -node.bounds.position.y);
            }
        } finally { graphics.dispose(); }
        return image;
    }

    private static long ink(BufferedImage image) {
        long count = 0;
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++)
            if ((image.getRGB(x, y) >>> 24) != 0) count++;
        return count;
    }

    private static void write(String path, BufferedImage image) {
        try { ImageIO.write(image, "png", new File(path)); }
        catch (Exception exception) { throw new AssertionError("failed to write preview", exception); }
    }

    private static GraphicsPanel createPanel() {
        GraphicsPanel panel = new GraphicsPanel(60) {
            private static final long serialVersionUID = 1L;
            @Override public void init() { }
            @Override public void drawGui(Graphics2D graphics) { }
            @Override public void draw(Graphics2D graphics) { }
            @Override public void update(float delta) { }
            @Override public void onMouseDrag(ButtonType button) { }
        };
        panel.setSize(900, 650);
        return panel;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class TestNode extends Node {
        boolean tabActive = true;

        TestNode(GraphicsPanel panel, NodeGraph graph, String title, Vector2D position) {
            super(panel, panel.getCamera(), graph, title, position);
        }
        @Override public String getSaveString() { return "test"; }
        @Override public void loadFromSaveString(String saveString) { }
        @Override public boolean isEffectivelyVisible() {
            return tabActive && super.isEffectivelyVisible();
        }
    }
}
