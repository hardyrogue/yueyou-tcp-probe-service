package com.yueyou.tcpprobe.api.dto;

import com.yueyou.tcpprobe.api.validation.ValidHost;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record ProbeTaskRequest(@NotEmpty @Size(max = 100) List<@NotNull @Valid Target> targets,
                               @Min(100) @Max(10000) Integer timeoutMs) {
    public record Target(@ValidHost String host, @NotNull @Min(1) @Max(65535) Integer port) {}
}
