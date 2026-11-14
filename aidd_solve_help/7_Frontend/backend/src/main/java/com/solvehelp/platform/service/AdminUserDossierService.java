package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.AdminAction;
import com.solvehelp.platform.domain.ChatMessage;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.domain.DepositPenaltyClaim;
import com.solvehelp.platform.domain.Offer;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.SecurityEvent;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserBeneficiary;
import com.solvehelp.platform.domain.UserConsent;
import com.solvehelp.platform.domain.VerificationDocument;
import com.solvehelp.platform.domain.WalletLedgerEntry;
import com.solvehelp.platform.domain.WalletPayoutRequest;
import com.solvehelp.platform.repository.AdminActionRepository;
import com.solvehelp.platform.repository.ChatMessageRepository;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.DepositPenaltyClaimRepository;
import com.solvehelp.platform.repository.OfferRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.SecurityEventRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserBeneficiaryRepository;
import com.solvehelp.platform.repository.UserConsentRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.repository.VerificationDocumentRepository;
import com.solvehelp.platform.repository.WalletLedgerEntryRepository;
import com.solvehelp.platform.repository.WalletPayoutRequestRepository;
import com.solvehelp.platform.web.user.UserDisplayName;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Выгрузка досье пользователя: органы + пакет доказательств по chargeback.
 * Профиль, верификация, согласия (оферта + IP), сделки, таймлайн, чат, фото, платежи, split.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminUserDossierService {

    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");
    private static final DateTimeFormatter DT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss").withZone(ZONE);
    private static final String OFFER_URL = "https://nadoo.ru/legal/public-offer.html";
    private static final String PAYMENT_SECURITY_URL = "https://nadoo.ru/legal/payment-security.html";
    private static final int MAX_PHOTOS_PER_DEAL = 40;
    private static final int MAX_SECURITY_EVENTS = 80;

    private final UserRepository userRepository;
    private final DealRepository dealRepository;
    private final DealEscrowRepository dealEscrowRepository;
    private final VerificationDocumentRepository verificationDocumentRepository;
    private final UserConsentRepository userConsentRepository;
    private final UserBeneficiaryRepository userBeneficiaryRepository;
    private final AdminAuditService adminAuditService;
    private final ChatMessageRepository chatMessageRepository;
    private final WalletLedgerEntryRepository walletLedgerEntryRepository;
    private final RentalListingRepository rentalListingRepository;
    private final TaskListingRepository taskListingRepository;
    private final DepositPenaltyClaimRepository depositPenaltyClaimRepository;
    private final AdminActionRepository adminActionRepository;
    private final OfferRepository offerRepository;
    private final SecurityEventRepository securityEventRepository;
    private final WalletPayoutRequestRepository walletPayoutRequestRepository;
    private final UploadService uploadService;

    public record DossierZip(byte[] bytes, String filename) {}

    @Transactional
    public Optional<DossierZip> buildZip(UUID adminId, UUID userId) {
        User subject = userRepository.findById(userId).orElse(null);
        if (subject == null) {
            return Optional.empty();
        }

        List<Deal> deals = dealRepository.findByTenantIdOrLandlordIdOrCustomerIdOrExecutorId(
                userId, userId, userId, userId);
        List<VerificationDocument> docs =
                verificationDocumentRepository.findByUserIdOrderByCreatedAtDesc(userId);
        List<UserConsent> consents = userConsentRepository.findByUserIdOrderByAcceptedAtDesc(userId);
        UserBeneficiary beneficiary = userBeneficiaryRepository.findById(userId).orElse(null);

        List<Offer> offers = offerRepository.findByUserIdOrderBySignedAtDesc(userId);
        List<WalletPayoutRequest> payouts = walletPayoutRequestRepository.findByUserIdOrderByCreatedAtDesc(userId);
        List<SecurityEvent> securityEvents = securityEventRepository.findByUserIdOrderByCreatedAtDesc(
                userId, PageRequest.of(0, MAX_SECURITY_EVENTS));
        List<AdminAction> adminActionsOnUser = adminActionRepository.findByTargetUserIdOrderByCreatedAtDesc(userId);

        Map<UUID, User> partyCache = new HashMap<>();
        partyCache.put(userId, subject);
        Set<UUID> partyIds = new HashSet<>();
        for (Deal d : deals) {
            addParty(partyIds, d.getTenantId());
            addParty(partyIds, d.getLandlordId());
            addParty(partyIds, d.getCustomerId());
            addParty(partyIds, d.getExecutorId());
            addParty(partyIds, d.getDisputeOpenedBy());
        }
        for (UUID pid : partyIds) {
            if (!partyCache.containsKey(pid)) {
                userRepository.findById(pid).ifPresent(u -> partyCache.put(pid, u));
            }
        }

        Map<UUID, UserConsent> partyOfferConsents = new HashMap<>();
        if (!partyIds.isEmpty()) {
            List<UserConsent> offerRows = userConsentRepository
                    .findByUserIdInAndDocumentTypeOrderByAcceptedAtDesc(partyIds, ConsentService.DOC_OFFER);
            for (UserConsent c : offerRows) {
                partyOfferConsents.putIfAbsent(c.getUserId(), c);
            }
        }

        String generatedAt = DT.format(Instant.now());
        String html = buildHtml(subject, docs, consents, beneficiary, deals, partyCache, partyOfferConsents,
                offers, payouts, securityEvents, adminActionsOnUser, generatedAt, adminId);

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            putText(zos, "00_dossier_report.html", html);
            putText(zos, "01_chargeback_pack.txt", buildChargebackIndex(subject, consents, deals, generatedAt));
            putText(zos, "README.txt", buildReadme(subject, generatedAt));
            putText(zos, "legal/public_offer_consent.txt", buildOfferConsentFile(subject, consents));

            int docIdx = 0;
            for (VerificationDocument doc : docs) {
                docIdx++;
                List<String> paths = VerificationService.splitStoredFilePaths(doc.getFilePath());
                int fileIdx = 0;
                for (String rawPath : paths) {
                    fileIdx++;
                    Path path = Path.of(rawPath);
                    if (!Files.isRegularFile(path)) {
                        log.warn("Dossier: verification file missing {}", rawPath);
                        continue;
                    }
                    String ext = extensionOf(path.getFileName().toString());
                    String entryName = String.format(
                            "verification/doc_%02d_%s_file_%d%s",
                            docIdx,
                            safeStatus(doc.getStatus()),
                            fileIdx,
                            ext);
                    zos.putNextEntry(new ZipEntry(entryName));
                    try (InputStream in = Files.newInputStream(path)) {
                        in.transferTo(zos);
                    }
                    zos.closeEntry();
                }
            }

            int dealIdx = 0;
            for (Deal d : deals) {
                dealIdx++;
                String folder = "deals/" + String.format("%02d", dealIdx) + "_"
                        + d.getId().toString().substring(0, 8) + "/";
                putText(zos, folder + "timeline.txt", buildDealTimelineText(d, partyCache, partyOfferConsents));
                putText(zos, folder + "chat.txt", buildDealChatText(d, partyCache));
                putText(zos, folder + "ledger.txt", buildDealLedgerText(d));
                copyDealPhotos(zos, folder + "photos/", d, adminId);
            }
        } catch (IOException e) {
            log.error("Dossier ZIP failed for user {}: {}", userId, e.getMessage());
            throw new IllegalStateException("Не удалось сформировать архив досье", e);
        }

        String phonePart = subject.getPhone() != null
                ? subject.getPhone().replaceAll("\\D", "")
                : "noid";
        if (phonePart.isBlank()) {
            phonePart = "noid";
        }
        String filename = "nadoo_dossier_" + phonePart + "_" + userId.toString().substring(0, 8) + ".zip";

        adminAuditService.log(adminId, "user_dossier_export", null, userId, null,
                "Выгрузка досье (chargeback-пакет: оферта, IP, сделки, чат, фото)",
                "{\"files\":" + docs.size() + ",\"deals\":" + deals.size() + "}");

        return Optional.of(new DossierZip(baos.toByteArray(), filename));
    }

    private static void addParty(Set<UUID> set, UUID id) {
        if (id != null) {
            set.add(id);
        }
    }

    private static void putText(ZipOutputStream zos, String name, String text) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(text.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static String extensionOf(String name) {
        int i = name.lastIndexOf('.');
        if (i < 0 || i == name.length() - 1) {
            return "";
        }
        String ext = name.substring(i).toLowerCase();
        if (ext.length() > 8) {
            return "";
        }
        return ext.replaceAll("[^a-z0-9.]", "");
    }

    private static String safeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "unknown";
        }
        return status.replaceAll("[^a-zA-Z0-9_-]", "");
    }

    private String buildReadme(User subject, String generatedAt) {
        return """
                Выгрузка платформы Nadoo (досье пользователя)
                =============================================
                Сформировано: %s (Europe/Moscow)
                Пользователь: %s
                ID: %s

                Содержимое архива:
                - 00_dossier_report.html — сводный отчёт (открыть в браузере / распечатать в PDF)
                - 01_chargeback_pack.txt — оглавление доказательств для банка / Paygine
                - legal/public_offer_consent.txt — время, версия и IP согласия с публичной офертой
                - verification/ — документы верификации личности
                - deals/NN_xxxxxxxx/ — по каждой сделке:
                    timeline.txt  — кто что нажал и когда
                    chat.txt      — переписка по сделке
                    ledger.txt    — проводки кошелька (split / заморозки / выплаты)
                    photos/       — фото передачи, осмотра, возврата, выполнения

                Отчёт включает: анкетные данные, верификацию, согласия (оферта + IP + user-agent),
                реквизиты выплат, платежные ID (ЮKassa / эскроу / резерв), комиссии (guest/host/hold),
                объявление на момент сделки, претензии по залогу, действия админа, события безопасности.

                Текст оферты: %s
                Политика безопасности платежей: %s

                Архив для уполномоченных органов и разбора chargeback / мошенничества.
                """.formatted(
                generatedAt,
                UserDisplayName.from(subject),
                subject.getId(),
                OFFER_URL,
                PAYMENT_SECURITY_URL);
    }

    private String buildHtml(User subject,
                             List<VerificationDocument> docs,
                             List<UserConsent> consents,
                             UserBeneficiary beneficiary,
                             List<Deal> deals,
                             Map<UUID, User> partyCache,
                             Map<UUID, UserConsent> partyOfferConsents,
                             List<Offer> offers,
                             List<WalletPayoutRequest> payouts,
                             List<SecurityEvent> securityEvents,
                             List<AdminAction> adminActionsOnUser,
                             String generatedAt,
                             UUID adminId) {
        StringBuilder sb = new StringBuilder();
        sb.append("""
                <!DOCTYPE html>
                <html lang="ru">
                <head>
                <meta charset="UTF-8"/>
                <title>Досье пользователя Nadoo</title>
                <style>
                body{font-family:Segoe UI,Arial,sans-serif;margin:24px;color:#111;line-height:1.45}
                h1{font-size:22px;margin:0 0 8px}
                h2{font-size:17px;margin:28px 0 10px;border-bottom:1px solid #ccc;padding-bottom:4px}
                table{border-collapse:collapse;width:100%;margin:8px 0 16px;font-size:13px}
                th,td{border:1px solid #bbb;padding:6px 8px;vertical-align:top;text-align:left;white-space:pre-wrap}
                th{background:#f3f3f3;width:28%}
                .meta{color:#444;font-size:13px;margin-bottom:18px}
                .ok{color:#0a7a2f;font-weight:600}
                .no{color:#a30;font-weight:600}
                .deal{margin:0 0 22px;padding:12px;border:1px solid #ccc;border-radius:6px}
                .small{font-size:12px;color:#555}
                @media print{body{margin:12px}.deal{break-inside:avoid}}
                </style>
                </head>
                <body>
                """);
        sb.append("<h1>Досье пользователя платформы Nadoo</h1>");
        sb.append("<p class=\"meta\">Сформировано: ").append(esc(generatedAt))
                .append(" (Europe/Moscow)<br/>Администратор (ID): ").append(esc(String.valueOf(adminId)))
                .append("<br/>Назначение: уполномоченные органы и разбор chargeback / оспаривания платежей</p>");

        UserConsent offerConsent = consents.stream()
                .filter(c -> ConsentService.DOC_OFFER.equals(c.getDocumentType()))
                .findFirst()
                .orElse(null);
        sb.append("<h2>0. Пакет для chargeback</h2>");
        sb.append("<p class=\"small\">Полный текст оферты: <a href=\"").append(OFFER_URL).append("\">")
                .append(OFFER_URL).append("</a> · безопасность платежей: <a href=\"")
                .append(PAYMENT_SECURITY_URL).append("\">").append(PAYMENT_SECURITY_URL).append("</a></p>");
        sb.append("<table>");
        if (offerConsent != null) {
            row(sb, "Публичная оферта принята", fmt(offerConsent.getAcceptedAt()));
            row(sb, "Версия оферты", nz(offerConsent.getDocumentVersion()));
            row(sb, "IP при согласии с офертой", nz(offerConsent.getIpAddress()));
            row(sb, "User-Agent при согласии", nz(offerConsent.getUserAgent()));
        } else {
            row(sb, "Публичная оферта", "НЕ НАЙДЕНА запись согласия");
        }
        row(sb, "Уровень верификации",
                subject.getVerificationLevel() != null ? String.valueOf(subject.getVerificationLevel()) : "—");
        row(sb, "Статус верификации", nz(subject.getVerificationStatus()));
        row(sb, "Число сделок в архиве", String.valueOf(deals.size()));
        sb.append("</table>");
        if (!offers.isEmpty()) {
            sb.append("<p class=\"small\">Подписания оферты (таблица offers):</p><table><tr>")
                    .append("<th>Когда</th><th>Версия документа</th><th>ID записи</th></tr>");
            for (Offer o : offers) {
                sb.append("<tr><td>").append(esc(fmt(o.getSignedAt()))).append("</td><td>")
                        .append(esc(nz(o.getDocumentVersion()))).append("</td><td>")
                        .append(esc(o.getId().toString())).append("</td></tr>");
            }
            sb.append("</table>");
        }

        sb.append("<h2>1. Анкетные данные</h2><table>");
        row(sb, "ID пользователя", subject.getId().toString());
        row(sb, "ФИО", UserDisplayName.from(subject));
        row(sb, "Имя", nz(subject.getFirstName()));
        row(sb, "Фамилия", nz(subject.getLastName()));
        row(sb, "Телефон", nz(subject.getPhone()));
        row(sb, "Email", nz(subject.getEmail()));
        row(sb, "Дата рождения", subject.getDateOfBirth() != null ? subject.getDateOfBirth().toString() : "—");
        row(sb, "VK ID", nz(subject.getVkUserId()));
        row(sb, "Роль", nz(subject.getRole()));
        row(sb, "Статус аккаунта", nz(subject.getAccountStatus()));
        row(sb, "Статус верификации", nz(subject.getVerificationStatus()));
        row(sb, "Уровень верификации",
                subject.getVerificationLevel() != null ? String.valueOf(subject.getVerificationLevel()) : "—");
        row(sb, "Регистрация", fmt(subject.getRegisteredAt()));
        row(sb, "Последняя активность", fmt(subject.getLastSeenAt()));
        sb.append("</table>");

        sb.append("<h2>2. Документы верификации личности</h2>");
        if (docs.isEmpty()) {
            sb.append("<p>Документы не загружались.</p>");
        } else {
            sb.append("<p class=\"small\">Файлы вложены в папку <code>verification/</code> архива.</p>");
            sb.append("<table><tr><th>#</th><th>ID записи</th><th>Статус</th><th>Загружено</th>")
                    .append("<th>Проверено</th><th>Причина отказа</th><th>Файлов</th></tr>");
            int i = 0;
            for (VerificationDocument doc : docs) {
                i++;
                int files = VerificationService.splitStoredFilePaths(doc.getFilePath()).size();
                sb.append("<tr><td>").append(i).append("</td><td>").append(esc(doc.getId().toString()))
                        .append("</td><td>").append(esc(nz(doc.getStatus())))
                        .append("</td><td>").append(esc(fmt(doc.getCreatedAt())))
                        .append("</td><td>").append(esc(fmt(doc.getReviewedAt())))
                        .append("</td><td>").append(esc(nz(doc.getRejectReason())))
                        .append("</td><td>").append(files).append("</td></tr>");
            }
            sb.append("</table>");
        }

        sb.append("<h2>3. Согласия и подтверждения в системе</h2>");
        if (consents.isEmpty()) {
            sb.append("<p>Записей согласий нет.</p>");
        } else {
            sb.append("<table><tr><th>Тип</th><th>Версия</th><th>Принято</th><th>IP</th><th>User-Agent</th></tr>");
            for (UserConsent c : consents) {
                sb.append("<tr><td>").append(esc(consentTitle(c.getDocumentType())))
                        .append("<div class=\"small\">").append(esc(nz(c.getDocumentType()))).append("</div></td>")
                        .append("<td>").append(esc(nz(c.getDocumentVersion())))
                        .append("</td><td>").append(esc(fmt(c.getAcceptedAt())))
                        .append("</td><td>").append(esc(nz(c.getIpAddress())))
                        .append("</td><td>").append(esc(nz(c.getUserAgent())))
                        .append("</td></tr>");
            }
            sb.append("</table>");
        }

        sb.append("<h2>4. Реквизиты для выплат / бенефициар</h2>");
        if (beneficiary == null) {
            sb.append("<p>Реквизиты не заполнены.</p>");
        } else {
            sb.append("<table>");
            row(sb, "Статус", nz(beneficiary.getStatus()));
            row(sb, "Тип", nz(beneficiary.getBeneficiaryType()));
            row(sb, "ИНН", nz(beneficiary.getInn()));
            String fio = (nzBlank(beneficiary.getLastName()) + " "
                    + nzBlank(beneficiary.getFirstName()) + " "
                    + nzBlank(beneficiary.getMiddleName())).trim();
            row(sb, "ФИО (бенефициар)", fio.isBlank() ? "—" : fio);
            row(sb, "Телефон", nz(beneficiary.getPhone()));
            row(sb, "Email", nz(beneficiary.getEmail()));
            row(sb, "Способ выплаты", nz(beneficiary.getPayoutType()));
            row(sb, "Счёт", nz(beneficiary.getAccountNumber()));
            row(sb, "БИК", nz(beneficiary.getBankBic()));
            row(sb, "Корр. счёт", nz(beneficiary.getBankCorrAccount()));
            row(sb, "Банк", nz(beneficiary.getBankName()));
            row(sb, "Карта / СБП", nz(beneficiary.getPayoutDestination()));
            row(sb, "Sber beneficiary ID", nz(beneficiary.getSberBeneficiaryId()));
            row(sb, "Создано", fmt(beneficiary.getCreatedAt()));
            sb.append("</table>");
        }

        sb.append("<h2>5. Сделки и подтверждения личности / передачи</h2>");
        sb.append("<p class=\"small\">По заданиям: стороны ставят подтверждение, что перед ними лицо, "
                + "совпадающее с документами верификации. По аренде: фиксируются подтверждения получения/передачи (акт).</p>");
        if (deals.isEmpty()) {
            sb.append("<p>Сделок нет.</p>");
        } else {
            int n = 0;
            for (Deal d : deals) {
                n++;
                sb.append("<div class=\"deal\"><h3 style=\"margin:0 0 8px;font-size:15px\">Сделка ")
                        .append(n).append(". ").append(esc(dealTypeRu(d.getDealType())))
                        .append(" · ").append(esc(nz(d.getStatus()))).append("</h3>");
                sb.append("<table>");
                row(sb, "ID сделки", d.getId().toString());
                row(sb, "Тип", dealTypeRu(d.getDealType()));
                row(sb, "Статус", nz(d.getStatus()));
                row(sb, "Роль субъекта в сделке", roleInDeal(subject.getId(), d));
                appendListingRows(sb, d);
                row(sb, "Сумма (total / заморозка)", money(d.getTotalAmountRub()));
                row(sb, "Залог", money(d.getEscrowDepositRub()));
                row(sb, "Первый период / вознаграждение", money(d.getEscrowFirstPeriodRub()));
                row(sb, "Доставка", money(d.getDeliveryFeeRub()));
                row(sb, "Комиссия гостя (guest)", money(d.getGuestFeeRub()));
                row(sb, "Комиссия хозяина (host)", money(d.getHostFeeRub()));
                row(sb, "Сбор за резервирование", money(d.getHoldFeeRub()));
                row(sb, "Рельс оплаты", nz(d.getPaymentRail()));
                row(sb, "Способ залога", nz(d.getDepositMethod()));
                row(sb, "Chat ID", d.getChatId() != null ? d.getChatId().toString() : "—");
                row(sb, "YooKassa payment ID", nz(d.getYookassaPaymentId()));
                row(sb, "Rent payment ID / статус", nz(d.getRentPaymentId()) + " / " + nz(d.getRentPaymentStatus()));
                row(sb, "Deposit hold ID / статус", nz(d.getDepositHoldPaymentId()) + " / " + nz(d.getDepositHoldStatus()));
                row(sb, "Hold fee payment ID / статус",
                        nz(d.getDepositHoldFeePaymentId()) + " / " + nz(d.getDepositHoldFeeStatus()));
                row(sb, "Renewal last / pending",
                        nz(d.getRentalLastRenewalPaymentId()) + " / " + nz(d.getRentalPendingRenewalPaymentId()));
                row(sb, "Начало", fmt(d.getStartedAt()));
                row(sb, "Завершение", fmt(d.getCompletedAt()));
                appendPartyOfferRows(sb, d, partyCache, partyOfferConsents);
                if ("task".equalsIgnoreCase(d.getDealType())) {
                    row(sb, "Заказчик", partyLine(d.getCustomerId(), partyCache));
                    row(sb, "Исполнитель", partyLine(d.getExecutorId(), partyCache));
                    rowHtml(sb, "Подтверждение личности исполнителем",
                            identityCell(d.getExecutorIdentityConfirmedAt(),
                                    "Исполнитель подтвердил личность заказчика / готовность к сделке"));
                    rowHtml(sb, "Подтверждение личности заказчиком",
                            identityCell(d.getCustomerIdentityConfirmedAt(),
                                    "Заказчик подтвердил, что прибывший исполнитель соответствует документам"));
                    row(sb, "Исполнитель сообщил о прибытии", fmt(d.getTaskExecutorReportedArrivalAt()));
                    row(sb, "Старт выполнения (после подтверждения заказчиком)", fmt(d.getTaskExecutionStartedAt()));
                } else {
                    row(sb, "Арендатор", partyLine(d.getTenantId(), partyCache));
                    row(sb, "Арендодатель", partyLine(d.getLandlordId(), partyCache));
                    row(sb, "Договор подписан арендатором (ПЭП)", fmt(d.getContractSignedTenantAt()));
                    row(sb, "Договор подписан арендодателем (ПЭП)", fmt(d.getContractSignedLandlordAt()));
                    row(sb, "Арендатор на месте передачи", fmt(d.getTenantReportedHandoverArrivalAt()));
                    row(sb, "Арендатор подтвердил получение (акт)", fmt(d.getTenantReceiptConfirmedAt()));
                    row(sb, "Арендодатель подтвердил передачу (акт)", fmt(d.getLandlordHandoverConfirmedAt()));
                }
                if (d.getDisputeOpenedAt() != null) {
                    row(sb, "Спор открыт", fmt(d.getDisputeOpenedAt()));
                    row(sb, "Причина спора", nz(d.getDisputeReason()));
                    row(sb, "Спор решён", fmt(d.getDisputeResolvedAt()));
                    row(sb, "Решение спора", nz(d.getDisputeResolution()));
                }
                Optional<DealEscrow> escrow = dealEscrowRepository.findByDealId(d.getId());
                if (escrow.isPresent()) {
                    DealEscrow e = escrow.get();
                    row(sb, "Эскроу статус", nz(e.getStatus()));
                    row(sb, "Эскроу сумма", money(e.getAmountRub()));
                    row(sb, "Эскроу провайдер", nz(e.getProviderId()));
                    row(sb, "Эскроу внешний ID сделки (резерв / Sber)", nz(e.getExternalDealId()));
                    row(sb, "Эскроу external payment ID", nz(e.getExternalPaymentId()));
                    row(sb, "Эскроу settlement ID", nz(e.getExternalSettlementId()));
                    row(sb, "Эскроу Sber identified tx", nz(e.getSberIdentifiedTxId()));
                    row(sb, "Split: залог / аренда-задание / доставка / комиссия",
                            money(e.getDepositRub()) + " / " + money(e.getRentOrTaskRub())
                                    + " / " + money(e.getDeliveryRub()) + " / " + money(e.getCommissionRub()));
                    row(sb, "Settled gross", money(e.getSettledGrossRub()));
                    row(sb, "Held / settled / refunded",
                            fmt(e.getHeldAt()) + " / " + fmt(e.getSettledAt()) + " / " + fmt(e.getRefundedAt()));
                }
                List<DepositPenaltyClaim> claims = depositPenaltyClaimRepository.findByDealIdOrderByCreatedAtDesc(d.getId());
                if (!claims.isEmpty()) {
                    row(sb, "Претензии по залогу", String.valueOf(claims.size()) + " шт.");
                    for (DepositPenaltyClaim cl : claims) {
                        row(sb, "Претензия " + cl.getId().toString().substring(0, 8),
                                nz(cl.getStatus()) + " · заявлено " + money(cl.getClaimedAmountRub())
                                        + " · одобрено " + money(cl.getApprovedAmountRub())
                                        + " · " + nz(cl.getReason()));
                    }
                }
                List<AdminAction> dealAdmin = adminActionRepository.findByDealIdOrderByCreatedAtAsc(d.getId());
                if (!dealAdmin.isEmpty()) {
                    StringBuilder acts = new StringBuilder();
                    for (AdminAction a : dealAdmin) {
                        if (!acts.isEmpty()) {
                            acts.append("\n");
                        }
                        acts.append(fmt(a.getCreatedAt())).append(" · ").append(nz(a.getAction()))
                                .append(" · ").append(money(a.getAmountRub()))
                                .append(" · ").append(nz(a.getReason()));
                    }
                    row(sb, "Действия админа по сделке", acts.toString());
                }
                sb.append("</table>");
                sb.append("<p class=\"small\">Файлы сделки: папка <code>deals/")
                        .append(esc(String.format("%02d", n))).append("_")
                        .append(esc(d.getId().toString().substring(0, 8)))
                        .append("/</code> (таймлайн, чат, проводки, фото)</p>");
                sb.append("</div>");
            }
        }

        sb.append("<h2>6. Выплаты с баланса</h2>");
        if (payouts.isEmpty()) {
            sb.append("<p>Заявок на выплату нет.</p>");
        } else {
            sb.append("<table><tr><th>Когда</th><th>Сумма</th><th>Тип</th><th>Реквизит</th>")
                    .append("<th>Статус</th><th>Payout ID провайдера</th></tr>");
            for (WalletPayoutRequest p : payouts) {
                sb.append("<tr><td>").append(esc(fmt(p.getCreatedAt()))).append("</td><td>")
                        .append(esc(money(p.getAmountRub()))).append("</td><td>")
                        .append(esc(nz(p.getDestinationType()))).append("</td><td>")
                        .append(esc(nz(p.getDestination()))).append("</td><td>")
                        .append(esc(nz(p.getStatus()))).append("</td><td>")
                        .append(esc(nz(p.getPayoutId()))).append("</td></tr>");
            }
            sb.append("</table>");
        }

        sb.append("<h2>7. События безопасности (IP)</h2>");
        if (securityEvents.isEmpty()) {
            sb.append("<p>Событий безопасности по user_id нет.</p>");
        } else {
            sb.append("<table><tr><th>Когда</th><th>Тип</th><th>IP</th><th>Заголовок</th><th>User-Agent</th></tr>");
            for (SecurityEvent e : securityEvents) {
                sb.append("<tr><td>").append(esc(fmt(e.getCreatedAt()))).append("</td><td>")
                        .append(esc(nz(e.getEventType()))).append("</td><td>")
                        .append(esc(nz(e.getIpAddress()))).append("</td><td>")
                        .append(esc(nz(e.getTitle()))).append("</td><td>")
                        .append(esc(nz(e.getUserAgent()))).append("</td></tr>");
            }
            sb.append("</table>");
        }

        sb.append("<h2>8. Действия админа в отношении пользователя</h2>");
        if (adminActionsOnUser.isEmpty()) {
            sb.append("<p>Нет записей.</p>");
        } else {
            sb.append("<table><tr><th>Когда</th><th>Действие</th><th>Сделка</th><th>Сумма</th><th>Причина</th></tr>");
            for (AdminAction a : adminActionsOnUser) {
                sb.append("<tr><td>").append(esc(fmt(a.getCreatedAt()))).append("</td><td>")
                        .append(esc(nz(a.getAction()))).append("</td><td>")
                        .append(esc(a.getDealId() != null ? a.getDealId().toString() : "—")).append("</td><td>")
                        .append(esc(money(a.getAmountRub()))).append("</td><td>")
                        .append(esc(nz(a.getReason()))).append("</td></tr>");
            }
            sb.append("</table>");
        }

        sb.append("<h2>9. Сводка подтверждений личности по заданиям</h2>");
        List<String> identityRows = new ArrayList<>();
        for (Deal d : deals) {
            if (!"task".equalsIgnoreCase(d.getDealType())) {
                continue;
            }
            boolean subjectIsExecutor = subject.getId().equals(d.getExecutorId());
            boolean subjectIsCustomer = subject.getId().equals(d.getCustomerId());
            if (!subjectIsExecutor && !subjectIsCustomer) {
                continue;
            }
            String whoConfirmedSubject;
            Instant when;
            if (subjectIsExecutor) {
                whoConfirmedSubject = "Заказчик подтвердил личность исполнителя (субъекта досье)";
                when = d.getCustomerIdentityConfirmedAt();
            } else {
                whoConfirmedSubject = "Исполнитель подтвердил личность заказчика (субъекта досье)";
                when = d.getExecutorIdentityConfirmedAt();
            }
            identityRows.add("<tr><td>" + esc(d.getId().toString()) + "</td><td>"
                    + esc(whoConfirmedSubject) + "</td><td class=\""
                    + (when != null ? "ok" : "no") + "\">"
                    + esc(when != null ? fmt(when) : "НЕ ПОДТВЕРЖДЕНО")
                    + "</td></tr>");
        }
        if (identityRows.isEmpty()) {
            sb.append("<p>Нет заданий, где субъект выступал заказчиком или исполнителем с фиксацией подтверждения личности.</p>");
        } else {
            sb.append("<table><tr><th>ID сделки</th><th>Событие</th><th>Время (МСК)</th></tr>");
            for (String r : identityRows) {
                sb.append(r);
            }
            sb.append("</table>");
        }

        sb.append("<p class=\"small\" style=\"margin-top:32px\">Оператор: ИП Губкин Михаил Александрович · платформа Nadoo · https://nadoo.ru</p>");
        sb.append("</body></html>");
        return sb.toString();
    }

    private String buildChargebackIndex(User subject, List<UserConsent> consents, List<Deal> deals, String generatedAt) {
        UserConsent offer = consents.stream()
                .filter(c -> ConsentService.DOC_OFFER.equals(c.getDocumentType()))
                .findFirst()
                .orElse(null);
        StringBuilder sb = new StringBuilder();
        sb.append("Пакет доказательств Nadoo (chargeback / спор)\n");
        sb.append("Сформировано: ").append(generatedAt).append(" (Europe/Moscow)\n");
        sb.append("Пользователь: ").append(UserDisplayName.from(subject)).append("\n");
        sb.append("ID: ").append(subject.getId()).append("\n");
        sb.append("Телефон: ").append(nz(subject.getPhone())).append("\n\n");
        sb.append("1. Согласие с публичной офертой\n");
        if (offer == null) {
            sb.append("   НЕ НАЙДЕНО\n");
        } else {
            sb.append("   Время: ").append(fmt(offer.getAcceptedAt())).append("\n");
            sb.append("   Версия: ").append(nz(offer.getDocumentVersion())).append("\n");
            sb.append("   IP: ").append(nz(offer.getIpAddress())).append("\n");
            sb.append("   User-Agent: ").append(nz(offer.getUserAgent())).append("\n");
        }
        sb.append("   Текст: ").append(OFFER_URL).append("\n");
        sb.append("   Безопасность платежей: ").append(PAYMENT_SECURITY_URL).append("\n\n");
        sb.append("2. Сделки (").append(deals.size()).append("):\n");
        int n = 0;
        for (Deal d : deals) {
            n++;
            sb.append("   ").append(n).append(") ").append(d.getId())
                    .append(" · ").append(dealTypeRu(d.getDealType()))
                    .append(" · ").append(nz(d.getStatus()))
                    .append(" · ").append(money(d.getTotalAmountRub()))
                    .append(" · папка deals/").append(String.format("%02d", n)).append("_")
                    .append(d.getId().toString().substring(0, 8)).append("/\n");
        }
        sb.append("\nПередайте банку: 00_dossier_report.html + папку deals/ по спорной сделке.\n");
        return sb.toString();
    }

    private String buildOfferConsentFile(User subject, List<UserConsent> consents) {
        StringBuilder sb = new StringBuilder();
        sb.append("Согласия субъекта с юридическими документами\n");
        sb.append("Пользователь: ").append(UserDisplayName.from(subject)).append(" · ").append(subject.getId()).append("\n\n");
        sb.append("Актуальная оферта: ").append(OFFER_URL).append("\n\n");
        for (UserConsent c : consents) {
            sb.append(consentTitle(c.getDocumentType())).append(" (").append(nz(c.getDocumentType())).append(")\n");
            sb.append("  версия: ").append(nz(c.getDocumentVersion())).append("\n");
            sb.append("  принято: ").append(fmt(c.getAcceptedAt())).append(" (МСК)\n");
            sb.append("  IP: ").append(nz(c.getIpAddress())).append("\n");
            sb.append("  User-Agent: ").append(nz(c.getUserAgent())).append("\n\n");
        }
        return sb.toString();
    }

    private void appendListingRows(StringBuilder sb, Deal d) {
        if (d.getRentalListingId() != null) {
            Optional<RentalListing> listing = rentalListingRepository.findById(d.getRentalListingId());
            if (listing.isPresent()) {
                RentalListing r = listing.get();
                row(sb, "Объявление аренды (ID)", r.getId().toString());
                row(sb, "Название объявления", nz(r.getTitle()));
                row(sb, "Описание объявления", truncate(r.getDescription(), 2500));
                row(sb, "Адрес объявления", nz(r.getAddress()));
                row(sb, "Цена периода", money(r.getPricePerPeriod()));
            } else {
                row(sb, "Объявление аренды (ID)", d.getRentalListingId().toString() + " (запись не найдена)");
            }
        }
        if (d.getTaskListingId() != null) {
            Optional<TaskListing> listing = taskListingRepository.findById(d.getTaskListingId());
            if (listing.isPresent()) {
                TaskListing t = listing.get();
                row(sb, "Объявление задания (ID)", t.getId().toString());
                row(sb, "Описание задания", truncate(t.getDescription(), 2500));
                row(sb, "Вознаграждение", money(t.getRewardAmount()));
            } else {
                row(sb, "Объявление задания (ID)", d.getTaskListingId().toString() + " (запись не найдена)");
            }
        }
    }

    private static void appendPartyOfferRows(StringBuilder sb, Deal d,
                                             Map<UUID, User> partyCache,
                                             Map<UUID, UserConsent> partyOfferConsents) {
        Set<UUID> ids = new HashSet<>();
        addParty(ids, d.getTenantId());
        addParty(ids, d.getLandlordId());
        addParty(ids, d.getCustomerId());
        addParty(ids, d.getExecutorId());
        for (UUID pid : ids) {
            UserConsent c = partyOfferConsents.get(pid);
            String who = partyLine(pid, partyCache);
            if (c == null) {
                row(sb, "Оферта: " + who, "согласие не найдено");
            } else {
                row(sb, "Оферта: " + who,
                        "принято " + fmt(c.getAcceptedAt())
                                + " · версия " + nz(c.getDocumentVersion())
                                + " · IP " + nz(c.getIpAddress()));
            }
        }
    }

    private String buildDealTimelineText(Deal d, Map<UUID, User> partyCache,
                                         Map<UUID, UserConsent> partyOfferConsents) {
        List<String[]> rows = new ArrayList<>();
        addTl(rows, d.getStartedAt(), "система", "Сделка создана / начата");
        addTl(rows, d.getBookingFreeUntilAt(), "система", "Конец бесплатного окна брони");
        addTl(rows, d.getBookingExtensionRequestedAt(), "арендатор", "Запрос продления брони");
        addTl(rows, d.getContractSignedTenantAt(), "арендатор", "Подписание договора аренды (ПЭП)");
        addTl(rows, d.getContractSignedLandlordAt(), "арендодатель", "Подписание договора аренды (ПЭП)");
        addTl(rows, d.getTenantReportedHandoverArrivalAt(), "арендатор", "Арендатор на месте передачи");
        addTl(rows, d.getTenantReceiptConfirmedAt(), "арендатор", "Акт: арендатор подтвердил получение");
        addTl(rows, d.getLandlordHandoverConfirmedAt(), "арендодатель", "Акт: арендодатель подтвердил передачу");
        addTl(rows, d.getHandoverInspectionEndsAt(), "система", "Конец окна осмотра при выдаче");
        addTl(rows, d.getReturnRequestedAt(), "арендатор", "Запрошен возврат вещи");
        addTl(rows, d.getExecutorIdentityConfirmedAt(), "исполнитель", "Подтверждение личности заказчика");
        addTl(rows, d.getCustomerIdentityConfirmedAt(), "заказчик", "Подтверждение личности исполнителя");
        addTl(rows, d.getTaskTravelStartedAt(), "система", "Старт окна «время на дорогу»");
        addTl(rows, d.getTaskTravelFreeUntilAt(), "система", "Конец окна «время на дорогу»");
        addTl(rows, d.getTaskTravelExtensionRequestedAt(), "исполнитель", "Запрос продления времени на дорогу");
        addTl(rows, d.getTaskExecutorReportedArrivalAt(), "исполнитель", "Исполнитель сообщил о прибытии");
        addTl(rows, d.getTaskExecutionStartedAt(), "заказчик", "Старт выполнения (после подтверждения прибытия)");
        addTl(rows, d.getDisputeOpenedAt(),
                d.getDisputeOpenedBy() != null ? partyLine(d.getDisputeOpenedBy(), partyCache) : "участник",
                "Открыт спор: " + nz(d.getDisputeReason()));
        addTl(rows, d.getDisputeResolvedAt(), "админ", "Спор решён: " + nz(d.getDisputeResolution())
                + " · " + nz(d.getDisputeResolutionComment()));
        addTl(rows, d.getCompletedAt(), "система", "Сделка завершена, статус " + nz(d.getStatus()));

        Set<UUID> ids = new HashSet<>();
        addParty(ids, d.getTenantId());
        addParty(ids, d.getLandlordId());
        addParty(ids, d.getCustomerId());
        addParty(ids, d.getExecutorId());
        for (UUID pid : ids) {
            UserConsent c = partyOfferConsents.get(pid);
            if (c != null) {
                addTl(rows, c.getAcceptedAt(), partyLine(pid, partyCache),
                        "Согласие с публичной офертой v" + nz(c.getDocumentVersion())
                                + " · IP " + nz(c.getIpAddress()));
            }
        }
        for (AdminAction a : adminActionRepository.findByDealIdOrderByCreatedAtAsc(d.getId())) {
            addTl(rows, a.getCreatedAt(), "админ", a.getAction() + " · " + money(a.getAmountRub())
                    + " · " + nz(a.getReason()));
        }

        rows.sort(Comparator.comparing(r -> Instant.parse(r[0])));
        StringBuilder sb = new StringBuilder();
        sb.append("Таймлайн сделки ").append(d.getId()).append("\n");
        sb.append("Тип: ").append(dealTypeRu(d.getDealType())).append(" · статус: ").append(nz(d.getStatus())).append("\n\n");
        sb.append(String.format("%-22s  %-40s  %s%n", "Время (МСК)", "Кто", "Событие"));
        sb.append("-".repeat(100)).append("\n");
        for (String[] r : rows) {
            Instant at = Instant.parse(r[0]);
            sb.append(String.format("%-22s  %-40s  %s%n", fmt(at), truncate(r[1], 40), r[2]));
        }
        return sb.toString();
    }

    private static void addTl(List<String[]> rows, Instant at, String actor, String event) {
        if (at == null) {
            return;
        }
        rows.add(new String[] { at.toString(), actor, event });
    }

    private String buildDealChatText(Deal d, Map<UUID, User> partyCache) {
        if (d.getChatId() == null) {
            return "Чат не создан (chat_id пуст).\n";
        }
        List<ChatMessage> messages = chatMessageRepository.findByChatIdOrderBySentAtAsc(d.getChatId());
        StringBuilder sb = new StringBuilder();
        sb.append("Переписка по сделке ").append(d.getId()).append("\n");
        sb.append("Chat ID: ").append(d.getChatId()).append("\n");
        sb.append("Сообщений: ").append(messages.size()).append("\n\n");
        for (ChatMessage m : messages) {
            User sender = partyCache.get(m.getSenderId());
            if (sender == null && m.getSenderId() != null) {
                sender = userRepository.findById(m.getSenderId()).orElse(null);
                if (sender != null) {
                    partyCache.put(sender.getId(), sender);
                }
            }
            String name = sender != null ? UserDisplayName.from(sender) : String.valueOf(m.getSenderId());
            sb.append("[").append(fmt(m.getSentAt())).append("] ")
                    .append(nz(m.getSenderRole())).append(" · ").append(name)
                    .append(" (").append(m.getSenderId()).append(")\n");
            sb.append(nz(m.getBody())).append("\n");
            if (m.getMetadataJson() != null && !m.getMetadataJson().isBlank()) {
                sb.append("  meta: ").append(m.getMetadataJson()).append("\n");
            }
            sb.append("\n");
        }
        if (messages.isEmpty()) {
            sb.append("(сообщений нет)\n");
        }
        return sb.toString();
    }

    private String buildDealLedgerText(Deal d) {
        List<WalletLedgerEntry> entries = walletLedgerEntryRepository.findByDealIdOrderByCreatedAtAsc(d.getId());
        StringBuilder sb = new StringBuilder();
        sb.append("Проводки кошелька по сделке ").append(d.getId()).append("\n\n");
        sb.append(String.format("%-22s  %-8s  %-28s  %12s  %s%n",
                "Время (МСК)", "Напр.", "Категория", "Сумма ₽", "Пользователь / заголовок"));
        sb.append("-".repeat(110)).append("\n");
        for (WalletLedgerEntry e : entries) {
            sb.append(String.format("%-22s  %-8s  %-28s  %12s  %s%n",
                    fmt(e.getCreatedAt()),
                    nz(e.getDirection()),
                    nz(e.getCategory()),
                    e.getAmountRub() != null ? e.getAmountRub().toPlainString() : "—",
                    e.getUserId() + " · " + nz(e.getTitle())));
        }
        if (entries.isEmpty()) {
            sb.append("(проводок нет)\n");
        }
        return sb.toString();
    }

    private void copyDealPhotos(ZipOutputStream zos, String folder, Deal d, UUID adminId) throws IOException {
        List<String[]> refs = new ArrayList<>();
        addPhotoUrls(refs, "pickup", d.getPickupPhotoUrls());
        addPhotoUrls(refs, "tenant_handover", d.getTenantHandoverPhotoUrls());
        addPhotoUrls(refs, "inspection", d.getInspectionPhotoUrls());
        addPhotoUrls(refs, "return_tenant", d.getReturnPhotoUrls());
        addPhotoUrls(refs, "return_landlord", d.getLandlordReturnPhotoUrls());
        addPhotoUrls(refs, "task_done", d.getTaskCompletionPhotoUrls());
        addPhotoUrls(refs, "task_mismatch", d.getTaskMismatchCancelMediaUrls());
        for (DepositPenaltyClaim cl : depositPenaltyClaimRepository.findByDealIdOrderByCreatedAtDesc(d.getId())) {
            addPhotoUrls(refs, "deposit_claim", cl.getEvidenceUrls());
        }
        StringBuilder index = new StringBuilder();
        index.append("Фото / акты по сделке ").append(d.getId()).append("\n");
        if (d.getReturnNote() != null && !d.getReturnNote().isBlank()) {
            index.append("Комментарий возврата: ").append(d.getReturnNote()).append("\n");
        }
        index.append("\n");
        int copied = 0;
        int n = 0;
        for (String[] ref : refs) {
            n++;
            index.append(n).append(". [").append(ref[0]).append("] ").append(ref[1]).append("\n");
            if (copied >= MAX_PHOTOS_PER_DEAL) {
                continue;
            }
            String stored = extractUploadName(ref[1]);
            if (stored == null) {
                continue;
            }
            Optional<Path> path = uploadService.resolveForViewer(adminId, stored, true);
            if (path.isEmpty() || !Files.isRegularFile(path.get())) {
                continue;
            }
            copied++;
            String ext = extensionOf(stored);
            String name = folder + String.format("%02d_%s%s", n, safeStatus(ref[0]), ext);
            zos.putNextEntry(new ZipEntry(name));
            try (InputStream in = Files.newInputStream(path.get())) {
                in.transferTo(zos);
            }
            zos.closeEntry();
        }
        putText(zos, folder + "index.txt", index.toString());
    }

    private static void addPhotoUrls(List<String[]> refs, String kind, List<String> urls) {
        if (urls == null) {
            return;
        }
        for (String url : urls) {
            if (url != null && !url.isBlank()) {
                refs.add(new String[] { kind, url });
            }
        }
    }

    private static String extractUploadName(String url) {
        if (url == null) {
            return null;
        }
        int idx = url.indexOf("/uploads/");
        if (idx < 0) {
            return null;
        }
        String name = url.substring(idx + "/uploads/".length());
        int q = name.indexOf('?');
        if (q >= 0) {
            name = name.substring(0, q);
        }
        if (name.contains("..") || name.contains("/")) {
            return null;
        }
        return name.isBlank() ? null : name;
    }

    private static String truncate(String s, int max) {
        if (s == null || s.isBlank()) {
            return "—";
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    private static String identityCell(Instant at, String meaning) {
        if (at == null) {
            return "<span class=\"no\">Нет</span> — " + esc(meaning);
        }
        return "<span class=\"ok\">Да</span> · " + esc(fmt(at))
                + "<div class=\"small\">" + esc(meaning) + "</div>";
    }

    private static String roleInDeal(UUID userId, Deal d) {
        List<String> roles = new ArrayList<>();
        if (userId.equals(d.getTenantId())) {
            roles.add("арендатор");
        }
        if (userId.equals(d.getLandlordId())) {
            roles.add("арендодатель");
        }
        if (userId.equals(d.getCustomerId())) {
            roles.add("заказчик");
        }
        if (userId.equals(d.getExecutorId())) {
            roles.add("исполнитель");
        }
        return roles.isEmpty() ? "—" : String.join(", ", roles);
    }

    private static String partyLine(UUID id, Map<UUID, User> cache) {
        if (id == null) {
            return "—";
        }
        User u = cache.get(id);
        if (u == null) {
            return id.toString();
        }
        return UserDisplayName.from(u)
                + " · тел. " + nz(u.getPhone())
                + " · вериф. " + nz(u.getVerificationStatus())
                + " · ID " + id;
    }

    private static String dealTypeRu(String type) {
        if ("rental".equalsIgnoreCase(type)) {
            return "Аренда";
        }
        if ("task".equalsIgnoreCase(type)) {
            return "Задание";
        }
        return nz(type);
    }

    private static String consentTitle(String type) {
        if (type == null) {
            return "—";
        }
        return switch (type) {
            case DealsService.CONSENT_TASK_IDENTITY_CUSTOMER ->
                    "Подтверждение личности исполнителя заказчиком (задание)";
            case DealsService.CONSENT_TASK_IDENTITY_EXECUTOR ->
                    "Подтверждение личности заказчика исполнителем (задание)";
            case ConsentService.DOC_PD_CONSENT -> "Согласие на обработку ПДн";
            case ConsentService.DOC_PEP -> "Согласие на использование ПЭП";
            case ConsentService.DOC_OFFER -> "Публичная оферта";
            case ConsentService.DOC_PRIVACY -> "Политика ПДн";
            case ConsentService.DOC_MARKETING -> "Согласие на рекламу";
            case ConsentService.DOC_FAMILY_RULES -> "Правила семейного сервиса";
            case ConsentService.DOC_PARENTAL_PD_CONSENT -> "Согласие законного представителя";
            case ConsentService.DOC_RULES -> "Правила объявлений и сделок";
            case "user_agreement" -> "Пользовательское соглашение";
            case "pep_regulation" -> "Регламент использования ПЭП";
            case "payment_security_policy" -> "Политика безопасности платежей";
            case "yookassa_terms" -> "Условия оплаты через платёжного партнёра";
            default -> type;
        };
    }

    private static void row(StringBuilder sb, String k, String v) {
        sb.append("<tr><th>").append(esc(k)).append("</th><td>").append(esc(nz(v))).append("</td></tr>");
    }

    private static void rowHtml(StringBuilder sb, String k, String htmlValue) {
        sb.append("<tr><th>").append(esc(k)).append("</th><td>").append(htmlValue).append("</td></tr>");
    }

    private static String money(java.math.BigDecimal v) {
        return v != null ? v.toPlainString() + " ₽" : "—";
    }

    private static String fmt(Instant at) {
        return at != null ? DT.format(at) : "—";
    }

    private static String nz(String s) {
        return s != null && !s.isBlank() ? s : "—";
    }

    private static String nzBlank(String s) {
        return s != null ? s.trim() : "";
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
