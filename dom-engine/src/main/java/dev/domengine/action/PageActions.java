package dev.domengine.action;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.domengine.cdp.CdpConnection;
import dev.domengine.cdp.CdpException;
import dev.domengine.json.Jsons;
import dev.domengine.log.EngineLog;
import dev.domengine.query.Query;
import dev.domengine.session.BrowserSession;
import dev.domengine.tree.DomNode;
import dev.domengine.tree.LiveTree;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Browser actions over CDP. One match is required. */
public final class PageActions {
    public static final List<String> VERBS = List.of(
            "click", "type", "scroll", "submit", "key", "dblclick", "contextclick", "drag", "eval", "hover"
    );

    private static final java.util.concurrent.ConcurrentHashMap<String, Long> FORCED = new java.util.concurrent.ConcurrentHashMap<>();
    private static final ThreadLocal<Boolean> CDP_INPUT = new ThreadLocal<>();

    /** {@code false} skips {@code Input.dispatch*} so the caller can take the next chain step. */
    public static void useCdpInput(boolean enabled) {
        if (enabled) CDP_INPUT.remove();
        else CDP_INPUT.set(Boolean.FALSE);
    }

    private PageActions() {
    }

    public static void releaseHover(BrowserSession session) {
        if (session == null) return;
        Long nodeId = FORCED.remove(session.id);
        if (nodeId == null || session.connection() == null) return;
        clearPseudo(session.connection(), nodeId);
    }

    public static ObjectNode act(BrowserSession session, String verb, Map<String, String> flags) {
        LiveTree tree = session.tree();
        tree.root.linkParents();
        if ("drag".equals(verb)) return drag(session, tree, flags);
        if ("eval".equals(verb) && flags.get("node-ids") != null && !flags.get("node-ids").isBlank()) {
            return evalMany(session, flags);
        }
        DomNode node = one(tree, flags, session.connection());
        if (!node.hasBox) tree.enrich(session.connection(), List.of(node), 0, 0);
        CdpConnection cdp = session.connection();
        boolean optionClick = "click".equals(verb) && "option".equals(node.tag());
        double[] point = optionClick || "scroll".equals(verb) || "key".equals(verb) || "submit".equals(verb) || "eval".equals(verb) || "hover".equals(verb)
                ? boxPoint(node)
                : aim(cdp, tree, node);
        double x = point[0];
        double y = point[1];
        ObjectNode result = switch (verb) {
            case "click" -> optionClick ? selectOption(cdp, node) : mouseClick(cdp, x, y, "left", 1);
            case "dblclick" -> mouseClick(cdp, x, y, "left", 2);
            case "contextclick" -> mouseClick(cdp, x, y, "right", 1);
            case "type" -> type(cdp, node, x, y, flags.getOrDefault("text", ""), "true".equals(flags.get("append")), "true".equals(flags.get("submit")));
            case "scroll" -> scroll(cdp, node, x, y, number(flags.get("dx")), number(flags.get("dy")));
            case "key" -> {
                focus(cdp, node);
                yield key(cdp, flags.get("key"));
            }
            case "submit" -> submit(cdp, node);
            case "eval" -> eval(cdp, node, flags.get("source"));
            case "hover" -> hover(session, tree, node, flags);
            default -> throw new CdpException("invalid action: " + verb);
        };
        result.put("ok", true);
        result.put("session", session.id);
        result.put("node", node.id());
        EngineLog.info("action", verb + " " + node.id());
        return result;
    }

    private static ObjectNode drag(BrowserSession session, LiveTree tree, Map<String, String> flags) {
        CdpConnection cdp = session.connection();
        DomNode source = one(tree, locatorFlags(flags.get("source")), cdp);
        DomNode target = one(tree, locatorFlags(flags.get("target")), cdp);
        double[] from = aim(cdp, tree, source);
        double[] to = aim(cdp, tree, target);
        mouse(cdp, "mousePressed", from[0], from[1], "left", 1);
        mouse(cdp, "mouseMoved", to[0], to[1], "left", 1);
        mouse(cdp, "mouseReleased", to[0], to[1], "left", 1);
        ObjectNode result = Jsons.object();
        result.put("ok", true);
        result.put("session", session.id);
        result.putObject("source").put("id", source.id());
        result.putObject("target").put("id", target.id());
        EngineLog.info("action", "drag " + source.id() + " " + target.id());
        return result;
    }

