package com.solvehelp.platform.service;

/**
 * Stub for SMS sending (UC_001). In production would call external SMS API.
 */
public interface SmsGateway {

    void sendCode(String phone, String code);
}
