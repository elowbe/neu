package com.loom.modelmodules;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.*;
import com.loom.graph.nodes.*;

/** The same inert, versioned document travels through authoring, review and graph serialization. */
public final class ModelPackage {
	public static final String KEY = "modelPackage";
	public static final String FORMAT = """
			One object per task. schema:1, id and task: lowercase slugs, version, license, weightsLicense,
			source (GitHub URL), commit (40 hex), adapter (Python source with load(ctx), infer(model,task,inputs,ctx),
			optional unload(model)). Optional helpers maps relative .py paths to embedded source. ctx has folder, device, precision, variant, output, progress(message).
			inputs and outputs are arrays of {name,type,default?,min?,max?,integer?}. Types string, number,
			boolean, json (object), image (PNG path). Return a dict by output name. Write PNGs under ctx['output'].
			variants maps slugs to arrays of {path,sha256,bytes?,url} (HTTPS, or inline base64 instead of url,
			or repo + revision + optional file for Hugging Face). Use [] for no weights.
			profiles maps cpu/cuda/mps to {os?,arch?,python?,precision?,requirements?}. os macos/windows/linux,
			arch arm64/x64, python major.minor, requirements array of name==version --hash=sha256:<hex> lines
			including transitive wheels. Use an array of profiles per device for different platforms. Optional companions true generates prepare and load alongside inference.
			""";
	public static final int LIMIT = 1024 * 1024;
	private static final Set<String> RESERVED = Set.of("enabled","enabled_","sync","_sync","error","device",
			"variant","keep-loaded","model-ref","device-used","model-folder","downloaded-bytes","status","nodeObj");
	public record Port(String name, Class<?> type, Object fallback, JSONObject spec) {
		public Object check(Object value) {
			if (type == Double.class && value instanceof Number number) {
				double x = number.doubleValue();
				require(Double.isFinite(x) && x >= spec.optDouble("min", -Double.MAX_VALUE)
						&& x <= spec.optDouble("max", Double.MAX_VALUE)
						&& (!spec.optBoolean("integer") || Math.rint(x) == x), "Invalid number for " + name);
				return x;
			}
			require(type.isInstance(value), "Expected " + type.getSimpleName() + " for " + name);
			return value;
		}
	}

	private final String encoded;
	public final String digest, id, task;
	public final List<Port> inputs, outputs;

	public ModelPackage(JSONObject json) {
		require(json.toString().length() <= LIMIT, "Package exceeds 1 MiB");
		encoded = canonical(json);
		require(encoded.getBytes(StandardCharsets.UTF_8).length <= LIMIT, "Package exceeds 1 MiB");
		digest = hash(encoded);
		require(json.getInt("schema") == 1, "Unsupported model schema");
		id = slug(json.getString("id"));
		task = slug(json.getString("task"));
		require(!Set.of("prepare","load").contains(task), "Reserved task name");
		for (String field : List.of("version","license","weightsLicense","adapter"))
			require(!json.getString(field).isBlank(), "Missing " + field);
		if (json.has("source")) require(json.getString("commit").matches("[a-f0-9]{40}"), "Pin source commit");
		if (json.has("helpers")) {
			JSONObject helpers = json.getJSONObject("helpers");
			for (String path : helpers.keySet()) {
				require(safePath(path) && path.endsWith(".py") && !path.equalsIgnoreCase("worker.py"),
						"Invalid helper path " + path);
				helpers.getString(path);
			}
		}
		Set<String> names = new HashSet<>(RESERVED);
		inputs = ports(json.getJSONArray("inputs"), names);
		outputs = ports(json.getJSONArray("outputs"), names);
		require(!outputs.isEmpty(), "Declare at least one output");
		JSONObject variants = json.getJSONObject("variants");
		require(!variants.isEmpty(), "Missing variant");
		for (String variant : variants.keySet()) {
			Set<String> paths = new HashSet<>();
			for (Object item : variants.getJSONArray(slug(variant))) {
				JSONObject file = (JSONObject) item;
				String path = file.getString("path");
				require(safePath(path) && paths.add(path.toLowerCase(Locale.ROOT)), "Unsafe or duplicate path " + path);
				require(file.getString("sha256").matches("[a-f0-9]{64}"), "Missing SHA-256 for " + path);
				require((file.has("inline") ? 1 : 0) + (file.has("url") ? 1 : 0) + (file.has("repo") ? 1 : 0)
						== 1, "Specify one source for " + path);
				if (file.has("url")) {
					java.net.URI url = java.net.URI.create(file.getString("url"));
					require("https".equals(url.getScheme()) && url.getHost() != null && url.getUserInfo() == null,
							"Use an HTTPS URL without credentials");
				}
				if (file.has("repo")) require(file.getString("repo").matches("[a-zA-Z0-9_-][\\w.-]*/[a-zA-Z0-9_-][\\w.-]*")
						&& file.getString("revision").matches("[a-f0-9]{40}") && safePath(file.optString("file",path)),
						"Pin Hugging Face revision and path");
				if (file.has("bytes")) require(file.get("bytes") instanceof Number && file.getLong("bytes") >= 0
						&& file.getDouble("bytes") == file.getLong("bytes"), "Invalid byte count");
			}
		}
		JSONObject profiles = json.getJSONObject("profiles");
		require(!profiles.isEmpty(), "Missing device profile");
		for (String device : profiles.keySet()) {
			require(Set.of("cpu","cuda","mps").contains(device), "Unknown device " + device);
			JSONArray candidates = candidates(profiles,device);
			require(!candidates.isEmpty(),"Missing profile for " + device);
			for (int i = 0; i < candidates.length(); i++) {
				JSONObject profile = candidates.getJSONObject(i);
				require(!profile.has("packages"), "Resolve packages into requirements first");
				if (profile.has("requirements")) for (Object r : profile.getJSONArray("requirements"))
					require(r instanceof String line && line.matches("[a-zA-Z0-9][\\w.-]*==[\\w.+-]+( --hash=sha256:[a-f0-9]{64})+"),
							"Pin all wheels and hashes: " + r);
			}
		}
	}

