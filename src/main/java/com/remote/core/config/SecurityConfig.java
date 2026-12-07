package com.remote.core.config;

import com.remote.auth.security.JwtFilter;
import com.remote.core.exception.ApiErrorResponse;
import com.remote.core.repository.UserRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final UserRepository userRepository;

    public SecurityConfig(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Bean
    public UserDetailsService userDetailsService() {
        return email ->
                userRepository.findByEmail(email)
                        .orElseThrow(() ->
                                new UsernameNotFoundException("User not found")
                        );
    }

    @Bean
    public FilterRegistrationBean<JwtFilter> jwtFilterRegistration(
            JwtFilter jwtFilter
    ) {
        FilterRegistrationBean<JwtFilter> registration =
                new FilterRegistrationBean<>(jwtFilter);

        registration.setEnabled(false);

        return registration;
    }

    @Bean
    public SecurityFilterChain filterChain(
            HttpSecurity http,
            JwtFilter jwtFilter,
            ObjectMapper objectMapper
    ) throws Exception {

        http
                .csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, exception) ->
                                writeError(
                                        request,
                                        response,
                                        objectMapper,
                                        HttpStatus.UNAUTHORIZED,
                                        "AUTHENTICATION_REQUIRED",
                                        "Требуется авторизация"
                                )
                        )
                        .accessDeniedHandler((request, response, exception) ->
                                writeError(
                                        request,
                                        response,
                                        objectMapper,
                                        HttpStatus.FORBIDDEN,
                                        "ACCESS_DENIED",
                                        "Доступ запрещён"
                                )
                        )
                )
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                        .permitAll()

                        .requestMatchers(
                                HttpMethod.POST,
                                "/auth/register",
                                "/auth/resend-verification",
                                "/auth/verify-email",
                                "/auth/login",
                                "/auth/forgot-password",
                                "/auth/reset-password",
                                "/auth/session/login",
                                "/auth/session/refresh",
                                "/auth/session/logout"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/files/download/*",
                                "/ws/agent",
                                "/ws/client"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.PATCH,
                                "/agent/pc/name"
                        ).permitAll()

                        .requestMatchers(
                                "/api/files/download/**",
                                "/agent/**",
                                "/ws/**"
                        ).denyAll()

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/files/upload",
                                "/auth/change-password",
                                "/auth/device-credentials/*",
                                "/auth/device-credentials/*/rotate"
                        ).authenticated()

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/history",
                                "/auth/logs"
                        ).authenticated()

                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/auth/device-credentials/*"
                        ).authenticated()

                        .requestMatchers(
                                HttpMethod.GET,
                                "/pcs",
                                "/pcs/*"
                        ).authenticated()

                        .requestMatchers(
                                HttpMethod.HEAD,
                                "/pcs",
                                "/pcs/*"
                        ).authenticated()

                        .requestMatchers(
                                HttpMethod.POST,
                                "/pcs/*/sleep",
                                "/pcs/*/wake"
                        ).authenticated()

                        .requestMatchers(
                                "/api/education/**",
                                "/api/support/**"
                        ).authenticated()

                        .anyRequest().denyAll()
                )
                .addFilterBefore(
                        jwtFilter,
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    private void writeError(
            HttpServletRequest request,
            HttpServletResponse response,
            ObjectMapper objectMapper,
            HttpStatus status,
            String code,
            String message
    ) throws IOException {

        response.setStatus(status.value());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");

        ApiErrorResponse error = new ApiErrorResponse(
                status.value(),
                status.getReasonPhrase(),
                code,
                message,
                request.getRequestURI()
        );

        objectMapper.writeValue(
                response.getOutputStream(),
                error
        );
    }
}
