package com.loom.graph.nodes;

import java.awt.Color;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.render.*;

/**
 * Interactive OBJ/MTL, GLB and STL viewer. Rotation inputs/outputs are radians.
 */
public class Ui3dModelNode extends BaseUINode {
    {
        nodeDescription = "Displays OBJ/MTL, GLB, or STL models. Drag to orbit, Shift-drag to pan, scroll or pinch to zoom, and double-click to reset. X and Y set elevation and azimuth in radians relative to the default 20° view. Z rotates the model. Supports lighting, textures, shadows, ground, and culling.";
    }

	public Ui3dModelNode(Graph graph) {
		super(graph, false);
		input("model", Object.class, null);
		input("model-file-path", String.class, "");
		input("model-data", byte[].class, null);
		input("model-format", String.class, "auto");
		input("obj-string", String.class, "");
		input("resource-directory", String.class, "");
		input("texture-file-path", String.class, "");
		input("width", Number.class, 800);
		input("height", Number.class, 600);
		for (String axis : new String[] { "x", "y", "z" }) {
			input("rotation-" + axis, Number.class, 0.0);
			output("current-rotation-" + axis, Number.class);
		}
		input("zoom", Number.class, 1.0);
		output("current-zoom", Number.class);
		for (String name : new String[] { "enable-lighting", "enable-textures", "enable-shadows", "show-ground",
				"enable-backface-culling" })
			input(name, Boolean.class, true);
		input("ambient-light", Number.class, .25);
		input("light-intensity", Number.class, 1.0);
		input("light-x", Number.class, -3.0);
		input("light-y", Number.class, 5.0);
		input("light-z", Number.class, 4.0);
		input("background-color", String.class, "#20242b");
		input("material-color", String.class, "");
		input("material-metallic", Number.class, null);
		input("material-roughness", Number.class, null);
		output("current-model-path", String.class);
		output("loaded-format", String.class);
		output("loaded", Boolean.class);
		output("render-backend", String.class);
		output("error", String.class);
		output("value", Model3d.class);
		for (String name : new String[] { "triangle-count", "vertex-count", "texture-count", "material-count" })
			output(name, Number.class);
	}

	private void input(String name, Class<?> type, Object value) {
		addAttribute(new Attribute(this, type, name, IOState.INPUT, false));
		if (value != null)
			setAttributeValue(name, value);
	}

	private void output(String name, Class<?> type) {
		addAttribute(new Attribute(this, type, name, IOState.OUTPUT, false));
	}

	private String text(String name) {
		String value = getAttributeValueAs(name, String.class);
		return value == null ? "" : value.trim();
	}

	private double number(String name, double fallback, double min, double max) {
		Number value = getAttributeValueAs(name, Number.class);
		double result = value == null ? fallback : value.doubleValue();
		if (!Double.isFinite(result) || result < min || result > max)
			throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
		return result;
	}

	private boolean flag(String name) {
		return !Boolean.FALSE.equals(getAttributeValueAs(name, Boolean.class));
	}

