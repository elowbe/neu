package com.loom;

import com.jinteractive.main.AppDirs;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleOutputNode;

import groovy.lang.GroovyClassLoader;
import io.github.classgraph.ClassGraph;
import io.github.classgraph.ScanResult;

public class NodeLoader {

	private static final String DEFAULT_PACKAGE = "com.loom.graph.nodes";

	// The classpath is fixed for the lifetime of the editor. Only custom nodes can change.
	private static final class BuiltIns {
		static final List<Class<?>> TYPES = scan();

		private static List<Class<?>> scan() {
			try (ScanResult result = new ClassGraph().enableClassInfo().acceptPackages(DEFAULT_PACKAGE).scan()) {
				return List.copyOf(result.getSubclasses(Node.class.getName()).loadClasses());
			}
		}
	}

	private static List<Class<?>> customNodes() {
		if (!AppDirs.isInitialized()) return List.of();
		File[] files = AppDirs.dir("custom_nodes").listFiles(file ->
				file.isFile() && file.getName().endsWith(".groovy"));
		if (files == null || files.length == 0) return List.of();
		List<Class<?>> classes = new ArrayList<>();
		Arrays.sort(files);
		try (GroovyClassLoader loader = new GroovyClassLoader(NodeLoader.class.getClassLoader())) {
			for (File file : files) {
				try {
					Class<?> type = loader.parseClass(file);
					if (Node.class.isAssignableFrom(type)) classes.add(type);
				} catch (Exception e) {
					System.err.println("Cannot load custom node " + file.getName() + ": " + e.getMessage());
				}
			}
		} catch (java.io.IOException e) {
			System.err.println("Cannot close custom node loader: " + e.getMessage());
		}
		return classes;
	}

	public static Class<?> findNodeClass(String className) throws ClassNotFoundException {
		if (className == null || className.isBlank()) return null;
		String qualified = className.contains(".") ? className : DEFAULT_PACKAGE + "." + className;
		try {
			// Never run a static initializer just because a graph names a class.
			Class<?> type = Class.forName(qualified, false, NodeLoader.class.getClassLoader());
			if (Node.class.isAssignableFrom(type)) return type;
		} catch (ClassNotFoundException missing) {
			// Try the user's Groovy nodes and older graphs with a different package.
		}
		String simple = className.substring(className.lastIndexOf('.') + 1);
		List<Class<?>> custom = customNodes();
		for (Class<?> type : custom) {
			if (type.getName().equals(className) || type.getName().equals(qualified)) return type;
		}
		for (Class<?> type : BuiltIns.TYPES) {
			if (type.getSimpleName().equals(simple)) return type;
		}
		for (Class<?> type : custom) {
			if (type.getSimpleName().equals(simple)) return type;
		}
		return null;
	}

	public static List<String> getAllNodeClassNames(boolean includeScriptNodes) {
		return getAllNodeClasses(includeScriptNodes).stream().map(Class::getName).collect(Collectors.toList());
	}

	public static List<Class<?>> getAllNodeClasses(boolean includeScriptNodes) {
		List<Class<?>> classes = new ArrayList<>(BuiltIns.TYPES);
		classes.addAll(customNodes());
		classes.removeIf(type -> isDeprecatedNodeClass(type) || (!includeScriptNodes && isScriptRelatedClass(type)));
		return classes;
	}

	// Determine if a node class is deprecated and should be hidden
	private static boolean isDeprecatedNodeClass(Class<?> cls) {
		if (cls == null)
			return false;
		if (cls.isAnnotationPresent(Deprecated.class))
			return true;
		Class<?> superClass = cls.getSuperclass();
		return superClass != null && superClass.isAnnotationPresent(Deprecated.class);
	}

	private static boolean isScriptRelatedClass(Class<?> type) {
		return com.loom.graph.nodes.ScriptNode.class.isAssignableFrom(type)
				|| type.getSimpleName().equals("PythonNode");
	}

