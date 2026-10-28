package dev.dong4j.zeka.starter.rest.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dong4j.zeka.kernel.auth.CurrentUser;
import dev.dong4j.zeka.kernel.auth.entity.AuthorizationUser;
import dev.dong4j.zeka.starter.rest.autoconfigure.servlet.ServletAutoConfiguration;
import dev.dong4j.zeka.starter.rest.autoconfigure.servlet.ServletWebAutoConfiguration;
import dev.dong4j.zeka.starter.rest.support.CurrentUserService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** 验证真实 Servlet 自动配置条件，防止属性默认值与注册默认值不一致。 */
class ServletIdentityConfigurationRegressionTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ServletAutoConfiguration.class, ServletWebAutoConfiguration.class))
        .withBean(ObjectMapper.class, ObjectMapper::new)
        .withPropertyValues("spring.profiles.active=prod");
    private static final String FILTER_BEAN = "globalParameterFilterFilterRegistrationBean";

    /** 未设置开关时默认不注册身份参数注入过滤器。 */
    @Test
    void filterIsDisabledByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(FILTER_BEAN);
            assertThat(context.getBean(CurrentUserService.class).getCurrentUser("unverified")).isNull();
        });
    }

    /** 显式关闭时不注册。 */
    @Test
    void explicitFalseDisablesFilter() {
        runner.withPropertyValues("zeka-stack.rest.enable-global-parameter-filter=false")
            .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(FILTER_BEAN));
    }

    /** 显式开启后才注册。 */
    @Test
    void explicitTrueEnablesFilter() {
        runner.withPropertyValues("zeka-stack.rest.enable-global-parameter-filter=true")
            .run(context -> assertThat(context).hasNotFailed().hasBean(FILTER_BEAN));
