package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Font;
import java.util.ArrayList;

import com.jinteractive.main.Colors;
import com.jinteractive.main.GraphicsPanel;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.jinteractive.gui.callbacks.TextInputCallback;
import com.jinteractive.gui.neo.CodeEditorDisplay;
import com.jinteractive.gui.neo.NeoLabelDisplay;
import com.jinteractive.gui.neo.NeoTextEditor;

public class UiTextEditorNode extends BaseUINode {
    {
        nodeDescription = "Creates a multiline code/text editor with configurable rows/columns and continuously publishes text. Control+newline triggers onNewLine and reruns its downstream branch.";
    }


	public UiTextEditorNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "columns", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "rows", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onNewLine", IOState.OUTPUT, false));

		setAttributeValue("columns", 25);
		setAttributeValue("rows", 3);
	}

	@Override
	public void execute() {
		Font font = getAttributeValueAs("font", Font.class);
		int columns = getAttributeValueAs("columns", Integer.class);
		int rows = getAttributeValueAs("rows", Integer.class);
		String label = getAttributeValueAs("label", String.class);
		ArrayList<Node> descendants = getGraph().getAllDescendants(getAttribute("onNewLine"));
		CodeEditorDisplay editor = new CodeEditorDisplay(getCamera().graphicsPanel, label, columns, rows, font);
		Node thisNode = this;
		editor.callback = new TextInputCallback() {
			@Override
			public void onType(char c) {
				// TODO Auto-generated method stub
			}

			@Override
			public void onNewLine(boolean isControlDown, boolean isShiftDown, boolean isAltDown) {
				if (!isControlDown) {
					return;
				}
				
				new Thread(() -> {
					try {
						for (Node n : descendants) {
							if (n != thisNode) {
								n.locked = true;
							}
						}
						for (Node n : descendants) {
							if (n != thisNode) {
								n.reset();
							}
						}
						for (Node n : descendants) {
							if (n != thisNode) {
								n.onGraphReset();
							}
						}
						for (Node n : descendants) {
							if (n != thisNode) {
								n.locked = false;
							}
						}

						setAttributeValue("onNewLine", true);
						editor.selectAll();
						while (areDescendantsDone() == false) {
							try {
								Thread.sleep(10);
							} catch (InterruptedException e) {
								e.printStackTrace();
							}
						}
					} finally {
						setAttributeValue("onNewLine", null);
					}
				}).start();
			}

			@Override
			public void act(String text) {
				// TODO Auto-generated method stub
			}
		};
		setUIOutput(editor);

		getGraph().createdDisplays.add(editor);
		super.execute();
		while (getGraph().isRunning && !editor.isDestroyed()) {
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				e.printStackTrace();
			}
		}
	}
}
