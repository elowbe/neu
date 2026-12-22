package com.loom.modelmodules;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.EventQueue;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.neo.NeoFileExplorerDisplay;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.math.Vector2D;
import com.loom.gui.ModelReviewDisplay;
import com.neoloom.gui.ModelModuleEditor;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuGraph;
import com.neoloom.project.NeuProject;

final class ModelPanelTest {
	private static final class Panel extends Neu {
		@Override public void init() {}
		void press(int code) {
			for (int id : new int[] {KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED})
				processKeyEvent(new KeyEvent(this, id, System.currentTimeMillis(), 0, code, KeyEvent.CHAR_UNDEFINED));
		}
	}

	private static void draw(Display display) {
		var g = new BufferedImage(960, 660, BufferedImage.TYPE_INT_ARGB).createGraphics();
		try { display.draw(g); } finally { g.dispose(); }
	}

	private static void click(Display display, int x, int y) {
		Display.setHovered(display);
		var panel = display.graphicsPanel;
		panel.getInputController().setManualMousePosition(x, y);
		panel.onMouseDown(ButtonType.LEFT);
		panel.onMouseUp(ButtonType.LEFT);
	}

	private static ModelReviewDisplay awaitReview() throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		do {
			EventQueue.invokeAndWait(() -> {});
			if (Display.getFocused() instanceof ModelReviewDisplay review) return review;
			Thread.sleep(10);
		} while (System.nanoTime() < deadline);
		throw new AssertionError("Expected an in-panel review");
	}

	@Test @org.junit.jupiter.api.Timeout(30) void nativeEditorAndReview(@TempDir Path temp) throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("app.dir", temp.toString());
		AppDirs.init("ModelPanelTest");
		Panel panel = new Panel();
		panel.setSize(960, 660);
		while (panel.cameras.size() < 5) panel.cameras.add(new Camera(panel));
		var behind = new Display(panel, panel.getCamera(0), new Box()) {
			int events;
			@Override public boolean onScreen() { return true; }
			@Override public void draw(java.awt.Graphics2D g) {}
			@Override public void think(Float delta) {}
			@Override public void onFocus() {}
			@Override public void onMouseDown(Vector2D mouse, ButtonType button) { events++; }
			@Override public void onMouseUp(Vector2D mouse, ButtonType button) { events++; }
			@Override public void onScroll(Vector2D mouse, int amount) { events++; }
		};
		behind.takeFocus();
		NeuGraph previous = Neu.mainNodeGraph;
		NeuGraph graph = new NeuGraph();
		graph.file = NeuProject.create(temp.resolve("project").toFile(), "Models").mainFile();
		String main = Files.readString(graph.file.toPath());
		Neu.mainNodeGraph = graph;
		ModelReview.install(panel);
		try {
			ModelModuleEditor.open(panel, graph);
			var editor = assertInstanceOf(ModelModuleEditor.class, Display.getFocused());
			draw(editor);
			click(editor, 405, 620); // Open folder
			assertInstanceOf(NeoFileExplorerDisplay.class, Display.getFocused());
			panel.press(KeyEvent.VK_ESCAPE);
			assertSame(editor, Display.getFocused());
			click(editor, 255, 620); // Open file
			var picker = assertInstanceOf(NeoFileExplorerDisplay.class, Display.getFocused());
			picker.setValue(Path.of("examples/iris.neu").toAbsolutePath().toFile());
			panel.press(KeyEvent.VK_ENTER);
			assertSame(editor, Display.getFocused());
			draw(editor);
			click(editor, 855, 620); // Generate
			assertTrue(Files.isRegularFile(graph.file.toPath().resolveSibling("ai/iris/classify.neu")));
			assertEquals(main, Files.readString(graph.file.toPath()));

			click(editor, 705, 620); // Test, stopping before any code runs
			var prompt = awaitReview();
			draw(prompt);
			panel.onScroll(-1, false, false);
			panel.press(KeyEvent.VK_ESCAPE);
			assertTrue(prompt.isDestroyed());
			assertSame(editor, Display.getFocused());

			ModelPackage pack = new ModelPackage(ModelModules.example());
			String plan = UUID.randomUUID().toString();
			AtomicBoolean stop = new AtomicBoolean();
			try (var worker = Executors.newSingleThreadExecutor()) {
				try {
					var declined = worker.submit(() -> { ModelReview.check(pack, "small", plan); return true; });
					draw(awaitReview());
					panel.press(KeyEvent.VK_END);
					panel.press(KeyEvent.VK_ENTER);
					assertInstanceOf(IllegalStateException.class,
							assertThrows(ExecutionException.class, () -> declined.get(5, TimeUnit.SECONDS)).getCause());
					assertSame(editor, Display.getFocused());
					var stopped = worker.submit(() -> { ModelReview.check(pack, "small", plan, stop::get); return true; });
					awaitReview();
					stop.set(true);
					assertInstanceOf(InterruptedException.class,
							assertThrows(ExecutionException.class, () -> stopped.get(5, TimeUnit.SECONDS)).getCause());
					EventQueue.invokeAndWait(() -> {});
					assertSame(editor, Display.getFocused());
					var approved = worker.submit(() -> { ModelReview.check(pack, "small", plan); return true; });
					var once = awaitReview();
					panel.getInputController().setManualMouseMode(true);
					click(once, 830, 620);
					assertFalse(once.isDestroyed(), "Agent UI automation cannot grant model trust");
					panel.getInputController().setManualMouseMode(false);
					click(once, 830, 620); // Trust once
					assertTrue(approved.get(5, TimeUnit.SECONDS));
					assertSame(editor, Display.getFocused());

					var session = worker.submit(() -> { ModelReview.check(pack, "small", plan); return true; });
					var again = awaitReview(); // Once must not be cached
					click(again, 690, 527); // Session, second of two
					click(again, 830, 620);
					assertTrue(session.get(5, TimeUnit.SECONDS));
					var edit = new ModelPackage(pack.json().put("adapter", pack.json().getString("adapter") + "\n# edit"));
					assertTrue(worker.submit(() -> { ModelReview.check(edit, "small", plan); return true; })
							.get(5, TimeUnit.SECONDS));

					var reviewer = new ModelTrust.Reviewer() {
						int calls;
						public String name() { return "test:reviewer"; }
						public String identity() { return name(); }
						public String scan(ModelPackage p, java.util.function.BooleanSupplier cancelled) {
							calls++;
							if (p.id.equals("unavailable")) throw new IllegalStateException("Provider unavailable");
							return p.digest.equals(pack.digest) ? null : "Check this edit.";
						}
					};
					graph.activeReviewer = reviewer;
					var scope = graph.modelScope();
					assertNotNull(scope.project());
					var auto = worker.submit(() -> {
						ModelReview.check(pack, "small", plan, () -> false, scope, ignored -> {});
						ModelReview.check(pack, "small", plan, () -> false, scope, ignored -> {});
						return true;
					});
					// No mouse or keyboard approval is needed, including the first test.
					assertTrue(auto.get(5, TimeUnit.SECONDS));
					assertSame(editor, Display.getFocused());
					assertEquals(1, reviewer.calls);
					var escalated = worker.submit(() -> {
						ModelReview.check(edit, "small", plan, () -> false, scope, ignored -> {});
						return true;
					});
					var manual = awaitReview();
					draw(manual);
					assertEquals(2, reviewer.calls);
					click(manual, 750, 527); // Project, third of three on escalation
					click(manual, 830, 620);
					assertTrue(escalated.get(5, TimeUnit.SECONDS));
					assertTrue(new ModelTrust().trusted(scope, edit, ModelTrust.boundary(edit, plan)));
					click(editor, 840, 35); // Reset trust
					panel.press(KeyEvent.VK_ENTER);
					assertFalse(new ModelTrust().trusted(scope, edit, ModelTrust.boundary(edit, plan)));
					var askFirst = new ModelSecurity(ModelSecurity.Mode.ASK, true, false, true);
					askFirst.save();
					var explicit = worker.submit(() -> {
						ModelReview.check(pack, "small", plan, () -> false, scope, ignored -> {});
						return true;
					});
					var choose = awaitReview();
					assertEquals(2, reviewer.calls);
					click(choose, 785, 527); // Agent review, fourth of four
					draw(choose);
					click(choose, 830, 620);
					assertTrue(explicit.get(5, TimeUnit.SECONDS));
					assertEquals(3, reviewer.calls);

					new ModelSecurity(ModelSecurity.Mode.AGENT, false, false, true).save();
					var restricted = worker.submit(() -> {
						ModelReview.check(pack, "small", plan, () -> false, scope, ignored -> {});
						return true;
					});
					draw(awaitReview());
					panel.press(KeyEvent.VK_ESCAPE);
					assertThrows(ExecutionException.class, () -> restricted.get(5, TimeUnit.SECONDS));
					assertEquals(3, reviewer.calls, "Disabled providers must never see the package");

					new ModelSecurity(ModelSecurity.Mode.AGENT, true, false, false).save();
					for (int i = 0; i < 2; i++)
						ModelReview.check(pack, "small", plan, () -> false, scope, ignored -> {});
					assertEquals(5, reviewer.calls, "Ignoring approvals requires a fresh scan per run");

					new ModelSecurity(ModelSecurity.Mode.BLOCK, true, false, true).save();
					assertThrows(IllegalStateException.class,
							() -> ModelReview.check(pack, "small", plan, () -> false, scope, ignored -> {}));
					assertSame(editor, Display.getFocused());
					assertEquals(5, reviewer.calls);
					ModelSecurity.DEFAULT.save();
					var unavailable = new ModelPackage(pack.json().put("id", "unavailable"));
					var failure = worker.submit(() -> {
						ModelReview.check(unavailable, "small", plan, () -> false, scope, ignored -> {});
						return true;
					});
					draw(awaitReview());
					assertEquals(6, reviewer.calls);
					panel.press(KeyEvent.VK_ESCAPE);
					assertThrows(ExecutionException.class, () -> failure.get(5, TimeUnit.SECONDS));
				} finally { worker.shutdownNow(); }
			}
			panel.press(KeyEvent.VK_ESCAPE);
			assertTrue(editor.isDestroyed());
			assertSame(behind, Display.getFocused());
			assertEquals(0, behind.events, "Dialog input must never reach the underlying graph");
		} finally {
			behind.destroy();
			Neu.mainNodeGraph = previous;
			ModelReview.install(null);
		}
	}
}
