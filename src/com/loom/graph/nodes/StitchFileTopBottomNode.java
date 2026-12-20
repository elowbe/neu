package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import javax.imageio.ImageIO;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class StitchFileTopBottomNode extends Node {
    {
        nodeDescription = "Appends donorImage beneath an existing image file, proportionally scaling it to the existing image's width and overwriting that file. Creates the file directly from donorImage if it does not exist.";
    }

	public StitchFileTopBottomNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "targetPath", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "donorImage", IOState.INPUT, true));

		addAttribute(new Attribute(this, String.class, "outputPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String targetPath = getAttributeValueAs("targetPath", String.class);
		BufferedImage donorImage = getAttributeValueAs("donorImage", BufferedImage.class);

		if (targetPath == null || targetPath.trim().isEmpty()) {
			setError("Target image path must be provided");
			return;
		}
		if (donorImage == null) {
			setError("Donor image must be provided");
			return;
		}

		File targetFile = new File(targetPath);
		File targetDir = targetFile.getParentFile();
		if (targetDir != null && !targetDir.exists()) {
			setError("Target directory does not exist: " + targetDir.getAbsolutePath());
			return;
		}

		BufferedImage existingImage = null;
		Graphics2D graphics = null;
		BufferedImage combinedImage = null;
		try {
			String formatName = determineFormatName(targetPath);

			if (!targetFile.exists()) {
				// If no target exists, simply save the donor image as the target
				ImageIO.write(donorImage, formatName, targetFile);
				getAttribute("outputPath").setValue(targetPath);
				getAttribute("error").setValue(null);
				return;
			}

			// Load existing image safely and close the stream afterwards
			try (InputStream is = Files.newInputStream(targetFile.toPath())) {
				existingImage = ImageIO.read(is);
			}
			if (existingImage == null) {
				setError("Could not read existing target image: " + targetPath);
				return;
			}

			int targetWidth = existingImage.getWidth();
			int donorNewHeight = calculateNewHeight(donorImage.getWidth(), donorImage.getHeight(), targetWidth);
			int combinedHeight = existingImage.getHeight() + donorNewHeight;

			int combinedType = ("jpg".equals(formatName) || "jpeg".equals(formatName))
					? BufferedImage.TYPE_INT_RGB
					: BufferedImage.TYPE_INT_ARGB;
			combinedImage = new BufferedImage(targetWidth, combinedHeight, combinedType);

			graphics = combinedImage.createGraphics();
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

			// Draw the existing image at the top without scaling changes
			graphics.drawImage(existingImage, 0, 0, existingImage.getWidth(), existingImage.getHeight(), null);
			// Draw the donor image scaled to the target width below existing image
			graphics.drawImage(donorImage, 0, existingImage.getHeight(), targetWidth, donorNewHeight, null);

			// Persist the stitched result back to the same file
			ImageIO.write(combinedImage, formatName, targetFile);

			getAttribute("outputPath").setValue(targetPath);
			getAttribute("error").setValue(null);
		} catch (Exception e) {
			setError("Error stitching image to file: " + e.getMessage());
		} finally {
			if (graphics != null) {
				graphics.dispose();
			}
			// Release image resources we created/loaded
			if (combinedImage != null) {
				combinedImage.flush();
			}
			if (existingImage != null) {
				existingImage.flush();
			}
		}
	}

	private int calculateNewHeight(int originalWidth, int originalHeight, int targetWidth) {
		double aspectRatio = (double) originalHeight / (double) originalWidth;
		return (int) Math.round(targetWidth * aspectRatio);
	}

	private String determineFormatName(String targetPath) {
		int idx = targetPath.lastIndexOf('.');
		if (idx == -1 || idx == targetPath.length() - 1) {
			return "png";
		}
		String ext = targetPath.substring(idx + 1).toLowerCase();
		if ("jpg".equals(ext) || "jpeg".equals(ext) || "png".equals(ext) || "bmp".equals(ext) || "gif".equals(ext)) {
			return "jpeg".equals(ext) ? "jpg" : ext;
		}
		return "png";
	}

	private void setError(String message) {
		getAttribute("outputPath").setValue(null);
		getAttribute("error").setValue(message);
	}
}


