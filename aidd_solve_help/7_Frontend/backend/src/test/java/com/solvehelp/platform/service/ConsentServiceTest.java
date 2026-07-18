package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.UserConsent;
import com.solvehelp.platform.repository.UserConsentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConsentServiceTest {

    @Mock UserConsentRepository userConsentRepository;
    @Mock VerificationLevelService verificationLevelService;
    @InjectMocks ConsentService consentService;

    @Test
    void accept_updatesVersionWhenDocumentChanged() {
        UUID userId = UUID.randomUUID();
        UserConsent existing = UserConsent.builder()
                .userId(userId)
                .documentType(ConsentService.DOC_OFFER)
                .documentVersion("0.9")
                .acceptedAt(Instant.now().minusSeconds(3600))
                .build();
        when(userConsentRepository.findFirstByUserIdAndDocumentTypeOrderByAcceptedAtDesc(
                userId, ConsentService.DOC_OFFER)).thenReturn(Optional.of(existing));
        when(userConsentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertTrue(consentService.accept(userId, ConsentService.DOC_OFFER, "1.0", "127.0.0.1", "JUnit"));

        ArgumentCaptor<UserConsent> captor = ArgumentCaptor.forClass(UserConsent.class);
        verify(userConsentRepository).save(captor.capture());
        assertEquals("1.0", captor.getValue().getDocumentVersion());
        assertEquals("127.0.0.1", captor.getValue().getIpAddress());
    }

    @Test
    void hasConsent_trueWhenAnyVersionPresent() {
        UUID userId = UUID.randomUUID();
        when(userConsentRepository.findFirstByUserIdAndDocumentTypeOrderByAcceptedAtDesc(
                userId, ConsentService.DOC_PD_CONSENT))
                .thenReturn(Optional.of(UserConsent.builder()
                        .documentVersion("0.5")
                        .build()));
        // Версии 1.0/1.1/старые равнозначны для гейтов верификации и сделок
        assertTrue(consentService.hasConsent(userId, ConsentService.DOC_PD_CONSENT));
    }
}
