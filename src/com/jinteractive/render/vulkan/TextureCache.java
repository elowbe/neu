package com.jinteractive.render.vulkan;

import static org.lwjgl.system.MemoryUtil.*;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentSampleModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferInt;
import java.awt.image.ImageObserver;
import java.awt.image.SampleModel;
import java.awt.image.SinglePixelPackedSampleModel;
import java.awt.image.VolatileImage;
import java.awt.image.WritableRaster;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;

/**
 * Maps AWT images to GPU textures and keeps them in sync.
 * <p>
 * An image is uploaded the first time it is drawn and again only when its
 * pixels change, detected by a content hash. If an image changes
 * after it was already uploaded in the current frame, a fresh texture is used
 * so earlier draws in the frame keep the old pixels, matching immediate-mode
 * Java2D semantics.
 */
final class TextureCache {

	private static final int KIND_INT = 0; // int packed ARGB / ARGB_PRE / RGB / BGR
	private static final int KIND_BYTE4 = 1; // 4BYTE_ABGR(_PRE)
	private static final int KIND_BYTE3 = 2; // 3BYTE_BGR, converted on upload
	private static final int KIND_GRAY = 3; // BYTE_GRAY
	private static final int KIND_GENERIC = 4; // anything else, through getRGB

	/** Frames an unused texture survives before its GPU memory is released. */
	private static final long EVICT_AFTER_FRAMES = 60 * 30;

	final class Entry implements ImageObserver {
		final WeakReference<Image> ref;
		TextureRef texture;
		long hash;
		long uploadedFrame = -1;
		long usedFrame;
		volatile boolean dirty = true;
		/** For non-BufferedImage sources: the BufferedImage they are rendered into. */
		BufferedImage converted;
		int kind;

		Entry(Image img) {
			ref = new WeakReference<Image>(img);
		}

		@Override
		public boolean imageUpdate(Image img, int flags, int x, int y, int width, int height) {
			if ((flags & (FRAMEBITS | ALLBITS | SOMEBITS)) != 0) {
				dirty = true;
			}
			return (flags & (ALLBITS | ABORT | ERROR)) == 0;
		}
	}

	private final WeakHashMap<Image, Entry> entries = new WeakHashMap<Image, Entry>();
	private final ArrayList<Entry> all = new ArrayList<Entry>();
	private final int maxDimension;
	long frame;
	private DrawList dl;

	TextureCache(int maxDimension) {
		this.maxDimension = maxDimension;
	}

	void beginFrame(DrawList dl, long frame) {
		this.dl = dl;
		this.frame = frame;
		if ((frame & 127) == 0) {
			sweep();
		}
	}

	/** Forces the next draw of {@code img} to re-upload. */
	void invalidate(Image img) {
		Entry e = entries.get(img);
		if (e != null) {
			e.dirty = true;
		}
	}

	/**
	 * Texture for {@code img}, uploading as needed. Returns null when the image
	 * is not loaded yet (Toolkit images) or has no pixels.
	 */
	TextureRef get(Image img, ImageObserver observer) {
		if (img instanceof BufferedImage) {
			BufferedImage bi = (BufferedImage) img;
			return sync(entry(bi), bi, false);
		}
		if (img instanceof VolatileImage) {
			return transientTexture(((VolatileImage) img).getSnapshot());
		}
		int w = img.getWidth(null), h = img.getHeight(null);
		if (w < 0 || h < 0) {
			Toolkit.getDefaultToolkit().prepareImage(img, -1, -1, observer);
			return null;
		}
		if (w == 0 || h == 0) {
			return null;
		}
		Entry e = entry(img);
		if (e.converted == null || e.converted.getWidth() != w || e.converted.getHeight() != h) {
			e.converted = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
			e.dirty = true;
		}
		if (e.dirty) {
			e.dirty = false;
			Graphics2D g = e.converted.createGraphics();
			g.setComposite(AlphaComposite.Src);
			// Our observer flags the entry again for every new animation frame.
			if (!g.drawImage(img, 0, 0, e)) {
				e.dirty = true;
			}
			g.dispose();
		}
		return sync(e, e.converted, false);
	}

