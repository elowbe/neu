package com.jinteractive.input;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class G920EffectTest {
	private static final class FakePort implements G920Effect.Port {
		final List<byte[]> packets = new ArrayList<>();
		int slot = 7, feature = 11, closed;
		boolean reject, expire, noise, stalled;

		@Override public void write(ByteBuffer report) {
			byte[] data = new byte[report.remaining()];
			report.get(data);
			assertTrue(data.length == 20 || data.length == 64);
			assertEquals(data.length == 64 ? 0x12 : 0x11, data[0]);
			assertEquals(-1, data[1]);
			assertNotEquals(0, data[3] & 15);
			packets.add(data);
			noise = true;
		}

		@Override public int read(ByteBuffer reply, int timeout) {
			if (expire) return 0;
			byte[] data = packets.getLast();
			if (noise) {
				noise = false;
				reply.put(0, (byte) 1);
				return 9;
			}
			reply.put(0, (byte) 0x12).put(1, (byte) -1);
			if (reject) {
				reply.put(2, (byte) -1).put(3, data[2]).put(4, data[3]).put(5, (byte) 3);
				return 64;
			}
			int value = data[2] == 0 ? feature : (data[3] & 0xf0) == 0 ? 64
					: data[4] != 0 ? data[4] : data[5] == 6 ? 8 : slot;
			reply.put(2, data[2]).put(3, data[3]).put(4, (byte) value).put(5, stalled ? (byte) 1 : data[5]);
			return 64;
		}

		@Override public void close() { closed++; }
	}

	@Test void usesOneFiniteSlotAndOnlyStopsThatSlot() {
		var port = new FakePort();
		try (var effect = new G920Effect(port)) {
			assertEquals("g920", effect.mode());
			assertEquals(0x8123, ByteBuffer.wrap(port.packets.getFirst()).getShort(4) & 0xffff);
			effect.update(.1, null, System.nanoTime() - 1);
			assertEquals(2, port.packets.size());
			for (int i = 0; i < 12; i++) {
				effect.update(i == 0 ? -.25 : .125, null, System.nanoTime() + WheelOutput.TIMEOUT);
				byte[] upload = port.packets.get(port.packets.size() - 2);
				assertEquals(0x30, port.packets.getLast()[3] & 0xf0);
				assertEquals(7, port.packets.getLast()[4]);
				assertEquals(2, port.packets.getLast()[5]);
				assertEquals(11, upload[2]);
				assertEquals(0x20, upload[3] & 0xf0);
				assertEquals(7, upload[4]);
				assertEquals(0, upload[5]);
				assertTrue(upload[7] > 0 && upload[7] <= 100);
				assertEquals(i == 0 ? 8192 : -4096, ByteBuffer.wrap(upload).getShort(10));
			}
		}
		byte[] stop = port.packets.get(port.packets.size() - 2);
		assertEquals(0x30, stop[3] & 0xf0);
		assertEquals(7, stop[4]);
		assertEquals(1, stop[5]);
		assertEquals(0x40, port.packets.getLast()[3] & 0xf0);
		assertEquals(7, port.packets.getLast()[4]);
		assertEquals(1, port.closed);
	}

	@Test void invalidHandshakeAndMissingRepliesFailClosed() {
		for (int i = 0; i < 3; i++) {
			var port = new FakePort();
			if (i == 0) port.feature = 0;
			if (i == 1) port.reject = true;
			if (i == 2) port.expire = true;
			assertThrows(IllegalStateException.class, () -> new G920Effect(port));
			assertEquals(1, port.packets.size());
			assertEquals(1, port.closed);
		}
	}

	@Test void hardwareSpringIsSymmetricFiniteAndGainLimited() {
		var port = new FakePort();
		try (var effect = new G920Effect(port)) {
			var spring = new WheelFeedback(0, .8, 0, .02, false, false, 0, 0, 0);
			effect.update(0, spring, System.nanoTime() + WheelOutput.TIMEOUT);
			byte[] allocation = port.packets.get(2);
			assertEquals(0, allocation[4]);
			assertEquals(6, allocation[5]);
			var packet = ByteBuffer.wrap(port.packets.get(port.packets.size() - 2));
			assertEquals(8, packet.get(4));
			assertEquals(64, packet.remaining());
			assertEquals(6, packet.get(5));
			assertTrue(packet.getShort(6) > 0 && packet.getShort(6) <= 100);
			assertEquals(524, packet.getShort(10));
			assertEquals(packet.getShort(10), packet.getShort(20));
			assertEquals(26214, packet.getShort(12));
			assertEquals(packet.getShort(12), packet.getShort(18));
			assertEquals(0, packet.getInt(14));
		}
	}

	@Test void springOpposesDisplacementOnBothSidesAndRespectsInvert() {
		for (double position : new double[] {-.25, .25}) {
			for (boolean invert : new boolean[] {false, true}) {
				var port = new FakePort();
				try (var output = new WheelOutput(() -> new G920Effect(port), null)) {
					var spring = new WheelFeedback(0, .35, .15, .08, invert, false, 0, 0, 0);
					long now = System.nanoTime();
					assertTrue(output.request(this, spring, now));
					output.tick(position, now);
					assertEquals("g920", output.mode());
					int level = ByteBuffer.wrap(port.packets.get(port.packets.size() - 2)).getShort(10);
					// Positive G920 motor commands push toward lower steering readings.
					assertEquals(invert, -level * position > 0);
					assertNotEquals(0, level);
				}
			}
		}
	}

	@Test void stoppedPlaybackIsAnErrorEvenAfterSuccessfulUpload() {
		var port = new FakePort();
		port.stalled = true;
		try (var effect = new G920Effect(port)) {
			assertThrows(IllegalStateException.class,
					() -> effect.update(.1, null, System.nanoTime() + WheelOutput.TIMEOUT));
		}
		assertEquals(0x40, port.packets.getLast()[3] & 0xf0);
		assertEquals(1, port.closed);
	}

	@Test void switchingEffectsNeverReusesASlotForADifferentType() {
		var port = new FakePort();
		var spring = new WheelFeedback(0, 1, 0, .16, false, false, 0, 0, 0);
		var torque = new WheelFeedback(.1, 0, 0, .08, false, false, 0, 0, 0);
		try (var effect = new G920Effect(port)) {
			for (var request : List.of(torque, spring, torque, spring))
				effect.update(.01, request, System.nanoTime() + WheelOutput.TIMEOUT);
		}
		assertEquals(List.of("0:0", "7:0", "0:6", "8:6", "7:0", "8:6"),
				port.packets.stream().filter(p -> (p[3] & 0xf0) == 0x20).map(p -> p[4] + ":" + p[5]).toList());
		assertEquals(List.of(7, 8, 7, 8), port.packets.stream()
				.filter(p -> (p[3] & 0xf0) == 0x30 && p[5] == 1).map(p -> (int) p[4]).toList());
		assertEquals(List.of(7, 8), port.packets.stream()
				.filter(p -> (p[3] & 0xf0) == 0x40).map(p -> (int) p[4]).toList());
	}

	@Test void neverPlaysOrDestroysAnInvalidSlot() {
		for (int slot : new int[] {0, 64, 65}) {
			var port = new FakePort();
			port.slot = slot;
			try (var effect = new G920Effect(port)) {
				assertThrows(IllegalStateException.class,
						() -> effect.update(.1, null, System.nanoTime() + WheelOutput.TIMEOUT));
			}
			assertEquals(3, port.packets.size());
			assertEquals(1, port.closed);
		}
	}
}
