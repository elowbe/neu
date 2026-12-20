package com.loom.graph.nodes;

import com.loom.graph.Graph;
import com.loom.splat.SplatProcessNode;
import com.loom.splat.SplatTools;
import java.nio.file.*;
import java.util.*;

/** Sparse SIMPLE_PINHOLE reconstruction, equivalent to the COLMAP GUI workflow. */
public class ColmapNode extends SplatProcessNode {
    {
        nodeDescription = "Runs external COLMAP feature extraction, matching, and sparse reconstruction for an image directory. Supports exhaustive/sequential matching and CPU/GPU selection, and returns reconstruction files, project/database paths, registered-image count, and warnings.";
    }

    public ColmapNode(Graph graph) {
        super(graph);
        input("images-directory", String.class, "");
        input("colmap-executable", String.class, "");
        input("gpu-mode", String.class, "auto");
        input("gpu-index", String.class, "-1");
        input("matching", String.class, "exhaustive");
        output("model-directory", String.class);
        output("project-path", String.class);
        output("database-path", String.class);
        output("gpu-used", Boolean.class);
        output("registered-images", Number.class);
        output("warning", String.class);
        for (String name : List.of("cameras", "images", "points3D", "frames", "rigs")) output(name + "-path", String.class);
    }
    @Override protected void perform() throws Exception {
        Path images = SplatTools.directory(text("images-directory"));
        Path executable = SplatTools.executable(text("colmap-executable"), "colmap");
        String mode = text("gpu-mode").toLowerCase(Locale.ROOT);
        if (!List.of("auto", "gpu", "cpu").contains(mode)) throw new IllegalArgumentException("gpu-mode must be auto, gpu, or cpu");
        String matching = text("matching").toLowerCase(Locale.ROOT);
        if (!List.of("exhaustive", "sequential").contains(matching)) throw new IllegalArgumentException("matching must be exhaustive or sequential");
        begin("colmap-");
        String version = run("Inspecting COLMAP", List.of(executable.toString(), "-h"));
        String extraction = run("Inspecting extraction options", List.of(executable.toString(), "feature_extractor", "-h"));
        String matcher = matching + "_matcher";
        String matchHelp = run("Inspecting matching options", List.of(executable.toString(), matcher, "-h"));
        boolean noGpu = (version + extraction).toLowerCase(Locale.ROOT).contains("without gpu");
        if (mode.equals("gpu") && noGpu) throw new IllegalArgumentException("This COLMAP build reports no GPU support. Install a GPU-enabled COLMAP build or select auto/cpu.");
        boolean gpu = !mode.equals("cpu") && !noGpu;
        String extractionGpu = SplatTools.option(extraction, "FeatureExtraction.use_gpu", "SiftExtraction.use_gpu");
        String matchingGpu = SplatTools.option(matchHelp, "FeatureMatching.use_gpu", "SiftMatching.use_gpu");
        Path database = runDirectory.resolve("database.db");
        Path sparse = Files.createDirectory(runDirectory.resolve("sparse"));
        Path model = Files.createDirectory(runDirectory.resolve("model"));
        Path project = model.resolve("project.ini");
        String index = text("gpu-index");
        if (!index.matches("-?\\d+(,-?\\d+)*")) throw new IllegalArgumentException("gpu-index must be -1 or comma-separated device indices");
        String ini = "database_path=" + database + "\nimage_path=" + images + "\n[ImageReader]\ncamera_model=SIMPLE_PINHOLE\nsingle_camera=1\n";
        if (ini.indexOf('\r') >= 0 || images.toString().contains("\n") || database.toString().contains("\n"))
            throw new IllegalArgumentException("COLMAP paths cannot contain line breaks");
        String extractSection = extractionGpu.substring(2, extractionGpu.indexOf('.'));
        String matchingSection = matchingGpu.substring(2, matchingGpu.indexOf('.'));
        ini += "[" + extractSection + "]\nuse_gpu=" + (gpu ? "1" : "0") + "\n[" + matchingSection + "]\nuse_gpu=" + (gpu ? "1" : "0") + "\n";
        Files.writeString(project, ini);
        run("Creating database", List.of(executable.toString(), "database_creator", "--database_path", database.toString()));
        List<String> extract = new ArrayList<>(List.of(executable.toString(), "feature_extractor", "--database_path", database.toString(),
                "--image_path", images.toString(), "--ImageReader.camera_model", "SIMPLE_PINHOLE", "--ImageReader.single_camera", "1", extractionGpu, gpu ? "1" : "0"));
        if (gpu) extract.addAll(List.of(SplatTools.option(extraction, "FeatureExtraction.gpu_index", "SiftExtraction.gpu_index"), index));
        run("Extracting SIMPLE_PINHOLE features", extract);
        List<String> match = new ArrayList<>(List.of(executable.toString(), matcher, "--database_path", database.toString(), matchingGpu, gpu ? "1" : "0"));
        if (gpu) match.addAll(List.of(SplatTools.option(matchHelp, "FeatureMatching.gpu_index", "SiftMatching.gpu_index"), index));
        run("Matching image features", match);
        run("Reconstructing cameras and points", List.of(executable.toString(), "mapper", "--database_path", database.toString(),
                "--image_path", images.toString(), "--output_path", sparse.toString()));
        Path best = null;
        long registered = 0;
        try (var candidates = Files.list(sparse)) {
            for (Path candidate : candidates.sorted().toList()) {
                if (!Files.isRegularFile(candidate.resolve("images.bin"))) continue;
                long count = SplatTools.binaryCount(candidate.resolve("images.bin"));
                if (count > registered) { best = candidate; registered = count; }
            }
        }
        if (best == null || registered < 2) throw new IllegalStateException("COLMAP could not reconstruct at least two cameras. Use overlapping views of a static scene; see " + log);
        for (String name : List.of("cameras", "images", "points3D", "frames", "rigs")) {
            Path source = best.resolve(name + ".bin");
            if (Files.isRegularFile(source)) Files.copy(source, model.resolve(source.getFileName()));
            else if (List.of("cameras", "images", "points3D").contains(name)) throw new IllegalStateException("COLMAP did not export " + source.getFileName());
        }
        if (SplatTools.binaryCount(model.resolve("points3D.bin")) == 0) throw new IllegalStateException("Reconstruction contains no triangulated points");
        // Keep the source-image location alongside the model for Brush and external tools.
        Files.writeString(model.resolve("images-path.txt"), images.toString());
        for (String name : List.of("cameras", "images", "points3D", "frames", "rigs")) {
            Path file = model.resolve(name + ".bin");
            setAttributeValue(name + "-path", Files.isRegularFile(file) ? file.toString() : "");
        }
        setAttributeValue("model-directory", model.toString());
        setAttributeValue("project-path", project.toString());
        setAttributeValue("database-path", database.toString());
        setAttributeValue("registered-images", registered);
        setAttributeValue("gpu-used", gpu);
        String warning = noGpu && mode.equals("auto") ? "Installed COLMAP has no GPU support; extraction and matching used CPU. " : "";
        if (!Files.exists(model.resolve("rigs.bin"))) warning += "Legacy COLMAP export: rigs.bin/frames.bin are optional and absent.";
        setAttributeValue("warning", warning);
    }
}
