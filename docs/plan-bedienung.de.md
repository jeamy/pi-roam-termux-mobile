# Bedienung und sinnvolle Features für pi-roam-termux-mobile

Dieser Plan wurde von mehreren Agenten gemeinsam im Pi-Roam-Plugin [Plan Table](https://github.com/jeamy/pi-roam-plan-table) (damals „Plan-Tisch“) erarbeitet.

```mermaid
flowchart TD
  subgraph P1["Phase 1: Grundlage"]
    A1["1.1 Plan ablegen"] --> A2["1.2 Ausgangslage prüfen"]
    A2 --> A3["1.3 Tests vorbereiten"]
    A3 --> A4["1.4 Daten sichern"]
  end
  subgraph P2["Phase 2: Verbindung"]
    B1["2.1 Neuversuch anbieten"] --> B2["2.2 Fehler erklären"]
    B2 --> B3["2.3 Status bedienbar machen"]
  end
  subgraph P3["Phase 3: Einstellungen"]
    C1["3.1 Lebenszyklus absichern"] --> C2["3.2 Seite ordnen"]
    C2 --> C3["3.3 Fehler stehen lassen"]
    C3 --> C4["3.4 Hintergrund erklären"]
  end
  subgraph P4["Phase 4: Alltag"]
    D1["4.1 Zielseite merken"] --> D2["4.2 Schnellzugriffe"]
    D2 --> D3["4.3 Downloads erproben"]
    D3 --> D4["4.4 Speichern oder zurückstellen"]
  end
  subgraph P5["Phase 5: Diagnose"]
    E1["5.1 Fortschritt zeigen"] --> E2["5.2 Diagnose teilen"]
  end
  subgraph P6["Phase 6: Antwortmeldung"]
    F1["6.1 Machbarkeit prüfen"] --> F2["6.2 Einbauen oder zurückstellen"]
  end
  A4 --> B1
  B3 --> C1
  C4 --> D1
  D4 --> E1
  E2 --> F1
```

## Ziel und Grenzen

Projekt: dieses Repository, geprüfter Quellstand 0.6.0 (`f165b73`). Alle relativen Pfade beziehen sich darauf.

Java-Dateien liegen unter `android/app/src/main/java/org/piroam/mobile/`. Neue Texte kommen in `android/app/src/main/res/values/strings.xml` und `android/app/src/main/res/values-de/strings.xml`.

Die App zeigt Roams Oberfläche im WebView. Ihre eigenen Bedienbereiche sind Leiste, Statusansicht, Einstellungen und Android-Benachrichtigung.

**Empfehlung:** zuerst Verbindung und Einstellungen verbessern, danach letzte Seite und Downloads. Diagnose folgt anschließend. Antwortmeldungen bleiben optional.

**Nicht enthalten:**

- Eigene Chat-, Konten- oder Sitzungsverwaltung.
- Höheres `targetSdk`, neue Roam-Version oder Änderungen am Kopplungsprotokoll.
- Automatische Änderungen am gekoppelten PC.
- WakeLock-Umbau, Netz-Callbacks und Nachtlauf aus `docs/findings-2026-12-27.de.md`.
- Vollständige Sicherungs- und Wiederherstellungsoberfläche, Kamera-QR und Teilen aus anderen Apps nach Roam.

## Geprüfte Ausgangslage

| Beobachtung | Verbesserung | Schritt |
|---|---|---|
| `MainActivity.java`: nicht antippbarer Zustandspunkt. Die PC-Seite kann während der Wiederverbindung sichtbar bleiben. | Zustand in Worten und bedienbares Statusfeld. | 2.3 |
| `Ssh.java`: Wiederholungen mit wachsender Pause bis 60 Sekunden, ein `poke` setzt sie nicht zurück. | Bewusster Neuversuch zusätzlich zum Backoff. | 2.1 |
| `Ssh.java`: Ein Tunnel gilt als bereit, solange sein Prozess lebt. Nach einem Netzwechsel kann das laut Code gut eine Minute lang falsch sein. | Der Neuversuch erneuert auch einen hängenden Tunnel. | 2.1, 2.2 |
| Der SSH-Grund erscheint als technische Originalzeile. | Verständliche Hinweise. | 2.2 |
| `SettingsActivity.java`: Formularfelder ohne stabile IDs, späte Rückmeldungen teilweise nur mit `isFinishing()` abgesichert. | Zustand und Vorgangsidentität absichern. | 3.1 |
| Kopplungsformular immer oben, Aufheben ohne Rückfrage, Fehler als Toast. | Gliederung, Bestätigung, dauerhafte Fehleranzeige. | 3.2, 3.3 |
| Die Akku-Ausnahme wird einmalig erfragt. | Auffindbare Hintergrundhinweise. | 3.4 |
| Der Wechsel zwischen Telefon und PC lädt `/`. | Sichere Wiederaufnahme. | 4.1 |
| Kein Download-Handler, Downloads stehen in `README.md` unter „Open“. | Vorversuch vor einer Zusage. | 4.3, 4.4 |
| `Runtime.java`: Entpacken ohne Fortschrittsanzeige. | Messbarer Fortschritt. | 5.1 |
| Die Release-APK ist nicht debugfähig. | Diagnose ohne `run-as`. | 5.2 |
| Roam führt Sitzungszustand und Antwortzeit. Eine geeignete Android-Meldung ist noch nicht nachgewiesen. | Schnittstelle und Zuverlässigkeit prüfen. | 6 |

## Ein Gerät, sichere Freigabe

**Getestet wird auf genau einem Telefon:** dem vorhandenen Telefon mit Android 12/MIUI. Kein Zweitgerät, kein Emulator. Der gekoppelte PC ist Entwicklungsrechner und Gegenstelle, keine austauschbare Testinstallation.

Vor jeder Installation Gerät, installierte Version und Signatur erneut feststellen. Bei der letzten Prüfung war die installierte 0.6.0 bytegleich mit `android/app/build/outputs/apk/release/app-release.apk`.

Für jede Auslieferung, auch für die Probe-APK aus 4.3, gilt:

- Nur eine Release-APK mit demselben Schlüssel: aus `android/` mit `JAVA_HOME=$PWD/../tools/jdk21 ./gradlew assembleRelease` bauen, dann gezielt auf dieses Gerät mit `adb install -r`.
- `scripts/install.sh` nicht verwenden, es installiert die Debug-APK.
- Nie deinstallieren, nie App-Daten löschen. Bei einem Signaturfehler abbrechen.
- Vor Installation und Unterbrechungstests darf auf dem Telefon und in betroffenen PC-Sitzungen nichts laufen.
- Vor dem Build Python- und Java-Tests ausführen, nach der Installation die betroffenen Geräteprüfungen.
- Gradle startet `scripts/prepare-runtime.py`. `android/app/src/main/assets/payload.sha256` vor und nach dem Build vergleichen. Eine unerwartete Abweichung stoppt die Freigabe.
- Jede ausgelieferte APK erhöht `versionCode` und `versionName` in `android/app/build.gradle`. Dokumentationsänderungen brauchen keine neue Version.
- Bedienungsänderungen in `README.md` und `docs/README.de.md` nachziehen.
- Die Datensicherung aus 1.4 vorher aktualisieren.

**Rückweg:** Änderung zurücknehmen und mit höherem `versionCode`, unveränderter Payload und demselben Schlüssel neu bauen. Neue Einstellungen bleiben optional, älterer Code kann sie ignorieren.

**Ungeprüft bleiben:** Ersteinrichtung auf leerem Telefon, andere Android-Versionen und Hersteller, realer Wechsel zwischen verschiedenen PCs und vollständiges Zurückspielen einer Sicherung. Die Prüfliste nennt diese Grenzen.

## Phase 1: Grundlage

### 1.1 Plan ablegen
Nach Annahme den vollständigen Plan als `docs/plan-bedienung.de.md` speichern und committen. Den Ordner dafür anlegen.

### 1.2 Ausgangslage prüfen
In `docs/abnahme-bedienung.de.md` für jede Beobachtung Ausgangszustand, Schritte und Sollzustand festhalten.

Am vorhandenen Telefon prüfen:

- Zwischen Telefon und PC wechseln.
- Große Schrift, Querformat und TalkBack.
- Drehen während der Eingabe, Hintergrund und Rückkehr.
- Einen kleinen Download versuchen.
- Wenn keine Arbeit läuft: Netz kurz unterbrechen. Dann bei gezeigter PC-Seite zwischen WLAN und Mobilfunk wechseln und die Zeit bis zur Wiederverbindung messen.

Das Roam des PCs nur nach gesonderter Freigabe stoppen, wenn dort nichts läuft. Sonst bleibt dieser Fall offen und wird automatisiert mit einem lokalen Port nachgebildet, der nicht antwortet.

Nicht bestätigte Vermutungen werden gekennzeichnet und führen nicht zu zwingenden Umbauten.

### 1.3 Tests vorbereiten
JUnit in `android/app/build.gradle` ergänzen. Unter `android/app/src/test/java/org/piroam/mobile/` Tests für `Settings.parse`, `parseKeys` und `isName` anlegen.

Neue Logik möglichst ohne Android-Abhängigkeit kapseln. WebView, Drehen und Dialoge zusätzlich am Telefon prüfen.

- `python3 -B -m unittest discover -s test`
- Aus `android/`: `JAVA_HOME=$PWD/../tools/jdk21 ./gradlew testDebugUnitTest`

Auch dieser Gradle-Lauf bereitet die Payload vor. Die Vergleichsregel gilt hier ebenso.

### 1.4 Daten sichern
Vor der ersten neuen APK den vorhandenen SSH-Zugang der Kopplung prüfen, ohne Schlüssel oder Dienste neu einzurichten.

1. Aktuelle Auswahl und Schalterstellungen notieren.
2. Wenn keine Arbeit läuft: PC anzeigen und „Roam auf dem Telefon trotzdem weiterlaufen lassen“ ausschalten. Nicht „Beenden“ in der Benachrichtigung verwenden, das beendet auch den SSH-Zugang.
3. Prüfen, dass das Telefon-Roam stillsteht. Während der Sicherung keine Kopplung oder Einstellung ändern.
4. Über SSH `roam/home`, `roam/ssh` und `shared_prefs` aus dem App-Datenverzeichnis sichern. Version, Payload-Hash und Umfang dokumentieren.
5. Das Archiv außerhalb des Repositorys und nur für den eigenen Benutzer lesbar ablegen. Es enthält Zugangsdaten und private Schlüssel.
6. In einem privaten Verzeichnis entpacken. Vollständigkeit und Datenbankintegrität an den Kopien prüfen, einschließlich WAL-Dateien. Prüfkopien danach entfernen.
7. Ursprüngliche Auswahl und Schalterstellungen wiederherstellen.

Zusätzlich die bisherige Release-APK und den Signierschlüssel sicher aufbewahren.

**Umfang:** Roam-Daten, SSH-Konfiguration und Einstellungen, kein vollständiges App-Abbild. WebView-Anmeldungen können fehlen, dann ist eine erneute Anmeldung nötig.

**Endzustand:** App wie zuvor nutzbar. Plan, Prüfliste, Tests und eine geprüfte Sicherung liegen vor.
**Fehlschlag:** Tests rot, Payload geändert, Befund ohne Prüfschritt, Sicherung unvollständig oder SSH-Zugang nicht nutzbar. Dann keine neue APK installieren.
**Restrisiko:** Das Zurückspielen bleibt mit nur einem Gerät praktisch ungeprüft.
**Rückweg:** ursprüngliche Schalterstellungen wiederherstellen, Dokumente und Teständerungen zurücknehmen.

## Phase 2: Verbindung verstehen

### 2.1 Bewussten Neuversuch anbieten
In `Ssh.java` eine Anforderung für einen Neuversuch ergänzen. `RoamService.java` verarbeitet sie ausschließlich im Keeper-Thread:

- **Tunnel beendet und wartend:** Wartezeit und Pause zurücksetzen, sofort starten.
- **Tunnelprozess lebt, aber das PC-Roam antwortet nicht:** Tunnel einmal beenden und neu aufbauen. So endet auch ein Tunnel, der nach einem Netzwechsel hängt.
- **PC-Roam antwortet:** Tunnel in Ruhe lassen.

Mehrfaches Tippen wird zusammengefasst. Nur ein bewusster Tipp löst das aus. Normales `poke` und der automatische Backoff behalten ihre Bedeutung.

Die Entscheidung zwischen den drei Fällen kommt in eine Hilfsfunktion mit JUnit-Test.

### 2.2 Fehler erklären
Neue Klasse `Trouble.java`: erklärt bekannte Fehler auf Deutsch und Englisch, etwa Zeitüberschreitung, Verbindung abgelehnt, Name unbekannt oder Anmeldung abgelehnt. JUnit-Tests mit Beispielzeilen.

Der heutige Text „Der PC ist verbunden, aber sein Roam antwortet nicht“ behauptet zu viel. Er nennt künftig beide Möglichkeiten: Verbindung hängt oder Roam auf dem PC läuft nicht.

Unbekannte Fehler bleiben als solche erkennbar. Originaldetails nur ergänzend und ohne Geheimnisse anzeigen. Geänderte Host-Schlüssel verlangen weiterhin den Vergleich am PC, die App vertraut nie automatisch.

### 2.3 Status bedienbar machen
In `MainActivity.java`:

- Der Punkt wird antippbar und zeigt gewähltes Roam, Zustand, Grund und nächste Aktion.
- „Jetzt erneut versuchen“, „Einstellungen“ und bei gewähltem PC „Zum Telefon wechseln“ anbieten. Nach dem Tippen sofort „Versuch läuft“ zeigen.
- Bei sichtbarer, aber getrennter PC-Seite die Unterbrechung anzeigen.
- Die Leiste von 44 auf mindestens 48 dp erhöhen und die Auswahl für TalkBack benennen.

**Endzustand:** verständlicher Zustand und kontrollierter Neuversuch.
**Prüfung am Gerät:** wenn keine Arbeit läuft, Netz aus und an sowie zwischen WLAN und Mobilfunk wechseln, jeweils den Neuversuch doppelt antippen. Eine gesunde Verbindung separat prüfen.
**Fehlschlag:** kein verständlicher Zustand, mehrere Tunnel, gesunde Verbindung abgebrochen oder ein hängender Tunnel bleibt nach dem Tippen bestehen. Der Versuch muss im Vordergrund binnen 15 Sekunden beginnen, Erfolg wird nicht versprochen.
**Risiko:** Ein erneuerter Tunnel beendet auch SSH-Sitzungen, mit denen der PC gerade auf dem Telefon arbeitet. Das Statusfeld weist vor dem Tippen darauf hin.
**Rückweg:** neue Wiederholungslogik entfernen, der vorhandene Backoff bleibt. Netze auf den vorherigen Zustand zurückstellen.

## Phase 3: Einstellungen sicher und übersichtlich

### 3.1 Lebenszyklus absichern
In `SettingsActivity.java` stabile Feld-IDs vergeben und nicht geheime Formularwerte wiederherstellen. Die automatische Zustandssicherung für Passwort und Anmeldelink ausdrücklich ausschließen.

Späte Rückmeldungen anhand von Lebenszyklus und Vorgangsidentität prüfen. Doppelte Kopplung verhindern. Nach einer Neuerstellung den gespeicherten Zustand lesen und nicht erneut koppeln. Nach einem Prozessende das Passwort neu verlangen und einen unklaren Ausgang erklären.

`configChanges` im `AndroidManifest.xml` kann das ergänzen, ersetzt es aber nicht.

### 3.2 Seite ordnen
Reihenfolge in `SettingsActivity.java`:

1. Gekoppelter PC, Zustand und Schalter
2. PC koppeln, bei bestehender Kopplung eingeklappt
3. Weitere Rechner über das VPN
4. Sprache
5. Lizenzen

Den Anmeldelink hinter „Anmeldung fehlt?“ legen. „Kopplung aufheben“ absetzen, bestätigen lassen und die verbleibenden Schritte am PC nennen. Nicht behaupten, damit seien dort alle Zugriffe widerrufen.

### 3.3 Fehler stehen lassen
Fehler am Feld oder im Abschnitt zeigen, bis man sie ändert oder neu versucht. `Trouble.java` aus 2.2 wiederverwenden. Kurze Erfolgsmeldungen dürfen Toasts bleiben.

### 3.4 Hintergrund erklären
Den Abschnitt „Im Hintergrund laufen“ vor „Sprache“ einfügen: Akku-Ausnahme und Benachrichtigungsfreigabe anzeigen, Android-Einstellungen öffnen, nach der Rückkehr neu prüfen. Fehlt eine Einstellungsseite, den Weg in Worten nennen.

MIUI-Autostart nur erklären. Die App kann diesen Zustand nicht zuverlässig lesen und behauptet ihn nicht.

**Endzustand:** bisherige Einstellungen und Kopplung erhalten.
**Prüfung am Gerät:** während der Eingabe und im Host-Schlüsselvergleich drehen, dann abbrechen. Den Dialog zum Aufheben öffnen und abbrechen. Die bestehende Kopplung wird nicht aufgehoben.
**Automatisch prüfen:** doppelte und verspätete Rückmeldungen, Neustart während eines Vorgangs, Bestätigungslogik.

Tatsächliches Neukoppeln erfolgt nur nach ausdrücklicher Freigabe. Davor `~/.ssh/config`, `~/.ssh/authorized_keys` und `~/.ssh/pi-roam-phones` auf dem PC privat sichern.

**Fehlschlag:** verlorene nicht geheime Eingaben, Absturz, veralteter Dialog, doppelte Kopplung, gespeichertes Passwort oder Aufheben ohne Bestätigung.
**Rückweg:** UI-Code zurücknehmen, die bestehende Kopplung bleibt unangetastet. Nach einem freigegebenen Kopplungstest bei Unklarheit Zustände vergleichen und nur eigene Änderungen zurücksetzen.

## Phase 4: Schneller im Alltag

### 4.1 Sichere Zielseite merken
In `MainActivity.java` je Telefon und PC die letzte zulässige Seite in getrennten Preference-Schlüsseln speichern. Sie wird beim Wechsel, nach `recreate()` und nach einem Neustart geladen.

Für den geprüften Roam-Stand (`docs/page.md` im gebündelten Roam) erlauben:

- die Navigationspfade `/`, `/-/…` und `/w/…`
- höchstens einen Parameter, entweder `app` oder `view`, mit geprüftem Wert

Die Adresse normalisieren und Struktur, Herkunft und Länge prüfen. Der Parameter `modal` wird entfernt, die Seite darunter bleibt gültig. Verworfen werden Anmelde- und Downloadadressen, der Teil nach `#`, `pi-roam-token` und unbekannte Parameter. Ankunftsadressen unter `/at/` werden nicht gespeichert, Roam ersetzt sie selbst durch die volle Adresse.

Außerdem gilt:

- Die `epoch` des PCs muss passen.
- Anmeldelinks haben Vorrang.
- Nach einem Ladefehler einmal `/` laden, ohne Schleife.
- Wurde eine Sitzung verschoben oder gelöscht, zeigt Roam selbst „Not available“. Die App erkennt das nicht, der Weg zurück führt über Roams Menü.

Prüfung und Speicherformat durch JUnit absichern, einschließlich simuliertem PC-Wechsel.

### 4.2 Schnellzugriffe ergänzen
In `android/app/src/main/res/xml/shortcuts.xml` „Telefon“ und „PC“ ergänzen. `MainActivity.java` verarbeitet nur diese Werte in `onCreate` und `onNewIntent` und entfernt sie danach. Darüber wird keine beliebige Adresse geladen. Ohne Kopplung führt „PC“ wie heute zu den Einstellungen.

### 4.3 Downloads erproben
Der Download-Knopf in Roams `plugins/files/file-showing.ts` fordert keine besondere Gültigkeit an. Damit gilt die Vorgabe: eine Anfrage innerhalb von 60 Sekunden.

Eine gleich signierte Probe-APK mit eigenem `versionCode` prüft, welcher Hook vor dem Verbrauch des Links eingreifen kann:

1. `shouldOverrideUrlLoading`
2. `shouldInterceptRequest`
3. als letzte Option ein eng begrenzter Klick-Handler, ohne allgemeine Schnittstelle von JavaScript zu Android

Nur Hook-Namen protokollieren, niemals Downloadadressen. Weiterleitungen, Doppeltippen, Abbruch und Herkunft prüfen. Das Ergebnis in der Prüfliste festhalten und dann entscheiden.

### 4.4 Speichern oder zurückstellen
Bei erfolgreichem Vorversuch `Downloads.java` ergänzen:

- Nur bestätigte Downloads des gezeigten Roam annehmen, fremde Weiterleitungen ablehnen.
- Einmal in den privaten Cache laden, mit sichtbarem Fortschritt und Abbruch.
- Bei Stillstand abbrechen, wenn 60 Sekunden lang keine Daten kommen. Eine langsame, aber laufende Übertragung geht weiter.
- Höchstens 512 MiB pro Datei annehmen und die Grenze klar anzeigen.
- Mindestens 200 MB Speicher frei lassen, laufend prüfen und Schreibfehler behandeln.
- Dateinamen bereinigen und Inhalte niemals im WebView der App ausführen.
- Danach `ACTION_CREATE_DOCUMENT` öffnen, ohne allgemeine Speicherberechtigung.
- Den Cache nach Abschluss oder Abbruch leeren, nach einem Neustart nur verwaiste Dateien.
- Teilweise geschriebene Dokumente entfernen oder ausdrücklich als unvollständig melden.

Scheitert der Vorversuch, bleibt der Download offen und die benötigte Roam-Schnittstelle wird dokumentiert. Die Probeinstrumentierung wird in jedem Fall entfernt.

**Endzustand:** Wiederaufnahme und Schnellzugriffe funktionieren. Der Download ist umgesetzt oder ausdrücklich zurückgestellt.
**Prüfung am Gerät:** Telefon → PC → Telefon, App-Neustart, beide Schnellzugriffe. Bei umgesetztem Download aus beiden Roams eine kleine Datei, eine über 100 MB und eine mit Umlauten im Namen. Grenzfälle automatisiert mit simulierten Datenströmen prüfen.
**Fehlschlag:** falsche Sitzung oder Herkunft, gespeicherte Anmeldeparameter, doppelte Übertragung, überschrittenes Limit, unbemerkte Teildatei oder abweichende Prüfsumme.
**Risiko und Rückweg:** Gemerkte Ziele enthalten Sitzungskennungen und bleiben im privaten Speicher. Bei Rücknahme nur neue Preferences und eigene Cache-Dateien entfernen. Bewusst gespeicherte Dokumente bleiben.

## Phase 5: Einrichtung und Diagnose

### 5.1 Fortschritt zeigen
In `Runtime.java` die gelesenen Payload-Bytes zählen und gedrosselt über `RoamService.java` anzeigen.

Prozent nur bei bekannter Gesamtgröße, sonst die Datenmenge. Danach eigene Texte für Abschluss, Sicherung und Serverstart. 100 Prozent gelesen bedeutet noch keine erfolgreiche Installation.

**Teilprüfung:** automatische Tests für Zählung, Drosselung und abbrechenden Datenstrom. Der echte Entpackvorgang bleibt am Telefon bis zum nächsten gesondert geplanten Payload-Update ungeprüft. Dafür weder Daten löschen noch die Payload künstlich verändern.

### 5.2 Diagnose teilen
In `SettingsActivity.java` einen Abschnitt „Diagnose“ zwischen „Sprache“ und „Lizenzen“ ergänzen:

- App-, Android- und WebView-Version, freier Speicher
- Zustand und Fehlerkategorie aus `Trouble.java`
- letzte Starts, Stopps durch den Nutzer und Neustarts durch Android
- Beobachtungslücken

Aus `files/log/app.log` nur streng bekannte Zeilenarten als Zeit und Ereignis übernehmen, nie Originaltext. Einen Neustart durch Android schreibt die App selbst ins Protokoll, er darf so benannt werden. Eine Beobachtungslücke wird nur als Lücke benannt, ihre Ursache steht nicht fest. Fehlende Einträge heißen „nicht bekannt“.

JUnit prüft unbekannte und manipulierte Zeilen sowie eingebettete Anmeldelinks. Rohprotokolle bleiben außen vor. Der manuelle Weg über den SSH-Zugang der Kopplung kommt in die README.

Der Teilen-Dialog erhält genau die sichtbare Vorschau. Nichts wird automatisch übertragen.

**Endzustand:** Basisdiagnose in der Release-APK nutzbar, Fortschrittsanzeige eingebaut, ihre ausstehende Geräteabnahme vermerkt.
**Prüfung am Gerät:** Vorschau ansehen, Teilen abbrechen, dann in ein nachweislich lokales Ziel teilen und vergleichen. Fehlt ein solches Ziel, den Exportinhalt automatisiert prüfen. Normaler Start ohne falschen Einrichtungstext.
**Fehlschlag:** falsche Erfolgsmeldung, Geheimnis im Export, falsche Ursachenbehauptung, Abweichung von der Vorschau oder Übertragung ohne Freigabe.
**Rückweg:** neue Funktionen entfernen, vorhandene Protokolle und Roam-Daten bleiben unverändert.

## Phase 6: Optionale Antwortmeldungen

### 6.1 Machbarkeit prüfen
Zunächst nur Quellprüfung und automatische Tests auf dem Entwicklungsrechner. Auf dem Telefon wird nichts installiert. Es geht nur um das Roam des Telefons.

Roam stellt `SessionSummary` mit `run` und `answeredAt` bereit. Das dokumentierte serverseitige Beobachten über `SelectionList` ist ein möglicher Ansatz. Prüfen:

- Antwort und Fehler eindeutig erkennen, auch bei mehreren Antworten und Neustarts.
- Nur unterstützte Plugin-Schnittstellen verwenden.
- Eine minimale private Übergabe an `RoamService.java`.
- Begrenzte Zusatzlast ohne häufiges unnötiges Aufwachen.
- Keine Gesprächsinhalte oder unbereinigten Fehlertexte übertragen.

Einen Prototyp mit Roams Testhilfen und simulierten Ereignissen prüfen.

**Abbruch:** Roam-Patch, zusätzliche dauerhafte Anmeldung, Gesprächsinhalte oder unvertretbare Zusatzlast nötig. Dann den Befund in der Prüfliste dokumentieren und nichts installieren.

### 6.2 Einbauen oder zurückstellen
Nur nach bestandenem Vorversuch und ausdrücklicher Zustimmung. Vorher die Sicherung aus 1.4 aktualisieren.

- Standardmäßig aus, mit Schalter in den Einstellungen und eigenem Benachrichtigungskanal.
- Stabile Ereignisidentität und dauerhafte Verarbeitungsmarken gegen Wiederholungen.
- Vorhandene Antworten beim Einschalten nicht nachmelden.
- Keine Meldung im Vordergrund.
- Sperrbildschirm ohne Sitzungsnamen und Inhalt.
- Antippen öffnet nur ein nach 4.1 geprüftes Ziel im Telefon-Roam.
- Nach einem unklaren Wiederanlauf keine alten Meldungen erneut senden.

**Endzustand:** Ausgeschaltet verhält sich die App wie nach Phase 5. Andernfalls ist die Zurückstellung begründet dokumentiert.
**Prüfung am Gerät:** zuerst ein künstliches Testereignis im Hintergrund, danach App-Neustart. Eine echte kurze Modellantwort nur mit gesonderter Kostenfreigabe.
**Fehlschlag:** doppelte oder alte Meldungen, offengelegte Inhalte, falsche Sitzung oder unvertretbare Hintergrundlast.
**Risiko und Rückweg:** Nur dieser Schritt installiert etwas in Roam, und zwar auf dem einzigen Telefon. Schalter aus, Plugin entfernen und nur dessen Übergabe- und Verarbeitungsdaten löschen. Die Sicherung nur im Notfall zurückspielen: Neuere Arbeit könnte verloren gehen, und der Weg ist ungeprüft.

## Offene Entscheidungen

| Entscheidung | Empfehlung |
|---|---|
| Planablage | Entschieden: `docs/`. |
| Umfang zuerst | Phasen 1 bis 4, danach Diagnose und Meldungen bewerten. |
| Neukopplung als Geräteprüfung | Nur gesondert freigeben, sonst automatische Tests und Abbruchwege. |
| Downloadgrenze | Zunächst 512 MiB pro Datei und mindestens 200 MB Speicherreserve. |
| Antwortmeldungen | Erst nach Phase 5 ausdrücklich entscheiden. |
| Meldungen vom PC | Nicht enthalten, dort müsste etwas installiert werden. |
| Teilen aus anderen Apps, QR-Kopplung | Späterer Plan mit geeigneter Roam-Schnittstelle beziehungsweise Gegenstück am PC. |
| Automatische neue PC-Anmeldung | Nicht aufnehmen, keine zusätzlichen Rechte vergeben. |
| Wiederherstellungsoberfläche, helles Design | Eigene Folgeaufgaben. |

## Prüfliste 0.7.0

Geräteprüfung mit signierter APK als Update von 0.6.0. Das Roam-Payload blieb unverändert. Kein Nacht- oder Akkutest.

| Phase | Befund | Noch offen |
|---|---|---|
| 1 · Sicherung | Sicherung vor dem Update erstellt, SQLite-Integrität geprüft. Lokales Roam und bestehende Kopplung blieben erhalten. | Rücksicherung auf dem Gerät nicht erprobt. |
| 2 · Verbindung | WLAN-Verlust und automatische Wiederverbindung beobachtet. Bei absichtlich angehaltenem Gegenprozess erschienen Banner, Grund und Warnung. Zwei Tipps lösten einen Neuversuch aus; der hängende Tunnel wurde ersetzt. Bei gesunder Verbindung war kein Neuversuch angeboten. | Wechsel WLAN ↔ Mobilfunk und manueller Versuch während einer Backoff-Pause nicht auf dem Gerät geprüft. |
| 3 · Einstellungen | Name blieb beim Drehen erhalten, Passwort nicht. Eingabefehler blieb bis zur Korrektur stehen. Host-Schlüsselvergleich blieb beim Drehen einmalig; Abbruch und abgebrochenes Entkoppeln ließen die Kopplung unverändert. Status und Einstellungen bei großer Schrift und im Querformat geprüft; Akku- und Benachrichtigungslinks öffneten Android-Einstellungen. | Erfolgreiche Neukopplung/Entkopplung mit diesem Build nicht erprobt. |
| 4 · Seiten und Downloads | Telefon- und PC-Ziel geöffnet; PC-Seite nach Update wiederhergestellt. Fremder Wert für den Schnellzugriff änderte das Ziel nicht. PC-Downloads klein, 120 MiB und mit Umlauten: Name und SHA-256 geprüft. Bildvorschau blieb nutzbar. Doppeltipp startete keinen zweiten Download. Speicherort-Picker abbrechen, erneut öffnen und verwerfen geprüft. Eine Datei über 512 MiB wurde abgewiesen. Abbruch bei laufender Übertragung ließ keinen Cache-Eintrag zurück. | Datei-Download aus dem Telefon-Roam nicht am Gerät bestätigt. Abbruch, Speichergrenze, zu kurzer Strom, HTTP-Fehler, Stillstand und Weiterleitung automatisch geprüft. |
| 5 · Diagnose und Einrichtung | Vorschau am Gerät gesehen, Ereignisse kategorisiert statt Rohtext. Android-Teilen geöffnet und ohne Versand abgebrochen. Filter für private/manipulierte Zeilen automatisch geprüft. Normaler Start ohne Einrichtungsanzeige. | Echter Exportvergleich und Payload-Wechsel auf dem Gerät noch offen. |
| 6 · Antwortmeldungen | Quellprüfung unten; kein Plugin installiert, keine Modellanfrage für diesen Test ausgelöst. | Vorversuch und Freigabe ausstehend. |

**Befund zum Download-Hook:** Bei der geprüften WebView-Version erreichte Roams Einmal-Link zuerst
`shouldInterceptRequest` als headerloser `GET` außerhalb des Hauptframes. Die Bildvorschau sendete dagegen `Accept`.
Die App greift nur auf der Datei-Downloadroute des aktuell gewählten Roam ein und akzeptiert nur eine `attachment`-Antwort
(ohne Weiterleitung). Die Probeprotokollierung wurde entfernt. Bei neuer Roam- oder WebView-Version erneut prüfen.

**Befund zu Antwortmeldungen:** Roam 1.12.0 dokumentiert ein serverseitiges `SelectionList.watch(ctx)` und bietet mit
`SessionSummary.answeredAt` eine Markierung für die jüngste gezählte Antwort, mit `run` den aktuellen Laufzustand.
Das ist kein Ereignisjournal: Ein Snapshot kann mehrere Antworten zusammenfassen, und nach einem Neustart belegt ein
alter Fehlerzustand kein neues Ereignis. Ein Vorversuch muss Baseline, getrennte Sitzungen, schnelle Antworten,
Fehler/Abbruch, Wiedereinstieg sowie die private Übergabe und die Zusatzlast testen. Nur Sitzungsschlüssel, Zustandsklasse
und Marker wären dafür nötig; kein Antworttext oder Fehlergrund. Bis das geprüft und freigegeben ist, bleiben Meldungen
zurückgestellt. Kein Polling der WebView und kein Zugriff auf die Roam-Datenbank dafür.
