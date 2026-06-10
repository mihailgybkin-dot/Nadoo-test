package com.solvehelp.platform.web.auth;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.solvehelp.platform.service.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register-request")
    public ResponseEntity<?> registerRequest(@Valid @RequestBody RegisterRequestDto dto) {
        return authService.registerRequest(dto.phone())
                .map(expiresIn -> ResponseEntity.ok(Map.of("expires_in", expiresIn)))
                .orElse(ResponseEntity.badRequest().build());
    }

    @PostMapping("/register-confirm")
    public ResponseEntity<?> registerConfirm(@Valid @RequestBody RegisterConfirmDto dto) {
        try {
            LocalDate dob = null;
            if (dto.dateOfBirth() != null && !dto.dateOfBirth().isBlank()) {
                try { dob = LocalDate.parse(dto.dateOfBirth()); } catch (Exception ignored) {}
            }
            return authService.registerConfirm(
                            dto.phone(),
                            dto.code(),
                            dto.firstName(),
                            dto.lastName(),
                            dto.email(),
                            dob)
                    .map(r -> ResponseEntity.ok(Map.of(
                            "user_id", r.userId().toString(),
                            "access_token", r.accessToken())))
                    .orElse(ResponseEntity.badRequest().body(Map.of("message", "Неверный или истёкший код подтверждения")));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    public record RegisterRequestDto(
            @NotBlank String phone,
            String firstName,
            String lastName,
            String email,
            String dateOfBirth) {}

    public record RegisterConfirmDto(
            @NotBlank String phone,
            @NotBlank String code,
            @JsonProperty("firstName")
            @JsonAlias("first_name")
            String firstName,
            @JsonProperty("lastName")
            @JsonAlias("last_name")
            String lastName,
            String email,
            String dateOfBirth) {}
}
