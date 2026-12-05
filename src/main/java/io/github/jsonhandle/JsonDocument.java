package io.github.jsonhandle;

import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class JsonDocument {
    static final int MAX_INPUT_LENGTH = 512 * 1024;
    private static final int MAX_NESTING = 128;
    private static final Pattern ERROR_LOCATION = Pattern.compile(" at line (\\d+) column (\\d+) path ");
    private static final String STRICT_SYNTAX_ERROR = "Use JsonReader.setStrictness";

    static final class ParseError extends IOException {
        private final int offset;

        private ParseError(String reason, String input, int offset, IOException cause) {
            super(describe(reason, input, offset), cause);
            this.offset = offset;
        }

        int offset() {
            return offset;
        }

        private static String describe(String reason, String input, int offset) {
            int line = 1;
            int lineStart = 0;
            for (int index = 0; index < offset; index++) {
                if (input.charAt(index) == '\n') {
                    line++;
                    lineStart = index + 1;
                }
            }
            return "Line " + line + ", column " + (offset - lineStart + 1) + " · " + reason;
        }
    }

    enum Kind { OBJECT, ARRAY, STRING, NUMBER, BOOLEAN, NULL }

    // Ordered entries preserve repeated object names, and scalar tokens preserve numeric precision and spelling.
    static final class Entry {
        final String name;
        final Value value;

        final boolean arrayItem;

        Entry(String name, Value value, boolean arrayItem) {
            this.name = name;
            this.value = value;
            this.arrayItem = arrayItem;
        }

        boolean hasKey() {
            return name != null && !arrayItem;
        }
    }

    record Value(Kind kind, String token, List<Entry> children) {
        String summary() {
            return switch (kind) {
                case OBJECT -> "{" + children.size() + "}";
                case ARRAY -> "[" + children.size() + "]";
                case STRING, NUMBER, BOOLEAN, NULL -> token.length() <= 180 ? token : token.substring(0, 180) + "…";
            };
        }
    }

    static Value parse(String input) throws IOException {
        if (input.length() > MAX_INPUT_LENGTH) {
            throw new IOException("JSON exceeds the 524,288-character limit.");
        }
        try (var reader = new JsonReader(new StringReader(input))) {
            reader.setStrictness(Strictness.STRICT);
            // The formatter and tree handling also traverse nested values, so bound recursive depth at the input.
            reader.setNestingLimit(MAX_NESTING);
            Value value;
            try {
                value = readValue(reader);
            } catch (IOException error) {
                throw locateError(input, error, false);
            }
            JsonToken trailingToken;
            try {
                trailingToken = reader.peek();
            } catch (IOException error) {
                throw locateError(input, error, true);
            }
            if (trailingToken != JsonToken.END_DOCUMENT) {
                throw new IOException("Expected a single JSON value at " + reader.getPath());
            }
            return value;
        }
    }

    private static IOException locateError(String input, IOException error, boolean afterRoot) {
        String message = error.getMessage();
        if (message == null) {
            return error;
        }
        var location = ERROR_LOCATION.matcher(message);
        if (!location.find()) {
            return error;
        }
        String reason = message.substring(0, location.start());
        int line = Integer.parseInt(location.group(1));
        int column = Integer.parseInt(location.group(2));
        int lineStart = input.startsWith("\ufeff") ? 1 : 0;
        for (int number = 1; number < line; number++) {
            int newline = input.indexOf('\n', lineStart);
            if (newline < 0) {
                return error;
            }
            lineStart = newline + 1;
        }
        int offset = Math.min(lineStart + column - 1, input.length());

        // Gson reports its reader cursor, which has already consumed some offending tokens.
        if (reason.equals("End of input") || reason.equals("Unterminated string")
            || reason.equals("Unterminated escape sequence")) {
            offset = input.length();
        } else if (reason.startsWith("Unescaped control characters")) {
            while (offset < input.length() && input.charAt(offset) >= 0x20) {
                offset++;
            }
            reason = "Unescaped control character in a string";
        } else if (reason.startsWith("Malformed Unicode escape")) {
            while (offset < input.length() && Character.digit(input.charAt(offset), 16) >= 0) {
                offset++;
            }
            reason = "Invalid Unicode escape";
        } else if (reason.startsWith(STRICT_SYNTAX_ERROR)) {
            int previous = offset - 1;
            if (afterRoot || (offset > lineStart && "/#';=]".indexOf(input.charAt(offset - 1)) >= 0)) {
                offset = Math.max(0, previous);
            } else if (offset > 0 && input.charAt(offset - 1) == ',') {
                // A comma following '[' or another comma was consumed as a missing array value.
                previous--;
                while (previous >= 0 && " \t\r\n".indexOf(input.charAt(previous)) >= 0) {
                    previous--;
                }
                if (previous >= 0 && "[,".indexOf(input.charAt(previous)) >= 0) {
                    offset--;
                }
            }
            reason = afterRoot ? "Unexpected content after the JSON value" : "Unexpected token in JSON";
        } else if (offset > lineStart && (reason.equals("Expected ':'") || reason.equals("Expected name")
            || reason.equals("Unterminated object") || reason.equals("Unterminated array")
            || reason.equals("Unexpected value") || reason.contains("escape") || reason.startsWith("Nesting limit"))) {
            offset--;
        }
        // Keep the highlight on the whole code point when Gson's cursor follows a high surrogate.
        if (offset > 0 && offset < input.length() && Character.isSurrogatePair(input.charAt(offset - 1), input.charAt(offset))) {
            offset--;
        }
        reason = switch (reason) {
            case "End of input" -> "Unexpected end of JSON";
            case "Unterminated object" -> "Expected ',' or '}'";
            case "Unterminated array" -> "Expected ',' or ']'";
            case "Expected name" -> "Expected a quoted property name";
            default -> reason;
        };
        return new ParseError(reason, input, offset, error);
    }

    private static Value readValue(JsonReader reader) throws IOException {
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                var members = new ArrayList<Entry>();
                while (hasNextProperty(reader)) {
                    members.add(new Entry(reader.nextName(), readValue(reader), false));
                }
                reader.endObject();
                yield new Value(Kind.OBJECT, null, members);
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                var items = new ArrayList<Entry>();
                while (reader.hasNext()) {
                    items.add(new Entry(Integer.toString(items.size()), readValue(reader), true));
                }
                reader.endArray();
                yield new Value(Kind.ARRAY, null, items);
            }
            case STRING -> scalar(Kind.STRING, new JsonPrimitive(reader.nextString()).toString());
            case NUMBER -> scalar(Kind.NUMBER, reader.nextString());
            case BOOLEAN -> scalar(Kind.BOOLEAN, Boolean.toString(reader.nextBoolean()));
            case NULL -> {
                reader.nextNull();
                yield scalar(Kind.NULL, "null");
            }
            default -> throw new IOException("Expected a JSON value at " + reader.getPath());
        };
    }

    private static boolean hasNextProperty(JsonReader reader) throws IOException {
        try {
            return reader.hasNext();
        } catch (IOException error) {
            String message = error.getMessage();
            if (message != null && message.startsWith(STRICT_SYNTAX_ERROR)) {
                var location = ERROR_LOCATION.matcher(message);
                if (location.find()) {
                    throw new IOException("Expected name" + message.substring(location.start()), error);
                }
            }
            throw error;
        }
    }

    private static Value scalar(Kind kind, String token) {
        return new Value(kind, token, List.of());
    }

    static String render(Value value, boolean pretty) {
        var text = new StringWriter();
        try (var writer = new JsonWriter(text)) {
            writer.setStrictness(Strictness.STRICT);
            if (pretty) {
                writer.setIndent("  ");
            }
            writeValue(writer, value);
        } catch (IOException error) {
            throw new IllegalStateException("Could not serialize parsed JSON.", error);
        }
        return text.toString();
    }

    private static void writeValue(JsonWriter writer, Value value) throws IOException {
        switch (value.kind()) {
            case OBJECT -> {
                writer.beginObject();
                for (Entry child : value.children()) {
                    writer.name(child.name);
                    writeValue(writer, child.value);
                }
                writer.endObject();
            }
            case ARRAY -> {
                writer.beginArray();
                for (Entry child : value.children()) {
                    writeValue(writer, child.value);
                }
                writer.endArray();
            }
            case STRING, NUMBER, BOOLEAN, NULL -> writer.jsonValue(value.token());
        }
    }
}
