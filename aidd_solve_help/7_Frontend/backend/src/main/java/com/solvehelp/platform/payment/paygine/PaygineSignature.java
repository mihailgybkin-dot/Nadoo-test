package com.solvehelp.platform.payment.paygine;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;

/**
 * Подпись Best2Pay / Paygine (Приложение №2 P2P Market): SHA-256 от конкатенации
 * значений + пароль, затем Base64 от <em>hex-строки в нижнем регистре</em> (не сырых байт).
 */
public final class PaygineSignature {

    private PaygineSignature() {}

    public static String sign(String password, String... values) {
        StringBuilder sb = new StringBuilder();
        if (values != null) {
            for (String v : values) {
                if (v != null) {
                    sb.append(v);
                }
            }
        }
        if (password != null) {
            sb.append(password);
        }
        return signConcatenated(sb.toString());
    }

    /** sha256-hex (Paygine), md5-hex / md5-raw (классический Best2Pay), sha256-raw. */
    public static String signWith(String kind, String password, String... values) {
        String concat = concat(password, values);
        if (kind == null || kind.isBlank() || "sha256".equals(kind) || "sha256-hex".equals(kind)) {
            return signConcatenated(concat);
        }
        return switch (kind) {
            case "sha256-raw" -> base64(sha256(concat));
            case "md5-hex" -> {
                byte[] hash = md5(concat);
                yield Base64.getEncoder().encodeToString(
                        HexFormat.of().formatHex(hash).toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            }
            case "md5-raw" -> base64(md5(concat));
            default -> signConcatenated(concat);
        };
    }

    static String concat(String password, String... values) {
        StringBuilder sb = new StringBuilder();
        if (values != null) {
            for (String v : values) {
                if (v != null) {
                    sb.append(v);
                }
            }
        }
        if (password != null) {
            sb.append(password);
        }
        return sb.toString();
    }

    public static String signConcatenated(String concatenatedUtf8) {
        byte[] hash = sha256(concatenatedUtf8 == null ? "" : concatenatedUtf8);
        String hex = HexFormat.of().formatHex(hash).toLowerCase(Locale.ROOT);
        return Base64.getEncoder().encodeToString(hex.getBytes(StandardCharsets.UTF_8));
    }

    public static boolean matches(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        String a = expected.trim().replaceAll("\\s+", "");
        String b = actual.trim().replaceAll("\\s+", "");
        if (a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    private static byte[] sha256(String s) {
        return digest("SHA-256", s);
    }

    private static byte[] md5(String s) {
        return digest("MD5", s);
    }

    private static byte[] digest(String alg, String s) {
        try {
            return MessageDigest.getInstance(alg).digest((s == null ? "" : s).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(alg + " not available", e);
        }
    }

    private static String base64(byte[] raw) {
        return Base64.getEncoder().encodeToString(raw);
    }

    static String requireNonBlank(String v, String name) {
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException(name + " is blank");
        }
        return Objects.requireNonNull(v);
    }
}
