package com.yueyou.tcpprobe.limit;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class TokenBucketTest {
    @Test
    void chargesEveryTargetAndCalculatesRefillAndRetryAfter() {
        var clock=new AtomicLong();
        var bucket=new TokenBucket(100,10,clock::get);
        assertThat(bucket.consume(100)).isZero();
        assertThat(bucket.consume(15)).isEqualTo(2);
        clock.set(1_500_000_000L);
        assertThat(bucket.consume(15)).isZero();
        clock.set(100_000_000_000L);
        assertThat(bucket.consume(100)).isZero();
        assertThat(bucket.consume(1)).isEqualTo(1);
    }

    @Test
    void concurrentBatchesCannotOverspend() throws Exception {
        var bucket=new TokenBucket(100,10,() -> 0L);
        var gate=new CountDownLatch(1);
        var pool=Executors.newFixedThreadPool(20);
        try {
            var results=new ArrayList<Future<Long>>();
            for(int i=0;i<20;i++) results.add(pool.submit(() -> { gate.await(); return bucket.consume(10); }));
            gate.countDown();
            int accepted=0;
            for(var result:results) if(result.get(5,TimeUnit.SECONDS)==0) accepted++;
            assertThat(accepted).isEqualTo(10);
        } finally { pool.shutdownNow(); }
    }

    @Test
    void refundNeverExceedsCapacity() {
        var bucket=new TokenBucket(100,10,() -> 0L);
        bucket.consume(10); bucket.refund(10); bucket.refund(10);
        assertThat(bucket.consume(100)).isZero();
        assertThat(bucket.consume(1)).isPositive();
    }
}
