<?php
/**
 * Внутренний релей для отправки кодов верификации с VPS (SMTP порты заблокированы у хостинга).
 * Секрет генерируется в infra/.env.vps → deploy-email-relay.ps1
 */
return [
    'secret' => 'CHANGE_ME',
    'from' => 'noreply@nadoo.ru',
    'from_name' => 'Nadoo',
];
