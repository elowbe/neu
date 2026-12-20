package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsServer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ConcurrentHashMap;

import java.util.Set;

/**
 * A Patreon OAuth server node that handles HTTP requests and enriches them with
 * user pledge information from Patreon.
 * 
 * This node combines the functionality of HttpServerNode with automatic Patreon
 * OAuth handling. When users authenticate via Patreon, their pledge information
 * is automatically fetched and included in the request data.
 * 
 * The server handles:
 * - OAuth callback endpoint (/callback by default) - exchanges auth codes for tokens
 * - All other endpoints - enriches request data with user pledge info if authenticated
 * 
 * Session tokens are stored server-side and mapped to Patreon access tokens.
 */
public class PatreonOAuthServerNode extends Node {
    {
        nodeDescription = "Runs an HTTP/HTTPS server with Patreon OAuth login/callback handling and sessions, enriches routed requests with user/patron data, and emits method-specific requests plus an onLogin event.";
    }

	private HttpServer server;
	private int port = 8080;
	private String basePath = "/";
	private String callbackPath = "/callback";
	private volatile boolean running;
	private java.util.concurrent.ExecutorService requestExecutor;
	
	// Store session -> Patreon tokens mapping
	private ConcurrentHashMap<String, PatreonSession> sessions = new ConcurrentHashMap<>();
	
	// Patreon credentials
	private String clientId;
	private String clientSecret;
	private String redirectUri;
	private String campaignId;

	public PatreonOAuthServerNode(Graph graph) {
		super(graph);

		// Patreon OAuth configuration
		addAttribute(new Attribute(this, String.class, "clientId", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "clientSecret", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "redirectUri", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "campaignId", IOState.INPUT, false)); // Optional: filter to specific campaign

		// Server configuration
		addAttribute(new Attribute(this, Integer.class, "port", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "basePath", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "callbackPath", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "keystorePath", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "keystorePassword", IOState.INPUT, false));
		// Retain legacy ports so existing graphs keep their connections. TLS uses the JVM trust policy.
		addAttribute(new Attribute(this, Boolean.class, "allowSelfSigned", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "autoCreateTrustedCert", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "certificateHosts", IOState.INPUT, false));

		// Output attributes for different HTTP methods
		// Each request JSON includes user pledge information if authenticated
		addAttribute(new Attribute(this, Object.class, "GET", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "POST", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "PUT", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "DELETE", IOState.OUTPUT, false));
		
		// OAuth callback output - fires when user completes OAuth
		addAttribute(new Attribute(this, Object.class, "onLogin", IOState.OUTPUT, false));
	}

	private static class PatreonSession {
		String accessToken;
		String refreshToken;
		long expiresAt;
		JSONObject userInfo;
		JSONArray memberships;
		
		boolean isExpired() {
			return System.currentTimeMillis() > expiresAt;
		}
	}

	@Override
	public void execute() {
		try {
			// Get Patreon credentials
			clientId = getAttributeValueAs("clientId", String.class);
			clientSecret = getAttributeValueAs("clientSecret", String.class);
			redirectUri = getAttributeValueAs("redirectUri", String.class);
			campaignId = getAttributeValueAs("campaignId", String.class);

			if (clientId == null || clientId.isBlank()) {
				getAttribute("error").setValue("clientId is required");
				return;
			}
			if (clientSecret == null || clientSecret.isBlank()) {
				getAttribute("error").setValue("clientSecret is required");
				return;
			}
			if (redirectUri == null || redirectUri.isBlank()) {
				getAttribute("error").setValue("redirectUri is required");
				return;
			}

			// Get port from input attribute if provided
			if (getAttribute("port").getValue() instanceof Number) {
				port = ((Number) getAttribute("port").getValue()).intValue();
			}

			// Get base path from input attribute if provided
			if (getAttribute("basePath").getValue() instanceof String) {
				basePath = (String) getAttribute("basePath").getValue();
				if (!basePath.startsWith("/")) {
					basePath = "/" + basePath;
				}
			}

			// Get callback path
			if (getAttribute("callbackPath").getValue() instanceof String) {
				callbackPath = (String) getAttribute("callbackPath").getValue();
				if (!callbackPath.startsWith("/")) {
					callbackPath = "/" + callbackPath;
				}
			}

			if (!running) {
				try {
					startServer();
				} catch (IOException e) {
					getAttribute("error").setValue("Failed to start Patreon OAuth server: " + e.getMessage());
					return;
				}
			}

			while (running && getGraph().isRunning) {
				try {
					Thread.sleep(100);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				}
			}
		} finally {
			stopServer();
		}
	}