	static boolean safePath(String path) {
		return path.matches("[\\w.-]+(/[\\w.-]+)*") && Arrays.stream(path.split("/"))
				.noneMatch(part -> part.endsWith(".") || part.equalsIgnoreCase("receipt.json"));
	}

	private static String slug(String value) {
		require(value.matches("[a-z][a-z0-9-]{0,63}"), "Expected a lowercase slug: " + value);
		return value;
	}

	private static List<Port> ports(JSONArray array, Set<String> names) {
		List<Port> result = new ArrayList<>();
		for (int i = 0; i < array.length(); i++) {
			JSONObject p = array.getJSONObject(i);
			String name = p.getString("name");
			require(name.matches("[a-zA-Z][a-zA-Z0-9_-]{0,63}") && names.add(name), "Reserved or duplicate port " + name);
			Class<?> type = switch (p.getString("type")) {
				case "string" -> String.class;
				case "number" -> Double.class;
				case "boolean" -> Boolean.class;
				case "image" -> BufferedImage.class;
				case "json" -> JSONObject.class;
				default -> throw new IllegalArgumentException("Unknown type for " + name);
			};
			Port port = new Port(name, type, p.opt("default"), p);
			if (port.fallback != null) port.check(port.fallback);
			result.add(port);
		}
		return List.copyOf(result);
	}

	public static void require(boolean ok, String message) {
		if (!ok) throw new IllegalArgumentException(message);
	}

	public static String canonical(Object value) {
		StringJoiner join;
		if (value instanceof JSONObject obj) {
			join = new StringJoiner(",", "{", "}");
			for (String key : new TreeSet<>(obj.keySet()))
				join.add(JSONObject.quote(key) + ":" + canonical(obj.get(key)));
		} else if (value instanceof JSONArray array) {
			join = new StringJoiner(",", "[", "]");
			for (Object child : array) join.add(canonical(child));
		} else return JSONObject.valueToString(value);
		return join.toString();
	}

