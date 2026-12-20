package clovis;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import org.json.JSONObject;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.nodes.Node.Control;
import com.jinteractive.gui.nodes.Node.Field;
import com.jinteractive.math.Vector2D;
import com.loom.LoomSettings;
import com.loom.graph.Node;
import com.loom.graph.nodes.AdditionNode;
import com.loom.graph.nodes.AlertNode;
import com.loom.graph.nodes.NumberNode;
import com.loom.graph.nodes.StringAppendNode;
import com.loom.graph.nodes.StringExtractPhraseNode;
import com.loom.graph.nodes.StringReplaceNode;
import com.neoloom.main.MagicHand;
import com.neoloom.main.Neu;
import com.neoloom.main.NeuFiles;
import com.neoloom.main.NeuGraph;
import com.neoloom.main.NeuNode;

/** Owns tutorial discovery, first-run prompting, and the active tutorial. */
public final class TutorialManager {
	private static final String PROMPTED_KEY = "onboarding_prompted_v1";
	private static final String HELLO_WORLD_COMPLETED_KEY = "tutorial_hello_world_completed";
	private static final String PROGRESS_KEY = "tutorial_progress";
	private static final String HELLO_WORLD_ID = "hello-world";
	private static final String CONNECTING_NODES_ID = "connecting-nodes";
	private static final String STRING_APPEND_ID = "string-append";
	private static final String STRING_REPLACE_ID = "string-replace";
	private static final String STRING_EXTRACT_PHRASE_ID = "string-extract-phrase";

	public enum Complexity {
		BEGINNER("Beginner", "Core concepts and first graphs"),
		INTERMEDIATE("Intermediate", "Connections, data flow, and reusable graphs"),
		ADVANCED("Advanced", "Automation, integrations, and production workflows");

		private final String label;
		private final String description;

		Complexity(String label, String description) {
			this.label = label;
			this.description = description;
		}

		public String label() {
			return label;
		}

		public String description() {
			return description;
		}
	}

	public enum Subcategory {
		GETTING_STARTED("Getting Started", "Learn Neu’s essential building blocks"),
		TEXT_PROCESSING("Text Processing", "Create and transform text values"),
		MATH("Math", "Calculate and combine numeric values"),
		LOGIC("Logic", "Make decisions with boolean values"),
		AGENTS("AI Agent", "Set up providers and switch accounts"),
		SUBMODULES("Submodules", "Turn a graph into a reusable node"),
		WEB_SERVERS("Web Servers", "Handle requests and return HTTP responses"),
		SHADERS("Shaders", "Create image effects with GLSL"),
		COMFYUI("ComfyUI", "Connect a server and run image workflows");

		private final String label;
		private final String description;

		Subcategory(String label, String description) {
			this.label = label;
			this.description = description;
		}

		public String label() {
			return label;
		}

		public String description() {
			return description;
		}
	}

	public record TutorialInfo(String id, String title, String description, Complexity complexity,
			Subcategory subcategory, String duration, int stepCount) {
	}

	private static final List<GraphLesson> GRAPH_LESSONS = GraphLessons.all();
	private static final List<TutorialInfo> TUTORIALS = catalog();

	private static List<TutorialInfo> catalog() {
		List<TutorialInfo> lessons = new ArrayList<>(List.of(
			new TutorialInfo(
					HELLO_WORLD_ID,
					"Hello World with an Alert",
					"Create an Alert node, set its message, and run your first Neu graph.",
					Complexity.BEGINNER,
					Subcategory.GETTING_STARTED,
					"2 min",
					4),
			new TutorialInfo(
					CONNECTING_NODES_ID,
					"Connect Nodes: Add Two Numbers",
					"Connect 7 and 5 to an Addition node, then alert the calculated result.",
					Complexity.BEGINNER,
					Subcategory.GETTING_STARTED,
					"4 min",
					7),
			new TutorialInfo(
					STRING_APPEND_ID,
					"Append Two Strings",
					"Join two pieces of text with a String Append node.",
					Complexity.BEGINNER,
					Subcategory.TEXT_PROCESSING,
					"3 min",
					6),
			new TutorialInfo(
					STRING_REPLACE_ID,
					"Replace Text",
					"Replace a {item to replace} placeholder with new text.",
					Complexity.BEGINNER,
					Subcategory.TEXT_PROCESSING,
					"4 min",
					7),
			new TutorialInfo(
					STRING_EXTRACT_PHRASE_ID,
					"Extract a Phrase",
					"Pull the text between a start phrase and an end phrase.",
					Complexity.BEGINNER,
					Subcategory.TEXT_PROCESSING,
					"4 min",
					8),
			new TutorialInfo(WorkspaceTour.CLI_ID, "Set up Claude Code and Codex CLI",
					"Check both tools, get installation commands and connect a model to the agent.",
					Complexity.BEGINNER, Subcategory.AGENTS, "4 min", 5),
			new TutorialInfo(WorkspaceTour.PROFILES_ID, "Create Claude Code profiles",
					"Use CLAUDE_CONFIG_DIR to set up a second login and choose it for a chat.",
					Complexity.INTERMEDIATE, Subcategory.AGENTS, "5 min", 6)));
		for (GraphLesson lesson : GRAPH_LESSONS) lessons.add(lesson.info());
		lessons.sort(Comparator.comparing(TutorialInfo::complexity).thenComparing(TutorialInfo::subcategory));
		return List.copyOf(lessons);
	}

