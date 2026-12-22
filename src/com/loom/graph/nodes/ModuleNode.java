package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.HashMap;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.LegacyTypeNames;
import com.loom.graph.Node;

/**
 * A graph-backed node whose implementation graph is loaded only when it is
 * actually executed or opened for editing.
 *
 * <p>Module graphs are stored as JSON strings inside their parent graph. Eagerly
 * parsing every nested string used to turn a large module tree into several
 * complete live graphs during editor load. The old {@code original} field then
 * cloned every one of those graphs a second time. Keeping the immutable module
 * definition here and hydrating it on demand avoids both multipliers.</p>
 */
public class ModuleNode extends Node {
    {
        nodeDescription = "Loads and executes a nested Loom graph as one node, exposing its named ModuleInput/ModuleOutput endpoints as dynamic terminals and sharing the parent run context. Propagates completed results and graph-owned UI resources.";
    }

	private volatile Graph moduleGraph;
	private JSONObject moduleDefinition;
	private String serializedModuleDefinition;
	private volatile boolean definitionFingerprintKnown;
	private volatile long definitionFingerprint;
	private volatile boolean semanticFingerprintKnown;
	private volatile long semanticFingerprint;

	public ArrayList<ModuleInputNode> inputNodes;
	public ArrayList<ModuleOutputNode> outputNodes;
	private HashMap<ModuleInputNode, Attribute> inputAttributes;
	private HashMap<ModuleOutputNode, Attribute> outputAttributes;

	public ModuleNode(Graph graph) {
		this(graph, new JSONObject().put("nodes", new JSONArray()));
	}

	/** Creates a module from an already parsed standalone .neu graph. */
	public ModuleNode(Graph graph, JSONObject moduleDefinition) {
		super(graph);
		initializeCollections();
		this.moduleDefinition = moduleDefinition == null
				? new JSONObject().put("nodes", new JSONArray())
				: moduleDefinition;
		configureInterfaceFromDefinition(this.moduleDefinition);
	}

	/**
	 * Creates an imported module while preserving the file's original JSON String.
	 * The parsed object is used only to discover public inputs/outputs and can then
	 * be collected instead of being retained alongside an equivalent String.
	 */
	public ModuleNode(Graph graph, JSONObject moduleDefinition, String serializedModuleDefinition) {
		super(graph);
		initializeCollections();
		JSONObject definition = moduleDefinition == null
				? new JSONObject().put("nodes", new JSONArray())
				: moduleDefinition;
		configureInterfaceFromDefinition(definition);
		this.serializedModuleDefinition = serializedModuleDefinition == null
				? definition.toString()
				: serializedModuleDefinition;
	}

	/**
	 * Creates a module loaded from a parent .neu file. The parent node already
	 * contains the module's public attributes, so the potentially huge nested
	 * graph string can stay completely unparsed while it merely exists in Neu.
	 */
	public ModuleNode(Graph graph, String serializedModuleDefinition) {
		super(graph);
		initializeCollections();
		this.serializedModuleDefinition = serializedModuleDefinition == null
				? "{\"nodes\":[]}"
				: serializedModuleDefinition;
	}

	private void initializeCollections() {
		inputNodes = new ArrayList<>();
		outputNodes = new ArrayList<>();
		inputAttributes = new HashMap<>();
		outputAttributes = new HashMap<>();
	}

	@Override
	public void addAttribute(Attribute attr) {
		if (isPublicModuleInput(attr)) {
			// ModuleInputNode.value is optional. Keep the public terminal optional too,
			// including when an older saved ModuleNode restores it as required.
			attr.required = false;
		}
		super.addAttribute(attr);
	}

	private static boolean isPublicModuleInput(Attribute attr) {
		return attr != null && attr.isInput()
				&& !"enabled".equals(attr.label)
				&& !"sync".equals(attr.label);
	}

	private void configureInterfaceFromDefinition(JSONObject definition) {
		JSONArray nodes = definition == null ? null : definition.optJSONArray("nodes");
		if (nodes == null) {
			return;
		}
		for (int i = 0; i < nodes.length(); i++) {
			JSONObject node = nodes.optJSONObject(i);
			if (node == null) {
				continue;
			}
			String className = node.optString("class", "");
			if (isSerializedClass(className, ModuleInputNode.class)) {
				addInputFromDefinition(node);
			} else if (isSerializedClass(className, ModuleOutputNode.class)) {
				addOutputFromDefinition(node);
			}
		}
	}

	private static boolean isSerializedClass(String className, Class<?> expectedClass) {
		return expectedClass.getName().equals(className)
				|| expectedClass.getSimpleName().equals(className)
				|| className.endsWith("." + expectedClass.getSimpleName());
	}

