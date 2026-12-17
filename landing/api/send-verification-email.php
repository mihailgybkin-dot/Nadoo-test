<?php
declare(strict_types=1);

header('Content-Type: application/json; charset=utf-8');

if ($_SERVER['REQUEST_METHOD'] !== 'POST') {
    http_response_code(405);
    echo json_encode(['ok' => false, 'message' => 'Method not allowed']);
    exit;
}

$configPath = __DIR__ . '/email-config.php';
if (!is_file($configPath)) {
    http_response_code(503);
    echo json_encode(['ok' => false, 'message' => 'Email relay not configured']);
    exit;
}

/** @var array{secret:string,from:string,from_name:string,smtp_host?:string,smtp_port?:int,smtp_user?:string,smtp_password?:string} $config */
$config = require $configPath;

$auth = $_SERVER['HTTP_AUTHORIZATION'] ?? '';
if (!hash_equals('Bearer ' . $config['secret'], $auth)) {
    http_response_code(403);
    echo json_encode(['ok' => false, 'message' => 'Forbidden']);
    exit;
}

$raw = file_get_contents('php://input') ?: '';
$data = json_decode($raw, true);
if (!is_array($data)) {
    http_response_code(400);
    echo json_encode(['ok' => false, 'message' => 'Invalid JSON']);
    exit;
}

$to = isset($data['to']) ? trim((string) $data['to']) : '';
$code = isset($data['code']) ? trim((string) $data['code']) : '';
$customSubject = isset($data['subject']) ? trim((string) $data['subject']) : '';
$customText = isset($data['text']) ? (string) $data['text'] : '';
$customHtml = isset($data['html']) ? (string) $data['html'] : '';
$attachmentName = isset($data['attachment_name']) ? trim((string) $data['attachment_name']) : '';
$attachmentMime = isset($data['attachment_mime']) ? trim((string) $data['attachment_mime']) : 'application/pdf';
$attachmentB64 = isset($data['attachment_b64']) ? (string) $data['attachment_b64'] : '';
$attachmentBytes = null;
if ($attachmentB64 !== '') {
    if ($attachmentName === '' || !preg_match('/^[A-Za-z0-9._-]{1,120}$/', $attachmentName)) {
        http_response_code(400);
        echo json_encode(['ok' => false, 'message' => 'Invalid attachment name']);
        exit;
    }
    $decoded = base64_decode($attachmentB64, true);
    if ($decoded === false || strlen($decoded) < 20 || strlen($decoded) > 8 * 1024 * 1024) {
        http_response_code(400);
        echo json_encode(['ok' => false, 'message' => 'Invalid attachment']);
        exit;
    }
    $attachmentBytes = $decoded;
}

if ($to === '' || !filter_var($to, FILTER_VALIDATE_EMAIL)) {
    http_response_code(400);
    echo json_encode(['ok' => false, 'message' => 'Invalid email']);
    exit;
}

if ($code !== '') {
    if (!preg_match('/^\d{6}$/', $code)) {
        http_response_code(400);
        echo json_encode(['ok' => false, 'message' => 'Invalid code']);
        exit;
    }
    $subject = 'Код подтверждения Nadoo';
    $body = "Здравствуйте!\n\n"
        . "Ваш код подтверждения email: {$code}\n\n"
        . "Код действует 15 минут.\n\n"
        . "Если вы не регистрировались в Nadoo, проигнорируйте это письмо.\n\n"
        . "— Команда Nadoo\n"
        . "https://nadoo.ru\n";
} else {
    if ($customSubject === '' || mb_strlen($customSubject) > 200) {
        http_response_code(400);
        echo json_encode(['ok' => false, 'message' => 'Invalid subject']);
        exit;
    }
    if (trim($customText) === '' || mb_strlen($customText) > 20000) {
        http_response_code(400);
        echo json_encode(['ok' => false, 'message' => 'Invalid text']);
        exit;
    }
    if ($customHtml !== '' && mb_strlen($customHtml) > 200000) {
        http_response_code(400);
        echo json_encode(['ok' => false, 'message' => 'Invalid html']);
        exit;
    }
    $subject = str_replace(["\r", "\n"], ' ', $customSubject);
    $body = str_replace("\r\n", "\n", $customText);
}

$fromName = $config['from_name'] ?? 'Nadoo';
$from = $config['from'] ?? 'noreply@nadoo.ru';

$smtpHost = trim((string) ($config['smtp_host'] ?? ''));
$smtpUser = trim((string) ($config['smtp_user'] ?? ''));
$smtpPass = (string) ($config['smtp_password'] ?? '');
$smtpPort = (int) ($config['smtp_port'] ?? 587);

$htmlForSend = ($code === '') ? $customHtml : '';

