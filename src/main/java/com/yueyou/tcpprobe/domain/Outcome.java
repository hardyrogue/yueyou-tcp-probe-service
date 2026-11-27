package com.yueyou.tcpprobe.domain;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

public enum Outcome {
    REACHABLE, CONNECT_ERROR, TIMEOUT, DNS_ERROR, NETWORK_ERROR, INTERNAL_ERROR;

    @JsonValue
    public String value() { return name().toLowerCase(Locale.ROOT); }

    public static Outcome parse(String value) { return valueOf(value.toUpperCase(Locale.ROOT)); }
}
