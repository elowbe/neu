package com.neoloom.mcp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import com.neoloom.mcp.McpServer.Tool;

/** The same grant drives MCP dispatch, the parent's catalog and the child's visible access list. */
record SubagentAccess(Map<String, Tool> tools, Map<String, List<String>> byServer) {
	private static final Set<String> FIELDS = Set.of("task", "model", "allow_servers", "deny_servers",
			"allow_tools", "deny_tools");

	static JSONObject schema() {
		return NeuMcpTools.schema(new JSONObject()
				.put("task", NeuMcpTools.prop("string", "Self-contained assignment with context and expected result."))
				.put("allow_servers", names("Only these servers, e.g. neu, comfyui, blender or configured names. Empty grants none."))
				.put("deny_servers", names("Exclude these servers and all their tools, including any explicitly allowed tools."))
				.put("allow_tools", names("Only these exact published names within allowed servers. Empty grants no tools."))
				.put("deny_tools", names("Exclude these exact tool names. Exclusions always win.")), "task");
	}

	private static JSONObject names(String description) {
		return NeuMcpTools.prop("array", description).put("items", new JSONObject().put("type", "string"));
	}

	static SubagentAccess catalog(List<Tool> available, McpConnections servers) {
		Map<String, Tool> tools = new LinkedHashMap<>();
		Map<String, List<String>> groups = new LinkedHashMap<>();
		for (Tool tool : available) {
			String name = tool.name();
			if (AgentTodos.TOOL.equals(name) || "spawn_subagent".equals(name) || "wait_subagent".equals(name)
					|| "list_subagent_tools".equals(name)) continue;
			tools.put(name, tool);
			groups.computeIfAbsent(servers.serverFor(name), key -> new ArrayList<>()).add(name);
		}
		groups.replaceAll((server, names) -> names.stream().sorted().toList());
		return new SubagentAccess(Collections.unmodifiableMap(tools), Collections.unmodifiableMap(groups));
	}

	SubagentAccess select(JSONObject args) {
		// Reject misspelled permission fields instead of silently granting the default access.
		for (String field : args.keySet()) {
			if (!FIELDS.contains(field)) throw new IllegalArgumentException("Unknown spawn_subagent option: " + field);
		}
		Set<String> servers = selected(args, "servers", byServer.keySet());
		Set<String> names = selected(args, "tools", tools.keySet());
		Map<String, Tool> granted = new LinkedHashMap<>();
		Map<String, List<String>> groups = new LinkedHashMap<>();
		byServer.forEach((server, aliases) -> {
			if (!servers.contains(server)) return;
			List<String> allowed = aliases.stream().filter(names::contains).toList();
			if (allowed.isEmpty()) return;
			groups.put(server, allowed);
			for (String alias : allowed) granted.put(alias, tools.get(alias));
		});
		return new SubagentAccess(Collections.unmodifiableMap(granted), Collections.unmodifiableMap(groups));
	}

	private static Set<String> selected(JSONObject args, String kind, Set<String> available) {
		Set<String> result = new HashSet<>(available);
		for (String key : List.of("allow_" + kind, "deny_" + kind)) {
			if (!args.has(key)) continue;
			JSONArray entries = args.optJSONArray(key);
			if (entries == null) throw new IllegalArgumentException(key + " must be an array of names.");
			boolean allow = key.startsWith("allow_");
			if (allow) result.clear();
			for (Object entry : entries) {
				if (!(entry instanceof String name) || !available.contains(name)) {
					throw new IllegalArgumentException("Unknown name in " + key + ": " + entry
							+ ". Use list_subagent_tools for available names.");
				}
				if (allow) result.add(name);
				else result.remove(name);
			}
		}
		return result;
	}
}
