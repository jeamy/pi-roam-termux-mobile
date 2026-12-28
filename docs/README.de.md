# pi-roam-termux-mobile

> [!CAUTION]
> ## ⚠️ DO NOT TRY THIS AT HOME – bitte nicht nachmachen
>
> **Das ist Alpha-Software, und sie ist gefährlich.** Ein persönliches Experiment, kein Produkt.
>
> - **KI-Agenten führen Shell-Befehle auf deinem Telefon aus**, ohne vor jedem einzelnen zu fragen. Sie können alles löschen
>   oder preisgeben, was die App erreicht: ihre Dateien, deine Sitzungen und die Anmeldungen bei Modellanbietern.
> - **Sie öffnet SSH in beide Richtungen.** Ein gekoppelter PC hat vollen Zugriff auf diese App, und die App ist am Roam des
>   PCs als Besitzer angemeldet: Wer dein entsperrtes Telefon in der Hand hat, kann Befehle auf deinem PC ausführen.
> - **Sie umgeht Schutzmechanismen von Android:** altes Target-SDK, um eigene Programme ausführen zu können, keine
>   Akku-Beschränkungen, eine angepasste Besitzerprüfung in Pi Roam und, im Standard-Build, ein debug-signiertes, debugfähiges APK.
> - **Sie kann Geld und Daten kosten.** Agenten nutzen bezahlte Modelle, Updates können Daten beschädigen oder verlieren,
>   und niemand hat die Sicherheit geprüft.
>
> Nur auf einem Zweitgerät ohne persönliche Daten verwenden, mit Konten, deren Verlust du verkraftest. Keine Garantie, kein
> Support: **ganz auf eigene Gefahr.**

[English](../README.md) · Deutsch

