package tools.dscode.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.domengine.session.BrowserSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Fixes from the 2026-11-24 two-bot retest, live on one start session with the panel open:
 * an agent under run id {@code agent} and a human-locked helper under run id {@code human}.
 */
@Timeout(value = 240, unit = TimeUnit.SECONDS)
class RetestFixesLiveTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    static Path temp;

    @BeforeAll
    static void start() throws Exception {
        assumeTrue(BrowserSession.findChrome() != null, "skipped: chrome is not on PATH");
        Path page = temp.resolve("retest.html");
        Files.writeString(page, """
                <!DOCTYPE html><html><head><title>Retest</title></head><body>
                <label>Email <input id="email" aria-label="Email"></label>
                <button id="go" onclick="document.getElementById('status').textContent='Went'">Go</button>
                <label>Upload File <input id="upload-file" type="file" aria-label="Upload File"></label>
                <p id="status">Ready</p>
                </body></html>""");
        Capture started = agent("start", "--url=" + page.toUri(), "--browser=chrome-headless");
        assertEquals(0, started.code, started.err + started.out);
        assertEquals(0, agent("panel-open", "--tab=chat").code);
        assertEquals(0, human("session-mode", "--human=on").code);
    }

    @AfterAll
    static void stop() {
        ConsumerReadyCommands.stopQuiet(temp);
    }

    /** R3: a minimized panel reads as collapsed, its composer is hidden and refused, and the person can reopen it. */
    @Test
    void minimizedPanelIsCollapsedAndReopensFromThePage() throws Exception {
        assertEquals(0, human("act", "--target=browser:auto", "--kind=click", "--query=Minimize").code);
        JsonNode snap = JSON.readTree(agent("snap", "--target=browser:auto", "--exposure=full").out);
        assertEquals("collapsed", snap.path("panel").asText(), snap.toString());
        JsonNode message = row(JSON.readTree(agent("find", "--target=browser:auto", "--query=Message", "--exposure=full").out), "Message");
        assertFalse(message.path("visible").asBoolean(true), message.toString());

        Capture typed = human("act", "--target=browser:auto", "--kind=type", "--purpose=message", "--query=Message", "--value=hidden-draft");
        assertEquals(1, typed.code, typed.out + typed.err);
        assertTrue(typed.out.contains("hidden"), typed.out);

        Capture reopened = human("act", "--target=browser:auto", "--kind=click", "--purpose=reopen", "--query=Open agent panel");
        assertEquals(0, reopened.code, reopened.out + reopened.err);
        assertTrue(JSON.readTree(reopened.out).path("applied").asBoolean(false), reopened.out);
        JsonNode after = JSON.readTree(agent("snap", "--target=browser:auto", "--exposure=full").out);
        assertEquals("open", after.path("panel").asText(), after.toString());
        JsonNode shown = null;
        for (int i = 0; i < 10 && (shown == null || !row(shown, "Message").path("visible").asBoolean(false)); i++) {
            if (shown != null) Thread.sleep(200);
            shown = JSON.readTree(agent("find", "--target=browser:auto", "--query=Message", "--exposure=full").out);
        }
        assertTrue(row(shown, "Message").path("visible").asBoolean(false), shown.toString());
    }

    /** R4: a person's click on a file input (a human-locked act) offers "Ask agent to attach a file"; it posts upload-request. */
    @Test
    void personsFileInputClickOffersTheUploadHandOff() throws Exception {
        String cursor = JSON.readTree(agent("ui-poll", "--after=0").out).path("next").asText();
        human("act", "--target=browser:auto", "--kind=click", "--query=Upload File");
        JsonNode offer = JSON.readTree(human("find", "--target=browser:auto", "--query=Ask agent to attach a file").out);
        assertTrue(offer.path("ok").asBoolean(false), offer.toString());
        Capture asked = human("act", "--target=browser:auto", "--kind=click", "--query=Ask agent to attach a file");
        assertEquals(0, asked.code, asked.out + asked.err);
        JsonNode polled = JSON.readTree(agent("ui-poll", "--after=" + cursor, "--wait=5").out);
        assertTrue(polled.path("items").toString().contains("upload-request"), polled.toString());
        assertTrue(polled.path("items").toString().contains("#upload-file"), polled.toString());
    }

    /** R5: guide steps the human-locked run completes say by=human, events name that run, and the pane shows done. */
    @Test
    void humanGuideStepsAreAttributedToTheHumanRun() throws Exception {
        String cursor = JSON.readTree(agent("ui-poll", "--after=0").out).path("next").asText();
        Path steps = temp.resolve("steps.json");
        Files.writeString(steps, "[{\"t\":\"#go\",\"say\":\"Click Go\",\"do\":\"click\"}]");
        assertEquals(0, agent("guide", "--steps=@" + steps, "--id=gh").code);
        assertEquals(0, human("act", "--target=browser:auto", "--kind=click", "--query=Go").code);
        JsonNode step = null;
        for (int i = 0; i < 10 && step == null; i++) {
            JsonNode polled = JSON.readTree(agent("ui-poll", "--after=" + cursor, "--wait=2").out);
            cursor = polled.path("next").asText(cursor);
            for (JsonNode item : polled.path("items")) if ("step".equals(item.path("type").asText())) step = item;
        }
        assertTrue(step != null, "a step event arrives");
        assertEquals("human", step.path("by").asText(), step.toString());
        assertEquals("human", step.path("run").asText(), step.toString());
        assertEquals(0, agent("panel-open", "--tab=guide").code);
        JsonNode pane = JSON.readTree(agent("find", "--target=browser:auto", "--query=No guide yet", "--exposure=full").out);
        assertFalse(pane.path("ok").asBoolean(false), "a finished guide shows its done state: " + pane);
        assertEquals(0, agent("panel-open", "--tab=chat").code);
    }

    /** r2 bug 2 (HCR-20): the helper types Email then clicks Go; the input step's row never reached ui-poll. */
    @Test
    void humanInputStepRowReachesUiPollBeforeTheClickStep() throws Exception {
        String cursor = JSON.readTree(agent("ui-poll", "--after=0").out).path("next").asText();
        Path steps = temp.resolve("steps-input.json");
        Files.writeString(steps, "[{\"t\":\"#email\",\"say\":\"Type your email\",\"do\":\"input\"},"
                + "{\"t\":\"#go\",\"say\":\"Click Go\",\"do\":\"click\"}]");
        assertEquals(0, agent("guide", "--steps=@" + steps, "--id=g20").code);
        assertEquals(0, human("act", "--target=browser:auto", "--kind=type", "--query=Email", "--value=person.helper@example.com").code);
        assertEquals(0, human("act", "--target=browser:auto", "--kind=click", "--query=Go").code);
        java.util.List<JsonNode> rows = new java.util.ArrayList<>();
        boolean done = false;
        for (int i = 0; i < 10 && !done; i++) {
            JsonNode polled = JSON.readTree(agent("ui-poll", "--after=" + cursor, "--wait=2").out);
            cursor = polled.path("next").asText(cursor);
            for (JsonNode item : polled.path("items")) {
                if (!"g20".equals(item.path("g").asText())) continue;
                rows.add(item);
                if ("guide".equals(item.path("type").asText())) done = true;
            }
        }
        JsonNode input = rows.stream().filter(r -> "step".equals(r.path("type").asText()) && "1".equals(r.path("s").asText()))
                .findFirst().orElse(null);
        assertTrue(input != null, "step g20 s=1 arrives: " + rows);
        assertEquals("input", input.path("how").asText(), input.toString());
        assertEquals("human", input.path("by").asText(), input.toString());
        assertTrue(rows.stream().anyMatch(r -> "step".equals(r.path("type").asText()) && "2".equals(r.path("s").asText())), rows.toString());
        assertTrue(done, "guide-done arrives: " + rows);
        assertEquals(0, agent("panel-open", "--tab=chat").code);
    }

    /**
     * r2 bug 2 (HCR-20) as the consumer runs it: the helper types Email, presses Enter, checks the guide with
     * {@code snap --include=guide}, then clicks Go. The helper's snap read the page's collaboration events into the
     * helper run's journal, so the agent's {@code ui-poll} and {@code ui-poll --cursor=0} never listed s=1.
     */
    @Test
    void inputStepRowReachesTheAgentAfterTheHelperSnapsBetweenSteps() throws Exception {
        String cursor = JSON.readTree(agent("ui-poll", "--after=0").out).path("next").asText();
        Path steps = temp.resolve("steps-hcr20.json");
        Files.writeString(steps, "[{\"t\":\"#email\",\"say\":\"Type your email\",\"do\":\"input\"},"
                + "{\"t\":\"#go\",\"say\":\"Click Go\",\"do\":\"click\"}]");
        assertEquals(0, agent("guide", "--steps=@" + steps, "--id=g21").code);
        assertEquals(0, human("act", "--target=browser:auto", "--kind=type", "--query=Email", "--value=abc").code);
        Capture pressed = human("act", "--target=browser:auto", "--kind=press", "--query=Email", "--value=Enter");
        assertEquals(0, pressed.code, pressed.out + pressed.err);
        Capture snapped = human("snap", "--target=browser:auto", "--include=guide");
        assertEquals(0, snapped.code, snapped.out + snapped.err);
        assertTrue(snapped.out.contains("g21 step 2/2"), "the helper sees step 2 current: " + snapped.out);
        assertEquals(0, human("act", "--target=browser:auto", "--kind=click", "--query=Go").code);

        java.util.List<JsonNode> rows = new java.util.ArrayList<>();
        boolean done = false;
        for (int i = 0; i < 10 && !done; i++) {
            JsonNode polled = JSON.readTree(agent("ui-poll", "--after=" + cursor, "--wait=2").out);
            cursor = polled.path("next").asText(cursor);
            for (JsonNode item : polled.path("items")) {
                if (!"g21".equals(item.path("g").asText())) continue;
                rows.add(item);
                if ("guide".equals(item.path("type").asText())) done = true;
            }
        }
        assertTrue(done, "guide-done arrives: " + rows);
        JsonNode input = rows.stream().filter(r -> "step".equals(r.path("type").asText()) && "1".equals(r.path("s").asText()))
                .findFirst().orElse(null);
        assertTrue(input != null, "step g21 s=1 how=input reaches the agent's ui-poll: " + rows);
        assertEquals("input", input.path("how").asText(), input.toString());
        assertEquals("human", input.path("by").asText(), input.toString());

        JsonNode history = JSON.readTree(agent("ui-poll", "--cursor=0").out);
        boolean listed = false;
        for (JsonNode item : history.path("items")) {
            if ("g21".equals(item.path("g").asText()) && "step".equals(item.path("type").asText())
                    && "1".equals(item.path("s").asText())) listed = true;
        }
        assertTrue(listed, "ui-poll --cursor=0 history lists step g21 s=1: " + history.path("items"));
        assertEquals(0, agent("panel-open", "--tab=chat").code);
    }

    /** R6: a chat-turn wait past 60 s and a ui-poll wait past 25 s run their full declared time through the CLI. */
    @Test
    void longWaitsRunTheirDeclaredTimeThroughTheCli() throws Exception {
        long began = System.nanoTime();
        Capture turn = agent("chat-turn", "--text=R6 nobody answers this", "--timeout=65s");
        long turnMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began);
        assertEquals(1, turn.code, turn.out + turn.err);
        JsonNode body = JSON.readTree(turn.out);
        assertEquals("timeout", body.path("error").asText(body.path("err").path("code").asText()), turn.out);
        assertFalse(turn.out.contains("timed out waiting for the live worker"), "the worker's own timeout, not the client cap: " + turn.out);
        assertTrue(turnMs >= 64_000L, "chat-turn waited " + turnMs + " ms");

        began = System.nanoTime();
        Capture polled = agent("ui-poll", "--wait=30", "--id=r6-never-asked");
        long pollMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began);
        assertEquals(0, polled.code, polled.out + polled.err);
        assertTrue(pollMs >= 29_000L, "ui-poll --wait=30 waited " + pollMs + " ms");
    }

    /** R7: find and upload match whole words of a name (Upload, Upload-File find Upload File); highlight --query paints. */
    @Test
    void queriesMatchNameWordsAndHighlightTakesAQuery() throws Exception {
        for (String query : new String[] {"Upload", "Upload-File", "upload_file"}) {
            JsonNode found = JSON.readTree(agent("find", "--target=browser:auto", "--query=" + query, "--exposure=full").out);
            assertTrue(found.path("ok").asBoolean(false), query + " " + found);
            assertEquals("Upload File", found.path("items").path(0).path("name").asText(), query + " " + found);
        }
        JsonNode partial = JSON.readTree(agent("find", "--target=browser:auto", "--query=Uplo", "--exposure=full").out);
        assertFalse(partial.path("ok").asBoolean(false), "a word fragment is not a word: " + partial);

        Path file = temp.resolve("customers.yaml");
        Files.writeString(file, "customers: []\n");
        Capture uploaded = agent("upload", "--target=browser:auto", "--query=Upload", "--file=" + file);
        assertEquals(0, uploaded.code, uploaded.out + uploaded.err);
        assertTrue(JSON.readTree(uploaded.out).path("applied").asBoolean(false), uploaded.out);

        Capture painted = agent("highlight", "--query=Email");
        assertEquals(0, painted.code, painted.out + painted.err);
        assertTrue(JSON.readTree(painted.out).path("applied").asBoolean(false), painted.out);
        JsonNode email = row(JSON.readTree(agent("find", "--target=browser:auto", "--query=Email", "--exposure=full").out), "Email");
        assertEquals("yellow", email.path("highlight").asText(), email.toString());
    }

    /** R8: wait --condition=new-message wakes on the person's panel message; a re-ask shows its current title in recent[]. */
    @Test
    void newMessageWaitWakesAndReAskKeepsTheCurrentTitle() throws Exception {
        java.util.concurrent.CompletableFuture<Capture> waiting = java.util.concurrent.CompletableFuture.supplyAsync(
                () -> agent("wait", "--target=browser:auto", "--condition=new-message", "--timeout=20000"));
        Thread.sleep(1500);
        Capture typed = human("act", "--target=browser:auto", "--kind=type", "--purpose=message", "--query=Message", "--value=r8 hello from the person");
        assertEquals(0, typed.code, typed.out + typed.err);
        Capture sent = human("act", "--target=browser:auto", "--kind=click", "--purpose=send", "--query=Send");
        assertEquals(0, sent.code, sent.out + sent.err);
        Capture woke = waiting.get(30, TimeUnit.SECONDS);
        assertEquals(0, woke.code, woke.out + woke.err);
        JsonNode body = JSON.readTree(woke.out);
        assertTrue(body.toString().contains("r8 hello from the person"), body.toString());
        assertEquals("new-message", body.path("condition").asText(), body.toString());

        assertEquals(0, agent("ask-and-wait", "--say=Old-card", "--choices=Later,Now", "--id=r8", "--async").code);
        assertEquals(0, agent("ask-and-wait", "--say=New-card", "--choices=Alpha,Beta", "--id=r8", "--async").code);
        JsonNode snap = JSON.readTree(agent("snap", "--target=browser:auto", "--exposure=full").out);
        String trail = snap.path("recent").toString();
        assertTrue(trail.contains("New-card"), trail);
        assertFalse(trail.contains("Old-card"), trail);
        agent("answer-wait", "--id=r8", "--timeout=1");
    }

    /** S1: a panel chat line that ends in the query word ("r4-upload") does not outrank the page's Upload File control. */
    @Test
    void pageControlsOutrankPickleballChatText() throws Exception {
        assertEquals(0, agent("chat-send", "--text=r4-upload").code);
        for (String query : new String[] {"Upload", "upload"}) {
            JsonNode found = JSON.readTree(agent("find", "--target=browser:auto", "--query=" + query, "--exposure=full").out);
            assertTrue(found.path("ok").asBoolean(false), query + " " + found);
            assertEquals("Upload File", found.path("items").path(0).path("name").asText(), query + " " + found);
            JsonNode human = JSON.readTree(human("find", "--target=browser:auto", "--query=" + query).out);
            assertEquals("Upload File", human.path("items").path(0).path("name").asText(), "human " + query + " " + human);
        }
        JsonNode send = JSON.readTree(agent("find", "--target=browser:auto", "--purpose=send", "--query=Send", "--exposure=full").out);
        assertTrue(send.path("ok").asBoolean(false), "a panel-only control is still found: " + send);
        JsonNode bubble = JSON.readTree(agent("find", "--target=browser:auto", "--query=r4-upload", "--exposure=full").out);
        assertTrue(bubble.path("ok").asBoolean(false), "text only pickleball shows is still found: " + bubble);
    }

    /** A checklist row named Upload is pickleball UI and does not replace the page's Upload File control. */
    @Test
    void checklistRowsAreNotPageCandidates() throws Exception {
        assertEquals(0, agent("checklist", "--items=Upload|Later").code);
        JsonNode found = JSON.readTree(agent("find", "--target=browser:auto", "--query=Upload", "--exposure=full").out);
        assertEquals("Upload File", found.path("items").path(0).path("name").asText(), found.toString());
        JsonNode purpose = JSON.readTree(agent("find", "--target=browser:auto", "--purpose=send", "--query=Send", "--exposure=full").out);
        assertTrue(purpose.path("ok").asBoolean(false), "purpose still finds the panel: " + purpose);
    }

    /** --pick=<role> chooses the one hit with that role and an ambiguous reply names why the others lost. */
    @Test
    void pickRoleBreaksATieAndAmbiguousListsWhy() throws Exception {
        Capture seeded = agent("eval", "--target=browser:auto", "--world=main", "--expr="
                + "(()=>{var b=document.getElementById('tone-btn'); if(!b){b=document.createElement('button'); b.id='tone-btn'; b.textContent='Tone'; document.body.appendChild(b);} "
                + "var s=document.getElementById('tone-span'); if(!s){s=document.createElement('span'); s.id='tone-span'; s.textContent='Tone'; document.body.appendChild(s);} return 'ok';})()");
        assertEquals(0, seeded.code, seeded.out + seeded.err);
        Capture chosen = agent("act", "--target=browser:auto", "--kind=click", "--query=Tone", "--pick=button");
        assertEquals(0, chosen.code, chosen.out + chosen.err);
        assertTrue(chosen.out.contains("button"), chosen.out);
        Capture ambiguous = agent("act", "--target=browser:auto", "--kind=click", "--query=Tone");
        assertNotEquals(0, ambiguous.code, ambiguous.out);
        assertTrue(ambiguous.out.contains("ambiguous"), ambiguous.out);
        assertTrue(ambiguous.out.contains("lost"), ambiguous.out);
    }

    static JsonNode row(JsonNode snap, String name) {
        for (JsonNode item : snap.path("items")) if (name.equals(item.path("name").asText())) return item;
        return JSON.createObjectNode();
    }

    static Capture agent(String... args) {
        return run("agent", args);
    }

    static Capture human(String... args) {
        return run("human", args);
    }

    static Capture run(String runId, String... args) {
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

    record Capture(int code, String out, String err) {
    }
}
