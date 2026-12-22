package com.neoloom.main;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jinteractive.math.Vector2D;
import com.neoloom.gui.AIChatDisplay.Conversation;
import com.neoloom.mcp.AgentSession;
import com.neoloom.project.NeuProject;

/**
 * Local editor state, separate from project files and the recent-files list.
 * Only dirty graphs need a recovery document. Keep those separate so panning,
 * switching tabs and streaming a reply never re-encode large embedded modules.
 */
final class EditorSession implements AutoCloseable {
	private static final int VERSION = 1;
	private final Path folder, manifest, chats;
	private final FileChannel lock;
	private CompletableFuture<Void> pending = CompletableFuture.completedFuture(null);
	private CompletableFuture<Void> preceding = pending;
	private Map<UUID, NeuGraph.Revision> documents = Map.of();
	private final Map<Path, Conversation.Snapshot> conversations = new HashMap<>();
	private Set<Path> scratch = new HashSet<>();
	private String lastManifest;

	/** An additional running copy must not consume or replace the first one's recovery data. */
	static EditorSession open() throws IOException {
		Path root = NeuFiles.dir("sessions").toPath();
		Path chats = Files.createDirectories(root.resolve("chats"));
		for (int slot = 1; ; slot++) {
			Path folder = Files.createDirectories(root.resolve("workspace-" + slot));
			FileChannel channel = FileChannel.open(folder.resolve(".lock"), StandardOpenOption.CREATE,
					StandardOpenOption.WRITE);
			try {
				if (channel.tryLock() != null) return new EditorSession(folder, chats, channel);
			} catch (OverlappingFileLockException busy) {
				// Another editor in this JVM already has the lock.
			} catch (IOException e) {
				channel.close();
				throw e;
			}
			channel.close();
		}
	}

	private EditorSession(Path folder, Path chats, FileChannel lock) {
		this.folder = folder;
		this.manifest = folder.resolve("tabs.json");
		this.chats = chats;
		this.lock = lock;
	}

	JSONObject previous() throws IOException {
		if (Files.notExists(manifest)) return null;
		try {
			JSONObject previous = new JSONObject(Files.readString(manifest));
			if (previous.getInt("version") != VERSION) throw new IllegalArgumentException("Unknown session version");
			previous.getJSONArray("tabs");
			return previous;
		} catch (RuntimeException e) {
			throw keepUnreadable(manifest, e);
		}
	}

	private IOException keepUnreadable(Path path, RuntimeException error) throws IOException {
		Path backup = path.resolveSibling(path.getFileName() + ".unreadable-" + System.currentTimeMillis());
		Files.move(path, backup);
		return new IOException("Could not read session data. A copy was kept at " + backup, error);
	}

	private Path document(UUID id) {
		return folder.resolve(id + ".neu");
	}

	private Path draftChat(UUID id) {
		return folder.resolve(id + ".chat.json");
	}

	private Path chatFile(File file) {
		String key = file.toPath().toAbsolutePath().normalize().toString();
		return chats.resolve(NeuFiles.sha256(key) + ".json");
	}

	private Path chatFile(NeuGraph graph) {
		return graph.file == null ? draftChat(graph.tabId) : chatFile(graph.file);
	}

	synchronized void loadChat(NeuGraph graph, Conversation chat, AgentSession agent) throws IOException {
		Path path = chatFile(graph);
		try {
			if (!Files.notExists(path)) chat.restore(new JSONObject(Files.readString(path)), agent);
			conversations.put(path, chat.snapshot());
		} catch (RuntimeException e) {
			throw keepUnreadable(path, e);
		}
	}

	/** Flush before releasing the tab, and immediately when clearing its history. */
	synchronized void saveChat(NeuGraph graph, Conversation chat) throws IOException {
		flush();
		Path path = chatFile(graph);
		Conversation.Snapshot snapshot = chat.snapshot();
		if (!snapshot.equals(conversations.get(path))) writeChat(path, snapshot);
		conversations.put(path, snapshot);
	}

	private static void writeChat(Path path, Conversation.Snapshot snapshot) throws IOException {
		if (snapshot.empty()) Files.deleteIfExists(path);
		else NeuFiles.writeAtomically(path, snapshot.json().toString());
	}

	NeuGraph restoreTab(Neu editor, JSONObject tab, List<String> notices) throws IOException {
		UUID id = UUID.fromString(tab.getString("id"));
		NeuGraph graph = new NeuGraph(id);
		File file = tab.has("file") ? new File(tab.getString("file")) : null;
		graph.setTransientTabTitle(tab.optString("title", null));
		if (tab.has("x") && tab.has("y")) {
			float x = tab.optFloat("x"), y = tab.optFloat("y"), zoom = tab.optFloat("zoom");
			if (Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(zoom)) {
				graph.cameraPos = new Vector2D(x, y);
				graph.cameraZoom = zoom;
			}
		}
		Path recovery = tab.optBoolean("dirty") ? document(id) : null;
		try {
			if (recovery != null) {
				String content = Files.readString(recovery);
				// If the original moved or changed while Neu was down, force a Save As.
				if (file != null && !matchesDisk(file, tab.optString("diskHash"))) {
					copyChatToDraft(id, file, notices);
					graph.setTransientTabTitle("Recovered " + file.getName());
					notices.add(file + " changed or is unavailable. Use Save As to keep the recovered copy.");
					file = null;
				}
				graph.openDocument(editor, file, content, true);
				graph.diskHash = tab.optString("diskHash", null);
				scratch.add(recovery);
			} else if (file != null) {
				graph.openDocument(editor, file, Files.readString(file.toPath()), false);
			}
			return graph;
		} catch (Exception e) {
			graph.destroy();
			throw new IOException("Could not open " + (recovery == null ? file : recovery) + ". " + e.getMessage(), e);
		}
	}

