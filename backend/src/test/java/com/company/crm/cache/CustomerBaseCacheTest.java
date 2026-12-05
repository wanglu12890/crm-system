package com.company.crm.cache;

import com.company.crm.vo.customer.CustomerDetailVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.core.*;
import org.springframework.data.redis.RedisConnectionFailureException;
import java.time.Duration;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

class CustomerBaseCacheTest {
    StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked") ValueOperations<String,String> values = mock(ValueOperations.class);
    ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    CustomerBaseCache cache = new CustomerBaseCache(redis, json, true, "10m");
    static CustomerDetailVO detail(int version) {
        return new CustomerDetailVO("9", "TEST", "Synthetic", "ENTERPRISE", null, null, null, null, null, null, null, null, "7", "Owner", "ACTIVE", null, null, null, version);
    }
    @BeforeEach void setup() { when(redis.opsForValue()).thenReturn(values); }
    @Test void missHitMalformedAndWrongIdAreSafe() throws Exception {
        when(values.get("crm:customer:base:v1:9")).thenReturn(null, json.writeValueAsString(detail(1)), "invalid", "{\"id\":\"10\",\"version\":1}");
        assertThat(cache.get(9L)).isEmpty();
        assertThat(cache.get(9L)).contains(detail(1));
        assertThat(cache.get(9L)).isEmpty(); assertThat(cache.get(9L)).isEmpty();
    }
    @Test void writesJsonWithVersionAndConfiguredTtlAndDeletesExactKey() {
        cache.put(9L, detail(2));
        verify(redis).execute(any(org.springframework.data.redis.core.script.RedisScript.class), eq(List.of("crm:customer:base:v1:9")), anyString(), eq("2"), eq("600000"));
        cache.evict(9L); verify(redis).delete("crm:customer:base:v1:9");
    }
    @Test void putFailureStillDoesNotBreakTheReadResult() {
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(), any(), any()))
            .thenThrow(new RedisConnectionFailureException("synthetic"));
        assertThatCode(() -> cache.put(9L, detail(1))).doesNotThrowAnyException();
    }
    @Test void connectionFailuresAreContainedAndDisabledCacheDoesNotConnect() {
        when(values.get(anyString())).thenThrow(new RedisConnectionFailureException("synthetic"));
        assertThat(cache.get(9L)).isEmpty();
        doThrow(new RedisConnectionFailureException("synthetic")).when(redis).delete(anyString());
        assertThatCode(() -> cache.evict(9L)).doesNotThrowAnyException();
        var disabled = new CustomerBaseCache(redis,json,false,"10m");
        clearInvocations(redis); disabled.get(9L); disabled.put(9L,detail(1)); disabled.evict(9L);
        verifyNoInteractions(redis);
    }
}