	private void addInputFromDefinition(JSONObject node) {
		JSONObject props = node.optJSONObject("properties");
		if (props == null) {
			return;
		}
		String label = props.optString("label", "");
		Class<?> type = resolveType(props.optString("type", Object.class.getName()));
		Attribute attr = new Attribute(this, type, label, IOState.INPUT, false);
		JSONObject valueAttribute = findSerializedAttribute(node, "value");
		copyChoices(valueAttribute, attr);

		if (props.has("quick_value")) {
			Object value = props.opt("quick_value");
			properties.put("quick_" + label, value);
			attr.setValue(value == JSONObject.NULL ? null : value);
		}
		if (props.has("quick_options")) {
			properties.put("quick_options_" + label, props.opt("quick_options"));
		}
		addAttribute(attr);
	}

	private void addOutputFromDefinition(JSONObject node) {
		JSONObject props = node.optJSONObject("properties");
		if (props == null) {
			return;
		}
		String label = props.optString("label", "");
		Class<?> type = resolveType(props.optString("type", Object.class.getName()));
		addAttribute(new Attribute(this, type, label, IOState.OUTPUT, true));
	}

	private static JSONObject findSerializedAttribute(JSONObject node, String label) {
		JSONArray attributes = node.optJSONArray("attributes");
		if (attributes == null) {
			return null;
		}
		for (int i = 0; i < attributes.length(); i++) {
			JSONObject attr = attributes.optJSONObject(i);
			if (attr != null && label.equals(attr.optString("label"))) {
				return attr;
			}
		}
		return null;
	}

	private static void copyChoices(JSONObject source, Attribute destination) {
		if (source == null) {
			return;
		}
		if (source.has("options")) {
			destination.options = source.optString("options", null);
		}
		if (source.has("optionSource")) {
			destination.setOptionSource(source.optString("optionSource", null));
		}
	}

	private static Class<?> resolveType(String className) {
		try {
			return LegacyTypeNames.forName(className);
		} catch (ClassNotFoundException e) {
			System.err.println("Module interface references unknown type '" + className + "'; using Object.");
			return Object.class;
		}
	}

	/** Associates the public module attributes with their lazily-created nodes. */
	private void bindLoadedInterface(Graph loadedGraph) {
		bindLoadedInterface(loadedGraph, false);
	}

	/**
	 * Associates the public module attributes with the loaded graph's endpoints.
	 * When {@code syncInterface} is set (reloading from the origin file), the
	 * graph is authoritative: changed types are applied in place, new inputs
	 * receive the endpoint's default value, and terminals whose endpoint no
	 * longer exists are disconnected and removed.
	 */
	private void bindLoadedInterface(Graph loadedGraph, boolean syncInterface) {
		inputNodes.clear();
		outputNodes.clear();
		inputAttributes.clear();
		outputAttributes.clear();

		for (Node node : loadedGraph.getNodeList()) {
			if (node instanceof ModuleInputNode input) {
				Attribute outer = getAttribute(input.label);
				if (outer != null && !outer.isInput()) {
					if (syncInterface) {
						removeInterfaceAttribute(outer);
					}
					outer = null;
				}
				if (outer == null) {
					outer = new Attribute(this, input.type, input.label, IOState.INPUT, false);
					copyChoicesFromLoadedInput(input, outer);
					addAttribute(outer);
					applyLoadedDefault(input, outer);
				} else if (syncInterface) {
					boolean typeChanged = outer.getType() != input.type;
					outer.setType(input.type);
					copyChoicesFromLoadedInput(input, outer);
					if (typeChanged) {
						applyLoadedDefault(input, outer);
					}
				}
				inputNodes.add(input);
				inputAttributes.put(input, outer);
			} else if (node instanceof ModuleOutputNode output) {
				Attribute outer = getAttribute(output.label);
				if (outer != null && !outer.isOutput()) {
					if (syncInterface) {
						removeInterfaceAttribute(outer);
					}
					outer = null;
				}
				if (outer == null) {
					outer = new Attribute(this, output.type, output.label, IOState.OUTPUT, true);
					addAttribute(outer);
				} else if (syncInterface) {
					outer.setType(output.type);
				}
				outputNodes.add(output);
				outputAttributes.put(output, outer);
			}
		}

		if (syncInterface) {
			removeStaleInterfaceAttributes();
		}
	}

	private void removeStaleInterfaceAttributes() {
		for (Attribute attr : new ArrayList<>(getAttributes())) {
			if (isBuiltInAttribute(attr)) {
				continue;
			}
			if (!inputAttributes.containsValue(attr) && !outputAttributes.containsValue(attr)) {
				removeInterfaceAttribute(attr);
			}
		}
	}

	private void removeInterfaceAttribute(Attribute attr) {
		attr.disconnect();
		getAttributes().remove(attr);
		properties.remove("quick_" + attr.label);
		properties.remove("quick_options_" + attr.label);
	}

