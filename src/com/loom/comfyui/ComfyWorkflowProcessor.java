package com.loom.comfyui;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * Converts editable ComfyUI workflow JSON into the prompt format accepted by
 * {@code /prompt}, then applies programmatic graph edits.
 * <p>
 * The converter mirrors the important parts of ComfyUI frontend's
 * {@code graphToPrompt}: widget names come from {@code widgets_values_named},
 * object-valued {@code widgets_values}, or {@code /object_info} for legacy
 * positional workflows. Muted nodes are omitted, bypassed nodes are rewired by
 * compatible slot type, and subgraph instances are recursively flattened to
 * execution IDs such as {@code 12:7:3}.
 */
public final class ComfyWorkflowProcessor {
    public static final int MODE_NEVER = 2;
    public static final int MODE_BYPASS = 4;

    private static final Set<String> BUILTIN_WIDGET_TYPES = Set.of(
            "INT", "FLOAT", "BOOLEAN", "STRING", "COMBO", "MARKDOWN", "COLOR", "IMAGECOMPARE",
            "BOUNDING_BOX", "BOUNDING_BOXES", "CHART", "GALLERIA", "PAINTER", "COMPOSITOR", "TEXTAREA",
            "CURVE", "RANGE", "VIDEO_EDIT", "COLORS", "IMAGEUPLOAD");

    private ComfyWorkflowProcessor() {
    }

    /** Preserve schema declaration order, including nested dynamic-combo inputs.
     * JSONObject otherwise discards the order of these positional widget names. */
    public static JSONObject parseObjectInfo(String json) {
        return (JSONObject) readOrderedSchema(new JSONTokener(json));
    }

    private static Object readOrderedSchema(JSONTokener tokens) {
        char start = tokens.nextClean();
        if (start == '{') {
            JSONObject result = new JSONObject();
            JSONArray names = new JSONArray();
            if (tokens.nextClean() != '}') {
                tokens.back();
                do {
                    String name = String.valueOf(tokens.nextValue());
                    if (tokens.nextClean() != ':') throw tokens.syntaxError("Expected ':'");
                    names.put(name);
                    result.put(name, readOrderedSchema(tokens));
                    char end = tokens.nextClean();
                    if (end == '}') break;
                    if (end != ',') throw tokens.syntaxError("Expected ',' or '}'");
                } while (true);
            }
            result.put("__loom_input_order", names);
            return result;
        }
        if (start == '[') {
            JSONArray result = new JSONArray();
            if (tokens.nextClean() != ']') {
                tokens.back();
                do {
                    result.put(readOrderedSchema(tokens));
                    char end = tokens.nextClean();
                    if (end == ']') break;
                    if (end != ',') throw tokens.syntaxError("Expected ',' or ']' ");
                } while (true);
            }
            return result;
        }
        tokens.back();
        return tokens.nextValue();
    }

    /** Returns true when the object is already an executable ComfyUI prompt. */
    public static boolean isApiPrompt(JSONObject value) {
        if (value == null || value.has("nodes")) {
            return false;
        }
        if (value.isEmpty()) {
            return true;
        }
        for (String key : value.keySet()) {
            Object entry = value.opt(key);
            if (!(entry instanceof JSONObject)) {
                return false;
            }
            JSONObject node = (JSONObject) entry;
            if (!node.has("class_type") || !(node.opt("inputs") instanceof JSONObject)) {
                return false;
            }
        }
        return true;
    }

    /** Returns true when conversion needs ComfyUI node definitions. */
    public static boolean isUiWorkflow(JSONObject value) {
        if (value == null) {
            return false;
        }
        JSONObject workflow = unwrapObject(value, "workflow");
        if (workflow == null) {
            workflow = value;
        }
        return workflow.opt("nodes") instanceof JSONArray;
    }

    /** Recognizes supported imports without contacting a server or compiling them. */
    public static boolean isWorkflowDocument(JSONObject value) {
        if (value == null || value.isEmpty()) return false;
        if (isUiWorkflow(value) || isApiPrompt(value)) return true;
        JSONObject prompt = unwrapObject(value, "prompt");
        JSONObject workflow = unwrapObject(value, "workflow");
        return (prompt != null && isApiPrompt(prompt)) || (workflow != null && isApiPrompt(workflow));
    }

    /**
     * Converts {@code document} to prompt format and applies {@code edits}.
     * Edits may be a JSONObject, JSONArray of operation objects, or a JSON string.
     */
    public static JSONObject prepare(JSONObject document, JSONObject objectInfo, Object edits) {
        JSONObject prompt = toApiPrompt(document, objectInfo);
        return applyEdits(prompt, objectInfo, edits);
    }

    /** Converts API, wrapped API, v0.4 workflow, or v1 workflow JSON. */
    public static JSONObject toApiPrompt(JSONObject document, JSONObject objectInfo) {
        if (document == null) {
            throw new IllegalArgumentException("ComfyUI workflow is null");
        }

        JSONObject prompt = unwrapObject(document, "prompt");
        if (prompt != null && isApiPrompt(prompt)) {
            return copy(prompt);
        }
        if (isApiPrompt(document)) {
            return copy(document);
        }

        JSONObject workflow = unwrapObject(document, "workflow");
        if (workflow == null) {
            workflow = document;
        }
        if (isApiPrompt(workflow)) {
            return copy(workflow);
        }
        if (!(workflow.opt("nodes") instanceof JSONArray)) {
            throw new IllegalArgumentException(
                    "Unsupported ComfyUI JSON: expected an API prompt or a workflow with a nodes array");
        }
        return new UiCompiler(workflow, objectInfo).compile();
    }

    /** Applies the documented edit object to an API prompt. */
    public static JSONObject applyEdits(JSONObject apiPrompt, JSONObject objectInfo, Object editsValue) {
        JSONObject prompt = copy(apiPrompt);
        Object parsed = parseJsonValue(editsValue);
        if (parsed == null || parsed == JSONObject.NULL) {
            return prompt;
        }
        if (parsed instanceof JSONArray) {
            applyOperations(prompt, objectInfo, (JSONArray) parsed);
            return prompt;
        }
        if (!(parsed instanceof JSONObject)) {
            throw new IllegalArgumentException("ComfyUI edits must be a JSON object or operation array");
        }

        JSONObject edits = (JSONObject) parsed;
        addNodes(prompt, firstPresent(edits, "add", "addNodes"));
        setInputs(prompt, firstPresent(edits, "set", "setInputs"));
        connectInputs(prompt, firstPresent(edits, "connect", "connections"));
        disconnectInputs(prompt, firstPresent(edits, "disconnect", "disconnectInputs"));
        if (edits.opt("operations") instanceof JSONArray) {
            applyOperations(prompt, objectInfo, edits.getJSONArray("operations"));
        }

        Set<String> bypass = resolveSelectors(prompt, firstPresent(edits, "bypass", "bypassNodes"));
        Set<String> remove = resolveSelectors(prompt, firstPresent(edits, "disable", "disableNodes"));
        remove.addAll(resolveSelectors(prompt, firstPresent(edits, "remove", "removeNodes")));
        rewriteAndRemove(prompt, objectInfo, bypass, remove);
        return prompt;
    }

