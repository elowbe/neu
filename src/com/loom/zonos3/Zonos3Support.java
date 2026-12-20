package com.loom.zonos3;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.NeuDistribution;
import com.loom.Audio;
import com.loom.graph.Attribute;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.localmodels.LocalModelManager;

/**
 * Inputs, request and outputs of the Zonos3 node. Every feature of the model
 * is a field of the server's GenerateRequest; the common ones are inputs, and
 * {@code options} carries any other field by its API name.
 */
public final class Zonos3Support {
	private static final List<String> LANGUAGES = List.of("en_us", "en_gb", "fr_fr", "de", "es", "it", "pt_br", "ja",
			"cmn", "ko", "ar", "bn", "bg", "cs", "da", "nl", "fi", "ka", "el", "gu", "he", "hi", "hu", "id", "kn", "ms",
			"ml", "mr", "no", "or", "pl", "pa", "ro", "ru", "sk", "sv", "tl", "ta", "te", "th", "tr", "uk", "ur", "vi");
	/** The release's built-in voices, as the voice dropdown shows them; the name before the dash picks one. */
	public static final List<String> VOICES = List.of("Savannah - English, American, female",
			"Wyatt - English, American, male", "Imogen - English, British, female", "Rupert - English, British, male",
			"Cillian - English, Irish, male", "Jett - English, energetic, male", "Morgana - English, witch, female",
			"Sakura - English, anime, female", "Thaddeus - English, announcer, male", "Willow - English, ASMR, female",
			"Gaspard - French, male", "Liesel - German, female", "Wolfgang - German, male", "Ananya - Hindi, female",
			"Arjun - Hindi, male", "Ginevra - Italian, female", "Lorenzo - Italian, male", "Seoyeon - Korean, female",
			"Minjun - Korean, male", "Meilin - Mandarin Chinese, energetic, female",
			"Haoran - Mandarin Chinese, energetic, male", "Leonor - Portuguese, female", "Thiago - Portuguese, male",
			"Ximena - Spanish, female", "Rodrigo - Spanish, male", "Sravya - Telugu, female", "Chaitanya - Telugu, male");
	private static final String NO_BLEND = "none";
	private static final List<String> BACKENDS = List.of("auto", "mlx", "cuda", "server");
	/** The model's audio frames per second, which turns max-seconds into its frame budget. */
	private static final double FRAME_RATE = 15;
	private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build();

	private final Node node;
	private volatile boolean cancelled;
	private volatile InputStream stream;

	public Zonos3Support(Node node) {
		this.node = node;
	}

