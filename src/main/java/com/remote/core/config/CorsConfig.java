package com.remote.core.config;

import com.remote.core.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

@Configuration
public class CorsConfig implements WebMvcConfigurer {

    private final String[] allowedOrigins;

    public CorsConfig(
            @Value("${remodesk.security.allowed-origins}")
            String[] allowedOrigins
    ) {
        this.allowedOrigins = Arrays.stream(allowedOrigins)
                .map(String::strip)
                .toArray(String[]::new);

        if (this.allowedOrigins.length == 0
                || Arrays.stream(this.allowedOrigins)
                .anyMatch(origin -> origin.isBlank()
                        || origin.contains("*")
                        || "null".equals(origin))) {
            throw new IllegalArgumentException("Invalid allowed origins");
        }
    }

    String[] getAllowedOrigins() {
        return allowedOrigins.clone();
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods(
                        "GET",
                        "POST",
                        "PUT",
                        "PATCH",
                        "DELETE",
                        "HEAD",
                        "OPTIONS"
                )
                .allowedHeaders(
                        "Authorization",
                        "Content-Type",
                        "X-Installation-Id",
                        "Range",
                        "X-RemoDesk-CSRF"
                )
                .exposedHeaders(
                        "Content-Disposition"
                )
                .maxAge(600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {

            @Override
            public boolean preHandle(
                    HttpServletRequest request,
                    HttpServletResponse response,
                    Object handler
            ) {
                if (!"POST".equals(request.getMethod())) {
                    return true;
                }

                String origin = request.getHeader("Origin");
                String csrfHeader = request.getHeader("X-RemoDesk-CSRF");

                if (!"1".equals(csrfHeader)
                        || !Arrays.asList(allowedOrigins).contains(origin)) {
                    throw new BusinessException(
                            HttpStatus.FORBIDDEN,
                            "CSRF_VALIDATION_FAILED",
                            "Недопустимый источник запроса"
                    );
                }

                return true;
            }
        }).addPathPatterns(
                "/auth/session/login",
                "/auth/session/refresh",
                "/auth/session/logout"
        );
    }
}
