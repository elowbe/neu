package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.OmniType;
import com.jinteractive.gui.nodes.Node.Field;
import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.LoomSettings;
import com.loom.graph.Graph;
import com.loom.graph.nodes.UnloadLocalModelNode;
import com.loom.localmodels.LocalModelManager;
import com.sun.net.httpserver.HttpServer;

/** Regression checks for the Select fed by every local model. */
public final class LocalModelSelectTest {

    @Test
    void regression() throws Exception {
        System.setProperty("app.dir", Files.createTempDirectory("local-model-select-").toString());
        AppDirs.init("Neu");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serve(server, "/api/tags", new JSONObject().put("models", new JSONArray()
                .put(new JSONObject().put("name", "zeta:latest").put("model", "zeta:latest").put("size", 1000))
                .put(new JSONObject().put("name", "alpha:7b").put("model", "alpha:7b").put("size", 1000))
                .put(new JSONObject().put("name", "stub:cloud").put("model", "stub:cloud").put("size", 300)
                        .put("remote_host", "https://ollama.com"))));
        serve(server, "/api/ps", new JSONObject().put("models", new JSONArray()));
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        LoomSettings.updateAndApply(settings -> settings.put("llm_server_url", url)
                .put(LocalModelManager.SETTING_LMSTUDIO_URL, "http://127.0.0.1:1")
                .put(LocalModelManager.SETTING_LLAMACPP_URL, "http://127.0.0.1:1"));

        // Models downloaded on this computer are listed too, so only these can be relied on.
        List<String> expected = List.of("ollama:alpha:7b", "ollama:zeta:latest");
        NeuNode display = null;
        try {
            UnloadLocalModelNode unload = new UnloadLocalModelNode(new Graph());
            display = new NeuNode(createPanel(), new NodeGraph(), new Vector2D(), unload);
            Field model = display.getInput("model");
            check(model != null && model.control.type == OmniType.SELECT, "The model input must be a Select");
            long deadline = System.currentTimeMillis() + 5000;
            while (!Arrays.asList(model.control.options).containsAll(expected)
                    && System.currentTimeMillis() < deadline) {
                model.control.tickAction.accept(Float.valueOf(2.1f));
                Thread.sleep(50);
            }
            check(Arrays.asList(model.control.options).containsAll(expected),
                    "@{local-models} must list every local model: " + Arrays.toString(model.control.options));
            check(!Arrays.asList(model.control.options).contains("ollama:stub:cloud"), "Cloud models are not local");
        } finally {
            if (display != null) display.destroy();
            server.stop(0);
        }
        System.out.println("Local model Select tests passed");

    }

    private static void serve(HttpServer server, String path, JSONObject body) {
        server.createContext(path, exchange -> {
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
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
