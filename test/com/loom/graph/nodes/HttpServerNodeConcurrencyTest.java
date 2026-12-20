package com.loom.graph.nodes;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;

/** Lightweight regression tests. */
public final class HttpServerNodeConcurrencyTest {
    @Test
    void regression() throws Exception {
        System.setProperty("app.dir", System.getProperty("java.io.tmpdir") + "/loom-http-route-test");
        isolatesAndParallelizesRoutes();
        isolatesRoutesAfterSharedNodes();
        System.out.println("HttpServerNode concurrency tests passed");
    }

    private static void isolatesAndParallelizesRoutes() throws Exception {
        Graph graph = new Graph();
        TestHttpServerNode server = new TestHttpServerNode(graph);
        configureServer(server);

        AtomicInteger simultaneousExecutions = new AtomicInteger();
        AtomicInteger maxSimultaneousExecutions = new AtomicInteger();
        RouteNode routeA = new RouteNode(graph, "a", simultaneousExecutions, maxSimultaneousExecutions);
        RouteNode routeB = new RouteNode(graph, "b", simultaneousExecutions, maxSimultaneousExecutions);
        RouteNode orphan = new RouteNode(graph, "orphan", simultaneousExecutions, maxSimultaneousExecutions);
        HttpReturnNode returnA = returnNode(graph, "/a");
        HttpReturnNode returnB = returnNode(graph, "/b");
        CounterNode afterReturnA = new CounterNode(graph);
        CounterNode afterReturnB = new CounterNode(graph);

        routeA.getAttribute("request").connect(server.getAttribute("GET"));
        routeB.getAttribute("request").connect(server.getAttribute("GET"));
        orphan.getAttribute("request").connect(server.getAttribute("GET"));
        connectReturn(routeA, returnA);
        connectReturn(routeB, returnB);
        afterReturnA.getAttribute("value").connect(returnA.getAttribute("responseSent"));
        afterReturnB.getAttribute("value").connect(returnB.getAttribute("responseSent"));

        Thread graphThread = Thread.ofPlatform().name("http-route-test-graph").start(graph::execute);
        waitForGraph(graph);
        try {
            FakeExchange initialA = new FakeExchange("GET", "/a", "initial-a");
            server.handleExchange(initialA);
            check("a:initial-a".equals(initialA.responseText()), "initial route A response was incorrect");
            check(routeA.executions.get() == 1 && routeB.executions.get() == 0,
                    "the first request recalculated an unlabeled sibling route");
            check(orphan.executions.get() == 0, "a request was pushed to a descendant outside every return route");
            check(afterReturnA.executions.get() == 1 && afterReturnB.executions.get() == 0,
                    "post-return descendants were not isolated with their route");

            FakeExchange exchangeA = new FakeExchange("GET", "/a", "first-a");
            FakeExchange exchangeB = new FakeExchange("GET", "/b", "first-b");
            CompletableFuture<Void> firstA = CompletableFuture.runAsync(() -> handle(server, exchangeA));
            CompletableFuture<Void> firstB = CompletableFuture.runAsync(() -> handle(server, exchangeB));
            CompletableFuture.allOf(firstA, firstB).get(5, TimeUnit.SECONDS);

            check("a:first-a".equals(exchangeA.responseText()), "route A received another route's request value");
            check("b:first-b".equals(exchangeB.responseText()), "route B received another route's request value");
            check(maxSimultaneousExecutions.get() >= 2, "disjoint routes did not execute concurrently");
            check(routeA.executions.get() == 2 && routeB.executions.get() == 1,
                    "a request recalculated a sibling route");

            FakeExchange secondA = new FakeExchange("GET", "/a", "second-a");
            FakeExchange thirdA = new FakeExchange("GET", "/a", "third-a");
            CompletableFuture<Void> sameRoute1 = CompletableFuture.runAsync(() -> handle(server, secondA));
            CompletableFuture<Void> sameRoute2 = CompletableFuture.runAsync(() -> handle(server, thirdA));
            CompletableFuture.allOf(sameRoute1, sameRoute2).get(5, TimeUnit.SECONDS);

            check(routeA.maxOwnExecutions.get() == 1, "the same route executed concurrently on singleton nodes");
            check(routeA.executions.get() == 4, "queued requests on a route were lost");
            check(routeB.executions.get() == 1, "recalculating route A reset route B");
            check(orphan.executions.get() == 0, "an unrouted descendant recalculated during later requests");
            check(afterReturnA.executions.get() == 4 && afterReturnB.executions.get() == 1,
                    "post-return descendants did not recalculate exactly once per route request");
            check(secondA.responseText().startsWith("a:") && thirdA.responseText().startsWith("a:")
                    && !secondA.responseText().equals(thirdA.responseText()),
                    "same-route requests did not retain independent values");
        } finally {
            graph.stop();
            graphThread.join(3000);
        }
    }

