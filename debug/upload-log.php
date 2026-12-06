<?php
// Receives debug-log dumps POSTed from the Android app's "SEND TO FILE" button.
// Saves under ./logs/<timestamp>.txt and returns the relative path as JSON so
// the app can Toast it back to the user. The Read tool can then open
// c:\MAMP\htdocs\allinechat\debug\logs\<file>.txt directly.

header('Content-Type: application/json');

$dir = __DIR__ . DIRECTORY_SEPARATOR . 'logs';
if (!is_dir($dir)) {
    mkdir($dir, 0755, true);
}

$body = file_get_contents('php://input');
if ($body === false || strlen($body) === 0) {
    http_response_code(400);
    echo json_encode(['error' => 'empty body']);
    exit;
}

$filename = 'alline-debug-' . date('Ymd-His') . '.txt';
$path = $dir . DIRECTORY_SEPARATOR . $filename;
$written = file_put_contents($path, $body);
if ($written === false) {
    http_response_code(500);
    echo json_encode(['error' => 'write failed']);
    exit;
}

echo json_encode([
    'url' => '/allinechat/debug/logs/' . $filename,
    'path' => 'debug/logs/' . $filename,
    'bytes' => $written
]);
