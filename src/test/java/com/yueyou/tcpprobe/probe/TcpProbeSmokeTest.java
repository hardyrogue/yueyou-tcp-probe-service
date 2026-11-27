package com.yueyou.tcpprobe.probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.yueyou.tcpprobe.TestSettings;
import com.yueyou.tcpprobe.domain.Outcome;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import org.junit.jupiter.api.Test;

class TcpProbeSmokeTest {
    @Test
    void connectsAndImmediatelyClosesWithoutSendingData() throws Exception {
        try (var server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
             var dns = new JdkDnsResolver(TestSettings.defaults(),System::nanoTime);
             var connector = new JdkSocketConnector()) {
            var result = new TcpProbe(dns,connector,TestSettings.defaults(),System::nanoTime)
                    .probe("127.0.0.1",server.getLocalPort(),1000);
            assertThat(result.outcome()).isEqualTo(Outcome.REACHABLE);
            server.setSoTimeout(2000);
            try (var accepted = server.accept()) {
                accepted.setSoTimeout(2000);
                assertThat(accepted.getInputStream().read()).isEqualTo(-1);
            }
        }
    }

    @Test
    void reportsRefusedPortAsMeasurement() throws Exception {
        try (var reserved = new Socket(); var dns = new JdkDnsResolver(TestSettings.defaults(),System::nanoTime);
             var connector = new JdkSocketConnector()) {
            reserved.bind(new InetSocketAddress("127.0.0.1",0));
            var result = new TcpProbe(dns,connector,TestSettings.defaults(),System::nanoTime)
                    .probe("127.0.0.1",reserved.getLocalPort(),1000);
            assertThat(result.outcome()).isEqualTo(Outcome.CONNECT_ERROR);
        }
    }

    @Test
    void supportsIpv6WhenAvailable() throws Exception {
        var server = new ServerSocket();
        try { server.bind(new InetSocketAddress(InetAddress.getByName("::1"),0)); }
        catch (java.io.IOException ex) { server.close(); assumeTrue(false,"IPv6 loopback is unavailable"); }
        try (server; var dns = new JdkDnsResolver(TestSettings.defaults(),System::nanoTime);
             var connector = new JdkSocketConnector()) {
            assertThat(new TcpProbe(dns,connector,TestSettings.defaults(),System::nanoTime)
                    .probe("::1",server.getLocalPort(),1000).outcome()).isEqualTo(Outcome.REACHABLE);
        }
    }
}
