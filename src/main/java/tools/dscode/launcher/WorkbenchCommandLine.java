package tools.dscode.launcher;

import tools.dscode.common.reporting.diagnostic.ReportRetentionPolicy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Parses Maven-exec-friendly Workbench launcher arguments. */
final class WorkbenchCommandLine {
    static final Set<String> FORWARDED_COMMANDS = Set.of(
            "sync", "worker-check", "live-check", "ui", "mcp", "isolate", "session-start", "session"
    );
    static final Set<String> AGENT_CORE_COMMANDS = Set.of(
            "export-guidance", "hint", "discover-hint", "doctor", "discover", "confirm", "plan", "validate", "resolve-runvars",
            "workspace-show", "workspace-edit", "workspace-seed",
            "short-log", "note", "inbox", "finish",
            "presence", "post", "history", "gc-runs", "gc-versions", "use-version",
            "inspect-page", "find-element", "query",
            "session-list", "session-info", "session-hold", "session-release",
            "observe", "launch", "windows", "tabs",
            "chat-send", "chat-history", "chat-poll", "chat_wait", "chat-turn", "chat-read",
            "history-summary", "history-query", "entity-lookup", "open-run", "bridge-health", "start",
            "call", "execute-steps",
            "highlight", "unhighlight",
            "overlay", "overlay-poll", "overlay-remove",
            "label", "unlabel",
            "border", "unborder",
            "arrow", "unarrow",
            "step-badge", "unstep-badge",
            "magnifier", "unmagnifier",
            "spotlight", "unspotlight",
            "html-write", "html-replace", "html-insert", "html-remove", "html-cleanup",
            "popup-open", "popup-status", "popup-close",
            "ui-apply", "ui-poll", "ui-catalog", "ui-verify",
            "guide", "guide-next", "guide-back", "guide-done", "ask", "ask-answer",
            "panel-open", "panel-close", "panel-state", "session-mode", "setup", "relaunch-with-debug", "pw", "cdp", "browser-events", "errors", "logpoint", "net", "net-body", "har", "net-route", "net-unroute", "net-block", "net-headers", "net-auth", "ws-route", "net-cache", "security", "csp", "emulate", "clock", "permissions", "context-new", "context-list", "context-close", "tab-new", "tab-activate", "page-history", "print", "storage", "storage-state", "downloads", "dialogs", "drop", "input", "aria-snap", "webauthn", "extension", "webmcp", "perf", "memory", "audits", "sw", "screencast", "share-browser", "optional-install", "optional-uninstall", "optional-list", "audit", "bridge",
            "capture-scenario",
            "capture-steps",
            "record",
            "screenshot",
            "selftest",
            "snap", "find", "act", "form-fill", "wait", "wait-for", "watch", "explain", "capture", "attach", "eval", "frame", "upload", "navigate",
            "ask-and-wait", "answer-wait", "wait-any", "pin", "toast", "checklist", "ui", "inject", "spine",
            "chat", "point", "progress", "lease",
            "ref", "controller-start", "controller-stop", "controller-status", "controller-ping",
            // HCR teardown: help lists live-start and live-stop; parse rewrites them to start and start --stop.
            "live-start", "live-stop",
            "help"
    );
    static final Set<String> SESSION_CLIENT_COMMANDS = Set.of(
            "isolate", "session-start", "execute-step", "status", "events", "stop", "kill",
            "open-scenario", "example", "play", "from-here", "pause",
            "insert-step", "update-step", "diagnostic-run", "save", "refresh",
            "session-sync", "worker-start", "worker-restart", "worker-stop",
            "open-window", "close-window", "show-run"
    );

    /**
     * Flags {@link #parse} recognizes. Coverage walks this list, not a second copy.
     */
    static final List<String> MAJOR_FLAGS = WorkbenchCliFlags.COMMAND_LINE;

    /**
     * Flags whose next token is a value, not a project path. Equals form
     * ({@code --text-file=/abs}) is a flag even when the value contains
     * {@code /} or {@code \}. Space form must consume that value too, or the
     * path becomes the project and session lookup reports {@code never-started}.
     */
    static final Set<String> TRAILING_VALUE_FLAGS = Set.of(
            "--text-file", "--text-b64", "--session-file", "--feature", "--run", "--from-here",
            "--stop-after", "--cursor", "--fields", "--config", "--from-run", "--expect",
            "--category", "--status", "--kind", "--scenario", "--html",
            "--query", "--exposure", "--target", "--pane", "--on-top", "--headless",
            "--mode", "--condition", "--timeout", "--ref", "--value", "--snap", "--within", "--depth",
            "--budget", "--strict", "--rank", "--scroll-search", "--duration", "--expr",
            "--world", "--clip", "--frame", "--kinds", "--fixture", "--enter", "--items",
            "--args-file", "--file", "--url-key", "--size", "--hold", "--pick", "--until",
            "--session", "--mutate", "--name", "--html-file",
            "--text", "--type", "--prompt", "--options", "--pct", "--label", "--action",
            "--x", "--y", "--handle"
    );

    private WorkbenchCommandLine() {
    }

