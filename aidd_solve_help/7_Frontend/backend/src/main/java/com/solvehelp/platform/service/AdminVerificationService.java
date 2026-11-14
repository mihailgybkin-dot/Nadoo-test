package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Offer;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.VerificationDocument;
import com.solvehelp.platform.repository.OfferRepository;
import com.solvehelp.platform.repository.UserConsentRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.repository.VerificationDocumentRepository;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminVerificationService {

    private static final long SCAN_HOLD_HOURS = 24;

    private final VerificationDocumentRepository verificationDocumentRepository;
    private final UserRepository userRepository;
    private final UserConsentRepository userConsentRepository;
    private final OfferRepository offerRepository;
    private final VerificationLevelService verificationLevelService;
    private final AdminAuditService adminAuditService;
    private final BeneficiaryService beneficiaryService;

    @Value("${app.upload.dir:./uploads}")
    private String uploadDir;

    public List<Map<String, Object>> queue(String status) {
        String st = status != null && !status.isBlank() ? status.trim() : "pending";
        List<VerificationDocument> docs;
        if ("all".equals(st)) {
            docs = verificationDocumentRepository.findAllByOrderByCreatedAtDesc();
        } else if ("pending".equals(st)) {
            docs = verificationDocumentRepository.findByStatusOrderByCreatedAtAsc(st);
        } else {
            docs = verificationDocumentRepository.findByStatusOrderByCreatedAtDesc(st);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (VerificationDocument doc : docs) {
            out.add(toQueueItem(doc));
        }
        return out;
    }

    public List<Map<String, Object>> userHistory(UUID userId) {
        return verificationDocumentRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(this::toQueueItem)
                .toList();
    }

    private Map<String, Object> toQueueItem(VerificationDocument doc) {
        User u = userRepository.findById(doc.getUserId()).orElse(null);
        Map<String, Object> m = new HashMap<>();
        m.put("id", doc.getId().toString());
        m.put("user_id", doc.getUserId().toString());
        m.put("status", doc.getStatus());
        m.put("created_at", doc.getCreatedAt().toString());
        if (doc.getReviewedAt() != null) {
            m.put("reviewed_at", doc.getReviewedAt().toString());
        }
        if (doc.getRejectReason() != null && !doc.getRejectReason().isBlank()) {
            m.put("reject_reason", doc.getRejectReason());
        }
        List<String> paths = VerificationService.splitStoredFilePaths(doc.getFilePath());
        m.put("file_count", paths.size());
        if (u != null) {
            m.put("display_name", UserDisplayName.from(u));
            m.put("phone", u.getPhone() != null ? u.getPhone() : "");
        }
        putScanFields(m, doc);
        return m;
    }

    public Optional<Map<String, Object>> detail(UUID docId) {
        return verificationDocumentRepository.findById(docId).map(doc -> {
            User u = userRepository.findById(doc.getUserId()).orElse(null);
            Map<String, Object> m = new HashMap<>();
            m.put("id", doc.getId().toString());
            m.put("user_id", doc.getUserId().toString());
            m.put("status", doc.getStatus());
            m.put("created_at", doc.getCreatedAt().toString());
            m.put("reject_reason", doc.getRejectReason() != null ? doc.getRejectReason() : "");
            if (doc.getReviewedAt() != null) {
                m.put("reviewed_at", doc.getReviewedAt().toString());
            }
            if (u != null) {
                m.put("display_name", UserDisplayName.from(u));
                m.put("phone", u.getPhone() != null ? u.getPhone() : "");
                m.put("email", u.getEmail() != null ? u.getEmail() : "");
                m.put("email_verified", u.isEmailVerified());
                m.put("verification_status", u.getVerificationStatus());
                m.put("verification_level", u.getVerificationLevel());
                m.put("beneficiary_ok", beneficiaryService.hasCompleteRequisites(doc.getUserId()));
                m.put("beneficiary", beneficiaryService.status(doc.getUserId()));
            }
            m.put("pd_consent", userConsentRepository.existsByUserIdAndDocumentType(doc.getUserId(), ConsentService.DOC_PD_CONSENT));
            List<String> paths = VerificationService.splitStoredFilePaths(doc.getFilePath());
            List<Map<String, Object>> files = new ArrayList<>();
            for (int i = 0; i < paths.size(); i++) {
                Path p = Path.of(paths.get(i));
                Map<String, Object> f = new HashMap<>();
                f.put("index", i);
                f.put("name", p.getFileName() != null ? p.getFileName().toString() : ("file-" + i));
                files.add(f);
            }
            m.put("files", files);
            m.put("file_count", files.size());
            putScanFields(m, doc);
            return m;
        });
    }

    public Optional<FileResource> fileResource(UUID docId) {
        return fileResource(docId, 0);
    }

    public Optional<FileResource> fileResource(UUID docId, int index) {
        Optional<VerificationDocument> opt = verificationDocumentRepository.findById(docId);
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        List<String> paths = VerificationService.splitStoredFilePaths(opt.get().getFilePath());
        if (index < 0 || index >= paths.size()) {
            return Optional.empty();
        }
        Path path = Path.of(paths.get(index));
        if (!Files.isRegularFile(path)) {
            return Optional.empty();
        }
        String name = path.getFileName().toString().toLowerCase();
        MediaType mt = MediaType.APPLICATION_OCTET_STREAM;
        if (name.endsWith(".pdf")) {
            mt = MediaType.APPLICATION_PDF;
        } else if (name.endsWith(".png")) {
            mt = MediaType.IMAGE_PNG;
        } else if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
            mt = MediaType.IMAGE_JPEG;
        } else if (name.endsWith(".webp")) {
            mt = MediaType.parseMediaType("image/webp");
        } else if (name.endsWith(".heic") || name.endsWith(".heif")) {
            mt = MediaType.parseMediaType("image/heic");
        }
        return Optional.of(new FileResource(new FileSystemResource(path), mt));
    }

    /**
     * Одобрение только с ФИО и серией/номером паспорта, переписанными со скана.
     * Аккаунт становится verified сразу, файл удаляется через сутки.
     */
    @Transactional
    public Decision approve(UUID adminId, UUID docId, String lastName, String firstName,
                            String middleName, String series, String number) {
        Optional<String> invalid = PassportRequisites.validate(lastName, firstName, middleName, series, number);
        if (invalid.isPresent()) {
            return Decision.fail(invalid.get());
        }
        VerificationDocument doc = verificationDocumentRepository.findById(docId).orElse(null);
        if (doc == null || !"pending".equals(doc.getStatus())) {
            return Decision.fail("Документ не найден или уже обработан");
        }
        User u = userRepository.findById(doc.getUserId()).orElse(null);
        if (u == null) {
            return Decision.fail("Пользователь не найден");
        }
        PassportRequisites.Parsed parsed = PassportRequisites.parse(lastName, firstName, middleName, series, number);
        Instant purgeAt = Instant.now().plus(SCAN_HOLD_HOURS, ChronoUnit.HOURS);
        doc.setStatus("verified");
        doc.setReviewedAt(Instant.now());
        doc.setReviewedBy(adminId);
        doc.setRejectReason(null);
        doc.setFilesPurgeAt(purgeAt);
        doc.setFilesPurgedAt(null);
        applyRequisites(doc, u, parsed);
        verificationDocumentRepository.save(doc);
        userRepository.save(u);
        syncOfferIfConsented(doc.getUserId());
        verificationLevelService.refreshIdentifiedLevel(doc.getUserId());
        adminAuditService.log(adminId, "verification_approve", null, doc.getUserId(), null, null, docId.toString());
        return Decision.ok(purgeAt);
    }

    /**
     * Исправление опечатки, пока снимок ещё на диске. Срок удаления не сдвигается.
     */
    @Transactional
    public Decision correct(UUID adminId, UUID docId, String lastName, String firstName,
                            String middleName, String series, String number) {
        Optional<String> invalid = PassportRequisites.validate(lastName, firstName, middleName, series, number);
        if (invalid.isPresent()) {
            return Decision.fail(invalid.get());
        }
        VerificationDocument doc = verificationDocumentRepository.findById(docId).orElse(null);
        if (doc == null || !"verified".equals(doc.getStatus())) {
            return Decision.fail("Исправить можно только одобренную заявку");
        }
        if (!scanStillStored(doc)) {
            return Decision.fail("Снимок уже удалён, исправить реквизиты по фото нельзя");
        }
        User u = userRepository.findById(doc.getUserId()).orElse(null);
        if (u == null) {
            return Decision.fail("Пользователь не найден");
        }
        PassportRequisites.Parsed parsed = PassportRequisites.parse(lastName, firstName, middleName, series, number);
        if (doc.getFilesPurgeAt() == null) {
            doc.setFilesPurgeAt(Instant.now().plus(SCAN_HOLD_HOURS, ChronoUnit.HOURS));
        }
        applyRequisites(doc, u, parsed);
        verificationDocumentRepository.save(doc);
        userRepository.save(u);
        adminAuditService.log(adminId, "verification_correct", null, doc.getUserId(), null, null, docId.toString());
        return Decision.ok(doc.getFilesPurgeAt());
    }

    /** Удаляет сканы, у которых вышел суточный срок. Реквизиты и статус verified остаются. */
    @Transactional
    public int purgeDue() {
        Instant now = Instant.now();
        Path allowedDir = Paths.get(uploadDir).toAbsolutePath().normalize().resolve("verification").normalize();
        List<VerificationDocument> due = verificationDocumentRepository
                .findByFilesPurgeAtNotNullAndFilesPurgeAtBeforeAndFilesPurgedAtIsNull(now);
        int purged = 0;
        for (VerificationDocument doc : due) {
            boolean allOk = true;
            for (String stored : VerificationService.splitStoredFilePaths(doc.getFilePath())) {
                if (!deleteIfUnderVerificationDir(stored, allowedDir)) {
                    allOk = false;
                }
            }
            if (!allOk) {
                continue;
            }
            doc.setFilePath("");
            doc.setFilesPurgedAt(now);
            verificationDocumentRepository.save(doc);
            purged++;
        }
        return purged;
    }

    private static void applyRequisites(VerificationDocument doc, User u, PassportRequisites.Parsed parsed) {
        doc.setConfirmedLastName(parsed.lastName());
        doc.setConfirmedFirstName(parsed.firstName());
        doc.setConfirmedMiddleName(parsed.middleName().isEmpty() ? null : parsed.middleName());
        doc.setPassportSeries(parsed.series());
        doc.setPassportNumber(parsed.number());
        u.setLastName(parsed.lastName());
        u.setFirstName(parsed.firstName());
        u.setMiddleName(parsed.middleName().isEmpty() ? null : parsed.middleName());
        u.setVerificationStatus("verified");
    }

    private void syncOfferIfConsented(UUID userId) {
        if (offerRepository.findByUserIdOrderBySignedAtDesc(userId).isEmpty()
                && userConsentRepository.existsByUserIdAndDocumentType(userId, "public_offer")) {
            offerRepository.save(Offer.builder()
                    .userId(userId)
                    .signedAt(Instant.now())
                    .documentVersion(ConsentService.DOCS_VERSION)
                    .build());
        }
    }

    private static boolean scanStillStored(VerificationDocument doc) {
        return doc.getFilesPurgedAt() == null
                && doc.getFilePath() != null
                && !doc.getFilePath().isBlank();
    }

    private void putScanFields(Map<String, Object> m, VerificationDocument doc) {
        m.put("confirmed_last_name", doc.getConfirmedLastName() != null ? doc.getConfirmedLastName() : "");
        m.put("confirmed_first_name", doc.getConfirmedFirstName() != null ? doc.getConfirmedFirstName() : "");
        m.put("confirmed_middle_name", doc.getConfirmedMiddleName() != null ? doc.getConfirmedMiddleName() : "");
        m.put("passport_series", doc.getPassportSeries() != null ? doc.getPassportSeries() : "");
        m.put("passport_number", doc.getPassportNumber() != null ? doc.getPassportNumber() : "");
        if (doc.getFilesPurgeAt() != null) {
            m.put("files_purge_at", doc.getFilesPurgeAt().toString());
        }
        if (doc.getFilesPurgedAt() != null) {
            m.put("files_purged_at", doc.getFilesPurgedAt().toString());
        }
        m.put("files_remain", scanStillStored(doc));
    }

    /** @return false, если файл под каталогом проверки не удалось удалить и попытку надо повторить */
    private boolean deleteIfUnderVerificationDir(String stored, Path allowedDir) {
        try {
            Path path = Path.of(stored).toAbsolutePath().normalize();
            if (!path.startsWith(allowedDir)) {
                log.warn("verification purge skipped path outside upload dir");
                return true;
            }
            Files.deleteIfExists(path);
            return true;
        } catch (Exception e) {
            log.warn("verification purge failed: {}", e.getMessage());
            return false;
        }
    }

    @Transactional
    public boolean reject(UUID adminId, UUID docId, String reason) {
        VerificationDocument doc = verificationDocumentRepository.findById(docId).orElse(null);
        if (doc == null || !"pending".equals(doc.getStatus())) {
            return false;
        }
        doc.setStatus("rejected");
        doc.setReviewedAt(Instant.now());
        doc.setReviewedBy(adminId);
        doc.setRejectReason(reason != null ? reason.trim() : "");
        verificationDocumentRepository.save(doc);

        userRepository.findById(doc.getUserId()).ifPresent(u -> {
            u.setVerificationStatus("rejected");
            userRepository.save(u);
        });
        adminAuditService.log(adminId, "verification_reject", null, doc.getUserId(), null, reason, docId.toString());
        return true;
    }

    public record FileResource(Resource resource, MediaType mediaType) {}

    public record Decision(String error, Instant filesPurgeAt) {
        public static Decision ok(Instant filesPurgeAt) {
            return new Decision(null, filesPurgeAt);
        }

        public static Decision fail(String error) {
            return new Decision(error, null);
        }

        public boolean ok() {
            return error == null || error.isBlank();
        }
    }
}