    /** A drag locator is a CSS string, or a JSON object of css/xpath/pipeline/selector flags. */
    private static Map<String, String> locatorFlags(String raw) {
        if (raw == null || raw.isBlank()) throw new CdpException("invalid drag locator");
        String trimmed = raw.trim();
        if (!trimmed.startsWith("{")) return Map.of("css", trimmed);
        JsonNode node;
        try {
            node = Jsons.MAPPER.readTree(trimmed);
        } catch (Exception failure) {
            throw new CdpException("invalid drag locator");
        }
        if (!node.isObject()) throw new CdpException("invalid drag locator");
        Map<String, String> flags = new java.util.LinkedHashMap<>();
        copyText(node, flags, "css");
        copyText(node, flags, "xpath");
        copyText(node, flags, "pipeline");
        copyText(node, flags, "selector");
        copyText(node, flags, "text");
        copyText(node, flags, "frame");
        copyText(node, flags, "shadow");
        if (flags.isEmpty()) throw new CdpException("invalid drag locator");
        return flags;
    }

    private static void copyText(JsonNode node, Map<String, String> flags, String key) {
        JsonNode value = node.get(key);
        if (value != null && value.isTextual() && !value.asText().isBlank()) flags.put(key, value.asText());
    }

    /** Scroll the node into view, then aim at its viewport center. */
    private static double[] aim(CdpConnection cdp, LiveTree tree, DomNode node) {
        bringIntoView(cdp, node);
        if (node != null) tree.enrich(cdp, List.of(node), 0, 0);
        double[] center = clientCenter(cdp, node);
        if (center != null) return center;
        return boxPoint(node);
    }

    private static double[] boxPoint(DomNode node) {
        double x = node != null && node.hasBox ? node.x + node.width / 2 : 1;
        double y = node != null && node.hasBox ? node.y + node.height / 2 : 1;
        return new double[] {x, y};
    }

    private static void bringIntoView(CdpConnection cdp, DomNode node) {
        if (cdp == null || node == null || node.nodeId <= 0) return;
        ObjectNode into = Jsons.object();
        into.put("nodeId", node.nodeId);
        try {
            cdp.call("DOM.scrollIntoViewIfNeeded", into, java.time.Duration.ofSeconds(5));
        } catch (RuntimeException ignored) {
            // A node with no box still gets the last known point.
        }
    }

