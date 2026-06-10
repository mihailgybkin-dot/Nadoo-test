package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Offer;
import com.solvehelp.platform.domain.OfferText;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.VerificationDocument;
import com.solvehelp.platform.repository.OfferRepository;
import com.solvehelp.platform.repository.OfferTextRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.repository.VerificationDocumentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class VerificationService {

    @Value("${app.upload.dir:./uploads}")
    private String uploadDir;

    private final UserRepository userRepository;
    private final OfferRepository offerRepository;
    private final OfferTextRepository offerTextRepository;
    private final VerificationDocumentRepository verificationDocumentRepository;
    private final ConsentService consentService;
    private final VerificationLevelService verificationLevelService;

    public record SubmitDocumentResult(boolean ok, String error, String message) {}

    public Map<String, Object> verificationProgress(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        Map<String, Object> m = new HashMap<>();
        if (u == null) {
            return m;
        }
        String email = u.getEmail() != null ? u.getEmail() : "";
        boolean emailFilled = !email.isBlank();
        boolean emailVerified = u.isEmailVerified();
        boolean pdConsent = consentService.hasConsent(userId, ConsentService.DOC_PD_CONSENT);
        boolean offerSigned = hasSignedOffer(userId);
        boolean pepConsent = consentService.hasConsent(userId, ConsentService.DOC_PEP);
        String docStatus = latestDocumentStatus(userId).orElse("");
        boolean canSubmitDocument = emailVerified && pdConsent && offerSigned && pepConsent
                && !"pending".equals(docStatus);
        m.put("email", email);
        m.put("email_filled", emailFilled);
        m.put("email_verified", emailVerified);
        m.put("pd_consent", pdConsent);
        m.put("offer_signed", offerSigned);
        m.put("pep_consent", pepConsent);
        m.put("document_status", docStatus);
        m.put("verification_status", u.getVerificationStatus() != null ? u.getVerificationStatus() : "not_verified");
        m.put("can_submit_document", canSubmitDocument);
        return m;
    }

    @Transactional
    public SubmitDocumentResult submitDocument(UUID userId, MultipartFile file) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null) {
            return new SubmitDocumentResult(false, "unauthorized", "Требуется вход в аккаунт");
        }
        if (user.getEmail() == null || user.getEmail().isBlank()) {
            return new SubmitDocumentResult(false, "email_required",
                    "Сначала укажите email на шаге «Email» и подтвердите его кодом из письма");
        }
        if (!user.isEmailVerified()) {
            return new SubmitDocumentResult(false, "email_not_verified",
                    "Подтвердите email кодом из письма, затем загружайте документ");
        }
        if (!consentService.hasConsent(userId, ConsentService.DOC_PD_CONSENT)) {
            return new SubmitDocumentResult(false, "pd_consent_required",
                    "Примите согласие на обработку персональных данных");
        }
        if (!hasSignedOffer(userId)) {
            return new SubmitDocumentResult(false, "offer_required",
                    "Сначала подпишите публичную оферту");
        }
        if (!consentService.hasConsent(userId, ConsentService.DOC_PEP)) {
            return new SubmitDocumentResult(false, "pep_required",
                    "Примите согласие на простую электронную подпись (ПЭП)");
        }
        String existing = latestDocumentStatus(userId).orElse("");
        if ("pending".equals(existing)) {
            return new SubmitDocumentResult(false, "already_pending",
                    "Документ уже отправлен и ожидает проверки модератором");
        }
        if (file == null || file.isEmpty()) {
            return new SubmitDocumentResult(false, "file_required", "Выберите файл (фото или PDF)");
        }
        long maxBytes = 25L * 1024 * 1024;
        if (file.getSize() > maxBytes) {
            return new SubmitDocumentResult(false, "file_too_large",
                    "Файл слишком большой (максимум 25 МБ)");
        }
        String original = file.getOriginalFilename() != null && !file.getOriginalFilename().isBlank()
                ? file.getOriginalFilename().trim()
                : "document";
        if (!isAllowedVerificationUpload(file, original)) {
            return new SubmitDocumentResult(false, "invalid_file_type",
                    "Допустимы форматы: PDF или фото (JPG, PNG, WEBP, HEIC)");
        }
        String storedName = ensureVerificationFilename(original, file);
        try {
            Path baseDir = Paths.get(uploadDir).toAbsolutePath().normalize();
            Path dir = baseDir.resolve("verification").normalize();
            Files.createDirectories(dir);
            String filename = userId + "_" + System.currentTimeMillis() + "_" + storedName;
            Path path = dir.resolve(filename).normalize();
            if (!path.startsWith(dir)) {
                return new SubmitDocumentResult(false, "storage_error", "Недопустимое имя файла");
            }
            try (InputStream input = file.getInputStream()) {
                Files.copy(input, path, StandardCopyOption.REPLACE_EXISTING);
            }
            verificationDocumentRepository.save(VerificationDocument.builder()
                    .userId(userId)
                    .filePath(path.toString())
                    .status("pending")
                    .createdAt(java.time.Instant.now())
                    .build());
            user.setVerificationStatus("pending");
            userRepository.save(user);
            return new SubmitDocumentResult(true, null,
                    "Документ отправлен на проверку. Обычно это занимает до 1 рабочего дня");
        } catch (IOException e) {
            log.error("Failed to store verification document for user {}: {}", userId, e.getMessage(), e);
            return new SubmitDocumentResult(false, "storage_error",
                    "Не удалось сохранить файл на сервере. Попробуйте позже или другой формат");
        }
    }

    public Optional<OfferText> getCurrentOffer() {
        List<OfferText> all = offerTextRepository.findAll();
        return all.isEmpty() ? Optional.empty() : Optional.of(all.get(0));
    }

    @Transactional
    public boolean signOffer(UUID userId, String documentVersion) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || !user.isEmailVerified()) return false;
        if (!consentService.hasConsent(userId, ConsentService.DOC_PD_CONSENT)) return false;
        if (hasSignedOffer(userId)) {
            verificationLevelService.refreshIdentifiedLevel(userId);
            return true;
        }
        offerRepository.save(Offer.builder()
                .userId(userId)
                .signedAt(java.time.Instant.now())
                .documentVersion(documentVersion != null ? documentVersion : "1.0")
                .build());
        consentService.accept(userId, ConsentService.DOC_OFFER,
                documentVersion != null ? documentVersion : "1.0", null, null);
        verificationLevelService.refreshIdentifiedLevel(userId);
        return true;
    }

    public boolean hasSignedOffer(UUID userId) {
        return !offerRepository.findByUserIdOrderBySignedAtDesc(userId).isEmpty();
    }

    public Optional<String> latestDocumentStatus(UUID userId) {
        return verificationDocumentRepository.findFirstByUserIdOrderByCreatedAtDesc(userId)
                .map(VerificationDocument::getStatus);
    }

    static boolean isAllowedVerificationUpload(MultipartFile file, String originalFilename) {
        String lower = originalFilename.toLowerCase();
        if (lower.endsWith(".pdf") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".png") || lower.endsWith(".webp")
                || lower.endsWith(".heic") || lower.endsWith(".heif")) {
            return true;
        }
        String contentType = file.getContentType();
        if (contentType == null || contentType.isBlank()) {
            return false;
        }
        String ct = contentType.toLowerCase().split(";")[0].trim();
        if ("application/pdf".equals(ct)) {
            return true;
        }
        return ct.startsWith("image/")
                && !ct.contains("svg")
                && !ct.contains("gif");
    }

    static String ensureVerificationFilename(String originalFilename, MultipartFile file) {
        String lower = originalFilename.toLowerCase();
        if (lower.endsWith(".pdf") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".png") || lower.endsWith(".webp")
                || lower.endsWith(".heic") || lower.endsWith(".heif")) {
            return sanitizeFilename(originalFilename);
        }
        String ext = extensionFromContentType(file.getContentType());
        String base = originalFilename.contains(".")
                ? originalFilename.substring(0, originalFilename.lastIndexOf('.'))
                : originalFilename;
        if (base.isBlank()) {
            base = "passport";
        }
        return sanitizeFilename(base + ext);
    }

    private static String extensionFromContentType(String contentType) {
        if (contentType == null) {
            return ".bin";
        }
        return switch (contentType.toLowerCase().split(";")[0].trim()) {
            case "application/pdf" -> ".pdf";
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            case "image/heic", "image/heif" -> ".heic";
            default -> ".jpg";
        };
    }

    private static String sanitizeFilename(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }
}