	private String generateSessionToken() {
		return java.util.UUID.randomUUID().toString();
	}

	private void enrichWithPatreonData(JSONObject json, HttpExchange exchange) {
		// Check for session token in cookie or Authorization header
		String sessionToken = null;
		
		// Check Authorization header first
		String authHeader = exchange.getRequestHeaders().getFirst("Authorization");
		if (authHeader != null && authHeader.startsWith("Bearer ")) {
			sessionToken = authHeader.substring(7);
		}
		
		// Check cookies
		if (sessionToken == null) {
			String cookieHeader = exchange.getRequestHeaders().getFirst("Cookie");
			if (cookieHeader != null) {
				for (String cookie : cookieHeader.split(";")) {
					String[] parts = cookie.trim().split("=", 2);
					if (parts.length == 2 && "patreon_session".equals(parts[0].trim())) {
						sessionToken = parts[1].trim();
						break;
					}
				}
			}
		}

		// Add Patreon info if session exists
		JSONObject patreon = new JSONObject();
		patreon.put("authenticated", false);
		patreon.put("isPatron", false);

		if (sessionToken != null && sessions.containsKey(sessionToken)) {
			PatreonSession session = sessions.get(sessionToken);
			
			// Refresh token if expired
			if (session.isExpired() && session.refreshToken != null) {
				try {
					refreshSession(session);
				} catch (Exception e) {
					// Token refresh failed, session is invalid
					sessions.remove(sessionToken);
					json.put("patreon", patreon);
					return;
				}
			}
			
			patreon.put("authenticated", true);
			patreon.put("sessionToken", sessionToken);
			
			if (session.userInfo != null) {
				patreon.put("user", session.userInfo);
			}
			
			if (session.memberships != null && session.memberships.length() > 0) {
				patreon.put("isPatron", true);
				patreon.put("memberships", session.memberships);
				
				// Extract primary pledge info
				JSONObject primaryMembership = session.memberships.getJSONObject(0);
				if (primaryMembership.has("patron_status")) {
					patreon.put("patronStatus", primaryMembership.getString("patron_status"));
				}
				if (primaryMembership.has("pledge_cents")) {
					patreon.put("pledgeCents", primaryMembership.getInt("pledge_cents"));
				}
				if (primaryMembership.has("lifetime_support_cents")) {
					patreon.put("lifetimeSupportCents", primaryMembership.getInt("lifetime_support_cents"));
				}
				if (primaryMembership.has("tiers")) {
					patreon.put("tiers", primaryMembership.getJSONArray("tiers"));
					JSONArray tiers = primaryMembership.getJSONArray("tiers");
					if (tiers.length() > 0) {
						JSONObject primaryTier = tiers.getJSONObject(0);
						if (primaryTier.has("title")) {
							patreon.put("tierTitle", primaryTier.getString("title"));
						}
						if (primaryTier.has("id")) {
							patreon.put("tierId", primaryTier.getString("id"));
						}
					}
				}
			}
		}

		json.put("patreon", patreon);
	}