	private void copyChatToDraft(UUID id, File original, List<String> notices) {
		Path history = chatFile(original);
		if (!Files.isRegularFile(history)) return;
		try {
			NeuFiles.writeAtomically(draftChat(id), Files.readString(history));
		} catch (IOException e) {
			notices.add("The original chat is still at " + history);
		}
	}

	private static boolean matchesDisk(File file, String digest) {
		try {
			return file.isFile() && digest.equals(NeuFiles.sha256(Files.readString(file.toPath())));
		} catch (IOException e) {
			return false;
		}
	}

	/** Esc keeps an index beside the standalone .neu copies for manual recovery. */
	Path keepForLater() throws IOException {
		Files.move(manifest, folder.resolve("tabs-kept-" + System.currentTimeMillis() + ".json"));
		return folder;
	}

	/** Only explicit discards can remove recovery files we haven't successfully read. */
	void discard(JSONArray tabs) {
		for (int i = 0; i < tabs.length(); i++) {
			try {
				UUID id = UUID.fromString(tabs.getJSONObject(i).getString("id"));
				scratch.add(document(id));
				scratch.add(draftChat(id));
			} catch (RuntimeException malformed) {
				// Leave unrecognized files alone.
			}
		}
	}

	/**
	 * Capture mutable graphs on the editor thread. Only immutable snapshots cross to the writer.
	 * Publish the tab list last, then retire copies no longer referenced by that list.
	 */
	synchronized void checkpoint(NeuProject project, List<NeuGraph> graphs, NeuGraph active,
			Map<NeuGraph, Conversation> openConversations, boolean clean) throws IOException {
		if (!lock.isOpen()) return;
		// Queue the newest state behind an in-flight write, with at most one
		// waiting snapshot. Rapid tab switches must not drop the final selection.
		if (pending.isDone() || !preceding.isDone() || clean) flush();
		JSONArray tabs = new JSONArray();
		JSONObject state = new JSONObject().put("version", VERSION).put("clean", clean).put("tabs", tabs);
		if (project != null) state.put("project", project.root().getAbsolutePath());
		Map<UUID, NeuGraph.Revision> revisions = new HashMap<>();
		Map<Path, String> changed = new HashMap<>();
		Map<Path, Conversation.Snapshot> chatChanges = new HashMap<>();
		Set<Path> live = new HashSet<>();
		Set<Path> openChats = new HashSet<>();
		for (NeuGraph graph : graphs) {
			// Keep the file, chat key and document together across Save As.
			synchronized (graph) {
				if (graph.isDestroyed() || graph.isBenchmarkWorkspace()) continue;
				UUID id = graph.tabId;
				Conversation chat = openConversations.get(graph);
				Conversation.Snapshot snapshot = chat == null ? null : chat.snapshot();
				// Don't reopen a deliberately discarded untitled document as a phantom blank tab.
				if (clean && graph.file == null && graph.isUnsaved()
						&& (snapshot == null ? !Files.isRegularFile(draftChat(id)) : snapshot.empty())) continue;
				Path path = chatFile(graph);
				openChats.add(path);
				if (graph.file == null) live.add(path);
				if (snapshot != null && !snapshot.equals(conversations.get(path))) chatChanges.put(path, snapshot);
				JSONObject tab = new JSONObject().put("id", id.toString());
				if (graph.file != null) tab.put("file", graph.file.getAbsolutePath());
				else tab.put("title", graph.getTabTitle());
				if (graph.cameraPos != null) {
					tab.put("x", graph.cameraPos.x).put("y", graph.cameraPos.y).put("zoom", graph.cameraZoom);
				}
				if (!clean) {
					if (graph != active && graph.displaysMatchGraph()) graph.setNodeQuickInputs();
					NeuGraph.Revision revision = graph.revision();
					if (graph.isUnsaved(revision)) {
						tab.put("dirty", true).put("diskHash", graph.diskHash);
						revisions.put(id, revision);
						live.add(document(id));
						if (!revision.equals(documents.get(id))) changed.put(document(id), graph.getSaveString());
					}
				}
				if (graph == active) state.put("active", id.toString());
				tabs.put(tab);
			}
		}

		String json = state.toString();
		boolean publish = !json.equals(lastManifest);
		if (!publish && changed.isEmpty() && chatChanges.isEmpty()) return;
		Set<Path> obsolete = new HashSet<>(scratch);
		obsolete.removeAll(live);
		preceding = pending;
		pending = pending.thenRunAsync(() -> {
			try {
				for (var entry : changed.entrySet()) NeuFiles.writeAtomically(entry.getKey(), entry.getValue());
				for (var entry : chatChanges.entrySet()) writeChat(entry.getKey(), entry.getValue());
				if (publish) NeuFiles.writeAtomically(manifest, json);
				for (Path file : obsolete) Files.deleteIfExists(file);
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});
		lastManifest = json;
		scratch = live;
		documents = revisions;
		conversations.keySet().retainAll(openChats);
		conversations.putAll(chatChanges);
		if (clean) flush();
	}

	private void flush() throws IOException {
		try {
			pending.join();
		} catch (CompletionException failed) {
			// Retry the full state on the next tick, even if nothing else has changed.
			pending = CompletableFuture.completedFuture(null);
			documents = Map.of();
			conversations.clear();
			lastManifest = null;
			throw new IOException("Could not save the editor session in " + folder, failed.getCause());
		}
	}

	@Override public synchronized void close() throws IOException {
		try {
			flush();
		} finally {
			lock.close();
		}
	}
}
