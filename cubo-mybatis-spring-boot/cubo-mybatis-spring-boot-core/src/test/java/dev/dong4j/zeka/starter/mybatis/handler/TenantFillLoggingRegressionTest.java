package dev.dong4j.zeka.starter.mybatis.handler;

import dev.dong4j.zeka.kernel.common.context.ExpandIds;
import dev.dong4j.zeka.kernel.common.context.ExpandIdsContext;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** 租户填充日志回归：从公开填充入口验证真实 debug 日志不输出业务参数。 */
class TenantFillLoggingRegressionTest {
    /** 子进程输出落到测试临时目录，不读写业务配置或用户日志。 */
    @TempDir
    Path temporaryDirectory;

    /** 每个用例释放线程上下文，避免把人工租户带入其他回归测试。 */
    @AfterEach
    void clearContext() {
        ExpandIdsContext.clear();
    }

    /** 日志收敛不能改变无请求上下文时保留已有租户的行为。 */
    @Test
    void absentContextLeavesEntityUnchanged() {
        ExpandIdsContext.clear();
        Map<String, Object> entity = new HashMap<>(Map.of("tenantId", 999L));
        new TenantIdMetaObjectHandler().insertFill(SystemMetaObject.forObject(entity), null);
        assertThat(entity).containsEntry("tenantId", 999L);
    }

    /** 存在上下文但未传租户时继续使用既有哨兵值。 */
    @Test
    void missingTenantUsesExistingFallback() {
        ExpandIdsContext.context().set(new ExpandIds());
        Map<String, Object> entity = new HashMap<>(Map.of("tenantId", 999L));
        new TenantIdMetaObjectHandler().insertFill(SystemMetaObject.forObject(entity), null);
        assertThat(entity).containsEntry("tenantId", -1L);
    }

    /** 未声明租户字段的实体仍可经过处理链，不新增反射约束。 */
    @Test
    void entityWithoutTenantFieldIsAccepted() {
        ExpandIdsContext.context().set(new ExpandIds());
        assertThatCode(() -> new TenantIdMetaObjectHandler()
            .insertFill(SystemMetaObject.forObject(new Object()), null)).doesNotThrowAnyException();
    }

    /** 更新操作不应因为日志修复而重新分配租户归属。 */
    @Test
    void updatesLeaveTenantUnchanged() {
        ExpandIds ids = new ExpandIds();
        ids.setTenantId(42L);
        ExpandIdsContext.context().set(ids);
        Map<String, Object> entity = new HashMap<>(Map.of("tenantId", 999L));
        new TenantIdMetaObjectHandler().updateFill(SystemMetaObject.forObject(entity), null);
        assertThat(entity).containsEntry("tenantId", 999L);
    }

    /** SimpleLogger 在首次建 logger 时固定级别，独立 JVM 确保 debug 场景不会被其他测试初始化顺序影响。 */
    @Test
    void debugLogsDoNotContainEntityValues() throws Exception {
        Path outputFile = temporaryDirectory.resolve("tenant-debug.log");
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Dorg.slf4j.simpleLogger.log.dev.dong4j.zeka.starter.mybatis.handler.TenantIdMetaObjectHandler=debug",
            "-cp", System.getProperty("java.class.path"), DebugProbe.class.getName())
            .redirectErrorStream(true).redirectOutput(outputFile.toFile()).start();
        try {
            assertThat(process.waitFor(20, TimeUnit.SECONDS)).as("debug probe completed").isTrue();
            String output = Files.readString(outputFile, StandardCharsets.UTF_8);
            assertThat(process.exitValue()).as(output).isZero();
            assertThat(output).contains("自动写入 tenantId", "tenant-fill=42")
                .doesNotContain("sensitive-entity-marker", "entity-token-marker", "originalObject");
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    /** 子进程只准备人工数据并调用生产处理器，不引入日志替身。 */
    public static final class DebugProbe {
        /** 模拟当前请求的可信租户以及包含敏感字段的 MyBatis 参数。 */
        public static void main(String[] args) {
            ExpandIds ids = new ExpandIds();
            ids.setTenantId(42L);
            ExpandIdsContext.context().set(ids);
            try {
                Map<String, Object> entity = new HashMap<>(Map.of("tenantId", 999L,
                    "secret", "sensitive-entity-marker", "token", "entity-token-marker"));
                new TenantIdMetaObjectHandler().insertFill(SystemMetaObject.forObject(entity), null);
                if (!Long.valueOf(42L).equals(entity.get("tenantId"))) {
                    throw new AssertionError("Tenant fill did not preserve its original behavior");
                }
                System.out.println("tenant-fill=42");
            } finally {
                ExpandIdsContext.clear();
            }
        }
    }
}
