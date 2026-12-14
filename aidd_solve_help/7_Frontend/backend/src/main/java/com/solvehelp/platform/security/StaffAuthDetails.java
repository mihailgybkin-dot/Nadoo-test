package com.solvehelp.platform.security;

import java.util.UUID;

/** Details staff-аутентификации: текущая сессия и актуальная (из БД) роль. */
public record StaffAuthDetails(UUID sessionId, String role, boolean passwordChangeRequired) {}
