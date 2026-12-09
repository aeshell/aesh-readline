/*
 * JBoss, Home of Professional Open Source
 * Copyright 2017 Red Hat Inc. and/or its affiliates and other contributors
 * as indicated by the @authors tag. All rights reserved.
 * See the copyright.txt in the distribution for a
 * full listing of individual contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.aesh.terminal.http.netty;

import java.net.SocketAddress;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

import org.aesh.terminal.Connection;

import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolConfig;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.stream.ChunkedWriteHandler;

/**
 * Netty channel initializer that sets up the HTTP and WebSocket pipeline for TTY connections.
 *
 * @author <a href="mailto:julien@julienviet.com">Julien Viet</a>
 */
public class TtyServerInitializer extends ChannelInitializer<SocketChannel> {

    private final ChannelGroup group;
    private final Consumer<Connection> handler;
    private final String resourcePath;
    private final boolean serveStaticFiles;
    private final BiPredicate<SocketAddress, FullHttpRequest> upgradeGuard;
    private final SslContext sslContext;

    /**
     * Creates a new server initializer with the specified channel group and connection handler.
     *
     * @param group the channel group for managing active channels
     * @param handler the handler to invoke for each new connection
     */
    public TtyServerInitializer(ChannelGroup group, Consumer<Connection> handler) {
        this(group, handler, "/org/aesh/terminal/http", true);
    }

    /**
     * Creates a new server initializer with configurable static file serving.
     *
     * @param group the channel group for managing active channels
     * @param handler the handler to invoke for each new connection
     * @param resourcePath the classpath resource path for static files
     * @param serveStaticFiles whether to serve static files
     */
    public TtyServerInitializer(ChannelGroup group, Consumer<Connection> handler,
            String resourcePath, boolean serveStaticFiles) {
        this(group, handler, resourcePath, serveStaticFiles, null, null);
    }

    /**
     * Creates a new server initializer with configurable static file serving,
     * request guarding and optional TLS.
     *
     * @param group the channel group for managing active channels
     * @param handler the handler to invoke for each new connection
     * @param resourcePath the classpath resource path for static files
     * @param serveStaticFiles whether to serve static files
     * @param upgradeGuard the guard evaluated before serving any request, or null for no guard
     * @param sslContext the server SSL context for TLS, or null for plain HTTP
     */
    public TtyServerInitializer(ChannelGroup group, Consumer<Connection> handler,
            String resourcePath, boolean serveStaticFiles,
            BiPredicate<SocketAddress, FullHttpRequest> upgradeGuard, SslContext sslContext) {
        this.group = group;
        this.handler = handler;
        this.resourcePath = resourcePath;
        this.serveStaticFiles = serveStaticFiles;
        this.upgradeGuard = upgradeGuard;
        this.sslContext = sslContext;
    }

    @Override
    protected void initChannel(SocketChannel ch) {
        ChannelPipeline pipeline = ch.pipeline();
        if (sslContext != null) {
            pipeline.addLast(sslContext.newHandler(ch.alloc()));
        }
        pipeline.addLast(new HttpServerCodec());
        pipeline.addLast(new ChunkedWriteHandler());
        pipeline.addLast(new HttpObjectAggregator(64 * 1024));
        pipeline.addLast(new HttpRequestHandler("/ws", serveStaticFiles ? resourcePath : null, upgradeGuard));
        pipeline.addLast(new WebSocketServerProtocolHandler(WebSocketServerProtocolConfig.newBuilder()
                .websocketPath("/ws")
                // Accept /ws?token=... query strings: browsers cannot send
                // Authorization headers on a WebSocket upgrade, so guards
                // commonly authenticate from the query string. Exact /ws
                // still matches; /wsfoo does not.
                .checkStartsWith(true)
                .build()));
        pipeline.addLast(new TtyWebSocketFrameHandler(group, handler));
    }
}
