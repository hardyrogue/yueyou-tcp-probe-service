package com.yueyou.tcpprobe.probe;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import com.yueyou.tcpprobe.config.ProbeProperties;
import java.net.InetAddress;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

class DnsBoundTest {
    @Test
    void saturationIsBoundedAndCancelledQueueEntriesAreRemoved() throws Exception {
        var properties=new ProbeProperties("test",100,10,3000,10000,1000,100,10,1000,1,1,15);
        var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        var pool=Executors.newFixedThreadPool(2);
        try(var resolver=new JdkDnsResolver(properties,System::nanoTime,host -> {
            entered.countDown();
            boolean done=false;
            while(!done) {
                try { release.await(); done=true; } catch(InterruptedException ignored) { /* Simulate uninterruptible OS lookup. */ }
            }
            return new InetAddress[]{InetAddress.getLoopbackAddress()};
        })) {
            var first=pool.submit(() -> resolver.resolve("busy",System.nanoTime()+TimeUnit.SECONDS.toNanos(10)));
            assertThat(entered.await(3,TimeUnit.SECONDS)).isTrue();
            var second=pool.submit(() -> resolver.resolve("queued",System.nanoTime()+TimeUnit.SECONDS.toNanos(10)));
            await().atMost(Duration.ofSeconds(3)).until(() -> resolver.queuedLookups()==1);
            assertThatThrownBy(() -> resolver.resolve("third",System.nanoTime()+TimeUnit.SECONDS.toNanos(1))).isInstanceOf(RejectedExecutionException.class);
            second.cancel(true);
            await().atMost(Duration.ofSeconds(3)).until(() -> resolver.queuedLookups()==0);
            assertThatThrownBy(() -> resolver.resolve("timeout",System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(30))).isInstanceOf(TimeoutException.class);
            assertThat(resolver.queuedLookups()).isZero();
            release.countDown();
            assertThat(first.get(3,TimeUnit.SECONDS)).hasSize(1);
        } finally { release.countDown(); pool.shutdownNow(); }
    }
}
