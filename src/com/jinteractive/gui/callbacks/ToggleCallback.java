package com.jinteractive.gui.callbacks;

public interface ToggleCallback {
    /**
     * Called when the toggle state changes
     * @param isToggled the new toggle state
     */
    void onToggle(boolean isToggled);
}