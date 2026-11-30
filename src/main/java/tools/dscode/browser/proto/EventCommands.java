package tools.dscode.browser.proto;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import tools.dscode.browser.BrowserProtocols;
import tools.dscode.common.agentfast.SnapView;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** E2 host commands: host status/stop, and the unified browser event stream (start, read, context). */
final class EventCommands {
    private static final Set<String> EVENT_FIELDS = Set.of(
            "seq", "at", "session", "run", "context", "frame", "source", "kind", "subkind", "step", "scenario",
            "url", "method", "status", "level", "text", "requestId", "durationMs", "bytes", "redacted",
            "line", "column", "stack", "worker", "original", "httpMethod", "type", "initiator", "requestHeaders",
            "statusText", "mime", "protocol", "remote", "cache", "security", "ttfbMs", "headersMs",
            "responseHeaders", "encodedBytes");

    private EventCommands() {
    }

    static void register() {
        ProtoHost.register("host.status", (host, f) -> {
            String run = ContextCommands.callerRun(f, host.hub().captureRun());
            ObjectNode out = ProtoJson.obj().put("op", "host").put("session", host.session())
                    .put("run", run).put("hostRun", host.run());
            out.put("protocols", host.protocols().summary()).put("cursor", host.hub().cursor());
            Object source = host.stateMap().get("events.source");
            out.put("events", source == null ? "off" : String.valueOf(source));
            out.put("spill", (f.containsKey("shared") ? host.hub().sharedSpillFile()
                    : host.hub().spillFile(run)).toString());
            Object dom = host.stateMap().get("dom.via");
            out.put("dom", dom == null ? "off" : String.valueOf(dom));
            out.put("routes", RouteCommands.state(host).rules.size());
            out.put("crashedTargets", MonitorCommands.crashed(host));
            return out;
        });
        ProtoHost.register("host.stop", (host, f) -> {
            Thread stopper = new Thread(() -> {
                try {
                    Thread.sleep(150);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                host.stop();
            });
            stopper.setDaemon(false);
            stopper.start();
            return ProtoJson.obj().put("op", "host").put("stopped", true);
        });
        ProtoHost.register("events.start", EventCommands::start);
        ProtoHost.register("events.read", EventCommands::read);
        ProtoHost.register("events.context", (host, f) -> {
            host.hub().context(ContextCommands.callerRun(f, host.run()), f.get("step"), f.get("scenario"));
            return ProtoJson.obj().put("op", "browser-events").put("step", f.getOrDefault("step", "")).put("scenario", f.getOrDefault("scenario", ""));
        });
    }

    static Set<String> kinds(Map<String, String> f) {
        String raw = f.containsKey("kinds") ? f.get("kinds") : f.get("kind");
        if (raw == null || raw.isBlank()) return null;
        Set<String> out = new LinkedHashSet<>();
        for (String part : raw.split("[,\\s]+")) {
            String kind = part.trim().toLowerCase(Locale.ROOT);
            if (kind.isEmpty()) continue;
            if (!BrowserEventHub.KINDS.contains(kind)) {
                throw new IllegalArgumentException("error: unknown event kind " + kind + "\nfix: kinds are " + String.join(",", BrowserEventHub.KINDS));
            }
            out.add(kind);
        }
        return out;
    }

    /** Registers a caller's stream and starts the backend subscription if needed. */
    static ObjectNode start(ProtoHost host, Map<String, String> f) {
        String owner = ContextCommands.callerRun(f, host.run());
        Set<String> asked = kinds(f);
        host.hub().subscribe(owner, asked, true);
        ObjectNode out = ensureStarted(host, f).put("run", owner);
        if (host.hub().enabled()) {
            out.put("spill", host.hub().spillFile(owner).toString());
            Set<String> configured = host.hub().kinds();
            Set<String> active = asked == null ? configured : configured == null ? asked : intersect(configured, asked);
            out.put("kinds", active == null ? "all" : String.join(",", active));
        }
        return out;
    }

    /** Starts the subscription once on the backend the fallback order picks. */
    static synchronized ObjectNode ensureStarted(ProtoHost host, Map<String, String> f) {
        Object existing = host.stateMap().get("events.source");
        if (existing != null) {
            return ProtoJson.obj().put("op", "browser-events").put("via", String.valueOf(existing)).put("started", false)
                    .put("cursor", host.hub().cursor());
        }
        if (!host.hub().enabled()) {
            return ProtoJson.obj().put("op", "browser-events").put("via", "none").put("started", false)
                    .put("note", "pkb_browser_events=off: no rows are kept or spilled");
        }
        BrowserProtocols.Served<String> served = host.protocols().serve("events", f.get("via"), backend -> {
            switch (backend) {
                case CDP -> Projectors.cdp(host, host.cdp(), host.hub());
                case BIDI -> Projectors.bidi(host, host.bidi(), host.hub());
                case PLAYWRIGHT -> playwright(host);
                default -> throw new tools.dscode.browser.UnsupportedProtocolOperation("events", backend.id(), null);
            }
            return backend.id();
        });
        host.stateMap().put("events.source", served.value());
        host.hub().primary(served.value());
        // E10: security, audits, service workers, storage, lifecycle and worker targets.
        MonitorCommands.attach(host, served.value());
        return ProtoJson.obj().put("op", "browser-events").put("via", served.value()).put("started", true)
                .put("cursor", host.hub().cursor());
    }

    private static Set<String> intersect(Set<String> a, Set<String> b) {
        Set<String> out = new LinkedHashSet<>(a);
        out.retainAll(b);
        return out;
    }

    private static void playwright(ProtoHost host) {
        BrowserEventHub hub = host.hub();
        PwBridge pw = host.pw();
        pw.call(connection -> {
            for (BrowserContext context : connection.browser().contexts()) {
                for (Page page : context.pages()) listen(page, hub);
                context.onPage(page -> listen(page, hub));
            }
            return null;
        });
        pw.listening(true);
    }

    static void listen(Page page, BrowserEventHub hub) {
        NetCommands.playwrightWs(page, hub);
        page.onConsoleMessage(message -> {
            ObjectNode r = hub.row("playwright", "console", message.type());
            r.put("level", Projectors.level(message.type())).put("text", message.text()).put("url", message.location());
            hub.add(r);
        });
        page.onPageError(error -> {
            ObjectNode r = hub.row("playwright", "error", "exception");
            r.put("level", "error").put("text", error);
            hub.add(r);
        });
        page.onRequest(request -> {
            ObjectNode r = hub.row("playwright", "net", "request");
            r.put("requestId", "pw:" + System.identityHashCode(request)).put("url", request.url()).put("method", request.method())
                    .put("text", request.resourceType());
            hub.add(r);
        });
        page.onRequestFinished(request -> {
            ObjectNode r = hub.row("playwright", "net", "finished");
            r.put("requestId", "pw:" + System.identityHashCode(request)).put("url", request.url());
            try {
                com.microsoft.playwright.Response response = request.response();
                if (response != null) r.put("status", response.status());
                double end = request.timing().responseEnd;
                if (end > 0) r.put("durationMs", Math.round(end));
            } catch (RuntimeException ignored) {
                // Timing is optional.
            }
            hub.add(r);
        });
        page.onRequestFailed(request -> {
            ObjectNode r = hub.row("playwright", "net", "failed");
            r.put("requestId", "pw:" + System.identityHashCode(request)).put("url", request.url()).put("level", "error")
                    .put("text", String.valueOf(request.failure()));
            hub.add(r);
        });
        page.onFrameNavigated(frame -> {
            ObjectNode r = hub.row("playwright", "nav", frame.parentFrame() == null ? "committed" : "frame-committed");
            r.put("url", frame.url());
            hub.add(r);
        });
        page.onDialog(dialog -> {
            ObjectNode r = hub.row("playwright", "dialog", "opened");
            r.put("text", dialog.message()).put("method", dialog.type());
            hub.add(r);
        });
    }

    static ObjectNode read(ProtoHost host, Map<String, String> f) throws Exception {
        Set<String> requested = kinds(f);
        String owner = f.containsKey("shared") ? null : ContextCommands.callerRun(f, host.run());
        if (owner != null) {
            // --kinds filters this reply. A run without --start also starts observing those kinds.
            host.hub().observe(owner, requested);
        }
        String via = ensureStarted(host, f).path("via").asText();
        int limit = parseInt(f.get("limit"), 200);
        boolean newest = !f.containsKey("follow") && parseInt(f.get("limit"), 0) > 0;
        long waitMs = Math.min(120_000, parseInt(f.get("wait-ms"), 0));
        long emptyCursor = cursorOf(f.get("since"), host);
        List<ObjectNode> rows = host.hub().read(owner, f.get("since"), requested, f.get("match"), f.get("level"),
                limit, waitMs, newest);
        if (f.containsKey("reveal")) {
            rows = rows.stream().map(ObjectNode::deepCopy).toList();
            MonitorCommands.reveal(host, rows);
        }
        ObjectNode out = ProtoJson.obj().put("op", "browser-events").put("schema", BrowserEventHub.SCHEMA).put("via", via);
        ArrayNode array = ProtoJson.MAPPER.createArrayNode();
        rows.forEach(array::add);
        out.set("rows", SnapView.projectJsonRows(array, f, EVENT_FIELDS));
        out.put("cursor", rows.isEmpty() ? emptyCursor : rows.get(rows.size() - 1).path("seq").asLong());
        return out;
    }

    private static long cursorOf(String since, ProtoHost host) {
        if (since != null && since.matches("\\d+")) return Long.parseLong(since);
        return host.hub().cursor();
    }

    static int parseInt(String value, int fallback) {
        try {
            return value == null || value.isBlank() ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException bad) {
            return fallback;
        }
    }

    static List<String> list(String raw) {
        return raw == null || raw.isBlank() ? List.of() : Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
