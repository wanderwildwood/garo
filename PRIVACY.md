# Privacy

Last updated 31 December 2026.

Pictures reads the pictures on the phone to show them to you. If you give it an Immich server,
it reads your albums and your timeline (every picture on your account) from that server. If you
sign in to a Nextcloud, it reads the list of your folders and the pictures and videos in them,
to show them, and it can send pictures there. If you turn backing up on, it sends the
pictures in the folders you choose (the camera's, DCIM, unless you choose others) to one of the
two, the one you pick. Apart from Share by tap and Receive by tap, which pass one picture to
another phone on the same Wi-Fi, it talks to those servers and nothing else.

That is the whole policy. The rest of this page is the evidence for it, because a privacy
policy that cannot be checked is just a promise.

## Five permissions

`app/src/main/AndroidManifest.xml` declares exactly five:

```
android.permission.READ_EXTERNAL_STORAGE
android.permission.ACCESS_MEDIA_LOCATION
android.permission.INTERNET
android.permission.NFC
android.permission.USE_BIOMETRIC
```

On Android 12, which the Kompakt runs, the first is the permission that reads photos. Android
words it as "photos and media"; the app reads only pictures and videos, from Android's own
index of them, and never lists or opens any other kind of file.

**`ACCESS_MEDIA_LOCATION` is for backing up, and nothing else.** Android takes the place a
picture was taken out of every picture an app reads, unless the app holds this permission and
asks for the original. Backing up asks for the original, so the copy on your server keeps the
place, as the picture on the phone does. Nothing else in the app asks for originals: Share and
Share by tap send the picture without the place, and the app never reads or shows it. The
permission belongs to the photos permission, so Android grants it with that and asks nothing
more; the app requests it once backing up is on.

**`INTERNET` is there for Immich and Nextcloud, and for Share by tap and Receive by tap.** Android asks for
the same permission whether an app talks to a server across the world or to the phone next to
it on the same Wi-Fi, so the two tap features need it too; what they do with it is in their
sections below, and none of it leaves the local network. For Immich: until a server is set in
settings the app opens no connection to one at all. Once one is, it asks that server — and only that server — for the list of
albums, how many pictures the timeline holds, an album's or the timeline's pictures, and each
picture's image. Every request carries the API key you
gave it. The key is kept sealed with a key in the phone's hardware-backed keystore, like the
Nextcloud password below (a key saved by an older version is sealed the first time it is used).
Every call it makes is in `media/Immich.kt`.

**`USE_BIOMETRIC` is for the private album.** It lets the app show Android's own prompt for the
screen lock or a fingerprint; see "Private pictures" below.

**Backing up is off until you turn it on.** Turned on, it sends the pictures in the folders
chosen under **Settings → Back up → Folders backed up** — `DCIM`, the camera's, until you choose
others; everything below a chosen folder goes, the pictures already there as well as new ones —
to the same server, and only when the network and the
charger allow as set, or straight away on any network when you press **Back up now**. Before sending, it asks the server which it already has, by each file's
SHA-1; the checksums go to your server and nowhere else. It never deletes anything, on the
phone or the server. Plain `http://` is refused: Android blocks unencrypted
traffic for this app, so the address has to be `https://`.

There is **no all-files permission** (`MANAGE_EXTERNAL_STORAGE`), which the gallery this
started from asks for so it can search the storage itself.

**Deleting needs no permission of its own.** Every delete goes through Android's own
question — "Allow Pictures to delete this photo?", or "…delete 3 photos?" when several are
marked — and only a yes deletes anything.

**`NFC` is for Share by tap and Receive by tap, and nothing else.** It is a normal permission, granted at install,
so nothing is asked. See the next section.

**Editing never changes a picture.** An edited picture is saved as a new file where you choose, in
Android's own save screen; the original is left as it was.

## Nextcloud

**Settings → Servers and backup → Nextcloud** connects with the server's address, your login name
and an **app password** you made in Nextcloud, typed into the app and sent only to that server.
The other way, **Sign in with the browser instead** (under **Help and other ways to connect**),
uses Nextcloud's own sign-in (Login Flow v2), the way Nextcloud's own apps do:

- You type the server's address. The app asks that server for a sign-in page
  (`POST /index.php/login/v2`) and opens it in the browser. You sign in there, on Nextcloud's
  page, with two-factor if you use it; the app never sees or asks for your Nextcloud password.
- Meanwhile the app asks the server every two seconds, for the twenty minutes Nextcloud allows,
  whether you have finished. When you have, Nextcloud hands the app your login name and an
  **app password** made for this phone alone. It shows in Nextcloud under Settings → Security →
  Devices & sessions, where it can be revoked at any time without touching your own password.
- The app password is checked once against your files (`PROPFIND` on your own folder) and then
  kept **sealed with a key in the phone's hardware-backed keystore** (`backup/Secrets.kt`), which
  cannot be exported and is not backed up. If that key is ever lost, the app simply asks you to
  connect again.
- Backing up to Nextcloud uses WebDAV under `remote.php/dav/files/<you>/`, into the folder you
  name (`Photos/Kompakt` until you change it), each picture under its own folder's path on the
  phone (`Photos/Kompakt/DCIM/Camera/…`). Four kinds of request and nothing else: `PROPFIND` to
  see which names and sizes a folder already holds, `MKCOL` to make a folder that is missing,
  `PUT` to send a picture or video that is not there yet, and, on signing out, `DELETE
  /ocs/v2.php/core/apppassword`, which deletes this phone's app password on the server. Nothing
  on the server is ever deleted, moved or written over: a different file with a name already
  taken goes up under that name with the phone's number for it added. Every call is in
  `backup/Nextcloud.kt` and `backup/Dav.kt`.
- **The phone's Nextcloud account.** If Home (the launcher, `com.wanderwildwood.iori`) is
  signed in to a Nextcloud, you can choose **Use the phone's Nextcloud account** instead of
  signing in here. Pictures then asks Home for the server, login name and app password, through
  Home's own provider on the phone, and only after checking that the app answering is Home,
  signed with Home's own certificate (`backup/HomeAccount.kt`). Nothing goes over the network for
  this. Pictures keeps the choice (server and login name) and a sealed copy of the app password,
  taken again from Home each time the app opens and before each backup, and deleted when Home
  signs out, is uninstalled, or holds another account, or when you press **Disconnect**.
  The app password stays Home's: Pictures never deletes it on the server.
- To Nextcloud, videos in the chosen folders go too; to Immich only photos, as before.
- The address has to be `https://`: Android blocks unencrypted traffic for this app.
- **Browsing** (the Nextcloud section on the main screen) only reads, and reads only your own
  files, with the same app password in an `Authorization` header (never in an address, never
  in a log). Three kinds of request: `PROPFIND` on a folder you open, for the names, sizes,
  dates, types and Nextcloud's file ids of what is directly in it; `GET
  /index.php/core/preview?fileId=…` for Nextcloud's own small picture of a file, for the grid;
  and `GET` of a file under `remote.php/dav/files/<you>/` when you open it, share it or save it
  (a video plays straight from there, the player sending the same header). Nothing in your
  Nextcloud is ever changed, moved or deleted from here: there is no delete or edit for those
  pictures. The calls are in `cloud/CloudFiles.kt`.
- What browsing keeps: the folder lists only in memory, while the app runs; the small pictures
  and the originals opened, shared or saved, in the app's cache (`nextcloud/`, up to 200 MB,
  which Android may clear), deleted when you disconnect. **Save to this phone** writes a copy where
  you choose in Android's own save screen, which needs no permission; **Share** hands a
  copy to the app you choose, through a link only that app can read.
- **Disconnect** deletes the app password on the server (if the server can be reached) and on the
  phone, forgets what was backed up there, and deletes the pictures fetched from it to look at.
  The pictures already on the server stay.

## Share by tap

Choosing **Share by tap** on a picture serves that one picture to the other phone, and only on
the local network.

- A small web server starts inside the app, on the phone's Wi-Fi or hotspot address and no
  other: never on mobile data, a VPN or every address. It serves that one picture at a link
  with a random 128-bit part, and nothing else; every other address is a 404.
- The link is handed over by NFC: this phone acts as a tag holding it, and the other phone
  opens it in its browser. The same link is also drawn on screen as a QR code, for a phone
  whose camera can read it (the link is not shown as text).
- **Anyone on the same network who can read the link can download the picture**, once. It
  stops after one finished download, after two minutes, or when you leave the screen,
  whichever comes first.
- Nothing goes to the internet or to any server of mine or anyone's. The local server needs
  `INTERNET`, which is Android's permission for any network socket, but the picture crosses
  the local network only, in the clear (plain `http`, which is
  why the link works on any phone and why it only lasts two minutes).
- The picture is copied into the app's cache for the time it is served and deleted when the
  screen is left.
- **What is sent.** The file as the phone's library gives it. Android removes the location
  from a picture in the phone's own library before this app can read it (only backing up asks
  for the original, with the location), the same as for Share; the
  camera, the date and other details stay in the file. A picture another app handed over is
  sent as that app gave it. There is no extra stripping setting.
- The phone answers NFC readers as a tag only while the Share by tap screen is showing; the
  component is switched off the rest of the time.

## Receive by tap

**Settings → Receive by tap** turns this phone into the reader for the other side of a tap:
while that screen is showing, and only then, it reads the link off a phone held to it that is
showing Share by tap, and fetches the picture.

- The link must be exactly the shape Share by tap writes: `http://`, a numeric IPv4 address
  in a private range (`10.x`, `172.16`–`172.31`, `192.168.x`, or the link-local `169.254.x`),
  a port, and a 32-digit token. Any other address, a host name, `https`, a public address, is
  ignored. So the only place this phone will ever connect to on a tap is a machine on its own
  local network, and nothing leaves that network.
- It makes one plain `http` request to that address, over a socket opened by the app itself;
  the cleartext setting for the rest of the app is not changed, so Immich still has to be
  `https://`. At most 64 MB is taken.
- The download goes to the app's cache and is checked to be a picture Android can read before
  anything is kept. Then you choose where to save it in Android's own save screen, which
  needs no permission; a file that is not a picture is deleted.
- No account, no server of mine or anyone's, nothing past the local network; `INTERNET` (for
  the one local request) and `NFC` are the two permissions it uses, both already above.

