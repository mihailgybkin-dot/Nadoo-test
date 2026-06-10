package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.VerificationDocument;
import com.solvehelp.platform.repository.UserConsentRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.repository.VerificationDocumentRepository;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AdminVerificationService {

    private final VerificationDocumentRepository verificationDocumentRepository;
    private final UserRepository userRepository;
    private final UserConsentRepository userConsentRepository;
    private final VerificationLevelService verificationLevelService;
    private final AdminAuditService adminAuditService;

    public List<Map<String, Object>> queue(String status) {
        String st = status != null && !status.isBlank() ? status.trim() : "pending";
        List<VerificationDocument> docs = verificationDocumentRepository.findByStatusOrderByCreatedAtAsc(st);
        List<Map<String, Object>> out = new ArrayList<>();
        for (VerificationDocument doc : docs) {
            User u = userRepository.findById(doc.getUserId()).orElse(null);
            Map<String, Object> m = new HashMap<>();
            m.put("id", doc.getId().toString());
            m.put("user_id", doc.getUserId().toString());
            m.put("status", doc.getStatus());
            m.put("created_at", doc.getCreatedAt().toString());
            if (u != null) {
                m.put("display_name", UserDisplayName.from(u));
                m.put("phone", u.getPhone() != null ? u.getPhone() : "");
            }
            out.add(m);
        }
        return out;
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
            }
            m.put("pd_consent", userConsentRepository.existsByUserIdAndDocumentType(doc.getUserId(), ConsentService.DOC_PD_CONSENT));
            return m;
        });
    }

    public Optional<FileResource> fileResource(UUID docId) {
        Optional<VerificationDocument> opt = verificationDocumentRepository.findById(docId);
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        Path path = Path.of(opt.get().getFilePath());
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

    @Transactional
    public boolean approve(UUID adminId, UUID docId) {
        VerificationDocument doc = verificationDocumentRepository.findById(docId).orElse(null);
        if (doc == null || !"pending".equals(doc.getStatus())) {
            return false;
        }
        doc.setStatus("verified");
        doc.setReviewedAt(Instant.now());
        doc.setReviewedBy(adminId);
        doc.setRejectReason(null);
        verificationDocumentRepository.save(doc);

        User u = userRepository.findById(doc.getUserId()).orElse(null);
        if (u == null) {
            return false;
        }
        u.setVerificationStatus("verified");
        userRepository.save(u);
        verificationLevelService.refreshIdentifiedLevel(doc.getUserId());
        adminAuditService.log(adminId, "verification_approve", null, doc.getUserId(), null, null, docId.toString());
        return true;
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
}
