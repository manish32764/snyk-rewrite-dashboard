package com.snykrewrite.dashboard.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;

/** Infrastructure beans shared across slices. */
@Configuration
class ExecutionConfig {

    /** Injected wherever "now" matters, so time is deterministic in tests. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * Bounded pool for compatibility analyses: they run JDK tools and Maven, so unbounded
     * parallelism would starve the machine. Excess requests wait in the queue (status QUEUED).
     */
    @Bean(name = "analysisExecutor")
    TaskExecutor analysisExecutor(DashboardProperties properties) {
        var executor = new ThreadPoolTaskExecutor();
        int workers = properties.compatibility().maxConcurrentAnalyses();
        executor.setCorePoolSize(workers);
        executor.setMaxPoolSize(workers);
        executor.setQueueCapacity(1_000);
        executor.setThreadNamePrefix("compat-");
        executor.initialize();
        return executor;
    }

    /** Separate pool for report parsing so a 20 MB spreadsheet never blocks an HTTP thread. */
    @Bean(name = "ingestionExecutor")
    TaskExecutor ingestionExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("ingest-");
        executor.initialize();
        return executor;
    }

    @Bean
    HttpClient outboundHttpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }
}
