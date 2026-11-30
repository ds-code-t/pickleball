package tools.dscode.browser.proto;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HCR-44 then HCR-48: H's page console is invisible to A's first follow after a DOM watch, and the
 * combined view tags A's DOM row with the host run.
 */
class EventAttributionTest {
    @TempDir
    Path temp;

    @Test
    void domWatchThenFirstConsoleFollowAgreesWithTheSharedView() {
        BrowserEventHub hub = new BrowserEventHub(temp, "session", "helper", false);
        hub.subscribe("helper", null, true);
        hub.includeKind("agent", "dom");

        ObjectNode dom = hub.row("cdp", "dom", "mutation");
        dom.put("text", "added div#rows");
        hub.add(dom);
        assertEquals("agent", only(hub, "agent", "dom").path("run").asText());
        assertEquals("agent", only(hub, null, "dom").path("run").asText());

        hub.observe("agent", Set.of("console"));
        ObjectNode console = hub.row("cdp", "console", "log");
        console.put("level", "info").put("text", "manual-log");
        hub.add(console);
        ObjectNode scoped = only(hub, "agent", "console");
        ObjectNode shared = only(hub, null, "console");
        assertEquals("manual-log", scoped.path("text").asText());
        assertEquals("agent", scoped.path("run").asText());
        assertEquals(scoped.path("seq").asLong(), shared.path("seq").asLong());
        assertEquals("agent", shared.path("run").asText());
    }

    @Test
    void laterPassiveReadDoesNotStealAnExplicitCapture() {
        BrowserEventHub hub = new BrowserEventHub(temp.resolve("capture"), "session", "helper", false);
        hub.subscribe("agent", null, true);
        hub.observe("helper", null);
        hub.observe("other", null);
        ObjectNode console = hub.row("cdp", "console", "log");
        console.put("level", "info").put("text", "hello from page");
        hub.add(console);
        assertEquals("agent", only(hub, null, "console").path("run").asText());
        assertEquals("helper", only(hub, "helper", "console").path("run").asText());
        assertEquals("agent", only(hub, "agent", "console").path("run").asText());
        assertEquals("other", only(hub, "other", "console").path("run").asText());
    }

    @Test
    void explicitStartKindsStayNarrowWhenTheSameRunReads() {
        BrowserEventHub hub = new BrowserEventHub(temp.resolve("kinds"), "session", "helper", false);
        hub.subscribe("agent", Set.of("console"), true);
        hub.observe("agent", null);
        ObjectNode net = hub.row("cdp", "net", "request");
        net.put("url", "http://127.0.0.1/data.json").put("requestId", "n1");
        hub.add(net);
        assertTrue(hub.read("agent", null, Set.of("net"), null, null, 10, 0).isEmpty());
        ObjectNode console = hub.row("cdp", "console", "log");
        console.put("level", "info").put("text", "kept");
        hub.add(console);
        assertEquals("agent", only(hub, "agent", "console").path("run").asText());
    }

    private static ObjectNode only(BrowserEventHub hub, String owner, String kind) {
        List<ObjectNode> rows = hub.read(owner, null, Set.of(kind), null, null, 10, 0);
        assertEquals(1, rows.size(), rows.toString());
        return rows.get(0);
    }
}