	private final Neu neu;
	private GuidedTutorialDisplay activeTutorial;
	private TutorialsDisplay tutorialsDisplay;

	public TutorialManager(Neu neu) {
		this.neu = neu;
	}

	/** Respect existing installations and people who dismissed the old invitation. */
	public void promptIfNeeded() {
		JSONObject settings = readSettings();
		if (!shouldStartTour(settings)) return;
		startTour();
		updateSettings(json -> json.put(PROMPTED_KEY, true));
	}

	static boolean shouldStartTour(JSONObject settings) {
		return !settings.optBoolean(PROMPTED_KEY, false) && !isCompleted(settings, HELLO_WORLD_ID);
	}

	public void startTour() {
		startGuide("Take the Clovis Tour", WorkspaceTour::tour, "See tutorials", this::showCatalog);
	}

	private void startGuide(String title, Function<WorkspaceTour, List<GuidedTutorialDisplay.Step>> steps,
			String finishLabel, Runnable onFinish) {
		closeTutorials();
		WorkspaceTour tour = new WorkspaceTour(neu);
		Runnable close = () -> {
			tour.close();
			activeTutorial = null;
		};
		activeTutorial = new GuidedTutorialDisplay(neu, title, steps.apply(tour), finishLabel, () -> {
			close.run();
			onFinish.run();
		}, close);
	}

	public List<TutorialInfo> tutorials() {
		return TUTORIALS;
	}

	public void showCatalog() {
		if (isActive()) activeTutorial.cancel();
		if (tutorialsDisplay == null || tutorialsDisplay.isDestroyed()) {
			tutorialsDisplay = new TutorialsDisplay(neu, this);
		}
		tutorialsDisplay.show();
	}

	public void startTutorial(String tutorialId) {
		for (GraphLesson lesson : GRAPH_LESSONS) {
			if (lesson.id().equals(tutorialId)) {
				startGraphLesson(lesson);
				return;
			}
		}
		if (WorkspaceTour.CLI_ID.equals(tutorialId)) {
			startGuide("Agent setup", WorkspaceTour::cliSetup, "Finish", () -> markCompleted(tutorialId));
			return;
		}
		if (WorkspaceTour.PROFILES_ID.equals(tutorialId)) {
			startGuide("Claude Code profiles", WorkspaceTour::profiles, "Finish", () -> markCompleted(tutorialId));
			return;
		}
		if (HELLO_WORLD_ID.equals(tutorialId)) {
			startHelloWorld();
			return;
		}
		if (CONNECTING_NODES_ID.equals(tutorialId)) {
			startConnectingNodes();
			return;
		}
		if (STRING_APPEND_ID.equals(tutorialId)) {
			startStringProcessing(StringRecipe.APPEND);
			return;
		}
		if (STRING_REPLACE_ID.equals(tutorialId)) {
			startStringProcessing(StringRecipe.REPLACE);
			return;
		}
		if (STRING_EXTRACT_PHRASE_ID.equals(tutorialId)) {
			startStringProcessing(StringRecipe.EXTRACT_PHRASE);
			return;
		}
		throw new IllegalArgumentException("Unknown tutorial: " + tutorialId);
	}

	private void startGraphLesson(GraphLesson lesson) {
		prepareTutorialStart();
		NeuGraph workspace = Neu.mainNodeGraph;
		var agent = neu.getAiChatDisplay();
		boolean wasOpen = agent.isPanelOpen();
		if (wasOpen) agent.togglePanel();
		Runnable close = () -> {
			activeTutorial = null;
			if (agent.isPanelOpen() != wasOpen) agent.togglePanel();
		};
		activeTutorial = new GuidedTutorialDisplay(neu, lesson.title(), lesson.steps(neu, workspace),
				lesson.runOnFinish() ? "Run graph" : "Finish", () -> {
					close.run();
					markCompleted(lesson.id());
					if (lesson.runOnFinish() && workspace == Neu.mainNodeGraph) neu.run();
				}, close);
	}

	public void startHelloWorld() {
		prepareTutorialStart();

		HelloWorldSession session = new HelloWorldSession(neu);
		List<GuidedTutorialDisplay.Step> steps = session.steps();
		activeTutorial = new GuidedTutorialDisplay(neu, "Quick start quest: Hello, Neu", steps, () -> {
			session.close();
			activeTutorial = null;
			markCompleted(HELLO_WORLD_ID);
			neu.run();
		}, () -> {
			session.close();
			activeTutorial = null;
		});
	}

