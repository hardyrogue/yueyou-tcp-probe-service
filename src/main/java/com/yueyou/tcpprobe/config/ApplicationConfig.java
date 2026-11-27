package com.yueyou.tcpprobe.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import java.time.Clock;
import java.util.function.LongSupplier;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.boot.SpringApplication;
import com.yueyou.tcpprobe.worker.FatalErrorHandler;

@Configuration
public class ApplicationConfig {
    @Bean
    FatalErrorHandler fatalErrorHandler(ConfigurableApplicationContext context) {
        return cause -> {
            var thread=new Thread(() -> System.exit(SpringApplication.exit(context,() -> 1)),"probe-fatal-shutdown");
            thread.start();
        };
    }

    @Bean
    Clock clock() { return Clock.systemUTC(); }

    @Bean
    LongSupplier nanoTime() { return System::nanoTime; }

    @Bean
    Jackson2ObjectMapperBuilderCustomizer strictJson() {
        return builder -> builder.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .featuresToEnable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .featuresToDisable(DeserializationFeature.ACCEPT_FLOAT_AS_INT,
                        MapperFeature.ALLOW_COERCION_OF_SCALARS);
    }
}
