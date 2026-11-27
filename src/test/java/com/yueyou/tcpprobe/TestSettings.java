package com.yueyou.tcpprobe;

import com.yueyou.tcpprobe.config.ProbeProperties;

public final class TestSettings {
    private TestSettings() {}
    public static ProbeProperties defaults() {
        return new ProbeProperties("./data/test",100,10,3000,10000,1000,100,10,1000,2,20,15);
    }
}
