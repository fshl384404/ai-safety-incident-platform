package edu.course.aisafety.platform;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.KeyGenerator;
import org.springframework.cache.interceptor.SimpleKeyGenerator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

import java.time.Duration;
import java.util.Map;

/**
 * 公开读接口的 Redis 缓存配置：减少标签分面与统计聚合的重复 SQL 查询。
 * 采用可读 JSON 序列化、固定业务键名与短 TTL 兜底；Redis 短暂故障时降级回数据库，不影响接口可用性。
 */
@Configuration
@EnableCaching
class CacheConfig implements CachingConfigurer {
    private static final Logger log = LoggerFactory.getLogger(CacheConfig.class);

    @Bean
    CacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        var json = new GenericJackson2JsonRedisSerializer();
        var base = RedisCacheConfiguration.defaultCacheConfig()
            .entryTtl(Duration.ofMinutes(5))
            .disableCachingNullValues()
            .computePrefixWith(name -> "ais:cache:" + name + ":")
            .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(json));
        var config = RedisCacheManager.RedisCacheManagerBuilder
            .fromConnectionFactory(connectionFactory)
            .cacheDefaults(base)
            .withInitialCacheConfigurations(Map.of(
                "facets", base.entryTtl(Duration.ofMinutes(5)),
                "statistics", base.entryTtl(Duration.ofMinutes(5))
            ))
            .build();
        return config;
    }

    @Override
    public KeyGenerator keyGenerator() {
        // 标签和统计都是无参查询，各自用缓存名前缀区分，键名统一为 published。
        return (target, method, params) -> params.length == 0 ? "published" : SimpleKeyGenerator.generateKey(params);
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override public void handleCacheGetError(RuntimeException e, Cache cache, Object key) {
                log.warn("缓存读取降级到数据库：cache={}, {}", cache.getName(), e.getClass().getSimpleName());
            }
            @Override public void handleCachePutError(RuntimeException e, Cache cache, Object key, Object value) {
                log.warn("缓存写入失败（已忽略）：cache={}, {}", cache.getName(), e.getClass().getSimpleName());
            }
            @Override public void handleCacheEvictError(RuntimeException e, Cache cache, Object key) {
                log.warn("缓存失效失败（已忽略）：cache={}, {}", cache.getName(), e.getClass().getSimpleName());
            }
            @Override public void handleCacheClearError(RuntimeException e, Cache cache) {
                log.warn("缓存清空失败（已忽略）：cache={}, {}", cache.getName(), e.getClass().getSimpleName());
            }
        };
    }
}
