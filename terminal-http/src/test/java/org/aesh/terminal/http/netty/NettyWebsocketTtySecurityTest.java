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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import jakarta.websocket.ClientEndpointConfig;
import jakarta.websocket.ContainerProvider;
import jakarta.websocket.Endpoint;
import jakarta.websocket.EndpointConfig;
import jakarta.websocket.Session;
import jakarta.websocket.WebSocketContainer;

import org.aesh.terminal.Connection;
import org.aesh.terminal.TestBase;
import org.junit.After;
import org.junit.Assume;
import org.junit.Test;

import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;

/**
 * Verifies the terminal-http security surface (#423): the upgrade guard
 * runs before static serving and WebSocket upgrades and fails closed, a
 * non-loopback bind without a guard warns, static serving rejects path
 * traversal, and TLS terminates on the same port for HTTPS and WSS.
 * <p>
 * Traversal probes go over a raw socket: {@link HttpURLConnection} and
 * {@code URI} normalize {@code ..} segments client-side and would hide
 * the paths under test.
 */
public class NettyWebsocketTtySecurityTest {

    private static final int TIMEOUT_SECS = 10;
    private static final String TOKEN = "s3cret";

    private NettyWebsocketTtyBootstrap bootstrap;
    private final List<Connection> connections = Collections.synchronizedList(new ArrayList<Connection>());
    private final List<Session> sessions = Collections.synchronizedList(new ArrayList<Session>());
    private final List<Handler> installedHandlers = new ArrayList<>();
    private int port;

    @After
    public void tearDown() {
        for (Session session : new ArrayList<>(sessions)) {
            try {
                session.close();
            } catch (Exception ignore) {
            }
        }
        sessions.clear();
        if (bootstrap != null) {
            try {
                bootstrap.stop().get(TIMEOUT_SECS, TimeUnit.SECONDS);
            } catch (Exception ignore) {
            }
            bootstrap = null;
        }
        Logger logger = Logger.getLogger(NettyWebsocketTtyBootstrap.class.getName());
        for (Handler handler : installedHandlers) {
            logger.removeHandler(handler);
        }
        installedHandlers.clear();
    }

    // ==================== upgrade guard ====================

    @Test
    public void testGuardRejectsUnauthenticatedStaticRequest() throws Exception {
        startServer(new NettyWebsocketTtyBootstrap().setUpgradeGuard(bearerGuard()));
        assertEquals(401, httpGet("/", null, null).getResponseCode());
        assertTrue("connection handler must not be invoked for a rejected request", connections.isEmpty());
    }

    @Test
    public void testGuardAcceptsAuthenticatedStaticRequest() throws Exception {
        startServer(new NettyWebsocketTtyBootstrap().setUpgradeGuard(bearerGuard()));
        HttpURLConnection conn = httpGet("/", HttpHeaderNames.AUTHORIZATION.toString(), TOKEN);
        assertEquals(200, conn.getResponseCode());
        assertEquals("text/html", conn.getContentType());
        assertTrue(readBody(conn).contains("<!doctype html>"));
    }

    @Test
    public void testGuardRejectsWebSocketUpgradeWithoutToken() throws Exception {
        startServer(new NettyWebsocketTtyBootstrap().setUpgradeGuard(bearerGuard()));
        assertTrue("handshake must be answered with 401", rawWsHandshake("/ws").startsWith("HTTP/1.1 401"));
        try {
            connectWs("/ws", null);
            fail("handshake must be rejected without a token");
        } catch (Exception expected) {
        }
        assertTrue("connection handler must not be invoked for a rejected handshake", connections.isEmpty());
    }

    @Test
    public void testGuardAcceptsWebSocketUpgradeWithToken() throws Exception {
        startServer(new NettyWebsocketTtyBootstrap().setUpgradeGuard(bearerGuard()));
        Session session = connectWs("/ws", Collections.singletonMap(HttpHeaderNames.AUTHORIZATION.toString(), TOKEN));
        assertTrue(session.isOpen());
        waitUntilHandlerInvoked(1);
    }

    @Test
    public void testGuardAcceptsTokenAsQueryStringOnWs() throws Exception {
        // Browsers cannot send Authorization headers on a WebSocket
        // upgrade, so guards commonly authenticate from the query string.
        startServer(new NettyWebsocketTtyBootstrap().setUpgradeGuard(
                request -> request.uri().contains("token=" + TOKEN)));
        Session session = connectWs("/ws?token=" + TOKEN, null);
        assertTrue(session.isOpen());
        waitUntilHandlerInvoked(1);
    }

