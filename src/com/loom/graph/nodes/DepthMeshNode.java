package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import com.loom.DepthMeshRenderer;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class DepthMeshNode extends Node {
    {
        nodeDescription = "Creates a textured depth mesh from equal-sized color and depth images, renders it at the requested X/Y rotation, and optionally exports the mesh to the supplied path; returns the rendered view and export status.";
    }

	private DepthMeshRenderer renderer;
	private boolean exportRequested = false;
	private String lastExportPath = null;

	public DepthMeshNode(Graph graph) {
		super(graph);

		// Input attributes
		addAttribute(new Attribute(this, BufferedImage.class, "color-image", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "depth-image", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "rotation-x", IOState.INPUT, true));
		addAttribute(new Attribute(this, Number.class, "rotation-y", IOState.INPUT, true));
		addAttribute(new Attribute(this, Boolean.class, "export-mesh", IOState.INPUT, true, false)); // Optional trigger
																										// for OBJ
																										// export
		addAttribute(new Attribute(this, String.class, "export-path", IOState.INPUT, true, "")); // Optional export path

		// Output attributes
		addAttribute(new Attribute(this, BufferedImage.class, "rendered-view", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "export-status", IOState.OUTPUT, false));
		
		BufferedImage colorImage = (BufferedImage) getAttribute("color-image").getValue();
		
	}

	

	@Override
	public void execute() {
		BufferedImage colorImage = (BufferedImage) getAttribute("color-image").getValue();
		BufferedImage depthImage = (BufferedImage) getAttribute("depth-image").getValue();
		Float rotX = getAttributeValueAs("rotation-x", Number.class).floatValue();
		Float rotY = getAttributeValueAs("rotation-y", Number.class).floatValue();
		Boolean shouldExport = (Boolean) getAttribute("export-mesh").getValue();
		String exportPath = (String) getAttribute("export-path").getValue();

		// Validate inputs
		if (colorImage == null || depthImage == null) {
			setAttribute("export-status", "Error: Missing input images");
			return;
		}

		if (colorImage.getWidth() != depthImage.getWidth() || colorImage.getHeight() != depthImage.getHeight()) {
			setAttribute("export-status", "Error: Image dimensions mismatch");
			return;
		}

		if (colorImage != null) {
			renderer = new DepthMeshRenderer(colorImage.getWidth(), colorImage.getHeight());
		}
		setAttribute("export-status", "Ready");
		
		// Initialize renderer if needed
		if (renderer == null || renderer.getWidth() != colorImage.getWidth()
				|| renderer.getHeight() != colorImage.getHeight()) {
			if (renderer != null) {
				renderer.cleanup();
			}
			renderer = new DepthMeshRenderer(colorImage.getWidth(), colorImage.getHeight());
		}

		try {
			// Render the current view
			BufferedImage renderedView = renderer.render(colorImage, depthImage, (float) Math.toRadians(rotX),(float) Math.toRadians(rotY));
			setAttribute("rendered-view", renderedView);

			// Handle mesh export if requested
			if (shouldExport && !exportPath.isEmpty() && (!exportPath.equals(lastExportPath) || !exportRequested)) {

				exportRequested = true;
				lastExportPath = exportPath;

				// Create export directory if it doesn't exist
				File exportDir = new File(exportPath).getParentFile();
				if (exportDir != null && !exportDir.exists()) {
					exportDir.mkdirs();
				}

				// Generate timestamp for unique filenames
				String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));

				// Create file paths
				String objFileName = String.format("mesh_%s.obj", timestamp);
				String mtlFileName = String.format("mesh_%s.mtl", timestamp);
				Path objPath = Path.of(exportPath, objFileName);
				Path mtlPath = Path.of(exportPath, mtlFileName);

				// Export the mesh
				renderer.saveToObj(colorImage, depthImage, objPath.toString(), mtlPath.toString());

				setAttribute("export-status", String.format("Mesh exported successfully to %s", objPath));
			} else {
				exportRequested = false;
			}

		} catch (Exception e) {
			setAttribute("export-status", "Error: " + e.getMessage());
			e.printStackTrace();
		}
	}

	@Override
	public void reset() {

		super.reset();
	}

	@Override
	public void onGraphReset() {
		// TODO Auto-generated method stub
		super.onGraphReset();
		if (renderer != null) {
			renderer.cleanup();
			renderer = null;
		}
	}

	/**
	 * Helper method to validate image dimensions
	 */
	private boolean validateImageDimensions(BufferedImage img1, BufferedImage img2) {
		if (img1 == null || img2 == null)
			return false;
		return img1.getWidth() == img2.getWidth() && img1.getHeight() == img2.getHeight();
	}
}