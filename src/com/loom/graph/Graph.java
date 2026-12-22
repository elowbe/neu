package com.loom.graph;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Display;
import com.loom.LoomSettings;
import com.jinteractive.media.Video;
import com.loom.graph.nodes.EnvironmentVariableNode;
import com.loom.graph.nodes.HttpServerNode;
import com.loom.graph.nodes.ShaderApplyNode;
import com.loom.graph.nodes.ShaderCompileNode;

public class Graph {
	public Map<String, Object> globalStorage = new ConcurrentHashMap<>();
	/**
	 * Values the host application hands to a run (for example which Claude Code
	 * config to use). Unlike {@link #globalStorage} it survives resets, is never
	 * saved, and module graphs inherit it from their parent each time they run.
	 */
	public final Map<String, Object> runContext = new ConcurrentHashMap<>();
	// Workers can still be reading connections while the editor adds or removes a node.
	private final CopyOnWriteArrayList<Node> nodeList = new CopyOnWriteArrayList<>();
//	private HashMap<Integer, Node> network = new HashMap<Integer, Node>();
	public static long timeout = 60 * 20;// seconds
	public volatile double progress = 0;
	public ArrayList<Display> createdDisplays = new ArrayList<Display>();
	public ArrayList<Video> createdVideos = new ArrayList<Video>();
	public boolean canCreateUI = true;

	public Graph() {

	}

	private static final long START_TIMESTAMP = System.currentTimeMillis();
	private static final AtomicInteger counter = new AtomicInteger(0);
	public static boolean TIMEOUT = false;
	private ArrayList<File> temporaryFiles = new ArrayList<File>();

	public ArrayList<Node> getAllAncestors(Node node) {
		return node.getAllAncestors();
	}

	public ArrayList<Node> getAllDescendants(Node node) {
		return node.getAllDescendants();
	}

	public ArrayList<Node> getAllDescendants(Attribute attribute) {
		ArrayList<Node> nodes = new ArrayList<Node>();

		ArrayList<Attribute> connected = getAllConnected(attribute);
		for (int i = 0; i < connected.size(); i++) {
			Attribute attr = connected.get(i);
			if (attr.parent != attribute.parent && nodes.contains(attr.parent) == false) {
				nodes.add(attr.parent);
				nodes.addAll(getAllDescendants(attr.parent));
			}

		}
		return nodes;
	}

	public static int generateUniqueId() {
		long now = System.currentTimeMillis();
		int count = counter.getAndIncrement();

		// Combine timestamp difference and counter
		return (int) ((now - START_TIMESTAMP) << 16 | (count & 0xFFFF));
	}

	public int getID() {
		return generateUniqueId();
	}

	public List<Node> getNodeList() {
		return nodeList;
	}

	public ArrayList<Attribute> getAllConnected(Attribute attr) {
		ArrayList<Attribute> connected = new ArrayList<Attribute>();
		for (Node node : nodeList) {
			for (Attribute at : node.getAttributes()) {
				if (at == attr)
					continue;
				if (at.getConnected() == attr) {
					connected.add(at);
				}
			}
		}
		return connected;
	}

	/** Replaces this graph's run context with {@code parent}'s. */
	public void inheritRunContext(Graph parent) {
		runContext.clear();
		if (parent != null) {
			runContext.putAll(parent.runContext);
		}
	}

	public void addNode(Node node) {
		if (node != null) {
			nodeList.addIfAbsent(node);
		}
	}

	/*
	 * Disposes of generated resources
	 */
	public void dispose() {
		new Thread(() -> {
			for (Video video : createdVideos) {
				video.dispose();

			}
		}).start();

		for (Display d : createdDisplays) {
			if (d != null) {
				d.destroy();
			}
		}
	}

	public void reset() {
		stop();
		dispose();

		createdDisplays.clear();
		resetNoDestroy();
	}

	public void resetNoDestroy() {
		for (Video video : createdVideos) {
			new Thread(() -> video.dispose()).start();
			;
		}
		for (Node node : nodeList) {
			node.executionTime = 0;
			node.startTime = 0;
			node.onGraphReset();
		}
		pause = false;

		tempUtil.clearTempFiles();
		globalStorage = new ConcurrentHashMap<>();
		for (Node n : nodeList) {
			n.reset();
		}
	}

