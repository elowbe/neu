package com.loom.graph.nodes;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.modelmodules.ModelPackage;
import com.loom.modelmodules.ModelRuntime;
import com.loom.modelmodules.ModelTrust;

/** Ports are serialized by Node along with the embedded definition. Never run code during discovery. */
public final class ModelTaskNode extends Node {
	private final AtomicLong generation = new AtomicLong();
	public volatile String progress = "";

	public ModelTaskNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_LOCAL_MODELS;
		nodeDescription = "Embedded Python model. Generate typed instances through Project > Model Modules or stage_model_module.";
	}

	@Override public void reset() {
		generation.incrementAndGet();
		progress = "";
		super.reset();
	}

	@Override public void execute() {
		long run = generation.incrementAndGet();
		var scope = ModelTrust.Scope.from(getGraph());
		boolean running = getGraph().isRunning;
		try {
			ModelPackage pack = new ModelPackage(properties.getJSONObject(ModelPackage.KEY));
			ModelPackage.require(pack.digest.equals(properties.getString("digest")), "Model changed. Regenerate and review it.");
			Map<String,Object> args = new HashMap<>();
			for (Attribute attr : getAttributes()) {
				if (attr.isInput() && attr.getValue() != null) args.put(attr.label,attr.getValue());
			}
			Map<String,Object> result = ModelRuntime.execute(pack,properties.getString("operation"),args,
					() -> run != generation.get() || running && !getGraph().isRunning, s -> {
						progress = s;
						if (scope.release() != null) scope.release().report(s);
					}, scope);
			if (generation.get() == run) {
				result.forEach(this::setAttribute);
				progress = result.get("status").toString();
			}
		} catch (Exception failure) {
			if (generation.get() == run) {
				for (Attribute attr : getAttributes()) if (attr.isOutput()) attr.setValue(null);
				progress = "Failed";
				setAttribute("status",progress);
				setAttribute("error",failure.toString());
				if (scope.release() != null) System.err.println("Model failed: " + failure);
			}
		} finally {
			if (scope.release() != null) scope.release().report("");
		}
	}
}
