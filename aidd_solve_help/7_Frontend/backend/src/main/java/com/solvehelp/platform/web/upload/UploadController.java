package com.solvehelp.platform.web.upload;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.*;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/upload")
public class UploadController {

    @Value("${app.upload.dir:./uploads}")
    private String uploadDir;

    @PostMapping(consumes = "multipart/form-data")
    public ResponseEntity<Map<String, String>> upload(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Файл пустой"));
        }
        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "file";
        String ext = "";
        int dot = originalName.lastIndexOf('.');
        if (dot >= 0) ext = originalName.substring(dot);

        String filename = UUID.randomUUID() + ext;
        try {
            Path dir = Paths.get(uploadDir);
            Files.createDirectories(dir);
            Path dest = dir.resolve(filename);
            file.transferTo(dest);
        } catch (IOException e) {
            return ResponseEntity.status(500).body(Map.of("message", "Ошибка сохранения: " + e.getMessage()));
        }
        // Относительный URL — браузер на :3000 подставит origin; не зависит от BASE_URL контейнера
        String url = "/v1/uploads/" + filename;
        return ResponseEntity.ok(Map.of("url", url));
    }
}
