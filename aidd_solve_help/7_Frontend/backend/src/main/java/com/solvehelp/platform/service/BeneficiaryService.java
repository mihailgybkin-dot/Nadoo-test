package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserBeneficiary;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import com.solvehelp.platform.repository.UserBeneficiaryRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class BeneficiaryService {

    private final UserBeneficiaryRepository beneficiaryRepository;
    private final UserRepository userRepository;
    private final SberNominalAccountClient sberClient;

    @Transactional(readOnly = true)
    public Map<String, Object> status(UUID userId) {
        Map<String, Object> m = new HashMap<>();
        Optional<UserBeneficiary> opt = beneficiaryRepository.findById(userId);
        if (opt.isEmpty()) {
            m.put("registered", false);
            m.put("status", "not_registered");
            m.put("can_receive_payouts", false);
            m.put("message", "Укажите ИНН для выплат — ФИО и контакты уже в профиле.");
            return m;
        }
        UserBeneficiary b = opt.get();
        m.put("registered", true);
        m.put("status", b.getStatus());
        m.put("can_receive_payouts", isActivated(b));
        m.put("inn", maskInn(b.getInn()));
        m.put("payout_type", b.getPayoutType() != null ? b.getPayoutType() : "");
        m.put("activated_at", b.getActivatedAt() != null ? b.getActivatedAt().toString() : null);
        if (b.getLastError() != null && !b.getLastError().isBlank()) {
            m.put("last_error", b.getLastError());
        }
        return m;
    }

    @Transactional
    public Optional<Map<String, Object>> register(UUID userId, Map<String, Object> body) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null) {
            return Optional.empty();
        }
        String inn = str(body.get("inn"));
        String lastName = str(body.get("last_name"));
        String firstName = str(body.get("first_name"));
        String middleName = str(body.get("middle_name"));
        String phone = str(body.get("phone"));
        if (lastName.isBlank() && user.getLastName() != null) {
            lastName = user.getLastName().trim();
        }
        if (firstName.isBlank() && user.getFirstName() != null) {
            firstName = user.getFirstName().trim();
        }
        if (phone.isBlank() && user.getPhone() != null) {
            phone = user.getPhone();
        }
        String email = str(body.get("email"));
        if (email.isBlank() && user.getEmail() != null) {
            email = user.getEmail();
        }
        String payoutType = str(body.get("payout_type")).toLowerCase();
        String accountNumber = digits(body.get("account_number"));
        String bankBic = digits(body.get("bank_bic"));
        String bankCorrAccount = digits(body.get("bank_corr_account"));
        String bankName = str(body.get("bank_name"));
        String destination = str(body.get("payout_destination"));
        if (destination.isBlank() && "sbp".equals(payoutType) && phone != null && !phone.isBlank()) {
            destination = phone;
        }
        if (destination.isBlank() && "card".equals(payoutType) && user.getWalletCardLast4() != null) {
            destination = user.getWalletCardLast4();
        }

        if (inn.length() < 10 || inn.length() > 12) {
            return Optional.of(errorMap("invalid_inn", "Укажите корректный ИНН (10 или 12 цифр)."));
        }
        if (lastName.isBlank() || firstName.isBlank()) {
            return Optional.of(errorMap("invalid_name", "В профиле нет ФИО. Заполните имя и фамилию в профиле."));
        }
        if (email.isBlank() || !email.contains("@")) {
            return Optional.of(errorMap("invalid_email", "В профиле нет email. Подтвердите email в верификации."));
        }
        if (beneficiaryRepository.existsByInnAndUserIdNot(inn, userId)) {
            return Optional.of(errorMap("inn_taken", "Этот ИНН уже зарегистрирован у другого пользователя."));
        }

        String benType = inn.length() == 12 ? "INDIVIDUAL" : "IP";
        boolean hasAccount = accountNumber.length() >= 20 && bankBic.length() == 9;
        boolean hasCardOrSbp = ("card".equals(payoutType) || "sbp".equals(payoutType)) && destination.length() >= 4;
        if (!hasAccount && !hasCardOrSbp) {
            return Optional.of(errorMap("invalid_payout",
                    "Укажите СБП (телефон), карту или расчётный счёт."));
        }
        if (hasAccount) {
            if (bankCorrAccount.length() < 20) {
                return Optional.of(errorMap("invalid_corr", "Укажите корреспондентский счёт банка (20 цифр)."));
            }
            if (bankName.isBlank()) {
                return Optional.of(errorMap("invalid_bank_name", "Укажите наименование банка."));
            }
        }
        if (payoutType.isBlank()) {
            payoutType = hasAccount ? "account" : "sbp";
        }

        String sberBenId = userId.toString();
        Map<String, String> profile = new HashMap<>();
        profile.put("lastName", lastName);
        profile.put("firstName", firstName);
        profile.put("middleName", middleName);
        profile.put("phone", phone);
        profile.put("email", email);
        if (hasAccount) {
            profile.put("accountNumber", accountNumber);
            profile.put("bankBic", bankBic);
            profile.put("bankCorrAccount", bankCorrAccount);
            profile.put("bankName", bankName);
        }

        Optional<UserBeneficiary> existing = beneficiaryRepository.findById(userId);
        if (existing.isPresent() && "activated".equals(existing.get().getStatus())) {
            return Optional.of(errorMap("already_active", "Выплаты уже подключены. Для смены реквизитов обратитесь в поддержку."));
        }

        String sberError = null;
        Optional<SberNominalAccountClient.BeneficiaryResult> sberResult = Optional.empty();
        try {
            sberResult = sberClient.createBeneficiary(sberBenId, benType, inn, profile);
            if (sberResult.isEmpty() && sberClient.isConfigured()) {
                sberError = "Банк временно не ответил — сохранили данные, повторим активацию позже.";
            }
        } catch (Exception e) {
            log.warn("Sber createBeneficiary failed for {}: {}", userId, e.getMessage());
            sberError = "Банк временно недоступен — сохранили данные локально.";
        }

        String status = sberResult.map(r -> mapSberStatus(r.status())).orElse("pending");
        Instant now = Instant.now();
        UserBeneficiary b = existing.orElse(UserBeneficiary.builder().userId(userId).createdAt(now).build());
        b.setSberBeneficiaryId(sberBenId);
        b.setStatus(status);
        b.setBeneficiaryType(benType);
        b.setInn(inn);
        b.setLastName(lastName);
        b.setFirstName(firstName);
        b.setMiddleName(middleName);
        b.setPhone(phone);
        b.setEmail(email);
        b.setPayoutType(payoutType);
        b.setAccountNumber(hasAccount ? accountNumber : null);
        b.setBankBic(hasAccount ? bankBic : null);
        b.setBankCorrAccount(hasAccount ? bankCorrAccount : null);
        b.setBankName(hasAccount ? bankName : null);
        b.setPayoutDestination(hasCardOrSbp ? destination : null);
        b.setLastError(sberError);
        b.setUpdatedAt(now);
        if ("activated".equals(status)) {
            b.setActivatedAt(now);
        }
        beneficiaryRepository.save(b);

        if ("pending".equals(status) && sberError == null) {
            refreshActivationStatus(userId);
        }

        Map<String, Object> ok = new HashMap<>();
        ok.put("ok", true);
        ok.put("status", beneficiaryRepository.findById(userId).map(UserBeneficiary::getStatus).orElse(status));
        ok.put("message", "activated".equals(status)
                ? "Данные для выплат сохранены."
                : (sberError != null
                        ? sberError
                        : "Данные сохранены. Активация выплат обычно занимает несколько минут."));
        return Optional.of(ok);
    }

    @Transactional
    public void refreshActivationStatus(UUID userId) {
        beneficiaryRepository.findById(userId).ifPresent(b -> {
            Optional<String> sberStatusOpt;
            try {
                sberStatusOpt = sberClient.getBeneficiaryStatus(b.getSberBeneficiaryId());
            } catch (Exception e) {
                log.warn("Sber getBeneficiaryStatus failed for {}: {}", userId, e.getMessage());
                return;
            }
            sberStatusOpt.ifPresent(sberStatus -> {
                String mapped = mapSberStatus(sberStatus);
                if (!mapped.equals(b.getStatus())) {
                    b.setStatus(mapped);
                    b.setUpdatedAt(Instant.now());
                    if ("activated".equals(mapped)) {
                        b.setActivatedAt(Instant.now());
                    }
                    beneficiaryRepository.save(b);
                }
            });
        });
    }

    @Transactional(readOnly = true)
    public boolean isActivated(UUID userId) {
        return beneficiaryRepository.findById(userId).map(this::isActivated).orElse(false);
    }

    /** Есть сохранённая запись бенефициара (ИНН + реквизиты), даже если банк ещё не активировал. */
    @Transactional(readOnly = true)
    public boolean hasRegistered(UUID userId) {
        return hasCompleteRequisites(userId);
    }

    /**
     * ИНН и реквизиты выплат обязательны для уровня 2.
     * Запись без ИНН или без счёта/карты/СБП не считается полной.
     */
    @Transactional(readOnly = true)
    public boolean hasCompleteRequisites(UUID userId) {
        return beneficiaryRepository.findById(userId).map(b -> {
            String inn = b.getInn() != null ? b.getInn().replaceAll("\\D", "") : "";
            if (inn.length() < 10 || inn.length() > 12) {
                return false;
            }
            boolean hasAccount = b.getAccountNumber() != null && b.getAccountNumber().replaceAll("\\D", "").length() >= 20
                    && b.getBankBic() != null && b.getBankBic().replaceAll("\\D", "").length() == 9;
            String dest = b.getPayoutDestination() != null ? b.getPayoutDestination().trim() : "";
            boolean hasCardOrSbp = dest.length() >= 4
                    && ("card".equalsIgnoreCase(b.getPayoutType()) || "sbp".equalsIgnoreCase(b.getPayoutType()));
            return hasAccount || hasCardOrSbp;
        }).orElse(false);
    }

    private boolean isActivated(UserBeneficiary b) {
        return "activated".equals(b.getStatus());
    }

    @Transactional(readOnly = true)
    public Optional<String> sberBeneficiaryId(UUID userId) {
        return beneficiaryRepository.findById(userId)
                .filter(this::isActivated)
                .map(UserBeneficiary::getSberBeneficiaryId);
    }

    /** Данные бенефициара для payer/payee в confirmstep (customer-схема Сбера). */
    @Transactional(readOnly = true)
    public Optional<Map<String, String>> sberPayerProfile(UUID userId) {
        return beneficiaryRepository.findById(userId).map(b -> {
            Map<String, String> m = new HashMap<>();
            m.put("beneficiaryId", b.getSberBeneficiaryId());
            String personName = ((b.getLastName() != null ? b.getLastName() : "") + " "
                    + (b.getFirstName() != null ? b.getFirstName() : "") + " "
                    + (b.getMiddleName() != null ? b.getMiddleName() : "")).trim();
            m.put("personName", personName);
            m.put("inn", b.getInn());
            if (b.getAccountNumber() != null) {
                m.put("accountNumber", b.getAccountNumber());
                m.put("bankBic", b.getBankBic());
                m.put("bankCorrAccount", b.getBankCorrAccount());
                m.put("bankName", b.getBankName());
            }
            return m;
        });
    }

    private static String mapSberStatus(String sberStatus) {
        if (sberStatus == null) {
            return "pending";
        }
        return switch (sberStatus.toUpperCase()) {
            case "ACTIVATED", "DONE" -> "activated";
            case "ERROR" -> "error";
            default -> "pending";
        };
    }

    private static String str(Object v) {
        return v != null ? v.toString().trim() : "";
    }

    private static String digits(Object v) {
        return str(v).replaceAll("[^0-9]", "");
    }

    private static String maskInn(String inn) {
        if (inn == null || inn.length() < 4) {
            return "****";
        }
        return "*".repeat(inn.length() - 4) + inn.substring(inn.length() - 4);
    }

    private static Map<String, Object> errorMap(String code, String message) {
        Map<String, Object> m = new HashMap<>();
        m.put("error", code);
        m.put("message", message);
        return m;
    }
}
