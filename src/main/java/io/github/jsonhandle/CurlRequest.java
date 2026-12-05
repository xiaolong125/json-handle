package io.github.jsonhandle;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

final class CurlRequest {
    private static final int MAX_BODY_BYTES = JsonDocument.MAX_INPUT_LENGTH * 4;
    private static final int STATUS_LENGTH = 4; // Newline and the three-digit HTTP status.

    record Response(int status, String text, boolean formatted) {}

    private final List<String> arguments;
    private final AtomicReference<Process> activeProcess = new AtomicReference<>();

    CurlRequest(List<String> arguments) {
        this.arguments = List.copyOf(arguments);
    }

    Response send() throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of(
            "curl", "--disable", "--silent", "--globoff",
            "--proto", "=http,https", "--proto-redir", "=http,https",
            "--max-time", "30", "--max-redirs", "10", "--max-filesize", Integer.toString(MAX_BODY_BYTES),
            "--output", "-", "--write-out", "\n%{http_code}"));
        command.addAll(arguments);

        Process process;
        try {
            process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException error) {
            throw new IOException("Could not start cURL. Make sure curl is installed and on the IDE's PATH.");
        }
        activeProcess.set(process);
        try (var output = process.getInputStream()) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
            process.getOutputStream().close();
            byte[] bytes = output.readNBytes(MAX_BODY_BYTES + STATUS_LENGTH + 1);
            if (bytes.length > MAX_BODY_BYTES + STATUS_LENGTH) {
                throw responseTooLarge();
            }
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                throw requestFailed(exitCode);
            }
            return readResponse(bytes);
        } finally {
            activeProcess.compareAndSet(process, null);
            process.destroyForcibly();
        }
    }

    void cancel() {
        Process process = activeProcess.get();
        if (process != null) {
            process.destroyForcibly();
        }
    }

    private static Response readResponse(byte[] bytes) throws IOException {
        int bodyLength = bytes.length - STATUS_LENGTH;
        if (bodyLength < 0 || bytes[bodyLength] != '\n') {
            throw new IOException("No HTTP status received.");
        }
        int status;
        try {
            status = Integer.parseInt(new String(bytes, bodyLength + 1, 3, StandardCharsets.US_ASCII));
        } catch (NumberFormatException error) {
            throw new IOException("No HTTP status received.");
        }
        if (status < 200 || status >= 300) {
            throw new IOException("HTTP " + status + ". The request did not succeed.");
        }
        if (bodyLength == 0) {
            throw new IOException("HTTP " + status + ". The response body is empty.");
        }
        String body;
        try {
            body = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, bodyLength)).toString();
        } catch (CharacterCodingException error) {
            throw new IOException("HTTP " + status + ". The response body is not valid UTF-8 JSON.");
        }
        if (body.length() > JsonDocument.MAX_INPUT_LENGTH) {
            throw responseTooLarge();
        }
        JsonDocument.Value json;
        try {
            json = JsonDocument.parse(body);
        } catch (IOException error) {
            throw new IOException("HTTP " + status + ". The response body is not valid JSON for this editor.");
        }
        String formatted = JsonDocument.render(json, true);
        if (formatted.length() > JsonDocument.MAX_INPUT_LENGTH) {
            return new Response(status, body, false);
        }
        return new Response(status, formatted, true);
    }

    private static IOException requestFailed(int exitCode) {
        return switch (exitCode) {
            case 3 -> new IOException("The request URL is invalid.");
            case 5, 6 -> new IOException("Could not resolve the proxy or server hostname.");
            case 7 -> new IOException("Could not connect to the server.");
            case 28 -> new IOException("The request timed out.");
            case 35, 60 -> new IOException("The TLS connection could not be established.");
            case 47 -> new IOException("The response exceeded the redirect limit.");
            case 63 -> responseTooLarge();
            default -> new IOException("cURL failed with exit code " + exitCode + ".");
        };
    }

    private static IOException responseTooLarge() {
        return new IOException("The response exceeds the JSON editor's 524,288-character limit.");
    }
}
