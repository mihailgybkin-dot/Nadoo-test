package com.solvehelp.platform.web;

import com.solvehelp.platform.service.ClientErrorReportService;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Любой ответ 5xx, который видит человек, попадает в журнал админки «Ошибки».
 * Тело успешного ответа не копируется целиком: храним только начало, чтобы вытащить message.
 */
@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class ApiErrorJournalFilter extends OncePerRequestFilter {

    static final int CAPTURE_LIMIT = 4000;

    private final ClientErrorReportService clientErrorReportService;

    public ApiErrorJournalFilter(ClientErrorReportService clientErrorReportService) {
        this.clientErrorReportService = clientErrorReportService;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull jakarta.servlet.FilterChain filterChain) throws jakarta.servlet.ServletException, IOException {
        String path = stripContext(request);
        if (skip(path)) {
            filterChain.doFilter(request, response);
            return;
        }
        CaptureResponse capture = new CaptureResponse(response);
        Exception failed = null;
        try {
            filterChain.doFilter(request, capture);
        } catch (IOException | jakarta.servlet.ServletException | RuntimeException e) {
            failed = e;
            throw e;
        } finally {
            try {
                capture.flushBuffer();
            } catch (Exception ignored) {
                /* ответ уже ушёл */
            }
            int status = capture.getStatus();
            if (failed != null && status < 500) {
                status = 500;
            }
            if (status >= 500) {
                journal(request, path, status, capture.capturedBytes(), failed);
            }
        }
    }

    private void journal(HttpServletRequest request, String path, int status, byte[] body, Throwable failed) {
        try {
            String message = userMessage(body, status, request.getMethod(), path, failed);
            String raw = body == null || body.length == 0
                    ? null
                    : new String(body, StandardCharsets.UTF_8);
            String meta = "{\"status\":" + status
                    + ",\"method\":\"" + request.getMethod() + "\"}";
            clientErrorReportService.report(
                    currentUserId(),
                    "server",
                    message,
                    raw,
                    path,
                    request.getHeader("User-Agent"),
                    meta);
        } catch (Exception e) {
            log.warn("Failed to journal HTTP {}: {}", status, e.getMessage());
        }
    }

    static String userMessage(byte[] body, int status, String method, String path, Throwable failed) {
        String raw = body == null ? "" : new String(body, StandardCharsets.UTF_8).trim();
        String fromJson = jsonString(raw, "message");
        if (fromJson == null || fromJson.isBlank()) {
            fromJson = jsonString(raw, "error");
        }
        if (fromJson != null && !fromJson.isBlank() && !looksLikeHtml(fromJson)) {
            return fromJson;
        }
        if (failed != null && failed.getMessage() != null && !failed.getMessage().isBlank()) {
            return failed.getMessage();
        }
        if (!raw.isEmpty() && !looksLikeHtml(raw) && !raw.startsWith("{") && !raw.startsWith("[")) {
            return raw;
        }
        return "HTTP " + status + " " + method + " " + path;
    }

    private static boolean looksLikeHtml(String raw) {
        String head = raw.length() > 40 ? raw.substring(0, 40).toLowerCase() : raw.toLowerCase();
        return head.contains("<html") || head.startsWith("<!doctype") || head.startsWith("<");
    }

    static String jsonString(String raw, String key) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String needle = "\"" + key + "\"";
        int i = raw.indexOf(needle);
        if (i < 0) {
            return null;
        }
        int colon = raw.indexOf(':', i + needle.length());
        if (colon < 0) {
            return null;
        }
        int quote = raw.indexOf('"', colon + 1);
        if (quote < 0) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        for (int p = quote + 1; p < raw.length(); p++) {
            char c = raw.charAt(p);
            if (c == '\\' && p + 1 < raw.length()) {
                out.append(raw.charAt(p + 1));
                p++;
                continue;
            }
            if (c == '"') {
                break;
            }
            out.append(c);
        }
        return out.toString();
    }

    private static boolean skip(String path) {
        return path.startsWith("/actuator")
                || path.startsWith("/client-errors")
                || path.startsWith("/error");
    }

    private static String stripContext(HttpServletRequest request) {
        String path = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && path.startsWith(ctx)) {
            path = path.substring(ctx.length());
        }
        if (path.isEmpty()) {
            return "/";
        }
        return path;
    }

    private static UUID currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return null;
        }
        Object principal = auth.getPrincipal();
        return principal instanceof UUID id ? id : null;
    }

    private static final class CaptureResponse extends HttpServletResponseWrapper {
        private int status = 200;
        private final ByteArrayOutputStream captured = new ByteArrayOutputStream();
        private ServletOutputStream rawStream;
        private ServletOutputStream outputStream;
        private PrintWriter writer;

        private CaptureResponse(HttpServletResponse response) {
            super(response);
        }

        @Override
        public void setStatus(int sc) {
            this.status = sc;
            super.setStatus(sc);
        }

        @Override
        public void sendError(int sc) throws IOException {
            this.status = sc;
            super.sendError(sc);
        }

        @Override
        public void sendError(int sc, String msg) throws IOException {
            this.status = sc;
            if (msg != null) {
                byte[] bytes = msg.getBytes(StandardCharsets.UTF_8);
                int room = CAPTURE_LIMIT - captured.size();
                if (room > 0) {
                    captured.write(bytes, 0, Math.min(room, bytes.length));
                }
            }
            super.sendError(sc, msg);
        }

        @Override
        public int getStatus() {
            return status;
        }

        private ServletOutputStream raw() throws IOException {
            if (rawStream == null) {
                rawStream = super.getOutputStream();
            }
            return rawStream;
        }

        private ServletOutputStream tee() throws IOException {
            ServletOutputStream raw = raw();
            return new ServletOutputStream() {
                @Override
                public boolean isReady() {
                    return raw.isReady();
                }

                @Override
                public void setWriteListener(WriteListener writeListener) {
                    raw.setWriteListener(writeListener);
                }

                @Override
                public void write(int b) throws IOException {
                    if (captured.size() < CAPTURE_LIMIT) {
                        captured.write(b);
                    }
                    raw.write(b);
                }
            };
        }

        @Override
        public ServletOutputStream getOutputStream() throws IOException {
            if (writer != null) {
                throw new IllegalStateException("getWriter() already called");
            }
            if (outputStream == null) {
                outputStream = tee();
            }
            return outputStream;
        }

        @Override
        public PrintWriter getWriter() throws IOException {
            if (outputStream != null) {
                throw new IllegalStateException("getOutputStream() already called");
            }
            if (writer == null) {
                String enc = getCharacterEncoding();
                Charset charset = StandardCharsets.UTF_8;
                if (enc != null && !enc.isBlank()) {
                    try {
                        charset = Charset.forName(enc);
                    } catch (Exception ignored) {
                        charset = StandardCharsets.UTF_8;
                    }
                }
                writer = new PrintWriter(new OutputStreamWriter(tee(), charset), true);
            }
            return writer;
        }

        byte[] capturedBytes() {
            return captured.toByteArray();
        }

        @Override
        public void flushBuffer() throws IOException {
            if (writer != null) {
                writer.flush();
            }
            super.flushBuffer();
        }
    }
}
