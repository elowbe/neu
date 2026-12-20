package com.loom.comfyui;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;

/** Lightweight regression tests. */
public final class ComfyWorkflowProcessorTest {
    @Test
    void regression() {
        convertsUiWorkflowAndBypassesNode();
        convertsLegacyPositionalWidgets();
        convertsObjectValuedWidgets();
        convertsDynamicComboWidgets();
		detectsModelFolderOptionSources();
		attributeChoicesPreserveTypesAndTerminalPrecedence();
		autoNodeImageInputsMayBeEmpty();
		autoNodeSupportsNativeLoadVideo();
        autoNodeExposesObjectValuedWidgetInputs();
        bypassesSubgraphInstance();
        flattensNestedSubgraphsAndPromotedWidget();
        resolvesV1VirtualNodesAndMuteMode();
        appliesProgrammaticGraphEdits();
        collectionSelectorsTargetNestedNodes();
        workflowSelectorTerminalsAcceptCollections();
        System.out.println("ComfyWorkflowProcessor tests passed");
    }

    private static void convertsDynamicComboWidgets() {
        JSONObject required = new JSONObject()
                .put("video", new JSONArray().put("VIDEO")
                        .put(new JSONObject().put("tooltip", "The video to save.")))
                .put("filename_prefix", new JSONArray().put("STRING")
                        .put(new JSONObject().put("default", "video/ComfyUI")))
                .put("format", new JSONArray().put("COMBO")
                        .put(new JSONObject().put("default", "auto")
                                .put("options", new JSONArray().put("auto").put("mp4"))))
                .put("codec", new JSONArray().put("COMFY_DYNAMICCOMBO_V3")
                        .put(new JSONObject().put("options", new JSONArray()
                                .put(new JSONObject().put("key", "auto")
                                        .put("inputs", new JSONObject().put("required", new JSONObject())))
                                .put(new JSONObject().put("key", "h264")
                                        .put("inputs", new JSONObject().put("required", new JSONObject()))))));
        JSONObject saveVideoInfo = nodeInfo(required, new JSONArray().put("VIDEO"));
        saveVideoInfo.getJSONObject("input_order").put("required", new JSONArray()
                .put("video").put("filename_prefix").put("format").put("codec"));
        JSONObject info = new JSONObject().put("SaveVideo", saveVideoInfo);
        JSONObject workflow = new JSONObject()
                .put("nodes", new JSONArray().put(uiNode(23, "SaveVideo", 0)
                        .put("inputs", new JSONArray().put(input("video", "VIDEO", 1)))
                        .put("widgets_values", new JSONArray()
                                .put("video/ComfyUI").put("auto").put("auto"))))
                .put("links", new JSONArray()
                        .put(new JSONArray().put(1).put(24).put(0).put(23).put(0).put("VIDEO")))
                .put("version", 0.4);

        JSONObject inputs = ComfyWorkflowProcessor.toApiPrompt(workflow, info)
                .getJSONObject("23").getJSONObject("inputs");
        check("auto".equals(inputs.optString("codec")),
                "dynamic combo widgets must retain their positional workflow values");
        check("auto".equals(inputs.optString("format"))
                        && "video/ComfyUI".equals(inputs.optString("filename_prefix")),
                "dynamic combo discovery must not shift earlier positional widgets");

        JSONObject missingCodecWorkflow = new JSONObject(workflow.toString());
        missingCodecWorkflow.getJSONArray("nodes").getJSONObject(0)
                .put("widgets_values", new JSONArray().put("video/ComfyUI").put("auto"));
        JSONObject defaultedInputs = ComfyWorkflowProcessor.toApiPrompt(missingCodecWorkflow, info)
                .getJSONObject("23").getJSONObject("inputs");
        check("auto".equals(defaultedInputs.optString("codec")),
                "required dynamic combos must default to the first declared option");

		java.util.List<NodeInfo> parsed = NodeInputParser.parseNodes(
				new JSONObject().put("23", apiNode("SaveVideo", inputs)).toString(), info);
        check(parsed.get(0).inputs.containsKey("codec"),
                "Auto ComfyUI nodes must discover converted dynamic combo inputs");
		check(parsed.get(0).inputs.get("codec").options.equals(java.util.List.of("auto", "h264"))
				&& parsed.get(0).inputs.get("format").options.equals(java.util.List.of("auto", "mp4")),
				"ComfyUI combo definitions must become Auto node dropdown choices");

		try {
			Field cache = LoomComfyUI.class.getDeclaredField("cachedObjectInfo");
			cache.setAccessible(true);
			cache.set(null, info);
			AutoComfyUIWorkflowNode autoNode = new AutoComfyUIWorkflowNode(new Graph(), workflow);
			Attribute codec = autoNode.getAttribute("23.(SaveVideo): codec");
			check(codec != null && codec.getOptions().equals(java.util.List.of("auto", "h264")),
					"Auto ComfyUI attributes must retain dynamic combo choices for Neu");
		} catch (Exception e) {
			throw new AssertionError("Auto ComfyUI combo metadata regression test failed", e);
		} finally {
			LoomComfyUI.clearObjectInfoCache();
		}
    }

