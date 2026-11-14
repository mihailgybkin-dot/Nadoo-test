package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.domain.Deal;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class AdminDealMapper {

    private AdminDealMapper() {}

    public static Map<String, Object> toSummary(Deal d) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", d.getId().toString());
        m.put("deal_type", d.getDealType());
        m.put("status", d.getStatus());
        m.put("total_amount", d.getTotalAmountRub() != null ? d.getTotalAmountRub().toPlainString() : "0");
        m.put("started_at", d.getStartedAt() != null ? d.getStartedAt().toString() : "");
        m.put("tenant_id", d.getTenantId() != null ? d.getTenantId().toString() : "");
        m.put("landlord_id", d.getLandlordId() != null ? d.getLandlordId().toString() : "");
        m.put("customer_id", d.getCustomerId() != null ? d.getCustomerId().toString() : "");
        m.put("executor_id", d.getExecutorId() != null ? d.getExecutorId().toString() : "");
        return m;
    }

    public static Map<String, Object> toDetail(Deal d) {
        Map<String, Object> m = toSummary(d);
        m.put("rental_listing_id", d.getRentalListingId() != null ? d.getRentalListingId().toString() : "");
        m.put("task_listing_id", d.getTaskListingId() != null ? d.getTaskListingId().toString() : "");
        m.put("escrow_deposit_rub", d.getEscrowDepositRub() != null ? d.getEscrowDepositRub().toPlainString() : "0");
        m.put("escrow_first_period_rub", d.getEscrowFirstPeriodRub() != null ? d.getEscrowFirstPeriodRub().toPlainString() : "0");
        m.put("delivery_choice", d.getDeliveryChoice() != null ? d.getDeliveryChoice() : "");
        m.put("delivery_fee_rub", d.getDeliveryFeeRub() != null ? d.getDeliveryFeeRub().toPlainString() : "0");
        m.put("first_period_paid_to_landlord", d.isFirstPeriodPaidToLandlord());
        m.put("completed_at", d.getCompletedAt() != null ? d.getCompletedAt().toString() : "");
        m.put("delivery_fee_paid_to_landlord", d.isDeliveryFeePaidToLandlord());
        m.put("dispute_opened_at", d.getDisputeOpenedAt() != null ? d.getDisputeOpenedAt().toString() : "");
        m.put("dispute_opened_by", d.getDisputeOpenedBy() != null ? d.getDisputeOpenedBy().toString() : "");
        m.put("dispute_reason", d.getDisputeReason() != null ? d.getDisputeReason() : "");
        m.put("status_before_dispute", d.getStatusBeforeDispute() != null ? d.getStatusBeforeDispute() : "");
        m.put("dispute_resolved_at", d.getDisputeResolvedAt() != null ? d.getDisputeResolvedAt().toString() : "");
        m.put("dispute_resolution", d.getDisputeResolution() != null ? d.getDisputeResolution() : "");
        m.put("dispute_resolution_comment", d.getDisputeResolutionComment() != null ? d.getDisputeResolutionComment() : "");
        m.put("payment_rail", d.getPaymentRail() != null ? d.getPaymentRail() : "");
        m.put("deposit_method", d.getDepositMethod() != null ? d.getDepositMethod() : "");
        m.put("rent_payment_id", d.getRentPaymentId() != null ? d.getRentPaymentId() : "");
        m.put("rent_payment_status", d.getRentPaymentStatus() != null ? d.getRentPaymentStatus() : "");
        m.put("deposit_hold_payment_id", d.getDepositHoldPaymentId() != null ? d.getDepositHoldPaymentId() : "");
        m.put("deposit_hold_status", d.getDepositHoldStatus() != null ? d.getDepositHoldStatus() : "");
        m.put("deposit_hold_fee_payment_id",
                d.getDepositHoldFeePaymentId() != null ? d.getDepositHoldFeePaymentId() : "");
        m.put("deposit_hold_fee_status", d.getDepositHoldFeeStatus() != null ? d.getDepositHoldFeeStatus() : "");
        m.put("guest_fee_rub", d.getGuestFeeRub() != null ? d.getGuestFeeRub().toPlainString() : "0");
        m.put("host_fee_rub", d.getHostFeeRub() != null ? d.getHostFeeRub().toPlainString() : "0");
        m.put("hold_fee_rub", d.getHoldFeeRub() != null ? d.getHoldFeeRub().toPlainString() : "0");
        m.put("yookassa_payment_id", d.getYookassaPaymentId() != null ? d.getYookassaPaymentId() : "");
        m.put("pickup_photo_urls", d.getPickupPhotoUrls() != null ? d.getPickupPhotoUrls() : List.of());
        m.put("tenant_handover_photo_urls", d.getTenantHandoverPhotoUrls() != null ? d.getTenantHandoverPhotoUrls() : List.of());
        m.put("inspection_photo_urls", d.getInspectionPhotoUrls() != null ? d.getInspectionPhotoUrls() : List.of());
        m.put("return_photo_urls", d.getReturnPhotoUrls() != null ? d.getReturnPhotoUrls() : List.of());
        m.put("landlord_return_photo_urls", d.getLandlordReturnPhotoUrls() != null ? d.getLandlordReturnPhotoUrls() : List.of());
        m.put("task_completion_photo_urls", d.getTaskCompletionPhotoUrls() != null ? d.getTaskCompletionPhotoUrls() : List.of());
        return m;
    }
}