	public boolean validate() {
		for (Node node : nodeList) {
			if (node != null && node.isValid() == false) {
				return false;
			}
		}
		return true;
	}

	public ArrayList<Attribute> findInvalidAttributes() {
		ArrayList<Attribute> array = new ArrayList<Attribute>();
		for (Node node : nodeList) {
			if (node.isValid() == false) {
				array.addAll(node.getInvalidAttributes());
			}
		}
		return array;
	}

	public volatile boolean isRunning, active;
	public volatile boolean pause;

	public void execute() {
		LoomSettings.applyBeforeGraphRun();
		if (isRunning) {
			return;
		}

		isRunning = true;
		try {
			for (Node node : nodeList) {
				if (node instanceof RepeatableNode) {
					RepeatableNode rNode = (RepeatableNode) node;
					rNode.iterationIndex = 0;
				}
				node.setAttribute("nodeObj", node);
			}
			progress = 0;
			boolean complete = false;

			ConcurrentHashMap<Integer, Node> completeNodes = new ConcurrentHashMap<Integer, Node>();
			if (!validate()) {
				System.err.println("Graph is invalid!");
				return;
			}
			long startTime = System.currentTimeMillis();
			while (!complete && (!TIMEOUT || (System.currentTimeMillis() - startTime) < timeout * 1000) && isRunning) {
				try {
					Thread.sleep(10);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				}
				active = true;
				complete = true;
				for (Node node : nodeList) {
					try {
						if (!node.complete) {
							complete = false;
							if (!node.calculating) {
								node.setInputs();
							}
						} else {
							Attribute enabled = node.getAttribute("enabled");
							if (enabled.getConnected() != null && Boolean.FALSE.equals(enabled.getValue())) {
								// Remember the falling edge so the next true pulse runs again.
								// Keep the completed branch's outputs until it actually runs.
								enabled.setLastValue(false);
							} else if (!(node instanceof HttpServerNode) && node.isEnabled()
									&& !node.findChangedInputs().isEmpty()) {
								node.calculating = false;
								node.complete = false;
							}
						}
						if (node instanceof RepeatableNode && node.complete && node.isEnabled()) {
							RepeatableNode rNode = (RepeatableNode) node;
							if (rNode.areDescendantsDone() && rNode.canRepeat() && !rNode.breakLoop) {
								rNode.resetNoIndex();
								complete = false;
							}
						}
					} catch (Exception e) {
						e.printStackTrace();
					}

				}
				for (Node node : nodeList) {
					try {

						if (node.isReady() && !node.calculating && !node.complete) {
							node.getAttribute("enabled_").setValue(node.isEnabled());
							if (node.isEnabled() == false) {
								for (Attribute a : node.getAttributes()) {
									if (a.isInput())
										continue;
									a.setValue("");
								}
								completeNodes.put(node.getID(), node);

								node.complete = true;

								node.calculating = true;
							} else {
								node.calculating = true;
								Runnable r = () -> {
									node.resetChangedInputs();
									long start = System.currentTimeMillis();
									node.startTime = start;
									try {
										node.execute();
									} catch (Exception e) {
										if (node.getAttribute("error").getValue() == null) {
											node.setAttribute("error", e.toString());
										}
										e.printStackTrace();
									} finally {
										try {
											for (Attribute a : node.getAttributes()) {
												if (a.isOutput() && a.getValue() == null) {
													a.setValue("");
												}
											}
										} finally {
											node.executionTime = System.currentTimeMillis() - start;
											completeNodes.put(node.getID(), node);
											node.calculating = false;
											node.complete = true;
										}
									}
								};

								// Shader compilation and rendering share the graph thread's OpenGL context.
								if (node.async || !(node instanceof ShaderCompileNode || node instanceof ShaderApplyNode)) {
									Thread.ofPlatform().name(node.getClass().getName()).start(r);
								} else {
									r.run();
								}

							}

						}

					} catch (Exception e) {
						// TODO: SHOW EXCEPTION TO USER
						complete = true;
						e.printStackTrace();
						break;
					}

					progress = (double) completeNodes.size() / (double) nodeList.size();
				}
				for (Node node : nodeList) {
					if (node instanceof RepeatableNode && node.complete && node.isEnabled()) {
						RepeatableNode rNode = (RepeatableNode) node;
						if (rNode.areDescendantsDone() && rNode.canRepeat() && !rNode.breakLoop) {
							complete = false;
							rNode.resetNoIndex();
						}

					}
				}
			}
		} finally {
			active = false;
			try {
				tempUtil.clearTempFiles();
			} catch (Exception e) {
				e.printStackTrace();
			}
			isRunning = false;
		}
	}

