package com.yueyou.tcpprobe.domain;

public record ProbeResult(Outcome outcome, String connectedIp, double durationMs,
                          Double connectMs, String errorCode, String errorMessage) {
    public Boolean reachable() {
        return outcome == Outcome.INTERNAL_ERROR ? null : outcome == Outcome.REACHABLE;
    }
}
