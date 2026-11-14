package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.NadoMarketItem;
import com.solvehelp.platform.repository.NadoMarketItemRepository;
import com.solvehelp.platform.repository.UserMascotEquipmentRepository;
import com.solvehelp.platform.repository.UserNadoPurchaseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Каталог Nadoo Маркет: скины лисички. */
@Component
@RequiredArgsConstructor
public class NadoMarketCatalogSeeder implements ApplicationRunner {

    public static final String FOX_GLASSES_CODE = "fox_nexus_visor";
    public static final String FOX_MASK_CODE = "fox_neon_mask";
    public static final String FOX_CROWN_CODE = "fox_neural_crown";
    public static final String FOX_WINGS_CODE = "fox_cyber_wings";
    public static final String FOX_HELMET_CODE = "fox_neon_helmet";
    public static final String FOX_SWORD_CODE = "fox_pulse_blade";
    public static final String FOX_BACKPACK_CODE = "fox_circuit_backpack";

    public static final Set<String> FOX_ITEM_CODES = Set.of(
            FOX_GLASSES_CODE,
            FOX_MASK_CODE,
            FOX_CROWN_CODE,
            FOX_WINGS_CODE,
            FOX_HELMET_CODE,
            FOX_SWORD_CODE,
            FOX_BACKPACK_CODE
    );

    public static final String BEAR_MASK_CODE = "bear_neon_mask";
    public static final String BEAR_HELMET_CODE = "bear_aurora_helmet";
    public static final String BEAR_BACKPACK_CODE = "bear_flux_backpack";
    public static final String BEAR_HAMMER_CODE = "bear_neon_warhammer";

    public static final Set<String> BEAR_ITEM_CODES = Set.of(
            BEAR_MASK_CODE,
            BEAR_HELMET_CODE,
            BEAR_BACKPACK_CODE,
            BEAR_HAMMER_CODE
    );

    public static final String EAGLE_GOGGLES_CODE = "eagle_cosmic_visor";
    public static final String EAGLE_HELMET_CODE = "eagle_hawk_helmet";
    public static final String EAGLE_ARMOR_CODE = "eagle_neon_exosuit";
    public static final String EAGLE_HARVESTER_CODE = "eagle_arc_harvester";

    public static final Set<String> EAGLE_ITEM_CODES = Set.of(
            EAGLE_GOGGLES_CODE,
            EAGLE_HELMET_CODE,
            EAGLE_ARMOR_CODE,
            EAGLE_HARVESTER_CODE
    );

    public static final Set<String> ALL_ITEM_CODES = Set.of(
            FOX_GLASSES_CODE,
            FOX_MASK_CODE,
            FOX_CROWN_CODE,
            FOX_WINGS_CODE,
            FOX_HELMET_CODE,
            FOX_SWORD_CODE,
            FOX_BACKPACK_CODE,
            BEAR_MASK_CODE,
            BEAR_HELMET_CODE,
            BEAR_BACKPACK_CODE,
            BEAR_HAMMER_CODE,
            EAGLE_GOGGLES_CODE,
            EAGLE_HELMET_CODE,
            EAGLE_ARMOR_CODE,
            EAGLE_HARVESTER_CODE
    );

