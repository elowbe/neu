package com.loom.graph.nodes;

import java.io.File;

import com.loom.Audio;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.NeoAudioPlayer;

public class UiAudioNode extends BaseUINode {
    {
        nodeDescription = "Creates an audio-player UI from an Audio value, path, or File (WAV, OGG, MP3, MIDI), automatically starts supplied audio, and supports looping, dimensions, and onPlay/onStop event pulses.";
    }


	public UiAudioNode(Graph graph) {
		super(graph, false);
		addAttribute(new Attribute(this, Object.class, "audio", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "width", IOState.INPUT, false));
		addAttribute(new Attribute(this, Number.class, "height", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "loop", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onPlay", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "onStop", IOState.OUTPUT, false));

		getAttribute("width").setValue(400);
		getAttribute("height").setValue(140);
		getAttribute("loop").setValue(true);
	}

	@Override
	public void execute() {
		try {
			int swidth = getAttribute("width").getValue() instanceof Number
					? ((Number) getAttribute("width").getValue()).intValue()
					: 400;
			int sheight = getAttribute("height").getValue() instanceof Number
					? ((Number) getAttribute("height").getValue()).intValue()
					: 140;

			Object audioInput = getAttribute("audio").getValue();
			String audioPath = null;

			if (audioInput instanceof String) {
				String pathStr = (String) audioInput;
				if (new File(pathStr).exists()) {
					audioPath = pathStr.toLowerCase().endsWith(".wav") ? pathStr
							: Audio.loadFromFile(pathStr).getWavFile().getAbsolutePath();
				}
			} else if (audioInput instanceof Audio) {
				// The player reads WAV; other formats and MIDI are decoded first.
				audioPath = ((Audio) audioInput).getWavFile().getAbsolutePath();
			} else if (audioInput instanceof File) {
				File file = (File) audioInput;
				if (file.exists()) {
					audioPath = file.getName().toLowerCase().endsWith(".wav") ? file.getAbsolutePath()
							: Audio.loadFromFile(file.getAbsolutePath()).getWavFile().getAbsolutePath();
				}
			}

			final NeoAudioPlayer audioPlayer = new NeoAudioPlayer(getCamera(), audioPath);
			getGraph().createdDisplays.add(audioPlayer);

			// If the input is not a simple path, pass the object directly to the player
			if (audioPath == null && audioInput != null) {
				audioPlayer.setValue(audioInput);
			}

			audioPlayer.bounds.size.x = swidth;
			audioPlayer.bounds.size.y = sheight;

			Boolean loopValue = getAttribute("loop").getValue() instanceof Boolean
					? (Boolean) getAttribute("loop").getValue()
					: true;
			audioPlayer.setLooping(loopValue);

			// Auto-play if some audio was provided
			if (audioInput != null || (audioPath != null && !audioPath.isEmpty())) {
				audioPlayer.play();
			}

			setUIOutput(audioPlayer);
			super.execute();

			// Monitor play/stop state to emit edge-triggered outputs
			boolean prevPlaying = audioPlayer.isPlaying();
			getAttribute("_sync").setValue("");
			while (getGraph().isRunning && audioPlayer.isDestroyed() == false) {
				boolean nowPlaying = audioPlayer.isPlaying();
				if (nowPlaying && !prevPlaying) {
					getAttribute("onPlay").setValue(true);
					new Thread(() -> {
						try { Thread.sleep(100); } catch (InterruptedException ignored) {}
						getAttribute("onPlay").setValue(null);
					}).start();
				} else if (!nowPlaying && prevPlaying) {
					getAttribute("onStop").setValue(true);
					new Thread(() -> {
						try { Thread.sleep(100); } catch (InterruptedException ignored) {}
						getAttribute("onStop").setValue(null);
					}).start();
				}
				prevPlaying = nowPlaying;
				try { Thread.sleep(10); } catch (InterruptedException e) { /* ignore */ }
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}
}


