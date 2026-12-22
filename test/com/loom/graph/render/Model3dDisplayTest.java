package com.loom.graph.render;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.loom.GLContextManager;
import com.loom.graph.Graph;
import com.loom.graph.nodes.Ui3dModelNode;
import com.loom.graph.render.Model3d.Vec;
import com.loom.graph.render.Model3dRenderer.Settings;

class Model3dDisplayTest {
    private static final String QUAD = """
            v -1 -1 0
            v 1 -1 0
            v 1 1 0
            v -1 1 0
            f 1 2 3 4
            """;

    private static Settings settings(double yaw, boolean textures) {
        return new Settings(240, 240, -Model3dCamera.ELEVATION, yaw, 0, 1,
                false, textures, false, false, true, .25, 1, new Vec(-3,5,4), 0xff20242b);
    }

    private static GraphicsPanel panel() {
        return new GraphicsPanel(60) {
            @Override public void init() {}
            @Override public void drawGui(Graphics2D g) {}
            @Override public void draw(Graphics2D g) {}
            @Override public void update(float delta) {}
            @Override public void onMouseDrag(ButtonType button) {}
        };
    }

    private static void mouse(GraphicsPanel panel, int type, int x, int y, int clicks) {
        int button = type == MouseEvent.MOUSE_DRAGGED ? MouseEvent.NOBUTTON : MouseEvent.BUTTON1;
        int mask = type == MouseEvent.MOUSE_RELEASED ? 0 : MouseEvent.BUTTON1_DOWN_MASK;
        panel.dispatchEvent(new MouseEvent(panel, type, 1L, mask, x, y, x, y, clicks, false, button));
    }

    @Test
    void orbitCapturesDragAndReservesPreciseZoom() {
        GraphicsPanel panel = panel();
        var camera = panel.getCamera();
        camera.zoom = 2;
        camera.canPan = true;
        camera.panButton = ButtonType.LEFT;
        int listeners = panel.getMouseListeners().length;
        Model3dDisplay display = new Model3dDisplay(panel, null, settings(.3, true));
        try {
            display.setCamera(camera);
            Display.setHovered(display);
            assertFalse(display.isReady());
            mouse(panel, MouseEvent.MOUSE_PRESSED, 120, 100, 1);
            assertFalse(camera.pan || camera.edgePan);
            mouse(panel, MouseEvent.MOUSE_DRAGGED, 360, 100, 0);
            assertEquals(.3 + Math.PI/2, display.getRotation()[1], 1e-6);
            Display.setHovered(null);
            mouse(panel, MouseEvent.MOUSE_DRAGGED, 360, 900, 0);
            assertEquals(Model3dCamera.LIMIT, display.getRotation()[0]+Model3dCamera.ELEVATION, 1e-6);
            mouse(panel, MouseEvent.MOUSE_RELEASED, 360, 900, 1);
            double[] stopped = display.getRotation();
            mouse(panel, MouseEvent.MOUSE_DRAGGED, 10, 50, 0);
            assertArrayEquals(stopped, display.getRotation());

            Display.setHovered(display);
            float zoom = camera.zoomTarget;
            panel.dispatchEvent(new MouseWheelEvent(panel, MouseEvent.MOUSE_WHEEL, 1, 0, 120, 100,
                    120, 100, 0, false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 0, -.25));
            assertEquals(Math.exp(.025), display.getZoom(), 1e-6);
            assertEquals(zoom, camera.zoomTarget);
            panel.onMagnify(.3);
            assertEquals(Math.exp(.325), display.getZoom(), 1e-6);
            mouse(panel, MouseEvent.MOUSE_PRESSED, 120, 100, 2);
            assertEquals(1, display.getZoom());
            assertArrayEquals(new double[]{-Model3dCamera.ELEVATION,.3,0}, display.getRotation());

            display.setEnabled(false);
            mouse(panel, MouseEvent.MOUSE_DRAGGED, 200, 200, 0);
            assertEquals(.3, display.getRotation()[1]);
        } finally {
            display.destroy();
            Display.setHovered(null);
        }
        assertEquals(listeners, panel.getMouseListeners().length);
    }

    @Test
    void orbitBasisStaysUprightAcrossQuarterTurns() {
        assertEquals(2*Math.PI + .02, Model3dCamera.dragPitch(2*Math.PI, .02), 1e-8);
        for (int i=0; i<8; i++) {
            Model3dCamera camera = Model3dCamera.from(settings(i*Math.PI/4, true));
            assertEquals(0, camera.right().y(), 1e-8);
            assertEquals(1, camera.up().y(), 1e-8);
            assertEquals(1, camera.right().cross(camera.up()).dot(camera.view()), 1e-8);
        }
    }

    private static Model3d texturedQuad(Path directory) throws Exception {
        BufferedImage image = new BufferedImage(16,16,BufferedImage.TYPE_INT_RGB);
        for (int y=0; y<16; y++) for (int x=0; x<16; x++)
            image.setRGB(x,y,y<8 ? (x<8 ? 0xff0000 : 0x00ff00) : (x<8 ? 0x0000ff : 0xffff00));
        ImageIO.write(image, "png", directory.resolve("four colors.png").toFile());
        Files.writeString(directory.resolve("paint library.mtl"), """
                newmtl sample paint
                d 1
                map_Kd -clamp on -s 1 1 1 -o 0 0 0 "four colors.png"
                """);
        return Model3dLoader.load(("mtllib paint library.mtl\nusemtl sample paint\n"+QUAD).getBytes(), "obj", directory);
    }

