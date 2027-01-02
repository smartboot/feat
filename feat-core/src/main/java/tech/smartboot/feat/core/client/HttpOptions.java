/*
 *  Copyright (C) [2024] smartboot [zhengjunweimail@163.com]
 *
 *  企业用户未经smartboot组织特别许可，需遵循Apache-2.0开源协议合理合法使用本项目。
 *
 *   Enterprise users are required to use this project reasonably
 *   and legally in accordance with the Apache-2.0 open source agreement
 *  without special permission from the smartboot organization.
 */

package tech.smartboot.feat.core.client;

import io.github.smartboot.socket.Plugin;
import io.github.smartboot.socket.extension.multiplex.MultiplexOptions;
import io.github.smartboot.socket.extension.plugins.StreamMonitorPlugin;

import tech.smartboot.feat.core.common.HttpProtocol;

import java.nio.channels.AsynchronousChannelGroup;
import java.util.Map;

/**
 * @author 三刀 zhengjunweimail@163.com
 * @version v1.0.0
 */
public final class HttpOptions extends Options<HttpResponse> {

    private final MultiplexOptions multiplexOptions;
    private HttpProtocol protocol = HttpProtocol.HTTP_11;
    private boolean https, h2Unsupported;
    private int connectTimeout = 3000, readBufferSize = 4096;
    private AsynchronousChannelGroup group;

    /** Explicitly select HTTP/1.1 (default) or experimental cleartext HTTP/2 prior knowledge. */
    public HttpOptions protocol(HttpProtocol protocol) {
        if (protocol != HttpProtocol.HTTP_11 && protocol != HttpProtocol.HTTP_2)
            throw new IllegalArgumentException("unsupported client protocol");
        this.protocol = protocol;
        return this;
    }

    boolean isHttp2() { return protocol == HttpProtocol.HTTP_2; }
    int h2ConnectTimeout() { return connectTimeout > 0 ? connectTimeout : 3000; }
    int h2ReadBufferSize() { return readBufferSize; }
    AsynchronousChannelGroup h2Group() { return group; }
    void checkHttp2() {
        if (https || getProxy() != null || h2Unsupported)
            throw new UnsupportedOperationException("experimental h2c does not support TLS, proxy, plugins or custom write/idle settings");
    }

    HttpOptions(MultiplexOptions multiplexOptions, String host, int port) {
        super(host, port);
        this.multiplexOptions = multiplexOptions;
        multiplexOptions.setHost(host);
        multiplexOptions.setPort(port);
    }


    /**
     * 设置建立连接的超时时间
     */
    public HttpOptions connectTimeout(int connectTimeout) {
        this.connectTimeout = connectTimeout;
        multiplexOptions.connectTimeout(connectTimeout);
        return this;
    }

    /**
     * 设置 Http 代理服务器
     *
     * @param host     代理服务器地址
     * @param port     代理服务器端口
     * @param username 授权账户
     * @param password 授权密码
     */
    public HttpOptions proxy(String host, int port, String username, String password) {
        multiplexOptions.setHost(host);
        multiplexOptions.setPort(port);
        super.proxy(host, port, username, password);
        return this;
    }

    /**
     * 连接代理服务器
     *
     * @param host 代理服务器地址
     * @param port 代理服务器端口
     */
    public HttpOptions proxy(String host, int port) {
        return this.proxy(host, port, null, null);
    }


    public HttpOptions readBufferSize(int readBufferSize) {
        this.readBufferSize = readBufferSize;
        multiplexOptions.setReadBuffer(readBufferSize);
        return this;
    }

    public HttpOptions setWriteBufferSize(int writeBufferSize) {
        h2Unsupported = true;
        multiplexOptions.setWriteBuffer(writeBufferSize, 2);
        return this;
    }

    /**
     * 启用 debug 模式后会打印码流
     */
    public HttpOptions debug(boolean debug) {
        if (debug) {
            addPlugin(new StreamMonitorPlugin<>(StreamMonitorPlugin.BLUE_TEXT_INPUT_STREAM, StreamMonitorPlugin.RED_TEXT_OUTPUT_STREAM));
        }
        return this;
    }

    public HttpOptions addPlugin(Plugin<HttpResponse> plugin) {
        h2Unsupported = true;
        Plugin p = plugin;
        multiplexOptions.addPlugin(p);
        return this;
    }


    HttpOptions setHttps(boolean https) {
        this.https = https;
        multiplexOptions.setSsl(https);
        return this;
    }

    public HttpOptions group(AsynchronousChannelGroup group) {
        this.group = group;
        multiplexOptions.group(group);
        return this;
    }

    public HttpOptions idleTimeout(int idleTimeout) {
        h2Unsupported = true;
        multiplexOptions.idleTimeout(idleTimeout);
        return this;
    }

    public HttpOptions maxConnections(int maxConnections) {
        multiplexOptions.maxConnections(maxConnections);
        return this;
    }

    @Override
    public HttpOptions setHeaders(Map<String, String> headers) {
        super.setHeaders(headers);
        return this;
    }

    @Override
    public HttpOptions addHeader(String name, String value) {
        super.addHeader(name, value);
        return this;
    }
}
