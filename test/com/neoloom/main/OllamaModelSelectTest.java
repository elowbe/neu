package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.OmniType;
import com.jinteractive.gui.nodes.Node.Field;
import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.graph.Graph;
import com.loom.graph.nodes.OllamaChatNode;
import com.loom.ollama.OllamaUtility;
import com.sun.net.httpserver.HttpServer;

/** Regression checks for Ollama-backed Select inputs. */
public final class OllamaModelSelectTest {

    @Test
    void regression() throws Exception {
        AtomicReference<JSONArray> availableModels = new AtomicReference<>(new JSONArray()
                .put(new JSONObject().put("name", "zeta:latest"))
                .put(new JSONObject().put("name", "alpha:7b")));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/tags", exchange -> {
            byte[] body = new JSONObject().put("models", availableModels.get()).toString()
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        String previousHost = OllamaUtility.HOST_URL;
        NeuNode display = null;
        try {
            OllamaUtility.HOST_URL = "http://127.0.0.1:" + server.getAddress().getPort();
            Graph graph = new Graph();
            OllamaChatNode chat = new OllamaChatNode(graph);
            chat.properties.put("quick_model", "zeta:latest");
            display = new NeuNode(createPanel(), new NodeGraph(), new Vector2D(), chat);

            Field model = display.getInput("model");
            check(model != null && model.control.type == OmniType.SELECT,
                    "Ollama Chat's model input must render as a Select");
            check(model.control.options.length == 1 && "zeta:latest".equals(model.control.options[0]),
                    "building a Select must not block on Ollama; the saved model shows until choices load");
            awaitOptions(model, new String[] { "alpha:7b", "zeta:latest" });
            check(Arrays.equals(new String[] { "alpha:7b", "zeta:latest" }, model.control.options),
                    "@{models} must populate choices from Ollama's /api/tags response");
            check("zeta:latest".equals(model.control.getValue()),
                    "refreshing Ollama choices must preserve the selected model");

            availableModels.set(new JSONArray()
                    .put(new JSONObject().put("name", "beta:latest"))
                    .put(new JSONObject().put("model", "alpha:7b")));
            Thread.sleep(5200); // let the shared option cache go stale
            awaitOptions(model, new String[] { "alpha:7b", "beta:latest", "zeta:latest" });
            check(Arrays.equals(new String[] { "alpha:7b", "beta:latest", "zeta:latest" },
                            model.control.options)
                            && "zeta:latest".equals(model.control.getValue()),
                    "Ollama-backed Selects must refresh and retain a temporarily unavailable saved model");
        } finally {
            if (display != null) display.destroy();
            OllamaUtility.HOST_URL = previousHost;
            server.stop(0);
        }

        System.out.println("Ollama model Select tests passed");
    }

    private static void awaitOptions(Field field, String[] expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!Arrays.equals(expected, field.control.options) && System.currentTimeMillis() < deadline) {
            field.control.tickAction.accept(Float.valueOf(2.1f));
            Thread.sleep(50);
        }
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
}