	public Node findNode(int nodeID) {
		for (Node node : nodeList) {
			if (node.getID() == nodeID) {
				return node;
			}
		}
		return null;
	}

	public void removeNode(int nodeID) {
		Node node = findNode(nodeID);
		if (node != null && nodeList.remove(node)) {
			node.onRemoved();
		}
	}

	public Attribute findAttribute(int nodeID, String label) {
		Node node = findNode(nodeID);
		if (node == null)
			return null;
		Attribute attr = node.getAttribute(label);
		return attr;
	}

	public JSONObject toJSON() {
		JSONObject obj = new JSONObject();
		JSONArray nodes = new JSONArray();

		for (Node node : nodeList) {
			nodes.put(node.toJSON());
		}

		obj.put("nodes", nodes);
		return obj;
	}

	public static Graph fromJSON(JSONObject obj) {
		Graph graph = new Graph();
		JSONArray nodes = obj.getJSONArray("nodes");

		for (int i = 0; i < nodes.length(); i++) {
			JSONObject nodeObj = nodes.getJSONObject(i);
			Node.fromJSON(graph, nodeObj);
		}
		return graph;
	}

	/**
	 * Calculates the center of mass of the graph based on node positions.
	 * 
	 * @return A Point object representing the center of mass (x, y)
	 */
	public Point2D.Double getCenterOfMass() {
		double sumX = 0;
		double sumY = 0;
		int count = 0;

		for (Node node : nodeList) {
			JSONObject props = node.properties;
			if (props.has("x") && props.has("y")) {
				sumX += props.getDouble("x");
				sumY += props.getDouble("y");
				count++;
			}
		}

		if (count == 0) {
			return new Point2D.Double(0, 0); // Return origin if no nodes have positions
		}

		return new Point2D.Double(sumX / count, sumY / count);
	}

	/**
	 * Translates all nodes in the graph by the specified x and y amounts.
	 * 
	 * @param dx The amount to translate in the x direction
	 * @param dy The amount to translate in the y direction
	 */
	public void translate(double dx, double dy) {
		for (Node node : nodeList) {
			JSONObject props = node.properties;
			if (props.has("x") && props.has("y")) {
				double x = props.getDouble("x");
				double y = props.getDouble("y");
				props.put("x", x + dx);
				props.put("y", y + dy);
			}
		}
	}

	public Graph clone() {
		Graph newGraph = fromJSON(new JSONObject(this.toJSON()));
		newGraph.scrambleID();

		return newGraph;
	}

	/**
	 * Translates the graph so that its center of mass is at the specified point.
	 * 
	 * @param targetX The target x-coordinate for the center of mass
	 * @param targetY The target y-coordinate for the center of mass
	 */
	public void translateToPoint(double targetX, double targetY) {
		Point2D.Double center = getCenterOfMass();
		double dx = targetX - center.x;
		double dy = targetY - center.y;
		translate(dx, dy);
	}

	public JSONObject scrambleID() {
		return scrambleID(toJSON());
	}

	public static JSONObject scrambleID(JSONObject input) {
		JSONArray nodes = input.getJSONArray("nodes");
		Map<Integer, Integer> idMap = new HashMap<>();
		Random random = new Random();

		// Create a new JSONArray to store the updated nodes
		JSONArray updatedNodes = new JSONArray();

		// First pass: generate new IDs and create mapping
		for (int i = 0; i < nodes.length(); i++) {
			JSONObject node = nodes.getJSONObject(i);
			int oldId = node.getInt("id");
			int newId;
			do {
				newId = generateUniqueId(); // Generate a random ID between -500,000,000 and 499,999,999
			} while (idMap.containsValue(newId));
			idMap.put(oldId, newId);
		}

		// Second pass: update node IDs and connections
		for (int i = 0; i < nodes.length(); i++) {
			JSONObject node = nodes.getJSONObject(i);
			int oldId = node.getInt("id");
			node.put("id", idMap.get(oldId));

			JSONArray attributes = node.getJSONArray("attributes");
			for (int j = 0; j < attributes.length(); j++) {
				try {
					JSONObject attribute = attributes.getJSONObject(j);
					if (attribute.has("connected")) {
						JSONObject connected = attribute.getJSONObject("connected");
						int oldConnectedId = connected.getInt("nodeID");
						connected.put("nodeID", idMap.get(oldConnectedId));
					}
				} catch (Exception e) {
					// e.printStackTrace();
				}
			}

			updatedNodes.put(node);
		}

		// Create a new JSONObject with the updated nodes
		JSONObject output = new JSONObject();
		output.put("nodes", updatedNodes);

		return output;
	}

