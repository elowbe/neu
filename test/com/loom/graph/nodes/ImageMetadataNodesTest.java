package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.graph.Graph;

/** Lightweight regression test. */
public final class ImageMetadataNodesTest {
	@Test
	void regression() throws Exception {
		Path dir = Files.createTempDirectory("image-metadata-test");
		BufferedImage image = new BufferedImage(64, 32, BufferedImage.TYPE_INT_RGB);
		image.setRGB(3, 4, 0x336699);

		// Generic JSON metadata, including a non-Latin-1 value that needs iTXt.
		ImageAddMetadataNode generic = new ImageAddMetadataNode(new Graph());
		generic.getAttribute("image").setValue(image);
		generic.getAttribute("metadata").setValue(new JSONObject()
				.put("title", "Sunset")
				.put("caption", "夕焼け")
				.put("info", new JSONObject().put("tags", new JSONArray().put("a").put("b"))));
		generic.getAttribute("outputPath").setValue(dir.resolve("generic.png").toString());
		generic.execute();
		check(generic.getAttribute("error").getValue() == null, "generic: " + generic.getAttribute("error").getValue());
		Path genericPath = Path.of((String) generic.getAttribute("filePath").getValue());
		Map<String, String> text = PngTextMetadata.readTextChunks(Files.readAllBytes(genericPath));
		check("Sunset".equals(text.get("title")), "title chunk");
		check("夕焼け".equals(text.get("caption")), "UTF-8 caption must round-trip via iTXt");
		check(new JSONObject(text.get("info")).getJSONArray("tags").length() == 2, "nested JSON value");
		BufferedImage reread = ImageIO.read(genericPath.toFile());
		check(reread.getWidth() == 64 && (reread.getRGB(3, 4) & 0xffffff) == 0x336699, "pixels must survive");

		// Re-tagging an existing PNG path replaces same-key chunks and keeps others.
		ImageAddMetadataNode retag = new ImageAddMetadataNode(new Graph());
		retag.getAttribute("image").setValue(genericPath.toString());
		retag.getAttribute("metadata").setValue("{\"title\":\"Dawn\"}");
		retag.execute();
		Path retagPath = Path.of((String) retag.getAttribute("filePath").getValue());
		check(retagPath.getFileName().toString().equals("generic_metadata.png"), "default output name");
		text = PngTextMetadata.readTextChunks(Files.readAllBytes(retagPath));
		check("Dawn".equals(text.get("title")) && text.containsKey("caption"), "replace title, keep caption");
		check(text.values().stream().filter("Sunset"::equals).count() == 0, "old title must be removed");

		// ComfyUI: editable workflow -> 'workflow', API prompt -> 'prompt'.
		ImageAddComfyuiWorkflowNode comfy = new ImageAddComfyuiWorkflowNode(new Graph());
		comfy.getAttribute("image").setValue(image);
		comfy.getAttribute("workflow").setValue("{\"last_node_id\":1,\"nodes\":[{\"id\":1,\"type\":\"KSampler\"}],\"links\":[]}");
		comfy.getAttribute("apiPrompt").setValue(new JSONObject().put("3", new JSONObject().put("class_type", "KSampler")));
		comfy.getAttribute("outputPath").setValue(dir.resolve("comfy.png").toString());
		comfy.execute();
		check(comfy.getAttribute("error").getValue() == null, "comfy: " + comfy.getAttribute("error").getValue());
		text = PngTextMetadata.readTextChunks((byte[]) comfy.getAttribute("pngBytes").getValue());
		check(new JSONObject(text.get("workflow")).has("nodes"), "workflow chunk");
		check(new JSONObject(text.get("prompt")).has("3"), "prompt chunk");

		// CivitAI A1111-style parameters.
		ImageAddCivitaiMetadataNode civitai = new ImageAddCivitaiMetadataNode(new Graph());
		civitai.getAttribute("image").setValue(image);
		civitai.getAttribute("prompt").setValue("a castle, masterpiece");
		civitai.getAttribute("negativePrompt").setValue("blurry");
		civitai.getAttribute("steps").setValue(30);
		civitai.getAttribute("sampler").setValue("DPM++ 2M");
		civitai.getAttribute("scheduleType").setValue("Karras");
		civitai.getAttribute("cfgScale").setValue(7.0);
		civitai.getAttribute("seed").setValue(12345L);
		civitai.getAttribute("model").setValue("juggernautXL");
		civitai.getAttribute("modelHash").setValue("abc123");
		civitai.getAttribute("loraHashes").setValue(new JSONObject().put("detail", "ff00aa"));
		civitai.getAttribute("civitaiResources").setValue("[{\"type\":\"checkpoint\",\"modelVersionId\":456}]");
		civitai.getAttribute("outputPath").setValue(dir.resolve("civitai.png").toString());
		civitai.execute();
		check(civitai.getAttribute("error").getValue() == null, "civitai: " + civitai.getAttribute("error").getValue());
		String expected = "a castle, masterpiece\nNegative prompt: blurry\n"
				+ "Steps: 30, Sampler: DPM++ 2M, Schedule type: Karras, CFG scale: 7, Seed: 12345, Size: 64x32, "
				+ "Model hash: abc123, Model: juggernautXL, Lora hashes: \"detail: ff00aa\", "
				+ "Civitai resources: [{\"modelVersionId\":456,\"type\":\"checkpoint\"}]";
		String parameters = (String) civitai.getAttribute("parameters").getValue();
		check(expected.equals(parameters), "unexpected parameters:\n" + parameters);
		text = PngTextMetadata.readTextChunks(Files.readAllBytes(dir.resolve("civitai.png")));
		check(expected.equals(text.get("parameters")), "parameters chunk");

		// Read node: round-trip everything written above.
		ImageReadMetadataNode read = new ImageReadMetadataNode(new Graph());
		read.getAttribute("image").setValue(dir.resolve("civitai.png").toString());
		read.execute();
		check(read.getAttribute("error").getValue() == null, "read: " + read.getAttribute("error").getValue());
		check(expected.equals(read.getAttribute("parameters").getValue()), "read parameters");
		check("a castle, masterpiece".equals(read.getAttribute("prompt").getValue()), "read prompt");
		check("blurry".equals(read.getAttribute("negativePrompt").getValue()), "read negative prompt");
		JSONObject generation = (JSONObject) read.getAttribute("generationParameters").getValue();
		check(generation.getLong("Steps") == 30 && generation.getLong("Seed") == 12345, "numeric settings");
		check("DPM++ 2M".equals(generation.getString("Sampler")) && "64x32".equals(generation.getString("Size")), "text settings");
		check("detail: ff00aa".equals(generation.getString("Lora hashes")), "quoted setting must be unquoted");
		check(generation.getJSONArray("Civitai resources").getJSONObject(0).getInt("modelVersionId") == 456, "resources JSON");
		check(read.getAttribute("outputImage").getValue() instanceof BufferedImage, "decoded image");

		read.getAttribute("image").setValue(comfy.getAttribute("pngBytes").getValue());
		read.execute();
		check(((JSONObject) read.getAttribute("workflow").getValue()).has("nodes"), "read workflow");
		check(((JSONObject) read.getAttribute("apiPrompt").getValue()).has("3"), "read api prompt");
		check(read.getAttribute("generationParameters").getValue() == null, "no parameters on a ComfyUI image");

		read.getAttribute("image").setValue(genericPath.toString());
		read.execute();
		JSONObject metadata = (JSONObject) read.getAttribute("metadata").getValue();
		check("夕焼け".equals(metadata.getString("caption")), "read iTXt");
		check(metadata.getJSONObject("info").getJSONArray("tags").length() == 2, "JSON values are parsed");

		// Compressed zTXt chunks.
		byte[] zpng = withChunk((byte[]) generic.getAttribute("pngBytes").getValue(), "zTXt", zTxt("comment", "squeezed"));
		check("squeezed".equals(PngTextMetadata.readTextChunks(zpng).get("comment")), "zTXt must be inflated");

		// JPEG with A1111-style UNICODE (big-endian) UserComment.
		String jpegParams = "a fox\nNegative prompt: lowres\nSteps: 20, Sampler: Euler a, CFG scale: 5.5, Seed: -1";
		Path jpeg = dir.resolve("a1111.jpg");
		Files.write(jpeg, jpegWithUserComment(image, jpegParams));
		read.getAttribute("image").setValue(jpeg.toString());
		read.execute();
		check(read.getAttribute("error").getValue() == null, "jpeg: " + read.getAttribute("error").getValue());
		check(jpegParams.equals(read.getAttribute("parameters").getValue()), "jpeg parameters: " + read.getAttribute("parameters").getValue());
		generation = (JSONObject) read.getAttribute("generationParameters").getValue();
		check("a fox".equals(generation.getString("prompt")) && generation.getDouble("CFG scale") == 5.5
				&& generation.getLong("Seed") == -1, "jpeg generation parameters");

		// A BufferedImage has no metadata to read.
		read.getAttribute("image").setValue(image);
		read.execute();
		check(read.getAttribute("error").getValue() != null, "BufferedImage input must report an error");

		System.out.println("ImageMetadataNodesTest passed");
	}