	public void addAttributes() {
		node.addAttribute(new Attribute(node, String.class, "text", IOState.INPUT, true));
		// A built-in voice from the dropdown, or a connected clip to clone: an Audio value, or a path to
		// audio or to a saved .npy/.npz speaker embedding.
		node.addAttribute(new Attribute(node, Object.class, "voice", IOState.INPUT, false, VOICES.get(0))
				.setOptions(VOICES));
		// Blends a built-in voice with a second one: 0 is voice, 1 is blend-voice.
		List<String> blends = new ArrayList<>(List.of(NO_BLEND));
		blends.addAll(VOICES);
		node.addAttribute(new Attribute(node, String.class, "blend-voice", IOState.INPUT, false, NO_BLEND)
				.setOptions(blends));
		input(Number.class, "blend", 0.5);
		// embedding clones from a speaker vector and allows voice-design controls; reference clones from the
		// raw clip, which is closer to it and needs a further 5.6 GB of weights.
		options("speaker-mode", "embedding", List.of("embedding", "reference"));
		input(Number.class, "speaker-cfg-scale", 1.0);
		options("language", "en_us", LANGUAGES);
		input(Boolean.class, "text-normalization", true);
		// {"happy": 3, "pace": -1, "british": 1.5} by the studio's names, or raw "set.direction" doses.
		input(Object.class, "controls", null);
		// [{"text": "these words", "controls": {...}}] or [{"start": 0, "end": 12, "controls": {...}}].
		input(Object.class, "control-spans", null);
		input(Number.class, "temperature", 0.75);
		input(Number.class, "top-k", 80);
		input(Number.class, "top-p", 0.69);
		input(Number.class, "seed", -1);
		// 0 leaves the length to the model, up to its 10 minute limit.
		input(Number.class, "max-seconds", 0);
		// Guards against skipped or repeated words.
		input(Boolean.class, "laci", false);
		input(Boolean.class, "start-immediately", false);
		options("decoder", "default", List.of("default", "keep2_plain", "full_mr"));
		// Speech editing: this recording is re-spoken so that it says text.
		input(Object.class, "edit-audio", null);
		input(String.class, "edit-original-text", "");
		// Plays the speech as it is generated.
		input(Boolean.class, "play", false);
		// Any other GenerateRequest field, such as {"condition_values": {"speaking_rate": 14}, "min_p": 0.05}.
		input(Object.class, "options", null);
		input(String.class, "output-path", "");
		options("backend", "auto", BACKENDS);
		input(String.class, "server-url", "http://127.0.0.1:1919");
		input(String.class, "python-command",
				System.getProperty("os.name", "").startsWith("Windows") ? "python" : "python3");
		input(Number.class, "timeout-seconds", 7200);
		// Keeps the model in memory between runs; Settings can unload it, and closing Neu does.
		input(Boolean.class, "keep-loaded", false);
		node.addAttribute(new Attribute(node, Audio.class, "audio", IOState.OUTPUT, false));
		node.addAttribute(new Attribute(node, String.class, "audio-path", IOState.OUTPUT, false));
		node.addAttribute(new Attribute(node, Number.class, "seed-used", IOState.OUTPUT, false));
		node.addAttribute(new Attribute(node, JSONArray.class, "voices", IOState.OUTPUT, false));
		node.addAttribute(new Attribute(node, JSONArray.class, "control-names", IOState.OUTPUT, false));
		node.addAttribute(new Attribute(node, String.class, "status", IOState.OUTPUT, false));
	}

	private void input(Class<?> type, String name, Object value) {
		node.addAttribute(new Attribute(node, type, name, IOState.INPUT, false, value));
	}

	private void options(String name, String value, List<String> values) {
		node.addAttribute(new Attribute(node, String.class, name, IOState.INPUT, false, value).setOptions(values));
	}

	private Object value(String name) {
		return node.getAttribute(name).getValue();
	}

	private String string(String name) {
		return Objects.toString(value(name), "").trim();
	}

	private boolean flag(String name) {
		return Boolean.parseBoolean(string(name));
	}

	private double number(String name, double min, double max) {
		double n;
		try {
			n = Double.parseDouble(string(name));
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException(name + " must be a number");
		}
		if (!Double.isFinite(n) || n < min || n > max) {
			throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
		}
		return n;
	}

	private String choice(String name, List<String> allowed) {
		String chosen = string(name);
		if (!allowed.contains(chosen)) {
			throw new IllegalArgumentException("Unknown " + name + ": " + chosen);
		}
		return chosen;
	}

	private void status(String text) {
		node.setAttribute("status", text);
	}

	// ---- Running ---------------------------------------------------------------------------

	public synchronized void execute() {
		cancelled = false;
		node.setAttribute("error", null);
		for (String name : List.of("audio", "audio-path", "seed-used")) {
			node.setAttribute(name, null);
		}
		boolean local = false, acquired = false;
		try {
			// Validate everything before installing or downloading anything.
			JSONObject request = request();
			Audio edit = audio("edit-audio");
			int timeout = (int) number("timeout-seconds", 1, 86400);
			long deadline = System.nanoTime() + timeout * 1_000_000_000L;
			String backend = choice("backend", BACKENDS);
			String url;
			if (backend.equals("server")) {
				url = string("server-url").replaceAll("/+$", "");
				if (url.isEmpty()) {
					throw new IllegalArgumentException("server-url is required for the server backend");
				}
				if (!Zonos3Server.healthy(url)) {
					throw new IOException("No ZONOS3 server answers at " + url);
				}
				speak(url, request, edit, deadline);
			} else {
				if (backend.equals("auto")) {
					backend = Zonos3Server.localBackend();
					if (backend == null) {
						throw new IllegalStateException("ZONOS3-Mini runs locally on Apple Silicon Macs and on Linux with "
								+ "an NVIDIA GPU. On this computer, set backend to server and server-url to a ZONOS3 "
								+ "server, such as Zyphra's ggml build or one on another machine");
					}
				}
				if (string("python-command").isEmpty()) {
					throw new IllegalArgumentException("python-command is required");
				}
				local = true;
				try (LocalModelManager.Lease lease = LocalModelManager.get().acquireWorker(Zonos3Server.REPO,
						Zonos3Server.get()::process, () -> cancelled)) {
					url = Zonos3Server.get().acquire(backend, string("python-command"), features(request, edit), timeout,
							this::status, () -> cancelled);
					acquired = true;
					speak(url, request, edit, deadline);
				}
			}
			status(local && flag("keep-loaded") ? "Complete; model kept loaded" : "Complete");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			node.setAttribute("error", "ZONOS3 processing cancelled");
			status("Cancelled");
		} catch (Exception e) {
			node.setAttribute("error", cancelled ? "ZONOS3 processing cancelled" : "ZONOS3: " + e.getMessage());
			status(cancelled ? "Cancelled" : "Failed");
		} finally {
			if (acquired) {
				Zonos3Server.get().release(flag("keep-loaded"));
			}
		}
	}