	private static void detectsModelFolderOptionSources() {
		JSONArray loras = new JSONArray().put("people/portrait.safetensors").put("styles/film.safetensors");
		JSONObject info = new JSONObject().put("LoraLoader", nodeInfo(new JSONObject()
				.put("lora_name", new JSONArray().put(loras)), new JSONArray().put("MODEL")));
		JSONObject prompt = new JSONObject().put("7", apiNode("LoraLoader", new JSONObject()
				.put("lora_name", "people/portrait.safetensors")));

		java.util.List<NodeInfo> parsed = NodeInputParser.parseNodes(prompt.toString(), info);
		InputInfo lora = parsed.get(0).inputs.get("lora_name");
		check("#{loras}".equals(lora.optionSource) && lora.options.size() == 2,
				"LoRA filename lists must retain their dynamic ComfyUI model-folder source");
		check("#{checkpoints}".equals(ComfyWorkflowProcessor.getInputOptionSource(
				"CheckpointLoaderSimple", "ckpt_name")),
				"checkpoint selectors must map to ComfyUI's checkpoints folder");
		check(ComfyWorkflowProcessor.getInputOptionSource("KSampler", "sampler_name") == null,
				"ordinary finite combos must not be mistaken for model folders");

		try {
			Field cache = LoomComfyUI.class.getDeclaredField("cachedObjectInfo");
			cache.setAccessible(true);
			cache.set(null, info);
			AutoComfyUIWorkflowNode autoNode = new AutoComfyUIWorkflowNode(new Graph(), prompt);
			Attribute attr = autoNode.getAttribute("7.(LoraLoader): lora_name");
			check(attr != null && "#{loras}".equals(attr.getOptionSource()) && attr.getOptions().size() == 2,
					"Auto ComfyUI terminals must expose both cached model choices and their dynamic source");
		} catch (Exception e) {
			throw new AssertionError("Auto ComfyUI model-folder metadata regression test failed", e);
		} finally {
			LoomComfyUI.clearObjectInfoCache();
		}
	}

	private static void attributeChoicesPreserveTypesAndTerminalPrecedence() {
		Graph graph = new Graph();
		TestNode source = new TestNode(graph);
		TestNode target = new TestNode(graph);
		Attribute output = new Attribute(source, Integer.class, "choice-output", com.loom.graph.IOState.OUTPUT, true, 9);
		Attribute choice = new Attribute(target, Integer.class, "choice", com.loom.graph.IOState.INPUT, true, 1)
				.setOptions(1, 2, 3)
				.setOptionSource("#{numbers}");
		source.addAttribute(output);
		target.addAttribute(choice);

		choice.setValue("2");
		check(choice.getValue() instanceof Integer && ((Integer) choice.getValue()) == 2,
				"dropdown selections must be coerced back to the attribute's declared type");
		choice.connect(output);
		check(((Integer) choice.getValue()) == 9,
				"a connected terminal must take precedence over an input's dropdown selection");
		choice.disconnect();
		check(((Integer) choice.getValue()) == 2,
				"disconnecting a terminal must restore the last local dropdown selection");
		Attribute restored = Attribute.fromJSON(target, choice.toJSON());
		check("#{numbers}".equals(restored.getOptionSource()),
				"dynamic option sources must survive graph serialization");
	}

	private static final class TestNode extends com.loom.graph.Node {
		TestNode(Graph graph) {
			super(graph);
		}

