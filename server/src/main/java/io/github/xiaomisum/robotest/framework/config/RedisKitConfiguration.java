package io.github.xiaomisum.robotest.framework.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.RedisTemplate;
import xyz.migoo.framework.redis.core.RedisKit;

/**
 * RedisKit 装配：框架 starter 只自动配置 RedisTemplate，RedisKit 不在应用扫描范围内，
 * 显式注册以复用框架提供的分布式锁能力（C10），避免自行实现 SETNX / Lua 释放脚本。
 */
@Configuration(proxyBeanMethods = false)
public class RedisKitConfiguration {

    @Bean
    public RedisKit redisKit(RedisTemplate<String, Object> redisTemplate) {
        return new RedisKit(redisTemplate);
    }
}
