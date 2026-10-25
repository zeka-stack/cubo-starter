package dev.dong4j.zeka.starter.security.autoconfigure;

import dev.dong4j.zeka.kernel.autoconfigure.condition.ConditionalOnEnabled;
import dev.dong4j.zeka.kernel.common.start.ZekaAutoConfiguration;
import dev.dong4j.zeka.starter.security.support.DynamicIgnoreUrl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * 安全组件自动装配: 注册统一放行名单持有者.
 *
 * <p>Servlet 过滤链装配见 {@link ServletSecurityAutoConfiguration}
 * (需类路径存在 Spring Security).</p>
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @since 1.0.0
 */
@Slf4j
@AutoConfiguration
@EnableConfigurationProperties(SecurityProperties.class)
@ConditionalOnEnabled(value = "security")
public class SecurityAutoConfiguration implements ZekaAutoConfiguration {

    /**
     * 统一放行名单持有者(@ConditionalOnMissingBean 供配置中心实现替换为动态版本).
     *
     * @param properties 安全配置
     * @return DynamicIgnoreUrl
     */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
    public DynamicIgnoreUrl dynamicIgnoreUrl(SecurityProperties properties) {
        return new DynamicIgnoreUrl(properties.getIgnoreUrl());
    }
}
