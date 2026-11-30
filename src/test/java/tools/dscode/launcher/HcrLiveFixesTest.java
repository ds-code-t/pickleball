package tools.dscode.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.domengine.session.BrowserSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.browser.proto.ProtoClient;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * PKB-HCR 2026-11-28 live-repro items fixed from code reading: 10 (block overlay and typing), 16 (frame with no
 * --target), 20 (Enter in the panel reported not applied), 23 (panel-open tab name and minimized state, panel and
 * dock place across navigate).
 */
class HcrLiveFixesTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PAGE = "<!DOCTYPE html><html><head><title>HCR</title></head><body>"
            + "<button id=\"go\">Go</button><input id=\"note\" aria-label=\"Note\">"
            + "<input type=\"file\" id=\"files\" aria-label=\"Files\">"
            + "<iframe id=\"inner\" name=\"inner\" srcdoc=\"<button>Inner</button>\"></iframe></body></html>";

    @TempDir
    Path temp;

    @AfterEach
    void stop() {
        try {
            ProtoClient.stop(temp);
        } finally {
            ConsumerReadyCommands.stopQuiet(temp);
        }
    }

    /** HCR-10: a --block=true overlay refused clicks but a typed act went through with applied=true. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void blockOverlayRefusesTypingIntoTheBlockedField() throws Exception {
        start();
        JsonNode found = JSON.readTree(jsonLine(agent("find", "--target=browser:auto", "--query=Note").out));
        String id = found.path("items").path(0).path("handle").asText("");
        assertFalse(id.isBlank(), found.toString());
        Capture overlay = agent("overlay", "--handle=" + id, "--text=Blocked", "--block=true");
        assertEquals(0, overlay.code, overlay.err + overlay.out);

        Capture typed = helper("act", "--target=browser:auto", "--kind=type", "--query=Note", "--value=typed-through");
        assertTrue(typed.code != 0, "typing went through a block overlay: " + typed.out);
        assertTrue((typed.out + typed.err).contains("covered"), typed.out + typed.err);
        Capture value = agent("eval", "--target=browser:auto", "--expr=document.getElementById('note').value", "--world=main");
        assertFalse(value.out.contains("typed-through"), value.out);
    }

    /** HCR-16: frame --list/--enter/--reset failed "no live browser" while a live start was up. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void frameVerbsUseTheLiveBrowserWithoutTarget() throws Exception {
        start();
        Capture listed = agent("frame", "--list");
        assertEquals(0, listed.code, listed.err + listed.out);
        assertFalse(listed.out.contains("no live browser"), listed.out);
        assertTrue(listed.out.contains("inner"), listed.out);
        Capture entered = agent("frame", "--enter=inner");
        assertEquals(0, entered.code, entered.err + entered.out);
        Capture reset = agent("frame", "--reset");
        assertEquals(0, reset.code, reset.err + reset.out);
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void listedFrameIdWorksForEntryEvalAndHumanSnap() throws Exception {
        start();
        JsonNode frames = reply(agent("frame", "--list")).path("frames");
        String id = "";
        for (JsonNode row : frames) {
            if ("inner".equals(row.path("name").asText())) id = row.path("id").asText();
        }
        assertFalse(id.isBlank(), frames.toString());
        String frameId = id;
        assertAll(
                () -> assertEquals(frameId, reply(agent("frame", "--enter=" + frameId)).path("frame").asText()),
                () -> {
                    JsonNode evaluated = reply(agent("eval", "--frame=" + frameId, "--expr=document.body.innerText"));
                    assertEquals("Inner", evaluated.path("value").asText(), evaluated.toString());
                });
        JsonNode snap = reply(helper("snap", "--frame=" + id));
        assertTrue(snap.path("items").toString().contains("Inner"), snap.toString());
        assertTrue(snap.path("items").toString().contains("frame=" + id), snap.toString());
        assertFalse(snap.path("items").toString().contains("Go"), snap.toString());
        JsonNode enteredSnap = reply(agent("snap"));
        assertTrue(enteredSnap.path("items").toString().contains("Inner"), enteredSnap.toString());
        assertFalse(enteredSnap.path("items").toString().contains("Go"), enteredSnap.toString());
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void humanSnapShowsPanelTabSelection() throws Exception {
        start();
        reply(agent("panel-open", "--tab=guide"));
        JsonNode before = reply(helper("snap")).path("items");
        reply(helper("act", "--kind=click", "--query=Chat", "--purpose=chat-tab"));
        JsonNode after = reply(helper("snap")).path("items");
        JsonNode json = reply(helper("snap", "--format=json")).path("items");
        JsonNode chat = java.util.stream.StreamSupport.stream(json.spliterator(), false)
                .filter(row -> "Chat".equals(row.path("name").asText())).findFirst().orElseThrow();
        assertEquals(com.fasterxml.jackson.databind.node.BooleanNode.TRUE, chat.path("selected"), chat.toString());
        assertAll(
                () -> assertTabSelection(before, "Guide", true),
                () -> assertTabSelection(after, "Chat", true),
                () -> assertTabSelection(after, "Guide", false));
    }

    private static void assertTabSelection(JsonNode rows, String name, boolean selected) {
        for (JsonNode row : rows) {
            String line = row.asText();
            if (line.startsWith("- tab \"" + name + "\"") && line.contains("selected=" + selected)) return;
        }
        throw new AssertionError("Missing selection for " + name + " in " + rows);
    }

    /** HCR-20: Enter in the panel composer sent the message but act replied "not applied". */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void enterInThePanelComposerIsApplied() throws Exception {
        start();
        assertEquals(0, agent("panel-open", "--tab=chat").code);
        assertEquals(0, helper("act", "--target=browser:auto", "--kind=type", "--purpose=message", "--query=Message",
                "--value=sent-with-enter").code);
        Capture pressed = helper("act", "--target=browser:auto", "--kind=press", "--purpose=message", "--query=Message",
                "--value=Enter");
        assertEquals(0, pressed.code, "Enter sent the chat line but act said: " + pressed.out + pressed.err);
        assertFalse(pressed.out.contains("not applied"), pressed.out);
        JsonNode history = JSON.readTree(agent("chat-history", "--after=0").out);
        assertTrue(history.toString().contains("sent-with-enter"), history.toString());
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void textQuestionFieldHasAStableQuery() throws Exception {
        openTextQuestion();
        reply(helper("act", "--kind=type", "--query=pkb-answer", "--value=sample"));
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void textQuestionSendIsDistinctFromPanelSend() throws Exception {
        openTextQuestion();
        reply(helper("act", "--kind=type", "--purpose=message", "--query=Message", "--value=unsent-draft"));
        reply(helper("act", "--kind=type", "--purpose=card-input", "--value=sample"));
        reply(helper("act", "--kind=click", "--query=Send", "--purpose=card-send"));
        assertTextQuestionAnswered();
        assertFalse(reply(agent("chat-history", "--after=0")).toString().contains("unsent-draft"));
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void enterInTextQuestionSubmitsTheAnswer() throws Exception {
        openTextQuestion();
        reply(helper("act", "--kind=type", "--purpose=card-input", "--value=sample"));
        JsonNode pressed = reply(helper("act", "--kind=press", "--purpose=card-input", "--value=Enter"));
        assertTrue(pressed.path("applied").asBoolean(), pressed.toString());
        assertTextQuestionAnswered();
    }

    /** HCR-16 r2: an answered card still matched pkb-answer while it showed Answer sent, so the next field was ambiguous. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void answeredCardLeavesTheNextPkbAnswerUnambiguous() throws Exception {
        start();
        reply(agent("panel-open", "--tab=chat", "--minimized=false"));
        JsonNode first = reply(agent("ask", "--type=text", "--prompt=First-code", "--id=q-one"));
        assertTrue(first.path("shown").asBoolean(), first.toString());
        reply(helper("act", "--kind=type", "--query=pkb-answer", "--value=one"));
        reply(helper("act", "--kind=press", "--query=pkb-answer", "--value=Enter"));
        assertTrue(mainValue("(() => { const card = document.querySelector('pkb-layer')?.shadowRoot"
                + "?.querySelector('[data-pkb-card-id=\"ask-q-one\"]');"
                + " return !!card && card.getAttribute('data-pkb-card-state') === 'answered'"
                + " && card.textContent.includes('Answer sent'); })()"),
                "the answered card must still be showing its result");
        JsonNode second = reply(agent("ask", "--type=text", "--prompt=Second-code", "--id=q-two"));
        assertTrue(second.path("shown").asBoolean(), second.toString());
        JsonNode send = reply(helper("find", "--query=Send", "--purpose=card-send"));
        assertEquals(1, send.path("items").size(), send.toString());
        JsonNode typed = reply(helper("act", "--kind=type", "--query=pkb-answer", "--value=two"));
        assertFalse(typed.toString().contains("ambiguous"), typed.toString());
        reply(helper("act", "--kind=press", "--query=pkb-answer", "--value=Enter"));
        JsonNode polled = reply(agent("ui-poll", "--id=q-two", "--after=0", "--wait=3"));
        assertEquals("two", polled.path("value").asText(), polled.toString());
        JsonNode firstPoll = reply(agent("ui-poll", "--id=q-one", "--after=0", "--wait=3"));
        assertEquals("one", firstPoll.path("value").asText(), firstPoll.toString());
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void enterInPageFieldRunsKeydownAndSubmitsWithoutVisibleChange() throws Exception {
        start("""
                <form onsubmit="event.preventDefault(); window.submissions++">
                    <input id="note" aria-label="Note" onkeydown="if (event.key === 'Enter' && event.isTrusted) window.enters++">
                </form>
                <script>window.enters = 0; window.submissions = 0;</script>
                """);
        reply(helper("act", "--kind=type", "--query=Note", "--value=sample"));
        Capture pressed = helper("act", "--kind=press", "--query=Note", "--value=Enter");
        assertTrue(mainValue("window.enters === 1"), pressed.out + pressed.err);
        assertTrue(reply(pressed).path("applied").asBoolean(), pressed.out);
        assertTrue(mainValue("window.submissions === 1"));

        reply(helper("input", "--via=cdp", "--actions=[{\"type\":\"key\",\"id\":\"k\",\"actions\":["
                + "{\"type\":\"keyDown\",\"value\":\"\\uE007\"},{\"type\":\"keyUp\",\"value\":\"\\uE007\"}]}]"));
        assertTrue(mainValue("window.enters === 2 && window.submissions === 2"));
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void endInPageFieldIsAppliedWithoutVisibleChange() throws Exception {
        // r2 bug 16 (HCR-03): End in a text field moved nothing visible and replied "not applied".
        start("""
                <input id="note" aria-label="Note" onkeydown="if (event.key === 'End' && event.isTrusted) window.ends++">
                <script>window.ends = 0;</script>
                """);
        reply(helper("act", "--kind=type", "--query=Note", "--value=sample"));
        Capture pressed = helper("act", "--kind=press", "--query=Note", "--value=End");
        assertTrue(mainValue("window.ends === 1"), pressed.out + pressed.err);
        assertTrue(reply(pressed).path("applied").asBoolean(), pressed.out);
    }

    @Test
    void cardPollExcludesAnUnrelatedGoClick() throws Exception {
        start();
        Path events = temp.resolve(".pickleball/runs/agent/agent/overlay-events.jsonl");
        Files.createDirectories(events.getParent());
        Files.writeString(events, "{\"type\":\"click\",\"id\":\"go\",\"name\":\"Go\"}\n");
        reply(agent("ask", "--type=choice", "--prompt=Choose", "--options=One,Two", "--id=q-aa"));
        reply(agent("ask-answer", "--id=q-aa", "--value=Two"));
        JsonNode all = reply(agent("ui-poll", "--after=0"));
        assertTrue(all.path("items").toString().contains("\"name\":\"Go\""), all.toString());
        JsonNode card = reply(agent("ui-poll", "--after=0", "--id=q-aa"));
        assertEquals("Two", card.path("value").asText(), card.toString());
        assertEquals("q-aa", card.path("items").path(0).path("id").asText(), card.toString());
        assertEquals(1, card.path("items").size(), card.toString());
    }

    @Test
    void forwardedOwnerOverrideWritesOneAuditLine() throws Exception {
        start();
        reply(helper("highlight", "--query=Go", "--preset=yellow", "--human-override=demo"));
        Path log = tools.dscode.common.agentcontrol.HumanLock.eventLog(temp, "helper");
        var lines = Files.readAllLines(log);
        assertEquals(1, lines.size(), lines.toString());
        JsonNode row = JSON.readTree(lines.getFirst());
        assertEquals("human-lock-override", row.path("type").asText());
        assertEquals("highlight", row.path("verb").asText());
        assertEquals("demo", row.path("reason").asText());
    }

    private void openTextQuestion() throws Exception {
        start();
        reply(agent("panel-open", "--tab=chat", "--minimized=false"));
        JsonNode asked = reply(agent("ask", "--type=text", "--prompt=Your-code", "--id=q-text"));
        assertTrue(asked.path("shown").asBoolean(), asked.toString());
    }

    private void assertTextQuestionAnswered() throws Exception {
        JsonNode polled = reply(agent("ui-poll", "--id=q-text", "--after=0", "--wait=3"));
        assertEquals("q-text", polled.path("id").asText(), polled.toString());
        assertEquals("sample", polled.path("value").asText(), polled.toString());
    }

    /** HCR-23: --tab=guide answered steps, --tab=chat left the panel minimized, navigate moved panel and dock. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void panelOpenTabNamesUnminimizeAndNavigateKeepsPanelAndDock() throws Exception {
        Path page = start();
        JsonNode guide = JSON.readTree(jsonLine(agent("panel-open", "--tab=guide").out));
        assertEquals("guide", guide.path("tab").asText(), guide.toString());

        assertEquals(0, agent("panel-open", "--minimized=true").code);
        JsonNode chat = JSON.readTree(jsonLine(agent("panel-open", "--tab=chat").out));
        assertEquals("chat", chat.path("tab").asText(), chat.toString());
        assertFalse(chat.path("panel").path("min").asBoolean(true), "--tab=chat left the panel minimized: " + chat);

        assertEquals(0, agent("panel-open", "--x=300", "--y=180", "--collapsed=toolbar").code);
        Capture moved = agent("navigate", "--url=" + page.toUri());
        assertEquals(0, moved.code, moved.err + moved.out);
        JsonNode state = null;
        for (int attempt = 0; attempt < 20; attempt++) {
            state = JSON.readTree(jsonLine(agent("panel-state").out));
            if (state.toString().contains("\"x\":300")) break;
            Thread.sleep(250);
        }
        assertTrue(state.toString().contains("\"x\":300"), "panel moved by navigate: " + state);
        assertTrue(state.toString().contains("\"collapsed\":true"), "dock reset by navigate: " + state);
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void waitForPageTextIgnoresTheOpenComposer() throws Exception {
        start();
        reply(agent("panel-open", "--tab=chat", "--minimized=false"));
        assertTrue(mainValue("!!document.querySelector('pkb-layer')?.shadowRoot"
                        + ".querySelector('textarea[placeholder*=\"Shift+Enter for a new line\"]')"),
                "the Chat composer must be present");

        Capture early = helper("wait-for", "--condition=New", "--timeout=300");
        assertEquals(1, early.code, early.out + early.err);
        assertTrue((early.out + early.err).contains("timeout"), early.out + early.err);

        assertTrue(mainValue("(() => {setTimeout(() => document.querySelector('#go').textContent = 'New row', 750);"
                + "return true;})()"));
        reply(helper("wait-for", "--condition=New", "--timeout=5000"));
        assertTrue(mainValue("document.querySelector('#go').textContent === 'New row'"));
    }

    /** HCR-46 r2 bug 13: title, script, style, and untagged pkb-* elements are not page text. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void waitForPageTextIgnoresTitleScriptStyleAndPkbElements() throws Exception {
        start("<!DOCTYPE html><html><head><title>What is new</title><style>/* new look */</style></head><body>"
                + "<button id=\"go\">Go</button>"
                + "<script>window.started = new Date().getTime(); // new page</script>"
                + "<noscript>new browser needed</noscript>"
                + "<template><p>New template row</p></template>"
                + "<pkb-note><span>New hint</span></pkb-note></body></html>");
        Capture early = helper("wait-for", "--condition=New", "--timeout=400");
        assertEquals(1, early.code, early.out + early.err);
        assertTrue((early.out + early.err).contains("timeout"), early.out + early.err);

        assertTrue(mainValue("(() => {setTimeout(() => document.querySelector('#go').textContent = 'New row', 500);"
                + "return true;})()"));
        JsonNode met = reply(helper("wait-for", "--condition=New", "--timeout=5000"));
        JsonNode matched = met.path("items").isArray() && met.path("items").size() > 0
                ? met.path("items").get(0).path("matched") : met.path("matched");
        if (matched.isMissingNode()) matched = met.findPath("matched");
        assertEquals("button", matched.path("tag").asText(), met.toString());
        // The wait matches on the accessible name or the text. The name can update before the cached text node.
        assertTrue(matched.path("name").asText().contains("New row") || matched.path("text").asText().contains("New row"),
                met.toString());
        assertFalse(matched.path("own").asBoolean(true), met.toString());
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void exactPageTextWaitIgnoresTaggedLightDom() throws Exception {
        start(PAGE.replace("</body>", "<aside data-pkb-meta=\"true\"><span>Ready to review</span></aside></body>"));
        Capture early = helper("wait-for", "--condition=text=Ready to review", "--timeout=300");
        assertEquals(1, early.code, early.out + early.err);
        assertTrue((early.out + early.err).contains("timeout"), early.out + early.err);

        assertTrue(mainValue("(document.querySelector('#go').textContent = 'Ready to review') === 'Ready to review'"));
        reply(helper("wait-for", "--condition=text=Ready to review", "--timeout=5000"));
    }

    /** HCR-43: explicit navigation keeps a label and a pin across same-origin documents. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void navigateKeepsLabelsPinsAndCollaborationUi() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/", exchange -> {
                byte[] html = PAGE.replace("<title>HCR</title>", "<title>" + exchange.getRequestURI().getPath() + "</title>")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                exchange.sendResponseHeaders(200, html.length);
                try (var body = exchange.getResponseBody()) {
                    body.write(html);
                }
            });
            server.start();
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            startAt(base + "/before");
            reply(agent("panel-open", "--tab=chat"));
            reply(agent("chat-send", "--text=Navigation chat"));
            reply(agent("ui-apply", "--ops=[{\"c\":\"label\",\"t\":\"#go\",\"text\":\"Navigation label\"}]"));
            reply(agent("label", "--x=50", "--y=75", "--text=Coordinate label"));
            reply(agent("pin", "--text=Navigation pin"));

            String label = "!![...document.querySelectorAll('[data-pkb-id]')].find(e => e.textContent.trim() === 'Navigation label')";
            String pin = "document.querySelector('[data-pkb-card=pin]')?.textContent === 'Navigation pin'";
            String coordinate = "[...document.querySelectorAll('[data-pkb-kind=label]')].some(e => "
                    + "e.textContent.trim() === 'Coordinate label' && e.style.left === '50px' && e.style.top === '75px')";
            assertTrue(mainValue(label), "label before navigate");
            assertTrue(mainValue(coordinate), "coordinate label before navigate");
            assertTrue(mainValue(pin), "pin before navigate");

            JsonNode moved = reply(agent("navigate", "--url=" + base + "/after"));
            assertTrue(moved.path("applied").asBoolean(), moved.toString());
            assertEquals("/after", moved.path("title").asText());
            assertEquals("kept", moved.path("panel").asText());
            JsonNode state = reply(agent("panel-state"));
            assertTrue(state.path("panel").isObject() && state.path("dock").isObject(), state.toString());
            assertTrue(mainValue("document.querySelector('pkb-layer')?.shadowRoot.textContent.includes('Navigation chat')"),
                    "chat after navigate");
            assertAll(
                    () -> assertTrue(mainValue(label), "label after navigate"),
                    () -> assertTrue(mainValue(coordinate), "coordinate label after navigate"),
                    () -> assertTrue(mainValue(pin), "pin after navigate"));
        } finally {
            server.stop(0);
        }
    }

    /**
     * HCR-43 / HCR-33 consumer retest: navigate to another same-origin page (index.html, no shared anchor),
     * then navigate back. Labels and pins survive the trip. Panel and dock coordinates stay put.
     */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void navigateToIndexKeepsLabelsPinsDockAndPanel() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String html = "/index.html".equals(path)
                        ? "<!DOCTYPE html><html><head><title>index</title></head><body><p>Index only</p></body></html>"
                        : PAGE.replace("<title>HCR</title>", "<title>manual</title>");
                byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                exchange.sendResponseHeaders(200, bytes.length);
                try (var body = exchange.getResponseBody()) {
                    body.write(bytes);
                }
            });
            server.start();
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            startAt(base + "/manual.html");
            reply(agent("panel-open", "--x=80", "--y=40", "--collapsed=toolbar"));
            reply(agent("eval", "--world=main", "--expr="
                    + "(function(){var h=document.querySelector('pkb-layer').shadowRoot.querySelector('.pkb-dock-handle');"
                    + "function f(t,x,y){h.dispatchEvent(new PointerEvent(t,{bubbles:true,composed:true,pointerId:7,button:0,clientX:x,clientY:y}));}"
                    + "var r=h.getBoundingClientRect();f('pointerdown',r.left+2,r.top+2);f('pointermove',120,90);f('pointerup',120,90);return true;})()"));
            reply(agent("ui-apply", "--ops=[{\"c\":\"label\",\"t\":\"#go\",\"text\":\"Navigation label\"}]"));
            reply(agent("label", "--x=50", "--y=75", "--text=Coordinate label"));
            reply(agent("pin", "--text=Navigation pin"));
            JsonNode before = reply(agent("panel-state"));
            int panelX = before.path("panel").path("x").asInt();
            int dockX = before.path("dock").path("x").asInt();
            assertTrue(before.path("dock").path("collapsed").asBoolean(), before.toString());
            assertTrue(mainValue(anchoredLabel()), "label before navigate");
            assertTrue(mainValue(coordinateLabel()), "coordinate label before navigate");
            assertTrue(mainValue(navigationPin()), "pin before navigate");

            JsonNode away = reply(agent("navigate", "--url=" + base + "/index.html"));
            assertEquals("index", away.path("title").asText(), away.toString());
            assertOriginUi("on index.html", panelX, dockX, false);

            JsonNode returned = reply(agent("navigate", "--url=" + base + "/manual.html"));
            assertEquals("manual", returned.path("title").asText(), returned.toString());
            assertOriginUi("after navigate back", panelX, dockX, true);

            reply(agent("navigate", "--url=" + base + "/index.html"));
            reply(agent("page-history", "--back"));
            JsonNode afterBack = null;
            for (int attempt = 0; attempt < 20; attempt++) {
                afterBack = reply(agent("panel-state"));
                if ("manual".equals(reply(agent("eval", "--world=main", "--expr=document.title")).path("value").asText())
                        && mainValue(anchoredLabel())) break;
                Thread.sleep(250);
            }
            assertOriginUi("after page-history --back", panelX, dockX, true);
        } finally {
            server.stop(0);
        }
    }

    private void assertOriginUi(String where, int panelX, int dockX, boolean anchored) throws Exception {
        JsonNode state = reply(agent("panel-state"));
        assertAll(
                () -> assertEquals(panelX, state.path("panel").path("x").asInt(), where + " panel " + state),
                () -> assertEquals(dockX, state.path("dock").path("x").asInt(), where + " dock " + state),
                () -> assertTrue(state.path("dock").path("collapsed").asBoolean(), where + " collapsed " + state),
                () -> assertTrue(mainValue(coordinateLabel()), where + " coordinate label"),
                () -> assertTrue(mainValue(navigationPin()), where + " pin"),
                () -> assertTrue(!anchored || mainValue(anchoredLabel()), where + " anchored label"));
    }

    private static String anchoredLabel() {
        return "!![...document.querySelectorAll('[data-pkb-id]')].find(e => e.textContent.trim() === 'Navigation label')";
    }

    private static String coordinateLabel() {
        return "[...document.querySelectorAll('[data-pkb-kind=label]')].some(e => "
                + "e.textContent.trim() === 'Coordinate label' && e.style.left === '50px' && e.style.top === '75px')";
    }

    private static String navigationPin() {
        return "document.querySelector('[data-pkb-card=pin]')?.textContent === 'Navigation pin'";
    }

    private boolean mainValue(String expression) throws Exception {
        return reply(agent("eval", "--world=main", "--expr=" + expression)).path("value").asBoolean();
    }

    /** HCR-22: page-history must replay the collaboration layer after replacing the document. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void pageHistoryReloadRestoresTheLayer() throws Exception {
        assertReloadRestoresLayer("--reload");
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void pageHistoryHardReloadRestoresTheLayer() throws Exception {
        assertReloadRestoresLayer("--reload=hard");
    }

    private void assertReloadRestoresLayer(String reload) throws Exception {
        start();
        reply(agent("panel-open", "--tab=guide"));
        reply(agent("pin", "--text=Reload pin"));
        Path steps = Files.writeString(temp.resolve("reload-guide.json"),
                """
                [{"t":"#go","say":"Click Go","do":"click"},
                 {"t":"#note","say":"Enter a note","do":"input"}]
                """);
        reply(agent("guide", "--steps=@" + steps, "--id=reload-guide"));
        reply(agent("guide-next", "--id=reload-guide"));
        String layer = "!!document.querySelector('pkb-layer')?.shadowRoot.querySelector('[data-pkb-dock]')"
                + " && document.querySelector('[data-pkb-card=pin]')?.textContent === 'Reload pin'"
                + " && document.querySelector('#note').getAttribute('data-pkb-guide-step') === 'reload-guide step 2/2 current'";
        assertTrue(reply(agent("eval", "--world=main", "--expr=window.reloadProbe = true; " + layer))
                .path("value").asBoolean(), "panel toolbar, pin and guide before reload");
        JsonNode before = reply(agent("panel-state"));
        assertTrue(before.path("dock").isObject() && before.path("panel").isObject(), before.toString());

        assertEquals(reload.substring(2), reply(agent("page-history", reload)).path("action").asText());
        JsonNode state = null;
        for (int attempt = 0; attempt < 20; attempt++) {
            state = reply(agent("panel-state"));
            if (before.path("dock").equals(state.path("dock")) && before.path("panel").equals(state.path("panel"))
                    && reply(agent("eval", "--world=main", "--expr=!window.reloadProbe && (" + layer + ")"))
                    .path("value").asBoolean()) return;
            Thread.sleep(250);
        }
        throw new AssertionError(reload + " did not restore the toolbar, panel, pin and guide in the new document: " + state);
    }

    /** HCR-18: the upload-request event names the input #files, and upload --ref=#files failed unknown target. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void uploadTakesTheCssRefTheUploadRequestNames() throws Exception {
        start();
        Path file = Files.writeString(temp.resolve("upload.txt"), "hello");
        Capture uploaded = agent("upload", "--target=browser:auto", "--ref=#files", "--file=" + file);
        assertEquals(0, uploaded.code, uploaded.err + uploaded.out);
        assertFalse(uploaded.out.contains("unknown target"), uploaded.out);
        Capture count = agent("eval", "--target=browser:auto", "--expr=document.getElementById('files').files.length", "--world=main");
        assertTrue(count.out.contains("1"), count.out);
        Capture missing = agent("upload", "--target=browser:auto", "--ref=#nope", "--file=" + file);
        assertTrue(missing.code != 0, missing.out);
        assertTrue(missing.out.contains("CSS selector"), missing.out);
    }

    /** HCR-26: an act reply's element bounds are the live box, not 0,0,0,0. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void actReplyBoundsAreTheLiveBox() throws Exception {
        start();
        Capture clicked = agent("act", "--target=browser:auto", "--ref=#files", "--kind=hover");
        assertEquals(0, clicked.code, clicked.err + clicked.out);
        assertFalse(clicked.out.contains("\"width\":0,"), clicked.out);
        assertFalse(clicked.out.contains("\"width\":0.0,"), clicked.out);
    }

    @Test
    void findBoundsMatchAct() throws Exception {
        start("<button id='go' style='position:absolute;left:30px;top:40px;width:100px;height:28px'>Go</button>");
        JsonNode found = reply(agent("find", "--query=Go")).path("items").path(0);
        JsonNode acted = reply(agent("act", "--query=Go", "--kind=hover")).path("element");
        assertTrue(found.path("visible").asBoolean(), found.toString());
        JsonNode bounds = found.path("bounds");
        assertEquals(100, bounds.path("width").asInt(), found.toString());
        assertEquals(acted.path("bounds"), bounds, acted.toString());
    }

    @Test
    void checklistQueryClicksCheckbox() throws Exception {
        start();
        reply(agent("checklist", "--items=One|Two|Three"));
        reply(agent("act", "--query=Three", "--kind=click"));
        assertThreeChecked();
    }

    @Test
    void checklistPlacementsShowCheckedState() throws Exception {
        start();
        String id = reply(agent("checklist", "--items=One|Two|Three")).path("id").asText();
        assertFalse(id.isBlank());
        reply(agent("checklist", "--id=" + id, "--check=3"));
        assertThreeChecked();
    }

    private void assertThreeChecked() throws Exception {
        JsonNode rows = reply(agent("snap", "--include=placements", "--format=json",
                "--where=name=Three")).path("items");
        for (JsonNode row : rows) {
            if ("checkbox".equals(row.path("role").asText())) {
                assertTrue(row.path("checked").asBoolean(), row.toString());
                return;
            }
        }
        throw new AssertionError("Missing Three checkbox in " + rows);
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void coveredButtonVisibilityAgreesAcrossPageVerbs() throws Exception {
        start("""
                <!doctype html>
                <title>Covered visibility</title>
                <div style="position:relative;display:inline-block">
                  <button id="save">Save item</button>
                  <div id="cover" style="position:absolute;inset:0;background:white"></div>
                </div>
                """);
        String id = assertButtonVisibility(false, "");
        JsonNode lines = reply(agent("snap", "--where=name=Save item")).path("items");
        assertTrue(lines.toString().contains("visible=false") && lines.toString().contains("div#cover"), lines.toString());
        reply(helper("session-mode", "--human=off"));
        reply(agent("eval", "--world=main", "--expr=document.getElementById('cover').remove()"));
        reply(helper("session-mode", "--human=on"));
        assertButtonVisibility(true, id);
    }

    private String assertButtonVisibility(boolean visible, String previousId) throws Exception {
        JsonNode explained = reply(agent("explain", "--query=Save item")).path("report");
        assertEquals(visible, explained.path("visible").booleanValue(), explained.toString());
        assertEquals(visible, explained.path("actionable").booleanValue(), explained.toString());
        JsonNode found = reply(agent("find", "--query=Save item")).path("items").path(0);
        JsonNode snapped = reply(agent("snap", "--format=json", "--where=name=Save item")).path("items").path(0);
        String id = found.path("handle").asText();
        assertFalse(id.isBlank(), found.toString());
        if (!previousId.isBlank()) assertEquals(previousId, id);
        for (JsonNode row : new JsonNode[]{found, snapped}) {
            assertEquals(id, row.path("handle").asText(), row.toString());
            assertEquals(explained.path("visible"), row.path("visible"), row.toString());
            assertEquals(explained.path("coveredBy"), row.path("coveredBy"), row.toString());
            assertTrue(row.path("interactive").asBoolean(), row.toString());
            assertTrue(row.path("enabled").asBoolean(), row.toString());
        }
        return id;
    }

    /** Owner decision 2026-11-28 (HCR-28): start --run-id=agent names the live session agent. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void startHonorsTheRunId() throws Exception {
        start();
        assertEquals("agent", ConsumerReadyCommands.liveSessionId(temp));
        Capture progress = agent("progress", "--pct=10");
        assertTrue(progress.out.contains("\"session\":\"agent\""), progress.out);
    }

    /** HCR-9: ask-answer answers a page card, and ask --type shows a card on a live page. */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void askAnswerAnswersAPageCardAndTypedAsksRender() throws Exception {
        start();
        assertEquals(0, agent("ask", "--say=Proceed?", "--choices=Yes,No", "--id=q1").code);
        assertEquals(0, helper("session-mode", "--human=off").code);
        Capture answered = helper("ask-answer", "--id=q1", "--value=Yes");
        assertEquals(0, answered.code, answered.err + answered.out);
        Capture waited = agent("answer-wait", "--id=q1", "--timeout=5000", "--choices=Yes,No");
        assertEquals(0, waited.code, waited.err + waited.out);
        assertTrue(waited.out.contains("Yes"), waited.out);
        Capture typed = agent("ask", "--type=confirm", "--prompt=Sure?", "--id=c1");
        assertEquals(0, typed.code, typed.err + typed.out);
        assertTrue(typed.out.contains("\"shown\":true"), typed.out);
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void pageAndTypedQuestionsShareAnswerAndListingState() throws Exception {
        start();
        reply(agent("ask", "--say=Continue?", "--choices=Yes,No", "--id=page"));
        reply(agent("ask", "--type=confirm", "--prompt=Ship?", "--options=[\"Ship, now\"]", "--id=typed"));
        JsonNode open = reply(agent("chat-read")).path("recent");
        assertEquals("open", card(open, "page").path("state").asText());
        assertEquals("open", card(open, "typed").path("state").asText());

        reply(helper("session-mode", "--human=off"));
        JsonNode answered = reply(helper("ask-answer", "--id=page", "--value=Yes"));
        assertEquals("page", answered.path("type").asText(), answered.toString());
        assertTrue(answered.path("closed").asBoolean(), answered.toString());
        assertEquals("Yes", reply(agent("answer-wait", "--id=page", "--timeout=500")).path("value").asText());
        reply(helper("session-mode", "--human=on"));
        reply(helper("act", "--target=browser:auto", "--kind=click", "--query=Ship, now"));
        JsonNode poll = reply(agent("ui-poll", "--id=typed", "--wait=2"));
        assertEquals("confirm", poll.path("type").asText(), poll.toString());
        assertEquals("Ship, now", poll.path("value").asText(), poll.toString());
        JsonNode recent = reply(agent("chat-read")).path("recent");
        assertEquals("Yes", card(recent, "page").path("choice").asText());
        assertEquals("Ship, now", card(recent, "typed").path("choice").asText());
        assertEquals(recent, reply(agent("snap", "--target=browser:auto")).path("recent"));
    }

    private static JsonNode reply(Capture capture) throws Exception {
        assertEquals(0, capture.code, capture.err + capture.out);
        return JSON.readTree(jsonLine(capture.out));
    }

    private static JsonNode card(JsonNode recent, String id) {
        for (JsonNode row : recent) {
            if (("ask-" + id).equals(row.path("id").asText())) return row;
        }
        throw new AssertionError("Missing card " + id + " in " + recent);
    }

    private Path start() throws Exception {
        return start(PAGE);
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void evalFailureReportsTheJavaScriptException() throws Exception {
        start();
        Capture failed = agent("eval", "--expr=throw new Error('eval probe')", "--compact");
        JsonNode reply = JSON.readTree(jsonLine(failed.out));
        assertEquals(1, failed.code, failed.err + failed.out);
        assertEquals("eval failed: Error: eval probe", reply.path("err").path("msg").asText());
        assertEquals("", failed.err);
    }

    private Path start(String html) throws Exception {
        Path page = temp.resolve("hcr.html");
        Files.writeString(page, html);
        startAt(page.toUri().toString());
        return page;
    }

    private void startAt(String url) {
        assumeTrue(BrowserSession.findChrome() != null, "skipped: chrome is not on PATH");
        Capture started = agent("start", "--url=" + url, "--browser=chrome-headless");
        assertEquals(0, started.code, started.err + started.out);
        assertEquals(0, helper("session-mode", "--human=on").code);
    }

    /** The first line that is a JSON object. */
    private static String jsonLine(String out) {
        for (String line : out.split("\\R")) {
            if (line.trim().startsWith("{")) return line.trim();
        }
        return out;
    }

    private Capture agent(String... args) {
        return run("agent", args);
    }

    private Capture helper(String... args) {
        return run("helper", args);
    }

    private Capture run(String runId, String... args) {
        String[] command = new String[args.length + 2];
        command[0] = args[0];
        command[1] = temp.toString();
        System.arraycopy(args, 1, command, 2, args.length - 1);
        command[command.length - 1] = "--run-id=" + runId;
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int code = WorkbenchAgentCommands.run(command,
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        return new Capture(code, stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
    }

    private record Capture(int code, String out, String err) {
    }
}
