package com.loom.graph.nodes;

import static org.lwjgl.opengl.GL11.GL_COLOR_BUFFER_BIT;
import static org.lwjgl.opengl.GL11.GL_FLOAT;
import static org.lwjgl.opengl.GL11.GL_LINEAR;
import static org.lwjgl.opengl.GL11.GL_RGBA;
import static org.lwjgl.opengl.GL11.GL_RGBA8;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER;
import static org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER;
import static org.lwjgl.opengl.GL11.GL_TRIANGLES;
import static org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE;
import static org.lwjgl.opengl.GL11.GL_UNSIGNED_INT;
import static org.lwjgl.opengl.GL11.glBindTexture;
import static org.lwjgl.opengl.GL11.glClear;
import static org.lwjgl.opengl.GL11.glDeleteTextures;
import static org.lwjgl.opengl.GL11.glDrawElements;
import static org.lwjgl.opengl.GL11.glGenTextures;
import static org.lwjgl.opengl.GL11.glReadPixels;
import static org.lwjgl.opengl.GL11.glTexImage2D;
import static org.lwjgl.opengl.GL11.glTexParameteri;
import static org.lwjgl.opengl.GL11.glTexSubImage2D;
import static org.lwjgl.opengl.GL11.glViewport;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15.GL_STATIC_DRAW;
import static org.lwjgl.opengl.GL15.glBindBuffer;
import static org.lwjgl.opengl.GL15.glBufferData;
import static org.lwjgl.opengl.GL15.glDeleteBuffers;
import static org.lwjgl.opengl.GL15.glGenBuffers;
import static org.lwjgl.opengl.GL20.glEnableVertexAttribArray;
import static org.lwjgl.opengl.GL20.glGetUniformLocation;
import static org.lwjgl.opengl.GL20.glUniform1f;
import static org.lwjgl.opengl.GL20.glUniform1i;
import static org.lwjgl.opengl.GL20.glUniform2f;
import static org.lwjgl.opengl.GL20.glUniform3f;
import static org.lwjgl.opengl.GL20.glUniform4f;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL20.glVertexAttribPointer;
import static org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0;
import static org.lwjgl.opengl.GL30.GL_FRAMEBUFFER;
import static org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE;
import static org.lwjgl.opengl.GL30.glBindFramebuffer;
import static org.lwjgl.opengl.GL30.glBindVertexArray;
import static org.lwjgl.opengl.GL30.glCheckFramebufferStatus;
import static org.lwjgl.opengl.GL30.glDeleteFramebuffers;
import static org.lwjgl.opengl.GL30.glDeleteVertexArrays;
import static org.lwjgl.opengl.GL30.glFramebufferTexture2D;
import static org.lwjgl.opengl.GL30.glGenFramebuffers;
import static org.lwjgl.opengl.GL30.glGenVertexArrays;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;
import org.lwjgl.BufferUtils;

