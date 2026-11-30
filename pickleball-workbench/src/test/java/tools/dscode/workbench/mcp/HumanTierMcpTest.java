package tools.dscode.workbench.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.control.protocol.LiveHostFile;
import tools.dscode.control.protocol.VerbTiers;
import tools.dscode.workbench.WorkbenchController;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An H client uses human-tier MCP tools and does not use control-tier {@code call}.
 * The fake start host is the same session path as {@link SharedSessionMcpTest}.
 */
class HumanTierMcpTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> HUMAN_TOOLS = List.of(
            "workbench_snap",
            "workbench_find",
            "workbench_act",
            "workbench_wait",
            "workbench_wait_for",
            "workbench_chat_read",
            "workbench_explain",
            "workbench_capture",
            "workbench_screenshot",
            "workbench_doctor",
            "workbench_help",
            "workbench_input",
            "workbench_aria_snap",
            "workbench_browser_screenshot"
    );
    private static final List<String> CONTROL_TOOLS = List.of(
            "workbench_form_fill",
            "workbench_navigate",
            "workbench_eval",
            "workbench_agent_command",
            "workbench_chat_turn",
            "workbench_start",
            "workbench_panel_open",
            "workbench_chat_send",
            "call",
            "click",
            "type",
            "snapshot"
    );

    @TempDir
    Path project;

    @Test
    void humanClientUsesPageToolsAndRefusesControlTier() throws Exception {
        AtomicReference<String> command = new AtomicReference<>("");
        AtomicReference<String> verb = new AtomicReference<>("");
        HttpServer start = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        start.createContext("/v1/agent/command", exchange -> {
            command.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"exit\":0,\"body\":{\"ok\":true,\"op\":\"snap\",\"items\":[]}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        start.createContext("/v1/verb", exchange -> {
            verb.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"exit\":0,\"out\":\"ok\",\"err\":\"\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        start.start();
        WorkbenchController controller = new WorkbenchController(project);
        try {
            LiveHostFile.write(project, new LiveHostFile.Host(
                    "http://127.0.0.1:" + start.getAddress().getPort(),
                    "start-token",
                    start.getAddress().getPort(),
                    ProcessHandle.current().pid(),
                    0L,
                    "start-session",
                    true,
                    "chrome",
                    true,
                    "",
                    true,
                    1L,
                    1L
            ));
            WorkbenchMcpTools human = new WorkbenchMcpTools(controller, JSON, VerbTiers.HUMAN);
            Set<String> advertised = human.specifications().stream()
                    .map(spec -> spec.tool().name())
                    .collect(Collectors.toSet());
            assertTrue(advertised.contains("workbench_wait"), advertised.toString());
            assertTrue(advertised.containsAll(HUMAN_TOOLS), advertised.toString());
            for (String name : advertised) {
                assertEquals(VerbTiers.HUMAN, VerbTiers.toolTier(name), name);
                assertTrue(human.specifications().stream()
                        .filter(spec -> name.equals(spec.tool().name()))
                        .findFirst()
                        .orElseThrow()
                        .tool()
                        .description()
                        .contains("Tier: human."), name);
            }
            for (String banned : CONTROL_TOOLS) {
                assertFalse(advertised.contains(banned), banned);
            }

            WorkbenchMcpTools full = new WorkbenchMcpTools(controller, JSON);
            assertTrue(full.specifications().stream().anyMatch(spec -> "workbench_form_fill".equals(spec.tool().name())));
            assertTrue(full.names().contains("workbench_form_fill"));

            @SuppressWarnings("unchecked")
            Map<String, Object> snap = (Map<String, Object>) human.call("workbench_snap", Map.of(
                    "session", "start-session"
            ));
            assertEquals(Boolean.TRUE, snap.get("ok"));
            assertTrue(command.get().contains("\"op\":\"snap\""), command.get());
            assertFalse(command.get().contains("\"op\":\"call\""), command.get());

            command.set("");
            human.call("workbench_act", Map.of(
                    "session", "start-session",
                    "kind", "type",
                    "query", "Message",
                    "value", "hello",
                    "purpose", "message"
            ));
            assertTrue(command.get().contains("\"op\":\"act\""), command.get());
            assertTrue(command.get().contains("\"kind\":\"type\""), command.get());
            assertTrue(command.get().contains("\"query\":\"Message\""), command.get());
            assertTrue(command.get().contains("\"purpose\":\"message\""), command.get());
            assertFalse(command.get().contains("\"op\":\"call\""), command.get());

            command.set("");
            human.call("workbench_wait", Map.of(
                    "session", "start-session",
                    "condition", "new-message",
                    "since", "c.4",
                    "from", "agent",
                    "timeout", 3
            ));
            assertTrue(command.get().contains("\"op\":\"wait\""), command.get());
            assertTrue(command.get().contains("\"condition\":\"new-message\""), command.get());
            assertTrue(command.get().contains("\"since\":\"c.4\""), command.get());
            assertTrue(command.get().contains("\"from\":\"agent\""), command.get());
            assertTrue(command.get().contains("\"timeout\":\"3\""), command.get());
            assertFalse(command.get().contains("\"op\":\"call\""), command.get());

            command.set("");
            human.call("workbench_chat_read", Map.of(
                    "session", "start-session",
                    "last", 5,
                    "markRead", true
            ));
            assertTrue(command.get().contains("\"op\":\"chat-read\""), command.get());
            assertTrue(command.get().contains("\"last\":\"5\""), command.get());
            assertTrue(command.get().contains("\"mark-read\":\"true\""), command.get());

            for (String tool : List.of(
                    "workbench_explain", "workbench_capture", "workbench_screenshot", "workbench_wait_for")) {
                command.set("");
                Map<String, Object> args = new LinkedHashMap<>();
                args.put("session", "start-session");
                args.put("target", "browser:auto");
                if (tool.endsWith("capture") || tool.endsWith("screenshot")) args.put("out", "page.png");
                if ("workbench_wait_for".equals(tool)) args.put("condition", "visible");
                human.call(tool, args);
                String op = tool.substring("workbench_".length()).replace('_', '-');
                assertTrue(command.get().contains("\"op\":\"" + op + "\""), tool + " " + command.get());
                assertFalse(command.get().contains("\"op\":\"call\""), command.get());
            }

            command.set("");
            @SuppressWarnings("unchecked")
            Map<String, Object> doctor = (Map<String, Object>) human.call("workbench_doctor", Map.of("prune", true));
            assertEquals(0, ((Number) doctor.get("exit")).intValue());
            assertTrue(verb.get().contains("\"verb\":\"doctor\""), verb.get());
            assertTrue(verb.get().contains("\"prune\":\"true\""), verb.get());
            assertEquals("", command.get());

            verb.set("");
            human.call("workbench_help", Map.of("verb", "act"));
            assertTrue(verb.get().contains("\"verb\":\"help\""), verb.get());
            assertTrue(verb.get().contains("\"args\":\"act\""), verb.get());

            String before = command.get();
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> human.call("workbench_form_fill", Map.of("session", "start-session", "fields", "name=Ann")));
            assertTrue(refused.getMessage().contains("control-tier"), refused.getMessage());
            assertTrue(refused.getMessage().contains("human-tier"), refused.getMessage());
            assertEquals(before, command.get());

            IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                    () -> human.call("workbench_not_a_tool", Map.of()));
            assertTrue(unknown.getMessage().contains("Unknown Workbench tool"), unknown.getMessage());
            assertFalse(unknown.getMessage().contains("control-tier"), unknown.getMessage());
        } finally {
            controller.close();
            start.stop(0);
        }
    }
}
