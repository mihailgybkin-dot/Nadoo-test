package com.solvehelp.platform.payment.paygine;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Разбор XML-ответов и колбэков Best2Pay без XXE.
 * Подпись колбэка: конкатенация текстов прямых дочерних тегов корня (кроме signature) + пароль.
 */
public final class PaygineXml {

    private PaygineXml() {}

    public static Optional<Document> parse(String xml) {
        if (xml == null) {
            return Optional.empty();
        }
        String trimmed = extractXml(xml);
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            f.setExpandEntityReferences(false);
            f.setXIncludeAware(false);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            Document doc = f.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(trimmed.getBytes(StandardCharsets.UTF_8)));
            doc.getDocumentElement().normalize();
            return Optional.of(doc);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** Вытащить XML из сырого body или application/x-www-form-urlencoded. */
    public static String extractXml(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        int lt = s.indexOf('<');
        if (lt >= 0) {
            return s.substring(lt).trim();
        }
        Map<String, String> form = parseForm(s);
        for (String key : new String[] {"xml", "operation", "order", "SdBalanceChange", "callback"}) {
            String v = form.get(key);
            if (v != null && v.contains("<")) {
                return v.trim();
            }
        }
        return "";
    }

    public static Map<String, String> childTexts(Document doc) {
        Map<String, String> out = new LinkedHashMap<>();
        if (doc == null || doc.getDocumentElement() == null) {
            return out;
        }
        NodeList children = doc.getDocumentElement().getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element el = (Element) n;
            out.put(el.getTagName(), text(el));
        }
        return out;
    }

    public static String rootName(Document doc) {
        if (doc == null || doc.getDocumentElement() == null) {
            return "";
        }
        return doc.getDocumentElement().getTagName();
    }

    public static String child(Document doc, String tag) {
        return childTexts(doc).getOrDefault(tag, "");
    }

    public static String descendant(Document doc, String tag) {
        if (doc == null || tag == null || tag.isBlank()) {
            return "";
        }
        NodeList nl = doc.getElementsByTagName(tag);
        for (int i = 0; i < nl.getLength(); i++) {
            String t = nl.item(i).getTextContent();
            if (t != null && !t.isBlank()) {
                return t.trim();
            }
        }
        return "";
    }

    public static String elementChild(Element parent, String tag) {
        if (parent == null || tag == null) {
            return "";
        }
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element el = (Element) n;
            if (tag.equals(el.getTagName())) {
                return text(el);
            }
        }
        return "";
    }

    public static boolean signatureValid(Document doc, String password) {
        if (doc == null || password == null || password.isBlank()) {
            return false;
        }
        Map<String, String> kids = childTexts(doc);
        String actual = kids.get("signature");
        if (actual == null || actual.isBlank()) {
            return false;
        }
        StringBuilder concat = new StringBuilder();
        for (Map.Entry<String, String> e : kids.entrySet()) {
            if ("signature".equalsIgnoreCase(e.getKey())) {
                continue;
            }
            concat.append(e.getValue() == null ? "" : e.getValue());
        }
        concat.append(password);
        return PaygineSignature.matches(PaygineSignature.signConcatenated(concat.toString()), actual);
    }

    public static boolean isError(Document doc) {
        return "error".equalsIgnoreCase(rootName(doc));
    }

    private static String text(Element el) {
        String t = el.getTextContent();
        return t == null ? "" : t.trim();
    }

    static Map<String, String> parseForm(String body) {
        Map<String, String> m = new LinkedHashMap<>();
        if (body == null || body.isBlank() || body.indexOf('=') < 0) {
            return m;
        }
        String[] pairs = body.split("&");
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String k = urlDecode(pair.substring(0, eq));
            String v = urlDecode(pair.substring(eq + 1));
            m.put(k, v);
        }
        return m;
    }

    private static String urlDecode(String s) {
        try {
            return java.net.URLDecoder.decode(s.replace("+", "%20"), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return s;
        }
    }
}
