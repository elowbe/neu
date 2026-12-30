package com.neoloom.main;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.dnd.DropTargetEvent;
import java.awt.dnd.DropTargetListener;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Stack;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import javax.imageio.ImageIO;
import com.neoloom.gui.ModelModuleEditor;
import com.neoloom.gui.NeuFileChooser;
import com.neoloom.gui.NeuModal;
import com.neoloom.update.NeuUpdates;
import javax.swing.SwingUtilities;

import org.json.JSONArray;
import org.json.JSONObject;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.themes.FlatMacDarkLaf;
import com.jinteractive.gui.Box;
import com.jinteractive.gui.Column;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.Row;
import com.jinteractive.gui.SelectionBoxDisplay;
import com.jinteractive.gui.Settings;
import com.jinteractive.gui.SpaceDisplay;
import com.jinteractive.gui.neo.NeoFileDialogDisplay;
import com.jinteractive.gui.neo.NeoFileExplorerDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Colors;
import com.jinteractive.main.Console;
import com.jinteractive.main.FileUtil;
import com.jinteractive.main.Fonts;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.main.Window;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.Video;
import com.loom.Audio;
import com.loom.FileLoader;
import com.loom.ImageComparison;
import com.loom.gui.ModalInput;
import com.loom.ImageDisplayFrame;
import com.loom.LoomRuntime;
import com.loom.LoomSettings;
import com.loom.NeuDistribution;
import com.loom.NodeLoader;
import com.loom.comfyui.LoomComfyUI;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.Node;
import com.loom.graph.nodes.AlertNode;
import com.loom.graph.nodes.AutoComfyUIWorkflowNode;
import com.loom.graph.nodes.ChooseFileNode;
import com.loom.graph.nodes.ChooseFileNode.FileChooserCallback;
import com.loom.graph.nodes.ChooseFolderNode;
import com.jinteractive.gui.neo.HostDialogs;
import com.loom.graph.nodes.ModuleInputNode;
import com.loom.graph.nodes.ModuleNode;
import com.loom.graph.nodes.ModuleOutputNode;
import com.loom.graph.nodes.PromptNode;
import com.loom.graph.nodes.ReadFileNode;
import com.loom.graph.nodes.StaticDataNode;
import com.loom.graph.nodes.UiCameraNode;
import com.loom.graph.nodes.VideoDisplayNode;
import com.loom.graph.nodes.YesNoNode;
import com.loom.gui.AppWindowDisplay;
import com.loom.localmodels.LocalModelManager;
import com.loom.ollama.OllamaUtility;
import com.neoloom.mcp.ClaudeConfigProfile;
import com.neoloom.mcp.McpAgent;
import com.neoloom.mcp.NeuMcpAgentService;
import com.neoloom.gui.AIChatDisplay;
import com.neoloom.gui.AgentToggleDisplay;
import com.neoloom.gui.LibrariesDisplay;
import com.neoloom.gui.AIChatDisplay.ChatMessage.MessageState;
import com.neoloom.gui.AboutDisplay;
import com.neoloom.gui.AlertDisplay;
import com.neoloom.gui.BenchmarkDisplay;
import com.neoloom.gui.BuildDisplay;
import com.neoloom.gui.DynamicDisplay;
import com.neoloom.gui.ImageComparisonDisplay;
import com.neoloom.gui.InteractionDisplay;
import com.neoloom.gui.MagicHandCodeEditorDisplay;
import com.neoloom.gui.MagicHandRecorderDisplay;
import com.neoloom.gui.MenuBarDisplay;
import com.neoloom.gui.MenuButtonDisplay;
import com.neoloom.gui.MenuButtonOptionsDisplay;
import com.neoloom.gui.NeoDialogDisplay;
import com.neoloom.gui.NeoLabelDisplay;
import com.neoloom.gui.NeoOptionsDisplay;
import com.neoloom.gui.NeoStatusDisplay;
import com.neoloom.gui.NeoTextInputDisplay;
import com.neoloom.gui.SettingsDisplay;
import com.neoloom.gui.SpotlightDisplay;
import com.neoloom.gui.SystemStatusDisplay;
import com.neoloom.gui.TabBarDisplay;
import com.neoloom.gui.UnsavedChangesDisplay;
import com.neoloom.gui.McpAgentChatListener;
import com.neoloom.gui.callbacks.AIChatCallback;
import com.neoloom.gui.callbacks.ConfirmCallback;
import com.neoloom.gui.callbacks.DialogCallback;
import com.neoloom.gui.callbacks.FileCallback;
import com.neoloom.gui.callbacks.OptionCallback;
import com.neoloom.gui.callbacks.OptionalCallback;
import com.neoloom.gui.callbacks.TextInputCallback;
import com.neoloom.gui.CommandOption;
import com.neoloom.gui.ProjectPanelDisplay;
import com.neoloom.project.ContainerSettings;
import com.neoloom.project.GitService;
import com.neoloom.project.NeuProject;
import com.neoloom.project.ProjectSession;
import com.neoloom.project.StandardLibrary;
import com.neoloom.gui.gif.GifRecorder;

import clovis.TutorialManager;

public class Neu extends GraphicsPanel implements AppWindowDisplay.TitleBarHost {
	public static Neu neu;
	private static final String PROJECT_DIR = "projects";
	private static final String DEFAULT_COMFY_URL = "http://localhost:8188";
	public static final String DEVELOPER_MODE_SETTING = "developer_mode";
	/** Settings key for the most frames a second the editor draws. Ticks stay at {@link #targetTPS}. */
	public static final String MAX_FRAME_RATE_SETTING = "max_frame_rate";
	public static final int DEFAULT_MAX_FRAME_RATE = 60, MIN_MAX_FRAME_RATE = 15, MAX_MAX_FRAME_RATE = 500;
	public static final String TOOLS_SETTINGS_PAGE = "application.tools";
	private static final String MANAGE_TOOLS_OPTION = "Manage Tools...";
	private static final String RECORD_GIF_OPTION = "Record GIF";
	private static final String OPEN_GIFS_OPTION = "Open GIFs Folder";

	private static final long serialVersionUID = 1L;
	public static NeuGraph mainNodeGraph;
	public SpotlightDisplay spotlight;
	private SettingsDisplay settingsDisplay;
	private NeuUpdates updates;
	private BenchmarkDisplay benchmarkDisplay;
	private final java.util.concurrent.atomic.AtomicBoolean benchmarkReplayRunning = new java.util.concurrent.atomic.AtomicBoolean();
	private BuildDisplay buildDisplay;
	private final java.util.concurrent.atomic.AtomicBoolean applicationBuildRunning = new java.util.concurrent.atomic.AtomicBoolean();
	private SelectionBoxDisplay selectionBox;
	private boolean selectBoxDown;
	private Vector2D selectBoxStart, selectBoxEnd;
	private boolean isUnsaved = false;
	private volatile float saveCheckTimer;
	private static final float SAVE_CHECK_INTERVAL = .5f; // seconds
	MenuBarDisplay toolMenu;
	TabBarDisplay tabMenu;
	private MenuButtonDisplay utilitiesButton;
	private MenuButtonOptionsDisplay utilitiesMenu;
	private boolean developerModeEnabled;
	public boolean drawPerf;
	NeoFileExplorerDisplay saveAsBrowser, openBrowser, importComfyBrowser;
	NeoFileDialogDisplay saveAsDialog, openDialog, importDialog;
	public static Font font_small = new Font("Geist Mono Medium", Font.PLAIN, 14);
	public static Font font_small_bold = new Font("Geist Mono Medium", Font.BOLD, 14);
	public static Font font_small_italic = new Font("Geist Mono Medium", Font.ITALIC, 14);
	public static Font font_small_bold_italic = new Font("Geist Mono Medium", Font.BOLD | Font.ITALIC, 14);

	public static Font font = new Font("Geist Mono Medium", Font.PLAIN, 16);
	public static Font font_bold = new Font("Geist Mono Medium", Font.BOLD, 16);
	public static Font font_italic = new Font("Geist Mono Medium", Font.ITALIC, 16);
	public static Font font_bold_italic = new Font("Geist Mono Medium", Font.ITALIC | Font.BOLD, 16);
	public static Font font_large = new Font("Geist Mono Medium", Font.PLAIN, 18);
	public static Font font_huge = new Font("Geist Mono Medium", Font.PLAIN, 25);
	public static final String version = NeuDistribution.VERSION;
	public volatile ArrayList<MagicHand> magicHands;
	public MagicHandRecorder magicHandRecorder;
	public MagicHandRecorderDisplay magicHandRecorderDisplay;
	/**
	 * Width of the Magic Hand recorder side panel (header buttons need horizontal
	 * room).
	 */
	private static final int MAGIC_HAND_RECORDER_PANEL_WIDTH = 680;
	public static final Color neuColor = Colors.hex(0xff3277);

	/** The editor owns the session so replacing its panel keeps project work running. */
	private volatile ProjectSession projectSession;
	private volatile ProjectPanelDisplay projectPanel;
	private static final String PROJECT_PANEL_WIDTH_SETTING = "project_panel_width";
	private static final String AGENT_PANEL_WIDTH_SETTING = "agent_panel_width";
	private static final String PROJECT_PANEL_VISIBLE_SETTING = "project_panel_visible";
	private static final String LAST_PROJECT_SETTING = "last_project";
	private static final String RECENT_PROJECTS_SETTING = "recent_projects";
	private TutorialManager tutorialManager;

	public static void main(String[] args) {
		// FlatLaf and the macOS screen menu read these properties while AWT starts.
		// Configure them before referencing Window, whose static initialization reads
		// GraphicsEnvironment.
		MacOSIntegration.configureSystemProperties();
		Window.configureAppearance();
		// Bind to Neu's own app folder before anything reads or writes a file.
		NeuFiles.init();
		if (MacOSIntegration.isMacOS()) {
			FlatMacDarkLaf.setup();
		} else {
			FlatDarkLaf.setup();
		}
		try {
			File settingsFile = NeuFiles.settings();
			JSONObject settings = settingsFile.exists()
					? new JSONObject(new String(Files.readAllBytes(settingsFile.toPath()), StandardCharsets.UTF_8))
					: new JSONObject();

			boolean hasDirectComfyUrl = settings.has("comfy_url");
			String comfyUrl = settings.optString("comfy_url",
					settings.optString("comfy_relay_host", DEFAULT_COMFY_URL));
			comfyUrl = comfyUrl == null ? "" : comfyUrl.trim().replaceAll("/+$", "");
			if (!hasDirectComfyUrl && ("http://localhost:8443".equalsIgnoreCase(comfyUrl)
					|| "http://127.0.0.1:8443".equalsIgnoreCase(comfyUrl))) {
				comfyUrl = DEFAULT_COMFY_URL;
			}
			if (comfyUrl == null || comfyUrl.isBlank()) {
				comfyUrl = DEFAULT_COMFY_URL;
			}
			String ollamaUrl = settings.optString("llm_server_url",
					settings.optString("ollama_host", "http://localhost:11434"));
			ollamaUrl = ollamaUrl == null ? "" : ollamaUrl.trim().replaceAll("/+$", "");
			if (ollamaUrl.isBlank()) {
				ollamaUrl = "http://localhost:11434";
			}

			LoomComfyUI.COMFY_URL = comfyUrl;
			LoomComfyUI.clearObjectInfoCache();
			OllamaUtility.HOST_URL = ollamaUrl;

			settings.put("comfy_url", comfyUrl);
			settings.remove("comfy_relay_host");
			settings.remove("comfy_dir");
			settings.put("llm_server_url", ollamaUrl);
			settings.put("ollama_host", ollamaUrl);
			LoomSettings.save(settings);
		} catch (Exception e) {
			e.printStackTrace();
			LoomComfyUI.COMFY_URL = DEFAULT_COMFY_URL;
			OllamaUtility.HOST_URL = "http://localhost:11434";
		}
		NeuFiles.createStandardFolders();
		System.setProperty("polyglot.engine.WarnInterpreterOnly", "false");
		Console.filterLevel = Console.FilterLevel.PRODUCTION;
		Console.log("Started");
		LocalModelManager.get().startMaintenance();
		LocalModelManager.get().refreshInBackground();
		Neu neoLoom = new Neu();
		if (neu == null) {
			neu = neoLoom;
		}
		Console.log("Created Game System");
		float scale = 1.5f;
		Window window = new Window("icon.png", NeuDistribution.NAME, (int)(1080f * scale), (int)(600f * scale), neoLoom);
		window.setFullscreen(false);
		if (MacOSIntegration.isMacOS()) {
			MacOSIntegration.installMenuBar(window.frame, neoLoom.toolMenu::createNativeMenuBar);
			if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
				Desktop.getDesktop().setQuitHandler((event, response) -> {
					// Neu owns the asynchronous decision, including any Save As dialogs.
					response.cancelQuit();
					neoLoom.onWindowClose();
				});
			}
		}
		Console.log("Created Window");

