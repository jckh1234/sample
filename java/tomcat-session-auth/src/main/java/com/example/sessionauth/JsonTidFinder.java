package com.example.sessionauth;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Iterator;
import java.util.Map;

/**
 * Finds a {@code tId} field in a JSON body.
 *
 * <p>Objects and arrays are walked in document order. A string value whose text starts with
 * '{' or '[' (after trimming) is parsed and searched again, which is how a payload
 * wrapped as a string is handled. The wrapper field name is not fixed. A field named {@code tId}
 * is the identifier: a non-empty string is returned as that string, and a number is returned in
 * plain decimal form. The field name is case-sensitive. An empty or unreadable {@code tId} rejects
 * the body even when another {@code tId} appears later.
 */
final class JsonTidFinder {
    static final String TID_FIELD = "tId";
    static final int MAX_SEARCH_DEPTH = 32;

    private static final ObjectMapper JSON = new ObjectMapper();

    static {
        JSON.getFactory().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    }

    private JsonTidFinder() {
    }

    static String findTid(byte[] body, String characterEncoding) {
        if (body == null || body.length == 0) {
            return null;
        }
        final JsonNode root;
        try {
            root = readTree(body, characterEncoding);
        } catch (IOException ex) {
            return null;
        }
        Search search = search(root, 0);
        if (search.rejected) {
            return null;
        }
        return search.tid;
    }

    private static JsonNode readTree(byte[] body, String characterEncoding) throws IOException {
        if (characterEncoding == null || isUtf8(characterEncoding)) {
            try (JsonParser parser = JSON.createParser(body)) {
                return readOneValue(parser);
            }
        }
        Charset charset;
        try {
            charset = Charset.forName(characterEncoding);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException ex) {
            throw new IOException("unsupported character encoding");
        }
        String text = new String(body, charset);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        try (JsonParser parser = JSON.createParser(text)) {
            return readOneValue(parser);
        }
    }

    private static JsonNode readOneValue(JsonParser parser) throws IOException {
        JsonNode tree = JSON.readTree(parser);
        if (tree == null || parser.nextToken() != null) {
            throw new IOException("invalid JSON");
        }
        return tree;
    }

    private static boolean isUtf8(String encoding) {
        return StandardCharsets.UTF_8.name().equalsIgnoreCase(encoding)
                || "UTF8".equalsIgnoreCase(encoding);
    }

    private static Search search(JsonNode node, int depth) {
        if (node == null || node.isNull() || node.isMissingNode() || depth > MAX_SEARCH_DEPTH) {
            return Search.miss();
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (TID_FIELD.equals(field.getKey())) {
                    return fromTidValue(field.getValue(), depth);
                }
                Search child = search(field.getValue(), depth + 1);
                if (child.rejected || child.tid != null) {
                    return child;
                }
            }
            return Search.miss();
        }
        if (node.isArray()) {
            for (JsonNode child : node) {
                Search result = search(child, depth + 1);
                if (result.rejected || result.tid != null) {
                    return result;
                }
            }
            return Search.miss();
        }
        if (node.isTextual()) {
            return searchEmbedded(node.asText(), depth);
        }
        return Search.miss();
    }

    private static Search fromTidValue(JsonNode value, int depth) {
        if (value == null || value.isNull()) {
            return Search.rejected();
        }
        if (value.isTextual()) {
            String text = value.asText();
            if (text == null || text.isBlank()) {
                return Search.rejected();
            }
            return Search.found(text.strip());
        }
        if (value.isNumber()) {
            return renderNumber(value);
        }
        if (value.isContainerNode()) {
            Search nested = search(value, depth + 1);
            if (nested.tid != null || nested.rejected) {
                return nested;
            }
            return Search.rejected();
        }
        return Search.rejected();
    }

    private static Search renderNumber(JsonNode value) {
        try {
            if (value.isIntegralNumber()) {
                return Search.found(value.bigIntegerValue().toString());
            }
            BigDecimal decimal = value.decimalValue();
            String rendered = decimal.stripTrailingZeros().toPlainString();
            if (rendered.isEmpty()) {
                return Search.rejected();
            }
            return Search.found(rendered);
        } catch (RuntimeException ex) {
            return Search.rejected();
        }
    }

    private static Search searchEmbedded(String text, int depth) {
        if (text == null) {
            return Search.miss();
        }
        String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return Search.miss();
        }
        char first = trimmed.charAt(0);
        if (first != '{' && first != '[') {
            return Search.miss();
        }
        if (depth >= MAX_SEARCH_DEPTH) {
            return Search.miss();
        }
        final JsonNode parsed;
        try (JsonParser parser = JSON.createParser(trimmed)) {
            parsed = readOneValue(parser);
        } catch (IOException ex) {
            return Search.miss();
        }
        return search(parsed, depth + 1);
    }

    private static final class Search {
        private final String tid;
        private final boolean rejected;

        private Search(String tid, boolean rejected) {
            this.tid = tid;
            this.rejected = rejected;
        }

        private static Search found(String tid) {
            return new Search(tid, false);
        }

        private static Search rejected() {
            return new Search(null, true);
        }

        private static Search miss() {
            return new Search(null, false);
        }
    }
}
