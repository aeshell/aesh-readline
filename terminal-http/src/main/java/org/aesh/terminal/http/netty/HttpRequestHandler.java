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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.SocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.aesh.terminal.http.HttpTtyConnection;

import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpVersion;

/**
 * Netty channel handler for processing HTTP requests and serving static resources.
 * <p>
 * When an upgrade guard is configured, it runs before anything else — static
 * file serving and WebSocket upgrade forwarding alike — and a rejected or
 * failing guard answers with 401 without forwarding the request.
 * <p>
 * Static requests are sanitized before the classpath lookup: the path is
 * matched before any query string, decoded exactly once, and rejected unless
 * it stays strictly below the configured resource path. Requests resolving
 * to directories or {@code .class} entries are answered with 404.
 *
 * @author <a href="mailto:julien@julienviet.com">Julien Viet</a>
 */
public class HttpRequestHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

    private final String wsUri;
    private final String resourcePath;
    private final BiPredicate<SocketAddress, FullHttpRequest> upgradeGuard;

    private static final Logger LOGGER = Logger.getLogger(HttpRequestHandler.class.getName());
    private static final Map<String, String> CONTENT_TYPES;

    static {
        CONTENT_TYPES = new HashMap<>();
        CONTENT_TYPES.put("html", "text/html");
        CONTENT_TYPES.put("js", "application/javascript");
        CONTENT_TYPES.put("css", "text/css");
    }

    /**
     * Creates a new HTTP request handler with the specified WebSocket URI.
     * Uses the default resource path for static files.
     *
     * @param wsUri the URI path for WebSocket upgrade requests
     */
    public HttpRequestHandler(String wsUri) {
        this(wsUri, "/org/aesh/terminal/http");
    }

    /**
     * Creates a new HTTP request handler with the specified WebSocket URI and resource path.
     *
     * @param wsUri the URI path for WebSocket upgrade requests
     * @param resourcePath the classpath resource path for static files, or null to disable static file serving
     */
    public HttpRequestHandler(String wsUri, String resourcePath) {
        this(wsUri, resourcePath, null);
    }

    /**
     * Creates a new HTTP request handler with the specified WebSocket URI, resource path
     * and upgrade guard.
     *
     * @param wsUri the URI path for WebSocket upgrade requests
     * @param resourcePath the classpath resource path for static files, or null to disable static file serving
     * @param upgradeGuard the guard evaluated before serving any request, or null for no guard
     */
    public HttpRequestHandler(String wsUri, String resourcePath,
            BiPredicate<SocketAddress, FullHttpRequest> upgradeGuard) {
        this.wsUri = wsUri;
        this.resourcePath = resourcePath;
        this.upgradeGuard = upgradeGuard;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
        if (upgradeGuard != null && !passesGuard(ctx, request)) {
            return;
        }
        String path = requestPath(request.uri());
        if (wsUri.equalsIgnoreCase(path)) {
            ctx.fireChannelRead(request.retain());
            return;
        }
        if (HttpHeaders.is100ContinueExpected(request)) {
            send100Continue(ctx);
        }
        if (resourcePath == null) {
            sendStatus(ctx, request, HttpResponseStatus.NOT_FOUND);
            return;
        }
        serveStatic(ctx, request, path);
    }

    /**
     * Evaluates the upgrade guard, failing closed: a rejected request — or a
     * guard that throws — is answered with 401 and never forwarded.
     */
    private boolean passesGuard(ChannelHandlerContext ctx, FullHttpRequest request) {
        try {
            if (upgradeGuard.test(ctx.channel().remoteAddress(), request)) {
                return true;
            }
            // Log the path only: query strings commonly carry auth tokens.
            LOGGER.log(Level.FINE, "Upgrade guard rejected {0}", requestPath(request.uri()));
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Upgrade guard threw for " + requestPath(request.uri()) + ", rejecting", e);
        }
        sendStatus(ctx, request, HttpResponseStatus.UNAUTHORIZED);
        return false;
    }

    /**
     * Serves a static resource after sanitizing the request path. The lookup
     * only happens for paths that stay strictly below the resource root.
     */
    private void serveStatic(ChannelHandlerContext ctx, FullHttpRequest request, String rawPath) {
        String path = sanitize(rawPath);
        if (path == null) {
            LOGGER.log(Level.FINE, "Rejected potentially unsafe request path {0}", rawPath);
            sendStatus(ctx, request, HttpResponseStatus.BAD_REQUEST);
            return;
        }
        if ("/".equals(path)) {
            path = "/index.html";
        }
        if (isClassResource(path)) {
            // The default resource path shares its package with compiled
            // classes; serving bytecode would leak implementation details.
            sendStatus(ctx, request, HttpResponseStatus.NOT_FOUND);
            return;
        }
        String base = resourcePath.endsWith("/") ? resourcePath.substring(0, resourcePath.length() - 1) : resourcePath;
        URL res = HttpTtyConnection.class.getResource(base + path);
        if (res == null || !isReadableFileResource(res, base, path)) {
            sendStatus(ctx, request, HttpResponseStatus.NOT_FOUND);
            return;
        }
        FullHttpResponse response = new DefaultFullHttpResponse(request.protocolVersion(), HttpResponseStatus.OK);
        try (InputStream in = res.openStream()) {
            byte[] tmp = new byte[8192];
            for (int l = in.read(tmp); l != -1; l = in.read(tmp)) {
                response.content().writeBytes(tmp, 0, l);
            }
        } catch (Exception e) {
            // The buffer never reaches the channel on this path; release
            // it instead of leaking its ref-counted memory.
            response.release();
            LOGGER.log(Level.WARNING, "Failed to serve static resource", e);
            sendStatus(ctx, request, HttpResponseStatus.INTERNAL_SERVER_ERROR);
            return;
        }
        String contentType = contentTypeFor(path);
        if (contentType != null) {
            response.headers().set(HttpHeaderNames.CONTENT_TYPE, contentType);
        }
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, response.content().readableBytes());
        response.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
        ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    /**
     * Extracts the request path: the URI up to but excluding any query
     * string or fragment, so {@code /ws?token=...} still routes to the
     * WebSocket upgrade.
     */
    private static String requestPath(String uri) {
        String path = uri;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        int fragment = path.indexOf('#');
        if (fragment >= 0) {
            path = path.substring(0, fragment);
        }
        return path;
    }

    /**
     * Validates a request path for static serving and returns the decoded
     * form, or {@code null} when the path must be rejected. Rejects: paths
     * not starting with {@code /}, backslashes and NUL bytes (raw or
     * encoded), malformed or encoded path separators, and any {@code .} or
     * {@code ..} path segment after a single percent-decode — the decoded
     * path can therefore only point strictly below the resource root.
     */
    private static String sanitize(String rawPath) {
        if (rawPath.isEmpty() || rawPath.charAt(0) != '/') {
            return null;
        }
        if (rawPath.indexOf('\\') >= 0 || rawPath.indexOf('\0') >= 0) {
            return null;
        }
        String upper = rawPath.toUpperCase(Locale.ROOT);
        if (upper.contains("%2F") || upper.contains("%5C")) {
            return null;
        }
        String decoded = percentDecode(rawPath);
        if (decoded == null || decoded.indexOf('\\') >= 0 || decoded.indexOf('\0') >= 0) {
            return null;
        }
        for (String segment : decoded.split("/")) {
            if ("..".equals(segment) || ".".equals(segment)) {
                return null;
            }
        }
        return decoded;
    }

    /**
     * Percent-decodes exactly once, UTF-8, without the query-string {@code +}
     * handling of {@link java.net.URLDecoder}. Returns {@code null} for
     * malformed sequences.
     */
    private static String percentDecode(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
        byte[] raw = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < raw.length;) {
            if (raw[i] == '%') {
                if (i + 2 >= raw.length) {
                    return null;
                }
                int hi = hexDigit(raw[i + 1]);
                int lo = hexDigit(raw[i + 2]);
                if (hi < 0 || lo < 0) {
                    return null;
                }
                out.write((hi << 4) | lo);
                i += 3;
            } else {
                out.write(raw[i]);
                i++;
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static int hexDigit(byte b) {
        if (b >= '0' && b <= '9') {
            return b - '0';
        }
        if (b >= 'a' && b <= 'f') {
            return b - 'a' + 10;
        }
        if (b >= 'A' && b <= 'F') {
            return b - 'A' + 10;
        }
        return -1;
    }

    private static boolean isClassResource(String path) {
        return path.length() >= 6 && path.regionMatches(true, path.length() - 6, ".class", 0, 6);
    }

    private static String contentTypeFor(String path) {
        int li = path.lastIndexOf('.');
        if (li != -1 && li != path.length() - 1) {
            return CONTENT_TYPES.get(path.substring(li + 1).toLowerCase(Locale.ROOT));
        }
        return null;
    }

    /**
     * Guards the file-protocol corner cases of the classpath lookup:
     * directories (whose stream would leak a listing) answer 404, and the
     * canonical resolved file must stay under the canonical resource root
     * ({@code basePath}) — defense in depth against symlink escapes. The
     * root is derived from the resource's own URL because the resource
     * path may resolve in several classpath entries and {@code getResource}
     * returns only the first. Non-file protocols such as jar entries are
     * governed by the sanitized path alone.
     */
    private static boolean isReadableFileResource(URL res, String basePath, String requestPath) {
        if (!"file".equalsIgnoreCase(res.getProtocol())) {
            return true;
        }
        try {
            String filePath = decodeFileSystemPath(res);
            File file = new File(filePath);
            if (file.isDirectory()) {
                return false;
            }
            if (!filePath.endsWith(basePath + requestPath)) {
                LOGGER.log(Level.WARNING, "Resolved resource does not match the requested path: {0}", filePath);
                return false;
            }
            // Strip only the request path: the containment root is the
            // resource root, not the whole classpath entry.
            String resourceRoot = filePath.substring(0, filePath.length() - requestPath.length());
            String canonical = file.getCanonicalPath();
            String root = new File(resourceRoot).getCanonicalPath();
            if (!canonical.startsWith(root + File.separator)) {
                LOGGER.log(Level.WARNING, "Resolved resource escapes the static root: {0}", canonical);
                return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Converts a file-protocol URL to a filesystem path, accepting both
     * percent-encoded and raw (unencoded) non-ASCII paths — classloaders
     * differ in which they produce.
     */
    private static String decodeFileSystemPath(URL url) {
        String path = url.getPath();
        String decoded = percentDecode(path);
        return decoded != null ? decoded : path;
    }

    private static void sendStatus(ChannelHandlerContext ctx, FullHttpRequest request, HttpResponseStatus status) {
        HttpResponse response = new DefaultFullHttpResponse(request.protocolVersion(), status);
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, 0);
        response.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
        ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    private static void send100Continue(ChannelHandlerContext ctx) {
        FullHttpResponse response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.CONTINUE);
        ctx.writeAndFlush(response);
    }

    /**
     * Handles exceptions caught during channel processing by logging and closing the context.
     *
     * @param ctx the channel handler context
     * @param cause the exception that was caught
     */
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        LOGGER.log(Level.WARNING, "Exception caught during io, closing.", cause);
        ctx.close();
    }
}
