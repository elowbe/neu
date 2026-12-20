package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import org.json.JSONObject;

/**
 * Validates Patreon data from an HTTP request enriched by PatreonOAuthServerNode.
 * 
 * This node extracts and validates the Patreon authentication and pledge information
 * from an incoming request JSON object. Use this to implement tier-based access control.
 */
public class PatreonValidateSessionNode extends Node {
    {
        nodeDescription = "Evaluates Patreon data already attached to a request against authentication, patron, minimum pledge, tier, and status requirements; returns validation/failure reason and extracted membership data without contacting Patreon.";
    }


	public PatreonValidateSessionNode(Graph graph) {
		super(graph);

		// Input: the request JSON from PatreonOAuthServerNode
		addAttribute(new Attribute(this, Object.class, "request", IOState.INPUT, true));
		
		// Validation criteria
		addAttribute(new Attribute(this, Boolean.class, "requireAuthenticated", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "requirePatron", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "minimumPledgeCents", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "requiredTierId", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "requiredPatronStatus", IOState.INPUT, false)); // e.g., "active_patron"

		// Output: validation result
		addAttribute(new Attribute(this, Boolean.class, "isValid", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "failureReason", IOState.OUTPUT, false));
		
		// Extracted Patreon info
		addAttribute(new Attribute(this, Boolean.class, "isAuthenticated", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "isPatron", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "patronStatus", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "pledgeCents", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "tierTitle", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "tierId", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "user", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "memberships", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			Object requestObj = getAttribute("request").getValue();
			
			if (!(requestObj instanceof JSONObject)) {
				getAttribute("isValid").setValue(false);
				getAttribute("failureReason").setValue("Invalid request object");
				return;
			}

			JSONObject request = (JSONObject) requestObj;
			
			// Check if patreon data exists
			if (!request.has("patreon")) {
				getAttribute("isValid").setValue(false);
				getAttribute("failureReason").setValue("No Patreon data in request");
				getAttribute("isAuthenticated").setValue(false);
				getAttribute("isPatron").setValue(false);
				return;
			}

			JSONObject patreon = request.getJSONObject("patreon");
			
			// Extract basic info
			boolean isAuthenticated = patreon.optBoolean("authenticated", false);
			boolean isPatron = patreon.optBoolean("isPatron", false);
			String patronStatus = patreon.optString("patronStatus", "");
			int pledgeCents = patreon.optInt("pledgeCents", 0);
			String tierTitle = patreon.optString("tierTitle", "");
			String tierId = patreon.optString("tierId", "");

			getAttribute("isAuthenticated").setValue(isAuthenticated);
			getAttribute("isPatron").setValue(isPatron);
			getAttribute("patronStatus").setValue(patronStatus);
			getAttribute("pledgeCents").setValue(pledgeCents);
			getAttribute("tierTitle").setValue(tierTitle);
			getAttribute("tierId").setValue(tierId);

			if (patreon.has("user")) {
				getAttribute("user").setValue(patreon.getJSONObject("user"));
			}
			if (patreon.has("memberships")) {
				getAttribute("memberships").setValue(patreon.getJSONArray("memberships"));
			}

			// Get validation criteria
			Boolean requireAuthenticated = getAttributeValueAs("requireAuthenticated", Boolean.class);
			Boolean requirePatron = getAttributeValueAs("requirePatron", Boolean.class);
			Integer minimumPledgeCents = getAttributeValueAs("minimumPledgeCents", Integer.class);
			String requiredTierId = getAttributeValueAs("requiredTierId", String.class);
			String requiredPatronStatus = getAttributeValueAs("requiredPatronStatus", String.class);

			// Validate
			boolean isValid = true;
			String failureReason = null;

			if (requireAuthenticated != null && requireAuthenticated && !isAuthenticated) {
				isValid = false;
				failureReason = "User is not authenticated";
			} else if (requirePatron != null && requirePatron && !isPatron) {
				isValid = false;
				failureReason = "User is not a patron";
			} else if (minimumPledgeCents != null && minimumPledgeCents > 0 && pledgeCents < minimumPledgeCents) {
				isValid = false;
				failureReason = "Pledge amount (" + pledgeCents + " cents) is below minimum (" + minimumPledgeCents + " cents)";
			} else if (requiredTierId != null && !requiredTierId.isBlank() && !requiredTierId.equals(tierId)) {
				isValid = false;
				failureReason = "User does not have required tier";
			} else if (requiredPatronStatus != null && !requiredPatronStatus.isBlank() && !requiredPatronStatus.equals(patronStatus)) {
				isValid = false;
				failureReason = "Patron status is '" + patronStatus + "', required '" + requiredPatronStatus + "'";
			}

			getAttribute("isValid").setValue(isValid);
			if (failureReason != null) {
				getAttribute("failureReason").setValue(failureReason);
			}

		} catch (Exception e) {
			getAttribute("isValid").setValue(false);
			getAttribute("failureReason").setValue("Validation error: " + e.getMessage());
			getAttribute("error").setValue("Failed to validate Patreon session: " + e.getMessage());
			e.printStackTrace();
		}
	}
}

