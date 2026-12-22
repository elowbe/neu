package com.jinteractive.input;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLHIDAPI.*;
import static org.lwjgl.sdl.SDLHints.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.lwjgl.sdl.SDL_hid_device_info;
import org.lwjgl.system.MemoryStack;

class TrueForceTest {
	private static final WheelFeedback VIBRATION = WheelFeedback.from(
			Map.of("trueForce", true, "frequency", 250, "vibration", .5, "gain", .2, "torque", .25));

	@Test
	void nativeDiscoveryRestoresSdlEnumerationPolicy() {
		assertEquals(0, SDL_hid_init());
		try {
			String hint = SDL_GetHint(SDL_HINT_HIDAPI_ENUMERATE_ONLY_CONTROLLERS);
			// Enumeration only. Never open any wheel on a development machine.
			TrueForceHid.find(0xc266, null, false);
			assertEquals(hint, SDL_GetHint(SDL_HINT_HIDAPI_ENUMERATE_ONLY_CONTROLLERS));
		} finally {
			SDL_hid_exit();
		}
	}

	@Test
	void allowlistedUsbInterfacesOnlyAndUnambiguousRouting() {
		for (int product : List.of(0xc266, 0xc26e, 0xc268, 0xc272, 0xc276)) {
			assertTrue(TrueForceHid.supported(0x046d, product));
			assertNotNull(WheelProfile.detect("usb", 0x046d, product, 4, false));
		}
		assertFalse(TrueForceHid.supported(0x046d, 0xc24f)); // G29
		assertFalse(TrueForceHid.supported(0x1234, 0xc266));
		try (var stack = MemoryStack.stackPush()) {
			var info = SDL_hid_device_info.calloc(stack).path(stack.UTF8("wheelA")).vendor_id((short) 0x046d)
					.product_id((short) 0xc266).bus_type(SDL_HID_API_BUS_USB).interface_number(2)
					.usage_page((short) 0xfffd).usage((short) 0xfd01);
			var a = TrueForceHid.identify(info, 0xc266);
			assertNotNull(a);
			assertEquals("wheelA", a.path());
			assertNull(TrueForceHid.identify(info, 0xc26e));
			assertNull(TrueForceHid.identify(info.interface_number(0), 0xc266));
			assertNull(TrueForceHid.identify(info.interface_number(2).usage_page((short) 1), 0xc266));
			assertNull(TrueForceHid.identify(info.usage_page((short) 0xfffd).usage((short) 4), 0xc266));
			assertNull(TrueForceHid.identify(info.usage((short) 0xfd01).bus_type(SDL_HID_API_BUS_BLUETOOTH), 0xc266));
			var b = new TrueForceHid.Endpoint("wheelB", "12345", 0xc266);
			assertNull(TrueForceHid.match(List.of(a, b), null, true));
			assertNull(TrueForceHid.match(List.of(a, b), null, false));
			assertNull(TrueForceHid.match(List.of(a), null, true));
			assertNull(TrueForceHid.match(List.of(b), "12346", false));
			assertEquals(a, TrueForceHid.match(List.of(a), null, false));
			assertEquals(b, TrueForceHid.match(List.of(a, b), "12345", true));
		}
	}

	@Test
	void reportWindowAndTorqueAreIndependentWithNoSteeringRangeWrites() {
		var reports = new TrueForceReports();
		for (int pass = 0; pass < 2; pass++) {
			for (int step = 1; step <= 68; step++) {
				ByteBuffer packet = reports.setup(step);
				assertEquals(64, packet.remaining());
				assertEquals(1, packet.getInt(0));
				assertEquals(step, packet.get(5));
				assertNotEquals(0x0e, packet.get(4));
				if (step == 2) assertEquals(48, packet.get(6));
				if (step == 48) assertEquals(60, packet.get(6));
				if (step == 60) assertEquals(350f, packet.getFloat(12));
				if (step == 68) assertEquals(3, packet.get(4));
			}
		}
		ByteBuffer sample = reports.stream(-.25, VIBRATION, 4);
		assertEquals(69, sample.get(5));
		assertEquals(0x60006000, sample.getInt(6));
		assertEquals(4, sample.get(10));
		assertEquals(13, sample.get(11));
		for (int i = 12; i < 48; i += 4) assertEquals(0x80008000, sample.getInt(i));
		int peak = sample.getInt(60);
		assertEquals(0x8000 + Math.round(.02 * 32767), peak & 0xffff);
		assertEquals(peak >>> 16, peak & 0xffff);
		sample = reports.stream(0, VIBRATION, 4);
		assertEquals(0x80008000, sample.getInt(6));
		assertEquals(peak, sample.getInt(44)); // history advanced four slots
		for (int i = 0; i < 186; i++) sample = reports.stream(0, VIBRATION, 4);
		assertEquals(0, sample.get(5));
		ByteBuffer silence = reports.neutral();
		assertEquals(0x80008000, silence.getInt(6));
		for (int i = 10; i < 64; i++) assertEquals(0, silence.get(i));
	}

