package com.yueyou.tcpprobe;

import com.yueyou.tcpprobe.api.dto.ProbeTaskRequest;
import com.yueyou.tcpprobe.repository.ProbeTaskRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Test-only process which is intentionally killed after a committed running checkpoint. */
public class CrashCheckpointProcess {
    public static void main(String[] args) throws Exception {
        var source=new DriverManagerDataSource(args[0],"sa","");
        Flyway.configure().dataSource(source).load().migrate();
        // Keep the file open so this test really exercises forced process loss, not a clean database close.
        try(var connection=source.getConnection()) {
            var repository=new ProbeTaskRepository(new JdbcTemplate(source),new DataSourceTransactionManager(source),Clock.systemUTC());
            var id=repository.create(new ProbeTaskRequest(List.of(new ProbeTaskRequest.Target("127.0.0.1",9001)),3000),3000);
            repository.claimNext().orElseThrow();
            Files.writeString(Path.of(args[1]),id.toString());
            new CountDownLatch(1).await();
        }
    }
}
