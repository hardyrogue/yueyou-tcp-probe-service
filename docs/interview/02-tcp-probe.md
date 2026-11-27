# 模块02：TCP测量与超时

## 1. 解决的问题

对host:port建立真实TCP连接，给出可达、连接失败、超时、DNS或内部错误；不以ping、HTTP或第三方探测SDK替代。

## 2. 执行流程

HostValidator只检查输入语法；TcpProbe.probe建立单调时间截止点，通过DnsResolver得到地址并去重，再按剩余预算逐地址调用SocketConnector。成功立即关闭并返回实际IP；全部失败按timeout、network_error、connect_error优先级返回。

## 3. 真实源码

`api/validation/HostValidator.valid`；`probe/TcpProbe.probe`；`JdkDnsResolver.resolve`；`JdkSocketConnector.connect/close`；`domain/ProbeResult.reachable`；测试`TcpProbeTest`和`TcpProbeSmokeTest`。

## 4. 核心解析

deadline用System.nanoTime，不受改系统时间影响；DNS Future只等剩余预算，且用独立有界池。连接用已解析InetAddress，timeout取剩余毫秒与单地址上限的较小者，低于1ms直接结束，避免0意味着无限等待。每个候选使用新的try-with-resources Socket。internal_error的reachable为null，不能冒充网络不可达。

TcpProbe.probe中的实际连接片段：

```java
long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - nanoTime.getAsLong());
if (remainingMs < 1) return failure(Outcome.TIMEOUT, "CONNECT_TIMEOUT", start);
int attemptTimeout = (int) Math.min(remainingMs, perAddressTimeoutMs);
long connectStart = nanoTime.getAsLong();
```

1. 每个候选重新计算剩余总预算，前一个候选和DNS消耗的时间不会被“重置”。
2. 向下取整不足1ms时直接返回，不能把0交给JDK。
3. 单地址上限给后续地址留机会，但总预算仍优先。
4. connectStart只计成功候选的连接耗时，start计整个测量；两项不是相同指标。
5. connector成功后还检查deadline，迟到成功不会逃过总预算；每次Socket由提供器关闭，返回结果不带活连接。

## 5. 基础知识

DNS解析发生在TCP握手之前，Socket.connect的超时不会自动覆盖域名解析；连接被拒绝与超时含义不同；ConnectException的具体错误文字随系统不同，不用英文消息当稳定分类接口。TCP连通不能证明应用健康。

## 6. 为什么这样选

阻塞Socket放在专用后台线程易读，足够本题低并发。只在DNS/连接/时钟边界抽象接口，用确定性测试注入失败，不建立通用网络框架。

## 7. 替代方案

NIO/Netty适合更多连接但有额外状态管理；虚拟线程仍需限流且要求更高JDK；只用InetAddress.isReachable不能探测任意指定端口。

## 8. 并发异常

DNS Future.cancel只请求中断，系统解析未必立刻结束，因此有界队列和daemon线程是必要边界。关闭登记的Socket使连接退出；资源关闭不依赖成功路径。InterruptedException向上抛给Worker，不假装普通测量错误。

## 9. 面试问题

问：为什么DNS池与探测池分开？答：防止工作线程等待同一个满池中的子任务，形成线程饥饿死锁。问：为什么不自动重试？答：本题测一次连通性，自动重试会改变采样语义；地址候选尝试属于一次域名测量。

## 10. 深入追问

问：如何确定超时测试不是公网偶然状态？答：TcpProbeTest注入TimeoutException、SocketTimeoutException和可控制时钟；Smoke单独用真实回环ServerSocket验证。问：怎样证明没发送业务数据？答：真实Smoke接受连接后read得到EOF，探测端只连接并关闭，没有写入HTTP/TLS数据。
