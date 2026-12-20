package com.neoloom.main;

import java.util.ArrayList;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.ModuleNode;

/**
 * Computes the editor-persisted state of a graph without serializing it.
 *
 * <p>The regular .neu serializer must escape every embedded module graph into a
 * new String. Calling it once per tab per second was responsible for continuous
 * multi-megabyte allocation. This fingerprint walks the small, visible graph
 * state and uses each ModuleNode's cached definition token instead.</p>
 */
final class GraphStateFingerprint {
	private static final long OFFSET_BASIS = 0xcbf29ce484222325L;
	private static final long PRIME = 0x100000001b3L;

	private GraphStateFingerprint() {
	}

	static long compute(Graph graph) {
		long hash = OFFSET_BASIS;
		if (graph == null) {
			return mix(hash, 0);
		}
		for (Node node : graph.getNodeList()) {
			hash = mix(hash, node == null ? 0 : compute(node));
		}
		return hash;
	}

	/** The persisted state of one node, so history can find what changed without serializing the rest. */
	static long compute(Node node) {
		long hash = OFFSET_BASIS;
		hash = mix(hash, hashString(node.getClass().getName()));
		hash = mix(hash, node.getID());
		for (Attribute attribute : node.getAttributes()) {
			hash = mix(hash, hashAttribute(attribute));
		}
		hash = mix(hash, hashProperties(node));
		if (node instanceof ModuleNode module) {
			hash = mix(hash, module.getDefinitionFingerprint());
		}
		return hash;
	}

	private static long hashAttribute(Attribute attribute) {
		long hash = OFFSET_BASIS;
		hash = mix(hash, hashString(attribute.label));
		hash = mix(hash, hashString(attribute.getType() == null ? null : attribute.getType().getName()));
		hash = mix(hash, attribute.isInput() ? 1 : 2);
		hash = mix(hash, attribute.required ? 1 : 0);
		hash = mix(hash, hashString(attribute.options));
		hash = mix(hash, hashString(attribute.getOptionSource()));
		if (attribute.isInput()) {
			Attribute connected = attribute.getConnected();
			if (connected == null) {
				hash = mix(hash, 0);
			} else {
				hash = mix(hash, connected.parent.getID());
				hash = mix(hash, hashString(connected.label));
			}
		}
		return hash;
	}

	private static long hashProperties(Node node) {
		JSONObject properties = node.properties;
		ArrayList<String> keys = new ArrayList<>(properties.keySet());
		keys.sort(String::compareTo);
		long hash = OFFSET_BASIS;
		for (String key : keys) {
			if (node instanceof ModuleNode && "graph".equals(key)) {
				continue;
			}
			hash = mix(hash, hashString(key));
			hash = mix(hash, hashValue(properties.opt(key)));
		}
		return hash;
	}

	private static long hashValue(Object value) {
		long hash = OFFSET_BASIS;
		if (value == null || value == JSONObject.NULL) {
			return mix(hash, 0);
		}
		if (value instanceof JSONObject object) {
			ArrayList<String> keys = new ArrayList<>(object.keySet());
			keys.sort(String::compareTo);
			for (String key : keys) {
				hash = mix(hash, hashString(key));
				hash = mix(hash, hashValue(object.opt(key)));
			}
			return hash;
		}
		if (value instanceof JSONArray array) {
			for (int i = 0; i < array.length(); i++) {
				hash = mix(hash, hashValue(array.opt(i)));
			}
			return hash;
		}
		return mix(hash, hashString(String.valueOf(value)));
	}

	private static long hashString(String value) {
		if (value == null) {
			return 0;
		}
		long hash = OFFSET_BASIS;
		for (int i = 0; i < value.length(); i++) {
			hash ^= value.charAt(i);
			hash *= PRIME;
		}
		return hash;
	}

	private static long mix(long hash, long value) {
		hash ^= value;
		return hash * PRIME;
	}
}
