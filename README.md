# Find What You Need

A joke compass app. Like a certain pirate's compass, it doesn't point north: it points to what you want most. Here that means the nearest place to get beer and cigarettes.

**Download:** [FindWhatYouNeed.apk](https://github.com/magmaslime/findwhatyouneed/releases/latest/download/FindWhatYouNeed.apk)

## How it works

- Your position comes from the phone's GPS, the direction from its compass sensor.
- Shops come from OpenStreetMap (free Overpass API, no key): konbini, liquor shops, tobacco shops, supermarkets, bars.
- The red needle points to the closest match. Tap the hidden bar to reveal the shop, tap again for walking directions in Google Maps.
- **Change category** cycles Beer + Ciggies / Beer / Ciggies. **Next spot** picks the next closest. Tap **Unit** to switch m / ft.

## Building

Every push to `main` builds the APK on GitHub Actions and publishes it to the `apk` release.
Locally: open the folder in Android Studio, or run `./gradlew assembleRelease`.

Map data © OpenStreetMap contributors. Pirates 20+ only.
