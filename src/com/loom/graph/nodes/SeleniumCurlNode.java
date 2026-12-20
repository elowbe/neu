package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.imageio.ImageIO;

import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.WebDriverWait;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class SeleniumCurlNode extends Node {
    {
        nodeDescription = "Loads a page in headless Chrome, discovers image/video URLs through a CSS selector, and attempts to fetch/decode matching media using optional headers; returns the resulting media or page data.";
    }

	private WebDriver driver;
	
	public SeleniumCurlNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
		addAttribute(new Attribute(this, Integer.class, "waitTimeSeconds", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "mediaSelector", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "headers", IOState.INPUT, false));
		addAttribute(new Attribute(this, Object.class, "output", IOState.OUTPUT, false));
		
		// Defaults
		getAttribute("waitTimeSeconds").setValue(5);
		getAttribute("mediaSelector").setValue(
			"video[src], video source[src], img[src], img[srcset], img[data-src], img[data-original], source[src], source[srcset], " +
			"a[href$='.mp4'], a[href$='.webm'], a[href$='.mov'], a[href$='.mkv'], a[href$='.avi'], a[href$='.m4v'], " +
			"a[href$='.png'], a[href$='.jpg'], a[href$='.jpeg'], a[href$='.gif'], a[href$='.bmp'], a[href$='.webp'], a[href$='.tiff']"
		);
	}
	
	@Override
	public void execute() {
		String url = (String) getAttribute("url").getValue();
		Integer waitTimeSeconds = (Integer) getAttribute("waitTimeSeconds").getValue();
		String mediaSelector = (String) getAttribute("mediaSelector").getValue();
		String headersStr = getAttribute("headers").getValue() != null ? getAttribute("headers").getValue().toString() : null;
		
		try {
			ChromeOptions options = new ChromeOptions();
			options.addArguments("--headless");
			options.addArguments("--disable-gpu");
			options.addArguments("--no-sandbox");
			options.addArguments("--disable-dev-shm-usage");
			
			driver = new ChromeDriver(options);
			driver.get(url);
			
			if (waitTimeSeconds != null && waitTimeSeconds > 0) {
				new WebDriverWait(driver, Duration.ofSeconds(waitTimeSeconds))
					.until(webDriver -> "complete".equals(((JavascriptExecutor) webDriver).executeScript("return document.readyState")));
			}
			
			// Attempt to find media elements and gather their URLs
			Set<String> candidateSet = new LinkedHashSet<>();
			try {
				List<WebElement> elements = driver.findElements(By.cssSelector(mediaSelector));
				for (WebElement el : elements) {
					// Prefer currentSrc if available (handles <img>/<video> with selected source)
					String currentSrc = null;
					try {
						Object cs = ((JavascriptExecutor) driver).executeScript(
							"return (arguments[0] && (arguments[0].currentSrc || arguments[0].src || arguments[0].href || arguments[0].poster)) || null;",
							el
						);
						if (cs != null) currentSrc = String.valueOf(cs);
					} catch (Exception ignore) {}
					if (currentSrc != null && !currentSrc.isEmpty()) {
						candidateSet.add(toAbsoluteUrl(driver.getCurrentUrl(), currentSrc));
					}
					
					String src = el.getAttribute("src");
					String href = el.getAttribute("href");
					String poster = el.getAttribute("poster");
					String dataSrc = el.getAttribute("data-src");
					String dataOriginal = el.getAttribute("data-original");
					String dataUrl = el.getAttribute("data-url");
					String dataHref = el.getAttribute("data-href");
					String srcset = el.getAttribute("srcset");
					
					String attrUrl = firstNonEmpty(src, href, poster, dataSrc, dataOriginal, dataUrl, dataHref);
					if (attrUrl != null && !attrUrl.isEmpty()) {
						candidateSet.add(toAbsoluteUrl(driver.getCurrentUrl(), attrUrl));
					}
					
					if (srcset != null && !srcset.trim().isEmpty()) {
						for (String u : parseSrcset(srcset)) {
							candidateSet.add(toAbsoluteUrl(driver.getCurrentUrl(), u));
						}
					}
				}
			} catch (Exception ignore) {
				// ignore selector errors, we'll fallback below
			}
			
			// Fallback: if no media found, try the current URL itself (possibly direct media)
			if (candidateSet.isEmpty()) {
				candidateSet.add(driver.getCurrentUrl());
			}
			
			// Try to download the first candidate that yields a supported content-type
			boolean success = false;
			for (String candidate : candidateSet) {
				if (downloadAndSetOutput(candidate, headersStr)) {
					success = true;
					break;
				}
			}
			
			if (!success) {
				getAttribute("output").setValue("No supported media found at URL");
			}
		} catch (Exception e) {
			getAttribute("output").setValue("Error: " + e.getMessage());
		} finally {
			if (driver != null) {
				driver.quit();
			}
		}
	}

	@Override
	public void destroy() {
		if (driver != null) {
			driver.quit();
		}
		super.destroy();
	}
	
	private boolean downloadAndSetOutput(String mediaUrl, String headersStr) {
		HttpURLConnection connection = null;
		try {
			URL url = new URL(mediaUrl);
			connection = (HttpURLConnection) url.openConnection();
			connection.setInstanceFollowRedirects(true);
			connection.setRequestMethod("GET");
			
			// Effective headers (default if none provided)
			String effectiveHeaders = headersStr;
			if (effectiveHeaders == null || effectiveHeaders.trim().isEmpty()) {
				String referer = driver != null ? driver.getCurrentUrl() : mediaUrl;
				effectiveHeaders = String.join("\n", Arrays.asList(
					"User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
					"Accept: image/avif,image/webp,image/apng,video/webm,video/mp4,*/*;q=0.8",
					"Accept-Language: en-US,en;q=0.9",
					"Referer: " + referer
				));
			}
			
			// Apply headers
			if (effectiveHeaders != null && !effectiveHeaders.isEmpty()) {
				String[] headerLines = effectiveHeaders.split("\n");
				for (String headerLine : headerLines) {
					String[] headerParts = headerLine.split(":", 2);
					if (headerParts.length == 2) {
						String key = headerParts[0].trim();
						String value = headerParts[1].trim();
						connection.setRequestProperty(key, value);
					}
				}
			}
			
			int responseCode = connection.getResponseCode();
			String contentType = connection.getContentType();
			if (contentType == null || contentType.isEmpty() || "application/octet-stream".equalsIgnoreCase(contentType)) {
				String inferred = inferContentTypeFromUrl(mediaUrl);
				if (inferred != null) contentType = inferred;
			}
			
			InputStream inputStream;
			if (responseCode >= 200 && responseCode < 300) {
				inputStream = connection.getInputStream();
			} else {
				inputStream = connection.getErrorStream();
			}
			
			if (inputStream == null) {
				getAttribute("output").setValue("HTTP code: " + responseCode + " (no response body)");
				return false;
			}
			
			try (InputStream in = inputStream) {
				if (contentType != null && isImageContentType(contentType)) {
					return handleImageResponse(in, responseCode, contentType);
				} else if (contentType != null && isVideoContentType(contentType)) {
					return handleVideoResponse(in, responseCode);
				} else {
					return handleTextResponse(in, responseCode);
				}
			}
		} catch (IOException e) {
			getAttribute("output").setValue("Error: " + e.getMessage());
			return false;
		} finally {
			if (connection != null) {
				connection.disconnect();
			}
		}
	}

	// Supported image formats
	private static final List<String> IMAGE_CONTENT_TYPES = Arrays.asList(
		"image/jpeg", "image/jpg", "image/png", "image/gif",
		"image/bmp", "image/webp", "image/tiff"
	);

	// Supported video formats
	private static final List<String> VIDEO_CONTENT_TYPES = Arrays.asList(
		"video/mp4", "video/avi", "video/mkv", "video/mov",
		"video/wmv", "video/flv", "video/webm", "video/m4v",
		"video/mpg", "video/mpeg", "video/3gp", "video/quicktime"
	);
	
	private boolean isImageContentType(String contentType) {
		String lowerContentType = contentType.toLowerCase();
		return IMAGE_CONTENT_TYPES.stream().anyMatch(lowerContentType::startsWith);
	}

	private boolean isVideoContentType(String contentType) {
		String lowerContentType = contentType.toLowerCase();
		return VIDEO_CONTENT_TYPES.stream().anyMatch(lowerContentType::startsWith);
	}
	
	private boolean handleImageResponse(InputStream inputStream, int responseCode, String contentType) throws IOException {
		// Read all bytes to allow retry with different decoders or as raw bytes
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		byte[] buffer = new byte[8192];
		int read;
		while ((read = inputStream.read(buffer)) != -1) {
			baos.write(buffer, 0, read);
		}
		byte[] bytes = baos.toByteArray();

		BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
		if (image != null) {
			getAttribute("output").setValue(image);
			return true;
		}

		// Fallback for WebP: return raw bytes when ImageIO cannot decode
		if (contentType != null && contentType.toLowerCase().startsWith("image/webp")) {
			getAttribute("output").setValue(bytes);
			return true;
		}

		getAttribute("output").setValue("Error: Failed to parse image data (HTTP code: " + responseCode + ")");
		return false;
	}
	
	private boolean handleVideoResponse(InputStream inputStream, int responseCode) {
		try {
			ByteArrayOutputStream baos = new ByteArrayOutputStream();
			byte[] buffer = new byte[8192];
			int bytesRead;
			while ((bytesRead = inputStream.read(buffer)) != -1) {
				baos.write(buffer, 0, bytesRead);
			}
			File tempFile = File.createTempFile("selenium_curl_video", ".tmp");
			tempFile.deleteOnExit();
			try (FileOutputStream fos = new FileOutputStream(tempFile)) {
				fos.write(baos.toByteArray());
			}
			Video video = Video.loadFromFile(tempFile.getAbsolutePath());
			getAttribute("output").setValue(video);
			return true;
		} catch (Exception e) {
			getAttribute("output").setValue("Error reading video: " + e.getMessage() + " (HTTP code: " + responseCode + ")");
			return false;
		}
	}
	
	private boolean handleTextResponse(InputStream inputStream, int responseCode) throws IOException {
		StringBuilder response = new StringBuilder();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				response.append(line).append("\n");
			}
		}
		response.append("HTTP code: ").append(responseCode);
		getAttribute("output").setValue(response.toString());
		return false;
	}
	
	private String firstNonEmpty(String... values) {
		if (values == null) return null;
		for (String v : values) {
			if (v != null && !v.trim().isEmpty()) {
				return v.trim();
			}
		}
		return null;
	}
	
	private String toAbsoluteUrl(String baseUrl, String maybeRelative) {
		try {
			URL base = new URL(baseUrl);
			URL absolute = new URL(base, maybeRelative);
			return absolute.toString();
		} catch (MalformedURLException e) {
			return maybeRelative;
		}
	}
	
	private List<String> parseSrcset(String srcset) {
		List<String> urls = new ArrayList<>();
		if (srcset == null) return urls;
		String[] parts = srcset.split(",");
		for (String part : parts) {
			String trimmed = part.trim();
			if (trimmed.isEmpty()) continue;
			int space = trimmed.indexOf(' ');
			String url = space > 0 ? trimmed.substring(0, space) : trimmed;
			if (!url.isEmpty()) urls.add(url);
		}
		return urls;
	}
	
	private String inferContentTypeFromUrl(String urlStr) {
		if (urlStr == null) return null;
		String u = urlStr.toLowerCase();
		if (u.endsWith(".jpg") || u.endsWith(".jpeg")) return "image/jpeg";
		if (u.endsWith(".png")) return "image/png";
		if (u.endsWith(".gif")) return "image/gif";
		if (u.endsWith(".bmp")) return "image/bmp";
		if (u.endsWith(".webp")) return "image/webp";
		if (u.endsWith(".tif") || u.endsWith(".tiff")) return "image/tiff";
		if (u.endsWith(".mp4")) return "video/mp4";
		if (u.endsWith(".webm")) return "video/webm";
		if (u.endsWith(".mov")) return "video/quicktime";
		if (u.endsWith(".mkv")) return "video/x-matroska";
		if (u.endsWith(".avi")) return "video/x-msvideo";
		if (u.endsWith(".m4v")) return "video/x-m4v";
		if (u.endsWith(".mpg") || u.endsWith(".mpeg")) return "video/mpeg";
		if (u.endsWith(".3gp")) return "video/3gpp";
		return null;
	}
}


