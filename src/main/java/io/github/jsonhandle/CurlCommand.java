package io.github.jsonhandle;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CurlCommand {
    private static final Set<String> SWITCHES = Set.of("--compressed", "--get", "--location", "--insecure");
    private static final Set<String> OUTPUT_SWITCHES = Set.of("--silent", "--show-error", "--fail", "--fail-with-body");
    private static final Set<String> WITH_VALUE = Set.of(
        "--url", "--request", "--header", "--cookie", "--user-agent", "--referer", "--user", "--data",
        "--data-ascii", "--data-binary", "--data-raw", "--data-urlencode", "--json");
    private static final Pattern SHELL_TOKEN = Pattern.compile(
        "\\G(?:(?<space>\\s+)|\\\\(?<newline>\\r?\\n)|\\\\(?<escaped>[^\\r\\n])"
            + "|\\$'(?<ansi>(?:[^'\\\\]|\\\\.)*+)'|'(?<single>[^']*)'"
            + "|\"(?<quoted>(?:[^\"\\\\]|\\\\.)*+)\"|(?<bare>[^\\s'\"\\\\|&;<>`()]++))",
        Pattern.DOTALL);
    private static final Pattern DOUBLE_QUOTE_ESCAPE = Pattern.compile("\\\\(?:\\r?\\n|([\"\\\\$`]))");
    private static final Pattern ANSI_ESCAPE = Pattern.compile("\\\\(?:u([0-9a-fA-F]{4})|(.))", Pattern.DOTALL);
    private static final Pattern URL_BRACKET_ESCAPE = Pattern.compile("\\\\([\\[\\]{}])");

    static List<String> requestArguments(String command) {
        var words = split(command);
        if (words.isEmpty() || !Set.of("curl", "curl.exe", "/usr/bin/curl").contains(words.getFirst())) {
            throw new IllegalArgumentException("Paste a cURL command starting with curl.");
        }

        var arguments = new ArrayList<String>();
        String url = null;
        for (int index = 1; index < words.size(); index++) {
            String word = words.get(index);
            if (!word.startsWith("-")) {
                url = requestUrl(url, word);
                continue;
            }

            String option = word;
            String value = null;
            if (word.startsWith("--")) {
                int equals = word.indexOf('=');
                if (equals >= 0) {
                    option = word.substring(0, equals);
                    value = word.substring(equals + 1);
                }
            } else if (word.length() >= 2) {
                option = shortOption(word.substring(0, 2));
                if (word.length() > 2) {
                    value = word.substring(2);
                }
            }

            if (value == null && SWITCHES.contains(option)) {
                arguments.add(option);
                continue;
            }
            if (value == null && OUTPUT_SWITCHES.contains(option)) {
                continue;
            }
            if (!WITH_VALUE.contains(option)) {
                throw new IllegalArgumentException("Unsupported cURL option. Use request options such as -X, -H, or --data-raw.");
            }
            if (value == null) {
                if (++index == words.size()) {
                    throw new IllegalArgumentException("Missing value for " + option + ".");
                }
                value = words.get(index);
            }
            if (option.equals("--url")) {
                url = requestUrl(url, value);
            } else {
                checkLiteralValue(option, value);
                arguments.add(option);
                arguments.add(value);
            }
        }
        if (url == null) {
            throw new IllegalArgumentException("Enter one HTTP or HTTPS URL.");
        }
        arguments.add("--url");
        arguments.add(url);
        return arguments;
    }

    private static String shortOption(String option) {
        return switch (option) {
            case "-X" -> "--request";
            case "-H" -> "--header";
            case "-b" -> "--cookie";
            case "-A" -> "--user-agent";
            case "-e" -> "--referer";
            case "-u" -> "--user";
            case "-d" -> "--data";
            case "-G" -> "--get";
            case "-L" -> "--location";
            case "-k" -> "--insecure";
            case "-s" -> "--silent";
            case "-S" -> "--show-error";
            case "-f" -> "--fail";
            default -> option;
        };
    }

    private static String requestUrl(String previous, String value) {
        if (previous != null) {
            throw new IllegalArgumentException("Send one URL at a time.");
        }
        // Chrome escapes URL glob characters even inside single quotes.
        String url = URL_BRACKET_ESCAPE.matcher(value).replaceAll("$1");
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw new IllegalArgumentException("Enter one HTTP or HTTPS URL.");
        }
        return url;
    }

    private static void checkLiteralValue(String option, String value) {
        if (option.equals("--user") && !value.contains(":")) {
            throw new IllegalArgumentException("Enter credentials as user:password for --user.");
        }
        boolean readsFile = switch (option) {
            case "--header", "--data", "--data-ascii", "--data-binary", "--json" -> value.startsWith("@");
            case "--cookie" -> !value.contains("=");
            case "--data-urlencode" -> value.contains("@") && !value.contains("=");
            default -> false;
        };
        if (readsFile) {
            throw new IllegalArgumentException("Use an inline value for " + option + ".");
        }
    }

    private static List<String> split(String command) {
        var words = new ArrayList<String>();
        var word = new StringBuilder();
        var token = SHELL_TOKEN.matcher(command);
        boolean started = false;
        int end = 0;
        while (token.find()) {
            end = token.end();
            if (token.group("newline") != null) {
                continue;
            }
            if (token.group("space") != null) {
                if (started) {
                    words.add(word.toString());
                    word.setLength(0);
                    started = false;
                }
                continue;
            }
            started = true;
            if (token.group("ansi") != null) {
                word.append(ANSI_ESCAPE.matcher(token.group("ansi")).replaceAll(
                    escape -> Matcher.quoteReplacement(ansiCharacter(escape.group(1), escape.group(2)))));
            } else if (token.group("quoted") != null) {
                word.append(DOUBLE_QUOTE_ESCAPE.matcher(token.group("quoted")).replaceAll(escape ->
                    escape.group(1) == null ? "" : Matcher.quoteReplacement(escape.group(1))));
            } else if (token.group("single") != null) {
                word.append(token.group("single"));
            } else if (token.group("escaped") != null) {
                word.append(token.group("escaped"));
            } else {
                word.append(token.group("bare"));
            }
        }
        if (end != command.length()) {
            throw new IllegalArgumentException("Check the cURL quoting and paste a single command.");
        }
        if (started) {
            words.add(word.toString());
        }
        if (words.stream().anyMatch(value -> value.indexOf('\0') >= 0)) {
            throw new IllegalArgumentException("cURL arguments cannot contain a null character.");
        }
        return words;
    }

    private static String ansiCharacter(String unicode, String escape) {
        if (unicode != null) {
            return Character.toString(Integer.parseInt(unicode, 16));
        }
        return switch (escape) {
            case "n" -> "\n";
            case "r" -> "\r";
            case "t" -> "\t";
            case "b" -> "\b";
            case "f" -> "\f";
            case "'", "\"", "\\", "?" -> escape;
            default -> throw new IllegalArgumentException("Unsupported escape in a cURL argument.");
        };
    }
}
