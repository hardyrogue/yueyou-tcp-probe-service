package com.yueyou.tcpprobe.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("probe")
public record ProbeProperties(
        @NotBlank @Pattern(regexp = "[^;\\r\\n]+") String databaseFile,
        @Min(1) @Max(100) int maxBatchSize,
        @Min(1) @Max(100) int concurrency,
        @Min(100) int defaultTimeoutMs,
        @Min(100) @Max(10000) int maxTimeoutMs,
        @Min(1) int perAddressTimeoutMs,
        @Min(1) int rateCapacity,
        @DecimalMin("0.001") double rateRefillPerSecond,
        @Min(1) int maxOutstandingTargets,
        @Min(1) @Max(32) int dnsThreads,
        @Min(1) @Max(1000) int dnsQueueCapacity,
        @Min(1) int shutdownGraceSeconds) {

    @AssertTrue(message = "timeouts, capacity and backlog bounds must be consistent")
    public boolean isConsistent() {
        return defaultTimeoutMs <= maxTimeoutMs && perAddressTimeoutMs <= maxTimeoutMs
                && rateCapacity >= maxBatchSize && maxOutstandingTargets >= maxBatchSize
                && Double.isFinite(rateRefillPerSecond);
    }
}