    @Test
    public void testGuardRejectsWrongQueryTokenOnWs() throws Exception {
        startServer(new NettyWebsocketTtyBootstrap().setUpgradeGuard(
                request -> request.uri().contains("token=" + TOKEN)));
        assertTrue("wrong token must be answered with 401",
                rawWsHandshake("/ws?token=wrong").startsWith("HTTP/1.1 401"));
        try {
            connectWs("/ws?token=wrong", null);
            fail("handshake must be rejected with a wrong token");
        } catch (Exception expected) {
        }
        assertTrue(connections.isEmpty());
    }

    @Test
    public void testOriginAllowlistOnStaticRequests() throws Exception {
        // Over a raw socket: HttpURLConnection silently drops the Origin
        // header as restricted.
        startServer(new NettyWebsocketTtyBootstrap().setUpgradeGuard(
                request -> "http://trusted.example".equals(request.headers().get(HttpHeaderNames.ORIGIN))));
        assertTrue(statusOf(rawGet("/", "Origin: http://trusted.example")).startsWith("HTTP/1.1 200"));
        assertTrue(statusOf(rawGet("/", "Origin: http://evil.example")).startsWith("HTTP/1.1 401"));
        assertTrue(statusOf(rawGet("/")).startsWith("HTTP/1.1 401"));
    }

    @Test
    public void testOriginAllowlistOnWsUpgrade() throws Exception {
        // Cross-site WebSocket hijacking defense: the guard must gate the
        // upgrade itself, not only page loads.
        startServer(new NettyWebsocketTtyBootstrap().setUpgradeGuard(
                request -> "http://trusted.example".equals(request.headers().get(HttpHeaderNames.ORIGIN))));
        String allowed = rawWsHandshake("/ws", "Origin: http://trusted.example");
        assertTrue("trusted origin must upgrade, got: " + allowed, allowed.startsWith("HTTP/1.1 101"));
        waitUntilHandlerInvoked(1);
        assertTrue("untrusted origin must be rejected, got: " + rawWsHandshake("/ws", "Origin: http://evil.example"),
                rawWsHandshake("/ws", "Origin: http://evil.example").startsWith("HTTP/1.1 401"));
        assertTrue("missing origin must be rejected, got: " + rawWsHandshake("/ws"),
                rawWsHandshake("/ws").startsWith("HTTP/1.1 401"));
        assertEquals("only the trusted upgrade may open a connection", 1, connections.size());
    }

    @Test
    public void testSourceAddressGuardReceivesPeerAddress() throws Exception {
        final List<SocketAddress> seen = Collections.synchronizedList(new ArrayList<SocketAddress>());
        BiPredicate<SocketAddress, FullHttpRequest> guard = (address, request) -> {
            seen.add(address);
            return address instanceof InetSocketAddress
                    && ((InetSocketAddress) address).getAddress() != null
                    && ((InetSocketAddress) address).getAddress().isLoopbackAddress();
        };
        startServer(new NettyWebsocketTtyBootstrap().setUpgradeGuardWithAddress(guard));
        assertEquals(200, httpGet("/", null, null).getResponseCode());
        assertEquals("guard must receive the TCP peer address", 1, seen.size());
        assertTrue("peer must be an InetSocketAddress, got: " + seen.get(0),
                seen.get(0) instanceof InetSocketAddress);
    }

    @Test
    public void testThrowingGuardFailsClosed() throws Exception {
        startServer(new NettyWebsocketTtyBootstrap().setUpgradeGuard(request -> {
            throw new IllegalStateException("guard exploded");
        }));
        assertEquals(401, httpGet("/", null, null).getResponseCode());
        assertTrue("a failing guard must not leak the request through", connections.isEmpty());
    }

    // ==================== non-loopback exposure warning ====================

    @Test
    public void testNoWarningOnLoopbackBind() throws Exception {
        List<LogRecord> warnings = captureWarnings();
        startServer(new NettyWebsocketTtyBootstrap());
        assertTrue("loopback bind must not warn", warnings.isEmpty());
    }

    @Test
    public void testWarningOnWildcardBindWithoutGuard() throws Exception {
        List<LogRecord> warnings = captureWarnings();
        startServer(new NettyWebsocketTtyBootstrap().setHost("0.0.0.0"));
        assertFalse("wildcard bind without a guard must warn", warnings.isEmpty());
        boolean namesGuard = false;
        synchronized (warnings) {
            for (LogRecord record : warnings) {
                namesGuard = namesGuard || (record.getMessage() != null
                        && record.getMessage().contains("setUpgradeGuard"));
            }
        }
        assertTrue("warning must tell how to restrict access", namesGuard);
    }

