package com.loom.graph.nodes;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.sun.net.httpserver.HttpExchange;

/**
 * An HTTP server whose outputs are user-defined method/path routes.
 *
 * Route outputs are stored as regular graph attributes using the label format
 * {@code (METHOD) /path}. Keeping the route definition in the attribute makes
 * dynamically added rows persist with the rest of the graph.
 */
@Deprecated
public class AdvancedHttpServerNode extends HttpServerNode {
    {
        nodeDescription = "Legacy HTTP server with dynamically configured method-and-path output terminals such as (GET) /route. Dispatches matching requests to those terminals and rejects unmatched routes or methods; HEAD uses GET routing.";
    }

	public static final String[] SUPPORTED_METHODS = { "GET", "POST", "PUT", "DELETE" };
	private static final Pattern ROUTE_LABEL = Pattern.compile("^\\(([A-Za-z]+)\\)\\s+(.+)$");

	public AdvancedHttpServerNode(Graph graph) {
		super(graph);

		// Advanced routes replace the four method-wide outputs inherited from the
		// standard server. Saved custom attributes are restored by Node.fromJSON.
		for (String method : SUPPORTED_METHODS) {
			getAttributes().remove(getAttribute(method));
		}
	}

	public static String formatRouteLabel(String method, String routePath) {
		return "(" + normalizeMethod(method) + ") " + normalizeRoutePath(routePath);
	}

	public static boolean isRouteAttribute(Attribute attribute) {
		return attribute != null && attribute.isOutput() && parseRouteLabel(attribute.label) != null;
	}

	public static Route parseRouteLabel(String label) {
		if (label == null) {
			return null;
		}
		Matcher matcher = ROUTE_LABEL.matcher(label.trim());
		if (!matcher.matches()) {
			return null;
		}
		String method = normalizeMethod(matcher.group(1));
		if (!isSupportedMethod(method)) {
			return null;
		}
		return new Route(method, normalizeRoutePath(matcher.group(2)));
	}

	public static String normalizeMethod(String method) {
		return method == null ? "GET" : method.trim().toUpperCase(Locale.ROOT);
	}

	public static String normalizeRoutePath(String routePath) {
		String normalized = routePath == null ? "" : routePath.trim();
		if (normalized.isEmpty()) {
			normalized = "/";
		}
		if (!normalized.startsWith("/")) {
			normalized = "/" + normalized;
		}
		while (normalized.length() > 1 && normalized.endsWith("/")) {
			normalized = normalized.substring(0, normalized.length() - 1);
		}
		return normalized;
	}

	private static boolean isSupportedMethod(String method) {
		for (String supportedMethod : SUPPORTED_METHODS) {
			if (supportedMethod.equals(method)) {
				return true;
			}
		}
		return false;
	}

	@Override
	protected Attribute resolveRequestAttribute(HttpExchange exchange) {
		String method = normalizeMethod(exchange.getRequestMethod());
		if ("HEAD".equals(method)) {
			method = "GET";
		}
		String relativePath = getRelativeRequestPath(exchange.getRequestURI().getPath());
		if (relativePath == null) {
			return null;
		}

		for (Attribute attribute : getAttributes()) {
			Route route = parseRouteLabel(attribute.label);
			if (route != null && route.method.equals(method) && route.path.equals(relativePath)) {
				return attribute;
			}
		}
		return null;
	}

	@Override
	protected void handleUnmatchedExchange(HttpExchange exchange) throws IOException {
		String method = normalizeMethod(exchange.getRequestMethod());
		if ("HEAD".equals(method)) {
			method = "GET";
		}
		boolean methodConfigured = false;
		for (Attribute attribute : getAttributes()) {
			Route route = parseRouteLabel(attribute.label);
			if (route != null && route.method.equals(method)) {
				methodConfigured = true;
				break;
			}
		}

		int status = methodConfigured ? 404 : 405;
		String response = methodConfigured
				? "No route configured for " + method + " " + exchange.getRequestURI().getPath()
				: "Method not supported: " + method;
		byte[] responseBytes = response.getBytes(StandardCharsets.UTF_8);
		exchange.sendResponseHeaders(status, responseBytes.length);
		try (OutputStream os = exchange.getResponseBody()) {
			os.write(responseBytes);
		}
	}

	@Override
	protected String getCorsAllowedMethods() {
		Set<String> methods = new LinkedHashSet<>();
		for (Attribute attribute : getAttributes()) {
			Route route = parseRouteLabel(attribute.label);
			if (route != null) {
				methods.add(route.method);
			}
		}
		if (methods.contains("GET")) {
			methods.add("HEAD");
		}
		methods.add("OPTIONS");
		return String.join(", ", methods);
	}

	private String getRelativeRequestPath(String requestPath) {
		String normalizedRequest = normalizeRoutePath(requestPath);
		String normalizedBase = normalizeRoutePath(getBasePath());
		if ("/".equals(normalizedBase)) {
			return normalizedRequest;
		}
		if (normalizedRequest.equals(normalizedBase)) {
			return "/";
		}
		if (normalizedRequest.startsWith(normalizedBase + "/")) {
			return normalizeRoutePath(normalizedRequest.substring(normalizedBase.length()));
		}
		return null;
	}

	public static final class Route {
		public final String method;
		public final String path;

		private Route(String method, String path) {
			this.method = method;
			this.path = path;
		}
	}
}