    private static void configureServer(HttpServerNode server) {
        server.setAttribute("port", 0);
        server.setAttribute("basePath", "/");
        server.setAttribute("keystorePath", "");
        server.setAttribute("keystorePassword", "");
        server.setAttribute("allowSelfSigned", false);
        server.setAttribute("autoCreateTrustedCert", false);
        server.setAttribute("certificateHosts", "");
    }

    private static void isolatesRoutesAfterSharedNodes() throws Exception {
        Graph graph = new Graph();
        TestHttpServerNode server = new TestHttpServerNode(graph);
        configureServer(server);

        AtomicInteger simultaneousExecutions = new AtomicInteger();
        AtomicInteger maxSimultaneousExecutions = new AtomicInteger();
        PassNode shared = new PassNode(graph);
        RouteNode routeA = new RouteNode(graph, "a", simultaneousExecutions, maxSimultaneousExecutions);
        RouteNode routeB = new RouteNode(graph, "b", simultaneousExecutions, maxSimultaneousExecutions);
        HttpReturnNode returnA = returnNode(graph, "/a");
        HttpReturnNode returnB = returnNode(graph, "/b");

        shared.getAttribute("request").connect(server.getAttribute("GET"));
        routeA.getAttribute("request").connect(shared.getAttribute("request_"));
        routeB.getAttribute("request").connect(shared.getAttribute("request_"));
        connectReturn(routeA, returnA);
        connectReturn(routeB, returnB);

        Thread graphThread = Thread.ofPlatform().name("shared-http-route-test-graph").start(graph::execute);
        waitForGraph(graph);
        try {
            FakeExchange exchangeA = new FakeExchange("GET", "/a", "shared-a");
            server.handleExchange(exchangeA);
            check("a:shared-a".equals(exchangeA.responseText()), "shared route A response was incorrect");
            check(routeA.executions.get() == 1 && routeB.executions.get() == 0,
                    "an intermediate routed output leaked into route B");

            FakeExchange exchangeB = new FakeExchange("GET", "/b", "shared-b");
            server.handleExchange(exchangeB);
            check("b:shared-b".equals(exchangeB.responseText()), "shared route B response was incorrect");
            check(routeA.executions.get() == 1 && routeB.executions.get() == 1,
                    "route B reset route A through their shared ancestor");
        } finally {
            graph.stop();
            graphThread.join(3000);
        }
    }

    private static HttpReturnNode returnNode(Graph graph, String path) {
        HttpReturnNode node = new HttpReturnNode(graph);
        node.setAttribute("path", path);
        node.setAttribute("mimeType", "text/plain");
        node.setAttribute("statusCode", 200);
        return node;
    }

    private static void connectReturn(RouteNode route, HttpReturnNode httpReturn) {
        httpReturn.getAttribute("httpExchange").connect(route.getAttribute("exchange"));
        httpReturn.getAttribute("data").connect(route.getAttribute("data"));
    }

