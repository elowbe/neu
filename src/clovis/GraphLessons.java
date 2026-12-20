package clovis;

import static clovis.GraphLesson.focus;
import static clovis.GraphLesson.from;
import static clovis.TutorialManager.Complexity.ADVANCED;
import static clovis.TutorialManager.Complexity.BEGINNER;
import static clovis.TutorialManager.Complexity.INTERMEDIATE;
import static clovis.TutorialManager.Subcategory.COMFYUI;
import static clovis.TutorialManager.Subcategory.GETTING_STARTED;
import static clovis.TutorialManager.Subcategory.LOGIC;
import static clovis.TutorialManager.Subcategory.MATH;
import static clovis.TutorialManager.Subcategory.SHADERS;
import static clovis.TutorialManager.Subcategory.SUBMODULES;
import static clovis.TutorialManager.Subcategory.WEB_SERVERS;

import java.util.List;
import java.util.Map;

import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.nodes.AdditionNode;
import com.loom.graph.nodes.AlertNode;
import com.loom.graph.nodes.AndNode;
import com.loom.graph.nodes.BooleanValueNode;
import com.loom.graph.nodes.ComfyuiGetModelsNode;
import com.loom.graph.nodes.ComfyuiWorkflowNode;
import com.loom.graph.nodes.DivisionNode;
import com.loom.graph.nodes.EmptyImageNode;
import com.loom.graph.nodes.EnvironmentVariableNode;
import com.loom.graph.nodes.EqualsNode;
import com.loom.graph.nodes.HttpReturnNode;
import com.loom.graph.nodes.HttpServerNode;
import com.loom.graph.nodes.IfNode;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.ModuleOutputNode;
import com.loom.graph.nodes.MultiplicationNode;
import com.loom.graph.nodes.ShaderApplyNode;
import com.loom.graph.nodes.ShaderCompileNode;
import com.loom.graph.nodes.ShaderInputsNode;
import com.loom.graph.nodes.TextNode;

import clovis.GraphLesson.Stage;

/** Lessons describe the same graph that Clovis builds, including all quick values and wires. */
final class GraphLessons {
	private GraphLessons() {}

	private static Stage alert(String key, String output, int x, String explanation) {
		return new Stage("result", AlertNode::new, x, -140, Map.of("message", from(key, output)), "message",
				"Inspect the result", explanation);
	}

	private static GraphLesson environment() {
		return new GraphLesson("environment-variable", "Check for an API key",
				"Read a setting by name and check whether it exists without displaying the key.",
				BEGINNER, GETTING_STARTED, "3 min", List.of(
				new Stage("key", EnvironmentVariableNode::new, -385, -310, Map.of("variableName", "DEMO_API_KEY"),
						"variableName", "Look up a name",
						"An Environment Variable node reads a setting when the graph runs. Put the name DEMO_API_KEY here. Leave the actual key in Settings. A blank name lists all variables, which can expose private values."),
				focus("key", "exists", "Check for the setting",
						"exists is true when Neu finds that name. It can still be true for an empty or expired key. Only the service can confirm whether the key works."),
				focus("key", "value", "Use the value privately",
						"An API node can receive the key through value. For this exercise, leave value and allVariables disconnected. Keep them out of Alerts and logs."),
				alert("key", "exists", 95, "Wire only exists to the Alert. Expect false if you haven’t set DEMO_API_KEY yet. This check runs locally.")),
				"Run once. In Edit → Settings → Environment Variables, click + Add, enter DEMO_API_KEY and the sample value demo-only, then Save. Run again for true. Change variableName to DEMO_MISSING to test a missing key.", true);
	}

