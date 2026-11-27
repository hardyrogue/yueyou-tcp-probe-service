package com.yueyou.tcpprobe.api;

import com.yueyou.tcpprobe.api.dto.ProbeTaskRequest;
import com.yueyou.tcpprobe.domain.TaskSnapshot;
import com.yueyou.tcpprobe.service.ProbeTaskService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/probe-tasks")
public class ProbeTaskController {
    private final ProbeTaskService service;
    public ProbeTaskController(ProbeTaskService service) { this.service=service; }

    @PostMapping
    public ResponseEntity<Accepted> submit(@Valid @RequestBody ProbeTaskRequest request) {
        UUID id=service.submit(request);
        return ResponseEntity.accepted().body(new Accepted(id,"pending","/v1/probe-tasks/"+id));
    }

    @GetMapping("/{taskId}")
    public TaskSnapshot find(@PathVariable String taskId) {
        if (!taskId.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
            throw new ApiException(400,"INVALID_TASK_ID","Task identifier must be a UUID");
        return service.find(UUID.fromString(taskId));
    }

    public record Accepted(UUID taskId,String status,String pollUrl) {}
}
