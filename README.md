<img src="screenshots/icon-512.png" width="96" alt="">

# Pictures

The pictures and videos on the phone, by folder, with your Immich or Nextcloud pictures below them if you have either. For the [Mudita Kompakt](https://mudita.com/products/kompakt/) and other E Ink devices with Android 12 or later.

| | | | |
|---|---|---|---|
| ![Folders](screenshots/1-folders.png) | ![A folder](screenshots/2-folder.png) | ![A picture](screenshots/3-picture.png) | ![Editing a picture](screenshots/4-edit.png) |

## Features

- **Folders:** or all pictures in one list, a screenful at a swipe.
- **Viewing:** tap a side to turn the page, two fingers to zoom, and play videos.
- **Editing:** crop, turn and draw, saved as a new file.
- **Private album:** opened with the screen lock or a fingerprint.
- **Share by tap:** send a picture to a phone beside you over Wi-Fi, using NFC.
- **Immich and Nextcloud:** browse what is there and back up your camera folders.
- **Other apps:** view and attach pictures from Cabinet, Mailbox or Messaging.

Everything it does, in detail: [the guide](docs/GUIDE.md).

## Good to know

- Private pictures are kept only in this app, so uninstalling it deletes them.
- A server address has to be `https`.
- Share by tap needs NFC and both phones on the same Wi-Fi.

## Install

Download [garo.apk](https://github.com/wanderwildwood/garo/releases/latest/download/garo.apk) and open it on the phone. For updates, use [InkWell](https://github.com/kongeskog/inkwell) or [Obtainium](https://github.com/ImranR98/Obtainium).

## Privacy

It goes online only for a server you set up, and Share by tap stays on your local network. There is no analytics or crash reporting. A backup keeps the place each picture was taken; sharing from your own library leaves it out. The full list is in the [privacy policy](PRIVACY.md).

## Building

```
./gradlew assembleRelease
```

Without a signing key of your own in `signing/`, the APK comes out unsigned.

## Credits and license

Modeled on [Fossify Gallery](https://github.com/FossifyOrg/Gallery) (GPL v3) for what a gallery has to handle; the app itself is written fresh, with Mudita's [MMD](https://github.com/mudita/MMD). Icons are [Material Symbols](https://fonts.google.com/icons) (Apache 2.0). The screenshots show Ansel Adams' photographs for the National Park Service, from the U.S. National Archives, in the public domain.

[GPL-3.0-only](LICENSE). Questions and ideas: [Discord](https://discord.gg/UMW8yJg7dQ).