	private static GraphLesson percent() {
		return new GraphLesson("math-percent", "Calculate a percentage",
				"Find 20% of 80 by turning a percentage into a multiplier.", BEGINNER, MATH, "3 min", List.of(
				new Stage("rate", DivisionNode::new, -590, -195, Map.of("a", 20d, "b", 100d), null,
						"Turn 20 into a fraction",
						"Division calculates a divided by b. A percentage counts parts per hundred, so 20 divided by 100 gives 0.2."),
				focus("rate", "b", "Check the denominator",
						"Keep b at 100 for percentages. If you see NaN after experimenting, check for a zero divisor."),
				new Stage("part", MultiplicationNode::new, -150, -190, Map.of("a", 80d, "b", from("rate", "output")), "b",
						"Scale the whole",
						"Multiplication receives 80 in a and the fraction through this wire. The result is one fifth of 80. What number do you expect?"),
				alert("part", "output", 300, "Send the product to Alert. Following the wires gives (20 ÷ 100) × 80, so you should see 16.")),
				"Run the graph. Then change Division’s a to 25 and run again. One quarter of 80 should give 20. Keep the wire into Multiplication in place.", true);
	}

	private static GraphLesson average() {
		return new GraphLesson("math-average", "Average three measurements",
				"Chain two additions, then divide their sum by the number of samples.", INTERMEDIATE, MATH, "4 min", List.of(
				new Stage("pair", AdditionNode::new, -835, -195, Map.of("a", 12d, "b", 18d), null,
						"Total the first two samples",
						"Imagine three temperature readings. Addition takes two at a time. Start with 12 and 18 to make a subtotal of 30."),
				new Stage("total", AdditionNode::new, -390, -195, Map.of("a", from("pair", "output"), "b", 24d), "a",
						"Include the last sample",
						"Feed that subtotal into another Addition. Its b input holds 24. Now the sum of all three readings is 54."),
				new Stage("mean", DivisionNode::new, 55, -195, Map.of("a", from("total", "output"), "b", 3d), "b",
						"Count the readings",
						"Divide the final sum by 3. Taking an average at each step would give the last reading more weight than the first two."),
				alert("mean", "output", 500, "The mean is 18. It sits between the smallest and largest readings, a useful check when the inputs change.")),
				"Run once, then replace 24 with 30. A six-degree increase across three readings should lift the mean by two, to 20.", true);
	}

	private static GraphLesson branch() {
		return new GraphLesson("logic-if", "Choose a message with If",
				"Compare a status with the word ready and show a different message for each result.", BEGINNER, LOGIC, "4 min", List.of(
				new Stage("status", EqualsNode::new, -590, -180, Map.of("value1", "ready", "value2", "ready"), "value1",
						"Compare two strings",
						"Equals checks whether value1 matches value2 exactly. Both say ready, so the equal output is the boolean true. Capital letters and spaces matter."),
				new Stage("choice", IfNode::new, -150, -210, Map.of("condition", from("status", "equal"),
						"trueValue", "Start", "falseValue", "Wait"), "condition",
						"Wire the decision",
						"Connect equal to condition. If reads that true or false signal and selects one of two values."),
				focus("choice", "falseValue", "Plan for a mismatch",
						"trueValue is Start. If the words differ, falseValue supplies Wait instead. Give both outcomes something useful to say."),
				alert("choice", "output", 300, "Use output to display the chosen text. The separate else port carries the opposite boolean.")),
				"Expect Start on the first run. Change only value1 to Ready and run again. The capital R makes the comparison false, so the message becomes Wait.", true);
	}

	private static GraphLesson both() {
		return new GraphLesson("logic-and", "Require two conditions",
				"Combine a text comparison with a switch to decide when an order can ship.", INTERMEDIATE, LOGIC, "4 min", List.of(
				new Stage("paid", EqualsNode::new, -810, -540, Map.of("value1", "paid", "value2", "paid"), "equal",
						"Check payment",
						"The equal output tells us payment is complete. Shipping also depends on a second, independent check."),
				new Stage("stock", BooleanValueNode::new, -810, 60, Map.of("value", false), "value",
						"Represent stock with a switch",
						"Boolean Value holds the stock flag. Leave it off for an item that has sold out."),
				new Stage("gate", AndNode::new, -365, -190, Map.of("input1", from("paid", "equal"),
						"input2", from("stock", "output")), null,
						"Require both flags",
						"And outputs true only when both inputs are true. A paid order with no stock still gives false."),
				new Stage("decision", IfNode::new, 70, -210, Map.of("condition", from("gate", "output"),
						"trueValue", "Ship", "falseValue", "Hold"), "condition",
						"Give the rule an outcome",
						"The combined flag drives If. Ship is available only when both checks pass. Every other combination selects Hold."),
				alert("decision", "output", 500, "Predict the result for this paid but unavailable order. Alert shows which branch won.")),
				"Run to see Hold. Turn stock on and run for Ship. Now change the first paid to pending. Even with stock, the result returns to Hold.", true);
	}

