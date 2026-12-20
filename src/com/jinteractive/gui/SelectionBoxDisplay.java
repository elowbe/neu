package com.jinteractive.gui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.util.ArrayList;
import java.util.HashMap;

import com.jinteractive.gui.nodes.Node.Port;
import com.jinteractive.gui.nodes.Node;
import com.jinteractive.gui.nodes.NodeGraph;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.math.Vector2D;

public class SelectionBoxDisplay extends Display implements KeyListener {
	String name;
	public ArrayList<Display> contained = new ArrayList<Display>();

	public SelectionBoxDisplay(GraphicsPanel panel, Camera camera, String name, Box box, Color color) {
		super(panel, camera, box);
		this.name = name;
		if (name == null) {
			this.name = "";
		}
		graphicsPanel.addKeyListener(this);
		visible = true;
		focusable = false;
		movable = false;
		hoverable = false;
	}

	public void draw(Graphics2D g2d) {
		snap = true;
		Vector2D min = new Vector2D(Float.MAX_VALUE, Float.MAX_VALUE);
		Vector2D max = new Vector2D(-Float.MAX_VALUE, -Float.MAX_VALUE);
		setMouseHold(false);
		g2d.setStroke(new BasicStroke(2 ));
		boolean mouseHold = false;
		for (Display display : contained) {
			if (!isActiveSelectionMember(display)) {
				continue;
			}
			if (display.getBounds().getX() < min.x) {
				min.x = display.getBounds().getX();
			}
			if (display.getBounds().getY() < min.y) {
				min.y = display.getBounds().getY();
			}

			if (display.getBounds().getX() + display.getBounds().getWidth() > max.x) {
				max.x = display.getBounds().getX()+ display.getBounds().getWidth();
			}
			if (display.getBounds().getY()+ display.getBounds().getHeight() > max.y) {
				max.y = display.getBounds().getY() + display.getBounds().getHeight();
			}
			mouseHold |= display.isMouseHold();

		}
		if (min.x == Float.MAX_VALUE) {
			bounds.size.set(0, 0);
			return;
		}
		for (Display display : contained) {
			if (!isActiveSelectionMember(display)) {
				display.setMouseHold(false);
				continue;
			}
			display.setMouseHold(mouseHold && graphicsPanel.getInputController().lmd);
			display.drawSelectionBox = true;
		}
		 bounds.position.set(min);
		 bounds.size.set(max.sub(min).abs());
	}

	protected boolean isActiveSelectionMember(Display display) {
		return display != null && !display.isDestroyed() && display.isEffectivelyVisible()
				&& display.getCamera() == getCamera();
	}

	public void deselect() {
		for (Display display : contained) {
			display.drawSelectionBox = false;
			display.setMouseHold(false);
		}
		contained.clear();
	}

	public ArrayList<Display> select() {
		deselect();

		for (int i = 0; i < graphicsPanel.getDisplays().size(); i++) {
			Display display = graphicsPanel.getDisplays().get(i);
			if (isActiveSelectionMember(display) && display.boxSelectable
					&& bounds.getRectangle().intersects(display.bounds.getRectangle())) {
				if (filter(display)) {
					contained.add(display);
				}
			}
		}
		return contained;
	}

	public ArrayList<Display> clipboard = new ArrayList<Display>();
	public HashMap<Node, String> clipboardConnections = new HashMap<Node, String>();

	public void cut() {
		if (Display.getFocused() instanceof InputDisplay)
			return;
		copy();
		delete();
	}

	public void copy() {
		if (Display.getFocused() instanceof InputDisplay)
			return;
		clipboard.clear();
		clipboardConnections.clear();
		for (Display display : contained) {
			if (isActiveSelectionMember(display) && filter(display)) {
				clipboard.add(display);
			}
		}
		for (Display display : clipboard) {
			if (display instanceof Node) {
				clipboardConnections.put((Node) display, ((Node) display).getConnections(clipboard));
			}
		}
	}

	public NodeGraph mainNodeGraph;

