package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.AppNotification;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.AppNotificationRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationService {

    private final AppNotificationRepository appNotificationRepository;
    private final UserRepository userRepository;

    private static String displayName(User u) {
        if (u == null) return "Пользователь";
        String fn = u.getFirstName() != null ? u.getFirstName().trim() : "";
        String ln = u.getLastName() != null ? u.getLastName().trim() : "";
        String both = (fn + " " + ln).trim();
        if (!both.isEmpty()) return both;
        if (u.getPhone() != null && !u.getPhone().isBlank()) return u.getPhone();
        return "Пользователь";
    }

    @Transactional
    public AppNotification notifyTaskResponded(UUID customerId, UUID taskListingId, UUID responderId, UUID chatId) {
        User responder = userRepository.findById(responderId).orElse(null);
        String name = displayName(responder);
        String payload = String.format(
                "{\"task_listing_id\":\"%s\",\"chat_id\":\"%s\",\"responder_id\":\"%s\"}",
                taskListingId, chatId, responderId);
        AppNotification n = AppNotification.builder()
                .userId(customerId)
                .type("task_response")
                .title("Новый отклик на задание")
                .body(name + " откликнулся на ваше объявление")
                .payloadJson(payload)
                .build();
        return appNotificationRepository.save(n);
    }

    /** Исполнитель отозвал отклик до выбора заказчиком. */
    @Transactional
    public void notifyTaskResponseWithdrawn(UUID customerId, UUID taskListingId, UUID responderId) {
        User responder = userRepository.findById(responderId).orElse(null);
        String name = displayName(responder);
        String payload = String.format("{\"task_listing_id\":\"%s\",\"responder_id\":\"%s\"}", taskListingId, responderId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(customerId)
                .type("task_response_withdrawn")
                .title("Отклик отозван")
                .body(name + " отказался от участия в задании до вашего выбора")
                .payloadJson(payload)
                .build());
    }

    @Transactional
    public void notifyTaskExecutorAutoAssigned(UUID customerId, UUID executorId, UUID taskListingId, UUID dealId) {
        String payload = String.format("{\"deal_id\":\"%s\",\"task_listing_id\":\"%s\"}", dealId, taskListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(executorId)
                .type("task_auto_assigned")
                .title("Вы назначены исполнителем")
                .body("Заказчик не выбрал исполнителя за 30 минут — задание закреплено за вами как за первым откликнувшимся. Откройте карточку задания: этап «время на дорогу» уже запущен.")
                .payloadJson(payload)
                .build());
        appNotificationRepository.save(AppNotification.builder()
                .userId(customerId)
                .type("task_auto_assigned")
                .title("Исполнитель назначен автоматически")
                .body("Истёк срок выбора — первый откликнувшийся назначен исполнителем; для него запущено окно «время на дорогу».")
                .payloadJson(payload)
                .build());
    }

    /**
     * Собеседник написал в чат — уведомление второй стороне (не отправителю).
     */
    @Transactional
    public AppNotification notifyNewChatMessage(UUID recipientId, UUID chatId, String senderName, String messageBody) {
        String preview = messageBody != null ? messageBody.trim() : "";
        if (preview.length() > 120) {
            preview = preview.substring(0, 117) + "...";
        }
        String payload = String.format("{\"chat_id\":\"%s\"}", chatId);
        String name = senderName != null && !senderName.isBlank() ? senderName : "Собеседник";
        String body = preview.isEmpty() ? name + " прислал сообщение" : name + ": " + preview;
        AppNotification n = AppNotification.builder()
                .userId(recipientId)
                .type("chat_message")
                .title("Новое сообщение в чате")
                .body(body)
                .payloadJson(payload)
                .build();
        return appNotificationRepository.save(n);
    }

    /** Исполнитель отменил задание после назначения — заказчику: объявление снова в ленте. */
    @Transactional
    public void notifyTaskExecutorCancelled(UUID customerId, UUID taskListingId, UUID dealId, UUID executorId) {
        User executor = userRepository.findById(executorId).orElse(null);
        String name = displayName(executor);
        String payload = String.format(
                "{\"deal_id\":\"%s\",\"task_listing_id\":\"%s\",\"executor_id\":\"%s\"}",
                dealId, taskListingId, executorId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(customerId)
                .type("task_executor_cancelled")
                .title("Исполнитель отказался от задания")
                .body(name + " отменил(а) сделку. Объявление снова опубликовано — можно выбрать другого исполнителя.")
                .payloadJson(payload)
                .build());
    }

    /**
     * Исполнитель отметил задание выполненным — уведомление заказчику (подтвердить приёмку в сделке).
     */
    @Transactional
    public AppNotification notifyTaskMarkedDoneByExecutor(UUID customerId, UUID dealId, UUID taskListingId, UUID executorId) {
        User executor = userRepository.findById(executorId).orElse(null);
        String name = displayName(executor);
        String payload = String.format(
                "{\"deal_id\":\"%s\",\"task_listing_id\":\"%s\"}",
                dealId, taskListingId);
        AppNotification n = AppNotification.builder()
                .userId(customerId)
                .type("task_marked_done")
                .title("Исполнитель отметил задание выполненным")
                .body(name + " сообщил(а), что работа выполнена. Подтвердите приёмку в разделе сделки.")
                .payloadJson(payload)
                .build();
        return appNotificationRepository.save(n);
    }

    /**
     * Заказчик подтвердил выполнение — исполнитель получает уведомление о зачислении вознаграждения (MVP: без реального счёта).
     */
    @Transactional
    public AppNotification notifyTaskPayoutReleased(UUID executorId, UUID dealId, UUID taskListingId, BigDecimal rewardRub) {
        String amt = rewardRub != null ? rewardRub.stripTrailingZeros().toPlainString() : "0";
        String payload = String.format("{\"deal_id\":\"%s\",\"task_listing_id\":\"%s\"}", dealId, taskListingId);
        AppNotification n = AppNotification.builder()
                .userId(executorId)
                .type("task_payout_released")
                .title("Вознаграждение по заданию")
                .body("Заказчик подтвердил выполнение. Сумма " + amt + " ₽ зачислена исполнителю (депозит разблокирован).")
                .payloadJson(payload)
                .build();
        return appNotificationRepository.save(n);
    }

    /** Заказчик выбрал исполнителя по заданию. */
    @Transactional
    public void notifyTaskExecutorSelected(UUID executorId, UUID customerId, UUID taskListingId, UUID dealId) {
        User customer = userRepository.findById(customerId).orElse(null);
        String name = displayName(customer);
        String payload = String.format("{\"deal_id\":\"%s\",\"task_listing_id\":\"%s\"}", dealId, taskListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(executorId)
                .type("task_executor_selected")
                .title("Вас выбрали исполнителем")
                .body(name + " назначил(а) вас на задание. Откройте карточку — скоро начнётся этап «время на дорогу».")
                .payloadJson(payload)
                .build());
    }

    /** Исполнитель просит увеличить время на дорогу. */
    @Transactional
    public void notifyTaskTravelExtensionRequested(UUID customerId, UUID executorId, UUID dealId, UUID taskListingId) {
        User executor = userRepository.findById(executorId).orElse(null);
        String name = displayName(executor);
        String payload = String.format("{\"deal_id\":\"%s\",\"task_listing_id\":\"%s\"}", dealId, taskListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(customerId)
                .type("task_travel_extension_requested")
                .title("Запрос продления времени на дорогу")
                .body(name + " просит увеличить время на дорогу к вам. Выберите, на сколько минут продлить (до 180 минут суммарно).")
                .payloadJson(payload)
                .build());
    }

    /** Заказчик продлил время на дорогу. */
    @Transactional
    public void notifyTaskTravelExtensionGranted(UUID executorId, UUID customerId, UUID dealId, UUID taskListingId, int minutesAdded) {
        User customer = userRepository.findById(customerId).orElse(null);
        String name = displayName(customer);
        String payload = String.format("{\"deal_id\":\"%s\",\"task_listing_id\":\"%s\"}", dealId, taskListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(executorId)
                .type("task_travel_extension_granted")
                .title("Время на дорогу продлено")
                .body(name + " увеличил(а) время на дорогу на " + minutesAdded + " мин.")
                .payloadJson(payload)
                .build());
    }

    /** Исполнитель сообщил о прибытии к заказчику. */
    @Transactional
    public void notifyTaskExecutorArrivalReported(UUID customerId, UUID executorId, UUID dealId, UUID taskListingId) {
        User executor = userRepository.findById(executorId).orElse(null);
        String name = displayName(executor);
        String payload = String.format("{\"deal_id\":\"%s\",\"task_listing_id\":\"%s\"}", dealId, taskListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(customerId)
                .type("task_executor_arrival")
                .title("Исполнитель прибыл")
                .body(name + " сообщил(а), что прибыл(а) к вам. Подтвердите прибытие в карточке задания.")
                .payloadJson(payload)
                .build());
    }

    /** Заказчик подтвердил прибытие исполнителя. */
    @Transactional
    public void notifyTaskCustomerConfirmedArrival(UUID executorId, UUID customerId, UUID dealId, UUID taskListingId) {
        User customer = userRepository.findById(customerId).orElse(null);
        String name = displayName(customer);
        String payload = String.format("{\"deal_id\":\"%s\",\"task_listing_id\":\"%s\"}", dealId, taskListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(executorId)
                .type("task_customer_confirmed_arrival")
                .title("Прибытие подтверждено")
                .body(name + " подтвердил(а) ваше прибытие. Можно приступать к выполнению задания.")
                .payloadJson(payload)
                .build());
    }

    @Transactional
    public Optional<AppNotification> markRead(UUID notificationId, UUID userId) {
        return appNotificationRepository.findById(notificationId)
                .filter(n -> userId.equals(n.getUserId()))
                .map(n -> {
                    n.setReadAt(Instant.now());
                    return appNotificationRepository.save(n);
                });
    }

    /** Пометить все уведомления пользователя прочитанными. */
    @Transactional
    public int markAllRead(UUID userId) {
        return appNotificationRepository.markAllReadForUser(userId, Instant.now());
    }

    /** Бронь аренды: уведомление арендатору и арендодателю. */
    @Transactional
    public void notifyRentalBooked(UUID tenantId, UUID landlordId, UUID dealId, UUID rentalListingId, String listingTitle) {
        String title = listingTitle != null && !listingTitle.isBlank() ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(tenantId)
                .type("rental_booked")
                .title("Бронь оформлена")
                .body("Заморожены средства под аренду: " + title)
                .payloadJson(payload)
                .build());
        appNotificationRepository.save(AppNotification.builder()
                .userId(landlordId)
                .type("rental_booked")
                .title("Новая бронь")
                .body("Арендатор забронировал: " + title)
                .payloadJson(payload)
                .build());
    }

    /** Сделка аренды отменена: самовывоз (арендатор) или доставка (арендодатель). */
    @Transactional
    public void notifyRentalDealCancelled(UUID tenantId, UUID landlordId, UUID dealId, UUID rentalListingId,
                                        boolean pickupFlow, String listingTitle) {
        String title = listingTitle != null && !listingTitle.isBlank() ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        if (pickupFlow) {
            appNotificationRepository.save(AppNotification.builder()
                    .userId(tenantId)
                    .type("rental_cancelled")
                    .title("Сделка отменена")
                    .body("Самовывоз: заморозка возвращена на баланс. " + title)
                    .payloadJson(payload)
                    .build());
            if (landlordId != null) {
                appNotificationRepository.save(AppNotification.builder()
                        .userId(landlordId)
                        .type("rental_cancelled")
                        .title("Сделка отменена арендатором")
                        .body("Самовывоз: арендатор отменил бронь в первый час. Проверьте кошелёк при удержании. " + title)
                        .payloadJson(payload)
                        .build());
            }
        } else {
            appNotificationRepository.save(AppNotification.builder()
                    .userId(tenantId)
                    .type("rental_cancelled")
                    .title("Сделка отменена")
                    .body("Арендодатель отменил доставку. Замороженные средства возвращены на баланс. " + title)
                    .payloadJson(payload)
                    .build());
            if (landlordId != null) {
                appNotificationRepository.save(AppNotification.builder()
                        .userId(landlordId)
                        .type("rental_cancelled")
                        .title("Вы отменили сделку")
                        .body("Доставка отменена. Арендатору возвращена заморозка. " + title)
                        .payloadJson(payload)
                        .build());
            }
        }
    }

    /** Бесплатная бронь истекла без передачи вещи — сделка автоотменена, заморозка возвращена арендатору. */
    @Transactional
    public void notifyRentalBookingExpired(UUID tenantId, UUID landlordId, UUID dealId, UUID rentalListingId,
                                           String listingTitle) {
        String title = listingTitle != null && !listingTitle.isBlank() ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(tenantId)
                .type("rental_booking_expired")
                .title("Бронь отменена автоматически")
                .body("Время брони истекло, вещь не была передана. Заморозка возвращена на баланс. " + title)
                .payloadJson(payload)
                .build());
        if (landlordId != null) {
            appNotificationRepository.save(AppNotification.builder()
                    .userId(landlordId)
                    .type("rental_booking_expired")
                    .title("Бронь отменена автоматически")
                    .body("Время брони истекло без передачи вещи. Объявление снова доступно. " + title)
                    .payloadJson(payload)
                    .build());
        }
    }

    /** Открыт спор по сделке: средства заморожены до решения администратора. */
    @Transactional
    public void notifyDisputeOpened(UUID initiatorId, UUID respondentId, UUID dealId, String dealTitle) {
        String title = dealTitle != null && !dealTitle.isBlank() ? dealTitle : "Сделка";
        String payload = String.format("{\"deal_id\":\"%s\"}", dealId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(initiatorId)
                .type("deal_dispute_opened")
                .title("Спор открыт")
                .body("Средства по сделке заморожены до решения администратора. " + title)
                .payloadJson(payload)
                .build());
        if (respondentId != null) {
            appNotificationRepository.save(AppNotification.builder()
                    .userId(respondentId)
                    .type("deal_dispute_opened")
                    .title("По сделке открыт спор")
                    .body("Вторая сторона открыла спор. Средства заморожены до решения администратора. " + title)
                    .payloadJson(payload)
                    .build());
        }
    }

    /** Спор решён администратором. */
    @Transactional
    public void notifyDisputeResolved(UUID userId, UUID dealId, String resolutionText) {
        if (userId == null) {
            return;
        }
        String payload = String.format("{\"deal_id\":\"%s\"}", dealId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(userId)
                .type("deal_dispute_resolved")
                .title("Спор по сделке решён")
                .body(resolutionText != null ? resolutionText : "Администратор принял решение по спору.")
                .payloadJson(payload)
                .build());
    }

    /** Первый период и/или доставка перечислены арендодателю (доставка — только после передачи вещи арендатору). */
    @Transactional
    public void notifyRentalFirstPayout(UUID tenantId, UUID landlordId, UUID dealId, UUID rentalListingId,
                                        BigDecimal rentRub, BigDecimal deliveryRub, String listingTitle) {
        String t = listingTitle != null ? listingTitle : "Объявление";
        String rentStr = rentRub != null ? rentRub.stripTrailingZeros().toPlainString() : "0";
        String delStr = deliveryRub != null ? deliveryRub.stripTrailingZeros().toPlainString() : "0";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        boolean delZero = deliveryRub == null || deliveryRub.compareTo(BigDecimal.ZERO) <= 0;
        String bodyTenant;
        String bodyLandlord;
        if (delZero && rentRub != null && rentRub.compareTo(BigDecimal.ZERO) > 0) {
            bodyTenant = String.format(
                    "С заморозки списана аренда за период %s ₽ (%s). Доставка спишется после получения вещи. Проверьте кошелёк.",
                    rentStr, t);
            bodyLandlord = String.format(
                    "Зачислено: аренда %s ₽ — %s. Доставка — после того как арендатор получит вещь.",
                    rentStr, t);
        } else {
            bodyTenant = String.format("С заморозки списано: аренда %s ₽, доставка %s ₽ (%s). Проверьте кошелёк.", rentStr, delStr, t);
            bodyLandlord = String.format("Зачислено: аренда %s ₽, доставка %s ₽ — %s", rentStr, delStr, t);
        }
        appNotificationRepository.save(AppNotification.builder()
                .userId(tenantId)
                .type("rental_payout")
                .title("Оплата передачи арендодателю")
                .body(bodyTenant)
                .payloadJson(payload)
                .build());
        appNotificationRepository.save(AppNotification.builder()
                .userId(landlordId)
                .type("rental_payout")
                .title("Доход по аренде")
                .body(bodyLandlord)
                .payloadJson(payload)
                .build());
    }

    /** Только доставка (первый период аренды уже списан ранее). */
    @Transactional
    public void notifyRentalDeliveryPayout(UUID tenantId, UUID landlordId, UUID dealId, UUID rentalListingId,
                                           BigDecimal deliveryRub, String listingTitle) {
        String t = listingTitle != null ? listingTitle : "Объявление";
        String delStr = deliveryRub != null ? deliveryRub.stripTrailingZeros().toPlainString() : "0";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(tenantId)
                .type("rental_payout")
                .title("Оплата доставки арендодателю")
                .body(String.format("С заморозки списана доставка %s ₽ (%s). Проверьте кошелёк.", delStr, t))
                .payloadJson(payload)
                .build());
        appNotificationRepository.save(AppNotification.builder()
                .userId(landlordId)
                .type("rental_payout")
                .title("Доход: доставка")
                .body(String.format("Зачислено за доставку: %s ₽ — %s", delStr, t))
                .payloadJson(payload)
                .build());
    }

    /** Автопродление аренды (следующий час / сутки). */
    @Transactional
    public void notifyRentalRenewalCharged(UUID tenantId, UUID landlordId, UUID dealId, UUID rentalListingId,
                                           BigDecimal amountRub, String periodLabel, String listingTitle) {
        String amt = amountRub != null ? amountRub.stripTrailingZeros().toPlainString() : "0";
        String t = listingTitle != null ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(tenantId)
                .type("rental_renewal")
                .title("Списано продление аренды")
                .body(String.format("С баланса списано %s ₽ (%s) — %s", amt, periodLabel, t))
                .payloadJson(payload)
                .build());
        appNotificationRepository.save(AppNotification.builder()
                .userId(landlordId)
                .type("rental_renewal")
                .title("Продление аренды")
                .body(String.format("Зачислено %s ₽ за %s — %s", amt, periodLabel, t))
                .payloadJson(payload)
                .build());
    }

    /** Арендатор попросил увеличить время бесплатной брони. */
    @Transactional
    public void notifyBookingExtensionRequested(UUID tenantId, UUID landlordId, UUID dealId, UUID rentalListingId, String listingTitle) {
        if (landlordId == null) return;
        User tenant = userRepository.findById(tenantId).orElse(null);
        String name = displayName(tenant);
        String title = listingTitle != null && !listingTitle.isBlank() ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(landlordId)
                .type("rental_booking_extension_requested")
                .title("Запрос продления времени на прибытие")
                .body(name + " просит увеличить время на дорогу до места передачи: " + title)
                .payloadJson(payload)
                .build());
    }

    /** Арендатор на месте передачи — арендодатель может подтвердить передачу. */
    @Transactional
    public void notifyTenantReportedHandoverArrival(UUID landlordId, UUID dealId, UUID rentalListingId, String listingTitle) {
        if (landlordId == null) return;
        String title = listingTitle != null && !listingTitle.isBlank() ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(landlordId)
                .type("rental_tenant_handover_arrival")
                .title("Арендатор на месте")
                .body("Арендатор на месте передачи. Можно подтвердить передачу вещи: " + title)
                .payloadJson(payload)
                .build());
    }

    /** Арендодатель продлил бесплатную бронь. */
    @Transactional
    public void notifyBookingExtensionGranted(UUID tenantId, UUID landlordId, UUID dealId, UUID rentalListingId, int minutesAdded, String listingTitle) {
        if (tenantId == null) return;
        User landlord = landlordId != null ? userRepository.findById(landlordId).orElse(null) : null;
        String name = displayName(landlord);
        String title = listingTitle != null && !listingTitle.isBlank() ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(tenantId)
                .type("rental_booking_extension_granted")
                .title("Бронь продлена")
                .body(name + " продлил(а) бесплатную бронь на " + minutesAdded + " мин: " + title)
                .payloadJson(payload)
                .build());
    }

    @Transactional
    public void notifyRentalRenewalFailed(UUID tenantId, UUID landlordId, UUID dealId, UUID rentalListingId,
                                          BigDecimal requiredRub, String listingTitle) {
        String amt = requiredRub != null ? requiredRub.stripTrailingZeros().toPlainString() : "0";
        String t = listingTitle != null ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(tenantId)
                .type("rental_renewal_failed")
                .title("Недостаточно средств для продления")
                .body(String.format("Нужно %s ₽ за следующий период (%s). Пополните баланс.", amt, t))
                .payloadJson(payload)
                .build());
        appNotificationRepository.save(AppNotification.builder()
                .userId(landlordId)
                .type("rental_renewal_failed")
                .title("Продление аренды не списано")
                .body(String.format("У арендатора не хватило средств (%s ₽) для продления по «%s».", amt, t))
                .payloadJson(payload)
                .build());
    }

    @Transactional
    public void notifyRentalPickupPhotos(UUID tenantId, UUID dealId, UUID rentalListingId, String listingTitle) {
        String t = listingTitle != null ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(tenantId)
                .type("rental_handover")
                .title("Фото при передаче")
                .body("Арендодатель добавил фото при передаче вещи: " + t)
                .payloadJson(payload)
                .build());
    }

    @Transactional
    public void notifyRentalInspectionPhotos(UUID landlordId, UUID dealId, UUID rentalListingId, String listingTitle) {
        String t = listingTitle != null ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(landlordId)
                .type("rental_handover")
                .title("Фото повреждений при получении")
                .body("Арендатор прикрепил фото дефектов при осмотре: " + t)
                .payloadJson(payload)
                .build());
    }

    @Transactional
    public void notifyRentalReturnRequested(UUID landlordId, UUID dealId, UUID rentalListingId, String listingTitle) {
        String t = listingTitle != null ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(landlordId)
                .type("rental_return")
                .title("Запрос на возврат вещи")
                .body("Арендатор завершил аренду и подписал акт возврата. Примите вещь и подтвердите передачу: " + t)
                .payloadJson(payload)
                .build());
    }

    @Transactional
    public void notifyRentalReturnAccepted(UUID tenantId, UUID dealId, UUID rentalListingId, String listingTitle) {
        String t = listingTitle != null ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(tenantId)
                .type("rental_return_done")
                .title("Возврат принят")
                .body("Арендодатель подтвердил передачу и подписал акт. Аренда завершена, залог возвращается на баланс — " + t)
                .payloadJson(payload)
                .build());
    }

    /** Арендатор подтвердил получение вещи — уведомление арендодателю. */
    @Transactional
    public void notifyTenantConfirmedReceipt(UUID landlordId, UUID dealId, UUID rentalListingId, String listingTitle) {
        String t = listingTitle != null ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(landlordId)
                .type("rental_receipt")
                .title("Арендатор получил вещь")
                .body("Арендатор подтвердил получение — " + t)
                .payloadJson(payload)
                .build());
    }

    @Transactional
    public void notifyLandlordHandoverConfirmed(UUID tenantId, UUID dealId, UUID rentalListingId, String listingTitle) {
        String t = listingTitle != null ? listingTitle : "Объявление";
        String payload = String.format("{\"deal_id\":\"%s\",\"rental_listing_id\":\"%s\"}", dealId, rentalListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(tenantId)
                .type("rental_handover")
                .title("Передача подтверждена")
                .body("Арендодатель подтвердил передачу вещи. Подтвердите получение в сделке — " + t)
                .payloadJson(payload)
                .build());
    }

    /** Родитель создал семейное задание — уведомление ребёнку. */
    @Transactional
    public void notifyFamilyChildNewTask(UUID childId, UUID parentId, UUID taskId, String descriptionPreview) {
        User parent = userRepository.findById(parentId).orElse(null);
        String name = displayName(parent);
        String preview = descriptionPreview != null ? descriptionPreview.trim().replace("\n", " ") : "";
        if (preview.length() > 100) {
            preview = preview.substring(0, 97) + "...";
        }
        String body = preview.isEmpty()
                ? name + " назначил вам новое задание"
                : name + ": " + preview;
        String payload = String.format("{\"child_task_id\":\"%s\"}", taskId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(childId)
                .type("family_child_task")
                .title("Новое задание от родителя")
                .body(body)
                .payloadJson(payload)
                .build());
    }

    /** Ребёнок ответил по семейному заданию — уведомление родителю. */
    @Transactional
    public void notifyFamilyParentTaskResponse(UUID parentId, UUID taskId) {
        String payload = String.format("{\"child_task_id\":\"%s\"}", taskId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(parentId)
                .type("family_child_task_response")
                .title("Ответ по семейному заданию")
                .body("Ребёнок отметил выполнение — проверьте и подтвердите в семейном кабинете.")
                .payloadJson(payload)
                .build());
    }

    /** Родитель подтвердил выполнение — уведомление ребёнку о зачислении. */
    @Transactional
    public void notifyFamilyChildTaskConfirmed(UUID childId, UUID taskId, BigDecimal rewardRub) {
        String amt = rewardRub != null ? rewardRub.stripTrailingZeros().toPlainString() : "0";
        String payload = String.format("{\"child_task_id\":\"%s\"}", taskId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(childId)
                .type("family_child_task_confirmed")
                .title("Задание подтверждено")
                .body("Родитель подтвердил выполнение. " + amt + " ₽ зачислено на баланс.")
                .payloadJson(payload)
                .build());
    }

    /** Ребёнок запросил отклик на стороннее задание — родителю на подтверждение. */
    @Transactional
    public void notifyParentChildExternalTaskRequest(UUID parentId, UUID childId, UUID taskListingId, UUID requestId) {
        String payload = String.format(
                "{\"child_external_task_request_id\":\"%s\",\"task_listing_id\":\"%s\",\"child_user_id\":\"%s\"}",
                requestId, taskListingId, childId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(parentId)
                .type("child_external_task_request")
                .title("Согласие на задание ребёнка")
                .body("Ребёнок просит разрешение откликнуться на задание с площадки. Откройте семейный кабинет и подтвердите или отклоните.")
                .payloadJson(payload)
                .build());
    }

    @Transactional
    public void notifyChildExternalTaskResolved(UUID childId, UUID taskListingId, boolean approved) {
        String payload = String.format("{\"task_listing_id\":\"%s\"}", taskListingId);
        appNotificationRepository.save(AppNotification.builder()
                .userId(childId)
                .type(approved ? "child_external_task_approved" : "child_external_task_rejected")
                .title(approved ? "Родитель согласовал отклик" : "Отклик не согласован")
                .body(approved
                        ? "Можно открыть задание и продолжить в приложении."
                        : "Родитель не дал согласие на это задание.")
                .payloadJson(payload)
                .build());
    }
}
