package com.loom.graph.nodes;

import org.json.JSONArray;

import com.loom.graph.Node;
import com.loom.localmodels.LocalModelManager.UnloadReport;

/** The outputs shared by the unload nodes. */
final class LocalModelNodeResults {
    interface Unload {
        UnloadReport run() throws InterruptedException;
    }

    private LocalModelNodeResults() {
    }

    static void run(Node node, Unload unload) {
        node.setAttribute("success", false);
        node.setAttribute("unloadedModels", new JSONArray());
        node.setAttribute("status", null);
        node.setAttribute("error", null);
        node.setAttribute("done", null);
        try {
            UnloadReport report = unload.run();
            node.setAttribute("unloadedModels", new JSONArray(report.unloaded()));
            node.setAttribute("status", report.summary());
            node.setAttribute("success", report.success());
            if (report.success()) {
                Object trigger = node.getAttribute("trigger").getValue();
                node.setAttribute("done", trigger != null ? trigger : Boolean.TRUE);
            } else {
                node.setAttribute("error", report.summary());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            node.setAttribute("error", "Stopped.");
        }
    }
}
