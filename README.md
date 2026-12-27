# pi-roam-termux-mobile

Pi Roam als Android-App: Der Server läuft auf dem Telefon in einem Foreground-Service, die WebView zeigt Roams eigene
Oberfläche. Nachfolger von `pi-termux-mobile`, ohne dessen eigene Sitzungen, Konten und Seiten.

**Stand 0.3.0: Prototyp.** Nur aarch64, nur Sideload (targetSdk 28), Debug-signiert.

## Was drin ist

- Node.js 26.15.1, bash, git, ripgrep, npm, OpenSSH und weitere aus Termux (`runtime/termux.lock`, mit SHA-256)
- `@earendil-works/pi-roam` 1.12.0 (`runtime/package-lock.json`)

Der Server lauscht nur auf `127.0.0.1:8798`. Die App meldet sich mit Roams einmaligem Besitzer-Link selbst an.

## Bedienung

Die Leiste über Roams Seite schaltet zwischen dem Roam auf dem **Telefon** und dem des gekoppelten **PC** um, der Punkt
zeigt die Verbindung, das Zahnrad öffnet die Einstellungen der App.

**PC koppeln:** `benutzer@adresse` und einmal das Passwort dort. Den Host-Schlüssel bestätigt man vorher. Danach hält das
Telefon eine SSH-Verbindung zum PC, die beides trägt:

- hin: das Roam des PCs (`127.0.0.1:8799` auf beiden Seiten; Roam nimmt nur Seiten unter seinem eigenen Port an)
- zurück: Port 8022 auf dem Loopback des PCs führt zum `sshd` der App. Dort heißt das Telefon `pi-roam-phone`:
  `ssh pi-roam-phone`, oder in Roam als SSH-Host mit der SSH-Einrichtung dieses Rechners

Beim Koppeln läuft `assets/pair.sh` am PC. Es legt in `~/.ssh` die Dateien `pi-roam-phone*` an, eine `Include`-Zeile oben in
`config` und eine Zeile in `authorized_keys`: Dieser Schlüssel darf nur den Tunnel halten und seinen letzten, toten beenden.
„Kopplung aufheben“ wirkt nur am Telefon; am PC die genannten Zeilen und Dateien löschen.

NetBirds eigener SSH-Server fängt Port 22 auf der NetBird-Adresse ab: dann die LAN-Adresse des PCs nehmen (unterwegs über
eine NetBird-Route) oder den NetBird-SSH-Server ausschalten.

**Weitere Rechner:** `sshd` auch auf der VPN-Adresse, Port 8022, nur mit den eingetragenen Schlüsseln, nie im WLAN. Jeder
Schlüssel gibt vollen Zugriff auf diese App samt Daten und Anmeldungen des Roam auf dem Telefon.

Protokolle: `files/log/ssh-access.log`, `files/log/tunnel.log`.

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
- Downloads aus der WebView
