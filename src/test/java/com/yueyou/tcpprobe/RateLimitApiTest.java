package com.yueyou.tcpprobe;

import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yueyou.tcpprobe.domain.Outcome;
import com.yueyou.tcpprobe.domain.ProbeResult;
import com.yueyou.tcpprobe.probe.TcpProbe;
import com.yueyou.tcpprobe.repository.ProbeTaskRepository;
import com.yueyou.tcpprobe.worker.FatalErrorHandler;
import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:rate;DB_CLOSE_DELAY=-1","probe.rate-refill-per-second=0.001"})
@AutoConfigureMockMvc
class RateLimitApiTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired ProbeTaskRepository repository;
    @MockitoBean TcpProbe probe;
    @MockitoBean FatalErrorHandler fatal;

    @Test
    void batchConsumesAllHundredTokensAndReturns429WithRetryAfter() throws Exception {
        when(probe.probe(anyString(),anyInt(),anyInt())).thenReturn(new ProbeResult(Outcome.REACHABLE,"127.0.0.1",1,0.5,null,null));
        String body=json.writeValueAsString(Map.of("targets",Collections.nCopies(100,Map.of("host","localhost","port",80))));
        http.perform(post("/v1/probe-tasks").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isAccepted());
        await().atMost(Duration.ofSeconds(15)).until(() -> repository.outstanding()==0);
        http.perform(post("/v1/probe-tasks").contentType(MediaType.APPLICATION_JSON)
                .content("{\"targets\":[{\"host\":\"localhost\",\"port\":80}]}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error.code").value("RATE_LIMITED"));
    }
}
