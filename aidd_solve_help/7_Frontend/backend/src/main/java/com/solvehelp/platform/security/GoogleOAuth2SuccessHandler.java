package com.solvehelp.platform.security;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/**
 * После успешного входа через Google создаёт или находит пользователя по email,
 * выдаёт JWT и редиректит на фронтенд с токеном в query.
 */
@Component
@RequiredArgsConstructor
public class GoogleOAuth2SuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private final UserRepository userRepository;
    private final JwtUtil jwtUtil;

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException {
        OAuth2User oauth2User = (OAuth2User) authentication.getPrincipal();
        Map<String, Object> attrs = oauth2User.getAttributes();

        String email = (String) attrs.get("email");
        if (email == null || email.isBlank()) {
            redirectToFrontendError(response, "email_missing");
            return;
        }

        String givenName = (String) attrs.get("given_name");
        String familyName = (String) attrs.get("family_name");
        String fullName = (String) attrs.get("name");

        User user = userRepository.findByEmail(email).orElseGet(() -> {
            User u = User.builder()
                    .email(email)
                    .firstName(givenName != null ? givenName : (fullName != null ? fullName : null))
                    .lastName(familyName)
                    .phone(null)
                    .verificationStatus("oauth_google")
                    .registeredAt(Instant.now())
                    .role("USER")
                    .balanceRub(new BigDecimal("5000"))
                    .build();
            return userRepository.save(u);
        });

        String subject = user.getEmail() != null ? user.getEmail() : user.getId().toString();
        String token = jwtUtil.generateToken(user.getId(), subject, user.getRole());

        String redirectUrl = UriComponentsBuilder.fromUriString(frontendUrl)
                .path("/app/auth/oauth-callback")
                .queryParam("token", token)
                .build()
                .toUriString();
        getRedirectStrategy().sendRedirect(request, response, redirectUrl);
    }

    private void redirectToFrontendError(HttpServletResponse response, String error) throws IOException {
        String url = UriComponentsBuilder.fromUriString(frontendUrl)
                .path("/app/auth/register-request")
                .queryParam("oauth_error", error)
                .build()
                .toUriString();
        response.sendRedirect(url);
    }
}
