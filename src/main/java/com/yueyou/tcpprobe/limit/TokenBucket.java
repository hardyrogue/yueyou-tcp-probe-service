package com.yueyou.tcpprobe.limit;

import java.util.function.LongSupplier;

/** In-process global quota. A batch costs its number of targets, not one HTTP request. */
public class TokenBucket {
    private final int capacity;
    private final double refillPerSecond;
    private final LongSupplier nanoTime;
    private double tokens;
    private long lastRefill;

    public TokenBucket(int capacity,double refillPerSecond,LongSupplier nanoTime) {
        if (capacity<1 || !Double.isFinite(refillPerSecond) || refillPerSecond<=0) throw new IllegalArgumentException("Invalid token bucket");
        this.capacity=capacity; this.refillPerSecond=refillPerSecond; this.nanoTime=nanoTime;
        tokens=capacity; lastRefill=nanoTime.getAsLong();
    }

    /** Returns 0 if consumed, otherwise the positive Retry-After seconds. */
    public synchronized long consume(int cost) {
        if (cost<1 || cost>capacity) throw new IllegalArgumentException("Invalid token cost");
        refill();
        if (tokens >= cost) { tokens-=cost; return 0; }
        return Math.max(1,(long)Math.ceil((cost-tokens)/refillPerSecond));
    }

    public synchronized void refund(int cost) { refill(); tokens=Math.min(capacity,tokens+cost); }

    private void refill() {
        long now=nanoTime.getAsLong();
        tokens=Math.min(capacity,tokens+Math.max(0,now-lastRefill)/1_000_000_000.0*refillPerSecond);
        lastRefill=now;
    }
}
