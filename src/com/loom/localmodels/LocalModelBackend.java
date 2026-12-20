package com.loom.localmodels;

import java.io.IOException;
import java.util.List;

/** A server, or Neu itself, that can hold models in memory. */
interface LocalModelBackend {
	String id();

	String label();

	/** Where it is reached; empty for models Neu holds itself. */
	String url();

	/**
	 * Every model it can run. Throws {@link LocalModelHttp.Failure} when the server
	 * is up but unusable, and another {@link IOException} when it is not running.
	 */
	List<LocalModel> list() throws IOException, InterruptedException;

	/** @param keepMinutes how long the server may keep it idle, for servers that take one */
	void load(String id, int keepMinutes) throws IOException, InterruptedException;

	void unload(String id) throws IOException, InterruptedException;
}
