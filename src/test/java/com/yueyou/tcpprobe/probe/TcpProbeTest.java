package com.yueyou.tcpprobe.probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yueyou.tcpprobe.TestSettings;
import com.yueyou.tcpprobe.api.validation.HostValidator;
import com.yueyou.tcpprobe.domain.Outcome;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TcpProbeTest {
    private final InetAddress loopback = InetAddress.getLoopbackAddress();

    @ParameterizedTest @ValueSource(strings = {"127.0.0.1", "::1", "localhost", "demo-target", "example.com."})
    void acceptsHostsWithoutDns(String host) { assertThat(HostValidator.valid(host)).isTrue(); }

    @ParameterizedTest @ValueSource(strings = {"", "https://example.com", "host:80", "[::1]", "bad host", "-host", "host..com", "999.0.0.1", "127.1", "01.0.0.1", "::bad::", "éxample.com"})
    void rejectsInvalidHosts(String host) { assertThat(HostValidator.valid(host)).isFalse(); }

    @Test
    void dnsFailureAndTimeoutAreDistinct() throws Exception {
        assertThat(probe((h,d) -> { throw new UnknownHostException(); }, (a,p,t) -> {}).probe("host",80,3000).outcome()).isEqualTo(Outcome.DNS_ERROR);
        assertThat(probe((h,d) -> { throw new TimeoutException(); }, (a,p,t) -> {}).probe("host",80,3000).errorCode()).isEqualTo("DNS_TIMEOUT");
        assertThat(probe((h,d) -> new InetAddress[0], (a,p,t) -> {}).probe("host",80,3000).outcome()).isEqualTo(Outcome.DNS_ERROR);
    }

    @Test
    void triesDistinctCandidatesAndKeepsSuccessfulIp() throws Exception {
        var calls = new AtomicInteger();
        var other = InetAddress.getByAddress(new byte[]{127,0,0,2});
        var result = probe((h,d) -> new InetAddress[]{loopback,loopback,other}, (a,p,t) -> {
            assertThat(t).isBetween(1,1000);
            if (calls.incrementAndGet() == 1) throw new ConnectException();
        }).probe("host",80,3000);
        assertThat(calls.get()).isEqualTo(2);
        assertThat(result.connectedIp()).isEqualTo("127.0.0.2");
        assertThat(result.reachable()).isTrue();
    }

    @Test
    void networkOutcomesAndInternalErrorsAreNotMixed() throws Exception {
        DnsResolver dns = (h,d) -> new InetAddress[]{loopback};
        assertThat(probe(dns,(a,p,t) -> {throw new ConnectException();}).probe("host",80,3000).outcome()).isEqualTo(Outcome.CONNECT_ERROR);
        assertThat(probe(dns,(a,p,t) -> {throw new SocketTimeoutException();}).probe("host",80,3000).outcome()).isEqualTo(Outcome.TIMEOUT);
        assertThat(probe(dns,(a,p,t) -> {throw new IOException();}).probe("host",80,3000).outcome()).isEqualTo(Outcome.NETWORK_ERROR);
        assertThat(probe((h,d) -> {throw new RejectedExecutionException();},(a,p,t) -> {}).probe("host",80,3000).reachable()).isNull();
    }

    @Test
    void spentDnsBudgetNeverBecomesInfiniteConnectTimeout() throws Exception {
        var clock = new AtomicLong();
        var calls = new AtomicInteger();
        var engine = new TcpProbe((h,d) -> { clock.set(d-500_000); return new InetAddress[]{loopback}; },
                (a,p,t) -> calls.incrementAndGet(), TestSettings.defaults(), clock::get);
        assertThat(engine.probe("host",80,100).outcome()).isEqualTo(Outcome.TIMEOUT);
        assertThat(calls.get()).isZero();
    }

    @Test
    void interruptionPropagates() {
        var engine = probe((h,d) -> {throw new InterruptedException();}, (a,p,t) -> {});
        assertThatThrownBy(() -> engine.probe("host",80,3000)).isInstanceOf(InterruptedException.class);
    }

    @Test
    void lateConnectorSuccessDoesNotViolateTotalBudget() throws Exception {
        var clock = new AtomicLong();
        var engine = new TcpProbe((h,d) -> new InetAddress[]{loopback},
                (a,p,t) -> clock.set(100_000_001),TestSettings.defaults(),clock::get);
        assertThat(engine.probe("host",80,100).outcome()).isEqualTo(Outcome.TIMEOUT);
    }

    private TcpProbe probe(DnsResolver dns, SocketConnector connector) {
        return new TcpProbe(dns,connector,TestSettings.defaults(),System::nanoTime);
    }
}