	private static byte[] zTxt(String keyword, String value) {
		Deflater deflater = new Deflater();
		deflater.setInput(value.getBytes(StandardCharsets.ISO_8859_1));
		deflater.finish();
		byte[] buffer = new byte[1024];
		int n = deflater.deflate(buffer);
		deflater.end();
		ByteArrayOutputStream data = new ByteArrayOutputStream();
		data.writeBytes(keyword.getBytes(StandardCharsets.ISO_8859_1));
		data.write(0);
		data.write(0); // compression method
		data.write(buffer, 0, n);
		return data.toByteArray();
	}

	/** Inserts a chunk right after IHDR. */
	private static byte[] withChunk(byte[] png, String type, byte[] data) {
		int insertAt = 8 + 12 + 13;
		ByteBuffer chunk = ByteBuffer.allocate(12 + data.length);
		CRC32 crc = new CRC32();
		crc.update(type.getBytes(StandardCharsets.ISO_8859_1));
		crc.update(data);
		chunk.putInt(data.length).put(type.getBytes(StandardCharsets.ISO_8859_1)).put(data).putInt((int) crc.getValue());
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(png, 0, insertAt);
		out.writeBytes(chunk.array());
		out.write(png, insertAt, png.length - insertAt);
		return out.toByteArray();
	}

