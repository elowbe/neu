package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;

import com.loom.Constants;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class YtDlpGetFormatsNode extends Node {
    {
        nodeDescription = "Runs yt-dlp in metadata-only mode to list downloadable media formats and return full info, title, video ID, raw response, and success; supports a cookie file.";
    }

	private static final int TIMEOUT_SECONDS = 60;

	public YtDlpGetFormatsNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_WEB;

		addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
		addAttribute(new Attribute(this, String.class, "cookies", IOState.INPUT, false));

		addAttribute(new Attribute(this, JSONArray.class, "formats", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, JSONObject.class, "info", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "title", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "videoId", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "rawResponse", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		String url = getAttributeValueAs("url", String.class);
		String cookies = getAttributeValueAs("cookies", String.class);

		clearOutputs();
		if (url == null || url.trim().isEmpty()) {
			setNodeError("URL is required", null);
			return;
		}

		Process process = null;
		StreamCollector stdout = null;
		StreamCollector stderr = null;

		try {
			List<String> command = buildCommand(url.trim(), cookies);
			ProcessBuilder processBuilder = new ProcessBuilder(command);
			YtDlpUtil.setupEnvironment(processBuilder);
			process = processBuilder.start();

			stdout = new StreamCollector(process.getInputStream());
			stderr = new StreamCollector(process.getErrorStream());
			stdout.start();
			stderr.start();

			boolean completed = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			if (!completed) {
				process.destroyForcibly();
				waitForCollectors(stdout, stderr);
				setNodeError("yt-dlp formats request timed out after " + TIMEOUT_SECONDS + " seconds", null);
				return;
			}

			waitForCollectors(stdout, stderr);

			String stdoutText = stdout.getContent().trim();
			String stderrText = stderr.getContent().trim();
			setAttributeValue("rawResponse", stdoutText);

			if (process.exitValue() != 0) {
				String errorText = stderrText.isEmpty() ? stdoutText : stderrText;
				setNodeError("yt-dlp process failed: " + errorText, stdoutText);
				return;
			}

			if (stdoutText.isEmpty()) {
				setNodeError("yt-dlp did not return any format information", stdoutText);
				return;
			}

			JSONObject info = new JSONObject(stdoutText);
			JSONArray formats = info.optJSONArray("formats");
			if (formats == null) {
				formats = new JSONArray();
			}

			setAttributeValue("formats", formats);
			setAttributeValue("info", info);
			setAttributeValue("title", info.optString("title", ""));
			setAttributeValue("videoId", info.optString("id", ""));
			setAttributeValue("success", true);
			setAttributeValue("error", null);
		} catch (Exception e) {
			String rawResponse = stdout != null ? stdout.getContent().trim() : null;
			setNodeError("Failed to get yt-dlp formats: " + e.getMessage(), rawResponse);
		}
	}

	private List<String> buildCommand(String url, String cookies) {
		List<String> command = new ArrayList<>();
		command.add(YtDlpUtil.resolveExecutable());
		command.add("--dump-single-json");
		command.add("--no-playlist");
		command.add("--no-warnings");
		addCookiesArgument(command, cookies);
		command.add(url);
		return command;
	}

	private void addCookiesArgument(List<String> command, String cookies) {
		if (cookies == null || cookies.trim().isEmpty()) {
			return;
		}

		String trimmedCookies = cookies.trim();
		if (trimmedCookies.regionMatches(true, 0, "browser:", 0, "browser:".length())) {
			String browserSpec = trimmedCookies.substring("browser:".length()).trim();
			if (browserSpec.isEmpty()) {
				throw new IllegalArgumentException("cookies input with browser: must include a browser name");
			}
			command.add("--cookies-from-browser");
			command.add(browserSpec);
			return;
		}

		command.add("--cookies");
		command.add(trimmedCookies);
	}

	private void clearOutputs() {
		setAttributeValue("formats", new JSONArray());
		setAttributeValue("info", null);
		setAttributeValue("title", null);
		setAttributeValue("videoId", null);
		setAttributeValue("rawResponse", null);
		setAttributeValue("success", false);
		setAttributeValue("error", null);
	}

	private void setNodeError(String message, String rawResponse) {
		setAttributeValue("formats", new JSONArray());
		setAttributeValue("info", null);
		setAttributeValue("title", null);
		setAttributeValue("videoId", null);
		setAttributeValue("rawResponse", rawResponse);
		setAttributeValue("success", false);
		setAttributeValue("error", message);
	}

	private void waitForCollectors(StreamCollector stdout, StreamCollector stderr) throws InterruptedException {
		if (stdout != null) {
			stdout.join();
		}
		if (stderr != null) {
			stderr.join();
		}
	}

	private static class StreamCollector extends Thread {
		private final InputStream inputStream;
		private final StringBuilder content = new StringBuilder();

		StreamCollector(InputStream inputStream) {
			this.inputStream = inputStream;
			setDaemon(true);
		}

		@Override
		public void run() {
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
				String line;
				while ((line = reader.readLine()) != null) {
					content.append(line).append('\n');
				}
			} catch (IOException e) {
				content.append(e.getMessage());
			}
		}

		String getContent() {
			return content.toString();
		}
	}
}