    private final NadoMarketItemRepository itemRepository;
    private final UserMascotEquipmentRepository equipmentRepository;
    private final UserNadoPurchaseRepository purchaseRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        pruneCatalogToKnownSkinsOnly();
        ensureFoxGlasses();
        ensureFoxMask();
        ensureFoxCrown();
        ensureFoxWings();
        ensureFoxHelmet();
        ensureFoxSword();
        ensureFoxBackpack();
        ensureBearMask();
        ensureBearHelmet();
        ensureBearBackpack();
        ensureBearHammer();
        ensureEagleGoggles();
        ensureEagleHelmet();
        ensureEagleArmor();
        ensureEagleHarvester();
    }

    private void pruneCatalogToKnownSkinsOnly() {
        List<NadoMarketItem> all = itemRepository.findAll();
        for (NadoMarketItem it : all) {
            String code = it.getCode() != null ? it.getCode().toLowerCase(Locale.ROOT) : "";
            if (ALL_ITEM_CODES.contains(code)) {
                continue;
            }
            UUID id = it.getId();
            equipmentRepository.findAll().stream()
                    .filter(eq -> id.equals(eq.getItemId()))
                    .forEach(equipmentRepository::delete);
            purchaseRepository.findAll().stream()
                    .filter(p -> id.equals(p.getItemId()))
                    .forEach(purchaseRepository::delete);
            itemRepository.delete(it);
        }
    }

    private void ensureFoxGlasses() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333301"),
                FOX_GLASSES_CODE,
                "Очки Nexus",
                "face",
                2000,
                1,
                "fox"
        );
    }

    private void ensureFoxMask() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333302"),
                FOX_MASK_CODE,
                "Маска Pulse",
                "face",
                3500,
                2,
                "fox"
        );
    }

    private void ensureFoxCrown() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333303"),
                FOX_CROWN_CODE,
                "Корона Nexus",
                "head",
                5000,
                3,
                "fox"
        );
    }

    private void ensureFoxWings() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333304"),
                FOX_WINGS_CODE,
                "Крылья Cyber",
                "back",
                6500,
                4,
                "fox"
        );
    }

    private void ensureFoxHelmet() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333305"),
                FOX_HELMET_CODE,
                "Шлем Neon",
                "head",
                4500,
                5,
                "fox"
        );
    }

    private void ensureFoxSword() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333306"),
                FOX_SWORD_CODE,
                "Меч Pulse",
                "accessory",
                5500,
                6,
                "fox"
        );
    }

    private void ensureFoxBackpack() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333307"),
                FOX_BACKPACK_CODE,
                "Рюкзак Circuit",
                "back",
                6000,
                7,
                "fox"
        );
    }

    private void ensureBearMask() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333401"),
                BEAR_MASK_CODE,
                "Маска Pulse (Миша)",
                "face",
                3500,
                101,
                "bear"
        );
    }

    private void ensureBearHelmet() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333402"),
                BEAR_HELMET_CODE,
                "Шлем Aurora (Миша)",
                "head",
                4500,
                102,
                "bear"
        );
    }

    private void ensureBearBackpack() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333403"),
                BEAR_BACKPACK_CODE,
                "Рюкзак Flux (Миша)",
                "back",
                6000,
                103,
                "bear"
        );
    }

    private void ensureBearHammer() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333404"),
                BEAR_HAMMER_CODE,
                "Молот Neon (Миша)",
                "accessory",
                5500,
                104,
                "bear"
        );
    }

    private void ensureEagleGoggles() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333501"),
                EAGLE_GOGGLES_CODE,
                "Визор Cosmic (Орел)",
                "face",
                2500,
                201,
                "eagle"
        );
    }

    private void ensureEagleHelmet() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333502"),
                EAGLE_HELMET_CODE,
                "Шлем Hawk (Орел)",
                "head",
                4500,
                202,
                "eagle"
        );
    }

    private void ensureEagleArmor() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333503"),
                EAGLE_ARMOR_CODE,
                "Экзокостюм Neon (Орел)",
                "body",
                7000,
                203,
                "eagle"
        );
    }

    private void ensureEagleHarvester() {
        upsert(
                UUID.fromString("b3333333-3333-3333-3333-333333333504"),
                EAGLE_HARVESTER_CODE,
                "Жатва Arc (Орел)",
                "accessory",
                6500,
                204,
                "eagle"
        );
    }

    private void upsert(UUID id, String code, String name, String slot, int price, int sortOrder, String mascot) {
        NadoMarketItem existing = itemRepository.findAll().stream()
                .filter(x -> code.equalsIgnoreCase(x.getCode()))
                .findFirst()
                .orElse(null);
        if (existing != null) {
            existing.setName(name);
            existing.setSlot(slot);
            existing.setGender("any");
            existing.setMascot(mascot);
            existing.setPriceNadliks(price);
            existing.setSortOrder(sortOrder);
            itemRepository.save(existing);
            return;
        }
        itemRepository.save(NadoMarketItem.builder()
                .id(id)
                .code(code)
                .name(name)
                .slot(slot)
                .gender("any")
                .mascot(mascot)
                .priceNadliks(price)
                .sortOrder(sortOrder)
                .build());
    }
}
