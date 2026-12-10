package dev.dong4j.zeka.starter.dict.event;

import org.springframework.transaction.event.TransactionalEventListener;
import java.util.Objects;

import dev.dong4j.zeka.starter.dict.cache.DictionaryCache;
import dev.dong4j.zeka.starter.dict.service.DictionaryService;

/**
 * 字典事件监听器类
 * <p> 用于监听字典更新事件, 并根据事件类型执行相应的缓存清除或刷新操作, 确保字典数据在缓存中的一致性.
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @date 2025.12.22
 * @since 2.0.0
 */
public class DictionaryEventListener {

    /** 当前节点的字典选项缓存 */
    private final DictionaryCache dictionaryCache;

    /**
     * 保留已有装配入口；刷新通知无需再次调用业务服务。
     *
     * @param dictionaryService 原装配入口注入的服务
     * @param dictionaryCache 当前缓存
     */
    public DictionaryEventListener(DictionaryService dictionaryService, DictionaryCache dictionaryCache) {
        this.dictionaryCache = dictionaryCache;
    }

    /**
     * 监听字典更新事件并处理相应的缓存操作
     * <p> 当接收到字典更新事件时, 根据操作类型执行对应的缓存清除或刷新操作.
     * 写事务提交后清理对应类型；回滚保留原有缓存。
     *
     * @param event 字典更新事件对象, 包含事件类型码, 操作类型和描述信息
     */
    @TransactionalEventListener(fallbackExecution = true)
    public void handleDictionaryUpdateEvent(DictionaryUpdateEvent event) {
        // refreshCache 已经完成本地刷新，REFRESH 只通知其他订阅方。
        if (event.getOperationType() == DictionaryUpdateEvent.OperationType.REFRESH) {
            return;
        }
        String previous = event.getPreviousTypeCode();
        if (previous != null && !Objects.equals(previous, event.getTypeCode())) {
            dictionaryCache.remove(previous);
        }
        if (event.getTypeCode() != null) {
            dictionaryCache.remove(event.getTypeCode());
        }
    }
}
