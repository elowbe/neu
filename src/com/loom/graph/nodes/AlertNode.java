package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.function.Consumer;

import javax.swing.JOptionPane;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Audio;
import com.loom.ImageDisplayFrame;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class AlertNode extends Node {
    {
        nodeDescription = "Displays an image, video, or audio in its viewer, or shows other input values as an alert through the configured callback or a Swing dialog. JSON objects and arrays are formatted for readability.";
    }

	private static Consumer<String> alertCallback = null;
	private static Consumer<Audio> audioCallback = null;

	public AlertNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, Object.class, "message", IOState.INPUT, true));
		async = true;
	}

	@Override
	public void execute() {
		if (getAttribute("message").getValue() instanceof BufferedImage) {
			ImageDisplayFrame.callback.capture((BufferedImage) getAttribute("message").getValue());
		}else if (getAttribute("message").getValue() instanceof Video) {
			VideoDisplayNode.capture.capture((Video) getAttribute("message").getValue());
		} else if (getAttribute("message").getValue() instanceof Audio audio) {
			if (audioCallback != null) {
				audioCallback.accept(audio);
			} else {
				// No host viewer: at least let it be heard.
				try {
					audio.play();
				} catch (java.io.IOException e) {
					JOptionPane.showMessageDialog(null, e.getMessage(), "Alert", JOptionPane.ERROR_MESSAGE);
				}
			}
		} else {
			String message = (String) getAttribute("message").getValue().toString();
			if (getAttribute("message").getValue() instanceof JSONArray) {
				message = ((JSONArray) getAttribute("message").getValue()).toString(4);
			}
			if (getAttribute("message").getValue() instanceof JSONObject) {
				message = ((JSONObject) getAttribute("message").getValue()).toString(4);
			}
			if (getAttribute("message").getValue().getClass().isArray()) {
				message = Arrays.toString((Object[]) getAttribute("message").getValue());
			}
			if (alertCallback != null) {
				alertCallback.accept(message);
			} else {
				if (alertCallback != null) {
				    alertCallback.accept(message);
				} else {
				    JOptionPane.showMessageDialog(null, message, "Alert", JOptionPane.INFORMATION_MESSAGE);
				}
			}
		}
	}

	public static void setAlertCallback(Consumer<String> callback) {
		alertCallback = callback;
	}

	/** The host's audio viewer; without one, Audio alerts simply play. */
	public static void setAudioCallback(Consumer<Audio> callback) {
		audioCallback = callback;
	}
}