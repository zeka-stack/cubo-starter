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
    }

    /** 开启内置认证但未提供密钥，必须在启动阶段说明缺少的配置项。 */
    @Test
    void enabledJwtRequiresKeyAtStartup() {
        runner.withPropertyValues("zeka-stack.rest.jwt.enabled=true").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("zeka-stack.rest.jwt.signing-key");
        });
    }

    /** 网关接入方的自定义服务优先于内置 JWT，不要求无关密钥。 */
    @Test
    void customServiceOverridesJwtAndFeedsFilter() {
        CurrentUserService custom = new CurrentUserService() {
            @Override
            public CurrentUser getCurrentUser(String token) {
                return AuthorizationUser.builder().id(42L).tenantId(7L).build();
            }
        };
        runner.withBean(CurrentUserService.class, () -> custom)
            .withPropertyValues("zeka-stack.rest.jwt.enabled=true", "zeka-stack.rest.enable-global-parameter-filter=true")
            .run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(CurrentUserService.class);
                assertThat(context.getBean(CurrentUserService.class)).isSameAs(custom);
                FilterRegistrationBean<?> registration = context.getBean(FILTER_BEAN, FilterRegistrationBean.class);
                MockHttpServletRequest request = new MockHttpServletRequest();
                request.addHeader("X-Client-Token", "gateway-session");
                registration.getFilter().doFilter(request, new MockHttpServletResponse(), (req, res) ->
                    assertEquals("42", req.getParameter("currentUserId")));
            });
    }

    /** 有效密钥配置能够创建内置验证器，无需业务自定义 Bean。 */
    @Test
    void configuredJwtStarts() {
        runner.withPropertyValues("zeka-stack.rest.jwt.enabled=true",
            "zeka-stack.rest.jwt.signing-key=" + "k".repeat(64))
            .run(context -> assertThat(context).hasNotFailed().hasSingleBean(CurrentUserService.class));
    }
}
