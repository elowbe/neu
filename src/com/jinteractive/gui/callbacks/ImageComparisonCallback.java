package com.jinteractive.gui.callbacks;

import java.awt.image.BufferedImage;

/**
 * Callback interface for handling the result of an image comparison operation.
 */
public interface ImageComparisonCallback {

    void onComparison(BufferedImage selectedImage);

}