    private static void assertQuadrants(BufferedImage frame) {
        assertEquals(0xffff0000, frame.getRGB(80,80));
        assertEquals(0xff00ff00, frame.getRGB(160,80));
        assertEquals(0xff0000ff, frame.getRGB(80,160));
        assertEquals(0xffffff00, frame.getRGB(160,160));
    }

    @Test
    void generatedUvsCoverVerticalFacesAndOverridesAreLocal(@TempDir Path directory) throws Exception {
        Model3d model = texturedQuad(directory);
        assertQuadrants(new Model3dRenderer(settings(0,true)).render(model));
        assertEquals("OPAQUE", model.materials.getFirst().alphaMode);
        assertEquals(33071, model.materials.getFirst().wrapS);
        Model3d other = model.copyMaterials();
        other.materials.getFirst().texture = null;
        assertEquals(1, model.textureCount());
        assertEquals(0, other.textureCount());
        assertSame(other.materials.getFirst(), other.triangles.getFirst().material());
    }

    @Test
    void objVertexColorsSurviveMissingUvs() throws Exception {
        String scan = "v -1 -1 0 0 1 0\nv 1 -1 0 0 1 0\nv 0 1 0 0 1 0\nf 1 2 3";
        Model3d model = Model3dLoader.load(scan.getBytes(), "obj", null);
        assertEquals(0xff00ff00, new Model3dRenderer(settings(0,true)).render(model).getRGB(120,120));
    }

    @Test
    @Tag("external")
    void nodeRendersRelativeTextureOverrideWithoutChangingInput(@TempDir Path directory) throws Exception {
        texturedQuad(directory);
        Model3d input = Model3dLoader.load(QUAD.getBytes(), "obj", null);
        Graph graph = new Graph();
        Ui3dModelNode node = new Ui3dModelNode(graph);
        var camera = panel().getCamera();
        node.setAttributeValue("camera", camera);
        node.setAttributeValue("model", input);
        node.setAttributeValue("resource-directory", directory.toString());
        node.setAttributeValue("texture-file-path", "four colors.png");
        node.setAttributeValue("width", 240);
        node.setAttributeValue("height", 240);
        node.setAttributeValue("rotation-x", -Model3dCamera.ELEVATION);
        node.setAttributeValue("enable-lighting", false);
        node.setAttributeValue("show-ground", false);
        graph.isRunning = true;
        Thread run = Thread.ofPlatform().daemon().start(node::execute);
        try {
            long deadline = System.nanoTime() + 10_000_000_000L;
            while (!Boolean.TRUE.equals(node.getAttribute("loaded").getValue())) {
                String error = node.getAttributeValueAs("error", String.class);
                assertTrue(error.isEmpty(), error);
                assertTrue(System.nanoTime() < deadline && run.isAlive(), "Timed out awaiting first frame");
                Thread.sleep(10);
            }
            Model3dDisplay display = (Model3dDisplay)node.getUIOutput();
            assertSame(camera, display.getCamera());
            assertEquals(0, input.textureCount());
            assertEquals(1, node.getAttribute("texture-count").getValue());
            BufferedImage canvas = new BufferedImage(240,240,BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = canvas.createGraphics();
            try { display.draw(g); } finally { g.dispose(); }
            assertQuadrants(canvas);
            display.setValue(null);
            assertFalse(display.isReady());
            while (Boolean.TRUE.equals(node.getAttribute("loaded").getValue())) {
                assertTrue(System.nanoTime() < deadline, "The cleared display is still reported as loaded");
                Thread.sleep(10);
            }
        } finally {
            graph.isRunning = false;
            run.join(2000);
            assertFalse(run.isAlive());
        }
    }

    @Test
    @Tag("external")
    void gpuUsesTextureCoordinatesAndUpdatesCamera(@TempDir Path directory) throws Exception {
        try (Model3dGpuRenderer renderer = new Model3dGpuRenderer(texturedQuad(directory))) {
            assertQuadrants(renderer.render(settings(0,true)));
            assertEquals(0xff20242b, renderer.render(settings(0,true),.75,0).getRGB(80,80));
            assertEquals(0xffffffff, renderer.render(settings(0,false)).getRGB(80,80));
            assertEquals(0xff20242b, renderer.render(settings(Math.PI,true)).getRGB(80,80));
            Settings lit = new Settings(300,200,.2,.2,0,1,true,true,true,true,true,.25,1,new Vec(-3,5,4),0xff20242b);
            BufferedImage a = renderer.render(lit), b = renderer.render(lit);
            assertNotEquals(0xff20242b, a.getRGB(150,100));
            assertEquals(a.getRGB(150,100), b.getRGB(150,100));
            assertEquals(0, org.lwjgl.opengl.GL11.glGetError());
        } finally {
            GLContextManager.cleanupThread();
        }
    }
}
