package com.loom.localmodels;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.management.OperatingSystemMXBean;

/**
 * What this computer has for models right now.
 *
 * @param ramTotalBytes     installed memory
 * @param ramAvailableBytes memory that could be handed out without swapping, or -1 when unknown
 * @param gpuTotalBytes     memory on dedicated GPUs; 0 when there are none or none can be read
 * @param gpuFreeBytes      unused memory on those GPUs
 * @param unified           the GPU shares system memory, as on Apple Silicon
 * @param gpuName           the dedicated GPU, or empty
 */
public record MemoryStatus(long ramTotalBytes, long ramAvailableBytes, long gpuTotalBytes, long gpuFreeBytes,
		boolean unified, String gpuName) {
	private static final long COMMAND_TIMEOUT_SECONDS = 3;
	private static final long MIB = 1024L * 1024L;
	private static final Pattern VM_STAT_PAGE_SIZE = Pattern.compile("page size of (\\d+) bytes");
	private static final Pattern MEMINFO_AVAILABLE = Pattern.compile("(?m)^MemAvailable:\\s+(\\d+) kB");

	private static volatile boolean nvidiaSmiMissing;

	/** Free space across every kind of memory a model can use, or -1 when unknown. */
	public long freeBytes() {
		return ramAvailableBytes < 0 ? -1 : ramAvailableBytes + gpuFreeBytes;
	}

	public long totalBytes() {
		return ramTotalBytes + gpuTotalBytes;
	}

	public static MemoryStatus sample() {
		OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
		String osName = System.getProperty("os.name", "").toLowerCase();
		boolean mac = osName.contains("mac");
		boolean linux = osName.contains("linux");
		long total = os.getTotalMemorySize();
		long available = linux ? linuxAvailable(os) : mac ? macAvailable(os, total) : os.getFreeMemorySize();

		boolean unified = mac && System.getProperty("os.arch", "").contains("aarch64");
		Gpu gpu = unified || mac ? Gpu.NONE : sampleGpu(linux);
		return new MemoryStatus(total, available, gpu.total(), gpu.free(), unified, gpu.name());
	}

	record Gpu(long total, long free, String name) {
		static final Gpu NONE = new Gpu(0, 0, "");
	}

	private static long macAvailable(OperatingSystemMXBean os, long total) {
		try {
			long available = parseVmStat(run("/usr/bin/vm_stat"), total);
			return available >= 0 ? available : os.getFreeMemorySize();
		} catch (IOException | InterruptedException e) {
			return os.getFreeMemorySize();
		}
	}

	private static long linuxAvailable(OperatingSystemMXBean os) {
		try {
			long available = parseMeminfo(Files.readString(Path.of("/proc/meminfo")));
			return available >= 0 ? available : os.getFreeMemorySize();
		} catch (IOException e) {
			return os.getFreeMemorySize();
		}
	}

	private static Gpu sampleGpu(boolean linux) {
		Gpu nvidia = sampleNvidia();
		return nvidia.total() == 0 && linux ? sampleDrm() : nvidia;
	}

	private static Gpu sampleNvidia() {
		if (nvidiaSmiMissing) {
			return Gpu.NONE;
		}
		try {
			return parseNvidiaSmi(run("nvidia-smi", "--query-gpu=memory.total,memory.free,name",
					"--format=csv,noheader,nounits"));
		} catch (IOException e) {
			nvidiaSmiMissing = true;
			return Gpu.NONE;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return Gpu.NONE;
		}
	}

	/** AMD drivers on Linux publish VRAM through sysfs. */
	private static Gpu sampleDrm() {
		long total = 0;
		long used = 0;
		try (DirectoryStream<Path> cards = Files.newDirectoryStream(Path.of("/sys/class/drm"), "card*")) {
			for (Path card : cards) {
				Path totalFile = card.resolve("device/mem_info_vram_total");
				Path usedFile = card.resolve("device/mem_info_vram_used");
				if (Files.isReadable(totalFile) && Files.isReadable(usedFile)) {
					total += Long.parseLong(Files.readString(totalFile).trim());
					used += Long.parseLong(Files.readString(usedFile).trim());
				}
			}
		} catch (IOException | NumberFormatException | SecurityException e) {
			return Gpu.NONE;
		}
		return total == 0 ? Gpu.NONE : new Gpu(total, Math.max(0, total - used), "GPU");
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

	/**
	 * Everything but app, wired and compressed memory, matching what Activity Monitor
	 * calls used. The rest is file cache, which macOS gives up on demand.
	 */
	static long parseVmStat(String output, long totalBytes) {
		Matcher pageSize = VM_STAT_PAGE_SIZE.matcher(output);
		if (totalBytes <= 0 || !pageSize.find()) {
			return -1;
		}
		long anonymous = vmStatPages(output, "Anonymous pages");
		long purgeable = Math.max(0, vmStatPages(output, "Pages purgeable"));
		long wired = vmStatPages(output, "Pages wired down");
		long compressed = vmStatPages(output, "Pages occupied by compressor");
		if (anonymous < 0 || wired < 0 || compressed < 0) {
			return -1;
		}
		long used = (anonymous - purgeable + wired + compressed) * Long.parseLong(pageSize.group(1));
		return Math.max(0, totalBytes - used);
	}

	private static long vmStatPages(String output, String label) {
		Matcher matcher = Pattern.compile("(?m)^" + Pattern.quote(label) + ":\\s+(\\d+)\\.").matcher(output);
		return matcher.find() ? Long.parseLong(matcher.group(1)) : -1;
	}

	static long parseMeminfo(String output) {
		Matcher matcher = MEMINFO_AVAILABLE.matcher(output);
		return matcher.find() ? Long.parseLong(matcher.group(1)) * 1024 : -1;
	}

	/** Adds up every card, since servers split large models across them. */
	static Gpu parseNvidiaSmi(String output) {
		long total = 0;
		long free = 0;
		String name = "";
		for (String line : output.split("\\R")) {
			String[] fields = line.split(",", 3);
			if (fields.length < 3) {
				continue;
			}
			try {
				long cardTotal = Long.parseLong(fields[0].trim()) * MIB;
				long cardFree = Long.parseLong(fields[1].trim()) * MIB;
				total += cardTotal;
				free += cardFree;
				name = name.isEmpty() ? fields[2].trim() : name;
			} catch (NumberFormatException ignored) {
				// Cards that can't report print "[N/A]"
			}
		}
		return new Gpu(total, free, name);
	}
}
