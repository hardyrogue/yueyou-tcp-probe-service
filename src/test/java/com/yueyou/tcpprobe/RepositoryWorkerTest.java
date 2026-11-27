package com.yueyou.tcpprobe;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.yueyou.tcpprobe.api.dto.ProbeTaskRequest;
import com.yueyou.tcpprobe.domain.Outcome;
import com.yueyou.tcpprobe.domain.ProbeResult;
import com.yueyou.tcpprobe.probe.SocketConnector;
import com.yueyou.tcpprobe.probe.TcpProbe;
import com.yueyou.tcpprobe.repository.ProbeTaskRepository;
import com.yueyou.tcpprobe.worker.FatalErrorHandler;
import com.yueyou.tcpprobe.worker.ProbeWorker;
import com.yueyou.tcpprobe.worker.RuntimeState;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

class RepositoryWorkerTest {
    @TempDir Path directory;

    @Test
    void simultaneousFinalTargetsCannotLeaveParentRunning() throws Exception {
        try(var fixture=open("final")) {
            UUID id=fixture.repository.create(request(2),3000);
            var first=fixture.repository.claimNext().orElseThrow(); var second=fixture.repository.claimNext().orElseThrow();
            var gate=new CyclicBarrier(2); var pool=Executors.newFixedThreadPool(2);
            try {
                var a=pool.submit(() -> { gate.await(5,TimeUnit.SECONDS); return fixture.repository.complete(first,success()); });
                var b=pool.submit(() -> { gate.await(5,TimeUnit.SECONDS); return fixture.repository.complete(second,success()); });
                a.get(5,TimeUnit.SECONDS); b.get(5,TimeUnit.SECONDS);
                var result=fixture.repository.find(id).orElseThrow();
                assertThat(result.status()).isEqualTo("completed"); assertThat(result.completedCount()).isEqualTo(2);
                assertThatThrownBy(() -> fixture.repository.complete(first,success())).isInstanceOf(IllegalStateException.class);
            } finally { pool.shutdownNow(); }
        }
    }

    @Test
    void constraintFailureRollsBackEntireBatchAndForeignKeysAndPositionsAreEnforced() {
        try(var fixture=open("constraints")) {
            var invalid=new ProbeTaskRequest(List.of(new ProbeTaskRequest.Target("localhost",80),new ProbeTaskRequest.Target("localhost",0)),3000);
            assertThatThrownBy(() -> fixture.repository.create(invalid,3000)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(fixture.jdbc.queryForObject("SELECT COUNT(*) FROM probe_task",Integer.class)).isZero();
            UUID id=fixture.repository.create(request(1),3000);
            assertThatThrownBy(() -> fixture.jdbc.update("INSERT INTO probe_target(id,task_id,position,host,port,status) VALUES(?,?,0,'localhost',80,'pending')",UUID.randomUUID(),id))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> fixture.jdbc.update("INSERT INTO probe_target(id,task_id,position,host,port,status) VALUES(?,?,0,'localhost',80,'pending')",UUID.randomUUID(),UUID.randomUUID()))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void differentBatchesShareExactlyTenExecutionSlots() throws Exception {
        try(var fixture=open("concurrency")) {
            var engine=mock(TcpProbe.class); var active=new AtomicInteger(); var maximum=new AtomicInteger();
            var entered=new CountDownLatch(10); var release=new CountDownLatch(1);
            when(engine.probe(anyString(),anyInt(),anyInt())).thenAnswer(call -> {
                maximum.accumulateAndGet(active.incrementAndGet(),Math::max); entered.countDown();
                try { assertThat(release.await(10,TimeUnit.SECONDS)).isTrue(); return success(); }
                finally { active.decrementAndGet(); }
            });
            var worker=worker(fixture,engine,new RuntimeState(),cause -> { throw new AssertionError(cause); });
            UUID a=fixture.repository.create(request(10),3000), b=fixture.repository.create(request(10),3000);
            worker.start();
            try {
                assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
                assertThat(fixture.jdbc.queryForObject("SELECT COUNT(*) FROM probe_target WHERE status='running'",Integer.class)).isEqualTo(10);
                assertThat(fixture.jdbc.queryForObject("SELECT COUNT(*) FROM probe_target WHERE status='pending'",Integer.class)).isEqualTo(10);
            } finally { release.countDown(); }
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> fixture.repository.outstanding()==0);
                assertThat(maximum.get()).isEqualTo(10);
                assertThat(fixture.repository.find(a).orElseThrow().status()).isEqualTo("completed");
                assertThat(fixture.repository.find(b).orElseThrow().status()).isEqualTo("completed");
            } finally { worker.stop(); }
        }
    }

