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

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.aesh.terminal.Connection;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.logging.LogLevel;
import io.netty.handler.logging.LoggingHandler;
import io.netty.handler.ssl.SslContext;
import io.netty.util.concurrent.ImmediateEventExecutor;

/**
 * Convenience class for quickly starting a Netty Tty server.
 * <p>
 * The server is open by design as a zero-config development terminal: the
 * default bind is loopback-only and no request filtering is configured. Two
 * opt-in hooks harden it for wider exposure: {@link #setUpgradeGuard} runs
 * before static file serving and WebSocket upgrades alike (failing closed
 * with 401), and {@link #setSslContext} terminates TLS on the same port.
 * Binding a non-loopback interface without a guard logs a loud warning.
 *
 * @author <a href="mailto:julien@julienviet.com">Julien Viet</a>
 */
public class NettyWebsocketTtyBootstrap {

    private static final Logger LOGGER = Logger.getLogger(NettyWebsocketTtyBootstrap.class.getName());

    private static final String DEFAULT_RESOURCE_PATH = "/org/aesh/terminal/http";

    private final ChannelGroup channelGroup = new DefaultChannelGroup(ImmediateEventExecutor.INSTANCE);
    private String host;
    private int port;
    private String resourcePath;
    private boolean serveStaticFiles;
    private SslContext sslContext;
    private BiPredicate<SocketAddress, FullHttpRequest> upgradeGuard;
    private Channel channel;
    private EventLoopGroup group;

    /**
     * Creates a new bootstrap with default host (localhost) and port (8080).
     */
    public NettyWebsocketTtyBootstrap() {
        this.host = "localhost";
        this.port = 8080;
        this.resourcePath = DEFAULT_RESOURCE_PATH;
        this.serveStaticFiles = true;
    }

    /**
     * Returns the host address the server will bind to.
     *
     * @return the host address
     */
    public String getHost() {
        return host;
    }

    /**
     * Sets the host address for the server to bind to.
     *
     * @param host the host address
     * @return this bootstrap instance for method chaining
     */
    public NettyWebsocketTtyBootstrap setHost(String host) {
        this.host = host;
        return this;
    }

    /**
     * Returns the port the server will listen on.
     *
     * @return the port number
     */
    public int getPort() {
        return port;
    }

    /**
     * Sets the port for the server to listen on.
     *
     * @param port the port number
     * @return this bootstrap instance for method chaining
     */
    public NettyWebsocketTtyBootstrap setPort(int port) {
        this.port = port;
        return this;
    }

    /**
     * Returns the classpath resource path for static files.
     *
     * @return the resource path
     */
    public String getResourcePath() {
        return resourcePath;
    }

    /**
     * Sets the classpath resource path for serving static files.
     * The path should start with "/" and point to a classpath location.
     * For example, "/com/example/myapp/web" would serve files from that package.
     *
     * @param resourcePath the classpath resource path
     * @return this bootstrap instance for method chaining
     */
    public NettyWebsocketTtyBootstrap setResourcePath(String resourcePath) {
        this.resourcePath = resourcePath;
        return this;
    }

    /**
     * Returns whether static file serving is enabled.
     *
     * @return true if static files are served, false for WebSocket-only mode
     */
    public boolean isServeStaticFiles() {
        return serveStaticFiles;
    }

    /**
     * Enables or disables static file serving.
     * When disabled, only WebSocket connections at /ws are handled.
     * HTTP requests to other paths will receive a 404 response.
     *
     * @param serveStaticFiles true to serve static files, false for WebSocket-only mode
     * @return this bootstrap instance for method chaining
     */
    public NettyWebsocketTtyBootstrap setServeStaticFiles(boolean serveStaticFiles) {
        this.serveStaticFiles = serveStaticFiles;
        return this;
    }

    /**
     * Sets a guard evaluated before serving any HTTP request on this server:
     * static files and WebSocket upgrades alike. A request is only served
     * when the guard returns {@code true}; a rejected request — or a guard
     * that throws — is answered with 401 and never reaches the terminal.
     * <p>
     * The guard runs on the server's event loop and must be fast and
     * non-blocking. Typical checks are bearer tokens or {@code Origin}
     * allowlists (which defend against cross-site WebSocket hijacking from
     * a browser). Note that browsers send no custom headers on a WebSocket
     * upgrade and no {@code Origin} on a plain page load, so token guards
     * are usually combined with a {@code /ws?token=...} query string, and
     * {@code Origin}-based guards should inspect the {@code Upgrade} header
     * when static files are served.
     *
     * @param upgradeGuard the request guard, or null to remove a previously set guard
     * @return this bootstrap instance for method chaining
     */
    public NettyWebsocketTtyBootstrap setUpgradeGuard(Predicate<FullHttpRequest> upgradeGuard) {
        if (upgradeGuard == null) {
            this.upgradeGuard = null;
        } else {
            this.upgradeGuard = (address, request) -> upgradeGuard.test(request);
        }
        return this;
    }

