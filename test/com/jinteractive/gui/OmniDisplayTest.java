package com.jinteractive.gui;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.awt.Color;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;

import javax.imageio.ImageIO;

import org.json.JSONObject;

import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

/** Headless regression tests. */
public final class OmniDisplayTest {

    @Test
    void regression() {
        main(new String[] {});
    }

    public static void main(String[] args) {
        System.setProperty("java.awt.headless", "true");
        GraphicsPanel panel = createPanel();
        int displayCount = panel.getDisplays().size();
        int listenerCount = panel.getKeyListeners().length;

        OmniDisplay display = new OmniDisplay(panel, panel.getCamera(), OmniType.TEXT, "Value", 24, 4);
        check(panel.getDisplays().size() == displayCount + 1,
                "OmniDisplay must register exactly one display");
        check(panel.getKeyListeners().length == listenerCount + 1,
                "OmniDisplay must register exactly one keyboard listener");
        check(display.getClass().getSuperclass() == Display.class,
                "OmniDisplay must not inherit a container display");

        testTextEditing(panel, display);
        testTypedValues(display);
        testSelectCompatibilityFacade(display);
        testImage(display);
        testVisibility(panel, display);
        testRendering(display, args.length == 0 ? null : args[0]);

        display.destroy();
        check(panel.getKeyListeners().length == listenerCount,
                "destroy must unregister the keyboard listener");
        System.out.println("OmniDisplay tests passed");
    }

    private static void testTextEditing(GraphicsPanel panel, OmniDisplay display) {
        display.setType(OmniType.TEXT);
        display.setValue("hello");
        Display.setFocused(display);
        type(panel, display, '!');
        check("hello!".equals(display.getValue()), "typing must insert at the caret");

        press(panel, display, KeyEvent.VK_Z, 'z', InputEvent.CTRL_DOWN_MASK);
        check("hello".equals(display.getValue()), "undo must restore the prior edit");
        press(panel, display, KeyEvent.VK_Y, 'y', InputEvent.CTRL_DOWN_MASK);
        check("hello!".equals(display.getValue()), "redo must restore the edit");

        press(panel, display, KeyEvent.VK_A, 'a', InputEvent.CTRL_DOWN_MASK);
        type(panel, display, 'x');
        check("x".equals(display.getValue()), "typing must replace a selection");

        display.setValue("first");
        press(panel, display, KeyEvent.VK_ENTER, '\n', 0);
        type(panel, display, 's');
        check("first\ns".equals(display.getValue()), "multiline input must accept newlines");
    }

    private static void testTypedValues(OmniDisplay display) {
        display.setType(OmniType.ANY);
        display.setValue("true");
        check(display.type == OmniType.BOOLEAN && Boolean.TRUE.equals(display.getValue()),
                "ANY mode must preserve boolean string inference");
        display.setType(OmniType.ANY);
        display.setValue("42");
        check(display.type == OmniType.NUMBER && display.getValue() instanceof Integer,
                "ANY mode must preserve integer string inference");

        display.setType(Integer.class);
        display.setValue(12.7);
        check(display.getValue() instanceof Integer && ((Integer) display.getValue()) == 13,
                "integral types must return Integer values");
        display.setClamp(0, 10);
        display.setValue(99);
        check(((Integer) display.getValue()) == 10, "clamped values must stay in range");

        display.setType(OmniType.BOOLEAN);
        display.setValue("false");
        Display.setHovered(null);
        display.onMouseDown(new Vector2D(20, 40), ButtonType.LEFT);
        check(Boolean.FALSE.equals(display.getValue()), "clicks outside the hovered control must be ignored");
        Display.setHovered(display);
        display.onMouseDown(new Vector2D(20, 40), ButtonType.LEFT);
        check(Boolean.TRUE.equals(display.getValue()), "the toggle must react to a hovered click");
        Display.setHovered(null);

        display.setType(OmniType.SECRET);
        display.setValue("hunter2");
        check("hunter2".equals(display.getValue()), "secret mode must preserve its value");
        display.setSecretVisible(true);
        check(display.isSecretVisible(), "secret reveal state must be controllable");

        display.setType(OmniType.JSON);
        display.setValue("{\"ok\":true}");
        check(display.getValue() instanceof JSONObject
                && ((JSONObject) display.getValue()).getBoolean("ok"), "valid JSON must parse");
        display.setValue("not json");
        check(display.getValue() == null, "invalid JSON must retain the documented null result");

        check(OmniDisplay.getTypeFromString("plain text") == String.class,
                "ordinary strings must not be misclassified as booleans");
        check(OmniDisplay.getTypeFromString("false") == Boolean.class,
                "boolean strings must be detected");
    }

