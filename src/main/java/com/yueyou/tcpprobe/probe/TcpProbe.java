package com.yueyou.tcpprobe.probe;

import com.yueyou.tcpprobe.config.ProbeProperties;
import com.yueyou.tcpprobe.domain.Outcome;
import com.yueyou.tcpprobe.domain.ProbeResult;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class TcpProbe {
    private static final Logger log = LoggerFactory.getLogger(TcpProbe.class);
    private final DnsResolver dns;
    private final SocketConnector connector;
    private final LongSupplier nanoTime;
    private final int perAddressTimeoutMs;

    public TcpProbe(DnsResolver dns, SocketConnector connector, ProbeProperties properties, LongSupplier nanoTime) {
        this.dns = dns;
        this.connector = connector;
        this.nanoTime = nanoTime;
        this.perAddressTimeoutMs = properties.perAddressTimeoutMs();
    }

    public ProbeResult probe(String host, int port, int timeoutMs) throws InterruptedException {
        if (timeoutMs <= 0) throw new IllegalArgumentException("timeout must be positive");
        long start = nanoTime.getAsLong();
        long deadline = start + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        boolean resolving = true;
        try {
            InetAddress[] addresses = dns.resolve(host, deadline);
            if (addresses.length == 0) throw new UnknownHostException();
            resolving = false;
            boolean timedOut = false;
            boolean otherNetworkError = false;
            for (InetAddress address : new LinkedHashSet<>(Arrays.asList(addresses))) {
                long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - nanoTime.getAsLong());
                if (remainingMs < 1) return failure(Outcome.TIMEOUT, "CONNECT_TIMEOUT", start);
                int attemptTimeout = (int) Math.min(remainingMs, perAddressTimeoutMs);
                long connectStart = nanoTime.getAsLong();
                try {
                    connector.connect(address, port, attemptTimeout);
                    if (nanoTime.getAsLong() - deadline >= 0) return failure(Outcome.TIMEOUT, "CONNECT_TIMEOUT", start);
                    return new ProbeResult(Outcome.REACHABLE, address.getHostAddress(), elapsed(start),
                            elapsed(connectStart), null, null);
                } catch (SocketTimeoutException ex) { timedOut = true; }
                catch (ConnectException ex) { /* Try the next candidate within the same total budget. */ }
                catch (IOException ex) { otherNetworkError = true; }
            }
            if (timedOut) return failure(Outcome.TIMEOUT, "CONNECT_TIMEOUT", start);
            if (otherNetworkError) return failure(Outcome.NETWORK_ERROR, "NETWORK_ERROR", start);
            return failure(Outcome.CONNECT_ERROR, "CONNECT_ERROR", start);
        } catch (UnknownHostException ex) { return failure(Outcome.DNS_ERROR, "DNS_ERROR", start); }
        catch (TimeoutException ex) { return failure(Outcome.TIMEOUT, resolving ? "DNS_TIMEOUT" : "CONNECT_TIMEOUT", start); }
        catch (IOException ex) { return failure(Outcome.DNS_ERROR, "DNS_ERROR", start); }
        catch (RuntimeException ex) {
            log.error("event=probe_internal_error", ex);
            return failure(Outcome.INTERNAL_ERROR, "PROBE_INTERNAL_ERROR", start);
        }
    }

    private ProbeResult failure(Outcome outcome, String code, long start) {
        return new ProbeResult(outcome, null, elapsed(start), null, code, switch (outcome) {
            case TIMEOUT -> "Probe time budget exceeded";
            case DNS_ERROR -> "Host could not be resolved";
            case CONNECT_ERROR -> "TCP connection could not be established";
            case NETWORK_ERROR -> "Network operation failed";
            default -> "Probe service could not complete this measurement";
        });
    }

    private double elapsed(long start) { return Math.max(0, (nanoTime.getAsLong() - start) / 1_000_000.0); }
}
