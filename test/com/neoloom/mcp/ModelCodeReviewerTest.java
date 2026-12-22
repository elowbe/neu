package com.neoloom.mcp;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicBoolean;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import com.loom.agent.AgentEvents;
import com.loom.agent.AgentProvider;
import com.loom.agent.AgentRequest;
import com.loom.agent.AgentTranscript;
import com.loom.modelmodules.ModelModules;
import com.loom.modelmodules.ModelPackage;

class ModelCodeReviewerTest {
	private static final class Provider implements AgentProvider {
		AgentRequest request;
		String reply;

		@Override public String run(AgentRequest request, AgentEvents events) {
			this.request = request;
			if (reply == null) {
				String text = AgentTranscript.userText(request.userMessage());
				events.onText("TRUST " + text.substring(text.length() - 12));
			}
			return reply;
		}
		@Override public void cancel() {}
	}

	@Test void reviewsWholePackageInIsolation() throws Exception {
		var reviewer = (ModelCodeReviewer) ModelCodeReviewer.forModel("openai:test", null);
		assertNull(ModelCodeReviewer.forModel("unknown:test", null));
		Provider fake = new Provider();
		var pack = new ModelPackage(ModelModules.example().put("helpers", new JSONObject().put("util.py", "# hello")));
		assertNull(reviewer.scan(pack, () -> false, fake));
		assertTrue(fake.request.history().isEmpty());
		assertTrue(fake.request.tools().isEmpty());
		String input = AgentTranscript.userText(fake.request.userMessage());
		assertTrue(input.contains(ModelPackage.canonical(pack.json())));
		assertEquals("test", fake.request.model());
		fake.reply = "ASK Unknown weights";
		assertEquals("Unknown weights", reviewer.scan(pack, () -> false, fake));
		for (String bad : new String[] {"", "TRUST", "TRUST something", "TRUST " + pack.digest.substring(0,12) + " maybe"}) {
			fake.reply = bad;
			assertNotNull(reviewer.scan(pack, () -> false, fake));
		}
	}

	@Test void escalatesSensitiveOrIncompleteCodeAndCancels() throws Exception {
		var reviewer = (ModelCodeReviewer) ModelCodeReviewer.forModel("anthropic:test", null);
		Provider fake = new Provider();
		for (JSONObject definition : new JSONObject[] {
				ModelModules.example().put("adapter", "import subprocess"),
				ModelModules.example().put("adapter", "api_key = 'example'"),
				ModelModules.example().put("source", "https://example.org/?token=example")
						.put("commit", "0".repeat(40)),
				ModelModules.example().put("config", new JSONObject().put("password", "example")),
				ModelModules.example().put("helpers", new JSONObject().put("util.py", "import pickle")),
				ModelModules.example().put("adapter", "#".repeat(25_000)) }) {
			assertNotNull(reviewer.scan(new ModelPackage(definition), () -> false, fake));
			assertNull(fake.request);
		}
		var stop = new AtomicBoolean();
		var stopped = new AtomicBoolean();
		AgentProvider slow = new AgentProvider() {
			public String run(AgentRequest req, AgentEvents events) throws Exception {
				stop.set(true);
				Thread.sleep(5000);
				return "TRUST";
			}
			public void cancel() { stopped.set(true); }
		};
		var pack = new ModelPackage(ModelModules.example());
		assertThrows(InterruptedException.class, () -> reviewer.scan(pack, stop::get, slow));
		assertTrue(stopped.get());
	}
}
