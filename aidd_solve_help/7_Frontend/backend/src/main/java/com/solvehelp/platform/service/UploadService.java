package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.UploadedFile;
import com.solvehelp.platform.repository.UploadedFileRepository;
import com.solvehelp.platform.security.FileUploadValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class UploadService {

    private final UploadedFileRepository uploadedFileRepository;

    @Value("${app.upload.dir:./uploads}")
    private String uploadDir;

    public record StoredUpload(String url, String storedName) {}

    @Transactional
    public Optional<StoredUpload> store(UUID ownerId, MultipartFile file) {
        Optional<FileUploadValidator.ValidatedUpload> validated = FileUploadValidator.validate(file);
        if (validated.isEmpty()) {
            return Optional.empty();
        }
        String storedName = UUID.randomUUID() + validated.get().extension();
        Path ownerDir = Paths.get(uploadDir, ownerId.toString());
        try {
            Files.createDirectories(ownerDir);
            Path dest = ownerDir.resolve(storedName);
            file.transferTo(dest);
        } catch (IOException e) {
            return Optional.empty();
        }
        uploadedFileRepository.save(UploadedFile.builder()
                .ownerUserId(ownerId)
                .storedName(storedName)
                .contentType(validated.get().contentType())
                .sizeBytes(file.getSize())
                .createdAt(Instant.now())
                .build());
        String url = "/v1/uploads/" + storedName;
        return Optional.of(new StoredUpload(url, storedName));
    }

    /** Публичное чтение картинок объявлений (img src без JWT). PDF только владельцу/админу. */
    public Optional<Path> resolvePublicImage(String storedName) {
        if (storedName == null || storedName.contains("..") || storedName.contains("/")) {
            return Optional.empty();
        }
        String lower = storedName.toLowerCase();
        if (!(lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".heic") || lower.endsWith(".gif"))) {
            return Optional.empty();
        }
        return uploadedFileRepository.findByStoredName(storedName)
                .map(meta -> Paths.get(uploadDir, meta.getOwnerUserId().toString(), meta.getStoredName()))
                .filter(Files::exists);
    }

    public Optional<Path> resolveForViewer(UUID viewerId, String storedName, boolean admin) {
        if (storedName == null || storedName.contains("..") || storedName.contains("/")) {
            return Optional.empty();
        }
        return uploadedFileRepository.findByStoredName(storedName)
                .filter(meta -> admin || viewerId.equals(meta.getOwnerUserId()))
                .map(meta -> Paths.get(uploadDir, meta.getOwnerUserId().toString(), meta.getStoredName()))
                .filter(Files::exists);
    }
}