## Pictures another app hands over

When Cabinet, Mailbox or Messaging opens a picture here, that app grants read access to that one
picture, for as long as it is on screen. It is shown and not kept.

When you choose pictures for another app — an attachment, say — that app is granted read
access to the ones you chose and nothing else.

## Private pictures

A picture moved to Private leaves the phone's storage and is kept, encrypted, among this app's
own files, which no other app can read. The key that opens the album is itself sealed by a key in
the phone's keystore, which works only once the phone's screen lock (PIN, pattern or password)
has been entered. See `media/PrivateAlbum.kt`.

Where the phone has a fingerprint registered that Android rates as strong, a second copy of the
album's key is kept for it, sealed by another key in the keystore, which works only once a
registered finger has been read (`media/FingerKey.kt`). It is made after the screen lock has been
entered for the album. Any finger registered on the phone at that time opens the album. When a
finger is added, Android throws that second key away, and the album asks for the screen lock once
before a finger works again. The screen lock always works beside it.

Both the screen lock and the finger are asked for by Android's own prompt. The app never sees the
fingerprint, the PIN, the pattern or the password, only whether the key was unlocked.

## What is stored

The settings — how folders and pictures are ordered, how many go across a row, the folders to
back up, the Immich address and key, and the Nextcloud address, login name, folder and sealed
app password — in `SharedPreferences`, which no other app can read. See
`media/Settings.kt`. The settings row never shows the key. Its dialog opens with the key
hidden, behind an eye that shows it — for reading back a key typed by hand.

