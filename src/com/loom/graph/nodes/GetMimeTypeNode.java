package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.awt.image.RenderedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import com.jinteractive.media.Video;
import com.loom.Audio;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class GetMimeTypeNode extends Node {
    {
        nodeDescription = "Infers a MIME type from an extension, filename, File, Path, or recognized runtime object type. String inputs containing a slash pass through as MIME text; unknown types return application/octet-stream.";
    }


	private static final Map<String, String> EXTENSION_TO_MIME = new HashMap<>();
	static {
		// Images
		EXTENSION_TO_MIME.put("png", "image/png");
		EXTENSION_TO_MIME.put("jpg", "image/jpeg");
		EXTENSION_TO_MIME.put("jpeg", "image/jpeg");
		EXTENSION_TO_MIME.put("jpe", "image/jpeg");
		EXTENSION_TO_MIME.put("gif", "image/gif");
		EXTENSION_TO_MIME.put("webp", "image/webp");
		EXTENSION_TO_MIME.put("svg", "image/svg+xml");
		EXTENSION_TO_MIME.put("ico", "image/x-icon");
		EXTENSION_TO_MIME.put("bmp", "image/bmp");
		EXTENSION_TO_MIME.put("tif", "image/tiff");
		EXTENSION_TO_MIME.put("tiff", "image/tiff");
		EXTENSION_TO_MIME.put("avif", "image/avif");
		

		// Text / web
		EXTENSION_TO_MIME.put("txt", "text/plain; charset=utf-8");
		EXTENSION_TO_MIME.put("html", "text/html; charset=utf-8");
		EXTENSION_TO_MIME.put("htm", "text/html; charset=utf-8");
		EXTENSION_TO_MIME.put("css", "text/css; charset=utf-8");
		EXTENSION_TO_MIME.put("js", "application/javascript; charset=utf-8");
		EXTENSION_TO_MIME.put("json", "application/json");
		EXTENSION_TO_MIME.put("xml", "application/xml");
		EXTENSION_TO_MIME.put("csv", "text/csv; charset=utf-8");
		EXTENSION_TO_MIME.put("md", "text/markdown; charset=utf-8");
		EXTENSION_TO_MIME.put("wasm", "application/wasm");
		EXTENSION_TO_MIME.put("webmanifest", "application/manifest+json");
		
		// Fonts
		EXTENSION_TO_MIME.put("woff", "font/woff");
		EXTENSION_TO_MIME.put("woff2", "font/woff2");
		EXTENSION_TO_MIME.put("ttf", "font/ttf");
		EXTENSION_TO_MIME.put("otf", "font/otf");

		// Documents / archives
		EXTENSION_TO_MIME.put("pdf", "application/pdf");
		EXTENSION_TO_MIME.put("zip", "application/zip");
		EXTENSION_TO_MIME.put("gz", "application/gzip");
		EXTENSION_TO_MIME.put("tar", "application/x-tar");
		EXTENSION_TO_MIME.put("rar", "application/vnd.rar");
		EXTENSION_TO_MIME.put("7z", "application/x-7z-compressed");

		// Audio / video
		EXTENSION_TO_MIME.put("mp3", "audio/mpeg");
		EXTENSION_TO_MIME.put("wav", "audio/wav");
		EXTENSION_TO_MIME.put("ogg", "audio/ogg");
		EXTENSION_TO_MIME.putIfAbsent("mid", "audio/midi");
		EXTENSION_TO_MIME.putIfAbsent("midi", "audio/midi");
		EXTENSION_TO_MIME.put("mp4", "video/mp4");
		EXTENSION_TO_MIME.put("m4v", "video/mp4");
		EXTENSION_TO_MIME.put("webm", "video/webm");
		EXTENSION_TO_MIME.put("avi", "video/x-msvideo");
		EXTENSION_TO_MIME.put("mov", "video/quicktime");
		EXTENSION_TO_MIME.put("mkv", "video/x-matroska");
		
		// 3D models
		EXTENSION_TO_MIME.put("glb", "model/gltf-binary");
		EXTENSION_TO_MIME.put("gltf", "model/gltf+json");
		EXTENSION_TO_MIME.put("obj", "model/obj");
		EXTENSION_TO_MIME.put("fbx", "application/octet-stream");
		EXTENSION_TO_MIME.put("stl", "model/stl");
		EXTENSION_TO_MIME.put("dae", "model/vnd.collada+xml");
		EXTENSION_TO_MIME.put("3ds", "image/x-3ds");
		EXTENSION_TO_MIME.put("blend", "application/x-blender");
		EXTENSION_TO_MIME.put("ply", "application/octet-stream");
		EXTENSION_TO_MIME.put("usdz", "model/vnd.usdz+zip");
		EXTENSION_TO_MIME.put("usda", "model/vnd.usda");
		EXTENSION_TO_MIME.put("usd", "model/vnd.usd");
		EXTENSION_TO_MIME.put("x3d", "model/x3d+xml");
		EXTENSION_TO_MIME.put("x3db", "model/x3d+binary");
		EXTENSION_TO_MIME.put("x3dv", "model/x3d+vrml");
		EXTENSION_TO_MIME.put("vrml", "model/vrml");

		// CAD / engineering
		EXTENSION_TO_MIME.put("step", "model/step");
		EXTENSION_TO_MIME.put("stp", "model/step");
		EXTENSION_TO_MIME.put("iges", "model/iges");
		EXTENSION_TO_MIME.put("igs", "model/iges");
		EXTENSION_TO_MIME.put("dwg", "image/vnd.dwg");
		EXTENSION_TO_MIME.put("dxf", "image/vnd.dxf");
	}

	public GetMimeTypeNode(Graph graph) {
		super(graph);

		// Input
		addAttribute(new Attribute(this, Object.class, "obj", IOState.INPUT, true));

		// Output
		addAttribute(new Attribute(this, String.class, "mimeType", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		Object obj = getAttribute("obj").getValue();
		String mimeType = detectMimeType(obj);
		getAttribute("mimeType").setValue(mimeType);
	}

	private String detectMimeType(Object obj) {
		if (obj == null) {
			return "application/octet-stream";
		}

		// If a string is provided, treat it as a MIME type, extension, or filename
		if (obj instanceof String) {
			String text = ((String) obj).trim();
			if (text.isEmpty()) {
				return "application/octet-stream";
			}
			if (text.contains("/")) {
				// Already a MIME type
				return text;
			}
			String ext = extensionFromNameOrExt(text);
			return mimeFromExtension(ext);
		}

		// Files and Paths
		if (obj instanceof File) {
			String ext = extensionFromNameOrExt(((File) obj).getName());
			return mimeFromExtension(ext);
		}
		if (obj instanceof Path) {
			Path p = (Path) obj;
			Path fileName = p.getFileName();
			String name = fileName != null ? fileName.toString() : "";
			String ext = extensionFromNameOrExt(name);
			return mimeFromExtension(ext);
		}

		// JSON
		try {
			if (Class.forName("org.json.JSONObject").isInstance(obj) || Class.forName("org.json.JSONArray").isInstance(obj)) {
				return "application/json";
			}
		} catch (Throwable ignored) {}

		// Images
		if (obj instanceof BufferedImage || obj instanceof RenderedImage) {
			return "image/png";
		}
		if (obj instanceof Video) {
			return "video/mp4";
		}
		if (obj instanceof Audio audio) {
			return audio.getMimeType();
		}
		// Text
		if (obj instanceof CharSequence) {
			return "text/plain; charset=utf-8";
		}

		// Binary blob
		if (obj instanceof byte[]) {
			return "application/octet-stream";
		}

		// Collections (assume JSON-able)
		if (obj instanceof java.util.Map || obj instanceof java.util.List || obj instanceof java.util.Set) {
			return "application/json";
		}

		// Default fallback
		return "application/octet-stream";
	}

	private String extensionFromNameOrExt(String nameOrExt) {
		String s = nameOrExt.trim();
		if (s.startsWith(".")) s = s.substring(1);
		int lastDot = s.lastIndexOf('.');
		if (lastDot >= 0 && lastDot < s.length() - 1) {
			s = s.substring(lastDot + 1);
		}
		return s.toLowerCase(Locale.ROOT);
	}

	private String mimeFromExtension(String extLowerNoDot) {
		if (extLowerNoDot == null || extLowerNoDot.isEmpty()) {
			return "application/octet-stream";
		}
		String mime = EXTENSION_TO_MIME.get(extLowerNoDot);
		return mime != null ? mime : "application/octet-stream";
	}
}


