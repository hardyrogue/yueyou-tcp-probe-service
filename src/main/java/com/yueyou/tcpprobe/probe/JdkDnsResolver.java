package com.yueyou.tcpprobe.probe;

import com.yueyou.tcpprobe.config.ProbeProperties;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.InetAddress;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import java.net.UnknownHostException;
import java.util.concurrent.Future;

@Component
public class JdkDnsResolver implements DnsResolver {
    private final ThreadPoolExecutor executor;
    private final LongSupplier nanoTime;
    private final Lookup lookup;

    @Autowired
    public JdkDnsResolver(ProbeProperties properties, LongSupplier nanoTime) {
        this(properties,nanoTime,InetAddress::getAllByName);
    }

    JdkDnsResolver(ProbeProperties properties,LongSupplier nanoTime,Lookup lookup) {
        this.lookup=lookup;
        this.nanoTime = nanoTime;
        var sequence = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(properties.dnsThreads(), properties.dnsThreads(),
                0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(properties.dnsQueueCapacity()), runnable -> {
                    var thread = new Thread(runnable, "probe-dns-" + sequence.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Override
    public InetAddress[] resolve(String host, long deadlineNanos) throws IOException, TimeoutException, InterruptedException {
        var future = new FutureTask<>(() -> lookup.resolve(host));
        long remaining = deadlineNanos - nanoTime.getAsLong();
        if (remaining <= 0) throw new TimeoutException();
        executor.execute(future);
        try {
            remaining = deadlineNanos - nanoTime.getAsLong();
            if (remaining <= 0) throw new TimeoutException();
            return future.get(remaining, TimeUnit.NANOSECONDS);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof IOException io) throw io;
            throw new IllegalStateException("DNS resolver failed", ex.getCause());
        } finally {
            future.cancel(true);
            executor.remove(future);
        }
    }

    @Override @PreDestroy
    public void close() {
        // These daemon threads never access the embedded database.
        for (Runnable task:executor.shutdownNow()) if (task instanceof Future<?> pending) pending.cancel(true);
    }

    int queuedLookups() { return executor.getQueue().size(); }

    @FunctionalInterface
    interface Lookup { InetAddress[] resolve(String host) throws UnknownHostException; }
}
