package com.yueyou.tcpprobe.domain;

import java.util.UUID;

public record ClaimedTarget(UUID targetId, UUID taskId, int position, String host, int port, int timeoutMs) {}
