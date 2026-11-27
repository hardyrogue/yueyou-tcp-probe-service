package com.yueyou.tcpprobe.probe;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

@Component
public class JdkSocketConnector implements SocketConnector {
    private final Set<Socket> active = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closing = new AtomicBoolean();

    @Override
    public void connect(InetAddress address, int port, int timeoutMs) throws IOException {
        if (timeoutMs <= 0) throw new IllegalArgumentException("connect timeout must be positive");
        try (var socket = new Socket()) {
            active.add(socket);
            try {
                if (closing.get()) throw new InterruptedIOException("probe service is stopping");
                socket.connect(new InetSocketAddress(address, port), timeoutMs);
            } finally { active.remove(socket); }
        }
    }

    @Override @PreDestroy
    public void close() {
        closing.set(true);
        for (Socket socket : active) {
            try { socket.close(); } catch (IOException ignored) { /* Original operation reports its own outcome. */ }
        }
    }
}
