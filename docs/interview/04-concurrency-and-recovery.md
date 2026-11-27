# 模块04：并发、恢复与关闭

## 1. 解决的问题

保证多个批次共享执行上限，任务状态在真实事务竞争和进程丢失后仍可解释；数据库错误不会被吞掉形成永久running。

## 2. 业务流程

启动时Flyway先校验结构，ProbeWorker.start调用repository.recover保留completed项、将running项改pending，再启动消费者并开放准入。关闭时先停止准入和领取，唤醒等待线程；在途结果未提交则requeue，再等消费者结束，最后关闭数据源。

## 3. 真实源码

`ProbeWorker.start/consume/stop/isRunning`；`ProbeTaskRepository.recover/complete/requeue`；`RuntimeState`；`ApplicationConfig.fatalErrorHandler`；`JdkDnsResolver.resolve/close`。测试`RepositoryWorkerTest`、`AdmissionTest`、`DnsBoundTest`、`CrashCheckpointProcess`。

## 4. 核心代码解析

恢复先校验目标行数与total一致，更新在同一事务中完成；恢复事件在事务提交后才输出。isRunning依据执行器是否终止，而不是是否允许新任务，避免错误路径关闭开关后Spring跳过stop。fatalTriggered用CAS仅触发一次非零退出。MDC的task_id/target_id在finally清理，避免工作线程复用时串号。

ProbeWorker的实际生命周期判断：

```java
@Override public boolean isRunning() { return executor!=null && !executor.isTerminated(); }
```

1. running字段控制消费者是否继续领取，故障/关闭时先变false。
2. 但在途线程可能还没结束；如果生命周期也直接返回该字段，Spring可能认为已停止而跳过stop。
3. isTerminated只在执行器关闭且所有任务结束后为true，让Spring仍等待关闭流程。
4. stop调用shutdown而不是shutdownNow；先等待正常退出，必要时关闭Socket，只对隔离的DNS池请求中断。
5. 回写失败触发fatal时也必须保留这条路径，否则数据源可能先于消费者销毁。

## 5. 基础知识

READ COMMITTED加父行锁足够串行同批汇总；条件更新保护状态转换；本地文件数据库锁与JVM内限流是不同层次。Future.cancel是取消请求，不是杀线程；H2文件IO线程不能随意中断。

## 6. 选型理由

单JVM文件库是交付边界，旧JVM未退出时第二JVM不能打开同一文件，所以无需把旧录音服务的分布式租约/心跳令牌搬来。恢复可能重复一次尚未提交的测量，但不重做已有completed结果。

## 7. 替代方案

多实例需要外部共享数据库、全局限流与租约；仅内存队列在崩溃后丢任务；shutdownNow会发中断但不保证系统解析结束，也可能影响嵌入DB操作。当前只关闭Socket、隔离DNS池并正常结束数据库事务。

## 8. 异常与并发

父锁串行最后两项完成；准入锁保证多个POST不会一起突破积压；DNS有界队列拒绝时显式internal_error，取消的排队项要移除。数据库持久化失败关闭准入并退出，不能把未保存结果变成成功。

## 9. 面试问答

问：怎么证明全局10个？答：RepositoryWorkerTest同时排两个批次，把10个测量线程用Latch拦住，检查10项running、10项pending，释放后记录最大在途量仍为10。问：怎么证明恢复不是只写在文档里？答：除文件重开保留检查点外，测试还启动独立JVM提交running检查点后强杀它，再用新连接和Worker完成任务。

## 10. 深入追问

问：强杀测试是真网络吗？答：该测试验证持久化和调度恢复，测量器为测试替身；真实网络由TcpProbeSmokeTest及Jar端到端验收单独证明，不混为一谈。问：为什么测试会有ERROR日志？答：故障注入会产生错误日志，是否通过应看断言与Maven测试结果，不能删掉失败日志伪造成功。

追问：事务提交一定意味着日志立即刷新吗？答：要核实数据库配置。强杀测试确实发现H2默认WRITE_DELAY=500ms会让刚提交检查点丢失；生产配置改成0并重新通过强杀测试。这是实测修复，不是声称所有存储故障都已解决。
