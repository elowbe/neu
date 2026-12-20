package com.loom.graph.nodes;

import java.awt.Color;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import com.jinteractive.main.Camera;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.graph.BaseUINode;
import com.jinteractive.gui.neo.NeoButtonDisplay;

public class UiButtonNode extends BaseUINode {
    {
        nodeDescription = "Creates a labeled button with optional width/color. A click pulses onClick and resets/runs its downstream branch, temporarily disabling the button until that branch finishes.";
    }


	public UiButtonNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, String.class, "text", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "color", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onClick", IOState.OUTPUT, false));

	}

	@Override
	public void execute() {
		ArrayList<Node> descendants = getGraph().getAllDescendants(getAttribute("onClick"));

		String text = getAttribute("text").getValue() != null ? getAttribute("text").getValue().toString() : "";
		NeoButtonDisplay button = new NeoButtonDisplay(getCamera(), getFont(), text);
		
		// Set preferred width if provided
		Number widthInput = getAttributeValueAs("width", Number.class);
		if (widthInput != null) {
			button.setPreferredWidth(widthInput.intValue());
		}
		
		// Set color if provided
		Object colorInput = getAttribute("color").getValue();
		if (colorInput != null) {
			Color color = parseColor(colorInput);
			if (color != null) {
				button.setBackgroundColor(color);
			}
		}
		
		getGraph().createdDisplays.add(button);
		button.callback = () -> {

			new Thread(() -> {
				if (button.isEnabled() == false)
					return;
				button.setEnabled(false);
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
					getAttribute("onClick").setValue(true);
					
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
					button.setEnabled(true);
					getAttribute("onClick").setValue(null);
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
		if(node == this) {
			Attribute attr = getAttribute("onClick");
			ArrayList<Attribute> connected = node.getGraph().getAllConnected(attr);

			for (Attribute connectedAttr : connected) {
				Node child = connectedAttr.parent;
				if (descendants.add(child)) {
					getAllDescendantsRecursive(child, descendants);
				}
			}
		}else {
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
	
	/**
	 * Parse color from various input types (String hex, Color object, etc.)
	 */
	private Color parseColor(Object colorInput) {
		if (colorInput == null) {
			return null;
		}
		
		try {
			// If it's already a Color object
			if (colorInput instanceof Color) {
				return (Color) colorInput;
			}
			
			// If it's a String
			if (colorInput instanceof String) {
				String colorStr = ((String) colorInput).trim();
				if (colorStr.isEmpty()) {
					return null;
				}
				
				// Support hex strings like "#RRGGBB" or "0xRRGGBB"
				if (colorStr.startsWith("#")) {
					return Color.decode(colorStr);
				} else if (colorStr.startsWith("0x") || colorStr.startsWith("0X")) {
					return Color.decode(colorStr);
				} else {
					// Try to get color by name using reflection (e.g., "RED", "BLUE")
					try {
						return (Color) Color.class.getField(colorStr.toUpperCase()).get(null);
					} catch (NoSuchFieldException | IllegalAccessException e) {
						// If not a constant name, try parsing as hex without prefix
						if (colorStr.length() == 6) {
							return Color.decode("#" + colorStr);
						}
					}
				}
			}
			
			// If it's a Number (treat as RGB int)
			if (colorInput instanceof Number) {
				int rgb = ((Number) colorInput).intValue();
				return new Color(rgb);
			}
		} catch (Exception e) {
			// If color parsing fails, return null to use default
			System.err.println("Invalid color format: " + colorInput);
		}
		
		return null;
	}
	
}
