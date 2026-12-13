package com.solvehelp.platform.payment.sber;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.List;

/**
 * SSLContext для Sber IFT/PROM: доверие к цепочке Минцифры + клиентский PKCS#12 (mTLS).
 */
@Slf4j
@Component
public class SberSslContextFactory {

    private final EscrowPaymentProperties properties;
    private volatile SSLContext cached;

    public SberSslContextFactory(EscrowPaymentProperties properties) {
        this.properties = properties;
    }

    public SSLContext get() {
        SSLContext local = cached;
        if (local != null) {
            return local;
        }
        synchronized (this) {
            if (cached == null) {
                cached = build();
            }
            return cached;
        }
    }

    private SSLContext build() {
        try {
            KeyManager[] keyManagers = loadClientKeyManagers();
            TrustManager[] trustManagers = loadTrustManagers();
            // Явный TLSv1.2+ (не generic "TLS") — Semgrep weak-ssl-context / совместимость Сбера.
            SSLContext ctx = SSLContext.getInstance("TLSv1.2");
            ctx.init(keyManagers, trustManagers, null);
            log.info("Sber SSLContext ready (mTLS={}, customTrust={})",
                    keyManagers != null && keyManagers.length > 0, true);
            return ctx;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to build Sber SSLContext: " + e.getMessage(), e);
        }
    }

    private KeyManager[] loadClientKeyManagers() throws Exception {
        String path = properties.sberCertPath();
        String password = properties.sberCertPassword();
        if (path == null || path.isBlank() || password == null) {
            return null;
        }
        Path p = Path.of(path);
        if (!Files.isRegularFile(p)) {
            log.warn("Sber cert not found at {}, mTLS disabled", path);
            return null;
        }
        char[] pass = password.toCharArray();
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(p)) {
            ks.load(in, pass);
        }
        String alias = properties.sberCertAlias();
        if (alias != null && !alias.isBlank() && ks.containsAlias(alias) && ks.isKeyEntry(alias)) {
            // keep as-is
        } else {
            Enumeration<String> aliases = ks.aliases();
            while (aliases.hasMoreElements()) {
                String a = aliases.nextElement();
                if (ks.isKeyEntry(a)) {
                    alias = a;
                    break;
                }
            }
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, pass);
        log.info("Sber mTLS keystore loaded alias={}", alias);
        return kmf.getKeyManagers();
    }

    private TrustManager[] loadTrustManagers() throws Exception {
        TrustManagerFactory defaultTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        defaultTmf.init((KeyStore) null);
        X509TrustManager defaultTm = findX509(defaultTmf.getTrustManagers());

        KeyStore custom = KeyStore.getInstance(KeyStore.getDefaultType());
        custom.load(null, null);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        int imported = 0;
        for (Path candidate : trustCandidates()) {
            if (!Files.isRegularFile(candidate)) {
                continue;
            }
            try (InputStream in = Files.newInputStream(candidate)) {
                Collection<? extends Certificate> certs = cf.generateCertificates(in);
                int i = 0;
                for (Certificate c : certs) {
                    String alias = candidate.getFileName() + "-" + (i++);
                    custom.setCertificateEntry(alias, c);
                    imported++;
                }
            } catch (Exception e) {
                log.warn("Skip trust cert {}: {}", candidate, e.getMessage());
            }
        }
        TrustManagerFactory customTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        customTmf.init(custom);
        X509TrustManager customTm = findX509(customTmf.getTrustManagers());
        log.info("Sber truststore: default + {} extra cert(s)", imported);
        return new TrustManager[]{new CompositeTrustManager(defaultTm, customTm)};
    }

    private List<Path> trustCandidates() {
        List<Path> out = new ArrayList<>();
        String certPath = properties.sberCertPath();
        Path certDir = certPath != null && !certPath.isBlank()
                ? Path.of(certPath).getParent()
                : Path.of("/certs");
        if (certDir == null) {
            certDir = Path.of("/certs");
        }
        out.add(certDir.resolve("russian_trusted_root_ca.cer"));
        out.add(certDir.resolve("russian_trusted_sub_ca.cer"));
        out.add(certDir.resolve("sber-ift-chain.pem"));
        out.add(certDir.resolve("sber-trust-chain.pem"));
        String extra = System.getenv("SBER_TRUST_CERTS");
        if (extra != null && !extra.isBlank()) {
            for (String part : extra.split("[,;]")) {
                if (!part.isBlank()) {
                    out.add(Path.of(part.trim()));
                }
            }
        }
        return out;
    }

    private static X509TrustManager findX509(TrustManager[] managers) {
        for (TrustManager tm : managers) {
            if (tm instanceof X509TrustManager x) {
                return x;
            }
        }
        throw new IllegalStateException("No X509TrustManager");
    }

    private static final class CompositeTrustManager implements X509TrustManager {
        private final X509TrustManager primary;
        private final X509TrustManager secondary;

        private CompositeTrustManager(X509TrustManager primary, X509TrustManager secondary) {
            this.primary = primary;
            this.secondary = secondary;
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws java.security.cert.CertificateException {
            try {
                primary.checkClientTrusted(chain, authType);
            } catch (java.security.cert.CertificateException e) {
                secondary.checkClientTrusted(chain, authType);
            }
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws java.security.cert.CertificateException {
            try {
                primary.checkServerTrusted(chain, authType);
            } catch (java.security.cert.CertificateException e) {
                secondary.checkServerTrusted(chain, authType);
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            X509Certificate[] a = primary.getAcceptedIssuers();
            X509Certificate[] b = secondary.getAcceptedIssuers();
            X509Certificate[] all = new X509Certificate[a.length + b.length];
            System.arraycopy(a, 0, all, 0, a.length);
            System.arraycopy(b, 0, all, a.length, b.length);
            return all;
        }
    }
}
