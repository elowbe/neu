package com.loom.graph;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.NodeLoader;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;
import com.loom.graph.nodes.ComfyuiWorkflowNode;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.ModuleOutputNode;

public abstract class Node {
	private ArrayList<Attribute> attributes = new ArrayList<Attribute>();
	private int ID;
	private Graph graph;
	private volatile Object executionRoute;
	private static final ThreadLocal<Integer> SCOPED_RESET_DEPTH = ThreadLocal.withInitial(() -> 0);
	public JSONObject properties = new JSONObject();
	public volatile boolean complete, calculating, async;
	public String category = "NONE";
	/** Human-readable purpose of this node, intended for graph summaries and AI tooling. */
	public String nodeDescription = "";
	public long executionTime, startTime;
	public volatile boolean locked;

	public Node(Graph graph) {
		ID = graph.getID();
		this.setGraph(graph);
		graph.addNode(this);
		addAttribute(new Attribute(this, Boolean.class, "enabled", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "enabled_", IOState.OUTPUT, true));
		getAttribute("enabled").setValue(true);
		addAttribute(new Attribute(this, Object.class, "sync", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "_sync", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "error", IOState.OUTPUT, false));

	}

	/** Search aliases from this node's {@link NodeAliases} annotation; empty when it has none. */
	public String[] getNodeAliases() {
		return aliasesOf(getClass());
	}

	/** The {@link NodeAliases} declared on a node class, without creating the node; empty when none. */
	public static String[] aliasesOf(Class<?> nodeClass) {
		NodeAliases aliases = nodeClass == null ? null : nodeClass.getAnnotation(NodeAliases.class);
		return aliases == null ? new String[0] : aliases.value().clone();
	}

	/**
	 * Returns the explicit node description when supplied, or a useful legacy
	 * fallback based on this node's type and terminals.
	 */
	public String getNodeDescription() {
		if (nodeDescription != null && !nodeDescription.isBlank()) {
			return nodeDescription.trim();
		}
		String typeName = getClass().getSimpleName().replaceAll("(?<!^)([A-Z])", " $1")
				.replaceAll("\\s+Node$", "").trim();
		StringBuilder description = new StringBuilder("Performs the ").append(typeName)
				.append(" operation");
		ArrayList<String> inputs = new ArrayList<>();
		ArrayList<String> outputs = new ArrayList<>();
		for (Attribute attribute : getAttributes()) {
			if (attribute.label.equals("enabled") || attribute.label.equals("enabled_")
					|| attribute.label.equals("sync") || attribute.label.equals("_sync")
					|| attribute.label.equals("error")) continue;
			(attribute.isInput() ? inputs : outputs).add(attribute.label);
		}
		if (!inputs.isEmpty()) description.append(" using input(s): ").append(String.join(", ", inputs));
		if (!outputs.isEmpty()) description.append("; it produces output(s): ").append(String.join(", ", outputs));
		return description.append('.').toString();
	}

	public class TypeConverter {
		/**
		 * Converts a value to boolean using smart inference rules: - Boolean: direct
		 * return - String: empty/null = false, "true"/any content = true - Number: 0 =
		 * false, any other = true
		 */
		@SuppressWarnings("unchecked")
		private static <T> T toBoolean(Object value, Class<T> targetClass) {
			if (value == null)
				return targetClass.cast(Boolean.FALSE);

			if (value instanceof Boolean) {
				return targetClass.cast(value);
			}

			if (value instanceof String) {
				String strValue = (String) value;
				return targetClass.cast(Boolean.valueOf(!strValue.trim().isEmpty()));
			}

			if (value instanceof Number) {
				return targetClass.cast(((Number) value).doubleValue() != 0);
			}

			// For all other types, presence indicates true
			return targetClass.cast(Boolean.TRUE);
		}

		/**
		 * Converts a value to a number using smart inference rules: - Number: direct
		 * return after type conversion - String: parse as number, empty/invalid = 0 -
		 * Boolean: true = 1, false = 0
		 */
		@SuppressWarnings("unchecked")
		private static <T> T toNumber(Object value, Class<T> targetClass) {
			if (value == null)
				return null;

			Number result = 0;

			if (value instanceof Number) {
				result = (Number) value;
			} else if (value instanceof String) {
				String strValue = ((String) value).trim();
				try {
					if (strValue.contains(".")) {
						result = Double.parseDouble(strValue);
					} else {
						result = Long.parseLong(strValue);
					}
				} catch (NumberFormatException e) {
					result = 0;
				}
			} else if (value instanceof Boolean) {
				result = ((Boolean) value) ? 1 : 0;
			}

			// Convert to target number type
			if (targetClass == Integer.class) {
				return targetClass.cast(result.intValue());
			} else if (targetClass == Long.class) {
				return targetClass.cast(result.longValue());
			} else if (targetClass == Double.class) {
				return targetClass.cast(result.doubleValue());
			} else if (targetClass == Float.class) {
				return targetClass.cast(result.floatValue());
			}

			return targetClass.cast(result);
		}