	/**
	 * Node classes that list {@code alias} among their
	 * {@link com.loom.graph.NodeAliases} (ignoring case and spaces, hyphens and
	 * underscores), e.g. "multiply" finds MultiplicationNode. Scans every node
	 * class, so use it as a fallback when a name does not resolve.
	 */
	public static List<Class<?>> findNodeClassesByAlias(String alias) {
		List<Class<?>> found = new ArrayList<>();
		String wanted = aliasKey(alias);
		if (wanted.isEmpty()) {
			return found;
		}
		for (Class<?> cls : getAllNodeClasses(false)) {
			for (String candidate : com.loom.graph.Node.aliasesOf(cls)) {
				if (aliasKey(candidate).equals(wanted)) {
					found.add(cls);
					break;
				}
			}
		}
		return found;
	}

	private static String aliasKey(String text) {
		return text == null ? "" : text.toLowerCase(java.util.Locale.ROOT).replaceAll("[\\s_\\-]+", "");
	}

	public static Node createNewNode(String className, Graph graph) {
		if (className == null || className.isBlank()) return null;
		try {
			Class<?> type = findNodeClass(className);
			if (type == null) {
				String alternate = className.endsWith("Node")
						? className.substring(0, className.length() - 4) : className + "Node";
				type = findNodeClass(alternate);
			}
			return createNodeInstance(type, graph);
		} catch (ClassNotFoundException e) {
			return null;
		}
	}

	public static Node createNewComfyUINode(Graph graph, JSONObject workflow) {
		return new AutoComfyUIWorkflowNode(graph, workflow);
	}

	/**
	 * Generates a string containing the arguments (attributes) of a Node class for
	 * documentation purposes.
	 * 
	 * @param nodeClass The Class object of the Node to document.
	 * @return A formatted string containing the Node's documentation.
	 */
	public static String getDocsOf(Class<?> nodeClass) {
		StringBuilder sb = new StringBuilder();
		try {
			// Create a temporary Graph object
			Graph tempGraph = new Graph();

			// Create an instance of the Node class
			Constructor<?> constructor = nodeClass.getConstructor(Graph.class);
			Node node = (Node) constructor.newInstance(tempGraph);

			// Add the class name
			sb.append(nodeClass.getSimpleName()).append("\n");

			// Get and add the attributes
			for (Attribute attr : node.getAttributes()) {
				// Skip the default attributes (enabled, sync, _sync)
				if (attr.label.equals("enabled") || attr.label.equals("sync") || attr.label.equals("_sync")) {
					continue;
				}
				sb.append("    ").append(attr.label).append(attr.isInput() ? " (input)" : " (output)").append(" [")
						.append(attr.getType().getName()).append("]\n");
			}
			sb.append("\n"); // Add a blank line after each node

		} catch (NoSuchMethodException | InstantiationException | IllegalAccessException
				| InvocationTargetException e) {
			// sb.append("Error creating instance of
			// ").append(nodeClass.getSimpleName()).append(":
			// ").append(e.getMessage()).append("\n");
		}

		return sb.toString();
	}

	public static String getAllDocs(boolean includeScriptNodes) {
		String docs = "";
		ArrayList<Class<?>> classes = new ArrayList<Class<?>>(getAllNodeClasses(includeScriptNodes));
		for (Class<?> nodeClass : classes) {
			docs += getDocsOf(nodeClass).trim();
			docs += "\n\n";
		}
		return docs;
	}