	public void startConnectingNodes() {
		prepareTutorialStart();

		ConnectingNodesSession session = new ConnectingNodesSession(neu);
		List<GuidedTutorialDisplay.Step> steps = session.steps();
		activeTutorial = new GuidedTutorialDisplay(neu, "Connection quest: 7 + 5", steps, () -> {
			session.finish();
			activeTutorial = null;
			markCompleted(CONNECTING_NODES_ID);
			neu.run();
		}, () -> {
			session.close();
			activeTutorial = null;
		});
	}

	private void startStringProcessing(StringRecipe recipe) {
		prepareTutorialStart();

		StringProcessingSession session = new StringProcessingSession(neu, recipe);
		activeTutorial = new GuidedTutorialDisplay(neu, recipe.questTitle, session.steps(), () -> {
			session.finish();
			activeTutorial = null;
			markCompleted(recipe.tutorialId);
			neu.run();
		}, () -> {
			session.close();
			activeTutorial = null;
		});
	}

	// Run graph can be pressed before the hand finishes drawing the wires.
	private static void finishWire(NeuNode source, NeuNode destination, String input) {
		var from = source.getOutput("output").port;
		var to = destination.getInput(input).port;
		if (to.getConnected() != from) to.setConnected(from);
	}

	private void prepareTutorialStart() {
		closeTutorials();
		prepareTutorialWorkspace();
	}

	private void closeTutorials() {
		if (activeTutorial != null && !activeTutorial.isDestroyed()) {
			activeTutorial.cancel();
		}
		if (tutorialsDisplay != null && !tutorialsDisplay.isDestroyed()) {
			tutorialsDisplay.destroy();
		}
	}

	public boolean isActive() {
		return activeTutorial != null && !activeTutorial.isDestroyed();
	}

	public boolean isCompleted(String tutorialId) {
		return isCompleted(readSettings(), tutorialId);
	}

	public int completedCount() {
		return completedIds().size();
	}

	Set<String> completedIds() {
		Set<String> completed = new HashSet<>();
		JSONObject settings = readSettings();
		for (TutorialInfo tutorial : TUTORIALS) {
			if (isCompleted(settings, tutorial.id())) {
				completed.add(tutorial.id());
			}
		}
		return completed;
	}

	private void prepareTutorialWorkspace() {
		NeuGraph graph = Neu.mainNodeGraph;
		boolean hasUserWork = graph == null || graph.file != null || graph.graph == null || graph.isUnsaved()
				|| !graph.graph.getNodeList().isEmpty();
		if (hasUserWork) {
			neu.createNewFile();
		}
		// Initialize the new tab before the lesson can add cards, even on rapid key presses.
		Neu.mainNodeGraph.update(neu, 0f);
		neu.resetCamera();
	}

	private void markCompleted(String tutorialId) {
		updateSettings(settings -> {
			settings.put(PROMPTED_KEY, true);
			JSONObject progress = settings.optJSONObject(PROGRESS_KEY, new JSONObject());
			progress.put(tutorialId, new JSONObject()
					.put("completed", true)
					.put("completed_at", Instant.now().toString()));
			settings.put(PROGRESS_KEY, progress);
			if (HELLO_WORLD_ID.equals(tutorialId)) {
				settings.put(HELLO_WORLD_COMPLETED_KEY, true);
			}
		});
	}

	private static boolean isCompleted(JSONObject settings, String tutorialId) {
		if (HELLO_WORLD_ID.equals(tutorialId) && settings.optBoolean(HELLO_WORLD_COMPLETED_KEY, false)) {
			return true;
		}
		JSONObject progress = settings.optJSONObject(PROGRESS_KEY);
		if (progress == null) {
			return false;
		}
		Object value = progress.opt(tutorialId);
		if (value instanceof Boolean) {
			return Boolean.TRUE.equals(value);
		}
		return value instanceof JSONObject && ((JSONObject) value).optBoolean("completed", false);
	}