	private Entry entry(Image image) {
		Entry e = entries.get(image);
		if (e == null) {
			e = new Entry(image);
			entries.put(image, e);
			all.add(e);
		}
		return e;
	}

	/** A new frame always needs an upload. Its full-image hash would be discarded. */
	TextureRef frame(BufferedImage bi) {
		return sync(entry(bi), bi, true);
	}

	private TextureRef sync(Entry e, BufferedImage bi, boolean stream) {
		e.usedFrame = frame;
		int w = bi.getWidth(), h = bi.getHeight();
		if (w <= 0 || h <= 0) {
			return null;
		}
		if (w > maxDimension || h > maxDimension) {
			// Larger than the GPU allows: draw a downscaled copy (rare).
			double s = Math.min(maxDimension / (double) w, maxDimension / (double) h);
			BufferedImage small = new BufferedImage(Math.max(1, (int) (w * s)), Math.max(1, (int) (h * s)),
					BufferedImage.TYPE_INT_ARGB_PRE);
			Graphics2D g = small.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(bi, 0, 0, small.getWidth(), small.getHeight(), null);
			g.dispose();
			return transientTexture(small);
		}
		TextureRef t = e.texture;
		long hash = stream ? 0 : contentHash(bi);
		if (!stream && t != null && !e.dirty && t.width == w && t.height == h && hash == e.hash) {
			return t;
		}
		e.dirty = stream; // A later ordinary draw needs to establish a fresh hash.
		e.hash = hash;
		int kind = kindOf(bi);
		boolean reuse = t != null && t.width == w && t.height == h && e.kind == kind && e.uploadedFrame != frame
				&& sameLayout(t, bi, kind);
		if (!reuse) {
			if (t != null) {
				release(t);
			}
			t = createTexture(bi, kind);
			e.texture = t;
			e.kind = kind;
		}
		WritableRaster raster = bi.getRaster();
		if (stream && kind == KIND_INT && raster.getSampleModelTranslateX() == 0
				&& raster.getSampleModelTranslateY() == 0 && raster.getDataBuffer().getOffset() == 0
				&& ((SinglePixelPackedSampleModel) raster.getSampleModel()).getScanlineStride() == w) {
			dl.addFrame(t, ((DataBufferInt) raster.getDataBuffer()).getData());
		} else {
			upload(t, bi, kind);
		}
		e.uploadedFrame = frame;
		return t;
	}

	/** Uploads {@code bi} into a texture that lives for this frame only. */
	TextureRef transientTexture(BufferedImage bi) {
		if (bi == null || bi.getWidth() <= 0 || bi.getHeight() <= 0) {
			return null;
		}
		int kind = kindOf(bi);
		TextureRef t = createTexture(bi, kind);
		upload(t, bi, kind);
		release(t);
		return t;
	}

	void release(TextureRef t) {
		if (t != null && !t.released) {
			t.released = true;
			dl.released.add(t);
		}
	}

	private void sweep() {
		for (int i = all.size() - 1; i >= 0; i--) {
			Entry e = all.get(i);
			if (e.ref.get() == null) {
				release(e.texture);
				e.texture = null;
				all.remove(i);
			} else if (e.texture != null && frame - e.usedFrame > EVICT_AFTER_FRAMES) {
				release(e.texture);
				e.texture = null;


			}
		}
	}

	/** Releases every cached texture (renderer teardown). */
	void releaseAll(DrawList dl) {
		this.dl = dl;
		for (Entry e : all) {
			release(e.texture);
			e.texture = null;
		}
		all.clear();
		entries.clear();
	}

	// ------------------------------------------------------------------
	// Layout handling
	// ------------------------------------------------------------------

