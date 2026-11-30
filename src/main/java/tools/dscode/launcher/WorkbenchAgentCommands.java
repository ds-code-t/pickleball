package tools.dscode.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import tools.dscode.common.agentcontrol.AgentControl;
import tools.dscode.common.agentfast.CompactReply;
import tools.dscode.common.coordination.AgentCoordination;
import tools.dscode.common.reporting.diagnostic.ConsumerMavenTestRunner;
import tools.dscode.common.reporting.diagnostic.LastDiscoverSnapshot;
import tools.dscode.control.protocol.DiagnosticQuery;
import tools.dscode.control.protocol.PickleballLocalStore;
import tools.dscode.control.protocol.RunConfigs;
import tools.dscode.control.protocol.SessionDescriptor;
import tools.dscode.control.protocol.SessionDescriptorWriter;
import tools.dscode.control.protocol.WorkbenchFeatureIndex;
import tools.dscode.control.protocol.OutputFormatter;
import tools.dscode.control.protocol.SecretRedactor;
import tools.dscode.control.protocol.Workspace;
import tools.dscode.testengine.PKB_props;
import tools.dscode.testengine.WorkspaceSeed;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Agent-facing Workbench verbs that run in the consumer JVM (not the controller JAR). */
public final class WorkbenchAgentCommands {
    /**
     * Flags read from the raw argument vector rather than {@link WorkbenchCommandLine.Parsed} fields.
     */
    static final List<String> MAJOR_FLAGS = WorkbenchCliFlags.AGENT;
    private static final java.util.Set<String> KNOWN_FINISH_STATUSES = java.util.Set.of(
            "PASSED", "FAILED", "EMPTY", "TIMEOUT", "STOPPED"
    );

    private WorkbenchAgentCommands() {
    }

    private static boolean agentControlCommand(String command) {
        if (command == null) return false;
        return switch (command) {
            case "observe", "launch", "windows", "tabs",
                 "chat-send", "chat-history", "chat-poll", "chat-read",
                 "highlight", "unhighlight",
                 "overlay", "overlay-poll", "overlay-remove",
                 "label", "unlabel", "border", "unborder",
                 "arrow", "unarrow", "step-badge", "unstep-badge",
                 "magnifier", "unmagnifier", "spotlight", "unspotlight",
                 "html-write", "html-replace", "html-insert", "html-remove", "html-cleanup",
                 "popup-open", "popup-status", "popup-close",
                 "ui-apply", "ui-poll", "ui-catalog",
                 "guide", "guide-next", "guide-back", "guide-done", "ask", "ask-answer",
                 "panel-open", "panel-close", "panel-state",
                 "capture-scenario",
                 "capture-steps",
                 "record",
                 "screenshot", "selftest",
                 "snap", "find", "act", "form-fill", "wait", "wait-for", "watch", "explain", "capture", "attach", "eval", "frame", "upload", "navigate",
                 "ask-and-wait", "answer-wait", "wait-any", "pin", "toast", "checklist", "ui", "ref",
                 "chat-turn", "ui-verify" -> true;
            default -> false;
        };
    }

    /** The CLI-side human-lock gate; AgentControl applies the same check to MCP and Workbench calls. */
    private static String humanLockRefusal(WorkbenchCommandLine.Parsed parsed, String[] argv, boolean auditOverride) {
        return humanLockRefusal(parsed.project(), parsed, argv, auditOverride);
    }

    static String humanLockRefusal(Path project, WorkbenchCommandLine.Parsed parsed, String[] argv, boolean auditOverride) {
        String command = parsed.command();
        if (command == null || "start".equals(command)) return null;
        Map<String, String> args = new LinkedHashMap<>();
        String kind = flag(parsed, "--kind");
        if (kind != null) args.put("kind", kind);
        if ("input".equals(command)) {
            // Use the same --actions value that ProtoVerbs will execute.
            String actions = PwCommand.flags(argv).get("actions");
            if (actions != null) args.put("actions", actions);
        }
        String override = flag(parsed, "--human-override");
        if (override != null) args.put("human-override", override);
        return tools.dscode.common.agentcontrol.HumanLock.check(project, parsed.coordination().runId(), command, args, agentIdOf(parsed), auditOverride);
    }