		neoLoom.updates.start();
		neoLoom.gameloop();
		Console.log("Done initializing");
	}

	public Neu() {
		super(DEFAULT_MAX_FRAME_RATE);

	}

	Column statusMessagesColumn;
	Column buildStatusColumn;
	static HashMap<String, Graph> toolGraphCache;
	// Tracks up to 50 most recently opened .neu files (most recent first)
	private ArrayList<String> recentNeuFiles = new ArrayList<>();
	private EditorSession editorSession;
	private boolean startupStarted;
	private volatile boolean sessionReady;
	private boolean reportedSessionFailure;

	public void init() {
		initializeCameras();
		initializeFileCallbacks();
		com.loom.modelmodules.ModelReview.install(this);
		if (UiCameraNode.GRAPHICS_PANEL == null) {
			UiCameraNode.GRAPHICS_PANEL = this;
		}
		toolGraphCache = new HashMap<String, Graph>();
		tabHistory = new Stack<NeuGraph>();
		openedGraphs = new ArrayList<NeuGraph>();
		antialiasing = true;
		initializeSettings();

		initializeNodeGraph();
		initializeCommandBar();

		createShortcuts();

		// Add spotlight to the display system
		addDisplay(spotlight);

		initializeSelectionBox();
		initializeDynamicDisplay();

		statusMessagesColumn = new Column(this, getCamera(1));
		buildStatusColumn = new Column(this, getCamera(1));
		try {
			setDropTarget(new DropTarget(this, new DropTargetListener() {
				private com.jinteractive.gui.FileDropTarget hoveredDropTarget;

				@Override
				public void dragEnter(DropTargetDragEvent dtde) {
				}

				@Override
				public void dragOver(DropTargetDragEvent dtde) {
					com.jinteractive.gui.FileDropTarget next = fileDropTargetAt(dtde.getLocation().x,
							dtde.getLocation().y);
					if (hoveredDropTarget != null && hoveredDropTarget != next) {
						hoveredDropTarget.onFilesDragExit();
					}
					hoveredDropTarget = next;
					if (next instanceof ProjectPanelDisplay panel) {
						// No mouse moves arrive during a drag; the panel needs the point to pick a folder.
						panel.setDragPoint(dtde.getLocation().x, dtde.getLocation().y);
					}
					if (next != null) {
						next.onFilesDragOver(new java.util.ArrayList<>());
					}
				}

				@Override
				public void dropActionChanged(DropTargetDragEvent dtde) {
				}

				@Override
				public void dragExit(DropTargetEvent dte) {
					if (hoveredDropTarget != null) {
						hoveredDropTarget.onFilesDragExit();
						hoveredDropTarget = null;
					}
				}

				@Override
				public void drop(DropTargetDropEvent evt) {
					hoveredDropTarget = null;
					try {
						evt.acceptDrop(DnDConstants.ACTION_COPY);
						List<File> droppedFiles = (List<File>) evt.getTransferable()
								.getTransferData(DataFlavor.javaFileListFlavor);
						// Compute target display under drop point (component coordinates)
						java.awt.Point pt = evt.getLocation();
						com.jinteractive.math.Vector2D screen = new com.jinteractive.math.Vector2D(pt.x, pt.y);
						com.jinteractive.gui.Display target = null;
						java.util.ArrayList<com.jinteractive.gui.Display> ds = getDisplays();
						for (int i = ds.size() - 1; i >= 0; i--) {
							com.jinteractive.gui.Display d = ds.get(i);
							if (d == null || d.isDestroyed() || d.visible == false || d.hidden)
								continue;
							com.jinteractive.main.Camera cam = d.getCamera();
							if (cam == null)
								continue;
							com.jinteractive.math.Vector2D worldAtDrop = cam.screenToWorld(screen);
							try {
								if (d.getBounds() != null && d.getBounds().contains(worldAtDrop)) {
									target = d;
									break;
								}
								if (d.getBorder() != null && d.getBorder().getBounds() != null
										&& d.getBorder().getBounds().contains(worldAtDrop)) {
									target = d;
									break;
								}
							} catch (Exception ignore) {
							}
						}
						com.jinteractive.gui.FileDropTarget fileTarget = fileDropTargetAt(pt.x, pt.y);
						if (fileTarget instanceof ProjectPanelDisplay panel) {
							panel.setDragPoint(pt.x, pt.y);
						}
						if (fileTarget != null) {
							fileTarget.onFilesDropped(droppedFiles);
						} else if (target instanceof com.jinteractive.gui.FileDropTarget) {
							((com.jinteractive.gui.FileDropTarget) target).onFilesDropped(droppedFiles);
						} else {
							for (File file : droppedFiles) {
								int index = droppedFiles.indexOf(file);
								Vector2D position = cameras.get(0).getWorldMouse()
										.add(new Vector2D(index * 64, index * 32));
								dropped(file, null);
							}
						}
					} catch (Exception ex) {
						ex.printStackTrace();
					}
				}
			}));
		} catch (java.awt.HeadlessException ignored) {
			// The editor can run without a desktop drop target.
		} catch (Exception e) {
			e.printStackTrace();
		}

		// init ui
		toolMenu = new MenuBarDisplay(this, getCamera(1), 0);
		toolMenu.color = Colors.pink;
		toolMenu.setNativeMenu(MacOSIntegration.isMacOS());
		tabMenu = new TabBarDisplay(this, getCamera(1), MacOSIntegration.isMacOS() ? 0 : 25);
		tabMenu.activeKey = () -> mainNodeGraph;
		tabMenu.onSelect = key -> switchTab((NeuGraph) key);
		tabMenu.onClose = key -> requestCloseTabs(List.of((NeuGraph) key));
		tabMenu.onCloseMany = keys -> {
			ArrayList<NeuGraph> graphs = new ArrayList<NeuGraph>();
			for (Object key : keys) {
				graphs.add((NeuGraph) key);
			}
			requestCloseTabs(graphs);
		};
		tabMenu.onNewTab = this::newFile;
		tabMenu.onReorder = this::syncOpenedGraphOrder;
		tabMenu.onReopenClosed = this::reopenClosedTab;
		tabMenu.canReopenClosed = () -> !closedTabFiles.isEmpty();
		// The run/stop button lives on the active graph's tab: it runs that file.
		tabMenu.onRun = this::run;
		tabMenu.onStop = this::stopGraph;
		new SystemStatusDisplay(this, tabMenu);

		new MenuButtonDisplay(toolMenu, NeuDistribution.NAME + " [" + NeuUpdates.displayVersion() + "]");
		MenuButtonDisplay openBtn = new MenuButtonDisplay(toolMenu, "File");
		MenuButtonDisplay projectBtn = new MenuButtonDisplay(toolMenu, "Project");
		MenuButtonDisplay editBtn = new MenuButtonDisplay(toolMenu, "Edit");
		MenuButtonDisplay viewBtn = new MenuButtonDisplay(toolMenu, "View");
		MenuButtonDisplay toolsBtn = new MenuButtonDisplay(toolMenu, "Tools");
		utilitiesButton = new MenuButtonDisplay(toolMenu, "Utilities");
		MenuButtonDisplay buildBtn = new MenuButtonDisplay(toolMenu, "Build");
		MenuButtonDisplay helpBtn = new MenuButtonDisplay(toolMenu, "Help");

		MenuButtonOptionsDisplay fileMenu = new MenuButtonOptionsDisplay(openBtn,
				new String[] { "New", "Open", "Save", "Save As", "", "Open Projects Folder",
						"Open Workflows Folder", "Open Data Folder", "Open Neu Folder", "Change Neu Folder", "", "Exit" },
				null);
		MenuButtonOptionsDisplay editMenu = new MenuButtonOptionsDisplay(editBtn,
				new String[] { "Run", "Stop", "Import .neu Module", "Import ComfyUI Workflow", "", "Settings" }, null);

		String[] viewOptions = new String[] { "Toggle Project Panel", "Toggle Fullscreen", "Reset Camera",
				"Toggle Antialiasing" };
		if (MacOSIntegration.isMacOS()) {
			viewOptions = new String[] { "Toggle Project Panel", "Reset Camera", "Toggle Antialiasing" };
		}
		MenuButtonOptionsDisplay viewMenu = new MenuButtonOptionsDisplay(viewBtn, viewOptions, null);

		// Build menu

		MenuButtonOptionsDisplay buildMenu = new MenuButtonOptionsDisplay(buildBtn,
				new String[] { "Build Executable", "Export Container Image", "", "Build Settings", "Open Build Folder" },
				null) {
			@Override
			public void refreshOptions() {
				// Project builds export the whole project; loose graphs build on their own.
				boolean inProject = currentProject() != null;
				options = new ArrayList<String>(inProject
						? List.of("Build Project", "Export Container Image", "", "Build Settings", "Open bin Folder")
						: List.of("Build Executable", "", "Build Settings", "Open Build Folder"));
			}
		};
		buildMenu.callback = new OptionalCallback() {
			@Override
			public void act(String option) {
				switch (option.toLowerCase()) {
				case "build executable":
				case "build project":
					buildGraph();
					break;
				case "export container image":
					exportContainerImage();
					break;
				case "build settings":
					if (currentProject() != null) {
						showProjectSettings("build.packaging");
					} else {
						showBuildSettings();
					}
					break;
				case "open bin folder":
					if (currentProject() != null) {
						FileBrowser.openFolder(currentProject().binDir());
					}
					break;
				case "open build folder":
					FileBrowser.openFolder(NeuFiles.builds());
					break;
				default:
					throw new IllegalArgumentException("Unexpected value: " + option.toLowerCase());
				}
			}
		};

		MenuButtonOptionsDisplay toolsMenu = new MenuButtonOptionsDisplay(toolsBtn, new String[] {}, null) {
			@Override
			public void refreshOptions() {
				// Built-in tools first, then the user's tools, each section set off by a separator.
				ArrayList<String> opts = new ArrayList<String>();
				opts.add(RECORD_GIF_OPTION);
				opts.add(OPEN_GIFS_OPTION);
				opts.add("");
				for (NeuTools.Tool tool : NeuTools.load()) {
					opts.add(tool.name());
				}
				if (!opts.get(opts.size() - 1).isEmpty()) {
					opts.add("");
				}
				opts.add(MANAGE_TOOLS_OPTION);
				options = opts;
			}
		};
		toolsMenu.callback = (option) -> {
			if (MANAGE_TOOLS_OPTION.equals(option)) {
				showSettings(TOOLS_SETTINGS_PAGE);
				return;
			}
			if (RECORD_GIF_OPTION.equals(option)) {
				GifRecorder.toggle(this);
				return;
			}
			if (OPEN_GIFS_OPTION.equals(option)) {
				openGifsFolder();
				return;
			}
			for (NeuTools.Tool tool : NeuTools.load()) {
				if (tool.name().equals(option)) {
					runTool(tool);
					return;
				}
			}
		};

		utilitiesMenu = new MenuButtonOptionsDisplay(utilitiesButton,
				new String[] { "Magic Hand Recorder", "Benchmark Runner" }, null);
		utilitiesMenu.callback = new OptionalCallback() {
			@Override
			public void act(String option) {
				switch (option.toLowerCase()) {
				case "magic hand recorder":
					toggleMagicHandRecorder();
					break;
				case "benchmark runner":
					showBenchmarkRunner();
					break;
				default:
					break;
				}
			}
		};
		setDeveloperModeEnabled(developerModeEnabled);

		MenuButtonOptionsDisplay projectMenu = new MenuButtonOptionsDisplay(projectBtn, new String[] {}, null) {
			@Override
			public void refreshOptions() {
				ArrayList<String> opts = new ArrayList<String>(
						List.of("New Project...", "Open Project...", "Open Recent Project..."));
				if (currentProject() != null) {
					opts.addAll(List.of("", "Run Project", "Build Project...", "Project Settings...", "Libraries...",
							"Toggle Project Panel", "", "Close Project"));
				}
				opts.addAll(List.of("", "Model Modules...", "Open Standard Library Folder"));
				options = opts;
			}
		};
		projectMenu.callback = option -> {
			switch (option.toLowerCase()) {
			case "new project...":
				newProject();
				break;
			case "open project...":
				openProjectDialog();
				break;
			case "open recent project...":
				openRecentProject();
				break;
			case "run project":
				runProject();
				break;
			case "build project...":
				buildGraph();
				break;
			case "project settings...":
				showProjectSettings("project.general");
				break;
			case "libraries...":
				showLibraries();
				break;
			case "toggle project panel":
				toggleProjectPanel();
				break;
			case "close project":
				closeProject();
				break;
			case "model modules...":
				ModelModuleEditor.open(this, mainNodeGraph);
				break;
			case "open standard library folder":
				FileBrowser.openFolder(StandardLibrary.root());
				break;
			default:
				break;
			}
		};

		MenuButtonOptionsDisplay helpMenu = new MenuButtonOptionsDisplay(helpBtn,
				new String[] { "Take the Clovis Tour", "Tutorials...", "", "Check for Updates", "Update Settings...", "", "About" }, null);
		helpMenu.callback = new OptionalCallback() {
			@Override
			public void act(String option) {
				switch (option.toLowerCase(java.util.Locale.ROOT)) {
				case "take the clovis tour" -> tutorialManager.startTour();
				case "tutorials..." -> tutorialManager.showCatalog();
				case "check for updates" -> updates.check(true);
				case "update settings..." -> updates.settings();
				case "about" -> about();
				}
			}
		};
		fileMenu.callback = new OptionalCallback() {

			@Override
			public void act(String option) {
				// TODO Auto-generated method stub
				switch (option.toLowerCase()) {
				case "new":
					newFile();
					break;
				case "open":
					openFile();
					break;
				case "save":
					saveFile();
					break;
				case "save as":
					saveFileAs();
					break;
				case "build":
					buildGraph();
					break;
				case "open projects folder":
					FileBrowser.openFolder(NeuFiles.projects());
					break;
				case "open workflows folder":
					FileBrowser.openFolder(NeuFiles.workflows());
					break;
				case "open data folder":
					FileBrowser.openFolder(NeuFiles.data());
					break;
				case "open neu folder":
					FileBrowser.openFolder(NeuFiles.root());
					break;
				case "change neu folder":
					changeAppFolder();
					break;

				case "exit":
					onWindowClose();
					break;
				default:
					throw new IllegalArgumentException("Unexpected value: " + option.toLowerCase());
				}
			}
		};
		editMenu.callback = new OptionalCallback() {

			@Override
			public void act(String option) {
				// TODO Auto-generated method stub
				switch (option.toLowerCase()) {
				case "run":
					run();
					break;
				case "stop":
					stopGraph();
					break;
				case "import comfyui workflow":
					importComfy();
					break;
				case "import .neu module":
					importModule();
					break;
				case "settings":
					showSettings();
					break;
				default:
					throw new IllegalArgumentException("Unexpected value: " + option.toLowerCase());
				}
			}
		};
		viewMenu.callback = new OptionalCallback() {

			@Override
			public void act(String option) {
				// TODO Auto-generated method stub
				switch (option.toLowerCase()) {
				case "toggle project panel":
					toggleProjectPanel();
					break;
				case "toggle fullscreen":
					window.toggleFullScreen();

					break;
				case "toggle antialiasing":
					antialiasing = !antialiasing;
					break;
				case "reset camera":
					resetCamera();
					break;
				default:
					throw new IllegalArgumentException("Unexpected value: " + option.toLowerCase());
				}
			}
		};

		saveAsDialog = createFileDialog("Save As", "Choose a name and a folder for this graph", NeuFiles.projects(),
				"save", List.of("neu"), false);
		saveAsBrowser = saveAsDialog.explorer();
		saveAsDialog.onDismiss = this::cancelPendingSave;
		saveAsBrowser.callback = option -> {
			if (option.equals("save")) {
				File file = saveAsBrowser.getSelectedFile();
				if (file.isDirectory()) {
					saveAsBrowser.setDirectory(file);
					saveAsBrowser.clearFileNameInput();
				} else {
					saveAsDialog.hide();
					saveFileAs(file);
				}
			} else {
				saveAsDialog.dismiss();
			}

		};
		openDialog = createFileDialog("Open", "Open a .neu graph in a new tab", NeuFiles.projects(), "open",
				List.of("neu"), false);
		openBrowser = openDialog.explorer();
		openBrowser.callback = option -> {
			if (option.equals("open")) {
				File file = openBrowser.getSelectedFile();
				if (file.isDirectory()) {
					openBrowser.setDirectory(file);
					openBrowser.clearFileNameInput();
				} else {
					if (file.getName().endsWith(".neu") == false) {
						file = new File(file.toString() + ".neu");
					}
					openFile(file);
					openDialog.hide();
				}
			} else {
				openDialog.hide();
			}

		};
		importDialog = createFileDialog("Import ComfyUI Workflow", "Pick a workflow .json exported from ComfyUI",
				NeuFiles.workflows(), "import", List.of("json"), false);
		importComfyBrowser = importDialog.explorer();
		importComfyBrowser.callback = option -> {
			if (option.equals("import")) {
				File file = importComfyBrowser.getSelectedFile();
				if (file.isDirectory()) {
					importComfyBrowser.setDirectory(file);
				} else {
					dropped(file, getCamera(0).clone());
					importDialog.hide();
				}
			} else {
				importDialog.hide();
			}

		};
		resetCamera();
		ImageComparison.callback = (left, right) -> {
			// Check if videos were used by checking static fields
			Video leftVideo = ImageComparison.lastLeftVideo;
			Video rightVideo = ImageComparison.lastRightVideo;
			BufferedImage leftImage = ImageComparison.lastLeftImage;
			BufferedImage rightImage = ImageComparison.lastRightImage;

			// Determine which showImageComparison overload to call
			if (leftVideo != null && rightVideo != null) {
				// Both are videos
				showImageComparison(leftVideo, rightVideo);
			} else if (leftVideo != null && rightImage != null) {
				// Left is video, right is image
				showImageComparison(leftVideo, rightImage);
			} else if (leftImage != null && rightVideo != null) {
				// Left is image, right is video
				showImageComparison(leftImage, rightVideo);
			} else {
				// Both are images (fallback to original)
				showImageComparison(left, right);
			}
		};
		ImageDisplayFrame.callback = (image) -> {
			showSingleImage(image);
		};

		VideoDisplayNode.capture = (image) -> {
			showSingleVideo(image);
		};
		// Set Alert function
		AlertNode.setAlertCallback((text) -> {
			alert(text);
		});
		AlertNode.setAudioCallback(this::showSingleAudio);

		PromptNode.setPromptCallback((query) -> {
			AtomicReference<String> result = new AtomicReference<>();
			InteractionDisplay dialog = prompt(query, query, "", 80, result::set);
			while (result.get() == null && !dialog.isDestroyed()) {
				try {
					Thread.sleep(10);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return "";
				}
			}
			return result.get() == null ? "" : result.get();
		});
		// Override Yes/No dialog to use Neu's custom confirmation surface.
		YesNoNode.setYesNoCallback((question) -> {
			AtomicReference<Boolean> result = new AtomicReference<>();
			InteractionDisplay dialog = InteractionDisplay.confirmation(this, "Confirm", question, false,
					result::set, () -> result.compareAndSet(null, false));
			dialog.show();
			while (result.get() == null && !dialog.isDestroyed()) {
				try {
					Thread.sleep(10);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return false;
				}
			}
			return Boolean.TRUE.equals(result.get());
		});
		newFile();
		cameras.add(new Camera(this));
		cameras.add(new Camera(this));

		magicHands = new ArrayList<MagicHand>();
		setupAiDisplay();

		editor = new MagicHandCodeEditorDisplay(this, "Magic Hand Script Editor", 35, // columns
				15, // rows
				Fonts.FONT);

		setupMagicHandRecorder();
		tutorialManager = new TutorialManager(this);

	}

	public void setupMagicHandRecorder() {
		magicHandRecorder = new MagicHandRecorder(mainNodeGraph);
		magicHandRecorderDisplay = new MagicHandRecorderDisplay(this, magicHandRecorder,
				MAGIC_HAND_RECORDER_PANEL_WIDTH, 720);
		magicHandRecorderDisplay.visible = false;
	}

	/** The run/stop button on the active graph's tab, for guided tutorials to point at. */
	public clovis.GuidedTutorialDisplay.Target getRunControlTarget() {
		return new clovis.GuidedTutorialDisplay.Target(tabMenu.getCamera(), tabMenu.runControlBounds, "Run button");
	}

	public ProjectPanelDisplay getProjectPanel() {
		return projectPanel;
	}

	public clovis.GuidedTutorialDisplay.Target getAgentToggleTarget() {
		return clovis.GuidedTutorialDisplay.Target.display(agentToggle, "Show or hide the agent");
	}

	/**
	 * A file picker window with Neu's own folders pinned in its sidebar. Hidden
	 * until {@code show()}; set {@code destroyOnClose} for one-off pickers. Some
	 * are built during init, before every camera exists, so this takes whatever
	 * camera is last now and the window moves to the topmost one when shown.
	 */
	NeoFileDialogDisplay createFileDialog(String title, String subtitle, File directory, String action,
			List<String> extensions, boolean directoriesOnly) {
		NeoFileDialogDisplay dialog = new NeoFileDialogDisplay(this, cameras.get(cameras.size() - 1), title, subtitle, directory, action,
				extensions, directoriesOnly);
		NeoFileExplorerDisplay explorer = dialog.explorer();
		explorer.addPlace("Projects", NeuFiles.projects());
		explorer.addPlace("Workflows", NeuFiles.workflows());
		explorer.addPlace("Data", NeuFiles.data());
		explorer.addPlace("Tools", NeuFiles.tools());
		return dialog;
	}

	private FileChooserCallback fileChooserCallback;

	private void initializeFileCallbacks() {
		fileChooserCallback = (extensions, start) -> HostDialogs.await(done -> NeuFileChooser.graph(this,
				"Choose File", startDirectory(start), extensions, false, done));
		ChooseFileNode.setFileChooserCallback(fileChooserCallback);
		ChooseFolderNode.setFolderChooserCallback(start -> HostDialogs.await(done -> NeuFileChooser.graph(this,
				"Choose Folder", startDirectory(start), List.of(), true, done)));
		HostDialogs.install(new HostDialogs.Host() {
			@Override public void message(String title, String message) {
				NeuModal.message(Neu.this, title, message);
			}

			@Override public void input(String title, String message, String initial, boolean secret, Consumer<String> done) {
				NeuModal.input(Neu.this, title, message, initial, secret, done);
			}

			@Override public void choose(String title, String message, String[] options, Consumer<Integer> done) {
				NeuModal.choose(Neu.this, title, message, done, options);
			}

			@Override public void folder(String title, File start, Consumer<File> done) {
				NeuFileChooser.graph(Neu.this, title, start, List.of(), true, done);
			}
		});
	}

	private static File startDirectory(String path) {
		File start = path == null || path.isBlank() ? null : new File(path);
		return start != null && start.isDirectory() ? start : NeuFiles.data();
	}

	MagicHandCodeEditorDisplay editor;

	/** settings.json object of thinking level per effort group. */
	public static final String REASONING_EFFORT_SETTING = "ai_reasoning_effort";
	private NeuMcpAgentService mcpAgentService;

	/**
	 * What each tab keeps of the agent: its conversation in the AI panel and its
	 * MCP session, which pins the Claude config and edits only
	 * this tab's graph. Runs in different tabs are independent.
	 */
	private static final class TabAgent {
		final AIChatDisplay.Conversation chat;
		final NeuMcpAgentService.Session mcp;

		TabAgent(AIChatDisplay.Conversation chat, NeuMcpAgentService.Session mcp) {
			this.chat = chat;
			this.mcp = mcp;
		}
	}

	private final Map<NeuGraph, TabAgent> tabAgents = new IdentityHashMap<>();

	public void setupAiDisplay() {
		aiChatDisplay = new AIChatDisplay(this, "", 600, 400, font);
		agentToggle = new AgentToggleDisplay(this, aiChatDisplay);
		try {
			aiChatDisplay.setPanelWidth(Integer.parseInt(readSetting(AGENT_PANEL_WIDTH_SETTING)));
		} catch (Exception ignored) {
		}
		applyAiSettings();

		aiChatDisplay.setCallback(new AIChatCallback() {
			@Override
			public void onMessageSent(String message) {
				onMessageSent(message, List.of());
			}

			@Override
			public void onMessageSent(String message, List<File> images) {
				TabAgent tab = tabAgentShowing();
				AIChatDisplay.Conversation chat = aiChatDisplay.getConversation();
				if (chat.isRunning()) {
					// Shown for the running agent to see in the next turn's history.
					chat.addMessage(AIChatDisplay.ChatMessage.MessageRole.USER, message, images);
				} else if (tab == null) {
					chat.addMessage(AIChatDisplay.ChatMessage.MessageRole.USER, message, images);
					chat.addErrorMessage("Open a graph before asking the agent to edit it.");
				} else {
					String reasoningEffort = aiChatDisplay.getReasoningEffort();
					String claudeConfigDir = aiChatDisplay.getSelectedClaudeConfigDir();
					sendMcpAgentMessage(tab, message, images, reasoningEffort, claudeConfigDir);
				}
			}

			@Override
			public void onTyping(String text) {
				// Optional: Could use this for real-time suggestions
			}

			@Override
			public void onClaudeConfigChanged(ClaudeConfigProfile profile) {
				writeSetting(ClaudeConfigProfile.SELECTED_SETTING, profile.id());
			}

			@Override
			public void onPanelWidthChanged(int width) {
				writeSetting(AGENT_PANEL_WIDTH_SETTING, String.valueOf(width));
			}

			@Override
			public void onReasoningEffortChanged(String group, String effort) {
				writeReasoningEffort(group, effort);
			}

			@Override
			public void onChatCleared() {
				// A cleared chat is a new session, so its Claude config may change.
				TabAgent tab = tabAgentShowing();
				if (tab == null) {
					return;
				}
				try {
					tab.mcp.agentSession().reset();
					saveChat(tab);
				} catch (IllegalStateException e) {
					tab.chat.addErrorMessage(e.getMessage());
				}
			}

			@Override
			public void onChatRestored(String claudeConfigDir) {
				TabAgent tab = tabAgentShowing();
				if (tab != null && claudeConfigDir != null) {
					tab.mcp.agentSession().bind(claudeConfigDir);
				}
			}

			@Override
			public void onChatSaved() {
				TabAgent tab = tabAgentShowing();
				if (tab != null) {
					saveChat(tab);
				}
			}

			@Override
			public void onMessageInteraction(AIChatDisplay.ChatMessage message) {
				// Handle message interactions (copy, retry, etc.)
				if (message.getRole() == AIChatDisplay.ChatMessage.MessageRole.ASSISTANT
						&& message.getState() == AIChatDisplay.ChatMessage.MessageState.ERROR) {
					// Retry failed message
					// This could be implemented to retry the last user message
				}
			}

			@Override
			public void onLinkClicked(String url) {
				// TODO Auto-generated method stub
				try {
					Desktop.getDesktop().browse(new URI(url));
				} catch (IOException | URISyntaxException e) {
					e.printStackTrace();
				}
			}

			@Override
			public void onFileReferenceClicked(File file) {
				if (file == null || !file.isFile()) {
					aiChatDisplay.getConversation().addErrorMessage("Could not find " + file + ".");
					return;
				}
				try {
					openFile(file);
				} catch (Exception e) {
					aiChatDisplay.getConversation().addErrorMessage("Could not open " + file.getName() + ": " + e.getMessage());
				}
			}

			@Override
			public void onModelChanged(String selectedModel) {
				// TODO Auto-generated method stub
				System.out.println("Changed model to: " + selectedModel);
			}

			@Override
			public void onMessageStopped() {
				// TODO Auto-generated method stub

				// Stops only the agent of the tab on screen.
				TabAgent tab = tabAgentShowing();
				if (tab == null || !tab.chat.isRunning()) {
					return;
				}
				tab.chat.setStopping(true);
				tab.mcp.stop();
			}
		});

	}

	/** Applies saved thinking levels and Claude profiles to the AI panel. */
	public void applyAiSettings() {
		if (aiChatDisplay == null) {
			return;
		}
		JSONObject settings = readSettings();
		JSONObject efforts = settings.optJSONObject(REASONING_EFFORT_SETTING);
		for (String group : List.of(AIChatDisplay.EFFORT_GROUP_OPENAI, AIChatDisplay.EFFORT_GROUP_ANTHROPIC,
				AIChatDisplay.EFFORT_GROUP_OPENROUTER, AIChatDisplay.EFFORT_GROUP_LOCAL)) {
			String fallback = AIChatDisplay.defaultReasoningEffort(group);
			aiChatDisplay.setReasoningEffort(group, efforts == null ? fallback : efforts.optString(group, fallback));
		}
		aiChatDisplay.setClaudeConfigProfiles(
				ClaudeConfigProfile.fromJson(settings.optJSONArray(ClaudeConfigProfile.SETTINGS_KEY)));
		String selected = settings.optString(ClaudeConfigProfile.SELECTED_SETTING, null);
		if (selected != null) {
			// Refused while the session is locked; the selection applies to the next one.
			aiChatDisplay.setSelectedClaudeConfig(selected);
		}
	}

	static JSONObject readSettings() {
		try {
			File settings = NeuFiles.settings();
			if (settings.exists()) {
				return new JSONObject(FileLoader.loadExternalFile(settings.toString()));
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
		return new JSONObject();
	}

	static String readSetting(String key) {
		try {
			File settings = NeuFiles.settings();
			if (!settings.exists()) {
				return null;
			}
			return new JSONObject(FileLoader.loadExternalFile(settings.toString())).optString(key, null);
		} catch (Exception e) {
			return null;
		}
	}

	private static void writeSetting(String key, String value) {
		try {
			LoomSettings.edit(settings -> settings.put(key, value));
		} catch (RuntimeException e) {
			e.printStackTrace();
		}
	}

	/** Saves one group's thinking level into the settings' effort object, keeping the others. */
	private static void writeReasoningEffort(String group, String effort) {
		try {
			LoomSettings.edit(settings -> {
				JSONObject efforts = settings.optJSONObject(REASONING_EFFORT_SETTING, new JSONObject());
				settings.put(REASONING_EFFORT_SETTING, efforts.put(group, effort));
			});
		} catch (RuntimeException e) {
			e.printStackTrace();
		}
	}

	private synchronized NeuMcpAgentService mcpAgentService() {
		if (mcpAgentService == null) {
			mcpAgentService = new NeuMcpAgentService(new NeuMcpAgentService.MagicHandHost() {
				@Override
				public MagicHand openMagicHand(NeuGraph graph) {
					MagicHand hand = new MagicHand(graph, getCamera());
					hand.autoArrange = true;
					synchronized (magicHands) {
						magicHands.add(hand);
					}
					return hand;
				}

				@Override
				public void closeMagicHand(MagicHand hand) {
					hand.destroy();
					synchronized (magicHands) {
						magicHands.remove(hand);
					}
				}
			}, () -> OllamaUtility.HOST_URL);
		}
		return mcpAgentService;
	}

	/** The agent state of {@code graph}'s tab, created on first use. */
	private TabAgent tabAgent(NeuGraph graph) {
		NeuMcpAgentService service = mcpAgentService();
		synchronized (tabAgents) {
			TabAgent tab = tabAgents.get(graph);
			if (tab == null) {
				tab = new TabAgent(aiChatDisplay.newConversation(), service.newSession(graph));
				if (editorSession != null && !graph.isBenchmarkWorkspace()) {
					try {
						editorSession.loadChat(graph, tab.chat, tab.mcp.agentSession());
					} catch (IOException e) {
						tab.chat.addErrorMessage("Could not load the conversation. " + e.getMessage());
					}
				}
				tabAgents.put(graph, tab);
			}
			return tab;
		}
	}

	/** True while an agent run belongs to {@code graph}'s tab. */
	private boolean isAgentRunning(NeuGraph graph) {
		TabAgent tab;
		synchronized (tabAgents) {
			tab = tabAgents.get(graph);
		}
		return tab != null && (tab.chat.isRunning() || tab.mcp.isRunning());
	}

	/** The tab whose conversation the AI panel shows, or null when no graph is open. */
	private TabAgent tabAgentShowing() {
		AIChatDisplay.Conversation showing = aiChatDisplay.getConversation();
		synchronized (tabAgents) {
			for (TabAgent tab : tabAgents.values()) {
				if (tab.chat == showing) {
					return tab;
				}
			}
		}
		return null;
	}

	/** Keeps the AI panel on the active tab's conversation. */
	private void showActiveTabConversation() {
		if (aiChatDisplay != null && mainNodeGraph != null) {
			aiChatDisplay.setConversation(tabAgent(mainNodeGraph).chat);
		}
	}

	private void saveChat(TabAgent tab) {
		if (editorSession == null || tab.mcp.graph().isBenchmarkWorkspace()) return;
		try {
			editorSession.saveChat(tab.mcp.graph(), tab.chat);
		} catch (IOException e) {
			reportSessionFailure(e);
		}
	}

	/** Persist the conversation before releasing the tab's live agent. */
	private void releaseTabAgent(NeuGraph graph) {
		TabAgent tab;
		synchronized (tabAgents) {
			tab = tabAgents.remove(graph);
		}
		if (tab == null) {
			return;
		}
		if (graph.file != null) saveChat(tab);
		tab.mcp.stop();
	}

	/**
	 * Runs the request through {@code tab}'s MCP agent (Claude Code, Codex, OpenRouter, Ollama or
	 * local LFM3 driving Neu's MCP server). The run edits that tab's graph and writes
	 * to its conversation even if the user switches tabs meanwhile.
	 */
	private void sendMcpAgentMessage(TabAgent tab, String message, List<File> images, String reasoningEffort,
			String claudeConfigDir) {
		AIChatDisplay.Conversation chat = tab.chat;
		String model = aiChatDisplay.getSelectedModel();
		String effort = AIChatDisplay.normalizeReasoningEffort(model, reasoningEffort);
		String childModel = aiChatDisplay.getSubagentModel();
		var subagent = childModel == null ? null : new NeuMcpAgentService.SubagentModel(childModel,
				AIChatDisplay.reasoningEffortForModel(childModel,
						aiChatDisplay.getReasoningEffort(AIChatDisplay.effortGroup(childModel))));
		// Exported before the new message is added, so the history excludes it.
		JSONArray history = chat.exportMessages();
		chat.addMessage(AIChatDisplay.ChatMessage.MessageRole.USER, message, images);
		List<java.nio.file.Path> imagePaths = images.stream().map(image -> image.getAbsoluteFile().toPath()).toList();
		chat.setRunning(true);

		Thread thread = new Thread(() -> {
			// A usage limit is explained once, then the run is stopped.
			AtomicBoolean limitHit = new AtomicBoolean();
			java.util.function.Predicate<String> limitCheck = text -> {
				if (limitHit.get()) {
					return true;
				}
				String explanation = AIChatDisplay.describeProviderLimit(text, model);
				if (explanation == null) {
					return false;
				}
				if (limitHit.compareAndSet(false, true)) {
					chat.addErrorMessage(explanation);
					tab.mcp.stop();
				}
				return true;
			};
			McpAgentChatListener listener = new McpAgentChatListener(chat, limitCheck, tab.mcp);
			// A silent model gets a Yes/No question instead of a dropped connection.
			listener.setStallPrompt(text -> {
				CompletableFuture<Boolean> answer = new CompletableFuture<>();
				InteractionDisplay dialog = InteractionDisplay.confirmation(this, "Keep waiting?", text, false,
						answer::complete, () -> answer.complete(false));
				// Cancelled when output resumes or the run stops: take the question down.
				answer.whenComplete((keep, error) -> {
					if (answer.isCancelled()) {
						dialog.destroy();
					}
				});
				dialog.show();
				return answer;
			});
			try {
				// The session rejects a config that differs from the one it is pinned to.
				// @project mentions reach the agent with their paths; the chat shows them as badges.
				// Attachments (snips and dropped files) go along as paths the agent opens with its file tools.
				String answer = tab.mcp.run(model, effort, claudeConfigDir, history,
						aiChatDisplay.expandFileMentions(message), imagePaths, listener, subagent);
				listener.finish(answer);
			} catch (McpAgent.StoppedException e) {
				listener.abort(MessageState.CANCELLED);
				if (!limitHit.get()) {
					chat.addMessage(AIChatDisplay.ChatMessage.MessageRole.SYSTEM, "Stopped.");
				}
			} catch (Exception e) {
				listener.abort(MessageState.ERROR);
				String error = e.getMessage() == null ? e.toString() : e.getMessage();
				if (!limitCheck.test(error)) {
					chat.addErrorMessage(error);
				}
				e.printStackTrace();
			} finally {
				chat.setRunning(false);
				chat.scrollToBottom();
			}
		}, "MCP-Agent-" + System.currentTimeMillis());
		thread.setDaemon(true);
		thread.start();
	}

	static String findMagicHandFailure(Object[] results) {
		if (results == null) return "MagicHand returned no execution results.";
		for (int i = 0; i < results.length; i++) {
			Object result = results[i];
			if (!(result instanceof String)) continue;
			String text = ((String) result).trim();
			if (MagicHand.isFailureResult(result))
				return "command " + (i + 1) + " returned: " + text;
		}
		return null;
	}

	static AIChatDisplay aiChatDisplay;
	/** The tab on the agent panel's left edge that shows and hides it. */
	private AgentToggleDisplay agentToggle;
	private boolean loadedOpenFiles;
	public void importComfy() {
		// hide other dialogs
		if (openDialog != null)
			openDialog.hide();
		if (saveAsDialog != null)
			saveAsDialog.dismiss();
		spotlight.hide();
		if (importDialog != null)
			importDialog.show();
	}

	public void showSingleImage(BufferedImage image) {
		new AlertDisplay(this, image).show();
	}

	public void showSingleVideo(Video video) {
		new AlertDisplay(this, video).show();
	}

	public void showSingleAudio(Audio audio) {
		new AlertDisplay(this, audio).show();
	}

	public static void saveImage(BufferedImage image, String path) {
		File file = new File(path);

		// Check if the filename ends with ".png", if not, append ".png"
		if (!file.getName().toLowerCase().endsWith(".png")) {
			file = new File(file.getParentFile(), file.getName() + ".png");
		}

		// Save the image to the file
		try {
			ImageIO.write(image, "png", file);
		} catch (IOException e) {
			e.printStackTrace();
		}
	}

	public void showChooseDialog(String title, String[] options, OptionCallback callback) {
		NeoDialogDisplay dialog = new NeoDialogDisplay(this, title, "Cancel", "Select");
		NeoOptionsDisplay optionsDisplay = new NeoOptionsDisplay(this, options);

		// Wrap the NeoOptionsDisplay in a Row for consistent layout
		Row optionsRow = Row.wrap(optionsDisplay);

		// Add some padding around the options display
		optionsRow.spacing = 10;

		dialog.addContentChild(optionsRow);
		dialog.addContentChild(SpaceDisplay.create(dialog, 1, 15));
		dialog.callback = new DialogCallback() {
			@Override
			public void act(String option) {
				if (option.equals("Cancel")) {
					dialog.destroy();
					callback.onOptionSelected(null);
				} else if (option.equals("Select")) {
					String selectedOption = optionsDisplay.getOptions().get(optionsDisplay.getSelectedIndex());
					dialog.destroy();
					callback.onOptionSelected(selectedOption);
				}
			}
		};

		optionsDisplay.callback = new OptionalCallback() {
			@Override
			public void act(String selectedOption) {
				// This will be called when an option is clicked
				dialog.destroy();
				callback.onOptionSelected(selectedOption);
			}
		};

		dialog.show();
	}

	public void chooseFile(String title, File initialDirectory, String actionButtonText, FileCallback callback) {
		// Comparison viewers export to new paths and can chain a second save.
		SwingUtilities.invokeLater(() -> NeuFileChooser.save(this, title, initialDirectory, file ->
				new Thread(() -> callback.onFileSelected(file.getAbsolutePath()), "Save comparison media").start()));
	}

	public void confirm(String prompt, ConfirmCallback callback) {
		InteractionDisplay dialog = InteractionDisplay.confirmation(this, "Confirm", prompt, true,
				callback::act, null);
		dialog.show();
	}

	public void alert(String alert) {
		new AlertDisplay(this, alert).show();
	}

	public void showImageComparison(BufferedImage leftImage, BufferedImage rightImage) {
		NeoDialogDisplay dialog = new NeoDialogDisplay(this, "Compare", "Close", "Save Left", "Save Right",
				"Save Both");
		dialog.destroyOnClose = true;

		ImageComparisonDisplay comparisonDisplay = new ImageComparisonDisplay(this, leftImage, rightImage);
		comparisonDisplay.setClickToToggle(ImageComparison.lastClickToToggle);
		dialog.contentColumn.minimumHeight = comparisonDisplay.getHeight() + 30;
		// Wrap the ImageComparisonDisplay in a Row for consistent layout
		Row imageRow = Row.wrap(comparisonDisplay);

		// Add some padding around the image comparison
		imageRow.spacing = 10;

		dialog.addContentChild(imageRow);

		dialog.callback = new DialogCallback() {
			@Override
			public void act(String option) {
				switch (option) {
				case "Close":
					dialog.destroy();

					break;
				case "Save Left":
					dialog.destroy();
					chooseFile("Save Left Image", NeuFiles.data(), option, (path) -> {
						saveImage(leftImage, path);
					});
					break;
				case "Save Right":
					dialog.destroy();
					chooseFile("Save Right Image", NeuFiles.data(), option, (path) -> {
						saveImage(rightImage, path);
					});
					break;
				case "Save Both":
					dialog.destroy();
					chooseFile("Save Left Image", NeuFiles.data(), option, (path) -> {
						saveImage(leftImage, path);
						try {
							Thread.sleep(200);
						} catch (InterruptedException e) {
							e.printStackTrace();
						}
						chooseFile("Save Right Image", NeuFiles.data(), option, (path1) -> {
							saveImage(rightImage, path1);
						});
					});

					break;
				}
			}
		};

		dialog.show();
	}

	public void showImageComparison(Video leftVideo, Video rightVideo) {
		NeoDialogDisplay dialog = new NeoDialogDisplay(this, "Compare Videos", "Close", "Save Left", "Save Right",
				"Save Both");
		dialog.destroyOnClose = true;

		ImageComparisonDisplay comparisonDisplay = new ImageComparisonDisplay(this, leftVideo, rightVideo);
		comparisonDisplay.setClickToToggle(ImageComparison.lastClickToToggle);
		dialog.contentColumn.minimumHeight = comparisonDisplay.getHeight() + 30;
		Row imageRow = Row.wrap(comparisonDisplay);
		imageRow.spacing = 10;

		dialog.addContentChild(imageRow);

		dialog.callback = new DialogCallback() {
			@Override
			public void act(String option) {
				switch (option) {
				case "Close":
					dialog.destroy();
					break;
				case "Save Left":
					dialog.destroy();
					chooseFile("Save Left Video", NeuFiles.data(), option, (path) -> {
						try {
							if (path.contains(".") == false) {
								path = path + ".mp4";
							}
							leftVideo.saveToFile(path);
						} catch (IOException e) {
							e.printStackTrace();
							alert("Error saving video: " + e.getMessage());
						}
					});
					break;
				case "Save Right":
					dialog.destroy();
					chooseFile("Save Right Video", NeuFiles.data(), option, (path) -> {
						try {
							if (path.contains(".") == false) {
								path = path + ".mp4";
							}
							rightVideo.saveToFile(path);
						} catch (IOException e) {
							e.printStackTrace();
							alert("Error saving video: " + e.getMessage());
						}
					});
					break;
				case "Save Both":
					dialog.destroy();
					chooseFile("Save Left Video", NeuFiles.data(), option, (path) -> {
						try {
							if (path.contains(".") == false) {
								path = path + ".mp4";
							}
							leftVideo.saveToFile(path);
							try {
								Thread.sleep(200);
							} catch (InterruptedException e) {
								e.printStackTrace();
							}
							chooseFile("Save Right Video", NeuFiles.data(), option, (path1) -> {
								try {
									if (path1.contains(".") == false) {
										path1 = path1 + ".mp4";
									}
									rightVideo.saveToFile(path1);
								} catch (IOException e) {
									e.printStackTrace();
									alert("Error saving video: " + e.getMessage());
								}
							});
						} catch (IOException e) {
							e.printStackTrace();
							alert("Error saving video: " + e.getMessage());
						}
					});
					break;
				}
			}
		};

		dialog.show();
	}

	public void showImageComparison(BufferedImage leftImage, Video rightVideo) {
		NeoDialogDisplay dialog = new NeoDialogDisplay(this, "Compare", "Close", "Save Left", "Save Right",
				"Save Both");
		dialog.destroyOnClose = true;

		ImageComparisonDisplay comparisonDisplay = new ImageComparisonDisplay(this, leftImage, rightVideo);
		comparisonDisplay.setClickToToggle(ImageComparison.lastClickToToggle);
		dialog.contentColumn.minimumHeight = comparisonDisplay.getHeight() + 30;
		Row imageRow = Row.wrap(comparisonDisplay);
		imageRow.spacing = 10;

		dialog.addContentChild(imageRow);

		dialog.callback = new DialogCallback() {
			@Override
			public void act(String option) {
				switch (option) {
				case "Close":
					dialog.destroy();
					break;
				case "Save Left":
					dialog.destroy();
					chooseFile("Save Left Image", NeuFiles.data(), option, (path) -> {
						saveImage(leftImage, path);
					});
					break;
				case "Save Right":
					dialog.destroy();
					chooseFile("Save Right Video", NeuFiles.data(), option, (path) -> {
						try {
							if (path.contains(".") == false) {
								path = path + ".mp4";
							}
							rightVideo.saveToFile(path);
						} catch (IOException e) {
							e.printStackTrace();
							alert("Error saving video: " + e.getMessage());
						}
					});
					break;
				case "Save Both":
					dialog.destroy();
					chooseFile("Save Left Image", NeuFiles.data(), option, (path) -> {
						saveImage(leftImage, path);
						try {
							Thread.sleep(200);
						} catch (InterruptedException e) {
							e.printStackTrace();
						}
						chooseFile("Save Right Video", NeuFiles.data(), option, (path1) -> {
							try {
								if (path1.contains(".") == false) {
									path1 = path1 + ".mp4";
								}
								rightVideo.saveToFile(path1);
							} catch (IOException e) {
								e.printStackTrace();
								alert("Error saving video: " + e.getMessage());
							}
						});
					});
					break;
				}
			}
		};

		dialog.show();
	}

	public void showImageComparison(Video leftVideo, BufferedImage rightImage) {
		NeoDialogDisplay dialog = new NeoDialogDisplay(this, "Compare", "Close", "Save Left", "Save Right",
				"Save Both");
		dialog.destroyOnClose = true;

		ImageComparisonDisplay comparisonDisplay = new ImageComparisonDisplay(this, leftVideo, rightImage);
		comparisonDisplay.setClickToToggle(ImageComparison.lastClickToToggle);
		dialog.contentColumn.minimumHeight = comparisonDisplay.getHeight() + 30;
		Row imageRow = Row.wrap(comparisonDisplay);
		imageRow.spacing = 10;

		dialog.addContentChild(imageRow);

		dialog.callback = new DialogCallback() {
			@Override
			public void act(String option) {
				switch (option) {
				case "Close":
					dialog.destroy();
					break;
				case "Save Left":
					dialog.destroy();
					chooseFile("Save Left Video", NeuFiles.data(), option, (path) -> {
						try {
							if (path.contains(".") == false) {
								path = path + ".mp4";
							}
							leftVideo.saveToFile(path);
						} catch (IOException e) {
							e.printStackTrace();
							alert("Error saving video: " + e.getMessage());
						}
					});
					break;
				case "Save Right":
					dialog.destroy();
					chooseFile("Save Right Image", NeuFiles.data(), option, (path) -> {
						saveImage(rightImage, path);
					});
					break;
				case "Save Both":
					dialog.destroy();
					chooseFile("Save Left Video", NeuFiles.data(), option, (path) -> {
						try {
							if (path.contains(".") == false) {
								path = path + ".mp4";
							}
							leftVideo.saveToFile(path);
							try {
								Thread.sleep(200);
							} catch (InterruptedException e) {
								e.printStackTrace();
							}
							chooseFile("Save Right Image", NeuFiles.data(), option, (path1) -> {
								saveImage(rightImage, path1);
							});
						} catch (IOException e) {
							e.printStackTrace();
							alert("Error saving video: " + e.getMessage());
						}
					});
					break;
				}
			}
		};

		dialog.show();
	}

	private AboutDisplay aboutDisplay;

	public void about() {
		if (aboutDisplay != null && !aboutDisplay.isDestroyed()) {
			aboutDisplay.show();
			return;
		}
		aboutDisplay = new AboutDisplay(this);
		aboutDisplay.show();
	}

	/**
	 * Drops a Read File node for a project resource at the mouse, loading it by
	 * its res/ path so it works the same in the editor and after a build.
	 */
	boolean addResourceNode(File file, String resourcePath) {
		if (mainNodeGraph == null || mainNodeGraph.graph == null || file == null || file.isDirectory()) {
			return false;
		}
		mainNodeGraph.createHistoricRecord(true);
		ReadFileNode readNode = new ReadFileNode(mainNodeGraph.graph);
		readNode.getAttribute("filePath").setValue(resourcePath);
		// The card shows (and the graph saves) the quick value, so it stays res/... rather than the resolved path
		readNode.properties.put("quick_filePath", resourcePath);
		NeuNode ui = new NeuNode(Neu.this, mainNodeGraph, cameras.get(0).getWorldMouse().clone(), readNode);
		ui.setTitle(file.getName());
		ui.getNode().properties.put("title", file.getName());
		return true;
	}

	protected void dropped(File file, Vector2D position) {
		if (file.isDirectory())
			return;
		try {
			if (file.toString().endsWith(".json")) {
				String jsonString;
				jsonString = FileLoader.loadExternalFile(file.getAbsolutePath());
				JSONObject json = new JSONObject(jsonString);

				try {
					if (!com.loom.comfyui.ComfyWorkflowProcessor.isWorkflowDocument(json))
						throw new IllegalArgumentException("Not a ComfyUI workflow");
					mainNodeGraph.createHistoricRecord(true);
					AutoComfyUIWorkflowNode comfyNode = (AutoComfyUIWorkflowNode) NodeLoader
							.createNewComfyUINode(mainNodeGraph.graph, json);
					comfyNode.properties.put("origin", file.getAbsolutePath());
					NeuNode node = new NeuNode(Neu.this, mainNodeGraph,
							position == null
									? cameras.get(0).clone()
											.add(new Vector2D(Math.random() * 100 - 50, Math.random() * 100 - 50))
									: position,
							comfyNode);
					String title = file.getName();
					node.setTitle(title);
					node.getNode().properties.put("title", title);
				} catch (Exception createEx) {
					// Not a valid ComfyUI workflow JSON; treat as generic file per size policy
					final long ONE_MB = 10 * 1024L * 1024L;
					long sizeBytes = 0L;
					try {
						sizeBytes = Files.size(file.toPath());
					} catch (Exception ignored) {
						sizeBytes = file.length();
					}
					Vector2D pos = position == null ? cameras.get(0).clone()
							.add(new Vector2D(Math.random() * 100 - 50, Math.random() * 100 - 50)) : position;
					if (sizeBytes <= ONE_MB * 10) {
						StaticDataNode dataNode = new StaticDataNode(mainNodeGraph.graph);
						String rawData = Base64.getEncoder()
								.encodeToString(jsonString.getBytes(StandardCharsets.UTF_8));
						dataNode.properties.put("rawData", rawData);
						dataNode.properties.put("dataType", "text");
						String title = file.getName();
						NeuNode ui = new NeuNode(Neu.this, mainNodeGraph, pos, dataNode);
						ui.setTitle(title);
						ui.getNode().properties.put("title", title);
					} else {
						ReadFileNode readNode = new ReadFileNode(mainNodeGraph.graph);
						try {
							readNode.getAttribute("filePath").setValue(file.getAbsolutePath());
						} catch (Exception ignored) {
						}
						String title = file.getName();
						NeuNode ui = new NeuNode(Neu.this, mainNodeGraph, pos, readNode);
						ui.setTitle(title);
						ui.getNode().properties.put("title", title);
					}
				}

			} else if (file.toString().endsWith(".neu")) {
				importModule(file.toString(), position == null
						? cameras.get(0).clone().add(new Vector2D(Math.random() * 100 - 50, Math.random() * 100 - 50))
						: position);
			} else {
				// Generic file handling: small files -> StaticDataNode, large files ->
				// ReadFileNode
				mainNodeGraph.createHistoricRecord(true);
				final long ONE_MB = 1024L * 1024L;
				long sizeBytes = 0L;
				try {
					sizeBytes = Files.size(file.toPath());
				} catch (Exception ignored) {
					sizeBytes = file.length();
				}

				String nameLower = file.getName().toLowerCase();
				String ext = "";
				int dot = nameLower.lastIndexOf('.');
				if (dot > 0 && dot < nameLower.length() - 1) {
					ext = nameLower.substring(dot + 1);
				}

				Vector2D pos = position == null
						? cameras.get(0).clone().add(new Vector2D(Math.random() * 100 - 50, Math.random() * 100 - 50))
						: position;

				boolean isImage = ext.equals("png") || ext.equals("jpg") || ext.equals("jpeg") || ext.equals("bmp")
						|| ext.equals("gif") || ext.equals("webp");
				boolean isVideo = ext.equals("mp4") || ext.equals("webm") || ext.equals("mov") || ext.equals("mkv")
						|| ext.equals("gif");
				boolean isAudio = Audio.isAudioExtension(ext);
				boolean isText = ext.equals("txt") || ext.equals("md") || ext.equals("csv") || ext.equals("log")
						|| ext.equals("html") || ext.equals("xml") || ext.equals("java") || ext.equals("js")
						|| ext.equals("py") || ext.equals("groovy") || ext.equals("c") || ext.equals("cpp")
						|| ext.equals("h") || ext.equals("cs") || ext.equals("ts") || ext.equals("ini")
						|| ext.equals("cfg") || ext.equals("yaml") || ext.equals("yml") || ext.equals("properties")
						|| ext.equals("gradle") || ext.equals("bat") || ext.equals("sh");
				boolean isPdf = ext.equals("pdf");

				if (sizeBytes <= ONE_MB) {
					// Small file -> embed into StaticDataNode
					StaticDataNode dataNode = new StaticDataNode(mainNodeGraph.graph);
					if (isPdf) {
						dataNode.properties.put("dataType", "text");
						dataNode.properties.put("filePath", file.getAbsolutePath());
						dataNode.properties.put("rawData", "");
						String title = file.getName();
						NeuNode ui = new NeuNode(Neu.this, mainNodeGraph, pos, dataNode);
						ui.setTitle(title);
						ui.getNode().properties.put("title", title);
					} else {
						String dataType = "text";
						String rawData = "";
						try {
							if (isImage) {
								byte[] bytes = Files.readAllBytes(file.toPath());
								rawData = Base64.getEncoder().encodeToString(bytes);
								dataType = "image";
							} else if (isVideo) {
								// For video, StaticDataNode expects filePath and empty rawData
								dataType = "video";
								dataNode.properties.put("filePath", file.getAbsolutePath());
								rawData = "";
							} else if (isAudio) {
								// Embedded so the graph carries the sound; the path lets Reload refresh it
								byte[] bytes = Files.readAllBytes(file.toPath());
								rawData = Base64.getEncoder().encodeToString(bytes);
								dataType = "audio";
								dataNode.properties.put("filePath", file.getAbsolutePath());
							} else if (isText) {
								String text = FileLoader.loadExternalFile(file.getAbsolutePath());
								rawData = Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
								dataType = "text";
							} else {
								byte[] bytes = Files.readAllBytes(file.toPath());
								rawData = Base64.getEncoder().encodeToString(bytes);
								dataType = "binary";
							}
						} catch (Exception ex) {
							ex.printStackTrace();
						}
						dataNode.properties.put("rawData", rawData);
						dataNode.properties.put("dataType", dataType);
						String title = file.getName();
						NeuNode ui = new NeuNode(Neu.this, mainNodeGraph, pos, dataNode);
						ui.setTitle(title);
						ui.getNode().properties.put("title", title);
					}
				} else {
					// Large file -> ReadFileNode with file path
					if (isPdf) {
						StaticDataNode dataNode = new StaticDataNode(mainNodeGraph.graph);
						dataNode.properties.put("dataType", "text");
						dataNode.properties.put("filePath", file.getAbsolutePath());
						dataNode.properties.put("rawData", "");
						String title = file.getName();
						NeuNode ui = new NeuNode(Neu.this, mainNodeGraph, pos, dataNode);
						ui.setTitle(title);
						ui.getNode().properties.put("title", title);
					} else {
						ReadFileNode readNode = new ReadFileNode(mainNodeGraph.graph);
						try {
							readNode.getAttribute("filePath").setValue(file.getAbsolutePath());
						} catch (Exception ignored) {
						}
						String title = file.getName();
						NeuNode ui = new NeuNode(Neu.this, mainNodeGraph, pos, readNode);
						ui.setTitle(title);
						ui.getNode().properties.put("title", title);
					}
				}
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	private void initializeSettings() {
		Settings.init();
		configureNeuFonts();
		JSONObject settings = readSettingsFile();
		updates = new NeuUpdates(this, settings, () -> !isUnsaved && openedGraphs.stream()
				.noneMatch(graph -> graph.isUnsaved() || graph.executionInFlight()));
		developerModeEnabled = settings.optBoolean(DEVELOPER_MODE_SETTING, false);
		setMaxFrameRate(settings.optInt(MAX_FRAME_RATE_SETTING, DEFAULT_MAX_FRAME_RATE));
	}

	private static JSONObject readSettingsFile() {
		try {
			File file = NeuFiles.settings();
			if (file.isFile()) {
				return new JSONObject(Files.readString(file.toPath(), StandardCharsets.UTF_8));
			}
		} catch (Exception error) {
			error.printStackTrace();
		}
		return new JSONObject();
	}

	/** The most frames a second the editor draws. */
	public int getMaxFrameRate() {
		return Math.round(targetFPS);
	}

	/** Caps the editor's frame rate; clamped to the supported range. Takes effect on the next frame. */
	public void setMaxFrameRate(int framesPerSecond) {
		targetFPS = Math.clamp(framesPerSecond, MIN_MAX_FRAME_RATE, MAX_MAX_FRAME_RATE);
	}

	public boolean isDeveloperModeEnabled() {
		return developerModeEnabled;
	}

	public void setDeveloperModeEnabled(boolean enabled) {
		developerModeEnabled = enabled;
		if (utilitiesButton != null) {
			utilitiesButton.setVisible(enabled);
		}
		if (!enabled && utilitiesMenu != null) {
			utilitiesMenu.visible = false;
		}
		if (!enabled && benchmarkDisplay != null) {
			benchmarkDisplay.shutdown();
			benchmarkDisplay = null;
		}
		if (toolMenu != null) {
			toolMenu.resize();
		}
	}

	/** Loads Neu's bundled face and refreshes every shared typography scale. */
	static void configureNeuFonts() {
		Settings.setFontToGeist();
		Font base = Settings.getFont();
		Fonts.setBaseFont(base);
		font_small = base.deriveFont(Font.PLAIN, 14f);
		font_small_bold = base.deriveFont(Font.BOLD, 14f);
		font_small_italic = base.deriveFont(Font.ITALIC, 14f);
		font_small_bold_italic = base.deriveFont(Font.BOLD | Font.ITALIC, 14f);
		font = base.deriveFont(Font.PLAIN, 16f);
		font_bold = base.deriveFont(Font.BOLD, 16f);
		font_italic = base.deriveFont(Font.ITALIC, 16f);
		font_bold_italic = base.deriveFont(Font.BOLD | Font.ITALIC, 16f);
		font_large = base.deriveFont(Font.PLAIN, 18f);
		font_huge = base.deriveFont(Font.PLAIN, 25f);
	}

	private void initializeCameras() {
		cameras.get(0).setScrollNotZoom(false);
		cameras.add(new Camera(this));

		System.out.println("Cameras: " + cameras.size());
	}

	private void initializeNodeGraph() {
		mainNodeGraph = new NeuGraph();
	}

	private void initializeCommandBar() {
		spotlight = new SpotlightDisplay(this);
	}

	private void initializeSelectionBox() {
		Neu neu = this;
		selectionBox = new SelectionBoxDisplay(this, cameras.get(0), "", new Box(0, 0, 1000, 1000), Color.white) {
			public void keyReleased(KeyEvent e) {
				boolean controlButton = isControlDown(e);

				int key = e.getKeyCode();
				if ((key == KeyEvent.VK_V) && controlButton) {
					paste();
				}

				if ((key == KeyEvent.VK_C) && controlButton) {
					copy();
				}
				if ((key == KeyEvent.VK_X) && controlButton) {
					cut();
				}
				if ((key == KeyEvent.VK_DELETE)) {
					delete();
				}

			}

			public boolean filter(Display display) {
				return display instanceof NeuNode;
			}

			@Override
			public void copy() {

				// TODO Auto-generated method stub
				if (Display.getFocused() != null)
					return;
				Graph miniGraph = new Graph();
				for (Display display : contained) {
					if (display.isEffectivelyVisible() && display.getCamera() == getCamera() && filter(display)) {
						NeuNode original = (NeuNode) display;
						Node node = Node.fromJSON(miniGraph, new JSONObject(original.getSaveString()));
						miniGraph.addNode(node);
					}
				}
				// miniGraph.scrambleID();
				// System.out.println(miniGraph.scrambleID().toString(4));
				StringSelection selection = new StringSelection(miniGraph.scrambleID().toString(4));
				Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
				clipboard.setContents(selection, selection);
			}

			@Override
			public void paste() {
				if (Display.getFocused() != null) {
					return;
				}
				Neu.mainNodeGraph.createHistoricRecord(true);
				try {
					String data = (String) Toolkit.getDefaultToolkit().getSystemClipboard()
							.getData(DataFlavor.stringFlavor);

					Graph pasted = Graph.fromJSON(Graph.scrambleID(new JSONObject(data)));
					data = pasted.toString();

					// System.out.println("PASTED GRAPH: " + Graph.scrambleID(new
					// JSONObject(data)).toString(4));
					Vector2D mouse = neu.getCamera(0).getWorldMouse();

					JSONObject translated = translateGraph(new JSONObject(data), new Point(mouse.x, mouse.y));
					JSONArray nodes = translated.getJSONArray("nodes");
					for (int i = 0; i < nodes.length(); i++) {
						JSONObject nodeObj = nodes.getJSONObject(i);
						Node node1 = Node.fromJSON(Neu.mainNodeGraph.graph, nodeObj);
						node1.setInputs();
						NeuNode neuNode = new NeuNode(Neu.this, Neu.mainNodeGraph,
								new Vector2D(node1.getX(), node1.getY()), node1);
						contained.add(neuNode);
						// node.transfer(pasted);
						// Neu.mainNodeGraph.graph.addNode(node);
						Neu.mainNodeGraph.addNode(neuNode);
					}
				} catch (Exception e) {
					e.printStackTrace();
				}
			}

			@Override
			public void cut() {
				if (Display.getFocused() != null) {
					return;
				}
				Neu.mainNodeGraph.createHistoricRecord(true);
				super.cut();
			}

			@Override
			public void delete() {
				if (Display.getFocused() != null) {
					return;
				}
				Neu.mainNodeGraph.createHistoricRecord(true);
				super.delete();
			}
		};

		// Update all MagicHand instances with the selection box reference
		updateMagicHandsWithSelectionBox();
	}

	/**
	 * Calculates the center of mass of the nodes in the graph.
	 * 
	 * @param input JSONObject containing the nodes array
	 * @return A Point object representing the center of mass
	 */
	public static Point getCenterOfMass(JSONObject input) {
		JSONArray nodes = input.getJSONArray("nodes");
		double totalX = 0;
		double totalY = 0;
		int nodeCount = nodes.length();

		for (int i = 0; i < nodeCount; i++) {
			try {
				JSONObject node = nodes.getJSONObject(i);
				JSONObject properties = node.getJSONObject("properties");
				double x = properties.getDouble("x");
				double y = properties.getDouble("y");
				totalX += x;
				totalY += y;
			} catch (Exception e) {

			}
		}

		return new Point(totalX / nodeCount, totalY / nodeCount);
	}

	/**
	 * Translates the entire graph to a specific point based on its center of mass.
	 * 
	 * @param input       JSONObject containing the nodes array
	 * @param targetPoint The point to which the center of mass should be moved
	 * @return A new JSONObject with the translated nodes
	 */
	public static JSONObject translateGraph(JSONObject input, Point targetPoint) {
		Point centerOfMass = getCenterOfMass(input);
		double dx = targetPoint.x - centerOfMass.x;
		double dy = targetPoint.y - centerOfMass.y;

		JSONArray nodes = input.getJSONArray("nodes");
		JSONArray translatedNodes = new JSONArray();

		for (int i = 0; i < nodes.length(); i++) {
			try {
				JSONObject node = new JSONObject(nodes.getJSONObject(i).toString()); // Create a copy of the node
				JSONObject properties = node.getJSONObject("properties");
				double newX = properties.getDouble("x") + dx;
				double newY = properties.getDouble("y") + dy;
				properties.put("x", newX);
				properties.put("y", newY);
				translatedNodes.put(node);
			} catch (Exception e) {

			}
		}

		JSONObject output = new JSONObject();
		output.put("nodes", translatedNodes);
		return output;
	}

	// Simple Point class to represent 2D coordinates
	public static class Point {
		public double x;
		public double y;

		public Point(double x, double y) {
			this.x = x;
			this.y = y;
		}
	}

	DynamicDisplay dynamicDisplay;

	private void initializeDynamicDisplay() {
		dynamicDisplay = new DynamicDisplay(this, cameras.get(2));
		dynamicDisplay.elevation = Integer.MAX_VALUE - 1;
		addDisplay(dynamicDisplay);
	}

	private void showSettings() {
		showSettings(null);
	}

	/** Opens Settings, optionally at a page such as {@link #TOOLS_SETTINGS_PAGE}. */
	public void showSettings(String pageId) {
		if (settingsDisplay == null || settingsDisplay.isDestroyed() || !settingsDisplay.usesProject(currentProject())) {
			if (settingsDisplay != null && !settingsDisplay.isDestroyed()) {
				settingsDisplay.destroy();
			}
			settingsDisplay = new SettingsDisplay(this);
		}
		if (pageId != null) {
			settingsDisplay.selectPage(pageId);
		}
		settingsDisplay.show();
	}

	/**
	 * Runs a tool's graph in the background with a progress row in the status
	 * column. Graphs are cached by file content, so an unchanged tool reruns
	 * without being parsed again. A tool saved inside a project resolves
	 * {@code res/} against that project even when it is not the open one.
	 */
	public void runTool(NeuTools.Tool tool) {
		new Thread(() -> {
			File file = tool.file();
			if (!file.isFile()) {
				alert("Tool file not found: " + file.getAbsolutePath());
				return;
			}
			Graph graph;
			try {
				String content = FileLoader.loadExternalFile(file.getAbsolutePath());
				synchronized (toolGraphCache) {
					String cacheKey = file.getAbsolutePath() + "\n" + content;
					graph = toolGraphCache.get(cacheKey);
					if (graph == null) {
						graph = Graph.fromJSON(new JSONObject(content));
						toolGraphCache.put(cacheKey, graph);
					} else {
						graph.reset();
					}
				}
			} catch (Exception e) {
				e.printStackTrace();
				alert("Could not load tool " + tool.name() + ": " + e.getMessage());
				return;
			}

			NeoStatusDisplay status = new NeoStatusDisplay(this, tool.name());
			statusMessagesColumn.add(status);
			status.setLoading(true);
			final Graph finalGraph = graph;
			// A tool from a project keeps using that project's res/, open in the editor or not.
			File projectRoot = NeuProject.findProjectRoot(file);
			NeuGraph.toolScope(projectRoot, file).bind(graph);
			java.nio.file.Path resources = projectRoot == null ? null
					: new File(projectRoot, NeuProject.RES_DIR).toPath();
			new Thread(() -> {
				try {
					com.loom.ProjectResources.runWithRoot(resources, finalGraph::execute);
				} catch (Exception e) {
					e.printStackTrace();
				} finally {
					status.destroy();
				}
			}, "tool-" + tool.name()).start();

			while (!status.isDestroyed()) {
				status.setProgress(finalGraph.progress);
				try {
					Thread.sleep(10);
				} catch (InterruptedException e) {
					return;
				}
			}
		}, "tool-progress-" + tool.name()).start();
	}

	/** The AI panel, whose chat renderer the benchmark window reuses for transcripts. */
	public AIChatDisplay getAiChatDisplay() {
		return aiChatDisplay;
	}

	/** Opens the benchmark utility only while the explicit developer-mode gate is on. */
	public void showBenchmarkRunner() {
		if (!developerModeEnabled) return;
		Runnable show = () -> {
			if (benchmarkDisplay == null || benchmarkDisplay.isDestroyed()) {
				List<String> models = aiChatDisplay == null ? List.of() : aiChatDisplay.getAvailableModels();
				String selected = aiChatDisplay == null ? null : aiChatDisplay.getSelectedModel();
				benchmarkDisplay = new BenchmarkDisplay(this, models, selected);
			}
			benchmarkDisplay.show();
		};
		if (SwingUtilities.isEventDispatchThread()) show.run(); else SwingUtilities.invokeLater(show);
	}

	/**
	 * A new MCP agent session whose runs edit {@code graph}, as an AI panel tab's
	 * would, but with no chat attached. The benchmark drives one per prompt.
	 */
	public NeuMcpAgentService.Session newBenchmarkAgentSession(NeuGraph graph) {
		return mcpAgentService().newSession(graph);
	}

	/** The Claude config the AI panel has selected, so benchmarked Claude runs use the same login. */
	public String benchmarkClaudeConfigDir() {
		return aiChatDisplay == null ? null : aiChatDisplay.getSelectedClaudeConfigDir();
	}

	/** Opens a copy of a graph a benchmark run produced in a new, unsaved tab. */
	public void openBenchmarkResultGraph(JSONObject graphJSON, String title) {
		if (graphJSON == null) return;
		runOnEditorThreadAndWait(() -> {
			NeuGraph tab = new NeuGraph();
			tab.graph = Graph.fromJSON(new JSONObject(graphJSON.toString()));
			tab.setPanel(this);
			tab.setCamera(getCamera());
			tab.setTransientTabTitle(title);
			addTab(tab);
			switchTab(tab);
			tab.update(this, 0f);
		});
	}

	/** Handle for the visible, disposable editor tab used by benchmark verification. */
	public static final class BenchmarkWorkspace {
		private final NeuGraph graph;
		private final NeuGraph returnTo;

		private BenchmarkWorkspace(NeuGraph graph, NeuGraph returnTo) {
			this.graph = graph;
			this.returnTo = returnTo;
		}

		public NeuGraph graph() {
			return graph;
		}
	}

	public BenchmarkWorkspace openBenchmarkWorkspace() {
		AtomicReference<BenchmarkWorkspace> result = new AtomicReference<>();
		runOnEditorThreadAndWait(() -> {
			NeuGraph workspace = new NeuGraph();
			workspace.setPanel(this);
			workspace.setCamera(getCamera());
			workspace.setTransientTabTitle("Benchmark verification");
			workspace.setBenchmarkWorkspace(true);
			workspace.markSaved();
			BenchmarkWorkspace session = new BenchmarkWorkspace(workspace, mainNodeGraph);
			addTab(workspace);
			switchTab(workspace);
			result.set(session);
		});
		return result.get();
	}

	/** Replaces every node in the benchmark tab with the requested initial graph. */
	public void loadBenchmarkWorkspace(BenchmarkWorkspace session, JSONObject initialGraph) {
		if (session == null || initialGraph == null) throw new IllegalArgumentException("Benchmark workspace is required");
		runOnEditorThreadAndWait(() -> {
			NeuGraph workspace = session.graph;
			if (!openedGraphs.contains(workspace) || workspace.isDestroyed()) {
				throw new IllegalStateException("The benchmark verification tab was closed");
			}
			if (workspace.graph != null) workspace.graph.stop();
			workspace.graph = Graph.fromJSON(new JSONObject(initialGraph.toString()));
			workspace.setPanel(this);
			workspace.setCamera(getCamera());
			workspace.update(this, 0f);
			workspace.markSaved();
			switchTab(workspace);
		});
	}

	/** Clears all model and editor nodes while retaining the temporary tab for the next prompt. */
	public void clearBenchmarkWorkspace(BenchmarkWorkspace session) {
		if (session == null) return;
		runOnEditorThreadAndWait(() -> {
			NeuGraph workspace = session.graph;
			if (!openedGraphs.contains(workspace) || workspace.isDestroyed()) return;
			if (workspace.graph != null) workspace.graph.stop();
			workspace.graph = new Graph();
			workspace.update(this, 0f);
			workspace.markSaved();
		});
	}

	public void closeBenchmarkWorkspace(BenchmarkWorkspace session) {
		if (session == null) return;
		runOnEditorThreadAndWait(() -> {
			NeuGraph workspace = session.graph;
			if (!openedGraphs.contains(workspace)) return;
			if (workspace.graph != null) workspace.graph.stop();
			workspace.markSaved();
			NeuGraph destination = session.returnTo != null && openedGraphs.contains(session.returnTo)
					&& !session.returnTo.isDestroyed() ? session.returnTo : null;
			if (destination == null) {
				for (NeuGraph candidate : openedGraphs) {
					if (candidate != workspace && !candidate.isDestroyed()) {
						destination = candidate;
						break;
					}
				}
			}
			if (destination == null) {
				destination = new NeuGraph();
				destination.setPanel(this);
				destination.setCamera(getCamera());
				addTab(destination);
			}
			switchTab(destination);
			closeTab(workspace);
		});
	}

	private static void runOnEditorThreadAndWait(Runnable action) {
		if (SwingUtilities.isEventDispatchThread()) {
			action.run();
			return;
		}
		try {
			SwingUtilities.invokeAndWait(action);
		} catch (InterruptedException error) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while updating the benchmark editor tab", error);
		} catch (java.lang.reflect.InvocationTargetException error) {
			Throwable cause = error.getCause() == null ? error : error.getCause();
			if (cause instanceof RuntimeException runtime) throw runtime;
			throw new IllegalStateException("Could not update the benchmark editor tab", cause);
		}
	}

	/**
	 * Runs a benchmark-produced command sequence on the graph that is active when
	 * the user presses Run. The benchmark inspector performs the confirmation; this
	 * method keeps the graph mutation and Magic Hand lifecycle inside Neu.
	 */
	public void runBenchmarkMagicHandCode(String code, Consumer<String> completion) {
		if (!developerModeEnabled) {
			if (completion != null) completion.accept("Developer Mode is no longer enabled.");
			return;
		}
		if (code == null || code.isBlank() || mainNodeGraph == null) {
			if (completion != null) completion.accept("There is no Magic Hand code or active graph to run.");
			return;
		}
		if (!benchmarkReplayRunning.compareAndSet(false, true)) {
			if (completion != null) completion.accept("Another benchmark Magic Hand replay is already running.");
			return;
		}
		NeuGraph targetGraph = mainNodeGraph;
		MagicHand hand;
		try {
			hand = new MagicHand(targetGraph, getCamera());
		} catch (Throwable error) {
			benchmarkReplayRunning.set(false);
			if (completion != null) completion.accept("Could not start Magic Hand: " + error.getMessage());
			return;
		}
		hand.autoArrange = true;
		synchronized (magicHands) {
			magicHands.add(hand);
		}
		Thread execution = new Thread(() -> {
			String outcome;
			try {
				targetGraph.createHistoricRecord(true);
				Object[] results = hand.executeNewlineSequence(code, null);
				String failure = findMagicHandFailure(results);
				if (failure == null) {
					targetGraph.autoArrangeNodes();
					outcome = "Magic Hand ran " + results.length + " command(s) on the current graph.";
				} else {
					outcome = "Magic Hand stopped with a command error: " + failure;
				}
			} catch (Throwable error) {
				outcome = "Magic Hand failed: " + error.getClass().getSimpleName() + ": " + error.getMessage();
			} finally {
				hand.destroy();
				benchmarkReplayRunning.set(false);
				synchronized (magicHands) {
					magicHands.remove(hand);
				}
			}
			if (completion != null) completion.accept(outcome);
		}, "Benchmark-Magic-Hand");
		execution.setDaemon(true);
		execution.start();
	}

	public void showBuildSettings() {
		showBuildSettings(mainNodeGraph);
	}

	public void showBuildSettings(NeuGraph graph) {
		if (settingsDisplay == null || settingsDisplay.isDestroyed() || !settingsDisplay.usesBuildGraph(graph)) {
			if (settingsDisplay != null && !settingsDisplay.isDestroyed()) {
				settingsDisplay.destroy();
			}
			settingsDisplay = new SettingsDisplay(this, graph);
		}
		settingsDisplay.selectPage("build.packaging");
		settingsDisplay.show();
	}

	private static boolean isDeprecated(Class<?> cls) {
		return cls.isAnnotationPresent(Deprecated.class);
	}

	/**
	 * Guards against two rebuilds clobbering each other's command list. Static
	 * because the first rebuild runs from {@link #init()}, which GraphicsPanel
	 * calls out of its own constructor - before any instance field initializer has
	 * run.
	 */
	private static final java.util.concurrent.atomic.AtomicBoolean buildingShortcuts = new java.util.concurrent.atomic.AtomicBoolean();

	public void createShortcuts() {
		createShortcuts(false);
	}

	/**
	 * Rebuilds the spotlight command list. The whole rebuild is staged and swapped
	 * in atomically at the end, so the palette keeps showing the previous commands
	 * while this runs and never ends up empty or half-populated - and a rebuild
	 * that throws part way leaves the previous set alone instead of a truncated
	 * one.
	 *
	 * @param rescanNodeClasses discard the cached node class scan and walk the
	 *                          class path and custom node folder again
	 */
	public void createShortcuts(boolean rescanNodeClasses) {
		if (!buildingShortcuts.compareAndSet(false, true)) {
			return;
		}

		if (rescanNodeClasses) {
			invalidateNodeCommandCache();
		}

		NeuProject project = currentProject();
		boolean complete = false;
		try {
			spotlight.beginBatch();
			try {
				spotlight.clearCommands();

				// Add system commands first (high priority)
				addSystemCommands(project);

				// Add AI commands
				addAICommands();

				// Add node commands
				addNodeCommands();

				// Add module-related commands
				addModuleCommands();

				// Add macro commands
				addMacroCommands();

				// Load project files as modules
				loadProjectFiles(project);

				// User tools, reached with the spotlight's "tool:" prefix
				addToolCommands();

				complete = project == currentProject();
			} finally {
				spotlight.endBatch(complete);
			}
		} catch (Exception e) {
			e.printStackTrace();
		} finally {
			buildingShortcuts.set(false);
			// A project change during discovery couldn't start its own refresh.
			if (project != currentProject()) {
				refreshShortcutsAsync();
			}
		}
	}

	/**
	 * Rebuilds the command list off the update thread. Callers that just opened the
	 * spotlight can return immediately - the palette stays usable with the commands
	 * it already has and picks up the new ones the moment they are ready.
	 */
	public void refreshShortcutsAsync() {
		if (buildingShortcuts.get()) {
			return;
		}
		Thread thread = new Thread(() -> createShortcuts(), "spotlight-shortcuts");
		thread.setDaemon(true);
		thread.start();
	}

	private void addSystemCommands(NeuProject project) {
		// File operations
		spotlight.addSystemCommand("New File", "Create a new graph file", () -> newFile());
		spotlight.addSystemCommand("Open File", "Open an existing graph file", () -> openFile());
		spotlight.addSystemCommand("Save File", "Save the current graph", () -> saveFile());
		spotlight.addSystemCommand("Save As", "Save the current graph with a new name", () -> saveFileAs());
		spotlight.addSystemCommand("Build Executable", "Build the current graph as a JAR or native application",
				() -> buildGraph());
		spotlight.addSystemCommand("New Project", "Create a Neu project with src/, lib/, bin/ and git",
				() -> newProject());
		spotlight.addSystemCommand("Model Modules", "Create, import and test standalone inference modules",
				() -> ModelModuleEditor.open(this, mainNodeGraph));
		spotlight.addSystemCommand("Open Project", "Open a Neu project folder", () -> openProjectDialog());
		if (project != null) {
			spotlight.addSystemCommand("Run Project", "Run the project's main.neu", () -> runProject());
			spotlight.addSystemCommand("Export Container Image", "Package the project as a Docker/OCI image",
					() -> exportContainerImage());
			spotlight.addSystemCommand("Project Settings", "Name, version, entry point and container settings",
					() -> showProjectSettings("project.general"));
			spotlight.addSystemCommand("Libraries", "Project dependencies and standard library modules in lib/",
					() -> showLibraries());
			spotlight.addSystemCommand("Toggle Project Panel", "Show or hide the project panel",
					() -> toggleProjectPanel());
			spotlight.addSystemCommand("Close Project", "Close " + project.name(), () -> closeProject());
		}

		// View operations
		spotlight.addSystemCommand("Reset Camera", "Reset camera to center", () -> resetCamera());
		spotlight.addSystemCommand("Run Graph", "Execute the current graph", () -> run());
		spotlight.addSystemCommand("Stop Graph", "Stop graph execution", () -> stopGraph());
		spotlight.addSystemCommand("Tutorials", "Browse guided Neu tutorials by complexity",
				() -> tutorialManager.showCatalog());
		spotlight.addSystemCommand("Take the Clovis Tour", "Explore the workspace and set up AI tools",
				() -> tutorialManager.startTour());

		// Settings
		spotlight.addSystemCommand("Settings", "Configure AI services and environment variables", () -> showSettings());
		spotlight.addSystemCommand("Change Neu Folder", "Move Neu's settings and projects to another folder",
				() -> changeAppFolder());
		spotlight.addSystemCommand("About", "Show application information", () -> about());

		// Capture
		spotlight.addCommand(new CommandOption(RECORD_GIF_OPTION,
				"Record part of the window as an animated GIF (run again to stop)", CommandOption.ActionCategory.SYSTEM,
				CommandOption.ActionPriority.HIGH) {
			@Override
			public void execute() {
				GifRecorder.toggle(Neu.this);
			}
		}.setKeywords("gif record recording screen capture screencast animation clip stop"));
		spotlight.addSystemCommand(OPEN_GIFS_OPTION, "Show saved GIF recordings in the file browser",
				() -> openGifsFolder());

		// Debug/Development
		spotlight.addSystemCommand("Toggle Performance", "Show/hide performance metrics", () -> drawPerf = !drawPerf);
		spotlight.addSystemCommand("Refresh Shortcuts", "Reload all command shortcuts, rescanning for new nodes",
				() -> new Thread(() -> createShortcuts(true), "spotlight-shortcuts").start());
	}

	private void openGifsFolder() {
		File folder = GifRecorder.defaultFolder();
		folder.mkdirs();
		FileBrowser.openFolder(folder);
	}

	private void addAICommands() {
		spotlight.addAICommand("Ask AI Assistant", "Open AI chat interface", () -> {
			if (aiChatDisplay != null) {
				aiChatDisplay.togglePanel();
			}
		});
	}

	/**
	 * Node class discovery scans the class path and parses every custom Groovy
	 * node, which is by far the slowest part of a rebuild. The result only changes
	 * when the custom node folder does, so it is cached against that folder's
	 * contents.
	 */
	private static List<String[]> cachedNodeCommands;
	private static String cachedNodeCommandsKey;

	private void addNodeCommands() {
		for (String[] command : getNodeCommands()) {
			spotlight.addNodeCommand(command[0], command[1], command[2], command.length > 3 ? command[3] : "");
		}
	}

	private static synchronized void invalidateNodeCommandCache() {
		cachedNodeCommands = null;
	}

	private static synchronized List<String[]> getNodeCommands() {
		String key = customNodesFingerprint();
		if (cachedNodeCommands == null || !key.equals(cachedNodeCommandsKey)) {
			cachedNodeCommands = scanNodeCommands();
			cachedNodeCommandsKey = key;
		}
		return cachedNodeCommands;
	}

	/** Changes whenever a custom node is added, removed, or edited. */
	private static String customNodesFingerprint() {
		File[] files = NeuFiles.customNodes().listFiles();
		if (files == null) {
			return "";
		}
		Arrays.sort(files);
		StringBuilder fingerprint = new StringBuilder();
		for (File file : files) {
			fingerprint.append(file.getName()).append(':').append(file.lastModified()).append(';');
		}
		return fingerprint.toString();
	}

	/** {className, displayName, description, search aliases} for every node worth offering. */
	private static List<String[]> scanNodeCommands() {
		List<String[]> commands = new ArrayList<>();
		for (String s : NodeLoader.getAllNodeClassNames(true)) {
			Class<?> cl;
			try {
				cl = Class.forName(s);
				if (isDeprecated(cl)) {
					continue;
				}
			} catch (ClassNotFoundException e1) {
				continue;
			}

			if (s.contains("com.loom.graph.Base"))
				continue;
			if (s.equals("com.loom.graph.nodes.AutoComfyUIWorkflowNode"))
				continue;
			if (s.contains("com.loom.graph.Module"))
				continue;
			if (s.contains("com.loom.graph.nodes.ModuleInputNode")) {
				continue;
			}
			if (s.contains("com.loom.graph.nodes.ModuleOutputNode")) {
				continue;
			}
			if (s.contains("com.loom.graph.nodes.ModuleNode")) {
				continue;
			}

			// Extract display name and create description
			String displayName = NeuNode.addHyphen(s.substring(s.lastIndexOf(".") + 1));
			String description = "Create a " + displayName.toLowerCase() + " node";

			commands.add(new String[] { s.trim(), displayName, description,
					String.join(" ", com.loom.graph.Node.aliasesOf(cl)) });
		}
		return commands;
	}

	private void addModuleCommands() {
		// Module input/output nodes
		spotlight.addNodeCommand("module-input", "Module Input", "Create a module input node");
		spotlight.addNodeCommand("module-output", "Module Output", "Create a module output node");

		// Module operations
		spotlight.addSystemCommand("Import Module", "Import a .neu module file", () -> importModule());
		spotlight.addSystemCommand("New File From Selection",
				"Extract selected nodes into a module file and replace them with a ModuleNode",
				() -> createNewFileFromSelection());
	}

	private void addMacroCommands() {
		// Common macro operations
//		spotlight.addMacroCommand("Select All Nodes", "Select all nodes in the graph", () -> {
//			// Implementation for selecting all nodes
//			if (mainNodeGraph != null && mainNodeGraph.nodes != null) {
//				for (com.neoloom.main.NeuNode node : mainNodeGraph.nodes) {
//					selectionBox.selec
//				}
//			}
//		});
//		
//		spotlight.addMacroCommand("Clear Selection", "Deselect all nodes", () -> {
//			if (mainNodeGraph != null && mainNodeGraph.nodes != null) {
//				for (com.neoloom.main.NeuNode node : mainNodeGraph.nodes) {
//					node.selected = false;
//				}
//			}
//		});

		spotlight.addMacroCommand("Align Nodes Horizontally", "Align selected nodes horizontally", () -> {
			// Placeholder for node alignment
			alert("Node alignment feature coming soon!");
		});

		spotlight.addMacroCommand("Align Nodes Vertically", "Align selected nodes vertically", () -> {
			// Placeholder for node alignment
			alert("Node alignment feature coming soon!");
		});

		spotlight.addMacroCommand("Auto Layout", "Automatically arrange nodes", () -> {
			// Placeholder for auto layout
			alert("Auto layout feature coming soon!");
		});

		spotlight.addMacroCommand("Copy Node Properties", "Copy properties from selected node", () -> {
			// Placeholder for property copying
			alert("Property copying feature coming soon!");
		});

		spotlight.addMacroCommand("Paste Node Properties", "Paste properties to selected nodes", () -> {
			// Placeholder for property pasting
			alert("Property pasting feature coming soon!");
		});

		// Graph manipulation macros
		spotlight.addMacroCommand("Validate Graph", "Check graph for errors", () -> {
			if (mainNodeGraph != null && mainNodeGraph.graph != null) {
				boolean isValid = mainNodeGraph.graph.validate();
				alert(isValid ? "Graph is valid!" : "Graph has validation errors!");
			}
		});

		spotlight.addMacroCommand("Reset All Nodes", "Reset all nodes to initial state", () -> {
			if (mainNodeGraph != null && mainNodeGraph.graph != null) {
				mainNodeGraph.graph.reset();
				alert("All nodes reset!");
			}
		});

		spotlight.addMacroCommand("Show Graph Summary", "Display graph statistics", () -> {
			if (mainNodeGraph != null && mainNodeGraph.graph != null) {
				String summary = mainNodeGraph.graph.getSummary();
				alert(summary);
			}
		});
	}

	private void addToolCommands() {
		for (NeuTools.Tool tool : NeuTools.load()) {
			spotlight.addToolCommand(tool.name(), tool.path(), () -> runTool(tool));
		}
		spotlight.addSystemCommand("Manage Tools", "Choose which .neu files are tools",
				() -> showSettings(TOOLS_SETTINGS_PAGE));
	}

	private void loadProjectFiles(NeuProject project) {
		if (project != null) {
			// Inside a project, Spotlight offers only that project's graphs and library modules.
			// The entry point is left out: it runs the project and cannot be a module.
			File mainFile = project.mainFile().getAbsoluteFile();
			for (File file : project.neuFiles()) {
				if (file.getAbsoluteFile().equals(mainFile)) {
					continue;
				}
				String relative = project.relativize(file);
				boolean library = relative.startsWith(NeuProject.LIB_DIR + "/");
				String display = (library ? relative.substring(NeuProject.LIB_DIR.length() + 1)
						: relative.startsWith(NeuProject.SRC_DIR + "/") ? relative.substring(NeuProject.SRC_DIR.length() + 1)
								: relative).replaceFirst("(?i)\\.neu$", "").replace("/", " → ");
				spotlight.addModuleCommand(file.toString(), display,
						library ? SpotlightDisplay.ModuleSource.LIBRARY : SpotlightDisplay.ModuleSource.PROJECT);
			}
			return;
		}
		File projectDir = NeuFiles.projects();
		if (!projectDir.exists()) {
			projectDir.mkdirs();
			return;
		}

		loadProjectDir(projectDir, "");
	}

	private void loadProjectDir(File currentDir, String relativePath) {
		File[] neuFiles = currentDir.listFiles();

		if (neuFiles != null) {
			Arrays.sort(neuFiles); // Sort files alphabetically

			for (File file : neuFiles) {
				if (file.isDirectory()) {
					// For directories, append the directory name to the relative path
					String newRelativePath = relativePath.isEmpty() ? file.getName()
							: relativePath + "/" + file.getName();
					loadProjectDir(file, newRelativePath);
				} else {
					final String fileName = file.getName();
					if (fileName.toLowerCase().endsWith(".neu")) {
						// Construct the display name based on relative path
						final String displayName = relativePath.isEmpty() ? fileName : relativePath + "/" + fileName;
						final String cleanDisplayName = displayName.replace(".neu", "").replace("/", " → ");

						// Add as module command with better description
						spotlight.addModuleCommand(file.toString(), cleanDisplayName);
					}
				}
			}
		}
	}

	// Legacy shortcut classes removed - now using enhanced CommandOption system

	public void importModule() {
		new Thread(() -> {
			File file = fileChooserCallback.chooseFile(Arrays.asList(new String[] { "neu" }),
					NeuFiles.projects().toString());
			if (file != null && file.exists()) {
				importModule(file.toString(), cameras.get(0).getWorldMouse().clone());
			}
		}).start();
	}

	public void importModule(String file, Vector2D position) {
		importModuleAt(new File(file), position.add(new Vector2D(Math.random() * 100 - 50, Math.random() * 100 - 50)));
	}

	private void importModuleAt(File file, Vector2D position) {
		String moduleText = FileLoader.loadExternalFile(file.getAbsolutePath());
		JSONObject obj = new JSONObject(moduleText);
		mainNodeGraph.createHistoricRecord(true);
		ModuleNode mod = new ModuleNode(mainNodeGraph.graph, obj, moduleText);
		mod.properties.put("title", file.getName());
		mod.properties.put("origin", file.getAbsolutePath());
		new NeuNode(Neu.this, mainNodeGraph, position, mod);
	}

	/**
	 * Let the user put Neu's data folder wherever they like -- a bigger drive, a
	 * synced folder -- and offer to carry the existing contents across.
	 */
	public void changeAppFolder() {
		File current = NeuFiles.root();
		NeuFileChooser.folder(this, "Choose a folder for Neu’s data", current.getParentFile(), false, chosen -> {
			if (chosen.getAbsoluteFile().equals(current.getAbsoluteFile()))
				return;
			String message = "Move everything currently in\n" + current.getAbsolutePath() + "\ninto\n"
					+ chosen.getAbsolutePath() + "?\n\nStart Empty leaves the old folder untouched and begins fresh.";
			NeuModal.choose(this, "Move Neu’s Data", message, answer -> {
				if (answer != 0 && answer != 1)
					return;
				new Thread(() -> {
					try {
						File moved = NeuFiles.changeRoot(chosen, answer == 0);
						SwingUtilities.invokeLater(() -> NeuModal.message(this, "Data Folder Changed",
								"Neu will now use\n" + moved.getAbsolutePath() + "\n\nRestart Neu so everything picks it up."));
					} catch (Exception e) {
						SwingUtilities.invokeLater(() -> NeuModal.message(this, "Error", "Could not switch folders:\n" + e.getMessage()));
					}
				}, "Change Neu data folder").start();
			}, "Move My Data", "Start Empty", "Cancel");
		});
	}

	public void changeOllamaHost() {
		prompt("Ollama URL", "Ollama URL", OllamaUtility.HOST_URL, 60, (text) -> {
			OllamaUtility.HOST_URL = text == null || text.isBlank() ? "http://localhost:11434"
					: text.trim().replaceAll("/+$", "");
			saveModelHosts();
		});
	}

	public void changeComfyHost() {
		prompt("ComfyUI URL", "ComfyUI URL", LoomComfyUI.COMFY_URL, 60, (text) -> {
			LoomComfyUI.COMFY_URL = text == null || text.isBlank() ? DEFAULT_COMFY_URL
					: text.trim().replaceAll("/+$", "");
			LoomComfyUI.clearObjectInfoCache();
			saveModelHosts();
		});
	}

	private void saveModelHosts() {
		try {
			LoomSettings.edit(settings -> {
				settings.put("llm_server_url", OllamaUtility.HOST_URL);
				settings.put("ollama_host", OllamaUtility.HOST_URL);
				settings.put("comfy_url", LoomComfyUI.COMFY_URL);
				settings.remove("comfy_relay_host");
			});
		} catch (IllegalStateException error) {
			NeuModal.message(this, "Could not save model URLs", error.getMessage());
		}
	}

	public InteractionDisplay prompt(String title, String prompt, String initialText, int maxLength,
			TextInputCallback callback) {
		InteractionDisplay dialog = InteractionDisplay.prompt(this, title, prompt, initialText, maxLength,
				callback::act);
		dialog.show();
		return dialog;
	}

	public void drawAfter(Graphics2D g2d) {

		if (selectBoxDown) {
			drawSelectionBox(g2d);
		}

		// Draw MagicHands (thread-safe). Agents in other tabs keep working unseen.
		synchronized (magicHands) {
			for (int i = 0; i < magicHands.size(); i++) {
				MagicHand hand = magicHands.get(i);
				if (!hand.isDestroyed() && (hand.getNeuGraph() == null || hand.getNeuGraph() == mainNodeGraph)) {
					hand.draw(g2d);
				}
			}
		}
	}

	private void drawSelectionBox(Graphics2D g2d) {
		g2d.setColor(Color.white);
		Vector2D selectBoxEnd = selectionBox.getCamera().getWorldMouse();
		Vector2D size = selectBoxEnd.sub(selectBoxStart).abs();
		g2d.drawRect((int) Math.min(selectBoxStart.x, selectBoxEnd.x), (int) Math.min(selectBoxStart.y, selectBoxEnd.y),
				(int) size.x, (int) size.y);
	}

	float spinner;
	String[] spinnerChars = new String[] { "\\", "|", "/" };

	public void drawGui(Graphics2D g2d) {

		Settings.background = new Color(10, 10, 10);
		Camera.GRIDCOLOR = new Color(20, 20, 17);
		Camera.GRIDSIZE = 500;
		Camera.GRIDSTROKE = new BasicStroke(1);
		setBackground(Settings.background);

		// Prepare the file status text
		String fileName = (mainNodeGraph.file != null) ? mainNodeGraph.file.getName() : "Untitled";
		String unsavedMarker = isUnsaved ? "*" : "";
		String fileStatus = fileName + unsavedMarker;

		if (mainNodeGraph != null) {
			if (mainNodeGraph.graph != null) {
				if (mainNodeGraph.graph.validate() == false) {
					fileStatus += " [!]";
				}
			}
		}
		Font saveFont = g2d.getFont();
		g2d.setFont(font);
		// Set up font metrics to calculate text dimensions
		java.awt.FontMetrics fm = g2d.getFontMetrics();
		int textWidth = fm.stringWidth(fileStatus);
		int textHeight = fm.getHeight();

		// Calculate position for the text (bottom-left corner, with padding)
		int padding = 5;
		int textX = getWidth() - textWidth - 4;
		int textY = 18;

		// Draw black rectangle behind the text
		g2d.setColor(new Color(0, 0, 0, 200)); // Semi-transparent black
		// g2d.fillRect(textX - padding, textY - textHeight + fm.getDescent() - padding,
		// textWidth + padding * 2,
		// textHeight + padding * 2);

		// Draw the text
		g2d.setColor(Colors.white);
//		if (mainNodeGraph != null) {
//			if (isUnsaved) {
//				g2d.setColor(Colors.orange);
//			}
//
//			if (mainNodeGraph.graph != null) {
//				if (mainNodeGraph.graph.validate() == false) {
//					g2d.setColor(Colors.red);
//				}
//			}
//		}
//
//		g2d.drawString(fileStatus, textX, textY);
		if (drawPerf) {
			drawText(g2d, getPerfString(), getWidth(), getHeight(), 1, 1, Colors.gray, 0);
		}
		g2d.setFont(saveFont);

		if (!loadedOpenFiles) {
			g2d.setColor(Colors.black);
			g2d.fillRect(0, 0, getWidth(), getHeight());
			g2d.setColor(Colors.white);

			String loadingMessage = "Please wait, Neu is starting.";
			g2d.drawString(loadingMessage, getWidth() / 2 - g2d.getFontMetrics().stringWidth(loadingMessage) / 2,
					getHeight() / 2);
		}

	}

	public void drawText(Graphics2D g2d, String text, int x, int y, float originX, float originY, Color color,
			int padding) {
		java.awt.FontMetrics fm = g2d.getFontMetrics();
		int textWidth = fm.stringWidth(text);
		int textHeight = fm.getHeight();

		// Calculate position for the text (bottom-left corner, with padding)
		int textX = x - (int) (originX * textWidth) - padding;
		int textY = y - (int) (originY * textHeight) - padding + textHeight;

		// Draw black rectangle behind the text
		g2d.setColor(new Color(0, 0, 0));
//		g2d.fillRect(textX - padding, textY - textHeight + fm.getDescent() - padding, textWidth + padding * 2,
//				textHeight + padding * 2);
//		g2d.drawRect(textX - padding, textY - textHeight + fm.getDescent() - padding, textWidth + padding * 2,
//				textHeight + padding * 2);
		// Draw the text
		g2d.setColor(Colors.white);
		g2d.drawString(text, textX, textY);
	}

	int skip;

	public void draw(Graphics2D g2d) {
		if (Settings.isMac()) {
			antialiasing = false;
		}
		setBackground(Colors.black);
		if (skip > 1 && !loadedOpenFiles) {
			loadedOpenFiles = true;
			// loadOpenFiles();

		}

		skip++;
		statusMessagesColumn.bounds.position.x = -getWidth() / 2 + 5;
		statusMessagesColumn.bounds.position.y = getHeight() / 2 - statusMessagesColumn.bounds.size.y;
		statusMessagesColumn.spacing = -10;
		buildStatusColumn.spacing = -10;
		// position will be updated in update()
		getCamera().drawGrid(g2d);
		if (mainNodeGraph != null) {
			mainNodeGraph.drawConnections(g2d);
		}
		// anchor status columns, clear of the project panel
		statusMessagesColumn.bounds.position.x = -getWidth() / 2 + 5 + projectPanelInset();
		statusMessagesColumn.bounds.position.y = getHeight() / 2 - statusMessagesColumn.bounds.size.y;
		buildStatusColumn.bounds.position.x = getWidth() / 2 - buildStatusColumn.bounds.size.x - 5;
		buildStatusColumn.bounds.position.y = getHeight() / 2 - buildStatusColumn.bounds.size.y - 5;
	}

	// Camera state belongs to the render thread. Tab clicks and menu items arrive
	// on the AWT thread, and a position/zoom write from there can be torn apart by
	// Camera.tick() running mid-write: the camera then sees a zoom delta it never
	// asked for and slides the view toward the mouse, which is why a switched-to
	// tab
	// so often came up somewhere other than where it was left. Requests are queued
	// here and applied at the top of update() instead.
	private volatile NeuGraph pendingCameraGraph;
	private volatile boolean pendingCameraReset;
	private final AtomicReference<Float> pendingCameraZoom = new AtomicReference<>();

	public void resetCamera() {
		pendingCameraGraph = null;
		if (pendingCameraZoom != null) {
			pendingCameraZoom.set(null);
		}
		pendingCameraReset = true;
	}

	/**
	 * Queues an absolute zoom for the main graph camera. Tutorial controls and
	 * other AWT-driven UI must use this instead of mutating {@link Camera#zoom}
	 * directly, because camera state is owned by the render thread.
	 */
	public void requestCameraZoom(float zoom) {
		if (!Float.isFinite(zoom)) {
			throw new IllegalArgumentException("Camera zoom must be finite");
		}
		pendingCameraZoom.set(zoom);
	}

	/** Queue a complete view on the render thread, just like restoring a tab. */
	public void requestCameraView(Vector2D center, float zoom) {
		NeuGraph graph = mainNodeGraph;
		graph.cameraPos = center.clone();
		graph.cameraZoom = zoom;
		pendingCameraReset = false;
		pendingCameraZoom.set(null);
		pendingCameraGraph = graph;
	}

	/**
	 * Remembers where {@code ng} is being viewed from, so returning to it lands
	 * there.
	 */
	private void saveCameraState(NeuGraph ng) {
		if (ng == null) {
			return;
		}
		Camera camera = getCamera();
		// target rather than the live position: the live one is mid-interpolation
		// whenever the view is still gliding toward where the user left it.
		ng.cameraPos = camera.target.clone();
		ng.cameraZoom = camera.isScrollNotZoom() ? camera.zoom : camera.zoomTarget;
	}

	private void applyPendingCamera() {
		NeuGraph ng = pendingCameraGraph;
		boolean reset = pendingCameraReset;
		Float requestedZoom = pendingCameraZoom.getAndSet(null);
		if (ng == null && !reset && requestedZoom == null) {
			return;
		}
		pendingCameraGraph = null;
		pendingCameraReset = false;

		Camera camera = getCamera();
		Vector2D position = null;
		float zoom = camera.zoom;
		if (ng != null || reset) {
			position = new Vector2D();
			zoom = 1;
			if (ng != null && ng.cameraPos != null) {
				position = ng.cameraPos.clone();
				zoom = ng.cameraZoom;
			}
		}
		if (requestedZoom != null) {
			zoom = requestedZoom;
		}
		zoom = Math.min(camera.maxZoom, Math.max(camera.minZoom, zoom));

		camera.endPan();
		// Zoom first, and both halves together: any gap between zoom and zoomTarget
		// makes the next tick pull the camera toward the mouse before it settles.
		camera.zoom = zoom;
		if (!camera.isScrollNotZoom()) {
			camera.zoomTarget = zoom;
		}
		if (position != null) {
			camera.teleport(position);
		}
		if (ng != null) {
			ng.cameraPos = position.clone();
			ng.cameraZoom = zoom;
		} else if (requestedZoom != null && mainNodeGraph != null) {
			mainNodeGraph.cameraZoom = zoom;
		}
	}

	/**
	 * Makes {@code ng} the active graph, parking the outgoing graph's view so it
	 * can be restored later and queueing this graph's own view.
	 */
	public void switchTab(NeuGraph ng) {
		if (ng == null || ng == mainNodeGraph) {
			return;
		}
		selectBoxDown = false;
		if (selectionBox != null)
			selectionBox.deselect();
		// A pending request means the camera on screen still belongs to some other
		// graph - saving it would overwrite the outgoing tab's real view.
		if (pendingCameraGraph == null && !pendingCameraReset) {
			saveCameraState(mainNodeGraph);
		}
		if (mainNodeGraph != null && (tabHistory.isEmpty() || tabHistory.peek() != mainNodeGraph)) {
			tabHistory.push(mainNodeGraph);
		}
		ng.forceRenderNodes();
		mainNodeGraph = ng;
		pendingCameraReset = false;
		if (pendingCameraZoom != null) {
			pendingCameraZoom.set(null);
		}
		pendingCameraGraph = ng;
		if (sessionReady) {
			showActiveTabConversation();
			saveCheckTimer = SAVE_CHECK_INTERVAL;
		}
	}

	public void update(float delta) {
		// init() runs inside the superclass constructor, before our own fields exist.
		if (!startupStarted && recentNeuFiles != null) {
			startupStarted = true;
			loadRecentFiles();
			startSession();
		}
		NeoFileExplorerDisplay.ACCENT = neuColor;
		toolMenu.color = Colors.black;
		getCamera().setZoomLimits(.025f, 1f);
		applyPendingCamera();
		getCamera(2).zoom = getCamera(2).zoomTarget = 1f;
		spinner += 4 * delta;
		if (mainNodeGraph != null) {
			mainNodeGraph.update(this, delta);
		}
		addDisplay(dynamicDisplay);
		// A display-list reorder can race a panel added from an AWT dialog.
		ProjectPanelDisplay panel = projectPanel;
		if (panel != null && !panel.isDestroyed()) {
			addDisplay(panel);
		}
		int projectInset = projectPanelInset();
		tabMenu.insetLeft = projectInset;
		showActiveTabConversation();
		// The user's width, short of crowding out the graph on a small window
		int chatWidth = Math.min(aiChatDisplay.getPanelWidth(), Math.max(440, getWidth() - projectInset - 320));
		aiChatDisplay.resize(chatWidth, getHeight() - toolMenu.bounds.getHeight() - tabMenu.bounds.getHeight() - 5);
		aiChatDisplay.placePanel(getWidth() / 2, tabMenu.bounds.position.y + tabMenu.bounds.getHeight(), delta);
		if (agentToggle != null) {
			agentToggle.place(getWidth() / 2f);
		}

		// Update MagicHands (thread-safe)
		synchronized (magicHands) {
			// Remove destroyed hands first
			magicHands.removeIf(hand -> hand.isDestroyed());

			// Update remaining hands
			for (int i = 0; i < magicHands.size(); i++) {
				MagicHand hand = magicHands.get(i);
				if (!hand.isDestroyed()) {
					hand.update(delta);
				}
			}
		}
		editor.visible = false;
		editor.setNeuGraph(mainNodeGraph);
		editor.bounds.position.x = getWidth() / 2 - editor.bounds.getWidth() - 250;
		editor.bounds.position.y = -getHeight() / 2 + 100;
		getCamera().canEdgePan = false;

		// Magic Hand Recorder: pin to the left edge under the menus and feed
		// graph diffs into the recorder while the panel is recording.
		if (magicHandRecorderDisplay != null) {
			int barTop = (int) (tabMenu.bounds.position.y + tabMenu.bounds.getHeight());
			int availH = getHeight() - toolMenu.bounds.getHeight() - tabMenu.bounds.getHeight() - 10;
			int targetW = MAGIC_HAND_RECORDER_PANEL_WIDTH;
			int targetH = Math.max(360, availH);
			magicHandRecorderDisplay.resize(targetW, targetH);
			magicHandRecorderDisplay.bounds.position.x = -getWidth() / 2 + 5 + projectInset;
			magicHandRecorderDisplay.bounds.position.y = barTop;
		}
		if (magicHandRecorder != null) {
			// Always tick - it no-ops when not recording but keeps the
			// snapshot baseline aligned with the active graph.
			if (magicHandRecorder.getNodeGraph() != mainNodeGraph) {
				magicHandRecorder.setNodeGraph(mainNodeGraph);
			}
			magicHandRecorder.tick(delta);
		}
		saveCheckTimer += delta;
		if (saveCheckTimer >= SAVE_CHECK_INTERVAL) {
			saveCheckTimer = 0;
			isUnsaved = mainNodeGraph.isUnsaved();
			checkpoint();
		}
	}

	@Override
	public void onMouseDrag(ButtonType button) {
	}

	public boolean isControlDown(KeyEvent e) {
		if (Settings.isMac()) {
			return e.isMetaDown();
		} else {
			return e.isControlDown();
		}
	}

	@Override
	public void keyPressed(KeyEvent e) {
		super.keyPressed(e);
		// Ctrl+Tab / Ctrl+Shift+Tab and Ctrl+PageDown / PageUp cycle tabs on every platform
		if (e.isControlDown() && !spotlight.isVisible()) {
			if (e.getKeyCode() == KeyEvent.VK_TAB) {
				e.consume();
				tabMenu.selectRelative(e.isShiftDown() ? -1 : 1);
			} else if (e.getKeyCode() == KeyEvent.VK_PAGE_DOWN) {
				e.consume();
				tabMenu.selectRelative(1);
			} else if (e.getKeyCode() == KeyEvent.VK_PAGE_UP) {
				e.consume();
				tabMenu.selectRelative(-1);
			}
		}
		if (e.getKeyCode() == KeyEvent.VK_SPACE && e.isControlDown()) {
			// Open on the commands already loaded, then refresh in the background.
			spotlight.show();
			refreshShortcutsAsync();
		}
		if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
			// openDialog.hide();
			// saveAsDialog.hide();
			spotlight.hide();
			// importDialog.hide();
		}

		if (e.getKeyCode() == KeyEvent.VK_F && isControlDown(e) && e.isShiftDown()) {
			mainNodeGraph.createHistoricRecord(true);
			new Thread(() -> {
				mainNodeGraph.autoArrangeNodes();
			}).start();

		}
	}

	private void handleLeftMouseUp() {
		if (selectBoxDown) {
			selectBoxDown = false;
			selectBoxEnd = selectionBox.getCamera().getWorldMouse();
			updateSelectionBoxBounds();
			selectionBox.select();
			if (selectionBox.bounds.size.area() < 64 * 64) {
				selectionBox.deselect();
			}
		}
	}

	private void updateSelectionBoxBounds() {
		selectionBox.bounds.position.x = Math.min(selectBoxStart.x, selectBoxEnd.x);
		selectionBox.bounds.position.y = Math.min(selectBoxStart.y, selectBoxEnd.y);
		selectionBox.bounds.size = selectBoxEnd.sub(selectBoxStart).abs();
	}

	private final ModalInput modals = new ModalInput(this, display -> display instanceof NeuModal
			|| display instanceof ModelModuleEditor || display instanceof clovis.GuidedTutorialDisplay
			|| (display instanceof clovis.TutorialsDisplay && display.isHovered()));

	@Override
	protected void processKeyEvent(KeyEvent event) {
		if (!modals.consumeRelease(event)) super.processKeyEvent(event);
	}

	@Override
	public void onScroll(int amount, boolean horizontal, boolean control) {
		if (!modals.scroll(amount, horizontal)) super.onScroll(amount, horizontal, control);
	}

	@Override
	public void onMouseUp(ButtonType button) {
		if (modals.mouseUp(button)) return;
		if (button == ButtonType.LEFT) {
			handleLeftMouseUp();
		}
		super.onMouseUp(button);
	}

	@Override
	public void onMouseDown(ButtonType button) {
		if (modals.mouseDown(button)) return;
		// Sample the hover target before dispatching: the click itself can switch tabs
		// or hide/destroy the widget under the cursor, which clears the hover and would
		// otherwise read as a click on empty canvas.
		boolean pressedOnCanvas = Display.getHovered() == null;
		NeuGraph graphAtPress = mainNodeGraph;
		super.onMouseDown(button);
		if (button == ButtonType.RIGHT && pressedOnCanvas) {
			spotlight.show();
		}
		if (button == ButtonType.RIGHT) {
			refreshShortcutsAsync();
		}
		if (button == ButtonType.LEFT && pressedOnCanvas && graphAtPress == mainNodeGraph) {
			selectBoxDown = true;
			selectBoxStart = selectionBox.getCamera().getWorldMouse();
		}
	}

	public void run() {
		mainNodeGraph.setNodeQuickInputs();
		if (mainNodeGraph.graph.validate() == false) {
			ArrayList<Attribute> invalids = mainNodeGraph.graph.findInvalidAttributes();
			getCamera().goTo(
					mainNodeGraph.findParentNode(invalids.get(0)).attrMap.get(invalids.get(0)).port.bounds.getCenter());
		} else {
			mainNodeGraph.execute();
		}
	}

	public void stopGraph() {

		mainNodeGraph.graph.stop();

	}

	public void keyReleased(KeyEvent e) {
		int key = e.getKeyCode();
		switch (key) {
		case KeyEvent.VK_F11:
			// restart program
			window.toggleFullScreen();
			break;

		case KeyEvent.VK_F12:
			window.showOnScreen(window.getScreen() + 1);
			break;
		}
		if (isControlDown(e)) {
			switch (key) {
			case KeyEvent.VK_S:
				if (e.isShiftDown()) {
					saveFileAs();
				} else {
					saveFile();
				}
				break;
			case KeyEvent.VK_B:
				buildGraph();
				break;
			case KeyEvent.VK_K:
				drawPerf = !drawPerf;
				break;
			}
		}
		Display focused = Display.getFocused();
		boolean canvasFocused = focused == null || focused.getCamera() == getCamera();
		if ((canvasFocused || focused == aiChatDisplay) && (key == KeyEvent.VK_F10
				|| key == KeyEvent.VK_I && isControlDown(e))) {
			aiChatDisplay.togglePanel();
			return;
		}
		if (!canvasFocused) {
			return;
		}

		if (isControlDown(e)) {
			handleControlKeyReleased(key, e.isShiftDown());
		}

		if (key == KeyEvent.VK_F1 || isControlDown(e) && key == KeyEvent.VK_ENTER) {
			run();
		}
		if (key == KeyEvent.VK_F3) {
			drawPerf = !drawPerf;
		}
		if (key == KeyEvent.VK_F2 || isControlDown(e) && !e.isShiftDown() && key == KeyEvent.VK_T) {
			Settings.trackpadMode = !Settings.trackpadMode;
		}
		if (key == KeyEvent.VK_F9) {
			antialiasing = !antialiasing;
		}
	}

	private void handleControlKeyReleased(int key, boolean shift) {
		switch (key) {
		case KeyEvent.VK_ESCAPE:
			onWindowClose();
			break;
		case KeyEvent.VK_P:
			System.out.println(mainNodeGraph.graph.toJSON().toString(4));
			break;
		case KeyEvent.VK_R:
			mainNodeGraph.refresh();
			break;
		case KeyEvent.VK_N:
			newFile();
			break;
		case KeyEvent.VK_O:
			openFile();
			break;
		case KeyEvent.VK_Y:
			if (Display.getFocused() == null) {
				mainNodeGraph.redo();
			}
			break;
		case KeyEvent.VK_Z:
			if (Display.getFocused() == null) {
				if (shift) {
					mainNodeGraph.redo();
				} else {
					mainNodeGraph.undo();
				}
			}
			break;
		case KeyEvent.VK_M:
			toggleMagicHandRecorder();
			break;
		case KeyEvent.VK_W:
			if (mainNodeGraph != null && !mainNodeGraph.isBenchmarkWorkspace()) {
				requestCloseTabs(List.of(mainNodeGraph));
			}
			break;
		case KeyEvent.VK_T:
			if (shift) {
				reopenClosedTab();
			}
			break;
		case KeyEvent.VK_1:
		case KeyEvent.VK_2:
		case KeyEvent.VK_3:
		case KeyEvent.VK_4:
		case KeyEvent.VK_5:
		case KeyEvent.VK_6:
		case KeyEvent.VK_7:
		case KeyEvent.VK_8:
			if (!spotlight.isVisible()) {
				tabMenu.selectIndex(key - KeyEvent.VK_1);
			}
			break;
		case KeyEvent.VK_9:
			// 9 is always the last tab, as in browsers
			if (!spotlight.isVisible()) {
				tabMenu.selectIndex(Integer.MAX_VALUE);
			}
			break;
		}
	}

	public void toggleMagicHandRecorder() {
		if (magicHandRecorderDisplay != null) {
			magicHandRecorderDisplay.visible = !magicHandRecorderDisplay.visible;
		}
	}

	private void newFile() {
		createNewFile();
	}

	public void createNewFile() {
		NeuGraph newGraph = new NeuGraph();

		addTab(newGraph);
		// No saved view yet, so this centres the camera the way it always has.
		switchTab(newGraph);
		isUnsaved = false;
	}

	public void createNewFileFromSelection() {
		if (selectionBox.contained.isEmpty()) {
			alert("No nodes selected. Please select nodes before creating a new file from selection.");
			return;
		}

		ArrayList<NeuNode> selectedNodes = new ArrayList<>();
		for (Display display : selectionBox.contained) {
			if (display instanceof NeuNode) {
				selectedNodes.add((NeuNode) display);
			}
		}

		if (selectedNodes.isEmpty()) {
			alert("No nodes selected. Please select nodes before creating a new file from selection.");
			return;
		}

		String defaultName = "module";
		prompt("New Module", "Enter a name for the new module file:", defaultName, 60, (name) -> {
			if (name == null || name.trim().isEmpty()) {
				return;
			}
			try {
				extractSelectionToModule(name.trim(), selectedNodes);
			} catch (Exception e) {
				e.printStackTrace();
				alert("Error creating module from selection: " + e.getMessage());
			}
		});
	}

	private void extractSelectionToModule(String fileName, ArrayList<NeuNode> selectedNodes) throws Exception {
		HashSet<Integer> selectedIds = new HashSet<>();
		Vector2D center = new Vector2D(0, 0);
		for (NeuNode selectedNode : selectedNodes) {
			selectedIds.add(selectedNode.getNode().getID());
			center = center.add(selectedNode.bounds.position);
		}
		center = center.div(new Vector2D(selectedNodes.size(), selectedNodes.size()));

		LinkedHashMap<String, IncomingBoundary> incomingBySource = new LinkedHashMap<>();
		ArrayList<OutgoingBoundary> outgoingBoundaries = new ArrayList<>();
		LinkedHashMap<String, OutgoingBoundary> outgoingBySource = new LinkedHashMap<>();

		for (NeuNode neuNode : selectedNodes) {
			Node node = neuNode.getNode();
			for (Attribute attr : node.getAttributes()) {
				if (attr.isInput() && !isGraphIoAttribute(attr.label)) {
					Attribute connected = attr.getConnected();
					if (connected != null && !selectedIds.contains(connected.parent.getID())) {
						groupIncomingBoundary(incomingBySource, attr, connected);
					}
				}
				if (attr.isOutput() && !isGraphIoAttribute(attr.label)) {
					ArrayList<Attribute> connected = mainNodeGraph.graph.getAllConnected(attr);
					for (Attribute targetAttr : connected) {
						if (!selectedIds.contains(targetAttr.parent.getID())) {
							String key = node.getID() + ":" + attr.label;
							OutgoingBoundary boundary = outgoingBySource.get(key);
							if (boundary == null) {
								boundary = new OutgoingBoundary(attr);
								outgoingBySource.put(key, boundary);
								outgoingBoundaries.add(boundary);
							}
							boundary.externalTargets.add(targetAttr);
						}
					}
				}
			}
		}

		Graph miniGraph = new Graph();
		ArrayList<Integer> oldIds = new ArrayList<>();
		for (NeuNode selectedNode : selectedNodes) {
			Node node = Node.fromJSON(miniGraph, new JSONObject(selectedNode.getSaveString()));
			miniGraph.addNode(node);
			oldIds.add(selectedNode.getNode().getID());
		}

		JSONObject scrambled = miniGraph.scrambleID();
		JSONArray moduleNodes = scrambled.getJSONArray("nodes");
		HashMap<Integer, Integer> oldToNewId = new HashMap<>();
		for (int i = 0; i < oldIds.size(); i++) {
			oldToNewId.put(oldIds.get(i), moduleNodes.getJSONObject(i).getInt("id"));
		}

		Graph moduleGraph = Graph.fromJSON(scrambled);
		JSONObject centeredModule = translateGraph(moduleGraph.toJSON(), new Point(0, 0));
		moduleGraph = Graph.fromJSON(centeredModule);

		HashSet<String> usedLabels = new HashSet<>(Arrays.asList("enabled", "enabled_", "sync", "_sync", "error"));
		int inputIndex = 0;
		for (IncomingBoundary boundary : incomingBySource.values()) {
			Attribute firstTarget = boundary.internalTargets.get(0);
			// A shared input represents the upstream value, regardless of target types.
			String label = boundary.internalTargets.size() == 1 ? firstTarget.label : boundary.externalAttr.label;
			boundary.moduleLabel = uniqueModuleLabel(label, usedLabels);
			ModuleInputNode inputNode = boundary.createInput(moduleGraph, oldToNewId);
			inputNode.properties.put("x", -500);
			inputNode.properties.put("y", inputIndex * 180.0);
			inputIndex++;
		}

		int outputIndex = 0;
		for (OutgoingBoundary boundary : outgoingBoundaries) {
			Node moduleNode = moduleGraph.findNode(oldToNewId.get(boundary.sourceAttr.parent.getID()));
			Attribute moduleInternalAttr = moduleNode.getAttribute(boundary.sourceAttr.label);
			boundary.moduleLabel = uniqueModuleLabel(boundary.sourceAttr.label, usedLabels);
			ModuleOutputNode outputNode = new ModuleOutputNode(moduleGraph, boundary.moduleLabel,
					boundary.sourceAttr.getType());
			outputNode.properties.put("x", 500);
			outputNode.properties.put("y", outputIndex * 180.0);
			moduleGraph.addNode(outputNode);
			outputNode.getAttribute("value").connect(moduleInternalAttr);
			outputIndex++;
		}

		// Inside a project the module belongs to the project's src/, where Spotlight looks.
		NeuProject openProject = currentProject();
		File projectDir = openProject != null ? openProject.srcDir() : NeuFiles.projects();
		String folderLabel = openProject != null ? NeuProject.SRC_DIR : PROJECT_DIR;
		if (!projectDir.exists()) {
			projectDir.mkdirs();
		}
		String sanitizedName = sanitizeModuleFileName(fileName);
		File moduleFile = new File(projectDir, sanitizedName);
		if (moduleFile.exists()) {
			alert("A module named \"" + sanitizedName + "\" already exists in " + folderLabel + "/.");
			return;
		}
		FileUtil.writeToFile(moduleFile, moduleGraph.toJSON().toString(4));

		mainNodeGraph.createHistoricRecord(true);
		JSONObject moduleJson = new JSONObject(FileLoader.loadExternalFile(moduleFile.getAbsolutePath()));
		ModuleNode moduleNode = new ModuleNode(mainNodeGraph.graph, moduleJson);
		moduleNode.properties.put("title", moduleFile.getName());
		moduleNode.properties.put("origin", moduleFile.getAbsolutePath());
		NeuNode replacementNode = new NeuNode(this, mainNodeGraph, center.clone(), moduleNode);

		for (IncomingBoundary boundary : incomingBySource.values()) {
			if (boundary.moduleLabel == null) {
				continue;
			}
			Attribute moduleInputAttr = moduleNode.getAttribute(boundary.moduleLabel);
			if (moduleInputAttr != null) {
				for (Attribute internalTarget : boundary.internalTargets) {
					internalTarget.disconnect();
				}
				moduleInputAttr.connect(boundary.externalAttr);
			}
		}

		for (OutgoingBoundary boundary : outgoingBoundaries) {
			if (boundary.moduleLabel == null) {
				continue;
			}
			Attribute moduleOutputAttr = moduleNode.getAttribute(boundary.moduleLabel);
			if (moduleOutputAttr == null) {
				continue;
			}
			for (Attribute externalTarget : boundary.externalTargets) {
				externalTarget.disconnect();
				externalTarget.connect(moduleOutputAttr);
			}
		}

		ArrayList<Display> toDelete = new ArrayList<>(selectionBox.contained);
		selectionBox.deselect();
		for (Display display : toDelete) {
			if (display instanceof NeuNode) {
				display.destroy();
			}
		}

		selectionBox.contained.add(replacementNode);
		replacementNode.drawSelectionBox = true;
		mainNodeGraph.setNodeQuickInputs();

		String modulePath = openProject != null ? openProject.relativize(moduleFile) : PROJECT_DIR + "/" + sanitizedName;
		spotlight.addModuleCommand(moduleFile.getAbsolutePath(), modulePath.replace(".neu", "").replace("/", " → "));
		alert("Created module \"" + sanitizedName + "\" and replaced " + selectedNodes.size() + " nodes.");
	}

	private static boolean isGraphIoAttribute(String label) {
		return "enabled".equals(label) || "enabled_".equals(label) || "sync".equals(label) || "_sync".equals(label)
				|| "error".equals(label);
	}

	private static String sanitizeModuleFileName(String fileName) {
		String sanitized = fileName.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
		if (!sanitized.toLowerCase().endsWith(".neu")) {
			sanitized += ".neu";
		}
		return sanitized;
	}

	private static String uniqueModuleLabel(String baseLabel, Set<String> usedLabels) {
		String label = baseLabel == null || baseLabel.trim().isEmpty() ? "io" : baseLabel.trim();
		label = label.replaceAll("[^a-zA-Z0-9_]", "_");
		if (label.isEmpty()) {
			label = "io";
		}
		String candidate = label;
		int suffix = 2;
		while (usedLabels.contains(candidate)) {
			candidate = label + "_" + suffix++;
		}
		usedLabels.add(candidate);
		return candidate;
	}

	static void groupIncomingBoundary(Map<String, IncomingBoundary> bySource, Attribute target, Attribute source) {
		String key = source.parent.getID() + ":" + source.label;
		IncomingBoundary boundary = bySource.computeIfAbsent(key, ignored -> new IncomingBoundary(source));
		if (!boundary.internalTargets.contains(target)) {
			boundary.internalTargets.add(target);
		}
	}

	static class IncomingBoundary {
		final ArrayList<Attribute> internalTargets = new ArrayList<>();
		final Attribute externalAttr;
		String moduleLabel;

		IncomingBoundary(Attribute externalAttr) {
			this.externalAttr = externalAttr;
		}

		ModuleInputNode createInput(Graph moduleGraph, Map<Integer, Integer> oldToNewId) {
			ModuleInputNode input = new ModuleInputNode(moduleGraph, moduleLabel, externalAttr.getType());
			moduleGraph.addNode(input);
			for (Attribute target : internalTargets) {
				Node copiedNode = moduleGraph.findNode(oldToNewId.get(target.parent.getID()));
				copiedNode.getAttribute(target.label).connect(input.getAttribute("output"));
			}
			return input;
		}
	}

	private static class OutgoingBoundary {
		final Attribute sourceAttr;
		final ArrayList<Attribute> externalTargets = new ArrayList<>();
		String moduleLabel;

		OutgoingBoundary(Attribute sourceAttr) {
			this.sourceAttr = sourceAttr;
		}
	}

	private void openFile() {
		saveAsDialog.dismiss();
		if (currentProject() != null) {
			openBrowser.setDirectory(currentProject().srcDir());
		}
		openDialog.show();
		openBrowser.takeFocus();
		importDialog.hide();
	}

	public void openFile(File file) {
		File selectedFile = file;

		for (NeuGraph ng : openedGraphs) {
			if (file.equals(ng.file)) {
				// Already open - this is a tab switch, so it has to restore that
				// tab's view rather than leave the camera where it was.
				switchTab(ng);
				return;
			}
		}
		String content = LoomRuntime.readFile(selectedFile.getAbsolutePath());
		NeuGraph newGraph = savedGraph(file, content);
		addTab(newGraph);
		addRecentNeuFile(selectedFile.getAbsolutePath());
		saveRecentFiles();
		switchTab(newGraph);
		isUnsaved = false;
		Console.log("File opened: " + mainNodeGraph.file.getAbsolutePath());

	}

	private NeuGraph savedGraph(File file, String content) {
		NeuGraph graph = new NeuGraph();
		graph.openDocument(this, file, content, false);
		return graph;
	}

	private Stack<NeuGraph> tabHistory;

	public void addTab(NeuGraph ng) {
		tabMenu.addTab(ng, new TabBarDisplay.TabModel() {
			private long unsavedCheckedAt;
			private boolean unsaved;

			@Override
			public String title() {
				return ng.getTabTitle();
			}

			@Override
			public String path() {
				return ng.file == null ? null : ng.file.getAbsolutePath();
			}

			@Override
			public boolean unsaved() {
				// Fingerprinting the graph isn't free, so re-check at most a few times a second
				long now = System.currentTimeMillis();
				if (now - unsavedCheckedAt > 400) {
					unsavedCheckedAt = now;
					unsaved = ng.isUnsaved();
				}
				return unsaved;
			}

			@Override
			public boolean running() {
				return ng.graph != null && ng.graph.isRunning;
			}

			@Override
			public float progress() {
				return ng.graph == null ? 0f : (float) ng.graph.progress;
			}

			@Override
			public boolean agentRunning() {
				return isAgentRunning(ng);
			}

			@Override
			public boolean closable() {
				return !ng.isBenchmarkWorkspace();
			}

			@Override
			public boolean alive() {
				return !ng.isDestroyed();
			}
		});
		openedGraphs.add(ng);

	}

	ArrayList<NeuGraph> openedGraphs;

	/** Re-files openedGraphs to match the order the tabs are now sitting in. */
	private void syncOpenedGraphOrder(List<Object> tabOrder) {
		// Snapshot first: this runs off the render thread while tabs can be opened
		// and closed from the AWT one.
		ArrayList<NeuGraph> open = new ArrayList<NeuGraph>(openedGraphs);
		ArrayList<NeuGraph> ordered = new ArrayList<NeuGraph>();
		for (Object key : tabOrder) {
			if (key instanceof NeuGraph graph && open.contains(graph) && !ordered.contains(graph)) {
				ordered.add(graph);
			}
		}
		// Anything without a tab of its own keeps its place at the end.
		for (NeuGraph graph : open) {
			if (!ordered.contains(graph)) {
				ordered.add(graph);
			}
		}
		openedGraphs.clear();
		openedGraphs.addAll(ordered);
	}

	// Closing tabs. Requests queue up and are settled one at a time, so closing
	// several unsaved tabs asks about each in turn instead of stacking prompts
	// that would all act on whichever graph happened to be active.
	private final java.util.ArrayDeque<NeuGraph> closeQueue = new java.util.ArrayDeque<NeuGraph>();
	/** The tab that closes once its pending save lands; null when no save is in flight. */
	private NeuGraph pendingCloseAfterSave;
	private boolean closePromptOpen;
	/** Saved files of recently closed tabs, most recent first, for Reopen Closed Tab. */
	private final java.util.ArrayDeque<File> closedTabFiles = new java.util.ArrayDeque<File>();

	/** Closes {@code graphs}, asking about unsaved changes in each before it goes. */
	public void requestCloseTabs(List<NeuGraph> graphs) {
		boolean idle;
		synchronized (closeQueue) {
			idle = closeQueue.isEmpty() && pendingCloseAfterSave == null && !closePromptOpen;
			for (NeuGraph graph : graphs) {
				if (graph != null && !closeQueue.contains(graph)) {
					closeQueue.add(graph);
				}
			}
		}
		if (idle) {
			processCloseQueue();
		}
	}

	private void processCloseQueue() {
		while (true) {
			NeuGraph ng;
			int unsavedQueued = 0;
			synchronized (closeQueue) {
				ng = closeQueue.peek();
				if (ng == null) {
					return;
				}
				if (ng.isDestroyed() || !openedGraphs.contains(ng) || ng.isBenchmarkWorkspace()) {
					closeQueue.poll();
					continue;
				}
				if (!ng.isUnsaved()) {
					closeQueue.poll();
				} else {
					for (NeuGraph queued : closeQueue) {
						if (!queued.isDestroyed() && queued.isUnsaved()) {
							unsavedQueued++;
						}
					}
					closePromptOpen = true;
				}
			}
			if (!closePromptOpen) {
				closeTab(ng);
				continue;
			}

			// Show the tab being asked about, then ask
			switchTab(ng);
			String note = unsavedQueued > 1 ? (unsavedQueued - 1) + " more unsaved tab"
					+ (unsavedQueued > 2 ? "s" : "") + " will be asked about next" : null;
			NeuGraph asking = ng;
			UnsavedChangesDisplay.open(this, ng.getTabTitle(),
					ng.file == null ? null : ng.file.getAbsolutePath(), note, choice -> {
						synchronized (closeQueue) {
							closePromptOpen = false;
							if (choice == UnsavedChangesDisplay.Choice.CANCEL) {
								// Cancel stops the whole batch, not just this tab
								closeQueue.clear();
								return;
							}
							closeQueue.remove(asking);
						}
						if (choice == UnsavedChangesDisplay.Choice.SAVE) {
							pendingCloseAfterSave = asking;
							if (mainNodeGraph != asking) {
								switchTab(asking);
							}
							saveFile(); // closes the tab via finishPendingClose once it's on disk
						} else {
							closeTab(asking);
							processCloseQueue();
						}
					});
			return;
		}
	}

	/** Called after {@code saved} is written; closes it if a close was waiting on that save. */
	private void finishPendingClose(NeuGraph saved) {
		if (pendingCloseAfterSave == null || pendingCloseAfterSave != saved) {
			return;
		}
		pendingCloseAfterSave = null;
		closeTab(saved);
		processCloseQueue();
	}

	/** The save a close was waiting on was abandoned, so the tab stays and the batch stops. */
	private void cancelPendingSave() {
		saveAsTarget = null;
		exitPending = false;
		if (pendingCloseAfterSave == null) {
			return;
		}
		pendingCloseAfterSave = null;
		synchronized (closeQueue) {
			closeQueue.clear();
		}
	}

	/** Reopens the most recently closed tab that still has a file on disk. */
	public void reopenClosedTab() {
		File file;
		synchronized (closedTabFiles) {
			file = closedTabFiles.poll();
			while (file != null && !file.isFile()) {
				file = closedTabFiles.poll();
			}
		}
		if (file != null) {
			openFile(file);
		}
	}

	public void closeTab(NeuGraph ng) {
		releaseTabAgent(ng);
		int index = openedGraphs.indexOf(ng);
		openedGraphs.remove(ng);
		tabMenu.removeTab(ng);
		while (tabHistory.contains(ng)) {
			tabHistory.remove(ng);
		}
		if (ng.file != null) {
			synchronized (closedTabFiles) {
				closedTabFiles.remove(ng.file);
				closedTabFiles.push(ng.file);
				while (closedTabFiles.size() > 20) {
					closedTabFiles.removeLast();
				}
			}
		}
		ng.destroy();
		saveCheckTimer = SAVE_CHECK_INTERVAL;
		if (mainNodeGraph != ng) {
			return;
		}
		// Land on the tab used before this one, else its neighbour, else a fresh graph
		NeuGraph next = null;
		while (next == null && !tabHistory.isEmpty()) {
			NeuGraph candidate = tabHistory.pop();
			if (candidate != ng && openedGraphs.contains(candidate) && !candidate.isDestroyed()) {
				next = candidate;
			}
		}
		if (next == null && !openedGraphs.isEmpty()) {
			next = openedGraphs.get(Math.max(0, Math.min(index, openedGraphs.size() - 1)));
		}
		if (next == null) {
			createNewFile();
			return;
		}
		mainNodeGraph = next;
		// The tab we land on gets its own view back, same as a click would.
		pendingCameraReset = false;
		pendingCameraGraph = next;
		if (sessionReady) showActiveTabConversation();
	}

	// ---------------------------------------------------------------------
	// Projects
	// ---------------------------------------------------------------------

	/** The open project, or null when working with loose .neu files. */
	public NeuProject currentProject() {
		ProjectSession session = projectSession;
		return session == null ? null : session.project();
	}

	public ProjectSession projectSession() {
		return projectSession;
	}

	private int projectPanelInset() {
		ProjectPanelDisplay panel = projectPanel;
		return panel == null || panel.isDestroyed() ? 0 : panel.occupiedWidth();
	}

	/**
	 * The editor's chrome around the graph view: menus and tabs on top, the project panel on the left and
	 * the AI chat on the right. A maximized graph window fills what is left.
	 */
	@Override
	public java.awt.Insets getWorkspaceInsets() {
		int top = 0;
		int right = 0;
		try {
			Camera ui = getCamera(1);
			if (tabMenu != null && !tabMenu.isDestroyed()) {
				float bottom = tabMenu.bounds.position.y + tabMenu.bounds.getHeight();
				top = Math.max(0, Math.round((bottom - ui.y) * ui.zoom + getHeight() / 2f));
			}
			AIChatDisplay chat = aiChatDisplay;
			if (chat != null && !chat.isDestroyed() && chat.isEffectivelyVisible()) {
				right = Math.max(0, Math.round(chat.occupiedWidth() * ui.zoom));
			}
		} catch (RuntimeException e) {
			// Menus not built yet: no insets.
		}
		int left = projectPanelInset();
		return new java.awt.Insets(Math.min(top, getHeight() / 2), Math.min(left, getWidth() / 2), 0,
				Math.min(right, getWidth() / 2));
	}

	@Override
	public int maximizedTitleBarRightInset() {
		if (agentToggle == null || agentToggle.isDestroyed() || !agentToggle.isEffectivelyVisible()) {
			return 0;
		}
		return Math.round(agentToggle.bounds.getWidth() * agentToggle.getCamera().zoom);
	}

	public void toggleProjectPanel() {
		ProjectSession session = projectSession;
		ProjectPanelDisplay panel = projectPanel;
		if (session == null) {
			alert("Open or create a project to use the project panel (Project → Open Project…).");
		} else if (panel == null || !panel.isEffectivelyVisible() || !containsDisplay(panel)) {
			attachProjectPanel(session, false);
		} else {
			panel.togglePanel();
		}
	}

	/** Only automatic startup restore should inherit a collapsed panel. */
	private void attachProjectPanel(ProjectSession session, boolean restoreLayout) {
		ProjectPanelDisplay panel = projectPanel;
		if (panel == null || panel.isDestroyed()) {
			JSONObject settings = readSettings();
			panel = new ProjectPanelDisplay(this, getCamera(1), session, projectPanelHost(),
					settings.optInt(PROJECT_PANEL_WIDTH_SETTING, ProjectPanelDisplay.DEFAULT_WIDTH),
					settings.optBoolean(PROJECT_PANEL_VISIBLE_SETTING, true));
			panel.setTabBar(tabMenu);
			projectPanel = panel;
		} else {
			addDisplay(panel);
			panel.setVisible(true);
		}
		if (!restoreLayout) {
			panel.setPanelVisible(true);
		}
	}

	/** Asks for a name and creates a project in Neu's projects folder. */
	public void newProject() {
		prompt("New Project", "Name your project. It is created in " + NeuFiles.projects().getAbsolutePath() + ":", "",
				80, name -> {
					if (name == null || name.isBlank()) {
						return;
					}
					String folderName = name.strip().replaceAll("[\\\\/:*?\"<>|]", "-");
					File dir = new File(NeuFiles.projects(), folderName);
					if (NeuProject.isProject(dir)) {
						confirm("A project named '" + folderName + "' already exists. Open it?", yes -> {
							if (yes) {
								openProject(dir);
							}
						});
						return;
					}
					if (dir.exists()) {
						confirm("The folder '" + folderName + "' already exists. Turn it into a Neu project? "
								+ "Existing files are kept.", yes -> {
									if (yes) {
										createProject(dir, name.strip());
									}
								});
						return;
					}
					createProject(dir, name.strip());
				});
	}

	private void createProject(File dir, String name) {
		NeuProject project;
		try {
			project = NeuProject.create(dir, name);
		} catch (Exception e) {
			alert("Could not create the project\n\n" + e.getMessage());
			return;
		}
		ProjectSession session = activateProject(project, false);
		if (GitService.available() && !new File(dir, ".git").exists()) {
			session.perform("Creating repository…", git -> git.init(true));
		}
	}

	/** Lets the user pick a project folder (any folder can become a project). */
	public void openProjectDialog() {
		File start = currentProject() != null ? currentProject().root().getParentFile() : NeuFiles.projects();
		NeoFileDialogDisplay dialog = createFileDialog("Open Project",
				"Open the project's folder, then press Choose", start, "choose", null, true);
		NeoFileExplorerDisplay explorer = dialog.explorer();
		dialog.destroyOnClose = true;
		explorer.callback = option -> {
			File chosen = explorer.selectionConfirmed ? explorer.getSelectedFile() : null;
			dialog.destroy();
			if (chosen == null) {
				return;
			}
			File dir = chosen.isDirectory() ? chosen : chosen.getParentFile();
			if (NeuProject.isProject(dir)) {
				openProject(dir);
				return;
			}
			File enclosing = NeuProject.findProjectRoot(dir);
			if (enclosing != null) {
				openProject(enclosing);
				return;
			}
			confirm("'" + dir.getName() + "' is not a Neu project yet. Make it one? Neu adds project.json, src/, lib/ "
					+ "and bin/ and keeps your existing files.", yes -> {
						if (yes) {
							createProject(dir, dir.getName());
						}
					});
		};
		dialog.show();
	}

	public void openRecentProject() {
		List<String> names = new ArrayList<String>();
		Map<String, File> byName = new LinkedHashMap<String, File>();
		for (File dir : recentProjects(readSettings())) {
			if (NeuProject.isProject(dir)) {
				String label = dir.getName() + "  (" + dir.getParent() + ")";
				names.add(label);
				byName.put(label, dir);
			}
		}
		if (names.isEmpty()) {
			alert("No recent projects yet. Create one with Project → New Project…");
			return;
		}
		showChooseDialog("Open Recent Project", names.toArray(new String[0]), choice -> {
			if (choice != null && byName.containsKey(choice)) {
				openProject(byName.get(choice));
			}
		});
	}

	/**
	 * Opens {@code dir} as the one active project: shows its panel, scopes
	 * Spotlight to it and opens its main graph. A previously open project is
	 * closed first, together with its saved tabs.
	 */
	public void openProject(File dir) {
		openProject(dir, false);
	}

	private void openProject(File dir, boolean restoreLayout) {
		NeuProject project;
		try {
			project = NeuProject.open(dir);
		} catch (Exception e) {
			alert("Could not open the project\n\n" + e.getMessage());
			return;
		}
		activateProject(project, restoreLayout);
	}

	private ProjectSession activateProject(NeuProject project, boolean restoreLayout) {
		return activateProject(project, restoreLayout, true);
	}

	private ProjectSession activateProject(NeuProject project, boolean restoreLayout, boolean openEntry) {
		ProjectSession session = projectSession;
		boolean alreadyOpen = session != null && session.project().root().equals(project.root());
		if (alreadyOpen) {
			// Keep the session and any edits in its tabs while restoring the panel.
			project = session.project();
		} else {
			closeProject();
			session = new ProjectSession(project);
		}
		attachProjectPanel(session, restoreLayout);
		projectSession = session;
		// Graphs reach the project's static files as res/<file>.
		com.loom.ProjectResources.setRoot(project.resDir().toPath());
		writeSetting(LAST_PROJECT_SETTING, project.root().getAbsolutePath());
		rememberRecentProject(project.root());
		updateWindowTitle();

		// Land on the entry point, replacing a pristine untitled tab
		NeuGraph previous = mainNodeGraph;
		File main = project.mainFile();
		if (openEntry && main.isFile() && (!alreadyOpen || previous == null || !project.contains(previous.file))) {
			try {
				openFile(main);
			} catch (Exception e) {
				alert("Could not open " + project.main() + "\n\n" + e.getMessage());
			}
		}
		if (previous != null && previous != mainNodeGraph && isPristine(previous)) {
			closeTab(previous);
		}
		refreshShortcutsAsync();
		Console.log("Project opened: " + project.root());
		return session;
	}

	/** Closes the project panel and the project's saved tabs; unsaved tabs ask first. */
	public void closeProject() {
		ProjectSession session = projectSession;
		if (session == null) {
			return;
		}
		NeuProject project = session.project();
		ArrayList<NeuGraph> projectTabs = new ArrayList<NeuGraph>();
		for (NeuGraph graph : new ArrayList<NeuGraph>(openedGraphs)) {
			if (graph.file != null && project.contains(graph.file)) {
				projectTabs.add(graph);
			}
		}
		projectSession = null;
		session.close();
		com.loom.ProjectResources.setRoot(null);
		if (projectPanel != null) {
			projectPanel.destroy();
			projectPanel = null;
		}
		if (librariesDisplay != null) {
			librariesDisplay.dispose();
			librariesDisplay = null;
		}
		tabMenu.insetLeft = 0;
		writeSetting(LAST_PROJECT_SETTING, "");
		updateWindowTitle();
		if (!projectTabs.isEmpty()) {
			requestCloseTabs(projectTabs);
		}
		refreshShortcutsAsync();
		Console.log("Project closed: " + project.root());
	}

	private void startSession() {
		JSONObject previous = null;
		try {
			editorSession = EditorSession.open();
			previous = editorSession.previous();
		} catch (IOException e) {
			reportSessionFailure(e);
		}
		if (previous == null || previous.getJSONArray("tabs").isEmpty()) {
			resumeEditing(null);
		} else if (previous.optBoolean("clean")) {
			resumeEditing(previous);
		} else {
			JSONObject saved = previous;
			JSONArray tabs = saved.getJSONArray("tabs");
			String message = "Neu closed unexpectedly. Restore your tabs and unsaved changes? "
					+ "Restoring leaves the files on disk untouched.\n\n"
					+ "Discard deletes the recovery copies. Press Esc to keep them for later.";
			NeuModal.choose(this, "Restore previous session?", message, choice -> {
				if (choice == 1) editorSession.discard(tabs);
				if (choice < 0) {
					try {
						Path folder = editorSession.keepForLater();
						NeuModal.message(this, "Recovery copies kept", "Use File → Open to open the .neu copies in\n" + folder);
					} catch (IOException e) {
						reportSessionFailure(e);
						resumeEditing(saved);
						return;
					}
				}
				resumeEditing(choice == 0 ? saved : null);
			}, "Restore Tabs", "Discard");
		}
	}

	private void resumeEditing(JSONObject saved) {
		if (saved == null) {
			reopenLastProject();
		} else {
			NeuGraph placeholder = mainNodeGraph;
			List<String> problems = new ArrayList<>();
			if (saved.has("project")) {
				try {
					NeuProject project = NeuProject.openReadOnly(new File(saved.getString("project")));
					activateProject(project, true, false);
				} catch (Exception e) {
					problems.add(e.getMessage());
				}
			}
			NeuGraph active = null;
			JSONArray tabs = saved.getJSONArray("tabs");
			for (int i = 0; i < tabs.length(); i++) {
				try {
					NeuGraph restored = editorSession.restoreTab(this, tabs.getJSONObject(i), problems);
					addTab(restored);
					if (active == null || restored.tabId.toString().equals(saved.optString("active"))) active = restored;
				} catch (Exception e) {
					problems.add(e.getMessage());
				}
			}
			if (active != null) {
				switchTab(active);
				if (isPristine(placeholder)) closeTab(placeholder);
			}
			if (!problems.isEmpty()) NeuModal.message(this, "Session recovery", String.join("\n", problems));
		}
		sessionReady = true;
		saveCheckTimer = SAVE_CHECK_INTERVAL;
		tutorialManager.promptIfNeeded();
	}

	private synchronized void checkpoint() {
		if (!sessionReady || editorSession == null) return;
		try {
			writeSession(false);
		} catch (IOException | RuntimeException e) {
			reportSessionFailure(e);
		}
	}

	private void writeSession(boolean clean) throws IOException {
		if (pendingCameraGraph == null && !pendingCameraReset) saveCameraState(mainNodeGraph);
		Map<NeuGraph, AIChatDisplay.Conversation> chats = new IdentityHashMap<>();
		synchronized (tabAgents) {
			tabAgents.forEach((graph, agent) -> chats.put(graph, agent.chat));
		}
		editorSession.checkpoint(currentProject(), new ArrayList<>(openedGraphs), mainNodeGraph, chats, clean);
	}

	private void reportSessionFailure(Exception e) {
		if (reportedSessionFailure) return;
		reportedSessionFailure = true;
		NeuModal.message(this, "Session recovery unavailable", e.getMessage() + "\nPlease save your files manually.");
	}

	private void reopenLastProject() {
		String last = readSetting(LAST_PROJECT_SETTING);
		if (last == null || last.isBlank()) {
			return;
		}
		File dir = new File(last);
		if (NeuProject.isProject(dir)) {
			openProject(dir, true);
		}
	}

	private boolean isPristine(NeuGraph graph) {
		synchronized (tabAgents) {
			TabAgent tab = tabAgents.get(graph);
			if (tab != null && !tab.chat.snapshot().empty()) return false;
		}
		return graph.file == null && !graph.isDestroyed() && graph.graph != null
				&& graph.graph.getNodeList().isEmpty() && !graph.isBenchmarkWorkspace() && !graph.isUnsaved();
	}

	private void updateWindowTitle() {
		if (window == null || window.frame == null) {
			return;
		}
		NeuProject project = currentProject();
		String title = project == null ? NeuDistribution.NAME : project.name() + " — " + NeuDistribution.NAME;
		SwingUtilities.invokeLater(() -> window.frame.setTitle(title));
	}

	private static List<File> recentProjects(JSONObject settings) {
		List<File> dirs = new ArrayList<File>();
		JSONArray recent = settings.optJSONArray(RECENT_PROJECTS_SETTING);
		if (recent != null) {
			for (int i = 0; i < recent.length(); i++) {
				String path = recent.optString(i, "");
				if (!path.isBlank()) {
					dirs.add(new File(path));
				}
			}
		}
		return dirs;
	}

	private void rememberRecentProject(File root) {
		try {
			LoomSettings.edit(settings -> {
				JSONArray updated = new JSONArray().put(root.getAbsolutePath());
				for (File dir : recentProjects(settings)) {
					if (!dir.getAbsoluteFile().equals(root.getAbsoluteFile()) && updated.length() < 12) {
						updated.put(dir.getAbsolutePath());
					}
				}
				settings.put(RECENT_PROJECTS_SETTING, updated);
			});
		} catch (RuntimeException e) {
			e.printStackTrace();
		}
	}

	/** Opens the project's entry graph and runs it. */
	public void runProject() {
		NeuProject project = currentProject();
		if (project == null) {
			run();
			return;
		}
		File main = project.mainFile();
		if (!main.isFile()) {
			alert("The project's entry point " + project.main()
					+ " does not exist. Set another one in Project Settings.");
			return;
		}
		openFile(main);
		run();
	}

	private LibrariesDisplay librariesDisplay;

	/** Opens the Libraries window for the open project: its dependencies and standard library modules. */
	public void showLibraries() {
		ProjectSession session = projectSession;
		if (session == null || currentProject() == null) {
			alert("Libraries belong to projects. Open or create a project first.");
			return;
		}
		if (librariesDisplay != null && !librariesDisplay.isDestroyed() && librariesDisplay.session() != session) {
			librariesDisplay.dispose();
			librariesDisplay = null;
		}
		if (librariesDisplay == null || librariesDisplay.isDestroyed()) {
			librariesDisplay = new LibrariesDisplay(this, session, projectPanelHost());
		}
		librariesDisplay.show();
	}

	public void showProjectSettings(String pageId) {
		if (currentProject() == null) {
			showSettings(pageId);
			return;
		}
		showSettings(pageId == null ? "project.general" : pageId);
	}

	public void saveProjectBuildProfile(BuildProfile profile) throws IOException {
		NeuProject project = requireProject();
		project.setBuildProfile(profile);
		project.save();
	}

	public void saveProjectBuildSettings(BuildSettings settings) throws IOException {
		NeuProject project = requireProject();
		project.setBuildProfile(project.buildProfile().withSettings(settings));
		project.save();
	}

	public void saveProjectContainerSettings(ContainerSettings settings) throws IOException {
		NeuProject project = requireProject();
		project.setContainer(settings);
		project.save();
	}

	public void saveProjectDetails(String name, String version, String description, String main) throws IOException {
		NeuProject project = requireProject();
		project.setName(name);
		project.setVersion(version);
		project.setDescription(description);
		project.setMain(main);
		project.save();
		updateWindowTitle();
		projectSession.refresh();
	}

	private NeuProject requireProject() {
		NeuProject project = currentProject();
		if (project == null) {
			throw new IllegalStateException("No project is open");
		}
		return project;
	}

	/** Opens the build window with the container target selected. */
	public void exportContainerImage() {
		if (currentProject() == null) {
			alert("Container images are built from projects. Open or create a project first.");
			return;
		}
		buildProject(NativeBuildService.BuildTarget.CONTAINER);
	}

	private void buildProject(NativeBuildService.BuildTarget preselect) {
		NeuProject project = currentProject();
		if (applicationBuildRunning.get()) {
			alert("A build is already running.");
			return;
		}
		if (buildDisplay != null && !buildDisplay.isDestroyed()) {
			if (buildDisplay.project() == project) {
				if (preselect != null) {
					buildDisplay.preselect(preselect);
				}
				buildDisplay.show();
				return;
			}
			buildDisplay.destroy();
		}
		buildDisplay = new BuildDisplay(this, project, project.buildProfile(),
				profile -> startProjectBuild(project, profile));
		if (preselect != null) {
			buildDisplay.preselect(preselect);
		}
		buildDisplay.show();
	}

	/** The entry graph as it is now: the open tab's state if it is open, else the file on disk. */
	private String projectEntryGraph(NeuProject project) throws IOException {
		File main = project.mainFile();
		for (NeuGraph graph : new ArrayList<NeuGraph>(openedGraphs)) {
			if (graph.file != null && graph.file.getAbsoluteFile().equals(main.getAbsoluteFile())) {
				return graph.graph.toJSON().toString(4);
			}
		}
		if (!main.isFile()) {
			throw new IOException("The entry point " + project.main() + " does not exist");
		}
		JSONObject document = new JSONObject(Files.readString(main.toPath(), StandardCharsets.UTF_8));
		document.remove(BuildProfile.DOCUMENT_KEY);
		return document.toString(4);
	}

	private void startProjectBuild(NeuProject project, BuildProfile profile) {
		NativeBuildService.BuildRequest request;
		String graphContent;
		try {
			saveProjectBuildProfile(profile);
			request = profile.toBuildRequest(project.name());
			graphContent = projectEntryGraph(project);
		} catch (Exception error) {
			alert("Could not prepare the build: " + error.getMessage());
			return;
		}
		if (!applicationBuildRunning.compareAndSet(false, true)) {
			alert("A build is already running.");
			return;
		}
		var reviewer = NeuGraph.toolScope(project.root(), project.mainFile()).reviewer();
		new Thread(() -> {
			NeoStatusDisplay status = null;
			try {
				String outputName = JarWrapperUtil.sanitizeAppName(request.appName());
				Path bin = project.binDir().toPath().toAbsolutePath().normalize();
				Files.createDirectories(bin);
				status = new NeoStatusDisplay(this, "Building " + project.name());
				buildStatusColumn.add(status);
				status.setLoading(true);
				status.setProgress(0.1f);
				status.setMessage("Creating executable JAR from " + project.main());
				Path jar = bin.resolve(outputName + ".jar");
				// The project's res/ goes inside the JAR, so res/<file> works in every build target.
				GraphRuntimeJarBuilder.build(graphContent, jar, project.resDir().toPath(), profile.models(),
						request.targets(), reviewer, status::setMessage);
				status.setProgress(0.4f);

				boolean container = request.targets().contains(NativeBuildService.BuildTarget.CONTAINER);
				java.util.EnumSet<NativeBuildService.BuildTarget> nativeTargets = java.util.EnumSet
						.copyOf(request.targets());
				nativeTargets.remove(NativeBuildService.BuildTarget.CONTAINER);
				nativeTargets.add(NativeBuildService.BuildTarget.JAR);
				NativeBuildService.BuildRequest nativeRequest = new NativeBuildService.BuildRequest(request.appName(),
						request.icon(), nativeTargets, request.settings());
				NeoStatusDisplay buildStatus = status;
				NativeBuildService.ProgressListener listener = (message, progress) -> {
					if (progress >= 0f) {
						buildStatus.setProgress(container ? progress * 0.6f : progress);
					}
					if (message != null && !message.isBlank()) {
						String compact = message.strip();
						if (compact.length() > 72) {
							compact = compact.substring(0, 69) + "…";
						}
						buildStatus.setMessage(compact);
					}
				};
				NativeBuildService.BuildResult result = NativeBuildService.packageJar(jar, bin, nativeRequest, listener);

				StringBuilder success = new StringBuilder("Built " + project.name() + " " + request.settings().appVersion()
						+ ".\n\nArtifacts:\n");
				for (Path artifact : result.artifacts()) {
					success.append("• ").append(project.relativize(artifact.toFile())).append('\n');
				}
				if (container) {
					ContainerImageBuilder.Result image = ContainerImageBuilder.build(project, jar,
							nativeRequest.settings(), (message, progress) -> {
								if (progress >= 0f) {
									buildStatus.setProgress(progress);
								}
								if (message != null && !message.isBlank()) {
									String compact = message.strip();
									buildStatus.setMessage(compact.length() > 72 ? compact.substring(0, 69) + "…"
											: compact);
								}
							});
					success.append('\n');
					if (image.imageBuilt()) {
						success.append("Container image: ").append(image.imageReference()).append('\n');
						success.append("Run it with: docker run --rm ").append(image.imageReference()).append('\n');
						if (image.archive() != null) {
							success.append("Archive: ").append(project.relativize(image.archive().toFile()))
									.append("  (docker load -i on any machine)\n");
						}
					} else {
						success.append(image.note()).append('\n');
					}
				}
				String message = success.toString();
				SwingUtilities.invokeLater(() -> alert(message));
				status.setProgress(1f);
			} catch (Exception e) {
				e.printStackTrace();
				String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
				SwingUtilities.invokeLater(() -> alert("Build failed: " + message));
			} finally {
				applicationBuildRunning.set(false);
				if (status != null) {
					status.setLoading(false);
					status.destroy();
				}
				ProjectSession session = projectSession;
				if (session != null) {
					session.refresh();
				}
			}
		}, "Neu-Project-Build").start();
	}

	/** Bridges the project panel to the editor. */
	private ProjectPanelDisplay.Host projectPanelHost() {
		Neu neu = this;
		return new ProjectPanelDisplay.Host() {
			@Override
			public void openFile(File file) {
				if (file != null && file.isFile()) {
					neu.openFile(file);
				}
			}

			@Override
			public File activeFile() {
				NeuGraph graph = mainNodeGraph;
				return graph == null ? null : graph.file;
			}

			@Override
			public List<File> unsavedProjectFiles() {
				List<File> files = new ArrayList<File>();
				NeuProject project = currentProject();
				for (NeuGraph graph : new ArrayList<NeuGraph>(openedGraphs)) {
					if (project != null && graph.file != null && project.contains(graph.file) && graph.isUnsaved()) {
						files.add(graph.file);
					}
				}
				return files;
			}

			@Override
			public void saveProjectFiles() {
				NeuProject project = currentProject();
				for (NeuGraph graph : new ArrayList<NeuGraph>(openedGraphs)) {
					if (project != null && graph.file != null && project.contains(graph.file) && graph.isUnsaved()) {
						saveGraph(graph);
					}
				}
			}

			@Override
			public void reloadFromDisk() {
				reloadProjectTabs();
			}

			@Override
			public void runProject() {
				neu.runProject();
			}

			@Override
			public void buildProject() {
				neu.buildGraph();
			}

			@Override
			public void showProjectSettings() {
				neu.showProjectSettings("project.general");
			}

			@Override
			public void showLibraries() {
				neu.showLibraries();
			}

			@Override
			public void closeProject() {
				neu.closeProject();
			}

			@Override
			public void prompt(String title, String message, String initial, Consumer<String> result) {
				neu.prompt(title, message, initial, 200, result::accept);
			}

			@Override
			public void confirm(String title, String message, Consumer<Boolean> result) {
				InteractionDisplay.confirmation(neu, title, message, false, result, null).show();
			}

			@Override
			public void confirmOrCancel(String title, String message, Consumer<Boolean> result) {
				InteractionDisplay.confirmation(neu, title, message, true, result, null).show();
			}

			@Override
			public boolean addResourceNode(File file, String resourcePath) {
				return neu.addResourceNode(file, resourcePath);
			}

			@Override
			public boolean addModuleNode(File file) {
				if (mainNodeGraph == null || mainNodeGraph.graph == null) {
					return false;
				}
				neu.importModuleAt(file, cameras.get(0).getWorldMouse());
				return true;
			}

			@Override
			public boolean trackAgentChatDrag(boolean dragging) {
				AIChatDisplay chat = Neu.aiChatDisplay;
				boolean over = chat != null && !chat.isDestroyed() && chat.isEffectivelyVisible()
						&& chat.getBounds().contains(chat.getCamera().getWorldMouse());
				if (chat != null) {
					chat.setDropHover(dragging && over);
				}
				return over;
			}

			@Override
			public boolean attachToAgentChat(List<File> files) {
				AIChatDisplay chat = Neu.aiChatDisplay;
				return chat != null && chat.attachFiles(files) > 0;
			}

			@Override
			public void alert(String message) {
				neu.alert(message);
			}

			@Override
			public void layoutChanged(int width, boolean visible) {
				writeSetting(PROJECT_PANEL_WIDTH_SETTING, String.valueOf(width));
				writeSetting(PROJECT_PANEL_VISIBLE_SETTING, String.valueOf(visible));
			}

			@Override
			public void fileMoved(File from, File to) {
				Path fromPath = from.toPath().toAbsolutePath().normalize();
				for (NeuGraph graph : new ArrayList<NeuGraph>(openedGraphs)) {
					if (graph.file == null) {
						continue;
					}
					Path path = graph.file.toPath().toAbsolutePath().normalize();
					if (path.startsWith(fromPath)) {
						graph.file = to.toPath().resolve(fromPath.relativize(path)).toFile();
					}
				}
				synchronized (recentNeuFiles) {
					for (int i = 0; i < recentNeuFiles.size(); i++) {
						try {
							Path recent = Path.of(recentNeuFiles.get(i)).toAbsolutePath().normalize();
							if (recent.startsWith(fromPath)) {
								recentNeuFiles.set(i, to.toPath().resolve(fromPath.relativize(recent)).toString());
							}
						} catch (RuntimeException ignored) {
							// Not a usable path; leave it.
						}
					}
				}
				refreshShortcutsAsync();
			}

			@Override
			public void projectGraphsChanged() {
				refreshShortcutsAsync();
			}

			@Override
			public void fileDeleted(File file) {
				Path deleted = file.toPath().toAbsolutePath().normalize();
				for (NeuGraph graph : new ArrayList<NeuGraph>(openedGraphs)) {
					if (graph.file != null && graph.file.toPath().toAbsolutePath().normalize().startsWith(deleted)
							&& !graph.isUnsaved()) {
						closeTab(graph);
					}
				}
				refreshShortcutsAsync();
			}
		};
	}

	/** Writes {@code graph} to its file, the same way Save does for the active tab. */
	private void saveGraph(NeuGraph graph) {
		if (graph.file == null) {
			return;
		}
		for (int i = 0; i < graph.nodes.size(); i++) {
			if (graph.nodes.get(i) instanceof NeuNode node) {
				node.setInputs();
				node.changed = false;
				node.lastObj = null;
			}
		}
		writeGraphDocument(graph);
	}

	/**
	 * After git rewrote files (checkout, pull, discard…), swaps every clean
	 * project tab whose file changed for a fresh copy. Tabs with unsaved edits
	 * are left alone so nothing typed is lost.
	 */
	private void reloadProjectTabs() {
		NeuProject project = currentProject();
		if (project == null) {
			return;
		}
		for (NeuGraph graph : new ArrayList<NeuGraph>(openedGraphs)) {
			if (graph.file == null || !project.contains(graph.file) || graph.isUnsaved() || graph.isDestroyed()) {
				continue;
			}
			try {
				if (!graph.file.isFile()) {
					closeTab(graph);
					continue;
				}
				String disk = Files.readString(graph.file.toPath(), StandardCharsets.UTF_8);
				if (disk.strip().equals(graph.toDocumentJSON().toString(4).strip())) {
					continue;
				}
				NeuGraph fresh = savedGraph(graph.file, disk);
				fresh.cameraPos = graph.cameraPos == null ? null : graph.cameraPos.clone();
				fresh.cameraZoom = graph.cameraZoom;
				boolean active = mainNodeGraph == graph;
				addTab(fresh);
				if (active) {
					switchTab(fresh);
				}
				closeTab(graph);
			} catch (Exception e) {
				Console.log("Could not reload " + graph.file + ": " + e.getMessage());
			}
		}
	}

	/** Opens the build window: for the project when one is open, else for the current graph. */
	public void buildGraph() {
		if (currentProject() != null) {
			buildProject(null);
			return;
		}
		if (mainNodeGraph == null || mainNodeGraph.graph == null) {
			alert("No graph to build. Please create or open a graph first.");
			return;
		}
		if (applicationBuildRunning.get()) {
			alert("A build is already running.");
			return;
		}

		NeuGraph graphBeingBuilt = mainNodeGraph;
		if (buildDisplay != null && !buildDisplay.isDestroyed()) {
			if (buildDisplay.graph() == graphBeingBuilt) {
				buildDisplay.show();
				return;
			}
			buildDisplay.destroy();
		}
		String fileName = (graphBeingBuilt.file != null)
				? graphBeingBuilt.file.getName().replaceFirst("(?i)\\.neu$", "")
				: "untitled";
		buildDisplay = new BuildDisplay(this, graphBeingBuilt, fileName, graphBeingBuilt.getBuildProfile(),
				profile -> startBuild(graphBeingBuilt, profile));
		buildDisplay.show();
	}

	private void startBuild(NeuGraph graphBeingBuilt, BuildProfile profile) {
		String fallbackName = (graphBeingBuilt.file != null)
				? graphBeingBuilt.file.getName().replaceFirst("(?i)\\.neu$", "")
				: "untitled";
		NativeBuildService.BuildRequest request;
		String graphContent;
		try {
			saveBuildProfile(graphBeingBuilt, profile, true);
			request = profile.toBuildRequest(fallbackName);
			graphContent = graphBeingBuilt.graph.toJSON().toString(4);
		} catch (Exception error) {
			alert("Could not save build settings: " + error.getMessage());
			return;
		}
		if (!applicationBuildRunning.compareAndSet(false, true)) {
			alert("A build is already running.");
			return;
		}
		var reviewer = graphBeingBuilt.modelScope().reviewer();
		new Thread(() -> {
			NeoStatusDisplay status = null;
			try {
				String outputName = JarWrapperUtil.sanitizeAppName(request.appName());
				Path buildsDir = NeuFiles.builds().toPath().toAbsolutePath().normalize();
				Files.createDirectories(buildsDir);

				status = new NeoStatusDisplay(this, "Building " + outputName);
				buildStatusColumn.add(status);
				status.setLoading(true);
				status.setProgress(0);
				status.setProgress(0.15f);
				status.setMessage("Creating executable JAR");
				Path jar = buildsDir.resolve(outputName + ".jar");
				GraphRuntimeJarBuilder.build(graphContent, jar, null, profile.models(), request.targets(),
						reviewer, status::setMessage);
				status.setProgress(0.45f);

				NeoStatusDisplay buildStatus = status;
				NativeBuildService.BuildResult result = NativeBuildService.packageJar(jar, buildsDir, request,
						(message, progress) -> {
							if (progress >= 0f) {
								buildStatus.setProgress(progress);
							}
							if (message != null && !message.isBlank()) {
								String compact = message.strip();
								if (compact.length() > 72) {
									compact = compact.substring(0, 69) + "…";
								}
								buildStatus.setMessage(compact);
							}
						});

				StringBuilder success = new StringBuilder("Build completed successfully.\n\nArtifacts:\n");
				for (Path artifact : result.artifacts()) {
					success.append("• ").append(artifact.toAbsolutePath()).append('\n');
				}
				String message = success.toString();
				SwingUtilities.invokeLater(() -> alert(message));
				status.setProgress(1f);

			} catch (Exception e) {
				e.printStackTrace();
				String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
				SwingUtilities.invokeLater(() -> alert("Build failed: " + message));
			} finally {
				applicationBuildRunning.set(false);
				if (status != null) {
					status.setLoading(false);
					status.destroy();
				}
			}
		}, "Neu-Application-Build").start();
	}

	/** Saves all build-window fields in the active .neu document. */
	public void saveBuildProfile(BuildProfile profile, boolean persist) {
		saveBuildProfile(mainNodeGraph, profile, persist);
	}

	/**
	 * Saves advanced packaging fields for the graph the Settings window opened on.
	 */
	public void saveBuildSettings(NeuGraph graph, BuildSettings settings, boolean persist) {
		if (graph == null) {
			throw new IllegalStateException("No active .neu graph is available");
		}
		saveBuildProfile(graph, graph.getBuildProfile().withSettings(settings), persist);
	}

	public void saveBuildProfile(NeuGraph graph, BuildProfile profile, boolean persist) {
		if (graph == null || profile == null) {
			throw new IllegalArgumentException("A graph and build profile are required");
		}
		BuildProfile previous = graph.getBuildProfile();
		if (previous.fingerprint() == profile.fingerprint()) {
			return;
		}
		graph.createHistoricRecord(true);
		graph.setBuildProfile(profile);
		if (graph == mainNodeGraph) {
			isUnsaved = true;
		}
		if (persist && graph.file != null) {
			writeGraphDocument(graph);
			Console.log("Build settings saved in: " + graph.file.getAbsolutePath());
		}
	}

	private void writeGraphDocument(NeuGraph graph) {
		NeuGraph.Revision written = graph.revision();
		String content = graph.toDocumentJSON().toString(4);
		try {
			NeuFiles.writeAtomically(graph.file.toPath(), content);
		} catch (IOException e) {
			throw new IllegalStateException("Could not save " + graph.file.getAbsolutePath() + "\n" + e.getMessage(), e);
		}
		graph.markWritten(written, content);
		saveCheckTimer = SAVE_CHECK_INTERVAL;
		if (graph == mainNodeGraph) {
			isUnsaved = false;
		}
		addRecentNeuFile(graph.file.getAbsolutePath());
		saveRecentFiles();
	}

	/**
	 * Build the current graph into an executable JAR file
	 * 
	 * @param outputName The name for the output executable (without extension)
	 * @param outputDir  The output directory (default: "./builds")
	 */
	public void buildGraphToExecutable(String outputName, String outputDir) throws IOException {
		if (mainNodeGraph == null || mainNodeGraph.graph == null) {
			throw new IOException("No graph is available to build");
		}
		Path outputJarPath = Paths.get(outputDir).resolve(outputName + ".jar");
		GraphRuntimeJarBuilder.build(mainNodeGraph.graph.toJSON().toString(4), outputJarPath, null,
				mainNodeGraph.getBuildProfile().models(), java.util.Set.of(NativeBuildService.BuildTarget.JAR),
				mainNodeGraph.modelScope().reviewer(), Console::log);
		Console.log("Built executable: " + outputJarPath.toAbsolutePath());
	}

	public JSONArray getRecentFiles() {
		JSONArray arr = new JSONArray();
		for (String path : recentNeuFiles) {
			arr.put(path);
		}
		return arr;
	}

	private void loadRecentFiles() {
		try {
			File state = NeuFiles.state();
			if (!state.exists()) {
				return;
			}
			// Parse into a temporary list first to avoid losing in-memory state on errors
			ArrayList<String> loaded = new ArrayList<String>();
			JSONArray arr = new JSONArray(FileUtil.readFileAsString(state.getAbsolutePath()));
			for (int i = 0; i < arr.length(); i++) {
				String path = arr.optString(i, null);
				if (path != null && path.toLowerCase().endsWith(".neu")) {
					loaded.add(path);
				}
			}
			// Only replace the in-memory list after a successful parse
			if (recentNeuFiles != null) {
				recentNeuFiles.clear();
				recentNeuFiles.addAll(loaded);
			}
			trimRecentNeuFiles();
		} catch (Exception e) {
			// Keep existing in-memory list if .state is unreadable/corrupt
			e.printStackTrace();
		}
	}

	private void saveRecentFiles() {
		FileUtil.writeToFile(NeuFiles.state(), getRecentFiles().toString(4));
	}

	private void addRecentNeuFile(String absolutePath) {
		if (absolutePath == null || !absolutePath.toLowerCase().endsWith(".neu")) {
			return;
		}
		// Remove existing occurrence to avoid duplicates, then add to top
		recentNeuFiles.removeIf(p -> p.equalsIgnoreCase(absolutePath));
		// Add to top
		recentNeuFiles.add(0, absolutePath);
		// trimRecentNeuFiles();
	}

	private void trimRecentNeuFiles() {
		final int MAX_RECENTS = 50;
//		while (recentNeuFiles.size() > MAX_RECENTS) {
//			recentNeuFiles.remove(recentNeuFiles.size() - 1);
//		}
	}

	@Override
	public void destroy() {
		sessionReady = false;
		if (editorSession != null) {
			try {
				editorSession.close();
			} catch (IOException e) {
				Console.log(e.getMessage());
			}
		}
		synchronized (tabAgents) {
			for (TabAgent agent : tabAgents.values()) agent.mcp.stop();
		}
		if (mcpAgentService != null) mcpAgentService.shutdown();
		if (updates != null) updates.close();
		ProjectSession session = projectSession;
		if (session != null) {
			session.close();
		}
		super.destroy();
	}

	private boolean exitPending;
	private NeuGraph saveAsTarget;

	/** Keep every tab open until all saves, including the last Save As, have succeeded. */
	@Override
	public void onWindowClose() {
		if (exitPending || closePromptOpen || pendingCloseAfterSave != null || saveAsTarget != null) return;
		List<NeuGraph> dirty = unsavedTabs();
		exitPending = true;
		if (dirty.isEmpty()) {
			finishExit();
			return;
		}
		StringBuilder message = new StringBuilder("Unsaved changes will be lost if you quit without saving.\n");
		for (NeuGraph graph : dirty) {
			message.append("\n• ").append(graph.file == null ? graph.getTabTitle() : graph.file.getAbsolutePath());
		}
		NeuModal.choose(this, "Save changes before quitting?", message.toString(), choice -> {
			if (choice == 0) saveBeforeExit();
			else if (choice == 2) finishExit();
			else exitPending = false;
		}, dirty.size() == 1 ? "Save" : "Save All", "Cancel", "Don't Save");
	}

	private List<NeuGraph> unsavedTabs() {
		List<NeuGraph> dirty = new ArrayList<>();
		for (NeuGraph graph : new ArrayList<>(openedGraphs)) {
			if (graph.isBenchmarkWorkspace() || graph.isDestroyed()) continue;
			graph.setNodeQuickInputs();
			if (graph.isUnsaved()) dirty.add(graph);
		}
		return dirty;
	}

	private void saveBeforeExit() {
		// Recheck after each picker. Edits can arrive from agents in other tabs.
		for (NeuGraph graph : unsavedTabs()) {
			if (graph.file == null) {
				switchTab(graph);
				saveFileAs();
				return;
			}
			if (!trySave(graph, graph.file)) return;
		}
		exitPending = false;
		onWindowClose();
	}

	private synchronized void finishExit() {
		if (sessionReady && editorSession != null) {
			sessionReady = false;
			try {
				writeSession(true);
			} catch (IOException | RuntimeException e) {
				NeuModal.choose(this, "Could not save the session", e.getMessage(), choice -> {
					if (choice == 1) super.onWindowClose();
					else {
						sessionReady = true;
						exitPending = false;
					}
				}, "Cancel", "Quit Anyway");
				return;
			}
		}
		saveRecentFiles();
		super.onWindowClose();
	}

	private boolean trySave(NeuGraph graph, File destination) {
		File previous = graph.file;
		try {
			synchronized (graph) {
				if (destination.equals(previous)) {
					saveGraph(graph);
				} else {
					graph.file = destination;
					Submodules.fileChanged(graph, previous, () -> saveGraph(graph));
				}
			}
			Console.log("File saved: " + graph.file.getAbsolutePath());
			return true;
		} catch (RuntimeException e) {
			graph.file = previous;
			cancelPendingSave();
			NeuModal.message(this, "Could not save " + graph.getTabTitle(), e.getMessage());
			return false;
		}
	}

	private void saveFile() {
		if (saveAsTarget != null || exitPending) return;
		NeuGraph graph = mainNodeGraph;
		if (graph.file == null) saveFileAs();
		else if (trySave(graph, graph.file)) finishPendingClose(graph);
	}

	private void saveFileAs() {
		if (saveAsTarget != null) return;
		saveAsTarget = mainNodeGraph;
		if (currentProject() != null) {
			File start = saveAsTarget.file != null && currentProject().contains(saveAsTarget.file)
					? saveAsTarget.file.getParentFile() : currentProject().srcDir();
			saveAsBrowser.setDirectory(start);
		}
		saveAsBrowser.clearFileNameInput();
		saveAsDialog.show();
	}

	private void saveFileAs(File file) {
		String path = file.getAbsolutePath();
		File destination = new File(path.toLowerCase().endsWith(".neu") ? path : path + ".neu");
		if (destination.exists()) {
			NeuModal.choose(this, "Replace file?", destination.getAbsolutePath(), choice -> {
				if (choice == 0) completeSaveAs(destination);
				else cancelPendingSave();
			}, "Replace", "Cancel");
		} else {
			completeSaveAs(destination);
		}
	}

	private void completeSaveAs(File destination) {
		NeuGraph graph = saveAsTarget;
		if (graph == null || graph.isDestroyed() || !openedGraphs.contains(graph)) {
			cancelPendingSave();
			return;
		}
		for (NeuGraph other : openedGraphs) {
			if (other != graph && destination.equals(other.file)) {
				cancelPendingSave();
				NeuModal.message(this, "File already open", "Choose a different name or close the other tab first.");
				return;
			}
		}
		if (!trySave(graph, destination)) return;
		saveAsTarget = null;
		if (exitPending) saveBeforeExit();
		else if (pendingCloseAfterSave == graph) finishPendingClose(graph);
		else alert("File saved: " + destination);
	}

	// Add this method to mark the file as unsaved when changes are made
	public void markUnsaved() {
		isUnsaved = true;
	}

	/**
	 * Process a natural language command through the AI agent
	 */
	public void processAICommand(String command, Consumer<String> callback) {

		callback.accept("AI Agent not available");
	}

	public SelectionBoxDisplay getSelectionBox() {
		return selectionBox;
	}

	/**
	 * Update all MagicHand instances with the selection box reference
	 */
	public void updateMagicHandsWithSelectionBox() {
		if (magicHands != null) {
			for (MagicHand magicHand : magicHands) {
				magicHand.setSelectionBox(selectionBox);
			}
		}
	}

	/**
	 * Add a MagicHand and ensure it has the selection box reference
	 */
	public void addMagicHand(MagicHand magicHand) {
		if (magicHand == null)
			return;
		ArrayList<MagicHand> activeHands = magicHands;
		if (activeHands == null) {
			synchronized (this) {
				if (magicHands == null)
					magicHands = new ArrayList<>();
				activeHands = magicHands;
			}
		}
		synchronized (activeHands) {
			activeHands.add(magicHand);
		}

		// Ensure the MagicHand has the selection box reference
		if (selectionBox != null) {
			magicHand.setSelectionBox(selectionBox);
		}
	}
}
