package com.loom.localmodels;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.json.JSONException;
import org.json.JSONObject;

/** JSON over HTTP with short deadlines, so a hung server cannot stall a chat or the settings page. */
final class LocalModelHttp {
	static final Duration QUICK = Duration.ofSeconds(4);
	/** Long enough for a large model to come off a slow disk. */
	static final Duration LOAD = Duration.ofMinutes(10);

	private static final HttpClient CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(Duration.ofSeconds(2)).build();

	/** The server answered, but not with what was asked for. */
	static final class Failure extends IOException {
		private static final long serialVersionUID = 1L;
		final int status;

		Failure(int status, String message) {
			super(message);
			this.status = status;
		}
	}

	private final String base;
	private final String apiKey;

	LocalModelHttp(String url, String apiKey) {
		base = url.replaceAll("/+$", "");
		this.apiKey = apiKey;
	}

	String base() {
		return base;
	}

	JSONObject get(String path) throws IOException, InterruptedException {
		return send(request(path, QUICK).GET());
	}

	JSONObject post(String path, JSONObject body, Duration timeout) throws IOException, InterruptedException {
		return send(request(path, timeout).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)));
	}

	private HttpRequest.Builder request(String path, Duration timeout) throws IOException {
		try {
			HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout);
			if (apiKey != null && !apiKey.isBlank()) {
				builder.header("Authorization", "Bearer " + apiKey.trim());
			}
			return builder;
		} catch (IllegalArgumentException e) {
			throw new IOException("Not a usable server address: " + base);
		}
	}

	private static JSONObject send(HttpRequest.Builder request) throws IOException, InterruptedException {
		HttpResponse<String> response = CLIENT.send(request.build(),
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() / 100 != 2) {
			throw new Failure(response.statusCode(), errorMessage(response));
		}
		try {
			return new JSONObject(response.body());
		} catch (JSONException e) {
			throw new Failure(response.statusCode(), "The server's reply was not JSON.");
		}
	}

	private static String errorMessage(HttpResponse<String> response) {
		String body = response.body() == null ? "" : response.body().trim();
		try {
			JSONObject json = new JSONObject(body);
			Object error = json.opt("error");
			if (error instanceof JSONObject nested) {
				return nested.optString("message", nested.toString());
			}
			if (error != null) {
				return error.toString();
			}
		} catch (JSONException plainText) {
			// Fall through to the raw body.
		}
		return body.isEmpty() ? "HTTP " + response.statusCode() : body;
	}
}
