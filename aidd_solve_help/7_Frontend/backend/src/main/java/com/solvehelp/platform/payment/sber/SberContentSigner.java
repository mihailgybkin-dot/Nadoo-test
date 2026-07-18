package com.solvehelp.platform.payment.sber;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bouncycastle.asn1.ASN1EncodableVector;
import org.bouncycastle.asn1.DERSet;
import org.bouncycastle.asn1.cms.Attribute;
import org.bouncycastle.asn1.cms.AttributeTable;
import org.bouncycastle.asn1.cms.CMSAttributes;
import org.bouncycastle.asn1.cms.Time;
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.cert.jcajce.JcaCertStore;
import org.bouncycastle.cms.CMSAttributeTableGenerator;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedData;
import org.bouncycastle.cms.CMSSignedDataGenerator;
import org.bouncycastle.cms.CMSTypedData;
import org.bouncycastle.cms.DefaultSignedAttributeTableGenerator;
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Подпись content для POST «Безопасные сделки».
 * Правила: detached BASE64, minified JSON content UTF-8 без пробелов.
 * https://developers.sber.ru/docs/ru/sber-api/scenarios/transfers/nominal-accounts/signing-rules
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SberContentSigner {

    static {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    private final EscrowPaymentProperties properties;
    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public String signDetachedBase64(String minifiedContentJson) {
        if (minifiedContentJson == null || minifiedContentJson.isBlank()) {
            throw new IllegalArgumentException("content for signature is empty");
        }
        String signUrl = properties.sberSignUrl();
        if (signUrl != null && !signUrl.isBlank()) {
            return signViaHttpAgent(signUrl, minifiedContentJson);
        }
        String cmd = properties.sberSignCommand();
        if (cmd != null && !cmd.isBlank()) {
            return signViaExternalCommand(cmd, minifiedContentJson);
        }
        return signViaPkcs12(minifiedContentJson);
    }

    private String signViaHttpAgent(String signUrl, String content) {
        try {
            // Always wrap so agent does not confuse Sber JSON (may contain "content") with the payload.
            String payload = objectMapper.writeValueAsString(Map.of("content", content));
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(signUrl))
                    .timeout(Duration.ofSeconds(90))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
            String secret = properties.sberSignSecret();
            if (secret != null && !secret.isBlank()) {
                b.header("X-Sign-Secret", secret);
            }
            HttpResponse<String> resp = httpClient.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("sign-agent HTTP " + resp.statusCode() + ": "
                        + truncate(resp.body(), 300));
            }
            String body = resp.body();
            if (body == null || body.isBlank()) {
                throw new IllegalStateException("sign-agent empty response");
            }
            String trimmed = body.trim();
            // raw base64 signature
            if (trimmed.matches("^[A-Za-z0-9+/=\\r\\n]+$") && trimmed.length() > 80) {
                String sig = trimmed.replaceAll("\\s+", "");
                log.info("Sber content signed via HTTP agent raw len={}", sig.length());
                return sig;
            }
            JsonNode json = objectMapper.readTree(body);
            if (json.has("ok") && !json.path("ok").asBoolean(true)) {
                throw new IllegalStateException("sign-agent error: " + json.path("error").asText("unknown"));
            }
            String sig = text(json, "signature");
            if (sig == null || sig.isBlank()) {
                throw new IllegalStateException("sign-agent response has no signature");
            }
            log.info("Sber content signed via HTTP agent len={}", sig.length());
            return sig.replaceAll("\\s+", "");
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("HTTP sign-agent failed: " + e.getMessage()
                    + " (is Rutoken agent + SSH tunnel running?)", e);
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private String signViaPkcs12(String content) {
        String path = properties.sberCertPath();
        String password = properties.sberCertPassword();
        if (path == null || path.isBlank()) {
            throw new IllegalStateException("SBER_CERT_PATH not set");
        }
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("SBER_CERT_PASSWORD not set");
        }
        try {
            KeyStore ks = KeyStore.getInstance("PKCS12");
            char[] pwd = password.toCharArray();
            try (InputStream in = Files.newInputStream(Path.of(path))) {
                ks.load(in, pwd);
            }
            String alias = findKeyAlias(ks, properties.sberCertAlias());
            PrivateKey key = (PrivateKey) ks.getKey(alias, pwd);
            Certificate[] chain = ks.getCertificateChain(alias);
            if (key == null || chain == null || chain.length == 0) {
                throw new IllegalStateException("No private key in PKCS12 alias=" + alias);
            }
            X509Certificate cert = (X509Certificate) chain[0];
            byte[] data = content.getBytes(StandardCharsets.UTF_8);

            String sigAlg = resolveSigAlg(key);
            if (!"RSA".equalsIgnoreCase(key.getAlgorithm())) {
                log.info("Sber signing key alg={} (GOST expected for Safe Deals)", key.getAlgorithm());
            } else {
                log.warn("Sber PKCS12 key is RSA — Safe Deals IFT normally requires GOST R 34.10-2012 УКЭП; "
                        + "TLS .p12 may be rejected with Verify sign stage error");
            }
            ContentSigner contentSigner = new JcaContentSignerBuilder(sigAlg)
                    .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                    .build(key);

            // CAdES-BES-like signedAttrs: contentType + messageDigest + signingTime
            CMSAttributeTableGenerator attrGen = new DefaultSignedAttributeTableGenerator() {
                @Override
                public AttributeTable getAttributes(@SuppressWarnings("rawtypes") Map parameters) {
                    AttributeTable table = super.getAttributes(parameters);
                    ASN1EncodableVector v = table.toASN1EncodableVector();
                    // ensure signingTime present
                    if (table.get(CMSAttributes.signingTime) == null) {
                        v.add(new Attribute(CMSAttributes.signingTime, new DERSet(new Time(new Date()))));
                    }
                    // contentType must be id-data for detached CMS over content bytes
                    if (table.get(CMSAttributes.contentType) == null) {
                        v.add(new Attribute(CMSAttributes.contentType,
                                new DERSet(PKCSObjectIdentifiers.data)));
                    }
                    return new AttributeTable(v);
                }
            };

            JcaSignerInfoGeneratorBuilder signerInfoBuilder = new JcaSignerInfoGeneratorBuilder(
                    new JcaDigestCalculatorProviderBuilder()
                            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                            .build());
            signerInfoBuilder.setSignedAttributeGenerator(attrGen);

            CMSSignedDataGenerator gen = new CMSSignedDataGenerator();
            gen.addSignerInfoGenerator(signerInfoBuilder.build(contentSigner, cert));
            List<X509Certificate> certs = new ArrayList<>();
            for (Certificate c : chain) {
                if (c instanceof X509Certificate x) {
                    certs.add(x);
                }
            }
            gen.addCertificates(new JcaCertStore(certs));

            CMSTypedData msg = new CMSProcessableByteArray(data);
            CMSSignedData signed = gen.generate(msg, false); // detached
            String b64 = Base64.getEncoder().encodeToString(signed.getEncoded());
            log.info("Sber content signed via PKCS12 alg={} keyAlg={} certs={} len={}",
                    sigAlg, key.getAlgorithm(), certs.size(), b64.length());
            return b64;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to sign Sber content: " + e.getMessage(), e);
        }
    }

    private static String resolveSigAlg(PrivateKey key) {
        String alg = key.getAlgorithm();
        if ("RSA".equalsIgnoreCase(alg)) {
            return "SHA256withRSA";
        }
        // GOST 2012-256 typical for УКЭП
        return "GOST3411WITHECGOST3410-2012-256";
    }

    private String signViaExternalCommand(String commandTemplate, String content) {
        Path tmpDir = null;
        try {
            tmpDir = Files.createTempDirectory("sber-sign-");
            Path contentFile = tmpDir.resolve("content.json");
            Path sigFile = tmpDir.resolve("content.sgn");
            Files.writeString(contentFile, content, StandardCharsets.UTF_8);
            String command = commandTemplate
                    .replace("{content}", contentFile.toAbsolutePath().toString())
                    .replace("{signature}", sigFile.toAbsolutePath().toString())
                    .replace("{thumbprint}", properties.sberCertThumbprint() != null
                            ? properties.sberCertThumbprint() : "");
            ProcessBuilder pb = new ProcessBuilder();
            if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
                pb.command("cmd", "/c", command);
            } else {
                pb.command("bash", "-lc", command);
            }
            pb.directory(tmpDir.toFile());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out;
            try (InputStream in = p.getInputStream()) {
                out = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!p.waitFor(60, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IllegalStateException("Sber sign command timed out");
            }
            if (p.exitValue() != 0) {
                throw new IllegalStateException("Sber sign command failed: " + truncate(out, 400));
            }
            if (!Files.exists(sigFile)) {
                Path alt = tmpDir.resolve("content.json.sgn");
                if (Files.exists(alt)) {
                    sigFile = alt;
                } else {
                    throw new IllegalStateException("Signature file missing: " + truncate(out, 400));
                }
            }
            byte[] raw = Files.readAllBytes(sigFile);
            String asText = new String(raw, StandardCharsets.UTF_8).trim();
            if (asText.matches("^[A-Za-z0-9+/=\\r\\n]+$") && asText.length() > 40) {
                return asText.replaceAll("\\s+", "");
            }
            return Base64.getEncoder().encodeToString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("External sign failed: " + e.getMessage(), e);
        } finally {
            if (tmpDir != null) {
                try {
                    Files.walk(tmpDir).sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception ignored) {
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static String findKeyAlias(KeyStore ks, String preferred) throws Exception {
        if (preferred != null && !preferred.isBlank() && ks.containsAlias(preferred) && ks.isKeyEntry(preferred)) {
            return preferred;
        }
        Enumeration<String> aliases = ks.aliases();
        while (aliases.hasMoreElements()) {
            String a = aliases.nextElement();
            if (ks.isKeyEntry(a)) {
                return a;
            }
        }
        throw new IllegalStateException("PKCS12 has no private key entry");
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
