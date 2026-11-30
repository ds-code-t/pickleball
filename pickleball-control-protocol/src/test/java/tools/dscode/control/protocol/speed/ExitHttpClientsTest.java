package tools.dscode.control.protocol.speed;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** HCR-1129c slowdowns: an open HTTP client's selector thread in native code delays JVM exit by about 0.5 s. */
class ExitHttpClientsTest {
    private HttpServer server;

    @BeforeEach
    void serve() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        ExitHttpClients.shutdownAll();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        ExitHttpClients.shutdownAll();
    }

    private HttpRequest request() {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/")).build();
    }

    @Test
    void shutdownAllStopsTheSelectorThreadOfATrackedClient() throws Exception {
        HttpClient client = ExitHttpClients.track(HttpClient.newHttpClient());
        assertEquals("ok", client.send(request(), HttpResponse.BodyHandlers.ofString()).body());
        assertEquals(1, ExitHttpClients.tracked());
        ExitHttpClients.shutdownAll();
        assertTrue(client.awaitTermination(java.time.Duration.ofSeconds(5)), "the selector thread stopped");
        assertTrue(client.isTerminated());
        assertEquals(0, ExitHttpClients.tracked());
        assertThrows(java.io.IOException.class, () -> client.send(request(), HttpResponse.BodyHandlers.ofString()));
    }

    @Test
    void anotherNonDaemonThreadKeepsTheClientsOpen() throws Exception {
        HttpClient client = ExitHttpClients.track(HttpClient.newHttpClient());
        client.send(request(), HttpResponse.BodyHandlers.ofString());
        CountDownLatch release = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            try {
                release.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "still-serving");
        worker.setDaemon(false);
        worker.start();
        try {
            assertFalse(ExitHttpClients.shutdownIfLastThread(Thread.currentThread()));
            assertFalse(client.isTerminated());
            assertEquals("ok", client.send(request(), HttpResponse.BodyHandlers.ofString()).body());
        } finally {
            release.countDown();
            worker.join(5_000);
        }
    }

    @Test
    void untrackedClientsAreLeftAlone() throws Exception {
        try (HttpClient own = HttpClient.newHttpClient()) {
            own.send(request(), HttpResponse.BodyHandlers.ofString());
            ExitHttpClients.shutdownAll();
            assertFalse(own.awaitTermination(java.time.Duration.ofMillis(100)));
            assertEquals("ok", own.send(request(), HttpResponse.BodyHandlers.ofString()).body());
        }
    }
}