	@Override
	public void execute() {
		setAttributeValue("loaded", false);
		setAttributeValue("render-backend", "");
		setAttributeValue("error", "");
		setAttributeValue("current-model-path", "");
		setAttributeValue("loaded-format", "");
		setAttributeValue("value", null);
		for (String name : new String[] { "triangle-count", "vertex-count", "texture-count", "material-count" })
			setAttributeValue(name, 0);
		if (!getGraph().canCreateUI)
			return;
		Model3dDisplay display = null;
		try {
			Model3d.Vec light = new Model3d.Vec(number("light-x", -3, -1e6, 1e6), number("light-y", 5, -1e6, 1e6),
					number("light-z", 4, -1e6, 1e6));
			if (light.dot(light) < 1e-12)
				throw new IllegalArgumentException("Light direction cannot be zero");
			Model3dRenderer.Settings settings = new Model3dRenderer.Settings((int) number("width", 800, 16, 4096),
					(int) number("height", 600, 16, 4096), number("rotation-x", 0, -1e6, 1e6),
					number("rotation-y", 0, -1e6, 1e6), number("rotation-z", 0, -1e6, 1e6), number("zoom", 1, .1, 10),
					flag("enable-lighting"), flag("enable-textures"), flag("enable-shadows"), flag("show-ground"),
					flag("enable-backface-culling"), number("ambient-light", .25, 0, 10),
					number("light-intensity", 1, 0, 10), light, Color.decode(text("background-color")).getRGB());
			if (getGraphicsPanel() == null)
				throw new IllegalStateException("Ui3dModelNode requires a UI camera or parent");
			// Attach the display before loading. Its placeholder immediately reserves
			// the requested width and height, including a completely uninitialized node.
			display = new Model3dDisplay(getGraphicsPanel(), null, settings);
			display.setCamera(getCamera());
			setUIOutput(display);
			super.execute();

			try {
				Object modelValue = getAttributeValueAs("model", Object.class);
				if (modelValue != null && (!(modelValue instanceof String path) || !path.isBlank())) {
					loadValue(display, modelValue);
				} else {
					loadConfiguredModel(display);
				}
			} catch (Exception e) {
				setAttributeValue("error", e.getMessage() == null ? e.toString() : e.getMessage());
			}

			while (getGraph().isRunning && !display.isDestroyed()) {
				publish(display);
				Thread.sleep(32);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			setAttributeValue("error", e.getMessage() == null ? e.toString() : e.getMessage());
		} finally {
			if (display != null)
				display.destroy();
			setAttributeValue("loaded", false);
		}
	}

	private void loadValue(Model3dDisplay display, Object value) throws Exception {
		if (value instanceof Model3d model) {
			if (!text("material-color").isEmpty() || !text("texture-file-path").isEmpty()
					|| getAttribute("material-metallic").getValue() != null || getAttribute("material-roughness").getValue() != null) {
				model = model.copyMaterials();
				prepareModel(model, resourceBase(null));
			}
			installModel(display, model, "model3d", "");
			return;
		}
		Path path;
		if (value instanceof File file)
			path = file.toPath();
		else if (value instanceof Path suppliedPath)
			path = suppliedPath;
		else if (value instanceof String suppliedPath)
			path = Path.of(suppliedPath);
		else
			throw new IllegalArgumentException("model must be a Model3d, File, Path, or string file path");

		path = path.toAbsolutePath().normalize();
		String name = path.getFileName() == null ? "" : path.getFileName().toString();
		int dot = name.lastIndexOf('.');
		if (dot < 0)
			throw new IllegalArgumentException("Model path must end in .obj, .glb, or .stl: " + path);
		String format = name.substring(dot + 1).toLowerCase(Locale.ROOT);
		if (!format.equals("obj") && !format.equals("glb") && !format.equals("stl"))
			throw new IllegalArgumentException("Unsupported model file extension: ." + format);
		Path base = resourceBase(path);
		Model3d model = Model3dLoader.load(Files.readAllBytes(path), format, base);
		prepareModel(model, base);
		installModel(display, model, format, path.toString());
	}

	private void loadConfiguredModel(Model3dDisplay display) throws Exception {
		String path = text("model-file-path");
		String format = text("model-format").toLowerCase(Locale.ROOT);
		String obj = text("obj-string");
		Path file = path.isEmpty() ? null : Path.of(path).toAbsolutePath();
		byte[] data = getAttributeValueAs("model-data", byte[].class);
		if ((data == null || data.length == 0) && file == null && obj.isEmpty())
			return;

		Path base = resourceBase(file);
		if (data == null || data.length == 0) {
			if (file != null)
				data = Files.readAllBytes(file);
			else {
				data = obj.getBytes(StandardCharsets.UTF_8);
				if (format.isEmpty() || format.equals("auto"))
					format = "obj";
			}
		}
		if (format.isEmpty() || format.equals("auto")) {
			if (data.length >= 4 && data[0] == 'g' && data[1] == 'l' && data[2] == 'T' && data[3] == 'F')
				format = "glb";
			else if (file != null && path.lastIndexOf('.') >= 0)
				format = path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
			else
				throw new IllegalArgumentException("Set model-format to obj, glb, or stl for raw model-data");
		}
		Model3d model = Model3dLoader.load(data, format, base);
		prepareModel(model, base);
		installModel(display, model, format, file == null ? "" : file.toString());
	}

	private Path resourceBase(Path file) {
		String directory = text("resource-directory");
		return !directory.isEmpty() ? Path.of(directory).toAbsolutePath() : file == null ? null : file.getParent();
	}

	private void prepareModel(Model3d model, Path base) throws Exception {
		Color color = text("material-color").isEmpty() ? null : Color.decode(text("material-color"));
		Path texturePath = text("texture-file-path").isEmpty() ? null : Path.of(text("texture-file-path"));
		if (texturePath != null && !texturePath.isAbsolute() && base != null
				&& (Files.exists(base.resolve(texturePath)) || !Files.exists(texturePath)))
			texturePath = base.resolve(texturePath);
		java.awt.image.BufferedImage texture = texturePath == null ? null : Model3dLoader.image(texturePath);
		for (Model3d.Material material : model.materials) {
			if (color != null) {
				material.linearColor = false;
				material.r = color.getRed() / 255.;
				material.g = color.getGreen() / 255.;
				material.b = color.getBlue() / 255.;
			}
			if (texture != null) {
				material.texture = texture;
				if (color == null)
					material.r = material.g = material.b = 1;
			}
			material.metallic = number("material-metallic", material.metallic, 0, 1);
			material.roughness = number("material-roughness", material.roughness, 0, 1);
		}
	}

	private void installModel(Model3dDisplay display, Model3d model, String format, String path) {
		display.setValue(model);
		setAttributeValue("value", model);
		setAttributeValue("current-model-path", path);
		setAttributeValue("loaded-format", format);
		setAttributeValue("triangle-count", model.triangles.size());
		setAttributeValue("vertex-count", model.vertexCount);
		setAttributeValue("texture-count", model.textureCount());
		setAttributeValue("material-count", model.materials.size());
	}

	private void publish(Model3dDisplay display) {
		setAttributeValue("value", display.getValue());
		setAttributeValue("loaded", display.isReady());
		setAttributeValue("render-backend", display.getBackend());
		setAttributeValue("current-zoom", display.getZoom());
		double[] rotation = display.getRotation();
		String[] axes = { "x", "y", "z" };
		for (int i = 0; i < 3; i++)
			setAttributeValue("current-rotation-" + axes[i], rotation[i]);
		if (!display.getError().isEmpty()) {
			setAttributeValue("error", display.getError());
			setAttributeValue("loaded", false);
		}
	}
}
