package com.company.crm.cache;

import com.company.crm.vo.customer.CustomerDetailVO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** Stores only public base fields, never authorization decisions or entities. */
@Component
@Slf4j
public class CustomerBaseCache {
    private static final DefaultRedisScript<Long> PUT = new DefaultRedisScript<>("""
        local old = redis.call('GET', KEYS[1])
        if old then
          local ok, value = pcall(cjson.decode, old)
          if ok and type(value) == 'table' and type(value.version) == 'number'
             and value.version > tonumber(ARGV[2]) then return 0 end
        end
        redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[3])
        return 1
        """, Long.class);
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final boolean enabled;
    private final Duration ttl;

    public CustomerBaseCache(StringRedisTemplate redis, ObjectMapper json,
            @Value("${crm.cache.customer-base.enabled:false}") boolean enabled,
            @Value("${crm.cache.customer-base.ttl:10m}") String ttlValue) {
        Duration ttl = org.springframework.boot.convert.DurationStyle.detectAndParse(ttlValue);
        if (ttl.toMillis() < 1 || ttl.isZero() || ttl.isNegative()) throw new IllegalArgumentException("Customer cache TTL must be positive");
        this.redis = redis; this.json = json; this.enabled = enabled; this.ttl = ttl;
    }

    public static String key(Long id) { return "crm:customer:base:v1:" + id; }

    public Optional<CustomerDetailVO> get(Long id) {
        if (!enabled) return Optional.empty();
        try {
            String value = redis.opsForValue().get(key(id));
            if (value == null) { log.debug("Customer cache MISS, customerId={}", id); return Optional.empty(); }
            CustomerDetailVO result = json.readValue(value, CustomerDetailVO.class);
            if (result == null || !String.valueOf(id).equals(result.id()) || result.version() == null) return Optional.empty();
            return Optional.of(result);
        } catch (org.springframework.dao.DataAccessException | JsonProcessingException | IllegalArgumentException exception) {
            failure("GET", id, exception); return Optional.empty();
        }
    }

    public void put(Long id, CustomerDetailVO value) {
        if (!enabled || value == null || value.version() == null || !String.valueOf(id).equals(value.id())) return;
        try {
            redis.execute(PUT, List.of(key(id)), json.writeValueAsString(value),
                    String.valueOf(value.version()), String.valueOf(ttl.toMillis()));
            log.debug("Customer cache PUT, customerId={}", id);
        } catch (org.springframework.dao.DataAccessException | JsonProcessingException | IllegalArgumentException exception) {
            failure("PUT", id, exception);
        }
    }

    public void evict(Long id) {
        if (!enabled) return;
        try { redis.delete(key(id)); log.debug("Customer cache DELETE, customerId={}", id); }
        catch (org.springframework.dao.DataAccessException | IllegalArgumentException exception) { failure("DELETE", id, exception); }
    }

    private void failure(String operation, Long id, Exception exception) {
        // Exception messages can contain connection credentials or cached personal data.
        log.warn("Customer cache degraded, operation={}, customerId={}, failureType={}", operation, id, exception.getClass().getSimpleName());
    }
}