[Pi Roam](https://www.npmjs.com/package/@earendil-works/pi-roam) als Android-App: Der Server läuft auf dem Telefon, die
App zeigt Roams eigene Oberfläche. Mit einem Tipp wechselt sie zum Roam auf dem PC, und der PC kann umgekehrt auf dem
Telefon arbeiten.

<img src="screens/session.png" width="300" alt="Eine Session im Roam auf dem Telefon: Der Agent antwortet, dass er auf einem Android-Gerät läuft. Darüber die Leiste der App mit Phone, Computer, Verbindungspunkt und Zahnrad.">

*Eine Session im Roam auf dem Telefon. Oben die Leiste der App: Telefon oder PC, Verbindung, Einstellungen.*

**Stand 0.7.0: Alpha.** Nur aarch64, nur Sideload (targetSdk 28), getestet mit Android 12. Nachfolger von `pi-termux-mobile`, ohne dessen eigene Sitzungen, Konten und Seiten.

## Neu in 0.7.0

- Der Verbindungsstatus erklärt Störungen. Ein hängender Tunnel lässt sich neu starten, ohne eine gesunde Verbindung zu unterbrechen.
- Telefon und PC merken sich ihre letzte Seite getrennt. Schnellzugriffe öffnen direkt das gewünschte Roam.
- Downloads nutzen Androids Speicherdialog, mit Fortschritt, Abbruch und einer Grenze von 512 MiB.
- Beim Drehen bleiben die Kopplungsfelder außer dem Passwort erhalten. Die Einstellungen verlinken auf die Android-Hintergrundoptionen und zeigen eine Diagnosevorschau vor dem Teilen. Beim Einrichten der Laufzeit wird der Fortschritt angezeigt.

0.7.0 wurde als signiertes Update am Gerät getestet; Roam-Daten und Kopplung blieben erhalten. Das signierte
[0.7.0-Alpha-APK samt SHA-256-Prüfsumme](https://github.com/jeamy/pi-roam-termux-mobile/releases/tag/v0.7.0) ist verfügbar.
Offene Tests stehen in der [Prüfliste](plan-bedienung.de.md#prüfliste-070).

## Was drin ist

- Node.js 26.15.1, bash, git, ripgrep, npm, OpenSSH und weitere aus Termux (`runtime/termux.lock`, mit SHA-256)
- `@earendil-works/pi-roam` 1.12.0 (`runtime/package-lock.json`)

Der Server lauscht nur auf `127.0.0.1:8798`. Die App meldet sich mit Roams einmaligem Besitzer-Link selbst an. Ein
Foreground-Service hält ihn am Laufen und startet ihn neu, wenn Android ihn beendet hat.

## Installieren

1. Das APK von den [Releases](https://github.com/jeamy/pi-roam-termux-mobile/releases) laden und am Telefon öffnen, oder
   bauen (unten) und mit `scripts/install.sh [adb-Serial]` installieren. MIUI fragt dabei am Telefon nach: innerhalb von
   etwa 10 Sekunden auf „Installieren“ tippen.
2. App öffnen. Das Einrichten dauert beim ersten Start etwa eine halbe Minute und braucht 700 MB freien Speicher.
3. Damit Android die App im Hintergrund laufen lässt: Akku auf „Keine Beschränkungen“ stellen und Autostart erlauben.
4. In Roam bei einem Modellanbieter anmelden.

## Bedienung

Die Leiste über Roams Seite schaltet zwischen dem Roam auf dem **Telefon** und dem des gekoppelten **PC** um. Der Punkt
zeigt den Stand (grün: läuft, gelb: startet oder verbindet, rot: steht), das Zahnrad öffnet die Einstellungen der App.
Beenden geht über die Benachrichtigung. Die beiden Roams bleiben getrennt, nichts wird synchronisiert.

Tippe auf den Statuspunkt, um den Grund und die nächsten Schritte zu sehen. Bei einer Störung kann „Jetzt erneut
versuchen“ auch einen hängenden Tunnel ersetzen. Das beendet laufende SSH-Sitzungen vom PC zum Telefon. Ein langer
Druck aufs App-Symbol öffnet die Schnellzugriffe. Beide Roams merken sich ihre letzte nutzbare Seite getrennt.

**Dateien speichern:** Roams Download-Knopf lädt zuerst in den privaten App-Cache. Danach wählst du den Speicherort im
Android-Dialog. Wenn du den Dialog abbrichst, kannst du einen anderen Ort wählen oder den Download verwerfen. Ein Download
zur Zeit, bis zu 512 MiB pro Datei und mit 200 MiB Speicherreserve. Allgemeine Speicherberechtigungen sind nicht nötig.

**Hintergrund und Diagnose:** Die Einstellungen zeigen Akku- und Benachrichtigungsstatus. „Diagnose“ zeigt eine Vorschau,
die du gezielt teilen kannst. Sie enthält keine Rohprotokolle, Adressen, Schlüssel oder Gespräche.

**Sprache:** Deutsch, Englisch oder wie das Telefon (Einstellungen, ganz unten). Roams Oberfläche zieht mit, solange dort
„Browsersprache“ gewählt ist.

### PC koppeln

In den Einstellungen `benutzer@adresse` des PCs, einen Namen für das Telefon und einmal das Passwort am PC eingeben, dann
den Host-Schlüssel vergleichen und bestätigen. Das Passwort wird nicht gespeichert. Danach hält das Telefon eine
SSH-Verbindung zum PC, die beides trägt:

- **hin:** das Roam des PCs (`127.0.0.1:8799` auf beiden Seiten; Roam nimmt nur Seiten unter seinem eigenen Port an). Die
  App meldet sich beim Koppeln dort an. Fehlt die Anmeldung später: am PC `pi-roam` ausführen und den Link in den
  Einstellungen einfügen.
- **zurück:** ein Port auf dem Loopback des PCs (ab 8022, je Telefon einer) führt zum `sshd` der App.

Damit der PC auf dem Telefon arbeitet, in dessen Roam einen SSH-Host mit dem gewählten Namen anlegen, Anmeldung
„SSH-Einrichtung dieses Rechners“. In der Shell geht `ssh <name>`. Zum Umbenennen neu koppeln; Schlüssel und Port bleiben.

**Was am PC entsteht** (`assets/pair.sh`): der Ordner `~/.ssh/pi-roam-phones`, eine `Include`-Zeile oben in `~/.ssh/config`
und eine Zeile in `~/.ssh/authorized_keys`. Dieser Schlüssel darf nur den Tunnel halten und seinen letzten, toten beenden.
„Kopplung aufheben“ verwirft auch die Anmeldung der App am Roam des PCs, ändert dort aber nichts: am PC den Ordner und die
beiden Zeilen löschen und in Roam die Anmeldung des Telefons beenden.

**NetBird:** Sein eigener SSH-Server fängt Port 22 auf der NetBird-Adresse ab. Dann die LAN-Adresse des PCs nehmen
(unterwegs über eine NetBird-Route) oder den NetBird-SSH-Server ausschalten.

### Weitere Rechner über das VPN

Der `sshd` lauscht auf Wunsch auch auf der VPN-Adresse des Telefons (NetBird, Tailscale), Port 8022, nur für die
eingetragenen öffentlichen Schlüssel und nie im WLAN. Das passt für „Pis Schlüssel“ in einem anderen Roam. Diese Schlüssel
gelten nur über das VPN, außer du erlaubst sie auch über den gekoppelten PC; dessen eigener Schlüssel gilt nur über seine
Verbindung. Wird ein Schlüssel entfernt, enden die offenen Sitzungen.

### Sicherheit

Wer mit einem Schlüssel auf dem Telefon arbeitet, der gekoppelte PC eingeschlossen, hat vollen Zugriff auf diese App: Dateien,
Sitzungen und gespeicherte Anmeldungen des Roam auf dem Telefon, aber auf nichts anderes dort. Passwörter nimmt der `sshd` nicht an.

Den Port, unter dem die Seite des PCs erscheint, hält die App selbst, solange sie läuft. Keine andere App auf dem Telefon kann
dort eine eigene Seite unterschieben. Das Roam auf dem Telefon hält seinen Port selbst: Steht es kurz, könnte eine andere App
ihn belegen; die App zeigt die Seite dann nach höchstens etwa 15 Sekunden nicht mehr.

## Bauen und testen

Braucht Node/npm, Python 3.11+, `curl`, `ar`, GNU tar und zstd. `tools` ist ein Link auf die Toolchain in
`../pi-termux-mobile/tools` (JDK 21, Android SDK); `android/local.properties` nennt das SDK (`sdk.dir=…`).

    cd android && JAVA_HOME=$PWD/../tools/jdk21 ./gradlew assembleDebug && cd ..
    scripts/install.sh [adb-Serial]
    python3 -m unittest discover -s test

Die Tests prüfen die Patches, den Build-Cache und die Kopplung gegen einen echten `sshd` auf dem Loopback, in einem eigenen Home.

**Release-Build:** `./gradlew assembleRelease`, signiert mit dem Schlüssel aus `android/keystore.properties` (`storeFile`,
`storePassword`, `keyAlias`, `keyPassword`; nicht im Repo). Er ist nicht debugfähig, `run-as` geht dort nicht. Android nimmt
Updates nur mit gleicher Signatur: Der Wechsel vom Debug-Build heißt deinstallieren und löscht das Roam auf dem Telefon samt Kopplung.

`scripts/prepare-runtime.py` läuft vor jedem Build und baut `payload.bin` nur neu, wenn sich etwas geändert hat. Termux
behält alte Paketversionen nicht: Fehlt eine, `scripts/lock-termux.py` ausführen. Die geladenen Pakete bleiben in `build/debs`.

### Anpassungen für Android (`scripts/patches.py`)

- Roam lehnt Config-Ordner ab, deren übergeordnete Ordner Fremden gehören. `/data` und `/data/data` gehören bei Android
  uid 1000 (system). Genau das wird für durchquerte Ordner erlaubt, sonst nichts. Passt der Code nicht mehr, bricht der Build ab.
- Feste Termux-Pfade in `bash` und `sshd`, Shebangs der Skripte in `usr/bin`.

## Daten auf dem Telefon

`/data/data/org.piroam.mobile/roam/` (nicht unter `files/`: den Ordner macht Android für die Gruppe beschreibbar)

| Ordner | Inhalt |
|---|---|
| `versions/` | Programme je Paketstand; ein Update wird daneben entpackt und erst vollständig umgeschaltet, der vorige bleibt |
| `home/` | Roams Daten, Config und Plugins, bleibt bei Updates |
| `ssh/` | Schlüssel und Einstellungen für Tunnel und `sshd` |
| `backups/` | Roams Daten vor den letzten zwei Updates der Programme |

Protokolle liegen in `files/log/`: `app.log` (Starts, Abbrüche, Beobachtungslücken), `tunnel.log` und `ssh-access.log`.
Im Debug-Build ist `adb shell run-as org.piroam.mobile cat files/log/app.log` möglich. Beim Release kannst du sie auf dem
gekoppelten PC mit `ssh <telefon-alias> 'cat /data/data/org.piroam.mobile/files/log/app.log'` manuell lesen, wenn der
Rückzugriff aktiv ist. Rohprotokolle können private Daten enthalten; zum Teilen lieber die Diagnosevorschau verwenden.
Deinstallieren löscht die App-Daten.

## Offen

- Betrieb über Stunden mit ausgeschaltetem Display und Wechsel zwischen WLAN und Mobilfunk
- Wiederherstellen einer Sicherung geht nur von Hand
- Antwortmeldungen sind zurückgestellt; siehe [Prüfliste](plan-bedienung.de.md#prüfliste-070)

## Lizenz

[MIT](../LICENSE). Die mitgelieferten Programme behalten ihre Lizenzen, mehrere stehen unter der GNU GPL: Die App listet sie auf
(Einstellungen, „Lizenzen“) und enthält die Texte.