	/** Encodes a JPEG with an APP1 EXIF segment holding only a UserComment, as piexif writes it. */
	private static byte[] jpegWithUserComment(BufferedImage image, String comment) throws Exception {
		ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
		ImageIO.write(image, "jpg", jpeg);
		byte[] encoded = jpeg.toByteArray();

		byte[] text = comment.getBytes(StandardCharsets.UTF_16BE);
		byte[] userComment = new byte[8 + text.length];
		System.arraycopy("UNICODE\0".getBytes(StandardCharsets.US_ASCII), 0, userComment, 0, 8);
		System.arraycopy(text, 0, userComment, 8, text.length);

		// TIFF header (8) + IFD0 with one entry (18) + Exif IFD with one entry (18) + comment.
		ByteBuffer tiff = ByteBuffer.allocate(8 + 18 + 18 + userComment.length);
		tiff.put(new byte[] { 'M', 'M', 0, 42 }).putInt(8);
		tiff.putShort((short) 1).putShort((short) 0x8769).putShort((short) 4).putInt(1).putInt(26).putInt(0);
		tiff.putShort((short) 1).putShort((short) 0x9286).putShort((short) 7).putInt(userComment.length).putInt(44).putInt(0);
		tiff.put(userComment);

		byte[] exifHeader = "Exif\0\0".getBytes(StandardCharsets.US_ASCII);
		int segmentLength = 2 + exifHeader.length + tiff.capacity();
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(encoded, 0, 2); // SOI
		out.write(0xFF);
		out.write(0xE1);
		out.write(segmentLength >>> 8);
		out.write(segmentLength & 0xFF);
		out.writeBytes(exifHeader);
		out.writeBytes(tiff.array());
		out.write(encoded, 2, encoded.length - 2);
		return out.toByteArray();
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
