package com.hibernet.mclhr.bus;

import com.hibernet.mclhr.ld.DriverException;
import com.hibernet.mclhr.ld.bus.MclhrBus;
import com.hibernet.mclhr.ld.bus.Operation;
import com.hibernet.mclhr.ld.bus.OperationHandler;
import com.hibernet.mclhr.ld.data.DriverContext;

/** 交给单个驱动的总线视图：自动把订阅归属到该驱动 id。 */
final class DriverBusView implements MclhrBus {
    private final DefaultMclhrBus delegate;
    private final String owner;

    DriverBusView(DefaultMclhrBus delegate, String owner) {
        this.delegate = delegate;
        this.owner = owner;
    }

    @Override
    public <R> void subscribe(Class<? extends Operation<R>> type, int priority,
                              OperationHandler<R> handler) {
        delegate.subscribe(type, priority, owner, handler);
    }

    @Override
    public <R> R dispatch(Operation<R> operation, DriverContext context) throws DriverException {
        return delegate.dispatch(operation, context);
    }

    @Override
    public boolean handles(Class<? extends Operation<?>> type) {
        return delegate.handles(type);
    }
}