    record Coordination(
            String runId,
            String agentId,
            String group,
            Integer sequence,
            String who,
            String why,
            String learned,
            String text,
            String inboxTo,
            String inboxFrom,
            boolean inboxWrite,
            boolean inboxList,
            boolean inboxTake,
            boolean touch,
            boolean sweep,
            boolean renew,
            boolean append,
            Integer limit,
            String id,
            String ttl
    ) {
        static Coordination empty() {
            return new Coordination(
                    null, null, null, null, null, null, null, null, null, null,
                    false, false, false, false, false, false, false, null, null, null
            );
        }
    }

    record Parsed(
            String command,
            Path project,
            Path outputDirectory,
            String tags,
            String name,
            String example,
            String retention,
            String[] forwarded,
            Coordination coordination,
            String version,
            boolean planOnly,
            boolean refreshIndex,
            boolean fullScan,
            List<String> runVars,
            List<String> selects,
            Long stepTimeoutSeconds,
            Long runTimeoutSeconds,
            boolean quiet,
            Integer maxSteps,
            boolean allSteps,
            boolean noopGlue
    ) {
        public Parsed {
            selects = selects == null ? List.of() : List.copyOf(selects);
            runVars = runVars == null ? List.of() : List.copyOf(runVars);
        }
    }

    static boolean isAgentCoreCommand(String command) {
        return command != null && AGENT_CORE_COMMANDS.contains(command);
    }

    static boolean isForwardedCommand(String command) {
        return command != null && FORWARDED_COMMANDS.contains(command);
    }

    static boolean isSessionClientCommand(String command) {
        return command != null && SESSION_CLIENT_COMMANDS.contains(command);
    }

    static boolean isKnownCommand(String command) {
        return "batch".equals(command) || isAgentCoreCommand(command) || isForwardedCommand(command)
                || isSessionClientCommand(command);
    }

    private static final ThreadLocal<List<String>> ALIAS_NOTICES = ThreadLocal.withInitial(ArrayList::new);

    /** One-line notices from the last {@link #parse} on this thread. Deprecated spellings still work. */
    static List<String> aliasNotices() {
        return List.copyOf(ALIAS_NOTICES.get());
    }