	private static int kindOf(BufferedImage bi) {
		WritableRaster r = bi.getRaster();
		SampleModel sm = r.getSampleModel();
		DataBuffer db = r.getDataBuffer();
		switch (bi.getType()) {
		case BufferedImage.TYPE_INT_ARGB:
		case BufferedImage.TYPE_INT_ARGB_PRE:
		case BufferedImage.TYPE_INT_RGB:
		case BufferedImage.TYPE_INT_BGR:
			if (db instanceof DataBufferInt && db.getNumBanks() == 1 && sm instanceof SinglePixelPackedSampleModel) {
				return KIND_INT;
			}
			break;
		case BufferedImage.TYPE_4BYTE_ABGR:
		case BufferedImage.TYPE_4BYTE_ABGR_PRE:
			if (db instanceof DataBufferByte && sm instanceof ComponentSampleModel
					&& ((ComponentSampleModel) sm).getPixelStride() == 4 && db.getNumBanks() == 1) {
				return KIND_BYTE4;
			}
			break;
		case BufferedImage.TYPE_3BYTE_BGR:
			if (db instanceof DataBufferByte && sm instanceof ComponentSampleModel
					&& ((ComponentSampleModel) sm).getPixelStride() == 3 && db.getNumBanks() == 1) {
				return KIND_BYTE3;
			}
			break;
		case BufferedImage.TYPE_BYTE_GRAY:
			if (db instanceof DataBufferByte && sm instanceof ComponentSampleModel
					&& ((ComponentSampleModel) sm).getPixelStride() == 1 && db.getNumBanks() == 1) {
				return KIND_GRAY;
			}
			break;
		default:
			break;
		}
		return KIND_GENERIC;
	}

	private static boolean sameLayout(TextureRef t, BufferedImage bi, int kind) {
		TextureRef probe = describe(bi, kind);
		return probe.format == t.format && probe.swizzle == t.swizzle && probe.premultiplied == t.premultiplied;
	}

	private static TextureRef describe(BufferedImage bi, int kind) {
		int w = bi.getWidth(), h = bi.getHeight();
		switch (kind) {
		case KIND_INT:
			switch (bi.getType()) {
			case BufferedImage.TYPE_INT_ARGB_PRE:
				return new TextureRef(w, h, TextureRef.FORMAT_BGRA, TextureRef.SWIZZLE_IDENTITY, true, "image");
			case BufferedImage.TYPE_INT_RGB:
				return new TextureRef(w, h, TextureRef.FORMAT_BGRA, TextureRef.SWIZZLE_OPAQUE, true, "image");
			case BufferedImage.TYPE_INT_BGR:
				return new TextureRef(w, h, TextureRef.FORMAT_RGBA, TextureRef.SWIZZLE_OPAQUE, true, "image");
			default:
				return new TextureRef(w, h, TextureRef.FORMAT_BGRA, TextureRef.SWIZZLE_IDENTITY, false, "image");
			}
		case KIND_BYTE4:
			return new TextureRef(w, h, TextureRef.FORMAT_RGBA, TextureRef.SWIZZLE_ABGR,
					bi.getType() == BufferedImage.TYPE_4BYTE_ABGR_PRE, "image");
		case KIND_BYTE3:
			return new TextureRef(w, h, TextureRef.FORMAT_BGRA, TextureRef.SWIZZLE_OPAQUE, true, "image");
		case KIND_GRAY:
			return new TextureRef(w, h, TextureRef.FORMAT_R8, TextureRef.SWIZZLE_GRAY, true, "image");
		default:
			return new TextureRef(w, h, TextureRef.FORMAT_BGRA, TextureRef.SWIZZLE_IDENTITY, false, "image");
		}
	}

	private static TextureRef createTexture(BufferedImage bi, int kind) {
		return describe(bi, kind);
	}

	private static long contentHash(BufferedImage bi) {
		WritableRaster r = bi.getRaster();
		DataBuffer db = r.getDataBuffer();
		if (db instanceof DataBufferInt && db.getNumBanks() == 1) {
			int[] data = ((DataBufferInt) db).getData();
			return ImageAccess.hash(data, 0, data.length);
		}
		if (db instanceof DataBufferByte && db.getNumBanks() == 1) {
			byte[] data = ((DataBufferByte) db).getData();
			return ImageAccess.hash(data, 0, data.length);
		}
		// Unusual layouts: hash through the public API.
		int w = bi.getWidth(), h = bi.getHeight();
		int[] row = new int[w];
		long hash = 0;
		for (int y = 0; y < h; y++) {
			bi.getRGB(0, y, w, 1, row, 0, w);
			hash = hash * 31 + ImageAccess.hash(row, 0, w);
		}
		return hash;
	}

