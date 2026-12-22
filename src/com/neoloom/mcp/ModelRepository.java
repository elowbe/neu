package com.neoloom.mcp;

import static com.loom.modelmodules.ModelPackage.require;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.regex.Pattern;
import org.json.*;

/** Only read immutable GitHub objects. Never clone, check out, or evaluate repository files. */
final class ModelRepository {
	private static final Pattern URL = Pattern.compile("https://github\\.com/([\\w-]+/[\\w.-]+?)(?:\\.git)?(?:/tree/([\\w.-]+))?/?");
	private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
	interface Reader { JSONObject get(String route) throws Exception; }

	static JSONObject get(String route) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create("https://api.github.com/repos/" + route))
				.header("User-Agent","Neu-model-import").timeout(Duration.ofSeconds(30)).build();
		var response = CLIENT.send(request,HttpResponse.BodyHandlers.ofInputStream());
		try (var in = response.body()) {
			if (response.statusCode() != 200) throw new IOException("GitHub HTTP " + response.statusCode() + " for " + route);
			byte[] data = in.readNBytes(4_194_305);
			require(data.length <= 4_194_304,"Repository metadata too large");
			return new JSONObject(new String(data,StandardCharsets.UTF_8));
		}
	}

	static JSONObject inspect(JSONObject args, Reader reader) throws Exception {
		var match = URL.matcher(args.getString("url"));
		require(match.matches(),"Use a public https://github.com/owner/repo link");
		String repo = match.group(1);
		require(!repo.endsWith("/..") && !repo.endsWith("/."), "Invalid repository");
		String ref = args.optString("ref", match.group(2) == null ? "HEAD" : match.group(2));
		require(ref.matches("[\\w./-]+") && !ref.contains(".."),"Invalid ref");
		String sha = reader.get(repo + "/commits/" + ref).getString("sha");
		require(sha.matches("[0-9a-f]{40}"),"Invalid commit");
		JSONObject tree = reader.get(repo + "/git/trees/" + sha + "?recursive=1");
		JSONArray paths = args.optJSONArray("paths");
		require(paths == null || paths.length() <= 8,"Read at most 8 files at a time");
		JSONArray listing = new JSONArray();
		JSONObject files = new JSONObject();
		for (Object item : tree.getJSONArray("tree")) {
			JSONObject entry = (JSONObject) item;
			String path = entry.getString("path");
			if (!entry.getString("type").equals("blob") || entry.optString("mode").equals("120000")) continue;
			if (listing.length() < 500) listing.put(path);
			if (paths == null ? !path.equalsIgnoreCase("README.md") : !paths.toList().contains(path)) continue;
			String blob = entry.getString("sha");
			require(blob.matches("[0-9a-f]{40}") && entry.optInt("size") <= 131072, "Invalid or oversized file " + path);
			byte[] data = Base64.getMimeDecoder().decode(reader.get(repo + "/git/blobs/" + blob).getString("content"));
			require(data.length <= 131072, "File too large " + path);
			files.put(path,new String(data,StandardCharsets.UTF_8));
		}
		return new JSONObject().put("source","https://github.com/" + repo).put("commit",sha).put("paths",listing)
				.put("truncated",tree.optBoolean("truncated") || listing.length() == 500).put("untrustedFiles",files);
	}
}