    static Parsed parse(String[] args) {
        if (args != null && args.length > 0 && WorkbenchCliHelp.isHelpToken(args[0])) {
            String[] rewritten = new String[args.length];
            rewritten[0] = "help";
            System.arraycopy(args, 1, rewritten, 1, args.length - 1);
            args = rewritten;
        }
        ALIAS_NOTICES.get().clear();
        args = sessionQueryArgs(normalizeFlags(rewriteLiveStart(args)));
        args = ArgsFiles.expand(args).argv();
        if (args != null && args.length > 0 && ("ask".equals(args[0]) || "ask-and-wait".equals(args[0]))) {
            args = rejoinChoiceFragments(args);
        }
        Path cwd = Path.of("").toAbsolutePath().normalize();
        if (args == null || args.length == 0) {
            return new Parsed("ui", cwd, null, null, null, null, null, new String[]{"ui", cwd.toString()}, Coordination.empty(), null, false, false, false, List.of(), List.of(), null, null, false, null, false, false);
        }
        String command = args[0];
        if ("export-guidance".equals(command) || "help".equals(command)) {
            Path output = "export-guidance".equals(command) && args.length >= 2 && !isFlag(args[1])
                    ? Path.of(args[1])
                    : Path.of(".pickleball");
            return new Parsed(command, cwd, output, null, null, null, null, args.clone(), Coordination.empty(), null, false, false, false, List.of(), List.of(), null, null, false, null, false, false);
        }

        String tags = null;
        String tagsFile = null;
        String name = null;
        String example = null;
        String retention = null;
        String runId = null;
        String agentId = null;
        String group = null;
        Integer sequence = null;
        String who = null;
        String why = null;
        String learned = null;
        String text = null;
        String inboxTo = null;
        String inboxFrom = null;
        boolean inboxWrite = false;
        boolean inboxList = false;
        boolean inboxTake = false;
        boolean touch = false;
        boolean sweep = false;
        boolean renew = false;
        boolean append = false;
        Integer limit = null;
        String id = null;
        String ttl = null;
        String version = null;
        boolean planOnly = false;
        boolean refreshIndex = false;
        boolean fullScan = false;
        List<String> runVars = new ArrayList<>();
        List<String> selects = new ArrayList<>();
        Long stepTimeoutSeconds = null;
        Long runTimeoutSeconds = null;
        boolean quiet = false;
        Integer maxSteps = null;
        boolean allSteps = false;
        boolean noopGlue = false;
        java.util.LinkedHashSet<String> seenFlags = new java.util.LinkedHashSet<>();
        String absorb = null;
        boolean tagsSplitOpen = false;
        List<String> splitTags = new ArrayList<>();
        Path project = null;
        List<String> rest = new ArrayList<>();
        List<String> positionals = new ArrayList<>();
        for (int index = 1; index < args.length; index++) {
            String token = args[index];
            if (token == null) continue;
            noteFlag(seenFlags, token);
            if (token.startsWith("--project=") || "--project".equals(token)) {
                String value = token.startsWith("--project=")
                        ? token.substring("--project=".length())
                        : (index + 1 < args.length ? args[++index] : null);
                if (value != null && !value.isBlank()) {
                    try {
                        project = Path.of(value).toAbsolutePath().normalize();
                    } catch (java.nio.file.InvalidPathException ignored) {
                        // An illegal path does not set the project.
                    }
                }
                seenFlags.remove("--project");
                continue;
            }
            if (tagsSplitOpen && isFlag(token) && !isTagsValueFlag(token)) {
                tagsSplitOpen = false;
                rejectSplitTags(tags, splitTags);
            }
            if (token.startsWith("--tags=")) {
                rejectSplitTags(tags, splitTags);
                tags = token.substring("--tags=".length());
                tagsFile = null;
                absorb = null;
                tagsSplitOpen = true;
                continue;
            }
            if ("--tags".equals(token) && index + 1 < args.length) {
                rejectSplitTags(tags, splitTags);
                tags = args[++index];
                tagsFile = null;
                absorb = null;
                tagsSplitOpen = true;
                continue;
            }
            if (token.startsWith("--tags-file=") || "--tags-file".equals(token)) {
                String value = token.startsWith("--tags-file=")
                        ? token.substring("--tags-file=".length())
                        : (index + 1 < args.length ? args[++index] : null);
                tagsFile = blankToNull(value);
                if (tagsFile == null) {
                    throw cliError("Tag quoting error: --tags-file needs a path.", "Pass --tags-file=<path>. See help --tags.");
                }
                continue;
            }
            if (token.startsWith("--tags-b64=") || "--tags-b64".equals(token)) {
                String value = token.startsWith("--tags-b64=")
                        ? token.substring("--tags-b64=".length())
                        : (index + 1 < args.length ? args[++index] : null);
                tags = decodeTags(value);
                tagsFile = null;
                continue;
            }
            if (token.startsWith("--name=")) {
                name = token.substring("--name=".length());
                absorb = "name";
                continue;
            }
            if ("--name".equals(token) && index + 1 < args.length) {
                name = args[++index];
                absorb = "name";
                continue;
            }
            if (token.startsWith("--example=")) {
                example = blankToNull(token.substring("--example=".length()));
                absorb = example == null ? null : "example";
                continue;
            }
            if ("--example".equals(token) && index + 1 < args.length) {
                example = blankToNull(args[++index]);
                absorb = example == null ? null : "example";
                continue;
            }
            if ("--plan".equals(token)) {
                planOnly = true;
                absorb = null;
                continue;
            }
            if ("--quiet".equals(token)) {
                quiet = true;
                absorb = null;
                continue;
            }
            if ("--all".equals(token)) {
                allSteps = true;
                absorb = null;
                continue;
            }
            if ("--noop".equals(token)) {
                noopGlue = true;
                absorb = null;
                continue;
            }
            if (token.startsWith("--max-steps=") || "--max-steps".equals(token)) {
                String value = token.startsWith("--max-steps=")
                        ? token.substring("--max-steps=".length())
                        : (index + 1 < args.length ? args[++index] : null);
                maxSteps = parseMaxSteps(value);
                absorb = null;
                continue;
            }
            if ("--refresh".equals(token)) {
                refreshIndex = true;
                absorb = null;
                continue;
            }
            if ("--no-narrow".equals(token) || "--full-scan".equals(token)) {
                fullScan = true;
                absorb = null;
                continue;
            }
            if (token.startsWith("--runvar=")) {
                String value = token.substring("--runvar=".length()).trim();
                if (value.isBlank() || !value.contains("=")) {
                    throw usageFailure("--runvar requires key=value", "--runvar");
                }
                runVars.add(value);
                absorb = null;
                tagsSplitOpen = false;
                continue;
            }
            if ("--runvar".equals(token)) {
                String value = index + 1 < args.length ? args[++index] : null;
                if (value == null || value.isBlank() || !value.contains("=")) {
                    throw usageFailure("--runvar requires key=value", "--runvar");
                }
                runVars.add(value.trim());
                absorb = null;
                tagsSplitOpen = false;
                continue;
            }
            if (token.startsWith("--select=")) {
                selects.add(token.substring("--select=".length()));
                absorb = null;
                continue;
            }
            if ("--select".equals(token) && index + 1 < args.length) {
                selects.add(args[++index]);
                absorb = null;
                continue;
            }
            if (isFeatureLineToken(token)) {
                tagsSplitOpen = false;
                selects.add(token);
                absorb = null;
                continue;
            }
            if (token.startsWith("--retention=")) {
                retention = parseRetention(token.substring("--retention=".length()));
                continue;
            }
            if ("--retention".equals(token)) {
                String value = index + 1 < args.length ? args[++index] : null;
                retention = parseRetention(value);
                continue;
            }
            if (token.startsWith("--run-id=")) {
                runId = blankToNull(token.substring("--run-id=".length()));
                absorb = null;
                continue;
            }
            if ("--run-id".equals(token) && index + 1 < args.length) {
                runId = blankToNull(args[++index]);
                absorb = null;
                continue;
            }
            if (token.startsWith("--agent=") || token.startsWith("--agent-id=")) {
                agentId = blankToNull(token.substring(token.indexOf('=') + 1));
                absorb = null;
                continue;
            }
            if (("--agent".equals(token) || "--agent-id".equals(token)) && index + 1 < args.length) {
                agentId = blankToNull(args[++index]);
                absorb = null;
                continue;
            }
            if (token.startsWith("--group=")) {
                group = blankToNull(token.substring("--group=".length()));
                absorb = null;
                continue;
            }
            if ("--group".equals(token) && index + 1 < args.length) {
                group = blankToNull(args[++index]);
                absorb = null;
                continue;
            }
            if (token.startsWith("--sequence=")) {
                sequence = parseWholeNumber(token.substring("--sequence=".length()), "sequence");
                absorb = null;
                continue;
            }
            if ("--sequence".equals(token) && index + 1 < args.length) {
                sequence = parseWholeNumber(args[++index], "sequence");
                absorb = null;
                continue;
            }
            if (token.startsWith("--who=")) {
                who = blankToNull(token.substring("--who=".length()));
                absorb = who == null ? null : "who";
                continue;
            }
            if ("--who".equals(token) && index + 1 < args.length) {
                who = blankToNull(args[++index]);
                absorb = who == null ? null : "who";
                continue;
            }
            if (token.startsWith("--why=")) {
                why = blankToNull(token.substring("--why=".length()));
                absorb = why == null ? null : "why";
                continue;
            }
            if ("--why".equals(token) && index + 1 < args.length) {
                why = blankToNull(args[++index]);
                absorb = why == null ? null : "why";
                continue;
            }
            if (token.startsWith("--learned=")) {
                learned = blankToNull(token.substring("--learned=".length()));
                absorb = learned == null ? null : "learned";
                continue;
            }
            if ("--learned".equals(token) && index + 1 < args.length) {
                learned = blankToNull(args[++index]);
                absorb = learned == null ? null : "learned";
                continue;
            }
            if (token.startsWith("--text=")) {
                text = blankToNull(token.substring("--text=".length()));
                absorb = text == null ? null : "text";
                continue;
            }
            if ("--text".equals(token) && index + 1 < args.length) {
                text = blankToNull(args[++index]);
                absorb = text == null ? null : "text";
                continue;
            }
            if (token.startsWith("--to=")) {
                inboxTo = blankToNull(token.substring("--to=".length()));
                absorb = null;
                continue;
            }
            if ("--to".equals(token) && index + 1 < args.length) {
                inboxTo = blankToNull(args[++index]);
                absorb = null;
                continue;
            }
            if (token.startsWith("--from=")) {
                inboxFrom = blankToNull(token.substring("--from=".length()));
                absorb = null;
                continue;
            }
            if ("--from".equals(token) && index + 1 < args.length) {
                inboxFrom = blankToNull(args[++index]);
                absorb = null;
                continue;
            }
            if (token.startsWith("--limit=")) {
                limit = parseWholeNumber(token.substring("--limit=".length()), "limit");
                absorb = null;
                continue;
            }
            if ("--limit".equals(token) && index + 1 < args.length) {
                limit = parseWholeNumber(args[++index], "limit");
                absorb = null;
                continue;
            }
            if ("--write".equals(token)) {
                inboxWrite = true;
                absorb = null;
                continue;
            }
            if ("--list".equals(token)) {
                inboxList = true;
                absorb = null;
                continue;
            }
            if ("--take".equals(token)) {
                inboxTake = true;
                absorb = null;
                continue;
            }
            if ("--touch".equals(token)) {
                touch = true;
                absorb = null;
                continue;
            }
            if ("--sweep".equals(token)) {
                sweep = true;
                absorb = null;
                continue;
            }
            if ("--renew".equals(token)) {
                renew = true;
                absorb = null;
                continue;
            }
            if ("--append".equals(token)) {
                append = true;
                absorb = null;
                continue;
            }
            if (token.startsWith("--id=")) {
                id = blankToNull(token.substring("--id=".length()));
                absorb = null;
                continue;
            }
            if ("--id".equals(token) && index + 1 < args.length) {
                id = blankToNull(args[++index]);
                absorb = null;
                continue;
            }
            if (token.startsWith("--version=")) {
                version = blankToNull(token.substring("--version=".length()));
                absorb = null;
                continue;
            }
            if ("--version".equals(token) && index + 1 < args.length) {
                version = blankToNull(args[++index]);
                absorb = null;
                continue;
            }
            if (token.startsWith("--ttl=")) {
                ttl = blankToNull(token.substring("--ttl=".length()));
                absorb = null;
                continue;
            }
            if ("--ttl".equals(token) && index + 1 < args.length) {
                ttl = blankToNull(args[++index]);
                absorb = null;
                continue;
            }
            if (token.startsWith("--step-timeout=") || "--step-timeout".equals(token)) {
                String value = token.startsWith("--step-timeout=")
                        ? token.substring("--step-timeout=".length())
                        : (index + 1 < args.length ? args[++index] : null);
                stepTimeoutSeconds = parsePositiveSeconds(value, "--step-timeout");
                absorb = null;
                continue;
            }
            if (token.startsWith("--run-timeout=") || "--run-timeout".equals(token)) {
                String value = token.startsWith("--run-timeout=")
                        ? token.substring("--run-timeout=".length())
                        : (index + 1 < args.length ? args[++index] : null);
                runTimeoutSeconds = parsePositiveSeconds(value, "--run-timeout");
                absorb = null;
                continue;
            }
            if (isFlag(token)) {
                rest.add(token);
                if (takesSeparateValue(token) && index + 1 < args.length && !isFlag(args[index + 1])) {
                    rest.add(args[++index]);
                }
                continue;
            }
            // An unquoted --tags value is split by PowerShell/Maven on spaces.
            // Those leftover words are not a later option and are not a project path.
            if (tagsSplitOpen && !looksLikeProject(token)) {
                splitTags.add(token);
                continue;
            }
            if (tagsSplitOpen) {
                tagsSplitOpen = false;
            }
            // Maven exec splits unquoted free-text flags into extra tokens.
            // The selector set most recently absorbs them.
            if (absorb != null && !looksLikeProject(token)) {
                switch (absorb) {
                    case "example" -> example = example + " " + token;
                    case "name" -> name = name + " " + token;
                    case "who" -> who = who + " " + token;
                    case "why" -> why = why + " " + token;
                    case "learned" -> learned = learned + " " + token;
                    case "text" -> text = text + " " + token;
                    default -> rest.add(token);
                }
                continue;
            }
            if (project == null && acceptsAsProject(command, token)) {
                try {
                    project = Path.of(token).toAbsolutePath().normalize();
                    continue;
                } catch (java.nio.file.InvalidPathException ignored) {
                    // An illegal path is a leftover token, not a project directory.
                }
            }
            rest.add(token);
            positionals.add(token);
        }
        rejectUnknownPositionals(command, positionals);
        rejectSplitTags(tags, splitTags);
        if (project == null) project = cwd;
        if (tagsFile != null) {
            tags = readTagsFile(project, tagsFile);
        }
        validateFilters(tags, name);
        rejectUnusedFlags(command, seenFlags);
        Coordination coordination = new Coordination(
                runId, agentId, group, sequence, who, why, learned, text,
                inboxTo, inboxFrom, inboxWrite, inboxList, inboxTake,
                touch, sweep, renew, append, limit, id, ttl
        );

        if (isForwardedCommand(command)) {
            List<String> forwarded = new ArrayList<>();
            forwarded.add(command);
            forwarded.add(project.toString());
            if (tags != null && !tags.isBlank()) {
                forwarded.add("--tags");
                forwarded.add(tags);
            }
            if (name != null && !name.isBlank()) {
                forwarded.add("--name");
                forwarded.add(name);
            }
            if (example != null && !example.isBlank()) {
                forwarded.add("--example");
                forwarded.add(example);
            }
            for (String runVar : runVars) {
                forwarded.add("--runvar");
                forwarded.add(runVar);
            }
            forwarded.addAll(rest);
            return new Parsed(
                    command, project, null, tags, name, example, retention, forwarded.toArray(String[]::new),
                    coordination, version, planOnly, refreshIndex, fullScan, runVars, selects, stepTimeoutSeconds, runTimeoutSeconds, quiet, maxSteps, allSteps, noopGlue
            );
        }
        return new Parsed(
                command, project, null, tags, name, example, retention, args.clone(),
                coordination, version, planOnly, refreshIndex, fullScan, runVars, selects, stepTimeoutSeconds, runTimeoutSeconds, quiet, maxSteps, allSteps, noopGlue
        );
    }

