package com.jinteractive.gui;

import java.io.File;
import java.util.List;

/**
 * Marker interface for displays that can accept OS-level file drag-and-drop.
 * Implementations should return true if the drop was handled.
 */
public interface FileDropTarget {
    boolean onFilesDropped(List<File> files);

    /**
     * Called repeatedly while a file drag hovers over the display, so it can show drop
     * feedback. The file list may be empty when the platform withholds it until the drop.
     * Return true if the display would accept the drop.
     */
    default boolean onFilesDragOver(List<File> files) {
        return true;
    }

    /** Called when a file drag leaves the display or is cancelled. */
    default void onFilesDragExit() {
    }
}
