package com.neoloom.gui;

import java.awt.EventQueue;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.modelmodules.ModelModules;
import com.loom.modelmodules.ModelReview;
import com.loom.modelmodules.ModelPackage;
import com.neoloom.gui.NeuModal.Field;
import com.neoloom.gui.NeuUI.ButtonStyle;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuGraph;
import com.neoloom.main.Submodules;

/** A private, in-panel draft. Only Generate writes to the project, always to new files. */
public final class ModelModuleEditor extends Display {
	private static final long serialVersionUID = 1L;
	private static final String[] TABS = {"Manifest", "Adapter", "Inputs", "Expected", "Format"};
	private static final String[] ACTIONS = {"Example", "Open file", "Open folder", "Validate", "Test", "Generate"};
	private final Rectangle card = new Rectangle(), close = new Rectangle(), reset = new Rectangle();
	private final Rectangle[] tabs = new Rectangle[TABS.length], buttons = new Rectangle[ACTIONS.length];
	private final NeuUI.Motion motion = new NeuUI.Motion();
	private final Predicate<KeyEvent> keys = this::key;
	private final NeuGraph graph;
	private final Path root;
	private final Display previous;
	private final Field[] fields = new Field[TABS.length];
	private final AtomicBoolean stopped = new AtomicBoolean();
	private Field log;
	private int selected;
	private boolean running, dragging, logFocused;

	public static void open(GraphicsPanel panel, NeuGraph graph) {
		if (graph == null) return;
		if (getFocused() instanceof ModelModuleEditor) return;
		new ModelModuleEditor(panel, graph);
	}

	private ModelModuleEditor(GraphicsPanel panel, NeuGraph graph) {
		super(panel, panel.getCamera(panel.cameras.size() - 1), new Box());
		this.graph = graph;
		root = Submodules.folder(graph).toPath();
		previous = getFocused();
		elevation = Integer.MAX_VALUE - 2;
		movable = false;
		for (int i = 0; i < tabs.length; i++) tabs[i] = new Rectangle();
		for (int i = 0; i < buttons.length; i++) buttons[i] = new Rectangle();
		load(ModelModules.example());
		layout();
		takeFocus();
		panel.addKeyInterceptor(keys);
	}

	private void load(JSONObject doc) {
		fields[1] = new Field("Python adapter", doc.remove("adapter").toString(), true);
		fields[0] = new Field("Model definition · JSON", doc.toString(2), true);
		fields[2] = new Field("Test inputs · JSON", "{}", true);
		fields[3] = new Field("Expected outputs · JSON", "{}", true);
		fields[4] = new Field("Package format", ModelPackage.FORMAT, true);
		selected = 0;
		logFocused = false;
		message("Open a package folder, JSON definition or generated .neu file.\n"
				+ "Generate saves new files under " + root.resolve("ai") + ".");
	}

	private synchronized void message(String text) {
		log = new Field("Output", text, true);
	}

	@Override public synchronized void destroy() {
		if (isDestroyed()) return;
		stopped.set(true);
		graphicsPanel.removeKeyInterceptor(keys);
		boolean restore = isFocused();
		super.destroy();
		if (restore && previous != null && previous.isEnabled() && !previous.isDestroyed()) previous.takeFocus();
	}

	private void layout() {
		Vector2D tl = getCamera().screenToWorld(new Vector2D()).clone();
		Vector2D br = getCamera().screenToWorld(new Vector2D(graphicsPanel.getWidth(), graphicsPanel.getHeight()));
		bounds.position.set(tl.x, tl.y);
		bounds.size.set(br.x - tl.x, br.y - tl.y);
		int w = Math.min(980, bounds.getWidth() - 24), h = Math.min(760, bounds.getHeight() - 24);
		card.setBounds((bounds.getWidth() - w) / 2, (bounds.getHeight() - h) / 2, w, h);
		NeuUI.placeClose(close, w, NeuUI.HEADER_HEIGHT);
		reset.setBounds(w - 164, 8, 110, 29);
		int step = (w - 38) / tabs.length;
		for (int i = 0; i < tabs.length; i++) tabs[i].setBounds(22 + step * i, 57, step - 6, 31);
		int cols = w < 720 ? 3 : 6;
		step = (w - 38) / cols;
		for (int i = 0; i < buttons.length; i++) {
			int y = h - 44 - (buttons.length / cols - 1 - i / cols) * 38;
			buttons[i].setBounds(22 + step * (i % cols), y, step - 6, 31);
		}
	}

