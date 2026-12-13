package com.solvehelp.platform.web.user;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.service.DealReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserProfileController {

    private final UserRepository userRepository;
    private final DealReviewService dealReviewService;

    @GetMapping("/{id}/profile")
    public ResponseEntity<Map<String, Object>> profile(@AuthenticationPrincipal UUID viewerId,
                                                       @PathVariable UUID id) {
        if (viewerId == null) return ResponseEntity.status(401).build();
        return userRepository.findById(id)
                .map(this::toPublicProfile)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** Публичные отзывы о пользователе для карточки контрагента. */
    @GetMapping("/{id}/reviews")
    public ResponseEntity<Map<String, Object>> publicReviews(@AuthenticationPrincipal UUID viewerId,
                                                             @PathVariable UUID id) {
        if (viewerId == null) return ResponseEntity.status(401).build();
        if (!userRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(dealReviewService.getPublicReceivedReviews(id));
    }

    private Map<String, Object> toPublicProfile(User u) {
        // Публично — только ник; паспортные ФИО отдаём контрагенту через сделку после активации.
        String display = UserDisplayName.from(u);
        Map<String, Object> m = new HashMap<>();
        m.put("id", u.getId().toString());
        m.put("first_name", "");
        m.put("last_name", "");
        m.put("display_name", display);
        m.put("nickname", u.getNickname() != null ? u.getNickname().trim() : "");
        m.put("verification_status", u.getVerificationStatus() != null ? u.getVerificationStatus() : "not_verified");
        if (u.getRatingAvg() != null) {
            m.put("rating_avg", u.getRatingAvg().doubleValue());
        } else {
            m.put("rating_avg", null);
        }
        m.put("rating_count", u.getRatingCount() != null ? u.getRatingCount() : 0);
        if (u.getChildMascot() != null && !u.getChildMascot().isBlank()) {
            m.put("child_mascot", u.getChildMascot().trim());
        }
        if (u.getGender() != null && !u.getGender().isBlank()) {
            m.put("gender", u.getGender().trim());
        }
        if (u.getAvatarUrl() != null && !u.getAvatarUrl().isBlank()) {
            m.put("avatar_url", u.getAvatarUrl().trim());
        }
        return m;
    }
}
