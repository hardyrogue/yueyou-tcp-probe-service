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

@Component
public class JdkDnsResolver implements DnsResolver {
    private final ThreadPoolExecutor executor;
    private final LongSupplier nanoTime;

    public JdkDnsResolver(ProbeProperties properties, LongSupplier nanoTime) {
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
        var future = new FutureTask<>(() -> InetAddress.getAllByName(host));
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
    public void close() { executor.shutdownNow(); } // These daemon threads never access the embedded database.
}
