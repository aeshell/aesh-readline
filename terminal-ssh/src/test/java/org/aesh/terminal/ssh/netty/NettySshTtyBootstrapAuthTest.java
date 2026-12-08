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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.aesh.terminal.TestBase;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.NamedResource;
import org.apache.sshd.common.keyprovider.KeyIdentityProvider;
import org.apache.sshd.core.CoreModuleProperties;
import org.apache.sshd.server.auth.password.PasswordAuthenticator;
import org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.junit.After;
import org.junit.Test;

/**
 * Verifies the fail-safe authenticator wiring of
 * {@link NettySshTtyBootstrap} (#422): no userauth method is offered
 * unless an authenticator was explicitly configured, and a server with
 * no authenticator refuses to start.
 * <p>
 * The advertisement of userauth methods is asserted both through the
 * server's resolved auth factories and behaviorally, by driving real
 * SSH clients through each method.
 */
public class NettySshTtyBootstrapAuthTest {

    private static final int TIMEOUT_SECS = 10;

    private static final KeyPair AUTHORIZED_KEY = generateKeyPair();
    private static final KeyPair ROGUE_KEY = generateKeyPair();

    private NettySshTtyBootstrap bootstrap;
    private SshClient client;
    private int port;

    @After
    public void tearDown() {
        stopClient();
        if (bootstrap != null) {
            try {
                // Completes normally even when start() failed and no
                // server was ever created.
                bootstrap.stop().get(TIMEOUT_SECS, TimeUnit.SECONDS);
            } catch (Exception ignore) {
            }
        }
    }

    // ==================== fail-fast without authenticators ====================

    @Test
    public void testStartFailsWithoutAuthenticators() throws Exception {
        newBootstrap(null, null);
        try {
            bootstrap.start(connection -> {
            }).get(TIMEOUT_SECS, TimeUnit.SECONDS);
            fail("start must fail when no authenticator is configured");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            assertTrue("expected IllegalStateException but got: " + cause,
                    cause instanceof IllegalStateException);
            assertTrue("message must name both setters, got: " + cause.getMessage(),
                    cause.getMessage().contains("setPasswordAuthenticator")
                            && cause.getMessage().contains("setPublicKeyAuthenticator"));
        }
        assertNull("no server may be created", bootstrap.getServer());
    }

    @Test
    public void testStartCallbackReportsMissingAuthenticators() throws Exception {
        newBootstrap(null, null);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        bootstrap.start(connection -> {
        }, failure::set);
        assertNotNull("callback must receive the failure", failure.get());
        assertTrue("expected IllegalStateException but got: " + failure.get(),
                failure.get() instanceof IllegalStateException);
        assertNull("no server may be created", bootstrap.getServer());
    }

    // ==================== public key only (#422 reproducer) ====================

    @Test
    public void testPublicKeyOnlyAdvertisesOnlyPublicKeyAuth() throws Exception {
        startBootstrap(null, acceptingAuthorizedKey());
        assertEquals(Collections.singletonList("publickey"), advertisedAuthMethods());
    }

    @Test
    public void testPublicKeyOnlyAcceptsAuthorizedKey() throws Exception {
        startBootstrap(null, acceptingAuthorizedKey());
        assertTrue("authorized key must authenticate",
                authenticate(connect("user", "publickey", null, AUTHORIZED_KEY)));
    }

    @Test
    public void testPublicKeyOnlyRejectsUnauthorizedKey() throws Exception {
        startBootstrap(null, acceptingAuthorizedKey());
        assertFalse("unauthorized key must be rejected",
                authenticate(connect("user", "publickey", null, ROGUE_KEY)));
    }

    @Test
    public void testPublicKeyOnlyRejectsPassword() throws Exception {
        // The #422 reproducer: a keys-only server must not accept any
        // password, whatever it is.
        startBootstrap(null, acceptingAuthorizedKey());
        assertFalse("password must not authenticate against a publickey-only server",
                authenticate(connect("anyuser", "password", "any-password", null)));
    }

    @Test
    public void testPublicKeyOnlyRejectsKeyboardInteractive() throws Exception {
        startBootstrap(null, acceptingAuthorizedKey());
        assertFalse("keyboard-interactive must not authenticate against a publickey-only server",
                authenticate(connect("anyuser", "keyboard-interactive", "any-password", null)));
    }

    // ==================== password only ====================

    @Test
    public void testPasswordOnlyOffersPasswordAndKeyboardInteractive() throws Exception {
        startBootstrap(validPasswordAuthenticator(), null);
        assertEquals(Arrays.asList("keyboard-interactive", "password"), advertisedAuthMethods());
    }

    @Test
    public void testPasswordOnlyRejectsPublicKey() throws Exception {
        // The server must not fall back to Apache SSHD's default
        // authorized-keys authenticator (~/.ssh/authorized_keys of the
        // JVM user).
        startBootstrap(validPasswordAuthenticator(), null);
        assertFalse("publickey must not authenticate against a password-only server",
                authenticate(connect("user", "publickey", null, AUTHORIZED_KEY)));
    }

    @Test
    public void testPasswordAuthenticatorValidatesCredentials() throws Exception {
        startBootstrap(validPasswordAuthenticator(), null);
        assertFalse("wrong password must be rejected",
                authenticate(connect("user", "password", "wrong", null)));
        assertTrue("correct password must authenticate",
                authenticate(connect("user", "password", "secret", null)));
    }

