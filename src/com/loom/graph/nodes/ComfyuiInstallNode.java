package com.loom.graph.nodes;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import com.loom.Constants;
import com.loom.comfyui.ComfyuiDesktopUtil;
import com.loom.comfyui.ComfyuiDesktopUtil.CommandResult;
import com.loom.comfyui.ComfyuiDesktopUtil.InstallInfo;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class ComfyuiInstallNode extends BaseMacroNode {
    {
        nodeDescription = "Detects an existing ComfyUI Desktop installation or downloads and runs its installer on Windows, optionally launching it afterward. Returns installation, custom-node, model, Python, and executable paths with status.";
    }

	private static final long DEFAULT_TIMEOUT_SECONDS = 60L * 60L;

	public ComfyuiInstallNode(Graph graph) {
		super(graph);
		category = Constants.CATAGORY_COMFYUI;
		async = true;

		addAttribute(new Attribute(this, String.class, "installDirectoryHint", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "installerUrl", IOState.INPUT, false));
		addAttribute(new Attribute(this, String.class, "installerPath", IOState.INPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "launchDesktopAfterInstall", IOState.INPUT, false));
		addAttribute(new Attribute(this, Long.class, "timeoutSeconds", IOState.INPUT, false));

		addAttribute(new Attribute(this, String.class, "installDirectory", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "customNodesDirectory", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "modelsDirectory", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "pythonExecutable", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "desktopExecutable", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "resolvedInstallerPath", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "installerOutput", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, Boolean.class, "alreadyInstalled", IOState.OUTPUT, false));

		getAttribute("installerUrl").setValue(ComfyuiDesktopUtil.DEFAULT_WINDOWS_INSTALLER_URL);
		getAttribute("launchDesktopAfterInstall").setValue(true);
		getAttribute("timeoutSeconds").setValue(DEFAULT_TIMEOUT_SECONDS);
	}

	@Override
	public void execute() {
		try {
			File preferredDirectory = toFile(getAttributeValueAs("installDirectoryHint", String.class));
			InstallInfo existingInstall = ComfyuiDesktopUtil.detectInstall(preferredDirectory);
			if (existingInstall != null) {
				applyInstallInfo(existingInstall, true);
				setAttribute("status", "ComfyUI Desktop is already installed.");
				setResult(true, buildSuccessMessage(existingInstall, true));
				return;
			}

			if (isWindows() == false) {
				setAttribute("status", "ComfyUI Desktop installer is only supported on Windows.");
				setResult(false, "ComfyUI Desktop installer is only supported on Windows.");
				return;
			}

			long timeoutSeconds = getTimeoutSeconds();
			File installerFile = resolveInstallerFile();
			setAttribute("installerPath", installerFile.getAbsolutePath());
			setAttribute("resolvedInstallerPath", installerFile.getAbsolutePath());

			if (installerFile.exists() == false || installerFile.length() == 0L) {
				setAttribute("status", "Downloading ComfyUI Desktop installer...");
				ComfyuiDesktopUtil.downloadFile(getAttributeValueAs("installerUrl", String.class), installerFile,
						(downloadedBytes, totalBytes) -> {
							if (totalBytes > 0) {
								long percent = Math.min(100L, Math.round((downloadedBytes * 100.0) / totalBytes));
								setAttribute("status", "Downloading ComfyUI Desktop installer... " + percent + "%");
							} else {
								setAttribute("status",
										"Downloading ComfyUI Desktop installer... " + formatBytes(downloadedBytes));
							}
						});
			} else {
				setAttribute("status", "Using existing ComfyUI Desktop installer.");
			}

			setAttribute("status", "Running ComfyUI Desktop installer...");
			CommandResult installResult = ComfyuiDesktopUtil.executeCommand(List.of(installerFile.getAbsolutePath()),
					installerFile.getParentFile(), timeoutSeconds, true, null, null);
			setAttribute("installerOutput", installResult.stdout);

			InstallInfo afterInstaller = ComfyuiDesktopUtil.detectInstall(preferredDirectory);
			if (afterInstaller != null) {
				applyInstallInfo(afterInstaller, false);
				setAttribute("status", "ComfyUI Desktop installation detected.");
				setResult(true, buildSuccessMessage(afterInstaller, false));
				return;
			}

			if (Boolean.TRUE.equals(getAttributeValueAs("launchDesktopAfterInstall", Boolean.class))) {
				File desktopExecutable = ComfyuiDesktopUtil.detectDesktopExecutable();
				if (desktopExecutable != null) {
					setAttribute("desktopExecutable", desktopExecutable.getAbsolutePath());
					setAttribute("status", "Launching ComfyUI Desktop and waiting for first-run setup to finish...");
					ComfyuiDesktopUtil.startDetached(List.of(desktopExecutable.getAbsolutePath()),
							desktopExecutable.getParentFile());

					InstallInfo afterLaunch = ComfyuiDesktopUtil.waitForInstall(timeoutSeconds, 2000L, preferredDirectory);
					if (afterLaunch != null) {
						applyInstallInfo(afterLaunch, false);
						setAttribute("status", "ComfyUI Desktop installation detected.");
						setResult(true, buildSuccessMessage(afterLaunch, false));
						return;
					}
				}
			}

			if (installResult.timedOut) {
				setAttribute("status", "Installer timed out before ComfyUI finished initialization.");
				setResult(false, "ComfyUI Desktop installer timed out before an install directory could be detected.");
				return;
			}

			if (installResult.exitCode != 0) {
				setAttribute("status", "Installer exited before ComfyUI initialization was detected.");
				setResult(false, "ComfyUI Desktop installer exited with code " + installResult.exitCode
						+ ". No ComfyUI install directory could be detected.");
				return;
			}

			setAttribute("status", "Installer completed, but no ComfyUI content directory was detected yet.");
			setResult(false,
					"ComfyUI Desktop installer completed, but the models/custom_nodes install directory is not initialized yet. Open ComfyUI Desktop, finish the first-run setup, then run this node again.");
		} catch (Exception e) {
			setAttribute("status", "Failed to install ComfyUI Desktop.");
			setResult(false, "Failed to install ComfyUI Desktop: " + e.getMessage());
			e.printStackTrace();
		}
	}

	private void applyInstallInfo(InstallInfo installInfo, boolean alreadyInstalled) {
		setAttribute("installDirectory", installInfo.installDirectory.getAbsolutePath());
		setAttribute("customNodesDirectory", installInfo.customNodesDirectory.getAbsolutePath());
		setAttribute("modelsDirectory", installInfo.modelsDirectory.getAbsolutePath());
		setAttribute("pythonExecutable",
				installInfo.pythonExecutable != null ? installInfo.pythonExecutable.getAbsolutePath() : "");
		setAttribute("desktopExecutable",
				installInfo.desktopExecutable != null ? installInfo.desktopExecutable.getAbsolutePath() : "");
		setAttribute("alreadyInstalled", alreadyInstalled);
	}

	private String buildSuccessMessage(InstallInfo installInfo, boolean alreadyInstalled) {
		List<String> lines = new ArrayList<>();
		lines.add(alreadyInstalled ? "ComfyUI Desktop is already installed." : "ComfyUI Desktop installation found.");
		lines.add("Install directory: " + installInfo.installDirectory.getAbsolutePath());
		lines.add("Custom nodes: " + installInfo.customNodesDirectory.getAbsolutePath());
		lines.add("Models: " + installInfo.modelsDirectory.getAbsolutePath());
		if (installInfo.pythonExecutable != null) {
			lines.add("Python: " + installInfo.pythonExecutable.getAbsolutePath());
		}
		return String.join("\n", lines);
	}

	private File resolveInstallerFile() {
		String configuredPath = getAttributeValueAs("installerPath", String.class);
		if (configuredPath != null && configuredPath.isBlank() == false) {
			return new File(configuredPath.trim()).getAbsoluteFile();
		}

		File cacheDirectory = new File(System.getProperty("java.io.tmpdir"), "loom-comfyui-installer");
		cacheDirectory.mkdirs();
		return new File(cacheDirectory, "ComfyUI_Desktop_Setup.exe").getAbsoluteFile();
	}

	private File toFile(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		return new File(value.trim());
	}

	private long getTimeoutSeconds() {
		Long timeoutSeconds = getAttributeValueAs("timeoutSeconds", Long.class);
		return timeoutSeconds != null && timeoutSeconds > 0 ? timeoutSeconds : DEFAULT_TIMEOUT_SECONDS;
	}

	private boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase().contains("win");
	}

	private String formatBytes(long bytes) {
		if (bytes < 1024) {
			return bytes + " B";
		}
		if (bytes < 1024 * 1024) {
			return String.format("%.2f KB", bytes / 1024.0);
		}
		if (bytes < 1024L * 1024L * 1024L) {
			return String.format("%.2f MB", bytes / (1024.0 * 1024.0));
		}
		return String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
	}
}
