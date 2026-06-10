package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.MascotEquipmentPk;
import com.solvehelp.platform.domain.NadoMarketItem;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserMascotEquipment;
import com.solvehelp.platform.domain.UserMascotProgress;
import com.solvehelp.platform.domain.UserNadoPurchase;
import com.solvehelp.platform.repository.NadoMarketItemRepository;
import com.solvehelp.platform.repository.UserMascotEquipmentRepository;
import com.solvehelp.platform.repository.UserMascotProgressRepository;
import com.solvehelp.platform.repository.UserNadoPurchaseRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class NadoMarketService {

    /** Демо-баланс для теста маркета (детский кабинет). */
    public static final int CHILD_DEMO_NADLIKS = 5000;

    private final NadoMarketItemRepository itemRepository;
    private final UserNadoPurchaseRepository purchaseRepository;
    private final UserMascotEquipmentRepository equipmentRepository;
    private final UserMascotProgressRepository progressRepository;
    private final UserRepository userRepository;

    public boolean canUseChildFeatures(User u) {
        return ChildProfilePolicy.isMinor(u);
    }

    public List<Map<String, Object>> catalog(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null || !ChildProfilePolicy.isMinor(u)) {
            return List.of();
        }
        String mascot = u.getChildMascot() != null ? u.getChildMascot().trim().toLowerCase(Locale.ROOT) : "";
        String g = u.getGender();
        return itemRepository.findAll().stream()
                .filter(it -> itemVisibleForUser(it, g, mascot))
                .sorted(Comparator.comparing(NadoMarketItem::getSortOrder, Comparator.nullsLast(Integer::compareTo)))
                .map(this::itemToMap)
                .toList();
    }

    private static boolean itemVisibleForUser(NadoMarketItem it, String userGender, String userMascot) {
        if (userMascot != null && !userMascot.isBlank()) {
            String im = it.getMascot() != null ? it.getMascot().trim().toLowerCase(Locale.ROOT) : "";
            if (!im.isEmpty()) {
                return userMascot.equals(im);
            }
        }
        if ("any".equalsIgnoreCase(it.getGender())) {
            return true;
        }
        return userGender != null && userGender.equalsIgnoreCase(it.getGender());
    }

    private Map<String, Object> itemToMap(NadoMarketItem it) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", it.getId().toString());
        m.put("code", it.getCode());
        m.put("name", it.getName());
        m.put("slot", it.getSlot());
        m.put("gender", it.getGender());
        m.put("mascot", it.getMascot() != null ? it.getMascot() : "");
        m.put("price_nadliks", it.getPriceNadliks());
        return m;
    }

    /** Для теста покупок: у ребёнка не меньше {@link #CHILD_DEMO_NADLIKS} надликов. */
    @Transactional
    public void ensureChildDemoNadliks(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null || !ChildProfilePolicy.isMinor(u)) {
            return;
        }
        String mascot = u.getChildMascot() != null ? u.getChildMascot().trim().toLowerCase(Locale.ROOT) : "";
        if (mascot.isBlank()) {
            return;
        }
        UserMascotProgress p = getOrCreateProgress(userId, mascot);
        int bal = p.getNadlikBalance() != null ? p.getNadlikBalance() : 0;
        if (bal < CHILD_DEMO_NADLIKS) {
            p.setNadlikBalance(CHILD_DEMO_NADLIKS);
            progressRepository.save(p);
        }
    }

    @Transactional
    public UserMascotProgress getOrCreateProgress(UUID userId, String mascot) {
        String m = mascot != null ? mascot.trim().toLowerCase(Locale.ROOT) : "";
        if (m.isBlank()) {
            return UserMascotProgress.builder()
                    .userId(userId)
                    .mascot("")
                    .nadlikBalance(0)
                    .build();
        }
        return progressRepository.findByUserIdAndMascot(userId, m)
                .orElseGet(() -> progressRepository.save(UserMascotProgress.builder()
                        .userId(userId)
                        .mascot(m)
                        .nadlikBalance(0)
                        .build()));
    }

    /** Начислить надлики текущему герою ребёнка (семейные задания и т.п.). */
    @Transactional
    public void creditNadliksForCurrentMascot(User child, int amount) {
        if (child == null || amount <= 0) {
            return;
        }
        String mascot = child.getChildMascot() != null ? child.getChildMascot().trim().toLowerCase(Locale.ROOT) : "";
        if (mascot.isBlank()) {
            child.setNadlikBalance((child.getNadlikBalance() != null ? child.getNadlikBalance() : 0) + amount);
            userRepository.save(child);
            return;
        }
        UserMascotProgress p = getOrCreateProgress(child.getId(), mascot);
        p.setNadlikBalance((p.getNadlikBalance() != null ? p.getNadlikBalance() : 0) + amount);
        progressRepository.save(p);
    }

    @Transactional(readOnly = true)
    public int nadlikBalanceForCurrentMascot(User u) {
        if (u == null) return 0;
        String mascot = u.getChildMascot() != null ? u.getChildMascot().trim().toLowerCase(Locale.ROOT) : "";
        if (mascot.isBlank()) {
            return u.getNadlikBalance() != null ? u.getNadlikBalance() : 0;
        }
        return progressRepository.findByUserIdAndMascot(u.getId(), mascot)
                .map(p -> p.getNadlikBalance() != null ? p.getNadlikBalance() : 0)
                .orElseGet(() -> u.getNadlikBalance() != null ? u.getNadlikBalance() : 0);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> myState(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        Map<String, Object> out = new LinkedHashMap<>();
        if (u == null) {
            return out;
        }
        boolean minor = ChildProfilePolicy.isMinor(u);
        String mascot = u.getChildMascot() != null ? u.getChildMascot().trim().toLowerCase(Locale.ROOT) : "";
        out.put("child_features_enabled", minor);
        out.put("nadlik_balance", nadlikBalanceForCurrentMascot(u));
        out.put("gender", u.getGender() != null ? u.getGender() : "");
        out.put("child_mascot", u.getChildMascot() != null ? u.getChildMascot() : "");
        out.put("preferred_coin", u.getPreferredCoin() != null ? u.getPreferredCoin() : "nadlik");
        if (!minor) {
            out.put("owned_item_ids", List.of());
            out.put("equipped", Map.of());
            return out;
        }
        Set<UUID> owned = purchaseRepository.findByUserId(userId).stream()
                .filter(p -> {
                    String pm = p.getMascot() != null ? p.getMascot().trim().toLowerCase(Locale.ROOT) : "";
                    if (pm.isBlank()) {
                        // legacy: считаем, что это покупки лисички
                        return "fox".equals(mascot);
                    }
                    return pm.equals(mascot);
                })
                .map(UserNadoPurchase::getItemId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        out.put("owned_item_ids", owned.stream().map(UUID::toString).toList());
        Map<String, Object> equipped = new LinkedHashMap<>();
        String slotPrefix = mascot != null && !mascot.isBlank() ? mascot + ":" : "";
        for (UserMascotEquipment eq : equipmentRepository.findByUserId(userId)) {
            String rawSlot = eq.getSlot() != null ? eq.getSlot().trim().toLowerCase(Locale.ROOT) : "";
            String slotKey = rawSlot;
            if (!slotPrefix.isEmpty()) {
                if (rawSlot.startsWith(slotPrefix)) {
                    slotKey = rawSlot.substring(slotPrefix.length());
                } else if (rawSlot.contains(":")) {
                    // Экипировка другого героя — не показываем в состоянии текущего героя
                    continue;
                } else {
                    // Legacy-строка без префикса: считаем это экипировкой текущего героя
                    slotKey = rawSlot;
                }
            }
            final String slotKeyFinal = slotKey;
            itemRepository.findById(eq.getItemId()).ifPresent(it -> {
                Map<String, Object> slotMap = new LinkedHashMap<>();
                slotMap.put("item_id", it.getId().toString());
                slotMap.put("name", it.getName());
                slotMap.put("slot", it.getSlot());
                slotMap.put("code", it.getCode());
                equipped.put(slotKeyFinal, slotMap);
            });
        }
        out.put("equipped", equipped);
        return out;
    }

    @Transactional
    public Optional<String> purchase(UUID userId, UUID itemId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null || !ChildProfilePolicy.isMinor(u)) {
            return Optional.of("Доступно только детям до 18 лет");
        }
        String mascot = u.getChildMascot() != null ? u.getChildMascot().trim().toLowerCase(Locale.ROOT) : "";
        if (mascot.isBlank()) {
            return Optional.of("Сначала выберите героя в кабинете");
        }
        NadoMarketItem it = itemRepository.findById(itemId).orElse(null);
        if (it == null) {
            return Optional.of("Товар не найден");
        }
        if (!itemVisibleForUser(it, u.getGender(), mascot)) {
            return Optional.of("Этот предмет не для вашего героя");
        }
        if (purchaseRepository.existsByUserIdAndItemIdAndMascot(userId, itemId, mascot)) {
            return Optional.of("Уже куплено");
        }
        int price = it.getPriceNadliks() != null ? it.getPriceNadliks() : 0;
        UserMascotProgress p = getOrCreateProgress(userId, mascot);
        int bal = p.getNadlikBalance() != null ? p.getNadlikBalance() : 0;
        if (bal < price) {
            return Optional.of("Недостаточно надликов");
        }
        p.setNadlikBalance(bal - price);
        progressRepository.save(p);
        purchaseRepository.save(UserNadoPurchase.builder()
                .userId(userId)
                .itemId(itemId)
                .mascot(mascot)
                .build());
        return Optional.empty();
    }

    @Transactional
    public Optional<String> equip(UUID userId, String slot, UUID itemIdOrNull) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null || !ChildProfilePolicy.isMinor(u)) {
            return Optional.of("Доступно только детям до 18 лет");
        }
        if (slot == null || slot.isBlank()) {
            return Optional.of("Укажите слот");
        }
        slot = slot.trim().toLowerCase(Locale.ROOT);
        String mascot = u.getChildMascot() != null ? u.getChildMascot().trim().toLowerCase(Locale.ROOT) : "";
        String storedSlot = (mascot != null && !mascot.isBlank() ? mascot + ":" : "") + slot;
        if (itemIdOrNull == null) {
            // Снимаем именно для текущего героя, плюс чистим legacy-слот без префикса
            MascotEquipmentPk pk = new MascotEquipmentPk(userId, storedSlot);
            if (equipmentRepository.existsById(pk)) equipmentRepository.deleteById(pk);
            MascotEquipmentPk legacyPk = new MascotEquipmentPk(userId, slot);
            if (equipmentRepository.existsById(legacyPk)) equipmentRepository.deleteById(legacyPk);
            return Optional.empty();
        }
        if (mascot == null || mascot.isBlank()) {
            return Optional.of("Сначала выберите героя в кабинете");
        }
        if (!purchaseRepository.existsByUserIdAndItemIdAndMascot(userId, itemIdOrNull, mascot)) {
            return Optional.of("Сначала купите предмет в маркете");
        }
        NadoMarketItem it = itemRepository.findById(itemIdOrNull).orElse(null);
        if (it == null) {
            return Optional.of("Предмет не найден");
        }
        String canonicalSlot = it.getSlot().trim().toLowerCase(Locale.ROOT);
        if (!canonicalSlot.equals(slot)) {
            return Optional.of("Слот не совпадает с типом вещи");
        }
        if (!itemVisibleForUser(it, u.getGender(), mascot)) {
            return Optional.of("Предмет недоступен");
        }
        // Миграция legacy (слот без префикса): при любой экипировке чистим старый ключ
        MascotEquipmentPk legacyPk = new MascotEquipmentPk(userId, canonicalSlot);
        if (equipmentRepository.existsById(legacyPk)) {
            equipmentRepository.deleteById(legacyPk);
        }
        UserMascotEquipment row = UserMascotEquipment.builder()
                .userId(userId)
                .slot((mascot != null && !mascot.isBlank() ? mascot + ":" : "") + canonicalSlot)
                .itemId(itemIdOrNull)
                .build();
        equipmentRepository.save(row);
        return Optional.empty();
    }

    /** Снять экипировку, не подходящую под пол (после смены пола). */
    @Transactional
    public void removeIncompatibleEquipment(UUID userId, String newGender) {
        if (newGender == null) {
            return;
        }
        List<UserMascotEquipment> list = equipmentRepository.findByUserId(userId);
        List<UserMascotEquipment> toRemove = new ArrayList<>();
        for (UserMascotEquipment eq : list) {
            Optional<NadoMarketItem> oit = itemRepository.findById(eq.getItemId());
            if (oit.isPresent() && !itemVisibleForUser(oit.get(), newGender, "")) {
                toRemove.add(eq);
            }
        }
        equipmentRepository.deleteAll(toRemove);
    }
}
