package com.neoloom.gui;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.management.OperatingSystemMXBean;

/**
 * Samples machine-wide CPU, GPU and RAM usage on a daemon thread, because the GPU
 * and macOS RAM figures come from short-lived system tools. Usage values are 0-1
 * fractions, or {@link #UNAVAILABLE} when this machine can't report them.
 */
final class SystemUsageSampler {
	static final float UNAVAILABLE = -1f;

	private static final long INTERVAL_MILLIS = 1500;
	private static final long COMMAND_TIMEOUT_SECONDS = 3;
	private static final float BYTES_PER_GIGABYTE = 1024f * 1024f * 1024f;
	private static final Pattern IOREG_DEVICE_UTILIZATION = Pattern.compile("\"Device Utilization %\"\\s*=\\s*(\\d+)");
	private static final Pattern VM_STAT_PAGE_SIZE = Pattern.compile("page size of (\\d+) bytes");

	private final String osName = System.getProperty("os.name", "").toLowerCase();
	private final boolean mac = osName.contains("mac");
	private final boolean linux = osName.contains("linux");
	private final OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
	private boolean nvidiaSmiMissing;

	volatile float cpu = UNAVAILABLE;
	volatile float gpu = UNAVAILABLE;
	volatile float ram = UNAVAILABLE;
	/** RAM still available, in the same 1024-based gigabytes macOS and Windows report. */
	volatile float ramGigabytesLeft = UNAVAILABLE;

	void start() {
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(task -> {
			Thread thread = new Thread(task, "system-usage-sampler");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(this::sample, 0, INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
	}

	private void sample() {
		// A throw would silently cancel the schedule, so each metric fails on its own
		try {
			cpu = sampleCpu();
		} catch (Exception e) {
			cpu = UNAVAILABLE;
		}
		try {
			ram = sampleRam();
		} catch (Exception e) {
			ram = UNAVAILABLE;
		}
		ramGigabytesLeft = ram == UNAVAILABLE ? UNAVAILABLE : (1f - ram) * os.getTotalMemorySize() / BYTES_PER_GIGABYTE;
		try {
			gpu = sampleGpu();
		} catch (Exception e) {
			gpu = UNAVAILABLE;
		}
	}

	private float sampleCpu() {
		double load = os.getCpuLoad();
		return load < 0 || Double.isNaN(load) ? UNAVAILABLE : clamp((float) load);
	}

	private float sampleRam() throws IOException, InterruptedException {
		if (mac) {
			// The JVM's free figure ignores reclaimable file cache and reads near 100%
			return parseVmStat(run("/usr/bin/vm_stat"), os.getTotalMemorySize());
		}
		if (linux) {
			float usage = parseMeminfo(Files.readString(Path.of("/proc/meminfo")));
			if (usage != UNAVAILABLE) {
				return usage;
			}
		}
		long total = os.getTotalMemorySize();
		return total <= 0 ? UNAVAILABLE : clamp(1f - (float) os.getFreeMemorySize() / total);
	}

	private float sampleGpu() throws IOException, InterruptedException {
		if (mac) {
			return parseIoreg(run("/usr/sbin/ioreg", "-r", "-d", "1", "-c", "IOAccelerator"));
		}
		float usage = sampleNvidia();
		return usage == UNAVAILABLE && linux ? sampleDrmBusyPercent() : usage;
	}

	private float sampleNvidia() throws InterruptedException {
		if (nvidiaSmiMissing) {
			return UNAVAILABLE;
		}
		try {
			return parseNvidiaSmi(run("nvidia-smi", "--query-gpu=utilization.gpu", "--format=csv,noheader,nounits"));
		} catch (IOException e) {
			nvidiaSmiMissing = true;
			return UNAVAILABLE;
		}
	}

	/** AMD and Intel drivers on Linux publish utilization through sysfs. */
	private float sampleDrmBusyPercent() throws IOException {
		float busiest = UNAVAILABLE;
		try (DirectoryStream<Path> cards = Files.newDirectoryStream(Path.of("/sys/class/drm"), "card*")) {
			for (Path card : cards) {
				Path busy = card.resolve("device/gpu_busy_percent");
				if (Files.isReadable(busy)) {
					busiest = Math.max(busiest, clamp(Float.parseFloat(Files.readString(busy).trim()) / 100f));
				}
			}
		}
		return busiest;
	}

	private static String run(String... command) throws IOException, InterruptedException {
		Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
		// Killing a hung tool also ends the read below
		process.onExit().orTimeout(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS).exceptionally(timeout -> {
			process.destroyForcibly();
			return process;
		});
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		return process.waitFor() == 0 ? output : "";
	}

	/** Takes the busiest accelerator, since idle ones would mask a working GPU. */
	static float parseIoreg(String output) {
		float busiest = UNAVAILABLE;
		Matcher matcher = IOREG_DEVICE_UTILIZATION.matcher(output);
		while (matcher.find()) {
			busiest = Math.max(busiest, clamp(Integer.parseInt(matcher.group(1)) / 100f));
		}
		return busiest;
	}

	static float parseNvidiaSmi(String output) {
		float busiest = UNAVAILABLE;
		for (String line : output.split("\\R")) {
			try {
				busiest = Math.max(busiest, clamp(Float.parseFloat(line.trim()) / 100f));
			} catch (NumberFormatException ignored) {
				// Cards that can't report print "[N/A]"
			}
		}
		return busiest;
	}

	/** Counts active, wired and compressed pages, close to Activity Monitor's "Memory Used". */
	static float parseVmStat(String output, long totalBytes) {
		Matcher pageSize = VM_STAT_PAGE_SIZE.matcher(output);
		if (totalBytes <= 0 || !pageSize.find()) {
			return UNAVAILABLE;
		}
		long active = vmStatPages(output, "Pages active");
		long wired = vmStatPages(output, "Pages wired down");
		long compressed = vmStatPages(output, "Pages occupied by compressor");
		if (active < 0 || wired < 0 || compressed < 0) {
			return UNAVAILABLE;
		}
		return clamp((float) ((active + wired + compressed) * Long.parseLong(pageSize.group(1))) / totalBytes);
	}

	private static long vmStatPages(String output, String label) {
		Matcher matcher = Pattern.compile("(?m)^" + Pattern.quote(label) + ":\\s+(\\d+)\\.").matcher(output);
		return matcher.find() ? Long.parseLong(matcher.group(1)) : -1;
	}

	static float parseMeminfo(String output) {
		long total = meminfoKilobytes(output, "MemTotal");
		long available = meminfoKilobytes(output, "MemAvailable");
		return total <= 0 || available < 0 ? UNAVAILABLE : clamp(1f - (float) available / total);
	}

	private static long meminfoKilobytes(String output, String label) {
		Matcher matcher = Pattern.compile("(?m)^" + label + ":\\s+(\\d+) kB").matcher(output);
		return matcher.find() ? Long.parseLong(matcher.group(1)) : -1;
	}

	private static float clamp(float fraction) {
		return Math.max(0f, Math.min(1f, fraction));
	}
}
