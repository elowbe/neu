package com.loom.graph.nodes;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Supplier;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.loom.NeuDistribution;
import com.loom.graph.Node;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

/** Shared listener configuration for HTTP and OAuth graphs. */
final class GraphHttpServer {
	private GraphHttpServer() {}

	static HttpServer create(Node node, int port, String keyName) throws IOException {
		String bind = System.getProperty("neu.http.bind", "127.0.0.1").strip();
		if (bind.isEmpty()) throw new IOException("An HTTP bind address is required");
		InetSocketAddress address = new InetSocketAddress(bind, port);
		String path = text(node, "keystorePath");
		String password = text(node, "keystorePassword");
		boolean generate = Boolean.parseBoolean(text(node, "autoCreateTrustedCert"));
		if (!generate && path.isBlank() && password.isEmpty()) {
			return HttpServer.create(address, 0);
		}
		if (password.isEmpty() || (!generate && path.isBlank())) {
			throw new IOException("HTTPS requires a keystore password and a path or certificate generation");
		}
		Path store = path.isBlank() ? NeuDistribution.dataDirectory("certificates").resolve(keyName + "-" + port + ".jks")
				: Path.of(path).toAbsolutePath();
		if (generate && !Files.exists(store)) {
			generateCertificate(store, password, text(node, "certificateHosts"), keyName);
		}
		char[] secret = password.toCharArray();
		try {
			KeyStore keys = KeyStore.getInstance(store.toFile(), secret);
			KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
			managers.init(keys, secret);
			SSLContext tls = SSLContext.getInstance("TLS");
			tls.init(managers.getKeyManagers(), null, null);
			HttpsServer server = HttpsServer.create(address, 0);
			server.setHttpsConfigurator(new HttpsConfigurator(tls));
			return server;
		} catch (GeneralSecurityException e) {
			throw new IOException("Cannot configure HTTPS", e);
		} finally {
			Arrays.fill(secret, '\0');
		}
	}

	private static String text(Node node, String name) {
		Object value = node.getAttribute(name).getValue();
		return value == null ? "" : value.toString();
	}

	/** Generate a local server key only. Trust decisions belong to the client. */
	private static void generateCertificate(Path store, String password, String hosts, String alias) throws IOException {
		Files.createDirectories(store.getParent());
		Set<String> names = new LinkedHashSet<>();
		names.add("DNS:localhost");
		names.add("IP:127.0.0.1");
		for (String entry : hosts.split(",")) {
			String host = entry.strip();
			if (host.isEmpty()) continue;
			boolean ip = host.contains(":") || host.matches("[0-9.]+");
			names.add((ip ? "IP:" : "DNS:") + host);
		}
		String binary = java.io.File.separatorChar == '\\' ? "keytool.exe" : "keytool";
		Path keytool = Path.of(System.getProperty("java.home"), "bin", binary);
		ProcessBuilder command = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", alias,
				"-keyalg", "RSA", "-keysize", "2048", "-validity", "365", "-dname", "CN=Neu Local",
				"-ext", "SAN=" + String.join(",", names), "-keystore", store.toString(), "-storetype", "JKS",
				"-storepass:env", "NEU_STORE_PASSWORD", "-keypass:env", "NEU_STORE_PASSWORD");
		command.environment().put("NEU_STORE_PASSWORD", password);
		Process process = command.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
		process.getOutputStream().close();
		try {
			if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
				process.destroyForcibly();
				throw new IOException("Certificate generation timed out");
			}
			if (process.exitValue() != 0) throw new IOException("keytool could not create " + store);
		} catch (InterruptedException e) {
			process.destroyForcibly();
			Thread.currentThread().interrupt();
			throw new IOException("Certificate generation cancelled", e);
		}
	}

	/** Both server nodes publish the same request shape. A rejected body never reaches a graph. */
	static JSONObject readRequest(HttpExchange exchange, String requestId) throws IOException {
		final int limit = 16 * 1024 * 1024;
		byte[] bytes;
		try (var stream = exchange.getRequestBody()) {
			bytes = stream.readNBytes(limit + 1);
		}
		if (bytes.length > limit) {
			exchange.sendResponseHeaders(413, -1);
			exchange.close();
			return null;
		}
		JSONObject headers = new JSONObject();
		exchange.getRequestHeaders().forEach((key, values) ->
				headers.put(key, values.size() == 1 ? values.getFirst() : new JSONArray(values)));
		String body = new String(bytes, StandardCharsets.UTF_8);
		var uri = exchange.getRequestURI();
		JSONObject request = new JSONObject().put("requestId", requestId)
				.put("method", exchange.getRequestMethod()).put("path", uri.getPath())
				.put("query", uri.getQuery() == null ? "" : uri.getQuery())
				.put("headers", headers).put("body", body);
		String trimmed = body.stripLeading();
		try {
			if (trimmed.startsWith("{")) request.put("bodyJson", new JSONObject(trimmed));
			if (trimmed.startsWith("[")) request.put("bodyJsonArray", new JSONArray(trimmed));
		} catch (JSONException ignored) {
			// The original text is available even for invalid JSON.
		}
		return request;
	}

	static void addContext(HttpServer server, String path, HttpHandler handler, Supplier<String> methods) {
		String allowed = System.getProperty("neu.http.origin", "").strip();
		String scheme = server instanceof HttpsServer ? "https://" : "http://";
		server.createContext(path, exchange -> {
			String origin = exchange.getRequestHeaders().getFirst("Origin");
			var headers = exchange.getResponseHeaders();
			if (origin != null && !origin.equalsIgnoreCase(scheme + exchange.getRequestHeaders().getFirst("Host"))) {
				if (!origin.equals(allowed) || !(allowed.startsWith("https://") || allowed.startsWith("http://"))) {
					exchange.sendResponseHeaders(403, -1);
					exchange.close();
					return;
				}
				headers.set("Vary", "Origin");
				headers.set("Access-Control-Allow-Origin", allowed);
				headers.set("Access-Control-Allow-Credentials", "true");
				headers.set("Access-Control-Allow-Methods", methods.get());
				headers.set("Access-Control-Allow-Headers", "Content-Type, Authorization, Accept, Range, X-Requested-With");
				headers.set("Access-Control-Expose-Headers", "Accept-Ranges, Content-Length, Content-Range");
			}
			if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
				exchange.sendResponseHeaders(204, -1);
				exchange.close();
				return;
			}
			handler.handle(exchange);
		});
	}
}
