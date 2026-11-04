package dev.dong4j.zeka.starter.launcher.spi;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.BeanDefinitionOverrideException;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 启动器覆盖策略回归：让 Spring Boot 实际绑定默认属性并注册两个同名业务 Bean。 */
class BeanOverridePolicyRegressionTest {
    private static final String CONFIG_LOCATION = "--spring.config.location=optional:classpath:/bean-override-regression-absent/";

    /** 默认配置必须在启动阶段报告冲突，不能静默选择后注册的 Bean。 */
    @Test
    void duplicateBeanNamesFailByDefault() {
        assertThrows(BeanDefinitionOverrideException.class, () -> conflictingApplication(null));
    }

    /** 业务显式禁止覆盖与默认策略一致，启动失败不能被其他默认值吞掉。 */
    @Test
    void explicitFalseRejectsDuplicateNames() {
        assertThrows(BeanDefinitionOverrideException.class, () -> conflictingApplication("false"));
    }

    /** 命令行与业务配置源均可显式恢复兼容模式，后注册定义实际生效。 */
    @ParameterizedTest
    @ValueSource(strings = {"command-line", "environment"})
    void explicitTrueAllowsLegacyOverride(String source) {
        if ("command-line".equals(source)) {
            assertThat(conflictingApplication("true")).isEqualTo("second");
            return;
        }
        SpringApplication application = application(FirstConfiguration.class, SecondConfiguration.class);
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("business-configuration", Map.of(
            "spring.main.allow-bean-definition-overriding", "true")));
        application.setEnvironment(environment);
        try (var context = application.run(CONFIG_LOCATION)) {
            assertThat(context.getBean("conflictingService", String.class)).isEqualTo("second");
        }
    }

    /** 没有冲突的应用无需新增兼容配置即可启动。 */
    @Test
    void uniqueBeanNamesStartNormally() {
        try (var context = application(FirstConfiguration.class).run(CONFIG_LOCATION)) {
            assertThat(context.getBean("conflictingService", String.class)).isEqualTo("first");
        }
    }

    /** 正常的 MissingBean 扩展模式不依赖全局覆盖，业务 Bean 继续优先。 */
    @Test
    void conditionalDefaultBacksOffForBusinessBean() {
        try (var context = application(BusinessConfiguration.class).run(CONFIG_LOCATION)) {
            assertThat(context.getBeansOfType(String.class)).containsExactlyEntriesOf(Map.of("businessService", "business"));
        }
    }

    /** 即使旧策略意外成功启动，红测试也及时关闭上下文。 */
    private static String conflictingApplication(String explicitPolicy) {
        String[] args = explicitPolicy == null ? new String[]{CONFIG_LOCATION}
            : new String[]{CONFIG_LOCATION, "--spring.main.allow-bean-definition-overriding=" + explicitPolicy};
        try (var context = application(FirstConfiguration.class, SecondConfiguration.class).run(args)) {
            return context.getBean("conflictingService", String.class);
        }
    }

    /** 仅保留 Boot 自身监听器，避免测试执行框架发布、端口调整及其他应用生命周期副作用。 */
    private static SpringApplication application(Class<?>... sources) {
        SpringApplication application = new SpringApplication(sources);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);
        application.setRegisterShutdownHook(false);
        application.setListeners(application.getListeners().stream()
            .filter(listener -> listener.getClass().getName().startsWith("org.springframework.")).toList());
        application.setInitializers(List.of());
        application.setDefaultProperties(new SubLauncherInitiation()
            .setDefaultProperties(new StandardEnvironment(), "bean-override-regression", false));
        return application;
    }

    /** 第一个业务配置提供同名 Bean，模拟两个依赖模块之间的命名冲突。 */
    @Configuration(proxyBeanMethods = false)
    static class FirstConfiguration {
        /** 简单值足以区分发生覆盖时实际生效的定义。 */
        @Bean
        String conflictingService() {
            return "first";
        }
    }

    /** 第二个配置使用相同名称，不能被默认覆盖策略悄悄吞掉。 */
    @Configuration(proxyBeanMethods = false)
    static class SecondConfiguration {
        /** 显式兼容模式下会被选择的后注册定义。 */
        @Bean
        String conflictingService() {
            return "second";
        }
    }

    /** 用真实 Boot 自动配置顺序验证条件扩展，不开启全局覆盖。 */
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(DefaultServiceConfiguration.class)
    static class BusinessConfiguration {
        /** 业务已有的同类型服务应令默认 Bean 退让。 */
        @Bean
        String businessService() {
            return "business";
        }
    }

    /** 模拟组件常规扩展点，仅在业务没有提供服务时创建默认实例。 */
    @AutoConfiguration
    static class DefaultServiceConfiguration {
        /** 条件 Bean 的兼容性与同名强制覆盖相互独立。 */
        @Bean
        @ConditionalOnMissingBean(String.class)
        String defaultService() {
            return "default";
        }
    }
}
