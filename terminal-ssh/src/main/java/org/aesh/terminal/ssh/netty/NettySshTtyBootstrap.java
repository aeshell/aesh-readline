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
package org.aesh.terminal.ssh.netty;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import org.aesh.terminal.Connection;
import org.aesh.terminal.ssh.TtyCommand;
import org.aesh.terminal.utils.Helper;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.netty.NettyIoServiceFactoryFactory;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.auth.password.PasswordAuthenticator;
import org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;

import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;

/**
 * Bootstrap class for starting an SSH TTY server using Netty.
 * <p>
 * Authentication is fail-safe by default: no authenticator is configured
 * out of the box and {@link #start} refuses to bring up a server that
 * would accept every password. Configure at least one of
 * {@link #setPasswordAuthenticator} or {@link #setPublicKeyAuthenticator}
 * before starting. To reproduce the accept-every-password behavior of
 * earlier versions on a trusted network, opt in explicitly with
 * {@code setPasswordAuthenticator((user, password, session) -> true)}.
 *
 * @author <a href="mailto:julien@julienviet.com">Julien Viet</a>
 */
public class NettySshTtyBootstrap {

    private String host;
    private int port;
    private Charset charset;
    private final EventLoopGroup parentGroup;
    private final EventLoopGroup childGroup;
    private SshServer server;
    private KeyPairProvider keyPairProvider;
    private PasswordAuthenticator passwordAuthenticator;
    private PublickeyAuthenticator publicKeyAuthenticator;

