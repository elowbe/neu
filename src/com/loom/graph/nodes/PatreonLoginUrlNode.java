package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Generates a Patreon OAuth login URL for users to authenticate.
 * 
 * This node creates the authorization URL that should be presented to users
 * to initiate the Patreon login flow. After the user authenticates,
 * Patreon will redirect them to your specified redirect URI with an authorization code.
 */
public class PatreonLoginUrlNode extends Node {
    {
        nodeDescription = "Builds a Patreon OAuth authorization URL from client ID, redirect URI, scopes, and optional state; does not open a browser or authenticate by itself.";
    }


	public PatreonLoginUrlNode(Graph graph) {
		super(graph);

		// Input attributes
		addAttribute(new Attribute(this, String.class, "clientId", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "redirectUri", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "scopes", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "state", IOState.INPUT, false));

		// Output attributes
		addAttribute(new Attribute(this, String.class, "loginUrl", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			String clientId = getAttributeValueAs("clientId", String.class);
			String redirectUri = getAttributeValueAs("redirectUri", String.class);
			String scopes = getAttributeValueAs("scopes", String.class);
			String state = getAttributeValueAs("state", String.class);

			if (clientId == null || clientId.isBlank()) {
				getAttribute("error").setValue("clientId is required");
				return;
			}

			if (redirectUri == null || redirectUri.isBlank()) {
				getAttribute("error").setValue("redirectUri is required");
				return;
			}

			// Default scopes for getting user identity and pledge information
			if (scopes == null || scopes.isBlank()) {
				scopes = "identity identity.memberships campaigns campaigns.members";
			}

			StringBuilder urlBuilder = new StringBuilder();
			urlBuilder.append("https://www.patreon.com/oauth2/authorize");
			urlBuilder.append("?response_type=code");
			urlBuilder.append("&client_id=").append(URLEncoder.encode(clientId, StandardCharsets.UTF_8));
			urlBuilder.append("&redirect_uri=").append(URLEncoder.encode(redirectUri, StandardCharsets.UTF_8));
			urlBuilder.append("&scope=").append(URLEncoder.encode(scopes, StandardCharsets.UTF_8));

			if (state != null && !state.isBlank()) {
				urlBuilder.append("&state=").append(URLEncoder.encode(state, StandardCharsets.UTF_8));
			}

			String loginUrl = urlBuilder.toString();
			getAttribute("loginUrl").setValue(loginUrl);

		} catch (Exception e) {
			getAttribute("error").setValue("Failed to generate login URL: " + e.getMessage());
			e.printStackTrace();
		}
	}
}

