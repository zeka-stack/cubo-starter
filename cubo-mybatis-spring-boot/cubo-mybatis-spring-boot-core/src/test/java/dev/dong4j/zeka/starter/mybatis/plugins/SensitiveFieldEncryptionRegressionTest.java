package dev.dong4j.zeka.starter.mybatis.plugins;

import dev.dong4j.zeka.kernel.common.annotation.SensitiveField;
import dev.dong4j.zeka.kernel.common.util.AesUtils;
import dev.dong4j.zeka.starter.mybatis.base.BasePO;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.executor.resultset.ResultSetHandler;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.scripting.defaults.RawSqlSource;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Options;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 验证 SQL 执行边界使用密文，业务实体在成功、失败和重复调用后仍保持明文。 */
class SensitiveFieldEncryptionRegressionTest {
    private static final String KEY = "k".repeat(16);
    private final SensitiveFieldEncryptIntercepter interceptor = new SensitiveFieldEncryptIntercepter(KEY);

    /** 祖父类字段也必须被处理。 */
    static class Parent extends BasePO<Long, Entity> {
        @SensitiveField
        String inherited = "parent-secret";
    }

    /** 测试实体保留 MyBatis 主键回填语义。 */
    static class Entity extends Parent {
        @SensitiveField
        String secret = "plain-secret";
        @SensitiveField
        String empty;
    }

    /** 只使用 MyBatis 原生映射，验证插件不依赖业务 Mapper 的额外行为。 */
    interface EntityMapper {
        /** 回填数据库生成的主键。 */
        @Insert("insert into sensitive_entity(secret, inherited) values(#{secret}, #{inherited})")
        @Options(useGeneratedKeys = true, keyProperty = "id")
        int insert(Entity entity);

        /** 查询实体交由解密插件恢复明文。 */
        @Select("select id, secret, inherited from sensitive_entity where id = #{id}")
        Entity find(long id);
    }

    /** 构造真实 MyBatis 调用描述，由 mock Executor 模拟数据库边界。 */
    private Invocation invocation(Executor executor, SqlCommandType command, Object parameter) throws Exception {
        Configuration configuration = new Configuration();
        MappedStatement statement = new MappedStatement.Builder(configuration, "test",
            new RawSqlSource(configuration, "test", Object.class), command).build();
        Method update = Executor.class.getMethod("update", MappedStatement.class, Object.class);
        return new Invocation(executor, update, new Object[] {statement, parameter});
    }

    /** 两次保存同一实体时数据库得到可解密的单层密文，主键回填保留。 */
    @Test
    void insertRestoresPlaintextAndPreservesGeneratedId() throws Throwable {
        Entity entity = new Entity();
        Executor executor = mock(Executor.class);
        AtomicReference<String> cipher = new AtomicReference<>();
        when(executor.update(any(), any())).thenAnswer(call -> {
            assertNotEquals("plain-secret", entity.secret);
            assertEquals("plain-secret", AesUtils.decryptToStr(entity.secret, KEY));
            assertEquals("parent-secret", AesUtils.decryptToStr(entity.inherited, KEY));
            assertNull(entity.empty);
            entity.setId(12L);
            cipher.set(entity.secret);
            return 1;
        });
        for (int i = 0; i < 2; i++) {
            assertEquals(1, interceptor.intercept(invocation(executor, SqlCommandType.INSERT, entity)));
            assertEquals("plain-secret", entity.secret);
            assertEquals("parent-secret", entity.inherited);
            assertEquals(12L, entity.getId());
        }
        Entity loaded = new Entity();
        loaded.secret = cipher.get();
        loaded.inherited = null;
        ResultSetHandler resultSetHandler = mock(ResultSetHandler.class);
        when(resultSetHandler.handleResultSets(any())).thenReturn(List.of(loaded));
        Invocation query = new Invocation(resultSetHandler, ResultSetHandler.class.getMethod("handleResultSets", Statement.class),
            new Object[] {mock(Statement.class)});
        new SensitiveFieldDecryptIntercepter(KEY).intercept(query);
        assertEquals("plain-secret", loaded.secret);
    }

    /** et/param1 共享同一个对象时只加密一次，异常路径也恢复明文。 */
    @Test
    void updateAliasesRestoreAfterFailure() throws Throwable {
        Entity entity = new Entity();
        Executor executor = mock(Executor.class);
        when(executor.update(any(), any())).thenAnswer(call -> {
            assertEquals("plain-secret", AesUtils.decryptToStr(entity.secret, KEY));
            throw new IllegalStateException("database unavailable");
        });
        InvocationTargetException error = assertThrows(InvocationTargetException.class, () -> interceptor.intercept(
            invocation(executor, SqlCommandType.UPDATE, Map.of("et", entity, "param1", entity))));
        assertInstanceOf(IllegalStateException.class, error.getCause());
        assertEquals("database unavailable", error.getCause().getMessage());
        verify(executor).update(any(), any());
        assertEquals("plain-secret", entity.secret);
        assertEquals("parent-secret", entity.inherited);
    }

    /** 批量集合及 MyBatis 别名去重，不因多条记录或 null 参数改变实体。 */
    @Test
    void batchAndNullParameters() throws Throwable {
        Entity first = new Entity();
        Entity second = new Entity();
        List<Entity> entities = List.of(first, second);
        Executor executor = mock(Executor.class);
        when(executor.update(any(), any())).thenAnswer(call -> {
            assertEquals("plain-secret", AesUtils.decryptToStr(first.secret, KEY));
            assertEquals("plain-secret", AesUtils.decryptToStr(second.secret, KEY));
            return 2;
        });
        assertEquals(2, interceptor.intercept(invocation(executor, SqlCommandType.INSERT,
            Map.of("list", entities, "collection", entities))));
        assertEquals("plain-secret", first.secret);
        assertEquals("plain-secret", second.secret);
        assertEquals(0, interceptor.intercept(invocation(mock(Executor.class), SqlCommandType.INSERT, null)));
    }

    /** 真实 JDBC 验证数据库持有密文、实体保持明文、查询可以解密。 */
    @Test
    void jdbcStoresCiphertextAndQueryDecrypts() throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:sensitive-regression");
        try (var connection = dataSource.getConnection()) {
            connection.createStatement().execute(
                "create table sensitive_entity(id bigint generated by default as identity primary key, secret varchar(512), inherited varchar(512))");
            Configuration configuration = new Configuration(new Environment("regression", new JdbcTransactionFactory(), dataSource));
            configuration.addInterceptor(interceptor);
            configuration.addInterceptor(new SensitiveFieldDecryptIntercepter(KEY));
            configuration.addMapper(EntityMapper.class);
            try (SqlSession session = new SqlSessionFactoryBuilder().build(configuration).openSession(true)) {
                Entity entity = new Entity();
                EntityMapper mapper = session.getMapper(EntityMapper.class);
                assertEquals(1, mapper.insert(entity));
                assertNotNull(entity.getId());
                assertEquals("plain-secret", entity.secret);
                try (var result = connection.createStatement().executeQuery("select secret from sensitive_entity")) {
                    assertTrue(result.next());
                    assertNotEquals(entity.secret, result.getString(1));
                    assertEquals(entity.secret, AesUtils.decryptToStr(result.getString(1), KEY));
                }
                Entity loaded = mapper.find(entity.getId());
                assertEquals("plain-secret", loaded.secret);
                assertEquals("parent-secret", loaded.inherited);
            }
        }
    }
}
