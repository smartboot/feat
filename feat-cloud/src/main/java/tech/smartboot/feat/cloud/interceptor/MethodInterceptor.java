/*
 *  Copyright (C) [2024] smartboot [zhengjunweimail@163.com]
 *
 *  企业用户未经smartboot组织特别许可，需遵循Apache-2.0开源协议合理合法使用本项目。
 *
 *   Enterprise users are required to use this project reasonably
 *   and legally in accordance with the Apache-2.0 open source agreement
 *  without special permission from the smartboot organization.
 */

package tech.smartboot.feat.cloud.interceptor;

/**
 * Feat 方法拦截器接口。
 * <p>
 * 一个普通的 Feat Bean 只要实现本接口并使用 {@code @Bean}（或 {@code @Controller}）声明，
 * Feat AOT 注解处理器就会在编译期生成注册代码：实例化该 Bean 后，将它按类型注册到应用上下文的
 * 拦截器集合中。业务类随后通过
 * {@code tech.smartboot.feat.cloud.annotation.interceptor.Interceptors} 引用该拦截器，
 * 使方法调用进入对应的拦截器链。
 * </p>
 *
 * <h2>示例</h2>
 * <pre>{@code
 * @Bean
 * public class LoggingInterceptor implements MethodInterceptor {
 *
 *     @Override
 *     public Object intercept(InvocationContext context) throws Exception {
 *         long start = System.nanoTime();
 *         try {
 *             return context.proceed();
 *         } finally {
 *             System.out.println("耗时 " + (System.nanoTime() - start) + " ns");
 *         }
 *     }
 * }
 * }</pre>
 *
 * <h2>调用语义</h2>
 * <ul>
 *     <li>调用 {@link InvocationContext#proceed() proceed()}：继续执行下一个拦截器；链尾会执行目标方法。</li>
 *     <li>不调用 {@code proceed()}：短路调用链，当前方法的返回值即为本次调用结果。</li>
 *     <li>短路返回值必须与目标方法的返回类型兼容；目标方法返回 {@code void} 时返回值被忽略。</li>
 *     <li>{@code proceed()} 在一次调用中只应执行一次：调用链只前进不回退，重复调用不会重跑
 *     已执行过的拦截器，而是直接推进到下一个拦截器或目标方法，因此不能用重复调用
 *     {@code proceed()} 实现重试。</li>
 * </ul>
 *
 * <h2>使用约束</h2>
 * <ul>
 *     <li>拦截器实例由 AOT 生成的注册代码创建，需提供可访问的无参构造方法。</li>
 *     <li>每个拦截器类型在应用中只有一个实例，字段状态需要保证线程安全，不应存放请求级数据。</li>
 *     <li>拦截器支持 {@code @Autowired}、{@code @Value}、{@code @PostConstruct} 等常规 Bean 能力，
 *     但相关字段与 {@code intercept} 方法应声明在实现类本身；父类声明的注入字段不会被处理。</li>
 *     <li>{@code intercept} 方法遵循虚分派：抽象父类实现该方法、子类声明为 Bean 的模板模式可用。</li>
 * </ul>
 *
 * @see InvocationContext
 */
@FunctionalInterface
public interface MethodInterceptor {

    /**
     * 环绕拦截方法。
     * <p>
     * 每次命中 {@code @Interceptors} 配置时，该方法都会收到当前调用的
     * {@link InvocationContext}，从中可读取目标对象、目标方法和调用参数，并决定是否继续调用链。
     * 方法可以声明 {@code throws Exception}，以便将目标调用或拦截逻辑中的异常继续向外传递。
     * </p>
     *
     * @param context 当前方法调用的上下文；同一次调用链中的拦截器共享该实例
     * @return 通常为 {@code context.proceed()} 的返回值；不调用 {@code proceed()} 时即为短路返回值
     * @throws Exception 拦截逻辑或后续调用执行失败时抛出
     */
    Object intercept(InvocationContext context) throws Exception;
}