	/**
	 * Generates a detailed string containing the inputs and outputs of a Node class
	 * along with their types, default values, and other properties.
	 * 
	 * @param className The class name of the Node (can be simple name or full name)
	 * @return A formatted string containing detailed I/O information for the Node
	 */
	public static String getNodeIODetails(String className) {
		StringBuilder sb = new StringBuilder();
		try {
			// Find the class using the existing findNodeClass method
			Class<?> nodeClass = findNodeClass(className);

			// Create a temporary Graph object
			Graph tempGraph = new Graph();

			// Create an instance of the Node class, handling special cases
			Node node = createNodeInstance(nodeClass, tempGraph);
			if (node == null) {
				return "Error: Could not create instance of " + className;
			}

			// Add the class name as header
			sb.append("Node: ").append(nodeClass.getSimpleName()).append("\n");
			sb.append("=".repeat(Math.max(nodeClass.getSimpleName().length() + 6, 10))).append("\n");
			sb.append("Full class: ").append(nodeClass.getName()).append("\n\n");
			sb.append("Description: ").append(node.getNodeDescription()).append("\n\n");

			// Separate inputs and outputs, excluding system attributes
			ArrayList<Attribute> inputs = new ArrayList<>();
			ArrayList<Attribute> outputs = new ArrayList<>();

			for (Attribute attr : node.getAttributes()) {
				// Skip the default system attributes
				if (isSystemAttribute(attr.label)) {
					continue;
				}

				if (attr.isInput()) {
					inputs.add(attr);
				} else {
					outputs.add(attr);
				}
			}

			// Format inputs
			if (!inputs.isEmpty()) {
				sb.append("INPUTS:\n");
				for (Attribute attr : inputs) {
					formatAttribute(sb, attr);
				}
				sb.append("\n");
			} else {
				sb.append("INPUTS: None\n\n");
			}

			// Format outputs
			if (!outputs.isEmpty()) {
				sb.append("OUTPUTS:\n");
				for (Attribute attr : outputs) {
					formatAttribute(sb, attr);
				}
				sb.append("\n");
			} else {
				sb.append("OUTPUTS: None\n\n");
			}

		} catch (Exception e) {
			sb.append("Error creating details for ").append(className).append(": ").append(e.getMessage()).append("\n");
			e.printStackTrace();
		}

		return sb.toString();
	}

	/**
	 * Helper method to create a Node instance, handling special constructor cases
	 */
	private static Node createNodeInstance(Class<?> nodeClass, Graph tempGraph) {
		if (nodeClass == null || java.lang.reflect.Modifier.isAbstract(nodeClass.getModifiers())) {
			return null;
		}
		try {
			if (nodeClass == ModuleInputNode.class || nodeClass == ModuleOutputNode.class) {
				Constructor<?> constructor = nodeClass.getConstructor(Graph.class, String.class, Class.class);
				return (Node) constructor.newInstance(tempGraph, "value", Object.class);
			} else if (nodeClass == BaseUINode.class) {
				return new BaseUINode(tempGraph, false);
			} else if (AutoComfyUIWorkflowNode.class.isAssignableFrom(nodeClass)) {
				Constructor<?> constructor = nodeClass.getConstructor(Graph.class, JSONObject.class);
				return (Node) constructor.newInstance(tempGraph, new JSONObject());
			} else {
				try {
					Constructor<?> constructor = nodeClass.getConstructor(Graph.class);
					return (Node) constructor.newInstance(tempGraph);
				} catch (NoSuchMethodException e) {
					Constructor<?> constructor = nodeClass.getConstructor(Graph.class, JSONObject.class);
					return (Node) constructor.newInstance(tempGraph, new JSONObject());
				}
			}
		} catch (Exception e) {
			// Optional native/UI dependencies can be unavailable during catalog discovery.
			return null;
		}
	}

	/**
	 * Helper method to check if an attribute is a system attribute that should be
	 * skipped
	 */
	private static boolean isSystemAttribute(String label) {
		return label.equals("enabled") || label.equals("sync") || label.equals("_sync") || label.equals("enabled_")
				|| label.equals("error");
	}

	/**
	 * Helper method to format an attribute for display
	 */
	private static void formatAttribute(StringBuilder sb, Attribute attr) {
		sb.append("  - ").append(attr.label);
		sb.append(" [").append(attr.getType().getSimpleName()).append("]");

		// Show default value if present
		Object defaultValue = attr.getValue();
		if (defaultValue != null) {
			String valueStr = formatValue(defaultValue);
			sb.append(" = ").append(valueStr);
		}

		// Show if required
		if (attr.required) {
			sb.append(" (required)");
		}

		// Show options if present
		if (attr.options != null && !attr.options.trim().isEmpty()) {
			sb.append(" options: ").append(attr.options);
		}

		sb.append("\n");
	}

