package com.loom.graph.nodes;

import java.lang.management.ManagementFactory;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.sun.management.OperatingSystemMXBean;

public class SystemInfoNode extends BaseMacroNode {
    {
        nodeDescription = "Returns operating-system name/version/architecture, Java version, processor count, and formatted total/free physical memory using JVM management APIs.";
    }

    public SystemInfoNode(Graph graph) {
        super(graph);
        
        // Create individual attributes for each system information item
        addAttribute(new Attribute(this, String.class, "osName", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, String.class, "osVersion", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, String.class, "osArchitecture", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, String.class, "javaVersion", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, Integer.class, "availableProcessors", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, String.class, "totalPhysicalMemory", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, String.class, "freePhysicalMemory", IOState.OUTPUT, true));
    }

    @Override
    public void execute() {
        try {
            OperatingSystemMXBean osBean = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);

            // Set values using getAttribute()
            getAttribute("osName").setValue(System.getProperty("os.name"));
            getAttribute("osVersion").setValue(System.getProperty("os.version"));
            getAttribute("osArchitecture").setValue(System.getProperty("os.arch"));
            getAttribute("javaVersion").setValue(System.getProperty("java.version"));
            getAttribute("availableProcessors").setValue(osBean.getAvailableProcessors());
            getAttribute("totalPhysicalMemory").setValue(formatBytes(osBean.getTotalPhysicalMemorySize()));
            getAttribute("freePhysicalMemory").setValue(formatBytes(osBean.getFreePhysicalMemorySize()));

            setResult(true, "System information gathered successfully");
        } catch (Exception e) {
            setResult(false, "Failed to gather system information: " + e.getMessage());
        }
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        int exp = (int) (Math.log(bytes) / Math.log(1024));
        String pre = "KMGTPE".charAt(exp-1) + "";
        return String.format("%.1f %sB", bytes / Math.pow(1024, exp), pre);
    }
}