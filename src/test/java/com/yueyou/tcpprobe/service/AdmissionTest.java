package com.yueyou.tcpprobe.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.yueyou.tcpprobe.TestSettings;
import com.yueyou.tcpprobe.api.ApiException;
import com.yueyou.tcpprobe.api.dto.ProbeTaskRequest;
import com.yueyou.tcpprobe.config.ProbeProperties;
import com.yueyou.tcpprobe.repository.ProbeTaskRepository;
import com.yueyou.tcpprobe.worker.ProbeWorker;
import com.yueyou.tcpprobe.worker.RuntimeState;
import java.util.ArrayList;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionSystemException;

class AdmissionTest {
    private final ProbeTaskRepository repository=mock(ProbeTaskRepository.class);
    private final ProbeWorker worker=mock(ProbeWorker.class);
    private final RuntimeState state=new RuntimeState();

    @Test
    void knownRollbackRefundsButUnknownCommitDoesNot() {
        state.start();
        var service=new ProbeTaskService(repository,TestSettings.defaults(),worker,state,() -> 0L);
        when(repository.create(any(),anyInt())).thenThrow(new DataIntegrityViolationException("test rollback")).thenReturn(UUID.randomUUID());
        assertThatThrownBy(() -> service.submit(request(100))).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(service.submit(request(100))).isNotNull();
        reset(repository);
        var second=new ProbeTaskService(repository,TestSettings.defaults(),worker,state,() -> 0L);
        when(repository.create(any(),anyInt())).thenThrow(new TransactionSystemException("test unknown commit"));
        assertThatThrownBy(() -> second.submit(request(100))).isInstanceOf(TransactionSystemException.class);
        assertThatThrownBy(() -> second.submit(request(100))).isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.status()).isEqualTo(429));
    }

    @Test
    void concurrentAdmissionsCannotExceedBacklog() throws Exception {
        var outstanding=new AtomicLong();
        state.start();
        var properties=new ProbeProperties("test",100,10,3000,10000,1000,10000,10,100,2,20,15);
        var service=new ProbeTaskService(repository,properties,worker,state,() -> 0L);
        when(repository.outstanding()).thenAnswer(call -> outstanding.get());
        when(repository.create(any(),anyInt())).thenAnswer(call -> { outstanding.addAndGet(10); return UUID.randomUUID(); });
        var pool=Executors.newFixedThreadPool(20); var gate=new CountDownLatch(1);
        try {
            var responses=new ArrayList<Future<Integer>>();
            for(int i=0;i<20;i++) responses.add(pool.submit(() -> {
                gate.await();
                try { service.submit(request(10)); return 202; } catch(ApiException ex) { return ex.status(); }
            }));
            gate.countDown();
            int accepted=0;
            for(var response:responses) {
                int code=response.get(5,TimeUnit.SECONDS); assertThat(code).isIn(202,503);
                if(code==202) accepted++;
            }
            assertThat(accepted).isEqualTo(10); assertThat(outstanding.get()).isEqualTo(100);
        } finally { pool.shutdownNow(); }
    }

    @Test
    void stoppingServiceRejectsWithoutDatabaseWrite() {
        var service=new ProbeTaskService(repository,TestSettings.defaults(),worker,state,() -> 0L);
        assertThatThrownBy(() -> service.submit(request(1))).isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.status()).isEqualTo(503));
        verify(repository,never()).create(any(),anyInt());
    }

    private ProbeTaskRequest request(int count) {
        return new ProbeTaskRequest(Collections.nCopies(count,new ProbeTaskRequest.Target("localhost",80)),3000);
    }
}
