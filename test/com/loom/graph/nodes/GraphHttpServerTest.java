package com.loom.graph.nodes;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.loom.graph.Graph;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsServer;

class GraphHttpServerTest {
	private static String url(HttpServer server) {
		return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
	}

	private static HttpResponse<Void> get(HttpClient client, HttpServer server, String origin)
			throws IOException, InterruptedException {
		var request = HttpRequest.newBuilder(URI.create(url(server))).timeout(Duration.ofSeconds(5));
		if (origin != null) request.header("Origin", origin);
		return client.send(request.build(), HttpResponse.BodyHandlers.discarding());
	}

	@Test
	void onlyTheConfiguredBrowserOriginGetsCrossOriginAccess() throws Exception {
		String property = "neu.http.origin";
		String before = System.clearProperty(property);
		String trusted = "https://example.org";
		HttpServer server = GraphHttpServer.create(new HttpServerNode(new Graph()), 0, "test");
		try (HttpClient client = HttpClient.newHttpClient()) {
			assertTrue(server.getAddress().getAddress().isLoopbackAddress());
			GraphHttpServer.addContext(server, "/", exchange -> {
				exchange.sendResponseHeaders(204, -1);
				exchange.close();
			}, () -> "GET");
			server.start();
			assertEquals(204, get(client, server, null).statusCode());
			assertEquals(204, get(client, server, "http://127.0.0.1:" + server.getAddress().getPort()).statusCode());
			assertEquals(403, get(client, server, trusted).statusCode());
			server.stop(0);

			System.setProperty(property, trusted);
			server = GraphHttpServer.create(new PatreonOAuthServerNode(new Graph()), 0, "test");
			GraphHttpServer.addContext(server, "/", exchange -> {
				exchange.sendResponseHeaders(204, -1);
				exchange.close();
			}, () -> "GET");
			server.start();
			var response = get(client, server, trusted);
			assertEquals(204, response.statusCode());
			assertEquals(trusted, response.headers().firstValue("Access-Control-Allow-Origin").orElseThrow());
			assertEquals(403, get(client, server, trusted + ".invalid").statusCode());
		} finally {
			server.stop(0);
			if (before == null) System.clearProperty(property);
			else System.setProperty(property, before);
		}
	}

	@Test
	void localCertificateRequiresPasswordAndDoesNotBypassClientTrust(@TempDir Path work) throws Exception {
		HttpServerNode node = new HttpServerNode(new Graph());
		node.setAttribute("autoCreateTrustedCert", true);
		node.setAttribute("keystorePath", work.resolve("temporary.jks").toString());
		assertThrows(IOException.class, () -> GraphHttpServer.create(node, 0, "test"));
		node.setAttribute("keystorePassword", java.util.UUID.randomUUID().toString());
		HttpServer https = GraphHttpServer.create(node, 0, "test");
		try {
			assertInstanceOf(HttpsServer.class, https);
			https.start();
			CurlNode curl = new CurlNode(new Graph());
			curl.setAttribute("method", "GET");
			curl.setAttribute("url", url(https).replace("http:", "https:"));
			curl.setAttribute("allowInsecureCerts", true);
			curl.execute();
			assertNull(curl.getAttribute("statusCode").getValue());
			assertTrue(curl.getAttribute("output").getValue().toString().startsWith("Error:"));
		} finally {
			https.stop(0);
		}
	}

	@Test
	void redirectsDropHeadersAndRejectReplayingBodiesOnAnotherPort() throws IOException {
		HttpServerNode node = new HttpServerNode(new Graph());
		HttpServer source = GraphHttpServer.create(node, 0, "source");
		HttpServer destination = GraphHttpServer.create(node, 0, "destination");
		AtomicReference<String> sent = new AtomicReference<>();
		AtomicReference<String> received = new AtomicReference<>();
		AtomicInteger requests = new AtomicInteger();
		try {
			source.createContext("/", exchange -> {
				sent.set(exchange.getRequestHeaders().getFirst("X-Private"));
				exchange.getRequestBody().close();
				exchange.getResponseHeaders().set("Location", url(destination));
				exchange.sendResponseHeaders(307, -1);
				exchange.close();
			});
			destination.createContext("/", exchange -> {
				requests.incrementAndGet();
				received.set(exchange.getRequestHeaders().getFirst("X-Private"));
				exchange.sendResponseHeaders(204, -1);
				exchange.close();
			});
			source.start();
			destination.start();
			CurlNode curl = new CurlNode(new Graph());
			curl.setAttribute("method", "GET");
			curl.setAttribute("headers", "X-Private: marker");
			curl.setAttribute("url", url(source));
			curl.execute();
			assertEquals("marker", sent.get());
			assertEquals(1, requests.get());
			assertNull(received.get());

			curl.setAttribute("method", "POST");
			curl.setAttribute("data", "private body");
			curl.execute();
			assertNull(curl.getAttribute("statusCode").getValue());
			assertEquals(1, requests.get());
			assertTrue(curl.getAttribute("output").getValue().toString().contains("another origin"));
			curl.setAttribute("url", "file:///missing");
			curl.execute();
			assertTrue(curl.getAttribute("output").getValue().toString().contains("Only HTTP"));
		} finally {
			destination.stop(0);
			source.stop(0);
		}
	}
}
