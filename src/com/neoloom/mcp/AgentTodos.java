package com.neoloom.mcp;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

import org.json.JSONArray;
import org.json.JSONObject;

import com.neoloom.mcp.McpServer.ToolResult;

/** One run's ordered checklist. The first unfinished item is the current task. */
public final class AgentTodos {
	public static final String TOOL = "update_todos";
	private static final int MAX_ITEMS = 12;
	private static final int MAX_LABEL = 48;

	static final String INSTRUCTIONS = """

			For multi-step implementation work, start by calling Neu's update_todos with an ordered list of \
			short actions (2–6 words each) and completed=0. This is a live checklist. Keep plans, explanations \
			and reasoning out of it. After each item finishes, immediately call update_todos with the new total \
			completed, omitting items unless the work changes. The first unfinished item shows as current. \
			Mark the last item done before replying only if the work really finished. Skip this for simple \
			questions. Do not repeat the checklist in chat.
			""";

	public record Snapshot(List<String> items, int completed) {
		public Snapshot {
			items = List.copyOf(items);
		}

		public boolean done() {
			return completed == items.size();
		}

		public float fraction() {
			return (float) completed / items.size();
		}
	}

	private volatile Snapshot snapshot;

	/** Null until the agent publishes its first list. */
	public Snapshot snapshot() {
		return snapshot;
	}

	static McpServer.Tool tool(Function<String, AgentTodos> lookup, Predicate<String> canDelegate) {
		JSONObject items = NeuMcpTools.prop("array", "Short actions in order. Omit to keep the current list.")
				.put("minItems", 1).put("maxItems", MAX_ITEMS)
				.put("items", new JSONObject().put("type", "string").put("minLength", 1).put("maxLength", MAX_LABEL));
		JSONObject completed = NeuMcpTools.prop("integer", "Total items finished from the start of the list.")
				.put("minimum", 0).put("maximum", MAX_ITEMS);
		return new McpServer.Tool(TOOL, "Update checklist",
				"Show implementation progress above the user's input. Start with items and completed=0, "
						+ "then update completed after each task. The next item becomes current.",
				NeuMcpTools.schema(new JSONObject().put("items", items).put("completed", completed), "completed"),
				null, (args, context) -> {
					AgentTodos todos = lookup.apply(context.token());
					if (todos == null) return ToolResult.error("This run ended.");
					return todos.update(args, canDelegate.test(context.token()));
				}, context -> lookup.apply(context.token()) != null);
	}

	/** Validate a complete update before publishing it to the chat. */
	public ToolResult update(JSONObject args) {
		return update(args, false);
	}

	private synchronized ToolResult update(JSONObject args, boolean canDelegate) {
		List<String> items;
		if (!args.isNull("items")) {
			JSONArray labels = args.optJSONArray("items");
			if (labels == null || labels.isEmpty() || labels.length() > MAX_ITEMS) {
				return ToolResult.error("Provide 1 to " + MAX_ITEMS + " items.");
			}
			items = new ArrayList<>();
			for (Object value : labels) {
				if (!(value instanceof String label) || label.isBlank() || label.length() > MAX_LABEL) {
					return ToolResult.error("Each item must be a short action of up to " + MAX_LABEL + " characters.");
				}
				items.add(label.strip().replaceAll("\\s+", " "));
			}
		} else if (snapshot != null) {
			items = snapshot.items();
		} else {
			return ToolResult.error("Include items on the first update.");
		}
		double count = args.optDouble("completed", Double.NaN);
		if (count < 0 || count > items.size() || count != Math.rint(count)) {
			return ToolResult.error("completed must be a whole number from 0 to " + items.size() + ".");
		}
		boolean advanced = snapshot != null && count > snapshot.completed();
		snapshot = new Snapshot(items, (int) count);
		return ToolResult.ok(snapshot.completed() + "/" + items.size() + " complete."
				+ (snapshot.done() ? "" : " Current: " + items.get(snapshot.completed()))
				+ (advanced && !snapshot.done() && canDelegate
						? " Use spawn_subagent if an independent task or review can now run in parallel." : ""));
	}
}
