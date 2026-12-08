package com.liteerp.framework.config;

import com.liteerp.framework.security.JwtAuthFilter;
import com.liteerp.framework.security.JwtTokenProvider;
import jakarta.servlet.DispatcherType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * 安全配置。
 * 无状态 JWT + 路径级放行；细粒度权限由 @PreAuthorize + 菜单权限码控制。
 */
@Slf4j
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private static final String[] WHITE_LIST = {
            "/api/auth/login",
            "/api/public/**",
            // 对外接入：凭据在控制器内校验，不能先被 JWT 过滤器 401 掉
            "/api/cs/openapi/**",
            "/doc.html",
            "/webjars/**",
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/swagger-resources/**",
            "/actuator/health"
    };

    @Value("${liteerp.cors.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
    private String allowedOrigins;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public JwtAuthFilter jwtAuthFilter(JwtTokenProvider provider,
                                       org.springframework.beans.factory.ObjectProvider<com.liteerp.framework.security.AuthorityRefresher> refresher) {
        return new JwtAuthFilter(provider, refresher);
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtAuthFilter jwtAuthFilter) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(reg -> reg
                        // 异步派发（SSE/DeferredResult）与错误页派发不再走鉴权：
                        // 这两次派发时 SecurityContext 已不在，响应也已提交，再判权限只会抛
                        // AccessDenied 并盖掉真实结果
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(WHITE_LIST).permitAll()
                        // 指标里有 SQL 耗时、连接池、JVM 细节，只给管理员看
                        .requestMatchers("/actuator/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, resp, ex) -> {
                            resp.setStatus(401);
                            resp.setContentType("application/json;charset=UTF-8");
                            resp.getWriter().write(json(401, "未登录或登录已过期"));
                        })
                        .accessDeniedHandler((req, resp, ex) -> {
                            // 权限码随 JWT 下发，改完角色权限旧 token 里还是旧集合：
                            // 记下是谁、访问了什么，才能在事后分清"没授权"和"没重新登录"
                            log.warn("拒绝访问 {} {}，当前账号 {}", req.getMethod(), req.getRequestURI(),
                                    com.liteerp.framework.security.SecurityUtils.currentUsername());
                            resp.setStatus(403);
                            resp.setContentType("application/json;charset=UTF-8");
                            resp.getWriter().write(json(403, "无访问权限"));
                        }))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable());
        return http.build();
    }

    /** 安全过滤器在 MVC 之外，拿不到 Result 序列化，手工拼一份并带上 traceId。 */
    private static String json(int code, String msg) {
        String traceId = com.liteerp.common.context.TraceContext.get();
        String suffix = traceId == null ? "" : ",\"traceId\":\"" + traceId + "\"";
        return "{\"code\":" + code + ",\"msg\":\"" + msg + "\",\"data\":null" + suffix + "}";
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOriginPatterns(Arrays.asList(allowedOrigins.split(",")));
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        // 不放开全部请求头：收敛到前端实际用到的几个，避免配合凭据把任意头反射回浏览器
        cfg.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "X-CS-Key"));
        cfg.setAllowCredentials(true);
        cfg.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }
}
