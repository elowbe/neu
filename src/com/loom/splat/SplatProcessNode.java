package com.loom.splat;

import com.loom.graph.*;
import com.loom.splat.SplatTools;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Shared lifecycle for long-running local reconstruction tools. */
public abstract class SplatProcessNode extends Node {
    {
        nodeDescription = "Base for external Gaussian-splat pipeline actions, providing input/output helpers, timeout and cancellation handling, per-run directories/logs, and shared success/status/error reporting around subclass perform().";
    }

    protected BooleanSupplier cancelled = () -> Thread.currentThread().isInterrupted();
    protected Path runDirectory, log;
    protected SplatProcessNode(Graph graph) {
        super(graph);
        category = "GAUSSIAN SPLATTING";
        async = true;
        input("output-directory", String.class, "");
        input("timeout-seconds", Number.class, 86400);
        output("success", Boolean.class);
        output("error", String.class);
        output("log-path", String.class);
        output("status", String.class);
    }
    protected void input(String name, Class<?> type, Object value) {
        addAttribute(new Attribute(this, type, name, IOState.INPUT, false));
        if (value != null) setAttributeValue(name, value);
    }
    protected void output(String name, Class<?> type) { addAttribute(new Attribute(this, type, name, IOState.OUTPUT, false)); }
    protected String text(String name) { Object value = getAttribute(name).getValue(); return value == null ? "" : value.toString().trim(); }
    protected int integer(String name, int min, int max) {
        Number value = getAttributeValueAs(name, Number.class);
        if (value == null || !Double.isFinite(value.doubleValue()) || value.doubleValue() < min || value.doubleValue() > max
                || value.doubleValue() != value.intValue()) throw new IllegalArgumentException(name + " must be an integer from " + min + " to " + max);
        return value.intValue();
    }
    @Override public final void execute() {
        for (Attribute attr : getAttributes()) if (!attr.isInput() && !attr.label.equals("_sync") && !attr.label.equals("enabled_")) attr.setValue(null);
        setAttributeValue("success", false);
        setAttributeValue("error", "");
        boolean running = getGraph().isRunning;
        cancelled = () -> running && !getGraph().isRunning;
        try {
            integer("timeout-seconds", 1, 604800);
            perform();
            SplatTools.checkCancelled(cancelled);
            setAttributeValue("success", true);
            setAttributeValue("status", "Complete");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            setAttributeValue("error", "Operation cancelled");
            setAttributeValue("status", "Cancelled");
        } catch (Exception e) {
            setAttributeValue("error", e.getMessage() == null ? e.toString() : e.getMessage());
            setAttributeValue("status", "Failed");
        }
    }
    protected void begin(String prefix) throws Exception {
        runDirectory = SplatTools.newRun(text("output-directory"), prefix);
        log = runDirectory.resolve("run.log");
        setAttributeValue("log-path", log.toString());
    }
    protected String run(String stage, List<String> command) throws Exception { return run(stage, command, Map.of()); }
    protected String run(String stage, List<String> command, Map<String,String> env) throws Exception {
        setAttributeValue("status", stage);
        return SplatTools.run(command, runDirectory, log, integer("timeout-seconds", 1, 604800), cancelled, env);
    }
    protected abstract void perform() throws Exception;
}
