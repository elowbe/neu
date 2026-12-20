package com.loom.localmodels;

import java.io.IOException;

/** A model was not loaded because it would not fit. The message says what to do about it. */
public final class LocalModelMemoryException extends IOException {
	private static final long serialVersionUID = 1L;

	LocalModelMemoryException(String message) {
		super(message);
	}
}
