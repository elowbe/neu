package com.loom.graph.nodes;

import com.loom.Audio;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.io.File;
import javax.sound.sampled.Clip;
import java.io.IOException;

public class AudioLoaderNode extends Node {
    {
        nodeDescription = "Validates an audio file path and loads it (WAV, OGG, MP3, MIDI) without starting playback. Returns the absolute path, an Audio object, a Java Sound Clip, validity flag, and any loading error.";
    }


	public AudioLoaderNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "audioPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Clip.class, "audioClip", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Audio.class, "audio", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "isValidAudio", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "errorMessage", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String filePath = getAttribute("filePath").getValue().toString();
		filePath = filePath.replace("\"", "").replace("'", "").trim();
		filePath = filePath.replace("\\", "/");
		
		// Clear previous outputs
		getAttribute("audioPath").setValue(null);
		getAttribute("audioClip").setValue(null);
		getAttribute("audio").setValue(null);
		getAttribute("isValidAudio").setValue(false);
		getAttribute("errorMessage").setValue("");
		
		if (filePath.isEmpty()) {
			getAttribute("errorMessage").setValue("No file path provided");
			return;
		}
		
		File file = new File(filePath);
		
		if (!file.exists()) {
			getAttribute("errorMessage").setValue("File does not exist: " + filePath);
			return;
		}
		
		if (!file.canRead()) {
			getAttribute("errorMessage").setValue("Cannot read file: " + filePath);
			return;
		}
		
		String extension = getFileExtension(file);
		
		if (!isAudioFile(extension)) {
			getAttribute("errorMessage").setValue("Unsupported audio format: " + extension);
			return;
		}
		
		try {
			// Decoding proves the file is valid; OGG, MP3 and MIDI go through Audio's decoders
			Audio audio = Audio.loadFromFile(file.getAbsolutePath());
			Clip clip = audio.openClip();

			// Set outputs
			getAttribute("audioPath").setValue(file.getAbsolutePath());
			getAttribute("audioClip").setValue(clip);
			getAttribute("audio").setValue(audio);
			getAttribute("isValidAudio").setValue(true);
			getAttribute("errorMessage").setValue("");

		} catch (IOException e) {
			getAttribute("errorMessage").setValue("Error reading audio file: " + e.getMessage());
		} catch (Exception e) {
			getAttribute("errorMessage").setValue("Error loading audio: " + e.getMessage());
		}
	}
	
	private String getFileExtension(File file) {
		String fileName = file.getName().trim();
		if (fileName.lastIndexOf(".") != -1 && fileName.lastIndexOf(".") != 0) {
			return fileName.substring(fileName.lastIndexOf(".") + 1).toLowerCase();
		} else {
			return "";
		}
	}
	
	private boolean isAudioFile(String extension) {
		return Audio.isAudioExtension(extension);
	}
}
