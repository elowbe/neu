package com.jinteractive.gui.callbacks;

public interface TextInputCallback {
	public void act(String text);
	public void onType(char c);
	public void onNewLine(boolean isControlDown, boolean isShiftDown, boolean isAltDown);
}