	@Override
	public String toString() {
		// TODO Auto-generated method stub
		return toJSON().toString(4);
	}

	private TempImageUtil tempUtil = new TempImageUtil();

	public File createTempImageFile(BufferedImage inputImage) {
		// TODO Auto-generated method stub
		try {
			return tempUtil.createTempImageFile(inputImage);
		} catch (IOException e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}
		return null;
	}

	public File createTempDirectory(String prefix) {
		try {
			return tempUtil.createTempDirectory(prefix);
		} catch (IOException e) {
			e.printStackTrace();
		}
		return null;
	}

	/**
	 * Finds nodes by ID or class name.
	 * 
	 * @param selector A string representing either a node ID or a class name.
	 * @return A list of nodes matching the selector.
	 */
	public ArrayList<Node> findNodes(String sele) {
		if (sele.startsWith("#")) {
			sele = sele.substring(1);
		}
		String selector = sele;
		try {
			// Search by ID

			int id = Integer.parseInt(selector);
			Node node = findNode(id);
			return node != null ? new ArrayList<>(java.util.Collections.singletonList(node)) : new ArrayList<>();
		} catch (Exception e) {
			// Search by class name
			return nodeList.stream()
					.filter(node -> node.getClass().getSimpleName().toLowerCase().equals(selector.toLowerCase()))
					.collect(Collectors.toCollection(ArrayList::new));
		}
	}

	/**
	 * Finds attributes by parent node ID and attribute label.
	 * 
	 * @param selector A string in the format "parentId.attributeLabel".
	 * @return A list of attributes matching the selector.
	 */
	public ArrayList<Attribute> findAttributes(String selector) {
		String[] parts = selector.split("\\.");
		if (parts.length != 2) {
			throw new IllegalArgumentException("Invalid attribute selector format. Use 'parentId.attributeLabel'");
		}

		int parentId = Integer.parseInt(parts[0]);
		String attributeLabel = parts[1];

		Node parentNode = findNode(parentId);
		if (parentNode == null) {
			return new ArrayList<>();
		}

		return parentNode.getAttributes().stream().filter(attr -> attr.label.equals(attributeLabel))
				.collect(Collectors.toCollection(ArrayList::new));
	}

	/**
	 * Finds nodes or attributes based on the selector.
	 * 
	 * @param selector A string representing a node ID, class name, or attribute
	 *                 selector.
	 * @return A list of Node or Attribute objects matching the selector.
	 */
	public ArrayList<?> find(String selector) {
		if (selector.contains(".")) {
			return findAttributes(selector);
		} else {
			return findNodes(selector);
		}
	}

	// New batch operation methods

	/**
	 * Performs a batch operation on a list of nodes.
	 * 
	 * @param nodes     The list of nodes to operate on.
	 * @param operation The operation to perform on each node.
	 * @return The Graph instance for method chaining.
	 */
	public Graph eachNode(ArrayList<Node> nodes, Consumer<Node> operation) {
		nodes.forEach(operation);
		return this;
	}

	/**
	 * Performs a batch operation on a list of attributes.
	 * 
	 * @param attributes The list of attributes to operate on.
	 * @param operation  The operation to perform on each attribute.
	 * @return The Graph instance for method chaining.
	 */
	public Graph eachAttribute(ArrayList<Attribute> attributes, Consumer<Attribute> operation) {
		attributes.forEach(operation);
		return this;
	}

	/**
	 * Filters a list of nodes based on a predicate.
	 * 
	 * @param nodes     The list of nodes to filter.
	 * @param predicate The predicate to apply for filtering.
	 * @return A new list of nodes that satisfy the predicate.
	 */
	public ArrayList<Node> filterNodes(ArrayList<Node> nodes, Predicate<Node> predicate) {
		return nodes.stream().filter(predicate).collect(Collectors.toCollection(ArrayList::new));
	}