	public static String hash(String value) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException impossible) {
			throw new AssertionError(impossible);
		}
	}

	public JSONObject json() { return new JSONObject(encoded); }

	public static ModelPackage read(Path file) throws IOException {
		if (Files.isDirectory(file)) {
			JSONObject doc = new JSONObject(readText(file.resolve("model.json")));
			doc.put("adapter", readText(file.resolve("adapter.py")));
			for (String device : List.of("cpu","cuda","mps")) {
				Path lock = file.resolve("locks/" + device + ".json");
				if (Files.exists(lock)) doc.getJSONObject("profiles").put(device, new JSONObject(readText(lock)));
			}
			return new ModelPackage(doc);
		}
		JSONObject doc = new JSONObject(readText(file));
		if (!doc.has("nodes")) return new ModelPackage(doc);
		for (Object obj : doc.getJSONArray("nodes")) {
			JSONObject props = ((JSONObject) obj).getJSONObject("properties");
			if (props.has(KEY)) return new ModelPackage(props.getJSONObject(KEY));
		}
		throw new IOException("No embedded model package");
	}

	private static String readText(Path file) throws IOException {
		if (Files.size(file) > LIMIT * 4L) throw new IOException("File too large: " + file);
		return Files.readString(file);
	}

	static JSONArray candidates(JSONObject profiles, String device) {
		if (!profiles.has(device)) return new JSONArray();
		if (profiles.get(device) instanceof JSONArray array) return array;
		return new JSONArray().put(profiles.getJSONObject(device));
	}

	public List<String> devices(String requested) {
		return List.copyOf(profiles(requested).keySet());
	}

	public Map<String,JSONObject> profiles(String requested) {
		JSONObject profiles = json().getJSONObject("profiles");
		String name = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		String os = name.startsWith("mac") ? "macos" : name.startsWith("win") ? "windows" : "linux";
		String arch = System.getProperty("os.arch").replace("aarch64","arm64").replace("amd64","x64").replace("x86_64","x64");
		Map<String,JSONObject> devices = new LinkedHashMap<>();
		for (String d : List.of("cuda","mps","cpu")) {
			if (!requested.equals("auto") && !requested.equals(d)) continue;
			if (d.equals("mps") && !os.equals("macos") || d.equals("cuda") && os.equals("macos")) continue;
			for (Object value : candidates(profiles,d)) {
				JSONObject profile = (JSONObject) value;
				if (os.equals(profile.optString("os",os)) && arch.equals(profile.optString("arch",arch))) {
					devices.put(d,profile);
					break;
				}
			}
		}
		require(!devices.isEmpty(), "No " + requested + " profile for " + os + "/" + arch);
		return devices;
	}

	public String defaultVariant() { return new TreeSet<>(json().getJSONObject("variants").keySet()).first(); }

	public JSONObject graph(String op) {
		require(Set.of("infer","prepare","load").contains(op), "Unknown operation");
		Graph graph = new Graph();
		ModelTaskNode run = new ModelTaskNode(graph);
		run.properties.put(KEY, json()).put("operation", op).put("digest", digest).put("x",0).put("y",0);
		List<Port> in = new ArrayList<>(), out = new ArrayList<>();
		if (op.equals("infer")) {
			in.addAll(inputs);
			out.addAll(outputs);
			in.add(new Port("keep-loaded", Boolean.class, false, null));
		}
		in.add(new Port("variant", String.class, defaultVariant(), null));
		in.add(new Port("device", String.class, "auto", null));
		for (String label : List.of("model-ref","device-used","status")) out.add(new Port(label,String.class,null,null));
		if (op.equals("prepare")) {
			out.add(new Port("model-folder",String.class,null,null));
			out.add(new Port("downloaded-bytes",Double.class,null,null));
		}
		int y = 0;
		for (Port p : in) {
			ModuleInputNode input = new ModuleInputNode(graph,p.name,p.type);
			input.properties.put("x",-400).put("y",y).put("quick_value",p.fallback);
			y += 160;
			if (p.name.equals("variant")) input.getAttribute("value").setOptions(new TreeSet<>(json().getJSONObject("variants").keySet()));
			if (p.name.equals("device")) {
				List<String> choices = new ArrayList<>(List.of("auto"));
				choices.addAll(new TreeSet<>(json().getJSONObject("profiles").keySet()));
				input.getAttribute("value").setOptions(choices);
			}
			Attribute terminal = new Attribute(run,p.type,p.name,IOState.INPUT,true);
			run.addAttribute(terminal);
			terminal.connect(input.getAttribute("output"));
		}
		y = 0;
		for (Port p : out) {
			ModuleOutputNode output = new ModuleOutputNode(graph,p.name,p.type);
			output.properties.put("x",400).put("y",y);
			y += 140;
			run.addAttribute(new Attribute(run,p.type,p.name,IOState.OUTPUT,false));
			output.getAttribute("value").connect(run.getAttribute(p.name));
		}
		for (Node node : graph.getNodeList()) node.properties.put("quick_enabled",true);
		return graph.toJSON();
	}
}
