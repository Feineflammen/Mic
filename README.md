# Mic

Schlichter Android-Recorder für USB-Mikrofone (z. B. Mackie EM-91CU) – ohne Werbung, ohne Tracking.
Die App hat keine Internet-Berechtigung und kann daher nichts senden.

## Funktionen
- Aufnahme, Pause, Stopp – USB-Mikrofon wird automatisch bevorzugt
- Pegelanzeige mit Peak-Hold und Clip-Warnung, Eingangs-Gain
- Aufnahme läuft auch bei ausgeschaltetem Bildschirm weiter (Benachrichtigung mit Stopp)
- Wiedergabe, Zuschneiden (Anfang/Ende), Lautstärke und Normalisieren
- Export als WAV oder M4A (AAC), speichern oder teilen

## APK
Jeder Push auf `main` baut per GitHub Actions eine signierte APK und legt sie unter **Releases** ab.

- [Neueste APK](../../releases/latest/download/Mic.apk)
- [Alle Releases](../../releases)

## Signatur
Alle APKs sind mit demselben festen Schlüssel signiert, damit sich Updates über die alte Version installieren lassen.
Der Schlüssel liegt nicht im Repo: Der Workflow holt ihn aus zwei Repository-Secrets:

- `ANDROID_KEYSTORE_BASE64` – die Schlüsseldatei, base64-kodiert
- `ANDROID_KEYSTORE_PASSWORD` – ihr Passwort (Alias `mic`)

Zertifikat SHA-256: `C3:15:8A:E6:FB:70:F6:6E:09:17:DA:84:BD:30:29:7F:08:94:61:B3:5C:E5:EA:AD:90:08:DE:49:A7:25:85:0F`.
Der Workflow bricht ab, wenn eine APK mit einem anderen Schlüssel signiert ist. Lokale Builds ohne die Secrets
werden mit dem Debug-Schlüssel signiert.

## Lizenz

MIT – siehe [LICENSE](LICENSE).
