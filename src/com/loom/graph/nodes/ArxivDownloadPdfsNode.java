package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class ArxivDownloadPdfsNode extends Node {
    {
        nodeDescription = "Downloads PDFs referenced by arXiv result objects or explicit URL arrays into the chosen folder and outputs saved file paths and a download status.";
    }

    public ArxivDownloadPdfsNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, JSONArray.class, "results", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "pdfUrls", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "folderPath", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "savedFiles", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String folder = getAttribute("folderPath").getValue() != null ? getAttribute("folderPath").getValue().toString() : "data/arxiv";
        try {
            new File(folder).mkdirs();

            List<String> urls = new ArrayList<>();

            Object resultsObj = getAttribute("results").getValue();
            if (resultsObj instanceof JSONArray) {
                JSONArray results = (JSONArray) resultsObj;
                for (int i = 0; i < results.length(); i++) {
                    JSONObject item = results.optJSONObject(i);
                    if (item != null) {
                        String pdf = item.optString("pdfUrl", null);
                        if (pdf != null && !pdf.isEmpty()) {
                            urls.add(pdf);
                        }
                    } else {
                        String maybeUrl = results.optString(i, null);
                        if (maybeUrl != null) urls.add(maybeUrl);
                    }
                }
            }

            Object pdfUrlsObj = getAttribute("pdfUrls").getValue();
            if (pdfUrlsObj instanceof JSONArray) {
                JSONArray pdfs = (JSONArray) pdfUrlsObj;
                for (int i = 0; i < pdfs.length(); i++) {
                    String url = pdfs.optString(i, null);
                    if (url != null && !url.isEmpty()) urls.add(url);
                }
            }

            JSONArray saved = new JSONArray();
            for (String url : urls) {
                FileDownloadNode downloader = new FileDownloadNode(getGraph());
                downloader.getAttribute("url").setValue(url);
                downloader.getAttribute("folderPath").setValue(folder);
                downloader.execute();
                String filename = (String) downloader.getAttribute("filename").getValue();
                if (filename != null) {
                    saved.put(folder + "/" + filename);
                }
            }

            getAttribute("savedFiles").setValue(saved);
            getAttribute("status").setValue("Downloaded " + saved.length() + " file(s) to " + folder);
        } catch (Exception e) {
            getAttribute("status").setValue("Error: " + e.getMessage());
            getAttribute("savedFiles").setValue(null);
        }
    }
}


