package com.yueyou.tcpprobe.repository;

import com.yueyou.tcpprobe.api.dto.ProbeTaskRequest;
import com.yueyou.tcpprobe.domain.ClaimedTarget;
import com.yueyou.tcpprobe.domain.Outcome;
import com.yueyou.tcpprobe.domain.ProbeResult;
import com.yueyou.tcpprobe.domain.TaskSnapshot;
import com.yueyou.tcpprobe.domain.TaskSnapshot.ErrorInfo;
import com.yueyou.tcpprobe.domain.TaskSnapshot.TargetSnapshot;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Repository
public class ProbeTaskRepository {
    private static final Logger log=LoggerFactory.getLogger(ProbeTaskRepository.class);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    private final Clock clock;

    public ProbeTaskRepository(JdbcTemplate jdbc, PlatformTransactionManager manager, Clock clock) {
        this.jdbc=jdbc; this.clock=clock;
        write=new TransactionTemplate(manager); write.setTimeout(3);
        read=new TransactionTemplate(manager); read.setReadOnly(true); read.setTimeout(3);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public long outstanding() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM probe_target WHERE status IN ('pending','running')",Long.class);
    }

    public UUID create(ProbeTaskRequest request,int timeoutMs) {
        return write.execute(tx -> {
            UUID id=UUID.randomUUID();
            jdbc.update("INSERT INTO probe_task(id,status,timeout_ms,total_count,created_at) VALUES(?,'pending',?,?,?)",
                    id,timeoutMs,request.targets().size(),now());
            List<Object[]> rows=new ArrayList<>();
            for (int i=0;i<request.targets().size();i++) {
                var target=request.targets().get(i);
                rows.add(new Object[]{UUID.randomUUID(),id,i,target.host(),target.port()});
            }
            jdbc.batchUpdate("INSERT INTO probe_target(id,task_id,position,host,port,status) VALUES(?,?,?,?,?,'pending')",rows);
            return id;
        });
    }

    public Optional<TaskSnapshot> find(UUID id) {
        return read.execute(tx -> {
            var parents=jdbc.query("SELECT * FROM probe_task WHERE id=?",(rs,n) -> new Parent(
                    rs.getString("status"),rs.getInt("timeout_ms"),rs.getInt("total_count"),rs.getInt("recovery_count"),
                    instant(rs,"created_at"),instant(rs,"started_at"),instant(rs,"finished_at"),error(rs)),id);
            if (parents.isEmpty()) return Optional.empty();
            Parent p=parents.get(0);
            var targets=jdbc.query("SELECT * FROM probe_target WHERE task_id=? ORDER BY position",(rs,n) -> {
                String raw=rs.getString("outcome");
                Outcome outcome=raw==null?null:Outcome.parse(raw);
                Boolean reachable=outcome==null||outcome==Outcome.INTERNAL_ERROR?null:outcome==Outcome.REACHABLE;
                return new TargetSnapshot(rs.getInt("position"),rs.getString("host"),rs.getInt("port"),rs.getString("status"),outcome,
                        reachable,rs.getString("connected_ip"),rs.getObject("duration_ms",Double.class),rs.getObject("connect_ms",Double.class),
                        error(rs),instant(rs,"started_at"),instant(rs,"finished_at"));
            },id);
            long completed=targets.stream().filter(t -> t.status().equals("completed")).count();
            long reachable=targets.stream().filter(t -> Boolean.TRUE.equals(t.reachable())).count();
            long unreachable=targets.stream().filter(t -> Boolean.FALSE.equals(t.reachable())).count();
            long internal=targets.stream().filter(t -> t.outcome()==Outcome.INTERNAL_ERROR).count();
            return Optional.of(new TaskSnapshot(id,p.status,p.timeout,p.total,completed,reachable,unreachable,internal,
                    p.recovery,p.created,p.started,p.finished,p.error,List.copyOf(targets)));
        });
    }

    public Optional<ClaimedTarget> claimNext() {
        return write.execute(tx -> {
            var candidates=jdbc.query("""
                    SELECT g.id,g.task_id,g.position,g.host,g.port,t.timeout_ms FROM probe_target g
                    JOIN probe_task t ON t.id=g.task_id WHERE g.status='pending' AND t.status IN ('pending','running')
                    ORDER BY t.created_at,t.id,g.position LIMIT 1
                    """,(rs,n) -> new ClaimedTarget(rs.getObject("id",UUID.class),rs.getObject("task_id",UUID.class),
                    rs.getInt("position"),rs.getString("host"),rs.getInt("port"),rs.getInt("timeout_ms")));
            if (candidates.isEmpty()) return Optional.empty();
            var target=candidates.get(0);
            lockParent(target.taskId());
            int changed=jdbc.update("UPDATE probe_target SET status='running',started_at=? WHERE id=? AND status='pending'",now(),target.targetId());
            if (changed==0) return Optional.empty();
            jdbc.update("UPDATE probe_task SET status='running',started_at=COALESCE(started_at,?) WHERE id=?",now(),target.taskId());
            return Optional.of(target);
        });
    }

