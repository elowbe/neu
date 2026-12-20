package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class PdfToTextNode extends Node {
    {
        nodeDescription = "Extracts embedded text from a local PDF using PDFBox, optionally restricting a one-based page range and maximum number of pages; does not perform OCR.";
    }

    public PdfToTextNode(Graph graph) {
        super(graph);
        category = "TEXT";
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "pageRange", IOState.INPUT, false));
        addAttribute(new Attribute(this, Integer.class, "maxPages", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "text", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String filePath = getAttributeValueAs("filePath", String.class);
        String pageRange = getAttributeValueAs("pageRange", String.class);
        Integer maxPages = getAttributeValueAs("maxPages", Integer.class);

        if (filePath == null || filePath.trim().isEmpty()) {
            setError("filePath is required");
            return;
        }

        try {
            File file = new File(filePath.replace("\"", "").replace("'", ""));
            if (!file.exists() || !file.isFile()) {
                setError("File not found: " + file.getAbsolutePath());
                return;
            }

            try (PDDocument document = PDDocument.load(file)) {
                PDFTextStripper stripper = new PDFTextStripper();

                int pageCount = document.getNumberOfPages();
                int startPage = 1;
                int endPage = pageCount;

                if (pageRange != null && !pageRange.trim().isEmpty()) {
                    int[] range = computeRangeFromSpec(pageRange, pageCount);
                    startPage = range[0];
                    endPage = range[1];
                }

                if (maxPages != null && maxPages > 0) {
                    endPage = Math.min(endPage, startPage + maxPages - 1);
                }

                stripper.setStartPage(startPage);
                stripper.setEndPage(endPage);

                String text = stripper.getText(document);
                setAttributeValue("text", text);
                setAttributeValue("error", null);
            }
        } catch (Exception e) {
            setError("PDF to text failed: " + e.getMessage());
        }
    }

    private void setError(String message) {
        setAttributeValue("text", null);
        setAttributeValue("error", message);
    }

    private int[] computeRangeFromSpec(String spec, int pageCount) {
        spec = spec.trim();
        if (spec.equals("*") || spec.equalsIgnoreCase("all")) {
            return new int[] { 1, pageCount };
        }
        // Example formats: "1-5", "3", "2-", "-10", "1-3,7-8" (take min..max)
        List<int[]> ranges = new ArrayList<int[]>();
        String[] parts = spec.split(",");
        for (String p : parts) {
            String s = p.trim();
            if (s.isEmpty()) continue;
            int dash = s.indexOf('-');
            int start;
            int end;
            try {
                if (dash < 0) {
                    start = Math.max(1, Integer.parseInt(s));
                    end = Math.min(pageCount, start);
                } else {
                    String left = s.substring(0, dash).trim();
                    String right = s.substring(dash + 1).trim();
                    start = left.isEmpty() ? 1 : Math.max(1, Integer.parseInt(left));
                    end = right.isEmpty() ? pageCount : Math.min(pageCount, Integer.parseInt(right));
                    if (end < start) {
                        int tmp = start; start = end; end = tmp;
                    }
                }
                ranges.add(new int[] { start, end });
            } catch (NumberFormatException ignore) {
                // skip invalid part
            }
        }
        if (ranges.isEmpty()) return new int[] { 1, pageCount };
        int min = pageCount, max = 1;
        for (int[] r : ranges) {
            if (r[0] < min) min = r[0];
            if (r[1] > max) max = r[1];
        }
        return new int[] { Math.max(1, min), Math.min(pageCount, max) };
    }
}