	private static boolean isBuiltInAttribute(Attribute attr) {
		switch (attr.label) {
		case "enabled":
		case "enabled_":
		case "sync":
		case "_sync":
		case "error":
			return true;
		default:
			return false;
		}
	}

	/** Copies a ModuleInputNode's default (its quick value) onto the public terminal. */
	private void applyLoadedDefault(ModuleInputNode input, Attribute outer) {
		if (input.properties.has("quick_value")) {
			Object value = input.properties.opt("quick_value");
			properties.put("quick_" + outer.label, value);
			outer.setValue(value == JSONObject.NULL ? null : value);
		} else {
			properties.remove("quick_" + outer.label);
			outer.setValue(null);
		}
		if (input.properties.has("quick_options")) {
			properties.put("quick_options_" + outer.label, input.properties.opt("quick_options"));
		} else {
			properties.remove("quick_options_" + outer.label);
		}
	}

	private static void copyChoicesFromLoadedInput(ModuleInputNode input, Attribute outer) {
		Attribute value = input.getAttribute("value");
		if (value != null) {
			outer.options = value.options;
			outer.setOptionSource(value.getOptionSource());
		}
	}

	@Override
	public void reset() {
		super.reset();
		resetModuleGraph();
	}

	/** Stops the nested graph and destroys the UI it created. */
	protected void resetModuleGraph() {
		Graph loaded = moduleGraph;
		if (loaded != null) {
			loaded.stop();
			loaded.reset();
		}
	}

	/** A fresh, independent graph built from this module's definition. */
	protected Graph newModuleGraphInstance() {
		return Graph.fromJSON(definitionForLoading());
	}

	@Override
	public void execute() {
		Graph loaded = getModuleGraph();
		for (ModuleInputNode input : inputNodes) {
			Attribute inputAttr = inputAttributes.get(input);
			input.properties.put("quick_value", inputAttr.getValue());
		}
		loaded.inheritRunContext(getGraph());
		loaded.resetNoDestroy();
		new Thread(() -> {
			try {
				loaded.execute();
			} finally {
				getGraph().createdDisplays.addAll(loaded.createdDisplays);
			}
		}).start();
		if (!outputAttributes.isEmpty()) {
			while (getGraph().isRunning && !loaded.isRunning) {
				Thread.onSpinWait();
			}
			while (getGraph().isRunning && loaded.isRunning) {
				try {
					Thread.sleep(10);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				}
				copyCompletedOutputs();
			}
			loaded.stop();
			copyAllOutputs();
		} else {
			unloadModuleGraph();
		}
	}

	public void liteExecute() {
		Graph loaded = getModuleGraph();
		for (ModuleInputNode input : inputNodes) {
			Attribute inputAttr = inputAttributes.get(input);
			input.properties.put("quick_value", inputAttr.getValue());
		}
		loaded.inheritRunContext(getGraph());
		loaded.resetNoDestroy();
		new Thread(() -> {
			try {
				loaded.execute();
			} finally {
				getGraph().createdDisplays.addAll(loaded.createdDisplays);
			}
		}).start();

		while (!loaded.isRunning) {
			Thread.onSpinWait();
		}
		while (loaded.isRunning) {
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
			copyCompletedOutputs();
		}
		copyAllOutputs();
	}

	/** Progress without hydrating an idle module. */
	public String modelProgress() {
		Graph loaded = moduleGraph;
		if (loaded != null) for (Node child : loaded.getNodeList()) {
			if (child instanceof ModelTaskNode task && task.calculating) return task.progress;
		}
		return "";
	}

	private void copyCompletedOutputs() {
		for (ModuleOutputNode output : outputNodes) {
			if (output.complete && output.isEnabled()) {
				Attribute outputAttr = outputAttributes.get(output);
				outputAttr.setValue(output.getAttribute("value").getValue());
			}
		}
	}

	private void copyAllOutputs() {
		for (Node child : moduleGraph.getNodeList()) {
			if (child instanceof ModelTaskNode && child.getAttribute("error").getValue() instanceof String error
					&& !error.isBlank()) {
				setAttribute("error", error);
				break;
			}
		}
		for (ModuleOutputNode output : outputNodes) {
			Attribute outputAttr = outputAttributes.get(output);
			outputAttr.setValue(output.getAttribute("value").getValue());
		}
	}

	@Override
	public JSONObject toJSON() {
		JSONObject obj = super.toJSON();
		JSONObject serializedProperties = new JSONObject();
		for (String key : properties.keySet()) {
			if (!"graph".equals(key)) {
				serializedProperties.put(key, properties.opt(key));
			}
		}
		serializedProperties.put("graph", serializedDefinition());
		obj.put("properties", serializedProperties);
		return obj;
	}