    /**
     * Creates a new NettySshTtyBootstrap with default settings.
     * Defaults to localhost:5000 with UTF-8 charset.
     * <p>
     * No authenticator is configured by default; {@link #start} fails
     * until one is set.
     */
    public NettySshTtyBootstrap() {
        this.host = "localhost";
        this.port = 5000;
        this.charset = StandardCharsets.UTF_8;
        this.parentGroup = new NioEventLoopGroup(1);
        this.childGroup = new NioEventLoopGroup();
        this.keyPairProvider = new SimpleGeneratorHostKeyProvider(new File("hostkey.ser").toPath());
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
     * Sets the host address for the SSH server to bind to.
     *
     * @param host the host address
     * @return this bootstrap for method chaining
     */
    public NettySshTtyBootstrap host(String host) {
        this.host = host;
        return this;
    }

    /**
     * Sets the host address for the SSH server to bind to.
     *
     * @param host the host address
     * @return this bootstrap for method chaining
     * @deprecated Use {@link #host(String)} instead.
     */
    @Deprecated
    public NettySshTtyBootstrap setHost(String host) {
        return host(host);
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
     * Sets the port for the SSH server to listen on.
     *
     * @param port the port number
     * @return this bootstrap for method chaining
     */
    public NettySshTtyBootstrap port(int port) {
        this.port = port;
        return this;
    }

    /**
     * Sets the port for the SSH server to listen on.
     *
     * @param port the port number
     * @return this bootstrap for method chaining
     * @deprecated Use {@link #port(int)} instead.
     */
    @Deprecated
    public NettySshTtyBootstrap setPort(int port) {
        return port(port);
    }

    /**
     * Sets the password authenticator for SSH connections.
     * <p>
     * When set, the server offers the {@code password} and
     * {@code keyboard-interactive} userauth methods (the latter delegates
     * to this authenticator). When {@code null} — the default — neither
     * method is offered.
     *
     * @param passwordAuthenticator the authenticator to validate username/password
     * @return this bootstrap for method chaining
     */
    public NettySshTtyBootstrap setPasswordAuthenticator(PasswordAuthenticator passwordAuthenticator) {
        this.passwordAuthenticator = passwordAuthenticator;
        return this;
    }

    /**
     * Sets the public key authenticator for SSH connections.
     * <p>
     * When {@code null} — the default — the {@code publickey} userauth
     * method is not offered at all, including Apache SSHD's built-in
     * default that would consult {@code ~/.ssh/authorized_keys} of the
     * JVM user.
     *
     * @param publicKeyAuthenticator the authenticator to validate public keys
     * @return this bootstrap for method chaining
     */
    public NettySshTtyBootstrap setPublicKeyAuthenticator(PublickeyAuthenticator publicKeyAuthenticator) {
        this.publicKeyAuthenticator = publicKeyAuthenticator;
        return this;
    }

    /**
     * Starts the SSH server asynchronously.
     * <p>
     * The future completes exceptionally when no authenticator is
     * configured.
     *
     * @param handler the connection handler for new SSH sessions
     * @return a CompletableFuture that completes when the server has started
     */
    public CompletableFuture<Void> start(Consumer<Connection> handler) {
        CompletableFuture<Void> fut = new CompletableFuture<>();
        start(handler, Helper.startedHandler(fut));
        return fut;
    }

    /**
     * Returns the key pair provider used for SSH host keys.
     *
     * @return the key pair provider
     */
    public KeyPairProvider getKeyPairProvider() {
        return keyPairProvider;
    }

    /**
     * Sets the key pair provider for SSH host keys.
     *
     * @param keyPairProvider the key pair provider
     * @return this bootstrap for method chaining
     */
    public NettySshTtyBootstrap setKeyPairProvider(KeyPairProvider keyPairProvider) {
        this.keyPairProvider = keyPairProvider;
        return this;
    }

    /**
     * Returns the character set used for encoding/decoding.
     *
     * @return the charset
     */
    public Charset getCharset() {
        return charset;
    }

    /**
     * Sets the character set for encoding/decoding.
     *
     * @param charset the charset to use
     * @return this bootstrap for method chaining
     */
    public NettySshTtyBootstrap charset(Charset charset) {
        this.charset = charset;
        return this;
    }

    /**
     * Sets the character set for encoding/decoding.
     *
     * @param charset the charset to use
     * @deprecated Use {@link #charset(Charset)} instead.
     */
    @Deprecated
    public void setCharset(Charset charset) {
        charset(charset);
    }

    /**
     * Starts the SSH server with a callback for completion notification.
     * <p>
     * Fails without binding a port when no authenticator is configured:
     * at least one of {@link #setPasswordAuthenticator} or
     * {@link #setPublicKeyAuthenticator} must be called first.
     *
     * @param factory the connection handler factory for new SSH sessions
     * @param doneHandler callback invoked with null on success, or the exception on failure
     */
    public void start(Consumer<Connection> factory, Consumer<Throwable> doneHandler) {
        if (passwordAuthenticator == null && publicKeyAuthenticator == null) {
            doneHandler.accept(new IllegalStateException(
                    "No SSH authenticator configured: call setPasswordAuthenticator(...) and/or "
                            + "setPublicKeyAuthenticator(...) before start(). Password authentication "
                            + "is no longer enabled by default"));
            return;
        }
        server = SshServer.setUpDefaultServer();
        server.setIoServiceFactoryFactory(new NettyIoServiceFactoryFactory(childGroup));
        server.setPort(port);
        server.setHost(host);
        server.setKeyPairProvider(keyPairProvider);
        if (passwordAuthenticator != null) {
            server.setPasswordAuthenticator(passwordAuthenticator);
        } else {
            // setUpDefaultServer() pre-installs a keyboard-interactive
            // authenticator that delegates to the password authenticator;
            // with none configured it would still advertise the
            // keyboard-interactive userauth method, so clear it.
            server.setKeyboardInteractiveAuthenticator(null);
        }
        // Unconditional: setUpDefaultServer() pre-installs a default
        // authorized-keys authenticator consulting ~/.ssh/authorized_keys
        // of the JVM user; an explicit null keeps a password-only server
        // from silently trusting those keys.
        server.setPublickeyAuthenticator(publicKeyAuthenticator);
        server.setShellFactory(channelSession -> new TtyCommand(charset, factory));
        try {
            server.start();
        } catch (Exception e) {
            doneHandler.accept(e);
            return;
        }
        doneHandler.accept(null);
    }

    /**
     * The underlying server created by the last
     * {@link #start(Consumer, Consumer)} call: {@code null} when start()
     * was never called or bailed out before creating the server (no
     * authenticator configured). The field is assigned before the server
     * binds, so a failed bind still leaves it non-null. Package-private
     * test seam for asserting how configured authenticators translate
     * into advertised userauth methods.
     *
     * @return the server, or null
     */
    SshServer getServer() {
        return server;
    }

    /**
     * Stops the SSH server asynchronously.
     *
     * @return a CompletableFuture that completes when the server has stopped
     */
    public CompletableFuture<Void> stop() {
        CompletableFuture<Void> fut = new CompletableFuture<>();
        stop(Helper.stoppedHandler(fut));
        return fut;
    }

    /**
     * Stops the SSH server with a callback for completion notification.
     *
     * @param doneHandler callback invoked with null on success, or the exception on failure
     */
    public void stop(Consumer<Throwable> doneHandler) {
        if (server != null) {
            try {
                server.stop();
            } catch (IOException e) {
                doneHandler.accept(e);
                return;
            } finally {
                childGroup.shutdownGracefully(0, 5, java.util.concurrent.TimeUnit.SECONDS);
                parentGroup.shutdownGracefully(0, 5, java.util.concurrent.TimeUnit.SECONDS);
            }
            doneHandler.accept(null);
        } else {
            // start() was never called or bailed out before creating the
            // server, but the event loop groups have existed since
            // construction — release them so a declined start does not
            // leak their selectors. stop() is terminal either way.
            childGroup.shutdownGracefully(0, 5, java.util.concurrent.TimeUnit.SECONDS);
            parentGroup.shutdownGracefully(0, 5, java.util.concurrent.TimeUnit.SECONDS);
            doneHandler.accept(new IllegalStateException("Server not started"));
        }
    }
}
