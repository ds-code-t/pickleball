package tools.dscode.launcher;

import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Child-JVM probe for {@link LauncherExitHttpTest}: a production HTTP call (the popup health check), then the
 * launcher's {@code main}, then prints how many HTTP selector threads are still alive.
 */
public final class LauncherExitHttpProbe {
    private LauncherExitHttpProbe() {
    }

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/health", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("pid", ProcessHandle.current().pid());
        status.put("port", server.getAddress().getPort());
        status.put("token", "probe");
        boolean healthy = tools.dscode.common.agentsurface.PopupHost.healthy(status);
        server.stop(0);
        PickleballWorkbenchLauncher.main(args);
        long deadline = System.currentTimeMillis() + 3_000;
        long selectors;
        do {
            selectors = Thread.getAllStackTraces().keySet().stream()
                    .filter(Thread::isAlive)
                    .filter(thread -> thread.getName().endsWith("SelectorManager"))
                    .count();
            if (selectors == 0) break;
            Thread.sleep(50);
        } while (System.currentTimeMillis() < deadline);
        System.out.println("probe healthy=" + healthy + " selectors=" + selectors);
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}
