package com.yueyou.tcpprobe.api;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import com.yueyou.tcpprobe.worker.RuntimeState;

@RestController
public class HealthController {
    private final JdbcTemplate jdbc;
    private final RuntimeState state;

    public HealthController(JdbcTemplate jdbc,RuntimeState state) { this.jdbc = jdbc; this.state=state; }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            return ResponseEntity.status(state.isAccepting()?200:503).body(Map.of("status",state.isAccepting()?"up":"down",
                    "database","up","worker",state.isAccepting()?"up":"down"));
        } catch (RuntimeException ex) {
            return ResponseEntity.status(503).body(Map.of("status", "down", "database", "down"));
        }
    }
}
