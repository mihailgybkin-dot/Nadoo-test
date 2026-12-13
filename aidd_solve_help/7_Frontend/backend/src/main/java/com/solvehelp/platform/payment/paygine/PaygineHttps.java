package com.solvehelp.platform.payment.paygine;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * HTTPS POST без {@code HttpsURLConnection}: TCP может идти на другой хост,
 * а SNI / Host — на имя из URL. Нужно, потому что URLConnection сначала
 * коннектится на A-запись {@code test.best2pay.net} (на VPS она недоступна).
 */
final class PaygineHttps {

    static final String TEST_API_HOST = "test.best2pay.net";
    static final String SNI_FALLBACK_TCP_HOST = "pay.best2pay.net";

    private PaygineHttps() {}

    static String post(URI uri, String formBody, int connectTimeoutMs, int readTimeoutMs,
                       String tcpOverrideHost) throws IOException {
        return post(uri, formBody, connectTimeoutMs, readTimeoutMs, tcpOverrideHost, 0);
    }

    static String post(URI uri, String formBody, int connectTimeoutMs, int readTimeoutMs,
                       String tcpOverrideHost, int tcpOverridePort) throws IOException {
        return exchange("POST", uri, formBody, connectTimeoutMs, readTimeoutMs, tcpOverrideHost, tcpOverridePort);
    }

    static String get(URI uri, int connectTimeoutMs, int readTimeoutMs,
                      String tcpOverrideHost, int tcpOverridePort) throws IOException {
        return exchange("GET", uri, null, connectTimeoutMs, readTimeoutMs, tcpOverrideHost, tcpOverridePort);
    }

