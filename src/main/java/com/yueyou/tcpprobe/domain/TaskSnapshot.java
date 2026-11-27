package com.yueyou.tcpprobe.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TaskSnapshot(UUID taskId, String status, int timeoutMs, int total,
                           long completedCount, long reachableCount, long unreachableCount, long internalErrorCount,
                           int recoveryCount, Instant createdAt, Instant startedAt, Instant finishedAt,
                           ErrorInfo taskError, List<TargetSnapshot> results) {
    public record ErrorInfo(String code, String message) {}
    public record TargetSnapshot(int position, String host, int port, String status, Outcome outcome,
                                 Boolean reachable, String connectedIp, Double durationMs, Double connectMs,
                                 ErrorInfo error, Instant startedAt, Instant finishedAt) {}
}
