package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;

import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.graph.Graph;
import com.loom.graph.nodes.ModuleInputNode;
import com.neoloom.gui.NeuUI;

/** Node chrome must not move wire anchors or change editor values as the camera zooms. */
public final class NeuNodeStyleTest {
    @Test
    void regression() {
        System.setProperty("java.awt.headless", "true");
        Neu.configureNeuFonts();
        GraphicsPanel panel = new GraphicsPanel(60) {
            @Override public void init() {}
            @Override public void drawGui(Graphics2D graphics) {}
            @Override public void draw(Graphics2D graphics) {}
            @Override public void update(float delta) {}
            @Override public void onMouseDrag(ButtonType button) {}
        };
        panel.setSize(1200, 1200);
        ModuleInputNode model = new ModuleInputNode(new Graph(), "Preview", Boolean.class);
        NeuNode card = new NeuNode(panel, new NodeGraph(), new Vector2D(), model);
        card.setDescription("Toggle preview");
        var value = card.getInput("value");
        value.control.setValue(true);
        float y = value.port.bounds.position.y;
        model.complete = true;
        model.executionTime = 1234;
        card.updateTitle();
        check("1s".equals(card.getSubtitle()), "Timing must remain separate from the title");
        for (float zoom : new float[] { 0.45f, 1f, 1.5f }) {
            panel.getCamera().zoom = zoom;
            var image = new BufferedImage(1200, 1200, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            try {
                g.scale(zoom, zoom);
                card.draw(g);
                Rectangle close = new Rectangle();
                NeuUI.placeClose(close, card.bounds.getWidth(), card.infoCenterY() * 2);
                if (zoom == 1f) {
                    int cx = (int) close.getCenterX(), cy = (int) close.getCenterY();
                    int idle = image.getRGB(cx, cy) & 255;
                    check(idle > 60, "Delete X must be visible before hover");
                    card.drawFrame(g, true, true);
                    check((image.getRGB(cx, cy) & 255) > idle, "Delete X must brighten on hover");
                }
                int info = card.drawFrame(g, true, true);
                check(info > 0 && info + 9 < close.x, "Description and close targets must be separate");
                check(card.overClose((float) close.getCenterX(), card.infoCenterY()), "Close center must be clickable");
                check(!card.overClose(info, card.infoCenterY()), "Description must not close the node");
                check(value.port.bounds.position.y == y, "Zoom and timing must preserve wire anchors");
                check(Boolean.TRUE.equals(value.control.getValue()), "Drawing must preserve toggle state");
            } finally {
                g.dispose();
            }
        }
        card.destroy();
        System.out.println("Neu node style tests passed");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
