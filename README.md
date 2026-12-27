# JSlimServer

A personal learning project - nothing more.

I bought my first Squeezebox in 2004 and have been in love with the system ever since. Lyrion Music Server (formerly Logitech Media Server) is a remarkable piece of software, but it's written in Perl, a language I never really learned. So I thought: what better way to understand how it works than to rewrite parts of it in Java?

This project is my attempt to understand the protocol, the player communication, the scanning, and the display logic by rebuilding it in a language I know better. At first I stayed as close to the Perl code as possible, more or less translating it line by line. That worked, but the result was basically Perl written in Java. So I rebuilt the inside: for the players and apps it should still behave like LMS, but behind that it is meant to be normal Java. So yes, I more or less wrote it twice. I also had help from AI. On my own I wouldn't have got this far.

The list of unfinished items is no longer endless. In fact, it now runs full-time on a Raspberry Pi at home as my daily music server.

As for the name... yes, it's "J" for Java + "SlimServer" (the original name of LMS back in the day). Not exactly a creative masterpiece, but I never claimed to be good at naming things.

More details you can find [on my website](https://www.haraldkreuzer.net/en/news/jslimserver-java-implementation-lyrion-music-server)

<img width="1920" height="1200" alt="Screenshot (27)" src="https://github.com/user-attachments/assets/d9bcb159-9509-4dd1-bebc-f3caa699158d" />


## What works

- Playing music on the old Squeezebox players, including their displays, menus and remote control
- Scanning a music folder, with tags, covers and cue sheets
- Playlists, favorites, random mix, alarms and internet radio
- A web interface, made with Angular
- Apps that talk to LMS, at least the one I use: Squeezer on Android
- Four plugins: Radio Browser, scrobbling to Last.fm, Spotify Connect (Linux, via Soloist and PipeWire), and a live server utilization monitor

I have used it with a Squeezebox 2, a Boom, a Radio, a WiiM Amp, Squeezelite-based players, and SoftSqueeze, because that's what I have. Other players may or may not work.

## What doesn't

- Synchronizing players, the SliMP3, virtual and remote libraries: not planned, I don't need them
- Playlist formats other than M3U, and cue sheets embedded in FLAC files: not yet
- Any kind of access protection: not yet, so please keep it in your home network
- Plugins written for LMS: they are Perl, so no

## Please note

- This is purely a personal learning exercise
- It is not intended as a replacement, competitor, or alternative to LMS
- It will probably never be "finished"
- Use the real thing: [Lyrion Music Server](https://lyrion.org)

If you stumbled across this repository and find something useful, great. And if you happen to know Java and share the same passion for Squeezebox hardware, then contributions, ideas, or just a friendly chat are more than welcome. Expect things to be messy; this is strictly work in progress!

## Trying it out

You need Java 25 and [ffmpeg](bin/README.md), which is not included.

```bash
./mvnw package
java -jar target/java-slim-server-0.0.1-SNAPSHOT.jar
```

Then open http://localhost:8080 (or pass `--server.port=9000` for the classic LMS port) and set your music folder in the settings. The server keeps its own files in `C:\ProgramData\JSlimServer` on Windows and in `/var/lib/jslimserver` everywhere else (override with `--jslimserver.data-dir=/path/to/data`). It uses the same player port as LMS (3483), so only one of them can run on a computer at a time. If in doubt, take the other one.

For a complete step-by-step installation guide for running JSlimServer on a **Raspberry Pi (Debian 13 / Trixie)** with `systemd`, Java 25, PipeWire, and Spotify Connect (Soloist) see **[SETUP.md](SETUP.md)**.


## Acknowledgements

This project would not have been possible without these two:

- **[slimserver-win64](https://github.com/ralph-irving/slimserver-win64)** by Ralph Irving. A Windows port of the original Slimserver, which allowed me to run and extensively debug the Perl code side by side with my own implementation.
- **[SoftSqueeze](https://softsqueeze.sourceforge.net/)** by Richard Titmuss. A software Squeezebox emulator that let me test my server against different player types without needing the actual hardware.