	/**
	 * Filters a list of attributes based on a predicate.
	 * 
	 * @param attributes The list of attributes to filter.
	 * @param predicate  The predicate to apply for filtering.
	 * @return A new list of attributes that satisfy the predicate.
	 */
	public ArrayList<Attribute> filterAttributes(ArrayList<Attribute> attributes, Predicate<Attribute> predicate) {
		return attributes.stream().filter(predicate).collect(Collectors.toCollection(ArrayList::new));
	}

	public void stop() {
		for (Display d : createdDisplays) {
			if (d != null) {
				d.destroy();
			}
		}

		createdDisplays.clear();
		// TODO Auto-generated method stub
		isRunning = false;
	}

	public void addVideo(Video value2) {
		// TODO Auto-generated method stub
		Video vid = (Video) value2;
		if (vid.ownerGraph == null && createdVideos.contains(vid) == false) {
			createdVideos.add(vid);
			vid.ownerGraph = this;
		}
	}

	/**
	 * Returns a well-formatted string summary of the entire graph including all
	 * nodes, their properties, attributes, and connections.
	 * 
	 * @return A formatted string overview of the graph
	 */
	public String getSummary() {
		StringBuilder summary = new StringBuilder();

		for (Node node : nodeList) {
			if (!summary.isEmpty()) summary.append("***\n");

			// Basic node information
			summary.append(getNodeTypeDisplayName(node)).append(" (ID: ").append(node.getID()).append(")\n");
			summary.append("Type: ").append(node.getClass().getName()).append("\n");
			summary.append("Description: ").append(node.getNodeDescription()).append("\n");

			// Add label/title from properties if available
			if (node.properties.has("label")) {
				summary.append("Label: \"").append(node.properties.getString("label")).append("\"\n");
			}
			if (node.properties.has("title")) {
				summary.append("Title: \"").append(node.properties.getString("title")).append("\"\n");
			}

			// Position information
			if (node.properties.has("x") && node.properties.has("y")) {
				summary.append("Position: (").append(String.format("%.2f", node.properties.getDouble("x"))).append(", ")
						.append(String.format("%.2f", node.properties.getDouble("y"))).append(")\n");
			}

			// Additional properties specific to certain node types
			if (node.properties.has("type")) {
				summary.append("Data Type: ").append(node.properties.getString("type")).append("\n");
			}
			if (node.properties.has("origin")) {
				summary.append("Source: ").append(node.properties.getString("origin")).append("\n");
			}
			if (node.properties.has("script")) {
				summary.append("Script: ").append(truncateString(node.properties.getString("script"), 100))
						.append("\n");
			}

			// Categorize and list attributes
			ArrayList<Attribute> inputs = new ArrayList<>();
			ArrayList<Attribute> outputs = new ArrayList<>();

			for (Attribute attr : node.getAttributes()) {
				if (attr.isInput()) {
					inputs.add(attr);
				} else {
					outputs.add(attr);
				}
			}

			// List inputs
			if (!inputs.isEmpty()) {
				summary.append("Inputs:\n");
				for (Attribute attr : inputs) {
					summary.append("  ").append(attr.label).append(" (").append(getSimpleTypeName(attr.getType()))
							.append(", ").append(attr.required ? "required" : "optional").append(")");

					// Connection information
					if (attr.getConnected() != null) {
						summary.append(" - connected to Node ").append(attr.getConnected().parent.getID())
								.append("'s \"").append(attr.getConnected().label).append("\" output");
					}

					// Options information
					if (attr.options != null && !attr.options.isEmpty()) {
						summary.append(" - options: ").append(attr.options.replace("\n", ", "));
					}

					summary.append("\n");
				}
			}

			// List outputs
			if (!outputs.isEmpty()) {
				summary.append("Outputs:\n");
				for (Attribute attr : outputs) {
					summary.append("  ").append(attr.label).append(" (").append(getSimpleTypeName(attr.getType()))
							.append(", ").append(attr.required ? "required" : "optional").append(")");

					Object outputValue = attr.getValue();
					if (outputValue != null) {
						if (node instanceof EnvironmentVariableNode == false) {
							summary.append(" - value: ").append(formatAttributeValue(outputValue));
						} else {
							summary.append(" - value: ").append(node.getAttributeValueAs("variableName", String.class));
//							System.out.println(node.getAttributeValueAs("variableName", String.class));
						}
					}
					summary.append("\n");
				}
			}

			// Quick settings and other properties
			ArrayList<String> quickSettings = new ArrayList<>();
			ArrayList<String> otherProperties = new ArrayList<>();

			for (String key : node.properties.keySet()) {
				if (key.startsWith("quick_")) {
					String settingName = key.substring(6); // Remove "quick_" prefix
					if (node.getAttribute(settingName) != null
							&& node.getAttribute(settingName).getConnected() != null) {
						continue;
					}
					Object value = node.properties.get(key);
					if (value instanceof Boolean && (Boolean) value) {
						quickSettings.add(settingName + " enabled");
					} else if (value instanceof String && !((String) value).isEmpty()) {
						quickSettings.add(settingName + " set to \"" + value.toString().replace("\n", "\\n")
								.replace("\"", "\\\"").replace("\t", "    ").replace("\\r", "") + "\"");
					} else if (!(value instanceof String)) {
						quickSettings.add(settingName + " set to " + value);
					}
				} else if (!isBasicProperty(key)) {
					Object value = node.properties.get(key);
					if (value instanceof String) {
						otherProperties.add(key + ": \"" + truncateString((String) value, 50) + "\"");
					} else {
						otherProperties.add(key + ": " + value);
					}
				}
			}

			// Display properties
			if (!otherProperties.isEmpty()) {
				summary.append("Properties: ").append(String.join(", ", otherProperties)).append("\n");
			}

			if (!quickSettings.isEmpty()) {
				summary.append("Quick Settings: ").append(String.join(", ", quickSettings)).append("\n");
			}
		}

		return summary.toString();
	}

