package com.loom.gpu;

/** A GPU object a {@link Gpu} tracks so it is freed when the canvas closes. */
interface GpuResource {
	void delete();
}