	private static GraphLesson doubleValue() {
		return new GraphLesson("create-submodule", "Create a number submodule",
				"Define a reusable graph with a Number input, a calculation and a named output.", INTERMEDIATE, SUBMODULES, "5 min", List.of(
				new Stage("input", g -> new ModuleInputNode(g, "amount", Double.class), -615, -205,
						Map.of("value", 7d), null, "Define the public input",
						"Use Ctrl+Space to find Module Input. Set Label to amount and Type to Number. A parent graph will see an input with that name."),
				focus("input", "value", "Supply a test value",
						"Set value to 7 for a standalone test. When a parent supplies a different amount, the module uses that value instead."),
				new Stage("twice", MultiplicationNode::new, -150, -190,
						Map.of("a", from("input", "output"), "b", 2d), "a", "Keep the calculation inside",
						"Wire the input’s output to Multiplication.a and set b to 2. The constant stays inside the module so callers only need to supply amount."),
				new Stage("output", g -> new ModuleOutputNode(g, "doubled", Double.class), 315, -195,
						Map.of("value", from("twice", "output")), null, "Expose the answer",
						"Create a Module Output called doubled with Type Number. Wire the product to value. In the parent, doubled will appear as an output port."),
				focus("output", "value", "Save a reusable source",
						"In a project, use File → Save As to save this graph as double.neu inside src. Open a different graph and use Edit → Import .neu Module to pick that file.")),
				"Finish leaves this example open. Run to check that 7 doubles to 14, then save it. The next lesson uses this same interface twice in a parent graph.", false);
	}

	private static GraphLesson reuse(GraphLesson child) {
		return new GraphLesson("reuse-submodule", "Reuse a submodule twice",
				"Pass the result of one module into another copy and test the parent graph.", INTERMEDIATE, SUBMODULES, "5 min", List.of(
				new Stage("first", g -> new ModuleNode(g, child.example().toJSON()), -610, -200, Map.of("amount", 3d),
						"amount", "Call the module",
						"Here’s an embedded copy of the double graph. The amount port comes from Module Input. Give it 3 and the doubled output will carry 6."),
				new Stage("second", g -> new ModuleNode(g, child.example().toJSON()), -155, -200,
						Map.of("amount", from("first", "doubled")), "amount", "Connect a second instance",
						"The second copy receives 6 from the first. Each instance has its own inputs. Doubling twice multiplies the original amount by four."),
				focus("second", "doubled", "Manage the source",
						"These examples are embedded. For a module imported from a file, Edit opens its source. Save changes there, then use Reload on the parent’s module and recheck its wires."),
				focus("first", "doubled", "Create one with the agent",
						"Try asking the agent to create and test a submodule named math/double with amount and doubled, then add it twice. Neu resolves submodule:math/double in the project’s src or the standalone graph’s submodule folder."),
				alert("second", "doubled", 320, "Send doubled from the second instance to Alert. This tests the parent and both child graphs together.")),
				"Run the graph to see 12. Change the first amount to 5 and expect 20. If a wire is missing after a reload, compare the endpoint labels and types with the parent.", true);
	}

	private static Stage server() {
		return new Stage("server", HttpServerNode::new, -560, -565,
				Map.of("port", 8765, "basePath", "/", "keystorePath", "", "keystorePassword", "",
						"allowSelfSigned", false, "autoCreateTrustedCert", false, "certificateHosts", ""),
				"port", "Choose a port",
				"HTTP Server listens on port 8765 under /. Pick an unused port. By default only this computer can connect.");
	}

