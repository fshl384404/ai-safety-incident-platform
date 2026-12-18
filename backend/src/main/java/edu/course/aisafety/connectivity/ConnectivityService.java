package edu.course.aisafety.connectivity;

import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Service;

@Service
public class ConnectivityService {

    private final ConnectionProbeMapper probeMapper;
    private final RedisConnectionFactory redisConnectionFactory;

    public ConnectivityService(ConnectionProbeMapper probeMapper,
                               RedisConnectionFactory redisConnectionFactory) {
        this.probeMapper = probeMapper;
        this.redisConnectionFactory = redisConnectionFactory;
    }

    public DependencyStatus check() {
        boolean databaseUp = databaseIsAvailable();
        boolean redisUp = redisIsAvailable();
        return new DependencyStatus(databaseUp && redisUp ? "UP" : "DEGRADED",
                databaseUp ? "UP" : "DOWN",
                redisUp ? "UP" : "DOWN");
    }

    private boolean databaseIsAvailable() {
        try {
            ConnectionProbe probe = probeMapper.selectById(1L);
            return probe != null && "mysql-ready".equals(probe.getProbeValue());
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private boolean redisIsAvailable() {
        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            return "PONG".equalsIgnoreCase(connection.ping());
        } catch (RuntimeException exception) {
            return false;
        }
    }
}