	public void paste() {
		if (Display.getFocused() instanceof InputDisplay)
			return;
		Vector2D difference = null;
		ArrayList<Node> oldNodes = new ArrayList<Node>();
		ArrayList<Node> newNodes = new ArrayList<Node>();
		for (Display display : clipboard) {
			if (difference == null) {
				difference = display.bounds.position.sub(display.getCamera().getWorldMouse());
			}
			if (display instanceof Node) {
				Node node = (Node) display;
				Node newNode = node.nodeGraph.cloneNode(node, mainNodeGraph);
				oldNodes.add(node);
				newNodes.add(newNode);
				newNode.bounds.position = newNode.bounds.position.sub(difference);
				graphicsPanel.addDisplay(newNode);

			} else {
				handlePaste(display, difference);
			}
		}
		for (Node oldNode : oldNodes) {
			String connectionSaveString = clipboardConnections.get(oldNode).trim();
			if (connectionSaveString.length() == 0)
				continue;
			// System.out.println(connectionSaveString);
			String[] pairs = connectionSaveString.split(",");
			// Console.log("connecting... " + Arrays.toString(pairs));
			if (pairs.length == 0)
				continue;
			for (String connectionString : pairs) {
				String[] split = connectionString.split(">");
				// Console.log("connecting... " + Arrays.toString(split));
				String inputConnection[] = split[0].split(":");
				String outputConnection[] = split[1].split(":");
				int inputIndex = Integer.valueOf(inputConnection[0]);
				int outputIndex = Integer.valueOf(outputConnection[0]);
				if (inputIndex < 0 || outputIndex < 0)
					continue;
				// try to connect by name
				Node inputNode = (Node) newNodes.get(inputIndex);
				Port inputTerminal = inputNode.getPort(inputConnection[1]);
				if (inputTerminal == null || inputTerminal.isInput == false)
					continue;

				Node outputNode = (Node) newNodes.get(outputIndex);
				Port outputTerminal = outputNode.getPort(outputConnection[1]);
				if (outputTerminal == null || outputTerminal.isInput == true)
					continue;

				inputTerminal.setConnected(outputTerminal);

			}
		}
		deselect();
		contained.addAll(newNodes);
	}

	public void handlePaste(Display display, Vector2D difference) {

	}

	public void delete() {

		for (Display display : new ArrayList<Display>(contained))
			if (isActiveSelectionMember(display) && filter(display))
				display.destroy();
		deselect();
	}

	public boolean filter(Display display) {
		return true;
	}

	public boolean onScreen() {
		return true;
	}

	public void think(Float delta) {
	}

	public void onFocus() {
	}

	public void onMouseDown(Vector2D mouse, ButtonType button) {
		if (!bounds.contains(mouse) && button == ButtonType.LEFT && Display.getHovered() == null) {
			deselect();
		}
	}

	public void onMouseUp(Vector2D mouse, ButtonType button) {
		
		if (button == ButtonType.MIDDLE) {
			for (Display display : contained) {
				display.setMouseHold(false);
			}
		}
	}

	public void onScroll(Vector2D mouse, int amount) {
	}

	@Override
	public void keyPressed(KeyEvent arg0) {
	}

	@Override
	public void keyReleased(KeyEvent e) {
		boolean controlButton = e.isControlDown();
		if (Settings.isMac()) {
			controlButton = e.isMetaDown();
		}
		if (clipboard.size() > 0) {
			if ((e.getKeyCode() == KeyEvent.VK_V) && controlButton) {
				paste();
			}
		}

		if (contained.size() == 0)
			return;
		int key = e.getKeyCode();

		if ((e.getKeyCode() == KeyEvent.VK_C) && controlButton) {
			copy();
		}
		if ((e.getKeyCode() == KeyEvent.VK_X) && controlButton) {
			cut();
		}
		if ((e.getKeyCode() == KeyEvent.VK_DELETE)) {
			delete();
		}

	}

	@Override
	public void keyTyped(KeyEvent arg0) {
	}

}