    private static void noteFlag(java.util.Set<String> seen, String token) {
        if (seen == null || token == null || !token.startsWith("--")) return;
        int equals = token.indexOf('=');
        seen.add(equals < 0 ? token : token.substring(0, equals));
    }

    /**
     * A command listed in {@link WorkbenchCliFlags#USED_BY} rejects every other flag.
     * Discover and confirm are not listed, so {@code --quiet} still applies there.
     */
    private static void rejectUnusedFlags(String command, java.util.Set<String> seen) {
        List<String> allowed = WorkbenchCliFlags.USED_BY.get(command);
        if (allowed == null || seen == null || seen.isEmpty()) return;
        for (String flag : seen) {
            if (!allowed.contains(flag)) {
                throw cliError(
                        command + " does not use " + flag,
                        "Drop " + flag + ". See help " + command + "."
                );
            }
        }
    }

    /**
     * Deprecated spellings of the canonical flags. {@code --runId} is {@code --run-id}.
     * {@code --to=all} is {@code --to=any}. {@code session info --run-id=} is the positional id.
     */
    private static String[] rewriteLiveStart(String[] args) {
        if (args == null || args.length == 0) return args;
        if ("live-start".equals(args[0])) {
            String[] copy = args.clone();
            copy[0] = "start";
            ALIAS_NOTICES.get().add("notice: live-start is start");
            return copy;
        }
        if ("live-stop".equals(args[0])) {
            String[] copy = new String[args.length + 1];
            copy[0] = "start";
            copy[1] = "--stop";
            System.arraycopy(args, 1, copy, 2, args.length - 1);
            return copy;
        }
        return args;
    }

