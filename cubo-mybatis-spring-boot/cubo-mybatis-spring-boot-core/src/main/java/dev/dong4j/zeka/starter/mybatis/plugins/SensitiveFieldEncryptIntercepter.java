package dev.dong4j.zeka.starter.mybatis.plugins;

import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Plugin;
import org.apache.ibatis.plugin.Signature;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.dong4j.zeka.kernel.common.annotation.SensitiveField;
import dev.dong4j.zeka.kernel.common.util.AesUtils;
import dev.dong4j.zeka.kernel.common.util.Base64Utils;
import dev.dong4j.zeka.kernel.common.util.StringUtils;

/**
 * 敏感字段写入拦截器，仅在 Executor 绑定数据库参数期间加密。
 * <p>无论 SQL 成功或失败都恢复明文，保留同一实体上的主键和审计字段回填。
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @date 2020.05.13 11:24
 * @since 1.0.0
 */
@SuppressWarnings("D")
@Intercepts(
    @Signature(
        type = Executor.class,
        method = "update",
        args = {MappedStatement.class, Object.class}))
public class SensitiveFieldEncryptIntercepter implements Interceptor {
    /** Sensitive key */
    private final String sensitiveKey;

    /**
     * Sensitive field encrypt intercepter
     *
     * @param sensitiveKey sensitive key
     * @since 1.0.0
     */
    @Contract(pure = true)
    public SensitiveFieldEncryptIntercepter(String sensitiveKey) {
        this.sensitiveKey = sensitiveKey;
    }

    /**
     * Intercept
     *
     * @param invocation invocation
     * @return the object
     * @throws Throwable throwable
     * @since 1.0.0
     */
    @Override
    public Object intercept(@NotNull Invocation invocation) throws Throwable {
        MappedStatement mappedStatement = (MappedStatement) invocation.getArgs()[0];
        SqlCommandType sqlCommandType = mappedStatement.getSqlCommandType();
        if (sqlCommandType != SqlCommandType.INSERT && sqlCommandType != SqlCommandType.UPDATE) {
            return invocation.proceed();
        }
        List<Runnable> restorations = new ArrayList<>();
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        try {
            this.encryptParameter(invocation.getArgs()[1], visited, restorations);
            return invocation.proceed();
        } finally {
            // 不替换实体，避免破坏 MyBatis 主键回填；加密中途失败也恢复已修改字段。
            for (int i = restorations.size() - 1; i >= 0; i--) {
                restorations.get(i).run();
            }
        }
    }

    /**
     * Plugin
     *
     * @param target target
     * @return the object
     * @since 1.0.0
     */
    @Override
    public Object plugin(Object target) {
        return Plugin.wrap(target, this);
    }

    /**
     * 遍历 MyBatis 参数别名及批量实体；按对象身份去重，避免 et/param1 指向同一对象时加密两次。
     *
     * @param parameter SQL 参数
     * @param visited 已访问的参数对象
     * @param restorations 已修改字段的恢复动作
     */
    private void encryptParameter(Object parameter, Set<Object> visited, List<Runnable> restorations) {
        if (parameter == null || !visited.add(parameter)) {
            return;
        }
        if (parameter instanceof Map<?, ?> map) {
            map.values().forEach(value -> this.encryptParameter(value, visited, restorations));
            return;
        }
        if (parameter instanceof Iterable<?> iterable) {
            iterable.forEach(value -> this.encryptParameter(value, visited, restorations));
            return;
        }
        if (parameter instanceof Object[] array) {
            for (Object value : array) {
                this.encryptParameter(value, visited, restorations);
            }
            return;
        }
        for (Class<?> type = parameter.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !field.isAnnotationPresent(SensitiveField.class)) {
                    continue;
                }
                ReflectionUtils.makeAccessible(field);
                Object value = ReflectionUtils.getField(field, parameter);
                if (!StringUtils.isEmpty(value)) {
                    String encrypted = Base64Utils.encodeToString(AesUtils.encrypt(String.valueOf(value), this.sensitiveKey));
                    restorations.add(() -> ReflectionUtils.setField(field, parameter, value));
                    ReflectionUtils.setField(field, parameter, encrypted);
                }
            }
        }
    }
}
