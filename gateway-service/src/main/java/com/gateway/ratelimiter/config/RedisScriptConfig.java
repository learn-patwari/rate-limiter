package com.gateway.ratelimiter.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.RedisScript;

@Configuration
public class RedisScriptConfig {

    @Bean
    public RedisScript<Long> fixedBucketScript() {
        return RedisScript.of(new ClassPathResource("scripts/fixed_bucket.lua"), Long.class);
    }

    @Bean
    public RedisScript<Long> slidingWindowScript() {
        return RedisScript.of(new ClassPathResource("scripts/sliding_window.lua"), Long.class);
    }
}
