package com.solvehelp.platform.security;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Проверка типа загружаемого файла: расширение + magic bytes (не только MIME от клиента).
 */
public final class FileUploadValidator {

    private static final long MAX_BYTES = 32L * 1024 * 1024;
    private static final Set<String> ALLOWED_EXT = Set.of(".jpg", ".jpeg", ".png", ".webp", ".heic", ".heif", ".pdf");

    private FileUploadValidator() {}

    public record ValidatedUpload(String extension, String contentType) {}

    public static Optional<ValidatedUpload> validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return Optional.empty();
        }
        if (file.getSize() > MAX_BYTES) {
            return Optional.empty();
        }
        String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "file";
        String ext = extensionOf(original);
        if (!ALLOWED_EXT.contains(ext)) {
            return Optional.empty();
        }
        String detected = detectContentType(file, ext);
        if (detected == null) {
            return Optional.empty();
        }
        return Optional.of(new ValidatedUpload(ext, detected));
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0) {
            return "";
        }
        return name.substring(dot).toLowerCase(Locale.ROOT);
    }

    private static String detectContentType(MultipartFile file, String ext) {
        try (InputStream in = file.getInputStream()) {
            byte[] header = in.readNBytes(12);
            if (header.length < 4) {
                return null;
            }
            if (startsWith(header, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
                return ext.equals(".jpg") || ext.equals(".jpeg") ? "image/jpeg" : null;
            }
            if (startsWith(header, new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47})) {
                return ext.equals(".png") ? "image/png" : null;
            }
            if (startsWith(header, "RIFF".getBytes()) && header.length >= 12
                    && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P') {
                return ext.equals(".webp") ? "image/webp" : null;
            }
            if (startsWith(header, "%PDF".getBytes())) {
                return ext.equals(".pdf") ? "application/pdf" : null;
            }
            // HEIC/HEIF: ftyp box at offset 4
            if (header.length >= 12 && header[4] == 'f' && header[5] == 't' && header[6] == 'y' && header[7] == 'p') {
                return ext.equals(".heic") || ext.equals(".heif") ? "image/heic" : null;
            }
            return null;
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
