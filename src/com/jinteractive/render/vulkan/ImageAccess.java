package com.jinteractive.render.vulkan;

/** Detect pixel changes using only public image data. */
final class ImageAccess {
	private ImageAccess() {
	}

	/** Fast content hash over a region of an int array. */
	static long hash(int[] a, int offset, int length) {
		long h0 = 0x9E3779B97F4A7C15L, h1 = 0xC2B2AE3D27D4EB4FL, h2 = 0x165667B19E3779F9L, h3 = 0x27D4EB2F165667C5L;
		int i = offset, end = offset + length, end4 = offset + (length & ~3);
		for (; i < end4; i += 4) {
			h0 = (h0 ^ a[i]) * 0x100000001B3L;
			h1 = (h1 ^ a[i + 1]) * 0x100000001B3L;
			h2 = (h2 ^ a[i + 2]) * 0x100000001B3L;
			h3 = (h3 ^ a[i + 3]) * 0x100000001B3L;
		}
		for (; i < end; i++) {
			h0 = (h0 ^ a[i]) * 0x100000001B3L;
		}
		return h0 ^ Long.rotateLeft(h1, 17) ^ Long.rotateLeft(h2, 31) ^ Long.rotateLeft(h3, 47) ^ length;
	}

	static long hash(byte[] a, int offset, int length) {
		long h0 = 0x9E3779B97F4A7C15L, h1 = 0xC2B2AE3D27D4EB4FL;
		int i = offset, end = offset + length, end8 = offset + (length & ~7);
		for (; i < end8; i += 8) {
			long v = (a[i] & 0xFFL) | (a[i + 1] & 0xFFL) << 8 | (a[i + 2] & 0xFFL) << 16 | (a[i + 3] & 0xFFL) << 24;
			long w = (a[i + 4] & 0xFFL) | (a[i + 5] & 0xFFL) << 8 | (a[i + 6] & 0xFFL) << 16
					| (a[i + 7] & 0xFFL) << 24;
			h0 = (h0 ^ v) * 0x100000001B3L;
			h1 = (h1 ^ w) * 0x100000001B3L;
		}
		for (; i < end; i++) {
			h0 = (h0 ^ a[i]) * 0x100000001B3L;
		}
		return h0 ^ Long.rotateLeft(h1, 29) ^ length;
	}
}
