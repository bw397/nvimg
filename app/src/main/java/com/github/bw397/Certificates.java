package com.github.bw397;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Which certificates to trust for HTTPS: Java's own, and those that the operating system trusts. A
 * company's proxy, or an antivirus program, that inspects HTTPS presents a certificate of its own,
 * which is usually added to the system's but not to Java's. On Linux, the system's are a file of them,
 * the one that curl and OpenSSL use; a Java from a distribution may use them already, but another
 * has its own.
 */
final class Certificates {
    private static SSLContext context;

    private Certificates() {}

    static synchronized SSLContext context() throws GeneralSecurityException {
        if (context == null) {
            List<X509TrustManager> managers = new ArrayList<>();
            managers.add(trustManager(null)); // Java's own.
            for (String type : systemStoreTypes()) {
                try {
                    KeyStore store = KeyStore.getInstance(type);
                    store.load(null, null);
                    managers.add(trustManager(store));
                } catch (Exception e) {
                    // This Java doesn't have it, or can't read it: Java's own will have to do.
                }
            }
            Optional<Path> bundle = bundles(System.getenv()).filter(Files::isReadable).findFirst();
            if (bundle.isPresent()) {
                try {
                    managers.add(trustManager(fromPem(bundle.get())));
                } catch (Exception e) {
                    // Then Java's own will have to do.
                }
            }
            SSLContext result = SSLContext.getInstance("TLS");
            result.init(null, new TrustManager[] {new AnyOf(managers)}, null);
            context = result;
        }
        return context;
    }

    /** Elsewhere, Java's own certificates are usually the system's. */
    private static List<String> systemStoreTypes() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            return List.of("Windows-ROOT");
        }
        if (os.startsWith("mac")) {
            // The second only from Java 23, which has the system's roots, not just the user's.
            return List.of("KeychainStore", "KeychainStore-ROOT");
        }
        return List.of();
    }

    /**
     * Where the system's file of certificates may be, most likely first. Elsewhere than Linux, the
     * variable alone, as curl and OpenSSL would use it there too.
     */
    static Stream<Path> bundles(Map<String, String> environment) {
        Stream<Path> variable = Stream.ofNullable(environment.get("SSL_CERT_FILE"))
                .filter(file -> !file.isBlank()).map(Path::of);
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("linux")) {
            return variable;
        }
        return Stream.concat(variable, Stream.of(
                "/etc/ssl/certs/ca-certificates.crt", // Debian, Ubuntu, Arch, Alpine
                "/etc/pki/tls/certs/ca-bundle.crt", // Fedora, RHEL
                "/etc/ssl/ca-bundle.pem", // openSUSE
                "/etc/pki/ca-trust/extracted/pem/tls-ca-bundle.pem").map(Path::of));
    }

    /** A key store of the certificates in a PEM file, as many as there are. */
    static KeyStore fromPem(Path file) throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        try (InputStream in = Files.newInputStream(file)) {
            int i = 0;
            for (Certificate certificate
                    : CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                store.setCertificateEntry("system-" + i++, certificate);
            }
        }
        return store;
    }

    /** @param store null for Java's own */
    private static X509TrustManager trustManager(KeyStore store) throws GeneralSecurityException {
        TrustManagerFactory factory =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        return Arrays.stream(factory.getTrustManagers())
                .filter(X509TrustManager.class::isInstance)
                .map(X509TrustManager.class::cast)
                .findFirst().orElseThrow(() -> new GeneralSecurityException("No trust manager"));
    }

    /**
     * Trusts what any of them trusts. Java still checks the host name: it wraps a trust manager such
     * as this one to do so.
     */
    static final class AnyOf implements X509TrustManager {
        private final List<X509TrustManager> managers;

        AnyOf(List<X509TrustManager> managers) {
            this.managers = List.copyOf(managers);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            CertificateException first = null;
            for (X509TrustManager manager : managers) {
                try {
                    manager.checkServerTrusted(chain, authType);
                    return;
                } catch (CertificateException e) {
                    first = first != null ? first : e;
                }
            }
            throw first != null ? first : new CertificateException("Nothing to trust");
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            CertificateException first = null;
            for (X509TrustManager manager : managers) {
                try {
                    manager.checkClientTrusted(chain, authType);
                    return;
                } catch (CertificateException e) {
                    first = first != null ? first : e;
                }
            }
            throw first != null ? first : new CertificateException("Nothing to trust");
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return managers.stream().flatMap(m -> Arrays.stream(m.getAcceptedIssuers()))
                    .toArray(X509Certificate[]::new);
        }
    }
}