		@Override
		public void execute() {
		}
	}

	private static void autoNodeImageInputsMayBeEmpty() {
		try {
			Field cache = LoomComfyUI.class.getDeclaredField("cachedObjectInfo");
			cache.setAccessible(true);
			cache.set(null, new JSONObject());
			JSONObject prompt = new JSONObject().put("5", apiNode("LoadImage",
					new JSONObject().put("image", "input.png")));

			AutoComfyUIWorkflowNode node = new AutoComfyUIWorkflowNode(new Graph(), prompt);
			Attribute image = node.getAttribute("5.(LoadImage): image");
			check(image != null && image.getType() == java.awt.image.BufferedImage.class,
					"LoadImage widgets must become image terminals");
			image.setValue(null);
			check(!image.required && node.isReady(),
					"an empty Auto ComfyUI image terminal must not block execution");
		} catch (Exception e) {
			throw new AssertionError("Auto ComfyUI empty image input regression test failed", e);
		} finally {
			LoomComfyUI.clearObjectInfoCache();
		}
	}

	private static void autoNodeSupportsNativeLoadVideo() {
		JSONObject required = new JSONObject().put("file", new JSONArray()
				.put(new JSONArray().put("clip.mp4"))
				.put(new JSONObject().put("video_upload", true)));
		JSONObject info = new JSONObject().put("LoadVideo",
				nodeInfo(required, new JSONArray().put("VIDEO")));
		JSONObject prompt = new JSONObject().put("6", apiNode("LoadVideo", new JSONObject()
				.put("file", "clip.mp4")
				.put("video-preview", "")));

		try {
			Field cache = LoomComfyUI.class.getDeclaredField("cachedObjectInfo");
			cache.setAccessible(true);
			cache.set(null, info);
			AutoComfyUIWorkflowNode node = new AutoComfyUIWorkflowNode(new Graph(), prompt);
			Attribute file = node.getAttribute("6.(LoadVideo): file");

			check(file != null && file.getType() == Video.class,
					"native LoadVideo.file widgets must become Video terminals");
			check("clip.mp4".equals(file.getValue()),
					"native LoadVideo terminals must preserve the workflow's existing file selection");
			check(node.getAttribute("6.(LoadVideo): video-preview") == null,
					"native LoadVideo frontend preview state must not become an Auto node input");
		} catch (Exception e) {
			throw new AssertionError("Auto ComfyUI native LoadVideo regression test failed", e);
		} finally {
			LoomComfyUI.clearObjectInfoCache();
		}
	}

    private static void autoNodeExposesObjectValuedWidgetInputs() {
        try {
            Field cache = LoomComfyUI.class.getDeclaredField("cachedObjectInfo");
            cache.setAccessible(true);
            cache.set(null, objectWidgetInfo());

            AutoComfyUIWorkflowNode node = new AutoComfyUIWorkflowNode(new Graph(), objectWidgetWorkflow());
            Attribute video = node.getAttribute("23.(VHS_LoadVideo): video");
            Attribute frameCap = node.getAttribute("23.(VHS_LoadVideo): frame_load_cap");
            Attribute everyNth = node.getAttribute("23.(VHS_LoadVideo): select_every_nth");
            String labels = node.getAttributes().stream().map(attribute -> attribute.label)
                    .reduce((left, right) -> left + ", " + right).orElse("");
            check(video != null && video.getType() == Video.class,
                    "Auto ComfyUI nodes must render object-valued video widgets as video inputs");
            check(frameCap != null && frameCap.getType() == Integer.class && everyNth != null,
                    "Auto ComfyUI nodes must render scalar object-valued widgets and restored defaults (frame="
                            + (frameCap == null ? "missing" : frameCap.getType()) + ", default="
                            + (everyNth == null ? "missing" : everyNth.getType()) + "; labels=" + labels + ")");
            check(node.getAttribute("23.(VHS_LoadVideo): videopreview") == null,
                    "Auto ComfyUI nodes must not render frontend-only widget state");
        } catch (Exception e) {
            throw new AssertionError("Auto ComfyUI object widget regression test failed", e);
        } finally {
            LoomComfyUI.clearObjectInfoCache();
        }
    }