	private static Stage reply(String key, int y, String path, String mime, int status, String body,
			String terminal, String title, String text) {
		return new Stage(key, HttpReturnNode::new, 100, y, Map.of("httpExchange", from("server", "GET"),
				"path", path, "mimeType", mime, "statusCode", status, "data", body), terminal, title, text);
	}

	private static GraphLesson serve() {
		return new GraphLesson("web-hello", "Serve a page over HTTP",
				"Answer a browser’s GET request with a small HTML page.", INTERMEDIATE, WEB_SERVERS, "5 min", List.of(
				server(),
				focus("server", "GET", "Follow a browser request",
						"Opening a URL in a browser sends a GET request. This output carries its path, headers and request ID to the response branch."),
				reply("hello", -350, "/hello", "text/html", 200, "<h1>Hello from Neu</h1>",
						"httpExchange", "Reply to the same browser",
						"Connect GET to HTTP Return’s httpExchange. The request ID lets Neu route the reply back to the browser that asked for it."),
				focus("hello", "path", "Match the URL",
						"The path /hello selects this reply. Status 200 signals success. The text/html MIME type tells the browser to render the heading in data."),
				focus("hello", "data", "Change the page",
						"After testing, stop the graph, edit this heading and run again. Reload the page to request the new HTML.")),
				"Finish leaves the server stopped. Press Run and visit http://localhost:8765/hello to see Hello from Neu. Press Stop to release the port. If it’s busy, change the port in both places.", false);
	}

	private static GraphLesson routes() {
		return new GraphLesson("web-routes", "Route JSON and missing pages",
				"Give two GET paths different responses and return a helpful 404 for other paths.", ADVANCED, WEB_SERVERS, "6 min", List.of(
				server(),
				reply("home", -1280, "/", "text/html", 200, "<a href=\"/status\">Check status</a>",
						"path", "Match the home page",
						"Stop any earlier server using this port. The first HTTP Return handles / and serves an HTML link to /status."),
				reply("status", -405, "/status", "application/json", 200, "{\"ready\":true}",
						"mimeType", "Return machine-readable data",
						"The same GET output feeds a second HTTP Return. Its path is /status and its MIME type is application/json. The body contains a boolean ready flag."),
				reply("missing", 470, "", "text/plain", 404, "Page not found",
						"path", "Handle an unknown path",
						"Leave this path empty. Neu looks for an exact match first and uses the empty path as a fallback. Only one reply goes to the browser."),
				focus("missing", "statusCode", "Distinguish errors from success",
						"Set statusCode to 404 so a client can detect the missing resource even without reading the text. Compare this with the 200 responses above.")),
				"After Finish, press Run and open http://localhost:8765/. Follow the link for JSON, then visit /missing. Check for 404 in the browser’s Network panel. Stop the graph when done.", false);
	}

	private static final String VERTEX = """
			#version 400 core
			layout(location=0) in vec2 position;
			layout(location=1) in vec2 uv;
			out vec2 coord;
			void main() {
			    coord = uv;
			    gl_Position = vec4(position, 0.0, 1.0);
			}
			""";
	private static final String GRADIENT = """
			#version 400 core
			in vec2 coord;
			out vec4 color;
			void main() {
			    color = vec4(coord.x, coord.y, 0.35, 1.0);
			}
			""";
	private static final String DISK = """
			#version 400 core
			in vec2 coord;
			out vec4 color;
			uniform float radius;
			void main() {
			    float d = distance(coord, vec2(0.5));
			    float mask = 1.0 - smoothstep(radius - 0.01, radius, d);
			    vec3 ink = vec3(0.0, 0.8, 0.7);
			    color = vec4(ink * mask, 1.0);
			}
			""";

