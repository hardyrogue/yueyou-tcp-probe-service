package com.yueyou.tcpprobe.probe;

import java.io.IOException;
import java.net.InetAddress;
import java.util.concurrent.TimeoutException;

@FunctionalInterface
public interface DnsResolver extends AutoCloseable {
    InetAddress[] resolve(String host, long deadlineNanos) throws IOException, TimeoutException, InterruptedException;
    @Override default void close() {}
}
