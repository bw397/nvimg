package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class CertificatesTest {
    @TempDir
    Path dir;

    private static X509TrustManager trusting(boolean trusts, String message) {
        return new X509TrustManager() {
            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                if (!trusts) {
                    throw new CertificateException(message);
                }
            }

            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType)
                    throws CertificateException {
                checkServerTrusted(chain, authType);
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
    }

    @Test
    void trustsWhatAnyTrusts() throws Exception {
        new Certificates.AnyOf(List.of(trusting(false, "java"), trusting(true, "system")))
                .checkServerTrusted(new X509Certificate[0], "RSA");
        CertificateException e = assertThrows(CertificateException.class,
                () -> new Certificates.AnyOf(List.of(trusting(false, "java"),
                        trusting(false, "system"))).checkServerTrusted(new X509Certificate[0], "RSA"));
        assertEquals("java", e.getMessage());
    }

    @Test
    void contextIsMadeOnce() throws Exception {
        assertNotNull(Certificates.context());
        assertSame(Certificates.context(), Certificates.context());
    }

    @Test
    void readsEveryCertificateInAPemFile() throws Exception {
        TrustManagerFactory factory =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init((KeyStore) null);
        X509Certificate[] some = List.of(((X509TrustManager) factory.getTrustManagers()[0])
                .getAcceptedIssuers()).subList(0, 3).toArray(X509Certificate[]::new);
        StringBuilder pem = new StringBuilder("A comment, as distributions' files have.\n");
        Base64.Encoder base64 = Base64.getMimeEncoder(64, "\n".getBytes());
        for (X509Certificate certificate : some) {
            pem.append("-----BEGIN CERTIFICATE-----\n")
                    .append(base64.encodeToString(certificate.getEncoded()))
                    .append("\n-----END CERTIFICATE-----\n");
        }
        Path file = Files.writeString(dir.resolve("bundle.pem"), pem);

        KeyStore store = Certificates.fromPem(file);
        assertEquals(3, store.size());
        for (X509Certificate certificate : some) {
            assertNotNull(store.getCertificateAlias(certificate));
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void theVariableComesFirst() {
        assertEquals(List.of(Path.of("/mine.pem"), Path.of("/etc/ssl/certs/ca-certificates.crt")),
                Certificates.bundles(Map.of("SSL_CERT_FILE", "/mine.pem")).limit(2).toList());
        assertEquals(Path.of("/etc/ssl/certs/ca-certificates.crt"),
                Certificates.bundles(Map.of("SSL_CERT_FILE", " ")).findFirst().orElseThrow());
    }
}
