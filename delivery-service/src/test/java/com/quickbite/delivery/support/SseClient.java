package com.quickbite.delivery.support;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * A tiny Server-Sent Events client for tests: a background thread reads the response line by line, so a test can wait
 * for events to arrive (Awaitility) and see when the server ends the stream.
 *
 * <p>Spring writes {@code event:name} and {@code data:{json}} (no space after the colon); the helpers trim anyway.
 */
public final class SseClient implements AutoCloseable {

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final CompletableFuture<Integer> status = new CompletableFuture<>();
    private volatile boolean finished;
    private volatile InputStream body;

    public SseClient(String url, String token) {
        Thread thread = new Thread(() -> read(url, token), "test-sse-client");
        thread.setDaemon(true);
        thread.start();
    }

    private void read(String url, String token) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "text/event-stream")
                    .GET()
                    .build();
            HttpResponse<InputStream> response =
                    HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofInputStream());
            body = response.body();
            status.complete(response.statusCode());
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    lines.add(line);
                }
            }
        } catch (IOException e) {
            status.completeExceptionally(e); // no effect when the status is already known
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            status.completeExceptionally(e);
        } finally {
            finished = true;
        }
    }

    /** The HTTP status of the response (waits for the response headers). */
    public int statusCode() throws Exception {
        return status.get(30, TimeUnit.SECONDS);
    }

    /** True once the server has ended the stream (or the connection failed). */
    public boolean isFinished() {
        return finished;
    }

    /** The names of all events received so far, in order. */
    public List<String> eventNames() {
        return lines.stream().filter(line -> line.startsWith("event:")).map(line -> line.substring(6).trim()).toList();
    }

    /** The data of all events received so far, in order. */
    public List<String> dataLines() {
        return lines.stream().filter(line -> line.startsWith("data:")).map(line -> line.substring(5).trim()).toList();
    }

    @Override
    public void close() {
        InputStream stream = body;
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException e) {
                // nothing to do: we are closing anyway
            }
        }
    }
}
