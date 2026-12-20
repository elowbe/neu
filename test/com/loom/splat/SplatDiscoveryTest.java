package com.loom.splat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

/** Permission regressions for the executable discovery used directly by COLMAP and Brush nodes. */
public final class SplatDiscoveryTest {
    @Tag("external")
    @Test
    void regression() throws Exception {
        Path root=Files.createTempDirectory("splat-discovery-"),known=Files.createDirectory(root.resolve("bin"));
        Path executable=Files.writeString(known.resolve("colmap"),"#!/bin/sh\nexit 0\n");executable.toFile().setExecutable(true);
        List<Path> forbiddenScan=new AbstractList<>() {
            public Path get(int index){throw new AssertionError("Known executable must resolve before optional folder access");}
            public int size(){throw new AssertionError("Known executable must resolve before optional folder access");}
        };
        check(SplatTools.discover("colmap",List.of("colmap"),List.of(known),forbiddenScan).equals(executable),"Known path priority");
        Path denied=Files.createDirectory(root.resolve("denied")),later=Files.createDirectory(root.resolve("later"));
        Path release=Files.createDirectory(later.resolve("brush-release"));
        Path brush=Files.writeString(release.resolve("brush_app"),"#!/bin/sh\nexit 0\n");brush.toFile().setExecutable(true);
        if(Files.getFileStore(denied).supportsFileAttributeView("posix")) {
            Set<PosixFilePermission> permissions=Files.getPosixFilePermissions(denied);
            try {
                Files.setPosixFilePermissions(denied,Set.of());
                boolean actuallyDenied=false;
                try(var entries=Files.list(denied)){entries.count();}catch(IOException e){actuallyDenied=true;}
                check(actuallyDenied,"Run the permission regression as an ordinary user, not root");
                check(SplatTools.discover("brush",List.of("brush_app"),List.of(),List.of(denied,later)).equals(brush),"Continue after denied optional folder");
                try {SplatTools.discover("colmap",List.of("colmap"),List.of(),List.of(denied));throw new AssertionError("Expected missing executable");}
                catch(IOException e){check(e.getMessage().contains(denied.toString())&&e.getMessage().contains("set the executable input"),"Actionable missing-tool diagnostics");}
            } finally {Files.setPosixFilePermissions(denied,permissions);}
        }
        System.out.println("Executable discovery priority and denied-folder regressions passed");
    }
    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
}