    private static void convertsObjectValuedWidgets() {
        check(ComfyWorkflowProcessor.isUiWorkflow(objectWidgetWorkflow()),
                "direct standard workflows must be detected so object_info is loaded");
        JSONObject converted = ComfyWorkflowProcessor.toApiPrompt(objectWidgetWorkflow(), objectWidgetInfo());
        JSONObject inputs = converted.getJSONObject("23").getJSONObject("inputs");
        check("input.mov".equals(inputs.getString("video")) && inputs.getInt("frame_load_cap") == 12,
                "object-valued widgets must become executable prompt inputs");
        check(inputs.getInt("select_every_nth") == 1,
                "missing required widgets must use their object_info defaults");
        check(!inputs.has("choose video to upload") && !inputs.has("videopreview"),
                "frontend-only object widget state must not be sent to the prompt endpoint");

        JSONObject expectedInputs = new JSONObject()
                .put("video", "input.mov")
                .put("frame_load_cap", 12)
                .put("select_every_nth", 1);
        check(inputs.similar(expectedInputs),
                "object-valued standard workflows must produce the same inputs as API exports");

        java.util.List<NodeInfo> parsed = NodeInputParser.parseNodes(converted.toString());
        check(parsed.size() == 1 && parsed.get(0).inputs.size() == 3
                        && parsed.get(0).inputs.containsKey("video"),
                "converted object widgets must remain discoverable by Auto ComfyUI nodes");
    }

    private static JSONObject objectWidgetInfo() {
        JSONObject required = new JSONObject()
                .put("video", new JSONArray().put(new JSONArray().put("clip.mp4")))
                .put("frame_load_cap", new JSONArray().put("INT")
                        .put(new JSONObject().put("default", 0)))
                .put("select_every_nth", new JSONArray().put("INT")
                        .put(new JSONObject().put("default", 1)));
        return new JSONObject().put("VHS_LoadVideo",
                nodeInfo(required, new JSONArray().put("IMAGE")));
    }

    private static JSONObject objectWidgetWorkflow() {
        return new JSONObject()
                .put("nodes", new JSONArray().put(uiNode(23, "VHS_LoadVideo", 0)
                        .put("widgets_values", new JSONObject()
                                .put("video", "input.mov")
                                .put("frame_load_cap", 12)
                                .put("choose video to upload", "image")
                                .put("videopreview", new JSONObject().put("paused", false)))))
                .put("links", new JSONArray())
                .put("version", 0.4);
    }

    private static void bypassesSubgraphInstance() {
        String subgraphId = "33333333-3333-3333-3333-333333333333";
        JSONObject definition = subgraph(subgraphId, "Pass subgraph")
                .put("inputs", new JSONArray().put(subgraphSlot("image", "IMAGE")))
                .put("outputs", new JSONArray().put(subgraphSlot("IMAGE", "IMAGE")))
                .put("nodes", new JSONArray())
                .put("links", new JSONArray());
        JSONObject workflow = new JSONObject()
                .put("nodes", new JSONArray()
                        .put(uiNode(1, "Source", 0))
                        .put(uiNode(10, subgraphId, ComfyWorkflowProcessor.MODE_BYPASS)
                                .put("inputs", new JSONArray().put(input("image", "IMAGE", 1))))
                        .put(uiNode(20, "Save", 0)
                                .put("inputs", new JSONArray().put(input("images", "IMAGE", 2)))))
                .put("links", new JSONArray()
                        .put(new JSONArray().put(1).put(1).put(0).put(10).put(0).put("IMAGE"))
                        .put(new JSONArray().put(2).put(10).put(0).put(20).put(0).put("IMAGE")))
                .put("definitions", new JSONObject().put("subgraphs", new JSONArray().put(definition)))
                .put("version", 0.4);

        JSONObject prompt = ComfyWorkflowProcessor.toApiPrompt(workflow, objectInfo());
        check(prompt.length() == 2 && prompt.has("1") && prompt.has("20"),
                "bypassed subgraph must not compile its virtual or inner nodes");
        check("1".equals(prompt.getJSONObject("20").getJSONObject("inputs")
                .getJSONArray("images").getString(0)), "subgraph bypass must follow the compatible host input");
    }

