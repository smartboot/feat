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

import tech.smartboot.feat.core.common.HttpProtocol;
import tech.smartboot.feat.core.common.HttpStatus;
import tech.smartboot.feat.core.common.logging.Logger;
import tech.smartboot.feat.core.common.logging.LoggerFactory;
import tech.smartboot.feat.core.server.HttpHandler;
import tech.smartboot.feat.core.server.HttpRequest;
import tech.smartboot.feat.core.server.impl.HttpEndpoint;
import tech.smartboot.feat.router.session.LocalSessionManager;
import tech.smartboot.feat.router.session.SessionManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * 路由管理器类，负责HTTP请求的路由分发和拦截器管理。
 * 该类采用前缀树（Trie）结构存储路由规则，支持动态路径参数和通配符匹配。
 * 主要功能包括：
 * <ul>
 *   <li>路由注册：支持GET、POST、PUT、DELETE等HTTP方法的注册</li>
 *   <li>路径匹配：支持动态路径参数和通配符匹配</li>
 *   <li>拦截器：支持全局和局部拦截器，可控制请求的生命周期</li>
 *   <li>会话管理：支持基于Cookie的会话管理</li>
 * </ul>
 *
 * <p>使用示例：
 * <pre>
 * Router router = new Router();
 * router.get("/user/:id", ctx -> {
 *     String userId = ctx.pathParam("id");
 *     // 处理逻辑
 * });
 * </pre>
 *
 * @author 三刀 zhengjunweimail@163.com
 * @version v1.0.0
 */