		/**
		 * Converts a value to string using smart inference rules: - String: direct
		 * return - null: returns empty string - Other: toString()
		 */
		@SuppressWarnings("unchecked")
		private static <T> T toString(Object value, Class<T> targetClass) {
			if (value == null)
				return targetClass.cast("");
			return targetClass.cast(value.toString());
		}

		/**
		 * Converts a value to enum using smart inference rules: - Enum: direct return
		 * if matching type - String: case-insensitive match - Number: ordinal value
		 */
		@SuppressWarnings("unchecked")
		private static <T> T toEnum(Object value, Class<T> targetClass) {
			if (value == null)
				return null;
			if (targetClass.isInstance(value))
				return targetClass.cast(value);

			if (targetClass.isEnum()) {
				if (value instanceof String) {
					String strValue = ((String) value).trim().toUpperCase();
					for (Object enumConstant : targetClass.getEnumConstants()) {
						if (enumConstant.toString().toUpperCase().equals(strValue)) {
							return targetClass.cast(enumConstant);
						}
					}
				} else if (value instanceof Number) {
					int ordinal = ((Number) value).intValue();
					Object[] enumConstants = targetClass.getEnumConstants();
					if (ordinal >= 0 && ordinal < enumConstants.length) {
						return targetClass.cast(enumConstants[ordinal]);
					}
				}
			}
			return null;
		}
	}

	/**
	 * Safely retrieves and casts an attribute value to the specified type with
	 * smart type inference.
	 *
	 * @param <T>           The target type to cast the attribute value to
	 * @param attributeName The name of the attribute to retrieve
	 * @param targetClass   The Class object representing the expected type
	 * @return The attribute value cast to type T, or null if conversion not
	 *         possible
	 */
	public <T> T getAttributeValueAs(String attributeName, Class<T> targetClass) {
		Object value = getAttribute(attributeName).getValue();

		if (targetClass.isInstance(value)) {
			return targetClass.cast(value);
		}

		// Apply smart type conversion based on target type
		if (Boolean.class == targetClass) {
			return TypeConverter.toBoolean(value, targetClass);
		}

		if (Number.class.isAssignableFrom(targetClass)) {
			return TypeConverter.toNumber(value, targetClass);
		}

		if (String.class == targetClass) {
			return TypeConverter.toString(value, targetClass);
		}

		if (targetClass.isEnum()) {
			return TypeConverter.toEnum(value, targetClass);
		}

		// If no conversion rule matches, return null
		return null;
	}

	/** Release resources held beyond a single run when this node leaves its graph. */
	public void onRemoved() {
	}

	public void onGraphReset() {

	}

	public void setAttributeValue(String attributeName, Object value) {
		Attribute attr = getAttribute(attributeName);

		if (attr != null) {
			attr.setValue(value);
		}
	}

	public void transfer(Graph newGraph) {
		getGraph().removeNode(getID());
		setGraph(newGraph);
	}

	public double getX() {
		if (properties.has("x")) {
			return properties.getDouble("x");
		}
		return 0;
	}

	public double getY() {
		if (properties.has("y")) {
			return properties.getDouble("y");
		}
		return 0;
	}

	public boolean isEnabled() {
		Object val = getAttribute("enabled").getValue();
		if (val instanceof Boolean) {
			return (boolean) val;
		}
		if (val instanceof String) {
			String s = val.toString();
			return s.isEmpty() == false;
		}
		return val != null;
	}

	public int getID() {
		return ID;
	}

	public ArrayList<Attribute> getAttributes() {
		return attributes;
	}

	public void addAttribute(Attribute attr) {
		Attribute old = getAttribute(attr.label);
		if (old != null) {
			attributes.remove(old);
		}
		attributes.add(attr);
	}

	public void reset() {
		resetBaseState();
	}

