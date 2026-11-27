package com.yueyou.tcpprobe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yueyou.tcpprobe.domain.Outcome;
import com.yueyou.tcpprobe.domain.ProbeResult;
import com.yueyou.tcpprobe.probe.TcpProbe;
import com.yueyou.tcpprobe.repository.ProbeTaskRepository;
import com.yueyou.tcpprobe.worker.FatalErrorHandler;
import com.yueyou.tcpprobe.worker.RuntimeState;
import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:api;DB_CLOSE_DELAY=-1","probe.rate-capacity=10000"})
@AutoConfigureMockMvc
class ProbeTaskApiTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired ProbeTaskRepository repository;
    @Autowired RuntimeState state;
    @MockitoBean TcpProbe probe;
    @MockitoBean FatalErrorHandler fatal;

    @BeforeEach
    void setup() throws Exception {
        await().atMost(Duration.ofSeconds(10)).until(() -> repository.outstanding()==0);
        when(probe.probe(anyString(),anyInt(),anyInt())).thenReturn(success());
    }

    @Test
    void batchPreservesDuplicatesOrderAndMixedResults() throws Exception {
        when(probe.probe(anyString(),anyInt(),anyInt())).thenAnswer(call ->
                (int)call.getArgument(1)==9002 ? new ProbeResult(Outcome.CONNECT_ERROR,null,1,null,"CONNECT_ERROR","Connection failed") : success());
        String id=submit("{\"targets\":[{\"host\":\"localhost\",\"port\":9001},{\"host\":\"localhost\",\"port\":9002},{\"host\":\"localhost\",\"port\":9001}]}");
        JsonNode task=finished(id);
        assertThat(task.path("status").asText()).isEqualTo("completed");
        assertThat(task.path("completed_count").asInt()).isEqualTo(3);
        assertThat(task.path("reachable_count").asInt()).isEqualTo(2);
        assertThat(task.path("unreachable_count").asInt()).isEqualTo(1);
        assertThat(task.at("/results/1/port").asInt()).isEqualTo(9002);
        assertThat(task.at("/results/2/position").asInt()).isEqualTo(2);
    }

    @Test
    void postReturnsWhileProbeStillBlocked() throws Exception {
        var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        when(probe.probe(anyString(),anyInt(),anyInt())).thenAnswer(call -> {
            entered.countDown(); assertThat(release.await(5,TimeUnit.SECONDS)).isTrue(); return success();
        });
        String id=submit("{\"targets\":[{\"host\":\"127.0.0.1\",\"port\":9001}]}");
        try {
            assertThat(entered.await(3,TimeUnit.SECONDS)).isTrue();
            http.perform(get("/v1/probe-tasks/"+id)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("running"))
                    .andExpect(jsonPath("$.results[0].outcome").isEmpty());
        } finally { release.countDown(); }
        finished(id);
    }

    @Test
    void allUnreachableIsCompletedButInternalFailureIsFailed() throws Exception {
        when(probe.probe(anyString(),anyInt(),anyInt())).thenReturn(new ProbeResult(Outcome.TIMEOUT,null,1,null,"CONNECT_TIMEOUT","Timed out"));
        assertThat(finished(submit("{\"targets\":[{\"host\":\"localhost\",\"port\":9001}]}")).path("status").asText()).isEqualTo("completed");
        when(probe.probe(anyString(),anyInt(),anyInt())).thenReturn(new ProbeResult(Outcome.INTERNAL_ERROR,null,1,null,"INTERNAL","Internal error"));
        JsonNode failed=finished(submit("{\"targets\":[{\"host\":\"localhost\",\"port\":9001}]}") );
        assertThat(failed.path("status").asText()).isEqualTo("failed");
        assertThat(failed.at("/results/0/reachable").isNull()).isTrue();
    }

    @Test
    void maximumBatchAcceptedAndNextSizeRejected() throws Exception {
        String valid=json.writeValueAsString(Map.of("targets",Collections.nCopies(100,Map.of("host","localhost","port",1))));
        assertThat(finished(submit(valid)).path("total").asInt()).isEqualTo(100);
        String invalid=json.writeValueAsString(Map.of("targets",Collections.nCopies(101,Map.of("host","localhost","port",1))));
        http.perform(post("/v1/probe-tasks").contentType(MediaType.APPLICATION_JSON).content(invalid)).andExpect(status().isBadRequest());
    }

    @ParameterizedTest @ValueSource(strings={"{}","{\"targets\":[]}","{\"targets\":[null]}",
            "{\"targets\":[{\"host\":\"localhost\"}]}","{\"targets\":[{\"host\":\"localhost\",\"port\":0}]}",
            "{\"targets\":[{\"host\":\"localhost\",\"port\":65536}]}","{\"targets\":[{\"host\":\"localhost\",\"port\":\"80\"}]}",
            "{\"targets\":[{\"host\":\"localhost\",\"port\":1.2}]}","{\"targets\":[{\"host\":\"localhost\",\"port\":true}]}",
            "{\"targets\":[{\"host\":\"https://host\",\"port\":80}]}","{\"targets\":[{\"host\":\"localhost\",\"port\":80}],\"timeout_ms\":0}",
            "{\"targets\":[{\"host\":\"localhost\",\"port\":80}],\"timeout_ms\":10001}","{\"targets\":[{\"host\":\"localhost\",\"port\":80}],\"unknown\":1}","not json"})
    void invalidRequestsAreAtomicAndUseUnifiedErrors(String body) throws Exception {
        long before=repository.outstanding();
        http.perform(post("/v1/probe-tasks").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").exists()).andExpect(jsonPath("$.request_id").isNotEmpty());
        assertThat(repository.outstanding()).isEqualTo(before);
    }

    @Test
    void unknownResourcesMethodsAndIdsUseCorrectCodes() throws Exception {
        http.perform(get("/v1/probe-tasks/"+UUID.randomUUID())).andExpect(status().isNotFound());
        http.perform(get("/v1/probe-tasks/not-a-uuid")).andExpect(status().isBadRequest());
        http.perform(get("/missing")).andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        http.perform(delete("/v1/probe-tasks")).andExpect(status().isMethodNotAllowed());
        http.perform(post("/v1/probe-tasks").contentType(MediaType.TEXT_PLAIN).content("x")).andExpect(status().isUnsupportedMediaType());
    }

    private String submit(String body) throws Exception {
        var result=http.perform(post("/v1/probe-tasks").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("pending")).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("task_id").asText();
    }

    @Test
    void stoppingStateAndRequestCorrelationAreVisible() throws Exception {
        state.stop();
        try {
            http.perform(get("/health")).andExpect(status().isServiceUnavailable());
            var response=http.perform(post("/v1/probe-tasks").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"targets\":[{\"host\":\"localhost\",\"port\":80}]}"))
                    .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
            assertThat(json.readTree(response.getContentAsString()).path("request_id").asText()).isEqualTo(response.getHeader("X-Request-ID"));
        } finally { state.start(); }
    }

    @ParameterizedTest @ValueSource(ints={1,65535})
    void validPortBoundariesAreAccepted(int port) throws Exception {
        String id=submit("{\"targets\":[{\"host\":\"localhost\",\"port\":"+port+"}]}");
        assertThat(finished(id).at("/results/0/port").asInt()).isEqualTo(port);
    }

    @ParameterizedTest @ValueSource(ints={100,10000})
    void validTimeoutBoundariesArePreserved(int timeout) throws Exception {
        String id=submit("{\"targets\":[{\"host\":\"localhost\",\"port\":80}],\"timeout_ms\":"+timeout+"}");
        assertThat(finished(id).path("timeout_ms").asInt()).isEqualTo(timeout);
    }

    @Test
    void oneUnexpectedTargetFailureDoesNotStopItsBatch() throws Exception {
        when(probe.probe(anyString(),anyInt(),anyInt())).thenAnswer(call -> {
            if ((int)call.getArgument(1)==9002) throw new IllegalStateException("deliberate target failure");
            return success();
        });
        JsonNode task=finished(submit("{\"targets\":[{\"host\":\"localhost\",\"port\":9001},{\"host\":\"localhost\",\"port\":9002},{\"host\":\"localhost\",\"port\":9003}]}"));
        assertThat(task.path("status").asText()).isEqualTo("failed");
        assertThat(task.path("completed_count").asInt()).isEqualTo(3);
        assertThat(task.path("reachable_count").asInt()).isEqualTo(2);
        assertThat(task.path("internal_error_count").asInt()).isEqualTo(1);
    }

    private JsonNode finished(String id) throws Exception {
        await().atMost(Duration.ofSeconds(15)).until(() -> repository.find(UUID.fromString(id)).orElseThrow().finishedAt()!=null);
        return json.readTree(http.perform(get("/v1/probe-tasks/"+id)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static ProbeResult success() { return new ProbeResult(Outcome.REACHABLE,"127.0.0.1",1,0.5,null,null); }
}