The app is excluded from Android backups (`allowBackup="false"`), so neither the key nor the
app password travels into a phone backup.

Pictures fetched from Immich are kept in the app's cache, up to 200 MB, so they need not be
fetched again; Android may clear it, and "Forget the Immich server" in settings deletes it
along with the address and key. Pictures fetched from Nextcloud are kept the same way, in a
cache of their own up to 200 MB, and signing out deletes them. The phone's own pictures are not
copied anywhere.

## No analytics

No crash reporting, no telemetry, no advertising identifier, no third-party SDK of any kind.
The dependency list in `app/build.gradle.kts` is AndroidX, Jetpack Compose, Mudita's MMD
component library, ZXing's `core` (Apache-2.0, which only turns a link into the dots of a QR
code: no scanner, no camera) and OkHttp (Apache-2.0, the HTTP client the Nextcloud calls go
through, since Android's own will not send WebDAV's `PROPFIND` and `MKCOL`), and nothing else.

## Checking any of this for yourself

The source is here in full. If you would rather not read it:

```
aapt2 dump badging app-release.apk | grep uses-permission
```

That prints every permission the built app actually carries. It prints ten lines:

```
uses-permission: name='android.permission.READ_EXTERNAL_STORAGE'
uses-permission: name='android.permission.ACCESS_MEDIA_LOCATION'
uses-permission: name='android.permission.INTERNET'
uses-permission: name='android.permission.NFC'
uses-permission: name='android.permission.USE_BIOMETRIC'
uses-permission: name='android.permission.WAKE_LOCK'
uses-permission: name='android.permission.ACCESS_NETWORK_STATE'
uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'
uses-permission: name='android.permission.FOREGROUND_SERVICE'
uses-permission: name='com.wanderwildwood.garo.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
```

