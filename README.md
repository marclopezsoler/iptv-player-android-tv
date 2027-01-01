<img src="docs/site/icon.png" width="96" alt="Stream logo: a white ball in red and blue 3D glasses">

# Stream

[![Downloads](docs/stats/badge.svg)](https://stream.marclopez.xyz/stats/)

A private, open source IPTV app for Android TV, Google TV, Chromecast with Google TV, and Android phones and tablets. It plays free TV and radio, M3U playlists, Xtream Codes services and your own films from a computer at home, with a TV guide (EPG), films and series, and nobody in between.

Website: https://stream.marclopez.xyz

If Stream is useful to you, a star helps others find it. [Forks](https://github.com/marclopezsoler/iptv-player-android-tv/fork), better translations and [bug reports](https://github.com/marclopezsoler/iptv-player-android-tv/issues) are welcome.

- **No ads, no trackers, no account, no server of ours.** A fresh install contacts nobody until you add a source.
- **Your keys stay yours.** Your login is stored encrypted on the TV, with a key that the TV creates and keeps. We never have it, so we cannot read, reset or hand over anything.
- **Nothing is shared.** No analytics, no crash reports, no cloud backup, and no viewing history given to other apps unless you turn that on.
- **Open channels first.** Free TV and radio by country, with no sign-up.

![Home](docs/images/home.jpg)

| Films | Film page |
|---|---|
| ![Films](docs/images/films.jpg) | ![Film page](docs/images/film.jpg) |

| Live | Programme guide |
|---|---|
| ![Live](docs/images/live.jpg) | ![Programme guide](docs/images/guide.jpg) |

| Radio | Tiles layout |
|---|---|
| ![Radio](docs/images/radio.jpg) | ![Tiles layout](docs/images/tiles.jpg) |

| Multiview | Now on TV |
|---|---|
| ![Multiview, one big picture and three small ones](docs/images/multi.jpg) | ![Now on TV](docs/images/now.jpg) |

| Search | On a phone |
|---|---|
| ![Search](docs/images/search.jpg) | ![Home, a category and search on a phone](docs/images/phone.jpg) |

![Rows layout](docs/images/rows.jpg)

*The films are open films and the channels are made up, except in the radio picture, which shows free stations for Spain; those names and logos belong to their broadcasters, who are not connected to this project. Picture licences are in [CREDITS](docs/CREDITS.txt).*

**Stream is only a player. It hosts no channels, films or series.** Use it with a service you are entitled to watch, or with the free channels below.

## Free channels

No provider? Choose "Free channels" and a country, and Stream loads free TV and radio from lists kept by others:

| List | Used for | |
|---|---|---|
| [TDTChannels](https://github.com/LaQuay/TDTChannels) | Spain: TV, radio and programme guide | Links to the broadcasters' official streams; free for personal, non-commercial use |
| [Free-TV](https://github.com/Free-TV/IPTV) | TV in about 80 other places | Accepts only channels that are officially free |
| [Radio Browser](https://www.radio-browser.info) | Radio, the 200 most voted stations per country | Open community directory |

The lists are fetched only if you choose this, straight from those sites, and none is copied into this repository. Stream does not control them: some channels will not work, or only inside their own country. To have a channel corrected or removed, contact the list it comes from.

## Features

- **A helper in the menu**: press the ball beside the menu and it shows you around, on the real screens. It explains only what your source has, and lets you try the hidden keys. Then it leaves the menu; [how it works](#the-helper)
- **Sync between devices**: start a film on one screen and continue on another. Favourites, lists, history and where you stopped are kept alike over your own Wi-Fi, with no server and no account. Off by default; [how to turn it on](#sync-between-devices)
- **Export and import**: take everything to a new device before you get rid of the old one: sources with their logins, favourites, lists, history and settings. Straight over your Wi-Fi, or as a file encrypted with your password; [how](#move-to-another-device)
- **Viewers**: several people on one device, each with their own favourites, lists, history and reminders. Lock any of them with a PIN. Nothing changes until you add somebody; [how it works](#viewers)
- **My files**: play your own films and series from a computer or NAS at home, from the phone or TV itself, or from a USB drive, and share them between your devices; [how to set it up](#my-files)
- **Record live TV**: press Record while you watch, or press the record button beside a later programme and it records by itself, even with Stream closed, here or on another device you sync with; [what to know](#downloads-and-recordings)
- **Downloads**: on a phone or tablet, save films and episodes to watch without internet; [what to know](#downloads-and-recordings)
- **Backup channel**: if a channel stops working, Stream switches to the same one in another quality or from another source, says so, and offers the way back. It tries lower quality first; change that or turn it off in Settings > Playback
- **Radio with the screen off**: on a phone or tablet a station keeps playing, with pause and play on the lock screen and your headphones
- **PIN lock**: choose what needs a PIN, from a whole category to a single film, series or channel. One PIN opens everything, and leaving the app locks it again. Off by default; [how it works](#pin-lock)
- **Favourites on every screen**: Films, Series and Live each start with their own
- **Play on TV**: send what you are watching on the phone to Stream on the TV. If the TV is already playing something, the phone says so, and you choose to play yours instead or beside it in multiview; then the TV asks too. In the TV's Settings you can also let it do either without asking. Back leads to the page of what you sent
- **Multiview**: up to four channels, films or episodes at once, from your provider, the free lists, your own files or all of them. One is big: a second lies over its corner, and from three on the small ones stand in a row below. OK opens what can be done with the selected one: make it big, watch it alone, listen to it, change it or remove it. Back returns. Before adding one, Stream asks your provider how many channels your account may play at the same time, and says so when the limit is reached. How many a TV can decode varies too
- **Now on TV**: everything on right now, sorted into films, news, sport and more. The sorting is a guess from the titles and channel names in the guide
- **Pause and rewind live TV**: a few minutes, depending on the free space on the TV
- **Reminders**: choose a future programme in the guide and Stream tells you 5 minutes before. On a phone or tablet it is a notification that opens the channel, even with Stream closed; on a TV it appears if Stream is open. With [sync](#sync-between-devices) on, a reminder set on the TV reaches your phone too. The device's own alarm does this, with no push service
- **Calendar**: a phone or tablet can also add your reminders to its calendars, one or several, such as Google Calendar or a family one, with the start, the end, the channel and a notice 10 minutes before. The list says which service and account each calendar belongs to. Press a bell on the phone and choose where that reminder goes: a notification, any of those calendars, or both. Reminders set on the TV go to all of them, with sync on. Off by default; turn it on in Settings > Add reminders to a calendar, on one phone only if several share that calendar. Stream asks for no Google login
- **Channel page**: hold OK on a channel, or press and hold it on a phone, to see what it shows now and in the next three days. OK or a tap on a programme sets a reminder; its buttons watch the channel, add it to favourites or a list, open past programmes, lock it or hide it
- **Last channel**: while watching, hold OK to jump between two channels
- **Sleep timer**: stops playback and closes the connection
- **Close session**: drops every connection and stays disconnected until you choose a source again. Your login stays on the TV, encrypted. Useful when a provider allows one device at a time. It is in Settings, and Back on the first screen offers it too, next to **Close app**, which leaves with the session open.
- Free TV and radio by country, no account needed
- Log in with Xtream Codes, an M3U link or an M3U file; keep several sources
- Full-screen artwork, with your favourites, "Continue watching", recent additions and this year's films and series (or the closest year there is). Liquid glass is the default style and needs Android 13 or later; older devices get plain panels
- Films and series with tidied titles, artwork and sorting
- Search with the best match first, also among the programmes of every channel, on now or in the next three days: type a programme and see which channel shows it. OK on one still to come sets a reminder. With letters for the remote beside the results, or by voice. Every list can be searched on its own too
- Film pages suggest similar titles, films with the same people (from details your provider already sent) and more of the same category, and open the trailer if the provider lists one
- On a phone: lock the screen while watching, and slide on the left for brightness or on the right for volume
- Channels start playing behind the menu as you move over them, and carry on without a break when you open them (can be turned off)
- A side menu lists every category of films, series and channels
- The menu shows only the sections your provider has something for: with films alone, there is no Series and no Live
- Three layouts (dock, rows, tiles) and three styles (Stream, liquid glass, minimal), under Settings > Appearance
- Live TV with channel zapping, a programme guide and past programmes, where the provider offers them
- Channel numbers: type one on the TV remote and Stream switches to it after two seconds, or at once with OK. They are the provider's own numbers; a source without any is counted along the list you are watching
- Built-in player: resume, audio and subtitle choice, and the next episode offered near the end, with a countdown. Choose when the button appears, from 10 seconds to 5 minutes before the end, for each series with the timer button on its page; your synced devices follow
- Picture shape: fit, zoom or stretch, with a button in the player or in Settings > Playback
- Subtitles in three sizes and four colours. If sound or subtitles are out of step, move either one earlier or later under "Audio and subtitles". The sound keeps its setting on that device; the subtitles start afresh with each title
- Dolby Digital, Dolby Digital Plus, DTS and MP2 sound decoded in the app
- Matches the TV's refresh rate to the video for smooth motion
- Can show what you were watching on the TV's home screen, ready to resume (off by default)
- Hide and reorder categories; adult ones start hidden
- 49 languages, chosen in the app or taken from the TV, right-to-left ones included: Arabic, Basque, Bengali, Bulgarian, Catalan, Chinese (Simplified and Traditional), Croatian, Czech, Danish, Dutch, English, Estonian, Filipino, Finnish, French, Galician, German, Greek, Hebrew, Hindi, Hungarian, Icelandic, Indonesian, Italian, Japanese, Korean, Latvian, Lithuanian, Malay, Norwegian, Persian, Polish, Portuguese (Portugal and Brazil), Romanian, Russian, Serbian, Slovak, Slovenian, Spanish, Swahili, Swedish, Tamil, Thai, Turkish, Ukrainian, Urdu and Vietnamese

The translations were written by an AI and have not been checked by native speakers. Corrections are welcome: edit `tools/strings/<language>.txt` and run `python3 tools/strings.py`.

## Install

On a phone or tablet, open `stream.marclopez.xyz` and press the download button. It is the same file as on the TV: the app shows the interface that suits the device.

Needs Android 9 or later. Developed and tested on a Chromecast with Google TV (HD output); other devices are untested.

Pick one:

- **Type an address on the TV:** install Downloader from Google Play, open it and type `stream.marclopez.xyz/tv`.
- **Updates:** Settings > About has "Check for updates" and, from version 2.14, ["Update by itself"](#updates). Another way is to add `https://github.com/marclopezsoler/iptv-player-android-tv` in [Obtainium](https://github.com/ImranR98/Obtainium), an open source app that installs from the source and tells you about new versions.
- **Use the file:** download `stream.apk` from [Releases](../../releases/latest) and open it with a file manager on the TV, or from a computer: `adb install stream.apk`

Downloader and Obtainium are made by others, with their own privacy rules. Downloader opens on its maker's website, which has ads and trackers: choose "Reject All" there.

## Connect

Open Stream and choose one of five ways in. Add more later in Settings; each one is a separate source.

| Way in | What you need | |
|---|---|---|
| Free channels | Nothing | Choose a country and its TV and radio load |
| Xtream Codes | Server address, username and password | Your provider gives you these. The address looks like `tv.example.com:8080` |
| M3U link | One long address | Type it whole. If it contains a username and password, Stream offers Xtream Codes, which loads more. A guide link is optional |
| M3U file | A `.m3u` file on the TV | Open it with a file manager and choose Stream. It asks before adding it |
| My files | Your own films | On a computer at home, on this device or on a USB drive. [How to set it up](#my-files) |

- Typing is easier from a phone: the remote in the Google TV app has a keyboard.
- Leave out `http://` and `https://`, and Stream tries the encrypted connection first.
- If it does not connect, Stream says why. Check capital letters, the number after the colon, and whether your plan allows more than one device at once.

Stream does not sell or hand out accounts.

## Updates

"Check for updates" in Settings > About shows what a new version brings. Say yes, and one card stays until the end and ticks off four steps:

1. **Download**, with how much is left. You can cancel it.
2. **Check** that it really is Stream: the same app, newer, signed with the same key.
3. **Your yes in Android.** The card stops first and shows you which answer goes on. Android may offer a scan too; both answers are fine.
4. **Install.** Android closes Stream while it replaces it, and the card says so before. Some devices open it again by themselves; if yours does not, open it from your home screen. Stream then confirms the new version. A phone that allows notifications tells you when it is ready.

If something stops it, the card says why, and that nothing changed. After a "no" in Android you can try again without downloading twice.

"Update by itself" in Settings > About is off until you turn it on. Then Stream looks for a new version once a day, over Wi-Fi or cable, and installs it while you are not using it. A phone on mobile data waits for Wi-Fi.

- **Never in the middle of something.** Not while Stream is on the screen, nor while another device plays a file from this one. It waits until about a minute after you leave, or longer if another device is still playing.
- **Android 12 or later:** Android wants you to allow it once. Press "Let Stream install its updates", right below, and allow it there. Until then Stream only tells you about new versions.
- **Android 9 to 11:** Android asks before every install, so Stream shows a card at home instead, once per version. The same card appears if there was no chance to install for three days.
- **Google Play Protect** may want to scan an app it does not know yet. That is between you and Google: no app can answer it for you. If it stops an update, Stream shows the card.
- After "Close session", Stream makes no connections, so it does not look for updates either. If you always leave that way, you get the card after three days.
- Each device has its own switch. It is neither synced nor exported.

## The helper

A new device greets you with a ball in 3D glasses beside the menu. Press it for a short tour, or choose a topic.

- **It takes you there.** The app opens the real screen, darkens the rest and rings the button it is talking about. For keys nobody finds alone, such as holding OK for the last channel, it waits until you try.
- **Only what you have.** With a provider that only has films, there is nothing about live TV. Without a TV guide, nothing about reminders. For a child, nothing that needs Settings. The app looks at the catalogue on the device and asks nobody.
- **New in 3.3.2:** the card about what is new tells about who is who.
- **New in 3.3.1:** a step about the record button beside each programme and the list of planned recordings.
- **New in 3.3:** steps about recording, downloads and the radio with the screen off (on a phone), and what happens if a channel stops working.
- **New in 3.2:** steps about channel numbers (on the TV), the picture shape, and sound or subtitles that are out of step.
- **New in 3.1.1:** a topic about viewers, with the PIN, viewers for kids, sources for some viewers only, who is who and "Open Stream as", and a step about updating by itself. If the ball has already left your menu, find them in Settings > Help.
- **Once per device.** After the tour, or if you say no, the ball leaves the menu for good. It stays in Settings > Help, with every topic, as often as you like.
- **No step is left out.** If a step cannot be shown, because a channel does not play or the account allows no second picture, the ball tells it on a plain background. Each step has a button back to the one before.
- **Close it any time** with the remote's Back or the cross. On a TV, press Up from the first line of a list to reach the cross.
- **Hints.** If you go the long way round three times, the ball tells you the shorter one: each hint once, at most one a day, never over a video. Turn them off in Settings > Help.
- Updating from an older version? The ball stands in the menu once for you too, without a greeting.
- What you play during the tour does not appear in your history.

## Move to another device

Straight from one device to the other, with both on the same Wi-Fi:

1. On the new device, open Stream and choose Import > With another device. It is on the first screen, and in Settings.
2. On the old one, open Settings > Export > With another device and choose the new one.
3. Compare the six digits and confirm on both.

Or with a file: Settings > Export > With a file. Choose a password of at least 8 characters and where to save the file, such as Downloads or a USB stick. On the new device, choose Import > With a file. Some TVs have no window for choosing files; there, only the first way is offered.

- **Write the password down.** Without it nobody can open the file, and we cannot help: there is no other key.
- Included: viewers, sources with their logins, playlists, favourites, lists, history, where you stopped, reminders, category order, locks, the PIN and settings.
- Not included: films stored on the device itself, paired devices, calendars and the language. The catalogue loads again from your provider.
- With a PIN, exporting asks for it first. On a device without one, the PIN comes along, so what was locked stays locked.
- Importing adds and never removes. If the same account is already there, the two are joined, and so are viewers with the same name. A version without viewers takes over only what belongs to the first one.
- Both devices need Stream 2.12.0 or later.
- The old device keeps everything. Before you sell it or give it away, reset it, or delete the app's data.

## Viewers

From version 2.16; the lock and choosing who is who came with 3.0, viewers for kids and choosing who has which source with 3.1, and choosing everything from the person, down to the categories, with 3.1.3. For a TV that several people use, so that nobody loses their place in a series.

1. Open Settings > Viewers. The main viewer is there from the start, with everything watched and saved so far. Give them a name with Edit, if you like.
2. Choose "Add viewer", type the other person's name and choose [what they can see](#what-they-can-see). From then on Stream asks who is watching when it opens. You can also switch in Settings > Viewers.
3. If this device is mostly yours, choose yourself in Settings > Viewers > "Open Stream as" (from 3.1.1), and Stream stops asking. "Ask every time" brings the question back. It applies to this device only, and a locked viewer still needs the PIN.

- **Everyone has their own** favourites, lists, "Continue watching", watched marks, most watched channels, reminders, searches, and the audio and subtitles remembered for each title.
- **All share** the sources, unless you [say otherwise](#what-they-can-see), and their catalogue, hidden channels, the order of the categories, the PIN with everything it locks, and the settings.
- **Lock a viewer:** Settings > Viewers, choose one, "Lock with PIN". Only the PIN then leads to what is theirs: on opening Stream, on coming back to it and on switching to them. Nothing of theirs is shown on the TV's own home screen, except that a reminder they set still appears on a phone. It is the one PIN of the device, the same as for the [PIN lock](#pin-lock), so it does not keep apart two people who both know it.
- Whoever has no lock can be chosen by anyone. Switching locks again what the PIN had opened.
- Up to eight. Deleting one deletes what is theirs, on that device only. The main viewer can be deleted too (from 3.3.2): switch to somebody else first. Somebody who is not a child always stays.
- With [sync](#sync-between-devices), you choose [who is who](#who-is-who) on the two devices.

<a name="who-has-which-source"></a>

### What they can see

Settings > Viewers, choose one, "What they can see". It works for everybody, the main viewer too, and opens by itself after adding somebody.

- **Sources:** each one, such as a provider's login or a playlist, is on or off for this person.
- **Categories:** below each source are its films, series and live channels. Open one to switch categories on or off, or all at once.
- What is off is left out everywhere: lists, search, the guide, "Now on TV", multiview, favourites, and titles sent from a phone. Nothing is downloaded again, and favourites and history are kept for when it is back on.
- New categories come along by themselves, except for a viewer [for kids](#for-kids).
- Everybody keeps at least one source, and every source at least one viewer. With a single source, use its categories.
- Somebody you add gets only the sources that are for all or, if there are none, one that you are using.
- After adding a source, Stream asks who can use it. The same choice is in Settings > Sources, choose one, "Who can use it".
- Everyone finds the source they used last, whatever the others opened since.
- **Lock your own viewer with the PIN** if others should not see what is yours: whoever has no lock can be chosen by anyone. With a PIN, changing any of this asks for it, and so does adding a viewer.
- It goes down to categories, not to single channels or films. It applies to this device only; export and import take it along.

### For kids

There is no viewer for kids from the start: add one and make it one. They see only the categories you choose.

1. Settings > Viewers, choose one, "For kids". It asks for the PIN, or lets you make one.
2. Stream offers to lock the other viewers too. Say yes: without a lock, a child can switch to them.
3. Switch on what they can see, in each source they have. Categories that sound like it come first.

- New categories stay off until you switch them on. Adult and locked titles never show, not even after entering the PIN.
- For a child, Settings only offers changing viewer and entering the PIN. Trailers, which open another app, are left out.
- To change it later: "What they can see" or "Not for kids", both with the PIN.
- What you choose stays on that device. If [who is who](#who-is-who) adds them on another one, they see nothing there until you choose.
- The main viewer cannot be for kids. Stream does not check what is inside a category, and it cannot keep a child out of other apps.

## Sync between devices

1. Log in with the same provider account on each device.
2. On two of them, on the same Wi-Fi, open Settings > Sync between devices. Choose the other device on one, compare the six digits and confirm on both. Do this once for each pair of devices.

3. If either of them has several [viewers](#viewers), check [who is who](#who-is-who) and press Save. Nothing is synced before that.

If the other device does not have that screen open, Stream says so (from 3.3.2).

What you watch, like, add to a list or set a reminder for is then sent straight to the other device:

| From | To | When |
|---|---|---|
| Phone or TV | TV | When you stop watching. The TV answers even with Stream closed, as long as it has power and Wi-Fi |
| TV | Phone | When you open Stream on the phone, or on its next round |
| Away from home | Your TV | Soon after the phone is back on your Wi-Fi, or at once if you open Stream |

- With Stream closed, a phone makes a round about every 15 minutes while on Wi-Fi. Android decides the exact moment and may delay it to save battery.
- A phone syncs only on networks where it has synced before. On a new Wi-Fi, or after changing your router, open Settings > Sync between devices once on the phone while the other device is on.
- TVs in different homes are kept alike by a phone that is paired with both.
- Everybody who uses the same login shares one history, unless you add [viewers](#viewers): then each has their own. If two devices changed the same thing, the latest change wins.
- Not synced: M3U playlists, your provider's login, settings and searches. Folders of [your own films](#my-files), and [downloads and recordings](#downloads-and-recordings), are only shared if you say so. "Close session" pauses it on that device.
- Guest and hotel networks often keep devices from seeing each other, and then it cannot work.

### Who is who

From version 3.0. After pairing, the device where you started lists its viewers. From 3.3.2 everybody is already included: the same names are matched, and whoever is missing on one device is added there. If it looks right, press Save. To change somebody, choose:

- **somebody on the other device**: the two become one person. What each has is joined on both, and that cannot be undone.
- **Add on the other device**: they get a viewer there too.
- **Not synced**: they stay on this device alone.

Viewers that only the other device has are listed below, and are added here unless you switch them off. Nothing happens until you press Save. Whoever is locked starts as "Not synced", because the lock does not go along: on the other device anybody could choose them. A device with an older version does not say who is locked on it. Names may differ, and renaming somebody later changes nothing.

- To change it, open Settings > Sync between devices on both and choose "Viewers" under the other device. What was joined before stays joined.
- With one viewer on each device there is nothing to choose.
- Devices paired before 3.0 go on as they did until you choose: the same name means the same person. So does a device with an older version, and one without viewers goes with the main one.
- If a viewer is locked, pairing asks for the PIN first.

## My files

Your own films and series, in the same place as everything else: with artwork, search, subtitles, favourites and "Continue watching".

![My files: films from a computer at home, sorted by its folders](docs/images/files.jpg)

| Where they are | How |
|---|---|
| A computer or NAS at home | Share the folder on your network (SMB), then Add source > My files > Folder on another computer. Computers that announce themselves are listed; for the rest, type the name or address |
| The phone or TV, or a USB drive in it | Folder on this device. On a TV that has no window to choose a folder, Stream lists the videos Android has found on that drive |
| One film | One film. It stays in Stream until you remove it. You can also open a video from another app with Stream |

Settings > Folders and drives lists them all, and adds or removes them. **Stream only ever reads**: it cannot change or delete a file, and removing a folder from Stream does not touch it.

### Set up the computer

The same steps, in seven languages: [stream.marclopez.xyz/server](https://stream.marclopez.xyz/server/).

Make a user just for Stream, who can only read that folder. The login you type on the TV is then worth nothing anywhere else.

**Windows 10 and 11**

1. Right-click Start and open Terminal (or PowerShell) as administrator. Type `net user stream * /add` and choose a password.
2. Right-click the folder with your films, Properties > Sharing > Share. Type `stream`, press Add, leave it on "Read" and press Share.
3. In Settings > Network & internet, open your network's properties: it has to be a private network.
4. The computer's name is under Settings > System > About. Its address is in `ipconfig`, after "IPv4".

**Linux** (Debian, Ubuntu; on others the first command and the name of the service differ)

```
sudo apt install -y samba
sudo useradd -M -s /usr/sbin/nologin stream
sudo smbpasswd -a stream
sudo nano /etc/samba/smb.conf
```

Add this at the end, with your own folder and your own user name in place of `anna`:

```
[Films]
path = /home/anna/Films
read only = yes
valid users = stream
force user = anna
```

Then `sudo systemctl restart smbd`. If you use the ufw firewall: `sudo ufw allow from 192.168.0.0/16 to any port 445 proto tcp`, with your own network's addresses. `hostname -I` shows the computer's address.

**Mac or NAS**: turn on file sharing (SMB) in its settings, add the folder, and give a new user read-only access to it. On a Mac, also turn on that user under the options for Windows file sharing.

**Never open port 445 to the internet** in your router. Stream does not need it, and only connects to addresses inside a home network.

### Good to know

- The first folder level becomes the categories. A film may have its own folder, with a `poster.jpg` and subtitle files beside it. Without a picture, Stream takes one from the film.
- Names like `Film (2019).mkv` give the title and the year. `S01E02` or a folder called `Season 1` makes a series.
- Films are listed as of the last look, when you open Stream (at most once an hour) or with "Refresh now". A computer that is asleep loses nothing from the list.
- SMB 2 and 3 are supported. SMB 1 is refused because it is not safe.
- At most 20,000 videos per folder, 12 levels deep. Files are played as they are, without converting: what a device cannot decode does not play, and a large film needs good Wi-Fi.

### Share them between your devices

Open a folder in Settings > Folders and drives and turn on "Share with my devices". Every device you [sync](#sync-between-devices) with then lists and plays its films, also those you pair later.

- **Files on the phone or TV itself** are read from it while they play, over your own Wi-Fi, encrypted and with no server. A phone answers while Stream is open. "Also while Stream is closed" keeps it answering, with a notification that has a Stop button.
- **A folder on a computer**: your devices get its address and connect to the computer themselves. Stream asks separately whether to send the login too. A login that was sent cannot be taken back, only changed on the computer.
- The PIN lock of one device does not count on another.
- Unpairing a device, or turning sharing off, ends its access to the files here at once. The folder leaves its list when the two next connect.

## Downloads and recordings

Settings > Downloads and recordings lists everything Stream has saved or is about to save. There you can play, stop or delete it, and choose where it goes: this device or a USB drive. What is ready also appears in My files.

Planned recordings come first in that list, those of your other devices too, and you can cancel any of them there. Live has a shortcut to it.

- **Where the record button is:** beside each channel (on a TV, press right from the channel), on the channel's page, beside each later programme, and in the player. In the TV's guide, press OK on a later programme and choose Record.
- **What will be recorded has a red dot** in the channel list and the guide. Press the button again to cancel.
- **On another device:** when you record, Stream asks where, if another device you [sync](#sync-between-devices) with has that source. That device needs Stream 3.3.1 or newer, the same login, and to be on and connected. A phone only answers while Stream is open on it, or if you let it share with Stream closed. Channels of an M3U playlist can only be recorded on the device you are using.

- **The device must stay on and connected** while something records. A phone with its screen off is fine. Many TVs cut everything when you switch them off, and then nothing is recorded.
- **A planned recording** starts a minute before the programme and ends three minutes after it, since channels are rarely on time.
- **One connection?** If your account allows only one, you can watch the channel that is being recorded, and nothing else from that source until it ends. A download waits while you watch and then goes on.
- **Space:** about 2 to 4 GB an hour in HD. Stream stops before the device is full.
- **What can't be recorded:** copy-protected channels, and those that send picture and sound as separate streams, as some free ones do.
- **The files belong to the app:** uninstalling Stream deletes them. They are not exported, and nothing behind the PIN can be saved.
- **On your other devices:** once something is saved, turn on "Share with my devices" on the same screen. Every device you [sync](#sync-between-devices) with then finds it in My files and plays it from this one, over your own Wi-Fi. It is not copied, so this device has to be on; "Also while Stream is closed" lets the others play it when Stream is not open here. It is off until you turn it on, and covers everything saved here, whoever saved it. A phone can also download it, to keep a copy

Save only what you have the right to copy. Some providers do not allow it.

## PIN lock

For a TV the whole family uses: you decide what needs a PIN, and everything else stays one press away.

![Films, with two locked categories: a padlock in the menu and "Enter your PIN" in place of the films](docs/images/lock.jpg)

1. Open Settings > Privacy > PIN lock and choose four digits. Categories that look adult by their name are locked at once.
2. Lock what you want:
   - **a category**: Edit categories, OK on it, "Lock with PIN"
   - **a film or a series**, with all its episodes: the padlock on its page
   - **a channel**: hold OK on it (or press and hold on a phone), then the padlock on its page
3. To watch something locked, enter the PIN. It locks again when you leave the app. On a phone, a film in the small floating window keeps playing until that window closes.

Good to know:

- A locked category keeps its name, with a padlock. Single locked titles disappear from every list, from search and from Stream's Home, and come back while the lock is open. Nothing locked is ever shown on the TV's own home screen.
- One PIN opens everything until you leave the app or press "Lock now". Settings > Privacy > Locked lists all of it.
- After five wrong tries there is a wait of 30 seconds, which doubles each time, up to 15 minutes.
- **A forgotten PIN cannot be recovered.** The only way out is to clear the app's data in Android's settings, which also deletes sources, favourites and history. Anyone who can open those settings can remove the lock the same way. Your provider's login is then needed again, but the free channels need none.
- Each device has its own PIN and its own locks. Favourites are synced, so a device without a PIN can show them.
- Locking a category covers what is listed in it. If your provider also lists a film in another category, it still shows there: lock the film itself, and all its copies with the same name and year are locked.
- Adult categories are recognised by name. Lock the unclear ones yourself.
- A single lock can be lost if your provider renames the title. Locking its category is sturdier.

## Privacy and security

### Who the app talks to

The app has no server of its own and no advertising, analytics or crash-reporting code, and it does not use Google Play services. A fresh install sends nothing. After that, it connects only to:

| Who | When | What they can see |
|---|---|---|
| Your provider or playlist, and its guide | When you add it, on refresh, when you open Now on TV or Search, before adding something to multiview, and while you browse or watch | Your IP address, your login and what you open |
| TDTChannels, Free-TV (on GitHub) or Radio Browser | Only if you choose "Free channels", and on refresh | Your IP address and the country you picked |
| The broadcaster of a channel | When it plays, including the preview while you browse (can be turned off) | Your IP address and the channel. Channels may show their own ads |
| Sites that host posters and logos | When those pictures are shown. Off in a new installation, which asks once; can be changed in Settings | Your IP address and the picture. Most logos in the Spanish channel list are hosted by Facebook and X |
| GitHub | When you press "Check for updates" and choose to update. If you turn on "Update by itself": once a day, for each new version, and when a card tells you about one | Your IP address and the version you download |
| A computer or NAS at home | Only if you add one of its folders: on refresh, while you play from it, and for its pictures | The device's address inside your network, the login you typed for it, and the files it opens |
| Stream on your own phone or TV | Only if you use "Play on TV", inside your own network | Which title to play. Never your provider's login or an address |
| Stream on your other devices | Only if you turn on syncing on both, inside your own network | Favourites, lists, reminders (with the names of the programme and channel), hidden channels, the names of your [viewers](#viewers), audio and subtitle choices and what you watched, by the provider's numbers. Never your provider's login or address. If you share a folder of your own films, or what Stream saved: its name and files, and for a folder on a computer its address, with that computer's login only if you say so |

To list computers in your home, the "Folder on another computer" screen asks your network who shares folders, while it is open. Stream only connects to such a computer at an address inside a home network.

Your internet provider can see which servers the TV connects to and, wherever a source uses plain `http`, everything that is sent, login included. No player can hide your IP address from the server it plays from. Requests carry no name, no identifier and no cookies: servers only see the name of the network library, which many apps share.

Downloads come from GitHub, which sees your IP address. All we see is how many times each version was downloaded. A [job that runs daily and with every release](.github/workflows/downloads.yml) saves those totals, and nothing else, in [`downloads.csv`](docs/stats/downloads.csv). They are shown at [stream.marclopez.xyz/stats](https://stream.marclopez.xyz/stats/).

### Your keys

- Your account is encrypted on the device (AES-256-GCM): name, server address, username, password, playlist links and expiry date. The key is created on the TV and held by the Android Keystore, which does not let apps read it out, not even this one. Stream addresses from your own playlists, which often contain a login or a token, are encrypted too. Imported playlist files are deleted once read.
- The logins, addresses and names of your own folders are encrypted in the same way. A connection with a login is signed, and encrypted if the computer can; the list of folders says when it is not encrypted. A folder open to everybody, without a login, has neither. A login sent to a paired device travels encrypted and is kept encrypted there.
- There is no recovery and no copy. If the TV is reset, you log in again.
- Not encrypted: the names of channels and films, artwork links (which can show the provider's address, but not your login), favourites and history. Other apps cannot read them.
- Many providers only offer `http`, in which case your login travels unencrypted between the TV and the provider, and no player can change that. If you type a server without `http://` or `https://`, the encrypted connection is tried first. The app marks unencrypted sources under Settings, and moves them to the encrypted address by itself if the provider has one that works. The mark describes the provider's own address: a provider can still send the video itself from somewhere else, without encryption. If an encrypted address passes the app on to an unencrypted one, the login is not sent there: the app says it cannot connect.

### What stays on the TV

- Searching by voice uses the speech app your device already has, usually Google's. Stream has no access to the microphone: it opens that app when you press the microphone, and gets back only the words.
- Trailers are on YouTube. Stream never contacts it: pressing "Trailer" hands the video's code to the YouTube app, and from there YouTube knows what you watch, as always.
- Suggestions on film pages are worked out on the device.
- Live TV can be paused because the app keeps the last part of the channel you are watching in memory. If you stay behind for longer, it continues in temporary files, at most 256 MB and never taking the last 400 MB of free space. They are deleted when you leave the channel, or the next time Stream starts.
- "Play on TV" goes straight from your phone to your TV, with nobody in between. The first time, you compare six digits on both screens; after that everything sent is encrypted. The TV can be found by other devices in your network, by its name, only while its pairing screen is open, or while Stream is open once you have paired a phone. You can remove a phone in Settings.
- "Sync between devices" is off until you pair two devices for it, with the same six digits and the same encryption, and there is no server in between. Only sources with the same provider and user name are synced, so everybody who uses that login shares one history, unless you add [viewers](#viewers): then you choose who is synced with whom. M3U playlists are not synced. While it is on, a TV keeps a small part of Stream running after you close the app, to answer your other devices, and a phone looks for your TVs about every 15 minutes, only while it is on a Wi-Fi where it has synced before. On any other it neither looks for your devices nor answers them, unless you open the sync screen or "Play on TV" there. A network is recognised by its router's address, its range and its domain, because Android tells the name of a Wi-Fi only to apps that may know your location. Another network with the same three cannot be told apart. "Close session" stops it from answering. Your synced devices also see what each of them will record from the sources they share, and can add or cancel a recording there; locked and adult channels are left out.
- "Export" holds your logins, so it never leaves the device unencrypted. A file is encrypted with AES-256-GCM and a key made from your password (PBKDF2, 600,000 rounds); any change to it is noticed. Straight to another device, the two compare six digits each time, use a new key once and do not remember each other. A device can be found for this, under a random number and with its name, only while its import screen is open.
- The helper works on the device alone. What it counts for its hints, and whether you have seen it, is neither synced nor exported.
- Nobody has to update. Older versions keep playing, and keep pairing and syncing with newer ones: the tests run what 2.5, 2.7 and 2.9.2 really used against the current code.
- Updates are never looked for on their own unless you turn on "Update by itself". Either way they come only from our page on GitHub, and the file has to be signed with the same key as the app you have. Android asks you before installing it, except when you turned that on and allowed it.
- Reminders are kept on the device, and go to your other devices only if you turn on syncing. A notification for something behind the PIN names neither programme nor channel. Adding them to a calendar is off by default. If you turn it on, Android asks you for access to the calendars on the phone. Stream reads their names and accounts to let you choose, looks there for the same event so as not to add it twice, and writes the programme, the channel and the guide's description. If a calendar belongs to an account, such as Google's, that account gets them too, and so does everybody you share it with. Nothing behind the PIN, no adult channels and no hidden categories are written. Removing a reminder before it starts, or turning this off, removes the event. The last eight searches of each viewer, per source, stay on the device, and "Clear viewing history" also deletes them.
- The QR code under "How it works" is a picture. The TV does not open the website; your phone does if you scan it. In the app on a phone or tablet, pressing "How it works" opens the website in your browser.
- Nothing is backed up to the cloud or moved to another device, nothing is written to the system log, and the login form is hidden from screenshots and screen recordings.
- Playlists can only point to network addresses, never to files on the TV or to your own folders. Downloads have size limits, and a playlist sent by another app is added only after you confirm.
- Showing what you were watching on the TV's home screen is off by default. If you turn it on, the app writes titles, progress and a picture to Android TV's shared Watch Next list, which the home screen app can read; on most TVs that app is Google's. The picture is the artwork, or a still of the video taken on the TV. No adult content, hidden categories, addresses or logins are written.
- The media library's reports to Android's own playback statistics, which are on by default, are switched off.
- The app file contains no hidden data for Google: the encrypted library list that Android's build tools add by default is left out.

### Check it yourself

All the code is here. The tests fail if any address other than the three free lists is ever written into the app, or if an advertising or analytics library is added.

## Build

Needs JDK 17 or later and the Android SDK.

```
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

For a signed release build, create `signing/stream.jks` with a key named `stream`, and `signing/signing.properties` with `password=…`. Both are ignored by git.

`tools/fake_provider.py <folder>` runs a made-up provider for testing (needs Python and ffmpeg; user and password are both `test`).

## Legal

- Stream is a player. It comes with no channels, films or series, hosts none, and sells or hands out no accounts.
- **Stream is not made for piracy.** Please do not use it with services or lists that show channels, sport, films or series without permission from whoever holds the rights. We do not recommend providers, and we do not help with such services.
- Only add services and lists you have the right to watch. That depends on the service and on the law where you live.
- The [free channels](#free-channels) come from public lists kept by others. We do not control them and have not checked the rights of every channel.
- If a channel of yours should not be there, ask the list it comes from, which removes it at the source. You can also [open an issue](https://github.com/marclopezsoler/iptv-player-android-tv/issues), and we will look into leaving it out of Stream. Issues are public.
- Names and logos belong to their owners. Stream is not affiliated with any broadcaster, IPTV provider or Google.
- Stream comes without warranty, as far as the law allows. See the [licence](LICENSE).

The legal note in seven languages: [stream.marclopez.xyz/legal](https://stream.marclopez.xyz/legal/).

## Licence

GPL-3.0, see [LICENSE](LICENSE). Sound decoding uses [Jellyfin's FFmpeg decoder for Media3](https://github.com/jellyfin/jellyfin-androidx-media) (GPL-3.0). The typeface, [Inter](docs/Inter-LICENSE.txt), is under the SIL Open Font License. Icons: [Phosphor](https://phosphoricons.com) ([MIT](docs/Phosphor-LICENSE.txt)).

Not affiliated with any IPTV provider or with Google.
