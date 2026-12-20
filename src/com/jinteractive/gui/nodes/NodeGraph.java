package com.jinteractive.gui.nodes;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.PriorityQueue;
import java.util.Stack;

import com.jinteractive.gui.Display;
import com.jinteractive.gui.InputDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Console;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class NodeGraph {
	protected volatile Stack<String> history = new Stack<String>();
	protected volatile Stack<String> future = new Stack<String>();
	public String filePath = "";
	public ArrayList<Node> nodes = new ArrayList<Node>();
	public final ArrayList<Node.Port> allPorts = new ArrayList<Node.Port>();
	private Node.Port draggingPort;
	public volatile boolean processing, loading;
	public float loadProgress = 0;
	public boolean changed;

	// Edge-to-edge spacing used by the automatic layered layout.
	private float minimumHorizontalGap = 200f;
	private float minimumVerticalDistance = 80;

	public void processNodeGraph() {
		if (!processing) {
			Runnable run = new Runnable() {
				public void run() {
					processNodeGraphOnSameThread();
				}
			};
			new Thread(run).start();
		}
	}

	protected volatile boolean stop;

	public void processNodeGraphOnSameThread() {

		// System.out.println(getMainNodeGraph().filePath + ":::" +
		// getMainNodeGraph().nodes.size());

		stop = false;
		processing = true;
		resetTerminalValues();
		boolean allComplete = false;
		for (Node node : nodes) {
			node.reset();
		}
		do {
			if (isStopping())
				break;
			allComplete = true;
			for (Node node : nodes) {
				if (!node.readyForProcessing()) {
					continue;
				} else {
					if (!node.doneProcessing()) {
						node.process();
					}
				}

			}
			for (Node node : nodes) {
				if (!node.doneProcessing()) {
					allComplete = false;
					break;
				}
			}
			try {
				Thread.sleep(5);
			} catch (InterruptedException e) {
				e.printStackTrace();
			}
		} while (allComplete == false);
		processing = false;
		stop = false;

	}

	public void stop() {
		stop = true;
		reset();
	}

	public void reset() {
		for (Node node : nodes) {
			node.reset();
		}
	}

	public void addNode(Node node) {
		if (!nodes.contains(node)) {

			nodes.add(node);
		}
	}

	public void removeNode(Node node) {
		nodes.remove(node);
	}

	public void addPort(Node.Port port) {
		if (port != null && !allPorts.contains(port)) allPorts.add(port);
	}

	public void removePort(Node.Port port) {
		if (draggingPort == port) finishConnection(null);
		allPorts.remove(port);
	}

	public Node.Port getDraggingPort() {
		return draggingPort;
	}

	/** Returns the topmost eligible port under a world-space point. */
	public Node.Port findPortAt(Vector2D point) {
		if (point == null) return null;
		for (int i = allPorts.size() - 1; i >= 0; i--) {
			Node.Port port = allPorts.get(i);
			if (port != null && port.isEffectivelyVisible() && port.contains(point)) return port;
		}
		return null;
	}

	public void beginConnection(Node.Port port) {
		if (readOnly || port == null || !port.enabled || !port.isEffectivelyVisible()) return;
		createHistoricRecord(true);
		if (draggingPort != null) draggingPort.setWireMode(false);
		draggingPort = port;
		draggingPort.setWireMode(true);
	}

	public void finishConnection(Node.Port target) {
		Node.Port source = draggingPort;
		if (source == null) return;
		source.setWireMode(false);
		draggingPort = null;
		// Dropping an input onto another connected input means "use that same
		// source". Resolve the peer first so this also works between two inputs on
		// the same node without permitting a direct self-node output connection.
		boolean reusingConnectedInput = source.isInput && target != null && target != source && target.isInput
				&& target.getConnected() != null;
		if (reusingConnectedInput)
			target = target.getConnected();
		if (target == null || target == source || (!reusingConnectedInput && target.parentNode == source.parentNode)
				|| target.isInput == source.isInput || !target.isEffectivelyVisible()) return;
		Node.Port input = source.isInput ? source : target;
		Node.Port output = source.isInput ? target : source;
		input.setConnected(output);
		changed = true;
	}

	final BasicStroke s = new BasicStroke(2);

	public void drawConnections(Graphics2D g2d) {
		Graphics2D connections = (Graphics2D) g2d.create();
		try {
			connections.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
			connections.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
					RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			connections.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,
					RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
			connections.setStroke(s);
			for (Node.Port port : new ArrayList<Node.Port>(allPorts))
				if (port != null) port.drawConnection(connections);
			Camera activeCamera = camera;
			if (activeCamera == null && draggingPort != null && draggingPort.parentNode != null)
				activeCamera = draggingPort.parentNode.getCamera();
			if (draggingPort != null && activeCamera != null)
				draggingPort.drawConnectionTo(connections, activeCamera.getWorldMouse(), Color.WHITE);
		} finally { connections.dispose(); }
	}

	public void drawConnectionsGlobal(Graphics2D g2d) {
		drawConnections(g2d);
	}

	public String getSaveString() {
		String saveString = "";
		String connections = "connections:";
		for (int i = 0; i < nodes.size(); i++) {
			Node node = nodes.get(i);
			if (node != null && node.isDestroyed() == false) {
				saveString += node.getSaveString() + "\n";
				connections += node.getConnections();
			}
		}

		return saveString + connections;
	}

	public void resetTerminalValues() {
		for (Node.Port port : new ArrayList<Node.Port>(allPorts))
			if (port != null && port.parentNode.resetable) port.field.setPortValue(null);
	}

	public void loadNode(GraphicsPanel panel, Camera camera, String saveString) {
	}

	private GraphicsPanel panel;
	private Camera camera;
	HashMap<String, Object> properties = new HashMap<String, Object>();

	public void load(GraphicsPanel panel, Camera camera, String[] lines) {
		load(panel, camera, lines, true);
	}

	public void load(GraphicsPanel panel, Camera camera, String[] lines, boolean newThread) {

		this.setPanel(panel);
		this.setCamera(camera);
		Runnable run = new Runnable() {
			@Override
			public void run() {

				long time = System.currentTimeMillis();
				double index = 0;
				loading = true;
				try {
					for (String saveString : lines) {
						saveString = saveString.trim();
						if (saveString.startsWith("connections:")) {
							if (saveString.substring("connections:".length()).trim().length() == 0)
								continue;

							String[] pairs = saveString.substring("connections:".length()).split(",");
							if (pairs.length == 0)
								continue;
							for (String connectionString : pairs) {
								String[] split = connectionString.split(">");
								String inputConnection[] = split[0].split(":");
								String outputConnection[] = split[1].split(":");
								try {
									// legacy loading
									Node inputNode = nodes.get(Integer.valueOf(inputConnection[0]));
									int inputID = Integer.valueOf(inputConnection[1]);
									if (inputID >= inputNode.ports.size())
										continue;

									Node outputNode = nodes.get(Integer.valueOf(outputConnection[0]));
									int outputID = Integer.valueOf(outputConnection[1]);
									if (outputID >= outputNode.ports.size())
										continue;

									if (inputNode.ports.get(inputID).isInput
											&& outputNode.ports.get(outputID).isInput == false) {
										inputNode.ports.get(inputID).setConnected(outputNode.ports.get(outputID));
									} else {
										System.err.println("connecting is offset incorrectly");
										break;
									}
								} catch (NumberFormatException e) {
									// try to connect by name
									Node inputNode = nodes.get(Integer.valueOf(inputConnection[0]));
									Node.Port inputTerminal = inputNode.getPort(inputConnection[1]);
									if (inputTerminal == null || inputTerminal.isInput == false)
										continue;

									Node outputNode = nodes.get(Integer.valueOf(outputConnection[0]));
									Node.Port outputTerminal = outputNode.getPort(outputConnection[1]);
									if (outputTerminal == null || outputTerminal.isInput == true)
										continue;

									inputTerminal.setConnected(outputTerminal);

								}
							}
						} else if (saveString.startsWith(".")) {
							loadProperty(saveString.substring(1));
						} else {
							loadNode(panel, camera, saveString.trim());
						}
						index++;
						loadProgress = (float) index / (float) lines.length;
					}
					for (Node node : nodes) for (Node.Port port : node.ports) addPort(port);
					while (allPorts.remove(null)) { }
					Console.log(0, "Loading graph took " + (System.currentTimeMillis() - time) + "ms");

				} catch (Exception e) {
					String message = "Cannot load graph near line " + ((int) index + 1);
					if (!newThread) throw new IllegalArgumentException(message, e);
					System.err.println(message);
				} finally {
					loading = false;
				}

			}
		};
		if (newThread) {
			new Thread(run).start();
		} else {
			run.run();
		}
	}

	public void load(String saveString, boolean newThread) {
		GraphicsPanel dummy = new GraphicsPanel(1) {
			public void onMouseDrag(ButtonType button) {
			}

			public void init() {
			}

			public void drawGui(Graphics2D g2d) {
			}

			public void draw(Graphics2D g2d) {
			}

			public void update(float delta) {
			}
		};

		load(dummy, new Camera(dummy), saveString.split("\n"), newThread);
	}

	public void load(String saveString) {
		load(saveString, false);
	}

	public void loadProperty(String saveString) {
	}

	public void createHistoricRecord(boolean clearFuture) {
		if (!history.isEmpty() && getSaveString().equals(history.peek()))
			return;
		if (clearFuture) {
			clearFuture();
		}
		history.push(getSaveString());
	}

	public void clearFuture() {
		future.clear();
	}

	public void refresh() {
		if (Display.getFocused() instanceof InputDisplay)
			return;

		try {
			String saveString = getSaveString();
			destroy();
			load(panel, getCamera(), saveString.split("\n"), false);
		} catch (Exception e) {
			e.printStackTrace();
		}

	}

	public void undo() {
		if (Display.getFocused() instanceof InputDisplay)
			return;
		if (history.empty() == false) {

			try {
				String saveString = getSaveString();
				future.push(saveString);
				destroy();
				load(panel, getCamera(), history.pop().split("\n"), false);
			} catch (Exception e) {
				e.printStackTrace();
			}
		}
	}

	public void redo() {
		if (Display.getFocused() instanceof InputDisplay)
			return;

		if (future.empty() == false) {

			try {
				String saveString = getSaveString();
				history.push(saveString);
				destroy();
				load(panel, getCamera(), future.pop().split("\n"), false);
			} catch (Exception e) {
				e.printStackTrace();
			}
		}
	}

	public void destroy() {
		destroyed = true;
		clear();

	}

	public void clear() {
		loadProgress = 0;
		try {
			while (nodes.size() > 0) {
				nodes.get(0).destroy();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
		nodes.clear();
		allPorts.clear();
		draggingPort = null;

	}

    public float getMinimumHorizontalGap() {
        return minimumHorizontalGap;
    }

    public void setMinimumHorizontalGap(float minimumHorizontalGap) {
        if (minimumHorizontalGap > 0) {
            this.minimumHorizontalGap = minimumHorizontalGap;
        }
    }

    public float getMinimumVerticalDistance() {
        return minimumVerticalDistance;
    }

    public void setMinimumVerticalDistance(float minimumVerticalDistance) {
        if (minimumVerticalDistance > 0) {
            this.minimumVerticalDistance = minimumVerticalDistance;
        }
    }

    public void setMinimumSpacing(float spacing) {
        if (spacing > 0) {
            this.minimumHorizontalGap = spacing;
            this.minimumVerticalDistance = spacing;
        }
    }

	public Node getNode(Class<Node> nodeClass, GraphicsPanel panel, Camera camera, NodeGraph nodeGraph) {
		return null;
	}

	public Node cloneNode(Node parent, NodeGraph nodeGraph) {
		Node newNode = getNode((Class<Node>) parent.getClass(), parent.graphicsPanel, parent.getCamera(), nodeGraph);
		newNode.loadFromSaveString(parent.getSaveString());
		return newNode;
	}

	public boolean isDirectDescendant(Node parent, Node child) {
		for (Node.Port parentTerminal : parent.ports) {
			if (parentTerminal.isInput == false) {
				// Select Outputs of Parent
				for (Node.Port childTerminal : child.ports) {
					if (childTerminal.isInput == true) {
						// Select Inputs of Child
						if (childTerminal.getConnected() == parentTerminal) {
							return true;
						}
					}
				}
			}
		}

		return false;
	}

	public boolean isDirectAncestor(Node parent, Node child) {
		return isDirectDescendant(child, parent);
	}

	public ArrayList<Node> getAllOfType(Class<?> type) {
		ArrayList<Node> ancestors = new ArrayList<Node>();
		for (Node child : nodes) {
			if (child.getClass().equals(type)) {
				ancestors.add(child);
			}
		}
		return ancestors;
	}

	public void moveAbove(Node above, Node below) {
		if (nodes.contains(above) == false || nodes.contains(below) == false)
			return;
		nodes.remove(below);
		nodes.add(nodes.indexOf(above), below);
	}

	public void swap(Node above, Node below) {
		if (nodes.contains(above) == false || nodes.contains(below) == false)
			return;
		swap(nodes, nodes.indexOf(above), nodes.indexOf(below));
	}

	private static <T> void swap(ArrayList<T> list, int index1, int index2) {
		T temp = list.get(index1);
		list.set(index1, list.get(index2));
		list.set(index2, temp);
	}

	public ArrayList<Node> getDirectAncestors(Node node) {
		ArrayList<Node> ancestors = new ArrayList<Node>();
		for (Node child : nodes) {
			if (child == node)
				continue;
			if (isDirectAncestor(node, child)) {
				if (!ancestors.contains(child)) {
					ancestors.add(child);
				}
			}
		}
		return ancestors;
	}

	public ArrayList<Node> getDirectDescendents(Node node) {
		ArrayList<Node> descendents = new ArrayList<Node>();
		for (Node child : nodes) {
			if (child == node)
				continue;
			if (isDirectDescendant(node, child)) {
				if (!descendents.contains(child)) {
					descendents.add(child);
				}
			}
		}
		return descendents;
	}

	public ArrayList<Node> getAllDescendents(Node node) {
		ArrayList<Node> descendents = new ArrayList<Node>();
		for (Node child : nodes) {

			if (child == node)
				continue;
			if (isDirectDescendant(node, child)) {

				if (!descendents.contains(child)) {

					descendents.add(child);
					descendents.addAll(getAllDescendents(child));
				}
			}
		}
		return descendents;
	}

	public ArrayList<Node> getAllAncestors(Node node) {
		ArrayList<Node> ancestors = new ArrayList<Node>();
		for (Node child : nodes) {

			if (child == node)
				continue;
			if (isDirectAncestor(node, child)) {

				if (!ancestors.contains(child)) {

					ancestors.add(child);
					ancestors.addAll(getAllAncestors(child));
				}
			}
		}
		return ancestors;
	}

	public void resetDescendants(Node node) {
		node.reset();
		for (Node descendent : getAllDescendents(node)) {
			descendent.reset();
		}
	}

	public boolean areDescendantsDone(Node parent) {
		for (Node node : getAllDescendents(parent)) {

			if (!node.doneProcessing()) {

				return false;
			}
		}
		return true;
	}

	public GraphicsPanel getPanel() {
		return panel;
	}

	public void setPanel(GraphicsPanel panel) {
		this.panel = panel;
	}

	public Camera getCamera() {
		return camera;
	}

	public void setCamera(Camera camera) {
		this.camera = camera;
	}

	private boolean destroyed;
	public boolean readOnly;

	public boolean isDestroyed() {
		return destroyed;
	}

	public boolean isStopping() {
		return stop;
	}

	/**
	 * Arranges the graph with a Sugiyama-style layered layout. Connected components
	 * are laid out independently, directed cycles are condensed before ranking,
	 * barycenter sweeps reduce edge crossings, and an isotonic compaction pass keeps
	 * variable-sized nodes close without overlaps.
	 */
	public synchronized void autoArrangeNodes() {
		ArrayList<Node> layoutNodes = new ArrayList<>();
		for (Node node : new ArrayList<>(nodes)) {
			if (node != null && !node.isDestroyed()) {
				layoutNodes.add(node);
			}
		}
		if (layoutNodes.isEmpty()) {
			return;
		}

		HashMap<Node, Integer> nodeOrder = new HashMap<>();
		HashSet<Node> graphNodes = new HashSet<>(layoutNodes);
		HashMap<Node, ArrayList<Node>> outgoing = new HashMap<>();
		HashMap<Node, ArrayList<Node>> incoming = new HashMap<>();
		for (int i = 0; i < layoutNodes.size(); i++) {
			Node node = layoutNodes.get(i);
			nodeOrder.put(node, i);
			outgoing.put(node, new ArrayList<>());
			incoming.put(node, new ArrayList<>());
		}

		// Connections are stored on input terminals and point back to their source.
		for (Node target : layoutNodes) {
			HashSet<Node> sources = new HashSet<>();
			for (Node.Port terminal : target.ports) {
				if (!terminal.isInput || terminal.getConnected() == null) {
					continue;
				}
				Node source = terminal.getConnected().parentNode;
				if (source != target && graphNodes.contains(source) && sources.add(source)) {
					outgoing.get(source).add(target);
					incoming.get(target).add(source);
				}
			}
		}

		float originalMinX = Float.POSITIVE_INFINITY;
		float originalMinY = Float.POSITIVE_INFINITY;
		float originalMaxX = Float.NEGATIVE_INFINITY;
		float originalMaxY = Float.NEGATIVE_INFINITY;
		for (Node node : layoutNodes) {
			originalMinX = Math.min(originalMinX, node.bounds.position.x);
			originalMinY = Math.min(originalMinY, node.bounds.position.y);
			originalMaxX = Math.max(originalMaxX, node.bounds.position.x + nodeWidth(node));
			originalMaxY = Math.max(originalMaxY, node.bounds.position.y + nodeHeight(node));
		}
		float originalCenterX = (originalMinX + originalMaxX) / 2f;
		float originalCenterY = (originalMinY + originalMaxY) / 2f;

		ArrayList<ArrayList<Node>> components = findWeaklyConnectedComponents(layoutNodes, outgoing, incoming);
		ArrayList<ComponentLayout> layouts = new ArrayList<>();
		for (ArrayList<Node> component : components) {
			layouts.add(layoutComponent(component, outgoing, incoming, nodeOrder));
		}
		// Largest dependency groups are packed first; creation order breaks ties.
		Collections.sort(layouts, new Comparator<ComponentLayout>() {
			@Override
			public int compare(ComponentLayout first, ComponentLayout second) {
				int bySize = Integer.compare(second.nodes.size(), first.nodes.size());
				return bySize != 0 ? bySize : Integer.compare(first.firstNodeIndex, second.firstNodeIndex);
			}
		});
		float componentGapX = minimumHorizontalGap * 1.5f;
		float componentGapY = minimumVerticalDistance * 2f;
		double paddedArea = 0d;
		float widestComponent = 0f;
		for (ComponentLayout layout : layouts) {
			paddedArea += (layout.width + componentGapX) * (layout.height + componentGapY);
			widestComponent = Math.max(widestComponent, layout.width);
		}
		float targetRowWidth = Math.max(widestComponent, (float) Math.sqrt(paddedArea * 1.6d));
		float cursorX = 0f;
		float cursorY = 0f;
		float rowHeight = 0f;
		float packedWidth = 0f;

		for (ComponentLayout layout : layouts) {
			if (cursorX > 0f && cursorX + layout.width > targetRowWidth) {
				cursorX = 0f;
				cursorY += rowHeight + componentGapY;
				rowHeight = 0f;
			}
			for (Node node : layout.nodes) {
				Vector2D position = layout.positions.get(node);
				position.x += cursorX;
				position.y += cursorY;
			}
			packedWidth = Math.max(packedWidth, cursorX + layout.width);
			rowHeight = Math.max(rowHeight, layout.height);
			cursorX += layout.width + componentGapX;
		}
		float packedHeight = cursorY + rowHeight;
		float shiftX = originalCenterX - packedWidth / 2f;
		float shiftY = originalCenterY - packedHeight / 2f;
		float snapSize = Camera.GRIDSIZE / Node.SNAP_PRECISSION;

		for (ComponentLayout layout : layouts) {
			for (Node node : layout.nodes) {
				Vector2D position = layout.positions.get(node);
				float x = position.x + shiftX;
				float y = position.y + shiftY;
				if (node.snap) {
					x = roundTo(x, snapSize);
					y = roundTo(y, snapSize);
				}
				node.bounds.position.x = x;
				node.bounds.position.y = y;
			}
		}
		changed = true;
	}

	private ComponentLayout layoutComponent(ArrayList<Node> component,
			HashMap<Node, ArrayList<Node>> outgoing, HashMap<Node, ArrayList<Node>> incoming,
			HashMap<Node, Integer> nodeOrder) {
		ArrayList<ArrayList<Node>> stronglyConnected = findStronglyConnectedComponents(component, outgoing, incoming,
				nodeOrder);
		HashMap<Node, Integer> componentOf = new HashMap<>();
		int[] firstNodeInScc = new int[stronglyConnected.size()];
		for (int scc = 0; scc < stronglyConnected.size(); scc++) {
			firstNodeInScc[scc] = Integer.MAX_VALUE;
			for (Node node : stronglyConnected.get(scc)) {
				componentOf.put(node, scc);
				firstNodeInScc[scc] = Math.min(firstNodeInScc[scc], nodeOrder.get(node));
			}
		}

		ArrayList<HashSet<Integer>> sccOutgoing = new ArrayList<>();
		int[] indegree = new int[stronglyConnected.size()];
		for (int i = 0; i < stronglyConnected.size(); i++) {
			sccOutgoing.add(new HashSet<>());
		}
		for (Node source : component) {
			int sourceScc = componentOf.get(source);
			for (Node target : outgoing.get(source)) {
				int targetScc = componentOf.get(target);
				if (sourceScc != targetScc && sccOutgoing.get(sourceScc).add(targetScc)) {
					indegree[targetScc]++;
				}
			}
		}

		PriorityQueue<Integer> ready = new PriorityQueue<>(new Comparator<Integer>() {
			@Override
			public int compare(Integer first, Integer second) {
				return Integer.compare(firstNodeInScc[first], firstNodeInScc[second]);
			}
		});
		for (int scc = 0; scc < indegree.length; scc++) {
			if (indegree[scc] == 0) {
				ready.add(scc);
			}
		}
		int[] rankByScc = new int[stronglyConnected.size()];
		while (!ready.isEmpty()) {
			int scc = ready.remove();
			for (int target : sccOutgoing.get(scc)) {
				rankByScc[target] = Math.max(rankByScc[target], rankByScc[scc] + 1);
				if (--indegree[target] == 0) {
					ready.add(target);
				}
			}
		}

		HashMap<Node, Integer> rankByNode = new HashMap<>();
		int maximumRank = 0;
		for (Node node : component) {
			int rank = rankByScc[componentOf.get(node)];
			rankByNode.put(node, rank);
			maximumRank = Math.max(maximumRank, rank);
		}
		ArrayList<ArrayList<Node>> layers = new ArrayList<>();
		for (int rank = 0; rank <= maximumRank; rank++) {
			layers.add(new ArrayList<>());
		}
		for (Node node : component) {
			layers.get(rankByNode.get(node)).add(node);
		}
		for (ArrayList<Node> layer : layers) {
			Collections.sort(layer, new Comparator<Node>() {
				@Override
				public int compare(Node first, Node second) {
					int byY = Float.compare(first.bounds.position.y, second.bounds.position.y);
					return byY != 0 ? byY : Integer.compare(nodeOrder.get(first), nodeOrder.get(second));
				}
			});
		}

		minimizeEdgeCrossings(layers, incoming, outgoing, rankByNode, nodeOrder);

		HashMap<Node, Vector2D> positions = new HashMap<>();
		float x = 0f;
		for (ArrayList<Node> layer : layers) {
			float widest = 0f;
			for (Node node : layer) {
				widest = Math.max(widest, nodeWidth(node));
			}
			float layerHeight = -minimumVerticalDistance;
			for (Node node : layer) {
				layerHeight += nodeHeight(node) + minimumVerticalDistance;
			}
			float y = -Math.max(0f, layerHeight) / 2f;
			for (Node node : layer) {
				positions.put(node, new Vector2D(x + (widest - nodeWidth(node)) / 2f, y));
				y += nodeHeight(node) + minimumVerticalDistance;
			}
			x += widest + minimumHorizontalGap;
		}

		for (int pass = 0; pass < 5; pass++) {
			for (int rank = 1; rank < layers.size(); rank++) {
				compactLayerNearNeighbors(layers.get(rank), incoming, positions);
			}
			for (int rank = layers.size() - 2; rank >= 0; rank--) {
				compactLayerNearNeighbors(layers.get(rank), outgoing, positions);
			}
		}

		float minX = Float.POSITIVE_INFINITY;
		float minY = Float.POSITIVE_INFINITY;
		float maxX = Float.NEGATIVE_INFINITY;
		float maxY = Float.NEGATIVE_INFINITY;
		for (Node node : component) {
			Vector2D position = positions.get(node);
			minX = Math.min(minX, position.x);
			minY = Math.min(minY, position.y);
			maxX = Math.max(maxX, position.x + nodeWidth(node));
			maxY = Math.max(maxY, position.y + nodeHeight(node));
		}
		for (Node node : component) {
			Vector2D position = positions.get(node);
			position.x -= minX;
			position.y -= minY;
		}

		int firstNodeIndex = Integer.MAX_VALUE;
		for (Node node : component) {
			firstNodeIndex = Math.min(firstNodeIndex, nodeOrder.get(node));
		}
		return new ComponentLayout(component, positions, maxX - minX, maxY - minY, firstNodeIndex);
	}

	private ArrayList<ArrayList<Node>> findWeaklyConnectedComponents(ArrayList<Node> layoutNodes,
			HashMap<Node, ArrayList<Node>> outgoing, HashMap<Node, ArrayList<Node>> incoming) {
		ArrayList<ArrayList<Node>> components = new ArrayList<>();
		HashSet<Node> visited = new HashSet<>();
		for (Node seed : layoutNodes) {
			if (!visited.add(seed)) {
				continue;
			}
			ArrayList<Node> component = new ArrayList<>();
			ArrayDeque<Node> queue = new ArrayDeque<>();
			queue.add(seed);
			while (!queue.isEmpty()) {
				Node node = queue.removeFirst();
				component.add(node);
				for (Node neighbor : outgoing.get(node)) {
					if (visited.add(neighbor)) {
						queue.addLast(neighbor);
					}
				}
				for (Node neighbor : incoming.get(node)) {
					if (visited.add(neighbor)) {
						queue.addLast(neighbor);
					}
				}
			}
			components.add(component);
		}
		return components;
	}

	private ArrayList<ArrayList<Node>> findStronglyConnectedComponents(ArrayList<Node> component,
			HashMap<Node, ArrayList<Node>> outgoing, HashMap<Node, ArrayList<Node>> incoming,
			HashMap<Node, Integer> nodeOrder) {
		ArrayList<Node> finishOrder = new ArrayList<>();
		HashSet<Node> visited = new HashSet<>();
		for (Node seed : component) {
			if (!visited.add(seed)) {
				continue;
			}
			ArrayDeque<DepthFirstFrame> stack = new ArrayDeque<>();
			stack.push(new DepthFirstFrame(seed));
			while (!stack.isEmpty()) {
				DepthFirstFrame frame = stack.peek();
				ArrayList<Node> children = outgoing.get(frame.node);
				if (frame.nextChild < children.size()) {
					Node child = children.get(frame.nextChild++);
					if (visited.add(child)) {
						stack.push(new DepthFirstFrame(child));
					}
				} else {
					finishOrder.add(frame.node);
					stack.pop();
				}
			}
		}

		ArrayList<ArrayList<Node>> result = new ArrayList<>();
		visited.clear();
		for (int i = finishOrder.size() - 1; i >= 0; i--) {
			Node seed = finishOrder.get(i);
			if (!visited.add(seed)) {
				continue;
			}
			ArrayList<Node> stronglyConnected = new ArrayList<>();
			ArrayDeque<Node> stack = new ArrayDeque<>();
			stack.push(seed);
			while (!stack.isEmpty()) {
				Node node = stack.pop();
				stronglyConnected.add(node);
				for (Node parent : incoming.get(node)) {
					if (visited.add(parent)) {
						stack.push(parent);
					}
				}
			}
			Collections.sort(stronglyConnected, new Comparator<Node>() {
				@Override
				public int compare(Node first, Node second) {
					return Integer.compare(nodeOrder.get(first), nodeOrder.get(second));
				}
			});
			result.add(stronglyConnected);
		}
		return result;
	}

	private void minimizeEdgeCrossings(ArrayList<ArrayList<Node>> layers,
			HashMap<Node, ArrayList<Node>> incoming, HashMap<Node, ArrayList<Node>> outgoing,
			HashMap<Node, Integer> rankByNode, HashMap<Node, Integer> nodeOrder) {
		HashMap<Node, Integer> positionInLayer = new HashMap<>();
		refreshLayerPositions(layers, positionInLayer);
		for (int pass = 0; pass < 8; pass++) {
			for (int rank = 1; rank < layers.size(); rank++) {
				sortLayerByBarycenter(layers.get(rank), incoming, rank, true, rankByNode, positionInLayer,
						nodeOrder);
				refreshLayerPositions(layers, positionInLayer);
			}
			for (int rank = layers.size() - 2; rank >= 0; rank--) {
				sortLayerByBarycenter(layers.get(rank), outgoing, rank, false, rankByNode, positionInLayer,
						nodeOrder);
				refreshLayerPositions(layers, positionInLayer);
			}
		}
	}

	private void sortLayerByBarycenter(ArrayList<Node> layer, HashMap<Node, ArrayList<Node>> adjacent,
			int rank, boolean useEarlierRanks, HashMap<Node, Integer> rankByNode,
			HashMap<Node, Integer> positionInLayer, HashMap<Node, Integer> nodeOrder) {
		ArrayList<NodeScore> scores = new ArrayList<>();
		for (int currentPosition = 0; currentPosition < layer.size(); currentPosition++) {
			Node node = layer.get(currentPosition);
			ArrayList<Integer> neighborPositions = new ArrayList<>();
			for (Node neighbor : adjacent.get(node)) {
				int neighborRank = rankByNode.get(neighbor);
				if ((useEarlierRanks && neighborRank < rank) || (!useEarlierRanks && neighborRank > rank)) {
					neighborPositions.add(positionInLayer.get(neighbor));
				}
			}
			Collections.sort(neighborPositions);
			double score = currentPosition;
			if (!neighborPositions.isEmpty()) {
				int middle = neighborPositions.size() / 2;
				score = neighborPositions.size() % 2 == 0
						? (neighborPositions.get(middle - 1) + neighborPositions.get(middle)) / 2d
						: neighborPositions.get(middle);
			}
			scores.add(new NodeScore(node, score, currentPosition, nodeOrder.get(node)));
		}
		Collections.sort(scores, new Comparator<NodeScore>() {
			@Override
			public int compare(NodeScore first, NodeScore second) {
				int byScore = Double.compare(first.score, second.score);
				if (byScore != 0) {
					return byScore;
				}
				int byPreviousPosition = Integer.compare(first.previousPosition, second.previousPosition);
				return byPreviousPosition != 0 ? byPreviousPosition : Integer.compare(first.nodeOrder, second.nodeOrder);
			}
		});
		layer.clear();
		for (NodeScore score : scores) {
			layer.add(score.node);
		}
	}

	private void refreshLayerPositions(ArrayList<ArrayList<Node>> layers, HashMap<Node, Integer> positions) {
		for (ArrayList<Node> layer : layers) {
			for (int i = 0; i < layer.size(); i++) {
				positions.put(layer.get(i), i);
			}
		}
	}

	private void compactLayerNearNeighbors(ArrayList<Node> layer, HashMap<Node, ArrayList<Node>> adjacent,
			HashMap<Node, Vector2D> positions) {
		int count = layer.size();
		if (count == 0) {
			return;
		}
		float[] offsets = new float[count];
		double[] blockMeans = new double[count];
		int[] blockStarts = new int[count];
		int[] blockEnds = new int[count];
		int[] blockWeights = new int[count];
		int blockCount = 0;

		for (int i = 0; i < count; i++) {
			Node node = layer.get(i);
			if (i > 0) {
				offsets[i] = offsets[i - 1] + nodeHeight(layer.get(i - 1)) + minimumVerticalDistance;
			}
			ArrayList<Float> neighborCenters = new ArrayList<>();
			for (Node neighbor : adjacent.get(node)) {
				Vector2D neighborPosition = positions.get(neighbor);
				if (neighborPosition != null) {
					neighborCenters.add(neighborPosition.y + nodeHeight(neighbor) / 2f);
				}
			}
			Collections.sort(neighborCenters);
			float desiredCenter = positions.get(node).y + nodeHeight(node) / 2f;
			if (!neighborCenters.isEmpty()) {
				int middle = neighborCenters.size() / 2;
				desiredCenter = neighborCenters.size() % 2 == 0
						? (neighborCenters.get(middle - 1) + neighborCenters.get(middle)) / 2f
						: neighborCenters.get(middle);
			}
			double transformedTop = desiredCenter - nodeHeight(node) / 2d - offsets[i];
			blockMeans[blockCount] = transformedTop;
			blockStarts[blockCount] = i;
			blockEnds[blockCount] = i;
			blockWeights[blockCount] = 1;
			blockCount++;

			// Pool-adjacent-violators gives the closest non-overlapping placement.
			while (blockCount > 1 && blockMeans[blockCount - 2] > blockMeans[blockCount - 1]) {
				int left = blockCount - 2;
				int right = blockCount - 1;
				int combinedWeight = blockWeights[left] + blockWeights[right];
				blockMeans[left] = (blockMeans[left] * blockWeights[left] + blockMeans[right] * blockWeights[right])
						/ combinedWeight;
				blockEnds[left] = blockEnds[right];
				blockWeights[left] = combinedWeight;
				blockCount--;
			}
		}

		for (int block = 0; block < blockCount; block++) {
			for (int i = blockStarts[block]; i <= blockEnds[block]; i++) {
				positions.get(layer.get(i)).y = (float) blockMeans[block] + offsets[i];
			}
		}
	}

	private float nodeWidth(Node node) {
		return Math.max(1f, node.bounds.size.x);
	}

	private float nodeHeight(Node node) {
		return Math.max(1f, node.bounds.size.y);
	}

	private static final class ComponentLayout {
		final ArrayList<Node> nodes;
		final HashMap<Node, Vector2D> positions;
		final float width;
		final float height;
		final int firstNodeIndex;

		ComponentLayout(ArrayList<Node> nodes, HashMap<Node, Vector2D> positions, float width, float height,
				int firstNodeIndex) {
			this.nodes = nodes;
			this.positions = positions;
			this.width = width;
			this.height = height;
			this.firstNodeIndex = firstNodeIndex;
		}
	}

	private static final class DepthFirstFrame {
		final Node node;
		int nextChild;

		DepthFirstFrame(Node node) {
			this.node = node;
		}
	}

	private static final class NodeScore {
		final Node node;
		final double score;
		final int previousPosition;
		final int nodeOrder;

		NodeScore(Node node, double score, int previousPosition, int nodeOrder) {
			this.node = node;
			this.score = score;
			this.previousPosition = previousPosition;
			this.nodeOrder = nodeOrder;
		}
	}

	/**
	 * Rounds a number to the nearest multiple of a given base value.
	 * 
	 * @param number The number to round
	 * @param base   The base value to round to
	 * @return The rounded number
	 */
	private float roundTo(float number, float base) {
		if (base == 0) {
			return number;
		}

		// First round to the nearest multiple of base using Math.round
		float rounded = Math.round(number / base) * base;

		// Handle floating point precision issues
		rounded = Math.round(rounded * 1000f) / 1000f;

		return rounded;
	}

}
