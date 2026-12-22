package com.neoloom.main;

import org.json.JSONObject;

/** Build preferences only. Authorization is re-evaluated on every export. */
public record ModelBuildOptions(boolean review, boolean developerApproved, boolean dependencies, boolean weights) {
	public static final ModelBuildOptions DEFAULT = new ModelBuildOptions(true, true, false, false);
	public static final ModelBuildOptions ASK = new ModelBuildOptions(false, false, false, false);

	public ModelBuildOptions {
		// Fetching build inputs and issuing release grants both require review.
		review |= developerApproved || dependencies || weights;
	}

	static ModelBuildOptions fromJSON(JSONObject json) {
		if (json == null) return DEFAULT;
		return new ModelBuildOptions(json.optBoolean("review"), json.optBoolean("developerApproved"),
				json.optBoolean("dependencies"), json.optBoolean("weights"));
	}

	JSONObject toJSON() {
		return new JSONObject().put("review", review).put("developerApproved", developerApproved)
				.put("dependencies", dependencies).put("weights", weights);
	}
}
