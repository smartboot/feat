/*
 *  Copyright (C) [2024] smartboot [zhengjunweimail@163.com]
 *
 *  企业用户未经smartboot组织特别许可，需遵循Apache-2.0开源协议合理合法使用本项目。
 *
 *   Enterprise users are required to use this project reasonably
 *   and legally in accordance with the Apache-2.0 open source agreement
 *  without special permission from the smartboot organization.
 */

package tech.smartboot.feat.test.router;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import tech.smartboot.feat.core.client.HttpClient;
import tech.smartboot.feat.core.client.HttpResponse;
import tech.smartboot.feat.core.common.HttpStatus;
import tech.smartboot.feat.core.server.HttpServer;
import tech.smartboot.feat.core.server.impl.HttpEndpoint;
import tech.smartboot.feat.router.Chain;
import tech.smartboot.feat.router.Context;
import tech.smartboot.feat.router.Interceptor;
import tech.smartboot.feat.router.Router;
import tech.smartboot.feat.router.RouterHandler;
import tech.smartboot.feat.test.BastTest;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * 路由级拦截器与RouterHandler组合测试：
 * <ul>
 *   <li>匹配到拦截器时Router返回的包装Handler必须委托onHeaderComplete/onClose，
 *   否则头阶段直出的响应被吞（非空body变成空200）</li>
 *   <li>拦截器在头阶段优先于路由Handler执行，鉴权失败可直接写出响应中断处理，
 *   页面内容不得外漏</li>
 * </ul>
 *
 * @author 三刀 zhengjunweimail@163.com
 * @version v1.0.0
 */
public class RouterInterceptorHeaderPhaseTest extends BastTest {
    private static final String HEADER_PHASE_ROUTE = "/static-page";
    private static final String BODY_PHASE_ROUTE = "/hello";
    private static final String GUARDED_ROUTE = "/protected";
    private static final String PARTIAL_WRITE_ROUTE = "/partial";

    private HttpServer bootstrap;

    @Before
    public void init() {
        bootstrap = new HttpServer();
        Router router = new Router();
        //头阶段直出：模拟静态页/OpenAPI直出端点，onHeaderComplete中写响应并关闭
        router.route(HEADER_PHASE_ROUTE, new RouterHandler() {
            @Override
            public void onHeaderComplete(HttpEndpoint request) throws IOException {
                request.getResponse().write("header phase body");
                request.getResponse().close();
            }

            @Override
            public void handle(Context ctx) {
                throw new UnsupportedOperationException("响应已关闭，不应进入body阶段");
            }
        });
        //受守卫保护的头阶段直出端点：内容若在鉴权前写出即为泄漏
        router.route(GUARDED_ROUTE, new RouterHandler() {
            @Override
            public void onHeaderComplete(HttpEndpoint request) throws IOException {
                request.getResponse().write("guarded secret page");
                request.getResponse().close();
            }

            @Override
            public void handle(Context ctx) {
                throw new UnsupportedOperationException("响应已关闭，不应进入body阶段");
            }
        });
        //头阶段只写不关的拦截器覆盖端点：拦截器写出后路由Handler不得再追加内容
        router.route(PARTIAL_WRITE_ROUTE, new RouterHandler() {
            @Override
            public void onHeaderComplete(HttpEndpoint request) throws IOException {
                //若被调用则与拦截器内容拼接，测试即可发现
                request.getResponse().write("should not append");
            }

            @Override
            public void handle(Context ctx) {
                throw new UnsupportedOperationException("拦截器已写出响应，不应进入body阶段");
            }
        });
        //body阶段常规路由：验证拦截器链正常工作
        router.route(BODY_PHASE_ROUTE, ctx -> ctx.Request.getResponse().write("body phase body"));
        //会话守卫式拦截器：透传放行
        router.addInterceptor("/*", (context, completableFuture, chain) -> chain.proceed(context, completableFuture));
        //鉴权守卫拦截器：头阶段直接拒绝，不允许任何请求访问受保护端点
        router.addInterceptor(GUARDED_ROUTE, new Interceptor() {
            @Override
            public void onHeaderComplete(HttpEndpoint request) throws IOException {
                request.getResponse().setHttpStatus(HttpStatus.UNAUTHORIZED);
                request.getResponse().write("unauthorized");
                request.getResponse().close();
            }

            @Override
            public void intercept(Context context, CompletableFuture<Void> completableFuture, Chain chain) {
                throw new UnsupportedOperationException("响应已关闭，不应进入body阶段");
            }
        });
        //头阶段只写不关的拦截器：响应应恰好是其写出的内容，不得与路由Handler的内容拼接
        router.addInterceptor(PARTIAL_WRITE_ROUTE, new Interceptor() {
            @Override
            public void onHeaderComplete(HttpEndpoint request) throws IOException {
                request.getResponse().write("interceptor partial content");
            }

            @Override
            public void intercept(Context context, CompletableFuture<Void> completableFuture, Chain chain) {
                throw new UnsupportedOperationException("拦截器已在头阶段写出响应，不应进入body阶段");
            }
        });

        bootstrap.httpHandler(router);
        bootstrap.listen(SERVER_PORT);
    }

    @Test
    public void testHeaderPhaseResponseNotSwallowed() throws ExecutionException, InterruptedException {
        HttpClient httpClient = getHttpClient();
        HttpResponse response = httpClient.get(HEADER_PHASE_ROUTE).submit().get();
        Assert.assertEquals(HttpStatus.OK.value(), response.statusCode());
        Assert.assertEquals("响应体被拦截器包装吞掉", "header phase body", response.body());
    }

    @Test
    public void testGuardInterceptorRejectsBeforeHandlerWrites() throws ExecutionException, InterruptedException {
        HttpClient httpClient = getHttpClient();
        HttpResponse response = httpClient.get(GUARDED_ROUTE).submit().get();
        Assert.assertEquals(HttpStatus.UNAUTHORIZED.value(), response.statusCode());
        Assert.assertEquals("守卫拦截器未在头阶段生效", "unauthorized", response.body());
    }

    @Test
    public void testPartialWriteInterceptorStopsIteration() throws ExecutionException, InterruptedException {
        HttpClient httpClient = getHttpClient();
        HttpResponse response = httpClient.get(PARTIAL_WRITE_ROUTE).submit().get();
        Assert.assertEquals(HttpStatus.OK.value(), response.statusCode());
        Assert.assertEquals("只写不关的拦截器写出后路由Handler不应追加内容", "interceptor partial content", response.body());
    }

    @Test
    public void testInterceptorChainStillWorks() throws ExecutionException, InterruptedException {
        HttpClient httpClient = getHttpClient();
        HttpResponse response = httpClient.get(BODY_PHASE_ROUTE).submit().get();
        Assert.assertEquals(HttpStatus.OK.value(), response.statusCode());
        Assert.assertEquals("body phase body", response.body());
    }

    @After
    public void destroy() {
        bootstrap.shutdown();
    }
}
