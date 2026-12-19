package com.sse.library;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class SseLibraryApplication {

    public static void main(String[] args) {
        SpringApplication.run(SseLibraryApplication.class, args);
    }
}
