package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Fetches user data and pledge/membership information from the Patreon API.
 * 
 * Uses the access token to retrieve the authenticated user's identity,
 * including their membership/pledge status for campaigns they support.
 */
public class PatreonGetUserNode extends Node {
    {
        nodeDescription = "Fetches Patreon identity and membership data using an OAuth access token, optionally selecting a campaign, and returns user details, patron status, pledge, tier, lifetime support, and raw response.";
    }


	private static final String API_BASE = "https://www.patreon.com/api/oauth2/v2";

	public PatreonGetUserNode(Graph graph) {
		super(graph);

		// Input attributes
		addAttribute(new Attribute(this, String.class, "accessToken", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "campaignId", IOState.INPUT, false)); // Optional: filter to specific campaign

		// Output attributes - User info
		addAttribute(new Attribute(this, String.class, "userId", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "email", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "fullName", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "vanity", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "imageUrl", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "thumbUrl", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "isEmailVerified", IOState.OUTPUT, false));

		// Output attributes - Membership/Pledge info
		addAttribute(new Attribute(this, Boolean.class, "isPatron", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Object.class, "memberships", IOState.OUTPUT, false)); // JSONArray of all memberships
		addAttribute(new Attribute(this, Integer.class, "pledgeCents", IOState.OUTPUT, false)); // Current pledge amount in cents
		addAttribute(new Attribute(this, String.class, "patronStatus", IOState.OUTPUT, false)); // active_patron, declined_patron, former_patron
		addAttribute(new Attribute(this, String.class, "currentTierTitle", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "currentTierId", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Integer.class, "lifetimeSupportCents", IOState.OUTPUT, false));

		// Raw response
		addAttribute(new Attribute(this, Object.class, "rawResponse", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		try {
			String accessToken = getAttributeValueAs("accessToken", String.class);
			String campaignId = getAttributeValueAs("campaignId", String.class);

			if (accessToken == null || accessToken.isBlank()) {
				getAttribute("error").setValue("accessToken is required");
				return;
			}

			// Build the API URL with required fields
			StringBuilder urlBuilder = new StringBuilder(API_BASE);
			urlBuilder.append("/identity");
			
			// Request user fields and include memberships
			String fields = "fields[user]=email,full_name,vanity,image_url,thumb_url,is_email_verified,created";
			String memberFields = "fields[member]=patron_status,currently_entitled_amount_cents,lifetime_support_cents,pledge_relationship_start,next_charge_date,will_pay_amount_cents";
			String tierFields = "fields[tier]=title,amount_cents,description";
			String include = "include=memberships,memberships.currently_entitled_tiers";
			
			urlBuilder.append("?").append(fields);
			urlBuilder.append("&").append(memberFields);
			urlBuilder.append("&").append(tierFields);
			urlBuilder.append("&").append(include);

			URL url = new URL(urlBuilder.toString());
			HttpURLConnection connection = (HttpURLConnection) url.openConnection();
			connection.setRequestMethod("GET");
			connection.setRequestProperty("Authorization", "Bearer " + accessToken);
			connection.setRequestProperty("Content-Type", "application/json");

			int responseCode = connection.getResponseCode();
			StringBuilder response = new StringBuilder();

			if (responseCode >= 200 && responseCode < 300) {
				try (BufferedReader reader = new BufferedReader(
						new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
					String line;
					while ((line = reader.readLine()) != null) {
						response.append(line);
					}
				}

				JSONObject jsonResponse = new JSONObject(response.toString());
				getAttribute("rawResponse").setValue(jsonResponse);

				parseUserData(jsonResponse, campaignId);

			} else {
				try (BufferedReader reader = new BufferedReader(
						new InputStreamReader(connection.getErrorStream(), StandardCharsets.UTF_8))) {
					String line;
					while ((line = reader.readLine()) != null) {
						response.append(line);
					}
				}
				getAttribute("error").setValue("API request failed (HTTP " + responseCode + "): " + response.toString());
			}

		} catch (Exception e) {
			getAttribute("error").setValue("Failed to get user data: " + e.getMessage());
			e.printStackTrace();
		}
	}

	private void parseUserData(JSONObject jsonResponse, String campaignId) {
		try {
			// Parse main user data
			if (jsonResponse.has("data")) {
				JSONObject data = jsonResponse.getJSONObject("data");
				
				if (data.has("id")) {
					getAttribute("userId").setValue(data.getString("id"));
				}

				if (data.has("attributes")) {
					JSONObject attrs = data.getJSONObject("attributes");
					
					if (attrs.has("email")) {
						getAttribute("email").setValue(attrs.getString("email"));
					}
					if (attrs.has("full_name")) {
						getAttribute("fullName").setValue(attrs.getString("full_name"));
					}
					if (attrs.has("vanity") && !attrs.isNull("vanity")) {
						getAttribute("vanity").setValue(attrs.getString("vanity"));
					}
					if (attrs.has("image_url") && !attrs.isNull("image_url")) {
						getAttribute("imageUrl").setValue(attrs.getString("image_url"));
					}
					if (attrs.has("thumb_url") && !attrs.isNull("thumb_url")) {
						getAttribute("thumbUrl").setValue(attrs.getString("thumb_url"));
					}
					if (attrs.has("is_email_verified")) {
						getAttribute("isEmailVerified").setValue(attrs.getBoolean("is_email_verified"));
					}
				}

				// Parse membership relationships
				if (data.has("relationships") && data.getJSONObject("relationships").has("memberships")) {
					JSONObject membershipsRel = data.getJSONObject("relationships").getJSONObject("memberships");
					if (membershipsRel.has("data")) {
						JSONArray membershipIds = membershipsRel.getJSONArray("data");
						getAttribute("isPatron").setValue(membershipIds.length() > 0);
					}
				}
			}

			// Parse included data (memberships and tiers)
			if (jsonResponse.has("included")) {
				JSONArray included = jsonResponse.getJSONArray("included");
				JSONArray memberships = new JSONArray();
				JSONObject tierMap = new JSONObject(); // Map tier IDs to tier data

				// First pass: collect all tiers
				for (int i = 0; i < included.length(); i++) {
					JSONObject item = included.getJSONObject(i);
					if ("tier".equals(item.getString("type"))) {
						String tierId = item.getString("id");
						tierMap.put(tierId, item);
					}
				}

				// Second pass: process memberships
				for (int i = 0; i < included.length(); i++) {
					JSONObject item = included.getJSONObject(i);
					if ("member".equals(item.getString("type"))) {
						JSONObject membership = new JSONObject();
						membership.put("id", item.getString("id"));

						if (item.has("attributes")) {
							JSONObject attrs = item.getJSONObject("attributes");
							
							String patronStatus = attrs.optString("patron_status", "");
							int pledgeCents = attrs.optInt("currently_entitled_amount_cents", 0);
							int lifetimeCents = attrs.optInt("lifetime_support_cents", 0);

							membership.put("patron_status", patronStatus);
							membership.put("pledge_cents", pledgeCents);
							membership.put("lifetime_support_cents", lifetimeCents);
							
							if (attrs.has("pledge_relationship_start") && !attrs.isNull("pledge_relationship_start")) {
								membership.put("pledge_start", attrs.getString("pledge_relationship_start"));
							}
							if (attrs.has("next_charge_date") && !attrs.isNull("next_charge_date")) {
								membership.put("next_charge_date", attrs.getString("next_charge_date"));
							}

							// Check if this is for the specified campaign or if no campaign filter
							boolean useThisMembership = true;
							if (campaignId != null && !campaignId.isBlank()) {
								// Check if this membership matches the campaign
								if (item.has("relationships") && 
									item.getJSONObject("relationships").has("campaign")) {
									JSONObject campaignRel = item.getJSONObject("relationships").getJSONObject("campaign");
									if (campaignRel.has("data") && !campaignRel.isNull("data")) {
										String memberCampaignId = campaignRel.getJSONObject("data").getString("id");
										useThisMembership = campaignId.equals(memberCampaignId);
									}
								}
							}

							// Get entitled tiers for this membership
							if (item.has("relationships") && 
								item.getJSONObject("relationships").has("currently_entitled_tiers")) {
								JSONObject tiersRel = item.getJSONObject("relationships").getJSONObject("currently_entitled_tiers");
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

											// Set current tier info on primary outputs if this is the right membership
											if (useThisMembership && j == 0) {
												getAttribute("currentTierTitle").setValue(tier.optString("title", ""));
												getAttribute("currentTierId").setValue(tierId);
											}
										}
									}
									membership.put("tiers", tiers);
								}
							}

							// Set primary outputs if this is the right membership
							if (useThisMembership) {
								getAttribute("patronStatus").setValue(patronStatus);
								getAttribute("pledgeCents").setValue(pledgeCents);
								getAttribute("lifetimeSupportCents").setValue(lifetimeCents);
							}
						}

						memberships.put(membership);
					}
				}

				getAttribute("memberships").setValue(memberships);
				
				if (memberships.length() == 0) {
					getAttribute("isPatron").setValue(false);
				}
			}

		} catch (Exception e) {
			getAttribute("error").setValue("Failed to parse user data: " + e.getMessage());
			e.printStackTrace();
		}
	}
}