    private static String exchange(String method, URI uri, String formBody, int connectTimeoutMs, int readTimeoutMs,
                                   String tcpOverrideHost, int tcpOverridePort) throws IOException {
        String sniHost = uri.getHost();
        if (sniHost == null || sniHost.isBlank()) {
            throw new IOException("Paygine URL has no host");
        }
        String tcpHost = (tcpOverrideHost != null && !tcpOverrideHost.isBlank())
                ? tcpOverrideHost.trim() : sniHost;
        int port = tcpOverridePort > 0
                ? tcpOverridePort
                : (uri.getPort() > 0 ? uri.getPort() : 443);
        String path = uri.getRawPath();
        if (path == null || path.isBlank()) {
            path = "/";
        }
        if (uri.getRawQuery() != null && !uri.getRawQuery().isBlank()) {
            path = path + "?" + uri.getRawQuery();
        }
        boolean hasBody = formBody != null && !formBody.isEmpty() && !"GET".equalsIgnoreCase(method);
        byte[] body = hasBody ? formBody.getBytes(StandardCharsets.UTF_8) : new byte[0];
        StringBuilder head = new StringBuilder();
        head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
        head.append("Host: ").append(sniHost).append("\r\n");
        if (hasBody) {
            head.append("Content-Type: application/x-www-form-urlencoded; charset=UTF-8\r\n");
            head.append("Content-Length: ").append(body.length).append("\r\n");
        }
        head.append("Accept: application/xml, text/xml, text/html, */*\r\n");
        head.append("User-Agent: Mozilla/5.0 (compatible; NADOO/1.0)\r\n");
        head.append("Connection: close\r\n\r\n");

        // TCP-туннель до TLS: нужен raw Socket, т.к. TCP-хост ≠ SNI (см. класс javadoc).
        // nosemgrep: java.lang.security.audit.crypto.unencrypted-socket.unencrypted-socket
        Socket tunnel = new Socket();
        try {
            tunnel.connect(new InetSocketAddress(preferIpv4(tcpHost), port), Math.max(1_000, connectTimeoutMs));
            tunnel.setSoTimeout(Math.max(1_000, readTimeoutMs));
            int tlsPeerPort = uri.getPort() > 0 ? uri.getPort() : 443;
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ssl = (SSLSocket) factory.createSocket(tunnel, sniHost, tlsPeerPort, true);
            SSLParameters params = ssl.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            params.setServerNames(List.of(new SNIHostName(sniHost)));
            ssl.setSSLParameters(params);
            ssl.startHandshake();
            OutputStream out = ssl.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.US_ASCII));
            if (hasBody) {
                out.write(body);
            }
            out.flush();
            return readHttpBody(ssl.getInputStream());
        } finally {
            try {
                tunnel.close();
            } catch (IOException ignored) {
                // closed by SSLSocket
            }
        }
    }

    /** Обычный HTTPS на URI (для pay.best2pay.net, который с VPS доступен). */
    static String postUrlConnection(URI uri, String formBody, int connectTimeoutMs, int readTimeoutMs)
            throws IOException {
        return urlConnection("POST", uri, formBody, connectTimeoutMs, readTimeoutMs, false);
    }

    static String getUrlConnection(URI uri, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        return urlConnection("GET", uri, null, connectTimeoutMs, readTimeoutMs, true);
    }

    private static String urlConnection(String method, URI uri, String formBody, int connectTimeoutMs, int readTimeoutMs,
                                        boolean followRedirects) throws IOException {
        URL url = uri.toURL();
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
        conn.setRequestMethod(method);
        boolean hasBody = formBody != null && !formBody.isEmpty() && !"GET".equalsIgnoreCase(method);
        conn.setDoOutput(hasBody);
        conn.setInstanceFollowRedirects(followRedirects);
        conn.setConnectTimeout(Math.max(1_000, connectTimeoutMs));
        conn.setReadTimeout(Math.max(1_000, readTimeoutMs));
        conn.setRequestProperty("Accept", "application/xml, text/xml, text/html, */*");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; NADOO/1.0)");
        if (hasBody) {
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            byte[] bytes = formBody.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        try {
            if (in == null) {
                return "";
            }
            return readUtf8(in);
        } finally {
            conn.disconnect();
        }
    }

    private static String readUtf8(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        in.transferTo(buf);
        return buf.toString(StandardCharsets.UTF_8);
    }

    static InetAddress preferIpv4(String host) throws IOException {
        InetAddress fallback = null;
        for (InetAddress a : InetAddress.getAllByName(host)) {
            if (a instanceof Inet4Address) {
                return a;
            }
            if (fallback == null) {
                fallback = a;
            }
        }
        if (fallback == null) {
            throw new IOException("No addresses for " + host);
        }
        return fallback;
    }

    private static final ThreadLocal<String> LAST_STATUS = new ThreadLocal<>();

    /** Статус последнего ответа без query (там бывает подпись). */
    static String consumeStatus() {
        String status = LAST_STATUS.get();
        LAST_STATUS.remove();
        return status == null ? "" : status;
    }

    static String readHttpBody(InputStream raw) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw);
        String status = readLine(in);
        if (status == null || status.isBlank()) {
            throw new IOException("empty HTTP response");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        for (String line = readLine(in); line != null && !line.isEmpty(); line = readLine(in)) {
            int c = line.indexOf(':');
            if (c > 0) {
                headers.put(line.substring(0, c).trim().toLowerCase(Locale.ROOT),
                        line.substring(c + 1).trim());
            }
        }
        String location = headers.get("location");
        String note = status.trim();
        if (location != null && !location.isBlank()) {
            String shown = location;
            int q = location.indexOf('?');
            if (q >= 0) {
                String path = location.substring(0, q);
                String query = location.substring(q + 1);
                String escrow = "";
                for (String part : query.split("&")) {
                    if (part.startsWith("escrow=")) {
                        escrow = "?" + part;
                        break;
                    }
                }
                shown = path + escrow;
            }
            if (shown.length() > 200) {
                shown = shown.substring(0, 200);
            }
            note = note + " -> " + shown;
        }
        LAST_STATUS.set(note);
        String te = headers.getOrDefault("transfer-encoding", "");
        if (te.toLowerCase(Locale.ROOT).contains("chunked")) {
            return readChunked(in);
        }
        String cl = headers.get("content-length");
        if (cl != null && !cl.isBlank()) {
            int n = Integer.parseInt(cl.trim());
            return new String(readExact(in, n), StandardCharsets.UTF_8);
        }
        return new String(readAll(in), StandardCharsets.UTF_8);
    }

    static boolean isConnectFailure(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = t.getMessage() == null ? "" : t.getMessage().toLowerCase(Locale.ROOT);
            String cn = t.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            if (t instanceof SocketTimeoutException
                    || cn.contains("connectexception")
                    || m.contains("timed out") || m.contains("time out")
                    || m.contains("connection refused") || m.contains("connect timed out")
                    || m.contains("network is unreachable")) {
                return true;
            }
        }
        return false;
    }

    /** test.best2pay.net сейчас принимает TCP и обрывает рукопожатие. Это недоступность шлюза, не ошибка подписи. */
    static boolean isTlsFailure(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = t.getMessage() == null ? "" : t.getMessage().toLowerCase(Locale.ROOT);
            String cn = t.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            if (cn.contains("ssl") || cn.contains("handshake")
                    || m.contains("handshake") || m.contains("ssl")
                    || m.contains("unexpected_eof") || m.contains("eof")
                    || m.contains("connection reset") || m.contains("closed")) {
                return true;
            }
        }
        return false;
    }

    static String humanize(Throwable e) {
        if (isConnectFailure(e)) {
            return "нет связи с Best2Pay (таймаут). Сервер NADOO не достучался до платёжного шлюза";
        }
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        while (true) {
            int b = in.read();
            if (b < 0) {
                return buf.size() == 0 ? null : buf.toString(StandardCharsets.US_ASCII);
            }
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                buf.write(b);
            }
        }
        return buf.toString(StandardCharsets.US_ASCII);
    }

    private static String readChunked(InputStream in) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readLine(in);
            if (sizeLine == null) {
                break;
            }
            int semi = sizeLine.indexOf(';');
            String hex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();
            int size = Integer.parseInt(hex, 16);
            if (size == 0) {
                // trailing headers
                while (true) {
                    String t = readLine(in);
                    if (t == null || t.isEmpty()) {
                        break;
                    }
                }
                break;
            }
            body.write(readExact(in, size));
            readLine(in); // CRLF after chunk
        }
        return body.toString(StandardCharsets.UTF_8);
    }

    private static byte[] readExact(InputStream in, int n) throws IOException {
        byte[] out = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(out, off, n - off);
            if (r < 0) {
                throw new IOException("truncated HTTP body");
            }
            off += r;
        }
        return out;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        in.transferTo(buf);
        return buf.toByteArray();
    }
}
