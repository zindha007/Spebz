# SpendWise — Auto-Build Android APK via GitHub Actions (v1.1)

Includes fixes for Android 11+ Camera bill capture (`<queries>` + permission flow), native Downloads saving for CSV Export and Bill Receipts (`AndroidBridge`), Adaptive Launcher Icon, real device date/month, and quote-safe CSV import.

## Steps on Android Phone
1. Upload these files (including `.github/workflows/build-apk.yml`) to your GitHub repository.
2. Open the **Actions** tab → **Build SpendWise APK** → wait ~2 minutes.
3. Download **SpendWise-APK** from **Artifacts**, unzip, and install `app-debug.apk`.
