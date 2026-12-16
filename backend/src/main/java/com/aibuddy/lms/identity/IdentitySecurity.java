package com.aibuddy.lms.identity;

import java.io.IOException;
import java.io.Serializable;
import java.security.Principal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class IdentitySecurity {
    public record SessionIdentity(long id, long generation, String email) implements Principal, Serializable {
        @Override
        public String getName() {
            return email;
        }
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication
    static class WebSecurity {
        private static final String AUTH = "/api/v1/auth/";

        @Bean
        DefaultCookieSerializer identityCookie(@Value("${server.servlet.session.cookie.secure:true}") boolean secure) {
            var cookie = new DefaultCookieSerializer();
            cookie.setCookieName("AI_BUDDY_SESSION");
            cookie.setCookiePath("/");
            cookie.setUseSecureCookie(secure);
            cookie.setUseHttpOnlyCookie(true);
            cookie.setSameSite("Lax");
            return cookie;
        }

        @Bean
        HttpSessionSecurityContextRepository securityContexts() {
            return new HttpSessionSecurityContextRepository();
        }

        @Bean
        HttpSessionCsrfTokenRepository csrfTokens() {
            return new HttpSessionCsrfTokenRepository();
        }

        @Bean
        SecurityFilterChain identityFilterChain(HttpSecurity http, IdentityStore store,
                                                HttpSessionSecurityContextRepository contexts,
                                                HttpSessionCsrfTokenRepository csrf) throws Exception {
            return http
                    .securityContext(security -> security.securityContextRepository(contexts))
                    .csrf(protection -> protection.csrfTokenRepository(csrf)
                            .ignoringRequestMatchers("/api/v1/webhooks/zoom"))
                    .requestCache(cache -> cache.disable())
                    .logout(logout -> logout.disable())
                    .exceptionHandling(errors -> errors.authenticationEntryPoint(
                            (request, response, exception) -> response.setStatus(HttpServletResponse.SC_UNAUTHORIZED)))
                    .authorizeHttpRequests(auth -> auth
                            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/liveness",
                                    "/actuator/health/readiness", AUTH + "csrf").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/v1/courses", "/api/v1/courses/*", "/api/v1/courses/*/thumbnail").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/v1/certificates/verify").permitAll()
                             .requestMatchers(HttpMethod.GET, "/api/v1/maintenance/active").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/webhooks/zoom").permitAll()
                            .requestMatchers(HttpMethod.POST, AUTH + "register", AUTH + "verify-email",
                                    AUTH + "resend-verification", AUTH + "login", AUTH + "activate-teacher", AUTH + "activate-admin",
                                    AUTH + "forgot-password", AUTH + "reset-password",
                                    AUTH + "google/challenge", AUTH + "google").permitAll()
                            .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                            .requestMatchers("/api/v1/student/**").hasRole("STUDENT")
                            .requestMatchers("/api/v1/teacher/**").hasRole("TEACHER")
                            .anyRequest().authenticated())
                    .addFilterBefore(new SessionVersionFilter(store), AnonymousAuthenticationFilter.class)
                    .build();
        }
    }

    private static final class SessionVersionFilter extends OncePerRequestFilter {
        private final IdentityStore store;

        private SessionVersionFilter(IdentityStore store) {
            this.store = store;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.getPrincipal() instanceof SessionIdentity identity
                    && store.activeSession(identity.id(), identity.generation()).isEmpty()) {
                var session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
            }
            chain.doFilter(request, response);
        }
    }
}
