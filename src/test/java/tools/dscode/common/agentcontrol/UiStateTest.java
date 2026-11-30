package tools.dscode.common.agentcontrol;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiStateTest {
    @Test
    void scopeMatching() {
        String a = "http://127.0.0.1:4000/account?x=1#top";
        assertTrue(UiState.inScope("page", a, "http://127.0.0.1:4000/account?x=1", 0, 0));
        assertFalse(UiState.inScope("page", a, "http://127.0.0.1:4000/account?x=2", 0, 0));
        assertFalse(UiState.inScope("page", a, "http://127.0.0.1:4000/other", 0, 0));
        assertTrue(UiState.inScope("origin", a, "http://127.0.0.1:4000/other", 0, 0));
        assertFalse(UiState.inScope("origin", a, "http://127.0.0.1:4001/account", 0, 0));
        assertFalse(UiState.inScope("origin", a, "https://127.0.0.1:4000/account", 0, 0));
        assertTrue(UiState.inScope("run", a, "https://example.test/", 0, 0));
    }

    @Test
    void ttlExpires() {
        long expires = UiState.expires("30", 1_000L);
        assertEquals(31_000L, expires);
        assertTrue(UiState.inScope("run", "http://a/", "http://a/", expires, 30_999L));
        assertFalse(UiState.inScope("run", "http://a/", "http://a/", expires, 31_001L));
        assertEquals(0L, UiState.expires("", 5L));
        assertThrows(IllegalArgumentException.class, () -> UiState.expires("0", 5L));
        assertThrows(IllegalArgumentException.class, () -> UiState.expires("soon", 5L));
    }

    @Test
    void scopeValidation() {
        assertEquals("page", UiState.scope(null));
        assertEquals("origin", UiState.scope("Origin"));
        assertThrows(IllegalArgumentException.class, () -> UiState.scope("tab"));
    }

    @Test
    void stateCarriesOrderAndNoValues() throws Exception {
        JsonNode snap = AgentStore.JSON.readTree("{\"url\":\"http://a/p\",\"items\":[{\"id\":\"o1\"},{\"id\":\"o2\"}],\"guides\":[],\"panel\":null}");
        assertFalse(UiState.empty(snap));
        assertTrue(UiState.empty(AgentStore.JSON.readTree("{\"items\":[],\"guides\":[],\"panel\":null}")));
        JsonNode state = UiState.state(snap, "origin", 9L, false);
        assertEquals("o1", state.path("snap").path("items").get(0).path("id").asText());
        assertEquals("o2", state.path("snap").path("items").get(1).path("id").asText());
        String script = UiState.preloadScript(state);
        assertTrue(script.contains("restoreWhenReady(STATE)"), script.substring(0, 200));
        assertFalse(script.contains("</script"), "a closing tag in state must be escaped");
    }

    @Test
    void foldOriginKeepsThePageAndUnionsLabels() throws Exception {
        JsonNode kept = AgentStore.JSON.readTree("""
                {"url":"http://127.0.0.1:9/manual.html","items":[
                  {"id":"a","kind":"label","html":"Go"},
                  {"id":"b","kind":"border"}],
                 "guides":[{"id":"g"}],
                 "panel":{"x":80,"y":40,"w":360,"h":200},"dock":{"x":36,"y":84,"collapsed":true}}
                """);
        JsonNode live = AgentStore.JSON.readTree("""
                {"url":"http://127.0.0.1:9/index.html","items":[
                  {"id":"c","kind":"label","html":"Coord"},
                  {"id":"p","kind":"pin"}],
                 "guides":[],
                 "panel":{"x":80,"y":40,"w":360,"h":200},"dock":{"x":36,"y":84,"collapsed":true},
                 "origin":{"items":[{"id":"a","kind":"label","html":"Go"}]}}
                """);
        JsonNode folded = UiState.foldOrigin(kept, live);
        assertEquals("http://127.0.0.1:9/manual.html", folded.path("url").asText());
        assertEquals("g", folded.path("guides").get(0).path("id").asText());
        assertEquals(80, folded.path("panel").path("x").asInt());
        assertEquals(36, folded.path("dock").path("x").asInt());
        assertEquals("a", folded.path("origin").path("items").get(0).path("id").asText());
        assertEquals(3, folded.path("origin").path("items").size());
        assertEquals("border", folded.path("items").get(1).path("kind").asText());
    }
}
