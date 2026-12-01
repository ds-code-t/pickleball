package tools.dscode.playwrighttest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What one Playwright Test run selects and how. Parsed from the text after {@code I run playwright tests}
 * and turned into {@code playwright test} arguments. Pickleball does not reimplement the runner: every
 * option here is a Playwright CLI flag, or a pickleball setting that only decides how results are recorded.
 *
 * <p>Phrase words (any order, after the paths):</p>
 * <ul>
 *   <li>{@code <path>} file, folder, or {@code file:line} filter; several are allowed</li>
 *   <li>{@code at line <n>} adds {@code :<n>} to the last path</li>
 *   <li>{@code tagged @a} or {@code tagged @a,@b} is {@code --grep} for any of those tags</li>
 *   <li>{@code matching "<regex>"} is {@code --grep}; {@code not matching "<regex>"} is {@code --grep-invert}</li>
 *   <li>{@code in project <name>} (repeatable, or {@code a,b}) is {@code --project}</li>
 *   <li>{@code with <n> workers} is {@code --workers}; {@code headed}; {@code shard <i>/<n>}</li>
 *   <li>{@code last failed} is {@code --last-failed}; {@code from list <file>} is {@code --test-list}</li>
 *   <li>{@code with <n> retries}; {@code with timeout <ms>}; {@code with global timeout <ms>};
 *       {@code failing on flaky}; {@code with config <file>}; {@code with trace <mode>}</li>
 *   <li>{@code with var <name>=<value>} (repeatable) or {@code with vars a=1,b=2} go to {@code PKB_VARS}</li>
 *   <li>{@code verbose} records {@code expect} and {@code pw:api} leaves and fixtures</li>
 *   <li>any token that starts with {@code --} is passed to Playwright unchanged</li>
 * </ul>
 */
public final class PwOptions {
    public final List<String> filters = new ArrayList<>();
    public final List<String> grep = new ArrayList<>();
    public String grepInvert;
    public final List<String> projects = new ArrayList<>();
    public Integer workers;
    public boolean headed;
    public String shard;
    public boolean lastFailed;
    public String testList;
    public Integer retries;
    public boolean failOnFlaky;
    public Long timeoutMs;
    public Long globalTimeoutMs;
    public String config;
    public String trace;
    public boolean verbose;
    public boolean passWithNoTests;
    public final List<String> extra = new ArrayList<>();
    public final Map<String, String> vars = new LinkedHashMap<>();

