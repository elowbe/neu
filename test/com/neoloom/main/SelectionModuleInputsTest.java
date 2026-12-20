package com.neoloom.main;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.TextNode;

/** Regression checks for shared inputs when extracting a selection. */
public final class SelectionModuleInputsTest {
    @Test
    void regression() {
        Graph parent = new Graph();
        TextNode source = new TextNode(parent);
        TextNode otherSource = new TextNode(parent);
        TextNode[] targets = { new TextNode(parent), new TextNode(parent), new TextNode(parent) };
        Map<String, Neu.IncomingBoundary> groups = new LinkedHashMap<>();
        for (TextNode target : targets) {
            target.getAttribute("input").connect(source.getAttribute("output"));
            Neu.groupIncomingBoundary(groups, target.getAttribute("input"), target.getAttribute("input").getConnected());
        }
        check(groups.size() == 1, "Three wires from the same terminal must become one input");
        Neu.IncomingBoundary shared = groups.values().iterator().next();
        Neu.groupIncomingBoundary(groups, targets[0].getAttribute("input"), source.getAttribute("output"));
        check(shared.internalTargets.size() == 3, "Repeated targets must not duplicate connections");
        targets[0].getAttribute("input").setType(Object.class);

        Graph module = new Graph();
        Map<Integer, Integer> ids = new LinkedHashMap<>();
        for (TextNode target : targets) {
            TextNode copy = new TextNode(module);
            ids.put(target.getID(), copy.getID());
        }
        shared.moduleLabel = "shared";
        ModuleInputNode input = shared.createInput(module, ids);
        check(input.getAttribute("output").getType() == String.class,
                "A generic destination must not erase the source type");
        Graph restored = Graph.fromJSON(module.toJSON());
        Attribute restoredOutput = restored.findNode(input.getID()).getAttribute("output");
        for (Integer id : ids.values()) {
            check(restored.findNode(id).getAttribute("input").getConnected() == restoredOutput,
                    "Every internal target must retain the shared input after saving and loading");
        }
        TextNode extra = new TextNode(parent);
        Neu.groupIncomingBoundary(groups, extra.getAttribute("input"), source.getAttribute("processed-output"));
        Neu.groupIncomingBoundary(groups, new TextNode(parent).getAttribute("input"), otherSource.getAttribute("output"));
        check(groups.size() == 3, "Different terminals and same-named outputs on different nodes must stay separate");
        System.out.println("Selection module input tests passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