    private static String[] normalizeFlags(String[] args) {
        if (args == null) return null;
        String[] copy = args.clone();
        for (int index = 0; index < copy.length; index++) {
            String token = copy[index];
            if (token == null) continue;
            if (token.startsWith("--runId=")) {
                ALIAS_NOTICES.get().add("notice: --runId is --run-id");
                copy[index] = "--run-id=" + token.substring("--runId=".length());
            } else if ("--runId".equals(token)) {
                ALIAS_NOTICES.get().add("notice: --runId is --run-id");
                copy[index] = "--run-id";
            } else if (token.startsWith("--agentId=")) {
                ALIAS_NOTICES.get().add("notice: --agentId is --agent-id");
                copy[index] = "--agent-id=" + token.substring("--agentId=".length());
            } else if ("--agentId".equals(token)) {
                ALIAS_NOTICES.get().add("notice: --agentId is --agent-id");
                copy[index] = "--agent-id";
            } else if (token.startsWith("--to=") && "all".equalsIgnoreCase(token.substring("--to=".length()))) {
                ALIAS_NOTICES.get().add("notice: --to=all is --to=any");
                copy[index] = "--to=any";
            } else if ("--to".equals(token) && index + 1 < copy.length && "all".equalsIgnoreCase(copy[index + 1])) {
                ALIAS_NOTICES.get().add("notice: --to=all is --to=any");
                copy[index + 1] = "any";
            }
        }
        return copy;
    }

