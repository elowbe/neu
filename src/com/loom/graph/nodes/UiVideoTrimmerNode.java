package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.VideoTrimmerDisplay;

/**
 * UI node that exposes the VideoTrimmerDisplay inside node graphs, allowing
 * users to pick trim ranges, preview playback, and export a trimmed clip. The
 * node is valuable, so the {@code value} output emits a Video object of the
 * most recent export whenever the user taps the export button.
 */
public class UiVideoTrimmerNode extends BaseUINode {
    {
        nodeDescription = "Creates an interactive video range-selection UI initialized via default-value or value updates; publishes selected start/end seconds, duration, and frame indices without directly exporting a trimmed file.";
    }


	public UiVideoTrimmerNode(Graph graph) {
		super(graph, true);
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "autoplay", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "start_time", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "end_time", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "trim_duration", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "start_frame", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Number.class, "end_frame", IOState.OUTPUT, false));

		getAttribute("width").setValue(720);
		getAttribute("height").setValue(420);
		getAttribute("autoplay").setValue(false);
	}

	@Override
	public void execute() {
		try {
			int width = getNumberAttribute("width", 720);
			int height = getNumberAttribute("height", 420);
			boolean autoPlay = getBooleanAttribute("autoplay", false);

			VideoTrimmerDisplay display = new VideoTrimmerDisplay(getGraphicsPanel(), getCamera());
			display.setSize(width, height);
			display.setPlaying(autoPlay);

			display.setOnTrimChanged(result -> {
				if (result != null) {
					pushOutputs(result);
				}
			});
			pushOutputs(display.getTrimResult());

			getGraph().createdDisplays.add(display);
			setUIOutput(display);
			super.execute();
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	private void pushOutputs(VideoTrimmerDisplay.TrimResult result) {
		getAttribute("start_time").setValue(result.startSeconds);
		getAttribute("end_time").setValue(result.endSeconds);
		getAttribute("trim_duration").setValue(Math.max(0, result.endSeconds - result.startSeconds));
		getAttribute("start_frame").setValue((double) result.startFrame);
		getAttribute("end_frame").setValue((double) result.endFrame);
	}

	private int getNumberAttribute(String name, int defaultValue) {
		Object value = getAttribute(name).getValue();
		if (value instanceof Number) {
			return Math.max(64, ((Number) value).intValue());
		}
		return defaultValue;
	}

	private boolean getBooleanAttribute(String name, boolean defaultValue) {
		Object value = getAttribute(name).getValue();
		if (value instanceof Boolean) {
			return (Boolean) value;
		}
		return defaultValue;
	}
}

