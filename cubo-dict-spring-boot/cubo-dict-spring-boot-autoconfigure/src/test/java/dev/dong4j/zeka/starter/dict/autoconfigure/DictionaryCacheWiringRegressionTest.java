package dev.dong4j.zeka.starter.dict.autoconfigure;

import dev.dong4j.zeka.starter.dict.cache.DictionaryCache;
import dev.dong4j.zeka.starter.dict.cache.DictionaryCachePreloader;
import dev.dong4j.zeka.starter.dict.cache.impl.MemoryDictionaryCache;
import dev.dong4j.zeka.starter.dict.cache.impl.NoOpDictionaryCache;
import dev.dong4j.zeka.starter.dict.dao.DictionaryTypeMapper;
import dev.dong4j.zeka.starter.dict.dao.DictionaryValueMapper;
import dev.dong4j.zeka.starter.dict.entity.po.DictionaryType;
import dev.dong4j.zeka.starter.dict.entity.po.DictionaryValue;
import dev.dong4j.zeka.starter.dict.event.DictionaryEventPublisher;
import dev.dong4j.zeka.starter.dict.service.DictionaryService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 字典自动配置回归：验证属性默认值在真实 Bean 装配中生效。 */
class DictionaryCacheWiringRegressionTest {
    private final DictionaryTypeMapper types = mock(DictionaryTypeMapper.class);
    private final DictionaryValueMapper values = mock(DictionaryValueMapper.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(DictAutoConfiguration.class))
        .withBean(DictionaryTypeMapper.class, () -> types)
        .withBean(DictionaryValueMapper.class, () -> values)
        .withBean(DictionaryEventPublisher.class, () -> new DictionaryEventPublisher(event -> { }));

    /** 默认配置应提供一个内存缓存，不能要求业务重复声明默认值才能启动。 */
    @Test
    void defaultConfigurationCreatesMemoryCache() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(DictionaryCache.class);
            assertThat(context.getBean(DictionaryCache.class)).isInstanceOf(MemoryDictionaryCache.class);
        });
    }

    /** 默认预热必须真正读取数据库边界并填入缓存，避免异常被内部捕获后误报通过。 */
    @Test
    void defaultPreloadActuallyPopulatesCache() {
        DictionaryValue enabled = prepareDatabase();
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(DictionaryCachePreloader.class);
            context.getBean(DictionaryCachePreloader.class).run(new DefaultApplicationArguments());
            assertThat(context.getBean(DictionaryCache.class).get("state")).containsExactly(enabled);
            assertThat(context.getBean(DictionaryService.class).getDictionaryValues("state")).containsExactly(enabled);
            verify(types, times(1)).selectList(any());
            verify(values, times(1)).selectList(any());
        });
    }

    /** 显式 memory/true 与默认装配行为相同。 */
    @Test
    void explicitMemoryAndPreloadPopulateCache() {
        DictionaryValue enabled = prepareDatabase();
        runner.withPropertyValues("zeka-stack.dict.cache-type=memory", "zeka-stack.dict.preload-cache=true").run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(DictionaryCache.class);
            context.getBean(DictionaryCachePreloader.class).run(new DefaultApplicationArguments());
            assertThat(context.getBean(DictionaryCache.class).get("state")).containsExactly(enabled);
        });
    }

    /** none 虽允许注册预热入口，但运行时必须跳过所有预热查询。 */
    @Test
    void noneCacheSkipsPreloadQueries() {
        runner.withPropertyValues("zeka-stack.dict.cache-type=none").run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(DictionaryCache.class);
            assertThat(context.getBean(DictionaryCache.class)).isInstanceOf(NoOpDictionaryCache.class);
            context.getBean(DictionaryCachePreloader.class).run(new DefaultApplicationArguments());
            verifyNoInteractions(types, values);
        });
    }

    /** 业务缓存 Bean 优先，默认缓存及其预热不应形成第二套实例。 */
    @Test
    void customCacheReceivesPreloadedData() {
        DictionaryValue enabled = prepareDatabase();
        MemoryDictionaryCache supplied = new MemoryDictionaryCache(60);
        runner.withBean("businessCache", DictionaryCache.class, () -> supplied).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(DictionaryCache.class);
            assertThat(context.getBean(DictionaryCache.class)).isSameAs(supplied);
            context.getBean(DictionaryCachePreloader.class).run(new DefaultApplicationArguments());
            assertThat(supplied.get("state")).containsExactly(enabled);
        });
    }

    /** 显式关闭预热后保持按需查询，启动期不访问数据库边界。 */
    @Test
    void preloadCanBeDisabled() {
        runner.withPropertyValues("zeka-stack.dict.preload-cache=false").run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(DictionaryCache.class).doesNotHaveBean(DictionaryCachePreloader.class);
            verifyNoInteractions(types, values);
        });
    }

    /** 关闭整个组件时不创建缓存、服务及预热器。 */
    @Test
    void componentCanBeDisabled() {
        runner.withPropertyValues("zeka-stack.dict.enabled=false").run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(DictionaryCache.class)
                .doesNotHaveBean(DictionaryService.class).doesNotHaveBean(DictionaryCachePreloader.class);
            verifyNoInteractions(types, values);
        });
    }

    /** 仅替代数据库 Mapper，服务、缓存和预热器都使用真实实现。 */
    private DictionaryValue prepareDatabase() {
        DictionaryType type = new DictionaryType().setCode("state").setName("State");
        DictionaryValue enabled = new DictionaryValue().setTypeCode("state").setCode("enabled").setName("Enabled");
        when(types.selectList(any())).thenReturn(List.of(type));
        when(values.selectList(any())).thenReturn(List.of(enabled));
        return enabled;
    }
}