    /** Creates a canonical edit object from convenient bypass/disable values. */
    public static JSONObject mergeNodeModeEdits(Object editsValue, Object bypassNodes, Object disableNodes) {
        Object parsed = parseJsonValue(editsValue);
        JSONObject edits;
        if (parsed == null || parsed == JSONObject.NULL) {
            edits = new JSONObject();
        } else if (parsed instanceof JSONObject) {
            edits = copy((JSONObject) parsed);
        } else if (parsed instanceof JSONArray) {
            edits = new JSONObject().put("operations", copy((JSONArray) parsed));
        } else {
            throw new IllegalArgumentException("ComfyUI edits must be JSON");
        }
        appendSelectorValues(edits, "bypass", bypassNodes);
        appendSelectorValues(edits, "disable", disableNodes);
        return edits;
    }

    private static void appendSelectorValues(JSONObject edits, String key, Object value) {
        List<Object> values = selectorValues(value);
        if (values.isEmpty()) {
            return;
        }
        JSONArray combined = new JSONArray();
        Object existing = edits.opt(key);
        for (Object item : selectorValues(existing)) {
            combined.put(item);
        }
        for (Object item : values) {
            combined.put(item);
        }
        edits.put(key, combined);
    }

    private static void applyOperations(JSONObject prompt, JSONObject objectInfo, JSONArray operations) {
        Set<String> bypass = new LinkedHashSet<>();
        Set<String> remove = new LinkedHashSet<>();
        for (int i = 0; i < operations.length(); i++) {
            JSONObject op = operations.optJSONObject(i);
            if (op == null) {
                continue;
            }
            String name = op.optString("op", op.optString("operation", "")).toLowerCase();
            switch (name) {
            case "add":
                addNodes(prompt, new JSONArray().put(op));
                break;
            case "set":
                setInputs(prompt, new JSONArray().put(op));
                break;
            case "connect":
                connectInputs(prompt, new JSONArray().put(op));
                break;
            case "disconnect":
                disconnectInputs(prompt, new JSONArray().put(op));
                break;
            case "bypass":
                bypass.addAll(resolveSelectors(prompt, op.has("node") ? op.opt("node") : op.opt("nodes")));
                break;
            case "disable":
            case "remove":
                remove.addAll(resolveSelectors(prompt, op.has("node") ? op.opt("node") : op.opt("nodes")));
                break;
            default:
                throw new IllegalArgumentException("Unknown ComfyUI edit operation: " + name);
            }
        }
        rewriteAndRemove(prompt, objectInfo, bypass, remove);
    }

    private static void addNodes(JSONObject prompt, Object addValue) {
        Object parsed = parseJsonValue(addValue);
        if (parsed == null || parsed == JSONObject.NULL) {
            return;
        }
        if (parsed instanceof JSONObject) {
            JSONObject additions = (JSONObject) parsed;
            if (additions.has("id") && (additions.has("class_type") || additions.has("type"))) {
                addNode(prompt, additions.opt("id"), additions);
                return;
            }
            for (String id : additions.keySet()) {
                JSONObject node = additions.optJSONObject(id);
                if (node == null) {
                    throw new IllegalArgumentException("Added node " + id + " must be a JSON object");
                }
                addNode(prompt, id, node);
            }
            return;
        }
        if (parsed instanceof JSONArray) {
            JSONArray additions = (JSONArray) parsed;
            for (int i = 0; i < additions.length(); i++) {
                JSONObject node = additions.optJSONObject(i);
                if (node == null || !node.has("id")) {
                    throw new IllegalArgumentException("Each added node must have an id");
                }
                addNode(prompt, node.opt("id"), node);
            }
            return;
        }
        throw new IllegalArgumentException("add must be an object or array");
    }

    private static void addNode(JSONObject prompt, Object idValue, JSONObject value) {
        String id = String.valueOf(idValue);
        if (id.isBlank() || "null".equals(id)) {
            throw new IllegalArgumentException("Added ComfyUI node id is required");
        }
        if (prompt.has(id)) {
            throw new IllegalArgumentException("ComfyUI node already exists: " + id);
        }
        String classType = value.optString("class_type", value.optString("type", ""));
        if (classType.isBlank()) {
            throw new IllegalArgumentException("Added ComfyUI node " + id + " needs class_type");
        }
        JSONObject node = new JSONObject();
        node.put("class_type", classType);
        node.put("inputs", value.opt("inputs") instanceof JSONObject ? copy(value.getJSONObject("inputs"))
                : new JSONObject());
        JSONObject meta = value.optJSONObject("_meta");
        if (meta != null) {
            node.put("_meta", copy(meta));
        } else if (value.has("title")) {
            node.put("_meta", new JSONObject().put("title", value.optString("title", classType)));
        }
        prompt.put(id, node);
    }

    private static void setInputs(JSONObject prompt, Object setValue) {
        Object parsed = parseJsonValue(setValue);
        if (parsed == null || parsed == JSONObject.NULL) {
            return;
        }
        if (parsed instanceof JSONArray) {
            JSONArray changes = (JSONArray) parsed;
            for (int i = 0; i < changes.length(); i++) {
                JSONObject change = changes.optJSONObject(i);
                if (change == null) {
                    continue;
                }
                Object selector = change.has("node") ? change.opt("node") : change.opt("selector");
                String input = change.optString("input", change.optString("name", ""));
                if (input.isBlank() || !change.has("value")) {
                    throw new IllegalArgumentException("set operation needs node, input, and value");
                }
                putInput(prompt, selector, input, change.opt("value"));
            }
            return;
        }
        if (!(parsed instanceof JSONObject)) {
            throw new IllegalArgumentException("set must be an object or array");
        }
        JSONObject changes = (JSONObject) parsed;
        for (String selector : changes.keySet()) {
            Object value = changes.opt(selector);
            if (value instanceof JSONObject) {
                JSONObject inputs = (JSONObject) value;
                for (String input : inputs.keySet()) {
                    putInput(prompt, selector, input, inputs.opt(input));
                }
            } else {
                int dot = selector.lastIndexOf('.');
                if (dot <= 0 || dot == selector.length() - 1) {
                    throw new IllegalArgumentException(
                            "Flat set keys must use selector.inputName: " + selector);
                }
                putInput(prompt, selector.substring(0, dot), selector.substring(dot + 1), value);
            }
        }
    }

