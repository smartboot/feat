/*
 *  Copyright (C) [2024] smartboot [zhengjunweimail@163.com]
 *
 *  企业用户未经smartboot组织特别许可，需遵循Apache-2.0开源协议合理合法使用本项目。
 *
 *   Enterprise users are required to use this project reasonably
 *   and legally in accordance with the Apache-2.0 open source agreement
 *  without special permission from the smartboot organization.
 */

package tech.smartboot.feat.router;

import tech.smartboot.feat.core.server.impl.HttpEndpoint;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

/**
 * 拦截器接口，用于在请求处理过程中执行自定义逻辑
 * <p>
 * 拦截器可以在请求到达目标处理器之前或之后执行特定的业务逻辑，
 * 如权限验证、日志记录、性能监控等。通过实现该接口，开发者可以
 * 自定义拦截逻辑，并将其集成到请求处理链中。
 * </p>
 * <p>
 * 拦截器的执行遵循责任链模式，每个拦截器都可以决定是否继续执行
 * 下一个拦截器或者直接终止请求处理流程。
 * </p>
 *
 * @author 三刀 zhengjunweimail@163.com
 * @version v1.0.0
 */
public interface Interceptor {

    /**
     * 请求头阶段拦截回调
     * <p>
     * 在路由Handler的onHeaderComplete之前调用，适用于需要在响应写出前做出拦截决策的场景，
     * 如鉴权失败直接输出错误响应。在此方法中写出响应即视为拦截完成：后续拦截器、路由Handler
     * 及body阶段的处理均被跳过，避免向已提交的响应追加内容导致body错乱；若未显式关闭响应，
     * 框架会在请求结束时自动关闭。
     * </p>
     * <p>
     * 注意：对于在头阶段直接完成响应的端点，{@link #intercept(Context, CompletableFuture, Chain)}
     * 不会被调用，本方法是拦截器参与此类请求的唯一时机。
     * </p>
     *
     * @param request HTTP端点对象，包含请求的详细信息
     * @throws IOException 如果在处理过程中发生I/O错误
     */
    default void onHeaderComplete(HttpEndpoint request) throws IOException {
    }

    /**
     * 拦截并处理请求
     * <p>
     * 在请求处理链中执行拦截逻辑。实现类可以通过 [chain.proceed()](file:///Users/zhengjw22mac123/IdeaProjects/feat/feat-core/src/main/java/tech/smartboot/feat/router/Interceptor.java#L25-L25)
     * 方法将请求传递给下一个拦截器或最终的目标处理器。
     * </p>
     * <p>
     * 实现注意事项：
     * <ul>
     *   <li>如果希望继续执行后续处理，必须调用 chain.proceed()</li>
     *   <li>如果不调用 chain.proceed()，则请求处理流程会被中断</li>
     *   <li>可以在调用 chain.proceed() 前后执行自定义逻辑</li>
     *   <li>注意异常处理，避免影响整个请求处理流程</li>
     * </ul>
     * </p>
     *
     * @param context             请求上下文，包含请求和响应的相关信息
     * @param completableFuture   异步完成回调，用于标记当前拦截器处理完成
     * @param chain               拦截器链，用于继续执行后续的拦截器或目标处理器
     * @throws Throwable          处理过程中可能抛出的异常
     */
    void intercept(Context context, CompletableFuture<Void> completableFuture, Chain chain) throws Throwable;
}