	private void resetBaseState() {
		executionTime = 0;
		startTime = 0;
		calculating = false;
		complete = false;
		for (Attribute a : attributes) {
			a.reset();
		}
		if (!isScopedReset()) {
			executionRoute = null;
		}
	}

	public boolean hasAttribute(String label) {
		for (int i = 0; i < attributes.size(); i++) {
			Attribute attr = attributes.get(i);
			if (attr.label.equals(label)) {
				return true;
			}
		}
		return false;
	}

	public void setInputs() {
		for (int i = 0; i < attributes.size(); i++) {
			Attribute attr = attributes.get(i);
			if (attr.isOutput())
				continue;
			if (attr.label.equals("sync"))
				continue;
			if (properties.has("quick_" + attr.label) && attr.getConnected() == null) {
				attr.setValue(properties.get("quick_" + attr.label));
				
			}
		}
	}

	public boolean isReady() {
		if (locked) {
			return false;
		}
		for (int i = 0; i < attributes.size(); i++) {
			Attribute attr = attributes.get(i);
			if (attr.isOutput())
				continue;
			if (attr.label.equals("sync") && attr.getConnected() != null && attr.getValue() == null)
				return false;
			if (attr.getValue() == null
					&& (attr.required || (attr.label.equals("sync") && attr.getConnected() != null))) {
				return false;
			}
			if (attr.required == false && attr.getConnected() != null && attr.getValue() == null) {
				return false;
			}
		}
		return true;
	}

	public boolean isValid() {

		return getInvalidAttributes().size() == 0;
	}

	public boolean isAttributeValid(Attribute attr) {
		if (attr.isOutput())
			return true;
		if (properties.has("quick_" + attr.label) && attr.getConnected() == null) {
			return true;
		}
		if (attr.required && attr.getValue() == null && attr.getConnected() == null) {
			return false;
		}
		return true;
	}

	public ArrayList<Attribute> getInvalidAttributes() {
		ArrayList<Attribute> array = new ArrayList<Attribute>();
		for (int i = 0; i < attributes.size(); i++) {
			Attribute attr = attributes.get(i);
			if (isAttributeValid(attr) == false) {
				array.add(attr);
			}
		}
		return array;
	}

	public Attribute getAttribute(String label) {
		for (int i = 0; i < attributes.size(); i++) {
			Attribute attr = attributes.get(i);
			if (attr.label.equals(label)) {
				return attr;
			}
		}
		return null;
	}

	public Attribute setAttribute(String label, Object value) {
		for (int i = 0; i < attributes.size(); i++) {
			Attribute attr = attributes.get(i);
			if (attr.label.equals(label)) {
				attr.setValue(value);
				return attr;
			}
		}
		return null;
	}

	public abstract void execute();

	public JSONObject toJSON() {
		JSONObject obj = new JSONObject();
		obj.put("class", getClass().getName());
		obj.put("id", getID());
		JSONArray attr = new JSONArray();
		for (int i = 0; i < attributes.size(); i++) {
			attr.put(attributes.get(i).toJSON());
		}
		obj.put("attributes", attr);
		obj.put("properties", properties);
		return obj;
	}

	public void setID(int id) {
		this.ID = id;
	}

