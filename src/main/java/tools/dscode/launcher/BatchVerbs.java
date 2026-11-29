package tools.dscode.launcher;

import java.util.Arrays;
import java.util.Set;

/** Shared rules for batch dispatch, help and inventory. */
final class BatchVerbs {
    private static final Set<String> LOCAL = Set.of("pw", "cdp", "bidi", "audits", "sw",
            "screencast", "share-browser", "optional-install", "optional-uninstall", "optional-list",
            "audit", "bridge");
    private static final Set<String> FOLLOW = Set.of("browser-events", "errors", "observe", "record");
    private static final String STREAM = "streaming output needs a standalone invocation";
    private static final String LIFECYCLE = "controller lifecycle needs a standalone invocation";
    private static final String UI = "only ui --ops is available in batch";

    private BatchVerbs() {
    }

    static boolean local(String verb) {
        return WorkbenchCliHelp.isHelpToken(verb) || LOCAL.contains(verb)
                || (ProtoVerbs.handles(verb) && WorkbenchCommandLine.isAgentCoreCommand(verb)
                    && !AgentHop.routes(verb));
    }

    static String availability(String name) {
        String reason = standaloneReason(name);
        if (reason != null) return "unavailable (" + reason + ")";
        if ("ui".equals(name)) return "available with --ops";
        if ("start".equals(name) || "live-start".equals(name)) {
            return "available except --stop (" + LIFECYCLE + ")";
        }
        if (FOLLOW.contains(name)) return "available except --follow (" + STREAM + ")";
        return "available";
    }

    private static String standaloneReason(String name) {
        return switch (name) {
            case "batch" -> "nested batches need their own input and output";
            case "controller-start", "controller-stop", "live-stop" -> LIFECYCLE;
            case "ui page" -> UI;
            case "bidi script", "bidi intercept", "bidi intercept off", "bidi grid-attach",
                 "lease take", "lease release", "input block", "live-start", "controller-ping",
                 "controller-status" -> null;
            default -> local(name) || AgentHop.routes(name) ? null : "uses a standalone CLI route";
        };
    }

    static String refusal(String[] args) {
        String verb = args[0];
        String reason = standaloneReason(verb);
        if (reason != null) return reason;
        if (WorkbenchCliHelp.isHelpToken(verb)) return null;
        if (hasFlag(args, "--follow")) return STREAM;
        if (("start".equals(verb) || "live-start".equals(verb)) && hasFlag(args, "--stop")) return LIFECYCLE;
        if ("ui".equals(verb) && (!hasFlag(args, "--ops") || "page".equals(args[1]))) return UI;
        if (!local(verb) && !"controller-ping".equals(verb) && !"controller-status".equals(verb)
                && !AgentHop.shouldHop("live-start".equals(verb) ? "start" : verb, args)) {
            return "controller routing is disabled";
        }
        return null;
    }

    private static boolean hasFlag(String[] args, String flag) {
        return Arrays.stream(args, 1, args.length)
                .anyMatch(token -> token.equals(flag) || token.startsWith(flag + "="));
    }
}
