package dev.dong4j.zeka.starter.mybatis.autoconfigure;

import com.alibaba.druid.pool.DruidDataSource;
import com.alibaba.druid.wall.WallConfig;
import com.alibaba.druid.wall.WallFilter;
import dev.dong4j.zeka.kernel.common.constant.App;
import dev.dong4j.zeka.starter.mybatis.spi.DruidLauncherInitiation;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.util.ClassUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Druid 自动配置回归：以真实 H2 JDBC 验证防火墙在执行第二条语句之前拒绝写入。 */
class DruidConfigurationRegressionTest {
    /** 使用 starter 实际发布的 Boot 3 自动配置入口，不手工补入旧 spring.factories 配置。 */
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(druidAutoConfigurations())
        .withInitializer(context -> context.getEnvironment().getPropertySources()
            .addLast(new MapPropertySource("druid-launcher-defaults", launcherDefaults())))
        .withPropertyValues("spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL",
            "spring.datasource.username=sa", "spring.datasource.password=",
            "spring.datasource.driver-class-name=org.h2.Driver");

    /** 默认策略必须作用到实际连接池，不能只检查一个未被使用的 WallConfig。 */
    @Test
    void defaultPolicyRejectsMultipleStatementsBeforeWriting() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(DruidDataSource.class);
            assertMultipleStatementPolicy(context.getBean(DataSource.class), false);
        });
    }

    /** 原生配置的显式开关必须改变真实 SQL 结果，而非只改变属性对象。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void explicitMultipleStatementPolicyIsBound(boolean allowed) {
        runner.withPropertyValues("spring.datasource.druid.filter.wall.config.multi-statement-allow=" + allowed)
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertMultipleStatementPolicy(context.getBean(DataSource.class), allowed);
            });
    }

    /** 用户提供的 WallConfig 优先，默认配置不能再创建一个竞争实例。 */
    @Test
    void businessWallConfigControlsActualPool() {
        WallConfig custom = new WallConfig();
        custom.setMultiStatementAllow(true);
        runner.withBean("businessWallConfig", WallConfig.class, () -> custom).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(WallConfig.class);
            assertThat(context.getBean(WallConfig.class)).isSameAs(custom);
            assertMultipleStatementPolicy(context.getBean(DataSource.class), true);
        });
    }

    /** 用户自行接管过滤器时，不应追加一层使用默认策略的 WallFilter。 */
    @Test
    void businessWallFilterControlsActualPool() {
        WallConfig config = new WallConfig();
        config.setMultiStatementAllow(true);
        WallFilter custom = new WallFilter();
        custom.setConfig(config);
        runner.withBean("businessWallFilter", WallFilter.class, () -> custom).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(WallFilter.class);
            assertThat(context.getBean(DruidDataSource.class).getProxyFilters().stream()
                .filter(WallFilter.class::isInstance).toList()).containsExactly(custom);
            assertMultipleStatementPolicy(context.getBean(DataSource.class), true);
        });
    }

    /** 业务数据源仍令原生池配置退让，不强行替换其他连接池或注入 Druid 过滤器。 */
    @Test
    void businessDataSourceIsPreserved() {
        DataSource custom = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "");
        runner.withBean("businessDataSource", DataSource.class, () -> custom).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(DataSource.class).doesNotHaveBean(DruidDataSource.class);
            assertThat(context.getBean(DataSource.class)).isSameAs(custom);
            assertMultipleStatementPolicy(custom, true);
        });
    }

    /** 保留原生禁用入口；此时由业务自行承担 SQL 防护。 */
    @Test
    void explicitWallDisableIsRespected() {
        runner.withPropertyValues("spring.datasource.druid.filter.wall.enabled=false").run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(WallFilter.class);
            assertThat(context.getBean(DruidDataSource.class).getProxyFilters()).noneMatch(WallFilter.class::isInstance);
            assertMultipleStatementPolicy(context.getBean(DataSource.class), true);
        });
    }

    /** 已有 filters 简写不能追加一个不读取业务 WallConfig 的重复防火墙。 */
    @Test
    void legacyFilterNamesKeepExplicitPolicy() {
        runner.withPropertyValues("spring.datasource.druid.filters=stat,wall,slf4j",
            "spring.datasource.druid.filter.wall.config.multi-statement-allow=true").run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean(DruidDataSource.class).getProxyFilters().stream()
                    .filter(WallFilter.class::isInstance).toList()).hasSize(1);
                assertMultipleStatementPolicy(context.getBean(DataSource.class), true);
            });
    }

    /** 单语句始终正常，拒绝多语句时两次额外写入都不能发生。 */
    private static void assertMultipleStatementPolicy(DataSource dataSource, boolean allowed) throws SQLException {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("create table guarded_druid(id integer primary key)");
            assertThat(statement.executeUpdate("insert into guarded_druid values (0)")).isEqualTo(1);
            String multiple = "insert into guarded_druid values (1); insert into guarded_druid values (2)";
            if (allowed) {
                statement.execute(multiple);
            } else {
                SQLException failure = assertThrows(SQLException.class, () -> statement.execute(multiple));
                assertThat(failure.getMessage()).contains("multi-statement not allow");
            }
            try (var result = statement.executeQuery("select count(*) from guarded_druid")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isEqualTo(allowed ? 3 : 1);
            }
        }
    }

    /** 读取原生 imports 可同时发现 Boot 2 starter 未向 Boot 3 发布自动配置的问题。 */
    private static AutoConfigurations druidAutoConfigurations() {
        List<Class<?>> classes = new ArrayList<>(List.of(DruidAutoConfiguration.class, DataSourceAutoConfiguration.class));
        ClassLoader loader = DruidConfigurationRegressionTest.class.getClassLoader();
        for (String candidate : ImportCandidates.load(AutoConfiguration.class, loader)) {
            if (candidate.startsWith("com.alibaba.druid.") && candidate.endsWith("DruidDataSourceAutoConfigure")) {
                classes.add(ClassUtils.resolveClassName(candidate, loader));
            }
        }
        return AutoConfigurations.of(classes.toArray(Class<?>[]::new));
    }

    /** 绕开只供框架 JUnit 启动器使用的跳过标记，并在读取默认值后立即还原系统属性。 */
    static Map<String, Object> launcherDefaults() {
        String previous = System.getProperty(App.START_TYPE);
        System.clearProperty(App.START_TYPE);
        try {
            return new DruidLauncherInitiation().setDefaultProperties(new StandardEnvironment(), "druid-regression", false);
        } finally {
            if (previous == null) {
                System.clearProperty(App.START_TYPE);
            } else {
                System.setProperty(App.START_TYPE, previous);
            }
        }
    }
}