    @Test
    void reopeningFileKeepsCompletedTargetsAndResumesOnlyInterruptedOnes() throws Exception {
        UUID id;
        try(var first=open("restart")) {
            id=first.repository.create(request(3),3000);
            first.repository.complete(first.repository.claimNext().orElseThrow(),success());
            first.repository.claimNext().orElseThrow(); // Durable running checkpoint at simulated process loss.
        }
        try(var second=open("restart")) {
            var engine=mock(TcpProbe.class);
            when(engine.probe(anyString(),anyInt(),anyInt())).thenReturn(success());
            var worker=worker(second,engine,new RuntimeState(),cause -> { throw new AssertionError(cause); });
            worker.start();
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> second.repository.outstanding()==0);
                var result=second.repository.find(id).orElseThrow();
                assertThat(result.recoveryCount()).isEqualTo(1); assertThat(result.completedCount()).isEqualTo(3);
                verify(engine,never()).probe(anyString(),eq(9000),anyInt());
                verify(engine,times(2)).probe(anyString(),anyInt(),anyInt());
            } finally { worker.stop(); }
        }
    }

    @Test
    void gracefulStopRequeuesInflightTargetBeforeDatabaseCloses() throws Exception {
        try(var fixture=open("stop")) {
            var engine=mock(TcpProbe.class); var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
            when(engine.probe(anyString(),anyInt(),anyInt())).thenAnswer(call -> { entered.countDown(); release.await(5,TimeUnit.SECONDS); return success(); });
            var state=new RuntimeState(); var worker=worker(fixture,engine,state,cause -> { throw new AssertionError(cause); });
            UUID id=fixture.repository.create(request(1),3000); worker.start();
            var stopper=Executors.newSingleThreadExecutor();
            try {
                assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
                var stopping=stopper.submit(() -> { worker.stop(); });
                await().atMost(Duration.ofSeconds(3)).until(() -> !state.isAccepting()); release.countDown();
                stopping.get(5,TimeUnit.SECONDS);
                assertThat(worker.isRunning()).isFalse();
                assertThat(fixture.repository.find(id).orElseThrow().results().get(0).status()).isEqualTo("pending");
                assertThat(fixture.jdbc.queryForObject("SELECT 1",Integer.class)).isEqualTo(1);
            } finally { release.countDown(); worker.stop(); stopper.shutdownNow(); }
        }
    }

    @Test
    void persistenceFailureStopsAdmissionsAndTriggersFatalShutdownOnce() {
        var repository=mock(ProbeTaskRepository.class); var fatal=mock(FatalErrorHandler.class);
        when(repository.claimNext()).thenThrow(new DataAccessResourceFailureException("deliberate database failure"));
        var state=new RuntimeState();
        var worker=new ProbeWorker(repository,mock(TcpProbe.class),mock(SocketConnector.class),TestSettings.defaults(),state,fatal);
        worker.start();
        try {
            await().atMost(Duration.ofSeconds(3)).until(() -> !state.isAccepting());
        } finally { worker.stop(); }
        verify(fatal,times(1)).fail(any());
    }

    private ProbeWorker worker(Fixture fixture,TcpProbe engine,RuntimeState state,FatalErrorHandler fatal) {
        return new ProbeWorker(fixture.repository,engine,mock(SocketConnector.class),TestSettings.defaults(),state,fatal);
    }

    @Test
    void forcedChildJvmLossLeavesARecoverableCommittedCheckpoint() throws Exception {
        Path marker=directory.resolve("checkpoint.txt");
        String url="jdbc:h2:file:"+directory.resolve("crash")+";WRITE_DELAY=0";
        var child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",
                System.getProperty("java.class.path"),CrashCheckpointProcess.class.getName(),url,marker.toString())
                .redirectErrorStream(true).redirectOutput(directory.resolve("crash.log").toFile()).start();
        UUID id;
        try {
            await().atMost(Duration.ofSeconds(15)).until(() -> Files.exists(marker)&&Files.size(marker)==36);
            id=UUID.fromString(Files.readString(marker));
        } finally { child.destroyForcibly(); assertThat(child.waitFor(10,TimeUnit.SECONDS)).isTrue(); }
        try(var fixture=open("crash")) {
            assertThat(fixture.repository.find(id).orElseThrow().status()).isEqualTo("running");
            var engine=mock(TcpProbe.class); when(engine.probe(anyString(),anyInt(),anyInt())).thenReturn(success());
            var worker=worker(fixture,engine,new RuntimeState(),cause -> { throw new AssertionError(cause); });
            worker.start();
            try {
                await().atMost(Duration.ofSeconds(10)).until(() -> fixture.repository.outstanding()==0);
                assertThat(fixture.repository.find(id).orElseThrow().status()).isEqualTo("completed");
                assertThat(fixture.repository.find(id).orElseThrow().recoveryCount()).isEqualTo(1);
            } finally { worker.stop(); }
        }
    }
    private Fixture open(String name) {
        var config=new HikariConfig(); config.setJdbcUrl("jdbc:h2:file:"+directory.resolve(name)+";WRITE_DELAY=0");
        config.setUsername("sa"); config.setPassword(""); config.setMaximumPoolSize(5);
        var source=new HikariDataSource(config);
        Flyway.configure().dataSource(source).load().migrate();
        var jdbc=new JdbcTemplate(source); jdbc.setQueryTimeout(3);
        return new Fixture(source,jdbc,new ProbeTaskRepository(jdbc,new DataSourceTransactionManager(source),Clock.systemUTC()));
    }
    private ProbeTaskRequest request(int count) {
        return new ProbeTaskRequest(IntStream.range(0,count).mapToObj(i -> new ProbeTaskRequest.Target("127.0.0.1",9000+i)).toList(),3000);
    }
    private static ProbeResult success() { return new ProbeResult(Outcome.REACHABLE,"127.0.0.1",1,0.5,null,null); }
    private record Fixture(HikariDataSource source,JdbcTemplate jdbc,ProbeTaskRepository repository) implements AutoCloseable {
        @Override public void close() { source.close(); }
    }
}
