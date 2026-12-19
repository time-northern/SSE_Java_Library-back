package com.sse.library.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@Profile("!bootstrap")
public class WebConfiguration implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;

    public WebConfiguration(AuthInterceptor authInterceptor) {
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor).addPathPatterns("/api/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("*")
                .allowedMethods("POST", "GET", "OPTIONS", "PUT", "DELETE", "UPDATE")
                .allowedHeaders("Origin", "Content-Type", "Content-Length", "Accept-Encoding",
                        "X-CSRF-Token", "Authorization")
                .exposedHeaders("Content-Length", "Access-Control-Allow-Origin",
                        "Access-Control-Allow-Headers", "Cache-Control", "Content-Language", "Content-Type")
                .allowCredentials(true)
                .maxAge(86400);
    }
}