    @Test
    public void testNoWarningOnWildcardBindWithGuard() throws Exception {
        List<LogRecord> warnings = captureWarnings();
        startServer(new NettyWebsocketTtyBootstrap().setHost("0.0.0.0").setUpgradeGuard(bearerGuard()));
        assertTrue("guarded bind must not warn", warnings.isEmpty());
    }

    // ==================== static serving hardening ====================

    @Test
    public void testStaticServingRejectsPathTraversal() throws Exception {
        startServer(new NettyWebsocketTtyBootstrap());
        // Sanity: normal serving works, query strings included.
        assertTrue(statusOf(rawGet("/")).startsWith("HTTP/1.1 200"));
        assertTrue(rawGet("/").contains("<!doctype html>"));
        assertTrue(statusOf(rawGet("/index.html?v=1")).startsWith("HTTP/1.1 200"));
        // Traversal and encoded-separator attacks must be rejected.
        String[] attacks = {
                "/../Connection.class",
                "/../../../../org/aesh/terminal/Connection.class",
                "/%2e%2e/Connection.class",
                "/..%2fConnection.class",
                "/%5c..%5cConnection.class",
                "/netty/../Connection.class"
        };
        for (String attack : attacks) {
            String status = statusOf(rawGet(attack));
            assertTrue("400 expected for " + attack + ", got: " + status, status.startsWith("HTTP/1.1 400"));
        }
        // Directories and class files under the root are not served.
        assertTrue(statusOf(rawGet("/netty")).startsWith("HTTP/1.1 404"));
        assertTrue(statusOf(rawGet("/HttpTtyConnection.class")).startsWith("HTTP/1.1 404"));
        assertTrue(statusOf(rawGet("/does-not-exist.html")).startsWith("HTTP/1.1 404"));
    }

    // ==================== TLS ====================

