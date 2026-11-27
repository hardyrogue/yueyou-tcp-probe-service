package com.yueyou.tcpprobe.service;

import com.yueyou.tcpprobe.api.ApiException;
import com.yueyou.tcpprobe.api.dto.ProbeTaskRequest;
import com.yueyou.tcpprobe.config.ProbeProperties;
import com.yueyou.tcpprobe.domain.TaskSnapshot;
import com.yueyou.tcpprobe.limit.TokenBucket;
import com.yueyou.tcpprobe.repository.ProbeTaskRepository;
import com.yueyou.tcpprobe.worker.ProbeWorker;
import com.yueyou.tcpprobe.worker.RuntimeState;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionSystemException;

@Service
public class ProbeTaskService {
    private static final Logger log=LoggerFactory.getLogger(ProbeTaskService.class);
    private final ProbeTaskRepository repository;
    private final ProbeProperties properties;
    private final ProbeWorker worker;
    private final RuntimeState state;
    private final TokenBucket bucket;
    private final ReentrantLock admission=new ReentrantLock();

    public ProbeTaskService(ProbeTaskRepository repository,ProbeProperties properties,ProbeWorker worker,
                            RuntimeState state,LongSupplier nanoTime) {
        this.repository=repository; this.properties=properties; this.worker=worker; this.state=state;
        bucket=new TokenBucket(properties.rateCapacity(),properties.rateRefillPerSecond(),nanoTime);
    }

    public UUID submit(ProbeTaskRequest request) {
        int cost=request.targets().size();
        int timeout=request.timeoutMs()==null?properties.defaultTimeoutMs():request.timeoutMs();
        if (cost>properties.maxBatchSize()||timeout>properties.maxTimeoutMs())
            throw new ApiException(400,"INVALID_REQUEST","Batch size or timeout exceeds configured maximum");
        admission.lock();
        try {
            if (!state.isAccepting()) throw new ApiException(503,"SERVICE_STOPPING","Service is not accepting tasks",1L);
            if (repository.outstanding()+cost>properties.maxOutstandingTargets()) {
                log.warn("event=backlog_rejected targets={}",cost);
                throw new ApiException(503,"BACKLOG_FULL","Probe backlog is full",1L);
            }
            long retry=bucket.consume(cost);
            if (retry>0) {
                log.info("event=rate_limited targets={} retry_after={}",cost,retry);
                throw new ApiException(429,"RATE_LIMITED","Probe rate limit exceeded",retry);
            }
            UUID id;
            try { id=repository.create(request,timeout); }
            catch (TransactionSystemException ex) { throw ex; } // Commit outcome can be unknown: retain the charge.
            catch (RuntimeException ex) { bucket.refund(cost); throw ex; }
            log.info("event=task_created task_id={} targets={} status=pending",id,cost);
            worker.signalWork();
            return id;
        } finally { admission.unlock(); }
    }

    public TaskSnapshot find(UUID id) {
        return repository.find(id).orElseThrow(() -> new ApiException(404,"TASK_NOT_FOUND","Probe task not found"));
    }
}