    @SuppressWarnings("deprecation")
    private static void testSelectCompatibilityFacade(OmniDisplay display) {
        display.setType(OmniType.SELECT);
        display.setOptions(new String[] { "alpha", "beta", "gamma" });
        check("alpha".equals(display.getValue()), "first option must be selected initially");
        display.setValue("gamma");
        check(display.getSelectedIndex() == 2, "selected index must follow the selected value");
        display.setValue(1);
        check("beta".equals(display.getValue()), "numeric select values must continue to select by index");

        display.optionsTextInput.setText("red\ngreen\nblue");
        check(display.options.length == 3 && "red".equals(display.options[0]),
                "legacy option editor access must update the single display state");
        display.optionsDisplay.setValue("blue");
        check("blue".equals(display.getValue()),
                "legacy option list access must update the single display state");
    }

    private static void testImage(OmniDisplay display) {
        BufferedImage source = new BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB);
        source.setRGB(1, 1, 0xff55aa22);
        display.setType(OmniType.IMAGE);
        display.setValue(source);
        Object encoded = display.getValue();
        check(encoded instanceof String && !((String) encoded).isEmpty(),
                "image mode must retain the base64 value API");
        check(OmniDisplay.getTypeFromString((String) encoded) == BufferedImage.class,
                "encoded images must be detected");
    }

    private static void testVisibility(GraphicsPanel panel, OmniDisplay display) {
        display.setType(OmniType.TEXT);
        display.setValue("visible value");
        display.visible = true;
        display.hidden = false;
        check(paintHasInk(display), "a visible OmniDisplay must paint");

        display.hidden = true;
        check(!paintHasInk(display), "hidden=true must suppress painting");
        check(display.visible, "hidden=true must not permanently mutate visible");
        display.hidden = false;
        check(paintHasInk(display), "clearing hidden must make the display paint again");

        display.visible = false;
        check(!paintHasInk(display), "visible=false must suppress painting independently");
        check(!display.hidden, "visible=false must not implicitly mutate hidden");
        display.visible = true;

        Display parent = new Display(panel, panel.getCamera(), new Box(0, 0, 10, 10)) {
            private static final long serialVersionUID = 1L;

            @Override public void draw(Graphics2D graphics) { }
            @Override public void think(Float delta) { }
            @Override public void onFocus() { }
            @Override public void onMouseDown(com.jinteractive.math.Vector2D mouse, ButtonType button) { }
            @Override public void onMouseUp(com.jinteractive.math.Vector2D mouse, ButtonType button) { }
            @Override public void onScroll(com.jinteractive.math.Vector2D mouse, int amount) { }
        };
        display.tether(parent);
        parent.hidden = true;
        check(!paintHasInk(display), "a hidden tether parent must suppress child painting");
        check(display.visible && !display.hidden, "parent visibility must not overwrite child flags");
        parent.hidden = false;
        check(paintHasInk(display), "restoring a tether parent must restore child painting");
        display.setTether(null);
        parent.destroy();

        Display.setFocused(display);
        String before = display.getText();
        display.hidden = true;
        display.think(1f / 60f);
        check(Display.getFocused() == null, "a hidden display must release keyboard focus");
        type(panel, display, 'x');
        check(before.equals(display.getText()), "a hidden display must reject keyboard input");
        display.hidden = false;
    }

    private static boolean paintHasInk(OmniDisplay display) {
        BufferedImage surface = new BufferedImage(400, 240, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = surface.createGraphics();
        try {
            display.paint(graphics);
        } finally {
            graphics.dispose();
        }
        for (int y = 0; y < surface.getHeight(); y++) {
            for (int x = 0; x < surface.getWidth(); x++) {
                if ((surface.getRGB(x, y) >>> 24) != 0) return true;
            }
        }
        return false;
    }

    private static void testRendering(OmniDisplay display, String screenshotPath) {
        BufferedImage surface = new BufferedImage(1000, 900, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = surface.createGraphics();
        try {
            graphics.setColor(Color.BLACK);
            graphics.fillRect(0, 0, surface.getWidth(), surface.getHeight());
            int x = 24;
            int y = 24;
            for (OmniType type : OmniType.values()) {
                display.setType(type);
                configurePreviewValue(display, type);
                graphics.translate(x, y);
                display.draw(graphics);
                graphics.translate(-x, -y);
                check(display.bounds.size.x > 0 && display.bounds.size.y > 0,
                        type + " mode must maintain usable bounds");
                x += 320;
                if (x > 700) {
                    x = 24;
                    y += 285;
                }
            }
            if (screenshotPath != null) ImageIO.write(surface, "png", new File(screenshotPath));
        } catch (Exception exception) {
            throw new AssertionError("rendering preview failed", exception);
        } finally {
            graphics.dispose();
        }
    }

    private static void configurePreviewValue(OmniDisplay display, OmniType type) {
        display.setClamp(0, 0);
        switch (type) {
        case TEXT:
            display.setValue("A fully featured text field\nwith multiline editing.");
            break;
        case JSON:
            display.setValue("{\"status\":\"ready\",\"count\":3}");
            break;
        case SECRET:
            display.setValue("correct horse battery staple");
            break;
        case NUMBER:
            display.setClamp(0, 100);
            display.setValue(68.0);
            break;
        case BOOLEAN:
            display.setValue(true);
            display.think(1f);
            break;
        case SELECT:
            display.showEditButton = true;
            display.setOptions("one\ntwo\nthree");
            display.setValue("two");
            break;
        case IMAGE:
            BufferedImage image = new BufferedImage(120, 80, BufferedImage.TYPE_INT_ARGB);
            Graphics2D imageGraphics = image.createGraphics();
            imageGraphics.setColor(new Color(51, 111, 199));
            imageGraphics.fillRect(0, 0, 120, 80);
            imageGraphics.setColor(new Color(119, 204, 140));
            imageGraphics.fillOval(30, 10, 60, 60);
            imageGraphics.dispose();
            display.setValue(image);
            break;
        case ANY:
        default:
            break;
        }
    }

    private static void type(GraphicsPanel panel, OmniDisplay display, char character) {
        KeyEvent event = new KeyEvent(panel, KeyEvent.KEY_TYPED, System.currentTimeMillis(), 0,
                KeyEvent.VK_UNDEFINED, character);
        display.keyTyped(event);
    }

    private static void press(GraphicsPanel panel, OmniDisplay display, int code, char character, int modifiers) {
        KeyEvent event = new KeyEvent(panel, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), modifiers,
                code, character);
        display.keyPressed(event);
    }

    private static GraphicsPanel createPanel() {
        return new GraphicsPanel(60) {
            private static final long serialVersionUID = 1L;

            @Override
            public void init() {
            }

            @Override
            public void drawGui(Graphics2D graphics) {
            }

            @Override
            public void draw(Graphics2D graphics) {
            }

            @Override
            public void update(float delta) {
            }

            @Override
            public void onMouseDrag(ButtonType button) {
            }
        };
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
