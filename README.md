# pi-roam-termux-mobile

Pi Roam als Android-App: Der Server läuft auf dem Telefon in einem Foreground-Service, die WebView zeigt Roams eigene
Oberfläche. Nachfolger von `pi-termux-mobile`, ohne dessen eigene Sitzungen, Konten und Seiten.

**Stand 0.1.0: Prototyp.** Nur aarch64, nur Sideload (targetSdk 28), Debug-signiert.

## Was drin ist

- Node.js 26.15.1, bash, git, ripgrep, npm, OpenSSH und weitere aus Termux (`runtime/termux.lock`, mit SHA-256)
- `@earendil-works/pi-roam` 1.12.0 (`runtime/package-lock.json`)

Der Server lauscht nur auf `127.0.0.1:8799`. Die App meldet sich mit Roams einmaligem Besitzer-Link selbst an.

## Bauen und installieren

Braucht Node/npm, Python 3.11+, `ar`, GNU tar und zstd. `tools` ist ein Link auf die Toolchain in `../pi-termux-mobile/tools`
(JDK 21, Android SDK); `android/local.properties` nennt das SDK (`sdk.dir=…`).

    cd android && JAVA_HOME=$PWD/../tools/jdk21 ./gradlew assembleDebug && cd ..
    scripts/install.sh [adb-Serial]
    python3 -m unittest discover -s test

`scripts/prepare-runtime.py` läuft vor jedem Build und baut `payload.bin` nur neu, wenn sich etwas geändert hat. Termux
behält alte Paketversionen nicht: Fehlt eine, `scripts/lock-termux.py` ausführen. Die geladenen Pakete bleiben in `build/debs`.

## Anpassungen für Android (`scripts/patches.py`)

- Roam lehnt Config-Ordner ab, deren übergeordnete Ordner Fremden gehören. `/data` und `/data/data` gehören bei Android
  uid 1000 (system). Genau das wird für durchquerte Ordner erlaubt, sonst nichts. Passt der Code nicht mehr, bricht der Build ab.
- Feste Termux-Pfade in `bash` und `sshd`, Shebangs in `usr/bin`.

## Daten auf dem Telefon

`/data/data/org.piroam.mobile/roam/` (nicht unter `files/`: den Ordner macht Android für die Gruppe beschreibbar)

| Ordner | Inhalt |
|---|---|
| `versions/` | Programme je Paketstand; ein Update wird daneben entpackt und erst vollständig umgeschaltet |
| `home/` | Roams Daten, Config und Plugins, bleibt bei Updates |
| `backups/` | Roams Daten vor den letzten zwei Updates |

`files/log/app.log` nennt Starts, Abbrüche und Schlafphasen. Deinstallieren löscht alles.

## Offen

- Verhalten bei ausgeschaltetem Display über Stunden (MIUI, Phantom-Process-Killer ab Android 12)
- Telefon als SSH-Machine über Tailscale/NetBird (`sshd` liegt bei, startet aber nicht)
- Umschalter zwischen lokalem und zentralem Roam
- Downloads aus der WebView
