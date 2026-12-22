package com.loom.modelmodules;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.main.AppDirs;
import com.loom.graph.Graph;
import com.loom.modelmodules.ModelTrust.Decision;

class ModelTrustTest {
	@Test void projectAndSessionBoundaries(@TempDir Path temp) throws Exception {
		System.setProperty("app.dir", temp.resolve("app").toString());
		AppDirs.init("ModelTrustTest");
		Path project = Files.createDirectory(temp.resolve("A"));
		var a = ModelTrust.scope(project, "main.neu", null);
		var b = ModelTrust.scope(Files.createDirectory(temp.resolve("B")), "main.neu", null);
		var standalone = ModelTrust.scope(null, "main.neu", null);
		Graph parent = new Graph(), child = new Graph();
		a.bind(parent);
		child.inheritRunContext(parent);
		assertEquals(a, ModelTrust.Scope.from(child));
		assertNull(ModelTrust.Scope.from(Graph.fromJSON(child.toJSON())).project());

		var trust = new ModelTrust();
		var pack = new ModelPackage(ModelModules.example());
		String plan = "small • cpu • python3";
		String key = ModelTrust.boundary(pack, plan);
		var edit = new ModelPackage(pack.json().put("adapter", "# revised\n" + pack.json().getString("adapter")));
		var other = new ModelPackage(pack.json().put("id", "second"));
		assertEquals(key, ModelTrust.boundary(edit, plan));
		trust.grant(a, pack, key, Decision.ONCE);
		assertFalse(trust.trusted(a, pack, key));
		trust.grant(a, pack, key, Decision.SESSION);
		assertTrue(trust.trusted(a, edit, key));
		assertFalse(trust.trusted(b, pack, key));
		assertFalse(trust.trusted(a, other, key));
		assertFalse(new ModelTrust().trusted(a, pack, key));
		assertThrows(java.io.IOException.class, () -> trust.grant(standalone, pack, key, Decision.PROJECT));

		trust.grant(a, pack, key, Decision.PROJECT);
		var restarted = new ModelTrust();
		var reopened = ModelTrust.scope(project, "other.neu", null);
		assertTrue(restarted.trusted(reopened, other, ModelTrust.boundary(other, plan)));
		assertFalse(restarted.trusted(b, pack, key));
		assertFalse(restarted.trusted(a, pack, ModelTrust.boundary(pack, plan + " changed")));
		JSONObject deps = pack.json();
		deps.getJSONObject("profiles").getJSONObject("cpu").put("requirements",
				new JSONArray().put("widget==1 --hash=sha256:" + "1".repeat(64)));
		JSONObject remote = pack.json();
		JSONObject weights = remote.getJSONObject("variants").getJSONArray("small").getJSONObject(0);
		weights.remove("inline");
		weights.put("url", "https://example.org/model.json");
		var personal = new ModelSecurity(ModelSecurity.Mode.AGENT, true, true, true);
		var local = new ModelTrust.Reviewer() {
			public String name() { return "test"; }
			public String identity() { return name(); }
			public boolean localOnly() { return true; }
			public String scan(ModelPackage p, java.util.function.BooleanSupplier cancelled) { return null; }
		};
		assertNull(personal.manualReason(pack, local));
		assertNotNull(personal.manualReason(new ModelPackage(deps), local));
		assertNotNull(personal.manualReason(new ModelPackage(remote), local));
		assertNull(ModelSecurity.DEFAULT.manualReason(new ModelPackage(remote), local));
		assertNull(new ModelSecurity(ModelSecurity.Mode.AGENT, false, false, true).manualReason(pack, local));
		for (JSONObject changed : new JSONObject[] {deps, remote,
				pack.json().put("source", "https://github.com/org/model").put("commit", "a".repeat(40))}) {
			var modified = new ModelPackage(changed);
			assertFalse(restarted.trusted(a, modified, ModelTrust.boundary(modified, plan)));
		}
		try (var files = Files.list(project)) { assertEquals(0, files.count()); }
		restarted.clear(reopened);
		assertFalse(new ModelTrust().trusted(a, pack, key));
	}
}
