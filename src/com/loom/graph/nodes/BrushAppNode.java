package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.splat.SplatProcessNode;
import com.loom.splat.SplatTools;
import java.nio.file.*;
import java.util.*;

/** Trains a Gaussian PLY using the installed Brush GPU trainer. */
public class BrushAppNode extends SplatProcessNode {
    {
        nodeDescription = "Runs the external Brush trainer on a COLMAP reconstruction and source images to produce a Gaussian-splat PLY dataset, with configurable training iterations, resolution, splat count, and spherical-harmonic degree.";
    }

    public BrushAppNode(Graph graph) {
        super(graph);
        input("model-directory", String.class, "");
        input("images-directory", String.class, "");
        input("brush-executable", String.class, "");
        input("iterations", Number.class, 30000);
        input("max-resolution", Number.class, 1920);
        input("max-splats", Number.class, 2000000);
        input("sh-degree", Number.class, 3);
        output("ply-path", String.class);
        output("dataset-directory", String.class);
        output("render-backend", String.class);
    }
    @Override protected void perform() throws Exception {
        Path model = SplatTools.directory(text("model-directory"));
        String imagePath = text("images-directory");
        if (imagePath.isBlank() && Files.isRegularFile(model.resolve("images-path.txt"))) imagePath = Files.readString(model.resolve("images-path.txt")).trim();
        if (imagePath.isBlank() && Files.isDirectory(model.resolve("images"))) imagePath = model.resolve("images").toString();
        Path images = SplatTools.directory(imagePath);
        for (String name : List.of("cameras.bin", "images.bin", "points3D.bin"))
            if (!Files.isRegularFile(model.resolve(name))) throw new IllegalArgumentException("Missing COLMAP file: " + name);
        Path executable = SplatTools.executable(text("brush-executable"), "brush");
        int iterations = integer("iterations", 1, 10000000);
        int resolution = integer("max-resolution", 16, 16384);
        int maxSplats = integer("max-splats", 1, 10000000);
        int degree = integer("sh-degree", 0, 3);
        begin("brush-");
        String help = run("Inspecting Brush", List.of(executable.toString(), "--help"));
        String steps = SplatTools.option(help, "total-train-iters", "total-steps");
        for (String flag : List.of("export-path", "export-name", "export-every", "max-resolution", "max-splats", "sh-degree"))
            if (!help.contains("--" + flag)) throw new IllegalArgumentException("Installed Brush does not support --" + flag + "; update Brush");
        Path dataset = Files.createDirectory(runDirectory.resolve("dataset"));
        Path sparse = Files.createDirectories(dataset.resolve("sparse/0"));
        for (String name : List.of("cameras.bin", "images.bin", "points3D.bin", "frames.bin", "rigs.bin", "project.ini"))
            if (Files.isRegularFile(model.resolve(name))) Files.copy(model.resolve(name), sparse.resolve(name));
        // Stage only images and one reconstruction. Avoid ambiguous model discovery or stray init.ply/args.txt files.
        Path staged = Files.createDirectory(dataset.resolve("images"));
        try (var paths = Files.walk(images)) {
            for (Path source : paths.filter(Files::isRegularFile).sorted().toList()) {
                SplatTools.checkCancelled(cancelled);
                String name = source.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!name.matches(".*\\.(png|jpe?g|tiff?|bmp|webp)$")) continue;
                Path target = staged.resolve(images.relativize(source));
                Files.createDirectories(target.getParent());
                try { Files.createLink(target, source); }
                catch (java.io.IOException | UnsupportedOperationException e) { Files.copy(source, target); }
            }
        }
        Path exports = Files.createDirectory(runDirectory.resolve("exports"));
        Map<String,String> env = new HashMap<>();
        env.put("RUST_LOG", "warn,brush_cli=info,cubecl_wgpu::runtime=info");
        run("Training Gaussian splats on GPU", List.of(executable.toString(), dataset.toString(), steps, Integer.toString(iterations),
                "--max-resolution", Integer.toString(resolution), "--max-splats", Integer.toString(maxSplats), "--sh-degree", Integer.toString(degree),
                "--export-every", Integer.toString(iterations), "--export-path", exports.toString(), "--export-name", "splat.ply"), env);
        Path ply = exports.resolve("splat.ply");
        com.loom.splat.GaussianCamera.exportColmap(model,ply);
        // Reject a failed/partial export even if the trainer returned zero.
        com.loom.splat.GaussianPly.load(ply, maxSplats);
        setAttributeValue("ply-path", ply.toString());
        setAttributeValue("dataset-directory", dataset.toString());
        setAttributeValue("render-backend", "Brush / wgpu (automatic GPU selection); adapter details in run.log");
    }
}
