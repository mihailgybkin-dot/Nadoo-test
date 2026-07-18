package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.EmailRegistrationCode;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.EmailRegistrationCodeRepository;
import com.solvehelp.platform.repository.RegistrationCodeRepository;
import com.solvehelp.platform.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceEmailTest {

    @Mock UserRepository userRepository;
    @Mock RegistrationCodeRepository codeRepository;
    @Mock EmailRegistrationCodeRepository emailCodeRepository;
    @Mock SmsGateway smsGateway;
    @Mock EmailSender emailSender;
    @Mock RefreshTokenService refreshTokenService;
    @Mock ChildPublicIdService childPublicIdService;
    @Mock ConsentService consentService;
    @Mock AdminBootstrapService adminBootstrapService;
    @Mock VerificationLevelService verificationLevelService;
    @Mock PasswordEncoder passwordEncoder;

    @InjectMocks AuthService authService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(authService, "exposeDevCodes", false);
        ReflectionTestUtils.setField(authService, "smsStubCode", "");
    }

    @Test
    void registerEmailRequest_sendsCodeViaEmailSender() {
        when(passwordEncoder.encode(anyString())).thenReturn("hashed");
        when(emailCodeRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Optional<Integer> result = authService.registerEmailRequest(
                "user@yandex.ru", "Иван", null, null, false, "password1");

        assertTrue(result.isPresent());
        assertEquals(900, result.get());
        verify(emailSender).sendVerificationCode(eq("user@yandex.ru"), anyString());
        ArgumentCaptor<EmailRegistrationCode> captor = ArgumentCaptor.forClass(EmailRegistrationCode.class);
        verify(emailCodeRepository).save(captor.capture());
        assertEquals("user@yandex.ru", captor.getValue().getEmail());
        assertEquals("hashed", captor.getValue().getPasswordHash());
        assertEquals(AuthService.PURPOSE_REGISTER, captor.getValue().getPurpose());
    }

    @Test
    void registerEmailRequest_forbiddenDomain_throws() {
        assertThrows(IllegalArgumentException.class,
                () -> authService.registerEmailRequest("x@gmail.com", null, null, null, false, "password1"));
        verifyNoInteractions(emailSender);
    }

    @Test
    void registerEmailConfirm_createsVerifiedUser() {
        UUID userId = UUID.randomUUID();
        EmailRegistrationCode rc = EmailRegistrationCode.builder()
                .email("user@mail.ru")
                .code("123456")
                .expiresAt(Instant.now().plusSeconds(600))
                .firstName("Анна")
                .purpose(AuthService.PURPOSE_REGISTER)
                .passwordHash("hashed-pass")
                .build();
        when(emailCodeRepository.findById("user@mail.ru")).thenReturn(Optional.of(rc));
        when(userRepository.findByEmail("user@mail.ru")).thenReturn(Optional.empty());
        when(userRepository.save(any())).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(userId);
            return u;
        });
        when(refreshTokenService.issueForUser(any(), any(), any()))
                .thenReturn(new RefreshTokenService.TokenPair("access", "refresh", userId));

        Optional<AuthService.AuthResult> result = authService.registerEmailConfirm(
                "user@mail.ru", "123456", "Анна", null, null,
                false, false, null, "JUnit", "127.0.0.1");

        assertTrue(result.isPresent());
        assertEquals("access", result.get().accessToken());
        verify(emailCodeRepository).delete(rc);
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        assertEquals("user@mail.ru", userCaptor.getValue().getEmail());
        assertEquals("hashed-pass", userCaptor.getValue().getPasswordHash());
        assertTrue(userCaptor.getValue().isEmailVerified());
        verify(consentService).acceptAdultRegistrationConsents(eq(userId), eq(false), any(), any());
    }

    @Test
    void loginEmailRequest_requiresExistingUser() {
        when(userRepository.findByEmail("missing@mail.ru")).thenReturn(Optional.empty());
        assertTrue(authService.loginEmailRequest("missing@mail.ru").isEmpty());
        verifyNoInteractions(emailSender);
    }

    @Test
    void loginWithPassword_matchesHash() {
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .email("user@mail.ru")
                .passwordHash("hashed")
                .accountStatus("active")
                .build();
        when(userRepository.findByEmail("user@mail.ru")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("password1", "hashed")).thenReturn(true);
        when(refreshTokenService.issueForUser(any(), any(), any()))
                .thenReturn(new RefreshTokenService.TokenPair("access", "refresh", userId));

        Optional<AuthService.AuthResult> result =
                authService.loginWithPassword("user@mail.ru", "password1", "ua", "127.0.0.1");

        assertTrue(result.isPresent());
        assertEquals("access", result.get().accessToken());
    }
}