	/** Stops a running generation. A model kept loaded stays loaded. */
	public void cancel() {
		cancelled = true;
		InputStream open = stream;
		if (open != null) {
			try {
				open.close();
			} catch (IOException ignored) {
				// Closing is only to unblock the read.
			}
		}
	}

	/** The larger weight sets this request needs beyond the core ones. */
	private static Set<String> features(JSONObject request, Audio edit) {
		Set<String> features = new TreeSet<>();
		// The built-in voices ship their reference codes; only a new clip needs the reference encoder.
		if ("reference".equals(request.optString("speaker_mode")) && request.has("speaker_audio_base64")) {
			features.add("reference");
		}
		if ("full_mr".equals(request.optString("decoder"))) {
			features.add("full-decoder");
		}
		if (edit != null) {
			features.add("edit");
		}
		return features;
	}

	// ---- The request -----------------------------------------------------------------------

	/** Everything that can be checked without a server. Voice and control names are resolved later, against it. */
	private JSONObject request() throws IOException {
		String text = string("text");
		if (text.isEmpty()) {
			throw new IllegalArgumentException("text is required");
		}
		JSONObject request = new JSONObject().put("text", text).put("language", choice("language", LANGUAGES))
				.put("text_normalization", flag("text-normalization")).put("temperature", number("temperature", 0, 5))
				.put("topk", (int) number("top-k", 1, 4096)).put("top_p", number("top-p", 0, 1))
				.put("speaker_cfg_scale", number("speaker-cfg-scale", 0, 10)).put("laci", flag("laci"))
				.put("start_immediately", flag("start-immediately"));
		double seed = number("seed", -1, 4294967295d);
		if (seed >= 0) {
			request.put("seed", (long) seed);
		}
		double seconds = number("max-seconds", 0, 600);
		if (seconds > 0) {
			request.put("max_tokens", (int) Math.ceil(seconds * FRAME_RATE));
		}
		request.put("speaker_mode", choice("speaker-mode", List.of("embedding", "reference")));
		String decoder = choice("decoder", List.of("default", "keep2_plain", "full_mr"));
		if (!decoder.equals("default")) {
			request.put("decoder", decoder);
		}
		speaker(request);
		JSONObject controls = object("controls");
		if (controls != null && !controls.isEmpty()) {
			request.put("controls", controls);
		}
		JSONArray spans = spans(text);
		if (spans != null) {
			request.put("control_spans", spans);
		}
		// Last, so an option can override anything above.
		JSONObject extra = object("options");
		if (extra != null) {
			for (String key : extra.keySet()) {
				request.put(key, extra.get(key));
			}
		}
		return request;
	}

	/** A built-in voice by its dropdown entry, its name, or its server id. */
	private static boolean builtIn(Object voice) {
		if (!(voice instanceof String text)) {
			return false;
		}
		String name = voiceName(text);
		return name.isEmpty() || name.startsWith("default_")
				|| VOICES.stream().anyMatch(entry -> voiceName(entry).equalsIgnoreCase(name));
	}

	/** "Savannah - English, American, female" is Savannah. */
	private static String voiceName(String entry) {
		int dash = entry.indexOf(" - ");
		return (dash < 0 ? entry : entry.substring(0, dash)).trim();
	}