    private static void convertsLegacyPositionalWidgets() {
        JSONObject required = new JSONObject()
                .put("seed", new JSONArray().put("INT"))
                .put("steps", new JSONArray().put("INT"))
                .put("cfg", new JSONArray().put("FLOAT"))
                .put("sampler", new JSONArray().put(new JSONArray().put("euler").put("dpmpp")));
        JSONObject legacyInfo = nodeInfo(required, new JSONArray());
        legacyInfo.getJSONObject("input_order").put("required",
                new JSONArray().put("seed").put("steps").put("cfg").put("sampler"));
        JSONObject info = new JSONObject().put("LegacySampler", legacyInfo);
        JSONObject workflow = new JSONObject()
                .put("nodes", new JSONArray().put(uiNode(1, "LegacySampler", 0)
                        .put("widgets_values", new JSONArray()
                                .put(123).put("randomize").put(20).put(8.0).put("euler"))))
                .put("links", new JSONArray())
                .put("version", 0.4);

        JSONObject inputs = ComfyWorkflowProcessor.toApiPrompt(workflow, info)
                .getJSONObject("1").getJSONObject("inputs");
        check(inputs.getInt("seed") == 123 && inputs.getInt("steps") == 20,
                "legacy control widget value should not shift positional inputs");
        check(inputs.getDouble("cfg") == 8.0 && "euler".equals(inputs.getString("sampler")),
                "legacy positional widgets should use /object_info names and types");
    }

    private static void convertsUiWorkflowAndBypassesNode() {
        JSONObject workflow = new JSONObject()
                .put("nodes", new JSONArray()
                        .put(uiNode(1, "Source", 0).put("widgets_values_named",
                                new JSONObject().put("seed", 42)))
                        .put(uiNode(2, "Pass", ComfyWorkflowProcessor.MODE_BYPASS)
                                .put("inputs", new JSONArray().put(input("image", "IMAGE", 1))))
                        .put(uiNode(3, "Save", 0)
                                .put("inputs", new JSONArray().put(input("images", "IMAGE", 2)))
                                .put("widgets_values_named", new JSONObject().put("prefix", "result"))))
                .put("links", new JSONArray()
                        .put(new JSONArray().put(1).put(1).put(0).put(2).put(0).put("IMAGE"))
                        .put(new JSONArray().put(2).put(2).put(0).put(3).put(0).put("IMAGE")))
                .put("version", 0.4);

        JSONObject prompt = ComfyWorkflowProcessor.toApiPrompt(workflow, objectInfo());
        check(!prompt.has("2"), "bypassed node must not be serialized");
        check("result".equals(prompt.getJSONObject("3").getJSONObject("inputs").getString("prefix")),
                "named widget should be retained");
        JSONArray imageLink = prompt.getJSONObject("3").getJSONObject("inputs").getJSONArray("images");
        check("1".equals(imageLink.getString(0)) && imageLink.getInt(1) == 0,
                "bypass should rewire the consumer to the upstream source");
    }

    private static JSONObject nestedWorkflow() {
        String outerId = "11111111-1111-1111-1111-111111111111";
        String innerId = "22222222-2222-2222-2222-222222222222";

        JSONObject inner = subgraph(innerId, "Inner")
                .put("inputs", new JSONArray().put(subgraphSlot("text", "STRING")))
                .put("outputs", new JSONArray().put(subgraphSlot("IMAGE", "IMAGE")))
                .put("nodes", new JSONArray().put(uiNode(1, "MakeImage", 0)
                        .put("inputs", new JSONArray().put(input("text", "STRING", 1)))))
                .put("links", new JSONArray()
                        .put(linkObject(1, -10, 0, 1, 0, "STRING"))
                        .put(linkObject(2, 1, 0, -20, 0, "IMAGE")));

        JSONObject outer = subgraph(outerId, "Outer")
                .put("inputs", new JSONArray().put(subgraphSlot("text", "STRING")))
                .put("outputs", new JSONArray().put(subgraphSlot("IMAGE", "IMAGE")))
                .put("nodes", new JSONArray().put(uiNode(7, innerId, 0)
                        .put("inputs", new JSONArray().put(input("text", "STRING", 1)))))
                .put("links", new JSONArray()
                        .put(linkObject(1, -10, 0, 7, 0, "STRING"))
                        .put(linkObject(2, 7, 0, -20, 0, "IMAGE")))
                .put("definitions", new JSONObject().put("subgraphs", new JSONArray().put(inner)));

        JSONObject workflow = new JSONObject()
                .put("nodes", new JSONArray()
                        .put(uiNode(10, outerId, 0)
                                .put("widgets_values_named", new JSONObject().put("text", "hello subgraph")))
                        .put(uiNode(20, "Save", 0)
                                .put("inputs", new JSONArray().put(input("images", "IMAGE", 1)))))
                .put("links", new JSONArray()
                        .put(new JSONArray().put(1).put(10).put(0).put(20).put(0).put("IMAGE")))
                .put("definitions", new JSONObject().put("subgraphs", new JSONArray().put(outer)))
                .put("version", 0.4);

        return workflow;
    }

