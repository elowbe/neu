package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.OutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.ollama.OllamaUtility;

/**
 * Node that pulls (downloads) a model from Ollama using the API pull endpoint.
 * Uses POST /api/pull; supports optional streaming for progress updates.
 */
public class OllamaPullNode extends Node {
    {
        nodeDescription = "Requests that the Ollama server download a named model, optionally streams pull status, and reports success or an error; supports the insecure registry option.";
    }


	public OllamaPullNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_OLLAMA;

		addAttribute(new Attribute(this, String.class, "model", IOState.INPUT, true));
		Attribute streamAttr = new Attribute(this, Boolean.class, "stream", IOState.INPUT, false);
		streamAttr.setValue(true);
		addAttribute(streamAttr);
		addAttribute(new Attribute(this, Boolean.class, "insecure", IOState.INPUT, false));

		addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "statusLog", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String model = getAttributeValueAs("model", String.class);
		if (model == null || model.trim().isEmpty()) {
			setAttribute("error", "Model name is required");
			setAttribute("success", false);
			return;
		}
		model = model.trim();

		Boolean stream = getAttributeValueAs("stream", Boolean.class);
		if (stream == null) {
			stream = true;
		}
		Boolean insecure = getAttributeValueAs("insecure", Boolean.class);
		if (insecure == null) {
			insecure = false;
		}

		JSONObject body = new JSONObject();
		body.put("name", model);
		body.put("stream", stream);
		if (insecure) {
			body.put("insecure", true);
		}

		String baseUrl = OllamaUtility.HOST_URL == null ? "http://localhost:11434" : OllamaUtility.HOST_URL;
		baseUrl = baseUrl.replaceAll("/+$", "");
		String urlStr = baseUrl + "/api/pull";

		HttpURLConnection connection = null;
		try {
			URL url = new URL(urlStr);
			connection = (HttpURLConnection) url.openConnection();
			connection.setRequestMethod("POST");
			connection.setRequestProperty("Content-Type", "application/json");
			connection.setRequestProperty("Accept", "application/json");
			connection.setDoOutput(true);
			connection.setDoInput(true);
			connection.setConnectTimeout(10000);
			connection.setReadTimeout(600000); // 10 min for large pulls

			try (OutputStream os = connection.getOutputStream()) {
				byte[] input = body.toString().getBytes(StandardCharsets.UTF_8);
				os.write(input, 0, input.length);
				os.flush();
			}

			int responseCode = connection.getResponseCode();
			if (responseCode != 200) {
				String errorResponse = readStream(connection.getErrorStream());
				setAttribute("error", "HTTP " + responseCode + ": " + connection.getResponseMessage()
						+ (errorResponse.isEmpty() ? "" : "\n" + errorResponse));
				setAttribute("success", false);
				return;
			}

			StringBuilder statusLog = new StringBuilder();
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				while ((line = reader.readLine()) != null) {
					line = line.trim();
					if (line.isEmpty()) {
						continue;
					}
					try {
						JSONObject obj = new JSONObject(line);
						String status = obj.optString("status", "");
						if (!status.isEmpty()) {
							if (statusLog.length() > 0) {
								statusLog.append("\n");
							}
							statusLog.append(status);
							if (obj.has("completed") && obj.has("total")) {
								long completed = obj.optLong("completed", 0);
								long total = obj.optLong("total", 0);
								if (total > 0) {
									statusLog.append(" ").append(completed).append("/").append(total);
								}
							}
						}
					} catch (Exception e) {
						// keep line as-is if not JSON
						if (statusLog.length() > 0) {
							statusLog.append("\n");
						}
						statusLog.append(line);
					}
				}
			}

			setAttribute("statusLog", statusLog.toString());
			setAttribute("success", true);

		} catch (Exception e) {
			setAttribute("error", "Pull failed: " + e.getMessage());
			setAttribute("success", false);
			e.printStackTrace();
		} finally {
			if (connection != null) {
				connection.disconnect();
			}
		}
	}

	private static String readStream(java.io.InputStream is) {
		if (is == null) {
			return "";
		}
		StringBuilder sb = new StringBuilder();
		try (BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
			String line;
			while ((line = r.readLine()) != null) {
				sb.append(line).append("\n");
			}
		} catch (IOException e) {
			// ignore
		}
		return sb.toString();
	}
}
