package com.cmo2.avatars;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Avatar Lab attempts run here, so a long Content Studio batch never holds them up. */
@Configuration
public class AvatarConfig {

    @Bean(name = "avatarTaskExecutor")
    public ThreadPoolTaskExecutor avatarTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("avatar-");
        executor.initialize();
        return executor;
    }
}