    @Test
    public void testExplicitAcceptAllOptIn() throws Exception {
        startBootstrap((username, password, session) -> true, null);
        assertTrue("explicit accept-all opt-in must still work",
                authenticate(connect("anyuser", "password", "any-password", null)));
    }

    // ==================== both authenticators ====================

    @Test
    public void testBothAuthenticatorsAdvertiseAllMethods() throws Exception {
        startBootstrap(validPasswordAuthenticator(), acceptingAuthorizedKey());
        assertEquals(Arrays.asList("keyboard-interactive", "password", "publickey"),
                advertisedAuthMethods());
        assertTrue("password must authenticate when configured",
                authenticate(connect("user", "password", "secret", null)));
        assertTrue("authorized key must authenticate when configured",
                authenticate(connect("user", "publickey", null, AUTHORIZED_KEY)));
    }

    // ==================== clearing a configured authenticator ====================

    @Test
    public void testClearingPasswordAuthenticatorDisablesPasswordAuth() throws Exception {
        newBootstrap((username, password, session) -> true, acceptingAuthorizedKey());
        bootstrap.setPasswordAuthenticator(null);
        bootstrap.start(connection -> {
        }).get(TIMEOUT_SECS, TimeUnit.SECONDS);
        assertEquals(Collections.singletonList("publickey"), advertisedAuthMethods());
        assertFalse("password must not authenticate after clearing the authenticator",
                authenticate(connect("user", "password", "any-password", null)));
        assertTrue("public key must keep working after clearing the password authenticator",
                authenticate(connect("user", "publickey", null, AUTHORIZED_KEY)));
    }

    // ==================== helpers ====================

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static PublickeyAuthenticator acceptingAuthorizedKey() {
        return (username, key, session) -> AUTHORIZED_KEY.getPublic().equals(key);
    }

    private static PasswordAuthenticator validPasswordAuthenticator() {
        return (username, password, session) -> "user".equals(username) && "secret".equals(password);
    }

    /**
     * Creates a bootstrap bound to a free port with an in-memory host key,
     * without starting it. {@code null} arguments skip the setter entirely
     * so the null cases exercise the untouched constructor defaults — a
     * regression reinstating the accept-all default would fail them.
     * Explicitly clearing a configured authenticator is covered by
     * testClearingPasswordAuthenticatorDisablesPasswordAuth.
     */
    private void newBootstrap(PasswordAuthenticator passwordAuthenticator,
            PublickeyAuthenticator publicKeyAuthenticator) throws Exception {
        port = TestBase.findAvailablePort();
        bootstrap = new NettySshTtyBootstrap()
                .host("localhost")
                .port(port)
                .setKeyPairProvider(new SimpleGeneratorHostKeyProvider());
        if (passwordAuthenticator != null) {
            bootstrap.setPasswordAuthenticator(passwordAuthenticator);
        }
        if (publicKeyAuthenticator != null) {
            bootstrap.setPublicKeyAuthenticator(publicKeyAuthenticator);
        }
    }

    private void startBootstrap(PasswordAuthenticator passwordAuthenticator,
            PublickeyAuthenticator publicKeyAuthenticator) throws Exception {
        newBootstrap(passwordAuthenticator, publicKeyAuthenticator);
        bootstrap.start(connection -> {
        }).get(TIMEOUT_SECS, TimeUnit.SECONDS);
    }

    /**
     * The userauth method names the started server advertises, sorted.
     */
    private List<String> advertisedAuthMethods() {
        assertNotNull("server must be started first", bootstrap.getServer());
        List<String> names = NamedResource.getNameList(bootstrap.getServer().getUserAuthFactories());
        Collections.sort(names);
        return names;
    }

    private ClientSession connect(String user, String preferredAuths, String password, KeyPair keyPair)
            throws Exception {
        stopClient();
        client = SshClient.setUpDefaultClient();
        // Hermetic: never offer the JVM user's ~/.ssh identities. Their
        // presence (or an unreadable encrypted key) would turn a rejected
        // publickey attempt into an auth-future failure unrelated to what
        // these tests assert. Explicit identities added below still win
        // over any provider.
        client.setKeyIdentityProvider(KeyIdentityProvider.EMPTY_KEYS_PROVIDER);
        // The userauth service is built during connect() and reads the
        // preferred methods at construction time, so the preference must
        // be on the client before connecting — setting it on the session
        // afterwards is too late. Each connect() uses a fresh client, so
        // the preference is per-attempt.
        CoreModuleProperties.PREFERRED_AUTHS.set(client, preferredAuths);
        client.start();
        ClientSession session = client.connect(user, "localhost", port)
                .verify(TIMEOUT_SECS, TimeUnit.SECONDS)
                .getClientSession();
        if (password != null) {
            session.addPasswordIdentity(password);
        }
        if (keyPair != null) {
            session.addPublicKeyIdentity(keyPair);
        }
        return session;
    }

    /**
     * Drives the full client-side authentication and reports whether the
     * session ended up authenticated; the session is closed either way.
     */
    private boolean authenticate(ClientSession session) {
        try {
            session.auth().verify(TIMEOUT_SECS, TimeUnit.SECONDS);
            return session.isAuthenticated();
        } catch (Exception e) {
            return false;
        } finally {
            try {
                session.close();
            } catch (Exception ignore) {
            }
        }
    }

    private void stopClient() {
        if (client != null) {
            try {
                client.stop();
            } catch (Exception ignore) {
            }
            client = null;
        }
    }
}
