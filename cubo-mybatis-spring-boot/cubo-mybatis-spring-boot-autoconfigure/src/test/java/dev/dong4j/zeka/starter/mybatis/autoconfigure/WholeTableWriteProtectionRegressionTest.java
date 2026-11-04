package dev.dong4j.zeka.starter.mybatis.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** MyBatis 自动配置回归：从真实 Mapper 入口验证全表写入不会修改测试数据库。 */
class WholeTableWriteProtectionRegressionTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(MybatisAutoConfiguration.class, MybatisPlusAutoConfiguration.class))
        .withUserConfiguration(DatabaseConfiguration.class)
        .withPropertyValues("zeka-stack.mybatis.enable-sensitive=false");

    /** 不同环境的默认配置都必须在写入之前阻止遗漏 WHERE 的 SQL。 */
    @ParameterizedTest
    @ValueSource(strings = {"", "local", "dev", "test", "staging", "prod", "prod,mysql", "production", "custom"})
    void defaultConfigurationBlocksWholeTableWrites(String profiles) {
        runner.withPropertyValues("spring.profiles.active=" + profiles).run(context -> {
            assertThat(context).hasNotFailed();
            WriteMapper mapper = context.getBean(WriteMapper.class);
            assertThat(assertThrows(DataAccessException.class, mapper::updateAll))
                .hasRootCauseMessage("Prohibition of table update operation");
            assertThat(assertThrows(DataAccessException.class, mapper::deleteAll))
                .hasRootCauseMessage("Prohibition of full table deletion");
            assertThat(mapper.count()).isEqualTo(2);
            assertThat(mapper.label(1)).isEqualTo("original");
        });
    }

    /** 暴露给使用方的属性默认值应与实际自动配置一致。 */
    @Test
    void boundPropertiesDescribeEnabledDefault() {
        runner.run(context -> assertThat(context.getBean(MybatisProperties.class).isEnableSqlExplainInterceptor()).isTrue());
    }

    /** 显式关闭仅停用框架默认保护，保留已确认的整表维护入口。 */
    @Test
    void explicitFalseAllowsWholeTableMaintenance() {
        runner.withPropertyValues("spring.profiles.active=prod", "zeka-stack.mybatis.enable-sql-explain-interceptor=false")
            .run(context -> {
                assertThat(context).hasNotFailed().doesNotHaveBean(BlockAttackInnerInterceptor.class);
                assertThat(context.getBean(MybatisProperties.class).isEnableSqlExplainInterceptor()).isFalse();
                WriteMapper mapper = context.getBean(WriteMapper.class);
                assertThat(mapper.updateAll()).isEqualTo(2);
                assertThat(mapper.label(1)).isEqualTo("changed");
                assertThat(mapper.deleteAll()).isEqualTo(2);
                assertThat(mapper.count()).isZero();
            });
    }

    /** 有明确条件的更新和删除仍由数据库执行，不影响正常批量操作。 */
    @Test
    void conditionalWritesRemainAllowed() {
        runner.withPropertyValues("spring.profiles.active=prod").run(context -> {
            WriteMapper mapper = context.getBean(WriteMapper.class);
            assertThat(mapper.updateOne(1)).isEqualTo(1);
            assertThat(mapper.label(1)).isEqualTo("changed");
            assertThat(mapper.label(2)).isEqualTo("original");
            assertThat(mapper.deleteOne(1)).isEqualTo(1);
            assertThat(mapper.count()).isEqualTo(1);
        });
    }

    /** 业务提供的拦截器始终保留，关闭默认 Bean 不会停用业务自行注册的保护。 */
    @Test
    void customInterceptorKeepsItsProtection() {
        BlockAttackInnerInterceptor custom = new BlockAttackInnerInterceptor();
        runner.withBean("businessWriteProtection", BlockAttackInnerInterceptor.class, () -> custom)
            .withPropertyValues("spring.profiles.active=prod", "zeka-stack.mybatis.enable-sql-explain-interceptor=false")
            .run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(BlockAttackInnerInterceptor.class);
                assertThat(context.getBean(BlockAttackInnerInterceptor.class)).isSameAs(custom);
                WriteMapper mapper = context.getBean(WriteMapper.class);
                assertThrows(DataAccessException.class, mapper::updateAll);
                assertThrows(DataAccessException.class, mapper::deleteAll);
                assertThat(mapper.count()).isEqualTo(2);
            });
    }

    /** 测试 Mapper 仅包含原生 SQL，防止实体填充或业务条件掩盖保护缺失。 */
    interface WriteMapper {
        /** 模拟业务漏写更新条件。 */
        @Update("update guarded_record set label = 'changed'")
        int updateAll();

        /** 模拟业务漏写删除条件。 */
        @Delete("delete from guarded_record")
        int deleteAll();

        /** 普通条件更新不能被保护误拦。 */
        @Update("update guarded_record set label = 'changed' where id = #{id}")
        int updateOne(int id);

        /** 普通条件删除不能被保护误拦。 */
        @Delete("delete from guarded_record where id = #{id}")
        int deleteOne(int id);

        /** 从相同 Mapper 查询，确认拦截发生在执行数据库写入之前。 */
        @Select("select count(*) from guarded_record")
        int count();

        /** 读取一条人工记录，避免只检查执行异常而漏掉数据副作用。 */
        @Select("select label from guarded_record where id = #{id}")
        String label(int id);
    }

    /** 每个上下文独立创建并关闭 H2，测试不访问外部数据源。 */
    @Configuration(proxyBeanMethods = false)
    static class DatabaseConfiguration {
        /** 数据库初始化走 JDBC，仅为随后通过 Mapper 验证保护准备人工数据。 */
        @Bean(destroyMethod = "shutdown")
        EmbeddedDatabase dataSource() {
            EmbeddedDatabase database = new EmbeddedDatabaseBuilder().generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2).build();
            JdbcTemplate jdbc = new JdbcTemplate(database);
            jdbc.execute("create table guarded_record(id integer primary key, label varchar(32))");
            jdbc.update("insert into guarded_record values (1, 'original'), (2, 'original')");
            return database;
        }

        /** 使用自动配置生成的 SqlSessionFactory，防止测试另建拦截链。 */
        @Bean
        MapperFactoryBean<WriteMapper> writeMapper(SqlSessionFactory factory) {
            MapperFactoryBean<WriteMapper> mapper = new MapperFactoryBean<>(WriteMapper.class);
            mapper.setSqlSessionFactory(factory);
            return mapper;
        }
    }
}
