package com.hibernet.mclhr.ld.bus;

import com.hibernet.mclhr.ld.DriverException;
import com.hibernet.mclhr.ld.data.DriverContext;

/**
 * 通讯总线：core 发布操作，驱动注册处理器。
 *
 * <p>实现由 core 提供；驱动只看到本接口。</p>
 */
public interface MclhrBus {

    /**
     * 注册处理器。
     *
     * @param type     操作类型
     * @param priority 执行顺序（小的先执行；同值按驱动 id 字典序）
     * @param handler  处理器
     */
    <R> void subscribe(Class<? extends Operation<R>> type, int priority, OperationHandler<R> handler);

    /**
     * 执行一个操作：按优先级依次调用处理器，返回合并后的结果。
     *
     * @throws DriverException 任一处理器失败（默认 fail-fast）
     */
    <R> R dispatch(Operation<R> operation, DriverContext context) throws DriverException;

    /** 是否有驱动处理该操作（core 用它决定用驱动还是内置 fallback）。 */
    boolean handles(Class<? extends Operation<?>> type);
}