try {
    if ($smtpHost !== '' && $smtpUser !== '' && $smtpPass !== '') {
        smtp_send($smtpHost, $smtpPort, $smtpUser, $smtpPass, $from, $fromName, $to, $subject, $body, $attachmentName, $attachmentMime, $attachmentBytes, $htmlForSend);
    } else {
        // Fallback: PHP mail() (хуже для Yandex/Mail.ru без корректного SPF/DKIM)
        $encodedSubject = '=?UTF-8?B?' . base64_encode($subject) . '?=';
        $encodedFrom = '=?UTF-8?B?' . base64_encode($fromName) . '?= <' . $from . '>';
        $hasAttachment = $attachmentBytes !== null && $attachmentBytes !== '' && $attachmentName !== '';
        $hasHtml = $htmlForSend !== '';
        if ($hasAttachment) {
            // mail() + вложение PDF: multipart/mixed (иначе акт уходит без файла)
            $boundary = 'nadoo-' . bin2hex(random_bytes(12));
            $safeMime = preg_match('/^[A-Za-z0-9.+\/-]+$/', $attachmentMime) ? $attachmentMime : 'application/pdf';
            $mailHeaders = implode("\r\n", [
                'MIME-Version: 1.0',
                'Content-Type: multipart/mixed; boundary="' . $boundary . '"',
                'From: ' . $encodedFrom,
                'Reply-To: ' . $from,
                'X-Mailer: Nadoo-Relay',
            ]);
            $mailBody = "--{$boundary}\r\n"
                . "Content-Type: text/plain; charset=UTF-8\r\n"
                . "Content-Transfer-Encoding: 8bit\r\n\r\n"
                . str_replace("\n", "\r\n", str_replace("\r\n", "\n", $body)) . "\r\n"
                . "--{$boundary}\r\n"
                . "Content-Type: {$safeMime}; name=\"" . $attachmentName . "\"\r\n"
                . "Content-Transfer-Encoding: base64\r\n"
                . "Content-Disposition: attachment; filename=\"" . $attachmentName . "\"\r\n\r\n"
                . chunk_split(base64_encode($attachmentBytes), 76, "\r\n")
                . "--{$boundary}--\r\n";
            $ok = @mail($to, $encodedSubject, $mailBody, $mailHeaders);
        } elseif ($hasHtml) {
            $boundary = 'nadoo-alt-' . bin2hex(random_bytes(12));
            $mailHeaders = implode("\r\n", [
                'MIME-Version: 1.0',
                'Content-Type: multipart/alternative; boundary="' . $boundary . '"',
                'From: ' . $encodedFrom,
                'Reply-To: ' . $from,
                'X-Mailer: Nadoo-Relay',
            ]);
            $mailBody = "--{$boundary}\r\n"
                . "Content-Type: text/plain; charset=UTF-8\r\n"
                . "Content-Transfer-Encoding: 8bit\r\n\r\n"
                . str_replace("\n", "\r\n", str_replace("\r\n", "\n", $body)) . "\r\n"
                . "--{$boundary}\r\n"
                . "Content-Type: text/html; charset=UTF-8\r\n"
                . "Content-Transfer-Encoding: 8bit\r\n\r\n"
                . str_replace("\n", "\r\n", str_replace("\r\n", "\n", $htmlForSend)) . "\r\n"
                . "--{$boundary}--\r\n";
            $ok = @mail($to, $encodedSubject, $mailBody, $mailHeaders);
        } else {
            $headers = implode("\r\n", [
                'MIME-Version: 1.0',
                'Content-Type: text/plain; charset=UTF-8',
                'Content-Transfer-Encoding: 8bit',
                'From: ' . $encodedFrom,
                'Reply-To: ' . $from,
                'X-Mailer: Nadoo-Relay',
            ]);
            $ok = @mail($to, $encodedSubject, $body, $headers);
        }
        if (!$ok) {
            throw new RuntimeException('mail() failed');
        }
    }
} catch (Throwable $e) {
    http_response_code(502);
    echo json_encode(['ok' => false, 'message' => 'send failed']);
    exit;
}

echo json_encode(['ok' => true]);

/**
 * SMTP AUTH LOGIN over STARTTLS (REG.RU mail.hosting.reg.ru:587).
 */
