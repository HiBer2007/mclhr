package com.hibernet.mclhr.bus;

import com.hibernet.mclhr.ld.DriverException;
import com.hibernet.mclhr.ld.bus.MclhrBus;
import com.hibernet.mclhr.ld.bus.Operation;
import com.hibernet.mclhr.ld.bus.OperationHandler;
import com.hibernet.mclhr.ld.data.DriverContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 类型化操作总线实现。
 *
 * <p>订阅者按 {@code (priority, owner)} 排序执行，共享同一个结果对象；
 * 任一处理器抛异常即 fail-fast，并在异常信息里带上驱动与操作 id。</p>
 */
public final class DefaultMclhrBus implements MclhrBus {
    private final Map<Class<?>, List<Subscription>> subscriptions = new LinkedHashMap<>();

    @Override
    public <R> void subscribe(Class<? extends Operation<R>> type, int priority,
                              OperationHandler<R> handler) {
        subscribe(type, priority, "anonymous", handler);
    }

    <R> void subscribe(Class<? extends Operation<R>> type, int priority, String owner,
                       OperationHandler<R> handler) {
        subscriptions.computeIfAbsent(type, key -> new ArrayList<>())
                .add(new Subscription(priority, owner, handler));
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> R dispatch(Operation<R> operation, DriverContext context) throws DriverException {
        List<Subscription> handlers = subscriptions.getOrDefault(operation.getClass(), List.of());
        R result = operation.newResult();
        for (Subscription subscription : handlers.stream()
                .sorted(Comparator.comparingInt(Subscription::priority)
                        .thenComparing(Subscription::owner))
                .toList()) {
            try {
                ((OperationHandler<R>) subscription.handler()).handle(context, result);
            } catch (DriverException e) {
                throw new DriverException("驱动 '" + subscription.owner() + "' 在操作 '"
                        + operation.id() + "' 失败: " + e.getMessage(), e);
            } catch (RuntimeException e) {
                throw new DriverException("驱动 '" + subscription.owner() + "' 在操作 '"
                        + operation.id() + "' 抛出未检查异常: " + e, e);
            }
        }
        return result;
    }

    @Override
    public boolean handles(Class<? extends Operation<?>> type) {
        return !subscriptions.getOrDefault(type, List.of()).isEmpty();
    }

    /** 已注册的处理器总数（诊断用）。 */
    public int handlerCount() {
        return subscriptions.values().stream().mapToInt(List::size).sum();
    }

    record Subscription(int priority, String owner, OperationHandler<?> handler) {
    }
}