	/**
	 * Helper method to format a value for display
	 */
	private static String formatValue(Object value) {
		if (value == null) {
			return "null";
		} else if (value instanceof String) {
			return "\"" + value + "\"";
		} else if (value instanceof Boolean || value instanceof Number) {
			return value.toString();
		} else {
			return value.toString();
		}
	}

	/**
	 * Generates a comprehensive text document containing detailed I/O information
	 * for every loaded node class in the system.
	 * 
	 * @return A formatted string containing detailed information for all nodes
	 */
	public static String getAllNodeDetails() {
		StringBuilder sb = new StringBuilder();

		// Add header
		sb.append("=".repeat(80)).append("\n");
		sb.append("                          NODE DOCUMENTATION\n");
		sb.append("                     Comprehensive I/O Reference\n");
		sb.append("=".repeat(80)).append("\n\n");

		// Get all node classes
		List<Class<?>> allNodeClasses = getAllNodeClasses(false);

		// Sort classes by name for better organization
		allNodeClasses.sort((a, b) -> a.getSimpleName().compareToIgnoreCase(b.getSimpleName()));

		sb.append("Total nodes loaded: ").append(allNodeClasses.size()).append("\n");
		sb.append("Generated on: ").append(new java.util.Date()).append("\n\n");
		sb.append("-".repeat(80)).append("\n\n");

		// Generate details for each node
		int nodeCount = 1;
		for (Class<?> nodeClass : allNodeClasses) {
			try {
				sb.append("[").append(nodeCount).append("/").append(allNodeClasses.size()).append("] ");
				sb.append(getNodeIODetails(nodeClass.getName()));
				sb.append("-".repeat(80)).append("\n\n");
				nodeCount++;
			} catch (Exception e) {
				sb.append("Error processing node ").append(nodeClass.getName()).append(": ").append(e.getMessage())
						.append("\n\n");
			}
		}

		// Add footer
		sb.append("=".repeat(80)).append("\n");
		sb.append("                        END OF DOCUMENTATION\n");
		sb.append("=".repeat(80)).append("\n");

		return sb.toString();
	}

	/**
	 * Generates a comprehensive text document containing detailed I/O information
	 * for every loaded node class, grouped by category if available.
	 * 
	 * @return A formatted string containing detailed information for all nodes
	 *         organized by category
	 */
	public static String getAllNodeDetailsByCategory() {
		StringBuilder sb = new StringBuilder();

		// Add header
		sb.append("=".repeat(80)).append("\n");
		sb.append("                    NODE DOCUMENTATION BY CATEGORY\n");
		sb.append("                     Comprehensive I/O Reference\n");
		sb.append("=".repeat(80)).append("\n\n");

		// Get all node classes
		List<Class<?>> allNodeClasses = getAllNodeClasses(false);

		// Group nodes by category
		java.util.Map<String, java.util.List<Class<?>>> categorizedNodes = new java.util.HashMap<>();

		for (Class<?> nodeClass : allNodeClasses) {
			try {
				// Create temporary instance to get category
				Graph tempGraph = new Graph();
				Node tempNode = createNodeInstance(nodeClass, tempGraph);
				String category = (tempNode != null && tempNode.category != null) ? tempNode.category : "UNCATEGORIZED";

				categorizedNodes.computeIfAbsent(category, k -> new java.util.ArrayList<>()).add(nodeClass);
			} catch (Exception e) {
				categorizedNodes.computeIfAbsent("ERROR", k -> new java.util.ArrayList<>()).add(nodeClass);
			}
		}

		sb.append("Total nodes loaded: ").append(allNodeClasses.size()).append("\n");
		sb.append("Total categories: ").append(categorizedNodes.size()).append("\n");
		sb.append("Generated on: ").append(new java.util.Date()).append("\n\n");

		// Sort categories alphabetically
		java.util.List<String> sortedCategories = new java.util.ArrayList<>(categorizedNodes.keySet());
		sortedCategories.sort(String::compareToIgnoreCase);

		// Generate details for each category
		for (String category : sortedCategories) {
			java.util.List<Class<?>> nodesInCategory = categorizedNodes.get(category);
			nodesInCategory.sort((a, b) -> a.getSimpleName().compareToIgnoreCase(b.getSimpleName()));

			sb.append("=".repeat(80)).append("\n");
			sb.append("CATEGORY: ").append(category).append(" (").append(nodesInCategory.size()).append(" nodes)\n");
			sb.append("=".repeat(80)).append("\n\n");

			int nodeCount = 1;
			for (Class<?> nodeClass : nodesInCategory) {
				try {
					sb.append("[").append(nodeCount).append("/").append(nodesInCategory.size()).append("] ");
					sb.append(getNodeIODetails(nodeClass.getName()));
					sb.append("-".repeat(40)).append("\n\n");
					nodeCount++;
				} catch (Exception e) {
					sb.append("Error processing node ").append(nodeClass.getName()).append(": ").append(e.getMessage())
							.append("\n\n");
				}
			}
		}

		// Add footer
		sb.append("=".repeat(80)).append("\n");
		sb.append("                        END OF DOCUMENTATION\n");
		sb.append("=".repeat(80)).append("\n");

		return sb.toString();
	}

