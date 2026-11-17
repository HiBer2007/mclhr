package com.hibernet.mclhr.ld.bus;

/**
 * 一个「操作」：core 发布，驱动订阅。
 *
 * <p>操作只描述「要产出什么」（结果类型与初始值），不描述「怎么做」；
 * 具体贡献由各驱动的 {@link OperationHandler} 完成。</p>
 *
 * @param <R> 结果类型（通常是可变的结果对象，由 core 读取后消费）
 */
public interface Operation<R> {

    /** 稳定标识，用于日志与错误归因。 */
    String id();

    /** 新建一个空结果；dispatch 会把它传给所有订阅者。 */
    R newResult();
}