	/** Returns the implementation graph, hydrating exactly once on first use. */
	public Graph getModuleGraph() {
		Graph loaded = moduleGraph;
		if (loaded != null) {
			return loaded;
		}
		synchronized (this) {
			if (moduleGraph == null) {
				JSONObject definition = definitionForLoading();
				moduleGraph = Graph.fromJSON(definition);
				bindLoadedInterface(moduleGraph);
			}
			return moduleGraph;
		}
	}

	/** True when the nested graph has actually been materialized. */
	public boolean isModuleGraphLoaded() {
		return moduleGraph != null;
	}

	public synchronized void setModuleGraph(Graph newModuleGraph) {
		if (newModuleGraph == null) {
			throw new IllegalArgumentException("moduleGraph cannot be null");
		}
		moduleDefinition = deepCopy(newModuleGraph.toJSON());
		serializedModuleDefinition = null;
		invalidateDefinitionFingerprints();
		moduleGraph = newModuleGraph;
		bindLoadedInterface(newModuleGraph, true);
	}

	private synchronized void unloadModuleGraph() {
		moduleGraph = null;
		inputNodes.clear();
		outputNodes.clear();
		inputAttributes.clear();
		outputAttributes.clear();
	}

	/**
	 * A stable, cached token for Neu's unsaved-state fingerprint. Raw definitions
	 * are hashed directly, without parsing or allocating another giant string.
	 */
	public long getDefinitionFingerprint() {
		if (!definitionFingerprintKnown) {
			synchronized (this) {
				if (!definitionFingerprintKnown) {
					definitionFingerprint = serializedModuleDefinition != null
							? hashCharacters(serializedModuleDefinition)
							: structuralHash(moduleDefinition);
					definitionFingerprintKnown = true;
				}
			}
		}
		return definitionFingerprint;
	}

	/** Compares an origin file with the embedded definition without hydrating it. */
	public boolean matchesDefinition(String json) {
		if (json == null) {
			return false;
		}
		try {
			String serialized = serializedModuleDefinition;
			if (serialized != null && serialized.equals(json)) {
				return true;
			}
			return getSemanticDefinitionFingerprint() == structuralHash(new JSONObject(json));
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** Serializes just the nested graph for the explicit "save missing module" action. */
	public String getModuleDefinitionString(int indentFactor) {
		JSONObject definition = moduleDefinition;
		if (definition != null) {
			return definition.toString(indentFactor);
		}
		return new JSONObject(serializedModuleDefinition).toString(indentFactor);
	}

	private long getSemanticDefinitionFingerprint() {
		if (!semanticFingerprintKnown) {
			synchronized (this) {
				if (!semanticFingerprintKnown) {
					JSONObject definition = moduleDefinition != null
							? moduleDefinition
							: new JSONObject(serializedModuleDefinition);
					semanticFingerprint = structuralHash(definition);
					semanticFingerprintKnown = true;
				}
			}
		}
		return semanticFingerprint;
	}

	private synchronized JSONObject definitionForLoading() {
		if (moduleDefinition != null) {
			return deepCopy(moduleDefinition);
		}
		return new JSONObject(serializedModuleDefinition);
	}

	private synchronized String serializedDefinition() {
		if (serializedModuleDefinition == null) {
			serializedModuleDefinition = moduleDefinition.toString();
			moduleDefinition = null;
		}
		return serializedModuleDefinition;
	}

	private void invalidateDefinitionFingerprints() {
		definitionFingerprintKnown = false;
		semanticFingerprintKnown = false;
	}

	private static JSONObject deepCopy(JSONObject source) {
		return new JSONObject(source.toMap());
	}

	private static long structuralHash(Object value) {
		long hash = 0xcbf29ce484222325L;
		if (value == null || value == JSONObject.NULL) {
			return mix(hash, 0);
		}
		if (value instanceof JSONObject object) {
			ArrayList<String> keys = new ArrayList<>(object.keySet());
			keys.sort(String::compareTo);
			for (String key : keys) {
				hash = mix(hash, hashCharacters(key));
				hash = mix(hash, structuralHash(object.opt(key)));
			}
			return hash;
		}
		if (value instanceof JSONArray array) {
			for (int i = 0; i < array.length(); i++) {
				hash = mix(hash, structuralHash(array.opt(i)));
			}
			return hash;
		}
		return mix(hash, hashCharacters(String.valueOf(value)));
	}

	private static long hashCharacters(String value) {
		long hash = 0xcbf29ce484222325L;
		for (int i = 0; i < value.length(); i++) {
			hash ^= value.charAt(i);
			hash *= 0x100000001b3L;
		}
		return hash;
	}

	private static long mix(long hash, long value) {
		hash ^= value;
		return hash * 0x100000001b3L;
	}

	public void setInput(String inputName, Object value) {
		properties.put("quick_" + inputName, value);
	}

	public Object getOutput(String outputName) {
		return getAttribute(outputName).getValue();
	}
}
