package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import com.loom.graph.Graph;

/** Lightweight regression test. */
public final class NotificationSoundNodeTest {
	@Test
	void regression() {
		NotificationSoundNode node = new NotificationSoundNode(new Graph());

		check(node.getAttribute("sound").getOptions().equals(
				java.util.List.of("Chime", "Ding", "Success", "Alert", "Pop")),
				"the dropdown must offer all five sounds");
		check("Chime".equals(node.getAttributeValueAs("sound", String.class)), "Chime must be the default sound");

		for (String sound : NotificationSoundNode.SOUNDS) {
			byte[] pcm = NotificationSoundNode.generate(sound, 1.0);
			check(pcm.length > 0 && pcm.length % 2 == 0, sound + " must produce 16-bit PCM");
			int peak = 0;
			for (int i = 0; i < pcm.length; i += 2) {
				peak = Math.max(peak, Math.abs((short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8))));
			}
			check(peak > 1000, sound + " must be audible");
			double seconds = pcm.length / 2.0 / NotificationSoundNode.SAMPLE_RATE;
			check(seconds < 1.5, sound + " must stay short, was " + seconds + "s");
		}

		byte[] silent = NotificationSoundNode.generate("Ding", 0.0);
		for (byte b : silent) {
			check(b == 0, "zero volume must be silent");
		}
		System.out.println("NotificationSoundNodeTest passed");
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