    /**
     * Variant of {@link #setUpgradeGuard(Predicate)} that also receives the
     * TCP peer address of the request, enabling source-IP filtering. It is
     * named differently so that {@code setUpgradeGuard(null)} stays
     * unambiguous.
     *
     * @param upgradeGuard the request guard taking the peer address and the request, or null to remove a previously set guard
     * @return this bootstrap instance for method chaining
     */
    public NettyWebsocketTtyBootstrap setUpgradeGuardWithAddress(
            BiPredicate<SocketAddress, FullHttpRequest> upgradeGuard) {
        this.upgradeGuard = upgradeGuard;
        return this;
    }

    /**
     * Returns the SSL context used to terminate TLS, or null for plain HTTP.
     *
     * @return the SSL context, or null
     */
    public SslContext getSslContext() {
        return sslContext;
    }

    /**
     * Terminates TLS on the same port, serving the terminal page over HTTPS
     * and the WebSocket over WSS. The static client already picks the
     * secure scheme when loaded over HTTPS.
     *
     * @param sslContext a server SSL context, or null to disable TLS
     * @return this bootstrap instance for method chaining
     * @throws IllegalArgumentException when the context is not a server context
     */
    public NettyWebsocketTtyBootstrap setSslContext(SslContext sslContext) {
        if (sslContext != null && !sslContext.isServer()) {
            throw new IllegalArgumentException("SslContext must be a server context, see SslContextBuilder.forServer(...)");
        }
        this.sslContext = sslContext;
        return this;
    }

    /**
     * Starts the server asynchronously with callback-based completion notification.
     *
     * @param handler the handler to invoke for each new connection
     * @param doneHandler the callback invoked when startup completes (with null on success, or the error)
     */
    public void start(Consumer<Connection> handler, Consumer<Throwable> doneHandler) {
        group = new NioEventLoopGroup();

        ServerBootstrap b = new ServerBootstrap();
        b.group(group)
                .channel(NioServerSocketChannel.class)
                .handler(new LoggingHandler(LogLevel.INFO))
                .childHandler(new TtyServerInitializer(channelGroup, handler, resourcePath, serveStaticFiles,
                        upgradeGuard, sslContext));

        final boolean guarded = upgradeGuard != null;
        ChannelFuture f = b.bind(host, port);
        f.addListener(abc -> {
            if (abc.isSuccess()) {
                channel = f.channel();
                warnIfExposed(channel, guarded);
                doneHandler.accept(null);
            } else {
                doneHandler.accept(abc.cause());
            }
        });
    }

    /**
     * Makes a non-loopback bind without a guard visible: the terminal is a
     * full shell, so silent wide exposure deserves a loud log line. The
     * zero-config loopback default stays quiet.
     */
    private void warnIfExposed(Channel bound, boolean guarded) {
        if (guarded) {
            return;
        }
        SocketAddress local = bound.localAddress();
        if (!(local instanceof InetSocketAddress)) {
            return;
        }
        InetAddress address = ((InetSocketAddress) local).getAddress();
        if (address != null && address.isLoopbackAddress()) {
            return;
        }
        LOGGER.log(Level.WARNING,
                "The WebSocket terminal is bound to {0}, a non-loopback address, without an upgrade guard; "
                        + "any client that can reach this port gets full terminal access. "
                        + "Configure setUpgradeGuard(...) to restrict access.",
                local);
    }

    /**
     * Starts the server asynchronously and returns a CompletableFuture.
     *
     * @param handler the handler to invoke for each new connection
     * @return a CompletableFuture that completes when the server has started
     */
    public CompletableFuture<Void> start(Consumer<Connection> handler) {
        CompletableFuture<Void> fut = new CompletableFuture<>();
        start(handler, startedHandler(fut));
        return fut;
    }

    /**
     * Stops the server, closing all channels and shutting down the event loop group.
     *
     * @return a CompletableFuture that completes when the server has stopped
     */
    public CompletableFuture<Void> stop() {
        CompletableFuture<Void> fut = new CompletableFuture<>();
        try {
            if (channel != null) {
                channel.close().syncUninterruptibly();
                channel = null;
            }
            channelGroup.close().syncUninterruptibly();
        } catch (Exception e) {
            // best effort
        } finally {
            if (group != null) {
                group.shutdownGracefully(0, 5, java.util.concurrent.TimeUnit.SECONDS)
                        .addListener(f -> fut.complete(null));
            } else {
                fut.complete(null);
            }
        }
        return fut;
    }

    private Consumer<Throwable> startedHandler(CompletableFuture<?> fut) {
        return err -> {
            if (err == null) {
                fut.complete(null);
            } else {
                fut.completeExceptionally(err);
            }
        };
    }
}
