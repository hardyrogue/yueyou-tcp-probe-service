package com.yueyou.tcpprobe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Independent executable-Jar HTTP + real TCP acceptance, run by Maven Failsafe after packaging. */
class DeliveryAcceptanceIT {
    @TempDir Path directory;
    private final ObjectMapper json=new ObjectMapper();
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final Path jar=Path.of("target/tcp-probe-service.jar").toAbsolutePath();
    private final String javaExecutable=Path.of(System.getProperty("java.home"),"bin","java").toString();

    @Test
    void packagedServiceSupportsRealTcpRateLimitAndPersistentRestart() throws Exception {
        int port;
        try(var reservation=new ServerSocket(0)) { port=reservation.getLocalPort(); }
        String base="http://127.0.0.1:"+port;
        try(var target=new ServerSocket(0,128,InetAddress.getByName("127.0.0.1"))) {
            var acceptor=new Thread(() -> {
                while(!target.isClosed()) {
                    try(var ignored=target.accept()) { }
                    catch(IOException ex) { if(!target.isClosed()) throw new java.io.UncheckedIOException(ex); }
                }
            },"acceptance-tcp-target");
            acceptor.setDaemon(true); acceptor.start();
            Process app=start(port,"first.log");
            String firstId;
            try {
                ready(app,base);
                var accepted=post(base,1,target.getLocalPort()); assertThat(accepted.statusCode()).isEqualTo(202);
                firstId=json.readTree(accepted.body()).path("task_id").asText();
                JsonNode first=complete(base,firstId);
                assertThat(first.path("reachable_count").asInt()).isEqualTo(1);
                assertThat(first.at("/results/0/connected_ip").asText()).isEqualTo("127.0.0.1");
                var batch=post(base,99,target.getLocalPort()); assertThat(batch.statusCode()).isEqualTo(202);
                complete(base,json.readTree(batch.body()).path("task_id").asText());
                var rejected=post(base,1,target.getLocalPort());
                assertThat(rejected.statusCode()).isEqualTo(429); assertThat(rejected.headers().firstValue("Retry-After")).isPresent();
                var check=new ProcessBuilder(javaExecutable,"-jar",jar.toString(),"--check-health",base+"/health")
                        .redirectErrorStream(true).redirectOutput(directory.resolve("check.log").toFile()).start();
                try { assertThat(check.waitFor(10,TimeUnit.SECONDS)).isTrue(); assertThat(check.exitValue()).isZero(); }
                finally { stop(check); }
            } finally { stop(app); }
            // Seed an interrupted persisted task; the next real Jar process must recover and actually connect.
            UUID interrupted=seedInterrupted(target.getLocalPort());
            app=start(port,"second.log");
            try {
                ready(app,base);
                assertThat(complete(base,firstId).path("completed_count").asInt()).isEqualTo(1);
                JsonNode resumed=complete(base,interrupted.toString());
                assertThat(resumed.path("recovery_count").asInt()).isEqualTo(1);
                assertThat(resumed.path("reachable_count").asInt()).isEqualTo(2);
                assertThat(Files.readString(directory.resolve("second.log"))).contains("event=task_recovered task_id="+interrupted);
            } finally { stop(app); }
            assertThat(Files.readString(directory.resolve("first.log"))).contains("event=task_created","event=target_completed",firstId);
        }
    }

    @Test
    void invalidConfigurationFailsTheActualExecutable() throws Exception {
        var process=launch(directory.resolve("invalid.log"),"--server.port=0","--probe.rate-capacity=1");
        try {
            assertThat(process.waitFor(30,TimeUnit.SECONDS)).isTrue(); assertThat(process.exitValue()).isNotZero();
            assertThat(Files.readString(directory.resolve("invalid.log"))).contains("must be consistent");
        } finally { stop(process); }
    }

    private Process start(int port,String log) throws IOException {
        return launch(directory.resolve(log),"--server.port="+port,"--probe.rate-refill-per-second=0.001");
    }
    private Process launch(Path log,String... args) throws IOException {
        assertThat(jar).isRegularFile();
        var command=new ArrayList<>(java.util.List.of(javaExecutable,"-Xmx192m","-Dfile.encoding=UTF-8","-jar",jar.toString()));
        Collections.addAll(command,args);
        var builder=new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().put("DB_FILE",directory.resolve("probe").toString());
        return builder.start();
    }
    private void ready(Process process,String base) {
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            assertThat(process.isAlive()).withFailMessage("Jar exited; inspect logs in %s",directory).isTrue();
            try { return get(base+"/health").statusCode()==200; } catch(IOException ex) { return false; }
        });
    }
    private HttpResponse<String> post(String base,int count,int port) throws Exception {
        String body=json.writeValueAsString(Map.of("targets",Collections.nCopies(count,Map.of("host","127.0.0.1","port",port))));
        return client.send(HttpRequest.newBuilder(URI.create(base+"/v1/probe-tasks")).timeout(Duration.ofSeconds(5))
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
    }
    private HttpResponse<String> get(String url) throws IOException,InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).GET().build(),HttpResponse.BodyHandlers.ofString());
    }
    private JsonNode complete(String base,String id) throws Exception {
        await().atMost(Duration.ofSeconds(20)).until(() -> json.readTree(get(base+"/v1/probe-tasks/"+id).body()).path("finished_at").isTextual());
        return json.readTree(get(base+"/v1/probe-tasks/"+id).body());
    }
    private UUID seedInterrupted(int port) throws Exception {
        UUID id=UUID.randomUUID();
        try(var connection=DriverManager.getConnection("jdbc:h2:file:"+directory.resolve("probe")+";WRITE_DELAY=0","sa","")) {
            try(var task=connection.prepareStatement("INSERT INTO probe_task(id,status,timeout_ms,total_count,created_at,started_at) VALUES(?,'running',3000,2,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)")) {
                task.setObject(1,id); task.executeUpdate();
            }
            try(var row=connection.prepareStatement("INSERT INTO probe_target(id,task_id,position,host,port,status,started_at) VALUES(?,?,?,'127.0.0.1',?,?,?)")) {
                for(int i=0;i<2;i++) {
                    row.setObject(1,UUID.randomUUID()); row.setObject(2,id); row.setInt(3,i); row.setInt(4,port);
                    row.setString(5,i==0?"running":"pending"); row.setObject(6,i==0?java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC):null); row.executeUpdate();
                }
            }
        }
        return id;
    }
    private void stop(Process process) throws InterruptedException {
        if(process.isAlive()) { process.destroy(); if(!process.waitFor(10,TimeUnit.SECONDS)) { process.destroyForcibly(); assertThat(process.waitFor(10,TimeUnit.SECONDS)).isTrue(); } }
    }
}
