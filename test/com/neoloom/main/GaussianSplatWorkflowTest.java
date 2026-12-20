package com.neoloom.main;

import org.junit.jupiter.api.Test;

import com.loom.NodeLoader;
import com.loom.graph.Graph;
import com.loom.graph.Node;

/** Checks Neu's runtime discovery and serialized wiring for the splatting chain. */
public final class GaussianSplatWorkflowTest {
    @Test
    void regression() throws Exception {
        Graph graph = new Graph();
        String[] names = {"VideoFramesToDirectoryNode", "ColmapNode", "BrushAppNode", "UiGaussianSplatNode"};
        Node[] nodes = new Node[4];
        for (int i = 0; i < names.length; i++) {
            Class<?> type = NodeLoader.findNodeClass(names[i]);
            check(type != null, "Missing node: " + names[i]);
            nodes[i] = NodeLoader.createNewNode(type.getName(), graph);
            check(nodes[i] != null, "Could not create " + names[i]);
        }
        String[] paths = {"images-directory", "model-directory", "ply-path"};
        for (int i = 0; i < 3; i++) {
            nodes[i+1].getAttribute(paths[i]).connect(nodes[i].getAttribute(paths[i]));
            nodes[i+1].getAttribute("enabled").connect(nodes[i].getAttribute("success"));
        }
        Graph restored = Graph.fromJSON(graph.toJSON());
        check(restored.getNodeList().size() == 4, "Round-trip node count");
        for (Node node : restored.getNodeList()) {
            int i = java.util.Arrays.asList(names).indexOf(node.getClass().getSimpleName());
            check(i >= 0, "Round-trip type");
            if (i > 0) check(node.getAttribute(paths[i-1]).getConnected() != null, "Round-trip path connection");
        }
        System.out.println("Neu Gaussian workflow discovery and serialization passed");
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