	/** A connected clip or saved embedding to clone; built-in voices are resolved once the server is up. */
	private void speaker(JSONObject request) throws IOException {
		Object clip = value("voice");
		if (clip == null || clip.toString().isBlank() || builtIn(clip)) {
			number("blend", 0, 1);
			return;
		}
		if (!string("blend-voice").isEmpty() && !string("blend-voice").equals(NO_BLEND)) {
			throw new IllegalArgumentException("blend-voice blends built-in voices; set it to none to clone a clip");
		}
		if (!(clip instanceof Audio)) {
			Path path = Path.of(clip.toString().replace("\"", "").trim()).toAbsolutePath();
			String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
			if (name.endsWith(".npy") || name.endsWith(".npz")) {
				if (!Files.isRegularFile(path)) {
					throw new IllegalArgumentException("voice file does not exist: " + path);
				}
				request.put("speaker_embedding_base64", Base64.getEncoder().encodeToString(Files.readAllBytes(path)))
						.put("speaker_embedding_name", path.getFileName().toString());
				return;
			}
		}
		Audio audio = audio("voice");
		if (audio.isMidi()) {
			throw new IllegalArgumentException("voice must be a recording of a voice, not MIDI");
		}
		request.put("speaker_audio_base64", audio.toBase64()).put("speaker_audio_name", "speaker." + audio.getExtension());
	}

	private Audio audio(String name) throws IOException {
		Object raw = value(name);
		if (raw == null || raw.toString().isBlank()) {
			return null;
		}
		if (raw instanceof Audio audio) {
			return audio;
		}
		Path path = Path.of(raw.toString().replace("\"", "").trim()).toAbsolutePath();
		if (!Files.isRegularFile(path)) {
			throw new IllegalArgumentException(name + " file does not exist: " + path);
		}
		return Audio.loadFromFile(path.toString());
	}

	private JSONObject object(String name) {
		Object raw = value(name);
		if (raw == null || raw == JSONObject.NULL || raw.toString().isBlank()) {
			return null;
		}
		try {
			return raw instanceof JSONObject json ? json
					: raw instanceof Map<?, ?> map ? new JSONObject(map) : new JSONObject(raw.toString());
		} catch (RuntimeException e) {
			throw new IllegalArgumentException(name + " must be a JSON object: " + e.getMessage());
		}
	}

	/** Spans as the API takes them: character offsets into text. A span may name its words instead. */
	private JSONArray spans(String text) {
		Object raw = value("control-spans");
		if (raw == null || raw == JSONObject.NULL || raw.toString().isBlank()) {
			return null;
		}
		JSONArray given;
		try {
			given = raw instanceof JSONArray array ? array
					: raw instanceof Iterable<?> items ? new JSONArray(items) : new JSONArray(raw.toString());
		} catch (RuntimeException e) {
			throw new IllegalArgumentException("control-spans must be a JSON array: " + e.getMessage());
		}
		JSONArray spans = new JSONArray();
		for (int i = 0; i < given.length(); i++) {
			JSONObject span = given.optJSONObject(i);
			if (span == null || span.optJSONObject("controls") == null) {
				throw new IllegalArgumentException("Each control span needs controls, and text or start and end");
			}
			int start, end;
			if (span.has("text")) {
				String words = span.getString("text");
				start = text.indexOf(words);
				if (start < 0 || words.isEmpty()) {
					throw new IllegalArgumentException("Control span text is not in text: " + words);
				}
				end = start + words.length();
			} else if (span.has("start") && span.has("end")) {
				start = span.getInt("start");
				end = span.getInt("end");
			} else {
				throw new IllegalArgumentException("Each control span needs text, or start and end");
			}
			spans.put(new JSONObject().put("start", start).put("end", end).put("controls", span.getJSONObject("controls")));
		}
		return spans.isEmpty() ? null : spans;
	}

	// ---- Talking to the server -------------------------------------------------------------