	/**
	 * Helper method to get a display-friendly name for the node type
	 */
	private String getNodeTypeDisplayName(Node node) {
		String className = node.getClass().getSimpleName();

		// Convert CamelCase to readable format
		StringBuilder result = new StringBuilder();
		for (int i = 0; i < className.length(); i++) {
			char c = className.charAt(i);
			if (i > 0 && Character.isUpperCase(c)) {
				result.append(" ");
			}
			result.append(c);
		}

		return result.toString();
	}

	/**
	 * Helper method to get simple type names without package prefixes
	 */
	private String getSimpleTypeName(Class<?> type) {
		if (type == null)
			return "Unknown";

		String typeName = type.getSimpleName();
		if (typeName.isEmpty()) {
			typeName = type.getName();
			if (typeName.startsWith("[L")) {
				// Handle array types like [Ljava.lang.String;
				typeName = typeName.substring(2, typeName.length() - 1);
				int lastDot = typeName.lastIndexOf('.');
				if (lastDot >= 0) {
					typeName = typeName.substring(lastDot + 1);
				}
				typeName += " array";
			}
		}

		// Common type mappings
		switch (typeName) {
		case "String":
			return "String";
		case "Boolean":
			return "Boolean";
		case "Integer":
			return "Integer";
		case "Double":
			return "Double";
		case "Object":
			return "Object";
		case "JSONObject":
			return "JSON Object";
		case "JSONArray":
			return "JSON Array";
		case "BufferedImage":
			return "Image";
		default:
			return typeName;
		}
	}

	/**
	 * Helper method to check if a property key is a basic/standard property
	 */
	private boolean isBasicProperty(String key) {
		return key.equals("x") || key.equals("y") || key.equals("label") || key.equals("title") || key.equals("type")
				|| key.equals("origin") || key.equals("script") || key.startsWith("quick_");
	}

	/**
	 * Helper method to truncate long strings for display
	 */
	private String truncateString(String str, int maxLength) {
		if (str == null)
			return "";
		if (str.length() <= maxLength)
			return str;
		return str.substring(0, maxLength) + "...";
	}

	/**
	 * Formats an attribute value for concise display in summaries.
	 */
	private String formatAttributeValue(Object value) {
		if (value == null) {
			return "null";
		}
		try {
			if (value instanceof String) {
				return '"' + truncateString((String) value, 250) + '"';
			}
			if (value instanceof Number || value instanceof Boolean) {
				return String.valueOf(value);
			}
			if (value instanceof BufferedImage) {
				BufferedImage img = (BufferedImage) value;
				return "Image " + img.getWidth() + "x" + img.getHeight();
			}
			if (value instanceof org.json.JSONObject || value instanceof org.json.JSONArray) {
				return truncateString(value.toString(), 250);
			}
			if (value.getClass().isArray()) {
				return value.getClass().getComponentType().getSimpleName() + "[]";
			}
			if (value instanceof java.util.Collection<?>) {
				return "Collection(size=" + ((java.util.Collection<?>) value).size() + ")";
			}
			if (value instanceof java.util.Map<?, ?>) {
				return "Map(size=" + ((java.util.Map<?, ?>) value).size() + ")";
			}
			return String.valueOf(value);
		} catch (Exception e) {
			return "<unrepresentable>";
		}
	}