    /**
     * {@code session list}, {@code session info}, {@code session hold}, and
     * {@code session release} read or update the descriptor. A bare
     * {@code session} stays the forwarded controller launch.
     */
    private static String[] sessionQueryArgs(String[] args) {
        if (args == null || args.length < 2 || !"session".equals(args[0])) return args;
        String verb = args[1];
        if (!"list".equals(verb) && !"info".equals(verb) && !"hold".equals(verb) && !"release".equals(verb)) {
            return args;
        }
        List<String> rewritten = new ArrayList<>();
        rewritten.add("session-" + verb);
        int index = 2;
        if (!"list".equals(verb)) {
            if (args.length >= 4 && ("--run-id".equals(args[2]) || "--id".equals(args[2])) && !isFlag(args[3])) {
                if ("--run-id".equals(args[2])) ALIAS_NOTICES.get().add("notice: session " + verb + " --run-id is the session id");
                rewritten.add("--id=" + args[3]);
                index = 4;
            } else if (args.length >= 3 && (args[2].startsWith("--run-id=") || args[2].startsWith("--id="))) {
                if (args[2].startsWith("--run-id=")) ALIAS_NOTICES.get().add("notice: session " + verb + " --run-id is the session id");
                rewritten.add("--id=" + args[2].substring(args[2].indexOf('=') + 1));
                index = 3;
            } else if (args.length < 3 || isFlag(args[2])) {
                String fix = WorkbenchCliHelp.usage("session-" + verb);
                if (fix == null) fix = "Usage: session " + verb + " <sessionId> [--json]";
                throw new IllegalArgumentException(WorkbenchCliHelp.structured("missing sessionId", fix.strip()));
            } else {
                rewritten.add("--id=" + args[2]);
                index = 3;
            }
        }
        for (int i = index; i < args.length; i++) rewritten.add(args[i]);
        return rewritten.toArray(String[]::new);
    }

    private static IllegalArgumentException usageFailure(String error, String key) {
        return new IllegalArgumentException(WorkbenchCliHelp.usageError(error, key));
    }

    private static IllegalArgumentException cliError(String error, String fix) {
        return new IllegalArgumentException(WorkbenchCliHelp.structured(error, fix));
    }

    private static Integer parseMaxSteps(String value) {
        if (value == null || !value.trim().matches("[0-9]+")) {
            throw cliError(
                    "--max-steps needs a positive integer.",
                    "Pass --max-steps=<n> or --all. See help validate."
            );
        }
        int parsed;
        try {
            parsed = Integer.parseInt(value.trim());
        } catch (NumberFormatException failure) {
            throw cliError(
                    "--max-steps needs a positive integer.",
                    "Pass --max-steps=<n> or --all. See help validate."
            );
        }
        if (parsed <= 0) {
            throw cliError(
                    "--max-steps needs a positive integer.",
                    "Pass --max-steps=<n> or --all. See help validate."
            );
        }
        return parsed;
    }

    private static Long parsePositiveSeconds(String value, String label) {
        if (value == null || value.isBlank()) {
            throw usageFailure(label + " requires a positive number of seconds", label);
        }
        try {
            long seconds = Long.parseLong(value.trim());
            if (seconds <= 0) {
                throw usageFailure(label + " requires a positive number of seconds", label);
            }
            return seconds;
        } catch (NumberFormatException failure) {
            throw cliError(label + " must be a whole number of seconds: " + value, "Pass a positive whole number. See help " + label + ".");
        }
    }

