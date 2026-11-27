package com.yueyou.tcpprobe.worker;

import com.yueyou.tcpprobe.config.ProbeProperties;
import com.yueyou.tcpprobe.domain.ClaimedTarget;
import com.yueyou.tcpprobe.domain.Outcome;
import com.yueyou.tcpprobe.domain.ProbeResult;
import com.yueyou.tcpprobe.probe.SocketConnector;
import com.yueyou.tcpprobe.probe.TcpProbe;
import com.yueyou.tcpprobe.repository.ProbeTaskRepository;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

@Component
public class ProbeWorker implements SmartLifecycle {
    private static final Logger log=LoggerFactory.getLogger(ProbeWorker.class);
    private final ProbeTaskRepository repository;
    private final TcpProbe probe;
    private final SocketConnector connector;
    private final ProbeProperties properties;
    private final RuntimeState state;
    private final FatalErrorHandler fatal;
    private final ReentrantLock signalLock=new ReentrantLock();
    private final Condition work=signalLock.newCondition();
    private volatile boolean running;
    private ThreadPoolExecutor executor;
    private final AtomicBoolean fatalTriggered=new AtomicBoolean();

    public ProbeWorker(ProbeTaskRepository repository,TcpProbe probe,SocketConnector connector,
                       ProbeProperties properties,RuntimeState state,FatalErrorHandler fatal) {
        this.repository=repository; this.probe=probe; this.connector=connector;
        this.properties=properties; this.state=state; this.fatal=fatal;
    }

    @Override
    public void start() {
        int recovered=repository.recover();
        var sequence=new AtomicInteger();
        executor=new ThreadPoolExecutor(properties.concurrency(),properties.concurrency(),0,TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(properties.concurrency()),r -> new Thread(r,"probe-worker-"+sequence.incrementAndGet()),
                new ThreadPoolExecutor.AbortPolicy());
        running=true; state.start();
        for (int i=0;i<properties.concurrency();i++) executor.execute(this::consume);
        log.info("event=worker_started concurrency={} recovered_tasks={}",properties.concurrency(),recovered);
    }

    private void consume() {
        while (running) {
            try {
                var candidate=repository.claimNext();
                if (candidate.isEmpty()) { awaitWork(); continue; }
                var target=candidate.get();
                if (!running) { repository.requeue(target); continue; }
                MDC.put("task_id",target.taskId().toString()); MDC.put("target_id",target.targetId().toString());
                log.info("event=target_claimed task_id={} target_id={} position={} host={} port={}",
                        target.taskId(),target.targetId(),target.position(),target.host(),target.port());
                ProbeResult result;
                try { result=probe.probe(target.host(),target.port(),target.timeoutMs()); }
                catch (InterruptedException ex) {
                    repository.requeue(target); Thread.currentThread().interrupt(); return;
                } catch (RuntimeException ex) {
                    log.error("event=target_internal_error task_id={} target_id={}",target.taskId(),target.targetId(),ex);
                    result=new ProbeResult(Outcome.INTERNAL_ERROR,null,0,null,"PROBE_INTERNAL_ERROR","Internal measurement error");
                }
                if (!running) { repository.requeue(target); continue; }
                String terminal=repository.complete(target,result);
                log.info("event=target_completed task_id={} target_id={} outcome={} duration_ms={}",
                        target.taskId(),target.targetId(),result.outcome().value(),result.durationMs());
                if (terminal!=null) log.info("event=task_finished task_id={} status={}",target.taskId(),terminal);
            } catch (InterruptedException ex) { Thread.currentThread().interrupt(); return; }
            catch (RuntimeException ex) {
                state.stop(); running=false; signalWork();
                log.error("event=worker_persistence_failed",ex);
                if (fatalTriggered.compareAndSet(false,true)) fatal.fail(ex);
                return;
            } finally {
                MDC.remove("task_id"); MDC.remove("target_id");
            }
        }
    }

    public void signalWork() {
        signalLock.lock();
        try { work.signalAll(); } finally { signalLock.unlock(); }
    }

    private void awaitWork() throws InterruptedException {
        signalLock.lock();
        try { if (running) work.await(200,TimeUnit.MILLISECONDS); } finally { signalLock.unlock(); }
    }

    @Override
    public void stop() {
        state.stop(); running=false; signalWork();
        if (executor==null) return;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(properties.shutdownGraceSeconds(),TimeUnit.SECONDS)) {
                connector.close();
                if (!executor.awaitTermination(properties.maxTimeoutMs()+3000L,TimeUnit.MILLISECONDS))
                    throw new IllegalStateException("Probe workers did not finish shutdown");
            }
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); connector.close(); }
        log.info("event=worker_stopped");
    }

    @Override public boolean isRunning() { return executor!=null && !executor.isTerminated(); }
    @Override public int getPhase() { return Integer.MAX_VALUE; }
}
