package com.solvehelp.platform.web.upload;

import com.solvehelp.platform.security.StaffRoles;
import com.solvehelp.platform.service.UploadService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class UploadController {

    /** Роли админки, которым нужны приватные фото сделок/чатов (паспорта — отдельно, /uploads/verification закрыт). */
    private static final Set<String> ADMIN_VIEWER_AUTHORITIES = Set.of(
            StaffRoles.authority(StaffRoles.OWNER),
            StaffRoles.authority(StaffRoles.TECH_COFOUNDER),
            StaffRoles.authority(StaffRoles.ADMIN),
            StaffRoles.authority(StaffRoles.MODERATOR),
            StaffRoles.authority(StaffRoles.SUPPORT));

    private final UploadService uploadService;

    @PostMapping(value = "/upload", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> upload(@AuthenticationPrincipal UUID userId,
                                                      @RequestParam("file") MultipartFile file) {
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        return uploadService.store(userId, file)
                .map(s -> ResponseEntity.ok(Map.of("url", s.url())))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "message", "Недопустимый файл. Разрешены JPG, PNG, WEBP, HEIC, PDF до 32 МБ.")));
    }

    /** Доступ: публичные картинки объявлений; остальные файлы — владелец/админ. */
    @GetMapping("/uploads/{filename}")
    public ResponseEntity<Resource> download(@AuthenticationPrincipal UUID userId,
                                             @PathVariable String filename) {
        Optional<Path> publicImg = uploadService.resolvePublicImage(filename);
        if (publicImg.isPresent()) {
            return fileResponse(publicImg.get());
        }
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        boolean admin = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(ADMIN_VIEWER_AUTHORITIES::contains);
        return uploadService.resolveForViewer(userId, filename, admin)
                .map(this::fileResponse)
                .orElse(ResponseEntity.notFound().build());
    }

    private ResponseEntity<Resource> fileResponse(Path path) {
        Resource resource = new FileSystemResource(path);
        String name = path.getFileName().toString().toLowerCase();
        MediaType type = MediaType.APPLICATION_OCTET_STREAM;
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
            type = MediaType.IMAGE_JPEG;
        } else if (name.endsWith(".png")) {
            type = MediaType.IMAGE_PNG;
        } else if (name.endsWith(".webp")) {
            type = MediaType.parseMediaType("image/webp");
        } else if (name.endsWith(".pdf")) {
            type = MediaType.APPLICATION_PDF;
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                .contentType(type)
                .body(resource);
    }
}
