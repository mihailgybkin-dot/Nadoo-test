package com.solvehelp.platform.web.listings;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Достаёт первое изображение из media_urls независимо от того, как Jackson положил массив в Map (List, JsonNode, …).
 */
public final class MediaUrlsParse {

    private static final int MAX_IMAGE_CHARS = 1_000_000;

    private MediaUrlsParse() {
    }

    /**
     * Главное фото: явный {@code primaryCandidate} должен совпадать с одним из URL в {@code mediaRaw},
     * иначе берётся первое подходящее изображение в списке.
     */
    public static String resolvePrimaryImageUrl(Object mediaRaw, Object primaryCandidateRaw) {
        String fallback = firstImageDataOrUrl(mediaRaw);
        if (primaryCandidateRaw == null) {
            return fallback;
        }
        String cand = primaryCandidateRaw.toString().trim();
        if (cand.isEmpty()) {
            return fallback;
        }
        String validated = pickIfImage(cand);
        if (validated == null) {
            return fallback;
        }
        for (String u : listImageOrMediaUrls(mediaRaw)) {
            if (validated.equals(u)) {
                return u;
            }
            String keyU = uploadStorageKey(u);
            String keyV = uploadStorageKey(validated);
            if (!keyV.isEmpty() && keyV.equals(keyU)) {
                return u;
            }
        }
        return fallback;
    }

    /** Сравнение загрузок по пути `/v1/uploads/…` независимо от origin. */
    private static String uploadStorageKey(String s) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        int i = t.indexOf("/v1/uploads/");
        if (i >= 0) {
            return t.substring(i);
        }
        return t;
    }

    private static List<String> listImageOrMediaUrls(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        if (raw instanceof String s) {
            String got = pickIfImage(s.trim());
            if (got != null) {
                out.add(got);
            }
            return out;
        }
        if (raw instanceof JsonNode node) {
            if (node.isArray()) {
                for (JsonNode n : node) {
                    if (n.isTextual()) {
                        String got = pickIfImage(n.asText().trim());
                        if (got != null) {
                            out.add(got);
                        }
                    }
                }
            } else if (node.isTextual()) {
                String got = pickIfImage(node.asText().trim());
                if (got != null) {
                    out.add(got);
                }
            }
            return out;
        }
        if (raw instanceof Object[] arr) {
            for (Object o : arr) {
                if (o == null) {
                    continue;
                }
                String got = pickIfImage(o.toString().trim());
                if (got != null) {
                    out.add(got);
                }
            }
            return out;
        }
        if (raw instanceof Iterable<?> it) {
            for (Object o : it) {
                if (o == null) {
                    continue;
                }
                if (o instanceof JsonNode jn && jn.isTextual()) {
                    String got = pickIfImage(jn.asText().trim());
                    if (got != null) {
                        out.add(got);
                    }
                    continue;
                }
                String got = pickIfImage(o.toString().trim());
                if (got != null) {
                    out.add(got);
                }
            }
        }
        return out;
    }

    public static String firstImageDataOrUrl(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String s) {
            return pickIfImage(s.trim());
        }
        if (raw instanceof JsonNode node) {
            if (node.isArray()) {
                for (JsonNode n : node) {
                    if (n.isTextual()) {
                        String got = pickIfImage(n.asText().trim());
                        if (got != null) {
                            return got;
                        }
                    }
                }
            } else if (node.isTextual()) {
                return pickIfImage(node.asText().trim());
            }
            return null;
        }
        if (raw instanceof Object[] arr) {
            for (Object o : arr) {
                if (o == null) {
                    continue;
                }
                String got = pickIfImage(o.toString().trim());
                if (got != null) {
                    return got;
                }
            }
            return null;
        }
        if (raw instanceof Iterable<?> it) {
            for (Object o : it) {
                if (o == null) {
                    continue;
                }
                if (o instanceof JsonNode jn && jn.isTextual()) {
                    String got = pickIfImage(jn.asText().trim());
                    if (got != null) {
                        return got;
                    }
                    continue;
                }
                String got = pickIfImage(o.toString().trim());
                if (got != null) {
                    return got;
                }
            }
        }
        return null;
    }

    static String pickIfImage(String s) {
        if (s.isEmpty()) {
            return null;
        }
        if (isHttpUrl(s)) {
            return truncate(s);
        }
        if (isUploadedPath(s)) {
            return truncate(s);
        }
        if (isDataImage(s)) {
            return truncate(s);
        }
        return null;
    }

    private static boolean isUploadedPath(String s) {
        return s.startsWith("/v1/uploads/");
    }

    private static boolean isHttpUrl(String s) {
        return s.startsWith("http://") || s.startsWith("https://");
    }

    private static boolean isDataImage(String s) {
        return s.length() >= 11 && s.toLowerCase(Locale.ROOT).startsWith("data:image/");
    }

    private static String truncate(String s) {
        return s.length() > MAX_IMAGE_CHARS ? s.substring(0, MAX_IMAGE_CHARS) : s;
    }
}