public final class Router implements HttpHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(Router.class);

    /**
     * 默认404处理器
     * <p>
     * 当没有找到匹配的路由时，使用此处理器返回404状态码
     * </p>
     */
    private final RouterHandlerImpl defaultHandler;

    /**
     * 根路径节点
     * <p>
     * 所有路由规则的根节点，用于构建路由匹配的前缀树结构
     * </p>
     */
    private final NodePath rootPath = new NodePath("/");

    /**
     * 拦截器单元列表
     * <p>
     * 存储所有注册的拦截器及其匹配路径规则
     * </p>
     */
    private final List<InterceptorUnit> interceptors = new ArrayList<>();


    private boolean hasDecorators;
    private SessionManager sessionManager = new LocalSessionManager();


    /**
     * 构造一个路由管理器实例，使用默认的404处理器
     */
    public Router() {
        this(request -> request.getResponse().setHttpStatus(HttpStatus.NOT_FOUND));
    }

    /**
     * 构造一个路由管理器实例，使用指定的HTTP处理器
     *
     * @param httpHandler 默认的HTTP处理器
     */
    public Router(HttpHandler httpHandler) {
        this.defaultHandler = new RouterHandlerImpl(this, "", new RouterHandler() {
            @Override
            public void onHeaderComplete(HttpEndpoint request) throws IOException {
                httpHandler.onHeaderComplete(request);
            }

            @Override
            public void handle(Context request, CompletableFuture<Void> completableFuture) throws Throwable {
                httpHandler.handle(request.Request, completableFuture);
            }

            @Override
            public void onClose(HttpEndpoint request) {
                httpHandler.onClose(request);
            }

            @Override
            public void handle(Context ctx) throws Throwable {
                httpHandler.handle(ctx.Request);
            }
        });
    }

    @Override
    public void onHeaderComplete(HttpEndpoint request) throws IOException {
        HttpHandler httpServerHandler = matchHandler(request);
//        System.out.println("match: " + request.getRequestURI() + " : " + httpServerHandler);
        //更新本次请求的实际 Handler
        request.setServerHandler(httpServerHandler);
        httpServerHandler.onHeaderComplete(request);
    }

    @Override
    public void onClose(HttpEndpoint request) {
        LOGGER.warn("connection is closed before route match.");
        defaultHandler.onClose(request);
    }

    @Override
    public void handle(HttpRequest request, CompletableFuture<Void> completableFuture) throws Throwable {
        if (request.getProtocol() == HttpProtocol.HTTP_2) {
            HttpHandler httpServerHandler = matchHandler(request);
            httpServerHandler.handle(request, completableFuture);
        } else {
            throw new UnsupportedOperationException();
        }
    }

    @Override
    public void handle(HttpRequest request) throws Throwable {
        throw new UnsupportedOperationException();
    }

    /**
     * 配置URL路由
     *
     * @param urlPattern url匹配模式
     * @param handler    处理器
     * @return 路由管理器实例，支持链式调用
     */
    public Router route(String urlPattern, RouterHandler handler) {
        return route(urlPattern, "", handler);
    }

    /**
     * 配置URL路由
     *
     * @param urlPattern url匹配模式
     * @param method     HTTP方法
     * @param handler    处理器
     * @return 路由管理器实例，支持链式调用
     */
    public Router route(String urlPattern, String method, RouterHandler handler) {
        return route(urlPattern, method, handler, null);
    }

    /**
     * 配置URL路由，支持多个HTTP方法
     *
     * @param urlPattern url匹配模式
     * @param methods    HTTP方法数组
     * @param handler    处理器
     * @return 路由管理器实例，支持链式调用
     */
    public Router route(String urlPattern, String[] methods, RouterHandler handler) {
        return route(urlPattern, methods, handler, null);
    }

    /**
     * 注册路由，并在 HTTP/1.x 请求匹配后、请求头回调前装饰实际 HttpHandler（包含拦截器）。
     * 装饰器按请求调用，返回的 Handler 仅用于本次请求；null 保持原有行为。
     */
    public Router route(String urlPattern, RouterHandler handler, UnaryOperator<HttpHandler> decorator) {
        return route(urlPattern, "", handler, decorator);
    }

    public Router route(String urlPattern, String method, RouterHandler handler, UnaryOperator<HttpHandler> decorator) {
        rootPath.add(urlPattern, new RouterHandlerImpl(this, urlPattern, method, handler, defaultHandler, decorator));
        hasDecorators |= decorator != null;
        return this;
    }

    public Router route(String urlPattern, String[] methods, RouterHandler handler, UnaryOperator<HttpHandler> decorator) {
        for (String method : methods) {
            route(urlPattern, method, handler, decorator);
        }
        return this;
    }

    /**
     * 匹配URI并返回对应的HTTP处理器
     *
     * @param request 待匹配的请求
     * @return 匹配到的HTTP处理器
     */
    private HttpHandler matchHandler(HttpRequest request) {
        String uri = request.getRequestURI();
        RouterHandlerImpl routerHandler = (RouterHandlerImpl) rootPath.match(uri);
        if (routerHandler == null) {
            routerHandler = defaultHandler;
        }
        HttpHandler handler = intercept(routerHandler, uri);
        return hasDecorators && request.getProtocol() != HttpProtocol.HTTP_2 ? routerHandler.decorate(request, handler) : handler;
    }

    private HttpHandler intercept(RouterHandlerImpl routerHandler, String uri) {
        if (interceptors.isEmpty()) {
            return routerHandler;
        }
        // 检查是否存在匹配的拦截器
        List<Interceptor> list = interceptors.stream().filter(interceptor -> interceptor.path.stream().anyMatch(pattern -> pattern.match(uri) != null)).map(InterceptorUnit::getInterceptor).collect(Collectors.toList());
        if (list.isEmpty()) {
            return routerHandler;
        }
        return new HttpHandler() {

            @Override
            public void onHeaderComplete(HttpEndpoint request) throws IOException {
                //拦截器优先获得头阶段拦截机会，如鉴权失败可直接写出响应以中断后续处理
                for (Interceptor interceptor : list) {
                    interceptor.onHeaderComplete(request);
                    //响应被关闭或已有内容输出均视为拦截完成：继续遍历会让后续拦截器/路由Handler
                    //向已提交的响应追加内容，导致body拼接错乱且状态码无法再修改
                    if (request.getResponse().isClosed() || request.getResponse().getOutputStream().isCommitted()) {
                        return;
                    }
                }
                routerHandler.onHeaderComplete(request);
            }

            @Override
            public void handle(HttpRequest request, CompletableFuture<Void> completableFuture) throws Throwable {
                //头阶段拦截器已写出响应但未关闭时仍会进入body阶段，此处跳过拦截链与路由处理，
                //由框架在请求结束时统一关闭响应，避免body拼接错乱
                if (request.getResponse().getOutputStream().isCommitted()) {
                    completableFuture.complete(null);
                    return;
                }
                Chain chain = new Chain(routerHandler.getRouterHandler(request), list);
                chain.proceed(routerHandler.getContext(request), completableFuture);
                if (chain.isInterrupted()) {
                    completableFuture.complete(null);
                }

            }

            @Override
            public void handle(HttpRequest request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void onClose(HttpEndpoint request) {
                routerHandler.onClose(request);
            }
        };
    }

    /**
     * 添加单个路径模式的拦截器
     *
     * @param urlPattern  URL路径模式
     * @param interceptor 拦截器实例
     * @return 路由管理器实例，支持链式调用
     */
    public Router addInterceptor(String urlPattern, Interceptor interceptor) {
        return addInterceptors(Collections.singletonList(urlPattern), interceptor);
    }

    /**
     * 添加多个路径模式的拦截器
     *
     * @param urlPatterns URL路径模式列表
     * @param interceptor 拦截器实例
     * @return 路由管理器实例，支持链式调用
     */
    public Router addInterceptors(List<String> urlPatterns, Interceptor interceptor) {
        interceptors.add(new InterceptorUnit(urlPatterns, interceptor));
        return this;
    }

    /**
     * 拦截器单元内部类
     * <p>
     * 封装拦截器及其匹配路径规则的内部类
     * </p>
     */
    private class InterceptorUnit {
        /**
         * 路径节点列表
         * <p>
         * 存储所有匹配路径对应的节点对象，用于快速匹配拦截器适用范围
         * </p>
         */
        private final List<NodePath> path;

        /**
         * 拦截器实例
         */
        private final Interceptor interceptor;

        /**
         * 构造拦截器单元
         *
         * @param patterns    路径模式列表
         * @param interceptor 拦截器实例
         */
        public InterceptorUnit(List<String> patterns, Interceptor interceptor) {
            this.interceptor = interceptor;
            this.path = new ArrayList<>();
            for (String pattern : patterns) {
                NodePath nodePath = new NodePath("/" + pattern);
                nodePath.add(pattern, new RouterHandlerImpl(Router.this, pattern, null));
                path.add(nodePath);
            }
        }

        /**
         * 获取拦截器实例
         *
         * @return 拦截器实例
         */
        public Interceptor getInterceptor() {
            return interceptor;
        }
    }

    SessionManager getSessionManager() {
        return sessionManager;
    }

    public void setSessionManager(SessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }
}