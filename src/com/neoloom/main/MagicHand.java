package com.neoloom.main;

import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.Box;
import com.jinteractive.gui.OmniType;
import com.jinteractive.gui.SelectionBoxDisplay;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.gui.nodes.Node.Port;
import com.jinteractive.gui.nodes.Node;
import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.gui.nodes.NodeGraphNavigator;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;
import com.loom.FileLoader;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.ModuleOutputNode;
import com.loom.graph.nodes.SpawnModuleNode;
import com.neoloom.main.NeuNode;
import com.neoloom.main.NeuGraph;

public class MagicHand {
	private Vector2D position, size;
	private Object currentTarget;
	private GraphicsPanel panel;
	private Camera camera;
	private NodeGraph nodeGraph;

	public NodeGraph getNodeGraph() {
		return nodeGraph;
	}

	public void setNodeGraph(NodeGraph nodeGraph) {
		this.nodeGraph = nodeGraph;
	}

	private NodeGraphNavigator navigator;
	private BasicStroke outlineStroke = new BasicStroke(5f);
	private boolean destroyed;
	private boolean isNeuGraph;
	private NeuGraph neuGraph;
	private java.util.List<Object> commandResults = new java.util.ArrayList<>();
	/**
	 * Results named with {@code name = <command>}, referred to as {@code @name}:
	 * this script's results, plus node IDs carried over from earlier scripts
	 * through {@link #setNamedNodes}.
	 */
	private final java.util.Map<String, Object> namedResults = new java.util.LinkedHashMap<>();
	/** A {@code @name} the last reference pass could not resolve, or null. */
	private String unresolvedName;
	private static final java.util.regex.Pattern NAMED_COMMAND = java.util.regex.Pattern
			.compile("^([A-Za-z_][A-Za-z0-9_]*)\\s*=\\s*(\\S[\\s\\S]*)$");
	/** {@code set <node> "<input label>" <value>}; the label may be unquoted when it is one word. */
	private static final java.util.regex.Pattern SET_ON_NODE = java.util.regex.Pattern.compile(
			"^(-?\\d+)\\s+(?:\"((?:[^\"\\\\]|\\\\.)*)\"|'([^']*)'|([A-Za-z_][\\w.\\-]*))\\s+(\\S[\\s\\S]*)$");
	/** {@code set <terminal> <value>}. */
	private static final java.util.regex.Pattern SET_ON_TERMINAL = java.util.regex.Pattern
			.compile("^(-?\\d+)\\s+(\\S[\\s\\S]*)$");
	private float defaultSize = 50;
	private boolean animationsEnabled = true;
	private boolean isolatedGraphOperations;

	// Reference to Neu's selection box for integration
	private SelectionBoxDisplay selectionBox;

	// --- Animation state for connect command ---
	private volatile boolean isConnecting = false;
	private Vector2D connectStart, connectEnd, connectLineCurrent;
	private Port connectFromTerminal, connectToTerminal;
	private long connectStartTime;
	private float connectProgress;
	private static final float CONNECT_ANIMATION_DURATION = 1f; // seconds
	private boolean connectAnimationPhase = false; // false: hand to from, true: from to to
	private Runnable connectOnFinish = null;
	private final ArrayDeque<PendingConnection> pendingConnections = new ArrayDeque<>();

	private static final class PendingConnection {
		final Port from;
		final Port to;
		final Runnable onFinish;

		PendingConnection(Port from, Port to, Runnable onFinish) {
			this.from = from;
			this.to = to;
			this.onFinish = onFinish;
		}
	}

	// Teleport timeout (ms) for long traversals
	private static final long TELEPORT_TIMEOUT_MS = 1500;

	public MagicHand(GraphicsPanel panel, Camera camera) {
		position = new Vector2D();
		size = new Vector2D(defaultSize, defaultSize);
		this.camera = camera;
		this.panel = panel;
	}

	public MagicHand(NodeGraph nodeGraph, Camera camera) {
		this(nodeGraph, camera, false);
	}

	/** Creates a hand whose graph/UI routing is isolated from Neu's active document. */
	public MagicHand(NodeGraph nodeGraph, Camera camera, boolean benchmarkIsolation) {
		this(nodeGraph.getPanel(), camera);
		this.isolatedGraphOperations = benchmarkIsolation;
		if (benchmarkIsolation) {
			animationsEnabled = false;
			cameraFollow = false;
		}
		this.nodeGraph = nodeGraph;
		this.navigator = new NodeGraphNavigator(nodeGraph);

		// Check if this is a NeuGraph
		if (nodeGraph instanceof NeuGraph) {
			this.isNeuGraph = true;
			this.neuGraph = (NeuGraph) nodeGraph;
		}

		// Get reference to Neu's selection box if available
		if (!benchmarkIsolation && panel instanceof Neu) {
			this.selectionBox = ((Neu) panel).getSelectionBox();
			// If selection box is available, sync with current selection state
			if (this.selectionBox != null) {
				syncSelectionBoxWithNavigator();
			}
		}
	}

	public boolean isDestroyed() {
		return destroyed;
	}

	/** The graph this hand edits, or null when it works on a plain Graph. */
	public NeuGraph getNeuGraph() {
		return neuGraph;
	}

	public synchronized void destroy() {
		destroyed = true;
		pendingConnections.clear();
		isConnecting = false;
		connectFromTerminal = null;
		connectToTerminal = null;
		connectStart = null;
		connectEnd = null;
		connectLineCurrent = null;
		connectOnFinish = null;
	}

	public void gotoDisplay(Display display) {
		currentTarget = display;
	}

	/**
	 * Points the hand at a plain UI region. Neu's newer node controls are lightweight
	 * state objects rather than individual {@link Display}s, so guided experiences
	 * need this overload to call attention to a field without pretending it is a
	 * display.
	 */
	public void gotoBox(Box box) {
		currentTarget = box;
	}

	private void gotoPort(Port port) {
		currentTarget = port;
	}

	private Box currentTargetBounds() {
		if (currentTarget instanceof Port)
			return ((Port) currentTarget).bounds;
		if (currentTarget instanceof Box)
			return (Box) currentTarget;
		return currentTarget instanceof Display ? ((Display) currentTarget).bounds : new Box();
	}

	private Display currentTargetDisplay() {
		return currentTarget instanceof Port ? ((Port) currentTarget).parentNode
				: currentTarget instanceof Display ? (Display) currentTarget : null;
	}

	private ValuableDisplay currentValuableTarget() {
		if (currentTarget instanceof Port)
			return ((Port) currentTarget).field.control;
		return currentTarget instanceof ValuableDisplay ? (ValuableDisplay) currentTarget : null;
	}

	private boolean isDisplayModifiable(Display display) {
		return display.bounds.contains(position) && display.visible == true && display.hidden == false;
	}

	public void setDisplayValue(ValuableDisplay valDisplay, Object newValue) {
		Display display = (Display) valDisplay;
		if (isDisplayModifiable(display)) {
			valDisplay.setValue(newValue);
		}
	}

	public void draw(Graphics2D g2d) {
		g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		// Draw animated connection line if in progress
		if (isConnecting && connectLineCurrent != null && connectStart != null) {
			g2d.setStroke(new BasicStroke(4f));
			g2d.setColor(java.awt.Color.WHITE);
			g2d.drawLine((int) connectStart.x, (int) connectStart.y, (int) connectLineCurrent.x,
					(int) connectLineCurrent.y);
		}

		float radius = 10;
		float width = defaultSize;
		float height = defaultSize;
		float centerDistance = 1;
		if (currentTarget != null) {
			centerDistance = position.distance(currentTargetBounds().getCenter());

			if (centerDistance < 10) {
				width = currentTargetBounds().getWidth();
				height = currentTargetBounds().getHeight();
			}
			size.x += (width - size.x) * (width < height ? .2f : .08f);
			size.y += (height - size.y) * (width < height ? .08f : .2f);
		} else {

			size.x += (width - size.x) * .25f;
			size.y += (height - size.y) * .25f;
		}
//		if (currentTarget == null) {
//
//		} else {
//			Vector2D target = currentTarget.bounds.getCenter();
//			if (target == null) {
//				target = new Vector2D();
//			}
//			if (currentTarget != null) {
//				centerDistance = position.distance(currentTarget.bounds.getCenter());
//
//				if (centerDistance < 10) {
//					width = currentTarget.bounds.getWidth();
//					height = currentTarget.bounds.getHeight();
//				}
//				size.x += (width - size.x) * (width < height ? .2f : .08f);
//				size.y += (height - size.y) * (width < height ? .08f : .2f);
//			} else {
//
//				size.x += (width - size.x) * .25f;
//				size.y += (height - size.y) * .25f;
//			}
//
//			if (isConnecting && connectFromTerminal != null && connectToTerminal != null) {
//				if (!connectAnimationPhase) {
//					// Phase 1: Move hand to 'from' terminal
//					Vector2D fromPos = connectFromTerminal.bounds.getCenter();
//					float dist = position.distance(fromPos);
//					if (dist < 2) {
//						position.x = fromPos.x;
//						position.y = fromPos.y;
//						connectAnimationPhase = true;
//						connectProgress = 0f;
//						connectLineCurrent = connectStart.clone();
//					} else {
//						target = fromPos;
//					}
//				} else {
//					// Phase 2: Animate hand from 'from' to 'to' terminal, draw line
//
//					if (connectProgress > 1f)
//						connectProgress = 1f;
//					Vector2D fromPos = connectFromTerminal.bounds.getCenter();
//					Vector2D toPos = connectToTerminal.bounds.getCenter();
//					target = toPos;
//					// Interpolate hand position
//					connectProgress = position.distance(fromPos) / fromPos.distance(toPos);
//
//					// Interpolate line
//					connectLineCurrent.x = position.x;
//					connectLineCurrent.y = position.y;
//					if (connectProgress >= 1f) {
//						// Animation done
//						isConnecting = false;
//
//						connectFromTerminal = null;
//						connectToTerminal = null;
//						connectStart = null;
//						connectEnd = null;
//						connectLineCurrent = null;
//						connectOnFinish = null;
//					}
//				}
//			}
//
//			position.x += (target.x - position.x) * .1f;
//			position.y += (target.y - position.y) * .1f;
//		}
//if(Math.abs(target.x - position.x) < 10) {
//	position.x = target.x;
//}if(Math.abs(target.y - position.y) < 10) {
//	position.y = target.y;
//}
		g2d.setStroke(outlineStroke);
		g2d.setColor(Colors.red);

		g2d.drawRoundRect((int) (position.x - size.x / 2), (int) (position.y - size.y / 2), (int) (size.x),
				(int) (size.y), (int) radius, (int) radius);
		g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

	}

	public void update(float delta) {
		if (currentTarget == null) {

		} else {
			Vector2D target = currentTargetBounds().getCenter();
			if (target == null) {
				target = new Vector2D();
			}

			if (isConnecting && connectFromTerminal != null && connectToTerminal != null) {
				if (!connectAnimationPhase) {
					// Phase 1: Move hand to 'from' terminal
					Vector2D fromPos = connectFromTerminal.bounds.getCenter();
					float dist = position.distance(fromPos);
					if (dist < 2) {
						position.x = fromPos.x;
						position.y = fromPos.y;
						connectAnimationPhase = true;
						connectProgress = 0f;
						connectLineCurrent = connectStart.clone();
					} else {
						target = fromPos;
					}
				} else {
					// Phase 2: Animate hand from 'from' to 'to' terminal, draw line

					if (connectProgress > 1f)
						connectProgress = 1f;
					Vector2D fromPos = connectFromTerminal.bounds.getCenter();
					Vector2D toPos = connectToTerminal.bounds.getCenter();
					target = toPos;
					// Interpolate hand position
					float connectionDistance = fromPos.distance(toPos);
					connectProgress = connectionDistance == 0f ? 1f
							: Math.min(1f, position.distance(fromPos) / connectionDistance);

					// Interpolate line
					connectLineCurrent.x = position.x;
					connectLineCurrent.y = position.y;
				}
			}

			position.x += (target.x - position.x) * .12f * delta * 100;
			position.y += (target.y - position.y) * .12f * delta * 100;
			if (isConnecting && connectAnimationPhase && connectToTerminal != null) {
				Vector2D destination = connectToTerminal.bounds.getCenter();
				if (position.distance(destination) < 2f) {
					position.x = destination.x;
					position.y = destination.y;
					if (connectLineCurrent != null) {
						connectLineCurrent.x = destination.x;
						connectLineCurrent.y = destination.y;
					}
					finishConnectAnimation();
				}
			}
			// Only pull the camera when the user is looking at this hand's tab; an agent
			// working in a background tab must not drag the view around another graph.
			if (cameraFollow && (neuGraph == null || Neu.mainNodeGraph == neuGraph)) {
				Neu.neu.getCamera().goTo(position);
			}
			arrangeTimer += delta;
			if (arrangeTimer > .25) {
				arrangeTimer = 0;
				if (autoArrange) {
					neuGraph.autoArrangeNodes();
				}
			}

		}
	}

	public boolean autoArrange;
	float arrangeTimer;

	boolean cameraFollow = true;

	/**
	 * Queues a visible terminal-to-terminal connection. The hand travels to the
	 * output, draws the connection while moving to the input, and only then creates
	 * the actual wire. Unlike the command parser, this accepts live terminal objects
	 * and therefore also works for nodes created after this hand was constructed.
	 */
	public synchronized boolean connectTerminalsAnimated(Port from, Port to) {
		if (destroyed || from == null || to == null || from == to || from.isInput == to.isInput) {
			return false;
		}
		PendingConnection connection = new PendingConnection(from, to, null);
		if (isConnecting) {
			pendingConnections.addLast(connection);
		} else {
			startPendingConnection(connection);
		}
		return true;
	}

	private void startPendingConnection(PendingConnection connection) {
		gotoPort(connection.from);
		startConnectAnimation(connection.from, connection.to, () -> {
			connectTerminals(connection.from, connection.to);
			if (connection.onFinish != null) {
				connection.onFinish.run();
			}
		});
	}

	private static void connectTerminals(Port from, Port to) {
		if (from.isInput && !to.isInput) {
			from.setConnected(to);
		} else if (!from.isInput && to.isInput) {
			to.setConnected(from);
		}
	}

	private void finishConnectAnimation() {
		Runnable onFinish;
		Port destination;
		synchronized (this) {
			onFinish = connectOnFinish;
			destination = connectToTerminal;
			isConnecting = false;
			connectFromTerminal = null;
			connectToTerminal = null;
			connectStart = null;
			connectEnd = null;
			connectLineCurrent = null;
			connectOnFinish = null;
			if (destination != null) {
				gotoPort(destination);
			}
		}
		if (onFinish != null) {
			onFinish.run();
		}
		synchronized (this) {
			if (!destroyed && !isConnecting && !pendingConnections.isEmpty()) {
				startPendingConnection(pendingConnections.removeFirst());
			}
		}
	}

	private void startConnectAnimation(Port from, Port to, Runnable onFinish) {
		connectFromTerminal = from;
		connectToTerminal = to;
		connectStart = from.bounds.getCenter().clone();
		connectEnd = to.bounds.getCenter().clone();
		connectLineCurrent = connectStart.clone();
		connectProgress = 0f;
		connectAnimationPhase = false;
		connectOnFinish = onFinish;
		// Publish the fully initialized animation state to the render thread last.
		isConnecting = true;
	}

	// --- Wait helpers with teleport fallback ---
	private void waitUntilAtCurrentTargetOrTeleport(long maxMillis) {
		if (currentTarget == null)
			return;
		Vector2D target = currentTargetBounds().getCenter();
		waitUntilAtTargetOrTeleport(target, maxMillis);

	}

