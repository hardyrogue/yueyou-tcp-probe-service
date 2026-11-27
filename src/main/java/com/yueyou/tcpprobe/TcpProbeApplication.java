package com.yueyou.tcpprobe;

import com.yueyou.tcpprobe.config.ProbeProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import com.yueyou.tcpprobe.tools.LocalTools;
import java.io.IOException;

@SpringBootApplication
@EnableConfigurationProperties(ProbeProperties.class)
public class TcpProbeApplication {
    public static void main(String[] args) throws IOException {
        if (args.length>0 && args[0].equals("--demo-tcp")) {
            LocalTools.demoServer(args.length>1?Integer.parseInt(args[1]):9001); return;
        }
        if (args.length==2 && args[0].equals("--check-health")) {
            System.exit(LocalTools.healthy(args[1])?0:1); return;
        }
        SpringApplication.run(TcpProbeApplication.class, args);
    }
}
