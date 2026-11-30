package com.example.sessionauth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class JsonTidFinderTest {
    @Test
    void readsANestedStringOrNumber() {
        assertEquals("abc", find("{\"user\":{\"name\":\"ada\",\"tId\":\"abc\"}}"));
        assertEquals("1234", find("{\"tId\":1234}"));
        assertEquals("0", find("{\"tId\":0}"));
        assertEquals("-12", find("{\"tId\":-12}"));
        assertEquals("1.5", find("{\"tId\":1.5}"));
        assertEquals("12345678901234567890", find("{\"tId\":12345678901234567890}"));
        assertEquals("abc", find("[{\"other\":1},{\"tId\":\" abc \"}]"));
        assertEquals("café", find("{\"tId\":\"café\"}"));
    }

    @Test
    void readsTidWrappedAsAJsonStringUnderAnyFieldName() {
        assertEquals("1234", find("{\"payload\":\"{\\\"tId\\\":\\\"1234\\\"}\"}"));
        assertEquals("1234", find("{\"envelope\":\"{\\\"meta\\\":1,\\\"tId\\\":1234}\"}"));
        assertEquals("9", find("{\"payload\":\"[{\\\"tId\\\":\\\"9\\\"}]\"}"));
        assertEquals("1234", find("{\"payload\":\"  {\\\"tId\\\":\\\"1234\\\"}\"}"));
        assertEquals("a", find("\"{\\\"tId\\\":\\\"a\\\"}\""));
    }

    @Test
    void parsesAStringThatItselfContainsAnotherJsonString() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String inner = mapper.writeValueAsString(mapper.createObjectNode().put("tId", "z"));
        String mid = mapper.writeValueAsString(mapper.createObjectNode().put("b", inner));
        ObjectNode root = mapper.createObjectNode();
        root.put("a", mid);
        assertEquals("z", JsonTidFinder.findTid(mapper.writeValueAsBytes(root), "UTF-8"));
    }

    @Test
    void rejectsEmptyUnreadableWrongCaseAndInvalidJson() {
        assertNull(find(""));
        assertNull(find("   "));
        assertNull(find("{}"));
        assertNull(find("[]"));
        assertNull(find("null"));
        assertNull(find("not-json"));
        assertNull(find("{\"tId\":\"\"}"));
        assertNull(find("{\"tId\":\"   \"}"));
        assertNull(find("{\"tId\":null}"));
        assertNull(find("{\"tId\":true}"));
        assertNull(find("{\"tid\":\"abc\"}"));
        assertNull(find("{\"tId\":\"a\"} trailing"));
        assertNull(find("{\"tId\":\"a\",\"tId\":\"b\"}"));
        assertNull(find("{\"tId\":{\"nested\":true}}"));
        assertNull(find("{\"payload\":\"{\\\"tId\\\":\\\"\\\"}\",\"other\":{\"tId\":\"later\"}}"));
    }

    @Test
    void keepsSearchingWhenAStringOnlyLooksLikeJson() {
        assertEquals("ok", find("{\"note\":\"{not json\",\"tId\":\"ok\"}"));
        assertEquals("inner", find("{\"tId\":{\"nested\":true,\"tId\":\"inner\"}}"));
    }

    @Test
    void stopsAtTheSearchDepthLimit() {
        assertEquals("x", JsonTidFinder.findTid(nestedObjects(JsonTidFinder.MAX_SEARCH_DEPTH), "UTF-8"));
        assertNull(JsonTidFinder.findTid(nestedObjects(JsonTidFinder.MAX_SEARCH_DEPTH + 1), "UTF-8"));
    }

    private static String find(String json) {
        return JsonTidFinder.findTid(json.getBytes(StandardCharsets.UTF_8), "UTF-8");
    }

    private static byte[] nestedObjects(int levels) {
        StringBuilder json = new StringBuilder();
        for (int i = 0; i < levels; i++) {
            json.append("{\"level\":");
        }
        json.append("{\"tId\":\"x\"}");
        for (int i = 0; i < levels; i++) {
            json.append('}');
        }
        return json.toString().getBytes(StandardCharsets.UTF_8);
    }
}
