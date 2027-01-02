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
- **Last call:** if the map knows the closing time, it warns "closes in 18 min" and plays a charge bugle 30 minutes before.
- **Shake it:** physically shaking the phone sends the needle berserk.

## Modes (tabs at the top)

- **🧭 Treasure:** the beer and cigarettes compass.
- **🏠 Home:** points to your ship. Set it with *Set home* → use where you are, or type an address, a place name, coordinates or a Google Maps link. Change or forget it any time (*Change home*, or hold the home bar). *Navigate* opens walking directions.
- **🍾 Bottle:** spin the bottle. Put the phone flat on the table and tap *Spin* or shake it. Whoever the red end points at buys the next round.

## Sound

Synthesized sound effects (`tools/make_sounds.py`, no recorded audio) and a pirate voice from the phone's own text-to-speech. Tap the big distance to hear where to go. The sound label cycles **SFX + VOICE → SFX ONLY → MUTED**. Sounds use the media volume.

# Prompt Launcher

The `launcher/` folder holds a second app: an Android home screen that Claude rearranges when you ask. "Put the clock at the bottom", "make a page for games", "all black, text only".

**Widgets:** a calendar that shows events and, when wider, the month, poster clock, now playing, weather with the coming hours and week, rings, swipeable stacks, a brief (greeting, next events, weather), quick controls, screen time, photo, countdown and breathe, plus widgets from other apps. **Folders** can be edited from the inside, or made big so their apps open with one tap. **Search** sorts apps by kind and works out sums. **Focus** keeps separate screens for work and for the night, switched by hand or by the clock. **Back up** saves every screen and setting to a file (never the API key), and **Smoothness check** shows the real frame rate. **All apps** are pages that swipe left and right, with a search box at the bottom that finds apps by name, initials, purpose or with a typo, Japanese names typed in Latin letters, people, calendar events and phone settings, and answers sums, unit conversions and "time in …". **Power use** shows what the launcher itself costs the battery. **Live wallpaper** cuts the cats out of any picture with a plain background: tails sway, eyes blink and follow a finger, and a tapped cat jumps. It draws only while something moves. **Fit wallpaper** finds the subject of a picture with a plain background and places it in the empty space on the first page. **Lock screen** shows the home screen's picture there too and turns dark together with it, once that is switched on in the settings; Android lets an app change nothing else there. **Icons** can be tinted, and a gesture can lock the screen.

**Download:** [PromptLauncher.apk](https://github.com/magmaslime/findwhatyouneed/releases/latest/download/PromptLauncher.apk) (Android 8 or newer)

- **Ask from the phone:** double-tap the home screen, or hold an empty spot → ••• → *Ask Claude*. Needs a Claude API key (••• → *Settings* → *Claude*), billed per use.
- **Ask without a key:** type the request, tap *Claude app*, copy the reply, then ••• → *Paste a Layout*.
- **Move things:** hold an app and keep dragging. Drop it on another app to make a folder, on the dock to keep it there, or at the side of the screen to change page.
- **Hold an app** without moving for its menu: the latest messages, the people you write to and the app's own shortcuts. Swipe a message away to clear it.
- **Look into a chat** without opening it: tap a message in that menu, or hold a person. It is put together from the phone's notifications, so the messenger isn't told that you read it and sends no read receipt until you tap *Open*. It goes back to when the phone last started or the launcher was last updated, and has your own words only if you answered from a notification. Chats need the access to notifications that badges use. They are kept in memory only, and never written down or sent anywhere.
- **Edit mode:** hold an empty spot. − removes, + adds apps, widgets and pages, and the arrow undoes, up to 30 steps. Pull the corner of a widget or folder to change its size; what is in the way moves aside.
- **Suggestions:** a row of the apps you are likely to want now, by how often, how recently and at what time of day you use them. *Settings* → *Learn from all app use* counts apps opened from anywhere.
- **Widgets:** a poster clock, what's playing with controls, weather, rings for battery, day and year, and any widget from your other apps. Weather comes from [Open-Meteo](https://open-meteo.com). The launcher asks once whether it may follow your location; otherwise it is for a city you choose, and until then for the one your time zone is named after. An arrow beside the place means that it is where you are, and if your location can't be used, it says why. Tap it for the coming hours and week, and to change the place. Open-Meteo is sent the area to about a kilometre, or the city. Android is asked for the approximate location only, and only while the home screen is open.
- **Photo widget:** a random one of your latest photos, and a new one each time you unlock: from the last 20, the last 7 days or the last 30 days. Tap it to see the photo whole; hold it for the next one, never to see one again, or to choose which photos take turns. It can also keep to one photo. Photos never leave the phone.
- **Settings:** text colour, grid, icon size and shape, icon packs, notification badges, hidden apps and gestures.
- **Default home screen:** tap *Set as home screen* at the top. If Android shows no question, its *Default home app* page opens; choose Prompt Launcher there.
- **Motion:** pages, the app drawer and folders follow your finger and settle on springs, at the screen's highest refresh rate.
- **Search:** swipe down or tap *Search*. All apps stay in view until you type.
- **All apps:** swipe up, or swipe left past the last page. Inside, swipe sideways or up for more, and pull down to close. Slide along the letters to jump. Hold an app to add, hide or uninstall it, or drag it out.

Claude can place apps, folders, suggestions, app lists, a clock, date, battery, text, search and ask boxes on a grid over several pages, and set the dock, gestures, colours, font and icon style. It can move other apps' widgets, but you add them by hand.

Each request sends Anthropic your words, the current layout, the names of your installed apps and which ones you open most from the launcher. The API key is stored encrypted on the phone.

The layout format is described in `Prompt.kt`; `LayoutReader.kt` checks every layout before it is used.

---

## Building

Every push to `main` builds the APKs on GitHub Actions and publishes both apps to the `apk` release.
Locally: open the folder in Android Studio, or run `./gradlew assembleRelease`.

Map data © OpenStreetMap contributors. Pirates 20+ only.

The launcher is lettered in [Inter](https://github.com/rsms/inter), under the SIL Open Font License (`launcher/src/main/assets/inter-license.txt`).
