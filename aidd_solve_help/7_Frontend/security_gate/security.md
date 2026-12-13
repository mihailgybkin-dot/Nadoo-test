# Nadoo — повторная проверка после патчей

13 декабря 2026 (после security gate + фиксов)

## Сравнение с отчётом 7540ec2

| Проверка | Было (отчёт) | Сейчас |
| --- | --- | --- |
| npm audit frontend | 30 (critical 1 …) | **0** |
| Trivy frontend `package-lock.json` | 12 | **0** |
| Trivy root Capacitor lock | 2 CRITICAL | **0** |
| Semgrep (owasp/java/ts/js/docker) | 16 | **4 → ~1** (websocket Upgrade в nginx — ожидаемо) |
| Maven / Spring Boot | 3.2.5 → Trivy 110 | **3.4.8** + BouncyCastle **1.85** (Trivy Maven 429 без локального `~/.m2`; BOM: tomcat 10.1.43). Выкатано на VPS |

## Что прогнано локально

- `npm audit` — frontend и root (`--omit=dev`): 0
- Trivy 0.77.0 — frontend + root lockfiles: 0
- Semgrep 1.189.0 — полный проход: 4 findings; после дочистки Host/`defusedxml` остаётся в основном h2c/Upgrade для `/v1/rooms` (нужен для WebSocket)
- Backend Maven Trivy: не завершён (Maven Central 429). Версии взяты из BOM Boot 3.4.8 (`tomcat` 10.1.43)

## Остаточный риск

1. **nginx `/v1/rooms` Upgrade** — false-positive / unavoidable для WebSocket.
2. **Транзитивные Maven CVE** — часть GHSA может ещё числиться на промежуточных версиях; полный Trivy после `mvn dependency:resolve` на CI/VPS даст точную цифру.
3. **Sonar «149»** — витрина старого SARIF, не пересчитывалась.

## Артефакты

- `security_gate/sca/trivy-frontend.json`
- `security_gate/sca/trivy-root-lockfile.json`
- `security_gate/sca/npm-audit-*.json` (если сохранены)
- `security_gate/semgrep/scan.json`
