package dev.dong4j.zeka.starter.launcher.autoconfigure;

import dev.dong4j.zeka.kernel.autoconfigure.ConfigFileWatcherAutoConfiguration;
import dev.dong4j.zeka.kernel.common.config.refresh.ConfigChangedHandler;
import dev.dong4j.zeka.kernel.common.config.refresh.ConfigFileWatcherCustomizer;
import dev.dong4j.zeka.kernel.common.config.refresh.ConfigFileWatcherRunner;
import dev.dong4j.zeka.kernel.common.config.refresh.DynamicConfigLoader;
import dev.dong4j.zeka.kernel.common.constant.App;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.ResolvableType;
import org.springframework.core.env.StandardEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

/** 配置监听器装配回归：内核初始化器不能强制要求未引入的 Launcher 能力。 */
class ConfigFileWatcherWiringRegressionTest {
    @TempDir
    Path configDirectory;

    /** 没有 runner 的应用仍应正常启动，避免条件与方法依赖互相矛盾。 */
    @Test
    void missingRunnerDoesNotPreventStartup() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ConfigFileWatcherAutoConfiguration.class))
            .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean("configFileWatcherSmartInit"));
    }

    /** 业务提供 runner 时，应先定制再启动，且复用同一个实例。 */
    @Test
    void businessRunnerIsCustomizedAndStartedOnce() {
        List<String> calls = new ArrayList<>();
        RecordingRunner supplied = new RecordingRunner(calls);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ConfigFileWatcherAutoConfiguration.class))
            .withBean(ConfigFileWatcherRunner.class, () -> supplied)
            .withBean(ConfigFileWatcherCustomizer.class, () -> runner -> calls.add("customize"))
            .run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(ConfigFileWatcherRunner.class);
                assertThat(context.getBean(ConfigFileWatcherRunner.class)).isSameAs(supplied);
                assertThat(calls).containsExactly("customize", "start");
            });
    }

    /** 组合真实 Launcher 自动配置，验证 runner 定义在初始化器条件判定之前可见。 */
    @Test
    void launcherDefaultRunnerStartsAfterCustomization() throws Exception {
        Set<Thread> previousThreads = Thread.getAllStackTraces().keySet();
        String oldStartType = System.setProperty(App.START_TYPE, App.START_SHELL);
        String oldConfigPath = System.setProperty(App.APP_CONFIG_PATH, configDirectory.toString());
        CountingLoader loader = new CountingLoader();
        List<String> calls = new ArrayList<>();
        try {
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                    ConfigFileWatcherAutoConfiguration.class, RefreshScopeAutoConfiguration.class))
                .withBean(DynamicConfigLoader.class, () -> loader)
                .withBean("businessCustomizer", ConfigFileWatcherCustomizer.class, () -> runner -> calls.add("customize"))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ConfigFileWatcherRunner.class)
                        .hasBean("configFileWatcherSmartInit");
                    assertThat(calls).containsExactly("customize");
                    assertThat(loader.loads).isEqualTo(1);
                });
        } finally {
            // 监听器尚无关闭 API，测试只中断本用例创建的 watcher，不影响已有线程。
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if (!previousThreads.contains(thread) && "refresh-scope-watcher".equals(thread.getName())) {
                    thread.interrupt();
                    thread.join(1000);
                }
            }
            restoreProperty(App.START_TYPE, oldStartType);
            restoreProperty(App.APP_CONFIG_PATH, oldConfigPath);
        }
    }

    /** 无定制器也是合法配置，不应因可选列表为空而跳过启动。 */
    @Test
    void businessRunnerStartsWithoutCustomizers() {
        List<String> calls = new ArrayList<>();
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ConfigFileWatcherAutoConfiguration.class))
            .withBean(ConfigFileWatcherRunner.class, () -> new RecordingRunner(calls))
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(calls).containsExactly("start");
            });
    }

    /** 还原本用例的路径设置，不将测试临时目录遗留给后续模块。 */
    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    /** 替代实际文件系统读取，计数观察真实默认 runner 的启动结果。 */
    static class CountingLoader extends DynamicConfigLoader {
        int loads;

        /** 不加载作者机器或业务配置。 */
        CountingLoader() {
            super(new StandardEnvironment());
        }

        /** 启动只需一个空配置快照。 */
        @Override
        public Map<String, Object> loadCurrentEnvironmentConfig() {
            loads++;
            return Map.of();
        }
    }

    /** 业务自定义 runner 的测试实现，通过生命周期入口观察调用顺序。 */
    static class RecordingRunner extends ConfigFileWatcherRunner {
        private final List<String> calls;

        /** 业务实现不启动后台线程。 */
        RecordingRunner(List<String> calls) {
            super(new CountingLoader(), new StaticListableBeanFactory().getBeanProvider(
                ResolvableType.forClassWithGenerics(List.class, ConfigChangedHandler.class)));
            this.calls = calls;
        }

        /** 记录公共启动入口，验证自动配置只调用一次。 */
        @Override
        public void start() {
            calls.add("start");
        }
    }
}