	/**
	 * Returns a simplified summary of the graph focusing only on node types,
	 * inputs, outputs, types, labels, and connections without detailed properties.
	 * 
	 * @return A formatted string overview of the graph structure
	 */
	public String getSimpleSummary() {
		StringBuilder summary = new StringBuilder();

		for (Node node : nodeList) {
			if (!summary.isEmpty()) summary.append("***\n");

			// Basic node information
			summary.append(getNodeTypeDisplayName(node)).append(" (ID: ").append(node.getID()).append(")\n");

			// Add label/title from properties if available
			if (node.properties.has("label")) {
				summary.append("Label: \"").append(node.properties.getString("label")).append("\"\n");
			}
			// Ensure ModuleInputNode and ModuleOutputNode always show their label
			else if (node instanceof com.loom.graph.nodes.ModuleInputNode) {
				String label = ((com.loom.graph.nodes.ModuleInputNode) node).label;
				if (label != null && !label.isEmpty()) {
					summary.append("Label: \"").append(label).append("\"\n");
				}
			} else if (node instanceof com.loom.graph.nodes.ModuleOutputNode) {
				String label = ((com.loom.graph.nodes.ModuleOutputNode) node).label;
				if (label != null && !label.isEmpty()) {
					summary.append("Label: \"").append(label).append("\"\n");
				}
			}

			// Add label/title from properties if available
			if (node.properties.has("title")) {
				summary.append("Title: \"").append(node.properties.getString("title")).append("\"\n");
			}

			// Add origin file information for ModuleNodes
			if (node instanceof com.loom.graph.nodes.ModuleNode) {
				if (node.properties.has("origin")) {
					summary.append("Origin: \"").append(node.properties.getString("origin")).append("\"\n");
				}
			}

			// Categorize and list attributes
			ArrayList<Attribute> inputs = new ArrayList<>();
			ArrayList<Attribute> outputs = new ArrayList<>();

			for (Attribute attr : node.getAttributes()) {
				if (attr.isInput()) {
					inputs.add(attr);
				} else {
					outputs.add(attr);
				}
			}

			// List inputs
			if (!inputs.isEmpty()) {
				summary.append("Inputs:\n");
				for (Attribute attr : inputs) {
					summary.append("  ").append(attr.label).append(" (").append(getSimpleTypeName(attr.getType()))
							.append(", ").append(attr.required ? "required" : "optional").append(")");

					// Connection information
					if (attr.getConnected() != null) {
						summary.append(" - connected to Node ").append(attr.getConnected().parent.getID())
								.append("'s \"").append(attr.getConnected().label).append("\" output");
					} else {
						// Quick value information (only if not connected)
						String quickKey = "quick_" + attr.label;
						if (node.properties.has(quickKey)) {
							Object quickValue = node.properties.get(quickKey);
							if (quickValue instanceof String && !((String) quickValue).isEmpty()) {
								summary.append(" - quick value: \"").append(truncateString((String) quickValue, 250))
										.append("\"");
							} else if (quickValue instanceof Boolean) {
								summary.append(" - quick value: ").append(quickValue);
							} else if (quickValue != null) {
								summary.append(" - quick value: ").append(quickValue);
							}
						}
					}

					// Options information
					if (attr.options != null && !attr.options.isEmpty()) {
						summary.append(" - options: ").append(attr.options.replace("\n", ", "));
					}

					summary.append("\n");
				}
			}

			// List outputs
			if (!outputs.isEmpty()) {
				summary.append("Outputs:\n");
				for (Attribute attr : outputs) {
					summary.append("  ").append(attr.label).append(" (").append(getSimpleTypeName(attr.getType()))
							.append(", ").append(attr.required ? "required" : "optional").append(")\n");
				}
			}
		}

		return summary.toString();
	}
}
