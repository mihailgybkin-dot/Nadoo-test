package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Письмо «Акт приёма-передачи» обеим сторонам аренды после того,
 * как обе стороны подписали передачу (ПЭП в приложении).
 * Вложение: PDF по образцу типового договора, с фото повреждений.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HandoverActEmailService {

    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private final UserRepository userRepository;
    private final RentalListingRepository rentalListingRepository;
    private final EmailSender emailSender;
    private final HandoverActPdfService handoverActPdfService;

    public byte[] buildPdf(Deal deal) {
        return buildPdf(deal, false);
    }

    public byte[] buildReturnPdf(Deal deal) {
        return buildPdf(deal, true);
    }

    private byte[] buildPdf(Deal deal, boolean returnAct) {
        if (deal == null || deal.getTenantId() == null || deal.getLandlordId() == null) {
            return null;
        }
        User tenant = userRepository.findById(deal.getTenantId()).orElse(null);
        User landlord = userRepository.findById(deal.getLandlordId()).orElse(null);
        if (tenant == null || landlord == null) {
            return null;
        }
        String title = listingTitle(deal);
        try {
            return handoverActPdfService.buildPdf(deal, title, landlord, tenant, returnAct);
        } catch (Exception e) {
            log.warn("Failed to build {} act PDF for deal {}: {}",
                    returnAct ? "return" : "handover", deal.getId(), e.getMessage());
            return null;
        }
    }

    public void sendHandoverAct(Deal deal) {
        sendAct(deal, false);
    }

    public void sendReturnAct(Deal deal) {
        sendAct(deal, true);
    }

    private void sendAct(Deal deal, boolean returnAct) {
        try {
            if (deal == null || deal.getTenantId() == null || deal.getLandlordId() == null) {
                return;
            }
            User tenant = userRepository.findById(deal.getTenantId()).orElse(null);
            User landlord = userRepository.findById(deal.getLandlordId()).orElse(null);
            if (tenant == null || landlord == null) {
                return;
            }
            String title = listingTitle(deal);
            String text = returnAct
                    ? buildReturnActText(deal, title, landlord, tenant)
                    : buildActText(deal, title, landlord, tenant);
            String subject = (returnAct ? "Акт возврата — " : "Акт приёма-передачи — ") + title;
            byte[] pdf = null;
            try {
                pdf = handoverActPdfService.buildPdf(deal, title, landlord, tenant, returnAct);
            } catch (Exception e) {
                log.warn("{} act PDF failed for deal {}, sending text only: {}",
                        returnAct ? "Return" : "Handover", deal.getId(), e.getMessage());
            }
            String filename = (returnAct ? "akt-vozvrata-" : "akt-priema-peredachi-") + shortId(deal) + ".pdf";
            if (pdf == null || pdf.length == 0) {
                log.warn("{} act has no PDF bytes for deal {}, sending text only",
                        returnAct ? "Return" : "Handover", deal.getId());
            } else {
                log.info("{} act PDF {} bytes for deal {}",
                        returnAct ? "Return" : "Handover", pdf.length, deal.getId());
            }
            sendSafe(landlord, subject, text, filename, pdf);
            sendSafe(tenant, subject, text, filename, pdf);
        } catch (Exception e) {
            log.warn("Failed to send {} act email for deal {}: {}",
                    returnAct ? "return" : "handover",
                    deal != null ? deal.getId() : null, e.getMessage());
        }
    }

    private String listingTitle(Deal deal) {
        return deal.getRentalListingId() != null
                ? rentalListingRepository.findById(deal.getRentalListingId())
                .map(RentalListing::getTitle).orElse("Предмет аренды")
                : "Предмет аренды";
    }

    private void sendSafe(User user, String subject, String text, String filename, byte[] pdf) {
        String email = user.getEmail();
        if (email == null || email.isBlank()) {
            log.info("Handover act email skipped for user {}: no email", user.getId());
            return;
        }
        try {
            if (pdf != null && pdf.length > 0) {
                emailSender.sendEmailWithPdf(email, subject, text, filename, pdf);
            } else {
            emailSender.sendEmail(email, subject, text);
            }
        } catch (Exception e) {
            log.warn("Failed to send handover act email to user {}: {}", user.getId(), e.getMessage());
        }
    }

    private static String buildActText(Deal deal, String title, User landlord, User tenant) {
        StringBuilder sb = new StringBuilder();
        sb.append("АКТ ПРИЁМА-ПЕРЕДАЧИ\n");
        sb.append("Сделка аренды № ").append(shortId(deal)).append("\n\n");
        sb.append("Предмет аренды: ").append(title).append("\n");
        sb.append("Арендодатель: ").append(fio(landlord)).append("\n");
        sb.append("Арендатор: ").append(fio(tenant)).append("\n\n");
        sb.append("Арендодатель передал, а Арендатор принял указанное имущество во временное пользование.\n");
        sb.append("Фото состояния и повреждений приложены к PDF-акту (если были загружены в сделку).\n\n");
        BigDecimal rent = deal.getEscrowFirstPeriodRub();
        if (rent != null && rent.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("Стоимость периода аренды: ").append(rent.stripTrailingZeros().toPlainString()).append(" ₽\n");
        }
        BigDecimal deposit = deal.getEscrowDepositRub();
        if (deposit != null && deposit.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("Обеспечительный платёж (залог): ").append(deposit.stripTrailingZeros().toPlainString()).append(" ₽\n");
        }
        sb.append("\nАкт подписан простой электронной подписью (ПЭП) в приложении Nadoo:\n");
        sb.append("— Арендодатель ").append(fio(landlord)).append(": ")
                .append(fmt(deal.getLandlordHandoverConfirmedAt())).append(" (МСК)\n");
        sb.append("— Арендатор ").append(fio(tenant)).append(": ")
                .append(fmt(deal.getTenantReceiptConfirmedAt())).append(" (МСК)\n\n");
        sb.append("Письмо сформировано автоматически платформой Nadoo.\n");
        sb.append("https://nadoo.ru\n");
        return sb.toString();
    }

    private static String buildReturnActText(Deal deal, String title, User landlord, User tenant) {
        StringBuilder sb = new StringBuilder();
        sb.append("АКТ ВОЗВРАТА ИМУЩЕСТВА\n");
        sb.append("Закрывающий акт по итогам аренды № ").append(shortId(deal)).append("\n\n");
        sb.append("Предмет аренды: ").append(title).append("\n");
        sb.append("Арендодатель: ").append(fio(landlord)).append("\n");
        sb.append("Арендатор: ").append(fio(tenant)).append("\n\n");
        sb.append("Арендатор вернул, а Арендодатель принял указанное имущество.\n");
        sb.append("Фото состояния при возврате приложены к PDF-акту (если были загружены в сделку).\n\n");
        BigDecimal rent = deal.getEscrowFirstPeriodRub();
        if (rent != null && rent.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("Стоимость периода аренды: ").append(rent.stripTrailingZeros().toPlainString()).append(" ₽\n");
        }
        BigDecimal deposit = deal.getEscrowDepositRub();
        if (deposit != null && deposit.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("Обеспечительный платёж (залог): ").append(deposit.stripTrailingZeros().toPlainString()).append(" ₽\n");
            sb.append("Раздел залога — см. PDF-акт (удержание / возврат / сбор за второй перевод).\n");
        }
        sb.append("\nАкт подписан простой электронной подписью (ПЭП) в приложении Nadoo:\n");
        sb.append("— Запрос возврата арендатором: ").append(fmt(deal.getReturnRequestedAt())).append(" (МСК)\n");
        sb.append("— Приём возврата арендодателем: ").append(fmt(deal.getCompletedAt())).append(" (МСК)\n\n");
        sb.append("Письмо сформировано автоматически платформой Nadoo.\n");
        sb.append("https://nadoo.ru\n");
        return sb.toString();
    }

    private static String fio(User u) {
        String ln = u.getLastName() != null ? u.getLastName().trim() : "";
        String fn = u.getFirstName() != null ? u.getFirstName().trim() : "";
        String mn = u.getMiddleName() != null ? u.getMiddleName().trim() : "";
        String full = (ln + " " + fn + " " + mn).trim().replaceAll("\\s+", " ");
        return full.isEmpty() ? "Не указано" : full;
    }

    private static String fmt(Instant t) {
        return t != null ? FMT.format(t.atZone(MOSCOW)) : "—";
    }

    private static String shortId(Deal deal) {
        String id = deal.getId() != null ? deal.getId().toString() : "";
        return id.length() >= 8 ? id.substring(0, 8).toUpperCase() : id;
    }
}
