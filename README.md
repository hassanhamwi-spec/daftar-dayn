# Daftar Dayn · دفتر دين

**English** · [العربية](README.ar.md) · [Français](README.fr.md) · [Español](README.es.md) · [Türkçe](README.tr.md)

A small, free, open-source **offline Android app for keeping a shop's or fuel station's daily debts and repayments**. You type short messages in a chat-like screen («سامي 75000», «سداد سامي 20000»), and the app keeps the ledger, warns you before ambiguous or risky entries, and produces a daily closing report.

It started as a personal tool for one fuel-station accountant, who used it instead of a paper notebook. It was built with the help of AI (Claude). It is now shared so that other people can try it and say what they would like added.

> **Important: the app's screen and commands are Arabic only for now.** You talk to it in Arabic (Lebanese-dialect phrasing), and all texts and reports are in Arabic. An English interface is a possible future step; tell us if you want it.

## What it does
- Records debts and repayments by name, in Lebanese lira (money is stored as whole integers; dollars are display only).
- Asks before guessing: similar names, big amounts, overpayments, merges, cancellations and closing the day all need a confirmation.
- Append-only journal: nothing is deleted; corrections are reverse entries. The day can be replayed from the journal.
- Daily closing report as a text file, plus a small oil-box statement for stations.
- Manage the oil price list in the app (add / archive / rename items), paste a full price list, or photograph a printed price table: it is read on the phone (Tesseract, Arabic + English, no internet) and every change is shown for review before anything is saved.
- Works fully **offline**, asks for **no Android permissions**, keeps data only on your device.
- Optional voice input/read-aloud and device-lock protection (uses what your phone provides).

## Status and honesty
- This is a **daily draft/notebook tool, not certified accounting software**. It comes with **no warranty** (see the license). Always check important numbers yourself.
- Each day is meant to start from zero; export your report before updating the app.
- The Android screen layer has been tested by hand on one phone only. The core logic has an automated suite of ~1,470 checks.

## Build and test
Requirements: JDK 17, Gradle 8.14.x, Android SDK (API 35).

```bash
gradle :app:testDebugUnitTest   # runs the core test suite
gradle :app:assembleDebug       # builds a debug APK (app/build/outputs/apk/debug/)
```
`app/src/main/assets/station_config.txt` holds the starting exchange rate and the sample oil price list; **the prices in it are examples from the author's own use. Edit them for your own business before using the app.**

## Give feedback
Please open an **Issue** (bug, idea) or start a **Discussion**. A helpful question to answer: *"What would you like this app to do that it doesn't?"*

## Translations
The READMEs in other languages were written with AI assistance and have **not** been reviewed by native speakers. Corrections are very welcome via Issues or pull requests.

## License and credit
Licensed under the [Apache License 2.0](LICENSE). Copyright 2026 Hasan Hamwi (حسن الحموي). See [NOTICE](NOTICE).
The name and the author's name are not licensed as a brand; the bundled icon/picture are generic placeholders.