	public static Node fromJSON(Graph graph, JSONObject obj) {

		String className = obj.getString("class");
		try {
			Class<?> clazz = NodeLoader.findNodeClass(className);
			if (clazz == null) {
				System.err.println("Unavailable node class: " + className);
				return null;
			}

			Node node = null;
			JSONArray attrs = obj.getJSONArray("attributes");
			if (AutoComfyUIWorkflowNode.class.isAssignableFrom(clazz)) {
				JSONObject workflow = null;
				try {
					workflow = obj.getJSONObject("properties").getJSONObject("workflow");
				} catch (Exception e) {
					e.printStackTrace();
					return null;
				}
				if (clazz == AutoComfyUIWorkflowNode.class) {
					node = new AutoComfyUIWorkflowNode(graph, workflow,
							obj.getJSONObject("properties").optJSONObject("workflowObjectInfo"));
				} else {
					node = (AutoComfyUIWorkflowNode) clazz.getConstructor(Graph.class, JSONObject.class)
							.newInstance(graph, workflow);
				}

				for (int i = 0; i < attrs.length(); i++) {
					try {
						JSONObject attrObj = attrs.getJSONObject(i);
						Attribute attribute = Attribute.fromJSON(node, attrObj);
						node.getAttribute(attribute.label).setConnected(attrObj.getJSONObject("connected"));

					} catch (Exception e) {
						// e.printStackTrace();
					}
				}
			} else if (ModuleNode.class.isAssignableFrom(clazz)) {
				String graphJson;
				try {
					graphJson = obj.getJSONObject("properties").getString("graph");
				} catch (Exception e) {
					e.printStackTrace();
					return null;
				}
				try {
					node = (ModuleNode) clazz.getConstructor(Graph.class, String.class).newInstance(graph, graphJson);
				} catch (NoSuchMethodException e) {
					// Preserve compatibility with third-party ModuleNode subclasses that only
					// expose the original JSONObject constructor.
					node = (ModuleNode) clazz.getConstructor(Graph.class, JSONObject.class)
							.newInstance(graph, new JSONObject(graphJson));
				}
				for (int i = 0; i < attrs.length(); i++) {
					JSONObject attrObj = attrs.getJSONObject(i);
					Attribute attribute = Attribute.fromJSON(node, attrObj);
					if (attribute != null) {
						// Serialized pins carry wiring, not the built-in enabled default.
						if (attribute.isInput() && "enabled".equals(attribute.label)) attribute.setValue(true);
						node.addAttribute(attribute);
					}
				}
			} else if (ModuleInputNode.class.isAssignableFrom(clazz)) {
				node = (ModuleInputNode) clazz.getConstructor(Graph.class, String.class, Class.class).newInstance(graph,
						obj.getJSONObject("properties").getString("label"),
						LegacyTypeNames.forName(obj.getJSONObject("properties").getString("type")));

				for (int i = 0; i < attrs.length(); i++) {
					JSONObject attrObj = attrs.getJSONObject(i);
					Attribute attribute = node.getAttribute(attrObj.getString("label"));
					if (attrObj.has("connected")) {

						attribute.setConnected(attrObj.getJSONObject("connected"));
					}
					if (attrObj.has("options")) {
						attribute.options = attrObj.getString("options");
					}
					if (attrObj.has("optionSource")) {
						attribute.setOptionSource(attrObj.optString("optionSource", null));
					}
				}

			} else if (ModuleOutputNode.class.isAssignableFrom(clazz)) {

				node = (ModuleOutputNode) clazz.getConstructor(Graph.class, String.class, Class.class).newInstance(
						graph, obj.getJSONObject("properties").getString("label"),
						LegacyTypeNames.forName(obj.getJSONObject("properties").getString("type")));
				for (int i = 0; i < attrs.length(); i++) {
					JSONObject attrObj = attrs.getJSONObject(i);
					if (attrObj.has("connected")) {
						Attribute attribute = node.getAttribute(attrObj.getString("label"));
						attribute.setConnected(attrObj.getJSONObject("connected"));
					}

				}
			} else {
				node = (Node) clazz.getConstructor(Graph.class).newInstance(graph);

				for (int i = 0; i < attrs.length(); i++) {
					JSONObject attrObj = attrs.getJSONObject(i);
					Attribute declaredAttribute = node.getAttribute(attrObj.getString("label"));
					Attribute attribute = Attribute.fromJSON(node, attrObj);
					// The serialized port records its wiring and type, not its constructor default.
					if (declaredAttribute != null && attribute.isInput()) {
						attribute.setValue(declaredAttribute.getValue());
					}
					// Older saved ComfyUI nodes declared selector inputs as text only.
					if (node instanceof ComfyuiWorkflowNode
							&& ("bypassNodes".equals(attribute.label) || "disableNodes".equals(attribute.label))) {
						attribute.setType(Object.class);
					}
					if (!attrObj.has("options") && declaredAttribute != null
							&& declaredAttribute.options != null) {
						attribute.options = declaredAttribute.options;
					}
					if (!attrObj.has("optionSource") && declaredAttribute != null
							&& declaredAttribute.getOptionSource() != null) {
						attribute.setOptionSource(declaredAttribute.getOptionSource());
					}
					node.addAttribute(attribute);
				}
			}
			node.ID = obj.getInt("id");
			if (obj.has("properties")) {
				JSONObject serializedProperties = obj.getJSONObject("properties");
				if (node instanceof ModuleNode) {
					// ModuleNode owns the nested definition. Retaining it here as well would
					// keep a second giant String alive for every imported module.
					JSONObject lightweightProperties = new JSONObject();
					for (String key : serializedProperties.keySet()) {
						if (!"graph".equals(key)) {
							lightweightProperties.put(key, serializedProperties.opt(key));
						}
					}
					node.properties = lightweightProperties;
				} else {
					node.properties = serializedProperties;
				}
			}
			graph.addNode(node);

			return node;
		} catch (ClassNotFoundException | InstantiationException | IllegalAccessException | IllegalArgumentException
				| InvocationTargetException | NoSuchMethodException | SecurityException e) {
			// Handle exception
			return null;
		}
	}

