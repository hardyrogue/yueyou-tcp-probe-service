package com.yueyou.tcpprobe.probe;

import java.io.IOException;
import java.net.InetAddress;

@FunctionalInterface
public interface SocketConnector extends AutoCloseable {
    void connect(InetAddress address, int port, int timeoutMs) throws IOException;
    @Override default void close() {}
}