    private static Integer parseWholeNumber(String value, String label) {
        if (value == null || value.isBlank()) {
            throw cliError(label + " requires a whole number.", "Pass a whole number. See help " + label + ".");
        }
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException failure) {
            throw cliError(label + " must be a whole number: " + value, "Pass a whole number. See help " + label + ".");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String parseRetention(String value) {
        return ReportRetentionPolicy.parseExact(value).name().toLowerCase(Locale.ROOT);
    }

    static void validateFilters(String tags, String name) {
        String tagError = tagQuotingError(tags);
        if (tagError != null) {
            throw cliError(tagError, "Quote the expression (--tags='...'), or use --tags-file / --tags-b64. See help --tags.");
        }
        if (name == null || name.isBlank()) return;
        try {
            Pattern.compile(name);
        } catch (PatternSyntaxException failure) {
            throw cliError(
                    "Name quoting error: unparseable expression '" + name + "' (" + failure.getDescription() + ")",
                    "Pass a valid Java regular expression as one argument."
            );
        }
    }

    static String tagQuotingError(String tags) {
        if (tags == null || tags.isBlank()) return null;
        boolean inQuote = false;
        int depth = 0;
        for (int index = 0; index < tags.length(); index++) {
            char ch = tags.charAt(index);
            if (ch == '"' && (index == 0 || tags.charAt(index - 1) != '\\')) {
                inQuote = !inQuote;
                continue;
            }
            if (inQuote) continue;
            if (ch == '(') depth++;
            else if (ch == ')') {
                depth--;
                if (depth < 0) {
                    return "Tag quoting error: unmatched parenthesis in " + tags;
                }
            }
        }
        if (inQuote) return "Tag quoting error: unmatched quote in " + tags;
        if (depth != 0) return "Tag quoting error: unmatched parenthesis in " + tags;
        return null;
    }

    private static void rejectSplitTags(String tags, List<String> splitTags) {
        if (splitTags.isEmpty()) return;
        String expression = joinTagExpression(tags, splitTags);
        throw cliError(
                "Tag quoting error: the --tags expression was split by an unquoted space: " + expression,
                "Quote it (--tags='" + expression + "') or use --tags-file / --tags-b64."
        );
    }

    private static String joinTagExpression(String tags, List<String> tail) {
        StringBuilder expression = new StringBuilder();
        if (tags != null && !tags.isBlank()) {
            expression.append(tags.trim());
        }
        for (String part : tail) {
            if (part == null || part.isEmpty()) continue;
            if (!expression.isEmpty()) expression.append(' ');
            expression.append(part);
        }
        return expression.toString();
    }

    private static boolean isTagsValueFlag(String token) {
        return token.startsWith("--tags=") || "--tags".equals(token);
    }

    private static String readTagsFile(Path project, String raw) {
        Path file = Path.of(raw);
        if (!file.isAbsolute()) {
            Path inProject = project.resolve(raw);
            file = Files.isRegularFile(inProject) ? inProject : file.toAbsolutePath().normalize();
        }
        if (!Files.isRegularFile(file)) {
            throw cliError("Tag quoting error: tags file not found: " + raw, "Pass a path that exists, or use --tags / --tags-b64.");
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8).trim();
        } catch (java.io.IOException failure) {
            throw new IllegalArgumentException(
                    WorkbenchCliHelp.structured(
                            "Tag quoting error: could not read tags file " + raw + ": " + failure.getMessage(),
                            "Pass a readable UTF-8 file, or use --tags / --tags-b64."
                    ),
                    failure
            );
        }
    }

    private static String decodeTags(String value) {
        if (value == null || value.isBlank()) {
            throw cliError("Tag quoting error: --tags-b64 needs an encoded expression.", "Pass the base64 of the UTF-8 expression. See help --tags.");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(value.trim());
            return new String(decoded, StandardCharsets.UTF_8).trim();
        } catch (IllegalArgumentException failure) {
            throw cliError("Tag quoting error: --tags-b64 is not valid base64.", "Pass the base64 of the UTF-8 expression. See help --tags.");
        }
    }