    private static void flattensNestedSubgraphsAndPromotedWidget() {
        JSONObject workflow = nestedWorkflow();

        JSONObject prompt = ComfyWorkflowProcessor.toApiPrompt(workflow, objectInfo());
        check(prompt.has("10:7:1"), "nested node must use its full execution path");
        check("hello subgraph".equals(
                prompt.getJSONObject("10:7:1").getJSONObject("inputs").getString("text")),
                "promoted widget must flow through both subgraph boundaries");
        JSONArray imageLink = prompt.getJSONObject("20").getJSONObject("inputs").getJSONArray("images");
        check("10:7:1".equals(imageLink.getString(0)), "nested output must resolve to the inner executable node");
    }

    private static void collectionSelectorsTargetNestedNodes() {
        JSONObject workflow = nestedWorkflow();
        JSONObject outer = workflow.getJSONObject("definitions").getJSONArray("subgraphs").getJSONObject(0);
        JSONObject inner = outer.getJSONObject("definitions").getJSONArray("subgraphs").getJSONObject(0);
        inner.getJSONArray("nodes").put(uiNode(2, "Pass", 0)
                .put("inputs", new JSONArray().put(input("image", "IMAGE", 3))));
        inner.getJSONArray("links").getJSONObject(1).put("origin_id", 2);
        inner.getJSONArray("links").put(linkObject(3, 1, 0, 2, 0, "IMAGE"));
        workflow.getJSONArray("nodes").put(uiNode(11, outer.getString("id"), 0)
                .put("widgets_values_named", new JSONObject().put("text", "another instance")));

        Object[] bypassValues = {new JSONArray().put("10:7:2"),
                new java.util.ArrayList<>(java.util.List.of("10:7:2")), new String[] {"#10:7:2"},
                new Object[] {null, JSONObject.NULL, "10:7:2"}, "10:7:2", "[\"10:7:2\"]"};
        for (Object selectors : bypassValues) {
            JSONObject result = ComfyWorkflowProcessor.prepare(workflow, objectInfo(),
                    ComfyWorkflowProcessor.mergeNodeModeEdits(null, selectors, null));
            check(!result.has("10:7:2") && result.has("11:7:2"),
                    "Bypass must target the exact nested instance for " + selectors.getClass());
            check("10:7:1".equals(result.getJSONObject("20").getJSONObject("inputs")
                    .getJSONArray("images").getString(0)), "Bypass must rewire across both subgraph boundaries");
        }
        Object[] disableValues = {new JSONArray().put("10:7:1"),
                new java.util.ArrayList<>(java.util.List.of("10:7:1")), new String[] {"10:7:1"}};
        for (Object selectors : disableValues) {
            JSONObject result = ComfyWorkflowProcessor.prepare(workflow, objectInfo(),
                    ComfyWorkflowProcessor.mergeNodeModeEdits(null, new String[] {"10:7:2"}, selectors));
            check(!result.has("10:7:1") && !result.has("10:7:2") && result.has("11:7:1"),
                    "Disable must remove the selected nested node without changing other instances");
            check(!result.getJSONObject("20").getJSONObject("inputs").has("images"),
                    "Disabling a bypassed node's source must leave no dangling link");
        }
        JSONObject removed = ComfyWorkflowProcessor.prepare(workflow, objectInfo(),
                ComfyWorkflowProcessor.mergeNodeModeEdits(null, null, new int[] {20}));
        check(!removed.has("20"), "Primitive arrays must support numeric IDs");
        JSONObject allPasses = ComfyWorkflowProcessor.prepare(workflow, objectInfo(),
                ComfyWorkflowProcessor.mergeNodeModeEdits(null, new String[] {"class:Pass"}, null));
        check(!allPasses.has("10:7:2") && !allPasses.has("11:7:2"),
                "Class selectors must apply inside every subgraph instance");
        JSONObject unchanged = ComfyWorkflowProcessor.prepare(workflow, objectInfo(),
                ComfyWorkflowProcessor.mergeNodeModeEdits(null, new Object[0], new JSONArray()));
        check(unchanged.similar(ComfyWorkflowProcessor.toApiPrompt(workflow, objectInfo())),
                "Empty collections must be optional no-ops");
    }

