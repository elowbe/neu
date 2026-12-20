package com.loom.comfyui;

import org.json.JSONObject;

import com.loom.FileLoader;

import org.json.JSONArray;

import java.io.IOException;
import java.util.*;

public class NodeInputParser {
	public static List<NodeInfo> parseNodes(String jsonString) {
		return parseNodes(jsonString, null);
	}

	/**
	 * Parses an API prompt and enriches scalar inputs with any choices declared by
	 * ComfyUI's {@code /object_info}. The prompt remains the source of current
	 * values; object info only supplies UI metadata.
	 */
	public static List<NodeInfo> parseNodes(String jsonString, JSONObject objectInfo) {
		JSONObject rootObject = new JSONObject(jsonString);
		List<NodeInfo> nodeList = new ArrayList<>();

		for (String nodeId : rootObject.keySet()) {
			try {
				JSONObject nodeData = rootObject.getJSONObject(nodeId);
				String classType = nodeData.getString("class_type");
				String title = "";
				if (nodeData.has("_meta") && nodeData.getJSONObject("_meta").has("title")) {
					title = nodeData.getJSONObject("_meta").getString("title");
				} else {
					title = classType;
				}

				Map<String, InputInfo> inputs = new LinkedHashMap<>();
				JSONObject inputsObject = nodeData.getJSONObject("inputs");
				for (String inputName : inputsObject.keySet()) {
					Object inputValue = inputsObject.get(inputName);
					InputInfo inputInfo = getInputInfo(inputName, inputValue);
					inputInfo.setOptions(ComfyWorkflowProcessor.getInputOptions(objectInfo, classType, inputName, inputsObject));
					inputInfo.optionSource = ComfyWorkflowProcessor.getInputOptionSource(classType, inputName);
					inputs.put(inputName, inputInfo);
				}

				nodeList.add(new NodeInfo(nodeId, classType, title, inputs));
			} catch (Exception e) {
				e.printStackTrace();
			}
		}

		// Execution IDs can be arbitrary-depth paths (for example 1:2:3).
		nodeList.sort((a, b) -> compareExecutionIds(a.id, b.id));

		return nodeList;
	}

	/**
	 * Stable natural ordering for top-level, nested, numeric, and string IDs.
	 */
	private static int compareExecutionIds(String left, String right) {
		String[] a = left == null ? new String[0] : left.split(":", -1);
		String[] b = right == null ? new String[0] : right.split(":", -1);
		for (int i = 0; i < Math.min(a.length, b.length); i++) {
			int cmp;
			try {
				cmp = Long.compare(Long.parseLong(a[i]), Long.parseLong(b[i]));
			} catch (NumberFormatException e) {
				cmp = a[i].compareTo(b[i]);
			}
			if (cmp != 0) return cmp;
		}
		return Integer.compare(a.length, b.length);
	}

	private static InputInfo getInputInfo(String name, Object value) {
		if (value instanceof JSONArray) {
			JSONArray jsonArray = (JSONArray) value;
			List<Object> arrayValue = new ArrayList<>();
			for (int i = 0; i < jsonArray.length(); i++) {
				arrayValue.add(jsonArray.get(i));
			}
			return new InputInfo(name, arrayValue, List.class);
		} else if (value instanceof String) {
			return new InputInfo(name, value, String.class);
		} else if (value instanceof Integer) {
			return new InputInfo(name, value, Integer.class);
		} else if (value instanceof Long) {
			return new InputInfo(name, value, Long.class);
		} else if (value instanceof java.math.BigInteger) {
			return new InputInfo(name, value, java.math.BigInteger.class);
		} else if (value instanceof Double) {
			return new InputInfo(name, value, Double.class);
		} else if (value instanceof Number) {
			return new InputInfo(name, ((Number) value).doubleValue(), Double.class);
		} else if (value instanceof Boolean) {
			return new InputInfo(name, value, Boolean.class);
		} else {
			return new InputInfo(name, value, Object.class);
		}
	}

	private static String getElementType(JSONArray jsonArray) {
		if (jsonArray.length() == 0) {
			return "Object";
		}
		Object firstElement = jsonArray.get(0);
		if (firstElement instanceof String) {
			return "String";
		} else if (firstElement instanceof Integer) {
			return "Integer";
		} else if (firstElement instanceof Long) {
			return "Long";
		} else if (firstElement instanceof Double) {
			return "Double";
		} else if (firstElement instanceof Boolean) {
			return "Boolean";
		} else {
			return "Object";
		}
	}

	public static void main(String[] args) throws IOException {
		String jsonString = FileLoader.loadExternalFile("workflows/text-to-image-flux-fp8.json"); // Your JSON string
																									// here
		try {
			List<NodeInfo> nodes = parseNodes(jsonString);
			for (NodeInfo node : nodes) {
				System.out.println("Node ID: " + node.id);
				System.out.println("Class Type: " + node.classType);
				System.out.println("Title: " + node.title);
				System.out.println("Inputs:");
				for (Map.Entry<String, InputInfo> input : node.inputs.entrySet()) {
					System.out.println("  " + input.getKey() + ": " + input.getValue());
				}
				System.out.println();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}
}
