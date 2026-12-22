package com.loom.modelmodules;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;
import org.json.JSONObject;
import com.loom.graph.Graph;
import com.loom.graph.nodes.*;

/** Shared by the authoring window and agent. Publication never overwrites hand edits. */
public final class ModelModules {
	private ModelModules() {}

	public static JSONObject example() {
		String weights = "{\"weights\":[0.8,-0.5],\"bias\":-0.1}";
		JSONObject doc = new JSONObject("""
				{"schema":1,"id":"linear","version":"1","task":"classify","license":"MIT","weightsLicense":"MIT",
				 "inputs":[{"name":"x","type":"number","default":2},{"name":"y","type":"number","default":1}],
				 "outputs":[{"name":"label","type":"string"},{"name":"score","type":"number"}],
				 "profiles":{"cpu":{}},"variants":{"small":[{"path":"model/weights.json"}]},"companions":true}
				""");
		doc.getJSONObject("variants").getJSONArray("small").getJSONObject(0)
				.put("inline",Base64.getEncoder().encodeToString(weights.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
				.put("sha256",ModelPackage.hash(weights));
		return doc.put("adapter","""
				import json
				from pathlib import Path

				def load(ctx):
				    return json.loads((Path(ctx['folder']) / 'model/weights.json').read_text())

				def infer(model, task, inputs, ctx):
				    a, b = model['weights']
				    score = a * inputs['x'] + b * inputs['y'] + model['bias']
				    return {'score': score, 'label': 'positive' if score >= 0 else 'negative'}
				""");
	}

	public static Map<String,Object> test(ModelPackage pack, JSONObject inputs, JSONObject expected,
			BooleanSupplier cancelled, Consumer<String> progress) throws Exception {
		return test(pack, inputs, expected, cancelled, progress, ModelTrust.STANDALONE);
	}

	public static Map<String,Object> test(ModelPackage pack, JSONObject inputs, JSONObject expected,
			BooleanSupplier cancelled, Consumer<String> progress, ModelTrust.Scope scope) throws Exception {
		Graph graph = Graph.fromJSON(new JSONObject(pack.graph("infer").toString()));
		scope.bind(graph);
		Set<String> remaining = new HashSet<>(inputs.keySet());
		ModelTaskNode task = null;
		for (var node : graph.getNodeList()) {
			if (node instanceof ModuleInputNode port && remaining.remove(port.label))
				port.properties.put("quick_value", inputs.get(port.label));
			if (node instanceof ModelTaskNode run) task = run;
		}
		ModelPackage.require(remaining.isEmpty(), "Unknown inputs " + remaining);
		Objects.requireNonNull(task, "Model node did not load");
		Thread runner = Thread.ofPlatform().daemon().name("model-test").start(graph::execute);
		try {
			String last = "";
			while (runner.isAlive()) {
				if (cancelled.getAsBoolean()) throw new InterruptedException("Cancelled");
				if (!task.progress.equals(last)) progress.accept(last = task.progress);
				runner.join(100);
			}
			Object error = task.getAttribute("error").getValue();
			if (error != null && !error.toString().isBlank()) throw new IOException(error.toString());
			Map<String,Object> result = new LinkedHashMap<>();
			for (var node : graph.getNodeList()) if (node instanceof ModuleOutputNode output)
				result.put(output.label,output.getAttribute("value").getValue());
			ModelPackage.require("Complete".equals(result.get("status")), "Model task did not complete");
			for (String key : expected.keySet()) {
				Object actual = result.get(key), target = expected.get(key);
				boolean matches = actual instanceof Number a && target instanceof Number b
						? Math.abs(a.doubleValue() - b.doubleValue()) <= 1e-6
						: actual instanceof JSONObject object ? object.similar(target) : target.equals(actual);
				ModelPackage.require(matches, "Expected " + key + " = " + target + ", got " + actual);
			}
			return result;
		} finally { graph.reset(); }
	}

	public static synchronized List<String> publish(ModelPackage pack, Path root) throws IOException {
		Files.createDirectories(root);
		Path ai = root.resolve("ai");
		if (Files.isSymbolicLink(root) || Files.isSymbolicLink(ai)) throw new IOException("Unexpected module folder link");
		Files.createDirectories(ai);
		String name = pack.id;
		Path folder = ai.resolve(name);
		if (Files.exists(folder,LinkOption.NOFOLLOW_LINKS)) {
			name += "-" + pack.digest.substring(0,12);
			folder = ai.resolve(name);
		}
		if (Files.exists(folder,LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(folder.toString());
		Path staging = Files.createTempDirectory(ai,".staging-");
		List<String> names = new ArrayList<>();
		try {
			for (String op : pack.json().optBoolean("companions") ? List.of("infer","prepare","load") : List.of("infer")) {
				String leaf = op.equals("infer") ? pack.task : op;
				Files.writeString(staging.resolve(leaf + ".neu"),pack.graph(op).toString(2));
				names.add("ai/" + name + "/" + leaf);
			}
			Files.move(staging,folder);
			return names;
		} finally { WorkerProcess.remove(staging); }
	}
}
