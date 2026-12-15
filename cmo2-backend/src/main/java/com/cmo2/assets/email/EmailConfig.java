package com.cmo2.assets.email;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Uploads (an eBook of up to 10 MB) use the 25 MB limit set in StudioConfig. */
@Configuration
public class EmailConfig {

    /** Emails to a tag go out one at a time, on their own thread, so a big send never holds up anything else. */
    @Bean(name = "emailSendExecutor")
    public ThreadPoolTaskExecutor emailSendExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(20);
        executor.setThreadNamePrefix("email-");
        executor.initialize();
        return executor;
    }
}
