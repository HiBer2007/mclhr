package com.hibernet.mclhr.ld;

/**
 * 加载器驱动。
 *
 * <p>驱动是「某个加载器家族期望的输入形态」的适配器：它只向共享模型贡献数据，
 * 不参与加载器内部的类加载、依赖求解与 remap。</p>
 *
 * <p>实现类通过 {@code META-INF/services/com.hibernet.mclhr.ld.Driver} 注册。</p>
 */
public interface Driver {

    /** 自描述（id 在同一个注册表内必须唯一）。 */
    DriverDescriptor descriptor();

    /**
     * 挂载到总线：在这里调用 {@link com.hibernet.mclhr.ld.bus.MclhrBus#subscribe} 注册操作处理器。
     *
     * <p>驱动只能注册处理器，不能直接触发操作、不能修改全局状态。</p>
     */
    void mount(com.hibernet.mclhr.ld.bus.MclhrBus bus) throws DriverException;
}