	private void handleOAuthCallback(HttpExchange exchange) throws IOException {
		String query = exchange.getRequestURI().getQuery();
		String code = null;
		String state = null;
		String error = null;

		if (query != null) {
			for (String param : query.split("&")) {
				String[] pair = param.split("=", 2);
				if (pair.length == 2) {
					String key = pair[0];
					String value = java.net.URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
					if ("code".equals(key)) {
						code = value;
					} else if ("state".equals(key)) {
						state = value;
					} else if ("error".equals(key)) {
						error = value;
					}
				}
			}
		}

		if (error != null) {
			String response = "OAuth Error: " + error;
			exchange.sendResponseHeaders(400, response.length());
			try (OutputStream os = exchange.getResponseBody()) {
				os.write(response.getBytes());
			}
			return;
		}

		if (code == null) {
			String response = "Missing authorization code";
			exchange.sendResponseHeaders(400, response.length());
			try (OutputStream os = exchange.getResponseBody()) {
				os.write(response.getBytes());
			}
			return;
		}

		try {
			// Exchange code for tokens
			JSONObject tokenResponse = exchangeCodeForTokens(code);
			
			if (tokenResponse.has("access_token")) {
				String accessToken = tokenResponse.getString("access_token");
				String refreshToken = tokenResponse.optString("refresh_token", null);
				int expiresIn = tokenResponse.optInt("expires_in", 3600);

				// Fetch user data
				JSONObject userData = fetchPatreonUserData(accessToken);

				// Create session
				String sessionToken = generateSessionToken();
				PatreonSession session = new PatreonSession();
				session.accessToken = accessToken;
				session.refreshToken = refreshToken;
				session.expiresAt = System.currentTimeMillis() + (expiresIn * 1000L) - 60000; // 1 min buffer
				
				// Parse user data
				if (userData.has("data")) {
					JSONObject data = userData.getJSONObject("data");
					JSONObject userInfo = new JSONObject();
					userInfo.put("id", data.optString("id", ""));
					if (data.has("attributes")) {
						JSONObject attrs = data.getJSONObject("attributes");
						userInfo.put("email", attrs.optString("email", ""));
						userInfo.put("fullName", attrs.optString("full_name", ""));
						userInfo.put("vanity", attrs.optString("vanity", ""));
						userInfo.put("imageUrl", attrs.optString("image_url", ""));
					}
					session.userInfo = userInfo;
				}

				// Parse memberships
				session.memberships = parseMemberships(userData);

				sessions.put(sessionToken, session);

				// Build login response - include requestId and path for HttpReturnNode compatibility
				String requestId = java.util.UUID.randomUUID().toString();
				String requestPath = exchange.getRequestURI().getPath();
				
				JSONObject loginResponse = new JSONObject();
				loginResponse.put("requestId", requestId);
				loginResponse.put("path", requestPath);
				loginResponse.put("method", "GET");
				loginResponse.put("query", exchange.getRequestURI().getQuery() != null ? exchange.getRequestURI().getQuery() : "");
				loginResponse.put("success", true);
				loginResponse.put("sessionToken", sessionToken);
				loginResponse.put("state", state);
				if (session.userInfo != null) {
					loginResponse.put("user", session.userInfo);
				}
				loginResponse.put("isPatron", session.memberships != null && session.memberships.length() > 0);
				if (session.memberships != null) {
					loginResponse.put("memberships", session.memberships);
				}

				if (publish(exchange, getAttribute("onLogin"), loginResponse)) {
					// Set session cookie and return success page
					exchange.getResponseHeaders().add("Set-Cookie", 
						"patreon_session=" + sessionToken + "; Path=/; HttpOnly; SameSite=Lax"
							+ (exchange instanceof com.sun.net.httpserver.HttpsExchange ? "; Secure" : ""));
					
					String htmlResponse = generateLoginSuccessHtml(session);
					byte[] responseBytes = htmlResponse.getBytes(StandardCharsets.UTF_8);
					exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
					exchange.sendResponseHeaders(200, responseBytes.length);
					try (OutputStream os = exchange.getResponseBody()) {
						os.write(responseBytes);
					}
				}

			} else {
				String errorMsg = tokenResponse.optString("error", "Unknown error during token exchange");
				String response = "OAuth Error: " + errorMsg;
				exchange.sendResponseHeaders(400, response.length());
				try (OutputStream os = exchange.getResponseBody()) {
					os.write(response.getBytes());
				}
			}

		} catch (Exception e) {
			String response = "Patreon sign-in failed";
			exchange.sendResponseHeaders(500, response.length());
			try (OutputStream os = exchange.getResponseBody()) {
				os.write(response.getBytes());
			}
		}
	}

