package clovis;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Properties;

import javax.imageio.ImageIO;

import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.main.AppDirs;
import com.jinteractive.main.Camera;
import com.loom.graph.nodes.AdditionNode;
import com.loom.graph.nodes.AlertNode;
import com.loom.graph.nodes.NumberNode;
import com.neoloom.gui.AgentToggleDisplay;
import com.neoloom.gui.SettingsDisplay;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuFiles;
import com.neoloom.main.NeuGraph;

import clovis.AgentCliCheck.Status;
import clovis.AgentCliCheck.Tool;
import clovis.GuidedTutorialDisplay.Target;

/** Run the real overlay and Settings pages without starting a provider. */
public final class WorkspaceTourTest {
	private static final class Panel extends Neu {
		int runs;

		@Override public void init() {}
		@Override public void draw(Graphics2D g) {}
		@Override public void drawGui(Graphics2D g) {}
		@Override public void drawAfter(Graphics2D g) {}
		@Override public void run() { runs++; }

		@Override public void createNewFile() {
			mainNodeGraph = new NeuGraph();
			mainNodeGraph.setPanel(this);
			mainNodeGraph.setCamera(getCamera());
			mainNodeGraph.update(this, 0f);
		}

		@Override public Target getRunControlTarget() {
			return new Target(getCamera(1), new Box(-420, -getHeight() / 2f, 32, 32), "Run");
		}

		void press(int key) {
			press(key, 0);
		}

		void press(int key, int modifiers) {
			processKeyEvent(new KeyEvent(this, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), modifiers,
					key, KeyEvent.CHAR_UNDEFINED));
		}