	private void speak(String url, JSONObject request, Audio edit, long deadline) throws Exception {
		JSONArray voices = voices(url);
		node.setAttribute("voices", voices);
		JSONObject steering = steering(url);
		node.setAttribute("control-names", controlNames(steering));
		voice(request, voices);
		if (request.has("controls")) {
			request.put("controls", rawControls(request.getJSONObject("controls"), steering));
		}
		JSONArray spans = request.optJSONArray("control_spans");
		for (int i = 0; spans != null && i < spans.length(); i++) {
			JSONObject span = spans.getJSONObject(i);
			span.put("controls", rawControls(span.getJSONObject("controls"), steering));
		}
		Audio audio = edit == null ? generate(url, request, deadline) : edit(url, request, edit, deadline);
		Path path = outputPath();
		audio.saveToFile(path.toString()); // in the format output-path names; WAV by default
		node.setAttribute("audio", Audio.loadFromFile(path.toString()));
		node.setAttribute("audio-path", path.toString());
	}

	private JSONArray voices(String url) throws IOException, InterruptedException {
		HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create(url + "/v2/speakers"))
				.timeout(Duration.ofSeconds(60)).GET().build(), HttpResponse.BodyHandlers.ofString());
		if (response.statusCode() != 200) {
			throw new IOException(detail(response.statusCode(), response.body()));
		}
		JSONArray voices = new JSONArray();
		JSONArray speakers = new JSONObject(response.body()).optJSONArray("speakers");
		for (int i = 0; speakers != null && i < speakers.length(); i++) {
			JSONObject speaker = speakers.getJSONObject(i);
			voices.put(new JSONObject().put("id", speaker.optString("id")).put("label", speaker.optString("label"))
					.put("name", speaker.optString("original_name", speaker.optString("label"))));
		}
		return voices;
	}

	/** The server's steering document; null when it serves no controls. */
	private JSONObject steering(String url) throws IOException, InterruptedException {
		HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create(url + "/v2/controls"))
				.timeout(Duration.ofSeconds(60)).GET().build(), HttpResponse.BodyHandlers.ofString());
		return response.statusCode() == 200 ? new JSONObject(response.body()) : null;
	}

	/** The studio's control and accent names, then every raw direction. */
	private static JSONArray controlNames(JSONObject steering) {
		JSONArray names = new JSONArray();
		if (steering == null) {
			return names;
		}
		JSONObject ui = steering.optJSONObject("ui");
		for (String group : List.of("controls", "accents")) {
			JSONArray entries = ui == null ? null : ui.optJSONArray(group);
			for (int i = 0; entries != null && i < entries.length(); i++) {
				JSONObject entry = entries.getJSONObject(i);
				JSONArray range = entry.optJSONArray("range");
				names.put(entry.optString("id") + (range == null ? "" : " " + range.opt(0) + ".." + range.opt(1)));
			}
		}
		JSONObject directions = steering.optJSONObject("directions");
		if (directions != null) {
			new TreeSet<>(directions.keySet()).forEach(names::put);
		}
		return names;
	}

	/**
	 * Raw doses the API takes. A key with a dot is already raw. Any other is one of
	 * the studio's controls or accents, whose map says which directions a dose
	 * moves, and which way for a negative one ("projection" below zero whispers).
	 */
	private static JSONObject rawControls(JSONObject controls, JSONObject steering) {
		JSONObject raw = new JSONObject();
		for (String key : controls.keySet()) {
			double dose = controls.getDouble(key);
			if (key.contains(".")) {
				raw.put(key, raw.optDouble(key, 0) + dose);
				continue;
			}
			JSONObject map = controlMap(steering, key);
			if (map == null) {
				throw new IllegalArgumentException("Unknown control \"" + key + "\"; the control-names output lists them");
			}
			JSONObject side = map.optJSONObject(dose < 0 ? "-" : "+");
			if (side == null) {
				// Accents map directions directly; a one-sided control has no negative side.
				if (map.has("+") || map.has("-")) {
					throw new IllegalArgumentException("Control \"" + key + "\" only takes positive doses");
				}
				side = map;
			}
			for (String direction : side.keySet()) {
				raw.put(direction, raw.optDouble(direction, 0) + side.getDouble(direction) * Math.abs(dose));
			}
		}
		return raw;
	}

	private static JSONObject controlMap(JSONObject steering, String name) {
		JSONObject ui = steering == null ? null : steering.optJSONObject("ui");
		for (String group : List.of("controls", "accents")) {
			JSONArray entries = ui == null ? null : ui.optJSONArray(group);
			for (int i = 0; entries != null && i < entries.length(); i++) {
				JSONObject entry = entries.getJSONObject(i);
				if (entry.optString("id").equalsIgnoreCase(name) || entry.optString("label").equalsIgnoreCase(name)) {
					return entry.optJSONObject("map");
				}
			}
		}
		return null;
	}

	/** Turns the voice names into speaker ids, unless the request already carries a speaker. */
	private void voice(JSONObject request, JSONArray voices) {
		for (String key : request.keySet()) {
			if (key.startsWith("speaker_") && !key.equals("speaker_mode") && !key.equals("speaker_cfg_scale")) {
				return;
			}
		}
		String voice = voiceName(string("voice")), second = voiceName(string("blend-voice"));
		if (voice.isEmpty()) {
			return; // the model picks a voice of its own
		}
		if (second.isEmpty() || second.equals(NO_BLEND)) {
			request.put("speaker_embedding_id", voiceId(voice, voices));
		} else {
			request.put("speaker_blend_embedding_id_a", voiceId(voice, voices))
					.put("speaker_blend_embedding_id_b", voiceId(second, voices)).put("speaker_blend_t", number("blend", 0, 1));
		}
	}

	private static String voiceId(String wanted, JSONArray voices) {
		String lower = wanted.toLowerCase(Locale.ROOT);
		String partial = null;
		List<String> labels = new ArrayList<>();
		for (int i = 0; i < voices.length(); i++) {
			JSONObject voice = voices.getJSONObject(i);
			String id = voice.getString("id"), label = voice.optString("label"), name = voice.optString("name");
			labels.add(label);
			if (id.equals(wanted) || label.equalsIgnoreCase(wanted) || name.equalsIgnoreCase(wanted)) {
				return id;
			}
			if (partial == null && (label.toLowerCase(Locale.ROOT).contains(lower)
					|| name.toLowerCase(Locale.ROOT).contains(lower))) {
				partial = id;
			}
		}
		if (partial == null) {
			throw new IllegalArgumentException("Unknown voice \"" + wanted + "\"; available: " + String.join(", ", labels));
		}
		return partial;
	}

	/** Streams float32 PCM from /v2/generate, so progress shows and the speech can play as it arrives. */
	private Audio generate(String url, JSONObject request, long deadline) throws Exception {
		request.put("stream", true).put("format", "pcm");
		status("Generating speech");
		HttpResponse<InputStream> response = HTTP.send(post(url + "/v2/generate", request, deadline),
				HttpResponse.BodyHandlers.ofInputStream());
		if (response.statusCode() != 200) {
			try (InputStream body = response.body()) {
				throw new IOException(detail(response.statusCode(), new String(body.readAllBytes(), StandardCharsets.UTF_8)));
			}
		}
		float rate = response.headers().firstValue("X-Audio-Sample-Rate").map(Float::parseFloat).orElse(44100f);
		response.headers().firstValue("X-Seed").ifPresent(seed -> node.setAttribute("seed-used", Long.parseLong(seed)));
		ByteArrayOutputStream pcm = new ByteArrayOutputStream();
		SourceDataLine speaker = flag("play") ? outputLine(rate) : null;
		try (InputStream body = response.body()) {
			stream = body;
			byte[] chunk = new byte[1 << 14];
			int held = 0; // bytes of a sample split across two reads
			int read;
			while ((read = body.read(chunk, held, chunk.length - held)) > 0) {
				if (cancelled) {
					throw new InterruptedException();
				}
				if (System.nanoTime() > deadline) {
					throw new IOException("Timed out; increase timeout-seconds");
				}
				int available = held + read, samples = available / 4;
				byte[] converted = new byte[samples * 2];
				for (int i = 0; i < samples; i++) {
					float sample = Float.intBitsToFloat((chunk[4 * i] & 0xFF) | (chunk[4 * i + 1] & 0xFF) << 8
							| (chunk[4 * i + 2] & 0xFF) << 16 | (chunk[4 * i + 3] & 0xFF) << 24);
					// The 16-bit conversion every ZONOS3 server uses for WAV.
					int value = Math.round((Float.isNaN(sample) ? 0 : Math.max(-1f, Math.min(1f, sample))) * 32767f);
					converted[2 * i] = (byte) value;
					converted[2 * i + 1] = (byte) (value >> 8);
				}
				pcm.write(converted);
				if (speaker != null) {
					speaker.write(converted, 0, converted.length);
				}
				held = available - samples * 4;
				System.arraycopy(chunk, samples * 4, chunk, 0, held);
				status(String.format(Locale.ROOT, "Generating speech: %.1f s", pcm.size() / 2 / rate));
			}
		} catch (IOException e) {
			if (cancelled) {
				throw new InterruptedException();
			}
			throw e;
		} finally {
			stream = null;
			if (speaker != null) {
				if (!cancelled) {
					speaker.drain();
				}
				speaker.close();
			}
		}
		if (pcm.size() == 0) {
			throw new IOException("The model produced no speech");
		}
		return Audio.fromPcm(pcm.toByteArray(), rate, 1);
	}

	private static SourceDataLine outputLine(float rate) {
		try {
			AudioFormat format = new AudioFormat(rate, 16, 1, true, false);
			SourceDataLine line = AudioSystem.getSourceDataLine(format);
			line.open(format);
			line.start();
			return line;
		} catch (Exception noOutput) {
			return null; // nothing to play through; the speech is still generated
		}
	}

	/** Speech editing: the recording is re-spoken to say the request's text. */
	private Audio edit(String url, JSONObject request, Audio recording, long deadline) throws Exception {
		JSONObject body = new JSONObject().put("audio_base64", Base64.getEncoder().encodeToString(recording.toWavBytes()))
				.put("target_text", request.getString("text"));
		if (!string("edit-original-text").isEmpty()) {
			body.put("original_text", string("edit-original-text"));
		}
		// The fields a generation and an edit share; the rest of the request only applies to new speech.
		List<String> shared = List.of("language", "text_normalization", "temperature", "topk", "top_p", "min_p", "seed",
				"repetition_window", "repetition_penalty", "repetition_codebooks", "controls", "condition_buckets",
				"condition_values", "steer_hold", "steer_onset_seconds", "steer_ramp_seconds", "decoder");
		for (String key : request.keySet()) {
			if (shared.contains(key)) {
				body.put(key, request.get(key));
			}
		}
		JSONObject extra = object("options");
		for (String key : extra == null ? Set.<String>of() : extra.keySet()) {
			body.put(key, extra.get(key));
		}
		status("Editing speech");
		HttpResponse<String> response = HTTP.send(post(url + "/v2/edit", body, deadline),
				HttpResponse.BodyHandlers.ofString());
		if (cancelled) {
			throw new InterruptedException();
		}
		if (response.statusCode() != 200) {
			throw new IOException(detail(response.statusCode(), response.body()));
		}
		JSONObject take = new JSONObject(response.body()).getJSONArray("takes").getJSONObject(0);
		node.setAttribute("seed-used", take.optLong("seed"));
		return Audio.fromBase64(take.getString("audio_base64"));
	}

	private static HttpRequest post(String url, JSONObject body, long deadline) {
		long remaining = Math.max(1, (deadline - System.nanoTime()) / 1_000_000_000L);
		return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(remaining))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();
	}

	/** The server's own explanation of a refused request. */
	private static String detail(int status, String body) {
		try {
			Object detail = new JSONObject(body).opt("detail");
			if (detail instanceof JSONArray problems && !problems.isEmpty()) {
				List<String> messages = new ArrayList<>();
				for (int i = 0; i < problems.length(); i++) {
					JSONObject problem = problems.getJSONObject(i);
					JSONArray where = problem.optJSONArray("loc");
					messages.add((where == null ? "" : where.opt(where.length() - 1) + ": ") + problem.optString("msg"));
				}
				return String.join("; ", messages);
			}
			if (detail != null) {
				return detail.toString();
			}
		} catch (RuntimeException notJson) {
			// Fall through to the raw body.
		}
		String text = body == null ? "" : body.trim();
		return "The server answered " + status + (text.isEmpty() ? "" : ": " + text.substring(0, Math.min(500, text.length())));
	}

	private Path outputPath() throws IOException {
		if (!string("output-path").isEmpty()) {
			Path path = Path.of(string("output-path")).toAbsolutePath();
			if (path.getParent() != null) {
				Files.createDirectories(path.getParent());
			}
			return path;
		}

		return NeuDistribution.dataDirectory("data/zonos3").toAbsolutePath().resolve("speech-" + UUID.randomUUID() + ".wav");
	}
}
