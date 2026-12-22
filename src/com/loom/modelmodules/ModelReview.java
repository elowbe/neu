package com.loom.modelmodules;

import java.awt.EventQueue;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.json.JSONObject;

import com.jinteractive.main.GraphicsPanel;
import com.loom.gui.ModelReviewDisplay;
import com.loom.modelmodules.ModelTrust.Decision;
import com.loom.modelmodules.ModelTrust.Scope;

/** All decisions originate in the host, never in the module or the author's MCP arguments. */
public final class ModelReview {
	private static final ReentrantLock reviewing = new ReentrantLock(true);
	private static volatile GraphicsPanel host;
	private static volatile ModelTrust trust = new ModelTrust();

	private ModelReview() {}

	public static void install(GraphicsPanel panel) {
		if (host != panel) trust = new ModelTrust();
		host = panel;
	}

	static void policyChanged() {
		trust = new ModelTrust();
	}

	static ModelSecurity policy() {
		ModelSecurity policy = host == null ? ModelSecurity.DEFAULT : ModelSecurity.load();
		if (policy.mode() == ModelSecurity.Mode.BLOCK)
			throw new IllegalStateException("Model execution is blocked in Settings → Code Execution.");
		return policy;
	}

	public static void resetAll() throws IOException {
		trust.clearAll();
	}

	public static void reset(Scope scope) throws IOException {
		trust.clear(scope);
	}

	public static void check(ModelPackage pack, String variant, String plan) throws Exception {
		check(pack, variant, plan, () -> false);
	}

	static void check(ModelPackage pack, String variant, String plan, BooleanSupplier cancelled) throws Exception {
		check(pack, variant, plan, cancelled, ModelTrust.STANDALONE, ignored -> {});
	}

	static void check(ModelPackage pack, String variant, String plan, BooleanSupplier cancelled,
			Scope scope, Consumer<String> status) throws Exception {
		String key = ModelPackage.hash(pack.digest + "\n" + plan);
		if (Arrays.asList(System.getProperty("neu.model.approve", "").split(",")).contains(key)) {
			policy();
			return;
		}
		if (EventQueue.isDispatchThread()) throw new IllegalStateException("Run inference on a graph worker");
		while (!reviewing.tryLock(100, TimeUnit.MILLISECONDS)) checkActive(cancelled);
		try {
			checkActive(cancelled);
			GraphicsPanel panel = host;
			if (panel == null)
				throw new IllegalStateException("Review package " + pack.digest + " and " + plan
						+ " before launching with -Dneu.model.approve=" + key);
			ModelTrust session = trust;
			ModelSecurity policy = policy();
			ModelTrust store = policy.rememberTrust() ? session : new ModelTrust();
			BooleanSupplier stopped = () -> cancelled.getAsBoolean() || session != trust;
			String boundary = ModelTrust.boundary(pack, plan);
			if (policy.rememberTrust() && store.trusted(scope, pack, boundary)) return;
			String reason = policy.manualReason(pack, scope.reviewer());
			boolean scan = reason == null && store.automatic(scope, pack, boundary);
			if (!scan && reason == null && policy.mode() == ModelSecurity.Mode.AGENT) {
				store.grant(scope, pack, boundary, Decision.AGENT);
				scan = true;
			}
			for (;;) {
				checkActive(stopped);
				if (scan) {
					status.accept("Reviewing code with " + scope.reviewer().name());
					try { reason = store.review(scope, pack, stopped); }
					catch (InterruptedException interrupted) { throw interrupted; }
					catch (Exception unavailable) { reason = "Agent review failed. Please review manually."; }
					checkActive(stopped);
					if (reason == null) return;
				}
				status.accept("Waiting for model approval");
				Decision choice = ask(panel, pack, scope, details(pack, variant, plan), reason, policy, stopped, null);
				checkActive(stopped);
				if (choice == Decision.CANCEL) throw new IllegalStateException("Model execution declined");
				if (choice == Decision.ONCE) return;
				store.grant(scope, pack, boundary, choice);
				if (choice != Decision.AGENT) return;
				scan = true;
			}
		} finally {
			reviewing.unlock();
		}
	}

	/** Never promote a session grant, project preference or CLI override into a release grant. */
	public static void reviewBuild(ModelPackage pack, ModelTrust.Reviewer reviewer, boolean developer) throws Exception {
		if (EventQueue.isDispatchThread()) throw new IllegalStateException("Build on a worker thread");
		reviewing.lockInterruptibly();
		try {
			ModelSecurity policy = policy();
			ModelTrust current = trust;
			BooleanSupplier stopped = () -> current != trust;
			String reason = policy.manualReason(pack, reviewer);
			if (reason == null && policy.mode() == ModelSecurity.Mode.AGENT) {
				try { reason = reviewer.scan(pack, stopped); }
				catch (InterruptedException cancelled) { throw cancelled; }
				catch (Exception unavailable) { reason = "Agent review failed. Please review manually."; }
				checkActive(stopped);
				if (reason == null) return;
			}
			if (host == null) throw new IllegalStateException("Build review required for " + pack.id + ". " + reason);
			String action = developer ? "Approve release" : "Approve build";
			String impact = developer ? "Users will run this code without a prompt, including all declared profiles and downloads."
					: "Allow packaging of these model files. Users will still approve execution.";
			Decision choice = ask(host, pack, ModelTrust.STANDALONE, details(pack, pack.defaultVariant(), impact),
					impact + (reason == null ? "" : "\n" + reason), policy, stopped, action);
			checkActive(stopped);
			if (choice != Decision.ONCE) throw new IllegalStateException("Build review declined for " + pack.id);
		} finally { reviewing.unlock(); }
	}

	private static Decision ask(GraphicsPanel panel, ModelPackage pack, Scope scope, String details, String reason,
			ModelSecurity policy, BooleanSupplier cancelled, String buildAction) throws Exception {
		CompletableFuture<Decision> answer = new CompletableFuture<>();
		EventQueue.invokeLater(() -> {
			if (answer.isDone()) return;
			try {
				var display = new ModelReviewDisplay(panel, pack.id + " / " + pack.task, details,
						scope.project(), scope.reviewer() == null ? null : scope.reviewer().name(), reason,
						buildAction == null && policy.rememberTrust(), answer::complete, buildAction);
				answer.whenComplete((value, error) -> EventQueue.invokeLater(display::destroy));
			} catch (RuntimeException error) {
				answer.completeExceptionally(error);
			}
		});
		try {
			for (;;) {
				checkActive(cancelled);
				try { return answer.get(100, TimeUnit.MILLISECONDS); }
				catch (TimeoutException waiting) { /* Poll graph cancellation while the dialog is open. */ }
			}
		} finally { answer.complete(Decision.CANCEL); }
	}

	static void checkActive(BooleanSupplier cancelled) throws InterruptedException {
		if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
			throw new InterruptedException("Model review cancelled");
	}

	private static String details(ModelPackage pack, String variant, String plan) {
		JSONObject json = pack.json();
		String code = json.remove("adapter").toString();
		long bytes = 0;
		boolean partial = false;
		for (Object item : json.getJSONObject("variants").getJSONArray(variant)) {
			JSONObject file = (JSONObject) item;
			if (file.has("bytes")) bytes += file.getLong("bytes");
			else if (!file.has("inline")) partial = true;
		}
		return "External model data: " + (partial ? "at least " : "") + bytes + " bytes (plus dependencies)"
				+ "\n" + plan + "\n" + pack.digest + "\n\nPython adapter\n\n" + code
				+ "\n\nManifest, downloads and dependencies\n\n" + json.toString(2);
	}
}