The first five are the ones described above. The next four come with WorkManager, Android's
own library for work that waits on conditions, which is what runs the backup: it needs to
know whether the phone is on Wi-Fi, to keep the phone awake for an upload already started, to
put the schedule back after a restart, and to run a long job. None of them reads anything, and
with backing up off they are not used. The last is not mine either: AndroidX defines it
automatically for every app, it is signature-level and scoped to this package so only this
app can hold it, and it exists so a runtime-registered broadcast receiver is not exported to
other apps. It grants access to nothing.

## Terms

The app is free software under the GNU General Public License v3 and comes with no warranty.
The same text in short is in the app, under Settings → About, with these terms.

<!-- shared-about privacy section -->
## Who we are

Pictures is made by wander wildwood, an independent developer: one person, not a company. wander wildwood is the data controller for anything the app itself handles, and that is very little. What you put in Pictures stays on your phone. The only things that go out are the requests described above: to your own Immich or Nextcloud server, asking for the list of your albums or folders and their pictures, carrying your API key or app password, and, if you turn backing up on, the pictures in the folders you choose with their checksums; and, for Share by tap, one picture to a phone on the same Wi-Fi, and for Receive by tap, one request to that phone for its picture. The developer receives nothing, so the developer holds no data about you.

## How to contact us

Write to email@wanderthe.dev about your data, this policy or anything else. The same address is in the app, under About.

## Your rights

If you are in the EU, the EEA or the UK, the GDPR gives you the right to:

- see the personal data held about you (access)
- have it corrected (rectification) or deleted (erasure)
- limit how it is used (restriction)
- object to its use (objection)
- get a copy to take elsewhere (portability)
- withdraw your consent at any time, where something rests on it
- complain to a data protection supervisory authority, for example the one where you live

Similar laws elsewhere, such as the CCPA in California, give you the right to know, delete and correct, and to opt out of the sale or sharing of your data. Nothing from Pictures is sold or shared.

Since Pictures keeps what it stores only on your phone, you can exercise most of these rights yourself: forget the Immich server or sign out of Nextcloud in Settings, which deletes what was fetched from them, clear the app's data in Android's settings, or uninstall the app, which deletes all of it. For anything you cannot do yourself, write to the address above.

If you point Pictures at a server of your own, what that server keeps is yours to manage.
<!-- /shared-about privacy section -->

<!-- shared-about legal section -->
## Legal basis (EU / EEA and UK)

The app gives the developer no personal data, so the developer needs no legal basis for it under the GDPR. What the app does on this phone, it does for you and for your own use. When it contacts a service or a server, it does so to provide a feature you use (Article 6(1)(b) GDPR).

## How long data is kept

What the app keeps on this phone stays until you delete it, clear the app's data in Android's settings or uninstall the app. Anything saved, shared or synced outside the app stays there until it is removed there. How long a service or a server keeps a request is set by whoever runs it.

## Dark mode

When Home, the author's launcher, is on the phone, the app follows its dark mode switch. It asks Home only whether dark mode is on, and the answer stays on the phone.
<!-- /shared-about legal section -->
