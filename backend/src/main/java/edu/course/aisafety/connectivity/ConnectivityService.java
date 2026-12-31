package edu.course.aisafety.connectivity;

import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Service;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class ConnectivityService {

    private final ConnectionProbeMapper probeMapper;
    private final RedisConnectionFactory redisConnectionFactory;
    private FutureTask<Boolean> databaseProbe;

    public ConnectivityService(ConnectionProbeMapper probeMapper,
                               RedisConnectionFactory redisConnectionFactory) {
        this.probeMapper = probeMapper;
        this.redisConnectionFactory = redisConnectionFactory;
    }

    public DependencyStatus check() {
        var probe = startDatabaseProbe();
        boolean redisUp = redisIsAvailable();
        boolean databaseUp = awaitDatabase(probe);
        return new DependencyStatus(databaseUp && redisUp ? "UP" : "DEGRADED",
                databaseUp ? "UP" : "DOWN",
                redisUp ? "UP" : "DOWN");
    }

    // 并发请求共用尚未完成的查询，数据库中断时也只占用一个连接请求。
    private synchronized FutureTask<Boolean> startDatabaseProbe() {
        if (databaseProbe == null || databaseProbe.isDone()) {
            databaseProbe = new FutureTask<>(this::databaseIsAvailable);
            Thread.startVirtualThread(databaseProbe);
        }
        return databaseProbe;
    }

    // get 超时只结束本次等待，不取消共享查询。下次探测可复用尚未完成的任务，避免阻塞时堆积新查询。
    private boolean awaitDatabase(FutureTask<Boolean> probe) {
        try {
            return probe.get(1, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException unavailable) {
            return false;
        }
    }

    private boolean databaseIsAvailable() {
        ConnectionProbe probe = probeMapper.selectById(1L);
        return probe != null && "mysql-ready".equals(probe.getProbeValue());
    }

    private boolean redisIsAvailable() {
        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            return "PONG".equalsIgnoreCase(connection.ping());
        } catch (RuntimeException exception) {
            return false;
        }
    }
}
