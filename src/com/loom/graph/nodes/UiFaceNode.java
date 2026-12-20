package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.Font;

import com.jinteractive.gui.ContainerDisplay;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.gui.LoomUiTheme;
import com.jinteractive.gui.neo.AIFaceDisplay;

public class UiFaceNode extends BaseUINode {
    {
        nodeDescription = "Creates an animated AI face display showing supplied text/message with configurable size, facial colors, and playback speed; accepts value changes through the shared UI value interface.";
    }


	public UiFaceNode(Graph graph) {
		super(graph, true);

		// Add attributes for configuring the AI face
		addAttribute(new Attribute(this, String.class, "label", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "text", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "message", IOState.INPUT, false)); // Alternative input name

		// Size and scaling controls
		addAttribute(new Attribute(this, Integer.class, "targetWidth", IOState.INPUT, false));
		addAttribute(new Attribute(this, Integer.class, "targetHeight", IOState.INPUT, false));

		// Color customization
		addAttribute(new Attribute(this, Color.class, "eyeColor", IOState.INPUT, false));
		addAttribute(new Attribute(this, Color.class, "pupilColor", IOState.INPUT, false));
		addAttribute(new Attribute(this, Color.class, "mouthColor", IOState.INPUT, false));
		addAttribute(new Attribute(this, Color.class, "eyebrowColor", IOState.INPUT, false));

		// Animation controls
		addAttribute(new Attribute(this, Float.class, "playbackSpeed", IOState.INPUT, false));

		// Set default values
		getAttribute("text").setValue("");
		getAttribute("message").setValue("");
		getAttribute("label").setValue("AI Assistant");
		getAttribute("targetWidth").setValue(400);
		getAttribute("targetHeight").setValue(300);
		getAttribute("playbackSpeed").setValue(1.0f);
	}

	@Override
    public void execute() {
        // Get attribute values
        String label = getAttributeValueAs("label", String.class);
        String text = getAttributeValueAs("text", String.class);
        String message = getAttributeValueAs("message", String.class);
        Font font = getAttributeValueAs("font", Font.class);

        // Get size and scaling values
        Integer targetWidth = getAttributeValueAs("targetWidth", Integer.class);
        Integer targetHeight = getAttributeValueAs("targetHeight", Integer.class);

        // Get color values
        Color eyeColor = getAttributeValueAs("eyeColor", Color.class);
        Color pupilColor = getAttributeValueAs("pupilColor", Color.class);
        Color mouthColor = getAttributeValueAs("mouthColor", Color.class);
		Color eyebrowColor = getAttributeValueAs("eyebrowColor", Color.class);
		eyeColor = eyeColor != null ? eyeColor : LoomUiTheme.ACCENT;
		pupilColor = pupilColor != null ? pupilColor : LoomUiTheme.TEXT;
		mouthColor = mouthColor != null ? mouthColor : LoomUiTheme.ACCENT;
		eyebrowColor = eyebrowColor != null ? eyebrowColor : LoomUiTheme.ACCENT;

        // Get animation controls
        Float playbackSpeed = getAttributeValueAs("playbackSpeed", Float.class);

        // Use message if text is empty, otherwise use text
        String finalText = (text != null && !text.trim().isEmpty()) ? text : message;
        if (finalText == null) {
            finalText = "";
        }

        // Create the AI face display with all parameters
        AIFaceDisplay faceDisplay = new AIFaceDisplay(
            getGraphicsPanel(),
            label,
            font,
            targetWidth != null ? targetWidth : 400,
            targetHeight != null ? targetHeight : 300,
            eyeColor,
            pupilColor,
            mouthColor,
            eyebrowColor,
            null, // captionColor (no longer used)
            playbackSpeed != null ? playbackSpeed : 1.0f,
            3, // maxCaptionLines (no longer used)
            20 // captionLineHeight (no longer used)
        );

        // Set the text to speak (this will trigger the talking animation)
        if (!finalText.trim().isEmpty()) {
            faceDisplay.setValue(finalText);
        }

        // Add to graph and set as output
        getGraph().createdDisplays.add(faceDisplay);
        setUIOutput(faceDisplay);

        super.execute();
    }

}