    private static void workflowSelectorTerminalsAcceptCollections() {
        try {
            Field cache = LoomComfyUI.class.getDeclaredField("cachedObjectInfo");
            cache.setAccessible(true);
            cache.set(null, objectInfo());
            Graph graph = new Graph();
            com.loom.graph.Node[] nodes = {new AutoComfyUIWorkflowNode(graph, nestedWorkflow()),
                    new com.loom.graph.nodes.ComfyuiWorkflowNode(graph)};
            for (com.loom.graph.Node node : nodes) {
                for (String name : new String[] {"bypassNodes", "disableNodes"}) {
                    Attribute input = node.getAttribute(name);
                    check(input.getType() == Object.class && !input.required,
                            "Selector terminals must accept text and collections, optionally");
                    for (Object selectors : new Object[] {new JSONArray().put("10:7:1"),
                            new java.util.ArrayList<>(java.util.List.of("10:7:1")), new String[] {"10:7:1"}}) {
                        TestNode source = new TestNode(graph);
                        Attribute output = new Attribute(source, selectors.getClass(), "selectors", com.loom.graph.IOState.OUTPUT, false);
                        source.addAttribute(output);
                        output.setValue(selectors);
                        input.connect(output);
                        check(input.getValue() == selectors, "Connected collections must not be coerced to text");
                        check(ComfyWorkflowProcessor.mergeNodeModeEdits(null,
                                node.getAttribute("bypassNodes").getValue(), node.getAttribute("disableNodes").getValue())
                                .getJSONArray(name.equals("bypassNodes") ? "bypass" : "disable").getString(0).equals("10:7:1"),
                                "Connected collection must reach the selector normalizer");
                        input.disconnect();
                        source.destroy();
                    }
                }
                JSONObject saved = node.toJSON();
                for (Object value : saved.getJSONArray("attributes")) {
                    JSONObject attribute = (JSONObject) value;
                    if (java.util.Set.of("bypassNodes", "disableNodes").contains(attribute.getString("label")))
                        attribute.put("type", String.class.getName());
                }
                com.loom.graph.Node restored = com.loom.graph.Node.fromJSON(new Graph(), saved);
                check(restored.getAttribute("bypassNodes").getType() == Object.class
                        && restored.getAttribute("disableNodes").getType() == Object.class,
                        "Legacy saved text terminals must upgrade to accept collections");
            }
        } catch (Exception e) {
            throw new AssertionError("Collection terminal regression failed", e);
        } finally {
            LoomComfyUI.clearObjectInfoCache();
        }
    }

    private static void appliesProgrammaticGraphEdits() {
        JSONObject prompt = new JSONObject()
                .put("1", apiNode("Source", new JSONObject()))
                .put("3", apiNode("Save", new JSONObject()));
        JSONObject edits = new JSONObject()
                .put("add", new JSONArray().put(new JSONObject()
                        .put("id", 2)
                        .put("class_type", "Pass")
                        .put("inputs", new JSONObject())))
                .put("connect", new JSONArray()
                        .put(new JSONObject().put("from", 1).put("output", 0).put("to", 2).put("input", "image"))
                        .put(new JSONObject().put("from", 2).put("output", 0).put("to", 3).put("input", "images")))
                .put("set", new JSONObject().put("3", new JSONObject().put("prefix", "edited")))
                .put("bypass", new JSONArray().put(2));

        JSONObject edited = ComfyWorkflowProcessor.applyEdits(prompt, objectInfo(), edits);
        check(!edited.has("2"), "edit bypass must remove the bypassed node");
        check("edited".equals(edited.getJSONObject("3").getJSONObject("inputs").getString("prefix")),
                "set edit must update inputs");
        check("1".equals(edited.getJSONObject("3").getJSONObject("inputs")
                .getJSONArray("images").getString(0)), "edit bypass must rewire connections");
    }

