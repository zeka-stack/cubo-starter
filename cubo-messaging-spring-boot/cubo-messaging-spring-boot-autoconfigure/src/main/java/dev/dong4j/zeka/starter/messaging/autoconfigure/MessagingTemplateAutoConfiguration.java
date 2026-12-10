package dev.dong4j.zeka.starter.messaging.autoconfigure;

import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.List;

import dev.dong4j.zeka.kernel.autoconfigure.condition.ConditionalOnEnabled;
import dev.dong4j.zeka.starter.messaging.enums.MessagingType;
import dev.dong4j.zeka.starter.messaging.template.KafkaMessagingTemplateAdapter;
import dev.dong4j.zeka.starter.messaging.template.RocketMQMessagingTemplateAdapter;
import dev.dong4j.zeka.starter.messaging.template.adapter.MessagingTemplateAdapter;
import dev.dong4j.zeka.starter.messaging.template.core.DefaultMessagingTemplate;

/**
 * 消息模板自动配置类
 * <p>
 * 该类负责配置消息发送模板相关的组件，包括：
 * 1. Kafka 消息模板适配器
 * 2. RocketMQ 消息模板适配器
 * 3. 默认消息模板
 * <p>
 * 配置属性前缀：zeka.messaging
 * <p>
 * 使用场景：
 * 1. 自动配置消息发送模板
 * 2. 集成多种消息中间件(Kafka, RocketMQ)的发送能力
 * 3. 提供统一的消息发送接口
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @date 2025.06.27
 * @since 1.0.0
 */
@AutoConfiguration(afterName = {"org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration",
    "org.apache.rocketmq.spring.autoconfigure.RocketMQAutoConfiguration"})
@ConditionalOnEnabled(value = MessagingProperties.PREFIX)
public class MessagingTemplateAutoConfiguration {

    /** 将可选 SDK 的方法签名隔离在对应客户端的条件装配内。 */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(KafkaMessagingTemplateAdapter.class)
    static class KafkaSender {
        /**
         * 创建 Kafka 消息模板适配器
         *
         * @param kafkaTemplate Spring Kafka 模板
         * @return Kafka 消息模板适配器实例
         */
        @Bean
        @ConditionalOnBean(KafkaTemplate.class)
        public MessagingTemplateAdapter kafkaTemplateAdapter(KafkaTemplate<?, ?> kafkaTemplate) {
            // noinspection unchecked
            return new KafkaMessagingTemplateAdapter((KafkaTemplate<String, Object>) kafkaTemplate);
        }
    }

    /** 将可选 SDK 的方法签名隔离在对应客户端的条件装配内。 */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RocketMQMessagingTemplateAdapter.class)
    static class RocketSender {
        /**
         * 创建 RocketMQ 消息模板适配器
         *
         * @param rocketMQTemplate RocketMQ 模板
         * @return RocketMQ 消息模板适配器实例
         */
        @Bean
        @ConditionalOnBean(RocketMQTemplate.class)
        public MessagingTemplateAdapter rocketMQTemplateAdapter(RocketMQTemplate rocketMQTemplate) {
            return new RocketMQMessagingTemplateAdapter(rocketMQTemplate);
        }
    }

    /**
     * 创建默认消息模板
     *
     * @param availableAdapters 可用的消息模板适配器列表
     * @return 默认消息模板实例
     */
    @Bean
    public DefaultMessagingTemplate unifiedMessageTemplate(List<MessagingTemplateAdapter> availableAdapters) {
        DefaultMessagingTemplate template = new DefaultMessagingTemplate();

        // 注册所有可用的适配器
        for (MessagingTemplateAdapter adapter : availableAdapters) {
            if (adapter.messagingType() != MessagingType.DEFAULT) {
                template.registerAdapter(adapter.messagingType(), adapter);
            }
        }

        return template;
    }
}
