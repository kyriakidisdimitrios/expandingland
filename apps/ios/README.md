# LegendMod for iOS (iPhone & iPad)

Native Swift `WKWebView` wrapper mirroring `ml.legendmod.android` for iOS 15.0+:
- Loads genuine `https://agar.io/` in desktop content mode (`WKWebpagePreferences.ContentMode.desktop`) with a macOS Safari user-agent.
- Injects the bundled `LMexpress` userscript shim (`chrome_shim_ios.js`, `writer.js`, `texts.js`, `content.js`) over `WKScriptMessageHandler` (`lmxBridge`) with persistent `UserDefaults` storage and origin-pinned script fetches.
- Supports `LMmobile` touch controls, `/normal` vanilla mobile fallback (`vanilla_controls.js`), landscape fullscreen, idle-timer keep-awake, popup OAuth routing (opening Google sign-in in Safari while keeping Apple/Game/in-app flows working smoothly), and theme/settings export via `WKDownloadDelegate` + `UIDocumentPickerViewController`.

## Option A — Download `.ipa` from GitHub Actions

An unsigned `.ipa` is built automatically on `macos-latest` via `.github/workflows/build-ios.yml` whenever `apps/ios/**` or the workflow changes (or via manual **Run workflow** dispatch):
1. Open the **Actions** tab of this repository and select the latest **Build iOS IPA** run.
2. Download the **`LegendMod-iOS`** artifact and extract `LegendMod-iOS.ipa`.
3. Install on iPhone or iPad using **AltStore**, **SideStore**, or **Sideloadly** (free Apple ID signing), or distribute ad-hoc/enterprise-signed via Xcode.

## Option B — Build locally with Xcode on macOS

1. Install [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`).
2. Generate and open the Xcode project:
   ```bash
   cd apps/ios
   xcodegen generate
   open LegendMod.xcodeproj
   ```
3. In **Signing & Capabilities**, select your Team and run on your iPhone or iPad.