		void render(String name) throws Exception {
			var image = new BufferedImage(getWidth(), getHeight(), BufferedImage.TYPE_INT_RGB);
			var chat = getAiChatDisplay();
			chat.resize(510, getHeight() - 44);
			chat.placePanel(getWidth() / 2f, 44 - getHeight() / 2f, 1f);
			for (var display : getDisplays()) {
				if (display instanceof AgentToggleDisplay tab) tab.place(getWidth() / 2f);
			}
			for (int i = 0; i < 2; i++) {
				Graphics2D g = image.createGraphics();
				g.setColor(Color.DARK_GRAY);
				g.fillRect(0, 0, getWidth(), getHeight());
				if (Display.getFocused() instanceof GuidedTutorialDisplay guide) guide.think(1f);
				renderScene(g);
				g.dispose();
			}
			String output = System.getProperty("clovis.frames");
			if (output != null) ImageIO.write(image, "png", Path.of(output, name + ".png").toFile());
		}
	}

	@Test
	void regression() throws Exception {
		System.setProperty("java.awt.headless", "true");
		System.setProperty("jinteractive.renderer", "java2d");
		Path root = Files.createTempDirectory("neu-tour");
		System.setProperty("app.dir", root.toString());
		AppDirs.init("WorkspaceTourTest");
		jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
		checkTools(root);
		Panel panel = new Panel();
		panel.magicHands = new ArrayList<>();
		while (panel.cameras.size() < 5) panel.cameras.add(new Camera(panel));
		panel.setSize(1200, 750);
		panel.createNewFile();
		NeuGraph original = Neu.mainNodeGraph;
		new NumberNode(original.graph);
		Path settings = NeuFiles.settings().toPath();
		Files.writeString(settings, "{\"unrelated\":17,\"ai_agent_mode\":\"legacy\"}");
		panel.setupAiDisplay();
		check(!panel.getAiChatDisplay().getProviderModels().containsKey("unsloth"), "Retired provider is unavailable");
		var manager = new TutorialManager(panel);
		manager.promptIfNeeded();
		check(manager.isActive(), "First launch should open Clovis");
		panel.press(KeyEvent.VK_RIGHT);
		panel.press(KeyEvent.VK_LEFT);
		check(active().getStepIndex() == 0, "Keyboard navigation");
		panel.press(KeyEvent.VK_ESCAPE);
		manager.promptIfNeeded();
		check(!manager.isActive(), "Dismissal should persist");
		check(!TutorialManager.shouldStartTour(new JSONObject().put("tutorial_hello_world_completed", true)),
				"Legacy progress must be honored");
		check(!TutorialManager.shouldStartTour(new JSONObject().put("onboarding_prompted_v1", true)),
				"Existing prompt must be honored");

		var tour = new WorkspaceTour(panel);
		try {
			var steps = tour.tour();
			check(steps.get(5).message().contains("thinking level") && !steps.get(5).message().contains("Legacy"),
					"Agent settings teach current controls");
			String environment = steps.get(10).message();
			check(environment.contains("API key") && environment.contains("Environment Variable node")
					&& environment.contains("variableName") && environment.contains("exists")
					&& !environment.contains("CLI_PATH"), "Step 11 teaches general settings and node lookup");
		} finally {
			tour.close();
		}
		manager.startTour();
		var guide = active();
		for (int i = 0; i < guide.getStepCount(); i++) {
			panel.render("tour-" + i);
			for (Display display : panel.getDisplays()) {
				if (display instanceof SettingsDisplay preview && preview.isEffectivelyVisible()) {
					Rectangle area = preview.tutorialControlBounds();
					check(!area.isEmpty() && !preview.isEnabled() && !preview.saveChanges(), "Read-only target " + i);
					panel.press(KeyEvent.VK_S, KeyEvent.CTRL_DOWN_MASK);
					panel.press(KeyEvent.VK_S, KeyEvent.META_DOWN_MASK);
					check(!preview.isDestroyed(), "Save must not close preview");
				}
			}
			panel.press(KeyEvent.VK_ENTER);
		}
		check(Display.getFocused() instanceof TutorialsDisplay, "Tour should lead to the catalog");
		panel.render("catalog");
		check(!panel.getAiChatDisplay().isPanelOpen(), "Restore hidden agent");
		for (String id : new String[] {WorkspaceTour.CLI_ID, WorkspaceTour.PROFILES_ID}) {
			manager.startTutorial(id);
			int count = manager.tutorials().stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow().stepCount();
			check(active().getStepCount() == count, "Catalog count for " + id);
			for (int i = 0; i < count; i++) {
				panel.render(id + i);
				active().next();
			}
			check(manager.isCompleted(id), "Saved completion for " + id);
		}
		check(Neu.mainNodeGraph == original && original.graph.getNodeList().size() == 1 && panel.runs == 0,
				"Guides must preserve the active graph");
		check(new JSONObject(Files.readString(settings)).getInt("unrelated") == 17, "Preserve settings");
		panel.getAiChatDisplay().togglePanel();
		manager.startTour();
		for (int i = 0; i < 7; i++) active().next();
		panel.press(KeyEvent.VK_ESCAPE);
		check(panel.getAiChatDisplay().isPanelOpen(), "Restore visible agent on cancellation");
		check(panel.getDisplays().stream().noneMatch(d -> d instanceof SettingsDisplay && !d.isDestroyed()),
				"Close walkthrough previews");

		// Complete these before the hand has time to animate a single frame.
		for (var info : manager.tutorials()) {
			if (info.subcategory() != TutorialManager.Subcategory.GETTING_STARTED
					&& info.subcategory() != TutorialManager.Subcategory.TEXT_PROCESSING) continue;
			manager.startTutorial(info.id());
			for (int i = 0; i < info.stepCount(); i++) active().next();
			check(!manager.isActive() && manager.isCompleted(info.id()), "Finish " + info.id());
			for (var node : Neu.mainNodeGraph.graph.getNodeList()) {
				if (node instanceof AdditionNode) {
					check(node.getAttribute("a").getConnected() != null && node.getAttribute("b").getConnected() != null,
							"Both numbers must reach the sum");
				}
				if (node instanceof AlertNode && !info.id().equals("hello-world")) {
					check(node.getAttribute("message").getConnected() != null, "Alert connection for " + info.id());
				}
			}
		}
		for (GraphLesson lesson : GraphLessons.all()) {
			manager.startTutorial(lesson.id());
			check(Neu.mainNodeGraph != original, "Existing graph must be protected");
			for (int i = 1; i < lesson.info().stepCount(); i++) active().next();
			Neu.mainNodeGraph.setNodeQuickInputs();
			check(Neu.mainNodeGraph.graph.validate(), "Valid editor graph for " + lesson.id());
			check(Neu.mainNodeGraph.nodes.size() == lesson.example().getNodeList().size(), "Cards for " + lesson.id());
			var cards = Neu.mainNodeGraph.nodes;
			for (int i = 0; i < cards.size(); i++) {
				cards.get(i).think(0f);
				for (int j = 0; j < i; j++) {
					check(!cards.get(i).bounds.intersects(cards.get(j).bounds), "Overlapping cards in " + lesson.id());
				}
			}
			int before = panel.runs;
			active().next();
			check(panel.runs == before + (lesson.runOnFinish() ? 1 : 0), "Finish behavior for " + lesson.id());
			check(manager.isCompleted(lesson.id()), "Completion " + lesson.id());
		}
		check(manager.completedCount() == manager.tutorials().size(), "Completion across the catalog");
		System.out.println("Workspace tour passed");
	}

	private static void checkTools(Path root) throws Exception {
		var java = Path.of(System.getProperty("java.home"), "bin", AgentCliCheck.WINDOWS ? "java.exe" : "java");
		Properties env = new Properties();
		for (Tool tool : Tool.values()) {
			env.setProperty(tool.override, java.toString());
			for (boolean windows : new boolean[] {true, false}) {
				var missing = AgentCliCheck.instructions(tool, Status.MISSING, windows);
				check(missing.command().contains(windows ? ".ps1" : ".sh") && missing.message().contains(tool.override),
						"Platform-specific install and override");
				check(AgentCliCheck.instructions(tool, Status.FOUND, windows).command() == null, "No install on success");
				check(WorkspaceTour.profileCommand(windows).contains("CLAUDE_CONFIG_DIR"), "Profile command");
			}
		}
		try (var out = Files.newOutputStream(root.resolve("env"))) { env.store(out, null); }
		check(AgentCliCheck.probe(java.toFile(), 5) == Status.FOUND, "Working --version");
		check(AgentCliCheck.probe(root.toFile(), 1) == Status.FAILED, "Broken executable");
	}

	private static GuidedTutorialDisplay active() {
		return (GuidedTutorialDisplay) Display.getFocused();
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
