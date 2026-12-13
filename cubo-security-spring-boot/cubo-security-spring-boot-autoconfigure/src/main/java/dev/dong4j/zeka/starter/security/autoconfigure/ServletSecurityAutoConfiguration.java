package dev.dong4j.zeka.starter.security.autoconfigure;

import dev.dong4j.zeka.starter.security.support.DynamicIgnoreUrl;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Servlet 安全过滤链装配(Spring Security 6 lambda DSL).
 *
 * <p>基线: CSRF 关闭(JWT 无状态) + STATELESS 会话 + 放行名单 permitAll +
 * OPTIONS 预检放行. 默认 anyRequest().permitAll()(透传模式): 认证与授权由
 * domi-auth-spring-boot 的 MVC 拦截器执行, 过滤链只做基线治理,
 * 避免无认证机制时请求被过滤链误杀.</p>
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @since 1.0.0
 */
@AutoConfiguration
@ConditionalOnClass(EnableWebSecurity.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ServletSecurityAutoConfiguration {

    /**
     * 安全过滤链.
     *
     * @param http          HttpSecurity
     * @param dynamicIgnoreUrl 统一放行名单
     * @return SecurityFilterChain
     * @throws Exception 装配失败
     */
    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   DynamicIgnoreUrl dynamicIgnoreUrl) throws Exception {
        String[] permitAll = dynamicIgnoreUrl.getAllIgnoreUrlList().toArray(new String[0]);
        http.csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeRequests(auth -> auth
                .requestMatchers(HttpMethod.OPTIONS).permitAll()
                .requestMatchers(permitAll).permitAll()
                // 透传模式: 认证由 domi-auth 拦截器负责, 过滤链不拦截
                .anyRequest().permitAll());
        return http.build();
    }
}