	private JSONObject exchangeCodeForTokens(String code) throws IOException {
		StringBuilder formData = new StringBuilder();
		formData.append("code=").append(URLEncoder.encode(code, StandardCharsets.UTF_8));
		formData.append("&grant_type=authorization_code");
		formData.append("&client_id=").append(URLEncoder.encode(clientId, StandardCharsets.UTF_8));
		formData.append("&client_secret=").append(URLEncoder.encode(clientSecret, StandardCharsets.UTF_8));
		formData.append("&redirect_uri=").append(URLEncoder.encode(redirectUri, StandardCharsets.UTF_8));

		URL url = new URL("https://www.patreon.com/api/oauth2/token");
		HttpURLConnection connection = (HttpURLConnection) url.openConnection();
		connection.setConnectTimeout(15_000);
		connection.setReadTimeout(30_000);
		connection.setInstanceFollowRedirects(false);
		connection.setRequestMethod("POST");
		connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
		connection.setDoOutput(true);

		try (OutputStream os = connection.getOutputStream()) {
			os.write(formData.toString().getBytes(StandardCharsets.UTF_8));
		}

		int responseCode = connection.getResponseCode();
		StringBuilder response = new StringBuilder();

		InputStream is = responseCode >= 200 && responseCode < 300 
			? connection.getInputStream() 
			: connection.getErrorStream();

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				response.append(line);
			}
		}

		return new JSONObject(response.toString());
	}

	private JSONObject fetchPatreonUserData(String accessToken) throws IOException {
		StringBuilder urlBuilder = new StringBuilder("https://www.patreon.com/api/oauth2/v2/identity");
		urlBuilder.append("?fields[user]=email,full_name,vanity,image_url,thumb_url,is_email_verified");
		urlBuilder.append("&fields[member]=patron_status,currently_entitled_amount_cents,lifetime_support_cents,pledge_relationship_start");
		urlBuilder.append("&fields[tier]=title,amount_cents");
		urlBuilder.append("&include=memberships,memberships.currently_entitled_tiers");

		URL url = new URL(urlBuilder.toString());
		HttpURLConnection connection = (HttpURLConnection) url.openConnection();
		connection.setConnectTimeout(15_000);
		connection.setReadTimeout(30_000);
		connection.setInstanceFollowRedirects(false);
		connection.setRequestMethod("GET");
		connection.setRequestProperty("Authorization", "Bearer " + accessToken);

		int responseCode = connection.getResponseCode();
		StringBuilder response = new StringBuilder();

		InputStream is = responseCode >= 200 && responseCode < 300 
			? connection.getInputStream() 
			: connection.getErrorStream();

		try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				response.append(line);
			}
		}

		return new JSONObject(response.toString());
	}

	private JSONArray parseMemberships(JSONObject userData) {
		JSONArray memberships = new JSONArray();
		JSONObject tierMap = new JSONObject();

		if (!userData.has("included")) {
			return memberships;
		}

		JSONArray included = userData.getJSONArray("included");

		// First pass: collect tiers
		for (int i = 0; i < included.length(); i++) {
			JSONObject item = included.getJSONObject(i);
			if ("tier".equals(item.optString("type"))) {
				tierMap.put(item.getString("id"), item);
			}
		}

		// Second pass: process memberships
		for (int i = 0; i < included.length(); i++) {
			JSONObject item = included.getJSONObject(i);
			if ("member".equals(item.optString("type"))) {
				JSONObject membership = new JSONObject();
				membership.put("id", item.getString("id"));

				if (item.has("attributes")) {
					JSONObject attrs = item.getJSONObject("attributes");
					membership.put("patron_status", attrs.optString("patron_status", ""));
					membership.put("pledge_cents", attrs.optInt("currently_entitled_amount_cents", 0));
					membership.put("lifetime_support_cents", attrs.optInt("lifetime_support_cents", 0));
					
					if (attrs.has("pledge_relationship_start") && !attrs.isNull("pledge_relationship_start")) {
						membership.put("pledge_start", attrs.getString("pledge_relationship_start"));
					}
				}

				// Get tiers
				if (item.has("relationships")) {
					JSONObject rels = item.getJSONObject("relationships");
					if (rels.has("currently_entitled_tiers")) {
						JSONObject tiersRel = rels.getJSONObject("currently_entitled_tiers");
						if (tiersRel.has("data") && !tiersRel.isNull("data")) {
							JSONArray tierIds = tiersRel.getJSONArray("data");
							JSONArray tiers = new JSONArray();
							
							for (int j = 0; j < tierIds.length(); j++) {
								String tierId = tierIds.getJSONObject(j).getString("id");
								if (tierMap.has(tierId)) {
									JSONObject tierData = tierMap.getJSONObject(tierId);
									JSONObject tier = new JSONObject();
									tier.put("id", tierId);
									if (tierData.has("attributes")) {
										tier.put("title", tierData.getJSONObject("attributes").optString("title", ""));
										tier.put("amount_cents", tierData.getJSONObject("attributes").optInt("amount_cents", 0));
									}
									tiers.put(tier);
								}
							}
							membership.put("tiers", tiers);
						}
					}

					// Check campaign filter
					if (campaignId != null && !campaignId.isBlank() && rels.has("campaign")) {
						JSONObject campaignRel = rels.getJSONObject("campaign");
						if (campaignRel.has("data") && !campaignRel.isNull("data")) {
							String memberCampaignId = campaignRel.getJSONObject("data").getString("id");
							if (!campaignId.equals(memberCampaignId)) {
								continue; // Skip this membership
							}
						}
					}
				}

				memberships.put(membership);
			}
		}

		return memberships;
	}

	private void refreshSession(PatreonSession session) throws IOException {
		StringBuilder formData = new StringBuilder();
		formData.append("grant_type=refresh_token");
		formData.append("&refresh_token=").append(URLEncoder.encode(session.refreshToken, StandardCharsets.UTF_8));
		formData.append("&client_id=").append(URLEncoder.encode(clientId, StandardCharsets.UTF_8));
		formData.append("&client_secret=").append(URLEncoder.encode(clientSecret, StandardCharsets.UTF_8));

		URL url = new URL("https://www.patreon.com/api/oauth2/token");
		HttpURLConnection connection = (HttpURLConnection) url.openConnection();
		connection.setConnectTimeout(15_000);
		connection.setReadTimeout(30_000);
		connection.setInstanceFollowRedirects(false);
		connection.setRequestMethod("POST");
		connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
		connection.setDoOutput(true);

		try (OutputStream os = connection.getOutputStream()) {
			os.write(formData.toString().getBytes(StandardCharsets.UTF_8));
		}

		int responseCode = connection.getResponseCode();
		if (responseCode >= 200 && responseCode < 300) {
			StringBuilder response = new StringBuilder();
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				while ((line = reader.readLine()) != null) {
					response.append(line);
				}
			}

			JSONObject jsonResponse = new JSONObject(response.toString());
			session.accessToken = jsonResponse.getString("access_token");
			if (jsonResponse.has("refresh_token")) {
				session.refreshToken = jsonResponse.getString("refresh_token");
			}
			int expiresIn = jsonResponse.optInt("expires_in", 3600);
			session.expiresAt = System.currentTimeMillis() + (expiresIn * 1000L) - 60000;

			// Refresh user data
			JSONObject userData = fetchPatreonUserData(session.accessToken);
			session.memberships = parseMemberships(userData);
		} else {
			throw new IOException("Token refresh failed with status " + responseCode);
		}
	}

	private String generateLoginSuccessHtml(PatreonSession session) {
		StringBuilder html = new StringBuilder();
		html.append("<!DOCTYPE html><html><head>");
		html.append("<meta charset=\"UTF-8\">");
		html.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">");
		html.append("<title>Login Successful</title>");
		html.append("<style>");
		html.append("body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; ");
		html.append("display: flex; justify-content: center; align-items: center; min-height: 100vh; ");
		html.append("margin: 0; background: linear-gradient(135deg, #ff424d 0%, #f96854 100%); }");
		html.append(".card { background: white; border-radius: 12px; padding: 2rem; box-shadow: 0 10px 40px rgba(0,0,0,0.2); ");
		html.append("text-align: center; max-width: 400px; }");
		html.append(".avatar { width: 80px; height: 80px; border-radius: 50%; margin-bottom: 1rem; }");
		html.append(".success-icon { font-size: 3rem; margin-bottom: 1rem; }");
		html.append("h1 { color: #1a1a2e; margin: 0 0 0.5rem 0; font-size: 1.5rem; }");
		html.append("p { color: #666; margin: 0.5rem 0; }");
		html.append(".patron-badge { display: inline-block; background: #ff424d; color: white; ");
		html.append("padding: 0.25rem 0.75rem; border-radius: 20px; font-size: 0.875rem; margin-top: 0.5rem; }");
		html.append(".close-note { color: #999; font-size: 0.875rem; margin-top: 1.5rem; }");
		html.append("</style></head><body>");
		html.append("<div class=\"card\">");
		
		if (session.userInfo != null && session.userInfo.has("imageUrl") && !session.userInfo.getString("imageUrl").isEmpty()) {
			html.append("<img class=\"avatar\" src=\"").append(session.userInfo.getString("imageUrl")).append("\" alt=\"Avatar\">");
		} else {
			html.append("<div class=\"success-icon\">✓</div>");
		}
		
		html.append("<h1>Welcome");
		if (session.userInfo != null && session.userInfo.has("fullName")) {
			html.append(", ").append(escapeHtml(session.userInfo.getString("fullName")));
		}
		html.append("!</h1>");
		
		html.append("<p>You have successfully logged in with Patreon.</p>");
		
		if (session.memberships != null && session.memberships.length() > 0) {
			JSONObject membership = session.memberships.getJSONObject(0);
			if (membership.has("tiers")) {
				JSONArray tiers = membership.getJSONArray("tiers");
				if (tiers.length() > 0) {
					String tierTitle = tiers.getJSONObject(0).optString("title", "Patron");
					html.append("<span class=\"patron-badge\">").append(escapeHtml(tierTitle)).append("</span>");
				}
			}
		}
		
		html.append("<p class=\"close-note\">You can close this window.</p>");
		html.append("</div>");
		html.append("<script>if (window.opener) { window.opener.postMessage({ type: 'patreon-login-success' }, '*'); }</script>");
		html.append("</body></html>");
		
		return html.toString();
	}

	private String escapeHtml(String text) {
		if (text == null) return "";
		return text.replace("&", "&amp;")
				   .replace("<", "&lt;")
				   .replace(">", "&gt;")
				   .replace("\"", "&quot;")
				   .replace("'", "&#39;");
	}

	public boolean areDescendantsDone(Attribute attribute) {
		if (getGraph().isRunning == false) {
			return true;
		}
		ArrayList<Node> descendants = getGraph().getAllDescendants(attribute);

		for (Node node : descendants) {
			if (node == this) {
				continue;
			}
			if (node.complete == false) {
				return false;
			}
		}

		return true;
	}

	public boolean lockChildren(Attribute attribute) {
		ArrayList<Node> descendants = getGraph().getAllDescendants(attribute);

		for (Node node : descendants) {
			if (node == this || node == null) {
				continue;
			}
			node.locked = true;
		}

		return true;
	}

	public boolean unlockChildren(Attribute attribute) {
		ArrayList<Node> descendants = getGraph().getAllDescendants(attribute);

		for (Node node : descendants) {
			if (node == this || node == null) {
				continue;
			}
			node.locked = false;
		}

		return true;
	}

	private void safeResetAttribute(Attribute attr) {
		attr.reset();
		resetDescendantsForAttribute(attr);
	}

	public void handleExchange(HttpExchange exchange) throws IOException {
		String path = exchange.getRequestURI().getPath();
		
		// Check if this is the OAuth callback
		String fullCallbackPath = basePath.equals("/") ? callbackPath : basePath + callbackPath;
		if (path.equals(fullCallbackPath) || path.equals(callbackPath)) {
			handleOAuthCallback(exchange);
			return;
		}

		String method = exchange.getRequestMethod();
		if (!Set.of("GET", "POST", "PUT", "DELETE").contains(method)) {
			exchange.sendResponseHeaders(405, -1);
			exchange.close();
			return;
		}
		JSONObject request = GraphHttpServer.readRequest(exchange, java.util.UUID.randomUUID().toString());
		if (request == null) return;
		enrichWithPatreonData(request, exchange);
		request.put("neu_time", System.currentTimeMillis());
		if (publish(exchange, getAttribute(method), request)) {
			exchange.sendResponseHeaders(204, -1);
			exchange.close();
		}
	}

	/** Returns true when no HttpReturnNode claimed the response. */
	private boolean publish(HttpExchange exchange, Attribute output, JSONObject request) {
		String key = "exchange_" + request.getString("requestId");
		getGraph().globalStorage.put(key, exchange);
		boolean unclaimed;
		try {
			lockChildren(output);
			try {
				safeResetAttribute(output);
				output.setValue(request);
			} finally {
				unlockChildren(output);
			}
			while (!areDescendantsDone(output)) Thread.sleep(100);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			exchange.close();
			return false;
		} finally {
			unclaimed = getGraph().globalStorage.remove(key, exchange);
		}
		return unclaimed;
	}

	private synchronized void startServer() throws IOException {
		if (running) return;
		server = GraphHttpServer.create(this, port, "patreon-oauth");
		requestExecutor = Executors.newVirtualThreadPerTaskExecutor();
		server.setExecutor(requestExecutor);
		GraphHttpServer.addContext(server, basePath, this::handleExchange, () -> "GET, POST, PUT, DELETE, OPTIONS");
		boolean useHttps = server instanceof HttpsServer;
		server.start();
		running = true;
		System.out.println((useHttps ? "HTTPS" : "HTTP") + " Patreon OAuth server started on port " + port 
			+ " with base path " + basePath + " and callback path " + callbackPath);
	}

	private void resetDescendantsForAttribute(Attribute attribute) {
		ArrayList<Node> descendants = getGraph().getAllDescendants(attribute);

		for (Node node : descendants) {
			if (node != this) {
				node.locked = true;
			}
		}

		try {
			Node.resetNodes(descendants);
			for (Node node : descendants) {
				if (node != this) {
					node.onGraphReset();
					node.complete = false;
					node.calculating = false;
				}
			}
		} finally {
			for (Node node : descendants) {
				if (node != this) {
					node.locked = false;
				}
			}
		}
	}

	@Override
	public void onRemoved() {
		stopServer();
	}

	@Override
	public void onGraphReset() {
		super.onGraphReset();
		stopServer();
	}

	private synchronized void stopServer() {
		if (requestExecutor != null) {
			requestExecutor.shutdownNow();
			requestExecutor = null;
		}
		if (server != null) {
			server.stop(0);
			server = null;
		}
		running = false;
		sessions.clear();
	}
}