	private static JSONObject readSettings() {
		File file = NeuFiles.settings();
		if (!file.exists()) {
			return new JSONObject();
		}
		try {
			return new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8));
		} catch (Exception ignored) {
			return new JSONObject();
		}
	}

	private static void updateSettings(Consumer<JSONObject> change) {
		try {
			LoomSettings.edit(change);
		} catch (RuntimeException exception) {
			exception.printStackTrace();
		}
	}

	/** State and idempotent actions for the first tutorial program. */
	private static final class HelloWorldSession {
		private static final float OVERVIEW_ZOOM = .65f;
		private static final float NODE_ZOOM = .85f;
		private static final float INPUT_ZOOM = 1f;

		private final Neu neu;
		private final MagicHand hand;
		private AlertNode alertModel;
		private NeuNode alertNode;

		HelloWorldSession(Neu neu) {
			this.neu = neu;
			hand = new MagicHand(Neu.mainNodeGraph, neu.getCamera());
		}

		List<GuidedTutorialDisplay.Step> steps() {
			List<GuidedTutorialDisplay.Step> steps = new ArrayList<>();
			steps.add(new GuidedTutorialDisplay.Step(
					"Your first Neu graph",
					"We’ll make the smallest useful program: an Alert node that says “Hello World.” I’ll build alongside you and point out each part.",
					null,
					OVERVIEW_ZOOM,
					this::hideHand));
			steps.add(new GuidedTutorialDisplay.Step(
					"Meet the Alert node",
					"Nodes are the building blocks of Neu programs. Alert takes one value and presents it to the person running the graph.",
					this::alertTarget,
					NODE_ZOOM,
					this::showAlertNode));
			steps.add(new GuidedTutorialDisplay.Step(
					"Give it something to say",
					"Inputs live inside a node. I’ve set the message input to “Hello World”; you can click this field and replace it with anything you like later.",
					this::messageTarget,
					INPUT_ZOOM,
					this::setHelloWorldMessage));
			steps.add(new GuidedTutorialDisplay.Step(
					"Run the graph",
					"The play button on this graph’s tab runs it. Choose Run graph and Neu will run this one, opening your first alert.",
					neu::getRunControlTarget,
					OVERVIEW_ZOOM,
					this::hideHand));
			return steps;
		}

		private void showAlertNode() {
			ensureAlertNode();
			showHand();
			hand.gotoDisplay(alertNode);
		}

		private void setHelloWorldMessage() {
			ensureAlertNode();
			showHand();
			Field message = alertNode.getInput("message");
			if (message != null && message.control != null) {
				message.control.setValue("Hello World");
				alertNode.getNode().properties.put("quick_message", "Hello World");
				alertNode.setInputs();
				hand.gotoBox(message.control.bounds);
			}
		}

		private GuidedTutorialDisplay.Target messageTarget() {
			NeuNode currentAlert = findAlertDisplay();
			if (currentAlert == null) {
				return null;
			}
			alertNode = currentAlert;
			Field message = currentAlert.getInput("message");
			Control control = message == null ? null : message.control;
			if (control != null) {
				hand.gotoBox(control.bounds);
			}
			return control == null ? GuidedTutorialDisplay.Target.display(currentAlert, "Message input")
					: new GuidedTutorialDisplay.Target(currentAlert.getCamera(), control.bounds, "Message input");
		}

		private GuidedTutorialDisplay.Target alertTarget() {
			NeuNode currentAlert = findAlertDisplay();
			if (currentAlert != null) {
				alertNode = currentAlert;
				hand.gotoDisplay(currentAlert);
			}
			return GuidedTutorialDisplay.Target.display(currentAlert, "Alert node");
		}

		private void ensureAlertNode() {
			NeuNode currentAlert = findAlertDisplay();
			if (currentAlert != null) {
				alertNode = currentAlert;
				return;
			}
			NeuGraph graph = Neu.mainNodeGraph;
			if (alertModel == null) {
				graph.createHistoricRecord(true);
				alertModel = new AlertNode(graph.graph);
				alertModel.properties.put("x", -160);
				alertModel.properties.put("y", -105);
			}
			Vector2D position = new Vector2D((float) alertModel.getX(), (float) alertModel.getY());
			alertNode = new NeuNode(neu, graph, position, alertModel);
		}

		private NeuNode findAlertDisplay() {
			if (alertModel == null) {
				return null;
			}
			if (alertNode != null && !alertNode.isDestroyed() && alertNode.getNode() == alertModel) {
				return alertNode;
			}
			for (com.jinteractive.gui.nodes.Node display : new ArrayList<>(Neu.mainNodeGraph.nodes)) {
				if (display instanceof NeuNode candidate && !candidate.isDestroyed()
						&& candidate.getNode() == alertModel) {
					return candidate;
				}
			}
			return null;
		}

		void close() {
			hideHand();
			hand.destroy();
		}

		private void showHand() {
			synchronized (neu.magicHands) {
				if (!neu.magicHands.contains(hand)) {
					neu.magicHands.add(hand);
				}
			}
		}

		private void hideHand() {
			synchronized (neu.magicHands) {
				neu.magicHands.remove(hand);
			}
		}
	}

	private record InputLesson(String label, Object value, String title, String message, String focusLabel) {
	}

	private enum StringRecipe {
		APPEND(
				STRING_APPEND_ID,
				"Text quest: Append Strings",
				"String Append",
				"Join text in order",
				"String Append combines string1 followed by string2. We’ll build “Hello, Neu!” from two separate pieces.",
				"Hello, Neu!",
				List.of(
						new InputLesson("string1", "Hello, ", "Set the first string",
								"string1 is the beginning of the result. Its trailing space is preserved when the text is joined.",
								"string1: Hello, "),
						new InputLesson("string2", "Neu!", "Set the second string",
								"string2 is appended directly after string1, producing “Hello, Neu!” in the output.",
								"string2: Neu!"))),
		REPLACE(
				STRING_REPLACE_ID,
				"Text quest: Replace Text",
				"String Replace",
				"Swap a text placeholder",
				"String Replace finds every exact target in the input and swaps it for the replacement. We’ll use a clearly marked placeholder.",
				"Hello, Neu!",
				List.of(
						new InputLesson("input", "Hello, {item to replace}!", "Write the template",
								"The input contains the placeholder in the requested {item to replace} format.",
								"input template"),
						new InputLesson("target", "{item to replace}", "Choose the exact target",
								"The target includes both braces: {item to replace}. String Replace looks for this exact sequence.",
								"target: {item to replace}"),
						new InputLesson("replacement", "Neu", "Supply the replacement",
								"replacement supplies the new text. Neu will take the placeholder’s position, producing “Hello, Neu!”",
								"replacement: Neu"))),
		EXTRACT_PHRASE(
				STRING_EXTRACT_PHRASE_ID,
				"Text quest: Extract a Phrase",
				"String Extract Phrase",
				"Keep just the phrase you need",
				"String Extract Phrase returns the text found between a start phrase and an end phrase. We’ll extract an item name from a status line.",
				"blue mug",
				List.of(
						new InputLesson("input", "Order: [blue mug] Status: shipped", "Add the source text",
								"The input contains all of the text. The phrase we want—blue mug—is surrounded by square brackets.",
								"input text"),
						new InputLesson("startPhrase", "[", "Mark where extraction starts",
								"startPhrase tells the node what comes immediately before the text to extract. Here it is an opening bracket.",
								"startPhrase: ["),
						new InputLesson("endPhrase", "]", "Mark where extraction ends",
								"endPhrase tells the node where to stop. Here it is the matching closing bracket.",
								"endPhrase: ]"),
						new InputLesson("includeDelimiters", Boolean.FALSE, "Exclude the boundary phrases",
								"Leave includeDelimiters off to return only “blue mug,” without the surrounding brackets.",
								"includeDelimiters: off")));

		private final String tutorialId;
		private final String questTitle;
		private final String nodeLabel;
		private final String introTitle;
		private final String introMessage;
		private final String result;
		private final List<InputLesson> inputs;

		StringRecipe(String tutorialId, String questTitle, String nodeLabel, String introTitle,
				String introMessage, String result, List<InputLesson> inputs) {
			this.tutorialId = tutorialId;
			this.questTitle = questTitle;
			this.nodeLabel = nodeLabel;
			this.introTitle = introTitle;
			this.introMessage = introMessage;
			this.result = result;
			this.inputs = inputs;
		}

		Node createNode(NeuGraph graph) {
			return switch (this) {
			case APPEND -> new StringAppendNode(graph.graph);
			case REPLACE -> new StringReplaceNode(graph.graph);
			case EXTRACT_PHRASE -> new StringExtractPhraseNode(graph.graph);
			};
		}
	}

	/** Builds one focused string-operation module and sends its result to an Alert. */
	private static final class StringProcessingSession {
		private static final float OVERVIEW_ZOOM = .6f;
		private static final float NODE_ZOOM = .8f;
		private static final float INPUT_ZOOM = .95f;

		private final Neu neu;
		private final StringRecipe recipe;
		private final MagicHand hand;
		private final Box focusBounds = new Box();
		private boolean historyRecorded;
		private boolean connectionRequested;
		private Node operationModel;
		private AlertNode alertModel;
		private NeuNode operationNode;
		private NeuNode alertNode;

		StringProcessingSession(Neu neu, StringRecipe recipe) {
			this.neu = neu;
			this.recipe = recipe;
			hand = new MagicHand(Neu.mainNodeGraph, neu.getCamera());
		}

		List<GuidedTutorialDisplay.Step> steps() {
			List<GuidedTutorialDisplay.Step> steps = new ArrayList<>();
			steps.add(new GuidedTutorialDisplay.Step(
					recipe.introTitle,
					recipe.introMessage,
					null,
					OVERVIEW_ZOOM,
					this::hideHand));
			steps.add(new GuidedTutorialDisplay.Step(
					"Meet the " + recipe.nodeLabel + " node",
					"This tutorial uses one text-processing module. Its inputs configure the operation, and its output carries the transformed text.",
					this::operationTarget,
					NODE_ZOOM,
					this::showOperationNode));
			for (InputLesson input : recipe.inputs) {
				steps.add(new GuidedTutorialDisplay.Step(
						input.title(),
						input.message(),
						() -> inputTarget(input),
						INPUT_ZOOM,
						() -> setInput(input)));
			}
			steps.add(new GuidedTutorialDisplay.Step(
					"Preview the processed text",
					"The Magic Hand connects the module’s output to an Alert. When the graph runs, the Alert will show “"
							+ recipe.result + "”.",
					this::connectionTarget,
					OVERVIEW_ZOOM,
					this::connectResultToAlert));
			steps.add(new GuidedTutorialDisplay.Step(
					"Run the text module",
					"Choose Run graph to run the graph and see the processed result: “" + recipe.result + "”.",
					neu::getRunControlTarget,
					OVERVIEW_ZOOM,
					this::showHand));
			return steps;
		}

		private void showOperationNode() {
			ensureOperationNode();
			showHand();
			hand.gotoDisplay(operationNode);
		}

		private void setInput(InputLesson lesson) {
			ensureOperationNode();
			operationModel.properties.put("quick_" + lesson.label(), lesson.value());
			operationModel.setAttributeValue(lesson.label(), lesson.value());
			Field field = operationNode.getInput(lesson.label());
			if (field != null && field.control != null) {
				field.control.setValue(lesson.value());
			}
			operationNode.setInputs();
			showHand();
			if (field != null && field.control != null) {
				hand.gotoBox(field.control.bounds);
			} else {
				hand.gotoDisplay(operationNode);
			}
		}

		void finish() {
			close();
			finishWire(operationNode, alertNode, "message");
		}

		private void connectResultToAlert() {
			ensureAlertNode();
			Field source = operationNode.getOutput("output");
			Field destination = alertNode.getInput("message");
			if (source == null || destination == null) {
				return;
			}
			showHand();
			if (destination.port.getConnected() == source.port) {
				hand.gotoBox(encompass(source.port.bounds, destination.port.bounds));
				return;
			}
			if (!connectionRequested) {
				connectionRequested = hand.connectTerminalsAnimated(source.port, destination.port);
			}
		}

		private GuidedTutorialDisplay.Target operationTarget() {
			operationNode = findDisplay(operationModel, operationNode);
			return GuidedTutorialDisplay.Target.display(operationNode, recipe.nodeLabel + " node");
		}

		private GuidedTutorialDisplay.Target inputTarget(InputLesson lesson) {
			operationNode = findDisplay(operationModel, operationNode);
			if (operationNode == null) {
				return null;
			}
			Field field = operationNode.getInput(lesson.label());
			Control control = field == null ? null : field.control;
			return control == null ? GuidedTutorialDisplay.Target.display(operationNode, lesson.focusLabel())
					: new GuidedTutorialDisplay.Target(operationNode.getCamera(), control.bounds, lesson.focusLabel());
		}

		private GuidedTutorialDisplay.Target connectionTarget() {
			operationNode = findDisplay(operationModel, operationNode);
			alertNode = findDisplay(alertModel, alertNode);
			if (operationNode == null || alertNode == null) {
				return null;
			}
			Field source = operationNode.getOutput("output");
			Field destination = alertNode.getInput("message");
			if (source == null || destination == null) {
				return GuidedTutorialDisplay.Target.display(alertNode, "Alert result");
			}
			return new GuidedTutorialDisplay.Target(neu.getCamera(),
					encompass(source.port.bounds, destination.port.bounds), recipe.nodeLabel + " output → Alert");
		}

		private void ensureOperationNode() {
			NeuGraph graph = Neu.mainNodeGraph;
			if (operationModel == null) {
				recordHistory(graph);
				operationModel = recipe.createNode(graph);
				position(operationModel, -420, -180);
			}
			operationNode = ensureDisplay(graph, operationModel, operationNode);
		}

		private void ensureAlertNode() {
			ensureOperationNode();
			NeuGraph graph = Neu.mainNodeGraph;
			if (alertModel == null) {
				recordHistory(graph);
				alertModel = new AlertNode(graph.graph);
				position(alertModel, 360, -80);
			}
			alertNode = ensureDisplay(graph, alertModel, alertNode);
		}

		private void recordHistory(NeuGraph graph) {
			if (!historyRecorded) {
				graph.createHistoricRecord(true);
				historyRecorded = true;
			}
		}

		private NeuNode ensureDisplay(NeuGraph graph, Node model, NeuNode cached) {
			NeuNode current = findDisplay(model, cached);
			if (current != null) {
				return current;
			}
			Vector2D position = new Vector2D((float) model.getX(), (float) model.getY());
			return new NeuNode(neu, graph, position, model);
		}

		private Box encompass(Box first, Box second) {
			float left = Math.min(first.position.x, second.position.x);
			float top = Math.min(first.position.y, second.position.y);
			float right = Math.max(first.position.x + first.size.x, second.position.x + second.size.x);
			float bottom = Math.max(first.position.y + first.size.y, second.position.y + second.size.y);
			focusBounds.set(left, top, Math.max(1, right - left), Math.max(1, bottom - top));
			return focusBounds;
		}

		private static void position(Node model, float x, float y) {
			model.properties.put("x", x);
			model.properties.put("y", y);
		}

		private static NeuNode findDisplay(Node model, NeuNode cached) {
			if (model == null) {
				return null;
			}
			if (cached != null && !cached.isDestroyed() && cached.getNode() == model) {
				return cached;
			}
			for (com.jinteractive.gui.nodes.Node display : new ArrayList<>(Neu.mainNodeGraph.nodes)) {
				if (display instanceof NeuNode candidate && !candidate.isDestroyed()
						&& candidate.getNode() == model) {
					return candidate;
				}
			}
			return null;
		}

		void close() {
			hideHand();
			hand.destroy();
		}

		private void showHand() {
			synchronized (neu.magicHands) {
				if (!neu.magicHands.contains(hand)) {
					neu.magicHands.add(hand);
				}
			}
		}

		private void hideHand() {
			synchronized (neu.magicHands) {
				neu.magicHands.remove(hand);
			}
		}
	}

	/** State and idempotent actions for the node-connection tutorial. */
	private static final class ConnectingNodesSession {
		private static final float OVERVIEW_ZOOM = .55f;
		private static final float NODE_ZOOM = .8f;
		private static final float CONNECTION_ZOOM = .7f;
		private static final double FIRST_VALUE = 7d;
		private static final double SECOND_VALUE = 5d;

		private final Neu neu;
		private final MagicHand hand;
		private final Box focusBounds = new Box();
		private boolean historyRecorded;
		private NumberNode firstNumberModel;
		private NumberNode secondNumberModel;
		private AdditionNode additionModel;
		private AlertNode alertModel;
		private NeuNode firstNumberNode;
		private NeuNode secondNumberNode;
		private NeuNode additionNode;
		private NeuNode alertNode;

		ConnectingNodesSession(Neu neu) {
			this.neu = neu;
			hand = new MagicHand(Neu.mainNodeGraph, neu.getCamera());
		}

		List<GuidedTutorialDisplay.Step> steps() {
			List<GuidedTutorialDisplay.Step> steps = new ArrayList<>();
			steps.add(new GuidedTutorialDisplay.Step(
					"Make values flow",
					"We’ll calculate 7 + 5 and show the answer. The wires between nodes tell Neu where each value should travel.",
					null,
					OVERVIEW_ZOOM,
					this::hideHand));
			steps.add(new GuidedTutorialDisplay.Step(
					"Start with two numbers",
					"These Number nodes produce 7 and 5. Output ports sit on the right side of a node and send values downstream.",
					this::numberSourcesTarget,
					OVERVIEW_ZOOM,
					this::showNumberSources));
			steps.add(new GuidedTutorialDisplay.Step(
					"Add a calculator",
					"Addition accepts values through its a and b input ports. Its output will contain their sum.",
					this::additionTarget,
					NODE_ZOOM,
					this::showAdditionNode));
			steps.add(new GuidedTutorialDisplay.Step(
					"Connect 7 to input a",
					"This wire carries the first Number node’s output into input a. A connection replaces that input’s local value.",
					this::firstConnectionTarget,
					CONNECTION_ZOOM,
					this::connectFirstNumber));
			steps.add(new GuidedTutorialDisplay.Step(
					"Connect 5 to input b",
					"The second wire feeds 5 into input b. Addition now has every value it needs to calculate 12.",
					this::secondConnectionTarget,
					CONNECTION_ZOOM,
					this::connectSecondNumber));
			steps.add(new GuidedTutorialDisplay.Step(
					"Send the sum to an Alert",
					"The final wire carries Addition’s output into Alert’s message input, completing the data flow from left to right.",
					this::alertConnectionTarget,
					OVERVIEW_ZOOM,
					this::connectResultToAlert));
			steps.add(new GuidedTutorialDisplay.Step(
					"Run the connected graph",
					"Choose Run graph and Neu will follow the wires, add 7 and 5, and open an Alert showing 12.",
					neu::getRunControlTarget,
					OVERVIEW_ZOOM,
					this::showHand));
			return steps;
		}

		private void showNumberSources() {
			ensureNumberSources();
			showHand();
			hand.gotoBox(encompass(firstNumberNode.bounds, secondNumberNode.bounds));
		}

		private void showAdditionNode() {
			ensureAdditionNode();
			showHand();
			hand.gotoDisplay(additionNode);
		}

		private void connectFirstNumber() {
			ensureAdditionNode();
			animateConnection(firstNumberNode, "output", additionNode, "a");
		}

		void finish() {
			close();
			finishWire(firstNumberNode, additionNode, "a");
			finishWire(secondNumberNode, additionNode, "b");
			finishWire(additionNode, alertNode, "message");
		}

		private void connectSecondNumber() {
			ensureAdditionNode();
			animateConnection(secondNumberNode, "output", additionNode, "b");
		}

		private void connectResultToAlert() {
			ensureAlertNode();
			animateConnection(additionNode, "output", alertNode, "message");
		}

		private GuidedTutorialDisplay.Target numberSourcesTarget() {
			firstNumberNode = findDisplay(firstNumberModel, firstNumberNode);
			secondNumberNode = findDisplay(secondNumberModel, secondNumberNode);
			if (firstNumberNode == null || secondNumberNode == null) {
				return null;
			}
			return target(encompass(firstNumberNode.bounds, secondNumberNode.bounds), "Number sources: 7 and 5");
		}

		private GuidedTutorialDisplay.Target additionTarget() {
			additionNode = findDisplay(additionModel, additionNode);
			return GuidedTutorialDisplay.Target.display(additionNode, "Addition node");
		}

		private GuidedTutorialDisplay.Target firstConnectionTarget() {
			return connectionTarget(firstNumberNode, "output", additionNode, "a", "7 → Addition input a");
		}

		private GuidedTutorialDisplay.Target secondConnectionTarget() {
			return connectionTarget(secondNumberNode, "output", additionNode, "b", "5 → Addition input b");
		}

		private GuidedTutorialDisplay.Target alertConnectionTarget() {
			return connectionTarget(additionNode, "output", alertNode, "message", "Sum → Alert message");
		}

		private GuidedTutorialDisplay.Target connectionTarget(NeuNode sourceNode, String output,
				NeuNode targetNode, String input, String label) {
			Box bounds = connectionBounds(sourceNode, output, targetNode, input);
			return bounds == null ? GuidedTutorialDisplay.Target.display(targetNode, label) : target(bounds, label);
		}

		private GuidedTutorialDisplay.Target target(Box bounds, String label) {
			return bounds == null || bounds.isEmpty() ? null
					: new GuidedTutorialDisplay.Target(neu.getCamera(), bounds, label);
		}

		private void animateConnection(NeuNode sourceNode, String output, NeuNode targetNode, String input) {
			if (sourceNode == null || targetNode == null) {
				return;
			}
			Field source = sourceNode.getOutput(output);
			Field destination = targetNode.getInput(input);
			if (source == null || destination == null) {
				return;
			}
			showHand();
			hand.connectTerminalsAnimated(source.port, destination.port);
		}

		private Box connectionBounds(NeuNode sourceNode, String output, NeuNode targetNode, String input) {
			if (sourceNode == null || targetNode == null) {
				return null;
			}
			Field source = sourceNode.getOutput(output);
			Field destination = targetNode.getInput(input);
			if (source == null || destination == null) {
				return null;
			}
			return encompass(source.port.bounds, destination.port.bounds);
		}

		private Box encompass(Box first, Box second) {
			float left = Math.min(first.position.x, second.position.x);
			float top = Math.min(first.position.y, second.position.y);
			float right = Math.max(first.position.x + first.size.x, second.position.x + second.size.x);
			float bottom = Math.max(first.position.y + first.size.y, second.position.y + second.size.y);
			focusBounds.set(left, top, Math.max(1, right - left), Math.max(1, bottom - top));
			return focusBounds;
		}

		private void ensureNumberSources() {
			NeuGraph graph = Neu.mainNodeGraph;
			if (firstNumberModel == null) {
				recordHistory(graph);
				firstNumberModel = new NumberNode(graph.graph);
				position(firstNumberModel, -620, -210);
				firstNumberModel.properties.put("quick_value", FIRST_VALUE);
			}
			if (secondNumberModel == null) {
				recordHistory(graph);
				secondNumberModel = new NumberNode(graph.graph);
				position(secondNumberModel, -620, 320);
				secondNumberModel.properties.put("quick_value", SECOND_VALUE);
			}
			firstNumberNode = ensureDisplay(graph, firstNumberModel, firstNumberNode);
			secondNumberNode = ensureDisplay(graph, secondNumberModel, secondNumberNode);
			setNumberValue(firstNumberModel, firstNumberNode, FIRST_VALUE);
			setNumberValue(secondNumberModel, secondNumberNode, SECOND_VALUE);
		}

		private void ensureAdditionNode() {
			ensureNumberSources();
			NeuGraph graph = Neu.mainNodeGraph;
			if (additionModel == null) {
				recordHistory(graph);
				additionModel = new AdditionNode(graph.graph);
				position(additionModel, -120, -45);
			}
			additionNode = ensureDisplay(graph, additionModel, additionNode);
		}

		private void ensureAlertNode() {
			ensureAdditionNode();
			NeuGraph graph = Neu.mainNodeGraph;
			if (alertModel == null) {
				recordHistory(graph);
				alertModel = new AlertNode(graph.graph);
				position(alertModel, 380, -45);
			}
			alertNode = ensureDisplay(graph, alertModel, alertNode);
		}

		private void recordHistory(NeuGraph graph) {
			if (!historyRecorded) {
				graph.createHistoricRecord(true);
				historyRecorded = true;
			}
		}

		private static void position(Node model, float x, float y) {
			model.properties.put("x", x);
			model.properties.put("y", y);
		}

		private static void setNumberValue(NumberNode model, NeuNode display, double value) {
			model.properties.put("quick_value", value);
			model.setAttributeValue("value", value);
			Field valueField = display.getInput("value");
			if (valueField != null && valueField.control != null) {
				valueField.control.setValue(value);
			}
			display.setInputs();
		}

		private NeuNode ensureDisplay(NeuGraph graph, Node model, NeuNode cached) {
			NeuNode current = findDisplay(model, cached);
			if (current != null) {
				return current;
			}
			Vector2D position = new Vector2D((float) model.getX(), (float) model.getY());
			return new NeuNode(neu, graph, position, model);
		}

		private static NeuNode findDisplay(Node model, NeuNode cached) {
			if (model == null) {
				return null;
			}
			if (cached != null && !cached.isDestroyed() && cached.getNode() == model) {
				return cached;
			}
			for (com.jinteractive.gui.nodes.Node display : new ArrayList<>(Neu.mainNodeGraph.nodes)) {
				if (display instanceof NeuNode candidate && !candidate.isDestroyed()
						&& candidate.getNode() == model) {
					return candidate;
				}
			}
			return null;
		}

		void close() {
			hideHand();
			hand.destroy();
		}

		private void showHand() {
			synchronized (neu.magicHands) {
				if (!neu.magicHands.contains(hand)) {
					neu.magicHands.add(hand);
				}
			}
		}

		private void hideHand() {
			synchronized (neu.magicHands) {
				neu.magicHands.remove(hand);
			}
		}
	}
}
