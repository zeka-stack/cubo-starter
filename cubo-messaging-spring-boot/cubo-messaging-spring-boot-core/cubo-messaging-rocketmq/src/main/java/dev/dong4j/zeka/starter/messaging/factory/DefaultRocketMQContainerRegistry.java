package dev.dong4j.zeka.starter.messaging.factory;

import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.DisposableBean;

/**
 * RocketMQ 原生监听容器注册表。
 * <p>
 * 组件以普通 Bean 方式持有非 Spring Bean 容器，因此需要在注册时启动，
 * 并通过 Spring {@link DisposableBean} 保证应用关闭时释放底层 consumer。
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @date 2025.06.27
 * @since 1.0.0
 */
public class DefaultRocketMQContainerRegistry
    implements RocketMQContainerFactoryProxy.RocketMQContainerRegistry, DisposableBean {

    private final Map<String, DefaultRocketMQListenerContainer> containers = new ConcurrentHashMap<>();

    /**
     * 启动并持有监听容器，启动失败时释放已初始化的 consumer。
     *
     * @param container 已完成原生初始化的监听容器
     */
    @Override
    public void registerContainer(DefaultRocketMQListenerContainer container) {
        String key = container.getConsumerGroup() + "-" + container.getTopic();
        containers.put(key, container);

        try {
            if (!container.isRunning()) {
                container.start();
            }
        } catch (RuntimeException ex) {
            // 启动失败时不能保留不可用容器，避免应用重试或关闭阶段再次访问半初始化资源。
            containers.remove(key, container);
            container.destroy();
            throw ex;
        }
    }

    /** Spring 关闭上下文时释放由组件持有的原生 consumer。 */
    @Override
    public void destroy() {
        containers.values().forEach(DefaultRocketMQListenerContainer::destroy);
        containers.clear();
    }
}