    public String complete(ClaimedTarget target,ProbeResult result) {
        return write.execute(tx -> {
            lockParent(target.taskId());
            int changed=jdbc.update("""
                    UPDATE probe_target SET status='completed',outcome=?,connected_ip=?,duration_ms=?,connect_ms=?,
                    error_code=?,error_message=?,finished_at=? WHERE id=? AND task_id=? AND status='running'
                    """,result.outcome().value(),result.connectedIp(),result.durationMs(),result.connectMs(),
                    result.errorCode(),result.errorMessage(),now(),target.targetId(),target.taskId());
            if (changed!=1) throw new IllegalStateException("Target no longer owned by this execution");
            return finishIfComplete(target.taskId());
        });
    }

    public void requeue(ClaimedTarget target) {
        write.executeWithoutResult(tx -> {
            lockParent(target.taskId());
            jdbc.update("UPDATE probe_target SET status='pending',started_at=NULL WHERE id=? AND status='running'",target.targetId());
            long running=jdbc.queryForObject("SELECT COUNT(*) FROM probe_target WHERE task_id=? AND status='running'",Long.class,target.taskId());
            if (running==0) jdbc.update("UPDATE probe_task SET status='pending' WHERE id=? AND status='running'",target.taskId());
        });
    }

    public int recover() {
        var recoveredIds=new ArrayList<UUID>();
        write.executeWithoutResult(tx -> {
            var ids=jdbc.queryForList("SELECT id FROM probe_task WHERE status IN ('pending','running')",UUID.class);
            for (UUID id:ids) {
                String status=jdbc.queryForObject("SELECT status FROM probe_task WHERE id=? FOR UPDATE",String.class,id);
                int expected=jdbc.queryForObject("SELECT total_count FROM probe_task WHERE id=?",Integer.class,id);
                int actual=jdbc.queryForObject("SELECT COUNT(*) FROM probe_target WHERE task_id=?",Integer.class,id);
                if (expected!=actual) throw new IllegalStateException("Task target count is inconsistent");
                int reset=jdbc.update("UPDATE probe_target SET status='pending',started_at=NULL WHERE task_id=? AND status='running'",id);
                if (status.equals("running")||reset>0) {
                    jdbc.update("UPDATE probe_task SET recovery_count=recovery_count+1 WHERE id=?",id); recoveredIds.add(id);
                }
                if (finishIfComplete(id)==null) jdbc.update("UPDATE probe_task SET status='pending' WHERE id=?",id);
            }
        });
        recoveredIds.forEach(id -> log.info("event=task_recovered task_id={}",id));
        return recoveredIds.size();
    }

    private String finishIfComplete(UUID id) {
        long remaining=jdbc.queryForObject("SELECT COUNT(*) FROM probe_target WHERE task_id=? AND status<>'completed'",Long.class,id);
        if (remaining>0) return null;
        long internal=jdbc.queryForObject("SELECT COUNT(*) FROM probe_target WHERE task_id=? AND outcome='internal_error'",Long.class,id);
        String status=internal>0?"failed":"completed";
        jdbc.update("UPDATE probe_task SET status=?,finished_at=?,error_code=?,error_message=? WHERE id=?",status,now(),
                internal>0?"TASK_EXECUTION_ERROR":null,internal>0?"One or more targets encountered an internal error":null,id);
        return status;
    }

    private void lockParent(UUID id) { jdbc.queryForObject("SELECT id FROM probe_task WHERE id=? FOR UPDATE",UUID.class,id); }
    private OffsetDateTime now() { return clock.instant().atOffset(ZoneOffset.UTC); }
    private static Instant instant(ResultSet rs,String column) throws SQLException {
        var value=rs.getObject(column,OffsetDateTime.class); return value==null?null:value.toInstant();
    }
    private static ErrorInfo error(ResultSet rs) throws SQLException {
        var code=rs.getString("error_code"); return code==null?null:new ErrorInfo(code,rs.getString("error_message"));
    }
    private record Parent(String status,int timeout,int total,int recovery,Instant created,Instant started,Instant finished,ErrorInfo error) {}
}