    public static PwOptions parse(String text) {
        PwOptions options = new PwOptions();
        List<String> tokens = tokens(text == null ? "" : text.trim());
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            String lower = token.toLowerCase(Locale.ROOT);
            String next = i + 1 < tokens.size() ? tokens.get(i + 1) : null;
            String nextLower = next == null ? "" : next.toLowerCase(Locale.ROOT);
            if (token.startsWith("--")) {
                options.extra.add(token);
                absorbFlag(options, token);
            } else if (lower.equals("at") && nextLower.equals("line") && i + 2 < tokens.size()) {
                String line = tokens.get(i + 2);
                requireNumber("line", line);
                if (options.filters.isEmpty()) throw new IllegalArgumentException(
                        "error: 'at line " + line + "' needs a file before it\nfix: write I run playwright test <file> at line " + line);
                int last = options.filters.size() - 1;
                options.filters.set(last, options.filters.get(last) + ":" + line);
                i += 2;
            } else if (lower.equals("tagged") && next != null) {
                for (String tag : next.split(",")) {
                    String clean = tag.trim();
                    if (clean.isEmpty()) continue;
                    if (!clean.startsWith("@")) clean = "@" + clean;
                    options.grep.add(clean.replaceAll("[\\\\^$.|?*+()\\[\\]{}]", "\\\\$0"));
                }
                i++;
            } else if (lower.equals("matching") && next != null) {
                options.grep.add(next);
                i++;
            } else if (lower.equals("not") && nextLower.equals("matching") && i + 2 < tokens.size()) {
                options.grepInvert = tokens.get(i + 2);
                i += 2;
            } else if (lower.equals("in") && nextLower.equals("project") && i + 2 < tokens.size()) {
                for (String project : tokens.get(i + 2).split(",")) {
                    if (!project.isBlank()) options.projects.add(project.trim());
                }
                i += 2;
            } else if (lower.equals("with") && next != null) {
                i = with(options, tokens, i);
            } else if (lower.equals("headed")) {
                options.headed = true;
            } else if (lower.equals("verbose")) {
                options.verbose = true;
            } else if (lower.equals("shard") && next != null) {
                options.shard = next;
                i++;
            } else if (lower.equals("last") && nextLower.equals("failed")) {
                options.lastFailed = true;
                i++;
            } else if (lower.equals("from") && nextLower.equals("list") && i + 2 < tokens.size()) {
                options.testList = tokens.get(i + 2);
                i += 2;
            } else if (lower.equals("failing") && nextLower.equals("on") && i + 2 < tokens.size()
                    && tokens.get(i + 2).equalsIgnoreCase("flaky")) {
                options.failOnFlaky = true;
                i += 2;
            } else {
                options.filters.add(token);
            }
        }
        return options;
    }

    private static int with(PwOptions options, List<String> tokens, int i) {
        String a = tokens.get(i + 1);
        String al = a.toLowerCase(Locale.ROOT);
        String b = i + 2 < tokens.size() ? tokens.get(i + 2) : null;
        String bl = b == null ? "" : b.toLowerCase(Locale.ROOT);
        if (b != null && (bl.equals("workers") || bl.equals("worker"))) {
            options.workers = number("workers", a);
            return i + 2;
        }
        if (b != null && (bl.equals("retries") || bl.equals("retry"))) {
            options.retries = number("retries", a);
            return i + 2;
        }
        if ((al.equals("workers") || al.equals("retries")) && b != null) {
            if (al.equals("workers")) options.workers = number("workers", b);
            else options.retries = number("retries", b);
            return i + 2;
        }
        if (al.equals("timeout") && b != null) {
            options.timeoutMs = (long) number("timeout", b);
            return i + 2;
        }
        if (al.equals("global") && bl.equals("timeout") && i + 3 < tokens.size()) {
            options.globalTimeoutMs = (long) number("global timeout", tokens.get(i + 3));
            return i + 3;
        }
        if (al.equals("config") && b != null) {
            options.config = b;
            return i + 2;
        }
        if (al.equals("trace") && b != null) {
            options.trace = b;
            return i + 2;
        }
        if ((al.equals("var") || al.equals("vars")) && b != null) {
            for (String pair : b.split(",")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) throw new IllegalArgumentException("error: '" + pair + "' is not name=value\nfix: write with var name=value");
                options.vars.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
            return i + 2;
        }
        throw new IllegalArgumentException("error: unknown 'with " + a + "' in the playwright step\n"
                + "fix: use with <n> workers, with <n> retries, with timeout <ms>, with global timeout <ms>, with config <file>, "
                + "with trace <mode>, or with var <name>=<value>");
    }

    private static void absorbFlag(PwOptions options, String flag) {
        if (flag.equals("--fail-on-flaky-tests")) options.failOnFlaky = true;
        if (flag.equals("--pass-with-no-tests")) options.passWithNoTests = true;
        if (flag.startsWith("--workers=") || flag.startsWith("-j=")) {
            options.workers = number("workers", flag.substring(flag.indexOf('=') + 1));
            options.extra.remove(flag);
        }
        if (flag.startsWith("--global-timeout=")) {
            options.globalTimeoutMs = (long) number("global timeout", flag.substring(flag.indexOf('=') + 1));
            options.extra.remove(flag);
        }
        if (flag.startsWith("--timeout=")) {
            options.timeoutMs = (long) number("timeout", flag.substring(flag.indexOf('=') + 1));
            options.extra.remove(flag);
        }
        if (flag.startsWith("--retries=")) {
            options.retries = number("retries", flag.substring(flag.indexOf('=') + 1));
            options.extra.remove(flag);
        }
    }

    /** The {@code playwright test} arguments, before pickleball adds its reporter. */
    public List<String> arguments() {
        List<String> args = new ArrayList<>();
        if (config != null) args.add("--config=" + config);
        args.addAll(filters);
        if (!grep.isEmpty()) args.add("--grep=" + (grep.size() == 1 ? grep.get(0) : String.join("|", grep)));
        if (grepInvert != null) args.add("--grep-invert=" + grepInvert);
        for (String project : projects) args.add("--project=" + project);
        if (workers != null) args.add("--workers=" + workers);
        if (headed) args.add("--headed");
        if (shard != null) args.add("--shard=" + shard);
        if (lastFailed) args.add("--last-failed");
        if (testList != null) args.add("--test-list=" + testList);
        if (retries != null) args.add("--retries=" + retries);
        if (failOnFlaky && !extra.contains("--fail-on-flaky-tests")) args.add("--fail-on-flaky-tests");
        if (timeoutMs != null) args.add("--timeout=" + timeoutMs);
        if (globalTimeoutMs != null) args.add("--global-timeout=" + globalTimeoutMs);
        if (trace != null) args.add("--trace=" + trace);
        args.addAll(extra);
        return args;
    }

    static List<String> tokens(String text) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        char quote = 0;
        boolean any = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quote != 0) {
                if (ch == quote) quote = 0;
                else current.append(ch);
                continue;
            }
            if (ch == '"' || ch == '\'' || ch == '`') {
                quote = ch;
                any = true;
                continue;
            }
            if (Character.isWhitespace(ch)) {
                if (any || current.length() > 0) tokens.add(current.toString());
                current.setLength(0);
                any = false;
                continue;
            }
            current.append(ch);
        }
        if (quote != 0) throw new IllegalArgumentException("error: unclosed quote in the playwright step\nfix: close the quote");
        if (any || current.length() > 0) tokens.add(current.toString());
        return tokens;
    }

    private static int number(String what, String text) {
        requireNumber(what, text);
        return Integer.parseInt(text.trim());
    }

    private static void requireNumber(String what, String text) {
        if (text == null || !text.trim().matches("\\d+")) {
            throw new IllegalArgumentException("error: " + what + " '" + text + "' is not a whole number\nfix: write a number such as 1");
        }
    }
}
