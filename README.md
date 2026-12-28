# ALKimiaMY

A lightweight hybrid-3D alchemy crafting game for Android (**Android 8.0 / API 26+**), built with **Kotlin + HTML5/CSS + WebGL 1 Three.js-compatible rendering** and a **Hybrid Offline + BYOK Gemini AI** crafting engine.

Created by **Musa Bin Sarudin (MuzRC)**.

## Key Features

- **Hybrid Crafting Engine (Offline + BYOK AI):**
  - Ships with **300 classic global elements** and **458 verified canonical recipes** (100% reachable from *Water, Fire, Wind, Earth*, zero duplicates, Android 8 safe emojis).
  - Bring Your Own Key (**BYOK**) Gemini support encrypted locally with **AndroidKeyStore (AES-256-GCM)**, editable Model Name, zero-token `Test Key`, and automatic fallback to Offline mode whenever the server rejects a request (`401/403/404/429/5xx` or no network).
  - Strict anti-duplicate pipeline (`pairKey`, in-flight lock, `UNIQUE normalizedKey`, UK→US alias map, safe singular resolution, and `Map`-backed UI drawer).
- **Hybrid 3D Visuals & Modern Synthetic SFX:**
  - Crisp 2D HTML/CSS element cards (`>=13px` readable typography, `Normal / Large` text toggle, `Clean Lab` & `Cosmic Night` themes, responsive portrait + tablet landscape 2-column layout).
  - Lightweight WebGL 1 interactive constellation & category particle bursts with automatic/manual **2D Canvas Fallback** for older Android 8 devices.
  - Zero-asset modern synthetic Web Audio API sound engine (`sfx.js`) + Android `HapticManager`.
- **Long-Term Progression, Profile & Utilities:**
  - **Profile | Medals** 2-tab panel with 16 classic avatars, 6 unlockable avatar frames, one-time permanent nickname lock, 8 long-term Ranks (`Novice` → `Mythic Creator`), and **18 evolving 5-tier Medal tracks** (`Bronze → Silver → Gold → Platinum → Mythic`, 90 total tiers) with explicit `Claim` and `Claim All`.
  - Separate **Collection** encyclopedia, **Offline Hints**, **Auto-Tidy**, **Sweep + Undo**, **Workspace Auto-Save**, and **SAF JSON Export/Import Backup** (API key excluded).
  - **In-App Updater:** Background APK download (`ApkDownloadService` foreground service + `PARTIAL_WAKE_LOCK` + multi-hop HTTPS redirects) with in-app `FileProvider` install and `Open in Browser` fallback.

## GitHub Actions Release Signing

Configure these Repository Secrets on `MuzRC/ALKimiaMY`:

- `KEYSTORE_BASE64`
- `KEY_ALIAS`
- `STORE_PASSWORD`
- `KEY_PASSWORD`

Push to `main` (or trigger `workflow_dispatch`) to automatically compile, sign, publish a GitHub Release, and update `version.json`.