	private static Stage vertex() {
		return new Stage("vertex", TextNode::new, -1070, -785, Map.of("input", VERTEX), "input",
				"Pass coordinates to the pixels",
				"The vertex shader positions a rectangle. It passes uv along as coord, a pair of numbers from 0 to 1 interpolated across that rectangle.");
	}

	private static Stage compile() {
		return new Stage("compile", ShaderCompileNode::new, -420, -490,
				Map.of("vertexShaderSource", from("vertex", "output"), "fragmentShaderSource", from("fragment", "output")),
				"program", "Link the two shaders",
				"Wire each Text node’s plain output into Shader Compile. The stages share the same vec2 coord. A successful compile gives a program ID. Check error here if the image is missing.");
	}

	private static Stage image() {
		return new Stage("image", EmptyImageNode::new, -420, 40, Map.of("size", 512), "size",
				"Choose a resolution",
				"Empty Image gives Shader Apply a 512 × 512 surface. The shader will color every pixel. Doubling the side length would quadruple the pixel count.");
	}

	private static GraphLesson gradient() {
		return new GraphLesson("shader-gradient", "Draw a gradient with shaders",
				"Use vertex and fragment shaders to turn pixel coordinates into color.", INTERMEDIATE, SHADERS, "6 min", List.of(
				vertex(),
				new Stage("fragment", TextNode::new, -1070, 35, Map.of("input", GRADIENT), "input",
						"Pick a color for every pixel",
						"The fragment shader writes red, green, blue and alpha in that order. Red follows coord.x and green follows coord.y. Blue stays at 0.35 and alpha at 1 makes the image opaque."),
				compile(), image(),
				new Stage("apply", ShaderApplyNode::new, 65, -210, Map.of("inputImage", from("image", "outputImage"),
						"shaderProgram", from("compile", "program")), "shaderProgram",
						"Render once",
						"Connect program to shaderProgram and the square to inputImage. Shader Apply runs the program across the image and returns outputImage."),
				alert("apply", "outputImage", 565, "Alert opens the resulting image. Look for red changing along one axis and green along the other.")),
				"Run on a machine with OpenGL 4 support. Try replacing 0.35 with 1.0 in the fragment text and run again. The whole gradient should gain blue.", true);
	}

	private static GraphLesson uniform() {
		return new GraphLesson("shader-uniform", "Control a shader with a uniform",
				"Draw a soft-edged circle and change its radius from a node input.", ADVANCED, SHADERS, "7 min", List.of(
				vertex(),
				new Stage("fragment", TextNode::new, -1070, 35, Map.of("input", DISK), "input",
						"Measure distance from the center",
						"distance measures how far each pixel is from (0.5, 0.5). The uniform radius has the same value for every pixel. smoothstep blends the last 0.01 units of the edge into black."),
				compile(), image(),
				new Stage("uniform", ShaderInputsNode::new, 35, -210, Map.of("paramName", "radius",
						"paramType", "float", "floatValue", .3f), "paramName",
						"Match the declaration",
						"Shader Inputs names the parameter radius. Match the spelling and case of uniform float radius in the fragment shader. The parameter type is float."),
				focus("uniform", "floatValue", "Predict the diameter",
						"A radius of 0.3 means a diameter of 0.6 times the image width. Expect a teal disk covering about 307 pixels across the center of this square."),
				new Stage("apply", ShaderApplyNode::new, 35, -850, Map.of("inputImage", from("image", "outputImage"),
						"shaderProgram", from("compile", "program"), "parameters", from("uniform", "parameters")),
						"parameters", "Send the value to the GPU",
						"Wire parameters into Shader Apply alongside the image and program. To add another uniform later, pass this list into another Shader Inputs node’s existingParameters."),
				alert("apply", "outputImage", 555, "If the disk is missing, check the compiler’s error and verify the uniform name, type and value.")),
				"Run with OpenGL 4 support, then change floatValue from 0.3 to 0.15 and rerun. The diameter should halve while the image size stays fixed.", true);
	}

