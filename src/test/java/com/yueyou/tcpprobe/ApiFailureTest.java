package com.yueyou.tcpprobe;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.yueyou.tcpprobe.api.GlobalExceptionHandler;
import com.yueyou.tcpprobe.api.ProbeTaskController;
import com.yueyou.tcpprobe.api.RequestIdFilter;
import com.yueyou.tcpprobe.service.ProbeTaskService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ApiFailureTest {
    @Test
    void databaseFailureIs503AndUnexpectedFailureIsSanitized500() throws Exception {
        var service=mock(ProbeTaskService.class); UUID id=UUID.randomUUID();
        var http=MockMvcBuilders.standaloneSetup(new ProbeTaskController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).addFilters(new RequestIdFilter()).build();
        when(service.find(id)).thenThrow(new DataAccessResourceFailureException("internal database detail"));
        http.perform(get("/v1/probe-tasks/"+id)).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.error.code").value("DATABASE_UNAVAILABLE"));
        doThrow(new IllegalStateException("internal implementation detail")).when(service).find(id);
        http.perform(get("/v1/probe-tasks/"+id)).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.message").value("Unexpected service error")).andExpect(jsonPath("$.request_id").isNotEmpty());
    }
}
