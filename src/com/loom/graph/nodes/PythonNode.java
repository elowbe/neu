package com.loom.graph.nodes;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.ModelStorage;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Runs Python in a subprocess. JSON object {@code inputs} is passed to the script
 * as a dict {@code inputs}; the script must populate dict {@code outputs} (or
 * reassign {@code outputs}) with JSON-serializable values. Result is exposed as
 * {@code outputs} {@link JSONObject}.
 * <p>
 * Dynamic pins {@code (type) name} (same convention as {@link ScriptNode}) are
 * merged as top-level keys into the inputs JSON before execution.
 */
public class PythonNode extends Node {
    {
        nodeDescription = "Runs Python source in a subprocess with JSON inputs and dynamically named input bindings, reads JSON outputs, and exposes script errors. Python command and timeout are configurable through node properties.";
    }


	private static final String RUNNER_SCRIPT = """
			import json
			import sys

			def _main():
			    inputs_path, outputs_path, user_path = sys.argv[1], sys.argv[2], sys.argv[3]
			    with open(inputs_path, encoding="utf-8") as f:
			        inputs = json.load(f)
			    outputs = {}
			    with open(user_path, encoding="utf-8") as f:
			        user_code = f.read()
			    ns = {"inputs": inputs, "outputs": outputs, "json": json}
			    exec(compile(user_code, user_path, "exec"), ns, ns)
			    out = ns.get("outputs", outputs)
			    if not isinstance(out, dict):
			        out = {"result": out}
			    with open(outputs_path, "w", encoding="utf-8") as f:
			        json.dump(out, f)

			if __name__ == "__main__":
			    _main()
			""";

	public PythonNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, JSONObject.class, "inputs", IOState.INPUT, false));
		getAttribute("inputs").setValue(new JSONObject());
		addAttribute(new Attribute(this, String.class, "script", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "outputs", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "python_error", IOState.OUTPUT, false));
		properties.put("script", "");
		String defPy = System.getProperty("os.name", "").toLowerCase().contains("win") ? "python" : "python3";
		properties.put("pythonCommand", defPy);
		properties.put("pythonTimeoutMs", 60_000L);
		category = Constants.CATAGORY_PYTHON;
	}

	@Override
	public void execute() {
		JSONObject inputs = new JSONObject();
		Object inAttr = getAttribute("inputs").getValue();
		if (inAttr instanceof JSONObject) {
			try {
				inputs = new JSONObject(((JSONObject) inAttr).toString());
			} catch (Exception ignored) {
				inputs = new JSONObject();
			}
		}

		for (Attribute attr : getAttributes()) {
			String attrName = attr.label;
			if (attrName.startsWith("(") && attrName.contains(")")) {
				String type = attrName.substring(1, attrName.indexOf(")")).trim();
				String name = attrName.substring(attrName.indexOf(")") + 1).trim();
				Object value = attr.getValue();
				if (value != null) {
					if (value instanceof Float[]) {
						inputs.put(name, new JSONArray((Float[]) value));
					} else {
						inputs.put(name, value);
					}
				}
			}
		}

		Path runnerFile = null;
		Path userFile = null;
		Path inFile = null;
		Path outFile = null;
		try {
			Path tmp = Files.createTempDirectory("loom_python_");
			runnerFile = tmp.resolve("runner.py");
			userFile = tmp.resolve("user.py");
			inFile = tmp.resolve("inputs.json");
			outFile = tmp.resolve("outputs.json");

			Files.writeString(runnerFile, RUNNER_SCRIPT, StandardCharsets.UTF_8);

			String script = "";
			if (getAttribute("script").getValue() != null) {
				script = getAttribute("script").getValue().toString();
			} else {
				script = properties.optString("script", "");
			}
			Files.writeString(userFile, script, StandardCharsets.UTF_8);
			Files.writeString(inFile, inputs.toString(), StandardCharsets.UTF_8);

			String pythonCmd = properties.optString("pythonCommand", "python3");
			long timeoutMs = properties.optLong("pythonTimeoutMs", 60_000L);
			if (timeoutMs <= 0) {
				timeoutMs = 60_000L;
			}

			List<String> command = new ArrayList<>();
			command.add(pythonCmd);
			command.add(runnerFile.toAbsolutePath().toString());
			command.add(inFile.toAbsolutePath().toString());
			command.add(outFile.toAbsolutePath().toString());
			command.add(userFile.toAbsolutePath().toString());

			ProcessBuilder pb = new ProcessBuilder(command);
			pb.redirectErrorStream(false);
			ModelStorage.configure(pb);
			Process proc = pb.start();

			ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
			Thread drainErr = new Thread(() -> {
				try {
					proc.getErrorStream().transferTo(errBuf);
				} catch (IOException ignored) {
				}
			}, "loom-python-stderr");
			drainErr.setDaemon(true);
			drainErr.start();

			boolean finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
			if (!finished) {
				proc.destroyForcibly();
				try {
					drainErr.join(2000);
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
				}
				String stderr = errBuf.toString(StandardCharsets.UTF_8);
				setAttributeValue("python_error", "Python timed out after " + timeoutMs + " ms. stderr: " + stderr);
				setAttributeValue("outputs", new JSONObject());
				return;
			}
			try {
				drainErr.join();
			} catch (InterruptedException ie) {
				Thread.currentThread().interrupt();
			}
			String stderr = errBuf.toString(StandardCharsets.UTF_8);
			int code = proc.exitValue();
			if (code != 0) {
				setAttributeValue("python_error", "Python exited with code " + code + ". stderr: " + stderr);
				setAttributeValue("outputs", new JSONObject());
				return;
			}

			if (!Files.isRegularFile(outFile)) {
				setAttributeValue("python_error", "Python produced no outputs file. stderr: " + stderr);
				setAttributeValue("outputs", new JSONObject());
				return;
			}

			String outJson = Files.readString(outFile, StandardCharsets.UTF_8);
			JSONObject outputs = new JSONObject(outJson.isBlank() ? "{}" : outJson);
			setAttributeValue("outputs", outputs);
			String errMsg = stderr.isBlank() ? null : stderr.trim();
			setAttributeValue("python_error", errMsg);
		} catch (Exception e) {
			setAttributeValue("python_error", "Python execution failed: " + e.getMessage());
			setAttributeValue("outputs", new JSONObject());
			e.printStackTrace();
		} finally {
			deleteQuietly(runnerFile);
			deleteQuietly(userFile);
			deleteQuietly(inFile);
			deleteQuietly(outFile);
			if (runnerFile != null && runnerFile.getParent() != null) {
				deleteDirQuietly(runnerFile.getParent());
			}
		}
	}

	private static void deleteQuietly(Path p) {
		if (p == null) {
			return;
		}
		try {
			Files.deleteIfExists(p);
		} catch (IOException ignored) {
		}
	}

	private static void deleteDirQuietly(Path dir) {
		if (dir == null || !Files.isDirectory(dir)) {
			return;
		}
		try {
			try (var stream = Files.list(dir)) {
				stream.forEach(PythonNode::deleteQuietly);
			}
			Files.deleteIfExists(dir);
		} catch (IOException ignored) {
		}
	}

	@Override
	public void onGraphReset() {
		// no GPU resources
	}
}