	@Override public boolean onScreen() { return true; }
	@Override public void paint(Graphics2D g) { layout(); super.paint(g); }
	@Override public void onFocus() {}

	private Point local(Vector2D mouse) {
		return new Point(Math.round(mouse.x - bounds.position.x) - card.x,
				Math.round(mouse.y - bounds.position.y) - card.y);
	}

	@Override public synchronized void draw(Graphics2D target) {
		Graphics2D g = (Graphics2D) target.create();
		try {
			NeuUI.hints(g);
			NeuUI.scrim(g, this, motion.frame());
			g.translate(card.x, card.y);
			int w = card.width, footer = buttons[0].y - 12;
			NeuUI.shell(g, w, card.height);
			NeuUI.header(g, w, NeuUI.HEADER_HEIGHT, "Model Modules", NeuUI.fit(g.getFontMetrics(NeuUI.smallFont()), graph.getTabTitle(), Math.max(0, w - 330)), null, null);
			Point mouse = local(getCamera().getWorldMouse());
			NeuUI.closeButton(g, close, motion.hover("close", close.contains(mouse)));
			NeuUI.button(g, reset, "Reset trust", ButtonStyle.SECONDARY, motion.hover("reset", reset.contains(mouse)));
			for (int i = 0; i < tabs.length; i++)
				NeuUI.button(g, tabs[i], TABS[i], i == selected ? ButtonStyle.SECONDARY : ButtonStyle.GHOST,
						motion.hover(TABS[i], tabs[i].contains(mouse)));
			int logHeight = Math.clamp(card.height / 5, 66, 122);
			int logY = footer - logHeight - 8;
			fields[selected].draw(g, 98, w - 44, logY - 104, isFocused() && !logFocused);
			log.draw(g, logY, w - 44, logHeight, isFocused() && logFocused);
			NeuUI.divider(g, 0, footer, w);
			for (int i = 0; i < buttons.length; i++) {
				boolean stop = running && i == 4;
				ButtonStyle style = stop ? ButtonStyle.DANGER : i == 5 ? ButtonStyle.PRIMARY : ButtonStyle.SECONDARY;
				NeuUI.button(g, buttons[i], stop ? "Stop" : ACTIONS[i], null, style,
						motion.hover(ACTIONS[i], buttons[i].contains(mouse)), !running || stop);
			}
		} finally { g.dispose(); }
	}

	private Field active() { return logFocused ? log : fields[selected]; }

