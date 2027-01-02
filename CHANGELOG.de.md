# Changelog

Alle wichtigen Änderungen an notedav (früher Simple Notes Sync) werden in dieser Datei dokumentiert.

Das Format basiert auf [Keep a Changelog](https://keepachangelog.com/en/1.0.0/).

**🌍 Sprachen:** **Deutsch** · [English](CHANGELOG.md)

---

## [2.28.2] - 2027-01-02

### 🔒 Sicherheit

**Umleitungen des Servers** ([57624a1](https://github.com/notedav/notedav-android/commit/57624a1))
- Benutzername, Passwort und Notizen gehen jetzt nur noch an den Server, den du in den Einstellungen eingetragen hast. Leitet er auf einen anderen um, meldet sich die App dort nicht an und lädt nichts dorthin hoch
- Dateien lassen sich weiter über eine Umleitung herunterladen, ohne deine Anmeldung. Bei allem anderen hält der Sync an und nennt die neue Adresse. Ist es dein Server, trage sie in den Server-Einstellungen ein
- Nach einer Umleitung von http auf https auf demselben Server läuft der Rest des Syncs direkt über https
- Bevor eine Wiederherstellung die Notizen auf deinem Gerät ersetzt, prüft die App, ob sich eine Notiz vom Server lesen lässt
- Aktualisiere alle deine Geräte, auch Computer: Die Desktop-App vor Version 0.18.2 und ältere Versionen dieser App haben diesen Schutz nicht
- Danke an [Ugur Celik (ucsurf)](https://github.com/ucsurf) für die Meldung!

### 🐛 Bug-Fixes

**Anmeldeseiten vor dem Server** ([a0bb9d3](https://github.com/notedav/notedav-android/commit/a0bb9d3))
- Antwortet statt deines Servers eine Anmeldeseite, etwa von einem Proxy oder einem öffentlichen WLAN, hält der Sync an und sagt das. Deine Änderungen bleiben auf dem Gerät und werden hochgeladen, sobald der Server wieder antwortet
- Auch beim Ein- und Ausschalten der Verschlüsselung nennt die App die Anmeldeseite als Grund, und du kannst später weitermachen

**Bilder beim Ein- und Ausschalten der Verschlüsselung** ([a0bb9d3](https://github.com/notedav/notedav-android/commit/a0bb9d3))
- Kann der Server ein Bild beim Ein- oder Ausschalten der Verschlüsselung nicht liefern, hält die App an und behält das Bild auf dem Server. Versuche es noch einmal, wenn der Server wieder normal arbeitet

**Verschlüsselung nach dem Wechsel auf https** ([133902e](https://github.com/notedav/notedav-android/commit/133902e))
- Änderst du die Adresse deines Servers von http auf https, behält dein Gerät den Schlüssel und fragt nicht noch einmal nach der Passphrase

---

## [2.28.1] - 2027-01-01

### 🔧 Verbesserungen

**Neuer Name: notedav** ([3950c60](https://github.com/notedav/notedav-android/commit/3950c60))
- Simple Notes Sync heißt jetzt notedav. In den Stores steht die App als „notedav (Simple Notes Sync)“, auf dem Handy heißt sie vorerst weiter Simple Notes
- An deinen Notizen, Einstellungen und deinem Server ändert sich nichts. Updates kommen weiter auf dem Weg, über den du die App installiert hast
- Der Quellcode ist nach [github.com/notedav/notedav-android](https://github.com/notedav/notedav-android) umgezogen. Die Links unter Einstellungen → Über diese App zeigen dorthin

---

## [2.28.0] - 2026-12-29

### ✨ Neue Funktionen

**Ende-zu-Ende-Verschlüsselung (Beta)** ([c53472e](https://github.com/inventory69/simple-notes-sync/commit/c53472e), [7311c30](https://github.com/inventory69/simple-notes-sync/commit/7311c30), [39a24e5](https://github.com/inventory69/simple-notes-sync/commit/39a24e5), [0a2781e](https://github.com/inventory69/simple-notes-sync/commit/0a2781e), [a6718be](https://github.com/inventory69/simple-notes-sync/commit/a6718be), [1ff1b2a](https://github.com/inventory69/simple-notes-sync/commit/1ff1b2a), [ab6130c](https://github.com/inventory69/simple-notes-sync/commit/ab6130c))
- Neu unter Einstellungen → Sicherheit: deine Notizen auf dem Server mit einer Passphrase verschlüsseln ([#9](https://github.com/notedav/notedav-android/issues/9)). Lesen können sie nur deine Geräte, der Server speichert verschlüsselte Dateien
- Beim Einschalten legst du eine Passphrase fest und bekommst einen Wiederherstellungscode. Bewahre beide gut auf: Verlierst du beide, lassen sich die Notizen auf dem Server nicht entschlüsseln
- Deine Notizen werden in einen neuen, verschlüsselten Ordner auf dem Server kopiert. Der alte, unverschlüsselte Ordner bleibt vorerst dort. Ihn zu entfernen geht in einer späteren Version
- Fehlt ein Bild einer Notiz auf deinem Gerät und auf dem Server, nennt die App die Notiz und fragt, ob es ohne das Bild weitergehen soll
- Weitere Geräte treten mit der Passphrase oder dem Wiederherstellungscode bei. Beim Ausschalten werden die Notizen wieder unverschlüsselt geschrieben
- Bevor die verschlüsselte Kopie gelöscht wird, liest die App jede geschriebene Datei zurück und vergleicht sie. Was nicht richtig angekommen ist, wird neu geschrieben. Hilft das nicht, bleibt die Verschlüsselung an. Sie bleibt auch an, solange ein anderes Gerät laufend Notizen ändert, und die App bittet dich, es gleich noch einmal zu versuchen
- Notizen, die du mit eingeschalteter Verschlüsselung endgültig gelöscht hast, bleiben auch nach dem Ausschalten gelöscht, selbst wenn ein anderes Gerät seitdem nicht synchronisiert hat
- Auch die Desktop-App kann die Verschlüsselung ein- und ausschalten und beitreten, ab Version 0.18.0. Ältere Desktop-Versionen können verschlüsselte Notizen nicht lesen. Apps älter als 2.20.0 bemerken die Verschlüsselung nicht, aktualisiere deshalb zuerst alle Geräte
- Das ist eine Beta. Mach bitte vor dem Ausprobieren ein Backup
- Danke an [@SilentCoderHere](https://github.com/SilentCoderHere) für den Wunsch!

**Erledigte Einträge beim Tippen** ([0131c3d](https://github.com/inventory69/simple-notes-sync/commit/0131c3d))
- Tippst du den Anfang eines erledigten Eintrags in eine neue Checklisten-Zeile, wird dir dieser Eintrag unter der Zeile angeboten ([#184](https://github.com/notedav/notedav-android/issues/184)). Wählst du ihn, wird er wieder unerledigt, statt doppelt angelegt zu werden
- Danke an [@Sythelux](https://github.com/Sythelux) für die Idee!

**Checklisten-Sortierung „Unerledigte zuerst, A → Z“** ([79c3c3c](https://github.com/inventory69/simple-notes-sync/commit/79c3c3c))
- Offene Einträge stehen alphabetisch oben, erledigte folgen unter dem Trenner, ebenfalls alphabetisch
- Einträge mit Untereinträgen wandern mit diesen zusammen, wie bei den anderen Sortierungen

**Erstelldatum auf Karten** ([7861dca](https://github.com/inventory69/simple-notes-sync/commit/7861dca))
- Ist die Notizliste nach Erstelldatum sortiert, zeigen die Karten dieses Datum statt der letzten Bearbeitung

**Links in Notizkarten** ([bcbdd4c](https://github.com/inventory69/simple-notes-sync/commit/bcbdd4c))
- Neuer Schalter „Links in Notizkarten öffnen“ unter Einstellungen → Anzeige → Notizliste → Erweitert
- Ausgeschaltet sind Links in der Kartenvorschau nur hervorgehoben und ein Tipp öffnet die Notiz. Standard ist an, es ändert sich also nichts, solange du ihn nicht ausschaltest

**Scrollbalken** ([ecce1a2](https://github.com/inventory69/simple-notes-sync/commit/ecce1a2))
- Lange Notizen, die Notizliste und die Einstellungen zeigen beim Scrollen einen Scrollbalken, damit du siehst, wo du bist

### 🐛 Bug-Fixes

**`#` und `%` in Notiztiteln beim Markdown-Export** ([2f786c5](https://github.com/inventory69/simple-notes-sync/commit/2f786c5), [f136397](https://github.com/inventory69/simple-notes-sync/commit/f136397))
- Bei eingeschaltetem Markdown-Export kann ein `#` im Notiztitel nicht mehr den ganzen Ordner mit Markdown-Dateien löschen ([#211](https://github.com/notedav/notedav-android/issues/211)). Das Verschieben einer solchen Notiz in den Papierkorb traf den Ordner statt der eigenen Datei der Notiz. Die Notizen selbst waren nicht betroffen
- Eine Markdown-Datei wird jetzt nur gelöscht, wenn sie zur Notiz gehört, und Titel mit `#` oder `%` bekommen den richtigen Dateinamen
- Fehlende oder falsch benannte Markdown-Dateien werden nach dem Update beim nächsten Sync einmalig neu geschrieben
- Benennst du eine Notiz um, deren Markdown-Datei ein anderes Gerät geschrieben hat, wird die alte Datei jetzt entfernt
- Der Import vom WebDAV-Server findet auch Dateien mit `#` oder `%` im Namen
- Aktualisiere alle deine Geräte, auch die Computer: Eine ältere Version einer der beiden Apps kann den Ordner weiterhin löschen
- Danke an [@philipp-volgger](https://github.com/philipp-volgger) für die Meldung!

**Geteilte Ordner nach einem Lesefehler** ([8b30f2b](https://github.com/inventory69/simple-notes-sync/commit/8b30f2b))
- Konnte der Server die gemeinsame Ordnerliste oder die Liste gelöschter Notizen nicht liefern, etwa nach einem Timeout, konnte der nächste Sync sie mit dem Stand dieses Geräts allein ersetzen. Ordner, Farben und Löschungen anderer Geräte bleiben jetzt erhalten, und der Sync versucht es beim nächsten Mal erneut

**Abgebrochene Uploads** ([11546fd](https://github.com/inventory69/simple-notes-sync/commit/11546fd))
- Bricht die Verbindung beim Hochladen einer Notiz ab, lädt der nächste Sync sie noch einmal hoch. Die App meldet keinen Konflikt mit deiner eigenen Änderung mehr, und ein verschlüsselter Ordner synchronisiert normal weiter
- Bilder, die nur zum Teil auf dem Server angekommen sind, werden erneut hochgeladen, und nur zum Teil geladene Bilder werden nicht mehr gespeichert

**Abgebrochene Uploads der gemeinsamen Listen** ([be51701](https://github.com/inventory69/simple-notes-sync/commit/be51701))
- Die Liste gelöschter Notizen und die Ordnerliste auf dem Server teilen sich alle deine Geräte. Bricht die Verbindung beim Hochladen einer der beiden ab, schreiben deine Geräte sie bei den nächsten Syncs wieder vollständig. Bisher konnte eine verschlüsselte Liste unlesbar bleiben, und Löschungen warteten weiter
- Löschungen und Ordner anderer Geräte bleiben erhalten. Die App ersetzt nur eine Liste, die eindeutig abgeschnitten ist, nie nach einem Netzfehler, bei einem anderen Schlüssel oder in einem neueren Format

**Abgebrochene Uploads von Markdown-Dateien** ([4ab9db7](https://github.com/inventory69/simple-notes-sync/commit/4ab9db7))
- Ist nur der Anfang einer Markdown-Datei auf dem Server angekommen, schreibt das Gerät, das sie gesendet hat, sie beim nächsten Sync neu
- Synchronisiert ein anderes Gerät mit Markdown-Import vorher, behält es die vollständige Notiz und zeigt einen Konflikt. „Meine behalten“ schreibt die Datei wieder ganz, „Server-Fassung nehmen“ übernimmt den kürzeren Text. Ist die Datei wieder vollständig, verschwindet der Konflikt von selbst
- Dieselbe Frage kommt, wenn in einem anderen Editor nur das Ende einer Notiz entfernt wurde und die `updated`-Zeit gleich blieb. Alle anderen Bearbeitungen werden wie bisher übernommen

**Bild-Links in Code-Beispielen** ([3372185](https://github.com/inventory69/simple-notes-sync/commit/3372185), [6abc160](https://github.com/inventory69/simple-notes-sync/commit/6abc160))
- Ein Bild-Link in Backticks, etwa in einer Notiz über Markdown, erscheint in der App und im PDF als Text. Vorher stand dort ein Platzhalter für ein fehlendes Bild
- Beim Teilen oder Kopieren einer Notiz als Text bleiben solche Beispiele, wie sie sind

**Notizen bis zum Bildschirmrand** ([0054388](https://github.com/inventory69/simple-notes-sync/commit/0054388), [d2346c8](https://github.com/inventory69/simple-notes-sync/commit/d2346c8))
- Mit dem neuen Design scrollen Notizen und Checklisten im Editor hinter die Navigationsleiste, wie in der Notizliste. Die letzte Zeile bleibt dabei frei
- Im Querformat mit 3-Tasten-Navigation bleiben Notizkarten und Zahnrad neben der Systemleiste

**Umlaute beim Sortieren von Checklisten** ([689b279](https://github.com/inventory69/simple-notes-sync/commit/689b279))
- In den Sortierungen A → Z und Z → A stehen Einträge wie „Äpfel“ oder „Öl“ jetzt beim Grundbuchstaben statt hinter Z

**Verschlüsselte Backups mit App-Sperre** ([f87504d](https://github.com/inventory69/simple-notes-sync/commit/f87504d))
- Mit eingeschalteter App-Sperre konnte ein verschlüsseltes Backup als leere Datei enden, ohne nach dem Passwort zu fragen. Die Passwortabfrage erscheint jetzt nach dem Entsperren, und das Backup wird geschrieben

**Eigene Fassung bei einem Konflikt behalten** ([756d1d6](https://github.com/inventory69/simple-notes-sync/commit/756d1d6))
- „Meine behalten“ löst den Konflikt jetzt auch auf deinen anderen Geräten, selbst wenn dort zuletzt bearbeitet wurde

**Notizen auf einem Gerät verschoben, auf dem anderen bearbeitet** ([29e67ac](https://github.com/inventory69/simple-notes-sync/commit/29e67ac))
- Verschiebst du eine Notiz auf einem Gerät in einen anderen Ordner und bearbeitest sie auf einem anderen, bleibt deine Bearbeitung jetzt auch erhalten, wenn beim Sync die Verbindung abbricht. Haben beide Geräte den Text geändert, wählst du die Fassung

**Notizen auf einem Gerät gelöscht, auf dem anderen bearbeitet** ([d4d54ac](https://github.com/inventory69/simple-notes-sync/commit/d4d54ac), [3d2842f](https://github.com/inventory69/simple-notes-sync/commit/3d2842f))
- Löschst du eine Notiz auf einem Gerät endgültig und bearbeitest sie auf einem anderen, bevor beide synchronisiert haben, bleibt deine Bearbeitung jetzt erhalten, und die Notiz kommt mit dem neuen Text zurück

**Endgültig gelöschte Notizen tauchen wieder auf** ([4d02fb9](https://github.com/inventory69/simple-notes-sync/commit/4d02fb9))
- Bricht die Verbindung ab, während eine endgültig gelöschte Notiz vom Server entfernt wird, erscheint sie nicht mehr erneut auf deinem Gerät. Wurde sie inzwischen auf einem anderen Gerät bearbeitet, bleibt diese Bearbeitung erhalten
- Vom Server wiederhergestellte Notizen bleiben da, auch wenn noch eine ältere Löschung gewartet hat

**Vom Server wiederherstellen mit „Ersetzen“** ([ef05f97](https://github.com/inventory69/simple-notes-sync/commit/ef05f97))
- Die App prüft jetzt zuerst, ob auf dem Server Notizen liegen. Gibt es dort keine oder ist er nicht lesbar, bleiben die Notizen auf deinem Gerät
- Der Dialog nennt die Sicherheitskopie nur noch beim Wiederherstellen aus einer Datei, denn nur dann wird eine angelegt

**Wechsel von Server oder Sync-Ordner** ([718f56f](https://github.com/inventory69/simple-notes-sync/commit/718f56f), [0e5ed26](https://github.com/inventory69/simple-notes-sync/commit/0e5ed26))
- Eine kurz vor dem Wechsel bearbeitete Notiz wird hochgeladen, wenn ihr Text am neuen Ort noch der zuletzt synchronisierte ist. Du wählst nur dann eine Fassung, wenn beide Texte geändert wurden
- Nimmst du deine Notizen nicht mit, zählt die Warnung vor noch nicht hochgeladenen Notizen auch solche mit offenem Konflikt

**Bilder in Ordnern, die nur auf diesem Gerät liegen** ([f7d0baf](https://github.com/inventory69/simple-notes-sync/commit/f7d0baf))
- Bilder aus Ordnern mit der Einstellung „Nicht synchronisieren (nur dieses Gerät)“ werden nicht mehr hochgeladen. Bilder, die früher dorthin gelangt sind, werden vom Server entfernt, sobald keine synchronisierte Notiz sie mehr verwendet

**Sync-Meldungen in deiner Sprache** ([a370aa0](https://github.com/inventory69/simple-notes-sync/commit/a370aa0))
- Einige Meldungen beim Sync und beim Wiederherstellen erschienen in jeder Sprache auf Deutsch. Sie sind jetzt übersetzt
- Danke an [@Hyphonical](https://github.com/Hyphonical) für die Meldung!

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43), hamburger2048
- **Italienisch** (100%): [@redenfire](https://github.com/redenfire)
- **Norwegisch Bokmål** (100%): [@xdpirate](https://github.com/xdpirate)
- **Russisch** (100%): PONYATIN, draskold
- Die neuen Texte dieses Releases gibt es vorerst auf Englisch, Deutsch, Italienisch, Norwegisch, Russisch und Chinesisch, die anderen Sprachen folgen mit dem nächsten Update

---

## [2.27.0] - 2026-12-17

### ✨ Neue Funktionen

**Neues Design als Standard** ([a5a2458](https://github.com/inventory69/simple-notes-sync/commit/a5a2458))
- Der neue Editor und die neue Notizliste sind keine Beta mehr und bei allen eingeschaltet. Hast du das neue Design selbst ausgeschaltet, bleibt es aus
- Zurück zum alten Design geht es unter Einstellungen → Anzeige
- Auch das Listen-Widget hat jetzt die ruhigeren Kartenfarben des neuen Designs

**Neues App-Icon** ([e5d1b3d](https://github.com/inventory69/simple-notes-sync/commit/e5d1b3d))
- Das Icon zeigt eine Notiz, deren Umriss aus den zwei Sync-Pfeilen besteht. Es ist auch klein gut zu erkennen

### 🐛 Bug-Fixes

**Server oder Sync-Ordner wechseln** ([262db2e](https://github.com/inventory69/simple-notes-sync/commit/262db2e), [caef7c7](https://github.com/inventory69/simple-notes-sync/commit/caef7c7))
- Ein neuer Server oder Sync-Ordner gilt, sobald du den Wechsel bestätigst. Bis dahin nutzen Syncs im Hintergrund weiter den alten
- Nimmst du deine Notizen mit, lädt der nächste Sync die hoch, die am neuen Ort fehlen. Bei Notizen, die dort schon liegen, bleibt die neuere Fassung. Weicht eine gerade bearbeitete Notiz dort ab, wählst du die Fassung
- Das gilt auch, nachdem du ein Backup mit anderen Server-Einstellungen wiederhergestellt hast
- Bilder werden mit dem ersten Sync nach dem Wechsel hochgeladen
- Lädst du deine Notizen vom Server und ein Download schlägt fehl, holt der nächste Sync diese Notiz nach

**Zurück zu einer offenen Notiz** ([7fdb349](https://github.com/inventory69/simple-notes-sync/commit/7fdb349), [301a1ec](https://github.com/inventory69/simple-notes-sync/commit/301a1ec), [be169c9](https://github.com/inventory69/simple-notes-sync/commit/be169c9), [d1d3465](https://github.com/inventory69/simple-notes-sync/commit/d1d3465))
- Beendet Android die App im Hintergrund, machst du dort weiter, wo du warst. Ungespeicherte Änderungen sind noch da, auch wenn das automatische Speichern aus ist
- Eine neue oder geteilte Notiz, die schon gespeichert war, wird wieder geöffnet, statt ein zweites Mal angelegt zu werden

**Sehr lange Notizen** ([d1a0f97](https://github.com/inventory69/simple-notes-sync/commit/d1a0f97))
- Verlässt du den Editor mit einer sehr langen Notiz oder einem langen geteilten Text, schließt sich die App nicht mehr

**Checklisten-Einträge mit Unterpunkten verschieben** ([350ae80](https://github.com/inventory69/simple-notes-sync/commit/350ae80))
- Ziehst du einen Eintrag mit Unterpunkten nach oben oder unten, ändern sich unterwegs keine Häkchen mehr

**Verschlüsselte Backups unter Android 7** ([f9327d5](https://github.com/inventory69/simple-notes-sync/commit/f9327d5))
- Verschlüsselte Backups lassen sich auch unter Android 7 erstellen und wiederherstellen. Die Dateien passen auch zu neueren Android-Versionen

**Fehlende Server-Zugangsdaten** ([ad7fbb6](https://github.com/inventory69/simple-notes-sync/commit/ad7fbb6), [96e1c9c](https://github.com/inventory69/simple-notes-sync/commit/96e1c9c))
- Die Einstellungs-Übersicht zeigt an, wenn die Server-Zugangsdaten fehlen, etwa nach dem Umzug auf ein neues Handy
- Aktualisierst du direkt von v2.16.1 oder älter, fragt die App einmal neu nach deinen Server-Zugangsdaten. Deine Notizen und noch nicht synchronisierte Änderungen bleiben erhalten

### 🌍 Übersetzungen

- **Französisch** (76 %): Arka Khorchidian

---

## [2.26.0] - 2026-12-15

### ✨ Neue Funktionen

**Einstellungen in Gruppen** ([ba90b9c](https://github.com/inventory69/simple-notes-sync/commit/ba90b9c), [a592ed7](https://github.com/inventory69/simple-notes-sync/commit/a592ed7), [fdee037](https://github.com/inventory69/simple-notes-sync/commit/fdee037), [b4a3b5b](https://github.com/inventory69/simple-notes-sync/commit/b4a3b5b))
- Alle Einstellungs-Screens folgen dem Aufbau des Hauptmenüs: Einträge stehen in Gruppen beisammen, und Aktionen wie Backup oder „Verbindung testen“ sind Zeilen statt großer Buttons
- Anzeige zeigt je Gruppe die wichtigsten Optionen, der Rest liegt hinter einer aufklappbaren Zeile „Erweitert“
- Der Papierkorb hat seine Aufbewahrungsdauer ganz oben, sie lässt sich also auch bei leerem Papierkorb ändern
- Über-Screen und Mitwirkende sehen genauso aus. Die Mitwirkenden-Liste ergänzt fehlende Leute und verlinkt auf GitHub oder Weblate
- Der Über-Screen hat einen Liberapay-Eintrag, außer in der Google-Play-Version

**Google-Keep-Import mit eigenem Screen** ([635a750](https://github.com/inventory69/simple-notes-sync/commit/635a750), [2ff6aeb](https://github.com/inventory69/simple-notes-sync/commit/2ff6aeb), [5580d32](https://github.com/inventory69/simple-notes-sync/commit/5580d32), [af1c88c](https://github.com/inventory69/simple-notes-sync/commit/af1c88c))
- Der Import läuft nicht mehr über eine Kette von Dialogen, sondern auf einem Screen: ZIP wählen, Optionen setzen, Fortschritt verfolgen, Ergebnis lesen
- Archivierte und gelöschte Keep-Notizen landen im Archiv und im Papierkorb statt in der Hauptliste. Mit „Überspringen“ legt derselbe Export ein zweites Mal keine Kopien an
- Große Exporte gehen viel schneller: 3.000 Notizen brauchen Sekunden statt Minuten
- Abbrechen beendet den Import, und ein fehlgeschlagener Import zeigt sich als fehlgeschlagen, mit Button zum erneuten Versuch

**Code aus der Vorschau kopieren** ([a9ab59c](https://github.com/inventory69/simple-notes-sync/commit/a9ab59c))
- Ein Tipp auf Inline-Code in der Markdown-Vorschau kopiert ihn, Codeblöcke haben einen Kopieren-Button
- Danke an Crime Wave für die Idee!

**Editor im neuen Design** ([99b87bc](https://github.com/inventory69/simple-notes-sync/commit/99b87bc), [949bc0f](https://github.com/inventory69/simple-notes-sync/commit/949bc0f), [30fd08c](https://github.com/inventory69/simple-notes-sync/commit/30fd08c))
- Zurück beim Bearbeiten führt erst in den Lesemodus, ein zweites Zurück verlässt die Notiz. Das gilt für Notizen, die im Lesemodus öffnen
- Ein Tipp im Lesemodus setzt den Cursor an die getippte Stelle, auch weiter unten nach Tabellen und Bildern
- Lange Notizen mit vielen Tabellen oder Code-Stellen scrollen und öffnen die Tastatur flüssig
- Danke an [@Fs00](https://github.com/Fs00) für die Idee! ([#131](https://github.com/inventory69/simple-notes-sync/discussions/131))

**Widgets und Notizliste** ([6c42d57](https://github.com/inventory69/simple-notes-sync/commit/6c42d57), [ec8a6e5](https://github.com/inventory69/simple-notes-sync/commit/ec8a6e5), [482db22](https://github.com/inventory69/simple-notes-sync/commit/482db22), [e12d456](https://github.com/inventory69/simple-notes-sync/commit/e12d456), [6d6facb](https://github.com/inventory69/simple-notes-sync/commit/6d6facb))
- Mit neuem Design nutzt das Listen-Widget dieselben ruhigeren Kartenfarben wie die App
- Das Plus-Menü des Listen-Widgets zeigt für die Einstellungen ein Zahnrad statt einer Beschriftung
- Die Vorschauen in der Widget-Auswahl sind im hellen und im dunklen Modus lesbar
- Die Notizliste scrollt hinter die Navigationsleiste, statt darüber aufzuhören
- Neues Design: Während eines Syncs drehen sich Pfeile in der Wolke statt eines Rings drumherum

### 🐛 Bug-Fixes

**Sync mit Servern mit mehreren Adressen** ([e53ecc7](https://github.com/inventory69/simple-notes-sync/commit/e53ecc7), [7611f30](https://github.com/inventory69/simple-notes-sync/commit/7611f30))
- Der automatische Sync überspringt keinen Server mehr, dessen Name auf mehrere Adressen zeigt, wenn die erste nicht erreichbar ist, etwa wegen eines veralteten IPv6-Eintrags. „Verbindung testen“ ging schon vorher
- Danke an [@pljones](https://github.com/pljones) für den Fix! ([#188](https://github.com/inventory69/simple-notes-sync/pull/188))

**Gelöschte Notizen aus einem Backup** ([9e1fde3](https://github.com/inventory69/simple-notes-sync/commit/9e1fde3))
- Eine endgültig gelöschte Notiz, die du aus einem lokalen Backup wiederherstellst, bleibt in der App. Der nächste Sync lädt sie wieder hoch, und sie kommt auch auf deinen anderen Geräten zurück
- Mit „Ersetzen“ und „Duplikate überschreiben“ gilt das auch für Notizen, die noch im Papierkorb liegen. Wurde ihr Ordner gelöscht, kommt er mit zurück
- Nach „Ersetzen“ übernehmen wiederhergestellte Notizen auch neuere Fassungen vom Server

**Ordner löschen und wiederherstellen** ([8b543c7](https://github.com/inventory69/simple-notes-sync/commit/8b543c7), [882ea13](https://github.com/inventory69/simple-notes-sync/commit/882ea13), [2884d8d](https://github.com/inventory69/simple-notes-sync/commit/2884d8d))
- Löschst du einen Ordner samt Notizen, liegen die Notizen auch auf deinen anderen Geräten im Papierkorb. Fehlt so eine Notiz auf einem Gerät schon, liegt sie dort nach dem nächsten Sync im Papierkorb
- „Rückgängig“ nach dem Löschen holt Notizen und Ordner auf allen Geräten zurück, auch wenn dazwischen schon ein Sync lief
- Eine Notiz, die du in einem anderswo gelöschten Ordner bearbeitest oder anlegst, bleibt in der Liste. Der Ordner steht dort, bis seine letzte Notiz weg ist
- Hat ein anderes Gerät den Ordner umbenannt oder die Notiz verschoben, zieht deine bearbeitete Notiz mit an den neuen Platz. Eine dort neu angelegte Notiz hält den alten Ordner sichtbar
- Dein Text bleibt erhalten, wenn ein anderes Gerät gleichzeitig die Notiz verschiebt oder ihren Ordner löscht. Haben beide Geräte den Text geändert, wählst du die Fassung
- Eine endgültig gelöschte Notiz bleibt gelöscht, auch wenn auf dem Server noch eine alte Kopie in einem anderen Ordner lag
- Mit „Ersetzen“ und „Duplikate überschreiben“ kommt ein gelöschter Ordner aus einem Backup auch auf deinen anderen Geräten zurück. Ein Ordner, den du vor dem Backup gelöscht und später neu angelegt hast, bleibt erhalten
- Löschst du eine gerade verschobene Notiz endgültig, verschwindet auch die Kopie in ihrem alten Ordner vom Server
- Eine Notiz, die du vor dem nächsten Sync in einen vom Sync ausgeschlossenen Ordner und zurück verschiebst, bleibt auf allen Geräten

**Notizen in einen anderen Ordner verschieben** ([997dc3b](https://github.com/inventory69/simple-notes-sync/commit/997dc3b))
- Eine verschobene Notiz zeigt keinen Konflikt mehr, wenn im selben Sync eine andere Notiz aus ihrem alten Ordner hochgeladen wird

**Markierter Text in der Vorschau** ([9b4eb98](https://github.com/inventory69/simple-notes-sync/commit/9b4eb98))
- Drehen oder Aufklappen schließt die App nicht mehr, wenn in der Markdown-Vorschau Text über mehrere Absätze markiert ist

**Abstand an der obersten Widget-Karte** ([630d3e4](https://github.com/inventory69/simple-notes-sync/commit/630d3e4))
- Unter Android 14 und älter bekommt die oberste Karte im Listen-Widget nach einem Update keinen zusätzlichen Abstand mehr
- Danke an [@lincomax](https://github.com/lincomax) für die Meldung und die Idee mit dem Zahnrad! ([#167](https://github.com/notedav/notedav-android/issues/167))

**Notizen importieren** ([9708b65](https://github.com/inventory69/simple-notes-sync/commit/9708b65), [32b4658](https://github.com/inventory69/simple-notes-sync/commit/32b4658), [5467afa](https://github.com/inventory69/simple-notes-sync/commit/5467afa), [32e731b](https://github.com/inventory69/simple-notes-sync/commit/32e731b))
- „Ersetzen“ lässt eine Notiz in ihrem Ordner, statt sie in die Hauptliste zu verschieben. Das gilt auch für den Import aus Dateien und vom Server
- Mit „Ersetzen“ überschreiben sich zwei gleiche Notizen in einem Import nicht mehr gegenseitig Farbe, Anheftung und Labels
- Nicht lesbare Keep-Dateien werden in der App-Sprache erklärt

**Deutsche Texte** ([a42b168](https://github.com/inventory69/simple-notes-sync/commit/a42b168))
- Vier Texte zeigen ihr schließendes Anführungszeichen wieder

**Docker-Server-Setup** ([3931160](https://github.com/inventory69/simple-notes-sync/commit/3931160))
- Das Docker-Setup im Repository läuft mit hacdias/webdav v6. Die Server-Doku erklärt, wie ein bestehendes Setup umzieht

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)** (100%): hamburger2048
- **Italienisch** (99%): [@redenfire](https://github.com/redenfire)
- **Norwegisch Bokmål** (100%): [@xdpirate](https://github.com/xdpirate)
- **Russisch** (100%): PONYATIN, [@disfated](https://github.com/disfated) / Yury Pavlovsky
- **Ukrainisch** (46%): draskold
- Die neuen Texte dieses Releases gibt es vorerst auf Englisch, Deutsch, Russisch, Chinesisch und Norwegisch, die anderen Sprachen folgen mit dem nächsten Update

---

## [2.25.0] - 2026-11-20

### ✨ Neue Funktionen

**In-App-Updates in der Google-Play-Version** ([337de82](https://github.com/inventory69/simple-notes-sync/commit/337de82))
- Die Version aus Google Play bietet eine neue Version einmal direkt in der App an. Der Download erscheint unter dem Sync-Banner, danach öffnet ein Knopf „Neu starten“ die neue Version
- Die Prüfung läuft nur auf dem Hauptbildschirm, eine offene Notiz wird also nie unterbrochen
- Das betrifft nur die Google-Play-Version. Die Builds für F-Droid, IzzyOnDroid und GitHub enthalten keine Play-Bibliotheken und verhalten sich wie bisher
- Die Funktion greift ab dem nächsten Update, weil die App dafür erst diese Version braucht

### 🐛 Bug-Fixes

**Sync mit Nutstore** ([d52593f](https://github.com/inventory69/simple-notes-sync/commit/d52593f))
- Das Bearbeiten einer bestehenden Notiz auf Nutstore (Jianguoyun) endet nicht mehr im Sync-Konflikt. Nutstore lehnt die Versionsprüfung beim Hochladen ab, deshalb prüft die App jetzt, ob die Notiz auf dem Server unverändert ist, und lädt sie ohne diese Prüfung hoch
- Eine Änderung von einem anderen Gerät wird weiterhin als Konflikt erkannt
- Danke an [@tianyi-peng1](https://github.com/tianyi-peng1) für die Meldung und den Test des Fixes! ([#182](https://github.com/notedav/notedav-android/issues/182))

---

## [2.24.0] - 2026-11-16

### ✨ Neue Funktionen

**Unterpunkte in Checklisten** ([b9853ae](https://github.com/inventory69/simple-notes-sync/commit/b9853ae), [0d31150](https://github.com/inventory69/simple-notes-sync/commit/0d31150))
- Checklisten-Einträge lassen sich eine Ebene einrücken. Ein Oberpunkt und seine Unterpunkte werden gemeinsam sortiert, gezogen und über die Trennlinie verschoben
- Ein abgehakter Oberpunkt hakt seine Unterpunkte mit ab, ein wieder geöffneter Unterpunkt öffnet seinen Oberpunkt
- Notizkarten, beide Widgets, der PDF-Export und das Teilen zeigen die Einrückung. Google-Keep-Importe behalten ihre Unterpunkte
- Die Markdown-Dateien auf dem Server führen Unterpunkte vorerst ohne Einrückung, damit ältere App-Versionen sie behalten
- Danke an [@ASFHU](https://github.com/ASFHU) für die Idee! ([#71](https://github.com/inventory69/simple-notes-sync/discussions/71))

**Formatieren im Editor** ([3494365](https://github.com/inventory69/simple-notes-sync/commit/3494365), [f657f73](https://github.com/inventory69/simple-notes-sync/commit/f657f73), [48b595f](https://github.com/inventory69/simple-notes-sync/commit/48b595f))
- Ein zweiter Tipp auf Fett, Kursiv, Durchgestrichen oder Code entfernt die Formatierung, statt ein weiteres Zeichenpaar einzufügen
- Neues Design: Die schwebende Formatierleiste ist flacher und bewegt sich mit der Tastatur, wenn sie auf- oder zugeht
- Neues Design: Ein Tipp, der in der Leseansicht nur eine Textauswahl aufhebt, startet nicht mehr das Bearbeiten
- Neues Design: Ist der Wortzähler aus, verschwindet auch die Zeile „Bearbeitet“ im Editor
- Danke an [@hgwebs4](https://github.com/hgwebs4) ([#179](https://github.com/notedav/notedav-android/issues/179), [#180](https://github.com/notedav/notedav-android/issues/180)) und [@Fs00](https://github.com/Fs00) ([#131](https://github.com/inventory69/simple-notes-sync/discussions/131)) für das Feedback!

**Checklisten-Einträge hinzufügen (Beta)** ([b82c263](https://github.com/inventory69/simple-notes-sync/commit/b82c263), [016ca6d](https://github.com/inventory69/simple-notes-sync/commit/016ca6d))
- Im neuen Design fügt ein runder Knopf unten Einträge hinzu, das Sortieren wandert ins Menü
- Das Sync-Banner hat unter dem Suchfeld denselben Abstand wie die Karten

### 🐛 Bug-Fixes

**Notizen bleiben beim Speichern heil** ([d648553](https://github.com/inventory69/simple-notes-sync/commit/d648553), [52bf9ef](https://github.com/inventory69/simple-notes-sync/commit/52bf9ef), [99c8d05](https://github.com/inventory69/simple-notes-sync/commit/99c8d05))
- Eine Notiz wird in einem Schritt geschrieben, ein voller Speicher oder ein Beenden der App während des Speicherns hinterlässt keine leere Notiz mehr
- Schlägt das Speichern fehl, meldet der Editor das und versucht es beim nächsten Speichern erneut
- Änderungen aus der Liste, dem Papierkorb und dem Widget gelten für den zuletzt gespeicherten Stand der Notiz

**Sync behält jede Änderung** ([42e0e14](https://github.com/inventory69/simple-notes-sync/commit/42e0e14), [99c8d05](https://github.com/inventory69/simple-notes-sync/commit/99c8d05))
- Eine Änderung, die gespeichert wird, während ein Sync dieselbe Notiz hochlädt, bleibt erhalten und geht mit dem nächsten Sync hoch
- Bringt ein Sync eine neuere Fassung, während die Notiz offen ist, zeigt das nächste Speichern einen Konflikt, statt die Server-Fassung zu ersetzen

**Verschieben auf Apache und Nextcloud** ([60921ae](https://github.com/inventory69/simple-notes-sync/commit/60921ae), [9f435c6](https://github.com/inventory69/simple-notes-sync/commit/9f435c6))
- Beim Verschieben einer Notiz oder Umbenennen eines Ordners bleibt die Notiz auf Servern erhalten, die beim Hochladen die Version prüfen, etwa Apache und Nextcloud
- Nach dem Rückgängigmachen einer Ordner-Löschung bleiben dessen Notizen an ihrem Platz und landen beim nächsten Sync nicht mehr im Papierkorb

**Widgets** ([e2fd022](https://github.com/inventory69/simple-notes-sync/commit/e2fd022), [5208be6](https://github.com/inventory69/simple-notes-sync/commit/5208be6))
- Zwei schnell abgehakte Einträge bleiben beide abgehakt
- Sehr lange Notizen lassen die Widgets nicht mehr leer

**Sehr lange Wörter** ([264d5d2](https://github.com/inventory69/simple-notes-sync/commit/264d5d2))
- Ein eingefügtes sehr langes Wort ohne Leerzeichen, etwa ein Base64-Block, beendet die App nicht mehr, und Notizen mit so einem Wort öffnen normal

**Einstellungen und Ordner** ([839eb61](https://github.com/inventory69/simple-notes-sync/commit/839eb61), [5a2f1ab](https://github.com/inventory69/simple-notes-sync/commit/5a2f1ab), [b82c263](https://github.com/inventory69/simple-notes-sync/commit/b82c263))
- Ein schneller Doppeltipp auf Zurück in einem Einstellungs-Screen hinterlässt keinen leeren Screen mehr
- Der Markdown-Bereich zeigt den Ordnerpfad, den der Sync wirklich nutzt
- Lange Ordnertitel halten Abstand zur Notizzahl und zum Auswahlkästchen

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)** (99%): hamburger2048
- **Russisch** (99%): PONYATIN, [@disfated](https://github.com/disfated) / Yury Pavlovsky
- Die neuen Texte dieses Releases gibt es vorerst auf Englisch und Deutsch, die anderen Sprachen folgen mit dem nächsten Update

---

## [2.23.0] - 2026-11-14

### ✨ Neue Funktionen

**Neues Design (Beta)** ([aa2cc31](https://github.com/inventory69/simple-notes-sync/commit/aa2cc31))
- Ein neues Design für Editor und Notizliste, standardmäßig aus. Einschalten unter **Einstellungen → Anzeige → Neues Design (Beta)**, derselbe Schalter führt zurück zum bisherigen Design
- Rückmeldungen gern in Diskussion [#131](https://github.com/inventory69/simple-notes-sync/discussions/131)

**Editor als schlichtes Blatt (Beta)** ([2297211](https://github.com/inventory69/simple-notes-sync/commit/2297211), [e4c44c8](https://github.com/inventory69/simple-notes-sync/commit/e4c44c8), [4ae9739](https://github.com/inventory69/simple-notes-sync/commit/4ae9739))
- Titel und Text stehen ohne umrandete Felder und Beschriftungen auf einem Blatt und bleiben beim Wechsel zwischen Lesen und Bearbeiten an ihrem Platz
- Ein Tipp auf den Text startet das Bearbeiten an der angetippten Zeile. Links, Bilder und Checkboxen behalten ihre eigene Funktion
- Bei offener Tastatur wandert der Titel in die Leiste, so zeigen auch kleine Bildschirme deutlich mehr von der Notiz
- Die Formatierungsleiste schwebt über der Tastatur und lässt sich in den Editor-Einstellungen ausschalten. Bild einfügen liegt dann im Menü
- Das leere Titelfeld lässt sich mit der Einstellung **Titelfeld** ausblenden. **Titel hinzufügen** im Menü holt es für eine einzelne Notiz zurück
- Wortzahl, Bearbeitungszeit und Checklisten-Fortschritt teilen sich eine Zeile unter dem Titel
- Danke an [@Fs00](https://github.com/Fs00), [@funnyspiders](https://github.com/funnyspiders), [@Adnan4744](https://github.com/Adnan4744) und [@siddhnarhari](https://github.com/siddhnarhari) für die Ideen! ([#131](https://github.com/inventory69/simple-notes-sync/discussions/131))

**Notizliste mit Suchfeld und Sync-Knopf (Beta)** ([0e23ec6](https://github.com/inventory69/simple-notes-sync/commit/0e23ec6), [b8095a2](https://github.com/inventory69/simple-notes-sync/commit/b8095a2), [7cefecf](https://github.com/inventory69/simple-notes-sync/commit/7cefecf))
- Oben steht dauerhaft ein Suchfeld, das leer den App- oder Ordnertitel zeigt. Das Filtersymbol darin öffnet die Filter-Chips
- Farbige Karten sind dezenter, ein Pin in der Ecke markiert angepinnte Notizen, und Karten zeigen ein Sync-Symbol nur, wenn eine Notiz nicht synchronisiert ist
- Sync-Status und manueller Sync sind ein Wolken-Knopf mit einem Ring während des Syncs. Ein Tipp öffnet den Sync-Status mit **Jetzt synchronisieren**
- Das Sync-Fortschrittsbanner ist eine schmale Pille mit einer Fortschrittslinie

**Ruhigere Einstellungen** ([b26d182](https://github.com/inventory69/simple-notes-sync/commit/b26d182), [9b8e091](https://github.com/inventory69/simple-notes-sync/commit/9b8e091))
- Jede Einstellungsgruppe ist eine Karte mit Trennlinien, Auswahl-Chips werden zu Segment-Schaltern, und die Farbschema-Auswahl zeigt Farbpunkte mit Namen
- Englische und deutsche Einstellungsnamen beginnen nicht mehr mit einem Emoji
- TalkBack liest die Optionen der Schriftgröße mit Namen vor

**Ruhigere Übergänge** ([1a7d2e4](https://github.com/inventory69/simple-notes-sync/commit/1a7d2e4))
- Nur der obere Bildschirm bewegt sich, der darunter bleibt stehen. Der Editor zoomt beim Öffnen leicht herein, Einstellungen gleiten von rechts herein
- Beim Öffnen einer Notiz im dunklen Theme blitzt es nicht mehr schwarz auf

### 🐛 Bug-Fixes

**Farbsortierung folgt der Palette** ([aeb4ccc](https://github.com/inventory69/simple-notes-sync/commit/aeb4ccc))
- Die Sortierung nach Farbe folgt der Reihenfolge der Palette, Notizen ohne Farbe kommen zuletzt, für Notizen und Ordner. Der Richtungsschalter ist dabei ausgegraut
- Danke an [@funnyspiders](https://github.com/funnyspiders) für die Meldung! ([#131](https://github.com/inventory69/simple-notes-sync/discussions/131))

**Sync stellt einen fehlenden Sync-Ordner wieder her** ([e53bd15](https://github.com/inventory69/simple-notes-sync/commit/e53bd15))
- Fehlt der Sync-Ordner auf dem Server, etwa nachdem der Server unter derselben Adresse neu aufgesetzt wurde, legt der Sync ihn an und lädt alle Notizen und Bilder im selben Lauf neu hoch
- Uploads, die trotzdem scheitern, erscheinen als Warnung, etwa „3 Notizen nicht hochgeladen"

**Wiederherstellen mit Einstellungen für einen anderen Server** ([f600f36](https://github.com/inventory69/simple-notes-sync/commit/f600f36))
- Wechselt eine Backup-Wiederherstellung auf einen anderen Server, Ordner oder Nutzer, startet der Sync dort frisch. Werden die Einstellungen des aktuellen Servers wiederhergestellt, bleibt der Sync-Stand erhalten

**Editor** ([2297211](https://github.com/inventory69/simple-notes-sync/commit/2297211))
- Der Editor behält seinen Modus beim Drehen des Bildschirms
- Keine Lücke mehr unter der Formatierungsleiste

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)**: hamburger2048 hat den Zertifikatsdialog aktualisiert
- Neue und geänderte Texte gibt es vorerst auf Englisch und Deutsch, die anderen Sprachen folgen mit dem nächsten Update

---

## [2.22.0] - 2026-11-13

### ✨ Neue Funktionen

**Erledigte Checklistenpunkte in Vorschauen ausblenden** ([547114f](https://github.com/inventory69/simple-notes-sync/commit/547114f))
- Neue Anzeige-Einstellung „Erledigte in Vorschauen ausblenden“, standardmäßig aus
- Ist sie an, zeigen Notizkarten in Listen- und Rasteransicht, das Listen-Widget und das kompakte Notiz-Widget nur offene Punkte, gefolgt von einer Zeile „+N erledigt“. Das gilt für jede Sortierung der Checkliste
- Das volle Notiz-Widget zeigt weiterhin alle Punkte
- Danke an [@lincomax](https://github.com/lincomax) für den Wunsch! ([#118](https://github.com/notedav/notedav-android/issues/118))

### 🐛 Bug-Fixes

**Sync mit Servern, die ungewöhnliche Ordnerlisten senden** ([6348645](https://github.com/inventory69/simple-notes-sync/commit/6348645))
- Manche WebDAV-Server wiederholen in ihren Ordnerlisten ein Attribut. Die App hat dann die ganze Liste verworfen, eine frische Installation konnte keine Notizen herunterladen. Solche Listen werden jetzt normal gelesen
- Danke an [@glock24](https://github.com/glock24) für die Meldung! ([#175](https://github.com/notedav/notedav-android/issues/175))

**Widgets bleiben nach dem Abhaken auf Stand** ([c47e6a0](https://github.com/inventory69/simple-notes-sync/commit/c47e6a0))
- Abhaken in einem Notiz-Widget aktualisiert jetzt auch das Listen-Widget und weitere Widgets mit derselben Notiz
- Notizen in lokalen Ordnern werden beim Abhaken im Widget nicht mehr als „wartet auf Upload“ markiert

**Widget-Updates lassen die App nicht mehr hängen** ([e71747e](https://github.com/inventory69/simple-notes-sync/commit/e71747e))
- Widgets werden jetzt im Hintergrund aktualisiert, die App bleibt dabei bedienbar

**Offline Gelöschtes landet im richtigen Sync-Ordner** ([2db5784](https://github.com/inventory69/simple-notes-sync/commit/2db5784), [6f0f0e1](https://github.com/inventory69/simple-notes-sync/commit/6f0f0e1))
- Eine Notiz, die ohne Serververbindung gelöscht wurde, wird jetzt im Sync-Ordner entfernt, in dem sie gelöscht wurde, auch wenn zwischendurch auf einen anderen Server oder Sync-Ordner gewechselt wurde
- Das gilt auch für Ordner, die mit „Vom Server entfernen“ vom Sync ausgeschlossen wurden: ein gleichnamiger Ordner in einem anderen Sync-Ordner bleibt unberührt

**Klarere Worte im Zertifikatsdialog** ([a20e404](https://github.com/inventory69/simple-notes-sync/commit/a20e404))
- Der Dialog spricht jetzt vom „Fingerabdruck des Zertifikats“ und ist so nicht mit der Fingerabdruck-Entsperrung zu verwechseln
- Tippfehler „Rükgängig“ im Editor behoben

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)** (99%): [@heretic43](https://github.com/heretic43)
- **Norwegisch Bokmål** (99%): [@xdpirate](https://github.com/xdpirate)
- **Russisch** (99%): PONYATIN
- **Persisch** ist dank Mohammad Lotfi mit 5% gestartet. Ab 40% kommt es in die App

---

## [2.21.0] - 2026-10-25

### ✨ Neue Funktionen

**Selbstsignierte Zertifikate** ([0ce8894](https://github.com/inventory69/simple-notes-sync/commit/0ce8894))
- Lehnt Android das Server-Zertifikat ab, zeigt **Verbindung testen** in den Server-Einstellungen es mit Aussteller, Gültigkeit und SHA-256-Fingerabdruck des Zertifikats an, einer Prüfsumme, die das Zertifikat eindeutig kennzeichnet. Stimmt sie mit der auf dem Server überein, akzeptiert **Vertrauen** genau dieses Zertifikat für diesen Server, auch wenn der Hostname nicht passt
- Android prüft jedes Zertifikat zuerst. Zertifikate von Let's Encrypt oder einer installierten CA funktionieren wie bisher
- Jeder Server behält sein eigenes akzeptiertes Zertifikat. Ändert es sich, zeigt der nächste Verbindungstest das neue an und weist auf die Änderung hin
- Zertifikatsfehler haben eigene Meldungen. Der Server-Status zeigt „Zertifikat nicht vertrauenswürdig“, und Hintergrund-Syncs führen den Fehler im Sync-Status-Dialog auf
- Der [Schnellstart](QUICKSTART.md#4-self-signed-certificates) beschreibt beide Möglichkeiten: das Zertifikat in der App akzeptieren oder die eigene CA auf dem Handy installieren. Für eine CA, die Zertifikate automatisch erneuert, etwa Caddy oder step-ca, ist die CA die bessere Wahl

**Bearbeitungsdatum ändert sich nur mit dem Inhalt** ([85ec47c](https://github.com/inventory69/simple-notes-sync/commit/85ec47c))
- Verschieben in einen anderen Ordner, Anheften, Einfärben oder Archivieren ändert nicht mehr das Datum auf der Karte oder die Position beim Sortieren nach Datum
- Als Bearbeitung zählen Änderungen an Titel, Text oder Checklisten-Einträgen, im Editor, in Widgets und aus Markdown-Dateien
- Notizen aus früheren Versionen behalten ihr bisheriges Datum. Die Desktop-App zeigt mit ihrem nächsten Update dasselbe Datum
- Danke an Ludo für die Meldung!

**Checkbox-Symbole in Notizkarten und Widgets** ([30e73ca](https://github.com/inventory69/simple-notes-sync/commit/30e73ca))
- Checklisten-Vorschauen in der Notizliste zeigen Checkbox-Symbole statt des ☑️-Emojis, erledigte Einträge sind gedimmt
- Das Listen-Widget und das gesperrte Notiz-Widget zeigen Checkbox-Zeichen mit gedimmten erledigten Einträgen, im Listen-Widget zusätzlich durchgestrichen
- Danke an [@lincomax](https://github.com/lincomax) für den Wunsch! ([#118](https://github.com/notedav/notedav-android/issues/118))

### 🐛 Bug-Fixes

**Editor-Menü bei offener Tastatur** ([5468d15](https://github.com/inventory69/simple-notes-sync/commit/5468d15))
- Bei offener Tastatur war das Editor-Menü abgeschnitten, Archivieren und Löschen fehlten. Die Tastatur schließt sich jetzt, bevor das Menü öffnet
- Danke an [@lincomax](https://github.com/lincomax) für die Meldung! ([#114](https://github.com/notedav/notedav-android/issues/114))

---

## [2.20.2] - 2026-10-22

### 🐛 Bug-Fixes

**Sync funktioniert wieder mit Baïkal und ähnlichen Servern** ([38d89a4](https://github.com/inventory69/simple-notes-sync/commit/38d89a4))
- Manche WebDAV-Server, darunter Baïkal, schicken auf eine kurze Statusanfrage Daten mit, wo keine erlaubt sind. Die App las dann die nächste Antwort auf derselben Verbindung falsch, und der Sync brach mit „Unexpected status line“ ab
- Statusanfragen bekommen jetzt eine eigene Verbindung, die direkt nach der Antwort geschlossen wird. Der Sync braucht keine zusätzlichen Requests, und es bleibt keine ungenutzte Verbindung offen
- Danke an Dirk für die Meldung und fürs Testen!

---

## [2.20.1] - 2026-10-12

### ⚡ Performance-Verbesserungen

**Weniger Akkuverbrauch, während das Handy schläft** ([f70be44](https://github.com/inventory69/simple-notes-sync/commit/f70be44))
- Die App schließt ungenutzte Serververbindungen jetzt am Ende jedes Syncs und beim Wechsel in den Hintergrund, statt sie auslaufen zu lassen
- Das hilft vor allem bei Servern, die Keepalives senden, wie dem empfohlenen hacdias/webdav, und wenn die Akkuoptimierung für die App aus ist: Das WLAN wacht nicht mehr wegen einer offenen Verbindung auf
- Laufende Requests bleiben unberührt, und der Sync braucht keine zusätzlichen Requests

---

## [2.20.0] - 2026-10-11

### ✨ Neue Funktionen

**Sync pausiert, wenn ein anderes Gerät den Ordner verschlüsselt hat** ([6ffc8f5](https://github.com/inventory69/simple-notes-sync/commit/6ffc8f5), [86da522](https://github.com/inventory69/simple-notes-sync/commit/86da522), [ef67630](https://github.com/inventory69/simple-notes-sync/commit/ef67630))
- Vorbereitung auf die kommende optionale Ende-zu-Ende-Verschlüsselung ([#9](https://github.com/notedav/notedav-android/issues/9)). Diese Version verschlüsselt selbst noch nichts
- Eine spätere Version wird den Sync-Ordner auf einem Gerät verschlüsseln können. Eine Version, die ihn nicht lesen kann, würde weiter unverschlüsselte Notizen in den verlassenen Ordner schreiben und dabei „synchronisiert“ melden, und eine Wiederherstellung vom Server würde die lokalen Notizen entfernen, bevor sie irgendetwas Lesbares findet. Wer jetzt aktualisiert, dessen Gerät hält dann sicher an
- Jeder Sync prüft jetzt zuerst, ob der Sync-Ordner auf einem anderen Gerät verschlüsselt wurde. Wenn ja, pausiert der Sync und am Server ändert sich nichts: kein Hochladen, Herunterladen oder Löschen, auch keine Markdown-Dateien und Bilder. Die Notizen bleiben auf dem Gerät, Änderungen bleiben erhalten. Die Pause hebt sich selbst auf, sobald die Verschlüsselung wieder ausgeschaltet ist oder du zu einem anderen Ordner oder Server wechselst
- Aktionen, die außerhalb eines Syncs auf den Server zugreifen, prüfen genauso: Wiederherstellen vom Server, Ordner vom Server entfernen, der Markdown-Sync, „Vergleichen“ und „Server-Fassung nehmen“ bei einem Konflikt, der Verbindungstest und der Import-Assistent
- Der Sync-Status-Dialog zeigt „Sync pausiert“ mit Erklärung und „Erneut versuchen“, das Badge zählt mit, und eine einzelne Benachrichtigung meldet den Beginn
- Die Desktop-App macht es seit v0.15.0 genauso. Ein Sync ohne Änderungen braucht jetzt eine Anfrage mehr (vier statt drei)

**Lesemodus für Checklisten** ([062b8f8](https://github.com/inventory69/simple-notes-sync/commit/062b8f8))
- Checklisten lassen sich wie Textnotizen mit dem Augen-/Stift-Symbol in der Toolbar in einen Lesemodus schalten. Dort sind die Texte nicht bearbeitbar, Ziehgriffe, Eintragsmenü und die Hinzufügen-Leiste ausgeblendet, und ein Tipp irgendwo auf eine Zeile hakt sie ab
- Eine neue Anzeige-Einstellung öffnet vorhandene Checklisten im Lesemodus (standardmäßig aus)
- Danke an [@oliyoup](https://github.com/oliyoup) für den Wunsch! ([#156](https://github.com/notedav/notedav-android/issues/156))

### 🐛 Bug-Fixes

**Keep-Import machte aus geteilten Notizen eine Liste von E-Mail-Adressen** ([ed32e5b](https://github.com/inventory69/simple-notes-sync/commit/ed32e5b))
- Google Takeout listet die Mitwirkenden einer Notiz in deren HTML-Datei. Hatte das JSON keine Checkliste, las der Import diese Liste als Checklisten-Einträge, auch bei Textnotizen. Geteilte Textnotizen kamen als Checkliste mit den E-Mail-Adressen der Mitwirkenden an, ihr Text ging verloren
- Der Text kommt jetzt aus dem JSON, wann immer er dort steht. Importierte Checklisten verlieren außerdem Keeps Aufzählungszeichen und dekodieren Entities wie `&auml;`
- Danke an [@jpsnyder](https://github.com/jpsnyder) für den Bericht! ([#162](https://github.com/notedav/notedav-android/issues/162))

### 📚 Dokumentation

- Die Doku ist gegen die aktuelle App neu geschrieben und jetzt nur noch auf Englisch: README, Schnellstart und vier Anleitungen zu Funktionen, Sync, Backup und Fehlersuche. Die deutsche README ist ein kurzer Einstieg
- Die Server-Einrichtung in README und Schnellstart nutzt jetzt `config.yml`. Die alten `.env`-Schritte funktionierten nicht mehr

### 🌍 Übersetzungen

- **Italienisch** (100%): [@redenfire](https://github.com/redenfire)
- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43)
- **Norwegisch Bokmål** (100%): [@xdpirate](https://github.com/xdpirate)
- **Russisch** (99%): [@disfated](https://github.com/disfated) / Yury Pavlovsky
- **Brasilianisches Portugiesisch** ist dank Rafael auf 36% gewachsen. Ab 40% kommt es in die App

---

## [2.19.0] - 2026-09-29

### ⚠️ Gut zu wissen

- **Verschlüsselte Backups nutzen ein neues Format.** Ein mit Passwort erstelltes Backup aus 2.19.0 lässt sich nur mit 2.19.0 oder neuer wiederherstellen. Unverschlüsselte Backups aus 2.19.0 lassen sich in älteren Versionen weiter einspielen, dann aber ohne Bilder. Alle älteren Backups lassen sich weiterhin wiederherstellen
- **Markdown-Dateien mit eigenem Namen werden umbenannt.** Eine im Markdown-Editor unter eigenem Dateinamen angelegte Datei heißt nach dem ersten Sync wie der Titel der Notiz. Links in Obsidian oder ähnlichen Programmen, die auf den alten Namen zeigen, brechen dabei

### ✨ Neue Features

**Ein Sync-Status-Dialog, der sagt, was zu tun ist** ([decdf93](https://github.com/inventory69/simple-notes-sync/commit/decdf93), [af73f00](https://github.com/inventory69/simple-notes-sync/commit/af73f00), [d94557b](https://github.com/inventory69/simple-notes-sync/commit/d94557b))
- Das Hilfe-Symbol neben dem Sync-Status zeigte nur einen Zähler und eine Symbol-Legende. Konflikte und gescheiterte Syncs tauchten dort nicht auf, und nichts schlug einen nächsten Schritt vor
- Jetzt öffnet es einen Sync-Status-Dialog: wann der letzte Sync geklappt hat, Karten für einen gescheiterten Sync, Konflikte und fehlende Dateien mit antippbaren Notiztiteln, ein Button zum erneuten Versuchen und Sprünge in die Server- und Sync-Einstellungen und ins Aktivitätsprotokoll. Die Symbol-Legende bleibt als einklappbarer Abschnitt
- Ein kurzer Netzaussetzer wirkt nicht mehr wie ein Notfall. Der Dialog sagt „Sync gerade nicht möglich" und weist darauf hin, dass die Notizen auf dem Gerät bleiben. Erst wenn ein Sync scheitert und seit über einem Tag keiner durchgekommen ist, erscheint eine rote Karte „Länger nicht synchronisiert", nach derselben Regel wie die Warnung im Hintergrund
- Das Badge am Symbol zählt jetzt auch Konflikte und einen Sync, der seit über einem Tag scheitert, und jede Problem-Benachrichtigung öffnet direkt den Dialog

### 🐛 Bug-Fixes

**Backups mit vielen Bildern ließen die App abstürzen** ([b1bbaee](https://github.com/inventory69/simple-notes-sync/commit/b1bbaee))
- Jedes Bild steht im Backup als Base64, und die ganze Datei entstand mehrfach im Speicher. Auf einem Gerät mit kleinem Heap reichten 40 Bilder für einen Absturz wegen Speichermangels, zurück blieb eine leere Datei. Die Wiederherstellung las die ganze Datei genauso in den Speicher
- Backups werden jetzt als Stream geschrieben und gelesen, ein Bild nach dem anderen. Unverschlüsselte Backups behalten ihr JSON-Format. Verschlüsselte Backups nutzen ein neues Format in Blöcken (SNE2: AES-256-GCM über 64-KiB-Blöcke, 600.000 PBKDF2-Iterationen), weil AES-GCM unter Android beim Verschlüsseln den ganzen Klartext puffert
- Scheitert ein Backup trotzdem, zeigt die App eine Meldung statt abzustürzen und löscht die leere Datei
- Danke an die Person, die den Absturz in einer Google-Play-Rezension gemeldet hat!

**Drehen des Bildschirms machte aus einem verschlüsselten Backup ein unverschlüsseltes** ([d6a7388](https://github.com/inventory69/simple-notes-sync/commit/d6a7388))
- Wurde das Gerät gedreht oder der Dunkelmodus umgeschaltet, während der Speichern-Dialog offen war, vergaß der Backup-Bildschirm, dass „Backup verschlüsseln" an war, und schrieb ein unverschlüsseltes Backup, ohne nach einem Passwort zu fragen
- Die Wahl bleibt jetzt erhalten, und ein Abbruch im Passwort-Dialog löscht die Datei, die der Speichern-Dialog schon angelegt hatte

**Backup-Bilder verloren in Release-Builds ihren Namen** ([2bd6efb](https://github.com/inventory69/simple-notes-sync/commit/2bd6efb))
- Seit 2.12.0 benannte R8 in Release-Builds ein Feld um, der Bildname stand deshalb unter „a" statt „name". Ein solches Backup brachte in einem Build mit anderem Mapping die Notiz ohne ihr Bild zurück
- Der Name wird jetzt als „name" geschrieben und „a" weiter gelesen, ältere Backups behalten ihre Bilder

**Wiederherstellung überspringt unsichere Bildnamen** ([fa216a5](https://github.com/inventory69/simple-notes-sync/commit/fa216a5))
- Ein manipuliertes Backup konnte einen Bildnamen wie `../../shared_prefs/x.xml` verwenden und die App Dateien außerhalb ihres Bilderordners anlegen lassen (vorhandene Dateien wurden nie überschrieben). Solche Namen werden jetzt mit einer Warnung übersprungen

**Am Server fehlende Notizen leeren nicht mehr die App** ([fa2d207](https://github.com/inventory69/simple-notes-sync/commit/fa2d207))
- Die Löscherkennung stoppte nur, wenn alle synchronisierten Notizen am Server fehlten. Fehlten 49 von 50, landeten 49 im Papierkorb, und Notizen, die schon im Papierkorb lagen, wurden endgültig gelöscht
- Der Sync löscht jetzt nichts mehr, sobald mehr als die Hälfte der synchronisierten Notizen fehlt (ab zehn Notizen), und schreibt den Grund ins Aktivitätsprotokoll. Wer weniger Notizen hat, kann sie weiter alle über die Weboberfläche löschen
- Sync-Ordner wechseln und Wiederherstellen vom Server setzen die Server-Caches jetzt auf dieselbe Weise zurück. Die Wiederherstellung behielt bisher die alte Zeit des letzten erfolgreichen Syncs
- Das ist die Vorarbeit für die Ende-zu-Ende-Verschlüsselung ([#9](https://github.com/notedav/notedav-android/issues/9))

**Eine alte Markdown-Kopie überschrieb neuere Notizen** ([0a2ec08](https://github.com/inventory69/simple-notes-sync/commit/0a2ec08))
- Mit Markdown-Auto-Sync wurde eine Notiz, die sich nur am Server geändert hatte, etwa am Desktop, zurückgedreht: Der Download holte die neue Fassung, danach übernahm der Markdown-Import die ältere eigene Kopie der App und lud sie wieder hoch. Eine Geräteuhr, die ein paar Sekunden hinter dem Server lag, reichte dafür
- Selbst geschriebene Kopien erkennt die App jetzt an ihrem E-Tag, und ein erzwungener Import setzt einen vorherigen Sync voraus

**Notizen aus einem Markdown-Editor landeten im Papierkorb** ([6488a04](https://github.com/inventory69/simple-notes-sync/commit/6488a04), [660cfb8](https://github.com/inventory69/simple-notes-sync/commit/660cfb8), [1e891b1](https://github.com/inventory69/simple-notes-sync/commit/1e891b1))
- Eine neue .md-Datei aus einem Editor wie Obsidian wurde in der App zur Notiz, ihre JSON kam aber nie am Server an, und der nächste Sync schob sie in den Papierkorb. Änderungen im Editor erreichten andere Geräte ebenfalls nie
- Dateien ohne Notiz-ID bekamen bei jedem Import eine neue ID, jede Bearbeitung, jede Wiederherstellung und jedes weitere Gerät erzeugte so eine Dublette. Der erste Import schreibt die ID jetzt ins Frontmatter der Datei
- Eine solche Datei heißt nach dem nächsten Export wie der Titel der Notiz, siehe „Gut zu wissen" oben

**Jede Umbenennung ließ eine weitere Markdown-Kopie zurück** ([9f58828](https://github.com/inventory69/simple-notes-sync/commit/9f58828))
- Der Markdown-Export benannte die Datei nach dem aktuellen Titel und merkte sich den alten nie. Umbenennungen, Ordnerwechsel und importierte Editor-Dateien hinterließen Kopien derselben Notiz, Markdown-Editoren zeigten Notizen doppelt oder dreifach, und eine Änderung an einer veralteten Kopie wurde als Änderung importiert
- Der Export merkt sich jetzt die Datei jeder Notiz und löscht die alte, nachdem er geprüft hat, dass sie wirklich zur Notiz gehört. Ein einmaliger Aufräumlauf entfernt vorhandene Reste, aber nur in eindeutigen Fällen: Dateien ohne ID, fremde IDs und die einzige Kopie einer Notiz bleiben liegen

**Gescheiterte Markdown- und Bild-Exporte blieben unsichtbar** ([be1e08c](https://github.com/inventory69/simple-notes-sync/commit/be1e08c), [51e8072](https://github.com/inventory69/simple-notes-sync/commit/51e8072))
- Eine Markdown-Kopie oder ein Bild, dessen Upload scheiterte, landete nur im Log. Die Notizen waren synchron, jeder weitere Sync sah sauber aus, während die Datei am Server fehlte
- Offene Export-Probleme stehen jetzt mit lesbarem Grund im Sync-Banner und im Sync-Status-Dialog (auch 409, 413 und 507), und der nächste Sync versucht genau diese Dateien erneut, ohne auf eine Bearbeitung zu warten
- Ein Sync im Hintergrund zeigt beim ersten Auftreten eine leise Warnung, und ein erneuter Versuch, der nur fehlende Dateien überträgt, meldet „Fehlende Dateien übertragen" statt „Nichts zu syncen"

### 🎨 UI-Verbesserungen

**Abwählen scrollt zum Eintrag statt nach oben** ([49a08df](https://github.com/inventory69/simple-notes-sync/commit/49a08df))
- Das Abwählen eines Eintrags scrollte die Checkliste immer an den Anfang, auch wenn der Eintrag weit unten landete, und man sah nie, wo er hinging
- Die Liste scrollt jetzt mit derselben Schnitt-und-Gleit-Bewegung zur neuen Position des Eintrags. Ziele nahe am Anfang landen weiter ganz oben, ein Eintrag, der schon sichtbar ist, wächst einfach an seinem Platz wieder auf. Die Einstellung heißt jetzt „Zum abgewählten Eintrag scrollen"

**Benachrichtigungen standardmäßig nur bei Problemen** ([3523e48](https://github.com/inventory69/simple-notes-sync/commit/3523e48))
- „Nur Fehler und Warnungen" ist jetzt standardmäßig an, ein Sync im Hintergrund meldet keinen Erfolg mehr. Fehler, Warnungen und Konflikte melden sich weiterhin
- Das gilt für jede Installation, in der der Schalter nie angefasst wurde, auch für bestehende. Eine getroffene Wahl, auch eine aus einem Backup, bleibt erhalten

**Die Zurück-Geste in den Einstellungen blendet wieder** ([3e90d23](https://github.com/inventory69/simple-notes-sync/commit/3e90d23))
- Navigation 2.10 animiert die vorausschauende Zurück-Geste mit einer Skalierung, die nicht zum Überblenden im Rest der Einstellungen passte

### 🔧 Technische Verbesserungen

**Toolchain und Bibliotheken auf aktuellem Stand** ([7589dcf](https://github.com/inventory69/simple-notes-sync/commit/7589dcf), [3397cf1](https://github.com/inventory69/simple-notes-sync/commit/3397cf1), [c2f7b80](https://github.com/inventory69/simple-notes-sync/commit/c2f7b80), [b904296](https://github.com/inventory69/simple-notes-sync/commit/b904296), [d6cda9c](https://github.com/inventory69/simple-notes-sync/commit/d6cda9c))
- Gradle 9.7.1, Android Gradle Plugin 9.4.1 mit eingebautem Kotlin, Kotlin 2.4.20, Compose BOM 2026.09.00, OkHttp 5.5.0, Glance 1.2.0, Coil 3.6.3 und kleinere AndroidX-Bumps. compileSdk ist 37, targetSdk bleibt 36
- Die Release-APK ist 3,8 % kleiner als in 2.18.1, und ein Sync braucht weiterhin gleich viele Requests

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43)
- **Russisch** (100%): [@disfated](https://github.com/disfated) / Yury Pavlovsky

---

## [2.18.1] - 2026-09-21

### 🐛 Bug-Fixes

**Ein Widget mit langer Liste riss alle Widgets mit** ([3cf8fc6](https://github.com/inventory69/simple-notes-sync/commit/3cf8fc6), [e51b5fe](https://github.com/inventory69/simple-notes-sync/commit/e51b5fe), [9e9f25c](https://github.com/inventory69/simple-notes-sync/commit/9e9f25c), [c113ccc](https://github.com/inventory69/simple-notes-sync/commit/c113ccc))
- Ein Widget, dessen RemoteViews den Binder-Puffer des Launchers sprengen, zeichnet nicht einfach nichts. AppWidgetService wirft eine TransactionTooLargeException, protokolliert "Widget host dead" und verwirft die Host-Callbacks: Danach aktualisiert sich kein einziges Widget auf dem Homescreen mehr, bis der Launcher neu startet - für die meisten heißt das Neustart des Geräts
- Die Item-Limits lagen weit über diesem Budget. `SizeMode.Responsive` verschärfte das noch, weil es das Layout einmal pro Breakpoint übersetzt und alle sieben Varianten in eine einzige RemoteViews packt, jede Zeile also siebenfach bezahlt wurde. Die Ordnerzeilen über der Notizliste hatten gar kein Limit
- Das Notiz-Widget rendert jetzt in seiner exakten Größe und rendert beim Skalieren neu, statt sechs ungenutzte Layouts mitzuschicken. Ordner und Notizen teilen sich im Listen-Widget ein Budget. Und weil AppWidgetService die RemoteViews aller Widgets eines Hosts in einem Rutsch durch denselben 1-MB-Puffer schickt, ist auch das Budget geteilt: `WidgetPayloadBudget` verteilt 400 KB auf die Zahl der platzierten Widgets und leitet die Zeilenzahl aus den gemessenen Kosten pro Zeile ab. Ein einzelnes Widget rendert damit 42 Listenzeilen, 85 Checklisten-Einträge oder 50 Markdown-Elemente - mehr als die alten festen Grenzen - während mehrere Widgets zusammen im Puffer bleiben
- Die Zahlen stammen aus Messungen auf dem Gerät, nicht aus Schätzungen ([f38aebc](https://github.com/inventory69/simple-notes-sync/commit/f38aebc)): `GlanceAppWidget.compose()` baut exakt die RemoteViews, die `update()` verschickt, `Parcel.dataSize()` darauf liefert also genau den Wert, an dem die Exception hängt. Gegen drei echte Fehlschläge gegengeprüft liegt die Abweichung unter zwei Prozent
- Danke an [@i-gusarov](https://github.com/i-gusarov) für die Meldung!

**Eine bildlastige Notiz ließ ihr Widget still veralten** ([2a7857b](https://github.com/inventory69/simple-notes-sync/commit/2a7857b))
- Das Bildbudget war als Schutz derselben 1-MB-Transaktion dokumentiert, war es aber nie: Bitmaps reisen durch Shared Memory, acht Bilder erzeugen also gar keine große Transaktion. Es greift das Limit von AppWidgetService selbst, sechsmal Bildschirmbreite mal Höhe, und wer es überschreitet bekommt eine IllegalArgumentException - das Widget zeigt weiter den alten Stand, ohne sichtbaren Fehler
- Außerdem wurde das Budget vor dem Dekodieren geprüft, das letzte Bild konnte es also um einen ganzen Decode überschreiten. Geprüft wird jetzt danach, mit dem Alt-Text als Rückfall, und das tatsächlich geltende Limit steht daneben

**Links aus einer Notiz landeten im Task der App** ([c52dae4](https://github.com/inventory69/simple-notes-sync/commit/c52dae4))
- Der Standard-Link-Handler von Compose startet die Activity ohne Flags, eine über einen Notiz-Link geöffnete App landet damit im Task der Notizen-App, sofern sie den Standard-Launch-Mode nutzt. Der Launcher holt danach immer diesen Task nach vorn: Ein Tipp auf das Simple-Notes-Icon zeigte die fremde App statt der Notizen, bis man die Karte aus den Recents wischte
- Links öffnen jetzt in einem eigenen Task, im Editor ebenso wie im Über- und im Mitwirkenden-Bildschirm. Ein Link mit unbekanntem Schema wie `foo://` legt die App außerdem nicht mehr lahm - der alte Handler warf dort, der neue fängt es ab
- Danke an den Melder, der den Fall mit der ARTE-TV-App geschickt hat!

### 🌍 Übersetzungen

- **Norwegisch Bokmål** (100%): [@xdpirate](https://github.com/xdpirate)
- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43)
- **Russisch**: [@disfated](https://github.com/disfated) / Yury Pavlovsky - der String für das Zurücksetzen der Sortierung

---

## [2.18.0] - 2026-09-20

### ✨ Neue Features

**Tabellen sehen aus wie Tabellen** ([39530d0](https://github.com/inventory69/simple-notes-sync/commit/39530d0))
- Der Desktop-Client schreibt Markdown-Tabellen als Pipe-Zeilen, und Android kannte gar keinen Tabellen-Block. Dieselbe Notiz zeigte auf dem einen Gerät ein Raster und auf dem anderen eine Wand aus Strichen. Tabellen werden jetzt als eigener Block erkannt und in der Editor-Vorschau als echtes Raster gezeichnet: Spaltenbreiten aus dem Inhalt gemessen, Spaltenausrichtung, Formatierung innerhalb der Zellen und seitliches Scrollen, wenn die Tabelle breiter ist als der Bildschirm
- Der PDF-Export zeichnet dasselbe Raster und wiederholt die Kopfzeile nach einem Seitenumbruch. Notizkarten und beide Widgets haben keinen Platz für ein Raster, dort wird jede Zeile zu ihren mit " · " verbundenen Zellen zusammengefasst, statt rohe Striche zu zeigen. Im Rohtext-Editor sind die Striche und die Trennzeile gedimmt, damit Struktur als Struktur lesbar bleibt
- Die Werkzeugleiste hat einen Tabellen-Button: Er fügt ein Gerüst mit sichtbaren Platzhaltern ein und hängt eine Zeile an, wenn der Cursor schon in einer Tabelle steht
- Drei bewusste Abweichungen von striktem GFM, alle nach derselben Regel - nie verschlucken, was jemand getippt hat: Eine Trennzeile zählt, sobald eine Zelle eine echte `---`-Zelle ist, Tippen darin zerlegt die Tabelle also nicht mehr in Rohtext; die Spaltenzahl richtet sich nach der breitesten Zeile, eine zusätzliche Zelle fügt damit eine Spalte hinzu statt wegzufallen; eine Zeile, die nur aus Trennern besteht, entfällt
- Danke an [@MrsMinchen](https://github.com/MrsMinchen) für den Wunsch!

**Mit einem Tipp zurück zur Standard-Sortierung** ([0b513c6](https://github.com/inventory69/simple-notes-sync/commit/0b513c6))
- Zurück zum App-Standard hieß: sich merken, dass er „zuletzt geändert, absteigend" ist, und ihn Ordner für Ordner wieder zusammenklicken
- Der Sortier-Dialog hat jetzt einen Standard-Button neben „Schließen". Er erscheint nur, wenn die aktuelle Einstellung vom Standard abweicht, ist also nie ein totes Bedienelement, und er setzt den Ordner zurück, der gerade offen ist

### 🐛 Bug-Fixes

**Markdown-Dateien und Bilder kamen bei manchen Servern nie an** ([c276d4e](https://github.com/inventory69/simple-notes-sync/commit/c276d4e))
- Der Markdown-Ordner und der Bilder-Ordner liegen neben dem Sync-Ordner. Ihre Adresse entstand, indem der Ordnername in der Sync-URL ersetzt wurde. Diese Ersetzung traf jedes Vorkommen, auch das im Hostnamen: Bei einem Server unter `notes.example.com` lief der Markdown-Sync gegen `notes-md.example.com`, eine Adresse, die nie konfiguriert war und meist gar nicht existiert
- Betroffen waren alle, deren Servername mit dem Sync-Ordner beginnt oder deren Pfad ihn enthält (`/notes-archive/`). Markdown-Export, Markdown-Auto-Import und Bildanhänge scheiterten still, der Sync meldete trotzdem Erfolg
- Beide Ordner entstehen jetzt, indem das Suffix an die Sync-Ordner-URL angehängt wird. Host und Pfad können damit nicht mehr verändert werden
- Danke an [@mihanik78189482](https://github.com/mihanik78189482) für die Meldung und die ausführlichen Logs!

**Exportierte Logs konnten die eigene Server-Domain enthalten** ([3d51325](https://github.com/inventory69/simple-notes-sync/commit/3d51325))
- Der Log-Export ersetzte den Hostnamen aus den Einstellungen. Die erfundene Adresse aus dem Fehler oben war eine andere Zeichenkette, also blieb die echte Domain in der Datei und landete in einem öffentlichen Issue
- Jetzt wird jeder Host in einer URL ersetzt, egal welche Adresse die App tatsächlich verwendet hat
- Die Ersetzung gilt nur noch für http- und https-Adressen ([812557f](https://github.com/inventory69/simple-notes-sync/commit/812557f)). Vorher verschluckte sie auch die Content-URIs aus Backup und Import, und eine Provider-Adresse identifiziert niemanden, unterscheidet aber genau einen Restore-Bericht von einem Sync-Bericht

**Eine kaputte Notiz kippt nicht mehr den ganzen Restore** ([61c6ae3](https://github.com/inventory69/simple-notes-sync/commit/61c6ae3))
- Eine einzige unbrauchbare Notiz ließ die Prüfung das komplette Backup ablehnen, ein Restore gab also null von N Notizen zurück. Am härtesten traf es alte Backups: Ein Feld, das es damals noch nicht gab, kam als null hinter einem nicht-nullbaren Typ an und die ganze Datei galt als beschädigt. Ins Log wurde nichts geschrieben, der Restore tat also nichts und es gab nichts zu melden
- Unlesbare Notizen werden jetzt übersprungen und gezählt, ein Restore scheitert nur noch, wenn keine einzige Notiz übrig bleibt, und der Grund landet im Log
- Diese Prüfung läuft vor dem Einspielen der App-Einstellungen, ein gescheiterter Restore kann Server-URL, Zugangsdaten und Sync-Ordner also nicht mehr ersetzt zurücklassen

**Backup und Restore sagen jetzt, was passiert ist** ([bd0804d](https://github.com/inventory69/simple-notes-sync/commit/bd0804d))
- Das Ergebnis stand in einer Statuszeile, die sich nach zwei bis drei Sekunden selbst löschte, und der Grund eines Fehlschlags erreichte die Oberfläche nie. Für die eine Operation, die darüber entscheidet, ob jemand seine Notizen zurückbekommt, ist das zu wenig Information für zu kurze Zeit
- Das Ergebnis bleibt jetzt in einer Karte stehen, bis der Backup-Bildschirm verlassen wird: Anzahl der Notizen bei Erfolg, der Grund bei einem Fehlschlag. Ein Drehen des Geräts überlebt es
- Die Dateiauswahl beim Restore akzeptiert zusätzlich octet-stream und text/plain, dieselbe Liste, die der Import-Bildschirm schon nutzt. Nicht jeder Anbieter meldet application/json für eine .json-Datei, und eine ausgegraute Backup-Datei ist von einer kaputten nicht zu unterscheiden

**Eine Backup-Datei im Import-Assistenten wurde zu einer leeren Notiz** ([91f7948](https://github.com/inventory69/simple-notes-sync/commit/91f7948))
- Eine Backup-Datei, die unter „Dateien vom Gerät auswählen" gewählt wurde, landete beim allgemeinen JSON-Parser. Der fand oben weder Titel noch Inhalt, nahm den Dateinamen als Titel und verwarf die Notizen-Liste: Ein Backup mit 19 Notizen wurde als eine einzige leere Notiz importiert und als „1 importiert, 0 fehlgeschlagen" gemeldet
- Backup-Dateien werden jetzt erkannt und scheitern mit einem Hinweis auf Backup und Wiederherstellung. Der allgemeine Hinweis „die Datei ist möglicherweise beschädigt" wird ausgeblendet, wenn darunter ein konkreter Grund steht, weil er ihm widerspricht

**Ordner ignorierten die Sortierung** ([c5d3b66](https://github.com/inventory69/simple-notes-sync/commit/c5d3b66))
- Der Ordner-Bereich der Hauptansicht stand immer in fester alphabetischer Reihenfolge und ignorierte Sortieroption und Richtung komplett. Ein Umschalten der Richtung bewegte jede Notiz, ließ die Ordner aber unberührt
- Ordner haben weder einen Zeitstempel noch einen Notiztyp, diese Optionen fallen deshalb auf den Namen zurück (wie in Dateimanagern), während Farbe der Palettenreihenfolge folgt. Die Richtung gilt immer, der Umschalter dreht damit sichtbar auch die Ordner

### 🌍 Übersetzungen

- **Norwegisch Bokmål** (100%): [@xdpirate](https://github.com/xdpirate)
- **Russisch** (100%): [@disfated](https://github.com/disfated) / Yury Pavlovsky
- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43)

---

## [2.17.0] - 2026-09-11

### ✨ Neue Features

**Notizen direkt im Homescreen-Widget bearbeiten** ([41b4a5c](https://github.com/inventory69/simple-notes-sync/commit/41b4a5c))
- Ein Tipp auf eine Textnotiz im Widget öffnet eine kleine Bearbeitungskarte über dem Homescreen und speichert die Änderung an Ort und Stelle - ohne Umweg über die App
- Checklisten-Widgets bekommen einen „+"-Button, der auf dieselbe Weise einen neuen Eintrag anhängt
- Der volle Editor bleibt über die Optionsleiste des Widgets erreichbar
- Android-Widgets können kein Textfeld enthalten, deshalb ist die Karte ein transparenter Bildschirm der App selbst. Die Berechtigung „Über anderen Apps einblenden" braucht sie nicht

**Bilder nebeneinander** ([6982982](https://github.com/inventory69/simple-notes-sync/commit/6982982), [808ec94](https://github.com/inventory69/simple-notes-sync/commit/808ec94))
- Bilder, die ohne Leerzeile aufeinander folgen, teilen sich jetzt eine Reihe, statt untereinander zu stehen. Eine Leerzeile, Text dazwischen oder Größen, die zusammen über 100 % kommen, beginnen eine neue Reihe
- Dieselbe Regel gilt in der Editor-Vorschau, auf den Notizkarten, im PDF-Export und in beiden Widgets - eine Notiz sieht überall gleich aus
- Widgets sind nicht mehr auf drei Bilder begrenzt: Bilder werden passgenau verkleinert, und ein Größenbudget ersetzt das feste Limit

### 🐛 Bug-Fixes

**„Automatisch alle X Minuten" hat nie synchronisiert** ([df1fd9e](https://github.com/inventory69/simple-notes-sync/commit/df1fd9e), [227b0ec](https://github.com/inventory69/simple-notes-sync/commit/227b0ec))
- Die Option ließ sich einschalten, aber der periodische Sync verlangte zusätzlich einen alten Auto-Sync-Schalter, der schon in 1.6.0 aus den Einstellungen verschwunden war. Auf jeder Installation, die den alten Wert nicht mitgebracht hatte, wurde nie etwas geplant
- Wer die Option eingeschaltet hat, bekommt jetzt Hintergrund-Syncs im gewählten Intervall - viele zum ersten Mal
- Die 24-Stunden-Warnung „nicht synchronisiert" prüfte denselben Schalter und blieb ebenfalls stumm. Der ausgediente Schalter ist entfernt; Backups, die ihn noch enthalten, lassen sich unverändert wiederherstellen

**Nach einem Gerätewechsel endete der Sync kommentarlos** ([d751e49](https://github.com/inventory69/simple-notes-sync/commit/d751e49), [2ebb992](https://github.com/inventory69/simple-notes-sync/commit/2ebb992))
- Zugangsdaten werden nicht auf ein neues Gerät übertragen. Ein Server ohne sie galt als „nichts zu synchronisieren", der Sync meldete also Erfolg, während nichts passierte
- Jetzt endet er im Fehler-Banner, Hintergrund-Syncs zeigen die Fehler-Benachrichtigung. Die 24-Stunden-Warnung nennt die fehlenden Zugangsdaten, statt einen unerreichbaren Server zu beschuldigen
- Die Server-Einstellungen zeigen einen Hinweis, solange ein Server eingetragen, aber Benutzername oder Passwort leer ist

**Das Passwort konnte in einem Backup landen** ([fe39a52](https://github.com/inventory69/simple-notes-sync/commit/fe39a52), [c633ce7](https://github.com/inventory69/simple-notes-sync/commit/c633ce7))
- War der Schlüsselspeicher des Geräts nicht nutzbar, wurden Benutzername und Passwort unverschlüsselt in die Einstellungsdatei geschrieben - dieselbe Datei, die in Cloud-Backups und Geräteübertragungen landet
- Der unverschlüsselte Notnagel liegt jetzt in einer eigenen Datei, und beide Zugangsdaten-Dateien sind von Backups und Übertragungen ausgenommen
- Lassen sich Zugangsdaten nur unverschlüsselt speichern, sagen die Server-Einstellungen das per Snackbar und mit einer Warnkarte, die bleibt, bis die Verschlüsselung wieder funktioniert. Eine Backup-Wiederherstellung durchläuft dieselbe Prüfung

### 🔧 Technische Verbesserungen

**Zugangsdaten direkt mit dem Android-Keystore verschlüsselt** ([0bd4632](https://github.com/inventory69/simple-notes-sync/commit/0bd4632))
- `androidx.security:security-crypto` ist seit 2025 deprecated. Zugangsdaten werden jetzt mit einem AES-256-GCM-Schlüssel verschlüsselt, der den Schlüsselspeicher des Geräts nie verlässt
- Vorhandene Zugangsdaten ziehen automatisch um; solange der Schlüsselspeicher nicht verfügbar ist, wird nichts gelöscht
- Die alte Bibliothek bleibt nur als Migrationsquelle und entfällt mit 2.20.0

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43) - die Wortzähler-Einstellungen aus 2.16.1
- **Russisch** (94%): [@disfated](https://github.com/disfated) / Yury Pavlovsky - die Strings zu Konflikt-Auflösung und Notiz-Statistik aus 2.16.0, dazu überarbeitete Texte der Sync-Legende

---

## [2.16.1] - 2026-09-09

### 🐛 Bug-Fixes

**Der Wortzähler geht jetzt aus dem Weg** ([9e1c611](https://github.com/inventory69/simple-notes-sync/commit/9e1c611))
- In 2.16.0 kam der Zähler als feste Zeile unter der Notiz. Er kostete auf jeder Notiz 48 dp Schreibfläche, ließ sich nicht abschalten, und die gewählte Einheit war vergessen, sobald der Editor zuging
- Jetzt liegt er als Overlay darüber: Die Pille schwebt über der unteren rechten Ecke des Inhalts, die Höhe der Zeile geht an den Text zurück
- Tippen wechselt Wörter, Zeichen, versteckt - und der Modus bleibt über Notizen hinweg erhalten. Eine weggetippte Pille schrumpft auf einen kleinen Pfeil, statt bei der nächsten Notiz wieder da zu sein
- In den Anzeige-Einstellungen gibt es eine Dreifach-Wahl: immer, nur in der Leseansicht oder aus. Beim Wiedereinschalten wird eine weggetippte Pille zurückgesetzt, sonst käme nur der Pfeil zum Vorschein
- In Checklisten entfällt der Zähler: Eine schwebende Pille liegt über den Einträgen und ihren Ziehgriffen, und die feste Zeile, in der er saß, gibt es nicht mehr
- Nachtrag zu dem in [#126](https://github.com/notedav/notedav-android/issues/126) gewünschten Zähler

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43) - die Strings zu Konflikt-Auflösung, Notiz-Statistik und ordnerübergreifender Suche aus 2.16.0

---

## [2.16.0] - 2026-09-07

### ✨ Neue Features

**Selbst entscheiden, welche Fassung einen Sync-Konflikt überlebt** ([5ad38e3](https://github.com/inventory69/simple-notes-sync/commit/5ad38e3), [803c6de](https://github.com/inventory69/simple-notes-sync/commit/803c6de))
- Eine im Konflikt festhängende Notiz war bisher eine Sackgasse: Sie wurde nie hochgeladen, und Weiterbearbeiten führte nur zurück in denselben Konflikt. Der Editor öffnet jetzt mit einem Banner, das die zwei Auswege anbietet - eigene Fassung behalten oder die des Servers nehmen
- „Vergleichen" holt die Fassung, die gerade auf dem Server liegt, und stellt sie der eigenen gegenüber. „Server-Fassung nehmen" schreibt sofort und sollte deshalb keine Blindentscheidung sein
- Das Sync-Banner zählt Notizen im Konflikt, nicht Konflikt-Ereignisse - eine Notiz, die in einem Lauf zweimal auffällt, ist ein Konflikt, nicht zwei

**Wort- und Zeichenzahl unter der Notiz** ([0bb5120](https://github.com/inventory69/simple-notes-sync/commit/0bb5120), [e8a4805](https://github.com/inventory69/simple-notes-sync/commit/e8a4805))
- Antippen wechselt zwischen Wörtern und Zeichen. Die Anzeige bleibt in der Markdown-Vorschau sichtbar - die Frage „wie lang ist das" ist dort genauso berechtigt wie im Editor ([6d8bd92](https://github.com/inventory69/simple-notes-sync/commit/6d8bd92))
- Danke an [@annny001](https://github.com/annny001) für den Wunsch! (#126)

**Widget-Einstellungen sind ins Plus-Menü umgezogen** ([f67a776](https://github.com/inventory69/simple-notes-sync/commit/f67a776))
- Im Notizlisten-Widget parkte dauerhaft ein Zahnrad in der Ecke und nahm den Notizen Platz weg. Es sitzt jetzt im aufgeklappten Plus-Menü, neben „Textnotiz" und „Checkliste", und das Menü schließt sich beim Öffnen der Einstellungen von selbst
- Dem Header fehlte danach die Zeilenhöhe, die das Zahnrad ihm gegeben hatte - der Titel klebte am oberen Rand. Er hat jetzt seinen eigenen Abstand ([0858e13](https://github.com/inventory69/simple-notes-sync/commit/0858e13))
- Die Einstellung „Widget-Titel ausblenden" versprach weiterhin, das Zahnrad werde stattdessen oben schwebend angezeigt. Dieses Zahnrad gibt es nicht mehr - die Beschreibung sagt jetzt, was wirklich passiert
- Danke an [@lincomax](https://github.com/lincomax) für den Wunsch! (#119)

### 🐛 Bug-Fixes

**Eine auf zwei Geräten geänderte Notiz wurde still überschrieben** ([0856be9](https://github.com/inventory69/simple-notes-sync/commit/0856be9))
- Wer als Zweiter synchronisierte, gewann. Der Upload ging blind hinaus und überschrieb eine auf einem anderen Gerät gemachte Änderung, bevor der Download sie überhaupt zu sehen bekam - die unterlegene Fassung war spurlos weg
- Bevor jetzt irgendetwas geschrieben wird, vergleicht der Sync den Stand des Servers mit dem, was dieses Gerät zuletzt gesehen hat. Hat der Server sich bewegt, wird die Notiz als Konflikt markiert und **nichts hochgeladen**. Jeder Fall, der sich nicht sicher entscheiden lässt - kein gemerkter Stand, ein fehlgeschlagenes Ordner-Listing - lässt den Upload laufen wie bisher: ein blockierter Upload wäre schlimmer als der fehlende Schutz
- Die Prüfung verlässt sich bewusst nicht auf `If-Match`. Der in der Einrichtungsanleitung empfohlene WebDAV-Server wertet Write-Preconditions gar nicht aus und beantwortet eine falsche mit `201` - der Vergleich muss deshalb in der App passieren, mit Daten, die jeder Server liefert
- Eine bereits als Konflikt markierte Notiz wird auch vom nächsten Download nicht mehr überschrieben. Beide Zweige prüften vorher nur auf noch nicht hochgeladene Änderungen, eine markierte Notiz fiel durch und wurde beim folgenden Sync still ersetzt

**Ein Sync, der in einem Konflikt endete, meldete „nichts zu synchronisieren"** ([1547b89](https://github.com/inventory69/simple-notes-sync/commit/1547b89))
- Konflikte kamen in keinem Zweig des Abschluss-Banners vor. Ausgerechnet der Lauf, der eine Entscheidung braucht, meldete damit das Gegenteil der Wahrheit

**Die Suche schaute nur in den Ordner, in dem man gerade stand** ([328c7a6](https://github.com/inventory69/simple-notes-sync/commit/328c7a6))
- Aus einem Ordner heraus zu suchen verbarg jeden Treffer außerhalb - das Gegenteil dessen, wofür eine Suche da ist. Die Suche geht jetzt über alle Ordner, und jeder Treffer zeigt, in welchem Ordner er liegt. Ordner-Kacheln treten während einer Suche zur Seite, damit „Alles auswählen" sie nicht mitnimmt
- Danke an [@Haagel-FR](https://github.com/Haagel-FR) für den Hinweis! (#141)

**Leerzeilen verschwanden aus der Vorschau** ([9623c98](https://github.com/inventory69/simple-notes-sync/commit/9623c98))
- Markdown fasst aufeinanderfolgende Leerzeilen zu einem einzigen Absatztrenner zusammen. In einer Notiz-App ist das falsch: Wer dreimal Enter drückt, will eine Lücke sehen und keine Absatzgrenze. Die erste Leerzeile bleibt der Trenner, jede weitere bleibt erhalten
- Danke an [@J4CKED](https://github.com/J4CKED) für den Wunsch! (#140)

### 🌍 Übersetzungen

- **Spanisch** (52%): [@Kiimby](https://github.com/Kiimby) / Kimby - die Strings zum Umsortieren von Abschnitten und der Wiederherstellungs-Zähler
- **Polnisch** (100%): [@ldvk0](https://github.com/ldvk0)
- **Norwegisch Bokmål** (100%): [@xdpirate](https://github.com/xdpirate)

---

## [2.15.0] - 2026-09-03

### ✨ Neue Features

**Widgets wachsen so weit, wie der Homescreen es zulässt** ([1a67c3e](https://github.com/inventory69/simple-notes-sync/commit/1a67c3e))
- Beide Widgets trugen eine Größengrenze von 530 dp, auf einem Tablet oder einem aufgeklappten Foldable hörten sie also lange vor dem Bildschirmrand auf zu wachsen. Die Grenze ist weg - ziehen lässt sich jetzt so weit, wie der Launcher es erlaubt
- Danke an [@Wuts0n](https://github.com/Wuts0n) für den Pull Request! (#136)

**Polnisch** ([8339409](https://github.com/inventory69/simple-notes-sync/commit/8339409))
- Polnisch war auf Weblate vollständig übersetzt, wurde aber weiterhin aus der APK entfernt und fehlte in der Sprachauswahl. Jetzt ist es dabei und auswählbar
- Die Abdeckungs-Kommentare in `localeFilters` und `locales_config.xml` beschrieben noch den Stand von v2.12.0 und erwähnten pt-rBR und nl nicht; beide sind wieder aktuell

### 🐛 Bug-Fixes

**Speichern ohne Änderung schob die Notiz nach oben** ([78801c6](https://github.com/inventory69/simple-notes-sync/commit/78801c6))
- Der Speichern-Button lief immer durch den vollen Speichervorgang und setzte ein neues Änderungsdatum, auch wenn nichts getippt worden war. Eine Notiz öffnen, lesen und speichern reichte, um sie in einer nach Datum sortierten Liste nach vorne zu schieben - und sie beim nächsten Sync erneut hochzuladen
- Der Button prüft jetzt dasselbe Dirty-Flag, das die Zurück-Geste seit jeher prüft. Sync und Navigation laufen weiterhin, eine von der Autospeicherung geschriebene offene Änderung wird also beim Druck auf Speichern trotzdem hochgeladen
- Danke an [@JavaRaf](https://github.com/JavaRaf) für den Bericht! (#124)

**Zugangsdaten überstanden keinen Gerätewechsel** ([fac2414](https://github.com/inventory69/simple-notes-sync/commit/fac2414))
- Ein Gerätewechsel kopiert die verschlüsselte Zugangsdaten-Datei mit, aber nicht den Hardware-Schlüssel, der sie öffnet - der kann das Gerät nicht verlassen, auf dem er entstanden ist. Die zurückgespielte Datei war dauerhaft unlesbar, und weil nur Erfolge gemerkt wurden, versuchte jeder Zugriff es erneut: acht Fehlversuche pro Sync, 40-69% der gesamten Sync-Zeit, während das Passwort stillschweigend in unverschlüsseltem Speicher landete
- Die App erkennt die tote Datei jetzt, verwirft sie einmal und legt eine neue an. Zusätzlich ist die Datei von Backup und Gerätewechsel ausgenommen, damit sie nicht zurückkommt. Auf einer echten Installation ging das von 53 Fehlern auf 0 und der Sync-Median von 398 ms auf 84,5 ms
- Verworfen wird nur bei einem Entschlüsselungsfehler. Ein vorübergehendes Problem wie eine volle Festplatte gibt für diese Sitzung auf und versucht es beim nächsten Start erneut - nach der Migration hält der verschlüsselte Speicher die einzige Kopie des Passworts

### 🌍 Übersetzungen

- **Polnisch** (100%): [@ldvk0](https://github.com/ldvk0) - eine komplett neue Sprache
- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43)
- **Norwegisch Bokmål** (100%): [@xdpirate](https://github.com/xdpirate)
- **Indonesisch** (100%): [@arifpedia](https://github.com/arifpedia) / Arif Budiman

---

## [2.14.0] - 2026-08-08

### ✨ Neue Features

**Ein Aktivitätsprotokoll, das das Gerät nie verlässt** ([ae27ff2](https://github.com/inventory69/simple-notes-sync/commit/ae27ff2), [40fd353](https://github.com/inventory69/simple-notes-sync/commit/40fd353), [cf449ae](https://github.com/inventory69/simple-notes-sync/commit/cf449ae), [fd15fbe](https://github.com/inventory69/simple-notes-sync/commit/fd15fbe))
- Wenn eine Notiz verschwand, gab es keine Möglichkeit herauszufinden, was mit ihr passiert ist. In den Einstellungen steht jetzt ein Aktivitätsprotokoll: erstellt, bearbeitet, verschoben, in den Papierkorb gelegt, wiederhergestellt - und jeder Sync mit dem Grund, aus dem er startete: ein Speichern, das Widget, ein Pull-to-Refresh, der periodische Job. Es wird lokal geschrieben, nie hochgeladen, und verlässt das Gerät nur, wenn du es selbst teilst
- Jede Zeile sagt, woher die Aktion kam - als Text, nicht nur als Symbol ([fac13a0](https://github.com/inventory69/simple-notes-sync/commit/fac13a0), [96716d4](https://github.com/inventory69/simple-notes-sync/commit/96716d4))

**Bilder: eine Standardgröße und Kopieren aus dem Longpress-Menü** ([3dbd400](https://github.com/inventory69/simple-notes-sync/commit/3dbd400), [8f5ef72](https://github.com/inventory69/simple-notes-sync/commit/8f5ef72))
- Neu eingefügte Bilder nahmen die volle Breite ein und mussten jedes Mal von Hand verkleinert werden. In den Anzeige-Einstellungen steht jetzt eine Standardgröße, mit der neue Bilder starten
- Das Longpress-Menü eines Bildes kann es jetzt kopieren, zusätzlich zu den bisherigen Aktionen

**Digest-Authentifizierung** ([bd009ec](https://github.com/inventory69/simple-notes-sync/commit/bd009ec))
- WebDAV-Server, die keine Basic-Authentifizierung anbieten, funktionieren jetzt. Beide Verfahren werden automatisch ausgehandelt - nichts einzustellen

### 🔒 Datenschutz

**Logs werden gesäubert, bevor sie das Gerät verlassen** ([0d7ce77](https://github.com/inventory69/simple-notes-sync/commit/0d7ce77), [7ec7eff](https://github.com/inventory69/simple-notes-sync/commit/7ec7eff), [7645954](https://github.com/inventory69/simple-notes-sync/commit/7645954), [e7ff37e](https://github.com/inventory69/simple-notes-sync/commit/e7ff37e), [a333dfb](https://github.com/inventory69/simple-notes-sync/commit/a333dfb))
- Ein Debug-Log ist der schnellste Weg, ein Sync-Problem zu beheben, und der einfachste Weg, mehr zu veröffentlichen als beabsichtigt. In der Kopie, die der Teilen-Button herausgibt, sind jetzt Server-Host und -Pfad, Benutzername, Notiztitel, Ordnernamen und Markdown-Dateinamen durch Platzhalter ersetzt. Die Datei auf dem Gerät bleibt vollständig
- Notiz-UUIDs bleiben bewusst stehen: sie identifizieren niemanden und sind der einzige Faden, an dem sich ein Problem über mehrere Logzeilen verfolgen lässt
- Manche Server legen den Klarnamen des Kontoinhabers in den WebDAV-Pfad. Der steht in keiner Titel- oder Ordnerliste und blieb deshalb stehen, bis der Pfad selbst ersetzt wurde - in allen drei Schreibweisen, in denen er auftauchen kann
- Ersetzungen halten sich an Wortgrenzen, ein Ordner namens „Auto" macht aus „Automatischer Upload" also keinen Platzhalterbrei mehr

**Das Sync-Log liest nicht mehr die Post der Nachbarn** ([4088e3d](https://github.com/inventory69/simple-notes-sync/commit/4088e3d))
- Eine einmalige Aufräumroutine schrieb jeden Eintrag des Verzeichnisses *über* den Sync-Ordnern ins Log - fremde Ordnernamen und Dokumenttitel, die mit dieser App nichts zu tun haben und die keine Anonymisierung erkennen kann. Geloggt wird jetzt nur noch die Anzahl
- Danke an David Jany fürs Entdecken in einem Beta-Log

### 🐛 Bug-Fixes

**Ein Ordner, der sich nicht auflisten ließ, sah aus wie eine Löschung** ([9569173](https://github.com/inventory69/simple-notes-sync/commit/9569173))
- Wenn der Server einen Ordner nicht auflisten konnte, fehlten die Notizen darin in der Auflistung - und fehlend liest sich wie gelöscht. Die Notizen lagen unangetastet auf dem Server und landeten lokal im Papierkorb. Die Löschungserkennung läuft jetzt nicht mehr auf einer unvollständigen Auflistung, und bereits falsch markierte Notizen heilen beim nächsten Sync
- Danke an [@daalja](https://github.com/daalja) für den Bericht! (#128)

**Ordnernamen mit Leerzeichen fielen aus der Server-Auflistung** ([68f87d3](https://github.com/inventory69/simple-notes-sync/commit/68f87d3))
- Ein rohes Leerzeichen in der konfigurierten Server-URL erzeugte eine Anfrage, die der Server mit einem Fehler beantwortete, woran der Sync starb. Die URL wird jetzt einmal kanonisiert, was auf die Leitung geht, ist also enkodiert - egal wie sie eingetippt wurde

**Teilen oder Kopieren einer Notiz verlor ihre Bilder** ([46ccccf](https://github.com/inventory69/simple-notes-sync/commit/46ccccf))
- Geteilter und kopierter Notiztext ließ die Bildreferenzen fallen, die empfangende App bekam eine Notiz mit Löchern

**Das Aufräumen eines Ordners versuchte Verzeichnisse zu löschen, die es nicht gab** ([dda9ab2](https://github.com/inventory69/simple-notes-sync/commit/dda9ab2))
- Wenn die letzte Notiz einen Ordner verlässt, entfernt die App das nun leere Verzeichnis vom Server. Ein Verzeichnis, das der Server gar nicht hatte, galt dabei als "leer" und bekam eine Löschanfrage, die nur scheitern konnte - eine pro Aufräumvorgang, jedes Mal ein vergeudeter Roundtrip und eine Warnung im Log, die nach einem echten Problem aussah
- Danke an [@xmichelf](https://github.com/xmichelf) für das Beta-Log, das das ans Licht gebracht hat

**Kleinere**
- Eine fehlende `deletions.json` oder `folders.json` wird als normales Ereignis protokolliert statt als Warnung - in einem Sync-Ordner, in dem noch nichts gelöscht wurde, ist der 404 die erwartete Antwort, und er ersäufte die Warnungen, die etwas bedeuteten ([2b94d28](https://github.com/inventory69/simple-notes-sync/commit/2b94d28))
- Debug-Logs zeigen das Ende eines E-Tags statt seinen Anfang. Manche Server geben jeder Datei dieselben führenden Zeichen, wodurch im Log alle Notizen gleich aussahen ([fc3b980](https://github.com/inventory69/simple-notes-sync/commit/fc3b980))
- Eine tiefe Verzeichnisauflistung ohne verschachtelte Einträge wird nicht mehr für bare Münze genommen ([48ffa8d](https://github.com/inventory69/simple-notes-sync/commit/48ffa8d))
- JSON-Dateien auf dem Server, die keine Notizen sind, bleiben aus der Notiz-ID-Menge heraus ([1fa738f](https://github.com/inventory69/simple-notes-sync/commit/1fa738f))
- Der Retry-Zähler zählte Durchläufe statt Wiederholungen ([d2ca5ae](https://github.com/inventory69/simple-notes-sync/commit/d2ca5ae))
- Sync-Ergebnisse werden für jeden Aufrufer protokolliert, nicht nur für den Hintergrund-Worker ([3b4cf32](https://github.com/inventory69/simple-notes-sync/commit/3b4cf32))
- Das Debug-Log überlebt einen Prozess-Neustart und wird erst gekürzt, wenn es tatsächlich gewachsen ist ([399c1c5](https://github.com/inventory69/simple-notes-sync/commit/399c1c5), [38d97d0](https://github.com/inventory69/simple-notes-sync/commit/38d97d0))

### ⚡ Performance

**Der Sync fragt nicht mehr nach Dingen, die er schon weiß** ([ef54a2b](https://github.com/inventory69/simple-notes-sync/commit/ef54a2b), [6493018](https://github.com/inventory69/simple-notes-sync/commit/6493018), [17d5218](https://github.com/inventory69/simple-notes-sync/commit/17d5218), [79d1ec6](https://github.com/inventory69/simple-notes-sync/commit/79d1ec6), [20a86e1](https://github.com/inventory69/simple-notes-sync/commit/20a86e1))
- Jede Anfrage an einen WebDAV-Server kostet echte Zeit - gegen Nextcloud hinter Cloudflare gemessen etwa eine halbe Sekunde pro Stück. Ein Sync ohne Änderungen verbrauchte davon zehn bis zwölf. Jetzt sind es etwa zwei, und ein gemessener Sync ging von 6,5 auf 4,0 Sekunden
- Die App meldet sich nicht mehr bei jedem einzelnen Sync neu an. Eine Anmeldung pro App-Start reicht, wiederholt wird sie nur bei geänderten Zugangsdaten
- Verzeichnisprüfungen, Ordnerlisten und das Löschprotokoll werden zwischen Syncs gemerkt statt jedes Mal neu erfragt. Notizen zu löschen hat das gemeinsame Protokoll bisher einmal pro Notiz neu geschrieben - jetzt ist es ein Lesen und ein Schreiben
- Eine Prüfung lief bei jedem Sync mit, die nie etwas anderes antworten konnte als "ja, schau auf den Server" - sie ist samt ihrer Anfragen entfernt
- Sind Markdown-Export oder Bilder ausgeschaltet, fasst die App die zugehörigen Ordner gar nicht mehr an. Sind sie an, werden gerade exportierte Dateien nicht mehr heruntergeladen, nur um ihre ID zurückzulesen
- Ordner werden in einem Durchgang geholt statt mit einer Anfrage pro Ordner, sofern der Server das unterstützt
- Eine Notiz in einen Ordner zu verschieben oder einen Ordner umzubenennen lädt die Notiz nicht mehr direkt wieder herunter. Das Verschieben lädt sie auf den neuen Pfad hoch und räumt danach den alten auf - und dieses Aufräumen warf weg, was der Upload gerade gelernt hatte. Ein Ordner-Rename kostete so einen sinnlosen Download pro Notiz darin ([dba25cf](https://github.com/inventory69/simple-notes-sync/commit/dba25cf))
- Das Ordner-Aufräumen greift nicht mehr nach dem Markdown-Spiegel, wenn Markdown abgeschaltet ist ([9924cf4](https://github.com/inventory69/simple-notes-sync/commit/9924cf4))

### 🔧 Technische Verbesserungen

**Eigener WebDAV-Client statt ungepflegter Bibliothek** ([bd009ec](https://github.com/inventory69/simple-notes-sync/commit/bd009ec))
- Der Sync lief über `sardine-android`, das seit Jahren keine Updates mehr bekommt. Ersetzt durch einen kleinen Client direkt auf OkHttp, der genau das abdeckt, was die App braucht: PROPFIND, GET, PUT, DELETE, MKCOL. Nicht mehr
- Alle Server-Workarounds sind unverändert übernommen - Jianguoyun mit seinem 403, bewCloud ohne HEAD, der MKCOL-Fallback. Sie sind jetzt durch Tests gegen einen Mock-Server abgedeckt, was vorher nicht möglich war
- Die App wurde kleiner: Die Abhängigkeit und ihre ProGuard-Regeln sind weg
- **Wenn irgendetwas anders synct als vorher, bitte ein Issue aufmachen.** Dieses Release tauscht genau das Stück der App aus, das mit deinem Server spricht, und keine Testsuite deckt jeden WebDAV-Server da draußen ab

**Schärferes Code-Qualitätsgate** ([61ea842](https://github.com/inventory69/simple-notes-sync/commit/61ea842))
- Die Komplexitätsgrenzen waren über die Zeit angehoben worden, um Bestandscode durchzulassen - damit waren sie auch für neuen Code wirkungslos. Sie stehen wieder auf ihren Zielwerten; die Stellen, die sie noch überschreiten, sind einzeln markiert und werden Release für Release abgebaut

**Ein Build-Typ für Tester** ([6f1c616](https://github.com/inventory69/simple-notes-sync/commit/6f1c616), [572b267](https://github.com/inventory69/simple-notes-sync/commit/572b267), [25b27a8](https://github.com/inventory69/simple-notes-sync/commit/25b27a8), [1fc02a9](https://github.com/inventory69/simple-notes-sync/commit/1fc02a9))
- Beta-Builds sind identisch zu Release-Builds - gleicher Signing-Key, gleiches R8 - und schalten nur Datei-Logging, Sync-Debug-Log und die Entwickleroptionen frei, damit ein Tester ein Log herausgeben kann, ohne nach einem versteckten Schalter zu suchen. Tags mit Suffix veröffentlichen ein Pre-Release und erreichen weder Play noch F-Droid; überholte Pre-Releases werden automatisch aufgeräumt
- Danke an alle, die die Betas dieser Version getestet und Logs geschickt haben

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)** (99 %): [@heretic43](https://github.com/heretic43)
- **Indonesisch** (95 %): Arif Budiman
- **Norwegisch Bokmål** (95 %): [@xdpirate](https://github.com/xdpirate)
- **Russisch** (95 %): PONYATIN
- **Italienisch** (91 %): GVE
- **Französisch** (85 %): Fred
- Niederländisch und brasilianisches Portugiesisch wurden in diesem Release begonnen - danke an Quinten und Rafael. Ausgeliefert werden sie noch nicht: Eine Sprache kommt ab 40 % Übersetzungsgrad in die System-Sprachauswahl, damit niemand nach der Auswahl in einer überwiegend englischen Oberfläche landet. Beide stehen auf [Hosted Weblate](https://hosted.weblate.org/projects/simple-notes-sync/android-app/) offen, wer mithelfen mag

---

## [2.13.1] - 2026-07-25

### 🐛 Bug-Fixes

**Archivieren und Löschen fehlten im Editor-Menü** ([b058088](https://github.com/inventory69/simple-notes-sync/commit/b058088))
- Das Überlaufmenü las seinen State nicht an einer Stelle, die Compose beobachten konnte. Der Abschnitt mit Archivieren und Löschen hing damit an einem veralteten Snapshot und blieb verborgen, bis das Menü einmal geschlossen und wieder geöffnet wurde. Bei ganz neuen Notizen fehlte er komplett, weil die Notiz erst nach dem ersten Autosave auf der Platte liegt. Beide Einträge werden jetzt immer angezeigt; das Löschen einer noch nie gespeicherten Notiz verwirft sie, statt sie in den Papierkorb zu verschieben, und Archivieren speichert sie vorher
- Danke an [@lincomax](https://github.com/lincomax) für die Meldung! (#114)

**Verlassen einer Widget-Notiz führte an die falsche Stelle** ([6fa7257](https://github.com/inventory69/simple-notes-sync/commit/6fa7257))
- Beide Wege aus dem Editor taten dasselbe, wo man landete hing also davon ab, was in „Zuletzt verwendet" noch offen war: Der Pfeil in der Werkzeugleiste konnte in einer anderen Notiz landen, und die System-Zurück-Geste konnte den Editor zurückholen statt zum Startbildschirm zu führen. Der Pfeil öffnet jetzt immer die Notizliste, Zurück verlässt immer die App. In der App oder per Teilen geöffnete Notizen sind unverändert
- Danke an [@lincomax](https://github.com/lincomax) für den Wunsch! (#117)

**„Notiz-Icon zeigen" wurde vom Notizlisten-Widget ignoriert** ([f24909b](https://github.com/inventory69/simple-notes-sync/commit/f24909b))
- Die Anzeige-Einstellung erreichte nur die Notizkarten in der App. Das Widget las seinen eigenen Glance-State und zeigte Typ-Icon und Pin-Markierung weiter an, auch wenn die Einstellung aus war. Es liest jetzt die App-Einstellung und aktualisiert die Widgets, sobald der Schalter umgelegt wird
- Danke an [@lincomax](https://github.com/lincomax) für den Wunsch! (#120)

### 🎨 UI-Verbesserungen

**Ein Kartenlayout für alle Einstellungsbildschirme** ([2f15ce6](https://github.com/inventory69/simple-notes-sync/commit/2f15ce6), [01382d2](https://github.com/inventory69/simple-notes-sync/commit/01382d2))
- Import, Backup, Debug, Sicherheit, Sprache und Über nutzten noch das alte flache Layout, während Anzeige und Sync längst auf Abschnittskarten umgestellt waren. Alle folgen jetzt demselben Muster, die Trennlinien sind weg, und die sieben fast identischen Chip-Reihen fallen zu einer gemeinsamen Komponente zusammen. Abschnittsüberschriften sind zentriert wie die in der Notizliste. Der Server-Bildschirm bleibt unverändert und folgt separat

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43) — alle 15 neuen Strings aus v2.13.0 innerhalb weniger Tage nach dem Release übersetzt

---

## [2.13.0] - 2026-07-25

### ✨ Neue Funktionen

**Gruppierte Einstellungen** ([0a859f0](https://github.com/inventory69/simple-notes-sync/commit/0a859f0), [114ddf3](https://github.com/inventory69/simple-notes-sync/commit/114ddf3), [a22e683](https://github.com/inventory69/simple-notes-sync/commit/a22e683), [3fcdc21](https://github.com/inventory69/simple-notes-sync/commit/3fcdc21))
- Die Anzeige-Einstellungen waren auf 15 Optionsgruppen in einer flachen Liste angewachsen, deren Überschriften nicht mehr zum Inhalt passten. Sie stehen jetzt in vier Karten: Erscheinungsbild, Notizliste, Editor und Bildkomprimierung. Jede Karte sammelt ihren eigenen State ein, ein einzelner Schalter komponiert also nicht mehr den ganzen Bildschirm neu
- Der Markdown-Einstellungsbildschirm bestand aus einem Schalter, einer Ordnerzeile und einem Sync-Button — zu wenig für einen eigenen Bildschirm samt Menükarte. Er wird zum vierten Abschnitt des Sync-Bildschirms, dessen drei bestehende Abschnitte ebenfalls zu Karten werden
- Die Einstellungsübersicht gruppiert ihre zehn Karten unter den Überschriften App, Synchronisation, Daten und Info

**Notizkarten nur mit Titel** ([726b0ab](https://github.com/inventory69/simple-notes-sync/commit/726b0ab), [7cc17ff](https://github.com/inventory69/simple-notes-sync/commit/7cc17ff))
- Eine neue Stufe der Vorschaulänge zeigt in Listen- und Rasteransicht nur noch den Titel, mit passender Option im Notizlisten-Widget. Notizen ohne Titel behalten ihre erste Inhaltszeile im Titelbereich, statt eine leere Karte zu rendern
- Danke an [@iergun71](https://github.com/iergun71) für den Wunsch (Diskussion #110)!

**Zeitstempel und Notiz-Icon ausblenden** ([46c88e7](https://github.com/inventory69/simple-notes-sync/commit/46c88e7))
- Zwei Schalter entfernen die Zeitstempel-Fußzeile und das Typ-Icon aus Listen-, Kompakt- und Rasterkarten. Ohne Fußzeile wandert das Sync-Status-Icon ans Ende der letzten Vorschauzeile, statt hinter dem Auslassungszeichen zu verschwinden
- Danke an [@iu0v1](https://github.com/iu0v1) für die Meldung! (#100)

**Scroll nach oben beim Abwählen ist optional** ([61c9fb6](https://github.com/inventory69/simple-notes-sync/commit/61c9fb6))
- Das Abwählen eines Eintrags scrollte die Checkliste an den Anfang, was Abläufe wie das Reaktivieren von Einträgen auf einer Einkaufsliste stört. Ein Schalter in den Anzeige-Einstellungen schaltet es ab, der Standard bleibt unverändert
- Danke an [@abacus-tabletop-games](https://github.com/abacus-tabletop-games) für die Meldung! (#112)

**Automatisch schrumpfende Rastertitel** ([de05dbf](https://github.com/inventory69/simple-notes-sync/commit/de05dbf))
- Lange Titel im Raster schrumpfen auf 80%, bevor abgekürzt wird; Titel und Vorschautext trennen jetzt Wörter, sodass lange Wörter umbrechen, statt früh in die nächste Zeile zu springen

### 🐛 Bug-Fixes

**Checkboxen verschwanden unter einem Aufzählungspunkt** ([40d4d7c](https://github.com/inventory69/simple-notes-sync/commit/40d4d7c))
- Ein einfacher Aufzählungspunkt direkt über Aufgabenzeilen verschluckte die ganze Checkliste und stellte sie als Aufzählung mit wörtlichem `[ ]` / `[x]` dar — genau die Liste, die der Checklisten-Button der Werkzeugleiste erzeugt. Der Fehler stammt aus v1.9.0 und war in Vorschau, Notizkarten, Widgets und PDF-Export sichtbar, da alle vier denselben Parser nutzen. Die Aufgaben-Regex akzeptiert jetzt auch `*`/`+`-Marker, leere Klammern und fehlenden Text und wird von Vorschau, Live-Formatierung und Tippen geteilt

**Animation beim Abwählen in Checklisten** ([bfd6868](https://github.com/inventory69/simple-notes-sync/commit/bfd6868))
- Abwählen mit Umsortierung über den Trenner hinweg ließ eine Geisterzeile am Rand des Sichtbereichs zurück und drückte die Nachbarn mitten im Scrollen auseinander. Die Zeile animiert ihren Abgang jetzt selbst und klappt an Ort und Stelle zusammen, bevor das Modell übernimmt; das Scrollen nach oben ist ein einziger pixelgenauer Gleitvorgang statt eines sichtbaren Zwei-Phasen-Sprungs. Abgesichert durch bildgenaue instrumentierte Regressionstests

**Widget-Bilder ignorierten die Größe** ([394f40e](https://github.com/inventory69/simple-notes-sync/commit/394f40e))
- Die vier Größenvorgaben hatten im Notiz-Widget keine Wirkung, jedes Bild wurde mit fester Höhe gerendert. Der Standard von 50% entspricht weiterhin der bisherigen Größe, bestehende Notizen sehen also unverändert aus

**Notizlisten-Widget zeigte veraltete Notizen** ([6984c5a](https://github.com/inventory69/simple-notes-sync/commit/6984c5a))
- Das Widget lud seine Notizen außerhalb der neu komponierten Lambda, die Liste blieb also für die gesamte Glance-Sitzung eingefroren — Änderungen nach dem Öffnen einer Notiz aus dem Widget tauchten nie auf

**Fehlendes Bild-Emoji in Widget-Vorschauen** ([f0e42bc](https://github.com/inventory69/simple-notes-sync/commit/f0e42bc))
- Notizen mit Bildern zeigten im Notizlisten-Widget nur ihren (oft leeren) Alt-Text statt des 🖼-Hinweises, den die Notizkarten der App verwenden

---

## [2.12.1] - 2026-07-17

### 🐛 Bug-Fixes

**Text-Widgets zeigten einen Fehler** ([503dc2b](https://github.com/inventory69/simple-notes-sync/commit/503dc2b))
- Jedes Text-Notiz-Widget zeigte in allen Größen Glances Fehler-Layout („Inhalt kann nicht angezeigt werden") statt der Notiz. Die Markdown-Ansicht des Widgets las den Compose-UI-`LocalContext`, den eine Glance-Composition nie bereitstellt. Checklisten-Widgets waren nicht betroffen. Eine detekt-Regel verhindert jetzt, dass der falsche Import per Autovervollständigung zurückkommt

**Fett + kursiv in Markdown** ([052d9eb](https://github.com/inventory69/simple-notes-sync/commit/052d9eb))
- `***Text***` und `___Text___` wurden nie fett-kursiv dargestellt, und ein einzelnes `***` verschob die Marker-Zuordnung für alle folgenden Inline-Tags derselben Zeile, was die ganze Zeile zerlegte. Behoben in Viewer, Widget, HTML-Export und Editor-Live-Vorschau

### 🌍 Übersetzungen

- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43)

---

## [2.12.0] - 2026-07-14

### ✨ Neue Funktionen

**Bildanhänge in Notizen** ([1f88777](https://github.com/inventory69/simple-notes-sync/commit/1f88777), [c67725a](https://github.com/inventory69/simple-notes-sync/commit/c67725a), [c7ce100](https://github.com/inventory69/simple-notes-sync/commit/c7ce100))
- Bilder über die Auswahl einfügen oder direkt aus der Zwischenablage einsetzen; sie werden inline im Editor und in der Vorschau dargestellt, gestützt auf einen inhaltsadressierten Asset-Store mit Komprimierungs-Pipeline

**Formatiertes HTML einfügen** ([c7ce100](https://github.com/inventory69/simple-notes-sync/commit/c7ce100))
- Beim Einfügen aus einer Webseite bleibt die Formatierung erhalten: Überschriften, Listen, Links und Tabellen werden in Markdown umgewandelt statt auf reinen Text reduziert. Das Größenlimit wurde von 200 KB auf 8 MB angehoben und die Umwandlung läuft außerhalb des Main-Threads, sodass große Seiten sauber und ohne Einfrieren des Editors eingefügt werden
- Danke an [@infosundtips](https://github.com/infosundtips) für den Vorschlag und das Testen!

**Bildgröße, Ausrichtung & Viewer** ([b91b522](https://github.com/inventory69/simple-notes-sync/commit/b91b522), [9a02592](https://github.com/inventory69/simple-notes-sync/commit/9a02592))
- Bilder per Menü skalieren und ausrichten, im Vollbild öffnen und EXIF-Metadaten in einem Info-Dialog einsehen; Größe und Ausrichtung werden als Markdown-Tokens gespeichert

**Bild-Synchronisation über WebDAV** ([7461ddb](https://github.com/inventory69/simple-notes-sync/commit/7461ddb), [927d06b](https://github.com/inventory69/simple-notes-sync/commit/927d06b))
- Bild-Assets werden zusammen mit den Notizen synchronisiert, verwaiste Dateien per Garbage Collection entfernt, und Asset-Links zwischen JSON- und Markdown-Mirror-Format übersetzt

**Bilder überall sonst** ([3672f53](https://github.com/inventory69/simple-notes-sync/commit/3672f53), [a839e2a](https://github.com/inventory69/simple-notes-sync/commit/a839e2a), [f8186d9](https://github.com/inventory69/simple-notes-sync/commit/f8186d9), [d528001](https://github.com/inventory69/simple-notes-sync/commit/d528001))
- Der PDF-Export rendert Anhänge unter Beachtung von Größen- und Ausrichtungs-Tokens, Widgets zeigen echte Bitmaps, und Backups enthalten die Anhänge

**Einstellung zur Bildkomprimierung** ([f36877d](https://github.com/inventory69/simple-notes-sync/commit/f36877d))
- Wählbar, wie stark eingefügte Bilder komprimiert werden

**Vorschaumodus als Standard** ([af1e1c3](https://github.com/inventory69/simple-notes-sync/commit/af1e1c3))
- Textnotizen können direkt in der Vorschau statt im Editor geöffnet werden

**Strategien für Kalender-Parsing** ([c27db7f](https://github.com/inventory69/simple-notes-sync/commit/c27db7f), [c3fb84d](https://github.com/inventory69/simple-notes-sync/commit/c3fb84d), [5348771](https://github.com/inventory69/simple-notes-sync/commit/5348771))
- Der Kalender-Export nutzt den geparsten Titel, Ort und die Teilnehmer, und die im Experiment-Screen gewählte Parsing-Strategie bleibt erhalten

**Bilder nativ teilen** ([9f0b1cd](https://github.com/inventory69/simple-notes-sync/commit/9f0b1cd))
- Beim Teilen einer Notiz werden Bilder als native Anhänge mitgegeben statt als Rohtext

### ⚡ Performance

**Schnellerer Papierkorb** ([4afa86a](https://github.com/inventory69/simple-notes-sync/commit/4afa86a))
- Das Löschen im Papierkorb läuft gebündelt, und der Papierkorb öffnet spürbar schneller

### 🐛 Bug-Fixes

**EXIF-Rotation & Seitenverhältnis** ([41a9149](https://github.com/inventory69/simple-notes-sync/commit/41a9149), [d126a6f](https://github.com/inventory69/simple-notes-sync/commit/d126a6f), [9aa8927](https://github.com/inventory69/simple-notes-sync/commit/9aa8927))
- PDF-Export und Vorschau beachten die EXIF-Ausrichtung, behalten bei gedrehten Bildern das korrekte Seitenverhältnis und laden Bilder nach einer Größenänderung neu

**Editor-Feinschliff** ([1a5b0ca](https://github.com/inventory69/simple-notes-sync/commit/1a5b0ca), [30c2ebd](https://github.com/inventory69/simple-notes-sync/commit/30c2ebd), [4a0c561](https://github.com/inventory69/simple-notes-sync/commit/4a0c561))
- Der Cursor landet hinter eingefügtem Link- und Bild-Markdown, der Bild-Info-Button erscheint auch ohne EXIF-Daten, und eingeklappte Bereiche werden pro Ordner gemerkt

**Spanische Akzente** ([eeb847e](https://github.com/inventory69/simple-notes-sync/commit/eeb847e))
- Akzente in den spanischen Sync- und Backup-Strings korrigiert

**Sprachauswahl** ([d3fc8dd](https://github.com/inventory69/simple-notes-sync/commit/d3fc8dd))
- Französisch war vollständig übersetzt, aber nie registriert und tauchte deshalb nie als Auswahl auf; im In-App-Picker für Android 12 und älter fehlten zudem Spanisch, Italienisch, Indonesisch, Norwegisch und Russisch

### 🌍 Übersetzungen

- **Französisch** (93%): Fred, [@carotte31](https://github.com/carotte31)
- **Italienisch** (93%): GVE
- **Chinesisch (vereinfacht)** (93%): [@heretic43](https://github.com/heretic43)
- **Estnisch** (2%): Priit Jõerüüt

**Französisch ist jetzt auswählbar** - es war übersetzt, aber nie in der Sprachauswahl registriert.

**Hindi (5%) und Estnisch (2%) werden noch nicht ausgeliefert.** Eine Sprache wird erst ab 40% Übersetzungsgrad mitgeliefert und in der Auswahl angeboten; darunter wäre die Oberfläche ohnehin fast komplett englisch. Beide bleiben in Weblate und kommen mit, sobald sie die Schwelle reißen - Mithilfe willkommen.

---

## [2.11.0] - 2026-07-06

### ✨ Neue Funktionen

**Notizen archivieren** ([4a306b5](https://github.com/inventory69/simple-notes-sync/commit/4a306b5))
- Notizen aus der Hauptliste ins Archiv verschieben, ohne sie zu löschen; eine eigene Archivansicht erlaubt späteres Wiederherstellen und Verwalten

**Standardfarbe & Cursor-Fokus** ([cfdf542](https://github.com/inventory69/simple-notes-sync/commit/cfdf542))
- Standardfarbe für jede neue Notiz wählen und den Cursor beim Erstellen optional direkt in den Textkörper setzen

**Sortierung je Ordner** ([4437419](https://github.com/inventory69/simple-notes-sync/commit/4437419))
- Jeder Ordner merkt sich seine eigene Sortieroption und -richtung über Neustarts hinweg

**Einstellbare Vorschaulänge** ([43f6eb0](https://github.com/inventory69/simple-notes-sync/commit/43f6eb0))
- Festlegen, wie viele Zeilen Vorschautext Notizen in der Liste anzeigen

**Code-Block in der Markdown-Leiste** ([99af39d](https://github.com/inventory69/simple-notes-sync/commit/99af39d))
- Neuer Leisten-Button fügt beim Bearbeiten einen umschlossenen Code-Block ein

**Vereinheitlichter Wechsel des Sync-Ziels** ([c0ede47](https://github.com/inventory69/simple-notes-sync/commit/c0ede47), [47844b0](https://github.com/inventory69/simple-notes-sync/commit/47844b0), [13be3fa](https://github.com/inventory69/simple-notes-sync/commit/13be3fa), [3ecf658](https://github.com/inventory69/simple-notes-sync/commit/3ecf658))
- Server- und Ordnerwechsel laufen jetzt über ein einziges Gate, das vor dem Wechsel den Umgang mit den Daten bestätigt; der Server-Untertitel zeigt den aktiven Ordner, und der Markdown-Exportordner erscheint als Karte mit Kopier-Aktion

### 🐛 Bug-Fixes

**Markdown-Formatierung im PDF-Export** ([495646f](https://github.com/inventory69/simple-notes-sync/commit/495646f), [41ceb09](https://github.com/inventory69/simple-notes-sync/commit/41ceb09), [0fb65dc](https://github.com/inventory69/simple-notes-sync/commit/0fb65dc))
- Der PDF-Export rendert jetzt echte Markdown-Formatierung statt Rohtext, füllt leere Code-Zeilen, hinterlegt Inline-Code und stellt `snake_case`-Bezeichner nicht mehr kursiv dar
- Danke an [@hoseinhzk](https://github.com/hoseinhzk) für den Bug-Report!

**Passwort-Anzeige neu absichern** ([f32ee55](https://github.com/inventory69/simple-notes-sync/commit/f32ee55))
- Das erneute Anzeigen des gespeicherten Passworts erfordert jetzt erst ein vollständiges Löschen, damit es nach einer Teilbearbeitung nicht ausgespäht werden kann

**Sortier-Flackern & Ersteinrichtungs-Gate** ([c58001a](https://github.com/inventory69/simple-notes-sync/commit/c58001a), [3ebe7d2](https://github.com/inventory69/simple-notes-sync/commit/3ebe7d2))
- Jeder Ordnerbereich sortiert nach seiner eigenen Einstellung, um ein visuelles Flackern zu verhindern, und das Remote-Ziel-Gate wird während der Ersteinrichtung unterdrückt

**Umgang mit Sync-Ordnern** ([d5f606a](https://github.com/inventory69/simple-notes-sync/commit/d5f606a), [ed472a1](https://github.com/inventory69/simple-notes-sync/commit/ed472a1), [0c6e0e9](https://github.com/inventory69/simple-notes-sync/commit/0c6e0e9))
- Der Verbindungstest erkennt einen vorhandenen Markdown-Ordner, der Ordnerwechsel-Dialog bleibt bis zum Abschluss der Wiederherstellung offen, und Ordner-Metadaten werden vor einer REPLACE-Wiederherstellung zurückgesetzt

**Liste & Editor-Feinschliff** ([9dbfd98](https://github.com/inventory69/simple-notes-sync/commit/9dbfd98), [d0a4f9e](https://github.com/inventory69/simple-notes-sync/commit/d0a4f9e), [24a2a5b](https://github.com/inventory69/simple-notes-sync/commit/24a2a5b))
- Der Leerzustand ist scrollbar, damit Pull-to-Refresh funktioniert, unbenannte Notizen füllen den Titel mit einer Inhaltsvorschau, und der Kalenderexport behält den vollständigen Checklisten-Text im Titel

### 🌍 Übersetzungen

- **Italienisch** (48%): GVE
- **Chinesisch (Vereinfacht)** (99%): [@heretic43](https://github.com/heretic43)

---

## [2.10.0] - 2026-07-01

### ✨ Neue Funktionen

**Biometrische App-Sperre** ([a6e1f20](https://github.com/inventory69/simple-notes-sync/commit/a6e1f20), [a2f0628](https://github.com/inventory69/simple-notes-sync/commit/a2f0628))
- Optionale App-Sperre via Fingerabdruck, Gesichtserkennung oder Geräte-PIN, mit konfigurierbarer Karenzzeit vor der erneuten Sperrung
- `FLAG_SECURE` blockiert Screenshots/Bildschirmaufnahmen und verbirgt Inhalte im Recents-Thumbnail während die App gesperrt ist

**Konfigurierbare Papierkorb-Aufbewahrung** ([e6b2df3](https://github.com/inventory69/simple-notes-sync/commit/e6b2df3))
- Einstellbar, wie lange gelöschte Notizen im Papierkorb bleiben, bevor sie endgültig gelöscht werden: Sofort, 7, 14, 30 (Standard) oder 90 Tage
- Danke an [@xdpirate](https://github.com/xdpirate) für die Anfrage!

**Formatiertes Einfügen** ([bf003d1](https://github.com/inventory69/simple-notes-sync/commit/bf003d1))
- HTML-Einfügen aus Telegram, Word, Google Docs oder einem Browser wird jetzt zu Markdown konvertiert (Fett/Kursiv/Links/Listen/Überschriften/Code/Zitate) statt die Formatierung zu verwerfen, mit Klartext-Fallback

**Einklappbare und verschiebbare Bereiche** ([6d50b81](https://github.com/inventory69/simple-notes-sync/commit/6d50b81))
- Angeheftet/Ordner/Notizen-Bereichsköpfe lassen sich einklappen und per Long-Press neu anordnen; beides bleibt über Neustarts erhalten

### 🐛 Bug-Fixes

**Scroll-Hänger bei langen Vorschauen** ([a51394c](https://github.com/inventory69/simple-notes-sync/commit/a51394c))
- Notiz-Vorschautext wird jetzt vor dem Layout gekürzt, was ein ANR beim Scrollen von Listen mit sehr langen Notizen verhindert

**Sicherheits-Einstellungen-Untertitel** ([ddbc3a4](https://github.com/inventory69/simple-notes-sync/commit/ddbc3a4))
- Der Sicherheit-Untertitel zeigt jetzt „Biometrische Entsperrung aus" statt nur „Aus"

### ⚡ Performance-Verbesserungen

**Schnellere Notiz-(De-)Serialisierung** ([452e557](https://github.com/inventory69/simple-notes-sync/commit/452e557), [e084759](https://github.com/inventory69/simple-notes-sync/commit/e084759))
- `Note.fromJson()` streamt jetzt JSON statt einen vollständigen Parse-Baum via Reflection aufzubauen, was den Kaltstart bei tausenden Notizen beschleunigt

**Schnelleres Listen-Rendering & Sync-Buchführung** ([845c3ec](https://github.com/inventory69/simple-notes-sync/commit/845c3ec), [4d7a240](https://github.com/inventory69/simple-notes-sync/commit/4d7a240), [50bfebe](https://github.com/inventory69/simple-notes-sync/commit/50bfebe), [1cba7a7](https://github.com/inventory69/simple-notes-sync/commit/1cba7a7))
- Aufteilung in angeheftet/nicht angeheftet und Checklisten-Vorschau-Sortierung werden gecacht statt bei jedem Frame neu berechnet
- Notiz-Sortierung/-Filterung/-Suche laufen jetzt außerhalb des Hauptthreads
- `DeletionTracker` wird von einer Map statt einer Liste unterstützt
- `NotesStorage.loadAllNotes` liest Dateien parallel

### 🌍 Übersetzungen

- **Spanisch** (66%): [@PaikLC](https://github.com/PaikLC) / Francisco Isaac Ordoñez Pedrero, [@Kiimby](https://github.com/Kiimby) / Kimby
- **Indonesisch** (100%): [@arifpedia](https://github.com/arifpedia) / Arif Budiman
- **Italienisch** (46%): GVE
- **Norwegisch (Bokmål)** (100%): [@xdpirate](https://github.com/xdpirate)
- **Chinesisch (vereinfacht)** (100%): [@heretic43](https://github.com/heretic43)

---

## [2.9.0] - 2026-06-22

### ✨ Neue Funktionen

**Changelog in der App** ([60a275c](https://github.com/inventory69/simple-notes-sync/commit/60a275c), [d4e2702](https://github.com/inventory69/simple-notes-sync/commit/d4e2702), [db7a682](https://github.com/inventory69/simple-notes-sync/commit/db7a682))
- Ein nativer Changelog-Bildschirm ist jetzt direkt in der App verfügbar, erreichbar über die Einstellungen und einen "Changelog anzeigen"-Button im "Neuigkeiten"-Fenster
- Changelog und Mitwirkende sind im Über-Bereich unter einem Abschnitt "App" gruppiert

**Mitwirkende-Bildschirm** ([5c614ca](https://github.com/inventory69/simple-notes-sync/commit/5c614ca))
- Ein neuer Mitwirkende-Bildschirm im Über-Bereich würdigt alle, die zum Projekt beigetragen haben

**Markierbare Markdown-Vorschau** ([b07a112](https://github.com/inventory69/simple-notes-sync/commit/b07a112))
- Text in der Markdown-Vorschau kann jetzt markiert und kopiert werden
- Danke an [@victoriamontero443-wq](https://github.com/victoriamontero443-wq) für den Vorschlag!

### 🐛 Bug-Fixes

**Sichtbarkeit der Entwickleroptionen** ([fb9a97f](https://github.com/inventory69/simple-notes-sync/commit/fb9a97f))
- Einmal freigeschaltet, bleiben die Entwickleroptionen bis zum Neustart des App-Prozesses sichtbar, statt zu verschwinden

### 🌍 Übersetzungen

- **Spanisch** (64%): [@PaikLC](https://github.com/PaikLC) / Francisco Isaac Ordoñez Pedrero
- **Chinesisch (vereinfacht)** (99%): [@heretic43](https://github.com/heretic43)

---

## [2.8.0] - 2026-06-16

### ✨ Neue Funktionen

**Papierkorb** ([1d6fa60](https://github.com/inventory69/simple-notes-sync/commit/1d6fa60), [d2dd414](https://github.com/inventory69/simple-notes-sync/commit/d2dd414))
- Das Löschen einer Notiz verschiebt sie nun in einen Papierkorb, statt sie zu entfernen; ein neuer Papierkorb-Bildschirm (über die Einstellungen erreichbar) erlaubt das Wiederherstellen oder endgültige Löschen
- Notizen im Papierkorb werden nach einer Aufbewahrungsfrist automatisch geleert
- Auf dem Server gelöschte Notizen landen im lokalen Papierkorb, statt zu verschwinden - so lässt sich auch eine Server-Löschung wiederherstellen ([7d9d4b3](https://github.com/inventory69/simple-notes-sync/commit/7d9d4b3))

**Lokale Ordner** ([6a0dd97](https://github.com/inventory69/simple-notes-sync/commit/6a0dd97), [72cb314](https://github.com/inventory69/simple-notes-sync/commit/72cb314))
- Ordner können nun als lokal markiert werden, sodass ihre Notizen nie zum WebDAV-Server synchronisiert werden - ideal für private oder gerätespezifische Notizen
- Danke an [@alas-he](https://github.com/alas-he) für den Vorschlag (Diskussion #88)!

**Scrollbares Notizlisten-Widget** ([ca30ad7](https://github.com/inventory69/simple-notes-sync/commit/ca30ad7), [0566ce9](https://github.com/inventory69/simple-notes-sync/commit/0566ce9))
- Ein neues Homescreen-Widget zeigt eine scrollbare Liste deiner Notizen mit Inline-Markdown-Formatierung ([11c069f](https://github.com/inventory69/simple-notes-sync/commit/11c069f))
- Optionen, um Kopfzeile, angeheftete Notizen und Ordner auszublenden, nach Ordner zu filtern und die Schriftgröße einzustellen
- Danke an [@lincomax](https://github.com/lincomax) für die Vorschläge!

**Live-Markdown im Editor & in Vorschauen** ([9c96cc0](https://github.com/inventory69/simple-notes-sync/commit/9c96cc0), [17ad8d8](https://github.com/inventory69/simple-notes-sync/commit/17ad8d8))
- Der Editor hebt Markdown nun live hervor und erlaubt das Abhaken von Aufgaben per Tipp
- Notizlisten- und Raster-Karten-Vorschauen rendern Markdown, inklusive ☑/☐-Präfixen für Checklisten und gestylter Code-Blöcke ([f48209a](https://github.com/inventory69/simple-notes-sync/commit/f48209a), [a4324a6](https://github.com/inventory69/simple-notes-sync/commit/a4324a6))

**Schriftgrößen-Optionen** ([30de416](https://github.com/inventory69/simple-notes-sync/commit/30de416), [2cda14d](https://github.com/inventory69/simple-notes-sync/commit/2cda14d))
- Neue app-weite Schriftgröße plus eine unabhängige Schriftgröße pro Widget
- Danke an [@lincomax](https://github.com/lincomax) für den Vorschlag!

**Checklisten-Einträge in den Kalender** ([82f3bfc](https://github.com/inventory69/simple-notes-sync/commit/82f3bfc))
- Jeder Checklisten-Eintrag hat nun einen Eintrag „In Kalender eintragen" im Kontextmenü
- Danke an Papa für den Vorschlag!

**Standard-Öffnungsmodus** ([5a70f14](https://github.com/inventory69/simple-notes-sync/commit/5a70f14), [1882210](https://github.com/inventory69/simple-notes-sync/commit/1882210))
- Wähle, ob Textnotizen standardmäßig im Bearbeiten- oder Vorschaumodus öffnen (jetzt standardmäßig Bearbeiten)

### 🐛 Bug-Fixes

**Sync-Loop- & Ordner-Fixes** ([516cd15](https://github.com/inventory69/simple-notes-sync/commit/516cd15), [741ba37](https://github.com/inventory69/simple-notes-sync/commit/741ba37), [f3062c0](https://github.com/inventory69/simple-notes-sync/commit/f3062c0))
- Bearbeitungen mit gleichem Zeitstempel übernehmen nun die Server-Kopie, um eine Upload/Download-Schleife zu durchbrechen
- Beim Umbenennen eines Ordners verschobene Notizen werden nicht mehr vom Server gelöscht
- Das Verschieben einer Notiz in einen lokalen Ordner wird korrekt als Server-Löschung vorgemerkt

**Backup enthält Ordner-Metadaten** ([a854fb9](https://github.com/inventory69/simple-notes-sync/commit/a854fb9))
- Backups speichern und stellen nun Ordner-Metadaten wieder her, statt sie beim Wiederherstellen zu verlieren

**Benachrichtigungsberechtigung nur einmal anfragen** ([58f6e7c](https://github.com/inventory69/simple-notes-sync/commit/58f6e7c))
- Die Benachrichtigungsberechtigung wird nun nur einmal automatisch angefragt statt bei jedem Start
- Danke an [@xdpirate](https://github.com/xdpirate) für die Meldung!

**Editor- & Markdown-Politur** ([552f44d](https://github.com/inventory69/simple-notes-sync/commit/552f44d), [27ae90d](https://github.com/inventory69/simple-notes-sync/commit/27ae90d), [e15ecb0](https://github.com/inventory69/simple-notes-sync/commit/e15ecb0))
- Die Markdown-Symbolleiste erscheint nur, wenn das Inhaltsfeld fokussiert ist, und ist beim Bearbeiten des Titels ausgeblendet
- Aneinandergrenzende Inline-Trennzeichen und die Kursiv-Erkennung rendern nun korrekt

**Widget-Fixes** ([ec761f7](https://github.com/inventory69/simple-notes-sync/commit/ec761f7), [a9aa973](https://github.com/inventory69/simple-notes-sync/commit/a9aa973), [cb6a937](https://github.com/inventory69/simple-notes-sync/commit/cb6a937))
- Korrekte Sichtbarkeit von Kopf-/Angeheftet-Bereich, Größenänderung auf volle Höhe und automatische Tag-/Nacht-Textfarbe

**Checklisten-Animationsfixes** ([a6002fd](https://github.com/inventory69/simple-notes-sync/commit/a6002fd), [cac2e3b](https://github.com/inventory69/simple-notes-sync/commit/cac2e3b), [de5347a](https://github.com/inventory69/simple-notes-sync/commit/de5347a))
- Leere Einträge bleiben erhalten, wenn der Editor in den Hintergrund geht, die Abhak-Animation läuft bei Rückgängig/Wiederholen, und Einträge sortieren sich sofort nach der Umwandlung von Notiz zu Checkliste

**Weitere UI-Fixes** ([5f3c10e](https://github.com/inventory69/simple-notes-sync/commit/5f3c10e), [c3bf07f](https://github.com/inventory69/simple-notes-sync/commit/c3bf07f), [40c9148](https://github.com/inventory69/simple-notes-sync/commit/40c9148))
- Hilfe-Button und Pull-to-Refresh reagieren nun sofort auf Änderungen der Serverkonfiguration
- Der Ordner-erstellen-Dialog wird nicht mehr zu breit, und die Mehrfachauswahl-Leiste zeigt nur noch die Anzahl

### 🔧 Technisches

**Dependency-Updates** ([4d5cc1e](https://github.com/inventory69/simple-notes-sync/commit/4d5cc1e))
- Compose BOM 2026.03.00 - 2026.05.01 (Foundation 1.11, Material3 1.4)
- Material 1.13.0 - 1.14.0
- Coroutines 1.10.2 - 1.11.0
- Gson 2.13.2 - 2.14.0
- WorkManager 2.11.1 - 2.11.2
- MockK 1.14.9 - 1.14.11
- Compose Foundation 1.11 unterdrückt `animateItem`-Platzierungsanimationen während `animateScrollToItem()`; der upstream Rollout-Flag wurde deaktiviert, um das Verhalten von 1.10 wiederherzustellen, bis der Fix upstream landet ([b/493183465](https://issuetracker.google.com/issues/493183465))

---

## [2.7.2] - 2026-06-07

### 🐛 Bug-Fixes

**Sync: Ordner & falsches Gelöscht-Flag auf no-ETag-Servern repariert** ([1d3a5a1](https://github.com/inventory69/simple-notes-sync/commit/1d3a5a1))
- Auf WebDAV-Servern ohne ETags konnten übersprungene Notizen dauerhaft einen veralteten `folderName` oder ein falsches `DELETED_ON_SERVER`-Flag behalten; beide Fälle werden jetzt beim Überspringen korrigiert – ohne Re-Upload-Loop

**UI: Notizliste startet nach Kaltstart wieder oben** ([a9d4533](https://github.com/inventory69/simple-notes-sync/commit/a9d4533))
- Das Staggered-Grid scrollte beim initialen Laden automatisch von Index 0 weg (Compose-Foundation-Quirk) und versteckte den „Angeheftete"-Abschnittskopf; ein Top-Settle-Guard hält die Liste nun oben, bis das Layout stabil ist

**Widget: OptionsBar-Icons im hellen Modus sichtbar** ([c448a43](https://github.com/inventory69/simple-notes-sync/commit/c448a43))
- Widget-OptionsBar-Icons (Sperren, Aktualisieren, Einstellungen, In-App-Öffnen) hatten eine hartcodierte weiße Füllfarbe und waren auf hellen Hintergründen unsichtbar; sie passen sich jetzt über `ColorFilter.tint(onSurface)` dem System-Theme an

### 🌍 Übersetzungen

- **Spanisch**: weiter ausgebaut — Francisco Isaac Ordoñez Pedrero
- **Indonesisch**: aktualisiert — Arif Budiman
- **Vereinfachtes Chinesisch**: aktualisiert — heretic43
- **Norwegisch Bokmål**: aktualisiert — xdpirate

---

## [2.7.1] - 2026-06-02

### 🐛 Bug-Fixes

**Ordner-Sync: Waisendateien auf dem Server** ([77b4029](https://github.com/inventory69/simple-notes-sync/commit/77b4029))
- Notizen, die beim Ordner-Löschen zurück ins Root verschoben werden, werden nun für die Server-Löschung aus ihrem alten Unterordner-Pfad vorgemerkt – keine verwaisten Dateien mehr auf dem Server
- URL-kodierte Ordnernamen (Leerzeichen als `%20`) führten dazu, dass `deleteServerFolderIfEmpty` die Bereinigung übersprungen hat – behoben
- Leere Server-Ordnerverzeichnisse werden nun nach Batch-Löschungen aufgeräumt ([4e05ad1](https://github.com/inventory69/simple-notes-sync/commit/4e05ad1))

**Ordner-Sync: Endlosschleife PENDING nach Ordner-Verschieben** ([18f186a](https://github.com/inventory69/simple-notes-sync/commit/18f186a))
- Der Server-Scan dedupliziert Notizen jetzt nach `noteId`; nach einem Ordner-Move konnte dieselbe Notiz in mehreren WebDAV-Verzeichnissen auftauchen und widersprüchliche Ordnerzuweisungen verursachen, was zu einem endlosen PENDING-Zustand führte

**Sync: Stilles Sync überschreibt keine sichtbaren Banner mehr** ([1f43b50](https://github.com/inventory69/simple-notes-sync/commit/1f43b50))
- Stille Hintergrund-Syncs können jetzt kein Ergebnis-Banner mehr leeren oder ersetzen, dessen Auto-Hide-Timer noch läuft

**UI: Banner-Inhalt flackerte beim Ausblenden** ([af07399](https://github.com/inventory69/simple-notes-sync/commit/af07399))
- Behoben: `AnimatedContent` erhielt `IDLE` während der Ausblend-Animation und renderte kurz den leeren Zustand; der sichtbare Inhalt bleibt jetzt stabil bis die Animation abgeschlossen ist

**UI: Ordner-Dialog-Polishing** ([fb72623](https://github.com/inventory69/simple-notes-sync/commit/fb72623))
- Tastatur öffnet sich jetzt automatisch beim Öffnen des Dialogs (kein extra Tap mehr nötig)
- Erster Buchstabe des Ordnernamens wird automatisch großgeschrieben

**UI: Falscher Plural-String beim Ordner-Löschen** ([99dfbae](https://github.com/inventory69/simple-notes-sync/commit/99dfbae))
- Das Bestätigungs-Banner nach dem Ordner-Löschen nutzt jetzt die korrekte Plural-Ressource je nachdem, ob Notizen nur lokal oder auch auf dem Server gelöscht wurden

### 🌍 Übersetzungen

- **Spanisch**: von teilweise auf breite Abdeckung erweitert, Terminologie-Fix (`borrar` → `eliminar`) ([2f19d18](https://github.com/inventory69/simple-notes-sync/commit/2f19d18)), Locale in `locales_config` registriert ([974efe1](https://github.com/inventory69/simple-notes-sync/commit/974efe1))
- **Vereinfachtes Chinesisch**: 7 Debug-Screen-Strings ergänzt (100% Abdeckung) ([2f19d18](https://github.com/inventory69/simple-notes-sync/commit/2f19d18))

---

## [2.7.0] - 2026-05-30

### ✨ Neue Features

**Ordner-Unterstützung** ([e38553d](https://github.com/inventory69/simple-notes-sync/commit/e38553d))
- Notizen können in Ordner organisiert werden; jede Notiz trägt ein optionales `folderName`-Feld
- Ordner erstellen, umbenennen und löschen über dedizierte CRUD-Dialoge
- Notizen per Bottom-Sheet in der Notizliste in Ordner verschieben
- Ordner-Navigation in der Hauptansicht filtert die Liste nach Ordner
- Ordner werden mit Tombstone-basiertem Lösch-Tracking persistiert (`FolderStore`)
- Ordner synchronisieren bidirektional via WebDAV mit ordner-bewusstem URL-Routing (`FolderSyncManager`)
- Danke an [@happy-turtle](https://github.com/happy-turtle) und [@racehd](https://github.com/racehd) für die Idee, und an [@afoni95](https://github.com/afoni95) fürs Testen!

### 🐛 Bug-Fixes

**Raster & Angepinnte Notizen – Polishing** ([1e02895](https://github.com/inventory69/simple-notes-sync/commit/1e02895))
- Pop-in-Artefakt beim Erscheinen angepinnter Notizen im gestaffelten Raster behoben
- Scroll-Position wird beim Filterwechsel wieder auf den Anfang zurückgesetzt ([2375c97](https://github.com/inventory69/simple-notes-sync/commit/2375c97))
- Berechnungen der gestaffelten Raster-Aufteilung gecacht, weniger Layout-Stress ([dc117ba](https://github.com/inventory69/simple-notes-sync/commit/dc117ba))
- Visuellen Glitch beim GridColumnChip in der Spaltenauswahl der Anzeigeeinstellungen behoben ([27a7c0a](https://github.com/inventory69/simple-notes-sync/commit/27a7c0a))

### 🌍 Übersetzungen

- **Spanisch** (neu): [08f0948](https://github.com/inventory69/simple-notes-sync/commit/08f0948)

---

## [2.6.0] - 2026-05-24

### ✨ Neue Features

**Angepinnte-Notizen-Bereich** ([e849bdf](https://github.com/inventory69/simple-notes-sync/commit/e849bdf))
- Notizen können per Multi-Select-Batch-Aktion angepinnt werden und erscheinen in einem eigenen „Angepinnt"-Bereich oberhalb der regulären Liste
- Bereich nur sichtbar, wenn mindestens eine Notiz angepinnt ist; angepinnte Karten zeigen ein Pin-Symbol
- Funktioniert in Listen- und Rasteransicht
- Vorgeschlagen von [@ASFHU](https://github.com/ASFHU), [@james0336](https://github.com/james0336), [@isawaway](https://github.com/isawaway)!

**Typkonvertierung: Text ↔ Checkliste** ([714a7e6](https://github.com/inventory69/simple-notes-sync/commit/714a7e6))
- Jede Textnotiz lässt sich in eine Checkliste umwandeln und zurück; GFM-Checkbox-Notation (`- [ ]` / `- [x]`) bleibt in beide Richtungen erhalten
- Vollständige Rückgängig/Wiederholen-Unterstützung für Typkonvertierungen

**Bare-URLs im Markdown-Preview als Links** ([745a4cd](https://github.com/inventory69/simple-notes-sync/commit/745a4cd))
- Nackte `http://`- und `https://`-URLs werden im Markdown-Preview automatisch als anklickbare Links erkannt
- Abschließende Satzzeichen werden nicht in den Link einbezogen
- Vorgeschlagen von [@james0336](https://github.com/james0336), [@isawaway](https://github.com/isawaway)!

**„Text kopieren" im Editor-Überlaufmenü** ([83e6a3c](https://github.com/inventory69/simple-notes-sync/commit/83e6a3c))
- Kopiert den vollständigen Notizinhalt (Titel + Text) mit einem Tippen in die Zwischenablage; Android 13+ zeigt die Systembestätigung, ältere Versionen eine Snackbar
- Danke an [@xdpirate](https://github.com/xdpirate) für den Vorschlag!

**Geteilten Text an bestehende Notiz anhängen** ([dc59351](https://github.com/inventory69/simple-notes-sync/commit/dc59351))
- Der Teilen-Intent bietet jetzt eine dritte Option, um freigegebenen Text an eine bestehende Notiz anzuhängen
- Eine Notizauswahl (sortiert nach zuletzt geändert) ermöglicht die Auswahl; der Editor öffnet sich mit dem zusammengeführten Inhalt zur Kontrolle

### 🐛 Bug-Fixes

**Einstellungen reagieren nicht auf Offline-Modus-Umschalten** ([b388016](https://github.com/inventory69/simple-notes-sync/commit/b388016))
- `isServerConfigured` war eine einfache Funktion, die einmalig pro Composable aufgerufen wurde; durch Umstellung auf `StateFlow` reagiert die UI jetzt sofort auf Änderungen
- Statusbeschriftungen unterscheiden nun korrekt zwischen „Offline-Modus aktiv" und „Kein Server konfiguriert"

**Parallele-Verbindungen-Einstellung im Offline-Modus aktiv** ([c6cf4e5](https://github.com/inventory69/simple-notes-sync/commit/c6cf4e5))
- Die Radiogruppe für parallele Verbindungen blieb interaktiv, während alle anderen Sync-Einstellungen ausgegraut waren; sie wird jetzt korrekt deaktiviert

**Checkliste: Unicode-Aufzählungszeichen beim Einfügen via Teilen-Intent** ([8e67ccd](https://github.com/inventory69/simple-notes-sync/commit/8e67ccd))
- `• Element` (U+2022), `✓ Element`, `☑ Element` und `✔ Element` werden beim Einfügen via Teilen-Intent jetzt korrekt normalisiert

**Checkliste: Trennlinie springt beim Einblenden/Ausblenden der Tastatur** ([8295522](https://github.com/inventory69/simple-notes-sync/commit/8295522))
- Der Trenner zwischen abgehakten und nicht abgehakten Items fehlte `animateItem()` und sprang anstatt zu gleiten, wenn die Bildschirmtastatur die Liste verkleinerte

**Checkliste: Gemischte GFM- und Plaintext-Zeilen nicht zeilenweise geparst** ([2bd8106](https://github.com/inventory69/simple-notes-sync/commit/2bd8106))
- Gemischte Eingaben (teils GFM, teils Klartext) wurden als Rohtext behandelt und ließen `- [ ] Milch` als wörtlichen Itemtext stehen; der Parser klassifiziert nun jede Zeile einzeln

---

## [2.5.2] - 2026-05-22

### 🐛 Bug-Fixes

**Navigationsleistenfarbe wird bei Android < 10 im Dunkelmodus nicht gesetzt** ([5554710](https://github.com/inventory69/simple-notes-sync/commit/5554710))
- Auf API < 30 blieb die Navigationsleiste hell, obwohl Dunkelmodus aktiv war; das Window-Flag `navigationBarColor` wird jetzt explizit für diese Geräte gesetzt
- Danke an [dfxflkbvnsr](https://github.com/dfxflkbvnsr) für den Hinweis!

**Snackbar verdeckt FAB auf dem Hauptbildschirm** ([a9ff4f5](https://github.com/inventory69/simple-notes-sync/commit/a9ff4f5))
- Die Snackbar erschien hinter dem Floating Action Button; sie wird jetzt korrekt oberhalb des FAB angezeigt
- Danke an [dfxflkbvnsr](https://github.com/dfxflkbvnsr) für den Hinweis!

**Zurück-Taste wird im Auswahlmodus nicht abgefangen** ([b8689eb](https://github.com/inventory69/simple-notes-sync/commit/b8689eb))
- Ein Druck auf Zurück beim Auswählen von Notizen beendete den Auswahlmodus nicht; der Back-Handler wird jetzt korrekt registriert, sobald die Auswahl aktiv ist
- Danke an [dfxflkbvnsr](https://github.com/dfxflkbvnsr) für den Hinweis!

**Farbauswahl im Multi-Select zeigt keine aktuelle Farbe** ([1365893](https://github.com/inventory69/simple-notes-sync/commit/1365893))
- Der Farb-Picker im Multi-Select öffnete sich immer ohne vorausgewählte Farbe; er markiert jetzt die gemeinsame Farbe, wenn alle ausgewählten Notizen dieselbe haben

**Notizfarbe geht beim Wechsel in den Auswahlmodus verloren** ([9c4cc5d](https://github.com/inventory69/simple-notes-sync/commit/9c4cc5d))
- Ein Tippen auf eine Notizkarte zum Starten der Auswahl setzte die Notizfarbe auf „Keine" zurück; die Farbe bleibt jetzt erhalten

**Checklisten: UNCHECKED_FIRST-Sortierung springt beim Umschalten** ([2c008fd](https://github.com/inventory69/simple-notes-sync/commit/2c008fd))
- `UNCHECKED_FIRST` teilte sich denselben `sortedBy { originalOrder }`-Zweig wie `MANUAL`, wodurch Items beim Abhaken sprangen (Abgehakte landeten am Ende der abgehakten Gruppe, Abgehobene an der Spitze der nicht-abgehakten Gruppe)
- Behoben durch einen eigenen stabilen Filter-Zweig für `UNCHECKED_FIRST`, der die relative Reihenfolge innerhalb jeder Gruppe erhält; `MANUAL` behält die `originalOrder`-basierte Wiederherstellung unverändert
- Danke an [@WuTangWilli](https://github.com/WuTangWilli) für den Hinweis!

### 🌍 Übersetzungen

- **Indonesisch** (100 %): [@arifpedia](https://github.com/arifpedia) / Arif Budiman
- **Chinesisch (Vereinfacht)** (100 %): heretic43
- **Hindi** (teilweise): Silent Coder

---

## [2.5.1] - 2026-05-16

> 🎉 **Erstes Google-Play-Production-Release** — v2.5.0 war als initialer Production-Build vorbereitet, wurde aber nie im Play Store veröffentlicht. v2.5.1 ist die Version, die tatsächlich in Production geht. Sie vervollständigt das Notizfarben-Feature aus v2.5.0 durch das eine fehlende Stück: die Sortierung nach Farbe.

### ✨ Neue Features

**Notizlisten-Farb-Sortierung** ([93f7852](https://github.com/inventory69/simple-notes-sync/commit/93f7852))
- Neue Option **Farbe** im Sort-Dialog gruppiert Notizen in kanonischer Palettenreihenfolge (Rot → Orange → Gelb → Grün → Blaugrün → Blau → Dunkelblau → Lila → Rosa → Braun → Grau)
- Farblose Notizen landen am Ende (aufsteigend) bzw. am Anfang (absteigend) der Liste
- Innerhalb einer Farbgruppe werden Notizen nach Änderungsdatum absteigend sortiert — konsistent mit der bestehenden Typ-Sortierung
- Die Sortierauswahl bleibt über App-Neustarts hinweg in den SharedPreferences erhalten

---

## [2.5.0] - 2026-05-15

> 🎉 **Erstes Google-Play-Production-Release!** Nach mehreren Beta-Runden ist v2.5.0 der erste Build, der in den Production-Track im Play Store wandert. Riesiges Dankeschön an alle, die frühe Builds installiert, Probleme gemeldet und uns geholfen haben, die letzten Ecken auszubügeln.

### ✨ Neue Features

**Google-Keep-Import** ([#65](https://github.com/notedav/notedav-android/issues/65))
- Notizen direkt aus einer Google-Keep- / Google-Takeout-`.zip` importieren — komplett auf dem Gerät, kein Upload
- Vorab-Analyse klassifiziert das Archiv (aktiv / archiviert / Papierkorb / Labels / geteilt / Gesamtgröße), bevor du bestätigst
- **Konflikt-Strategie** pro Lauf: *immer neu erstellen* (Standard), *überspringen, falls vorhanden* oder *ersetzen, falls vorhanden* — Vergleich per Inhalts-Hash (Titel + Body + Checklisten-Items)
- Optionale Schalter für **archivierte** und **Papierkorb**-Notizen
- Eingerückte Checklisten bis 3 Ebenen erhalten (DnD-Verhalten unverändert)
- Keep-`color` wird mitimportiert und sofort angezeigt (siehe *Notizfarben* unten); `isPinned` wird im Notiz-Modell gespeichert (Anzeige folgt in einem späteren Release)
- Labels werden in einer separaten `notes_labels.json`-Indexdatei gespeichert
- Abbrechbar während des Imports; bereits importierte Notizen bleiben erhalten; Ergebnis-Dialog zeigt importiert / ersetzt / übersprungen / Fehler mit ausklappbarer Fehlerliste
- Bestätigungs-Schritt bei Archiven über 200 MB
- Einmaliger Auto-Sync am Ende (nur wenn ≥ 1 Notiz importiert oder ersetzt wurde; respektiert vorhandenes Sync-beim-Speichern-Gate, Throttle und Offline-Modus)
- Zu finden unter **Einstellungen → Import → Google Keep importieren**
- Danke an [@simianaya](https://github.com/simianaya) für den Feature-Wunsch!

**Notizfarben** ([#65](https://github.com/notedav/notedav-android/issues/65))
- Neue Farbpalette (Keine, Rot, Orange, Gelb, Grün, Blaugrün, Blau, Dunkelblau, Lila, Rosa, Braun, Grau) mit getrennten Light-/Dark-Slots, damit Farben in beiden Themes lesbar bleiben ([4465615](https://github.com/inventory69/simple-notes-sync/commit/4465615))
- Notizkarten auf dem Startbildschirm werden in der gewählten Farbe eingefärbt ([7ced207](https://github.com/inventory69/simple-notes-sync/commit/7ced207))
- Neuer Farbwähler als Bottom-Sheet ([cd0361e](https://github.com/inventory69/simple-notes-sync/commit/cd0361e))
- Farbe einer Notiz im Editor über das Overflow-Menü setzen ([b244db9](https://github.com/inventory69/simple-notes-sync/commit/b244db9))
- Mehrfachauswahl auf dem Startbildschirm: Farbe für mehrere Notizen gleichzeitig setzen ([7341462](https://github.com/inventory69/simple-notes-sync/commit/7341462))
- Im Editor wird die Farbe als dezenter 3-dp-Akzentstreifen statt als ganzflächige Tönung dargestellt — angenehm zu lesen ([bd5c943](https://github.com/inventory69/simple-notes-sync/commit/bd5c943))
- Farben aus Google-Keep-Importen werden automatisch auf diese Palette gemappt
- Danke an [@simianaya](https://github.com/simianaya) für den Feature-Wunsch!

**Konflikt-Strategie für lokale & WebDAV-Importe**
- Die Konflikt-Strategie, die bereits beim Keep-Import bestand, gibt es jetzt auch für den **lokalen Datei-Import** ([3a3d55c](https://github.com/inventory69/simple-notes-sync/commit/3a3d55c)) und den **WebDAV-Scan-Import** ([d369536](https://github.com/inventory69/simple-notes-sync/commit/d369536))
- Pro Import-Lauf wählbar: *immer neu erstellen*, *überspringen* oder *ersetzen* — gleicher Inhalts-Hash-Vergleich wie beim Keep-Import, damit alle drei Quellen konsistent funktionieren
- Der Button für den lokalen Datei-Import nutzt jetzt den Standard-`SettingsButton` für ein einheitliches Erscheinungsbild ([75f4dbd](https://github.com/inventory69/simple-notes-sync/commit/75f4dbd))

**Alle auswählen / Auswahl aufheben beim WebDAV-Import** ([d928ddb](https://github.com/inventory69/simple-notes-sync/commit/d928ddb))
- Nach dem Scan eines WebDAV-Ordners kannst du mit einem einzigen Toggle alle Ergebnisse auf einmal an- oder abwählen
- Spart bei großen Notizsammlungen viel Tippen

**Notizlisten-Farbfilter** ([e773a05](https://github.com/inventory69/simple-notes-sync/commit/e773a05))
- Palette-Icon-Chip in der Filterleiste öffnet ein Farbfilter-Dropdown mit der Anzahl Notizen je Farbe
- Kombiniert sich mit dem bestehenden Typ-Filter (UND-Logik) und wird in den SharedPreferences gespeichert
- Text- und Listen-Chips auf reine Icon-Darstellung umgestellt für ein einheitlicheres Erscheinungsbild
- Schließt [#65](https://github.com/notedav/notedav-android/issues/65)

### ✨ Verbesserungen

**Checklisten-Tap-Animation**
- Beim Abhaken eines Checklisten-Eintrags läuft jetzt eine brandneue Animation: kurzer Scale-Pop auf der Zeile, sanftes Radial-Glow und ein animiertes Abhaken ([7156c12](https://github.com/inventory69/simple-notes-sync/commit/7156c12), [2551d21](https://github.com/inventory69/simple-notes-sync/commit/2551d21))
- Der erste Eintrag „springt" beim Öffnen des Editors nicht mehr — die Placement-Animation wird beim ersten Render unterdrückt ([2515874](https://github.com/inventory69/simple-notes-sync/commit/2515874))
- Die Liste behält ihre Scroll-Position korrekt bei, wenn Einträge zwischen dem unchecked- und checked-Zweig wechseln ([9792968](https://github.com/inventory69/simple-notes-sync/commit/9792968))

### 🐛 Fehlerbehebungen

- **Importierte Notizen bekommen immer `SyncStatus.PENDING`** ([51ea959](https://github.com/inventory69/simple-notes-sync/commit/51ea959)) — importierte Notizen werden jetzt zuverlässig vom nächsten Sync-Lauf erfasst, egal aus welcher Quelle sie kommen
- **Editor-Autosave berücksichtigt Farbänderungen** ([a0a34b9](https://github.com/inventory69/simple-notes-sync/commit/a0a34b9)) — eine im Editor geänderte Notizfarbe wird nicht mehr vom No-Change-Guard verworfen

### ♻️ Intern

**`SyncScheduler` extrahiert**
- Die duplizierte `triggerOnSaveSync()`-Logik aus `NoteEditorViewModel` und `MainViewModel` liegt jetzt zentral in `sync/SyncScheduler` (Verhalten strikt äquivalent zu v2.4.0; wird vom Keep-Import-Flow wiederverwendet)

**APK-Größe −11 % durch Locale- & Ressourcen-Filterung** ([5a631cb](https://github.com/inventory69/simple-notes-sync/commit/5a631cb))
- `localeFilters` auf die 10 unterstützten Sprachen beschränkt — entfernt ungenutzte Übersetzungen aus `resources.arsc`
- Striktes Ressourcen-Shrinking (`keep.xml`) — sicher, da die App keine dynamischen Ressourcen-Zugriffe hat
- Packaging-Excludes um Build-time-Metadaten erweitert
- Ergebnis: 5,23 MB → 4,65 MB (−577 KB, −11 %); `resources.arsc`: 1,49 MB → 0,95 MB (−540 KB)

### 📚 Dokumentation

- Neue Anleitung: `project-docs/simple-notes-sync/v2.5.0/google-keep-import-user-guide.de.md` (EN + DE)
- Neues QA-Cheatsheet: `project-docs/simple-notes-sync/v2.5.0/google-keep-import-adb-tests.md`

### 🙏 Danksagungen

- [@simianaya](https://github.com/simianaya) — für den Wunsch nach Google-Keep-Import und Notizfarben ([#65](https://github.com/notedav/notedav-android/issues/65))
- Alle, die frühe Google-Keep-Exporte getestet und Sonderfälle gemeldet haben
- Alle Beta-Tester, die uns zum **ersten Play-Store-Production-Release** geholfen haben — danke! 🎉

---

## [2.4.0] - 2026-05-04

### ✨ Neue Features

**Persistentes Sync-Debug-Log** ([1de5fdb](https://github.com/inventory69/simple-notes-sync/commit/1de5fdb), [1234f6c](https://github.com/inventory69/simple-notes-sync/commit/1234f6c), [d8d4284](https://github.com/inventory69/simple-notes-sync/commit/d8d4284), [13defa9](https://github.com/inventory69/simple-notes-sync/commit/13defa9), [62e75e7](https://github.com/inventory69/simple-notes-sync/commit/62e75e7))
- Neuer persistenter `SyncDebugLogger`, der strukturierte Einträge in `sync_debug.log` schreibt — hilft beim Diagnostizieren von Hintergrund-Sync-Problemen
- Loggt jedes `SyncWorker`-Ergebnis (Start, Erfolg, Soft-Fehler, Retry, finales Scheitern)
- Schema um `attempt`-Zähler und `holder` (Prozess-Tag) erweitert, um App-/Worker-Kontexte zu unterscheiden
- WIFI_CONNECT-Events mit `first|change`-Grund annotiert
- Expliziter finaler Status, wenn WorkManager Retries verwirft — keine unsichtbaren Fehler mehr
- **Standardmäßig deaktiviert** ([26cdf47](https://github.com/inventory69/simple-notes-sync/commit/26cdf47)) — in den Einstellungen → Debug aktivierbar, um beim Melden von Sync-Problemen Logs zu sammeln

**Cold-Start-Guard nach langer Prozess-Pause überspringen** ([17d57d5](https://github.com/inventory69/simple-notes-sync/commit/17d57d5))
- Nach längerer Inaktivität (z. B. über Nacht) wird der Cold-Start-Sync-Guard übersprungen, damit der erste Sync sofort beim Resume läuft

### 🐛 Fehlerbehebungen

**Zuverlässiger WiFi-Connect-Sync-Trigger**
- Validiertes WiFi (nicht nur SSID) erforderlich, bevor Sync ausgelöst wird ([a03eadf](https://github.com/inventory69/simple-notes-sync/commit/a03eadf))
- WiFi-Trigger-Sync wird bei vorübergehender Nicht-Erreichbarkeit erneut versucht ([bea0558](https://github.com/inventory69/simple-notes-sync/commit/bea0558))
- Globaler Cooldown wird für WiFi-Connect-Trigger umgangen — der erste Sync nach Reconnect läuft tatsächlich ([5195ee0](https://github.com/inventory69/simple-notes-sync/commit/5195ee0))
- WiFi-Trigger-Backoff bei 30 s linear gedeckelt, um ausufernde Verzögerungen zu vermeiden ([5ff2a70](https://github.com/inventory69/simple-notes-sync/commit/5ff2a70))
- WiFi-Fallback-Intervall auf 30 min verkürzt für schnellere Process-Death-Recovery ([42e6a64](https://github.com/inventory69/simple-notes-sync/commit/42e6a64))

**Günstigere, robustere Erreichbarkeits-Prüfung**
- Günstiger Reachability-Check vor teurem PROPFIND ([f46f326](https://github.com/inventory69/simple-notes-sync/commit/f46f326))
- `monitoringStartTime` als volatile markiert und auf `elapsedRealtime()` umgestellt — vermeidet Wall-Clock-Drift ([7f980fb](https://github.com/inventory69/simple-notes-sync/commit/7f980fb))
- Redundanten onResume-Sync-Cooldown entfernt ([69a7b05](https://github.com/inventory69/simple-notes-sync/commit/69a7b05))

**Einstellungen & Logging**
- Debug-Log-Export auf allen Geräten robust (SAF-Edge-Cases behandelt) ([bbf466b](https://github.com/inventory69/simple-notes-sync/commit/bbf466b))
- Der „Logs löschen"-Button löscht jetzt auch `sync_debug.log` ([caa329e](https://github.com/inventory69/simple-notes-sync/commit/caa329e))

### ♻️ Intern

**WebDAV-Server-Migration** ([41ecb13](https://github.com/inventory69/simple-notes-sync/commit/41ecb13))
- Self-hosted Referenz-Server von `bytemark/webdav` auf `hacdias/webdav` migriert — aktive Wartung und bessere Protokoll-Abdeckung
- Keine Auswirkungen für App-Nutzer; betrifft nur den optionalen mitgelieferten Server in `server/`

### 🌍 Übersetzungen

- **Neue Sprache: Indonesisch (`in`)** — danke an [Arif Budiman](https://hosted.weblate.org/user/aribudiman/) ([c537455](https://github.com/inventory69/simple-notes-sync/commit/c537455), [6bc7a4e](https://github.com/inventory69/simple-notes-sync/commit/6bc7a4e))
- **Neue Sprache: Norwegisch Bokmål (`nb`)** — danke an [xdpirate](https://hosted.weblate.org/user/xdpirate/) ([3ce9164](https://github.com/inventory69/simple-notes-sync/commit/3ce9164), [d11b34d](https://github.com/inventory69/simple-notes-sync/commit/d11b34d))
- **Neue Sprache: Italienisch (`it`)** — danke an [Jean-Pierre](https://hosted.weblate.org/user/Jeannot/) ([3467756](https://github.com/inventory69/simple-notes-sync/commit/3467756), [4bf449c](https://github.com/inventory69/simple-notes-sync/commit/4bf449c))
- **Neue Sprache: Hindi (`hi`)** — danke an [Silent Coder](https://hosted.weblate.org/user/silentcoder/) ([2c54735](https://github.com/inventory69/simple-notes-sync/commit/2c54735), [9ba64fd](https://github.com/inventory69/simple-notes-sync/commit/9ba64fd), [ecfb129](https://github.com/inventory69/simple-notes-sync/commit/ecfb129))
- **Neue Sprache: Russisch (`ru`)** — danke an [PONYATIN](https://hosted.weblate.org/user/PONYATIN/) ([4078a59](https://github.com/inventory69/simple-notes-sync/commit/4078a59), [f96055e](https://github.com/inventory69/simple-notes-sync/commit/f96055e), [1eeebc1](https://github.com/inventory69/simple-notes-sync/commit/1eeebc1))
- **Chinesisch (Vereinfacht) aktualisiert** — danke an [heretic43](https://hosted.weblate.org/user/heretic43/) ([7a2defb](https://github.com/inventory69/simple-notes-sync/commit/7a2defb))
- Neue Locales `in` und `nb` in `locales_config.xml` registriert ([349e972](https://github.com/inventory69/simple-notes-sync/commit/349e972)); `ru`, `it`, `hi` in [84a5282](https://github.com/inventory69/simple-notes-sync/commit/84a5282)

### 🙏 Danksagungen

Ein riesiges Dankeschön an die Weblate-Übersetzer, die Simple Notes Sync in immer mehr Sprachen verfügbar machen:
- **Arif Budiman** — Indonesisch
- **xdpirate** — Norwegisch Bokmål
- **Jean-Pierre** — Italienisch
- **Silent Coder** — Hindi
- **PONYATIN** — Russisch
- **heretic43** — Chinesisch (Vereinfacht)

---

## [2.3.1] - 2026-04-24

> Nur als Beta-Release im Google Play veröffentlicht. Nicht auf F-Droid erschienen; die Änderungen sind in v2.4.0 enthalten.

### 🐛 Fehlerbehebungen

**Sichtbarkeits-bewusster Fehler-Banner bei Soft-Sync-Fehlern** ([c4a40f8](https://github.com/inventory69/simple-notes-sync/commit/c4a40f8))
- Stille Hintergrund-Sync-Fehler erscheinen nicht mehr als roter Fehler-Banner — sie setzen sauber zu IDLE zurück
- Fehler werden nur dann zu einem sichtbaren Banner, wenn der Nutzer die App tatsächlich aktiv ansieht
- Neue `SyncStateManager.errorIfVisible()`-API wird von `SyncWorker` und `MainViewModel.triggerAutoSync` für alle Soft-Fehler-Pfade verwendet
- Verhindert verwirrende kurzzeitige Warnungen bei Hintergrund-Retries

---

## [2.3.0] - 2026-04-18

### 🛡️ Sicherheit

**WebDAV-Zugangsdaten werden jetzt verschlüsselt gespeichert** ([bf117f8](https://github.com/inventory69/simple-notes-sync/commit/bf117f8))
- WebDAV-Benutzername und -Passwort wurden bisher als Klartext in regulären SharedPreferences gespeichert
- Migration zu `EncryptedSharedPreferences` mit AES256-GCM-Verschlüsselung
- Einmalige Auto-Migration beim ersten Start: bestehende Zugangsdaten werden in den verschlüsselten Speicher übernommen und aus dem Klartext-Speicher entfernt

### ✨ Neue Features

**Akkuoptimierung-Dialog bei Sync-Aktivierung & Migration** ([da2ab36](https://github.com/inventory69/simple-notes-sync/commit/da2ab36))
- Wenn der Nutzer den Offline-Modus deaktiviert, prüft die App sofort die Akkuoptimierungs-Ausnahme und zeigt den System-Dialog bei Bedarf
- Einmalige Migration für bestehende Nutzer: Nutzer mit bereits aktiviertem Sync, die noch nie gefragt wurden, sehen den Dialog einmalig beim nächsten App-Start
- Verwendet neuen SharedPreferences-Key `battery_opt_migration_shown`

### 🐛 Fehlerbehebungen

**Markdown-Auto-Sync löst beim Speichern nicht aus** ([1756af4](https://github.com/inventory69/simple-notes-sync/commit/1756af4))
- SharedPreferences für Markdown-Export/Auto-Import wurden erst nach erfolgreichem Initial-Export gespeichert — bei Fehler (HTTP 405, Timeout, Netzwerkfehler) wurden die Prefs nie gesetzt und On-Save-Export hat nie ausgelöst
- Prefs werden jetzt sofort nach Server-Konfigurations-Validierung gespeichert; Initial-Export ist Best-Effort
- HTTP-405-Fallback in `ensureMarkdownDirExists()` hinzugefügt (List-after-failed-exists-Pattern)
- Danke an [@minosimo](https://github.com/minosimo) für den detaillierten Bug-Report mit Logs! ([#50](https://github.com/notedav/notedav-android/issues/50))

**MKCOL-404-Fehlerbehandlung und WebDAV-Validierung verbessert** ([8c5907a](https://github.com/inventory69/simple-notes-sync/commit/8c5907a))
- `SafeSardineWrapper.createDirectory()`: 404 mit `list()`-Fallback behandeln (analog zur bestehenden 405-Behandlung)
- `WebDavSyncService.testConnection()`: WebDAV-Fähigkeit via PROPFIND nach HEAD-Check verifizieren, um falschen „Erreichbar"-Status zu verhindern
- `SyncExceptionMapper`: MKCOL-Fehler erkennen und benutzerfreundliche Meldung mit WebDAV-URL-Hinweis anzeigen
- Danke an [@Ichigo-Meow](https://github.com/Ichigo-Meow) für die Meldung! ([#55](https://github.com/notedav/notedav-android/issues/55))

**Phantom-„Untitled"-Notizen vom WebDAV-Root-Scan stoppen** ([fab23eb](https://github.com/inventory69/simple-notes-sync/commit/fab23eb))
- Fremde JSON-Dateien im WebDAV-Root (z. B. `info.json`) wurden bei jedem Sync geparst und erzeugten eine neue „Untitled"-Geistnotiz mit zufälliger UUID — als SYNCED gespeichert, sofort als DELETED_ON_SERVER markiert, und so endlos akkumuliert
- Der v1.2.0-Root-Fallback im normalen Sync-Pfad ist deaktiviert; der Migrations-Scan läuft weiterhin in `restoreFromServer()`
- UUID-Format- und id-vs-Dateinamen-Prüfungen in `NoteDownloader` Phase 2 als Defense-in-Depth ergänzt
- Danke an [@angeld-jr2](https://github.com/angeld-jr2) für das ausführliche Debug-Log, das die Diagnose ermöglichte! ([#62](https://github.com/notedav/notedav-android/issues/62))

**Notizen ohne Titel in Backup-Validierung erlauben** ([d41d02b](https://github.com/inventory69/simple-notes-sync/commit/d41d02b))
- Backup-Wiederherstellung lehnte v2.2.0-Backups mit titellosen Notizen (z. B. Checklisten) ab
- `validateBackup()` verhält sich nun wie der Editor: eine Notiz ist nur ungültig, wenn Titel UND Inhalt/Checklisten-Items leer sind
- Danke an [@angeld-jr2](https://github.com/angeld-jr2) für die Meldung!

**HTTP 401 beim Verzeichnis-Anlegen als Auth-Fehler erkennen** ([02c3f77](https://github.com/inventory69/simple-notes-sync/commit/02c3f77))
- `ensureNotesDirectoryExists()` und `ensureMarkdownDirectoryExists()` haben 401 verschluckt und zu MKCOL durchgereicht — Anzeige war „Sync-Ordner kann nicht erstellt werden" statt „Authentifizierung fehlgeschlagen"
- Auth-Fehler werden jetzt vor MKCOL erkannt und durchgereicht; Defense-in-Depth in `SyncExceptionMapper`

**Widget-Checklisten-Sortierung mit Editor für alle Sortier-Optionen abgeglichen** ([dcc740b](https://github.com/inventory69/simple-notes-sync/commit/dcc740b))
- Widget `ToggleChecklistItemAction` unterstützte nur MANUAL und UNCHECKED_FIRST
- Gemeinsame `ChecklistSorter`-Utility extrahiert und in Widget und Editor eingesetzt — konsistente Sortierung für alle sieben Optionen
- Danke an MrsMinchen für den Beitrag!

**Auto-Speichern bei Änderung der Sortier-Option auslösen** ([06c5228](https://github.com/inventory69/simple-notes-sync/commit/06c5228))
- `sortChecklistItems(option)` setzte weder `isDirty` noch `scheduleAutosave` — Sortier-Änderungen gingen ohne explizites Speichern verloren
- Widget-Updates auch nach Auto-Save und saveOnBack hinzugefügt
- Danke an freemen für die Meldung!

**Widget-Inhalt kürzen, um TransactionTooLargeException zu verhindern** ([7aba796](https://github.com/inventory69/simple-notes-sync/commit/7aba796))
- Text-Notizen auf 100 Zeilen, Checklisten auf 100 Items im Widget begrenzt — sehr lange Notizen sprengten das 1MB-Binder-IPC-Limit für RemoteViews

**Widget-Empty-State lokalisieren und Tap-to-Reconfigure** ([0b7dbf8](https://github.com/inventory69/simple-notes-sync/commit/0b7dbf8))
- Hardcoded „Note not found" durch String-Resource ersetzt
- Tippen aufs Widget öffnet die Konfigurations-Activity, sodass Nutzer nach gelöschten Notiz-Daten wiederherstellen können

**NotesStorage-Datei-I/O vom Main Thread weg** ([645ce9e](https://github.com/inventory69/simple-notes-sync/commit/645ce9e))
- `saveNote`, `loadNote`, `loadAllNotes`, `deleteNote` sind jetzt suspend-Funktionen auf `Dispatchers.IO`
- Behebt Race-Condition-Crash in `loadAllNotes()` (FileNotFoundException zwischen listFiles/readText)
- Behebt leeres TextFieldState beim ersten Öffnen einer Notiz nach App-Start
- Behebt fälschliches PENDING-Markieren bei Zurück-Navigation aus leerem Editor
- Behebt „Notiz nicht gefunden"-Anzeige im Widget: `loadNoteSync()` läuft jetzt innerhalb `provideContent`, sodass jedes Widget-Update frische Daten lädt

**Editor-State-Flackern beim asynchronen Notiz-Laden verhindern** ([b7b3a1c](https://github.com/inventory69/simple-notes-sync/commit/b7b3a1c))
- Async-Laden zeigte 1+ Frames lang TEXT-Mode-Defaults, was bei Checklisten kurzzeitig falschen TopBar-Titel und falschen Inhalts-Typ verursachte
- `isNewNote=false` wird jetzt synchron vor der Coroutine gesetzt; isLoading gated den gesamten Screen

**Mutex-geschütztes Deletion-Tracking nutzen** ([e777259](https://github.com/inventory69/simple-notes-sync/commit/e777259))
- `deleteNote()` nutzt jetzt `trackDeletionSafe()`, um Race Conditions bei Batch-Löschungen zu verhindern; die ungeschützte Legacy-Variante ist deprecated

**Listen-Scrollposition beim Rückkehren aus dem Editor erhalten** ([c5b4955](https://github.com/inventory69/simple-notes-sync/commit/c5b4955))
- Neue-Notiz-Erkennung vom unsortierten Load in den sortierten Flow verschoben — Bearbeiten einer existierenden Notiz setzt die Scrollposition nicht mehr zurück

**Navigation-Flags über Process Death persistieren** ([78b331b](https://github.com/inventory69/simple-notes-sync/commit/78b331b))
- `cameFromEditor`/`cameFromSettings` werden via `onSaveInstanceState` gespeichert/wiederhergestellt — verhindert falsches Scroll-to-Top und Sync-Unterdrückung nach System-Process-Kill

**onSave-Sync nach Editor-Löschung auslösen** ([5c7f008](https://github.com/inventory69/simple-notes-sync/commit/5c7f008))
- `deleteNoteFromEditor` löst jetzt einen Sync aus, um die Löschung sofort an den Server zu propagieren — konsistent mit `saveNote`

**Erreichbarkeits-Check für Settings-`syncNow()`** ([d1928be](https://github.com/inventory69/simple-notes-sync/commit/d1928be))
- Der „Jetzt synchronisieren"-Pfad in den Einstellungen war der einzige Aufrufer, der `SyncGateChecker.isServerReachable()` umging — unerreichbare Server lösten FATAL-Exceptions statt sauberem Abbruch aus

**HTTP-HEAD-Check im Erreichbarkeits-Gate** ([13ad82e](https://github.com/inventory69/simple-notes-sync/commit/13ad82e))
- `SyncGateChecker` führt nach dem TCP-Socket-Check einen HEAD-Request aus, um sicherzustellen, dass der Server tatsächlich HTTP spricht — verhindert False-Positives bei Servern mit TLS-Problemen

**Zeitstempel-basierte Stale-Sync-State-Erkennung** ([bd394fa](https://github.com/inventory69/simple-notes-sync/commit/bd394fa))
- `SyncStateManager` setzt `SYNCING`-Zustand älter als 5 Minuten automatisch zurück; aufgerufen aus `Application.onCreate` und `MainViewModel.init`, um sowohl Process Death als auch Configuration Changes abzudecken

**Logging in 18 stillen Catch-Blöcken** ([728f33a](https://github.com/inventory69/simple-notes-sync/commit/728f33a))
- `catch (_: Exception)` durch geloggte Exceptions ersetzt in `ImportWizard`, `WebDavSyncService`, `ConnectionManager`, `SyncGateChecker`, `ThemePreferences`, `MainViewModel`, `NoteDownloader` und Widget-Code

**Logging und Nutzer-Hinweise für stille Fehler-Pfade** ([e6dac28](https://github.com/inventory69/simple-notes-sync/commit/e6dac28))
- `WidgetConfig` loggt jetzt Fehler; Import zeigt einen sichtbaren Hinweis, wenn trotz Kandidaten null Notizen importiert wurden

**Logging für 403-Workaround in `SafeSardineWrapper.exists`** ([4917fc4](https://github.com/inventory69/simple-notes-sync/commit/4917fc4))
- Warnung im Log, wenn der Jianguoyun-403-als-existiert-Workaround greift, sodass False-Positives in Debug-Logs sichtbar werden

**Null-Check für `sardine.getInputStream` in `readContent`** ([98a778f](https://github.com/inventory69/simple-notes-sync/commit/98a778f))
- Sardine kann für nicht existierende Ressourcen null zurückgeben; Safe-Call verhindert NPE beim Import

**Deprecated-APIs und Lint-Warnungen behoben** ([6b87dd2](https://github.com/inventory69/simple-notes-sync/commit/6b87dd2))
- `LocalClipboardManager` → `LocalClipboard` + `ClipEntry`
- `Icons.Filled.PlaylistAdd` → `Icons.AutoMirrored.Filled.PlaylistAdd`
- `EncryptedSharedPreferences`/`MasterKey`: Suppression dokumentiert (kein Ersatz für Android 7+ verfügbar)
- Alle `SharedPreferences.edit().putX().apply()`-Ketten zu KTX-`edit { }`-Blöcken konvertiert

**NPE in UrlValidator bei fehlerhaften URLs verhindern** ([1a3c6a7](https://github.com/inventory69/simple-notes-sync/commit/1a3c6a7))
- `parsedUrl.host` kann bei URLs wie `http:///path` null sein; Safe-Call mit Early-Return

**Hardcoded Deutsch im Akkuoptimierungs-Fallback ersetzen** ([98c39a6](https://github.com/inventory69/simple-notes-sync/commit/98c39a6))
- `ComposeSettingsActivity` nutzt jetzt die existierende String-Resource `battery_optimization_open_settings_failed`

**Hinweis bei Widget-Konfig-Ladefehler** ([8d7d03f](https://github.com/inventory69/simple-notes-sync/commit/8d7d03f))
- Die Widget-Konfigurations-Activity loggt jetzt den Fallback auf Defaults und zeigt einen Hinweis, wenn die vorherige Konfiguration nicht geladen werden konnte

### ✨ Verbesserungen

**Alle Toast-Nachrichten zu Material 3 Snackbar migriert** ([a834e25](https://github.com/inventory69/simple-notes-sync/commit/a834e25))
- Alle 9 `Toast.makeText()`-Aufrufstellen durch ViewModel-getriebene Snackbar-Events ersetzt — einheitliches UX
- `emitSnackbar()`-Helper in `MainViewModel` und `NoteEditorViewModel` ergänzt; `showToast()`-Extension deprecated

**Zentrale Spacing-Tokens** ([db4ce8f](https://github.com/inventory69/simple-notes-sync/commit/db4ce8f))
- `SpacingXSmall` (2dp), `SpacingMediumLarge` (12dp), `SpacingXXLarge` (32dp) zu `Dimensions` ergänzt; `MarkdownRenderer` auf zentrale Tokens migriert

**Hardcoded Legacy-Pfad-Filter durch Konstanten ersetzen** ([5f4d044](https://github.com/inventory69/simple-notes-sync/commit/5f4d044))
- `Constants.DEFAULT_SYNC_FOLDER_NAME` und `SyncUrlBuilder.MARKDOWN_SUFFIX` statt Magic Strings im Root-Fallback-Filter

**`DEFAULT_OFFLINE_MODE`-Konstante extrahieren** ([051054d](https://github.com/inventory69/simple-notes-sync/commit/051054d))
- Magic-Boolean in 3 `getBoolean()`-Aufrufen ersetzt; Kommentar dokumentiert, warum Default `true` ist (sicher bei Erstinstallation)

### 🔧 Interne Änderungen

- **StateFlow-Migration im `NoteEditorViewModel`** ([9071905](https://github.com/inventory69/simple-notes-sync/commit/9071905)) — `existingNote`, `isDirty`, `hasUnsavedChecklistEdits`, `isRestoringSnapshot` werden jetzt von `MutableStateFlow` getragen
- **In-Memory-Cache für `loadAllNotes` mit 2s TTL** ([8b74b43](https://github.com/inventory69/simple-notes-sync/commit/8b74b43)) — verhindert wiederholtes Lesen und Parsen aller JSON-Dateien bei jedem onResume; race-sicher via `AtomicLong`-Versions-Counter
- **`android.util.Log` durch Project Logger in 4 Dateien ersetzt** ([57c3246](https://github.com/inventory69/simple-notes-sync/commit/57c3246)) — `DragDropListState`, `NoteEditorScreen`, `ChecklistItemRow`, `SettingsViewModel`
- **`getTimeoutMs` in `ConnectionManager` dedupliziert** ([ea05e03](https://github.com/inventory69/simple-notes-sync/commit/ea05e03)) — `SyncGateChecker` delegiert jetzt
- **`BatteryOptimizationHelper` extrahiert** ([c3a1e3b](https://github.com/inventory69/simple-notes-sync/commit/c3a1e3b)) — `ComposeSettingsActivity` und `ComposeMainActivity` dedupliziert; `setAutoSync()` zeigt den Dialog nur, wenn nicht bereits exempt
- **Schreibreihenfolge SharedPreferences/StateFlow vereinheitlicht** ([908493b](https://github.com/inventory69/simple-notes-sync/commit/908493b)) — erst Prefs, dann State; In-Memory-Zustand divergiert nicht mehr bei Teilfehlern
- **`WidgetUpdateHelper` extrahiert** ([00f66db](https://github.com/inventory69/simple-notes-sync/commit/00f66db)) — einheitlicher Helper für das `GlanceAppWidgetManager → getGlanceIds → forEach update`-Pattern
- **`@Immutable` auf `Note` dokumentiert** ([15c6a12](https://github.com/inventory69/simple-notes-sync/commit/15c6a12))
- **Leere Product Flavors dokumentiert** ([602c06a](https://github.com/inventory69/simple-notes-sync/commit/602c06a))
- **Redundantes `viewBinding = false` entfernt** ([0e02124](https://github.com/inventory69/simple-notes-sync/commit/0e02124))
- **Widget-Magic-Numbers in benannte Konstanten extrahiert** ([2a84b32](https://github.com/inventory69/simple-notes-sync/commit/2a84b32))
- **Sichere Long-zu-Int-Konvertierung für Socket-Timeout** ([b77ac4d](https://github.com/inventory69/simple-notes-sync/commit/b77ac4d))
- **`MAX_LOG_ENTRIES` von 500 auf 5000 erhöht** ([b18fa8f](https://github.com/inventory69/simple-notes-sync/commit/b18fa8f)) — vollständige Sync-Zyklen mit 30+ Notizen können 500 Zeilen überschreiten
- **Toten Legacy-`toReadableTime` ohne Context-Param entfernt** ([d3ea343](https://github.com/inventory69/simple-notes-sync/commit/d3ea343))
- **Versions-Bump 2.2.0 → 2.3.0** ([71cf215](https://github.com/inventory69/simple-notes-sync/commit/71cf215))

### 🌍 Übersetzungen

- Chinesisch (vereinfacht) über Weblate aktualisiert ([1be36bb](https://github.com/inventory69/simple-notes-sync/commit/1be36bb)) — danke an [@heretic43](https://github.com/heretic43)!

Übersetzungs-Hosting freundlicherweise bereitgestellt von [Weblate](https://hosted.weblate.org/projects/simple-notes-sync/) — danke für das Sponsoring von Open-Source-Projekten! 🙏

### 🙏 Danksagungen

- [@angeld-jr2](https://github.com/angeld-jr2) — meldete den Backup-Validierungs-Crash und lieferte das Debug-Log, das den Phantom-Notizen-Bug diagnostizierbar machte
- [@Ichigo-Meow](https://github.com/Ichigo-Meow) — meldete das MKCOL/WebDAV-Validierungs-Problem ([#55](https://github.com/notedav/notedav-android/issues/55))
- [@minosimo](https://github.com/minosimo) — meldete die Markdown-Auto-Sync-Regression ([#50](https://github.com/notedav/notedav-android/issues/50))
- MrsMinchen — beigetragen: Widget-Checklisten-Sortier-Fix
- freemen — meldete das fehlende Auto-Speichern bei Sortier-Änderungen

---

## [2.2.0] - 2026-03-30

### ✨ Neue Features

**Share-Intent: Text als neue Notiz oder Checkliste empfangen** ([766f67e](https://github.com/inventory69/simple-notes-sync/commit/766f67e))
- Text/plain-Share-Intents aus anderen Apps als neue Notizen oder Checklisten empfangen
- Danke an [@madelgijs](https://github.com/madelgijs) für den Feature-Wunsch! ([Discussion #46](https://github.com/inventory69/simple-notes-sync/discussions/46))

**Neue-Notiz-Shortcut-Widget** ([5c79ab6](https://github.com/inventory69/simple-notes-sync/commit/5c79ab6))
- Homescreen-Widget mit Auto-Layout zum schnellen Erstellen neuer Notizen
- Danke an [@Stowaway2979](https://github.com/Stowaway2979) für den Feature-Wunsch! ([Discussion #49](https://github.com/inventory69/simple-notes-sync/discussions/49))

**Checklisten-Button in Markdown-Toolbar** ([2157a09](https://github.com/inventory69/simple-notes-sync/commit/2157a09))
- Checklisten-Items direkt aus der Markdown-Editor-Toolbar einfügen

**Checklisten-Item-Kontextmenü: Kopieren, Duplizieren, In-Checkliste-Kopieren** ([d98edd7](https://github.com/inventory69/simple-notes-sync/commit/d98edd7))
- Fokussiertes MoreVert-Menü an Checklisten-Items mit Text kopieren, Item duplizieren und Item in andere Checkliste kopieren
- Danke an freemen für den Feature-Wunsch!

**Auto-Einklappen erweiterter Items beim Ziehen** ([c030794](https://github.com/inventory69/simple-notes-sync/commit/c030794))
- Erweiterte Checklisten-Items klappen automatisch ein wenn Drag-and-Drop startet

### 🐛 Fehlerbehebungen

**Checklisten-Titel-Korruption durch fehlende Leerzeile behoben** ([c6cd50e](https://github.com/inventory69/simple-notes-sync/commit/c6cd50e))
- **Kritischer Fix:** `toMarkdown()` hat keine Leerzeile zwischen `# Titel` und erstem Checklisten-Item geschrieben → progressive Titel-Korruption bei jedem Sync-Zyklus (erstes Item wurde in den Titel verschluckt)
- Defensives Parsing in `fromMarkdown()` und `fromJson()` erkennt und repariert korrupte Titel
- Einmalige Migration repariert alle lokal gespeicherten korrupten Checklisten-Notizen beim ersten Start nach dem Update
- CRLF-Zeilenumbruch-Normalisierung im Markdown-Parser verhindert Parse-Fehler bei Windows-bearbeiteten Dateien
- Korruptions-Warn-Logging im Markdown-Sync-Import zur Überwachung
- Danke an freemen für die Hilfe beim Aufspüren der Korruptions-Kaskade!

**WiFi-Sync-WorkManager-Fallback** ([ee0b54c](https://github.com/inventory69/simple-notes-sync/commit/ee0b54c))
- Connectivity-Change-WorkManager-Fallback für zuverlässigen WiFi-getriggerten Sync hinzugefügt

### 🌍 Übersetzungen

- Chinesisch (vereinfacht) über Weblate aktualisiert ([9bcd4db](https://github.com/inventory69/simple-notes-sync/commit/9bcd4db), [864b23e](https://github.com/inventory69/simple-notes-sync/commit/864b23e))

### 📦 Code-Qualität

- APK-Packaging optimiert: gebündelte kotlin_builtins und LICENSE-Dateien entfernt (−28 KB)

---

## [2.1.0] - 2026-03-26

### 🐛 Fehlerbehebungen & UX-Verbesserungen

**Editor-Toolbar-Skalierung für schmale Displays** ([9b6ee8a](https://github.com/inventory69/simple-notes-sync/commit/9b6ee8a))
- Adaptive Toolbar: auf breiten Displays volle Titel + Undo/Redo in der Toolbar; auf schmalen Displays / großer Schriftskalierung: gekürzte Titel („Bearbeiten", „Neu") + Undo/Redo im Overflow-Menü
- Verhindert Textumbruch auf kleinen Bildschirmen und bei hoher Barrierefreiheits-Schriftskalierung
- Danke an [@xdpirate](https://github.com/xdpirate) für die Meldung! ([#48](https://github.com/notedav/notedav-android/issues/48))

**Markdown-Vorschau als Standardansicht** ([f8b15a5](https://github.com/inventory69/simple-notes-sync/commit/f8b15a5))
- Bestehende Textnotizen öffnen jetzt standardmäßig in der Markdown-Vorschau
- Neue Notizen starten weiterhin im Bearbeitungsmodus mit automatischem Tastatur-Fokus
- Danke an [@james0336](https://github.com/james0336), [@isawaway](https://github.com/isawaway) und MrsMinchen für den Vorschlag!

### 📝 Dokumentation & Metadaten

**Lizenz-Metadaten korrigiert** ([89667d1](https://github.com/inventory69/simple-notes-sync/commit/89667d1))
- Verbleibende Apache-2.0-Referenzen in F-Droid-Changelogs (versionCode 27) korrigiert — zeigen jetzt alle korrekt AGPL v3

**Issue-Templates vereinfacht** ([5a56cf4](https://github.com/inventory69/simple-notes-sync/commit/5a56cf4))
- Bug-Report- und Frage-Templates neu geschrieben: nur Englisch, weniger Pflichtfelder, aufgeräumteres Layout
- Danke an [@xdpirate](https://github.com/xdpirate) für das Feedback! ([#48](https://github.com/notedav/notedav-android/issues/48))

**Geplante Features v2.2.0** ([5e9168b](https://github.com/inventory69/simple-notes-sync/commit/5e9168b))
- Share-Intent ([Discussion #46](https://github.com/inventory69/simple-notes-sync/discussions/46) von [@madelgijs](https://github.com/madelgijs)), Neue-Notiz-Shortcut-Widget ([Discussion #49](https://github.com/inventory69/simple-notes-sync/discussions/49) von [@Stowaway2979](https://github.com/Stowaway2979)), Markdown-Checklisten-Button und Checklisten-Item-Kopieren zur Roadmap hinzugefügt

### 📦 Code-Qualität

**Detekt / Lint / ProGuard-Audit** ([b9e6782](https://github.com/inventory69/simple-notes-sync/commit/b9e6782))
- Vollständiger Code-Qualitäts-Audit: detekt, lint, ktlint, ProGuard und Unit-Tests nach allen v2.1.0-Änderungen verifiziert

---

## [2.0.0] - 2026-03-20

### 🎨 Kompletter Compose-Rewrite, Multi-Theme-System & Architektur-Überarbeitung

Major-Release: vollständige Migration zu Jetpack Compose, Entfernung aller Legacy-View-Codes (~2.300 Zeilen gelöscht), komplettes WebDavSyncService-Refactoring in fokussierte Module, Multi-Theme-System mit 7 Farbschemata und animierten Übergängen, Material 3 Shared-Axis-Navigation, Checklisten-Drag-and-Drop-Rewrite, umfassende Sync-Zuverlässigkeitsfixes und modernisierte Abhängigkeiten.

### ✨ Neue Features

**Multi-Theme-System mit animierten Übergängen und getönten Oberflächen** ([315c0a5](https://github.com/inventory69/simple-notes-sync/commit/315c0a5))
- Neuer ThemeMode-Selector: System, Hell, Dunkel, AMOLED
- 7 Farbschemata: Standard, Blau, Grün, Rot, Lila, Orange, Dynamisch (Material You ab API 31)
- Live-Vorschau mit Farbfeldern in den Anzeige-Einstellungen
- Crossfade-Theme-Übergänge (500 ms) — flüssig auch in Debug-Builds
- Getönte Oberflächenpaletten für alle Farbschemata (Notizkarten passen zum gewählten Theme)
- Status- und Navigationsleistenfarben synchronisieren sich bei Theme-Wechsel

**Grid-Spalten-Skalierungssteuerung** ([3d4c2e0](https://github.com/inventory69/simple-notes-sync/commit/3d4c2e0))
- Umschalten zwischen automatischer Grid-Skalierung (adaptive 150dp) und fester Spaltenanzahl
- Manuelle Spaltenanzahl 1–5 über Chip-Selector mit Mini-Grid-Vorschau
- Abschnitt nur sichtbar wenn Grid-Modus aktiv
- In Backup/Restore enthalten

**Undo/Redo direkt in der TopAppBar** ([75edf00](https://github.com/inventory69/simple-notes-sync/commit/75edf00))
- Undo und Redo vom Overflow-Menü zu direkten TopAppBar-Aktionen verschoben
- Buttons respektieren canUndo/canRedo-State und erscheinen ausgegraut wenn nicht verfügbar

**Anzeigemodus-Chip-Selector** ([046f325](https://github.com/inventory69/simple-notes-sync/commit/046f325))
- Radiogruppe durch Icon-über-Label-Chips ersetzt (konsistent mit Theme-/Farb-Selektoren)
- Einstellungs-Untertitel zeigt Anzeigemodus, Theme und Farbschema (z.B. „Listenansicht · Dunkel · Standard")

**Vollständiges App-Einstellungen-Backup/-Restore** ([4d07c11](https://github.com/inventory69/simple-notes-sync/commit/4d07c11))
- Backup/Restore umfasst jetzt alle Einstellungen: Server, Sync, Markdown, Anzeige, Notiz-Verhalten, Benachrichtigungen

**Autosave-Status in Anzeige-Einstellungen** ([92da701](https://github.com/inventory69/simple-notes-sync/commit/92da701))
- Anzeige-Einstellungen-Untertitel zeigt Autosave-Status statt Theme-Info

**Logging-Deaktivierungs-Dialog nach Export** ([2525a85](https://github.com/inventory69/simple-notes-sync/commit/2525a85))
- Nach dem Teilen der Debug-Logs fragt ein Dialog, ob das Datei-Logging deaktiviert werden soll

**Material 3 Shared-Axis-Übergänge** ([3f5d19d](https://github.com/inventory69/simple-notes-sync/commit/3f5d19d), [365b0dd](https://github.com/inventory69/simple-notes-sync/commit/365b0dd))
- Horizontale Shared-Axis-Übergänge (Slide + Fade) für alle Navigationen
- Konsistente Animationen für Zurück-Pfeil und Wisch-Geste ab API 34

### 🐛 Fehlerbehebungen

**Checklisten-Drag-and-Drop-Rewrite** ([89cc9a6](https://github.com/inventory69/simple-notes-sync/commit/89cc9a6))
- Kompletter Rewrite von DragDropListState (~200 → 797 Zeilen): unkontrolliertes Auto-Scroll, Index-Desync bei Separator-Kreuzungen, gleichzeitige Swap-Race-Conditions und Swap-Oszillation an Viewport-Kanten behoben
- Key-basiertes Item-Tracking, kontinuierliche Auto-Scroll-Schleife mit Mutex-gesperrten Swaps, Anti-Flapping-Guard, Viewport-Sicherheitschecks

**Offline-Server-Löschungen in Warteschlange** ([1a5c889](https://github.com/inventory69/simple-notes-sync/commit/1a5c889))
- Bei „Überall löschen" werden Notizen jetzt in eine Warteschlange gestellt und beim nächsten Sync verarbeitet, statt lautlos verloren zu gehen

**WebDAV-403-Kompatibilität** ([9523733](https://github.com/inventory69/simple-notes-sync/commit/9523733))
- Jianguoyun-WebDAV gibt 403 für HEAD auf Collections zurück — wird jetzt korrekt als „existiert" behandelt statt „nicht gefunden". Danke [@james0336](https://github.com/james0336) für die Meldung!

**Thread-Sicherheit und Ressourcen-Lecks** ([2ab04d1](https://github.com/inventory69/simple-notes-sync/commit/2ab04d1), [3c31f61](https://github.com/inventory69/simple-notes-sync/commit/3c31f61))
- Activity-Leaks in NetworkMonitor behoben, syncStatus zu StateFlow migriert, fileLock für Logger, Race-Conditions in MainViewModel mit StateFlow.update{} eliminiert
- Alle InputStream-/Connection-Leaks in Sardine-Aufrufen geschlossen, File-I/O vom Main-Thread verlagert, HttpURLConnection-Leak im Server-Statuscheck behoben

**Sync-Zuverlässigkeit** ([ec4bb1c](https://github.com/inventory69/simple-notes-sync/commit/ec4bb1c), [3d02118](https://github.com/inventory69/simple-notes-sync/commit/3d02118), [150543c](https://github.com/inventory69/simple-notes-sync/commit/150543c))
- onResume-Sync-Throttle überlebt keinen Prozess-Neustart mehr (jetzt In-Memory)
- Falscher Sync nach Paket-Update verhindert (Race-Condition in NetworkMonitor)
- Auto-Sync bei Rückkehr vom Editor und Einstellungen übersprungen

**Layout-Skalierung für kleine Bildschirme und große Schriften** ([ef38a0e](https://github.com/inventory69/simple-notes-sync/commit/ef38a0e))
- Responsive Fixes: scrollbare Dialoge, FilterChipRow Spaltenlayout, adaptiver Grid-Schwellwert 180→150dp reduziert. Danke an Mama <3

**Leere Pluralformen in de/tr/uk** ([2db80a4](https://github.com/inventory69/simple-notes-sync/commit/2db80a4))
- Fehlende Pluralformen für Zeitangaben ergänzt — Zeitstempel waren auf Notizkarten in Deutsch, Türkisch und Ukrainisch unsichtbar

**Sprachauswahl auf API 33+** ([f54ef49](https://github.com/inventory69/simple-notes-sync/commit/f54ef49))
- Weiterleitung zu nativen App-Spracheinstellungen auf API 33+ statt In-App-Auswahl (eliminiert Activity-Neustart-Flash)

**Speichern-bei-Zurück-Race-Condition** ([afbef19](https://github.com/inventory69/simple-notes-sync/commit/afbef19))
- TextFieldState flushen und in onPause speichern um Datenverlust bei Zurück-Navigation zu verhindern

**Banner-Farb-Blitz** ([9b7a285](https://github.com/inventory69/simple-notes-sync/commit/9b7a285))
- Letzte sichtbare Banner-Farben während Dismiss-Animation einfrieren

**Splash-Screen-Blitz** ([a5e0899](https://github.com/inventory69/simple-notes-sync/commit/a5e0899))
- Splash-Screen bleibt sichtbar bis Notizen geladen sind — kein leerer Bildschirm mehr beim Kaltstart

**FAB-Scrim-Übergangs-Artefakt** ([833c30e](https://github.com/inventory69/simple-notes-sync/commit/833c30e), [2f75467](https://github.com/inventory69/simple-notes-sync/commit/2f75467))
- FAB-Scrim wird vor Activity-Transition-Erfassung auf unsichtbar gesetzt, Fade-Out-Animation wiederhergestellt

**Snackbar in Einstellungen** ([24c62b8](https://github.com/inventory69/simple-notes-sync/commit/24c62b8), [0c76087](https://github.com/inventory69/simple-notes-sync/commit/0c76087))
- Unzuverlässigen Toast durch Snackbar in allen Einstellungsscreens ersetzt, wird über Tastatur angezeigt

### 🏗️ Architektur & Refactoring

**WebDavSyncService-Aufteilung** ([e0abff4](https://github.com/inventory69/simple-notes-sync/commit/e0abff4) → [7f467d7](https://github.com/inventory69/simple-notes-sync/commit/7f467d7))
- Monolithischer 2.735-Zeilen-WebDavSyncService in 8 fokussierte Module aufgeteilt: SyncGateChecker, ETagCache, SyncTimestampManager, SyncExceptionMapper, SyncUrlBuilder, ConnectionManager, NoteUploader, NoteDownloader, MarkdownSyncManager

**Legacy-Code-Entfernung** ([901ca77](https://github.com/inventory69/simple-notes-sync/commit/901ca77), [39b6e9f](https://github.com/inventory69/simple-notes-sync/commit/39b6e9f), [fb64a31](https://github.com/inventory69/simple-notes-sync/commit/fb64a31))
- SettingsActivity (1.072 Zeilen), MainActivity (857 Zeilen), NoteEditorActivity (344 Zeilen), alle XML-Layouts/Menüs/Drawables gelöscht
- Compose-Activities sind jetzt die einzigen Implementierungen

**Modernisierung** ([dfd3b33](https://github.com/inventory69/simple-notes-sync/commit/dfd3b33), [ad137c3](https://github.com/inventory69/simple-notes-sync/commit/ad137c3), [65b6a26](https://github.com/inventory69/simple-notes-sync/commit/65b6a26), [9e547d2](https://github.com/inventory69/simple-notes-sync/commit/9e547d2), [07a7502](https://github.com/inventory69/simple-notes-sync/commit/07a7502))
- LocalBroadcastManager durch SharedFlow ersetzt, viewModelFactory-DSL, overridePendingTransition durch ActivityOptions (API 34+), alle @Suppress("DEPRECATION") entfernt, AlertDialog.Builder durch Compose-AlertDialog

### 📦 Abhängigkeiten & Build

**Dependency-Updates** ([b57512f](https://github.com/inventory69/simple-notes-sync/commit/b57512f))
- Kotlin 2.0.21 → 2.1.0, Compose BOM 2026.01 → 2026.03, Lifecycle 2.7 → 2.8.7, Coroutines 1.7 → 1.9, Navigation 2.7 → 2.8.5, Activity 1.8 → 1.9.3 und 15+ weitere

**Code-Qualität** ([cf95fcd](https://github.com/inventory69/simple-notes-sync/commit/cf95fcd), [3933df0](https://github.com/inventory69/simple-notes-sync/commit/3933df0))
- Alle Lint- und Detekt-Warnungen behoben, 500 unbenutzte Strings gelöscht, ktlint-Formatierung in 91 Dateien, Kotlin 2.3.20

**APK-Größenoptimierung** ([ce86b68](https://github.com/inventory69/simple-notes-sync/commit/ce86b68))
- R8/ProGuard-Keep-Regeln verschärft — APK-Größe 5,4 MB → 5,2 MB (-200 KB, classes.dex -507 KB)

**CI/CD** ([c6a3f25](https://github.com/inventory69/simple-notes-sync/commit/c6a3f25))
- Tag-basierter GitHub-Actions-Release-Workflow für Draft-Releases

### 📄 Lizenz

**Lizenzwechsel** ([6baaeda](https://github.com/inventory69/simple-notes-sync/commit/6baaeda))
- Von MIT zu AGPL v3 gewechselt

---

## [1.12.0] - 2026-03-12

### 🌍 Internationalisierung, Einstellungen & Community

Fokussiertes Release mit Chinesisch (vereinfacht) Lokalisierung, korrekten Pluralformen für Zeitangaben, Benachrichtigungsstatus-Anzeige in der Einstellungs-Übersicht und Liberapay-Spendenintegration in der README.

### 🌍 Übersetzungen

**Chinesisch (vereinfacht) Übersetzung** ([15a49d6](https://github.com/inventory69/simple-notes-sync/commit/15a49d6))
- Vollständige zh-CN Lokalisierung (547 Strings) basierend auf Weblate-Beitrag von [@heretic43](https://github.com/heretic43) ([#40](https://github.com/notedav/notedav-android/issues/40))
- App-Name bleibt als „Simple Notes" (nicht übersetzt)

### 🐛 Fehlerbehebungen

**Korrekte i18n-Pluralformen für Zeitangaben** ([c804964](https://github.com/inventory69/simple-notes-sync/commit/c804964))
- `time_minutes_ago`, `time_hours_ago` und `time_days_ago` von `<string>` zu `<plurals>` konvertiert für grammatisch korrekte Formen in Sprachen wie Ukrainisch
- `Extensions.kt` auf `getQuantityString` umgestellt
- Alle bestehenden Sprachen aktualisiert (en/de/tr/uk/zh)

### ✨ Neue Features

**Benachrichtigungsstatus in der Einstellungs-Übersicht** ([5d82e7d](https://github.com/inventory69/simple-notes-sync/commit/5d82e7d))
- Die Sync & Benachrichtigungen-Karte auf dem Einstellungs-Hauptscreen zeigt jetzt den aktuellen Benachrichtigungsstatus neben der Trigger-Anzahl an
- Drei Zustände: „Benachrichtigungen aktiv", „Nur Fehler und Warnungen", „Benachrichtigungen deaktiviert"
- Konsistent mit dem Zusammenfassungsstil der anderen Einstellungskarten

### 📝 Dokumentation

**Liberapay-Spendenintegration** ([7081286](https://github.com/inventory69/simple-notes-sync/commit/7081286))
- Shields.io-Spendenbadge in die Badge-Reihe von README.md und README.de.md eingefügt
- Offizieller Liberapay-Spendenbutton im Contributing-Abschnitt hinzugefügt
- Beide Sprachversionen (EN/DE) der README aktualisiert

---

## [1.11.0] - 2026-03-10

### 🔔 Benachrichtigungen, FAB-Überarbeitung & Checklisten-Sortierung

Fokussiertes Release mit konfigurierbaren Benachrichtigungseinstellungen und Android 13+ Berechtigungshandling, auf- und absteigende Sortierung nach Erstellungsdatum für Checklisten, überarbeitetem FAB-Overlay mit animiertem Scrim und vereinheitlichten Action-Pills, umstrukturierten Sync-Einstellungen, versteckten Entwickleroptionen und mehreren Bugfixes rund um Autosave-Verhalten und Sync-Zählung.

### ✨ Neue Features

**Benachrichtigungseinstellungen mit Berechtigungshandling** ([c1f5078](https://github.com/inventory69/simple-notes-sync/commit/c1f5078))
- Drei neue Toggles unter Sync & Benachrichtigungen: Global ein/aus, Nur-Fehler-Modus, Server-nicht-erreichbar-Warnung
- Vollständiger Android 13+ POST_NOTIFICATIONS Permission-Flow: Abfrage beim ersten Aktivieren, Erklärungsdialog bei Ablehnung, Weiterleitung zu App-Einstellungen bei dauerhafter Ablehnung
- Berechtigungsstatus wird bei jedem Screen-Resume geprüft — Toggle synchronisiert mit Systemstatus

**Checklisten nach Erstellungsdatum sortieren (auf- und absteigend)** ([a265e3c](https://github.com/inventory69/simple-notes-sync/commit/a265e3c))
- Neue Sortieroption „Erstellungsdatum ↑" (älteste zuerst) und „Erstellungsdatum ↓" (neueste zuerst)
- Jedes Checklisten-Item erhält einen `createdAt`-Zeitstempel, der über Bearbeitungen und Syncs erhalten bleibt
- Abwärtskompatibel: alte Items ohne Zeitstempel verwenden Index als Fallback
- Separator zwischen offenen/erledigten Gruppen bleibt bei beiden Richtungen erhalten

**Entwickleroptionen hinter Easter Egg versteckt** ([186a345](https://github.com/inventory69/simple-notes-sync/commit/186a345))
- Debug & Diagnose-Einstellungen standardmäßig ausgeblendet
- Freischaltung durch 5× Tippen auf die App-Info-Karte im Über-Screen (Android-Entwickleroptionen-Stil)
- Nur für die Sitzung: wird beim App-Neustart zurückgesetzt, nicht in SharedPreferences persistiert
- Countdown-Toast für die letzten 2 Taps, Bestätigungs-Toast bei Freischaltung

### 🐛 Fehlerbehebungen

**Autosave bei leeren Checklisten-Items ausgelöst** ([f7e25db](https://github.com/inventory69/simple-notes-sync/commit/f7e25db))
- Hinzufügen oder Löschen leerer Checklisten-Items löst kein Autosave mehr aus
- No-Change-Guard in `performSave()` und `saveOnBack()` überspringt Speichern wenn nur leere Items vom gespeicherten Stand abweichen
- Autosave-Indikator erscheint nicht mehr irreführend nach dem Hinzufügen eines leeren Items

**Markdown-Auto-Sync: Doppelzählung** ([7dd092e](https://github.com/inventory69/simple-notes-sync/commit/7dd092e))
- Das Erstellen einer Notiz mit aktiviertem Markdown-Auto-Sync zeigt nicht mehr „2 Notizen synchronisiert" statt 1
- Exportierte Markdown-Dateien werden im selben Sync-Zyklus per Notiz-ID-Tracking vom Re-Import ausgeschlossen
- Technische Re-Uploads nach Markdown-Import zählen nicht mehr zum Sync-Count
- `null` vs. `emptyList()`-Inkonsistenz im Checklisten-Inhaltsvergleich behoben

**Irreführendes „Markdown importieren"-Banner bei unveränderter Dateilage** ([e352ce1](https://github.com/inventory69/simple-notes-sync/commit/e352ce1))
- Progress-Banner zeigt keinen Dateinamen (z. B. „Test Neu.md") mehr wenn tatsächlich 0 Dateien importiert werden
- Fast-Path überspringt die IMPORTING_MARKDOWN-Phase vollständig wenn alle Server-Dateien unverändert sind
- Dateiname im Progress-Update wird nur noch gesetzt wenn die Datei tatsächlich heruntergeladen wird

### 🎨 UI-Verbesserungen

**Animierter FAB-Scrim und verbesserte Farben** ([4a8a202](https://github.com/inventory69/simple-notes-sync/commit/4a8a202))
- FAB-Overlay deckt jetzt den gesamten Bildschirm ab, inklusive Statusleiste (aus dem Scaffold herausbewegt)
- Semi-transparenter animierter Scrim (50 % Schwarz, 250 ms Tween) ersetzt transparentes Dismiss-Overlay
- Sub-Action-Farben von `secondaryContainer` auf `primaryContainer` geändert für bessere Hierarchie

**Vereinheitlichte Action-Pills** ([847154f](https://github.com/inventory69/simple-notes-sync/commit/847154f))
- Label-Text und Icon in einer einzigen breiten Pill pro Aktion zusammengefasst (Aegis Authenticator-Stil)
- Gesamte Pill ist ein Klickziel — kein separates Label + Icon-FAB mehr
- Verwendet `surfaceContainerHigh` / `onSurface` für konsistente Darstellung im Dark Mode

**Sync-Einstellungen umstrukturiert** ([e9d48cb](https://github.com/inventory69/simple-notes-sync/commit/e9d48cb))
- Screen umbenannt von „Sync-Einstellungen" zu „Sync & Benachrichtigungen"
- Sektions-Header umbenannt von „Netzwerk & Performance" zu „Netzwerk"
- Sub-Header „Sofort-Sync" und „Hintergrund-Sync" entfernt für saubereres Layout
- Sync-Trigger, Netzwerk und Benachrichtigungen in separate Composables extrahiert für isolierte Recomposition

**Smooth Fade-Transitions in der Settings-Navigation** ([1ef565d](https://github.com/inventory69/simple-notes-sync/commit/1ef565d))
- Alle Settings-Routen nutzen jetzt einen 700 ms Fade statt des abrupten Standard-Crossfades
- Global auf NavHost-Ebene definiert — kein duplizierter Code pro Route

### 🌍 Übersetzungen

Dank an [@FromKaniv](https://github.com/FromKaniv) für die ukrainische Übersetzung und [@ksuheyl](https://github.com/ksuheyl) für die türkische Übersetzung!

---

## [1.10.0] - 2026-03-01

### ✏️ Editor-Überarbeitung, Teilen / Export & Sync-Zuverlässigkeit

Großes Release mit PDF-Export, Text- und Kalender-Teilen, überarbeitetem FAB-Menü, Löschen aus dem Editor mit Rückgängig, Batch-Serverlöschung mit Fortschrittsanzeige, adaptiven Tablet-Layouts, WorkManager-Zuverlässigkeitsverbesserungen und echten deterministischen Fortschrittsbalken für alle Sync-Phasen.

### ✨ Neue Features

**Teilen & Exportieren aus dem Editor** ([e2b9f79](https://github.com/inventory69/simple-notes-sync/commit/e2b9f79), [2aca873](https://github.com/inventory69/simple-notes-sync/commit/2aca873), [57c4e96](https://github.com/inventory69/simple-notes-sync/commit/57c4e96)) _(Danke an [@james0336](https://github.com/james0336) für den PDF-Export-Wunsch!)_
- Neues Überlaufmenü (⋮) in der Editor-Toolbar: Als Text teilen, Als PDF teilen, In Kalender exportieren
- PDF nativ über `PdfDocument`-API erstellt — keine Drittanbieter-Bibliothek erforderlich
- Teilen via `FileProvider` für sichere Freigabe mit beliebigen PDF-Viewern
- Kalender-Export füllt Titel, ganztägiges Startdatum (heute) und Notizinhalt als Beschreibung vor

**Aufklappendes FAB-Menü** ([85d68c4](https://github.com/inventory69/simple-notes-sync/commit/85d68c4), [61788e3](https://github.com/inventory69/simple-notes-sync/commit/61788e3))
- FAB durch Speed-Dial ersetzt: Tippen auf `+` zeigt animierte Sub-Action-Buttons für Text-Notiz und Checkliste
- `+`-Icon rotiert zu `×` beim Aufklappen; Sub-Actions gleiten mit gestaffelter Feder-Animation ein
- Transparentes Dismiss-Overlay schließt das Menü beim Tippen außerhalb
- Sub-Action-Buttons und Label-Pills nutzen `secondaryContainer`-Farbe als visuelle Einheit
- Stärkere Schatten-Elevation (8–10 dp) für klare visuelle Trennung vom Notiz-Grid in hellem und dunklem Theme

**Notiz aus Editor löschen mit Rückgängig** ([f3fd806](https://github.com/inventory69/simple-notes-sync/commit/f3fd806))
- Löschaktion von blockierendem Dialog auf ein Bottom Sheet umgestellt
- Nach Bestätigung schließt der Editor und der Hauptscreen zeigt eine timed Rückgängig-Snackbar
- Rückgängig stellt die Notiz wieder her und bricht eine geplante Server-Löschung ab

**Batch-Serverlöschung mit Fortschrittsanzeige** ([39a873f](https://github.com/inventory69/simple-notes-sync/commit/39a873f))
- Neue `DELETING`-Sync-Phase im Banner beim Batch-Löschen mehrerer Notizen vom Server
- Fortschrittsbalken zeigt `aktuell / gesamt` mit dem aktuellen Notiz-Titel
- Phase wechselt sanft zu `COMPLETED` mit einer Ergebnis-Meldung

**Adaptive Layouts für Tablets & Querformat** ([a117cbe](https://github.com/inventory69/simple-notes-sync/commit/a117cbe))
- Editor-Inhalt auf maximal 720 dp Breite begrenzt und auf breiten Bildschirmen zentriert
- Einstellungs-Screens auf maximal 600 dp Breite begrenzt und zentriert
- Haupt-Grid nutzt `Adaptive(180 dp)` Spalten — auf Tablets und im Querformat erscheinen automatisch mehr Spalten
- Vorbereitung für Android 16 (targetSdk 36), das `screenOrientation`-Locks auf Displays ≥ 600 dp ignoriert

**Rückgängig/Wiederherstellen im Notiz-Editor** ([484bf3a](https://github.com/inventory69/simple-notes-sync/commit/484bf3a))
- Vollständige Undo/Redo-Unterstützung für Text-Notizen und Checklisten via Toolbar-Buttons
- Debounced Snapshots: schnelles Tippen wird zu einem einzelnen Undo-Schritt gruppiert (500 ms Fenster)
- Stack auf 50 Einträge begrenzt; wird beim Notizwechsel geleert
- Wiederhergestellte Snapshots aktualisieren die Cursor-Position korrekt

**Konfigurierbarer WebDAV-Verbindungs-Timeout** ([b1aebc4](https://github.com/inventory69/simple-notes-sync/commit/b1aebc4))
- Neuer Settings-Slider (1–30 s, Standard 8 s) zur Konfiguration des WebDAV-Timeouts
- Wird auf alle OkHttpClient-Instanzen angewendet (Connect, Read, Write)
- Einheitliche Fehlermeldungen für Timeout, Auth-Fehler, Nicht gefunden und Server-Fehler

**Markdown-Auto-Sync Timeout-Schutz** ([7f74ae9](https://github.com/inventory69/simple-notes-sync/commit/7f74ae9))
- Aktivierung von Markdown-Auto-Sync hat jetzt einen 10-s-Timeout für den initialen Export
- UI-Toggle aktualisiert optimistisch und kehrt bei Fehler oder Timeout zurück
- Verhindert, dass der Einstellungs-Screen bei unerreichbaren Servern hängt

**Speichern beim Zurücknavigieren** ([402382c](https://github.com/inventory69/simple-notes-sync/commit/402382c)) _(Danke an [@GitNichtGibtsNicht](https://github.com/GitNichtGibtsNicht) für den Autosave-beim-Zurück-Wunsch!)_
- Ungespeicherte Notizen werden beim Verlassen des Editors automatisch gespeichert (System-Zurück + Toolbar-Zurück)
- Nur aktiv wenn Autosave aktiviert ist; synchrones Speichern ohne Sync auszulösen
- Autosave-Toggle-Beschreibung erwähnt jetzt dieses Verhalten

### 🐛 Fehlerbehebungen

**Download-Fortschritt immer indeterminate** ([c83aae3](https://github.com/inventory69/simple-notes-sync/commit/c83aae3))
- `ParallelDownloader` trackte `abgeschlossen / gesamt` intern korrekt, aber `syncNotes()` hat `total = 0` hardcodiert
- Behoben: `total` wird jetzt korrekt weitergegeben → DOWNLOADING-Phase zeigt einen echten `LinearProgressIndicator`
- `importMarkdownFiles()` meldet jetzt ebenfalls Datei-für-Datei-Fortschritt: Banner zeigt `X / Y dateiname.md` mit determiniertem Balken

**FGS-Timeout auf Android 15+** ([1e6eb64](https://github.com/inventory69/simple-notes-sync/commit/1e6eb64))
- `ensureActive()`-Checkpoints in der Download-Schleife und beim Markdown-Import von `WebDavSyncService` hinzugefügt, damit Coroutines bei WorkManager-Abbruch auf targetSdk 35+ sofort reagieren
- `CancellationException`-Handler in `SyncWorker` loggt jetzt den Stop-Grund (API 31+)

**WorkManager-Quota / Standby-Stops nicht sichtbar** ([3d66a19](https://github.com/inventory69/simple-notes-sync/commit/3d66a19))
- Detailliertes Stop-Reason-Logging: 16 WorkManager-Stop-Codes auf lesbare Namen gemappt
- Wenn ein Sync durch JobScheduler-Quota oder App-Standby gestoppt wird, erscheint beim nächsten App-Start ein Info-Banner

**Konsistente Position des Editor-Überlaufmenüs** ([242ece3](https://github.com/inventory69/simple-notes-sync/commit/242ece3))
- Überlaufmenü (⋮) ist jetzt am `⋮`-Button verankert, auch bei Checklisten-Notizen
- Zuvor war das Menü an der äußeren Actions-`Row` verankert und erschien bei Checklisten zu weit links

**Markdown-Import: Inhalt vor Überschrift verloren** ([e33ac23](https://github.com/inventory69/simple-notes-sync/commit/e33ac23))
- Inhalt vor dem ersten `#`-Heading wurde beim Markdown-Import still verworfen
- Checklisten-Erkennung verbessert: mehr Item-Muster werden jetzt erkannt

**Checklisten-Autosave nicht bei Item-Änderungen ausgelöst** ([5401df3](https://github.com/inventory69/simple-notes-sync/commit/5401df3))
- Löschen, Hinzufügen und Verschieben von Checklisten-Items markiert die Notiz jetzt korrekt als geändert und löst Autosave aus

**Minimales Scrollen beim Hinzufügen neuer Checklisten-Items** ([c2fbe0b](https://github.com/inventory69/simple-notes-sync/commit/c2fbe0b))
- Neue Checklisten-Items scrollen nur so weit, dass das Item sichtbar wird, statt zur Listenoberseite zu springen

**Falsches Autosave beim Tippen in Checkliste** ([9ea7089](https://github.com/inventory69/simple-notes-sync/commit/9ea7089))
- Antippen eines Checklisten-Items zum Platzieren des Cursors löst kein falsches Autosave mehr aus
- No-Op-Guards in `updateChecklistItemText()` und `updateChecklistItemChecked()`

**Undo auf Originalzustand löste trotzdem Autosave aus** ([cf5027b](https://github.com/inventory69/simple-notes-sync/commit/cf5027b))
- Rückgängig-Machen aller Änderungen zum letzten Speicherzustand setzt `isDirty` jetzt korrekt zurück und bricht das ausstehende Autosave ab
- Neues `savedSnapshot`-Property erfasst den Zustand beim Laden und nach jedem expliziten Speichern

**Fremde JSON-Dateien unnötig heruntergeladen** ([c409243](https://github.com/inventory69/simple-notes-sync/commit/c409243))
- Nicht-Notiz-JSON-Dateien (z.B. `google-services.json`) werden jetzt vor dem Download via UUID-Format-Check gefiltert

**Notiz-Anzahl-Strings nicht korrekt pluralisiert** ([8ca8df3](https://github.com/inventory69/simple-notes-sync/commit/8ca8df3))
- Notiz-Anzahl-Strings in korrekte Android-Pluralformen konvertiert (EN + DE)

### 🎨 UI-Verbesserungen

**Sanfte Sync-Banner-Animationen** ([c409243](https://github.com/inventory69/simple-notes-sync/commit/c409243))
- Banner-Einblendung: fadeIn (300 ms, EaseOutCubic) — kein abruptes „Reinschieben von oben" mehr
- Banner-Ausblendung: fadeOut + shrinkVertically (300/400 ms, EaseInCubic)
- Phasen-Übergänge nutzen AnimatedContent-Crossfade (250 ms) für Textwechsel
- Mindest-Anzeigedauer pro aktiver Phase (400 ms) verhindert unlesbare Blitze
- Auto-Hide-Job vom Flow-Collector entkoppelt — garantierte Mindest-Anzeigedauer

**Markdown-Ordner in Sync-Einstellungen erwähnt** ([a8bb80c](https://github.com/inventory69/simple-notes-sync/commit/a8bb80c))
- Sync-Ordner-Hinweis erwähnt jetzt explizit das `notes-md/`-Unterverzeichnis, das für Markdown-Auto-Sync verwendet wird

---

## [1.9.0] - 2026-02-25

### 🔄 Sync-Qualität, Performance & UI

Großes Release mit Notiz-Filterung, Markdown-Vorschau, konfigurierbarem Sync-Ordner, Opt-in-Autosave, Widget-Polish und signifikanten Sync-Verbesserungen — Server-Wechsel-Datenverlust behoben, parallele Uploads, Import-Assistent und drei Sync-Edge-Cases gelöst.

### 🐛 Fehlerbehebungen

**Erster Sync schlägt fehl wenn /notes/-Ordner auf Server fehlt** ([e012d17](https://github.com/inventory69/simple-notes-sync/commit/e012d17))
- Der erste Sync schlägt nicht mehr still fehl, wenn das Verzeichnis `/notes/` noch nicht auf dem Server angelegt wurde
- Ursache: `checkServerForChanges()` lieferte `false` (keine Änderungen) statt `true` (fortfahren), wenn `lastSyncTime > 0` und der Ordner fehlte
- Fix: gibt `true` zurück, damit der initiale Upload startet — der Server legt den Ordner beim ersten PUT automatisch an

**Server-Wechsel verursacht falschen "Auf Server gelöscht"-Status** ([0985209](https://github.com/inventory69/simple-notes-sync/commit/0985209))
- Der Wechsel zu einem neuen Server markiert lokale Notizen nicht mehr fälschlich als gelöscht
- Ursache: E-Tag- und Content-Hash-Caches des alten Servers wurden nicht geleert — Upload-Skip feuerte fälschlich, Notizen erschienen als SYNCED ohne tatsächlich hochgeladen zu sein
- Fix: `clearServerCaches()` leert alle E-Tag-, Content-Hash-, Sync-Timestamp- und Deletion-Tracker-Einträge bei Server-Wechsel
- `resetAllSyncStatusToPending()` setzt jetzt auch DELETED_ON_SERVER auf PENDING zurück

**Server-Löscherkennung zu aggressiv bei wenigen Notizen** ([56c0363](https://github.com/inventory69/simple-notes-sync/commit/56c0363))
- Nutzer mit 2–9 Notizen, die alle über die Nextcloud-Web-UI löschten, bekamen nie den DELETED_ON_SERVER-Status
- Guard-Schwellenwert von >1 auf ≥10 angehoben

**Race Condition bei parallelem Markdown-Export mit gleichen Titeln** ([56c0363](https://github.com/inventory69/simple-notes-sync/commit/56c0363))
- Zwei Notizen mit identischem Titel konnten sich gegenseitig die Markdown-Datei überschreiben
- Ursache: gleichzeitige `exists()` → `put()`-Sequenz ohne Synchronisation
- Fix: Markdown-Export wird per Mutex serialisiert (JSON-Uploads bleiben parallel)

**E-Tag nicht gecacht bei "Lokal neuer"-Download-Skip** ([56c0363](https://github.com/inventory69/simple-notes-sync/commit/56c0363))
- Wenn eine lokale Notiz neuer war als die Server-Version, wurde der Server-E-Tag nicht gespeichert
- Verursachte unnötige Re-Downloads bei jedem folgenden Sync
- Fix: E-Tag wird jetzt auch im else-Branch der Download-Ergebnis-Verarbeitung gespeichert

**Tune-Button-Farbe passt nicht zur Standard-Iconfarbe** ([135559a](https://github.com/inventory69/simple-notes-sync/commit/135559a))
- Untoggled-Tune-Button nutzt jetzt die Standard-TopAppBar-Iconfarbe statt einer eigenen Farbe

**Import-Assistent verliert Checklisten-Inhalt** ([5031848](https://github.com/inventory69/simple-notes-sync/commit/5031848))
- Checklisten-Erkennung beim Markdown-Import behält jetzt den vollständigen Notiz-Inhalt

**Checklisten-Scroll-Sprung beim Abhaken des ersten sichtbaren Items** ([8238af4](https://github.com/inventory69/simple-notes-sync/commit/8238af4))
- Abhaken des ersten sichtbaren Checklisten-Items verursacht keinen Scroll-Sprung mehr

**Checklisten-Originalreihenfolge verloren nach Einfügen/Löschen** ([e601642](https://github.com/inventory69/simple-notes-sync/commit/e601642))
- Originalreihenfolge wird nach Einfüge-/Löschoperationen zementiert, um Reihenfolge-Glitches zu verhindern

**Inkonsistentes Scrollen beim Check/Un-Check** ([19dfb03](https://github.com/inventory69/simple-notes-sync/commit/19dfb03))
- Konsistentes Scroll-Verhalten beim Abhaken und Aufheben von Checklisten-Items

### ✨ Neue Features

**Notizen-Import-Assistent** ([e012d17](https://github.com/inventory69/simple-notes-sync/commit/e012d17))
- Neuer Import-Screen in den Einstellungen — Notizen von WebDAV-Server oder lokalem Speicher importieren
- Unterstützte Formate: `.md` (mit/ohne YAML-Frontmatter), `.json` (Simple Notes Format oder generisch), `.txt` (Klartext)
- WebDAV-Scan: rekursiver Unterordner-Scan (Tiefe 1), berücksichtigt bestehende DeletionTracker-Einträge
- Notizen mit YAML-Frontmatter oder Simple Notes JSON werden als SYNCED importiert; andere als PENDING
- Erreichbar über Einstellungen → Import

**Parallele Uploads** ([187d338](https://github.com/inventory69/simple-notes-sync/commit/187d338))
- Notizen werden parallel statt sequentiell hochgeladen — ~2× schneller bei mehreren geänderten Notizen
- Upload-Zeit für 4 Notizen von ~11,5 s auf ~6 s reduziert (auf Gerät gemessen)
- Zweiter Sync mit unveränderten Notizen: Upload-Phase ~0 ms (alle per Content-Hash übersprungen)
- Begrenzte Parallelität via Semaphore; Datei-I/O-Schreibzugriffe via Mutex serialisiert
- Neu: `/notes-md/`-Existenzprüfung pro Sync-Lauf gecacht (spart ~480 ms × N exists()-Aufrufe)

**Vereinheitlichte Parallele-Verbindungen-Einstellung** ([ef200d0](https://github.com/inventory69/simple-notes-sync/commit/ef200d0))
- Parallele Downloads (1/3/5/7/10) und Uploads (versteckt, max 6) zu einer einzelnen "Parallele Verbindungen"-Einstellung zusammengeführt
- Neue Optionen: 1, 3, 5 (reduziert von 5 Optionen — 7 und 10 entfernt da Uploads auf 6 begrenzt)
- Nutzer mit 7 oder 10 werden automatisch auf 5 migriert
- Uploads zur Laufzeit auf `min(Einstellung, 6)` begrenzt

**Filter Chip Row** ([952755f](https://github.com/inventory69/simple-notes-sync/commit/952755f), [71a0469](https://github.com/inventory69/simple-notes-sync/commit/71a0469), [07c41bb](https://github.com/inventory69/simple-notes-sync/commit/07c41bb))
- Neue Filter-Leiste unter der TopAppBar — Notizen filtern nach Alle / Text / Checklisten
- Inline-Suchfeld für schnelle Notiz-Filterung nach Titel
- Sortier-Button aus Dialog in kompaktes Filter-Row-Icon verschoben
- Tune-Button in TopAppBar schaltet Filter-Zeile ein/aus

**Markdown-Vorschau** ([e83a89a](https://github.com/inventory69/simple-notes-sync/commit/e83a89a))
- Live-Markdown-Vorschau für Textnotizen mit Formatierungs-Toolbar
- Unterstützt Überschriften, Fett, Kursiv, Durchgestrichen, Listen, Trennlinien, Code-Blöcke
- Umschalten zwischen Bearbeitungs- und Vorschaumodus

**Benutzerdefinierter App-Titel** ([bf478c7](https://github.com/inventory69/simple-notes-sync/commit/bf478c7))
- Konfigurierbarer App-Name in den Einstellungen

**Konfigurierbarer WebDAV-Sync-Ordner** ([58cdf1e](https://github.com/inventory69/simple-notes-sync/commit/58cdf1e))
- Eigener Sync-Ordnername (Standard: `notes`, konfigurierbar für Multi-App-Setups)

**Opt-in Autosave** ([5800183](https://github.com/inventory69/simple-notes-sync/commit/5800183))
- Autosave mit Debounce-Timer (3s nach letzter Bearbeitung, konfigurierbar in Einstellungen)
- Standardmäßig deaktiviert, Opt-in über Einstellungen

**Nach oben scrollen nach manuellem Sync** ([4697e49](https://github.com/inventory69/simple-notes-sync/commit/4697e49))
- Notizliste scrollt nach Abschluss eines manuellen Syncs nach oben

### 🔄 Verbesserungen

**Widget: Monet-Farbton in transluzenten Hintergründen** ([0f5a734](https://github.com/inventory69/simple-notes-sync/commit/0f5a734))
- Monet-Dynamic-Color-Farbton in transluzenten Widget-Hintergründen erhalten

**Widget: Options-Leisten-Hintergrund entfernt** ([5e3273a](https://github.com/inventory69/simple-notes-sync/commit/5e3273a))
- Options-Leisten-Hintergrund für nahtlose Widget-Integration entfernt

**Widget: Durchstreichung für erledigte Items** ([eb9db2e](https://github.com/inventory69/simple-notes-sync/commit/eb9db2e))
- Erledigte Checklisten-Items in Widgets zeigen jetzt Durchstreichung

**Widget: Auto-Refresh bei onStop** ([2443908](https://github.com/inventory69/simple-notes-sync/commit/2443908))
- Widgets aktualisieren automatisch beim Verlassen der App (onStop Lifecycle Hook)

**Checkliste: Abhaken-Rückgängig stellt Originalposition wieder her** ([188a0f6](https://github.com/inventory69/simple-notes-sync/commit/188a0f6))
- Aufheben eines Hakens stellt das Item an seiner Originalposition wieder her

**Sortier-Button: Kompakter Icon-Button** ([a1bd15a](https://github.com/inventory69/simple-notes-sync/commit/a1bd15a))
- AssistChip durch kompakten IconButton + SwapVert-Icon ersetzt

### 🛠️ Intern

**Code-Qualität** ([6708156](https://github.com/inventory69/simple-notes-sync/commit/6708156))
- Deprecated `Icons.Outlined.Notes` → `Icons.AutoMirrored.Outlined.Notes` behoben
- Ungenutzten `Color`-Import aus ServerSettingsScreen + Detekt-Baseline-Eintrag entfernt
- Logger-Timestamps nutzen `Locale.ROOT` statt `Locale.getDefault()`
- Obsoleten `Build.VERSION_CODES.N`-Check entfernt (minSdk=24)

**Detekt-Compliance** ([f0e143c](https://github.com/inventory69/simple-notes-sync/commit/f0e143c))
- `ALL_DELETED_GUARD_THRESHOLD`-Konstante für MagicNumber-Compliance extrahiert

**ProGuard/R8-Verifikation**
- Release-Build verifiziert — keine Regeländerungen für v1.9.0 nötig

**Image Support auf v2.0.0 verschoben** ([845ba03](https://github.com/inventory69/simple-notes-sync/commit/845ba03))
- Lokales Bild-Embedding aus v1.9.0 Scope entfernt
- Feature als v2.0.0 Spezifikation mit vollständigem Architektur-Vorschlag erhalten

**Weblate PR-Workflow** ([efd782f](https://github.com/inventory69/simple-notes-sync/commit/efd782f))
- Weblate-Integration auf PR-basierten Übersetzungs-Workflow umgestellt

**Dokumentation** ([395d154](https://github.com/inventory69/simple-notes-sync/commit/395d154))
- Dokumentation für v1.8.2 und v1.9.0 aktualisiert (FEATURES, UPCOMING, QUICKSTART)
- Fehlerhafte Links in Docs behoben (schließt #22)

---

## [1.8.2] - 2026-02-16

### 🔧 Stabilität, Editor- & Widget-Verbesserungen

Großes Stabilitäts-Release mit 26 behobenen Problemen — Sync-Deadlocks, Datenverlust-Prävention, SSL-Zertifikate, Markdown-Sync-Loop, stille Download-Fehler, Editor-UX-Verbesserungen, Widget-Polish und APK-Größenoptimierung.

### 🐛 Fehlerbehebungen

**Sync blockiert dauerhaft bei "Bereits aktiv"** *(IMPL_01)* ([a62ab78](https://github.com/inventory69/simple-notes-sync/commit/a62ab78))
- 5 Code-Pfade in SyncWorker behoben, bei denen `tryStartSync()` aufgerufen wurde, aber der State nie zurückgesetzt wurde
- Early Returns rufen nun `SyncStateManager.reset()` auf
- CancellationException-Handler setzt State jetzt zurück statt ihn im SYNCING-Zustand zu belassen
- Ursache: SyncStateManager blieb dauerhaft im SYNCING-State

**Selbstsignierte SSL-Zertifikate in Release-Builds** *(IMPL_02)* ([b3f4915](https://github.com/inventory69/simple-notes-sync/commit/b3f4915))
- `<certificates src="user" />` zur Netzwerk-Sicherheitskonfiguration hinzugefügt
- User-installierte CA-Zertifikate funktionieren jetzt auch in Release-Builds

**Text-Notizen nicht scrollbar in mittleren Widgets** *(IMPL_04)* ([8429306](https://github.com/inventory69/simple-notes-sync/commit/8429306))
- NARROW_MED und WIDE_MED Widget-Größenklassen nutzen jetzt `TextNoteFullView` (scrollbar)
- 2x1- und 4x1-Widgets zeigen jetzt scrollbaren Textinhalt

**Tastatur Auto-Großschreibung** *(IMPL_05)* ([d93b439](https://github.com/inventory69/simple-notes-sync/commit/d93b439))
- Titel: `KeyboardCapitalization.Words`, Inhalt/Checklisten: `KeyboardCapitalization.Sentences`

**Dokumentation: Sortieroption-Benennung** *(IMPL_06)* ([465bd9c](https://github.com/inventory69/simple-notes-sync/commit/465bd9c))
- "color"/"Farbe" zu "type"/"Typ" in README-Dateien und F-Droid-Metadaten geändert

**Tastatur-Auto-Scroll für Text-Notizen** *(IMPL_07)* ([bc266b9](https://github.com/inventory69/simple-notes-sync/commit/bc266b9))
- TextNoteContent von `TextFieldValue`-API zu `TextFieldState`-API migriert
- Scrollt automatisch zur Cursor-Position wenn Tastatur öffnet

**Checklisten-Scroll-Sprung beim Tippen** *(IMPL_10)* ([974ef13](https://github.com/inventory69/simple-notes-sync/commit/974ef13))
- Fehlerhafte Auto-Scroll-Logik aus v1.8.1 durch Viewport-aware Scroll ersetzt
- Scrollt nur wenn Item tatsächlich unter den sichtbaren Bereich ragt

**Visueller Glitch beim schnellen Scrollen in Checklisten** *(IMPL_11)* ([82e8972](https://github.com/inventory69/simple-notes-sync/commit/82e8972))
- `isDragConfirmed`-State verhindert versehentliche Drag-Aktivierung beim Scrollen
- Ursache: `Modifier.animateItem()` verursachte Fade-Animationen beim Scrolling

**Checklisten-Drag am Separator unterbrochen** *(IMPL_26)* ([8828391](https://github.com/inventory69/simple-notes-sync/commit/8828391))
- Drag über die Erledigt/Offen-Trennlinie hinaus bricht nicht mehr ab
- Item bleibt im aktiven Drag während der Haken nahtlos gesetzt/entfernt wird
- Ursache: Getrennte `itemsIndexed`-Blöcke zerstörten die Composition beim Grenzübertritt — zu einheitlichem `items`-Block zusammengeführt

**SyncMutex-Deadlock durch clearSessionCache()-Exception** *(IMPL_13)* ([99f451b](https://github.com/inventory69/simple-notes-sync/commit/99f451b))
- `clearSessionCache()` in try-catch gewrappt im `finally`-Block
- Verhindert, dass Mutex dauerhaft gesperrt bleibt

**Falscher Error-Banner bei Sync-Abbruch** *(IMPL_14)* ([1c45680](https://github.com/inventory69/simple-notes-sync/commit/1c45680))
- CancellationException zeigt keinen Error-Banner mehr
- Doppelte State-Resets in SyncWorker catch-Blöcken entfernt

**Socket-Leak in isServerReachable()** *(IMPL_15)* ([fac54d7](https://github.com/inventory69/simple-notes-sync/commit/fac54d7))
- Socket wird jetzt in allen Code-Pfaden korrekt geschlossen

**CancellationException in ParallelDownloader verschluckt** *(IMPL_16)* ([4c34746](https://github.com/inventory69/simple-notes-sync/commit/4c34746))
- CancellationException wird jetzt weitergeworfen statt gefangen und erneut versucht
- Verhindert Endlosschleife wenn WorkManager Sync abbricht

**Checklisten-Datenverlust bei onResume** *(IMPL_17)* ([b436623](https://github.com/inventory69/simple-notes-sync/commit/b436623))
- Checklisten-Änderungen bleiben erhalten beim Zurückkehren aus Benachrichtigungsleiste
- Ursache: `onResume()` lud Notiz aus Datenbank neu, verwarf ungespeicherte Änderungen

**Doppelter Stale-Sync Cleanup** *(IMPL_18)* ([71ae747](https://github.com/inventory69/simple-notes-sync/commit/71ae747))
- Copy-Paste-Duplikat in `SimpleNotesApplication.onCreate()` entfernt

**NotesStorage-Shadow + Download-Abbruch** *(IMPL_19)* ([ede429c](https://github.com/inventory69/simple-notes-sync/commit/ede429c), [50ae9d8](https://github.com/inventory69/simple-notes-sync/commit/50ae9d8))
- Shadow-`NotesStorage`-Instanz in `hasUnsyncedChanges()` entfernt (19a)
- `runBlocking` durch `coroutineScope` ersetzt für korrekte Abbruch-Propagation (19b)
- Read-Timeout zu OkHttpClient-Instanzen hinzugefügt (19c)

**Stille Download-Fehler als Erfolg gemeldet** *(IMPL_21)* ([371d5e3](https://github.com/inventory69/simple-notes-sync/commit/371d5e3))
- Download-Exceptions werden jetzt propagiert statt still verschluckt
- Sync meldet korrekt Fehler wenn Downloads fehlschlagen

**PENDING-Notizen nicht erkannt** *(IMPL_22)* ([20de019](https://github.com/inventory69/simple-notes-sync/commit/20de019))
- `hasUnsyncedChanges()` prüft jetzt auf Notizen mit PENDING-Sync-Status
- Behebt Problem beim Server-Wechsel

**E-Tag/Timestamp Download-Reihenfolge** *(IMPL_23)* ([68dbb4e](https://github.com/inventory69/simple-notes-sync/commit/68dbb4e))
- E-Tag-Vergleich läuft jetzt vor Timestamp-Check (übersprang geänderte Notizen)
- Behebt Cross-Device-Sync wo Timestamps stimmten aber Inhalt sich unterschied

**Silent Sync zu sichtbarem Sync** *(IMPL_24)* ([940a494](https://github.com/inventory69/simple-notes-sync/commit/940a494))
- Pull-to-Refresh während Hintergrund-Sync zeigt jetzt Sync-Banner statt "bereits aktiv"-Fehler

**Markdown-Sync Feedback-Loop** *(IMPL_25)* ([74194d4](https://github.com/inventory69/simple-notes-sync/commit/74194d4))
- 5 Ursachen behoben die einen endlosen Export→Import→Re-Export-Zyklus verursachten
- UUID-Normalisierung, Server-mtime-Erhaltung, Zeitzonen-Vergleich, Pfad-Sanitierung, Inhaltstyp-Vergleich

### ✨ Neue Features

**Enter-Taste: Navigation von Titel zu Inhalt** *(IMPL_09)* ([81b9aca](https://github.com/inventory69/simple-notes-sync/commit/81b9aca))
- Titel-Feld ist jetzt einzeilig mit `ImeAction.Next`
- Enter/Weiter springt zum Inhaltsfeld oder erstem Checklisten-Item

### 🔄 Verbesserungen

**Widget-Inhalts-Padding** *(IMPL_08)* ([2ae5ce5](https://github.com/inventory69/simple-notes-sync/commit/2ae5ce5))
- Einheitliches Padding für alle Widget-Ansichten: 12dp horizontal, 4dp oben, 12dp unten

**Widget-Eintrags-Abstände** *(IMPL_12)* ([c3d4b33](https://github.com/inventory69/simple-notes-sync/commit/c3d4b33))
- Erhöhte Abstände in Checklisten- und Text-Widgets für bessere Lesbarkeit

**Sync-State-Timeout**
- 5-Minuten-Timeout für verwaiste Sync-States in `SyncStateManager`
- Verhindert dauerhaften Deadlock selbst wenn alle anderen Schutzmaßnahmen versagen

**Kaltstart State-Cleanup**
- `SimpleNotesApplication.onCreate()` setzt jetzt verwaiste SYNCING-States zurück

**APK-Größenoptimierung** *(IMPL_03)* ([7867894](https://github.com/inventory69/simple-notes-sync/commit/7867894))
- Breite ProGuard-Regel durch granulare Regeln ersetzt — behält nur was Reflection braucht

**Versionsanhebung**
- versionCode: 21 → 22
- versionName: 1.8.1 → 1.8.2

---

## [1.8.1] - 2026-02-11

### 🛠️ Bugfix & Polish Release

Checklisten-Fixes, Widget-Verbesserungen, Sync-Härtung und Code-Qualität.

### 🐛 Fehlerbehebungen

**Checklisten-Sortierung Persistenz** ([7dbc06d](https://github.com/inventory69/simple-notes-sync/commit/7dbc06d))
- Sortier-Option wurde beim erneuten Öffnen einer Checkliste nicht angewendet
- Ursache: `sortChecklistItems()` sortierte immer unchecked-first statt `_lastChecklistSortOption` zu lesen
- Alle Sortier-Modi werden nun korrekt wiederhergestellt (Manuell, Alphabetisch, Unchecked/Checked First)

**Widget-Scroll bei Standard-Größe** ([c72b3fe](https://github.com/inventory69/simple-notes-sync/commit/c72b3fe))
- Scrollen funktionierte nicht bei Standard-3×2-Widget-Größe (110–150dp Höhe)
- Neue Größenklassen `NARROW_SCROLL` und `WIDE_SCROLL` mit 150dp-Schwelle
- `clickable`-Modifier bei entsperrten Checklisten entfernt, um Scrollen zu ermöglichen

**Auto-Sync Toast entfernt** ([fe6935a](https://github.com/inventory69/simple-notes-sync/commit/fe6935a))
- Unerwartete Toast-Benachrichtigung bei automatischem Hintergrund-Sync entfernt
- Stiller Auto-Sync bleibt still; nur Fehler werden angezeigt

**Gradient- & Drag-Regression** ([24fe32a](https://github.com/inventory69/simple-notes-sync/commit/24fe32a))
- Gradient-Overlay-Regression bei langen Checklisten-Items behoben
- Drag-and-Drop-Flackern beim Verschieben zwischen Bereichen behoben

### 🆕 Neue Funktionen

**Widget-Checklisten: Sortierung & Trennlinien** ([66d98c0](https://github.com/inventory69/simple-notes-sync/commit/66d98c0))
- Widgets übernehmen die gespeicherte Sortier-Option aus dem Editor
- Visuelle Trennlinie zwischen unerledigten/erledigten Items (MANUAL & UNCHECKED_FIRST)
- Auto-Sortierung beim Abhaken von Checkboxen im Widget
- Emoji-Änderung: ✅ → ☑️ für erledigte Items

**Checklisten-Vorschau-Sortierung** ([2c43b47](https://github.com/inventory69/simple-notes-sync/commit/2c43b47))
- Hauptbildschirm-Vorschau (NoteCard, NoteCardCompact, NoteCardGrid) zeigt gespeicherte Sortierung
- Neuer `ChecklistPreviewHelper` mit geteilter Sortier-Logik

**Auto-Scroll bei Zeilenumbruch** ([3e4b1bd](https://github.com/inventory69/simple-notes-sync/commit/3e4b1bd))
- Checklisten-Editor scrollt automatisch wenn Text in eine neue Zeile umbricht
- Cursor bleibt am unteren Rand sichtbar während der Eingabe

**Separator Drag Cross-Boundary** ([7b55811](https://github.com/inventory69/simple-notes-sync/commit/7b55811))
- Drag-and-Drop funktioniert nun über die Checked/Unchecked-Trennlinie hinweg
- Items wechseln automatisch ihren Status beim Verschieben über die Grenze
- Extrahiertes `DraggableChecklistItem`-Composable für Wiederverwendbarkeit

### 🔄 Verbesserungen

**Sync-Ratenlimit & Akkuschutz** ([ffe0e46](https://github.com/inventory69/simple-notes-sync/commit/ffe0e46), [a1a574a](https://github.com/inventory69/simple-notes-sync/commit/a1a574a))
- Globaler 30-Sekunden-Cooldown zwischen Sync-Operationen (Auto/WiFi/Periodisch)
- onSave-Syncs umgehen den globalen Cooldown (behalten eigenen 5s-Throttle)
- Neuer `SyncStateManager`-Singleton für zentrales State-Tracking
- Verhindert Akkuverbrauch durch schnelle aufeinanderfolgende Syncs

**Toast → Banner-Migration** ([27e6b9d](https://github.com/inventory69/simple-notes-sync/commit/27e6b9d))
- Alle nicht-interaktiven Benachrichtigungen auf einheitliches Banner-System migriert
- Server-Lösch-Ergebnisse als INFO/ERROR-Banner angezeigt
- INFO-Phase zu SyncPhase-Enum mit Auto-Hide (2,5s) hinzugefügt
- Snackbars mit Undo-Aktionen bleiben unverändert

**ProGuard-Regeln Audit** ([6356173](https://github.com/inventory69/simple-notes-sync/commit/6356173))
- Fehlende Keep-Regeln für Widget-ActionCallback-Klassen hinzugefügt
- Compose-spezifische ProGuard-Regeln hinzugefügt
- Verhindert ClassNotFoundException in Release-Builds

### 🧹 Code-Qualität

**Detekt-Compliance** ([1a6617a](https://github.com/inventory69/simple-notes-sync/commit/1a6617a))
- Alle 12 Detekt-Findings behoben (0 Issues verbleibend)
- `NoteEditorViewModel.loadNote()` refactored um Verschachtelungstiefe zu reduzieren
- Konstanten für Magic Numbers im Editor extrahiert
- Unbenutzte Imports aus `UpdateChangelogSheet` entfernt
- `maxIssues: 0` in Detekt-Konfiguration gesetzt

---

## [1.8.0] - 2026-02-10

### 🚨 CRITICAL BUGFIX (Tag neu erstellt)

**R8/ProGuard Obfuscation Fix - Verhindert Datenverlust**
- 🔧 **KRITISCH:** Falscher ProGuard-Klassenpfad für `Note$Companion$NoteRaw` korrigiert
  - Original v1.8.0 hatte spezifische `-keep` Regeln die nicht griffen
  - R8 obfuskierte alle NoteRaw-Felder (id→a, title→b, ...)
  - Gson konnte JSON nicht mehr parsen → **ALLE Notizen erschienen verschwunden**
  - Zurück zur sicheren breiten Regel: `-keep class dev.dettmer.simplenotes.** { *; }`
- 🛡️ Safety-Guards in `detectServerDeletions()` hinzugefügt
  - Verhindert Massenlöschung bei leeren `serverNoteIds` (Netzwerkfehler)
  - Abort wenn ALLE lokalen Notizen als gelöscht erkannt würden
- ✅ Notizen waren nie wirklich verloren (JSON-Dateien intakt auf Disk + Server)
- ✅ Downgrade auf v1.7.2 holte alle Notizen zurück

**⚠️ Falls du v1.8.0 erste Version installiert hattest:** Deine Notizen sind sicher! Einfach updaten.

### 🎉 Major: Widgets, Sortierung & Erweiterte Sync-Features

Komplettes Widget-System mit interaktiven Checklisten, Notiz-Sortierung und umfangreiche Sync-Verbesserungen!

### 🆕 Homescreen-Widgets

**Vollständiges Jetpack Glance Widget-Framework** ([539987f](https://github.com/inventory69/simple-notes-sync/commit/539987f))
- 5 responsive Größenklassen (SMALL, NARROW_MED, NARROW_TALL, WIDE_MED, WIDE_TALL)
- Interaktive Checklist-Checkboxen die sofort zum Server synchronisieren
- Material You Dynamic Colors mit konfigurierbarer Hintergrund-Transparenz (0-100%)
- Widget-Sperre-Toggle zum Verhindern versehentlicher Änderungen
- Read-Only-Modus mit permanenter Options-Leiste für gesperrte Widgets
- Widget-Konfigurations-Activity mit Notiz-Auswahl und Einstellungen
- Auto-Refresh nach Sync-Abschluss
- Tippen auf Inhalt öffnet Editor (entsperrt) oder zeigt Optionen (gesperrt)
- Vollständige Resource-Cleanup-Fixes für Connection Leaks

**Widget State Management:**
- NoteWidgetState Keys für pro-Instanz-Persistierung via DataStore
- Fünf Top-Level ActionCallbacks (Toggle Checkbox, Lock, Options, Refresh, Config)
- Type-Safe Parameter-Übergabe mit NoteWidgetActionKeys

### 📊 Notiz- & Checklisten-Sortierung

**Notiz-Sortierung** ([96c819b](https://github.com/inventory69/simple-notes-sync/commit/96c819b))
- Sortieren nach: Aktualisiert (neueste/älteste), Erstellt, Titel (A-Z/Z-A), Typ
- Persistente Sortierungs-Präferenzen (gespeichert in SharedPreferences)
- Sortierungs-Dialog im Hauptbildschirm mit Richtungs-Toggle
- Kombinierte sortedNotes StateFlow im MainViewModel

**Checklisten-Sortierung** ([96c819b](https://github.com/inventory69/simple-notes-sync/commit/96c819b), [900dad7](https://github.com/inventory69/simple-notes-sync/commit/900dad7))
- Sortieren nach: Manual, Alphabetisch, Offen zuerst, Erledigt zuletzt
- Visueller Separator zwischen offenen/erledigten Items mit Anzahl-Anzeige
- Auto-Sort bei Item-Toggle und Neuordnung
- Drag nur innerhalb gleicher Gruppe (offen/erledigt)
- Sanfte Fade/Slide-Animationen für Item-Übergänge
- Unit-getestet mit 9 Testfällen für Sortierungs-Logik-Validierung

### 🔄 Sync-Verbesserungen

**Server-Löschungs-Erkennung** ([40d7c83](https://github.com/inventory69/simple-notes-sync/commit/40d7c83), [bf7a74e](https://github.com/inventory69/simple-notes-sync/commit/bf7a74e))
- Neuer `DELETED_ON_SERVER` Sync-Status für Multi-Device-Szenarien
- Erkennt wenn Notizen auf anderen Clients gelöscht wurden
- Zero Performance-Impact (nutzt existierende PROPFIND-Daten)
- Löschungs-Anzahl im Sync-Banner: "3 synchronisiert · 2 auf Server gelöscht"
- Bearbeitete gelöschte Notizen werden automatisch zum Server hochgeladen (Status → PENDING)

**Sync-Status-Legende** ([07607fc](https://github.com/inventory69/simple-notes-sync/commit/07607fc))
- Hilfe-Button (?) in Hauptbildschirm TopAppBar
- Dialog erklärt alle 5 Sync-Status-Icons mit Beschreibungen
- Nur sichtbar wenn Sync konfiguriert ist

**Live-Sync-Fortschritts-UI** ([df37d2a](https://github.com/inventory69/simple-notes-sync/commit/df37d2a))
- Echtzeit-Phasen-Indikatoren: PREPARING, UPLOADING, DOWNLOADING, IMPORTING_MARKDOWN
- Upload-Fortschritt zeigt x/y Counter (bekannte Gesamtzahl)
- Download-Fortschritt zeigt Anzahl (unbekannte Gesamtzahl)
- Einheitliches SyncProgressBanner (ersetzt Dual-System)
- Auto-Hide: COMPLETED (2s), ERROR (4s)
- Keine irreführenden Counter wenn nichts zu synchronisieren ist
- Stiller Auto-Sync bleibt still, Fehler werden immer angezeigt

**Parallele Downloads** ([bdfc0bf](https://github.com/inventory69/simple-notes-sync/commit/bdfc0bf))
- Konfigurierbare gleichzeitige Downloads (Standard: 3 simultan)
- Kotlin Coroutines async/awaitAll Pattern
- Individuelle Download-Timeout-Behandlung
- Graceful sequentieller Fallback bei gleichzeitigen Fehlern
- Optimierte Netzwerk-Auslastung für schnelleren Sync

### ✨ UX-Verbesserungen

**Checklisten-Verbesserungen:**
- Überlauf-Verlauf für lange Text-Items ([3462f93](https://github.com/inventory69/simple-notes-sync/commit/3462f93))
- Auto-Expand bei Fokus, Collapse auf 5 Zeilen bei Fokus-Verlust
- Drag & Drop Flackern-Fix mit Straddle-Target-Center-Erkennung ([538a705](https://github.com/inventory69/simple-notes-sync/commit/538a705))
- Adjacency-Filter verhindert Item-Sprünge bei schnellem Drag
- Race-Condition-Fix für Scroll + Move-Operationen

**Einstellungs-UI-Polish:**
- Sanfter Sprachwechsel ohne Activity-Recreate ([881c0fd](https://github.com/inventory69/simple-notes-sync/commit/881c0fd))
- Raster-Ansicht als Standard für Neu-Installationen ([6858446](https://github.com/inventory69/simple-notes-sync/commit/6858446))
- Sync-Einstellungen umstrukturiert in klare Sektionen: Auslöser & Performance ([eaac5a0](https://github.com/inventory69/simple-notes-sync/commit/eaac5a0))
- Changelog-Link zum About-Screen hinzugefügt ([49810ff](https://github.com/inventory69/simple-notes-sync/commit/49810ff))

**Post-Update Changelog-Dialog** ([661d9e0](https://github.com/inventory69/simple-notes-sync/commit/661d9e0))
- Zeigt lokalisierten Changelog beim ersten Start nach Update
- Material 3 ModalBottomSheet mit Slide-up-Animation
- Lädt F-Droid Changelogs via Assets (Single Source of Truth)
- Einmalige Anzeige pro versionCode (gespeichert in SharedPreferences)
- Klickbarer GitHub-Link für vollständigen Changelog
- Durch Button oder Swipe-Geste schließbar
- Test-Modus in Debug-Einstellungen mit Reset-Option

**Backup-Einstellungs-Verbesserungen** ([3e946ed](https://github.com/inventory69/simple-notes-sync/commit/3e946ed))
- Neue BackupProgressCard mit LinearProgressIndicator
- 3-Phasen-Status-System: In Progress → Abschluss → Löschen
- Erfolgs-Status für 2s angezeigt, Fehler für 3s
- Redundante Toast-Nachrichten entfernt
- Buttons bleiben sichtbar und deaktiviert während Operationen
- Exception-Logging für besseres Error-Tracking

### 🐛 Fehlerbehebungen

**Widget-Text-Anzeige** ([d045d4d](https://github.com/inventory69/simple-notes-sync/commit/d045d4d))
- Text-Notizen zeigen nicht mehr nur 3 Zeilen in Widgets
- Von Absatz-basiert zu Zeilen-basiertem Rendering geändert
- LazyColumn scrollt jetzt korrekt durch gesamten Inhalt
- Leere Zeilen als 8dp Spacer beibehalten
- Vorschau-Limits erhöht: compact 100→120, full 200→300 Zeichen

### 🔧 Code-Qualität

**Detekt-Cleanup** ([1da1a63](https://github.com/inventory69/simple-notes-sync/commit/1da1a63))
- Alle 22 Detekt-Warnungen behoben
- 7 ungenutzte Imports entfernt
- Konstanten für 5 Magic Numbers definiert
- State-Reads mit derivedStateOf optimiert
- Build: 0 Lint-Fehler + 0 Detekt-Warnungen

### 📚 Dokumentation

- Vollständige Implementierungs-Pläne für alle 23 v1.8.0 Features
- Widget-System-Architektur und State-Management-Docs
- Sortierungs-Logik Unit-Tests mit Edge-Case-Coverage
- F-Droid Changelogs (Englisch + Deutsch)

---

## [1.7.2] - 2026-02-04

### 🐛 Kritische Fehlerbehebungen

#### JSON/Markdown Timestamp-Synchronisation

**Problem:** Externe Editoren (Obsidian, Typora, VS Code, eigene Editoren) aktualisieren Markdown-Inhalt, aber nicht den YAML `updated:` Timestamp, wodurch die Android-App Änderungen überspringt.

**Lösung:**
- Server-Datei Änderungszeit (`mtime`) wird jetzt als Source of Truth statt YAML-Timestamp verwendet
- Inhaltsänderungen werden via Hash-Vergleich erkannt
- Notizen nach Markdown-Import als `PENDING` markiert → JSON automatisch beim nächsten Sync hochgeladen
- Behebt Sortierungsprobleme nach externen Bearbeitungen

#### SyncStatus auf Server immer PENDING

**Problem:** Alle JSON-Dateien auf dem Server enthielten `"syncStatus": "PENDING"` auch nach erfolgreichem Sync, was externe Clients verwirrte.

**Lösung:**
- Status wird jetzt auf `SYNCED` gesetzt **vor** JSON-Serialisierung
- Server- und lokale Kopien sind jetzt konsistent
- Externe Web/Tauri-Editoren können Sync-Status korrekt interpretieren

#### Deletion Tracker Race Condition

**Problem:** Batch-Löschungen konnten Lösch-Einträge verlieren durch konkurrierenden Dateizugriff.

**Lösung:**
- Mutex-basierte Synchronisation für Deletion Tracking
- Neue `trackDeletionSafe()` Funktion verhindert Race Conditions
- Garantiert Zombie-Note-Prevention auch bei schnellen Mehrfach-Löschungen

#### ISO8601 Timezone-Parsing

**Problem:** Markdown-Importe schlugen fehl mit Timezone-Offsets wie `+01:00` oder `-05:00`.

**Lösung:**
- Multi-Format ISO8601 Parser mit Fallback-Kette
- Unterstützt UTC (Z), Timezone-Offsets (+01:00, +0100) und Millisekunden
- Kompatibel mit Obsidian, Typora, VS Code Timestamps

### ⚡ Performance-Verbesserungen

#### E-Tag Batch Caching

- E-Tags werden jetzt in einer einzigen Batch-Operation geschrieben statt N einzelner Schreibvorgänge
- Performance-Gewinn: ~50-100ms pro Sync mit mehreren Notizen
- Reduzierte Disk-I/O-Operationen

#### Memory Leak Prevention

- `SafeSardineWrapper` implementiert jetzt `Closeable` für explizites Resource-Cleanup
- HTTP Connection Pool wird nach Sync korrekt aufgeräumt
- Verhindert Socket-Exhaustion bei häufigen Syncs

### 🔧 Technische Details

- **IMPL_001:** `kotlinx.coroutines.sync.Mutex` für thread-sicheres Deletion Tracking
- **IMPL_002:** Pattern-basierter ISO8601 Parser mit 8 Format-Varianten
- **IMPL_003:** Connection Pool Eviction + Dispatcher Shutdown in `close()`
- **IMPL_004:** Batch `SharedPreferences.Editor` Updates
- **IMPL_014:** Server `mtime` Parameter in `Note.fromMarkdown()`
- **IMPL_015:** `syncStatus` vor `toJson()` Aufruf gesetzt

### 📚 Dokumentation

- External Editor Specification für Web/Tauri-Editor-Entwickler
- Detaillierte Implementierungs-Dokumentation für alle Bugfixes

---

## [1.7.1] - 2026-02-02

### 🐛 Kritische Fehlerbehebungen

#### Android 9 App-Absturz Fix ([#15](https://github.com/notedav/notedav-android/issues/15))

**Problem:** App stürzte auf Android 9 (API 28) ab wenn WorkManager Expedited Work für Hintergrund-Sync verwendet wurde.

**Root Cause:** Wenn `setExpedited()` in WorkManager verwendet wird, muss die `CoroutineWorker` die Methode `getForegroundInfo()` implementieren um eine Foreground Service Notification zurückzugeben. Auf Android 9-11 ruft WorkManager diese Methode auf, aber die Standard-Implementierung wirft `IllegalStateException: Not implemented`.

**Lösung:** `getForegroundInfo()` in `SyncWorker` implementiert um eine korrekte `ForegroundInfo` mit Sync-Progress-Notification zurückzugeben.

**Details:**
- `ForegroundInfo` mit Sync-Progress-Notification für Android 9-11 hinzugefügt
- Android 10+: Setzt `FOREGROUND_SERVICE_TYPE_DATA_SYNC` für korrekte Service-Typisierung
- Foreground Service Permissions in AndroidManifest.xml hinzugefügt
- Notification zeigt Sync-Progress mit indeterminiertem Progress Bar
- Danke an [@roughnecks](https://github.com/roughnecks) für das detaillierte Debugging!

#### VPN-Kompatibilitäts-Fix ([#11](https://github.com/notedav/notedav-android/issues/11))

- WiFi Socket-Binding erkennt jetzt korrekt Wireguard VPN-Interfaces (tun*, wg*, *-wg-*)
- Traffic wird korrekt durch VPN-Tunnel geleitet statt direkt über WiFi
- Behebt "Verbindungs-Timeout" beim Sync zu externen Servern über VPN

### 🔧 Technische Änderungen

- Neue `SafeSardineWrapper` Klasse stellt korrektes HTTP-Connection-Cleanup sicher
- Weniger unnötige 401-Authentifizierungs-Challenges durch preemptive Auth-Header
- ProGuard-Regel hinzugefügt um harmlose TextInclusionStrategy-Warnungen zu unterdrücken
- VPN-Interface-Erkennung via `NetworkInterface.getNetworkInterfaces()` Pattern-Matching
- Foreground Service Erkennung und Notification-System für Hintergrund-Sync-Tasks

### 🌍 Lokalisierung

- Hardcodierte deutsche Fehlermeldungen behoben - jetzt String-Resources für korrekte Lokalisierung
- Deutsche und englische Strings für Sync-Progress-Notifications hinzugefügt

---

## [1.7.0] - 2026-01-26

### 🎉 Major: Grid-Ansicht, Nur-WLAN Sync & VPN-Unterstützung

Pinterest-Style Grid, Nur-WLAN Sync-Modus und korrekte VPN-Unterstützung!

### 🎨 Grid-Layout

- Pinterest-Style Staggered Grid ohne Lücken
- Konsistente 12dp Abstände zwischen Cards
- Scroll-Position bleibt erhalten nach Einstellungen
- Neue einheitliche `NoteCardGrid` mit dynamischen Vorschauzeilen (3 klein, 6 groß)

### 📡 Sync-Verbesserungen

- **Nur-WLAN Sync Toggle** - Sync nur wenn WLAN verbunden
- **VPN-Unterstützung** - Sync funktioniert korrekt bei aktivem VPN (Traffic über VPN)
- **Server-Wechsel Erkennung** - Alle Notizen auf PENDING zurückgesetzt bei Server-URL Änderung
- **Schnellere Server-Prüfung** - Socket-Timeout von 2s auf 1s reduziert
- **"Sync läuft bereits" Feedback** - Zeigt Snackbar wenn Sync bereits läuft

### 🔒 Self-Signed SSL Unterstützung

- **Dokumentation hinzugefügt** - Anleitung für selbst-signierte Zertifikate
- Nutzt Android's eingebauten CA Trust Store
- Funktioniert mit ownCloud, Nextcloud, Synology, Home-Servern

### 🔧 Technisch

- `NoteCardGrid` Komponente mit dynamischen maxLines
- FullLine Spans entfernt für lückenloses Layout
- `resetAllSyncStatusToPending()` in NotesStorage
- VPN-Erkennung in `getOrCacheWiFiAddress()`

---

## [1.6.1] - 2026-01-20

### 🧹 Code-Qualität & Build-Verbesserungen

- **detekt: 0 Issues** - Alle 29 Code-Qualitäts-Issues behoben
  - Triviale Fixes: Unused Imports, MaxLineLength
  - Datei umbenannt: DragDropState.kt → DragDropListState.kt
  - MagicNumbers → Constants (Dimensions.kt, SyncConstants.kt)
  - SwallowedException: Logger.w() für besseres Error-Tracking hinzugefügt
  - LongParameterList: ChecklistEditorCallbacks data class erstellt
  - LongMethod: ServerSettingsScreen in Komponenten aufgeteilt
  - @Suppress Annotationen für Legacy-Code (WebDavSyncService, SettingsActivity)

- **Zero Build Warnings** - Alle 21 Deprecation Warnings eliminiert
  - File-level @Suppress für deprecated Imports
  - ProgressDialog, LocalBroadcastManager, AbstractSavedStateViewModelFactory
  - onActivityResult, onRequestPermissionsResult
  - Gradle Compose Config bereinigt (StrongSkipping ist jetzt Standard)

- **ktlint reaktiviert** - Linting mit Compose-spezifischen Regeln wieder aktiviert
  - .editorconfig mit Compose Formatierungsregeln erstellt
  - Legacy-Dateien ausgeschlossen: WebDavSyncService.kt, build.gradle.kts
  - ignoreFailures=true für graduelle Migration

- **CI/CD Verbesserungen** - GitHub Actions Lint-Checks integriert
  - detekt + ktlint + Android Lint laufen vor Build in pr-build-check.yml
  - Stellt Code-Qualität bei jedem Pull Request sicher

### 🔧 Technische Verbesserungen

- **Constants Refactoring** - Bessere Code-Organisation
  - ui/theme/Dimensions.kt: UI-bezogene Konstanten
  - utils/SyncConstants.kt: Sync-Operations Konstanten

- **Vorbereitung für v2.0.0** - Legacy-Code für Entfernung markiert
  - SettingsActivity und MainActivity (ersetzt durch Compose-Versionen)
  - Alle deprecated APIs mit Removal-Plan dokumentiert

---

## [1.6.0] - 2026-01-19

### 🎉 Major: Konfigurierbare Sync-Trigger

Feingranulare Kontrolle darüber, wann deine Notizen synchronisiert werden - wähle die Trigger, die am besten zu deinem Workflow passen!

### ⚙️ Sync-Trigger System

- **Individuelle Trigger-Kontrolle** - Jeden Sync-Trigger einzeln in den Einstellungen aktivieren/deaktivieren
- **5 Unabhängige Trigger:**
  - **onSave Sync** - Sync sofort nach dem Speichern einer Notiz (5s Throttle)
  - **onResume Sync** - Sync beim Öffnen der App (60s Throttle)
  - **WiFi-Connect Sync** - Sync bei WiFi-Verbindung
  - **Periodischer Sync** - Hintergrund-Sync alle 15/30/60 Minuten (konfigurierbar)
  - **Boot Sync** - Startet Hintergrund-Sync nach Geräteneustart

- **Smarte Defaults** - Nur ereignisbasierte Trigger standardmäßig aktiv (onSave, onResume, WiFi-Connect)
- **Akku-optimiert** - ~0.2%/Tag mit Defaults, bis zu ~1.0% mit aktiviertem periodischen Sync
- **Offline-Modus UI** - Ausgegraute Sync-Toggles wenn kein Server konfiguriert
- **Dynamischer Settings-Subtitle** - Zeigt Anzahl aktiver Trigger im Haupteinstellungs-Screen

### 🔧 Server-Konfiguration Verbesserungen

- **Offline-Modus Toggle** - Alle Netzwerkfunktionen mit einem Schalter deaktivieren
- **Getrennte Protokoll & Host Eingabe** - Protokoll (http/https) als nicht-editierbares Präfix angezeigt
- **Klickbare Settings-Cards** - Gesamte Card klickbar für bessere UX
- **Klickbare Toggle-Zeilen** - Text/Icon klicken um Switches zu bedienen (nicht nur der Switch selbst)

### 🐛 Bug Fixes

- **Fix:** Fehlender 5. Sync-Trigger (Boot) in der Haupteinstellungs-Screen Subtitle-Zählung
- **Fix:** Offline-Modus Status wird nicht aktualisiert beim Zurückkehren aus Einstellungen
- **Fix:** Pull-to-Refresh funktioniert auch im Offline-Modus

### 🔧 Technische Verbesserungen

- **Reaktiver Offline-Modus Status** - StateFlow stellt sicher, dass UI korrekt aktualisiert wird
- **Getrennte Server-Config Checks** - `hasServerConfig()` vs `isServerConfigured()` (offline-aware)
- **Verbesserte Konstanten** - Alle Sync-Trigger Keys und Defaults in Constants.kt
- **Bessere Code-Organisation** - Settings-Screens für Klarheit refactored

### Looking Ahead

> 🚀 **v1.7.0** wird Server-Ordner Prüfung und weitere Community-Features bringen.
> Feature-Requests sind willkommen als [GitHub Issue](https://github.com/notedav/notedav-android/issues).

---

## [1.5.0] - 2026-01-15

### 🎉 Major: Jetpack Compose UI Redesign

Das komplette UI wurde von XML-Views auf Jetpack Compose migriert. Die App ist jetzt moderner, schneller und flüssiger.

### 🌍 New Feature: Internationalization (i18n)

- **Englische Sprachunterstützung** - Alle 400+ Strings übersetzt
- **Automatische Spracherkennung** - Folgt der System-Sprache
- **Manuelle Sprachauswahl** - In den Einstellungen umschaltbar
- **Per-App Language (Android 13+)** - Native Spracheinstellung über System-Settings
- **locales_config.xml** - Vollständige Android-Integration

### ⚙️ Modernized Settings

- **7 kategorisierte Settings-Screens** - Übersichtlicher und intuitiver
- **Compose Navigation** - Flüssige Übergänge zwischen Screens
- **Konsistentes Design** - Material Design 3 durchgängig

### ✨ UI Improvements

- **Selection Mode** - Long-Press für Mehrfachauswahl statt Swipe-to-Delete
- **Batch Delete** - Mehrere Notizen gleichzeitig löschen
- **Silent-Sync Mode** - Kein Banner bei Auto-Sync (nur bei manuellem Sync)
- **App Icon in About Screen** - Hochwertige Darstellung
- **App Icon in Empty State** - Statt Emoji bei leerer Notizliste
- **Splash Screen Update** - Verwendet App-Foreground-Icon
- **Slide Animations** - Flüssige Animationen im NoteEditor

### 🔧 Technical Improvements

- **Jetpack Compose** - Komplette UI-Migration
- **Compose ViewModel Integration** - StateFlow für reactive UI
- **Improved Code Quality** - Detekt/Lint Warnings behoben
- **Unused Imports Cleanup** - Sauberer Codebase

### Looking Ahead

> 🚀 **v1.6.0** wird Server-Ordner Prüfung und weitere technische Modernisierungen bringen.
> Feature-Requests gerne als [GitHub Issue](https://github.com/notedav/notedav-android/issues) einreichen.

---

## [1.4.1] - 2026-01-11

### Fixed

- **🗑️ Löschen älterer Notizen (v1.2.0 Kompatibilität)**
  - Notizen aus App-Version v1.2.0 oder früher werden jetzt korrekt vom Server gelöscht
  - Behebt Problem bei Multi-Device-Nutzung mit älteren Notizen

- **🔄 Checklisten-Sync Abwärtskompatibilität**
  - Checklisten werden jetzt auch als Text-Fallback im `content`-Feld gespeichert
  - Ältere App-Versionen (v1.3.x) zeigen Checklisten als lesbaren Text
  - Format: GitHub-Style Task-Listen (`[ ] Item` / `[x] Item`)
  - Recovery-Mode: Falls Checklisten-Items verloren gehen, werden sie aus dem Content wiederhergestellt

### Improved

- **📝 Checklisten Auto-Zeilenumbruch**
  - Lange Checklisten-Texte werden jetzt automatisch umgebrochen
  - Keine Begrenzung auf 3 Zeilen mehr
  - Enter-Taste erstellt weiterhin ein neues Item

### Looking Ahead

> 🚀 **v1.5.0** wird das nächste größere Release. Wir sammeln Ideen und Feedback!  
> Feature-Requests gerne als [GitHub Issue](https://github.com/notedav/notedav-android/issues) einreichen.

---

## [1.4.0] - 2026-01-10

### 🎉 New Feature: Checklists

- **✅ Checklist Notes**
  - New note type: Checklists with tap-to-toggle items
  - Add items via dedicated input field with "+" button
  - Drag & drop reordering (long-press to activate)
  - Swipe-to-delete items
  - Visual distinction: Checked items get strikethrough styling
  - Type selector when creating new notes (Text or Checklist)

- **📝 Markdown Integration**
  - Checklists export as GitHub-style task lists (`- [ ]` / `- [x]`)
  - Compatible with Obsidian, Notion, and other Markdown editors
  - Full round-trip: Edit in Obsidian → Sync back to app
  - YAML frontmatter includes `type: checklist` for identification

### Fixed

- **� Markdown Parsing Robustness**
  - Fixed content extraction after title (was returning empty for some formats)
  - Now handles single newline after title (was requiring double newline)
  - Protection: Skips import if parsed content is empty but local has content

- **📂 Duplicate Filename Handling**
  - Notes with identical titles now get unique Markdown filenames
  - Format: `title_shortid.md` (e.g., `test_71540ca9.md`)
  - Prevents data loss from filename collisions

- **🔔 Notification UX**
  - No sync notifications when app is in foreground
  - User sees changes directly in UI - no redundant notification
  - Background syncs still show notifications as expected

### Privacy Improvements

- **🔒 WiFi Permissions Removed**
  - Removed `ACCESS_WIFI_STATE` permission
  - Removed `CHANGE_WIFI_STATE` permission
  - WiFi binding now works via IP detection instead of SSID matching
  - Cleaned up all SSID-related code from codebase and documentation

### Technical Improvements

- **📦 New Data Model**
  - `NoteType` enum: `TEXT`, `CHECKLIST`
  - `ChecklistItem` data class with id, text, isChecked, order
  - `Note.kt` extended with `noteType` and `checklistItems` fields

- **🔄 Sync Protocol v1.4.0**
  - JSON format updated to include checklist fields
  - Full backward compatibility with v1.3.x notes
  - Robust JSON parsing with manual field extraction

---

## [1.3.2] - 2026-01-10

### Changed
- **🧹 Code-Qualität: "Clean Slate" Release**
  - Alle einfachen Lint-Issues behoben (Phase 1-7 des Cleanup-Plans)
  - Unused Imports und Members entfernt
  - Magic Numbers durch benannte Konstanten ersetzt
  - SwallowedExceptions mit Logger.w() versehen
  - MaxLineLength-Verstöße reformatiert
  - ConstructorParameterNaming (snake_case → camelCase mit @SerializedName)
  - Custom Exceptions: SyncException.kt und ValidationException.kt erstellt

### Added  
- **📝 F-Droid Privacy Notice**
  - Datenschutz-Hinweis für die Datei-Logging-Funktion
  - Erklärt dass Logs nur lokal gespeichert werden
  - Erfüllt F-Droid Opt-in Consent-Anforderungen

### Technical Improvements
- **⚡ Neue Konstanten für bessere Wartbarkeit**
  - `SYNC_COMPLETED_DELAY_MS`, `ERROR_DISPLAY_DELAY_MS` (MainActivity)
  - `CONNECTION_TIMEOUT_MS` (SettingsActivity)
  - `SOCKET_TIMEOUT_MS`, `MAX_FILENAME_LENGTH`, `ETAG_PREVIEW_LENGTH` (WebDavSyncService)
  - `AUTO_CANCEL_TIMEOUT_MS` (NotificationHelper)
  - RFC 1918 IP-Range Konstanten (UrlValidator)
  - `DAYS_THRESHOLD`, `TRUNCATE_SUFFIX_LENGTH` (Extensions)

- **🔒 @Suppress Annotations für legitime Patterns**
  - ReturnCount: Frühe Returns für Validierung sind idiomatisch
  - LoopWithTooManyJumpStatements: Komplexe Sync-Logik dokumentiert

### Notes
- Komplexe Refactorings (LargeClass, LongMethod) für v1.3.3+ geplant
- Deprecation-Warnungen (LocalBroadcastManager, ProgressDialog) bleiben bestehen

---

## [1.3.1] - 2026-01-08

### Fixed
- **🔧 Multi-Device JSON Sync (Danke an Thomas aus Bielefeld)**
  - JSON-Dateien werden jetzt korrekt zwischen Geräten synchronisiert
  - Funktioniert auch ohne aktiviertes Markdown
  - Hybrid-Optimierung: Server-Timestamp (Primary) + E-Tag (Secondary) Checks
  - E-Tag wird nach Upload gecached um Re-Download zu vermeiden

### Performance Improvements
- **⚡ JSON Sync Performance-Parität**
  - JSON-Sync erreicht jetzt gleiche Performance wie Markdown (~2-3 Sekunden)
  - Timestamp-basierte Skip-Logik für unveränderte Dateien (~500ms pro Datei gespart)
  - E-Tag-Matching als Fallback für Dateien die seit letztem Sync modifiziert wurden
  - **Beispiel:** 24 Dateien von 12-14s auf ~2.7s reduziert (keine Änderungen)

- **⏭️ Skip unveränderte Dateien** (Haupt-Performance-Fix!)
  - JSON-Dateien: Überspringt alle Notizen, die seit letztem Sync nicht geändert wurden
  - Markdown-Dateien: Überspringt unveränderte MD-Dateien basierend auf Server-Timestamp
  - **Spart ~500ms pro Datei** bei Nextcloud (~20 Dateien = 10 Sekunden gespart!)
  - Von 21 Sekunden Sync-Zeit auf 2-3 Sekunden reduziert

- **⚡ Session-Caching für WebDAV** 
  - Sardine-Client wird pro Sync-Session wiederverwendet (~600ms gespart)
  - WiFi-IP-Adresse wird gecacht statt bei jeder Anfrage neu ermittelt (~300ms gespart)
  - `/notes/` Ordner-Existenz wird nur einmal pro Sync geprüft (~500ms gespart)
  - **Gesamt: ~1.4 Sekunden zusätzlich gespart**

- **📝 Content-basierte Markdown-Erkennung**
  - Extern bearbeitete Markdown-Dateien werden auch erkannt wenn YAML-Timestamp nicht aktualisiert wurde
  - Löst das Problem: Obsidian/Texteditor-Änderungen wurden nicht importiert
  - Hybridansatz: Erst Timestamp-Check (schnell), dann Content-Vergleich (zuverlässig)

### Added
- **🔄 Sync-Status-Anzeige (UI)**
  - Sichtbares Banner "Synchronisiere..." mit ProgressBar während Sync läuft
  - Sync-Button und Pull-to-Refresh werden deaktiviert während Sync aktiv
  - Verhindert versehentliche Doppel-Syncs durch visuelle Rückmeldung
  - Auch in Einstellungen: "Jetzt synchronisieren" Button wird deaktiviert

### Fixed
- **🔧 Sync-Mutex verhindert doppelte Syncs**
  - Keine doppelten Toast-Nachrichten mehr bei schnellem Pull-to-Refresh
  - Concurrent Sync-Requests werden korrekt blockiert

- **🐛 Lint-Fehler behoben**
  - `View.generateViewId()` statt hardcodierte IDs in RadioButtons
  - `app:tint` statt `android:tint` für AppCompat-Kompatibilität

### Added
- **🔍 detekt Code-Analyse**
  - Statische Code-Analyse mit detekt 1.23.4 integriert
  - Pragmatische Konfiguration für Sync-intensive Codebasis
  - 91 Issues identifiziert (als Baseline für v1.4.0)

- **🏗️ Debug Build mit separatem Package**
  - Debug-APK kann parallel zur Release-Version installiert werden
  - Package: `dev.dettmer.simplenotes.debug` (Debug) vs `dev.dettmer.simplenotes` (Release)
  - App-Name zeigt "Simple Notes (Debug)" für einfache Unterscheidung

- **📊 Debug-Logging UI**
  - Neuer "Debug Log" Button in Einstellungen → Erweitert
  - Zeigt letzte Sync-Logs mit Zeitstempeln
  - Export-Funktion für Fehlerberichte

### Technical
- `WebDavSyncService`: Hybrid-Optimierung für JSON-Downloads (Timestamp PRIMARY, E-Tag SECONDARY)
- `WebDavSyncService`: E-Tag refresh nach Upload statt Invalidierung (verhindert Re-Download)
- E-Tag Caching: `SharedPreferences` mit Key-Pattern `etag_json_{noteId}`
- Skip-Logik: `if (serverModified <= lastSync) skip` → ~1ms pro Datei
- Fallback E-Tag: `if (serverETag == cachedETag) skip` → für Dateien modifiziert nach lastSync
- PROPFIND nach PUT: Fetch E-Tag nach Upload für korrektes Caching
- `SyncStateManager`: Neuer Singleton mit `StateFlow<Boolean>` für Sync-Status
- `MainActivity`: Observer auf `SyncStateManager.isSyncing` für UI-Updates
- Layout: `sync_status_banner` mit `ProgressBar` + `TextView`
- `WebDavSyncService`: Skip-Logik für unveränderte JSON/MD Dateien basierend auf `lastSyncTimestamp`
- `WebDavSyncService`: Neue Session-Cache-Variablen (`sessionSardine`, `sessionWifiAddress`, `notesDirEnsured`)
- `getOrCreateSardine()`: Cached Sardine-Client mit automatischer Credentials-Konfiguration
- `getOrCacheWiFiAddress()`: WiFi-Adresse wird nur einmal pro Sync ermittelt
- `clearSessionCache()`: Aufräumen am Ende jeder Sync-Session
- `ensureNotesDirectoryExists()`: Cached Directory-Check
- Content-basierter Import: Vergleicht MD-Content mit lokaler Note wenn Timestamps gleich
- Build-Tooling: detekt aktiviert, ktlint vorbereitet (deaktiviert wegen Parser-Problemen)
- Debug BuildType: `applicationIdSuffix = ".debug"`, `versionNameSuffix = "-debug"`

---

## [1.3.0] - 2026-01-07

### Added
- **🚀 Multi-Device Sync** (Thanks to Thomas from Bielefeld for reporting!)
  - Automatic download of new notes from other devices
  - Deletion tracking prevents "zombie notes" (deleted notes don't come back)
  - Smart cleanup: Re-created notes (newer timestamp) are downloaded
  - Works with all devices: v1.2.0, v1.2.1, v1.2.2, and v1.3.0

- **🗑️ Server Deletion via Swipe Gesture**
  - Swipe left on notes to delete from server (requires confirmation)
  - Prevents duplicate notes on other devices
  - Works with deletion tracking system
  - Material Design confirmation dialog

- **⚡ E-Tag Performance Optimization**
  - Smart server checking with E-Tag caching (~150ms vs 3000ms for "no changes")
  - 20x faster when server has no updates
  - E-Tag hybrid approach: E-Tag for JSON (fast), timestamp for Markdown (reliable)
  - Battery-friendly with minimal server requests

- **📥 Markdown Auto-Sync Toggle**
  - NEW: Unified Auto-Sync toggle in Settings (replaces separate Export/Auto-Import toggles)
  - When enabled: Notes export to Markdown AND import changes automatically
  - When disabled: Manual sync button appears for on-demand synchronization
  - Performance: Auto-Sync OFF = 0ms overhead

- **🔘 Manual Markdown Sync Button**
  - Manual sync button for performance-conscious users
  - Shows import/export counts after completion
  - Only visible when Auto-Sync is disabled
  - On-demand synchronization (~150-200ms only when triggered)

- **⚙️ Server-Restore Modes**
  - MERGE: Keep local notes + add server notes
  - REPLACE: Delete all local + download from server
  - OVERWRITE: Update duplicates, keep non-duplicates
  - Restore modes now work correctly for WebDAV restore

### Technical
- New `DeletionTracker` model with JSON persistence
- `NotesStorage`: Added deletion tracking methods
- `WebDavSyncService.hasUnsyncedChanges()`: Intelligent server checks with E-Tag caching
- `WebDavSyncService.downloadRemoteNotes()`: Deletion-aware downloads
- `WebDavSyncService.restoreFromServer()`: Support for restore modes
- `WebDavSyncService.deleteNoteFromServer()`: Server deletion with YAML frontmatter scanning
- `WebDavSyncService.importMarkdownFiles()`: Automatic Markdown import during sync
- `WebDavSyncService.manualMarkdownSync()`: Manual sync with result counts
- `MainActivity.setupSwipeToDelete()`: Two-stage swipe deletion with confirmation
- E-Tag caching in SharedPreferences for performance

---

## [1.2.2] - 2026-01-06

### Fixed
- **Backward Compatibility for v1.2.0 Users (Critical)**
  - App now reads BOTH old (Root) AND new (`/notes/`) folder structures
  - Users upgrading from v1.2.0 no longer lose their existing notes
  - Server-Restore now finds notes from v1.2.0 stored in Root folder
  - Automatic deduplication prevents loading the same note twice
  - Graceful error handling if Root folder is not accessible

### Technical
- `WebDavSyncService.downloadRemoteNotes()` - Dual-mode download (Root + /notes/)
- `WebDavSyncService.restoreFromServer()` - Now uses dual-mode download
- Migration happens naturally: new uploads go to `/notes/`, old notes stay readable

---

## [1.2.1] - 2026-01-05

### Fixed
- **Markdown Initial Export Bugfix**
  - Existing notes are now exported as Markdown when Desktop Integration is activated
  - Previously, only new notes created after activation were exported
  - Progress dialog shows export status with current/total counter
  - Error handling for network issues during export
  - Individual note failures don't abort the entire export

- **Markdown Directory Structure Fix**
  - Markdown files now correctly land in `/notes-md/` folder
  - Smart URL detection supports both Root-URL and `/notes` URL structures
  - Previously, MD files were incorrectly placed in the root directory
  - Markdown import now finds files correctly

- **JSON URL Normalization**
  - Simplified server configuration: enter only base URL (e.g., `http://server:8080/`)
  - App automatically creates `/notes/` for JSON files and `/notes-md/` for Markdown
  - Smart detection: both `http://server:8080/` and `http://server:8080/notes/` work correctly
  - Backward compatible: existing setups with `/notes` in URL continue to work
  - No migration required for existing users

### Changed
- **Markdown Directory Creation**
  - `notes-md/` folder is now created on first sync (regardless of Desktop Integration setting)
  - Prevents 404 errors when mounting WebDAV folder
  - Better user experience: folder is visible before enabling the feature

- **Settings UI Improvements**
  - Updated example URL from `/webdav` to `/notes` to match app behavior
  - Example now shows: `http://192.168.0.188:8080/notes`

### Technical
- `WebDavSyncService.ensureMarkdownDirectoryExists()` - Creates MD folder early
- `WebDavSyncService.getMarkdownUrl()` - Smart URL detection for both structures
- `WebDavSyncService.exportAllNotesToMarkdown()` - Exports all local notes with progress callback
- `SettingsActivity.onMarkdownExportToggled()` - Triggers initial export with ProgressDialog

---

## [1.2.0] - 2026-01-04

### Added
- **Local Backup System**
  - Export all notes as JSON file to any location (Downloads, SD card, cloud folder)
  - Import backup with 3 modes: Merge, Replace, or Overwrite duplicates
  - Automatic safety backup created before every restore
  - Backup validation (format and version check)
  
- **Markdown Desktop Integration**
  - Optional Markdown export parallel to JSON sync
  - `.md` files synced to `notes-md/` folder on WebDAV
  - YAML frontmatter with `id`, `created`, `updated`, `device`
  - Manual import button to pull Markdown changes from server
  - Last-Write-Wins conflict resolution via timestamps
  
- **Settings UI Extensions**
  - New "Backup & Restore" section with local + server restore
  - New "Desktop Integration" section with Markdown toggle
  - Universal restore dialog with radio button mode selection

### Changed
- **Server Restore Behavior**: Users now choose restore mode (Merge/Replace/Overwrite) instead of hard-coded replace-all

### Technical
- `BackupManager.kt` - Complete backup/restore logic
- `Note.toMarkdown()` / `Note.fromMarkdown()` - Markdown conversion with YAML frontmatter
- `WebDavSyncService` - Extended for dual-format sync (JSON master + Markdown mirror)
- ISO8601 timestamp formatting for desktop compatibility
- Filename sanitization for safe Markdown file names

### Documentation
- Added WebDAV mount instructions (Windows, macOS, Linux)
- Complete sync architecture documentation
- Desktop integration analysis

---

## [1.1.2] - 2025-12-28

### Fixed
- **"Job was cancelled" Error**
  - Fixed coroutine cancellation in sync worker
  - Proper error handling for interrupted syncs
  
- **UI Improvements**
  - Back arrow instead of X in note editor (better UX)
  - Pull-to-refresh for manual sync trigger
  - HTTP/HTTPS protocol selection with radio buttons
  - Inline error display (no toast spam)
  
- **Performance & Battery**
  - Sync only on actual changes (saves battery)
  - Auto-save notifications removed
  - 24-hour server offline warning instead of instant error
  
### Changed
- Settings grouped into "Auto-Sync" and "Sync Interval" sections
- HTTP only allowed for local networks (RFC 1918 IPs)
- Swipe-to-delete without UI flicker

---

## [1.1.1] - 2025-12-27

### Fixed
- **WiFi Connect Sync**
  - No error notifications in foreign WiFi networks
  - Server reachability check before sync (2s timeout)
  - Silent abort when server offline
  - Pre-check waits until network is ready
  - No errors during network initialization
  
### Changed
- **Notifications**
  - Old sync notifications cleared on app start
  - Error notifications auto-dismiss after 30 seconds
  
### UI
- Sync icon only shown when sync is configured
- Swipe-to-delete without flicker
- Scroll to top after saving note

### Technical
- Server check with 2-second timeout before sync attempts
- Network readiness check in WiFi connect trigger
- Notification cleanup on MainActivity.onCreate()

---

## [1.1.0] - 2025-12-26

### Added
- **Configurable Sync Intervals**
  - User choice: 15, 30, or 60 minutes
  - Real-world battery impact displayed (15min: ~0.8%/day, 30min: ~0.4%/day, 60min: ~0.2%/day)
  - Radio button selection in settings
  - Doze Mode optimization (syncs batched in maintenance windows)
  
- **About Section**
  - App version from BuildConfig
  - Links to GitHub repository and developer profile
  - MIT license information
  - Material 3 card design

### Changed
- Settings UI redesigned with grouped sections
- Periodic sync updated dynamically when interval changes
- WorkManager uses selected interval for background sync

### Removed
- Debug/Logs section from settings (cleaner UI)

### Technical
- `PREF_SYNC_INTERVAL_MINUTES` preference key
- NetworkMonitor reads interval from SharedPreferences
- `ExistingPeriodicWorkPolicy.UPDATE` for live interval changes

---

## [1.0.0] - 2025-12-25

### Added
- Initial release
- WebDAV synchronization
- Note creation, editing, deletion
- 6 sync triggers:
  - Periodic sync (configurable interval)
  - App start sync
  - WiFi connect sync
  - Manual sync (menu button)
  - Pull-to-refresh
  - Settings "Sync Now" button
- Material 3 design
- Light/Dark theme support
- F-Droid compatible (100% FOSS)

---

[1.8.1]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.8.1
[1.8.0]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.8.0
[1.7.2]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.7.2
[1.7.1]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.7.1
[1.7.0]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.7.0
[1.6.1]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.6.1
[1.6.0]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.6.0
[1.5.0]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.5.0
[1.4.1]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.4.1
[1.4.0]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.4.0
[1.3.2]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.3.2
[1.3.1]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.3.1
[1.3.0]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.3.0
[1.2.2]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.2.2
[1.2.1]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.2.1
[1.2.0]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.2.0
[1.1.2]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.1.2
[1.1.1]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.1.1
[1.1.0]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.1.0
[1.0.0]: https://github.com/inventory69/simple-notes-sync/releases/tag/v1.0.0
