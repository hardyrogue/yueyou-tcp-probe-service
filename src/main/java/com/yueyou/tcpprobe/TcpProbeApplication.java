package com.yueyou.tcpprobe;

import com.yueyou.tcpprobe.config.ProbeProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(ProbeProperties.class)
public class TcpProbeApplication {
    public static void main(String[] args) {
        SpringApplication.run(TcpProbeApplication.class, args);
    }
}
