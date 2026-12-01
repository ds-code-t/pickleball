package tools.dscode.playwrighttest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * {@code pkb.step(text)} from a Playwright test: one JSON request on loopback HTTP with a 128-bit token.
 * The request waits in a queue; the pickleball step thread that launched the run takes it and runs the step in
 * its own scenario, so the step sees the same parsing map, browser, and services. One step at a time.
 */
final class PwBridge implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Runs one step on the scenario thread. */
    interface Executor {
        Result run(String text, String argument);
    }

    record Result(String status, String error, Object value) {
    }

    record Request(String text, String argument, CompletableFuture<Result> reply) {
    }

    private final HttpServer server;
    private final String token;
    private final LinkedBlockingQueue<Request> queue = new LinkedBlockingQueue<>();

    private PwBridge(HttpServer server, String token) {
        this.server = server;
        this.token = token;
    }

    static PwBridge start(long replyTimeoutMs) throws IOException {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        PwBridge bridge = new PwBridge(server, token);
        server.createContext("/step", exchange -> bridge.handle(exchange, replyTimeoutMs));
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "pkb-playwright-bridge");
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
        return bridge;
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    String token() {
        return token;
    }

    /** Takes one waiting request, if any, and runs it on the caller's thread. */
    boolean serveOne(Executor executor, long waitMs) throws InterruptedException {
        Request request = queue.poll(waitMs, TimeUnit.MILLISECONDS);
        if (request == null) return false;
        Result result;
        try {
            result = executor.run(request.text(), request.argument());
        } catch (RuntimeException | Error failure) {
            result = new Result("FAILED", failure.getMessage() == null ? failure.toString() : failure.getMessage(), null);
        }
        request.reply().complete(result);
        return true;
    }

    private void handle(HttpExchange exchange, long replyTimeoutMs) throws IOException {
        try {
            String supplied = exchange.getRequestHeaders().getFirst("x-pkb-token");
            if (!"POST".equals(exchange.getRequestMethod()) || supplied == null
                    || !MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
                reply(exchange, 403, error("error: pkb.step token refused"));
                return;
            }
            JsonNode body = JSON.readTree(exchange.getRequestBody().readAllBytes());
            String text = body.path("text").asText("");
            if (text.isBlank()) {
                reply(exchange, 400, error("error: pkb.step needs step text"));
                return;
            }
            CompletableFuture<Result> future = new CompletableFuture<>();
            queue.add(new Request(text, body.path("argument").asText(""), future));
            Result result = future.get(replyTimeoutMs, TimeUnit.MILLISECONDS);
            ObjectNode out = JSON.createObjectNode();
            out.put("status", result.status());
            if (result.error() != null) out.put("error", result.error());
            if (result.value() != null) out.set("value", JSON.valueToTree(String.valueOf(result.value())));
            reply(exchange, 200, out.toString());
        } catch (java.util.concurrent.TimeoutException timeout) {
            reply(exchange, 504, error("error: pkb.step did not finish in time"));
        } catch (Exception failure) {
            reply(exchange, 500, error("error: " + failure.getMessage()));
        }
    }

    private static String error(String message) {
        ObjectNode out = JSON.createObjectNode();
        out.put("status", "FAILED");
        out.put("error", message);
        return out.toString();
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("content-type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        Request pending;
        while ((pending = queue.poll()) != null) {
            pending.reply().complete(new Result("FAILED", "error: the playwright run ended", null));
        }
    }
}