    private static void waitForGraph(Graph graph) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!graph.isRunning && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        check(graph.isRunning, "graph did not start");
    }

    private static void handle(HttpServerNode server, HttpExchange exchange) {
        try {
            server.handleExchange(exchange);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class TestHttpServerNode extends HttpServerNode {
        private TestHttpServerNode(Graph graph) {
            super(graph);
        }

        @Override
        public void execute() {
            while (getGraph().isRunning) {
                try {
                    Thread.sleep(10);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private static final class RouteNode extends Node {
        private final String routeName;
        private final AtomicInteger simultaneousExecutions;
        private final AtomicInteger maxSimultaneousExecutions;
        private final AtomicInteger ownExecutions = new AtomicInteger();
        private final AtomicInteger executions = new AtomicInteger();
        private final AtomicInteger maxOwnExecutions = new AtomicInteger();

        private RouteNode(Graph graph, String routeName, AtomicInteger simultaneousExecutions,
                AtomicInteger maxSimultaneousExecutions) {
            super(graph);
            this.routeName = routeName;
            this.simultaneousExecutions = simultaneousExecutions;
            this.maxSimultaneousExecutions = maxSimultaneousExecutions;
            addAttribute(new Attribute(this, Object.class, "request", IOState.INPUT, true));
            addAttribute(new Attribute(this, Object.class, "exchange", IOState.OUTPUT, false));
            addAttribute(new Attribute(this, Object.class, "data", IOState.OUTPUT, false));
        }

        @Override
        public void execute() {
            int own = ownExecutions.incrementAndGet();
            maxOwnExecutions.accumulateAndGet(own, Math::max);
            int simultaneous = simultaneousExecutions.incrementAndGet();
            maxSimultaneousExecutions.accumulateAndGet(simultaneous, Math::max);
            executions.incrementAndGet();
            try {
                Thread.sleep(150);
                JSONObject request = (JSONObject) getAttribute("request").getValue();
                getAttribute("exchange").setValue(request);
                getAttribute("data").setValue(routeName + ":" + request.optString("body"));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                simultaneousExecutions.decrementAndGet();
                ownExecutions.decrementAndGet();
            }
        }
    }

    private static final class PassNode extends Node {
        private PassNode(Graph graph) {
            super(graph);
            addAttribute(new Attribute(this, Object.class, "request", IOState.INPUT, true));
            addAttribute(new Attribute(this, Object.class, "request_", IOState.OUTPUT, false));
        }

        @Override
        public void execute() {
            getAttribute("request_").setValue(getAttribute("request").getValue());
        }
    }

    private static final class CounterNode extends Node {
        private final AtomicInteger executions = new AtomicInteger();

        private CounterNode(Graph graph) {
            super(graph);
            addAttribute(new Attribute(this, Object.class, "value", IOState.INPUT, true));
        }

        @Override
        public void execute() {
            executions.incrementAndGet();
        }
    }

    private static final class FakeExchange extends HttpExchange {
        private final String method;
        private final URI uri;
        private final Headers requestHeaders = new Headers();
        private final Headers responseHeaders = new Headers();
        private final InputStream requestBody;
        private final ByteArrayOutputStream responseBody = new ByteArrayOutputStream();
        private final Map<String, Object> attributes = new HashMap<>();
        private int responseCode = -1;

        private FakeExchange(String method, String path, String body) {
            this.method = method;
            this.uri = URI.create(path);
            this.requestBody = new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
        }

        private String responseText() {
            check(responseCode == 200, "unexpected HTTP status " + responseCode);
            return responseBody.toString(StandardCharsets.UTF_8);
        }

        @Override public Headers getRequestHeaders() { return requestHeaders; }
        @Override public Headers getResponseHeaders() { return responseHeaders; }
        @Override public URI getRequestURI() { return uri; }
        @Override public String getRequestMethod() { return method; }
        @Override public HttpContext getHttpContext() { return null; }
        @Override public void close() { }
        @Override public InputStream getRequestBody() { return requestBody; }
        @Override public OutputStream getResponseBody() { return responseBody; }
        @Override public void sendResponseHeaders(int responseCode, long responseLength) { this.responseCode = responseCode; }
        @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 12345); }
        @Override public int getResponseCode() { return responseCode; }
        @Override public InetSocketAddress getLocalAddress() { return new InetSocketAddress("127.0.0.1", 8080); }
        @Override public String getProtocol() { return "HTTP/1.1"; }
        @Override public Object getAttribute(String name) { return attributes.get(name); }
        @Override public void setAttribute(String name, Object value) { attributes.put(name, value); }
        @Override public void setStreams(InputStream input, OutputStream output) { }
        @Override public HttpPrincipal getPrincipal() { return null; }
    }
}
