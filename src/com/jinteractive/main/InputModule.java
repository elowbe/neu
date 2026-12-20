package com.jinteractive.main;

public interface InputModule {
	public void onMouseDown(ButtonType button);
	public void onMouseUp(ButtonType button);
	public void onMouseDrag(ButtonType button);

	public void onScroll(int amount,  boolean horizontal, boolean control);

	/**
	 * Receives both the traditional notched-wheel amount and the high-resolution
	 * amount supplied by AWT. Implementations that do not care about precise input
	 * keep the existing integer behavior.
	 */
	default void onScroll(int amount, double preciseAmount, boolean horizontal, boolean control) {
		onScroll(amount, horizontal, control);
	}

	/** Receives a native trackpad magnification delta when the platform supports it. */
	default void onMagnify(double amount) {
	}
}
