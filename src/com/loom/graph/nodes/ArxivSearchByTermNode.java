package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.json.JSONArray;
import org.json.JSONObject;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public class ArxivSearchByTermNode extends Node {
    {
        nodeDescription = "Searches arXiv with pagination and returns article metadata, PDF URLs, and HTML URLs. Plain words become AND-combined all-field terms; raw or field-qualified arXiv queries are supported.";
    }

    public ArxivSearchByTermNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "query", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "maxResults", IOState.INPUT, false));
        addAttribute(new Attribute(this, Integer.class, "start", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "rawQuery", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "results", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "pdfUrls", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "htmlUrls", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String query = getAttribute("query").getValue() != null ? getAttribute("query").getValue().toString() : null;
        Integer maxResultsAttr = (Integer) getAttribute("maxResults").getValue();
        Integer startAttr = (Integer) getAttribute("start").getValue();
        Boolean raw = (Boolean) getAttribute("rawQuery").getValue();

        int maxResults = maxResultsAttr != null ? maxResultsAttr.intValue() : 10;
        int start = startAttr != null ? startAttr.intValue() : 0;
        boolean treatAsRaw = raw != null ? raw.booleanValue() : false;

        if (query == null || query.trim().isEmpty()) {
            getAttribute("error").setValue("Missing required input: query");
            return;
        }

        try {
            String searchQueryParam;
            if (treatAsRaw) {
                searchQueryParam = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name());
            } else {
                // If the user includes field operators or boolean ops, respect as raw-like
                String trimmed = query.trim();
                if (trimmed.matches(".*(\\bti:|\\bau:|\\babs:|\\bcat:|\\bAND\\b|\\bOR\\b|\\bNOT\\b).*")) {
                    searchQueryParam = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name());
                } else {
                    // Split by whitespace and build all:term AND chain, website-like search
                    String[] tokens = trimmed.split("\\s+");
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < tokens.length; i++) {
                        String t = tokens[i];
                        if (t.isEmpty()) continue;
                        if (sb.length() > 0) sb.append("+AND+");
                        sb.append("all:").append(URLEncoder.encode(t, StandardCharsets.UTF_8.name()));
                    }
                    searchQueryParam = sb.toString();
                }
            }

            String queryUrl = "https://export.arxiv.org/api/query?search_query=" + searchQueryParam
                    + "&sortBy=submittedDate&sortOrder=descending&start=" + start + "&max_results=" + maxResults;

            HttpURLConnection connection = (HttpURLConnection) new URL(queryUrl).openConnection();
            connection.setRequestProperty("Accept", "application/atom+xml");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);

            try (InputStream inputStream = connection.getInputStream()) {
                JSONArray resultsArray = new JSONArray();
                JSONArray pdfUrlsArray = new JSONArray();
                JSONArray htmlUrlsArray = new JSONArray();

                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                factory.setExpandEntityReferences(false);
                DocumentBuilder builder = factory.newDocumentBuilder();
                Document doc = builder.parse(inputStream);

                NodeList entries = doc.getElementsByTagName("entry");
                for (int i = 0; i < entries.getLength(); i++) {
                    Element entry = (Element) entries.item(i);

                    String id = textContent(entry, "id");
                    String title = textContent(entry, "title");
                    String summary = textContent(entry, "summary");
                    String published = textContent(entry, "published");
                    String updated = textContent(entry, "updated");

                    JSONArray authors = new JSONArray();
                    NodeList authorNodes = entry.getElementsByTagName("author");
                    for (int a = 0; a < authorNodes.getLength(); a++) {
                        Element authorEl = (Element) authorNodes.item(a);
                        String authorName = textContent(authorEl, "name");
                        if (authorName != null && !authorName.isEmpty()) {
                            authors.put(authorName);
                        }
                    }

                    String htmlUrl = null;
                    String pdfUrl = null;
                    NodeList linkNodes = entry.getElementsByTagName("link");
                    for (int l = 0; l < linkNodes.getLength(); l++) {
                        Element linkEl = (Element) linkNodes.item(l);
                        String rel = linkEl.getAttribute("rel");
                        String type = linkEl.getAttribute("type");
                        String href = linkEl.getAttribute("href");
                        if (href == null || href.isEmpty()) continue;

                        if ("alternate".equals(rel) && (type == null || type.contains("html"))) {
                            htmlUrl = href;
                        }
                        if ((type != null && type.contains("pdf")) || href.endsWith(".pdf")) {
                            pdfUrl = href;
                        }
                    }

                    if ((htmlUrl == null || htmlUrl.isEmpty()) && id != null && !id.isEmpty()) {
                        if (id.contains("/abs/")) {
                            htmlUrl = id;
                        } else if (id.matches(".*\\d{4}\\.\\d{4,5}(v\\d+)?$")) {
                            htmlUrl = "https://arxiv.org/abs/" + id.substring(id.lastIndexOf('/') + 1);
                        }
                    }
                    if ((pdfUrl == null || pdfUrl.isEmpty()) && htmlUrl != null && htmlUrl.contains("/abs/")) {
                        String base = htmlUrl.replace("/abs/", "/pdf/");
                        if (!base.endsWith(".pdf")) base = base + ".pdf";
                        pdfUrl = base;
                    }

                    JSONObject obj = new JSONObject();
                    obj.put("id", id);
                    obj.put("title", title != null ? title.trim() : null);
                    obj.put("summary", summary != null ? summary.trim() : null);
                    obj.put("published", published);
                    obj.put("updated", updated);
                    obj.put("authors", authors);
                    obj.put("htmlUrl", htmlUrl);
                    obj.put("pdfUrl", pdfUrl);

                    resultsArray.put(obj);
                    if (pdfUrl != null) pdfUrlsArray.put(pdfUrl);
                    if (htmlUrl != null) htmlUrlsArray.put(htmlUrl);
                }

                getAttribute("results").setValue(resultsArray);
                getAttribute("pdfUrls").setValue(pdfUrlsArray);
                getAttribute("htmlUrls").setValue(htmlUrlsArray);
                getAttribute("error").setValue(null);
            }
        } catch (Exception e) {
            getAttribute("error").setValue(e.getMessage());
            getAttribute("results").setValue(null);
            getAttribute("pdfUrls").setValue(null);
            getAttribute("htmlUrls").setValue(null);
        }
    }

    private String textContent(Element parent, String tagName) {
        NodeList nodes = parent.getElementsByTagName(tagName);
        if (nodes.getLength() == 0) return null;
        String text = nodes.item(0).getTextContent();
        return text != null ? text : null;
    }
}