import com.loom.GLContextManager;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ShaderApplyNode extends Node {
    {
        nodeDescription = "Renders an image using a compiled OpenGL shader program and typed uniform/texture parameters, optionally assembled from dynamic terminals, and reads the GPU result back into a BufferedImage. Use it for feed-forward image filters and effects in a processing pipeline or module (image in, image out, run on demand); for real-time or animated graphics (games, 3D, simulations, interactive shader art) use one UiCanvas with render(Gpu gpu) instead of re-running shader nodes in a loop.";
    }

	private static final int TEXTURE_UNIT_BASE = 0;
	private static final int TEXTURE_UNIT = 0;

	// Cached OpenGL resources
	private int vao = -1;
	private int vbo = -1;
	private int ebo = -1;
	private int fbo = -1;
	private int inputTexture = -1;
	private int outputTexture = -1;
	private Map<String, Integer> additionalTextures = new HashMap<>();
	// Cache dimensions to detect resizing
	private int cachedWidth = -1;
	private int cachedHeight = -1;

	public ShaderApplyNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "shaderProgram", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONArray.class, "parameters", IOState.INPUT, false));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	private void initializeResources(int width, int height) {
		GLContextManager.ensureContext();

		// Create static geometry resources if they don't exist
		// if (vao == -1) {
		// Create and set up VAO
		vao = glGenVertexArrays();
		glBindVertexArray(vao);

		// Create and set up VBO
		vbo = glGenBuffers();
		glBindBuffer(GL_ARRAY_BUFFER, vbo);

		float[] vertices = { -1.0f, -1.0f, 0.0f, 1.0f, // Bottom-left
				1.0f, -1.0f, 1.0f, 1.0f, // Bottom-right
				-1.0f, 1.0f, 0.0f, 0.0f, // Top-left
				1.0f, 1.0f, 1.0f, 0.0f // Top-right
		};

		FloatBuffer vertexBuffer = BufferUtils.createFloatBuffer(vertices.length);
		vertexBuffer.put(vertices).flip();
		glBufferData(GL_ARRAY_BUFFER, vertexBuffer, GL_STATIC_DRAW);

		// Set up vertex attributes
		glEnableVertexAttribArray(0);
		glVertexAttribPointer(0, 2, GL_FLOAT, false, 4 * Float.BYTES, 0);
		glEnableVertexAttribArray(1);
		glVertexAttribPointer(1, 2, GL_FLOAT, false, 4 * Float.BYTES, 2 * Float.BYTES);

		// Create and set up EBO
		ebo = glGenBuffers();
		glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo);

		IntBuffer indexBuffer = BufferUtils.createIntBuffer(6);
		indexBuffer.put(new int[] { 0, 1, 2, 2, 1, 3 }).flip();
		glBufferData(GL_ELEMENT_ARRAY_BUFFER, indexBuffer, GL_STATIC_DRAW);
		// }

		// Create or recreate size-dependent resources if needed
		if (fbo == -1 || width != cachedWidth || height != cachedHeight) {
			// Cleanup old resources if they exist
			if (fbo != -1) {
				// Detach textures from FBO before deletion
				glBindFramebuffer(GL_FRAMEBUFFER, fbo);
				glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
				glDeleteFramebuffers(fbo);
				glDeleteTextures(inputTexture);
				glDeleteTextures(outputTexture);
			}

			// Create new FBO and textures
			fbo = glGenFramebuffers();
			inputTexture = glGenTextures();
			outputTexture = glGenTextures();

			// Set up input texture
			glActiveTexture(GL_TEXTURE0 + TEXTURE_UNIT);
			glBindTexture(GL_TEXTURE_2D, inputTexture);
			glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);

			// Set up output texture
			glBindTexture(GL_TEXTURE_2D, outputTexture);
			glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
			glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);

			// Set up FBO
			glBindFramebuffer(GL_FRAMEBUFFER, fbo);
			glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, outputTexture, 0);

			if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
				throw new RuntimeException("Framebuffer is not complete");
			}

			cachedWidth = width;
			cachedHeight = height;
		}
	}

	private void setupParameter(int program, JSONObject param, int textureUnit) {
		String name = param.getString("name");
		String type = param.getString("type");

		switch (type) {
		case "float":
			float floatValue = (float) param.getDouble("value");
			glUniform1f(glGetUniformLocation(program, name), floatValue);
			break;

		case "vec2":
			
			JSONArray vec2 = param.getJSONArray("value");
			glUniform2f(glGetUniformLocation(program, name), (float) vec2.getDouble(0), (float) vec2.getDouble(1));
			break;

		case "vec3":
			JSONArray vec3 = param.getJSONArray("value");
			glUniform3f(glGetUniformLocation(program, name), (float) vec3.getDouble(0), (float) vec3.getDouble(1),
					(float) vec3.getDouble(2));
			break;

		case "vec4":
			
			JSONArray vec4 = param.getJSONArray("value");
			glUniform4f(glGetUniformLocation(program, name), (float) vec4.getDouble(0), (float) vec4.getDouble(1),
					(float) vec4.getDouble(2), (float) vec4.getDouble(3));
			break;

		case "texture":

			BufferedImage textureImage = (BufferedImage) param.get("value");
			if (textureImage != null) {
				int textureId = additionalTextures.computeIfAbsent(name, k -> glGenTextures());

				glActiveTexture(GL_TEXTURE0 + textureUnit);
				glBindTexture(GL_TEXTURE_2D, textureId);

				// Upload texture data
				ByteBuffer buffer = BufferUtils
						.createByteBuffer(textureImage.getWidth() * textureImage.getHeight() * 4);
				for (int y = 0; y < textureImage.getHeight(); y++) {
					for (int x = 0; x < textureImage.getWidth(); x++) {
						int pixel = textureImage.getRGB(x, y);
						buffer.put((byte) ((pixel >> 16) & 0xFF));
						buffer.put((byte) ((pixel >> 8) & 0xFF));
						buffer.put((byte) (pixel & 0xFF));
						buffer.put((byte) ((pixel >> 24) & 0xFF));
					}
				}
				buffer.flip();

				glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, textureImage.getWidth(), textureImage.getHeight(), 0, GL_RGBA,
						GL_UNSIGNED_BYTE, buffer);
				glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
				glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);

				glUniform1i(glGetUniformLocation(program, name), textureUnit);
			}
			break;
		}
	}

	@Override
	public void execute() {
		BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
		Integer program = getAttributeValueAs("shaderProgram", Integer.class);
		JSONArray parameters = null;
		if(getAttribute("parameters").getValue() instanceof JSONArray ) {
			parameters = (JSONArray) getAttribute("parameters").getValue();
		}

		if (program == null) {
			setAttributeValue("error", "Shader program is null");
			return;
		}
		if (parameters == null) {
			parameters = new JSONArray();

		}

		for (Attribute attr : getAttributes()) {
			String attrName = attr.label;
			if (attrName.startsWith("(") && attrName.contains(")")) {
				// Parse the type and name from the attribute
				String type = attrName.substring(1, attrName.indexOf(")")).trim();
				String name = attrName.substring(attrName.indexOf(")") + 1).trim();
				Object value = attr.getValue();

				if (value != null) {
					// Create a parameter object for the shader input
					JSONObject param = new JSONObject();
					param.put("name", name);
					param.put("type", type);
					if (value instanceof Float[]) {
						param.put("value", new JSONArray((Float[])value));
					} else {
						param.put("value", value);
					}
					// If parameters array doesn't exist, create it
					if (parameters == null) {
						parameters = new JSONArray();
					}
					parameters.put(param);
				}
			}
		}

		try {
			GLContextManager.ensureContext();

			// Initialize or update resources
			if (inputImage != null) {
				initializeResources(inputImage.getWidth(), inputImage.getHeight());

				// Upload input image data
				ByteBuffer buffer = BufferUtils.createByteBuffer(inputImage.getWidth() * inputImage.getHeight() * 4);
				for (int y = 0; y < inputImage.getHeight(); y++) {
					for (int x = 0; x < inputImage.getWidth(); x++) {
						int pixel = inputImage.getRGB(x, y);
						buffer.put((byte) ((pixel >> 16) & 0xFF));
						buffer.put((byte) ((pixel >> 8) & 0xFF));
						buffer.put((byte) (pixel & 0xFF));
						buffer.put((byte) ((pixel >> 24) & 0xFF));
					}
				}
				buffer.flip();

				glBindTexture(GL_TEXTURE_2D, inputTexture);
				glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, inputImage.getWidth(), inputImage.getHeight(), GL_RGBA,
						GL_UNSIGNED_BYTE, buffer);
			}
			// Set up shader and viewport
			if (inputImage != null) {
				glViewport(0, 0, inputImage.getWidth(), inputImage.getHeight());
			} else {
				glViewport(0, 0, 1024, 1024);
			}
			glUseProgram(program);
			if (inputImage != null) {
				// Bind input texture
				glActiveTexture(GL_TEXTURE0 + TEXTURE_UNIT_BASE);
				glBindTexture(GL_TEXTURE_2D, inputTexture);
				glUniform1i(glGetUniformLocation(program, "inputTexture"), TEXTURE_UNIT_BASE);
			}
			// Set up additional parameters
			if (parameters != null) {
				for (int i = 0; i < parameters.length(); i++) {
					JSONObject param = parameters.getJSONObject(i);
					setupParameter(program, param, TEXTURE_UNIT_BASE + i + 1);
				}
			}

			// Render
			glBindFramebuffer(GL_FRAMEBUFFER, fbo);
			glClear(GL_COLOR_BUFFER_BIT);

			glBindVertexArray(vao);
			glDrawElements(GL_TRIANGLES, 6, GL_UNSIGNED_INT, 0);

			// Read back result
			ByteBuffer outputBuffer = BufferUtils.createByteBuffer(inputImage.getWidth() * inputImage.getHeight() * 4);
			glReadPixels(0, 0, inputImage.getWidth(), inputImage.getHeight(), GL_RGBA, GL_UNSIGNED_BYTE, outputBuffer);

			// Create output image
			BufferedImage outputImage = new BufferedImage(inputImage.getWidth(), inputImage.getHeight(),
					BufferedImage.TYPE_INT_ARGB);
			for (int y = 0; y < inputImage.getHeight(); y++) {
				for (int x = 0; x < inputImage.getWidth(); x++) {
					int i = (y * inputImage.getWidth() + x) * 4;
					int r = outputBuffer.get(i) & 0xFF;
					int g = outputBuffer.get(i + 1) & 0xFF;
					int b = outputBuffer.get(i + 2) & 0xFF;
					int a = outputBuffer.get(i + 3) & 0xFF;
					outputImage.setRGB(x, inputImage.getHeight() - 1 - y, (a << 24) | (r << 16) | (g << 8) | b);
				}
			}

			setAttributeValue("outputImage", outputImage);
			setAttributeValue("error", null);
		} catch (Exception e) {
			setAttributeValue("error", "Shader execution failed: " + e.getMessage());
			setAttributeValue("outputImage", null);
			e.printStackTrace();
		}
	}

	@Override
	public void onGraphReset() {
		cleanupResources();
	}

	private void cleanupResources() {
		try {
			GLContextManager.ensureContext();
			if (fbo != -1) {
				// Detach textures from FBO before deletion
				glBindFramebuffer(GL_FRAMEBUFFER, fbo);
				glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
				glBindFramebuffer(GL_FRAMEBUFFER, 0);
			}
			if (vao != -1) {
				glDeleteVertexArrays(vao);
			}
			if (vbo != -1) {
				glBindBuffer(GL_ARRAY_BUFFER, 0);
				glDeleteBuffers(vbo);
			}
			if (ebo != -1) {
				glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
				glDeleteBuffers(ebo);
			}
			if (inputTexture != -1) {
				glBindTexture(GL_TEXTURE_2D, 0);
				glDeleteTextures(inputTexture);
			}
			if (outputTexture != -1) {
				glBindTexture(GL_TEXTURE_2D, 0);
				glDeleteTextures(outputTexture);
			}
			if (fbo != -1) {
				glDeleteFramebuffers(fbo);
			}
		} catch (Exception e) {
			// If we can't ensure context, we can't clean up OpenGL resources
			// but we should still reset our tracked state
		}

		vao = -1;
		vbo = -1;
		ebo = -1;
		inputTexture = -1;
		outputTexture = -1;
		fbo = -1;
		cachedWidth = -1;
		cachedHeight = -1;
	}
}