function smtp_send(
    string $host,
    int $port,
    string $user,
    string $password,
    string $from,
    string $fromName,
    string $to,
    string $subject,
    string $body,
    string $attachmentName = '',
    string $attachmentMime = 'application/pdf',
    ?string $attachmentBytes = null,
    string $htmlBody = ''
): void {
    $errno = 0;
    $errstr = '';
    $fp = @stream_socket_client(
        "tcp://{$host}:{$port}",
        $errno,
        $errstr,
        20,
        STREAM_CLIENT_CONNECT
    );
    if (!$fp) {
        throw new RuntimeException("SMTP connect failed: {$errstr}");
    }
    stream_set_timeout($fp, 20);

    smtp_expect($fp, [220]);
    smtp_cmd($fp, 'EHLO nadoo.ru', [250]);
    smtp_cmd($fp, 'STARTTLS', [220]);
    if (!stream_socket_enable_crypto($fp, true, STREAM_CRYPTO_METHOD_TLS_CLIENT)) {
        fclose($fp);
        throw new RuntimeException('STARTTLS failed');
    }
    smtp_cmd($fp, 'EHLO nadoo.ru', [250]);
    smtp_cmd($fp, 'AUTH LOGIN', [334]);
    smtp_cmd($fp, base64_encode($user), [334]);
    smtp_cmd($fp, base64_encode($password), [235]);
    smtp_cmd($fp, 'MAIL FROM:<' . $from . '>', [250]);
    smtp_cmd($fp, 'RCPT TO:<' . $to . '>', [250, 251]);

    smtp_cmd($fp, 'DATA', [354]);
    $encodedSubject = '=?UTF-8?B?' . base64_encode($subject) . '?=';
    $encodedFrom = '=?UTF-8?B?' . base64_encode($fromName) . '?= <' . $from . '>';
    $messageId = sprintf('<%s@nadoo.ru>', bin2hex(random_bytes(12)));
    $normalizedBody = str_replace(["\r\n", "\r"], "\n", $body);
    $hasAttachment = $attachmentBytes !== null && $attachmentBytes !== '' && $attachmentName !== '';
    $hasHtml = $htmlBody !== '';
    $headers = [
        'Date: ' . gmdate('D, d M Y H:i:s') . ' +0000',
        'From: ' . $encodedFrom,
        'To: <' . $to . '>',
        'Reply-To: ' . $from,
        'Message-ID: ' . $messageId,
        'MIME-Version: 1.0',
        'Subject: ' . $encodedSubject,
        'X-Mailer: Nadoo-Relay-SMTP',
    ];
    if ($hasAttachment) {
        $boundary = 'nadoo-' . bin2hex(random_bytes(12));
        $safeMime = preg_match('/^[A-Za-z0-9.+\/-]+$/', $attachmentMime) ? $attachmentMime : 'application/pdf';
        $headers[] = 'Content-Type: multipart/mixed; boundary="' . $boundary . '"';
        $textPart = "Content-Type: text/plain; charset=UTF-8\r\n"
            . "Content-Transfer-Encoding: 8bit\r\n\r\n"
            . str_replace("\n", "\r\n", $normalizedBody);
        $attPart = "Content-Type: {$safeMime}; name=\"" . $attachmentName . "\"\r\n"
            . "Content-Transfer-Encoding: base64\r\n"
            . "Content-Disposition: attachment; filename=\"" . $attachmentName . "\"\r\n\r\n"
            . chunk_split(base64_encode($attachmentBytes), 76, "\r\n");
        $raw = implode("\r\n", $headers) . "\r\n\r\n"
            . "--{$boundary}\r\n" . $textPart . "\r\n"
            . "--{$boundary}\r\n" . $attPart
            . "--{$boundary}--\r\n";
    } elseif ($hasHtml) {
        $boundary = 'nadoo-alt-' . bin2hex(random_bytes(12));
        $headers[] = 'Content-Type: multipart/alternative; boundary="' . $boundary . '"';
        $normalizedHtml = str_replace(["\r\n", "\r"], "\n", $htmlBody);
        $textPart = "Content-Type: text/plain; charset=UTF-8\r\n"
            . "Content-Transfer-Encoding: 8bit\r\n\r\n"
            . str_replace("\n", "\r\n", $normalizedBody);
        $htmlPart = "Content-Type: text/html; charset=UTF-8\r\n"
            . "Content-Transfer-Encoding: 8bit\r\n\r\n"
            . str_replace("\n", "\r\n", $normalizedHtml);
        $raw = implode("\r\n", $headers) . "\r\n\r\n"
            . "--{$boundary}\r\n" . $textPart . "\r\n"
            . "--{$boundary}\r\n" . $htmlPart . "\r\n"
            . "--{$boundary}--\r\n";
    } else {
        $headers[] = 'Content-Type: text/plain; charset=UTF-8';
        $headers[] = 'Content-Transfer-Encoding: 8bit';
        $bodyLines = explode("\n", $normalizedBody);
        $stuffed = [];
        foreach ($bodyLines as $line) {
            $stuffed[] = str_starts_with($line, '.') ? '.' . $line : $line;
        }
        $raw = implode("\r\n", $headers) . "\r\n\r\n" . implode("\r\n", $stuffed) . "\r\n";
    }
    $payload = str_replace("\r\n.", "\r\n..", $raw);
    if (str_starts_with($payload, '.')) {
        $payload = '.' . $payload;
    }
    fwrite($fp, $payload . ".\r\n");
    smtp_expect($fp, [250]);
    smtp_cmd($fp, 'QUIT', [221]);
    fclose($fp);
}

/** @param resource $fp */
function smtp_cmd($fp, string $cmd, array $okCodes): void
{
    fwrite($fp, $cmd . "\r\n");
    smtp_expect($fp, $okCodes);
}

/** @param resource $fp */
function smtp_expect($fp, array $okCodes): void
{
    $line = '';
    $code = 0;
    while (($raw = fgets($fp, 515)) !== false) {
        $line = rtrim($raw, "\r\n");
        if (preg_match('/^(\d{3})([ \-])/', $line, $m)) {
            $code = (int) $m[1];
            if ($m[2] === ' ') {
                break;
            }
            continue;
        }
        break;
    }
    if (!in_array($code, $okCodes, true)) {
        throw new RuntimeException('SMTP unexpected: ' . $line);
    }
}
