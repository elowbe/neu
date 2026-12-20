package com.loom.graph.nodes;

import java.io.File;
import java.nio.file.Files;
import java.util.Base64;

import org.json.JSONObject;

import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

@Deprecated
public class VideoDepthAnythingNode extends Node {
    {
        nodeDescription = "Runs a bundled Video Depth Anything ComfyUI workflow on a source video file and returns the first resulting depth-video file. Encodes an existing local source for upload; output-dir is currently unused.";
    }

	private static final String WORKFLOW = "{\r\n" + "  \"3\": {\r\n" + "    \"inputs\": {\r\n"
			+ "      \"video\": \"[video-path]\",\r\n" + "      \"force_rate\": 0,\r\n"
			+ "      \"custom_width\": 0,\r\n" + "      \"custom_height\": 0,\r\n" + "      \"frame_load_cap\": 0,\r\n"
			+ "      \"skip_first_frames\": 0,\r\n" + "      \"select_every_nth\": 1,\r\n"
			+ "      \"format\": \"AnimateDiff\"\r\n" + "    },\r\n" + "    \"class_type\": \"VHS_LoadVideo\",\r\n"
			+ "    \"_meta\": {\r\n" + "      \"title\": \"Load Video (Upload) 🎥🅥🅗🅢\"\r\n" + "    }\r\n"
			+ "  },\r\n" + "  \"4\": {\r\n" + "    \"inputs\": {\r\n" + "      \"frame_rate\": [\r\n"
			+ "        \"5\",\r\n" + "        0\r\n" + "      ],\r\n" + "      \"loop_count\": 0,\r\n"
			+ "      \"filename_prefix\": \"AnimateDiff\",\r\n" + "      \"format\": \"video/h264-mp4\",\r\n"
			+ "      \"pix_fmt\": \"yuv420p\",\r\n" + "      \"crf\": 19,\r\n" + "      \"save_metadata\": true,\r\n"
			+ "      \"trim_to_audio\": false,\r\n" + "      \"pingpong\": false,\r\n"
			+ "      \"save_output\": true,\r\n" + "      \"images\": [\r\n" + "        \"12\",\r\n" + "        0\r\n"
			+ "      ]\r\n" + "    },\r\n" + "    \"class_type\": \"VHS_VideoCombine\",\r\n" + "    \"_meta\": {\r\n"
			+ "      \"title\": \"Video Combine 🎥🅥🅗🅢\"\r\n" + "    }\r\n" + "  },\r\n" + "  \"5\": {\r\n"
			+ "    \"inputs\": {\r\n" + "      \"video_info\": [\r\n" + "        \"3\",\r\n" + "        3\r\n"
			+ "      ]\r\n" + "    },\r\n" + "    \"class_type\": \"VHS_VideoInfoLoaded\",\r\n" + "    \"_meta\": {\r\n"
			+ "      \"title\": \"Video Info (Loaded) 🎥🅥🅗🅢\"\r\n" + "    }\r\n" + "  },\r\n" + "  \"9\": {\r\n"
			+ "    \"inputs\": {\r\n" + "      \"model\": \"video_depth_anything_vits.pth\"\r\n" + "    },\r\n"
			+ "    \"class_type\": \"LoadVideoDepthAnythingModel\",\r\n" + "    \"_meta\": {\r\n"
			+ "      \"title\": \"Load Video Depth Anything Model\"\r\n" + "    }\r\n" + "  },\r\n" + "  \"12\": {\r\n"
			+ "    \"inputs\": {\r\n" + "      \"input_size\": 518,\r\n" + "      \"max_res\": 512,\r\n"
			+ "      \"precision\": \"fp16\",\r\n" + "      \"colormap\": \"gray\",\r\n" + "      \"vda_model\": [\r\n"
			+ "        \"9\",\r\n" + "        0\r\n" + "      ],\r\n" + "      \"images\": [\r\n" + "        \"3\",\r\n"
			+ "        0\r\n" + "      ]\r\n" + "    },\r\n" + "    \"class_type\": \"VideoDepthAnythingProcess\",\r\n"
			+ "    \"_meta\": {\r\n" + "      \"title\": \"Video Depth Anything Process\"\r\n" + "    }\r\n"
			+ "  },\r\n" + "  \"13\": {\r\n" + "    \"inputs\": {\r\n" + "      \"value\": [\r\n" + "        \"4\",\r\n"
			+ "        0\r\n" + "      ]\r\n" + "    },\r\n" + "    \"class_type\": \"UnloadAllModels\",\r\n"
			+ "    \"_meta\": {\r\n" + "      \"title\": \"UnloadAllModels\"\r\n" + "    }\r\n" + "  }\r\n" + "}";

	public VideoDepthAnythingNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "input-video-file", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "output-dir", IOState.INPUT, true));
		addAttribute(new Attribute(this, File.class, "output-depth-video", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		setAttribute("output-depth-video", null);
		String inputFile = getAttributeValueAs("input-video-file", String.class);
		try {
			JSONObject prompt = new JSONObject(WORKFLOW);
			File source = new File(inputFile);
			Object videoInput = source.isFile()
					? Base64.getEncoder().encodeToString(Files.readAllBytes(source.toPath()))
					: inputFile.replace("\\", "/").replace("\"", "");
			prompt.getJSONObject("3").getJSONObject("inputs").put("video", videoInput);
			File output = sendRequest(prompt, 7200);
			setAttribute("output-depth-video", output);
		} catch (Exception e) {
			setAttribute("error", e.getMessage());
		}
	}

	public static File sendRequest(JSONObject requestObj, long timeoutSeconds) {
		LoomComfyUI.OutputResult result = LoomComfyUI.sendRequestResult(requestObj, timeoutSeconds);
		if (result.error != null) {
			System.err.println(new JSONObject().put("comfyui-error", result.error).toString(4));
			return null;
		}
		return result.files.isEmpty() ? null : result.files.get(0);
	}
}
