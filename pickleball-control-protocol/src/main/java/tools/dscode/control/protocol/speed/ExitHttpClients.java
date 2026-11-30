package tools.dscode.control.protocol.speed;

import java.lang.ref.WeakReference;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.List;

/**
 * HTTP clients a CLI process should stop before it exits.
 *
 * <p>A {@link HttpClient} keeps a selector thread in native {@code select()} until the client is shut down or
 * collected. When the JVM exits (System.exit, or the last non-daemon thread ending), HotSpot waits about 30 ticks
 * for threads in native code to block. On Windows that is about 0.5 s added to every short CLI call that made one
 * HTTP request. {@link #track} records a client; {@link #shutdownAll} shuts every recorded client down right before
 * the process ends. References are weak, so a long-lived JVM that never calls {@link #shutdownAll} does not keep
 * per-call clients alive.</p>
 */
public final class ExitHttpClients {
    private static final List<WeakReference<HttpClient>> CLIENTS = new ArrayList<>();

    private ExitHttpClients() {
    }

    /** Records {@code client} for {@link #shutdownAll} and returns it. */
    public static HttpClient track(HttpClient client) {
        if (client == null) return null;
        synchronized (CLIENTS) {
            CLIENTS.removeIf(reference -> reference.get() == null);
            CLIENTS.add(new WeakReference<>(client));
        }
        return client;
    }

    /** Number of recorded clients that are still reachable. */
    public static int tracked() {
        synchronized (CLIENTS) {
            CLIENTS.removeIf(reference -> reference.get() == null);
            return CLIENTS.size();
        }
    }

    /**
     * Shuts down every recorded client ({@link HttpClient#shutdownNow}) and forgets it. Call only when this process
     * is about to end: a later request on a recorded client fails.
     */
    public static void shutdownAll() {
        List<HttpClient> clients = new ArrayList<>();
        synchronized (CLIENTS) {
            for (WeakReference<HttpClient> reference : CLIENTS) {
                HttpClient client = reference.get();
                if (client != null) clients.add(client);
            }
            CLIENTS.clear();
        }
        for (HttpClient client : clients) {
            try {
                client.shutdownNow();
            } catch (RuntimeException ignored) {
                // The process is ending. A client that cannot shut down only costs the exit wait.
            }
        }
    }

    /**
     * {@link #shutdownAll} when {@code caller} is the only live non-daemon thread, so returning from {@code main}
     * ends the process. When another non-daemon thread is still working (a server a verb left running), the clients
     * stay open for it.
     */
    public static boolean shutdownIfLastThread(Thread caller) {
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread == caller || thread.isDaemon() || !thread.isAlive()) continue;
            if ("DestroyJavaVM".equals(thread.getName())) continue;
            return false;
        }
        shutdownAll();
        return true;
    }
}
