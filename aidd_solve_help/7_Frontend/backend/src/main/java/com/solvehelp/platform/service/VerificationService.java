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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class VerificationService {

    public static final int MAX_VERIFICATION_FILES = 3;

    @Value("${app.upload.dir:./uploads}")
    private String uploadDir;

    private final UserRepository userRepository;
    private final OfferRepository offerRepository;
    private final OfferTextRepository offerTextRepository;
    private final VerificationDocumentRepository verificationDocumentRepository;
    private final ConsentService consentService;
    private final VerificationLevelService verificationLevelService;
    private final BeneficiaryService beneficiaryService;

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
        boolean offerSigned = hasSignedOffer(userId)
                || consentService.hasConsent(userId, ConsentService.DOC_OFFER);
        boolean pepConsent = consentService.hasConsent(userId, ConsentService.DOC_PEP);
        String docStatus = latestDocumentStatus(userId).orElse("");
        boolean beneficiaryRegistered = beneficiaryService.hasRegistered(userId);
        boolean canSubmitDocument = emailVerified && beneficiaryRegistered && pdConsent && offerSigned && pepConsent
                && !"pending".equals(docStatus);
        List<String> blockers = new ArrayList<>();
        if (!emailVerified) {
            blockers.add("Подтвердите email кодом из письма");
        }
        if (!beneficiaryRegistered) {
            blockers.add("Укажите ИНН и реквизиты для выплат");
        }
        if (!pdConsent) {
            blockers.add("Примите согласие на обработку ПДн");
        }
        if (!offerSigned) {
            blockers.add("Подпишите публичную оферту");
        }
        if (!pepConsent) {
            blockers.add("Примите согласие на ПЭП");
        }
        if ("pending".equals(docStatus)) {
            blockers.add("Документ уже на проверке у модератора");
        }
        m.put("email", email);
        m.put("email_filled", emailFilled);
        m.put("email_verified", emailVerified);
        m.put("beneficiary_registered", beneficiaryRegistered);
        m.put("pd_consent", pdConsent);
        m.put("offer_signed", offerSigned);
        m.put("pep_consent", pepConsent);
        m.put("document_status", docStatus);
        m.put("verification_status", u.getVerificationStatus() != null ? u.getVerificationStatus() : "not_verified");
        m.put("can_submit_document", canSubmitDocument);
        m.put("submit_blockers", blockers);
        m.put("max_files", MAX_VERIFICATION_FILES);
        return m;
    }

    @Transactional
    public SubmitDocumentResult submitDocument(UUID userId, MultipartFile file) {
        List<MultipartFile> list = new ArrayList<>();
        if (file != null && !file.isEmpty()) {
            list.add(file);
        }
        return submitDocuments(userId, list);
    }

    @Transactional
    public SubmitDocumentResult submitDocuments(UUID userId, List<MultipartFile> files) {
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
        if (!beneficiaryService.hasRegistered(userId)) {
            return new SubmitDocumentResult(false, "beneficiary_required",
                    "Сначала укажите ИНН и реквизиты для выплат");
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
        List<MultipartFile> uploads = files == null ? List.of() : files.stream()
                .filter(f -> f != null && !f.isEmpty())
                .collect(Collectors.toList());
        if (uploads.isEmpty()) {
            return new SubmitDocumentResult(false, "file_required", "Выберите хотя бы один файл (фото или PDF)");
        }
        if (uploads.size() > MAX_VERIFICATION_FILES) {
            return new SubmitDocumentResult(false, "too_many_files",
                    "Можно прикрепить не больше " + MAX_VERIFICATION_FILES + " файлов");
        }
        long maxBytes = 25L * 1024 * 1024;
        List<String> storedPaths = new ArrayList<>();
        try {
            Path baseDir = Paths.get(uploadDir).toAbsolutePath().normalize();
            Path dir = baseDir.resolve("verification").normalize();
            Files.createDirectories(dir);
            long ts = System.currentTimeMillis();
            int idx = 0;
            for (MultipartFile file : uploads) {
                if (file.getSize() > maxBytes) {
                    return new SubmitDocumentResult(false, "file_too_large",
                            "Файл слишком большой (максимум 25 МБ на файл)");
                }
                String original = file.getOriginalFilename() != null && !file.getOriginalFilename().isBlank()
                        ? file.getOriginalFilename().trim()
                        : "document";
                if (!isAllowedVerificationUpload(file, original)) {
                    return new SubmitDocumentResult(false, "invalid_file_type",
                            "Допустимы форматы: PDF или фото (JPG, PNG, WEBP, HEIC)");
                }
                String storedName = ensureVerificationFilename(original, file);
                String filename = userId + "_" + ts + "_" + (idx++) + "_" + storedName;
                Path path = dir.resolve(filename).normalize();
                if (!path.startsWith(dir)) {
                    return new SubmitDocumentResult(false, "storage_error", "Недопустимое имя файла");
                }
                try (InputStream input = file.getInputStream()) {
                    Files.copy(input, path, StandardCopyOption.REPLACE_EXISTING);
                }
                storedPaths.add(path.toString());
            }
            verificationDocumentRepository.save(VerificationDocument.builder()
                    .userId(userId)
                    .filePath(String.join("\n", storedPaths))
                    .status("pending")
                    .createdAt(java.time.Instant.now())
                    .build());
            user.setVerificationStatus("pending");
            userRepository.save(user);
            String msg = storedPaths.size() == 1
                    ? "Документ отправлен на проверку. Обычно это занимает до 1 рабочего дня"
                    : ("Отправлено файлов: " + storedPaths.size() + ". Обычно проверка занимает до 1 рабочего дня");
            return new SubmitDocumentResult(true, null, msg);
        } catch (IOException e) {
            log.error("Failed to store verification document for user {}: {}", userId, e.getMessage(), e);
            return new SubmitDocumentResult(false, "storage_error",
                    "Не удалось сохранить файл на сервере. Попробуйте позже или другой формат");
        }
    }

    /** Split stored multi-path value (newline-separated). Legacy single path stays one element. */
    public static List<String> splitStoredFilePaths(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String line : filePath.split("\\R")) {
            String t = line.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    public Optional<OfferText> getCurrentOffer() {
        List<OfferText> all = offerTextRepository.findAll();
        return all.isEmpty() ? Optional.empty() : Optional.of(all.get(0));
    }

    @Transactional
    public boolean signOffer(UUID userId, String documentVersion, String ipAddress, String userAgent) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || !user.isEmailVerified()) return false;
        if (!consentService.hasConsent(userId, ConsentService.DOC_PD_CONSENT)) return false;
        if (hasSignedOffer(userId) || consentService.hasConsent(userId, ConsentService.DOC_OFFER)) {
            verificationLevelService.refreshIdentifiedLevel(userId);
            return true;
        }
        String ver = documentVersion != null ? documentVersion : ConsentService.DOCS_VERSION;
        offerRepository.save(Offer.builder()
                .userId(userId)
                .signedAt(java.time.Instant.now())
                .documentVersion(ver)
                .build());
        consentService.accept(userId, ConsentService.DOC_OFFER, ver, ipAddress, userAgent);
        verificationLevelService.refreshIdentifiedLevel(userId);
        return true;
    }

    public boolean hasSignedOffer(UUID userId) {
        if (!offerRepository.findByUserIdOrderBySignedAtDesc(userId).isEmpty()) {
            return true;
        }
        // Регистрация / старые потоки писали только user_consents без строки в offers
        return consentService.hasConsent(userId, ConsentService.DOC_OFFER);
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
