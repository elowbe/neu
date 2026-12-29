package com.neoloom.mcp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

import org.json.JSONException;
import org.json.JSONObject;

import com.jinteractive.main.Env;

/**
 * Talks to Blender's MCP add-on (Blender Lab's "MCP" extension, Blender 5.1+)
 * over its local socket, so Neu's agent can model 3D assets in the Blender the
 * user has open. The add-on listens on localhost:9876 by default and runs one
 * Python snippet per connection: the request is
 * {@code {"type":"execute","code":...,"strict_json":false}} followed by a NUL
 * byte, and the reply is a NUL-terminated JSON object with {@code status},
 * {@code result} (the snippet's {@code result} dict) and captured
 * {@code stdout}/{@code stderr}.
 * <p>
 * Host and port come from Neu's environment settings BLENDER_MCP_HOST and
 * BLENDER_MCP_PORT, read on every call so a change applies without a restart.
 */
public final class BlenderBridge {
	public static final String DEFAULT_HOST = "127.0.0.1";
	public static final int DEFAULT_PORT = 9876;
	private static final int CONNECT_TIMEOUT_MS = 400;
	private static final int MAX_RESPONSE_BYTES = 64 * 1024 * 1024;
	/** How long an availability check is reused, so tools/list does not probe on every call. */
	private static final long AVAILABLE_TTL_MS = 3_000;

	/** What a status check found. {@code version} is null when Blender did not answer. */
	public record Status(boolean listening, String version, String file, String detail) {
		public boolean ready() {
			return listening && version != null;
		}
	}

	private final String fixedHost;
	private final int fixedPort;
	private volatile long checkedAt;
	private volatile boolean lastListening;

	/** Uses BLENDER_MCP_HOST / BLENDER_MCP_PORT, defaulting to localhost:9876. */
	public BlenderBridge() {
		this(null, -1);
	}

	/** An address captured for a single run or connection test. */
	BlenderBridge(String host, int port) {
		this.fixedHost = host;
		this.fixedPort = port;
	}

	public String host() {
		if (fixedHost != null)
			return fixedHost;
		String configured = Env.get("BLENDER_MCP_HOST");
		return configured == null || configured.isBlank() ? DEFAULT_HOST : configured.trim();
	}

	public int port() {
		if (fixedPort > 0)
			return fixedPort;
		String configured = Env.get("BLENDER_MCP_PORT");
		if (configured != null && !configured.isBlank()) {
			try {
				int port = Integer.parseInt(configured.trim());
				if (port > 0 && port <= 65535) return port;
			} catch (NumberFormatException ignored) {
				// Fall back to the add-on's default.
			}
		}
		return DEFAULT_PORT;
	}

	public String address() {
		return host() + ":" + port();
	}

	/**
	 * Whether something accepts connections on the add-on's port. Cheap and
	 * cached briefly; it does not wait for Blender, so a Blender that is busy
	 * rendering still counts as available.
	 */
	public boolean isListening() {
		long now = System.currentTimeMillis();
		if (now - checkedAt < AVAILABLE_TTL_MS)
			return lastListening;
		boolean listening;
		try (Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress(host(), port()), CONNECT_TIMEOUT_MS);
			listening = true;
		} catch (IOException e) {
			listening = false;
		}
		lastListening = listening;
		checkedAt = System.currentTimeMillis();
		return listening;
	}

	/** Checks the connection end to end, asking Blender for its version. */
	public Status status(int timeoutSeconds) {
		checkedAt = 0;
		if (!isListening())
			return new Status(false, null, null, "Nothing is listening on " + address()
					+ ". Blender is closed or its MCP server is not started.");
		try {
			JSONObject reply = execute("import bpy\nresult = {'version': bpy.app.version_string, "
					+ "'file': bpy.data.filepath}", timeoutSeconds);
			JSONObject result = reply.optJSONObject("result");
			if (!"ok".equals(reply.optString("status")) || result == null)
				return new Status(true, null, null, "Blender answered with an error: " + reply.optString("message"));
			return new Status(true, result.optString("version"), result.optString("file"), "Connected");
		} catch (IOException e) {
			return new Status(true, null, null, e.getMessage());
		}
	}

	/**
	 * Runs Python in Blender and returns the add-on's reply: {@code status} "ok"
	 * with {@code result}, or "error" with {@code message} (a traceback), plus
	 * {@code stdout}/{@code stderr} when the code printed anything. The code
	 * reports back by assigning a dict to {@code result}.
	 */
	public JSONObject execute(String code, int timeoutSeconds) throws IOException {
		JSONObject request = new JSONObject().put("type", "execute").put("code", code).put("strict_json", false);
		byte[] payload = (request.toString() + "\0").getBytes(StandardCharsets.UTF_8);
		try (Socket socket = new Socket()) {
			try {
				socket.connect(new InetSocketAddress(host(), port()), CONNECT_TIMEOUT_MS * 5);
			} catch (IOException e) {
				lastListening = false;
				checkedAt = System.currentTimeMillis();
				throw new IOException("Blender's MCP server is not reachable on " + address()
						+ ". Open Blender and start the MCP server (it starts with Blender when the MCP add-on's "
						+ "auto-start is on).", e);
			}
			socket.setSoTimeout(Math.max(1, timeoutSeconds) * 1000);
			OutputStream out = socket.getOutputStream();
			out.write(payload);
			out.flush();
			InputStream in = socket.getInputStream();
			ByteArrayOutputStream response = new ByteArrayOutputStream();
			byte[] buffer = new byte[64 * 1024];
			try {
				while (true) {
					int read = in.read(buffer);
					if (read < 0)
						break;
					int nul = indexOfNul(buffer, read);
					response.write(buffer, 0, nul < 0 ? read : nul);
					if (nul >= 0)
						break;
					if (response.size() > MAX_RESPONSE_BYTES)
						throw new IOException("Blender's reply is larger than " + (MAX_RESPONSE_BYTES >> 20) + " MB");
				}
			} catch (SocketTimeoutException e) {
				throw new IOException("Blender did not answer within " + timeoutSeconds + " s. It may be busy (a "
						+ "long render or a modal dialog), or the program on " + address() + " is not Blender "
						+ "Lab's MCP add-on.", e);
			}
			String text = response.toString(StandardCharsets.UTF_8).trim();
			if (text.isEmpty())
				throw new IOException("Blender closed the connection without a reply.");
			try {
				return new JSONObject(text);
			} catch (JSONException e) {
				throw new IOException("Blender sent a reply that is not JSON: "
						+ (text.length() > 300 ? text.substring(0, 300) + "…" : text), e);
			}
		}
	}

	private static int indexOfNul(byte[] buffer, int length) {
		for (int i = 0; i < length; i++)
			if (buffer[i] == 0)
				return i;
		return -1;
	}
}
