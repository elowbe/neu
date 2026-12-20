package com.loom.graph.nodes;

import java.awt.Color;
import java.awt.image.BufferedImage;

import org.json.JSONObject;

import com.jinteractive.main.Colors;
import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import groovy.lang.GroovyShell;
import groovy.lang.MetaMethod;
import groovy.lang.Script;

public class CPUPixelShaderNode extends Node {
    {
        nodeDescription = "Compiles a Groovy shader and calls its shade(image, mask, pixelX, pixelY, pixelColor, maskColor, inputs) method for every input pixel. Each call must return an ARGB Integer or Color; outputs the rendered image.";
    }


	public CPUPixelShaderNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "output-image", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "input-image", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "input-mask", IOState.INPUT, false));

		addAttribute(new Attribute(this, String.class, "shader", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "inputs", IOState.INPUT, false));

		getAttribute("shader").setValue(
				"def shade(image, mask, pixelX, pixelY, pixelColor, maskColor, inputs){\n    //put code here\n    return Colors.black;\n}");

		category = Constants.CATAGORY_GROOVY;
	}

	private void executeCode() {
		BufferedImage input = getAttributeValueAs("input-image", BufferedImage.class);
		BufferedImage mask = getAttributeValueAs("input-mask", BufferedImage.class);
		JSONObject inputs = getAttributeValueAs("inputs", JSONObject.class);
		if (inputs == null) {
			inputs = new JSONObject();
		}
		String shader = getAttributeValueAs("shader", String.class);
		BufferedImage outputImg = new BufferedImage(input.getWidth(), input.getHeight(), input.getType());

		// Prepare imports
		StringBuilder pre = new StringBuilder();
		pre.append("import org.json.*;\n").append("import java.awt.image.*;\n").append("import java.lang.*;\n")
				.append("import org.json.*;\n").append("import java.awt.*;\n").append("import com.loom.graph.*;\n")
				.append("import com.loom.*;\n").append("import com.jinteractive.main.Colors;\n");

		// Create shell once
		GroovyShell shell = new GroovyShell();

		// Compile script once
		Script script = shell.parse(pre.toString() + "\n" + shader);

		// Get the shader method from the script
		MetaMethod shadeMethod = script.getMetaClass().getMetaMethod("shade", new Object[] { BufferedImage.class,
				BufferedImage.class, Integer.class, Integer.class, Integer.class, Integer.class, JSONObject.class });

		if (shadeMethod == null) {
			throw new RuntimeException("Shader must define a 'shade' method with appropriate parameters");
		}

		// Process each pixel
		for (int i = 0; i < input.getWidth(); i++) {
			for (int j = 0; j < input.getHeight(); j++) {

				Object result = script.invokeMethod("shade", new Object[] { input, mask, i, j, input.getRGB(i, j),
						mask != null ? mask.getRGB(i, j) : 0, inputs

				});

				if (result instanceof Integer) {
					outputImg.setRGB(i, j, (Integer) result);
				} else if (result instanceof Color) {
					outputImg.setRGB(i, j, ((Color) result).getRGB());
				} else {
					throw new RuntimeException("Shader must return either Integer or Color");
				}
			}
		}

		setAttributeValue("output-image", outputImg);

	}

	public void execute() {
		executeCode();
	}
}
