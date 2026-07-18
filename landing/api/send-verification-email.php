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

/** @var array{secret:string,from:string,from_name:string} $config */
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

if ($to === '' || !filter_var($to, FILTER_VALIDATE_EMAIL)) {
    http_response_code(400);
    echo json_encode(['ok' => false, 'message' => 'Invalid email']);
    exit;
}

if ($code === '' || !preg_match('/^\d{6}$/', $code)) {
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

$fromName = $config['from_name'] ?? 'Nadoo';
$from = $config['from'] ?? 'noreply@nadoo.ru';
$encodedSubject = '=?UTF-8?B?' . base64_encode($subject) . '?=';
$encodedFrom = '=?UTF-8?B?' . base64_encode($fromName) . '?= <' . $from . '>';

$headers = implode("\r\n", [
    'MIME-Version: 1.0',
    'Content-Type: text/plain; charset=UTF-8',
    'Content-Transfer-Encoding: 8bit',
    'From: ' . $encodedFrom,
    'Reply-To: ' . $from,
    'X-Mailer: Nadoo-Relay',
]);

$ok = @mail($to, $encodedSubject, $body, $headers);
if (!$ok) {
    http_response_code(502);
    echo json_encode(['ok' => false, 'message' => 'mail() failed']);
    exit;
}

echo json_encode(['ok' => true]);