	public void destroy() {
		getGraph().removeNode(getID());
	}

	public Graph getGraph() {
		return graph;
	}

	public void setGraph(Graph graph) {
		this.graph = graph;
	}

	public ArrayList<Node> getAllAncestors() {
		Set<Node> ancestors = new HashSet<>();
		getAllAncestorsRecursive(this, ancestors);
		return new ArrayList<>(ancestors);
	}

	private void getAllAncestorsRecursive(Node node, Set<Node> ancestors) {
		for (Attribute attr : node.getAttributes()) {
			if (attr.isInput() && attr.getConnected() != null) {
				Node parent = attr.getConnected().parent;
				if (ancestors.add(parent)) {
					getAllAncestorsRecursive(parent, ancestors);
				}
			}
		}
	}

	public ArrayList<Node> getAllDescendants() {
		Set<Node> descendants = new HashSet<>();
		getAllDescendantsRecursive(this, descendants);
		return new ArrayList<>(descendants);
	}

	/**
	 * Returns the route label currently assigned by a scoped graph producer such
	 * as {@code HttpServerNode}. A route label makes attribute values and change
	 * tracking independent for graph branches that execute concurrently.
	 */
	public Object getExecutionRoute() {
		return executionRoute;
	}

	public void setExecutionRoute(Object executionRoute) {
		this.executionRoute = executionRoute;
	}

	/**
	 * Restricts descendant operations to the node's current execution route. This
	 * prevents repeatable nodes in one HTTP route from resetting a sibling route.
	 */
	protected ArrayList<Node> getExecutionRouteDescendants() {
		ArrayList<Node> descendants = getAllDescendants();
		Object route = executionRoute;
		if (route != null) {
			descendants.removeIf(node -> !Objects.equals(route, node.getExecutionRoute()));
		}
		return descendants;
	}

	private void getAllDescendantsRecursive(Node node, Set<Node> descendants) {
		for (Attribute attr : node.getAttributes()) {
			if (attr.isOutput()) {
				ArrayList<Attribute> connected = node.getGraph().getAllConnected(attr);

				for (Attribute connectedAttr : connected) {
					Node child = connectedAttr.parent;
					if (descendants.add(child)) {
						getAllDescendantsRecursive(child, descendants);
					}
				}
			}
		}
	}

	public static void resetNodes(ArrayList<Node> nodes) {
		for (Node node : nodes) {
			node.reset();
		}
	}

	/**
	 * Resets only the supplied nodes. Repeatable nodes use the scoped marker to
	 * avoid recursively resetting branches outside the caller's route.
	 */
	public static void resetNodesScoped(Iterable<Node> nodes) {
		runScopedReset(() -> {
			for (Node node : nodes) {
				node.reset();
			}
		});
	}

	protected final void resetSelfScoped() {
		runScopedReset(this::resetBaseState);
	}

	private static void runScopedReset(Runnable resetAction) {
		SCOPED_RESET_DEPTH.set(SCOPED_RESET_DEPTH.get() + 1);
		try {
			resetAction.run();
		} finally {
			int depth = SCOPED_RESET_DEPTH.get() - 1;
			if (depth == 0) {
				SCOPED_RESET_DEPTH.remove();
			} else {
				SCOPED_RESET_DEPTH.set(depth);
			}
		}
	}

	protected static boolean isScopedReset() {
		return SCOPED_RESET_DEPTH.get() > 0;
	}

	public ArrayList<Attribute> findChangedInputs() {
		ArrayList<Attribute> subset = new ArrayList<Attribute>();
		for (int i = 0; i < attributes.size(); i++) {
			Attribute attr = attributes.get(i);
			if (attr.isInput() && attr.getConnected() != null && attr.wasChanged()) {
				subset.add(attr);
			}
		}
		return subset;
	}
	
	public ArrayList<Attribute> resetChangedInputs() {
		ArrayList<Attribute> subset = new ArrayList<Attribute>();
		for (int i = 0; i < attributes.size(); i++) {
			Attribute attr = attributes.get(i);
			attr.setLastValue(attr.getValue());
		}
		return subset;
	}
	
	
}