	@Override public synchronized void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!isHovered() || button != ButtonType.LEFT || isDestroyed()) return;
		Point point = local(mouse);
		if (close.contains(point)) { destroy(); return; }
		if (reset.contains(point)) {
			var scope = graph.modelScope();
			NeuModal.choose(graphicsPanel, "Reset model trust",
					"Forget all session, agent and saved model approvals for "
							+ (scope.project() == null ? "this graph" : scope.project()) + "?", choice -> {
				if (choice != 0) return;
				try { ModelReview.reset(scope); message("Model approvals cleared."); }
				catch (Exception failure) { message(failure.toString()); }
			}, "Reset trust", "Cancel");
			return;
		}
		for (int i = 0; i < tabs.length; i++) {
			if (tabs[i].contains(point)) {
				selected = i;
				logFocused = false;
				return;
			}
		}
		for (int i = 0; i < buttons.length; i++) {
			if (buttons[i].contains(point)) {
				try { action(ACTIONS[i]); }
				catch (Exception failure) { message(failure.toString()); }
				return;
			}
		}
		logFocused = log.box.contains(point);
		Field field = active();
		if (field.fm != null && field.box.contains(point)) {
			field.click(point);
			dragging = true;
		}
	}

	@Override public synchronized void think(Float delta) {
		if (!dragging || !isFocused()) return;
		Field field = active();
		if (field.fm == null) return;
		int anchor = field.anchor;
		field.click(local(getCamera().getWorldMouse()));
		field.anchor = anchor;
	}

	@Override public void onMouseUp(Vector2D mouse, ButtonType button) { dragging = false; }

	@Override public synchronized void onScroll(Vector2D mouse, int amount) {
		if (!isFocused()) return;
		Field field = log.box.contains(local(mouse)) ? log : fields[selected];
		field.first = Math.clamp(field.first - amount * 3, 0, field.maxFirst);
	}

	private synchronized boolean key(KeyEvent event) {
		if (!isFocused() || isDestroyed()) return false;
		Field field = active();
		boolean editable = !running && !logFocused && selected < 4;
		boolean shortcut = event.isControlDown() || event.isMetaDown();
		if (event.getID() == KeyEvent.KEY_PRESSED) {
			int code = event.getKeyCode();
			switch (code) {
			case KeyEvent.VK_ESCAPE -> destroy();
			case KeyEvent.VK_ENTER -> { if (editable) field.replace("\n"); }
			case KeyEvent.VK_TAB -> {
				if (editable && !shortcut) field.replace("    ");
				else {
					selected = Math.floorMod(selected + (event.isShiftDown() ? -1 : 1), fields.length);
					logFocused = false;
				}
			}
			case KeyEvent.VK_PAGE_DOWN, KeyEvent.VK_PAGE_UP -> {
				int amount = Math.max(1, field.box.height / 19 - 1);
				field.first = Math.clamp(field.first + (code == KeyEvent.VK_PAGE_UP ? -amount : amount), 0, field.maxFirst);
			}
			default -> {
				boolean changes = code == KeyEvent.VK_DELETE || code == KeyEvent.VK_BACK_SPACE
						|| shortcut && (code == KeyEvent.VK_V || code == KeyEvent.VK_X);
				if (editable || !changes) field.key(event);
			}
			}
		} else if (editable && event.getID() == KeyEvent.KEY_TYPED && !shortcut
				&& !Character.isISOControl(event.getKeyChar()) && event.getKeyChar() != KeyEvent.CHAR_UNDEFINED) {
			field.replace(String.valueOf(event.getKeyChar()));
		}
		return true;
	}

	private synchronized void read(java.io.File file) {
		if (isDestroyed()) return;
		try { load(ModelPackage.read(file.toPath()).json()); }
		catch (Exception failure) { message(failure.toString()); }
	}

	private void action(String action) throws Exception {
		dragging = false;
		if (running) {
			if (action.equals("Test")) stopped.set(true);
			return;
		}
		switch (action) {
		case "Example" -> { load(ModelModules.example()); return; }
		case "Open file" -> {
			NeuFileChooser.open(graphicsPanel, "Open model module", root.toFile(), this::read, "neu", "json");
			return;
		}
		case "Open folder" -> {
			NeuFileChooser.folder(graphicsPanel, "Import model package", root.toFile(), false, this::read);
			return;
		}
		}
		ModelPackage pack = new ModelPackage(new JSONObject(fields[0].text).put("adapter", fields[1].text));
		if (action.equals("Generate")) {
			if (graph != Neu.mainNodeGraph || !root.equals(Submodules.folder(graph).toPath()))
				throw new IllegalStateException("Graph changed. Return to the original tab or reopen this editor.");
			Submodules.ensureFolder(graph);
			message("Saved under " + root + "\n" + ModelModules.publish(pack, root));
		} else if (action.equals("Validate")) {
			pack.graph("infer");
			message("Valid definition • " + pack.digest + "\nCandidate devices " + pack.devices("auto")
					+ "\nTest to check dependencies, hardware and inference.");
		} else {
			JSONObject sample = new JSONObject(fields[2].text), assertions = new JSONObject(fields[3].text);
			var scope = graph.modelScope();
			stopped.set(false);
			running = true;
			message("Checking " + pack.digest);
			Thread.ofPlatform().daemon().name("model-editor").start(() -> {
				try {
					var outputs = ModelModules.test(pack, sample, assertions, stopped::get, this::message, scope);
					message("Passed " + pack.digest + "\n" + outputs);
				} catch (Exception e) {
					message(stopped.get() ? "Test stopped" : e.toString());
				} finally {
					EventQueue.invokeLater(this::finished);
				}
			});
		}
	}

	private synchronized void finished() { running = false; }
}