	/** A duplex HID endpoint. Commands go through the production writer and the complete handshake. */
	private static final class Wheel implements TrueForce.Port {
		final List<byte[]> reports = new ArrayList<>();
		final CountDownLatch motor = new CountDownLatch(1), closed = new CountDownLatch(1);
		boolean busy, respond = true, dropPlaybackReplies;
		private byte[] reply;

		@Override public void write(ByteBuffer packet) {
			byte[] sent = new byte[packet.remaining()];
			packet.get(0, sent);
			reports.add(sent);
			if (sent[4] == 1 && sent[10] > 0) {
				motor.countDown();
				if (dropPlaybackReplies) respond = false;
			}
			if (respond && (sent[4] == 1 || sent[4] == 5)) {
				reply = new byte[64];
				reply[0] = 1;
				reply[4] = (byte) (sent[4] == 5 ? 5 : 2);
				reply[5] = sent[5];
				reply[6] = sent[6];
			}
		}

		@Override public int read(ByteBuffer data, int timeout) {
			if (busy) return 64;
			if (reply == null) return 0;
			data.put(0, reply);
			reply = null;
			return 64;
		}

		@Override public void close() { closed.countDown(); }
	}

	@Test
	void twoPassHandshakeHighRatePlaybackAndNeutralShutdown() throws Exception {
		Wheel wheel = new Wheel();
		try (var stream = new TrueForce(() -> wheel)) {
			stream.update(.05, VIBRATION, System.nanoTime() + TimeUnit.SECONDS.toNanos(4));
			assertTrue(wheel.motor.await(3, TimeUnit.SECONDS));
			assertTrue(stream.ready());
		}
		var packets = wheel.reports;
		assertEquals(1, packets.get(68)[5]);
		assertEquals(68, packets.get(135)[5]);
		assertEquals(0x80008000, le(packets.get(136), 6));
		assertTrue(le(packets.get(137), 6) != 0x80008000);
		assertEquals(13, packets.get(137)[11]);
		int end = packets.size();
		assertEquals(0x80008000, le(packets.get(end - 3), 6));
		assertEquals(0, packets.get(end - 3)[10]);
		assertEquals(4, packets.get(end - 2)[4]);
		assertEquals(3, packets.getLast()[4]);
		assertEquals(0, wheel.closed.getCount());
	}

	private static int le(byte[] data, int offset) {
		return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(offset);
	}

	@Test
	void lostStatusStopsAnActiveStreamAndDoesNotReopenBehindThePlayer() throws Exception {
		Wheel wheel = new Wheel();
		wheel.dropPlaybackReplies = true;
		try (var output = new WheelOutput(null, () -> new TrueForce(() -> wheel))) {
			long start = System.nanoTime();
			while (!output.mode().equals("error")) {
				long now = System.nanoTime();
				assertTrue(now - start < 3_000_000_000L, "Timed out waiting for missing status");
				output.request(this, VIBRATION, now);
				output.tick(.25, now);
				Thread.sleep(10);
			}
			assertTrue(output.error().contains("status stopped"), output.error());
			assertEquals(0, wheel.motor.getCount());
			assertEquals(0, wheel.closed.getCount());
			assertEquals(0x80008000, le(wheel.reports.get(wheel.reports.size() - 3), 6));
			assertFalse(output.request(this, VIBRATION, System.nanoTime()));
		}
	}

	@Test
	void busyOrNonRespondingDeviceNeverReceivesAnEffect() throws Exception {
		for (boolean busy : List.of(true, false)) {
			Wheel wheel = new Wheel();
			wheel.busy = busy;
			wheel.respond = false;
			try (var stream = new TrueForce(() -> wheel)) {
				stream.update(.2, VIBRATION, System.nanoTime() + 2_000_000_000L);
				assertTrue(wheel.closed.await(1, TimeUnit.SECONDS));
				assertFalse(stream.ready());
			}
			assertEquals(busy ? 0 : 1, wheel.reports.size());
			if (!busy) assertEquals(5, wheel.reports.getFirst()[4]);
		}
	}
}