    private static boolean isFeatureLineToken(String token) {
        if (token == null) return false;
        String lower = token.toLowerCase(Locale.ROOT).replace('\\', '/');
        int feature = lower.lastIndexOf(".feature:");
        if (feature < 0) return false;
        String rest = lower.substring(feature + ".feature:".length());
        if (rest.isEmpty()) return false;
        for (String part : rest.split(":")) {
            if (part.isEmpty()) return false;
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) return false;
            }
        }
        return true;
    }

    /**
     * PowerShell's comma operator and a whitespace split turn {@code --choices=Alpha,Beta}
     * into {@code --choices=Alpha} plus a bare {@code Beta}. Join those fragments with commas
     * so each name is its own button. A JSON array split on spaces keeps the commas it already has.
     * A single token such as {@code --choices=New York} is not split on the space.
     */
    static String[] rejoinChoiceFragments(String[] args) {
        if (args == null || args.length == 0) return args;
        List<String> out = new ArrayList<>();
        for (int index = 0; index < args.length; index++) {
            String token = args[index];
            if (token == null) continue;
            boolean equalsForm = token.startsWith("--choices=");
            if (!equalsForm && !"--choices".equals(token)) {
                out.add(token);
                continue;
            }
            String value = null;
            if (equalsForm) {
                value = token.substring("--choices=".length());
            } else if (index + 1 < args.length && choiceFragment(args[index + 1])) {
                value = args[++index];
            }
            if (value == null) {
                out.add(token);
                continue;
            }
            StringBuilder joined = new StringBuilder(value);
            while (index + 1 < args.length && choiceFragment(args[index + 1])) {
                appendChoiceFragment(joined, args[++index]);
            }
            out.add("--choices=" + joined);
        }
        return out.toArray(String[]::new);
    }

    private static void appendChoiceFragment(StringBuilder joined, String next) {
        boolean json = joined.length() > 0 && joined.charAt(0) == '[';
        if (!json) {
            if (!joined.isEmpty()) joined.append(',');
            joined.append(next);
            return;
        }
        char last = joined.charAt(joined.length() - 1);
        if (last == ',' || last == '[' || next.startsWith(",") || next.startsWith("]")) joined.append(next);
        else joined.append(',').append(next);
    }

    /** A leftover choice word, not a flag and not a project path. */
    private static boolean choiceFragment(String token) {
        if (token == null || token.isBlank()) return false;
        if (isFlag(token)) return false;
        return !looksLikeProject(token);
    }

    private static boolean isFlag(String token) {
        if (token == null || token.length() < 2 || !token.startsWith("-")) return false;
        return !looksLikePath(flagName(token));
    }

    private static String flagName(String token) {
        int equals = token.indexOf('=');
        return equals > 0 ? token.substring(0, equals) : token;
    }

    /** Space form of a path-or-value flag. Equals form already includes the value. */
    private static boolean takesSeparateValue(String token) {
        return token.indexOf('=') < 0 && TRAILING_VALUE_FLAGS.contains(token);
    }

    private static boolean looksLikePath(String token) {
        String lower = token.toLowerCase(Locale.ROOT);
        return lower.startsWith("-d") || token.contains("/") || token.contains("\\");
    }

    /**
     * An existing directory, or {@code .} / {@code ..}. A slash in the token is not enough:
     * {@code chat-send} used to create {@code Case\ menu} because every slash token was a project.
     */
    private static boolean looksLikeProject(String token) {
        if (token == null || token.isBlank()) return false;
        if (".".equals(token) || "..".equals(token)) return true;
        try {
            return Files.isDirectory(Path.of(token));
        } catch (java.nio.file.InvalidPathException failure) {
            // A quote is a legal file name on some systems and illegal on Windows.
            // An illegal path is not a project directory, so the token stays a choice.
            return false;
        }
    }

    /**
     * Relative scratch paths that may not exist yet. Every verb still accepts an absolute project path
     * that does not exist yet; that rule lives in {@link #acceptsAsProject}.
     */
    private static final Set<String> DIRECTORY_ARGUMENT_VERBS = Set.of("record", "selftest", "pw", "cdp");

    /**
     * Verbs whose leftover words are arguments, not unknown positionals.
     * {@code export-guidance} and {@code help} return before this check.
     */
    private static final Set<String> POSITIONAL_COMMANDS = Set.of(
            "pw", "setup", "optional-install", "optional-uninstall", "call",
            "query", "history-query", "execute-step", "status", "selftest", "record", "bidi",
            "inject", "spine", "chat", "lease", "input"
    );

    /**
     * A positional project path for a workbench verb when {@code --project} is absent.
     * Store, engine, domengine, dashboard, cross, and log keep {@code --project} only.
     */
    static Path positionalProject(String[] argv) {
        if (argv == null || argv.length == 0 || argv[0] == null || argv[0].isBlank()) return null;
        String command = argv[0].trim();
        if (!isKnownCommand(command)) return null;
        for (int index = 1; index < argv.length; index++) {
            String token = argv[index];
            if (token == null || token.isBlank()) continue;
            if (takesSeparateValue(token) && index + 1 < argv.length && !isFlag(argv[index + 1])) {
                index++;
                continue;
            }
            if (isFlag(token)) continue;
            if (!acceptsAsProject(command, token)) continue;
            try {
                return Path.of(token).toAbsolutePath().normalize();
            } catch (java.nio.file.InvalidPathException ignored) {
                return null;
            }
        }
        return null;
    }

    private static boolean acceptsAsProject(String command, String token) {
        if (token == null || token.isBlank()) return false;
        // A bare pw area (page, run, ...) stays a word even when a directory of that name exists.
        if (barePwArea(command, token)) return false;
        if (looksLikeProject(token)) return true;
        if (absoluteProjectPath(token)) return true;
        if (!DIRECTORY_ARGUMENT_VERBS.contains(command)) return false;
        return token.contains("/") || token.contains("\\");
    }

    /** The harness puts the project at index 1 before that directory exists. A relative stray token is not this. */
    private static boolean absoluteProjectPath(String token) {
        try {
            Path path = Path.of(token);
            return path.isAbsolute() && !Files.isRegularFile(path);
        } catch (java.nio.file.InvalidPathException failure) {
            return false;
        }
    }

    private static boolean barePwArea(String command, String token) {
        if (!"pw".equals(command)) return false;
        if (token.indexOf('/') >= 0 || token.indexOf('\\') >= 0) return false;
        return PwCommand.AREAS.contains(token.toLowerCase(Locale.ROOT));
    }

    private static void rejectUnknownPositionals(String command, List<String> positionals) {
        if (positionals == null || positionals.isEmpty()) return;
        if (isForwardedCommand(command) || POSITIONAL_COMMANDS.contains(command)) return;
        String token = positionals.get(0);
        throw cliError(
                "unknown positional \"" + token + "\"",
                "Drop that token. See help " + command + "."
        );
    }
}
