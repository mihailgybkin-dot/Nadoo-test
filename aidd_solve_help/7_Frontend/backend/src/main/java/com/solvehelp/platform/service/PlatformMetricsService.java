package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.PlatformSetting;
import com.solvehelp.platform.repository.PlatformSettingRepository;
import com.solvehelp.platform.repository.WalletLedgerEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PlatformMetricsService {

    private final PlatformSettingRepository platformSettingRepository;
    private final WalletLedgerEntryRepository walletLedgerEntryRepository;

    public Instant metricsCutoffOrNull() {
        return platformSettingRepository.findById(PlatformSetting.KEY_METRICS_CUTOFF_AT)
                .map(PlatformSetting::getSettingValue)
                .filter(v -> v != null && !v.isBlank())
                .map(v -> {
                    try {
                        return Instant.parse(v.trim());
                    } catch (Exception e) {
                        return null;
                    }
                })
                .orElse(null);
    }

    public BigDecimal grossTurnover() {
        Instant from = metricsCutoffOrNull();
        if (from == null) {
            return nz(walletLedgerEntryRepository.sumGrossTurnover());
        }
        return nz(walletLedgerEntryRepository.sumGrossTurnoverSince(from));
    }

    public BigDecimal platformCommission() {
        Instant from = metricsCutoffOrNull();
        if (from == null) {
            return nz(walletLedgerEntryRepository.sumPlatformCommission());
        }
        return nz(walletLedgerEntryRepository.sumPlatformCommissionSince(from));
    }

    /** Сбрасывает отображаемый оборот/комиссию: cutoff = сейчас. Ledger не трогаем. */
    @Transactional
    public Map<String, Object> resetMetricsCutoff() {
        Instant now = Instant.now();
        PlatformSetting row = platformSettingRepository.findById(PlatformSetting.KEY_METRICS_CUTOFF_AT)
                .orElse(PlatformSetting.builder()
                        .settingKey(PlatformSetting.KEY_METRICS_CUTOFF_AT)
                        .build());
        row.setSettingValue(now.toString());
        row.setUpdatedAt(now);
        platformSettingRepository.save(row);
        Map<String, Object> out = new HashMap<>();
        out.put("ok", true);
        out.put("metrics_cutoff_at", now.toString());
        out.put("total_turnover", 0);
        out.put("total_platform_commission", 0);
        return out;
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }
}
