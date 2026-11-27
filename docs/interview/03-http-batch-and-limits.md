# 模块03：HTTP批量任务、事务队列与限流

## 1. 解决的问题

将网络测量从HTTP请求线程分离；让单目标和批量共享接口，后台结果可持久查询，并防止大批量绕过限流。

## 2. 执行流程

ProbeTaskController.submit先Bean Validation，Service.submit校验动态上限，准入锁内检查服务状态、积压、目标数令牌并事务创建父子记录。Worker.signalWork唤醒消费者；claimNext领取后在事务外探测，complete写逐项结果及汇总。GET通过REPEATABLE_READ事务读取同一快照的父子数据。

## 3. 真实源码

`ProbeTaskRequest`及嵌套Target、`ProbeTaskController.submit/find`、`ProbeTaskService.submit/find`、`TokenBucket.consume/refund`、`ProbeTaskRepository.create/claimNext/complete/find`、`ProbeWorker.consume`、`GlobalExceptionHandler`、`RequestIdFilter`。

## 4. 关键代码解析

consume的synchronized使补充、比较、扣费不可拆开；Service再用准入锁把积压判断与新建串行，避免并发请求一起看见“还有空间”。Repository.create用同一事务插父子；领取和完成都先锁父行，保持一致锁序。完成最后一项时在父锁内聚合，保证并发最后两项不会漏写父终态。

TokenBucket.consume实际核心：

```java
refill();
if (tokens >= cost) { tokens-=cost; return 0; }
return Math.max(1,(long)Math.ceil((cost-tokens)/refillPerSecond));
```

1. 整个方法持有同一个对象监视器，不只是把tokens声明volatile；volatile无法让“检查再扣除”成为原子操作。
2. cost是targets.size，因此一次100目标请求与100次单目标都扣100。
3. refill以单调时间计算补充，上限为capacity，不无限累计空闲额度。
4. 额度不足立即返回等待秒数，HTTP给429，不占线程sleep等额度。
5. Service的准入锁还串行数据库积压检查与插入；令牌桶线程安全本身不保证DB容量检查安全。

## 5. 基础知识

202表示已持久接受，不是测量已完成；0～100个目标的校验与整批提交是不同层次的原子性。线程池并发不等于QPS。参数绑定防SQL注入；CHECK/FK/UNIQUE保护数据库写入；MDC request_id需要finally清理以免HTTP线程复用时串号。

## 6. 选择原因

只提供POST和GET两个核心路径，JSON格式简单；DB就是队列，不引入MQ。10个长期消费者不把1000个用户目标submit到无界内存队列。GET不扣探测令牌，允许客户端轮询已接受任务。

## 7. 替代方案

同步批量更直接但长期占请求线程；仅按请求计费允许单次100目标绕过目标预算；分布式限流需共享状态，当前单JVM无此需求。@Async默认配置不直接提供持久队列或重启恢复。

## 8. 并发与异常

数据库确认回滚才能退回令牌；TransactionSystemException可能提交结果不明，保留扣费。目标的网络异常是结果；内部异常与reachable=null分开。Worker持久化失败触发非零退出，不在内存里假装任务成功；fatal处理只触发一次，关闭时仍等待消费者退出。

## 9. 面试问题

问：为什么所有目标超时，父任务仍completed？答：测量过程完成了，目标不通是结果；只有服务内部错误才failed。问：为何保留重复目标？答：输入中的每个位置是一次测量，重复项保留并分别计费，行为可预测。

## 10. 深入追问

问：为什么先锁父再改子？答：统一锁序且串行父状态汇总，第二个完成线程在获得父锁后看到前者提交。问：怎么证明POST没等网络？答：ProbeTaskApiTest把探测器用CountDownLatch阻塞，POST先拿到202，GET看到running，再释放探测器。问：如何证明批量计费？答：RateLimitApiTest一次100目标用完100令牌，下一目标429并带Retry-After；TokenBucketTest用并发屏障证明不超扣。
