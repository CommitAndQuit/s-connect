<p align="center">
  <img src="src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="128" alt="SConnect Logo">
</p>

# <p align="center">SConnect</p>

<p align="center">
  <a href="https://opensource.org/licenses/MIT"><img src="https://img.shields.io/badge/License-MIT-yellow.svg" alt="License: MIT"></a>
  <a href="https://developer.android.com/"><img src="https://img.shields.io/badge/Android-8.0%2B-green.svg" alt="Android Support"></a>
</p>

<p align="center">
  <b>SConnect</b> is the ultimate open-source companion for your Suzuki motorcycle. It bridges the gap between your smartphone and your bike's instrument cluster, bringing modern navigation and live vehicle telemetry to your dashboard.
</p>

Forget the limitations of proprietary apps—SConnect is built by riders, for riders.

---

## 📸 Visual Demo

| Splash & Setup | Live Navigation | Vehicle Telemetry |
| :---: | :---: | :---: |
| <img src="Screenshot_20260412-223028.png" width="200" alt="Splash Screen"> | <img src="Screenshot_20260412-223041.png" width="200" alt="Navigation View"> | <img src="Screenshot_20260412-223054.png" width="200" alt="Telemetry View"> |

---

## 🌟 Key Features

- **🎯 Precision Navigation**: Turn-by-turn instructions bridged from Google Maps (launched in two-wheeler mode) directly to your bike's display, with cluster-verified maneuver icons.
- **📊 Real-time Dashboard**: Monitor your Odometer, Fuel level, Gear position, and Trip data in a sleek, modern interface.
- **🔄 Seamless Connectivity**: Automatic reconnection and stable BLE communication designed for long rides.
- **🛠 Hardware Optimized**: Custom logic for AS, BS, and BM clusters supporting segmented LCD icons (1–46), TFT RHT roundabouts (47–52), calibrated roundabout exit angles, LHT clockwise U-turns, forks, merges, and off-ramps.
- **🔓 Fully Open Source**: No tracking, no hidden fees. Just code and community.

---

## 🗺 Feature Roadmap & Status

We are building more than just a bridge—we're building a brain for your bike. Here is the current development status:

| Feature | Description | Status |
| :--- | :--- | :--- |
| **Core BLE Protocol** | Reverse-engineered Suzuki protocol for AS/BS/BM clusters. | ✅ Stable |
| **Google Maps 2-Wheeler Navigation** | Launches Google Maps in two-wheeler mode (`mode=l`) and bridges turn-by-turn notifications to the cluster. | ✅ Stable |
| **Vehicle Telemetry** | Real-time display of Odometer, Fuel, Trip, and Gear data. | ✅ Stable |
| **Maneuver Optimization** | Cluster-calibrated roundabout exit clock angles, LHT U-turns, forks/merges/ramps, and reroute clearing (`NONE`). | ✅ Stable |
| **Debug Cluster Icon Tester** | Debug-only UI and service sweep (IDs 1–46 & key IDs) for verifying cluster icons over BLE or offline packet logs. | ✅ Stable |
| **Maintenance Narrator** | **(LLM Powered)** 🌟 AI analysis of ride patterns for maintenance alerts. | 📅 Planned |
| **Rider-Centric Routing** | Weather, elevation, and wind-aware route planning. | 📅 Planned |
| **Fuel Strategist** | Dynamic "range rings" and terrain-adjusted refueling logic. | 📅 Planned |

---

### Feature Spotlight:
*   **Predictive Maintenance**: *"You've done 800km of heavy stop-and-go riding in the heat. Time to check clutch tension."*
*   **Smart Routing**: Answers: *"Will I have a brutal headwind on this highway?"*
*   **Fuel Strategist**: Dynamic planning for remote, fuel-desolate stretches.

---

## 🚀 Getting Started

Build your own version of SConnect in minutes:

1. **Clone**: `git clone https://github.com/CommitAndQuit/s-connect.git`
2. **Open**: Import the project root into Android Studio.
3. **Run**: Connect your Android device and hit building!

### 🔐 Release Builds & Update Signing

Every push to `mainline` builds a **release** APK signed with a single shared keystore, so new builds install as a normal **update** over previous ones (no uninstall needed). This requires these repository secrets (Settings → Secrets and variables → Actions):

| Secret | Purpose |
| :--- | :--- |
| `SIGNING_KEY_BASE64` | Base64-encoded `.jks` keystore (`base64 -w0 signing-key.jks`) |
| `SIGNING_KEY_ALIAS` | Key alias inside the keystore |
| `SIGNING_KEY_PASSWORD` | Keystore password (accepts the newer name `SIGNING_STORE_PASSWORD` as an override) |
| `SIGNING_KEY_ALIAS_PASSWORD` | Private-key password (may equal the keystore password) |
| `SIGNING_CERT_SHA256` | *(optional but recommended)* Expected certificate SHA-256; the workflow fails if the built APK doesn't match, catching a broken/missing secret before shipping an unupdatable APK |

The workflow validates the secrets against the keystore before building and prints which secret each password came from, so a wrong password fails fast with a clear error instead of producing a bad APK.

Get the fingerprint from your keystore with:

```bash
keytool -list -v -keystore signing-key.jks -alias <alias> | grep SHA256
```

Notes:
- `versionCode` is `github.run_number` (monotonic) and `versionName` is `1.0.<run_number>` (or the tag passed to `workflow_dispatch`).
- **One-time reinstall:** builds made before this change were signed with a per-run throwaway debug key, so the first shared-key release must be installed after uninstalling once. Every build after that updates in place.
- Back up the keystore — losing it means all users must uninstall/reinstall again.
- Local builds without `RELEASE_STORE_FILE` fall back to debug signing; CI refuses to build a release without the keystore.

### 🧪 Debug Cluster Icon Tester (Debug Builds Only)

In `DEBUG` builds, you can test cluster turn icons directly from the Navigation screen:
1. Open the Navigation screen and **long-press the "Navigation" title** to toggle the **Debug Cluster Icon Tester (1–46)** card.
2. Use **Prev (-)** / **Next (+)** to preview individual icons, or run **Sweep Key IDs** / **Sweep 1-46** to cycle icons every 2 seconds on a connected cluster (when disconnected, offline `?1` packet previews are logged).

---

## 🤝 Join the Community

Whether you're a developer or a rider with a Suzuki bike, we need you!
- **Report Bugs**: Open an issue if something isn't working.
- **Request Features**: Tell us what your dream bike app looks like.
- **Spread the Word**: Star the repo and share it with fellow riders.

---

## ⚖ License & Disclaimer

Distributed under the MIT License. 

**Disclaimer**: SConnect is an independent project and is not affiliated with Suzuki Motor Corporation. Riding while distracted is dangerous—always keep your eyes on the road. Use this app at your own risk.

---

## 🎨 Credits & Assets

- **Iconography**: Dashboard icons are provided by [Lucide](https://lucide.dev/).
- **Maps**: Navigation engine and map data provided by [Mappls](https://www.mappls.com/).

---
*Built for the ride. 🏍️*