	/**
	 * Returns a new-line delimited string of all node simple names (with 'Node'
	 * suffix removed), sorted alphabetically and unique.
	 */
	public static String getAllSimpleNodeNames() {
		List<Class<?>> allNodeClasses = getAllNodeClasses(false);
		java.util.Set<String> simpleNames = new java.util.TreeSet<>();
		for (Class<?> cls : allNodeClasses) {
			String name = cls.getSimpleName();
			if (name.endsWith("Node") && name.length() > 4) {
				name = name.substring(0, name.length() - 4);
			}
			simpleNames.add(name);
		}
		return String.join("\n", simpleNames);
	}

	/**
	 * Returns a new-line delimited string, each line formatted as: SimpleName :
	 * (description) purpose ; (inputs) input1, input2, ... ; (outputs) output1, output2, ... Inputs and
	 * outputs are comma-separated lists of attribute names (excluding system
	 * attributes), and the 'Node' suffix is removed from the name. Nodes with
	 * {@link com.loom.graph.NodeAliases} end with " ; (aliases) alias1, alias2".
	 * Lines are sorted alphabetically and unique.
	 */
	public static String getAllSimpleNodeIOs() {
		List<Class<?>> allNodeClasses = getAllNodeClasses(false);
		java.util.Set<String> lines = new java.util.TreeSet<>();
		for (Class<?> cls : allNodeClasses) {
			String name = cls.getSimpleName();
			if (name.endsWith("Node") && name.length() > 4) {
				name = name.substring(0, name.length() - 4);
			}
			try {
				Graph tempGraph = new Graph();
				Node node = createNodeInstance(cls, tempGraph);
				if (node == null)
					continue;
				java.util.List<String> inputs = new java.util.ArrayList<>();
				java.util.List<String> outputs = new java.util.ArrayList<>();
				for (com.loom.graph.Attribute attr : node.getAttributes()) {
					if (isSystemAttribute(attr.label))
						continue;
					if (attr.isInput()) {
						inputs.add(attr.label);
					} else {
						outputs.add(attr.label);
					}
				}
				String line = name + " : (description) " + node.getNodeDescription() + " ; (inputs) "
						+ String.join(", ", inputs) + " ; (outputs) " + String.join(", ", outputs);
				String[] aliases = node.getNodeAliases();
				if (aliases.length > 0) {
					line += " ; (aliases) " + String.join(", ", aliases);
				}
				lines.add(line);
			} catch (Exception e) {
				// skip nodes that can't be instantiated
			}
		}
		return String.join("\n", lines);
	}
}