    private static void putInput(JSONObject prompt, Object selector, String input, Object value) {
        Set<String> ids = resolveSelectors(prompt, selector);
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("No ComfyUI node matched selector: " + selector);
        }
        for (String id : ids) {
            prompt.getJSONObject(id).getJSONObject("inputs").put(input, copyValue(value));
        }
    }

    private static void connectInputs(JSONObject prompt, Object connectValue) {
        Object parsed = parseJsonValue(connectValue);
        if (parsed == null || parsed == JSONObject.NULL) {
            return;
        }
        JSONArray connections = parsed instanceof JSONArray ? (JSONArray) parsed : new JSONArray().put(parsed);
        for (int i = 0; i < connections.length(); i++) {
            JSONObject connection = connections.optJSONObject(i);
            if (connection == null) {
                throw new IllegalArgumentException("connect entries must be objects");
            }
            Object from = connection.has("from") ? connection.opt("from") : connection.opt("source");
            Object to = connection.has("to") ? connection.opt("to") : connection.opt("node");
            int output = connection.optInt("output", connection.optInt("slot", 0));
            String input = connection.optString("input", "");
            Set<String> sourceIds = resolveSelectors(prompt, from);
            Set<String> targetIds = resolveSelectors(prompt, to);
            if (sourceIds.size() != 1 || targetIds.isEmpty() || input.isBlank()) {
                throw new IllegalArgumentException("connect needs one source, one or more targets, and an input name");
            }
            String sourceId = sourceIds.iterator().next();
            for (String targetId : targetIds) {
                prompt.getJSONObject(targetId).getJSONObject("inputs").put(input,
                        new JSONArray().put(sourceId).put(output));
            }
        }
    }

    private static void disconnectInputs(JSONObject prompt, Object disconnectValue) {
        Object parsed = parseJsonValue(disconnectValue);
        if (parsed == null || parsed == JSONObject.NULL) {
            return;
        }
        JSONArray disconnections = parsed instanceof JSONArray ? (JSONArray) parsed : new JSONArray().put(parsed);
        for (int i = 0; i < disconnections.length(); i++) {
            JSONObject disconnect = disconnections.optJSONObject(i);
            if (disconnect == null) {
                throw new IllegalArgumentException("disconnect entries must be objects");
            }
            Object selector = disconnect.has("node") ? disconnect.opt("node") : disconnect.opt("to");
            String input = disconnect.optString("input", "");
            for (String id : resolveSelectors(prompt, selector)) {
                prompt.getJSONObject(id).getJSONObject("inputs").remove(input);
            }
        }
    }

    private static void rewriteAndRemove(JSONObject prompt, JSONObject objectInfo, Set<String> bypass,
            Set<String> remove) {
        if (bypass.isEmpty() && remove.isEmpty()) {
            return;
        }
        for (String consumerId : new ArrayList<>(prompt.keySet())) {
            if (bypass.contains(consumerId) || remove.contains(consumerId)) {
                continue;
            }
            JSONObject consumer = prompt.getJSONObject(consumerId);
            JSONObject inputs = consumer.getJSONObject("inputs");
            for (String inputName : new ArrayList<>(inputs.keySet())) {
                JSONArray link = connection(inputs.opt(inputName));
                if (link == null) {
                    continue;
                }
                String sourceId = String.valueOf(link.opt(0));
                if (!bypass.contains(sourceId) && !remove.contains(sourceId)) {
                    continue;
                }
                String targetType = inputType(objectInfo, consumer.optString("class_type"), inputName);
                Object replacement = resolveEditedOutput(prompt, objectInfo, sourceId, link.optInt(1), targetType,
                        bypass, remove, new HashSet<>());
                if (replacement == null) {
                    inputs.remove(inputName);
                } else {
                    inputs.put(inputName, replacement);
                }
            }
        }
        for (String id : bypass) {
            prompt.remove(id);
        }
        for (String id : remove) {
            prompt.remove(id);
        }
        removeDanglingConnections(prompt);
    }

    private static Object resolveEditedOutput(JSONObject prompt, JSONObject objectInfo, String nodeId, int outputSlot,
            String targetType, Set<String> bypass, Set<String> remove, Set<String> visiting) {
        if (remove.contains(nodeId) || !prompt.has(nodeId)) {
            return null;
        }
        if (!bypass.contains(nodeId)) {
            return new JSONArray().put(nodeId).put(outputSlot);
        }
        String visitKey = nodeId + ":" + outputSlot;
        if (!visiting.add(visitKey)) {
            throw new IllegalArgumentException("Bypass cycle detected at ComfyUI node " + nodeId);
        }
        JSONObject node = prompt.getJSONObject(nodeId);
        InputSpec bypassInput = chooseBypassInput(objectInfo, node.optString("class_type"), outputSlot, targetType);
        if (bypassInput == null) {
            return null;
        }
        JSONArray upstream = connection(node.getJSONObject("inputs").opt(bypassInput.name));
        if (upstream == null) {
            return null;
        }
        return resolveEditedOutput(prompt, objectInfo, String.valueOf(upstream.opt(0)), upstream.optInt(1), targetType,
                bypass, remove, visiting);
    }

    private static void removeDanglingConnections(JSONObject prompt) {
        for (String nodeId : prompt.keySet()) {
            JSONObject inputs = prompt.getJSONObject(nodeId).getJSONObject("inputs");
            for (String name : new ArrayList<>(inputs.keySet())) {
                JSONArray link = connection(inputs.opt(name));
                if (link != null && !prompt.has(String.valueOf(link.opt(0)))) {
                    inputs.remove(name);
                }
            }
        }
    }

    private static Set<String> resolveSelectors(JSONObject prompt, Object selectorsValue) {
        Set<String> ids = new LinkedHashSet<>();
        for (Object selectorValue : selectorValues(selectorsValue)) {
            if (selectorValue == null || selectorValue == JSONObject.NULL) continue;
            String selector = String.valueOf(selectorValue).trim();
            if (selector.isEmpty()) {
                continue;
            }
            if (selector.startsWith("#")) {
                selector = selector.substring(1);
            }
            if (prompt.has(selector)) {
                ids.add(selector);
                continue;
            }
            String classType = selector.startsWith("class:") ? selector.substring("class:".length()) : selector;
            String title = selector.startsWith("title:") ? selector.substring("title:".length()) : null;
            for (String id : prompt.keySet()) {
                JSONObject node = prompt.getJSONObject(id);
                if (title != null) {
                    if (title.equals(node.optJSONObject("_meta") == null ? ""
                            : node.getJSONObject("_meta").optString("title"))) {
                        ids.add(id);
                    }
                } else if (classType.equals(node.optString("class_type"))) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    private static List<Object> selectorValues(Object value) {
        Object parsed = parseJsonValue(value);
        if (parsed == null || parsed == JSONObject.NULL) {
            return Collections.emptyList();
        }
        if (parsed instanceof JSONArray) {
            List<Object> values = new ArrayList<>();
            JSONArray array = (JSONArray) parsed;
            for (int i = 0; i < array.length(); i++) {
                values.add(array.opt(i));
            }
            return values;
        }
        if (parsed instanceof Collection<?>) {
            return new ArrayList<>((Collection<?>) parsed);
        }
        if (parsed.getClass().isArray()) {
            List<Object> values = new ArrayList<>();
            for (int i = 0; i < java.lang.reflect.Array.getLength(parsed); i++) {
                values.add(java.lang.reflect.Array.get(parsed, i));
            }
            return values;
        }
        if (parsed instanceof String && (((String) parsed).contains(",") || ((String) parsed).contains(";"))) {
            List<Object> values = new ArrayList<>();
            for (String part : ((String) parsed).split("[,;]")) {
                if (!part.isBlank()) {
                    values.add(part.trim());
                }
            }
            return values;
        }
        return List.of(parsed);
    }

    private static Object firstPresent(JSONObject object, String... keys) {
        for (String key : keys) {
            if (object.has(key) && !object.isNull(key)) {
                return object.opt(key);
            }
        }
        return null;
    }

    private static Object parseJsonValue(Object value) {
        if (!(value instanceof String)) {
            return value;
        }
        String string = ((String) value).trim();
        if (string.isEmpty()) {
            return null;
        }
        if (string.startsWith("{")) {
            return new JSONObject(string);
        }
        if (string.startsWith("[")) {
            return new JSONArray(string);
        }
        return string;
    }

    private static JSONObject unwrapObject(JSONObject object, String key) {
        Object value = object.opt(key);
        if (value instanceof JSONObject) {
            return (JSONObject) value;
        }
        if (value instanceof String && ((String) value).trim().startsWith("{")) {
            return new JSONObject((String) value);
        }
        return null;
    }

    private static JSONArray connection(Object value) {
        if (!(value instanceof JSONArray)) {
            return null;
        }
        JSONArray array = (JSONArray) value;
        if (array.length() != 2 || !(array.opt(1) instanceof Number)) {
            return null;
        }
        Object nodeId = array.opt(0);
        return nodeId instanceof String || nodeId instanceof Number ? array : null;
    }

    private static Object copyValue(Object value) {
        if (value instanceof JSONObject) {
            return copy((JSONObject) value);
        }
        if (value instanceof JSONArray) {
            return copy((JSONArray) value);
        }
        return value;
    }

    private static JSONObject copy(JSONObject value) {
        return new JSONObject(value.toString());
    }

    private static JSONArray copy(JSONArray value) {
        return new JSONArray(value.toString());
    }

    private static final class UiCompiler {
        private final JSONObject root;
        private final JSONObject objectInfo;
        private final Map<String, JSONObject> definitions = new HashMap<>();
        private final JSONObject output = new JSONObject();

        UiCompiler(JSONObject root, JSONObject objectInfo) {
            this.root = root;
            this.objectInfo = objectInfo;
            collectDefinitions(root.optJSONObject("definitions"), new HashSet<>());
        }

        JSONObject compile() {
            compileGraph(new GraphContext(root, null, null, List.of()), new HashSet<>());
            return output;
        }

        private void collectDefinitions(JSONObject definitionsObject, Set<String> visiting) {
            if (definitionsObject == null || !(definitionsObject.opt("subgraphs") instanceof JSONArray)) {
                return;
            }
            JSONArray subgraphs = definitionsObject.getJSONArray("subgraphs");
            for (int i = 0; i < subgraphs.length(); i++) {
                JSONObject definition = subgraphs.optJSONObject(i);
                if (definition == null) {
                    continue;
                }
                String id = definition.optString("id", "");
                if (!id.isBlank()) {
                    definitions.putIfAbsent(id, definition);
                }
                if (visiting.add(id)) {
                    collectDefinitions(definition.optJSONObject("definitions"), visiting);
                    visiting.remove(id);
                }
            }
        }

        private void compileGraph(GraphContext context, Set<String> graphStack) {
            String graphKey = String.join(":", context.path) + "@" + context.graph.optString("id", "root");
            if (!graphStack.add(graphKey)) {
                throw new IllegalArgumentException("Recursive ComfyUI subgraph definition: " + graphKey);
            }
            List<JSONObject> nodes = new ArrayList<>(context.nodes.values());
            nodes.sort(Comparator.comparingInt(node -> node.optInt("order", Integer.MAX_VALUE)));
            for (JSONObject node : nodes) {
                int mode = node.optInt("mode", 0);
                JSONObject definition = definitions.get(node.optString("type"));
                if (definition != null) {
                    if (mode != MODE_NEVER && mode != MODE_BYPASS) {
                        compileGraph(context.child(node, definition), graphStack);
                    }
                } else if (mode != MODE_NEVER && mode != MODE_BYPASS && !isCoreVirtualNode(node)) {
                    compileNode(context, node);
                }
            }
            graphStack.remove(graphKey);
        }

        private void compileNode(GraphContext context, JSONObject node) {
            String classType = node.optString("type", "");
            if (classType.isBlank()) {
                return;
            }
            JSONObject inputs = widgetInputs(node, classType);
            JSONArray serialInputs = node.optJSONArray("inputs");
            if (serialInputs != null) {
                for (int i = 0; i < serialInputs.length(); i++) {
                    JSONObject input = serialInputs.optJSONObject(i);
                    if (input == null || !input.has("link") || input.isNull("link")) {
                        continue;
                    }
                    Link link = context.links.get(String.valueOf(input.opt("link")));
                    if (link == null) {
                        continue;
                    }
                    Object resolved = resolveOutput(context, link.originId, link.originSlot,
                            typeString(input.opt("type")), new HashSet<>());
                    if (resolved == null) {
                        inputs.remove(input.optString("name"));
                    } else {
                        inputs.put(input.optString("name"), resolved);
                    }
                }
            }

            JSONObject apiNode = new JSONObject().put("class_type", classType).put("inputs", inputs);
            String title = node.optString("title", classType);
            apiNode.put("_meta", new JSONObject().put("title", title));
            output.put(context.executionId(node.opt("id")), apiNode);
        }

        private JSONObject widgetInputs(JSONObject node, String classType) {
            JSONObject inputs = new JSONObject();
            List<InputSpec> allSpecs = allInputSpecs(objectInfo, classType);
            List<InputSpec> specs = new ArrayList<>();
            for (InputSpec spec : allSpecs) {
                if (spec.widget) {
                    specs.add(spec);
                }
            }
            JSONObject named = namedWidgetValues(node);
            if (named != null) {
                List<InputSpec> expanded = expandedInputSpecs(objectInfo, classType, named);
                putNamedWidgetValues(inputs, named, expanded);
                putRequiredWidgetDefaults(inputs, expanded);
                return inputs;
            }

            JSONArray values = node.optJSONArray("widgets_values");
            if (values == null || values.isEmpty()) {
                putRequiredWidgetDefaults(inputs, expandedInputSpecs(objectInfo, classType, inputs));
                return inputs;
            }
            if (specs.isEmpty()) {
                throw new IllegalArgumentException("Cannot map positional widgets for ComfyUI node "
                        + node.opt("id") + " (" + classType + "): /object_info did not contain that node type");
            }
            int valueIndex = 0;
            for (int specIndex = 0; specIndex < specs.size() && valueIndex < values.length(); specIndex++) {
                InputSpec spec = specs.get(specIndex);
                int remainingSpecs = specs.size() - specIndex;
                while (valueIndex < values.length() - remainingSpecs + 1
                        && !valueMatchesSpec(values.opt(valueIndex), spec)) {
                    valueIndex++;
                }
                if (valueIndex < values.length()) {
                    inputs.put(spec.name, widgetValue(values.opt(valueIndex++), spec));
                    List<InputSpec> children = dynamicChildren(spec, inputs.opt(spec.name));
                    children.removeIf(child -> !child.widget);
                    specs.addAll(specIndex + 1, children);
                }
            }
            putRequiredWidgetDefaults(inputs, expandedInputSpecs(objectInfo, classType, inputs));
            return inputs;
        }

        /**
         * ComfyUI has used both {@code widgets_values_named} and an object-valued
         * {@code widgets_values}. The latter is common in custom nodes such as
         * Video Helper Suite. Treat both as the same name-keyed representation,
         * with the explicitly named field taking precedence if both are present.
         */
        private JSONObject namedWidgetValues(JSONObject node) {
            JSONObject values = node.optJSONObject("widgets_values");
            JSONObject named = node.optJSONObject("widgets_values_named");
            if (values == null) {
                return named;
            }
            if (named == null) {
                return values;
            }
            JSONObject merged = copy(values);
            for (String name : named.keySet()) {
                merged.put(name, copyValue(named.opt(name)));
            }
            return merged;
        }

        private void putNamedWidgetValues(JSONObject inputs, JSONObject named, List<InputSpec> specs) {
            Map<String, InputSpec> specsByName = new LinkedHashMap<>();
            for (InputSpec spec : specs) {
                specsByName.put(spec.name, spec);
            }
            for (String name : named.keySet()) {
                InputSpec spec = specsByName.get(name);
                // When definitions are available, omit frontend-only state such as
                // videopreview and upload buttons. Those values are saved beside real
                // widgets but are not accepted by ComfyUI's prompt endpoint.
                if (!specsByName.isEmpty() && spec == null) {
                    continue;
                }
                inputs.put(name, widgetValue(named.opt(name), spec));
            }
        }

        private void putRequiredWidgetDefaults(JSONObject inputs, List<InputSpec> specs) {
            for (InputSpec spec : specs) {
                if (spec.widget && spec.required && spec.hasDefault && !inputs.has(spec.name)) {
                    inputs.put(spec.name, widgetValue(spec.defaultValue, spec));
                }
            }
        }

        private Object resolveOutput(GraphContext context, String originId, int originSlot, String targetType,
                Set<String> visiting) {
            String visitKey = String.join(":", context.path) + "|" + originId + "|" + originSlot;
            if (!visiting.add(visitKey)) {
                throw new IllegalArgumentException("Cycle while resolving ComfyUI link at " + visitKey);
            }
            if (originId.equals(context.inputNodeId())) {
                return resolveParentInput(context, originSlot, targetType, visiting);
            }
            JSONObject node = context.nodes.get(originId);
            if (node == null) {
                return null;
            }
            int mode = node.optInt("mode", 0);
            if (mode == MODE_NEVER) {
                return null;
            }
            String nodeType = node.optString("type");
            if ("PrimitiveNode".equals(nodeType)) {
                return primitiveValue(node);
            }
            if ("Reroute".equals(nodeType)) {
                return resolveNodeInput(context, node, 0, targetType, visiting);
            }
            if ("Note".equals(nodeType) || "MarkdownNote".equals(nodeType)) {
                return null;
            }
            JSONObject definition = definitions.get(node.optString("type"));
            if (definition != null) {
                if (mode == MODE_BYPASS) {
                    InputSpec input = chooseSubgraphBypassInput(definition, originSlot, targetType);
                    return input == null ? null : resolveHostInput(context.child(node, definition), input.index,
                            targetType, visiting);
                }
                GraphContext child = context.child(node, definition);
                JSONArray outputs = definition.optJSONArray("outputs");
                if (outputs == null || originSlot < 0 || originSlot >= outputs.length()) {
                    return null;
                }
                String outputNodeId = String.valueOf(definition.optJSONObject("outputNode").opt("id"));
                Link link = child.findTargetLink(outputNodeId, originSlot);
                return link == null ? null
                        : resolveOutput(child, link.originId, link.originSlot, targetType, visiting);
            }
            if (mode == MODE_BYPASS) {
                InputSpec input = chooseBypassInput(objectInfo, node.optString("type"), originSlot, targetType);
                if (input == null) {
                    return null;
                }
                return resolveNodeInput(context, node, input.name, targetType, visiting);
            }
            return new JSONArray().put(context.executionId(node.opt("id"))).put(originSlot);
        }

        private Object resolveNodeInput(GraphContext context, JSONObject node, int inputSlot, String targetType,
                Set<String> visiting) {
            JSONArray inputs = node.optJSONArray("inputs");
            JSONObject input = inputs == null ? null : inputs.optJSONObject(inputSlot);
            return resolveNodeInput(context, input, targetType, visiting);
        }

        private Object resolveNodeInput(GraphContext context, JSONObject node, String inputName, String targetType,
                Set<String> visiting) {
            return resolveNodeInput(context, findInput(node.optJSONArray("inputs"), inputName), targetType, visiting);
        }

        private Object resolveNodeInput(GraphContext context, JSONObject input, String targetType,
                Set<String> visiting) {
            if (input == null || !input.has("link") || input.isNull("link")) {
                return null;
            }
            Link link = context.links.get(String.valueOf(input.opt("link")));
            return link == null ? null
                    : resolveOutput(context, link.originId, link.originSlot, targetType, visiting);
        }

        private Object primitiveValue(JSONObject node) {
            JSONObject named = node.optJSONObject("widgets_values_named");
            if (named != null && !named.isEmpty()) {
                String name = named.keySet().iterator().next();
                return widgetValue(named.opt(name));
            }
            JSONArray values = node.optJSONArray("widgets_values");
            return values == null || values.isEmpty() ? null : widgetValue(values.opt(0));
        }

        private boolean isCoreVirtualNode(JSONObject node) {
            String type = node.optString("type");
            return "Reroute".equals(type) || "PrimitiveNode".equals(type)
                    || "Note".equals(type) || "MarkdownNote".equals(type);
        }

        private Object resolveParentInput(GraphContext context, int inputSlot, String targetType,
                Set<String> visiting) {
            if (context.parent == null || context.hostNode == null) {
                return null;
            }
            JSONArray definitionInputs = context.graph.optJSONArray("inputs");
            if (definitionInputs == null || inputSlot < 0 || inputSlot >= definitionInputs.length()) {
                return null;
            }
            JSONObject definitionInput = definitionInputs.optJSONObject(inputSlot);
            if (definitionInput == null) {
                return null;
            }
            String name = definitionInput.optString("name");
            JSONObject hostInput = findInput(context.hostNode.optJSONArray("inputs"), name);
            if (hostInput != null && hostInput.has("link") && !hostInput.isNull("link")) {
                Link link = context.parent.links.get(String.valueOf(hostInput.opt("link")));
                if (link != null) {
                    return resolveOutput(context.parent, link.originId, link.originSlot, targetType, visiting);
                }
            }
            return promotedWidgetValue(context, inputSlot, name);
        }

        private Object resolveHostInput(GraphContext child, int inputSlot, String targetType, Set<String> visiting) {
            return resolveParentInput(child, inputSlot, targetType, visiting);
        }

        private Object promotedWidgetValue(GraphContext context, int inputSlot, String name) {
            JSONObject named = namedWidgetValues(context.hostNode);
            if (named != null && named.has(name)) {
                return widgetValue(named.opt(name));
            }
            JSONArray values = context.hostNode.optJSONArray("widgets_values");
            if (values == null) {
                return null;
            }
            JSONArray definitionInputs = context.graph.optJSONArray("inputs");
            int valueIndex = 0;
            for (int i = 0; definitionInputs != null && i <= inputSlot; i++) {
                JSONObject definitionInput = definitionInputs.optJSONObject(i);
                if (definitionInput == null) {
                    continue;
                }
                JSONObject socket = findInput(context.hostNode.optJSONArray("inputs"),
                        definitionInput.optString("name"));
                // Modern subgraphs serialize widget-backed sockets too, including
                // linked widgets. Their saved value still occupies a position.
                if ((socket == null || socket.has("widget"))
                        && isWidgetType(typeString(definitionInput.opt("type")))) {
                    if (i == inputSlot && valueIndex < values.length()) {
                        return widgetValue(values.opt(valueIndex));
                    }
                    valueIndex++;
                }
            }
            return null;
        }

        private InputSpec chooseSubgraphBypassInput(JSONObject definition, int outputSlot, String targetType) {
            JSONArray inputs = definition.optJSONArray("inputs");
            JSONArray outputs = definition.optJSONArray("outputs");
            if (inputs == null || outputs == null || outputSlot < 0 || outputSlot >= outputs.length()) {
                return null;
            }
            String outputType = typeString(outputs.optJSONObject(outputSlot).opt("type"));
            List<InputSpec> specs = new ArrayList<>();
            for (int i = 0; i < inputs.length(); i++) {
                JSONObject input = inputs.optJSONObject(i);
                if (input != null) {
                    specs.add(new InputSpec(input.optString("name"), typeString(input.opt("type")), false, "", i));
                }
            }
            return chooseCompatibleInput(specs, outputSlot, outputType, targetType);
        }

        private final class GraphContext {
            final JSONObject graph;
            final GraphContext parent;
            final JSONObject hostNode;
            final List<String> path;
            final Map<String, JSONObject> nodes = new LinkedHashMap<>();
            final Map<String, Link> links = new LinkedHashMap<>();
            final Map<String, GraphContext> children = new HashMap<>();

            GraphContext(JSONObject graph, GraphContext parent, JSONObject hostNode, List<String> path) {
                this.graph = graph;
                this.parent = parent;
                this.hostNode = hostNode;
                this.path = path;
                JSONArray graphNodes = graph.optJSONArray("nodes");
                for (int i = 0; graphNodes != null && i < graphNodes.length(); i++) {
                    JSONObject node = graphNodes.optJSONObject(i);
                    if (node != null) {
                        nodes.put(String.valueOf(node.opt("id")), node);
                    }
                }
                JSONArray graphLinks = graph.optJSONArray("links");
                for (int i = 0; graphLinks != null && i < graphLinks.length(); i++) {
                    Link link = Link.parse(graphLinks.opt(i));
                    if (link != null) {
                        links.put(link.id, link);
                    }
                }
            }

            GraphContext child(JSONObject host, JSONObject definition) {
                String hostId = String.valueOf(host.opt("id"));
                return children.computeIfAbsent(hostId, ignored -> {
                    List<String> childPath = new ArrayList<>(path);
                    childPath.add(hostId);
                    return new GraphContext(definition, this, host, List.copyOf(childPath));
                });
            }

            String executionId(Object localId) {
                List<String> parts = new ArrayList<>(path);
                parts.add(String.valueOf(localId));
                return String.join(":", parts);
            }

            String inputNodeId() {
                JSONObject inputNode = graph.optJSONObject("inputNode");
                return inputNode == null ? "__root_has_no_input__" : String.valueOf(inputNode.opt("id"));
            }

            Link findTargetLink(String targetId, int targetSlot) {
                for (Link link : links.values()) {
                    if (targetId.equals(link.targetId) && targetSlot == link.targetSlot) {
                        return link;
                    }
                }
                return null;
            }
        }
    }

    private static InputSpec chooseBypassInput(JSONObject objectInfo, String classType, int outputSlot,
            String targetType) {
        List<InputSpec> inputs = new ArrayList<>();
        for (InputSpec input : allInputSpecs(objectInfo, classType)) {
            if (!input.widget) {
                inputs.add(input);
            }
        }
        String outputType = outputType(objectInfo, classType, outputSlot);
        return chooseCompatibleInput(inputs, outputSlot, outputType, targetType);
    }

    private static InputSpec chooseCompatibleInput(List<InputSpec> inputs, int outputSlot, String outputType,
            String targetType) {
        if (inputs.isEmpty()) {
            return null;
        }
        if (isWildcard(targetType)) {
            return inputs.get(Math.min(Math.max(outputSlot, 0), inputs.size() - 1));
        }
        if (outputSlot >= 0 && outputSlot < inputs.size()) {
            InputSpec opposite = inputs.get(outputSlot);
            if (compatible(opposite.type, outputType) && compatible(opposite.type, targetType)) {
                return opposite;
            }
        }
        for (InputSpec input : inputs) {
            if (sameType(input.type, targetType)) {
                return input;
            }
        }
        for (InputSpec input : inputs) {
            if (compatible(input.type, outputType) && compatible(input.type, targetType)) {
                return input;
            }
        }
        return null;
    }

    private static List<InputSpec> allInputSpecs(JSONObject objectInfo, String classType) {
        JSONObject nodeInfo = objectInfo == null ? null : objectInfo.optJSONObject(classType);
        if (nodeInfo == null) {
            return Collections.emptyList();
        }
        JSONObject categories = nodeInfo.optJSONObject("input");
        if (categories == null) {
            return Collections.emptyList();
        }
        JSONObject order = nodeInfo.optJSONObject("input_order");
        List<InputSpec> result = new ArrayList<>();
        for (String category : List.of("required", "optional")) {
            JSONObject values = categories.optJSONObject(category);
            if (values == null) {
                continue;
            }
            List<String> names = new ArrayList<>();
            JSONArray ordered = order == null ? null : order.optJSONArray(category);
            if (ordered == null) ordered = values.optJSONArray("__loom_input_order");
            if (ordered != null) {
                for (int i = 0; i < ordered.length(); i++) {
                    names.add(ordered.optString(i));
                }
            } else {
                names.addAll(values.keySet());
            }
            for (String name : names) {
                JSONArray spec = values.optJSONArray(name);
                if (spec == null) {
                    continue;
                }
                Object typeValue = spec.opt(0);
                JSONObject options = spec.optJSONObject(1);
				List<Object> optionValues = optionValues(typeValue, options);
                boolean forceInput = options != null
                        && (options.optBoolean("forceInput", false) || options.optBoolean("defaultInput", false));
                String type = typeValue instanceof JSONArray ? "COMBO" : typeString(typeValue);
                String widgetType = options == null ? "" : options.optString("widget", "");
                JSONArray declaredOptions = options == null ? null : options.optJSONArray("options");
                boolean widget = !forceInput && (typeValue instanceof JSONArray || isWidgetType(type)
                        || !widgetType.isBlank() || declaredOptions != null);
                String effectiveWidgetType = typeValue instanceof JSONArray ? "COMBO"
                        : (!widgetType.isBlank() ? widgetType : type);
                boolean hasDefault = options != null && options.has("default");
                Object defaultValue = hasDefault ? copyValue(options.opt("default")) : null;
                if (!hasDefault && typeValue instanceof JSONArray && !((JSONArray) typeValue).isEmpty()) {
                    hasDefault = true;
                    defaultValue = copyValue(((JSONArray) typeValue).opt(0));
                }
                if (!hasDefault && declaredOptions != null && !declaredOptions.isEmpty()) {
                    Object firstOption = declaredOptions.opt(0);
                    if (firstOption instanceof JSONObject && ((JSONObject) firstOption).has("key")) {
                        firstOption = ((JSONObject) firstOption).opt("key");
                    }
                    if (firstOption != null && firstOption != JSONObject.NULL) {
                        hasDefault = true;
                        defaultValue = copyValue(firstOption);
                    }
                }
                InputSpec input = new InputSpec(name, type, widget, effectiveWidgetType, result.size(),
						"required".equals(category), hasDefault, defaultValue, optionValues);
                if ("COMFY_DYNAMICCOMBO_V3".equals(type)) input.dynamicOptions = declaredOptions;
                result.add(input);
            }
        }
        return result;
    }

    private static List<InputSpec> dynamicChildren(InputSpec parent, Object selected) {
        List<InputSpec> result = new ArrayList<>();
        for (int i = 0; parent.dynamicOptions != null && i < parent.dynamicOptions.length(); i++) {
            JSONObject option = parent.dynamicOptions.optJSONObject(i);
            if (option == null || !java.util.Objects.equals(option.opt("key"), selected)) continue;
            JSONObject info = new JSONObject().put("dynamic", new JSONObject()
                    .put("input", option.optJSONObject("inputs")));
            for (InputSpec child : allInputSpecs(info, "dynamic")) {
                InputSpec prefixed = new InputSpec(parent.name + "." + child.name, child.type,
                        child.widget, child.widgetType, child.index, child.required,
                        child.hasDefault, child.defaultValue, child.optionValues);
                prefixed.dynamicOptions = child.dynamicOptions;
                result.add(prefixed);
            }
            break;
        }
        return result;
    }

    private static List<InputSpec> expandedInputSpecs(JSONObject objectInfo, String classType, JSONObject inputs) {
        List<InputSpec> result = new ArrayList<>(allInputSpecs(objectInfo, classType));
        for (int i = 0; i < result.size(); i++) {
            InputSpec spec = result.get(i);
            Object selected = inputs.has(spec.name) ? inputs.opt(spec.name) : spec.defaultValue;
            result.addAll(i + 1, dynamicChildren(spec, selected));
        }
        return result;
    }

    public static List<Object> getInputOptions(JSONObject objectInfo, String classType, String inputName,
            JSONObject inputs) {
        for (InputSpec input : expandedInputSpecs(objectInfo, classType, inputs)) {
            if (input.name.equals(inputName)) return Collections.unmodifiableList(input.optionValues);
        }
        return Collections.emptyList();
    }

	/**
	 * Returns the literal choices declared for a ComfyUI input. Supports legacy
	 * combo arrays, current COMBO definitions, and dynamic-combo objects whose
	 * executable value is stored in {@code key}.
	 */
	public static List<Object> getInputOptions(JSONObject objectInfo, String classType, String inputName) {
		for (InputSpec input : allInputSpecs(objectInfo, classType)) {
			if (input.name.equals(inputName)) {
				return Collections.unmodifiableList(new ArrayList<>(input.optionValues));
			}
		}
		return Collections.emptyList();
	}

	/**
	 * Identifies standard ComfyUI filename-list inputs whose choices come from a
	 * model folder. {@code /object_info} only exposes the expanded filenames, so
	 * this preserves the folder source for clients that support dynamic
	 * {@code #{folder}} selectors.
	 */
	public static String getInputOptionSource(String classType, String inputName) {
		String node = classType == null ? "" : classType.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
		String input = inputName == null ? "" : inputName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
		String folder = null;
		switch (input) {
		case "loraname":
			folder = "loras";
			break;
		case "ckptname":
		case "checkpointname":
			folder = "checkpoints";
			break;
		case "vaename":
			folder = "vae";
			break;
		case "controlnetname":
			folder = "controlnet";
			break;
		case "unetname":
		case "diffusionmodelname":
			folder = "diffusion_models";
			break;
		case "stylemodelname":
			folder = "style_models";
			break;
		case "gligenname":
			folder = "gligen";
			break;
		case "embeddingname":
			folder = "embeddings";
			break;
		case "hypernetworkname":
			folder = "hypernetworks";
			break;
		case "clipname":
		case "clipname1":
		case "clipname2":
		case "clipname3":
			folder = node.contains("clipvision") ? "clip_vision" : "text_encoders";
			break;
		case "modelname":
			if (node.contains("upscalemodelloader")) {
				folder = "upscale_models";
			} else if (node.contains("diffusionmodel") || node.contains("unetloader")) {
				folder = "diffusion_models";
			} else if (node.contains("ipadapter")) {
				folder = "ipadapter";
			}
			break;
		case "photomakermodelname":
			folder = "photomaker";
			break;
		default:
			break;
		}
		return folder == null ? null : "#{" + folder + "}";
	}

	private static List<Object> optionValues(Object typeValue, JSONObject metadata) {
		JSONArray declared = typeValue instanceof JSONArray ? (JSONArray) typeValue
				: metadata == null ? null : metadata.optJSONArray("options");
		if (declared == null || declared.isEmpty()) {
			return Collections.emptyList();
		}
		List<Object> values = new ArrayList<>();
		for (int i = 0; i < declared.length(); i++) {
			Object value = declared.opt(i);
			if (value instanceof JSONObject) {
				JSONObject option = (JSONObject) value;
				value = option.has("key") ? option.opt("key") : option.opt("value");
			}
			if (value != null && value != JSONObject.NULL && !(value instanceof JSONArray)
					&& !(value instanceof JSONObject)) {
				values.add(copyValue(value));
			}
		}
		return values;
	}

    private static String inputType(JSONObject objectInfo, String classType, String inputName) {
        for (InputSpec input : allInputSpecs(objectInfo, classType)) {
            if (input.name.equals(inputName)) {
                return input.type;
            }
        }
        return "*";
    }

    private static String outputType(JSONObject objectInfo, String classType, int outputSlot) {
        JSONObject nodeInfo = objectInfo == null ? null : objectInfo.optJSONObject(classType);
        JSONArray outputs = nodeInfo == null ? null : nodeInfo.optJSONArray("output");
        return outputs == null || outputSlot < 0 || outputSlot >= outputs.length()
                ? "*"
                : typeString(outputs.opt(outputSlot));
    }

    private static boolean valueMatchesSpec(Object value, InputSpec spec) {
        if (value == null || value == JSONObject.NULL) {
            return true;
        }
        String type = spec.type.toUpperCase();
        if ("INT".equals(type)) {
            return value instanceof Number && Math.rint(((Number) value).doubleValue()) == ((Number) value).doubleValue();
        }
        if ("FLOAT".equals(type)) {
            return value instanceof Number;
        }
        if ("BOOLEAN".equals(type)) {
            return value instanceof Boolean;
        }
        if ("STRING".equals(type) || "COMBO".equals(type)) {
            return value instanceof String;
        }
        return true;
    }

    private static Object widgetValue(Object value) {
        return widgetValue(value, null);
    }

    private static Object widgetValue(Object value, InputSpec spec) {
        if (value instanceof JSONArray) {
            JSONObject wrapped = new JSONObject().put("__value__", copy((JSONArray) value));
            if (spec != null && "CURVE".equalsIgnoreCase(spec.widgetType)) {
                wrapped.put("__type__", "CURVE");
            }
            return wrapped;
        }
        return copyValue(value);
    }

    private static JSONObject findInput(JSONArray inputs, String name) {
        for (int i = 0; inputs != null && i < inputs.length(); i++) {
            JSONObject input = inputs.optJSONObject(i);
            if (input != null && name.equals(input.optString("name"))) {
                return input;
            }
        }
        return null;
    }

    private static boolean isWidgetType(String type) {
        return BUILTIN_WIDGET_TYPES.contains(type == null ? "" : type.toUpperCase());
    }

    private static boolean isWildcard(String type) {
        return type == null || type.isBlank() || "*".equals(type);
    }

    private static boolean sameType(String left, String right) {
        return left != null && right != null && left.equalsIgnoreCase(right);
    }

    private static boolean compatible(String left, String right) {
        if (isWildcard(left) || isWildcard(right)) {
            return true;
        }
        for (String a : left.split(",")) {
            for (String b : right.split(",")) {
                if (a.trim().equalsIgnoreCase(b.trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String typeString(Object value) {
        if (value instanceof JSONArray) {
            JSONArray values = (JSONArray) value;
            List<String> strings = new ArrayList<>();
            for (int i = 0; i < values.length(); i++) {
                strings.add(String.valueOf(values.opt(i)));
            }
            return String.join(",", strings);
        }
        return value == null || value == JSONObject.NULL ? "*" : String.valueOf(value);
    }

    private static final class InputSpec {
        final String name;
        final String type;
        final boolean widget;
        final String widgetType;
        final int index;
        final boolean required;
        final boolean hasDefault;
        final Object defaultValue;
		final List<Object> optionValues;
        JSONArray dynamicOptions;

        InputSpec(String name, String type, boolean widget, String widgetType, int index) {
			this(name, type, widget, widgetType, index, false, false, null, Collections.emptyList());
        }

        InputSpec(String name, String type, boolean widget, String widgetType, int index,
				boolean required, boolean hasDefault, Object defaultValue, List<Object> optionValues) {
            this.name = name;
            this.type = type;
            this.widget = widget;
            this.widgetType = widgetType;
            this.index = index;
            this.required = required;
            this.hasDefault = hasDefault;
            this.defaultValue = defaultValue;
			this.optionValues = optionValues == null ? Collections.emptyList() : optionValues;
        }
    }

    private static final class Link {
        final String id;
        final String originId;
        final int originSlot;
        final String targetId;
        final int targetSlot;

        Link(String id, String originId, int originSlot, String targetId, int targetSlot) {
            this.id = id;
            this.originId = originId;
            this.originSlot = originSlot;
            this.targetId = targetId;
            this.targetSlot = targetSlot;
        }

        static Link parse(Object value) {
            if (value instanceof JSONArray) {
                JSONArray link = (JSONArray) value;
                if (link.length() < 5) {
                    return null;
                }
                return new Link(String.valueOf(link.opt(0)), String.valueOf(link.opt(1)), link.optInt(2),
                        String.valueOf(link.opt(3)), link.optInt(4));
            }
            if (value instanceof JSONObject) {
                JSONObject link = (JSONObject) value;
                return new Link(String.valueOf(link.opt("id")), String.valueOf(link.opt("origin_id")),
                        link.optInt("origin_slot"), String.valueOf(link.opt("target_id")),
                        link.optInt("target_slot"));
            }
            return null;
        }
    }
}
