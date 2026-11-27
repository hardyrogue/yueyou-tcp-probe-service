package com.yueyou.tcpprobe.worker;

import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

@Component
public class RuntimeState {
    private final AtomicBoolean accepting = new AtomicBoolean();
    public boolean isAccepting() { return accepting.get(); }
    public void start() { accepting.set(true); }
    public void stop() { accepting.set(false); }
}