    private static boolean humanRequested(WorkbenchCommandLine.Parsed parsed) {
        String[] tokens = parsed.forwarded();
        if (tokens != null) {
            for (String token : tokens) {
                if ("--human".equals(token)) return true;
                if (token != null && token.startsWith("--human=")) {
                    String value = token.substring("--human=".length()).trim();
                    return !"off".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value);
                }
            }
        }
        String mode = null;
        if (parsed.runVars() != null) {
            for (String assignment : parsed.runVars()) {
                if (assignment != null && assignment.startsWith("pkb_human_mode=")) mode = assignment.substring("pkb_human_mode=".length());
            }
        }
        if (mode == null) mode = System.getenv("pkb_human_mode");
        return mode != null && ("on".equalsIgnoreCase(mode.trim()) || "true".equalsIgnoreCase(mode.trim()));
    }

    private static String agentIdOf(WorkbenchCommandLine.Parsed parsed) {
        String id = parsed.coordination() == null ? null : parsed.coordination().agentId();
        return id == null ? "" : id;
    }

    /** session-mode --human=on|off turns the human lock on an existing session on or off. */
    private static int sessionMode(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            return sessionModeOrThrow(parsed, out, err);
        } catch (java.io.IOException failure) {
            err.println(WorkbenchCliHelp.structured("session-mode failed: " + failure.getMessage(), "check .pickleball is writable").stripTrailing());
            return 1;
        }
    }

    private static int sessionModeOrThrow(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) throws java.io.IOException {
        String human = flag(parsed, "--human");
        String runId = parsed.coordination().runId();
        if (human == null || human.isBlank()) {
            boolean on = tools.dscode.common.agentcontrol.HumanLock.locked(parsed.project(), runId);
            printSessionMode(out, err, on ? "on" : "off", runId, false);
            return 0;
        }
        String value = human.trim().toLowerCase(java.util.Locale.ROOT);
        if (!value.matches("on|off|true|false")) {
            err.println(WorkbenchCliHelp.structured("session-mode --human must be on or off", "session-mode --human=on|off [--run-id=<id>]").stripTrailing());
            return 2;
        }
        boolean on = "on".equals(value) || "true".equals(value);
        if (on) tools.dscode.common.agentcontrol.HumanLock.lock(parsed.project(), runId, agentIdOf(parsed));
        else tools.dscode.common.agentcontrol.HumanLock.unlock(parsed.project(), runId);
        printSessionMode(out, err, on ? "on" : "off", runId, on && (runId == null || runId.isBlank()));
        return 0;
    }

    /**
     * Prints the session-mode object. Turning the lock on with no run id warns that the lock
     * applies to the default run id. The warning is not an {@code error:} line, and the exit stays 0.
     */
    private static void printSessionMode(PrintStream out, PrintStream err, String human, String runId, boolean warn) throws java.io.IOException {
        String caller = runId == null || runId.isBlank() ? "session" : runId.trim();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("op", "session-mode");
        body.put("human", human);
        body.put("tier", "control");
        body.put("caller", caller);
        out.println(JSON.writeValueAsString(body));
        if (!warn) return;
        err.println("warning: the human lock applies to the default run id");
        err.println("fix: --run-id=<helper>");
    }

    public static int run(String[] args, PrintStream out, PrintStream err) {
        WorkbenchSpeed.enableDirect();
        try {
            return run(args, out, err, ConsumerMavenTestRunner::run);
        } finally {
            WorkbenchSpeed.clearDirect();
        }
    }

    static int run(
            String[] args,
            PrintStream out,
            PrintStream err,
            MavenRunner maven
    ) {
        WorkbenchCommandLine.Parsed parsed;
        try {
            parsed = WorkbenchCommandLine.parse(args);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        }
        SecretRedactor.noteAssignments(parsed.runVars());
        noteWorkspaceSecrets(parsed);
        RunVarOverrides.publish(parsed.project(), parsed.runVars());
        PrintStream safeOut = OutputFormatter.wrap(out);
        PrintStream safeErr = OutputFormatter.wrap(err);
        // E8: find --role on a CDP or BiDi endpoint, act --aria-ref, and snap --aria go to the protocol host.
        // A live start host (browser:auto) keeps find --role on the page tree so the hit id is a short id.
        String routed = "find".equals(parsed.command()) && hasFlagOrValue(args, "--role") && protocolLocator(args) ? "find-role"
                : "act".equals(parsed.command()) && hasFlagOrValue(args, "--aria-ref") ? "aria-act"
                : "snap".equals(parsed.command()) && hasFlagOrValue(args, "--aria") ? "aria-snap" : null;
        boolean protocolUpload = "upload".equals(parsed.command())
                && java.util.Arrays.stream(args).anyMatch(a -> a.startsWith("--via=") || a.equals("--on-dialog"));
        boolean attachRoute = "attach".equals(parsed.command()) && BrowserAttach.handles(args);
        boolean uiPage = "ui".equals(parsed.command()) && hasToken(parsed.forwarded(), "page");
        boolean dispatcherAudits = agentControlCommand(parsed.command())
                && routed == null && !protocolUpload && !attachRoute && !uiPage;
        String humanRefusal = humanLockRefusal(parsed, args, !dispatcherAudits);
        if (humanRefusal != null) {
            safeErr.println(humanRefusal);
            return 2;
        }
        if ("bidi".equals(parsed.command())) {
            return BidiSessionForward.deliver(parsed.project(), args, safeOut, safeErr);
        }
        if (attachRoute) {
            // D13: --cdp-endpoint, --extension, --endpoint, --selenium, --discover; CDP routes end in attach --target=browser:cdp=.
            return BrowserAttach.run(args, parsed.project(), safeOut, safeErr, next -> run(next, out, err, maven));
        }
        String refind = flag(parsed, "--refind");
        if (refind != null && !List.of("chain", "identity", "off").contains(refind.trim().toLowerCase(java.util.Locale.ROOT))) {
            safeErr.println("error: --refind must be chain or off\nfix: pass --refind=chain to re-find a stale ref through its identity chain");
            return 2;
        }
        String identity = flag(parsed, "--identity");
        if (identity != null) {
            try {
                dev.domengine.snapshot.IdentityChain.load(identity);
            } catch (RuntimeException invalid) {
                safeErr.println("error: --identity is not an identity chain\nfix: pass a recorded chain array, an {chain} object, or a file holding one");
                return 2;
            }
        }
        if (routed != null) {
            String[] hop = args.clone();
            for (int i = 0; i < hop.length; i++) {
                if (hop[i].equals(parsed.command())) {
                    hop[i] = routed;
                    break;
                }
            }
            if (!hop[0].equals(routed)) {
                String[] front = new String[hop.length + 1];
                front[0] = routed;
                System.arraycopy(hop, 0, front, 1, hop.length);
                hop = front;
            }
            return ProtoVerbs.run(hop, parsed.project(), safeOut, safeErr);
        }
        // E7: upload with --via or --on-dialog goes to the protocol host (BiDi input.setFiles, Playwright setInputFiles, CDP).
        if ("upload".equals(parsed.command())) {
            if (protocolUpload) {
                return ProtoVerbs.run(args, parsed.project(), safeOut, safeErr);
            }
            if (flag(parsed, "--selector") != null && flag(parsed, "--query") == null && flag(parsed, "--ref") == null) {
                safeErr.print(WorkbenchCliHelp.structured("upload --selector requires --via",
                        "upload --selector=<css> --via=cdp --file=<path>"));
                return 2;
            }
        }
        Integer live = forwardLiveControl(parsed, safeOut, safeErr);
        if (live != null) return live;
        try {
            if ("input".equals(parsed.command()) && "block".equals(word(parsed, 0))) {
                return inputBlock(parsed, safeOut, safeErr);
            }
            if ("lease".equals(parsed.command())) {
                return leaseCommand(parsed, safeOut, safeErr);
            }
            if (uiPage) {
                return uiPage(parsed, safeOut, safeErr);
            }
            if (agentControlCommand(parsed.command())) return agentControl(parsed, safeOut, safeErr);
            return switch (parsed.command()) {
                case "session-mode" -> sessionMode(parsed, safeOut, safeErr);
                case "inject" -> injectSession(parsed, safeOut, safeErr);
                case "spine" -> spineSession(parsed, safeOut, safeErr);
                case "chat" -> chat(parsed, safeOut, safeErr);
                case "point" -> point(parsed, safeOut, safeErr);
                case "progress" -> progress(parsed, safeOut, safeErr);
                case "setup" -> SetupCommand.run(parsed, safeOut, safeErr);
                case "relaunch-with-debug" -> RelaunchWithDebug.run(parsed, safeOut, safeErr);
                case "pw", "cdp" -> PwCommand.run(args, parsed.project(), safeOut, safeErr);
                // proto verbs
                case "browser-events", "errors", "logpoint", "net", "net-body", "har", "net-route", "net-unroute", "net-block", "net-headers", "net-auth", "ws-route", "net-cache", "security", "csp", "emulate", "clock", "permissions", "context-new", "context-list", "context-close", "tab-new", "tab-activate", "page-history", "print", "storage", "storage-state", "downloads", "dialogs", "drop", "input", "aria-snap", "webauthn", "extension", "webmcp", "perf", "memory", "audits", "sw", "screencast", "share-browser", "optional-install", "optional-uninstall", "optional-list", "audit", "bridge"  -> ProtoVerbs.run(args, parsed.project(), parsed.coordination().runId(), safeOut, safeErr);
                case "export-guidance" -> exportGuidance(parsed, safeOut, safeErr);
                case "start" -> {
                    int started = ConsumerReadyCommands.start(parsed, safeOut, safeErr);
                    if (started == 0 && humanRequested(parsed)) {
                        try {
                            tools.dscode.common.agentcontrol.HumanLock.lock(parsed.project(), parsed.coordination().runId(), agentIdOf(parsed));
                            safeOut.println("human=on");
                        } catch (java.io.IOException failure) {
                            safeErr.println(WorkbenchCliHelp.structured("could not record human mode: " + failure.getMessage(),
                                    "session-mode --human=on").stripTrailing());
                            yield 1;
                        }
                    }
                    yield started;
                }
                case "call" -> CompositeCommands.call(parsed, safeOut, safeErr);
                case "execute-steps" -> CompositeCommands.executeSteps(parsed, safeOut, safeErr);
                case "doctor" -> ConsumerReadyCommands.doctor(parsed, safeOut, safeErr);
                case "chat_wait" -> ConsumerReadyCommands.chatWait(parsed, safeOut, safeErr);
                case "history-summary" -> ConsumerReadyCommands.historySummary(parsed, safeOut, safeErr);
                case "history-query" -> query(parsed, safeOut, safeErr);
                case "entity-lookup" -> ConsumerReadyCommands.entityLookup(parsed, safeOut, safeErr);
                case "open-run" -> ConsumerReadyCommands.openRun(parsed, safeOut, safeErr);
                case "bridge-health" -> ConsumerReadyCommands.bridgeHealth(parsed, safeOut, safeErr);
                case "hint", "discover-hint" -> hint(parsed, safeOut, safeErr);
                case "resolve-runvars" -> resolveRunVars(parsed, safeOut);
                case "workspace-show" -> workspaceShow(parsed, safeOut, safeErr);
                case "workspace-edit" -> workspaceEdit(parsed, safeOut, safeErr);
                case "workspace-seed" -> workspaceSeed(parsed, safeOut, safeErr);
                case "discover" -> {
                    Integer rejected = rejectStepTimeout(parsed, safeErr);
                    if (rejected != null) yield rejected;
                    yield parsed.planOnly() ? plan(parsed, safeOut, safeErr) : discover(parsed, safeOut, safeErr, maven);
                }
                case "confirm" -> {
                    Integer rejected = rejectStepTimeout(parsed, safeErr);
                    if (rejected != null) yield rejected;
                    yield parsed.planOnly() ? plan(parsed, safeOut, safeErr) : confirm(parsed, safeOut, safeErr, maven);
                }
                case "plan" -> plan(parsed, safeOut, safeErr);
                case "validate" -> WorkbenchValidate.run(
                        parsed.project(),
                        parsed.tags(),
                        parsed.name(),
                        parsed.coordination().runId(),
                        parsed.maxSteps(),
                        parsed.allSteps(),
                        true,
                        safeOut,
                        safeErr
                );
                case "short-log" -> shortLog(parsed, safeOut, safeErr);
                case "note" -> note(parsed, safeOut, safeErr);
                case "inbox" -> inbox(parsed, safeOut, safeErr);
                case "finish" -> finish(parsed, safeOut, safeErr);
                case "presence" -> presence(parsed, safeOut, safeErr);
                case "post" -> post(parsed, safeOut, safeErr);
                case "history" -> history(parsed, safeOut, safeErr);
                case "gc-runs" -> gcRuns(parsed, safeOut, safeErr);
                case "gc-versions" -> gcVersions(parsed, safeOut, safeErr);
                case "use-version" -> useVersion(parsed, safeOut, safeErr);
                case "controller-start", "controller-stop", "controller-status", "controller-ping" ->
                        controllerClient(args, safeErr);
                case "inspect-page" -> inspectPage(parsed, safeOut, safeErr);
                case "find-element" -> findElement(parsed, safeOut, safeErr);
                case "query" -> query(parsed, safeOut, safeErr);
                case "session-list" -> sessionList(parsed, safeOut, safeErr);
                case "session-info" -> sessionInfo(parsed, safeOut, safeErr);
                case "session-hold" -> sessionHold(parsed, safeOut, safeErr, true);
                case "session-release" -> sessionHold(parsed, safeOut, safeErr, false);
                case "help" -> help(args, safeOut, safeErr);
                default -> {
                    safeErr.print(WorkbenchCliHelp.unknown(parsed.command()));
                    yield 2;
                }
            };
        } catch (RuntimeException failure) {
            safeErr.println("Workbench " + parsed.command() + " failed: " + WorkbenchCliErrors.explain(failure));
            return 1;
        } finally {
            SecretRedactor.clear();
        }
    }

    private static void noteWorkspaceSecrets(WorkbenchCommandLine.Parsed parsed) {
        if (parsed.project() == null) return;
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) return;
        Path workspace = Workspace.directory(parsed.project(), runId);
        if (!Workspace.exists(workspace)) return;
        try {
            SecretRedactor.noteAll(Workspace.readRunVars(workspace));
        } catch (RuntimeException ignored) {
            // The command's own read reports "Workbench <command> failed:".
        }
    }

    private static int controllerClient(String[] args, PrintStream err) {
        try {
            return PkbMain.run(args);
        } catch (Exception failure) {
            err.println("error: " + (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
            err.println("fix: controller-start");
            return 1;
        }
    }

    /**
     * {@code inject}, {@code input block}, {@code lease}, and agent {@code input}
     * run in the JVM that holds the page when a live bridge is up. No bridge keeps
     * the local handlers, including protocol {@code input}.
     */
    private static Integer forwardLiveControl(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        String command = parsed.command();
        String op;
        Map<String, String> args = new LinkedHashMap<>();
        if ("inject".equals(command)) {
            op = "inject";
            String mode = word(parsed, 0);
            if (mode != null) args.put("mode", mode);
            String mutate = flag(parsed, "--mutate");
            if (mutate != null && !mutate.isBlank()) args.put("mutate", mutate);
        } else if ("lease".equals(command)) {
            op = "lease";
            String action = word(parsed, 0);
            if (action != null) args.put("action", action);
            String target = flag(parsed, "--target");
            if (target != null) args.put("target", target);
        } else if ("input".equals(command) && "block".equals(word(parsed, 0))) {
            op = "input-block";
            if (hasFlag(parsed.forwarded(), "--on")) args.put("on", "true");
            if (hasFlag(parsed.forwarded(), "--off")) args.put("off", "true");
        } else if ("input".equals(command)) {
            // HCR-03/63: --actions and --release are W3C action chains. They run in the protocol
            // host (ProtoVerbs), not the live page's --text typer, which only knows --text.
            if (flag(parsed, "--actions") != null || hasFlag(parsed, "--release")) return null;
            op = "input";
            String text = parsed.coordination() == null ? null : parsed.coordination().text();
            if (text == null || text.isBlank()) text = flag(parsed, "--text");
            if (text != null) args.put("text", text);
            String at = flag(parsed, "--at");
            if (at != null) args.put("at", at);
        } else {
            return null;
        }
        String session = flag(parsed, "--session");
        if (session != null && !session.isBlank()) args.put("session", session);
        String agent = holder(parsed);
        args.put("agent", agent);
        java.util.Optional<tools.dscode.control.protocol.LiveBridgeFile.Bridge> bridge =
                pageTargetFor(parsed.project(), session, op, args);
        if (bridge.isEmpty()) return null;
        tools.dscode.common.agentfast.AgentForward.Posted posted = tools.dscode.common.agentfast.AgentForward.post(
                bridge.get(),
                op,
                args,
                List.of(),
                parsed.project(),
                boundRunId(parsed),
                agent
        );
        if (posted.error() != null && !posted.error().isBlank()) {
            err.println(posted.error());
            return posted.exit() == 0 ? 1 : posted.exit();
        }
        String printed = tools.dscode.common.agentfast.AgentEnvelope.ensure(
                tools.dscode.common.agentfast.ReplyFields.restamp(posted.bodyJson(), 0),
                op,
                0,
                parsed.project(),
                boundRunId(parsed)
        );
        out.println(QuietWarnings.dropNoise(printed));
        if (posted.exit() != 0) {
            String error = "agent command failed";
            try {
                var node = JSON.readTree(posted.bodyJson() == null ? "{}" : posted.bodyJson());
                if (node.has("error") && !node.get("error").isNull()) error = node.get("error").asText(error);
                if (node.has("fix") && !node.get("fix").isNull() && !error.contains("fix:")) {
                    error = error + "\nfix: " + node.get("fix").asText();
                }
            } catch (java.io.IOException ignored) {
                // The body is already printed.
            }
            err.print(failureLine(error, op));
        }
        return posted.exit();
    }

    private static int injectSession(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            String mode = word(parsed, 0);
            if (!"on".equals(mode) && !"off".equals(mode)) {
                err.print(WorkbenchCliHelp.structured("inject needs on or off", "inject on --session=<id>"));
                return 2;
            }
            String session = flag(parsed, "--session");
            boolean enabled = "on".equals(mode);
            tools.dscode.common.agentcontrol.SpineSession.setInject(parsed.project(), session, enabled, holder(parsed));
            Map<String, Object> body = tools.dscode.common.agentcontrol.SpineSession.envelope(
                    parsed.project(), session, agentIdOf(parsed), "inject");
            out.println(JSON.writeValueAsString(body));
            return 0;
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        } catch (IOException failure) {
            err.print(WorkbenchCliHelp.structured("inject failed: " + failure.getMessage(), "spine session new"));
            return 1;
        }
    }

    private static int spineSession(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            String action = word(parsed, 1);
            if (!"session".equals(word(parsed, 0)) || action == null) {
                err.print(WorkbenchCliHelp.structured("spine session needs new, show, or end", "spine session new"));
                return 2;
            }
            String session = flag(parsed, "--session");
            String agent = agentIdOf(parsed);
            if ("new".equals(action)) {
                tools.dscode.common.agentcontrol.SpineSession.create(parsed.project(), agent);
                session = null;
            } else if ("end".equals(action)) {
                Map<String, Object> ended = tools.dscode.common.agentcontrol.SpineSession.envelope(
                        parsed.project(), session, agent, "spine session");
                tools.dscode.common.agentcontrol.SpineSession.end(parsed.project(), session);
                ended.put("ended", true);
                out.println(JSON.writeValueAsString(ended));
                return 0;
            } else if (!"show".equals(action)) {
                err.print(WorkbenchCliHelp.structured("spine session needs new, show, or end", "spine session new"));
                return 2;
            }
            Map<String, Object> body = tools.dscode.common.agentcontrol.SpineSession.envelope(
                    parsed.project(), session, agent, "spine session");
            out.println(JSON.writeValueAsString(body));
            return 0;
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        } catch (IOException failure) {
            err.print(WorkbenchCliHelp.structured("spine session failed: " + failure.getMessage(), "spine session new"));
            return 1;
        }
    }

    private static int leaseCommand(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            String action = word(parsed, 0);
            if (!"take".equals(action) && !"release".equals(action)) {
                err.println("error: lease needs take or release\nfix: lease take --target=ui|browser|both --session=<id>");
                return 2;
            }
            String session = flag(parsed, "--session");
            String target = flag(parsed, "--target");
            String id = tools.dscode.common.agentcontrol.SpineSession.required(parsed.project(), session);
            String agent = holder(parsed);
            if ("take".equals(action)) {
                LeaseHold.takeControl(parsed.project(), id, target, agent);
            } else {
                LeaseHold.releaseControl(parsed.project(), id, target);
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("session", id);
            body.put("target", target == null ? "" : target.trim());
            body.put("holder", agent);
            return printEnvelope(parsed.project(), id, agent, "lease " + action, body, out);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        } catch (IOException failure) {
            err.print(WorkbenchCliHelp.structured("lease failed: " + failure.getMessage(), "lease take --target=ui|browser|both --session=<id>"));
            return 1;
        }
    }

    private static int inputBlock(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            boolean on = hasFlag(parsed.forwarded(), "--on");
            boolean off = hasFlag(parsed.forwarded(), "--off");
            if (on == off) {
                err.println("error: input block needs --on or --off\nfix: input block --session=<id> --on");
                return 2;
            }
            String session = flag(parsed, "--session");
            String id = tools.dscode.common.agentcontrol.SpineSession.required(parsed.project(), session);
            if (on && !tools.dscode.common.agentcontrol.SpineSession.injectEnabled(parsed.project(), id)) {
                err.println("error: input block needs an injected session\nfix: inject on");
                return 2;
            }
            tools.dscode.common.agentcontrol.HumanLock.blockInput(parsed.project(), id, on);
            tools.dscode.browser.BrowserLog.info("facade", (on ? "input block on " : "input block off ") + id);
            String agent = holder(parsed);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("session", id);
            body.put("inputBlocked", on);
            return printEnvelope(parsed.project(), id, agent, "input block", body, out);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        } catch (IOException failure) {
            err.print(WorkbenchCliHelp.structured("input block failed: " + failure.getMessage(), "inject on"));
            return 1;
        }
    }

    private static int uiPage(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            String session = flag(parsed, "--session");
            String id = tools.dscode.common.agentcontrol.SpineSession.required(parsed.project(), session);
            LeaseHold.require(parsed.project(), id, "ui", holder(parsed));
            String pageName = parsed.name();
            if (pageName == null || pageName.isBlank()) pageName = flag(parsed, "--name");
            if (pageName == null || pageName.isBlank() || pageName.indexOf('/') >= 0 || pageName.indexOf('\\') >= 0 || pageName.contains("..")) {
                err.println("error: ui page needs --name\nfix: ui page --session=<id> --name=<name> --html-file=<path>");
                return 2;
            }
            String htmlFlag = flag(parsed, "--html-file");
            if (htmlFlag == null || htmlFlag.isBlank()) {
                err.println("error: ui page needs --html-file\nfix: ui page --session=<id> --name=<name> --html-file=<path>");
                return 2;
            }
            Path htmlPath = Path.of(htmlFlag);
            if (!htmlPath.isAbsolute()) htmlPath = parsed.project().resolve(htmlPath);
            if (!Files.isRegularFile(htmlPath)) {
                err.println("error: html file is missing\nfix: ui page --session=<id> --name=<name> --html-file=<path>");
                return 2;
            }
            String html = Files.readString(htmlPath, StandardCharsets.UTF_8);
            List<String> outside = VerbCatalog.outsideCatalog(html);
            if (!outside.isEmpty()) {
                err.println("error: generated page calls a URL outside the catalog (" + outside.get(0) + ")\n"
                        + "fix: post only to a catalog verb");
                return 2;
            }
            Path written = parsed.project().resolve(".pickleball").resolve("workbench-ui").resolve("generated").resolve(id).resolve(pageName + ".html");
            Files.createDirectories(written.getParent());
            Files.writeString(written, html, StandardCharsets.UTF_8);
            tools.dscode.engine.EngineLog.log(parsed.project(), "host", "ui", "page " + pageName);
            String agent = holder(parsed);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("session", id);
            body.put("name", pageName);
            return printEnvelope(parsed.project(), id, agent, "ui page", body, out);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        } catch (IOException failure) {
            err.print(WorkbenchCliHelp.structured("ui page failed: " + failure.getMessage(), "ui page --session=<id> --name=<name> --html-file=<path>"));
            return 1;
        }
    }

    private static String holder(WorkbenchCommandLine.Parsed parsed) {
        String agent = agentIdOf(parsed);
        return agent == null || agent.isBlank() ? tools.dscode.common.agentcontrol.SpineSession.DEFAULT_AGENT : agent;
    }

    private static int chat(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            String action = word(parsed, 0);
            String runId = spineRunId(parsed);
            String agent = agentIdOf(parsed);
            String channel = flag(parsed, "--channel");
            if ("send".equals(action)) {
                String text = parsed.coordination() == null ? null : parsed.coordination().text();
                if (text == null || text.isBlank()) text = flag(parsed, "--text");
                if (text == null || text.isBlank()) {
                    err.print(WorkbenchCliHelp.structured("chat send requires --text", "chat send --text=<message>"));
                    return 2;
                }
                Map<String, Object> message = tools.dscode.common.agentcontrol.ChatChannel.send(
                        parsed.project(), runId, channel, text, flag(parsed, "--ref"), flag(parsed, "--action"), agent);
                AgentControl.showStoredChat(message);
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("channel", message.get("channel"));
                body.put("ref", message.get("ref"));
                body.put("action", message.get("action"));
                body.put("message", message);
                return printEnvelope(parsed.project(), runId, agent, "chat", body, out);
            }
            if (action != null && !"list".equals(action)) {
                err.print(WorkbenchCliHelp.structured("chat needs send, list, or --follow", "chat list"));
                return 2;
            }
            if (hasFlag(parsed, "--follow")) {
                long wait = followWaitMs(flag(parsed, "--timeout"));
                if (flag(parsed, "--timeout") == null) wait = 10_000L;
                long end = System.nanoTime() + wait * 1_000_000L;
                String resolved = tools.dscode.common.agentcontrol.ChatChannel.resolve(parsed.project(), channel);
                java.util.Set<String> seen = new java.util.HashSet<>();
                boolean replay = "0".equals(flag(parsed, "--after"));
                boolean primed = replay;
                int printed = 0;
                while (true) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedException("chat follow interrupted");
                    }
                    List<Map<String, Object>> messages = tools.dscode.common.agentcontrol.ChatChannel.list(
                            parsed.project(), runId, channel);
                    if (!primed) {
                        for (Map<String, Object> message : messages) seen.add(chatKey(resolved, message));
                        primed = true;
                    }
                    for (Map<String, Object> message : messages) {
                        if (!seen.add(chatKey(resolved, message))) continue;
                        Map<String, Object> one = new LinkedHashMap<>();
                        one.put("channel", resolved);
                        one.put("message", message);
                        printEnvelope(parsed.project(), runId, agent, "chat", one, out);
                        if (out != null) out.flush();
                        printed++;
                    }
                    long remaining = end - System.nanoTime();
                    if (remaining <= 0) break;
                    Thread.sleep(Math.min(50L, Math.max(1L, remaining / 1_000_000L)));
                }
                Map<String, Object> done = new LinkedHashMap<>();
                done.put("channel", resolved);
                done.put("follow", "end");
                done.put("printed", printed);
                return printEnvelope(parsed.project(), runId, agent, "chat", done, out);
            }
            List<Map<String, Object>> messages = tools.dscode.common.agentcontrol.ChatChannel.list(
                    parsed.project(), runId, channel);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("channel", tools.dscode.common.agentcontrol.ChatChannel.resolve(parsed.project(), channel));
            body.put("messages", messages);
            return printEnvelope(parsed.project(), runId, agent, "chat", body, out);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            err.print(WorkbenchCliHelp.structured("chat follow interrupted", "chat list"));
            return 1;
        } catch (IOException failure) {
            err.print(WorkbenchCliHelp.structured("chat failed: " + failure.getMessage(), "chat list"));
            return 1;
        }
    }

    private static int point(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            String handle = flag(parsed, "--handle");
            String x = flag(parsed, "--x");
            String y = flag(parsed, "--y");
            boolean hasHandle = handle != null && !handle.isBlank();
            boolean hasPoint = x != null && !x.isBlank() && y != null && !y.isBlank();
            if (!hasHandle && !hasPoint) {
                err.print(WorkbenchCliHelp.structured(
                        "point needs --handle or --x and --y",
                        "point --session=<id> --handle=<id>"));
                return 2;
            }
            String session = flag(parsed, "--session");
            String runId = spineRunId(parsed);
            String agent = agentIdOf(parsed);
            Map<String, Object> row = tools.dscode.common.agentcontrol.PointLog.record(
                    parsed.project(), session, handle, x, y);
            Map<String, String> args = new LinkedHashMap<>();
            if (hasHandle) args.put("handle", handle);
            if (x != null && !x.isBlank()) args.put("x", x);
            if (y != null && !y.isBlank()) args.put("y", y);
            if (session != null && !session.isBlank()) args.put("session", session);
            AgentControl.Result painted = AgentControl.execute(
                    parsed.project(), runId, "highlight", args, List.of(), agent);
            Map<String, Object> body = new LinkedHashMap<>(row);
            body.put("highlighted", painted.exit() == 0);
            return printEnvelope(parsed.project(), runId, agent, "point", body, out);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        } catch (IOException failure) {
            err.print(WorkbenchCliHelp.structured("point failed: " + failure.getMessage(), "point --handle=<id>"));
            return 1;
        }
    }

    private static int progress(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            String runId = spineRunId(parsed);
            String session = progressSession(flag(parsed, "--session"), runId,
                    ConsumerReadyCommands.liveSessionId(parsed.project()));
            String agent = agentIdOf(parsed);
            Map<String, Object> card = tools.dscode.common.agentcontrol.ProgressCard.write(
                    parsed.project(), session, flag(parsed, "--pct"), flag(parsed, "--label"));
            return printEnvelope(parsed.project(), runId, agent, "progress", new LinkedHashMap<>(card), out);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        } catch (IOException failure) {
            err.print(WorkbenchCliHelp.structured("progress failed: " + failure.getMessage(), "progress --pct=0"));
            return 1;
        }
    }

    /** Owner decision 2026-11-28 (HCR-28): progress names the real session: --session, the run id, then the live start id. */
    static String progressSession(String flag, String runId, String liveId) {
        if (flag != null && !flag.isBlank()) return flag.trim();
        if (runId != null && !runId.isBlank() && !"session".equals(runId)) return runId.trim();
        if (liveId != null && !liveId.isBlank()) return liveId.trim();
        return "session";
    }

    private static String spineRunId(WorkbenchCommandLine.Parsed parsed) {
        String runId = parsed.coordination() == null ? null : parsed.coordination().runId();
        return runId == null || runId.isBlank() ? "session" : runId;
    }

    private static int printEnvelope(
            Path project,
            String runId,
            String agent,
            String op,
            Map<String, Object> body,
            PrintStream out
    ) throws IOException {
        Map<String, Object> stamped = tools.dscode.common.agentfast.AgentEnvelope.apply(
                body, 0, op, project, runId, agent);
        out.println(JSON.writeValueAsString(stamped));
        return 0;
    }

    /** Positional words after the command, skipping flags and the project path. */
    private static String word(WorkbenchCommandLine.Parsed parsed, int index) {
        String[] args = parsed.forwarded();
        if (args == null) return null;
        int seen = 0;
        String project = parsed.project() == null ? "" : parsed.project().toString();
        for (String token : args) {
            if (token == null || token.isBlank() || token.startsWith("--")) continue;
            if (token.equals(parsed.command())) continue;
            if (!project.isBlank() && (token.equals(project) || Path.of(token).toAbsolutePath().normalize().toString().equals(project))) {
                continue;
            }
            if (seen == index) return token;
            seen++;
        }
        return null;
    }

    private static int exportGuidance(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            int code = PickleballLocalStore.exportGuidance(parsed.outputDirectory(), out, err);
            if (code != 0 || !hasFlag(parsed, "--warm")) return code;
            return warm(parsed.project(), out, err);
        } catch (IOException failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }

    /** Writes the one-shot classpath, starts the controller, and times a second ping. */
    private static int warm(Path project, PrintStream out, PrintStream err) {
        Path root = project == null ? Path.of("").toAbsolutePath().normalize() : project.toAbsolutePath().normalize();
        StringBuilder warnings = new StringBuilder();
        WorkbenchOneShotLaunch.capture(root, warnings);
        if (!warnings.isEmpty()) err.print(warnings);
        PrintStream previousOut = System.out;
        PrintStream previousErr = System.err;
        ByteArrayOutputStream sinkOut = new ByteArrayOutputStream();
        ByteArrayOutputStream sinkErr = new ByteArrayOutputStream();
        int exit = 1;
        long warmMs = -1L;
        try {
            System.setOut(new PrintStream(sinkOut, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(sinkErr, true, StandardCharsets.UTF_8));
            exit = PkbMain.run(new String[]{"controller-start", root.toString()});
            if (exit == 0) {
                PkbMain.run(new String[]{"controller-ping", root.toString()});
                long started = System.nanoTime();
                exit = PkbMain.run(new String[]{"controller-ping", root.toString()});
                warmMs = Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
            }
        } catch (Exception failure) {
            exit = 1;
            String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            sinkErr.writeBytes(("error: " + message + "\n").getBytes(StandardCharsets.UTF_8));
        } finally {
            System.setOut(previousOut);
            System.setErr(previousErr);
        }
        String extra = sinkErr.toString(StandardCharsets.UTF_8);
        if (!extra.isBlank()) err.print(extra.endsWith("\n") ? extra : extra + "\n");
        out.println("warm=true");
        out.println("classpath=" + WorkbenchOneShotLaunch.cacheFile(root));
        out.println("pingMs=" + warmMs);
        out.println("pingExit=" + exit);
        return exit == 0 ? 0 : exit;
    }

    private static int hint(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        if (jsonRequested(parsed)) {
            printDryRunResolve(parsed.project(), false, true, "discover", out);
            warnRunnerSecrets(parsed.project(), err);
            return 0;
        }
        String named = WorkspaceSeed.namedProjectBrowser(parsed.project());
        out.println("Seed writes .pickleball/runs/<run-id>/workspace/runvars.properties and workspace/configs. Edit those files with workspace-show, workspace-edit, and workspace-seed before the next start.");
        out.println("Discover and confirm launch with -Dpkb_workspace plus selection keys (pkb_tags, pkb_name, pkb_example, pkb_features, pkb_parallel, pkb_run_id, pkb_agent_id). Isolate does not force pkb_parallel=1.");
        if (named.isBlank()) {
            out.println("Browser: pkb_browser=CHROME_HEADLESS (project names no browser; CHROME_HEADLESS is the only fallback).");
        } else {
            out.println("Browser: pkb_browser=" + named + " (project pkb_browser is kept).");
        }
        out.println("pkb_parallel=auto stays auto in the workspace and is resolved at launch. Hint does not print a recommended pkb_runvars string.");
        out.println("When a Workbench window is already open, only one agent drives that session with open-scenario, example, play, execute-step, stop, and diagnostic-run so the person sees it. Other agents stay headless on their own run ids. Otherwise isolate starts a headless session; then use execute-step / status / events / stop. Do not open the GUI for your own testing. Open it to show a person a specific run, or when they ask. Close it when you are done showing it. While testing for yourself, stay headless. Opening the window loads the run you already have. It does not start a second test. Same launcher, only change exec.args.");
        out.println("Read the short log (.pickleball/agent-log) before and after a run, and during a long session, instead of the dense diagnostic log.");
        out.println("Never supply pkb_run_profile as input. pkb_overriderunvars is deprecated for Workbench. It still works for a plain mvn test that does not set pkb_workspace.");
        out.println();
        out.println("NEXT: run discover");
        printDryRunResolve(parsed.project(), false, false, null, out);
        warnRunnerSecrets(parsed.project(), err);
        return 0;
    }

    private static void warnRunnerSecrets(Path project, PrintStream err) {
        if (err == null) return;
        Map<String, String> raw = new LinkedHashMap<>();
        tools.dscode.testengine.PickleballRunner runner = tools.dscode.testengine.DynamicSuiteBootstrap.initializeFromRuntimeClasspath();
        String suiteWarning = WorkspaceLaunch.defaultSuiteWarning(runner == null ? null : runner.getClass());
        if (suiteWarning != null) err.println(suiteWarning);
        if (runner != null && runner.values() != null) {
            runner.values().forEach((key, value) -> {
                if (key != null && value != null) raw.put(key, value);
            });
        }
        java.util.LinkedHashSet<String> once = new java.util.LinkedHashSet<>(WorkspaceSeed.runnerComputedSecretWarnings(raw));
        for (String warning : once) err.println(warning);
    }

    private static int help(String[] args, PrintStream out, PrintStream err) {
        return WorkbenchCliHelp.answer(args, out, err);
    }

    private static int resolveRunVars(WorkbenchCommandLine.Parsed parsed, PrintStream out) {
        printDryRunResolve(parsed.project(), true, jsonRequested(parsed), null, out);
        return 0;
    }

    private static int workspaceShow(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing --run-id", "workspace-show"));
            return 2;
        }
        Path workspace = Workspace.directory(parsed.project(), runId);
        boolean present = Workspace.exists(workspace);
        if (jsonRequested(parsed)) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("present", present);
            body.put("runId", runId);
            body.put("workspace", workspace.toAbsolutePath().normalize().toString());
            if (present) {
                body.put("fingerprint", Workspace.fingerprint(workspace));
                Map<String, String> runvars = Workspace.readRunVars(workspace);
                SecretRedactor.noteAll(runvars);
                body.put("runvars", OutputFormatter.redactMap(runvars));
                Map<String, String> sources = WorkspaceSeed.sources(parsed.project(), workspace, runvars);
                body.put("sources", sources);
                body.put("computed", new java.util.ArrayList<>(hookKeys(sources)));
                String fix = Workspace.secretFix(parsed.project(), runvars);
                if (fix != null) body.put("fix", fix);
                body.put("configs", RunConfigs.files(parsed.project(), runId));
            } else {
                body.put("error", "No workspace for " + runId);
                body.put("fix", "help workspace-seed");
            }
            out.println(writeJson(body));
        } else {
            out.println("workspace=" + workspace.toAbsolutePath().normalize());
        }
        if (!present) {
            if (!jsonRequested(parsed)) out.println("present=false");
            err.print(WorkbenchCliHelp.usageError("No workspace for " + runId, "workspace-seed"));
            return 1;
        }
        if (!jsonRequested(parsed)) {
            out.println("present=true");
            out.println("fingerprint=" + Workspace.fingerprint(workspace));
            Map<String, String> runvars = Workspace.readRunVars(workspace);
            SecretRedactor.noteAll(runvars);
            Map<String, String> sources = WorkspaceSeed.sources(parsed.project(), workspace, runvars);
            boolean redacted = false;
            for (Map.Entry<String, String> entry : runvars.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                if (SecretRedactor.leaks(key, value)) redacted = true;
                String shown = OutputFormatter.shown(key, value);
                String source = sources.getOrDefault(key, "default");
                String mark = "hook".equals(source) ? " computed" : "";
                out.println(key + "=" + shown + " source=" + source + mark);
            }
            if (redacted) {
                String fix = Workspace.secretFix(parsed.project(), runvars);
                if (fix != null) err.println("fix: " + fix);
            }
            for (String file : RunConfigs.files(parsed.project(), runId)) {
                out.println("config " + file);
            }
        }
        return 0;
    }

    private static int workspaceEdit(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing --run-id", "workspace-edit"));
            return 2;
        }
        Path workspace = Workspace.directory(parsed.project(), runId);
        if (!Workspace.exists(workspace)) {
            err.print(WorkbenchCliHelp.usageError("No workspace for " + runId, "workspace-seed"));
            return 1;
        }
        String expect = flagValue(parsed.forwarded(), "--expect");
        String fingerprint = Workspace.fingerprint(workspace);
        if (expect != null && !expect.equals(fingerprint)) {
            err.println("WARNING: workspace changed on disk. Nothing was written.");
            err.println("fingerprint=" + fingerprint);
            return 3;
        }
        String config = flagValue(parsed.forwarded(), "--config");
        if (config == null && parsed.runVars().isEmpty()) {
            err.print(WorkbenchCliHelp.usageError("missing --runvar or --config", "workspace-edit"));
            return 2;
        }
        if (config != null) {
            String text = parsed.coordination().text();
            if (text == null) {
                err.print(WorkbenchCliHelp.usageError("missing --text", "workspace-edit"));
                return 2;
            }
            RunConfigs.write(parsed.project(), runId, config, text.endsWith("\n") ? text : text + "\n");
        }
        if (!parsed.runVars().isEmpty()) {
            Map<String, String> before = new LinkedHashMap<>(Workspace.readRunVars(workspace));
            Map<String, String> selection = new LinkedHashMap<>();
            Workspace.applyLaunchEdits(workspace, selection, parsed.runVars(), err);
            if (!selection.isEmpty()) {
                Map<String, String> values = new LinkedHashMap<>(Workspace.readRunVars(workspace));
                values.putAll(selection);
                Workspace.writeRunVars(workspace, values);
            }
            markChangedSources(workspace, before, Workspace.readRunVars(workspace), "cli/override");
        }
        out.println("workspace=" + workspace.toAbsolutePath().normalize());
        out.println("fingerprint=" + Workspace.fingerprint(workspace));
        return 0;
    }

    private static int workspaceSeed(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing --run-id", "workspace-seed"));
            return 2;
        }
        boolean reseed = hasFlag(parsed.forwarded(), "--reseed");
        String fromRun = flagValue(parsed.forwarded(), "--from-run");
        Path workspace = WorkspaceSeed.seed(
                parsed.project(),
                runId,
                reseed,
                fromRun,
                null,
                path -> WorkspaceLaunch.capture(parsed.project(), path, reseed, err),
                err
        );
        out.println("workspace=" + workspace.toAbsolutePath().normalize());
        out.println("fingerprint=" + Workspace.fingerprint(workspace));
        out.println("present=true");
        try {
            Map<String, String> stored = Workspace.readRunVars(workspace);
            String profile = PKB_props.serializeRunVars(new java.util.TreeMap<>(stored));
            LastDiscoverSnapshot.write(
                    parsed.project(), runId, null, profile, parsed.coordination().agentId()
            );
        } catch (IOException failure) {
            err.println("WARNING: discover snapshot was not written. " + failure.getMessage());
        }
        WorkbenchOneShotLaunch.capture(parsed.project(), err);
        return 0;
    }

    private static int sessionList(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        boolean json = hasFlag(parsed.forwarded(), "--json");
        List<Path> files = SessionDescriptorWriter.liveFiles(parsed.project());
        if (json) {
            List<String> documents = new ArrayList<>();
            for (Path file : files) documents.add(readText(file));
            out.print(jsonArray(documents));
            return 0;
        }
        if (files.isEmpty()) {
            out.println("(no live sessions)");
            return 0;
        }
        out.println(String.join("\t", "sessionId", "runId", "state", "browser", "cdp", "url"));
        for (Path file : files) {
            SessionDescriptor descriptor = SessionDescriptorWriter.readFile(file);
            out.println(String.join("\t",
                    descriptor.sessionId(),
                    descriptor.runId(),
                    descriptor.state().wire(),
                    textOrDash(descriptor.browserType()),
                    textOrDash(descriptor.cdpDebuggerAddress()),
                    textOrDash(descriptor.currentUrl())
            ));
        }
        return 0;
    }

    private static int sessionInfo(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        String id = parsed.coordination().id();
        if (id == null || id.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing sessionId", "session-info"));
            return 2;
        }
        Optional<Path> file = SessionDescriptorWriter.findFile(parsed.project(), id);
        if (file.isEmpty()) {
            err.println("No session descriptor for " + id + ".");
            return 1;
        }
        String text = readText(file.get());
        if (!text.endsWith("\n")) text = text + "\n";
        out.print(text);
        return 0;
    }

    private static int sessionHold(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err, boolean hold) {
        String id = parsed.coordination().id();
        String verb = hold ? "hold" : "release";
        if (id == null || id.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing sessionId", "session-" + verb));
            return 2;
        }
        try {
            SessionDescriptor updated = hold
                    ? SessionDescriptorWriter.hold(parsed.project(), id, java.time.Instant.now())
                    : SessionDescriptorWriter.release(parsed.project(), id, java.time.Instant.now());
            String text = readText(SessionDescriptorWriter.file(parsed.project(), updated.runId()));
            if (!text.endsWith("\n")) text = text + "\n";
            out.print(text);
            return 0;
        } catch (IllegalStateException failure) {
            err.println(failure.getMessage());
            return 1;
        }
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not read " + file + ": " + failure.getMessage(), failure);
        }
    }

    private static String textOrDash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    private static String jsonArray(List<String> documents) {
        if (documents.isEmpty()) return "[]\n";
        StringBuilder json = new StringBuilder("[\n");
        for (int i = 0; i < documents.size(); i++) {
            String[] lines = documents.get(i).stripTrailing().split("\n", -1);
            for (int line = 0; line < lines.length; line++) {
                json.append("  ").append(lines[line]);
                if (line + 1 == lines.length && i + 1 < documents.size()) json.append(',');
                json.append('\n');
            }
        }
        json.append("]\n");
        return json.toString();
    }

    private static boolean hasToken(String[] args, String token) {
        if (args == null || token == null) return false;
        for (String arg : args) {
            if (token.equals(arg)) return true;
        }
        return false;
    }

    private static boolean hasFlag(String[] args, String flag) {
        if (args == null) return false;
        for (String arg : args) {
            if (flag.equals(arg)) return true;
        }
        return false;
    }

    private static String flagValue(String[] args, String name) {
        if (args == null) return null;
        String prefix = name + "=";
        for (int index = 0; index < args.length; index++) {
            String arg = args[index];
            if (arg == null) continue;
            if (arg.startsWith(prefix)) {
                String value = arg.substring(prefix.length()).trim();
                return value.isEmpty() ? null : value;
            }
            if (name.equals(arg) && index + 1 < args.length && args[index + 1] != null && !args[index + 1].isBlank()) {
                return args[index + 1].trim();
            }
        }
        return null;
    }

    private static void printDryRunResolve(
            Path project,
            boolean includeAmbient,
            boolean json,
            String next,
            PrintStream out
    ) {
        PKB_props.ResolvedRunVars resolved = tools.dscode.testengine.PickleballRunner.previewLaunch(project, includeAmbient);
        // Hint and resolve-runvars share this preview. Hint (includeAmbient=false) resolves
        // only from project/workspace files so the caller JVM's -D values do not leak.
        if (project == null && includeAmbient) {
            project = Path.of("");
        }
        if (json) {
            Map<String, Object> body = new LinkedHashMap<>();
            if (next != null) body.put("next", next);
            body.put("sealed", resolved.sealed());
            body.put("runProfileFingerprint", resolved.fingerprint());
            body.put("pkb_run_profile", resolved.runProfile());
            body.put("workbenchReportingModeDefault", "diagnostic");
            body.put("provenance", String.valueOf(resolved.provenance()));
            body.put("note", "Dry-run of this JVM. Not the Discover worker. Trust record.json after discover. Do not pass pkb_run_profile.");
            out.println(writeJson(body));
            return;
        }
        out.println("Dry-run resolve of the launcher JVM, not the Discover worker (does not start tests, browsers, or Discover):");
        out.println("Workbench launch default when the saved copy is blank: pkb_reportingmode=diagnostic");
        out.println("Do not treat resolve-runvars as the environment Discover will use. Trust the environment on the run record after Discover.");
        out.println("sealed=" + resolved.sealed());
        out.println("pkb_run_profile=" + resolved.runProfile());
        out.println("runProfileFingerprint=" + resolved.fingerprint());
        out.println("provenance=" + resolved.provenance());
        out.println("pkb_overriderunvars is deprecated for Workbench. A plain run that does not set pkb_workspace can still use -Dpkb_overriderunvars=<complete compact map>, never -Dpkb_run_profile=.");
        out.println();
    }

    private static int discover(
            WorkbenchCommandLine.Parsed parsed,
            PrintStream out,
            PrintStream err,
            MavenRunner maven
    ) {
        AgentCoordination.Run run = AgentCoordination.begin(
                parsed.project(),
                request(parsed, "discover")
        );
        PrintStream report = parsed.quiet() ? null : out;
        if (parsed.quiet() && err != null) err = QuietWarnings.filtering(err);
        try {
            launchNote(parsed.project(), run.runId(), "command", "discover");
            if (report != null) echoFilters(parsed, report);
            LaunchPrep prep = prepareLaunch(
                    parsed, run.runId(), null, parsed.tags(), parsed.name(), parsed.example(), run.agentId(), err
            );
            WorkbenchFeatureIndex.Selection selection = prep.selection();
            WorkspaceLaunch.Prepared prepared = prep.prepared();
            Map<String, String> stored = Workspace.readRunVars(prepared.workspace());
            SecretRedactor.noteAll(stored);
            rememberRunSnapshot(parsed.project(), run.runId(), run.agentId(), stored, prepared.selection());
            String environment = blankToNull(stored.get(PKB_props.PKB_ENVIRONMENT));
            String browser = blankToNull(stored.get(PKB_props.PKB_BROWSER));
            if (report != null) {
                report.println("workspace=" + prepared.workspace());
                report.println("workspace-runvars=" + OutputFormatter.launchEcho(stored));
            }
            List<String> command = withCoordination(
                    ConsumerMavenTestRunner.command(
                            parsed.project(),
                            prepared.workspace(),
                            prepared.selection(),
                            featurePaths(parsed, selection)
                    ),
                    run
            );
            ByteArrayOutputStream capturedOut = captureBuffer();
            ByteArrayOutputStream capturedErr = captureBuffer();
            PrintStream captureOut = new PrintStream(capturedOut, true, StandardCharsets.UTF_8);
            PrintStream captureErr = new PrintStream(capturedErr, true, StandardCharsets.UTF_8);
            Instant launchStart = Instant.now();
            Bounded mavenResult = directOrFallback(
                    parsed, run, command, out, err, capturedOut, capturedErr, captureOut, captureErr, maven
            );
            if (mavenResult.timedOut()) {
                publishQuietly(parsed, run, selection, capturedOut, capturedErr, "TIMEOUT", environment, browser, out, err, null);
                return timeoutExit(parsed, run, out, err);
            }
            int exit = mavenResult.exit();
            boolean empty = selection.matchedNone();
            Observed observed = observe(parsed.project(), run.runId(), exit, empty, captured(capturedOut, capturedErr), launchStart);
            String status = observed.status();
            int reported = observed.exitCode();
            String[] fault = "LAUNCH_ERROR".equals(status)
                    ? launchFault(run.runId(), capturedOut, capturedErr, exit, observed.zeroSteps())
                    : null;
            if (empty && report != null) printEmpty(parsed, browser, report, err);
            AgentCoordination.finish(
                    parsed.project(),
                    run.runId(),
                    outcomeLearned(parsed, empty, browser),
                    status,
                    java.time.Instant.now(),
                    report,
                    observed.failureCount() > 0 ? observed.failureCount() : null,
                    environment,
                    browser
            );
            publishQuietly(parsed, run, selection, capturedOut, capturedErr, status, environment, browser, out, err, fault);
            WorkbenchOneShotLaunch.capture(parsed.project(), err);
            return recordDiscover(parsed, report, err, reported, run.runId());
        } catch (RuntimeException failure) {
            finishQuietly(parsed.project(), run.runId(), "FAILED", report);
            throw failure;
        }
    }

    /** The workspace prepared for this run is the snapshot, even when Maven never writes a catalog. */
    private static void rememberRunSnapshot(
            Path project,
            String runId,
            String agentId,
            Map<String, String> stored,
            Map<String, String> selection
    ) {
        Map<String, String> values = new LinkedHashMap<>();
        if (stored != null) values.putAll(stored);
        if (selection != null) {
            selection.forEach((key, value) -> {
                if (key != null && value != null && !value.isBlank()) values.put(key, value);
            });
        }
        if (values.isEmpty()) return;
        try {
            String profile = WorkspaceSeed.replayableProfile(
                    PKB_props.serializeRunVars(new java.util.TreeMap<>(values)), project);
            if (profile == null || profile.isBlank()) return;
            LastDiscoverSnapshot.write(project, runId, null, profile, agentId);
        } catch (IOException ignored) {
            // printCatalog still writes the catalog profile when the worker retains one.
        }
    }

    private static int confirm(
            WorkbenchCommandLine.Parsed parsed,
            PrintStream out,
            PrintStream err,
            MavenRunner maven
    ) {
        AgentCoordination.Run run = AgentCoordination.begin(
                parsed.project(),
                request(parsed, "confirm")
        );
        PrintStream report = parsed.quiet() ? null : out;
        if (parsed.quiet() && err != null) err = QuietWarnings.filtering(err);
        try {
            launchNote(parsed.project(), run.runId(), "command", "confirm");
            if (report != null) echoFilters(parsed, report);
            LastDiscoverSnapshot.Snapshot snapshot = null;
            Map<String, String> retained = new LinkedHashMap<>();
            String fromRun = null;
            try {
                snapshot = LastDiscoverSnapshot.requireScoped(
                        parsed.project(),
                        parsed.coordination().agentId(),
                        parsed.coordination().runId()
                );
                retained = LastDiscoverSnapshot.retainedRunVars(snapshot);
                fromRun = snapshot.runId();
            } catch (RuntimeException missing) {
                if (!Workspace.exists(Workspace.directory(parsed.project(), run.runId()))) throw missing;
            }
            Path fromWorkspace = fromRun == null ? null : Workspace.directory(parsed.project(), fromRun);
            String confirmTags = tagsForLaunch(
                    null,
                    firstNonBlank(parsed.tags(), retained.get(PKB_props.PKB_TAGS)),
                    err
            );
            LaunchPrep prep = prepareLaunch(
                    parsed,
                    run.runId(),
                    fromWorkspace != null && Workspace.exists(fromWorkspace) ? fromRun : null,
                    confirmTags,
                    firstNonBlank(parsed.name(), retained.get(PKB_props.PKB_NAME)),
                    firstNonBlank(parsed.example(), retained.get(PKB_props.PKB_EXAMPLE)),
                    run.agentId(),
                    err
            );
            WorkbenchFeatureIndex.Selection selection = prep.selection();
            WorkspaceLaunch.Prepared prepared = prep.prepared();
            Map<String, String> stored = Workspace.readRunVars(prepared.workspace());
            SecretRedactor.noteAll(stored);
            rememberRunSnapshot(parsed.project(), run.runId(), run.agentId(), stored, prepared.selection());
            String environment = blankToNull(stored.get(PKB_props.PKB_ENVIRONMENT));
            String browser = blankToNull(stored.get(PKB_props.PKB_BROWSER));
            if (report != null) {
                report.println("workspace=" + prepared.workspace());
                report.println("workspace-runvars=" + OutputFormatter.launchEcho(stored));
            }
            List<String> command = withCoordination(
                    ConsumerMavenTestRunner.confirmCommand(
                            parsed.project(),
                            prepared.workspace(),
                            prepared.selection(),
                            featurePaths(parsed, selection)
                    ),
                    run
            );
            ByteArrayOutputStream capturedOut = captureBuffer();
            ByteArrayOutputStream capturedErr = captureBuffer();
            PrintStream captureOut = new PrintStream(capturedOut, true, StandardCharsets.UTF_8);
            PrintStream captureErr = new PrintStream(capturedErr, true, StandardCharsets.UTF_8);
            Instant launchStart = Instant.now();
            Bounded mavenResult = directOrFallback(
                    parsed, run, command, out, err, capturedOut, capturedErr, captureOut, captureErr, maven
            );
            if (mavenResult.timedOut()) {
                publishQuietly(parsed, run, selection, capturedOut, capturedErr, "TIMEOUT", environment, browser, out, err, null);
                return timeoutExit(parsed, run, out, err);
            }
            int exit = mavenResult.exit();
            boolean empty = selection.matchedNone();
            Observed observed = observe(parsed.project(), run.runId(), exit, empty, captured(capturedOut, capturedErr), launchStart);
            String status = observed.status();
            int reported = observed.exitCode();
            String[] fault = "LAUNCH_ERROR".equals(status)
                    ? launchFault(run.runId(), capturedOut, capturedErr, exit, observed.zeroSteps())
                    : null;
            if (empty && report != null) printEmpty(parsed, browser, report, err);
            AgentCoordination.finish(
                    parsed.project(),
                    run.runId(),
                    outcomeLearned(parsed, empty, browser),
                    status,
                    java.time.Instant.now(),
                    report,
                    observed.failureCount() > 0 ? observed.failureCount() : null,
                    environment,
                    browser
            );
            publishQuietly(parsed, run, selection, capturedOut, capturedErr, status, environment, browser, out, err, fault);
            return printCatalog(parsed.project(), report, err, reported, "workbench-confirm", false, run.runId(), agentId(parsed));
        } catch (RuntimeException failure) {
            finishQuietly(parsed.project(), run.runId(), "FAILED", report);
            throw failure;
        }
    }

    private record Bounded(int exit, boolean timedOut) {
    }

    /**
     * Warm path first. A run the warm JVM has accepted is never started again,
     * including a timeout or a dropped connection. A busy rejection is also
     * final: that selection is not started on a fresh JVM. A miss before
     * acknowledgement still uses the wrapper.
     */
    private static Bounded directOrFallback(
            WorkbenchCommandLine.Parsed parsed,
            AgentCoordination.Run run,
            List<String> command,
            PrintStream out,
            PrintStream err,
            ByteArrayOutputStream capturedOut,
            ByteArrayOutputStream capturedErr,
            PrintStream captureOut,
            PrintStream captureErr,
            MavenRunner maven
    ) {
        command = tools.dscode.store.StoreLaunch.runProperties(command);
        WorkbenchSpeed.DirectAttempt direct = WorkbenchSpeed.tryDirect(
                parsed.project(), command, captureOut, captureErr, parsed.runTimeoutSeconds()
        );
        if (direct.kind() == WorkbenchSpeed.DirectKind.TIMED_OUT) {
            return new Bounded(direct.exit(), true);
        }
        if (direct.preventFallback()) {
            String detail = switch (direct.kind()) {
                case INTERRUPTED -> "direct interrupted";
                case REJECTED -> "direct rejected";
                default -> "direct exit=" + direct.exit();
            };
            launchNote(parsed.project(), run.runId(), "maven-done", detail);
            return new Bounded(direct.exit(), false);
        }
        launchNote(parsed.project(), run.runId(), "maven-start", "");
        Bounded mavenResult = runWithOnlineFallback(
                parsed, run.runId(), command, out, err, capturedOut, capturedErr, maven
        );
        launchNote(
                parsed.project(),
                run.runId(),
                "maven-done",
                "exit=" + mavenResult.exit() + " timedOut=" + mavenResult.timedOut()
        );
        return mavenResult;
    }

    /**
     * Runs the launch. When a warm offline launch fails only because a plugin or provider was never
     * downloaded, it re-runs once online and notes stage=maven-retry-online.
     */
    private static Bounded runWithOnlineFallback(
            WorkbenchCommandLine.Parsed parsed,
            String runId,
            List<String> command,
            PrintStream out,
            PrintStream err,
            ByteArrayOutputStream capturedOut,
            ByteArrayOutputStream capturedErr,
            MavenRunner maven
    ) {
        PrintStream captureOut = new PrintStream(capturedOut, true, StandardCharsets.UTF_8);
        PrintStream captureErr = new PrintStream(capturedErr, true, StandardCharsets.UTF_8);
        Bounded result = runBounded(parsed, command, captureOut, captureErr, maven);
        if (result.timedOut() || result.exit() == 0 || !ConsumerMavenTestRunner.hasOfflineFlag(command)) return result;
        String text = capturedOut.toString(java.nio.charset.StandardCharsets.UTF_8)
                + capturedErr.toString(java.nio.charset.StandardCharsets.UTF_8);
        if (!ConsumerMavenTestRunner.offlineResolutionFailure(text)) return result;
        launchNote(parsed.project(), runId, "maven-retry-online", "offlineExit=" + result.exit());
        err.println("Workbench: offline launch is missing a build plugin; retrying once online.");
        capturedOut.reset();
        capturedErr.reset();
        return runBounded(parsed, ConsumerMavenTestRunner.withoutOffline(command), captureOut, captureErr, maven);
    }

    /**
     * Workbench-only watchdog. A null timeout keeps the existing blocking Maven call.
     * Timeout records TIMEOUT on the run and does not go through StepData.
     */
    private static Bounded runBounded(
            WorkbenchCommandLine.Parsed parsed,
            List<String> command,
            PrintStream out,
            PrintStream err,
            MavenRunner maven
    ) {
        Long seconds = runBudgetSeconds(parsed);
        if (seconds == null) {
            return new Bounded(maven.run(parsed.project(), command, out, err), false);
        }
        ExecutorService pool = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "pickleball-workbench-run-watch");
            thread.setDaemon(true);
            return thread;
        });
        Future<Integer> future = pool.submit(() -> maven.run(parsed.project(), command, out, err));
        try {
            return new Bounded(future.get(seconds, TimeUnit.SECONDS), false);
        } catch (TimeoutException timeout) {
            future.cancel(true);
            return new Bounded(1, true);
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error error) throw error;
            throw new IllegalStateException(cause);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            throw new IllegalStateException(
                    "Interrupted while waiting for Workbench " + parsed.command() + ".",
                    interrupted
            );
        } finally {
            pool.shutdownNow();
        }
    }

    private static Integer rejectStepTimeout(WorkbenchCommandLine.Parsed parsed, PrintStream err) {
        if (parsed.stepTimeoutSeconds() == null) return null;
        err.println(parsed.command() + " does not accept --step-timeout; use --run-timeout; per-step limits apply to execute-step");
        return 2;
    }

    private static Long runBudgetSeconds(WorkbenchCommandLine.Parsed parsed) {
        return parsed.runTimeoutSeconds();
    }

    private static int timeoutExit(
            WorkbenchCommandLine.Parsed parsed,
            AgentCoordination.Run run,
            PrintStream out,
            PrintStream err
    ) {
        long seconds = runBudgetSeconds(parsed);
        err.println("Workbench " + parsed.command() + " TIMEOUT after " + seconds + "s");
        AgentCoordination.finish(
                parsed.project(),
                run.runId(),
                parsed.coordination().learned(),
                "TIMEOUT",
                java.time.Instant.now(),
                out
        );
        return 1;
    }

    private static int plan(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        try {
            return printPlan(parsed, select(parsed.project(), parsed.tags(), parsed.name(), parsed.example(), parsed), out, err);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        }
    }

    private record LaunchPrep(
            WorkbenchFeatureIndex.Selection selection,
            WorkspaceLaunch.Prepared prepared
    ) {
    }

    /**
     * Index overlaps classpath resolve. A cache hit also overlaps seed.
     * Parallel failure uses the sequential select and prepare.
     */
    private static LaunchPrep prepareLaunch(
            WorkbenchCommandLine.Parsed parsed,
            String runId,
            String fromRunId,
            String tags,
            String name,
            String example,
            String agentId,
            PrintStream err
    ) {
        java.util.concurrent.atomic.AtomicReference<WorkspaceLaunch.Prepared> seeded =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.Optional<WorkbenchFeatureIndex.Selection> overlapped = WorkbenchSpeed.indexBesideClasspath(
                parsed.project(),
                runId,
                () -> select(parsed.project(), tags, name, example, parsed),
                () -> {
                    seeded.set(WorkspaceLaunch.prepare(
                            parsed.project(),
                            runId,
                            fromRunId,
                            tags,
                            name,
                            example,
                            runId,
                            agentId,
                            parsed.retention(),
                            parsed.runVars(),
                            err
                    ));
                    return null;
                },
                err
        );
        WorkbenchFeatureIndex.Selection selection = overlapped.orElseGet(
                () -> select(parsed.project(), tags, name, example, parsed)
        );
        launchNote(parsed.project(), runId, "index", indexDetail(selection));
        String launchTags = tagsForLaunch(selection, tags, err);
        WorkspaceLaunch.Prepared prepared = seeded.get();
        if (prepared == null) {
            prepared = WorkspaceLaunch.prepare(
                    parsed.project(),
                    runId,
                    fromRunId,
                    launchTags,
                    name,
                    example,
                    runId,
                    agentId,
                    parsed.retention(),
                    parsed.runVars(),
                    err
            );
        }
        return new LaunchPrep(selection, prepared);
    }

    private static WorkbenchFeatureIndex.Selection select(
            Path project,
            String tags,
            String name,
            String example,
            WorkbenchCommandLine.Parsed parsed
    ) {
        return WorkbenchFeatureIndex.select(new WorkbenchFeatureIndex.Request(
                project,
                java.util.List.of(),
                tags,
                name,
                example,
                parsed.selects(),
                parsed.refreshIndex()
        ));
    }

    private static String featurePaths(WorkbenchCommandLine.Parsed parsed, WorkbenchFeatureIndex.Selection selection) {
        if (parsed.fullScan()) return null;
        return featurePaths(parsed.project(), selection);
    }

    private static String featurePaths(Path project, WorkbenchFeatureIndex.Selection selection) {
        if (selection == null || selection.fullScanFallback() || !selection.narrowed()) return null;
        if (selection.matchedNone()) {
            try {
                return WorkbenchFeatureIndex.noMatchFeatureProperty(project);
            } catch (IOException failure) {
                throw new IllegalStateException(
                        "Could not record an empty Workbench selection: " + failure.getMessage(),
                        failure
                );
            }
        }
        List<String> uris = WorkbenchFeatureIndex.prefilteredFeatures(selection);
        if (uris.isEmpty()) return null;
        String property = selection.featureProperty();
        if (property != null && property.strip().startsWith("@")) return property.strip();
        return String.join(",", uris);
    }

    private static java.util.List<String> hookKeys(Map<String, String> sources) {
        java.util.List<String> hooks = new java.util.ArrayList<>();
        if (sources == null) return hooks;
        sources.forEach((key, source) -> {
            if ("hook".equals(source)) hooks.add(key);
        });
        return hooks;
    }

    private static void markChangedSources(
            Path workspace,
            Map<String, String> before,
            Map<String, String> after,
            String source
    ) {
        java.util.List<String> changed = new java.util.ArrayList<>();
        if (after != null) {
            after.forEach((key, value) -> {
                String previous = before == null ? null : before.get(key);
                if (previous == null || !previous.equals(value)) changed.add(key);
            });
        }
        if (!changed.isEmpty()) Workspace.markValueSources(workspace, changed, source);
    }

    private static void launchNote(Path project, String runId, String stage, String detail) {
        Path folder = null;
        try {
            if (project != null && runId != null && !runId.isBlank()) {
                folder = AgentCoordination.runDirectory(project, runId);
            }
        } catch (RuntimeException ignored) {
            folder = null;
        }
        WorkbenchLaunchTiming.note(folder, stage, detail);
    }

    private static String indexDetail(WorkbenchFeatureIndex.Selection selection) {
        if (selection == null) return "";
        String property = selection.featureProperty();
        return "files=" + selection.filesIndexed()
                + " reparsed=" + selection.filesReparsed()
                + " cacheHits=" + selection.cacheHits()
                + " scenarios=" + selection.hits().size()
                + " narrowed=" + selection.narrowed()
                + " fullScan=" + selection.fullScanFallback()
                + " listChars=" + (property == null ? 0 : property.length())
                + " selectMs=" + selection.elapsedMillis();
    }

    private static int printPlan(
            WorkbenchCommandLine.Parsed parsed,
            WorkbenchFeatureIndex.Selection selection,
            PrintStream out,
            PrintStream err
    ) {
        if (jsonRequested(parsed)) return printPlanJson(parsed, selection, out, err);
        out.println("tags=" + text(parsed.tags()));
        out.println("name=" + text(parsed.name()));
        out.println("example=" + text(parsed.example()));
        out.println("select=" + parsed.selects());
        out.println("indexMs=" + selection.elapsedMillis());
        if (selection.fullScanFallback() || parsed.fullScan()) {
            if (selection.fullScanFallback()
                    && selection.fallbackReason() != null
                    && selection.fallbackReason().contains("unsupported tag expression")) {
                err.println(WorkbenchTagFallback.warning(selection.fallbackReason(), parsed.tags()));
            } else {
                err.println("WARNING: full-scan fallback: " + (
                        parsed.fullScan() && !selection.fullScanFallback()
                                ? "top-level narrowing skipped (--no-narrow / --full-scan); nested lookups keep the configured pkb_features"
                                : selection.fallbackReason()
                ));
            }
            out.println("PLAN full-scan");
            out.println("features=full-scan");
            return 0;
        }
        out.println("PLAN " + selection.hits().size() + " scenario(s)");
        for (WorkbenchFeatureIndex.Hit hit : selection.hits()) {
            StringBuilder line = new StringBuilder();
            line.append(hit.relativePath()).append(':').append(hit.line()).append(' ').append(hit.scenarioName());
            if (hit.exampleRow() > 0) {
                line.append(" example ").append(hit.exampleRow());
                String arguments = hit.argumentText();
                if (!arguments.isEmpty()) line.append(' ').append(arguments);
            }
            out.println(line);
        }
        if (selection.hits().isEmpty()) {
            err.println("WARNING: no scenarios matched tags=" + text(parsed.tags())
                    + " name=" + text(parsed.name())
                    + " example=" + text(parsed.example())
                    + " select=" + parsed.selects());
            out.println("features=none");
            return 1;
        }
        out.println(selection.narrowed()
                ? "features=" + selection.featureProperty()
                : "features=full-scan");
        if (selection.narrowed()) {
            out.println("nested-features=configured pkb_features");
        }
        return 0;
    }

    private static int printPlanJson(
            WorkbenchCommandLine.Parsed parsed,
            WorkbenchFeatureIndex.Selection selection,
            PrintStream out,
            PrintStream err
    ) {
        boolean full = selection.fullScanFallback() || parsed.fullScan();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tags", text(parsed.tags()));
        body.put("name", text(parsed.name()));
        body.put("example", text(parsed.example()));
        body.put("select", parsed.selects());
        body.put("fullScan", full);
        body.put("indexMs", selection.elapsedMillis());
        int code = 0;
        if (full) {
            String warning = selection.fullScanFallback()
                    && selection.fallbackReason() != null
                    && selection.fallbackReason().contains("unsupported tag expression")
                    ? WorkbenchTagFallback.warning(selection.fallbackReason(), parsed.tags())
                    : "WARNING: full-scan fallback: " + (
                    parsed.fullScan() && !selection.fullScanFallback()
                            ? "top-level narrowing skipped (--no-narrow / --full-scan); nested lookups keep the configured pkb_features"
                            : selection.fallbackReason()
            );
            body.put("warning", warning);
            err.println(warning);
        } else {
            java.util.List<String> hits = new ArrayList<>();
            for (WorkbenchFeatureIndex.Hit hit : selection.hits()) {
                StringBuilder line = new StringBuilder();
                line.append(hit.relativePath()).append(':').append(hit.line()).append(' ').append(hit.scenarioName());
                if (hit.exampleRow() > 0) {
                    line.append(" example ").append(hit.exampleRow());
                    String arguments = hit.argumentText();
                    if (!arguments.isEmpty()) line.append(' ').append(arguments);
                }
                hits.add(line.toString());
            }
            body.put("count", hits.size());
            body.put("hits", hits);
            if (hits.isEmpty()) {
                String warning = "WARNING: no scenarios matched tags=" + text(parsed.tags())
                        + " name=" + text(parsed.name())
                        + " example=" + text(parsed.example())
                        + " select=" + parsed.selects();
                body.put("warning", warning);
                err.println(warning);
                code = 1;
            }
        }
        out.println(writeJson(body));
        return code;
    }

    private static boolean jsonRequested(WorkbenchCommandLine.Parsed parsed) {
        return hasFlag(parsed == null ? null : parsed.forwarded(), "--json");
    }

    private static String writeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not write JSON.", failure);
        }
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? "" : value;
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) return primary;
        return fallback;
    }

    private static int query(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        String op = queryOp(parsed.forwarded());
        if (op == null) {
            err.print(WorkbenchCliHelp.usageError("missing op", "query"));
            out.println(tools.dscode.control.protocol.JsonLite.write(Map.of(
                    "v", 1,
                    "error", "missing op",
                    "fix", "help query"
            )));
            return 2;
        }
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("op", op);
        if (parsed.coordination().runId() != null) request.put("runId", parsed.coordination().runId());
        String scenario = flag(parsed, "--scenario");
        if (scenario != null && !scenario.isBlank()) request.put("scenarioId", scenario);
        String kind = flag(parsed, "--kind");
        if (kind != null && !kind.isBlank()) request.put("kind", kind);
        if (parsed.coordination().text() != null) request.put("text", parsed.coordination().text());
        String fields = flag(parsed, "--fields");
        if (fields != null && !fields.isBlank()) request.put("fields", fields);
        if (parsed.coordination().limit() != null) request.put("limit", parsed.coordination().limit());
        String cursor = flag(parsed, "--cursor");
        if (cursor != null && !cursor.isBlank()) request.put("cursor", cursor);
        String status = flag(parsed, "--status");
        if (status != null && !status.isBlank()) request.put("status", status);
        if (parsed.coordination().id() != null) request.put("id", parsed.coordination().id());
        if (hasFlag(parsed.forwarded(), "--verbose")) request.put("verbose", true);
        DiagnosticQuery.Outcome outcome = DiagnosticQuery.query(parsed.project(), request);
        out.println(outcome.json());
        if (outcome.exit() != 0) {
            Object message = outcome.body().get("error");
            Object fix = outcome.body().get("fix");
            if (message != null) err.println("error: " + message);
            if (fix != null) err.println("fix: " + fix);
            return outcome.exit();
        }
        try {
            String agent = parsed.coordination().agentId();
            String run = parsed.coordination().runId();
            if (agent == null || agent.isBlank()) {
                agent = tools.dscode.control.protocol.AgentLog.recordedAgent(parsed.project(), run);
            }
            AgentCoordination.appendLog(
                    parsed.project(),
                    Instant.now(),
                    agent == null || agent.isBlank() ? "-" : agent,
                    run == null || run.isBlank() ? "-" : run,
                    "query",
                    op,
                    null
            );
        } catch (IOException ignored) {
            // The JSON answer is already printed. A short-log failure does not hide it.
        }
        return 0;
    }

    private static String queryOp(String[] args) {
        if (args == null) return null;
        for (int index = 1; index < args.length; index++) {
            String token = args[index];
            if (token == null || token.startsWith("-")) continue;
            if ("runs".equals(token) || "get".equals(token) || "query".equals(token)
                    || "search".equals(token) || "props".equals(token) || "errors".equals(token)
                    || "tail".equals(token)) {
                return token;
            }
        }
        return null;
    }

    private static int shortLog(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        int limit = parsed.coordination().limit() == null ? 40 : parsed.coordination().limit();
        try {
            java.util.List<String> lines = AgentCoordination.recentLog(parsed.project(), limit);
            if (lines.isEmpty()) {
                out.println("(no short-log lines)");
                return 0;
            }
            for (String line : lines) out.println(line);
            return 0;
        } catch (java.io.IOException failure) {
            err.println("Could not read the short log: " + failure.getMessage());
            return 1;
        }
    }

    private static int note(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        String text = firstText(parsed);
        if (text == null) {
            err.print(WorkbenchCliHelp.usageError("missing --text", "note"));
            return 2;
        }
        AgentCoordination.note(
                parsed.project(),
                parsed.coordination().agentId(),
                parsed.coordination().runId(),
                text,
                recordPath(parsed),
                out
        );
        return 0;
    }

    private static int inbox(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        WorkbenchCommandLine.Coordination flags = parsed.coordination();
        boolean write = flags.inboxWrite() || (flags.text() != null && !flags.inboxList() && !flags.inboxTake());
        boolean take = flags.inboxTake();
        boolean list = flags.inboxList() || (!write && !take);
        if (write) {
            String message = firstText(parsed);
            if (message == null) {
                err.print(WorkbenchCliHelp.usageError("missing --text", "inbox"));
                return 2;
            }
            String from = flags.inboxFrom() != null ? flags.inboxFrom() : flags.agentId();
            java.nio.file.Path file = AgentCoordination.writeInbox(
                    parsed.project(),
                    flags.inboxTo(),
                    from,
                    message,
                    flags.runId() == null ? null : recordPath(parsed) == null ? null : recordPath(parsed).toString()
            );
            out.println("inbox=" + file);
            return 0;
        }
        String agent = flags.agentId() != null ? flags.agentId() : flags.inboxTo();
        if (agent == null || agent.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing --agent", "inbox"));
            return 2;
        }
        java.util.List<AgentCoordination.InboxNote> notes = take
                ? AgentCoordination.takeInbox(parsed.project(), agent)
                : AgentCoordination.listInbox(parsed.project(), agent);
        if (notes.isEmpty()) {
            out.println("(no inbox notes)");
            return 0;
        }
        for (AgentCoordination.InboxNote note : notes) {
            out.println(note.at() + "\t" + note.from() + "\t" + note.message()
                    + (note.record() == null ? "" : "\t" + note.record()));
        }
        return list || take ? 0 : 2;
    }

    private static int presence(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        WorkbenchCommandLine.Coordination flags = parsed.coordination();
        if (flags.sweep()) {
            int removed = AgentCoordination.sweepPresence(parsed.project(), java.time.Instant.now());
            out.println("presence-removed=" + removed);
            return 0;
        }
        if (flags.inboxList() && !flags.touch()) {
            java.util.List<AgentCoordination.Presence> rows = AgentCoordination.listPresence(parsed.project());
            if (rows.isEmpty()) {
                out.println("(no presence)");
                return 0;
            }
            for (AgentCoordination.Presence row : rows) {
                out.println(row.agentId() + "\t" + row.lastSeen() + "\t" + String.join(",", row.runIds()));
            }
            return 0;
        }
        String agent = flags.agentId();
        if (agent == null || agent.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing --agent", "presence"));
            return 2;
        }
        AgentCoordination.Presence row = AgentCoordination.touchPresence(
                parsed.project(), agent, flags.runId(), java.time.Instant.now()
        );
        out.println("presence=" + row.file());
        return 0;
    }

    private static int post(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        WorkbenchCommandLine.Coordination flags = parsed.coordination();
        if (flags.sweep()) {
            int removed = AgentCoordination.sweepPosts(parsed.project(), java.time.Instant.now());
            out.println("posts-removed=" + removed);
            return 0;
        }
        java.time.Duration ttl = null;
        if (flags.ttl() != null) {
            try {
                ttl = parseTtl(flags.ttl());
            } catch (IllegalArgumentException failure) {
                err.println(failure.getMessage());
                return 2;
            }
        }
        if (flags.renew()) {
            if (flags.id() == null) {
                err.print(WorkbenchCliHelp.usageError("missing --id", "post"));
                return 2;
            }
            AgentCoordination.BoardPost renewed = AgentCoordination.renewPost(
                    parsed.project(), flags.id(), ttl, java.time.Instant.now()
            );
            out.println("post=" + renewed.file());
            return 0;
        }
        boolean write = flags.inboxWrite() || (flags.text() != null && !flags.inboxList());
        if (write) {
            String message = firstText(parsed);
            if (message == null || flags.inboxTo() == null) {
                err.print(WorkbenchCliHelp.usageError("missing --to or --text", "post"));
                return 2;
            }
            String from = flags.inboxFrom() != null ? flags.inboxFrom() : flags.agentId();
            AgentCoordination.BoardPost written = AgentCoordination.writePost(
                    parsed.project(),
                    from,
                    flags.inboxTo(),
                    flags.runId(),
                    message,
                    ttl,
                    java.time.Instant.now()
            );
            out.println("post=" + written.file());
            return 0;
        }
        java.util.List<AgentCoordination.BoardPost> posts = AgentCoordination.listPosts(
                parsed.project(), java.time.Instant.now()
        );
        if (posts.isEmpty()) {
            out.println("(no posts)");
            return 0;
        }
        for (AgentCoordination.BoardPost note : posts) {
            out.println(note.id() + "\t" + note.from() + "\t" + note.to() + "\t" + note.expiresAt() + "\t" + note.text());
        }
        return 0;
    }

    private static int history(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        WorkbenchCommandLine.Coordination flags = parsed.coordination();
        if (flags.append() || (flags.text() != null && !flags.inboxList())) {
            String text = firstText(parsed);
            if (text == null) {
                err.print(WorkbenchCliHelp.usageError("missing --text", "history"));
                return 2;
            }
            AgentCoordination.appendHistory(parsed.project(), text);
            out.println("history=" + AgentCoordination.historyFile(parsed.project()));
            return 0;
        }
        int limit = flags.limit() == null ? 40 : flags.limit();
        try {
            java.util.List<String> lines = AgentCoordination.tailHistory(parsed.project(), limit);
            if (lines.isEmpty()) {
                out.println("(no history)");
                return 0;
            }
            for (String line : lines) out.println(line);
            return 0;
        } catch (java.io.IOException failure) {
            err.println("Could not read history.log: " + failure.getMessage());
            return 1;
        }
    }

    private static int gcRuns(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        boolean dryRun = hasFlag(parsed, "--dry-run");
        for (String flag : parsed.forwarded()) {
            if (flag.startsWith("--recordings=") || flag.startsWith("--events=")) {
                err.print(WorkbenchCliHelp.usageError("cleanup flags do not take values", "gc-runs"));
                return 2;
            }
        }
        boolean recordings = hasFlag(parsed, "--recordings");
        boolean events = hasFlag(parsed, "--events");
        if (recordings || events) {
            Path project = parsed.project();
            if (!dryRun && tools.dscode.control.protocol.LiveSessionAttach.current(project).isPresent()) {
                err.println("error: recorder cleanup needs the live session closed");
                err.println("fix: live-stop, then retry gc-runs --recordings --events");
                return 2;
            }
            try {
                if (recordings) {
                    for (Path path : List.of(tools.dscode.common.recording.RecordingSession.file(project),
                            tools.dscode.common.recording.InteractionLog.stream(project))) {
                        if (dryRun && Files.exists(path)) out.println("would-remove=" + path);
                        if (!dryRun && Files.deleteIfExists(path)) out.println("removed=" + path);
                    }
                }
                if (events) {
                    if (dryRun) {
                        for (Path path : tools.dscode.control.protocol.AgentEvents.segments(project)) {
                            if (Files.exists(path)) out.println("would-remove=" + path);
                        }
                    } else {
                        tools.dscode.control.protocol.AgentEvents.clear(project);
                        out.println("event-log-cleared=true");
                    }
                    for (Path path : sessionHistoryFiles(project)) {
                        if (dryRun) out.println("would-remove=" + path);
                        else if (Files.deleteIfExists(path)) out.println("removed=" + path);
                    }
                }
            } catch (java.io.IOException failure) {
                err.println("error: recorder cleanup failed: " + failure.getMessage());
                err.println("fix: close the process using the files and retry gc-runs --recordings --events");
                return 1;
            }
            if (dryRun) out.println("deleted=false");
            return 0;
        }
        AgentCoordination.RunSweep sweep = AgentCoordination.sweepRuns(
                parsed.project(), java.time.Instant.now(), dryRun, out);
        out.println("profiles-removed=" + sweep.profilesRemoved());
        out.println("payloads-removed=" + sweep.payloadsRemoved());
        if (dryRun) out.println("deleted=false");
        return 0;
    }

    /**
     * Card store, overlay answers and receipts, and chat logs that a later session was still reading.
     * Cursor files and lock files stay. {@code --dry-run} lists these paths and does not delete them.
     */
    private static List<Path> sessionHistoryFiles(Path project) throws IOException {
        List<Path> found = new ArrayList<>();
        Path root = (project == null ? Path.of("") : project).resolve(".pickleball");
        collectJson(found, root.resolve("workbench-ui").resolve("cards"));
        collectJsonl(found, root.resolve("workbench-ui").resolve("overlay"));
        collectAgentHistory(found, root.resolve("agent"));
        Path runs = root.resolve("runs");
        if (Files.isDirectory(runs)) {
            try (var stream = Files.list(runs)) {
                for (Path run : stream.toList()) {
                    if (Files.isDirectory(run)) collectAgentHistory(found, run.resolve("agent"));
                }
            }
        }
        return found;
    }

    private static void collectAgentHistory(List<Path> found, Path agent) throws IOException {
        if (!Files.isDirectory(agent)) return;
        String overlay = "overlay-events.jsonl";
        try (var stream = Files.list(agent)) {
            for (Path path : stream.toList()) {
                if (!Files.isRegularFile(path)) continue;
                String name = path.getFileName().toString();
                if (overlay.equals(name) || rolled(overlay, name)) found.add(path);
            }
        }
        collectJsonl(found, agent.resolve("chat"));
    }

    private static void collectJson(List<Path> found, Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return;
        try (var stream = Files.list(dir)) {
            for (Path path : stream.toList()) {
                if (!Files.isRegularFile(path)) continue;
                String name = path.getFileName().toString();
                if (name.endsWith(".json") && !name.endsWith(".cursor.json") && !name.endsWith(".lock")) found.add(path);
            }
        }
    }

    private static void collectJsonl(List<Path> found, Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return;
        try (var stream = Files.list(dir)) {
            for (Path path : stream.toList()) {
                if (!Files.isRegularFile(path)) continue;
                String name = path.getFileName().toString();
                if (name.endsWith(".jsonl") || rolledJsonl(name)) found.add(path);
            }
        }
    }

    private static boolean rolled(String base, String name) {
        if (!name.startsWith(base + ".")) return false;
        String suffix = name.substring(base.length() + 1);
        if (suffix.isEmpty()) return false;
        for (int i = 0; i < suffix.length(); i++) {
            if (!Character.isDigit(suffix.charAt(i))) return false;
        }
        return true;
    }

    private static boolean rolledJsonl(String name) {
        int marker = name.lastIndexOf(".jsonl.");
        if (marker < 0) return false;
        String suffix = name.substring(marker + ".jsonl.".length());
        if (suffix.isEmpty()) return false;
        for (int i = 0; i < suffix.length(); i++) {
            if (!Character.isDigit(suffix.charAt(i))) return false;
        }
        return true;
    }

    private static String chatKey(String channel, Map<String, Object> message) {
        Object id = message == null ? null : message.get("id");
        return channel + "\n" + (id == null ? "" : id.toString());
    }

    private static int gcVersions(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        AgentCoordination.VersionSweep sweep = AgentCoordination.sweepVersions(parsed.project(), java.time.Instant.now());
        out.println("versions-removed=" + sweep.versionsRemoved());
        return 0;
    }

    private static int useVersion(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        if (parsed.version() == null || parsed.version().isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing --version", "use-version"));
            return 2;
        }
        try {
            return PickleballLocalStore.useVersion(parsed.project(), parsed.version(), out, err);
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }

    private static java.time.Duration parseTtl(String raw) {
        String value = raw.trim();
        if (value.startsWith("P") || value.startsWith("p")) {
            try {
                return java.time.Duration.parse(value.toUpperCase(java.util.Locale.ROOT));
            } catch (RuntimeException failure) {
                throw new IllegalArgumentException(WorkbenchCliHelp.structured(
                        "ttl must be a duration such as 1h or PT1H: " + raw,
                        "Pass --ttl=1h, 30m, or PT1H."
                ));
            }
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("^(\\d+)\\s*([smhd])$", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(value);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(WorkbenchCliHelp.structured(
                    "ttl must be a duration such as 1h, 30m, or PT1H: " + raw,
                    "Pass --ttl=1h, 30m, or PT1H."
            ));
        }
        long amount = Long.parseLong(matcher.group(1));
        return switch (matcher.group(2).toLowerCase(java.util.Locale.ROOT)) {
            case "s" -> java.time.Duration.ofSeconds(amount);
            case "m" -> java.time.Duration.ofMinutes(amount);
            case "h" -> java.time.Duration.ofHours(amount);
            case "d" -> java.time.Duration.ofDays(amount);
            default -> throw new IllegalArgumentException(WorkbenchCliHelp.structured(
                    "ttl must be a duration such as 1h or PT1H: " + raw,
                    "Pass --ttl=1h, 30m, or PT1H."
            ));
        };
    }

    private static int finish(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing --run-id", "finish"));
            return 2;
        }
        String status = flag(parsed, "--status");
        if (status == null || status.isBlank()) {
            status = "STOPPED";
        } else {
            status = status.trim().toUpperCase(java.util.Locale.ROOT);
            if (!KNOWN_FINISH_STATUSES.contains(status)) {
                err.println(WorkbenchCliHelp.structured(
                        "finish --status must be one of PASSED, FAILED, EMPTY, TIMEOUT, STOPPED: " + status,
                        "help finish"
                ));
                return 2;
            }
        }
        try {
            AgentCoordination.finish(
                    parsed.project(),
                    runId,
                    parsed.coordination().learned(),
                    status,
                    java.time.Instant.now(),
                    out
            );
            return 0;
        } catch (RuntimeException failure) {
            err.println(failure.getMessage());
            return 1;
        }
    }

    private static AgentCoordination.Request request(WorkbenchCommandLine.Parsed parsed, String purpose) {
        WorkbenchCommandLine.Coordination flags = parsed.coordination();
        return AgentCoordination.Request.of(
                flags.runId(),
                flags.agentId(),
                flags.group(),
                flags.sequence(),
                flags.who(),
                flags.why(),
                purpose
        );
    }

    private static List<String> withCoordination(List<String> command, AgentCoordination.Run run) {
        List<String> copy = new ArrayList<>(command);
        for (String property : AgentCoordination.mavenProperties(run)) {
            int equals = property.indexOf('=');
            String prefix = equals < 0 ? property : property.substring(0, equals + 1);
            if (copy.stream().anyMatch(item -> item.startsWith(prefix))) continue;
            copy.add(property);
        }
        return List.copyOf(copy);
    }

    private static void finishQuietly(Path project, String runId, String status, PrintStream out) {
        try {
            AgentCoordination.finish(project, runId, null, status, java.time.Instant.now(), out);
        } catch (RuntimeException ignored) {
            // The original failure is the one to report.
        }
    }

    private static String firstText(WorkbenchCommandLine.Parsed parsed) {
        WorkbenchCommandLine.Coordination flags = parsed.coordination();
        if (flags.text() != null && !flags.text().isBlank()) return flags.text();
        if (flags.why() != null && !flags.why().isBlank()) return flags.why();
        return null;
    }

    private static Path recordPath(WorkbenchCommandLine.Parsed parsed) {
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) return null;
        return AgentCoordination.runDirectory(parsed.project(), runId).resolve(AgentCoordination.RECORD_FILE);
    }

    private static void echoFilters(WorkbenchCommandLine.Parsed parsed, PrintStream out) {
        out.println("tags=" + text(parsed.tags()));
        out.println("name=" + text(parsed.name()));
    }

    private static String outcomeLearned(WorkbenchCommandLine.Parsed parsed, boolean empty, String browser) {
        String supplied = parsed.coordination().learned();
        if (!empty) return supplied;
        if (supplied != null && !supplied.isBlank()) return supplied;
        return "No scenarios matched tags=" + text(parsed.tags())
                + " name=" + text(parsed.name())
                + " example=" + text(parsed.example())
                + " browser=" + text(browser);
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private static int inspectPage(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        if (selectorTarget(flag(parsed, "--target"))) return agentControl(parsed, "snap", out, err);
        long startedNs = System.nanoTime();
        String html = readHtml(parsed, err);
        if (html == null && flag(parsed, "--html") != null) return 2;
        if (html != null) {
            StringBuilder text = new StringBuilder();
            text.append("source=offline-html\n");
            text.append("frame=").append(tools.dscode.common.composite.ElementOperations.currentFramePath()).append('\n');
            String query = flag(parsed, "--query");
            if (query != null && !query.isBlank()) {
                text.append("query=").append(query).append('\n');
                text.append("note=offline html does not run the engine query\n");
            }
            for (WorkbenchElementInspect.Hit hit : WorkbenchElementInspect.dump(html)) {
                appendHit(text, hit.phrase(), hit.xpath(), hit.rawMatchCount(), hit.visibleCount());
            }
            emitCompact(out, parsed.project(), "page", text, startedNs);
            return 0;
        }
        return liveQuery(parsed, null, null, out, err);
    }

    static boolean hasFlagOrValue(String[] args, String name) {
        for (String a : args) if (a.equals(name) || a.startsWith(name + "=")) return true;
        return false;
    }

    /** A CDP, BiDi, or explicit {@code --via} find stays on the protocol host. A live start host does not. */
    private static boolean protocolLocator(String[] args) {
        if (args == null) return false;
        for (String token : args) {
            if (token == null) continue;
            if (token.startsWith("--target=browser:cdp") || token.startsWith("--cdp-endpoint=")
                    || token.startsWith("--bidi-endpoint=") || token.startsWith("--via=")) return true;
        }
        return false;
    }

    private static int findElement(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        if (selectorTarget(flag(parsed, "--target"))) return agentControl(parsed, "find", out, err);
        long startedNs = System.nanoTime();
        String category = flag(parsed, "--category");
        String query = flag(parsed, "--query");
        boolean engine = query != null && !query.isBlank();
        if ((category == null || category.isBlank()) && !engine) {
            err.print(WorkbenchCliHelp.usageError("missing --category or --query", "find-element"));
            return 2;
        }
        String exposure = flag(parsed, "--exposure");
        if (exposure != null && !exposure.equalsIgnoreCase("human") && !exposure.equalsIgnoreCase("lower")) {
            err.print(WorkbenchCliHelp.usageError("exposure is human or lower", "find-element"));
            return 2;
        }
        Integer limit = parsed.coordination().limit();
        if (engine && limit != null && limit < 1) {
            err.print(WorkbenchCliHelp.usageError("limit is below 1", "find-element"));
            return 2;
        }
        String htmlFlag = flag(parsed, "--html");
        String label = parsed.coordination().text();
        if (htmlFlag != null) {
            String html = readHtml(parsed, err);
            if (html == null) return 2;
            StringBuilder text = new StringBuilder();
            text.append("source=offline-html\n");
            text.append("frame=").append(tools.dscode.common.composite.ElementOperations.currentFramePath()).append('\n');
            if (engine) {
                text.append("query=").append(query).append('\n');
                text.append("note=offline html does not run the engine query\n");
            }
            if (category != null && !category.isBlank()) {
                WorkbenchElementInspect.Hit hit = WorkbenchElementInspect.find(category, label, html);
                appendHit(text, hit.phrase(), hit.xpath(), hit.rawMatchCount(), hit.visibleCount());
                emitCompact(out, parsed.project(), "inspect", text, startedNs);
                return hit.xpath().isBlank() && !engine ? 1 : 0;
            }
            emitCompact(out, parsed.project(), "inspect", text, startedNs);
            return 0;
        }
        return liveQuery(parsed, category, label, out, err);
    }

    private static void printHit(PrintStream out, String phrase, String xpath, int raw, int visible) {
        StringBuilder text = new StringBuilder();
        appendHit(text, phrase, xpath, raw, visible);
        out.print(text);
    }

    private static void appendHit(StringBuilder text, String phrase, String xpath, int raw, int visible) {
        text.append("phrase=").append(phrase).append('\n');
        text.append("xpath=").append(xpath).append('\n');
        text.append("rawMatchCount=").append(raw).append('\n');
        text.append("visibleCount=").append(visible).append('\n');
    }

    private static void emitCompact(PrintStream out, Path project, String kind, StringBuilder text, long startedNs) {
        long elapsed = Math.max(0L, (System.nanoTime() - startedNs) / 1_000_000L);
        String printed = CompactReply.withElapsed(CompactReply.shrinkText(project, kind, text.toString()), elapsed);
        if (!printed.endsWith("\n")) printed = printed + "\n";
        out.print(printed);
    }

    /** Live inspect and find-element poll. Still in flight after this is {@code TIMEOUT}, exit {@link #LIVE_QUERY_TIMEOUT_EXIT}. */
    static final long LIVE_QUERY_TIMEOUT_SECONDS = 30L;
    /** Distinct from exit 1 (query failed) and exit 2 (no session or bad usage). */
    static final int LIVE_QUERY_TIMEOUT_EXIT = 3;
    private static volatile long liveQueryTimeoutMillis = LIVE_QUERY_TIMEOUT_SECONDS * 1000L;

    static void setLiveQueryTimeoutMillisForTest(long millis) {
        liveQueryTimeoutMillis = millis;
    }

    static void resetLiveQueryTimeoutForTest() {
        liveQueryTimeoutMillis = LIVE_QUERY_TIMEOUT_SECONDS * 1000L;
    }

    private static int liveQuery(
            WorkbenchCommandLine.Parsed parsed,
            String category,
            String text,
            PrintStream out,
            PrintStream err
    ) {
        long startedNs = System.nanoTime();
        HttpClient http = tools.dscode.control.protocol.speed.ExitHttpClients.track(HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(5)).build());
        java.util.Optional<WorkbenchSessionCommands.SessionState> session;
        try {
            session = WorkbenchSessionCommands.resolveSession(parsed, http);
        } catch (IllegalStateException several) {
            err.println(several.getMessage());
            return 2;
        }
        String op = category == null || category.isBlank() ? "inspect-page" : "find-element";
        String query = flag(parsed, "--query");
        if (query != null && !query.isBlank() && "find-element".equals(commandOf(parsed))) {
            op = "find-element";
        }
        if (session.isEmpty()) {
            if (tools.dscode.control.protocol.LiveHostFile.read(parsed.project()).isPresent()) {
                err.println(WorkbenchCliHelp.structured(op + " needs an isolate worker", "isolate, then retry " + op));
                return 2;
            }
            err.println(WorkbenchCliHelp.structured("start a session first", "isolate, then retry this command."));
            return 2;
        }
        try {
            WorkbenchSessionCommands.SessionState state = session.get();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("op", op);
            if (category != null && !category.isBlank()) body.put("category", category);
            if (text != null && !text.isBlank()) body.put("text", text);
            if (query != null && !query.isBlank()) {
                body.put("query", query);
                String exposure = flag(parsed, "--exposure");
                body.put("exposure", exposure == null || exposure.isBlank() ? "human" : exposure);
            }
            Integer limit = parsed.coordination().limit();
            if (query != null && !query.isBlank() && limit != null) body.put("limit", limit);
            if (hasFlag(parsed, "--explain")) body.put("explain", true);
            if (hasFlag(parsed, "--promote-visual")) body.put("promoteVisual", true);
            JsonNode ack = postSession(http, state, "/commands", body);
            String id = ack.path("id").asText("");
            JsonNode view = ack;
            long deadline = System.nanoTime() + java.time.Duration.ofMillis(liveQueryTimeoutMillis).toNanos();
            while (id != null && !id.isBlank() && System.nanoTime() < deadline) {
                String status = view.path("status").asText("");
                if (!inFlight(status)) {
                    break;
                }
                long remainingMillis = java.time.Duration.ofNanos(deadline - System.nanoTime()).toMillis();
                if (remainingMillis <= 0) {
                    break;
                }
                Thread.sleep(Math.min(100L, remainingMillis));
                if (System.nanoTime() >= deadline) {
                    break;
                }
                view = getSession(http, state, "/commands/" + id);
            }
            String status = view.path("status").asText("");
            if (inFlight(status) || "TIMEOUT".equals(status)) {
                return liveQueryTimeout(op, out, err);
            }
            JsonNode result = view.has("result") ? view.get("result") : view;
            if ("TIMEOUT".equals(result.path("status").asText(""))) {
                return liveQueryTimeout(op, out, err);
            }
            if (result.has("message") && !"SUCCESS".equals(result.path("status").asText(""))) {
                err.println(result.path("message").asText("Page query failed."));
                return 1;
            }
            StringBuilder page = new StringBuilder();
            page.append("source=").append(result.path("source").asText("live-session")).append('\n');
            page.append("frame=").append(tools.dscode.common.composite.ElementOperations.currentFramePath()).append('\n');
            JsonNode hits = result.get("hits");
            if (hits != null && hits.isArray()) {
                for (JsonNode hit : hits) {
                    appendHit(
                            page,
                            hit.path("phrase").asText(""),
                            hit.path("xpath").asText(""),
                            hit.path("rawMatchCount").asInt(0),
                            hit.path("visibleCount").asInt(0)
                    );
                    String forwardedQuery = hit.path("query").asText("");
                    if (!forwardedQuery.isBlank()) page.append("query=").append(forwardedQuery).append('\n');
                    String shownExposure = hit.path("exposure").asText("");
                    if (!shownExposure.isBlank()) page.append("exposure=").append(shownExposure).append('\n');
                    JsonNode nodes = hit.get("nodes");
                    if (nodes != null && nodes.isArray()) {
                        for (JsonNode node : nodes) {
                            page.append("node handle=").append(node.path("handle").asText(""))
                                    .append(" rank=").append(node.path("rank").asText(""))
                                    .append(" text=").append(node.path("text").asText(""))
                                    .append('\n');
                            String sentence = node.path("humanSentence").asText("");
                            if (!sentence.isBlank()) page.append("human=").append(sentence).append('\n');
                            if (node.path("visualOnly").asBoolean(false)) page.append("visualOnly=true\n");
                        }
                    }
                }
            }
            emitCompact(out, parsed.project(), "inspect-page".equals(op) ? "page" : "inspect", page, startedNs);
            return 0;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            err.println("Workbench inspect was interrupted.");
            return 1;
        } catch (RuntimeException | IOException failure) {
            err.println("Workbench inspect failed: " + failure.getMessage());
            return 1;
        }
    }

    private static int liveQueryTimeout(String op, PrintStream out, PrintStream err) {
        String budget = liveQueryTimeoutMillis % 1000L == 0
                ? (liveQueryTimeoutMillis / 1000L) + "s"
                : liveQueryTimeoutMillis + "ms";
        err.println("Workbench " + op + " TIMEOUT after " + budget);
        out.println("status=TIMEOUT");
        return LIVE_QUERY_TIMEOUT_EXIT;
    }

    private static boolean inFlight(String status) {
        return "QUEUED".equals(status)
                || "RUNNING".equals(status)
                || "STILL_WORKING".equals(status)
                || "STOPPING".equals(status);
    }

    private static JsonNode postSession(
            HttpClient http,
            WorkbenchSessionCommands.SessionState state,
            String path,
            Object body
    ) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(state.url() + path))
                .timeout(java.time.Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + state.token())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("HTTP " + response.statusCode() + " " + response.body());
        }
        return JSON.readTree(response.body().isBlank() ? "{}" : response.body());
    }

    private static JsonNode getSession(
            HttpClient http,
            WorkbenchSessionCommands.SessionState state,
            String path
    ) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(state.url() + path))
                .timeout(java.time.Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + state.token())
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("HTTP " + response.statusCode() + " " + response.body());
        }
        return JSON.readTree(response.body().isBlank() ? "{}" : response.body());
    }

    private static String readHtml(WorkbenchCommandLine.Parsed parsed, PrintStream err) {
        String raw = flag(parsed, "--html");
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Path file = Path.of(raw);
        if (!file.isAbsolute()) file = parsed.project().resolve(raw);
        try {
            return java.nio.file.Files.readString(file);
        } catch (java.io.IOException failure) {
            err.println("Workbench inspect failed: " + WorkbenchCliErrors.explain(failure));
            return null;
        }
    }

    private static int agentControl(
            WorkbenchCommandLine.Parsed parsed,
            PrintStream out,
            PrintStream err
    ) {
        return agentControl(parsed, null, out, err);
    }

    private static int agentControl(
            WorkbenchCommandLine.Parsed parsed,
            String verb,
            PrintStream out,
            PrintStream err
    ) {
        String compactFlag = flag(parsed, "--compact");
        boolean compact = compactFlag != null && (compactFlag.isBlank() || Boolean.parseBoolean(compactFlag));
        Map<String, String> args = new LinkedHashMap<>();
        copyFlag(args, parsed, "template");
        copyFlag(args, parsed, "type");
        copyFlag(args, parsed, "url");
        copyFlag(args, parsed, "since");
        copyFlag(args, parsed, "until");
        copyFlag(args, parsed, "events");
        copyFlag(args, parsed, "har");
        copyFlag(args, parsed, "file");
        // upload --file=a --file=b is one list; a single --file stays as it was.
        String files = joinedFlag(parsed, "--file");
        if (files != null && files.contains(",")) args.put("file", files);
        copyFlag(args, parsed, "cdp");
        copyFlag(args, parsed, "session");
        copyFlag(args, parsed, "wait-ms");
        copyFlag(args, parsed, "preset");
        copyFlag(args, parsed, "style");
        copyFlag(args, parsed, "handle");
        copyFlag(args, parsed, "channel");
        copyFlag(args, parsed, "source");
        copyFlag(args, parsed, "out");
        copyFlag(args, parsed, "where");
        copyFlag(args, parsed, "x");
        copyFlag(args, parsed, "y");
        copyFlag(args, parsed, "width");
        copyFlag(args, parsed, "height");
        copyFlag(args, parsed, "geometry");
        copyFlag(args, parsed, "switch");
        copyFlag(args, parsed, "close");
        copyFlag(args, parsed, "html");
        copyFlag(args, parsed, "page");
        copyFlag(args, parsed, "after");
        copyFlag(args, parsed, "target");
        copyFlag(args, parsed, "pane");
        copyFlag(args, parsed, "query");
        copyFlag(args, parsed, "role");
        copyFlag(args, parsed, "name");
        copyFlag(args, parsed, "on-top");
        copyFlag(args, parsed, "headless");
        copyFlag(args, parsed, "color");
        copyFlag(args, parsed, "number");
        copyFlag(args, parsed, "zoom");
        copyFlag(args, parsed, "direction");
        copyFlag(args, parsed, "dim");
        // Overlay-polish flags: chat-poll --wait, overlay --at/--theme/--block, panel-open --tab/--title/--minimized.
        copyFlag(args, parsed, "wait");
        copyFlag(args, parsed, "at");
        copyFlag(args, parsed, "theme");
        copyFlag(args, parsed, "block");
        copyFlag(args, parsed, "tab");
        copyFlag(args, parsed, "title");
        copyFlag(args, parsed, "minimized");
        copyFlag(args, parsed, "steps");
        copyFlag(args, parsed, "scroll");
        copyFlag(args, parsed, "say");
        copyFlag(args, parsed, "choices");
        copyFlag(args, parsed, "prompt");
        copyFlag(args, parsed, "options");
        copyFlag(args, parsed, "pct");
        copyFlag(args, parsed, "label");
        copyFlag(args, parsed, "action");
        copyFlag(args, parsed, "sensitive");
        copyFlag(args, parsed, "scope");
        copyFlag(args, parsed, "ttl");
        copyFlag(args, parsed, "ops");
        copyFlag(args, parsed, "verbose");
        if (hasFlag(parsed, "--verbose") && !args.containsKey("verbose")) args.put("verbose", "true");
        copyFlag(args, parsed, "chat-after");
        copyFlag(args, parsed, "component");
        copyFlag(args, parsed, "mode");
        copyFlag(args, parsed, "mutate");
        copyFlag(args, parsed, "kind");
        copyFlag(args, parsed, "dx");
        copyFlag(args, parsed, "dy");
        copyFlag(args, parsed, "condition");
        copyFlag(args, parsed, "timeout");
        copyFlag(args, parsed, "answer");
        copyFlag(args, parsed, "chat");
        copyFlag(args, parsed, "watch");
        copyFlag(args, parsed, "request");
        copyFlag(args, parsed, "response");
        copyFlag(args, parsed, "ref");
        copyFlag(args, parsed, "value");
        copyFlag(args, parsed, "snap");
        copyFlag(args, parsed, "within");
        copyFlag(args, parsed, "depth");
        copyFlag(args, parsed, "budget");
        copyFlag(args, parsed, "budget-ms");
        copyFlag(args, parsed, "from");
        copyFlag(args, parsed, "strict");
        copyFlag(args, parsed, "rank");
        copyFlag(args, parsed, "scroll-search");
        copyFlag(args, parsed, "duration");
        copyFlag(args, parsed, "expr");
        copyFlag(args, parsed, "format");
        copyFlag(args, parsed, "cursor");
        copyFlag(args, parsed, "world");
        copyFlag(args, parsed, "clip");
        copyFlag(args, parsed, "frame");
        String await = flag(parsed, "--await");
        if (await != null) args.put("await", await.isBlank() ? "true" : await);
        copyFlag(args, parsed, "enter");
        copyFlag(args, parsed, "kinds");
        copyFlag(args, parsed, "fixture");
        // Collaboration flags: snap --include/--exposure, find --purpose, chat-read --last/--mark-read, ask --min-show, panel-open --collapsed.
        copyFlag(args, parsed, "include");
        copyFlag(args, parsed, "exposure");
        copyFlag(args, parsed, "purpose");
        copyFlag(args, parsed, "last");
        copyFlag(args, parsed, "mark-read");
        copyFlag(args, parsed, "min-show");
        copyFlag(args, parsed, "collapsed");
        copyFlag(args, parsed, "human-override");
        copyFlag(args, parsed, "refind");
        copyFlag(args, parsed, "identity");
        copyFlag(args, parsed, "fields");
        copyFlag(args, parsed, "group");
        copyFlag(args, parsed, "priority");
        copyFlag(args, parsed, "echo");
        copyFlag(args, parsed, "items");
        copyFlag(args, parsed, "check");
        copyFlag(args, parsed, "pick");
        // E2b DOM change listener: watch/wait --selector --kinds=childList,attributes,text --debounce --attributes --contains --own --until-change.
        copyFlag(args, parsed, "selector");
        copyFlag(args, parsed, "debounce");
        copyFlag(args, parsed, "attributes");
        copyFlag(args, parsed, "contains");
        if (hasFlag(parsed, "--own")) args.put("own", "true");
        if (hasFlag(parsed, "--until-change")) args.put("until-change", "true");
        if (hasFlag(parsed, "--async")) args.put("async", asyncValue(parsed));
        if (hasFlag(parsed, "--cpu")) args.put("cpu", "true");
        if (hasFlag(parsed, "--list")) args.put("list", "true");
        if (hasFlag(parsed, "--reset")) args.put("reset", "true");
        if (parsed.forwarded() != null) {
            for (String token : parsed.forwarded()) {
                if ("ui".equals(token)) args.put("ui", "true");
                if ("record".equals(token)) args.put("record", "true");
            }
        }
        String command = verb == null || verb.isBlank() ? parsed.command() : verb;
        if (verb == null && selectorTarget(args.get("target"))) {
            if ("screenshot".equals(command)) command = "capture";
            else if ("observe".equals(command) && !args.containsKey("events")) {
                command = "watch";
                if (!args.containsKey("duration") && args.containsKey("wait-ms")) args.put("duration", args.get("wait-ms"));
                if (!args.containsKey("kinds") && args.get("type") != null && !args.get("type").isBlank()) {
                    args.put("kinds", args.get("type"));
                }
            }
        }
        if ("arrow".equals(parsed.command())) {
            if (parsed.coordination().inboxFrom() != null) args.put("from", parsed.coordination().inboxFrom());
            if (parsed.coordination().inboxTo() != null) args.put("to", parsed.coordination().inboxTo());
        }
        if ("navigate".equals(command)) {
            // The Gherkin navigate rules: a URL.* config key, a literal http(s)/file/data/about URL, or fixture:<name>.
            String url = args.get("url");
            if ((url == null || url.isBlank()) && flag(parsed, "--url-key") != null) url = flag(parsed, "--url-key");
            String resolved = tools.dscode.common.agentfast.FixturePages.isFixture(url)
                    ? url.trim() : UrlKeys.resolve(parsed.project(), url);
            if (hasFlag(parsed, "--include-data-url")) args.put("include-data-url", "true");
            copyFlag(args, parsed, "include-data-url");
            if (resolved != null && !resolved.isBlank()) args.put("url", resolved);
            else if (url != null) args.put("url", url);
            if (!args.containsKey("target")) args.put("target", "browser:auto");
        }
        if ("chat-poll".equals(command) && parsed.coordination().inboxFrom() != null) {
            args.put("from", parsed.coordination().inboxFrom());
        }
        if (parsed.coordination().text() != null) args.put("text", parsed.coordination().text());
        if (parsed.coordination().limit() != null) args.put("limit", parsed.coordination().limit().toString());
        if (parsed.coordination().id() != null) args.put("id", parsed.coordination().id());
        if (hasFlag(parsed, "--start")) args.put("start", "true");
        if ("observe".equals(command) && hasFlag(parsed, "--follow") && !args.containsKey("wait-ms")) {
            args.put("wait-ms", Long.toString(followWaitMs(args.get("timeout"))));
        }
        if ("record".equals(command)) {
            for (String flag : List.of(
                    "stop", "status", "pause", "resume", "script", "save", "load", "list",
                    "export", "run", "inject", "rename", "reject", "accept", "context",
                    "editor", "edit", "move", "nest", "outdent", "add", "delete", "popout", "popin"
            )) {
                if (hasFlag(parsed, "--" + flag)) args.put(flag, "true");
            }
            for (String flag : List.of(
                    "name", "format", "out", "from", "to", "index", "literal", "session",
                    "kind", "value", "query", "role", "id", "ref", "frame", "window", "source", "text",
                    "depth", "panel"
            )) {
                copyFlag(args, parsed, flag);
            }
            StringBuilder params = new StringBuilder();
            if (parsed.forwarded() != null) {
                for (String token : parsed.forwarded()) {
                    if (token != null && token.startsWith("--param=")) {
                        if (!params.isEmpty()) params.append('|');
                        params.append(token.substring("--param=".length()));
                    }
                }
            }
            if (!params.isEmpty()) args.put("param", params.toString());
        }
        if ("tabs".equals(command) && !args.containsKey("switch") && !args.containsKey("close")) {
            Path project = parsed.project();
            String runId = boundRunId(parsed);
            ObjectNode reply = ProtoVerbs.listTabs(project, args, runId);
            if (reply != null) {
                String printed = tools.dscode.common.agentfast.AgentEnvelope.ensure(
                        reply.toString(), command, 0, project, runId);
                printAgentReply(out, printed, args.get("format"), compact);
                if (!reply.path("ok").asBoolean() && !compact) {
                    err.print(failureLine(reply.path("error").asText("tab enumeration failed"), command));
                }
                return reply.path("ok").asBoolean() ? 0 : 1;
            }
        }
        List<String> extra = new ArrayList<>();
        // extra is filled below; the live-worker post uses the same maps.
        java.util.Optional<tools.dscode.control.protocol.LiveBridgeFile.Bridge> liveBridge =
                pageTargetFor(parsed.project(), args.get("session"), command, args);
        String[] forwarded = parsed.forwarded();
        if (forwarded != null) {
            for (int index = 0; index < forwarded.length; index++) {
                String token = forwarded[index];
                if (token == null) continue;
                if (token.startsWith("--arg=")) extra.add(token.substring("--arg=".length()));
                else if ("--arg".equals(token) && index + 1 < forwarded.length) extra.add(forwarded[++index]);
            }
        }
        // selftest launches its own Chrome. Posting it to the start host swaps that
        // host's page driver, so a later border lands on the bench instead of the page.
        if (liveBridge.isPresent() && !"selftest".equals(command)) {
            long forwardStarted = System.nanoTime();
            long askedAt = System.currentTimeMillis();
            tools.dscode.common.agentfast.AgentForward.Posted posted = tools.dscode.common.agentfast.AgentForward.post(
                    liveBridge.get(),
                    command,
                    args,
                    extra,
                    parsed.project(),
                    boundRunId(parsed),
                    parsed.coordination().agentId()
            );
            if (posted.error() != null && !posted.error().isBlank()) {
                Map<String, String> recovered = "ask-and-wait".equals(command) || "answer-wait".equals(command)
                        ? tools.dscode.common.agentcontrol.AnswerRecovery.find(
                        parsed.project(),
                        boundRunId(parsed),
                        askedAt,
                        args.get("id"),
                        splitChoiceList(args.get("choices")))
                        : null;
                if (recovered != null) {
                    Map<String, Object> body = new java.util.LinkedHashMap<>();
                    body.put("ok", true);
                    body.put("op", command);
                    body.put("value", recovered.get("value"));
                    body.put("choice", recovered.get("value"));
                    body.put("id", recovered.getOrDefault("id", args.getOrDefault("id", "")));
                    body.put("applied", true);
                    body.put("recovered", true);
                    long totalMs = Math.max(0L, (System.nanoTime() - forwardStarted) / 1_000_000L);
                    try {
                        String printed = tools.dscode.common.agentfast.AgentEnvelope.ensure(
                                JSON.writeValueAsString(body), command, totalMs, parsed.project(), boundRunId(parsed));
                        printAgentReply(out, printed, compact ? args.get("format") : null, compact);
                    } catch (java.io.IOException failure) {
                        err.println(failure.getMessage());
                        return 1;
                    }
                    return 0;
                }
                err.println(posted.error());
                return posted.exit() == 0 ? 1 : posted.exit();
            }
            long totalMs = Math.max(0L, (System.nanoTime() - forwardStarted) / 1_000_000L);
            String printed = tools.dscode.common.agentfast.AgentEnvelope.ensure(
                    tools.dscode.common.agentfast.ReplyFields.restamp(posted.bodyJson(), totalMs),
                    command,
                    totalMs,
                    parsed.project(),
                    boundRunId(parsed)
            );
            printAgentReply(out, printed, args.get("format"), compact);
            if (posted.exit() != 0 && !compact) {
                String error = "agent command failed";
                try {
                    var node = JSON.readTree(posted.bodyJson());
                    if (node.has("error") && !node.get("error").isNull()) error = node.get("error").asText(error);
                } catch (java.io.IOException ignored) {
                    // The body is already printed.
                }
                err.print(failureLine(error, command));
            }
            return posted.exit();
        }
        if (failFastWithoutBrowser(command, args)) {
            if (!compact) err.print(WorkbenchCliHelp.structured("no live browser", "run start --url= --browser="));
            String printed = tools.dscode.common.agentfast.AgentEnvelope.ensure(
                    "{\"ok\":false,\"error\":\"no live browser\",\"op\":\"" + command + "\"}",
                    command,
                    0,
                    parsed.project(),
                    boundRunId(parsed)
            );
            printAgentReply(out, printed, compact ? args.get("format") : null, compact);
            return 1;
        }
        AgentControl.Result result = AgentControl.execute(
                parsed.project(),
                boundRunId(parsed),
                command,
                args,
                extra,
                parsed.coordination().agentId()
        );
        try {
            String printed = tools.dscode.common.agentfast.AgentEnvelope.ensure(
                    JSON.writeValueAsString(result.body()),
                    command,
                    0,
                    parsed.project(),
                    boundRunId(parsed)
            );
            printAgentReply(out, printed, args.get("format"), compact);
        } catch (java.io.IOException failure) {
            err.println(failure.getMessage());
            return 1;
        }
        if (result.exit() != 0 && !compact) {
            Object error = result.body().get("error");
            err.print(failureLine(error == null ? "agent command failed" : String.valueOf(error), command));
        }
        return result.exit();
    }

    private static void printAgentReply(PrintStream out, String reply, String format, boolean compact) {
        if (compact) reply = tools.dscode.common.agentfast.AgentEnvelope.compact(reply);
        if ("lines".equals(format)) reply = tools.dscode.common.agentfast.AgentEnvelope.renderLines(reply);
        out.println(QuietWarnings.dropNoise(reply));
    }

    private static List<String> splitChoiceList(String raw) {
        return AgentControl.choiceList(raw);
    }

    /** A target-selector string, not panel `page` or `popup`. */
    private static boolean selectorTarget(String target) {
        if (target == null) return false;
        String text = target.trim();
        return text.startsWith("browser:") || text.startsWith("desktop:") || text.startsWith("ref:");
    }

    /** One {@code error:} line. A missing browser names {@code start}, not the usage row. */
    private static String failureLine(String error, String command) {
        String text = error == null ? "agent command failed" : error.strip();
        if (text.startsWith("error:")) text = text.substring("error:".length()).strip();
        if (text.contains("no live browser")) {
            return WorkbenchCliHelp.structured("no live browser", "run start --url= --browser=");
        }
        if ("stale_ref".equals(text)) {
            return WorkbenchCliHelp.structured("stale_ref", "pass --refind=chain");
        }
        if (text.startsWith("unknown field ")) {
            return WorkbenchCliHelp.structured(text, "Pass one of the known names.");
        }
        if ("timeout".equals(text) || text.contains("timeout is milliseconds") || text.contains("--timeout")) {
            return WorkbenchCliHelp.structured(text, "pass --timeout=<ms>");
        }
        return WorkbenchCliHelp.usageError(text, command);
    }

    private static java.util.Optional<tools.dscode.control.protocol.LiveBridgeFile.Bridge> livePageTarget(
            java.nio.file.Path project,
            String sessionId
    ) {
        return tools.dscode.control.protocol.LiveSessionAttach.resolve(project, sessionId, false)
                .map(tools.dscode.control.protocol.LiveSessionAttach.Attached::bridge);
    }

    /**
     * The implicit frame list and operations on its CDP ids use the start host.
     * An explicit session selects its own browser.
     */
    static java.util.Optional<tools.dscode.control.protocol.LiveBridgeFile.Bridge> pageTargetFor(
            java.nio.file.Path project,
            String sessionId,
            String command,
            java.util.Map<String, String> args
    ) {
        String enter = args == null ? null : args.get("enter");
        boolean reset = args != null && "true".equals(args.get("reset"));
        String frame = args == null ? null : args.get("frame");
        boolean frameList = "frame".equals(command) && (enter == null || enter.isBlank()) && !reset;
        boolean listedId = ("frame".equals(command) && cdpFrameId(enter))
                || (("snap".equals(command) || "eval".equals(command)) && cdpFrameId(frame));
        if ((sessionId == null || sessionId.isBlank()) && (frameList || listedId)) {
            java.util.Optional<tools.dscode.control.protocol.LiveSessionAttach.Attached> start =
                    tools.dscode.control.protocol.LiveSessionAttach.start(project);
            if (start.isPresent()) return java.util.Optional.of(start.get().bridge());
        }
        return livePageTarget(project, sessionId);
    }

    private static boolean cdpFrameId(String token) {
        return token != null && token.matches("[0-9A-Fa-f]{32}");
    }

    private static boolean alivePid(long pid) {
        return pid > 0 && ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    private static final java.util.Set<String> LIVE_PAGE_VERBS = java.util.Set.of(
            "highlight", "unhighlight", "overlay", "overlay-remove",
            "label", "unlabel", "border", "unborder", "arrow", "unarrow",
            "step-badge", "unstep-badge", "magnifier", "unmagnifier",
            "spotlight", "unspotlight",
            "html-write", "html-replace", "html-insert", "html-remove", "html-cleanup",
            "screenshot", "observe", "capture-scenario"
    );

    /** Page verbs with no offline file and no live worker or start host. */
    private static boolean failFastWithoutBrowser(String command, Map<String, String> args) {
        if (command == null || !LIVE_PAGE_VERBS.contains(command)) return false;
        if (args.containsKey("html") || args.containsKey("page")) return false;
        if (("observe".equals(command) || "capture-scenario".equals(command)) && (args.containsKey("events") || args.containsKey("har"))) return false;
        if ("screenshot".equals(command) && !args.containsKey("out")) return false;
        if (("highlight".equals(command) || "unhighlight".equals(command)) && !args.containsKey("handle")) return false;
        if (("overlay".equals(command) || "label".equals(command)) && !args.containsKey("text")) return false;
        return true;
    }

    private static String boundRunId(WorkbenchCommandLine.Parsed parsed) {
        String runId = parsed.coordination().runId();
        if (runId != null && !runId.isBlank()) return runId;
        java.util.Optional<tools.dscode.control.protocol.LiveBridgeFile.Bridge> worker =
                tools.dscode.control.protocol.LiveBridgeFile.read(parsed.project());
        if (worker.isPresent() && alivePid(worker.get().pid())) return worker.get().sessionId();
        return ConsumerReadyCommands.sessionId(parsed.project());
    }

    private static void copyFlag(Map<String, String> args, WorkbenchCommandLine.Parsed parsed, String name) {
        String value = flag(parsed, "--" + name);
        if (value != null && !value.isBlank()) args.put(name, value);
    }

    /** {@code observe --follow} waits this many milliseconds, then returns in this process. */
    private static long followWaitMs(String timeout) {
        long seconds = 0;
        if (timeout != null && !timeout.isBlank()) {
            try {
                seconds = Long.parseLong(timeout.trim());
            } catch (NumberFormatException ignored) {
                seconds = 0;
            }
        }
        if (seconds < 0) seconds = 0;
        if (seconds > 120) seconds = 120;
        return seconds * 1000L;
    }

    private static String flag(WorkbenchCommandLine.Parsed parsed, String name) {
        String[] args = parsed.forwarded();
        if (args == null) return null;
        for (int index = 0; index < args.length; index++) {
            String token = args[index];
            if (token == null) continue;
            if (token.startsWith(name + "=")) return token.substring(name.length() + 1);
            if (name.equals(token)) {
                if (index + 1 < args.length && args[index + 1] != null && !args[index + 1].startsWith("--")) return args[index + 1];
                return "";
            }
        }
        return null;
    }

    /** Every value of a repeated flag, comma-joined; null when the flag is absent. */
    private static String joinedFlag(WorkbenchCommandLine.Parsed parsed, String name) {
        String[] args = parsed.forwarded();
        if (args == null) return null;
        List<String> values = new ArrayList<>();
        for (int index = 0; index < args.length; index++) {
            String token = args[index];
            if (token == null) continue;
            if (token.startsWith(name + "=")) values.add(token.substring(name.length() + 1));
            else if (name.equals(token)) {
                if (index + 1 < args.length && args[index + 1] != null && !args[index + 1].startsWith("--")) values.add(args[index + 1]);
                else values.add("true");
            }
        }
        return values.isEmpty() ? null : String.join(",", values);
    }

    /** Bare {@code --async} is true. {@code --async=false} stays off. The next token is not the value. */
    private static String asyncValue(WorkbenchCommandLine.Parsed parsed) {
        String[] args = parsed.forwarded();
        if (args == null) return "true";
        for (String token : args) {
            if (token != null && token.startsWith("--async=")) {
                String value = token.substring("--async=".length()).trim();
                if ("false".equalsIgnoreCase(value) || "0".equals(value)) return "false";
                return "true";
            }
        }
        return "true";
    }

    private static boolean hasFlag(WorkbenchCommandLine.Parsed parsed, String name) {
        String[] args = parsed.forwarded();
        if (args == null) return false;
        for (String token : args) {
            if (token == null) continue;
            if (name.equals(token) || token.startsWith(name + "=")) return true;
        }
        return false;
    }

    private static String commandOf(WorkbenchCommandLine.Parsed parsed) {
        return parsed.command() == null ? "" : parsed.command();
    }

    private static void printEmpty(
            WorkbenchCommandLine.Parsed parsed,
            String browser,
            PrintStream out,
            PrintStream err
    ) {
        String block = "status=EMPTY\n"
                + "tags=" + text(parsed.tags()) + "\n"
                + "name=" + text(parsed.name()) + "\n"
                + "example=" + text(parsed.example()) + "\n"
                + "browser=" + text(browser) + "\n"
                + "select=" + parsed.selects();
        out.println(block);
        err.println(block);
    }

    private static void publishQuietly(
            WorkbenchCommandLine.Parsed parsed,
            AgentCoordination.Run run,
            WorkbenchFeatureIndex.Selection selection,
            ByteArrayOutputStream capturedOut,
            ByteArrayOutputStream capturedErr,
            String status,
            String environment,
            String browser,
            PrintStream out,
            PrintStream err,
            String[] fault
    ) {
        try {
            String console = capturedOut.toString(StandardCharsets.UTF_8) + capturedErr.toString(StandardCharsets.UTF_8);
            ByteArrayOutputStream summarySink = new ByteArrayOutputStream();
            PrintStream summaryOut = new PrintStream(summarySink, true, StandardCharsets.UTF_8);
            WorkbenchRunReports.publish(
                    parsed.project(),
                    run.runId(),
                    selection == null ? List.of() : selection.hits(),
                    console,
                    status,
                    environment,
                    browser,
                    summaryOut
            );
            String summary = summarySink.toString(StandardCharsets.UTF_8).strip();
            String pointer = run.runId() == null || run.runId().isBlank()
                    ? null
                    : "console=.pickleball/runs/" + run.runId() + "/console/";
            WorkbenchRunReports.presentLaunch(
                    out,
                    err,
                    capturedOut.toString(StandardCharsets.UTF_8),
                    parsed.quiet(),
                    summary,
                    pointer,
                    fault == null ? null : fault[0],
                    fault == null ? null : fault[1]
            );
        } catch (Exception failure) {
            err.println("Workbench summary was not written: " + failure.getMessage());
        }
    }

    private static String tagsForLaunch(
            WorkbenchFeatureIndex.Selection selection,
            String tags,
            PrintStream err
    ) {
        if (selection == null || !selection.fullScanFallback()) return tags;
        String reason = selection.fallbackReason() == null ? "" : selection.fallbackReason();
        if (!reason.contains("unsupported tag expression")) return tags;
        String original = tags == null ? "" : tags;
        err.println(WorkbenchTagFallback.warning(reason, original));
        String rewritten = WorkbenchTagFallback.cucumberTags(original);
        return rewritten == null || rewritten.isBlank() ? tags : rewritten;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String agentId(WorkbenchCommandLine.Parsed parsed) {
        return parsed.coordination().agentId();
    }

    private static boolean inconclusive(AgentCoordination.DiagnosticSignal signal) {
        if (signal == null || signal.outcome() == null || signal.outcome().isBlank()) return true;
        return "RUNNING".equalsIgnoreCase(signal.outcome()) || "IN_PROGRESS".equalsIgnoreCase(signal.outcome());
    }

    private static String[] launchFault(
            String runId,
            ByteArrayOutputStream capturedOut,
            ByteArrayOutputStream capturedErr,
            int exit,
            boolean zeroSteps
    ) {
        String captured = capturedOut.toString(StandardCharsets.UTF_8) + capturedErr.toString(StandardCharsets.UTF_8);
        String cause = launchCause(captured);
        if (cause == null || cause.isBlank()) cause = "Maven exited " + exit + " before any scenario.";
        String fix = zeroSteps
                ? "A before-all hook or launch step failed before any step ran. Read .pickleball/runs/"
                + runId + "/console/ and fix that hook, then run again."
                : "Read .pickleball/runs/" + runId + "/console/ and fix the reported cause, then run again.";
        return new String[]{cause, fix};
    }

    static String launchCause(String captured) {
        if (captured == null || captured.isBlank()) return null;
        String caused = null;
        String exception = null;
        String error = null;
        for (String raw : captured.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty()) continue;
            if (line.startsWith("Caused by:")) {
                caused = line;
                continue;
            }
            if (!line.startsWith("at ") && !line.startsWith("[ERROR]")
                    && (line.contains("Exception") || line.matches(".*\\bError:.*"))) {
                exception = line;
            }
            if (line.startsWith("[ERROR]") && !mavenNoise(line)) error = line;
        }
        if (caused != null) return caused;
        if (exception != null) return exception;
        return error;
    }

    private static boolean mavenNoise(String line) {
        return line.contains("Please refer")
                || line.contains("To see the full stack")
                || line.contains("Re-run Maven")
                || line.contains("-> [Help");
    }

    static boolean shouldWarnMissingProfile(Path project, String runId) {
        if (!testsRan(project, runId)) return false;
        if (project == null || runId == null || runId.isBlank()) return false;
        Path workspace = Workspace.directory(project, runId);
        if (!Workspace.exists(workspace)) return true;
        String mode = Workspace.readRunVars(workspace).get(PKB_props.PKB_REPORTING_MODE);
        if (mode == null || mode.isBlank()) return true;
        return !"diagnostic".equalsIgnoreCase(mode.trim());
    }

    private static boolean testsRan(Path project, String runId) {
        if (project == null || runId == null || runId.isBlank()) return false;
        try {
            Path runDir = AgentCoordination.runDirectory(project, runId);
            if (hasScenarioDir(runDir.resolve("diagnostic"))) return true;
            if (!Files.isDirectory(runDir)
                    && hasScenarioDir(project.resolve("reports").resolve("diagnostic-runs").resolve(runId))) {
                return true;
            }
        } catch (RuntimeException | IOException ignored) {
            // An unsafe run id is not evidence that tests ran.
        }
        Path index = AgentCoordination.findRunIndex(project, runId);
        if (index != null && Files.isRegularFile(index)) {
            try {
                JsonNode root = JSON.readTree(index.toFile());
                int total = root.path("counts").path("total").asInt(0);
                if (total > 0 && "COMPLETE".equalsIgnoreCase(root.path("completion").asText(""))) return true;
            } catch (IOException ignored) {
                // Unreadable index is not a completed run.
            }
        }
        Instant started = recordStarted(safeRecord(project, runId));
        return surefireTestsRan(project, started);
    }

    private static Path safeRecord(Path project, String runId) {
        try {
            return AgentCoordination.runDirectory(project, runId).resolve(AgentCoordination.RECORD_FILE);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean hasScenarioDir(Path root) throws IOException {
        if (root == null || !Files.isDirectory(root)) return false;
        try (var walk = Files.walk(root, 6)) {
            return walk.anyMatch(path -> {
                if (!Files.isDirectory(path)) return false;
                Path parent = path.getParent();
                if (parent == null || parent.getFileName() == null) return false;
                if (!"scenarios".equals(parent.getFileName().toString())) return false;
                return Files.isRegularFile(path.resolve("events.jsonl"))
                        || Files.isRegularFile(path.resolve("summary.json"));
            });
        }
    }

    private static boolean surefireTestsRan(Path project, Instant started) {
        Pattern tests = Pattern.compile("\\btests=\"(\\d+)\"");
        for (Path dir : List.of(
                project.resolve("target").resolve("surefire-reports"),
                project.resolve("build").resolve("test-results").resolve("test")
        )) {
            if (!Files.isDirectory(dir)) continue;
            try (var children = Files.list(dir)) {
                for (Path file : children.filter(Files::isRegularFile).toList()) {
                    String name = file.getFileName() == null ? "" : file.getFileName().toString();
                    if (!name.endsWith(".xml")) continue;
                    if (started != null && !surefireBelongsToRun(file, started)) continue;
                    String text;
                    try {
                        text = Files.readString(file);
                    } catch (IOException ignored) {
                        continue;
                    }
                    Matcher matcher = tests.matcher(text);
                    while (matcher.find()) {
                        if (Integer.parseInt(matcher.group(1)) > 0) return true;
                    }
                }
            } catch (IOException ignored) {
                // A missing report directory is not a result.
            }
        }
        return false;
    }

    private record Observed(String status, int exitCode, int failureCount, String failureSummary, boolean zeroSteps) {
        private Observed(String status, int exitCode) {
            this(status, exitCode, 0, null, false);
        }

        private Observed(String status, int exitCode, int failureCount, String failureSummary) {
            this(status, exitCode, failureCount, failureSummary, false);
        }
    }

    /**
     * Maven {@code testFailureIgnore} can exit 0 when scenarios failed.
     * The current run's {@code run-index.json} is authoritative for status,
     * including a Surefire Error recorded as {@code counts.errors} or outcome
     * {@code ERROR}. The failure count is the larger of the index and Surefire XML.
     */
    private static Observed observe(
            Path project, String runId, int mavenExit, boolean empty, String console, Instant launchedAt
    ) {
        if (empty) {
            return new Observed("EMPTY", mavenExit == 0 ? 1 : mavenExit);
        }
        AgentCoordination.DiagnosticSignal signal = AgentCoordination.readDiagnosticSignal(project, runId, launchedAt);
        DiagnosticVerdict verdict = surefireVerdict(project, launchedAt);
        int recordedSteps = WorkbenchRunReports.recordedExecutedSteps(project, runId, console);
        boolean failed = (signal != null && signal.failed()) || (verdict != null && verdict.failed());
        if (failed && recordedSteps == 0) {
            int exit = mavenExit == 0 ? 1 : mavenExit;
            return new Observed("LAUNCH_ERROR", exit, 0, null, true);
        }
        if (signal != null && (signal.failed() || "PASSED".equalsIgnoreCase(signal.outcome()))) {
            if (signal.failed() || signal.failureCount() > 0) {
                int count = Math.max(signal.failureCount(), 1);
                if (verdict != null && verdict.failures() > count) count = verdict.failures();
                int exit = mavenExit == 0 ? count : mavenExit;
                return new Observed("FAILED", exit, count, signal.failureSummary());
            }
            if (verdict != null && verdict.failed()) {
                int count = Math.max(verdict.failures(), 1);
                int exit = mavenExit == 0 ? count : mavenExit;
                return new Observed("FAILED", exit, count, null);
            }
            return new Observed("PASSED", 0);
        }
        if (mavenExit != 0 && inconclusive(signal) && (verdict == null || (!verdict.failed() && !verdict.passed()))) {
            return new Observed("LAUNCH_ERROR", mavenExit);
        }
        if (verdict == null) {
            return new Observed(mavenExit == 0 ? "PASSED" : "FAILED", mavenExit);
        }
        if (verdict.failed()) {
            int exit = mavenExit == 0 ? Math.max(verdict.failures(), 1) : mavenExit;
            return new Observed("FAILED", exit, verdict.failures(), null);
        }
        if (verdict.passed()) {
            return new Observed("PASSED", 0);
        }
        return new Observed(mavenExit == 0 ? "PASSED" : "FAILED", mavenExit);
    }

    private static String captured(ByteArrayOutputStream out, ByteArrayOutputStream err) {
        return out.toString(StandardCharsets.UTF_8) + err.toString(StandardCharsets.UTF_8);
    }

    private record DiagnosticVerdict(String outcome, int failures) {
        boolean failed() {
            return failures > 0
                    || "FAILED".equalsIgnoreCase(outcome)
                    || "AMBIGUOUS".equalsIgnoreCase(outcome);
        }

        boolean passed() {
            return failures == 0 && "PASSED".equalsIgnoreCase(outcome);
        }
    }

    private static final Pattern SUREFIRE_FAILURES = Pattern.compile("\\bfailures=\"(\\d+)\"");
    private static final Pattern SUREFIRE_ERRORS = Pattern.compile("\\berrors=\"(\\d+)\"");

    private static DiagnosticVerdict surefireVerdict(Path project, Instant started) {
        int failures = 0;
        boolean sawReport = false;
        for (Path dir : List.of(
                project.resolve("target").resolve("surefire-reports"),
                project.resolve("build").resolve("test-results").resolve("test")
        )) {
            if (!Files.isDirectory(dir)) continue;
            try (var children = Files.list(dir)) {
                for (Path file : children.filter(Files::isRegularFile).toList()) {
                    String name = file.getFileName() == null ? "" : file.getFileName().toString();
                    if (!name.endsWith(".xml")) continue;
                    if (started != null && !surefireBelongsToRun(file, started)) continue;
                    String text;
                    try {
                        text = Files.readString(file);
                    } catch (IOException ignored) {
                        continue;
                    }
                    if (!text.contains("<testsuite") && !text.contains("<testsuites")) continue;
                    sawReport = true;
                    failures += attributeSum(SUREFIRE_FAILURES, text) + attributeSum(SUREFIRE_ERRORS, text);
                }
            } catch (IOException ignored) {
                // A missing report directory is not a result.
            }
        }
        if (!sawReport) return null;
        return new DiagnosticVerdict(failures > 0 ? "FAILED" : "PASSED", failures);
    }

    private static boolean surefireBelongsToRun(Path file, Instant started) {
        try {
            Instant modified = Files.getLastModifiedTime(file).toInstant();
            return !modified.isBefore(started.minusSeconds(2));
        } catch (IOException ignored) {
            return true;
        }
    }

    private static Instant recordStarted(Path recordFile) {
        if (recordFile == null || !Files.isRegularFile(recordFile)) return null;
        try {
            JsonNode root = JSON.readTree(recordFile.toFile());
            String text = root.path("startedAt").asText("");
            if (text.isBlank()) return null;
            return Instant.parse(text);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int attributeSum(Pattern pattern, String text) {
        String body = text == null ? "" : text;
        if (body.contains("<testsuites")) {
            body = body.replaceAll("(?s)<testsuites\\b[^>]*>", "").replace("</testsuites>", "");
        }
        int sum = 0;
        Matcher matcher = pattern.matcher(body);
        while (matcher.find()) {
            sum += Integer.parseInt(matcher.group(1));
        }
        return sum;
    }

    private static int recordDiscover(
            WorkbenchCommandLine.Parsed parsed,
            PrintStream out,
            PrintStream err,
            int mavenExit,
            String runId
    ) {
        return printCatalog(
                parsed.project(), out, err, mavenExit, "workbench-discover", true, runId, agentId(parsed)
        );
    }

    static final String NO_RETAINED_PROFILE_WARNING =
            "WARNING: Workbench finished but run-catalog.json has no retained pkb_run_profile. "
                    + "The run result stands. To retain the profile, set pkb_reportingmode=diagnostic "
                    + "in the workspace runvars (workspace-edit) and run again.";

    static int printCatalog(
            Path project,
            PrintStream out,
            PrintStream err,
            int mavenExit,
            String purpose,
            boolean writeSnapshot,
            String runId,
            String agentId
    ) {
        try {
            LastDiscoverSnapshot.CatalogRun latest = LastDiscoverSnapshot.catalogRun(project, purpose, runId);
            if (latest == null) latest = LastDiscoverSnapshot.latestCatalogRun(project);
            if (latest == null || latest.runProfile() == null || latest.runProfile().isBlank()) {
                if (shouldWarnMissingProfile(project, runId)) err.println(NO_RETAINED_PROFILE_WARNING);
                return mavenExit;
            }
            String profile = WorkspaceSeed.replayableProfile(latest.runProfile(), project);
            if (profile == null || profile.isBlank()) {
                if (shouldWarnMissingProfile(project, runId)) err.println(NO_RETAINED_PROFILE_WARNING);
                return mavenExit;
            }
            if (writeSnapshot) {
                LastDiscoverSnapshot.write(project, latest.runId(), latest.catalog(), profile, agentId);
            }
            if (out != null) {
                out.println("run-catalog.json: " + latest.catalog());
                out.println("retained pkb_run_profile: " + profile);
                if (writeSnapshot) {
                    out.println("NEXT: confirm --tags/--name/--example. When a Workbench window is already open, drive that session with open-scenario, example, play, execute-step, stop, and diagnostic-run. Otherwise isolate, then execute-step / status / events / stop. Do not open the GUI for your own testing. Open it to show a person a specific run, or when they ask. Close it when you are done showing it. While testing for yourself, stay headless. Opening the window loads the run you already have. It does not start a second test.");
                }
            }
            return mavenExit;
        } catch (Exception failure) {
            err.println("Could not read retained pkb_run_profile: " + failure.getMessage());
            return mavenExit == 0 ? 1 : mavenExit;
        }
    }

    /** Launch stdout/stderr. Head and tail are kept so a huge run cannot exhaust the test heap. */
    static ByteArrayOutputStream captureBuffer() {
        return new CaptureBuffer();
    }

    /**
     * Bounded stand-in for the launch console. The first {@link #HEAD} bytes and
     * the last {@link #TAIL} bytes are kept. {@code launchCause} reads the tail,
     * so the last {@code Caused by} line survives. Bytes in the middle are counted
     * and replaced with one truncation line.
     */
    static final class CaptureBuffer extends ByteArrayOutputStream {
        static final int HEAD = 256 * 1024;
        static final int TAIL = 512 * 1024;
        private final byte[] tail = new byte[TAIL];
        private int tailStart;
        private int tailFilled;
        private long dropped;
        private boolean truncated;

        @Override
        public synchronized void write(int bite) {
            byte[] one = {(byte) bite};
            write(one, 0, 1);
        }

        @Override
        public synchronized void write(byte[] buffer, int offset, int length) {
            if (buffer == null) throw new NullPointerException();
            if (offset < 0 || length < 0 || offset > buffer.length - length) {
                throw new IndexOutOfBoundsException();
            }
            if (length == 0) return;
            int room = HEAD - count;
            if (room > 0) {
                int take = Math.min(room, length);
                super.write(buffer, offset, take);
                offset += take;
                length -= take;
            }
            if (length > 0) {
                appendTail(buffer, offset, length);
                truncated = true;
            }
        }

        @Override
        public synchronized void reset() {
            super.reset();
            tailStart = 0;
            tailFilled = 0;
            dropped = 0;
            truncated = false;
        }

        @Override
        public synchronized int size() {
            if (!truncated) return count;
            long total = (long) count + markerBytes().length + tailFilled;
            return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
        }

        /** Head, the truncation marker, and the tail. Not the head alone. */
        @Override
        public synchronized byte[] toByteArray() {
            if (!truncated) return super.toByteArray();
            byte[] mark = markerBytes();
            byte[] tail = tailBytes();
            byte[] out = new byte[count + mark.length + tail.length];
            System.arraycopy(buf, 0, out, 0, count);
            System.arraycopy(mark, 0, out, count, mark.length);
            System.arraycopy(tail, 0, out, count + mark.length, tail.length);
            return out;
        }

        @Override
        public synchronized void writeTo(java.io.OutputStream out) throws java.io.IOException {
            if (!truncated) {
                super.writeTo(out);
                return;
            }
            out.write(toByteArray());
        }

        @Override
        public synchronized String toString() {
            return toString(StandardCharsets.UTF_8);
        }

        @Override
        public synchronized String toString(Charset charset) {
            if (!truncated) return super.toString(charset);
            return new String(toByteArray(), charset);
        }

        @Override
        @Deprecated
        public synchronized String toString(int hibyte) {
            byte[] bytes = toByteArray();
            return new String(bytes, hibyte, 0, bytes.length);
        }

        private byte[] markerBytes() {
            return ("\n... console truncated " + dropped + " bytes ...\n").getBytes(StandardCharsets.US_ASCII);
        }

        private void appendTail(byte[] buffer, int offset, int length) {
            if (length >= TAIL) {
                dropped += tailFilled + (long) length - TAIL;
                System.arraycopy(buffer, offset + length - TAIL, tail, 0, TAIL);
                tailStart = 0;
                tailFilled = TAIL;
                return;
            }
            int first = Math.min(length, TAIL - tailStart);
            System.arraycopy(buffer, offset, tail, tailStart, first);
            int rest = length - first;
            if (rest > 0) System.arraycopy(buffer, offset + first, tail, 0, rest);
            if (tailFilled + length > TAIL) {
                dropped += tailFilled + (long) length - TAIL;
                tailFilled = TAIL;
            } else {
                tailFilled += length;
            }
            tailStart = (tailStart + length) % TAIL;
        }

        private byte[] tailBytes() {
            if (tailFilled == 0) return new byte[0];
            byte[] out = new byte[tailFilled];
            if (tailFilled < TAIL || tailStart == 0) {
                System.arraycopy(tail, 0, out, 0, tailFilled);
                return out;
            }
            int first = TAIL - tailStart;
            System.arraycopy(tail, tailStart, out, 0, first);
            System.arraycopy(tail, 0, out, first, tailStart);
            return out;
        }
    }

    @FunctionalInterface
    interface MavenRunner {
        int run(Path project, List<String> command, PrintStream out, PrintStream err);
    }
}
