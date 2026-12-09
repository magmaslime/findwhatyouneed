# Find What You Need

A joke compass app. Like a certain pirate's compass, it doesn't point north: it points to what you want most. Here that means the nearest place to get beer and cigarettes.

**Download:** [FindWhatYouNeed.apk](https://github.com/magmaslime/findwhatyouneed/releases/latest/download/FindWhatYouNeed.apk)

## How it works

- Your position comes from the phone's GPS, the direction from its compass sensor.
- Shops come from OpenStreetMap: konbini, liquor shops, tobacco shops, supermarkets, bars. Every one in **Japan and Mongolia is saved inside the app**, so finding the nearest is instant and works offline. The GitHub build refreshes that map once a month (`tools/make_shops.py`). Elsewhere it falls back to the online Overpass API.
- The last position is remembered, so the needle points straight away while GPS warms up.
- The red needle points to the closest match. Tap the hidden bar to reveal the shop, tap again for walking directions in Google Maps.
- **Change category** cycles Beer + Ciggies / Beer / Ciggies. **Next spot** picks the next closest. Tap **Unit** to switch steps / m / ft.
- **Lock-on buzz:** the phone vibrates when you face the target and the ring glows brighter.
- **Treasure found:** within 30 m the needle spins, the phone buzzes and the shop is revealed.
- **Open now only:** shops the map lists as closed right now are skipped (unknown hours are kept).
- **Instant start:** the last spots found are remembered, so the needle points right away.
- **Drunk mode:** the needle sways more as the night goes on. Tap the label to switch it off.

## Building

Every push to `main` builds the APK on GitHub Actions and publishes it to the `apk` release.
Locally: open the folder in Android Studio, or run `./gradlew assembleRelease`.

Map data © OpenStreetMap contributors. Pirates 20+ only.