    private static void resolvesV1VirtualNodesAndMuteMode() {
        JSONObject workflow = new JSONObject()
                .put("nodes", new JSONArray()
                        .put(uiNode(1, "Source", 0))
                        .put(uiNode(2, "Reroute", 0)
                                .put("inputs", new JSONArray().put(input("", "*", 1))))
                        .put(uiNode(3, "Save", 0)
                                .put("inputs", new JSONArray().put(input("images", "IMAGE", 2))))
                        .put(uiNode(4, "PrimitiveNode", 0)
                                .put("widgets_values", new JSONArray().put("from primitive")))
                        .put(uiNode(5, "Save", 0)
                                .put("inputs", new JSONArray().put(input("prefix", "STRING", 3))))
                        .put(uiNode(6, "Save", ComfyWorkflowProcessor.MODE_NEVER)))
                .put("links", new JSONArray()
                        .put(linkObject(1, 1, 0, 2, 0, "IMAGE"))
                        .put(linkObject(2, 2, 0, 3, 0, "IMAGE"))
                        .put(linkObject(3, 4, 0, 5, 0, "STRING")))
                .put("version", 1);

        JSONObject prompt = ComfyWorkflowProcessor.toApiPrompt(workflow, objectInfo());
        check(!prompt.has("2") && !prompt.has("4") && !prompt.has("6"),
                "frontend-only and muted nodes must not be serialized");
        check("1".equals(prompt.getJSONObject("3").getJSONObject("inputs")
                .getJSONArray("images").getString(0)), "v1 object links must resolve through reroutes");
        check("from primitive".equals(prompt.getJSONObject("5").getJSONObject("inputs").getString("prefix")),
                "primitive widget values must fan out into connected node inputs");
    }

    private static JSONObject objectInfo() {
        return new JSONObject()
                .put("Source", nodeInfo(new JSONObject()
                        .put("seed", new JSONArray().put("INT")), new JSONArray().put("IMAGE")))
                .put("Pass", nodeInfo(new JSONObject()
                        .put("image", new JSONArray().put("IMAGE").put(new JSONObject().put("forceInput", true))),
                        new JSONArray().put("IMAGE")))
                .put("Save", nodeInfo(new JSONObject()
                        .put("images", new JSONArray().put("IMAGE").put(new JSONObject().put("forceInput", true)))
                        .put("prefix", new JSONArray().put("STRING")), new JSONArray()))
                .put("MakeImage", nodeInfo(new JSONObject()
                        .put("text", new JSONArray().put("STRING")), new JSONArray().put("IMAGE")));
    }

    private static JSONObject nodeInfo(JSONObject required, JSONArray outputs) {
        JSONArray order = new JSONArray();
        for (String name : required.keySet()) order.put(name);
        return new JSONObject()
                .put("input", new JSONObject().put("required", required).put("optional", new JSONObject()))
                .put("input_order", new JSONObject().put("required", order).put("optional", new JSONArray()))
                .put("output", outputs);
    }

    private static JSONObject apiNode(String type, JSONObject inputs) {
        return new JSONObject().put("class_type", type).put("inputs", inputs);
    }

    private static JSONObject uiNode(int id, String type, int mode) {
        return new JSONObject().put("id", id).put("type", type).put("mode", mode).put("order", id)
                .put("inputs", new JSONArray()).put("outputs", new JSONArray());
    }

    private static JSONObject input(String name, String type, int link) {
        return new JSONObject().put("name", name).put("type", type).put("link", link);
    }

    private static JSONObject subgraph(String id, String name) {
        return new JSONObject().put("id", id).put("name", name).put("version", 1)
                .put("inputNode", new JSONObject().put("id", -10))
                .put("outputNode", new JSONObject().put("id", -20));
    }

    private static JSONObject subgraphSlot(String name, String type) {
        return new JSONObject().put("id", name + "-slot").put("name", name).put("type", type);
    }

    private static JSONObject linkObject(int id, int origin, int originSlot, int target, int targetSlot,
            String type) {
        return new JSONObject().put("id", id).put("origin_id", origin).put("origin_slot", originSlot)
                .put("target_id", target).put("target_slot", targetSlot).put("type", type);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
