package com.company.crm.cache;

import com.company.crm.vo.customer.CustomerDetailVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/** Opt-in real Redis test using a random negative synthetic customer ID. No MySQL writes. */
@EnabledIfEnvironmentVariable(named="RUN_CUSTOMER_CACHE_REDIS", matches="true")
class CustomerBaseCacheRedisTest {
    @Test void jsonTtlExpirationAndConcurrentMonotonicFill() throws Exception {
        var config = new RedisStandaloneConfiguration(System.getenv().getOrDefault("REDIS_HOST","localhost"),
                Integer.parseInt(System.getenv().getOrDefault("REDIS_PORT","6379")));
        config.setDatabase(Integer.parseInt(System.getenv().getOrDefault("REDIS_DATABASE","0")));
        if (System.getenv("REDIS_PASSWORD") != null) config.setPassword(System.getenv("REDIS_PASSWORD"));
        if (System.getenv("REDIS_USERNAME") != null) config.setUsername(System.getenv("REDIS_USERNAME"));
        var factory = new LettuceConnectionFactory(config); factory.afterPropertiesSet(); factory.start();
        var redis = new StringRedisTemplate(factory); redis.afterPropertiesSet();
        long id = -ThreadLocalRandom.current().nextLong(1,Long.MAX_VALUE);
        var cache = new CustomerBaseCache(redis,new ObjectMapper().findAndRegisterModules(),true,"200ms");
        try {
            assertThat(cache.get(id)).isEmpty(); cache.put(id, detail(id,1));
            assertThat(cache.get(id)).contains(detail(id,1));
            assertThat(redis.getExpire(CustomerBaseCache.key(id),TimeUnit.MILLISECONDS)).isBetween(1L,200L);
            Thread.sleep(250); assertThat(cache.get(id)).isEmpty();
            var concurrent = new CustomerBaseCache(redis,new ObjectMapper().findAndRegisterModules(),true,"10m");
            var pool = Executors.newFixedThreadPool(4);
            try {
                var futures = new java.util.ArrayList<Future<?>>();
                for(int i=0;i<20;i++) { final int version = i % 3; futures.add(pool.submit(() -> concurrent.put(id,detail(id,version)))); }
                for(var future:futures) future.get(5,TimeUnit.SECONDS);
                assertThat(concurrent.get(id)).contains(detail(id,2));
            } finally { pool.shutdownNow(); }
            concurrent.evict(id); assertThat(concurrent.get(id)).isEmpty();
        } finally { redis.delete(CustomerBaseCache.key(id)); factory.destroy(); }
    }
    private CustomerDetailVO detail(long id,int version) {
        return new CustomerDetailVO(String.valueOf(id),"TEST","Synthetic","ENTERPRISE",null,null,null,null,null,null,null,null,"7","Owner","ACTIVE",null,null,null,version);
    }
}
