package com.yueyou.tcpprobe.tools;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Small offline delivery tools; neither starts a Spring context nor opens the database. */
public final class LocalTools {
    private LocalTools() {}

    public static void demoServer(int port) throws IOException {
        try(var server=new ServerSocket(port)) {
            System.out.println("Demo TCP target listening on port " + port);
            while(!Thread.currentThread().isInterrupted()) {
                try(var connection=server.accept()) { /* Accept and close, no application protocol. */ }
            }
        }
    }

    public static boolean healthy(String endpoint) {
        try {
            var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
            var request=HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(2)).GET().build();
            return client.send(request,HttpResponse.BodyHandlers.discarding()).statusCode()==200;
        } catch(InterruptedException ex) { Thread.currentThread().interrupt(); return false; }
        catch(IOException | IllegalArgumentException ex) { return false; }
    }
}