	private static GraphLesson models() {
		return new GraphLesson("comfyui-models", "Check a ComfyUI connection",
				"Ask the configured ComfyUI server for its checkpoints before running a workflow.", INTERMEDIATE, COMFYUI, "4 min", List.of(
				new Stage("models", ComfyuiGetModelsNode::new, -395, -275, Map.of("folder", "checkpoints"), "folder",
						"Choose a model folder",
						"Start ComfyUI. In Edit → Settings → ComfyUI, check Server URL and Save. Comfyui Get Models uses that address. Setting folder to checkpoints requests the files there."),
				focus("models", "success", "Separate connection and content",
						"success tells you if ComfyUI answered. A successful request can return an empty list when no checkpoints are installed."),
				focus("models", "error", "Diagnose a failed request",
						"If success is false, inspect error and try opening the configured URL in your browser. Check that ComfyUI is running and that its host and port match."),
				new Stage("result", AlertNode::new, 190, -140,
						Map.of("message", from("models", "list"), "sync", from("models", "_sync")), "sync",
						"Wait for the full list",
						"Wire list to Alert’s message and _sync to sync. The second wire makes Alert wait for the request to finish before it shows the filenames. Clear folder to list model folders.")),
				"Finish leaves the graph stopped. Check the server URL, then press Run to request the list. For a second test, try the folder loras and compare the results.", false);
	}

	// A stock ComfyUI API prompt that needs no checkpoint, custom nodes or input files.
	private static final String SWATCH = """
			{
			  "1": {"class_type": "EmptyImage",
			        "inputs": {"width": 256, "height": 256,
			                   "batch_size": 1, "color": 16753920}},
			  "2": {"class_type": "PreviewImage",
			        "inputs": {"images": ["1", 0]}}
			}
			""";

	private static GraphLesson workflow() {
		return new GraphLesson("comfyui-workflow", "Run a ComfyUI workflow",
				"Send a two-node workflow to ComfyUI, override one input and display the preview.", ADVANCED, COMFYUI, "6 min", List.of(
				new Stage("prompt", TextNode::new, -780, -280, Map.of("input", SWATCH), "input",
						"Read the workflow JSON",
						"This API prompt uses two built-in ComfyUI nodes. Node 1 creates an orange 256 × 256 image. Node 2 previews its first output. No model download is needed."),
				new Stage("workflow", g -> {
					ComfyuiWorkflowNode node = new ComfyuiWorkflowNode(g);
					String url = LoomComfyUI.COMFY_URL;
					node.properties.put("quick_comfyUrl", url == null || url.isBlank() ? "http://localhost:8188" : url);
					return node;
				}, -65, -700, Map.of("workflow", from("prompt", "output"), "inputOverrides", "1.width=512",
						"timeoutSeconds", 60L), "comfyUrl", "Check the destination",
						"This Comfyui Workflow node has its own comfyUrl, copied from Settings for the example. Check it before running. Text’s plain output supplies workflow so the JSON stays intact."),
				focus("workflow", "inputOverrides", "Override just the width",
						"1.width=512 changes node 1’s width for this run. Height stays 256. Predict the shape of the preview before sending it."),
				focus("workflow", "preparedPrompt", "Inspect what will run",
						"After a run, check preparedPrompt for the final width. If the request fails, inspect error and confirm that the server supports both node types."),
				alert("workflow", "image0", 410, "The first returned image is image0. Alert should show an orange rectangle twice as wide as it is tall."),
				focus("workflow", "workflow", "Bring your own workflow",
						"For a workflow with its own controls, use Edit → Import ComfyUI Workflow and choose an exported JSON file. On the imported node, use Refresh workflow inputs after connecting and wire image-0 to Alert.")),
				"Finish leaves the request unsent. Start ComfyUI and press Run to send the example. Clear inputOverrides and run again to confirm the original square returns.", false);
	}

	static List<GraphLesson> all() {
		GraphLesson child = doubleValue();
		return List.of(environment(), percent(), branch(), average(), both(), child, reuse(child), serve(), gradient(), models(),
				routes(), uniform(), workflow());
	}
}