    /** Viewport center from {@code getBoundingClientRect}. Null when the call does not return one. */
    private static double[] clientCenter(CdpConnection cdp, DomNode node) {
        if (cdp == null || node == null || node.nodeId <= 0) return null;
        try {
            ObjectNode called = callOn(cdp, node, "function(){ var r=this.getBoundingClientRect(); return {x:r.x+r.width/2, y:r.y+r.height/2, w:r.width, h:r.height}; }");
            JsonNode value = called.path("result").path("value");
            if (!value.has("x") || !value.has("y")) return null;
            if (value.path("w").asDouble(0) <= 0 || value.path("h").asDouble(0) <= 0) return null;
            return new double[] {value.path("x").asDouble(), value.path("y").asDouble()};
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static DomNode one(LiveTree tree, Map<String, String> flags, CdpConnection cdp) {
        DomNode pinned = byIdentity(tree, flags, cdp);
        if (pinned != null) return pinned;
        if ("true".equals(flags.get("refind")) || flags.get("node-id") == null || flags.get("node-id").isBlank()) {
            Map<String, String> lookup = new LinkedHashMap<>();
            if (flags != null) lookup.putAll(flags);
            lookup.put("mask", "off");
            lookup.remove("text");
            lookup.remove("append");
            lookup.remove("value");
            lookup.remove("kind");
            if (Query.pipelineOf(lookup) == null) throw new CdpException("act requires --query or --ref");
            JsonNode found = Query.run(tree.root, lookup);
            JsonNode nodes = found.get("nodes");
            if (nodes == null || nodes.isEmpty()) throw new CdpException("not found");
            if (nodes.size() > 1) throw new CdpException("ambiguous");
            String handle = nodes.get(0).path("handle").asText("");
            DomNode node = find(tree.root, handle);
            if (node == null) throw new CdpException("not found");
            return node;
        }
        throw new CdpException("stale");
    }

    /** {@code --node-id} is a backend node id, or {@code frame:backend}. A miss is {@code stale} unless {@code --refind}. */
    private static DomNode byIdentity(LiveTree tree, Map<String, String> flags, CdpConnection cdp) {
        String raw = flags.get("node-id");
        if (raw == null || raw.isBlank()) return null;
        long backend;
        try {
            backend = backendOf(raw);
        } catch (RuntimeException failure) {
            if ("true".equals(flags.get("refind"))) return null;
            throw new CdpException("stale");
        }
        try {
            ObjectNode params = Jsons.object();
            params.put("backendNodeId", backend);
            JsonNode resolved = cdp.call("DOM.resolveNode", params, java.time.Duration.ofSeconds(5));
            if (resolved.path("object").path("objectId").asText("").isBlank()) {
                if ("true".equals(flags.get("refind"))) return null;
                throw new CdpException("stale");
            }
        } catch (CdpException failure) {
            if ("true".equals(flags.get("refind"))) return null;
            throw new CdpException("stale");
        }
        DomNode node = findBackend(tree.root, backend);
        if (node == null) {
            if ("true".equals(flags.get("refind"))) return null;
            throw new CdpException("stale");
        }
        EngineLog.info("identity", "node " + backend);
        return node;
    }

    private static long backendOf(String raw) {
        String text = raw.trim();
        int colon = text.lastIndexOf(':');
        String number = colon >= 0 ? text.substring(colon + 1) : text;
        return Long.parseLong(number);
    }

    private static DomNode findBackend(DomNode node, long backend) {
        if (node.backendNodeId == backend && node.nodeType == 1) return node;
        for (DomNode child : node.children) {
            DomNode found = findBackend(child, backend);
            if (found != null) return found;
        }
        for (DomNode shadow : node.shadowRoots) {
            DomNode found = findBackend(shadow, backend);
            if (found != null) return found;
        }
        return null;
    }

    private static DomNode find(DomNode node, String handle) {
        if (handle.equals(node.id())) return node;
        for (DomNode child : node.children) {
            DomNode found = find(child, handle);
            if (found != null) return found;
        }
        for (DomNode shadow : node.shadowRoots) {
            DomNode found = find(shadow, handle);
            if (found != null) return found;
        }
        return null;
    }

    /** A native option has no hit target. Selecting it is the click. */
    private static ObjectNode selectOption(CdpConnection cdp, DomNode node) {
        String source = "function(){ if(!this || this.tagName!=='OPTION') return false; this.selected=true; var select=this.closest('select'); if(select){ select.dispatchEvent(new Event('input',{bubbles:true})); select.dispatchEvent(new Event('change',{bubbles:true})); } return true; }";
        callOn(cdp, node, source);
        ObjectNode result = Jsons.object();
        result.put("selected", true);
        return result;
    }

    private static ObjectNode mouseClick(CdpConnection cdp, double x, double y, String button, int count) {
        mouse(cdp, "mousePressed", x, y, button, count);
        mouse(cdp, "mouseReleased", x, y, button, count);
        ObjectNode result = Jsons.object();
        result.put("x", x);
        result.put("y", y);
        result.put("button", button);
        result.put("clickCount", count);
        return result;
    }

    private static void mouse(CdpConnection cdp, String type, double x, double y, String button, int count) {
        if (Boolean.FALSE.equals(CDP_INPUT.get())) throw new CdpException("cdp input disabled");
        ObjectNode params = Jsons.object();
        params.put("type", type);
        params.put("x", x);
        params.put("y", y);
        params.put("button", button);
        params.put("clickCount", count);
        cdp.call("Input.dispatchMouseEvent", params, java.time.Duration.ofSeconds(5));
    }

    private static ObjectNode type(CdpConnection cdp, DomNode node, double x, double y, String text, boolean append, boolean submit) {
        mouseClick(cdp, x, y, "left", 1);
        if (!append && !clearValue(cdp, node)) {
            key(cdp, "CONTROL+A");
            key(cdp, "DELETE");
        }
        ObjectNode insert = Jsons.object();
        insert.put("text", text == null ? "" : text);
        cdp.call("Input.insertText", insert, java.time.Duration.ofSeconds(5));
        if (submit) key(cdp, "ENTER");
        ObjectNode result = Jsons.object();
        result.put("text", text == null ? "" : text);
        result.put("append", append);
        return result;
    }

    /** Empty the control and fire {@code input}. False when the node has no value to clear. */
    private static boolean clearValue(CdpConnection cdp, DomNode node) {
        if (node == null || node.nodeId <= 0) return false;
        String source = "function(){"
                + "var el=this; if(!el) return false;"
                + "var tag=(el.tagName||'').toUpperCase();"
                + "if(tag==='INPUT'||tag==='TEXTAREA'){"
                + " var type=(el.type||'').toLowerCase();"
                + " if(type==='checkbox'||type==='radio'||type==='file'||type==='button'||type==='submit'||type==='reset'||type==='image') return false;"
                + " el.value='';"
                + " el.dispatchEvent(new Event('input',{bubbles:true}));"
                + " return true;"
                + "}"
                + "if(el.isContentEditable){"
                + " el.textContent='';"
                + " el.dispatchEvent(new Event('input',{bubbles:true}));"
                + " return true;"
                + "}"
                + "return false;"
                + "}";
        try {
            JsonNode value = callOn(cdp, node, source).path("result").path("value");
            return value.isBoolean() && value.booleanValue();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static ObjectNode scroll(CdpConnection cdp, DomNode node, double x, double y, double dx, double dy) {
        boolean intoView = false;
        if (node != null && node.nodeId > 0 && dx == 0 && dy == 0) {
            ObjectNode into = Jsons.object();
            into.put("nodeId", node.nodeId);
            try {
                cdp.call("DOM.scrollIntoViewIfNeeded", into, java.time.Duration.ofSeconds(5));
                intoView = true;
            } catch (RuntimeException ignored) {
                // A node with no box still reports the zero wheel below.
            }
        }
        if (!intoView) {
            ObjectNode params = Jsons.object();
            params.put("type", "mouseWheel");
            params.put("x", x);
            params.put("y", y);
            params.put("deltaX", dx);
            params.put("deltaY", dy);
            cdp.call("Input.dispatchMouseEvent", params, java.time.Duration.ofSeconds(5));
        }
        ObjectNode result = Jsons.object();
        result.put("dx", dx);
        result.put("dy", dy);
        result.put("into_view", intoView);
        return result;
    }

    /** The key verb focuses the target. A caller does not have to click first. */
    private static void focus(CdpConnection cdp, DomNode node) {
        try {
            cdp.call("Page.bringToFront", Jsons.object(), java.time.Duration.ofSeconds(5));
        } catch (RuntimeException ignored) {
            // An attached page that is already front still takes DOM.focus.
        }
        if (node == null || node.nodeId <= 0) return;
        ObjectNode params = Jsons.object();
        params.put("nodeId", node.nodeId);
        try {
            cdp.call("DOM.focus", params, java.time.Duration.ofSeconds(5));
        } catch (RuntimeException ignored) {
            // JS focus below still moves document.activeElement.
        }
        try {
            callOn(cdp, node, "function(){ if (typeof this.focus === 'function') this.focus(); }");
        } catch (RuntimeException ignored) {
            // A node that cannot take focus still gets the key at the document.
        }
    }

    private static final int ALT = 1;
    private static final int CONTROL = 2;
    private static final int META = 4;
    private static final int SHIFT = 8;

    /** Sends native Enter to the browser's currently focused control. */
    public static void pressEnter(CdpConnection cdp) {
        key(cdp, "Enter");
    }

    private static ObjectNode key(CdpConnection cdp, String key) {
        if (key == null || key.isBlank()) throw new CdpException("invalid key");
        if (key.contains(" ") && key.contains("+")) throw new CdpException("invalid key");
        String[] parts = key.split("\\+");
        for (String part : parts) {
            if (!KNOWN.contains(part.toUpperCase(Locale.ROOT)) && part.length() != 1) throw new CdpException("invalid key");
        }
        int modifiers = 0;
        for (int i = 0; i < parts.length; i++) {
            int down = modifiers | modifierBit(parts[i]);
            press(cdp, parts[i], "keyDown", down);
            if (i == parts.length - 1) press(cdp, parts[i], "keyUp", down);
            modifiers = down;
        }
        for (int i = parts.length - 2; i >= 0; i--) {
            modifiers &= ~modifierBit(parts[i]);
            press(cdp, parts[i], "keyUp", modifiers);
        }
        ObjectNode result = Jsons.object();
        result.put("key", key);
        return result;
    }

    private static int modifierBit(String token) {
        return switch (token == null ? "" : token.toUpperCase(Locale.ROOT)) {
            case "ALT" -> ALT;
            case "CONTROL" -> CONTROL;
            case "META" -> META;
            case "SHIFT" -> SHIFT;
            default -> 0;
        };
    }

    private static void press(CdpConnection cdp, String key, String type, int modifiers) {
        Stroke stroke = stroke(key);
        ObjectNode params = Jsons.object();
        params.put("type", type);
        params.put("key", stroke.key);
        params.put("code", stroke.code);
        if (stroke.vk != 0) {
            params.put("windowsVirtualKeyCode", stroke.vk);
            params.put("nativeVirtualKeyCode", stroke.vk);
        }
        if (modifiers != 0) params.put("modifiers", modifiers);
        boolean shortcut = (modifiers & (ALT | CONTROL | META)) != 0;
        if ("keyDown".equals(type) && stroke.text != null && !shortcut) params.put("text", stroke.text);
        cdp.call("Input.dispatchKeyEvent", params, java.time.Duration.ofSeconds(5));
    }

    /** DOM {@code event.key} / {@code event.code}. A single letter stays the token the caller sent. */
    private static Stroke stroke(String token) {
        String raw = token == null ? "" : token;
        String name = raw.toUpperCase(Locale.ROOT);
        return switch (name) {
            case "ENTER" -> new Stroke("Enter", "Enter", 13, "\r");
            case "TAB" -> new Stroke("Tab", "Tab", 9, null);
            case "ESCAPE" -> new Stroke("Escape", "Escape", 27, null);
            case "ARROWUP" -> new Stroke("ArrowUp", "ArrowUp", 38, null);
            case "ARROWDOWN" -> new Stroke("ArrowDown", "ArrowDown", 40, null);
            case "ARROWLEFT" -> new Stroke("ArrowLeft", "ArrowLeft", 37, null);
            case "ARROWRIGHT" -> new Stroke("ArrowRight", "ArrowRight", 39, null);
            case "BACKSPACE" -> new Stroke("Backspace", "Backspace", 8, null);
            case "DELETE" -> new Stroke("Delete", "Delete", 46, null);
            case "HOME" -> new Stroke("Home", "Home", 36, null);
            case "END" -> new Stroke("End", "End", 35, null);
            case "PAGEUP" -> new Stroke("PageUp", "PageUp", 33, null);
            case "PAGEDOWN" -> new Stroke("PageDown", "PageDown", 34, null);
            case "SPACE" -> new Stroke(" ", "Space", 32, " ");
            case "CONTROL" -> new Stroke("Control", "ControlLeft", 17, null);
            case "SHIFT" -> new Stroke("Shift", "ShiftLeft", 16, null);
            case "ALT" -> new Stroke("Alt", "AltLeft", 18, null);
            case "META" -> new Stroke("Meta", "MetaLeft", 91, null);
            default -> printable(raw, name);
        };
    }

    private static Stroke printable(String raw, String name) {
        if (raw.length() == 1 && !Character.isISOControl(raw.charAt(0))) {
            char upper = Character.toUpperCase(raw.charAt(0));
            if (upper >= 'A' && upper <= 'Z') return new Stroke(raw, "Key" + upper, upper, raw);
            if (raw.charAt(0) >= '0' && raw.charAt(0) <= '9') return new Stroke(raw, "Digit" + raw, raw.charAt(0), raw);
            return new Stroke(raw, raw, 0, raw);
        }
        return new Stroke(raw, name, 0, null);
    }

    private record Stroke(String key, String code, int vk, String text) {
    }

    private static ObjectNode submit(CdpConnection cdp, DomNode node) {
        String source = "function(){ var el=this; var form=el.tagName==='FORM'?el:(el.form||null); if(!form) return {submitted:false,reason:'no-form'}; var button=(el.tagName==='BUTTON'||el.type==='submit')?el:null; if(button) form.requestSubmit(button); else form.requestSubmit(); return {submitted:true}; }";
        ObjectNode value = callOn(cdp, node, source);
        ObjectNode result = Jsons.object();
        result.put("submitted", !value.toString().contains("no-form"));
        result.put("value", value.path("result").path("value").asText(""));
        return result;
    }

    private static ObjectNode eval(CdpConnection cdp, DomNode node, String source) {
        if (source == null || source.isBlank()) throw new CdpException("eval source is empty");
        ObjectNode called = callOn(cdp, node, source);
        ObjectNode result = Jsons.object();
        result.put("kind", "eval");
        result.put("backend_node_id", node.backendNodeId);
        result.set("value", called.path("result").path("value").isMissingNode() ? Jsons.object().put("value", "") : called.path("result").get("value"));
        return result;
    }

    private static ObjectNode hover(BrowserSession session, LiveTree tree, DomNode node, Map<String, String> flags) {
        CdpConnection cdp = session.connection();
        if (node.nodeId > 0) {
            ObjectNode into = Jsons.object();
            into.put("nodeId", node.nodeId);
            try {
                cdp.call("DOM.scrollIntoViewIfNeeded", into, java.time.Duration.ofSeconds(5));
            } catch (RuntimeException ignored) {
                // A node with no box still gets the move at its last point.
            }
            tree.enrich(cdp, List.of(node), 0, 0);
        }
        double x = node.hasBox ? node.x + node.width / 2 : 1;
        double y = node.hasBox ? node.y + node.height / 2 : 1;
        mouse(cdp, "mouseMoved", x, y, "none", 0);
        if ("true".equals(flags.get("force-hover")) && node.nodeId > 0) {
            Long previous = FORCED.put(session.id, node.nodeId);
            if (previous != null && previous != node.nodeId) clearPseudo(cdp, previous);
            try {
                cdp.call("CSS.enable", Jsons.object(), java.time.Duration.ofSeconds(5));
            } catch (RuntimeException ignored) {
                // forcePseudoState enables the domain itself on current Chrome.
            }
            ObjectNode pseudo = Jsons.object();
            pseudo.put("nodeId", node.nodeId);
            pseudo.putArray("forcedPseudoClasses").add("hover");
            cdp.call("CSS.forcePseudoState", pseudo, java.time.Duration.ofSeconds(5));
        }
        EngineLog.info("hover", node.id());
        ObjectNode result = Jsons.object();
        result.put("x", x);
        result.put("y", y);
        return result;
    }

    private static void clearPseudo(CdpConnection cdp, long nodeId) {
        try {
            ObjectNode pseudo = Jsons.object();
            pseudo.put("nodeId", nodeId);
            pseudo.putArray("forcedPseudoClasses");
            cdp.call("CSS.forcePseudoState", pseudo, java.time.Duration.ofSeconds(5));
        } catch (RuntimeException ignored) {
            // The previous node may already be gone.
        }
    }

    /** One {@code Runtime.callFunctionOn} for every id. A missing id is {@code {"stale":true}} in its slot. */
    private static ObjectNode evalMany(BrowserSession session, Map<String, String> flags) {
        String source = flags.get("source");
        if (source == null || source.isBlank()) throw new CdpException("eval source is empty");
        String[] parts = flags.get("node-ids").split(",");
        CdpConnection cdp = session.connection();
        List<String> objectIds = new ArrayList<>();
        List<Integer> slots = new ArrayList<>();
        boolean[] stale = new boolean[parts.length];
        String[] ids = new String[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String raw = parts[i].trim();
            ids[i] = raw;
            if (raw.isEmpty()) {
                stale[i] = true;
                continue;
            }
            try {
                ObjectNode resolve = Jsons.object();
                resolve.put("backendNodeId", backendOf(raw));
                JsonNode resolved = cdp.call("DOM.resolveNode", resolve, java.time.Duration.ofSeconds(5));
                String objectId = resolved.path("object").path("objectId").asText("");
                if (objectId.isBlank()) {
                    stale[i] = true;
                    continue;
                }
                slots.add(i);
                objectIds.add(objectId);
            } catch (RuntimeException failure) {
                stale[i] = true;
            }
        }
        JsonNode values = Jsons.object().putArray("value");
        if (!objectIds.isEmpty()) {
            String wrapped = "function(){ const fn = " + source + "; const out = [];"
                    + " for (let i = 0; i < arguments.length; i++) {"
                    + " const el = arguments[i];"
                    + " if (!el) { out.push({stale:true}); continue; }"
                    + " try { out.push(fn.call(el)); } catch (e) { out.push({error:String(e)}); }"
                    + " } return out; }";
            ObjectNode call = Jsons.object();
            call.put("functionDeclaration", wrapped);
            call.put("objectId", objectIds.get(0));
            call.put("returnByValue", true);
            com.fasterxml.jackson.databind.node.ArrayNode args = call.putArray("arguments");
            for (String objectId : objectIds) args.addObject().put("objectId", objectId);
            JsonNode called = cdp.call("Runtime.callFunctionOn", call, java.time.Duration.ofSeconds(5));
            values = called.path("result").path("value");
            EngineLog.info("batch", "callFunctionOn=1 nodes=" + objectIds.size());
        }
        ObjectNode result = Jsons.object();
        result.put("kind", "eval");
        com.fasterxml.jackson.databind.node.ArrayNode rows = result.putArray("values");
        int cursor = 0;
        for (int i = 0; i < parts.length; i++) {
            ObjectNode row = rows.addObject();
            row.put("node_id", ids[i]);
            if (stale[i]) {
                row.put("stale", true);
                continue;
            }
            JsonNode value = values.isArray() && cursor < values.size() ? values.get(cursor) : Jsons.object();
            cursor++;
            if (value.isObject() && value.path("stale").asBoolean(false)) row.put("stale", true);
            else row.set("value", value);
        }
        result.put("ok", true);
        result.put("session", session.id);
        return result;
    }

    private static ObjectNode callOn(CdpConnection cdp, DomNode node, String source) {
        ObjectNode resolve = Jsons.object();
        resolve.put("nodeId", node.nodeId);
        JsonNode resolved = cdp.call("DOM.resolveNode", resolve, java.time.Duration.ofSeconds(5));
        String objectId = resolved.path("object").path("objectId").asText("");
        ObjectNode call = Jsons.object();
        call.put("functionDeclaration", source);
        call.put("objectId", objectId);
        call.put("returnByValue", true);
        return (ObjectNode) cdp.call("Runtime.callFunctionOn", call, java.time.Duration.ofSeconds(5));
    }

    private static double number(String raw) {
        if (raw == null || raw.isBlank()) return 0;
        return Double.parseDouble(raw.trim());
    }

    private static final java.util.Set<String> KNOWN = java.util.Set.of(
            "ENTER", "TAB", "ESCAPE", "ARROWUP", "ARROWDOWN", "ARROWLEFT", "ARROWRIGHT",
            "BACKSPACE", "DELETE", "HOME", "END", "PAGEUP", "PAGEDOWN", "SPACE",
            "CONTROL", "SHIFT", "ALT", "META",
            "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12"
    );
}
