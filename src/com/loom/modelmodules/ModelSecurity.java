package com.loom.modelmodules;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.json.JSONObject;

import com.jinteractive.main.AppDirs;
import com.loom.modelmodules.ModelTrust.Reviewer;

/** User policy for embedded Python. Keep it separate from graph-editable Loom settings. */
public record ModelSecurity(Mode mode, boolean allowRemote, boolean askDownloads, boolean rememberTrust) {
	public enum Mode { AGENT, ASK, BLOCK }
	public static final ModelSecurity DEFAULT = new ModelSecurity(Mode.AGENT, true, false, true);
	private static final ModelSecurity RESTRICTED = new ModelSecurity(Mode.BLOCK, false, true, false);

	private static Path file() {
		return AppDirs.path("model-trust", "policy.json").toPath();
	}

	public static synchronized ModelSecurity load() {
		Path path = file();
		try {
			if (Files.isSymbolicLink(path.getParent()) || Files.isSymbolicLink(path)) return RESTRICTED;
			if (Files.notExists(path)) return DEFAULT;
			JSONObject json = new JSONObject(Files.readString(path));
			return new ModelSecurity(Mode.valueOf(json.getString("mode")), json.getBoolean("allowRemote"),
					json.getBoolean("askDownloads"), json.getBoolean("rememberTrust"));
		} catch (IOException | RuntimeException unreadable) {
			return RESTRICTED;
		}
	}

	public void save() throws IOException {
		synchronized (ModelSecurity.class) {
			Path path = file();
			Files.createDirectories(path.getParent());
			if (Files.isSymbolicLink(path.getParent())) throw new IOException("Invalid model trust folder");
			Path temp = Files.createTempFile(path.getParent(), "policy-", ".tmp");
			try {
				JSONObject json = new JSONObject().put("mode", mode.name()).put("allowRemote", allowRemote)
						.put("askDownloads", askDownloads).put("rememberTrust", rememberTrust);
				Files.writeString(temp, json.toString(2));
				Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
				ModelReview.policyChanged();
			} finally { Files.deleteIfExists(temp); }
		}
	}

	String manualReason(ModelPackage pack, Reviewer reviewer) {
		if (askDownloads && declaresDownloads(pack.json()))
			return "Your security settings require personal approval for model downloads or packages.";
		if (reviewer == null) return "No supported review model is selected.";
		if (!allowRemote && !reviewer.localOnly())
			return "Your settings allow only Neu’s built-in local model to review code.";
		return null;
	}

	private static boolean declaresDownloads(JSONObject json) {
		JSONObject variants = json.getJSONObject("variants");
		for (String name : variants.keySet())
			for (Object file : variants.getJSONArray(name))
				if (!((JSONObject) file).has("inline")) return true;
		JSONObject profiles = json.getJSONObject("profiles");
		for (String device : profiles.keySet())
			for (Object item : ModelPackage.candidates(profiles, device)) {
				JSONObject profile = (JSONObject) item;
				if (profile.has("requirements") && !profile.getJSONArray("requirements").isEmpty()) return true;
			}
		return false;
	}
}