    @Test
    public void testSslServesHttpsAndWss() throws Exception {
        File keytool = new File(
                System.getProperty("java.home") + File.separator + "bin" + File.separator + "keytool");
        if (!keytool.canExecute()) {
            // Windows ships keytool.exe only.
            keytool = new File(keytool.getPath() + ".exe");
        }
        Assume.assumeTrue("keytool not available", keytool.canExecute());

        File keystore = File.createTempFile("aesh-ws-tty-test", ".p12");
        keystore.delete();
        try {
            Process keytoolProcess = new ProcessBuilder(keytool.getPath(),
                    "-genkeypair", "-alias", "aesh", "-keyalg", "RSA", "-keysize", "2048",
                    "-storetype", "PKCS12", "-keystore", keystore.getAbsolutePath(),
                    "-storepass", "changeit", "-keypass", "changeit",
                    "-dname", "CN=localhost", "-validity", "10")
                    .redirectErrorStream(true)
                    .start();
            String keytoolOutput = drain(keytoolProcess.getInputStream());
            Assume.assumeTrue("keytool failed: " + keytoolOutput, keytoolProcess.waitFor() == 0);

            KeyStore keyStore = KeyStore.getInstance("PKCS12");
            try (InputStream in = new FileInputStream(keystore)) {
                keyStore.load(in, "changeit".toCharArray());
            }
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(keyStore, "changeit".toCharArray());
            SslContext serverContext = SslContextBuilder.forServer(kmf).build();

            startServer(new NettyWebsocketTtyBootstrap().setSslContext(serverContext));

            // HTTPS static serving over the same port.
            SSLContext clientContext = trustAllClientContext();
            URL url = new URL("https://localhost:" + port + "/");
            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            conn.setSSLSocketFactory(clientContext.getSocketFactory());
            conn.setHostnameVerifier((hostname, session) -> true);
            conn.setConnectTimeout(TIMEOUT_SECS * 1000);
            conn.setReadTimeout(TIMEOUT_SECS * 1000);
            assertEquals(200, conn.getResponseCode());
            assertTrue(readBody(conn).contains("<!doctype html>"));

            // WSS handshake over the same port, driving the connection
            // handler like a real client would.
            SSLSocket socket = (SSLSocket) clientContext.getSocketFactory().createSocket("localhost", port);
            try {
                socket.setSoTimeout(TIMEOUT_SECS * 1000);
                socket.startHandshake();
                OutputStream out = socket.getOutputStream();
                out.write(("GET /ws HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                        + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                String statusLine = reader.readLine();
                assertTrue("expected 101 switching protocols but got: " + statusLine,
                        statusLine != null && statusLine.startsWith("HTTP/1.1 101"));
                waitUntilHandlerInvoked(1);
            } finally {
                socket.close();
            }
        } finally {
            keystore.delete();
        }
    }

    @Test
    public void testClientSslContextRejected() throws Exception {
        try {
            new NettyWebsocketTtyBootstrap().setSslContext(SslContextBuilder.forClient().build());
            fail("a client SSL context must be rejected");
        } catch (IllegalArgumentException expected) {
        }
    }

    // ==================== helpers ====================

    private static Predicate<FullHttpRequest> bearerGuard() {
        return request -> TOKEN.equals(request.headers().get(HttpHeaderNames.AUTHORIZATION));
    }

    private void startServer(NettyWebsocketTtyBootstrap toStart) throws Exception {
        port = TestBase.findAvailablePort();
        bootstrap = toStart.setPort(port);
        bootstrap.start(connections::add).get(TIMEOUT_SECS, TimeUnit.SECONDS);
    }

    private void waitUntilHandlerInvoked(int expected) throws Exception {
        long deadline = System.currentTimeMillis() + TIMEOUT_SECS * 1000L;
        while (connections.size() < expected) {
            if (System.currentTimeMillis() > deadline) {
                fail("connection handler not invoked, expected " + expected + " but got " + connections.size());
            }
            Thread.sleep(10);
        }
    }

    private HttpURLConnection httpGet(String path, String headerName, String headerValue) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL("http://localhost:" + port + path).openConnection();
        conn.setConnectTimeout(TIMEOUT_SECS * 1000);
        conn.setReadTimeout(TIMEOUT_SECS * 1000);
        if (headerName != null) {
            conn.setRequestProperty(headerName, headerValue);
        }
        return conn;
    }

    private static String readBody(HttpURLConnection conn) throws Exception {
        InputStream in = conn.getResponseCode() < 400 ? conn.getInputStream() : conn.getErrorStream();
        return in == null ? "" : drain(in);
    }

    /**
     * Sends a request line verbatim over a raw TCP socket — no client-side
     * path normalization or restricted-header filtering — and returns the
     * full response.
     */
    private String rawGet(String rawPath, String... headerLines) throws Exception {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(TIMEOUT_SECS * 1000);
            StringBuilder request = new StringBuilder("GET ").append(rawPath).append(" HTTP/1.1\r\nHost: localhost\r\n");
            for (String header : headerLines) {
                request.append(header).append("\r\n");
            }
            request.append("Connection: close\r\n\r\n");
            OutputStream out = socket.getOutputStream();
            out.write(request.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();
            return drain(socket.getInputStream());
        }
    }

    private static String statusOf(String rawResponse) {
        int lineEnd = rawResponse.indexOf("\r\n");
        return lineEnd < 0 ? rawResponse : rawResponse.substring(0, lineEnd);
    }

    /**
     * Performs a raw WebSocket upgrade handshake — no client library, no
     * restricted-header filtering — and returns the response status line
     * ("" when the connection closes without answering).
     */
    private String rawWsHandshake(String path, String... headerLines) throws Exception {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(TIMEOUT_SECS * 1000);
            StringBuilder request = new StringBuilder("GET ").append(path)
                    .append(" HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n")
                    .append("Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n");
            for (String header : headerLines) {
                request.append(header).append("\r\n");
            }
            request.append("\r\n");
            OutputStream out = socket.getOutputStream();
            out.write(request.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String statusLine = reader.readLine();
            return statusLine == null ? "" : statusLine;
        }
    }

    private Session connectWs(String path, Map<String, String> headers) throws Exception {
        ClientEndpointConfig.Builder config = ClientEndpointConfig.Builder.create();
        if (headers != null) {
            config.configurator(new ClientEndpointConfig.Configurator() {
                @Override
                public void beforeRequest(Map<String, List<String>> requestHeaders) {
                    for (Map.Entry<String, String> header : headers.entrySet()) {
                        requestHeaders.put(header.getKey(), Collections.singletonList(header.getValue()));
                    }
                }
            });
        }
        WebSocketContainer container = ContainerProvider.getWebSocketContainer();
        Session session = container.connectToServer(new Endpoint() {
            @Override
            public void onOpen(Session sess, EndpointConfig endpointConfig) {
            }
        }, config.build(), new URI("ws://localhost:" + port + path));
        sessions.add(session);
        return session;
    }

    private List<LogRecord> captureWarnings() {
        final List<LogRecord> warnings = Collections.synchronizedList(new ArrayList<LogRecord>());
        final Logger logger = Logger.getLogger(NettyWebsocketTtyBootstrap.class.getName());
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel() == Level.WARNING) {
                    warnings.add(record);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        logger.addHandler(handler);
        installedHandlers.add(handler);
        return warnings;
    }

    private static SSLContext trustAllClientContext() throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[] { new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        } }, new SecureRandom());
        return context;
    }

    private static String drain(InputStream in) throws Exception {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }
}
