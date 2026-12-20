package com.loom.graph;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.loom.NodeLoader;
import com.loom.graph.nodes.AdditionNode;
import com.loom.graph.nodes.LMStudioChatNode;
import com.loom.graph.nodes.ModuleInputNode;

/** Checks every source node without constructing GPU clients, installers, or UI controls. */
public final class NodeDescriptionCoverageTest {
    private static final Pattern PACKAGE = Pattern.compile("\\bpackage\\s+([\\w.]+)\\s*;");
    private static final Pattern DESCRIPTION = Pattern.compile(
            "\\bnodeDescription\\s*=\\s*\"((?:\\\\.|[^\"\\\\])+)\"\\s*(?:\\+|;)");

    @Test
    void regression() throws Exception {
        main(new String[] {});
    }

    public static void main(String[] args) throws Exception {
        List<String> missing = new ArrayList<>();
        int count = 0;
        for (String root : args.length == 0 ? new String[] { "src" } : args) {
            try (var paths = Files.walk(Path.of(root))) {
                for (Path source : paths.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                    String text = Files.readString(source);
                    String name = source.getFileName().toString().replaceFirst("\\.java$", "");
                    if (!Pattern.compile("\\bclass\\s+" + Pattern.quote(name)
                            + "\\b[^{};]*\\bextends\\s+").matcher(text).find()) continue;
                    var pkg = PACKAGE.matcher(text);
                    if (!pkg.find()) continue;
                    Class<?> type = Class.forName(pkg.group(1) + "." + name, false,
                            NodeDescriptionCoverageTest.class.getClassLoader());
                    if (!Node.class.isAssignableFrom(type) || type == Node.class) continue;
                    count++;
                    var description = DESCRIPTION.matcher(text);
                    if (!description.find() || description.group(1).isBlank()
                            || description.group(1).startsWith("Performs the ")) {
                        missing.add(type.getName());
                    }
                }
            }
        }
        check(count > 0, "No node sources were checked");
        check(missing.isEmpty(), "Nodes need explicit descriptions: " + missing);

        Graph graph = new Graph();
        Node addition = new AdditionNode(graph);
        Node chat = new LMStudioChatNode(graph);
        Node moduleInput = new ModuleInputNode(graph, "example", String.class);
        for (Node node : List.of(addition, chat, moduleInput)) {
            check(!node.nodeDescription.isBlank(), "Instance description missing: " + node.getClass());
            check(node.getNodeDescription().equals(node.nodeDescription), "Getter changed explicit description");
            check(graph.getSummary().contains("Description: " + node.nodeDescription),
                    "Graph summary lost description: " + node.getClass());
        }
        check(chat.nodeDescription.contains("LM Studio"), "Subclass description lost to base initialization");
        Graph restored = Graph.fromJSON(graph.toJSON());
        check(restored.getNodeList().size() == graph.getNodeList().size(), "Graph restore lost nodes");
        for (Node node : restored.getNodeList()) {
            check(!node.nodeDescription.isBlank(), "Restored graph lost description: " + node.getClass());
        }
        for (String type : List.of("AdditionNode", "LMStudioChatNode", "ModuleInputNode", "ModuleOutputNode")) {
            String details = NodeLoader.getNodeIODetails(type);
            check(details.contains("Description: ") && !details.contains("Performs the "),
                    "NodeLoader detail description missing: " + type + "\n" + details);
        }
        String saved = addition.nodeDescription;
        addition.nodeDescription = "Custom agent guidance.";
        check(graph.getSummary().contains("Description: Custom agent guidance."), "Custom description ignored");
        addition.nodeDescription = saved;
        System.out.println("NodeDescriptionCoverageTest: " + count + " node classes have explicit descriptions; "
                + "instance, inheritance, summary, and detail checks passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
