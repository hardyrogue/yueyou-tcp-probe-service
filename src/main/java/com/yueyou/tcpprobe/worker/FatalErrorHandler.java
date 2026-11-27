package com.yueyou.tcpprobe.worker;

@FunctionalInterface
public interface FatalErrorHandler {
    void fail(Throwable cause);
}