	private void waitUntilAtTargetOrTeleport(Vector2D target, long maxMillis) {
		if (!animationsEnabled) {
			position.x = target.x;
			position.y = target.y;
			return;
		}
		long start = System.currentTimeMillis();
		while (!isHandAtTarget(target)) {
			if (System.currentTimeMillis() - start >= maxMillis) {
				// Teleport
				position.x = target.x;
				position.y = target.y;
				break;
			}
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				break;
			}
		}
		try {
			Thread.sleep(100);
		} catch (InterruptedException e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}
	}

	public Object executeCommand(String command) {
		try {
			if (command == null || command.trim().isEmpty()) {
				return "Empty command";
			}

			String[] parts = parseCommand(command.trim());
			String cmd = parts[0].toLowerCase();
			String[] args = new String[parts.length - 1];
			System.arraycopy(parts, 1, args, 0, args.length);

			// Process result references and convert objects to appropriate representations
			Object[] processedArgs = processArguments(args, command);

			switch (cmd) {
			case "help":
				return showHelp(args);
			case "select":
				return handleSelect(processedArgs);
			case "find":
				return handleFind(args);
			case "list":
				return handleList(args);
			case "goto":
				return handleGoto(processedArgs);
			case "connect":
				return handleConnect(processedArgs);
			case "disconnect":
				return handleDisconnect(processedArgs);
			case "delete":
				return handleDelete(Arrays.stream(processedArgs).map(String::valueOf).toArray(String[]::new));
			case "clear":
				return handleClear(args);
			case "info":
				return handleInfo(processedArgs);
			case "refresh":
				return handleRefresh(args);
			case "create":
				return handleCreate(args);
			case "createinput":
				return handleCreateInput(args);
			case "createoutput":
				return handleCreateOutput(args);
			case "createmodule":
				return handleCreateModule(args);
			case "setmoduletype":
				return handleSetModuleType(processedArgs);
			case "setmodulelabel":
				return handleSetModuleLabel(processedArgs);
			case "setoptions":
				return handleSetOptions(processedArgs);
			case "set": {
				String rest = command.substring(3).trim();
				Object addressed = setAddressed(rest);
				return addressed != null ? addressed : handleSet(new String[] { rest });
			}
			case "patch":
				return handlePatch(processedArgs);
			case "append":
				return handleAppend(processedArgs);
			case "get":
				return handleGet(processedArgs);
			case "getid":
				return handleGetId(processedArgs);
			case "pick":
				return handleSelectFromList(args);
			default:
				return "Unknown command: " + cmd + ". Type 'help' for available commands.";
			}
		} catch (Exception e) {
			return "Error executing command: " + e.getMessage();
		}
	}

	/**
	 * Execute a sequence of commands with result access
	 * 
	 * @param commands Array of commands to execute
	 * @return Array of results from each command execution
	 */
	public Object[] executeCommandSequence(String[] commands, Runnable onCommandComplete) {
		if (commands == null || commands.length == 0) {
			return new Object[] { "Empty command sequence" };
		}

		commandResults.clear();
		Object[] results = new Object[commands.length];
		try {
			if (cameraFollow) {
				nodeGraph.readOnly = true;
			}
			for (int i = 0; i < commands.length; i++) {
				String command = commands[i].trim();

				// Purge line numbers from the command
				command = purgeLineNumbers(command);

				// Skip empty lines and comments
				if (command.isEmpty() || command.startsWith("#")) {
					results[i] = "Skipped: " + (command.isEmpty() ? "empty line" : "comment");
					commandResults.add(results[i]);
					continue;
				}

				command = stripTrailingComment(command);
				String name = null;
				java.util.regex.Matcher named = NAMED_COMMAND.matcher(command);
				if (named.matches() && !isCommandWord(named.group(1))) {
					name = named.group(1);
					command = named.group(2).trim();
				}

				// Process result references (@# and @name) in the command
				String processedCommand = processResultReferences(prefixBareNames(command));

				// System.out.println("Executing command " + (i + 1) + ": " + processedCommand);

				Object result;
				if (unresolvedName != null) {
					result = "Error: @" + unresolvedName + " is not defined. Name a result first, e.g. '"
							+ unresolvedName + " = create Addition', then refer to it as @" + unresolvedName
							+ ". Names: " + (namedResults.isEmpty() ? "(none yet)"
									: "@" + String.join(", @", namedResults.keySet()))
							+ ".";
				} else {
					result = executeCommand(processedCommand);
				}
				results[i] = result;
				commandResults.add(result);
				if (name != null && !isFailureResult(result) && result != null) {
					namedResults.put(name, result);
				}

				if (onCommandComplete != null) {
					onCommandComplete.run();
				}

				// Stop execution if a failure is detected
				if (isFailureResult(result)) {
					// Optionally, you could trim the results array here
					Object[] partialResults = new Object[i + 1];
					System.arraycopy(results, 0, partialResults, 0, i + 1);
					return partialResults;
				}
			}
		} finally {
			nodeGraph.readOnly = false;
		}
		return results;
	}

	/**
	 * Execute a script containing multiple commands, one per line
	 * 
	 * @param script The script content with one command per line
	 * @return Array of results from each command execution
	 */
	public Object[] executeScript(String script, Runnable onCommandComplete) {
		if (script == null || script.trim().isEmpty()) {
			return new Object[] { "Empty script" };
		}

		String[] lines = splitCommandLines(script);
		return executeCommandSequence(lines, onCommandComplete);
	}

	/**
	 * Execute a newline-delimited sequence of commands
	 * 
	 * @param newlineSequence The sequence of commands separated by newlines
	 * @return Array of results from each command execution
	 */
	public Object[] executeNewlineSequence(String newlineSequence, Runnable onCommandComplete) {
		if (newlineSequence == null || newlineSequence.trim().isEmpty()) {
			return new Object[] { "Empty newline sequence" };
		}

		return executeCommandSequence(parseNewlineSequence(newlineSequence), onCommandComplete);
	}

	/**
	 * Splits a newline-delimited sequence into the commands
	 * {@link #executeNewlineSequence} would run, keeping quoted multi-line
	 * arguments intact and dropping blank lines and comments.
	 */
	public String[] parseNewlineSequence(String newlineSequence) {
		if (newlineSequence == null || newlineSequence.trim().isEmpty()) {
			return new String[0];
		}
		String[] lines = splitCommandLines(newlineSequence);
		java.util.List<String> commands = new java.util.ArrayList<>();

		for (String line : lines) {
			String trimmed = line.trim();
			if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
				commands.add(trimmed);
			}
		}
		return commands.toArray(new String[0]);
	}

	/**
	 * Execute a script from a file
	 * 
	 * @param filePath Path to the script file
	 * @return Array of results from each command execution, or error message if
	 *         file cannot be read
	 */
	public Object executeScriptFromFile(String filePath, Runnable onCommandComplete) {
		try {
			java.nio.file.Path path = java.nio.file.Paths.get(filePath);
			String script = java.nio.file.Files.readString(path);
			return executeScript(script, onCommandComplete);
		} catch (java.io.IOException e) {
			return "Error reading script file: " + e.getMessage();
		}
	}

	/**
	 * Process result references (@#) in a command string
	 * 
	 * @param command The command string to process
	 * @return The processed command with result references replaced
	 */
	/**
	 * Adds the missing {@code @} to a defined name written bare where a node is
	 * expected ({@code set n "value" 1}, {@code connect n output y value},
	 * {@code goto n}, {@code delete n}), so a forgotten {@code @} is not silently
	 * read as a label or value. Label and value positions are left alone.
	 */
	String prefixBareNames(String command) {
		if (namedResults.isEmpty()) {
			return command;
		}
		List<int[]> spans = new ArrayList<>();
		int i = 0;
		int n = command.length();
		while (i < n && spans.size() < 6) {
			while (i < n && Character.isWhitespace(command.charAt(i))) i++;
			if (i >= n) break;
			int start = i;
			char quote = command.charAt(i) == '"' || command.charAt(i) == '\'' ? command.charAt(i) : 0;
			if (quote != 0) {
				i++;
				while (i < n && command.charAt(i) != quote) {
					if (command.charAt(i) == '\\') i++;
					i++;
				}
				i++;
			} else {
				while (i < n && !Character.isWhitespace(command.charAt(i))) i++;
			}
			spans.add(new int[] { start, Math.min(i, n) });
		}
		if (spans.isEmpty()) {
			return command;
		}
		String word = command.substring(spans.get(0)[0], spans.get(0)[1]).toLowerCase(Locale.ROOT);
		int[] targets = switch (word) {
		case "set", "goto", "delete", "info", "getid", "get" -> new int[] { 1 };
		case "connect" -> spans.size() >= 5 ? new int[] { 1, 3 } : new int[] { 1, 2 };
		case "disconnect" -> spans.size() >= 5 ? new int[] { 1, 3 } : new int[] { 1 };
		default -> new int[0];
		};
		StringBuilder out = new StringBuilder(command);
		for (int k = targets.length - 1; k >= 0; k--) {
			int index = targets[k];
			if (index >= spans.size()) continue;
			int[] span = spans.get(index);
			String token = command.substring(span[0], span[1]);
			if (namedResults.containsKey(token) && guiNodeOrPort(namedResults.get(token))) {
				out.insert(span[0], '@');
			}
		}
		return out.toString();
	}

	private boolean guiNodeOrPort(Object value) {
		return value instanceof Node || value instanceof Port
				|| (value instanceof Number number && (guiNode(number.intValue()) != null
						|| navigator.findTerminalById(number.intValue()) != null));
	}

	private String processResultReferences(String command) {
		// For the pick command the @# reference must survive untouched.
		if (command.trim().startsWith("pick ")) {
			return command;
		}

		unresolvedName = null;
		StringBuilder result = new StringBuilder(command.length());
		boolean inQuotes = false;
		char quoteChar = 0;

		for (int i = 0; i < command.length(); i++) {
			char c = command.charAt(i);

			if (inQuotes && c == '\\' && i + 1 < command.length()) {
				result.append(c).append(command.charAt(i + 1));
				i++;
				continue;
			}

			if (c == '"' || c == '\'') {
				if (!inQuotes) {
					inQuotes = true;
					quoteChar = c;
				} else if (c == quoteChar) {
					inQuotes = false;
					quoteChar = 0;
				}
				result.append(c);
				continue;
			}

			if (!inQuotes && c == '@' && i + 1 < command.length()
					&& (Character.isLetter(command.charAt(i + 1)) || command.charAt(i + 1) == '_')
					&& (i == 0 || Character.isWhitespace(command.charAt(i - 1)))) {
				int j = i + 1;
				while (j < command.length()
						&& (Character.isLetterOrDigit(command.charAt(j)) || command.charAt(j) == '_')) {
					j++;
				}
				String name = command.substring(i + 1, j);
				if (namedResults.containsKey(name)) {
					result.append(convertObjectToAppropriateString(namedResults.get(name), command));
				} else {
					unresolvedName = name;
					result.append(command, i, j);
				}
				i = j - 1;
				continue;
			}

			// Quoted text is literal payload (patched code, titles, ...) - an "@12" in
			// there is data, not a result reference.
			if (!inQuotes && c == '@' && i + 1 < command.length() && Character.isDigit(command.charAt(i + 1))) {
				int j = i + 1;
				while (j < command.length() && Character.isDigit(command.charAt(j))) {
					j++;
				}
				int index = Integer.parseInt(command.substring(i + 1, j));
				if (index >= 0 && index < commandResults.size()) {
					result.append(convertObjectToAppropriateString(commandResults.get(index), command));
				} else {
					result.append(command, i, j); // Invalid index, keep as-is
				}
				i = j - 1;
				continue;
			}

			result.append(c);
		}

		return result.toString();
	}

	/**
	 * Convert an object to the appropriate string representation based on command
	 * context
	 * 
	 * @param obj     The object to convert
	 * @param command The full command string for context
	 * @return The appropriate string representation
	 */
	private String convertObjectToAppropriateString(Object obj, String command) {
		if (obj == null) {
			return "";
		}

		// If the object is a Node or Port, convert to ID when used in ID
		// contexts
		if (obj instanceof Node || obj instanceof Port) {
			// Check if this is being used in a context where an ID is expected
			if (isIdContext(command)) {
				if (obj instanceof Node) {
					return String.valueOf(getNodeId((Node) obj));
				} else if (obj instanceof Port) {
					return String.valueOf(getTerminalId((Port) obj));
				}
			}
		}

		// Default: convert to string
		return obj.toString();
	}

	/**
	 * Process command arguments, converting @ references to objects or IDs as
	 * appropriate
	 * 
	 * @param args    The string arguments
	 * @param command The full command for context
	 * @return Array of processed arguments (can be strings or objects)
	 */
	private Object[] processArguments(String[] args, String command) {
		Object[] processedArgs = new Object[args.length];

		for (int i = 0; i < args.length; i++) {
			String arg = args[i];

			// Check if this is a @ reference
			if (arg.startsWith("@")) {
				try {
					int index = Integer.parseInt(arg.substring(1));
					if (index >= 0 && index < commandResults.size()) {
						Object referencedResult = commandResults.get(index);

						// For ID contexts, convert objects to IDs
						if (isIdContext(command)
								&& (referencedResult instanceof Node || referencedResult instanceof Port)) {
							if (referencedResult instanceof Node) {
								processedArgs[i] = getNodeId((Node) referencedResult);
							} else if (referencedResult instanceof Port) {
								processedArgs[i] = getTerminalId((Port) referencedResult);
							}
						} else {
							// For non-ID contexts, keep as object or convert to string
							processedArgs[i] = referencedResult;
						}
					} else {
						processedArgs[i] = arg; // Keep original if invalid index
					}
				} catch (NumberFormatException e) {
					processedArgs[i] = arg; // Keep original if not a valid @ reference
				}
			} else {
				// Try to parse as integer for ID contexts
				if (isIdContext(command)) {
					try {
						processedArgs[i] = Integer.parseInt(arg);
					} catch (NumberFormatException e) {
						processedArgs[i] = arg; // Keep as string if not a number
					}
				} else {
					processedArgs[i] = arg; // Keep as string for non-ID contexts
				}
			}
		}

		return processedArgs;
	}

	/**
	 * Extract an ID from an argument that could be an Integer, Node, or Port
	 * 
	 * @param arg The argument to extract ID from
	 * @return The ID, or -1 if invalid
	 */
	private int extractIdFromArg(Object arg) {
		if (arg instanceof Integer) {
			return (Integer) arg;
		} else if (arg instanceof Node) {
			return getNodeId((Node) arg);
		} else if (arg instanceof Port) {
			return getTerminalId((Port) arg);
		} else if (arg instanceof String) {
			try {
				return Integer.parseInt((String) arg);
			} catch (NumberFormatException e) {
				return -1;
			}
		}
		return -1;
	}

	/**
	 * Check if the command context expects an ID parameter
	 * 
	 * @param command The command string
	 * @return true if the context expects an ID
	 */
	private boolean isIdContext(String command) {
		String cmd = command.trim().toLowerCase();

		// Commands that expect IDs as parameters
		if (cmd.startsWith("goto ")) {
			// goto expects node_id or terminal_id
			return true;
		}
		if (cmd.startsWith("connect ")) {
			// connect expects from_id and to_id
			return true;
		}
		if (cmd.startsWith("disconnect ")) {
			// disconnect expects terminal_id
			return true;
		}
		if (cmd.startsWith("set ")) {
			// set expects terminal_id or node_id
			return true;
		}
		if (cmd.startsWith("get ")) {
			// get expects terminal_id or node_id
			return true;
		}
		if (cmd.startsWith("getid ")) {
			// getid expects node_id
			return true;
		}
		if (cmd.startsWith("select node byid ") || cmd.startsWith("select terminal byid ")) {
			// select byid expects ID
			return true;
		}
		if (cmd.startsWith("select node connected ") || cmd.startsWith("select terminal connected ")) {
			// select connected expects node_id or terminal_id
			return true;
		}
		if (cmd.startsWith("info ") && !cmd.equals("info")) {
			// info with parameter expects ID
			return true;
		}
		if (cmd.startsWith("setmoduletype ") || cmd.startsWith("setmodulelabel ")) {
			// First argument is a node id
			return true;
		}
		if (cmd.startsWith("setoptions ")) {
			// First argument is a terminal id
			return true;
		}

		return false;
	}

	/**
	 * Split a script into commands, one per line, without breaking arguments that
	 * legitimately span several lines inside quotes (multi-line patch/set
	 * payloads).
	 *
	 * @param script The script text
	 * @return Array of command lines
	 */
	private String[] splitCommandLines(String script) {
		java.util.List<String> commands = new java.util.ArrayList<>();
		StringBuilder current = new StringBuilder();
		boolean inQuotes = false;
		char quoteChar = 0;

		for (int i = 0; i < script.length(); i++) {
			char c = script.charAt(i);

			if (inQuotes && c == '\\' && i + 1 < script.length()) {
				current.append(c).append(script.charAt(i + 1));
				i++;
				continue;
			}

			if (c == '"' || c == '\'') {
				if (!inQuotes) {
					inQuotes = true;
					quoteChar = c;
				} else if (c == quoteChar) {
					inQuotes = false;
					quoteChar = 0;
				}
				current.append(c);
				continue;
			}

			if (c == '\n' && !inQuotes) {
				commands.add(current.toString());
				current.setLength(0);
				continue;
			}

			current.append(c);
		}

		commands.add(current.toString());
		return commands.toArray(new String[0]);
	}

	/**
	 * Parse command string, properly handling quoted arguments
	 *
	 * @param command The command string to parse
	 * @return Array of parsed arguments
	 */
	private String[] parseCommand(String command) {
		java.util.List<String> parts = new java.util.ArrayList<>();
		StringBuilder current = new StringBuilder();
		boolean inQuotes = false;
		char quoteChar = 0;
		// Tracks if we just closed a quoted token (so we can preserve empty "" args)
		boolean justClosedQuotedToken = false;

		for (int i = 0; i < command.length(); i++) {
			char c = command.charAt(i);

			if (!inQuotes) {
				if (c == '"' || c == '\'') {
					inQuotes = true;
					quoteChar = c;
				} else if (Character.isWhitespace(c)) {
					if (current.length() > 0 || justClosedQuotedToken) {
						parts.add(current.toString());
						current.setLength(0);
						justClosedQuotedToken = false;
					}
				} else {
					current.append(c);
				}
			} else {
				// Escape sequences are kept verbatim so unescapeString() can resolve them
				// later. Critically, this stops \" (very common inside patched code) from
				// prematurely closing the quoted argument.
				if (c == '\\' && i + 1 < command.length()) {
					current.append(c).append(command.charAt(i + 1));
					i++;
				} else if (c == quoteChar) {
					inQuotes = false;
					quoteChar = 0;
					// We just closed a quoted token; mark it so we add it even if empty when we
					// hit whitespace or the end of the string. Do not add immediately to allow
					// concatenation like "foo"bar -> foobar
					justClosedQuotedToken = true;
				} else {
					current.append(c);
				}
			}
		}

		if (current.length() > 0 || justClosedQuotedToken) {
			parts.add(current.toString());
		}

		String[] result = parts.toArray(new String[0]);

		// Debug output for complex terminal names
		if (result.length > 0 && result[0].equals("getid") && result.length >= 3) {
//			System.out.println("Parsed getid command:");
//			System.out.println("  Node: " + result[1]);
//			System.out.println("  Terminal Label: " + result[2]);
		}

		return result;
	}

	private String showHelp(String[] args) {
		if (args.length == 0) {
			StringBuilder help = new StringBuilder();
			help.append("=== MagicHand NodeGraph Navigator CLI ===\n");
			help.append("Available commands:\n");
			help.append("  help [command]     - Show this help or specific command help\n");
			help.append("  select <type> <criteria> - Select nodes/terminals\n");
			help.append("  find <type> <criteria>   - Find nodes/terminals without selecting\n");
			help.append("  list <type>              - List all nodes/terminals\n");
			help.append(
					"  goto <target>            - Move to specific node/terminal/OmniDisplay (waits for hand to reach target)\n");
			help.append("  connect <from> <to>      - Connect terminals\n");
			help.append("  disconnect <terminal>    - Disconnect terminal\n");
			help.append("  delete <target>          - Delete selected nodes\n");
			help.append("  clear [type]             - Clear selections\n");
			help.append("  info [target]            - Show information\n");
			help.append("  refresh                  - Refresh navigator indexes\n");
			help.append("  create <node_type> [parent_id] - Create a new node with optional parent positioning\n");
			help.append("  createinput <type> <label>      - Create a ModuleInputNode with type and label\n");
			help.append("  createoutput <type> <label>     - Create a ModuleOutputNode with type and label\n");
			help.append("  createmodule <file_path> [spawn] - Import a .neu file (or submodule:<name>) as a ModuleNode\n");
			help.append("  setmoduletype <node> <type>     - Change the type of a Module Input/Output node\n");
			help.append("  setmodulelabel <node> <label>   - Change the label of a Module Input/Output node\n");
			help.append("  setoptions <terminal> <options> - Set the editable options of a Select-typed terminal\n");
			help.append("  set <terminal> <value>   - Set value on terminal\n");
			help.append(
					"  patch \"search\" \"replace\" [all|first|<n>] - Find/replace within current target's string value\n");
			help.append("  append <value>           - Append text to the end of current target's string value\n");
			help.append("  get <terminal>           - Get value from terminal\n");
			help.append("  getid <node> \"terminal_label\" - Get terminal ID by node and label\n");
			help.append("  pick <@result_index> <item_index> - Select item from previous command result\n");
			help.append("\nIMPORTANT: MagicHand Positioning Rule:\n");
			help.append("  The MagicHand must be positioned within the bounds of a display\n");
			help.append("  to make changes to it. Use 'goto <target>' to position the hand\n");
			help.append("  before using commands that modify displays (set, connect, etc.).\n");
			help.append("  The 'goto' command will wait for the hand to animate to the target\n");
			help.append("  before executing the next command in a sequence.\n");
			help.append("\nCommand Sequences:\n");
			help.append("  Use executeCommandSequence(String[] commands) to run multiple commands\n");
			help.append("  Use executeNewlineSequence(String sequence) to run newline-delimited commands\n");
			help.append("  Use executeScript(String script) to run commands from text\n");
			help.append("  Use executeScriptFromFile(String filePath) to run from file\n");
			help.append("  Scripts support comments (lines starting with #)\n");
			help.append("  Use @# to reference results from previous commands (e.g., @0, @1)\n");
			help.append("  Objects (nodes/terminals) are automatically converted to IDs when used in ID contexts\n");
			help.append("\nQuoted Arguments:\n");
			help.append("  Use quotes for arguments with spaces: select node bytitle \"My Node Title\"\n");
			help.append("  Both single (') and double (\") quotes are supported\n");
			help.append("\nType 'help <command>' for detailed usage.");
			return help.toString();
		} else {
			return showCommandHelp(args[0]);
		}
	}

	private String showCommandHelp(String command) {
		StringBuilder help = new StringBuilder();
		switch (command.toLowerCase()) {
		case "select":
			help.append("=== SELECT Command ===\n");
			help.append("Usage: select <type> <criteria>\n");
			help.append("Types: node, terminal\n");
			help.append("Node criteria:\n");
			help.append("    byid <id>              - Select by object ID");
			if (isNeuGraph) {
				help.append(" (Loom Node ID)");
			}
			help.append("\n");
			help.append("    bytitle <title>        - Select by exact title\n");
			help.append("    bypattern <regex>      - Select by title pattern\n");
			help.append("    bytype <class>         - Select by class type\n");
			help.append("    connected <node> [ancestors|descendants] - Select connected nodes\n");
			help.append("Terminal criteria:\n");
			help.append("    byid <id>              - Select by object ID\n");
			help.append("    bylabel <label>        - Select by exact label\n");
			help.append("    bypattern <regex>      - Select by label pattern\n");
			help.append("    bytype <input|output>  - Select by type\n");
			help.append("    connected <terminal>   - Select connected terminals\n");
			help.append("\nExamples:\n");
			help.append("    select node bytitle \"My Node Title\"\n");
			help.append("    select terminal bylabel \"Input Data\"\n");
			help.append("    select terminal bylabel \"13.(UpscaleModelLoader): model_name\"\n");
			help.append("    select node bypattern \"Image.*\"");
			break;
		case "find":
			help.append("=== FIND Command ===\n");
			help.append("Usage: find <type> <criteria>\n");
			help.append("Finds nodes/terminals without changing selection state.\n");
			help.append("\nTypes: node, terminal\n");
			help.append("Node criteria:\n");
			help.append("    bytitle <title>        - Find by exact title\n");
			help.append("    bypattern <regex>      - Find by title pattern\n");
			help.append("    bytype <class>         - Find by class type\n");
			help.append("Terminal criteria:\n");
			help.append("    bylabel <label>        - Find by exact label\n");
			help.append("    bypattern <regex>      - Find by label pattern\n");
			help.append("    bytype <input|output>  - Find by type\n");
			help.append("\nExamples:\n");
			help.append("    find node bytitle \"My Node Title\"\n");
			help.append("    find terminal bylabel \"Output Data\"\n");
			help.append("    find terminal bylabel \"13.(UpscaleModelLoader): model_name\"\n");
			help.append("    find node bypattern \"Image.*\"\n");
			help.append("    find terminal bytype input");
			break;
		case "list":
			help.append("=== LIST Command ===\n");
			help.append("Usage: list <type>\n");
			help.append("Types:\n");
			help.append("    nodes        - List all nodes\n");
			help.append("    terminals    - List all terminals\n");
			help.append("    selected     - List selected nodes and terminals\n");
			help.append("    connected    - List connected terminals\n");
			help.append("    disconnected - List disconnected terminals");
			break;
		case "goto":
			help.append("=== GOTO Command ===\n");
			help.append("Usage: goto <target>\n");
			help.append("Targets:\n");
			help.append("    lastnode     - Go to last selected node\n");
			help.append("    lastterminal - Go to last selected terminal\n");
			help.append("    selected     - Go to last selected node or terminal\n");
			help.append("    lastselected - Go to last selected node (alias for lastnode)\n");
			help.append("    <node_id>    - Go to specific node by ID\n");
			help.append("    <terminal_id> - Go to terminal's OmniDisplay (if available) or terminal\n");
			help.append("    <node_object> - Go to node object (auto-converted to ID)\n");
			help.append("    <terminal_object> - Go to terminal's OmniDisplay (auto-converted to ID)");
			break;
		case "connect":
			help.append("=== CONNECT Command ===\n");
			help.append("Usage: connect <from> <to>\n");
			help.append("Connects two terminals by their object IDs or terminal objects.\n");
			help.append("Note: MagicHand must be positioned within the terminals' bounds to connect them.\n");
			help.append("Examples:\n");
			help.append("    goto <from_id>  # Position hand at source terminal\n");
			help.append("    connect 123 456\n");
			help.append("    connect @0 @1\n");
			help.append("    connect <terminal_object> <terminal_object>");
			break;
		case "disconnect":
			help.append("=== DISCONNECT Command ===\n");
			help.append("Usage: disconnect <node> \"<label>\" | disconnect <from_node> \"<output>\" <to_node> \"<input>\""
					+ " | disconnect <terminal>\n");
			help.append("Removes the links on a node's input or output, the one link between two terminals, or the "
					+ "links on a terminal ID.\n");
			help.append("Examples:\n");
			help.append("    disconnect @sum \"a\"\n");
			help.append("    disconnect @a \"output\" @sum \"a\"\n");
			help.append("    disconnect 123");
			break;
		case "delete":
			help.append("=== DELETE Command ===\n");
			help.append("Usage: delete <node> | delete selected\n");
			help.append("Deletes the given node(s), or all currently selected nodes.\n");
			help.append("Examples:\n");
			help.append("    delete @sum\n");
			help.append("    delete selected");
			break;
		case "clear":
			help.append("=== CLEAR Command ===\n");
			help.append("Usage: clear [nodes|terminals|all]\n");
			help.append("Clears selections. Default: all\n");
			help.append("Examples:\n");
			help.append("    clear all\n");
			help.append("    clear nodes\n");
			help.append("    clear terminals");
			break;
		case "info":
			help.append("=== INFO Command ===\n");
			help.append("Usage: info [target]\n");
			help.append("Shows information about selection or specific target.\n");
			help.append("Examples:\n");
			help.append("    info\n");
			help.append("    info 123");
			break;
		case "refresh":
			help.append("=== REFRESH Command ===\n");
			help.append("Usage: refresh\n");
			help.append("Refreshes navigator indexes after graph changes.\n");
			help.append("Examples:\n");
			help.append("    refresh");
			break;
		case "create":
			help.append("=== CREATE Command ===\n");
			help.append("Usage: create <node_type> [parent_id]\n");
			help.append("Creates a new node of the specified type.\n");
			help.append("If parent_id is provided, positions the new node 750 pixels to the right\n");
			help.append("of the parent with a random Y offset.\n");
			help.append("Examples:\n");
			help.append("    create AdditionNode\n");
			help.append("    create MultiplicationNode 123\n");
			help.append("    create ImageLoaderNode @0\n");
			break;
		case "createinput":
			help.append("=== CREATEINPUT Command ===\n");
			help.append("Usage: createinput <type> <label>\n");
			help.append("Creates a ModuleInputNode with the specified type and label.\n");
			help.append("Examples:\n");
			help.append("    createinput Text prompt\n");
			help.append("    createinput Number \"input value\"\n");
			break;
		case "setoptions":
			help.append("=== SETOPTIONS Command ===\n");
			help.append("Usage: setoptions <terminal_id> \"<options>\"\n");
			help.append("Sets the dropdown choices of a Select terminal, usually the \"value\" input of a\n");
			help.append("Select ModuleInputNode. <options> is either a fixed list, one per line (\\n),\n");
			help.append("or one dynamic source resolved when the dropdown is shown:\n");
			help.append("    #{<folder>}        ComfyUI models in a models folder (checkpoints, loras, vae, ...)\n");
			help.append("    #{<folder>/<sub>}  only models under that subfolder\n");
			help.append("    #{model-folder}    use the terminal's own label as the models folder\n");
			help.append("    @{models}          models installed in Ollama (alias @{ollama-models})\n");
			help.append("    @{local-models}    every local model, across Ollama, LM Studio and llama.cpp\n");
			help.append("    ${VAR}/<dir>       file names in a directory; ${VAR}/$VAR expand from the environment\n");
			help.append("Examples:\n");
			help.append("    setoptions 42 \"fast\\nbalanced\\nbest\"\n");
			help.append("    setoptions 42 \"#{checkpoints}\"\n");
			help.append("    setoptions 42 \"#{loras/flux}\"\n");
			help.append("    setoptions 42 \"@{models}\"\n");
			help.append("    setoptions 42 \"${HOME}/Pictures/styles\"\n");
			break;
		case "createoutput":
			help.append("=== CREATEOUTPUT Command ===\n");
			help.append("Usage: createoutput <type> <label>\n");
			help.append("Creates a ModuleOutputNode with the specified type and label.\n");
			help.append("Examples:\n");
			help.append("    createoutput Text result\n");
			help.append("    createoutput Number \"output value\"\n");
			break;
		case "createmodule":
			help.append("=== CREATEMODULE Command ===\n");
			help.append("Usage: createmodule <file_path> [spawn]\n");
			help.append("Imports a .neu file as a ModuleNode in the current graph.\n");
			help.append("With 'spawn' it adds a SpawnModuleNode instead: every run starts a new copy of the\n");
			help.append("module that keeps its UI until the graph stops, so a button can add a row per click.\n");
			help.append("Path resolution:\n");
			help.append("    - submodule:<name> is one of this graph's submodules (see list_submodules).\n");
			help.append("    - Absolute paths are used as-is.\n");
			help.append("    - Relative paths are tried against the working directory first,\n");
			help.append("      then against the local projects/ folder.\n");
			help.append("    - The .neu extension is optional and is auto-appended when missing.\n");
			help.append("Examples:\n");
			help.append("    createmodule \"klein-edit\"               # -> projects/klein-edit.neu\n");
			help.append("    createmodule \"util/brightnessadjust\"    # -> projects/util/brightnessadjust.neu\n");
			help.append("    createmodule \"projects/MyModule.neu\"\n");
			help.append("    createmodule \"C:/path/to/module.neu\"\n");
			help.append("    createmodule \"submodule:todo-row\" spawn\n");
			break;
		case "set":
			help.append("=== SET Command ===\n");
			help.append("Usage: set <terminal> <value> OR set <node> \"terminal_label\" <value>\n");
			help.append(
					"Sets a value on a terminal by its object ID/object or by node ID/object and terminal label.\n");
			help.append("Note: MagicHand must be positioned within the terminal's bounds to modify it.\n");
			help.append("Examples:\n");
			help.append("    goto <terminal_id>  # Position hand first\n");
			help.append("    set 123 \"Hello World\"\n");
			help.append("    set 456 \"Input Data\" \"New Value\"\n");
			help.append("    set @0 \"New Value\"\n");
			help.append("    set <terminal_object> \"New Value\"");
			break;
		case "patch":
			help.append("=== PATCH Command ===\n");
			help.append("Usage: patch \"search\" \"replace\" [all|first|<n>]\n");
			help.append("Performs a find/replace on the current target's string value.\n");
			help.append("By default every occurrence is replaced; pass 'first' or a count to limit it.\n");
			help.append("The hand moves onto the target automatically if it is not already there.\n");
			help.append("Matching is literal first, then retried ignoring line-ending, trailing-whitespace,\n");
			help.append("indentation and whitespace-run differences.\n");
			help.append("If the search text is not found the command FAILS with 'Error: patch failed - ...'\n");
			help.append("and names the closest line, so re-read the value with 'get' and retry verbatim.\n");
			help.append("If the replacement is already present the command is a no-op (not an error).\n");
			help.append("Supports escape sequences: \\n, \\t, \\\". Escaped quotes inside the payload are safe.\n");
			help.append("Examples:\n");
			help.append("    goto <terminal_id>\n");
			help.append("    patch \"old snippet\" \"new snippet\"\n");
			help.append("    patch \"line1\\nline2\" \"line1\\nupdated\"\n");
			help.append("    patch \"count\" \"total\" first\n");
			help.append("    patch \"\\\"version\\\":\\\"1.0.0\\\"\" \"\\\"version\\\":\\\"1.1.0\\\"\"");
			break;
		case "append":
			help.append("=== APPEND Command ===\n");
			help.append("Usage: append <value>\n");
			help.append("Appends text to the end of the current target's string value.\n");
			help.append(
					"Note: MagicHand must be hovering over a modifiable display (or an OmniDisplay for terminals).\n");
			help.append("Supports escape sequences: \\n, \\t, \\\".\n");
			help.append("Examples:\n");
			help.append("    goto <terminal_id>\n");
			help.append("    append \"\n-- END --\"\n");
			help.append("    append \"\n\n// TODO: more\"\n");
			break;
		case "get":
			help.append("=== GET Command ===\n");
			help.append("Usage: get <terminal> OR get <node> \"terminal_label\"\n");
			help.append(
					"Gets a value from a terminal by its object ID/object or by node ID/object and terminal label.\n");
			help.append("Examples:\n");
			help.append("    get 123\n");
			help.append("    get 456 \"Input Data\"\n");
			help.append("    get @0\n");
			help.append("    get <terminal_object>");
			break;
		case "getid":
			help.append("=== GETID Command ===\n");
			help.append("Usage: getid <node> \"terminal_label\"\n");
			help.append("Gets the terminal ID for a specific terminal on a node.\n");
			help.append("Supports complex terminal names with special characters, spaces, and punctuation.\n");
			help.append("Examples:\n");
			help.append("    getid 456 \"Input Data\"\n");
			help.append("    getid 789 \"Output Result\"\n");
			help.append("    getid 1082720857 \"13.(UpscaleModelLoader): model_name\"\n");
			help.append("    getid @0 \"input\"\n");
			help.append("    getid <node_object> \"terminal_label\"\n");
			help.append("\nNote: Complex terminal names with parentheses, colons, and spaces are fully supported.\n");
			help.append("Use quotes around terminal labels that contain spaces or special characters.\n");
			break;
		case "pick":
			help.append("=== PICK Command ===\n");
			help.append(
					"Usage: pick <@result_index> <item_index> OR pick <@result_index> <array_index> <item_index>\n");
			help.append("Selects a specific item from a list returned by a previous command.\n");
			help.append("\nFormat Guide:\n");
			help.append("    2-argument: pick @0 2     - For simple lists (list nodes, list terminals)\n");
			help.append("    3-argument: pick @0 0 2   - For array results (list selected)\n");
			help.append("\nExamples:\n");
			help.append("    list nodes\n");
			help.append("    pick @0 2    # Select the 3rd node from the list\n");
			help.append("    \n");
			help.append("    list selected\n");
			help.append("    pick @0 0 2  # Select the 3rd selected node\n");
			help.append("    pick @0 1 0  # Select the 1st selected terminal\n");
			help.append("    \n");
			help.append("    pick @0 -1   # Select last item from any list\n");
			break;
		case "sequence":
			help.append("=== Command Sequences ===\n");
			help.append("Usage: executeCommandSequence(String[] commands) or executeScript(String script)\n");
			help.append("Execute multiple commands with result access using @# syntax.\n");
			help.append("\nResult References:\n");
			help.append("    Use @0, @1, @2, etc. to reference results from previous commands\n");
			help.append("    @0 refers to the result of the first command in the sequence\n");
			help.append("    @1 refers to the result of the second command, and so on\n");
			help.append("    Objects (nodes/terminals) are automatically converted to IDs when used in ID contexts\n");
			help.append("\nExamples:\n");
			help.append("    get 39453 \"input\"\n");
			help.append("    set 34211 \"output\" @0\n");
			help.append("    This sets the output terminal to the value from the input terminal\n");
			help.append("\n    list nodes\n");
			help.append("    goto @0  # @0 is a node object, automatically converted to ID\n");
			help.append("    list terminals\n");
			help.append("    connect @0 @1  # @0 and @1 are terminal objects, converted to IDs");
			break;
		default:
			return "Unknown command: " + command;
		}
		return help.toString();
	}

	private Object handleSelect(Object[] args) {
		// System.out.println("Select: " + Arrays.toString(args));

		if (args.length < 2) {
			return "Usage: select <type> <criteria>";
		}

		String type = args[0].toString().toLowerCase();
		String criteria = args[1].toString().toLowerCase();
		switch (type) {
		case "node":
			return handleNodeSelect(criteria, args);
		case "terminal":
			return handleTerminalSelect(criteria, args);
		default:
			return "Invalid type. Use 'node' or 'terminal'";
		}
	}

	private Object handleNodeSelect(String criteria, Object[] args) {
		switch (criteria) {
		case "byid":
			if (args.length < 3) {
				return "Usage: select node byid <id>";
			}
			try {
				int id = Integer.parseInt(args[2].toString());
				if (isNeuGraph) {
					// Use Loom Node ID for NeuGraph
					com.loom.graph.Node loomNode = neuGraph.graph.findNode(id);
					if (loomNode != null) {
						// Find corresponding NeuNode
						for (Node node : nodeGraph.nodes) {
							if (node instanceof NeuNode) {
								NeuNode neuNode = (NeuNode) node;
								if (neuNode.getNode().getID() == id) {
									selectNodeWithSelectionBox(neuNode);
									gotoDisplay(neuNode);
									return neuNode;
								}
							}
						}
					}
					return "Node not found with Loom ID: " + id;
				} else {
					// Use hash code for regular NodeGraph
					if (navigator.selectNodeById(id)) {
						Node selectedNode = navigator.getLastSelectedNode();
						selectNodeWithSelectionBox(selectedNode);
						return selectedNode;
					} else {
						return "Node not found with ID: " + id;
					}
				}
			} catch (NumberFormatException e) {
				return "Invalid ID: " + args[2].toString();
			}
		case "bytitle":
			if (args.length < 3) {
				return "Usage: select node bytitle <title>";
			}
			String title = args[2].toString();
			int count = 0;
			if (isNeuGraph) {
				String search = title.trim().toLowerCase();
				for (Node node : nodeGraph.nodes) {
					if (node instanceof NeuNode) {
						NeuNode neuNode = (NeuNode) node;
						boolean matched = false;
						// Check NeuNode's own title (case-insensitive)
						if (neuNode.getTitle() != null && neuNode.getTitle().trim().toLowerCase().equals(search)) {
							matched = true;
						}
						// Check Loom node's 'title' or 'label' property (case-insensitive)
						com.loom.graph.Node loomNode = neuNode.getNode();
						if (loomNode != null && loomNode.properties != null) {
							if (loomNode.properties.has("title")
									&& loomNode.properties.getString("title").trim().toLowerCase().equals(search)) {
								matched = true;
							}
							if (loomNode.properties.has("label")
									&& loomNode.properties.getString("label").trim().toLowerCase().equals(search)) {
								matched = true;
							}
						}
						if (matched) {
							selectNodeWithSelectionBox(neuNode);
							count++;
						}
					}
				}
				return count;
			} else {
				count = navigator.selectNodesByTitle(title);
				// Update selection box with all selected nodes
				selectNodesWithSelectionBox(navigator.getSelectedNodes().stream().toList());
				return count;
			}
		case "bypattern":
			if (args.length < 3) {
				return "Usage: select node bypattern <regex>";
			}
			String pattern = args[2].toString();
			count = navigator.selectNodesByTitlePattern(pattern);
			// Update selection box with all selected nodes
			selectNodesWithSelectionBox(navigator.getSelectedNodes().stream().toList());
			return count;
		case "bytype":
			if (args.length < 3) {
				return "Usage: select node bytype <class_name>";
			}
			try {
				Class<?> nodeClass = Class.forName(args[2].toString());
				count = navigator.selectNodesByType(nodeClass);
				// Update selection box with all selected nodes
				selectNodesWithSelectionBox(navigator.getSelectedNodes().stream().toList());
				return count;
			} catch (ClassNotFoundException e) {
				return "Class not found: " + args[2].toString();
			}
		case "connected":
			if (args.length < 3) {
				return "Usage: select node connected <node_id> [ancestors|descendants]";
			}
			try {
				int nodeId = Integer.parseInt(args[2].toString());
				Node node = null;

				if (isNeuGraph) {
					// Find node by Loom ID
					com.loom.graph.Node loomNode = neuGraph.graph.findNode(nodeId);
					if (loomNode != null) {
						for (Node n : nodeGraph.nodes) {
							if (n instanceof NeuNode) {
								NeuNode neuNode = (NeuNode) n;
								if (neuNode.getNode().getID() == nodeId) {
									node = neuNode;
									break;
								}
							}
						}
					}
				} else {
					node = navigator.findNodeById(nodeId);
				}

				if (node == null) {
					return "Node not found with ID: " + nodeId;
				}
				boolean ancestors = args.length > 3 && args[3].toString().equals("ancestors");
				boolean descendants = args.length > 3 && args[3].toString().equals("descendants");
				if (!ancestors && !descendants) {
					ancestors = true;
					descendants = true;
				}
				count = navigator.selectConnectedNodes(node, ancestors, descendants);
				// Update selection box with all selected nodes
				selectNodesWithSelectionBox(navigator.getSelectedNodes().stream().toList());
				return count;
			} catch (NumberFormatException e) {
				return "Invalid node ID: " + args[2].toString();
			}
		default:
			return "Invalid node selection criteria. Use: byid, bytitle, bypattern, bytype, connected";
		}
	}

	private Object handleTerminalSelect(String criteria, Object[] args) {
		switch (criteria) {
		case "byid":
			if (args.length < 3) {
				return "Usage: select terminal byid <id>";
			}
			try {
				int id = Integer.parseInt(args[2].toString());
				if (navigator.selectTerminalById(id)) {
					Port selectedTerminal = navigator.getLastSelectedTerminal();
					selectTerminalWithSelectionBox(selectedTerminal);
					return selectedTerminal;
				} else {
					return "Terminal not found with ID: " + id;
				}
			} catch (NumberFormatException e) {
				return "Invalid ID: " + args[2].toString();
			}
		case "bylabel":
			if (args.length < 3) {
				return "Usage: select terminal bylabel <label>";
			}
			String label = args[2].toString();
			// System.out.println("select terminal bylabel - Label: '" + label + "'");
			int count = navigator.selectTerminalsByLabel(label);
			// System.out.println("Found " + count + " terminals with label '" + label +
			// "'");
			// Update selection box with all selected terminals
			selectTerminalsWithSelectionBox(navigator.getSelectedTerminals().stream().toList());
			return count;
		case "bypattern":
			if (args.length < 3) {
				return "Usage: select terminal bypattern <regex>";
			}
			String pattern = args[2].toString();
			count = navigator.selectTerminalsByLabelPattern(pattern);
			// Update selection box with all selected terminals
			selectTerminalsWithSelectionBox(navigator.getSelectedTerminals().stream().toList());
			return count;
		case "bytype":
			if (args.length < 3) {
				return "Usage: select terminal bytype <input|output>";
			}
			boolean isInput = args[2].toString().equalsIgnoreCase("input");
			if (!isInput && !args[2].toString().equalsIgnoreCase("output")) {
				return "Invalid type. Use 'input' or 'output'";
			}
			count = navigator.selectTerminalsByType(isInput);
			// Update selection box with all selected terminals
			selectTerminalsWithSelectionBox(navigator.getSelectedTerminals().stream().toList());
			return count;
		case "connected":
			if (args.length < 3) {
				return "Usage: select terminal connected <terminal_id>";
			}
			try {
				int terminalId = Integer.parseInt(args[2].toString());
				Port terminal = navigator.findTerminalById(terminalId);
				if (terminal == null) {
					return "Terminal not found with ID: " + terminalId;
				}
				count = navigator.selectConnectedTerminals(terminal);
				// Update selection box with all selected terminals
				selectTerminalsWithSelectionBox(navigator.getSelectedTerminals().stream().toList());
				return count;
			} catch (NumberFormatException e) {
				return "Invalid terminal ID: " + args[2].toString();
			}
		default:
			return "Invalid terminal selection criteria. Use: byid, bylabel, bypattern, bytype, connected";
		}
	}

	private Object handleFind(String[] args) {
		if (args.length < 2) {
			return "Usage: find <type> <criteria>";
		}

		String type = args[0].toLowerCase();
		String criteria = args[1].toLowerCase();

		switch (type) {
		case "node":
			return handleNodeFind(criteria, args);
		case "terminal":
			return handleTerminalFind(criteria, args);
		default:
			return "Invalid type. Use 'node' or 'terminal'";
		}
	}

	private Object handleNodeFind(String criteria, String[] args) {
		List<Node> results = null;
		switch (criteria) {
		case "bytitle":
			if (args.length < 3) {
				return "Usage: find node bytitle <title>";
			}
			results = navigator.findNodesByTitle(args[2]);
			break;
		case "bypattern":
			if (args.length < 3) {
				return "Usage: find node bypattern <regex>";
			}
			results = navigator.findNodesByTitlePattern(args[2]);
			break;
		case "bytype":
			if (args.length < 3) {
				return "Usage: find node bytype <class_name>";
			}
			try {
				Class<?> nodeClass = Class.forName(args[2]);
				results = navigator.findNodesByType(nodeClass);
			} catch (ClassNotFoundException e) {
				return "Class not found: " + args[2];
			}
			break;
		default:
			return "Invalid find criteria. Use: bytitle, bypattern, bytype";
		}

		return results != null ? results : "No results found";
	}

	private Object handleTerminalFind(String criteria, String[] args) {
		List<Port> results = null;
		switch (criteria) {
		case "bylabel":
			if (args.length < 3) {
				return "Usage: find terminal bylabel <label>";
			}
			// System.out.println("find terminal bylabel - Label: '" + args[2] + "'");
			results = navigator.findTerminalsByLabel(args[2]);
			// System.out.println(
			// "Found " + (results != null ? results.size() : 0) + " terminals with label '"
			// + args[2] + "'");
			break;
		case "bypattern":
			if (args.length < 3) {
				return "Usage: find terminal bypattern <regex>";
			}
			results = navigator.findTerminalsByLabelPattern(args[2]);
			break;
		case "bytype":
			if (args.length < 3) {
				return "Usage: find terminal bytype <input|output>";
			}
			boolean isInput = args[2].equalsIgnoreCase("input");
			if (!isInput && !args[2].equalsIgnoreCase("output")) {
				return "Invalid type. Use 'input' or 'output'";
			}
			results = navigator.findTerminalsByType(isInput);
			break;
		default:
			return "Invalid find criteria. Use: bylabel, bypattern, bytype";
		}

		return results != null ? results : "No results found";
	}

	private Object handleList(String[] args) {
		if (args.length == 0) {
			return "Usage: list <type>\nTypes: nodes, terminals, selected, connected, disconnected";
		}

		String type = args[0].toLowerCase();
		switch (type) {
		case "nodes":
			List<Node> nodes = navigator.getAllNodes();
			return nodes;
		case "terminals":
			List<Port> terminals = navigator.getAllTerminals();
			return terminals;
		case "selected":
			Set<Node> selectedNodes = navigator.getSelectedNodes();
			Set<Port> selectedTerminals = navigator.getSelectedTerminals();
			return new Object[] { selectedNodes, selectedTerminals };
		case "connected":
			List<Port> connected = navigator.getAllConnectedTerminals();
			return connected;
		case "disconnected":
			List<Port> disconnected = navigator.getAllDisconnectedTerminals();
			return disconnected;
		default:
			return "Invalid list type. Use: nodes, terminals, selected, connected, disconnected";
		}
	}

	private Object handleGoto(Object[] args) {
		if (args.length == 0) {
			return "Usage: goto <target>\nTargets: lastnode, lastterminal, selected, lastselected, <node_id>, <terminal_id>";
		}
		// System.out.println("args: " + args.length + ": " + Arrays.toString(args));
		Object target = args[0];
		Object gotoTarget = null;
		Object gotoResult = null;

		// Handle string targets (keywords)
		if (target instanceof String) {
			String targetStr = ((String) target).toLowerCase();
			switch (targetStr) {
			case "lastnode":
			case "lastselected":
				Node lastNode = navigator.getLastSelectedNode();
				if (lastNode != null) {
					gotoDisplay(lastNode);
					gotoTarget = lastNode;
					gotoResult = lastNode;
				} else {
					return "No last selected node";
				}
				break;
			case "terminal":
				// System.out.println(":" + args[2].getClass());
				Port terminal = navigator.findTerminalById(Integer.parseInt(args[2].toString()));
				if (terminal != null) {
					// For terminals, we want to go to the OmniDisplay if it exists
//					if (terminal.omni != null) {
//						gotoDisplay(terminal.omni);
//						gotoTarget = terminal.omni;
//						gotoResult = terminal.omni;
//					} else {
					gotoPort(terminal);
					gotoTarget = terminal;
					gotoResult = terminal;
//					}
				} else {
					return "No node or terminal found with ID: " + args[2] + ":" + args[2].getClass();
				}
				break;
			case "lastterminal":

				Port lastTerminal = navigator.getLastSelectedTerminal();
				if (lastTerminal != null) {
					gotoPort(lastTerminal);
					gotoTarget = lastTerminal;
					gotoResult = lastTerminal;
				} else {
					return "No last selected terminal";
				}
				break;
			case "selected":
				// Try to go to the last selected node first, then terminal
				Node selectedNode = navigator.getLastSelectedNode();
				if (selectedNode != null) {
					gotoDisplay(selectedNode);
					gotoTarget = selectedNode;
					gotoResult = selectedNode;
				} else {
					Port selectedTerminal = navigator.getLastSelectedTerminal();
					if (selectedTerminal != null) {
						gotoPort(selectedTerminal);
						gotoTarget = selectedTerminal;
						gotoResult = selectedTerminal;
					} else {
						return "No selected node or terminal";
					}
				}
				break;

			default:
				return "Invalid target: " + targetStr;
			}
		}
		// Handle integer targets (IDs)
		else if (target instanceof Integer) {
			int id = (Integer) target;
			Node node = null;

			if (isNeuGraph) {
				// Find node by Loom ID
				com.loom.graph.Node loomNode = neuGraph.graph.findNode(id);
				if (loomNode != null) {
					for (Node n : nodeGraph.nodes) {
						if (n instanceof NeuNode) {
							NeuNode neuNode = (NeuNode) n;
							if (neuNode.getNode() == loomNode) {
								node = neuNode;
								break;
							}
						}
					}
				}
			} else {
				node = navigator.findNodeById(id);
			}

			if (node != null) {
				gotoDisplay(node);
				gotoTarget = node;
				gotoResult = node;
			} else {
				Port terminal = navigator.findTerminalById(id);
				if (terminal != null) {
					// For terminals, we want to go to the OmniDisplay if it exists

					gotoPort(terminal);
					gotoTarget = terminal;
					gotoResult = terminal;

				} else {
					return "No node or terminal found with ID: " + id;
				}
			}
		}
		// Handle object targets (Node or Port)
		else if (target instanceof Node) {
			Node node = (Node) target;
			gotoDisplay(node);
			gotoTarget = node;
			gotoResult = node;
		} else if (target instanceof Port) {
			Port terminal = (Port) target;
			gotoPort(terminal);
			gotoTarget = terminal;
			gotoResult = terminal;
		} else {
			return "Invalid target type: " + target.getClass().getSimpleName();
		}

		// Wait for the hand to reach the target (teleport after timeout)
		if (gotoTarget != null) {
			waitUntilAtCurrentTargetOrTeleport(TELEPORT_TIMEOUT_MS);

		}
		return gotoResult;
	}

	private Object handleConnect(Object[] args) {
//		System.out.println("Connect: " + Arrays.toString(args));
		if (args.length == 4) {
			// connect <from_node> "<output label>" <to_node> "<input label>"
			Object from = terminalOnNode(args[0], args[1], false);
			if (!(from instanceof Port)) {
				return from;
			}
			Object to = terminalOnNode(args[2], args[3], true);
			if (!(to instanceof Port)) {
				return to;
			}
			return connectWithHand((Port) from, (Port) to);
		}
		if (args.length != 2) {
			return "Error: Usage: connect <from_terminal> <to_terminal>, or connect <from_node> \"<output label>\" "
					+ "<to_node> \"<input label>\"";
		}
		int fromId = extractIdFromArg(args[0]);
		int toId = extractIdFromArg(args[1]);
		if (fromId == -1) {
			return "Error: Invalid source terminal: " + args[0];
		}
		if (toId == -1) {
			return "Error: Invalid target terminal: " + args[1];
		}
		Port fromTerminal = navigator.findTerminalById(fromId);
		Port toTerminal = navigator.findTerminalById(toId);
		if (fromTerminal == null) {
			return "Error: Source terminal not found with ID: " + fromId + nodeIdHint(fromId, false);
		}
		if (toTerminal == null) {
			return "Error: Target terminal not found with ID: " + toId + nodeIdHint(toId, true);
		}
		return connectWithHand(fromTerminal, toTerminal);
	}

	private Object connectWithHand(Port fromTerminal, Port toTerminal) {
		// Animate hand to 'from' terminal (teleport after timeout)
		gotoPort(fromTerminal);
		waitUntilAtCurrentTargetOrTeleport(TELEPORT_TIMEOUT_MS);
		// Start animated connection
		startConnectAnimation(fromTerminal, toTerminal, () -> {

		});
		// Wait for animation to finish or teleport to 'to' terminal after timeout
		waitUntilAtTargetOrTeleport(toTerminal.bounds.getCenter(), TELEPORT_TIMEOUT_MS);
		if (connectOnFinish != null) {
			connectOnFinish.run();
		}
		isConnecting = false;
		gotoPort(toTerminal);
//		System.out.println("COnnect finished.");
		// After animation, actually connect
		if (fromTerminal.isInput && !toTerminal.isInput) {
			toTerminal.setConnected(fromTerminal);
			return new Object[] { toTerminal, fromTerminal };
		} else if (!fromTerminal.isInput && toTerminal.isInput) {
			fromTerminal.setConnected(toTerminal);
			return new Object[] { fromTerminal, toTerminal };
		} else {
			return "Error: Cannot connect terminals of same type. Need one input and one output.";
		}

	}

	private Object handleDisconnect(Object[] args) {
		if (args.length == 0) {
			return "Usage: disconnect <terminal>, disconnect <node> \"<label>\", or disconnect <from_node> "
					+ "\"<output label>\" <to_node> \"<input label>\"";
		}
		if (args.length == 4) {
			// disconnect <from_node> "<output label>" <to_node> "<input label>": the input's link.
			Object from = terminalOnNode(args[0], args[1], false);
			if (!(from instanceof Port)) {
				return from;
			}
			Object to = terminalOnNode(args[2], args[3], true);
			if (!(to instanceof Port toPort)) {
				return to;
			}
			if (toPort.getConnected() == null) {
				return "Error: input '" + toPort.getLabel() + "' is not connected.";
			}
			toPort.disconnect();
			return toPort;
		}
		if (args.length == 2) {
			// disconnect <node> "<label>": every link on that input or output.
			int nodeId = extractIdFromArg(args[0]);
			Node node = nodeId == -1 ? null : guiNode(nodeId);
			if (node != null) {
				String label = removeQuotes(String.valueOf(args[1]));
				for (Port port : node.ports) {
					if (port.getLabel().equals(label)) {
						port.disconnect();
						return port;
					}
				}
				return "Error: node " + nodeId + " has no terminal '" + label + "'. " + terminalLabels(node);
			}
		}

		int terminalId = extractIdFromArg(args[0]);
		if (terminalId == -1) {
			return "Invalid terminal: " + args[0];
		}

		Port terminal = navigator.findTerminalById(terminalId);

		if (terminal == null) {
			Node node = guiNode(terminalId);
			return "Terminal not found with ID: " + terminalId + (node == null ? ""
					: " (it is a node: name the terminal, disconnect " + terminalId + " \"<label>\"). "
							+ terminalLabels(node));
		}

		terminal.disconnect();
		return terminal;
	}

	private Object handleDelete(String[] args) {
		if (args.length > 0 && !args[0].equals("selected")) {
			// delete <node> [<node> ...]: by ID or @name.
			List<Node> doomed = new ArrayList<>();
			for (String arg : args) {
				Node node = null;
				try {
					node = guiNode(Integer.parseInt(arg.trim()));
				} catch (NumberFormatException e) {
					// Not an ID.
				}
				if (node == null) {
					return "Error: '" + arg + "' is not a node in the graph. Usage: delete <node> or delete selected";
				}
				doomed.add(node);
			}
			for (Node node : doomed) {
				node.destroy();
			}
			navigator.refreshIndexes();
			return doomed.size();
		}
		if (args.length == 0) {
			return "Usage: delete <node> or delete selected";
		}

		Set<Node> selectedNodes = navigator.getSelectedNodes();
		if (selectedNodes.isEmpty()) {
			return "No nodes selected for deletion";
		}

		int count = selectedNodes.size();
		for (Node node : selectedNodes) {
			node.destroy();
		}

		navigator.clearNodeSelection();
		clearSelectionBox();
		navigator.refreshIndexes();
		return count;
	}

	private Object handleClear(String[] args) {
		String type = args.length > 0 ? args[0].toLowerCase() : "all";

		switch (type) {
		case "nodes":
			navigator.clearNodeSelection();
			clearSelectionBox();
			return true;
		case "terminals":
			navigator.clearTerminalSelection();
			clearSelectionBox();
			return true;
		case "all":
			navigator.clearSelection();
			clearSelectionBox();
			return true;
		default:
			return "Invalid clear type. Use: nodes, terminals, all";
		}
	}

	private Object handleInfo(Object[] args) {
		if (args.length == 0) {
			// Show general info
			StringBuilder sb = new StringBuilder();
			sb.append("=== NodeGraph Information ===\n");
			sb.append("Graph Type: ").append(isNeuGraph ? "NeuGraph (Loom)" : "NodeGraph").append("\n");
			sb.append("Total nodes: ").append(navigator.getAllNodes().size()).append("\n");
			sb.append("Total terminals: ").append(navigator.getAllTerminals().size()).append("\n");
			sb.append("Connected terminals: ").append(navigator.getAllConnectedTerminals().size()).append("\n");
			sb.append("Disconnected terminals: ").append(navigator.getAllDisconnectedTerminals().size()).append("\n");
			sb.append("Selected nodes: ").append(navigator.getSelectedNodeCount()).append("\n");
			sb.append("Selected terminals: ").append(navigator.getSelectedTerminalCount()).append("\n");

			Node lastNode = navigator.getLastSelectedNode();
			if (lastNode != null) {
				String nodeId = isNeuGraph && lastNode instanceof NeuNode
						? String.valueOf(((NeuNode) lastNode).getNode().getID())
						: String.valueOf(NodeGraphNavigator.getNodeId(lastNode));
				sb.append("Last selected node: ").append(lastNode.getTitle()).append(" (ID: ").append(nodeId)
						.append(")\n");
			}

			Port lastTerminal = navigator.getLastSelectedTerminal();
			if (lastTerminal != null) {
				sb.append("Last selected terminal: ").append(lastTerminal.getLabel()).append(" (ID: ")
						.append(NodeGraphNavigator.getTerminalId(lastTerminal)).append(")\n");
			}

			return sb.toString();
		} else {
			// Show specific target info
			int id = extractIdFromArg(args[0]);
			if (id == -1) {
				return "Invalid target: " + args[0];
			}

			Node node = null;

			if (isNeuGraph) {
				// Find node by Loom ID
				com.loom.graph.Node loomNode = neuGraph.graph.findNode(id);
				if (loomNode != null) {
					for (Node n : nodeGraph.nodes) {
						if (n instanceof NeuNode) {

							NeuNode neuNode = (NeuNode) n;
							if (neuNode.getNode().getID() == id) {
								node = neuNode;
								break;
							}
						}
					}
				}
			} else {
				node = navigator.findNodeById(id);
			}

			if (node != null) {
				return node;
			}

			Port terminal = navigator.findTerminalById(id);
			if (terminal != null) {
				return terminal;
			}

			return "No node or terminal found with ID: " + id;
		}
	}

	private Object handleRefresh(String[] args) {
		navigator.refreshIndexes();
		return true;
	}

	int creationIndex = 0;

	/**
	 * Handle creating a new node
	 * 
	 * @param args Command arguments: <node_type> [parent_id]
	 * @return Result of the operation
	 */

	/**
	 * The class name to create for a requested type: the type itself (with or
	 * without the Node suffix) when it exists, otherwise the one node type that
	 * has it as a search alias ("Multiply" creates Multiplication). Returns an
	 * error message when an alias fits several types.
	 */
	private static Object resolveNodeType(String nodeType) {
		for (String candidate : new String[] { nodeType, nodeType + "Node" }) {
			try {
				if (com.loom.NodeLoader.findNodeClass(candidate) != null) {
					return nodeType;
				}
			} catch (Exception | LinkageError e) {
				// Try the next spelling.
			}
		}
		String asked = nodeType.replace("com.loom.graph.nodes.", "");
		List<Class<?>> byAlias = com.loom.NodeLoader.findNodeClassesByAlias(asked);
		if (byAlias.size() == 1) {
			return byAlias.get(0).getName();
		}
		if (byAlias.size() > 1) {
			List<String> names = new ArrayList<>();
			byAlias.forEach(type -> names.add(type.getSimpleName().replaceAll("Node$", "")));
			return "Error: '" + asked + "' could mean " + String.join(", ", names) + ". Create one of those by name.";
		}
		return nodeType; // Let the loader report it as unknown.
	}

	private Object handleCreate(String[] args) {
		if (args.length < 1) {
			return "Usage: create <node_type> [parent_id]";
		}

		String nodeType = args[0];
		if (nodeType.startsWith("com.loom.graph.nodes.") == false) {
			nodeType = "com.loom.graph.nodes." + nodeType;
		}

		Vector2D position = new Vector2D(creationIndex * 500 + Math.random() * 800 - 400, Math.random() * 800 - 400); // Default
		// position
		creationIndex++;
		// If parent ID is provided, calculate position relative to parent
		if (args.length >= 2) {
			try {
				int parentId = extractIdFromArg(args[1]);
				if (parentId != -1) {
					Node parentNode = navigator.findNodeById(parentId);
					if (parentNode != null) {
						// Position 750 pixels to the right with random Y offset
						position.x = parentNode.bounds.position.x + 750;
						position.y = parentNode.bounds.position.y + (float) (Math.random() * 1000 - 500); // Random Y
																											// offset
																											// ±100
					} else {
						return "Parent node with ID " + parentId + " not found";
					}
					if (isNeuGraph) {

					}
				} else {
					return "Invalid parent ID: " + args[1];
				}
			} catch (Exception e) {
				return "Error parsing parent ID: " + e.getMessage();
			}
		}

		try {
			Node newNode = null;
			com.loom.graph.Node loomNode = null;
			if (isNeuGraph && neuGraph != null) {
				// Create Loom node

				if (nodeType.contains("ModuleInputNode")) {
					mutationGraph().createHistoricRecord(true);
					newNode = new NeuNode(mutationPanel(), neuGraph, position,
							(com.loom.graph.Node) new com.loom.graph.nodes.ModuleInputNode(neuGraph.graph, "",
									String.class));

				} else if (nodeType.contains("ModuleOutputNode")) {
					mutationGraph().createHistoricRecord(true);
					newNode = new NeuNode(mutationPanel(), neuGraph, position,
							(com.loom.graph.Node) new com.loom.graph.nodes.ModuleOutputNode(neuGraph.graph, "",
									String.class));
				} else {
					mutationGraph().createHistoricRecord(true);
					Object resolved = resolveNodeType(nodeType);
					if (!(resolved instanceof String className)) {
						return resolved;
					}
					loomNode = com.loom.NodeLoader.createNewNode(className, neuGraph.graph);
					if (loomNode != null) {
						loomNode.properties.put("x", position.x);
						loomNode.properties.put("y", position.y);
						newNode = new NeuNode(mutationPanel(), neuGraph, position, loomNode);
					} else {

						return "Error: Node '" + nodeType.replace("com.loom.graph.nodes.", "") + "' is not a node.";

					}
				}
				// neuGraph.addNode(newNode);
				navigator.refreshIndexes();
				// neuGraph.refresh();
				// Thread.sleep(5000);

				return getNodeId(newNode);
				// Set position in node properties

				// Create NeuNode wrapper

			} else {
				// For regular NodeGraph, we need to find the node class and create it
				// This is more complex as we need to handle different node types
				return "Node creation not yet implemented for regular NodeGraph";
			}
		} catch (Exception e) {
			return "Error creating node: " + e.getMessage();
		}

	}

	public static String removeQuotes(String str) {
		if (str == null || str.length() < 2) {
			return str;
		}

		if ((str.startsWith("\"") && str.endsWith("\""))
				|| (str.startsWith("'") && str.endsWith("'"))) {
			return str.substring(1, str.length() - 1);
		}

		return str;
	}

	private static String unescapeString(String value) {
		if (value == null)
			return null;
		value = removeQuotes(value);
		StringBuilder result = new StringBuilder(value.length());
		boolean escaping = false;

		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);

			if (escaping) {
				switch (c) {
				case 'n':
					result.append('\n');
					break;
				case 't':
					result.append('\t');
					break;
				case 'r':
					result.append('\r');
					break;
				case 'b':
					result.append('\b');
					break;
				case 'f':
					result.append('\f');
					break;
				case '\\':
					result.append('\\');
					break;
				case '"':
					result.append('\"');
					break;
				case '\'':
					result.append('\'');
					break;

				case 'u':
					if (i + 4 < value.length()) {
						String hex = value.substring(i + 1, i + 5);
						try {
							result.append((char) Integer.parseInt(hex, 16));
							i += 4;
						} catch (NumberFormatException e) {
							result.append("\\u").append(hex); // fallback
							i += 4;
						}
					} else {
						result.append("\\u");
					}
					break;

				default:
					// Unknown escape, keep as-is
					result.append(c);
					break;
				}
				escaping = false;
			} else if (c == '\\') {
				escaping = true;
			} else {
				result.append(c);
			}
		}

		// Handle trailing backslash
		if (escaping) {
			result.append('\\');
		}

		return result.toString();
	}

	/**
	 * Handle setting a value on a terminal
	 * 
	 * @param args Command arguments: <terminal> <value> OR <node> "terminal_label"
	 *             <value>
	 * @return Result of the operation
	 */
	private Object handleSet(Object[] args) {
		if (currentTarget == null) {
			return "No current target selected. Move the hand over a display to set its value.";
		}
		Port port = currentTarget instanceof Port ? (Port) currentTarget : null;
		if (port != null && !port.isInput) {
			return "Error: cannot set an output terminal.";
		}
		if (port != null && port.getConnected() != null) {
			return "Error: input '" + port.getLabel() + "' is connected, so it cannot be set. Remove the link "
					+ "first: disconnect <node> \"" + port.getLabel() + "\"";
		}
		ValuableDisplay valDisplay = currentValuableTarget();
		if (valDisplay == null) {
			return "Current target is not a ValuableDisplay.";
		}
		if (args.length < 1) {
			return "Usage: set <value> (while hand is over a ValuableDisplay)";
		}

		Display gate = currentTargetDisplay();
		if (gate == null || !gate.visible || gate.hidden || !currentTargetBounds().contains(position)) {
			return "Hand must be hovering over the display to set its value.";
		}
		Object value = args[0] instanceof String ? unescapeString((String) args[0]) : args[0];
		if (port != null && port.field.control != null) {
			try {
				value = coerceSetValue(port.field.control, value);
				if (port.parentNode instanceof NeuNode) {
					value = ((NeuNode) port.parentNode).setInputFieldValue(port.field, value);
				} else {
					port.field.setValue(value);
					value = port.field.getValue();
				}
			} catch (IllegalArgumentException error) {
				return "Error: cannot set value '" + value + "': " + error.getMessage();
			}
		} else {
			Object requested = value;
			valDisplay.setValue(value);
			value = valDisplay.getValue();
			if (value == null && requested != null && !String.valueOf(requested).isBlank()
					&& currentTarget instanceof Node node) {
				return "Error: the hand is on node " + getNodeId(node) + ", not on one of its inputs, so nothing "
						+ "was set. Use: set " + getNodeId(node) + " \"<input label>\" <value>. " + terminalLabels(node);
			}
		}
		return "Value set on current target to: " + value;
	}

	private static Object coerceSetValue(Node.Control control, Object value) {
		OmniType type = control.type;
		if (type == OmniType.NUMBER) {
			double number;
			try {
				number = value instanceof Number ? ((Number) value).doubleValue()
						: Double.parseDouble(String.valueOf(value).trim());
			} catch (RuntimeException error) {
				throw new IllegalArgumentException("not a valid number");
			}
			if (!Double.isFinite(number)) throw new IllegalArgumentException("not a finite number");
			return control.isInteger ? Integer.valueOf((int) Math.round(number)) : Double.valueOf(number);
		}
		if (type == OmniType.BOOLEAN) {
			if (value instanceof Boolean) return value;
			String normalized = String.valueOf(value).trim().toLowerCase();
			if (!normalized.equals("true") && !normalized.equals("false")) {
				throw new IllegalArgumentException("expected true or false");
			}
			return Boolean.valueOf(normalized);
		}
		if (type == OmniType.SELECT) {
			String requested = String.valueOf(value).trim();
			for (String option : control.options) if (option.equalsIgnoreCase(requested)) return option;
			throw new IllegalArgumentException("available options are " + Arrays.toString(control.options));
		}
		if (type == OmniType.JSON && !(value instanceof JSONObject) && !(value instanceof JSONArray)) {
			String json = String.valueOf(value).trim();
			try {
				return json.startsWith("[") ? new JSONArray(json) : new JSONObject(json);
			} catch (RuntimeException error) {
				throw new IllegalArgumentException("not valid JSON");
			}
		}
		return value;
	}

	/**
	 * Handle patching text in the current target's string value Usage: patch
	 * "search" "replace" [all|first|<n>]
	 */
	private Object handlePatch(Object[] args) {
		if (currentTarget == null) {
			return "Error: no current target selected. Use 'goto <id>' before 'patch'.";
		}
		if (currentValuableTarget() == null) {
			return "Error: current target is not a ValuableDisplay.";
		}
		if (args.length < 2) {
			return "Usage: patch \"search\" \"replace\" [all|first|<n>] (while hand is over a ValuableDisplay)";
		}

		String search = unescapeString(args[0] != null ? args[0].toString() : "");
		String replace = unescapeString(args[1] != null ? args[1].toString() : "");

		int maxReplacements = Integer.MAX_VALUE;
		if (args.length >= 3 && args[2] != null) {
			String mode = args[2].toString().trim().toLowerCase();
			if (mode.equals("first") || mode.equals("one")) {
				maxReplacements = 1;
			} else if (mode.equals("all")) {
				maxReplacements = Integer.MAX_VALUE;
			} else {
				try {
					maxReplacements = Math.max(1, Integer.parseInt(mode));
				} catch (NumberFormatException ignore) {
					return "Usage: patch \"search\" \"replace\" [all|first|<n>]";
				}
			}
		}

		return patchValue(search, replace, maxReplacements);
	}

	/**
	 * Find/replace on the current target's value using literal (already unescaped)
	 * text. Callers such as GraphScript use this directly so their strings never
	 * have to survive a quoting/parsing round trip.
	 *
	 * @param search          Text to look for
	 * @param replace         Replacement text
	 * @param maxReplacements Maximum number of occurrences to replace
	 * @return The new value, or an "Error: ..." message describing what went wrong
	 */
	public Object patchValue(String search, String replace, int maxReplacements) {
		if (currentTarget == null) {
			return "Error: no current target selected. Use 'goto <id>' before 'patch'.";
		}
		if (currentValuableTarget() == null) {
			return "Error: current target is not a ValuableDisplay.";
		}
		if (search == null) {
			search = "";
		}
		if (replace == null) {
			replace = "";
		}
		if (maxReplacements < 1) {
			maxReplacements = Integer.MAX_VALUE;
		}

		if (search.isEmpty()) {
			return "Error: patch search text is empty. Use 'set' to replace the whole value or 'append' to add text.";
		}

		// Resolve the display that actually owns the editable value and make sure the
		// hand is on it (patching used to fail outright whenever the hand had drifted).
		Object resolved = resolveEditTarget("patch");
		if (resolved instanceof String) {
			return resolved;
		}
		ValuableDisplay editTarget = (ValuableDisplay) resolved;

		Object current = editTarget.getValue();
		String currentStr = current == null ? "" : String.valueOf(current);

		if (search.equals(replace)) {
			return currentStr;
		}

		PatchOutcome outcome = findAndReplace(currentStr, search, replace, maxReplacements);

		if (outcome == null) {
			// Nothing matched. Distinguish "already done" from a genuinely bad search so
			// the caller can react instead of silently believing the edit landed.
			if (!replace.isEmpty() && currentStr.contains(replace)) {
				System.out.println("Patch skipped (already applied): " + summarize(search));
				return currentStr;
			}
			return "Error: patch failed - search text not found in target value. "
					+ patchDiagnostics(currentStr, search);
		}

		System.out.println("Patch [" + outcome.strategy + " x" + outcome.replacements + "]: " + summarize(search)
				+ " -> " + summarize(replace));

		editTarget.setValue(outcome.text);

		// Verify the value actually stuck. Displays are allowed to normalize what they
		// store (numbers, trimmed text); only an unchanged value means the write was
		// refused outright.
		Object after = editTarget.getValue();
		String afterStr = after == null ? "" : String.valueOf(after);
		if (afterStr.equals(currentStr) && !currentStr.equals(outcome.text)) {
			return "Error: patch failed - display rejected the new value (target may be read-only or option-constrained).";
		}
		return afterStr.equals(outcome.text) ? outcome.text : afterStr;
	}

	/**
	 * Resolve the display that should receive a value edit, moving the hand onto it
	 * when needed.
	 *
	 * @param verb Name of the operation, used in error messages
	 * @return the ValuableDisplay to edit, or a String describing why it cannot be
	 *         edited
	 */
	private Object resolveEditTarget(String verb) {
		Display gate = currentTargetDisplay();
		ValuableDisplay valueTarget = currentValuableTarget();
		if (gate == null || valueTarget == null)
			return "Error: current target has no editable value.";

		// The hand must be over the display it is editing. If it is not there yet,
		// move it rather than failing outright - a hand that has drifted (or was
		// never moved) is otherwise indistinguishable from a bad command.
		if (!currentTargetBounds().contains(position)) {
			waitUntilAtCurrentTargetOrTeleport(TELEPORT_TIMEOUT_MS);
		}
		if (!gate.visible || gate.hidden) {
			return "Error: cannot " + verb + " a hidden display. Open/expand it first.";
		}
		if (!currentTargetBounds().contains(position)) {
			return "Error: hand could not reach the target display to " + verb + " its value.";
		}
		return valueTarget;
	}

	/** Result of a successful find/replace attempt. */
	private static class PatchOutcome {
		final String text;
		final int replacements;
		final String strategy;

		PatchOutcome(String text, int replacements, String strategy) {
			this.text = text;
			this.replacements = replacements;
			this.strategy = strategy;
		}
	}

	/**
	 * Find/replace that tolerates the differences an author (or a model reading a
	 * rendered value) realistically gets wrong: line endings, trailing whitespace,
	 * indentation and internal whitespace runs.
	 *
	 * @return the outcome, or null when the search text could not be located at all
	 */
	private static PatchOutcome findAndReplace(String source, String search, String replace, int maxReplacements) {
		if (source == null || search == null || search.isEmpty()) {
			return null;
		}

		// 1) Exact literal match - the common, unambiguous case.
		if (source.contains(search)) {
			return new PatchOutcome(replaceLiteral(source, search, replace, maxReplacements),
					countOccurrences(source, search, maxReplacements), "exact");
		}

		// 2..5) Progressively more forgiving normalizations. Each normalization keeps
		// a map back to indexes in the original text, so replacements are always
		// spliced into the untouched source.
		String[] strategies = { NORM_EOL, NORM_TRAILING_WS, NORM_INDENT, NORM_COLLAPSE_WS };
		for (String strategy : strategies) {
			Normalized norm = normalize(source, strategy);
			String needle = normalizeSearch(search, strategy);
			if (needle.isEmpty()) {
				continue;
			}
			java.util.List<int[]> ranges = new java.util.ArrayList<>();
			int from = 0;
			while (ranges.size() < maxReplacements) {
				int at = norm.text.indexOf(needle, from);
				if (at < 0) {
					break;
				}
				ranges.add(new int[] { norm.map[at], norm.map[at + needle.length() - 1] + 1 });
				from = at + needle.length();
			}
			if (ranges.isEmpty()) {
				continue;
			}
			StringBuilder sb = new StringBuilder(source);
			for (int i = ranges.size() - 1; i >= 0; i--) {
				int[] range = ranges.get(i);
				String replacement = NORM_INDENT.equals(strategy) || NORM_COLLAPSE_WS.equals(strategy)
						? reindent(source, range[0], search, replace)
						: replace;
				sb.replace(range[0], range[1], replacement);
			}
			return new PatchOutcome(sb.toString(), ranges.size(), strategy);
		}

		return null;
	}

	private static final String NORM_EOL = "line-endings";
	private static final String NORM_TRAILING_WS = "trailing-whitespace";
	private static final String NORM_INDENT = "indentation";
	private static final String NORM_COLLAPSE_WS = "whitespace";

	/** Normalized text plus a per-character index back into the original text. */
	private static class Normalized {
		final String text;
		final int[] map;

		Normalized(String text, int[] map) {
			this.text = text;
			this.map = map;
		}
	}

	private static Normalized normalize(String source, String strategy) {
		StringBuilder sb = new StringBuilder(source.length());
		int[] map = new int[source.length() + 1];
		boolean atLineStart = true;

		for (int i = 0; i < source.length(); i++) {
			char c = source.charAt(i);

			// Line endings: \r\n and lone \r both become \n.
			if (c == '\r') {
				if (i + 1 < source.length() && source.charAt(i + 1) == '\n') {
					continue;
				}
				c = '\n';
			}

			if (NORM_COLLAPSE_WS.equals(strategy)) {
				if (Character.isWhitespace(c)) {
					// Collapse every run of whitespace into a single space.
					if (sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ') {
						continue;
					}
					map[sb.length()] = i;
					sb.append(' ');
					continue;
				}
				map[sb.length()] = i;
				sb.append(c);
				continue;
			}

			if (NORM_INDENT.equals(strategy) && atLineStart && (c == ' ' || c == '\t')) {
				continue; // drop indentation
			}

			if (!NORM_EOL.equals(strategy) && (c == ' ' || c == '\t') && isTrailingWhitespace(source, i)) {
				continue; // drop trailing whitespace on the line
			}

			atLineStart = (c == '\n');
			map[sb.length()] = i;
			sb.append(c);
		}

		map[sb.length()] = source.length();
		return new Normalized(sb.toString(), map);
	}

	private static String normalizeSearch(String search, String strategy) {
		Normalized normalized = normalize(search, strategy);
		String text = normalized.text;
		if (NORM_INDENT.equals(strategy) || NORM_COLLAPSE_WS.equals(strategy)) {
			// The needle's own outer whitespace must not defeat the match.
			text = text.trim();
		}
		return text;
	}

	private static boolean isTrailingWhitespace(String source, int index) {
		for (int i = index; i < source.length(); i++) {
			char c = source.charAt(i);
			if (c == '\n' || c == '\r') {
				return true;
			}
			if (c != ' ' && c != '\t') {
				return false;
			}
		}
		return true;
	}

	/**
	 * When the match was found ignoring indentation, shift the replacement's
	 * continuation lines so they line up with the code actually in the target.
	 */
	private static String reindent(String source, int matchStart, String search, String replace) {
		if (replace.indexOf('\n') < 0) {
			return replace;
		}
		String sourceIndent = indentBefore(source, matchStart);
		String searchIndent = leadingWhitespace(search);
		if (sourceIndent.equals(searchIndent)) {
			return replace;
		}

		String[] lines = replace.split("\n", -1);
		StringBuilder sb = new StringBuilder(lines[0]);
		for (int i = 1; i < lines.length; i++) {
			String line = lines[i];
			if (!searchIndent.isEmpty() && line.startsWith(searchIndent)) {
				line = sourceIndent + line.substring(searchIndent.length());
			} else if (searchIndent.isEmpty() && !line.trim().isEmpty()) {
				line = sourceIndent + line;
			}
			sb.append('\n').append(line);
		}
		return sb.toString();
	}

	private static String indentBefore(String source, int index) {
		int lineStart = source.lastIndexOf('\n', Math.max(0, index - 1)) + 1;
		StringBuilder sb = new StringBuilder();
		for (int i = lineStart; i < index; i++) {
			char c = source.charAt(i);
			if (c != ' ' && c != '\t') {
				return sb.toString();
			}
			sb.append(c);
		}
		return sb.toString();
	}

	private static String leadingWhitespace(String value) {
		int i = 0;
		while (i < value.length() && (value.charAt(i) == ' ' || value.charAt(i) == '\t')) {
			i++;
		}
		return value.substring(0, i);
	}

	private static String replaceLiteral(String source, String search, String replace, int max) {
		if (max == Integer.MAX_VALUE) {
			return source.replace(search, replace);
		}
		StringBuilder sb = new StringBuilder();
		int from = 0;
		int done = 0;
		while (done < max) {
			int at = source.indexOf(search, from);
			if (at < 0) {
				break;
			}
			sb.append(source, from, at).append(replace);
			from = at + search.length();
			done++;
		}
		sb.append(source.substring(from));
		return sb.toString();
	}

	private static int countOccurrences(String source, String search, int max) {
		int count = 0;
		int from = 0;
		while (count < max) {
			int at = source.indexOf(search, from);
			if (at < 0) {
				break;
			}
			count++;
			from = at + search.length();
		}
		return count;
	}

	/**
	 * Build an actionable hint for a failed patch: point at the line in the value
	 * that most resembles the search text so the caller can retry with real text.
	 */
	private static String patchDiagnostics(String value, String search) {
		String firstSearchLine = "";
		for (String line : search.split("\n")) {
			if (!line.trim().isEmpty()) {
				firstSearchLine = line.trim();
				break;
			}
		}
		if (firstSearchLine.isEmpty() || value.isEmpty()) {
			return "Searched for: " + summarize(search);
		}

		String[] lines = value.split("\n", -1);
		int bestLine = -1;
		int bestScore = 0;
		for (int i = 0; i < lines.length; i++) {
			int score = overlapScore(lines[i].trim(), firstSearchLine);
			if (score > bestScore) {
				bestScore = score;
				bestLine = i;
			}
		}

		if (bestLine < 0 || bestScore < 4) {
			return "Searched for: " + summarize(search) + " | No similar text in the target (" + lines.length
					+ " lines). Re-read the value with 'get' before patching.";
		}
		return "Searched for: " + summarize(search) + " | Closest text is line " + (bestLine + 1) + ": "
				+ summarize(lines[bestLine]) + " | Copy the value verbatim from 'get' and retry.";
	}

	/** Length of the longest shared run of characters between two strings. */
	private static int overlapScore(String a, String b) {
		if (a.isEmpty() || b.isEmpty()) {
			return 0;
		}
		int[] previous = new int[b.length() + 1];
		int best = 0;
		for (int i = 1; i <= a.length(); i++) {
			int[] currentRow = new int[b.length() + 1];
			for (int j = 1; j <= b.length(); j++) {
				if (a.charAt(i - 1) == b.charAt(j - 1)) {
					currentRow[j] = previous[j - 1] + 1;
					if (currentRow[j] > best) {
						best = currentRow[j];
					}
				}
			}
			previous = currentRow;
		}
		return best;
	}

	private static String summarize(String value) {
		if (value == null) {
			return "null";
		}
		String flat = value.replace("\r", "").replace("\n", "\\n").replace("\t", "\\t");
		if (flat.length() > 120) {
			flat = flat.substring(0, 117) + "...";
		}
		return "\"" + flat + "\"";
	}

	/**
	 * Handle appending text to the current target's string value Usage: append
	 * <value>
	 */
	private Object handleAppend(Object[] args) {
		if (currentTarget == null) {
			return "No current target selected. Move the hand over a display to append to its value.";
		}
		ValuableDisplay valDisplay = currentValuableTarget();
		if (valDisplay == null) {
			return "Current target is not a ValuableDisplay.";
		}
		if (args.length < 1) {
			return "Usage: append <value> (while hand is over a ValuableDisplay)";
		}

		String add = args[0] != null ? args[0].toString() : "";
		add = unescapeString(add);

		if (!currentTargetBounds().contains(position)) {
			return "Hand must be hovering over the display to append to its value.";
		}
		Object current = valDisplay.getValue();
		String currentStr = current == null ? "" : String.valueOf(current);
		String updated = currentStr + add;
		valDisplay.setValue(updated);
		return updated;
	}

	/**
	 * Handle getting a value from a terminal
	 * 
	 * @param args Command arguments: <terminal> OR <node> "terminal_label"
	 * @return Result of the operation
	 */
	private Object handleGet(Object[] args) {
		// New logic: get value from currentTarget if possible
		if (currentTarget == null) {
			return "No current target selected. Move the hand over a display to get its value.";
		}

		if (currentTarget instanceof Port) {
			// Fields own effective terminal values, including output suppliers and
			// connected-input routing. Output terminals intentionally have no editable
			// control, so reading only the control made normal agent inspection fail.
			return ((Port) currentTarget).field.getValue();
		}
		if (!(currentTarget instanceof ValuableDisplay)) {
			return "Current target is not a ValuableDisplay.";
		}
		if (!currentTargetBounds().contains(position)) {
			return "Hand must be hovering over the display to get its value.";
		}
		ValuableDisplay valDisplay = (ValuableDisplay) currentTarget;
		Object value = valDisplay.getValue();
		return value != null ? value : "";
	}

	/**
	 * Handle getting a terminal ID by node ID and terminal label
	 * 
	 * @param args Command arguments: <node> "terminal_label"
	 * @return Result of the operation
	 */
	private Object handleGetId(Object[] args) {
		if (args.length < 2) {
			return "Usage: getid <node> \"terminal_label\"";
		}

		try {
			int nodeId = extractIdFromArg(args[0]);
			if (nodeId == -1) {
				return "Invalid node: " + args[0];
			}

			String terminalLabel = args[1].toString();

			// Remove quotes if present
			if ((terminalLabel.startsWith("\"") && terminalLabel.endsWith("\""))
					|| (terminalLabel.startsWith("'") && terminalLabel.endsWith("'"))) {
				terminalLabel = terminalLabel.substring(1, terminalLabel.length() - 1);
			}

//			System.out.println("getid command - Node ID: " + nodeId + ", Terminal Label: '" + terminalLabel + "'");

			int terminalId = getTerminalId(nodeId, terminalLabel);

			if (terminalId == -1) {
				Node node = guiNode(nodeId);
				return node == null ? "Error: no node with ID " + nodeId + nodeIdHintForTerminal(nodeId)
						: "Error: node " + nodeId + " has no terminal '" + terminalLabel + "'. " + terminalLabels(node);
			}

			return terminalId; // Return just the ID number, not a string

		} catch (Exception e) {
			return "Error getting terminal ID: " + e.getMessage();
		}
	}

	/**
	 * Handle selecting an item from a list returned by a previous command
	 * 
	 * @param args Command arguments: <@result_index> <item_index> OR
	 *             <@result_index> <array_index> <item_index>
	 * @return Result of the operation
	 */
	private Object handleSelectFromList(String[] args) {
		if (args.length < 2) {
			return "Usage: pick <@result_index> <item_index> OR pick <@result_index> <array_index> <item_index>";
		}

		try {
			String resultArg = args[0];
			int itemIndex;
			int arrayIndex = -1;

			// Parse @result_index format
			if (!resultArg.startsWith("@")) {
				return "Usage: pick <@result_index> <item_index>. Example: pick @0 2";
			}

			int resultIndex = Integer.parseInt(resultArg.substring(1));

			// Check if result index is valid
			if (resultIndex < 0 || resultIndex >= commandResults.size()) {
				return "Invalid result index: " + resultIndex + ". Available results: 0-" + (commandResults.size() - 1);
			}

			Object result = commandResults.get(resultIndex);

			// Check if we have 3 arguments (for array access)
			if (args.length >= 3) {
				try {
					arrayIndex = Integer.parseInt(args[1]);
					itemIndex = Integer.parseInt(args[2]);
				} catch (NumberFormatException e) {
					// Fall back to 2-argument format
					itemIndex = Integer.parseInt(args[1]);
				}
			} else {
				itemIndex = Integer.parseInt(args[1]);
			}

			// Add debug information
			String resultType = result.getClass().getSimpleName();
			if (result instanceof java.util.List) {
				resultType = "List<" + ((java.util.List<?>) result).size() + " items>";
			} else if (result instanceof java.util.Set) {
				resultType = "Set<" + ((java.util.Set<?>) result).size() + " items>";
			} else if (result instanceof Object[]) {
				resultType = "Array<" + ((Object[]) result).length + " elements>";
			}

			Object selectedItem = null;

			// Handle different types of results
			if (result instanceof java.util.List) {
				java.util.List<?> list = (java.util.List<?>) result;
				selectedItem = getItemFromList(list, itemIndex, "list");
			} else if (result instanceof java.util.Set) {
				java.util.Set<?> set = (java.util.Set<?>) result;
				java.util.List<?> list = new java.util.ArrayList<>(set);
				selectedItem = getItemFromList(list, itemIndex, "set");
			} else if (result instanceof Object[]) {
				Object[] array = (Object[]) result;

				// If arrayIndex is specified, get the item from that specific array element
				if (arrayIndex >= 0) {
					if (arrayIndex >= array.length) {
						return "Invalid array index: " + arrayIndex + ". Available indices: 0-" + (array.length - 1)
								+ "\nResult type: " + resultType;
					}
					Object arrayElement = array[arrayIndex];

					// Handle the array element based on its type
					if (arrayElement instanceof java.util.List) {
						java.util.List<?> list = (java.util.List<?>) arrayElement;
						selectedItem = getItemFromList(list, itemIndex, "list at index " + arrayIndex);
					} else if (arrayElement instanceof java.util.Set) {
						java.util.Set<?> set = (java.util.Set<?>) arrayElement;
						java.util.List<?> list = new java.util.ArrayList<>(set);
						selectedItem = getItemFromList(list, itemIndex, "set at index " + arrayIndex);
					} else {
						// If it's not a collection, return the element itself
						if (itemIndex == 0) {
							selectedItem = arrayElement;
						} else {
							return "Element at index " + arrayIndex
									+ " is not a list. Use index 0 to get the element itself.";
						}
					}
				} else {
					// Treat the entire array as a list
					java.util.List<Object> list = java.util.Arrays.asList(array);
					selectedItem = getItemFromList(list, itemIndex, "array");
				}
			} else {
				// If it's not a collection, return the result itself
				if (itemIndex == 0) {
					selectedItem = result;
				} else {
					return "Result is not a list. Use index 0 to get the result itself.\nResult type: " + resultType;
				}
			}

			// If we got an error message instead of an item, return it
			if (selectedItem instanceof String && ((String) selectedItem).startsWith("Invalid")) {
				return selectedItem;
			}

			// Now actually select the item based on its type
			if (selectedItem instanceof Node) {
				selectNodeWithSelectionBox((Node) selectedItem);
				return "Selected node: " + selectedItem;
			} else if (selectedItem instanceof Port) {
				selectTerminalWithSelectionBox((Port) selectedItem);
				return "Selected terminal: " + selectedItem;
			} else {
				// Return the item without selecting (for non-selectable items)
				return selectedItem;
			}

		} catch (NumberFormatException e) {
			return "Invalid index: " + (e.getMessage().contains("result") ? args[0] : args[1]);
		} catch (Exception e) {
			return "Error selecting from list: " + e.getMessage();
		}
	}

	/**
	 * Helper method to get an item from a list with proper error handling
	 * 
	 * @param list      The list to get the item from
	 * @param itemIndex The index of the item to get
	 * @param listType  The type of list for error messages
	 * @return The selected item or error message
	 */
	private Object getItemFromList(java.util.List<?> list, int itemIndex, String listType) {
		// Handle negative indices (count from end)
		if (itemIndex < 0) {
			itemIndex = list.size() + itemIndex;
		}

		if (itemIndex < 0 || itemIndex >= list.size()) {
			return "Invalid " + listType + " index: " + itemIndex + ". Available indices: 0-" + (list.size() - 1)
					+ " (or -1 for last)";
		}

		return list.get(itemIndex);
	}

	/**
	 * Set a value on a terminal by ID
	 * 
	 * @param terminalId The terminal ID
	 * @param value      The value to set
	 * @return Success message or error message
	 */
	public String setTerminalValue(int terminalId, String value) {
		String[] args = { String.valueOf(terminalId), value };
		Object result = handleSet(args);
		return result.toString();
	}

	// Helper method to get node ID (Loom ID for NeuGraph, hash for regular
	// NodeGraph)
	public int getNodeId(Node node) {
		if (isNeuGraph && node instanceof NeuNode) {
			return ((NeuNode) node).getNode().getID();
		} else {
			return NodeGraphNavigator.getNodeId(node);
		}
	}

	/**
	 * Get the terminal ID for a given terminal
	 * 
	 * @param terminal The terminal to get the ID for
	 * @return The terminal ID
	 */
	public int getTerminalId(Port terminal) {
		return NodeGraphNavigator.getTerminalId(terminal);
	}

	/**
	 * Get terminal ID by node ID and terminal label
	 * 
	 * @param nodeId        The node ID
	 * @param terminalLabel The terminal label
	 * @return The terminal ID, or -1 if not found
	 */
	/**
	 * Blocks the calling (magic-hand) thread until the NeuGraph's GUI NeuNode list
	 * has been rebuilt to match the underlying loom graph.
	 *
	 * NeuGraph#refresh() reloads the loom graph from JSON and clears the GUI node
	 * list; the new NeuNodes are recreated lazily on the next render-thread call to
	 * NeuGraph#update(panel, delta). MagicHand playback runs on its own thread, so
	 * without this wait the very next id-based command (e.g. getid) iterates an
	 * empty nodeGraph.nodes list and emits "Node not found with ID: ...".
	 */
	private void waitForGuiRebuild() {
		if (!isNeuGraph || neuGraph == null) {
			return;
		}
		int expected = 0;
		try {
			expected = neuGraph.graph.getNodeList().size();
		} catch (Exception ignore) {
		}
		long start = System.currentTimeMillis();
		long timeoutMs = 3000;
		NeuGraph displayGraph = isolatedGraphOperations || Neu.mainNodeGraph == null ? neuGraph : Neu.mainNodeGraph;
		while (displayGraph.nodes.size() < expected && System.currentTimeMillis() - start < timeoutMs) {
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}

	public int getTerminalId(int nodeId, String terminalLabel) {
		// Find the node
		Node node = null;

		if (isNeuGraph) {
			// Find node by Loom ID
			com.loom.graph.Node loomNode = neuGraph.graph.findNode(nodeId);
			if (loomNode != null) {
				for (Node n : nodeGraph.nodes) {
					if (n instanceof NeuNode) {
						NeuNode neuNode = (NeuNode) n;
						if (neuNode.getNode().getID() == nodeId) {
							node = neuNode;
							break;
						}
					}
				}
			}
		} else {
			node = navigator.findNodeById(nodeId);
		}

		if (node == null) {
			System.out.println("Node not found with ID: " + nodeId);
			return -1;
		}

		// Find the terminal with the specified label
//		System.out.println("Looking for terminal with label: '" + terminalLabel + "' on node: " + node.getTitle());
		for (Port terminal : node.ports) {
			String actualLabel = terminal.getLabel().replace("\"", "").replace("'", "");
//			System.out.println("  Checking terminal: '" + actualLabel + "'");
			if (actualLabel.equals(terminalLabel.replace("\"", "").replace("'", ""))) {
				int terminalId = NodeGraphNavigator.getTerminalId(terminal);
//				System.out.println("  Found terminal! ID: " + terminalId);
				return terminalId;
			}
		}

//		System.out.println("Terminal with label '" + terminalLabel + "' not found on node " + nodeId);
//		System.out.println("Available terminals on this node:");
		for (Port terminal : node.ports) {
//			System.out.println("  - '" + terminal.getLabel() + "'");
		}

		return -1;
	}

	/**
	 * Check if the MagicHand is at the current target (within a small margin)
	 */
	private boolean isHandAtTarget() {
		return isHandAtTarget(currentTargetBounds().getCenter());
	}

	private boolean isHandAtTarget(Vector2D target) {

		// Use a small margin for 'close enough'
		double margin = 10;
		double dx = position.x - target.x;
		double dy = position.y - target.y;
		return (dx * dx + dy * dy) <= (margin * margin);
	}

	/**
	 * Select a node and update the selection box display
	 */
	private void selectNodeWithSelectionBox(Node node) {
		selectionBox = isolatedGraphOperations || Neu.neu == null ? null : Neu.neu.getSelectionBox();

		if (node != null) {
			navigator.selectNode(node);
			if (selectionBox != null) {
				// Add to selection box if not already contained
				if (!selectionBox.contained.contains(node)) {
					selectionBox.contained.add(node);
				}
				node.drawSelectionBox = true;
			} else {
				// Fallback: just set the selection box flag if no selection box available
				// node.drawSelectionBox = true;
			}
		}
	}

	/**
	 * Select a terminal and update the selection box display
	 */
	private void selectTerminalWithSelectionBox(Port terminal) {
		if (terminal != null) {
			navigator.selectTerminal(terminal);
			terminal.selected = true;
		}
	}

	/**
	 * Clear the selection box display
	 */
	private void clearSelectionBox() {
		for (Port terminal : navigator.getSelectedTerminals())
			terminal.selected = false;
		if (selectionBox != null) {
			selectionBox.deselect();
		} else {
			// Fallback: clear selection box flags if no selection box available
			for (Node node : navigator.getSelectedNodes()) {
				node.drawSelectionBox = false;
			}
			for (Port terminal : navigator.getSelectedTerminals())
				terminal.selected = false;
		}
	}

	/**
	 * Sync the selection box with the navigator's current selection state
	 */
	private void syncSelectionBoxWithNavigator() {
		if (selectionBox != null) {
			// Clear current selection box
			selectionBox.deselect();

			// Add all selected nodes
			for (Node node : navigator.getSelectedNodes()) {
				if (!selectionBox.contained.contains(node)) {
					selectionBox.contained.add(node);
				}
			}

			for (Port terminal : navigator.getSelectedTerminals())
				terminal.selected = true;
		}
	}

	/**
	 * Set the selection box reference (useful if it's created after MagicHand)
	 */
	public void setSelectionBox(SelectionBoxDisplay selectionBox) {
		this.selectionBox = selectionBox;
		// Sync with current selection state
		syncSelectionBoxWithNavigator();
	}

	/**
	 * Select multiple nodes and update the selection box display efficiently
	 */
	private void selectNodesWithSelectionBox(List<Node> nodes) {
		if (nodes != null && !nodes.isEmpty()) {
			for (Node node : nodes) {
				navigator.selectNode(node);
			}
			if (selectionBox != null) {
				for (Node node : nodes) {
					if (!selectionBox.contained.contains(node)) {
						selectionBox.contained.add(node);
					}
					node.drawSelectionBox = true;
				}
			} else {
				// Fallback: just set the selection box flags if no selection box available
				for (Node node : nodes) {
					node.drawSelectionBox = true;
				}
			}
		}
	}

	/**
	 * Select multiple terminals and update the selection box display efficiently
	 */
	private void selectTerminalsWithSelectionBox(List<Port> terminals) {
		if (terminals != null && !terminals.isEmpty()) {
			for (Port terminal : terminals) {
				navigator.selectTerminal(terminal);
			}
			for (Port terminal : terminals)
				terminal.selected = true;
		}
	}

	/**
	 * Purge line numbers from a command string Removes patterns like "1:", "2:",
	 * "10:", etc. from the beginning of lines
	 * 
	 * @param command The command string that may contain line numbers
	 * @return The command string with line numbers removed
	 */
	// ------------------------------------------------------------------
	// Names, labels and hints that make scripts easier to get right
	// ------------------------------------------------------------------

	/**
	 * Names that earlier scripts gave to nodes ({@code name = create ...}), so a
	 * later script can keep using {@code @name}. Replaces the current names.
	 */
	public void setNamedNodes(java.util.Map<String, Integer> nodeIds) {
		namedResults.clear();
		if (nodeIds != null) {
			namedResults.putAll(nodeIds);
		}
	}

	/** The names that refer to nodes still in the graph, as node IDs, for {@link #setNamedNodes}. */
	public java.util.Map<String, Integer> namedNodes() {
		java.util.Map<String, Integer> nodes = new java.util.LinkedHashMap<>();
		for (java.util.Map.Entry<String, Object> entry : namedResults.entrySet()) {
			Object value = entry.getValue();
			int id = value instanceof Node node ? getNodeId(node) : value instanceof Integer number ? number : -1;
			if (id != -1 && guiNode(id) != null) {
				nodes.put(entry.getKey(), id);
			}
		}
		return nodes;
	}

	private static final java.util.Set<String> COMMAND_WORDS = java.util.Set.of("help", "select", "find", "list",
			"goto", "connect", "disconnect", "delete", "clear", "info", "refresh", "create", "createinput",
			"createoutput", "createmodule", "setmoduletype", "setmodulelabel", "setoptions", "set", "patch", "append",
			"get", "getid", "pick");

	private static boolean isCommandWord(String word) {
		return COMMAND_WORDS.contains(word.toLowerCase(java.util.Locale.ROOT));
	}

	/** Drops a trailing {@code # comment} that is outside quotes. */
	static String stripTrailingComment(String command) {
		boolean inQuotes = false;
		char quoteChar = 0;
		for (int i = 0; i < command.length(); i++) {
			char c = command.charAt(i);
			if (inQuotes) {
				if (c == '\\') {
					i++;
				} else if (c == quoteChar) {
					inQuotes = false;
				}
			} else if (c == '"' || c == '\'') {
				inQuotes = true;
				quoteChar = c;
			} else if (c == '#' && i > 0 && Character.isWhitespace(command.charAt(i - 1))
					&& (i + 1 == command.length() || Character.isWhitespace(command.charAt(i + 1)))) {
				return command.substring(0, i).trim();
			}
		}
		return command;
	}

	/** The editor node with this graph node ID, or null. */
	private Node guiNode(int nodeId) {
		if (isNeuGraph) {
			for (Node n : nodeGraph.nodes) {
				if (n instanceof NeuNode neuNode && neuNode.getNode() != null && neuNode.getNode().getID() == nodeId) {
					return n;
				}
			}
			return null;
		}
		return navigator.findNodeById(nodeId);
	}

	/**
	 * For a command that created a node, "node 123 (Addition). Inputs: ... ." so
	 * the next command can name its terminals; null for any other command.
	 */
	public String describeCreatedNode(String command, Object result) {
		if (!(result instanceof Integer id) || command == null) {
			return null;
		}
		String text = stripTrailingComment(command.trim());
		java.util.regex.Matcher named = NAMED_COMMAND.matcher(text);
		if (named.matches() && !isCommandWord(named.group(1))) {
			text = named.group(2).trim();
		}
		String word = text.split("\\s+", 2)[0].toLowerCase(java.util.Locale.ROOT);
		if (!word.startsWith("create")) {
			return null;
		}
		Node node = guiNode(id);
		if (node == null) {
			return null;
		}
		String type = node instanceof NeuNode neuNode && neuNode.getNode() != null
				? neuNode.getNode().getClass().getSimpleName()
				: node.getTitle();
		return "node " + id + " (" + type + "). " + terminalLabels(node);
	}

	/** Terminals every node has; listing them only buries the ones that matter. */
	private static final java.util.Set<String> SYSTEM_TERMINALS = java.util.Set.of("enabled", "enabled_", "sync",
			"_sync", "error");

	/** "Inputs: a, b. Outputs: output." for a node, to show what a label could have been. */
	private static String terminalLabels(Node node) {
		java.util.List<String> inputs = new java.util.ArrayList<>();
		java.util.List<String> outputs = new java.util.ArrayList<>();
		for (Port port : node.ports) {
			if (!SYSTEM_TERMINALS.contains(port.getLabel())) {
				(port.isInput ? inputs : outputs).add("\"" + port.getLabel() + "\"");
			}
		}
		return "Inputs: " + (inputs.isEmpty() ? "(none)" : String.join(", ", inputs)) + ". Outputs: "
				+ (outputs.isEmpty() ? "(none)" : String.join(", ", outputs)) + ".";
	}

	/** Explains a terminal ID that is really a node ID. */
	private String nodeIdHint(int id, boolean input) {
		Node node = guiNode(id);
		if (node == null) {
			return ". Terminal IDs can change after the graph is edited; prefer connect <from_node> "
					+ "\"<output label>\" <to_node> \"<input label>\".";
		}
		return ". " + id + " is a node, not a terminal. Name the terminal instead: connect <from_node> "
				+ "\"<output label>\" <to_node> \"<input label>\". " + terminalLabels(node);
	}

	private String nodeIdHintForTerminal(int id) {
		return navigator.findTerminalById(id) != null ? " (" + id + " is a terminal ID, not a node ID)" : "";
	}

	/** The input or output labelled {@code label} on a node, or an error message. */
	private Object terminalOnNode(Object nodeArg, Object labelArg, boolean input) {
		int nodeId = extractIdFromArg(nodeArg);
		Node node = nodeId == -1 ? null : guiNode(nodeId);
		if (node == null) {
			Port port = nodeId == -1 ? null : navigator.findTerminalById(nodeId);
			return "Error: no node with ID " + nodeArg + (port == null ? ""
					: " (" + nodeId + " is the terminal '" + port.getLabel() + "'; give the node ID here)") + ".";
		}
		String label = removeQuotes(String.valueOf(labelArg));
		Port wrongDirection = null;
		for (Port port : node.ports) {
			if (port.getLabel().equals(label)) {
				if (port.isInput == input) {
					return port;
				}
				wrongDirection = port;
			}
		}
		if (wrongDirection != null) {
			return "Error: '" + label + "' on node " + nodeId + " is an " + (input ? "output" : "input")
					+ "; connect goes from an output to an input. " + terminalLabels(node);
		}
		return "Error: node " + nodeId + " has no " + (input ? "input" : "output") + " '" + label + "'. "
				+ terminalLabels(node);
	}

	/**
	 * {@code set <node> "<input label>" <value>} or {@code set <terminal> <value>}:
	 * moves the hand to that input and sets it. Null when {@code rest} addresses
	 * nothing, so it is the value for the current target.
	 */
	private Object setAddressed(String rest) {
		java.util.regex.Matcher onNode = SET_ON_NODE.matcher(rest);
		if (onNode.matches()) {
			int nodeId = Integer.parseInt(onNode.group(1));
			Node node = guiNode(nodeId);
			if (node != null) {
				boolean quoted = onNode.group(4) == null;
				String label = onNode.group(2) != null ? unescapeString(onNode.group(2))
						: onNode.group(3) != null ? onNode.group(3) : onNode.group(4);
				Object terminal = terminalOnNode(nodeId, label, true);
				if (terminal instanceof Port port) {
					return setOn(port, onNode.group(5));
				}
				if (quoted) {
					return terminal;
				}
			}
		}
		java.util.regex.Matcher onTerminal = SET_ON_TERMINAL.matcher(rest);
		if (onTerminal.matches()) {
			int id;
			try {
				id = Integer.parseInt(onTerminal.group(1));
			} catch (NumberFormatException e) {
				return null;
			}
			Port port = navigator.findTerminalById(id);
			if (port != null) {
				return setOn(port, onTerminal.group(2));
			}
			Node node = guiNode(id);
			if (node != null) {
				return "Error: " + id + " is a node. Name the input: set " + id + " \"<input label>\" <value>. "
						+ terminalLabels(node);
			}
		}
		return null;
	}

	private Object setOn(Port port, String value) {
		if (!port.isInput) {
			return "Error: '" + port.getLabel() + "' is an output; only inputs can be set.";
		}
		Object moved = executeCommand("goto " + getTerminalId(port));
		if (isFailureResult(moved) || (moved instanceof String text && text.startsWith("No "))) {
			return "Error: could not reach input '" + port.getLabel() + "': " + moved;
		}
		return handleSet(new String[] { value });
	}

	private String purgeLineNumbers(String command) {
		if (command == null || command.trim().isEmpty()) {
			return command;
		}

		// Only the first line of a command can carry a line-number prefix. Later lines
		// belong to multi-line quoted arguments and must be left untouched - stripping
		// there would silently corrupt patched content such as "10: foo".
		int newline = command.indexOf('\n');
		String head = newline < 0 ? command : command.substring(0, newline);
		String tail = newline < 0 ? "" : command.substring(newline);

		String trimmedHead = head.trim();
		if (trimmedHead.matches("^\\d+\\s*:.*")) {
			head = trimmedHead.replaceFirst("^\\d+\\s*:\\s*", "");
		}

		return head + tail;
	}

	private Object handleCreateInput(String[] args) {
		if (args.length < 2) {
			return "Usage: createinput <type> <label>";
		}
		if (!(isNeuGraph && neuGraph != null)) {
			return "createinput only supported for NeuGraph.";
		}
		String typeStr = args[0];
		String label = args[1];
		Class<?> type = NeuNode.stringToClass(typeStr);
		Vector2D position = mutationCamera()
				.add(new Vector2D(Math.random() * 1000 - 500, Math.random() * 1000 - 500));
		mutationGraph().createHistoricRecord(true);
		ModuleInputNode inputNode = new ModuleInputNode(neuGraph.graph, label, type);
		NeuNode neuNode = new NeuNode(mutationPanel(), neuGraph, position, inputNode);
		neuGraph.addNode(neuNode);
		// neuGraph.refresh();
		navigator.refreshIndexes();
		return getNodeId(neuNode);
	}

	private Object handleCreateOutput(String[] args) {
		if (args.length < 2) {
			return "Usage: createoutput <type> <label>";
		}
		if (!(isNeuGraph && neuGraph != null)) {
			return "createoutput only supported for NeuGraph.";
		}
		String typeStr = args[0];
		String label = args[1];
		Class<?> type = NeuNode.stringToClass(typeStr);
		Vector2D position = mutationCamera()
				.add(new Vector2D(Math.random() * 1000 - 500, Math.random() * 1000 - 500));
		mutationGraph().createHistoricRecord(true);
		ModuleOutputNode outputNode = new ModuleOutputNode(neuGraph.graph, label, type);
		NeuNode neuNode = new NeuNode(mutationPanel(), neuGraph, position, outputNode);
		neuGraph.addNode(neuNode);
		// neuGraph.refresh();
		navigator.refreshIndexes();
		return getNodeId(neuNode);
	}

	/**
	 * Handle creating a ModuleNode from a .neu file. Mirrors
	 * {@link Neu#importModule(String, Vector2D)} so playback can recreate a module
	 * that the user imported during a recording.
	 *
	 * Usage: createmodule &lt;file_path&gt; [spawn]
	 *
	 * The path may be absolute or relative. If relative and not found in the
	 * working directory, the local {@code projects/} folder is searched. The
	 * {@code .neu} extension is auto-appended when missing. {@code submodule:<name>}
	 * names one of the graph's {@link Submodules}. With {@code spawn} the node is a
	 * {@link SpawnModuleNode}, which runs a new copy of the module on every run.
	 */
	private Object handleCreateModule(String[] args) {
		if (args.length < 1) {
			return "Usage: createmodule <file_path> [spawn]";
		}
		if (!(isNeuGraph && neuGraph != null)) {
			return "createmodule only supported for NeuGraph.";
		}
		String rawPath = removeQuotes(args[0]);
		if (rawPath == null || rawPath.isEmpty()) {
			return "Error: Empty file path";
		}
		boolean spawn = false;
		for (int i = 1; i < args.length; i++) {
			String flag = removeQuotes(args[i]);
			if ("spawn".equalsIgnoreCase(flag)) {
				spawn = true;
			} else if (flag != null && !flag.isBlank()) {
				return "Error: Unknown createmodule option '" + flag + "'. Usage: createmodule <file_path> [spawn]";
			}
		}
		File file;
		if (Submodules.isReference(rawPath)) {
			file = Submodules.resolve(neuGraph, rawPath);
			if (file == null) {
				return "Error: This graph has no submodule '" + rawPath.substring(Submodules.PREFIX.length()).strip()
						+ "'. Create it with edit_submodule, or check list_submodules.";
			}
		} else {
			com.neoloom.project.NeuProject project = Submodules.projectOf(neuGraph);
			file = resolveModuleFile(rawPath, project == null ? null : project.root());
			if (file != null && project != null && project.isMain(file)) {
				return "Error: " + project.main() + " is the project's entry point and cannot be used as a module.";
			}
		}
		if (file == null) {
			return "Error: Module file not found: " + rawPath
					+ " (looked in the project's root and src/, the working directory and projects/)";
		}
		try {
			String moduleText = FileLoader.loadExternalFile(file.getAbsolutePath());
			if (moduleText == null || moduleText.isEmpty()) {
				return "Error: Failed to read module file: " + file.getAbsolutePath();
			}
			JSONObject obj = new JSONObject(moduleText);
			mutationGraph().createHistoricRecord(true);
			ModuleNode mod = spawn ? new SpawnModuleNode(neuGraph.graph, obj, moduleText)
					: new ModuleNode(neuGraph.graph, obj, moduleText);
			mod.properties.put("title", file.getName());
			mod.properties.put("origin", file.getAbsolutePath());
			Vector2D position = new Vector2D(creationIndex * 500 + Math.random() * 800 - 400,
					Math.random() * 800 - 400);
			creationIndex++;
			NeuNode neuNode = new NeuNode(mutationPanel(), neuGraph,
					position.add(new Vector2D(Math.random() * 100 - 50, Math.random() * 100 - 50)), mod);
			navigator.refreshIndexes();
			return getNodeId(neuNode);
		} catch (Exception e) {
			return "Error creating module: " + e.getMessage();
		}
	}

	/**
	 * Resolve a user-supplied module path. Tries, in order: the path exactly as
	 * given, the same path with {@code .neu} appended, the path resolved inside the
	 * local {@code projects/} folder, and {@code projects/<path>.neu}. Returns the
	 * first match that exists, or {@code null} if none do.
	 */
	private static File resolveModuleFile(String rawPath, File projectRoot) {
		File projects = NeuFiles.projects();
		String[] candidates = new String[] { rawPath,
				rawPath.toLowerCase().endsWith(".neu") ? null : rawPath + ".neu" };
		for (String candidate : candidates) {
			if (candidate == null) {
				continue;
			}
			if (projectRoot != null && !new File(candidate).isAbsolute()) {
				// Project paths first: lib/text-tools, src/ui/row, or ui/row relative to src/.
				for (File scoped : new File[] { new File(projectRoot, candidate),
						new File(new File(projectRoot, "src"), candidate) }) {
					if (scoped.isFile()) {
						return scoped;
					}
				}
			}
			File direct = new File(candidate);
			if (direct.exists() && direct.isFile()) {
				return direct;
			}
			if (!direct.isAbsolute()) {
				File scoped = new File(projects, candidate);
				if (scoped.exists() && scoped.isFile()) {
					return scoped;
				}
			}
		}
		return null;
	}

	/**
	 * Change the type of a ModuleInputNode or ModuleOutputNode.
	 *
	 * Usage: setmoduletype &lt;node_id&gt; &lt;type&gt;
	 *
	 * &lt;type&gt; accepts the same friendly names as createinput / createoutput
	 * (Text, Number, Image, Video, etc.).
	 */
	private Object handleSetModuleType(Object[] args) {
		if (args.length < 2) {
			return "Usage: setmoduletype <node_id> <type>";
		}
		if (!(isNeuGraph && neuGraph != null)) {
			return "setmoduletype only supported for NeuGraph.";
		}
		int nodeId = extractIdFromArg(args[0]);
		if (nodeId == -1) {
			return "Invalid node: " + args[0];
		}
		String typeStr = args[1] == null ? "" : args[1].toString();
		typeStr = removeQuotes(typeStr);
		Class<?> type = NeuNode.stringToClass(typeStr);
		com.loom.graph.Node loom = neuGraph.graph.findNode(nodeId);
		if (loom == null) {
			return "Error: Node not found with ID: " + nodeId;
		}
		mutationGraph().createHistoricRecord(true);
		if (loom instanceof ModuleInputNode) {
			((ModuleInputNode) loom).setType(type);
		} else if (loom instanceof ModuleOutputNode) {
			((ModuleOutputNode) loom).setType(type);
		} else {
			return "Error: Node " + nodeId + " is not a ModuleInputNode/ModuleOutputNode.";
		}
		// NeuGraph#refresh bails out if any InputDisplay is currently
		// focused. During a magic-hand playback the user often clicks the
		// playback button right after typing in a field, leaving that
		// field still focused; we explicitly drop focus so the rebuild
		// runs and the type change is reflected in the GUI.
		Display.setFocused(null);
		mutationGraph().refresh();
		if (!animationsEnabled) neuGraph.update(panel, 0f);
		// refresh() clears nodeGraph.nodes; the GUI NeuNodes are rebuilt
		// asynchronously by NeuGraph#update on the render thread. We must
		// wait for that rebuild before any subsequent command (e.g. getid)
		// can resolve a node by its loom ID, otherwise lookups iterate an
		// empty list and fail with "Node not found".
		waitForGuiRebuild();
		navigator.refreshIndexes();
		return type.getName();
	}

	/**
	 * Change the label of a ModuleInputNode or ModuleOutputNode.
	 *
	 * Usage: setmodulelabel &lt;node_id&gt; &lt;label&gt;
	 */
	private Object handleSetModuleLabel(Object[] args) {
		if (args.length < 2) {
			return "Usage: setmodulelabel <node_id> <label>";
		}
		if (!(isNeuGraph && neuGraph != null)) {
			return "setmodulelabel only supported for NeuGraph.";
		}
		int nodeId = extractIdFromArg(args[0]);
		if (nodeId == -1) {
			return "Invalid node: " + args[0];
		}
		String label = args[1] == null ? "" : args[1].toString();
		label = unescapeString(label);
		com.loom.graph.Node loom = neuGraph.graph.findNode(nodeId);
		if (loom == null) {
			return "Error: Node not found with ID: " + nodeId;
		}
		mutationGraph().createHistoricRecord(true);
		if (loom instanceof ModuleInputNode) {
			((ModuleInputNode) loom).setLabel(label);
		} else if (loom instanceof ModuleOutputNode) {
			((ModuleOutputNode) loom).setLabel(label);
		} else {
			return "Error: Node " + nodeId + " is not a ModuleInputNode/ModuleOutputNode.";
		}
		// Drop focus before refresh: NeuGraph#refresh skips entirely when
		// any InputDisplay is focused, which silently swallows the label
		// change during playback.
		Display.setFocused(null);
		mutationGraph().refresh();
		if (!animationsEnabled) neuGraph.update(panel, 0f);
		// See note in handleSetModuleType: must wait for GUI rebuild before
		// re-indexing the navigator or running any follow-up id-based
		// command, otherwise nodeGraph.nodes is empty and lookups fail.
		waitForGuiRebuild();
		navigator.refreshIndexes();
		return label;
	}

	/**
	 * Set the editable options of a Select-style terminal (typically the "value"
	 * input on a ModuleInputNode whose type is String[] / Select).
	 *
	 * Usage: setoptions &lt;terminal_id&gt; "&lt;options&gt;"
	 *
	 * &lt;options&gt; is a newline-joined list (use \n). The node-owned options
	 * editor, dropdown, serialized module property and Loom attribute are updated.
	 */
	private Object handleSetOptions(Object[] args) {

		if (args.length < 2) {
			return "Usage: setoptions <terminal_id> <options>";
		}
		int terminalId = extractIdFromArg(args[0]);
		if (terminalId == -1) {
			return "Invalid terminal: " + args[0];
		}
		Port terminal = navigator.findTerminalById(terminalId);
		if (terminal == null) {
			return "Error: Terminal not found with ID: " + terminalId;
		}
		String optionsStr = args[1] == null ? "" : args[1].toString();
		optionsStr = unescapeString(optionsStr);

		boolean handledByNeuNode = false;
		// Keep the new node-owned editor, dropdown, Loom attribute and serialized
		// ModuleInput/ModuleOutput property synchronized as one operation.
		try {
			com.jinteractive.gui.nodes.Node guiParent = terminal.parentNode;
			if (guiParent instanceof NeuNode) {
				((NeuNode) guiParent).setTerminalOptions(terminal.getLabel(), optionsStr);
				handledByNeuNode = true;
			}
		} catch (Exception ignore) {
		}

		// Generic NodeGraph fallback for non-Neu consumers of this command.
		if (!handledByNeuNode && terminal.field.control != null
				&& terminal.field.control.type == com.jinteractive.gui.OmniType.SELECT) {
			try {
				Object current = terminal.field.control.getValue();
				terminal.field.control.setOptions(optionsStr == null ? "" : optionsStr);
				if (current != null) {
					terminal.field.control.setValue(current);
				}
			} catch (Exception ignore) {
			}
		}
		return optionsStr;
	}

	/**
	 * Helper to determine if a command result is a failure (error/invalid/usage)
	 */
	public static boolean isFailureResult(Object result) {
		if (result == null)
			return false;
		if (result instanceof String) {
			String s = ((String) result).trim().toLowerCase();
			return s.startsWith("error") || s.startsWith("invalid") || s.startsWith("usage:");
		}
		return false;
	}

	private NeuGraph mutationGraph() {
		return isolatedGraphOperations || Neu.mainNodeGraph == null ? neuGraph : Neu.mainNodeGraph;
	}

	private GraphicsPanel mutationPanel() {
		return isolatedGraphOperations || Neu.neu == null ? panel : Neu.neu;
	}

	private Camera mutationCamera() {
		return isolatedGraphOperations || Neu.neu == null ? camera : Neu.neu.getCamera();
	}
}
