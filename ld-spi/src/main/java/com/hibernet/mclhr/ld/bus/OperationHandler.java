package com.hibernet.mclhr.ld.bus;

import com.hibernet.mclhr.ld.DriverException;
import com.hibernet.mclhr.ld.data.DriverContext;

/**
 * 操作处理器：驱动在这里向结果对象贡献数据。
 *
 * <p>处理器不能抛出「跳过」之类的控制流异常；抛出 {@link DriverException} 表示
 * 该驱动执行失败，由 core 决定 fail-fast 或禁用该驱动。</p>
 */
@FunctionalInterface
public interface OperationHandler<R> {

    void handle(DriverContext context, R result) throws DriverException;
}
