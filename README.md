# Chess

## Build pipeline

Every update to `main` triggers the Android APK workflow. The workflow uploads a downloadable APK artifact and publishes the APK in GitHub Releases when the build succeeds.

CI workflow SDK setup was corrected; the next push starts a fresh Android build.

Build workflow retry: Android SDK license acceptance was hardened against sdkmanager's closed-stdin SIGPIPE.
