package com.loom.graph.nodes;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import com.jinteractive.main.Camera;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.BaseUINode;
import com.jinteractive.gui.neo.MenuBarDisplay;
import com.jinteractive.gui.neo.MenuBarButtonDisplay;
import com.jinteractive.gui.neo.NeoButtonDisplay;

public class UiMenuButtonNode extends BaseUINode {
    {
        nodeDescription = "Creates a labeled menu button under a MenuBarDisplay, splitting options on commas/newlines. Selection publishes the chosen option on onSelect and runs its downstream branch.";
    }


	public UiMenuButtonNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, String.class, "text", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "options", IOState.INPUT, true));

		addAttribute(new Attribute(this, String.class, "onSelect", IOState.OUTPUT, false));

	}

	@Override
	public void execute() {
		ArrayList<Node> descendants = getGraph().getAllDescendants(getAttribute("onSelect"));
		String[] options = getAttributeValueAs("options", String.class).replace("\n", ",").split(",");
		MenuBarButtonDisplay button = new MenuBarButtonDisplay((MenuBarDisplay) getParent(),
				getAttribute("text").getValue().toString(), getFont(), options, null);
		getGraph().createdDisplays.add(button);
		button.menuOptions.callback =  (option) -> {
			new Thread(() -> {
				
				try {
					for (Node n : descendants) {
						if (n != this) {
							n.locked = true;
						}
					}
					for (Node n : descendants) {
						if (n != this) {
							n.reset();
						}
					}
					for (Node n : descendants) {
						if (n != this) {
							n.onGraphReset();
						}
					}
					for (Node n : descendants) {
						if (n != this) {
							n.locked = false;
						}
					}
					getAttribute("onSelect").setValue(option);

//					for (Node n : descendants) {
//						n.reset();
//						n.setInputs();
//						n.complete = false;
//						n.calculating = false;
//					}

					while (areDescendantsDone() == false) {
						try {
							Thread.sleep(10);
						} catch (InterruptedException e) {
							e.printStackTrace();
						}
					}
				} finally {
					
					getAttribute("onSelect").setValue(null);
				}
			}).start();

		};
		setUIOutput(button);
		getAttribute("_sync").setValue("");
		super.execute();
		while (getGraph().isRunning && button.isDestroyed() == false) {

			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				e.printStackTrace();
			}

		}

	}

	public ArrayList<Node> getAllDescendants() {
		Set<Node> descendants = new HashSet<>();
		getAllDescendantsRecursive(this, descendants);
		return new ArrayList<>(descendants);
	}

	private void getAllDescendantsRecursive(Node node, Set<Node> descendants) {
		if (node == this) {
			Attribute attr = getAttribute("onClick");
			ArrayList<Attribute> connected = node.getGraph().getAllConnected(attr);

			for (Attribute connectedAttr : connected) {
				Node child = connectedAttr.parent;
				if (descendants.add(child)) {
					getAllDescendantsRecursive(child, descendants);
				}
			}
		} else {
			for (Attribute attr : node.getAttributes()) {
				if (attr.isOutput()) {
					ArrayList<Attribute> connected = node.getGraph().getAllConnected(attr);

					for (Attribute connectedAttr : connected) {
						Node child = connectedAttr.parent;
						if (descendants.add(child)) {
							getAllDescendantsRecursive(child, descendants);
						}
					}
				}
			}
		}

	}

	public boolean areDescendantsDone() {
		ArrayList<Node> descendants = getAllDescendants();
		for (Node node : descendants) {
			if (node.complete == false) {
				return false;
			}
		}
		return true;
	}
}