	private void upload(TextureRef t, BufferedImage bi, int kind) {
		int w = bi.getWidth(), h = bi.getHeight();
		DrawList.Upload u = dl.addUpload(t, 0, 0, w, h);
		long dst = dl.arena + u.arenaOffset;
		WritableRaster r = bi.getRaster();
		int tx = -r.getSampleModelTranslateX(), ty = -r.getSampleModelTranslateY();
		switch (kind) {
		case KIND_INT: {
			DataBufferInt db = (DataBufferInt) r.getDataBuffer();
			SinglePixelPackedSampleModel sm = (SinglePixelPackedSampleModel) r.getSampleModel();
			int[] data = db.getData();
			int stride = sm.getScanlineStride();
			int off = db.getOffset() + sm.getOffset(tx, ty);
			if (stride == w) {
				memIntBuffer(dst, w * h).put(data, off, w * h);
			} else {
				for (int y = 0; y < h; y++) {
					memIntBuffer(dst + (long) y * w * 4, w).put(data, off + y * stride, w);
				}
			}
			break;
		}
		case KIND_BYTE4:
		case KIND_GRAY: {
			DataBufferByte db = (DataBufferByte) r.getDataBuffer();
			ComponentSampleModel sm = (ComponentSampleModel) r.getSampleModel();
			byte[] data = db.getData();
			int bpp = kind == KIND_GRAY ? 1 : 4;
			int stride = sm.getScanlineStride();
			int off = db.getOffset() + pixelOffset(sm, tx, ty);
			if (stride == w * bpp) {
				memByteBuffer(dst, w * h * bpp).put(data, off, w * h * bpp);
			} else {
				for (int y = 0; y < h; y++) {
					memByteBuffer(dst + (long) y * w * bpp, w * bpp).put(data, off + y * stride, w * bpp);
				}
			}
			break;
		}
		case KIND_BYTE3: {
			DataBufferByte db = (DataBufferByte) r.getDataBuffer();
			ComponentSampleModel sm = (ComponentSampleModel) r.getSampleModel();
			byte[] data = db.getData();
			int stride = sm.getScanlineStride();
			int off = db.getOffset() + pixelOffset(sm, tx, ty);
			int[] row = new int[w];
			for (int y = 0; y < h; y++) {
				int p = off + y * stride;
				for (int x = 0; x < w; x++, p += 3) {
					// bytes are B, G, R
					row[x] = 0xFF000000 | (data[p + 2] & 0xFF) << 16 | (data[p + 1] & 0xFF) << 8 | (data[p] & 0xFF);
				}
				memIntBuffer(dst + (long) y * w * 4, w).put(row, 0, w);
			}
			break;
		}
		default: {
			int[] row = new int[w];
			for (int y = 0; y < h; y++) {
				bi.getRGB(0, y, w, 1, row, 0, w);
				memIntBuffer(dst + (long) y * w * 4, w).put(row, 0, w);
			}
			break;
		}
		}
	}

	/**
	 * Index of the first byte of pixel (x, y). ComponentSampleModel#getOffset
	 * already includes band 0's offset, which is not the lowest byte for
	 * reversed layouts such as BGR and ABGR.
	 */
	private static int pixelOffset(ComponentSampleModel sm, int x, int y) {
		return sm.getOffset(x, y) - sm.getBandOffsets()[0] + minBandOffset(sm);
	}

	private static int minBandOffset(ComponentSampleModel sm) {
		int[] offs = sm.getBandOffsets();
		int min = Integer.MAX_VALUE;
		for (int o : offs) {
			min = Math.min(min, o);
		}
		return min == Integer.MAX_VALUE ? 0 : min;
	}
}
